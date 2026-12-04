package com.yg.shelf;

import android.app.Application;

public class ShelfApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Dbg.log("app start v" + versionName());
        String base = Store.get(this).jmBase();
        if (base.length() > 0) {
            JmClient.setDefaultBase(base);
        }
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                Dbg.ex("crash:" + t.getName(), e);
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        });
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }
}
