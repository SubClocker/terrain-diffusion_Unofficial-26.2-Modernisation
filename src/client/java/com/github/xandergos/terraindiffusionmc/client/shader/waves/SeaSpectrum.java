package com.github.xandergos.terraindiffusionmc.client.shader.waves;

/**
 * The physics of wind waves, in SI units (metres, seconds, radians), pure Java so it can be checked from the command
 * line. The shader glue ({@code td_photon_waves.glsl}) evaluates the same formulas per pixel; this class is the
 * reference for them, and the CPU side uses it for the sea state's memory and the wave components.
 *
 * <ul>
 *   <li>Dispersion of gravity-capillary waves: {@code ω² = g k + (σ/ρ) k³}.</li>
 *   <li>Fetch- and duration-limited growth of a wind sea: the JONSWAP-based deep-water forms of the Shore
 *       Protection Manual (SPM 1984, ch. 3): {@code g Hs/U² = 0.0016 χ^½}, {@code g Tp/U = 0.2857 χ^⅓} with
 *       {@code χ = g F/U²}, capped at full development ({@code 0.2433}, {@code 8.134}); the duration needed to reach
 *       fetch {@code χ}: {@code g t/U = 68.8 χ^⅔}. The SPM applies them with its adjusted wind speed U_A; here they
 *       are applied with U10 (the Coastal Engineering Manual's newer forms are scaled with u* instead). At full
 *       development they give Pierson & Moskowitz's Hs within 1%. The server's micro-climate uses the same fetch law.</li>
 *   <li>Spectrum: JONSWAP (Hasselmann et al. 1973) with Goda's (1988) normalisation, so its zeroth moment is
 *       {@code Hs²/16} for any peak enhancement γ.</li>
 *   <li>Directional spreading: Mitsuyasu et al. (1975) {@code cos^{2s}(Δθ/2)}.</li>
 *   <li>Surface stress: Large &amp; Pond (1981) drag coefficient.</li>
 *   <li>Whitecap cover: Monahan &amp; O'Muircheartaigh (1980) {@code W = 3.84e-6 U^3.41}.</li>
 *   <li>Short waves in balance with the wind, from some three times the peak's wavenumber to the capillaries:
 *       Elfouhaily et al. (1997), {@link #balance}.</li>
 *   <li>Mean square slope of the whole sea: Cox &amp; Munk (1954) {@code 0.003 + 5.12e-3 U}.</li>
 * </ul>
 */
public final class SeaSpectrum {
    public static final double G = 9.81;
    /** Surface tension over density of sea water, m³/s². */
    public static final double SIGMA_RHO = 7.4e-5;

    private SeaSpectrum() {
    }

    /** Angular frequency (rad/s) of a wave of wavenumber {@code k} (rad/m) in deep water. */
    public static double omega(double k) {
        return Math.sqrt(G * k + SIGMA_RHO * k * k * k);
    }

    /** Group velocity dω/dk (m/s) in deep water. */
    public static double groupVelocity(double k) {
        return (G + 3.0 * SIGMA_RHO * k * k) / (2.0 * omega(k));
    }

    /** Wavenumber (rad/m) of angular frequency {@code w} in deep water (Newton on the full dispersion). */
    public static double wavenumber(double w) {
        double k = w * w / G;
        for (int i = 0; i < 20; i++) {
            double f = omega(k) - w;
            k -= f / groupVelocity(k);
            if (Math.abs(f) < 1e-12 * w) break;
        }
        return k;
    }

    // --- growth (SPM 1984 forms) ---------------------------------------------------------------------------

    /** Fully developed Hs (m) for wind speed U10 (m/s). */
    public static double hsFull(double u) {
        return 0.2433 * u * u / G;
    }

    /** Fetch-limited wind sea {Hs m, Tp s} for wind {@code u} (m/s) over fetch {@code fetchM}. */
    public static double[] fetchLimited(double u, double fetchM) {
        if (u < 0.5 || !(fetchM > 0)) return new double[]{0, 0};
        double chi = G * fetchM / (u * u);
        return new double[]{Math.min(0.2433, 0.0016 * Math.sqrt(chi)) * u * u / G,
                Math.min(8.134, 0.2857 * Math.cbrt(chi)) * u / G};
    }

