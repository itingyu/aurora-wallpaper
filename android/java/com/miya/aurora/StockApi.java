package com.miya.aurora;

import static com.miya.aurora.MarketMath.*;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

import static com.miya.aurora.StockBg.*;
import static com.miya.aurora.StockCalendar.*;
import static com.miya.aurora.StockHttp.*;
import static com.miya.aurora.StockSearch.*;

/** 行情数据层：报价与分时（腾讯）、K 线与行业/概念（新浪）、涨跌家数与涨跌停（东财）、MA、自选与缓存。 */
public final class StockApi {

    public static final int MAX_WATCH = 4;

    /** 自选名称（secid -> 名称）本地缓存：弹框/自选页在行情还没回来时也能显示名字。 */
    public static String loadWatchName(Context c, String secid) {
        try {
            return c.getSharedPreferences("aurora_watch_names", 0).getString(secid, "");
        } catch (Throwable t) {
            return "";
        }
    }

    public static void saveWatchName(Context c, String secid, String name) {
        if (secid == null || name == null || name.trim().isEmpty()) return;
        try {
            c.getSharedPreferences("aurora_watch_names", 0).edit()
                    .putString(secid, name.trim()).apply();
        } catch (Throwable ignored) {
        }
    }

    /** 东财接口的浏览器化请求头（成对 K,V）：网页端请求都带这些，只给 UA 容易被当脚本。 */
    private static final String[] EM_HEADERS = {
            "Origin", "https://quote.eastmoney.com",
            "Sec-Fetch-Dest", "empty",
            "Sec-Fetch-Mode", "cors",
            "Sec-Fetch-Site", "same-site",
            "Accept", "*/*"
    };

    public static final String KEY_WATCHLIST = "watchlist";
    public static final String KEY_CACHE = "stock_cache";

