package com.miya.aurora;

import android.graphics.Canvas;

/** 主图块：按当前 chartMode 交给 ChartPainter；没数据时画占位提示。 */
final class BlockChart implements Block {

    private final AuroraRenderer r;

    BlockChart(AuroraRenderer r) {
        this.r = r;
    }

    @Override
    public void draw(Canvas canvas, Box box) {
        final ChartKind kind = ChartKind.of(r.chartMode);
        if (kind.ready(r.charts)) {
            kind.draw(r.charts, canvas, box);
        } else {
            r.charts.placeholder(canvas, box);
        }
    }
}
