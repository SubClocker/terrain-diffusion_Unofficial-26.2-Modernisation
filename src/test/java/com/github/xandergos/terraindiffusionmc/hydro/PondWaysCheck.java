package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.Reach;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCachesCheck;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Self-checking test of the channels brooks have through shallow ponds ({@link PondWays}), on made-up ponds: every brook that runs in
 * reaches the outlet without a gap and without leaving the pond, the smaller ones by the largest; a pond deep enough has none. Run its
 * main, some seconds.
 */
public final class PondWaysCheck {
    private static final int CELLS = HydroNetwork.CELL, CI = 5, CJ = -7, PAD = RiverRouter.FineGround.PAD;
    private static final float RES = 30f, LEVEL = 40f;
    private static int wrong;

    private PondWaysCheck() {
    }

    private static void check(boolean good, String what, Object... a) {
        System.out.println((good ? "ok    " : "WRONG ") + String.format(Locale.ROOT, what, a));
        if (!good) wrong++;
    }

    private static Reach brook(float i0, float j0, float i1, float j1, float q, int kind) {
        int n = 5;
        float[][] v = new float[12][n];
        for (int k = 0; k < n; k++) {
            float t = k / (n - 1f);
            v[0][k] = CI * CELLS + i0 + t * (i1 - i0);
            v[1][k] = CJ * CELLS + j0 + t * (j1 - j0);
            v[2][k] = LEVEL;
            v[3][k] = RiverRouter.halfWidthM(q);
            v[4][k] = HydroNetwork.depth(q);
            v[5][k] = 40f;
            v[6][k] = 300f;
            v[10][k] = 1f;
        }
        Reach r = new Reach(v[0], v[1], v[2], v[3], v[4], v[5], v[6], false, v[7], v[8], v[9], v[10]);
        r.discharge = v[11];
        Arrays.fill(r.discharge, q);
        r.kind = kind;
        return r;
    }

    /**
     * A cell of brooks as {@link StreamBends} lays them: five side by side, seven more into each but the last, all at one level;
     * {@code pond}: under a pond as large as the cell.
     */
    public static RiverRouter.CellRivers brooks(int ci, int cj, int seed, float level, boolean pond) {
        List<StreamBends.Course> all = new ArrayList<>();
        float size = CELLS * RES;
        for (int k = 0; k < 5; k++) {
            StreamBends.Course c = course(40, 2.4f, 0.05f, level, seed * 64 + all.size());
            float lean = 0.14f * (hash(seed, k, 3) - 0.5f);
            for (int v = 0; v < c.n; v++) {
                c.x[v] = 400f + v * (size - 800f) / (c.n - 1);
                c.y[v] = size * (k + 0.7f) / 5.4f + lean * (c.x[v] - size / 2);
            }
            all.add(c);
        }
        for (int k = 0; k < 4; k++)
            for (int u = 0; u < 7; u++) {
                StreamBends.Course c = course(12, 1.7f, 0.02f, level, seed * 64 + all.size()), to = all.get(k);
                for (int v = 0; v < c.n; v++) {
                    float left = (1f - v / (c.n - 1f)) * 0.09f * size;
                    c.y[v] = to.y[4 + 5 * u] + left;
                    c.x[v] = to.x[4 + 5 * u] + 0.5f * left;
                }
                c.joins = k;
                all.add(c);
            }
        StreamBends.lay(all, size, StreamBends.Look.blocks(RES / WorldScaleManager.getCurrentScale()), (y, x) -> 1f);
        List<Reach> out = new ArrayList<>();
        for (StreamBends.Course c : all) {
            float[][] v = new float[12][c.n];
            for (int k = 0; k < c.n; k++) {
                v[0][k] = ci * CELLS + c.y[k] / RES;
                v[1][k] = cj * CELLS + c.x[k] / RES;
                v[2][k] = level;
                v[3][k] = c.width[k] / 2;
                v[4][k] = 0.2f;
                v[5][k] = 41f;
                v[6][k] = 400f;
                v[7][k] = k == 0 ? 0f : v[7][k - 1] + (float) Math.hypot(c.y[k] - c.y[k - 1], c.x[k] - c.x[k - 1]);
                v[10][k] = 1f;
                v[11][k] = c.q[k];
            }
            Reach r = new Reach(v[0], v[1], v[2], v[3], v[4], v[5], v[6], false, v[7], v[8], v[9], v[10]);
            r.discharge = v[11];
            r.kind = 3;
            r.junction = c.joins >= 0;
            out.add(r);
        }
        List<RiverRouter.Lake> lakes = new ArrayList<>();
        if (pond) {
            int[] px = new int[CELLS * CELLS];
            for (int k = 0; k < px.length; k++) px[k] = k;
            lakes.add(RiverRouter.Lake.pond(ci, cj, level, px, px.length));
        }
        return new RiverRouter.CellRivers(ci, cj, out, lakes, 0f, null);
    }

