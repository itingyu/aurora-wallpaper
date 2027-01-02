package com.miya.aurora;

import java.util.Arrays;
import java.util.Calendar;

/** 纯函数断言：sh android/check.sh（桌面 JDK 直接跑，不需要设备 / Android SDK）。 */
public final class MarketMathCheck {

    private static int passed = 0;

    private static void ok(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
        passed++;
    }

    private static void eq(Object got, Object want, String msg) {
        final boolean same = got == null ? want == null : got.equals(want);
        if (!same) throw new AssertionError("FAIL: " + msg + "  got=" + got + " want=" + want);
        passed++;
    }

    private static Calendar cal(int y, int m, int d) {
        final Calendar c = Calendar.getInstance();
        c.clear();
        c.set(y, m - 1, d);
        return c;
    }

    public static void main(String[] args) {
        // ---- trendSlot：09:30→0 … 11:30→120，13:00→120 … 15:00→240，其余 -1
        eq(MarketMath.trendSlot(929), -1, "09:29");
        eq(MarketMath.trendSlot(930), 0, "09:30");
        eq(MarketMath.trendSlot(931), 1, "09:31");
        eq(MarketMath.trendSlot(959), 29, "09:59");
        eq(MarketMath.trendSlot(1000), 30, "10:00");
        eq(MarketMath.trendSlot(1059), 89, "10:59");
        eq(MarketMath.trendSlot(1100), 90, "11:00");
        eq(MarketMath.trendSlot(1101), 91, "11:01");
        eq(MarketMath.trendSlot(1130), 120, "11:30");
        eq(MarketMath.trendSlot(1159), -1, "11:59");
        eq(MarketMath.trendSlot(1200), -1, "12:00");
        eq(MarketMath.trendSlot(1259), -1, "12:59");
        eq(MarketMath.trendSlot(1300), 120, "13:00");
        eq(MarketMath.trendSlot(1400), 180, "14:00");
        eq(MarketMath.trendSlot(1500), 240, "15:00");
        eq(MarketMath.trendSlot(1501), -1, "15:01");

        // ---- buildTrend：落槽、前向补齐、截到最后一个有效槽
        ok(MarketMath.buildTrend(new int[]{0}, new float[]{10f}, 1) == null, "count<2 -> null");
        float[] t = MarketMath.buildTrend(new int[]{0, 1, 3}, new float[]{10f, 11f, 12f}, 3);
        ok(t != null && t.length == 4, "len=4");
        ok(Arrays.equals(t, new float[]{10f, 11f, 11f, 12f}), "补齐缺口 11");
        // 只有 0 槽有效：没有后续点 → null（避免画一条只有开头的线）
        ok(MarketMath.buildTrend(new int[]{0, -1}, new float[]{5f, 9f}, 2) == null, "lastValid<1 -> null");
        // 开头缺口保留 0（由绘制端从第一个正值画起）
        float[] lead = MarketMath.buildTrend(new int[]{2, 3}, new float[]{3f, 4f}, 2);
        ok(Arrays.equals(lead, new float[]{0f, 0f, 3f, 4f}), "开头缺口保持 0");
        // 越界槽位被忽略
        float[] over = MarketMath.buildTrend(new int[]{0, 1, 999}, new float[]{7f, 8f, 9f}, 3);
        ok(Arrays.equals(over, new float[]{7f, 8f}), "越界槽忽略");
        // 价格 1 分钱也算有效（>0 判定）
        float[] tiny = MarketMath.buildTrend(new int[]{0, 240}, new float[]{0.01f, 0.02f}, 2);
        ok(tiny != null && tiny.length == 241 && tiny[120] == 0.01f && tiny[240] == 0.02f, "1 分钱有效 / 全量补齐");

        // ---- 行情时间字符串
        eq(MarketMath.dateKeyFrom("20261229161403"), "2026-12-29", "yyyyMMddHHmmss");
        eq(MarketMath.dateKeyFrom("20261229"), "2026-12-29", "yyyyMMdd");
        eq(MarketMath.dateKeyFrom(" 2026-12-29 16:14"), "2026-12-29", "已格式化");
        eq(MarketMath.dateKeyFrom("abc"), null, "非法");
        eq(MarketMath.dateKeyFrom(null), null, "null");
        eq(MarketMath.shortTime("20261229161403"), "16:14", "shortTime");
        eq(MarketMath.shortTime("16:14"), "16:14", "shortTime 原样");
        eq(MarketMath.shortTime(null), "", "shortTime null");
        eq(MarketMath.dayKey("2026-12-29 16:14"), "2026-12-29", "dayKey 带时间");
        eq(MarketMath.dayKey("2026-12-29"), "2026-12-29", "dayKey");
        eq(MarketMath.dayKey(null), "", "dayKey null");

        // ---- 日期运算
        eq(MarketMath.ymdInt(cal(2027, 1, 1)), 20270101, "ymdInt");
        eq(MarketMath.ymdInt(MarketMath.nextDay(cal(2026, 12, 31))), 20270101, "跨年");
        eq(MarketMath.ymdInt(MarketMath.nextDay(cal(2028, 2, 28))), 20280229, "闰年 2/29");
        eq(MarketMath.shiftDay(20261231, 1), 20270101, "shiftDay +1");
        eq(MarketMath.shiftDay(20270101, -1), 20261231, "shiftDay -1");
        eq(MarketMath.shiftDay(20280229, 1), 20280301, "shiftDay 闰年");
        eq(MarketMath.shiftDay(20270228, 1), 20270301, "非闰年");
        eq(MarketMath.qingming(2024), 4, "清明 2024");
        eq(MarketMath.qingming(2025), 4, "清明 2025");
        eq(MarketMath.qingming(2026), 5, "清明 2026");
        eq(MarketMath.qingming(2027), 5, "清明 2027");
        eq(MarketMath.qingming(2028), 4, "清明 2028");

        // ---- 模糊匹配
        eq(MarketMath.subsequenceStart("贵州茅台", "茅台"), 2, "子序列起点");
        eq(MarketMath.subsequenceStart("贵州茅台", "茅臺"), -1, "找不到");
        eq(MarketMath.subsequenceStart("贵州茅台", ""), -1, "空查询");
        ok(Arrays.equals(MarketMath.fuzzyMatchIndices("贵州茅台", "茅台"), new int[]{2, 3}), "高亮下标");
        ok(Arrays.equals(MarketMath.fuzzyMatchIndices("贵州茅台", "茅 台"), new int[]{2, 3}), "查询里空格");
        ok(Arrays.equals(MarketMath.fuzzyMatchIndices("ST红相", "st"), new int[]{0, 1}), "忽略大小写连续串");
        ok(Arrays.equals(MarketMath.fuzzyMatchIndices("中际旭创", "旭创"), new int[]{2, 3}), "中文连续串");
        ok(MarketMath.fuzzyMatchIndices("贵州茅台", "gzmt").length == 0, "拼音不匹配");
        ok(MarketMath.fuzzyMatchIndices(null, "a").length == 0, "null 文本");
        ok(Arrays.equals(MarketMath.fuzzyMatchIndices("abcabc", "ca"), new int[]{2, 3}), "分散子序列");

        // ---- 数字解析
        eq(MarketMath.parse("12.5"), 12.5d, "parse");
        eq(MarketMath.parse(" 3 "), 3d, "parse 空白");
        eq(MarketMath.parse(""), 0d, "parse 空串");
        eq(MarketMath.parse(null), 0d, "parse null");
        eq(MarketMath.parse("abc"), 0d, "parse 非法");
        eq(MarketMath.parse("1e2"), 100d, "parse 科学计数");

        System.out.println("MarketMathCheck OK: " + passed + " assertions");
    }
}
