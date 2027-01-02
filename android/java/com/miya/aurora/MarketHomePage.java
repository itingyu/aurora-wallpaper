package com.miya.aurora;

import android.graphics.Canvas;

/**
 * 行情第 1 页「大盘」：上证标题 / 统计明细 / 主图 / 指数六格 / 行业板块 / 概念板块 / 涨跌情绪
 * 自上而下按权重分高，底部再压一条两行的自选条。块的顺序与比例全在构造函数里声明。
 */
final class MarketHomePage implements Page {

    private final AuroraRenderer r;
    private final BlockColumn column = new BlockColumn();
    private final BlockBoards sectorBlock;
    private final BlockBoards conceptBlock;

    MarketHomePage(AuroraRenderer r) {
        this.r = r;
        this.sectorBlock = new BlockBoards(r, false);
        this.conceptBlock = new BlockBoards(r, true);
        column.add(new BlockHeadline(r), Layouts.W_HEADLINE)
                .add(new BlockStats(r), Layouts.W_STATS)
                .add(new BlockChart(r), Layouts.W_CHART)
                .add(new BlockIndices(r), Layouts.W_INDICES)
                .add(sectorBlock, Layouts.W_SECTOR)
                .add(conceptBlock, Layouts.W_CONCEPT)
                .add(new BlockBreadth(r), Layouts.W_BREADTH)
                .addFixed(new BlockWatchStrip(r), Layouts.STRIP_H)
                .gapBefore(Layouts.STRIP_GAP_W);   // 挨近自选条，只留很窄的缝
    }

    @Override
    public String id() {
        return "market.home";
    }

    @Override
    public void draw(Canvas canvas) {
        column.draw(canvas, Layouts.area(r.w, r.h), r.w);
    }

    @Override
    public int boardHit(float x, float y) {
        if (sectorBlock.hit(x, y)) return 1;
        if (conceptBlock.hit(x, y)) return 2;
        return 0;
    }
}
