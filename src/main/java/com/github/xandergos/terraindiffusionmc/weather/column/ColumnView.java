package com.github.xandergos.terraindiffusionmc.weather.column;

import java.util.Map;

/**
 * An immutable publication of the S1 column (one per engine step): per world-anchored tile of {@link #TILE}² cells of
 * {@link #CELL_M}, the fields below (float, Grid order i + j·TILE). Sampling interpolates bilinearly between cell
 * centres and answers only where all four surrounding cells are ready, so there are no 3 km seams and no half-spun
 * cells. Any thread; never blocks; allocation-free.
 */
public final class ColumnView {
    public static final double CELL_M = 3000.0;
    public static final int TILE = 16;
    public static final double TILE_M = CELL_M * TILE;

    // published fields (heights in m above the cell's ground unless the name says a.s.l.)
    public static final int T2 = 0, Q2 = 1, TSKIN = 2, SENS = 3, LAT = 4, USTAR = 5, BL = 6, H_RES = 7, SURF_INV = 8,
            INV_DTHETA = 9, LCL = 10, FOG = 11, FOG_TOP = 12, GROUND = 13, TREF = 14, ZTROP = 15, DAY = 16,
            // state (for /td-weather sounding and the harness)
            THM = 17, QM = 18, HS = 19, QDEF = 20, QS = 21, THRES = 22, QRES = 23, TS = 24, TD = 25, OFF = 26,
            GAMMA = 27, RH_FT = 28, RH_AIR = 29, RNET = 30, GFLUX = 31, SW = 32, LW = 33, VALID = 34, TPI = 35, SEA = 36,
            WIND = 37, LOW = 38, MID = 39, HIGH = 40, RAIN = 41, PHI = 42,
            // the residual layer's stratification (K/m) and the night layer's well-mixed cooling (K, fog)
            G_RES = 43, DMIX = 44;
    public static final int FIELDS = 45;

    /** Tile key of tile indices (tx, tz). */
    public static long key(long tx, long tz) { return (tx << 32) ^ (tz & 0xffffffffL); }

    private final Map<Long, float[][]> tiles;
    private final long generation;
    private final double tau;
    private final long clock;

    public ColumnView(Map<Long, float[][]> tiles, long generation, double tau, long clock) {
        this.tiles = tiles;
        this.generation = generation;
        this.tau = tau;
        this.clock = clock;
    }

    public long generation() { return generation; }
    public double tau() { return tau; }
    public long clock() { return clock; }
    public int tileCount() { return tiles.size(); }

    /** The fields of the cell holding world metres (x, z), null if not ready. */
    public float[][] tileAt(double xM, double zM) {
        return tiles.get(key((long) Math.floor(xM / TILE_M), (long) Math.floor(zM / TILE_M)));
    }

    /** Field f of global cell (ci, cj); NaN if not ready. */
    public float cell(long ci, long cj, int f) {
        float[][] t = tiles.get(key(Math.floorDiv(ci, TILE), Math.floorDiv(cj, TILE)));
        if (t == null) return Float.NaN;
        int k = (int) Math.floorMod(ci, TILE) + (int) Math.floorMod(cj, TILE) * TILE;
        return t[VALID][k] > 0 ? t[f][k] : Float.NaN;
    }

    /** Whether the four cells around (x, z) are ready. */
    public boolean covers(double xM, double zM) {
        double fx = xM / CELL_M - 0.5, fz = zM / CELL_M - 0.5;
        long i0 = (long) Math.floor(fx), j0 = (long) Math.floor(fz);
        return ready(i0, j0) && ready(i0 + 1, j0) && ready(i0, j0 + 1) && ready(i0 + 1, j0 + 1);
    }

    private boolean ready(long ci, long cj) {
        float[][] t = tiles.get(key(Math.floorDiv(ci, TILE), Math.floorDiv(cj, TILE)));
        return t != null && t[VALID][(int) Math.floorMod(ci, TILE) + (int) Math.floorMod(cj, TILE) * TILE] > 0;
    }

    /**
     * Bilinear value of field f at world metres (x, z); NaN where not covered. Fog and inversion fields interpolate like
     * the rest (their thresholds are applied by the readers).
     */
    public float sample(double xM, double zM, int f) {
        double fx = xM / CELL_M - 0.5, fz = zM / CELL_M - 0.5;
        long i0 = (long) Math.floor(fx), j0 = (long) Math.floor(fz);
        double ax = fx - i0, az = fz - j0;
        float a = cell(i0, j0, f), b = cell(i0 + 1, j0, f), c = cell(i0, j0 + 1, f), d = cell(i0 + 1, j0 + 1, f);
        if (Float.isNaN(a) || Float.isNaN(b) || Float.isNaN(c) || Float.isNaN(d)) return Float.NaN;
        double top = a + ax * (b - a), bot = c + ax * (d - c);
        return (float) (top + az * (bot - top));
    }

    /** All fields of the cell nearest (x, z) into out (length FIELDS); false if not ready. */
    public boolean nearest(double xM, double zM, float[] out) {
        long ci = (long) Math.floor(xM / CELL_M), cj = (long) Math.floor(zM / CELL_M);
        float[][] t = tiles.get(key(Math.floorDiv(ci, TILE), Math.floorDiv(cj, TILE)));
        if (t == null) return false;
        int k = (int) Math.floorMod(ci, TILE) + (int) Math.floorMod(cj, TILE) * TILE;
        if (!(t[VALID][k] > 0)) return false;
        for (int f = 0; f < FIELDS; f++) out[f] = t[f][k];
        return true;
    }
}
