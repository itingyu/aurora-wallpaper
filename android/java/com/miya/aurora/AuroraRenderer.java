package com.miya.aurora;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.List;
import java.util.Locale;
import java.util.Random;

import static com.miya.aurora.AuroraPalette.*;
import static com.miya.aurora.Txt.*;

/**
 * 渲染门面（Facade）：管数据、动效、背景与控制按钮；内容交给页面模块画。
 *
 * 结构：Layouts 算版心 → Page（MarketHomePage / WatchListPage / HiddenPage）
 * 由 Block 组合（BlockHeadline / BlockStats / BlockChart / BlockIndices / BlockBoards /
 * BlockBreadth / BlockWatchStrip / BlockMarketBar / BlockWatchCards）→ ChartPainter、
 * MiniCharts、WatchCard、AuroraNews 各自负责一块绘制。翻页状态在 Pager。
 * 壁纸引擎与 App 预览共用这一个入口。
 */
public class AuroraRenderer {


    private static final float TWO_PI = (float) (Math.PI * 2.0);
    static final float HEAD_ANIM = 0.45f;
    static final float WATCH_ANIM = 0.45f;
    static final float BOARD_ANIM = 0.45f;
    /** 指数两行轮播：每页停留秒数、切换淡入淡出时长 */
    static final float IND_PAGE_S = 5.0f;
    static final float IND_FADE = 0.45f;


    // ---------------------------------------------------------------- state

    int w = 0;
    int h = 0;
    private int theme = 0;

    private final Paint bgPaint = new Paint();
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final LinearGradient[] bandShaders = new LinearGradient[6];
    private static final PorterDuffXfermode ADD_MODE =
            new PorterDuffXfermode(PorterDuff.Mode.ADD);

    private float[] starX = new float[0];
    private float[] starY = new float[0];
    private float[] starR = new float[0];
    private float[] starPhase = new float[0];
    private float[] starSpeed = new float[0];

    // ---- 0.0.2 动效：传感器视差 / 变价滚动 / 换榜淡入 ----
    float lastT = 0f;
    private float tiltNX = 0f, tiltNY = 0f;
    float parX = 0f, parY = 0f;
    // 上证标题变价滚动
    float headPrice = 0f, headPct = 0f;
    String headOld = null;
    boolean headPending = false;
    float headAnimT = -1000f;
    int headDir = 1;
    // 自选股价格滚动
    private final double[] wPrev = new double[8];
    private final double[] wPrevPct = new double[8];
    final String[] wOldPrice = new String[8];
    final String[] wOldPct = new String[8];
    final float[] wAnimT = new float[8];
    final int[] wDir = new int[8];
    private final boolean[] wPending = new boolean[8];
    // 行业板块 / 概念板块 换榜淡入
    StockApi.Sector[] sectorOld = null, conceptOld = null;
    float sectorAnimT = -1000f, conceptAnimT = -1000f;
    private boolean sectorPending = false, conceptPending = false;
    private String sectorSig = "", conceptSig = "";

    // market bias: -1 = 大跌 (green), 0 = flat, +1 = 大涨 (red); eased in draw()
    private float bias = 0f;
    private float biasTarget = 0f;
    private final int[] bandCol = new int[3];

    // Shanghai Composite intraday line (null = hidden)
    int brUp = -1, brFlat = 0, brDown = 0;
    /** 板块 / 概念 / 情绪 这三份数据的更新时间（判断缓存还能不能用的唯一依据，跟着快照走）。 */
    long brAt = 0L, secAt = 0L, conAt = 0L;
    float[] trend = null;
    float trendPct = 0f;
    /** 新交易日 09:10 起、当日数据还没到时：分时/统计先不显示（避免拿上一交易日的充数） */
    boolean preopenStale = false;
    private boolean chartOnly = false;
    String[] stats = null;
    float prevClose = 0f;
    StockApi.Quote[] watchList = null;
    /** 大盘页自选条专用的简版报价（s_ 接口：只有名称/现价/涨跌），与 watchList（个股页完整报价）分开存。 */
    StockApi.Quote[] watchSimple = null;
    /** 当前自选 id 列表：判断「自选里有票、报价却还没到手」这种缺口用。 */
    java.util.List<String> watchIds = null;
    /** 手动翻页后置位：壁纸循环看到就提前结束睡眠，立刻按当前页抓一轮（个股页进入即跑）。 */
    private volatile boolean pageSwitchPending = false;
    StockApi.Quote[] indexGrid = null;
    StockApi.Sector[] sectorList = null;
    StockApi.Sector[] conceptList = null;
    // 自选数据全部按代码（secid）索引：自选增删/换序后行号会错位，按行号存就会串票
    private java.util.HashMap<String, float[]> trendById = new java.util.HashMap<String, float[]>();
    private java.util.HashMap<String, float[]> maById = new java.util.HashMap<String, float[]>();
    private java.util.HashMap<String, java.util.List<StockApi.Bar>> barsById =
            new java.util.HashMap<String, java.util.List<StockApi.Bar>>();
    private String watchSig = "";


    int chartMode = 0;                               // 0 分时 / 1 日K / 2 周K / 3 五日
    private int bgMode = 0;                          // 0 纯黑 / 1 极光渐变（静态）
    int uiMode = 0;                          // 0 行情（两页）/ 3 资讯
    java.util.List<StockApi.Bar> dayBars = null;
    // 日K/周K：历史只拉一次，最后一根用实时报价（开/高/低/现价）现补，盘中照样动
    java.util.List<StockApi.Bar> dayLive = null;
    java.util.List<StockApi.Bar> weekLive = null;
    StockApi.Quote indexLive = null;
    java.util.List<StockApi.Bar> fiveBars = null;
    java.util.List<StockApi.Bar> weekBars = null;
    // 迷你图 K 线：key = "模式:代码"（1 日K / 2 周K / 3 五日），切模式不会误用别的模式的数据
    private float btnMX1, btnMX2;
    private float btnBX1 = 0f, btnBX2 = 0f, btnBY1 = 0f, btnBY2 = 0f;
    private float btnMY1 = 0f, btnMY2 = 0f;
    private float btnX1 = 0f, btnY1 = 0f, btnX2 = 0f, btnY2 = 0f;
    private float btnKX1 = 0f, btnKY1 = 0f, btnKX2 = 0f, btnKY2 = 0f;   // 「行/讯」模式按钮
    private float btnDX1 = 0f, btnDY1 = 0f, btnDX2 = 0f, btnDY2 = 0f;   // 旧「数/隐」按钮（已取消）
    private float btnRX1 = 0f, btnRY1 = 0f, btnRX2 = 0f, btnRY2 = 0f;   // 「刷新」手动刷新按钮（数据框右上角，与上证标题同行）
    boolean dataVisible = true;

    // ---- 渲染模块（各管一块，互不嵌套）----
    final ChartPainter charts = new ChartPainter(this);
    final MiniCharts miniCharts = new MiniCharts(this);
    final WatchCard watchCard = new WatchCard(this);
    /** 行情两页：只手动翻（点底部 ‹ 1/2 ›），不自动轮播。 */
    final Pager marketPager = new Pager(2, 0L);
    /** 行情页 1 底部自选条：两只一屏，自动换对。 */
    final Pager stripPager = new Pager(1, 3000L);
    final Page homePage = new MarketHomePage(this);
    final Page watchPage = new WatchListPage(this);
    final Page hiddenPage = new HiddenPage(this);
    // 翻页箭头命中框（drawPageNav 里更新；-- 表示没画）
    private float pgPrevL, pgPrevR, pgNextL, pgNextR, pgTop, pgBot;
    /** 翻页胶囊的左右边（drawPageNav 更新；0 = 没画）。四个按钮排在它两侧，跟着它定位。 */
    private float pgPillL, pgPillR;



    // 三支共用画笔（模块之间共用，避免每个模块各建一套 Paint）
    final Path cpath = new Path();
    final Path carea = new Path();
    final Paint ln = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint fl = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** 要闻与个股新闻：状态、排版、点击和绘制都在 AuroraNews。 */
    final AuroraNews news = new AuroraNews(this);

    // ---- 快讯层对外入口（实现都在 AuroraNews）----
    /** 个股新闻：自选代码 → 该股 + 同行业新闻（时间倒序）。调用方持锁。 */
    public void setStockNews(java.util.Map<String, java.util.List<NewsApi.Item>> m) {
        news.setStockNews(m);
    }

    public void setNews(java.util.List<NewsApi.Item> list) {
        news.setNews(list);
    }

    public void setHot(java.util.List<NewsApi.Item> list) {
        news.setHot(list);
    }

    public void setNewsEnabled(boolean on) {
        news.setNewsEnabled(on);
    }

    public boolean isNewsEnabled() {
        return news.isNewsEnabled();
    }

    public boolean hasNews() {
        return news.hasNews();
    }

    public boolean newsActive() {
        return news.newsActive();
    }

    /** 按下：资讯条目 / 个股新闻行 的按压反馈（背景加深），返回是否命中。 */
    public boolean pressDown(float x, float y) {
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        return news.pressAt(x, y) || news.pressStockAt(x, y);
    }

    /** 抬起 / 取消：清掉按压反馈。 */
    public void pressUp() {
        news.pressUp();
    }

    public boolean newsTap(float x, float y) {
        return news.newsTap(x, y);
    }

    /** 弹框放大图的横轴时间刻度（卡片上不画）：分时 5 档固定时刻；K 线用日期的 MM-DD。 */
    private void drawMiniTimeAxis(Canvas canvas, int idx, float x, float top, float mw, float mh) {
        final Paint tx = txt;
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tx.setTextSize(w * 0.0168f);
        tx.setColor(0xD8FFFFFF);
        Txt.shadow(tx, sceneActive(), w, sceneShadowCol);
        final float base = top + mh + w * 0.0205f;
        if (chartMode == 0) {                              // 分时：240 槽固定时间轴
            final String[] t = {"09:30", "10:30", "11:30/13:00", "14:00", "15:00"};
            final float[] fr = {0f, 0.25f, 0.5f, 0.75f, 1f};
            for (int i = 0; i < t.length; i++) {
                tx.setTextAlign(i == 0 ? Paint.Align.LEFT
                        : (i == t.length - 1 ? Paint.Align.RIGHT : Paint.Align.CENTER));
                canvas.drawText(t[i], x + mw * fr[i], base, tx);
            }
            tx.setTextAlign(Paint.Align.LEFT);
            return;
        }
        final List<StockApi.Bar> bars = barsOf(idx);
        if (bars == null || bars.isEmpty()) return;
        final int n = Math.min(30, bars.size());
        final int start = bars.size() - n;
        for (int k = 0; k < 3; k++) {                      // 左 / 中 / 右 三个日期刻度
            final int pos = start + (k == 0 ? 0 : (k == 1 ? n / 2 : n - 1));
            final String d = bars.get(pos).day;
            if (d == null || d.length() < 10) continue;
            tx.setTextAlign(k == 0 ? Paint.Align.LEFT
                    : (k == 2 ? Paint.Align.RIGHT : Paint.Align.CENTER));
            final float fr = n <= 1 ? 0f : (float) (pos - start) / (float) (n - 1);
            canvas.drawText(d.substring(5, 10), x + mw * fr, base, tx);
        }
        tx.setTextAlign(Paint.Align.LEFT);
    }

