package com.miya.aurora;

import static com.miya.aurora.MarketMath.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;

/** 防抓取与 HTTP：按域限速 + 单飞（同一个请求不并发重发）+ 重试 + 文本解码。 */
final class StockHttp {

    private StockHttp() {
    }

    static String httpGet(String urlStr, String referer) throws IOException {
        return httpGetText(urlStr, referer, true);
    }

    // ---- anti-crawl / pacing (ported from prism: per-host headers, ut token, pacing + jitter, retry) ----
    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/110.0.0.0 Safari/537.36";
    static final String EM_UT = "bd1d9ddb04089700cf9c27f6f7426281";
    static final java.util.HashMap<String, long[]> PACE = new java.util.HashMap<String, long[]>();

    // -------- 同一请求单飞：上一发没回来，绝不叠第二发（等待期间沿用上一帧） --------
    static final java.util.HashSet<String> INFLIGHT = new java.util.HashSet<String>();

    static boolean beginFlight(String key) {
        synchronized (INFLIGHT) {
            if (INFLIGHT.contains(key)) return false;
            INFLIGHT.add(key);
            return true;
        }
    }

    static void endFlight(String key) {
        synchronized (INFLIGHT) {
            INFLIGHT.remove(key);
        }
    }

    static String hostOf(String url) {
        try {
            return new URL(url).getHost();
        } catch (Exception e) {
            return "";
        }
    }

    static String defaultReferer(String host) {
        if (host.contains("eastmoney.com")) return "https://data.eastmoney.com/";
        if (host.contains("sina.com.cn")) return "https://finance.sina.com.cn/";
        if (host.contains("gtimg.cn")) return "https://gu.qq.com/";
        if (host.contains("legulegu.com")) return "https://legulegu.com/stockdata/market-activity";
        return null;
    }

    /** Per-host minimum gap + random jitter (ms): 东财 350+250, 乐咕 800+400, 新浪/腾讯 120+80. */
    static void pace(String host) {
        long min = 120, jit = 80;
        if (host.contains("eastmoney")) { min = 350; jit = 250; }
        else if (host.contains("legulegu")) { min = 800; jit = 400; }
        long now = System.nanoTime();
        long target;
        synchronized (PACE) {
            long[] last = PACE.get(host);
            long gap = (long) (min + Math.random() * jit) * 1000000L;
            target = last == null ? now : Math.max(now, last[0] + gap);
            PACE.put(host, new long[]{target});
        }
        long waitNs = target - now;
        if (waitNs > 0) {
            try {
                Thread.sleep(waitNs / 1000000L, (int) (waitNs % 1000000L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** HTTP 状态码异常：4xx/5xx 不属于「抖动」，不该反复重试（WAF 501 尤甚）。 */
    static final class HttpStatusException extends IOException {
        final int code;

        HttpStatusException(int code) {
            super("HTTP " + code);
            this.code = code;
        }
    }

    static final java.util.concurrent.atomic.AtomicInteger HTTP_COUNT =
            new java.util.concurrent.atomic.AtomicInteger();

    /** 本次进程启动以来发出的 HTTP 次数（diag 统计用）。 */
    public static int httpCount() {
        return HTTP_COUNT.get();
    }

    static String httpGetText(String urlStr, String referer, boolean gbk) throws IOException {
        return httpGetText(urlStr, referer, gbk, null);
    }

    /**
     * 同 httpGetText，另带一组额外请求头（"K","V" 成对）。
     * 东财那类接口只给 UA 不像浏览器，补上 Origin / Sec-Fetch-* 才和网页端发出的请求一致。
     */
    static String httpGetText(String urlStr, String referer, boolean gbk, String[] extra) throws IOException {
        HTTP_COUNT.incrementAndGet();
        IOException last = null;
        // 重试次数 3 -> 2，失败后的等待拉长（0.9~1.4s），避免失败时越打越凶
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(900L + (long) (Math.random() * 500));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            try {
                return httpGetOnce(urlStr, referer, gbk, extra);
            } catch (HttpStatusException he) {
                last = he;
                if (he.code != 429 && he.code != 503) throw he;   // 501/404/403 直接失败，不重试
                try {
                    Thread.sleep(1500L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } catch (IOException e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("request failed");
    }

    static String httpGetOnce(String urlStr, String referer, boolean gbk) throws IOException {
        return httpGetOnce(urlStr, referer, gbk, null);
    }

    static String httpGetOnce(String urlStr, String referer, boolean gbk, String[] extra) throws IOException {
        final String host = hostOf(urlStr);
        pace(host);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(4500);
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setRequestProperty("Connection", "close");
            String rf = referer != null ? referer : defaultReferer(host);
            if (rf != null) conn.setRequestProperty("Referer", rf);
            if (extra != null) {
                for (int i = 0; i + 1 < extra.length; i += 2) {
                    conn.setRequestProperty(extra[i], extra[i + 1]);
                }
            }
            int code = conn.getResponseCode();
            if (code != 200) throw new HttpStatusException(code);
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return decode(bos.toByteArray(), gbk);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static String decode(byte[] data, boolean gbk) {
        if (gbk) {
            try {
                if (Charset.isSupported("GBK")) return new String(data, Charset.forName("GBK"));
            } catch (Exception ignored) {
            }
        }
        return new String(data, Charset.forName("UTF-8"));
    }

}
