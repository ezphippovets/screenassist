package com.android.accessibility.screenassist;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import rikka.shizuku.Shizuku;

public final class AdsTracker {
    private static final String PREF = "ads_prefs";
    private static final String K_X = "raw_x";
    private static final String K_Y = "raw_y";
    private static final String K_CAL = "calibrated";
    private static final String K_ONLY = "ads_only";

    private static volatile boolean adsHeld = false;
    private static volatile boolean calibrating = false;
    private static volatile boolean available = false;
    private static volatile boolean running = false;
    private static volatile int targetRawX = -1;
    private static volatile int targetRawY = -1;
    private static volatile boolean adsOnlyEnabled = true;

    private static SharedPreferences prefs;

    public static void init(Context ctx) {
        if (prefs == null) {
            prefs = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
            targetRawX = prefs.getInt(K_X, -1);
            targetRawY = prefs.getInt(K_Y, -1);
            adsOnlyEnabled = prefs.getBoolean(K_ONLY, true);
        }
        if (!running) {
            running = true;
            start();
        }
    }

    public static boolean isAdsOnlyEnabled() { return adsOnlyEnabled; }
    public static void setAdsOnlyEnabled(boolean v) {
        adsOnlyEnabled = v;
        if (prefs != null) prefs.edit().putBoolean(K_ONLY, v).apply();
    }
    public static boolean isCalibrated() { return targetRawX != -1 && targetRawY != -1; }
    public static boolean isAdsHeld() { return adsHeld; }
    public static boolean isAvailable() { return available; }
    public static boolean isCalibrating() { return calibrating; }

    public static void startCalibration() {
        calibrating = true;
        adsHeld = false;
    }

    public static void stopCalibration() {
        calibrating = false;
    }

    public static void clearCalibration() {
        targetRawX = -1;
        targetRawY = -1;
        calibrating = false;
        if (prefs != null) {
            prefs.edit().remove(K_X).remove(K_Y).remove(K_CAL).apply();
        }
    }

    private static void saveCalibration(int x, int y) {
        targetRawX = x;
        targetRawY = y;
        calibrating = false;
        if (prefs != null) {
            prefs.edit().putInt(K_X, x).putInt(K_Y, y).putBoolean(K_CAL, true).apply();
        }
        Logger.log("ADS calibrated raw=" + x + "," + y);
    }

    private static void start() {
        new Thread(() -> {
            Process p = null;
            try {
                // Рефлексия для вызова приватного метода newProcess
                Class<?> clazz = Class.forName("rikka.shizuku.Shizuku");
                Method method = clazz.getDeclaredMethod(
                        "newProcess",
                        String[].class,
                        String[].class,
                        String.class
                );
                method.setAccessible(true);

                Object remoteProcess = method.invoke(
                        null,
                        new String[]{"sh", "-c", "getevent -lt"},
                        null,
                        null
                );

                p = (Process) remoteProcess;
                if (p == null) return;

                available = true;
                BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
                Map<Integer, int[]> slots = new HashMap<>();
                Map<Integer, Boolean> slotDown = new HashMap<>();
                int curSlot = 0;
                String line;
                long lastCalSave = 0;

                while ((line = br.readLine()) != null) {
                    if (line.startsWith("add device")) {
                        slots.clear(); slotDown.clear();
                        continue;
                    }
                    if (line.contains("ABS_MT_SLOT")) {
                        curSlot = parseHex(line);
                    } else if (line.contains("ABS_MT_TRACKING_ID")) {
                        int id = parseHex(line);
                        if (id == -1 || id == 0xffffffff) {
                            slotDown.put(curSlot, false);
                        } else {
                            slotDown.put(curSlot, true);
                        }
                    } else if (line.contains("ABS_MT_POSITION_X")) {
                        int x = parseHex(line);
                        int[] pos = slots.get(curSlot);
                        if (pos == null) { pos = new int[]{x, -1}; slots.put(curSlot, pos); }
                        else pos[0] = x;
                    } else if (line.contains("ABS_MT_POSITION_Y")) {
                        int y = parseHex(line);
                        int[] pos = slots.get(curSlot);
                        if (pos == null) { pos = new int[]{-1, y}; slots.put(curSlot, pos); }
                        else pos[1] = y;
                    }

                    if (calibrating && System.currentTimeMillis() - lastCalSave > 600) {
                        for (Map.Entry<Integer, Boolean> e : slotDown.entrySet()) {
                            if (Boolean.TRUE.equals(e.getValue())) {
                                int[] pos = slots.get(e.getKey());
                                if (pos != null && pos[0] > 0 && pos[1] > 0) {
                                    saveCalibration(pos[0], pos[1]);
                                    lastCalSave = System.currentTimeMillis();
                                    break;
                                }
                            }
                        }
                    }

                    boolean held = false;
                    if (targetRawX != -1 && targetRawY != -1) {
                        for (Map.Entry<Integer, Boolean> e : slotDown.entrySet()) {
                            if (Boolean.TRUE.equals(e.getValue())) {
                                int[] pos = slots.get(e.getKey());
                                if (pos != null) {
                                    int dx = pos[0] - targetRawX;
                                    int dy = pos[1] - targetRawY;
                                    if (dx * dx + dy * dy < 220 * 220) {
                                        held = true;
                                        break;
                                    }
                                }
                            }
                        }
                    }
                    adsHeld = held;
                }
            } catch (Throwable t) {
                available = false;
                Logger.log("AdsTracker getevent failed: " + t.getMessage());
            } finally {
                if (p != null) p.destroy();
                running = false;
            }
        }, "ads-tracker").start();
    }

    private static int parseHex(String line) {
        try {
            int idx = line.lastIndexOf(" ");
            if (idx < 0) return -1;
            String hex = line.substring(idx + 1).trim();
            long val = Long.parseLong(hex, 16);
            if (val > 0x7fffffffL) return -1;
            return (int) val;
        } catch (Throwable t) {
            return -1;
        }
    }
}
