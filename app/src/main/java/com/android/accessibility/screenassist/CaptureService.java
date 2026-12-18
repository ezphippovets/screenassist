package com.android.accessibility.screenassist;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.DisplayMetrics;
import java.nio.ByteBuffer;
import java.util.ArrayList;

public class CaptureService extends Service {
    private static final String CH = "sa";
    private static final int FOV_PX = 320;

    private MediaProjection proj;
    private VirtualDisplay vdisp;
    private ImageReader reader;
    private int W, H, DPI;

    private final HandlerThread ht = new HandlerThread("cv");
    private Handler bg;
    private volatile boolean running = true;

    private CvEngine cv = new CvEngine();
    private Humanizer hm = new Humanizer();

    @Override public void onCreate() {
        super.onCreate();
        Notification n = notif();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, n);
        }
        ht.start();
        bg = new Handler(ht.getLooper());
        DisplayMetrics dm = getResources().getDisplayMetrics();
        W = dm.widthPixels; H = dm.heightPixels; DPI = dm.densityDpi;
        hm.onMatchStart();
    }

    @Override public int onStartCommand(Intent it, int f, int id) {
        int code = it.getIntExtra("code", -1);
        Intent data = it.getParcelableExtra("data");
        if (code == -1 || data == null) { stopSelf(); return START_NOT_STICKY; }

        MediaProjectionManager mpm = (MediaProjectionManager)
            getSystemService(MEDIA_PROJECTION_SERVICE);
        proj = mpm.getMediaProjection(code, data);

        reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2);
        vdisp = proj.createVirtualDisplay("sa", W, H, DPI,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.getSurface(), null, bg);

        reader.setOnImageAvailableListener(this::onFrame, bg);
        return START_NOT_STICKY;
    }

    private void onFrame(ImageReader r) {
        if (!running) return;
        AssistService svc = AssistService.INST != null ? AssistService.INST.get() : null;
        if (svc == null || !svc.isGameForeground()) return;

        Image img = null;
        try { img = r.acquireLatestImage(); } catch (Exception e) { return; }
        if (img == null) return;

        try {
            Image.Plane p = img.getPlanes()[0];
            ByteBuffer buf = p.getBuffer();
            int rowStride = p.getRowStride();
            int pixelStride = p.getPixelStride();

            ArrayList<CvEngine.Blob> blobs =
                cv.scan(buf, rowStride, pixelStride, img.getWidth(), img.getHeight());

            if (blobs.isEmpty()) return;

            float cx = W / 2f, cy = H / 2f;
            CvEngine.Blob target = cv.nearestToCenter(blobs, cx, cy, FOV_PX);
            if (target == null) return;

            if (hm.inSpawnPause()) return;
            if (hm.inKillPause()) return;
            if (hm.randomHandsOff()) return;
            if (hm.shouldSkipThisTick()) return;
            if (!hm.cooldownElapsed()) return;

            float[] jt = hm.jitterTarget(target.cx, target.cy);
            float dx = jt[0] - cx;
            float dy = jt[1] - cy;
            float len = (float) Math.sqrt(dx*dx + dy*dy);
            if (len < 4) return;

            float strength = hm.strength();
            int maxStep = hm.maxStep();
            float mvX = dx * strength;
            float mvY = dy * strength;
            float mvLen = (float) Math.sqrt(mvX*mvX + mvY*mvY);
            if (mvLen > maxStep) {
                mvX *= maxStep / mvLen;
                mvY *= maxStep / mvLen;
            }

            mvX += (float)(Math.random() - 0.5) * 1.5f;
            mvY += (float)(Math.random() - 0.5) * 1.5f;

            long dur = hm.swipeDuration();
            svc.fireSwipe(cx, cy, cx + mvX, cy + mvY, dur);
            hm.markAim();

            if (len > FOV_PX * 0.9f) hm.notifyLikelyKill();

        } finally {
            img.close();
        }
    }

    private Notification notif() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
            CH, "sa", NotificationManager.IMPORTANCE_MIN));
        return new Notification.Builder(this, CH)
            .setContentTitle("screen assist")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build();
    }

    @Override public void onDestroy() {
        running = false;
        if (vdisp != null) vdisp.release();
        if (proj != null) proj.stop();
        ht.quitSafely();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
