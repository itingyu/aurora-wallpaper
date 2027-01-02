package com.miya.aurora;

import static com.miya.aurora.MarketMath.*;
import java.util.HashMap;
import org.json.JSONObject;
import org.json.JSONArray;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import static com.miya.aurora.StockHttp.*;

/** 交易日历：A 股/港股/美股交易时段、节假日表（内置 + 深交所在线月历）、下一开盘时间。 */
final class StockCalendar {

    private StockCalendar() {
    }

    // ---- trading session helpers (Mon-Fri 09:10-11:35, 12:55-15:05, device local time) ----
    // 09:10 起就开始刷新：盘前集合竞价 09:15 就开始，提前 5 分钟把数据拉起来
    public static final int SESSION_AM_START = 9 * 60 + 10;
    /** 分时数据 09:30 才有：此前一律不调分时接口（否则拿到的都是上一交易日分时） */
    public static final int TREND_START = 9 * 60 + 30;

    public static boolean trendCallable() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        final int mins = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        if (mins >= TREND_START) return true;
        // 凌晨 00:00–06:00 接口给的是上一交易日全天分时（与快照里那份同源），允许刷新：
        // 这样修掉 10 点档时间槽后，旧的错形分时能马上被换掉，不用等到 09:30
        return mins < 6 * 60;
    }

    /** 美股（NYSE）休市日（只列工作日，已按 observed 规则平移）：2025–2027。 */
    static final int[] US_HOLIDAYS = {
            20250101, 20250120, 20250217, 20250418, 20250526, 20250619, 20250704, 20250901, 20251127, 20251225,
            20260101, 20260119, 20260216, 20260403, 20260525, 20260619, 20260703, 20260907, 20261126, 20261225,
            20270101, 20270118, 20270215, 20270326, 20270531, 20270618, 20270705, 20270906, 20271125, 20271224,
    };
    static final java.util.TimeZone US_TZ = java.util.TimeZone.getTimeZone("America/New_York");

    /** 该美东时刻是否休市（周末 / 美股节假日）。 */
    static boolean isUsOff(java.util.Calendar c) {
        final int dow = c.get(java.util.Calendar.DAY_OF_WEEK);
        if (dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY) return true;
        return java.util.Arrays.binarySearch(US_HOLIDAYS, ymdInt(c)) >= 0;
    }

    /**
     * 美股 23/5 交易模式（2026-12-06 21:00 ET 起，Nasdaq / NYSE Arca 等已生效）：
     * 周日 21:00 ET 开盘 → 周五 20:00 ET 收盘，每天 20:00–21:00 ET 强制休市 1 小时；
     * 其余时间（含原本 09:30–16:00 常规盘）连续交易。周六全天休市，美股节假日全天休市
     * （节假日前一晚 21:00 起的夜盘、节假日前的周日夜盘也不开）。
     */
    static boolean usOpenAt(java.util.Calendar c) {
        if (isUsOff(c)) return false;
        final int dow = c.get(java.util.Calendar.DAY_OF_WEEK);
        final int mins = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        if (dow == java.util.Calendar.SUNDAY) {
            if (mins < 21 * 60) return false;          // 周日只在 21:00 后开夜盘
            return !isUsOff(nextDay(c));
        }
        if (dow == java.util.Calendar.FRIDAY && mins >= 20 * 60) return false;   // 周五 20:00 收周
        if (mins >= 20 * 60 && mins < 21 * 60) return false;                      // 每日 20:00–21:00 强制休市
        if (mins >= 21 * 60) return !isUsOff(nextDay(c));                         // 夜盘开到次日，次日休市就不开
        return true;                                                              // 00:00–20:00 连续时段
    }

    /**
     * 美股当前是否在交易（23/5：美东时间，自动跟随夏令时）。
     * 抓取窗口覆盖交易时段前后各 5 分钟（开盘前 5 分钟就开始拉，收盘后再多拉 5 分钟把收盘价收进来）。
     */
    public static boolean isUsTradingSession() {
        final java.util.Calendar now = java.util.Calendar.getInstance(US_TZ);
        if (usOpenAt(now)) return true;
        final java.util.Calendar b = (java.util.Calendar) now.clone();
        b.add(java.util.Calendar.MINUTE, -5);
        if (usOpenAt(b)) return true;
        final java.util.Calendar a = (java.util.Calendar) now.clone();
        a.add(java.util.Calendar.MINUTE, 5);
        return usOpenAt(a);
    }

    /** 距下一次美股开盘（每天 00:00 / 21:00 ET 两个起点，含周日 21:00 开周）还有多少毫秒。 */
    public static long msUntilNextUsSession() {
        final java.util.Calendar now = java.util.Calendar.getInstance(US_TZ);
        if (usOpenAt(now)) return 1000L;
        final int[] starts = {0, 21 * 60};
        for (int add = 0; add < 12; add++) {
            final java.util.Calendar day = (java.util.Calendar) now.clone();
            day.add(java.util.Calendar.DAY_OF_YEAR, add);
            for (int i = 0; i < starts.length; i++) {
                final java.util.Calendar cand = (java.util.Calendar) day.clone();
                cand.set(java.util.Calendar.HOUR_OF_DAY, starts[i] / 60);
                cand.set(java.util.Calendar.MINUTE, starts[i] % 60);
                cand.set(java.util.Calendar.SECOND, 0);
                cand.set(java.util.Calendar.MILLISECOND, 0);
                final long d = cand.getTimeInMillis() - now.getTimeInMillis();
                if (d > 0 && usOpenAt(cand)) return d;
            }
        }
        return 60L * 60_000L;
    }

    /** 港股（HKEX）休市日：2025–2027 香港公众假期（只列工作日，周末本就休市；含耶稣受难节）。 */
    static final int[] HK_HOLIDAYS = {
            20250101, 20250129, 20250130, 20250131, 20250404, 20250418, 20250501, 20250505, 20250701, 20251001,
            20251007, 20251029, 20251225, 20251226,
            20260101, 20260217, 20260218, 20260219, 20260403, 20260406, 20260407, 20260501, 20260525, 20260619,
            20260701, 20261001, 20261019, 20261225,
            20270101, 20270208, 20270209, 20270326, 20270329, 20270405, 20270513, 20270609, 20270701, 20270916,
            20271001, 20271008, 20271227,
    };

    /** 港股是否休市（周末 / 香港公众假期）。 */
    static boolean isHkOff(java.util.Calendar c) {
        final int dow = c.get(java.util.Calendar.DAY_OF_WEEK);
        if (dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY) return true;
        return java.util.Arrays.binarySearch(HK_HOLIDAYS, ymdInt(c)) >= 0;
    }

    /**
     * 港股交易时段（与北京同一时区）：09:30–12:00、13:00–16:00；
     * 抓取窗口覆盖前后各 5 分钟 → 09:25–12:05、12:55–16:05。
     */
    public static boolean isHkTradingSession() {
        final java.util.Calendar c = java.util.Calendar.getInstance();
        if (isHkOff(c)) return false;
        final int m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        return (m >= 9 * 60 + 25 && m < 12 * 60 + 5) || (m >= 12 * 60 + 55 && m < 16 * 60 + 5);
    }

    /** 距下一次港股抓取窗口（09:25 / 12:55）还有多少毫秒。 */
    public static long msUntilNextHkSession() {
        final java.util.Calendar now = java.util.Calendar.getInstance();
        if (isHkTradingSession()) return 1000L;
        final int[] starts = {9 * 60 + 25, 12 * 60 + 55};
        for (int add = 0; add < 10; add++) {
            final java.util.Calendar day = (java.util.Calendar) now.clone();
            day.add(java.util.Calendar.DAY_OF_YEAR, add);
            if (isHkOff(day)) continue;
            for (int i = 0; i < 2; i++) {
                final java.util.Calendar cand = (java.util.Calendar) day.clone();
                cand.set(java.util.Calendar.HOUR_OF_DAY, starts[i] / 60);
                cand.set(java.util.Calendar.MINUTE, starts[i] % 60);
                cand.set(java.util.Calendar.SECOND, 0);
                cand.set(java.util.Calendar.MILLISECOND, 0);
                final long d = cand.getTimeInMillis() - now.getTimeInMillis();
                if (d > 0) return d;
            }
        }
        return 60L * 60_000L;
    }

    /** 法定节假日休市日（只列工作日，周末本来就休市）：2025–2027，与交易所日历一致，在线日历拿不到时兜底。 */
    static final int[] OFF_HOLIDAYS = {
            20250101, 20250128, 20250129, 20250130, 20250131, 20250203, 20250204, 20250404, 20250501, 20250502,
            20250505, 20250602, 20251001, 20251002, 20251003, 20251006, 20251007, 20251008, 20260101, 20260102,
            20260216, 20260217, 20260218, 20260219, 20260220, 20260223, 20260406, 20260501, 20260504, 20260505,
            20260619, 20260925, 20261001, 20261002, 20261005, 20261006, 20261007, 20270101, 20270205, 20270208,
            20270209, 20270210, 20270211, 20270212, 20270405, 20270503, 20270504, 20270505, 20270609, 20270915,
            20271001, 20271004, 20271005, 20271006, 20271007,
    };

    /** 内置节假日表覆盖的年份区间（2025–2027，就是官方休市安排）；区间内以表为准。 */
    static final int TABLE_FROM = 20250101, TABLE_TO = 20271231;

    /** 表外、在线日历也没数据的空白期用：开盘半小时行情日期还停在上一交易日 → 当天休市。 */
    static volatile int inferredOffDay = 0;

    // -------------------------------------------------- 在线交易日历（深交所官方，按月缓存）
    /** 交易所交易日历接口：该月每天 {jybz:1=交易日 / 0=休市, jyrq:日期}，官方发布后随时可查（通常当年+次年）。 */
    static final String SZSE_CAL_URL =
            "https://www.szse.cn/api/report/exchange/onepersistenthour/monthList?month=";
    static final String CAL_PREFS = "aurora_cal";
    /** yyyyMM -> 该月 1..31 号是否交易日；值为 null 表示该月还没数据（别反复查）。 */
    static final HashMap<Integer, boolean[]> CAL_MEM = new HashMap<Integer, boolean[]>();
    static volatile Context calCtx = null;
    static volatile long calRetryAt = 0L;
    static volatile boolean calFetching = false;
    /** 日历多久更新一次：首次（没数据）立刻拉，之后一周一次。 */
    static final long CAL_REFRESH_MS = 7L * 24L * 3600_000L;
    static final String CAL_FETCHED_AT = "fetched_at";

    /**
     * 拿 Context，并按「首次 + 每周一次」联网更新交易日历（上月/本月/下月各一个请求）。
     * 日历由交易所发布，跨年自动生效，不用再维护手写表；本月没数据时不等一周，立刻补。
     */
    public static void ensureTradeCalendar(Context c) {
        if (c != null && calCtx == null) calCtx = c.getApplicationContext();
        if (calCtx == null) return;
        final long now = System.currentTimeMillis();
        if (now < calRetryAt || calFetching) return;
        final java.util.Calendar n = java.util.Calendar.getInstance();
        final int cur = n.get(java.util.Calendar.YEAR) * 100 + (n.get(java.util.Calendar.MONTH) + 1);
        final long last = calCtx.getSharedPreferences(CAL_PREFS, 0).getLong(CAL_FETCHED_AT, 0L);
        final boolean monthMissing = calDays(cur) == null;
        if (!monthMissing && last > 0L && now - last < CAL_REFRESH_MS) return;
        calRetryAt = now + 3600_000L;      // 失败一小时后重试，别每 30 秒打一次
        calFetching = true;
        final Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final int prev = cur % 100 == 1 ? cur - 89 : cur - 1;
                    final int next = cur % 100 == 12 ? cur + 89 : cur + 1;
                    boolean any = fetchCalMonth(prev);
                    any |= fetchCalMonth(cur);
                    any |= fetchCalMonth(next);
                    if (any) {
                        calCtx.getSharedPreferences(CAL_PREFS, 0).edit()
                                .putLong(CAL_FETCHED_AT, System.currentTimeMillis()).apply();
                        Diag.log(calCtx, "trade calendar updated " + ymText(prev) + "~" + ymText(next));
                    }
                } catch (Throwable ignored) {
                } finally {
                    calFetching = false;
                }
            }
        }, "aurora-cal");
        t.setDaemon(true);
        t.start();
    }

    static String ymText(int ym) {
        return String.format(Locale.US, "%04d-%02d", ym / 100, ym % 100);
    }

    static boolean fetchCalMonth(int ym) {
        try {
            final String body = httpGetOnce(SZSE_CAL_URL + ymText(ym), "https://www.szse.cn/", false);
            final boolean[] days = parseCalMonth(body, ym);
            if (days == null) return false;
            final StringBuilder sb = new StringBuilder(31);
            int cnt = 0;
            for (int i = 0; i < 31; i++) {
                sb.append(days[i] ? '1' : '0');
                if (days[i]) cnt++;
            }
            synchronized (CAL_MEM) {
                CAL_MEM.put(ym, days);
            }
            calCtx.getSharedPreferences(CAL_PREFS, 0).edit()
                    .putString(String.valueOf(ym), sb.toString()).apply();
            Diag.log(calCtx, "trade calendar " + ymText(ym) + " trading=" + cnt);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 解析 {"data":[{"zrxh":2,"jybz":"1","jyrq":"2027-02-01"}, ...]}。
     * 一个月一天都不开市（还没公布，比如 2028 年）→ null，交给公式层兜底。
     */
    static boolean[] parseCalMonth(String body, int ym) {
        if (body == null || body.indexOf("\"data\"") < 0) return null;
        final boolean[] days = new boolean[31];
        int hits = 0;
        try {
            final JSONArray arr = new JSONObject(body).optJSONArray("data");
            if (arr == null) return null;
            for (int i = 0; i < arr.length(); i++) {
                final JSONObject o = arr.optJSONObject(i);
                if (o == null || !"1".equals(o.optString("jybz"))) continue;
                final String d = o.optString("jyrq");
                if (d == null || d.length() != 10) continue;
                final int mm = Integer.parseInt(d.substring(5, 7));
                final int dd = Integer.parseInt(d.substring(8, 10));
                if (mm != ym % 100 || dd < 1 || dd > 31) continue;
                days[dd - 1] = true;
                hits++;
            }
        } catch (Throwable ignored) {
            return null;
        }
        return hits > 0 ? days : null;
    }

    /** 在线日历里该日是否交易日；null = 该月没有数据。 */
    static Boolean onlineTradeDay(java.util.Calendar c) {
        final int ym = c.get(java.util.Calendar.YEAR) * 100 + (c.get(java.util.Calendar.MONTH) + 1);
        final boolean[] days = calDays(ym);
        if (days == null) return null;
        final int d = c.get(java.util.Calendar.DAY_OF_MONTH);
        return d >= 1 && d <= 31 ? Boolean.valueOf(days[d - 1]) : null;
    }

    /** 用到哪个月才查哪个月：先内存、再 SharedPreferences，都没有就算「没数据」。 */
    static boolean[] calDays(int ym) {
        synchronized (CAL_MEM) {
            if (CAL_MEM.containsKey(ym)) return CAL_MEM.get(ym);
        }
        boolean[] days = null;
        final Context ctx = calCtx;
        if (ctx != null) {
            final String s = ctx.getSharedPreferences(CAL_PREFS, 0).getString(String.valueOf(ym), null);
            if (s != null && s.length() == 31) {
                days = new boolean[31];
                for (int i = 0; i < 31; i++) days[i] = s.charAt(i) == '1';
            }
        }
        synchronized (CAL_MEM) {
            CAL_MEM.put(ym, days);
        }
        return days;
    }

    // -------------------------------------------------- 公式：法定假日（农历 + 节气）
    /** 农历节日：2025 起每年 3 个 yyyymmdd —— 正月初一 / 五月初五（端午）/ 八月十五（中秋），覆盖到 2100 年。 */
    static final int LUNAR_Y0 = 2025;
    static final int[] LUNAR_FEST = {
            20250129, 20250531, 20251006, 20260217, 20260619, 20260925, 20270206, 20270609, 20270915,
            20280126, 20280528, 20281003, 20290213, 20290616, 20290922, 20300203, 20300605, 20300912,
            20310123, 20310624, 20311001, 20320211, 20320612, 20320919, 20330131, 20330601, 20330908,
            20340219, 20340620, 20340927, 20350208, 20350610, 20350916, 20360128, 20360530, 20361004,
            20370215, 20370618, 20370924, 20380204, 20380607, 20380913, 20390124, 20390527, 20391002,
            20400212, 20400614, 20400920, 20410201, 20410603, 20410910, 20420122, 20420622, 20420928,
            20430210, 20430611, 20430917, 20440130, 20440531, 20441005, 20450217, 20450619, 20450925,
            20460206, 20460608, 20460915, 20470126, 20470529, 20471004, 20480214, 20480615, 20480922,
            20490202, 20490604, 20490911, 20500123, 20500623, 20500930, 20510211, 20510613, 20510919,
            20520201, 20520601, 20520907, 20530219, 20530620, 20530926, 20540208, 20540610, 20540916,
            20550128, 20550530, 20551005, 20560215, 20560617, 20560924, 20570204, 20570606, 20570913,
            20580124, 20580625, 20581002, 20590212, 20590614, 20590921, 20600202, 20600603, 20600909,
            20610121, 20610622, 20610928, 20620209, 20620611, 20620917, 20630129, 20630601, 20631006,
            20640217, 20640619, 20640925, 20650205, 20650608, 20650915, 20660126, 20660528, 20661003,
            20670214, 20670616, 20670923, 20680203, 20680604, 20680911, 20690123, 20690623, 20690929,
            20700211, 20700613, 20700919, 20710131, 20710602, 20710908, 20720219, 20720620, 20720926,
            20730207, 20730610, 20730916, 20740127, 20740530, 20741005, 20750215, 20750617, 20750924,
            20760205, 20760606, 20760912, 20770124, 20770624, 20771001, 20780212, 20780614, 20780920,
            20790202, 20790604, 20790910, 20800122, 20800622, 20800928, 20810209, 20810611, 20810917,
            20820129, 20820601, 20821006, 20830217, 20830619, 20830926, 20840206, 20840607, 20840914,
            20850126, 20850527, 20851003, 20860214, 20860615, 20860922, 20870203, 20870605, 20870911,
            20880124, 20880623, 20880929, 20890210, 20890613, 20890918, 20900130, 20900602, 20900908,
            20910218, 20910621, 20910927, 20920207, 20920609, 20920916, 20930127, 20930529, 20931005,
            20940215, 20940617, 20940924, 20950205, 20950606, 20950913, 20960125, 20960624, 20960930,
            20970212, 20970614, 20970920, 20980201, 20980604, 20980909, 20990121, 20990623, 20990929,
            21000209, 21000612, 21000918
    };

    /**
     * 法定假日当天（只算「一定休市」的那些，不含调休拼出来的长假）：
     * 元旦 1/1、春节 4 天（除夕、初一、初二、初三）、清明、劳动节 5/1–5/2、端午、中秋、国庆 10/1–10/3。
     * 调休多放的工作日属于行政安排（没有公式），交给行情日期推断去认。
     */
    static boolean isStatutoryOff(int v) {
        final int y = v / 10000, md = v % 10000;
        if (md == 101 || md == 501 || md == 502 || md == 1001 || md == 1002 || md == 1003) return true;
        if (md == 400 + qingming(y)) return true;
        final int i = (y - LUNAR_Y0) * 3;
        if (i < 0 || i + 2 >= LUNAR_FEST.length) return false;
        final int cny = LUNAR_FEST[i];
        if (v == LUNAR_FEST[i + 1] || v == LUNAR_FEST[i + 2]) return true;
        return v >= shiftDay(cny, -1) && v <= shiftDay(cny, 2);
    }

    /**
     * 是否休市日（调用方通常已先判周末）。
     * 顺序：在线交易日历（官方）→ 内置表（2025–2027）→ 公式法定假日（2028+）→ 行情日期推断（最后兜底）。
     */
    static boolean isOffDay(java.util.Calendar c) {
        final Boolean on = onlineTradeDay(c);
        if (on != null) return !on.booleanValue();
        final int v = ymdInt(c);
        if (v <= TABLE_TO) return java.util.Arrays.binarySearch(OFF_HOLIDAYS, v) >= 0;
        if (isStatutoryOff(v)) return true;
        return v == inferredOffDay;
    }

    /**
     * 开盘半小时行情日期还停在上一交易日 → 今天休市。
     * 只在线上和表都没答案的年份生效（2028+）：日历已经给了答案的不改判，
     * 免得行情源一时延迟就把真交易日当成休市（那样一上午都不会切回行情）。
     */
    static void noteNonTradingToday(String staleQuoteDay) {
        try {
            final java.util.Calendar c = java.util.Calendar.getInstance();
            if (onlineTradeDay(c) != null) return;
            final int v = ymdInt(c);
            if (v <= TABLE_TO) return;
            inferredOffDay = v;
        } catch (Throwable ignored) {
        }
    }

    /** 今天是否交易日（周末、官方日历/节假日休市 → false）。给标题日期标志用。 */
    public static boolean isTradeDayToday() {
        final java.util.Calendar c = java.util.Calendar.getInstance();
        final int dow = c.get(java.util.Calendar.DAY_OF_WEEK);
        if (dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY) return false;
        return !isOffDay(c);
    }

    /** 自动显示窗口：交易日 09:20–11:40 与 12:50–15:10（开盘/收盘前后各放宽 10 分钟）。 */
    public static boolean inAutoShowWindow() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int dow = c.get(java.util.Calendar.DAY_OF_WEEK);
        if (dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY) return false;
        if (isOffDay(c)) return false;
        int m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        return (m >= 9 * 60 + 20 && m < 11 * 60 + 40) || (m >= 12 * 60 + 50 && m < 15 * 60 + 10);
    }

    public static boolean isTradingSession() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int day = c.get(java.util.Calendar.DAY_OF_WEEK);
        if (day == java.util.Calendar.SATURDAY || day == java.util.Calendar.SUNDAY) return false;
        if (isOffDay(c)) return false;
        int m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        return (m >= SESSION_AM_START && m < 11 * 60 + 35) || (m >= 12 * 60 + 55 && m < 15 * 60 + 35);
    }

    /** 当前“交易日”键 yyyy-MM-dd：交易日 09:10 起算新一天；更早或周末算上一交易日。 */
    public static String tradingDayKey() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        final int hhmm = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        if (hhmm < SESSION_AM_START) c.add(java.util.Calendar.DAY_OF_MONTH, -1);
        while (c.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SATURDAY
                || c.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SUNDAY
                || isOffDay(c)) {
            c.add(java.util.Calendar.DAY_OF_MONTH, -1);
        }
        return String.format(java.util.Locale.US, "%04d-%02d-%02d",
                c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1,
                c.get(java.util.Calendar.DAY_OF_MONTH));
    }

    /**
     * 最近一次休市时刻（毫秒）—— 一天有两个：上午收盘 11:30、全天收盘 15:00。
     * 交易日：now ≥ 15:00 取当天 15:00；11:30 ≤ now < 15:00 取当天 11:30（午间休市，上午这份已是定稿）；
     * 其余（上午盘中 / 周末 / 节假日）取上一个交易日的 15:00。
     * 闭市后用它判断「缓存 / 快照是不是上一次休市之后才更新的」：休市前抓的要重抓。
     */
    public static long lastCloseMs() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        final int hhmm = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        int dow = c.get(java.util.Calendar.DAY_OF_WEEK);
        final boolean todayTrade = dow != java.util.Calendar.SATURDAY && dow != java.util.Calendar.SUNDAY && !isOffDay(c);
        if (todayTrade && hhmm >= 11 * 60 + 30) {
            c.set(java.util.Calendar.HOUR_OF_DAY, hhmm >= 15 * 60 ? 15 : 11);
            c.set(java.util.Calendar.MINUTE, hhmm >= 15 * 60 ? 0 : 30);
            c.set(java.util.Calendar.SECOND, 0);
            c.set(java.util.Calendar.MILLISECOND, 0);
            return c.getTimeInMillis();
        }
        for (int back = 0; back < 30; back++) {
            c.add(java.util.Calendar.DAY_OF_MONTH, -1);
            dow = c.get(java.util.Calendar.DAY_OF_WEEK);
            if (dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY) continue;
            if (isOffDay(c)) continue;
            break;
        }
        c.set(java.util.Calendar.HOUR_OF_DAY, 15);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** Milliseconds until the next session start (or 1000 while inside a session). */
    public static long msUntilNextSession() {
        java.util.Calendar now = java.util.Calendar.getInstance();
        if (isTradingSession()) return 1000L;
        final int[] starts = {SESSION_AM_START, 12 * 60 + 55};
        final int[] ends = {11 * 60 + 35, 15 * 60 + 35};
        for (int add = 0; add < 20; add++) {
            java.util.Calendar day = (java.util.Calendar) now.clone();
            day.add(java.util.Calendar.DAY_OF_YEAR, add);
            int dow = day.get(java.util.Calendar.DAY_OF_WEEK);
            if (dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY) continue;
            if (isOffDay(day)) continue;   // 节假日直接跳过，睡到下一个交易日

            for (int i = 0; i < 2; i++) {
                java.util.Calendar cand = (java.util.Calendar) day.clone();
                cand.set(java.util.Calendar.HOUR_OF_DAY, starts[i] / 60);
                cand.set(java.util.Calendar.MINUTE, starts[i] % 60);
                cand.set(java.util.Calendar.SECOND, 0);
                cand.set(java.util.Calendar.MILLISECOND, 0);
                long d = cand.getTimeInMillis() - now.getTimeInMillis();
                if (d > 0) return d;
            }
        }
        return 60L * 60_000L;
    }
}
