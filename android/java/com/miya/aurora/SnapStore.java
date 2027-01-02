package com.miya.aurora;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.Charset;

/** 冷启动快照：把最后一帧画面数据落盘，下次打开先贴出来再后台刷新。 */
final class SnapStore {

    private static final String FILE = "snap.json";
    private static final long MAX_AGE_MS = 24L * 3600L * 1000L;

    private SnapStore() {
    }

    /** 是否已存在快照文件（不管是否过期）：闭市后只要有过快照就不再发起任何请求。 */
    static boolean exists(Context c) {
        try {
            File f = new File(c.getFilesDir(), FILE);
            return f.exists() && f.length() >= 20;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 快照的写入（更新）时间（毫秒）：优先读 JSON 里的 "at"（和缓存写入时间同一口径），
     * 老快照没有这个字段就退回文件 lastModified；没有快照返回 0。
     */
    static long savedAt(Context c) {
        try {
            File f = new File(c.getFilesDir(), FILE);
            if (!f.exists()) return 0L;
            // org.json 的键没有顺序保证，"at" 可能在任何位置：整份读进来找（快照几十 KB，调用不频繁）
            final String head = headOf(f, 1024 * 1024);
            final int i = head.indexOf("\"at\":");
            if (i >= 0) {
                long v = 0L;
                for (int k = i + 5; k < head.length(); k++) {
                    final char ch = head.charAt(k);
                    if (ch < '0' || ch > '9') break;
                    v = v * 10 + (ch - '0');
                    if (v > 9000000000000L) break;
                }
                if (v > 1000000000000L) return v;
            }
            return f.lastModified();
        } catch (Throwable t) {
            return 0L;
        }
    }

    /** 读文件开头 n 个字符（只看 "at" 字段，不用整份快照都读进来）。 */
    private static String headOf(File f, int n) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[n];
            int got = 0, r;
            while (got < n && (r = in.read(buf, got, n - got)) > 0) got += r;
            return new String(buf, 0, got, Charset.forName("UTF-8"));
        } finally {
            in.close();
        }
    }

    static String read(Context c) {
        try {
            File f = new File(c.getFilesDir(), FILE);
            if (!f.exists() || f.length() < 20 || f.length() > 4 * 1024 * 1024) return null;
            // 交易时段：超过 24 小时的旧快照不贴（行情早过期会误导）；
            // 闭市期间（周末/长假）快照一直有效（最长 10 天），保证节后开盘前打开也有上一交易日画面
            final long age = System.currentTimeMillis() - f.lastModified();
            final long maxAge = StockCalendar.isTradingSession() ? MAX_AGE_MS : 240L * 3600L * 1000L;
            if (age > maxAge) return null;
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            String txt = new String(bos.toByteArray(), Charset.forName("UTF-8"));
            Diag.log(c, "snap read " + txt.length() + " bytes");
            return txt;
        } catch (Throwable t) {
            return null;
        }
    }

    static void write(Context c, String json) {
        if (json == null || json.length() < 20) return;
        try {
            File dir = c.getFilesDir();
            File tmp = new File(dir, FILE + ".tmp");
            File dst = new File(dir, FILE);
            FileOutputStream o = new FileOutputStream(tmp);
            o.write(json.getBytes(Charset.forName("UTF-8")));
            o.close();
            Diag.log(c, "snap saved " + json.length() + " bytes");
            if (!tmp.renameTo(dst)) {
                // 某些文件系统 rename 不能覆盖：先删再改名
                dst.delete();
                tmp.renameTo(dst);
            }
        } catch (Throwable ignored) {
        }
    }
}
