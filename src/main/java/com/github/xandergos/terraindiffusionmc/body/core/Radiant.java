package com.github.xandergos.terraindiffusionmc.body.core;

/**
 * Mean radiant temperature at a standing person (VDI 3787 / Kántor &amp; Unger 2011, simplified): short-wave from
 * the sun's beam (projected-area factor), diffuse sky and ground reflection; long-wave from the sky (Swinbank
 * clear-sky emissivity, brightened toward the horizon a standing person mostly sees), the ground (sun-warmed,
 * night-cooled, at most 0 on snow) and nearby heat sources. Pure Java.
 */
public final class Radiant {
    private Radiant() {
    }

    public static final double SIGMA = 5.67e-8, EPS_P = 0.97, ALPHA_K = 0.70;
    /** Long-wave absorptivity of skin and clothing for a source. */
    public static final double SRC_ABS = 0.9;
    /**
     * Projected-area factors of a standing person (VDI 3787): seen from the side 0.22, from straight above or
     * below 0.06 (a floor of lava, a fire overhead).
     */
    public static final double FP_SIDE = 0.22, FP_VERT = 0.06;
    /**
     * Source heat absorbed by the body saturates toward this, W/m² of body ({@code C·tanh(q/C)}): a game limit,
     * so the shore of a lava sea is heat stress over minutes rather than the lethal flux a real one gives.
     */
    public static final double SRC_CAP = 400;

    /**
     * Share of a source's flux (on a surface facing it) that a standing body takes: long-wave absorptivity × the
     * body's projected area seen from the source's direction, {@code vert = |dy|/d} (0: level with the body, 1:
     * straight below or above).
     */
    public static double share(double vert) {
        double v = BodyPhysics.clamp01(Math.abs(vert));
        return SRC_ABS * (FP_SIDE * (1 - v) + FP_VERT * v);
    }

    /** The sky and ground around a body. */
    public static final class Scene {
        /** Air temperature, degC. */
        public double ta;
        /** Sun altitude (deg), beam normal to the sun reaching the body (W/m², 0 when hidden), diffuse horizontal. */
        public double sunAltDeg, beam, diffuse;
        /** Sky view 0..1 (0 indoors), cloud cover 0..1, ground albedo, snow on the ground. */
        public double svf = 1, cloud, albedo = 0.2;
        public boolean snow;
        /** Short-wave absorptivity of the body and clothing. */
        public double alphaK = ALPHA_K;
        /**
         * Heat from sources absorbed by the body, W/m² of body: each source's {@link #sourceFlux} times
         * {@link #share} for its direction, summed.
         */
        public double qAbsorbed;
    }

    /** Projected-area factor of a standing person for the sun at {@code betaDeg}. */
    public static double fp(double betaDeg) {
        double b = Math.max(0, betaDeg);
        return 0.308 * Math.cos(Math.toRadians(b * (0.998 - b * b / 50000)));
    }

    /** Mean radiant temperature, degC. */
    public static double tmrt(Scene s) {
        double tk = s.ta + 273.15;
        double beta = Math.max(0, s.sunAltDeg), sinB = Math.sin(Math.toRadians(beta));
        double isun = s.sunAltDeg > 0 ? Math.max(0, s.beam) : 0;
        double svf = BodyPhysics.clamp01(s.svf), n = BodyPhysics.clamp01(s.cloud);
        double dif = Math.max(0, s.diffuse) * svf;
        double sk = s.alphaK * (fp(beta) * isun + 0.5 * dif + 0.5 * s.albedo * (dif + isun * sinB));
        double epsClear = 9.2e-6 * tk * tk;
        double epsSky = (1 - n) * epsClear + n;
        epsSky = epsSky + (1 - epsSky) * 0.5;   // a standing person sees mostly the bright sky near the horizon
        double bb = SIGMA * Math.pow(tk, 4);
        double ldn = svf * epsSky * bb + (1 - svf) * bb;
        boolean night = s.sunAltDeg <= 0;
        double tg = s.ta + 0.015 * isun * sinB - (night ? 2.0 * (1 - n) * svf : 0);
        if (s.snow) tg = Math.min(tg, 0);
        double lup = 0.95 * SIGMA * Math.pow(tg + 273.15, 4) + 0.05 * ldn;
        double q = sourcesCapped(s.qAbsorbed);
        double sstr = sk + EPS_P * (0.5 * ldn + 0.5 * lup) + q;
        return Math.pow(Math.max(1, sstr) / (EPS_P * SIGMA), 0.25) - 273.15;
    }

    /** Absorbed source heat after the soft limit {@link #SRC_CAP}, W/m² of body. */
    public static double sourcesCapped(double q) {
        return SRC_CAP * Math.tanh(Math.max(0, q) / SRC_CAP);
    }

    /**
     * Flux from one source on a surface facing it, W/m²: {@code ε·σ·(Ts⁴ − Ta⁴)·F}, view factor
     * {@code F = min(0.5, A·cosθ/(π·d²))}, d at least 0.6 m.
     */
    public static double sourceFlux(double tsC, double eps, double area, double cos, double d, double taC) {
        double dd = Math.max(0.6, d);
        double f = Math.min(0.5, area * Math.max(0, cos) / (Math.PI * dd * dd));
        double ts = tsC + 273.15, ta = taC + 273.15;
        return Math.max(0, eps * SIGMA * (ts * ts * ts * ts - ta * ta * ta * ta) * f);
    }
}
