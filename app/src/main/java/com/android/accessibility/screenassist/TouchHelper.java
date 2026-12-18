package com.android.accessibility.screenassist;

import android.content.Context;
import java.io.File;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.Socket;

public final class TouchHelper {
    private static final int PORT = 12345;
    private static volatile Socket socket;
    private static volatile OutputStream out;
    private static volatile boolean running = false;

    public static boolean start() {
        if (running) return true;
        Context ctx = Logger.getAppContext();
        if (ctx == null) return false;

        try {
            // nativeLibraryDir — это папка (без / в конце), File сам добавит разделитель
            File soFile = new File(ctx.getApplicationInfo().nativeLibraryDir, "libtouch_helper.so");
            String soPath = soFile.getAbsolutePath();
            Logger.log("TouchHelper trying: " + soPath);

            if (!soFile.exists()) {
                Logger.log("TouchHelper: .so not found");
                return false;
            }

            // newProcess в Shizuku приватный — вызываем через рефлексию
            Class<?> shizukuClass = Class.forName("rikka.shizuku.Shizuku");
            Method newProcess = shizukuClass.getDeclaredMethod(
                "newProcess", String[].class, String[].class, String.class);
            newProcess.setAccessible(true);

            Object proc = newProcess.invoke(
                null,
                new String[]{soPath, "--port", String.valueOf(PORT)},
                null,
                null
            );
            if (proc == null) {
                Logger.log("TouchHelper: process null");
                return false;
            }

            // ждём, пока helper поднимет сокет
            for (int i = 0; i < 30; i++) {
                try {
                    socket = new Socket("127.0.0.1", PORT);
                    out = socket.getOutputStream();
                    running = true;
                    Logger.log("TouchHelper started on port " + PORT);
                    return true;
                } catch (Exception e) {
                    Thread.sleep(100);
                }
            }
            Logger.log("TouchHelper: socket timeout");
        } catch (Throwable t) {
            Logger.log("TouchHelper start failed: " + t);
        }
        return false;
    }

    public static boolean isRunning() { return running; }

    public static void aimDown(float x, float y) {
        send("1 " + (int)x + " " + (int)y + "\n");
    }

    public static void aimMove(float x, float y) {
        send("2 " + (int)x + " " + (int)y + "\n");
    }

    public static void aimUp() {
        send("3\n");
    }

    private static void send(String s) {
        if (!running || out == null) return;
        try {
            out.write(s.getBytes());
            out.flush();
        } catch (Exception e) {
            running = false;
            Logger.log("TouchHelper send failed: " + e);
        }
    }

    public static void stop() {
        running = false;
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        socket = null;
        out = null;
    }
}
