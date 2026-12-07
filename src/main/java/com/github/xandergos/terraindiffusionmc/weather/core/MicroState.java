package com.github.xandergos.terraindiffusionmc.weather.core;

/**
 * The micro-climate's physics, one cell at a time (FINAL_ATMOSPHERE §6.2-6.6): the heat-deficit cold-pool budget with its
 * label hysteresis, slope and valley winds, breezes, gap winds, blowing snow, rime and hoar. Pure static functions with
 * the WP3 constants of §12; {@link MicroClimate} applies them over a tile. Internal to WP3 (harness-tested).
 */
public final class MicroState {
    private MicroState() {}

    // ---- constants (§12, micro-climate) ----
    /** Clear-sky net long-wave loss (W/m²) and the saturation of the pool deficit (K, Peter Sinks). */
    public static final double L_CLEAR = 70.0, DT_SAT = 22.0;
    /** Depth (m) at which a hollow reaches the full ΔT_sat (Peter Sinks: 22 K in 100 m); shallower hollows saturate lower. */
    public static final double SAT_DEPTH = 100.0;
    /** Wind scale of the cooling (m/s, U_rim) and entrainment coefficient (Turner 1973). */
    public static final double F_WIND_SCALE = 4.0, A_E = 0.03;
    /** ρ·c_p of the pool air (J m⁻³ K⁻¹), θ of reference (K). */
    public static final double RHO_CP = 1.2 * 1005.0, THETA_REF = 283.0, G = 9.81;
    /** Inversion depth bounds (m): 250 on calm clear nights, 50 in wind. */
    public static final double H_INV_MIN = 50.0, H_INV_MAX = 250.0;
    /** Thermal belt amplitude (K), slew of dT2 (K per 100 ticks = 5 s), label hysteresis (fraction). */
    public static final double BELT_K = 1.5, SLEW_K_PER_5S = 2.0, HYSTERESIS = 0.10;
    /** Daytime sensible-heat cap under the persistent winter pool gate (W/m²). */
    public static final double PERSISTENT_HS_CAP = 30.0;
    /** Valley-wind amplitude per unit TAF (m/s), its cap (m/s); down-valley flows at 0.7 of it. */
    public static final double VALLEY_A = 2.0, VALLEY_CAP = 6.0, VALLEY_NIGHT = 0.7;
    /** Sea-breeze depth (m), surface cap (m/s); land-breeze 1-3 m/s. */
    public static final double H_SB = 500.0, SB_CAP = 6.0;
    /** Coastal moderation e-folding (m): sea 20 km, lakes 7 km; lee-shore relaxation 2 km. */
    public static final double DTR_SEA_M = 20_000.0, DTR_LAKE_M = 7_000.0, LEE_SHORE_M = 2_000.0;
    /** Lee-shore coefficient: share of the lake-air temperature difference carried onto the shore (A5: 40-60 % at 0.5 km). */
    public static final double LEE_SHORE_K = 0.55;
    /**
     * Open valleys (no closed rim, §6.2 gap): effective pool depth D_eff = OPEN_C·V_d of the valley floor, and the share
     * of the night cooling that stays (the rest drains down-valley). Open-valley inversions are 3-10 K on clear calm
     * nights (physics_micro §0), against 15-22 K in closed sinks.
     */
    public static final double OPEN_C = 0.35, OPEN_DRAIN = 0.45;
    /** Surface inversion over flat open land on a clear calm night (K): the plain's own share of a floor-to-free-air ΔT. */
    public static final double PLAIN_INV_K = 6.0;
    /** Aspect amplitude (K), canopy day/night (K), sub-cell snow (K), wetland/river day cooling (K). */
    public static final double ASPECT_K = 3.0, CANOPY_DAY_K = -4.0, CANOPY_NIGHT_K = 1.0, SNOW_K = -3.5, WET_K = -2.0;

    // ---- the heat-deficit budget (§6.2) ----

    /** Cloud factor of the night cooling: 1 − 0.85·N_low − 0.5·N_mid. */
    public static double fCloud(double low, double mid) {
        return Math.max(0.0, 1.0 - 0.85 * low - 0.5 * mid);
    }

    /** Wind factor of the night cooling: 1/(1 + (U_rim/4)²). */
    public static double fWind(double uRim) {
        return 1.0 / (1.0 + (uRim / F_WIND_SCALE) * (uRim / F_WIND_SCALE));
    }