    private static StreamBends.Course course(int n, float width, float q, float level, int salt) {
        StreamBends.Course c = new StreamBends.Course();
        c.n = n;
        c.y = new float[n];
        c.x = new float[n];
        c.level = new float[n];
        c.q = new float[n];
        c.width = new float[n];
        Arrays.fill(c.level, level);
        Arrays.fill(c.q, q);
        Arrays.fill(c.width, width);
        c.dice = z -> hash(salt, z, 7);
        return c;
    }

    /** The places of a reach, {row, column} in pixels of the world. */
    public static List<float[][]> places(RiverRouter.CellRivers rivers) {
        List<float[][]> all = new ArrayList<>();
        for (Reach r : rivers.reaches) all.add(new float[][]{Arrays.copyOf(r.i, r.n), Arrays.copyOf(r.j, r.n)});
        return all;
    }

    private static float hash(int a, int b, int salt) {
        long h = a * 0x9E3779B97F4A7C15L ^ b * 0xC2B2AE3D27D4EB4FL ^ salt * 0x165667B19E3779F9L;
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        return ((h ^ (h >>> 31)) >>> 40) / (float) (1L << 24);
    }

    /** How far (m) a place lies from a course. */
    private static double off(Reach r, float i, float j) {
        double best = 1e9;
        for (int k = 0; k + 1 < r.n; k++) {
            double ay = r.i[k], ax = r.j[k], dy = r.i[k + 1] - ay, dx = r.j[k + 1] - ax, l2 = dy * dy + dx * dx;
            double t = l2 > 0 ? Math.max(0, Math.min(1, ((i - ay) * dy + (j - ax) * dx) / l2)) : 0;
            best = Math.min(best, Math.hypot(ay + t * dy - i, ax + t * dx - j) * RES);
        }
        return best;
    }