    /**
     * One step of duration-limited growth: the wind sea of height {@code hs} grows for {@code dt} seconds (model time)
     * under wind {@code u}, towards (never past) the fetch-limited target {@code hsTarget}/{@code tpTarget}. The
     * "equivalent duration" method: the duration that would have grown {@code hs} from calm, plus {@code dt}.
     *
     * @return {Hs m, Tp s}
     */
    public static double[] grow(double hs, double tp, double u, double dt, double hsTarget, double tpTarget) {
        if (u < 0.5 || hsTarget <= 0) return new double[]{Math.min(hs, Math.max(hsTarget, 0)), tp};
        double chiEq = Math.pow(G * Math.max(hs, 0) / (0.0016 * u * u), 2);
        double tEq = 68.8 * Math.pow(chiEq, 2.0 / 3.0) * u / G;
        double chi = Math.pow(G * (tEq + dt) / (68.8 * u), 1.5);
        double h = Math.min(hsTarget, Math.min(0.2433, 0.0016 * Math.sqrt(chi)) * u * u / G);
        double t = Math.min(tpTarget, Math.min(8.134, 0.2857 * Math.cbrt(chi)) * u / G);
        return new double[]{Math.max(h, hs), Math.max(t, Math.min(tp, tpTarget))};
    }

    /** Seconds of steady wind {@code u} to grow a sea from calm to full development. */
    public static double durationToFull(double u) {
        double chi = Math.pow(0.2433 / 0.0016, 2);
        return 68.8 * Math.pow(chi, 2.0 / 3.0) * u / G;
    }

    // --- spectrum ---------------------------------------------------------------------------------

    /** Goda's normalising factor of the JONSWAP spectrum (shape factor β_J). */
    public static double betaJ(double gamma) {
        return 0.0624 / (0.230 + 0.0336 * gamma - 0.185 / (1.9 + gamma)) * (1.094 - 0.01915 * Math.log(gamma));
    }

    /**
     * Peak enhancement: 3.3 (the JONSWAP mean) for a young sea, falling to 1 (Pierson-Moskowitz) at full development
     * (wave age U/cp = 0.83). Linear in U/cp between 0.83 and 3; an interpolation, not a fitted law.
     */
    public static double gamma(double u, double wp) {
        if (wp <= 0) return 1;
        double age = u / (G / wp);
        return 1.0 + 2.3 * Math.max(0, Math.min(1, (age - 0.83) / (3.0 - 0.83)));
    }

    /** JONSWAP S(ω) (m² s) with Goda's normalisation: ∫ S dω = Hs²/16. */
    public static double jonswap(double w, double wp, double hs, double gamma) {
        if (w <= 0 || wp <= 0 || hs <= 0) return 0;
        double x = wp / w, x4 = x * x * x * x;
        double sig = w <= wp ? 0.07 : 0.09;
        double r = Math.exp(-(w - wp) * (w - wp) / (2 * sig * sig * wp * wp));
        return betaJ(gamma) * hs * hs * x4 / w * Math.exp(-1.25 * x4) * Math.pow(gamma, r);
    }

    /** Mitsuyasu's spreading parameter s at ω for a wind sea of peak ωp under wind u. */
    public static double spreadS(double w, double wp, double u) {
        double sMax = Math.max(2, Math.min(40, 11.5 * Math.pow(Math.max(wp * u / G, 1e-3), -2.5)));
        double q = w / wp;
        double s = q < 1 ? sMax * Math.pow(q, 5) : sMax * Math.pow(q, -2.5);
        return Math.max(0.5, Math.min(80, s));
    }

    /** Normalisation G(s) of cos^{2s}(Δ/2) over a full circle, by Stirling's series (within 0.5 % for s ≥ 0.5). */
    public static double spreadNorm(double s) {
        return Math.sqrt(s / (4 * Math.PI)) * (1 + 1 / (8 * s));
    }

    /** The exact normalisation, for checking: 2^{2s-1} Γ(s+1)² / (π Γ(2s+1)). */
    public static double spreadNormExact(double s) {
        return Math.exp((2 * s - 1) * Math.log(2) + 2 * lnGamma(s + 1) - Math.log(Math.PI) - lnGamma(2 * s + 1));
    }

    /** D(Δθ) for spreading s: G(s) cos^{2s}(Δθ/2), per radian. */
    public static double spread(double dTheta, double s) {
        double c = Math.cos(dTheta / 2);
        return spreadNorm(s) * Math.pow(Math.max(c * c, 0), s);
    }