    /** Inversion depth (m): 250 m when calm, 50 m at U_rim ≥ 8 m/s. */
    public static double hInv(double uRim) {
        return H_INV_MAX - (H_INV_MAX - H_INV_MIN) * Math.max(0.0, Math.min(1.0, uRim / 8.0));
    }

    /** Saturation deficit (K) of a hollow of fill depth D: 22 K from 100 m down, proportionally less in shallower ones. */
    public static double dtSat(double fillDepthM) {
        return DT_SAT * Math.min(1.0, fillDepthM / SAT_DEPTH);
    }

    /** The pool's temperature deficit (K, ≥ 0) from its heat deficit H (J/m²) over D_inv. */
    public static double poolDeficitK(double heatJm2, double dInvM, double satK) {
        return Math.min(satK, 2.0 * heatJm2 / (RHO_CP * Math.max(1.0, dInvM)));
    }

    /**
     * Erosion of the pool top by the wind (W/m²): ρ c_p ΔT w_e, w_e = A_e·U_e/Ri_b, Ri_b = g(ΔT/θ)D_inv/U_e². U_e is the rim
     * wind in excess of the 4 m/s that the cooling's wind factor already covers: pools hold in light wind and break at
     * 5-7 m/s (Whiteman et al. 2004), and an 8 m/s rim wind keeps a basin within 2 K of the plain (M4).
     */
    public static double erosionWm2(double dTK, double dInvM, double uRim) {
        double ue = Math.max(0.0, uRim - F_WIND_SCALE);
        if (ue <= 0.0 || dTK <= 0.0) return 0.0;
        double ri = Math.max(0.05, G * (dTK / THETA_REF) * Math.max(1.0, dInvM) / (ue * ue));
        return RHO_CP * dTK * A_E * ue / ri;
    }

    /**
     * One step of a cell's heat deficit (J/m², Earth-equivalent; dtEarth = game seconds × 72 × k_day or k_night).
     *
     * @param night       true while the cell gets no sun (after sunset or in the terrain's shadow)
     * @param taf         topographic amplification factor 1..2.5
     * @param fillDepthM  the cell's fill depth (> 10 m for a pool)
     * @param uRim        wind at the rim, m/s
     * @param low         low cloud 0..1; {@code mid} mid cloud
     * @param snow        snow cover 0..1
     * @param hsWm2       daytime sensible heat flux, W/m² (≥ 0)
     * @return the new heat deficit
     */
    public static double stepHeat(double heat, boolean night, double taf, double fillDepthM, double uRim, double low,
                                  double mid, double snow, double hsWm2, double dtEarth) {
        return stepHeat(heat, night, taf, fillDepthM, uRim, low, mid, snow, hsWm2, dtEarth, 1.0);
    }

    /** {@link #stepHeat} with the night cooling scaled by {@code nightScale} (open valleys drain part of their cold air). */
    public static double stepHeat(double heat, boolean night, double taf, double fillDepthM, double uRim, double low,
                                  double mid, double snow, double hsWm2, double dtEarth, double nightScale) {
        double dInv = Math.min(fillDepthM, hInv(uRim)), sat = dtSat(fillDepthM);
        // sub-steps keep the explicit integration stable when dtEarth is long (a 5 s step is 6 Earth minutes)
        int n = Math.max(1, (int) Math.ceil(dtEarth / 300.0));
        double dt = dtEarth / n;
        for (int s = 0; s < n; s++) {
            double dT = poolDeficitK(heat, dInv, sat);
            double gain = night ? nightScale * taf * L_CLEAR * fCloud(low, mid) * fWind(uRim) * (1 + 0.5 * snow) * Math.max(0.0, 1 - dT / Math.max(1e-6, sat))
                    : -taf * hsWm2;
            double h = heat + dt * (gain - erosionWm2(dT, dInv, uRim));
            heat = Math.max(0.0, Math.min(h, sat * RHO_CP * Math.max(1.0, dInv) / 2.0));
        }
        return heat;
    }

    /**
     * Rescales a heat deficit when the inversion depth shrinks (wind rising at the rim): the air above the new top is
     * mixed out with its share of the deficit, so the temperature deficit does not grow with the wind.
     */
    public static double rescaleForDepth(double heat, double dInvOldM, double dInvNewM) {
        return dInvOldM > 0 && dInvNewM < dInvOldM ? heat * dInvNewM / dInvOldM : heat;
    }

