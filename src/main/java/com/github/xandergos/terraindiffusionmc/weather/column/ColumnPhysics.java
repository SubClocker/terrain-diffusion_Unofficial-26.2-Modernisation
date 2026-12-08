package com.github.xandergos.terraindiffusionmc.weather.column;

import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;

/**
 * WP2 S1: the physical column of one 3 km cell, integrated in model time τ (decision D1: τ = 72 × overworld-clock time,
 * so every time constant below is the real one). Pure Java, no Minecraft, no allocation on the step path.
 *
 * <p>What it simulates (labels as in PLAN §0):
 * <ul>
 *   <li><b>Simulated</b>: the surface energy balance with force-restore soil temperature (Deardorff 1978; Noilhan &amp;
 *   Planton 1989), the convective mixed layer as a slab (Lilly 1968; Tennekes 1973; CLASS, Vilà-Guerau de Arellano et
 *   al. 2015): depth h, θ_m, q_m, entrainment against the jump at h; the residual layer left by the evening collapse
 *   (h_res, θ_res, its stratification g_res, q_res), each level brought back toward the free troposphere by the
 *   large-scale flow; the stable night layer (depth h_s, heat deficit Q with its drained part, the well-mixed cooling of
 *   a fog, humidity q_s), which a day too weak to mix it out keeps; its clear-air longwave flux divergence; fog-top
 *   longwave cooling; cold-air drainage from the valley sidewalls (their own skin), terrain blocking of the wind by the
 *   relief (Froude number); dew, fog water by saturation adjustment; the soil's daily and seasonal heat stores, with
 *   the latent heat of the soil water's freezing (zero curtain) and conduction from the deep soil.</li>
 *   <li><b>Closure</b>: Louis (1979) bulk transfer with stability, entrainment ratio β = 0.2 plus the shear term,
 *   Zilitinkevich (1972) equilibrium night-layer depth with the constant f of D2 (neutral-stable interpolation of
 *   Zilitinkevich &amp; Mironov 1996), the night layer's clear-air emissivity from the emission kernel of the downwelling
 *   longwave (Garratt &amp; Brost 1981; André &amp; Mahrt 1982), fog-top cooling mixed through the fog (Duynkerke 1999;
 *   Nakanishi 2000), the dividing streamline (Sheppard 1956) for the relief's blocking, Prata (1996) clear-sky emissivity,
 *   with the emission-weighted departure of the lowest 1.5 km from the standard lapse rate (inversions radiate down),
 *   the Jarvis/Noilhan-Planton stomatal temperature factor (dormant cold vegetation),
 *   two-stream cloud transmission T = 1/(1 + 0.75(1−g)τ), cloud and fog emissivity (Stephens 1978), Lacis &amp; Hansen
 *   (1974) water-vapour absorption, the topographic amplification factor of valley cooling (Whiteman 1990), the
 *   evaporation of falling rain into the layer, the advective replacement of the column's moisture by the air mass
 *   (booked as an advection term: S1 has no horizontal transport, S3 replaces it), the residual layer's radiative
 *   cooling and its return to the air mass by advection above the surface layer and subsidence, Kunkel (1984)
 *   visibility.</li>
 *   <li><b>Diagnosed</b>: T2/q2 (Monin-Obukhov surface layer), the cloud base (exact LCL of the mixed or residual layer,
 *   Romps 2017), fog fraction and top.</li>
 * </ul>
 * Inputs that are still legacy in S1 (until S2-S4): the cloud layers, the rain rate, the 10 m wind, the air mass
 * (daily-mean temperature and humidity) and the free troposphere above the boundary layer.
 */
public final class ColumnPhysics {
    private ColumnPhysics() {}

    public static final double SIGMA = 5.670374e-8, KARMAN = 0.4;
    /** D2: one Coriolis parameter everywhere (s⁻¹). */
    public static final double F0 = 1.0e-4;
    /** Entrainment ratio of the buoyancy flux (closure, CLASS default). */
    public static final double BETA_ENT = 0.2;
    /** Length of the model day (s): the period of the force-restore wave. */
    public static final double DAY_S = 86400.0;
    /**
     * The soil's daily layer (daily damping depth {@value #SOIL_D1_M} m) exchanges heat by conduction with the soil at
     * {@value #SOIL_DEEP_M} m, which follows the climatological ground temperature (the forcing's tDeepClimC; a
     * 3-week spell reaches it damped to ~5 %, so it is a fixed reservoir on synoptic times): see {@link #deepRelaxS}.
     */
    public static final double SOIL_D1_M = 0.12, SOIL_DEEP_M = 0.5;
    /**
     * Clear-sky radiative cooling of the mixed and residual layers (K/s, ~1.5 K per day). The residual layer is brought
     * back to its air mass by the large-scale flow on the time of {@link #residualRelaxS}: horizontal advection by
     * the wind above the surface layer and the flushing by subsidence. (Before: 2×τ_adv of the 10 m wind, ~3.5 days
     * in calm weather, which left every calm residual layer ~5 K below its air mass.)
     */
    public static final double RES_COOLING = 1.5 / DAY_S;
    /**
     * Length scale (m) of the air mass's horizontal anomalies that advection replaces (closure, also behind the moisture
     * and cold-pool replacement time τ_adv = L/U).
     */
    public static final double L_ADV = 3.0e5;
    /**
     * Ratio of the wind above the surface layer (≈ geostrophic) to the 10 m wind over land: the 10 m wind is about half
     * of it by day and less at night (surface drag and the nocturnal decoupling; e.g. Stull 1988, ch. 6 and 12).
     */
    public static final double U_ABOVE_RATIO = 2.0;
    /**
     * Height scale (m) of the emission weighting of the clear-sky downwelling longwave: the bulk of it comes from the
     * lowest few hundred metres (water-vapour emission; e.g. Ohmura 2001). Closure.
     */
    public static final double LW_EMIT_Z = 300.0;
    /** Latent heat of fusion (J/kg), the soil's volumetric water content at field capacity (m³/m³). */
    public static final double LF = 3.34e5, THETA_FC = 0.30;
    /** Smallest wind of the bulk formulae (m/s): sub-grid meandering motions keep some exchange in calm nights. */
    public static final double U_MIN = 0.7;
    /** Fog: visibility (m) at and below which the fraction is 1; above {@link #VIS_CLEAR} it is 0. */
    public static final double VIS_FOG = 200.0, VIS_CLEAR = 1000.0;
    /** The climate closure of the free troposphere: on/off (tests), its time (s) and bound (K). */
    public static boolean CLOSURE = true;
    public static double CLOSURE_S = 5 * DAY_S, OFF_MAX = 5.0;
    /** Substep of the surface/BL integration (s of τ). */
    public static final double SUB_S = 300.0;

    // ------------------------------------------------------------------
    // Inputs of one cell for one step (scratch; one per thread)
    // ------------------------------------------------------------------

