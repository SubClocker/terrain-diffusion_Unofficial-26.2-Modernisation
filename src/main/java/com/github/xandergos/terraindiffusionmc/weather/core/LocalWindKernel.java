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
 *   <li>{@code ringSpeedUpDS}, {@code hillM}: Jackson-Hunt {@code min(0.8, B·H/L)·exp(−z/(0.5·L))} from the along-wind
 *   profile of the ground around the point (B 2.0 for a ridge across the wind, 1.6 for a hill). H is the hill the point
 *   stands on: the drop of the ground along the wind, outward only while it keeps growing (it ends where the ground rises
 *   again), so slopes, hollows, lees and canyon floors get none; L is where half of H is reached. The Froude and
 *   high-crest limits are {@link AirModel}'s, which knows the flow.</li>
 *   <li>{@code channelAxisX/Z}, {@code channelWeight}: the direction open at both ends with closed sides (a valley or
 *   canyon), and how much it is one (the 8 axes blended by score).</li>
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

    /** Ring radii in blocks: 8 blocks and more (the atmosphere's part of the shelter split, §3.3); those past 512 only in a metre world. */
    static final int[] RINGS = {8, 12, 16, 24, 32, 48, 64, 96, 128, 192, 256, 384, 512, 768, 1024, 1536};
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
        final double[] dropCross = new double[RINGS.length];
        final double[] riseSide = new double[RINGS.length];
        final double[] weight = new double[RINGS.length];
        double hill;
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    /** Number of rings scanned at this many metres per block. */
    static int ringCount(double mpb) {
        int n = MIN_RINGS;
        while (n < RINGS.length && RINGS[n] * mpb <= MAX_RING_M) n++;
        return n;
    }

    /** The scale (blocks) over which ground rising again ends the hill along the wind (see {@code speedUp}). */
    static final double HILL_END_BLOCKS = 1.0;

    /**
     * Scans the rings around block position (bx, by, bz) for the open-air wind (windU, windV) and fills {@code out}
     * ({@code out.valid} false when too few heights are known).
     *
     * <p>Rings only partly known (the edge of the cached tiles, or of the loaded chunks in the fallback) count with
     * their known share, and every ring beyond with at most that share: the result fades as the known ground shrinks
     * instead of jumping when a far sample appears or vanishes.
     */
    public static void scan(Heights h, double bx, double by, double bz, float windU, float windV, double mpb, int seaLevelY,
                            PointTerrain out) {
        Scratch s = SCRATCH.get();
        int nr = ringCount(mpb);
        int ix = (int) Math.floor(bx), iz = (int) Math.floor(bz);
        float g0 = h.groundY(ix, iz);
        double[] wr = s.weight;
        double wPrev = 1;
        for (int i = 0; i < nr; i++) {
            int d = RINGS[i], known = 0;
            for (int k = 0; k < DIRS; k++) {
                float y = h.groundY((int) Math.floor(bx + COS[k] * d), (int) Math.floor(bz + SIN[k] * d));
                s.h[k][i] = y;
                if (!Float.isNaN(y)) known++;
            }
            wPrev = Math.min(wPrev, known / (double) DIRS);
            wr[i] = wPrev;
        }
        if (Float.isNaN(g0)) {   // the point's own column unknown: the mean of the nearest ring
            double sum = 0;
            int n = 0;
            for (int k = 0; k < DIRS; k++) if (!Float.isNaN(s.h[k][0])) { sum += s.h[k][0]; n++; }
            g0 = n >= DIRS / 2 ? (float) (sum / n) : Float.NaN;
        }
        if (Float.isNaN(g0) || wr[Math.min(MIN_RINGS, nr) - 1] < 0.5) {   // the near rings (≤ 48 blocks) mostly unknown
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
        // the reference ground for the angles and drops: the mean over 5 × 5 blocks, so one block step underfoot moves
        // the near horizons by a fraction of a block, not a whole one
        double gSum = 0;
        int gN = 0;
        for (int dz = -2; dz <= 2; dz += 2) {
            for (int dx = -2; dx <= 2; dx += 2) {
                float y = dx == 0 && dz == 0 ? g0 : h.groundY(ix + dx, iz + dz);
                if (!Float.isNaN(y)) { gSum += y; gN++; }
            }
        }
        float gRef = (float) (gSum / gN);
        double yEye = gRef + zWindM / mpb;

        // horizons (degrees) per direction: the steepest rise, each ring raising it by its known share
        for (int k = 0; k < DIRS; k++) {
            double best = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < nr; i++) {
                float y = s.h[k][i];
                if (Float.isNaN(y)) continue;
                double a = Math.atan2(y - yEye, RINGS[i]);
                if (best == Double.NEGATIVE_INFINITY) best = a;
                else if (a > best) best += wr[i] * (a - best);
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

        // a valley or canyon: the axis open at both ends, closed on both sides. The axes are blended by score (as
        // doubled angles, an axis having no sign), so the axis and its side horizon turn smoothly from block to block.
        double sx = 0, sz = 0, sw = 0, bestScore = 0;
        for (int k = 0; k < DIRS / 2; k++) {
            double line = openness(s.horizon[k]) * openness(s.horizon[k + DIRS / 2]);
            int p = (k + DIRS / 4) % (DIRS / 2);
            double cross = openness(s.horizon[p]) * openness(s.horizon[p + DIRS / 2]);
            double score = line * (1 - cross);
            bestScore = Math.max(bestScore, score);
            double w = score * score * score * score;
            sx += w * COS[2 * k];
            sz += w * SIN[2 * k];
            sw += w;
        }
        double axisAngle = sw > 1e-12 ? 0.5 * Math.atan2(sz, sx) : 0;
        double coherence = sw > 1e-12 ? Math.hypot(sx, sz) / sw : 0;
        double ax = Math.cos(axisAngle), az = Math.sin(axisAngle);
        double sideA = axisAngle + 0.5 * Math.PI;   // the two normals of the axis, as scan angles
        double side = 0.5 * (Math.max(0, horizonAtAngle(s.horizon, sideA)) + Math.max(0, horizonAtAngle(s.horizon, sideA + Math.PI)));
        out.channelAxisX = (float) ax;
        out.channelAxisZ = (float) az;
        out.channelWeight = (float) (bestScore * smoothstep(0.3, 0.6, coherence) * smoothstep(SHELTER_A0, SHELTER_A1, side));

        // the ground around: block TPI (the known share of each ring weighting it)
        double ringMeanSum = 0, ringMeanW = 0;
        for (int i = 0; i < nr; i++) {
            double sAll = 0;
            int nAll = 0;
            for (int k = 0; k < DIRS; k++) {
                float y = s.h[k][i];
                if (!Float.isNaN(y)) { sAll += y; nAll++; }
            }
            if (nAll > 0 && wr[i] > 0) { ringMeanSum += wr[i] * sAll / nAll; ringMeanW += wr[i]; }
        }
        out.tpiBlockM = ringMeanW > 0 ? (float) ((gRef - ringMeanSum / ringMeanW) * mpb) : 0f;

        // the Jackson-Hunt speed-up from the along-wind profile, blended between the two scan directions around the wind
        // (none in hollows: the ground around higher than the point)
        double hollow = smoothstep(-30.0, 0.0, out.tpiBlockM);
        if (Double.isNaN(to)) {
            out.ringSpeedUpDS = (float) (hollow * speedUp(s, -1, nr, gRef, zWindM, mpb));
            out.hillM = (float) (s.hill * mpb);
        } else {
            double f = to / (2 * Math.PI / DIRS);
            int k0 = (int) Math.floor(f);
            double a = f - k0;
            double ds0 = speedUp(s, Math.floorMod(k0, DIRS), nr, gRef, zWindM, mpb), h0 = s.hill;
            double ds1 = speedUp(s, Math.floorMod(k0 + 1, DIRS), nr, gRef, zWindM, mpb), h1 = s.hill;
            out.ringSpeedUpDS = (float) (hollow * (ds0 + a * (ds1 - ds0)));
            out.hillM = (float) ((h0 + a * (h1 - h0)) * mpb);
        }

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

    /**
     * Jackson-Hunt ΔS for the wind blowing toward scan direction {@code kTo} (-1: no direction, all samples), from the
     * along-wind samples (the direction and its neighbours, both ways). The hill is the drop of the ground below the point,
     * followed outward while it keeps growing: where the ground rises again (the next hill), or the ground on one side
     * along the wind stands above the point (a slope, a hollow, a canyon floor, a lee), the hill ends, softly, so the
     * speed-up changes smoothly from block to block. Its height is left in {@code s.hill} (blocks).
     */
    private static double speedUp(Scratch s, int kTo, int nr, float g0, double zWindM, double mpb) {
        double[] dropAlong = s.dropAlong, dropCross = s.dropCross, riseSide = s.riseSide, wr = s.weight;
        for (int i = 0; i < nr; i++) {
            double sA = 0, sC = 0, sUp = 0, sDn = 0;
            int nA = 0, nC = 0, nUp = 0, nDn = 0;
            for (int k = 0; k < DIRS; k++) {
                float y = s.h[k][i];
                if (Float.isNaN(y)) continue;
                if (kTo < 0) { sA += y; nA++; sC += y; nC++; continue; }
                int rel = Math.floorMod(k - kTo, DIRS);
                if (rel <= 1 || rel >= DIRS - 1) { sA += y; nA++; sDn += y; nDn++; }
                else if (Math.abs(rel - DIRS / 2) <= 1) { sA += y; nA++; sUp += y; nUp++; }
                else if (Math.abs(rel - DIRS / 4) <= 1 || Math.abs(rel - 3 * DIRS / 4) <= 1) { sC += y; nC++; }
            }
            dropAlong[i] = nA > 0 ? g0 - sA / nA : Double.NaN;
            dropCross[i] = nC > 0 ? g0 - sC / nC : Double.NaN;
            // how far the ground along the wind rises above the point: upwind (a lee, a slope facing away) in full,
            // downwind (a knob ahead on a windward slope, where the flow still speeds up) at half
            double up = nUp > 0 ? sUp / nUp - g0 : Double.NEGATIVE_INFINITY, dn = nDn > 0 ? sDn / nDn - g0 : Double.NEGATIVE_INFINITY;
            riseSide[i] = kTo < 0 || (nUp == 0 && nDn == 0) ? 0 : Math.max(up, 0.5 * dn);
        }
        double hRaw = 0;   // the largest drop along the wind at any known ring: the scale of the terrain around
        for (int i = 0; i < nr; i++) if (!Double.isNaN(dropAlong[i]) && wr[i] > 0) hRaw = Math.max(hRaw, wr[i] * dropAlong[i]);
        // the hill may end at each ring with some weight; ΔS is the mean of the Jackson-Hunt ΔS of the hill up to each end,
        // by that weight (continuous in the terrain and in the known share of the rings)
        double hAlong = 0, hCross = 0, carry = 1, ds = 0, hillSum = 0;
        int last = -1;
        for (int i = 0; i < nr && carry > 1e-4; i++) {
            double drop = dropAlong[i];
            if (Double.isNaN(drop) || wr[i] <= 0) continue;
            // the hill ends here, softly, where the mean along the wind falls back below its top by more than the terrain's
            // small change (a block plus 3 % of the distance plus 10 % of the largest drop around: block steps, knobs on a
            // big hill), or where the ground on one side rises above the point steeply enough to separate the flow (a
            // slope of 0.1 to 0.35 beyond a block step: a lee, a slope facing away, a canyon wall)
            double tol = HILL_END_BLOCKS + 0.03 * RINGS[i] + 0.10 * hRaw;
            double end = wr[i] * Math.max(smoothstep(tol, 2 * tol + 1.0, hAlong - drop),
                    smoothstep(0.10, 0.35, (riseSide[i] - HILL_END_BLOCKS) / RINGS[i]));
            if (end > 0) {
                ds += carry * end * jacksonHunt(dropAlong, last, hAlong, hCross, zWindM, mpb);
                hillSum += carry * end * hAlong;
                carry *= 1 - end;
            }
            if (drop > hAlong) hAlong += wr[i] * (drop - hAlong);
            if (!Double.isNaN(dropCross[i]) && dropCross[i] > hCross) hCross += wr[i] * (dropCross[i] - hCross);
            last = i;
        }
        ds += carry * jacksonHunt(dropAlong, last, hAlong, hCross, zWindM, mpb);
        s.hill = hillSum + carry * hAlong;
        return ds;
    }

    /** Jackson-Hunt ΔS of a hill of height h (blocks) along the profile up to ring {@code last}; 0 for no hill. */
    private static double jacksonHunt(double[] dropAlong, int last, double h, double hCross, double zWindM, double mpb) {
        if (h <= 0 || last < 0) return 0;
        double lAlong = Double.NaN, prevD = 0, prevDrop = 0;
        for (int i = 0; i <= last; i++) {
            double drop = dropAlong[i];
            if (Double.isNaN(drop)) continue;
            if (drop >= 0.5 * h) {
                double f = drop > prevDrop ? (0.5 * h - prevDrop) / (drop - prevDrop) : 1.0;
                lAlong = prevD + clamp01(f) * (RINGS[i] - prevD);
                break;
            }
            prevD = RINGS[i];
            prevDrop = Math.max(0, drop);
        }
        if (Double.isNaN(lAlong) || lAlong <= 0) return 0;
        double ridge = clamp01(1 - Math.max(0, hCross) / h);   // 1: a ridge across the wind (2-D)
        double b = B_HILL + (B_RIDGE - B_HILL) * ridge;
        double lM = lAlong * mpb;
        return Math.min(DS_MAX, b * h / lAlong) * Math.exp(-zWindM / (0.5 * lM)) * smoothstep(1.0, 4.0, h * mpb);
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
        out.hillM = 0;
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

    /** Horizon (degrees) at a scan angle (radians, 0 toward +x, increasing toward +z), linear between the 16 directions. */
    private static double horizonAtAngle(double[] horizon, double angle) {
        double f = angle / (2 * Math.PI / DIRS);
        f -= Math.floor(f / DIRS) * DIRS;
        int i0 = (int) Math.floor(f) % DIRS, i1 = (i0 + 1) % DIRS;
        double a = f - Math.floor(f);
        return horizon[i0] + a * (horizon[i1] - horizon[i0]);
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
