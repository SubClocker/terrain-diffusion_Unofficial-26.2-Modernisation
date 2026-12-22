package com.github.xandergos.terraindiffusionmc.hydro;

/**
 * How fast a river runs: the speed of uniform flow from its discharge, the slope of its water and the roughness of its
 * bed, slower where the sea backs it up, spread over the cross-section by the local depth, and faster in flood. Pure
 * functions, real units (m, s).
 *
 * <ul>
 *   <li><b>Mean speed.</b> Manning's equation {@code V = R^(2/3) S^(1/2) / n} with continuity {@code Q = V w d} and a wide
 *       channel ({@code R = d}) gives the normal depth {@code d = (Q n / (w S^(1/2)))^(3/5)} and {@code V = Q / (w d)}
 *       ({@link #normalDepth}). The width is the regime width {@code 8 Q^(1/2)}, or the channel's where that is
 *       narrower. (The channels drawn are deeper than real rivers of their discharge, so that they hold at least a
 *       block of water: {@code Q / (w d)} with the drawn depth would give every river a crawl of 0.2 m/s.)</li>
 *   <li><b>Roughness.</b> On gentle slopes Strickler's grain roughness {@code n = D50^(1/6) / 21.1} plus 0.012 for the
 *       bed's forms, banks and bends (Arcement and Schneider 1989); from slopes of about 0.2 % up, where boulders and
 *       steps take the energy, at least Jarrett's (1984) {@code n = 0.32 S^0.38 R^-0.16}: mountain streams foam more
 *       than they run, and few average over 2 m/s.</li>
 *   <li><b>Backwater.</b> Towards a mouth the bed lies well below the sea's level: at a distance x upstream the water
 *       stands at least {@code D - S x} deep (the sea's level carried inland; D the depth drawn there, at most 2.2 times the
 *       normal depth), and the river slows as the section grows.</li>
 *   <li><b>Where the slope is not known</b> (a course at the edge of its hydrology cell): the downstream hydraulic
 *       geometry {@code V = k Q^m} with an m of 0.1 to 0.15 (Leopold and Maddock 1953; {@link #regimeSpeed}).</li>
 *   <li><b>Across the channel.</b> Each column's share goes as its depth to the 2/3 (Manning's equation strip by strip),
 *       so the water runs fastest over the thalweg and by the outer bank of bends, where the bed model digs its pools,
 *       and slows to the banks; riffles run quicker than the mean, pools slower.</li>
 *   <li><b>With height.</b> The one-sixth power law {@code u(z) = 7/6 U (z / d)^(1/6)}.</li>
 *   <li><b>Flood.</b> At a station {@code V ~ Q^0.34} (Leopold and Maddock 1953); a small stream's discharge rises more
 *       after the same rain than a large river's ({@link #floodRatio}).</li>
 * </ul>
 */
public final class RiverHydraulics {
    private static final double G = 9.81;
    /** The gentlest slope a river runs on (m/m): the course's levels are flat over a pool or a marsh, the water's are not. */
    static final float MIN_SLOPE = 2e-5f;
    /** Fastest speed stored (m/s); the code is quadratic, so slow water is told apart finely ({@link #code}). */
    public static final float MAX_SPEED = 9f;

    private RiverHydraulics() {
    }

    /** Manning's n of a bed of median grain {@code d50} (m) at slope {@code s} and depth {@code r} (m). */
    public static double manning(double d50, double s, double r) {
        double n = Math.pow(Math.max(d50, 1e-4), 1.0 / 6.0) / 21.1 + 0.012;
        if (s > 0.002) n = Math.max(n, 0.32 * Math.pow(s, 0.38) * Math.pow(Math.max(r, 0.05), -0.16));
        return n;
    }

    /** The depth (m) at which discharge {@code q} (m3/s) runs uniformly down slope {@code s} in a channel {@code w} m wide. */
    public static double normalDepth(double q, double w, double s, double d50) {
        s = Math.max(s, MIN_SLOPE);
        double d = 0.3 * Math.pow(q, 0.4);
        for (int k = 0; k < 6; k++) d = 0.5 * (d + Math.pow(q * manning(d50, s, d) / (w * Math.sqrt(s)), 0.6));
        return Math.max(d, 0.02);
    }

