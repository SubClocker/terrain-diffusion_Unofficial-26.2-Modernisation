package com.github.xandergos.terraindiffusionmc.weather.core;

/**
 * Wind hazards (#74), the pure maths (no game classes): what a strong felt wind does to walking, jumping, gliding and
 * boating, and how much blowing rain, snow, sand and dust sting unprotected eyes. Wind is in m/s; per-tick values are
 * blocks per tick (1 block = 1 m at player scale; wind in b/t is U/20). Every function caps the wind at
 * {@link #U_CAP}, so a freak 47 m/s felt wind on an alpine ridge is a firm storm, not a launch.
 */
public final class WindHazard {
    private WindHazard() {}

    /** The felt wind every hazard is capped at, m/s (about 137 km/h, Beaufort 12). */
    public static final double U_CAP = 38.0;
    /** Lower bounds of Beaufort 1..12, m/s (10 m wind). */
    private static final double[] BFT = {0.5, 1.6, 3.4, 5.5, 8.0, 10.8, 13.9, 17.2, 20.8, 24.5, 28.5, 32.7};
    private static final String[] BFT_NAMES = {"calm", "light air", "light breeze", "gentle breeze", "moderate breeze",
            "fresh breeze", "strong breeze", "near gale", "gale", "strong gale", "storm", "violent storm", "hurricane force"};
    /** Most-ground horizontal drag per tick on normal blocks: 0.6 friction × 0.91 → 1 − 0.546. */
    public static final double GROUND_SLIP = 1.0 - 0.546;

    public static double cap(double u) {
        return Double.isFinite(u) ? Math.max(0.0, Math.min(U_CAP, u)) : 0.0;
    }

    /** The Beaufort number of a wind (0..12). */
    public static int beaufort(double u) {
        int b = 0;
        while (b < BFT.length && u >= BFT[b]) b++;
        return b;
    }

    public static String beaufortName(int b) {
        return BFT_NAMES[Math.max(0, Math.min(12, b))];
    }

