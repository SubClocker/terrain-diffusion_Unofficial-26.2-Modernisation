package com.github.xandergos.terraindiffusionmc.erosion;

/**
 * Detachment-limited stream power incision, E = K A^m S^n, after Landlab's
 * {@code FastscapeEroder} and the implicit scheme of Braun and Willett (2013): the update is
 * implicit in the receiver's new height, so it is unconditionally stable and needs no small
 * time step. Cells are visited downstream-first, so the receiver's updated height is already
 * known when a cell is solved.
 *
 * <p>Lakes are not incised (standing water does not abrade its bed), headwaters below the
 * critical drainage area are left to hillslope processes, and no step cuts deeper than
 * {@link ErosionParams#maxIncisionPerIteration}. A channel that cuts below sea level is not
 * clamped here: on the next routing it fills as a lake or an estuary, and the final guard of
 * {@link LandscapeEvolution} makes sure no dry ground is left below sea level.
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
            if (areaEff < criticalArea) continue;                          // headwater: hillslope only
            double K = p.erodibility;
            if (freshness != null) K *= freshness[i];
            if (K <= 0) continue;
            double L = router.receiverDist[i];
            double Am = Math.pow(areaEff, p.m);
            double hi = h[i], hr = h[rec];
            double next;
            if (p.n == 1.0) {
                // h' = (h + c hr') / (1 + c), c = dt K A^m / L
                double c = p.dt * K * Am / L;
                next = (hi + c * hr) / (1.0 + c);
            } else {
                // general n: solve f(x) = x - hi + dt K Am ((x - hr)/L)^n = 0 by Newton, x >= hr
                next = hi;
                for (int it = 0; it < 20; it++) {
                    double s = Math.max(0.0, (next - hr) / L);
                    double f = next - hi + p.dt * K * Am * Math.pow(s, p.n);
                    double df = 1.0 + (s > 0 ? p.dt * K * Am * p.n * Math.pow(s, p.n - 1) / L : 0.0);
                    double dx = f / df;
                    next -= dx;
                    if (next < hr) next = 0.5 * (hr + hi);
                    if (Math.abs(dx) < 1e-9) break;
                }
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
