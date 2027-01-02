package com.miya.aurora;

import java.util.Locale;

/**
 * 与 Android 无关的纯算法：分时槽位、K 线补齐、行情时间字符串、交易日历日期运算、模糊匹配下标。
 * 没有 Context / SharedPreferences / 网络依赖，所以可以在桌面上用 JDK 直接跑 tools/check.sh 断言。
 */
final class MarketMath {

    private MarketMath() {
    }

    /** 分时时间槽：09:30→0 … 11:30→120，13:01→121 … 15:00→240（共 241 槽）。非交易时段返回 -1。 */
    static int trendSlot(int hhmm) {
        final int h = hhmm / 100, m = hhmm % 100;
        if (h == 11 && m <= 30) return (h - 9) * 60 + (m - 30);
        if (h >= 9 && h <= 11 && m <= 59 && h == 9) return m - 30 >= 0 ? m - 30 : -1;
        if (h == 10) return 30 + m;
        if (h >= 13 && h <= 15) {
            final int slot = 120 + (h - 13) * 60 + m;
            return (slot <= 240) ? slot : -1;
        }
        return -1;
    }

    /** 把 (槽, 价) 归一到 241 槽数组，前向补齐，再截到最后一个有效槽。 */
    static float[] buildTrend(int[] slots, float[] prices, int count) {
        if (count < 2) return null;
        final float[] out = new float[241];
        for (int i = 0; i < count; i++) {
            final int sl = slots[i];
            if (sl < 0 || sl > 240) continue;
            out[sl] = prices[i];
        }
        // 前向补齐（缺口沿用上一价）
        float last = 0f;
        int lastValid = -1;
        for (int i = 0; i < 241; i++) {
            if (out[i] > 0f) {
                last = out[i];
                lastValid = i;
            } else if (last > 0f) {
                out[i] = last;
            }
        }
        if (lastValid < 1) return null;
        final float[] cut = new float[lastValid + 1];
        System.arraycopy(out, 0, cut, 0, cut.length);
        return cut;
    }

    /** 从行情时间戳里取交易日：20261229161403 → 2026-12-29；2026-12-29 → 原样 */
    static String dateKeyFrom(String raw) {
        if (raw == null) return null;
        final String t = raw.trim();
        if (t.length() >= 8 && t.matches("\\d{8}.*"))
            return t.substring(0, 4) + "-" + t.substring(4, 6) + "-" + t.substring(6, 8);
        if (t.length() >= 10 && t.matches("\\d{4}-\\d{2}-\\d{2}.*")) return t.substring(0, 10);
        return null;
    }

    static String shortTime(String t) {
        if (t == null) return "";
        if (t.length() >= 12) return t.substring(8, 10) + ":" + t.substring(10, 12);
        return t;
    }

    static String dayKey(String day) {
        if (day == null) return "";
        int p = day.indexOf(' ');
        return p > 0 ? day.substring(0, p) : day;
    }

    static int ymdInt(java.util.Calendar c) {
        return c.get(java.util.Calendar.YEAR) * 10000
                + (c.get(java.util.Calendar.MONTH) + 1) * 100
                + c.get(java.util.Calendar.DAY_OF_MONTH);
    }

    static java.util.Calendar nextDay(java.util.Calendar c) {
        final java.util.Calendar n = (java.util.Calendar) c.clone();
        n.add(java.util.Calendar.DAY_OF_YEAR, 1);
        return n;
    }

    /** 清明（节气）：21 世纪用 C=4.81 的公式，2025–2099 与天文历完全一致，2100 年 +1 天。 */
    static int qingming(int y) {
        final int yy = y % 100;
        int d = (int) (yy * 0.2422 + 4.81) - (yy / 4);
        if (y == 2100) d += 1;
        return d;
    }

    /** yyyymmdd 加减天数。 */
    static int shiftDay(int v, int delta) {
        final java.util.Calendar c = java.util.Calendar.getInstance();
        c.clear();
        c.set(v / 10000, v / 100 % 100 - 1, v % 100);
        c.add(java.util.Calendar.DAY_OF_MONTH, delta);
        return ymdInt(c);
    }

    /** 子序列匹配（字符按顺序出现即可、不必相邻），返回首个匹配字符的下标，失败 -1。 */
    static int subsequenceStart(String text, String q) {
        if (text == null || q == null || q.isEmpty()) return -1;
        int qi = 0, first = -1;
        for (int i = 0; i < text.length() && qi < q.length(); i++) {
            if (text.charAt(i) == q.charAt(qi)) {
                if (first < 0) first = i;
                qi++;
            }
        }
        return qi == q.length() ? first : -1;
    }

    /** 记忆化要求匹配的字符下标（给 UI 高亮用）：逐字符子序列贪心匹配。 */
    static int[] fuzzyMatchIndices(String text, String q) {
        if (text == null || q == null) return new int[0];
        String qq = q.replace(" ", "").toLowerCase(java.util.Locale.US);
        if (qq.isEmpty()) return new int[0];
        String tt = text.toLowerCase(java.util.Locale.US);
        java.util.ArrayList<Integer> idx = new java.util.ArrayList<Integer>();
        int qi = 0;
        for (int i = 0; i < tt.length() && qi < qq.length(); i++) {
            if (tt.charAt(i) == qq.charAt(qi)) {
                idx.add(i);
                qi++;
            }
        }
        if (qi != qq.length()) {
            // 整串子序列失败：若作为连续子串存在，就整段高亮
            int p = tt.indexOf(qq);
            if (p < 0) return new int[0];
            int[] out = new int[qq.length()];
            for (int k = 0; k < qq.length(); k++) out[k] = p + k;
            return out;
        }
        int[] out = new int[idx.size()];
        for (int k = 0; k < out.length; k++) out[k] = idx.get(k);
        return out;
    }

    static double parse(String s) {
        if (s == null) return 0d;
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return 0d;
        }
    }
}
