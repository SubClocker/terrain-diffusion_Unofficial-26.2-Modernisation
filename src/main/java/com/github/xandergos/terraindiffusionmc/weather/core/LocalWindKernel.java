package com.github.xandergos.terraindiffusionmc.weather.core;

/**
 * The block-scale ring scan over NATURAL terrain (FINAL_ATMOSPHERE §3.2 items 4-5, §3.3): upwind horizon, Jackson-Hunt
 * speed-up from the block part, shelter, valley axis, block TPI, canopy top. Scales ≥ 8 blocks only; walls, roofs and
 * buildings are the sibling's (test W5). Pure; the Minecraft side ({@code LocalWind}, WP1) supplies the heights.
 * Owner WP1: signatures frozen in B0, bodies are WP1's.
 *
 * <p>What it fills in {@link PointTerrain}:
 * <ul>
 *   <li>{@code horizonDeg}: the steepest rise of the natural ground seen from the wind height (10 m above the ground, or
 *   the point if higher) in the 8 compass directions N, NE, E, SE, S, SW, W, NW (N = −z), out to ~2 km.</li>
 *   <li>{@code upwindHorizonDeg}, {@code ringShelter}: the cos⁴-weighted horizon over the sector the wind comes from, and
 *   {@code max(0.2, 1 − 0.8·smoothstep(5°, 35°, β_up))}.</li>
 *   <li>{@code ringSpeedUpDS}: Jackson-Hunt {@code min(0.8, B·H/L)·exp(−z/(0.5·L))} from the along-wind profile of the
 *   ground around the point (B 2.0 for a ridge across the wind, 1.6 for a hill); the Froude and high-crest limits are
 *   {@link AirModel}'s, which knows the flow.</li>
 *   <li>{@code channelAxisX/Z}, {@code channelWeight}: the direction open at both ends with closed sides (a valley or
 *   canyon), and how much it is one.</li>
 *   <li>{@code tpiBlockM}: height of the ground above the mean of the rings (m).</li>
 * </ul>
 */
public final class LocalWindKernel {
    private LocalWindKernel() {}

    /** Natural ground of block columns: the tile heightmap, else MOTION_BLOCKING_NO_LEAVES (then {@link #natural()} false). */
    public interface Heights {
        /** Block y of the natural ground surface of column (bx, bz); NaN where unknown. */
        float groundY(int bx, int bz);

        /** True when the heights are natural terrain (tile heightmap), false for the live-heightmap fallback. */
        boolean natural();

        /** Block y of the canopy top over column (bx, bz); NaN where there is no canopy or it is unknown. */
        default float canopyTopY(int bx, int bz) { return Float.NaN; }
    }

    /** Ring radii in blocks: 8 blocks and more (the atmosphere's part of the shelter split, §3.3). */
    static final int[] RINGS = {8, 12, 16, 24, 32, 48, 64, 96, 128, 192, 256, 384, 512};
    /** Rings always scanned (out to 48 blocks), and the farthest ring distance in metres beyond that. */
    static final int MIN_RINGS = 6;
    static final double MAX_RING_M = 2000.0;
    /** Directions of the scan (every 22.5°, k = 0 toward +x, increasing toward +z). */
    public static final int DIRS = 16;
    /** Height of the open-air wind above the natural ground (m). */
    public static final double Z_WIND_M = 10.0;
    /** Jackson-Hunt: largest ΔS (separation saturates it), B for 2-D ridges and 3-D hills. */
    public static final double DS_MAX = 0.8, B_RIDGE = 2.0, B_HILL = 1.6;
    /** Shelter: floor and the horizon angles over which it falls (degrees). */
    public static final double SHELTER_FLOOR = 0.2, SHELTER_A0 = 5.0, SHELTER_A1 = 35.0;

    static final double[] COS = new double[DIRS], SIN = new double[DIRS];

    static {
        for (int k = 0; k < DIRS; k++) {
            COS[k] = Math.cos(2 * Math.PI * k / DIRS);
            SIN[k] = Math.sin(2 * Math.PI * k / DIRS);
        }
    }

    private static final class Scratch {
        final float[][] h = new float[DIRS][RINGS.length];
        final double[] horizon = new double[DIRS];
        final double[] dropAlong = new double[RINGS.length];
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    /** Number of rings scanned at this many metres per block. */
    static int ringCount(double mpb) {
        int n = MIN_RINGS;
        while (n < RINGS.length && RINGS[n] * mpb <= MAX_RING_M) n++;
        return n;
    }

