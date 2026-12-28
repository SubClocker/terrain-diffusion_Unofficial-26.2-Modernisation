package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverDelta;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import java.util.List;
import java.util.Set;

/**
 * Where on the finished ground a spring of {@link SpringField} comes up: at the lowest spot its kind of land gives, beside the
 * water but never in it. First a pixel of the 30 m ground of its square ({@link #pixel}), then a column of blocks near it
 * ({@link #column}). Where nothing fits the spring is left out: no second pixel is tried, or a chunk would have to finish ground
 * kilometres away to know whether it holds one. All lengths are metres.
 */
public final class SpringPlace {
    private SpringPlace() {
    }

    private static final int CELL = HydroNetwork.CELL;
    private static final double RES = SpringField.SQUARE_M / CELL;
    /** Steepest ground. */
    static final double SLOPE = 0.15;
    /** Height over the sea and way from it; way from the middle of running water beyond half its width. */
    static final double OVER_SEA = 3, FROM_SEA = 90, FROM_WATER = 15;
    /** Ground this low is a river's own within so far of its mouth. */
    static final double MOUTH_LOW = 5, MOUTH_FAR = 2000;
    /** Way from the side of the square: the rivers beyond it are not known here. */
    static final double FROM_SIDE = 300;
    /** Way from the fault's trace, and from the middle of a geothermal field. */
    static final double FROM_TRACE = 150, FROM_FIELD = 2000;
    /** Way of the column from the pixel, half the side of the ground whose slope counts, half the width of the pool. */
    static final double FROM_PIXEL = 60, SLOPE_M = 15, POOL = 3;

    /** The square's finished ground: row-major {@link HydroNetwork#CELL} pixels each way, its rivers, lakes and deltas, and the year's mean warmth (degC) reckoned down to the sea. */
    record Square(int ci, int cj, float[] elev, byte[] kind, RiverRouter.CellRivers rivers, List<RiverDelta> deltas, double yearAtSea) {
    }

    /** What {@link #pixel} answers where no pixel is allowed. */
    static final int NONE = -1;

    /**
     * The pixel (row * {@link HydroNetwork#CELL} + column) of its square a spring comes up in, or {@link #NONE}.
     *
     * @param x     the drawn place (m), counted as the square is
     * @param trace direction of the fault (radians from +x to +z); not asked of springs of quiet land and of volcanoes
     */
    static int pixel(SpringField.Kind kind, double x, double z, double trace, Square s) {
        boolean[] wet = water(s);
        double px = x / RES - (double) s.cj * CELL, pz = z / RES - (double) s.ci * CELL, tx = Math.cos(trace), tz = Math.sin(trace);
        int side = (int) Math.ceil(FROM_SIDE / RES), best = NONE;
        float low = Float.MAX_VALUE;
        for (int i = side; i < CELL - side; i++)
            for (int j = side; j < CELL - side; j++) {
                int p = i * CELL + j;
                float e = s.elev[p];
                if (e >= low || e < OVER_SEA || wet[p]) continue;
                double dx = (j + 0.5 - px) * RES, dz = (i + 0.5 - pz) * RES;
                if (kind == SpringField.Kind.DEEP && Math.abs(dx * tz - dz * tx) > FROM_TRACE) continue;
                if (kind == SpringField.Kind.VOLCANIC && dx * dx + dz * dz > FROM_FIELD * FROM_FIELD) continue;
                if (steep(s.elev, p) || shore(s.elev, i, j) || built(s, i, j, e)) continue;
                low = e;
                best = p;
            }
        return best;
    }

    private static boolean steep(float[] g, int p) {
        double a = (g[p + 1] + g[p + CELL + 1] + g[p - CELL + 1] - g[p - 1] - g[p + CELL - 1] - g[p - CELL - 1]) / (6 * RES);
        double b = (g[p + CELL] + g[p + CELL + 1] + g[p + CELL - 1] - g[p - CELL] - g[p - CELL + 1] - g[p - CELL - 1]) / (6 * RES);
        return a * a + b * b > SLOPE * SLOPE;
    }

    /** Whether the sea is near. */
    private static boolean shore(float[] g, int i, int j) {
        int r = (int) Math.ceil(FROM_SEA / RES);
        for (int a = i - r; a <= i + r; a++) for (int b = j - r; b <= j + r; b++) if (g[a * CELL + b] < 0) return true;
        return false;
    }

