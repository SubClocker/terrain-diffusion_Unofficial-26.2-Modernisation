package com.github.xandergos.terraindiffusionmc.client.shader.waves;

import java.util.HashMap;
import java.util.Map;

/**
 * The sea state per cell of the AIR page (64 blocks at scale 8), remembered from page to page so the sea grows with
 * the wind's duration, and keeps its waves as swell when the wind drops or turns. Pure Java.
 *
 * <p>The server sends the fetch-limited wind sea for the wind now (SPM 1984 fetch law; {@code WAVE_HS}/{@code WAVE_TP}). Here, in
 * model time ({@code dτ} = 72 x the clock's seconds, the weather's time lapse):
 * <ul>
 *   <li>a wind sea grows towards that target along the SPM duration law (equivalent-duration method), never past
 *       it;</li>
 *   <li>the wind sea's mean direction relaxes towards the wind's, slowly for a mature sea and quickly for a young one:
 *       {@code dθ/dτ = −b ωp (U/cp)² sin Δθ}, b = 2.6e-5 (after Hasselmann et al. 1980; their constant is uncertain
 *       by a factor of about 2). A 12 s sea under 15 m/s turns with an e-folding time of about 33 model hours, a 4 s
 *       sea under 10 m/s in about 3;</li>
 *   <li>when the wind turns faster than that and stands more than 30° off the wind sea, the wind sea becomes swell
 *       and a new one grows from calm; when the wind drops (the target is lower), only the energy above the new
 *       target becomes swell (the long, free waves), the rest stays wind sea at the target's period;</li>
 *   <li>swell loses energy as it leaves the area at its group velocity: {@code dE/dτ = -E cg/L}, L the size of the
 *       water body (300 km sea, 3 km lake). Dissipation of swell is much weaker (Ardhuin et al. 2009) and is left
 *       out;</li>
 *   <li>swell from distant storms ({@link FarSwell}) comes in over the open sea from its own direction: land in the
 *       page stands in its way, so there is little of it behind headlands and islands and in bays. The waves spread
 *       some 15 degrees about their direction, so the lee fills in again further off ({@link #lee}).</li>
 * </ul>
 * A cell seen for the first time starts at its fetch-limited sea (as if the wind had blown for long enough).
 *
 * <p>Output texels (RGBA32F, the page's width x 3 times its height): block 0 Hs and Tp of the wind sea, U10 (x east,
 * z south); block 1 Hs and Tp of the swell, the wind sea's direction (unit vector); block 2 the swell's direction,
 * the kind of water (1 sea, 0.5 lake, 0.25 river, 0 none) and the cell's mean water depth (m, over its water
 * columns; 0 unknown or none). Cells without water take the wind sea and swell of their highest neighbour (not its
 * depth): the texture is filtered linearly, and a land cell's zero would halve the waves a cell out from every coast.
 */
public final class SeaStateMemory {
    /** Model seconds per game tick (ColumnGrid.TAU_PER_TICK: the weather runs 72 x the clock). */
    public static final double TAU_PER_TICK = 72.0 / 20.0;
    private static final double TURN_RAD = Math.toRadians(30);
    /** Directional relaxation constant (Hasselmann et al. 1980). */
    static final double RELAX_B = 2.6e-5;

    /** One cell: wind sea and swell, each Hs (m), Tp (s) and direction (rad, the way the waves go). */
    static final class Cell {
        double hsWs, tpWs, dirWs, hsSw, tpSw, dirSw;
        /** The swell with the distant storms' (what is shown). */
        double hsAll, tpAll, dirAll;
    }

    private FarSwell.Swell far = FarSwell.Swell.NONE;

