package com.miya.aurora;

import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * 从壁纸服务（没有可见窗口的后台组件）拉起弹框。
 *
 * Android 14 起，后台服务直接 startActivity() 会被系统默默拦掉：不抛异常、也不显示任何东西，
 * 所以之前日志里一堆 "openNewsDialog ok" 但屏幕上什么也没有。两条路都要试：
 * 1) 走 PendingIntent，创建时（creator）和发送时（sender）都声明允许后台启动 —— 高版本唯一合法的通道；
 * 2) 如果拿到了「显示在其他应用上层」权限，先挂一个 2px 的透明悬浮窗，应用就算「有可见窗口」，
 *    后台启动会被放行（这条是 Android 文档里列明的豁免）。
 */
final class DialogLaunch {
    private static View sGhost;

    private DialogLaunch() {
    }

    static void go(Context ctx, Intent i, int req, String tag) {
        final boolean ghost = showGhost(ctx);
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                final ActivityOptions co = ActivityOptions.makeBasic();
                co.setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                final PendingIntent pi = PendingIntent.getActivity(ctx, req, i,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE, co.toBundle());
                final ActivityOptions so = ActivityOptions.makeBasic();
                so.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                pi.send(ctx, 0, null, null, null, null, so.toBundle());
                Diag.log(ctx, "dialog launch pi " + tag + (ghost ? " +ghost" : ""));
                dropGhostLater(ctx, ghost);
                return;
            } catch (Throwable t) {
                Diag.log(ctx, "dialog launch pi failed " + tag + ": " + t);
            }
        }
        try {
            ctx.startActivity(i);
            Diag.log(ctx, "dialog launch startActivity " + tag + (ghost ? " +ghost" : ""));
        } catch (Throwable t2) {
            Diag.log(ctx, "dialog launch failed " + tag + ": " + t2);
        }
        dropGhostLater(ctx, ghost);
    }

    /** 挂一个 2px 的透明悬浮窗（需要「显示在其他应用上层」权限）。 */
    private static boolean showGhost(Context ctx) {
        try {
            if (sGhost != null) return true;
            if (!Settings.canDrawOverlays(ctx)) return false;
            final WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return false;
            final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(2, 2,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.alpha = 0.01f;
            sGhost = new View(ctx);
            wm.addView(sGhost, lp);
            return true;
        } catch (Throwable t) {
            Diag.log(ctx, "ghost overlay failed: " + t);
            sGhost = null;
            return false;
        }
    }

    /** 弹框出来后再把悬浮窗撤掉（弹框自己是可见窗口，之后不用它顶着）。 */
    private static void dropGhostLater(Context ctx, boolean ghost) {
        if (!ghost) return;
        final Context app = ctx.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    if (sGhost != null) {
                        final WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
                        if (wm != null) wm.removeView(sGhost);
                    }
                } catch (Throwable ignored) {
                }
                sGhost = null;
            }
        }, 2500L);
    }
}
