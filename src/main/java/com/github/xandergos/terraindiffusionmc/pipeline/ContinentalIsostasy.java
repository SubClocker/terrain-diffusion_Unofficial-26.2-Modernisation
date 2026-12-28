package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.stream.IntStream;

/**
 * The elevation of a planet's continents that does not come from thickened crust, from its plates
 * ({@link PlanetTectonics}): what the continental platform stands at before any range is raised on it. Together with
 * the thickening history that {@link com.github.xandergos.terraindiffusionmc.lem.LargeRelief} turns into eroded
 * ranges and flexural basins, it replaces the noise uplands, basins and hills of the placed relief.
 * <ul>
 *   <li><b>Freeboard.</b> Unstretched continental crust in thermal equilibrium stands {@link #E_REF} above the sea
 *   before erosion, which wears the stable shields down to the 200-500 m most of them have (the constant freeboard of
 *   Wise 1974 and Galer 1991). Old cratons stand there too: their thick, cold lithosphere is chemically depleted and so about as
 *   buoyant as it is cold (the isopycnic hypothesis, Jordan 1978): they are low, flat, stable shields.</li>
 *   <li><b>Stretched lithosphere</b> (McKenzie 1978): stretching by a factor beta thins the crust and lifts hot
 *   asthenosphere, then the lithosphere cools back with time constant {@code tau = a^2 / (pi^2 kappa)}:
 *   <pre>
 *   S_i  = a [ (rho_m - rho_c)(t_c / a)(1 - alpha T_m t_c / (2a)) - alpha T_m rho_m / 2 ] (1 - 1/beta)
 *          / [ rho_m (1 - alpha T_m) - rho_f ]
 *   S_t  = E_0 (beta / pi) sin(pi / beta) (1 - exp(-t / tau)),   E_0 = 4 a rho_m alpha T_m / (pi^2 (rho_m - rho_f))
 *   </pre>
 *   with McKenzie's a = 125 km, t_c = 35 km, rho_m 3330, rho_c 2800 kg/m3, alpha 3.28e-5 /K, T_m 1333 degC,
 *   kappa 8e-7 m2/s (tau 62.8 Myr), loaded by air (rho_f = 0: land; a basin below its outlet fills with sediment
 *   in the erosion run). Used for the stretched rim of passive margins (the hinge zone and coastal plain: the shore
 *   lies where the margin has sunk to the sea), the rift floors of active continental rifts (syn-rift subsidence)
 *   and the failed rift arms (aulacogens), whose sag basins have since filled with sediment (Benue Trough,
 *   Mississippi Embayment).</li>
 *   <li><b>Dynamic topography</b> (Hager and Richards 1989; Lithgow-Bertelloni and Silver 1998): the mantle's flow
 *   holds the surface down above sinking slabs and up above the broad upwellings between them. The density
 *   anomalies are the slabs of the present subduction zones (mass flux = convergence x length, under the upper plate
 *   500 km behind the trench), and the surface's response is their field smoothed at the long wavelengths that dominate
 *   the mantle's response kernels (a Gaussian of {@link #DYN_SIGMA_KM} on the sphere), with zero mean over the
 *   planet and an rms of {@link #DYN_RMS} m (a few hundred metres at these wavelengths: Molnar, England and Jones
 *   2015): continents ringed by trenches sit low (Western Interior, Australia's
 *   Cenozoic flooding: Gurnis 1990), one far from every trench stands high (the African superswell).</li>
 *   <li><b>Hot back-arcs</b> (Hyndman, Currie and Mazzotti 2005; Hyndman and Currie 2011): the lithosphere behind a
 *   subduction zone is thin and hot (Moho 800-900 degC against 400-500 under a craton) for as long as the subduction
 *   runs and some hundreds of Myr after, and thermal expansion holds it about {@link #H_HOT} m higher than a craton
 *   with the same crust (the North American Cordillera stands about 1.5 km, the craton 0.4 km, on crust no thicker).
 *   Hot: the upper plate behind the arc of active subduction zones, evenly over its whole width (Currie and Hyndman
 *   2006; the fore-arc is cold and low, cooled by the slab), collision belts, and where a past flat slab rolled back
 *   (the Great Basin); old orogens keep {@code exp(-age / tau_L)} of it, tau_L the thermal time constant of a 200 km
 *   lithosphere ({@link #TAU_L_MYR}).</li>
 *   <li><b>Plume swells</b> (Sleep 1990): {@code B = rho_m W E v}, so the swell's height follows the plume's buoyancy flux
 *   and the plate's speed over it (the plumes of {@link PlanetTectonics}).</li>
 * </ul>
 * The old parts (freeboard, margins, aulacogens, the heat old orogens keep) are the surface the erosion run starts
 * from ({@link #platformOld}), worn down through the run towards the sea with isostatic rebound, faster where it
 * rains more (low, old platforms: Russian Platform, Amazonia). The young ones (back-arc heat, dynamic topography,
 * swells, rift floors) rise during the present plate motions ({@link #surface}), so rivers cut into what rises.
 */
