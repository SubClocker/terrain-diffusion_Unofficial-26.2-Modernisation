package com.github.xandergos.terraindiffusionmc.erosion;

/**
 * Detachment-limited stream power incision, E = K A^m S^n, after Landlab's
 * {@code FastscapeEroder}, Tadpole and the implicit scheme of Braun and Willett (2013): the update
 * is implicit in the receiver's new height, so it is unconditionally stable and needs no small
 * time step. Cells are visited downstream-first, so the receiver's updated height is already
 * known when a cell is solved.
 *
 * <p>Two threshold laws are available: the hard area cutoff ({@link ErosionParams#criticalAreaCells},
 * headwaters left to hillslope processes), or the smoothed threshold of Shobe et al. 2017
 * ({@link ErosionParams#thresholdSmooth}), where every cell follows F(x; Ec) and erosion fades out
 * gradually below the threshold instead of switching off. Either way, lakes are not incised and no
 * step cuts deeper than {@link ErosionParams#maxIncisionPerIteration}.
 */
public final class StreamPowerIncision {
    private StreamPowerIncision() {
    }

    /**
     * One implicit incision step on {@code h} (in place).
     *
     * @param router flow routing of the current ground
     * @param h elevation (m), modified in place
     * @param freshness per-cell erodibility multiplier (fresh rock, lithology), or null
     * @param erodedVolume out: volume (m^3) removed from each cell this step, or null
     */
    public static void step(FlowRouter router, float[] h, float[] freshness, double[] erodedVolume,
                            ErosionParams p, double cellSize) {
        step(router, h, freshness, erodedVolume, null, p, cellSize);
    }

    /**
     * As {@link #step}, with an optional per-cell cover multiplier on the erosion rate (SPACE:
     * bedrock erosion is reduced by sediment cover, exp(-H/H*)). Null cover means no cover.
     */
    public static void step(FlowRouter router, float[] h, float[] freshness, double[] erodedVolume,
                            double[] cover, ErosionParams p, double cellSize) {
        final int n = h.length;
        final double cellArea = cellSize * cellSize;
        if (erodedVolume != null) java.util.Arrays.fill(erodedVolume, 0.0);
        final double criticalArea = p.criticalAreaCells * cellArea;
        // downstream-first: the receiver's new height is known when the cell is solved
        for (int k = 0; k < n; k++) {
            int i = router.downstreamFirst[k];
            int rec = router.receiver[i];
            if (rec < 0 || router.outlet[i] || router.lake[i]) continue;   // base level or standing water
            double areaEff = router.effectiveArea(i);                      // runoff-weighted when climate is given
            if (!p.thresholdSmooth && areaEff < criticalArea) continue;    // headwater: hillslope only
            double K = p.erodibility;
            if (freshness != null) K *= freshness[i];
            if (K <= 0) continue;
            double L = router.receiverDist[i];
            double Am = Math.pow(areaEff, p.m);
            double hi = h[i], hr = h[rec];   // hr is the receiver's NEW height
            double S0 = (hi - hr) / L;
            if (S0 <= 0) continue;           // no downhill slope: no erosion
            double cov = cover == null ? 1.0 : cover[i];
            double next;
            if (!p.thresholdSmooth && p.n == 1.0) {
                // h' = (h + c hr') / (1 + c), c = dt K A^m cover / L
                double c = p.dt * K * Am * cov / L;
                next = (hi + c * hr) / (1.0 + c);
            } else {
                // implicit in the slope: S + (dt/L) F(K A^m S^n) cover = S0, with F the smoothed
                // threshold when enabled (Tadpole's SolveZ: Newton safeguarded by bisection)
                double beta = p.dt / L, KAm = K * Am, ec = p.criticalErosionRate;
                double lo = 0, hiS = S0, S = S0;
                for (int it = 0; it < 100; it++) {
                    double x = KAm * Math.pow(S, p.n);
                    double F = (p.thresholdSmooth ? Shobe.smoothF(x, ec) : x) * cov;
                    double f = S + beta * F - S0;
                    if (f > 0) hiS = S; else lo = S;
                    double dF = (p.thresholdSmooth ? Shobe.smoothdF(x, ec) : 1.0) * cov;
                    double df = 1 + beta * dF * KAm * p.n * Math.pow(S, p.n - 1);
                    double Snew = S - f / df;
                    if (!(Snew > lo && Snew < hiS)) Snew = 0.5 * (lo + hiS);
                    if (Math.abs(Snew - S) <= 1e-12 * S0) { S = Snew; break; }
                    S = Snew;
                }
                next = hr + L * S;
            }
            if (next > hi) next = hi;   // deposition is not incision's job
            double cut = hi - next;
            if (cut > p.maxIncisionPerIteration) {   // the maximum unit: no step cuts deeper
                next = hi - p.maxIncisionPerIteration;
                cut = p.maxIncisionPerIteration;
            }
            h[i] = (float) next;
            if (erodedVolume != null) erodedVolume[i] = cut * cellArea;
        }
    }
}
