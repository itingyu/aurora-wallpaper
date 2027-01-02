package com.miya.aurora;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.dankito.readability4j.Article;
import net.dankito.readability4j.Readability4J;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Tag;

/**
 * 抓网页 → 简化版 readability（挑正文容器、去导航/评论/推荐）→ Markdown。
 * 纯 Java、零依赖；HTML 用容错标签树解析（不要求 well-formed），只服务于弹框看正文。
 */
final class ArticleReader {

    private ArticleReader() {
    }

    // ------------------------------------------------------------------ 网络

    /** 抓 HTML（8s 连接 / 10s 读超时；最多读 600KB；不解压以外的花活）。失败返回 ""。 */
    // 反爬/节流：和行情共用 StockHttp 的按域 pace（最小间隔 + 抖动），再加本类自己的节制。
    private static final long CACHE_TTL_MS = 15 * 60 * 1000L;
    private static final int CACHE_MAX = 24;
    private static final java.util.LinkedHashMap<String, Object[]> CACHE =
            new java.util.LinkedHashMap<String, Object[]>(32, 0.75f, true);
    private static final java.util.HashMap<String, Long> HOST_COOL = new java.util.HashMap<String, Long>();
    private static final Object NET_LOCK = new Object();
    private static long lastFetchAt = 0L;
    private static final long GLOBAL_GAP_MS = 1500L;   // 两次正文抓取之间的全局最小间隔

