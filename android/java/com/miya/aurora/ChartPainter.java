package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import java.util.List;

import static com.miya.aurora.AuroraPalette.DOWN_GREEN;
import static com.miya.aurora.AuroraPalette.UP_RED;
import static com.miya.aurora.AuroraPalette.withAlpha;
import static com.miya.aurora.Txt.F0;
import static com.miya.aurora.Txt.F2;
import static com.miya.aurora.Txt.pct2;
import static com.miya.aurora.Txt.shortDay;

/**
 * 主图绘制模块：分时 / 五日 / 日K / 周K 四种画法，全部在给定的绘图盒子里画
 * （不再读固定的屏高比例，所以同一个图可以放在任意版位上）。
 * 标题（上证 价格 涨跌%）归 BlockHeadline，这里只画图。
 */
final class ChartPainter {

    private final AuroraRenderer r;

    ChartPainter(AuroraRenderer r) {
        this.r = r;
    }

    boolean hasMinute() {
        return !r.preopenStale && r.trend != null && r.trend.length > 1;
    }

    boolean hasFive() {
        return r.fiveBars != null && r.fiveBars.size() > 1;
    }

    boolean hasCandles(boolean weekly) {
        final List<StockApi.Bar> bars = weekly
                ? (r.weekLive != null ? r.weekLive : r.weekBars)
                : (r.dayLive != null ? r.dayLive : r.dayBars);
        return bars != null && bars.size() > 1;
    }

    /** 按当前 chartMode 画图。 */
    void draw(Canvas canvas, Box box) {
        ChartKind.of(r.chartMode).draw(this, canvas, box);
    }

    /** 数据还没到时的占位说明。 */
    void placeholder(Canvas canvas, Box box) {
        final boolean wait = ChartKind.of(r.chartMode) == ChartKind.MINUTE && r.preopenStale;
        final Paint p = r.txt;
        Txt.shadow(p, r.sceneActive(), r.w, r.sceneShadowCol);
        p.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(r.w * 0.030f);
        p.setColor(0x99FFFFFF);
        canvas.drawText(wait ? "等待今日分时数据…" : "加载中…",
                box.centerX(), box.centerY() - r.w * 0.004f, p);
        p.setTextAlign(Paint.Align.LEFT);
    }

    /** 绘图区：留出底部的横轴标签带与左侧价格刻度列。 */
    private Box plot(Box box) {
        return new Box(box.left + r.w * 0.053f, box.top + r.w * 0.014f,
                box.left + (box.width() - r.w * 0.045f), box.bottom - r.w * 0.044f);
    }

    /** 三条横向网格 + 左侧价格刻度（max / mid / min）。 */
    private void priceGrid(Canvas canvas, float xL, float xR, float yTop, float yBot,
                           float max, float min) {
        final Paint ln = r.ln;
        final Paint tx = r.txt;
        final float w = r.w;
        ln.setStyle(Paint.Style.STROKE);
        ln.setStrokeWidth(Math.max(1f, w * 0.0016f));
        ln.setColor(0x26FFFFFF);
        final float[] tickY = {yTop, (yTop + yBot) * 0.5f, yBot};
        final float[] tickV = {max, (max + min) * 0.5f, min};
        for (int i = 0; i < 3; i++) canvas.drawLine(xL, tickY[i], xR, tickY[i], ln);
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tx.setTextSize(w * 0.0200f);
        tx.setColor(0xC8FFFFFF);
        tx.setShadowLayer(Math.max(2f, w * 0.004f), 0f, 0f, 0xCC000000);
        tx.setTextAlign(Paint.Align.LEFT);
        for (int i = 0; i < 3; i++) {
            canvas.drawText(F0.f(tickV[i]), w * 0.048f, tickY[i] + w * 0.0048f, tx);
        }
        tx.setTextAlign(Paint.Align.LEFT);
    }

    /** 最新价水平虚线（黄）。 */
    private void lastDash(Canvas canvas, float xL, float xR, float y, float w) {
        final Paint ln = r.ln;
        ln.setStyle(Paint.Style.STROKE);
        ln.setStrokeWidth(Math.max(1.8f, w * 0.0028f));
        ln.setColor(0xE6FFD54F);
        for (float x = xL; x < xR; x += w * 0.024f) {
            canvas.drawLine(x, y, Math.min(x + w * 0.012f, xR), y, ln);
        }
    }

    // ------------------------------------------------------------ 分时

