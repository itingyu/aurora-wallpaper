package com.miya.aurora;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.zip.GZIPInputStream;

/**
 * 新闻抓取（直连 HTTP，不走 prism）。数据源只有一路：华尔街见闻 a-stock-channel 直播。
 *
 * 反爬策略：桌面 Chrome 完整指纹头（sec-ch-ua / sec-fetch-* / priority / Referer）、
 * 同域请求最小间隔 1.2s + 随机抖动、连续失败熔断 10 分钟、只在 TTL 到期才请求。
 *
 * 两条（共用 `score` 服务端筛选）：
 *   1) 增量 `score=2,3`：15 分钟一次，limit 按「距上次更新时间」自适应（10~100），满页续页；冷启动补够 3 天。
 *   2) `score=3`：每天单独拉一次 `limit=30`；本地永久留（不删），只显示最近 30 条。
 * 本地 impStore：score=3 永久、score=2 留 3 天。
 * 个股新闻：东财搜索，只有停在个股页才拉；热榜已停用。
 */
public final class NewsApi {

    public static final int KIND_POLICY = 0;
    public static final int KIND_STOCK = 1;
    public static final int KIND_TOP = 3;        // 华尔街见闻总体要闻（非政策时走中性色 / 利好红 / 利空绿）
    public static final int KIND_HOT = 4;        // 已停用的热榜来源（保留枚举值，无数据）

    public static final class Item {
        public final String title;
        public final String url;
        public final long ts;       // 秒
        public final int kind;
        public final int sent;      // +1 利好 / -1 利空 / 0 中性
        public final String tag;
        public String code = "";   // 个股新闻对应的 6 位代码（政策/行业为空）
        public String body = "";   // 正文/摘要（要闻有；快讯、热榜通常为空，弹框里按需抓）
        public int imp = 0;        // 重要度：2 重要（一般区）/ 3 非常重要（重要区）；0 = 未知

        public Item(String title, String url, long ts, int kind, int sent, String tag) {
            this.title = title;
            this.url = url == null ? "" : url;
            this.ts = ts;
            this.kind = kind;
            this.sent = sent;
            this.tag = tag == null ? "" : tag;
        }
    }

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final long TTL_TOP = 600000L;        // 华尔街见闻总体要闻 10 分钟
    private static final long TTL_HOT = 600000L;        // 今日头条热榜 10 分钟
    private static final int HOT_MAX = 50;              // 已停用的热榜上限
    private static final long TOP_AGE_SEC = 24L * 3600L;  // 总体要闻只留近 1 天
    private static final long TTL_SEARCH = 1200000L;    // 自选个股新闻搜索（每股一次）20 分钟
    /** 是否要拉个股新闻：只有停在个股页才置真（大盘页/资讯模式不拉，省掉每股 1 次的东财搜索）。 */
    private static volatile boolean stockWanted = false;

    public static void setStockWanted(boolean on) {
        stockWanted = on;
    }
    private static final long TTL_IMP = 900000L;        // 要闻（score=2,3 一起）15 分钟一次
    private static final long TTL_IMP3 = 24L * 3600L * 1000L; // score=3 每天单独拉一次
    private static final int IMP3_SHOW_N = 32;          // score=3 只显示最近 32 条（本地永久留、不删）
    private static final int IMP3_PAGE = 32;            // score=3 每天那一拉的 limit
    private static final long IMP2_KEEP_SEC = 3L * 86400L;    // score=2（一般区）保留 3 天（补数据也补够 3 天）
    private static final long IMP3_SEED_AGE = 300L * 86400L;  // score=3 每日抓取不限时间（能追到几个月前）
    private static final int WSC_PAGE = 100;            // 华尔街见闻单页硬上限（limit=200 也只回 100）
    private static final int IMP_PAGE_MIN = 10;         // 一页至少 10 条（15 分钟一轮的默认值）
    private static final int WSC_MAX_PAGES = 5;         // 冷启动/补缺口时最多翻 5 页（≈450 条，24h 全量）
    private static final long WSC_GAP_SEC = 1500L;      // 距上次最新一条超过 25 分钟 → 可能有缺口，往旧补页
    private static final long NEWS_WINDOW = 172800L;    // 搜索新闻只留 2 天内
    private static final long MAX_AGE_SEC = 48L * 3600L;  // 轮播只展示近 2 天（48 小时）的新闻
    private static final long MIN_INTERVAL_MS = 1200L;  // 同一时刻只打一个请求，间隔 ≥1.2s + 抖动
    private static final int COOL_FAILS = 4;            // 连续失败几次熔断
    private static final long COOL_MS = 600000L;        // 熔断 10 分钟

