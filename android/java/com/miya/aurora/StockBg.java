package com.miya.aurora;
import android.content.SharedPreferences;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** 壁纸背景图：内置场景 / 相册自选、按屏尺寸烘焙源图、版本迁移。 */
final class StockBg {

    private StockBg() {
    }

    // ---------- 背景：只保留图片（内置场景 / 相册自选），由壁纸右上「图」按钮循环切换；纯黑/渐变已移除 ----------
    public static int loadBgMode(Context c) {
        return 2;
    }


    public static void saveBgMode(Context c, int m) {
        try {
            c.getSharedPreferences("aurora_ui", 0).edit().putInt("bg_mode", 2).apply();
        } catch (Exception ignored) {
        }
    }

    // ---------- 背景图：内置 2 张场景 + 相册自选（存独立文件，可来回切） ----------
    // 第一张（带看盘人影剪影的「陆家嘴·天台大屏」）已删除，默认改为东方明珠·江畔大屏
    public static final int[] BG_BUILTINS = {R.raw.bg_scene_pudong2,
            R.raw.bg_scene_traders, R.raw.bg_scene_nyse};
    public static final String[] BG_BUILTIN_NAMES = {"东方明珠·江畔大屏",
            "交易大厅", "纽交所"};
    public static final String BG_FILE_NAME = "wallpaper_bg.jpg";
    public static final String BG_CUSTOM_NAME = "wallpaper_bg_custom.jpg";

    public static java.io.File bgCustomFile(Context c) {
        return new java.io.File(c.getFilesDir(), BG_CUSTOM_NAME);
    }

    public static boolean hasCustomBg(Context c) {
        java.io.File f = bgCustomFile(c);
        return f.exists() && f.length() > 1024;
    }

    /** 当前显示的背景图文件：相册自选 → 自定义文件；否则 → 内置场景文件。 */
    public static java.io.File bgImageFile(Context c) {
        if (isCustomBg(c)) {
            java.io.File cf = bgCustomFile(c);
            if (cf.exists() && cf.length() > 1024) return cf;
        }
        return new java.io.File(c.getFilesDir(), BG_FILE_NAME);
    }

    public static boolean isCustomBg(Context c) {
        try {
            return c.getSharedPreferences("aurora_ui", 0).getBoolean("bg_custom", false) && hasCustomBg(c);
        } catch (Throwable t) {
            return false;
        }
    }

    public static int loadBuiltinBg(Context c) {
        int v = c.getSharedPreferences("aurora_ui", 0).getInt("bg_builtin", 0);
        if (v < 0 || v >= BG_BUILTINS.length) v = 0;
        return v;
    }

    public static boolean copyRawToBg(Context c, int rawId) {
        java.io.InputStream in = null;
        java.io.File tmp = null;
        try {
            in = c.getResources().openRawResource(rawId);
            tmp = new java.io.File(c.getFilesDir(), "wallpaper_bg.tmp");
            java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
            fos.flush();
            fos.close();
            java.io.File dst = new java.io.File(c.getFilesDir(), BG_FILE_NAME);
            if (dst.exists()) dst.delete();
            return tmp.renameTo(dst);
        } catch (Throwable t) {
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (tmp != null && tmp.exists()) tmp.delete(); } catch (Exception ignored) {}
        }
    }

    /** 内置背景图内容版本：升级后非自定义用户自动换成新的内置图。 */
    static final int BG_DEFAULT_VER = 13;   // 13：删掉后三张（山间长椅/山脊旅人/暖阳花束），只留 3 张

    /** 保证背景图文件就绪：迁移到纯图片模式，内置图有/为最新版，自定义丢失时回退内置。 */
    public static void ensureBgReady(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences("aurora_ui", 0);
            if (!sp.contains("bg_mode_v2") || sp.getInt("bg_mode", 2) != 2) {
                sp.edit().putInt("bg_mode", 2).putBoolean("bg_mode_v2", true).apply();
            }
            if (sp.getBoolean("bg_custom", false) && !hasCustomBg(c)) {
                sp.edit().putBoolean("bg_custom", false).apply();
            }
            java.io.File f = new java.io.File(c.getFilesDir(), BG_FILE_NAME);
            final int have = sp.getInt("bg_default_ver", 0);
            if (have > 0 && have < BG_DEFAULT_VER) {
                // v10 及以前的列表第一张是「陆家嘴·天台大屏」（带人影），已删除：旧序号整体前移一位，旧 0 落到新的 0
                final int oldIdx = sp.getInt("bg_builtin", 0);
                final int fixed = oldIdx > 0 ? oldIdx - 1 : 0;
                if (fixed != oldIdx) sp.edit().putInt("bg_builtin", fixed).apply();
            }
            if (have != BG_DEFAULT_VER || !f.exists() || f.length() < 1024) {
                copyRawToBg(c, BG_BUILTINS[loadBuiltinBg(c)]);
                sp.edit().putInt("bg_default_ver", BG_DEFAULT_VER).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    public static void selectBuiltinBg(Context c, int idx) {
        idx = Math.max(0, Math.min(BG_BUILTINS.length - 1, idx));
        copyRawToBg(c, BG_BUILTINS[idx]);
        try {
            c.getSharedPreferences("aurora_ui", 0).edit()
                    .putBoolean("bg_custom", false)
                    .putInt("bg_builtin", idx)
                    .putInt("bg_mode", 2)
                    .putLong("bg_image_ver", System.currentTimeMillis())
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    /** 壁纸「图」按钮：内置场景 → 内置场景 2 → 相册自选（有的话）→ 回到第一张。返回新背景名称。 */
    public static String cycleBackground(Context c) {
        final boolean custom = hasCustomBg(c);
        final int n = BG_BUILTINS.length + (custom ? 1 : 0);
        int cur = isCustomBg(c) ? BG_BUILTINS.length : loadBuiltinBg(c);
        int next = (cur + 1) % n;
        if (next >= BG_BUILTINS.length) {
            try {
                c.getSharedPreferences("aurora_ui", 0).edit()
                        .putBoolean("bg_custom", true)
                        .putInt("bg_mode", 2)
                        .putLong("bg_image_ver", System.currentTimeMillis())
                        .apply();
            } catch (Throwable ignored) {
            }
            return "相册自选";
        }
        selectBuiltinBg(c, next);
        return BG_BUILTIN_NAMES[next];
    }
}
