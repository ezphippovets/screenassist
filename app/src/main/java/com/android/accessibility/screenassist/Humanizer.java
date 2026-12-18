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

    public long nextCooldownMs() {
        int base = 180 + r.nextInt(180);
        if (r.nextInt(100) < 10) base += 100 + r.nextInt(150);
        return base;
    }

    public float strength() {
        return 0.25f + r.nextFloat() * 0.18f;
    }

    public int maxStep() {
        return 8 + r.nextInt(8);
    }

    public long swipeDuration() {
        return 90 + r.nextInt(60);
    }

    public float[] jitterTarget(float tx, float ty) {
        float jx = (r.nextFloat() - 0.5f) * 6f;
        float jy = (r.nextFloat() - 0.5f) * 6f;
        return new float[]{tx + jx, ty + jy};
    }

    public boolean shouldSkipThisTick() {
        if (suppressCounter > 0) { suppressCounter--; return true; }
        if (r.nextInt(100) < 10) {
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
        return r.nextInt(1000) < 6;
    }

    public boolean cooldownElapsed() {
        return System.currentTimeMillis() - lastAim >= nextCooldownMs();
    }

    public void markAim() {
        lastAim = System.currentTimeMillis();
    }
}
