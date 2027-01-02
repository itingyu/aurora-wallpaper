package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import java.util.List;
import java.util.Locale;

import static com.miya.aurora.AuroraPalette.DOWN_GREEN;
import static com.miya.aurora.AuroraPalette.UP_RED;
import static com.miya.aurora.AuroraPalette.volRatioColor;
import static com.miya.aurora.AuroraPalette.withAlpha;
import static com.miya.aurora.Txt.F0;
import static com.miya.aurora.Txt.F1;
import static com.miya.aurora.Txt.F2;
import static com.miya.aurora.Txt.PCT_PLAIN;
import static com.miya.aurora.Txt.lots;
import static com.miya.aurora.Txt.pct2;

/**
 * 自选股「完整卡」：名称 / 代码+板块标签 / 现价 / 涨跌幅 / 迷你图 / 五档盘口 + 买卖盘比 / 内外盘 /
 * MA·RSI / 开高低昨·量比·换手 / 扩展指标 / 个股新闻行。
 *
 * 卡片纵向尺寸按卡片高度等比放大（s = 纵向缩放、fs = 字号缩放并封顶 1.35），
 * 所以同一套画法在 4 只（每张 0.318w）和 1 只（1.362w）时都能用。
 */
final class WatchCard {

    /** 五档盘口区宽度缩到原来的 0.8 倍，右沿仍贴 0.955w（原来 0.613w~0.955w 宽 0.342w → 0.2736w）。 */
    static final float BOOK_SCALE = 0.8f;
    static final float BOOK_X1 = 0.955f;
    static final float OLD_BOOK_X0 = 0.613f;
    static final float BOOK_X0 = BOOK_X1 - BOOK_SCALE * (BOOK_X1 - OLD_BOOK_X0);   // ≈0.6814w
    /** 盘口内部列位置（按原列比例换算到新宽度）。 */
    static float bookCol(float frac) { return BOOK_X0 + frac * (BOOK_X1 - BOOK_X0); }
    /** 迷你图右沿（就在盘口左边留 0.009w 的缝）。 */
    static float miniRight() { return BOOK_X0 - 0.009f; }

    private final AuroraRenderer r;

    WatchCard(AuroraRenderer r) {
        this.r = r;
    }

    /** 该卡的迷你图矩形（和 draw 用完全同一套公式，双击命中判断也走这里）。 */
    static Box miniRect(Box card, float w) {
        final float cardH = card.height();
        final float bandH = w * 0.034f;
        final float usable = cardH - bandH;
        final float s = Math.min(usable / (0.184f * w), 2.2f);
        final float fs = Math.max(0.86f, Math.min(1.35f, s));
        final float slack = Math.max(0f, usable - 0.184f * w * s);
        final float y0 = card.top + 0.036f * w * s + slack * 0.38f;
        final float extraTop = y0 + 0.136f * w * s - w * 0.023f * fs * 1.15f;
        final float newsTop = card.bottom - bandH;
        final float miniTop = card.top + w * 0.004f;
        final float miniBot = Math.min(extraTop - w * 0.006f, newsTop - w * 0.008f);
        final float miniH = Math.max(w * 0.112f * s, miniBot - miniTop);
        final float miniX = w * 0.352f;
        final float miniW = w * miniRight() - miniX;
        return new Box(miniX, miniTop, miniX + miniW, miniTop + miniH);
    }

    /** 买卖量比例条的上沿：夹在盘口最后一行和「开…」明细行之间（盘口行高按它反推）。 */
    private float bookRatioTop(float y0, float s, float fs) {
        final float w = r.w;
        final float infoY = y0 + 0.136f * w * s;
        return infoY - 0.0300f * w * fs * 0.78f - 0.006f * w - 0.0047f * w * s;
    }

    /** 画第 idx 只自选（idx 也是变价动效的槽位）。 */
    void draw(Canvas canvas, Box card, StockApi.Quote q, int idx) {
        if (q == null) return;
        // 整张卡裁在自己的 box 里：迷你图、盘口、新闻行都不许越出卡高（相邻卡不会互相压字）
        final int save = canvas.save();
        canvas.clipRect(card.left, card.top, card.right, card.bottom);
        final float w = r.w;
        final Paint tx = r.txt;
        final float cardH = card.height();
        // 个股新闻：卡底一条（高 0.034w，固定给，不按高度判断），内容用卡高减去这条的高度来排
        final float bandH = w * 0.034f;
        final float needW = 0.184f;                              // 正文自然高（w 倍数，k=1 基准）
        final boolean newsRow = true;
        final float usable = cardH - bandH;
        final float s = Math.min(usable / (needW * w), 2.2f);    // 纵向缩放
        final float fs = Math.max(0.86f, Math.min(1.35f, s));    // 字号缩放（封顶 1.35、下限 0.86）
        final float slack = Math.max(0f, usable - needW * w * s);
        final float y0 = card.top + 0.036f * w * s + slack * 0.38f;   // 名称基线
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);