    /** The forcing of one cell over one step. Temperatures °C, humidities kg/kg, heights m, fluxes W/m². */
    public static final class Forcing {
        // static surface
        public double groundM, tpiM, z0M = 0.1, albedoBare = 0.2, soilBeta = 0.5, inertia = 1500;
        public boolean sea;
        // slow climate
        public double tDeepClimC;        // climatological daily-mean ground temperature today (deep soil target)
        public double sstC = Double.NaN; // sea surface temperature (sea cells)
        public double snowCover;         // 0..1 (climatological proxy until S7)
        // synoptic (legacy until S2-S4)
        public double tRefC;             // the air mass's daily-mean temperature at the ground
        public double rhAirMass;         // the air mass's relative humidity at tRefC (0..1)
        public double gammaFt = 0.0035;  // dθ/dz of the free troposphere above the boundary layer (K/m)
        public double rhFt = 0.5;        // relative humidity of the free troposphere (0..1)
        public double wind10 = 4;        // 10 m wind speed (m/s)
        public double low, mid, high;    // cloud layers 0..1
        public double rainMmH;
        public double divergence = 2e-6; // large-scale horizontal divergence (1/s): subsidence w = −D z (stub until S2)
        // sun (D3: the climate sun of the place)
        public double sunSin;            // sin of the sun's altitude (≤ 0 at night)
        public double swClear;           // clear-sky global irradiance on a horizontal surface (W/m²)
        public double phiDeg = 45;       // effective latitude (for the stratosphere temperature)

        public double pGroundHpa() { return Thermo.pressure(Math.max(-400, groundM)); }
    }

    // ------------------------------------------------------------------
    // State of n cells (structure of arrays)
    // ------------------------------------------------------------------

    /** Prognostic state (and the last step's diagnostics) of n cells. θ in K, q in kg/kg, T in °C, heights above ground. */
    public static final class State {
        public final int n;
        // soil / surface
        // (tsW: the skin of the valley's sidewalls at night, the slopes the cold air drains from)
        public final double[] ts, td, tsW;
        // mixed layer (h = 0 at night)
        public final double[] h, thm, qm;
        // residual layer (hRes = 0: none): depth, mean θ, its stratification dθ/dz (K/m), humidity
        public final double[] hRes, thRes, gRes, qRes;
        // stable night layer: depth, heat deficit (K·m) with the surface-concentrated shape, the part of it brought by
        // cold-air drainage (K·m), the well-mixed cooling of the whole layer (K, fog-top cooling), humidity (total water)
        public final double[] hS, qDef, qDrain, dMix, qS;
        // climate closure of the free troposphere: offset (K) and the 1-day running mean of T2 it tracks
        public final double[] ftOff, t2Ema;
        // frozen fraction (0..1) of the water in the soil's daily layer (latent store of the zero curtain)
        public final double[] frz;
        // diagnostics of the last step
        public final double[] t2, q2, sens, lat, gflux, rnet, swDown, lwDown, ustar, fog, fogTop, lcl, invDTheta,
                surfInv, lwp, resid;

        public State(int n) {
            this.n = n;
            ts = new double[n]; td = new double[n]; tsW = new double[n]; h = new double[n]; thm = new double[n]; qm = new double[n];
            hRes = new double[n]; thRes = new double[n]; gRes = new double[n]; qRes = new double[n]; hS = new double[n];
            qDef = new double[n]; qDrain = new double[n]; dMix = new double[n];
            qS = new double[n]; ftOff = new double[n]; frz = new double[n]; t2Ema = new double[n]; t2 = new double[n]; q2 = new double[n]; sens = new double[n]; lat = new double[n];
            gflux = new double[n]; rnet = new double[n]; swDown = new double[n]; lwDown = new double[n]; ustar = new double[n];
            fog = new double[n]; fogTop = new double[n]; lcl = new double[n]; invDTheta = new double[n]; surfInv = new double[n];
            lwp = new double[n]; resid = new double[n];
        }
    }

    // ------------------------------------------------------------------
    // Initial state
    // ------------------------------------------------------------------

    /** A neutral evening-like start: soil at the air mass's mean, no mixed layer, a 1 km residual layer. */
    public static void init(State s, int k, Forcing f) {
        double pg = f.pGroundHpa();
        double t = f.sea && !Double.isNaN(f.sstC) ? f.sstC : f.tRefC;
        s.ts[k] = t;
        s.tsW[k] = t;
        s.td[k] = f.sea ? t : 0.5 * (f.tRefC + f.tDeepClimC);
        double th = Thermo.theta(f.tRefC + Thermo.T0, pg);
        double q = Thermo.qFromRh(f.rhAirMass, f.tRefC, pg);
        s.h[k] = 0;
        s.thm[k] = th;
        s.qm[k] = q;
        s.hRes[k] = 1000;
        s.thRes[k] = th + f.gammaFt * 500;
        s.gRes[k] = f.gammaFt;
        s.qRes[k] = q;
        s.hS[k] = 50;
        s.qDef[k] = 0;
        s.qDrain[k] = 0;
        s.dMix[k] = 0;
        s.qS[k] = q;
        s.t2[k] = f.tRefC;
        s.q2[k] = q;
        s.ftOff[k] = 0.0;
        s.t2Ema[k] = f.tRefC;
        s.frz[k] = !f.sea && s.td[k] < 0 ? 1 : 0;
    }

    // ------------------------------------------------------------------
    // Profiles above the mixed layer
    // ------------------------------------------------------------------

    /** θ (K) of the free troposphere at height z above the ground (the air mass's mean θ at the ground + γ z). */
    static double thetaFt(Forcing f, double thG, double z) { return thG + f.gammaFt * z; }

    /**
     * θ of the residual layer at height z: its mean θ_res at mid-depth with the stratification g_res it keeps. The layer
     * left by the evening collapse is neutral; the large-scale flow brings each level back toward the free troposphere
     * at that level (see the relaxation in {@link #substep}), so it takes on the free troposphere's lapse rate on the
     * time of {@link #residualRelaxS}: by sunrise a summer residual layer is weakly stable (~1-3 K/km, Stull 1988
     * §1.5, §11.1), which is what the morning mixed layer has to grow into.
     */
    static double thetaRes(State s, int k, double z) { return s.thRes[k] + s.gRes[k] * (z - 0.5 * s.hRes[k]); }

    /** θ above the convective layer at height z (stable remnant, residual layer, free troposphere). */
    static double thetaAbove(State s, int k, Forcing f, double thG, double z) {
        double ft = thetaFt(f, thG, z);
        double hr = s.hRes[k];
        double base = hr > 0 && z < hr ? thetaRes(s, k, z) : ft;
        double hs = s.hS[k];
        if (hs > 0 && z < hs && (s.qDef[k] > 0 || s.dMix[k] > 0)) {
            double top = hr > 0 && hs <= hr ? thetaRes(s, k, hs) : thetaFt(f, thG, hs);
            double dT = 3 * s.qDef[k] / hs;
            return Math.min(base, top - dT * (1 - z / hs) * (1 - z / hs) - s.dMix[k]);
        }
        return base;
    }

    /** dθ/dz (K/m) of {@link #thetaAbove} at z (one-sided difference). */
    static double gammaAbove(State s, int k, Forcing f, double thG, double z) {
        return Math.max(0, (thetaAbove(s, k, f, thG, z + 25) - thetaAbove(s, k, f, thG, z)) / 25.0);
    }

    static double qAbove(State s, int k, Forcing f, double z, double qFt) {
        if (s.hS[k] > 0 && z < s.hS[k]) return s.qS[k];
        if (s.hRes[k] > 0 && z < s.hRes[k]) return s.qRes[k];
        return qFt;
    }

    // ------------------------------------------------------------------
    // One step
    // ------------------------------------------------------------------

    /** Scratch of the step (per thread). */
    public static final class Scratch {
        double hFlux, leFlux, ust, rib;
    }