    /** Whether a river has built that ground: a delta, or the low land round a mouth. */
    private static boolean built(Square s, int i, int j, float e) {
        for (RiverDelta d : s.deltas) {
            int di = s.ci * CELL - d.oi, dj = s.cj * CELL - d.oj;   // (whole numbers first: small ones)
            float a = (float) (di + i + 0.5), b = (float) (dj + j + 0.5);
            if (a >= 0 && b >= 0 && a < d.n * d.px && b < d.n * d.px && d.at(d.away, a, b) < 0) return true;
        }
        if (e >= MOUTH_LOW || s.rivers == null) return false;
        for (RiverRouter.Reach r : s.rivers.reaches) {
            if (!r.mouth) continue;
            int di = s.rivers.oi - s.ci * CELL, dj = s.rivers.oj - s.cj * CELL;
            double a = r.i[r.n - 1] + (di - i - 0.5), b = r.j[r.n - 1] + (dj - j - 0.5);
            if (Math.hypot(a, b) * RES < MOUTH_FAR) return true;
        }
        return false;
    }

    /** The pixels under water, beside it, or hardly above it. */
    private static boolean[] water(Square s) {
        boolean[] wet = new boolean[CELL * CELL];
        if (s.kind != null) for (int p = 0; p < wet.length; p++) wet[p] = s.kind[p] != 0;
        if (s.rivers == null) return wet;
        double oi = s.rivers.oi - (double) s.ci * CELL, oj = s.rivers.oj - (double) s.cj * CELL;
        for (RiverRouter.Lake l : s.rivers.lakes) {
            int far = (int) Math.ceil(FROM_SEA / RES);
            int i0 = Math.max(0, (int) Math.floor(l.minI + oi) - far), i1 = Math.min(CELL - 1, (int) Math.ceil(l.maxI + oi) + far);
            int j0 = Math.max(0, (int) Math.floor(l.minJ + oj) - far), j1 = Math.min(CELL - 1, (int) Math.ceil(l.maxJ + oj) + far);
            for (int i = i0; i <= i1; i++)
                for (int j = j0; j <= j1; j++) {
                    int p = i * CELL + j;
                    if (!wet[p] && (s.elev[p] < l.level + 1 || l.covers((float) (i + 0.5 - oi), (float) (j + 0.5 - oj)))) wet[p] = true;
                }
        }
        for (RiverRouter.Reach r : s.rivers.reaches)
            for (int k = 0; k + 1 < r.n; k++) {
                double a = r.i[k] + oi, b = r.j[k] + oj, da = r.i[k + 1] - r.i[k], db = r.j[k + 1] - r.j[k], l2 = da * da + db * db;
                double far = (Math.max(r.halfWidth[k], r.halfWidth[k + 1]) + FROM_WATER) / RES;
                int i0 = Math.max(0, (int) Math.floor(Math.min(a, a + da) - far)), i1 = Math.min(CELL - 1, (int) Math.ceil(Math.max(a, a + da) + far));
                int j0 = Math.max(0, (int) Math.floor(Math.min(b, b + db) - far)), j1 = Math.min(CELL - 1, (int) Math.ceil(Math.max(b, b + db) + far));
                for (int i = i0; i <= i1; i++)
                    for (int j = j0; j <= j1; j++) {
                        double y = i + 0.5 - a, x = j + 0.5 - b, t = l2 <= 0 ? 0 : Math.max(0, Math.min(1, (y * da + x * db) / l2));
                        y -= t * da;
                        x -= t * db;
                        if (y * y + x * x < far * far) wet[i * CELL + j] = true;
                    }
            }
        return wet;
    }

    // ---- blocks

    /** The finished columns of blocks. */
    interface Blocks {
        /** Height (m) of the ground, as tiles give it. */
        int height(int x, int z);

        /** Height (m) of the river's or lake's surface over it, or {@link #DRY}. */
        int surface(int x, int z);

        int DRY = LocalTerrainProvider.HeightmapData.NO_WATER;

        default boolean water(int x, int z) {
            return surface(x, z) != DRY;
        }

        /** Whether it lies under an ice sheet or a glacier. */
        boolean ice(int x, int z);
    }

