package com.github.xandergos.terraindiffusionmc.client.surf;

import com.github.xandergos.terraindiffusionmc.client.surf.WakeObstacles.Grid;
import com.github.xandergos.terraindiffusionmc.client.surf.WakeObstacles.Thing;
import com.github.xandergos.terraindiffusionmc.hydro.WakeFlow;
import com.github.xandergos.terraindiffusionmc.hydro.WakeShelter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Self-checking test (run its main; no game needed): the waves behind a thing in running water have the length and the angle
 * that theory gives them, still water has none, the picture is the same far from the world's origin as at it, no two rocks'
 * wakes are alike, among many each has its own, and piers, walls, decks and rows of blocks are taken for what they are.
 */
public class WakeCheck {
    private static final int M = 128;
    private static final List<String> BAD = new ArrayList<>();

    public static void main(String[] args) {
        length();
        angle();
        still();
        far();
        unlike();
        built();
        slack();
        rising();
        crowd();
        crests();
        step();
        BAD.forEach(b -> System.out.println("FAIL " + b));
        System.out.println(BAD.isEmpty() ? "wakes: PASS" : "wakes: " + BAD.size() + " failed");
        System.exit(BAD.isEmpty() ? 0 : 1);
    }

    private static void check(boolean ok, String what, Object... a) {
        String s = String.format(Locale.ROOT, what, a);
        System.out.println((ok ? "  ok   " : "  BAD  ") + s);
        if (!ok) BAD.add(s);
    }

    private static float high(WakeWaves.Table t, int i, int j) {
        return Float.float16ToFloat(t.height[j * WakeWaves.W + i]);
    }

    /** From crest to crest right behind the thing: 2 pi U^2 / g in deep water, longer where it is shallow. */
    private static void length() {
        WakeWaves w = new WakeWaves();
        for (double[] q : new double[][]{{1.6, 8, 1}, {2, 8, 1}, {2.5, 8, 2}, {2.5, 2, 2}, {3, 8, 2}}) {
            WakeWaves.Table t = w.table(q[0], q[2], 1, q[1], 0);
            double l = WakeFlow.standing(t.u, q[1] == 2 ? 2 : 8);
            List<Double> crests = new ArrayList<>();
            for (int i = (int) ((WakeWaves.BEFORE + 0.8 * l) * WakeWaves.PER); i < (WakeWaves.BEFORE + 28) * WakeWaves.PER; i++) {
                float a = high(t, i - 1, 0), b = high(t, i, 0), c = high(t, i + 1, 0);
                if (b > 0 && b > a && b >= c) crests.add((double) i / WakeWaves.PER);
            }
            double mean = crests.size() < 3 ? Double.NaN : (crests.get(Math.min(crests.size(), 4) - 1) - crests.getFirst()) / (Math.min(crests.size(), 4) - 1);
            check(Math.abs(mean / l - 1) < 0.10, "at %.2f m/s, %.0f deep, the waves stand %.2f apart, theory %.2f", t.u, q[1], mean, l);
        }
    }