    void drawMinute(Canvas canvas, Box box) {
        final float[] t = r.trend;
        if (!hasMinute()) return;
        final float w = r.w;
        final Paint ln = r.ln, fl = r.fl, tx = r.txt;
        final float wd = r.w;
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < t.length; i++) {
            final float v = t[i];
            if (v <= 0f) continue;
            if (v < min) min = v;
            if (v > max) max = v;
        }
        if (min >= max) return;
        if (max - min < 0.5f) {
            max += 0.5f;
            min -= 0.5f;
        }
        final float pad = (max - min) * 0.12f;
        min -= pad;
        max += pad;
        final float span = max - min;

        final Box g = plot(box);
        final float yTop = g.top, yBot = g.bottom;
        final float xL = g.left, xR = g.right;
        final float plotW = xR - xL;
        final int col = r.trendPct >= 0f ? UP_RED : DOWN_GREEN;
        final int n = t.length;
        final float slots = 240f;   // 09:30..11:30 (121) + 13:00..15:00 (120)

        priceGrid(canvas, xL, xR, yTop, yBot, max, min);

        // ---- 每 30 分钟一条竖线：10:00 … 14:30 ----
        ln.setStrokeWidth(Math.max(1f, w * 0.0016f));
        for (int slot = 30; slot < 240; slot += 30) {
            if (slot == 120) continue;
            final float vx = xL + plotW * slot / slots;
            ln.setColor(0x40FFFFFF);
            canvas.drawLine(vx, yTop, vx, yBot, ln);
        }
        // 11:30 / 13:00 午间分隔线：格外粗、更亮
        {
            final float vmid = xL + plotW * 120f / slots;
            ln.setColor(0xE6FFFFFF);
            ln.setStrokeWidth(Math.max(3.0f, w * 0.0050f));
            canvas.drawLine(vmid, yTop, vmid, yBot, ln);
            ln.setStrokeWidth(Math.max(1f, w * 0.0016f));
        }

        // ---- 昨收虚线参考（优先实时报价里的昨收）----
        {
            float prev = -1f;
            if (r.indexLive != null && r.indexLive.prevClose > 0d) prev = (float) r.indexLive.prevClose;
            else if (r.trendPct > -99f) prev = t[n - 1] / (1f + r.trendPct / 100f);
            if (prev > min && prev < max) {
                final float py = yBot - (prev - min) / span * (yBot - yTop);
                ln.setStrokeWidth(Math.max(2.2f, w * 0.0032f));
                ln.setColor(0xCCFFFFFF);
                final float dash = w * 0.014f;
                for (float x = xL; x < xR; x += dash * 2f) {
                    canvas.drawLine(x, py, Math.min(x + dash, xR), py, ln);
                }
            }
        }

        // ---- 最新价虚线 ----
        final float lastV = t[n - 1];
        if (lastV > 0f) {
            lastDash(canvas, xL, xR, yBot - (lastV - min) / span * (yBot - yTop), w);
        }

        // ---- 面积 + 折线 ----
        final float ax = g.left, aw = 0f;
        r.cpath.reset();
        r.carea.reset();
        float lastX = 0f, lastY = yBot;
        for (int i = 0; i < n; i++) {
            final float x = xL + plotW * Math.min(1f, i / slots);
            final float y = yBot - (t[i] - min) / span * (yBot - yTop);
            if (i == 0) {
                r.cpath.moveTo(x, y);
                r.carea.moveTo(x, yBot);
                r.carea.lineTo(x, y);
            } else {
                r.cpath.lineTo(x, y);
                r.carea.lineTo(x, y);
            }
            lastX = x;
            lastY = y;
        }
        r.carea.lineTo(lastX, yBot);
        r.carea.close();

        fl.setStyle(Paint.Style.FILL);
        fl.setColor(withAlpha(col, 0.16f));
        canvas.drawPath(r.carea, fl);

        ln.setStrokeJoin(Paint.Join.ROUND);
        ln.setStrokeCap(Paint.Cap.ROUND);
        ln.setStrokeWidth(Math.max(1.8f, w * 0.0062f));
        ln.setColor(0x66000000);
        canvas.drawPath(r.cpath, ln);
        ln.setStrokeWidth(Math.max(1.4f, w * 0.0044f));
        ln.setColor(withAlpha(col, 0.30f));
        canvas.drawPath(r.cpath, ln);
        ln.setStrokeWidth(Math.max(0.9f, w * 0.0023f));
        ln.setColor(withAlpha(col, 0.98f));
        canvas.drawPath(r.cpath, ln);

