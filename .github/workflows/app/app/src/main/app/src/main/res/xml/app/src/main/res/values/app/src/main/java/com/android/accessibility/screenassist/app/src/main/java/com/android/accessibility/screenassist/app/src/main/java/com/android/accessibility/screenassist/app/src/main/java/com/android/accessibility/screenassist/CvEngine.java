package com.android.accessibility.screenassist;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;

public class CvEngine {
    public static class Blob {
        public float cx, cy;
        public int w, h;
        public Blob(float cx, float cy, int w, int h) {
            this.cx = cx; this.cy = cy; this.w = w; this.h = h;
        }
    }

    private static final int STEP = 4;
    private static final int MIN_W = 16, MAX_W = 240;
    private static final int MIN_H = 2,  MAX_H = 16;

    public int R_MIN = 130, G_MAX = 80, B_MAX = 80;

    public ArrayList<Blob> scan(ByteBuffer buf, int rowStride, int pixelStride,
                                int w, int h) {
        int gw = w / STEP, gh = h / STEP;
        boolean[][] hit = new boolean[gh][gw];

        for (int y = 0, gy = 0; y < h; y += STEP, gy++) {
            int rowOff = y * rowStride;
            for (int x = 0, gx = 0; x < w; x += STEP, gx++) {
                int off = rowOff + x * pixelStride;
                int r = buf.get(off) & 0xFF;
                int g = buf.get(off + 1) & 0xFF;
                int b = buf.get(off + 2) & 0xFF;
                if (r >= R_MIN && g <= G_MAX && b <= B_MAX) hit[gy][gx] = true;
            }
        }

        boolean[][] used = new boolean[gh][gw];
        ArrayList<Blob> out = new ArrayList<>();

        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                if (!hit[gy][gx] || used[gy][gx]) continue;

                int minx = gx, maxx = gx, miny = gy, maxy = gy;
                ArrayDeque<int[]> q = new ArrayDeque<>();
                q.add(new int[]{gx, gy});
                used[gy][gx] = true;

                while (!q.isEmpty()) {
                    int[] c = q.poll();
                    if (c[0] < minx) minx = c[0];
                    if (c[0] > maxx) maxx = c[0];
                    if (c[1] < miny) miny = c[1];
                    if (c[1] > maxy) maxy = c[1];
                    for (int[] d : new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                        int nx = c[0] + d[0], ny = c[1] + d[1];
                        if (nx < 0 || ny < 0 || nx >= gw || ny >= gh) continue;
                        if (!hit[ny][nx] || used[ny][nx]) continue;
                        used[ny][nx] = true;
                        q.add(new int[]{nx, ny});
                    }
                }

                int bw = (maxx - minx + 1) * STEP;
                int bh = (maxy - miny + 1) * STEP;
                if (bw < MIN_W || bw > MAX_W) continue;
                if (bh < MIN_H || bh > MAX_H) continue;

                float cx = (minx + maxx) * 0.5f * STEP;
                float cy = (miny + maxy) * 0.5f * STEP;
                out.add(new Blob(cx, cy, bw, bh));
            }
        }
        return out;
    }

    public Blob nearestToCenter(ArrayList<Blob> blobs, float cx, float cy, int fovPx) {
        Blob best = null;
        float bestD = Float.MAX_VALUE;
        float fovSq = (float) fovPx * fovPx;
        for (Blob b : blobs) {
            float dx = b.cx - cx, dy = b.cy - cy;
            float d = dx*dx + dy*dy;
            if (d < fovSq && d < bestD) { bestD = d; best = b; }
        }
        return best;
    }
}
