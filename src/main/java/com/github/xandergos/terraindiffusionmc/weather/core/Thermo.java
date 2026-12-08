package com.github.xandergos.terraindiffusionmc.weather.core;

/** Moist thermodynamics shared by sim, point diagnosis, client and harness. SI units unless the name says otherwise. */
public final class Thermo {
    private Thermo() {}
    public static final double G = 9.80665, CP = 1004.0, RD = 287.04, RV = 461.5, LV = 2.501e6, T0 = 273.15;
    public static final double EPS = RD / RV, KAPPA = RD / CP, L_OVER_CP = LV / CP;     // 2491 K per kg/kg
    /** The single rain/snow threshold of the mod (wet-bulb, °C) and the logistic scale (K). */
    public static final double TW50 = 0.75, TW_SCALE = 0.5;
    /** Bourgouin (2000) areas in K·m (J/kg × T/g): partial melt, complete melt, refreezing = A0 + slope·A_melt. */
    public static final double MELT_PARTIAL = 56.0, MELT_COMPLETE = 370.0, REFREEZE_A0 = 1390.0, REFREEZE_SLOPE = 0.66;
    public static final int NONE = 0, RAIN = 1, SNOW = 2, SLEET_FREEZING = 3, HAIL = 4;        // Air.precipType

    public static double esatW(double tC) { return 6.112 * Math.exp(17.67 * tC / (tC + 243.5)); }     // hPa, Bolton 1980
    public static double esatI(double tC) { return 6.1115 * Math.exp(22.452 * tC / (tC + 272.55)); }  // hPa, over ice
    public static double qFromE(double eHpa, double pHpa) { return EPS * eHpa / (pHpa - (1 - EPS) * eHpa); }
    public static double eFromQ(double q, double pHpa) { return q * pHpa / (EPS + (1 - EPS) * q); }
    public static double qsat(double tC, double pHpa) { return qFromE(esatW(tC), pHpa); }
    public static double rh(double q, double tC, double pHpa) { return Math.max(0, Math.min(1, eFromQ(q, pHpa) / esatW(tC))); }
    public static double qFromRh(double rh, double tC, double pHpa) { return qFromE(Math.max(0, rh) * esatW(tC), pHpa); }
    /** ICAO standard pressure at zM a.s.l., hPa. */
    public static double pressure(double zM) {
        if (zM <= 11000) return 1013.25 * Math.pow(Math.max(1e-6, 1 - 2.25577e-5 * zM), 5.25588);
        return 226.32 * Math.exp(-(zM - 11000) / 6341.6);
    }
    public static double pressureHypso(double p0Hpa, double dzM, double tMeanK) { return p0Hpa * Math.exp(-G * dzM / (RD * tMeanK)); }
    public static double theta(double tK, double pHpa) { return tK * Math.pow(1000.0 / pHpa, KAPPA); }
    public static double tFromTheta(double thetaK, double pHpa) { return thetaK * Math.pow(pHpa / 1000.0, KAPPA); }
    public static double dewPointFromE(double eHpa) { double l = Math.log(Math.max(1e-9, eHpa) / 6.112); return 243.5 * l / (17.67 - l); }
    public static double dewPoint(double tC, double rh) { return dewPointFromE(Math.max(1e-4, rh) * esatW(tC)); }
    /** Wet-bulb °C: Newton solve of the psychrometric equation (valid −60..+50 °C). */
    public static double wetBulb(double tC, double rh, double pHpa) {
        double e = Math.max(1e-4, Math.min(1, rh)) * esatW(tC);
        double tw = tC - (tC - dewPointFromE(e)) / 3.0;
        for (int i = 0; i < 5; i++) {
            double gp = 6.6e-4 * (1 + 0.00115 * tw) * pHpa;
            double es = esatW(tw);
            double f = es - gp * (tC - tw) - e;
            double df = es * 17.67 * 243.5 / ((tw + 243.5) * (tw + 243.5)) + gp - 6.6e-4 * 0.00115 * pHpa * (tC - tw);
            tw -= f / df;
        }
        return Math.min(tw, tC);
    }
    public static double lclHeight(double tC, double tdC) { return Math.max(0, 125.0 * (tC - tdC)); }             // m (Espy)
    /** Saturated adiabatic lapse rate, K/m. */
    public static double moistLapse(double tC, double pHpa) {
        double tK = tC + T0, qs = qsat(tC, pHpa);
        return G * (1 + LV * qs / (RD * tK)) / (CP + LV * LV * qs * EPS / (RD * tK * tK));
    }
    /** Smith-Barstad uplift sensitivity C_w = ρ_s Γ_m / γ, kg/m³ (γ = environmental lapse, K/m, e.g. 0.0065). */
    public static double upliftSensitivity(double tRefC, double pHpa, double gammaEnvKPerM) {
        double rhoS = esatW(tRefC) * 100.0 / (RV * (tRefC + T0));
        return rhoS * moistLapse(tRefC, pHpa) / gammaEnvKPerM;
    }
    public static double vapourScaleHeight(double tRefC, double gammaEnvKPerM) { double tK = tRefC + T0; return RV * tK * tK / (LV * gammaEnvKPerM); }
    /** From conserved S = θ + (L/cp)·q_v (K) and QT (kg/kg) at p: out3 = {T °C, q_v, q_c}. */
    public static void fromConserved(double sK, double qt, double pHpa, double[] out3) {
        double pi = Math.pow(pHpa / 1000.0, KAPPA);
        double tC = (sK - L_OVER_CP * qt) * pi - T0;
        double qs = qsat(tC, pHpa);
        if (qt <= qs) { out3[0] = tC; out3[1] = qt; out3[2] = 0; return; }
        for (int i = 0; i < 3; i++) {
            qs = qsat(tC, pHpa);
            double f = (tC + T0) / pi + L_OVER_CP * qs - sK;
            double df = 1.0 / pi + L_OVER_CP * qs * 17.67 * 243.5 / ((tC + 243.5) * (tC + 243.5));
            tC -= f / df;
        }
        qs = qsat(tC, pHpa);
        out3[0] = tC; out3[1] = Math.min(qt, qs); out3[2] = Math.max(0, qt - qs);
    }
    public static double snowProbability(double twC) { return 1.0 / (1.0 + Math.exp((twC - TW50) / TW_SCALE)); }
    /** Air.precipType at the ground; warmNoseKm = melting area aloft, coldLayerKm = refreezing area below it (K·m). */
    public static int precipType(double rateMmH, double twSfcC, double tSfcC, double warmNoseKm, double coldLayerKm, boolean hail) {
        if (!(rateMmH > 0)) return NONE;
        if (hail) return HAIL;
        double p = snowProbability(twSfcC);
        if (warmNoseKm >= MELT_COMPLETE) {
            if (coldLayerKm >= REFREEZE_A0 + REFREEZE_SLOPE * warmNoseKm) return SLEET_FREEZING;      // ice pellets
            return tSfcC <= 0 ? SLEET_FREEZING : RAIN;                                                // freezing rain : rain
        }
        if (warmNoseKm >= MELT_PARTIAL) return (tSfcC <= 0 || p >= 0.7) ? SLEET_FREEZING : RAIN;
        return p >= 0.7 ? SNOW : p <= 0.3 ? RAIN : SLEET_FREEZING;
    }
    public static boolean freezingRain(double tSfcC, double warmNoseKm, double coldLayerKm) {
        return tSfcC <= 0 && warmNoseKm >= MELT_COMPLETE && coldLayerKm < REFREEZE_A0 + REFREEZE_SLOPE * warmNoseKm;
    }
    /** Vanilla Biome#getTemperature for mod biomes: exactly 0.15 at Tw = TW50 (snow below, rain above). */
    public static float mcTemperature(double twC) { return (float) (0.15 + 0.045 * (twC - TW50)); }