    /**
     * Mean speed (m/s) of a reach at its mean flow.
     *
     * @param q        discharge (m3/s)
     * @param width    channel width (m), as drawn
     * @param slope    water-surface slope
     * @param d50      median grain of the bed (m)
     * @param toMouth  distance to the river's mouth (m), or a negative number where the reach does not end in the sea
     * @param drawn    mean depth of the channel as drawn (m), which the backwater of a mouth fills
     */
    public static float meanSpeed(double q, double width, double slope, double d50, double toMouth, double drawn) {
        if (q <= 0) return 0f;
        double w = Math.max(0.5, Math.min(width, 8.0 * Math.sqrt(q)));
        double d = normalDepth(q, w, slope, d50);
        if (toMouth >= 0) {
            double still = Math.min(drawn, 2.2 * d), back = still - Math.max(slope, MIN_SLOPE) * toMouth;
            if (back > d) {
                // the sea's level reaches in: deeper water, and an estuary's widening, eased in over the slope
                double t = Math.min(1.0, (back - d) / Math.max(0.5 * (still - d), 1e-3));
                d = back;
                w += (Math.max(w, width) - w) * t;
            }
        }
        double v = q / (w * d);
        // no faster than a little over critical: past a Froude number of about 1.3 steps and hydraulic jumps break the flow up
        return (float) Math.min(v, Math.min(MAX_SPEED, 1.3 * Math.sqrt(G * d)));
    }

    /** The speed (m/s) usual for a river of discharge {@code q} (m3/s) whatever its slope: {@code V = k Q^m}, m 0.1 to 0.15. */
    public static double regimeSpeed(double q) {
        return 0.45 * Math.pow(Math.max(q, 1e-3), 0.13);
    }

    /**
     * The speed of one column (m/s): the reach's mean speed, spread by the column's depth.
     *
     * @param mean   the reach's mean speed
     * @param ratio  the column's depth over the section's mean depth
     * @param across distance from the centre line over the half width, 0..1
     * @param pool   morphology: 1 a pool, -1 a riffle, step or cascade, 0 between
     */
    public static float local(float mean, float ratio, float across, float pool) {
        float r = (float) Math.pow(Math.max(0.2f, Math.min(1.8f, ratio)), 2.0 / 3.0);
        float a2 = Math.min(1f, across * across);
        float bank = (1f - 0.6f * a2 * a2) / 0.88f;   // friction of the banks (its mean over the width is 1)
        float unit = pool > 0f ? 1f - 0.3f * pool : 1f - 0.4f * pool;   // the same water through a deeper or a shallower section
        return mean * r * bank * unit;
    }

    /** Speed at height {@code z} above the bed over the depth-averaged speed, in water {@code d} deep. */
    public static double atHeight(double z, double d) {
        if (d <= 0) return 1;
        return 7.0 / 6.0 * Math.pow(Math.max(0.02, Math.min(1.0, z / d)), 1.0 / 6.0);
    }

    /**
     * Discharge over the mean after rain ({@code rain} 0..1 over the last minutes) of a stream {@code width} m wide: up
     * to 12 times for a brook, 3 times for a large river, whose basin the rain only partly covers.
     */
    public static float floodRatio(float rain, float width) {
        if (rain <= 0f) return 1f;
        float small = 1f / (1f + width / 60f);
        return 1f + Math.min(1f, rain) * (2f + 9f * small);
    }

    /** Speed over the mean speed at {@code ratio} times the mean discharge (at-a-station exponent m = 0.34). */
    public static float floodSpeed(float ratio) {
        return (float) Math.pow(Math.max(ratio, 0.05f), 0.34);
    }

    /** A speed (m/s) as a byte: 0 only for still water. */
    public static byte code(float v) {
        if (!(v > 0f)) return 0;
        return (byte) Math.max(1, Math.min(255, Math.round(255f * (float) Math.sqrt(Math.min(v, MAX_SPEED) / MAX_SPEED))));
    }

    /** The speed (m/s) of a {@link #code}. */
    public static float speed(byte code) {
        float c = (code & 0xff) / 255f;
        return c * c * MAX_SPEED;
    }
}
