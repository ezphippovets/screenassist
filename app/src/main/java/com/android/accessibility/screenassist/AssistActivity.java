package com.android.accessibility.screenassist;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import rikka.shizuku.Shizuku;

public class AssistActivity extends Activity {
    private static final int REQ_CAPTURE = 2001;
    private static final int REQ_NOTIF = 2002;
    private static final int REQ_SHIZUKU = 2003;
    private TextView status;
    private Button adsOnlyBtn;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Logger.init(this);
        AdsTracker.init(this);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);

        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(60, 50, 60, 50);

        status = new TextView(this);
        status.setText("status: idle");
        status.setTextSize(16);

        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
            }
        }

        Shizuku.addRequestPermissionResultListener((req, grant) -> runOnUiThread(() -> {
            if (grant == PackageManager.PERMISSION_GRANTED) {
                ShizukuInput.init();
            }
        }));

        Button a11y = new Button(this);
        a11y.setText("1. enable accessibility service");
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

        Button calAds = new Button(this);
        calAds.setText("4. calibrate ADS button (tap then touch ADS spot)");
        calAds.setOnClickListener(v -> {
            AdsTracker.startCalibration();
            status.setText("CALIBRATING ADS: touch where ADS button is in game...");
            ll.postDelayed(() -> status.setText("status: adsCal=" + AdsTracker.isCalibrated()
                + " raw=" + AdsTracker.isAdsHeld()), 2500);
        });

        adsOnlyBtn = new Button(this);
        adsOnlyBtn.setText("5. ADS-only: " + (AdsTracker.isAdsOnlyEnabled() ? "ON" : "OFF"));
        adsOnlyBtn.setOnClickListener(v -> {
            boolean next = !AdsTracker.isAdsOnlyEnabled();
            AdsTracker.setAdsOnlyEnabled(next);
            adsOnlyBtn.setText("5. ADS-only: " + (next ? "ON" : "OFF"));
        });

        Button test = new Button(this);
        test.setText("6. test shizuku swipe");
        test.setOnClickListener(v -> {
            if (!ShizukuInput.isReady()) {
                status.setText("status: shizuku NOT ready");
                return;
            }
            new Thread(() -> {
                ShizukuInput.swipe(600, 400, 700, 450, 50);
                runOnUiThread(() -> status.setText("status: swipe sent"));
            }).start();
        });

        Button stop = new Button(this);
        stop.setText("7. stop capture");
        stop.setOnClickListener(v -> stopService(new Intent(this, CaptureService.class)));

        ll.addView(status);
        ll.addView(a11y);
        ll.addView(shiz);
        ll.addView(cap);
        ll.addView(calAds);
        ll.addView(adsOnlyBtn);
        ll.addView(test);
        ll.addView(stop);
        setContentView(ll);
    }

    private void setupShizuku() {
        if (!Shizuku.pingBinder()) {
            status.setText("status: shizuku not running");
            return;
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            ShizukuInput.init();
        } else {
            Shizuku.requestPermission(REQ_SHIZUKU);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        AssistService svc = AssistService.INST != null ? AssistService.INST.get() : null;
        status.setText("a11y=" + (svc != null)
            + " cap=" + CaptureService.isRunning
            + " shiz=" + ShizukuInput.isReady()
            + " adsCal=" + AdsTracker.isCalibrated()
            + " adsAvail=" + AdsTracker.isAvailable());
        setupShizuku();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAPTURE && res == RESULT_OK && data != null) {
            Intent svc = new Intent(this, CaptureService.class);
            svc.putExtra("code", res);
            svc.putExtra("data", data);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
            else startService(svc);
            status.setText("status: capture starting...");
        } else {
            status.setText("status: capture denied");
        }
    }
}
