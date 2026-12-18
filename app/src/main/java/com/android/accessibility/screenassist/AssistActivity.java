package com.android.accessibility.screenassist;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import rikka.shizuku.Shizuku;

public class AssistActivity extends Activity {
    private static final int REQ_CAPTURE = 2001;
    private static final int REQ_NOTIF = 2002;
    private static final int REQ_SHIZUKU = 2003;
    private TextView status;
    private SharedPreferences prefs;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Logger.init(this);
        prefs = getSharedPreferences("swipe_prefs", MODE_PRIVATE);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);

        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(60, 40, 60, 40);

        status = new TextView(this);
        status.setText("status: idle");
        status.setTextSize(15);

        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
            }
        }

        Shizuku.addRequestPermissionResultListener((req, grant) -> runOnUiThread(() -> {
            if (grant == PackageManager.PERMISSION_GRANTED) ShizukuInput.init();
        }));

        Button a11y = new Button(this);
        a11y.setText("1. enable accessibility service");
        a11y.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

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
                ShizukuInput.swipe(600, 400, 700, 450, 40);
                runOnUiThread(() -> status.setText("status: swipe sent"));
            }).start();
        });

        Button stop = new Button(this);
        stop.setText("5. stop capture");
        stop.setOnClickListener(v -> stopService(new Intent(this, CaptureService.class)));

        // поля настройки стартовой точки свайпа
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView label = new TextView(this);
        label.setText("start X%,Y%: ");

        EditText ex = new EditText(this);
        ex.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        ex.setText(String.valueOf((int)(prefs.getFloat("start_x", 0.30f) * 100)));
        ex.setWidth(100);

        EditText ey = new EditText(this);
        ey.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        ey.setText(String.valueOf((int)(prefs.getFloat("start_y", 0.35f) * 100)));
        ey.setWidth(100);

        Button save = new Button(this);
        save.setText("save");
        save.setOnClickListener(v -> {
            try {
                float x = Float.parseFloat(ex.getText().toString()) / 100f;
                float y = Float.parseFloat(ey.getText().toString()) / 100f;
                x = Math.max(0.05f, Math.min(0.95f, x));
                y = Math.max(0.05f, Math.min(0.95f, y));
                prefs.edit().putFloat("start_x", x).putFloat("start_y", y).apply();
                status.setText("saved: start = " + (int)(x * 100) + "%, " + (int)(y * 100) + "%");
            } catch (Exception e) {
                status.setText("bad numbers");
            }
        });

        row.addView(label);
        row.addView(ex);
        row.addView(ey);
        row.addView(save);

        ll.addView(status);
        ll.addView(a11y);
        ll.addView(shiz);
        ll.addView(cap);
        ll.addView(test);
        ll.addView(stop);
        ll.addView(row);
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
            + " start=" + (int)(prefs.getFloat("start_x", 0.30f) * 100) + "%,"
            + (int)(prefs.getFloat("start_y", 0.35f) * 100) + "%");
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
