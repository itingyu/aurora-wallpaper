package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import java.util.Locale;

import static com.miya.aurora.AuroraPalette.withAlpha;
import static com.miya.aurora.Txt.F2;
import static com.miya.aurora.Txt.pct2;
import static com.miya.aurora.Txt.pctColor;

/**
 * 指数两行（3 列 × 2 行），轮播两页：
 *   第 1 页：A 股六（上证 / 深成 / 创业板 + 科创50 / 沪深300 / 上证50）
 *   第 2 页：美股三（道指 / 纳指 / 标普500）+ 港股二（恒指 / 恒生科技）
 * 每页停 {@link AuroraRenderer#IND_PAGE_S} 秒，切换时旧页淡出、新页淡入。
 * 每格：名称 + 点位 + 涨跌幅（放不下时等比缩字号）。
 */
final class BlockIndices implements Block {

    private static final String[] US_IDS = {"usDJI", "usIXIC", "usINX"};
    private static final String[] HK_IDS = {"hkHSI", "hkHSTECH"};
    /** A 股六格：上证 / 深成 / 创业 / 科创50 / 沪深300 / 上证50（上证取 indexLive） */
    private static final String[] CN_IDS = {"sh000001", "sz399001", "sz399006",
            "sh000688", "sh000300", "sh000016"};
    private static final int COLS = 3;

    private final AuroraRenderer r;

    BlockIndices(AuroraRenderer r) {
        this.r = r;
    }

    @Override
    public void draw(Canvas canvas, Box box) {
        final StockApi.Quote[] grid = r.indexGrid;
        final StockApi.Quote live = r.indexLive;
        if ((grid == null || grid.length == 0) && (live == null || live.price <= 0d)) return;

        final float t = r.lastT;
        final float slot = AuroraRenderer.IND_PAGE_S;
        final float fade = AuroraRenderer.IND_FADE;
        if (t <= 0f) {
            page(canvas, box, 0, 1f, 0f);
            return;
        }
        final int cur = (int) (t / slot) & 1;
        final float frac = t - ((int) (t / slot)) * slot;
        if (frac < fade) {                    // 切换瞬间：上一页淡出 + 当前页淡入
            final float e = frac / fade;
            page(canvas, box, cur ^ 1, 1f - e, -box.height() * 0.06f * e);
            page(canvas, box, cur, e, box.height() * 0.06f * (1f - e));
        } else {
            page(canvas, box, cur, 1f, 0f);
        }
    }

    /** 画一页（6 格：上排 3 个，下排 3 个；缺的格留空）。 */
    private void page(Canvas canvas, Box box, int page, float alpha, float dy) {
        if (alpha <= 0.01f) return;
        final StockApi.Quote[] grid = r.indexGrid;
        final StockApi.Quote[] cells = new StockApi.Quote[6];
        if (page == 0) {                       // 第 1 页：A 股六格（上行 上证/深成/创业，下行 科创50/沪深300/上证50）
            cells[0] = r.indexLive != null && r.indexLive.price > 0d ? r.indexLive : null;
            for (int k = 1; k < CN_IDS.length; k++) cells[k] = find(grid, CN_IDS[k], false);
        } else {                               // 第 2 页：美股三（上排）+ 港股二（下排）
            for (int k = 0; k < US_IDS.length; k++) cells[k] = find(grid, US_IDS[k], true);
            for (int k = 0; k < HK_IDS.length; k++) cells[COLS + k] = find(grid, HK_IDS[k], false);
        }
        boolean any = false;
        for (int i = 0; i < 6; i++) if (cells[i] != null) any = true;
        if (!any) return;

        final float w = r.w;
        final Paint tx = r.txt;
        Txt.shadow(tx, r.sceneActive(), w, r.sceneShadowCol);
        tx.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tx.setTextAlign(Paint.Align.LEFT);
        final float colW = box.width() / COLS;
        final float rowH = box.height() / 2f;
        // 单行：名称 + 「点位 涨跌幅」，两者同一字号（数值不再放大）
        final float fs = w * 0.0296f;
        for (int i = 0; i < 6; i++) {
            final StockApi.Quote q = cells[i];
            if (q == null) continue;
            final float x = box.left + (i % COLS) * colW;
            final float cy = box.top + rowH * (i / COLS + 0.5f) + dy;
            final float base = cy + fs * 0.36f;
            tx.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tx.setTextSize(fs);
            tx.setColor(withAlpha(0xE6FFFFFF, alpha));
            final String nm = shortName(q.name);
            canvas.drawText(nm, x, base, tx);
            final float nameW = tx.measureText(nm);
            tx.setColor(withAlpha(pctColor((float) q.pct), alpha));
            final String num = q.price > 0d
                    ? String.format(Locale.US, " %.2f  ", q.price) + pct2(q.pct)
                    : " --  --%";
            Txt.fitted(tx, canvas, num, x + nameW, base, fs, colW - nameW - w * 0.012f);
        }
        tx.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tx.setColor(0xF0FFFFFF);
    }

    /** 指数简称：四到六个字的长名会把同格数值挤小，统一缩成两三个字。 */
    private static String shortName(String full) {
        if (full == null) return "";
        if (full.startsWith("上证指数")) return "上证";
        if (full.startsWith("深证成指")) return "深成";
        if (full.startsWith("创业板")) return "创业";
        if (full.startsWith("科创")) return "科创50";
        if (full.startsWith("恒生科技")) return "恒生科技";
        if (full.startsWith("恒生指数") || full.startsWith("恒指")) return "恒指";
        if (full.startsWith("道琼斯")) return "道指";
        if (full.startsWith("纳斯达克")) return "纳指";
        if (full.startsWith("标普")) return "标普500";
        return full;
    }

    /** 指数数据缺不缺（两页里要用的都在就没事）；缺了让 MarketSync 补一轮。 */
    static boolean missingCells(StockApi.Quote[] grid, StockApi.Quote live) {
        if (live == null || live.price <= 0d) return true;
        if (grid == null || grid.length == 0) return true;
        for (int k = 0; k < US_IDS.length; k++) {
            final StockApi.Quote q = find(grid, US_IDS[k], true);
            if (q == null || q.price <= 0d) return true;
        }
        for (int k = 0; k < HK_IDS.length; k++) {
            final StockApi.Quote q = find(grid, HK_IDS[k], false);
            if (q == null || q.price <= 0d) return true;
        }
        for (int k = 1; k < CN_IDS.length; k++) {
            final StockApi.Quote q = find(grid, CN_IDS[k], false);
            if (q == null || q.price <= 0d) return true;
        }
        return false;
    }

    private static StockApi.Quote find(StockApi.Quote[] grid, String key, boolean us) {
        if (grid == null) return null;
        for (int i = 0; i < grid.length; i++) {
            final StockApi.Quote q = grid[i];
            if (q == null) continue;
            final String a = (q.secid == null ? "" : q.secid).toLowerCase(Locale.US);
            final String c = (q.code == null ? "" : q.code).toUpperCase(Locale.US);
            final String k = key.toLowerCase(Locale.US);
            if (us) {
                // 腾讯接口里美股 code 是 .DJI/.IXIC/.INX，按 secid（usdji…）或 code 尾段（DJI…）对
                final String kc = k.substring(2).toUpperCase(Locale.US);
                if (a.equals(k) || a.endsWith(k) || c.equals(kc) || c.endsWith(kc)) return q;
            } else if (a.endsWith(k) || a.equals(k) || c.equalsIgnoreCase(key)
                    || c.equals("SH" + k) || c.equals("SZ" + k) || c.equalsIgnoreCase(k)) {
                return q;
            }
        }
        return null;
    }
}