    private static final String[] POLICY_WORDS = {
            "国务院", "国常会", "政治局", "证监会", "央行", "人民银行", "财政部", "发改委", "工信部",
            "商务部", "国资委", "金融监管", "外汇局", "统计局", "能源局", "住建部", "市场监管总局",
            "国家数据局", "上交所", "深交所", "北交所", "中金所", "上期所", "大商所", "郑商所",
            "中期协", "中证指数", "交易所", "通知", "办法", "规定", "意见", "方案", "规划", "试点",
            "监管", "处罚", "立案", "降准", "降息", "LPR", "专项债", "条例", "指引", "目录", "许可",
            "关税", "印发"
    };
    private static final String[] POLICY_POS = {
            "降准", "降息", "减半", "暂免", "免收", "减免", "补贴", "支持", "鼓励", "放宽", "松绑",
            "降费", "减税", "优惠", "试点", "便利", "优化", "降门槛", "扩围", "扩容", "下调手续费"
    };
    private static final String[] POLICY_NEG = {
            "立案", "处罚", "罚没", "警示", "责令改正", "监管措施", "收紧", "限制", "禁止", "退市",
            "风险警示", "暂停", "加征", "反倾销", "制裁", "立案调查", "重点监控"
    };
    private static final String[] CO_POS = {
            "增持", "回购", "中标", "获批", "获受理", "批准", "预增", "扭亏", "大增", "增长", "提价",
            "涨价", "签约", "签订", "战略合作", "分红", "并购", "收购", "重组", "注入", "复牌",
            "胜诉", "纳入", "突破", "量产", "投产", "受益", "回暖", "回升", "续签", "创新高",
            "过会", "注册生效", "买入", "松绑", "扩容", "解除质押", "获豁免"
    };
    private static final String[] CO_NEG = {
            "减持", "立案", "调查", "处罚", "罚没", "警示函", "责令改正", "责令", "违规", "违法",
            "诉讼", "仲裁", "冻结", "预亏", "亏损", "下滑", "退市", "终止上市", "跌停", "风险提示",
            "暂停", "停产", "召回", "解禁", "取消", "撤销", "破产", "重整", "逾期", "违约", "终止",
            "解约", "被查", "通报", "问责", "延期", "辞职", "离任", "爆仓", "警示", "整改", "问询",
            "暴跌", "砍单", "裁员", "关停", "禁止", "限制", "中止审核", "撤回申请", "监管措施"
    };

    private static List<Item> cache = null;
    private static List<Item> searchItems = null;
    private static List<Item> topCache = null;      // 展示用合并列表（重要区 + 一般区，时间倒序）
    private static long searchAt = 0L;
    private static long topAt = 0L;
    private static List<Item> impStore = null;      // score=2,3：score=3 永久留、score=2 留 3 天
    private static long impAt = 0L;                 // 上次成功时间（score=2,3 增量那路）
    private static long sgAt = 0L;                  // score=3 每日那拉上次成功时间
    private static List<Item> hotCache = null;       // 已停用的热榜缓存
    private static long hotAt = 0L;
    private static String lastHotErr = "";
    private static String lastTopErr = "";    // 总体要闻上次错误
    private static String lastSearchErr = "";      // 搜索上次成功时间
    private static String watchSig = "";

    /** 只保护内存字段：锁内只做赋值/拷贝，绝不放网络与文件 IO。 */
    private static final Object LOCK = new Object();
    /** 串行化一次 refresh 的抓取过程：同一时刻只有一个线程在外网取快讯。 */
    private static final Object NET_LOCK = new Object();

    // 反爬节流
    private static long lastReqAt = 0L;
    private static int failStreak = 0;
    private static long coolUntil = 0L;

    private NewsApi() {
    }

    // ---------------------------------------------------------------- 对外

    /** 有缓存先用缓存（没超 TTL 不发请求）；超了才真去抓。失败返回旧缓存。 */

    /** 有缓存先用缓存（没超 TTL 不发请求）；超了才真去抓。失败返回旧缓存。 */
    public static List<Item> getFresh(Context ctx) {
        // 3 天一次的缓存清理（行情内存 TTL / SP / 个股新闻 / 要闻 score=2）：与抓取一样只在入口判一次
        if (StockApi.maybePruneOld(ctx)) pruneOld();
        List<Item> c = loadCached(ctx);
        if (c != null && cacheFresh()) return c;
        synchronized (NET_LOCK) {
            // 排队期间别的线程可能刚刷过 → 再判一次，不重复打接口
            if (!cacheFresh()) refresh(ctx);
        }
        synchronized (LOCK) {
            return cache;
        }
    }

