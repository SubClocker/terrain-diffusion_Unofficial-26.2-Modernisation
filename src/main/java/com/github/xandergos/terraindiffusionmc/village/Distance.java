package com.github.xandergos.terraindiffusionmc.village;

/**
 * Comparisons of distances with the very outcome {@link Math#hypot} has, to the last digit. That one is slow and asked
 * hundreds of thousands of times for a town; by the squares, with room for rounding, it is only asked where it is close.
 */
final class Distance {
    private static final double ROUNDING = 1e-12;

    private Distance() {
    }

    /** {@code Math.hypot(dx, dz) < r} for an r above 0. */
    static boolean within(double dx, double dz, double r) {
        double d = dx * dx + dz * dz, q = r * r;
        return d < q * (1 - ROUNDING) || d <= q * (1 + ROUNDING) && Math.hypot(dx, dz) < r;
    }

    /** {@code Math.min(d, Math.hypot(dx, dz))} for a d of 0 or more. */
    static double least(double d, double dx, double dz) {
        return dx * dx + dz * dz > d * d * (1 + ROUNDING) ? d : Math.min(d, Math.hypot(dx, dz));
    }
}
