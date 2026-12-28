package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.worldgen.RockFaces;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Self-checking test of the short ways taken where a tile is made (run its main; part of the build): what is looked up once
 * for a square of blocks, passed over because something else is surely nearer, or drawn once for a block of rock must come
 * out as if every block had been asked by itself, to the last bit. Provinces of whole squares, the nearest river, the ground
 * by the water, and the joints and fracture zones of walls.
 */
public final class ShortWaysCheck {
    private static boolean good = true;

    private static void say(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        good &= ok;
    }

    public static void main(String[] args) throws Exception {
        WorldCachesCheck.game();   // (a game folder with the models' settings)
        provinces();
        rivers();
        banks();
        joints();
        System.out.println(good ? "ShortWaysCheck: ok" : "ShortWaysCheck: FAILED");
        System.exit(good ? 0 : 1);
    }

    private static void provinces() {
        Random r = new Random(11);
        int blocks = 0, differ = 0, mixed = 0;
        boolean[] kinds = new boolean[BiomeClassifier.Province.values().length];
        for (int k = 0; k < 160; k++) {
            int scale = new int[] {1, 5, 8, 15}[k % 4], H = 41 + r.nextInt(30), W = 41 + r.nextInt(30);
            double far = k % 5 == 0 ? 2e7 : 2e5;
            int z0 = (int) ((r.nextDouble() - 0.5) * far), x0 = (int) ((r.nextDouble() - 0.5) * far);
            float bm = WorldPipelineModelConfig.nativeResolution() / scale;
            BiomeClassifier.Provinces some = new BiomeClassifier.Provinces(H, W, z0, x0, bm);
            BiomeClassifier.Province first = null;
            boolean two = false;
            for (int y = 0; y < H; y++) {
                for (int x = 0; x < W; x++) {
                    BiomeClassifier.Province p = BiomeClassifier.province((x0 + x) * (double) bm, (z0 + y) * (double) bm);
                    if (p != some.at(y, x)) differ++;
                    kinds[p.ordinal()] = true;
                    if (first == null) first = p;
                    two |= first != p;
                    blocks++;
                }
            }
            if (two) mixed++;
        }
        int seen = 0;
        for (boolean b : kinds) if (b) seen++;
        say(differ == 0 && mixed > 5 && seen == kinds.length, "provinces: " + differ + " of " + blocks + " blocks different; " + mixed
                + " windows with a border in them, " + seen + " provinces");
    }

    private static void rivers() throws Exception {
        Random r = new Random(5);
        int differ = 0, near = 0, all = 0;
        for (int k = 0; k < 24; k++) {
            int scale = 4 + r.nextInt(8), H = 150 + r.nextInt(200), W = 150 + r.nextInt(200);
            int i0 = k % 3 == 0 ? 40_000_000 + r.nextInt(1000) : r.nextInt(400), j0 = k % 3 == 0 ? -90_000_000 : r.nextInt(400);
            List<RiverRouter.Reach> reaches = new ArrayList<>();
            for (int a = 1 + r.nextInt(5); a > 0; a--) {
                reaches.add(reach(r, i0 / (float) scale + r.nextFloat() * 90 - 30, j0 / (float) scale + r.nextFloat() * 90 - 30, 60 + r.nextInt(120)));
            }
            float[][] got = WaterContext.near(H, W, i0, j0, scale, reaches);
            // the distance of every node by itself, from every piece in the order of the rivers
            float res = WorldPipelineModelConfig.nativeResolution();
            int ni0 = Math.floorDiv(i0, scale), nj0 = Math.floorDiv(j0, scale), LH = Math.floorDiv(i0 + H - 1, scale) + 2 - ni0, LW = Math.floorDiv(j0 + W - 1, scale) + 2 - nj0;
            List<RiverRouter.Reach> one = new ArrayList<>();
            for (RiverRouter.Reach q : reaches) for (int p = 0; p + 1 < q.n; p++) one.add(q);
            for (int y = 0; y < H; y += 1 + r.nextInt(9)) {
                for (int x = 0; x < W; x += 1 + r.nextInt(9)) {
                    float[] want = slow(i0 + y, j0 + x, scale, ni0, nj0, LH, LW, reaches, res);
                    all++;
                    if (want[0] < WaterContext.NEAR_MAX) near++;
                    if (want[0] != got[1][y * W + x] || want[0] < WaterContext.NEAR_MAX && want[1] != got[2][y * W + x]) differ++;
                }
            }
        }
        say(differ == 0 && near > 1000, "nearest river: " + differ + " of " + all + " places different; " + near + " with a river near");
    }

