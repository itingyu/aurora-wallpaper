package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;

import static com.miya.aurora.AuroraPalette.DATE_OFF_COL;
import static com.miya.aurora.AuroraPalette.DATE_TRADING_COL;
import static com.miya.aurora.AuroraPalette.withAlpha;

/**
 * 要闻与个股新闻：数据、翻页时钟、排版缓存、点击命中与绘制都在这里。
 * AuroraRenderer 只持有一个实例，对外转发 setNews / newsTap 等入口。
 */
final class AuroraNews {

    private final AuroraRenderer r;

    AuroraNews(AuroraRenderer r) {
        this.r = r;
    }

    /** 场景/预览需要统一挂摘色调滤镜时用。 */
    void setColorFilter(ColorFilter cf) {
        newsTextPaint.setColorFilter(cf);
        newsTimePaint.setColorFilter(cf);
        newsBandPaint.setColorFilter(cf);
    }

    // ===== 要闻（华尔街见闻）与个股新闻（东财）数据，排版见下 =======
    private java.util.List<NewsApi.Item> news = null;
    private java.util.List<NewsApi.Item> hot = null;   // 已停用的热榜页数据（恒为空）
    private java.util.Map<String, java.util.List<NewsApi.Item>> stockNews = null;
    private int newsPage = 0;
    private long newsPageStart = 0L;
    private String newsTopTitle = null;
    private float newsBlockTop = 0f, newsBlockBottom = 0f;
    private boolean newsEnabled = true;   // 新闻总开关（App 主界面控制）
    private static final int NEWS_PER_PAGE = 5;
    private static final int HOT_PER_PAGE = 16;     // 已停用的热榜页：一行 2 条 × 8 行
    private static final long NEWS_PAGE_MS = 8000L;      // 一般区（要闻）自动翻页间隔
    private static final long IMP_RESET_MS = 300000L;    // 重要区不自动翻页：每 5 分钟回首页（期间开过重要区对话框则顺延）
    private static final long STOCK_PAGE_MS = 6400L;     // 个股新闻翻页间隔（原 8s × 0.8）
    private static final long NEWS_FADE_MS = 420L;
    private final Paint newsTimePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint newsTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int stockPage = 0;
    private long stockPageStart = 0L;
    private String stockSig = "";
    /** 个股新闻行的点击热区（每只自选一条，画的时候更新；双击弹框用）。 */
    private static final class StockHit {
        float top, bottom, left, right;
        int mode;
        NewsApi.Item item;
    }
    private final java.util.Map<String, StockHit> stockHits = new java.util.HashMap<String, StockHit>();
    /** 个股新闻：自选代码 → 该股 + 同行业新闻（时间倒序）。调用方持锁。 */
    public void setStockNews(java.util.Map<String, java.util.List<NewsApi.Item>> m) {
        StringBuilder sg = new StringBuilder();
        if (m != null) {
            for (java.util.Map.Entry<String, java.util.List<NewsApi.Item>> e : m.entrySet()) {
                sg.append(e.getKey()).append(':').append(e.getValue().size()).append(':');
                if (!e.getValue().isEmpty()) sg.append(e.getValue().get(0).title);
                sg.append(';');
            }
        }
        String sig = sg.toString();
        if (!sig.equals(stockSig)) {
            stockSig = sig;
            stockPage = 0;
            stockPageStart = 0L;
            stockHits.clear();
        }
        stockNews = m;
    }

    boolean stockNewsActive() {
        return newsAllowed() && stockNews != null && !stockNews.isEmpty() && r.w > 0 && r.h > 0;
    }

    /** 个股行一共要轮几页（取最长那个列表的长度）。 */
    private int stockNewsPages() {
        int mx = 0;
        if (stockNews != null) {
            for (java.util.List<NewsApi.Item> l : stockNews.values()) {
                if (l != null && l.size() > mx) mx = l.size();
            }
        }
        return mx;
    }

    private void advanceStockPage(long now) {
        if (stockPageStart == 0L) {
            stockPageStart = now;
            return;
        }
        int pages = stockNewsPages();
        if (pages <= 1) {
            stockPage = 0;
            return;
        }
        long el = now - stockPageStart;
        if (el >= STOCK_PAGE_MS) {
            long skip = el / STOCK_PAGE_MS;
            stockPage = (int) ((stockPage + skip) % pages);
            stockPageStart = now;
        }
    }

    private static int newsColor(int sent) {
        return sent > 0 ? 0xFFFF3B4D : (sent < 0 ? 0xFF18D07F : 0xFFFFFFFF);
    }

    /** 自选行里的个股新闻一行：时间 + 标题（样式与顶部总体栏一致，超宽省略）。 */
    void drawStockNewsLine(Canvas canvas, StockApi.Quote q, float baseY) {
        drawStockNewsLine(canvas, q, baseY, 0.955f, 0.0205f, 0.0232f);
    }

    /** maxRightFrac：新闻文字最多画到哪一列（完整版右侧是五档盘口，只能占左半幅）。 */
    void drawStockNewsLine(Canvas canvas, StockApi.Quote q, float baseY,
                                   float maxRightFrac, float tsFrac, float txFrac) {
        drawStockNewsLine(canvas, q, baseY, maxRightFrac, tsFrac, txFrac, 0.045f);
    }

    /** leftFrac：整行左起点（默认 0.045w；画进卡内/自选条的新闻带时往里缩一点留边距）。 */
    void drawStockNewsLine(Canvas canvas, StockApi.Quote q, float baseY,
                           float maxRightFrac, float tsFrac, float txFrac, float leftFrac) {
        drawStockNewsLine(canvas, q, baseY, maxRightFrac, tsFrac, txFrac, leftFrac, false);
    }

    /** todayOnly=true：只从当天新闻里挑（没有当天新闻就不画，返回 false）——大盘页自选条只显示当天的。 */
    boolean drawStockNewsLine(Canvas canvas, StockApi.Quote q, float baseY,
                              float maxRightFrac, float tsFrac, float txFrac, float leftFrac, boolean todayOnly) {
        if (!stockNewsActive() || q == null || q.code == null || q.code.isEmpty()) return false;
        java.util.List<NewsApi.Item> lst = stockNews.get(q.code);
        if (lst == null || lst.isEmpty()) return false;
        final long nowS = android.os.SystemClock.uptimeMillis();
        advanceStockPage(nowS);
        final long t0 = todayStartSec();
        NewsApi.Item it;
        if (todayOnly) {
            final int cnt = countToday(lst, t0);
            if (cnt <= 0) return false;
            it = nthToday(lst, t0, stockPage % cnt);
        } else {
            it = lst.get(stockPage % lst.size());
        }
        if (it == null || it.title == null || it.title.isEmpty()) return false;
        final float left = r.w * leftFrac;
        final float tsPx = r.w * tsFrac;
        final float txPx = r.w * txFrac;
        final float gap = r.w * 0.010f;
        final float fsBand = txPx * 1.15f;
        StockHit hit = new StockHit();
        hit.top = baseY - fsBand;
        hit.bottom = baseY + fsBand;
        hit.left = left;
        hit.right = r.w * maxRightFrac;
        hit.mode = r.uiMode;
        hit.item = it;
        stockHits.put(q.code, hit);
        final float shR = Math.max(2.4f, r.w * 0.0040f);
        final float shY = Math.max(1f, r.w * 0.0012f);
        newsTimePaint.setTextSize(tsPx);
        newsTextPaint.setTextSize(txPx);
        newsTimePaint.setShadowLayer(shR, 0f, shY, 0xB3000000);
        newsTextPaint.setShadowLayer(shR, 0f, shY, 0xB3000000);
        newsTimePaint.setTextAlign(Paint.Align.LEFT);
        newsTextPaint.setTextAlign(Paint.Align.LEFT);
        final float tmW = newsTimePaint.measureText("00-00 00:00");
        final boolean todayNews = it.ts >= t0;
        // 当天新闻：标题亮（0.93）；非当天：标题压暗到与时间同一亮度档（0.55）
        newsTextPaint.setColor(withAlpha(newsColor(it.sent), todayNews ? 0.93f : 0.55f));
        if (todayNews) {
            // 当天新闻：同样带月日，亮白加粗（左对齐，保证各只自选的「月-日 时:分」起点一致）
            newsTimePaint.setColor(withAlpha(0xFFF2F7FF, 0.98f));
            newsTimePaint.setFakeBoldText(true);
            newsTimePaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(mmddhhmm(it.ts), left, baseY, newsTimePaint);
        } else {
            newsTimePaint.setColor(withAlpha(0xFF9FBAD2, 0.80f));
            newsTimePaint.setFakeBoldText(false);
            newsTimePaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(mmddhhmm(it.ts), left, baseY, newsTimePaint);
        }
        newsTimePaint.setFakeBoldText(false);
        newsTimePaint.setTextAlign(Paint.Align.LEFT);
        final float tx = left + tmW + gap;
        final float avail = r.w * maxRightFrac - tx;
        String show = it.title;
        if (newsTextPaint.measureText(show) > avail) {
            int n = fitLen(show, newsTextPaint, avail);
            show = show.substring(0, Math.max(1, n - 1)) + "…";
        }
        canvas.drawText(show, tx, baseY, newsTextPaint);
        return true;
    }

    /** 这只票有没有当天新闻（大盘页自选条：没有就不画那条新闻带）。 */
    boolean hasTodayNews(String code) {
        if (!stockNewsActive() || code == null || code.isEmpty()) return false;
        final java.util.List<NewsApi.Item> lst = stockNews.get(code);
        return lst != null && countToday(lst, todayStartSec()) > 0;
    }

    private static int countToday(java.util.List<NewsApi.Item> lst, long t0) {
        int n = 0;
        for (int i = 0; i < lst.size(); i++) {
            final NewsApi.Item it = lst.get(i);
            if (it != null && it.title != null && !it.title.isEmpty() && it.ts >= t0) n++;
        }
        return n;
    }

    private static NewsApi.Item nthToday(java.util.List<NewsApi.Item> lst, long t0, int k) {
        for (int i = 0; i < lst.size(); i++) {
            final NewsApi.Item it = lst.get(i);
            if (it != null && it.title != null && !it.title.isEmpty() && it.ts >= t0) {
                if (k-- <= 0) return it;
            }
        }
        return null;
    }

