package com.android.accessibility.screenassist;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;

public class AssistActivity extends Activity {
    private static final int REQ = 2001;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(60, 180, 60, 60);

        Button a11y = new Button(this);
        a11y.setText("1. enable screen assist service");
        a11y.setOnClickListener(v ->
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        Button cap = new Button(this);
        cap.setText("2. grant screen capture");
        cap.setOnClickListener(v -> {
            MediaProjectionManager mpm = (MediaProjectionManager)
                getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ);
        });

        ll.addView(a11y);
        ll.addView(cap);
        setContentView(ll);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ && res == RESULT_OK && data != null) {
            AssistService.stashProjection(res, data);
        }
    }
}
