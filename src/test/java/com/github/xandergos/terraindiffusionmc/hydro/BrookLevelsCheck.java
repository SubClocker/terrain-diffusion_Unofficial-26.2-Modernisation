package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCachesCheck;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Self-checking test of {@link BrookLevels} on made-up ground (run its main; a moment): the water of small streams comes
 * down below both banks, whichever way the streams end, and no further than that. Two brooks that end in one pond, three
 * whose ends lie on each other in a ring, a side stream whose stream comes down, a steep one, and one from the cell's edge.
 */
public final class BrookLevelsCheck {
    private static final float RES;
    private static final int PAD, N;
    private static int wrong, looked;

    static {
        // (the river classes ask for the game's folder and the size of a pixel as they load)
        try {
            WorldCachesCheck.game();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        RES = RiverRouter.RES;
        PAD = RiverRouter.FineGround.PAD;
        N = HydroNetwork.CELL + 2 * PAD;
    }

    /** Ground (m) at a place counted in metres from the cell's corner. */
    private interface Ground {
        double at(double z, double x);
    }

    private static RiverRouter.FineGround ground(Ground g) {
        float[] v = new float[N * N];
        for (int a = 0; a < N; a++) for (int b = 0; b < N; b++) v[a * N + b] = (float) g.at((a - PAD + 0.5) * RES, (b - PAD + 0.5) * RES);
        return new RiverRouter.FineGround(v, -PAD, -PAD, N);
    }

    /** A brook 2 m wide along these corners (z, x in metres), its water {@code over} the ground of its middle, and never rising. */
    private static RiverRouter.Reach brook(Ground g, double over, double... zx) {
        List<double[]> p = new ArrayList<>();
        for (int k = 0; k + 3 < zx.length; k += 2) {
            double l = Math.hypot(zx[k + 2] - zx[k], zx[k + 3] - zx[k + 1]);
            int m = (int) Math.ceil(l / 5);
            for (int s = k == 0 ? 0 : 1; s <= m; s++) p.add(new double[]{zx[k] + (zx[k + 2] - zx[k]) * s / m, zx[k + 1] + (zx[k + 3] - zx[k + 1]) * s / m});
        }
        int n = p.size();
        float[] i = new float[n], j = new float[n], lv = new float[n], hw = new float[n], depth = new float[n], bank = new float[n], lim = new float[n], al = new float[n], full = new float[n];
        for (int k = 0; k < n; k++) {
            i[k] = (float) (p.get(k)[0] / RES);
            j[k] = (float) (p.get(k)[1] / RES);
            lv[k] = (float) (g.at(p.get(k)[0], p.get(k)[1]) + over);
            if (k > 0) lv[k] = Math.min(lv[k], lv[k - 1]);
            hw[k] = 1f;
            depth[k] = 0.3f;
            bank[k] = 5f;
            lim[k] = 60f;
            full[k] = 1f;
            if (k > 0) al[k] = al[k - 1] + (float) Math.hypot(p.get(k)[0] - p.get(k - 1)[0], p.get(k)[1] - p.get(k - 1)[1]);
        }
        RiverRouter.Reach r = new RiverRouter.Reach(i, j, lv, hw, depth, bank, lim, false, al, null, null, full);
        r.kind = 3;
        return r;
    }

    private static void check(String what, boolean good) {
        looked++;
        if (good) return;
        wrong++;
        System.out.println("  WRONG: " + what);
    }

    /** How far (m) the water stands over the lower of its banks at most, outside the pond and from {@code from} metres on. */
    private static double over(RiverRouter.Reach r, Ground g, RiverRouter.Lake pond, double from) {
        double most = -1e9;
        for (int k = 0; k + 1 < r.n; k++) {
            if (r.along[k] < from || pond != null && (pond.covers(r.i[k], r.j[k]) || pond.covers(r.i[k + 1], r.j[k + 1]))) continue;
            double z = r.i[k] * RES, x = r.j[k] * RES, dz = r.i[k + 1] * RES - z, dx = r.j[k + 1] * RES - x, l = Math.hypot(dz, dx), off = (r.halfWidth[k] + 1) / l;
            for (double f = 0; f <= 1; f += 0.25) {
                double y = z + f * dz, w = x + f * dx, low = Math.min(g.at(y, w), Math.min(g.at(y - off * dx, w + off * dz), g.at(y + off * dx, w - off * dz)));
                most = Math.max(most, r.level[k] + f * (r.level[k + 1] - r.level[k]) - low);
            }
        }
        return most;
    }

    private static boolean rises(RiverRouter.Reach r) {
        for (int k = 0; k + 1 < r.n; k++) if (r.level[k + 1] > r.level[k] + 1e-4f) return true;
        return false;
    }

    private static List<RiverRouter.Reach> lower(Ground g, List<RiverRouter.Lake> lakes, RiverRouter.Reach... r) {
        List<RiverRouter.Reach> all = new ArrayList<>(List.of(r));
        BrookLevels.lower(all, lakes, ground(g), null);
        return all;
    }

    private static void twoIntoOnePond(boolean turned) {
        // two slopes of 40 % down to a pond at 100 m
        Ground g = (z, x) -> 98 + 0.4 * Math.abs(x - 3000);
        int[] px = new int[25];
        for (int k = 0; k < 25; k++) px[k] = (98 + k / 5) * HydroNetwork.CELL + 98 + k % 5;
        RiverRouter.Lake pond = RiverRouter.Lake.pond(0, 0, 100f, px, 25);
        RiverRouter.Reach a = brook(g, 6, 3005, 2000, 3005, 3005), b = brook(g, 9, 3005, 4000, 3005, 3005);
        for (RiverRouter.Reach r : List.of(a, b)) for (int k = 0; k < r.n; k++) r.level[k] = Math.max(r.level[k], 100f);
        a.level[a.n - 1] = b.level[b.n - 1] = 100f;
        List<RiverRouter.Reach> out = lower(g, List.of(pond), turned ? b : a, turned ? a : b);
        for (RiverRouter.Reach r : out) {
            check(String.format(Locale.ROOT, "two into one pond: %.2f m over the bank", over(r, g, pond, 0)), over(r, g, pond, 0) <= -BrookLevels.BELOW_M + 0.02);
            check("two into one pond: ends at the pond's level", Math.abs(r.level[r.n - 1] - 100f) < 1e-3f);
            check("two into one pond: rises", !rises(r));
            float least = Float.MAX_VALUE;
            for (float v : r.level) least = Math.min(least, v);
            check("two into one pond: comes down below the pond", least >= 100f - 1e-3f);
        }
    }

    private static void threeInARing() {
        // on a plain that falls gently: each ends on the next one, a little beyond its middle
        Ground g = (z, x) -> 200 - 0.01 * (z + x);
        double[][] from = {{2000, 2000}, {2000, 3100}, {2900, 2500}}, to = {{2300, 2400}, {2300, 2400}, {2300, 2400}};
        for (int s = 0; s < 200; s++) for (int k = 0; k < 3; k++) for (int e = 0; e < 2; e++) to[k][e] = from[(k + 1) % 3][e] + 0.6 * (to[(k + 1) % 3][e] - from[(k + 1) % 3][e]);
        RiverRouter.Reach[] r = new RiverRouter.Reach[3];
        for (int k = 0; k < 3; k++) r[k] = brook(g, 4, from[k][0], from[k][1], to[k][0], to[k][1]);
        List<RiverRouter.Reach> out = lower(g, List.of(), r);
        for (int k = 0; k < 3; k++) {
            check(String.format(Locale.ROOT, "three in a ring: brook %d still %.2f m over the bank", k, over(out.get(k), g, null, 0)), over(out.get(k), g, null, 0) <= -BrookLevels.BELOW_M + 0.02);
            check("three in a ring: rises", !rises(out.get(k)));
        }
    }

    private static void sideStream() {
        // the stream runs over a hollow 3 m deep; a steep side stream joins it there and has nothing to come down for itself
        Ground g = (z, x) -> 300 - 0.01 * x - 3 * Math.exp(-Math.pow((x - 3000) / 150, 2)) + 0.4 * Math.max(0, z - 3000);
        RiverRouter.Reach main = brook(g, 0.5, 2950, 2000, 2950, 4000), side = brook(g, -1, 3600, 3100, 3000, 3100, 2950, 3100);
        main.level[main.n - 1] = (float) g.at(2950, 4000) - 1;   // (what it ends in lies below its banks)
        float[] was = side.level.clone();
        List<RiverRouter.Reach> out = lower(g, List.of(), main, side);
        RiverRouter.Reach m = out.get(0), s = out.get(1);
        check(String.format(Locale.ROOT, "side stream: its stream stands %.2f m over the bank", over(m, g, null, 0)), over(m, g, null, 0) <= -BrookLevels.BELOW_M + 0.02);
        float at = Float.NaN;
        for (int k = 0; k + 1 < m.n; k++) if (m.j[k] <= s.j[s.n - 1] && m.j[k + 1] >= s.j[s.n - 1]) at = m.level[k];
        check(String.format(Locale.ROOT, "side stream: ends at %.2f, its stream at %.2f", s.level[s.n - 1], at), Math.abs(s.level[s.n - 1] - at) < 0.06f);
        check("side stream: rises", !rises(s) && !rises(m));
        float cut = 0f, far = 0f;
        for (int k = 0; k < s.n; k++) {
            cut = Math.max(cut, was[k] - s.level[k]);
            if (s.along[s.n - 1] - s.along[k] > 60) far = Math.max(far, was[k] - s.level[k]);
        }
        check(String.format(Locale.ROOT, "side stream: the steep brook is cut %.2f m deep, %.2f m far from its end", cut, far), cut < 3.5f && far == 0f);
    }

    private static void fromTheEdge() {
        // comes in at the cell's edge 2 m over its lower bank, down a slope of 50 %
        Ground g = (z, x) -> 1200 - 0.5 * x + 0.2 * (z - 3000);
        RiverRouter.Reach r = brook(g, 1.2, 3000, 0, 3000, 1500);
        r.level[r.n - 1] = (float) g.at(3000, 1500) - 1;
        float first = r.level[0];
        RiverRouter.Reach o = lower(g, List.of(), r).get(0);
        check("from the edge: the level at the edge stays", o.level[0] == first);
        check(String.format(Locale.ROOT, "from the edge: %.2f m over the bank 10 m on", over(o, g, null, 10)), over(o, g, null, 10) <= -BrookLevels.BELOW_M + 0.02);
        check("from the edge: rises", !rises(o));
    }

    public static void main(String[] args) {
        ExactPlaces.set(true);
        twoIntoOnePond(false);
        twoIntoOnePond(true);
        threeInARing();
        sideStream();
        fromTheEdge();
        System.out.println((wrong == 0 ? "all good" : "FAILED") + ": " + (looked - wrong) + " of " + looked + " checks passed");
        if (wrong > 0) System.exit(1);
    }
}
