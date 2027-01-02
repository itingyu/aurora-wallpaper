package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import static com.miya.aurora.AuroraPalette.withAlpha;
import static com.miya.aurora.Txt.pct2;

/**
 * 行业 / 概念（同一套两行榜单画法，两个实例；数据为新浪涨幅榜全量，屏上固定两行取前 6 条）。
 * 一行放不下就折到第二行（缩进与条目对齐）；换榜时旧榜淡出、新榜淡入。
 */
final class BlockBoards implements Block {

    private static final float FS = 0.0310f;   // 字号（w 倍数）

    private final AuroraRenderer r;
    private final boolean concept;
    private final String label;
    private final int labelColor;
    /** 最近一次绘制的框（场景坐标），供双击命中判断用。 */
    private Box lastBox;

    BlockBoards(AuroraRenderer r, boolean concept) {
        this.r = r;
        this.concept = concept;
        this.label = concept ? "概念" : "行业";
        this.labelColor = concept ? 0xFF8AB4FF : 0xFFFFC857;
    }

    @Override
    public void draw(Canvas canvas, Box box) {
        lastBox = box;
        final StockApi.Sector[] cur = concept ? r.conceptList : r.sectorList;
        final StockApi.Sector[] old = concept ? r.conceptOld : r.sectorOld;
        final float animT = concept ? r.conceptAnimT : r.sectorAnimT;
        if (old != null && r.lastT >= animT + AuroraRenderer.BOARD_ANIM) {
            if (concept) r.conceptOld = null;
            else r.sectorOld = null;
        }
        if (cur == null || cur.length == 0) return;
        final boolean anim = old != null && r.lastT > 0f
                && r.lastT >= animT && r.lastT < animT + AuroraRenderer.BOARD_ANIM;
        if (anim) {
            final float p = (r.lastT - animT) / AuroraRenderer.BOARD_ANIM;
            final float e = 1f - (1f - p) * (1f - p);
            final float shift = box.height() * 0.10f;
            lines(canvas, box, old, 1f - e, -shift * e);
            lines(canvas, box, cur, e, shift * (1f - e));
        } else {
            lines(canvas, box, cur, 1f, 0f);
        }
    }

    /** 两行榜单：label + 最多 3 个条目在第一行，其余折到第二行（缩进 label 宽）。 */
    private void lines(Canvas canvas, Box box, StockApi.Sector[] list, float alpha, float dy) {
        if (list == null || list.length == 0 || alpha <= 0.01f) return;
        final float w = r.w;
        final Paint tx = r.txt;
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
        tx.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tx.setTextAlign(Paint.Align.LEFT);
        tx.setTextSize(w * FS);
        final float maxW = box.width();
        final String gap = "  ";
        final float gapW = tx.measureText(gap);
        final float labelW = tx.measureText(label + gap);
        // 先把最多 6 条候选取出来（名称 + 涨跌幅 + 宽度）
        final java.util.ArrayList<String> items = new java.util.ArrayList<String>();
        final java.util.ArrayList<Float> iws = new java.util.ArrayList<Float>();
        final float rowW = maxW - labelW;
        for (int i = 0; i < list.length && items.size() < 6; i++) {
            final StockApi.Sector sc = list[i];
            if (sc == null || sc.name == null) continue;
            final String item = sc.name + " " + pct2(sc.pct);
            final float iw = tx.measureText(item);
            if (iw > rowW) continue;
            items.add(item);
            iws.add(iw);
        }
        final int total = items.size();
        if (total == 0) return;
        // 固定两行、最多 6 条（上 3 下 3）：先按宽尽量往第一行塞（最多 3 条），全塞得下就平均分成两行
        int k0 = 0;
        float w0 = 0f;
        while (k0 < total && k0 < 3) {
            final float add = iws.get(k0) + (k0 > 0 ? gapW : 0f);
            if (w0 + add > rowW) break;
            w0 += add;
            k0++;
        }
        if (k0 >= total && total >= 2) {          // 一行就装完了：拆成两行显示
            k0 = (total + 1) / 2;
        }
        if (k0 < 1) k0 = 1;
        final StringBuilder sb0 = new StringBuilder();
        final StringBuilder sb1 = new StringBuilder();
        for (int i = 0; i < total; i++) {
            final StringBuilder sb = i < k0 ? sb0 : sb1;
            if (sb.length() > 0) sb.append(gap);
            sb.append(items.get(i));
        }
        final int n0 = k0, n1 = total - k0;
        if (n0 == 0 && n1 == 0) return;
        // 两行整体下移：离开上面的指数块一点，避免贴太近
        final float base0 = box.top + box.height() * 0.46f + dy;
        final float base1 = box.top + box.height() * 0.94f + dy;
        tx.setColor(withAlpha(labelColor, alpha));
        canvas.drawText(label, box.left, base0, tx);
        tx.setColor(withAlpha(0xFFFFFF, 0.902f * alpha));
        Txt.fitted(tx, canvas, sb0.toString(), box.left + labelW, base0, w * FS, maxW - labelW);
        if (sb1.length() > 0) {
            Txt.fitted(tx, canvas, sb1.toString(), box.left + labelW, base1, w * FS, maxW - labelW);
        }
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
    }

    boolean isConcept() {
        return concept;
    }

    boolean hit(float x, float y) {
        final Box b = lastBox;
        return b != null && x >= b.left && x <= b.right && y >= b.top && y <= b.bottom;
    }
}
