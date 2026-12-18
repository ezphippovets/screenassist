package com.android.accessibility.screenassist;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class AssistActivity extends Activity {
    private static final int REQ_CAPTURE = 2001;
    private static final int REQ_NOTIF = 2002;
    private TextView status;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);

        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(60, 120, 60, 60);

        status = new TextView(this);
        status.setText("status: idle");
        status.setTextSize(18);

        // Запрос POST_NOTIFICATIONS на Android 13+
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
            }
        }

        Button a11y = new Button(this);
        a11y.setText("1. enable accessibility service");
        a11y.setOnClickListener(v ->
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        Button cap = new Button(this);
        cap.setText("2. grant capture");
        cap.setOnClickListener(v -> {
            MediaProjectionManager mpm = (MediaProjectionManager)
                getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
        });

        Button test = new Button(this);
        test.setText("3. test swipe");
        test.setOnClickListener(v -> {
            AssistService svc = AssistService.INST != null ? AssistService.INST.get() : null;
            if (svc == null) {
                status.setText("status: a11y NOT connected");
                return;
            }
            svc.fireSwipe(600, 400, 700, 450, 200);
            status.setText("status: swipe sent");
        });

        Button stop = new Button(this);
        stop.setText("4. stop capture");
        stop.setOnClickListener(v -> stopService(new Intent(this, CaptureService.class)));

        ll.addView(status);
        ll.addView(a11y);
        ll.addView(cap);
        ll.addView(test);
        ll.addView(stop);
        setContentView(ll);
    }

    @Override protected void onResume() {
        super.onResume();
        AssistService svc = AssistService.INST != null ? AssistService.INST.get() : null;
        status.setText("status: a11y=" + (svc != null) + " capture=" + CaptureService.isRunning);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAPTURE && res == RESULT_OK && data != null) {
            Intent svc = new Intent(this, CaptureService.class);
            svc.putExtra("code", res);
            svc.putExtra("data", data);
            // На Android 8+ используем startForegroundService
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
            status.setText("status: capture starting...");
        } else {
            status.setText("status: capture denied (res=" + res + ")");
        }
    }
}
