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
import android.view.WindowManager;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CaptureService extends Service {
    public static volatile boolean isRunning = false;
    private static final String CH = "sa";
    private static final int FOV_PX = 300;
    private static final int SCALE = 2;

    // предиктив: на сколько мс вперёд ведём цель
    private static final float LEAD_MS = 120f;
    // максимум свинга в cap-пикселях, чтобы не улететь на другой конец
    private static final float MAX_LEAD_PX = 70f;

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

    private final ExecutorService swipeExec = Executors.newSingleThreadExecutor();

    // состояние предиктива
    private float lastTx = -1, lastTy = -1;
    private long lastTTime = 0;
    private float velX = 0, velY = 0;

    @Override public void onCreate() {
        super.onCreate();
        Logger.init(this);
        Logger.log("onCreate");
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
        Logger.log("channel created");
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
        Logger.log("onStartCommand code=" + code + " data=" + (data != null));

        Notification n = notif();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, n);
        }
        Logger.log("startForeground OK");

        if (data == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        try {
            MediaProjectionManager mpm = (MediaProjectionManager)
                getSystemService(MEDIA_PROJECTION_SERVICE);
            proj = mpm.getMediaProjection(code, data);
        } catch (Exception e) {
            Logger.log("getMediaProjection FAILED: " + e);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (proj == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        proj.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() {
                running = false;
                isRunning = false;
                stopSelf();
            }
        }, bg);

        try {
            updateSize();
            createVirtualDisplay();
            isRunning = true;
            Logger.log("VirtualDisplay created " + capW + "x" + capH);
        } catch (Exception e) {
            Logger.log("createVirtualDisplay FAILED: " + e);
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

    private void updateVelocity(float tx, float ty, long now) {
        if (lastTx >= 0 && lastTTime > 0) {
            long dt = now - lastTTime;
            if (dt > 4 && dt < 400) {
                float ivx = (tx - lastTx) / dt;   // px / ms
                float ivy = (ty - lastTy) / dt;
                // сглаживание
                velX = velX * 0.65f + ivx * 0.35f;
                velY = velY * 0.65f + ivy * 0.35f;
            }
        }
        lastTx = tx;
        lastTy = ty;
        lastTTime = now;
    }

    private void resetPredict() {
        lastTx = -1;
        lastTy = -1;
        lastTTime = 0;
        velX = 0;
        velY = 0;
    }

    private void onFrame(ImageReader r) {
        if (!running) return;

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
                Logger.log("frame " + iw + "x" + ih + " blobs=" + blobs.size()
                    + " shizuku=" + ShizukuInput.isReady()
                    + " vel=(" + (int)velX + "," + (int)velY + ")");
            }

            if (blobs.isEmpty()) {
                resetPredict();
                return;
            }
            if (!ShizukuInput.isReady()) return;

            float capCx = iw / 2f;
            float capCy = ih / 2f;
            CvEngine.Blob target = cv.nearestToCenter(blobs, capCx, capCy, FOV_PX);
            if (target == null) return;

            long now = System.currentTimeMillis();
            updateVelocity(target.cx, target.cy, now);

            // предикт позиции через LEAD_MS
            float predX = target.cx + velX * LEAD_MS;
            float predY = target.cy + velY * LEAD_MS;

            // ограничиваем свинг
            float leadDx = predX - target.cx;
            float leadDy = predY - target.cy;
            float leadLen = (float) Math.sqrt(leadDx * leadDx + leadDy * leadDy);
            if (leadLen > MAX_LEAD_PX) {
                predX = target.cx + leadDx * (MAX_LEAD_PX / leadLen);
                predY = target.cy + leadDy * (MAX_LEAD_PX / leadLen);
            }

            if (hm.inSpawnPause()) return;
            if (hm.inKillPause()) return;
            if (hm.randomHandsOff()) return;
            if (hm.shouldSkipThisTick()) return;
            if (!hm.cooldownElapsed()) return;

            float[] jt = hm.jitterTarget(predX, predY);
            float dxCap = jt[0] - capCx;
            float dyCap = jt[1] - capCy;
            float lenCap = (float) Math.sqrt(dxCap * dxCap + dyCap * dyCap);
            if (lenCap < 10) return;

            float mvXCap = dxCap * hm.strength();
            float mvYCap = dyCap * hm.strength();
            float mvLen = (float) Math.sqrt(mvXCap * mvXCap + mvYCap * mvYCap);
            int maxStepCap = hm.maxStep();
            if (mvLen > maxStepCap) {
                mvXCap *= maxStepCap / mvLen;
                mvYCap *= maxStepCap / mvLen;
            }

            float scaleX = realW / (float) iw;
            float scaleY = realH / (float) ih;
            float mvXReal = mvXCap * scaleX;
            float mvYReal = mvYCap * scaleY;

            // правая половина экрана — зона обзора, не джойстик
            float startX = realW * 0.65f;
            float startY = realH * 0.50f;

            long dur = hm.swipeDuration();
            final float fx = startX, fy = startY;
            final float fx2 = startX + mvXReal, fy2 = startY + mvYReal;
            final long fdur = dur;
            final float fPredX = predX, fPredY = predY;
            swipeExec.execute(() -> {
                boolean ok = ShizukuInput.swipe(fx, fy, fx2, fy2, fdur);
                Logger.log("SWIPE ok=" + ok
                    + " pred=(" + (int)fPredX + "," + (int)fPredY + ")"
                    + " from=(" + (int)fx + "," + (int)fy + ")"
                    + " to=(" + (int)fx2 + "," + (int)fy2 + ") dur=" + fdur);
            });
            hm.markAim();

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
        Logger.log("onDestroy");
        running = false;
        isRunning = false;
        swipeExec.shutdownNow();
        if (vdisp != null) { vdisp.release(); vdisp = null; }
        if (reader != null) { reader.close(); reader = null; }
        if (proj != null) { proj.stop(); proj = null; }
        if (ht != null) ht.quitSafely();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
