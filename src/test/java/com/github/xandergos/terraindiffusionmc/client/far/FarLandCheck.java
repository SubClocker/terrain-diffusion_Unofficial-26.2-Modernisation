package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.explorer.FarGround;
import com.github.xandergos.terraindiffusionmc.far.FarTile;
import com.github.xandergos.terraindiffusionmc.far.FarWorld;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

import java.util.Arrays;

/**
 * The rings of the distant view over made-up ground that can be worked out by hand: no gap and no double ground where two
 * rings meet, the right heights in the end, and no jump of anything in view while tiles arrive and the player moves.
 */
public final class FarLandCheck {
    private static final int N = FarRing.CORNERS;
    /** Steps of a second that the player walks (-Dwalk=0: a short run that only looks at the finished rings). */
    private static final int WALK = Integer.getInteger("walk", 200);
    private static int failed;

    public static void main(String[] args) {
        for (double metresPerBlock : new double[]{3.75, 1}) run(metresPerBlock);
        System.out.println(failed == 0 ? "PASS" : "FAIL: " + failed);
        if (failed > 0) System.exit(1);
    }

    /** Round lakes of this radius (m) every so far, those on dry land; their beds are flat, so deep. */
    private static final double LAKE = 900, APART = 7000, DEEP = 12;
    /** Heights off by this much (m) are wrong. */
    private static final double OFF = 0.5;

    /** The surface of the lake at a place (whole m, no two alike beside one another), 0 where there is none. */
    private static int lake(double x, double z) {
        double cx = Math.rint(x / APART) * APART, cz = Math.rint(z / APART) * APART;
        double level = Math.rint(hills(cx, cz));
        return Math.hypot(x - cx, z - cz) < LAKE && level > 50 ? (int) level : 0;
    }

    /** Hills with the lakes in them; dry land just beside a lake may well be lower than its surface here, which real land is not. */
    private static double metres(double x, double z) {
        int lake = lake(x, z);
        return lake > 0 ? lake - DEEP : hills(x, z);
    }

