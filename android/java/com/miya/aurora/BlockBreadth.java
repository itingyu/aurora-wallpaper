package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import java.util.Locale;

import static com.miya.aurora.AuroraPalette.DOWN_GREEN;
import static com.miya.aurora.AuroraPalette.UP_RED;
import static com.miya.aurora.Txt.barTone;

/**
 * 市场情绪块：100% 堆叠占比条（涨 / 平 / 跌 三段）+ 柱内家数与占比 +
 * 柱上「涨停 / 平 / 跌停」标签（各自对齐对应色块，绝不重叠）。
 * 数据来自东财涨跌家数（f104/f105/f106，沪深京合计）与涨跌停池 tc。
 */
final class BlockBreadth implements Block {

    private final AuroraRenderer r;

    BlockBreadth(AuroraRenderer r) {
        this.r = r;
    }

    @Override
    public void draw(Canvas canvas, Box box) {
        if (r.brUp < 0) return;
        final int total = r.brUp + r.brFlat + r.brDown;
        if (total <= 0) return;
        final float w = r.w;
        final Paint tx = r.txt;
        final boolean scene = r.sceneActive();
        final float barH = w * 0.036f;
        final float bot = box.bottom - w * 0.002f;
        final float top = bot - barH;
        final float x0 = box.left, x1 = box.right;
        final float barW = x1 - x0;
        final float segUp = barW * r.brUp / (float) total;
        final float segFlat = barW * r.brFlat / (float) total;
        final float segDown = barW * r.brDown / (float) total;
        final float upStart = x0;
        final float flatStart = x0 + segUp;
        final float dnStart = flatStart + segFlat;

        Txt.shadow(tx, scene, w, r.sceneShadowCol);
        tx.setColor(barTone(UP_RED, 1.10f));
        canvas.drawRect(upStart, top, flatStart, bot, tx);
        tx.setColor(0xFF8C98A6);
        canvas.drawRect(flatStart, top, dnStart, bot, tx);
        tx.setColor(barTone(DOWN_GREEN, 1.10f));
        canvas.drawRect(dnStart, top, x1, bot, tx);

        // 柱内：涨 / 跌 家数与占比（各自色段居中，白字）
        tx.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tx.setTextAlign(Paint.Align.CENTER);
        tx.setTextSize(w * 0.0262f);
        tx.setShadowLayer(w * 0.0012f, 0f, 0f, 0x90000000);
        tx.setColor(0xFFFFFFFF);
        final Paint.FontMetrics fmIn = tx.getFontMetrics();
        final float inY = (top + bot) * 0.5f - (fmIn.ascent + fmIn.descent) * 0.5f;
        canvas.drawText(String.format(Locale.US, "涨 %d  %.1f%%", r.brUp, r.brUp * 100f / total),
                upStart + segUp * 0.5f, inY, tx);
        canvas.drawText(String.format(Locale.US, "跌 %d  %.1f%%", r.brDown, r.brDown * 100f / total),
                dnStart + segDown * 0.5f, inY, tx);

        // 柱上：涨停（左）/ 平（夹在中间）/ 跌停（右）
        Txt.shadow(tx, scene, w, r.sceneShadowCol);
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tx.setTextSize(w * 0.0240f);
        final float labY = top - w * 0.009f;
        final String sLu = String.format(Locale.US, "涨停 %d", r.brLimitUp);
        final String sFl = String.format(Locale.US, "平 %d", r.brFlat);
        final String sLd = String.format(Locale.US, "跌停 %d", r.brLimitDown);

        tx.setTextAlign(Paint.Align.LEFT);
        tx.setColor(UP_RED);
        canvas.drawText(sLu, x0, labY, tx);
        final float larGap = w * 0.014f;
        final float luW = tx.measureText(sLu);
        tx.setTextAlign(Paint.Align.RIGHT);
        tx.setColor(DOWN_GREEN);
        canvas.drawText(sLd, x1, labY, tx);
        final float ldW = tx.measureText(sLd);
        final float ldLeft = x1 - ldW;
        final float flW = tx.measureText(sFl);
        final float flatDesired = flatStart + segFlat * 0.5f;
        final float flatMinC = x0 + luW + larGap + flW * 0.5f;
        final float flatMaxC = ldLeft - larGap - flW * 0.5f;
        float flatC = Math.max(flatMinC, Math.min(flatDesired, flatMaxC));
        if (flatMaxC < flatMinC) flatC = ldLeft - larGap - flW * 0.5f;
        tx.setTextAlign(Paint.Align.CENTER);
        tx.setColor(0xFF9AA7B5);
        canvas.drawText(sFl, flatC, labY, tx);
        tx.setTextAlign(Paint.Align.LEFT);
    }
}
