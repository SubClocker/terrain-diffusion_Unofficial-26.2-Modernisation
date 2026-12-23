package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Form;
import java.util.Arrays;
import java.util.PriorityQueue;

/**
 * How far each spot is on foot from the heart of the place, that is the square, the bridge and the landing: the measure
 * by which a settlement grows, in place of any circle. A block along a main street counts for a good half, so places draw
 * out along their roads; climbing costs eight times its height, so steep sides stay empty; water is crossed by the bridge
 * only, so one bank comes out bigger than the other.
 */
abstract class PlanReach extends PlanStreets {
    private static final int C = 4;
    private static final float ROAD = 0.55f;
    private float[] far;
    private int fw, fh;

    PlanReach(SettlementIndex.Settlement s) {
        super(s);
    }

    /** Works out the ways from the heart over the main streets as they were laid out before the first house. */
    void reach() {
        fw = t.w / C;
        fh = t.h / C;
        int n = fw * fh;
        far = new float[n];
        fit = null;
        boolean[] road = new boolean[n], bridge = new boolean[n];
        Arrays.fill(far, Float.POSITIVE_INFINITY);
        for (Way w : ways) {
            if (w.rank != 0 || w.age != 0) continue;
            for (int i = 0; i < w.r.n; i++) {
                int c = cell(w.r.x[i], w.r.z[i]);
                if (c < 0) continue;
                road[c] = true;
                if (w.r.spanAt(i) != null) bridge[c] = true;
            }
        }
        PriorityQueue<long[]> open = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
        if (hasSquare()) for (int z = qz0; z < qz0 + qh; z += 2) for (int x = qx0; x < qx0 + qw; x += 2) start(open, x, z, 0);
        else start(open, p.centreX, p.centreZ, 0);
        // the landing of a port and the heads of a bridge are second hearts
        for (Quay q : quays) if (!q.land) for (int a = -8; a <= 8; a += 2) if (q.could(a)) start(open, q.px(a, q.mid(a)), q.pz(a, q.mid(a)), q.river ? q == quays.get(0) ? 8 : 16 : 6);
        while (!open.isEmpty()) {
            long[] q = open.poll();
            int i = (int) q[1], x = i % fw, z = i / fw;
            float c = far[i];
            if (q[0] > Math.round(c * 256)) continue;
            int g = t.g[mid(i)];
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx, nz = z + dz, j = nz * fw + nx;
                    if (dx == 0 && dz == 0 || nx < 0 || nz < 0 || nx >= fw || nz >= fh || far[j] <= c) continue;
                    boolean way = road[i] && road[j];
                    if (!way && !bridge[j] && t.wy[mid(j)] != Terrain.DRY) continue;
                    double d = C * (dx != 0 && dz != 0 ? 1.41421 : 1), climb = bridge[i] || bridge[j] ? 0 : Math.abs(t.g[mid(j)] - g);
                    float to = (float) (c + d * (way ? ROAD : 1) + climb * (way ? 3 : 6));
                    if (to >= far[j]) continue;
                    far[j] = to;
                    open.add(new long[]{Math.round(to * 256), j});
                }
        }
    }

    /** The ways to all ground fit to build on, the nearest first. */
    private float[] fit;

    /** The way within which {@code n} buildings with their yards and lanes have room, if they fill the ground from the middle outwards. */
    double compact(int n) {
        if (fit == null) {
            fit = new float[far.length];
            int k = 0;
            for (int i = 0; i < far.length; i++) {
                int x = i % fw, z = i / fw;
                if (far[i] >= 1e9 || x == 0 || z == 0 || x == fw - 1 || z == fh - 1 || t.wy[mid(i)] != Terrain.DRY) continue;
                double steep = Math.hypot(t.g[mid(i + 1)] - t.g[mid(i - 1)], t.g[mid(i + fw)] - t.g[mid(i - fw)]) / (2.0 * C);
                if (steep < 0.36) fit[k++] = far[i];
            }
            fit = Arrays.copyOf(fit, k);
            Arrays.sort(fit);
        }
        return fit.length == 0 ? 60 : fit[Math.min(fit.length - 1, (int) (n * GROUND / (C * C)))];
    }

    /** Ground a building of a town takes with its yard and its share of the lanes. */
    private static final double GROUND = 470;

    private void start(PriorityQueue<long[]> open, double x, double z, double at) {
        int c = cell(x, z);
        if (c < 0 || far[c] <= at) return;
        far[c] = (float) at;
        open.add(new long[]{Math.round(at * 256), c});
    }

    private int cell(double x, double z) {
        int cx = Math.floorDiv((int) Math.floor(x) - t.x0, C), cz = Math.floorDiv((int) Math.floor(z) - t.z0, C);
        return cx < 0 || cz < 0 || cx >= fw || cz >= fh ? -1 : cz * fw + cx;
    }

    private int mid(int i) {
        return (i / fw * C + C / 2) * t.w + i % fw * C + C / 2;
    }

    /** The way to a spot on foot, in blocks of level open ground; large where there is none. */
    double way(double x, double z) {
        if (far == null) return 1e6;
        double u = (x - t.x0) / C - 0.5, v = (z - t.z0) / C - 0.5, sum = 0, w = 0;
        int a = (int) Math.floor(u), b = (int) Math.floor(v);
        if (a < 0 || b < 0 || a >= fw - 1 || b >= fh - 1) return 1e6;
        u -= a;
        v -= b;
        for (int q = 0; q < 4; q++) {
            float c = far[(b + (q >> 1)) * fw + a + (q & 1)];
            double k = ((q & 1) == 0 ? 1 - u : u) * (q < 2 ? 1 - v : v);
            if (c >= 1e9) continue;
            sum += c * k;
            w += k;
        }
        return w < 0.2 ? 1e6 : sum / w;
    }

    /** The way at which a place of {@code n} buildings has its outer houses: a measure for what belongs where, not a limit. */
    double span(int n) {
        return (12 + 15 * Math.sqrt(n)) * (p.form == Form.HAMLET ? 1.15 : 1);
    }
}