final class ContinentalIsostasy {
    static final int GW = PlanetMap.GW, GH = PlanetMap.GH, N = GW * GH;
    /**
     * Freeboard (m) of unstretched continental crust in thermal equilibrium, before erosion: set so that cratons come
     * out of the erosion run at Earth's height (17 shields and platforms, 19.5 million km2, in the elevation data:
     * mean 421 m, median 329 m).
     */
    static final double E_REF = 420;
    /** The same in worlds made before the large relief, whose erosion wore less off the quiet land. */
    static final double E_REF_FIRST = 360;
    /** Elevation (m) the shore of a passive margin stands at (the top of its coastal plain). */
    static final double E_SHORE = 25;
    /** Width (km) over which a passive margin's stretching fades inland. */
    static final double MARGIN_KM = 140;
    /** The same for the edge of an active margin. */
    static final double ACTIVE_KM = 50;
    /**
     * Width (km) over which what lifts the land now (heat, dynamic topography, swells) comes up from nothing at the shore:
     * the shore is where the ground meets the sea, so whatever lifts a coast moves it seaward and leaves its height.
     */
    static final double SHORE_KM = 60;
    /** How much higher (m) hot back-arc lithosphere stands than a craton's (Hyndman and Currie 2011). */
    static final double H_HOT = 1100;
    /** Thermal time constant (Myr) of a 200 km thick lithosphere, {@code a^2 / (pi^2 kappa)}. */
    static final double TAU_L_MYR = 200e3 * 200e3 / (Math.PI * Math.PI * 8e-7) / 3.156e13;
    /** Long-wavelength smoothing (km) and rms height (m) of the dynamic topography. */
    static final double DYN_SIGMA_KM = 1500, DYN_RMS = 300;

    /** Size (km, a full wave) and rms height (m) of the mantle's smaller swells and basins under the continents. */
    static final double SWELL_KM = 1800, SWELL_RMS = 260;

    // McKenzie (1978)
    static final double A_L = 125e3, T_C = 35e3, RHO_M = 3330, RHO_C = 2800, ALPHA = 3.28e-5, T_M = 1333, KAPPA = 8e-7;
    static final double TAU_MYR = A_L * A_L / (Math.PI * Math.PI * KAPPA) / 3.156e13;
    private static final double AT = ALPHA * T_M;
    private static final double SI_K = A_L * ((RHO_M - RHO_C) * (T_C / A_L) * (1 - AT * T_C / (2 * A_L)) - AT * RHO_M / 2) / (RHO_M * (1 - AT));
    private static final double E0 = 4 * A_L * RHO_M * AT / (Math.PI * Math.PI * RHO_M);

    /** Initial (syn-rift) subsidence (m) for a stretching factor beta, loaded by air. */
    static double initial(double beta) {
        return SI_K * (1 - 1 / beta);
    }

    /** Thermal subsidence (m) t Myr after stretching by beta (instantaneous stretching), loaded by air. */
    static double thermal(double beta, double t) {
        if (beta <= 1) return 0;
        return E0 * (beta / Math.PI) * Math.sin(Math.PI / beta) * (1 - Math.exp(-t / TAU_MYR));
    }

    /** Total subsidence (m) t Myr after stretching by beta. */
    static double subsidence(double beta, double t) {
        return initial(beta) + thermal(beta, t);
    }

    /** The stretching factor whose total subsidence after t Myr is {@code s} m (bisection; beta 1 to 4). */
    static double betaFor(double s, double t) {
        double lo = 1, hi = 4;
        if (subsidence(hi, t) <= s) return hi;
        for (int i = 0; i < 40; i++) {
            double m = 0.5 * (lo + hi);
            if (subsidence(m, t) < s) lo = m;
            else hi = m;
        }
        return 0.5 * (lo + hi);
    }

