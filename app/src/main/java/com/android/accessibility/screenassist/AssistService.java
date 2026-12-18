package com.android.accessibility.screenassist;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;
import java.lang.ref.WeakReference;

public class AssistService extends AccessibilityService {
    public static volatile WeakReference<AssistService> INST;
    private static final String GAME = "com.activision.callofduty.shooter";
    private volatile boolean gameForeground = false;

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        INST = new WeakReference<>(this);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = e.getPackageName();
        gameForeground = pkg != null && GAME.contentEquals(pkg);
    }

    public boolean isGameForeground() { return gameForeground; }

    // плавный свайп по кривой Безье — движение не выглядит «резким рывком»
    public void fireSmoothSwipe(float fromX, float fromY, float toX, float toY,
                                long durMs, float bend) {
        float ctrl1X = fromX + (toX - fromX) * 0.33f + bend;
        float ctrl1Y = fromY + (toY - fromY) * 0.33f - bend;
        float ctrl2X = fromX + (toX - fromX) * 0.66f - bend;
        float ctrl2Y = fromY + (toY - fromY) * 0.66f + bend;

        Path p = new Path();
        p.moveTo(fromX, fromY);
        p.cubicTo(ctrl1X, ctrl1Y, ctrl2X, ctrl2Y, toX, toY);

        GestureDescription.StrokeDescription s =
            new GestureDescription.StrokeDescription(p, 0, Math.max(30, durMs));
        dispatchGesture(new GestureDescription.Builder().addStroke(s).build(),
                        null, null);
    }

    public void fireSwipe(float fromX, float fromY, float toX, float toY, long durMs) {
        fireSmoothSwipe(fromX, fromY, toX, toY, durMs, 0f);
    }

    @Override public void onInterrupt() {}

    @Override public boolean onUnbind(Intent i) {
        INST = null;
        return super.onUnbind(i);
    }
}
