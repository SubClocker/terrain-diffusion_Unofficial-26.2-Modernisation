package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.List;

/**
 * Self-checking test of what the scree of a tile is said to depend on (run its main; part of the build). {@link Talus} asks
 * beforehand which ground around a tile can have a part in its scree and leaves the hills out elsewhere. Here the scree of
 * many tiles, on ground made up by a formula with cliffs far from and just beside them, hills and a river's cut, is worked
 * out both ways: every block must come out the same. Then a fault is planted, a look that does not see the cliffs outside the
 * tile: the comparison must find it, on tiles that have a cliff just past their edge.
 */
public final class TalusLookCheck {
    private static final int SIZE = 128;

    public static void main(String[] args) throws Exception {
        WorldCachesCheck.game();   // (a game folder with the models' settings)
        int tiles = 0, none = 0, part = 0, with = 0, differ = 0, found = 0, beside = 0;
        for (int scale : new int[] {8, 5}) {   // (scree cells of 7.5 and of 30 m)
            for (int a = 0; a < (scale == 8 ? 3 : 5); a++) {
                for (int b = 0; b < (scale == 8 ? 9 : 7); b++) {
                    int z0 = (a - 2) * 5 * SIZE + 24, x0 = (b - 3) * 2 * SIZE - 8;
                    if (b == (scale == 8 ? 8 : 6)) {   // at the foot of a cliff that begins past its edge, away from the river
                        z0 = (a + 6) * 2 * SIZE;
                        x0 = foot(z0, WorldPipelineModelConfig.nativeResolution() / scale) - SIZE;
                    }
                    Hills all = new Hills(false), some = new Hills(false), blind = new Hills(true);
                    Talus.Tile full = tile(scale, z0, x0, all, false), quick = tile(scale, z0, x0, some, true), fault = tile(scale, z0, x0, blind, true);
                    tiles++;
                    if (some.share < 0) none++;
                    else if (some.share < 1) part++;
                    if (scree(full)) with++;
                    if (!same(full, quick)) differ++;
                    if (!same(full, fault)) found++;
                    if (!same(full, fault) && !all.inside) beside++;
                }
            }
        }
        System.out.println(tiles + " tiles, " + with + " with scree; not asked for at all " + none + ", in part " + part + "; different " + differ
                + "; with a look that sees no cliff outside the tile " + found + ", of these with none inside either " + beside);
        boolean good = differ == 0 && none > 5 && part > 5 && with > 5 && found > 5 && beside > 2;
        System.out.println(good ? "TalusLookCheck: ok" : "TalusLookCheck: FAILED");
        System.exit(good ? 0 : 1);
    }

    private static boolean scree(Talus.Tile t) {
        for (short v : t.cls) if (Talus.zone(v) != Talus.NONE && Talus.zone(v) != Talus.CLIFF) return true;
        return t.raises();
    }

    /** The same on every block, as far as anything of it is ever used: the surface of the debris counts where it is near the ground. */
    private static boolean same(Talus.Tile a, Talus.Tile b) {
        if (!java.util.Arrays.equals(a.cls, b.cls)) return false;
        for (int q = 0; q < a.thick.length; q++) {
            if (Math.max(a.thick[q], b.thick[q]) > -3f && (a.thick[q] != b.thick[q] || a.surface[q] != b.surface[q])) return false;
        }
        return true;
    }

    /** Plains with single cliffs of 15 to 150 m, some 4 km apart. */
    private static double ground(double x, double z) {
        double wander = 160 * Math.sin(z / 410) + 90 * Math.sin(x / 270 + z / 530), u = (x + wander) / 4000;
        double step = Math.floor(u), f = u - step, cliff = 1 / (1 + Math.exp(-(f - 0.5) * 260)), high = 15 + 135 * Math.abs(Math.sin(1.7 * step + z / 1500));
        return 400 + 6 * Math.sin(x / 350) * Math.sin(z / 290) + (Math.floorMod((long) step, 2) == 0 ? cliff : 1 - cliff) * high;
    }

