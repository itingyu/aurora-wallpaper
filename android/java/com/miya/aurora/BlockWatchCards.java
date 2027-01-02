package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

/**
 * 行情页 2 自选卡区：最多 {@link StockApi#MAX_WATCH} 只，一页全显不翻页；
 * 卡高随只数变化（4 只每张 0.318w，1 只铺满），每张卡交给 {@link WatchCard} 画。
 */
final class BlockWatchCards implements Block {

    private final AuroraRenderer r;

    BlockWatchCards(AuroraRenderer r) {
        this.r = r;
    }

    @Override
    public void draw(Canvas canvas, Box box) {
        final StockApi.Quote[] list = r.watchList;
        final int n = list == null ? 0 : Math.min(list.length, Layouts.CARD_MAX);
        if (n == 0) {
            r.txt.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            r.txt.setTextSize(r.w * 0.032f);
            r.txt.setColor(0xA6FFFFFF);
            r.txt.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("暂无自选股 — 点右侧「选」添加", box.centerX(), box.top + box.height() * 0.30f, r.txt);
            r.txt.setTextAlign(Paint.Align.LEFT);
            return;
        }
        // 卡高固定 = 满额 4 只时的等高（不随只数伸缩）：2 只时下面留白，每张卡的字号/行距始终一致
        final Box[] cards = Layouts.watchCards(r.w, r.h, Layouts.CARD_MAX);
        for (int i = 0; i < n; i++) {
            r.watchCard.draw(canvas, cards[i], list[i], i);
        }
    }
}
