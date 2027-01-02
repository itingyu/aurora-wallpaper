package com.miya.aurora;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 榜单横式条形对比图：一行一条，上下两行文字。
 * 主行：序号 / 名称 / 条形（长度 = |涨跌幅| ÷ 榜内最大 |涨跌幅|）/ 涨幅；
 * 副行：家数 · 均价 · 领涨股（名称 + 涨幅 + 现价）。
 * 条形与涨幅同色：红涨 / 绿跌 / 灰平（±0.005% 内算平，平盘画一小段灰条不至于消失）。
 */
final class BoardRankView extends View {

    private final float dp;
    private final Paint barP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint txtP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgP = new Paint();
    private final RectF rect = new RectF();
    private List<StockApi.Sector> data = new ArrayList<StockApi.Sector>();

    BoardRankView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        txtP.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        txtP.setTextAlign(Paint.Align.LEFT);
        bgP.setColor(0x0DFFFFFF);
        setBackgroundColor(0x00000000);
    }

    void setData(List<StockApi.Sector> list) {
        data = list == null ? new ArrayList<StockApi.Sector>() : list;
        requestLayout();
        invalidate();
    }

    private float rowH() {
        return 27.5f * dp;
    }

    private float nameSize() {
        return 11.0f * dp;
    }

    private float numSize() {
        return 10.5f * dp;
    }

    private float subSize() {
        return 8.8f * dp;
    }

    private float barH() {
        return 6.0f * dp;
    }

    private float padY() {
        return 2f * dp;
    }

    /** 当前数据画出来要多高（弹框据此决定滚动区高度，不用等一次 layout）。 */
    int contentHeight() {
        return Math.round(padY() * 2f + Math.max(1, data.size()) * rowH());
    }

    /** 把一段文字在 cy 处垂直居中所需的基线。 */
    private static float baselineAt(Paint p, float cy) {
        final Paint.FontMetrics fm = p.getFontMetrics();
        return cy - (fm.ascent + fm.descent) / 2f;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        final int w = MeasureSpec.getSize(wSpec);
        setMeasuredDimension(w, Math.max(1, contentHeight()));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int n = data.size();
        if (n == 0) return;
        final float W = getWidth();
        final float H = rowH();
        // 序号列：三位数（榜单可能到 172 条）时加宽，右对齐贴 nameX，绝不压到名称/条形
        final boolean wide = n > 99;
        final float rankRight = (wide ? 0.066f : 0.050f) * W;
        final float rankW = rankRight - 0.008f * W;
        final float nameX = (wide ? 0.080f : 0.062f) * W;
        final float nameW = (wide ? 0.236f : 0.255f) * W;
        final float barX = 0.330f * W;
        final float barMax = 0.495f * W;
        final float pctRight = W - 0.008f * W;
        final float pctW = pctRight - (barX + barMax) - 0.012f * W;

        float maxAbs = 0f;
        for (int i = 0; i < n; i++) {
            final StockApi.Sector s = data.get(i);
            if (s != null) maxAbs = Math.max(maxAbs, Math.abs(s.pct));
        }
        if (maxAbs < 0.005f) maxAbs = 1f;

        final String[] parts = new String[4];
        final int[] colors = new int[4];

        float y = padY();
        for (int i = 0; i < n; i++) {
            final StockApi.Sector s = data.get(i);
            if (s == null) {
                y += H;
                continue;
            }
            final float cy = y + 11.0f * dp;               // 主行中心
            final float subBase = y + 24.0f * dp;          // 副行基线

            // 隔行浅底，长列表不串行
            if ((i & 1) == 1) {
                rect.set(0f, y, W, y + H);
                canvas.drawRect(rect, bgP);
            }

            final float v = s.pct;
            final int col = Txt.pctColor(v);

            // 序号：右对齐 + 超宽自动缩字号
            final String rankTxt = String.valueOf(i + 1);
            float rs = numSize();
            txtP.setTextSize(rs);
            while (rs > 6.5f * dp && txtP.measureText(rankTxt) > rankW) {
                rs *= 0.94f;
                txtP.setTextSize(rs);
            }
            txtP.setColor(0xFF7E8FA3);
            txtP.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(rankTxt, rankRight, baselineAt(txtP, cy), txtP);
            txtP.setTextAlign(Paint.Align.LEFT);

            // 名称（超宽自动缩字号）
            final String nm = s.name == null ? "" : s.name;
            float ns = nameSize();
            txtP.setTextSize(ns);
            while (ns > 6.5f * dp && txtP.measureText(nm) > nameW) {
                ns *= 0.94f;
                txtP.setTextSize(ns);
            }
            txtP.setColor(0xFFE4EDF7);
            canvas.drawText(nm, nameX, baselineAt(txtP, cy), txtP);

            // 条形：长度按 |涨幅| / maxAbs 归一
            barP.setColor(col);
            float len = Math.abs(v) / maxAbs * barMax;
            if (len < 2f * dp) len = 2f * dp;
            rect.set(barX, cy - barH() / 2f, barX + len, cy + barH() / 2f);
            canvas.drawRoundRect(rect, barH() * 0.32f, barH() * 0.32f, barP);

            // 涨幅数字：右对齐，颜色同步
            final String pctTxt = Txt.pct2(v);
            float ps = numSize();
            txtP.setTextSize(ps);
            while (ps > 6.5f * dp && txtP.measureText(pctTxt) > pctW) {
                ps *= 0.94f;
                txtP.setTextSize(ps);
            }
            txtP.setColor(col);
            txtP.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(pctTxt, pctRight, baselineAt(txtP, cy), txtP);
            txtP.setTextAlign(Paint.Align.LEFT);

            // 副行：家数 / 均价 / 领涨股（涨幅 + 现价）
            parts[0] = s.count > 0 ? s.count + "家" : "";
            parts[1] = s.avgPrice > 0f ? "均价 " + Txt.F2.f(s.avgPrice) : "";
            final boolean hasLead = s.leadName != null && s.leadName.length() > 0;
            parts[2] = hasLead ? "领涨 " + s.leadName : "";
            parts[3] = hasLead ? Txt.pct2(s.leadPct) + (s.leadPrice > 0f ? " " + Txt.F2.f(s.leadPrice) : "") : "";
            colors[0] = 0xFF8496AA;
            colors[1] = 0xFF8496AA;
            colors[2] = 0xFFB9C6D6;
            colors[3] = Txt.pctColor(s.leadPct);

            final float gap = 2.4f * dp;
            final float avail = W - nameX - 0.01f * W;
            float sf = subSize();
            txtP.setTextSize(sf);
            float total = 0f;
            for (int k = 0; k < 4; k++) {
                if (parts[k].length() == 0) continue;
                total += txtP.measureText(parts[k]) + (total > 0f ? gap : 0f);
            }
            while (sf > 6.0f * dp && total > avail) {
                sf *= 0.94f;
                txtP.setTextSize(sf);
                total = 0f;
                for (int k = 0; k < 4; k++) {
                    if (parts[k].length() == 0) continue;
                    total += txtP.measureText(parts[k]) + (total > 0f ? gap : 0f);
                }
            }
            float cx = nameX;
            for (int k = 0; k < 4; k++) {
                if (parts[k].length() == 0) continue;
                txtP.setColor(colors[k]);
                canvas.drawText(parts[k], cx, subBase, txtP);
                cx += txtP.measureText(parts[k]) + gap;
            }

            y += H;
        }
    }
}