    public static void main(String[] args) throws Exception {
        WorldCachesCheck.game();
        boolean fault = Boolean.getBoolean("fault");
        int scale = WorldScaleManager.getCurrentScale();
        float block = RES / scale;
        for (int kind = 0; kind < 3; kind++) {
            // a kidney of a pond, 0: shallow, 1: a block and a half deep and more, 2: shallow with a deep hole in the middle
            int n = CELLS + 2 * PAD;
            float[] g = new float[n * n];
            Arrays.fill(g, LEVEL + 3f);
            int[] px = new int[CELLS * CELLS];
            int m = 0;
            for (int r = 0; r < CELLS; r++) {
                for (int c = 0; c < CELLS; c++) {
                    double y = (r - 120) / 14.0, x = (c - 100) / 30.0, bend = y - 0.8 * x * x + 0.4, e = 1 - bend * bend - x * x;
                    if (e <= 0) continue;
                    double deep = kind == 1 ? 1.5 * block + 2 : 0.25 * block + 0.5 * block * Math.min(1, e) * hash(r / 3, c / 3, 1);
                    if (kind == 2 && Math.hypot(r - 112, c - 100) < 6) deep = 3 * block;
                    g[(r + PAD) * n + c + PAD] = (float) (LEVEL - deep);
                    px[m++] = r * CELLS + c;
                }
            }
            RiverRouter.FineGround fg = new RiverRouter.FineGround(g, CI * CELLS - PAD, CJ * CELLS - PAD, n);
            RiverRouter.Lake pond = RiverRouter.Lake.pond(CI, CJ, LEVEL, px, m);
            // two brooks and a river come in, one goes out
            List<Reach> all = new ArrayList<>(List.of(brook(135.5f, 60.5f, 125.5f, 76.5f, 0.08f, 3), brook(95.5f, 90.5f, 107.5f, 92.5f, 0.02f, 3),
                    brook(140.5f, 108.5f, 118.5f, 104.5f, 0.3f, 3), brook(125.5f, 124.5f, 140.5f, 140.5f, 0.4f, 3), brook(20.5f, 20.5f, 60.5f, 60.5f, 5f, 2)));
            int before = all.size(), added = PondWays.lay(CI, CJ, all, List.of(pond), fg, PondWaysCheck::hash);
            List<Reach> ways = all.subList(before, all.size());
            if (fault && added > 0) ways.remove(0);
            if (kind == 1) {
                check(added == 0, "a pond that stands in blocks: %d channels", added);
                continue;
            }
            int cut = 0, onLand = 0, points = 0, away = 0;
            double longest = 0, straight = 0;
            for (Reach r : ways) {
                for (int k = 0; k < r.n; k++) {
                    points++;
                    if (!pond.covers(r.i[k], r.j[k])) onLand++;
                    if (r.level[k] != LEVEL || !(r.halfWidth[k] > 0f) || !(r.depth[k] > 0f)) away++;
                    if (k > 0) longest = Math.max(longest, Math.hypot(r.i[k] - r.i[k - 1], r.j[k] - r.j[k - 1]) * RES);
                }
            }
            // from each inlet along the channels, and through water that stands, to the outlet
            for (int b = 0; b < 3; b++) {
                boolean[] seen = new boolean[n * n];
                int[] stack = new int[n * n];
                int top = 0;
                Reach in = all.get(b);
                int s = ((int) Math.floor(in.i[in.n - 1]) - fg.fi) * n + (int) Math.floor(in.j[in.n - 1]) - fg.fj;
                seen[s] = true;
                stack[top++] = s;
                boolean out = false;
                while (top > 0 && !out) {
                    int p = stack[--top], y = p / n, x = p % n;
                    out = Math.hypot(fg.fi + y + 0.5 - all.get(3).i[0], fg.fj + x + 0.5 - all.get(3).j[0]) < 1.5;
                    for (int a = -1; a <= 1; a++) for (int c = -1; c <= 1; c++) {
                        int q = (y + a) * n + x + c;
                        if (seen[q]) continue;
                        boolean wet = g[q] < LEVEL - 1.05f * block;
                        for (Reach r : ways) wet |= off(r, fg.fi + y + a + 0.5f, fg.fj + x + c + 0.5f) < 0.75 * RES;
                        if (!wet) continue;
                        seen[q] = true;
                        stack[top++] = q;
                    }
                }
                if (!out) cut++;
            }
            int joined = 0;
            for (Reach r : ways) if (r.junction) joined++;
            check(added >= 3 && cut == 0, "%s: %d channels, %d of 3 inlets without a way to the outlet, %d end on another", kind == 0 ? "a shallow pond" : "a pond with a deep middle",
                    added, cut, joined);
            check(onLand == 0 && away == 0 && longest < 45, "  of %d points %d out of the pond, %d without its level or a bed; longest step %.0f m", points, onLand, away, longest);
        }
        System.out.println(wrong == 0 ? "ALL GOOD" : wrong + " WRONG");
        System.exit(wrong == 0 ? 0 : 1);
    }
}