    /**
     * 抓 HTML。反爬措施：
     * - 先 StockHttp.pace(host)（按域最小间隔 + 抖动，与行情请求共享节奏表），再全局 1.5s 间隔；
     * - 只抓 http/https；某域名被 403/429/503 拒过 → 冷却 60s 不再碰；
     * - 桌面 UA + zh-CN + Referer 指向该站根 + Accept-Encoding: gzip（按 gzip 解压）；
     * - 只读 600KB 以内，7s 连接 / 9s 读超时，失败直接返回 ""，不重试不空转。
     */
    static String fetchHtml(String url) {
        if (url == null) return "";
        final String u = url.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) return "";
        String host;
        try {
            host = new URL(u).getHost();
        } catch (Throwable t) {
            return "";
        }
        if (host == null || host.isEmpty()) return "";
        final String scheme = u.startsWith("https://") ? "https" : "http";
        synchronized (NET_LOCK) {
            final long now = System.currentTimeMillis();
            final Long cool = HOST_COOL.get(host);
            if (cool != null && cool > now) return "";
            try {
                StockHttp.pace(host);
            } catch (Throwable ignored) {
            }
            final long wait = lastFetchAt + GLOBAL_GAP_MS - System.currentTimeMillis();
            if (wait > 0) {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return "";
                }
            }
            lastFetchAt = System.currentTimeMillis();
        }
        HttpURLConnection c = null;
        InputStream in = null;
        try {
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(7000);
            c.setReadTimeout(9000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", StockHttp.UA);
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            c.setRequestProperty("Accept-Encoding", "gzip");
            c.setRequestProperty("Referer", scheme + "://" + host + "/");
            c.setRequestProperty("Connection", "close");
            final int code = c.getResponseCode();
            if (code == 403 || code == 429 || code == 503) {
                HOST_COOL.put(host, System.currentTimeMillis() + 60000L);
                return "";
            }
            if (code < 200 || code >= 400) return "";
            in = c.getInputStream();
            if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new java.util.zip.GZIPInputStream(in);
            ByteArrayOutputStream bo = new ByteArrayOutputStream(65536);
            byte[] buf = new byte[16384];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                total += n;
                if (total > 600_000) break;
            }
            String cs = c.getContentType();
            String charset = "UTF-8";
            if (cs != null) {
                Matcher m = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE).matcher(cs);
                if (m.find()) charset = m.group(1);
            }
            try {
                return new String(bo.toByteArray(), charset);
            } catch (Throwable t) {
                return new String(bo.toByteArray(), "UTF-8");
            }
        } catch (Throwable t) {
            return "";
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignored) {
            }
            if (c != null) c.disconnect();
        }
    }

    /**
     * 弹框取正文的入口：同 URL 15 分钟缓存（LRU 24 条），抓不到/提取不到就用 fallback（item.body）。
     */
    static String loadMarkdown(String url, String fallback) {
        final String key = url == null ? "" : url.trim();
        if (!key.isEmpty()) {
            synchronized (CACHE) {
                Object[] e = CACHE.get(key);
                if (e != null && System.currentTimeMillis() - (Long) e[1] < CACHE_TTL_MS) return (String) e[0];
            }
        }
        String md = "";
        if (!key.isEmpty()) {
            String html = fetchHtml(key);
            if (!html.isEmpty()) md = readableMarkdown(html, key);
        }
        if (md == null || md.trim().length() < 40) {
            md = fallback == null ? "" : fallback.trim();
        } else if (!key.isEmpty()) {
            synchronized (CACHE) {
                CACHE.put(key, new Object[]{md, System.currentTimeMillis()});
                while (CACHE.size() > CACHE_MAX) {
                    java.util.Iterator<String> it = CACHE.keySet().iterator();
                    if (it.hasNext()) {
                        it.next();
                        it.remove();
                    }
                }
            }
        }
        return md;
    }

    // ------------------------------------------------------------------ DOM

    static final class Node {
        final String tag;       // 小写；文本节点为 "#t"
        final String attrs;     // 原始属性串
        final Node parent;
        final List<Object> kids = new ArrayList<Object>();   // Node 或 String（文本）
        String text;            // 文本节点内容

        Node(String tag, String attrs, Node parent) {
            this.tag = tag;
            this.attrs = attrs;
            this.parent = parent;
        }
    }

    private static final String[] VOID = {"br", "img", "hr", "meta", "link", "input", "area", "base",
            "col", "embed", "source", "track", "wbr", "param"};
    private static final String[] SKIP_BODY = {"script", "style", "noscript", "svg", "template", "iframe"};

    private static boolean isVoid(String t) {
        for (String v : VOID) if (v.equals(t)) return true;
        return false;
    }

    private static boolean isSkipBody(String t) {
        for (String v : SKIP_BODY) if (v.equals(t)) return true;
        return false;
    }

    /** 容错解析：没闭合的自动闭合、乱闭合的向上找同名祖先、script/style 整段跳过。 */
    static Node parse(String html) {
        Node root = new Node("#root", "", null);
        Node cur = root;
        int i = 0, n = html.length();
        while (i < n) {
            int lt = html.indexOf('<', i);
            if (lt < 0) lt = n;
            if (lt > i) addText(cur, html.substring(i, lt));
            if (lt >= n) break;
            if (html.startsWith("<!--", lt)) {
                int e = html.indexOf("-->", lt);
                i = e < 0 ? n : e + 3;
                continue;
            }
            if (html.startsWith("<!", lt) || html.startsWith("<?", lt)) {
                int e = html.indexOf('>', lt);
                i = e < 0 ? n : e + 1;
                continue;
            }
            int gt = html.indexOf('>', lt);
            if (gt < 0) break;
            String raw = html.substring(lt + 1, gt).trim();
            i = gt + 1;
            if (raw.isEmpty()) continue;
            if (raw.startsWith("/")) {
                String name = raw.substring(1).trim().toLowerCase();
                Node t = cur;
                while (t != root && !t.tag.equals(name)) t = t.parent;
                if (t != root) cur = t.parent;
                continue;
            }
            boolean selfClose = raw.endsWith("/");
            if (selfClose) raw = raw.substring(0, raw.length() - 1).trim();
            int sp = raw.length();
            for (int k = 0; k < raw.length(); k++) {
                char ch = raw.charAt(k);
                if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') {
                    sp = k;
                    break;
                }
            }
            String name = raw.substring(0, sp).toLowerCase();
            String attrs = sp < raw.length() ? raw.substring(sp + 1) : "";
            if (name.isEmpty() || isVoid(name) || selfClose) {
                Node v = new Node(name, attrs, cur);
                cur.kids.add(v);
                continue;
            }
            if (isSkipBody(name)) {
                // 跳过整段（大小写不敏感找对应闭合标签）
                String close = "</" + name;
                int e = indexOfIgnoreCase(html, close, i);
                if (e < 0) {
                    i = n;
                } else {
                    int eg = html.indexOf('>', e);
                    i = eg < 0 ? n : eg + 1;
                }
                continue;
            }
            Node node = new Node(name, attrs, cur);
            cur.kids.add(node);
            cur = node;
        }
        return root;
    }

    private static void addText(Node cur, String s) {
        if (s.isEmpty()) return;
        // 合并相邻文本
        if (!cur.kids.isEmpty()) {
            Object last = cur.kids.get(cur.kids.size() - 1);
            if (last instanceof String) {
                cur.kids.set(cur.kids.size() - 1, ((String) last) + s);
                return;
            }
        }
        cur.kids.add(s);
    }

    private static int indexOfIgnoreCase(String s, String needle, int from) {
        int n = s.length(), m = needle.length();
        for (int i = from; i + m <= n; i++) {
            if (s.regionMatches(true, i, needle, 0, m)) return i;
        }
        return -1;
    }

    // ------------------------------------------------------------------ readability 打分

    private static final Pattern HINT_POS = Pattern.compile(
            "(article|content|post|text|main|detail|body|rich_media|entry)", Pattern.CASE_INSENSITIVE);
    private static final Pattern HINT_NEG = Pattern.compile(
            "(comment|footer|sidebar|share|related|recommend|recommendation|advert|banner|nav|menu|" +
                    "breadcrumb|tags?\\b|popup|subscribe|copyright|toolbar|download|app-?download)", Pattern.CASE_INSENSITIVE);

    private static String textOf(Node n) {
        StringBuilder sb = new StringBuilder();
        collectText(n, sb);
        return sb.toString();
    }

    private static void collectText(Node n, StringBuilder sb) {
        for (Object o : n.kids) {
            if (o instanceof String) sb.append((String) o).append(' ');
            else collectText((Node) o, sb);
        }
    }

    /** 所有候选块的评分：正文长度、标点密度、段落数、链接密度、class/id 提示词。 */
    private static Node pickMain(Node root, boolean skipTables) {
        final List<Node> all = new ArrayList<Node>();
        collectCandidates(root, all, 0);
        double bestScore = -1;
        final List<Node> cand = new ArrayList<Node>();
        final List<Double> scores = new ArrayList<Double>();
        for (Node n : all) {
            final String txt = collapse(skipTables ? proseText(n) : textOf(n));
            if (txt.length() < 40) continue;
            final String hint = n.attrs == null ? "" : n.attrs.toLowerCase();
            final int linkLen = skipTables ? proseLinkLen(n) : countLinkText(n);
            final double linkDensity = txt.length() == 0 ? 0 : (double) linkLen / txt.length();
            if (linkDensity > 0.55) continue;
            int commas = 0;
            for (int k = 0; k < txt.length(); k++) {
                char ch = txt.charAt(k);
                if (ch == '，' || ch == '。' || ch == '；' || ch == ',' || ch == '.' || ch == ';') commas++;
            }
            int pCount = skipTables ? proseCount(n, "p") : countTag(n, "p");
            double score = txt.length() * (1 - linkDensity) * (1 - linkDensity) * 0.5 + commas * 8 + pCount * 20;
            if (HINT_POS.matcher(hint).find()) score += 120;
            if (HINT_NEG.matcher(hint).find()) score -= 200;
            if (n.tag.equals("body") || n.tag.equals("html")) score -= 250;   // 兜底，不优先
            cand.add(n);
            scores.add(score);
            if (score > bestScore) bestScore = score;
        }
        // 同分的往往是「正文 + 相关阅读 + 分享」的包装层，取分数接近最高且最深的那个
        Node pick = null;
        int pickDepth = -1;
        for (int i = 0; i < cand.size(); i++) {
            if (scores.get(i) < bestScore * 0.82) continue;
            int d = depthOf(cand.get(i));
            if (d > pickDepth) {
                pickDepth = d;
                pick = cand.get(i);
            }
        }
        return pick;
    }

    private static int depthOf(Node n) {
        int d = 0;
        while (n.parent != null) {
            d++;
            n = n.parent;
        }
        return d;
    }

    private static void collectCandidates(Node n, List<Node> out, int depth) {
        String t = n.tag;
        if (t.equals("div") || t.equals("article") || t.equals("section") || t.equals("main")
                || t.equals("body")) {
            out.add(n);
        }
        for (Object o : n.kids) {
            if (o instanceof Node) collectCandidates((Node) o, out, depth + 1);
        }
    }

    private static int countTag(Node n, String tag) {
        int c = 0;
        for (Object o : n.kids) {
            if (o instanceof Node) {
                Node k = (Node) o;
                if (tag.equals(k.tag)) c++;
                c += countTag(k, tag);
            }
        }
        return c;
    }

    /** 文本（不含 table 子树）：表格单独渲染，不该把祖先容器顶成「最佳正文」。 */
    private static String proseText(Node n) {
        StringBuilder sb = new StringBuilder();
        proseText(n, sb);
        return sb.toString();
    }

    private static void proseText(Node n, StringBuilder sb) {
        for (Object o : n.kids) {
            if (o instanceof String) {
                sb.append((String) o).append(' ');
                continue;
            }
            Node c = (Node) o;
            if (!c.tag.equals("table")) proseText(c, sb);
        }
    }

    private static int proseLinkLen(Node n) {
        if (n.tag.equals("a") || n.tag.equals("button")) return proseText(n).length();
        int c = 0;
        for (Object o : n.kids) {
            if (o instanceof Node && !((Node) o).tag.equals("table")) c += proseLinkLen((Node) o);
        }
        return c;
    }

    private static int proseCount(Node n, String tag) {
        int c = 0;
        for (Object o : n.kids) {
            if (!(o instanceof Node)) continue;
            Node k = (Node) o;
            if (k.tag.equals("table")) continue;
            if (tag.equals(k.tag)) c++;
            c += proseCount(k, tag);
        }
        return c;
    }

    /**
     * 选出来常是裹着导航/侧栏的父节点（东财文章页得分最高的就是整个 mainleft）。
     * 逐层往「文字最多的子元素」收：子元素文字 ≥ 父节点 55% 且链接密度 ≤ 0.5 才收，
     * 收到 <p> 那一层自然停。
     */
    private static Node descend(Node n) {
        for (int guard = 0; guard < 8 && n != null; guard++) {
            Node bestKid = null;
            int bestLen = 0;
            for (Object o : n.kids) {
                if (!(o instanceof Node)) continue;
                Node kid = (Node) o;
                // 表格内部不再往下钻：钻到 tbody/tr 会把整张表拆成逐格散段
                if (kid.tag.equals("table") || kid.tag.equals("tbody") || kid.tag.equals("thead")
                        || kid.tag.equals("tfoot") || kid.tag.equals("tr")
                        || kid.tag.equals("td") || kid.tag.equals("th")) continue;
                if (hasTable(kid)) continue;   // 表格包装 div 也不钻，免得把正文里的引言段落整段丢掉
                int len = collapse(textOf(kid)).length();
                if (len > bestLen) { bestLen = len; bestKid = kid; }
            }
            if (bestKid == null) break;
            int own = collapse(textOf(n)).length();
            if (own <= 0 || bestLen * 100 < own * 55) break;
            int kLink = countLinkText(bestKid);
            if (bestLen <= 0 || (double) kLink / bestLen > 0.5) break;
            n = bestKid;
        }
        return n;
    }

    private static int countLinkText(Node n) {
        if (n.tag.equals("a") || n.tag.equals("button")) return textOf(n).length();
        int c = 0;
        for (Object o : n.kids) {
            if (o instanceof Node) c += countLinkText((Node) o);
        }
        return c;
    }

    private static boolean hasTable(Node n) {
        if (n.tag.equals("table")) return true;
        for (Object o : n.kids) {
            if (o instanceof Node && hasTable((Node) o)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ 转 Markdown

    private static final Pattern WS = Pattern.compile("[ \\t\\u00a0\\u3000]+");
    /** 页尾套话（新浪等门户的固定尾巴），整行丢弃。 */
    private static final Pattern JUNK_LINE = Pattern.compile(
            "(海量资讯|精准解读|责任编辑|扫描二维码|扫码关注|下载客户端|下载新浪财经|关注我们|更多精彩内容|点击进入专题|返回首页|分享到|点击查看原文|阅读原文|查看原文|打开APP|戳这里|长按识别)");
    /** 这些行本身说明是页尾；只有整行很短才按套话丢掉，避免误杀正文。 */
    private static final Pattern MULTI_NL = Pattern.compile("\\n{3,}");

    private static String clean(String s) {
        if (s == null || s.isEmpty()) return "";
        String t = s.replace('\u00a0', ' ').replaceAll("[\\r\\n\\t]+", " ");
        t = WS.matcher(t).replaceAll(" ");
        return t.trim();
    }

    private static String collapse(String s) {
        return WS.matcher(s.replace('\n', ' ')).replaceAll(" ").trim();
    }

    /** 行内：a → [t](u)，strong → **，br → 换行；img 丢掉。 */
    private static String inline(Node n, String base) {
        StringBuilder sb = new StringBuilder();
        for (Object o : n.kids) {
            if (o instanceof String) {
                sb.append(clean((String) o));
                continue;
            }
            Node c = (Node) o;
            String t = c.tag;
            if (t.equals("br")) sb.append('\n');
            else if (t.equals("img") || t.equals("script") || t.equals("style")) { /* skip */ }
            else if (t.equals("strong") || t.equals("b")) sb.append("**").append(inline(c, base).trim()).append("**");
            else if (t.equals("em") || t.equals("i")) sb.append(inline(c, base).trim());
            else if (t.equals("a")) {
                String href = attr(c.attrs, "href");
                String txt = inline(c, base).trim();
                if (txt.isEmpty()) continue;
                if (href == null || href.isEmpty() || href.startsWith("javascript")) sb.append(txt);
                else sb.append('[').append(txt).append("](").append(abs(href, base)).append(')');
            } else sb.append(inline(c, base));
        }
        return sb.toString();
    }

    private static void blocks(Node n, StringBuilder out, String base) {
        for (Object o : n.kids) {
            if (o instanceof String) {
                String s = clean((String) o);
                if (s.length() >= 8) out.append(s).append("\n\n");
                continue;
            }
            Node c = (Node) o;
            String t = c.tag;
            if (t.length() == 2 && t.charAt(0) == 'h' && t.charAt(1) >= '1' && t.charAt(1) <= '6') {
                String s = inline(c, base).trim();
                if (!s.isEmpty()) out.append((t.equals("h1") || t.equals("h2")) ? "## " : "### ").append(s).append("\n\n");
            } else if (t.equals("p")) {
                String s = inline(c, base).trim();
                if (!s.isEmpty()) out.append(s).append("\n\n");
            } else if (t.equals("li")) {
                String s = inline(c, base).trim();
                if (!s.isEmpty()) out.append("- ").append(s).append('\n');
            } else if (t.equals("blockquote")) {
                String s = collapse(inline(c, base));
                if (!s.isEmpty()) out.append("> ").append(s).append("\n\n");
            } else if (t.equals("pre")) {
                String s = textOf(c).trim();
                if (!s.isEmpty()) out.append("```\n").append(s).append("\n```\n\n");
            } else if (t.equals("ul") || t.equals("ol")) {
                blocks(c, out, base);
                out.append('\n');
            } else if (t.equals("table")) {
                table(c, out, base);
            } else if (t.equals("tbody") || t.equals("thead") || t.equals("tfoot") || t.equals("tr")) {
                blocks(c, out, base);
            } else if (t.equals("td") || t.equals("th")) {
                // 表格外的游离 td（不规范页面）：当普通段落处理
                String s = collapse(inline(c, base));
                if (!s.isEmpty()) out.append(s).append("\n\n");
            } else if (t.equals("img") || t.equals("hr")) {
                // skip
            } else if (t.equals("div") || t.equals("article") || t.equals("section") || t.equals("main")
                    || t.equals("figcaption") || t.equals("span")) {
                blocks(c, out, base);
            } else {
                String s = collapse(inline(c, base));
                if (s.length() >= 8) out.append(s).append("\n\n");
            }
        }
    }

    // ------------------------------------------------------------------ 表格 → 记录式 Markdown

    /**
     * 表格不能按「单元格 + 两个空格」拍平（手机窄屏上六列表格会挤成一坨朗读式流水账），
     * 改成一条记录一行：**主键 名称** · 列名 值 · 列名 值。
     * 单行表（老站点拿 table 做布局）继续按块级内容逐格展开。
     */
    private static void table(Node t, StringBuilder out, String base) {
        final List<List<String>> rows = new ArrayList<List<String>>();
        final List<Boolean> heads = new ArrayList<Boolean>();
        collectRows(t, rows, heads, base);
        if (rows.isEmpty()) return;
        if (rows.size() == 1 && !heads.get(0)) {
            looseCells(t, out, base);
            return;
        }
        out.append(records(rows, heads));
    }

    /**
     * 表格 → Markdown 管道表格（| a | b | + | --- | 分隔行）：弹框里画成带边框的真方格。
     * 没识别出表头时仍输出一张空表头（渲染端会丢掉那行）。
     */
    private static String records(List<List<String>> rows, List<Boolean> heads) {
        if (rows.isEmpty()) return "";
        int cols = 0;
        for (List<String> r : rows) if (r.size() > cols) cols = r.size();
        if (cols <= 1) {                       // 单列：当普通段落
            final StringBuilder sb = new StringBuilder();
            for (List<String> r : rows) {
                if (!r.isEmpty() && !r.get(0).isEmpty()) sb.append(r.get(0)).append("\n\n");
            }
            return sb.toString();
        }
        final boolean hasHeader = rows.size() >= 2
                && (heads.get(0) || (rows.size() >= 3 && !hasDigit(rows.get(0))));
        final StringBuilder out = new StringBuilder();
        out.append(mdRow(hasHeader ? rows.get(0) : null, cols));
        out.append(mdSep(cols));
        for (int r = hasHeader ? 1 : 0; r < rows.size(); r++) out.append(mdRow(rows.get(r), cols));
        return out.toString();
    }

    private static String mdRow(List<String> cells, int cols) {
        final StringBuilder sb = new StringBuilder("|");
        for (int i = 0; i < cols; i++) {
            String v = cells != null && i < cells.size() && cells.get(i) != null ? cells.get(i) : "";
            sb.append(' ').append(v.replace("|", "\\|")).append(" |");
        }
        return sb.append('\n').toString();
    }

    private static String mdSep(int cols) {
        final StringBuilder sb = new StringBuilder("|");
        for (int i = 0; i < cols; i++) sb.append(" --- |");
        return sb.append('\n').toString();
    }

    private static void collectRows(Node n, List<List<String>> rows, List<Boolean> heads, String base) {
        for (Object o : n.kids) {
            if (!(o instanceof Node)) continue;
            final Node c = (Node) o;
            if (c.tag.equals("tr")) {
                final List<String> cells = new ArrayList<String>();
                boolean hasTh = false;
                for (Object k : c.kids) {
                    if (!(k instanceof Node)) continue;
                    final Node cell = (Node) k;
                    if (!cell.tag.equals("td") && !cell.tag.equals("th")) continue;
                    if (cell.tag.equals("th")) hasTh = true;
                    cells.add(collapse(inline(cell, base)));
                }
                if (!cells.isEmpty()) {
                    rows.add(cells);
                    heads.add(hasTh);
                }
            } else if (!c.tag.equals("table")) {
                collectRows(c, rows, heads, base);   // thead / tbody / tfoot
            }
        }
    }

    private static void looseCells(Node n, StringBuilder out, String base) {
        for (Object o : n.kids) {
            if (!(o instanceof Node)) continue;
            final Node c = (Node) o;
            if (c.tag.equals("td") || c.tag.equals("th")) blocks(c, out, base);
            else looseCells(c, out, base);
        }
    }

    private static boolean hasDigit(List<String> cells) {
        for (String s : cells) {
            for (int i = 0; i < s.length(); i++) if (s.charAt(i) >= '0' && s.charAt(i) <= '9') return true;
        }
        return false;
    }

    private static String attr(String attrs, String name) {
        if (attrs == null) return null;
        Matcher m = Pattern.compile(name + "\\s*=\\s*\"([^\"]*)\"", Pattern.CASE_INSENSITIVE).matcher(attrs);
        if (m.find()) return m.group(1);
        m = Pattern.compile(name + "\\s*=\\s*'([^']*)'", Pattern.CASE_INSENSITIVE).matcher(attrs);
        if (m.find()) return m.group(1);
        return null;
    }

    private static String abs(String href, String base) {
        try {
            return new URL(new URL(base), href).toString();
        } catch (Throwable t) {
            return href;
        }
    }

    private static String metaDesc(String html) {
        Matcher m = Pattern.compile(
                "<meta[^>]+(?:name|property)\\s*=\\s*[\"'](?:og:)?description[\"'][^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
        while (m.find()) {
            String c = attr(m.group(), "content");
            if (c != null && !c.trim().isEmpty()) return c.trim();
        }
        return "";
    }

    /** 主入口：HTML → Markdown 正文；挑不出正文时退到 meta description；都没有返回 ""。 */
    /**
     * 接口正文（华尔街见闻 content_text 等）走同一套清洗：
     * 保留段落（\n\n），段内单换行并成空格，去全角空格/首尾空白，丢站点套话短行。
     * 华尔街见闻的 content_text 本身没有「海量资讯/扫码关注」这类尾巴，但偶发的
     * "华尔街见闻" / "点击查看原文" 短行在这里一并清掉。
     */
    static String tidyText(String raw) {
        if (raw == null) return "";
        String t = raw.replace("\r", "").replace('\u00a0', ' ').replace('\u3000', ' ');
        StringBuilder sb = new StringBuilder();
        for (String line : t.split("\n", -1)) {
            String l = line.trim();
            if (l.isEmpty()) {
                sb.append('\n');
                continue;
            }
            if (l.length() <= 30 && JUNK_LINE.matcher(l).find()) continue;
            if (l.length() <= 10 && (l.equals("华尔街见闻") || l.equals("WSCN"))) continue;
            sb.append(l).append('\n');
        }
        String out = sb.toString().replaceAll("[ \\t]+\\n", "\n");
        out = MULTI_NL.matcher(out).replaceAll("\n\n");
        // 段内单换行并成空格（段落之间是 \n\n，不动）
        out = out.replaceAll("(?<![\\n])\\n(?![\\n])", " ");
        return out.trim();
    }

    static String readableMarkdown(String html, String baseUrl) {
        if (html == null || html.isEmpty()) return "";
        String md = "";
        try {
            md = libMarkdown(html, baseUrl);      // 首选：readability4j 抽正文 + copy_down 转 md
        } catch (Throwable ignored) {
        }
        if (md.length() < 60) {
            try {
                md = ownMarkdown(html, baseUrl);  // 兜底：自研抽取
            } catch (Throwable ignored) {
            }
        }
        if (md.length() < 60) {
            String d = metaDesc(html);
            if (!d.isEmpty()) md = finish(d);
        }
        return md;
    }

    // ------------------------------------------------------------------ 库路径

    /** readability4j 抽正文 → 交回自研转换器（blocks/table）出 Markdown。 */
    private static String libMarkdown(String html, String baseUrl) {
        final String base = baseUrl == null ? "https://example.com/" : baseUrl;
        final Article art = new Readability4J(base, html).parse();
        final Element content = art == null ? null : art.getArticleContent();
        if (content == null) return "";
        final Node root = parse("<div>" + content.html() + "</div>");
        Node wrap = null;
        for (Object o : root.kids) {
            if (o instanceof Node) {
                wrap = (Node) o;
                break;
            }
        }
        if (wrap == null) return "";
        StringBuilder out = new StringBuilder();
        blocks(wrap, out, base);
        return finish(out.toString());
    }

    private static String ownMarkdown(String html, String baseUrl) {
        Node root = parse(html);
        Node main = pickMain(root, true);
        if (main == null) main = pickMain(root, false);   // 整页只有表格时兜底
        main = descend(main);
        if (main == null) return "";
        StringBuilder out = new StringBuilder();
        blocks(main, out, baseUrl == null ? "https://example.com/" : baseUrl);
        return finish(out.toString());
    }

    private static String finish(String md) {
        // 逐行：去掉行首尾空白（含全角空格）、丢掉页尾套话短行、去掉空 bold（** **）
        StringBuilder sb = new StringBuilder();
        final String[] lines = md.replace("\r", "").split("\n", -1);
        for (String line : lines) {
            String t = line.replace('\u3000', ' ').trim();
            if (t.isEmpty()) {
                sb.append('\n');
                continue;
            }
            if (t.length() <= 30 && JUNK_LINE.matcher(t).find()) continue;
            t = t.replace("****", "");
            sb.append(t).append('\n');
        }
        String s = sb.toString().replaceAll("[ \\t]+\n", "\n");
        s = MULTI_NL.matcher(s).replaceAll("\n\n");
        return s.trim();
    }
}
