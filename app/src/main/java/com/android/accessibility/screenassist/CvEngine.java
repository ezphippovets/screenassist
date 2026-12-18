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

    // мелкая сетка чтобы не пропускать маленькие красные метки
    private static final int STEP = 2;

    // допускаем и мелкие точки (метка на груди), и широкие полосы (BR)
    private static final int MIN_W = 1, MAX_W = 400;
    private static final int MIN_H = 1, MAX_H = 120;

    // расширенный красный: R заметно больше G и B
    public int R_MIN = 110, G_MAX = 95, B_MAX = 95;

    public ArrayList<Blob> scan(ByteBuffer buf, int rowStride, int pixelStride,
                                int w, int h) {
        int gw = w / STEP;
        int gh = h / STEP;
        boolean[][] hit = new boolean[gh][gw];

        for (int y = 0, gy = 0; y < h; y += STEP, gy++) {
            int rowOff = y * rowStride;
            for (int x = 0, gx = 0; x < w; x += STEP, gx++) {
                int off = rowOff + x * pixelStride;
                int r = buf.get(off) & 0xFF;
                int g = buf.get(off + 1) & 0xFF;
                int b = buf.get(off + 2) & 0xFF;

                // красный/оранжево-красный, заметно доминирует над зелёным и синим
                if (r >= R_MIN && g <= G_MAX && b <= B_MAX && r > g + 35 && r > b + 35) {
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

                // отбрасываем одиночные шумовые пиксели
                if (count < 2) continue;

                int bw = (maxx - minx + 1) * STEP;
                int bh = (maxy - miny + 1) * STEP;
                if (bw < MIN_W || bw > MAX_W) continue;
                if (bh < MIN_H || bh > MAX_H) continue;

                // слишком большие засветки (пожар, вспышка) не трогаем
                if (bw > 180 && bh > 60) continue;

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
