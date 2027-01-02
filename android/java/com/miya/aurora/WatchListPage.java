package com.miya.aurora;

import android.graphics.Canvas;

/**
 * 行情第 2 页「自选股」：顶部一行大盘概况（固定高），下面按自选数量铺完整卡（一页全显）。
 */
final class WatchListPage implements Page {

    private final AuroraRenderer r;
    private final BlockColumn column = new BlockColumn();

    WatchListPage(AuroraRenderer r) {
        this.r = r;
        column.addFixed(new BlockMarketBar(r), Layouts.BAR_H)
                .add(new BlockWatchCards(r), 1f)
                .gapBefore(Layouts.GAP_W);
    }

    @Override
    public String id() {
        return "market.watch";
    }

    @Override
    public void draw(Canvas canvas) {
        column.draw(canvas, Layouts.area(r.w, r.h), r.w);
    }
}