    /** The last block column that lies at least 60 m before the first cliff east of 0, over the rows of a tile from z0 on, blocks of bm metres. */
    private static int foot(int z0, float bm) {
        double least = Double.MAX_VALUE;
        for (int r = 0; r < SIZE; r++) {
            double z = (z0 + r + 0.5) * bm, x = 0;
            while (x + 160 * Math.sin(z / 410) + 90 * Math.sin(x / 270 + z / 530) < 2000) x += 2;
            least = Math.min(least, x);
        }
        return (int) ((least - 60) / bm);
    }

    /** Hills and gullies on that ground, higher the steeper it is, but not where they are said not to be asked for. */
    private static final class Hills implements Talus.Shape {
        private final boolean blind;
        /** What part of the pixels they were asked for on, below 0: not at all. */
        double share = -1;
        /** Whether the tile has a cliff of its own. */
        boolean inside;

        Hills(boolean blind) {
            this.blind = blind;
        }

        @Override
        public float[] cut(int r0, int c0, int gh, int gw, int per) {
            float cs = WorldPipelineModelConfig.nativeResolution() / per;
            float[] cut = new float[gh * gw];
            for (int r = 0; r < gh; r++) {
                for (int c = 0; c < gw; c++) {
                    double off = Math.abs((r0 + r) * cs - 900 - 120 * Math.sin((c0 + c) * cs / 400));
                    cut[r * gw + c] = (float) -Math.max(0, 28 - off * 0.8);
                }
            }
            return cut;
        }

        @Override
        public float[] apply(float[] z, float[] cut, boolean[] need, int r0, int c0, int gh, int gw, int per) {
            float cs = WorldPipelineModelConfig.nativeResolution() / per;
            int w = gw / per, h = gh / per, pad = Talus.nativePad(), n = 0;
            float[] was = z.clone(), coarse = new float[z.length];
            for (int r = 0; r < gh; r++) {
                for (int c = 0; c < gw; c++) {
                    int q = r * gw + c, i = r / per, j = c / per, o = i * w + j;
                    boolean own = i >= pad && j >= pad && i < h - pad && j < w - pad;
                    if (need == null || need[o] && (!blind || own)) {
                        n++;
                        int d = Math.max(1, per / 2);
                        double x = (c0 + c) * cs, y = (r0 + r) * cs;
                        double gx = was[r * gw + Math.min(gw - 1, c + d)] - was[r * gw + Math.max(0, c - d)], gz = was[Math.min(gh - 1, r + d) * gw + c] - was[Math.max(0, r - d) * gw + c];
                        double s = Math.min(1.2, Math.hypot(gx, gz) / (2 * d * cs));
                        z[q] += (float) ((2 + 14 * s) * Math.sin(x / 31 + 2 * Math.sin(y / 57)) * Math.sin(y / 23));
                    }
                    z[q] += cut[q];
                    coarse[q] = 0.8f;
                }
            }
            share = n / (double) z.length;
            for (int r = pad * per; r < gh - pad * per; r++) {
                for (int c = pad * per; c < gw - pad * per; c++) {
                    int q = r * gw + c;
                    inside |= Math.hypot(z[q + 1] - z[q - 1], z[q + gw] - z[q - gw]) >= 2 * cs;
                }
            }
            return coarse;
        }
    }

    private static Talus.Tile tile(int scale, int z0, int x0, Hills hills, boolean look) {
        float res = WorldPipelineModelConfig.nativeResolution();
        int pad = Talus.nativePad() + 1, oi = Math.floorDiv(z0 - 1, scale) - pad, oj = Math.floorDiv(x0 - 1, scale) - pad;
        int n = (SIZE + 2) / scale + 3 + 2 * pad;
        float[] native30 = new float[n * n];
        for (int r = 0; r < n; r++) for (int c = 0; c < n; c++) native30[r * n + c] = (float) ground((oj + c + 0.5) * res, (oi + r + 0.5) * res);
        return Talus.compute(native30, n, n, oi, oj, scale, z0, x0, SIZE, SIZE, hills, List.of(), look);
    }
}
