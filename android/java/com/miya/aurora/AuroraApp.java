package com.miya.aurora;

import android.app.Application;
import android.util.Log;

public class AuroraApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        Diag.log(this, "app.onCreate");
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                Diag.log(AuroraApp.this,
                        "FATAL thread=" + t.getName() + " " + Log.getStackTraceString(e));
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }
}