    void drawStockMini(Canvas canvas, StockApi.Quote q, int idx,
                       float miniX, float miniTop, float miniW, float miniH, float fs) {
        if (q == null) return;
        final Paint tx = txt;
        final int col = Txt.pctColor((float) q.pct);
        final float[] tr = trendOf(idx);
        final List<StockApi.Bar> wbar = barsOf(idx);
        miniCharts.beginRow(idx);
        if ((chartMode == 1 || chartMode == 2) && wbar != null && wbar.size() > 1) {
            final List<StockApi.Bar> wlive = Kline.livePatched(wbar, q, chartMode == 2);
            miniCharts.candles(canvas, wlive, miniX, miniTop, miniW, miniH, 30, (float) q.prevClose);
        } else if (chartMode == 3 && wbar != null && wbar.size() > 1) {
            miniCharts.five(canvas, wbar, miniX, miniTop, miniW, miniH, (float) q.prevClose);
        } else if (chartMode == 0) {
            if (!preopenStale && tr != null && tr.length > 1) {
                miniCharts.spark(canvas, tr, col, miniX, miniTop, miniW, miniH, (float) q.prevClose);
            } else {
                stockMiniPlaceholder(canvas, "等待今日分时", miniX, miniTop, miniW, miniH, fs);
            }
        } else {
            // 缺 K 线（刚加自选 / 上次没抓到 / 刚切图）：占位 + 交给 MarketSync.passMissing 自动补拉
            stockMiniPlaceholder(canvas,
                    chartMode == 1 ? "等待日K数据" : (chartMode == 2 ? "等待周K数据" : "等待五日数据"),
                    miniX, miniTop, miniW, miniH, fs);
        }
    }

    private void stockMiniPlaceholder(Canvas canvas, String s,
                                      float miniX, float miniTop, float miniW, float miniH, float fs) {
        final Paint tx = txt;
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tx.setTextSize(w * 0.022f * fs);
        tx.setColor(0x66FFFFFF);
        tx.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(s, miniX + miniW * 0.5f, miniTop + miniH * 0.56f, tx);
        tx.setTextAlign(Paint.Align.LEFT);
    }

    /** 双击放大用：把第 idx 张自选卡的迷你图按当前图表模式画成位图（宽 1080px）；无数据返回 null。 */
    public Bitmap miniBitmap(int idx) {
        final StockApi.Quote q = (watchList != null && idx >= 0 && idx < watchList.length)
                ? watchList[idx] : null;
        if (q == null) return null;
        final Box[] cards = Layouts.watchCards(w, h, Layouts.CARD_MAX);
        if (cards == null || cards.length == 0) return null;
        final Box mr = WatchCard.miniRect(cards[Math.min(idx, cards.length - 1)], w);
        if (mr.width() <= 1f || mr.height() <= 1f) return null;
        // 裁剪框要比 mini 本体大一圈：左侧三档价格刻度是画在 mini 左边的（x = miniX - 0.005w，
        // 右对齐），上/下也各有半行字，只裁 mini 本体就会把刻度切掉 —— 弹框里要跟卡片一样有线和坐标
        final Box crop = new Box(mr.left - 0.062f * w, mr.top - 0.010f * w,
                mr.right + 0.004f * w, mr.bottom + 0.032f * w);   // 底部留出横轴时间
        final int outW = 1080;
        final int outH = Math.max(1, Math.round(outW * crop.height() / crop.width()));
        final Bitmap bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        final Canvas c = new Canvas(bmp);
        final float k = outW / crop.width();
        c.scale(k, k);
        c.translate(-crop.left, -crop.top);
        drawStockMini(c, q, idx, mr.left, mr.top, mr.width(), mr.height(), 1.0f);
        drawMiniTimeAxis(c, idx, mr.left, mr.top, mr.width(), mr.height());   // 卡片不画，弹框补
        return bmp;
    }

    /** 数据变了：个股 mini 弹框要是开着，就重画一份放大图 + 指标推给它（同一份数据、同一套画法）。 */
    public void refreshOpenDialogs() {
        final String code = StockMiniActivity.showingCode();
        if (code == null || watchList == null) return;
        for (int i = 0; i < watchList.length && i < Layouts.CARD_MAX; i++) {
            final StockApi.Quote q = watchList[i];
            if (q == null || q.code == null || !code.equals(q.code)) continue;
            StockMiniActivity.publish(code, miniBitmap(i), StockMiniActivity.statsOf(q));
            return;
        }
    }

    private long miniTapMs = 0L;
    private int miniTapIdx = -1;

    /** 双击个股页（行情第 2 页）某张卡的迷你图 → 返回卡序号，否则 -1。 */
    public int stockMiniTap(float x, float y) {
        if (uiMode == 3 || marketPager.index() != 1 || watchList == null) return -1;
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        final int n = Math.min(watchList.length, Layouts.CARD_MAX);
        final Box[] cards = Layouts.watchCards(w, h, Layouts.CARD_MAX);
        if (cards == null || n <= 0) return -1;
        int hit = -1;
        for (int i = 0; i < n; i++) {
            final Box mr = WatchCard.miniRect(cards[i], w);
            if (x >= mr.left && x <= mr.right && y >= mr.top && y <= mr.bottom) {
                hit = i;
                break;
            }
        }
        if (hit < 0) {
            miniTapIdx = -1;
            return -1;
        }
        final long now = System.currentTimeMillis();
        if (hit == miniTapIdx && now - miniTapMs <= 400L) {
            miniTapIdx = -1;
            miniTapMs = 0L;
            return hit;
        }
        miniTapIdx = hit;
        miniTapMs = now;
        return -1;
    }

