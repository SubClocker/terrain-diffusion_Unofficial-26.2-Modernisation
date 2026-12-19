package com.github.xandergos.terraindiffusionmc.erosion;

/**
 * The SPACE sediment model of Shobe et al. 2017 (Tadpole's {@code mexSPACE.c}), after Yuan et al.
 * 2019, on top of the landscape evolution cycle of {@link LandscapeEvolution}.
 *
 * <p>Beyond plain stream power incision, the bed carries a **sediment thickness** {@code H} (m),
 * and the surface is bedrock {@code R} plus sediment {@code H}:
 * <ul>
 *   <li><b>Bedrock erosion</b> is reduced by sediment cover: {@code Er = F(Kr Omega; Ecr) exp(-H/H*)}.
 *   <li><b>Sediment entrainment</b> strips the cover: {@code Es = F(Ks Omega; Ecs) (1 - exp(-H/H*))},
 *       but never more sediment than exists.
 *   <li><b>Deposition</b> is by settling: {@code D = Vs Qs / Q}, the sediment flux over the water
 *       discharge, so big rivers carry their load on and quiet water drops it.
 *   <li>A fraction {@code Ff} of eroded bedrock becomes **wash load** and leaves the model; the rest
 *       joins the sediment flux as bed material.
 *   <li><b>Lakes trap sediment</b> at their inlets (deltas); lake beds themselves are not aggraded.
 * </ul>
 *
 * <p>Solid sediment mass is conserved exactly: the bed material and entrained sediment that enter
 * the flow are either deposited on the bed or exported out of the window. Operator splitting is
 * used between the processes (unlike Tadpole's fully coupled Gauss-Seidel solve); the implicit
 * bedrock incision is unchanged, with the cover multiplier applied to the erosion rate.
 */
public final class SpaceEvolution {
    private SpaceEvolution() {
    }

