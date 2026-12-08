package com.github.xandergos.terraindiffusionmc.client.shader.waves;

import java.util.HashMap;
import java.util.Map;

/**
 * The sea state per cell of the AIR page (64 blocks at scale 8), remembered from page to page so the sea grows with
 * the wind's duration, and keeps its waves as swell when the wind drops or turns. Pure Java.
 *
 * <p>The server sends the fetch-limited wind sea for the wind now (CEM; {@code WAVE_HS}/{@code WAVE_TP}). Here, in
 * model time ({@code dτ} = 72 x the clock's seconds, the weather's time lapse):
 * <ul>
 *   <li>a wind sea grows towards that target along the CEM duration law (equivalent-duration method), never past
 *       it;</li>
 *   <li>when the wind turns by more than 30° from the wind sea, or no longer outruns its peak waves
 *       ({@code U cos Δθ < 0.7 cp}, just past CEM's full development), the wind sea becomes swell and a new one grows from calm; when the wind drops
 *       (the target is lower), the energy above the target becomes swell;</li>
 *   <li>swell loses energy as it leaves the area at its group velocity: {@code dE/dτ = -E cg/L}, L the size of the
 *       water body (300 km sea, 3 km lake). Dissipation of swell is much weaker (Ardhuin et al. 2009) and is left
 *       out. Swell from distant storms is not modelled (only the memory of local wind seas).</li>
 * </ul>
 * A cell seen for the first time starts at its fetch-limited sea (as if the wind had blown for long enough).
 *
 * <p>Output texels (RGBA32F, the page's width x 3 times its height): block 0 Hs and Tp of the wind sea, U10 (x east,
 * z south); block 1 Hs and Tp of the swell, the wind sea's direction (unit vector); block 2 the swell's direction,
 * the kind of water (1 sea, 0.5 lake, 0.25 river, 0 none) and the cell's mean water depth (m, 0 unknown).
 */
public final class SeaStateMemory {
    /** Model seconds per game tick (ColumnGrid.TAU_PER_TICK: the weather runs 72 x the clock). */
    public static final double TAU_PER_TICK = 72.0 / 20.0;
    private static final double TURN_RAD = Math.toRadians(30);
    /**
     * A wind sea whose peak runs faster than U / OUTRUN is no longer driven: CEM's full development has wave age
     * cp/U = 1.29 (U/cp = 0.77), so the bound sits just past it (U/cp = 0.7), not at the textbook 0.83.
     */
    static final double OUTRUN = 0.7;

    /** One cell: wind sea and swell, each Hs (m), Tp (s) and direction (rad, the way the waves go). */
    static final class Cell {
        double hsWs, tpWs, dirWs, hsSw, tpSw, dirSw;
    }

    private final Map<Long, Cell> cells = new HashMap<>();
    private long lastTick = Long.MIN_VALUE;

    public void clear() {
        cells.clear();
        lastTick = Long.MIN_VALUE;
    }

