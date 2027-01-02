package com.miya.aurora;

/**
 * 调色板与颜色工具：主题底色 / 光带 / 按钮色、混色、透明度、涨跌着色、日期色。
 * 静态纯函数，绘制与新闻层共用。
 */
final class AuroraPalette {

    static final int THEME_COUNT = 3;
    static final String[] THEME_NAMES = {"极光", "星河", "暮色"};
    /** 标题日期：今天是交易日 = 绿；休市（周末/节假日）= 灰。 */
    static final int DATE_TRADING_COL = 0xFF66D98C;
    static final int DATE_OFF_COL = 0xB3FFFFFF;

    private AuroraPalette() {
    }

    // ---------------------------------------------------------------- palettes

    static final int[] BG_TOP = {0xFF04070F, 0xFF07051A, 0xFF150711};
    static final int[] BG_BOT = {0xFF071522, 0xFF130A2B, 0xFF2A1020};
    static final int[][] BANDS = {
            {0xFF2BF5A8, 0xFF22D3EE, 0xFF7C6CFF},
            {0xFF6C7BFF, 0xFFC54BFF, 0xFFFF5CA8},
            {0xFFFF7A45, 0xFFFF3D81, 0xFF8A5BFF},
    };
    static final int[][] BTN = {
            {0xFF2BF5A8, 0xFF22D3EE},
            {0xFF6C7BFF, 0xFFC54BFF},
            {0xFFFF7A45, 0xFFFF3D81},
    };
    static final int[] STAR_COUNT = {110, 200, 70};
    static final float[][] BAND_Y = {
            {0.30f, 0.43f, 0.56f},
            {0.34f, 0.50f, 0.64f},
            {0.38f, 0.50f, 0.63f},
    };
    static final float[] AMP = {0.055f, 0.075f, 0.050f};
    static final float[] SPEED = {1.0f, 0.8f, 0.7f};
    // glow: cx, cy, radius (fraction of height), alpha
    static final float[][] GLOW = {
            {0.50f, 0.22f, 0.80f, 0.20f},
            {0.50f, 0.52f, 0.75f, 0.26f},
            {0.50f, 0.30f, 0.85f, 0.26f},
    };
    static final float[] STAR_MAX_Y = {0.70f, 0.85f, 0.50f};
    static final int[] SEED = {7001, 11003, 23011};

    // market-linked tint: A-share convention — red up, green down
    static final int UP_RED = 0xFFFF3B4D;
    static final int DOWN_GREEN = 0xFF18D07F;

    static int mixColor(int a, int b, float k) {
        if (k <= 0f) return a;
        if (k >= 1f) return b;
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = (int) (ar + (br - ar) * k + 0.5f);
        int g = (int) (ag + (bg - ag) * k + 0.5f);
        int bl = (int) (ab + (bb - ab) * k + 0.5f);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    public static int accent(int theme) {
        int t = clampTheme(theme);
        return BANDS[t][0];
    }

    public static int accent2(int theme) {
        int t = clampTheme(theme);
        return BTN[t][1];
    }

    static int clampTheme(int theme) {
        if (theme < 0 || theme >= THEME_COUNT) return 0;
        return theme;
    }

    public static int withAlpha(int color, float alpha) {
        int a = (int) (alpha * 255f + 0.5f);
        if (a < 0) a = 0;
        if (a > 255) a = 255;
        return (a << 24) | (color & 0x00FFFFFF);
    }

    /** 量比着色：按放量/缩量分档 —— ≥2.5 明显放量(亮红)、1.5~2.5 温和放量(浅红)、0.8~1.5 正常(灰白)、0.5~0.8 温和缩量(浅绿)、<0.5 明显缩量(亮绿)。 */
    static int volRatioColor(float v) {
        if (v <= 0f) return 0xB3FFFFFF;
        if (v >= 2.5f) return withAlpha(UP_RED, 0.96f);
        if (v >= 1.5f) return 0xFFFF8A94;      // 温和放量
        if (v >= 0.8f) return 0xB3FFFFFF;      // 正常量
        if (v >= 0.5f) return 0xFF69E0AC;      // 温和缩量
        return withAlpha(DOWN_GREEN, 0.96f);   // 明显缩量
    }

}
