package com.miya.aurora;

import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 行情抓取的唯一入口：锁屏壁纸（AuroraWallpaperService 的市场循环）和 App 内预览
 * （MainActivity.refreshPreviewBias）都走这里的同一份代码、同一套单飞/TTL 缓存；
 * 两边共用节流计时与快照落盘，不会重复请求。
 */
final class MarketSync {

    private static final ExecutorService POOL = Executors.newFixedThreadPool(10);
    private static final AtomicBoolean SLOW_BUSY = new AtomicBoolean(false);
    private static final Object SYNC_LOCK = new Object();

    private static volatile long lastSlowFetch = 0L;
    private static volatile long lastSlowOk = 0L;   // 板块/概念/情绪 上次成功抓到的时间（TTL 5 分钟）
    private static volatile long lastWatchTrendFetch = 0L;
    private static volatile long lastSnapSave = 0L;
    private static volatile long lastDayBars = 0L;
    private static volatile long lastWeekBars = 0L;
    private static volatile long lastFiveBars = 0L;
    private static long lastReqLog = 0L;
    private static int lastReqCount = 0;
    private static volatile long lastPassStart = 0L;

    private MarketSync() {
    }

    /** 手动刷新：把 K 线 / 板块 / 分时的节流计时清零，下一轮全部重抓。 */
    private static volatile boolean slowForced = false;

    /** 手动刷新：下一轮连板块/概念/情绪一起强抓（休市也不跳过）。 */
    static void forceSlowOnce() {
        slowForced = true;
    }

    private static long lastMissingAt = 0L;
    private static int missingTries = 0;

    /**
     * 画面缺数据时的自动补拉（闭市也补：新加的自选还没 K 线、切到五日主图/迷你图没数据、上次抓失败）。
     * 20 秒最多一次、同一处最多补 1 次（补到即停，拉不到就等下一次手动刷新/切图）；手动刷新/切图会清零。
     */
    static boolean passMissing(Context ctx, AuroraRenderer r, Object lock, Runnable onApplied) {
        if (ctx == null || r == null) return false;
        synchronized (SYNC_LOCK) {
            if (!r.needsFetch()) {
                missingTries = 0;
                return false;
            }
            final long now = System.currentTimeMillis();
            if (now - lastMissingAt < 20000L || missingTries >= 1) return false;
            lastMissingAt = now;
            missingTries++;
            // 缺口可能是上一次抓失败但节流还没到：这几类节流先清掉，不然这次补拉也不会去抓
            lastSlowFetch = 0L;
            lastSlowOk = 0L;
            lastDayBars = 0L;
            lastWeekBars = 0L;
            lastFiveBars = 0L;
            lastWatchTrendFetch = 0L;
        }
        return pass(ctx, r, lock, onApplied);
    }

    /** 连续补拉次数用完了（调用方据此别再空转）。 */
    static boolean missingExhausted() {
        return missingTries >= 1;
    }

    /** 手动刷新/切图时重新允许补拉。 */
    static void clearMissing() {
        missingTries = 0;
        lastMissingAt = 0L;
    }

    static void clearThrottles() {
        clearMissing();
        lastSlowFetch = 0L;
        lastSlowOk = 0L;
        lastWatchTrendFetch = 0L;
        lastDayBars = 0L;
        lastWeekBars = 0L;
        lastFiveBars = 0L;
        lastSnapSave = 0L;
        SLOW_BUSY.set(false);
    }

    /** 是否刚有一轮同步在跑/刚跑完。 */
    static boolean recentlyPassed(long windowMs) {
        return System.currentTimeMillis() - lastPassStart < windowMs;
    }

    /**
     * 一轮完整同步：抓取 → 应用到 renderer → 快照落盘。
     * 所有网络请求都在 StockApi 的 TTL 缓存和单飞之下。
     */
    static boolean pass(Context ctx, AuroraRenderer r, Object lock, Runnable onApplied) {
        try {
            StockCalendar.ensureTradeCalendar(ctx);
        } catch (Throwable ignored) {
        }
        if (ctx == null || r == null) return false;
        synchronized (SYNC_LOCK) {
            lastPassStart = System.currentTimeMillis();
            boolean applied = fetchAndApply(ctx, r, lock, onApplied);
            if (!applied) return false;
            long now = System.currentTimeMillis();
            if (now - lastSnapSave > 20000L) {
                lastSnapSave = now;
                writeSnapshot(ctx, r, lock);
            }
            return true;
        }
    }