    public static double smoothstep(double e0, double e1, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    static double sat(double x) {
        return Math.max(0.0, Math.min(1.0, x));
    }

    // ------------------------------------------------------------------
    // Movement
    // ------------------------------------------------------------------

    /** Share of walking speed lost straight into the wind (0..0.65); none below 10 m/s. */
    public static double headLoss(double u) {
        double r = sat((cap(u) - 10.0) / 23.0);
        return 0.65 * Math.pow(r, 1.2);
    }

    /** Share of speed gained with the wind straight behind (0..0.12). */
    public static double tailGain(double u) {
        return 0.18 * headLoss(u);
    }

    /**
     * The walking speed multiplier.
     *
     * @param c  cosine between the movement and where the wind blows to (−1 straight into it, +1 straight with it)
     * @param sk server strength times the entity's factor
     */
    public static double multiplier(double u, double c, double sk) {
        double m = 1.0 - sk * headLoss(u) * Math.max(0.0, -c) + sk * tailGain(u) * Math.max(0.0, c);
        return Math.max(0.3, Math.min(1.15, m));
    }

    /** Push along the wind on the ground (b/t²), times strength × entity factor; Beaufort 8 and up. */
    public static double groundPush(double u, double sk) {
        double uc = cap(u);
        double q = Math.max(0.0, Math.min(1.3, (uc * uc - 17.2 * 17.2) / (32.7 * 32.7 - 17.2 * 17.2)));
        return sk * 0.032 * q;
    }

    /**
     * Scales the ground push on slippery blocks so the drift there is at most twice the normal one.
     *
     * @param blockFriction the block's friction (0.6 normal, 0.98 ice)
     */
    public static double slipperyScale(double blockFriction) {
        // equilibrium drift ∝ a·d/(1 − d) with d = 0.91·friction; normal ground has d = 0.546
        double d = 0.91 * blockFriction, slip = 1.0 - d;
        if (slip <= 1e-4 || d <= 0) return 0.0;
        double normal = (1.0 - GROUND_SLIP) / GROUND_SLIP;
        return Math.min(1.0, 2.0 * normal * slip / d);
    }

    /** Ground creep standing still, blocks per second (the equilibrium of the push against ground drag). */
    public static double groundCreep(double u, double sk) {
        double a = groundPush(u, sk);
        double f = 1.0 - GROUND_SLIP;
        return a * f / (1.0 - f) * 20.0;
    }

    /** Relaxation rate toward the wind in the air, 1/tick (before strength × factor). */
    public static double airK(double u) {
        double uc = cap(u);
        return 0.004 * (uc / 20.0) * smoothstep(10.0, 14.0, uc);
    }

    /** The largest airborne push, b/t². */
    public static final double AIR_MAX = 0.015;

    /**
     * The airborne push toward the wind on one axis is {@code sk·airK·(w − v)}; this returns the scale applied to the
     * vector (w − v) after the {@link #AIR_MAX} cap. {@code relLen} is |w − v| in b/t.
     */
    public static double airScale(double u, double sk, double relLen) {
        double k = sk * airK(u);
        if (k <= 0 || relLen <= 1e-9) return 0.0;
        double a = k * relLen;
        return a > AIR_MAX ? AIR_MAX / relLen : k;
    }

    /** Airborne drift equilibrium speed (b/s) with vanilla air drag 0.91 per tick, starting from rest. */
    public static double airDriftEq(double u, double sk) {
        double w = cap(u) / 20.0, v = 0;
        for (int i = 0; i < 400; i++) v = (v + airScale(u, sk, Math.abs(w - v)) * (w - v)) * 0.91;
        return v * 20.0;
    }

    /** Sideways drift of a 12-tick jump from rest, blocks. */
    public static double jumpDrift(double u, double sk) {
        double w = cap(u) / 20.0, v = 0, x = 0;
        for (int i = 0; i < 12; i++) {
            v = (v + airScale(u, sk, Math.abs(w - v)) * (w - v)) * 0.91;
            x += v;
        }
        return x;
    }

    /** Elytra drift acceleration along the wind, b/t² (modest). */
    public static double elytraPush(double u) {
        double uc = cap(u);
        return Math.min(0.0025, 0.0015 * (uc / 20.0) * smoothstep(10.0, 15.0, uc));
    }

    /** Boat drift acceleration along the wind on open water, b/t². */
    public static double boatPush(double u) {
        double uc = cap(u);
        return Math.min(0.01, 0.005 * (uc / 20.0) * (uc / 20.0) * smoothstep(12.0, 16.0, uc));
    }

    /** Boat drift speed (b/s) at water drag 0.9. */
    public static double boatDrift(double u) {
        return boatPush(u) * 0.9 / 0.1 * 20.0;
    }

    /** A mob's factor from its width: small ones drift more (chickens, rabbits), big ones hardly (ravagers). */
    public static double mobK(double bbWidth) {
        return 0.5 * Math.max(0.5, Math.min(1.6, 0.6 / Math.max(0.1, bbWidth)));
    }

    // ------------------------------------------------------------------
    // Eyes
    // ------------------------------------------------------------------

    /** Driving rain: rain (mm/h) blown by the wind. */
    public static double drivingRain(double precipMmH, double u) {
        return sat(precipMmH / 6.0) * smoothstep(7.0, 16.0, cap(u));
    }

    /** Falling snow blown by the wind (precip as water, mm/h). */
    public static double fallingSnow(double precipMmH, double u) {
        return sat(precipMmH / 2.0) * smoothstep(5.0, 12.0, cap(u));
    }

    /** Blowing snow off a snow cover without any snowfall: fetch × above the lifting threshold (dry snow only). */
    public static double blowingSnow(double snowFetch, double u, double tC, boolean fresh) {
        if (tC >= -1.0 || snowFetch <= 0) return 0.0;
        return sat(snowFetch) * sat((cap(u) - MicroState.blowingThreshold(tC, fresh)) / 4.0);
    }

    /** Dryness of the ground for sand and dust (0 soaked .. 1 dry) from wetness 0..1. */
    public static double dryness(double wet) {
        return 1.0 - sat(1.5 * Math.max(0.0, wet));
    }

    /** Sand lifted by the wind (saltation of dune sand starts at about 6–7 m/s). */
    public static double sand(double sandFetch, double dry, double u) {
        return sat(sandFetch) * sat(dry) * smoothstep(6.5, 12.0, cap(u));
    }

    /** Dust off bare dry soil. */
    public static double dust(double dustFetch, double dry, double u) {
        return 0.7 * sat(dustFetch) * sat(dry) * smoothstep(9.0, 16.0, cap(u));
    }

    /** Sources combined: 1 − Π(1 − P_i). */
    public static double combine(double... p) {
        double clear = 1.0;
        for (double x : p) clear *= 1.0 - sat(x);
        return 1.0 - clear;
    }

    /**
     * How exposed the eyes are by facing: 1 into the wind, 0.4 side-on, 0.2 with the back to it; looking down 45°–80°
     * shields them (×0.6).
     *
     * @param c        cosine between the look (horizontal) and where the wind comes FROM (1: facing into it)
     * @param pitchDeg the view's pitch, degrees (positive looking down)
     */
    public static double facing(double c, double pitchDeg) {
        double h = (1.0 + Math.max(-1.0, Math.min(1.0, c))) / 2.0;
        double e = 0.2 + 0.8 * h * h;
        double down = smoothstep(45.0, 80.0, pitchDeg);
        return e * (1.0 - 0.4 * down);
    }

    /**
     * The sting in the eyes, 0..1.
     *
     * @param p        particulates (combined)
     * @param facing   {@link #facing}
     * @param guard    head protection of the eyes 0..1
     * @param grit     1.2 for sand or dust, 1 otherwise
     * @param strength the client's slider (0..1.5)
     */
    public static double sting(double p, double facing, double guard, double grit, double strength) {
        return sat(p * facing * (1.0 - sat(guard)) * grit * strength);
    }
}