    private static final Set<Short> ICE = Set.of(TDBiome.ICE_SHEET.id(), TDBiome.BLUE_ICE_AREA.id(), TDBiome.ICE_SHELF.id(),
            TDBiome.MELT_POND_ICE_SHELF.id(), TDBiome.ALPINE_GLACIER.id(), TDBiome.DEBRIS_COVERED_GLACIER.id());

    /** Whether this biome of a tile is an ice sheet or a glacier: water that rises below one does not come to the day as a pool. */
    static boolean ice(short biome) {
        return ICE.contains(biome);
    }

    /** A place for a pool: its middle column, the ground's height (m) there, half the pool's width in blocks. */
    record Column(int x, int z, int height, int pool) {
    }

    /** Half the width of a pool in blocks of {@code m} metres. */
    static int pool(double m) {
        return Math.max(1, (int) Math.round(POOL / m));
    }

    /** The tiles of the open world; waits for them. */
    static final Blocks TILES = new Blocks() {
        private LocalTerrainProvider.HeightmapData tile(int x, int z) {
            int n = com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.tileSize(), x0 = Math.floorDiv(x, n) * n, z0 = Math.floorDiv(z, n) * n;
            return LocalTerrainProvider.getInstance().fetchHeightmap(z0, x0, z0 + n, x0 + n);
        }

        @Override
        public int height(int x, int z) {
            var t = tile(x, z);
            return t.heightmap[Math.floorMod(z, t.height)][Math.floorMod(x, t.width)];
        }

        @Override
        public int surface(int x, int z) {
            var t = tile(x, z);
            return t.water == null ? DRY : t.water[Math.floorMod(z, t.height)][Math.floorMod(x, t.width)];
        }

        @Override
        public boolean ice(int x, int z) {
            var t = tile(x, z);
            return SpringPlace.ice(t.biomeIds[Math.floorMod(z, t.height)][Math.floorMod(x, t.width)]);
        }
    };

    /** The middle block (row or column) of a pixel (row or column) of the square {@code c}, {@code scale} blocks wide. */
    static int block(int c, int pixel, int scale) {
        return Math.toIntExact(((long) c * CELL + pixel) * scale + scale / 2);
    }

    /** The column near block (x, z) a pool lies best in, the lowest that fits, or null. {@code m}: metres a block. */
    static Column column(int x, int z, double m, Blocks g) {
        int r = Math.max(1, (int) (FROM_PIXEL / m)), pool = pool(m), d = Math.max(pool, (int) Math.round(SLOPE_M / m));
        Column best = null;
        long near = 0;
        for (int b = z - r; b <= z + r; b++)
            for (int a = x - r; a <= x + r; a++) {
                long way = (long) (a - x) * (a - x) + (long) (b - z) * (b - z);
                if (way > (long) r * r) continue;
                int h = g.height(a, b);
                if (h < OVER_SEA || best != null && (h > best.height || h == best.height && way >= near)) continue;
                if (!fits(a, b, h, pool, d, m, g)) continue;
                best = new Column(a, b, h, pool);
                near = way;
            }
        return best;
    }

    private static boolean fits(int x, int z, int h, int pool, int d, double m, Blocks g) {
        double e = (g.height(x + d, z) - g.height(x - d, z)) / (2 * d * m), s = (g.height(x, z + d) - g.height(x, z - d)) / (2 * d * m);
        if (e * e + s * s > SLOPE * SLOPE) return false;
        for (int b = z - pool - 2; b <= z + pool + 2; b++)
            for (int a = x - pool - 2; a <= x + pool + 2; a++) {
                if (g.water(a, b) || g.height(a, b) < 0 || g.ice(a, b)) return false;
                if (Math.abs(a - x) <= pool && Math.abs(b - z) <= pool && Math.abs(g.height(a, b) - h) > Math.max(1, m)) return false;
            }
        // the four columns above miss what lies between them: the plane through all of that ground is no steeper either
        double u = 0, v = 0, n = 0;
        for (int b = -d; b <= d; b++)
            for (int a = -d; a <= d; a++) {
                int k = g.height(x + a, z + b);
                u += a * k;
                v += b * k;
                n += a * a;
            }
        return u * u + v * v <= SLOPE * SLOPE * (n * m) * (n * m);
    }
}