    /** The ground beside rivers: how far it fades and how low it may be, against every piece of river asked at every block. */
    private static void banks() throws Exception {
        Random r = new Random(7);
        Constructor<?> make = RiverRouter.CellRivers.class.getDeclaredConstructors()[0];
        make.setAccessible(true);
        int differ = 0, beside = 0, all = 0;
        for (int k = 0; k < 10; k++) {
            int scale = 4 + r.nextInt(8), H = 150 + r.nextInt(200), W = 150 + r.nextInt(200), z0 = r.nextInt(400), x0 = r.nextInt(400);
            float bm = WorldPipelineModelConfig.nativeResolution() / scale;
            List<RiverRouter.CellRivers> cells = new ArrayList<>();
            for (int a = 1 + r.nextInt(3); a > 0; a--) {
                List<RiverRouter.Reach> reaches = new ArrayList<>();
                for (int b = 1 + r.nextInt(3); b > 0; b--) reaches.add(reach(r, z0 / (float) scale + r.nextFloat() * 90 - 30, x0 / (float) scale + r.nextFloat() * 90 - 30, 40 + r.nextInt(80)));
                cells.add((RiverRouter.CellRivers) make.newInstance(0, 0, reaches, List.of(), 0f, null));
            }
            float[] fade = new float[H * W], low = new float[H * W], only = new float[H * W];
            java.util.Arrays.fill(fade, 1f);
            java.util.Arrays.fill(low, -Float.MAX_VALUE);
            java.util.Arrays.fill(only, -Float.MAX_VALUE);
            float[] wantFade = fade.clone(), wantLow = low.clone();
            GroundDetail.banks(fade, low, null, cells, H, W, z0, x0, scale, bm);
            GroundDetail.banks(null, only, null, cells, H, W, z0, x0, scale, bm);
            slowBanks(wantFade, wantLow, cells, H, W, z0, x0, scale, bm);
            for (int p = 0; p < H * W; p++) {
                all++;
                if (wantLow[p] > -Float.MAX_VALUE) beside++;
                if (fade[p] != wantFade[p] || low[p] != wantLow[p] || only[p] != wantLow[p]) differ++;
            }
        }
        say(differ == 0 && beside > 1000, "ground by the water: " + differ + " of " + all + " blocks different; " + beside + " beside a river");
    }

    private static void slowBanks(float[] fade, float[] low, List<RiverRouter.CellRivers> cells, int H, int W, int z0, int x0, int scale, float bm) {
        final float res = WorldPipelineModelConfig.nativeResolution(), near = 30f, clamp = 40f;
        for (RiverRouter.CellRivers cr : cells) {
            int oz = z0 - cr.oi * scale, ox = x0 - cr.oj * scale;
            for (RiverRouter.Reach rc : cr.reaches) {
                for (int k = 0; k + 1 < rc.n; k++) {
                    float ai = rc.i[k], aj = rc.j[k], di = rc.i[k + 1] - ai, dj = rc.j[k + 1] - aj, l2 = di * di + dj * dj;
                    float a = Math.min(Math.max(rc.halfWidth[k], 0.5f * bm) + Math.max(rc.bank[k], 2.5f * bm), rc.reachLimit[k]);
                    float b = Math.min(Math.max(rc.halfWidth[k + 1], 0.5f * bm) + Math.max(rc.bank[k + 1], 2.5f * bm), rc.reachLimit[k + 1]);
                    float lim = (Math.max(a, b) + clamp) / res;
                    for (int y = 0; y < H; y++) {
                        float pi = (oz + y + 0.5f) / scale;
                        for (int x = 0; x < W; x++) {
                            float pj = (ox + x + 0.5f) / scale;
                            float t = l2 > 0f ? ((pi - ai) * di + (pj - aj) * dj) / l2 : 0f;
                            t = Math.max(0f, Math.min(1f, t));
                            float qi = ai + t * di - pi, qj = aj + t * dj - pj, q2 = qi * qi + qj * qj;
                            if (q2 >= lim * lim) continue;
                            float beyond = (float) Math.sqrt(q2) * res - (a + t * (b - a));
                            if (beyond > clamp) continue;
                            int p = y * W + x;
                            float u = Math.max(0f, Math.min(1f, (beyond - bm) / (bm + near - bm)));
                            fade[p] = Math.min(fade[p], u * u * (3f - 2f * u));
                            low[p] = Math.max(low[p], rc.level[k] + t * (rc.level[k + 1] - rc.level[k]) + 1f - Math.max(0f, Math.max(0f, beyond) - 0.25f * clamp));
                        }
                    }
                }
            }
        }
    }

    private static RiverRouter.Reach reach(Random r, float i, float j, int n) throws Exception {
        float[] a = new float[n], b = new float[n], level = new float[n], half = new float[n], bank = new float[n], limit = new float[n], rest = new float[n];
        double way = r.nextDouble() * 2 * Math.PI, bend = 0;
        for (int k = 0; k < n; k++) {
            a[k] = i;
            b[k] = j;
            level[k] = 900 - 0.4f * k;
            half[k] = 3 + 40 * r.nextFloat() * (k / (float) n);
            bank[k] = 8 + 25 * r.nextFloat();
            limit[k] = 40 + 60 * r.nextFloat();
            bend = 0.8 * bend + 0.25 * r.nextGaussian();
            way += bend;
            i += (float) Math.sin(way);
            j += (float) Math.cos(way);
        }
        for (Constructor<?> c : RiverRouter.Reach.class.getDeclaredConstructors()) {
            Class<?>[] t = c.getParameterTypes();
            Object[] v = new Object[t.length];
            for (int k = 0; k < t.length; k++) v[k] = k == 0 ? a : k == 1 ? b : k == 2 ? level : k == 3 ? half : k == 5 ? bank : k == 6 ? limit : t[k] == float[].class ? rest : t[k] == boolean.class ? false : null;
            c.setAccessible(true);
            return (RiverRouter.Reach) c.newInstance(v);
        }
        throw new IllegalStateException();
    }