    /** The swell of distant storms out at sea, from the next step on. */
    public void setFar(FarSwell.Swell s) {
        far = s;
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
     * @param zg           ground height (m above sea level) per cell, may be null (the depth below sea level for an
     *                     older server without {@code depth})
     * @param depth        mean water depth over the cell's water (m), may be null
     * @param way          the way the server's wind sea goes (degrees from east towards south; NaN or null: the wind's), which
     *                     along a coast is a slant towards the shore
     */
    public float[] step(long gameTick, int ox, int oz, int cell, int nx, int nz, float[] u10, float[] v10,
                        float[] hsT, float[] tpT, float[] kind, float[] zg, float[] depth, float[] way) {
        double dTau = lastTick == Long.MIN_VALUE ? 0 : Math.max(0, Math.min(2000, gameTick - lastTick)) * TAU_PER_TICK;
        lastTick = gameTick;
        int n = nx * nz;
        float[] out = new float[n * 4 * 3];
        Map<Long, Cell> next = new HashMap<>(n * 2);
        int cx0 = Math.floorDiv(ox, cell), cz0 = Math.floorDiv(oz, cell);
        float[] lee = far.hs() > 0 && kind != null ? lee(kind, nx, nz, far.dir()) : null;
        for (int j = 0; j < nz; j++) {
            for (int i = 0; i < nx; i++) {
                int k = i + j * nx;
                double u = nan0(u10[k]), v = nan0(v10[k]);
                double speed = Math.hypot(u, v), dirW = way != null && Float.isFinite(way[k]) ? Math.toRadians(way[k]) : Math.atan2(v, u);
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
                c.hsAll = c.hsSw;
                c.tpAll = c.tpSw;
                c.dirAll = c.dirSw;
                if (lee != null && kd == 1) {
                    double h = far.hs() * lee[k];
                    if (h > c.hsSw) {
                        c.tpAll = far.tp();
                        c.dirAll = far.dir();
                    }
                    c.hsAll = Math.hypot(c.hsSw, h);
                }
                out[k * 4] = (float) c.hsWs;
                out[k * 4 + 1] = (float) c.tpWs;
                out[k * 4 + 2] = (float) u;
                out[k * 4 + 3] = (float) v;
                int b1 = (n + k) * 4, b2 = (2 * n + k) * 4;
                out[b1] = (float) c.hsAll;
                out[b1 + 1] = (float) c.tpAll;
                out[b1 + 2] = (float) Math.cos(c.dirWs);
                out[b1 + 3] = (float) Math.sin(c.dirWs);
                out[b2] = (float) Math.cos(c.dirAll);
                out[b2 + 1] = (float) Math.sin(c.dirAll);
                out[b2 + 2] = kd == 1 ? 1f : kd == 2 ? 0.5f : kd == 3 ? 0.25f : 0f;
                float dm = depth != null && Float.isFinite(depth[k]) ? depth[k]
                        : zg == null || !Float.isFinite(zg[k]) || kd == 0 ? 0f : (float) Math.max(0, -zg[k]);
                out[b2 + 3] = Math.max(0f, dm);
            }
        }
        cells.clear();
        cells.putAll(next);
        fillCalm(out, nx, nz);
        return out;
    }

    /** Old step signature (no depth field). */
    public float[] step(long gameTick, int ox, int oz, int cell, int nx, int nz, float[] u10, float[] v10,
                        float[] hsT, float[] tpT, float[] kind, float[] zg) {
        return step(gameTick, ox, oz, cell, nx, nz, u10, v10, hsT, tpT, kind, zg, null, null);
    }

