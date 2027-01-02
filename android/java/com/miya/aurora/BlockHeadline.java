package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import java.util.Locale;

import static com.miya.aurora.AuroraPalette.DATE_OFF_COL;
import static com.miya.aurora.AuroraPalette.DATE_TRADING_COL;
import static com.miya.aurora.AuroraPalette.withAlpha;
import static com.miya.aurora.Txt.pct2;
import static com.miya.aurora.Txt.pctColor;

/** 行情页 1 顶部：上证指数标题「上证 3876.51 +0.32%」+ 交易日日期（MM-DD）。 */
final class BlockHeadline implements Block {

    private final AuroraRenderer r;

    BlockHeadline(AuroraRenderer r) {
        this.r = r;
    }

    /** 标题文本的垂直居中基线（按钮定位也用它对齐）。 */
    static float baseline(Box box, Paint p, float size) {
        p.setTextSize(size);
        final Paint.FontMetrics fm = p.getFontMetrics();
        return box.centerY() - (fm.ascent + fm.descent) * 0.5f;
    }

    @Override
    public void draw(Canvas canvas, Box box) {
        final float w = r.w;
        final Paint tx = r.txt;
        final float size = w * 0.060f;
        tx.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tx.setTextSize(size);
        tx.setTextAlign(Paint.Align.LEFT);
        final float base = baseline(box, tx, size);
        final float hx = box.left;

        final StockApi.Quote q = r.indexLive;
        if (q == null || q.price <= 0d) {
            tx.setColor(withAlpha(0xFFB0BCC8, 0.98f));
            tx.setShadowLayer(Math.max(2f, w * 0.008f), 0f, 0f, 0xCC000000);
            canvas.drawText("上证 --.--  --.--%", hx, base, tx);
            Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
            return;
        }
        final float price = (float) q.price;
        final float pct = (float) q.pct;
        final int col = pctColor(pct);
        final String head = String.format(Locale.US, "上证 %.2f  ", price) + pct2(pct);
        tx.setColor(withAlpha(col, 0.98f));
        tx.setShadowLayer(Math.max(2f, w * 0.008f), 0f, 0f, 0xCC000000);
        final boolean roll = r.headOld != null && r.lastT > 0f
                && r.lastT >= r.headAnimT && r.lastT < r.headAnimT + AuroraRenderer.HEAD_ANIM;
        if (roll) {
            rollDraw(canvas, hx, base, head, col);
        } else {
            if (r.headOld != null && r.lastT >= r.headAnimT + AuroraRenderer.HEAD_ANIM) r.headOld = null;
            canvas.drawText(head, hx, base, tx);
        }
        final float headW = tx.measureText(head);
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
        // 日期 + 交易日标志：紧跟标题右侧；今天是交易日=绿，休市=灰
        final String showDay = r.headShowDay();
        if (showDay != null && showDay.length() >= 10) {
            tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            tx.setTextSize(w * 0.0265f);
            tx.setColor(AuroraRenderer.tradeDayToday() ? DATE_TRADING_COL : DATE_OFF_COL);
            tx.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(showDay.substring(5, 10), hx + headW + w * 0.014f, base, tx);
        }
    }

    /** 变价：旧值上滑淡出、新值从下滚入。 */
    private void rollDraw(Canvas canvas, float hx, float base, String head, int col) {
        final Paint tx = r.txt;
        final float p = Math.max(0f, Math.min(1f, (r.lastT - r.headAnimT) / AuroraRenderer.HEAD_ANIM));
        final float e = 1f - (1f - p) * (1f - p);
        final float shift = tx.getTextSize() * 0.85f;
        final int d = r.headDir == 0 ? 1 : r.headDir;
        tx.setColor(withAlpha(col, 0.98f * (1f - e)));
        canvas.drawText(r.headOld, hx, base - d * shift * e, tx);
        tx.setColor(withAlpha(col, 0.98f * e));
        canvas.drawText(head, hx, base + d * shift * (1f - e), tx);
        tx.setColor(withAlpha(col, 0.98f));
    }
}