    /** {distance, level} at a block, by the four nodes around it, each looked for among all pieces of river. */
    private static float[] slow(int bi, int bj, int scale, int ni0, int nj0, int LH, int LW, List<RiverRouter.Reach> reaches, float res) {
        float u = com.github.xandergos.terraindiffusionmc.world.ExactPlaces.pixel(bi, scale, ni0), v = com.github.xandergos.terraindiffusionmc.world.ExactPlaces.pixel(bj, scale, nj0);
        int a = Math.max(0, Math.min(LH - 2, (int) Math.floor(u))), b = Math.max(0, Math.min(LW - 2, (int) Math.floor(v)));
        float fa = Math.max(0f, Math.min(1f, u - a)), fb = Math.max(0f, Math.min(1f, v - b));
        float[] w = {(1 - fa) * (1 - fb), (1 - fa) * fb, fa * (1 - fb), fa * fb}, d = new float[4], lv = new float[4];
        for (int k = 0; k < 4; k++) {
            float pi = ni0 + a + (k >> 1) + 0.5f, pj = nj0 + b + (k & 1) + 0.5f;
            d[k] = WaterContext.NEAR_MAX;
            for (RiverRouter.Reach r : reaches) {
                for (int p = 0; p + 1 < r.n; p++) {
                    float ai = r.i[p], aj = r.j[p], di = r.i[p + 1] - ai, dj = r.j[p + 1] - aj, l2 = di * di + dj * dj;
                    float t = l2 > 0f ? ((pi - ai) * di + (pj - aj) * dj) / l2 : 0f;
                    t = Math.max(0f, Math.min(1f, t));
                    float qi = ai + t * di - pi, qj = aj + t * dj - pj, hw = r.halfWidth[p] + (r.halfWidth[p + 1] - r.halfWidth[p]) * t;
                    float out = Math.max(0f, (float) Math.sqrt(qi * qi + qj * qj) * res - hw);
                    if (out >= WaterContext.NEAR_MAX || out >= d[k]) continue;
                    d[k] = out;
                    lv[k] = r.level[p] + (r.level[p + 1] - r.level[p]) * t;
                }
            }
        }
        float dd = d[0] * w[0] + d[1] * w[1] + d[2] * w[2] + d[3] * w[3];
        if (dd >= WaterContext.NEAR_MAX) return new float[] {WaterContext.NEAR_MAX, 0f};
        for (int k = 0; k < 4; k++) if (d[k] >= WaterContext.NEAR_MAX) w[k] = 0f;
        float ws = w[0] + w[1] + w[2] + w[3];
        return ws > 0f ? new float[] {dd, (lv[0] * w[0] + lv[1] * w[1] + lv[2] * w[2] + lv[3] * w[3]) / ws} : new float[] {WaterContext.NEAR_MAX, 0f};
    }

    private static void joints() {
        Random r = new Random(3);
        RockFaces.Joints kept = new RockFaces.Joints();
        RockFaces.Zones zones = new RockFaces.Zones();
        int differ = 0, open = 0, all = 0;
        for (int k = 0; k < 60; k++) {
            double along = (r.nextDouble() - 0.5) * (k % 4 == 0 ? 1e8 : 1e5), across = (r.nextDouble() - 0.5) * 1e5, way = r.nextDouble() * 7;
            float[] bend = new float[RockFaces.BENDS];
            for (int s = 0; s < 3000; s++) {
                along += 3.75 * Math.cos(way);
                across += 3.75 * Math.sin(way);
                if (s % 200 == 0) for (int q = 0; q < bend.length; q++) bend[q] = q < 2 ? 20 * r.nextFloat() - 10 : r.nextFloat();
                double mx = 0.9 * along + 0.3 * across, mz = 0.9 * across - 0.3 * along;
                all++;
                float c = RockFaces.couloir(mx, mz, along, across);
                if (c > 0.5f) open++;
                if (kept.offset(along, across, bend) != RockFaces.jointOffset(along, across, bend) || zones.couloir(mx, mz, along, across) != c
                        || zones.fracture(mx, mz, along, across) != RockFaces.fracture(mx, mz, along, across)) differ++;
            }
        }
        say(differ == 0 && open > 100, "joints and fracture zones: " + differ + " of " + all + " places different; " + open + " in a couloir");
    }
}
