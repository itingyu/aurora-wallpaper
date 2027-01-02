package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import static com.miya.aurora.AuroraPalette.DOWN_GREEN;
import static com.miya.aurora.AuroraPalette.UP_RED;
import static com.miya.aurora.AuroraPalette.withAlpha;

/**
 * 上证统计明细（两行八项）：今开 / 最高 / 最低 / 昨收（对比昨收上红下绿）+ 均价 / 量比 / 换手 / 振幅。
 * 文本由 MarketSync / AuroraWallpaperService.buildIndexStats 提供（stats[0]、stats[1]）。
 */
final class BlockStats implements Block {

    private final AuroraRenderer r;

    BlockStats(AuroraRenderer r) {
        this.r = r;
    }

    @Override
    public void draw(Canvas canvas, Box box) {
        final String[] lines = r.stats;
        if (lines == null || lines.length == 0) return;
        final float w = r.w;
        final Paint tx = r.txt;
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tx.setTextAlign(Paint.Align.LEFT);

        // 第一行：今开 / 最高 / 最低 / 昨收（比昨收高的标红、低的标绿）
        final float base1 = box.top + box.height() * 0.36f;
        if (lines[0] != null && !lines[0].isEmpty()) {
            final String[] parts = lines[0].trim().split("\\s{2,}");
            final float gap = w * 0.012f;
            final float maxW = box.width();
            float size = w * 0.038f;
            float sum = measure(tx, parts, size, gap);
            if (sum > maxW && sum > 0f) {
                size *= maxW / sum;
                sum = measure(tx, parts, size, gap);
            }
            float x = box.left;
            final float eps = Math.max(0.005f, r.prevClose * 0.00002f);
            for (int i = 0; i < parts.length; i++) {
                final String p = parts[i];
                final int sp = p.indexOf(' ');
                float v = Float.NaN;
                if (sp > 0) {
                    try {
                        v = Float.parseFloat(p.substring(sp + 1).trim());
                    } catch (Exception ignored) {
                    }
                }
                tx.setColor(Txt.statColor(v, r.prevClose, eps));
                canvas.drawText(p, x, base1, tx);
                x += tx.measureText(p) + gap;
            }
        }
        // 第二行：均价 / 量比 / 换手 / 振幅
        if (lines.length > 1 && lines[1] != null && !lines[1].isEmpty()) {
            final float base2 = box.top + box.height() * 0.84f;
            tx.setColor(0xB3FFFFFF);
            Txt.fitted(tx, canvas, lines[1], box.left, base2, w * 0.030f, box.width());
        }
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
    }

    private static float measure(Paint tx, String[] parts, float size, float gap) {
        tx.setTextSize(size);
        float sum = 0f;
        for (int i = 0; i < parts.length; i++) sum += tx.measureText(parts[i]) + (i < parts.length - 1 ? gap : 0f);
        return sum;
    }
}
