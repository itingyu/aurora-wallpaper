package com.miya.aurora;

/**
 * 版式与布局（纯几何，不碰 Canvas / 不碰数据）。
 *
 * 所有画面共用同一个「版心」矩形：上下沿固定 TOP / BOT，左右固定 MARGIN，
 * 模式切换、翻页时底板与版心都不动，只换里面的块。
 * 这里只算每个块该占哪块矩形（虚拟内容坐标，Scene 变换之前），具体怎么画交给 Block。
 */
final class Layouts {

    private Layouts() {
    }

    /**
     * 版心上下沿（屏高比例）。上沿留出锁屏时钟；下沿 = 0.0.7「行情模式显示两只自选」时的底边
     * （0.5795h 自选起 + 2×0.0480h 行高 + 0.002h 余量 = 0.6775h），整体高度与那时一致，不额外压桌面。
     */
    static final float TOP = 0.260f;
    static final float BOT = 0.678f;
    /** 版心左右边距（屏宽比例）——沿用既有内容的 0.045w ~ 0.955w。 */
    static final float MARGIN = 0.045f;

    /** 行情页 1（大盘）七块的高度权重，和 = 1.000（对应 0.681w 的大盘区）。 */
    static final float W_HEADLINE = 0.110f;
    static final float W_STATS = 0.126f;
    static final float W_CHART = 0.370f;
    static final float W_INDICES = 0.096f;
    static final float W_SECTOR = 0.099f;
    static final float W_CONCEPT = 0.099f;
    static final float W_BREADTH = 0.100f;

    /** 底部自选条高度（w 单位）：两行两列（一页四只），不画迷你图、不画新闻带。 */
    static final float STRIP_H = 0.126f;
    /** 自选条每行高度（w 单位）= STRIP_H / 2。 */
    static final float STRIP_ROW_H = 0.063f;
    /** 自选条不再画迷你图（恒 0，保留常量名给断言用）。 */
    static final float STRIP_MINI_H = 0f;
    /** 自选条恒为紧凑高（与 STRIP_H 相同，保留常量名给断言用）。 */
    static final float STRIP_H_COMPACT = 0.126f;
    /** 紧凑模式每行高度（w 单位）= STRIP_H_COMPACT / 2。 */
    static final float STRIP_ROW_H_COMPACT = 0.063f;
    /** 大盘块与自选条之间的间距（w 单位）：比块间间距小一档，把高度让给自选条。 */
    static final float STRIP_GAP_W = 0.008f;
    /** 行情页 2 顶部大盘条高度（w 单位）：单行「上证 … 成交 … 涨/跌 …」，压薄给卡区让高度。 */
    static final float BAR_H = 0.066f;
    /** 块与块之间的纵向间距（w 单位）。 */
    static final float GAP_W = 0.020f;
    /** 自选卡之间的间距（w 单位）。 */
    static final float CARD_GAP_W = 0.018f;

    /** 版心外侧的翻页条高度（w 单位）。 */
    static final float NAV_H = 0.027f;

    /** 自选条行数（两行）。 */
    static final int STRIP_ROWS = 2;
    /** 自选条每行并排的个股数（两列，一页四只）。 */
    static final int STRIP_COLS = 2;
    /** 自选股页最多显示的卡数。 */
    /** 自选上限：与 {@link StockApi#MAX_WATCH} 保持一致（这里写成字面量，布局断言才能脱离 Android 编译）。 */
    static final int CARD_MAX = 4;

    /** 版心矩形（内容区，底板/毛玻璃也只铺到这里）。 */
    static Box area(float w, float h) {
        return new Box(w * MARGIN, h * TOP, w * (1f - MARGIN), h * BOT);
    }

    /** 整块版心（同 area，语义上用于底板/资讯面板）。 */
    static Box areaFull(float w, float h) {
        return area(w, h);
    }

    /** 版心外侧下方的翻页条：不占版心内部空间，画在底板之外（行情两页的「‹ 1 / 2 ›」）。 */
    static Box navRow(float w, float h) {
        final float top = h * BOT + w * 0.014f;   // 让出胶囊底的上半，不压面板下沿
        return new Box(w * MARGIN, top, w * (1f - MARGIN), top + w * NAV_H);
    }

    static float gap(float w) {
        return w * GAP_W;
    }

