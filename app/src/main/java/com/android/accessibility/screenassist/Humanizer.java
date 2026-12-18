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
        int base = 110 + r.nextInt(110);
        if (r.nextInt(100) < 10) base += 90 + r.nextInt(120);
        return base;
    }

    public float strength() {
        return 0.30f + r.nextFloat() * 0.20f;
    }

    public int maxStep() {
        return 10 + r.nextInt(10);
    }

    public long swipeDuration() {
        return 60 + r.nextInt(50);
    }

    public float[] jitterTarget(float tx, float ty) {
        float jx = (r.nextFloat() - 0.5f) * 5f;
        float jy = (r.nextFloat() - 0.5f) * 5f;
        return new float[]{tx + jx, ty + jy};
    }

    public boolean shouldSkipThisTick() {
        if (suppressCounter > 0) { suppressCounter--; return true; }
        if (r.nextInt(100) < 8) {
            suppressCounter = r.nextInt(2);
            return true;
        }
        return false;
    }

    public void notifyLikelyKill() {
        lastKillGuess = System.currentTimeMillis();
    }

    public boolean inKillPause() {
        return System.currentTimeMillis() - lastKillGuess < 1100;
    }

    public boolean inSpawnPause() {
        return System.currentTimeMillis() - matchStart < 600;
    }

    public boolean randomHandsOff() {
        return r.nextInt(1000) < 5;
    }

    public boolean cooldownElapsed() {
        return System.currentTimeMillis() - lastAim >= nextCooldownMs();
    }

    public void markAim() {
        lastAim = System.currentTimeMillis();
    }
}