    /** 美股盘中（A 股闭市）：只刷道指/纳指/标普三条，走同一个请求口和快照。 */
    /**
     * 轻量补指数：A 股休市时单独刷港股（恒指/恒生科技）和/或美股（道指/纳指/标普），
     * 只替换指数网格里对应项，不动 A 股那套；两条都走各自 TTL 缓存。
     */
    static boolean passIdx(Context ctx, AuroraRenderer r, Object lock, Runnable onApplied,
                           boolean needHk, boolean needUs) {
        if (ctx == null || r == null) return false;
        synchronized (SYNC_LOCK) {
            try {
                final java.util.ArrayList<StockApi.Quote> us = new java.util.ArrayList<StockApi.Quote>();
                if (needUs) {
                    final List<StockApi.Quote> u = StockApi.fetchUsCached();
                    if (u != null) us.addAll(u);
                }
                if (needHk) {
                    final List<StockApi.Quote> h = StockApi.fetchHkCached();
                    if (h != null) us.addAll(h);
                }
                if (us.isEmpty()) return false;
                if (lock != null) {
                    synchronized (lock) {
                        r.mergeUsIndices(us);
                    }
                } else {
                    r.mergeUsIndices(us);
                }
                if (onApplied != null) {
                    try {
                        onApplied.run();
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    writeSnapshot(ctx, r, lock);
                } catch (Throwable ignored) {
                }
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    }

    /**
     * 只补「切图表模式」要用的 K 线（App 预览切模式立刻出图）。
     * 和 pass 里的取数共用同一套 TTL 缓存与同一把写入锁，只是不碰报价/分时/板块。
     */
    static boolean passCharts(Context ctx, AuroraRenderer r, Object lock, Runnable onApplied, final int mode) {
        if (ctx == null || r == null || mode < 1 || mode > 3) return false;
        synchronized (SYNC_LOCK) {
            try {
                List<StockApi.Bar> mb = null;
                try {
                    mb = (mode == 1) ? StockApi.getDailyBars("sh000001")
                            : (mode == 2 ? StockApi.fetchBars("sh000001", 1200, 45)
                            : StockApi.fetchBars("sh000001", 5, 245));
                } catch (Exception ignored) {
                }
                final List<String> ids = StockApi.loadWatchlist(ctx);
                List<List<StockApi.Bar>> wb = new ArrayList<List<StockApi.Bar>>();
                // 大盘页没有个股迷你图：切图表模式只补主图那一种，不碰个股 K 线
                if (r.onWatchPage()) {
                    for (int k = 0; k < ids.size() && k < 4; k++) {
                        List<StockApi.Bar> bb = null;
                        try {
                            bb = StockApi.getWatchChartBars(ids.get(k), mode);
                        } catch (Exception ignored) {
                        }
                        wb.add(bb);
                    }
                }
                // 抓取期间自选可能被增删/调序 → 按 id 重排后再写（否则第 k 根线会落到别的票上）
                final List<String> curIds = StockApi.loadWatchlist(ctx);
                final List<List<StockApi.Bar>> wbAligned = align(ids, wb, curIds);
                if (lock != null) {
                    synchronized (lock) {
                        applyCharts(r, mb, wbAligned, mode, curIds);
                    }
                } else {
                    applyCharts(r, mb, wbAligned, mode, curIds);
                }
                if (onApplied != null) {
                    try {
                        onApplied.run();
                    } catch (Throwable ignored) {
                    }
                }
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    }

    /** 把某一模式的 K 线写进渲染器（调用方持 lock）。 */
    private static void applyCharts(AuroraRenderer r, List<StockApi.Bar> mb,
                                    List<List<StockApi.Bar>> wb, int mode, List<String> ids) {
        if (mb != null && mb.size() > 1) {
            if (mode == 1) r.setDayBars(mb);
            else if (mode == 2) r.setWeekBars(mb);
            else if (mode == 3) r.setFiveBars(mb);
        }
        if (wb != null && !wb.isEmpty()) r.setWatchBars(wb, mode, ids);
    }

    /**
     * 快照落盘：锁内只 capture（拷引用，微秒级），JSON 序列化在锁外做。
     * 原来是在渲染器锁里跑 snapshotJson()，几千个浮点数的格式化会把渲染线程挡在外面。
     */
    private static void writeSnapshot(Context ctx, AuroraRenderer r, Object lock) {
        final AuroraSnapshot snap;
        if (lock != null) {
            synchronized (lock) {
                snap = r.captureSnapshot();
            }
        } else {
            snap = r.captureSnapshot();
        }
        if (snap == null) return;
        SnapStore.write(ctx, snap.toJson());
    }

    // 最近一腿指数报价写下的状态：给其它腿判断「未开盘平盘化 / 今开昨收」
    private static volatile boolean indexStale = false;
    private static volatile String indexDay = null;
    private static volatile float indexPct = 0f;

    /**
     * 休市时复用盘后的报价缓存：只有「缓存是最近一次收盘之后写的」且「覆盖了当前全部自选」才用，
     * 交易时段一律返回 null（行情必须实时）。
     */
    private static List<StockApi.Quote> cachedQuotes(Context ctx, List<String> ids) {
        if (ids == null || ids.isEmpty()) return null;
        if (StockCalendar.isTradingSession()) return null;
        final long at = StockApi.loadCacheTime(ctx);
        if (at <= 0L || at < StockCalendar.lastCloseMs()) return null;
        final List<StockApi.Quote> all = StockApi.loadCache(ctx);
        if (all == null || all.isEmpty()) return null;
        final List<StockApi.Quote> hit = alignQuotes(all, ids);
        if (hit == null || hit.size() < ids.size()) return null;   // 少一只就老老实实去抓
        for (int i = 0; i < hit.size(); i++) {
            final StockApi.Quote q = hit.get(i);
            if (q == null || q.price <= 0d) return null;
        }
        return hit;
    }

    /** 这一腿的数据到手 → 立刻应用 → 通知重绘（谁先回来谁先画，不互相等）。 */
    private static void done(Context ctx, AuroraRenderer r, Object lock, Runnable onApplied) {
        if (onApplied != null) {
            try {
                onApplied.run();
            } catch (Throwable ignored) {
            }
        }
        try {
            long now = System.currentTimeMillis();
            if (ctx != null && now - lastSnapSave > 20000L) {
                lastSnapSave = now;
                writeSnapshot(ctx, r, lock);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 指数腿：上证标题/统计/指数网格。其它腿不等它。 */
    private static void applyIndex(Context ctx, AuroraRenderer r, Object lock, Runnable onApplied,
                                   List<StockApi.Quote> quotes) {
        // 上证必须按代码挑，不能靠列表顺序（简版报价里 s_sz399001 排在 sh000001 前面）
        StockApi.Quote iq = quotes.get(0);
        for (StockApi.Quote qq0 : quotes) {
            if (qq0 == null) continue;
            final String s0 = qq0.secid == null ? "" : qq0.secid;
            final String c0 = qq0.code == null ? "" : qq0.code;
            if (s0.endsWith("sh000001") || c0.equals("000001")) { iq = qq0; break; }
        }
        // 指数网格 = 除上证外的其余报价（不能按「去掉第 0 条」，简版报价里第 0 条是深证成指）
        List<StockApi.Quote> grid = null;
        if (quotes.size() > 1) {
            java.util.ArrayList<StockApi.Quote> gl = new java.util.ArrayList<StockApi.Quote>(quotes.size());
            for (StockApi.Quote qq0 : quotes) {
                if (qq0 == null || qq0 == iq) continue;
                final String s0 = qq0.secid == null ? "" : qq0.secid;
                final String c0 = qq0.code == null ? "" : qq0.code;
                if (s0.endsWith("sh000001") || c0.equals("000001")) continue;
                gl.add(qq0);
            }
            if (!gl.isEmpty()) grid = gl;
        }
        final String sday = StockCalendar.tradingDayKey();
        final boolean quoteOld = iq.day != null && iq.day.length() >= 10 && iq.day.compareTo(sday) < 0;
        final java.util.Calendar cal = java.util.Calendar.getInstance();
        final int hhmm = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE);
        // 兜底：09:35 后行情日期还停在上一交易日 → 今天休市（节假日表没覆盖的年份，自动停止后续请求）
        if (quoteOld && hhmm >= 9 * 60 + 35 && StockCalendar.isTradingSession()) {
            StockCalendar.noteNonTradingToday(iq.day);
        }
        // 09:10~09:35：分时/统计先藏着（等当日数据），别拿上一交易日充数
        final boolean stalePrev = (hhmm >= StockCalendar.SESSION_AM_START && hhmm < StockCalendar.TREND_START)
                || (quoteOld && hhmm >= StockCalendar.TREND_START && hhmm < 9 * 60 + 35);
        indexStale = stalePrev;
        indexDay = iq.day;
        indexPct = (float) iq.pct;
        synchronized (lock) {
            r.setPreopenStale(stalePrev);
            if (stalePrev) {
                // 报价还是上一交易日时上证实时/标题也用不了；报价已翻到当天（集合竞价）则标题可用竞价价
                r.setIndexLive(quoteOld ? null : iq);
                float pc = quoteOld ? (iq.price > 0d ? (float) iq.price : (float) iq.prevClose)
                        : (float) iq.prevClose;
                r.setPrevClose(pc);
                String pcStr = pc > 0f ? String.format(java.util.Locale.US, "%.2f", pc) : "--";
                r.setStats(new String[]{
                        "今开 --   最高 --   最低 --   昨收 " + pcStr,
                        "成交量 --   成交额 --   振幅 --   量比 --"});
            } else {
                r.setStats(AuroraWallpaperService.buildIndexStats(iq));
                r.setPrevClose((float) iq.prevClose);
                r.setIndexLive(iq);
            }
            if (grid != null) r.setIndices(grid);
        }
        Diag.log(ctx, "idx ok " + iq.price + " " + iq.day + " stale=" + stalePrev + " grid=" + (grid == null ? 0 : grid.size()));
        done(ctx, r, lock, onApplied);
    }

    /** 提交一轮抓取：每类数据一条腿，各自回来就各自写渲染器并重绘，谁也不等谁。 */
    private static boolean fetchAndApply(final Context ctx, final AuroraRenderer r,
                                         final Object lock, final Runnable onApplied) {
        final boolean watchPage = r.onWatchPage();
        final int cmode = r.getChartMode();
        final List<String> ids = StockApi.loadWatchlist(ctx);
        final List<String> fid = new ArrayList<String>(ids == null ? new ArrayList<String>() : ids);
        final boolean noWatch = fid.isEmpty();
        r.setWatchIds(fid);
        final boolean trendNow = StockCalendar.trendCallable();
        Diag.log(ctx, "fa wp=" + watchPage + " cm=" + cmode + " n=" + fid.size() + " tn=" + trendNow);

        // ── 腿：指数（上证标题/统计/指数网格）──────────────────────────────
        Future<?> fq = POOL.submit(new Runnable() {
            public void run() {
                try {
                    // 休市 + 手上的指数就是最近交易日的 → 不用再问一次接口
                    final StockApi.Quote il = r.indexLive;
                    if (!StockCalendar.isTradingSession() && il != null && il.day != null
                            && il.day.compareTo(StockCalendar.tradingDayKey()) >= 0) return;
                    List<StockApi.Quote> quotes = StockApi.fetchAllIndices();
                    if (quotes == null || quotes.isEmpty()) { Diag.log(ctx, "idx null"); return; }
                    applyIndex(ctx, r, lock, onApplied, quotes);
                } catch (Throwable t) {
                    Diag.log(ctx, "idx err " + t);
                }
            }
        });

        // ── 腿：大盘主图分时（只有大盘页要）───────────────────────────────
        if (!watchPage && trendNow) {
            POOL.submit(new Runnable() {
                public void run() {
                    try {
                        float[] tr = StockApi.fetchTrendCached("sh000001");
                        if (tr != null && tr.length > 1) {
                            StockApi.saveIndexTrend(ctx, tr);        // 落盘（带更新时间），供下次接口失败时兜底
                        } else if (TtlCache.freshAt(StockApi.loadIndexTrendAt(ctx), StockApi.TTL_SLOW)) {
                            tr = StockApi.loadIndexTrend(ctx);      // 兜底只用还新鲜的那份
                        }
                        if (tr == null || tr.length <= 1 || indexStale) return;
                        synchronized (lock) {
                            r.setTrend(tr, indexPct);
                        }
                        done(ctx, r, lock, onApplied);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        // ── 腿：大盘主图 K 线（日 / 周 / 五日，各自节流，各自回来就画）─────
        if (!watchPage) {
            POOL.submit(new Runnable() {
                public void run() {
                    try {
                        long now = System.currentTimeMillis();
                        if (now - lastDayBars <= 14400000L) return;
                        lastDayBars = now;
                        List<StockApi.Bar> db = StockApi.getDailyBars("sh000001");
                        if (db == null || db.size() <= 1) return;
                        synchronized (lock) {
                            r.setDayBars(db);
                        }
                        done(ctx, r, lock, onApplied);
                    } catch (Throwable ignored) {
                    }
                }
            });
            POOL.submit(new Runnable() {
                public void run() {
                    try {
                        long now = System.currentTimeMillis();
                        if (now - lastWeekBars <= 28800000L) return;
                        lastWeekBars = now;
                        List<StockApi.Bar> wb = StockApi.fetchBars("sh000001", 1200, 45);
                        if (wb == null || wb.size() <= 1) return;
                        synchronized (lock) {
                            r.setWeekBars(wb);
                        }
                        done(ctx, r, lock, onApplied);
                    } catch (Throwable ignored) {
                    }
                }
            });
            POOL.submit(new Runnable() {
                public void run() {
                    try {
                        long now = System.currentTimeMillis();
                        if (now - lastFiveBars <= 60000L) return;
                        lastFiveBars = now;
                        List<StockApi.Bar> fb = StockApi.fetchBars("sh000001", 5, 245);
                        if (fb == null || fb.size() <= 1) return;
                        synchronized (lock) {
                            r.setFiveBars(fb);
                        }
                        done(ctx, r, lock, onApplied);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        // ── 腿：大盘页自选条（简版报价，只有大盘页要）────────────────────────
        if (!watchPage) {
            if (noWatch) {
                synchronized (lock) {
                    r.setWatchSimple(new ArrayList<StockApi.Quote>());
                }
            } else {
                POOL.submit(new Runnable() {
                    public void run() {
                        try {
                            // 休市且盘后已经抓过一次：直接复用那份报价，不再问接口
                            List<StockApi.Quote> sq = cachedQuotes(ctx, fid);
                            if (sq == null) sq = StockApi.fetchSimple(fid);
                            if (sq == null || sq.isEmpty()) return;
                            List<String> cur = StockApi.loadWatchlist(ctx);
                            if (cur == null || cur.isEmpty()) return;
                            if (!cur.equals(fid)) sq = alignQuotes(sq, cur);   // 抓取期间自选变了 → 按 id 对齐
                            stampDay(sq, indexDay);
                            if (indexStale) preopenize(sq, StockCalendar.tradingDayKey());
                            synchronized (lock) {
                                r.setWatchSimple(sq);
                            }
                            Diag.log(ctx, "smp ok " + sq.size());
                            done(ctx, r, lock, onApplied);
                        } catch (Throwable t) {
                            Diag.log(ctx, "smp err " + t);
                        }
                    }
                });
            }
        }

        // ── 腿：个股页（完整报价 / MA / 当前图表那一种）──────────────────────
        if (watchPage) {
            if (noWatch) {
                synchronized (lock) {
                    r.setWatchlist(new ArrayList<StockApi.Quote>());
                }
                done(ctx, r, lock, onApplied);
            } else {
                POOL.submit(new Runnable() {
                    public void run() {
                        try {
                            // 休市且盘后的报价还在：直接用缓存（交易时段必须实时，不用缓存）
                            List<StockApi.Quote> wq = cachedQuotes(ctx, fid);
                            final boolean fromCache = wq != null;
                            if (wq == null) wq = StockApi.fetch(fid);
                            if (wq == null || wq.isEmpty()) wq = StockApi.loadCache(ctx);
                            if (!fromCache && wq != null && !wq.isEmpty()) {
                                StockApi.saveCache(ctx, wq, System.currentTimeMillis());
                            }
                            List<String> cur = StockApi.loadWatchlist(ctx);
                            if (cur == null || cur.isEmpty()) return;
                            if (!cur.equals(fid)) wq = alignQuotes(wq, cur);   // 按 id 对齐，别张冠李戴
                            if (wq == null || wq.isEmpty()) return;
                            if (indexStale) preopenize(wq, StockCalendar.tradingDayKey());
                            synchronized (lock) {
                                r.setWatchlist(wq);
                            }
                            Diag.log(ctx, "wq ok " + wq.size());
                            done(ctx, r, lock, onApplied);
                        } catch (Throwable t) {
                            Diag.log(ctx, "wq err " + t);
                        }
                    }
                });
                // MA5/20/60：每只一条腿，谁算完谁先上屏
                for (int n = 0; n < fid.size() && n < 4; n++) {
                    final String idn = fid.get(n);
                    POOL.submit(new Runnable() {
                        public void run() {
                            try {
                                float[] mm = StockApi.getMa(ctx, idn);
                                if (mm == null) return;
                                synchronized (lock) {
                                    r.putWatchMa(idn, mm);
                                }
                                done(ctx, r, lock, onApplied);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
                // 图表：只拉当前选中那一种；分时 60 秒一次，K 线走各自 TTL
                if (cmode == 0) {
                    if (trendNow && System.currentTimeMillis() - lastWatchTrendFetch > 60000L) {
                        lastWatchTrendFetch = System.currentTimeMillis();
                        for (int n = 0; n < fid.size() && n < 4; n++) {
                            final String idn = fid.get(n);
                            POOL.submit(new Runnable() {
                                public void run() {
                                    try {
                                        float[] tt = StockApi.fetchTrendCached(idn);
                                        if (tt == null || tt.length <= 1) return;
                                        synchronized (lock) {
                                            r.putWatchTrend(idn, tt);
                                        }
                                        done(ctx, r, lock, onApplied);
                                    } catch (Throwable ignored) {
                                    }
                                }
                            });
                        }
                    }
                } else {
                    for (int n = 0; n < fid.size() && n < 4; n++) {
                        final String idn = fid.get(n);
                        final int m = cmode;
                        POOL.submit(new Runnable() {
                            public void run() {
                                try {
                                    List<StockApi.Bar> bb = StockApi.getWatchChartBars(idn, m);
                                    if (bb == null || bb.size() <= 1) return;
                                    synchronized (lock) {
                                        r.putWatchBars(idn, m, bb);
                                    }
                                    done(ctx, r, lock, onApplied);
                                } catch (Throwable ignored) {
                                }
                            }
                        });
                    }
                }
            }
        }

        // ── 板块 / 概念 / 情绪（后台，90 秒一轮，慢也不影响上面）───────────────
        final long nowMs = System.currentTimeMillis();
        final boolean slowLack = r.sectorList == null || r.sectorList.length < 3
                || r.conceptList == null || r.conceptList.length < 3
                || !TtlCache.freshAt(r.secAt, StockApi.TTL_SLOW)
                || !TtlCache.freshAt(r.conAt, StockApi.TTL_SLOW)
                || !TtlCache.freshAt(r.brAt, StockApi.TTL_SLOW);
        final boolean forceSlow = slowForced;
        slowForced = false;
        final boolean slowDue = StockCalendar.isTradingSession() || slowLack || forceSlow;
        final boolean slowFresh = nowMs - lastSlowOk <= 300000L && !slowLack;
        if (slowDue && !slowFresh && nowMs - lastSlowFetch > 120000L && SLOW_BUSY.compareAndSet(false, true)) {
            lastSlowFetch = nowMs;
            POOL.submit(new Runnable() {
                public void run() {
                    try {
                        slowFetch(ctx, r, lock, onApplied);
                    } finally {
                        SLOW_BUSY.set(false);
                    }
                }
            });
        }

        // 每分钟记一条请求量到 diag.log：req=本分钟实际 HTTP 次数
        long nowLog = System.currentTimeMillis();
        if (lastReqLog == 0L) lastReqLog = nowLog;
        if (nowLog - lastReqLog >= 60000L) {
            Diag.log(ctx, "req " + (StockHttp.httpCount() - lastReqCount)
                    + " / " + ((nowLog - lastReqLog) / 1000L) + "s");
            lastReqLog = nowLog;
            lastReqCount = StockHttp.httpCount();
        }

        // 只等最快那一腿（指数）；其余腿各自在后台落地，不会再「一条慢的把整页拖住」
        await(fq, System.currentTimeMillis() + 1200L);
        return true;
    }

    /**
     * 报价日期还停在上一交易日（未开盘 / 集合竞价还没翻日）→ 平盘化：
     * 现价=昨收、涨跌 0%，今开/最高/最低/量额/量比/换手/均价/外内盘/五档全部清零，
     * 这样渲染端会自然显示 0.00% 灰字与「--」，不会把上一交易日的涨跌和盘口当成今天。
     */
    /** 按 id 把「按 fid 顺序抓到的结果」重排到 cur 顺序：缺的补 null，绝不让第 i 个结果落到别的票上。 */
    private static <T> java.util.List<T> align(java.util.List<String> fid, java.util.List<T> vals,
                                               java.util.List<String> cur) {
        final java.util.ArrayList<T> out = new java.util.ArrayList<T>();
        if (cur == null) return out;
        for (int i = 0; i < cur.size(); i++) {
            T v = null;
            if (fid != null && vals != null) {
                final int k = fid.indexOf(cur.get(i));
                if (k >= 0 && k < vals.size()) v = vals.get(k);
            }
            out.add(v);
        }
        return out;
    }

    /** 报价按证券代码重排到 cur 顺序（Quote 自带 secid/code，不靠下标）。 */
    private static List<StockApi.Quote> alignQuotes(List<StockApi.Quote> vals, java.util.List<String> cur) {
        if (vals == null || cur == null) return vals;
        final java.util.ArrayList<StockApi.Quote> out = new java.util.ArrayList<StockApi.Quote>();
        for (int i = 0; i < cur.size(); i++) {
            final String id = cur.get(i);
            StockApi.Quote hit = null;
            for (int k = 0; k < vals.size(); k++) {
                final StockApi.Quote q = vals.get(k);
                if (q == null) continue;
                if ((q.secid != null && q.secid.equals(id)) || (q.code != null && q.code.equals(id))) {
                    hit = q;
                    break;
                }
            }
            if (hit != null) out.add(hit);
        }
        return out;
    }

    /** 简版报价没有 day：拿上证的报价日期补上（供 preopenize / 渲染端判新旧）。 */
    private static void stampDay(List<StockApi.Quote> list, String day) {
        if (list == null || day == null) return;
        for (int i = 0; i < list.size(); i++) {
            StockApi.Quote q = list.get(i);
            if (q != null && (q.day == null || q.day.isEmpty())) q.day = day;
        }
    }

    private static void preopenize(List<StockApi.Quote> list, String sday) {
        if (list == null || sday == null) return;
        for (int i = 0; i < list.size(); i++) {
            StockApi.Quote q = list.get(i);
            if (q == null) continue;
            // 美股指数按美东日期（夜里交易，day 常比 A 股当日早一天）：不能按 A 股交易日平盘化
            if (q.secid != null && q.secid.startsWith("us")) continue;
            if (q.day != null && q.day.length() >= 10 && q.day.compareTo(sday) >= 0) continue;
            if (q.prevClose <= 0d && q.price <= 0d) continue;
            q.price = q.prevClose;
            q.pct = 0d;
            q.change = 0d;
            q.open = 0d;
            q.high = 0d;
            q.low = 0d;
            q.volume = 0d;
            q.amount = 0d;
            q.amplitude = 0d;
            q.turnover = 0d;
            q.volRatio = 0d;
            q.avgPrice = 0d;
            q.outer = 0d;
            q.inner = 0d;
            if (q.bidP != null) java.util.Arrays.fill(q.bidP, 0d);
            if (q.bidV != null) java.util.Arrays.fill(q.bidV, 0d);
            if (q.askP != null) java.util.Arrays.fill(q.askP, 0d);
            if (q.askV != null) java.util.Arrays.fill(q.askV, 0d);
        }
    }

    private static void await(Future<?> f, long deadlineMs) {
        try {
            f.get(Math.max(1L, deadlineMs - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        }
    }

    /** 榜单全量上限（新浪行业 49 / 概念 172，等于不截断）。 */
    private static final int BOARD_ALL = 500;
    /** 界面两行榜单固定取前 6 条。 */
    private static final int BOARD_TOP = 6;

    /** 缓存 key：界面用的「前 6 条」和弹框用的「全量」各一份，一次抓取同时写两个。 */
    private static final String K_SEC_TOP = "sectors6";
    private static final String K_SEC_ALL = "sectorsAll";
    private static final String K_CON_TOP = "concepts6";
    private static final String K_CON_ALL = "conceptsAll";

    /** 板块 / 概念 / 情绪：后台抓，失败退回上次缓存。 */
    private static void slowFetch(Context ctx, AuroraRenderer r, Object lock, Runnable onApplied) {
        List<StockApi.Sector> secTop = null;
        List<StockApi.Sector> conTop = null;
        StockApi.Breadth br = null;
        boolean fresh = false;
        boolean wrote = false;

        // ---- 行业：抓一次全量 → 更新两个 key（前 6 条给界面、全量给弹框） ----
        try {
            final List<StockApi.Sector> all = StockApi.fetchHotSectors(BOARD_ALL);
            if (all != null && !all.isEmpty()) {
                fresh = true;
                wrote = true;
                BoardStore.put(false, all);
                secTop = BoardStore.top(all, BOARD_TOP);
                StockApi.saveSectors(ctx, K_SEC_TOP, secTop);
                StockApi.saveSectors(ctx, K_SEC_ALL, all);
            }
        } catch (Exception ignored) {
        }
        if (secTop == null || secTop.isEmpty()) {
            secTop = cachedTop(ctx, K_SEC_TOP, K_SEC_ALL, "sectors");
            final List<StockApi.Sector> all = cachedAll(ctx, K_SEC_ALL, "sectors");
            BoardStore.put(false, all.isEmpty() ? secTop : all);
        }

        // ---- 概念：同上 ----
        try {
            final List<StockApi.Sector> all = StockApi.fetchHotConcepts(BOARD_ALL);
            if (all != null && !all.isEmpty()) {
                fresh = true;
                wrote = true;
                BoardStore.put(true, all);
                conTop = BoardStore.top(all, BOARD_TOP);
                StockApi.saveSectors(ctx, K_CON_TOP, conTop);
                StockApi.saveSectors(ctx, K_CON_ALL, all);
            }
        } catch (Exception ignored) {
        }
        if (conTop == null || conTop.isEmpty()) {
            conTop = cachedTop(ctx, K_CON_TOP, K_CON_ALL, "concepts");
            final List<StockApi.Sector> all = cachedAll(ctx, K_CON_ALL, "concepts");
            BoardStore.put(true, all.isEmpty() ? conTop : all);
        }

        if (wrote) dropLegacyBoardKeys(ctx);      // 新 key 写好了，旧 key（全量单 key 时代）清掉

        // 落盘时间戳 = 这份数据真正的更新时间（刚抓的就是刚才写的时间）
        final long secAt = firstAt(ctx, K_SEC_TOP, K_SEC_ALL);
        final long conAt = firstAt(ctx, K_CON_TOP, K_CON_ALL);

        try {
            br = StockApi.fetchBreadth();
        } catch (Exception ignored) {
        }
        if (br != null) fresh = true;
        if (br != null) {
            StockApi.saveBreadth(ctx, br);
        } else {
            br = StockApi.loadBreadth(ctx);
        }
        Diag.log(ctx, "slow sec=" + (secTop == null ? 0 : secTop.size()) + " secAt=" + secAt
                + " con=" + (conTop == null ? 0 : conTop.size()) + " conAt=" + conAt
                + " br=" + (br == null ? "null" : (br.up + "/" + br.down))
                + " brAt=" + (br == null ? 0 : br.at));
        if (lock != null) {
            synchronized (lock) {
                applySlow(r, secTop, secAt, conTop, conAt, br);
            }
        } else {
            applySlow(r, secTop, secAt, conTop, conAt, br);
        }
        if (fresh) lastSlowOk = System.currentTimeMillis();
        if (onApplied != null) {
            try {
                onApplied.run();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 界面用：读「前 6 条」key；没有就退回全量 key 自己截，再退回旧 key。 */
    private static List<StockApi.Sector> cachedTop(Context ctx, String key6, String keyAll, String legacy) {
        List<StockApi.Sector> l = StockApi.loadSectors(ctx, key6);
        if (l.isEmpty()) l = StockApi.loadSectors(ctx, keyAll);
        if (l.isEmpty()) l = StockApi.loadSectors(ctx, legacy);
        return BoardStore.top(l, BOARD_TOP);
    }

    /** 弹框用：读全量 key；没有就退回旧 key（旧 key 本来就是全量）。 */
    private static List<StockApi.Sector> cachedAll(Context ctx, String keyAll, String legacy) {
        List<StockApi.Sector> l = StockApi.loadSectors(ctx, keyAll);
        if (l.isEmpty()) l = StockApi.loadSectors(ctx, legacy);
        return l;
    }

    private static void dropLegacyBoardKeys(Context ctx) {
        try {
            ctx.getSharedPreferences(AuroraWallpaperService.PREFS, Context.MODE_PRIVATE)
                    .edit().remove("sectors").remove("concepts").apply();
        } catch (Throwable ignored) {
        }
    }

    private static void applySlow(AuroraRenderer r, List<StockApi.Sector> secs, long secAt,
                                  List<StockApi.Sector> cons, long conAt, StockApi.Breadth br) {
        if (secs != null && !secs.isEmpty()) r.setSectors(secs, secAt);
        if (cons != null && !cons.isEmpty()) r.setConcepts(cons, conAt);
        if (br != null) {
            r.setBreadth(br.up, br.flat, br.down, br.at);
        }
    }

    /** 几个 key 里第一个有写入时间的（界面 6 条 → 全量 → 旧 key）。 */
    private static long firstAt(Context ctx, String... keys) {
        for (int i = 0; i < keys.length; i++) {
            final long at = StockApi.cacheAt(ctx, keys[i]);
            if (at > 0L) return at;
        }
        return 0L;
    }
}
