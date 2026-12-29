package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.Reach;
import com.github.xandergos.terraindiffusionmc.hydro.SteepWaterCheck;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Self-checking test of the lines along which a river drops from pool to pool (run its main; part of the build), in blocks on made-up
 * rivers: every lip bows upstream in the middle and is broken by joints, within a quarter of the river's width and never downstream of
 * its place; the water between stands at the levels of the pools only, each in one piece, and never rises downstream; and at the edge
 * of a cell the lip runs straight. Where a river widens faster than it runs, the pools are still in one piece each, though the columns'
 * nearest place on the river lies far below them. In finished blocks, beside a gorge with land three blocks lower on one side, a bank is
 * built and no pool pours over it. Run with {@code -Dfault=true} the rivers get the steps of worlds before, and it must fail; run with {@code -Dslot=true} the columns
 * stay at their nearest place, and the widening rivers must fail.
 */
public class SteepLipsCheck {
    private static float res;
    private static int fails;

    public static void main(String[] args) throws Exception {
        WorldCachesCheck.game();   // (a game folder with the models' settings)
        res = WorldPipelineModelConfig.nativeResolution();
        WorldBrooks.set(Boolean.getBoolean("fault") ? WorldBrooks.MOUTHS : WorldBrooks.STEEP);
        Field scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        for (int sc : new int[] {8, 4}) {
            scale.setInt(null, sc);
            for (int width : new int[] {10, 24, 54}) for (int turn = 0; turn < 6; turn++) river(sc, width, turn);
            for (int width : new int[] {24, 54}) for (int turn = 0; turn < 4; turn++) widening(sc, width, turn);
        }
        scale.setInt(null, 8);
        if (!Boolean.getBoolean("fault")) for (int turn = 0; turn < 3; turn++) lowLand(8, 0.35f * turn, 3);
        System.out.println(fails == 0 ? "ALL GOOD" : fails + " WRONG");
        System.exit(fails == 0 ? 0 : 1);
    }