    /**
     * The share of a floor-to-free-air pool deficit that the plain's own surface inversion already holds, for
     * pool-versus-plain deltas (the 22 K of Peter Sinks is floor to pool top; flat land is 5-10 K below the free air on
     * clear calm nights): the physical view's surface inversion over ΔT_sat, else PLAIN_INV_K·f_cloud/ΔT_sat. A share,
     * not a difference, so the delta grows and decays with the pool (monotonic nights); it leaves the wind to the pool's
     * own budget (f_wind, erosion), so a rising wind never makes the pool colder than the plain.
     */
    public static double plainShare(boolean physical, double surfaceInversionK, double low, double mid) {
        double k = physical ? Math.max(0.0, surfaceInversionK) : PLAIN_INV_K * fCloud(low, mid);
        return Math.min(0.6, k / DT_SAT);
    }

    /** Label with hysteresis (0 open, 1 pool, 2 belt): a pool needs D > 10 m·1.1 and ΔT > 0.5 K·1.1 to form, keeps to 0.9×. */
    public static byte label(byte old, double fillDepthM, double poolDtK, double beltK) {
        double up = 1 + HYSTERESIS, down = 1 - HYSTERESIS;
        boolean pool = old == 1 ? fillDepthM > 10 * down && poolDtK > 0.5 * down : fillDepthM > 10 * up && poolDtK > 0.5 * up;
        if (pool) return 1;
        boolean belt = old == 2 ? beltK > 0.3 * down : beltK > 0.3 * up;
        return (byte) (belt ? 2 : 0);
    }

    /** Thermal belt (K) at height h above the pool floor on the slopes at the inversion top: +1.5·clear·calm·night. */
    public static double beltK(double hAboveFloorM, double dInvM, double clear, double calm) {
        if (dInvM <= 1.0) return 0.0;
        double x = (hAboveFloorM - dInvM) / (dInvM / 3.0);
        return BELT_K * clear * calm * Math.exp(-x * x);
    }

    // ---- winds (§6.3, §6.5) ----

    /** Katabatic speed (m/s, downslope): sqrt(g·(Δθ/θ)·h_k·sinα/C_D), C_D = 0.05·(30/h_k)^0.5, capped at 5 m/s. */
    public static double katabatic(double dThetaK, double hkM, double slopeDeg) {
        if (dThetaK <= 0 || slopeDeg <= 0) return 0.0;
        double cd = 0.05 * Math.sqrt(30.0 / hkM);
        return Math.min(5.0, Math.sqrt(G * (dThetaK / THETA_REF) * hkM * Math.sin(Math.toRadians(slopeDeg)) / cd));
    }

    /** Anabatic speed (m/s, upslope): 1-4 m/s × max(0, cos i)/cos i_max (cos i_max = 1). */
    public static double anabatic(double cosIncidence, double clear) {
        return cosIncidence <= 0 ? 0.0 : Math.min(4.0, 1.0 + 3.0 * cosIncidence) * clear * Math.min(1.0, 4 * cosIncidence);
    }

    /** Thermal-wind fade with the free wind at the crest (smoothstep 5-10 m/s) and ×0.3 under overcast. */
    public static double thermalFade(double vFree, double cover) {
        return (1.0 - smoothstep(5.0, 10.0, vFree)) * (1.0 - 0.7 * smoothstep(0.6, 0.95, cover));
    }

    /**
     * Valley-wind phase on the vanilla clock (tick in the day, 0 = 06:00): + up-valley (from 2000-4000, peak 8000-11000),
     * − down-valley (from 13000-15000 until 1000-3000 after sunrise).
     */
    public static double valleyPhase(double tickOfDay) {
        double t = tickOfDay;
        double up = smoothstep(2000, 8000, t) * (1 - smoothstep(11000, 13500, t));
        double down = t >= 12000 ? smoothstep(13000, 15000, t) : (1 - smoothstep(1000, 3000, t));
        return up - VALLEY_NIGHT * down;
    }

    /** Valley-wind speed (m/s, + up-valley) for a TAF and a phase. */
    public static double valleyWind(double taf, double phase) {
        return Math.max(-VALLEY_CAP, Math.min(VALLEY_CAP, VALLEY_A * taf * phase));
    }

    /** Sea-breeze day phase: smoothstep(2000 → 10000)·(1 − smoothstep(13000 → 16000)). */
    public static double breezePhase(double tickOfDay) {
        return smoothstep(2000, 10000, tickOfDay) * (1 - smoothstep(13000, 16000, tickOfDay));
    }

