package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import java.util.List;

import static com.miya.aurora.AuroraPalette.DOWN_GREEN;
import static com.miya.aurora.AuroraPalette.UP_RED;
import static com.miya.aurora.AuroraPalette.withAlpha;
import static com.miya.aurora.Txt.F2;

/**
 * 自选个股的迷你图模块：迷你分时 / 迷你日K / 迷你五日 + 刻度与网格。
 * 纵轴范围一步到位（不做逐帧缓动）。
 */
final class MiniCharts {

    private final AuroraRenderer r;
    /** 每个自选行一份纵轴范围（缓动用）。 */
    private final float[] lo = new float[8];
    private final float[] hi = new float[8];
    private int curRow = -1;

    MiniCharts(AuroraRenderer r) {
        this.r = r;
    }

    /** 换图表模式 / 换数据源时清掉缓动基准。 */
    void resetEase() {
        curRow = -1;
    }

    /** 当前行的纵轴范围：直接取真实值（不缓动：数据一到就是最终范围，图表不会先大后慢慢缩）。 */
    private float[] ease(float dLo, float dHi) {
        final int row = curRow;
        if (row >= 0 && row < 8) {
            lo[row] = dLo;
            hi[row] = dHi;
        }
        return new float[]{dLo, dHi};
    }

    /** 竖向参考线 + 三条横线（上 / 中 / 下）。 */
    private void grid(Canvas canvas, float left, float top, float width, float height,
                      int lines, boolean emphMid) {
        final Paint ln = r.ln;
        final float w = r.w;
        ln.setStyle(Paint.Style.STROKE);
        ln.setStrokeWidth(Math.max(1f, w * 0.0016f));
        ln.setColor(0x55FFFFFF);
        for (int i = 1; i <= lines; i++) {
            if (emphMid && lines % 2 == 1 && i == (lines + 1) / 2) continue;
            final float vx = left + width * i / (float) (lines + 1);
            canvas.drawLine(vx, top, vx, top + height, ln);
        }
        if (emphMid && lines % 2 == 1) {
            final float vx = left + width * ((lines + 1) / 2) / (float) (lines + 1);
            ln.setColor(0xCCFFFFFF);
            ln.setStrokeWidth(Math.max(2.0f, w * 0.0030f));
            canvas.drawLine(vx, top, vx, top + height, ln);
            ln.setStrokeWidth(Math.max(1f, w * 0.0016f));
        }
        ln.setColor(0x33FFFFFF);
        canvas.drawLine(left, top, left + width, top, ln);
        canvas.drawLine(left, top + height * 0.5f, left + width, top + height * 0.5f, ln);
        canvas.drawLine(left, top + height, left + width, top + height, ln);
    }

    /** 图左侧三档刻度：区间最大 / 中值 / 最小。 */
    private void range(Canvas canvas, float dMin, float dMax, float left, float top, float height) {
        if (dMax <= dMin) return;
        final Paint tx = r.txt;
        final float w = r.w;
        tx.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
        tx.setTextSize(w * 0.0140f);
        tx.setColor(0xD9FFFFFF);
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
        tx.setTextAlign(Paint.Align.RIGHT);
        final float x = left - w * 0.005f;
        canvas.drawText(Txt.miniPrice(dMax), x, top + w * 0.0055f, tx);
        canvas.drawText(Txt.miniPrice((dMax + dMin) * 0.5f), x, top + height * 0.5f + w * 0.0055f, tx);
        canvas.drawText(Txt.miniPrice(dMin), x, top + height - w * 0.0015f, tx);
        tx.setTextAlign(Paint.Align.LEFT);
        tx.setColor(0xC8FFFFFF);
    }