    /**
     * Advances cell k by dt seconds of model time under forcing f, in substeps of ≤ {@link #SUB_S}.
     */
    public static void step(State s, int k, Forcing f, double dt, Scratch w) {
        int n = Math.max(1, (int) Math.ceil(dt / SUB_S));
        double h = dt / n;
        for (int i = 0; i < n; i++) substep(s, k, f, h, w);
        diagnose(s, k, f);
        // climate closure (the stand-in for L2's corrected θ850, PLAN §5): the free troposphere's offset follows the gap
        // between the air mass's daily mean (calibrated on the maps) and the column's own 1-day mean T2, over 5 days
        s.t2Ema[k] += Math.min(1, dt / DAY_S) * (s.t2[k] - s.t2Ema[k]);
        if (CLOSURE) s.ftOff[k] = Math.max(-OFF_MAX, Math.min(OFF_MAX, s.ftOff[k] + dt / CLOSURE_S * (f.tRefC - s.t2Ema[k])));
    }

    private static void substep(State s, int k, Forcing f, double dt, Scratch w) {
        double pg = f.pGroundHpa();
        double pi = Math.pow(pg / 1000.0, Thermo.KAPPA);
        double thG = Thermo.theta(f.tRefC + Thermo.T0, pg) + s.ftOff[k];    // free troposphere extrapolated to the ground
        double qAir = Thermo.qFromRh(f.rhAirMass, f.tRefC, pg);
        double rho = pg * 100.0 / (Thermo.RD * (f.tRefC + Thermo.T0));
        boolean day = s.h[k] > 0;

        // --- near-surface air the surface exchanges with: the mixed layer (10 m) by day, the stable layer (2 m) by night
        double zr, thA, qA;
        if (day) { zr = 10; thA = s.thm[k]; qA = s.qm[k]; }
        else { zr = 2; thA = stableTheta(s, k, f, thG, 2); qA = s.qS[k]; }
        double tA = thA * pi - Thermo.T0;

        // --- radiation
        double sw = shortwaveDown(f, s.q2[k], s.lwp[k]);
        double alb = albedo(f);
        double baseLowM = Math.max(50, s.lcl[k] > 0 ? s.lcl[k] : 1000);
        // clear-sky emission comes from the lowest few hundred metres, not from the screen level alone: Prata's formula is
        // fitted to screen-level T over ordinary lapse rates, so the profile's departure from the standard lapse rate,
        // weighted by where the emission comes from, is added (an inversion's warm air radiates down to the ground)
        double tEm = tA + emissionAnomaly(s, k, f, thG, pi, tA, day);
        double qClr = Math.min(qA, Thermo.qsat(tA, pg));
        double lwClr = longwaveDown(tEm, qClr, pg, f.low, f.mid, f.high, baseLowM, 0);
        // fog at the ground (grey body of emissivity ε_f(LWP), Stephens 1978) radiates at its own temperature, the 2 m air's
        double ef = s.lwp[k] > 0 ? fogEmissivity(s.lwp[k]) : 0;
        double lwd = ef > 0 ? (1 - ef) * lwClr + ef * SIGMA * Math.pow(tA + Thermo.T0, 4) : lwClr;
        double eps = f.sea ? 0.98 : 0.97;

        // --- terrain blocking at night (valleys and ridges, relief D = |TPI|): the wind above the surface layer can lift air
        // through a height U/N only (Sheppard 1956; dividing streamline, Snyder et al. 1985), so the share of the relief
        // below it, max(0, 1 − Fr) with Fr = U/(N D), keeps its cold air: a valley's pool is not ventilated, its floor is
        // sheltered from the wind and the slopes' cold air drains into it; with Fr ≥ 1 the flow sweeps the relief.
        // N from the night profile over the relief, at least that of the free troposphere.
        double trap = 0, relief = Math.abs(f.tpiM);
        if (!day && relief > 1 && !f.sea) {
            double zTop = Math.min(relief, 1500);
            double dth = Math.max(f.gammaFt * zTop, stableTheta(s, k, f, thG, zTop) - thA);
            double nBv = Math.sqrt(Thermo.G / thA * dth / zTop);
            trap = Math.max(0, 1 - U_ABOVE_RATIO * Math.max(U_MIN, f.wind10) / (nBv * relief));
        }
        // --- bulk exchange coefficients (Louis 1979); a valley floor under its trapped pool keeps only the share of the
        // wind not blocked (the sub-grid meandering minimum U_MIN stays)
        double uOpen = Math.max(U_MIN, f.wind10 * (day ? 1.0 : Math.log(zr / f.z0M) / Math.log(10.0 / f.z0M)));
        double u = f.tpiM < 0 ? Math.max(U_MIN, uOpen * (1 - trap)) : uOpen;
        double z0h = f.sea ? f.z0M : f.z0M / 10.0;
        double lnM = Math.log(zr / f.z0M), lnH = Math.log(zr / z0h);
        double tsK = s.ts[k] + Thermo.T0;
        double thS = tsK / pi;
        double rib = Thermo.G * zr * (thA - thS) / (thA * u * u);
        double cn = KARMAN * KARMAN / (lnM * lnH);
        double fh, fm;
        if (rib < 0) {
            double c = 75.0 * cn * Math.sqrt(-rib * zr / f.z0M);
            fh = 1 - 15 * rib / (1 + c);
            fm = 1 - 10 * rib / (1 + c);
        } else {
            // long-tail stable functions (Beljaars 1995 practice): turbulence under strong inversions never vanishes
            fh = 1.0 / (1 + 10 * rib);
            fm = 1.0 / (1 + 10 * rib);
        }
        double ch = cn * fh, ust = KARMAN * u / lnM * Math.sqrt(fm);
        // evaporation: aerodynamic resistance in series with the surface (stomatal) resistance, Noilhan & Planton 1989
        // (R_smin 60 s/m, LAI 2, light factor F1, soil factor = soilBeta); a wet surface (rain) evaporates freely
        double ra = 1.0 / Math.max(1e-4, ch * u);
        double rs;
        if (f.sea || f.rainMmH > 0.1) rs = 0;
        else {
            double swNow = shortwaveDown(f, s.q2[k], s.lwp[k]);
            double ff = 0.0055 * swNow, f1 = (ff + 60.0 / 5000.0) / (1 + ff);
            // F4: air-temperature stress (Jarvis 1976 in Noilhan & Planton 1989), 1 − 0.0016 (298 − T_a)²: stomata close
            // in the cold (dormant winter vegetation transpires nothing below ~0 °C), barely matters above ~15 °C
            double f4 = Math.max(0.012, 1 - 0.0016 * Math.pow(Math.min(0, tA + Thermo.T0 - 298.0), 2));
            rs = Math.min(5000.0, 60.0 / (2.0 * f1 * f4 * Math.max(0.02, f.soilBeta)));
        }
        double bVeg = ra / (ra + rs);
        // bare soil: surface humidity h_u = ½(1 − cos(π w/w_fc)) (Noilhan & Planton 1989), so dry ground barely evaporates
        double veg = f.sea ? 1 : clamp01(1.25 * f.soilBeta), hu = 0.5 * (1 - Math.cos(Math.PI * Math.min(1, f.soilBeta / 0.75)));
        if (f.rainMmH > 0.1) { veg = 1; bVeg = 1; }

        // --- surface temperature: implicit linearised force-restore (land), prescribed (sea)
        double hF, leF, gUsed, rn;
        double qsS = Thermo.qsat(s.ts[k], pg);
        double dqs = qsS * 17.67 * 243.5 / Math.pow(s.ts[k] + 243.5, 2);
        double cH = rho * Thermo.CP * ch * u, cE = rho * Thermo.LV * ch * u;
        double lwUp = eps * SIGMA * Math.pow(tsK, 4) + (1 - eps) * lwd;
        rn = (1 - alb) * sw + lwd - lwUp;
        hF = cH * (tsK - thA * pi);
        leF = latent(cE, qsS, qA, veg, bVeg, hu);
        if (f.sea) {
            double sst = Double.isNaN(f.sstC) ? f.tRefC : f.sstC;
            s.ts[k] = sst; s.td[k] = sst;
            tsK = sst + Thermo.T0;
            qsS = Thermo.qsat(sst, pg);
            lwUp = eps * SIGMA * Math.pow(tsK, 4) + (1 - eps) * lwd;
            rn = (1 - alb) * sw + lwd - lwUp;
            hF = cH * (tsK - thA * pi);
            leF = cE * (qsS - qA);
            gUsed = rn - hF - leF;
        } else {
            // implicit force-restore step solved by Newton iteration on the full (non-linear) balance, so that the
            // ground heat flux that warms the soil is exactly Rn - H - LE at the new skin temperature
            double ct = 2 * Math.sqrt(Math.PI) / (f.inertia * Math.sqrt(DAY_S));
            double om = 2 * Math.PI / DAY_S;
            double ts0 = s.ts[k], tsN = ts0;
            for (int it = 0; it < 6; it++) {
                double tk = tsN + Thermo.T0, qn = Thermo.qsat(tsN, pg);
                double dq = qn * 17.67 * 243.5 / Math.pow(tsN + 243.5, 2);
                double lwu = eps * SIGMA * Math.pow(tk, 4) + (1 - eps) * lwd;
                double gN = (1 - alb) * sw + lwd - lwu - cH * (tk - thA * pi) - latent(cE, qn, qA, veg, bVeg, hu);
                double dF = 4 * eps * SIGMA * tk * tk * tk + cH + cE * (qn > qA ? veg * bVeg + (1 - veg) * hu : 1) * dq;
                double res = tsN - ts0 - dt * (ct * gN - om * (tsN - s.td[k]));
                double d = res / (1 + dt * ct * dF + dt * om);
                tsN -= d;
                if (Math.abs(d) < 1e-6) break;
            }
            boolean melt = f.snowCover > 0.5 && tsN > 0;
            if (melt) tsN = 0;                                              // melting snow holds the surface at 0 °C
            s.ts[k] = tsN;
            tsK = s.ts[k] + Thermo.T0;
            qsS = Thermo.qsat(s.ts[k], pg);
            lwUp = eps * SIGMA * Math.pow(tsK, 4) + (1 - eps) * lwd;
            rn = (1 - alb) * sw + lwd - lwUp;
            hF = cH * (tsK - thA * pi);
            leF = latent(cE, qsS, qA, veg, bVeg, hu);
            gUsed = rn - hF - leF;                                          // (with melt: the melt takes the rest)
            // what is left of the soil equation after the iteration, in W/m² (the closure test reads it)
            s.resid[k] = melt ? 0 : ((tsN - ts0) / dt + om * (tsN - s.td[k])) / ct - gUsed;
            soilLayer(s, k, f, dt * ((s.ts[k] - s.td[k]) / DAY_S + (f.tDeepClimC - s.td[k]) / deepRelaxS(f)));
        }
        if (f.sea) s.resid[k] = 0;
        s.sens[k] = hF; s.lat[k] = leF; s.gflux[k] = gUsed; s.rnet[k] = rn; s.swDown[k] = sw; s.lwDown[k] = lwd;
        s.ustar[k] = ust;
        w.hFlux = hF; w.leFlux = leF; w.ust = ust; w.rib = rib;

        double wth = hF / (rho * Thermo.CP) / pi;                           // kinematic θ flux (K m/s)
        double wq = leF / (rho * Thermo.LV);                                // kinematic q flux (kg/kg m/s)
        double wthv = wth + 0.61 * thA * wq;
        double qFt = Thermo.qFromRh(f.rhFt, f.tRefC - 6.5e-3 * 1500, pg - 150);   // free-tropospheric humidity

        // rain falling through the layer evaporates into it (closure until S4): moistens and cools toward saturation
        double rainK = f.rainMmH > 0.05 ? Math.min(1.0, f.rainMmH / 2.0) / 3600.0 : 0;
        // advective replacement of the column's moisture by the air mass (booked; S3's transport replaces it)
        double tauAdv = Math.max(4 * 3600.0, Math.min(48 * 3600.0, L_ADV / Math.max(2.0, f.wind10)));

        if (day) {
            // --- convective mixed layer (CLASS)
            double hh = s.h[k];
            double dth = thetaAbove(s, k, f, thG, hh) - s.thm[k];
            double dq = qAbove(s, k, f, hh, qFt) - s.qm[k];
            double we;
            if (dth <= 0.05) {
                we = encroach(s, k, f, thG, hh) / dt;                        // growing through air no warmer than the layer
                dth = 0.05;
            } else {
                double shear = 5.0 * ust * ust * ust * s.thm[k] / (Thermo.G * Math.max(hh, 50));
                we = Math.max(0, (BETA_ENT * wthv + shear) / dth);
            }
            we = Math.min(we, 0.5);
            double ws = -f.divergence * hh;
            double hNew = Math.max(30, hh + dt * (we + ws));
            double thmNew = s.thm[k] + dt * ((wth + we * dth) / hh - RES_COOLING);   // + clear-air radiative cooling
            double qmNew = s.qm[k] + dt * (wq + we * dq) / hh;
            qmNew += dt * (qAir - qmNew) / tauAdv;
            if (rainK > 0) {
                double tm = thmNew * pi - Thermo.T0, dqr = rainK * dt * Math.max(0, Thermo.qsat(tm, pg) - qmNew);
                qmNew += dqr;
                thmNew -= Thermo.L_OVER_CP * dqr / pi;
            }
            s.h[k] = hNew; s.thm[k] = thmNew; s.qm[k] = Math.max(1e-5, qmNew);
            if (hNew >= s.hS[k]) { s.hS[k] = 0; s.qDef[k] = 0; s.qDrain[k] = 0; s.dMix[k] = 0; }
            s.tsW[k] = s.ts[k];
            if (hNew >= s.hRes[k]) { s.hRes[k] = 0; }
            if (wthv < 0 && rn < 0) collapse(s, k, f, thG);                // evening: the convective layer dies
        } else {
            // --- stable night layer
            // (1) the floor's own surface flux, implicit in Q: the 2 m air the flux is computed from cools by
            // (3/h)(1−2/h)²·ΔQ, so with wth = ch·u·(θs − θa) the explicit step (loop gain dt·ch·u·c up to > 2 just after
            // the evening collapse) would overshoot and flip H back and forth; the implicit form never pushes θ(2 m)
            // past θ_skin. Where the air is warmer than the ground the flux heats the layer: first its shaped deficit,
            // then the well-mixed part.
            double hsE = Math.max(10, s.hS[k]), cQ = 3.0 / hsE * Math.pow(1 - 2.0 / hsE, 2);
            double dQ = -dt * wth / (1 + dt * ch * u * cQ);
            s.qDef[k] += dQ;
            if (s.qDef[k] < 0) { s.dMix[k] = Math.max(0, s.dMix[k] + s.qDef[k] / hsE); s.qDef[k] = 0; }
            // (2) cold-air drainage (Whiteman 1990, topographic amplification factor TAF): every unit of terrain loses
            // about as much heat to the air as a unit of plain, so the air of a valley, with less volume per unit of floor,
            // cools TAF times as fast. The sidewalls' share (TAF − 1) reaches the floor's column as the katabatic flow
            // (Prandtl 1942 slope flow), insofar as the relief traps it (share `trap`, above): air cooled on the slopes,
            // which do not pool it, so their flux is the one of their own skin (tsW: the same force-restore balance under
            // the same sky, one implicit linearised step) against the air without the drained deficit. On a ridge
            // (TAF < 1) the same flow takes away the share 1 − TAF of the air its own surface cools.
            double taf = topoAmplification(f.tpiM), wthDrain = 0;
            if (taf < 1 && trap > 0) {
                s.tsW[k] = s.ts[k];
                if (wth < 0) {
                    double dD = Math.max(-s.qDef[k], -dt * (1 - taf) * trap * -wth);
                    wthDrain = -dD / dt;
                    s.qDef[k] += dD;
                    s.qDrain[k] += dD;
                }
            } else if (taf > 1 && trap > 0) {
                double thAW = thA + s.qDrain[k] * cQ;                       // the 2 m air without the drained deficit
                double twK = s.tsW[k] + Thermo.T0, qw = Thermo.qsat(s.tsW[k], pg), tw3 = twK * twK * twK;
                // the slopes' own exchange coefficient (Louis 1979, as above) in their own stratification
                double ribW = Thermo.G * zr * (thAW - twK / pi) / (thAW * uOpen * uOpen);
                double chW = cn * (ribW < 0 ? 1 - 15 * ribW / (1 + 75.0 * cn * Math.sqrt(-ribW * zr / f.z0M)) : 1.0 / (1 + 10 * ribW));
                double cHW = rho * Thermo.CP * chW * uOpen, cEW = rho * Thermo.LV * chW * uOpen;
                double gW = (1 - alb) * sw + lwd - eps * SIGMA * tw3 * twK - (1 - eps) * lwd - cHW * (twK - thAW * pi)
                        - latent(cEW, qw, qA, veg, bVeg, hu);
                double dFW = 4 * eps * SIGMA * tw3 + cHW + cEW * qw * 17.67 * 243.5 / Math.pow(s.tsW[k] + 243.5, 2);
                double ctW = 2 * Math.sqrt(Math.PI) / (f.inertia * Math.sqrt(DAY_S)), omW = 2 * Math.PI / DAY_S;
                s.tsW[k] += dt * (ctW * gW - omW * (s.tsW[k] - s.td[k])) / (1 + dt * ctW * dFW + dt * omW);
                double wthW = chW * uOpen * ((s.tsW[k] + Thermo.T0) / pi - thAW);
                if (wthW < 0) {
                    double dD = -dt * (taf - 1) * trap * wthW;
                    wthDrain = -dD / dt;
                    s.qDef[k] += dD;
                    s.qDrain[k] += dD;
                }
            } else s.tsW[k] = s.ts[k];
            // (3) clear-air longwave flux divergence in the layer (Garratt & Brost 1981; André & Mahrt 1982): the layer
            // (mean T_l) exchanges with the colder ground below and the warmer air just above it; with the curvature of
            // the night profile this cools it, most near the ground (shape of Q). Its emissivity is the share of the
            // clear-sky emission that comes from below h_s under the emission kernel of the downwelling longwave
            // (exp(−z/LW_EMIT_Z), see emissionAnomaly): ε_l = ε_clr (1 − exp(−h_s/LW_EMIT_Z)) (Kirchhoff: it absorbs what
            // it emits). Its cooling to space is that of the residual layer above it (RES_COOLING), which the layer
            // follows through its top. Behind a fog the fog's own exchange replaces the vapour's (1 − ε_f).
            double topS = stableTop(s, k, f, thG, hsE);
            double tTopK = topS * pi, tSkK = tsK;
            double tLayK = (topS - s.qDef[k] / hsE - s.dMix[k]) * pi;       // layer mean: top − ΔT/3 − dMix
            double eL = Thermo.eFromQ(Math.min(qA, Thermo.qsat(tA, pg)), pg);
            double wv = 46.5 * eL / tLayK;
            double epsL = (1 - (1 + wv) * Math.exp(-Math.sqrt(1.2 + 3 * wv))) * (1 - Math.exp(-hsE / LW_EMIT_Z));
            double t2l = tLayK * tLayK, tLay4 = t2l * t2l, t2s = tSkK * tSkK, t2t = tTopK * tTopK;
            double radL = (1 - ef) * epsL * SIGMA * (eps * t2s * t2s + (1 - eps) * lwd / SIGMA + t2t * t2t - 2 * tLay4);
            // (4) fog: a fog of emissivity ε_f radiates from its top to the clear sky above it (L↓_clr) and exchanges with
            // the ground below (L↑); the top cooling drives the fog's own convective mixing, which spreads it through the
            // fog (Duynkerke 1999; Nakanishi 2000): the fog deepens and persists. Of the night layer's two shapes, the
            // well-mixed one takes the fog's share of the layer (z_fog/h_s), the near-ground one the rest (a shallow
            // ground fog cools the lowest metres)
            double radF = 0;
            if (ef > 0) {
                double tFtK = stableTheta(s, k, f, thG, Math.max(2, s.fogTop[k])) * pi, tFbK = tA + Thermo.T0;
                double t2a = tFtK * tFtK, t2b = tFbK * tFbK;
                radF = ef * (lwClr + lwUp - SIGMA * (t2a * t2a + t2b * t2b));
            }
            double rhoCp = rho * Thermo.CP;
            double wFog = Math.min(1, s.fogTop[k] / hsE);
            s.qDef[k] = Math.max(0, s.qDef[k] - dt * (radL + (1 - wFog) * radF) / rhoCp / pi);
            s.dMix[k] = Math.max(0, s.dMix[k] - dt * wFog * radF / (rhoCp * hsE) / pi);
            // advection replaces the cold pool with the air mass
            double adv = dt / tauAdv * (f.tpiM < 0 ? 1 - trap : 1);        // the trapped part of a pool stays
            s.qDef[k] -= adv * s.qDef[k];
            s.qDrain[k] -= adv * s.qDrain[k];
            s.dMix[k] -= adv * s.dMix[k];
            // the layer's depth (Zilitinkevich 1972) from the buoyancy flux that cools it at the bottom: the floor's and the
            // drained air's (a valley's atmosphere is cooled by both)
            double wthB = wth + wthDrain;
            // depth between the neutral Ekman limit C_n u*/f and the stable one C_s sqrt(u* L/f) (Zilitinkevich & Mironov
            // 1996 interpolation: (f h/C_n u*)² + f h²/(C_s² u* L) = 1; C_s = 0.4, C_n = 0.3, e.g. Garratt 1992 §6): a
            // night with no cooling flux at the ground (wind, or a fog the ground heats) has the neutral depth
            double hEq;
            if (wthB < 0) {
                double L = -ust * ust * ust * thA / (KARMAN * Thermo.G * wthB);
                hEq = 1.0 / Math.sqrt(Math.pow(F0 / (0.3 * ust), 2) + F0 / (0.16 * ust * L));
            } else hEq = 0.3 * ust / F0;
            hEq = Math.max(15, Math.min(600, hEq));
            double hsOld = s.hS[k] <= 0 ? 15 : s.hS[k];
            double hs = hsOld + dt * (hEq - hsOld) * F0;                     // adjusts on the inertial time 1/f
            if (s.hRes[k] > 0) hs = Math.min(hs, s.hRes[k]);
            hs = Math.max(10, hs);
            // a deepening layer takes in the air above it: its water (qS is the mean of the lower half, where the surface
            // flux goes, so that half grows by Δh/2). The well-mixed part's heat deficit dMix·h is conserved either way,
            // as Q is: a deepening layer dilutes it with the air above, a shallowing one keeps its cold air (dropping
            // dMix·(h_old − h) would warm the column out of nothing)
            double qAb = s.hRes[k] > 0 ? s.qRes[k] : qFt;
            if (hs > hsOld) s.qS[k] += (qAb - s.qS[k]) * (hs - hsOld) / hs;
            s.dMix[k] *= hsOld / hs;
            s.hS[k] = hs;
            double cap = 25.0 * s.hS[k] / 3;                                // ΔT ≤ 25 K
            if (s.qDef[k] > cap) { s.qDrain[k] *= cap / s.qDef[k]; s.qDef[k] = cap; }
            s.qDrain[k] = Math.min(s.qDrain[k], s.qDef[k]);
            s.qS[k] = Math.max(1e-5, s.qS[k] + dt * wq / Math.max(10, 0.5 * s.hS[k]));
            s.qS[k] += adv * (qAir - s.qS[k]);
            if (rainK > 0) s.qS[k] += rainK * dt * Math.max(0, Thermo.qsat(tA, pg) - s.qS[k]);
            if (wthv > 0.003 && rn > 0) dawn(s, k, f, thG, pi);             // morning: a convective layer starts
        }
        // residual layer, day and night: radiative cooling, and each level brought back toward the free troposphere at
        // that level by the large-scale flow (its mean toward θ_ft at mid-depth, its stratification toward γ)
        if (s.hRes[k] > 0) {
            double ft = thetaFt(f, thG, 0.5 * s.hRes[k]);
            double tauRes = residualRelaxS(f);
            s.thRes[k] += dt * (-RES_COOLING + (ft - s.thRes[k]) / tauRes);
            s.gRes[k] += dt * (f.gammaFt - s.gRes[k]) / tauRes;
            s.qRes[k] += dt * (qAir - s.qRes[k]) / tauRes;
        }
    }