    // ------------------------------------------------------------ 行情页 1（大盘）

    /** 大盘区（版心去掉底部自选条与间距）。 */
    static Box marketBlock(float w, float h) {
        final Box a = area(w, h);
        final float strip = w * STRIP_H;
        return new Box(a.left, a.top, a.right, a.bottom - strip - w * STRIP_GAP_W);
    }

    /** 页 1 底部自选条。 */
    static Box watchStrip(float w, float h) {
        final Box a = area(w, h);
        return new Box(a.left, a.bottom - w * STRIP_H, a.right, a.bottom);
    }

    /** 自选条内第 row 行（0 起）的矩形。 */
    static Box stripRow(float w, float h, int row) {
        final Box s = watchStrip(w, h);
        final float rh = s.height() / STRIP_ROWS;
        return new Box(s.left, s.top + rh * row, s.right, s.top + rh * (row + 1));
    }

    /** 页 1 七块：标题 / 明细 / 主图 / 指数 6 格 / 行业板块 / 概念板块 / 涨跌情绪（自上而下按权重分）。 */
    static Box[] homeBlocks(float w, float h) {
        final Box m = marketBlock(w, h);
        final float[] wts = {W_HEADLINE, W_STATS, W_CHART, W_INDICES, W_SECTOR, W_CONCEPT, W_BREADTH};
        final float sum = W_HEADLINE + W_STATS + W_CHART + W_INDICES + W_SECTOR + W_CONCEPT + W_BREADTH;
        final Box[] out = new Box[wts.length];
        float y = m.top;
        final float unit = m.height() / sum;
        for (int i = 0; i < wts.length; i++) {
            final float bh = wts[i] * unit;
            out[i] = new Box(m.left, y, m.right, y + bh);
            y += bh;
        }
        out[wts.length - 1] = new Box(m.left, out[wts.length - 1].top, m.right, m.bottom);
        return out;
    }

    // ------------------------------------------------------------ 行情页 2（自选）

    /** 页 2 顶部大盘条。 */
    static Box marketBar(float w, float h) {
        final Box a = area(w, h);
        return new Box(a.left, a.top, a.right, a.top + w * BAR_H);
    }

    /** 页 2 自选卡区。 */
    static Box cardArea(float w, float h) {
        final Box a = area(w, h);
        return new Box(a.left, a.top + w * BAR_H + w * GAP_W, a.right, a.bottom);
    }

    /** 页 2 自选卡矩形：n 只（1..CARD_MAX）一页全显、不翻页，卡高随数量变。 */
    static Box[] watchCards(float w, float h, int n) {
        final Box c = cardArea(w, h);
        n = Math.max(0, Math.min(CARD_MAX, n));
        if (n <= 0) return new Box[0];
        final float gap = w * CARD_GAP_W;
        // 卡高 = 剩余高度按只数均分：一只不剩地填满卡区，不在底部留白
        final float ch = (c.height() - gap * (n - 1)) / n;
        final Box[] out = new Box[n];
        for (int i = 0; i < n; i++) {
            final float top = c.top + i * (ch + gap);
            out[i] = new Box(c.left, top, c.right, top + ch);
        }
        return out;
    }

    // ------------------------------------------------------------ 资讯模式

    /** 资讯模式：重要区（上，固定高，一页 2 条）/ 与一般区之间的缝（w 单位）。 */
    static final float HIDDEN_IMP_H = 0.328f;
    static final float HIDDEN_IMP_GAP = 0.020f;

    /** 资讯模式：整块版心（原要闻面板位置）。 */
    static Box hiddenNews(float w, float h) {
        return area(w, h);
    }

    /** 资讯模式：重要区（上，score=3，固定高 0.328w）。 */
    static Box hiddenImp(float w, float h) {
        final Box a = area(w, h);
        return new Box(a.left, a.top, a.right, a.top + w * HIDDEN_IMP_H);
    }

    /** 资讯模式：一般区（下，score=2，剩余高）。 */
    static Box hiddenNormal(float w, float h) {
        final Box a = area(w, h);
        final float t = a.top + w * (HIDDEN_IMP_H + HIDDEN_IMP_GAP);
        return new Box(a.left, Math.min(t, a.bottom), a.right, a.bottom);
    }
}