    /** 要闻 15 分钟一轮、score=3 每日一轮，都新鲜才算新鲜（锁内读）。 */
    private static boolean cacheFresh() {
        synchronized (LOCK) {
            if (cache == null) return false;
            final long now = System.currentTimeMillis();
            return now - impAt < TTL_IMP && now - sgAt < TTL_IMP3 && now - searchAt < TTL_SEARCH;
        }
    }

    public static void clear(Context ctx) {
        synchronized (LOCK) {
            cache = null;
            searchItems = null;
            topCache = null;
            hotCache = null;
            impStore = null;
            impAt = 0L;
            sgAt = 0L;
            searchItems = null;
            searchAt = 0L;
            searchAt = 0L;
            topAt = 0L;
            hotAt = 0L;
        }
        try {
            File f = new File(ctx.getFilesDir(), "aurora_news.json");
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {
        }
    }

    /** 顶部“总体”要闻：华尔街见闻 A 股直播（score≥2），时间倒序，画在上证标题上方。 */

    public static List<Item> topItems() {
        synchronized (LOCK) {
            return topCache;
        }
    }

    /** 已停用的热榜（恒返回 null）：界面不再使用。 */

    public static List<Item> hotItems() {
        return null;      // 热榜已停用：恒无数据
    }


    /** 自选个股 → 该股新闻（只有东财按代码搜到的那些，时间倒序；不含行业新闻、不含 7×24 快讯）。 */

    public static Map<String, List<Item>> stockMap() {
        final List<Item> c;
        synchronized (LOCK) {
            c = searchItems;      // 自选个股新闻（东财按代码搜到的），不再从要闻 cache 里筛
        }
        Map<String, List<Item>> m = new HashMap<>();
        if (c == null) return m;
        final long minTs = System.currentTimeMillis() / 1000L - MAX_AGE_SEC;   // 只留近 2 天
        for (Item it : c) {
            if (it.kind != KIND_STOCK || it.code == null || it.code.isEmpty()) continue;
            if (it.ts < minTs) continue;
            addTo(m, it.code, it);
        }
        // 每个股票的列表再按时间倒序（合并后顺序会乱）
        for (List<Item> l : m.values()) {
            Collections.sort(l, new Comparator<Item>() {
                @Override
                public int compare(Item x, Item y) {
                    return Long.compare(y.ts, x.ts);
                }
            });
        }
        return m;
    }

    private static void addTo(Map<String, List<Item>> m, String code, Item it) {
        List<Item> l = m.get(code);
        if (l == null) {
            l = new ArrayList<>();
            m.put(code, l);
        }
        for (Item old : l) {
            if (old.ts == it.ts && old.title.equals(it.title)) return;
        }
        l.add(it);
    }

    public static List<Item> loadCached(Context ctx) {
        synchronized (LOCK) {
            if (cache != null) return cache;
        }
        // 读文件 + 解析 JSON 都在锁外：主线程（onResume / 引擎 onCreate）也会调到，别占着锁做 IO
        try {
            File f = new File(ctx.getFilesDir(), "aurora_news.json");
            if (!f.exists()) return null;
            String s = readText(f);
            JSONObject o = new JSONObject(s);
            final long impAtV = o.optLong("impAt", 0L);
            final long sgAtV = o.optLong("sgAt", 0L);
            final long searchAtV = o.optLong("searchAt", 0L);
            final List<Item> searchV = parseItems(o.optJSONArray("search"));
            List<Item> impUse = parseItems(o.optJSONArray("imp"));
            if (impUse.isEmpty()) {
                // 旧版缓存（一份 top / imp+gen 混着）→ 只认 score>=2（score=1 已不要了）
                final List<Item> old = parseItems(o.optJSONArray("top"));
                final List<Item> oldGen = parseItems(o.optJSONArray("gen"));
                impUse = new ArrayList<Item>();
                for (int i = 0; i < old.size(); i++) {
                    final Item it = old.get(i);
                    if (it.imp >= 2) impUse.add(it);
                }
                for (int i = 0; i < oldGen.size(); i++) {
                    final Item it = oldGen.get(i);
                    if (it.imp >= 2) impUse.add(it);
                }
            }
            synchronized (LOCK) {
                if (cache != null) return cache;   // 另一个线程刚装好
                impStore = impUse;
                impAt = impAtV;
                sgAt = sgAtV;
                searchItems = searchV;
                searchAt = searchAtV;
                topCache = buildVisible(System.currentTimeMillis() / 1000L);
                cache = topCache;
                return cache;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ---------------------------------------------------------------- 抓取

    private static void refresh(Context ctx) {
        final long now = System.currentTimeMillis();
        final long at0, sg0;
        final List<Item> old;
        synchronized (LOCK) {
            at0 = impAt;
            sg0 = sgAt;
            old = impStore;
        }
        boolean ok2 = false, ok3 = false;
        List<Item> nw = null, s3 = null;
        String err = null;
        // score=2,3 增量的那一路：15 分钟一次，自适应 limit，补够 3 天
        if (now - at0 >= TTL_IMP) {
            try {
                nw = fetchBoards(old, at0);
                ok2 = true;
            } catch (Throwable e) {
                err = String.valueOf(e);
            }
        }
        // score=3 每天单独拉一次 limit=30
        if (now - sg0 >= TTL_IMP3) {
            try {
                s3 = fetchWscPage(null, "3", IMP3_SEED_AGE, IMP3_PAGE).items;
                ok3 = true;
            } catch (Throwable e) {
                if (err == null) err = String.valueOf(e);
            }
        }
        // ---- 自选个股新闻（东财按 6 位代码搜，每股 1 次请求）：10 分钟一轮，自选变了立刻重来 ----
        final List<String> watch = StockApi.loadWatchlist(ctx);
        final List<String> codes = new ArrayList<String>();
        final Map<String, String> names = new HashMap<String, String>();
        final StringBuilder sig = new StringBuilder();
        for (int i = 0; i < watch.size(); i++) {
            final String sid = watch.get(i);
            if (sid == null) continue;
            final String cd = sid.replaceAll("[^0-9]", "");
            if (cd.length() != 6) continue;
            codes.add(cd);
            final String nm = StockApi.loadWatchName(ctx, sid);
            if (nm != null && !nm.isEmpty()) names.put(cd, nm);
            sig.append(cd).append(',');
        }
        final boolean watchChanged = !sig.toString().equals(watchSig);
        long searchAt0;
        synchronized (LOCK) {
            searchAt0 = watchChanged ? 0L : searchAt;
        }
        boolean okS = false;
        List<Item> searchNew = null;
        String searchErr = null;
        if (stockWanted && now - searchAt0 >= TTL_SEARCH) {
            final List<Item> out = new ArrayList<Item>();
            String e0 = null;
            for (int i = 0; i < codes.size(); i++) {
                try {
                    out.addAll(search(codes.get(i), names.get(codes.get(i)), KIND_STOCK));
                } catch (Throwable e) {
                    if (e0 == null) e0 = String.valueOf(e);
                }
            }
            if (codes.isEmpty() || e0 == null) {
                searchNew = out;
                okS = true;
            } else {
                searchErr = e0;
            }
        }
        final int storeSize, visSize;
        synchronized (LOCK) {
            if (watchChanged) {
                watchSig = sig.toString();
                searchAt = 0L;                 // 自选变了 → 下一轮立刻重搜
            }
            if (okS) {
                searchItems = searchNew;
                searchAt = now;
            }
            if (ok2) {
                impStore = nw;
                impAt = now;
            }
            if (ok3) {
                impStore = mergeImp(impStore, s3);
                sgAt = now;
            }
            if (ok2 || ok3) lastTopErr = "";
            else if (err != null) lastTopErr = err;
            topCache = buildVisible(now / 1000L);
            cache = topCache;
            storeSize = impStore == null ? -1 : impStore.size();
            visSize = topCache == null ? -1 : topCache.size();
        }
        if (ok2 || ok3) saveCache(ctx);
        try {
            Diag.log(ctx, "news refresh ok2=" + ok2 + " ok3=" + ok3 + " store=" + storeSize
                    + " vis=" + visSize + " err=" + lastTopErr);
        } catch (Throwable ignored) {
        }
    }

    /** 一页要闻的解析结果（nextCursor 是往旧翻页的游标）。 */
    private static final class WscPage {
        final List<Item> items = new ArrayList<Item>();
        String nextCursor = "";
    }

    /**
     * 重要区（score≥2）：
     *   1) 每小时这一页：score=2,3 最新 100 条；
     *   2) 本地还没有 score=3（首次装/清过缓存）时先补：近 100 条 score=3（能追到几个月前，
     *      不限 30 天，过期不删只不显示），再补近 3 天 score=2（翻页直到超过 3 天，最多 4 页）。
     * 合并后 score=3 永久留存、score=2 只留 3 天。
     */
    /** 自适应 limit：按距上次更新的分钟数（总量约 0.30 条/分钟，给 1.8 倍余量），10~100 条。 */
    private static int adaptiveLimit(long gapMs) {
        final double mins = Math.max(15.0, gapMs / 60000.0);
        int n = (int) Math.ceil(mins * 0.30 * 1.8);
        if (n < IMP_PAGE_MIN) n = IMP_PAGE_MIN;
        if (n > WSC_PAGE) n = WSC_PAGE;
        return n;
    }

    private static long newestScore3(List<Item> l) {
        long t = 0L;
        if (l != null) {
            for (int i = 0; i < l.size(); i++) {
                final Item it = l.get(i);
                if (it != null && it.imp >= 3 && it.ts > t) t = it.ts;
            }
        }
        return t;
    }

    /**
     * 要闻增量（score=2 和 3 一起拉，一块补数据）：15 分钟一轮，
     * limit 按「距上次更新时间」自适应（`adaptiveLimit`，下限 10），满页（被截断）或还没补到
     * 上次成功时间就顺 cursor 续页（≤6 页）；冷启动一路补够 3 天。
     * score=3 的老条目由每日那一拉负责（`refresh` 里另一路）。
     */
    private static List<Item> fetchBoards(List<Item> old, long lastOk) throws Exception {
        final long now = System.currentTimeMillis();
        final long nowSec = now / 1000L;
        final boolean cold = old == null || old.isEmpty() || lastOk <= 0L;
        final int lim = cold ? WSC_PAGE : adaptiveLimit(now - lastOk);
        final long needTo = cold ? nowSec - IMP2_KEEP_SEC : lastOk / 1000L;
        final List<Item> fresh = new ArrayList<Item>();
        WscPage page = fetchWscPage(null, "2,3", IMP2_KEEP_SEC, lim);
        fresh.addAll(page.items);
        long oldest = page.items.isEmpty() ? Long.MAX_VALUE : page.items.get(page.items.size() - 1).ts;
        int pages = 1;
        while (pages < 6 && page.nextCursor != null && !page.nextCursor.isEmpty()) {
            if (page.items.size() < lim) break;      // 这页都没满 → 后面没有了
            if (oldest <= needTo) break;             // 已补到目标时间（上次成功 / 三天前）
            WscPage nx;
            try {
                nx = fetchWscPage(page.nextCursor, "2,3", IMP2_KEEP_SEC, lim);
            } catch (Exception e) {
                break;
            }
            if (nx.items.isEmpty()) break;
            fresh.addAll(nx.items);
            pages++;
            final long last = nx.items.get(nx.items.size() - 1).ts;
            if (last >= oldest) break;
            oldest = last;
            page = nx;
        }
        return mergeImp(old, fresh);
    }

    /** 合并：score=3 永久留（不删，展示只给最近 30 条）；score=2 只留 3 天。 */
    private static List<Item> mergeImp(List<Item> old, List<Item> fresh) {
        final long minSec2 = System.currentTimeMillis() / 1000L - IMP2_KEEP_SEC;
        final java.util.LinkedHashMap<String, Item> m = new java.util.LinkedHashMap<String, Item>();
        final HashSet<String> titles = new HashSet<String>();
        for (int pass = 0; pass < 2; pass++) {
            final List<Item> src = pass == 0 ? fresh : old;
            if (src == null) continue;
            for (int i = 0; i < src.size(); i++) {
                final Item it = src.get(i);
                if (it == null) continue;
                if (it.imp < 3 && it.ts < minSec2) continue;
                final String k = wscKey(it);
                if (m.containsKey(k) || !titles.add(it.title)) continue;
                m.put(k, it);
            }
        }
        return sortDesc(m);
    }

    private static List<Item> sortDesc(java.util.LinkedHashMap<String, Item> m) {
        final List<Item> out = new ArrayList<Item>(m.values());
        Collections.sort(out, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return a.ts == b.ts ? 0 : (a.ts < b.ts ? 1 : -1);
            }
        });
        return out;
    }

    /** 展示列表：score=3 只显示最近 30 条（本地不删）、score=2 只显示近 3 天。 */
    private static List<Item> buildVisible(long nowSec) {
        final List<Item> out = new ArrayList<Item>();
        final List<Item> imp = impStore;
        if (imp != null) {
            int s3 = 0;
            for (int i = 0; i < imp.size(); i++) {
                final Item it = imp.get(i);
                if (it == null) continue;
                if (it.imp >= 3) {
                    if (s3 < IMP3_SHOW_N) {          // imp 已按时间倒序，前 30 条就是最近 30 条
                        out.add(it);
                        s3++;
                    }
                } else if (it.ts >= nowSec - IMP2_KEEP_SEC) {
                    out.add(it);
                }
            }
        }
        Collections.sort(out, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return a.ts == b.ts ? 0 : (a.ts < b.ts ? 1 : -1);
            }
        });
        return out;
    }