    /**
     * The highest waves' line: Kelvin's 19.5 degrees behind a thing long against the waves, narrower behind a short one,
     * tan a = (2 pi F^2 - 1)^(1/2) / (4 pi F^2 - 1) with F = U / (g D)^(1/2) (Rabaud and Moisy 2013).
     *
     * <p>Both are said of places far off. Nearer by, the highest wave lies inside Kelvin's line by an angle that goes down only
     * with the distance to the power -2/3 (the width of the pattern's edge, an Airy function): at 2 m/s behind 3 blocks it
     * is found at 12 degrees one wave down, at 14 three waves down and at 17 nine waves down. Measured from one wave on, that
     * case was 5 degrees off for this reason alone. So it is measured from three waves on, and what it goes to is reckoned
     * from how it grows. The waves at 3.6 m/s are 8 blocks long and the picture holds two of them: that case can only be
     * measured from one wave on.
     */
    private static void angle() {
        WakeWaves w = new WakeWaves();
        for (double[] q : new double[][]{{2, 3, 3}, {2, 4.3, 3}, {2.5, 2, 3}, {2.5, 1, 3}, {3.5, 1, 1}}) {
            WakeWaves.Table t = w.table(q[0], q[1], 1, 8, 0);
            double f = t.u / Math.sqrt(WakeFlow.G * q[1]), z = 2 * Math.PI * f * f, l = WakeFlow.standing(t.u, 8);
            double want = f < 0.49 ? 19.47 : Math.toDegrees(Math.atan(Math.sqrt(z - 1) / (2 * z - 1)));
            // ring by ring, each a wave wide: the ray with the steepest waves on it
            double n = 0, mean = 0, sx = 0, sxx = 0, sxy = 0;
            for (double m = q[2]; (m + 1) * l * Math.sin(Math.toRadians(20)) < 8.5; m++) {
                double best = 0, at = 0;
                for (double a = 4; a < 30; a += 0.25) {
                    double sum = 0, c = Math.cos(Math.toRadians(a)), e = Math.sin(Math.toRadians(a));
                    for (double r = m * l; r < (m + 1) * l; r += l / 24) {
                        if (r * e > 8.5) break;
                        int i = (int) Math.round((r * c + WakeWaves.BEFORE) * WakeWaves.PER), j = Math.max(1, (int) Math.round(r * e * WakeWaves.PER));
                        double gs = (high(t, i + 1, j) - high(t, i - 1, j)) * 4, gn = (high(t, i, j + 1) - high(t, i, j - 1)) * 4;
                        sum += gs * gs + gn * gn;
                    }
                    if (sum > best) {
                        best = sum;
                        at = a;
                    }
                }
                double x = Math.pow(m + 0.5, -2.0 / 3);
                n++;
                mean += at;
                sx += x;
                sxx += x * x;
                sxy += x * at;
            }
            double off = (mean * sxx - sx * sxy) / (n * sxx - sx * sx);
            check(Math.abs(mean / n - want) < 4.5, "at %.2f m/s behind %.0f block(s) the highest waves lie %.1f degrees off the middle from %.0f wave(s) down on, theory %.1f", t.u, q[1], mean / n, q[2], want);
            if (f < 0.49) check(Math.abs(off - want) < 2.5, "  and far off they go to %.1f degrees, theory %.1f", off, want);
        }
    }

    private static Grid river(int ox, int oz, double v, float deep) {
        Grid g = new Grid(ox, oz, M);
        for (int k = 0; k < M * M; k++) {
            int z = k / M;
            if (z < 34 || z >= 94) g.kind[k] = WakeObstacles.LAND;
            else g.water(k, (float) v, 0, deep);
        }
        return g;
    }

    private static void rock(Grid g, int x, int z) {
        g.block(z * M + x, 0, 1, 0, 1, 99, 0.11f);
    }

    private static List<Thing> find(Grid g) {
        return WakeObstacles.find(g, g.ox + 64, g.oz + 64, 400);
    }

    private static void still() {
        Grid g = river(0, 0, 0, 4);
        rock(g, 60, 64);
        check(find(g).isEmpty(), "a rock in still water has no wake");
        check(new WakeField().tile(64, 64, List.of()).empty, "a square without things is empty");
    }

    private static float[] texels(short[] t) {
        float[] f = new float[t.length];
        for (int i = 0; i < f.length; i++) f[i] = Float.float16ToFloat(t[i]);
        return f;
    }

    private static double off(float[] a, float[] b) {
        double most = 0;
        for (int i = 0; i < a.length; i++) most = Math.max(most, Math.abs(a[i] - b[i]));
        return most;
    }

