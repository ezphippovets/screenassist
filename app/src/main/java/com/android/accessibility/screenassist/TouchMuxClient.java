package com.android.accessibility.screenassist;

import android.content.Context;
import java.io.File;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.Socket;

public final class TouchMuxClient {
    private static final int PORT = 12345;
    private static volatile Socket socket;
    private static volatile OutputStream out;
    private static volatile boolean running = false;
    private static volatile long lastSent = 0;

    public static boolean start() {
        if (running) return true;
        Context ctx = Logger.getAppContext();
        if (ctx == null) {
            Logger.log("TouchMux: appCtx null");
            return false;
        }

        try {
            File soFile = new File(ctx.getApplicationInfo().nativeLibraryDir, "libtouch_mux.so");
            String soPath = soFile.getAbsolutePath();
            Logger.log("TouchMux trying: " + soPath);

            if (!soFile.exists()) {
                Logger.log("TouchMux: .so not found");
                return false;
            }

            String linker = new File("/system/bin/linker64").exists()
                ? "/system/bin/linker64" : "/system/bin/linker";

            String[] cmd = new String[]{linker, soPath, "--port", String.valueOf(PORT)};
            Logger.log("TouchMux cmd: " + java.util.Arrays.toString(cmd));

            Class<?> shizukuClass = Class.forName("rikka.shizuku.Shizuku");
            Method newProcess = shizukuClass.getDeclaredMethod(
                "newProcess", String[].class, String[].class, String.class);
            newProcess.setAccessible(true);

            Object proc = newProcess.invoke(null, new Object[]{cmd, null, null});
            if (proc == null) {
                Logger.log("TouchMux: process null");
                return false;
            }

            for (int i = 0; i < 50; i++) {
                try {
                    socket = new Socket("127.0.0.1", PORT);
                    out = socket.getOutputStream();
                    running = true;
                    lastSent = System.currentTimeMillis();
                    Logger.log("TouchMux started on port " + PORT);
                    return true;
                } catch (Exception e) {
                    Thread.sleep(100);
                }
            }
            Logger.log("TouchMux: socket timeout");
        } catch (Throwable t) {
            Logger.log("TouchMux start failed: " + t);
        }
        return false;
    }

    public static boolean isRunning() { return running; }

    public static void aimDown(float x, float y) {
        send("1 " + (int)x + " " + (int)y + "\n");
        lastSent = System.currentTimeMillis();
    }

    public static void aimMove(float x, float y) {
        send("2 " + (int)x + " " + (int)y + "\n");
        lastSent = System.currentTimeMillis();
    }

    public static void aimUp() {
        send("3\n");
    }

    public static void heartbeat() {
        if (running && System.currentTimeMillis() - lastSent > 2000) {
            send("2 0 0\n");
            lastSent = System.currentTimeMillis();
        }
    }

    private static void send(String s) {
        if (!running || out == null) return;
        try {
            out.write(s.getBytes());
            out.flush();
        } catch (Exception e) {
            running = false;
            Logger.log("TouchMux send failed: " + e);
        }
    }

    public static void stop() {
        running = false;
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        socket = null;
        out = null;
    }
}