    /**
     * Steps the memory to a new page and returns its texels.
     *
     * @param ox, oz       the page's north-west corner (blocks); {@code cell} its cell size (blocks); nx, nz its size
     * @param u10, v10     the wind at 10 m (m/s, x east, z south), per cell
     * @param hsT, tpT     the server's fetch-limited wind sea (null for an older server: the client's fetch rule)
     * @param kind         water kind per cell (0 none, 1 sea, 2 lake, 3 river), may be null
     * @param zg           ground height (m above sea level) per cell, may be null
     */
    public float[] step(long gameTick, int ox, int oz, int cell, int nx, int nz, float[] u10, float[] v10,
                        float[] hsT, float[] tpT, float[] kind, float[] zg) {
        double dTau = lastTick == Long.MIN_VALUE ? 0 : Math.max(0, Math.min(2000, gameTick - lastTick)) * TAU_PER_TICK;
        lastTick = gameTick;
        int n = nx * nz;
        float[] out = new float[n * 4 * 3];
        Map<Long, Cell> next = new HashMap<>(n * 2);
        int cx0 = Math.floorDiv(ox, cell), cz0 = Math.floorDiv(oz, cell);
        for (int j = 0; j < nz; j++) {
            for (int i = 0; i < nx; i++) {
                int k = i + j * nx;
                double u = nan0(u10[k]), v = nan0(v10[k]);
                double speed = Math.hypot(u, v), dirW = Math.atan2(v, u);
                int kd = kind == null || Float.isNaN(kind[k]) ? 0 : Math.round(kind[k]);
                double fetch = fetchOf(kd);
                double hsTarget, tpTarget;
                if (hsT != null && tpT != null && Float.isFinite(hsT[k]) && Float.isFinite(tpT[k])) {
                    hsTarget = hsT[k];
                    tpTarget = tpT[k];
                } else {
                    double[] fl = SeaSpectrum.fetchLimited(speed, fetch);
                    hsTarget = fl[0];
                    tpTarget = fl[1];
                }
                long key = ((long) (cx0 + i) << 32) ^ ((cz0 + j) & 0xffffffffL);
                Cell c = cells.get(key);
                if (c == null) {
                    c = new Cell();
                    c.hsWs = hsTarget;
                    c.tpWs = tpTarget;
                    c.dirWs = dirW;
                } else if (dTau > 0) {
                    evolve(c, speed, dirW, hsTarget, tpTarget, fetch, dTau);
                }
                next.put(key, c);
                out[k * 4] = (float) c.hsWs;
                out[k * 4 + 1] = (float) c.tpWs;
                out[k * 4 + 2] = (float) u;
                out[k * 4 + 3] = (float) v;
                int b1 = (n + k) * 4, b2 = (2 * n + k) * 4;
                out[b1] = (float) c.hsSw;
                out[b1 + 1] = (float) c.tpSw;
                out[b1 + 2] = (float) Math.cos(c.dirWs);
                out[b1 + 3] = (float) Math.sin(c.dirWs);
                out[b2] = (float) Math.cos(c.dirSw);
                out[b2 + 1] = (float) Math.sin(c.dirSw);
                out[b2 + 2] = kd == 1 ? 1f : kd == 2 ? 0.5f : kd == 3 ? 0.25f : 0f;
                out[b2 + 3] = zg == null || !Float.isFinite(zg[k]) || kd == 0 ? 0f : (float) Math.max(0, -zg[k]);
            }
        }
        cells.clear();
        cells.putAll(next);
        fillCalm(out, nx, nz);
        return out;
    }

    /**
     * Gives cells without waves the period and direction of their wavy neighbours (the one with the highest waves):
     * the texture is filtered linearly, and a calm cell's period of 0 would shorten the waves next to it (a coast,
     * an island) rather than only lower them.
     */
    static void fillCalm(float[] out, int nx, int nz) {
        int n = nx * nz;
        float[] src = out.clone();
        for (int j = 0; j < nz; j++) {
            for (int i = 0; i < nx; i++) {
                int k = i + j * nx;
                int b1 = (n + k) * 4, b2 = (2 * n + k) * 4;
                boolean ws = src[k * 4] <= 0f, sw = src[b1] <= 0f;
                if (!ws && !sw) continue;
                float bestWs = 0f, bestSw = 0f;
                for (int dj = -1; dj <= 1; dj++) {
                    for (int di = -1; di <= 1; di++) {
                        int a = i + di, b = j + dj;
                        if ((di | dj) == 0 || a < 0 || b < 0 || a >= nx || b >= nz) continue;
                        int q = a + b * nx;
                        if (ws && src[q * 4] > bestWs) {
                            bestWs = src[q * 4];
                            out[k * 4 + 1] = src[q * 4 + 1];
                            out[b1 + 2] = src[(n + q) * 4 + 2];
                            out[b1 + 3] = src[(n + q) * 4 + 3];
                        }
                        if (sw && src[(n + q) * 4] > bestSw) {
                            bestSw = src[(n + q) * 4];
                            out[b1 + 1] = src[(n + q) * 4 + 1];
                            out[b2] = src[(2 * n + q) * 4];
                            out[b2 + 1] = src[(2 * n + q) * 4 + 1];
                        }
                    }
                }
            }
        }
    }

