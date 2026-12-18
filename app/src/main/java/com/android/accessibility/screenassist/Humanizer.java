package com.android.accessibility.screenassist;

import java.util.Random;

public class Humanizer {
    private final Random r = new Random();
    private long lastAim = 0;
    private long lastKillGuess = 0;
    private int suppressCounter = 0;
    private long matchStart = 0;

    public void onMatchStart() {
        matchStart = System.currentTimeMillis();
    }

    // пауза между шагами — теперь 160..320мс, без «дёрганья»
    public long nextCooldownMs() {
        int base = 160 + r.nextInt(160);
        if (r.nextInt(100) < 10) base += 80 + r.nextInt(100);
        return base;
    }

    // сила доводки — 0.10..0.22, чтобы не тащило прицел рывком
    public float strength() {
        return 0.10f + r.nextFloat() * 0.12f;
    }

    // макс шаг за один свайп — 5..11 px
    public int maxStep() {
        return 5 + r.nextInt(7);
    }

    // длительность свайпа — 70..140мс (плавное движение, а не мгновенный рывок)
    public long swipeDuration() {
        return 70 + r.nextInt(70);
    }

    // лёгкий шум цели, без больших промахов
    public float[] jitterTarget(float tx, float ty) {
        float jx = (r.nextFloat() - 0.5f) * 10f;
        float jy = (r.nextFloat() - 0.5f) * 10f;
        return new float[]{tx + jx, ty + jy};
    }

    public boolean shouldSkipThisTick() {
        if (suppressCounter > 0) { suppressCounter--; return true; }
        if (r.nextInt(100) < 15) {
            suppressCounter = r.nextInt(2);
            return true;
        }
        return false;
    }

    public void notifyLikelyKill() {
        lastKillGuess = System.currentTimeMillis();
    }

    public boolean inKillPause() {
        return System.currentTimeMillis() - lastKillGuess < 1400;
    }

    public boolean inSpawnPause() {
        return System.currentTimeMillis() - matchStart < 700;
    }

    public boolean randomHandsOff() {
        return r.nextInt(1000) < 8;
    }

    public boolean cooldownElapsed() {
        return System.currentTimeMillis() - lastAim >= nextCooldownMs();
    }

    public void markAim() {
        lastAim = System.currentTimeMillis();
    }
}
