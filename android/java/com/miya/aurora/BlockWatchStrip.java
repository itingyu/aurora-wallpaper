package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import static com.miya.aurora.Txt.F2;
import static com.miya.aurora.Txt.pct2;
import static com.miya.aurora.Txt.pctColor;

/**
 * 行情页 1 底部自选条：两行两列（一页四只）——名称 / 现价 / 涨跌幅，不画迷你图、不显示个股新闻。
 * 数据是简版报价（{@link AuroraRenderer#watchSimple}，s_ 接口只带名称/现价/涨跌），
 * 大盘页因此完全不碰完整报价、五档、分时、K线这些个股接口。
 * 自选超过 4 只时按 4 只一页自动翻（3s 一轮）；条内不画页码。
 */
final class BlockWatchStrip implements Block, DynHeight {

    private final AuroraRenderer r;

    BlockWatchStrip(AuroraRenderer r) {
        this.r = r;
    }

    /** 两行固定高（STRIP_ROWS * STRIP_ROW_H），不随内容变化。 */
    @Override
    public float heightInW() {
        return Layouts.STRIP_H_COMPACT;
    }

    @Override
    public void draw(Canvas canvas, Box box) {
        // 大盘页看简版报价；冷启动/首次还没拿到简版时退回上一份完整报价（只要有 名称/现价/涨跌幅）
        StockApi.Quote[] list = r.watchSimple;
        if (list == null || list.length == 0) list = r.watchList;
        final int n = list == null ? 0 : list.length;
        final int rows = Layouts.STRIP_ROWS;
        final int cols = Layouts.STRIP_COLS;
        final int perPage = Math.max(1, rows * cols);
        final int pages = Math.max(1, (n + perPage - 1) / perPage);
        final Pager pager = r.stripPager;
        pager.setPages(pages);
        final float w = r.w;
        final Paint tx = r.txt;
        if (n == 0) {
            Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
            tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            tx.setTextSize(w * 0.030f);
            tx.setColor(0x99FFFFFF);
            tx.setTextAlign(Paint.Align.LEFT);
            canvas.drawText("暂无自选股 — 点右侧「选」添加", box.left, box.centerY() + w * 0.011f, tx);
            return;
        }
        final int page = pager.index();
        final float rowH = box.height() / rows;
        final float colW = (box.width()) / cols;
        for (int rr = 0; rr < rows; rr++) {
            final float cy = box.top + rowH * (rr + 0.5f);
            for (int cc = 0; cc < cols; cc++) {
                final int idx = page * perPage + rr * cols + cc;
                if (idx >= n) break;
                final StockApi.Quote q = list[idx];
                if (q == null) continue;
                final float x0 = box.left + colW * cc;
                final int col = pctColor((float) q.pct);
                if (cc > 0) {
                    // 两列之间一条极淡的竖线
                    r.ln.setStyle(Paint.Style.STROKE);
                    r.ln.setStrokeWidth(Math.max(1f, w * 0.0012f));
                    r.ln.setColor(0x22FFFFFF);
                    canvas.drawLine(x0 - w * 0.010f, box.top + w * 0.012f, x0 - w * 0.010f,
                            box.bottom - w * 0.012f, r.ln);
                }
                // 名称
                Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
                tx.setTextAlign(Paint.Align.LEFT);
                tx.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                tx.setTextSize(w * 0.0375f);
                tx.setColor(0xF0FFFFFF);
                Txt.fitted(tx, canvas, q.name, x0, Txt.centerBase(tx, cy), w * 0.0375f, w * 0.150f);
                // 现价（右对齐到 0.300w，让出涨跌幅那一列）
                Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
                tx.setTextAlign(Paint.Align.RIGHT);
                tx.setTextSize(w * 0.0400f);
                tx.setColor(col);
                Txt.fittedRight(tx, canvas, q.price > 0d ? F2.f(q.price) : "--", x0 + w * 0.300f,
                        Txt.centerBase(tx, cy), w * 0.0400f, w * 0.130f);
                // 涨跌幅
                tx.setTextSize(w * 0.0365f);
                canvas.drawText(q.price > 0d ? pct2(q.pct) : "--.--%", x0 + colW - w * 0.006f,
                        Txt.centerBase(tx, cy), tx);
                tx.setTextAlign(Paint.Align.LEFT);
            }
        }
    }
}
