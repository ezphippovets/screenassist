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
        int base = 55 + r.nextInt(90);
        if (r.nextInt(100) < 8) base += 120 + r.nextInt(120);
        return base;
    }

    public float strength() {
        return 0.28f + r.nextFloat() * 0.30f;
    }

    public int maxStep() {
        return 12 + r.nextInt(28);
    }

    public long swipeDuration() {
        return 10 + r.nextInt(18);
    }

    public float[] jitterTarget(float tx, float ty) {
        float jx = (r.nextFloat() - 0.5f) * 20f;
        float jy = (r.nextFloat() - 0.5f) * 20f;
        if (r.nextInt(100) < 15) {
            jx += (r.nextBoolean() ? 1 : -1) * (18 + r.nextInt(22));
            jy += (r.nextBoolean() ? 1 : -1) * (18 + r.nextInt(22));
        }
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
        return System.currentTimeMillis() - lastKillGuess < 1800;
    }

    public boolean inSpawnPause() {
        return System.currentTimeMillis() - matchStart < 700;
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