    private static void far() {
        // (the user's place and a whole number of squares from it)
        int ox = (1169821 >> 4) << 4, oz = (2010538 >> 4) << 4;
        List<Thing> a, b;
        Grid g = river(0, 0, 2.5, 4), h = river(ox, oz, 2.5, 4);
        rock(g, 60, 64);
        rock(h, 60, 64);
        a = find(g);
        b = find(h);
        a.getFirst().seed = b.getFirst().seed = 77;
        WakeField f = new WakeField();
        WakeField.Tile p = f.tile(64, 64, a), q = f.tile(ox + 64, oz + 64, b);
        double fine = off(texels(p.fine), texels(q.fine)), place = off(texels(p.place), texels(q.place));
        check(!p.empty && fine < 2e-3 && place < 0.02, "the same at the origin and at x %d, z %d: off by %.5f and %.5f", ox, oz, fine, place);
    }

    private static void unlike() {
        Grid g = river(0, 0, 2.5, 4);
        rock(g, 20, 48);
        rock(g, 20, 80);
        List<Thing> l = find(g);
        check(l.size() == 2, "two rocks are two things");
        WakeField f = new WakeField();
        WakeField.Tile a = f.tile(16, 32 + 8, List.of(l.get(0))), b = f.tile(16, 64 + 8, List.of(l.get(1)));
        double d = 0;
        float[] p = texels(a.fine), q = texels(b.fine);
        for (int i = 0; i < p.length; i++) d += Math.abs(p[i] - q[i]);
        double s = 0;
        for (float v : p) s += Math.abs(v);
        check(d / s > 0.1, "two rocks of one size are not alike: they differ by %.0f %% of the picture", 100 * d / s);
        check(l.get(0).own(11) != l.get(1).own(11), "their eddies come at different times");
    }