    /** Sea-breeze strength (m/s): 0.7·sqrt(g·ΔT/290·h_sb), capped at 6. */
    public static double breezeSpeed(double dTls) {
        return dTls <= 0 ? 0.0 : Math.min(SB_CAP, 0.7 * Math.sqrt(G * dTls / 290.0 * H_SB));
    }

    /** Breeze strength (m/s) for a layer depth h (lake breezes are 100-300 m deep). */
    public static double breezeSpeed(double dTls, double hM) {
        return dTls <= 0 ? 0.0 : Math.min(SB_CAP, 0.7 * Math.sqrt(G * dTls / 290.0 * hM));
    }

    /** Maximum front reach (m): clamp(10 + 4ΔT, 10, 60) km, up to 100 km when the mean temperature exceeds 20 °C. */
    public static double breezeReachM(double dTls, double tMeanC) {
        double km = Math.max(10.0, Math.min(tMeanC > 20 ? 100.0 : 60.0, 10.0 + 4.0 * dTls));
        return km * 1000.0;
    }

    /** Opposing (offshore) wind factor clamp(1 − U_off/7); zero from 7 m/s. */
    public static double opposed(double uOffshore) {
        return Math.max(0.0, Math.min(1.0, 1.0 - Math.max(0.0, uOffshore) / 7.0));
    }

    /** Land-breeze speed (m/s, offshore) at night (ticks 15000-3000) when the water is warmer than the land by dT. */
    public static double landBreeze(double tickOfDay, double dTwaterMinusLand) {
        double night = tickOfDay >= 12000 ? smoothstep(14000, 16000, tickOfDay) : (1 - smoothstep(2000, 4000, tickOfDay));
        return dTwaterMinusLand <= 0 ? 0.0 : night * Math.max(1.0, Math.min(3.0, 0.7 * dTwaterMinusLand));
    }

    /** Gap wind (m/s): sqrt(U_up² + 2Δp/ρ) (Overland & Walter 1981); Δp in hPa. */
    public static double gapWind(double uUp, double dpHpa, double rho) {
        return Math.sqrt(uUp * uUp + 2.0 * Math.max(0.0, dpHpa) * 100.0 / rho);
    }

    /** Channelled wind (§6.3) along the valley axis a: forced by day, pressure-driven at night (s_stab 0..1). */
    public static void channel(double u, double v, double ax, double az, double sStab, double dpAlongSign, double vg, double[] out) {
        double along = u * ax + v * az;
        double fu = along * ax, fv = along * az;
        double pu = dpAlongSign * 0.5 * vg * ax, pv = dpAlongSign * 0.5 * vg * az;
        out[0] = (1 - sStab) * fu + sStab * pu;
        out[1] = (1 - sStab) * fv + sStab * pv;
    }

    // ---- snow, rime, hoar (§6.6) ----

    /** Blowing-snow threshold (m/s): 9.43 + 0.18T + 0.0033T² for aged snow, ×0.6 for snow younger than a game day. */
    public static double blowingThreshold(double tC, boolean fresh) {
        double ut = 9.43 + 0.18 * tC + 0.0033 * tC * tC;
        return fresh ? 0.6 * ut : ut;
    }

    /** Blowing snow 0..1: dry snow (T < −1 °C) and U10 above the threshold, full 2 m/s above it. */
    public static double blowingSnow(double u10, double tC, boolean fresh, boolean snowOnGround) {
        if (!snowOnGround || tC >= -1.0) return 0.0;
        return Math.max(0.0, Math.min(1.0, (u10 - blowingThreshold(tC, fresh)) / 2.0));
    }

    /** Rime accretion (mm/h) inside cloud at T < 0 °C and U > 5 m/s: ∝ LWC·U (Makkonen 2000; collection 0.5, rime 500 kg/m³). */
    public static double rimeMmH(boolean inCloud, double tC, double u, double lwcGm3) {
        if (!inCloud || tC >= 0 || u <= 5.0) return 0.0;
        return 0.5 * lwcGm3 * 1e-3 * u * 3600.0 / 500.0 * 1000.0;
    }

    /** Hoar frost: clear, calm (U10 < 2), skin colder than the frost point. */
    public static boolean hoar(double cover, double u10, double tSkinC, double frostPointC) {
        return cover < 0.3 && u10 < 2.0 && tSkinC < frostPointC && tSkinC < 0.0;
    }

    public static double smoothstep(double a, double b, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }
}