    /** Hills of 2 to 60 km across, a sea in the west. */
    private static double hills(double x, double z) {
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
            public double waterOverSea(int metres) {
                return Math.floor(metres / metresPerBlock) + SEA;
            }

            @Override
            public double metresPerPixel() {
                return 30;
            }
        };
        int[] asked = {0}, failed = {0};
        FarLand.retryFirst = 1;
        FarLand land = new FarLand(world, new FarLand.Source() {
            @Override
            public FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) {
                // (every third one gives way first)
                if (++asked[0] % 3 == 0) throw new LocalTerrainProvider.Unwanted();
                // (now and then the disk is full: it is left out and asked for again)
                if (asked[0] % 7 == 0) {
                    failed[0]++;
                    throw new IllegalStateException("planted: no space left on device");
                }
                int n = FarGround.side(level);
                double m = 30.0 * (1 << level);
                float[] h = new float[n * n];
                int[] colour = new int[n * n];
                FarTile.Water water = level > FarGround.FINISHED ? null : new FarTile.Water(new byte[n * n], new short[n * n]);
                for (int k = 0; k < n * n; k++) {
                    double x = (tj * (double) n + k % n + 0.5) * m, z = (ti * (double) n + k / n + 0.5) * m;
                    // (coarse cells: the mean, which is off by up to a few hundred metres here)
                    h[k] = (float) (level == FarGround.COARSE ? 900 + 1200 * Math.sin(x / 41000) : level > FarGround.FINISHED ? hills(x, z) : metres(x, z));
                    if (water != null && lake(x, z) > 0) {
                        water.surface()[k] = (short) lake(x, z);
                        water.share()[k] = -1;
                    }
                    colour[k] = h[k] <= 0 ? -1 : 0x406030;
                }
                return new FarTile(1 << level, n, h, water, colour, null, null);
            }

            @Override
            public int world() {
                return 0;
            }
        });
        double x = 1234.5, z = -40321.25;
        double jump = 0, seam = 0;
        int steps = 0, gaps = 0, apart = 0;
        FarRing[] before = null;
        boolean more = true;
        for (int s = 0; s < 4000 && (more || moved(before, land.rings())); s++, steps++) {
            before = land.rings();
            // walking at 60 blocks a second for the first seconds, looking along
            if (s < WALK) x += 60;
            FarLand.Eye e = new FarLand.Eye(x, 300, z, 1, 0, 0.8, 480);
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
                apart += apart(now, e);
                gaps += gaps(now);
                if (before.length > 0) jump = Math.max(jump, jump(before, now, e));
            }
        }
        FarRing[] end = land.rings();
        int[] l = lakes(end, world, metresPerBlock);
        double[] off = heights(end, metresPerBlock);
        double worst = Arrays.stream(off).max().getAsDouble();
        System.out.printf("  %d corners in lakes, without the right water %d; %d corners on land, with water %d; %d corners two rings share that do not lie together to the last bit%n", l[0], l[1], l[2], l[3], apart);
        check(l[0] > 1000 && l[1] == 0, "lakes");
        check(l[3] == 0, "land under water");
        check(apart == 0, "corners");
        System.out.printf("%.2f m a block: %d steps, %d tiles; heights off by %.2f m at most (by ring %s); seams %.5f blocks; gaps or double ground %d; quickest move in view %.5f rad a second%n",
                metresPerBlock, steps, land.made, worst, Arrays.toString(Arrays.stream(off).map(v -> Math.rint(v * 100) / 100).toArray()), seam, gaps, jump);
        check(worst < OFF, "heights");
        check(seam < 0.01, "seams");
        check(gaps == 0, "gaps");
        check(jump < 0.0013, "jump");
        check(land.missing == 0, "all there");
        System.out.printf("  %d times a tile could not be made at first%n", failed[0]);
        check(failed[0] > 5, "no tile failed");
        planted(end, world, metresPerBlock);
    }

    /** Faults put in on purpose, one at a time: the checks of heights and lakes must see each of them, and nothing once it is out again. */
    private static void planted(FarRing[] end, FarWorld world, double metresPerBlock) {
        int found = 0, places = 0;
        for (int r = 0; r < 4; r++) {
            FarRing g = end[r];
            for (int k : new int[]{at(g, false, metresPerBlock), last(g, metresPerBlock)}) {
                float was = g.height[k];
                g.height[k] += (float) (2 / metresPerBlock);
                double[] off = heights(end, metresPerBlock);
                g.height[k] = was;
                places++;
                boolean seen = off[r] >= OFF;
                for (int o = 0; o < 4; o++) if (o != r && off[o] >= OFF) seen = false;
                if (seen) found++;
            }
            if (r > FarGround.FINISHED) continue;
            int k = at(g, true, metresPerBlock);
            float was = g.water[k];
            for (float wrong : new float[]{was + 1, was - 1, (float) FarWorld.SEA}) {
                g.water[k] = wrong;
                places++;
                if (lakes(end, world, metresPerBlock)[1] == 1) found++;
            }
            g.water[k] = was;
        }
        int[] l = lakes(end, world, metresPerBlock);
        System.out.printf("  planted: %d heights off by 2 m and lake corners with the wrong water, one at a time in rings 1 to 4; found %d%n", places, found);
        check(found == places && l[1] == 0 && Arrays.stream(heights(end, metresPerBlock)).max().getAsDouble() < OFF, "planted faults");
    }

    /** A corner that the checks look at: in the middle of a lake, or on the first dry land. */
    private static int at(FarRing g, boolean inLake, double metresPerBlock) {
        for (int i = FarRing.JOIN; i < N - FarRing.JOIN; i++) {
            for (int j = FarRing.JOIN; j < N - FarRing.JOIN; j++) {
                double x = (g.x0() + j * g.cell) * metresPerBlock, z = (g.z0() + i * g.cell) * metresPerBlock, near = 3 * g.cell * metresPerBlock;
                if (inLake ? lake(x, z) > 0 && toLake(x, z) < 200 : toLake(x, z) > LAKE + near && hills(x, z) > 50) return i * N + j;
            }
        }
        throw new IllegalStateException("no such corner");
    }

    /** The last corner of the ring that the check of heights looks at. */
    private static int last(FarRing g, double metresPerBlock) {
        for (int k = N * N - 1; k > 0; k--) {
            int i = k / N, j = k % N;
            if (Math.min(Math.min(i, N - 1 - i), Math.min(j, N - 1 - j)) >= FarRing.JOIN
                    && !nearShore((g.x0() + j * g.cell) * metresPerBlock, (g.z0() + i * g.cell) * metresPerBlock, 3 * g.cell * metresPerBlock)) return k;
        }
        throw new IllegalStateException("no such corner");
    }

    /** The lakes: all of their middle under water at the one height, none beyond the cells at their shore. {in, without the right water, out, with water} */
    private static int[] lakes(FarRing[] end, FarWorld world, double metresPerBlock) {
        int in = 0, dry = 0, out = 0, stray = 0;
        for (int r = 0; r <= FarGround.FINISHED; r++) {
            FarRing g = end[r];
            double cell = g.cell * metresPerBlock;
            for (int i = FarRing.JOIN; i < N - FarRing.JOIN; i++) {
                for (int j = FarRing.JOIN; j < N - FarRing.JOIN; j++) {
                    double mx = (g.x0() + j * g.cell) * metresPerBlock, mz = (g.z0() + i * g.cell) * metresPerBlock, d = toLake(mx, mz);
                    int k = i * N + j, lake = lake(Math.rint(mx / APART) * APART, Math.rint(mz / APART) * APART);
                    boolean wet = g.water[k] > g.height[k];
                    if (lake > 0 && d < LAKE - 1.5 * cell) {
                        in++;
                        if (!wet || g.water[k] != (float) world.waterOverSea(lake)) dry++;
                    } else if (d > LAKE + 1.5 * cell && metres(mx, mz) > 50) {
                        out++;
                        if (wet) stray++;
                    }
                }
            }
        }
        return new int[]{in, dry, out, stray};
    }

    /** How far each of the inner four rings' heights are off (m), away from where they join the next ring and from the steps at the lakes' shores. */
    private static double[] heights(FarRing[] end, double metresPerBlock) {
        double[] off = new double[4];
        for (int r = 0; r < 4; r++) {
            FarRing g = end[r];
            for (int k = 0; k < N * N; k++) {
                int i = k / N, j = k % N, edge = Math.min(Math.min(i, N - 1 - i), Math.min(j, N - 1 - j));
                double mx = (g.x0() + j * g.cell) * metresPerBlock, mz = (g.z0() + i * g.cell) * metresPerBlock;
                if (edge < FarRing.JOIN || nearShore(mx, mz, 3 * g.cell * metresPerBlock)) continue;
                // (the tiles for the rings farther out know nothing of the lakes)
                double m = Math.max(0, r > FarGround.FINISHED ? hills(mx, mz) : metres(mx, mz));
                off[r] = Math.max(off[r], Math.abs(g.height[k] * metresPerBlock - m));
            }
        }
        return off;
    }

    private static double toLake(double x, double z) {
        return Math.hypot(x - Math.rint(x / APART) * APART, z - Math.rint(z / APART) * APART);
    }

    /** Whether a lake's edge (a step in the ground here) lies near. */
    private static boolean nearShore(double x, double z, double near) {
        return Math.abs(toLake(x, z) - LAKE) < near;
    }

    /** Corners on a ring's edge that lie elsewhere than the same corner of the next one out, worked out as the program does it. */
    private static int apart(FarRing[] rings, FarLand.Eye e) {
        float[] at = new float[4 * rings.length], eye = new float[3];
        FarRing.places(rings, e.x(), e.z(), at, eye);
        int wrong = 0;
        for (int r = 0; r + 1 < rings.length; r++) {
            FarRing g = rings[r], o = rings[r + 1];
            for (int n = 0; n < N; n++) {
                for (int[] p : new int[][]{{0, n}, {N - 1, n}, {n, 0}, {n, N - 1}}) {
                    // (every second corner lies down on the one before it)
                    int i = p[0], j = p[1];
                    if (i == 0 || i == N - 1) j -= j & 1;
                    if (j == 0 || j == N - 1) i -= i & 1;
                    int a = (g.i0 + i) / 2 - o.i0, b = (g.j0 + j) / 2 - o.j0;
                    if ((g.i0 + i & 1) != 0 || (g.j0 + j & 1) != 0 || a < 0 || b < 0 || a >= N || b >= N) {
                        wrong++;
                        continue;
                    }
                    int k = i * N + j, q = a * N + b;
                    if (place(at, eye, r, 0, j) != place(at, eye, r + 1, 0, b) || place(at, eye, r, 1, i) != place(at, eye, r + 1, 1, a)
                            || g.height[k] != o.height[q] || g.water[k] != o.water[q]) wrong++;
                }
            }
        }
        return wrong;
    }

    private static float place(float[] at, float[] eye, int ring, int axis, int corner) {
        return (at[4 * ring + axis] + at[4 * ring + 2] * corner) * eye[0] - eye[1 + axis];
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
        for (double turn = -0.7; turn <= 0.7; turn += 0.1) {
            for (double d = 600; d < 60000; d *= 1.05) {
                double x = e.x() + d * Math.cos(turn), z = e.z() + d * Math.sin(turn), h = drawn(a, x, z), g = drawn(b, x, z);
                if (!Double.isNaN(h) && !Double.isNaN(g)) worst = Math.max(worst, Math.abs(h - g) / d);
            }
        }
        return worst;
    }
}