    /**
     * Scans the rings around block position (bx, by, bz) for the open-air wind (windU, windV) and fills {@code out}
     * ({@code out.valid} false when too few heights are known).
     */
    public static void scan(Heights h, double bx, double by, double bz, float windU, float windV, double mpb, int seaLevelY,
                            PointTerrain out) {
        Scratch s = SCRATCH.get();
        int nr = ringCount(mpb);
        int ix = (int) Math.floor(bx), iz = (int) Math.floor(bz);
        float g0 = h.groundY(ix, iz);
        int known = 0;
        for (int k = 0; k < DIRS; k++) {
            for (int i = 0; i < nr; i++) {
                int d = RINGS[i];
                float y = h.groundY((int) Math.floor(bx + COS[k] * d), (int) Math.floor(bz + SIN[k] * d));
                s.h[k][i] = y;
                if (!Float.isNaN(y)) known++;
            }
        }
        if (Float.isNaN(g0)) {   // the point's own column unknown: the mean of the nearest ring
            double sum = 0;
            int n = 0;
            for (int k = 0; k < DIRS; k++) if (!Float.isNaN(s.h[k][0])) { sum += s.h[k][0]; n++; }
            g0 = n >= DIRS / 2 ? (float) (sum / n) : Float.NaN;
        }
        if (Float.isNaN(g0) || known < DIRS * nr / 2) {
            invalid(out);
            return;
        }
        out.valid = true;
        out.naturalSource = h.natural();
        out.groundY = g0;
        out.groundAslM = (g0 - seaLevelY) * mpb;
        out.aboveGroundM = (float) ((by - g0) * mpb);
        double zAboveM = Math.max(0, (by - g0) * mpb);
        double zWindM = Math.max(Z_WIND_M, zAboveM);
        double yEye = g0 + zWindM / mpb;

        // horizons (degrees) per direction
        for (int k = 0; k < DIRS; k++) {
            double best = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < nr; i++) {
                float y = s.h[k][i];
                if (Float.isNaN(y)) continue;
                best = Math.max(best, Math.atan2(y - yEye, RINGS[i]));
            }
            s.horizon[k] = best == Double.NEGATIVE_INFINITY ? 0 : Math.toDegrees(best);
        }
        for (int i = 0; i < 8; i++) out.horizonDeg[i] = (float) s.horizon[(12 + 2 * i) % DIRS];   // N, NE, ..., NW

        // shelter from what lies upwind
        double speed = Math.hypot(windU, windV);
        double to = speed > 1e-3 ? Math.atan2(windV, windU) : Double.NaN;
        double up = Double.isNaN(to) ? meanHorizon(s.horizon) : sectorHorizon(s.horizon, to + Math.PI);
        out.upwindHorizonDeg = (float) up;
        out.ringShelter = (float) shelter(up);

        // a valley or canyon: the axis open at both ends, closed on both sides
        int bestK = 0;
        double bestScore = 0;
        for (int k = 0; k < DIRS / 2; k++) {
            double line = openness(s.horizon[k]) * openness(s.horizon[k + DIRS / 2]);
            int p = (k + DIRS / 4) % (DIRS / 2);
            double cross = openness(s.horizon[p]) * openness(s.horizon[p + DIRS / 2]);
            double score = line * (1 - cross);
            if (score > bestScore) { bestScore = score; bestK = k; }
        }
        double side = 0.5 * (Math.max(0, s.horizon[(bestK + DIRS / 4) % DIRS]) + Math.max(0, s.horizon[(bestK + 3 * DIRS / 4) % DIRS]));
        out.channelAxisX = (float) COS[bestK];
        out.channelAxisZ = (float) SIN[bestK];
        out.channelWeight = (float) (bestScore * smoothstep(8.0, 25.0, side));

