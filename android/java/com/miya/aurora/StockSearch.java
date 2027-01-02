package com.miya.aurora;

import static com.miya.aurora.MarketMath.*;
import static com.miya.aurora.StockHttp.*;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/** 代码归一化、联想补全（腾讯 smartbox）、全市场名称表模糊搜索。 */
final class StockSearch {

    private StockSearch() {
    }

    /** Accepts 600519 / sz000001 / sh600519 / 1.600519 and returns sh600519-style id (or null). */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toLowerCase(Locale.US).replace(" ", "");
        if (s.isEmpty()) return null;
        String prefix = null;
        String code = null;
        if (s.startsWith("sh") || s.startsWith("sz") || s.startsWith("bj")) {
            prefix = s.substring(0, 2);
            code = s.substring(2);
        } else if (s.matches("[012]\\.[0-9]{6}")) {
            prefix = s.charAt(0) == '1' ? "sh" : "sz";
            code = s.substring(2);
        } else if (s.matches("[0-9]{6}")) {
            code = s;
            char c = code.charAt(0);
            if (c == '6' || c == '9' || c == '5') prefix = "sh";
            else if (c == '4' || c == '8') prefix = "bj";
            else prefix = "sz";
        }
        if (prefix == null || code == null || !code.matches("[0-9]{6}")) return null;
        return prefix + code;
    }

    public static final class Suggest {
        public String secid;
        public String name;
        public String pinyin;
        public String type;
        public int score;
        public boolean isEtf() {
            return type != null && type.startsWith("ETF");
        }
        public boolean isLof() {
            return type != null && type.startsWith("LOF");
        }
        /** 类型标签：ETF / LOF / 留空（普通股票） */
        public String typeLabel() {
            if (isEtf()) return "ETF";
            if (isLof()) return "LOF";
            return "";
        }
    }

    static String unescapeUnicode(String s) {
        if (s == null || s.indexOf("\\u") < 0) return s;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 5 < s.length() && s.charAt(i + 1) == 'u') {
                try {
                    sb.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16));
                    i += 5;
                    continue;
                } catch (Exception ignored) {
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** smartbox 单次请求（含股票 GB* 与 ETF/LOF 基金），返回原始候选。 */
    static void smartboxInto(String key, java.util.LinkedHashMap<String, Suggest> pool) {
        if (key == null || key.trim().isEmpty()) return;
        try {
            String url = "https://smartbox.gtimg.cn/s3/?v=2&q="
                    + java.net.URLEncoder.encode(key.trim(), "UTF-8") + "&t=all";
            String body = httpGetText(url, null, false);
            int i = body.indexOf('"');
            int j = body.lastIndexOf('"');
            if (i < 0 || j <= i) return;
            String payload = body.substring(i + 1, j);
            for (String it : payload.split("\\^")) {
                String[] f = it.split("~");
                if (f.length < 5) continue;
                String type = f[4];
                final boolean okType = type.startsWith("GP") || type.startsWith("ETF")
                        || type.startsWith("LOF");
                if (!okType) continue;
                String mk = f[0];
                if (!(mk.equals("sh") || mk.equals("sz") || mk.equals("bj"))) continue;
                String secid = mk + f[1];
                if (pool.containsKey(secid)) continue;
                Suggest sg = new Suggest();
                sg.secid = secid;
                sg.name = unescapeUnicode(f[2]);
                sg.pinyin = f[3];
                sg.type = type;
                pool.put(secid, sg);
                if (pool.size() >= 80) return;
            }
        } catch (Exception ignored) {
        }
    }

    /** 查询串 -> 变形（原串、空格分词、中文/字母/数字各段），用于非连续（模糊）匹配的召回。 */
    static java.util.List<String> queryVariants(String q) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        String raw = q.trim();
        if (!raw.isEmpty()) set.add(raw);
        for (String t : raw.split("\\s+")) if (!t.isEmpty()) set.add(t);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[\\u4e00-\\u9fa5]+|[a-zA-Z]+|[0-9]+").matcher(raw);
        while (m.find()) {
            set.add(m.group());
            if (set.size() >= 6) break;
        }
        return new ArrayList<String>(set);
    }

    static String classifySecid(String secid) {
        if (secid == null || secid.length() < 5) return "GP-A";
        String mk = secid.substring(0, 2);
        String code = secid.substring(2);
        if (mk.equals("sh")) {
            if (code.startsWith("51") || code.startsWith("56") || code.startsWith("58")) return "ETF";
            if (code.startsWith("50") || code.startsWith("52")) return "LOF";
            if (code.startsWith("5")) return "基金";
        } else if (mk.equals("sz")) {
            if (code.startsWith("159")) return "ETF";
            if (code.startsWith("16") || code.startsWith("18")) return "LOF";
            if (code.startsWith("15")) return "基金";
        }
        return "GP-A";
    }

    static boolean isFundSecid(String secid) {
        return !"GP-A".equals(classifySecid(secid));
    }

    static int scoreSuggest(Suggest sg, String rawQuery) {
        String q = rawQuery.replace(" ", "").toLowerCase(java.util.Locale.US);
        if (q.isEmpty()) return -1;
        String code = sg.secid.length() > 2 ? sg.secid.substring(2) : sg.secid;
        String nm = sg.name == null ? "" : sg.name.toLowerCase(java.util.Locale.US);
        String py = sg.pinyin == null ? "" : sg.pinyin.toLowerCase(java.util.Locale.US);
        if (code.equals(q)) return 10000;
        if (code.startsWith(q)) return 9000 - code.length();
        if (nm.equals(q)) return 8800;
        if (nm.startsWith(q)) return 8600 - nm.length();
        if (nm.contains(q)) return 8200 - nm.indexOf(q) - nm.length();
        if (py.equals(q)) return 8000;
        if (py.startsWith(q)) return 7800 - py.length();
        if (py.contains(q)) return 7400 - py.indexOf(q) - py.length();
        int iN = subsequenceStart(nm, q);
        if (iN >= 0) return 6000 - iN * 4 - nm.length();     // 中文模糊（如「沪300」→ 沪深300ETF…）
        int iP = subsequenceStart(py, q);
        if (iP >= 0) return 5200 - iP * 4 - py.length();     // 拼音模糊
        int iC = subsequenceStart(code, q);
        if (iC >= 0) return 4200 - iC * 4;                   // 代码模糊
        return -1;
    }

    // ---------- 全市场名称表（股票 + ETF，新浪列表接口）：给"非连续模糊搜索"当底库 ----------
    static final String SEARCH_UNI_FILE = "search_universe.tsv";
    static volatile java.util.List<String[]> SEARCH_UNI = null;
    static volatile boolean SEARCH_UNI_LOADING = false;

    /** 预热/刷新全市场名称表：有缓存先立刻用，过期则后台重拉；完成后回调（UI 线程会重新搜一次）。 */
    public static void ensureSearchUniverse(final Context c, final Runnable onReady) {
        final java.io.File f = new java.io.File(c.getFilesDir(), SEARCH_UNI_FILE);
        if (SEARCH_UNI != null && System.currentTimeMillis() - f.lastModified() < 5L * 24 * 3600 * 1000L) {
            if (onReady != null) onReady.run();
            return;
        }
        if (SEARCH_UNI_LOADING) return;
        SEARCH_UNI_LOADING = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    java.util.List<String[]> uni = readUniverseFile(f);
                    if (!uni.isEmpty()) {
                        SEARCH_UNI = uni;
                        if (onReady != null) onReady.run();
                    }
                    if (uni.isEmpty() || System.currentTimeMillis() - f.lastModified() > 5L * 24 * 3600 * 1000L) {
                        java.util.List<String[]> fresh = downloadUniverse();
                        if (fresh.size() > 500) {
                            SEARCH_UNI = fresh;
                            writeUniverseFile(f, fresh);
                            if (onReady != null) onReady.run();
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    SEARCH_UNI_LOADING = false;
                }
            }
        }, "universe").start();
    }

    static java.util.List<String[]> readUniverseFile(java.io.File f) {
        java.util.List<String[]> out = new java.util.ArrayList<String[]>();
        if (!f.exists() || f.length() < 100) return out;
        java.io.BufferedReader br = null;
        try {
            br = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(f), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                int t = line.indexOf('\t');
                if (t <= 2) continue;
                out.add(new String[]{line.substring(0, t), line.substring(t + 1)});
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (br != null) br.close(); } catch (Exception ignored) {}
        }
        return out;
    }

    static void writeUniverseFile(java.io.File f, java.util.List<String[]> rows) {
        java.io.BufferedWriter bw = null;
        try {
            java.io.File tmp = new java.io.File(f.getAbsolutePath() + ".tmp");
            bw = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                    new java.io.FileOutputStream(tmp), "UTF-8"));
            for (String[] r : rows) {
                bw.write(r[0]);
                bw.write('\t');
                bw.write(r[1]);
                bw.newLine();
            }
            bw.flush();
            bw.close();
            bw = null;
            if (f.exists()) f.delete();
            tmp.renameTo(f);
        } catch (Throwable ignored) {
        } finally {
            try { if (bw != null) bw.close(); } catch (Exception ignored) {}
        }
    }

    static int nodeCount(String node) {
        try {
            String u = "https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
                    + "Market_Center.getHQNodeStockCount?node=" + node;
            String b = httpGetText(u, "https://finance.sina.com.cn/", false).trim().replace("\"", "");
            return Integer.parseInt(b.trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    static void parseSinaPage(String body, java.util.List<String[]> out) {
        if (body == null) return;
        String[] objs = body.split("\\{\"symbol\":");
        for (int i = 1; i < objs.length; i++) {
            String o = objs[i];
            int st = o.startsWith("\"") ? 1 : 0;
            int e = o.indexOf('"', st);
            if (e <= st + 1) continue;
            String sym = o.substring(st, e);
            int ni = o.indexOf("\"name\":\"");
            if (ni < 0) continue;
            int ns = ni + 8;
            int ne = o.indexOf('"', ns);
            if (ne <= ns) continue;
            String nm = unescapeUnicode(o.substring(ns, ne));
            if (nm.isEmpty()) continue;
            out.add(new String[]{sym, nm});
        }
    }

    /** 新浪列表接口分页（每页 100）并行拉全市场 A 股 + ETF。 */
    static java.util.List<String[]> downloadUniverse() {
        final java.util.List<String[]> out = java.util.Collections.synchronizedList(new java.util.ArrayList<String[]>());
        final java.util.List<String> jobs = new java.util.ArrayList<String>();
        int an = nodeCount("hs_a");
        int en = nodeCount("etf_hq_fund");
        for (int p = 1; p <= Math.min(70, (an + 99) / 100); p++) jobs.add("hs_a:" + p);
        for (int p = 1; p <= Math.min(30, (en + 99) / 100); p++) jobs.add("etf_hq_fund:" + p);
        if (jobs.isEmpty()) return out;
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            java.util.List<java.util.concurrent.Future<?>> fs = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (final String job : jobs) {
                fs.add(ex.submit(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            int c = job.indexOf(':');
                            String node = job.substring(0, c);
                            String page = job.substring(c + 1);
                            String u = "https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
                                    + "Market_Center.getHQNodeData?page=" + page + "&num=100&sort=symbol&asc=1&node=" + node;
                            parseSinaPage(httpGetText(u, "https://finance.sina.com.cn/", false), out);
                        } catch (Throwable ignored) {
                        }
                    }
                }));
            }
            for (java.util.concurrent.Future<?> fu : fs) {
                try { fu.get(25, java.util.concurrent.TimeUnit.SECONDS); } catch (Throwable ignored) {}
            }
        } finally {
            ex.shutdownNow();
        }
        return out;
    }

    /** 单个 token 只按名称/拼音/代码匹配（不做分类词联想）。 */
    static int scoreToken(Suggest sg, String token) {
        return scoreSuggest(sg, token);
    }

    static java.util.List<String> tokenizeQuery(String raw) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[\\u4e00-\\u9fa5]+|[a-zA-Z]+|[0-9]+").matcher(raw);
        while (m.find()) set.add(m.group());
        if (set.isEmpty() && !raw.trim().isEmpty()) set.add(raw.trim());
        return new java.util.ArrayList<String>(set);
    }

    /** 搜索股票 / ETF：支持名称、拼音、代码，以及非连续模糊匹配（沪300 → 沪深300ETF）。 */
    public static List<Suggest> search(Context c, String q) throws IOException {
        List<Suggest> out = new ArrayList<Suggest>();
        if (q == null) return out;
        String raw = q.trim();
        if (raw.isEmpty()) return out;
        if (c != null) ensureSearchUniverse(c, null);
        java.util.LinkedHashMap<String, Suggest> pool = new java.util.LinkedHashMap<String, Suggest>();
        for (String variant : queryVariants(raw)) smartboxInto(variant, pool);
        // 本地全市场底库：非连续模糊匹配（股票 + ETF）
        final java.util.List<String[]> uni = SEARCH_UNI;
        if (uni != null) {
            for (String[] r : uni) {
                if (pool.containsKey(r[0])) continue;
                Suggest sg = new Suggest();
                sg.secid = r[0];
                sg.name = r[1];
                sg.pinyin = "";
                sg.type = classifySecid(r[0]);
                pool.put(r[0], sg);
            }
        }
        final String q0 = raw;
        final java.util.List<String> tokens = tokenizeQuery(raw);
        java.util.ArrayList<Suggest> scored = new java.util.ArrayList<Suggest>();
        for (Suggest sg : pool.values()) {
            int sc = scoreSuggest(sg, q0);
            if (sc >= 0) {
                sc += 5000;   // 整串命中最优先
            } else {
                // 分词兜底：「宽基etf」这类分类词 + 类型词，逐 token 匹配（含同义词），部分命中也有候选
                int hit = 0, sum = 0;
                for (String tk : tokens) {
                    int ts = scoreToken(sg, tk);
                    if (ts >= 0) { hit++; sum += Math.min(ts, 4000); }
                }
                // 只认「所有词都按名称/拼音/代码命中」，不做分类联想、不给部分命中的宽泛候选
                if (hit > 0 && hit == tokens.size()) sc = 3800 + sum / hit;
            }
            if (sc < 0) continue;
            sg.score = sc;
            if (sg.isEtf()) sg.score += 400;          // 同名/近名时 ETF 优先于 LOF
            else if (sg.isLof()) sg.score += 60;
            scored.add(sg);
        }
        java.util.Collections.sort(scored, new java.util.Comparator<Suggest>() {
            @Override
            public int compare(Suggest a, Suggest b) {
                if (a.score != b.score) return b.score - a.score;
                return a.secid.compareTo(b.secid);
            }
        });
        for (Suggest sg : scored) {
            out.add(sg);
            if (out.size() >= 12) break;
        }
        return out;
    }

    public static List<Suggest> search(String q) throws IOException {
        return search(null, q);
    }
}