    /**
     * Latent heat flux (W/m²): vegetation through the stomatal resistance (fraction veg, ra/(ra+rs) = bVeg) plus bare
     * soil at surface humidity hu·q_s; dew (q_s below the air's) condenses on every surface at the aerodynamic rate.
     */
    static double latent(double cE, double qs, double qa, double veg, double bVeg, double hu) {
        if (qs <= qa) return cE * (qs - qa);
        return cE * (veg * bVeg * (qs - qa) + (1 - veg) * Math.max(0, hu * qs - qa));
    }

    /** Depth gained (m) when the layer is no cooler than the air above: up to where θ_above = θ_m (≤ 400 m per substep). */
    private static double encroach(State s, int k, Forcing f, double thG, double h) {
        double z = h, th = s.thm[k];
        for (int i = 0; i < 40; i++) {
            if (thetaAbove(s, k, f, thG, z + 10) > th + 0.05) break;
            z += 10;
        }
        return z - h;
    }

    /** Evening: the mixed layer becomes the residual layer and a stable layer starts at the ground. */
    private static void collapse(State s, int k, Forcing f, double thG) {
        // a morning mixed layer that dies inside the night layer it was eroding (a false start, e.g. under a fog or a
        // passing cloud) leaves that layer as it was: its air rejoins the layer's lower part (its heat deficit and cold
        // pool are not wiped out with it)
        if (s.hS[k] > s.h[k] && (s.qDef[k] > 0 || s.dMix[k] > 0)) {
            // the layer's deficit is now that of the composite (θ_m below h, the night profile above): what the day's
            // heating took out of it stays out
            double hs = Math.max(10, s.hS[k]), h = s.h[k], r = 1 - h / hs;
            double dT = 3 * s.qDef[k] / hs, topS = stableTop(s, k, f, thG, hs);
            double qTot = h * Math.max(0, topS - s.thm[k]) + dT * hs / 3 * r * r * r + s.dMix[k] * (hs - h);
            double qMix = s.dMix[k] * hs;
            if (qTot >= qMix) s.qDef[k] = qTot - qMix;
            else { s.qDef[k] = 0; s.dMix[k] = qTot / hs; }
            s.qDrain[k] = Math.min(s.qDrain[k], s.qDef[k]);
            double d = Math.max(10, 0.5 * hs), hm = Math.min(h, d);
            s.qS[k] = (hm * s.qm[k] + (d - hm) * s.qS[k]) / d;
            s.h[k] = 0;
            return;
        }
        // a mixed layer shallower than the old residual layer replaces only its lower part: the slab keeps the
        // depth-weighted mean (overwriting all of it with a 150 m winter mixed layer's θ cooled the whole kilometre)
        // (with the old layer's stratification: its part above h keeps its mean θ_res + g_res h/2; the new slab's
        // stratification is that of the composite from θ_m at the ground to the old top, never unstable)
        double h = s.h[k], hr = s.hRes[k];
        if (hr > h) {
            double top = thetaRes(s, k, hr);
            s.thRes[k] = (h * s.thm[k] + (hr - h) * (s.thRes[k] + 0.5 * s.gRes[k] * h)) / hr;
            s.gRes[k] = Math.max(0, (top - s.thm[k]) / hr);
            s.qRes[k] = (h * s.qm[k] + (hr - h) * s.qRes[k]) / hr;
        } else {
            s.hRes[k] = h;
            s.thRes[k] = s.thm[k];
            s.gRes[k] = 0;
            s.qRes[k] = s.qm[k];
        }
        s.qS[k] = s.qm[k];
        s.hS[k] = 15;
        s.qDef[k] = 0;
        s.qDrain[k] = 0;
        s.dMix[k] = 0;
        s.h[k] = 0;
    }