    /**
     * The isostatic platform (m above the sea) without thickened crust and erosion: freeboard, heat, dynamic
     * topography and swells, less margins, aulacogens and rift floors; 0 at sea. And its old part, where the erosion
     * run starts.
     */
    final float[] platform = new float[N], platformOld = new float[N];
    /** Present dynamic topography (m), plume swells (m), active-rift syn-rift subsidence (m, positive down). */
    final float[] dynamic = new float[N], swell = new float[N], riftSub = new float[N];
    /** Thermal uplift (m) of hot lithosphere: present (back-arcs, collision belts, rolled-back slabs) and of old orogens. */
    final float[] hotNow = new float[N], hotOld = new float[N];
    /** Tectonothermal age (Myr) of the continental lithosphere: the last orogeny, rifting or plume that reset it. */
    final float[] thermoAge = new float[N];
    /** Subsidence (m) of the passive margins and of the failed rifts, for maps. */
    final float[] marginSub = new float[N], aulaSub = new float[N];

    private final PlanetTectonics t;
    /** The freeboard of this world. */
    private final double eRef;

    ContinentalIsostasy(PlanetTectonics t) {
        this.t = t;
        // (worlds made before the large relief keep the platform they had)
        final boolean first = !t.margins;
        eRef = first ? E_REF_FIRST : E_REF;
        float[] e0 = t.e0ref;
        boolean[] landC = new boolean[N];
        for (int k = 0; k < N; k++) landC[k] = e0[k] > 0;
        // ---- passive margins: the shore at E_SHORE, the stretching fading inland over MARGIN_KM
        for (int k = 0; k < N; k++) {
            if (!landC[k]) continue;
            double passive = 1 - Math.max(t.act[k], t.col[k]);
            // (an active margin's crust thins towards the trench over a shorter way; its shore too is where the ground
            // meets the sea)
            if (!first) marginSub[k] = (float) ((1 - passive) * (eRef - E_SHORE) * Math.exp(-t.dCoast[k] / ACTIVE_KM));
            if (passive <= 0) continue;
            double age = t.ageFlank[k] > 0 ? t.ageFlank[k] : 250;
            double bc = betaFor(eRef - E_SHORE, age);
            double beta = 1 + (bc - 1) * Math.exp(-t.dCoast[k] / MARGIN_KM);
            marginSub[k] += (float) (passive * subsidence(beta, age));
        }
        // ---- failed rift arms: stretched by 1.25-1.5 when their ocean opened; the thermal sag is wider than the graben
        float[] sI = new float[N], sT = new float[N];
        for (int k = 0; k < N; k++) {
            if (t.weak[k] != 2 || !landC[k]) continue;
            double age = t.ageFailed != null && t.ageFailed[k] > 0 ? t.ageFailed[k] : 150;
            double beta = 1.25 + 0.25 * t.failedStrength[k];
            sI[k] = (float) initial(beta);
            sT[k] = (float) thermal(beta, age);
        }
        PlanetMap.blur(sI, 1, 1);
        PlanetMap.blur(sT, 3, 3);
        for (int k = 0; k < N; k++) aulaSub[k] = landC[k] ? sI[k] + sT[k] : 0f;
        // ---- hot lithosphere: back-arcs, collision belts, rolled-back slabs now; old orogens cooling since
        for (int k = 0; k < N; k++) {
            if (t.block[k] == 0) continue;
            hotNow[k] = (float) Math.min(1, Math.max(Math.max(first ? t.act[k] : t.hotArc[k], 0.8 * t.col[k]), Math.max(t.gRoll[k], 0.7 * t.flatPast[k])));
            if (t.thickOld[k] > 0) hotOld[k] = (float) (Math.min(1, t.thickOld[k] / 400) * Math.exp(-t.ageOld[k] / TAU_L_MYR));
        }
        // (heat spreads through the lithosphere: about 100 km)
        PlanetMap.blur(hotNow, 2, 2);
        PlanetMap.blur(hotOld, 2, 2);
        for (int k = 0; k < N; k++) {
            hotNow[k] = landC[k] ? (float) (H_HOT * hotNow[k]) : 0f;
            hotOld[k] = landC[k] ? (float) (H_HOT * hotOld[k]) : 0f;
        }
        // ---- active continental rifts: syn-rift subsidence of the rift floor
        for (int k = 0; k < N; k++) {
            int e = t.sRift[k];
            if (e < 0 || t.dRift[k] >= 200 || !landC[k]) continue;
            double g = Math.min(1.5, Math.max(0.4, -t.eConv[e] / 10));
            double d = t.dRift[k];
            double beta = 1 + 0.35 * Math.min(1, g) * Math.exp(-(d / 40) * (d / 40));
            riftSub[k] = (float) initial(beta);
        }
        // ---- plume swells (Sleep 1990)
        for (double[] h : t.plumes) {
            double rad = h[4], e = h[5];
            t.near(new double[]{h[0], h[1], h[2]}, 2.3 * rad, (k, d) -> swell[k] += (float) (e * Math.exp(-(d / rad) * (d / rad))));
        }
        dynamicTopography();
        if (!first) swellsAndBasins(landC);
        tectonothermalAge();
        for (int k = 0; k < N && !first; k++) {
            float f = (float) (1 - Math.exp(-t.dCoast[k] / SHORE_KM));
            hotNow[k] *= f;
            dynamic[k] *= f;
            swell[k] *= f;
        }
        for (int k = 0; k < N; k++) {
            if (!landC[k]) continue;
            double old = eRef + hotOld[k] - Math.max(marginSub[k], aulaSub[k]);
            platformOld[k] = (float) Math.max(1, old);
            platform[k] = (float) Math.max(1, old + hotNow[k] + dynamic[k] + swell[k] - riftSub[k]);
        }
    }

