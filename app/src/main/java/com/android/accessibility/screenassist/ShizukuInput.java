package com.android.accessibility.screenassist;

import android.os.IBinder;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;
import java.lang.reflect.Method;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

public final class ShizukuInput {
    // валидный id в пределах 0..31, не пересекается с пальцами 0/1/2
    private static final int POINTER_ID = 10;
    private static volatile Object inputManagerProxy;
    private static volatile Method injectMethod;
    private static volatile boolean ready = false;

    public static boolean isReady() { return ready; }

    public static synchronized boolean init() {
        if (ready) return true;
        try {
            IBinder service = SystemServiceHelper.getSystemService("input");
            if (service == null) return false;
            IBinder wrapped = new ShizukuBinderWrapper(service);

            Class<?> stubClass = Class.forName("android.hardware.input.IInputManager$Stub");
            Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
            Object proxy = asInterface.invoke(null, wrapped);

            Method inject = proxy.getClass().getMethod(
                "injectInputEvent", InputEvent.class, int.class);
            inputManagerProxy = proxy;
            injectMethod = inject;
            ready = true;
            Logger.log("ShizukuInput init OK");
            return true;
        } catch (Throwable t) {
            Logger.log("ShizukuInput init failed: " + t);
            ready = false;
            return false;
        }
    }

    public static boolean inject(MotionEvent event) {
        if (!ready) return false;
        try {
            Object result = injectMethod.invoke(inputManagerProxy, event, 0);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            Logger.log("inject failed: " + t);
            return false;
        }
    }

    public static boolean swipe(float x1, float y1, float x2, float y2, long durMs) {
        if (!ready) return false;
        long downTime = SystemClock.uptimeMillis();

        MotionEvent down = MotionEvent.obtain(downTime, downTime,
            MotionEvent.ACTION_DOWN, 1, buildProps(), buildCoords(x1, y1),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        boolean okDown = inject(down);
        down.recycle();

        if (!okDown) {
            Logger.log("DOWN inject=false at (" + (int)x1 + "," + (int)y1 + ")");
            return false;
        }

        int steps = Math.max(6, (int)(durMs / 15));
        for (int i = 1; i <= steps; i++) {
            float t = i / (float)steps;
            float x = x1 + (x2 - x1) * t;
            float y = y1 + (y2 - y1) * t;
            long now = SystemClock.uptimeMillis();
            MotionEvent move = MotionEvent.obtain(downTime, now,
                MotionEvent.ACTION_MOVE, 1, buildProps(), buildCoords(x, y),
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            inject(move);
            move.recycle();
            try { Thread.sleep(Math.max(8, durMs / steps)); }
            catch (InterruptedException ignored) {}
        }

        long upTime = SystemClock.uptimeMillis();
        MotionEvent up = MotionEvent.obtain(downTime, upTime,
            MotionEvent.ACTION_UP, 1, buildProps(), buildCoords(x2, y2),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        inject(up);
        up.recycle();
        return true;
    }

    private static MotionEvent.PointerProperties[] buildProps() {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[1];
        props[0] = new MotionEvent.PointerProperties();
        props[0].id = POINTER_ID;
        props[0].toolType = MotionEvent.TOOL_TYPE_FINGER;
        return props;
    }

    private static MotionEvent.PointerCoords[] buildCoords(float x, float y) {
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[1];
        coords[0] = new MotionEvent.PointerCoords();
        coords[0].x = x;
        coords[0].y = y;
        coords[0].pressure = 1f;
        coords[0].size = 1f;
        return coords;
    }
}
