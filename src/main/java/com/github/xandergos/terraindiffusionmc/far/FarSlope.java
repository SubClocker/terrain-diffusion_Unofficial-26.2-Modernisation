package com.github.xandergos.terraindiffusionmc.far;

/**
 * How much of the distant ground is too steep to hold snow and soil. The blocks know their slope from one to the next
 * ({@link com.github.xandergos.terraindiffusionmc.worldgen.SnowSlope}); the distant ground is known at points 30 m and more
 * apart, and between two of them there are gullies and ledges. So this was measured in high mountains of a 1:1 world: the
 * share of columns too steep for snow by the slope between the points around them, the same for points 30, 60 and 120 m
 * apart. Even where they fall by 2 m a metre one column in eight still holds some.
 */
public final class FarSlope {
    /** Slopes between the points (rise over run), and the share that is bare there. On gentler ground a twentieth was, in gullies: left out. */
    private static final double[] SLOPE = {0.3, 0.45, 0.6, 0.8, 1, 1.25, 2}, BARE = {0, 0.07, 0.25, 0.48, 0.66, 0.77, 0.87};
    /**
     * The points of the smooth ground, 240 m apart, have lost most of what makes ground steep: there it is the mean of what the finer points under them have. Known from high
     * mountains only (6,000 places over 1,500 m); under slopes of 0.06 none were seen, so gentle land stays without rock.
     */
    private static final double[] SMOOTH_SLOPE = {0.05, 0.15, 0.35, 0.6}, SMOOTH_BARE = {0, 0.17, 0.26, 0.3};

    private FarSlope() {
    }

    /** Share of the ground that is bare, 0..1; {@code level}: the points lie 30 m times 2 to that power apart. */
    public static double bare(int level, double slope) {
        if (level > 3) return 0;   // (cells of many kilometres: their mean heights tell nothing of it)
        return level == 3 ? between(SMOOTH_SLOPE, SMOOTH_BARE, slope) : between(SLOPE, BARE, slope);
    }

    private static double between(double[] at, double[] is, double x) {
        if (!(x > at[0])) return is[0];
        for (int k = 1; k < at.length; k++) if (x < at[k]) return is[k - 1] + (is[k] - is[k - 1]) * (x - at[k - 1]) / (at[k] - at[k - 1]);
        return is[is.length - 1];
    }
}
