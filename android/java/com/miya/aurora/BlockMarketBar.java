package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import java.util.Locale;

import static com.miya.aurora.Txt.amount;
import static com.miya.aurora.Txt.pct2;
import static com.miya.aurora.Txt.pctColor;

/**
 * 行情页 2（自选股页）顶部一行大盘概况：
 * 「上证 3876.51 +0.32% · 成交 5432亿 · 情绪 63%」，静态不翻页；情绪=上涨家数占比，颜色 7 档（冷绿热红）。
 */
final class BlockMarketBar implements Block {

    private final AuroraRenderer r;

    BlockMarketBar(AuroraRenderer r) {
        this.r = r;
    }

    @Override
    public void draw(Canvas canvas, Box box) {
        final float w = r.w;
        final Paint tx = r.txt;
        final float fs = w * 0.039f;      // 一行铺满 0.91w 能放下的最大字号（原 0.030）
        tx.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tx.setTextSize(fs);
        tx.setTextAlign(Paint.Align.LEFT);
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
        final Paint.FontMetrics fm = tx.getFontMetrics();
        final float base = box.centerY() - (fm.ascent + fm.descent) * 0.5f;

        final StockApi.Quote q = shanghai();
        if (q == null || q.price <= 0d) {
            tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            tx.setColor(0x99FFFFFF);
            canvas.drawText("上证 --   等待行情数据…", box.left, base, tx);
            return;
        }
        final int col = pctColor((float) q.pct);
        final String s1 = String.format(Locale.US, "上证 %.2f  ", q.price) + pct2(q.pct);
        tx.setColor(col);
        canvas.drawText(s1, box.left, base, tx);
        final float w1 = tx.measureText(s1);
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tx.setTextSize(w * 0.0338f);
        float x = box.left + w1;
        if (q.amount > 0d) {
            final String sa = "   成交 " + StockApi.fmtWanAmount(q.amount);
            tx.setColor(0xB3FFFFFF);
            canvas.drawText(sa, x, base, tx);
            x += tx.measureText(sa);
        }
        // 情绪热度：涨家数占全市场（涨+平+跌）的百分比，不写家数；颜色按 7 档
        if (r.brUp >= 0 && r.brUp + r.brFlat + r.brDown > 0) {
            final int heat = heatPct(r.brUp, r.brFlat, r.brDown);
            final String sh = "   情绪 " + heat + "%";
            tx.setColor(heatColor(heat));
            final float avail = box.right - x;
            if (tx.measureText(sh) > avail) Txt.fitted(tx, canvas, sh, x, base, w * 0.0338f, avail);
            else canvas.drawText(sh, x, base, tx);
        }
    }

    /** 情绪热度百分比 = 上涨家数 / (涨 + 平 + 跌) × 100（四舍五入取整）。 */
    static int heatPct(int up, int flat, int down) {
        final int all = up + flat + down;
        if (all <= 0) return 0;
        return (int) Math.round(up * 100.0 / all);
    }

    /** 7 档配色：越冷越绿、越热越红。分界 10 / 25 / 40 / 60 / 75 / 90。 */
    private static final int[] HEAT_COLORS = {
            0xFF0B8A55,   // 0: <10%   冰点（深绿）
            0xFF18D07F,   // 1: 10~25% 冷
            0xFF7FD9A8,   // 2: 25~40% 偏冷
            0xFFD7E2EC,   // 3: 40~60% 中性
            0xFFFF8A7A,   // 4: 60~75% 偏热
            0xFFFF5A63,   // 5: 75~90% 热
            0xFFFF2E3E    // 6: ≥90%   沸点（深红）
    };

    static int heatColor(int pct) {
        if (pct < 10) return HEAT_COLORS[0];
        if (pct < 25) return HEAT_COLORS[1];
        if (pct < 40) return HEAT_COLORS[2];
        if (pct < 60) return HEAT_COLORS[3];
        if (pct < 75) return HEAT_COLORS[4];
        if (pct < 90) return HEAT_COLORS[5];
        return HEAT_COLORS[6];
    }

    private StockApi.Quote shanghai() {
        if (r.indexLive != null && r.indexLive.price > 0d) return r.indexLive;
        final StockApi.Quote[] grid = r.indexGrid;
        if (grid == null) return null;
        for (int i = 0; i < grid.length; i++) {
            final StockApi.Quote q = grid[i];
            if (q == null) continue;
            final String c = q.code == null ? "" : q.code.toUpperCase(Locale.US);
            final String a = q.secid == null ? "" : q.secid.toLowerCase(Locale.US);
            if (c.endsWith("000001") || a.equals("sh000001") || a.equals("1.000001")) return q;
        }
        return null;
    }
}
