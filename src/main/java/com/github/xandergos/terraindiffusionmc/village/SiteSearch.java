package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import java.util.Arrays;
import java.util.List;

/**
 * The best ground for a settlement near its listed position, on the finished terrain at the resolution of the terrain
 * models (30 m a pixel) with the rivers and lakes cut into it.
 *
 * <p><b>How many houses the ground carries.</b> Gentle ground takes a settlement of any size, ground of 8 to 15
 * degrees a village with its houses along the contour, ground up to 20 degrees a hamlet, steeper ground nothing
 * ({@link #STEEPEST}). A settlement of n houses needs 60 % of the area of its core as such ground
 * (streets, yards and gardens included: 800 blocks a house at 5 houses, 600 at 20, 500 at 100), all of it reached on
 * foot from the middle and none further than 1.7 core radii away. So a terrace on a mountainside gives five houses and
 * a valley floor sixty, whatever its outline.
 *
 * <p><b>Where on it.</b> The rating is a product of what founders look for: room for the houses, water near by, gentle
 * ground, no sea of dunes round it, in cold country low ground and the side facing the sun, a shore to land boats on, and little distance from the listed
 * position. (See wiki/Settlements.md.)
 */
public final class SiteSearch {
    /**
     * Finished ground of {@code n x n} pixels: elevation (m) with the river beds cut in, per pixel 0 dry, 1 river,
     * 2 lake (null: no fresh water), what towns are founded by there (null: nothing), and how high (m) a dune stands on it,
     * which the elevation does not count (null: no sand).
     */
    public record Land(float[] elev, byte[] water, List<SiteFeature> features, float[] dunes) {
        public Land(float[] elev, byte[] water) {
            this(elev, water, null);
        }

        public Land(float[] elev, byte[] water, List<SiteFeature> features) {
            this(elev, water, features, null);
        }
    }

    /** Metres of sand on a pixel from which on it bears neither house nor garden, and pixels round a place within which the dunes are counted. Assumptions of the mod, like the shares in {@link #open}. */
    private static final float SAND = 2f;
    private static final int SANDS = 15;