    // ------------------------------------------------------------------
    // WP2 S1: exact LCL (Romps 2017), equivalent potential temperature (Bolton 1980), pseudo-adiabat
    // ------------------------------------------------------------------

    /** Romps (2017, JAS 74:3891) constants: triple point, latent energy at the triple point, heat capacities (J/kg/K). */
    public static final double R_TTRIP = 273.16, R_PTRIP = 611.65, R_E0V = 2.3740e6, R_GGR = 9.81, R_RGASA = 287.04,
            R_RGASV = 461.0, R_CVA = 719.0, R_CVV = 1418.0, R_CVL = 4119.0, R_CPA = R_CVA + R_RGASA, R_CPV = R_CVV + R_RGASV;

    /** Romps' saturation vapour pressure over liquid (Pa) at T (K), consistent with his LCL. */
    public static double rompsEsatL(double tK) {
        return R_PTRIP * Math.pow(tK / R_TTRIP, (R_CPV - R_CVL) / R_RGASV)
                * Math.exp((R_E0V - (R_CVV - R_CVL) * R_TTRIP) / R_RGASV * (1.0 / R_TTRIP - 1.0 / tK));
    }

    /**
     * Exact lifting condensation level (Romps 2017) of air at pressure p (Pa), temperature T (K) and relative humidity
     * over liquid rhl (0..1): out3 = {height above the air (m), temperature at the LCL (K), pressure at the LCL (Pa)}.
     * Analytic in the Lambert W function (branch −1); no iteration on the parcel. Returns the height.
     */
    public static double lclRomps(double pPa, double tK, double rhl, double[] out3) {
        double pv = Math.max(0, Math.min(1, rhl)) * rompsEsatL(tK);
        double qv = R_RGASA * pv / (R_RGASV * pPa + (R_RGASA - R_RGASV) * pv);
        double rgasm = (1 - qv) * R_RGASA + qv * R_RGASV, cpm = (1 - qv) * R_CPA + qv * R_CPV;
        double z, tl;
        if (rhl <= 0) { z = cpm * tK / R_GGR; tl = 0; }
        else if (rhl >= 1) { z = 0; tl = tK; }
        else {
            double a = -(R_CPV - R_CVL) / R_RGASV + cpm / rgasm;
            double b = -(R_E0V - (R_CVV - R_CVL) * R_TTRIP) / (R_RGASV * tK);
            double c = pv / rompsEsatL(tK) * Math.exp(b);
            double ratio = b / (a * lambertWm1(b / a * Math.pow(c, 1.0 / a)));
            tl = ratio * tK;
            z = cpm * tK / R_GGR * (1 - ratio);
        }
        if (out3 != null) {
            out3[0] = z; out3[1] = tl;
            out3[2] = tl > 0 ? pPa * Math.pow(tl / tK, cpm / rgasm) : 0;
        }
        return z;
    }