    /** 快讯列表（时间倒序）。调用方持锁。 */
    public void setNews(java.util.List<NewsApi.Item> list) {
        news = list;
        if (list == null || list.isEmpty()) {
            newsPage = 0;
            newsPageStart = 0L;
            newsTopTitle = null;
        }
    }

    /** 已停用的热榜数据（恒为空）。调用方持锁。 */
    public void setHot(java.util.List<NewsApi.Item> list) {
        hot = list;
    }

    public void setNewsEnabled(boolean on) {
        newsEnabled = on;
        if (!on) stockHits.clear();
    }

    public boolean isNewsEnabled() {
        return newsEnabled;
    }

    public boolean hasNews() {
        return (news != null && !news.isEmpty()) || (hot != null && !hot.isEmpty());
    }

    /** 个股行下的新闻只在行情模式（自选卡里）显示；资讯模式不显示。 */
    private boolean newsAllowed() {
        return newsEnabled && r.uiMode != 3;
    }

    /** 顶部“总体”新闻（要闻）：只在资讯模式显示；完整/行情都不画，新闻总开关关掉也不画。 */
    private boolean topNewsAllowed() {
        return newsEnabled && r.uiMode == 3;
    }

    /** 顶部要闻（要闻）是否该显示 —— 仅资讯模式。 */
    public boolean newsActive() {
        return topNewsAllowed() && hasNews() && r.w > 0 && r.h > 0;
    }

    /** 下一帧该隔多久：政策页和个股行两套计时各算各的，取最近的；0 = 不需要画。 */
    private float newsPrevL = 0f, newsPrevR = 0f, newsNextL = 0f, newsNextR = 0f;   // 「上一页」「下一页」命中框
    private float newsBtnT = 0f, newsBtnB = 0f;

    public long newsTickDelayMs() {
        final long now = android.os.SystemClock.uptimeMillis();
        // 新闻弹框开着：自动翻页暂停（两块时钟都被 syncHiddenClocks 按住），1 秒后再看一次，关框即恢复
        if (NewsDialogActivity.isShowing()) return 1000L;
        long d = Long.MAX_VALUE;
        if (r.uiMode == 3) {
            // 资讯模式：重要区、一般区（原要闻）各自一套时钟
            if (hImpPages() > 1) {
                if (hImpResetAt == 0L) return 16L;
                d = Math.min(d, Math.max(16L, IMP_RESET_MS - (now - hImpResetAt)));
            }
            if (newsOnlyPages() > 1) {
                if (hNewsStart == 0L) return 16L;
                d = Math.min(d, Math.max(16L, NEWS_PAGE_MS - (now - hNewsStart)));
            }
            if (hotPages() > 1) {
                if (hHotStart == 0L) d = Math.min(d, 16L);
                else d = Math.min(d, Math.max(16L, NEWS_PAGE_MS - (now - hHotStart)));
            }
        } else if (newsActive() && newsPageCount() > 1) {
            if (newsPageStart == 0L) return 16L;
            final long el = now - newsPageStart;
            d = Math.min(d, Math.max(16L, NEWS_PAGE_MS - el));
        }
        if (stockNewsActive() && stockNewsPages() > 1) {
            if (stockPageStart == 0L) d = Math.min(d, 16L);
            else d = Math.min(d, Math.max(16L, STOCK_PAGE_MS - (now - stockPageStart)));
        }
        return d == Long.MAX_VALUE ? 0L : d;
    }

    /**
     * 点击分发（壁纸 / 预览共用）。返回 true 表示这次点击被吃掉。
     * - 资讯模式：点要闻条目（双击弹框）、底部翻页按钮翻页；
     * - 行情模式：点自选行里的个股新闻行（双击弹框）。
     */
    public boolean newsTap(float x, float y) {
        final boolean hiddenMode = r.uiMode == 3;
        if (hiddenMode) {
            if (!newsActive()) return false;
            if (r.sceneActive()) { x = (x - r.sceneTx) / r.sceneS; y = (y - r.sceneTy) / r.sceneS; }
            else { x -= r.parX; y -= r.parY; }
            return hiddenNewsTap(x, y);
        }
        if (!stockNewsActive()) return false;
        if (r.sceneActive()) { x = (x - r.sceneTx) / r.sceneS; y = (y - r.sceneTy) / r.sceneS; }
        else { x -= r.parX; y -= r.parY; }
        return stockNewsTap(x, y);
    }

    /** 个股新闻行：命中哪只股票的当前条 → 双击弹框（与资讯模式要闻同一套双击判定）。 */
    private boolean stockNewsTap(float x, float y) {
        if (NewsDialogActivity.isShowing()) return true;   // 已有内容框：框外点击一律吞掉
        NewsApi.Item it = null;
        for (java.util.Map.Entry<String, StockHit> e : stockHits.entrySet()) {
            final StockHit h = e.getValue();
            if (h == null || h.item == null) continue;
            if (h.mode != r.uiMode) continue;
            if (y < h.top || y > h.bottom) continue;
            if (x < h.left || x > h.right) continue;
            it = h.item;
            break;
        }
        if (it == null) { lastTapItem = null; return false; }
        return dblTapItem(it);
    }