    /** Evolves {@code h} with the SPACE sediment model; the input is not modified. */
    public static LandscapeEvolution.Result apply(float[] h, int H, int W, double cellSize,
                                                  ErosionParams params) {
        final int n = H * W;
        final ErosionParams p = params.validate(n);
        final double cellArea = cellSize * cellSize;
        final double phi = p.porosity;
        double[] R = new double[n];                 // bedrock elevation (m)
        double[] S = new double[n];                 // sediment thickness (m), starts bare
        for (int i = 0; i < n; i++) R[i] = h[i];
        float[] work = new float[n];
        double[] cover = new double[n];
        boolean[] wasLand = new boolean[n];
        for (int i = 0; i < n; i++) wasLand[i] = h[i] > p.seaLevel;
        float[] freshness = LandscapeEvolution.freshnessField(h, H, W, cellSize, p);
        double eroded = 0.0, deposited = 0.0, exported = 0.0;
        double[] erodedStep = new double[n], depositedStep = new double[n], exportedStep = new double[1];
        FlowRouter router = null;
        boolean[] channels = null;
        for (int it = 0; it < p.iterations; it++) {
            for (int i = 0; i < n; i++) {
                work[i] = (float) (R[i] + S[i]);
                cover[i] = Math.exp(-S[i] / p.bedRoughness);
            }
            router = FlowRouter.route(work, H, W, p.seaLevel, cellSize, p.lakeMinDepth, p.runoff);
            java.util.Arrays.fill(erodedStep, 0.0);
            StreamPowerIncision.step(router, work, freshness, erodedStep, cover, p, cellSize);
            for (int i = 0; i < n; i++) {
                eroded += erodedStep[i];
                R[i] = work[i] - S[i];               // incision lowered the bedrock, sediment stays
            }
            HillslopeDiffusion.step(work, H, W, cellSize, p);
            for (int i = 0; i < n; i++) R[i] = work[i] - S[i];
            router = FlowRouter.route(work, H, W, p.seaLevel, cellSize, p.lakeMinDepth, p.runoff);
            channels = Shobe.channels(router, work, p, cellSize);
            sedimentStep(router, work, S, erodedStep, depositedStep, exportedStep, channels, p, cellSize);
            for (int i = 0; i < n; i++) deposited += depositedStep[i];
            exported += exportedStep[0];
            // the sediment step changed S and the surface together; R is untouched by it
        }
        if (router == null) {
            for (int i = 0; i < n; i++) work[i] = (float) (R[i] + S[i]);
            router = FlowRouter.route(work, H, W, p.seaLevel, cellSize, p.lakeMinDepth, p.runoff);
            channels = Shobe.channels(router, work, p, cellSize);
        }
        float[] elev = new float[n];
        for (int i = 0; i < n; i++) elev[i] = (float) (R[i] + S[i]);
        // final guard: lakes and the sea are water, a channel under sea level is an estuary, and no
        // other ground is left below sea level as a dry hole
        boolean[] water = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (!wasLand[i]) {
                water[i] = true;
                continue;
            }
            if (router.lake[i]) {
                water[i] = true;
                continue;
            }
            if (elev[i] < p.seaLevel) {
                if (channels[i]) {
                    water[i] = true;
                } else {
                    elev[i] = (float) p.seaLevel;
                }
            }
        }
        return new LandscapeEvolution.Result(elev, water, eroded, deposited, exported, router);
    }

    /**
     * One explicit sediment step: entrainment from the cover, wash load of the eroded bedrock, and
     * settling deposition routed downstream. Deposition raises the sediment thickness and the
     * surface together; the bedrock R is not touched here. Mass is conserved: the bed material and
     * entrained sediment that enter the flow are deposited or exported.
     */
    private static void sedimentStep(FlowRouter router, float[] work, double[] S, double[] erodedStep,
                                     double[] depositedStep, double[] exportedStep, boolean[] channels,
                                     ErosionParams p, double cellSize) {
        final int n = work.length;
        final double cellArea = cellSize * cellSize;
        final double phi = p.porosity, Hstar = p.bedRoughness, Vs = p.settlingVelocity;
        final double Ff = p.washLoadFraction, dt = p.dt;
        java.util.Arrays.fill(depositedStep, 0.0);
        double[] sedIn = new double[n];
        double exported = 0.0, wash = 0.0;
        for (int k = 0; k < n; k++) {
            int i = router.upstreamFirst[k];
            int rec = router.receiver[i];
            double eroded = erodedStep == null ? 0.0 : erodedStep[i];
            wash += eroded * Ff;                       // wash load leaves the model
            double supply = sedIn[i] + eroded * (1 - Ff);   // bed material + incoming sediment
            if (channels[i] && S[i] > 0 && rec >= 0) {     // entrainment strips the cover
                double L = router.receiverDist[i];
                double slope = Math.max(0, (work[i] - work[rec]) / L);
                double omega = Math.pow(router.effectiveArea(i), p.m) * Math.pow(slope, p.n);
                double x = p.sedimentErodibility * omega;
                double es = Shobe.smoothF(x, p.sedimentThreshold) * (1 - Math.exp(-S[i] / Hstar));
                es = Math.min(es * dt, S[i]);            // never more sediment than exists
                if (es > 0) {
                    S[i] -= es;
                    work[i] = (float) (work[i] - es);
                    supply += es * cellArea * (1 - phi);   // solid volume entrained
                }
            }
            if (rec < 0) {                               // outlet: the load leaves the window
                exported += supply;
                continue;
            }
            if (router.lake[i]) {                        // a lake keeps its bed: the load bypasses it
                sedIn[rec] += supply;
                continue;
            }
            if (router.outlet[rec] || router.lake[rec]) {
                // entering standing water (the sea or a lake): capacity collapses and the load
                // drops at the inlet as a delta or alluvial fan; the rest passes into the water
                double dep = Math.min(supply, p.maxDepositionPerIteration * cellArea);
                double dH = dep / (cellArea * (1 - phi));
                S[i] += dH;
                work[i] += (float) dH;
                depositedStep[i] += dep;
                double rest = supply - dep;
                if (router.outlet[rec]) exported += rest;
                else sedIn[rec] += rest;
                continue;
            }
            // settling deposition D = Vs Qs / Q: the fraction of the load that drops out
            double Q = router.discharge != null ? router.discharge[i] : router.area[i];
            double frac = Q > 0 ? Math.min(1.0, Vs * cellArea * dt / Q) : 1.0;
            double dep = supply * frac;
            double dH = dep / (cellArea * (1 - phi));
            if (dH > p.maxDepositionPerIteration) {      // the maximum unit also caps deposition
                dH = p.maxDepositionPerIteration;
                dep = dH * cellArea * (1 - phi);
            }
            S[i] += dH;
            work[i] += (float) dH;
            depositedStep[i] += dep;
            sedIn[rec] += supply - dep;
        }
        exportedStep[0] = exported + wash;
    }
}
