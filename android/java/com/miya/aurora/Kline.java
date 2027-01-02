package com.miya.aurora;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * K 线数据加工（纯函数模块）：把历史 K 线按实时报价补成「最新一根」、算五日分时槽位。
 * 主图（ChartPainter）与自选迷你图（MiniCharts）共用同一套时间轴规则。
 */
final class Kline {

    private Kline() {
    }

    /** 每个交易日固定 48 根 5 分钟线（09:30~15:00）。 */
    static final int FIVE_SLOT = 48;

    static String sessionDayKey() {
        return StockCalendar.tradingDayKey();
    }

    /** 某天属于第几周（ISO 周：周一起、至少 4 天为首周）。 */
    static int weekKey(String day) {
        try {
            String[] p = day.split("-");
            Calendar c = Calendar.getInstance();
            c.setFirstDayOfWeek(Calendar.MONDAY);
            c.setMinimalDaysInFirstWeek(4);
            c.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]));
            return c.get(Calendar.YEAR) * 100 + c.get(Calendar.WEEK_OF_YEAR);
        } catch (Exception e) {
            return -1;
        }
    }

    /** 把历史 K 线最后一根替换/追加成实时值（不修改原数组，返回新列表）。 */
    static List<StockApi.Bar> livePatched(List<StockApi.Bar> src, StockApi.Quote q, boolean weekly) {
        if (src == null || src.isEmpty() || q == null || q.price <= 0d) return src;
        try {
            // 交易日：行情时间戳比本地推算新就用行情的；否则用本地（交易日 09:10 起即视为新一天，
            // 避免 09:10~09:15 报价时间戳还停在上一交易日时把当天算成旧日）
            final String sday = sessionDayKey();
            final String today = (q.day != null && q.day.length() == 10 && q.day.compareTo(sday) > 0) ? q.day : sday;
            final List<StockApi.Bar> out = new ArrayList<StockApi.Bar>(src);
            final StockApi.Bar last = out.get(out.size() - 1);
            final String lk = MarketMath.dayKey(last.day);
            final boolean same = weekly ? (weekKey(lk) == weekKey(today)) : lk.equals(today);
            final StockApi.Bar nb = new StockApi.Bar();
            if (same) {
                nb.day = last.day;
                nb.o = last.o > 0f ? last.o : (float) q.open;
                nb.h = Math.max(last.h, (float) Math.max(q.high, q.price));
                final float lo = (float) (q.low > 0 ? Math.min(q.low, q.price) : q.price);
                nb.l = last.l > 0f ? Math.min(last.l, lo) : lo;
                nb.c = (float) q.price;
                out.set(out.size() - 1, nb);
            } else {
                // 节假日/尚未开盘：现价仍等于上一根收盘 → 不新造“今日”K 线（否则涨幅会算成 0）
                if (Math.abs((float) q.price - last.c) <= Math.max(0.0005f, last.c * 1e-4f)) return src;
                nb.day = today;
                nb.o = (float) (q.open > 0 ? q.open : q.price);
                nb.h = (float) Math.max(q.high, q.price);
                nb.l = (float) (q.low > 0 ? Math.min(q.low, q.price) : q.price);
                nb.c = (float) q.price;
                out.add(nb);
            }
            return out;
        } catch (Throwable t) {
            return src;
        }
    }

    /**
     * 五日分时槽位：每天固定 48 槽，当天还没走完就只画到该日槽内的实际位置，
     * 不再按根数均分（否则上午只有半天的数据会把当天压成一条窄条、看起来不完整）。
     * 多于 5 天只保留最近 5 天（更早的返回 -1 丢弃）。outTotal[0] = 总槽数。
     */
    static int[] buildFiveSlots(List<StockApi.Bar> bars, int[] outTotal) {
        final int n = bars.size();
        final int[] dayIdx = new int[n];
        int d = -1;
        String prev = null;
        for (int i = 0; i < n; i++) {
            final String dk = MarketMath.dayKey(bars.get(i).day);
            if (prev == null || !dk.equals(prev)) {
                d++;
                prev = dk;
            }
            dayIdx[i] = d;
        }
        final int days = d + 1;
        final int drop = Math.max(0, days - 5);
        final int[] slot = new int[n];
        int curDay = -1, j = 0;
        for (int i = 0; i < n; i++) {
            if (dayIdx[i] != curDay) {
                curDay = dayIdx[i];
                j = 0;
            }
            final int k = curDay - drop;
            slot[i] = k < 0 ? -1 : k * FIVE_SLOT + Math.min(j, FIVE_SLOT - 1);
            j++;
        }
        outTotal[0] = Math.min(days, 5) * FIVE_SLOT;
        return slot;
    }

    /** 五日线的「5 天」构图：每天之间的首个下标（画日期标签用）。 */
    static List<Integer> dayStarts(List<StockApi.Bar> bars, int[] slot) {
        final List<Integer> starts = new ArrayList<Integer>();
        String prev = null;
        for (int i = 0; i < bars.size(); i++) {
            if (slot[i] < 0) continue;
            final String d = MarketMath.dayKey(bars.get(i).day);
            if (!d.equals(prev)) {
                starts.add(i);
                prev = d;
            }
        }
        return starts;
    }
}