    private static void built() {
        Grid g = river(0, 0, 2.5, 4);
        rock(g, 20, 40);
        for (int k = 0; k < 4; k++) rock(g, 20 + k % 2, 50 + k / 2);
        for (int k = 0; k < 8; k++) rock(g, 20 + k % 4, 60 + k / 4);
        g.block(70 * M + 20, 0.375f, 0.625f, 0.375f, 0.625f, 99, 0.6f);
        List<Thing> l = find(g);
        l.sort(java.util.Comparator.comparingDouble(t -> t.z));
        check(l.size() == 4, "a bridge's four piers are four things (%d)", l.size());
        if (l.size() == 4) {
            double[][] want = {{1, 1}, {2, 2}, {2, 4}, {0.25, 0.25}};
            for (int i = 0; i < 4; i++) check(Math.abs(l.get(i).d - want[i][0]) < 0.01 && Math.abs(l.get(i).l - want[i][1]) < 0.01, "pier %d: %.2f wide, %.2f long", i, l.get(i).d, l.get(i).l);
        }
        // what the corners of the water's faces take: along the front of the pier two wide no zigzag, and none above a low rock
        WakeField w = new WakeField();
        for (float top : new float[]{99, 0.11f}) {
            Grid q = river(0, 0, 2.5, 4);
            for (int k = 0; k < 4; k++) q.block((50 + k / 2) * M + 20 + k % 2, 0, 1, 0, 1, 99, top);
            WakeField.Tile t = w.tile(16, 48, find(q));
            double[] h = new double[5];
            for (int k = 0; k < 5; k++) h[k] = Float.float16ToFloat(t.own[((k < 3 ? 2 + k : 2) * 2 * WakeField.C + (k < 3 ? 4 : k + 2) * 2) * 4 + 2]);
            if (top > 1) check(h[0] > 0.6 * h[1] && h[2] > 0.6 * h[1] && h[1] > 0.12 && h[3] < 0, "at a pier's front the water stands at %.2f %.2f %.2f, beside it at %.2f", h[0], h[1], h[2], h[3]);
            else check(Math.max(h[0], Math.max(h[1], h[2])) < 0.13, "before a rock that comes %.2f out of the water it does not go over it by more than a hair: %.2f %.2f %.2f", top, h[0], h[1], h[2]);
        }
        // a row from the bank over a part of the river
        g = river(0, 0, 2.5, 4);
        for (int z = 34; z < 46; z++) rock(g, 20, z);
        l = find(g);
        check(l.size() == 1 && (l.getFirst().banks == 1 || l.getFirst().banks == 2) && Math.abs(l.getFirst().d - 24) < 0.1, "a row of 12 from the bank is one thing, joined to it");
        WakeField f = new WakeField();
        // a wall right across: water piled up before it, still and without foam below
        g = river(0, 0, 2.5, 4);
        for (int z = 34; z < 94; z++) rock(g, 71, z);
        l = find(g);
        check(l.size() == 1 && l.getFirst().banks == 3, "a wall over the whole river is one thing on both banks");
        WakeField.Tile t = f.tile(64, 64, l);
        double up = 0, foam = 0, slack = 1, waves = 0;
        for (int j = 0; j < WakeField.N; j++) {
            for (int i = 0; i < WakeField.N; i++) {
                int o = (j * WakeField.N + i) * 4, x = i / WakeField.PER;
                if (x == 6) up = Math.max(up, Math.abs(Float.float16ToFloat(t.fine[o])));
                if (x >= 9 && x < 12) {
                    foam = Math.max(foam, Float.float16ToFloat(t.fine[o + 2]));
                    slack = Math.min(slack, Float.float16ToFloat(t.fine[o + 3]));
                    waves = Math.max(waves, Math.hypot(Float.float16ToFloat(t.fine[o]), Float.float16ToFloat(t.fine[o + 1])));
                }
            }
        }
        check(up > 0.05 && foam < 0.02 && slack > 0.5 && waves < 0.02, "a wall: the water rises before it (slope %.2f); below it foam %.2f, slack %.2f, waves %.3f", up, foam, slack, waves);
        // rock the terrain leaves standing in a rapid (Riverbed.ROCK): no river there at all, the river runs round it
        g = river(0, 0, 2.5, 4);
        for (int z = 60; z < 62; z++) for (int x = 60; x < 63; x++) g.kind[z * M + x] = WakeObstacles.LAND;
        l = find(g);
        check(l.size() == 1 && l.getFirst().banks == 0 && l.getFirst().over == 0 && Math.abs(l.getFirst().d - 2) < 0.1 && l.getFirst().u > 2.4, "a rock that is no river of its own is a thing in it, %.1f wide", l.isEmpty() ? 0 : l.getFirst().d);
        // a deck that lies in the water's top layer
        g = river(0, 0, 2.5, 4);
        for (int z = 34; z < 94; z++) g.block(z * M + 71, 0, 1, 0, 1, 0.89f, 0.11f);
        l = find(g);
        check(l.size() == 1 && l.getFirst().share < 0.3, "a deck in the water bars %.0f %% of the depth", 100 * l.getFirst().share);
        // something in another's lee
        g = river(0, 0, 2.5, 4);
        rock(g, 40, 64);
        rock(g, 43, 64);
        l = find(g);
        l.sort(java.util.Comparator.comparingDouble(q -> q.x));
        check(l.size() == 2 && l.get(1).u < 0.7 * l.get(0).u, "the rock behind another one gets %.2f m/s, the first %.2f", l.get(1).u, l.get(0).u);
    }

