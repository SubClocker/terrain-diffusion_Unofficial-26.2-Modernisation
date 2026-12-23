package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.explorer.FarGround;
import com.github.xandergos.terraindiffusionmc.far.FarTile;
import com.github.xandergos.terraindiffusionmc.far.FarWorld;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

/**
 * The rings of the distant view over made-up ground that can be worked out by hand: no gap and no double ground where two
 * rings meet, the right heights in the end, and no jump of anything in view while tiles arrive and the player moves.
 */
public final class FarLandCheck {
    private static final int N = FarRing.CORNERS;
    private static int failed;

    public static void main(String[] args) {
        for (double metresPerBlock : new double[]{3.75, 1}) run(metresPerBlock);
        System.out.println(failed == 0 ? "PASS" : "FAIL: " + failed);
        if (failed > 0) System.exit(1);
    }

    /** Hills of 2 to 60 km across, a sea in the west. */
    private static double metres(double x, double z) {
        return 900 + 700 * Math.sin(x / 9000) * Math.cos(z / 7000) + 120 * Math.sin(x / 700 + 1) * Math.sin(z / 900) + 1200 * Math.sin(x / 41000);
    }

    private static void run(double metresPerBlock) {
        FarWorld world = new FarWorld() {
            @Override
            public double metresPerBlock() {
                return metresPerBlock;
            }

            @Override
            public double blocksOverSea(double metres) {
                return Math.max(0, metres / metresPerBlock);
            }

            @Override
            public double metresPerPixel() {
                return 30;
            }
        };
        int[] asked = {0};
        FarLand land = new FarLand(world, new FarLand.Source() {
            @Override
            public FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) {
                // (every third one gives way first)
                if (++asked[0] % 3 == 0) throw new LocalTerrainProvider.Unwanted();
                int n = FarGround.side(level);
                double m = 30.0 * (1 << level);
                float[] h = new float[n * n];
                int[] colour = new int[n * n];
                for (int k = 0; k < n * n; k++) {
                    double x = (tj * (double) n + k % n + 0.5) * m, z = (ti * (double) n + k / n + 0.5) * m;
                    // (coarse cells: the mean, which is off by up to a few hundred metres here)
                    h[k] = (float) (level == FarGround.COARSE ? 900 + 1200 * Math.sin(x / 41000) : metres(x, z));
                    colour[k] = h[k] <= 0 ? -1 : 0x406030;
                }
                return new FarTile(1 << level, n, h, null, colour);
            }

            @Override
            public String world() {
                return "check";
            }
        });
        double x = 1234.5, z = -40321.25;
        double jump = 0, seam = 0;
        int steps = 0, gaps = 0;
        FarRing[] before = null;
        boolean more = true;
        for (int s = 0; s < 4000 && (more || moved(before, land.rings())); s++, steps++) {
            before = land.rings();
            // walking at 60 blocks a second for the first 200 seconds, looking along
            if (s < 200) x += 60;
            FarLand.Eye e = new FarLand.Eye(x, 300, z, 1, 0, 0.8);
            land.eye = e;
            try {
                if (s == 0) land.step(1);
                more = land.fetch();
            } catch (LocalTerrainProvider.Unwanted u) {
                more = true;
            }
            land.step(1);
            FarRing[] now = land.rings();
            if (now != before) {
                seam = Math.max(seam, seams(now));
                gaps += gaps(now);
                if (before != null && before.length > 0 && s % 7 == 0 || s < 40) jump = Math.max(jump, jump(before, now, e));
            }
        }
        double worst = 0;
        FarRing[] end = land.rings();
        for (int r = 0; r < 4; r++) {
            FarRing g = end[r];
            for (int k = 0; k < N * N; k += 7) {
                int i = k / N, j = k % N, in = Math.min(Math.min(i, N - 1 - i), Math.min(j, N - 1 - j));
                if (in < FarRing.JOIN) continue;
                double m = Math.max(0, metres((g.x0() + j * g.cell) * metresPerBlock, (g.z0() + i * g.cell) * metresPerBlock));
                worst = Math.max(worst, Math.abs(g.height[k] * metresPerBlock - m));
            }
        }
        System.out.printf("%.2f m a block: %d steps, %d tiles; heights off by %.2f m at most; seams %.5f blocks; gaps or double ground %d; quickest move in view %.5f rad a second%n",
                metresPerBlock, steps, land.made, worst, seam, gaps, jump);
        check(worst < 3, "heights");
        check(seam < 0.01, "seams");
        check(gaps == 0, "gaps");
        check(jump < 0.0035, "jump");
        check(land.missing == 0, "all there");
    }

    private static boolean moved(FarRing[] a, FarRing[] b) {
        return a != b;
    }

    private static void check(boolean ok, String what) {
        if (ok) return;
        failed++;
        System.out.println("  wrong: " + what);
    }

    /** The largest step between a ring's edge and the drawn ground of the next one out there. */
    private static double seams(FarRing[] rings) {
        double worst = 0;
        for (int r = 0; r + 1 < rings.length; r++) {
            FarRing g = rings[r], o = rings[r + 1];
            for (int e = 0; e < N; e++) {
                for (int[] p : new int[][]{{0, e}, {N - 1, e}, {e, 0}, {e, N - 1}}) {
                    double h = drawn(o, g.x0() + p[1] * g.cell, g.z0() + p[0] * g.cell);
                    worst = Math.max(worst, Math.abs(h - g.height[p[0] * N + p[1]]));
                }
            }
        }
        return worst;
    }

    /** Patches of a ring that are drawn twice or not at all: the ring inside must take the place of whole patches, a quarter of them. */
    private static int gaps(FarRing[] rings) {
        int wrong = 0;
        for (int r = 1; r < rings.length; r++) {
            int covered = 0;
            for (int a = 0; a < FarRing.PATCHES; a++) for (int b = 0; b < FarRing.PATCHES; b++) if (rings[r].covered(rings[r - 1], a, b)) covered++;
            if (covered != FarRing.PATCHES * FarRing.PATCHES / 4) wrong++;
        }
        return wrong;
    }

    /** The drawn ground (two triangles a cell) of one ring at a place, NaN outside. */
    private static double drawn(FarRing r, double x, double z) {
        double u = (x - r.x0()) / r.cell, v = (z - r.z0()) / r.cell;
        if (u < 0 || v < 0 || u > FarRing.CELLS || v > FarRing.CELLS) return Double.NaN;
        int j = Math.min(FarRing.CELLS - 1, (int) u), i = Math.min(FarRing.CELLS - 1, (int) v), k = i * N + j;
        u -= j;
        v -= i;
        double a = r.height[k], b = r.height[k + 1], c = r.height[k + N], d = r.height[k + N + 1];
        return u + v <= 1 ? a + u * (b - a) + v * (c - a) : d + (1 - u) * (c - d) + (1 - v) * (b - d);
    }

    private static double drawn(FarRing[] rings, double x, double z) {
        for (FarRing r : rings) {
            double h = drawn(r, x, z);
            if (!Double.isNaN(h)) return h;
        }
        return Double.NaN;
    }

    /** The largest move of the ground in view between two pictures a second apart, as an angle from the eye. */
    private static double jump(FarRing[] a, FarRing[] b, FarLand.Eye e) {
        if (a.length == 0) return 0;
        double worst = 0;
        for (double turn = -0.7; turn <= 0.7; turn += 0.05) {
            for (double d = 600; d < 60000; d *= 1.02) {
                double x = e.x() + d * Math.cos(turn), z = e.z() + d * Math.sin(turn), h = drawn(a, x, z), g = drawn(b, x, z);
                if (!Double.isNaN(h) && !Double.isNaN(g)) worst = Math.max(worst, Math.abs(h - g) / d);
            }
        }
        return worst;
    }
}
