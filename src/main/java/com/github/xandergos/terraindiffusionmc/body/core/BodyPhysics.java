package com.github.xandergos.terraindiffusionmc.body.core;

/**
 * The body's heat balance: one core node with a quasi-steady skin (ISO 7730 / Gagge two-node style). Metabolic heat
 * from activity and shivering; skin blood flow and regulatory sweating; dry loss by convection and radiation through
 * the clothing (ISO 9920 with wind and walking correction), evaporation from the skin and the breath; the core warms
 * or cools by {@code dTc/dt = S·AD/(m·c)}. Pure Java, no Minecraft.
 *
 * <p>Constants from the calibration prototype ({@code calib2.py 9 1.5 2.5 6}): the tissue conductance floor
 * {@link #K_MIN} is 9 W/m²K, not Gagge's 5.28, which left a naked body in a blizzard warm forever.
 */
public final class BodyPhysics {
    private BodyPhysics() {
    }

    public static final double MASS = 75, C_BODY = 3490, HEAT_CAP = MASS * C_BODY, AD = 1.9, MET = 58.2;
    public static final double HR = 4.7, LR = 16.5;
    /** Tissue conductance floor in air and in water, exercise opening it (W/m²K per MET over 1.2). */
    public static final double K_MIN = 9.0, K_MIN_WATER = 15.0, K_EX = 1.5;
    /** Sustained shivering, MET at most. */
    public static final double SHIV_MAX = 2.5;
    /** Heat of the water clothing and skin hold when soaked (J): about 250 g as latent heat. */
    public static final double W_CAP = 0.6e6;
    /** Wetting per physiological second per mm/h of rain on an unshed body: 8 mm/h soaks it in about 10 minutes. */
    public static final double RAIN_SOAK = 1.0 / (8 * 480);
    /** Lowest skin temperature (it freezes there; #70 frostbite). */
    public static final double TSK_MIN = -1.0;
    /** Longest step taken at once, physiological s (longer steps are split). */
    public static final double MAX_STEP = 30.0;

    /** What one step found (W/m² unless noted). */
    public static final class Diag {
        public double tsk, m, shiv, k, dry, esk, ersw, emax, res, s, wsk, to, tout;

        /** Net heat gain of the whole body, W. */
        public double netW() {
            return s * AD;
        }
    }

    /** Convective coefficient in air, W/m²K (Mitchell / ISO 7933, natural convection floor). */
    public static double hcAir(double v) {
        return Math.max(3.1, 8.3 * Math.pow(Math.max(v, 0.1), 0.6));
    }

    /** Convective coefficient in water, W/m²K (Boutelier still ~230 to Nadel swimming ~460). */
    public static double hWater(double v) {
        return 200 + 130 * Math.min(Math.max(v, 0), 2);
    }

    /** ISO 9920 / Havenith dynamic insulation factor for wind {@code v} and walking {@code w} (m/s). */
    public static double clothingCorrection(double v, double w) {
        double vv = Math.min(Math.max(v, 0.15), 3.5) - 0.15, ww = Math.min(Math.max(w, 0), 1.2);
        return Math.exp(-0.281 * vv + 0.044 * vv * vv - 0.492 * ww + 0.176 * ww * ww);
    }

    /**
     * Advances {@code st} by {@code dt} physiological seconds under {@code in}; {@code d} (may be null) gets the last
     * sub-step's fluxes.
     */
    public static void step(BodyState st, BodyInputs in, double dt, Diag d) {
        if (d == null) d = new Diag();
        if (!(dt > 0)) {
            fluxes(st, in, d);
            return;
        }
        int n = (int) Math.ceil(dt / MAX_STEP);
        double h = dt / n;
        for (int i = 0; i < n; i++) one(st, in, h, d);
    }