    /** The river comes down a step three blocks high: shallow above it, a pool below. The step is no thing in the water, a rock above it is. */
    private static void step() {
        for (int way = 0; way < 2; way++) {
            Grid g = river(0, 0, 2.5, 4);
            java.util.Random r = new java.util.Random(5);
            for (int k = 0; k < M * M; k++) {
                if (g.kind[k] != WakeObstacles.WATER) continue;
                int x = k % M, lip = way == 0 ? 64 : 58 + (k / M) / 8;   // (straight across, or askew)
                g.level[k] = x < lip ? 103 : 100;
                g.depth[k] = x < lip ? 0.89f + (r.nextInt(4) == 0 ? 1 : 0) : 3.89f + r.nextInt(2);
            }
            WakeObstacles.sunken(g);
            List<Thing> l = find(g);
            check(l.isEmpty(), "a step of three blocks is nothing in the water (%d things found)", l.size());
            float foam = 0, lee = 1;
            WakeField f = new WakeField();
            f.begin();
            WakeField.Tile t = f.tile(64, 64, l);
            if (!t.empty) for (int o = 0; o < t.fine.length; o += 4) {
                foam = Math.max(foam, Float.float16ToFloat(t.fine[o + 2]));
                lee = Math.min(lee, Float.float16ToFloat(t.fine[o + 3]));
            }
            check(foam == 0, "  no foam and no lee of it below: foam %.2f, %.2f of the river's own water", foam, lee);
            rock(g, 40, 64);
            g.level[64 * M + 40] = 103;
            l = find(g);
            f.begin();
            check(l.size() == 1 && l.getFirst().u > 2.4 && !f.tile(32, 64, l).empty, "  a rock above it has its wake");
        }
        // a rock under water, away from any step, is still one
        Grid g = river(0, 0, 2.5, 3.89f);
        g.depth[64 * M + 60] = 0.89f;
        WakeObstacles.sunken(g);
        List<Thing> l = find(g);
        check(l.size() == 1 && l.getFirst().over > 0.8, "a rock a block under the surface is found");
    }

    private static double lee(double x, double z, double dx, double dz, WakeShelter.Look l) {
        return WakeShelter.slack(x, z, dx, dz, 4, l);
    }

    /** Among many rocks each still has its own wake: as strong near as far, whichever way the river comes from. */
    private static void crowd() {
        Grid g = river(0, 0, 2.5, 3);
        java.util.Random r = new java.util.Random(11);
        for (int z = 35; z < 93; z++) for (int x = 6; x < 120; x++) if (r.nextInt(1000) < 55) rock(g, x, z);
        List<Thing> l = find(g);
        // how much of the river's speed they get, those furthest up the river and those further down
        double[] sum = new double[2], n = new double[2];
        for (Thing t : l) {
            int k = t.x < 22 ? 0 : 1;
            sum[k] += t.u / t.river;
            n[k]++;
        }
        double first = sum[0] / n[0], rest = sum[1] / n[1];
        check(rest > 0.65 && rest > 0.8 * first, "among %d rocks each gets %.0f %% of the river's speed, the first ones %.0f %%", l.size(), 100 * rest, 100 * first);
        // white all over only where the river is a rapid: the same rocks and speed in water 4 and 0.65 blocks deep
        double[] white = new double[2];
        for (int k = 0; k < 2; k++) {
            Grid h = river(0, 0, 2.5, k == 0 ? 4 : 0.65f);
            for (int q = 0; q < M * M; q++) if (g.kind[q] == WakeObstacles.BLOCK) rock(h, q % M, q / M);
            List<Thing> things = find(h);
            WakeField w = new WakeField();
            w.begin();
            for (int tz = 3; tz < 5; tz++) for (int tx = 3; tx < 6; tx++) for (float f : w.tile(tx * 16, tz * 16, things).coarseFoam) white[k] += Math.min(0.30 + 0.53 * f, 1.5 * f * f * Math.sqrt(f)) / (6 * WakeField.C * WakeField.C);
        }
        check(white[0] < 0.20 && white[0] > 0.02 && white[1] > 1.7 * white[0], "among them %.0f %% of a deep river (Froude 0.40) is white, %.0f %% of a rapid of the same speed (0.99)", 100 * white[0], 100 * white[1]);
        // and in how much of the water behind them somebody's pattern shows (WakeField.place: 0.12 and more; where one's runs into another's the shader has a pattern of the river's)
        WakeField f = new WakeField();
        f.begin();
        int shows = 0, all = 0;
        float high = 0, deep = 0;
        for (int tz = 3; tz < 5; tz++) for (int tx = 3; tx < 6; tx++) {
            WakeField.Tile tile = f.tile(tx * 16, tz * 16, l);
            short[] p = tile.place;
            for (float h : tile.high) {
                high = Math.max(high, h);
                deep = Math.max(deep, -h);
            }
            for (int q = 3; q < p.length; q += 4) {
                float w = Float.float16ToFloat(p[q]);
                if (w <= 0) continue;
                all++;
                if (w > 0.12f) shows++;
            }
        }
        double head = WakeFlow.head(2.5);
        check(high > 0.5 * head && high <= head && deep <= head, "their waves together stand %.2f high and %.2f deep, no more than the velocity head of %.2f", high, deep, head);
        check(shows > 0.40 * all, "in %.0f %% of the water there a rock's own eddies and foam show, the river's in the rest", 100.0 * shows / all);
    }