    private static String hhmm(long tsSec) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(tsSec * 1000L);
        return String.format(java.util.Locale.US, "%02d:%02d",
                c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE));
    }

    /** 今天 00:00 的秒级时间戳（本地时区）。 */
    private static long todayStartSec() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis() / 1000L;
    }

    /** 新闻时间：月-日 时:分（2 天窗口下要点出日期）。 */
    private static String mmddhhmm(long tsSec) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(tsSec * 1000L);
        return String.format(java.util.Locale.US, "%02d-%02d %02d:%02d",
                c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH),
                c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE));
    }

    private int newsOnlyPages() {
        if (news == null || news.isEmpty()) return 0;
        splitHiddenNews();
        if (hNormList == null || hNormList.isEmpty()) return 0;
        return hNewsPages().length;
    }

    /** 总页数 = 要闻页数（热榜停用）。 */
    int newsPageCount() {
        int hn = hot == null ? 0 : hot.size();
        return newsOnlyPages() + (hn + HOT_PER_PAGE - 1) / HOT_PER_PAGE;
    }

    /** 在 maxW 内能放下的最长前缀长度。 */
    private static int fitLen(String s, Paint p, float maxW) {
        if (s == null || s.isEmpty()) return 0;
        if (p.measureText(s) <= maxW) return s.length();
        int n = s.length();
        while (n > 1 && p.measureText(s.substring(0, n)) > maxW) n--;
        return Math.max(1, n);
    }

    /** 资讯模式断行：不把数字/英文串拆到两行（「18人落网」不要拆成「1」+「8人落网」）。 */
    private static boolean hWordChar(char ch) {
        return (ch >= '0' && ch <= '9') || (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')
                || ch == '%' || ch == '.' || ch == '/' || ch == '+' || ch == '-';
    }

    private static int fitLenSmart(String s, Paint p, float maxW) {
        int cut = fitLen(s, p, maxW);
        if (cut >= s.length()) return cut;
        int c = cut;
        while (c > 1 && hWordChar(s.charAt(c - 1)) && hWordChar(s.charAt(c))) c--;
        if (c > 1 && c < cut) return c;
        return cut;
    }

    /** 一页要闻的排版结果（折行、着色、时间列）：换页或内容变了才重算，每帧直接复用。 */
    private static final class NewsPageLayout {
        String[] lines;
        int[] colors;
        String[] times;
        boolean[] todays;
        int[] imps;   // 每行对应条目的重要度（score 2/3；0 = 未知）
        boolean[] old12;  // 每行对应条目是否已超过 12 小时（一般区久了压暗）
        boolean impRegion; // 是否重要区（按压反馈按区区分）
        String[] pref;    // 每行行首前置标记（score=3 的「（重要）」，红色；其余为 null）
        float y0;
        float blockTop;
        float blockBottom;
        float tx;
        float[] xs;   // 每行的 x（两列热榜页用；要闻为 null，走 tx）
        float[] ys;   // 每行的 y（热榜页用；为 null 时走 y0 + i*lineH）
        String[] pre; // 热榜页：行首序号（仅每条第一行有值）
        float[] preX;
        int[] preCol;
        float[] fs;   // 每行标题的字号系数（1 = H_NEWS_TX；长标题自动缩一点以保持一条一行）
        int[] itemIdx; // 每行对应的条目下标（资讯模式双击打开原文用）
    }

    private final java.util.HashMap<Integer, NewsPageLayout> newsLayoutCache =
            new java.util.HashMap<Integer, NewsPageLayout>();

    // ---- 资讯模式：要闻各占一块，各自独立翻页（页码、计时、按钮互不影响）----
    private static final float H_NEWS_FS = 0.0288f;    // 资讯模式：时间列字号
    private static final float H_NEWS_TX = 0.0370f;    // 资讯模式：正文字号（大字）
    private static final float H_LINE_H = 0.0585f;     // 资讯模式：要闻行高
    private static final float H_HOT_LINE_H = 0.0330f; // 已停用的热榜页行高
    private static final float H_RIGHT = 0.947f;       // 资讯模式：右侧让出按钮区
    private static final float H_PAGER_FS = 0.0290f;   // 资讯模式：表头「重要/要闻」字号
    /** 一般区（score 2）字号相对重要区的缩放：小一档。 */
    private static final float H_NORM_FS = 0.92f;
    /** score=3 标题前的红色标记（括号也算在文字里，随字号缩放）。 */
    private static final String PREF_IMP3 = "（重要）";
    private static final float H_PAGER_BTN_FS = 0.0275f; // 资讯模式：重要区翻页行「上一页 x/N 下一页」字号
    private static final int H_HOT_PER_PAGE = 10;      // 已停用的热榜页：一页 10 条（单列）
    private NewsPageLayout hlNews = null, hlHot = null; // 本帧两块排版（layoutHiddenFrame() 算好）
    float hPanelTop = 0f, hPanelBottom = 0f;    // 资讯模式底板上下沿
    private int hNewsPage = 0, hHotPage = 0;
    private long hNewsStart = 0L, hHotStart = 0L;
    private String hNewsSig = null, hHotSig = null;
    // ---- 资讯页分两块 —— 重要区（score=3）与要闻区（score=2，按行分页）----
    private static final int H_IMP_PER_PAGE = 2;       // 重要区一页 2 条
    private NewsPageLayout hlImp = null;               // 本帧重要区排版
    private int hImpPage = 0;
    private long hImpStart = 0L;        // 重要区：上次手动翻页 / 身份变化的时刻
    private long hImpResetAt = 0L;      // 重要区：5 分钟「回首页」倒计时起点
    private long impDialogAt = 0L;      // 重要区：最近一次打开条目的对话框
    private String hImpSig = null;
    private java.util.List<NewsApi.Item> hImpList = null, hNormList = null;   // 重要 / 一般
    /** 按压反馈：资讯条目所在区（0 重要区 / 1 一般区）与列表下标；-1 = 没按住。 */
    private int pressRegion = -1, pressIdx = -1;
    /** 按压反馈：被按住的个股新闻行的股票代码（null = 没按住）。 */
    private String pressStockCode = null;
    private int[] hImpStarts = null;
    private String hImpStartsSig = null;
    private String hSplitSig = null;
    private float hIP_L, hIP_R, hIN_L, hIN_R, hIBT, hIBB;   // 重要区翻页命中框
    private final Paint newsBandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final java.util.HashMap<Integer, NewsPageLayout> hNewsCache =
            new java.util.HashMap<Integer, NewsPageLayout>();
    private final java.util.HashMap<Integer, NewsPageLayout> hHotCache =
            new java.util.HashMap<Integer, NewsPageLayout>();
    // 两块各自的「固定槽高」：取该块所有页里最高的那页，翻页时槽高不变，整组不会上下跳
    private float hNewsSlot = 0f, hHotSlot = 0f;
    private String hSlotSig = null;
    private float hNP_L, hNP_R, hNN_L, hNN_R, hNBT, hNBB;
    private float hHP_L, hHP_R, hHN_L, hHN_R, hHBT, hHBB;
    private int newsLayoutSig = 0;
    private boolean newsLayoutSigSet = false;

    /** 折行/量宽是纯 CPU 活（每条要闻几十次 measureText），只在页内容或宽度变化时算一次。 */
    private void checkNewsLayoutSig() {
        int hh = 17;
        hh = hh * 31 + r.w;
        final java.util.List<NewsApi.Item> src = news;
        if (src != null) {
            hh = hh * 31 + src.size();
            for (int i = 0; i < src.size(); i++) {
                NewsApi.Item it = src.get(i);
                if (it == null) {
                    hh = hh * 31 + 7;
                    continue;
                }
                hh = hh * 31 + (int) (it.ts ^ (it.ts >>> 32));
                hh = hh * 31 + it.kind * 131 + it.sent;
                hh = hh * 31 + (it.title == null ? 0 : it.title.hashCode());
            }
        }
        final java.util.List<NewsApi.Item> hs = hot;
        if (hs != null) {
            hh = hh * 31 + hs.size();
            for (int i = 0; i < hs.size(); i++) {
                NewsApi.Item it = hs.get(i);
                if (it == null) {
                    hh = hh * 31 + 7;
                    continue;
                }
                hh = hh * 31 + (it.title == null ? 0 : it.title.hashCode());
                hh = hh * 31 + (it.tag == null ? 0 : it.tag.hashCode());
            }
        }
        if (!newsLayoutSigSet || hh != newsLayoutSig) {
            newsLayoutSigSet = true;
            newsLayoutSig = hh;
            newsLayoutCache.clear();
        }
    }

    private NewsPageLayout buildNewsLayout(int page) {
        if (!hasNews() || r.w <= 0 || r.h <= 0) return null;
        final float tsPx = r.w * 0.0226f;
        final float txPx = r.w * 0.0256f;
        final float left = r.w * 0.045f;
        final float gap = r.w * 0.010f;
        final float lineH = r.w * 0.0390f;
        final float bottomY = r.h * 0.2460f;   // 紧挨上证标题上方
        newsTimePaint.setTextSize(tsPx);
        newsTextPaint.setTextSize(txPx);
        final float tmW = newsTimePaint.measureText("00-00 00:00");
        final float tx = left + tmW + gap;
        final float avail = r.w - left - tx;

        final int n = news == null ? 0 : news.size();
        final int np = newsOnlyPages();
        final int hn = hot == null ? 0 : hot.size();
        final java.util.List<String> lines = new java.util.ArrayList<String>();
        final java.util.List<Integer> colors = new java.util.ArrayList<Integer>();
        final java.util.List<String> times = new java.util.ArrayList<String>();
        final java.util.List<Boolean> todays = new java.util.ArrayList<Boolean>();
        final java.util.List<Integer> imps = new java.util.ArrayList<Integer>();
        final boolean hotPage = page >= np;
        java.util.List<Float> xsL = null, ysL = null, fsL = null;
        float hotTopY = 0f;
        if (hotPage) {
            // 热榜页（已停用）：一行 2 条、5 行 = 10 条
            final int base = (page - np) * HOT_PER_PAGE;
            final int cnt = Math.min(HOT_PER_PAGE, hn - base);
            final float rightEdge = r.w * 0.955f;
            final float colGap = r.w * 0.020f;
            final float colW = (rightEdge - left - colGap) / 2f;
            final int rows = (cnt + 1) / 2;
            hotTopY = bottomY - (rows - 1) * lineH;
            xsL = new java.util.ArrayList<Float>();

            fsL = new java.util.ArrayList<Float>();
            ysL = new java.util.ArrayList<Float>();
            for (int rr = 0; rr < rows; rr++) {
                for (int c = 0; c < 2; c++) {
                    final int k = rr * 2 + c;
                    if (k >= cnt) break;
                    final int idx = base + k;
                    final int rank = idx + 1;
                    NewsApi.Item hit = hot.get(idx);
                    final int colH = rank <= 3 ? 0xFFFF5A63 : 0xFFFFFFFF;
                    String ht = rank + " " + (hit.title == null ? "" : hit.title);
                    float hf = 1f;
                    final float hw = newsTextPaint.measureText(ht);
                    if (hw > colW) {
                        hf = colW / hw;
                        if (hf >= 0.80f) {
                            // 缩一号字即可放满一行，不截断
                        } else {
                            hf = 1f;
                            final int fit = fitLen(ht, newsTextPaint, colW);
                            if (fit < ht.length()) ht = ht.substring(0, Math.max(1, fit - 1)) + "…";
                        }
                    }
                    fsL.add(hf);
                    lines.add(ht);
                    colors.add(colH);
                    times.add("");
                    todays.add(true);
                    imps.add(0);
                    xsL.add(left + c * (colW + colGap));
                    ysL.add(hotTopY + rr * lineH);
                }
            }
        } else for (int i = 0; i < NEWS_PER_PAGE; i++) {
            int idx = page * NEWS_PER_PAGE + i;
            if (idx >= n) break;
            NewsApi.Item it = news.get(idx);
            // 整行按类着色：政策金色 / 利好红 / 利空绿 / 中性白（华尔街见闻要闻多有中性条目）
            final int col = it.kind == NewsApi.KIND_POLICY ? 0xFFFFC24A
                    : (it.sent > 0 ? 0xFFFF5A63 : (it.sent < 0 ? 0xFF2BD08A : 0xFFFFFFFF));
            final boolean todayN = it.ts >= todayStartSec();
            String t = it.title == null ? "" : it.title;
            int cut = fitLen(t, newsTextPaint, avail);
            if (cut >= t.length()) {
                lines.add(t);
                colors.add(col);
                times.add(mmddhhmm(it.ts));
                todays.add(todayN);
                imps.add(it.imp);
            } else {
                lines.add(t.substring(0, cut));
                colors.add(col);
                times.add(mmddhhmm(it.ts));
                todays.add(todayN);
                imps.add(it.imp);
                String rest = t.substring(cut);
                int cut2 = fitLen(rest, newsTextPaint, avail);
                if (cut2 < rest.length()) rest = rest.substring(0, Math.max(1, cut2 - 1)) + "…";
                lines.add(rest);
                colors.add(col);
                times.add("");
                todays.add(todayN);
                imps.add(it.imp);
            }
        }
        final int ln = lines.size();
        if (ln == 0) return null;
        final NewsPageLayout L = new NewsPageLayout();
        L.lines = lines.toArray(new String[0]);
        L.colors = new int[ln];
        for (int i = 0; i < ln; i++) L.colors[i] = colors.get(i);
        L.times = times.toArray(new String[0]);
        L.todays = new boolean[ln];
        for (int i = 0; i < ln; i++) L.todays[i] = todays.get(i);
        L.imps = new int[ln];
        for (int i = 0; i < ln; i++) L.imps[i] = imps.get(i);
        L.tx = tx;
        if (hotPage) {
            L.xs = new float[ln];
            L.ys = new float[ln];
            for (int i = 0; i < ln; i++) {
                L.xs[i] = xsL.get(i);
                L.ys[i] = ysL.get(i);
            }
            if (fsL != null && fsL.size() == ln) {
                L.fs = new float[ln];
                for (int i = 0; i < ln; i++) L.fs[i] = fsL.get(i);
            }
            L.y0 = hotTopY;
        } else {
            L.y0 = bottomY - (ln - 1) * lineH;
        }
        L.blockTop = L.y0 - txPx;
        L.blockBottom = bottomY + txPx * 0.4f;
        return L;
    }

    // ================= 资讯模式：重要区 / 一般区 各自独立翻页 =================

    /** 要闻块一页（5 条，可折 2 行），顶部固定 H_NEWS_Y0 行往下排。 */
    private static final float H_PAGER_UP = 0.0560f;   // 面板顶到块顶（「要闻」表头行，加高到 0.056w）
    private static final float H_PAGER_DOWN = 0.0340f; // 面板底留给「上一页 x/N 下一页」的高度（居中）
    private int[] hNewsStarts = null;                  // 要闻每页起始下标（按面板高反算）
    private String hNewsStartsSig = null;

    /**
     * 把要闻按重要度拆两块：重要区 = score 3（非常重要），一般区 = score 2（一般）。
     * 内容变了（条数 / 首尾标题变了）才重拆，并让一般区的分页缓存失效。
     */
    private void splitHiddenNews() {
        final java.util.List<NewsApi.Item> src = news;
        if (src == null) {
            hImpList = null; hNormList = null; hSplitSig = null;
            return;
        }
        final StringBuilder sg = new StringBuilder();
        sg.append(src.size()).append('|');
        if (!src.isEmpty()) {
            final NewsApi.Item a = src.get(0), b = src.get(src.size() - 1);
            sg.append(a == null || a.title == null ? 0 : a.title.hashCode()).append('|')
              .append(b == null || b.title == null ? 0 : b.title.hashCode());
        }
        final String sig = sg.toString();
        if (sig.equals(hSplitSig) && hImpList != null && hNormList != null) return;
        final java.util.ArrayList<NewsApi.Item> imp = new java.util.ArrayList<NewsApi.Item>();
        final java.util.ArrayList<NewsApi.Item> nrm = new java.util.ArrayList<NewsApi.Item>();
        for (int i = 0; i < src.size(); i++) {
            final NewsApi.Item it = src.get(i);
            if (it == null) continue;
            if (it.imp >= 3) imp.add(it); else nrm.add(it);   // 重要区 = score 3（近一月）；score 2 进一般区（近三天）
        }
        hImpList = imp;
        hNormList = nrm;
        hSplitSig = sig;
        hNewsStartsSig = null;
        hImpStartsSig = null;
    }

    /** 重要区总页数（固定 2 条一页）。 */
    /** 重要区一页最多几行（面板高反算，4 行 = 2 条×2 行 或 4 条×1 行）。 */
    private int hImpMaxLines() {
        final Box panel = Layouts.hiddenImp(r.w, r.h);
        final float avail = panel.height() - r.w * H_PAGER_UP - r.w * H_PAGER_DOWN - r.w * 0.004f;
        return Math.max(1, (int) (avail / (r.w * H_LINE_H)));
    }

    /** 重要区分页表：按折行后的实际行数装页（每条最多 2 行），一条 1 行时一页可放 3~4 条。 */
    private int[] hImpPageStarts() {
        splitHiddenNews();
        final java.util.List<NewsApi.Item> list = hImpList;
        if (list == null || list.isEmpty() || r.w <= 0 || r.h <= 0) {
            hImpStarts = new int[]{0};
            return hImpStarts;
        }
        final StringBuilder sg = new StringBuilder();
        sg.append((int) r.w).append('x').append((int) r.h).append('|').append(list.size());
        for (int i = 0; i < list.size(); i++) {
            final NewsApi.Item it = list.get(i);
            sg.append('|').append(it == null || it.title == null ? 0 : it.title.hashCode());
        }
        final String sig = sg.toString();
        if (sig.equals(hImpStartsSig) && hImpStarts != null) return hImpStarts;
        newsTextPaint.setTextSize(r.w * H_NEWS_TX * H_NORM_FS);   // 重要区也用「小一档」字号，与绘制一致
        newsTextPaint.setFakeBoldText(true);   // 重要区标题都加粗：量宽必须按粗体量，不然行尾最后一个字会被挤掉
        newsTimePaint.setTextSize(r.w * H_NEWS_FS);
        final float tmW = newsTimePaint.measureText("00-00 00:00");
        final float avail = r.w * H_RIGHT - (r.w * 0.045f + tmW + r.w * 0.012f);
        final float prefW = newsTextPaint.measureText(PREF_IMP3);
        final int maxLines = hImpMaxLines();
        final java.util.ArrayList<Integer> starts = new java.util.ArrayList<Integer>();
        starts.add(0);
        int used = 0;
        for (int i = 0; i < list.size(); i++) {
            final NewsApi.Item it = list.get(i);
            final float availT = avail;
            int ln = countWrappedLines(it == null ? null : it.title, availT);
            if (ln < 1) ln = 1;
            if (used > 0 && used + ln > maxLines) {
                // 本页剩余行数放不下这条：换新页（新页若还放不下，它一条独占一页）
                starts.add(i);
                used = 0;
            }
            used += Math.min(ln, maxLines);
        }
        newsTextPaint.setFakeBoldText(false);
        final int[] out = new int[starts.size()];
        for (int i = 0; i < out.length; i++) out[i] = starts.get(i);
        hImpStartsSig = sig;
        hImpStarts = out;
        return out;
    }

    /** 重要区总页数。 */
    private int hImpPages() {
        if (news == null || news.isEmpty()) return 0;
        splitHiddenNews();
        if (hImpList == null || hImpList.isEmpty()) return 0;
        return hImpPageStarts().length;
    }

    /** 资讯模式重要区一页：2 条（score>=2），每条最多 2 行（超出以 … 收尾），槽位固定 4 行。 */
    private NewsPageLayout buildHImpLayout(int p) {
        if (hImpList == null || hImpList.isEmpty() || r.w <= 0 || r.h <= 0) return null;
        final int[] starts = hImpPageStarts();
        if (p < 0 || p >= starts.length) return null;
        final int from = starts[p];
        final int to = (p + 1 < starts.length) ? starts[p + 1] : hImpList.size();
        final float tsPx = r.w * H_NEWS_FS, txPx = r.w * H_NEWS_TX * H_NORM_FS;
        final float left = r.w * 0.045f, gap = r.w * 0.012f, lineH = r.w * H_LINE_H;
        newsTextPaint.setTextSize(txPx);
        newsTextPaint.setFakeBoldText(true);   // 重要区标题都加粗，量宽用粗体（绘制时也是粗体，才对得上）
        newsTimePaint.setTextSize(tsPx);
        final float tmW = newsTimePaint.measureText("00-00 00:00");
        final float tx = left + tmW + gap;
        final float avail = r.w * H_RIGHT - tx;
        if (avail < txPx * 3f) { newsTextPaint.setFakeBoldText(false); return null; }
        final float prefW = newsTextPaint.measureText(PREF_IMP3);
        final long nowSec = System.currentTimeMillis() / 1000L;
        final int capLines = hImpMaxLines();
        final float blockTop = Layouts.hiddenImp(r.w, r.h).top + r.w * H_PAGER_UP;
        final float y0 = blockTop + txPx * 1.05f;
        final java.util.ArrayList<String> lines = new java.util.ArrayList<String>();
        final java.util.ArrayList<Integer> colors = new java.util.ArrayList<Integer>();
        final java.util.ArrayList<String> times = new java.util.ArrayList<String>();
        final java.util.ArrayList<Boolean> todays = new java.util.ArrayList<Boolean>();
        final java.util.ArrayList<Integer> idxs = new java.util.ArrayList<Integer>();
        final java.util.ArrayList<Integer> imps = new java.util.ArrayList<Integer>();
        final java.util.ArrayList<Boolean> olds = new java.util.ArrayList<Boolean>();
        final java.util.ArrayList<Boolean> hasPref = new java.util.ArrayList<Boolean>();
        final long today = todayStartSec();
        for (int i = from; i < to; i++) {
            final NewsApi.Item it = hImpList.get(i);
            if (it == null) continue;
            final String t = it.title == null ? "" : it.title.trim();
            if (t.isEmpty()) continue;
            final int col = it.kind == NewsApi.KIND_POLICY ? 0xFFFFC24A
                    : (it.sent > 0 ? 0xFFFF5A63 : (it.sent < 0 ? 0xFF2BD08A : 0xFFFFFFFF));
            final String tm = mmddhhmm(it.ts);
            final boolean isToday = it.ts >= today;
            final boolean pref = false;                    // 重要区整区都是 score=3，不再逐条挂「（重要）」
            final float availT = pref ? avail - prefW : avail;
            final boolean old12 = it.ts > 0 && nowSec - it.ts > 12L * 3600L;
            String rest = t;
            boolean cutByCap = false;
            for (int li = 0; rest.length() > 0; li++) {
                if (lines.size() >= capLines) { cutByCap = true; break; }
                int cut = fitLenSmart(rest, newsTextPaint, availT);
                if (cut < 1) cut = 1;
                if (cut > rest.length()) cut = rest.length();
                String piece = rest.substring(0, cut);
                rest = rest.substring(cut);
                lines.add(piece);
                colors.add(col);
                times.add(li == 0 ? tm : "");
                todays.add(isToday);
                idxs.add(i);
                imps.add(it.imp);
                olds.add(old12);
                hasPref.add(li == 0 && pref);
            }
            if (cutByCap) break;
        }
        newsTextPaint.setFakeBoldText(false);
        final int ln = lines.size();
        if (ln == 0) return null;
        final NewsPageLayout R = new NewsPageLayout();
        R.lines = lines.toArray(new String[0]);
        R.colors = new int[ln];
        R.times = new String[ln];
        R.todays = new boolean[ln];
        R.imps = new int[ln];
        R.xs = new float[ln];
        R.ys = new float[ln];
        R.itemIdx = new int[ln];
        R.old12 = new boolean[ln];
        R.pref = new String[ln];
        R.fs = new float[ln];
        for (int i = 0; i < ln; i++) {
            R.fs[i] = H_NORM_FS;           // 重要区字号与一般区同档（小一档），绘制按它取，量宽也对得上
            R.colors[i] = colors.get(i);
            R.times[i] = times.get(i);
            R.todays[i] = todays.get(i);
            R.imps[i] = imps.get(i);
            R.old12[i] = olds.get(i) != null && olds.get(i).booleanValue();
            R.pref[i] = hasPref.get(i) != null && hasPref.get(i).booleanValue() ? PREF_IMP3 : null;
            R.xs[i] = tx + (R.pref[i] != null ? prefW : 0f);
            R.ys[i] = y0 + i * lineH;
            R.itemIdx[i] = idxs.get(i);
        }
        R.tx = tx;
        R.y0 = y0;
        R.impRegion = true;
        R.blockTop = blockTop;
        R.blockBottom = y0 + (ln - 1) * lineH + txPx * 0.4f;
        return R;
    }

    /** 要闻面板一页最多放多少行（由面板高反算）。 */
    /** 是否有重要区（只有存在 score=3 的条目才拆两块）。 */
    private boolean hasImpRegion() {
        splitHiddenNews();
        return hImpList != null && !hImpList.isEmpty();
    }

    /** 一般区面板：有重要区时占下半块，没有时整块版心（等同改版前的全页要闻）。 */
    private Box normalPanel() {
        return hasImpRegion() ? Layouts.hiddenNormal(r.w, r.h) : Layouts.hiddenNews(r.w, r.h);
    }

    private int hNewsMaxLines() {
        final Box panel = normalPanel();
        // 页码挪到版心下沿那一行后，要闻一直排到面板下沿：首行基线在 blockTop 下 1.05 字号，
        // 字的脚再占 0.24 字号，剩下每行 H_LINE_H
        final float txPx = r.w * H_NEWS_TX * H_NORM_FS;
        final float used = r.w * H_PAGER_UP + txPx * 1.29f + r.w * 0.004f;
        final int lines = (int) Math.floor((panel.height() - used) / (r.w * H_LINE_H)) + 1;
        return Math.max(1, lines);
    }

    /** 要闻分页表：按折行后的实际行数把一页装满（内容 / 宽度变了才重算）。 */
    private int[] hNewsPages() {
        splitHiddenNews();
        final java.util.List<NewsApi.Item> list = hNormList;
        if (list == null || list.isEmpty() || r.w <= 0 || r.h <= 0) {
            hNewsStarts = new int[]{0};
            return hNewsStarts;
        }
        final StringBuilder sg = new StringBuilder();
        sg.append((int) r.w).append('x').append((int) r.h).append('|').append(list.size())
          .append(hasImpRegion() ? "|split" : "|full");
        for (int i = 0; i < list.size(); i++) {
            final NewsApi.Item it = list.get(i);
            sg.append('|').append(it == null || it.title == null ? 0 : it.title.hashCode());
        }
        final String sig = sg.toString();
        if (sig.equals(hNewsStartsSig) && hNewsStarts != null) return hNewsStarts;

        newsTextPaint.setTextSize(r.w * H_NEWS_TX * H_NORM_FS);
        newsTimePaint.setTextSize(r.w * H_NEWS_FS);
        final float tmW = newsTimePaint.measureText("00-00 00:00");
        final float avail = r.w * H_RIGHT - (r.w * 0.045f + tmW + r.w * 0.012f);
        final int maxLines = hNewsMaxLines();
        final java.util.ArrayList<Integer> starts = new java.util.ArrayList<Integer>();
        starts.add(0);
        int linesUsed = 0;
        for (int i = 0; i < list.size(); i++) {
            final NewsApi.Item it = list.get(i);
            int ln = countWrappedLines(it == null ? null : it.title, avail);
            if (ln > 2) ln = 2;          // 一般区每条最多 2 行（超出用省略号收尾）
            if (ln < 1) ln = 1;
            if (linesUsed > 0 && linesUsed + ln > maxLines) {
                starts.add(i);
                linesUsed = 0;
            }
            linesUsed += ln;
        }
        final int[] out = new int[starts.size()];
        for (int i = 0; i < out.length; i++) out[i] = starts.get(i);
        hNewsStartsSig = sig;
        hNewsStarts = out;
        return out;
    }

    /** 一条标题在 avail 宽度下要占几行（与 buildHNewsLayout 的断行规则一致）。 */
    private int countWrappedLines(String title, float avail) {
        String rest = title == null ? "" : title.trim();
        if (rest.isEmpty()) return 1;
        int lines = 0;
        while (rest.length() > 0 && lines < 64) {
            int cut = fitLenSmart(rest, newsTextPaint, avail);
            if (cut < 1) cut = 1;
            if (cut > rest.length()) cut = rest.length();
            rest = rest.substring(cut);
            lines++;
        }
        return Math.max(1, lines);
    }

    /** 资讯模式：要闻面板一页（条数由面板高反算，长标题折行）。 */
    private NewsPageLayout buildHNewsLayout(int p) {
        splitHiddenNews();
        if (hNormList == null || hNormList.isEmpty() || r.w <= 0 || r.h <= 0) return null;
        final int[] starts = hNewsPages();
        if (p < 0 || p >= starts.length) return null;
        final int from = starts[p];
        final int to = (p + 1 < starts.length) ? starts[p + 1] : hNormList.size();
        final float tsPx = r.w * H_NEWS_FS, txPx = r.w * H_NEWS_TX * H_NORM_FS;
        final float left = r.w * 0.045f, gap = r.w * 0.012f, lineH = r.w * H_LINE_H;
        newsTextPaint.setTextSize(txPx);
        newsTimePaint.setTextSize(tsPx);
        final float tmW = newsTimePaint.measureText("00-00 00:00");
        final float tx = left + tmW + gap;
        final float avail = r.w * H_RIGHT - tx;
        if (avail < txPx * 3f) return null;
        final float blockTop = normalPanel().top + r.w * H_PAGER_UP;
        final float y0 = blockTop + txPx * 1.05f;
        final java.util.ArrayList<String> lines = new java.util.ArrayList<String>();
        final java.util.ArrayList<Integer> colors = new java.util.ArrayList<Integer>();
        final java.util.ArrayList<String> times = new java.util.ArrayList<String>();
        final java.util.ArrayList<Boolean> todays = new java.util.ArrayList<Boolean>();
        final java.util.ArrayList<Integer> idxs = new java.util.ArrayList<Integer>();
        final java.util.ArrayList<Integer> impsOld = new java.util.ArrayList<Integer>();
        final java.util.ArrayList<Boolean> oldsOld = new java.util.ArrayList<Boolean>();
        final long today = todayStartSec();
        final long nowSec = System.currentTimeMillis() / 1000L;
        for (int i = from; i < to; i++) {
            NewsApi.Item it = hNormList.get(i);
            if (it == null) continue;
            String t = it.title == null ? "" : it.title.trim();
            if (t.length() == 0) continue;
            final int col = it.kind == NewsApi.KIND_POLICY ? 0xFFFFC24A
                    : (it.sent > 0 ? 0xFFFF5A63 : (it.sent < 0 ? 0xFF2BD08A : 0xFFFFFFFF));
            final String tm = mmddhhmm(it.ts);
            final boolean isToday = it.ts >= today;
            String rest = t;
            for (int li = 0; li < 2 && rest.length() > 0; li++) {
                int cut = fitLenSmart(rest, newsTextPaint, avail);
                if (cut < 1) cut = 1;
                if (cut > rest.length()) cut = rest.length();
                String piece = rest.substring(0, cut);
                rest = rest.substring(cut);
                if (li == 1 && rest.length() > 0) {
                    // 第 2 行还放不完：末尾用省略号收尾
                    piece = piece.length() > 1 ? piece.substring(0, piece.length() - 1) + "…" : "…";
                }
                lines.add(piece);
                colors.add(col);
                times.add(li == 0 ? tm : "");
                todays.add(isToday);
                idxs.add(i);
                impsOld.add(it.imp);
                oldsOld.add(it.ts > 0 && nowSec - it.ts > 12L * 3600L);
            }
        }
        final int ln = lines.size();
        if (ln == 0) return null;
        final NewsPageLayout L = new NewsPageLayout();
        L.lines = lines.toArray(new String[0]);
        L.colors = new int[ln];
        L.times = new String[ln];
        L.todays = new boolean[ln];
        L.xs = new float[ln];
        L.ys = new float[ln];
        L.itemIdx = new int[ln];
        L.imps = new int[ln];
        L.old12 = new boolean[ln];
        L.fs = new float[ln];
        for (int i = 0; i < ln; i++) {
            L.colors[i] = colors.get(i);
            L.times[i] = times.get(i);
            L.todays[i] = todays.get(i);
            L.imps[i] = impsOld.get(i);
            L.old12[i] = oldsOld.get(i) != null && oldsOld.get(i).booleanValue();
            L.fs[i] = H_NORM_FS;
            L.xs[i] = tx;
            L.ys[i] = y0 + i * lineH;
            L.itemIdx[i] = idxs.get(i);
        }
        L.tx = tx;
        L.y0 = y0;
        L.impRegion = false;
        L.blockTop = blockTop;
        L.blockBottom = y0 + (ln - 1) * lineH + txPx * 0.4f;
        return L;
    }

    /** 顶部表头行（「重要」行）的文字中心 y。 */
    float hiddenHeaderCenterY() {
        final float fs = r.w * H_PAGER_FS;
        final float by = Math.max(fs * 1.2f, Layouts.hiddenNews(r.w, r.h).top + r.w * H_PAGER_UP - r.w * 0.0120f);
        return by - fs * 0.35f;
    }

    /** 热榜页（已停用）：单列 10 条/页。 */
    private NewsPageLayout buildHHotLayout(int q) {
        if (hot == null || hot.isEmpty() || r.w <= 0 || r.h <= 0) return null;
        final float txPx = r.w * H_NEWS_TX, left = r.w * 0.045f, lineH = r.w * H_HOT_LINE_H;
        newsTextPaint.setTextSize(txPx);
        final int hn = hot.size();
        final int base = q * H_HOT_PER_PAGE;
        final int cnt = Math.min(H_HOT_PER_PAGE, hn - base);
        if (cnt <= 0) return null;
        final float rightEdge = r.w * H_RIGHT;
        final float numW = newsTextPaint.measureText("00 ");
        final float avail = rightEdge - left - numW;
        final float blockTop = Layouts.hiddenNews(r.w, r.h).top + r.w * H_PAGER_UP;
        final float yStart = blockTop + txPx * 1.05f;
        final java.util.ArrayList<String> lines = new java.util.ArrayList<String>();
        final java.util.ArrayList<Integer> colors = new java.util.ArrayList<Integer>();
        final java.util.ArrayList<Float> xsL = new java.util.ArrayList<Float>();
        final java.util.ArrayList<Float> ysL = new java.util.ArrayList<Float>();
        final java.util.ArrayList<String> preL = new java.util.ArrayList<String>();
        final java.util.ArrayList<Float> preXL = new java.util.ArrayList<Float>();
        final java.util.ArrayList<Integer> preColL = new java.util.ArrayList<Integer>();
        final java.util.ArrayList<Float> fsL = new java.util.ArrayList<Float>();
        final java.util.ArrayList<Integer> idxs = new java.util.ArrayList<Integer>();
        float y = yStart;
        for (int k = 0; k < cnt; k++) {
            final int idx = base + k;
            String t = hot.get(idx).title == null ? "" : hot.get(idx).title.trim();
            if (t.length() == 0) continue;
            // 先试原字号是否一行放得下；放不下按比例缩小（不低于 0.62）
            float scale = 1f;
            float wt = newsTextPaint.measureText(t);
            if (wt > avail && wt > 0f) {
                scale = avail / wt;
                if (scale < 0.62f) scale = 0.62f;
            }
            newsTextPaint.setTextSize(txPx * scale);
            String rest = t;
            boolean first = true;
            while (rest.length() > 0) {
                int cut;
                if (newsTextPaint.measureText(rest) <= avail) {
                    cut = rest.length();
                } else {
                    cut = fitLenSmart(rest, newsTextPaint, avail);
                    if (cut < 1) cut = 1;
                    if (cut > rest.length()) cut = rest.length();
                }
                lines.add(rest.substring(0, cut));
                colors.add(0xFFFFFFFF);
                xsL.add(left + numW);
                ysL.add(y);
                fsL.add(scale);
                idxs.add(idx);
                if (first) {
                    preL.add((idx + 1) + " ");
                    preXL.add(left);
                    preColL.add(idx + 1 <= 3 ? 0xFFFF5A63 : 0xFFFFC24A);
                    first = false;
                } else {
                    preL.add(null);
                    preXL.add(0f);
                    preColL.add(0);
                }
                rest = rest.substring(cut);
                y += lineH;
            }
        }
        final int ln = lines.size();
        if (ln == 0) return null;
        final NewsPageLayout L = new NewsPageLayout();
        L.lines = lines.toArray(new String[0]);
        L.colors = new int[ln];
        L.times = new String[ln];
        L.todays = new boolean[ln];
        L.xs = new float[ln];
        L.ys = new float[ln];
        L.pre = new String[ln];
        L.preX = new float[ln];
        L.preCol = new int[ln];
        L.fs = new float[ln];
        L.itemIdx = new int[ln];
        for (int i = 0; i < ln; i++) {
            L.itemIdx[i] = idxs.get(i);
            L.colors[i] = colors.get(i);
            L.times[i] = "";
            L.todays[i] = true;
            L.xs[i] = xsL.get(i);
            L.ys[i] = ysL.get(i);
            L.pre[i] = preL.get(i);
            L.preX[i] = preXL.get(i);
            L.preCol[i] = preColL.get(i);
            L.fs[i] = fsL.get(i);
        }
        L.tx = left;
        L.y0 = yStart;
        L.blockTop = blockTop;
        L.blockBottom = y - lineH + txPx * 0.4f;
        return L;
    }

    private int hotPages() {
        final int hn = hot == null ? 0 : hot.size();
        return (hn + H_HOT_PER_PAGE - 1) / H_HOT_PER_PAGE;
    }

    /** 资讯模式独立页时钟：要闻各自计时，互不影响；新内容到了各自回第 1 页。 */
    private void syncHiddenClocks(long now) {
        splitHiddenNews();
        final int np = newsOnlyPages();
        final int ip = hImpPages();
        // 新闻弹框开着 → 两块都暂停自动翻页（关闭后从头计时）
        final boolean paused = NewsDialogActivity.isShowing();
        // 一般区（原要闻）
        final String ns = (hNormList != null && !hNormList.isEmpty()) ? hNormList.get(0).title : "";
        if (hNewsSig == null) hNewsSig = ns;
        else if (!hNewsSig.equals(ns)) { hNewsSig = ns; hNewsPage = 0; hNewsStart = now; }
        if (hNewsPage >= np) hNewsPage = 0;
        if (hNewsStart == 0L) hNewsStart = now;
        if (paused) {
            hNewsStart = now;
        } else if (np > 1) {
            final long el = now - hNewsStart;
            if (el >= NEWS_PAGE_MS) {
                final long skip = el / NEWS_PAGE_MS;
                hNewsPage = (int) ((hNewsPage + skip) % np);
                hNewsStart = now;
            }
        }
        // 重要区（独立时钟，间隔同 14s）
        final String is = (hImpList != null && !hImpList.isEmpty()) ? hImpList.get(0).title : "";
        if (hImpSig == null) hImpSig = is;
        else if (!hImpSig.equals(is)) { hImpSig = is; hImpPage = 0; hImpStart = now; hImpResetAt = now; }
        if (hImpPage >= ip) hImpPage = 0;
        if (hImpStart == 0L) hImpStart = now;
        // 重要区：**不再自动翻页**，只每 5 分钟回首页；期间开过重要区条目的对话框就顺延 5 分钟
        if (hImpResetAt == 0L) hImpResetAt = now;
        if (paused) {
            hImpResetAt = now;
        } else if (impDialogAt > hImpResetAt) {
            hImpResetAt = now;
        } else if (ip > 1 && now - hImpResetAt >= IMP_RESET_MS) {
            hImpPage = 0;
            hImpResetAt = now;
        }
    }

    /** 资讯模式排版：重要区（上，固定高）+ 一般区（下，剩余高），版心和行情页是同一块。 */
    void layoutHiddenFrame() {
        splitHiddenNews();
        syncHiddenClocks(android.os.SystemClock.uptimeMillis());
        final int np = newsOnlyPages();
        final int ip = hImpPages();
        hlImp = (ip > 0 && hImpList != null && !hImpList.isEmpty()) ? buildHImpLayout(hImpPage) : null;
        hlNews = (np > 0 && hNormList != null && !hNormList.isEmpty()) ? buildHNewsLayout(hNewsPage) : null;
        final Box all = Layouts.areaFull(r.w, r.h);
        hPanelTop = all.top;
        hPanelBottom = all.bottom;
    }

    /** 资讯模式：按资讯字号（H_NEWS_TX / H_NEWS_FS）绘制一块排版，保证折行宽度与绘制字号一致。 */
    private void drawHNewsLayout(Canvas canvas, NewsPageLayout L, float alpha, boolean withTime) {
        final float tsPx = r.w * H_NEWS_FS, txPx = r.w * H_NEWS_TX;
        newsTimePaint.setTextSize(tsPx);
        newsTextPaint.setTextSize(txPx);
        newsTimePaint.setShadowLayer(Math.max(2.6f, r.w * 0.0042f), 0f, Math.max(1f, r.w * 0.0012f), 0xC8000000);
        newsTextPaint.setShadowLayer(Math.max(2.6f, r.w * 0.0042f), 0f, Math.max(1f, r.w * 0.0012f), 0xC8000000);
        newsBlockTop = L.blockTop;
        newsBlockBottom = L.blockBottom;
        final int ln = L.lines.length;
        final float left = r.w * 0.045f;
        final float rightEdge = r.w * H_RIGHT;
        final float lineH = r.w * H_LINE_H;
        int i = 0;
        while (i < ln) {
            // 一条新闻占 [i, j)：第一条带时间，续行时间为空
            int j = i + 1;
            while (j < ln && (L.times == null || L.times[j] == null || L.times[j].isEmpty())) j++;
            final int imp = L.imps != null && i < L.imps.length ? L.imps[i] : 0;
            final float yTop = (L.ys != null ? L.ys[i] : (L.y0 + i * lineH)) - txPx * 0.92f;
            final float yBot = (L.ys != null ? L.ys[j - 1] : (L.y0 + (j - 1) * lineH)) + txPx * 0.30f;
            final float padX = r.w * 0.010f;
            // 按下反馈：被按住的这一条整行再压一层暗底，抬起恢复
            final boolean pressed = pressRegion >= 0 && L.itemIdx != null && i < L.itemIdx.length
                    && pressIdx == L.itemIdx[i] && pressRegion == (L.impRegion ? 0 : 1);
            if (pressed) {
                // 按下反馈改成变白：白色半透明叠一层（暗底上看不出来，提亮才明显）
                newsBandPaint.setColor(withAlpha(0x14707680, alpha));   // 按下反馈：灰白（很淡，只比底色亮一点）
                canvas.drawRoundRect(left - padX, yTop, rightEdge + padX, yBot,
                        r.w * 0.014f, r.w * 0.014f, newsBandPaint);
            }
            for (int k = i; k < j; k++) {
                final float y = L.ys != null ? L.ys[k] : (L.y0 + k * lineH);
                final boolean td = L.todays == null || L.todays[k];
                if (withTime && L.times != null && L.times[k] != null && !L.times[k].isEmpty()) {
                    // 时间颜色跟标题一致（政策金 / 利好红 / 利空绿 / 中性白）；score>=2 加粗
                    final int tcol = L.colors != null && i < L.colors.length ? L.colors[i] : 0xFFFFFFFF;
                    final boolean old12t = L.old12 != null && k < L.old12.length && L.old12[k];
                    final float dimT = imp >= 3 ? (td ? 1.0f : 0.92f) : (old12t ? 0.50f : (td ? 1.0f : 0.80f));
                    newsTimePaint.setColor(withAlpha(tcol, alpha * dimT));
                    newsTimePaint.setFakeBoldText(imp >= 3);
                    newsTimePaint.setTextAlign(Paint.Align.LEFT);
                    canvas.drawText(L.times[k], left, y, newsTimePaint);
                    newsTimePaint.setFakeBoldText(false);
                }
                final int ci = L.colors != null && k < L.colors.length ? L.colors[k] : 0xFFFFFFFF;
                final boolean old12 = L.old12 != null && k < L.old12.length && L.old12[k];
                // 亮度：score=3 保持亮（非当天 0.92）；score=2 超过 12 小时压到 0.50
                final float dim = imp >= 3 ? (td ? 1.0f : 0.92f) : (old12 ? 0.50f : (td ? 1.0f : 0.80f));
                newsTextPaint.setTextAlign(Paint.Align.LEFT);
                final float fsz = txPx * (L.fs != null && k < L.fs.length ? L.fs[k] : 1f);
                newsTextPaint.setTextSize(fsz);
                if (L.pref != null && k < L.pref.length && L.pref[k] != null) {
                    newsTextPaint.setColor(withAlpha(0xFFFF5A63, alpha * dim));
                    newsTextPaint.setFakeBoldText(imp >= 3);
                    canvas.drawText(L.pref[k], L.tx, y, newsTextPaint);
                }
                newsTextPaint.setColor(withAlpha(ci, alpha * dim));
                newsTextPaint.setFakeBoldText(imp >= 3);   // score=3 标题加粗
                canvas.drawText(L.lines[k], L.xs != null ? L.xs[k] : L.tx, y, newsTextPaint);
                newsTextPaint.setFakeBoldText(false);
            }
            i = j;
        }
        newsTextPaint.setTextSize(txPx);
    }

    /** 资讯模式：画重要区（上）+ 一般区（下），各自独立的「上一页 x/N 下一页」。 */
    void drawHiddenNews(Canvas canvas) {
        if (r.w <= 0 || r.h <= 0) return;
        hNP_L = hNP_R = hNN_L = hNN_R = hNBT = hNBB = 0f;
        hIP_L = hIP_R = hIN_L = hIN_R = hIBT = hIBB = 0f;
        final float fs = r.w * H_PAGER_FS;
        newsTimePaint.setTextSize(fs);
        newsTimePaint.setShadowLayer(Math.max(2f, r.w * 0.0035f), 0f, Math.max(1f, r.w * 0.0010f), 0xB3000000);
        if (hlImp != null) {
            final Box ib = Layouts.hiddenImp(r.w, r.h);
            final int sc = canvas.save();
            canvas.clipRect(ib.left, ib.top, ib.right, ib.bottom);
            drawHNewsLayout(canvas, hlImp, 1f, true);
            canvas.restoreToCount(sc);
            drawHiddenPager(canvas, "重要", hlImp, hImpPage, hImpPages(), false, ib, true, true);
        }
        if (hlNews != null) {
            final Box nb = normalPanel();
            final int sc = canvas.save();
            canvas.clipRect(nb.left, nb.top, nb.right, nb.bottom);
            drawHNewsLayout(canvas, hlNews, 1f, true);
            canvas.restoreToCount(sc);
            drawHiddenPager(canvas, "要闻", hlNews, hNewsPage, newsOnlyPages(), true, nb, false, false);
        }
    }

    /** 资讯模式的翻页行：左「要闻」标签 + 右「上一页 x/N 下一页」，并登记命中框。 */
    private void drawHiddenPager(Canvas canvas, String label, NewsPageLayout L, int page, int pages,
                                 boolean withDate, Box panel, boolean isImp, boolean bottomPager) {
        final float left = r.w * 0.045f;
        final float right = r.w * H_RIGHT;
        final float fs = r.w * H_PAGER_FS;
        newsTimePaint.setTextSize(fs);
        newsTimePaint.setFakeBoldText(false);
        final float by = Math.max(fs * 1.2f, L.blockTop - r.w * 0.0120f);
        newsTimePaint.setTextAlign(Paint.Align.LEFT);
        newsTimePaint.setColor(0xF7FFFFFF);
        canvas.drawText(label, left, by, newsTimePaint);
        if (withDate) {
            // 「要闻」标签后面放日期 + 交易日标志（交易日绿 / 休市灰）
            final String md = r.headDayMmdd();
            if (md != null) {
                final boolean td = AuroraRenderer.tradeDayToday();
                final float lw = newsTimePaint.measureText(label);
                newsTimePaint.setColor(td ? DATE_TRADING_COL : DATE_OFF_COL);
                canvas.drawText(md + (td ? " 交易日" : " 休市"), left + lw + r.w * 0.014f, by, newsTimePaint);
            }
        }
        if (!bottomPager || pages <= 1) return;
        // 翻页条：各自面板底部居中（字号比表头小一档）
        final float bfs = r.w * H_PAGER_BTN_FS;
        newsTimePaint.setTextSize(bfs);
        final String pPrev = "上一页", pNext = "下一页", pg = (page + 1) + "/" + pages;
        final float wPrev = newsTimePaint.measureText(pPrev);
        final float wNext = newsTimePaint.measureText(pNext);
        final float wPg = newsTimePaint.measureText(pg);
        final float sp = r.w * 0.016f;
        final float total = wPrev + sp + wPg + sp + wNext;
        final float startX = (left + right) * 0.5f - total * 0.5f;
        final float by2 = panel.bottom - r.w * 0.0045f;   // 贴着面板下沿
        newsTimePaint.setTextAlign(Paint.Align.LEFT);
        newsTimePaint.setColor(0xF7FFFFFF);
        canvas.drawText(pPrev, startX, by2, newsTimePaint);
        newsTimePaint.setColor(0xD9D2E3F2);
        canvas.drawText(pg, startX + wPrev + sp, by2, newsTimePaint);
        newsTimePaint.setColor(0xF7FFFFFF);
        canvas.drawText(pNext, startX + wPrev + sp + wPg + sp, by2, newsTimePaint);
        final float padX = r.w * 0.012f;
        final float t = by2 - bfs * 1.20f, b = by2 + bfs * 0.50f;
        newsTimePaint.setTextSize(fs);
        if (isImp) {
            hIP_L = startX - padX; hIP_R = startX + wPrev + padX;
            hIN_L = startX + wPrev + sp + wPg + sp - padX; hIN_R = startX + total + padX;
            hIBT = t; hIBB = b;
        } else {
            hNP_L = startX - padX; hNP_R = startX + wPrev + padX;
            hNN_L = startX + wPrev + sp + wPg + sp - padX; hNN_R = startX + total + padX;
            hNBT = t; hNBB = b;
        }
    }

    /** 资讯模式点击条目 → 弹框看内容（壁纸服务 / App 预览各自注入实现）。 */
    public interface ItemOpener {
        /** 资讯模式点了「要闻」的某一条：宿主弹框展示（标题 + 正文），可再打开原文。 */
        void openNewsItem(NewsApi.Item item);
    }

    private ItemOpener itemOpener = null;

    public void setItemOpener(ItemOpener o) {
        itemOpener = o;
    }

    /** 资讯模式：命中哪一条（重要区 / 一般区），按行 y 反查条目下标。 */
    /** 按下资讯条目：记住按的是哪一条（画的时候整行加深），返回是否命中。 */
    public boolean pressAt(float x, float y) {
        final float lineH = r.w * H_LINE_H;
        final float left = r.w * 0.045f, right = r.w * H_RIGHT;
        int region = -1, idx = -1;
        if (x >= left - r.w * 0.010f && x <= right + r.w * 0.010f) {
            NewsPageLayout L = null;
            if (hlImp != null && hlImp.itemIdx != null && hitHLines(hlImp, x, y, lineH)) { L = hlImp; region = 0; }
            else if (hlNews != null && hlNews.itemIdx != null && hitHLines(hlNews, x, y, lineH)) { L = hlNews; region = 1; }
            if (L != null) {
                final int k = hitHLineIndex(L, x, y, lineH);
                if (k >= 0 && k < L.itemIdx.length) idx = L.itemIdx[k];
            }
        }
        if (idx < 0) { pressRegion = -1; pressIdx = -1; pressStockCode = null; return false; }
        pressRegion = region;
        pressIdx = idx;
        pressStockCode = null;
        return true;
    }

    /** 按下个股新闻行（自选卡片 / 大盘页自选条）：记住股票代码，对应新闻带加深。 */
    public boolean pressStockAt(float x, float y) {
        for (java.util.Map.Entry<String, StockHit> e : stockHits.entrySet()) {
            final StockHit h = e.getValue();
            if (h != null && x >= h.left && x <= h.right && y >= h.top && y <= h.bottom) {
                pressStockCode = e.getKey();
                pressRegion = -1;
                pressIdx = -1;
                return true;
            }
        }
        return false;
    }

    /** 抬起 / 取消：清掉按压反馈。 */
    public void pressUp() {
        pressRegion = -1;
        pressIdx = -1;
        pressStockCode = null;
    }

    public boolean hasPress() {
        return pressRegion >= 0 || pressStockCode != null;
    }

    public boolean isStockPressed(String code) {
        return pressStockCode != null && code != null && pressStockCode.equals(code);
    }

    private NewsApi.Item hiddenItemAt(float x, float y) {
        final float lineH = r.w * H_LINE_H;
        final float left = r.w * 0.045f, right = r.w * H_RIGHT;
        if (x < left || x > right) return null;
        NewsPageLayout L = null;
        java.util.List<NewsApi.Item> src = null;
        if (hlImp != null && hlImp.itemIdx != null && hitHLines(hlImp, x, y, lineH)) {
            L = hlImp; src = hImpList;
        } else if (hlNews != null && hlNews.itemIdx != null && hitHLines(hlNews, x, y, lineH)) {
            L = hlNews; src = hNormList;
        }
        if (L == null || src == null) return null;
        final int i = hitHLineIndex(L, x, y, lineH);
        if (i < 0 || i >= L.itemIdx.length) return null;
        final int k = L.itemIdx[i];
        if (k < 0 || k >= src.size()) return null;
        return src.get(k);
    }

    private boolean hitHLines(NewsPageLayout L, float x, float y, float lineH) {
        return hitHLineIndex(L, x, y, lineH) >= 0;
    }

    /** 命中第几行（行高带一点上下容差）；没命中返回 -1。 */
    private int hitHLineIndex(NewsPageLayout L, float x, float y, float lineH) {
        if (L == null || L.lines == null) return -1;
        for (int i = 0; i < L.lines.length; i++) {
            final float yy = L.ys != null ? L.ys[i] : (L.y0 + i * lineH);
            if (y >= yy - lineH * 0.70f && y <= yy + lineH * 0.30f) return i;
        }
        return -1;
    }

    /**
     * 资讯模式点条目 → 弹框看内容（双击才开，防误触），弹框里再点「打开原文」去浏览器。
     */
    private static final long H_DBL_TAP_MS = 450L;
    private NewsApi.Item lastTapItem = null;
    private long lastTapAt = 0L;

    private boolean hiddenItemTap(float x, float y) {
        if (NewsDialogActivity.isShowing()) {
            // 已有内容框在显示：框外的点击（穿透到壁纸/预览的）一律吞掉，既不换框也不叠框
            return true;
        }
        final NewsApi.Item it = hiddenItemAt(x, y);
        if (it == null) { lastTapItem = null; return false; }
        return dblTapItem(it);
    }

    /** 双击判定：同一条目 450ms 内点第二下 → 弹框；否则只记下第一下。 */
    private boolean dblTapItem(NewsApi.Item it) {
        final long now = android.os.SystemClock.uptimeMillis();
        boolean dbl = false;
        if (lastTapItem != null && now - lastTapAt <= H_DBL_TAP_MS) {
            // 同一条（按标题+链接比），换了条目就当第一次
            String a = lastTapItem.title + "\u0000" + lastTapItem.url;
            String b = it.title + "\u0000" + it.url;
            if (a.equals(b)) dbl = true;
        }
        if (dbl) {
            lastTapItem = null;
            lastTapAt = 0L;
            if (it.imp >= 3) impDialogAt = now;      // 开过重要区条目 → 5 分钟回首页的倒计时重新起算
            if (itemOpener != null) {
                try {
                    if (NewsDialogActivity.canOpen()) itemOpener.openNewsItem(it);
                } catch (Throwable ignored) {
                }
            }
        } else {
            lastTapItem = it;
            lastTapAt = now;
        }
        return true;
    }

    /** 底部翻页胶囊用：要闻区当前页（0 基）。 */
    int hiddenNavIndex() {
        return hNewsPage;
    }

    /** 底部翻页胶囊用：要闻区总页数。 */
    int hiddenNavCount() {
        return newsOnlyPages();
    }

    /** 底部翻页胶囊翻页（±1），翻动了返回 true。 */
    boolean hiddenNavStep(int dir) {
        final int np = newsOnlyPages();
        if (np <= 1) return false;
        hNewsPage = ((hNewsPage + dir) % np + np) % np;
        hNewsStart = android.os.SystemClock.uptimeMillis();
        return true;
    }

    private boolean hiddenNewsTap(float x, float y) {
        final long now = android.os.SystemClock.uptimeMillis();
        final int ip = hImpPages();
        if (ip > 1 && y >= hIBT && y <= hIBB) {
            if (x >= hIP_L && x <= hIP_R) { hImpPage = (hImpPage - 1 + ip) % ip; hImpStart = now; hImpResetAt = now; return true; }
            if (x >= hIN_L && x <= hIN_R) { hImpPage = (hImpPage + 1) % ip; hImpStart = now; hImpResetAt = now; return true; }
        }
        final int np = newsOnlyPages();
        if (np > 1 && y >= hNBT && y <= hNBB) {
            if (x >= hNP_L && x <= hNP_R) { hNewsPage = (hNewsPage - 1 + np) % np; hNewsStart = now; return true; }
            if (x >= hNN_L && x <= hNN_R) { hNewsPage = (hNewsPage + 1) % np; hNewsStart = now; return true; }
        }
        // 条目：双击打开原文
        return hiddenItemTap(x, y);
    }

    private NewsPageLayout newsLayout(int page) {
        checkNewsLayoutSig();
        NewsPageLayout L = newsLayoutCache.get(page);
        if (L == null) {
            L = buildNewsLayout(page);
            if (L != null) newsLayoutCache.put(page, L);
        }
        return L;
    }

    /** 指定页要闻块的顶 y（按条数折行实测）。 */
    private float newsBlockTopOfPage(int page) {
        if (!hasNews() || r.w <= 0 || r.h <= 0) return 0f;
        final NewsPageLayout L = newsLayout(page);
        return L == null ? 0f : L.blockTop;
    }

    // 行情模式的新闻带共用一块：底板上沿与翻页行固定在「所有页里最高那页的块顶」，翻页不再上下跳
    private float newsSlotTopCached = 0f;
    private String newsSlotTopSig = null;

    float newsSlotTop() {
        final int pages = newsPageCount();
        if (pages <= 0 || !hasNews() || r.w <= 0 || r.h <= 0) return 0f;
        if (pages == 1) return newsBlockTopOfPage(0);
        final String sig = pages + "|" + (news == null ? "-" : news.size() + ":" + news.get(0).title)
                + "|" + (hot == null ? "-" : hot.size() + ":" + hot.get(0).title)
                + "|" + (int) r.w + "x" + (int) r.h + "|" + r.uiMode;
        if (sig.equals(newsSlotTopSig)) return newsSlotTopCached;
        float mn = 0f;
        for (int p = 0; p < pages; p++) {
            final float t = newsBlockTopOfPage(p);
            if (t > 0f && (mn <= 0f || t < mn)) mn = t;
        }
        newsSlotTopSig = sig;
        newsSlotTopCached = mn;
        return mn;
    }

    private void drawNewsPage(Canvas canvas, int page, float alpha) {
        if (!hasNews() || alpha <= 0.01f) return;
        final NewsPageLayout L = newsLayout(page);
        if (L == null) return;
        drawNewsLayoutEx(canvas, L, alpha);
    }

    /** 按给定排版画一页（要闻通用，资讯模式各块直接用自己缓存的布局）。 */
    private void drawNewsLayoutEx(Canvas canvas, NewsPageLayout L, float alpha) {
        final float tsPx = r.w * 0.0226f;
        final float txPx = r.w * 0.0256f;
        final float left = r.w * 0.045f;
        final float lineH = r.w * 0.0390f;
        final float tx = L.tx;
        newsTimePaint.setTextSize(tsPx);
        newsTextPaint.setTextSize(txPx);
        newsTimePaint.setShadowLayer(Math.max(2.4f, r.w * 0.0040f), 0f, Math.max(1f, r.w * 0.0012f), 0xB3000000);
        newsTextPaint.setShadowLayer(Math.max(2.4f, r.w * 0.0040f), 0f, Math.max(1f, r.w * 0.0012f), 0xB3000000);
        newsBlockTop = L.blockTop;
        newsBlockBottom = L.blockBottom;
        final int ln = L.lines.length;
        // 时间样式与个股行一致：当天亮白加粗（0.98）、非当天淡蓝灰（0.80）；标题也同步（当天 0.93 / 非当天 0.55）
        for (int i = 0; i < ln; i++) {
            final float y = L.ys != null ? L.ys[i] : (L.y0 + i * lineH);
            final boolean td = L.todays[i];
            String tm = L.times[i];
            final int imp = L.imps != null && i < L.imps.length ? L.imps[i] : 0;
            if (tm != null && !tm.isEmpty()) {
                if (imp >= 3) {
                    newsTimePaint.setColor(withAlpha(0xFFFF5A63, alpha * 1.0f));
                    newsTimePaint.setFakeBoldText(true);
                } else if (imp == 2) {
                    newsTimePaint.setColor(withAlpha(0xFFFFC24A, alpha * 1.0f));
                    newsTimePaint.setFakeBoldText(true);
                } else if (td) {
                    newsTimePaint.setColor(withAlpha(0xFFFFFFFF, alpha * 1.0f));
                    newsTimePaint.setFakeBoldText(false);
                } else {
                    newsTimePaint.setColor(withAlpha(0xFFD2E3F2, alpha * 0.90f));
                    newsTimePaint.setFakeBoldText(false);
                }
                newsTimePaint.setTextAlign(Paint.Align.LEFT);
                canvas.drawText(tm, left, y, newsTimePaint);
                newsTimePaint.setFakeBoldText(false);
            }
            final float fsc = (L.fs != null && i < L.fs.length) ? L.fs[i] : 1f;
            newsTextPaint.setTextSize(txPx * fsc);
            newsTextPaint.setColor(withAlpha(L.colors[i], alpha * (td ? 0.93f : 0.55f)));
            canvas.drawText(L.lines[i], L.xs != null ? L.xs[i] : tx, y, newsTextPaint);
        }
        newsTextPaint.setTextSize(txPx);
    }

    /** 要闻页时钟：必须在画毛玻璃底板之前推进，否则底板高度会落后一页（翻页后高矮慢一拍）。 */
    void syncNewsClock() {
        if (!newsActive()) return;
        final long now = android.os.SystemClock.uptimeMillis();
        final int pages = newsPageCount();
        if (pages <= 0) return;
        if (newsPageStart == 0L) newsPageStart = now;
        // 新的一条到了 → 回到第 1 页
        final String top = (news != null && !news.isEmpty()) ? news.get(0).title : "";
        if (newsTopTitle == null) newsTopTitle = top;
        else if (!newsTopTitle.equals(top)) {
            newsTopTitle = top;
            newsPage = 0;
            newsPageStart = now;
        }
        if (newsPage >= pages) newsPage = 0;
        final long el = now - newsPageStart;
        if (el >= NEWS_PAGE_MS) {
            final long skip = el / NEWS_PAGE_MS;
            newsPage = (int) ((newsPage + skip) % pages);
            newsPageStart = now;
        }
    }

    void drawNews(Canvas canvas) {
        if (!newsActive()) return;
        final int pages = newsPageCount();
        if (pages <= 0) return;
        // 不再跨页叠画（旧页半透明留在新页上就是「残影」），直接画当前页
        drawNewsPage(canvas, newsPage, 1f);
        // 翻页按钮：放要闻块右上角上方，远离下面的刷新圆钮，免得点错
        if (pages > 1) {
            final float fs = r.w * 0.0222f;
            final float blockTop = newsSlotTop();
            newsTimePaint.setTextSize(fs);
            newsTimePaint.setShadowLayer(Math.max(2f, r.w * 0.0035f), 0f, Math.max(1f, r.w * 0.0010f), 0xB3000000);
            final float right = r.w * 0.9435f;   // 留出面板圆角边距，避免「下一页」贴边被裁
            final float by = Math.max(fs * 1.2f, blockTop - r.w * 0.0120f);
            final String pPrev = "上一页";
            final String pNext = "下一页";
            final String pg = (newsPage + 1) + "/" + pages;
            final float wPrev = newsTimePaint.measureText(pPrev);
            final float wNext = newsTimePaint.measureText(pNext);
            final float wPg = newsTimePaint.measureText(pg);
            final float sp = r.w * 0.016f;
            final float startX = right - (wPrev + sp + wPg + sp + wNext);
            newsTimePaint.setTextAlign(Paint.Align.LEFT);
            newsTimePaint.setColor(0xF7FFFFFF);
            canvas.drawText(pPrev, startX, by, newsTimePaint);
            newsTimePaint.setColor(0xD9D2E3F2);
            canvas.drawText(pg, startX + wPrev + sp, by, newsTimePaint);
            newsTimePaint.setColor(0xF7FFFFFF);
            canvas.drawText(pNext, startX + wPrev + sp + wPg + sp, by, newsTimePaint);
            final float padX = r.w * 0.010f;
            newsPrevL = startX - padX;
            newsPrevR = startX + wPrev + padX;
            newsNextL = right - wNext - padX;
            newsNextR = right + padX;
            newsBtnT = by - fs * 1.20f;
            newsBtnB = by + fs * 0.50f;
        }
    }
}