    /** Surface change (m) over [t0, t1] (Myr) of the young parts: back-arc heat, dynamic topography, swells, rift floors. */
    void surface(double t0, double t1, float[] out) {
        double now = overlap(t0, t1, -PlanetTectonics.ACTIVE_MYR, 0) / PlanetTectonics.ACTIVE_MYR;
        double hot = overlap(t0, t1, -PlanetTectonics.HOT_MYR, 0) / PlanetTectonics.HOT_MYR;
        if (now <= 0 && hot <= 0) return;
        for (int k = 0; k < N; k++)
            if (platform[k] > 0) out[k] += (float) (now * (dynamic[k] + hotNow[k] - riftSub[k]) + hot * swell[k]);
    }

    private static double overlap(double a0, double a1, double b0, double b1) {
        return Math.max(0, Math.min(a1, b1) - Math.max(a0, b0));
    }

    /** Slab-driven dynamic topography on a coarse grid (stride 8), interpolated to the grid. */
    private void dynamicTopography() {
        final int S = 8, cw = GW / S, ch = (GH + S - 1) / S, M = cw * ch;
        double[] src = new double[M];
        double[] v = new double[3];
        for (int i = 0; i < t.nEdge; i++) {
            if (t.eType[i] != PlanetTectonics.CONVERGENT || t.eUpper[i] < 0) continue;
            double conv = Math.max(0, t.eConv[i]);
            if (conv <= 0) continue;
            double w = conv * PlanetTectonics.CELL_KM * (t.subduction(i) ? 1.0 : 0.5);
            int up = t.eUpper[i];
            double[] m = t.mid(i);
            double sg = up == t.eA[i] ? 1 : -1;
            // the slab lies under the upper plate: 500 km behind the trench, away from it
            double[] n = {-sg * t.eN[3 * i], -sg * t.eN[3 * i + 1], -sg * t.eN[3 * i + 2]};
            double[] p = PlanetOrogeny.step(m, n, 500);
            int k = PlanetTectonics.cellOf(p);
            int g = k / GW, c = k % GW;
            src[Math.min(ch - 1, g / S) * cw + Math.min(cw - 1, c / S)] += w;
        }
        double[][] pos = new double[M][];
        double[] area = new double[M];
        for (int g = 0; g < ch; g++)
            for (int c = 0; c < cw; c++) {
                int k = Math.min(GH - 1, g * S + S / 2) * GW + Math.min(GW - 1, c * S + S / 2);
                pos[g * cw + c] = t.vec(k);
                area[g * cw + c] = Math.max(0, t.cosLat[k / GW]);
            }
        final double sig = DYN_SIGMA_KM / PlanetTectonics.R_KM, cut = Math.cos(Math.min(Math.PI, 4 * sig));
        double[] f = new double[M];
        int[] srcIdx = IntStream.range(0, M).filter(q -> src[q] > 0).toArray();
        IntStream.range(0, M).parallel().forEach(q -> {
            double[] a = pos[q];
            double s = 0;
            for (int j : srcIdx) {
                double[] b = pos[j];
                double cd = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
                if (cd < cut) continue;
                double th = Math.acos(Math.min(1, cd)) / sig;
                s += src[j] * Math.exp(-0.5 * th * th);
            }
            f[q] = s;
        });
        double sw = 0, m1 = 0, m2 = 0;
        for (int q = 0; q < M; q++) {
            sw += area[q];
            m1 += area[q] * f[q];
        }
        m1 /= sw;
        for (int q = 0; q < M; q++) m2 += area[q] * (f[q] - m1) * (f[q] - m1);
        double sd = Math.sqrt(m2 / sw);
        if (!(sd > 0)) return;
        float[] h = new float[M];
        for (int q = 0; q < M; q++) h[q] = (float) Math.max(-1000, Math.min(900, -DYN_RMS * (f[q] - m1) / sd));
        for (int g = 0; g < GH; g++) {
            double fy = (g + 0.5) / S - 0.5;
            int y0 = (int) Math.floor(fy);
            double ty = fy - y0;
            int ya = Math.max(0, Math.min(ch - 1, y0)), yb = Math.max(0, Math.min(ch - 1, y0 + 1));
            for (int c = 0; c < GW; c++) {
                double fx = (c + 0.5) / S - 0.5;
                int x0 = (int) Math.floor(fx);
                double tx = fx - x0;
                int xa = Math.floorMod(x0, cw), xb = Math.floorMod(x0 + 1, cw);
                dynamic[g * GW + c] = (float) ((h[ya * cw + xa] * (1 - tx) + h[ya * cw + xb] * tx) * (1 - ty)
                        + (h[yb * cw + xa] * (1 - tx) + h[yb * cw + xb] * tx) * ty);
            }
        }
    }