    /** Morning: a mixed layer starts from the near-surface air of the night layer. */
    private static void dawn(State s, int k, Forcing f, double thG, double pi) {
        s.thm[k] = stableTheta(s, k, f, thG, 2) + 0.1;
        s.qm[k] = Math.min(s.qS[k], Thermo.qsat(s.thm[k] * pi - Thermo.T0, f.pGroundHpa()));
        s.h[k] = 30;
    }

    /** θ (K) of the night profile at z above the ground (stable layer below h_s, residual or free air above). */
    static double stableTheta(State s, int k, Forcing f, double thG, double z) {
        double hs = Math.max(10, s.hS[k]);
        double top = stableTop(s, k, f, thG, hs);
        double dT = 3 * s.qDef[k] / hs;
        return z >= hs ? top : top - dT * (1 - z / hs) * (1 - z / hs) - s.dMix[k];
    }

    /** θ just above the stable layer of depth hs: the residual layer there, else the free troposphere. */
    static double stableTop(State s, int k, Forcing f, double thG, double hs) {
        return s.hRes[k] > 0 && hs <= s.hRes[k] ? thetaRes(s, k, hs) : thetaFt(f, thG, hs);
    }

    /**
     * Temperature anomaly (K) to add to the near-surface air T for the clear-sky emission: the emission-weighted
     * (kernel exp(−z/{@link #LW_EMIT_Z})) mean over the lowest 1.5 km of T(z) − (T_air − Γ_std z), Γ_std = 6.5 K/km.
     * Zero for a standard-atmosphere profile (what Prata 1996 was fitted on); positive under an inversion, slightly
     * negative over a dry-adiabatic mixed layer.
     */
    static double emissionAnomaly(State s, int k, Forcing f, double thG, double pi, double tAir, boolean day) {
        // night: the stable layer's profile up to h_s, then the residual layer and the free troposphere above it (the
        // stable layer's top θ continued to 1.5 km would drop the free troposphere's stratification from the emission)
        double sum = 0, hsN = Math.max(10, s.hS[k]);
        for (int i = 0; i < EMIT_W.length; i++) {
            double z = 25 + 50 * i;
            double th = day ? (z < s.h[k] ? s.thm[k] : thetaAbove(s, k, f, thG, z))
                    : z < hsN ? stableTheta(s, k, f, thG, z) : thetaAbove(s, k, f, thG, z);
            double tz = th * pi - Thermo.G / Thermo.CP * z - Thermo.T0;     // T(z) ≈ θπ_g − (g/c_p) z
            sum += EMIT_W[i] * (tz - tAir + 0.0065 * z);
        }
        return sum;
    }