    // --- the short waves ---------------------------------------------------------------------------

    /** The wind's inverse age U10 / cp as the short waves know it: that of a full sea to that of a very young one. */
    public static double inverseAge(double u, double wp) {
        return Math.max(0.84, Math.min(5, u * wp / G));
    }

    /** Peak wavenumber (rad/m) of the sea a wind of that age raises. */
    public static double windPeak(double u, double age) {
        return G / (u * u) * age * age;
    }

    /**
     * Curvature spectrum {@code B(k) = k^3 S(k)} (the slope variance per unit of ln k, all directions) of the waves in
     * balance with the wind beyond its peak: Elfouhaily et al.'s (1997) unified spectrum, its long part running out from the
     * peak and its gravity-capillary part round k = 370 rad/m, which the friction velocity drives. Two changes, both for Cox
     * and Munk's (1954) slopes of the whole sea: a factor U / (U + 1.2 m/s), under which the sum meets them within 10 % from 2 to
     * 20 m/s (without it, it is 80 % too high at 2 m/s and 15 % at 8), and a floor of the short part below 3 m/s,
     * where its logarithm would turn negative while the sea still has ripples.
     */
    public static double balance(double k, double u, double age) {
        double c = omega(k) / k, kp = windPeak(u, age), cp = Math.sqrt(G / kp), q = Math.sqrt(k / kp) - 1, z = k / 370 - 1;
        double z0 = 3.7e-5 * u * u / G * Math.pow(age, 0.9), us = 0.42 * u / Math.log(10 / z0), l = Math.log(us / 0.23);
        double alpha = Math.max(0.002, 0.01 * (1 + (l < 0 ? 1 : 3) * l));
        return (3e-3 * Math.sqrt(age) * cp / c * Math.exp(-age / Math.sqrt(10) * q) + 0.5 * alpha * 0.23 / c * Math.exp(-0.25 * z * z)) * u / (u + 1.2);
    }

    /** How far the short waves' spectrum has taken over from JONSWAP's tail: from 3 to 10 times the peak's wavenumber. */
    public static double balanced(double k, double kp) {
        double x = Math.max(0, Math.min(1, Math.log(k / (3 * kp)) / Math.log(10 / 3.0)));
        return x * x * (3 - 2 * x);
    }

    /** No waves below 1 m/s, all of them from 2 (Kahma and Donelan 1988). */
    public static double onset(double u) {
        double x = Math.max(0, Math.min(1, u - 1));
        return x * x * (3 - 2 * x);
    }

    // --- surface stress, foam, slope ------------------------------------------------------------

    /** Drag coefficient at 10 m (Large & Pond 1981). */
    public static double dragCoefficient(double u) {
        return u < 11 ? 1.2e-3 : (0.49 + 0.065 * u) * 1e-3;
    }

    /** Friction velocity u* (m/s). */
    public static double frictionVelocity(double u) {
        return Math.sqrt(dragCoefficient(u)) * u;
    }

    /** Fraction of the sea covered by whitecaps (Monahan & O'Muircheartaigh 1980), capped at 0.25. */
    public static double whitecapCover(double u) {
        return Math.min(0.25, 3.84e-6 * Math.pow(Math.max(u, 0), 3.41));
    }

    /** Mean square slope of the whole wind-roughened sea (Cox & Munk 1954, clean surface). */
    public static double coxMunkMss(double u) {
        return 0.003 + 5.12e-3 * Math.max(u, 0);
    }

    /** Lanczos approximation of ln Γ(x), x > 0. */
    static double lnGamma(double x) {
        double[] c = {676.5203681218851, -1259.1392167224028, 771.32342877765313, -176.61502916214059,
                12.507343278686905, -0.13857109526572012, 9.9843695780195716e-6, 1.5056327351493116e-7};
        if (x < 0.5) return Math.log(Math.PI / Math.abs(Math.sin(Math.PI * x))) - lnGamma(1 - x);
        x -= 1;
        double a = 0.99999999999980993;
        double t = x + 7.5;
        for (int i = 0; i < 8; i++) a += c[i] / (x + i + 1);
        return 0.5 * Math.log(2 * Math.PI) + (x + 0.5) * Math.log(t) - t + Math.log(a);
    }
}