        final int col = Txt.pctColor((float) q.pct);
        // ---- 名称 ----
        tx.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tx.setTextSize(w * 0.038f * fs);
        tx.setColor(0xEBFFFFFF);
        tx.setTextAlign(Paint.Align.LEFT);
        final float nameAvail = w * 0.205f - w * 0.045f - w * 0.010f;
        final float nameW = tx.measureText(q.name);
        if (nameW > nameAvail && nameW > 0f) tx.setTextSize(w * 0.038f * fs * nameAvail / nameW);
        canvas.drawText(q.name, w * 0.045f, y0, tx);
        // ---- 现价 ----
        tx.setColor(col);
        tx.setTextSize(w * 0.0405f * fs);
        roll(canvas, F2.f(q.price), r.wOldPrice[idx], idx, w * 0.205f, y0, w * 0.0405f * fs, col);
        // ---- 迷你图（几何统一走 miniRect；盘口缩 0.8 倍后 mini 右边顺势右延到 0.672w） ----
        final Box mr = miniRect(card, w);
        r.drawStockMini(canvas, q, idx, mr.left, mr.top, mr.width(), mr.height(), fs);
        // ---- 代码 + 板块标签 ----
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tx.setTextSize(w * 0.023f * fs);
        tx.setColor(0x99FFFFFF);
        tx.setTextAlign(Paint.Align.LEFT);
        final float codeY = y0 + 0.0375f * w * s;
        final String mc = Txt.mktCode(q.code);
        canvas.drawText(mc, w * 0.045f, codeY, tx);
        final String bd = Txt.boardTag(q.code);
        if (bd.length() > 0) {
            final float cw = tx.measureText(mc);
            float bs = w * 0.019f * fs;
            tx.setTextSize(bs);
            final float bx0 = w * 0.045f + cw + w * 0.008f;
            final float availB = w * 0.200f - bx0;
            final float bw = tx.measureText(bd);
            if (bw > availB && availB > 0f) {
                bs = bs * availB / bw;
                tx.setTextSize(bs);
            }
            tx.setColor(0x77FFFFFF);
            canvas.drawText(bd, bx0, codeY, tx);
        }
        // ---- 涨跌幅（现价正下方）----
        tx.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tx.setColor(col);
        tx.setTextSize(w * 0.0355f * fs);
        roll(canvas, pct2(q.pct), r.wOldPct[idx], idx, w * 0.205f, codeY, w * 0.0355f * fs, col);