    /** Normalised emission weights of {@link #emissionAnomaly} at z = 25, 75, ..., 1475 m. */
    private static final double[] EMIT_W = new double[30];
    static {
        double ws = 0;
        for (int i = 0; i < EMIT_W.length; i++) { EMIT_W[i] = Math.exp(-(25 + 50 * i) / LW_EMIT_Z); ws += EMIT_W[i]; }
        for (int i = 0; i < EMIT_W.length; i++) EMIT_W[i] /= ws;
    }

    /**
     * Advances the daily-mean soil layer by dTd (K) with the latent heat of its water's freezing and thawing (the zero
     * curtain, e.g. Outcalt et al. 1990): in enthalpy form E = T_d + K_f (1 − frozen fraction), with the freezing
     * capacity K_f = L_f θ ρ_w / (ρc)_soil in kelvin, the same for any layer depth (θ = θ_fc·soilBeta; (ρc)_soil =
     * 1.4e6 + 4.2e6 θ J/m³/K, de Vries 1963). For a moist loam K_f ≈ 30 K: the layer holds 0 °C until that much
     * cooling has frozen it.
     */
    static void soilLayer(State s, int k, Forcing f, double dTd) {
        double th = THETA_FC * clamp01(f.soilBeta), kf = LF * th * 1000.0 / (1.4e6 + 4.2e6 * th);
        if (kf < 1e-3) { s.td[k] += dTd; s.frz[k] = s.td[k] < 0 ? 1 : 0; return; }
        double e = s.td[k] + kf * (1 - s.frz[k]) + dTd;
        if (e >= kf) { s.td[k] = e - kf; s.frz[k] = 0; }
        else if (e >= 0) { s.td[k] = 0; s.frz[k] = 1 - e / kf; }
        else { s.td[k] = e; s.frz[k] = 1; }
    }

