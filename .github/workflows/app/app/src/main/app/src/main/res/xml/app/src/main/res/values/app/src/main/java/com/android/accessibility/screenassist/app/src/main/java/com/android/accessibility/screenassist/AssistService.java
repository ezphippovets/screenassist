package com.android.accessibility.screenassist;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;
import java.lang.ref.WeakReference;

public class AssistService extends AccessibilityService {
    public static volatile WeakReference<AssistService> INST;
    private static volatile int stashedCode = -1;
    private static volatile Intent stashedData;

    private static final String GAME = "com.activision.callofduty.shooter";
    private volatile boolean gameForeground = false;

    public static void stashProjection(int code, Intent data) {
        stashedCode = code; stashedData = data;
    }

    public static boolean hasProjection() {
        return stashedCode != -1 && stashedData != null;
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        INST = new WeakReference<>(this);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = e.getPackageName();
        boolean inGame = pkg != null && GAME.contentEquals(pkg);

        if (inGame && !gameForeground) {
            gameForeground = true;
            if (hasProjection()) {
                Intent svc = new Intent(this, CaptureService.class);
                svc.putExtra("code", stashedCode);
                svc.putExtra("data", stashedData);
                startForegroundService(svc);
            }
        } else if (!inGame && gameForeground) {
            gameForeground = false;
            stopService(new Intent(this, CaptureService.class));
        }
    }

    public boolean isGameForeground() { return gameForeground; }

    public void fireSwipe(float fromX, float fromY, float toX, float toY, long durMs) {
        Path p = new Path();
        p.moveTo(fromX, fromY);
        p.lineTo(toX, toY);
        GestureDescription.StrokeDescription s =
            new GestureDescription.StrokeDescription(p, 0, durMs);
        dispatchGesture(new GestureDescription.Builder().addStroke(s).build(),
                        null, null);
    }

    @Override public void onInterrupt() {}

    @Override public boolean onUnbind(Intent i) {
        INST = null;
        return super.onUnbind(i);
    }
}