        // ---- 右侧：五档盘口 + 买卖盘比例条（外盘/内盘、时间已挪到双击 mini 图的弹框里） ----
        orderBook(canvas, q, y0, s, fs);
        bookRatio(canvas, q, y0, s, fs);
        // ---- 左中：MA/RSI ----
        maLine(canvas, r.maOf(idx), q, y0, s, fs);
        // ---- 最下一行：开高低昨量比换手 + 振幅均价量额（原两行合并，字放大）----
        infoLine(canvas, q, y0, s, fs);
        // ---- 个股新闻：独立暗色带 + 放大字号，跟上面密密麻麻的明细区分开 ----
        if (newsRow) {
            final float bTop = card.bottom - bandH;
            if (r.news.isStockPressed(q.code)) {
                // 只有按下时才铺一层淡灰白反馈；平时不加任何底色/分隔线（背景暗纹已去掉）
                r.fl.setStyle(Paint.Style.FILL);
                r.fl.setColor(0x2A666C75);
                canvas.drawRoundRect(card.left, bTop, card.right, card.bottom, w * 0.008f, w * 0.008f, r.fl);
            }
            r.news.drawStockNewsLine(canvas, q, bTop + 0.0235f * w,
                    0.955f, 0.0250f * fs, 0.0285f * fs, 0.058f);   // 新闻字号收一号（时间/正文同时）
        }
        canvas.restoreToCount(save);
    }

    /** 价格/涨跌幅变价滚动（无斑无粒子）；无动画时就是普通 drawText。 */
    private void roll(Canvas canvas, String text, String oldText, int idx,
                      float x, float y, float fs, int col) {
        final Paint tx = r.txt;
        final boolean anim = oldText != null && r.lastT > 0f
                && r.lastT >= r.wAnimT[idx] && r.lastT < r.wAnimT[idx] + AuroraRenderer.WATCH_ANIM;
        if (!anim) {
            tx.setColor(col);
            canvas.drawText(text, x, y, tx);
            return;
        }
        final float p = Math.max(0f, Math.min(1f, (r.lastT - r.wAnimT[idx]) / AuroraRenderer.WATCH_ANIM));
        final float e = 1f - (1f - p) * (1f - p);
        final float shift = fs * 0.85f;
        final int d = r.wDir[idx] == 0 ? 1 : r.wDir[idx];
        tx.setColor(withAlpha(col, 0.98f * (1f - e)));
        canvas.drawText(oldText, x, y - d * shift * e, tx);
        tx.setColor(withAlpha(col, 0.98f * e));
        canvas.drawText(text, x, y + d * shift * (1f - e), tx);
        tx.setColor(col);
    }

    // ------------------------------------------------------------ 五档盘口

    private void orderBook(Canvas canvas, StockApi.Quote q, float y0, float s, float fs) {
        if (q == null || q.bidP == null || q.askP == null) return;
        final float w = r.w;
        final Paint tx = r.txt;
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        double maxP = 0d;
        for (int k = 0; k < 5; k++) {
            if (q.bidP != null && k < q.bidP.length && q.bidP[k] > maxP) maxP = q.bidP[k];
            if (q.askP != null && k < q.askP.length && q.askP[k] > maxP) maxP = q.askP[k];
        }
        tx.setTextSize(w * (maxP >= 1000d ? 0.0152f : 0.0170f) * fs);   // 盘口字号单独放大（宽列仍按 0.8 倍排）
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
        // 行高顶到「开…」明细行上沿：5 行铺满盘口区（原来只占上半截，下面空一大块）
        final float barTop = bookRatioTop(y0, s, fs);
        final float first = y0 - 0.024f * w * s;
        final float pitch = Math.max(0.023f * w * s, (barTop - 0.005f * w - first) / 4f);
        double maxV = 0d;
        for (int k = 0; k < 5; k++) {
            if (q.bidV != null && k < q.bidV.length && q.bidV[k] > maxV) maxV = q.bidV[k];
            if (q.askV != null && k < q.askV.length && q.askV[k] > maxV) maxV = q.askV[k];
        }
        final float l1 = w * bookCol(0f), v1 = w * bookCol(0.4825f);
        final float l2 = w * bookCol(0.5468f), v2 = w * bookCol(1f);
        // 价列紧挨标签（0.003w 小缝），不再右对齐留出大空档
        final float labW = tx.measureText("买1");
        final float p1 = l1 + labW + w * 0.003f;
        final float p2 = l2 + labW + w * 0.003f;
        for (int k = 0; k < 5; k++) {
            final float by = first + k * pitch;
            bookRow(canvas, "买" + (k + 1), q.bidP, q.bidV, k, by, l1, p1, v1, UP_RED, maxV);
            bookRow(canvas, "卖" + (k + 1), q.askP, q.askV, k, by, l2, p2, v2, DOWN_GREEN, maxV);
        }
        tx.setTextAlign(Paint.Align.LEFT);
    }

    private void bookRow(Canvas canvas, String tag, double[] p, double[] v, int k, float by,
                         float labelX, float priceRightX, float volRightX, int color, double maxV) {
        final Paint tx = r.txt;
        final float w = r.w;
        tx.setTextAlign(Paint.Align.LEFT);
        tx.setColor(0xFF8C99A8);
        canvas.drawText(tag, labelX, by, tx);
        tx.setTextAlign(Paint.Align.LEFT);
        if (p != null && k < p.length && p[k] > 0) {
            final double vv = (v != null && k < v.length) ? v[k] : 0d;
            if (maxV > 0d && vv > 0d) {
                final float bw = (float) (w * 0.050f * BOOK_SCALE * vv / maxV);
                r.fl.setStyle(Paint.Style.FILL);
                r.fl.setColor(withAlpha(color, 0.28f));
                canvas.drawRect(volRightX - bw - w * 0.004f, by - w * 0.0074f,
                        volRightX + w * 0.004f, by + w * 0.0026f, r.fl);
            }
            tx.setColor(withAlpha(color, 0.92f));
            canvas.drawText(F2.f(p[k]), priceRightX, by, tx);
            tx.setColor(0x99FFFFFF);
            tx.setTextAlign(Paint.Align.RIGHT);          // 量列仍右对齐，别越到卖盘标签上
            canvas.drawText(F0.f(vv), volRightX, by, tx);
            tx.setTextAlign(Paint.Align.LEFT);
        } else {
            tx.setColor(0x5AFFFFFF);
            canvas.drawText("--", priceRightX, by, tx);
        }
        tx.setTextAlign(Paint.Align.LEFT);
    }

    /** 买卖盘比例细条（买 5 档量 : 卖 5 档量）。 */
    private void bookRatio(Canvas canvas, StockApi.Quote q, float y0, float s, float fs) {
        if (q == null || q.bidV == null || q.askV == null) return;
        final float w = r.w;
        double buy = 0d, sell = 0d;
        for (int k = 0; k < 5; k++) {
            if (k < q.bidV.length) buy += q.bidV[k];
            if (k < q.askV.length) sell += q.askV[k];
        }
        if (buy + sell <= 0d) return;
        final float x0 = w * BOOK_X0, x1 = w * BOOK_X1;
        final float barH = 0.0047f * w * s;
        final float top = bookRatioTop(y0, s, fs);
        final float red = (float) ((x1 - x0) * buy / (buy + sell));
        r.fl.setStyle(Paint.Style.FILL);
        r.fl.setColor(withAlpha(UP_RED, 0.85f));
        canvas.drawRect(x0, top, x0 + red, top + barH, r.fl);
        r.fl.setColor(withAlpha(DOWN_GREEN, 0.85f));
        canvas.drawRect(x0 + red, top, x1, top + barH, r.fl);
    }

    // ------------------------------------------------------------ MA / RSI / 扩展指标

    private void maLine(Canvas canvas, float[] ma, StockApi.Quote q, float y0, float s, float fs) {
        if (ma == null) return;
        final float w = r.w;
        final Paint tx = r.txt;
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
        tx.setTextAlign(Paint.Align.LEFT);
        tx.setTextSize(w * 0.0220f * fs);
        // 两行下移挨近「开」那一行：以 infoLine 基线为基准往上排
        final float rowGap = 0.0310f * w * fs;
        final float infoY = y0 + 0.136f * w * s;
        final float sy = infoY - rowGap * 2.12f;
        final float gap = w * 0.008f, lgap = w * 0.0025f;
        float px = w * 0.045f;
        if (ma.length >= 3 && (ma[0] > 0f || ma[1] > 0f || ma[2] > 0f)) {
            // 行首一个「MA」，后面只按顺序写 5 / 20 / 60 的价格（不再逐项写 MA5/MA20/MA60）
            tx.setColor(0xFF7C8794);
            canvas.drawText("MA", px, sy, tx);
            px += tx.measureText("MA") + lgap;
            for (int k = 0; k < 3; k++) {
                final String v = ma[k] > 0f ? F2.f(ma[k]) : "--";
                int mc = 0xC8FFFFFF;
                if (k == 0 && ma[0] > 0f && ma[1] > 0f) mc = ma[0] >= ma[1] ? UP_RED : DOWN_GREEN;
                else if (k == 1 && ma[1] > 0f && ma[2] > 0f) mc = ma[1] >= ma[2] ? UP_RED : DOWN_GREEN;
                else if (k == 2 && ma[2] > 0f && q != null && q.price > 0d) mc = q.price >= ma[2] ? UP_RED : DOWN_GREEN;
                tx.setColor(mc);
                canvas.drawText(v, px, sy, tx);
                px += tx.measureText(v) + gap;
            }
        }
        if (ma.length >= 6) {
            final float ry = sy + rowGap;
            float rx = w * 0.045f;
            tx.setColor(0xFF7C8794);
            canvas.drawText("RSI", rx, ry, tx);
            rx += tx.measureText("RSI") + lgap;
            for (int k = 0; k < 3; k++) {
                // RSI 同理：只写 6 / 12 / 24 的数值
                final float rv = ma[3 + k];
                final String v = rv > 0f ? F0.f(rv) : "--";
                int vc = 0xC8FFFFFF;
                if (rv >= 70f) vc = UP_RED;
                else if (rv > 0f && rv <= 30f) vc = DOWN_GREEN;
                else if (rv >= 50f) vc = 0xFFFFB74D;
                else if (rv > 0f) vc = 0xFF6FB8FF;
                tx.setColor(vc);
                canvas.drawText(v, rx, ry, tx);
                rx += tx.measureText(v) + gap;
            }
            if (ma[3] >= 70f) {
                tx.setColor(withAlpha(UP_RED, 0.95f));
                canvas.drawText("超买", rx, ry, tx);
                rx += tx.measureText("超买") + gap;
            } else if (ma[3] > 0f && ma[3] <= 30f) {
                tx.setColor(withAlpha(DOWN_GREEN, 0.95f));
                canvas.drawText("超卖", rx, ry, tx);
                rx += tx.measureText("超卖") + gap;
            }
            if (ma[0] > 0f && ma[1] > 0f && ma[2] > 0f) {
                String tag;
                int tc = 0xFF7C8794;
                if (ma[0] > ma[1] && ma[1] > ma[2]) {
                    tag = "多头";
                    tc = withAlpha(UP_RED, 0.95f);
                } else if (ma[0] < ma[1] && ma[1] < ma[2]) {
                    tag = "空头";
                    tc = withAlpha(DOWN_GREEN, 0.95f);
                } else {
                    tag = "交织";
                }
                tx.setColor(tc);
                canvas.drawText(tag, rx, ry, tx);
            }
        }
    }

    /** 扩展指标行：振幅 / 均价 / 量 / 额（流通/总市值/市盈/市净挪到双击 mini 的弹框里）。 */
    /**
     * 最下一行：开 / 高 / 低 / 昨 / 量比 / 换手 + 振幅 / 均价 / 量 / 额。
     * 原来「开…」和「振幅…」两行并成一行，用满 0.045w~0.955w 整行宽度，字号尽量大（放不下才缩）。
     */
    private void infoLine(Canvas canvas, StockApi.Quote q, float y0, float s, float fs) {
        if (q == null) return;
        final float w = r.w;
        final Paint tx = r.txt;
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
        tx.setTextAlign(Paint.Align.LEFT);
        final float eps = Math.max(0.005f, (float) q.prevClose * 0.00002f);
        // 量 / 额 / 换手 都移到了双击 mini 图的弹框里，这里只留 7 项 → 字号顶到跟个股新闻一样大
        final String[] lb = {"昨", "开", "高", "低", "均", "振幅", "量比"};
        final String[] vl = new String[7];
        vl[0] = q.prevClose > 0 ? F2.f(q.prevClose) : "--";
        vl[1] = q.open > 0 ? F2.f(q.open) : "--";
        vl[2] = q.high > 0 ? F2.f(q.high) : "--";
        vl[3] = q.low > 0 ? F2.f(q.low) : "--";
        vl[4] = q.avgPrice > 0 ? F2.f(q.avgPrice) : "--";
        vl[5] = PCT_PLAIN.f(q.amplitude);
        vl[6] = q.volRatio > 0 ? F2.f(q.volRatio) : "--";
        final float x0 = w * 0.045f, avail = w * 0.955f - x0;
        final float gap = w * 0.0055f, lgap = w * 0.0015f;   // 间距压紧，把整行字号顶到上限
        float size = w * 0.0300f * fs;                      // 与个股新闻行同字号（放不下才缩）
        tx.setTextSize(size);
        float need = 0f;
        for (int k = 0; k < lb.length; k++) {
            need += tx.measureText(lb[k]) + lgap + tx.measureText(vl[k]) + gap;
        }
        if (need > avail && need > 0f) {
            size = size * avail / need;
            tx.setTextSize(size);
        }
        final float sy = y0 + 0.136f * w * s;
        float px = x0;
        for (int k = 0; k < lb.length; k++) {
            tx.setColor(0xFF7C8794);
            canvas.drawText(lb[k], px, sy, tx);
            px += tx.measureText(lb[k]) + lgap;
            int c = 0xC8FFFFFF;
            // 昨/开/高/低/均 都跟昨收比（红上绿下），振幅中性，量比按量能档位
            if (k >= 1 && k <= 4 && q.prevClose > 0) {
                final double v = k == 1 ? q.open : (k == 2 ? q.high : (k == 3 ? q.low : q.avgPrice));
                if (v > q.prevClose + eps) c = withAlpha(UP_RED, 0.95f);
                else if (v < q.prevClose - eps) c = withAlpha(DOWN_GREEN, 0.95f);
            } else if (k == 6) {
                c = volRatioColor((float) q.volRatio);
            }
            tx.setColor(c);
            canvas.drawText(vl[k], px, sy, tx);
            px += tx.measureText(vl[k]) + gap;
        }
    }
}