    /** 迷你日K（最近 maxN 根）。 */
    void candles(Canvas canvas, List<StockApi.Bar> bars, float x, float top,
                 float bwid, float bhgt, int maxN, float prevClose) {
        final float w = r.w;
        final Paint ln = r.ln, fl = r.fl;
        final int total = bars.size();
        final int n = Math.min(total, maxN);
        final int start = total - n;
        if (n < 2) return;
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = start; i < total; i++) {
            StockApi.Bar b = bars.get(i);
            if (b.l > 0f && b.l < min) min = b.l;
            if (b.h > max) max = b.h;
        }
        if (min >= max) return;
        final float dMin0 = min, dMax0 = max;
        final float[] er = ease(min, max);
        min = er[0];
        max = er[1];
        grid(canvas, x, top, bwid, bhgt, 7, false);
        final float step = bwid / n;
        final float cw = Math.max(1.5f, step * 0.62f);
        for (int i = 0; i < n; i++) {
            StockApi.Bar b = bars.get(start + i);
            final float cx = x + step * (i + 0.5f);
            final int col = b.c >= b.o ? UP_RED : DOWN_GREEN;
            final float yH = top + (max - b.h) / (max - min) * bhgt;
            final float yL = top + (max - b.l) / (max - min) * bhgt;
            final float yO = top + (max - b.o) / (max - min) * bhgt;
            final float yC = top + (max - b.c) / (max - min) * bhgt;
            ln.setStyle(Paint.Style.STROKE);
            ln.setStrokeWidth(Math.max(1f, w * 0.0014f));
            ln.setColor(withAlpha(col, 0.85f));
            canvas.drawLine(cx, yH, cx, yL, ln);
            fl.setStyle(Paint.Style.FILL);
            fl.setColor(withAlpha(col, 0.90f));
            float bt = Math.min(yO, yC);
            float bb = Math.max(yO, yC);
            if (bb - bt < 1.5f) bb = bt + 1.5f;
            canvas.drawRect(cx - cw * 0.5f, bt, cx + cw * 0.5f, bb, fl);
        }
        final float lc = bars.get(total - 1).c;
        if (lc > min && lc < max) {
            final float yl = top + (max - lc) / (max - min) * bhgt;
            ln.setStyle(Paint.Style.STROKE);
            ln.setStrokeWidth(Math.max(1.4f, w * 0.0020f));
            ln.setColor(0xC8FFD54F);
            for (float dx = x; dx < x + bwid; dx += w * 0.018f) {
                canvas.drawLine(dx, yl, Math.min(dx + w * 0.009f, x + bwid), yl, ln);
            }
        }
        range(canvas, dMin0, dMax0, x, top, bhgt);
    }

    /** 迷你五日线（15 分钟收盘连线 + 每日分隔细竖线）。 */
    void five(Canvas canvas, List<StockApi.Bar> bars, float x, float top,
              float bwid, float bhgt, float prevClose) {
        final int n = bars.size();
        if (n < 2) return;
        final float w = r.w;
        final Paint ln = r.ln;
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            final float v = bars.get(i).c;
            if (v < min) min = v;
            if (v > max) max = v;
        }
        if (min >= max) return;
        final float dMin0 = min, dMax0 = max;
        final float[] er = ease(min, max);
        min = er[0];
        max = er[1];
        final int col = bars.get(n - 1).c >= bars.get(0).c ? UP_RED : DOWN_GREEN;
        final int[] totBox = new int[1];
        final int[] slot5 = Kline.buildFiveSlots(bars, totBox);
        final float denom = Math.max(1f, totBox[0] - 1f);
        r.cpath.reset();
        boolean started = false;
        for (int i = 0; i < n; i++) {
            if (slot5[i] < 0) continue;
            final float px = x + bwid * slot5[i] / denom;
            final float py = top + (max - bars.get(i).c) / (max - min) * bhgt;
            if (!started) {
                r.cpath.moveTo(px, py);
                started = true;
            } else {
                r.cpath.lineTo(px, py);
            }
        }
        ln.setStyle(Paint.Style.STROKE);
        ln.setStrokeJoin(Paint.Join.ROUND);
        ln.setStrokeWidth(Math.max(1.2f, w * 0.0026f));
        ln.setColor(withAlpha(col, 0.90f));
        canvas.drawPath(r.cpath, ln);
        final int days5 = Math.max(1, totBox[0] / Kline.FIVE_SLOT);
        ln.setStrokeWidth(Math.max(1.0f, w * 0.0016f));
        ln.setColor(0x55FFFFFF);
        for (int k = 0; k < days5; k++) {
            final float vx = x + bwid * (k * Kline.FIVE_SLOT + Kline.FIVE_SLOT * 0.5f) / denom;
            canvas.drawLine(vx, top, vx, top + bhgt, ln);
        }
        ln.setStrokeWidth(Math.max(1.1f, w * 0.0018f));
        ln.setColor(0x8CFFFFFF);
        for (int k = 1; k < days5; k++) {
            final float vx = x + bwid * (k * Kline.FIVE_SLOT) / denom;
            canvas.drawLine(vx, top, vx, top + bhgt, ln);
        }
        final float lc5 = bars.get(n - 1).c;
        if (lc5 > min && lc5 < max) {
            final float yl = top + (max - lc5) / (max - min) * bhgt;
            ln.setStyle(Paint.Style.STROKE);
            ln.setStrokeWidth(Math.max(1.4f, w * 0.0020f));
            ln.setColor(0xC8FFD54F);
            for (float dx = x; dx < x + bwid; dx += w * 0.018f) {
                canvas.drawLine(dx, yl, Math.min(dx + w * 0.009f, x + bwid), yl, ln);
            }
        }
        range(canvas, dMin0, dMax0, x, top, bhgt);
    }

    /** 迷你分时线（240 槽固定时间轴：当天没走完时右侧留空，不拉伸）。 */
    void spark(Canvas canvas, float[] vals, int color,
               float left, float top, float width, float height, float prevClose) {
        if (vals == null || vals.length < 2) return;
        final float w = r.w;
        final Paint ln = r.ln;
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < vals.length; i++) {
            final float v = vals[i];
            if (v <= 0f) continue;
            if (v < min) min = v;
            if (v > max) max = v;
        }
        if (min >= max) return;
        final float dMin0 = min, dMax0 = max;
        final float[] er = ease(min, max);
        min = er[0];
        max = er[1];
        grid(canvas, left, top, width, height, 7, true);
        final float span = max - min;
        final int n = vals.length;
        final Path p = r.cpath;
        p.reset();
        final float slots = 240f;
        for (int i = 0; i < n; i++) {
            final float x = left + width * Math.min(1f, i / slots);
            final float y = top + height - (vals[i] - min) / span * height;
            if (i == 0) p.moveTo(x, y);
            else p.lineTo(x, y);
        }
        if (prevClose > 0f && prevClose > min && prevClose < max) {
            final float y0 = top + height - (prevClose - min) / span * height;
            ln.setStrokeWidth(Math.max(1.3f, w * 0.0020f));
            ln.setColor(0xB3FFFFFF);
            for (float dx = left; dx < left + width; dx += w * 0.014f) {
                canvas.drawLine(dx, y0, Math.min(dx + w * 0.007f, left + width), y0, ln);
            }
        }
        ln.setStyle(Paint.Style.STROKE);
        ln.setStrokeJoin(Paint.Join.ROUND);
        ln.setStrokeCap(Paint.Cap.ROUND);
        ln.setStrokeWidth(Math.max(1.5f, w * 0.0024f));
        ln.setColor(color);
        canvas.drawPath(p, ln);
        final float lastVal = vals[n - 1];
        if (lastVal > 0f) {
            final float yl = top + height - (lastVal - min) / span * height;
            ln.setStrokeWidth(Math.max(1.4f, w * 0.0020f));
            ln.setColor(0xC8FFD54F);
            for (float dx = left; dx < left + width; dx += w * 0.018f) {
                canvas.drawLine(dx, yl, Math.min(dx + w * 0.009f, left + width), yl, ln);
            }
        }
        range(canvas, dMin0, dMax0, left, top, height);
    }

    /** 让调用方在画第 i 行前声明行号（纵轴缓动按行记）。 */
    void beginRow(int i) {
        curRow = i;
    }
}
