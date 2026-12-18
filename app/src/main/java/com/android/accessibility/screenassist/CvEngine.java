package com.android.accessibility.screenassist;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;

public class CvEngine {
    public static class Blob {
        public float cx, cy;
        public int w, h;
        public boolean aimHead;
        public Blob(float cx, float cy, int w, int h, boolean aimHead) {
            this.cx = cx; this.cy = cy; this.w = w; this.h = h; this.aimHead = aimHead;
        }
    }

    private static final int STEP = 2;

    private static final int MIN_W = 4, MAX_W = 75;
    private static final int MIN_H = 3, MAX_H = 24;
    private static final int MIN_AREA = 16;
    private static final int MAX_AREA = 900;

    private static final float MIN_ASPECT = 0.45f;
    private static final float MAX_ASPECT = 3.4f;
    private static final float MIN_FILL = 0.38f;

    public int R_MIN = 125, G_MAX = 85, B_MAX = 85;

    public ArrayList<Blob> scan(ByteBuffer buf, int rowStride, int pixelStride,
                                int w, int h, int fovPx) {
        int gw = w / STEP;
        int gh = h / STEP;
        boolean[][] hit = new boolean[gh][gw];

        float capCx = w / 2f;
        float capCy = h / 2f;
        float fovSq = (float) fovPx * fovPx;

        for (int y = 0, gy = 0; y < h; y += STEP, gy++) {
            int rowOff = y * rowStride;
            for (int x = 0, gx = 0; x < w; x += STEP, gx++) {
                float dx = x - capCx;
                float dy = y - capCy;
                if (dx * dx + dy * dy > fovSq) continue;

                int off = rowOff + x * pixelStride;
                int r = buf.get(off) & 0xFF;
                int g = buf.get(off + 1) & 0xFF;
                int b = buf.get(off + 2) & 0xFF;

                if (r >= R_MIN && g <= G_MAX && b <= B_MAX
                        && r > g + 40 && r > b + 40) {
                    hit[gy][gx] = true;
                }
            }
        }

        boolean[][] used = new boolean[gh][gw];
        ArrayList<Blob> out = new ArrayList<>();

        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                if (!hit[gy][gx] || used[gy][gx]) continue;

                int minx = gx, maxx = gx, miny = gy, maxy = gy;
                int count = 0;

                ArrayDeque<int[]> q = new ArrayDeque<>();
                q.add(new int[]{gx, gy});
                used[gy][gx] = true;

                while (!q.isEmpty()) {
                    int[] c = q.poll();
                    count++;
                    if (c[0] < minx) minx = c[0];
                    if (c[0] > maxx) maxx = c[0];
                    if (c[1] < miny) miny = c[1];
                    if (c[1] > maxy) maxy = c[1];

                    for (int[] d : new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                        int nx = c[0] + d[0];
                        int ny = c[1] + d[1];
                        if (nx < 0 || ny < 0 || nx >= gw || ny >= gh) continue;
                        if (!hit[ny][nx] || used[ny][nx]) continue;
                        used[ny][nx] = true;
                        q.add(new int[]{nx, ny});
                    }
                }

                if (count < 2) continue;

                int bw = (maxx - minx + 1) * STEP;
                int bh = (maxy - miny + 1) * STEP;

                if (bw < MIN_W || bw > MAX_W) continue;
                if (bh < MIN_H || bh > MAX_H) continue;

                int area = bw * bh;
                if (area < MIN_AREA || area > MAX_AREA) continue;

                float aspect = (float) bw / (float) bh;
                if (aspect < MIN_ASPECT || aspect > MAX_ASPECT) continue;

                // отсекаем кольца мишеней и тонкие дуги
                float fill = (count * STEP * STEP) / (float) area;
                if (fill < MIN_FILL) continue;

                float cx = (minx + maxx) * 0.5f * STEP;
                float cy = (miny + maxy) * 0.5f * STEP;

                // Если маркер маленький/узкий — вероятно видна только голова/плечо: целимся выше.
                // Если маркер полноразмерный — целимся в центр груди (ниже маркера).
                boolean aimHead = (bh <= 6 || bw <= 8);
                if (aimHead) {
                    cy -= 8f;
                } else {
                    cy += 12f;
                }

                out.add(new Blob(cx, cy, bw, bh, aimHead));
            }
        }
        return out;
    }

    public Blob nearestToCenter(ArrayList<Blob> blobs, float cx, float cy, int fovPx) {
        Blob best = null;
        float bestD = Float.MAX_VALUE;
        float fovSq = (float) fovPx * fovPx;
        for (Blob b : blobs) {
            float dx = b.cx - cx;
            float dy = b.cy - cy;
            float d = dx * dx + dy * dy;
            if (d < fovSq && d < bestD) {
                bestD = d;
                best = b;
            }
        }
        return best;
    }
}