    /**
     * Cells without water (kind 0) take the whole wind sea and swell (Hs, Tp, direction) of their wavy neighbour with
     * the highest waves; water cells without waves take only its period and direction. The texture is filtered
     * linearly: a land cell's Hs of 0 would halve the waves up to a cell (240 m) off every coast, exactly where the
     * player usually looks, and a calm cell's period of 0 would shorten the waves next to it rather than only lower
     * them. Only water pixels draw waves, and the pixel's own depth takes care of shoaling and breaking at the shore.
     * Depth and kind are left as they are.
     */
    static void fillCalm(float[] out, int nx, int nz) {
        int n = nx * nz;
        float[] src = out.clone();
        for (int j = 0; j < nz; j++) {
            for (int i = 0; i < nx; i++) {
                int k = i + j * nx;
                int b1 = (n + k) * 4, b2 = (2 * n + k) * 4;
                boolean land = src[b2 + 2] <= 0f;
                boolean ws = src[k * 4] <= 0f, sw = src[b1] <= 0f;
                if (!land && !ws && !sw) continue;
                float bestWs = 0f, bestSw = 0f;
                for (int dj = -1; dj <= 1; dj++) {
                    for (int di = -1; di <= 1; di++) {
                        int a = i + di, b = j + dj;
                        if ((di | dj) == 0 || a < 0 || b < 0 || a >= nx || b >= nz) continue;
                        int q = a + b * nx;
                        if (src[(2 * n + q) * 4 + 2] <= 0f) continue;   // only water cells give
                        if ((land || ws) && src[q * 4] > bestWs) {
                            bestWs = src[q * 4];
                            if (land) out[k * 4] = src[q * 4];
                            out[k * 4 + 1] = src[q * 4 + 1];
                            out[b1 + 2] = src[(n + q) * 4 + 2];
                            out[b1 + 3] = src[(n + q) * 4 + 3];
                        }
                        if ((land || sw) && src[(n + q) * 4] > bestSw) {
                            bestSw = src[(n + q) * 4];
                            if (land) out[b1] = src[(n + q) * 4];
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
        return c == null ? null : new double[]{c.hsWs, c.tpWs, c.dirWs, c.hsAll, c.tpAll, c.dirAll};
    }

    /** The longest peak wavelength (m) of any sea or swell in the memory higher than 2 cm (0 if none). */
    public double longestPeakM() {
        double best = 0;
        for (Cell c : cells.values()) {
            if (c.hsWs > 0.02) best = Math.max(best, SeaSpectrum.G * c.tpWs * c.tpWs / (2 * Math.PI));
            if (c.hsAll > 0.02) best = Math.max(best, SeaSpectrum.G * c.tpAll * c.tpAll / (2 * Math.PI));
        }
        return best;
    }

    /**
     * The share of the height of a swell towards {@code dir} that comes to each cell past the page's land: seven
     * directions within 45 degrees, each carried from cell to cell over the water (one pass a direction), added by the
     * energy a swell has in them ({@code cos^2s}, s = 25; Goda 2010).
     */
    static float[] lee(float[] kind, int nx, int nz, double dir) {
        float[] sum = new float[nx * nz], t = new float[nx * nz];
        double all = 0;
        for (int a = -3; a <= 3; a++) {
            double off = a * Math.toRadians(12), w = Math.pow(Math.cos(off / 2), 50);
            double cx = Math.cos(dir + off), cz = Math.sin(dir + off), ax = Math.abs(cx), az = Math.abs(cz);
            all += w;
            boolean alongX = ax >= az;
            double slope = alongX ? az / ax : ax / az;   // cells sideways for one along
            int si = cx >= 0 ? -1 : 1, sj = cz >= 0 ? -1 : 1;   // the way the waves come from
            int outer = alongX ? nx : nz, inner = alongX ? nz : nx;
            for (int p = 0; p < outer; p++) {
                int q0 = (alongX ? cx : cz) >= 0 ? p : outer - 1 - p;
                for (int q = 0; q < inner; q++) {
                    int i = alongX ? q0 : q, j = alongX ? q : q0, k = j * nx + i;
                    float from;
                    int bi = i + (alongX ? si : 0), bj = j + (alongX ? 0 : sj);
                    if (bi < 0 || bj < 0 || bi >= nx || bj >= nz) {
                        from = 1f;
                    } else {
                        int ci = bi + (alongX ? 0 : si), cj = bj + (alongX ? sj : 0);
                        float near = t[bj * nx + bi], side = ci < 0 || cj < 0 || ci >= nx || cj >= nz ? 1f : t[cj * nx + ci];
                        from = (float) (near + (side - near) * slope);
                    }
                    t[k] = Math.round(kind[k]) == 1 ? from : 0f;
                    sum[k] += (float) (w * from);
                }
            }
        }
        for (int k = 0; k < sum.length; k++) sum[k] = (float) Math.sqrt(sum[k] / all);
        return sum;
    }

    /** Fetch (m) a kind of water gives when the server sends none (ClientWeather.seaAt). */
    static double fetchOf(int kind) {
        return kind == 1 ? com.github.xandergos.terraindiffusionmc.weather.core.TerrainIndices.OPEN_SEA_M : kind == 2 ? 5_000 : kind == 3 ? 200 : 0;
    }

    /** Size of the water body swell leaves at its group velocity (m). */
    static double basinOf(double fetch) {
        return fetch >= 100_000 ? 300_000 : Math.max(fetch * 0.6, 200);
    }

    static void evolve(Cell c, double u, double dirW, double hsT, double tpT, double fetch, double dTau) {
        if (c.hsWs > 1e-3 && c.tpWs > 0.05) {
            double d = angle(c.dirWs, dirW);
            if (Math.abs(d) > TURN_RAD) {
                // the wind turned faster than the sea can follow: the old sea is no longer driven
                toSwell(c, c.hsWs, c.tpWs, c.dirWs);
                c.hsWs = 0;
                c.tpWs = 0;
                c.dirWs = dirW;
            } else {
                // the sea's direction relaxes towards the wind: tan(Δ/2) decays as exp(-b wp (U/cp)^2 τ)
                double wp = 2 * Math.PI / c.tpWs, cp = SeaSpectrum.G / wp, r = u / cp;
                double rate = RELAX_B * wp * r * r;
                double half = Math.atan(Math.tan(0.5 * d) * Math.exp(-rate * dTau));
                c.dirWs = dirW - 2 * half;
            }
        } else {
            c.dirWs = dirW;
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
        if (c.hsWs <= 1e-3) c.dirWs = dirW;
        // swell leaves the area
        if (c.hsSw > 0) {
            double cg = SeaSpectrum.G * c.tpSw / (4 * Math.PI);
            double e = c.hsSw * c.hsSw * Math.exp(-dTau * cg / basinOf(fetch));
            c.hsSw = e < 1e-6 ? 0 : Math.sqrt(e);
        }
    }

    /**
     * Adds a wave field (Hs, Tp, direction) to the swell: the energies add; the period and direction are the more
     * energetic field's (an energy-weighted mean period would turn a 12 s and a 4 s swell into one 8 s swell that
     * neither is).
     */
    static void toSwell(Cell c, double hs, double tp, double dir) {
        double e1 = c.hsSw * c.hsSw, e2 = hs * hs, e = e1 + e2;
        if (e <= 0) return;
        if (e2 > e1) {
            c.tpSw = tp;
            c.dirSw = dir;
        }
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