    /**
     * Time (s) on which the daily soil layer relaxes to the deep soil: its heat capacity (ρc)_soil·d₁ over the
     * conductance λ/(z_deep − d₁/2), with λ = 0.3 + 1.2·soilBeta W/m/K (dry sand ~0.3, moist loam ~1.5; Farouki 1981,
     * de Vries 1963): ~1.3 days for a moist loam, ~2.4 days for dry sand. (Before: 3 days for every soil, a
     * conductance of ~0.5 W/m²/K, so the daily layer of a moist soil fell ~10 K below the deep soil in a clear winter
     * spell.)
     */
    static double deepRelaxS(Forcing f) {
        double th = THETA_FC * clamp01(f.soilBeta);
        double lam = 0.3 + 1.2 * clamp01(f.soilBeta), c = (1.4e6 + 4.2e6 * th) * SOIL_D1_M;
        return c * (SOIL_DEEP_M - 0.5 * SOIL_D1_M) / lam;
    }

    /**
     * Time (s) on which the large-scale flow brings the residual layer back to its air mass: advection by the wind
     * above the surface layer (U_above = {@link #U_ABOVE_RATIO}·U10, at least 4 m/s) over {@link #L_ADV}, in parallel
     * with the subsidence that replaces a layer of any depth in 1/D (w = −D z). 18 h in calm weather, ~6 h at 7 m/s.
     */
    static double residualRelaxS(Forcing f) {
        return 1.0 / (U_ABOVE_RATIO * Math.max(2.0, f.wind10) / L_ADV + Math.max(0, f.divergence));
    }

    /**
     * Topographic amplification factor of night cooling (Whiteman 1990; McKee &amp; O'Neal 1989): the ratio of the plain's
     * air volume per unit of horizontal area to the valley's, from the cell's TPI over the 12 km ring (closure): valleys
     * collect the air their sidewalls cool, ridges lose the air they cool.
     */
    public static double topoAmplification(double tpiM) {
        if (tpiM < 0) return Math.min(2.5, 1 - tpiM / 250.0);
        return 1.0 / (1 + tpiM / 250.0);
    }

    // ------------------------------------------------------------------
    // Diagnostics: T2, q2, fog, cloud base
    // ------------------------------------------------------------------

