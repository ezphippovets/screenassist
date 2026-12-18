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

import rikka.shizuku.Shizuku;

public class AssistActivity extends Activity {
    private static final int REQ_CAPTURE = 2001;
    private static final int REQ_NOTIF = 2002;
    private static final int REQ_SHIZUKU = 2003;
    private TextView status;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);

        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(60, 80, 60, 60);

        status = new TextView(this);
        status.setText("status: idle");
        status.setTextSize(18);

        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
            }
        }

        Shizuku.addRequestPermissionResultListener((req, grant) -> {
            runOnUiThread(() -> {
                if (grant == PackageManager.PERMISSION_GRANTED) {
                    if (ShizukuInput.init()) {
                        status.setText("status: shizuku OK");
                    } else {
                        status.setText("status: shizuku init FAILED");
                    }
                } else {
                    status.setText("status: shizuku permission denied");
                }
            });
        });

        Shizuku.addBinderReceivedListenerSticky(() -> runOnUiThread(this::setupShizuku));

        Button a11y = new Button(this);
        a11y.setText("1. enable accessibility service (foreground detect)");
        a11y.setOnClickListener(v ->
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        Button shiz = new Button(this);
        shiz.setText("2. grant shizuku");
        shiz.setOnClickListener(v -> setupShizuku());

        Button cap = new Button(this);
        cap.setText("3. grant capture");
        cap.setOnClickListener(v -> {
            MediaProjectionManager mpm = (MediaProjectionManager)
                getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
        });

        Button test = new Button(this);
        test.setText("4. test shizuku swipe");
        test.setOnClickListener(v -> {
            if (!ShizukuInput.isReady()) {
                status.setText("status: shizuku NOT ready");
                return;
            }
            new Thread(() -> {
                ShizukuInput.swipe(600, 400, 700, 450, 100);
                runOnUiThread(() -> status.setText("status: shizuku swipe sent"));
            }).start();
        });

        Button stop = new Button(this);
        stop.setText("5. stop capture");
        stop.setOnClickListener(v -> stopService(new Intent(this, CaptureService.class)));

        ll.addView(status);
        ll.addView(a11y);
        ll.addView(shiz);
        ll.addView(cap);
        ll.addView(test);
        ll.addView(stop);
        setContentView(ll);
    }

    private void setupShizuku() {
        if (!Shizuku.pingBinder()) {
            status.setText("status: shizuku not running — открой приложение Shizuku");
            return;
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            if (ShizukuInput.init()) {
                status.setText("status: shizuku OK");
            } else {
                status.setText("status: shizuku init FAILED");
            }
        } else {
            Shizuku.requestPermission(REQ_SHIZUKU);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        AssistService svc = AssistService.INST != null ? AssistService.INST.get() : null;
        status.setText("status: a11y=" + (svc != null)
            + " capture=" + CaptureService.isRunning
            + " shizuku=" + ShizukuInput.isReady());
        setupShizuku();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAPTURE && res == RESULT_OK && data != null) {
            Intent svc = new Intent(this, CaptureService.class);
            svc.putExtra("code", res);
            svc.putExtra("data", data);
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
