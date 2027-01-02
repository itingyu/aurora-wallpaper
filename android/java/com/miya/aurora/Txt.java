package com.miya.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;

import java.util.Locale;

import static com.miya.aurora.AuroraPalette.DOWN_GREEN;
import static com.miya.aurora.AuroraPalette.UP_RED;
import static com.miya.aurora.AuroraPalette.withAlpha;

/**
 * 文本与数值的小工具（静态纯函数 + 无状态格式化缓存）：各绘制模块共用，
 * 不再各写一份「涨跌上色 / 百分比 / 手数 / 板块标签」。
 */
final class Txt {

    private Txt() {
    }

    /** 同一数值反复格式化（动效每帧重画）时不再反复 new Formatter；4 槽小环足够。 */
    static final class Fmt {
        private final String pat;
        private final double[] key = {Double.NaN, Double.NaN, Double.NaN, Double.NaN};
        private final String[] val = new String[4];
        private int n = 0;

        Fmt(String pat) {
            this.pat = pat;
        }

        synchronized String f(double x) {
            for (int i = 0; i < 4; i++) {
                if (key[i] == x) return val[i];
            }
            final String s = String.format(Locale.US, pat, x);
            key[n] = x;
            val[n] = s;
            n = (n + 1) & 3;
            return s;
        }
    }

    static final Fmt F2 = new Fmt("%.2f");
    static final Fmt F1 = new Fmt("%.1f");
    static final Fmt F0 = new Fmt("%.0f");
    static final Fmt PCT_PLUS = new Fmt("%+.2f%%");
    static final Fmt PCT_PLAIN = new Fmt("%.2f%%");

    /** 涨红 / 跌绿 / 平灰：按显示到 0.01% 的四舍五入结果判定，±0.005% 内都算平。 */
    static int pctColor(float pct) {
        if (pct >= 0.005f) return UP_RED;
        if (pct <= -0.005f) return DOWN_GREEN;
        return 0xFFB0BCC8;
    }

    /** 涨跌% 文本：显示为 0.00% 时统一成 +0.00%（避免出现 -0.00%）。 */
    static String pct2(double pct) {
        if (Math.abs(pct) < 0.005d) return "+0.00%";
        return PCT_PLUS.f(pct);
    }

    /** 个股四价上色：比昨收高红、低绿、其余灰白。 */
    static int statColor(double v, double prevClose, float eps) {
        if (v <= 0 || prevClose <= 0) return 0xB3FFFFFF;
        if (v > prevClose + eps) return withAlpha(UP_RED, 0.95f);
        if (v < prevClose - eps) return withAlpha(DOWN_GREEN, 0.95f);
        return 0xB3FFFFFF;
    }

    /** 日期只留 MM-DD。 */
    static String shortDay(String day) {
        if (day == null) return "";
        return day.length() >= 10 ? day.substring(5, 10) : day;
    }

    /** 手数格式化：万手 / 亿手。 */
    static String lots(double v) {
        if (v >= 1e8) return String.format(Locale.US, "%.2f亿手", v / 1e8);
        if (v >= 1e4) return String.format(Locale.US, "%.1f万手", v / 1e4);
        return String.format(Locale.US, "%.0f手", v);
    }

    /** 成交额：亿 / 万。 */
    /** 成交额（入参单位万元，与 {@link StockApi.Quote#amount} 一致）：≥1 亿按亿，否则按万。 */
    static String amount(double wan) {
        if (wan >= 1e4) return String.format(Locale.US, "%.0f亿", wan / 1e4);
        return String.format(Locale.US, "%.0f万", wan);
    }

    /** 所属板块（按代码前缀本地推断，不调接口）：主板 / 创业 / 科创 / 北交 / ETF / 基金。 */
    static String boardTag(String c) {
        if (c == null || c.length() < 3) return "";
        if (c.startsWith("51") || c.startsWith("56") || c.startsWith("58") || c.startsWith("159")) return "ETF";
        if (c.startsWith("15") || c.startsWith("16") || c.startsWith("18")) return "基金";
        if (c.startsWith("688") || c.startsWith("689")) return "科创";
        if (c.startsWith("300") || c.startsWith("301")) return "创业";
        if (c.startsWith("8") || c.startsWith("4") || c.startsWith("92")) return "北交";
        if (c.startsWith("60") || c.startsWith("601") || c.startsWith("603") || c.startsWith("605")
                || c.startsWith("000") || c.startsWith("001") || c.startsWith("002") || c.startsWith("003")) return "主板";
        return "";
    }

    /** 交易所缩写 + 代码：SH600519 / SZ000001 / BJ830799。 */
    static String mktCode(String c) {
        if (c == null || c.length() == 0) return "";
        if (c.startsWith("92") || c.startsWith("8") || c.startsWith("4")) return "BJ " + c;
        if (c.startsWith("6") || c.startsWith("5") || c.startsWith("9")) return "SH " + c;
        return "SZ " + c;
    }

    /** 迷你图刻度：价位越大位数越少。 */
    static String miniPrice(float v) {
        if (v >= 1000f) return F0.f(v);
        if (v >= 100f) return F1.f(v);
        return F2.f(v);
    }

    /** 情绪柱分档调色：k<1 压暗、k>1 向白提亮（>1.0 时 k-1 为混白比例）。 */
    static int barTone(int color, float k) {
        int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
        if (k <= 1f) {
            r = (int) (r * k);
            g = (int) (g * k);
            b = (int) (b * k);
        } else {
            final float t = Math.min(1f, k - 1f);
            r = (int) (r + (255 - r) * t);
            g = (int) (g + (255 - g) * t);
            b = (int) (b + (255 - b) * t);
        }
        r = Math.max(0, Math.min(255, r));
        g = Math.max(0, Math.min(255, g));
        b = Math.max(0, Math.min(255, b));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** 画一段文字，超出 maxWidth 才等比缩字号；字号会留在 paint 上（与旧 drawFitted 一致）。 */
    /** 以 cy 为垂直中心、按当前画笔字号算出的文字基线（ascent/descent 对称居中）。 */
    static float centerBase(Paint p, float cy) {
        final Paint.FontMetrics fm = p.getFontMetrics();
        return cy - (fm.ascent + fm.descent) * 0.5f;
    }

    static void fitted(Paint p, Canvas canvas, String text, float x, float y, float baseSize, float maxWidth) {
        if (text == null || text.isEmpty()) return;
        p.setTextSize(baseSize);
        float wd = p.measureText(text);
        if (wd > maxWidth && wd > 0f) p.setTextSize(baseSize * maxWidth / wd);
        canvas.drawText(text, x, y, p);
    }

    /** 右对齐版的 fitted：x 为右边界，超出 maxWidth 才等比缩字号。 */
    static void fittedRight(Paint p, Canvas canvas, String text, float xRight, float y,
                            float baseSize, float maxWidth) {
        if (text == null || text.isEmpty()) return;
        p.setTextAlign(Paint.Align.RIGHT);
        p.setTextSize(baseSize);
        float wd = p.measureText(text);
        if (wd > maxWidth && wd > 0f) p.setTextSize(baseSize * maxWidth / wd);
        canvas.drawText(text, xRight, y, p);
    }

    /** 主内容文字的统一投影（场景模式薄影，纯黑/极光背景不投影）。 */
    static void shadow(Paint p, boolean scene, float w, int shadowCol) {
        if (scene) p.setShadowLayer(Math.max(2.2f, w * 0.0035f), 0f, Math.max(1.2f, w * 0.0012f), shadowCol);
        else p.setShadowLayer(0f, 0f, 0f, 0);
    }
}
