package com.github.xandergos.terraindiffusionmc.erosion;

/**
 * The smoothed erosion threshold of Shobe et al. 2017 (Tadpole's {@code SmoothThreshold.m}, also
 * Landlab's SPACE): the erosion rate with a threshold is
 *
 *   F(x; Ec) = x - Ec (1 - exp(-x/Ec)),   x = K Omega, Ec the threshold erosion rate.
 *
 * F ~ x^2/(2 Ec) for x &lt;&lt; Ec and F ~ x - Ec for x &gt;&gt; Ec, and F = x for Ec = 0. Both F and
 * its derivative are continuous, so there is no sharp switch between eroding and non-eroding
 * cells: erosion fades out gradually below the threshold instead of switching off. A series is used
 * for x/Ec &lt; 1e-3, where the direct formula loses accuracy.
 */
public final class Shobe {
    private Shobe() {
    }

    /** Erosion rate with the smoothed threshold; F = x when Ec &lt;= 0 (no threshold). */
    public static double smoothF(double x, double ec) {
        if (ec <= 0) return x;
        double y = x / ec;
        if (y < 1e-3) return ec * y * y * (0.5 - y / 6 + y * y / 24);
        return x - ec * (1 - Math.exp(-y));
    }

    /** dF/dx = 1 - exp(-x/Ec) (1 when Ec &lt;= 0), for the implicit solver. */
    public static double smoothdF(double x, double ec) {
        if (ec <= 0) return 1;
        return 1 - Math.exp(-x / ec);
    }

    /**
     * Whether a cell is a channel under the smoothed law: stream power Omega = A^m S^n exceeds the
     * threshold stream power Ec/K (Tadpole's ChannelMask, without sediment cover).
     */
    public static boolean isChannel(double area, double slope, double m, double n, double k, double ec) {
        if (k <= 0) return false;
        double omega = Math.pow(area, m) * Math.pow(Math.max(0, slope), n);
        return k * omega > ec;
    }

    /**
     * Channel mask of a routed ground: under the smoothed law, cells where K Omega > Ec; under the
     * hard area cutoff, cells at or above the critical drainage area. Lakes and base level are not
     * channels. Used for valley floor alluviation and the sea-level guard.
     */
    public static boolean[] channels(FlowRouter router, float[] h, ErosionParams p, double cellSize) {
        final int n = h.length;
        boolean[] ch = new boolean[n];
        final double criticalArea = p.criticalAreaCells * cellSize * cellSize;
        for (int i = 0; i < n; i++) {
            int rec = router.receiver[i];
            if (rec < 0 || router.outlet[i] || router.lake[i]) continue;
            double areaEff = router.effectiveArea(i);
            if (p.thresholdSmooth) {
                double L = router.receiverDist[i];
                double S = Math.max(0, (h[i] - h[rec]) / L);
                ch[i] = isChannel(areaEff, S, p.m, p.n, p.erodibility, p.criticalErosionRate);
            } else {
                ch[i] = areaEff >= criticalArea;
            }
        }
        return ch;
    }
}