    static void diagnose(State s, int k, Forcing f) {
        double pg = f.pGroundHpa();
        double pi = Math.pow(pg / 1000.0, Thermo.KAPPA);
        double thG = Thermo.theta(f.tRefC + Thermo.T0, pg) + s.ftOff[k];
        double rho = pg * 100.0 / (Thermo.RD * (f.tRefC + Thermo.T0));
        if (s.h[k] > 0) {
            // surface layer between 10 m (≈ mixed layer) and 2 m: unstable Monin-Obukhov (Paulson 1970)
            double ust = Math.max(0.05, s.ustar[k]);
            double wth = s.sens[k] / (rho * Thermo.CP) / pi, wq = s.lat[k] / (rho * Thermo.LV);
            double thStar = -wth / ust, qStar = -wq / ust;
            double L = Math.abs(wth) > 1e-6 ? -ust * ust * ust * s.thm[k] / (KARMAN * Thermo.G * wth) : 1e6;
            double prof = Math.log(10.0 / 2.0) - psiH(10.0 / L) + psiH(2.0 / L);
            double t2 = s.thm[k] * pi - Thermo.T0 - thStar / KARMAN * prof * pi;
            double q2 = Math.max(1e-6, s.qm[k] - qStar / KARMAN * prof);
            s.t2[k] = s.sens[k] > 0 ? Math.min(t2, s.ts[k]) : t2;   // the 2 m air never exceeds the heating skin
            s.q2[k] = q2;
            s.surfInv[k] = 0;
            s.invDTheta[k] = Math.max(0, thetaAbove(s, k, f, thG, s.h[k]) - s.thm[k]);
            s.fog[k] = 0; s.fogTop[k] = 0; s.lwp[k] = 0;
            s.lcl[k] = lclAboveGround(s.thm[k] * pi - Thermo.T0, s.qm[k], pg);
            // a fog left from the night dries out as the layer mixes; nothing to do: q is no longer saturated
        } else {
            double th2 = stableTheta(s, k, f, thG, 2);
            double t2 = th2 * pi - Thermo.T0;
            double qt = s.qS[k];
            // saturation adjustment at 2 m: the cooling below the dew point condenses water and warms the air
            double qs = Thermo.qsat(t2, pg);
            double ql = 0;
            if (qt > qs) {
                double t = t2;
                for (int i = 0; i < 4; i++) {
                    double qsat = Thermo.qsat(t, pg);
                    double fq = t - t2 - Thermo.L_OVER_CP * (qt - qsat);
                    double d = 1 + Thermo.L_OVER_CP * qsat * 17.67 * 243.5 / Math.pow(t + 243.5, 2);
                    t -= fq / d;
                }
                ql = Math.max(0, qt - Thermo.qsat(t, pg));
                t2 = t;
            }
            s.t2[k] = t2;
            s.q2[k] = qt - ql;
            double dT = 3 * s.qDef[k] / Math.max(10, s.hS[k]);
            s.surfInv[k] = dT + s.dMix[k];                                 // ground to the layer's top: both shapes
            s.invDTheta[k] = s.hRes[k] > 0 ? Math.max(0, thetaFt(f, thG, s.hRes[k]) - thetaRes(s, k, s.hRes[k])) : 0;
            // fog depth: where the inversion's temperature is still below the dew point of the layer's water
            double fogTop = 0;
            if (ql > 0) {
                double tdew = Thermo.dewPointFromE(Thermo.eFromQ(qt, pg));
                double hs = Math.max(10, s.hS[k]);
                for (double z = 2; z <= hs; z += Math.max(2, hs / 50)) {
                    double tz = stableTheta(s, k, f, thG, z) * Math.pow(Thermo.pressureHypso(pg, z, t2 + Thermo.T0) / 1000.0,
                            Thermo.KAPPA) - Thermo.T0;
                    if (tz > tdew - 0.0018 * z) break;                    // dew point of unmixed air falls ~1.8 K/km
                    fogTop = z;
                }
                fogTop = Math.max(fogTop, 5);
            }
            double lwc = ql * rho * 1000.0;                                 // g/m³ at the ground
            double vis = lwc > 1e-5 ? 1000.0 * 3.912 / (144.7 * Math.pow(lwc, 0.88)) : 1e5;   // Kunkel 1984
            s.fog[k] = clamp01((VIS_CLEAR - vis) / (VIS_CLEAR - VIS_FOG));
            s.fogTop[k] = s.fog[k] > 0 ? fogTop : 0;
            s.lwp[k] = s.fog[k] > 0 ? 0.5 * lwc * fogTop : 0;               // g/m², linear decrease to the top
            // the cloud base the sky shows at night: the residual layer's LCL (its parcel brought to the ground)
            if (s.hRes[k] > 0) s.lcl[k] = lclAboveGround(s.thRes[k] * pi - Thermo.T0, s.qRes[k], pg);
            else s.lcl[k] = lclAboveGround(t2, s.q2[k], pg);
        }
    }

    /** LCL (m above the air's level) of air at T (°C), q (kg/kg), p (hPa): Romps 2017. */
    public static double lclAboveGround(double tC, double q, double pHpa) {
        double rh = Thermo.eFromQ(q, pHpa) * 100.0 / Thermo.rompsEsatL(tC + Thermo.T0);
        return Thermo.lclRomps(pHpa * 100.0, tC + Thermo.T0, Math.min(1, rh), null);
    }

    static double psiH(double zeta) {
        if (zeta >= 0) return -5 * Math.min(zeta, 1);
        double x = Math.pow(1 - 16 * zeta, 0.25);
        return 2 * Math.log((1 + x * x) / 2);
    }

    // ------------------------------------------------------------------
    // Radiation
    // ------------------------------------------------------------------

    /** Two-stream transmission of a cloud layer of optical depth tau (asymmetry g = 0.85). */
    public static double cloudTransmission(double tau) { return 1.0 / (1.0 + 0.75 * (1 - 0.85) * tau); }

    /** Optical depths of the legacy layers (closure until S4 gives condensate paths): low Sc/St, mid As/Ac, high Ci. */
    public static final double TAU_LOW = 20, TAU_MID = 8, TAU_HIGH = 1.5;

    /** Global irradiance at the surface (W/m²): clear sky with Lacis-Hansen vapour absorption, times the cloud layers. */
    public static double shortwaveDown(Forcing f, double q2, double fogLwp) {
        if (!(f.sunSin > 0) || !(f.swClear > 0)) return 0;
        double pw = q2 * 1.15e3 * 2.2;                                      // precipitable water (kg/m² = mm), ≈ ρq·H_v
        double m = 1.0 / Math.max(0.05, f.sunSin);
        double uStd = 1.6 * m / 10, u = pw * m / 10;                         // cm along the path; 16 mm is the standard
        double corr = 1 - (lacisHansen(u) - lacisHansen(uStd));
        double tr = (1 - f.low * (1 - cloudTransmission(TAU_LOW))) * (1 - f.mid * (1 - cloudTransmission(TAU_MID)))
                * (1 - f.high * (1 - cloudTransmission(TAU_HIGH)));
        if (fogLwp > 0) tr *= cloudTransmission(0.15 * fogLwp);
        return Math.max(0, f.swClear * corr * tr);
    }

    /** Lacis & Hansen (1974) water-vapour absorptivity for a path u (cm of precipitable water). */
    static double lacisHansen(double u) { return 2.9 * u / (Math.pow(1 + 141.5 * u, 0.635) + 5.925 * u); }

    /** Fog emissivity from its liquid water path (g/m²), Stephens (1978): 1 − exp(−0.158 LWP). */
    static double fogEmissivity(double lwp) { return 1 - Math.exp(-0.158 * Math.max(0, lwp)); }

    /**
     * Downward longwave (W/m²): Prata (1996) clear sky at the screen level, plus the cloud layers (random overlap) as
     * grey bodies at their base temperatures, plus fog at the ground.
     */
    public static double longwaveDown(double tC, double q, double pHpa, double low, double mid, double high,
                                      double lowBaseAgl, double fogLwp) {
        double tK = tC + Thermo.T0, e = Thermo.eFromQ(q, pHpa);
        double wv = 46.5 * e / tK;
        double epsClr = 1 - (1 + wv) * Math.exp(-Math.sqrt(1.2 + 3 * wv));
        double clear = epsClr * SIGMA * Math.pow(tK, 4);
        double through = 1, add = 0;
        double[] cov = {low, mid, high}, z = {lowBaseAgl, Math.max(lowBaseAgl + 1500, 4000), 9000}, em = {1.0, 0.9, 0.5};
        for (int i = 0; i < 3; i++) {
            double c = clamp01(cov[i]) * em[i];
            double tb = tK - 0.0065 * z[i];
            add += through * c * (1 - epsClr) * SIGMA * Math.pow(tb, 4);
            through *= 1 - c;
        }
        double lw = clear + add;
        if (fogLwp > 0) { double ef = fogEmissivity(fogLwp); lw = (1 - ef) * lw + ef * SIGMA * Math.pow(tK, 4); }
        return lw;
    }

    /** Surface albedo: bare ground from dryness, snow blended in, the sea by sun height (Taylor et al. 1996). */
    public static double albedo(Forcing f) {
        if (f.sea) return Math.min(0.3, 0.037 / (1.1 * Math.pow(Math.max(0.05, f.sunSin), 1.4) + 0.15));
        return f.albedoBare + (0.7 - f.albedoBare) * clamp01(f.snowCover);
    }

    static double clamp01(double v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
}