        fl.setColor(withAlpha(col, 0.32f));
        canvas.drawCircle(lastX, lastY, w * 0.018f, fl);
        fl.setColor(withAlpha(col, 0.98f));
        canvas.drawCircle(lastX, lastY, w * 0.008f, fl);

        // ---- 横轴标签 ----
        Txt.shadow(tx, r.sceneActive(), wd, r.sceneShadowCol);
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tx.setTextSize(w * 0.026f);
        tx.setColor(0xD9FFFFFF);
        final float ty = yBot + w * 0.026f;
        tx.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("09:30", xL, ty, tx);
        tx.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("11:30/13:00", (xL + xR) * 0.5f, ty, tx);
        tx.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("15:00", xR, ty, tx);
        tx.setTextSize(w * 0.0215f);
        tx.setColor(0x99FFFFFF);
        tx.setTextAlign(Paint.Align.CENTER);
        final String[] tickLabels = {"10:00", "10:30", "11:00", null, "13:30", "14:00", "14:30"};
        for (int i = 0; i < tickLabels.length; i++) {
            if (tickLabels[i] == null) continue;
            canvas.drawText(tickLabels[i], xL + plotW * (i + 1) * 30f / slots, ty, tx);
        }
        tx.setTextAlign(Paint.Align.LEFT);
        Txt.shadow(tx, r.sceneActive(), wd, r.sceneShadowCol);
    }

    // ------------------------------------------------------------ 五日

    void drawFive(Canvas canvas, Box box) {
        final List<StockApi.Bar> bars = r.fiveBars;
        if (!hasFive()) return;
        final float w = r.w;
        final Paint ln = r.ln, fl = r.fl, tx = r.txt;
        final int n = bars.size();
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            final float v = bars.get(i).c;
            if (v < min) min = v;
            if (v > max) max = v;
        }
        if (min >= max) return;
        final float pad = (max - min) * 0.12f;
        min -= pad;
        max += pad;
        final float span = max - min;

        final Box g = plot(box);
        final float yTop = g.top, yBot = g.bottom;
        final float xL = g.left, xR = g.right;
        final float plotW = xR - xL;

        priceGrid(canvas, xL, xR, yTop, yBot, max, min);
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);

        final int[] totBox5 = new int[1];
        final int[] slot5 = Kline.buildFiveSlots(bars, totBox5);
        final float denom5 = Math.max(1f, totBox5[0] - 1f);
        final int daysMain = Math.max(1, totBox5[0] / Kline.FIVE_SLOT);
        final List<Integer> starts = Kline.dayStarts(bars, slot5);

        final float lastFive = bars.get(n - 1).c;
        if (lastFive > min && lastFive < max) {
            lastDash(canvas, xL, xR, yBot - (lastFive - min) / span * (yBot - yTop), w);
        }

        // 每个交易日中间的午盘分割线（淡）——固定 48 槽，当天半天数据不会被压扁
        ln.setColor(0x55FFFFFF);
        ln.setStrokeWidth(Math.max(1.4f, w * 0.0020f));
        for (int k = 0; k < daysMain; k++) {
            final float vx = xL + plotW * (k * Kline.FIVE_SLOT + Kline.FIVE_SLOT * 0.5f) / denom5;
            canvas.drawLine(vx, yTop, vx, yBot, ln);
        }
        // 日期分隔竖线（比午盘线更明显）
        ln.setColor(0x8CFFFFFF);
        ln.setStrokeWidth(Math.max(2f, w * 0.0032f));
        for (int k = 1; k < daysMain; k++) {
            final float vx = xL + plotW * (k * Kline.FIVE_SLOT) / denom5;
            canvas.drawLine(vx, yTop, vx, yBot, ln);
        }
        ln.setStrokeWidth(Math.max(1f, w * 0.0016f));

        final int col = r.trendPct >= 0f ? UP_RED : DOWN_GREEN;
        r.cpath.reset();
        float lx = 0f, ly = 0f;
        boolean st5 = false;
        for (int i = 0; i < n; i++) {
            if (slot5[i] < 0) continue;
            final float x = xL + plotW * slot5[i] / denom5;
            final float y = yBot - (bars.get(i).c - min) / span * (yBot - yTop);
            if (!st5) {
                r.cpath.moveTo(x, y);
                st5 = true;
            } else {
                r.cpath.lineTo(x, y);
            }
            lx = x;
            ly = y;
        }
        ln.setStyle(Paint.Style.STROKE);
        ln.setStrokeJoin(Paint.Join.ROUND);
        ln.setStrokeCap(Paint.Cap.ROUND);
        ln.setStrokeWidth(Math.max(1.0f, w * 0.0022f));
        ln.setColor(withAlpha(col, 0.95f));
        canvas.drawPath(r.cpath, ln);
        fl.setStyle(Paint.Style.FILL);
        fl.setColor(withAlpha(col, 0.95f));
        canvas.drawCircle(lx, ly, w * 0.0050f, fl);

        tx.setTextSize(w * 0.024f);
        tx.setColor(0xCCFFFFFF);
        tx.setTextAlign(Paint.Align.CENTER);
        final float ty = yBot + w * 0.026f;
        for (int k = 0; k < starts.size(); k++) {
            final int st = starts.get(k);
            final float cx = xL + plotW * (slot5[st] + Kline.FIVE_SLOT * 0.5f) / denom5;
            canvas.drawText(shortDay(bars.get(st).day), cx, ty, tx);
        }
        tx.setTextAlign(Paint.Align.LEFT);
    }

    // ------------------------------------------------------------ 日K / 周K

    void drawCandles(Canvas canvas, Box box, boolean weekly) {
        final List<StockApi.Bar> bars = weekly
                ? (r.weekLive != null ? r.weekLive : r.weekBars)
                : (r.dayLive != null ? r.dayLive : r.dayBars);
        if (bars == null) return;
        final float w = r.w;
        final Paint ln = r.ln, fl = r.fl, tx = r.txt;
        final int total = bars.size();
        final int n = Math.min(total, 30);
        final int start = total - n;
        if (n < 2) return;
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = start; i < total; i++) {
            StockApi.Bar b = bars.get(i);
            if (b.l > 0f && b.l < min) min = b.l;
            if (b.h > max) max = b.h;
        }
        if (min >= max) return;
        final float pad = (max - min) * 0.08f;
        min -= pad;
        max += pad;
        final float span = max - min;

        final Box g = plot(box);
        final float yTop = g.top, yBot = g.bottom;
        final float xL = g.left, xR = g.right;
        final float plotW = xR - xL;

        priceGrid(canvas, xL, xR, yTop, yBot, max, min);
        // 竖向参考线（8 等分）
        ln.setColor(0x33FFFFFF);
        ln.setStrokeWidth(Math.max(1f, w * 0.0016f));
        for (int i = 1; i < 8; i++) {
            final float vx = xL + plotW * i / 8f;
            canvas.drawLine(vx, yTop, vx, yBot, ln);
        }

        final float lastClose = bars.get(total - 1).c;
        if (lastClose > min && lastClose < max) {
            lastDash(canvas, xL, xR, yBot - (lastClose - min) / span * (yBot - yTop), w);
        }
        final float step = plotW / n;
        final float bw = Math.max(2f, step * 0.64f);
        for (int i = 0; i < n; i++) {
            StockApi.Bar b = bars.get(start + i);
            final float cx = xL + step * (i + 0.5f);
            final int col = b.c >= b.o ? UP_RED : DOWN_GREEN;
            final float yH = yBot - (b.h - min) / span * (yBot - yTop);
            final float yL = yBot - (b.l - min) / span * (yBot - yTop);
            final float yO = yBot - (b.o - min) / span * (yBot - yTop);
            final float yC = yBot - (b.c - min) / span * (yBot - yTop);
            ln.setStrokeWidth(Math.max(1f, w * 0.0016f));
            ln.setColor(withAlpha(col, 0.90f));
            canvas.drawLine(cx, yH, cx, yL, ln);
            fl.setStyle(Paint.Style.FILL);
            fl.setColor(withAlpha(col, 0.95f));
            float bt = Math.min(yO, yC);
            float bb = Math.max(yO, yC);
            if (bb - bt < Math.max(1.5f, w * 0.002f)) bb = bt + Math.max(1.5f, w * 0.002f);
            canvas.drawRect(cx - bw * 0.5f, bt, cx + bw * 0.5f, bb, fl);
        }

        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tx.setTextAlign(Paint.Align.LEFT);
        tx.setTextSize(w * 0.026f);
        tx.setColor(0xD9FFFFFF);
        final float ty = yBot + w * 0.026f;
        canvas.drawText(shortDay(bars.get(start).day), xL, ty, tx);
        tx.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(shortDay(bars.get(start + n / 2).day), (xL + xR) * 0.5f, ty, tx);
        tx.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(shortDay(bars.get(total - 1).day), xR, ty, tx);
        tx.setTextAlign(Paint.Align.LEFT);
    }
}
