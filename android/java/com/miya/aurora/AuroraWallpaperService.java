package com.miya.aurora;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.os.Build;
import android.service.wallpaper.WallpaperService;
import android.view.MotionEvent;
import android.view.SurfaceHolder;

public class AuroraWallpaperService extends WallpaperService {

    static final String PREFS = "aurora";
    /** Extra Shanghai Composite statistics for the wallpaper info lines. */
    static String[] buildIndexStats(StockApi.Quote q) {
        if (q == null) return null;
        String l1 = String.format(java.util.Locale.US,
                "今开 %.2f   最高 %.2f   最低 %.2f   昨收 %.2f",
                q.open, q.high, q.low, q.prevClose);
        // 第二行：均价 / 量比 / 换手 / 振幅（成交额已在大盘条里）
        String l2 = String.format(java.util.Locale.US,
                "均价 %.2f   量比 %.2f   换手 %.2f%%   振幅 %.2f%%",
                q.avgPrice, q.volRatio, q.turnover, q.amplitude);
        return new String[]{l1, l2};
    }

    /** 新闻循环的检查节拍：每 2 分钟醒一次读缓存；TTL（10 分钟）没到就是缓存命中，不发任何请求。 */
    private static final long NEWS_TICK_MS = 120000L;

    static final String KEY_THEME = "theme";

    @Override
    public Engine onCreateEngine() {
        return new AuroraEngine();
    }

