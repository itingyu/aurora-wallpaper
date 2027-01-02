package com.miya.aurora;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Tiny diagnostic logger: in-memory ring buffer (shown in-app) + external files copy. */
final class Diag {

    private static final Object LOCK = new Object();
    private static final StringBuilder BUF = new StringBuilder();
    private static final int MAX = 6000;
    private static final long FILE_MAX = 200_000L;
    /** 复用 formatter + 常开追加流：渲染线程也会调，不能每次 new 一个 formatter 再 open/close 文件。 */
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private static FileOutputStream OUT = null;
    private static File OUT_FILE = null;
    private static long OUT_LEN = 0L;

    private Diag() {
    }

    static void log(Context c, String msg) {
        try {
            synchronized (LOCK) {
                String line = FMT.format(new Date()) + " " + msg + "\n";
                BUF.append(line);
                if (BUF.length() > MAX) {
                    BUF.delete(0, BUF.length() - MAX);
                }
                if (c != null) writeFile(c, line);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 常开流追加；超过 200KB 或换目录才关掉重开（旧行为是每写一行 open/close 一次）。 */
    private static void writeFile(Context c, String line) {
        try {
            File dir = c.getExternalFilesDir(null);
            if (dir == null) return;
            File f = new File(dir, "diag.log");
            if (OUT != null && (!f.equals(OUT_FILE) || OUT_LEN > FILE_MAX)) {
                try {
                    OUT.close();
                } catch (Throwable ignored) {
                }
                OUT = null;
                if (OUT_LEN > FILE_MAX && f.exists()) f.delete();
                OUT_LEN = 0L;
            }
            if (OUT == null) {
                if (!dir.exists()) dir.mkdirs();
                OUT = new FileOutputStream(f, true);
                OUT_FILE = f;
                OUT_LEN = f.length();
            }
            byte[] b = line.getBytes("UTF-8");
            OUT.write(b);
            OUT.flush();
            OUT_LEN += b.length;
        } catch (Throwable t) {
            try {
                if (OUT != null) OUT.close();
            } catch (Throwable ignored) {
            }
            OUT = null;
        }
    }

    static String dump() {
        synchronized (LOCK) {
            return BUF.toString();
        }
    }
}
