package com.github.xandergos.terraindiffusionmc.erosion;

/**
 * Transport-limited sediment deposition, the counterpart of {@link StreamPowerIncision} in a
 * Landlab-style cycle: the flow carries the sediment it eroded downstream and drops the part
 * its capacity can no longer hold.
 *
 * <ul>
 *   <li>Capacity grows with drainage area and slope (Kt A^m S dx^2 per cell and iteration), so on
 *       steep ground the flow carries everything; where the slope breaks or flattens, the excess
 *       drops out.</li>
 *   <li>Where a stream enters standing water (a lake or the sea) its capacity collapses and the
 *       load is dropped at the inlet: deltas and alluvial fans. The part beyond the inlet's
 *       capacity passes into the water body and on.</li>
 *   <li>Lake beds are not aggraded (lakes are kept), and channel reaches flatter than the
 *       valley-floor slope aggrade by alluviation, which keeps valley floors flat instead of
 *       letting them incise.</li>
 * </ul>
 *
 * <p>Sediment is routed upstream-first, so a cell's supply is complete when it is visited. Mass
 * is conserved exactly: every cubic metre eroded is deposited on the bed or exported out of the
 * window ({@code exportedVolume}).
 */
public final class SedimentDeposition {
    private SedimentDeposition() {
    }

    /**
     * One deposition step on {@code h} (in place).
     *
     * @param router flow routing of the current ground
     * @param h elevation (m), modified in place
     * @param erodedVolume volume (m^3) the incision step removed from each cell
     * @param depositedVolume out: volume (m^3) added to each cell this step, or null
     * @param exportedVolume out: one-element array receiving the total volume (m^3) that left
     *        the window, or null
     */
    public static void step(FlowRouter router, float[] h, double[] erodedVolume, double[] depositedVolume,
                            double[] exportedVolume, ErosionParams p, double cellSize) {
        final int n = h.length;
        final double cellArea = cellSize * cellSize;
        if (depositedVolume != null) java.util.Arrays.fill(depositedVolume, 0.0);
        double exported = 0.0;
        double[] sedIn = new double[n];
        final double criticalArea = p.criticalAreaCells * cellArea;
        // upstream-first: every contributor's outflow is already known
        for (int k = 0; k < n; k++) {
            int i = router.upstreamFirst[k];
            double supply = sedIn[i] + (erodedVolume == null ? 0.0 : erodedVolume[i]);
            int rec = router.receiver[i];
            if (rec < 0) {   // outlet: the load leaves the window
                exported += supply;
                continue;
            }
            if (router.lake[i]) {   // a lake keeps its bed: the load bypasses it
                sedIn[rec] += supply;
                continue;
            }
            if (router.outlet[rec] || router.lake[rec]) {
                // entering standing water (the sea, a lake) or leaving the window: capacity
                // collapses and the load drops at the inlet as a delta or alluvial fan; the rest
                // passes into the water body and on
                double dep = deposit(h, i, supply, cellArea, p, depositedVolume);
                if (router.outlet[rec]) exported += supply - dep;
                else sedIn[rec] += supply - dep;
                continue;
            }
            double L = router.receiverDist[i];
            double S = Math.max(0.0, (h[i] - h[rec]) / L);
            double areaEff = router.effectiveArea(i);   // runoff-weighted when climate is given
            double capacity = p.capacityK * Math.pow(areaEff, p.m) * S * cellArea;
            double out = supply;
            if (supply > capacity) {
                double dep = deposit(h, i, (supply - capacity) * p.depositFraction, cellArea, p, depositedVolume);
                out = supply - dep;
            }
            if (areaEff >= criticalArea && S < p.valleyFloorSlope && out > 0) {
                // valley floor alluviation: aggrade toward the floor slope, so floors stay flat
                double dep = Math.min(out, p.flattenFactor * (p.valleyFloorSlope - S) * L * cellArea);
                out -= deposit(h, i, dep, cellArea, p, depositedVolume);
            }
            sedIn[rec] += out;
        }
        if (exportedVolume != null) exportedVolume[0] = exported;
    }

    /** Deposits up to the per-iteration cap; returns the volume that actually settled. */
    private static double deposit(float[] h, int i, double volume, double cellArea, ErosionParams p,
                                  double[] depositedVolume) {
        double dep = Math.min(volume, p.maxDepositionPerIteration * cellArea);
        if (dep <= 0) return 0.0;
        h[i] += (float) (dep / cellArea);
        if (depositedVolume != null) depositedVolume[i] += dep;
        return dep;
    }
}