    /** 榜单弹框的网络兜底：把榜上现有几条拼成「名称\t涨幅」多行文本（没有就空串）。 */
    public String boardFallback(boolean concept) {
        final StockApi.Sector[] arr = concept ? conceptList : sectorList;
        if (arr == null || arr.length == 0) return "";
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            final StockApi.Sector sc = arr[i];
            if (sc == null || sc.name == null) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(sc.encode());
        }
        return sb.toString();
    }

    private long boardTapMs = 0L;
    private int boardTapKind = 0;

    /** 双击行业板块(1)/概念板块(2) → 返回 1/2，否则 0。仅行情第 1 页有效。 */
    public int boardTap(float x, float y) {
        if (uiMode == 3 || marketPager.index() != 0) return 0;
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        final int kind = homePage.boardHit(x, y);
        if (kind == 0) {
            boardTapKind = 0;
            return 0;
        }
        final long now = System.currentTimeMillis();
        if (kind == boardTapKind && now - boardTapMs <= 400L) {
            boardTapKind = 0;
            boardTapMs = 0L;
            return kind;
        }
        boardTapKind = kind;
        boardTapMs = now;
        return 0;
    }

    /** 这个点是不是落在行业 / 概念块里（不管是不是双击的第一下）。预览用它避免把「第一下」当成点空白。 */
    public boolean boardHitAt(float x, float y) {
        if (uiMode == 3 || marketPager.index() != 0) return false;
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        return homePage.boardHit(x, y) != 0;
    }

    /** 这个点是不是落在某张自选卡的迷你图里（同上，双击的第一下也别当成点空白）。 */
    public boolean miniHitAt(float x, float y) {
        if (uiMode == 3 || marketPager.index() != 1 || watchList == null) return false;
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        final int n = Math.min(watchList.length, Layouts.CARD_MAX);
        final Box[] cards = Layouts.watchCards(w, h, Layouts.CARD_MAX);
        if (cards == null || n <= 0) return false;
        for (int i = 0; i < n; i++) {
            final Box mr = WatchCard.miniRect(cards[i], w);
            if (x >= mr.left && x <= mr.right && y >= mr.top && y <= mr.bottom) return true;
        }
        return false;
    }

    /** 资讯模式点要闻条目 → 弹框看内容；由壁纸服务 / App 预览各自注入实现。 */
    public void setItemOpener(AuroraNews.ItemOpener o) {
        news.setItemOpener(o);
    }

    /** 下一次该刷新的最短延时（快讯翻页 / 个股新闻翻页 / 行情翻页 / 自选条翻对，取最近的那个）。 */
    public long newsTickDelayMs() {
        final long a = news.newsTickDelayMs();
        final long b = pageTickDelayMs();
        if (a <= 0L) return b;
        if (b <= 0L) return a;
        return Math.min(a, b);
    }

    public AuroraRenderer() {
        for (int i = 0; i < 8; i++) wAnimT[i] = -1000f;
    }

    public void setTheme(int t) {
        t = clampTheme(t);
        if (t == theme) return;
        theme = t;
        if (w > 0 && h > 0) build();
    }

    public void resize(int width, int height) {
        if (width <= 0 || height <= 0) return;
        if (width == w && height == h) return;
        w = width;
        h = height;
        build();
    }

    /** 传感器倾斜输入，-1..1（设备右倾为正，后仰为正）。 */
    public void setTilt(float x, float y) {
        if (Float.isNaN(x) || Float.isInfinite(x)) x = 0f;
        if (Float.isNaN(y) || Float.isInfinite(y)) y = 0f;
        tiltNX = Math.max(-1f, Math.min(1f, x));
        tiltNY = Math.max(-1f, Math.min(1f, y));
    }

    /** 是否还有没跑完的动效（引擎据此决定要不要继续请求下一帧）。t 与 draw() 同一个时钟。 */
    public boolean isAnimating(float t) {
        final float tgx = -tiltNX * 0.0075f * w;
        final float tgy = tiltNY * 0.0050f * w;
        if (!sceneActive()
                && (Math.abs(tgx - parX) > 0.25f || Math.abs(tgy - parY) > 0.25f)) return true;
        if (headOld != null && headAnimT >= 0f && t >= headAnimT && t < headAnimT + HEAD_ANIM) return true;
        for (int i = 0; i < 8; i++) {
            if ((wOldPrice[i] != null || wOldPct[i] != null) && wAnimT[i] >= 0f
                    && t >= wAnimT[i] && t < wAnimT[i] + WATCH_ANIM) return true;
        }
        if (sectorOld != null && sectorAnimT >= 0f && t >= sectorAnimT && t < sectorAnimT + BOARD_ANIM) return true;
        if (conceptOld != null && conceptAnimT >= 0f && t >= conceptAnimT && t < conceptAnimT + BOARD_ANIM) return true;
        if (indAnimating(t)) return true;
        return false;
    }

    /** 在每次 draw 开头把「待启动」动效的起点对齐到当前帧时钟。 */
    private void consumePending() {
        if (lastT <= 0f) {
            headPending = false; sectorPending = false; conceptPending = false;
            for (int i = 0; i < 8; i++) wPending[i] = false;
            return;
        }
        if (headPending) { headAnimT = lastT; headPending = false; }
        for (int i = 0; i < 8; i++) {
            if (wPending[i]) { wAnimT[i] = lastT; wPending[i] = false; }
        }
        if (sectorPending) { sectorAnimT = lastT; sectorPending = false; }
        if (conceptPending) { conceptAnimT = lastT; conceptPending = false; }
    }

    /** 自选股报价变动 → 登记旧值与方向，下一帧开始滚动/脉冲。 */
    private void trackWatchAnim() {
        final StockApi.Quote[] list = watchList;
        if (list == null) return;
        final int n = Math.min(4, list.length);
        for (int i = 0; i < n; i++) {
            final StockApi.Quote q = list[i];
            if (q == null) continue;
            if (q.price > 0d && lastT > 0f && wPrev[i] > 0d
                    && (Math.abs(q.price - wPrev[i]) >= 0.005d
                    || Math.abs(q.pct - wPrevPct[i]) >= 0.01d)) {
                wOldPrice[i] = F2.f(wPrev[i]);
                wOldPct[i] = pct2(wPrevPct[i]);
                wDir[i] = q.price >= wPrev[i] ? 1 : -1;
                wPending[i] = true;
            }
            wPrev[i] = q.price;
            wPrevPct[i] = q.pct;
        }
    }

    private static String boardSig(StockApi.Sector[] arr) {
        if (arr == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == null) continue;
            sb.append(arr[i].name).append('|');
        }
        return sb.toString();
    }

    /** Target market bias: -1 = big drop (green), 0 = flat, +1 = big rise (red). Eased in draw(). */
    public void setBias(float target) {
        if (Float.isNaN(target) || Float.isInfinite(target)) target = 0f;
        if (target > 1f) target = 1f;
        if (target < -1f) target = -1f;
        biasTarget = target;
    }

    /** Intraday minute prices to draw as a line; pass null to hide the chart. */
    /** Market breadth 涨/平/跌家数；pass up<0 to clear. */
    public void setBreadth(int up, int flat, int down) {
        setBreadth(up, flat, down, System.currentTimeMillis());
    }

    /** 同上，带上这份情绪的更新时间（来自缓存时间戳）。 */
    public void setBreadth(int up, int flat, int down, long at) {
        sceneDirty = true;
        brUp = up; brFlat = flat; brDown = down;
        brAt = at;
    }

    /** 模式只有两态：0 行情（两页）/ 3 资讯（行情全关，只留背景、按钮与要闻）。旧值 1/2 归一到行情。 */
    public void setUiMode(int m) {
        final int nm = (m == 3) ? 3 : 0;
        if (nm != uiMode) {
            sceneDirty = true;
            marketPager.jump(0, nowMs());
        }
        uiMode = nm;
        dataVisible = uiMode != 3;
    }

    public int getUiMode() {
        return uiMode;
    }

    /** 隐 / 行 两态切换。 */
    public void toggleUiMode() {
        setUiMode(uiMode == 3 ? 0 : 3);
    }

    public void setPreopenStale(boolean on) {
        sceneDirty = true;
        preopenStale = on;
    }

    public boolean isPreopenStale() {
        return preopenStale;
    }

    public void setTrend(float[] prices, float pct) {
        sceneDirty = true;
        trend = prices;
        trendPct = pct;
    }

    /** true = no aurora animation, just a dark tinted background + the intraday chart. */
    public void setChartOnly(boolean on) {
        sceneDirty = true;
        chartOnly = on;
    }

    public void setStats(String[] lines) {
        sceneDirty = true;
        stats = lines;
    }

    public void setPrevClose(float v) {
        sceneDirty = true;
        prevClose = v;
    }

    /** 当前显示的自选是否已覆盖 ids 里的每一只（没覆盖 = 刚加了新股，需要马上拉一轮）。 */
    public boolean watchlistCovers(java.util.List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return (watchList == null || watchList.length == 0)
                    && (watchSimple == null || watchSimple.length == 0);
        }
        return coversIn(watchList, ids) || coversIn(watchSimple, ids);
    }

    private static boolean coversIn(StockApi.Quote[] cur, java.util.List<String> ids) {
        if (cur == null || cur.length == 0) return false;
        for (int i = 0; i < ids.size(); i++) {
            final String id = ids.get(i);
            boolean found = false;
            for (int k = 0; k < cur.length; k++) {
                final StockApi.Quote q = cur[k];
                if (q == null) continue;
                if (id.equals(q.secid) || id.equals(q.code)) { found = true; break; }
            }
            if (!found) return false;
        }
        return true;
    }

    void setWatchIds(java.util.List<String> ids) {
        watchIds = ids == null ? null : new java.util.ArrayList<String>(ids);
    }

    /** 这组报价是否覆盖了自选里的每一只（少一只 = 有缺口要补）。 */
    static boolean hasAll(StockApi.Quote[] cur, java.util.List<String> ids) {
        if (ids == null || ids.isEmpty()) return true;
        if (cur == null || cur.length < ids.size()) return false;
        for (int i = 0; i < ids.size(); i++) {
            final String id = ids.get(i);
            boolean found = false;
            for (int k = 0; k < cur.length; k++) {
                final StockApi.Quote q = cur[k];
                if (q != null && (id.equals(q.secid) || id.equals(q.code))) { found = true; break; }
            }
            if (!found) return false;
        }
        return true;
    }

    /** 自选被编辑（删了某只）：立刻把不在当前自选里的那几条从显示里剔掉，不等下一轮抓取。 */
    public void retainWatchlist(java.util.List<String> ids) {
        setWatchIds(ids);
        if (watchSimple != null && watchSimple.length > 0) {
            final java.util.ArrayList<StockApi.Quote> ks = new java.util.ArrayList<StockApi.Quote>();
            for (int i = 0; i < watchSimple.length; i++) {
                final StockApi.Quote q = watchSimple[i];
                if (q == null || ids == null) continue;
                for (int k = 0; k < ids.size(); k++) {
                    final String id = ids.get(k);
                    if ((q.secid != null && q.secid.equals(id)) || (q.code != null && q.code.equals(id))) {
                        ks.add(q);
                        break;
                    }
                }
            }
            watchSimple = ks.isEmpty() ? null : ks.toArray(new StockApi.Quote[0]);
        }
        final StockApi.Quote[] cur = watchList;
        if (cur == null || cur.length == 0) return;
        final int n = cur.length;
        final java.util.ArrayList<StockApi.Quote> keep = new java.util.ArrayList<StockApi.Quote>();
        if (ids != null) {
            // 先按 ids 的顺序取（自选调序立刻生效），再把没在 ids 里的补在后面
            final boolean[] used = new boolean[n];
            for (int k = 0; k < ids.size(); k++) {
                final String id = ids.get(k);
                for (int i = 0; i < n; i++) {
                    if (used[i]) continue;
                    final StockApi.Quote q = cur[i];
                    if (q == null) continue;
                    if ((q.secid != null && q.secid.equals(id))
                            || (q.code != null && q.code.equals(id))) {
                        keep.add(q);
                        used[i] = true;
                        break;
                    }
                }
            }
        }
        boolean changed = keep.size() != n;
        if (!changed) {
            for (int i = 0; i < n; i++) {
                if (keep.get(i) != cur[i]) {
                    changed = true;
                    break;
                }
            }
        }
        if (changed) setWatchlist(keep);
    }

    /** 大盘页自选条用的简版报价（只有名称/现价/涨跌）。空列表表示自选被删光，null 表示这轮没拿到、保留旧的。 */
    public void setWatchSimple(java.util.List<StockApi.Quote> list) {
        sceneDirty = true;
        if (list == null && watchSimple != null && watchSimple.length > 0) return;
        watchSimple = list == null ? null : list.toArray(new StockApi.Quote[0]);
    }

    /** 当前是不是停在大盘页（行情第 1 页）；资讯模式不算。 */
    public boolean onWatchPage() {
        return uiMode != 3 && marketPager.index() == 1;
    }

    /** 翻页/切页时置位；循环里取一次就清（用来立刻补抓当前页要的数据）。 */
    public boolean consumePageSwitch() {
        if (!pageSwitchPending) return false;
        pageSwitchPending = false;
        return true;
    }

    public void setWatchlist(java.util.List<StockApi.Quote> list) {
        sceneDirty = true;
        // 空列表是「自选被删光」的有效状态，必须清掉旧行情；只有 null（抓取失败）才保留旧数据
        if (list == null && watchList != null && watchList.length > 0) return;
        // 注意：Quote 没有 toString()，直接 list.toString() 会带 identity hash → 每轮都不同
        final StringBuilder sbSig = new StringBuilder();
        if (list != null) {
            for (int i = 0; i < list.size() && i < 4; i++) {
                StockApi.Quote qq = list.get(i);
                if (qq != null) sbSig.append(qq.code).append('|');
            }
        }
        final String sig = sbSig.toString();
        if (sig.equals(watchSig)) {
            watchList = list == null ? null : list.toArray(new StockApi.Quote[0]);
            trackWatchAnim();
            return;                       // 同一批自选：保留 easing 状态，别每轮重置
        }
        watchSig = sig;
        miniCharts.resetEase();
        for (int i = 0; i < 8; i++) {
            wPrev[i] = 0d; wPrevPct[i] = 0d;
            wOldPrice[i] = null; wOldPct[i] = null;
            wPending[i] = false; wAnimT[i] = -1000f;
        }
        android.util.Log.d("AuroraMini", "reset ease: " + sig);
        if (list == null) {
            watchList = null;
        } else {
            watchList = list.toArray(new StockApi.Quote[0]);
        }
        trackWatchAnim();
    }

    /** 实时指数报价：用它的开/高/低/现价现补日K、周K 最后一根。 */
    public void setIndexLive(StockApi.Quote q) {
        sceneDirty = true;
        indexLive = q;
        dayLive = Kline.livePatched(dayBars, q, false);
        weekLive = Kline.livePatched(weekBars, q, true);
        if (q != null && q.price > 0d) {
            final float np = (float) q.price, npt = (float) q.pct;
            if (headPrice > 0f && lastT > 0f
                    && (Math.abs(np - headPrice) >= 0.004f || Math.abs(npt - headPct) >= 0.004f)) {
                headOld = String.format(Locale.US, "上证 %.2f  ", headPrice) + pct2(headPct);
                headDir = np >= headPrice ? 1 : -1;
                headPending = true;
            }
            headPrice = np;
            headPct = npt;
        }
    }

    /** 当前所属的“交易日”：开盘前（及周末）仍算上一个交易日，避免把收盘数据当成新的一天 */
    private static String sessionDayKey() {
        return StockCalendar.tradingDayKey();
    }

    private static String todayKey() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return String.format(java.util.Locale.US, "%04d-%02d-%02d",
                c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1,
                c.get(java.util.Calendar.DAY_OF_MONTH));
    }

    /** 今天是否交易日（周末 / 官方日历休市 → false）：标题日期标志与资讯模式日期都用它。 */
    static boolean tradeDayToday() {
        try {
            return StockCalendar.isTradeDayToday();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 标题要显示的交易日 yyyy-MM-dd：优先用行情自带的日期（交易日 09:10 后还没翻到当天时按当天），
     * 没有实时报价（休市 / 冷启动）就用当前交易日，保证日期一直都在。
     */
    String headShowDay() {
        try {
            final String sday = sessionDayKey();
            if (indexLive != null && indexLive.day != null && indexLive.day.length() >= 10) {
                String d = indexLive.day;
                if (StockCalendar.isTradingSession() && d.compareTo(sday) < 0) d = sday;
                return d;
            }
            return sday;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 标题/资讯模式的日期文本：「MM-dd」。 */
    String headDayMmdd() {
        final String d = headShowDay();
        return d != null && d.length() >= 10 ? d.substring(5, 10) : null;
    }



    public void setChartMode(int mode) {
        sceneDirty = true;
        chartMode = ((mode % 4) + 4) % 4;
        miniCharts.resetEase();
    }

    public int getChartMode() {
        return chartMode;
    }

    public void setDayBars(java.util.List<StockApi.Bar> bars) {
        sceneDirty = true;
        dayBars = bars;
        dayLive = Kline.livePatched(bars, indexLive, false);
    }

    public void setFiveBars(java.util.List<StockApi.Bar> bars) {
        sceneDirty = true;
        fiveBars = bars;
    }

    public void setWeekBars(java.util.List<StockApi.Bar> bars) {
        sceneDirty = true;
        weekBars = bars;
        weekLive = Kline.livePatched(bars, indexLive, true);
    }

    /** mode: 1 日K / 2 周K / 3 五日；bars 与 ids 一一对应，按代码存，不按行号。 */
    public void setWatchBars(java.util.List<java.util.List<StockApi.Bar>> bars, int mode, java.util.List<String> ids) {
        sceneDirty = true;
        if (bars == null || ids == null || mode < 1 || mode > 3) return;
        java.util.HashMap<String, java.util.List<StockApi.Bar>> m =
                new java.util.HashMap<String, java.util.List<StockApi.Bar>>(barsById);
        java.util.Iterator<String> it = m.keySet().iterator();
        while (it.hasNext()) {
            if (it.next().startsWith(mode + ":")) it.remove();
        }
        int put = 0;
        for (int i = 0; i < ids.size() && i < bars.size(); i++) {
            java.util.List<StockApi.Bar> b = bars.get(i);
            if (b != null && b.size() > 1) {
                m.put(mode + ":" + ids.get(i), b);
                put++;
            }
        }
        if (put > 0) barsById = m;
    }

    /** 单只写入指标/分时/K 线（增量刷新：每只抓回来就上屏，不互相等）。 */
    public void putWatchMa(String id, float[] v) {
        sceneDirty = true;
        if (id == null || v == null) return;
        java.util.HashMap<String, float[]> m = new java.util.HashMap<String, float[]>(maById);
        m.put(id, v);
        maById = m;
    }

    public void putWatchTrend(String id, float[] v) {
        sceneDirty = true;
        if (id == null || v == null || v.length <= 1) return;
        java.util.HashMap<String, float[]> m = new java.util.HashMap<String, float[]>(trendById);
        m.put(id, v);
        trendById = m;
    }

    public void putWatchBars(String id, int mode, java.util.List<StockApi.Bar> b) {
        sceneDirty = true;
        if (id == null || b == null || b.size() <= 1 || mode < 1 || mode > 3) return;
        java.util.HashMap<String, java.util.List<StockApi.Bar>> m =
                new java.util.HashMap<String, java.util.List<StockApi.Bar>>(barsById);
        m.put(mode + ":" + id, b);
        barsById = m;
    }

    /** MA5/MA20/MA60：与 ids 一一对应，按代码存。 */
    public void setWatchMa(java.util.List<float[]> list, java.util.List<String> ids) {
        sceneDirty = true;
        if (list == null || ids == null) return;
        java.util.HashMap<String, float[]> m = new java.util.HashMap<String, float[]>();
        for (int i = 0; i < ids.size() && i < list.size(); i++) {
            float[] v = list.get(i);
            if (v != null) m.put(ids.get(i), v);
        }
        if (!m.isEmpty()) maById = m;
    }

    /** 分时：与 ids 一一对应，按代码存；某只抓失败就沿用该代码的旧值（绝不拿别的票的线顶上）。 */
    public void setWatchTrends(java.util.List<float[]> trends, java.util.List<String> ids) {
        sceneDirty = true;
        if (trends == null || ids == null) return;
        java.util.HashMap<String, float[]> m = new java.util.HashMap<String, float[]>();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            float[] v = i < trends.size() ? trends.get(i) : null;
            if (v == null) v = trendById.get(id);
            if (v != null) m.put(id, v);
        }
        if (m.isEmpty()) return;
        trendById = m;
    }

    private String wid(int i) {
        if (watchList == null || i < 0 || i >= watchList.length) return null;
        StockApi.Quote q = watchList[i];
        return q == null ? null : q.secid;
    }

    float[] trendOf(int i) {
        String k = wid(i);
        return k == null ? null : trendById.get(k);
    }

    float[] maOf(int i) {
        String k = wid(i);
        return k == null ? null : maById.get(k);
    }

    java.util.List<StockApi.Bar> barsOf(int i) {
        String k = wid(i);
        return k == null ? null : barsById.get(chartMode + ":" + k);
    }

    /** Reference indices (深证成指 / 创业板指 / 沪深300 / 科创50) drawn as a 2-column grid. */
    public void setIndices(java.util.List<StockApi.Quote> list) {
        sceneDirty = true;
        indexGrid = list == null ? null : list.toArray(new StockApi.Quote[0]);
    }

    /** 美股盘中（北京夜里）只刷新道指/纳指/标普三条：按 secid 替换指数网格里对应项，不动 A 股那些。 */
    public void mergeUsIndices(java.util.List<StockApi.Quote> us) {
        sceneDirty = true;
        if (us == null || us.isEmpty()) return;
        if (indexGrid == null || indexGrid.length == 0) {
            indexGrid = us.toArray(new StockApi.Quote[0]);
            return;
        }
        final java.util.ArrayList<StockApi.Quote> merged =
                new java.util.ArrayList<StockApi.Quote>(java.util.Arrays.asList(indexGrid));
        boolean changed = false;
        for (StockApi.Quote nq : us) {
            if (nq == null || nq.secid == null) continue;
            boolean hit = false;
            for (int i = 0; i < merged.size(); i++) {
                final StockApi.Quote o = merged.get(i);
                if (o != null && nq.secid.equals(o.secid)) {
                    merged.set(i, nq);
                    hit = true;
                    changed = true;
                    break;
                }
            }
            if (!hit) {                 // 旧快照里没有这条：直接追加上，别等下一轮全量
                merged.add(nq);
                changed = true;
            }
        }
        if (changed) indexGrid = merged.toArray(new StockApi.Quote[0]);
    }

    /** Hot industry sectors drawn as one line below the index grid. */
    public void setSectors(java.util.List<StockApi.Sector> list) {
        setSectors(list, System.currentTimeMillis());
    }

    public void setSectors(java.util.List<StockApi.Sector> list, long at) {
        sceneDirty = true;
        secAt = at;
        final StockApi.Sector[] arr = list == null ? null : list.toArray(new StockApi.Sector[0]);
        final String sig = boardSig(arr);
        if (arr != null && arr.length > 0) {
            if (sectorSig.length() > 0 && !sig.equals(sectorSig) && sectorList != null) {
                sectorOld = sectorList;
                sectorPending = true;
            }
            sectorSig = sig;
        }
        sectorList = arr;
    }

    /** Hot concept boards drawn as a second line below the sector line. */
    public void setConcepts(java.util.List<StockApi.Sector> list) {
        setConcepts(list, System.currentTimeMillis());
    }

    public void setConcepts(java.util.List<StockApi.Sector> list, long at) {
        sceneDirty = true;
        conAt = at;
        final StockApi.Sector[] arr = list == null ? null : list.toArray(new StockApi.Sector[0]);
        final String sig = boardSig(arr);
        if (arr != null && arr.length > 0) {
            if (conceptSig.length() > 0 && !sig.equals(conceptSig) && conceptList != null) {
                conceptOld = conceptList;
                conceptPending = true;
            }
            conceptSig = sig;
        }
        conceptList = arr;
    }

    /** True if the tap point (surface px) lands on the 「＋ 添加个股」 button. */
    public int getBgMode() {
        return bgMode;
    }

    public void setBgMode(int m) {
        sceneDirty = true;
        if (bgMode != 2) {
            bgMode = 2;
            bgShaders = null;
        }
    }

    /** 纯黑/渐变模式已移除，背景只通过图片切换（由 StockBg.cycleBackground 负责）。 */
    public int nextBgMode() {
        return 2;
    }

    public boolean hasBgImage() {
        return bgImagePath != null && new java.io.File(bgImagePath).exists();
    }

    public void setScene(boolean on, boolean baked) {
        sceneDirty = true;
        sceneMode = on;
        sceneBaked = baked;
    }

    /** 兼容旧接口：等于在行情 / 资讯之间切换。 */
    public void setDataVisible(boolean v) {
        sceneDirty = true;
        if (v == dataVisible) return;
        setUiMode(v ? 0 : 3);
    }

    public boolean isDataVisible() {
        return dataVisible;
    }

    boolean sceneActive() {
        return sceneMode && bgMode == 2 && (bgBitmap != null || bgBaked != null);
    }

    /**
     * 是否需要重力视差：场景模式下整屏烘焙成一张图，不需要。
     * 只看模式、不看位图此刻有没有解码好——releaseCaches() 之后 bgBitmap 为空，
     * 若用 sceneActive() 判断会误以为"非场景"又把传感器注册上。
     */
    public boolean wantsParallax() {
        return !(sceneMode && bgMode == 2);
    }

    public void setBgImagePath(String path) {
        sceneDirty = true;
        if (path == null ? bgImagePath != null : !path.equals(bgImagePath)) {
            bgImagePath = path;
            bgBitmap = null;
            bgBaked = null;
        }
    }

    /** 图片文件被替换后调用：下一帧重新解码。 */
    public void reloadBgImage() {
        bgBitmap = null;
        bgBlurBitmap = null;
        bgBaked = null;
        sceneDirty = true;
    }

    /**
     * 不可见 / 壁纸销毁时放掉一切位图缓存：场景整屏缓存、背景烘焙、原图、缩略图。
     * 都只是缓存，下次可见时按 bgImagePath 懒重建（ensureBgBitmap / bakePhotoBg / bakeScene）。
     * 调用方持锁（渲染线程不会同时在用）。
     */
    public void releaseCaches() {
        if (sceneBmp != null) {
            sceneBmp.recycle();
            sceneBmp = null;
        }
        if (bgBaked != null) {
            bgBaked.recycle();
            bgBaked = null;
        }
        if (bgBitmap != null) {
            bgBitmap.recycle();
            bgBitmap = null;
        }
        if (bgBlurBitmap != null) {
            bgBlurBitmap.recycle();
            bgBlurBitmap = null;
        }
        bgBakedW = 0;
        bgBakedH = 0;
        sceneDirty = true;
    }

    /** 场景模式不吃传感器视差：倾斜不需要重绘整屏。 */
    public boolean usesParallax() {
        return !sceneActive();
    }

    /** 给场景内用到的几个 paint 统一挂/摘色调滤镜（替代整屏 saveLayer 的 ColorMatrix）。 */
    private void setSceneFilters(boolean on) {
        final android.graphics.ColorFilter cf = on ? sceneFilter : null;
        ln.setColorFilter(cf);
        fl.setColorFilter(cf);
        txt.setColorFilter(cf);
        news.setColorFilter(cf);
    }

    /** 把「主图 + 指数/板块/情绪 + 统计 + 自选」整屏内容烤进 sceneBmp（不带色调，blit 时再上滤镜）。 */
    private void bakeScene() {
        if (w <= 0 || h <= 0) return;
        try {
            // 只烤内容真正占的那块（场景坐标 y: 0 ~ 内容底），比整屏省一半显存
            final int x0 = Math.max(0, (int) Math.floor(sceneTx) - 2);
            final int y0 = Math.max(0, (int) Math.floor(sceneTy) - 2);
            final int x1 = Math.min(w, (int) Math.ceil(sceneTx + sceneS * w) + 2);
            final int y1 = Math.min(h, (int) Math.ceil(sceneTy + sceneS * sceneContentBottomY()) + 10);
            final int bw = x1 - x0, bh = y1 - y0;
            if (bw <= 0 || bh <= 0) return;
            if (sceneBmp == null || sceneBmp.getWidth() != bw || sceneBmp.getHeight() != bh) {
                if (sceneBmp != null) sceneBmp.recycle();
                sceneBmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            }
            final Canvas bc = new Canvas(sceneBmp);
            bc.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR);
            bc.save();
            bc.translate(-x0, -y0);
            bc.translate(sceneTx, sceneTy);
            bc.scale(sceneS, sceneS);
            drawSceneContent(bc);
            bc.restore();
            sceneBmpX = x0;
            sceneBmpY = y0;
            sceneDirty = false;
        } catch (Throwable th) {
            sceneBmp = null;
            sceneDirty = true;
        }
    }


    private Bitmap bgBitmap = null;
    private Bitmap bgBlurBitmap = null;
    private String bgImagePath = null;
    private final Path glassPath = new Path();
    // 场景大屏：背景图里自带一块"行情大屏"，数据按固定变换缩小画进屏幕里
    private boolean sceneMode = false;   // 0.0.2 场景模式开
    private boolean sceneBaked = true;   // true=背景自带屏框（内置场景图）；false=相册图，程序补画屏框
    // 动态取背景色：数据图层用 ColorMatrix 向背景主色靠拢，不同背景自动换一套"融进去"的文字色
    private final Paint sceneLayerPaint = new Paint();
    /** 场景色调滤镜（按背景主色动态生成）：逐 paint 挂上去替代整屏 saveLayer + ColorMatrix。 */
    private android.graphics.ColorFilter sceneFilter = null;
    /** 场景内容整屏缓存（数据不变时每帧只 blit 一次）；动效帧/数据变更时重烤。 */
    private Bitmap sceneBmp = null;
    private int sceneBmpX = 0, sceneBmpY = 0;
    private boolean sceneDirty = true;
    private final Paint sceneBlitPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    /** 背景照片烤成的整屏位图：避免每帧对原图做双线性缩放采样。 */
    private Bitmap bgBaked = null;
    private int bgBakedW = 0, bgBakedH = 0;
    private float bgAvgR = 128f, bgAvgG = 128f, bgAvgB = 128f, bgLum = 100f;
    int sceneShadowCol = 0xCC000000;
    private float sceneDr = 0f, sceneDg = 0f, sceneDb = 0f;
    float sceneS = 0.86f;
    float sceneTx = 0.06984f;
    float sceneTy = 0.05070f;
    private static final float SCENE_S_MAX = 0.96f;   // 内容真正左右贴住框（虚拟内容 0.045w~0.955w）
    private static final float SCENE_TOP = 0.260f;    // 内容顶（避开锁屏时钟）

    /** 按自选数量动态算场景缩放：内容宽始终贴住透明框两侧，1 只自选时放到最大（0.96），多了自动缩。 */
    private void updateSceneGeometry() {
        if (w > 0 && sceneBmp != null && sceneBmp.getHeight() > 0) {
            // 尺寸/变换变了 → 缓存的裁剪区域也会变，直接作废（每帧只做两次浮点比较）
            final int wantH = (int) Math.ceil(sceneTy + sceneS * sceneContentBottomY()) + 10
                    - Math.max(0, (int) Math.floor(sceneTy) - 2);
            if (wantH != sceneBmp.getHeight()) sceneDirty = true;
        }
        // 固定最大宽度（内容左右永远贴满 0.045w~0.955w）；加自选只向下延伸，不再缩窄
        final float ss = SCENE_S_MAX;
        sceneS = ss;
        sceneTx = 0.5f * w * (1f - ss);
        sceneTy = SCENE_TOP * h - ss * 0.255f * h;
    }
    private final Paint photoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Rect photoSrc = new Rect();
    private final Rect photoDst = new Rect();

    private void ensureBgBitmap() {
        if (bgBitmap != null || bgBaked != null) return;
        if (bgImagePath == null) return;
        final java.io.File f = new java.io.File(bgImagePath);
        if (!f.exists() || f.length() < 512) return;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(bgImagePath, o);
            final int sw = o.outWidth;
            if (sw <= 0) return;
            int sample = 1;
            while (w > 0 && sw / (sample * 2) >= w && sample < 8) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            o2.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bm = BitmapFactory.decodeFile(bgImagePath, o2);
            if (bm != null) {
                bgBitmap = bm;
                // 极小缩略图当"毛玻璃"底：拉伸后就是背景图的柔焦颜色，和整图同色同构图
                bgBlurBitmap = Bitmap.createScaledBitmap(bm, 128,
                        Math.max(2, Math.round(128f * bm.getHeight() / bm.getWidth())), true);
                analyzeBgPalette(bgBlurBitmap);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 从背景缩略图里取主色（按饱和度加权）与亮度，动态生成与背景融合的文字配色矩阵。 */
    private void analyzeBgPalette(Bitmap small) {
        try {
            final int bw = small.getWidth(), bh = small.getHeight();
            final int[] px = new int[bw * bh];
            small.getPixels(px, 0, bw, 0, 0, bw, bh);
            double sr = 0, sg = 0, sb = 0, sw = 0, lum = 0;
            for (int c : px) {
                int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
                float sat = (mx - mn) / 255f;
                float wt = 0.22f + sat * sat * 6f;
                sr += r * wt; sg += g * wt; sb += b * wt; sw += wt;
                lum += 0.2126 * r + 0.7152 * g + 0.0722 * b;
            }
            bgAvgR = (float) (sr / sw);
            bgAvgG = (float) (sg / sw);
            bgAvgB = (float) (sb / sw);
            bgLum = (float) (lum / px.length);
            updateSceneColors();
        } catch (Throwable ignored) {
        }
    }

    private void updateSceneColors() {
        final float L = (bgAvgR + bgAvgG + bgAvgB) / 3f;
        final float cr = Math.max(-1f, Math.min(1f, (bgAvgR - L) / 110f));
        final float cg = Math.max(-1f, Math.min(1f, (bgAvgG - L) / 110f));
        final float cb = Math.max(-1f, Math.min(1f, (bgAvgB - L) / 110f));
        final float ln = Math.max(0f, Math.min(1f, (bgLum - 45f) / 135f));  // 场景亮度 0..1
        final float gain = 15f + 9f * ln;
        sceneDr = cr * gain + (ln - 0.5f) * 3f;
        sceneDg = cg * gain + (ln - 0.5f) * 2f;
        sceneDb = cb * gain + (1f - ln) * 8f;
        float[] m = {
                0.97f, 0.03f, 0.02f, 0f, 12f + sceneDr,
                0.03f, 0.95f, 0.03f, 0f, 11f + sceneDg,
                0.03f, 0.04f, 0.95f, 0f, 18f + sceneDb,
                0f, 0f, 0f, 1f, 0f};
        final android.graphics.ColorFilter cf = new android.graphics.ColorMatrixColorFilter(
                new android.graphics.ColorMatrix(m));
        sceneFilter = cf;
        sceneDirty = true;
        sceneLayerPaint.setColorFilter(cf);
        sceneShadowCol = ((0xB8 + (int) (50f * ln)) << 24);
    }

    /** 背景图：场景图直接铺满（内置图自带行情大屏的框/光/前景；相册图由程序补画屏框），
     *  数据随后按 SCENE_S 变换画进屏幕区域。 */
    /** 把背景图按「铺满裁切」一次性烤成整屏位图（只在换图/换尺寸时重建）。 */
    private void bakePhotoBg() {
        final Bitmap bm = bgBitmap;
        if (bm == null || w <= 0 || h <= 0) return;
        final int bw = bm.getWidth(), bh = bm.getHeight();
        if (bw <= 0 || bh <= 0) return;
        try {
            final Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            final float sc = Math.max((float) w / bw, (float) h / bh);
            final float sw = w / sc, sh = h / sc;
            final float sx = Math.max(0f, (bw - sw) * 0.5f);
            final float sy = Math.max(0f, (bh - sh) * 0.5f);
            photoSrc.set(Math.round(sx), Math.round(sy), Math.round(sx + sw), Math.round(sy + sh));
            photoDst.set(0, 0, w, h);
            final Canvas c = new Canvas(out);
            c.drawBitmap(bm, photoSrc, photoDst, photoPaint);
            bgBaked = out;
            bgBakedW = w;
            bgBakedH = h;
            bgBitmap = null;   // 烤完就放掉原图（14MB），换背景/改尺寸时按路径重解
        } catch (Throwable th) {
            bgBaked = null;
        }
    }

    private void drawPhotoBg(Canvas canvas) {
        if (bgBitmap == null && bgBaked == null) return;
        if (bgBitmap == null) ensureBgBitmap();
        if (bgBaked == null || bgBakedW != w || bgBakedH != h) {
            if (bgBitmap == null) { bgBaked = null; ensureBgBitmap(); }
            bakePhotoBg();
        }
        if (bgBaked != null) {
            canvas.drawBitmap(bgBaked, 0f, 0f, null);   // 1:1 贴图，不再做缩放采样
            return;
        }
        final Bitmap bm = bgBitmap;
        final int bw = bm.getWidth(), bh = bm.getHeight();
        if (bw <= 0 || bh <= 0) return;
        final float sc = Math.max((float) w / bw, (float) h / bh);
        final float sw = w / sc, sh = h / sc;
        final float sx = Math.max(0f, (bw - sw) * 0.5f);
        final float sy = Math.max(0f, (bh - sh) * 0.5f);
        photoSrc.set(Math.round(sx), Math.round(sy), Math.round(sx + sw), Math.round(sy + sh));
        photoDst.set(0, 0, w, h);
        canvas.drawBitmap(bm, photoSrc, photoDst, photoPaint);
    }

    /** 文字区背后的毛玻璃：整块直边矩形，内部均匀强模糊 + 统一深色层，无内部渐变、无羽化、无描边。 */
    private void drawSceneGlass(Canvas canvas, boolean newsOnly) {
        if (bgBlurBitmap == null) return;
        updateSceneGeometry();
        final float left = w * Layouts.MARGIN;
        final float right = w * (1f - Layouts.MARGIN);
        final float top = sceneTy + sceneS * h * Layouts.TOP;
        final float bottom = sceneTy + sceneS * h * Layouts.BOT;
        try {
            final int bw = bgBlurBitmap.getWidth(), bh = bgBlurBitmap.getHeight();
            final float sc = Math.max((float) w / bw, (float) h / bh);
            final float dx = (w - bw * sc) * 0.5f, dy = (h - bh * sc) * 0.5f;
            android.graphics.Matrix mm = new android.graphics.Matrix();
            mm.setScale(sc, sc);
            mm.postTranslate(dx, dy);
            BitmapShader bs = new BitmapShader(bgBlurBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            bs.setLocalMatrix(mm);
            fl.setStyle(Paint.Style.FILL);
            fl.setShader(bs);
            fl.setAlpha(255);
            fl.setMaskFilter(null);
            // 圆角矩形：比直角柔和，也和卡片/新闻带的圆角呼应
            final float rad = w * 0.026f;
            canvas.drawRoundRect(left, top, right, bottom, rad, rad, fl);
            fl.setShader(null);
            final float ln2 = Math.max(0f, Math.min(1f, (bgLum - 45f) / 135f));
            // 底板再压暗一档：行情与资讯都从 0.59 起，亮背景上白字也压得住
            final int ga = newsOnly ? Math.min(245, (int) (176f + 56f * ln2)) : (int) (150f + 46f * ln2);
            fl.setColor((ga << 24) | 0x0A1018);
            canvas.drawRoundRect(left, top, right, bottom, rad, rad, fl);
            // 玻璃质感：顶部一条由亮到透明的内高光 + 外圈细描边
            fl.setStyle(Paint.Style.STROKE);
            fl.setStrokeWidth(Math.max(1.4f, w * 0.0016f));
            fl.setColor(0x24FFFFFF);
            canvas.drawRoundRect(left, top, right, bottom, rad, rad, fl);
            fl.setStyle(Paint.Style.FILL);
            fl.setStrokeWidth(0f);
            fl.setAlpha(255);
        } catch (Throwable ignored) {
            fl.setShader(null);
            fl.setMaskFilter(null);
            fl.setAlpha(255);
        }
    }

    private android.graphics.Path glassPathObj = null;

    private android.graphics.Path glassPath(float l, float t, float r, float b, float rad) {
        if (glassPathObj == null) glassPathObj = new android.graphics.Path();
        glassPathObj.reset();
        glassPathObj.addRoundRect(new android.graphics.RectF(l, t, r, b), rad, rad,
                android.graphics.Path.Direction.CW);
        return glassPathObj;
    }

    /** 内容底边：行情两页与资讯页共用同一块版心，底板上下沿固定，不再随自选数量伸缩。 */
    private float sceneContentBottomY() {
        // 面板到 BOT*h 为止；翻页条在面板外侧下方，缓存位图要连它一起盖住
        return Layouts.navRow(w, h).bottom;
    }

    private Shader bgLin = null, bgGlow1 = null, bgGlow2 = null, bgGlow3 = null;
    private Object bgShaders = null;

    /** 静态极光渐变：深蓝夜空 + 两团极光柔光，纯常量渐变，不跑动画。 */
    private void drawAuroraBg(Canvas canvas) {
        if (bgShaders == null || !(bgShaders instanceof float[])) {
            float[] d = new float[]{w, h};
            bgLin = new LinearGradient(0f, 0f, 0f, h,
                    new int[]{0xFF33112F, 0xFF2A0E28, 0xFF210B22, 0xFF1A0A1D},
                    new float[]{0f, 0.34f, 0.72f, 1f}, Shader.TileMode.CLAMP);
            bgGlow1 = new RadialGradient(w * 0.24f, h * 0.08f, w * 0.70f,
                    new int[]{0x8CE04A7E, 0x40A82D5E, 0x00000000},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
            bgGlow2 = new RadialGradient(w * 0.80f, h * 0.03f, w * 0.62f,
                    new int[]{0x707A4CE8, 0x2E5436C0, 0x00000000},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            bgGlow3 = new RadialGradient(w * 0.52f, h * 0.50f, w * 0.85f,
                    new int[]{0x3DC4405E, 0x18301F2E, 0x00000000},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            bgShaders = d;
        }
        fl.setStyle(Paint.Style.FILL);
        fl.setShader(bgLin);
        canvas.drawRect(0f, 0f, w, h, fl);
        fl.setShader(bgGlow2);
        canvas.drawRect(0f, 0f, w, h * 0.55f, fl);
        fl.setShader(bgGlow1);
        canvas.drawRect(0f, 0f, w, h * 0.60f, fl);
        fl.setShader(bgGlow3);
        canvas.drawRect(0f, 0f, w, h * 0.80f, fl);
        fl.setShader(null);
    }

    public boolean hitAddButton(float x, float y) {
        if (!dataVisible) return false;
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        return x >= btnX1 && x <= btnX2 && y >= btnY1 && y <= btnY2;
    }

    private void build() {
        final int th = theme;

        // ---- stars ----
        final int n = STAR_COUNT[th];
        starX = new float[n];
        starY = new float[n];
        starR = new float[n];
        starPhase = new float[n];
        starSpeed = new float[n];
        Random rnd = new Random(SEED[th]);
        final float scale = (float) Math.pow(w / 1080f, 0.7f);
        for (int i = 0; i < n; i++) {
            starX[i] = rnd.nextFloat() * w;
            starY[i] = rnd.nextFloat() * STAR_MAX_Y[th] * h;
            starR[i] = (0.7f + rnd.nextFloat() * 1.5f) * scale;
            starPhase[i] = rnd.nextFloat() * 6.2832f;
            starSpeed[i] = 0.35f + rnd.nextFloat() * 0.95f;
        }

        // ---- bottom fade ----
        fadePaint.setShader(new LinearGradient(0, 0.70f * h, 0, h,
                new int[]{0x00000000, 0x16000000, 0x46000000, 0x76000000, 0x8C000000},
                new float[]{0f, 0.25f, 0.5f, 0.75f, 1f}, Shader.TileMode.CLAMP));

        buildColors();
        sceneDirty = true;
    }

    /** (Re)builds every colour-dependent shader from the current bias. */
    private void buildColors() {
        final int th = theme;
        final float ak = Math.min(1f, Math.abs(bias));
        final int tgt = bias >= 0f ? UP_RED : DOWN_GREEN;

        final int top = mixColor(BG_TOP[th], tgt, ak * 0.16f);
        final int bot = mixColor(BG_BOT[th], tgt, ak * 0.30f);
        bgPaint.setShader(new LinearGradient(0, 0, 0, h, top, bot, Shader.TileMode.CLAMP));

        bandCol[0] = mixColor(BANDS[th][0], tgt, ak * 0.88f);
        bandCol[1] = mixColor(BANDS[th][1], tgt, ak * 0.81f);
        bandCol[2] = mixColor(BANDS[th][2], tgt, ak * 0.74f);

        final float gx = GLOW[th][0] * w;
        final float gy = GLOW[th][1] * h;
        final float gr = GLOW[th][2] * h;
        final int gcol = bandCol[0];
        glowPaint.setShader(new RadialGradient(gx, gy, gr,
                new int[]{withAlpha(gcol, GLOW[th][3]), withAlpha(gcol, GLOW[th][3] * 0.45f), 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));

        // ---- band gradients ----
        for (int b = 0; b < 3; b++) {
            for (int layer = 0; layer < 2; layer++) {
                final float amp = AMP[th] * h * (layer == 0 ? 1f : 1.25f);
                final float base = BAND_Y[th][b] * h;
                final float fall = (layer == 0 ? 0.42f : 0.33f) * h;
                final float alphaMul = layer == 0 ? 0.74f : 0.45f;
                final float y0 = base - 1.8f * amp;
                final float y1 = base - 0.2f * amp;
                final float y2 = base + 0.12f * h;
                final float y3 = base + 0.28f * h;
                final float y4 = base + fall;
                final int col = bandCol[b];
                final int[] cols = {
                        withAlpha(col, 0f),
                        withAlpha(col, 0.62f * alphaMul),
                        withAlpha(col, 0.34f * alphaMul),
                        withAlpha(col, 0.14f * alphaMul),
                        withAlpha(col, 0f),
                };
                final float span = y4 - y0;
                final float[] pos = {0f, (y1 - y0) / span, (y2 - y0) / span, (y3 - y0) / span, 1f};
                bandShaders[b * 2 + layer] = new LinearGradient(0, y0, 0, y4, cols, pos,
                        Shader.TileMode.CLAMP);
            }
        }
    }

    public void draw(Canvas canvas, float t, float xOffset) {
        if (w <= 0 || h <= 0) return;
        lastT = t;
        consumePending();
        news.syncNewsClock();          // 推进新闻页时钟（资讯页要用）
        final long now = nowMs();
        marketPager.tick(now);   // 行情两页只手动翻：dwell=0 时恒不翻，这里只为推进时钟
        if (stripPager.tick(now)) sceneDirty = true;    // 自选条：到点换下一对

        // 背景：0 纯黑（OLED 省电）/ 1 静态极光渐变 / 2 图片（数据叠在图上，柔和压暗融合）
        if (bgMode == 2) {
            ensureBgBitmap();
            if (bgBitmap != null || bgBaked != null) {
                drawPhotoBg(canvas);
                if (sceneMode) drawSceneGlass(canvas, !dataVisible);
            } else canvas.drawColor(0xFF000000);
        } else if (bgMode == 1) {
            drawAuroraBg(canvas);
        } else {
            canvas.drawColor(0xFF000000);
        }

        // 传感器视差：整页内容按倾斜做几像素偏移（缓动逼近目标）
        final float tgx = -tiltNX * 0.0075f * w;
        final float tgy = tiltNY * 0.0050f * w;
        parX += (tgx - parX) * 0.22f;
        parY += (tgy - parY) * 0.22f;
        if (Math.abs(tgx - parX) < 0.1f) parX = tgx;
        if (Math.abs(tgy - parY) < 0.1f) parY = tgy;

        final boolean sc = sceneActive();
        if (sc) updateSceneGeometry();

        if (!dataVisible) {
            // 资讯模式：行情全关，只画要闻两块面板 + 控制按钮
            if (sc) {
                canvas.save();
                canvas.translate(sceneTx, sceneTy);
                canvas.scale(sceneS, sceneS);
            }
            setSceneFilters(sc);
            hiddenPage.draw(canvas);
            drawNavPill(canvas, news.hiddenNavIndex(), news.hiddenNavCount());
            drawButtons(canvas);
            setSceneFilters(false);
            if (sc) canvas.restore();
            return;
        }

        if (sc) {
            // 场景模式：内容走缓存位图（数据没变、没动画时每帧只是一次 1:1 贴图）；
            // 动画帧、数据变更直接画，动画结束后重烤一次。
            final boolean anim = isAnimating(t);
            if (anim) sceneDirty = true;
            boolean cached = false;
            if (!anim) {
                if (sceneDirty || sceneBmp == null) bakeScene();
                cached = sceneBmp != null && !sceneDirty;
            }
            if (cached) {
                sceneBlitPaint.setColorFilter(sceneFilter);
                // 内容位图只在圆角底板内部可见，别让四角方角露出来
                final float gl = w * Layouts.MARGIN, gr = w * (1f - Layouts.MARGIN);
                final float gt = sceneTy + sceneS * h * Layouts.TOP;
                final float gb = sceneTy + sceneS * h * Layouts.BOT;
                final float gra = w * 0.026f;
                canvas.save();
                canvas.clipPath(glassPath(gl, gt, gr, gb, gra));
                canvas.drawBitmap(sceneBmp, sceneBmpX, sceneBmpY, sceneBlitPaint);
                canvas.restore();
            } else {
                canvas.save();
                canvas.translate(sceneTx, sceneTy);
                canvas.scale(sceneS, sceneS);
                canvas.clipPath(glassPath(w * Layouts.MARGIN, h * Layouts.TOP,
                        w * (1f - Layouts.MARGIN), h * Layouts.BOT, w * 0.026f));
                setSceneFilters(true);
                drawSceneContent(canvas);
                setSceneFilters(false);
                canvas.restore();
            }
            // 翻页条画在玻璃底板之外（底边之下），不受那个圆角裁剪影响
            canvas.save();
            canvas.translate(sceneTx, sceneTy);
            canvas.scale(sceneS, sceneS);
            setSceneFilters(true);
            drawPageNav(canvas);
            setSceneFilters(false);
            canvas.restore();
            // 按钮每帧现画（点击态 / 冷却态要即时）
            canvas.save();
            canvas.translate(sceneTx, sceneTy);
            canvas.scale(sceneS, sceneS);
            setSceneFilters(true);
            drawButtons(canvas);
            setSceneFilters(false);
            canvas.restore();
            return;
        }

        // 纯黑 / 极光背景：整页内容按视差偏移直接画
        canvas.save();
        canvas.translate(parX, parY);
        drawSceneContent(canvas);
        drawPageNav(canvas);
        drawButtons(canvas);
        canvas.restore();
    }

    /** 行情当前页：0 大盘 / 1 自选股。 */
    private Page currentMarketPage() {
        return marketPager.index() == 0 ? homePage : watchPage;
    }

    /** 画当前页内容（资讯页不走这里）；翻页条在 drawPageNav 里另外画，场景模式下要画在裁剪区外。 */
    private void drawSceneContent(Canvas canvas) {
        currentMarketPage().draw(canvas);
    }

    /** 版心底部中央的翻页条「‹ 1 / 2 ›」；箭头命中框比字大一圈，好点。 */
    private void drawPageNav(Canvas canvas) {
        drawNavPill(canvas, marketPager.index(), marketPager.count());
    }

    /**
     * 底部翻页胶囊「‹ cur / pages ›」：行情两页和资讯模式的要闻区共用，位置就是版心下方那一行。
     * 命中框写入 pgPrev* / pgNext* / pgTop..pgBot，pgPillL/R 给按钮行定位。
     */
    private void drawNavPill(Canvas canvas, int index, int pages) {
        if (pages <= 1) {
            pgPrevL = pgPrevR = pgNextL = pgNextR = pgTop = pgBot = 0f;
            pgPillL = pgPillR = 0f;
            return;
        }
        final Box nav = Layouts.navRow(w, h);
        txt.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        txt.setTextSize(w * 0.0265f);
        txt.setTextAlign(Paint.Align.CENTER);
        final float cx = w * 0.5f;
        final String cur = (index + 1) + " / " + pages;
        // 宽度固定按「两位数 / 两位数」量：行情「1 / 2」和资讯「1 / 23」同宽，两边按钮的位置才不跟着页数变
        final float curW = txt.measureText("88 / 88");
        // 胶囊底：半透明亮底 + 细描边，压在极光背景上也能看见
        final float pillH = w * 0.040f;
        final float pillW = curW + w * 0.150f;
        final float pillL = cx - pillW * 0.5f, pillR = cx + pillW * 0.5f;
        final float pillT = nav.centerY() - pillH * 0.5f, pillB = nav.centerY() + pillH * 0.5f;
        final float pr = pillH * 0.5f;
        fl.setStyle(Paint.Style.FILL);
        fl.setColor(0x8C0A1420);
        canvas.drawRoundRect(pillL, pillT, pillR, pillB, pr, pr, fl);
        fl.setStyle(Paint.Style.STROKE);
        fl.setStrokeWidth(w * 0.0020f);
        fl.setColor(0xB37FE7FF);
        canvas.drawRoundRect(pillL, pillT, pillR, pillB, pr, pr, fl);
        fl.setStyle(Paint.Style.FILL);
        final float base = nav.centerY() - (txt.getFontMetrics().ascent + txt.getFontMetrics().descent) * 0.5f;
        Txt.shadow(txt, sceneActive(), w, sceneShadowCol);
        txt.setFakeBoldText(true);
        // 彩色文字、几乎不透明：箭头金色、页码青色
        txt.setColor(0xFFFFD166);
        canvas.drawText("‹", cx - curW * 0.5f - w * 0.040f, base, txt);
        canvas.drawText("›", cx + curW * 0.5f + w * 0.040f, base, txt);
        txt.setColor(0xFF7FE7FF);
        canvas.drawText(cur, cx, base, txt);
        txt.setFakeBoldText(false);
        // 命中框收在胶囊里：两侧还排着四个按钮，命中区不能伸到它们头上
        pgPillL = pillL;
        pgPillR = pillR;
        pgTop = pillT - w * 0.006f;
        pgBot = pillB + w * 0.006f;
        pgPrevL = pillL;
        pgPrevR = cx - w * 0.006f;
        pgNextL = cx + w * 0.006f;
        pgNextR = pillR;
        txt.setTextAlign(Paint.Align.LEFT);
    }

    /** 手动翻页（+1 下一页 / -1 上一页）：翻过一次就停一轮自动轮播。 */
    public void flipPage(int dir) {
        if (uiMode == 3) { news.hiddenNavStep(dir); return; }
        final int before = marketPager.index();
        marketPager.step(dir, nowMs());
        if (marketPager.index() != before) pageSwitchPending = true;
        sceneDirty = true;
    }

    /** 点翻页箭头：0 没命中 / -1 上一页 / +1 下一页。 */
    public int hitPageArrow(float x, float y) {
        if (uiMode != 3 && marketPager.count() <= 1) return 0;
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        if (pgBot <= pgTop) return 0;
        if (y < pgTop || y > pgBot) return 0;
        if (x >= pgPrevL && x <= pgPrevR) return -1;
        if (x >= pgNextL && x <= pgNextR) return 1;
        return 0;
    }

    /**
     * 当前画面缺不缺数据（缺了调用方就该补一轮，闭市也补）。
     * 「缺」= 没有数据 或 数据不新鲜（更新时间按 TtlCache.freshAt 判：交易时段看 TTL、闭市看是不是收盘后抓的）。
     * 大盘页：上证报价 / 主图（当前图表模式）/ 指数格 / 板块 / 情绪 / 简版报价。
     * 个股页：上证报价 / 指数格 / 板块 / 情绪 / 完整报价 / 当前图表模式那一种迷你图（分时不拉K线，反之亦然）。
     */
    public boolean needsFetch() {
        if (uiMode == 3) return false;
        // ---- 上证：报价 / 两行统计 / 昨收 ----
        if (indexLive == null || indexLive.price <= 0d) return true;
        if (prevClose <= 0f) return true;
        if (stats == null || stats.length < 2 || stats[0].contains("--") || stats[0].length() == 0) return true;
        // ---- 指数格：深成 / 创业 / 道指 / 纳指 / 标普（上证在 indexLive） ----
        if (BlockIndices.missingCells(indexGrid, indexLive)) return true;
        // ---- 行业板块 / 概念板块 / 情绪：有值还不够，更新时间不新鲜也算缺 ----
        if (sectorList == null || sectorList.length == 0
                || !TtlCache.freshAt(secAt, StockApi.TTL_SLOW)) return true;
        if (conceptList == null || conceptList.length == 0
                || !TtlCache.freshAt(conAt, StockApi.TTL_SLOW)) return true;
        // 情绪按更新时间判断新不新鲜（涨跌家数被限流时只有涨停/跌停，也算取过一轮）
        if (!TtlCache.freshAt(brAt, StockApi.TTL_SLOW)) return true;
        if (onWatchPage()) {
            // ---- 个股页：完整报价 + 当前图表模式那一种迷你图（分时→走势，其余→K线） ----
            if (!hasAll(watchList, watchIds)) return true;      // 自选里有票但报价还没到手
            final StockApi.Quote[] list = watchList;
            final int n = list == null ? 0 : Math.min(list.length, Layouts.CARD_MAX);
            for (int i = 0; i < n; i++) {
                final StockApi.Quote q = list[i];
                if (q == null || q.price <= 0d) return true;
                if (chartMode == 0) {
                    final float[] t = trendOf(i);
                    if (t == null || t.length < 2) return true;
                } else {
                    final java.util.List<StockApi.Bar> b = barsOf(i);
                    if (b == null || b.size() < 2) return true;
                }
            }
            return false;
        }
        // ---- 大盘页：只要主图（上证当前图表模式）+ 自选条的简版报价；
        //      个股完整报价 / 分时 / K线一概不要求（大盘页不去调这些接口） ----
        if (!ChartKind.of(chartMode).ready(charts)) return true;
        final StockApi.Quote[] simp = watchSimple != null ? watchSimple : watchList;
        if (!hasAll(simp, watchIds)) return true;               // 自选条还没拿到简版报价
        final int sn = simp == null ? 0 : simp.length;
        for (int i = 0; i < sn; i++) {
            final StockApi.Quote q = simp[i];
            if (q == null || q.price <= 0d) return true;
        }
        return false;
    }

    /** 指数两行轮播是否在淡入淡出窗口里（画页在 BlockIndices，这里只管调度）。 */
    private boolean indAnimating(float t) {
        if (t <= 0f) return false;
        if (indexGrid == null && indexLive == null) return false;
        return (t % IND_PAGE_S) < IND_FADE;
    }

    /** 距指数轮播下一次换页还有多久（毫秒）；0 = 暂无数据不用等。 */
    public long indTickDelayMs() {
        if (indexGrid == null && indexLive == null) return 0L;
        if (lastT <= 0f) return 0L;
        final float next = IND_PAGE_S - (lastT % IND_PAGE_S);
        return (long) (Math.max(0f, next) * 1000f) + 16L;
    }

    /** 距下一次「行情自动翻页 / 自选条自动换对 / 指数轮播换页」还有多久（毫秒）；0 = 没有要等的。 */
    public long pageTickDelayMs() {
        final long now = nowMs();
        long d = 0L;
        final long a = marketPager.delayToNext(now);
        final long b = stripPager.delayToNext(now);
        final long c = indTickDelayMs();
        if (a > 0) d = a;
        if (b > 0 && (d == 0 || b < d)) d = b;
        if (c > 0 && (d == 0 || c < d)) d = c;
        return d <= 0 ? 0L : Math.max(16L, d);
    }

    private static long nowMs() {
        return android.os.SystemClock.uptimeMillis();
    }

    /** 三个并排小按钮（背景 / 图表模式 / ＋自选），右对齐，宽度贴合文字。 */
    /**
     * 四个胶囊按钮，和翻页胶囊排在同一行：左边两个（模式、背景图），右边两个（图表、加自选）。
     * 位置跟着翻页胶囊走（行情两页才会画它），资讯模式不画翻页胶囊，只留「讯」「图」在原槽位，
     * 这样切模式时模式按钮不会在手指下跑位。
     */
    /**
     * 四个胶囊按钮，和翻页胶囊排在同一行：左边两个（行/讯、图），右边两个（图表、选）。
     * 四颗等宽等高，尺寸、底色、描边、字效都照搬翻页胶囊（pillH / 0x8C0A1420 / 0xB37FE7FF / 粗体青字）。
     */
    private void drawButtons(Canvas canvas) {
        final boolean info = uiMode == 3;
        final Box nav = Layouts.navRow(w, h);
        final float cy = nav.centerY();
        final float pillH = w * 0.040f;                 // 与翻页胶囊同高
        final float pillW = w * 0.098f;                 // 四颗同宽（量「分时」两字 + 留白）
        final float top = cy - pillH * 0.5f, bot = cy + pillH * 0.5f;
        final float gapOuter = w * 0.022f;              // 与翻页胶囊的缝
        final float gapInner = w * 0.016f;              // 同侧两颗之间的缝

        // 左簇右边界 / 右簇左边界：夹着翻页胶囊（没有胶囊时整排居中）
        float leftEdge, rightEdge;
        if (pgPillR > pgPillL) {
            leftEdge = pgPillL - gapOuter;
            rightEdge = pgPillR + gapOuter;
        } else {
            final float lw = 2f * pillW + gapInner;
            final float rw = info ? 0f : 2f * pillW + gapInner;
            final float start = w * 0.5f - (lw + 2f * gapOuter + rw) * 0.5f;
            leftEdge = start + lw;
            rightEdge = leftEdge + 2f * gapOuter;
        }
        final float bgR = leftEdge, bgL = bgR - pillW;
        final float kmpR = bgL - gapInner, kmpL = kmpR - pillW;
        final float mdL = rightEdge, mdR = mdL + pillW;
        final float addL = mdR + gapInner, addR = addL + pillW;

        btnKX1 = kmpL; btnKX2 = kmpR; btnKY1 = top; btnKY2 = bot;      // 行/讯
        btnBX1 = bgL; btnBX2 = bgR; btnBY1 = top; btnBY2 = bot;        // 图
        if (info) {                                                    // 资讯模式：右侧两个收起
            btnMX1 = btnMX2 = btnX1 = btnX2 = 0f;
            btnMY1 = btnMY2 = btnY1 = btnY2 = 0f;
        } else {
            btnMX1 = mdL; btnMX2 = mdR; btnMY1 = top; btnMY2 = bot;    // 分时/日K/周K/五日
            btnX1 = addL; btnX2 = addR; btnY1 = top; btnY2 = bot;      // 选
        }
        btnDX1 = btnDX2 = btnDY1 = btnDY2 = 0f;

        // 「刷新」图标按钮：右上角，无底色，右边贴内容右界 0.955w —— 只有行情模式才有，资讯模式不画
        if (!info && !StockApi.manualRefreshCoolingDown()) {
            final float ir = 0.0058f * h;                       // 图标半径
            final float rcxv = 0.955f * w - 0.012f * w - ir;    // 离右边界留 0.012w 缝隙
            // 两种模式同一个位置：与版心第一块（行情=上证标题 / 资讯=要闻表头）垂直居中对齐
            final Box hb = Layouts.homeBlocks(w, h)[0];
            txt.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            final float titleBase = BlockHeadline.baseline(hb, txt, w * 0.060f);
            final Paint.FontMetrics fmH = txt.getFontMetrics();
            final float rcyv = titleBase + (fmH.ascent + fmH.descent) * 0.5f;
            txt.setTextSize(w * 0.0162f);
            final float pad = Math.max(ir * 2.4f, 0.0105f * h); // 点击热区比图标大一圈（好点）
            btnRX1 = rcxv - pad; btnRX2 = rcxv + pad;
            btnRY1 = rcyv - pad; btnRY2 = rcyv + pad;
            drawRefreshIcon(canvas, rcxv, rcyv, ir);
        } else {
            btnRX1 = 0f; btnRX2 = 0f; btnRY1 = 0f; btnRY2 = 0f;
        }

        // 字效照搬翻页胶囊：sans-serif 粗体、0.0265w、青色
        txt.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        txt.setTextSize(w * 0.0265f);
        txt.setFakeBoldText(true);
        txt.setColor(0xFF7FE7FF);
        Txt.shadow(txt, sceneActive(), w, sceneShadowCol);
        txt.setTextAlign(Paint.Align.CENTER);
        final String kmpTxt = info ? "讯" : "行";
        final String bgTxt = "图";
        final String addTxt = "选";
        final float rr = pillH * 0.5f;
        drawPill(canvas, kmpL, kmpR, top, bot, rr, kmpTxt);
        drawPill(canvas, bgL, bgR, top, bot, rr, bgTxt);
        if (!info) {
            drawPill(canvas, mdL, mdR, top, bot, rr, ChartKind.of(chartMode).btn);
            drawPill(canvas, addL, addR, top, bot, rr, addTxt);
        }
        txt.setFakeBoldText(false);
        txt.setTextAlign(Paint.Align.LEFT);
    }

    /** 刷新图标（无底色）：一段约 280° 圆弧 + 末端箭头，描边圆头。 */
    private void drawRefreshIcon(Canvas canvas, float cx, float cy, float r) {
        ln.setStyle(Paint.Style.STROKE);
        ln.setStrokeCap(Paint.Cap.ROUND);
        ln.setStrokeJoin(Paint.Join.ROUND);
        ln.setStrokeWidth(Math.max(1.8f, r * 0.24f));
        ln.setColor(0xF2FFFFFF);
        ln.setShadowLayer(sceneActive() ? Math.max(2.2f, w * 0.0035f) : 0f, 0f,
                sceneActive() ? Math.max(1.2f, w * 0.0012f) : 0f, sceneShadowCol);
        refreshOval.set(cx - r, cy - r, cx + r, cy + r);
        final float start = -55f, sweep = 275f;
        canvas.drawArc(refreshOval, start, sweep, false, ln);
        // 箭头：圆弧终点处的切线方向，两片翼往回张 30°
        final double ang = Math.toRadians(start + sweep);
        final float px = cx + (float) Math.cos(ang) * r;
        final float py = cy + (float) Math.sin(ang) * r;
        final float tx = (float) Math.cos(ang + Math.PI / 2d);
        final float ty = (float) Math.sin(ang + Math.PI / 2d);
        final float aw = r * 0.62f;
        final float c30 = 0.8660f, s30 = 0.5f;
        final float ax = tx * c30 - ty * s30, ay = tx * s30 + ty * c30;
        final float bx = tx * c30 + ty * s30, by = -tx * s30 + ty * c30;
        canvas.drawLine(px, py, px - ax * aw, py - ay * aw, ln);
        canvas.drawLine(px, py, px - bx * aw, py - by * aw, ln);
        ln.setShadowLayer(0f, 0f, 0f, 0);
    }

    private final android.graphics.RectF refreshOval = new android.graphics.RectF();

    /** 行内胶囊（同 drawPageNav 的翻页胶囊）：深底 0x8C0A1420 + 青描边 0xB37FE7FF，字居中。 */
    private void drawPill(Canvas canvas, float x1, float x2, float y1, float y2, float r, String text) {
        fl.setStyle(Paint.Style.FILL);
        fl.setColor(0x8C0A1420);
        canvas.drawRoundRect(x1, y1, x2, y2, r, r, fl);
        fl.setStyle(Paint.Style.STROKE);
        fl.setStrokeWidth(w * 0.0020f);
        fl.setColor(0xB37FE7FF);
        canvas.drawRoundRect(x1, y1, x2, y2, r, r, fl);
        fl.setStyle(Paint.Style.FILL);
        final float base = (y1 + y2) * 0.5f
                - (txt.getFontMetrics().ascent + txt.getFontMetrics().descent) * 0.5f;
        canvas.drawText(text, (x1 + x2) * 0.5f, base, txt);
    }

    /** 「图 / 图表 / 选」三颗胶囊在页坐标里的矩形（draw() 之后有效），每个 {x1,y1,x2,y2}。 */
    public float[][] getButtonRects() {
        return new float[][]{
                {btnBX1, btnBY1, btnBX2, btnBY2},
                {btnMX1, btnMY1, btnMX2, btnMY2},
                {btnX1, btnY1, btnX2, btnY2}};
    }

    public boolean hitCompactButton(float x, float y) {
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        return x >= btnKX1 && x <= btnKX2 && y >= btnKY1 && y <= btnKY2;
    }

    public boolean hitBgButton(float x, float y) {
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        return x >= btnBX1 && x <= btnBX2 && y >= btnBY1 && y <= btnBY2;
    }

    /** 旧的「数/隐」按钮已取消（改由模式按钮切换），恒不命中。 */
    public boolean hitDataButton(float x, float y) {
        return false;
    }

    /** 「刷新」按钮：行情模式只重抓行情、资讯模式只重抓资讯（由调用方按 uiMode 分流）。 */
    public boolean hitRefreshButton(float x, float y) {
        if (!dataVisible || uiMode == 3) return false;   // 资讯模式没有刷新按钮
        
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        return x >= btnRX1 && x <= btnRX2 && y >= btnRY1 && y <= btnRY2;
    }

    public boolean hitModeButton(float x, float y) {
        if (!dataVisible) return false;
        if (sceneActive()) { x = (x - sceneTx) / sceneS; y = (y - sceneTy) / sceneS; }
        else { x -= parX; y -= parY; }
        return x >= btnMX1 && x <= btnMX2 && y >= btnMY1 && y <= btnMY2;
    }

















    // ------------------------------------------------------------ 冷启动快照

    /**
     * 锁内调用：只把这一帧的数据引用拷进 AuroraSnapshot（不序列化，微秒级）。
     * 序列化交给 AuroraSnapshot.toJson() 在锁外做，不把渲染线程挡在锁外。
     */
    AuroraSnapshot captureSnapshot() {
        AuroraSnapshot s = new AuroraSnapshot();
        s.trend = trend;
        s.trendPct = trendPct;
        s.hasTpct = true;
        s.preopenStale = preopenStale;
        s.stats = stats;
        s.prevClose = prevClose;
        s.brUp = brUp;
        s.brFlat = brFlat;
        s.brDown = brDown;
        s.brAt = brAt;
        s.secAt = secAt;
        s.conAt = conAt;
        s.at = System.currentTimeMillis();      // 快照更新时间（和缓存写入时间同一口径）
        s.indexGrid = indexGrid;
        s.indexLive = indexLive;
        s.sectorList = sectorList;
        s.conceptList = conceptList;
        s.watchList = watchList;
        s.trendById = trendById;
        s.maById = maById;
        s.dayBars = dayBars;
        s.weekBars = weekBars;
        s.fiveBars = fiveBars;
        s.barsById = barsById;
        return s;
    }

    /** 当前画面数据 → JSON（冷启动先出图用）= capture + toJson。 */
    public String snapshotJson() {
        return captureSnapshot().toJson();
    }

    /** 锁外可调：序列化一份已捕获的快照。 */
    public String snapshotJson(AuroraSnapshot s) {
        return s == null ? null : s.toJson();
    }

    /** JSON → 画面数据（冷启动/预览首帧）。解析失败的字段保持原样。 */
    public void restoreSnapshot(String json) {
        AuroraSnapshot s = AuroraSnapshot.parse(json);
        if (s == null) return;
        applySnapshot(s);
    }

    void applySnapshot(AuroraSnapshot s) {
        if (s.trend != null) trend = s.trend;
        if (s.hasTpct) trendPct = s.trendPct;
        preopenStale = s.preopenStale;
        if (s.stats != null) stats = s.stats;
        if (s.prevClose > 0f) prevClose = s.prevClose;
        if (s.brUp >= 0 || s.brAt > 0L) {
            brUp = s.brUp;
            brFlat = Math.max(0, s.brFlat);
            brDown = Math.max(0, s.brDown);
            if (s.brAt > 0L) brAt = s.brAt;
        }
        if (s.indexGrid != null) indexGrid = s.indexGrid;
        if (s.indexLive != null) {
            indexLive = s.indexLive;
            if (s.indexLive.price > 0d) {
                headPrice = (float) s.indexLive.price;
                headPct = (float) s.indexLive.pct;
            }
        }
        if (s.sectorList != null) {
            sectorList = s.sectorList;
            if (s.secAt > 0L) secAt = s.secAt;
        }
        if (s.conceptList != null) {
            conceptList = s.conceptList;
            if (s.conAt > 0L) conAt = s.conAt;
        }
        if (s.watchList != null) {
            watchList = s.watchList;
            watchSig = "";
        }
        if (!s.trendById.isEmpty()) trendById = s.trendById;
        if (!s.maById.isEmpty()) maById = s.maById;
        if (s.dayBars != null) dayBars = s.dayBars;
        if (s.weekBars != null) weekBars = s.weekBars;
        if (s.fiveBars != null) fiveBars = s.fiveBars;
        if (!s.barsById.isEmpty()) barsById = s.barsById;
        dayLive = null;
        weekLive = null;
        miniCharts.resetEase();
    }
}
