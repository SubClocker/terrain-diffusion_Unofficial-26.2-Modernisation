package com.github.xandergos.terraindiffusionmc.erosion;

/**
 * One landscape evolution cycle over a finished elevation grid, the Java port of the Landlab /
 * Fastscape-style erosion model: priority-flood flow routing, implicit stream power incision,
 * linear hillslope diffusion, and transport-limited deposition, repeated for the configured
 * number of iterations.
 *
 * <p>Safeguards required by the world generator:
 * <ul>
 *   <li><b>Lakes and small streams are kept</b>: lake beds are never incised or aggraded, and
 *       headwaters below the critical drainage area see only hillslope diffusion.</li>
 *   <li><b>No dry channels below sea level</b>: a channel that cuts under sea level fills as a
 *       lake or estuary on the next routing and is reported as water; any other ground that
 *       would end up below sea level is raised back to it.</li>
 *   <li><b>The maximum unit is capped</b>: no cell loses or gains more than
 *       {@link ErosionParams#maxIncisionPerIteration} / {@link ErosionParams#maxDepositionPerIteration}
 *       metres in one iteration.</li>
 *   <li><b>Fresh rock erodes faster</b> than weathered mantle by {@link ErosionParams#freshRockFactor}
 *       (steep, freshly exposed faces), with an optional lithology field on top.</li>
 *   <li><b>Alluvial fans and flat valley floors</b> come from transport-limited deposition and
 *       valley floor alluviation.</li>
 * </ul>
 *
 * <p>The sea is fixed base level and the window edge is an open boundary: water and sediment
 * leaving the window are exported. Runoff can be uniform (drainage area stands for discharge) or
 * climate-driven: {@link ErosionParams#runoff} supplies per-cell effective runoff, the router
 * accumulates discharge, and incision and deposition work on the runoff-weighted effective area
 * (referenced to the land mean runoff, so uniform runoff changes nothing). A lithology field can
 * modulate erodibility per cell.
 */
public final class LandscapeEvolution {
    /** The evolved ground and what it means for water. */
    public static final class Result {
        /** Eroded elevation (m), row-major H*W. A new array; the input is not modified. */
        public final float[] elevation;
        /** True where the cell is water after erosion: the sea, lakes, and channels below sea level. */
        public final boolean[] water;
        /** Total volume (m^3) removed by incision over all iterations. */
        public final double erodedVolume;
        /** Total volume (m^3) deposited on the bed over all iterations. */
        public final double depositedVolume;
        /** Total volume (m^3) of sediment that left the window. */
        public final double exportedVolume;
        /** The final flow routing, for callers that want channels and drainage areas. */
        public final FlowRouter router;

        Result(float[] elevation, boolean[] water, double eroded, double deposited, double exported,
               FlowRouter router) {
            this.elevation = elevation;
            this.water = water;
            this.erodedVolume = eroded;
            this.depositedVolume = deposited;
            this.exportedVolume = exported;
            this.router = router;
        }
    }

    private LandscapeEvolution() {
    }

    /**
     * Evolves {@code h} (row-major H*W, metres) and returns the result.
     *
     * @param cellSize metres per cell (30 for the model's native pixels)
     */
    public static Result apply(float[] h, int H, int W, double cellSize, ErosionParams params) {
        final int n = H * W;
        final ErosionParams p = params.validate(n);
        float[] work = h.clone();
        boolean[] wasLand = new boolean[n];
        for (int i = 0; i < n; i++) wasLand[i] = h[i] > p.seaLevel;
        float[] freshness = freshnessField(h, H, W, cellSize, p);
        double eroded = 0.0, deposited = 0.0, exported = 0.0;
        double[] erodedStep = new double[n], depositedStep = new double[n], exportedStep = new double[1];
        FlowRouter router = null;
        boolean[] channels = null;
        for (int it = 0; it < p.iterations; it++) {
            router = FlowRouter.route(work, H, W, p.seaLevel, cellSize, p.lakeMinDepth, p.runoff);
            StreamPowerIncision.step(router, work, freshness, erodedStep, p, cellSize);
            for (int i = 0; i < n; i++) eroded += erodedStep[i];
            HillslopeDiffusion.step(work, H, W, cellSize, p);
            router = FlowRouter.route(work, H, W, p.seaLevel, cellSize, p.lakeMinDepth, p.runoff);
            channels = Shobe.channels(router, work, p, cellSize);
            SedimentDeposition.step(router, work, erodedStep, depositedStep, exportedStep, channels, p, cellSize);
            for (int i = 0; i < n; i++) deposited += depositedStep[i];
            exported += exportedStep[0];
        }
        if (router == null) {
            router = FlowRouter.route(work, H, W, p.seaLevel, cellSize, p.lakeMinDepth, p.runoff);
            channels = Shobe.channels(router, work, p, cellSize);
        }
        // final guard: lakes and the sea are water, a channel under sea level is an estuary
        // (wet), and no other ground is left below sea level as a dry hole
        boolean[] water = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (!wasLand[i]) {
                water[i] = true;   // the sea
                continue;
            }
            if (router.lake[i]) {
                water[i] = true;   // a lake keeps its bed and its water
                continue;
            }
            if (work[i] < p.seaLevel) {
                if (channels[i]) {
                    water[i] = true;   // an estuary: wet, not a dry channel
                } else {
                    work[i] = (float) p.seaLevel;   // no dry ground below sea level
                }
            }
        }
        return new Result(work, water, eroded, deposited, exported, router);
    }

    /**
     * Per-cell erodibility multiplier: {@link ErosionParams#freshRockFactor} on steep, freshly
     * exposed rock (slope at or above the freshness threshold), 1 on weathered mantle, times the
     * optional lithology field.
     */
    private static float[] freshnessField(float[] h, int H, int W, double cellSize, ErosionParams p) {
        float[] f = new float[h.length];
        double diag = cellSize * Math.sqrt(2.0);
        for (int row = 0; row < H; row++) {
            for (int col = 0; col < W; col++) {
                int i = row * W + col;
                float steepest = 0f;
                for (int dr = -1; dr <= 1; dr++) {
                    for (int dc = -1; dc <= 1; dc++) {
                        if (dr == 0 && dc == 0) continue;
                        int rr = row + dr, cc = col + dc;
                        if (rr < 0 || cc < 0 || rr >= H || cc >= W) continue;
                        double L = (dr != 0 && dc != 0) ? diag : cellSize;
                        float s = (float) ((h[i] - h[rr * W + cc]) / L);
                        if (s > steepest) steepest = s;
                    }
                }
                double m = steepest >= p.freshRockMinSlope ? p.freshRockFactor : 1.0;
                if (p.erodibilityField != null) m *= p.erodibilityField[i];
                f[i] = (float) m;
            }
        }
        return f;
    }
}