        // the ground around: block TPI and the Jackson-Hunt speed-up from the along-wind profile
        double ringMeanSum = 0;
        int ringMeanN = 0;
        int kTo = Double.isNaN(to) ? -1 : Math.floorMod((int) Math.round(to / (2 * Math.PI / DIRS)), DIRS);
        double hAlong = 0, hCross = 0, lAlong = Double.NaN;
        double prevD = 0, prevDrop = 0;
        double[] dropAlong = s.dropAlong;
        for (int i = 0; i < nr; i++) {
            double sAll = 0, sA = 0, sC = 0;
            int nAll = 0, nA = 0, nC = 0;
            for (int k = 0; k < DIRS; k++) {
                float y = s.h[k][i];
                if (Float.isNaN(y)) continue;
                sAll += y;
                nAll++;
                if (kTo < 0) { sA += y; nA++; sC += y; nC++; continue; }
                int rel = Math.floorMod(k - kTo, DIRS);
                if (rel <= 1 || rel >= DIRS - 1 || Math.abs(rel - DIRS / 2) <= 1) { sA += y; nA++; }
                else if (Math.abs(rel - DIRS / 4) <= 1 || Math.abs(rel - 3 * DIRS / 4) <= 1) { sC += y; nC++; }
            }
            if (nAll > 0) { ringMeanSum += sAll / nAll; ringMeanN++; }
            dropAlong[i] = nA > 0 ? g0 - sA / nA : Double.NaN;
            if (nA > 0) hAlong = Math.max(hAlong, dropAlong[i]);
            if (nC > 0) hCross = Math.max(hCross, g0 - sC / nC);
        }
        out.tpiBlockM = ringMeanN > 0 ? (float) ((g0 - ringMeanSum / ringMeanN) * mpb) : 0f;
        double ds = 0;
        if (hAlong * mpb >= 2.0) {
            for (int i = 0; i < nr; i++) {
                double drop = dropAlong[i];
                if (Double.isNaN(drop)) continue;
                if (drop >= 0.5 * hAlong) {
                    double f = drop > prevDrop ? (0.5 * hAlong - prevDrop) / (drop - prevDrop) : 1.0;
                    lAlong = prevD + f * (RINGS[i] - prevD);
                    break;
                }
                prevD = RINGS[i];
                prevDrop = drop;
            }
            if (!Double.isNaN(lAlong) && lAlong > 0) {
                double ridge = clamp01(1 - Math.max(0, hCross) / hAlong);   // 1: a ridge across the wind (2-D)
                double b = B_HILL + (B_RIDGE - B_HILL) * ridge;
                double lM = lAlong * mpb;
                ds = Math.min(DS_MAX, b * hAlong / lAlong) * Math.exp(-zWindM / (0.5 * lM));
            }
        }
        out.ringSpeedUpDS = (float) ds;

        // canopy over the point and the nearest ring (trees, natural): its top if most of them carry one
        double cSum = 0;
        int cN = 0;
        float cp = h.canopyTopY(ix, iz);
        if (!Float.isNaN(cp)) { cSum += cp; cN++; }
        for (int k = 0; k < DIRS; k += 2) {
            float c = h.canopyTopY((int) Math.floor(bx + COS[k] * RINGS[0]), (int) Math.floor(bz + SIN[k] * RINGS[0]));
            if (!Float.isNaN(c)) { cSum += c; cN++; }
        }
        out.canopyTopY = cN >= 5 ? (float) (cSum / cN) : Float.NaN;
    }

    /** Shelter factor from the upwind horizon angle (degrees). */
    public static double shelter(double upwindHorizonDeg) {
        return Math.max(SHELTER_FLOOR, 1 - (1 - SHELTER_FLOOR) * smoothstep(SHELTER_A0, SHELTER_A1, upwindHorizonDeg));
    }

    private static void invalid(PointTerrain out) {
        out.valid = false;
        out.naturalSource = false;
        out.groundY = Double.NaN;
        out.groundAslM = Double.NaN;
        out.aboveGroundM = 0;
        out.ringSpeedUpDS = 0;
        out.ringShelter = 1;
        out.upwindHorizonDeg = 0;
        out.channelAxisX = 1;
        out.channelAxisZ = 0;
        out.channelWeight = 0;
        out.tpiBlockM = 0;
        out.canopyTopY = Float.NaN;
        java.util.Arrays.fill(out.horizonDeg, 0f);
    }

    /** How open a direction is from its horizon angle (degrees): 1 flat or falling away, 0 walled off (≥ 34°). */
    private static double openness(double horizonDeg) {
        return clamp01(1 - Math.max(0, horizonDeg) / 34.4);
    }

    /** cos⁴-weighted mean horizon over the sector around direction {@code from} (radians; about ±45°). */
    private static double sectorHorizon(double[] horizon, double from) {
        double s = 0, w = 0;
        for (int k = 0; k < DIRS; k++) {
            double c = Math.max(0, Math.cos(2 * Math.PI * k / DIRS - from));
            double a = c * c * c * c;
            s += a * horizon[k];
            w += a;
        }
        return w > 0 ? s / w : 0;
    }

    private static double meanHorizon(double[] horizon) {
        double s = 0;
        for (double v : horizon) s += v;
        return s / horizon.length;
    }

    static double smoothstep(double a, double b, double x) {
        double t = clamp01((x - a) / (b - a));
        return t * t * (3 - 2 * t);
    }

    static double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }
}