    /** A straight river {@code width} blocks wide with four drops 1.5 widths apart; the first just behind the edge of its cell. */
    private static void river(int scale, int width, int turn) throws Exception {
        float bm = res / scale, w = width * bm, gap = 1.5f * w;
        int[] high = {3, 5, 2, 9};
        float[] lips = {0.02f, 3f * w, 3f * w + gap, 3f * w + 2f * gap};
        float end = lips[3] + 4f * w, level = 40f * bm;
        int most = 4 + (int) (end / res) + 2 * lips.length, n = 0;
        float[] i = new float[most], j = new float[most], lv = new float[most], half = new float[most], along = new float[most];
        for (int k = 0, m = 0; ; k++) {
            float s = Math.min(end, k * res);
            for (; m < lips.length && lips[m] < s; m++) {
                along[n] = lips[m];
                lv[n++] = level;
                level -= high[m] * bm;
                along[n] = lips[m] + 0.05f;
                lv[n++] = level;
            }
            along[n] = s;
            lv[n++] = level;
            if (s >= end) break;
        }
        for (int k = 0; k < n; k++) {
            i[k] = 100f + 37f * turn + along[k] / res;
            j[k] = 200f + 11f * turn;
            half[k] = 0.5f * w;
        }
        Constructor<Reach> c = Reach.class.getDeclaredConstructor(float[].class, float[].class, float[].class, float[].class, float[].class,
                float[].class, float[].class, boolean.class, float[].class, float[].class, float[].class, float[].class);
        c.setAccessible(true);
        float[] none = new float[n];
        Reach r = c.newInstance(Arrays.copyOf(i, n), Arrays.copyOf(j, n), Arrays.copyOf(lv, n), Arrays.copyOf(half, n), none, none.clone(), none.clone(),
                false, Arrays.copyOf(along, n), null, null, null);
        Rapids steps = Rapids.of(r, List.of(r), bm);
        int len = (int) (end / bm);
        int[][] at = new int[lips.length][width];   // (the first block of each line below each drop)
        for (int[] a : at) Arrays.fill(a, -1);
        int between = 0, rises = 0;
        float[] pools = new float[lips.length + 1];
        pools[0] = 40f * bm;
        for (int m = 0; m < lips.length; m++) pools[m + 1] = pools[m] - high[m] * bm;
        for (int x = 0; x < width; x++) {
            float u = (2f * x + 1f) / width - 1f, before = Float.MAX_VALUE;
            for (int y = 0; y < len; y++) {
                float l = steps.level((y + 0.5f) * bm, u);
                int pool = -1;
                for (int m = 0; m < pools.length; m++) if (Math.abs(l - pools[m]) < 0.01f) pool = m;
                if (pool < 0) between++;
                if (l > before + 0.01f) rises++;
                before = l;
                for (int m = 0; m < pool; m++) if (at[m][x] < 0) at[m][x] = y;
            }
        }
        String name = String.format(Locale.ROOT, "scale %d, %d blocks wide, river %d", scale, width, turn);
        check(between == 0 && rises == 0, "%s: only the levels of its pools, never rising (%d blocks between, %d rises)", name, between, rises);
        for (int m = 0; m < lips.length; m++) {
            int low = Integer.MAX_VALUE, top = Integer.MIN_VALUE, jumps = 0;
            float laid = lips[m] / bm, mid = 0f, side = 0f;
            for (int x = 0; x < width; x++) {
                low = Math.min(low, at[m][x]);
                top = Math.max(top, at[m][x]);
                if (x > 0 && Math.abs(at[m][x] - at[m][x - 1]) >= 2) jumps++;
                boolean inner = Math.abs(x + 0.5f - 0.5f * width) < width / 5f;
                if (inner) mid += at[m][x];
                else if (x < width / 8f || x >= width - width / 8f) side += at[m][x];
            }
            int inner = 0, outer = 0;
            for (int x = 0; x < width; x++) {
                if (Math.abs(x + 0.5f - 0.5f * width) < width / 5f) inner++;
                else if (x < width / 8f || x >= width - width / 8f) outer++;
            }
            float bow = side / outer - mid / inner;
            check(low >= laid - 0.25f * width - 1.5f && top <= laid + 1.5f, "%s, drop %d: within a quarter of the width above its place (%.1f to %.1f blocks above it)",
                    name, m, laid - top, laid - low);
            check(jumps <= width / 3, "%s, drop %d: broken by joints, not block by block (%d jumps)", name, m, jumps);
            if (m == 0) check(top - low <= 1, "%s: straight at the edge of the cell (%d blocks)", name, top - low);
            else if (width >= 14) check(bow >= 0.05f * width, "%s, drop %d: bows upstream in the middle (%.1f blocks)", name, m, bow);
        }
    }

