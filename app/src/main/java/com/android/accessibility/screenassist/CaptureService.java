package com.android.accessibility.screenassist;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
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
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CaptureService extends Service {
    public static volatile boolean isRunning = false;
    private static final String CH = "sa";
    private static final int FOV_PX = 300;
    private static final int SCALE = 2;

    private static final float LEAD_MS = 120f;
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

    private float lastTx = -1, lastTy = -1;
    private long lastTTime = 0;
    private float velX = 0, velY = 0;

    private SharedPreferences prefs;

    @Override public void onCreate() {
        super.onCreate();
        Logger.init(this);
        prefs = getSharedPreferences("swipe_prefs", MODE_PRIVATE);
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

        // пробуем стартовать TouchHelper
        bg.post(() -> {
            boolean ok = TouchHelper.start();
            Logger.log("TouchHelper start: " + ok);
        });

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
                float ivx = (tx - lastTx) / dt;
                float ivy = (ty - lastTy) / dt;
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

    private void saveDebugFrame(Image img, ArrayList<CvEngine.Blob> blobs,
                                CvEngine.Blob target, float startX, float startY) {
        try {
            int iw = img.getWidth();
            int ih = img.getHeight();
            Image.Plane p = img.getPlanes()[0];
            ByteBuffer buf = p.getBuffer();

            Bitmap bmp = Bitmap.createBitmap(iw, ih, Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(buf);

            Canvas c = new Canvas(bmp);
            Paint paint = new Paint();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3);

            paint.setColor(0xFF00FF00);
            for (CvEngine.Blob b : blobs) {
                c.drawRect(b.cx - b.w / 2f, b.cy - b.h / 2f,
                           b.cx + b.w / 2f, b.cy + b.h / 2f, paint);
            }
            if (target != null) {
                paint.setColor(0xFFFF0000);
                c.drawCircle(target.cx, target.cy, 20, paint);
                c.drawLine(target.cx - 30, target.cy, target.cx + 30, target.cy, paint);
                c.drawLine(target.cx, target.cy - 30, target.cx, target.cy + 30, paint);
            }
            paint.setColor(0xFF00FFFF);
            c.drawCircle(startX, startY, 15, paint);

            File out = new File(getExternalFilesDir(null), "debug_frame.png");
            FileOutputStream fos = new FileOutputStream(out);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.close();
            bmp.recycle();
        } catch (Throwable t) {
            Logger.log("saveDebugFrame failed: " + t);
        }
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
                StringBuilder sb = new StringBuilder();
                for (CvEngine.Blob b : blobs) {
                    sb.append("[").append((int)b.cx).append(",").append((int)b.cy)
                      .append(" ").append(b.w).append("x").append(b.h)
                      .append(b.aimHead ? "H" : "").append("]");
                }
                Logger.log("frame " + iw + "x" + ih
                    + " blobs=" + blobs.size()
                    + " " + sb.toString()
                    + " th=" + TouchHelper.isRunning());
            }

            if (blobs.isEmpty()) {
                resetPredict();
                return;
            }

            float capCx = iw / 2f;
            float capCy = ih / 2f;
            CvEngine.Blob target = cv.nearestToCenter(blobs, capCx, capCy, FOV_PX);

            float startFx = prefs.getFloat("start_x", 0.30f);
            float startFy = prefs.getFloat("start_y", 0.35f);
            float startXcap = startFx * iw;
            float startYcap = startFy * ih;

            if (logCounter % 180 == 0) {
                saveDebugFrame(img, blobs, target, startXcap, startYcap);
            }

            if (target == null) return;
            if (!TouchHelper.isRunning()) return;

            long now = System.currentTimeMillis();
            updateVelocity(target.cx, target.cy, now);

            float predX = target.cx + velX * LEAD_MS;
            float predY = target.cy + velY * LEAD_MS;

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

            float startX = startFx * realW;
            float startY = startFy * realH;

            long dur = 30 + hm.swipeDuration() / 2;

            final float fx = startX, fy = startY;
            final float fx2 = startX + mvXReal, fy2 = startY + mvYReal;
            final long fdur = dur;
            final float fPredX = predX, fPredY = predY;

            Logger.log("AIM target=(" + (int)target.cx + "," + (int)target.cy + ")"
                + " pred=(" + (int)fPredX + "," + (int)fPredY + ")"
                + " start=(" + (int)fx + "," + (int)fy + ")"
                + " to=(" + (int)fx2 + "," + (int)fy2 + ")"
                + " dur=" + fdur);

            swipeExec.execute(() -> {
                TouchHelper.aimDown(fx, fy);
                int steps = Math.max(4, (int)(fdur / 15));
                for (int i = 1; i <= steps; i++) {
                    float t = i / (float)steps;
                    float x = fx + (fx2 - fx) * t;
                    float y = fy + (fy2 - fy) * t;
                    TouchHelper.aimMove(x, y);
                    try { Thread.sleep(Math.max(8, fdur / steps)); }
                    catch (InterruptedException ignored) {}
                }
                TouchHelper.aimUp();
            });
            hm.markAim();

            if (lenCap > FOV_PX * 0.9f) hm.notifyLikelyKill();

        } finally {
            img.close();
        }

        frameCounter++;
        if (frameCounter % 30 == 0) {
            TouchHelper.heartbeat();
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
        TouchHelper.stop();
        swipeExec.shutdownNow();
        if (vdisp != null) { vdisp.release(); vdisp = null; }
        if (reader != null) { reader.close(); reader = null; }
        if (proj != null) { proj.stop(); proj = null; }
        if (ht != null) ht.quitSafely();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