    /**
     * The continents' share of the dynamic topography. The freeboard is the height stable continents stand at, whatever
     * the mantle does under them on average, so the mean over the land is taken out. Shorter than the slabs' field, the
     * mantle's small-scale convection holds up swells and draws down basins about 1,000 km across with an amplitude of
     * several hundred metres to a kilometre (residual depths of the oceans: Hoggard, White and Al-Attar 2016; the basins
     * and swells of Africa: Holmes 1965, Burke and Gunnell 2008): a random field of that size.
     */
    private void swellsAndBasins(boolean[] land) {
        // (the slabs' field comes from a grid eight times coarser, in flat facets)
        PlanetMap.blur(dynamic, 5, 5);
        FastNoiseLite n = PlanetTectonics.noise((int) (t.seed ^ (t.seed >>> 32)) ^ 0x5A17, (float) (PlanetMap.KM_PER_CELL / SWELL_KM), 2);
        double s = 0, w = 0;
        for (int k = 0; k < N; k++) {
            if (!land[k]) continue;
            dynamic[k] += (float) (SWELL_RMS * 3.2 * t.noiseAt(n, k, 0));
            double a = Math.max(0, t.cosLat[k / GW]);
            s += a * dynamic[k];
            w += a;
        }
        if (!(w > 0)) return;
        float m = (float) (s / w);
        for (int k = 0; k < N; k++) if (land[k]) dynamic[k] -= m;
    }

    /** The last event that reset each continental cell's lithosphere (Myr ago); cratons 2,500 Myr. */
    private void tectonothermalAge() {
        for (int k = 0; k < N; k++) {
            if (t.block[k] == 0) continue;
            double a = 2500;
            if (t.paleoSrc != null && t.paleoSrc[k] >= 0 && t.paleoD[k] < 300) a = Math.min(a, t.paleo.get(t.paleoSrc[k])[0]);
            if (t.thickOld[k] > 50) a = Math.min(a, t.ageOld[k]);
            if (t.ageFlank[k] > 0 && t.dCoast[k] < 300) a = Math.min(a, t.ageFlank[k]);
            if (t.weak[k] == 2) a = Math.min(a, t.ageFailed != null && t.ageFailed[k] > 0 ? t.ageFailed[k] : 150);
            boolean belt = t.colFlux[k] > 0
                    && PlanetTectonics.colProfile(t.colS[k], t.colFlux[k] * t.colT[k], t.colDt[k], t.colCap[k]) > 2000;
            if (belt || t.thickNow[k] > 20 || t.thickInv[k] > 20 || t.flatNow[k] > 0.05 || swell[k] > 150 || riftSub[k] > 50
                    || hotNow[k] > 300) a = 0;
            thermoAge[k] = (float) a;
        }
    }

}
