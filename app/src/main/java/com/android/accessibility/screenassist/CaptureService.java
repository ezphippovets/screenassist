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
import android.util.Log;
import android.view.WindowManager;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

public class CaptureService extends Service {
    public static volatile boolean isRunning = false;
    private static final String TAG = "CaptureService";
    private static final String CH = "sa";
    private static final int FOV_PX = 380;
    private static final int SCALE = 2;

    private MediaProjection proj;
    private VirtualDisplay vdisp;
    private ImageReader reader;
    private int realW, realH, capW, capH, DPI;

    private HandlerThread ht;
    private Handler bg;
    private volatile boolean running = true;

    private CvEngine cv = new CvEngine();
    private Humanizer hm = new Humanizer();
    private int frameCounter = 0;
    private int logCounter = 0;

    private void log(String msg) {
        Log.d(TAG, msg);
        try {
            File f = new File(getExternalFilesDir(null), "capture_log.txt");
            FileWriter w = new FileWriter(f, true);
            String time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
            w.write(time + " | " + msg + "\n");
            w.close();
        } catch (IOException ignored) {}
    }

    @Override public void onCreate() {
        super.onCreate();
        log("onCreate");
        ht = new HandlerThread("cv");
        ht.start();
        bg = new Handler(ht.getLooper());
        createChannel();
        hm.onMatchStart();
    }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, "Screen Assist",
            NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        log("channel created");
    }

    private Notification notif() {
        if (Build.VERSION.SDK_INT >= 26) {
            return new Notification.Builder(this, CH)
                .setContentTitle("Screen Assist")
                .setContentText("running")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build();
        } else {
            return new Notification.Builder(this)
                .setContentTitle("Screen Assist")
                .setContentText("running")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build();
        }
    }

    @Override public int onStartCommand(Intent it, int f, int id) {
        int code = it != null ? it.getIntExtra("code", -1) : -1;
        Intent data = it != null ? it.getParcelableExtra("data") : null;
        log("onStartCommand code=" + code + " data=" + (data != null));

        Notification n = notif();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, n);
        }
        log("startForeground OK");

        if (data == null) {
            log("data == null, stopSelf");
            stopSelf();
            return START_NOT_STICKY;
        }

        try {
            MediaProjectionManager mpm = (MediaProjectionManager)
                getSystemService(MEDIA_PROJECTION_SERVICE);
            proj = mpm.getMediaProjection(code, data);
            log("getMediaProjection returned: " + (proj != null));
        } catch (Exception e) {
            log("getMediaProjection FAILED: " + e);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (proj == null) {
            log("proj == null, stopSelf");
            stopSelf();
            return START_NOT_STICKY;
        }

        proj.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() {
                log("MediaProjection onStop");
                running = false;
                isRunning = false;
                stopSelf();
            }
        }, bg);
        log("callback registered");

        try {
            updateSize();
            log("size real=" + realW + "x" + realH + " cap=" + capW + "x" + capH);
            createVirtualDisplay();
            isRunning = true;
            log("VirtualDisplay created, isRunning=true");
        } catch (Exception e) {
            log("createVirtualDisplay FAILED: " + e);
            stopSelf();
            return START_NOT_STICKY;
        }

        return START_NOT_STICKY;
    }

    private void updateSize() {
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        realW = dm.widthPixels;
        realH = dm.heightPixels;
        DPI = dm.densityDpi;
        capW = Math.max(1, realW / SCALE);
        capH = Math.max(1, realH / SCALE);
    }

    private void createVirtualDisplay() {
        if (reader != null) { reader.close(); reader = null; }
        if (vdisp != null) { vdisp.release(); vdisp = null; }

        reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2);
        vdisp = proj.createVirtualDisplay("sa", capW, capH, DPI,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.getSurface(), null, bg);
        reader.setOnImageAvailableListener(this::onFrame, bg);
    }

    private void onFrame(ImageReader r) {
        if (!running) return;

        AssistService svc = AssistService.INST != null ? AssistService.INST.get() : null;
        if (svc == null) return;

        Image img = null;
        try { img = r.acquireLatestImage(); } catch (Exception e) { return; }
        if (img == null) return;

        try {
            Image.Plane p = img.getPlanes()[0];
            ByteBuffer buf = p.getBuffer();
            int rowStride = p.getRowStride();
            int pixelStride = p.getPixelStride();
            int iw = img.getWidth();
            int ih = img.getHeight();

            ArrayList<CvEngine.Blob> blobs = cv.scan(buf, rowStride, pixelStride,
                                                     iw, ih, FOV_PX);

            logCounter++;
            if (logCounter % 45 == 0) {
                log("frame " + iw + "x" + ih + " fg=" + svc.isGameForeground()
                    + " blobs=" + blobs.size());
            }

            if (blobs.isEmpty()) return;

            float capCx = iw / 2f;
            float capCy = ih / 2f;
            CvEngine.Blob target = cv.nearestToCenter(blobs, capCx, capCy, FOV_PX);
            if (target == null) return;

            if (hm.inSpawnPause()) return;
            if (hm.inKillPause()) return;
            if (hm.randomHandsOff()) return;
            if (hm.shouldSkipThisTick()) return;
            if (!hm.cooldownElapsed()) return;

            float[] jt = hm.jitterTarget(target.cx, target.cy);
            float dxCap = jt[0] - capCx;
            float dyCap = jt[1] - capCy;
            float lenCap = (float) Math.sqrt(dxCap * dxCap + dyCap * dyCap);
            if (lenCap < 6) return;

            float mvXCap = dxCap * hm.strength();
            float mvYCap = dyCap * hm.strength();

            // жёсткое ограничение шага — не даём прицелу «дёргаться»
            float mvLen = (float) Math.sqrt(mvXCap * mvXCap + mvYCap * mvYCap);
            int maxStepCap = hm.maxStep();
            if (mvLen > maxStepCap) {
                mvXCap *= maxStepCap / mvLen;
                mvYCap *= maxStepCap / mvLen;
            }

            // микро-шум, чтобы движение не было линейным
            mvXCap += (float)(Math.random() - 0.5) * 1.5f;
            mvYCap += (float)(Math.random() - 0.5) * 1.5f;

            float scaleX = realW / (float) iw;
            float scaleY = realH / (float) ih;
            float mvXReal = mvXCap * scaleX;
            float mvYReal = mvYCap * scaleY;

            // старт в верхней свободной зоне, чтобы не перекрывать джойстик
            float startX = realW * 0.5f;
            float startY = realH * 0.08f;

            float bend = (float)(Math.random() - 0.5) * 6f;
            long dur = hm.swipeDuration();
            svc.fireSmoothSwipe(startX, startY,
                                startX + mvXReal, startY + mvYReal,
                                dur, bend);
            hm.markAim();

            if (logCounter % 45 == 0) {
                log("AIM target=(" + (int)target.cx + "," + (int)target.cy + ")"
                    + " len=" + (int)lenCap + " move=(" + (int)mvXReal + "," + (int)mvYReal + ")");
            }

            if (lenCap > FOV_PX * 0.9f) hm.notifyLikelyKill();

        } finally {
            img.close();
        }

        frameCounter++;
        if (frameCounter % 30 == 0) {
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            DisplayMetrics dm = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(dm);
            int nw = dm.widthPixels;
            int nh = dm.heightPixels;
            if (nw != realW || nh != realH) {
                updateSize();
                bg.post(this::createVirtualDisplay);
            }
        }
    }

    @Override public void onDestroy() {
        log("onDestroy");
        running = false;
        isRunning = false;
        if (vdisp != null) { vdisp.release(); vdisp = null; }
        if (reader != null) { reader.close(); reader = null; }
        if (proj != null) { proj.stop(); proj = null; }
        if (ht != null) ht.quitSafely();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}@Override public IBinder onBind(Intent i) { return null; }
}