    /** The cell's {Hs, Tp, dir} of wind sea and swell at block (x, z), or null if not in the memory. */
    public double[] at(double x, double z, int cell) {
        long key = ((long) Math.floorDiv((int) Math.floor(x), cell) << 32) ^ (Math.floorDiv((int) Math.floor(z), cell) & 0xffffffffL);
        Cell c = cells.get(key);
        return c == null ? null : new double[]{c.hsWs, c.tpWs, c.dirWs, c.hsSw, c.tpSw, c.dirSw};
    }

    /** The longest peak wavelength (m) of any sea or swell in the memory higher than 2 cm (0 if none). */
    public double longestPeakM() {
        double best = 0;
        for (Cell c : cells.values()) {
            if (c.hsWs > 0.02) best = Math.max(best, SeaSpectrum.G * c.tpWs * c.tpWs / (2 * Math.PI));
            if (c.hsSw > 0.02) best = Math.max(best, SeaSpectrum.G * c.tpSw * c.tpSw / (2 * Math.PI));
        }
        return best;
    }

    /** Fetch (m) a kind of water gives when the server sends none (ClientWeather.seaAt). */
    static double fetchOf(int kind) {
        return kind == 1 ? 200_000 : kind == 2 ? 5_000 : kind == 3 ? 200 : 0;
    }

    /** Size of the water body swell leaves at its group velocity (m). */
    static double basinOf(double fetch) {
        return fetch >= 100_000 ? 300_000 : Math.max(fetch * 0.6, 200);
    }

    static void evolve(Cell c, double u, double dirW, double hsT, double tpT, double fetch, double dTau) {
        // the wind no longer drives this wind sea: it turned, or its peak waves outrun it
        if (c.hsWs > 1e-3) {
            double d = angle(c.dirWs, dirW);
            double cp = SeaSpectrum.G * c.tpWs / (2 * Math.PI);
            if (Math.abs(d) > TURN_RAD || u * Math.cos(d) < OUTRUN * cp) {
                toSwell(c, c.hsWs, c.tpWs, c.dirWs);
                c.hsWs = 0;
                c.tpWs = 0;
            }
        }
        // the wind dropped (or the fetch shrank): what it no longer supports is swell
        if (c.hsWs > hsT) {
            double eWs = c.hsWs * c.hsWs, eT = hsT * hsT;
            toSwell(c, Math.sqrt(eWs - eT), c.tpWs, c.dirWs);
            c.hsWs = hsT;
            c.tpWs = Math.min(c.tpWs, tpT);
        }
        double[] g = SeaSpectrum.grow(c.hsWs, c.tpWs, u, dTau, hsT, tpT);
        c.hsWs = g[0];
        c.tpWs = g[1];
        c.dirWs = dirW;
        // swell leaves the area
        if (c.hsSw > 0) {
            double cg = SeaSpectrum.G * c.tpSw / (4 * Math.PI);
            double e = c.hsSw * c.hsSw * Math.exp(-dTau * cg / basinOf(fetch));
            c.hsSw = e < 1e-6 ? 0 : Math.sqrt(e);
        }
    }

    /** Adds a wave field (Hs, Tp, direction) to the swell, energy-weighted. */
    static void toSwell(Cell c, double hs, double tp, double dir) {
        double e1 = c.hsSw * c.hsSw, e2 = hs * hs, e = e1 + e2;
        if (e <= 0) return;
        double x = e1 * Math.cos(c.dirSw) + e2 * Math.cos(dir), z = e1 * Math.sin(c.dirSw) + e2 * Math.sin(dir);
        c.tpSw = (e1 * c.tpSw + e2 * tp) / e;
        c.dirSw = Math.atan2(z, x);
        c.hsSw = Math.sqrt(e);
    }

    static double angle(double a, double b) {
        double d = b - a;
        return Math.atan2(Math.sin(d), Math.cos(d));
    }

    private static double nan0(float f) {
        return Float.isFinite(f) ? f : 0;
    }
}
