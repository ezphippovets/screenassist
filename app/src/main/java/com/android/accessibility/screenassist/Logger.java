package com.android.accessibility.screenassist;

import android.content.Context;
import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class Logger {
    private static Context appCtx;

    public static void init(Context ctx) {
        appCtx = ctx.getApplicationContext();
    }

    public static Context getAppContext() {
        return appCtx;
    }

    public static void log(String msg) {
        if (appCtx == null) return;
        try {
            File f = new File(appCtx.getExternalFilesDir(null), "capture_log.txt");
            FileWriter w = new FileWriter(f, true);
            String time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
            w.write(time + " | " + msg + "\n");
            w.close();
        } catch (Throwable ignored) {}
    }
}