    /**
     * How open the land round every pixel is, by the share of it that lies under dunes: 1 up to 15 % (a plain with lone
     * crescents, or the edge of the sand), 0 from 30 % on (the middle of a sand sea, where two of five pixels do). Null
     * where there are no dunes.
     */
    private static float[] open(Land l, int n) {
        if (l.dunes == null) return null;
        int[] t = new int[(n + 1) * (n + 1)];
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                int o = (i + 1) * (n + 1) + j + 1;
                t[o] = t[o - 1] + t[o - n - 1] - t[o - n - 2] + (l.dunes[i * n + j] > SAND ? 1 : 0);
            }
        float[] out = new float[n * n];
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                int a = Math.max(0, i - SANDS), b = Math.min(n, i + SANDS + 1), e = Math.max(0, j - SANDS), f = Math.min(n, j + SANDS + 1);
                float share = (t[b * (n + 1) + f] - t[a * (n + 1) + f] - t[b * (n + 1) + e] + t[a * (n + 1) + e]) / (float) ((b - a) * (f - e));
                out[i * n + j] = 1 - SiteClimate.smooth(share, 0.15f, 0.3f);
            }
        return out;
    }

    /** {@link #slope(float[], byte[], int, int)}, large where nothing can be built for the sand: under a dune, and in the middle of a sand sea. */
    static float[] slope(Land l, byte[] wet, int n, int h) {
        float[] out = slope(l.elev, wet, n, h), open = open(l, n);
        if (open != null) for (int k = 0; k < out.length; k++) if (wet[k] == 0 && (l.dunes[k] > SAND || open[k] <= 0f)) out[k] = STEEP;
        return out;
    }

    /** The slope of a pixel that carries nothing. */
    private static final float STEEP = 9f;

    /** Where the ground comes from, replaceable for tools. */
    public interface Ground {
        /**
         * The pixels from row {@code i0} and column {@code j0}, with the water of the coarse cells from {@code cell[0]},
         * {@code cell[1]} up to {@code cell[2]}, {@code cell[3]} (rows and columns, without the last); null when they
         * cannot be read.
         */
        Land land(int i0, int j0, int n, int[] cell) throws Exception;
    }

    /** The world being played. Waits for the terrain models where the ground has not been made yet. */
    public static final Ground WORLD = (i0, j0, n, c) -> {
        LocalTerrainProvider.SiteGround g = LocalTerrainProvider.getSiteGround(i0, j0, i0 + n, j0 + n, c[0], c[1], c[2], c[3]);
        return new Land(g.ground().elev(), g.ground().kind(), SiteFeature.of(g.rivers()), g.dunes());
    };

    /** The ground could not be read (the terrain models failed): nothing is known about it, and nothing may be decided. */
    static final class NoGround extends RuntimeException {
        NoGround(Exception cause) {
            super("No ground to look for settlements on", cause);
        }
    }

    private static volatile Ground ground = WORLD;

    /**
     * What is looked for: a place for so many buildings within {@code reach} blocks (each way) of (x, z), by the water
     * towns are founded by if {@code founded} says so. The place is looked for in the coarse cell that holds (x, z).
     */
    record Wish(int x, int z, int reach, int buildings, Livelihood by, float humidity, float meanTemp, long seed, Area area,
                SiteKind founded) {
    }

    /**
     * What was found: the middle, how many houses the ground carries there (at most those asked for), the rating, and the
     * water it stands by: a point of its edge and what it is there (LAND and the middle itself when it stands by none).
     */
    record Site(int x, int z, int buildings, float score, SiteKind kind, int waterX, int waterZ) {
    }

    /** How far (blocks) the middle of a settlement stands from the edge of the river it was founded by. */
    private static final double BANK = 35;

    /** How much a feature draws the middle of a settlement at (x, y) whose ground is {@code e} m high: 0 to its worth. */
    private static double draw(SiteFeature f, double x, double y, float e) {
        double d = Math.hypot(x - f.x(), y - f.z()) - f.half();
        if (d > BANK + 80) return 0;
        // above the floods, and not on a cliff above the water
        return f.worth() * (1 - SiteClimate.smooth((float) Math.abs(d - BANK), 12f, 80f)) * SiteClimate.smooth(e - f.level(), 0.2f * f.flood(), f.flood())
                * (1 - 0.8 * SiteClimate.smooth(e - f.level(), 15f, 60f));
    }

    /** The land a settlement may take: its own side of the half-way lines to its neighbours. */
    static final class Area {
        private double[] lines = new double[12];
        private int n;

        /** Only points with {@code (x - ox) * ux + (z - oz) * uz <= limit}. */
        void line(double ox, double oz, double ux, double uz, double limit) {
            if (n + 3 > lines.length) lines = Arrays.copyOf(lines, 2 * lines.length);
            lines[n++] = ux;
            lines[n++] = uz;
            lines[n++] = ox * ux + oz * uz + limit;
        }

        boolean has(double x, double z) {
            for (int k = 0; k < n; k += 3) if (x * lines[k] + z * lines[k + 1] > lines[k + 2]) return false;
            return true;
        }
    }

    /** Native pixels across a coarse cell, and known round it with its finished ground. */
    private static final int CELL = 256, RIM = 24;
    /** Settlement sizes tried. */
    private static final int[] SIZES = {3, 5, 7, 10, 14, 19, 25, 35, 50, 70, 100};
    /** Up to so many houses ... */
    private static final int[] CLASS = {10, 25, 50, Integer.MAX_VALUE};
    /** ... stand on ground of this slope (rise over run: 20, 15, 12 and 8 degrees); {@link #SOFT} steeper it counts nothing. */
    private static final float[] STEEPEST = {0.36f, 0.27f, 0.21f, 0.14f};
    private static final float SOFT = 0.08f;
    /** A single step of the ground steeper than this carries no house (7 blocks of fall over a house of 10 blocks and more). */
    private static final float STEP = 0.6f;
    /** Part of the core's area that must be usable ground, and how far (core radii) from the middle it may lie. */
    private static final double FILL = 0.6, WIDE = 1.7;

    private SiteSearch() {
    }

    public static void setGround(Ground g) {
        ground = g;
    }

    /** {@link Ground#land}, or {@link NoGround}. */
    static Land land(int i0, int j0, int n, int[] cell) {
        Land l;
        try {
            l = ground.land(i0, j0, n, cell);
        } catch (Exception e) {
            throw new NoGround(e);
        }
        if (l == null) throw new NoGround(null);
        return l;
    }

    private static int classOf(int buildings) {
        int c = 0;
        while (buildings > CLASS[c]) c++;
        return c;
    }

    /**
     * The best site for a wish, or null when no ground in reach carries even a hamlet.
     *
     * @throws NoGround when the ground cannot be read: that says nothing about the place
     */
    static Site best(Wish w) {
        final int s = SettlementIndex.scale(), want = Math.max(3, w.buildings), r = Math.max(1, w.reach / s);
        final int pad = (int) (WIDE * SettlementIndex.coreRadius(want) / s) + 3;
        // the middle stays in one coarse cell: its ground is all that has to be made for this, and the chunks near by
        // need it anyway (so (x, z) lies in the middle of the square looked at only where the cell is wide enough)
        final int pz = Math.floorDiv(w.z, s), px = Math.floorDiv(w.x, s), ci = Math.floorDiv(pz, CELL), cj = Math.floorDiv(px, CELL);
        final int side0 = Math.min(CELL, 2 * r + 1), n = side0 + 2 * pad;
        final int i0 = Math.max(ci * CELL, Math.min(ci * CELL + CELL - side0, pz - r)) - pad, j0 = Math.max(cj * CELL, Math.min(cj * CELL + CELL - side0, px - r)) - pad;
        // small scales: a settlement wider than the rim that is known round a cell needs the rivers beside as well
        final int over = SettlementIndex.coreRadius(want) / s > RIM ? 1 : 0;
        final int[] cell = {over == 0 ? ci : Math.floorDiv(i0 + pad / 2, CELL), over == 0 ? cj : Math.floorDiv(j0 + pad / 2, CELL),
                over == 0 ? ci + 1 : Math.floorDiv(i0 + n - 1 - pad / 2, CELL) + 1, over == 0 ? cj + 1 : Math.floorDiv(j0 + n - 1 - pad / 2, CELL) + 1};
        Land l = land(i0, j0, n, cell);
        final List<SiteFeature> features = l.features == null || !w.founded.byWater() ? List.of() : l.features.stream()
                .filter(f -> w.founded == SiteKind.RIVER_MOUTH == (f.kind() == SiteKind.RIVER_MOUTH)).toList();
        if (w.founded == SiteKind.RIVER_MOUTH && features.isEmpty()) return null;
        final float[] z = l.elev;
        final byte[] wet = new byte[n * n];          // 1 sea, 2 fresh water
        for (int k = 0; k < wet.length; k++) wet[k] = (byte) (l.water != null && l.water[k] != 0 ? 2 : z[k] <= 0f ? 1 : 0);
        final float[] slope = slope(l, wet, n, Math.max(1, 8 / s)), open = open(l, n);

        // sizes tried, each with its usable ground, summed along the rows
        int sizes = 1;
        while (sizes < SIZES.length && SIZES[sizes - 1] < want) sizes++;
        int[] size = new int[sizes];
        double[] need = new double[sizes], wide = new double[sizes];
        for (int a = 0; a < sizes; a++) {
            size[a] = Math.min(SIZES[a], want);
            double core = SettlementIndex.coreRadius(size[a]) / (double) s;
            need[a] = FILL * Math.PI * core * core;
            wide[a] = WIDE * core;
        }
        int classes = classOf(want) + 1;
        float[][] use = new float[classes][n * n], sum = new float[classes][n * (n + 1)];
        for (int c = 0; c < classes; c++)
            for (int i = 0; i < n; i++)
                for (int j = 0; j < n; j++) {
                    int k = i * n + j;
                    use[c][k] = wet[k] != 0 ? 0f : Math.max(0f, Math.min(1f, (STEEPEST[c] + SOFT - slope[k]) / SOFT));
                    sum[c][i * (n + 1) + j + 1] = sum[c][i * (n + 1) + j] + use[c][k];
                }

        final float[] fresh = distance(wet, n, 2), sea = distance(wet, n, 1);
        final boolean fish = w.by.bySea();
        final double shore = Math.min(50, 15 + 0.6 * SettlementIndex.coreRadius(want));   // the square a short way behind the quay
        // wells reach water in humid country; in dry country people stay near the rivers
        final float wells = 0.03f + 0.42f * SiteClimate.smooth(w.humidity, 0.12f, 0.5f);
        final float cold = 1f - SiteClimate.smooth(w.meanTemp, 4f, 11f);
        float floor = Float.MAX_VALUE;
        if (cold > 0f) for (int k = 0; k < z.length; k++) if (wet[k] == 0 && slope[k] < STEEPEST[0]) floor = Math.min(floor, z[k]);
        final int step = Math.max(1, 8 / s), side = (side0 - 1) / step + 1;
        final double near = Math.min(CELL / 5.0, SettlementIndex.coreRadius(want) / (double) s) + 1;
        // every point's rating if all the ground round it could be reached: never less than its real one
        long[] order = new long[side * side];
        int count = 0;
        for (int i = pad; i < n - pad; i += step)
            for (int j = pad; j < n - pad; j += step) {
                int k = i * n + j;
                if (use[0][k] < 0.5f) continue;
                double x = (j0 + j + 0.5) * s, y = (i0 + i + 0.5) * s;
                if (Math.abs(i0 + i - pz) > r || Math.abs(j0 + j - px) > r || !w.area.has(x, y)) continue;
                double ds = sea[k] * s, df = fresh[k] * s;
                double q;
                if (fish) q = 1f - SiteClimate.smooth((float) Math.abs(ds - shore), (float) (0.4 * shore), (float) (1.2 * shore + s));
                else {
                    q = Math.max(wells, 1f - SiteClimate.smooth((float) df, 60f, 270f)) * (1 + 0.3 * Math.exp(-(ds - 45) * (ds - 45) / 400));
                    if (Math.min(df, ds) < 10) q *= 0.6;                                 // floods, banks
                }
                if (q < 0.08) continue;
                if (!features.isEmpty()) {
                    double by = 0;
                    for (SiteFeature f : features) by = Math.max(by, draw(f, x, y, z[k]));
                    q = (fish ? q : 1) * (0.2 + 0.8 * by);
                }
                // (what lies in the next cell is not known here: rather not with houses on both sides)
                int rim = Math.min(Math.min(i0 + i - ci * CELL, ci * CELL + CELL - 1 - i0 - i), Math.min(j0 + j - cj * CELL, cj * CELL + CELL - 1 - j0 - j));
                q *= (1 - 0.2 * Math.min(1, Math.hypot(x - w.x, y - w.z) / Math.max(1, w.reach))) * (0.7 + 0.3 * Math.min(1, rim / near))
                        * (0.95 + 0.05 * SettlementIndex.unit(SettlementIndex.mix(w.seed, i0 + i, j0 + j)));
                if (open != null) q *= open[k];
                if (cold > 0f) {
                    int g = Math.min(pad, 3);
                    double south = (z[k - g * n] - z[k + g * n]) / (2 * g * 30.0) * (w.z > 0 && WorldPlanet.active() ? -1 : 1);
                    q *= 1 + 0.2 * cold * Math.max(-1, Math.min(1, south / 0.15));
                    q *= 1 - 0.4 * cold * SiteClimate.smooth(z[k] - floor, 30f, 300f);   // (100 m higher: about ten days less of grass)
                }
                int a = 0;
                while (a < sizes && disc(sum[classOf(size[a])], n, i, j, wide[a]) >= need[a]) a++;
                if (a == 0) continue;
                q *= room(size[a - 1], want) * (0.5 + 0.5 * use[classes - 1][k]);
                order[count] = ((long) Float.floatToIntBits((float) q) << 32) | (i - pad) / step * side + (j - pad) / step;
                count++;
            }
        Arrays.sort(order, 0, count);
        int[] seen = new int[n * n], queue = new int[n * n];
        Site best = null;
        for (int o = count - 1; o >= 0; o--) {
            float q = Float.intBitsToFloat((int) (order[o] >>> 32));
            if (best != null && q <= best.score) break;
            int c = (int) order[o], i = pad + c / side * step, j = pad + c % side * step;
            // the size the rating stands for, and the size the ground within a walk carries
            int most = 0;
            while (most < sizes && disc(sum[classOf(size[most])], n, i, j, wide[most]) >= need[most]) most++;
            int a = walk(use, wet, slope, n, i, j, size, wide, need, most, seen, queue, count - o);
            if (a == 0) continue;
            q *= (float) (room(size[a - 1], want) / room(size[most - 1], want));
            if (best == null || q > best.score) best = new Site((int) Math.floor((j0 + j + 0.5) * s), (int) Math.floor((i0 + i + 0.5) * s), size[a - 1], q, SiteKind.LAND, 0, 0);
        }
        if (best == null) return null;
        // the water it stands by
        SiteFeature by = null;
        int bi = Math.floorDiv(best.z, s) - i0, bj = Math.floorDiv(best.x, s) - j0;
        double most = 0.1;
        for (SiteFeature f : features) {
            double d = draw(f, best.x, best.z, z[bi * n + bj]);
            if (d > most) {
                most = d;
                by = f;
            }
        }
        double ax = best.x, az = best.z;
        if (by != null) {
            double d = Math.hypot(best.x - by.x(), best.z - by.z()), t = d < 1e-6 ? 0 : Math.min(1, by.half() / d);
            ax = by.x() + (best.x - by.x()) * t;
            az = by.z() + (best.z - by.z()) * t;
        } else if (fish) {
            int r2 = Integer.MAX_VALUE, far = Math.min(pad, (int) (120 / s) + 1);
            for (int i = -far; i <= far; i++)
                for (int j = -far; j <= far; j++) {
                    int d = i * i + j * j, y = bi + i, x = bj + j;
                    if (d < r2 && y >= 0 && x >= 0 && y < n && x < n && wet[y * n + x] == 1) {
                        r2 = d;
                        ax = (j0 + x + 0.5) * s;
                        az = (i0 + y + 0.5) * s;
                    }
                }
        }
        return new Site(best.x, best.z, best.buildings, best.score, by != null ? by.kind() : fish ? SiteKind.HARBOUR : SiteKind.LAND, (int) Math.round(ax), (int) Math.round(az));
    }

    /** How a site rates that carries only part of the houses. */
    private static double room(int carries, int want) {
        return Math.pow(carries / (double) want, 0.7);
    }

    /** Sum of a row-summed map over a disc round (i, j). */
    private static double disc(float[] sum, int n, int i, int j, double radius) {
        int h = (int) radius;
        double t = 0;
        for (int q = -h; q <= h; q++) {
            int o = (i + q) * (n + 1) + j, m = (int) Math.sqrt(radius * radius - q * q);
            t += sum[o + m + 1] - sum[o - m];
        }
        return t;
    }

    /** How many of the sizes (counted from the smallest) find their ground within a walk from (i, j). */
    private static int walk(float[][] use, byte[] wet, float[] slope, int n, int i, int j, int[] size, double[] wide, double[] need, int most,
                            int[] seen, int[] queue, int mark) {
        double[] got = new double[most];
        double far = wide[most - 1] * wide[most - 1];
        int top = 0;
        queue[top++] = i * n + j;
        seen[i * n + j] = mark;
        for (int q = 0; q < top; q++) {
            int k = queue[q], y = k / n, x = k % n;
            double d = (double) (y - i) * (y - i) + (double) (x - j) * (x - j);
            for (int a = 0; a < most; a++) if (d <= wide[a] * wide[a]) got[a] += use[classOf(size[a])][k];
            for (int dy = -1; dy <= 1; dy++)
                for (int dx = -1; dx <= 1; dx++) {
                    int o = k + dy * n + dx, ey = y + dy - i, ex = x + dx - j;
                    if (seen[o] == mark || ey * ey + ex * ex > far) continue;
                    seen[o] = mark;
                    if (wet[o] == 0 && slope[o] < STEEPEST[0] + SOFT) queue[top++] = o;
                }
        }
        int a = 0;
        while (a < most && got[a] >= need[a]) a++;
        return a;
    }

    /**
     * Mean slope (rise over run) round every dry pixel, over h pixels each way; large where the ground makes a step no
     * house can stand on. Taken between dry pixels only: a river bed is no slope of the ground beside it.
     */
    static float[] slope(float[] z, byte[] wet, int n, int h) {
        float[] raw = new float[n * n];
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                int k = i * n + j;
                if (wet[k] != 0) continue;
                float a = j + 1 < n && wet[k + 1] == 0 ? z[k + 1] - z[k] : j > 0 && wet[k - 1] == 0 ? z[k] - z[k - 1] : 0f;
                float b = i + 1 < n && wet[k + n] == 0 ? z[k + n] - z[k] : i > 0 && wet[k - n] == 0 ? z[k] - z[k - n] : 0f;
                raw[k] = (float) Math.hypot(a, b) / 30f;
            }
        // sums over rectangles
        double[] t = new double[(n + 1) * (n + 1)];
        int[] c = new int[(n + 1) * (n + 1)];
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                int o = (i + 1) * (n + 1) + j + 1, k = i * n + j;
                t[o] = t[o - 1] + t[o - n - 1] - t[o - n - 2] + raw[k];
                c[o] = c[o - 1] + c[o - n - 1] - c[o - n - 2] + (wet[k] == 0 ? 1 : 0);
            }
        float[] out = new float[n * n];
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                int k = i * n + j;
                if (wet[k] != 0) continue;
                int a = Math.max(0, i - h) * (n + 1), b = Math.min(n, i + h + 1) * (n + 1), e = Math.max(0, j - h), f = Math.min(n, j + h + 1);
                out[k] = raw[k] > STEP ? STEEP : (float) ((t[b + f] - t[a + f] - t[b + e] + t[a + e]) / (c[b + f] - c[a + f] - c[b + e] + c[a + e]));
            }
        return out;
    }

    /** Distance (pixels, chamfer 1 : 1.4) of every pixel to the nearest one of a kind; large without one. */
    static float[] distance(byte[] wet, int n, int kind) {
        float[] d = new float[n * n];
        for (int k = 0; k < d.length; k++) d[k] = wet[k] == kind ? 0f : 1e6f;
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                int k = i * n + j;
                float v = d[k];
                if (j > 0) v = Math.min(v, d[k - 1] + 1f);
                if (i > 0) {
                    v = Math.min(v, d[k - n] + 1f);
                    if (j > 0) v = Math.min(v, d[k - n - 1] + 1.414f);
                    if (j < n - 1) v = Math.min(v, d[k - n + 1] + 1.414f);
                }
                d[k] = v;
            }
        for (int i = n - 1; i >= 0; i--)
            for (int j = n - 1; j >= 0; j--) {
                int k = i * n + j;
                float v = d[k];
                if (j < n - 1) v = Math.min(v, d[k + 1] + 1f);
                if (i < n - 1) {
                    v = Math.min(v, d[k + n] + 1f);
                    if (j < n - 1) v = Math.min(v, d[k + n + 1] + 1.414f);
                    if (j > 0) v = Math.min(v, d[k + n - 1] + 1.414f);
                }
                d[k] = v;
            }
        return d;
    }
}