    /** A river that widens to twice its width within half of it, a little above a drop, running at a slant over the blocks. */
    private static void widening(int scale, int width, int turn) throws Exception {
        float bm = res / scale, w = width * bm, dir = 0.35f * turn, di = (float) Math.cos(dir), dj = (float) Math.sin(dir);
        float[] lips = {0.45f * w, 1.95f * w};
        int[] high = {6, 4};
        float end = 5f * w, level = 40f * bm, bend = 0.4f * w;
        int most = 6 + (int) (end / (0.2f * res)), n = 0;
        float[] i = new float[most], j = new float[most], lv = new float[most], half = new float[most], along = new float[most];
        for (int k = 0, m = 0; ; k++) {
            float s = Math.min(end, k * 0.25f * res);
            for (; m < lips.length && lips[m] < s; m++) {
                along[n] = lips[m];
                lv[n++] = level;
                level -= high[m] * bm;
                along[n] = lips[m] + 0.05f;
                lv[n++] = level;
            }
            along[n] = s;
            lv[n++] = level;
            if (s >= end) break;
        }
        for (int k = 0; k < n; k++) {
            i[k] = 100f + 37f * turn + along[k] * di / res;
            j[k] = 200f + 11f * turn + along[k] * dj / res;
            half[k] = w * (along[k] < bend ? 0.23f + 0.27f * along[k] / bend : 0.5f);
        }
        Constructor<Reach> c = Reach.class.getDeclaredConstructor(float[].class, float[].class, float[].class, float[].class, float[].class,
                float[].class, float[].class, boolean.class, float[].class, float[].class, float[].class, float[].class);
        c.setAccessible(true);
        float[] none = new float[n];
        Reach r = c.newInstance(Arrays.copyOf(i, n), Arrays.copyOf(j, n), Arrays.copyOf(lv, n), Arrays.copyOf(half, n), none, none.clone(), none.clone(),
                false, Arrays.copyOf(along, n), null, null, null);
        Rapids steps = Rapids.of(r, List.of(r), bm);
        int side = 2 * (int) (4f * w / bm), y0 = (int) (i[0] * scale) - side / 2, x0 = (int) (j[0] * scale) - side / 2;
        int[] pool = new int[side * side];
        float[] pools = {40f * bm, 34f * bm, 30f * bm}, across = new float[1];
        int between = 0;
        for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) {
            // the nearest place as the carver takes it: by how far the column is from the water's edge
            float pi = (y0 + y + 0.5f) / scale, pj = (x0 + x + 0.5f) / scale, best = Float.MAX_VALUE, s = 0f, hw = 1f;
            pool[y * side + x] = -1;
            float a = ((pi - i[0]) * di + (pj - j[0]) * dj) * res, b = ((pi - i[0]) * dj - (pj - j[0]) * di) * res;
            for (int k = 0; k < n; k++) {
                float d = (float) Math.hypot(a - along[k], b) - half[k];
                if (d >= best) continue;
                best = d;
                s = along[k];
                hw = half[k];
            }
            if (best >= 0f || a > 4f * w) continue;
            across[0] = b;
            if (!Boolean.getBoolean("slot") && steps.lips() != null) s = steps.lips().along(pi, pj, s, across);
            float l = steps.level(s, Math.max(-1f, Math.min(1f, across[0] / hw)));
            for (int m = 0; m < pools.length; m++) if (Math.abs(l - pools[m]) < 0.01f) pool[y * side + x] = m;
            if (pool[y * side + x] < 0) between++;
        }
        int[] pieces = new int[pools.length], stack = new int[side * side];
        for (int p = 0; p < pool.length; p++) {
            int m = pool[p];
            if (m < 0) continue;
            pieces[m]++;
            int top = 0;
            stack[top++] = p;
            pool[p] = -1;
            while (top > 0) {
                int q = stack[--top], y = q / side, x = q % side;
                for (int d = 0; d < 9; d++) {   // (corners count: at a slanting bank a single block may hang on by one)
                    int yy = y + d / 3 - 1, xx = x + d % 3 - 1, t = yy * side + xx;
                    if (yy < 0 || xx < 0 || yy >= side || xx >= side || pool[t] != m) continue;
                    pool[t] = -1;
                    stack[top++] = t;
                }
            }
        }
        check(between == 0 && pieces[0] == 1 && pieces[1] == 1 && pieces[2] == 1, "scale %d, a river that widens to %d blocks, %d: each pool in one piece (%s, %d blocks between)",
                scale, width, turn, Arrays.toString(pieces), between);
    }

    /**
     * A gorge in blocks beside which, on one side, the land over the last half lies {@code under} blocks under the river: nowhere does its
     * water stand two blocks and more over lower water or land beside it but at its drops.
     */
    private static void lowLand(int scale, float dir, int under) {
        float bm = res / scale, sin = (float) Math.sin(dir), cos = (float) Math.cos(dir);
        java.util.function.DoubleBinaryOperator ground = (i, j) -> {
            double di = (i - 100) * res, dj = (j - 100) * res, s = Math.max(0, Math.min(600, di * sin + dj * cos)), out = di * cos - dj * sin, level = 231 - 131 * s / 600;
            return out > 0 && s > 330 ? Math.max(101, level - under * bm) : level + 4 * bm + 0.3 * Math.max(0, Math.abs(out) - 90);
        };
        var rivers = SteepWaterCheck.gorge(dir, scale);
        int w = 60 * scale, i0 = 80 * scale, j0 = 90 * scale;
        float[] elev = new float[w * w];
        for (int p = 0; p < w * w; p++) elev[p] = (float) ground.applyAsDouble((i0 + p / w + 0.5) / scale, (j0 + p % w + 0.5) / scale);
        RiverCarver.Result r = RiverCarver.carve(elev, w, w, i0, j0, scale, (i, j) -> i == 0 && j == 0 ? rivers : null);
        // the water that stands over what is right beside it across the river; at a drop it does so along the river, too
        boolean[] pours = new boolean[w * w], land = new boolean[w * w];
        int wet = 0;
        for (int y = 1; y < w - 1; y++) for (int x = 1; x < w - 1; x++) land[y * w + x] = r.water()[y * w + x] == RiverCarver.NO_WATER;
        boolean[] seen = land.clone();
        // (rocks that stand in the river by a lip are no bank)
        for (int p = 0; p < w * w; p++) if (seen[p] && run(seen, p, w) < 30) run(land, p, w);
        for (int y = 3; y < w - 3; y++) for (int x = 3; x < w - 3; x++) {
            int p = y * w + x, l = block(r.water()[p], bm);
            double s = ((i0 + y + 0.5) / scale - 100) * res * sin + ((j0 + x + 0.5) / scale - 100) * res * cos;
            if (r.water()[p] == RiverCarver.NO_WATER || s < 2 * bm || s > 600 - 2 * bm) continue;
            wet++;
            for (int d = 0; d < 4; d++) {
                int dy = d == 0 ? 1 : d == 1 ? -1 : 0, dx = d == 2 ? 1 : d == 3 ? -1 : 0, q = p + dy * w + dx, t = q + dy * w + dx, u = t + dy * w + dx;
                boolean dry = r.water()[q] == RiverCarver.NO_WATER;
                if (dry ? land[q] && l - block(elev[q], bm) >= 2 : l - block(r.water()[q], bm) >= 2 && (land[t] || land[u])) pours[p] = true;
            }
        }
        int longest = 0;
        for (int p = 0; p < w * w; p++) if (pours[p]) longest = Math.max(longest, run(pours, p, w));
        // (a drop itself meets the bank: there its corner is up to a few blocks long)
        check(wet > 5000 && longest <= 3, "a gorge with land %d blocks under it on one side, turned by %.2f: its water pours over no bank (%d blocks of water, longest such edge %d)", under, dir, wet, longest);
    }

    private static int block(float m, float bm) {
        return (int) Math.floor(Math.floor(m) / bm);
    }

    /** Takes the blocks that hang together with p out, and says how many they were. */
    private static int run(boolean[] at, int p, int w) {
        int n = 0;
        java.util.ArrayDeque<Integer> open = new java.util.ArrayDeque<>(List.of(p));
        at[p] = false;
        while (!open.isEmpty()) {
            int q = open.pop();
            n++;
            for (int d = 0; d < 9; d++) {
                int t = q + (d / 3 - 1) * w + d % 3 - 1;
                if (!at[t]) continue;
                at[t] = false;
                open.push(t);
            }
        }
        return n;
    }

    private static void check(boolean good, String text, Object... of) {
        if (!good) fails++;
        if (!good || Boolean.getBoolean("all")) System.out.println((good ? "ok    " : "WRONG ") + String.format(Locale.ROOT, text, of));
    }
}
