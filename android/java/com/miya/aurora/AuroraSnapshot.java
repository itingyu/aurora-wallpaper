package com.miya.aurora;

/**
 * 一帧画面数据的快照：渲染器在锁内 captureSnapshot()（只拷引用，微秒级），
 * 锁外用 toJson() 序列化 —— 序列化再大也不挡渲染线程。
 */
final class AuroraSnapshot {

    float[] trend;
    float trendPct;
    boolean hasTpct;
    boolean preopenStale;
    String[] stats;
    float prevClose;
    int brUp = -1, brFlat = -1, brDown = -1;
    /** 情绪 / 行业榜 / 概念榜 各自的更新时间：恢复后判断「还新不新鲜」用。 */
    long brAt, secAt, conAt;
    /** 这份快照的写入（更新）时间（毫秒）：闭市后判断「是不是收盘之后抓的」用。 */
    long at;
    StockApi.Quote[] indexGrid;
    StockApi.Quote indexLive;
    StockApi.Sector[] sectorList;
    StockApi.Sector[] conceptList;
    StockApi.Quote[] watchList;
    java.util.HashMap<String, float[]> trendById = new java.util.HashMap<String, float[]>();
    java.util.HashMap<String, float[]> maById = new java.util.HashMap<String, float[]>();
    java.util.List<StockApi.Bar> dayBars;
    java.util.List<StockApi.Bar> weekBars;
    java.util.List<StockApi.Bar> fiveBars;
    java.util.HashMap<String, java.util.List<StockApi.Bar>> barsById =
            new java.util.HashMap<String, java.util.List<StockApi.Bar>>();

    

    private static String nz(String v) {
        return v == null ? "" : v.replace('|', '/');
    }

    private static String qLine(StockApi.Quote q) {
        StringBuilder sb = new StringBuilder();
        sb.append(nz(q.secid)).append('|').append(nz(q.code)).append('|').append(nz(q.name)).append('|')
                .append(q.price).append('|').append(q.prevClose).append('|').append(q.pct).append('|')
                .append(q.change).append('|').append(q.open).append('|').append(q.high).append('|')
                .append(q.low).append('|').append(q.volume).append('|').append(q.amount).append('|')
                .append(q.amplitude).append('|').append(q.turnover).append('|').append(q.volRatio).append('|')
                .append(q.pe).append('|').append(q.pb).append('|').append(q.totalCap).append('|')
                .append(q.floatCap).append('|').append(q.avgPrice).append('|').append(nz(q.time)).append('|')
                .append(q.outer).append('|').append(q.inner)
                .append('|').append(q.limitUp).append('|').append(q.limitDown);
        for (int k = 0; k < 5; k++) sb.append('|').append(q.bidP != null && k < q.bidP.length ? q.bidP[k] : 0d);
        for (int k = 0; k < 5; k++) sb.append('|').append(q.bidV != null && k < q.bidV.length ? q.bidV[k] : 0d);
        for (int k = 0; k < 5; k++) sb.append('|').append(q.askP != null && k < q.askP.length ? q.askP[k] : 0d);
        for (int k = 0; k < 5; k++) sb.append('|').append(q.askV != null && k < q.askV.length ? q.askV[k] : 0d);
        sb.append('|').append(nz(q.day));
        return sb.toString();
    }