    /**
     * The water's faces bend only at the blocks' corners. Among many rocks no wave may stand at one height from corner to corner:
     * to an eye close over the water that is a straight line at which the water seems to end. So many of the corners on a crest
     * lie in rows of four and more with no bend in them (0.04 blocks), rows along x, along z and aslant, in a river that runs
     * along x, along z and aslant.
     */
    private static void crests() {
        int[][] way = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
        double[] sum = new double[2];
        for (int[] flow : new int[][]{{1, 0}, {0, 1}, {1, 1}}) {
            double v = 2.5 / Math.hypot(flow[0], flow[1]);
            Grid g = new Grid(0, 0, M);
            java.util.Random r = new java.util.Random(11);
            for (int k = 0; k < M * M; k++) g.water(k, (float) (v * flow[0]), (float) (v * flow[1]), 4);
            for (int k = 0; k < M * M; k++) if (r.nextInt(1000) < 80) g.block(k, 0, 1, 0, 1, 99, 0.9f);
            List<Thing> l = find(g);
            WakeField f = new WakeField();
            f.begin();
            // the corners of 3 x 3 squares, as the shader gets them, and before the crests are broken up
            int m = 48;
            float[][] now = new float[m][m], level = new float[m][m];
            for (int tz = 0; tz < 3; tz++) for (int tx = 0; tx < 3; tx++) {
                WakeField.Tile t = f.tile(48 + tx * 16, 48 + tz * 16, l);
                for (int j = 0; j < 16; j++) for (int i = 0; i < 16; i++) {
                    now[tz * 16 + j][tx * 16 + i] = Float.float16ToFloat(t.own[(j * WakeField.C + i) * WakeField.COARSE * 4 + 2]);
                    level[tz * 16 + j][tx * 16 + i] = t.high[(j * (WakeField.TILE * WakeField.MESH + 1) + i) * WakeField.MESH];
                }
            }
            int[] a = new int[4], b = new int[4];
            for (int k = 0; k < 4; k++) {
                a[k] = straight(now, way[k][0], way[k][1]);
                b[k] = straight(level, way[k][0], way[k][1]);
                sum[0] += a[k];
                sum[1] += b[k];
            }
            System.out.printf(Locale.ROOT, "       river along %d,%d: corners in straight rows along x, z and both ways aslant %s, were the waves level %s%n", flow[0], flow[1], java.util.Arrays.toString(a), java.util.Arrays.toString(b));
        }
        check(sum[1] > 200 && sum[0] < 0.25 * sum[1], "crests are no straight edges: %.0f corners lie in such rows, %.0f were the waves level", sum[0], sum[1]);
    }

    /** The corners in rows of four and more, one straight line each, from which the water falls away to one side. */
    private static int straight(float[][] h, int dx, int dz) {
        int n = 0, m = h.length;
        for (int z = 1; z < m - 1; z++) for (int x = 1; x < m - 1; x++) {
            if (joined(h, x - dx, z - dz, dx, dz) && crest(h, x + dx, z + dz, dx, dz) && !bent(h, x, z, dx, dz)) continue;   // (not the first of its row)
            int l = 1;
            while (joined(h, x + (l - 1) * dx, z + (l - 1) * dz, dx, dz) && (l == 1 || !bent(h, x + (l - 1) * dx, z + (l - 1) * dz, dx, dz))) l++;
            if (l >= 4) n += l;
        }
        return n;
    }

    private static boolean joined(float[][] h, int x, int z, int dx, int dz) {
        return crest(h, x, z, dx, dz) && crest(h, x + dx, z + dz, dx, dz);
    }