    /** Lambert W, lower branch (W ≤ −1), for x in [−1/e, 0): Halley iteration from the branch-point or log series. */
    public static double lambertWm1(double x) {
        if (x >= 0 || x < -1.0 / Math.E - 1e-15) return Double.NaN;
        if (x <= -1.0 / Math.E) return -1.0;
        double w;
        if (x < -0.25) {
            double p = -Math.sqrt(2.0 * (1.0 + Math.E * x));
            w = -1.0 + p - p * p / 3.0 + 11.0 / 72.0 * p * p * p;
        } else {
            double l1 = Math.log(-x), l2 = Math.log(-l1);
            w = l1 - l2 + l2 / l1;
        }
        for (int i = 0; i < 30; i++) {
            double ew = Math.exp(w), f = w * ew - x;
            double d = ew * (w + 1) - (w + 2) * f / (2 * w + 2);
            double nw = w - f / d;
            if (Math.abs(nw - w) <= 1e-15 * Math.abs(nw)) { w = nw; break; }
            w = nw;
        }
        return w;
    }

    /** Bolton (1980) eq. 15: temperature at the LCL (K) from T and dew point Td (K). */
    public static double boltonTL(double tK, double tdK) {
        return 1.0 / (1.0 / (tdK - 56.0) + Math.log(tK / tdK) / 800.0) + 56.0;
    }

    /** Mixing ratio (kg/kg) from vapour pressure e and pressure p (hPa). */
    public static double mixingRatio(double eHpa, double pHpa) { return EPS * eHpa / Math.max(1e-6, pHpa - eHpa); }

    /**
     * Equivalent potential temperature (K), Bolton (1980) eq. 43 with T_L from eq. 15 (accurate to ~0.3 K against the
     * exact pseudo-adiabat): T, Td in K, p in hPa.
     */
    public static double thetaEBolton(double tK, double tdK, double pHpa) {
        double e = esatW(tdK - T0);
        double r = 1000.0 * mixingRatio(e, pHpa);                                     // g/kg
        double tl = boltonTL(tK, tdK);
        return tK * Math.pow(1000.0 / pHpa, 0.2854 * (1 - 0.00028 * r))
                * Math.exp((3.376 / tl - 0.00254) * r * (1 + 0.00081 * r));
    }

    /** Virtual temperature (K) of air at T (K) with vapour mixing ratio r (kg/kg) and liquid/ice rl (kg/kg). */
    public static double virtualT(double tK, double r, double rl) { return tK * (1 + r / EPS) / (1 + r + rl) ; }

    /**
     * dT/dp (K/hPa) along the saturated pseudo-adiabat at T (K), p (hPa), all condensate removed: the AMS Glossary's
     * pseudoadiabatic lapse rate g(1+r)(1+L r/(R_d T))/(c_pd + r c_pv + L² r(ε+r)/(R_d T²)) turned into pressure with the
     * hydrostatic dz/dp = −R_d T_v/(g p), and L(T) = 2.501e6 − 2370 (T − 273.15) J/kg.
     */
    public static double pseudoAdiabatDTdP(double tK, double pHpa) {
        double rs = mixingRatio(esatW(tK - T0), pHpa);
        double l = 2.501e6 - 2370.0 * (tK - T0);
        return (RD * tK + l * rs) * (1 + rs / EPS) / (pHpa * (CP + rs * 1870.0 + l * l * rs * (EPS + rs) / (RD * tK * tK)));
    }

    /** Temperature (K) on the pseudo-adiabat through (t0 K, p0 hPa) at p1 hPa: RK4 in steps of ≤ 5 hPa. */
    public static double pseudoAdiabatT(double t0K, double p0Hpa, double p1Hpa) {
        int n = Math.max(1, (int) Math.ceil(Math.abs(p1Hpa - p0Hpa) / 5.0));
        double h = (p1Hpa - p0Hpa) / n, t = t0K, p = p0Hpa;
        for (int i = 0; i < n; i++) {
            double k1 = pseudoAdiabatDTdP(t, p), k2 = pseudoAdiabatDTdP(t + 0.5 * h * k1, p + 0.5 * h);
            double k3 = pseudoAdiabatDTdP(t + 0.5 * h * k2, p + 0.5 * h), k4 = pseudoAdiabatDTdP(t + h * k3, p + h);
            t += h * (k1 + 2 * k2 + 2 * k3 + k4) / 6.0;
            p += h;
        }
        return t;
    }
}