    private static StockApi.Quote qFrom(String line) {
        try {
            String[] f = line.split("\\|", -1);
            if (f.length < 43) return null;
            StockApi.Quote q = new StockApi.Quote();
            q.secid = f[0];
            q.code = f[1];
            q.name = f[2];
            q.price = Double.parseDouble(f[3]);
            q.prevClose = Double.parseDouble(f[4]);
            q.pct = Double.parseDouble(f[5]);
            q.change = Double.parseDouble(f[6]);
            q.open = Double.parseDouble(f[7]);
            q.high = Double.parseDouble(f[8]);
            q.low = Double.parseDouble(f[9]);
            q.volume = Double.parseDouble(f[10]);
            q.amount = Double.parseDouble(f[11]);
            q.amplitude = Double.parseDouble(f[12]);
            q.turnover = Double.parseDouble(f[13]);
            q.volRatio = Double.parseDouble(f[14]);
            q.pe = Double.parseDouble(f[15]);
            q.pb = Double.parseDouble(f[16]);
            q.totalCap = Double.parseDouble(f[17]);
            q.floatCap = Double.parseDouble(f[18]);
            q.avgPrice = Double.parseDouble(f[19]);
            q.time = f[20];
            q.outer = Double.parseDouble(f[21]);
            q.inner = Double.parseDouble(f[22]);
            q.bidP = new double[]{Double.parseDouble(f[23]), Double.parseDouble(f[24]), Double.parseDouble(f[25]), Double.parseDouble(f[26]), Double.parseDouble(f[27])};
            q.bidV = new double[]{Double.parseDouble(f[28]), Double.parseDouble(f[29]), Double.parseDouble(f[30]), Double.parseDouble(f[31]), Double.parseDouble(f[32])};
            q.askP = new double[]{Double.parseDouble(f[33]), Double.parseDouble(f[34]), Double.parseDouble(f[35]), Double.parseDouble(f[36]), Double.parseDouble(f[37])};
            q.askV = new double[]{Double.parseDouble(f[38]), Double.parseDouble(f[39]), Double.parseDouble(f[40]), Double.parseDouble(f[41]), Double.parseDouble(f[42])};
            if (f.length > 43 && f[43].length() >= 10) q.day = f[43].substring(0, 10);
            if (f.length > 44) q.limitUp = Double.parseDouble(f[44]);      // 旧快照没有这两项 → 0
            if (f.length > 45) q.limitDown = Double.parseDouble(f[45]);
            return q;
        } catch (Exception e) {
            return null;
        }
    }

    private static org.json.JSONArray qArr(StockApi.Quote[] list) {
        org.json.JSONArray a = new org.json.JSONArray();
        if (list == null) return a;
        for (int i = 0; i < list.length; i++) {
            if (list[i] != null) a.put(qLine(list[i]));
        }
        return a;
    }

    private static StockApi.Quote[] qArrFrom(org.json.JSONArray a) {
        if (a == null || a.length() == 0) return null;
        java.util.List<StockApi.Quote> out = new java.util.ArrayList<StockApi.Quote>();
        for (int i = 0; i < a.length(); i++) {
            StockApi.Quote q = qFrom(a.optString(i, ""));
            if (q != null) out.add(q);
        }
        if (out.isEmpty()) return null;
        return out.toArray(new StockApi.Quote[0]);
    }

    private static String barLine(StockApi.Bar b) {
        return nz(b.day) + ',' + b.o + ',' + b.h + ',' + b.l + ',' + b.c;
    }

    private static StockApi.Bar barFrom(String line) {
        try {
            int k = line.lastIndexOf(',');
            int j = line.lastIndexOf(',', k - 1);
            int i = line.lastIndexOf(',', j - 1);
            int h = line.lastIndexOf(',', i - 1);
            if (h <= 0) return null;
            StockApi.Bar b = new StockApi.Bar();
            b.day = line.substring(0, h);
            b.o = Float.parseFloat(line.substring(h + 1, i));
            b.h = Float.parseFloat(line.substring(i + 1, j));
            b.l = Float.parseFloat(line.substring(j + 1, k));
            b.c = Float.parseFloat(line.substring(k + 1));
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    private static org.json.JSONArray barArr(java.util.List<StockApi.Bar> bars) {
        org.json.JSONArray a = new org.json.JSONArray();
        if (bars == null) return a;
        for (int i = 0; i < bars.size(); i++) {
            if (bars.get(i) != null) a.put(barLine(bars.get(i)));
        }
        return a;
    }

    private static java.util.List<StockApi.Bar> barArrFrom(org.json.JSONArray a) {
        if (a == null || a.length() == 0) return null;
        java.util.List<StockApi.Bar> out = new java.util.ArrayList<StockApi.Bar>();
        for (int i = 0; i < a.length(); i++) {
            StockApi.Bar b = barFrom(a.optString(i, ""));
            if (b != null) out.add(b);
        }
        return out.isEmpty() ? null : out;
    }

    private static org.json.JSONObject f2Map(java.util.Map<String, float[]> m) {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            for (java.util.Map.Entry<String, float[]> e : m.entrySet()) {
                org.json.JSONArray a = new org.json.JSONArray();
                float[] v = e.getValue();
                if (v != null) for (int i = 0; i < v.length; i++) a.put((double) v[i]);
                o.put(e.getKey(), a);
            }
        } catch (Throwable ignored) {
        }
        return o;
    }

    private static java.util.HashMap<String, float[]> f2MapFrom(org.json.JSONObject o) {
        java.util.HashMap<String, float[]> m = new java.util.HashMap<String, float[]>();
        if (o == null) return m;
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            org.json.JSONArray a = o.optJSONArray(k);
            if (a == null) continue;
            float[] v = new float[a.length()];
            for (int i = 0; i < a.length(); i++) v[i] = (float) a.optDouble(i, 0d);
            m.put(k, v);
        }
        return m;
    }