    /** 落盘缓存的时间戳后缀：每个缓存 key 旁边存一份「最后一次更新时刻」，判断还能不能用就看它。 */
    private static final String AT_SUFFIX = "_at";
    /** 慢数据（行业 / 概念榜、市场情绪、分时兜底）的有效期：交易时段 5 分钟内算新鲜；闭市要求是收盘后抓的。 */
    public static final long TTL_SLOW = 300000L;

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(AuroraWallpaperService.PREFS, Context.MODE_PRIVATE);
    }

    /** 把值连更新时间一起落盘（key + key_at）。 */
    static void spPutStamped(Context c, String key, String value) {
        sp(c).edit().putString(key, value).putLong(key + AT_SUFFIX, System.currentTimeMillis()).apply();
    }

    /** 某个落盘缓存最后一次更新的时刻（0 = 没写过）。 */
    public static long cacheAt(Context c, String key) {
        try {
            return sp(c).getLong(key + AT_SUFFIX, 0L);
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static final class Quote {
        public String secid;   // sh600519
        public String day;     // 交易日 yyyy-MM-dd（来自行情时间戳）
        public String code;    // 600519
        public String name;
        public double price;
        public double prevClose;
        public double pct;
        public double change;
        public double open, high, low, volume, amount, amplitude, turnover, volRatio,
                pe, pb, totalCap, floatCap, avgPrice;
        /** 五档买盘/卖盘：下标 0 = 买一/卖一 … 4 = 买五/卖五；价为 0 表示该档无挂单 */
        public double[] bidP, bidV, askP, askV;
        /** 外盘（主动买）/ 内盘（主动卖），单位手；两者之和 = 当日成交量 */
        public double outer, inner;
        public double limitUp = 0d;      // 涨停价（腾讯字段 47）
        public double limitDown = 0d;    // 跌停价（腾讯字段 48）
        public String time = "";
    }

    private StockApi() {
    }

    // ------------------------------------------------------------ watchlist

    public static List<String> loadWatchlist(Context context) {
        SharedPreferences sp = context.getSharedPreferences(AuroraWallpaperService.PREFS, Context.MODE_PRIVATE);
        return splitList(sp.getString(KEY_WATCHLIST, ""));
    }

    public static void saveWatchlist(Context context, List<String> list) {
        context.getSharedPreferences(AuroraWallpaperService.PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_WATCHLIST, joinList(list)).apply();
    }

    private static List<String> splitList(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String t : s.split(",")) {
            String v = t.trim();
            if (v.length() > 0) out.add(v);
        }
        return out;
    }

    private static String joinList(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        return sb.toString();
    }


    // ------------------------------------------------------------ quotes

    public static List<Quote> fetch(List<String> secids) throws IOException {
        final String fkey = "quotes:" + joinList(secids);
        if (!beginFlight(fkey)) return null;     // 上一批行情还没回来 → 这一轮直接跳过
        try {
            return fetchQuotesInner(secids);
        } finally {
            endFlight(fkey);
        }
    }

    /**
     * 腾讯简版报价（s_ 前缀）：只有 名称/现价/涨跌/涨跌幅/量额，不带五档、外盘内盘、开高低。
     * 大盘页自选条用它——只要名称 / 现价 / 涨跌幅，没必要拉完整报价。
     */
    public static List<Quote> fetchSimple(List<String> secids) throws IOException {
        final String fkey = "quotes_s:" + joinList(secids);
        if (!beginFlight(fkey)) return null;
        try {
            StringBuilder url = new StringBuilder("https://qt.gtimg.cn/q=");
            for (int i = 0; i < secids.size(); i++) {
                if (i > 0) url.append(',');
                url.append("s_").append(secids.get(i));
            }
            String body = httpGet(url.toString(), null);
            List<Quote> out = new ArrayList<>();
            for (String part : body.split(";")) {
                int eq = part.indexOf('=');
                if (eq < 0) continue;
                String head = part.substring(0, eq).trim();
                String val = part.substring(eq + 1).trim();
                if (val.startsWith("\"")) val = val.substring(1);
                int qq = val.lastIndexOf('"');
                if (qq >= 0) val = val.substring(0, qq);
                if (val.isEmpty()) continue;
                String[] f = val.split("~", -1);
                if (f.length < 6) continue;
                Quote q = new Quote();
                String h = head.startsWith("v_") ? head.substring(2) : head;
                q.secid = h.startsWith("s_") ? h.substring(2) : h;
                q.name = f[1];
                q.code = f[2];
                q.price = parse(f[3]);
                q.change = parse(f[4]);
                q.pct = parse(f[5]);
                q.prevClose = q.price - q.change;
                if (q.price <= 0d && q.prevClose <= 0d) continue;
                out.add(q);
            }
            return out.isEmpty() ? null : out;
        } finally {
            endFlight(fkey);
        }
    }

    private static List<Quote> fetchQuotesInner(List<String> secids) throws IOException {
        String firstError = null;
        try {
            List<Quote> q = fetchTencent(secids);
            if (q != null && !q.isEmpty()) return q;
        } catch (Exception e) {
            firstError = e.toString();
        }
        try {
            List<Quote> q = fetchSina(secids);
            if (q != null) return q;
        } catch (Exception e) {
            if (firstError == null) firstError = e.toString();
        }
        throw new IOException(firstError != null ? firstError : "empty response");
    }

    private static List<Quote> fetchTencent(List<String> secids) throws IOException {
        StringBuilder url = new StringBuilder("https://qt.gtimg.cn/q=");
        for (int i = 0; i < secids.size(); i++) {
            if (i > 0) url.append(',');
            url.append(secids.get(i));
        }
        String body = httpGet(url.toString(), null);
        List<Quote> out = new ArrayList<>();
        for (String part : body.split(";")) {
            int eq = part.indexOf('=');
            if (eq < 0) continue;
            String head = part.substring(0, eq).trim();
            String val = part.substring(eq + 1).trim();
            if (val.startsWith("\"")) val = val.substring(1);
            int q = val.lastIndexOf('"');
            if (q >= 0) val = val.substring(0, q);
            if (val.isEmpty()) continue;
            String[] f = val.split("~", -1);
            if (f.length < 5) continue;
            Quote qq = new Quote();
            qq.secid = head.startsWith("v_") ? head.substring(2) : head;
            qq.name = f[1];
            qq.code = f[2];
            if (f.length < 25) {
                // 简版报价（s_ 前缀，1~名称~代码~现价~涨跌~涨跌幅~成交量~成交额~…）：字段与完整报价不同，必须单独解析
                qq.price = parse(f[3]);
                qq.change = parse(f[4]);
                qq.pct = parse(f[5]);
                final double pc0 = qq.price - qq.change;
                qq.prevClose = pc0 > 0d ? pc0 : qq.price;
                if (f.length > 6) qq.volume = parse(f[6]);
                if (f.length > 8) qq.amount = parse(f[8]);
                if (qq.price <= 0d && qq.prevClose <= 0d) continue;
                out.add(qq);
                continue;
            }
            qq.price = parse(f[3]);
            qq.prevClose = parse(f[4]);
            if (f.length > 32) {
                qq.change = parse(f[31]);
                qq.pct = parse(f[32]);
            }
            if (qq.pct == 0 && qq.price > 0 && qq.prevClose > 0) {
                qq.pct = (qq.price / qq.prevClose - 1f) * 100f;
                qq.change = qq.price - qq.prevClose;
            }
            if (f.length > 51) {
                qq.open = parse(f[5]);
                qq.high = parse(f[33]);
                qq.low = parse(f[34]);
                qq.volume = parse(f[36]);
                qq.amount = parse(f[37]);
                qq.turnover = parse(f[38]);
                qq.pe = parse(f[39]);
                qq.amplitude = parse(f[43]);
                qq.floatCap = parse(f[44]);
                qq.totalCap = parse(f[45]);
                qq.pb = parse(f[46]);
                qq.volRatio = parse(f[49]);
                qq.avgPrice = parse(f[51]);
            }
            if (f.length > 8) {
                qq.outer = parse(f[7]);
                qq.inner = parse(f[8]);
                qq.limitUp = f.length > 47 ? parse(f[47]) : 0d;
                qq.limitDown = f.length > 48 ? parse(f[48]) : 0d;
            }
            if (f.length > 28) {
                qq.bidP = new double[5];
                qq.bidV = new double[5];
                qq.askP = new double[5];
                qq.askV = new double[5];
                for (int k = 0; k < 5; k++) {
                    qq.bidP[k] = parse(f[9 + k * 2]);
                    qq.bidV[k] = parse(f[10 + k * 2]);
                    qq.askP[k] = parse(f[19 + k * 2]);
                    qq.askV[k] = parse(f[20 + k * 2]);
                }
            }
            if (f.length > 30) {
                qq.time = shortTime(f[30]);
                qq.day = dateKeyFrom(f[30]);
            }
            out.add(qq);
        }
        return out;
    }

    private static List<Quote> fetchSina(List<String> secids) throws IOException {
        StringBuilder url = new StringBuilder("https://hq.sinajs.cn/list=");
        for (int i = 0; i < secids.size(); i++) {
            if (i > 0) url.append(',');
            url.append(secids.get(i));
        }
        String body = httpGet(url.toString(), "https://finance.sina.com.cn");
        List<Quote> out = new ArrayList<>();
        for (String line : body.split("\n")) {
            int p = line.indexOf("hq_str_");
            if (p < 0) continue;
            String rest = line.substring(p + 7);
            int eq = rest.indexOf('=');
            if (eq < 0) continue;
            String secid = rest.substring(0, eq).trim();
            String val = rest.substring(eq + 1).trim();
            if (val.startsWith("\"")) val = val.substring(1);
            int q = val.lastIndexOf('"');
            if (q >= 0) val = val.substring(0, q);
            if (val.isEmpty()) continue;
            String[] f = val.split(",", -1);
            if (f.length < 4) continue;
            Quote qq = new Quote();
            qq.secid = secid;
            qq.name = f[0];
            qq.code = secid.length() > 2 ? secid.substring(2) : secid;
            qq.price = parse(f[3]);
            qq.prevClose = parse(f[2]);
            if (qq.price > 0 && qq.prevClose > 0) {
                qq.change = qq.price - qq.prevClose;
                qq.pct = (qq.price / qq.prevClose - 1f) * 100f;
            }
            qq.open = parse(f[1]);
            qq.high = parse(f[4]);
            qq.low = parse(f[5]);
            qq.volume = parse(f[8]) / 100.0;     // 股 -> 手
            qq.amount = parse(f[9]) / 10000.0;   // 元 -> 万元
            if (qq.prevClose > 0 && qq.high > 0) {
                qq.amplitude = (qq.high - qq.low) / qq.prevClose * 100.0;
            }
            if (f.length > 31) {
                qq.time = f[30] + " " + f[31];
                qq.day = dateKeyFrom(f[30]);
            }
            out.add(qq);
        }
        return out;
    }

    /** Intraday minute prices (e.g. sh000001); last point is the latest minute. */
    /** 分时缓存：60 秒（分时图本身 1 分钟一个点，刷更快没意义）。 */
    private static final TtlCache<String, float[]> TREND_CACHE = new TtlCache<String, float[]>();
    public static final long TREND_TTL_MS = 60000L;

    public static float[] fetchTrendCached(String secid) throws IOException {
        // 09:30 前分时还没有当日数据 → 不调接口，也不回上一交易日的分时
        if (!trendCallable()) return null;
        float[] stale = null;
        TtlCache.Entry<float[]> e = TREND_CACHE.get(secid);
        if (e != null) {
            // 交易时段按 TTL 过期重抓；闭市后要求是收盘之后抓的那份，盘中抓的要重抓
            if (TtlCache.fresh(e, TREND_TTL_MS)) return e.value;
            stale = e.value;
        }
        final String fkey = "trend:" + secid;
        if (!beginFlight(fkey)) return stale;    // 同一只票的分时上一发还没回来 → 沿用旧的一帧
        try {
            float[] t = fetchTrend(secid);
            if (t != null && t.length > 1) {
                TREND_CACHE.put(secid, t, System.currentTimeMillis());
                return t;
            }
            return stale;
        } finally {
            endFlight(fkey);
        }
    }

    public static float[] fetchTrend(String secid) throws IOException {
        try {
            float[] t = fetchTrendTencent(secid);
            if (t != null && t.length > 1) return t;
        } catch (Exception ignored) {
            // 腾讯 ifzq 被 WAF 限流（501）时走新浪兜底
        }
        return fetchTrendSina(secid);
    }

    /** 新浪分时兜底：https://quotes.sina.cn/cn/api/openapi.php/CN_MinlineService.getMinlineData */
    private static float[] fetchTrendSina(String secid) {
        try {
            String body = httpGetText(
                    "https://quotes.sina.cn/cn/api/openapi.php/CN_MinlineService.getMinlineData?symbol=" + secid,
                    null, false);
            JSONObject root = new JSONObject(body);
            JSONObject result = root.optJSONObject("result");
            if (result == null) return null;
            JSONArray arr = result.optJSONArray("data");
            if (arr == null || arr.length() < 2) return null;
            final int[] slots = new int[arr.length()];
            final float[] prices = new float[arr.length()];
            int k = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                final String p = o.optString("p", "");
                final String day = o.optString("day", "");
                if (p.length() == 0) continue;
                int sl = -1;
                try {
                    int sp = day.indexOf(' ');
                    if (sp > 0 && day.length() >= sp + 6) {
                        final String hm = day.substring(sp + 1, sp + 6).replace(":", "");
                        sl = trendSlot(Integer.parseInt(hm));
                    }
                } catch (Exception ignored) {
                }
                try {
                    slots[k] = sl;
                    prices[k] = Float.parseFloat(p);
                    k++;
                } catch (Exception ignored) {
                }
            }
            return buildTrend(slots, prices, k);
        } catch (Exception e) {
            return null;
        }
    }

    private static float[] fetchTrendTencent(String secid) throws IOException {
        String body = httpGetText("https://web.ifzq.gtimg.cn/appstock/app/minute/query?code=" + secid,
                null, false);
        try {
            JSONObject root = new JSONObject(body);
            JSONObject data = root.optJSONObject("data");
            if (data == null) return null;
            JSONObject sec = data.optJSONObject(secid);
            if (sec == null) return null;
            JSONObject d = sec.optJSONObject("data");
            if (d == null) return null;
            JSONArray arr = d.optJSONArray("data");
            if (arr == null || arr.length() < 2) return null;
            final int[] slots = new int[arr.length()];
            final float[] prices = new float[arr.length()];
            int k = 0;
            for (int i = 0; i < arr.length(); i++) {
                String line = arr.optString(i, "");
                String[] f = line.split(" ");
                if (f.length < 2) continue;
                try {
                    slots[k] = trendSlot(Integer.parseInt(f[0].trim()));
                    prices[k] = Float.parseFloat(f[1]);
                    k++;
                } catch (Exception ignored) {
                }
            }
            return buildTrend(slots, prices, k);
        } catch (Exception e) {
            return null;
        }
    }


    // ------------------------------------------------------------ cache

    /** Cache format: one quote per line, "secid|name|code|price|prevClose|pct|change". */
    public static String encodeQuotes(List<Quote> quotes) {
        StringBuilder sb = new StringBuilder();
        for (Quote q : quotes) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(q.secid).append('|').append(q.name).append('|').append(q.code)
                    .append('|').append(q.price).append('|').append(q.prevClose)
                    .append('|').append(q.pct).append('|').append(q.change)
                    .append('|').append(q.open).append('|').append(q.high).append('|').append(q.low)
                    .append('|').append(q.volume).append('|').append(q.amount)
                    .append('|').append(q.amplitude).append('|').append(q.turnover)
                    .append('|').append(q.volRatio).append('|').append(q.pe).append('|').append(q.pb)
                    .append('|').append(q.totalCap).append('|').append(q.floatCap)
                    .append('|').append(q.avgPrice).append('|').append(q.time == null ? "" : q.time);
            if (q.bidP != null && q.askP != null) {
                for (int k = 0; k < 5; k++) {
                    sb.append('|').append(q.bidP[k]).append('|').append(q.bidV[k]);
                    sb.append('|').append(q.askP[k]).append('|').append(q.askV[k]);
                }
            }
        }
        return sb.toString();
    }

    public static List<Quote> decodeQuotes(String s) {
        List<Quote> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        for (String line : s.split("\n")) {
            String[] f = line.split("\\|", -1);
            if (f.length < 7) continue;
            Quote q = new Quote();
            q.secid = f[0];
            q.name = f[1];
            q.code = f[2];
            q.price = parse(f[3]);
            q.prevClose = parse(f[4]);
            q.pct = parse(f[5]);
            q.change = parse(f[6]);
            if (f.length > 7) {
                q.open = parse(f[7]);
                q.high = parse(f[8]);
                q.low = parse(f[9]);
                q.volume = parse(f[10]);
                q.amount = parse(f[11]);
                q.amplitude = parse(f[12]);
                q.turnover = parse(f[13]);
                q.volRatio = parse(f[14]);
                q.pe = parse(f[15]);
                q.pb = parse(f[16]);
                q.totalCap = parse(f[17]);
                q.floatCap = parse(f[18]);
                q.avgPrice = parse(f[19]);
                if (f.length > 20) q.time = f[20];
                if (f.length > 40) {
                    q.bidP = new double[5];
                    q.bidV = new double[5];
                    q.askP = new double[5];
                    q.askV = new double[5];
                    for (int k = 0; k < 5; k++) {
                        int b = 21 + k * 4;
                        q.bidP[k] = parse(f[b]);
                        q.bidV[k] = parse(f[b + 1]);
                        q.askP[k] = parse(f[b + 2]);
                        q.askV[k] = parse(f[b + 3]);
                    }
                }
            }
            out.add(q);
        }
        return out;
    }

    public static void saveCache(Context context, List<Quote> quotes, long timeMs) {
        sp(context).edit().putString(KEY_CACHE, encodeQuotes(quotes))
                .putLong(KEY_CACHE + AT_SUFFIX, timeMs)
                .remove(KEY_CACHE + "_time").apply();
    }

    public static List<Quote> loadCache(Context context) {
        SharedPreferences sp = context.getSharedPreferences(AuroraWallpaperService.PREFS, Context.MODE_PRIVATE);
        return decodeQuotes(sp.getString(KEY_CACHE, ""));
    }

    public static long loadCacheTime(Context context) {
        final long at = cacheAt(context, KEY_CACHE);
        return at > 0L ? at : sp(context).getLong(KEY_CACHE + "_time", 0L);   // 旧版本的 _time 键
    }

    public static String fmtHands(double hands) {
        if (hands >= 1e8) return String.format(java.util.Locale.US, "%.2f亿手", hands / 1e8);
        if (hands >= 1e4) return String.format(java.util.Locale.US, "%.2f万手", hands / 1e4);
        return String.format(java.util.Locale.US, "%.0f手", hands);
    }

    /** input in 万元 */
    public static String fmtWanAmount(double wan) {
        if (wan >= 1e4) return String.format(java.util.Locale.US, "%.2f亿", wan / 1e4);
        return String.format(java.util.Locale.US, "%.0f万", wan);
    }

    /** input in 亿元 */
    public static String fmtCap(double yi) {
        if (yi >= 1e4) return String.format(java.util.Locale.US, "%.2f万亿", yi / 1e4);
        return String.format(java.util.Locale.US, "%.0f亿", yi);
    }


    /** Reference indices shown in the grid under the chart (sh000001 is drawn separately). */
    public static final String[] INDEX_IDS = {
            "sh000001", "sz399001", "sz399006", "hkHSI", "sh000688",
            "sh000300", "hkHSTECH", "usDJI", "usIXIC", "usINX"};

    /** A 股相关指数：只有完整版（uiMode==0）才另外补美股三条。 */
    /** 完整版指数：A股+港股（INDEX_IDS_CN）与美股三条（US_IDS）合并成一条请求，一次往返。 */
    public static List<Quote> fetchAllIndices() throws IOException {
        final java.util.ArrayList<String> ids = new java.util.ArrayList<String>(java.util.Arrays.asList(INDEX_IDS_CN));
        ids.addAll(java.util.Arrays.asList(US_IDS));
        return fetch(ids);
    }

    public static final String[] INDEX_IDS_CN = {
            "sh000001", "sz399001", "sz399006", "hkHSI", "sh000688",
            "sh000300", "hkHSTECH", "sh000016"};   // 多了上证50，凑满 A 股两行

    private static final String[] US_IDS = {"usDJI", "usIXIC", "usINX"};

    private static final String[] HK_IDS = {"hkHSI", "hkHSTECH"};

    // 港股两条（恒指/恒生科技）缓存：港股盘中 15 秒有效，闭市期间 30 分钟内复用不重复请求
    private static volatile java.util.List<Quote> hkCache;
    private static volatile long hkCacheAt = 0L;

    public static java.util.List<Quote> fetchHkCached() throws IOException {
        final long now = System.currentTimeMillis();
        final long ttl = isHkTradingSession() ? 15000L : 1800000L;
        final java.util.List<Quote> c = hkCache;
        if (c != null && now - hkCacheAt < ttl) return c;
        final java.util.List<Quote> fresh = fetch(java.util.Arrays.asList(HK_IDS));
        if (fresh != null && !fresh.isEmpty()) {
            hkCache = fresh;
            hkCacheAt = System.currentTimeMillis();
        }
        return fresh;
    }

    // 美股三条（道指/纳指/标普）缓存：美股盘中 15 秒有效（匹配轮询），闭市期间 30 分钟内复用不重复请求
    private static volatile java.util.List<Quote> usCache;
    private static volatile long usCacheAt = 0L;

    public static java.util.List<Quote> fetchUsCached() throws IOException {
        final long now = System.currentTimeMillis();
        final long ttl = isUsTradingSession() ? 15000L : 1800000L;
        final java.util.List<Quote> c = usCache;
        if (c != null && now - usCacheAt < ttl) return c;
        final java.util.List<Quote> fresh = fetch(java.util.Arrays.asList(US_IDS));
        if (fresh != null && !fresh.isEmpty()) {
            usCache = fresh;
            usCacheAt = System.currentTimeMillis();
        }
        return fresh;
    }

    // ---------- 图表模式：0 分时 / 1 日K / 2 五日 ----------
    public static int loadChartMode(Context c) {
        try {
            return c.getSharedPreferences("aurora_ui", 0).getInt("chart_mode", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    public static boolean loadShowData(Context c) {
        try {
            return c.getSharedPreferences("aurora_ui", 0).getBoolean("show_data", true);
        } catch (Exception e) {
            return true;
        }
    }

    public static void saveShowData(Context c, boolean v) {
        try {
            c.getSharedPreferences("aurora_ui", 0).edit().putBoolean("show_data", v).apply();
        } catch (Exception ignored) {
        }
    }

    public static void saveChartMode(Context c, int m) {
        try {
            c.getSharedPreferences("aurora_ui", 0).edit().putInt("chart_mode", m % 4).apply();
        } catch (Exception ignored) {
        }
    }

    /** 显示模式：0 行情（两页）/ 3 资讯（行情全关，只留背景、按钮与要闻；界面文案「资讯」，按钮「讯」）。旧版 1/2 归一到 0。 */
    public static int loadUiMode(Context c) {
        try {
            android.content.SharedPreferences sp = c.getSharedPreferences("aurora_ui", 0);
            if (sp.contains("ui_mode")) return sp.getInt("ui_mode", 0) == 3 ? 3 : 0;
            if (!sp.getBoolean("show_data", true)) return 3;   // 旧版「隐」偏好迁进来
            return 0;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 新闻总开关：true 显示要闻（资讯模式下也显示）；false 所有模式都不画新闻、也不去抓。 */
    public static boolean loadNewsOn(Context c) {
        try {
            return c.getSharedPreferences("aurora_ui", 0).getBoolean("news_on", true);
        } catch (Exception e) {
            return true;
        }
    }

    public static void saveNewsOn(Context c, boolean on) {
        try {
            c.getSharedPreferences("aurora_ui", 0).edit().putBoolean("news_on", on).apply();
        } catch (Exception ignored) {
        }
    }

    public static void saveUiMode(Context c, int m) {
        try {
            m = (m == 3) ? 3 : 0;
            c.getSharedPreferences("aurora_ui", 0).edit()
                    .putInt("ui_mode", m)
                    .putBoolean("compact_mode", false)
                    .putBoolean("show_data", m != 3)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    /** 模式按钮两态循环：行情(0) ⇄ 资讯(3)。 */
    public static int nextUiMode(int m) {
        return (m == 3) ? 0 : 3;
    }

    /** 图表按钮的循环顺序：分时(0) → 五日(3) → 日K(1) → 周K(2) → 分时。 */
    public static int nextChartMode(int m) {
        return m == 0 ? 3 : (m == 3 ? 1 : (m == 1 ? 2 : 0));
    }

    private static final TtlCache<String, List<Bar>> WCHART_CACHE = new TtlCache<String, List<Bar>>();

    /** 自选股迷你图数据：mode 1 日K(30 根，4 小时)，mode 2 周K(45 根，8 小时)，mode 3 5 分钟线(245 根/5 日，3 分钟)。 */
    public static List<Bar> getWatchChartBars(String secid, int mode) {
        if (mode < 1 || mode > 3) return null;
        final String key = mode + ":" + secid;
        // 五日迷你图要 5 天 × 48 根（5 分钟线）＝240 根，根数砍不动，只能靠拉长 TTL 省流量：
        // 60 秒 → 180 秒（小图 3 分钟更新一次足够，流量从 28 KB/分 降到 9.4 KB/分）
        final long ttl = mode == 1 ? 600000L : (mode == 2 ? 3600000L : 180000L);
        TtlCache.Entry<List<Bar>> e = WCHART_CACHE.get(key);
        if (TtlCache.fresh(e, ttl)) return e.value;   // 交易时段看 TTL，闭市看是不是收盘后抓的
        List<Bar> bars = null;
        try {
            // 五日用 5 分钟线（和主图同粒度），之前用 15 分钟线 90 根 → 迷你图上锯齿乱跳
            if (mode == 1) {
                List<Bar> d = getDailyBars(secid);
                if (d != null && d.size() > 30) d = d.subList(d.size() - 30, d.size());
                bars = d;
            } else {
                bars = (mode == 2) ? fetchBars(secid, 1200, 45) : fetchBars(secid, 5, 245);
            }
        } catch (Exception ignored) {
        }
        if (bars != null && bars.size() > 1) {
            WCHART_CACHE.put(key, bars, System.currentTimeMillis());
        }
        return bars;
    }

    /** 一根 K 线（日K / 5 分钟 K 通用）。 */
    public static final class Bar {
        public String day;
        public float o, h, l, c;
    }

    /** 新浪 K 线：scale=240 日K，scale=5 五分钟线；五日视图只保留最后 5 个交易日。 */
    private static final TtlCache<String, List<Bar>> BARS_CACHE = new TtlCache<String, List<Bar>>();

    /** 日K 唯一入口：均线 / 迷你日K / 主图日K 都用它，一次拉 70 根按 10 分钟缓存。 */
    public static List<Bar> getDailyBars(String secid) {
        try {
            return fetchBars(secid, 240, 70);
        } catch (Exception e) {
            return null;
        }
    }

    public static List<Bar> fetchBars(String secid, int scale, int datalen) throws IOException {
        // 内存缓存：周K 8 小时、日K 4 小时（最后一根用实时报价补）、分钟线 60 秒
        final String ckey = secid + ":" + scale + ":" + datalen;
        final long cttl = scale >= 1200 ? 28800000L : (scale >= 240 ? 14400000L : 60000L);
        List<Bar> stale = null;
        TtlCache.Entry<List<Bar>> ce = BARS_CACHE.get(ckey);
        if (ce != null) {
            if (TtlCache.fresh(ce, cttl)) return ce.value;
            stale = ce.value;
        }
        final String fkey = "bars:" + ckey;
        if (!beginFlight(fkey)) return stale;    // 同一份 K 线上一发还没回来 → 不叠第二发
        try {
            List<Bar> parsed = fetchBarsRaw(secid, scale, datalen);
            if (parsed != null && !parsed.isEmpty()) {
                BARS_CACHE.put(ckey, parsed, System.currentTimeMillis());
                return parsed;
            }
            return stale;
        } finally {
            endFlight(fkey);
        }
    }

    private static List<Bar> fetchBarsRaw(String secid, int scale, int datalen) throws IOException {
        String body = httpGetText(
                "https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?symbol="
                        + secid + "&scale=" + scale + "&ma=no&datalen=" + datalen, null, false);
        List<Bar> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(body.trim());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Bar b = new Bar();
                b.day = o.optString("day", "");
                b.o = Float.parseFloat(o.optString("open", "0"));
                b.h = Float.parseFloat(o.optString("high", "0"));
                b.l = Float.parseFloat(o.optString("low", "0"));
                b.c = Float.parseFloat(o.optString("close", "0"));
                out.add(b);
            }
        } catch (Exception ignored) {
        }
        if (scale < 240 && out.size() > 1) {
            int cut = out.size();
            int seen = 0;
            String lastDay = "";
            for (int i = out.size() - 1; i >= 0; i--) {
                String d = dayKey(out.get(i).day);
                if (!d.equals(lastDay)) {
                    seen++;
                    lastDay = d;
                    if (seen > 5) {
                        cut = i + 1;
                        break;
                    }
                }
            }
            if (cut < out.size()) out = new ArrayList<>(out.subList(cut, out.size()));
        }
        return out;
    }

    // ---------- 日K均线（MA5 / MA20 / MA60）：新浪日K，按天缓存 ----------
    private static final String MA_PREFS = "aurora_ma";
    private static final HashMap<String, Long> MA_TRY = new HashMap<>();

    private static String todayStr() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }

    /** 缓存里取当日 MA；没有/隔日返回 null。 */
    /** 手动刷新冷却：点过一次后 10 秒内不再允许刷新，按钮也不显示。 */
    public static final long MANUAL_REFRESH_COOLDOWN_MS = 10000L;
    private static volatile long lastManualRefreshAt = 0L;

    public static void markManualRefresh() {
        lastManualRefreshAt = System.currentTimeMillis();
    }

    /** 距冷却结束还剩多少毫秒（0 = 可以刷新）。 */
    public static long manualRefreshRemainingMs() {
        final long d = MANUAL_REFRESH_COOLDOWN_MS - (System.currentTimeMillis() - lastManualRefreshAt);
        return d > 0L ? d : 0L;
    }

    public static boolean manualRefreshCoolingDown() {
        return manualRefreshRemainingMs() > 0L;
    }

    /** 手动刷新：清掉行情类内存 TTL 缓存（报价本身不缓存，不用清）。 */
    public static void clearRuntimeCaches() {
        try {
            TREND_CACHE.clear();
            WCHART_CACHE.clear();
            BARS_CACHE.clear();
            usCache = null;
            hkCache = null;
            hkCacheAt = 0L;
            usCacheAt = 0L;
        } catch (Throwable ignored) {
        }
    }

    // ---------- 定时清缓存：每天一次，清「更新超过 1 天且已过期无效」的 ----------
    private static final long PRUNE_EVERY_MS = 1L * 86400L * 1000L;
    private static final String K_PRUNE_AT = "cache_prune_at";

    /** 距上次清缓存不足 1 天就什么都不做；清完把时间戳记在 PREFS。返回这次是否真跑了。 */
    public static boolean maybePruneOld(Context c) {
        if (c == null) return false;
        try {
            SharedPreferences sp = c.getSharedPreferences(AuroraWallpaperService.PREFS, Context.MODE_PRIVATE);
            final long now = System.currentTimeMillis();
            final long last = sp.getLong(K_PRUNE_AT, 0L);
            if (last > 0L && now - last < PRUNE_EVERY_MS) return false;
            // 先把时间戳落盘：清到一半崩了也不会每次循环都重来
            sp.edit().putLong(K_PRUNE_AT, now).apply();
            // 清的条件是「更新超过 1 天 且 早于最近一次收盘」：
            // 长假（>3 天）时最近收盘那份数据 fresh() 仍认（at >= lastCloseMs），不能当垃圾清掉
            final long cutoff = Math.min(now - PRUNE_EVERY_MS, StockCalendar.lastCloseMs());
            if (cutoff <= 0L) return true;
            TREND_CACHE.pruneOlderThan(cutoff);
            WCHART_CACHE.pruneOlderThan(cutoff);
            BARS_CACHE.pruneOlderThan(cutoff);
            // 报价 SP 兜底缓存：太旧的别留着当「最新价」显示
            final long ct = loadCacheTime(c);
            if (ct > 0L && ct < cutoff) {
                sp.edit().remove(KEY_CACHE).remove(KEY_CACHE + AT_SUFFIX).remove(KEY_CACHE + "_time").apply();
            }
            // 板块 / 情绪 / 分时 的落盘缓存：更新时刻早于 cutoff 的清掉（值和 _at 一起）
            final String[] slowKeys = { "breadth", "sectors6", "sectorsAll", "concepts6", "conceptsAll", "index_trend" };
            for (int i = 0; i < slowKeys.length; i++) {
                final long at = sp.getLong(slowKeys[i] + AT_SUFFIX, 0L);
                if (at > 0L && at < cutoff) sp.edit().remove(slowKeys[i]).remove(slowKeys[i] + AT_SUFFIX).apply();
            }
            // 早期板块旧 key（sectors / concepts，现已改成 *6 / *All）
            final SharedPreferences.Editor ed = sp.edit();
            boolean dirty = false;
            if (sp.contains("sectors")) { ed.remove("sectors"); dirty = true; }
            if (sp.contains("concepts")) { ed.remove("concepts"); dirty = true; }
            if (dirty) ed.apply();
            pruneMaCache(c);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** MA 缓存（aurora_ma，key = 证券代码）：只留当前自选，已删的票清掉。 */
    private static void pruneMaCache(Context c) {
        try {
            final java.util.List<String> ids = loadWatchlist(c);
            final SharedPreferences sp = c.getSharedPreferences(MA_PREFS, 0);
            final java.util.Map<String, ?> all = sp.getAll();
            if (all == null || all.isEmpty()) return;
            SharedPreferences.Editor ed = null;
            for (String k : all.keySet()) {
                if (ids != null && ids.contains(k)) continue;
                if (ed == null) ed = sp.edit();
                ed.remove(k);
            }
            if (ed != null) ed.apply();
            // MA 重试节流表：只留当前自选
            synchronized (MA_TRY) {
                final java.util.Iterator<String> it = MA_TRY.keySet().iterator();
                while (it.hasNext()) {
                    if (ids != null && ids.contains(it.next())) continue;
                    it.remove();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 手动刷新：清掉按天存的 MA/RSI 缓存，重抓后重算。 */
    public static void clearMaCache(Context c) {
        try {
            if (c != null) c.getSharedPreferences(MA_PREFS, 0).edit().clear().apply();
        } catch (Throwable ignored) {
        }
    }

    public static float[] loadMaCached(Context c, String secid) {
        try {
            SharedPreferences sp = c.getSharedPreferences(MA_PREFS, 0);
            String v = sp.getString(secid, null);
            if (v == null) return null;
            String[] f = v.split("\\|");
            if (f.length < 7) return null;
            // 闭市期间沿用上一交易日的 MA（盘前/夜间不再为了算 MA 去拉日K）
            if (!f[0].equals(todayStr()) && isTradingSession()) return null;
            return new float[]{Float.parseFloat(f[1]), Float.parseFloat(f[2]), Float.parseFloat(f[3]),
                    Float.parseFloat(f[4]), Float.parseFloat(f[5]), Float.parseFloat(f[6])};
        } catch (Exception e) {
            return null;
        }
    }

    public static void saveMa(Context c, String secid, float[] ma) {
        try {
            if (c == null || ma == null) return;
            if (ma.length < 6) return;
            SharedPreferences sp = c.getSharedPreferences(MA_PREFS, 0);
            sp.edit().putString(secid, todayStr() + "|" + ma[0] + "|" + ma[1] + "|" + ma[2]
                    + "|" + ma[3] + "|" + ma[4] + "|" + ma[5]).apply();
        } catch (Exception ignored) {
        }
    }

    /** 有当日缓存直接返回；没有就拉一次日K算 MA5/20/60（失败 10 分钟内不再重试）。 */
    public static float[] getMa(Context c, String secid) {
        float[] m = loadMaCached(c, secid);
        if (m != null) return m;
        synchronized (MA_TRY) {
            Long last = MA_TRY.get(secid);
            if (last != null && System.currentTimeMillis() - last < 600000L) return null;
            MA_TRY.put(secid, System.currentTimeMillis());
        }
        float[] f = fetchMa(secid);
        if (f != null) saveMa(c, secid, f);
        return f;
    }

    /** 新浪日K（最近 70 根收盘）→ 本地算 MA5 / MA20 / MA60。 */
    public static float[] fetchMa(String secid) {
        try {
            List<Bar> bars = getDailyBars(secid);      // 与迷你日K / 主图日K 共用一份缓存
            if (bars == null) return null;
            int n = bars.size();
            if (n < 20) return null;
            float[] closes = new float[n];
            for (int i = 0; i < n; i++) closes[i] = bars.get(i).c;
            return new float[]{avgLast(closes, 5), avgLast(closes, 20), avgLast(closes, 60),
                    rsi(closes, 6), rsi(closes, 12), rsi(closes, 24)};
        } catch (Exception e) {
            return null;
        }
    }

    /** RSI（Wilder 平滑）：c 为按时间正序的收盘价，n 为周期。数据不足返回 0。 */
    private static float rsi(float[] c, int n) {
        if (c.length < n + 1) return 0f;
        float gain = 0f, loss = 0f;
        for (int i = 1; i <= n; i++) {
            final float d = c[i] - c[i - 1];
            if (d > 0f) gain += d; else loss -= d;
        }
        gain /= n;
        loss /= n;
        for (int i = n + 1; i < c.length; i++) {
            final float d = c[i] - c[i - 1];
            final float g = d > 0f ? d : 0f;
            final float l = d < 0f ? -d : 0f;
            gain = (gain * (n - 1) + g) / n;
            loss = (loss * (n - 1) + l) / n;
        }
        if (gain + loss <= 0f) return 50f;
        return 100f * gain / (gain + loss);
    }

    private static float avgLast(float[] c, int n) {
        if (c.length < n) return 0f;
        float sm = 0f;
        for (int i = c.length - n; i < c.length; i++) sm += c[i];
        return sm / n;
    }

    /** 板块：名称/涨跌幅 + 新浪附带的 家数、均价、领涨股（领涨股名/涨幅/现价）。 */
    public static final class Sector {
        public String name;
        public float pct;
        public int count;          // 家数
        public float avgPrice;     // 均价
        public String leadName;    // 领涨股
        public float leadPct;      // 领涨股涨幅
        public float leadPrice;    // 领涨股现价

        /** 一行序列化：name|pct|count|avgPrice|leadName|leadPct|leadPrice（旧版只有前两项也认）。 */
        public String encode() {
            return (name == null ? "" : name) + '|' + pct + '|' + count + '|' + avgPrice + '|'
                    + (leadName == null ? "" : leadName) + '|' + leadPct + '|' + leadPrice;
        }

        /** 旧版东财条目没有家数/领涨股（新浪一定带），用来识别升级前的缓存与快照。 */
        public boolean isLegacy() {
            return count <= 0 && (leadName == null || leadName.isEmpty());
        }

        public static Sector decode(String line) {
            if (line == null || line.isEmpty()) return null;
            final String[] f = line.split("\\|", -1);
            if (f.length < 2 || f[0].isEmpty()) return null;
            final Sector sc = new Sector();
            sc.name = f[0];
            try {
                sc.pct = Float.parseFloat(f[1]);
                if (f.length > 2) sc.count = Math.round(Float.parseFloat(f[2]));
                if (f.length > 3) sc.avgPrice = Float.parseFloat(f[3]);
                if (f.length > 4) sc.leadName = f[4];
                if (f.length > 5) sc.leadPct = Float.parseFloat(f[5]);
                if (f.length > 6) sc.leadPrice = Float.parseFloat(f[6]);
            } catch (Exception ignored) {
                return null;
            }
            return sc;
        }
    }

    /** 板块榜统一走新浪：行业 49 条 / 概念 172 条，一次请求全量返回。 */
    private static final String SINA_SECTOR_URL =
            "https://vip.stock.finance.sina.com.cn/q/view/newSinaHy.php";
    private static final String SINA_CONCEPT_URL =
            "https://vip.stock.finance.sina.com.cn/q/view/newFLJK.php?param=class";

    /** 行业板块涨幅榜（新浪，全量 49 条，本地按涨幅降序取前 n）。 */
    public static List<Sector> fetchHotSectors(int n) throws IOException {
        if (!beginFlight("sectors")) return null;
        try {
            return fetchSinaBoards(SINA_SECTOR_URL, n);
        } finally {
            endFlight("sectors");
        }
    }

    /** 概念板块涨幅榜（新浪，全量 172 条，本地按涨幅降序取前 n）。 */
    public static List<Sector> fetchHotConcepts(int n) throws IOException {
        if (!beginFlight("concepts")) return null;
        try {
            return fetchSinaBoards(SINA_CONCEPT_URL, n);
        } finally {
            endFlight("concepts");
        }
    }

    private static double num(String v) {
        try {
            return Double.parseDouble(v.trim());
        } catch (Exception e) {
            return 0d;
        }
    }

    /**
     * 新浪板块接口：记录格式 "new_xxx,名称,家数,均价,涨跌,涨跌幅,..."，名称 f[1]、涨跌幅 f[5]（GBK）。
     * 行业与概念共用这一套解析，只是一次请求拿全量、本地排序截取，无分页。
     */
    private static List<Sector> fetchSinaBoards(String url, int n) throws IOException {
        final String body = httpGetText(url, "https://finance.sina.com.cn", true);
        final int i = body.indexOf('{');
        final int j = body.lastIndexOf('}');
        if (i < 0 || j <= i) return null;
        final String inner = body.substring(i + 1, j);
        final List<Sector> all = new ArrayList<Sector>();
        for (String rec : inner.split("\",\"")) {
            final int q = rec.indexOf(":\"");
            final String v = q >= 0 ? rec.substring(q + 2) : rec;
            final String[] f = v.split(",");
            if (f.length < 6) continue;
            try {
                final Sector sc = new Sector();
                sc.name = f[1].trim();
                sc.pct = Float.parseFloat(f[5].trim());
                sc.count = (int) Math.round(num(f[2]));
                sc.avgPrice = (float) num(f[3]);
                if (f.length > 12) {                      // 8=代码 9=涨幅 10=现价 11=涨跌额 12=名称
                    sc.leadPct = (float) num(f[9]);
                    sc.leadPrice = (float) num(f[10]);
                    sc.leadName = f[12].trim();
                }
                if (!sc.name.isEmpty()) all.add(sc);
            } catch (Exception ignored) {
            }
        }
        java.util.Collections.sort(all, new java.util.Comparator<Sector>() {
            @Override
            public int compare(Sector a, Sector b) {
                return Float.compare(b.pct, a.pct);
            }
        });
        return all.size() > n ? new ArrayList<Sector>(all.subList(0, n)) : all;
    }

    /** Cache of a board list: "name|pct" lines. key = "sectors" (行业) or "concepts" (概念). */
    public static void saveSectors(Context ctx, String key, List<Sector> list) {
        if (list == null || list.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (Sector sc : list) {
            if (sc == null) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(sc.encode());
        }
        spPutStamped(ctx, key, sb.toString());
    }

    /** 这份板块缓存的更新时间（弹框/界面判断还新不新鲜）。 */
    public static long loadSectorsAt(Context ctx, String key) {
        return cacheAt(ctx, key);
    }

    public static List<Sector> loadSectors(Context ctx, String key) {
        String s = sp(ctx).getString(key, "");
        List<Sector> out = new ArrayList<Sector>();
        if (s == null || s.isEmpty()) return out;
        for (String line : s.split("\n")) {
            final Sector sc = Sector.decode(line);
            if (sc != null && !sc.isLegacy()) out.add(sc);   // 旧源（东财）缓存直接丢掉，当缺数据重抓
        }
        return out;
    }

    /** 市场情绪：涨/平/跌家数（东财指数 f104/f105/f106，沪深京合计）。 */
    public static final class Breadth {
        public int total, up, flat, down;
        public long at;
    }

    public static Breadth fetchBreadth() throws IOException {
        if (!beginFlight("breadth")) return null;
        try {
            return fetchBreadthInner();
        } catch (Exception e) {
            return null;
        } finally {
            endFlight("breadth");
        }
    }

    private static Breadth fetchBreadthInner() throws Exception {
        // 涨/平/跌家数：东财指数行情 f104(涨)/f105(跌)/f106(平)，沪深京三个指数相加。
        // 唯一来源，单次请求；被限流/断开就返回 null（不取涨停跌停池，也不做多次请求的备用源）。
        final String body = httpGetText(
                "https://push2.eastmoney.com/api/qt/ulist.np/get?ut=" + EM_UT
                        + "&fltt=2&invt=2&deflt=1&pn=1&pz=20&po=1&np=1"
                        + "&secids=1.000001,0.399001,0.899050&fields=f104,f105,f106",
                "https://quote.eastmoney.com/", false, EM_HEADERS);
        final JSONObject o = new JSONObject(body);
        final JSONObject data = o.optJSONObject("data");
        final JSONArray diff = data == null ? null : data.optJSONArray("diff");
        if (diff == null || diff.length() == 0) return null;
        int up = 0, down = 0, flat = 0;
        for (int i = 0; i < diff.length(); i++) {
            final JSONObject q = diff.optJSONObject(i);
            if (q == null) continue;
            up += q.optInt("f104");
            down += q.optInt("f105");
            flat += q.optInt("f106");
        }
        if (up <= 0 && down <= 0) return null;
        final Breadth br = new Breadth();
        br.up = up;
        br.down = down;
        br.flat = flat;
        br.total = up + down + flat;
        br.at = System.currentTimeMillis();
        return br;
    }

    public static void saveBreadth(Context ctx, Breadth br) {
        if (br == null) return;
        spPutStamped(ctx, "breadth", breadthLine(br, true));
    }

    public static Breadth loadBreadth(Context ctx) {
        String s = sp(ctx).getString("breadth", "");
        if (s == null || s.isEmpty()) return null;
        String[] f = s.split(",");
        if (f.length < 4) return null;
        try {
            Breadth br = new Breadth();
            br.total = Integer.parseInt(f[0]);
            br.up = Integer.parseInt(f[1]);
            br.flat = Integer.parseInt(f[2]);
            br.down = Integer.parseInt(f[3]);
            br.at = cacheAt(ctx, "breadth");       // 这份缓存是什么时候写的
            return br;
        } catch (Exception e) {
            return null;
        }
    }

    private static String breadthLine(Breadth br, boolean withDist) {
        StringBuilder sb = new StringBuilder();
        sb.append(br.total).append(',').append(br.up).append(',').append(br.flat).append(',')
                .append(br.down);
        return sb.toString();
    }


    // ---- 上证分时落盘缓存（接口失败时兜底读上一帧；同样带更新时间） ----

    public static void saveIndexTrend(Context context, float[] prices) {
        if (prices == null || prices.length == 0) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < prices.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(prices[i]);
        }
        spPutStamped(context, "index_trend", sb.toString());
    }

    public static long loadIndexTrendAt(Context context) {
        return cacheAt(context, "index_trend");
    }

    public static float[] loadIndexTrend(Context context) {
        String s = context.getSharedPreferences(AuroraWallpaperService.PREFS, Context.MODE_PRIVATE)
                .getString("index_trend", "");
        if (s.isEmpty()) return null;
        String[] parts = s.split(",");
        float[] out = new float[parts.length];
        int k = 0;
        for (String p : parts) {
            try {
                out[k++] = Float.parseFloat(p);
            } catch (Exception ignored) {
            }
        }
        if (k == 0) return null;
        if (k < out.length) {
            float[] cut = new float[k];
            System.arraycopy(out, 0, cut, 0, k);
            out = cut;
        }
        return out;
    }
}