    private static boolean crest(float[][] h, int x, int z, int dx, int dz) {
        return x > 0 && z > 0 && x < h.length - 1 && z < h.length - 1 && h[z][x] > 0.10 && h[z][x] - Math.min(h[z + dx][x - dz], h[z - dx][x + dz]) > 0.10;
    }

    private static boolean bent(float[][] h, int x, int z, int dx, int dz) {
        return Math.abs(h[z - dz][x - dx] - 2 * h[z][x] + h[z + dz][x + dx]) >= 0.04;
    }

    /** The river rises a little and runs faster: every square is drawn anew, and runs into the new picture instead of jumping. */
    private static void rising() {
        WakeField.Tile[] was = new WakeField.Tile[2];
        for (int k = 0; k < 2; k++) {
            Grid g = river(0, 0, k == 0 ? 2.5 : 2.53, 4);
            rock(g, 40, 64);
            rock(g, 44, 69);
            WakeField f = new WakeField();
            f.begin();
            was[k] = f.tile(56, 56, find(g));
        }
        double jump = off(texels(was[0].fine), texels(was[1].fine)), step = 0;
        WakeField.Tile a = was[0];
        for (int i = 1; i <= 16; i++) {
            WakeField.Tile b = new WakeField.Tile();
            WakeField.mix(was[0], was[1], i / 16f, b);
            step = Math.max(step, off(texels(a.fine), texels(b.fine)));
            a = b;
        }
        check(off(texels(a.fine), texels(was[1].fine)) == 0 && off(texels(a.place), texels(was[1].place)) == 0 && off(texels(a.own), texels(was[1].own)) == 0, "a square that changes ends as the new picture");
        check(jump > 0 && step < 0.12 * jump, "the river 1 %% faster: at once the picture jumps by %.4f, faded by %.4f at most a step", jump, step);
    }

    private static void slack() {
        check(Math.abs(WakeFlow.head(2.5) - 0.319) < 0.001, "the water stands up by U^2 / 2g: %.3f at 2.5 m/s", WakeFlow.head(2.5));
        check(WakeFlow.deficit(1, 0, 1, 4) > 0.9 && WakeFlow.deficit(1, 3, 1, 4) == 0, "slack right behind a rock, none beside it");
        check(WakeFlow.deficit(20, 0, 1, 4) < 0.3 && WakeFlow.deficit(20, 0, 1, 4) > 0.05, "20 widths down %.2f is still missing", WakeFlow.deficit(20, 0, 1, 4));
        check(WakeFlow.shedding(1, 3) > 0.9 && WakeFlow.shedding(30, 1) < 0.4, "a rock sheds eddies, a wide thing in shallow water hardly");
        // what a swimmer feels: one rock at (10, 10), a pier 3 wide at (10, 30), a post at (10, 50); water along +x and askew
        WakeShelter.Look l = (x, z, b) -> {
            boolean post = x == 10 && z == 50;
            b[0] = b[2] = post ? 0.375 : 0;
            b[1] = b[3] = post ? 0.625 : 1;
            return x == 10 && z == 10 || post || x == 10 && z >= 30 && z < 33;
        };
        double rock = lee(12, 10.5, 1, 0, l), beside = lee(12, 13, 1, 0, l), before = lee(8, 10.5, 1, 0, l), pier = lee(16, 31.5, 1, 0, l), one = lee(16, 10.5, 1, 0, l), post = lee(12, 50.5, 1, 0, l);
        check(rock > 0.9 && beside == 0 && before == 0, "a swimmer a block behind a rock misses %.2f of the current, beside it %.2f, before it %.2f", rock, beside, before);
        check(pier > one && post < rock && post > 0, "more behind a wider pier (%.2f, a rock %.2f at the same place), less behind a post (%.2f)", pier, one, post);
        double r = Math.sqrt(0.5), askew = lee(10.5 + 2 * r, 10.5 + 2 * r, r, r, l);
        check(askew > 0.8, "the same where the river runs askew: %.2f", askew);
    }
}