    private static String wscKey(Item it) {
        return it.url != null && !it.url.isEmpty() ? it.url : it.title;
    }

    /**
     * 华尔街见闻 A 股直播一页：cursor 空取最新页；score 是服务端重要度过滤（"1" / "2" / "3" / "2,3"）；
     * maxAgeSec 之后的条目才要。score: 2 重要 / 3 非常重要。
     */
    private static WscPage fetchWscPage(String cursor, String score, long maxAgeSec, int limit) throws Exception {
        final int lim = limit <= 0 ? WSC_PAGE : Math.min(limit, WSC_PAGE);
        String url = "https://api-one-wscn.awtmt.com/apiv1/content/lives?"
                + "channel=a-stock-channel&client=pc&limit=" + lim
                + (score == null || score.isEmpty() ? "" : "&score=" + score)
                + (cursor == null || cursor.isEmpty() ? "" : "&cursor=" + cursor);
        String body = httpGet(url, "https://wallstreetcn.com/");
        JSONObject data = new JSONObject(body).optJSONObject("data");
        if (data == null) throw new IllegalStateException("wsc data");
        JSONArray arr = data.optJSONArray("items");
        if (arr == null) throw new IllegalStateException("wsc items");
        final WscPage page = new WscPage();
        page.nextCursor = data.optString("next_cursor", "");
        final long minTs = System.currentTimeMillis() / 1000L - maxAgeSec;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            final int sc = o.optInt("score", 1);
            if (sc < 1) continue;
            long ts = o.optLong("display_time", 0L);
            if (ts <= 0 || ts < minTs) continue;
            String title = clean(o.optString("title", ""));
            if (title.isEmpty()) {
                String t = clean(o.optString("content_text", ""));
                int cut = t.indexOf('。');
                if (cut > 4) t = t.substring(0, cut);
                if (t.length() > 110) {
                    int c2 = -1;
                    for (int k = 108; k >= 40; k--) {
                        char ch = t.charAt(k);
                        if (ch == '，' || ch == '；' || ch == '、' || ch == '。') { c2 = k; break; }
                    }
                    t = t.substring(0, c2 > 0 ? c2 : 110);
                }
                title = t;
            }
            if (title.isEmpty() || !seen.add(title)) continue;
            String u = o.optString("uri", "");
            if (u.isEmpty()) u = "https://wallstreetcn.com/livenews/" + o.optLong("id", 0L);
            int sp = sentPolicy(title);
            int kind = (isPolicy(title) || sp != 0) ? KIND_POLICY : KIND_TOP;
            int sent = kind == KIND_POLICY ? sp : sentCompany(title);
            Item item = new Item(title, u, ts, kind, sent, "");
            item.imp = sc;
            String ct = ArticleReader.tidyText(o.optString("content_text", ""));
            if (!ct.isEmpty()) {
                if (ct.length() > 1200) ct = ct.substring(0, 1200) + "…";
                item.body = ct;
            }
            page.items.add(item);
        }
        return page;
    }

    /** 东财搜索新闻（JSONP）：keyword 传代码或行业名。 */
    private static List<Item> search(String keyword, String mustContain, int kind) throws Exception {
        String param = "{\"uid\":\"\",\"keyword\":\"" + keyword + "\",\"type\":[\"cmsArticleWebOld\"],"
                + "\"client\":\"web\",\"clientType\":\"web\",\"clientVersion\":\"curr\","
                + "\"param\":{\"cmsArticleWebOld\":{\"searchScope\":\"default\",\"sort\":\"default\","
                + "\"pageIndex\":1,\"pageSize\":10,\"preTag\":\"\",\"postTag\":\"\"}}}";
        String url = "https://search-api-web.eastmoney.com/search/jsonp?cb=cb&param="
                + URLEncoder.encode(param, "UTF-8");
        String body = httpGet(url, "https://so.eastmoney.com/");
        int a = body.indexOf('(');
        int b = body.lastIndexOf(')');
        if (a < 0 || b <= a) throw new IllegalStateException("jsonp");
        JSONObject root = new JSONObject(body.substring(a + 1, b));
        JSONArray arr = root.getJSONObject("result").getJSONArray("cmsArticleWebOld");
        long minTs = System.currentTimeMillis() / 1000L - NEWS_WINDOW;
        List<Item> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String title = clean(o.optString("title", ""));
            if (title.isEmpty()) continue;
            long ts = parseTime(o.optString("date", ""), false);
            if (ts <= 0 || ts < minTs) continue;
            String u = o.optString("url", "");
            if (u.startsWith("//")) u = "https:" + u;
            Item it = new Item(title, u, ts, kind, sentCompany(title), mustContain == null ? "" : mustContain);
            if (kind == KIND_STOCK && keyword != null && keyword.length() == 6) it.code = keyword;
            out.add(it);
        }
        return out;
    }


    // ---------------------------------------------------------------- 反爬 HTTP

    private static String httpGet(String urlStr, String referer) throws Exception {
        if (System.currentTimeMillis() < coolUntil) throw new IllegalStateException("cooling");
        long wait = lastReqAt + MIN_INTERVAL_MS + (long) (Math.random() * 600) - System.currentTimeMillis();
        if (wait > 0) Thread.sleep(wait);
        lastReqAt = System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            conn.setRequestProperty("Accept-Encoding", "gzip, deflate");
            conn.setRequestProperty("sec-ch-ua",
                    "\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"");
            conn.setRequestProperty("sec-ch-ua-mobile", "?0");
            conn.setRequestProperty("sec-ch-ua-platform", "\"Windows\"");
            conn.setRequestProperty("Sec-Fetch-Dest", "empty");
            conn.setRequestProperty("Sec-Fetch-Mode", "cors");
            conn.setRequestProperty("Sec-Fetch-Site", "same-site");
            conn.setRequestProperty("priority", "u=1, i");
            if (referer != null) conn.setRequestProperty("Referer", referer);
            int code = conn.getResponseCode();
            if (code != 200) throw new java.io.IOException("http " + code);
            InputStream in = conn.getInputStream();
            if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) in = new GZIPInputStream(in);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            failStreak = 0;
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            failStreak++;
            if (failStreak >= COOL_FAILS) {
                coolUntil = System.currentTimeMillis() + COOL_MS;
                failStreak = 0;
            }
            throw e;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ---------------------------------------------------------------- 工具

    /**
     * 定时清（3 天一次，由 {@link StockApi#maybePruneOld} 触发）：<br>
     * - 个股新闻 searchItems：只留 3 天内（界面最多看 48 小时）；<br>
     * - 要闻 impStore：score=2 超过 3 天删掉；<b>score=3 永久保留、不清</b>（用户要求）。
     */
    static void pruneOld() {
        try {
            final long cutSec = System.currentTimeMillis() / 1000L - IMP2_KEEP_SEC;
            synchronized (LOCK) {
                if (searchItems != null) {
                    final java.util.ArrayList<Item> keep = new java.util.ArrayList<Item>();
                    for (Item it : searchItems) {
                        if (it != null && it.ts >= cutSec) keep.add(it);
                    }
                    searchItems = keep.isEmpty() ? null : keep;
                }
                if (impStore != null) {
                    final java.util.ArrayList<Item> keep = new java.util.ArrayList<Item>();
                    for (Item it : impStore) {
                        if (it == null) continue;
                        if (it.imp >= 3 || it.ts >= cutSec) keep.add(it);   // score=3 永久留
                    }
                    impStore = keep.isEmpty() ? null : keep;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isPolicy(String title) {
        for (String w : POLICY_WORDS) if (title.contains(w)) return true;
        return false;
    }

    private static int sentPolicy(String t) {
        boolean p = false, n = false;
        for (String w : POLICY_POS) if (t.contains(w)) { p = true; break; }
        for (String w : POLICY_NEG) if (t.contains(w)) { n = true; break; }
        if (p && !n) return 1;
        if (n && !p) return -1;
        return 0;
    }

    private static int sentCompany(String t) {
        boolean p = false, n = false;
        for (String w : CO_POS) if (t.contains(w)) { p = true; break; }
        for (String w : CO_NEG) if (t.contains(w)) { n = true; break; }
        if (p && !n) return 1;
        if (n && !p) return -1;
        return 0;
    }

    private static Set<String> stockCodes(String stockList) {
        Set<String> out = new HashSet<>();
        if (stockList == null || stockList.length() < 4) return out;
        try {
            JSONArray a = new JSONArray(stockList);
            for (int i = 0; i < a.length(); i++) {
                String s = a.optString(i, "");
                int dot = s.indexOf('.');
                if (dot <= 0) continue;
                String cd = s.substring(dot + 1);
                if (cd.length() == 6) out.add(cd);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("<em>", "").replace("</em>", "")
                .replace("<b>", "").replace("</b>", "").trim();
    }

    private static long parseTime(String s, boolean withTime) {
        try {
            SimpleDateFormat f = new SimpleDateFormat(withTime ? "yyyy-MM-dd HH:mm:ss" : "yyyy-MM-dd HH:mm:ss",
                    Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
            java.util.Date d = f.parse(s.trim());
            return d == null ? 0L : d.getTime() / 1000L;
        } catch (Throwable t) {
            return 0L;
        }
    }



    /**
     * 已停用：今日头条热榜抓取（保留代码，不再调用）。
     * 独立请求（不走 httpGet），失败不影响要闻的共享熔断。
     */
    private static List<Item> fetchToutiao() throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(
                    "https://www.toutiao.com/hot-event/hot-board/?origin=toutiao_pc").openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setRequestProperty("Accept-Encoding", "gzip");
            conn.setRequestProperty("Referer", "https://www.toutiao.com/");
            final int code = conn.getResponseCode();
            if (code != 200) throw new java.io.IOException("tt http " + code);
            InputStream in = conn.getInputStream();
            if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) in = new GZIPInputStream(in);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            JSONObject root = new JSONObject(new String(bo.toByteArray(), "UTF-8"));
            JSONArray arr = root.optJSONArray("data");
            if (arr == null) throw new IllegalStateException("tt no data");
            final long nowSec = System.currentTimeMillis() / 1000L;
            List<Item> out = new ArrayList<Item>();
            for (int i = 0; i < arr.length() && out.size() < HOT_MAX; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String title = o.optString("Title", "").trim();
                if (title.isEmpty()) continue;
                String heat = fmtHeat(o.optLong("HotValue", 0L));
                out.add(new Item(title, o.optString("Url", ""), nowSec, KIND_HOT, 0, heat));
            }
            return out;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 热度值 → 「845万」「1.2亿」。 */
    private static String fmtHeat(long v) {
        if (v <= 0) return "";
        if (v >= 100000000L) return String.format(Locale.US, "%.1f亿", v / 100000000.0);
        if (v >= 10000L) return Math.round(v / 10000.0) + "万";
        return String.valueOf(v);
    }

    // ---------------------------------------------------------------- 落盘

    private static void saveCache(Context ctx) {
        final long impAtV, sgAtV, searchAtV;
        final List<Item> impV, searchV;
        synchronized (LOCK) {
            impAtV = impAt;
            sgAtV = sgAt;
            searchAtV = searchAt;
            impV = impStore;
            searchV = searchItems;
        }
        try {
            JSONObject o = new JSONObject();
            o.put("impAt", impAtV);
            o.put("sgAt", sgAtV);
            o.put("imp", toJson(impV));       // score=3 永久 + score=2 三天
            o.put("search", toJson(searchV)); // 自选个股新闻
            o.put("searchAt", searchAtV);
            File f = new File(ctx.getFilesDir(), "aurora_news.json");
            FileOutputStream fo = new FileOutputStream(f);
            fo.write(o.toString().getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {
        }
    }

    private static JSONArray toJson(List<Item> l) throws Exception {
        JSONArray a = new JSONArray();
        if (l != null) {
            for (Item it : l) {
                JSONArray x = new JSONArray();
                x.put(it.title);
                x.put(it.url);
                x.put(it.ts);
                x.put(it.kind);
                x.put(it.sent);
                x.put(it.tag);
                x.put(it.code == null ? "" : it.code);
                x.put(it.body == null ? "" : it.body);
                x.put(it.imp);
                a.put(x);
            }
        }
        return a;
    }

    private static List<Item> parseItems(JSONArray a) {
        List<Item> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONArray x = a.optJSONArray(i);
            if (x == null || x.length() < 6) continue;
            Item it = new Item(x.optString(0, ""), x.optString(1, ""), x.optLong(2, 0L),
                    x.optInt(3, 0), x.optInt(4, 0), x.optString(5, ""));
            it.code = x.optString(6, "");
            it.body = x.optString(7, "");
            it.imp = x.optInt(8, 0);
            out.add(it);
        }
        return out;
    }

    private static String readText(File f) throws Exception {
        FileInputStream fi = new FileInputStream(f);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = fi.read(buf)) > 0) bo.write(buf, 0, n);
        fi.close();
        return new String(bo.toByteArray(), "UTF-8");
    }
}