    private static void one(BodyState st, BodyInputs in, double dt, Diag d) {
        fluxes(st, in, d);
        if (in.immune) {
            double a = 1 - Math.exp(-dt / 30.0);
            st.core += (BodyState.NORMAL - st.core) * a;
            st.wet -= st.wet * a;
            return;
        }
        st.core += d.s * AD * dt / HEAT_CAP;
        if (!Double.isFinite(st.core)) st.core = BodyState.NORMAL;
        st.core = Math.min(BodyState.CORE_MAX, Math.max(BodyState.CORE_MIN, st.core));
        // wetness: precipitation, immersion, sweat that does not evaporate, drying by evaporation
        double f = clamp01(in.fImm);
        double w = st.wet + Math.max(0, in.wetRate) * dt;
        w += Math.max(0, d.ersw - d.emax) * AD * dt / W_CAP;
        // wet cloth evaporates at the full rate until about half dry, then the wet patches shrink
        w -= Math.min(1, 2 * st.wet) * d.emax * AD * dt / W_CAP;
        w = Math.max(w, f);
        st.wet = Double.isFinite(w) ? clamp01(w) : 0;
    }

    /** Solves the skin for the current core and fills {@code d}; {@code st.skin} keeps the result. */
    public static void fluxes(BodyState st, BodyInputs in, Diag d) {
        double tc = st.core, err = tc - BodyState.NORMAL;
        double f = clamp01(in.fImm);
        double met = Math.max(0.7, in.met);
        double m = met * MET * Math.max(0.1, in.mFactor) + in.extraM;
        double pa = in.pa();

        double clo = Math.max(0, in.clo);
        double icl0 = 0.155 * clo, fcl = 1 + 0.31 * clo;
        double wp = clamp01(in.windproof);
        double icl = icl0 * (wp + (1 - wp) * clothingCorrection(in.v, in.walk));
        double im = Math.max(0.02, in.im);

        // air path: convection and radiation to the operative temperature, through the clothing
        double hc = hcAir(in.v), ha = hc + HR;
        double to = (hc * in.ta + HR * in.tmrt) / ha;
        double ra = icl + 1 / (fcl * ha);
        // water path: wet, compressed clothing
        double hw = Double.isNaN(in.hImm) ? hWater(in.vWater) : Math.max(1, in.hImm);
        double rw = 0.15 * icl + 1 / hw;
        double g = (1 - f) / ra + f / rw;
        double tout = ((1 - f) * to / ra + f * in.tw / rw) / g;
        double re = icl / (LR * im) + 1 / (fcl * LR * hc);
        double kmin = K_MIN + (K_MIN_WATER - K_MIN) * f;
        double kex = K_EX * Math.max(0, met - 1.2);
        double wext = clamp01(st.wet);

        double tsk = Double.isFinite(st.skin) ? st.skin : 33.7;
        double k = kmin, emax = 0, ersw = 0, wsk = 1, esk = 0;
        for (int it = 0; it < 12; it++) {
            double skbf = (6.3 + 200 * Math.max(0, err)) / (1 + 0.5 * Math.max(0, 33.7 - tsk));
            skbf = Math.min(Math.max(skbf, 0.5), 90);
            k = kmin + 1.163 * skbf + kex;
            emax = (1 - f) * Math.max(0, Psychro.es(tsk) - pa) / re;
            ersw = 0.68 * 170 * Math.max(0, err) * Math.exp(Math.max(0, tsk - 33.7) / 10.7);
            wsk = emax > 1e-9 ? 0.06 + 0.94 * Math.min(1, ersw / emax) : 1;
            wsk = Math.max(wsk, wext);
            esk = wsk * emax;
            double next = (k * tc + g * tout - esk) / (k + g);
            tsk = Math.max(TSK_MIN, 0.5 * tsk + 0.5 * next);
        }
        if (!Double.isFinite(tsk)) tsk = 33.7;
        st.skin = tsk;

        double shiv = Math.min(19.4 * Math.max(0, -err) * Math.max(0, 33.7 - tsk), SHIV_MAX * MET * Math.max(0, in.shivCap));
        shiv *= clamp01((tc - 30) / 2);
        double mt = m + shiv;
        double res = 0.0014 * mt * (34 - in.ta) + 0.0173 * mt * (5.87 - pa);
        double core2skin = k * (tc - tsk);
        d.tsk = tsk;
        d.m = m;
        d.shiv = shiv;
        d.k = k;
        d.dry = g * (tsk - tout);
        d.esk = esk;
        d.ersw = ersw;
        d.emax = emax;
        d.res = res;
        d.wsk = wsk;
        d.to = to;
        d.tout = tout;
        d.s = mt - core2skin - res;
    }

    static double clamp01(double x) {
        return x < 0 ? 0 : x > 1 ? 1 : x;
    }
}