    private static org.json.JSONObject barsMapToJson(java.util.Map<String, java.util.List<StockApi.Bar>> m) {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            for (java.util.Map.Entry<String, java.util.List<StockApi.Bar>> e : m.entrySet()) {
                o.put(e.getKey(), barArr(e.getValue()));
            }
        } catch (Throwable ignored) {
        }
        return o;
    }

    private static java.util.HashMap<String, java.util.List<StockApi.Bar>> barsMapFrom(org.json.JSONObject o) {
        java.util.HashMap<String, java.util.List<StockApi.Bar>> m =
                new java.util.HashMap<String, java.util.List<StockApi.Bar>>();
        if (o == null) return m;
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            java.util.List<StockApi.Bar> b = barArrFrom(o.optJSONArray(k));
            if (b != null && b.size() > 1) m.put(k, b);
        }
        return m;
    }

    private static org.json.JSONArray f2Arr(float[][] v) {
        org.json.JSONArray a = new org.json.JSONArray();
        if (v == null) return a;
        try {
            for (int i = 0; i < v.length; i++) {
                org.json.JSONArray row = new org.json.JSONArray();
                if (v[i] != null) for (int j = 0; j < v[i].length; j++) row.put((double) v[i][j]);
                a.put(row);
            }
        } catch (Throwable ignored) {
        }
        return a;
    }

    private static float[][] f2From(org.json.JSONArray a) {
        if (a == null || a.length() == 0) return null;
        float[][] out = new float[a.length()][];
        for (int i = 0; i < out.length; i++) out[i] = fFrom(a.optJSONArray(i));
        return out;
    }

    private static float[] fFrom(org.json.JSONArray a) {
        if (a == null) return null;
        float[] out = new float[a.length()];
        for (int i = 0; i < out.length; i++) out[i] = (float) a.optDouble(i, 0);
        return out;
    }

    /** 当前画面数据 → JSON（冷启动先出图用）。 */
    public String toJson() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            if (trend != null) {
                org.json.JSONArray a = new org.json.JSONArray();
                for (int i = 0; i < trend.length; i++) a.put((double) trend[i]);
                o.put("trend", a);
            }
            o.put("tpct", (double) trendPct);
            if (preopenStale) o.put("stale", true);
            if (stats != null) {
                org.json.JSONArray a = new org.json.JSONArray();
                for (int i = 0; i < stats.length; i++) a.put(nz(stats[i]));
                o.put("stats", a);
            }
            if (prevClose > 0f) o.put("pc", (double) prevClose);
            if (brAt > 0L || brUp >= 0) {      // 涨跌家数缺、只有涨停/跌停时也存
                org.json.JSONObject b = new org.json.JSONObject();
                b.put("u", brUp);
                b.put("f", brFlat);
                b.put("d", brDown);
                if (brAt > 0L) b.put("at", brAt);
                o.put("br", b);
            }
            o.put("at", at);
            if (indexGrid != null) o.put("idx", qArr(indexGrid));
            if (indexLive != null) o.put("iq", qLine(indexLive));
            if (sectorList != null) o.put("sec", secArr(sectorList));
            if (conceptList != null) o.put("con", secArr(conceptList));
            if (secAt > 0L) o.put("secAt", secAt);
            if (conAt > 0L) o.put("conAt", conAt);
            if (watchList != null) o.put("wq", qArr(watchList));
            if (!trendById.isEmpty()) o.put("wtrm", f2Map(trendById));
            if (!maById.isEmpty()) o.put("wmam", f2Map(maById));
            if (dayBars != null) o.put("db", barArr(dayBars));
            if (weekBars != null) o.put("wk", barArr(weekBars));
            if (fiveBars != null) o.put("fv", barArr(fiveBars));
            if (!barsById.isEmpty()) o.put("wbarm", barsMapToJson(barsById));
            return o.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static org.json.JSONArray secArr(StockApi.Sector[] list) {
        org.json.JSONArray a = new org.json.JSONArray();
        for (int i = 0; i < list.length; i++) {
            if (list[i] != null) a.put(list[i].encode());
        }
        return a;
    }

    private static StockApi.Sector[] secArrFrom(org.json.JSONArray a) {
        if (a == null || a.length() == 0) return null;
        java.util.List<StockApi.Sector> out = new java.util.ArrayList<StockApi.Sector>();
        for (int i = 0; i < a.length(); i++) {
            final StockApi.Sector se = StockApi.Sector.decode(a.optString(i, ""));
            if (se != null && !se.isLegacy()) out.add(se);   // 旧源快照（东财）不再沿用
        }
        return out.isEmpty() ? null : out.toArray(new StockApi.Sector[0]);
    }

    private static org.json.JSONArray bar2Arr(java.util.List<java.util.List<StockApi.Bar>> v) {
        org.json.JSONArray a = new org.json.JSONArray();
        for (int i = 0; i < v.size(); i++) a.put(barArr(v.get(i)));
        return a;
    }

    private static java.util.List<java.util.List<StockApi.Bar>> bar2From(org.json.JSONArray a) {
        if (a == null || a.length() == 0) return null;
        java.util.List<java.util.List<StockApi.Bar>> out = new java.util.ArrayList<java.util.List<StockApi.Bar>>();
        for (int i = 0; i < a.length(); i++) out.add(barArrFrom(a.optJSONArray(i)));
        return out;
    }


    /** 解析失败返回 null；缺字段保持原值（用 has* / -1 表示「没给」）。 */
    static AuroraSnapshot parse(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            final AuroraSnapshot s = new AuroraSnapshot();
            s.trend = fFrom(o.optJSONArray("trend"));
            s.hasTpct = o.has("tpct");
            s.trendPct = (float) o.optDouble("tpct", 0);
            s.preopenStale = o.optBoolean("stale", false);
            org.json.JSONArray sa = o.optJSONArray("stats");
            if (sa != null && sa.length() > 0) {
                String[] st = new String[sa.length()];
                for (int i = 0; i < st.length; i++) st[i] = sa.optString(i, "");
                s.stats = st;
            }
            final float pc = (float) o.optDouble("pc", 0);
            if (pc > 0f) s.prevClose = pc;
            final org.json.JSONObject b = o.optJSONObject("br");
            if (b != null) {
                s.brUp = b.optInt("u", -1);
                s.brFlat = b.optInt("f", -1);
                s.brDown = b.optInt("d", -1);
                s.brAt = b.optLong("at", 0L);

            }
            s.at = o.optLong("at", 0L);
            s.indexGrid = qArrFrom(o.optJSONArray("idx"));
            final String iqLine = o.optString("iq", null);
            if (iqLine != null) s.indexLive = qFrom(iqLine);
            s.sectorList = secArrFrom(o.optJSONArray("sec"));
            s.conceptList = secArrFrom(o.optJSONArray("con"));
            s.secAt = o.optLong("secAt", 0L);
            s.conAt = o.optLong("conAt", 0L);
            s.watchList = qArrFrom(o.optJSONArray("wq"));
            s.trendById = f2MapFrom(o.optJSONObject("wtrm"));
            s.maById = f2MapFrom(o.optJSONObject("wmam"));
            s.dayBars = barArrFrom(o.optJSONArray("db"));
            s.weekBars = barArrFrom(o.optJSONArray("wk"));
            s.fiveBars = barArrFrom(o.optJSONArray("fv"));
            s.barsById = barsMapFrom(o.optJSONObject("wbarm"));
            return s;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