    private class AuroraEngine extends Engine
            implements SharedPreferences.OnSharedPreferenceChangeListener {

        private final AuroraRenderer renderer = new AuroraRenderer();
        private final Object lock = new Object();
        private final SharedPreferences prefs;
        private final SharedPreferences uiPrefs;
        private final SharedPreferences.OnSharedPreferenceChangeListener uiListener;

        private Thread thread;
        private Thread marketThread;
        private Thread newsThread;
        private volatile boolean surfaceReady = false;
        private volatile boolean visible = false;
        private volatile boolean marketLink = false;
        private volatile boolean chartOnly = false;
        private volatile boolean manualRefresh = false;   // 手动刷新：下一轮无视交易时段与 TTL，强制重抓
        private volatile int lastUiMode = 0;   // 上一次显示模式，用于「资讯→行情」时立刻恢复拉取
        private volatile int autoModeState = -1;   // 上次自动切换判定的时段状态（1 窗口内 / 0 窗口外），-1 未判
        private volatile String autoModeDay = "";  // 上次判定所在日期，过天重新判定一次
        private volatile float xOffset = 0.5f;
        private long startNs = System.nanoTime();
        private float baseTime = 0f;
        private boolean drawLogged = false;
        private int errCount = 0;
        // 渲染性能：优先硬件画布；帧耗时统计（仅渲染线程读写）
        private boolean useHwCanvas = true;
        private int hwFailLogged = 0;
        private int hwErrCount = 0;
        private int statFrames = 0;
        private long statSumNs = 0L, statMaxNs = 0L, statLogMs = 0L;
        private int statSlow = 0;
        // 动效 tick 走自己的 HandlerThread：不再借主线程 looper（动效期间 30 次/秒唤醒主线程）
        private final android.os.HandlerThread animThread = new android.os.HandlerThread("aurora-anim");
        private final android.os.Handler animHandler = new android.os.Handler(animLooper());

        private android.os.Looper animLooper() {
            animThread.start();
            return animThread.getLooper();
        }
        private final Object drawLock = new Object();
        private boolean dirty = true;
        // ---- 0.0.2 动效 ----
        private android.hardware.SensorManager sensorMgr;
        private android.hardware.Sensor tiltSensor;
        private boolean sensorOn = false;
        private float tiltSX = 0f, tiltSY = 0f;
        private float tiltSentX = 9f, tiltSentY = 9f;
        private boolean tickPosted = false;
        private boolean tiltLogged = false;
        private final Runnable tickRunnable = new Runnable() {
            public void run() {
                tickPosted = false;
                requestDraw();
            }
        };
        private final android.hardware.SensorEventListener tiltListener =
                new android.hardware.SensorEventListener() {
            @Override
            public void onSensorChanged(android.hardware.SensorEvent event) {
                if (!visible) return;
                if (!tiltLogged) {
                    tiltLogged = true;
                    Diag.log(getApplicationContext(), "tilt first " + event.values[0] + "," + event.values[1]);
                }
                final int ty = event.sensor.getType();
                if (ty != android.hardware.Sensor.TYPE_GRAVITY
                        && ty != android.hardware.Sensor.TYPE_ACCELEROMETER) return;
                float nx = event.values[0] / 5.0f;
                float ny = (9.81f - event.values[1]) / 5.0f;
                if (nx > 1f) nx = 1f; else if (nx < -1f) nx = -1f;
                if (ny > 1f) ny = 1f; else if (ny < -1f) ny = -1f;
                tiltSX += (nx - tiltSX) * 0.30f;
                tiltSY += (ny - tiltSY) * 0.30f;
                if (Math.abs(tiltSX - tiltSentX) > 0.02f || Math.abs(tiltSY - tiltSentY) > 0.02f) {
                    tiltSentX = tiltSX;
                    tiltSentY = tiltSY;
                    boolean need;
                    synchronized (lock) {
                        renderer.setTilt(tiltSX, tiltSY);
                        need = renderer.usesParallax();   // 场景模式没有视差 → 倾斜不必重绘
                    }
                    if (need) requestDraw();
                }
            }

            @Override
            public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {
            }
        };

        AuroraEngine() {
            renderer.setItemOpener(new AuroraNews.ItemOpener() {
                public void openNewsItem(NewsApi.Item item) {
                    openNewsDialog(item);
                }
            });
            prefs = AuroraWallpaperService.this.getSharedPreferences(PREFS, MODE_PRIVATE);
            renderer.setTheme(prefs.getInt(KEY_THEME, 0));
            renderer.setChartMode(StockApi.loadChartMode(AuroraWallpaperService.this));
            StockBg.ensureBgReady(AuroraWallpaperService.this);
            renderer.setBgImagePath(StockBg.bgImageFile(AuroraWallpaperService.this).getAbsolutePath());
            renderer.setBgMode(StockBg.loadBgMode(AuroraWallpaperService.this));
            renderer.setScene(renderer.getBgMode() == 2,
                    !StockBg.isCustomBg(AuroraWallpaperService.this));
            lastUiMode = StockApi.loadUiMode(AuroraWallpaperService.this);
            renderer.setUiMode(lastUiMode);
            renderer.setNewsEnabled(StockApi.loadNewsOn(AuroraWallpaperService.this));
            try {
                String snap = SnapStore.read(AuroraWallpaperService.this);
                if (snap != null) renderer.restoreSnapshot(snap);
            } catch (Throwable ignored) {
            }
            // 快照里可能留着已删掉的自选 / 顺序已变：一律按当前自选 id 裁一遍（不按位置）
            try {
                final java.util.List<String> wids0 = StockApi.loadWatchlist(AuroraWallpaperService.this);
                renderer.retainWatchlist(wids0);
                if (wids0.isEmpty()) {
                    renderer.setWatchlist(new java.util.ArrayList<StockApi.Quote>());
                    renderer.setWatchSimple(new java.util.ArrayList<StockApi.Quote>());
                }
            } catch (Throwable ignored) {
            }
            marketLink = true;   // 壁纸固定联动上证分时
            chartOnly = true;
            prefs.registerOnSharedPreferenceChangeListener(this);
            // App 预览里点了「背景 / 模式」按钮 → 壁纸端立刻跟着换，不用等引擎重建
            uiPrefs = AuroraWallpaperService.this.getSharedPreferences("aurora_ui", MODE_PRIVATE);
            uiListener = new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override
                public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
                    if ("chart_mode".equals(key)) {
                        int m = StockApi.loadChartMode(AuroraWallpaperService.this);
                        synchronized (lock) {
                            renderer.setChartMode(m);
                        }
                        requestDraw();
                        requestDrawAnim();
                        Diag.log(getApplicationContext(), "ui pref chart_mode -> " + m);
                    } else if ("compact_mode".equals(key) || "ui_mode".equals(key)) {
                        final int um = StockApi.loadUiMode(AuroraWallpaperService.this);
                        synchronized (lock) {
                            renderer.setUiMode(um);
                        }
                        requestDraw();
                        final int prevMode = lastUiMode;
                        lastUiMode = um;
                        if (prevMode != um && um != 3 && visible) {
                            // 退出资讯 → 立刻恢复拉取（TTL 缓存里没过期的数据直接复用，不重复请求）
                            stopMarketLoop();
                            startMarketLoop();
                            Diag.log(getApplicationContext(), "leave hidden -> resume market");
                        }
                        Diag.log(getApplicationContext(), "ui pref mode -> " + um);
                    } else if ("news_on".equals(key)) {
                        final boolean on = StockApi.loadNewsOn(AuroraWallpaperService.this);
                        synchronized (lock) {
                            renderer.setNewsEnabled(on);
                        }
                        requestDraw();
                        if (on) {
                            stopNewsLoop();
                            if (visible) startNewsLoop();
                        } else {
                            stopNewsLoop();
                        }
                        Diag.log(getApplicationContext(), "ui pref news_on -> " + on);
                    } else if ("manual_refresh".equals(key)) {
                        // App 预览里点了「刷新」→ 壁纸端同步强制重抓一轮
                        manualRefresh = true;
                        NewsApi.clear(getApplicationContext());   // 快讯也一起强制重抓
                        stopMarketLoop();
                        if (visible) startMarketLoop();
                        if (visible) {
                            stopNewsLoop();
                            startNewsLoop();
                        }
                        Diag.log(getApplicationContext(), "manual refresh from app");
                    } else if ("bg_mode".equals(key) || "bg_image_ver".equals(key)
                            || "bg_custom".equals(key) || "bg_builtin".equals(key)) {
                        syncBg();
                        Diag.log(getApplicationContext(), "ui pref " + key);
                    }
                }
            };
            uiPrefs.registerOnSharedPreferenceChangeListener(uiListener);
            StockCalendar.ensureTradeCalendar(getApplicationContext());   // 联网更新交易日历（一天一次）
            autoModeTick();   // 起来先按交易时段对一次模式
            try {
                sensorMgr = (android.hardware.SensorManager)
                        AuroraWallpaperService.this.getSystemService(android.content.Context.SENSOR_SERVICE);
                if (sensorMgr != null) {
                    tiltSensor = sensorMgr.getDefaultSensor(android.hardware.Sensor.TYPE_GRAVITY);
                    if (tiltSensor == null) {
                        tiltSensor = sensorMgr.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER);
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        /** 自动模式：交易时段（含前后 10 分钟）切行情；其余时间切资讯。
         *  只在「时段状态变化」（含过天）时动手一次，中途手动改模式不会被反复覆盖。 */
        private void autoModeTick() {
            try {
                final boolean inWin = StockCalendar.inAutoShowWindow();
                final java.util.Calendar c = java.util.Calendar.getInstance();
                final String day = c.get(java.util.Calendar.YEAR) + "-" + c.get(java.util.Calendar.MONTH) + "-"
                        + c.get(java.util.Calendar.DAY_OF_MONTH);
                final int st = inWin ? 1 : 0;
                if (st == autoModeState && day.equals(autoModeDay)) return;
                autoModeState = st;
                autoModeDay = day;
                final int cur = StockApi.loadUiMode(AuroraWallpaperService.this);
                if (inWin) {
                    if (cur == 3) {
                        StockApi.saveUiMode(AuroraWallpaperService.this, 0);
                        Diag.log(getApplicationContext(), "auto mode: trading window -> 行情 (was 资讯)");
                    }
                } else {
                    if (cur != 3) {
                        StockApi.saveUiMode(AuroraWallpaperService.this, 3);
                        Diag.log(getApplicationContext(), "auto mode: off-window -> 资讯 (was " + cur + ")");
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        private void syncBg() {
            synchronized (lock) {
                final int b = StockBg.loadBgMode(AuroraWallpaperService.this);
                renderer.setBgMode(b);
                renderer.setBgImagePath(StockBg.bgImageFile(AuroraWallpaperService.this).getAbsolutePath());
                renderer.reloadBgImage();
                renderer.setScene(b == 2, !StockBg.isCustomBg(AuroraWallpaperService.this));
            }
            requestDraw();
            requestDrawAnim();
            // 场景模式不视差：切背景后重新判断要不要传感器（切到场景就停，切回普通背景再开）
            if (visible) {
                stopSensor();
                startSensor();
            }
        }

        @Override
        public void onCreate(SurfaceHolder surfaceHolder) {
            super.onCreate(surfaceHolder);
            setTouchEventsEnabled(true);
            Diag.log(getApplicationContext(), "engine.onCreate");
            try {
                java.util.List<NewsApi.Item> nc = NewsApi.loadCached(getApplicationContext());
                java.util.List<NewsApi.Item> tp = NewsApi.topItems();
                java.util.List<NewsApi.Item> ht = NewsApi.hotItems();
                if ((nc != null && !nc.isEmpty()) || (tp != null && !tp.isEmpty())
                        || (ht != null && !ht.isEmpty())) {
                    synchronized (lock) {
                        renderer.setNews(tp);
                        renderer.setHot(ht);
                        renderer.setStockNews(NewsApi.stockMap());
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
            if (KEY_THEME.equals(key)) {
                int theme = sharedPreferences.getInt(KEY_THEME, 0);
                synchronized (lock) {
                    renderer.setTheme(theme);
                }
                requestDraw();
            } else if (StockApi.KEY_WATCHLIST.equals(key)) {
                // 自选被改（删光 / 删掉某只）：立刻把不在自选里的行情从壁纸里剔掉，不等下一轮抓取
                boolean needFetch;
                {
                    final java.util.List<String> idsNow = StockApi.loadWatchlist(AuroraWallpaperService.this);
                    synchronized (lock) {
                        if (idsNow.isEmpty()) {
                            renderer.setWatchlist(new java.util.ArrayList<StockApi.Quote>());
                            renderer.setWatchSimple(new java.util.ArrayList<StockApi.Quote>());
                        } else renderer.retainWatchlist(idsNow);
                        needFetch = !renderer.watchlistCovers(idsNow);
                    }
                    requestDraw();
                    requestDrawAnim();
                }
                // 新加了自选：立刻强制拉一轮（闭市也拉，否则要等到开盘才显示）
                if (needFetch) manualRefresh = true;
                // watchlist edited in the popup -> refetch now so the wallpaper updates
                stopMarketLoop();
                if (visible) startMarketLoop();
            }
            // market_link / chart_only 两个开关已废弃：壁纸固定显示上证分时图
        }

        @Override
        public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            surfaceReady = true;
            Diag.log(getApplicationContext(), "onSurfaceCreated");
            requestDraw();
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
            Diag.log(getApplicationContext(), "onSurfaceChanged " + width + "x" + height);
            synchronized (lock) {
                renderer.resize(width, height);
            }
            requestDraw();
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            surfaceReady = false;
            stopLoop();
            synchronized (lock) {
                renderer.releaseCaches();
            }
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            super.onVisibilityChanged(visible);
            Diag.log(getApplicationContext(), "onVisibilityChanged " + visible);
            this.visible = visible;
            if (visible) {
                startLoop();
                startSensor();
                requestDraw();
                startNewsLoop();
                if (marketLink) startMarketLoop();
            } else {
                stopSensor();
                stopLoop();
                stopNewsLoop();
                stopMarketLoop();
                synchronized (lock) {
                    renderer.releaseCaches();   // 不可见就放掉位图缓存（场景缓存 / 背景烘焙 / 原图）
                }
            }
        }

        @Override
        public void onOffsetsChanged(float xOffset, float yOffset, float xOffsetStep,
                                     float yOffsetStep, int xPixelOffset, int yPixelOffset) {
            this.xOffset = xOffset;
        }

        @Override
        public void onTouchEvent(MotionEvent event) {
            super.onTouchEvent(event);
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                boolean hit;
                synchronized (lock) {
                    hit = renderer.pressDown(event.getX(), event.getY());
                }
                if (hit) requestDraw();   // 按下反馈：对应条目 / 新闻带加深
                return;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                synchronized (lock) {
                    renderer.pressUp();
                }
                requestDraw();
                return;
            }
            if (action == MotionEvent.ACTION_UP) {
                synchronized (lock) {
                    renderer.pressUp();   // 抬起恢复
                }
                requestDraw();
                boolean hitRf;
                synchronized (lock) {
                    hitRf = renderer.hitRefreshButton(event.getX(), event.getY());
                }
                if (hitRf) {
                    // 手动刷新：只刷当前模式的数据 —— 行情模式重抓行情（清行情缓存与节流），
                    // 资讯模式重抓资讯（要闻/个股新闻），互不牵扯
                    int um = 0;
                    synchronized (lock) {
                        um = renderer.getUiMode();
                    }
                    StockApi.markManualRefresh();     // 10 秒冷却：期间按钮不显示、也不能再点
                    if (um == 3) {
                        refreshNewsNow();
                    } else {
                        manualRefresh = true;
                        stopMarketLoop();
                        if (visible) startMarketLoop();
                    }
                    requestDraw();
                    final long cd = StockApi.manualRefreshRemainingMs();
                    if (cd > 0L) {
                        animHandler.postDelayed(new Runnable() {
                            public void run() {
                                requestDraw();
                            }
                        }, cd + 40L);   // 冷却结束把按钮画回来
                    }
                    Diag.log(getApplicationContext(), um == 3 ? "manual refresh (news) tapped"
                            : "manual refresh (market) tapped");
                    return;
                }
                int navDir;
                synchronized (lock) {
                    navDir = renderer.hitPageArrow(event.getX(), event.getY());
                }
                if (navDir != 0) {
                    synchronized (lock) {
                        renderer.flipPage(navDir);
                    }
                    requestDraw();
                    return;
                }
                boolean newsHit;
                synchronized (lock) {
                    newsHit = renderer.newsTap(event.getX(), event.getY());
                }
                if (newsHit) {
                    requestDraw();
                    return;
                }
                int boardKind;
                synchronized (lock) {
                    boardKind = renderer.boardTap(event.getX(), event.getY());
                }
                if (boardKind != 0) {
                    openBoardDialog(boardKind == 2);
                    return;
                }
                int cardIdx;
                synchronized (lock) {
                    cardIdx = renderer.stockMiniTap(event.getX(), event.getY());
                }
                if (cardIdx >= 0) {
                    openStockMiniDialog(cardIdx);
                    return;
                }
                boolean hit;
                synchronized (lock) {
                    hit = renderer.hitAddButton(event.getX(), event.getY());
                }
                Diag.log(getApplicationContext(),
                        "touch UP " + (int) event.getX() + "," + (int) event.getY() + " hit=" + hit);
                boolean hitKmp = false;
                if (!hit) {
                    synchronized (lock) {
                        hitKmp = renderer.hitCompactButton(event.getX(), event.getY());
                    }
                    if (hitKmp) {
                        int nm = StockApi.nextUiMode(StockApi.loadUiMode(getApplicationContext()));
                        StockApi.saveUiMode(getApplicationContext(), nm);
                        Diag.log(getApplicationContext(), "ui mode -> " + nm);
                    }
                }
                if (hit) {
                    openStockPage();
                } else if (hitKmp) {
                    // saveUiMode 会触发 uiPrefs 监听 → setUiMode + requestDraw
                } else {
                    boolean hitData;
                    synchronized (lock) {
                        hitData = renderer.hitDataButton(event.getX(), event.getY());
                    }
                    if (hitData) {
                        boolean dv = !renderer.isDataVisible();
                        synchronized (lock) {
                            renderer.setDataVisible(dv);
                        }
                        StockApi.saveShowData(getApplicationContext(), dv);
                        Diag.log(getApplicationContext(), "data visible -> " + dv);
                        requestDraw();
                        requestDrawAnim();
                    } else {
                    boolean hitMode;
                    synchronized (lock) {
                        hitMode = renderer.hitModeButton(event.getX(), event.getY());
                    }
                    if (!hitMode) {
                        boolean hitBg;
                        synchronized (lock) {
                            hitBg = renderer.hitBgButton(event.getX(), event.getY());
                        }
                        if (hitBg) {
                            final String bgName = StockBg.cycleBackground(getApplicationContext());
                            Diag.log(getApplicationContext(), "bg -> " + bgName);
                            syncBg();
                        }
                    }
                    if (hitMode) {
                        int m = StockApi.nextChartMode(renderer.getChartMode());
                        synchronized (lock) {
                            renderer.setChartMode(m);
                        }
                        StockApi.saveChartMode(getApplicationContext(), m);
                        Diag.log(getApplicationContext(), "chart mode -> " + m);
                        requestDraw();
                        // 切模式不再重启轮询：K线按 TTL 缓存取，缺数据的模式下一轮（≤15 秒）自然补上，
                        // 绝不因为切一下就把 报价/情绪 这些无关请求再打一遍
                        requestDrawAnim();
                    }
                    }
                }
            }
        }

        /** Tap on the wallpaper 「＋ 添加个股」 button -> open the watchlist page. */
        private void openStockPage() {
            Intent i = new Intent(AuroraWallpaperService.this, QuickAddActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            try {
                startActivity(i);
                Diag.log(getApplicationContext(), "openStockPage startActivity ok");
            } catch (Exception e) {
                Diag.log(getApplicationContext(), "startActivity failed: " + e);
            }
            try {
                PendingIntent pi = PendingIntent.getActivity(AuroraWallpaperService.this, 31, i,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                if (Build.VERSION.SDK_INT >= 34) {
                    android.app.ActivityOptions opts = android.app.ActivityOptions.makeBasic();
                    opts.setPendingIntentBackgroundActivityStartMode(
                            android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                    pi.send(AuroraWallpaperService.this, 0, null, null, null, null, opts.toBundle());
                    Diag.log(getApplicationContext(), "openStockPage pi sent (34+)");
                } else {
                    pi.send();
                    Diag.log(getApplicationContext(), "openStockPage pi sent");
                }
            } catch (Exception e) {
                Diag.log(getApplicationContext(), "pi send failed: " + e);
            }
        }

        /** 双击个股页卡片的迷你图 → 放大框（StockMiniActivity：6 个指标 + 放大迷你图）。 */
        private void openStockMiniDialog(int idx) {
            if (NewsDialogActivity.isShowing() || !NewsDialogActivity.canOpen()) return;
            final StockApi.Quote q;
            final android.graphics.Bitmap bmp;
            synchronized (lock) {
                q = (renderer.watchList != null && idx >= 0 && idx < renderer.watchList.length)
                        ? renderer.watchList[idx] : null;
                bmp = q == null ? null : renderer.miniBitmap(idx);
            }
            if (q == null) return;
            final Intent i = new Intent(AuroraWallpaperService.this, StockMiniActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            i.putExtra("t", q.name + " " + (q.secid == null ? "" : q.secid));
            i.putExtra("c", q.code == null ? "" : q.code);
            i.putExtra("p", StockMiniActivity.saveMini(getApplicationContext(), bmp));
            i.putExtra("s", StockMiniActivity.statsOf(q));
            try {
                startActivity(i);
                Diag.log(getApplicationContext(), "openStockMiniDialog ok idx=" + idx);
            } catch (Exception e) {
                Diag.log(getApplicationContext(), "openStockMiniDialog failed: " + e);
                try {
                    PendingIntent pi = PendingIntent.getActivity(AuroraWallpaperService.this, 53, i,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    if (Build.VERSION.SDK_INT >= 34) {
                        android.app.ActivityOptions opts = android.app.ActivityOptions.makeBasic();
                        opts.setPendingIntentBackgroundActivityStartMode(
                                android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                        pi.send(AuroraWallpaperService.this, 0, null, null, null, null, opts.toBundle());
                    } else {
                        pi.send();
                    }
                } catch (Exception e2) {
                    Diag.log(getApplicationContext(), "openStockMiniDialog pi failed: " + e2);
                }
            }
        }

        /** 双击行业板块/概念板块 → 榜单框（BoardRankActivity，横式条形对比图）。 */
        private void openBoardDialog(boolean concept) {
            if (NewsDialogActivity.isShowing() || !NewsDialogActivity.canOpen()) return;
            final Intent i = new Intent(AuroraWallpaperService.this, BoardRankActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            i.putExtra("k", concept ? "con" : "ind");
            i.putExtra("fb", renderer.boardFallback(concept));
            try {
                startActivity(i);
                Diag.log(getApplicationContext(), "openBoardDialog ok " + (concept ? "con" : "ind"));
            } catch (Exception e) {
                Diag.log(getApplicationContext(), "openBoardDialog failed: " + e);
                try {
                    PendingIntent pi = PendingIntent.getActivity(AuroraWallpaperService.this, 47, i,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    if (Build.VERSION.SDK_INT >= 34) {
                        android.app.ActivityOptions opts = android.app.ActivityOptions.makeBasic();
                        opts.setPendingIntentBackgroundActivityStartMode(
                                android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                        pi.send(AuroraWallpaperService.this, 0, null, null, null, null, opts.toBundle());
                    } else {
                        pi.send();
                    }
                } catch (Exception e2) {
                    Diag.log(getApplicationContext(), "openBoardDialog pi failed: " + e2);
                }
            }
        }

        /** 资讯模式点要闻 → 弹框看内容（NewsDialogActivity，透明 Dialog 主题，不离开锁屏）。 */
        private void openNewsDialog(NewsApi.Item it) {
            if (it == null) return;
            final Intent i = new Intent(AuroraWallpaperService.this, NewsDialogActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            i.putExtra("t", it.title == null ? "" : it.title);
            i.putExtra("u", it.url == null ? "" : it.url);
            i.putExtra("b", it.body == null ? "" : it.body);
            i.putExtra("ts", it.ts);
            try {
                startActivity(i);
                Diag.log(getApplicationContext(), "openNewsDialog ok " + i.getStringExtra("t"));
            } catch (Exception e) {
                Diag.log(getApplicationContext(), "openNewsDialog failed: " + e);
                try {
                    PendingIntent pi = PendingIntent.getActivity(AuroraWallpaperService.this, 33, i,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    if (Build.VERSION.SDK_INT >= 34) {
                        android.app.ActivityOptions opts = android.app.ActivityOptions.makeBasic();
                        opts.setPendingIntentBackgroundActivityStartMode(
                                android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                        pi.send(AuroraWallpaperService.this, 0, null, null, null, null, opts.toBundle());
                    } else {
                        pi.send();
                    }
                    Diag.log(getApplicationContext(), "openNewsDialog pi sent");
                } catch (Exception e2) {
                    Diag.log(getApplicationContext(), "openNewsDialog pi failed: " + e2);
                }
            }
        }

        @Override
        public void onDestroy() {
            stopSensor();
            stopLoop();
            stopNewsLoop();
            stopMarketLoop();
            prefs.unregisterOnSharedPreferenceChangeListener(this);
            try {
                animThread.quitSafely();
            } catch (Throwable ignored) {
            }
            synchronized (lock) {
                renderer.releaseCaches();
            }
            super.onDestroy();
        }

        private void startSensor() {
            if (sensorOn || sensorMgr == null || tiltSensor == null) return;
            boolean need;
            synchronized (lock) {
                need = renderer.wantsParallax();
            }
            if (!need) {
                Diag.log(getApplicationContext(), "sensor skipped: scene mode has no parallax");
                return;
            }
            try {
                sensorOn = sensorMgr.registerListener(tiltListener, tiltSensor,
                        android.hardware.SensorManager.SENSOR_DELAY_UI);
            } catch (Throwable ignored) {
                sensorOn = false;
            }
            tiltLogged = false;
            Diag.log(getApplicationContext(), "sensor " + (sensorOn ? "on " : "off ")
                    + (tiltSensor != null ? tiltSensor.getName() : "null"));
        }

        private void stopSensor() {
            if (sensorOn && sensorMgr != null) {
                try {
                    sensorMgr.unregisterListener(tiltListener);
                } catch (Throwable ignored) {
                }
            }
            sensorOn = false;
            tiltSX = 0f; tiltSY = 0f;
            tiltSentX = 9f; tiltSentY = 9f;
            if (surfaceReady) {
                synchronized (lock) {
                    renderer.setTilt(0f, 0f);
                }
            }
        }

        /** 手动刷新（资讯模式）：清新闻缓存立刻重抓一轮，只动资讯数据，不碰行情。 */
        private void refreshNewsNow() {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        final android.content.Context ctx = getApplicationContext();
                        NewsApi.clear(ctx);
                        NewsApi.getFresh(ctx);
                        final java.util.List<NewsApi.Item> tp = NewsApi.topItems();
                        final java.util.List<NewsApi.Item> ht = NewsApi.hotItems();
                        synchronized (lock) {
                            renderer.setNews(tp);
                            renderer.setHot(ht);
                            renderer.setStockNews(NewsApi.stockMap());
                        }
                        requestDraw();
                    } catch (Throwable t) {
                        Diag.log(getApplicationContext(), "news refresh err " + t);
                    }
                }
            }, "aurora-news-manual").start();
        }

        private void startNewsLoop() {
            if (newsThread != null) return;
            newsThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    newsLoop();
                }
            }, "aurora-news");
            newsThread.start();
        }

        private void stopNewsLoop() {
            Thread t = newsThread;
            newsThread = null;
            if (t != null) t.interrupt();
        }

        /** 要闻刷新：可见时每 2 分钟看一次，缓存没超 TTL 就不发请求。 */
        private void newsLoop() {
            final Thread me = Thread.currentThread();
            while (newsThread == me) {
                try {
                    StockCalendar.ensureTradeCalendar(getApplicationContext());
                    autoModeTick();
                    // 个股新闻只在「行情模式 + 停在个股页 + 桌面可见」时才拉（大盘页不碰个股接口）
                    NewsApi.setStockWanted(visible && StockApi.loadUiMode(getApplicationContext()) == 0
                            && renderer.onWatchPage());
                    if (StockApi.loadNewsOn(getApplicationContext())) {
                        java.util.List<NewsApi.Item> items = NewsApi.getFresh(getApplicationContext());
                        java.util.List<NewsApi.Item> tp = NewsApi.topItems();
                        java.util.List<NewsApi.Item> ht = NewsApi.hotItems();
                        if ((items != null && !items.isEmpty()) || (tp != null && !tp.isEmpty())
                                || (ht != null && !ht.isEmpty())) {
                            synchronized (lock) {
                                renderer.setNews(tp);
                                renderer.setHot(ht);
                                renderer.setStockNews(NewsApi.stockMap());
                            }
                            requestDraw();
                        }
                    }
                    Thread.sleep(NEWS_TICK_MS);
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable e) {
                    try {
                        Thread.sleep(NEWS_TICK_MS);
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
            }
        }

        private void startMarketLoop() {
            if (marketThread != null) return;
            marketThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    marketLoop();
                }
            }, "aurora-market");
            marketThread.start();
        }

        private void stopMarketLoop() {
            Thread t = marketThread;
            marketThread = null;
            if (t != null) t.interrupt();
        }

        /** Polls the Shanghai Composite (sh000001) once a minute while the wallpaper is visible. */
        private void marketLoop() {
            final Thread me = Thread.currentThread();
            boolean fetchedOnce = false;
            while (marketThread == me) {
                try {
                    // 资讯模式不拉数据（省流量/电），退出资讯由监听器立即重启本循环
                    final int um = StockApi.loadUiMode(getApplicationContext());
                    final boolean hidden = um == 3;
                    final boolean fullMode = um == 0;   // 美股三条只有完整版才取
                    if (hidden) NewsApi.setStockWanted(false);
                    else if (fullMode) NewsApi.setStockWanted(renderer.onWatchPage());
                    final boolean force = manualRefresh;
                    manualRefresh = false;
                    if (force) {
                        StockApi.clearRuntimeCaches();
                        StockApi.clearMaCache(getApplicationContext());
                        MarketSync.clearThrottles();
                        MarketSync.forceSlowOnce();     // 手动刷新连板块/概念/情绪也重抓，休市不跳过
                    }
                    final boolean session = StockCalendar.isTradingSession();
                    // 港股两条（恒指 / 恒生科技）行情模式要画 → 要拉
                    final boolean showHk = um <= 1;
                    final boolean hkSession = showHk && !session && StockCalendar.isHkTradingSession();   // A 股没覆盖的港股时段（11:35–12:05、15:35–16:05、A 股休市日）
                    final boolean usSession = fullMode && !session && StockCalendar.isUsTradingSession();   // 北京夜里美股时段
                    // 闭市后不调接口：只有「还没快照」或「快照是收盘前抓的（盘中数据）」时补一轮，之后全靠本地快照
                    boolean coldStart = false;
                    if (!hidden && !session && !fetchedOnce) {
                        try {
                            final android.content.Context ctx = getApplicationContext();
                            coldStart = !SnapStore.exists(ctx)
                                    || SnapStore.savedAt(ctx) < StockCalendar.lastCloseMs();
                        } catch (Throwable ignored) {
                        }
                    }
                    if (!hidden && (session || coldStart || force)) {
                        fetchedOnce = true;
                        // 抓取、落快照都在 MarketSync（与 App 内预览同一条通道）
                        MarketSync.pass(getApplicationContext(), renderer, lock, new Runnable() {
                            public void run() {
                                renderer.refreshOpenDialogs();
                                requestDrawAnim();
                            }
                        });
                    } else if (!hidden && (hkSession || usSession)) {
                        // A 股闭市但港股/美股还在交易：只刷恒指/恒生科技 与 道指/纳指/标普，不动 A 股那套
                        MarketSync.passIdx(getApplicationContext(), renderer, lock, new Runnable() {
                            public void run() {
                                renderer.refreshOpenDialogs();
                                requestDrawAnim();
                            }
                        }, hkSession, usSession);
                    }
                    // 都休市但画面缺数据（新加自选没 K 线 / 切到五日没数据 / 上次抓失败）：闭市也补一轮
                    final boolean missing = !hidden && !session && !hkSession && !usSession
                            && renderer.needsFetch() && !MarketSync.missingExhausted();
                    if (missing) {
                        MarketSync.passMissing(getApplicationContext(), renderer, lock, new Runnable() {
                            public void run() {
                                renderer.refreshOpenDialogs();
                                requestDrawAnim();
                            }
                        });
                    }
                    long sleepMs;
                    if (hidden || session || hkSession || usSession || missing) {
                        sleepMs = 15000L;
                    } else {
                        // 都休市：睡到下一个 A 股 / 港股 / 美股（完整版）开盘里最近的那个
                        long next = StockCalendar.msUntilNextSession();
                        if (showHk) next = Math.min(next, StockCalendar.msUntilNextHkSession());
                        if (fullMode) next = Math.min(next, StockCalendar.msUntilNextUsSession());
                        sleepMs = Math.max(1000L, next);
                    }
                    // 分片睡：翻页（进个股页）时立刻醒来跑一轮，不用等满 15 秒
                    long slept = 0L;
                    while (slept < sleepMs) {
                        if (renderer.consumePageSwitch()) { MarketSync.clearMissing(); break; }
                        final long chunk = Math.min(200L, sleepMs - slept);
                        Thread.sleep(chunk);
                        slept += chunk;
                    }
                } catch (InterruptedException e) {
                    return;
                } catch (Exception e) {
                    try {
                        Thread.sleep(15000L);
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
            }
        }


        private float now() {
            return baseTime + (System.nanoTime() - startNs) / 1_000_000_000f;
        }

        private void startLoop() {
            if (thread != null) return;
            startNs = System.nanoTime();
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    loop();
                }
            }, "aurora-wallpaper");
            thread.start();
        }

        private void stopLoop() {
            Thread t = thread;
            if (t == null) return;
            baseTime = now();
            thread = null;
            t.interrupt();
            try {
                t.join(600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

                private void loop() {
                    final Thread me = Thread.currentThread();
                    while (thread == me) {
                        synchronized (drawLock) {
                            while (thread == me && !dirty) {
                                try {
                                    drawLock.wait();
                                } catch (InterruptedException e) {
                                    return;
                                }
                            }
                            if (thread != me) return;
                            dirty = false;
                        }
                        if (!surfaceReady) continue;
                        SurfaceHolder holder = getSurfaceHolder();
                        Canvas canvas = null;
                        boolean more = false;
                        long tickDelay = 33L;
                        boolean hwFrame = false;
                        try {
                            // 优先走硬件加速画布（GPU 渲染，文字阴影/layer 合成都在 GPU 上做），
                            // 失败则永久回退软件 lockCanvas 路径
                            if (useHwCanvas) {
                                try {
                                    canvas = holder.getSurface().lockHardwareCanvas();
                                    hwFrame = true;
                                } catch (Throwable ht) {
                                    useHwCanvas = false;
                                    if (hwFailLogged++ < 2) {
                                        Diag.log(getApplicationContext(),
                                                "hw canvas unavailable: " + ht);
                                    }
                                    canvas = null;
                                }
                            }
                            if (canvas == null) canvas = holder.lockCanvas();
                            if (canvas != null) {
                                final float tNow = now();
                                final long t0ns = System.nanoTime();
                                synchronized (lock) {
                                    renderer.resize(canvas.getWidth(), canvas.getHeight());
                                    renderer.draw(canvas, tNow, xOffset);
                                    more = renderer.isAnimating(tNow);
                                    if (!more) {
                                        // 快讯轮播：静止时按翻页时间排下一次
                                        long nd = renderer.newsTickDelayMs();
                                        if (nd > 0) {
                                            more = true;
                                            tickDelay = nd;
                                        }
                                    }
                                }
                                final long dtNs = System.nanoTime() - t0ns;
                                statFrames++;
                                statSumNs += dtNs;
                                if (dtNs > statMaxNs) statMaxNs = dtNs;
                                if (dtNs > 40_000_000L) statSlow++;
                                final long upMs = android.os.SystemClock.uptimeMillis();
                                // 只在 ≥2.5s 且真有帧时落一条（原来是每 4 帧一条，动画期间约 7.5 次/秒）
                                if (statFrames > 0 && upMs - statLogMs >= 2500L) {
                                    Diag.log(getApplicationContext(),
                                            "frame x" + statFrames
                                                    + " avg " + (statSumNs / statFrames / 1000000L)
                                                    + "ms max " + (statMaxNs / 1000000L)
                                                    + "ms slow " + statSlow
                                                    + (hwFrame ? " hw" : " sw"));
                                    statFrames = 0;
                                    statSumNs = 0;
                                    statMaxNs = 0;
                                    statSlow = 0;
                                    statLogMs = upMs;
                                }
                                if (!drawLogged) {
                                    drawLogged = true;
                                    Diag.log(getApplicationContext(),
                                            "first frame drawn " + canvas.getWidth() + "x" + canvas.getHeight());
                                }
                            }
                        } catch (Exception e) {
                            if (hwFrame && useHwCanvas) {
                                // 硬件画布一旦抛错（个别机型/驱动）就永久退回软件画布，避免每帧都失败
                                hwErrCount++;
                                if (hwErrCount >= 2) {
                                    useHwCanvas = false;
                                    Diag.log(getApplicationContext(),
                                            "hw canvas disabled after " + hwErrCount + " errors");
                                }
                            }
                            if (errCount < 5) {
                                errCount++;
                                Diag.log(getApplicationContext(),
                                        "draw error: " + android.util.Log.getStackTraceString(e));
                            }
                            try {
                                Thread.sleep(16L);
                            } catch (InterruptedException ie) {
                                return;
                            }
                        } finally {
                            if (canvas != null) {
                                try {
                                    holder.unlockCanvasAndPost(canvas);
                                } catch (Exception ignored) {
                                }
                            }
                        }
                        if (more) scheduleTick(tickDelay);
                    }
                }

                /** 动效还没跑完 → 约 30fps 连续请求下一帧，跑完自动停。 */
                private void scheduleTick(long delayMs) {
                    if (tickPosted) return;
                    tickPosted = true;
                    animHandler.postDelayed(tickRunnable, delayMs);
                }

                /** Ask the render thread for one frame; only called when something actually changed. */
                /** 数据刚变时连刷几帧，让 mini 图纵轴范围平滑收敛。 */
                private void requestDrawAnim() {
                    requestDraw();
                    for (int k = 1; k <= 10; k++) {
                        animHandler.postDelayed(new Runnable() {
                            public void run() {
                                requestDraw();
                            }
                        }, k * 50L);
                    }
                }

                private void requestDraw() {
                    synchronized (drawLock) {
                        dirty = true;
                        drawLock.notifyAll();
                    }
                }
    }
}
