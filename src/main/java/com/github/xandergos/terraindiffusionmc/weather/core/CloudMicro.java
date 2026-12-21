package com.github.xandergos.terraindiffusionmc.weather.core;

/**
 * WP2 S4: single-moment bulk cloud microphysics for the regional sim's layers, as pure functions (SI units: mixing
 * ratios kg/kg, densities kg/m³, fluxes kg m⁻² s⁻¹, rates s⁻¹). Every formula is a published closure, named at its
 * method; the constants are the papers' unless stated.
 *
 * <ul>
 *   <li>Partial cloud cover and grid-mean condensate: the uniform sub-grid distribution of total water of Smith (1990,
 *   QJRMS 116:435), with its half-width tied to a critical relative humidity (Sundqvist et al. 1989, MWR 117:1641,
 *   use the same RH_c idea: cloud appears where the grid-mean RH passes RH_c and covers the box at saturation).</li>
 *   <li>Warm rain: Kessler (1969) autoconversion k1·(q_c − q_c0) and accretion k2·q_c·q_r^0.875 (in the form of Klemp
 *   &amp; Wilhelmson 1978, JAS 35:1070), rain-water content from the rain flux with the Klemp-Wilhelmson terminal speed.</li>
 *   <li>Evaporation of rain below cloud (virga): Klemp &amp; Wilhelmson (1978) eq. after Kessler (1969) / Ogura &amp;
 *   Takahashi (1971); sublimation of snow by the same ventilation form over ice (closure: ×{@link #SNOW_SUBL}).</li>
 *   <li>Ice: the Bergeron-Findeisen (WBF) glaciation of mixed-phase cloud on a temperature-dependent time scale (closure:
 *   fastest near −13 °C where e_s,w − e_s,i peaks; Korolev 2003 order of magnitude), homogeneous freezing below −38 °C,
 *   ice autoconversion to snow after Lin, Farley &amp; Orville (1983, JCAM 22:1065), riming and aggregation by falling snow
 *   (Lin et al. 1983 collection form, closure efficiencies), sedimentation of cloud ice (Heymsfield &amp; Donner 1990
 *   order: ~0.5 m/s).</li>
 * </ul>
 */
public final class CloudMicro {
    private CloudMicro() {}

    /** Kessler autoconversion rate (s⁻¹) and accretion coefficient (Klemp &amp; Wilhelmson 1978). */
    public static final double K_AUTO = 1.0e-3, K_ACC = 2.2;
    /** Kessler threshold in-cloud liquid (kg/kg): fewer, larger droplets over the sea rain sooner (closure, N_d by land/sea). */
    public static final double QC0_SEA = 0.3e-3, QC0_LAND = 0.7e-3;
    /** Lin et al. (1983) ice autoconversion threshold (kg/kg; Lin's 1e-3 lowered for cirrus, as in many GCMs). */
    public static final double QI0 = 1.0e-4;
    /** Cloud ice fall speed (m/s), snow fall speed (m/s). */
    public static final double V_ICE = 0.5, V_SNOW = 1.0;
    /** Snow sublimates slower than rain evaporates per mass flux (closure). */
    public static final double SNOW_SUBL = 0.6;

    // ------------------------------------------------------------------
    // Partial cloud (Smith 1990 uniform PDF with the RH_c half-width)
    // ------------------------------------------------------------------

    /**
     * Cloud fraction (0..1) of a layer whose total water qt sits against saturation qs, the sub-grid total water spread
     * uniformly over qt ± (1 − rhc)·qs (Smith 1990): 0 below rhc·qs, 1 from (2 − rhc)·qs.
     */
    public static double cover(double qt, double qs, double rhc) {
        double b = (1 - rhc) * qs;
        if (b <= 0) return qt > qs ? 1 : 0;
        double qn = (qt - qs) / b;
        if (qn <= -1) return 0;
        if (qn >= 1) return 1;
        return 0.5 * (1 + qn);
    }

    /** Grid-mean condensate (kg/kg) of the same distribution: b(1 + Q_N)²/4 inside the band, qt − qs above it. */
    public static double condensate(double qt, double qs, double rhc) {
        double b = (1 - rhc) * qs;
        if (b <= 0) return Math.max(0, qt - qs);
        double qn = (qt - qs) / b;
        if (qn <= -1) return 0;
        if (qn >= 1) return qt - qs;
        return 0.25 * b * (1 + qn) * (1 + qn);
    }

    // ------------------------------------------------------------------
    // Warm rain (Kessler 1969, Klemp & Wilhelmson 1978)
    // ------------------------------------------------------------------

    /** Grid-mean autoconversion (kg/kg/s) of cloud covering a with grid-mean liquid ql (in-cloud ql/a). */
    public static double autoconversion(double ql, double a, double qc0) {
        if (a <= 1e-4 || ql <= 0) return 0;
        double in = ql / a;
        return in > qc0 ? a * K_AUTO * (in - qc0) : 0;
    }

    /** Cloud droplet number (cm⁻³) over land and sea (closure: continental and maritime boundary layers). */
    public static final double ND_LAND = 300, ND_SEA = 80;

    /**
     * Grid-mean autoconversion (kg/kg/s) of boundary-layer cloud after Khairoutdinov &amp; Kogan (2000, MWR 128:229):
     * 1350·q_c^2.47·N_d^−1.79 in cloud (q_c kg/kg, N_d cm⁻³), fitted to LES of stratocumulus drizzle; no threshold.
     */
    public static double autoconversionKK(double ql, double a, double nd) {
        if (a <= 1e-4 || ql <= 0) return 0;
        double in = ql / a;
        return a * 1350.0 * Math.pow(in, 2.47) * Math.pow(nd, -1.79);
    }

    /** Rain water content (kg/kg) of a rain flux F (kg m⁻² s⁻¹) in air of density rho: KW78 terminal speed 36.34(ρq_r)^0.1364. */
    public static double rainContent(double flux, double rho) {
        if (flux <= 0) return 0;
        // ρ q_r V_t = F with V_t = 36.34 (ρ q_r)^0.1364 → ρ q_r = (F / 36.34)^(1/1.1364)
        return Math.pow(flux / 36.34, 1.0 / 1.1364) / rho;
    }

    /** Snow content (kg/kg) of a snow flux at {@link #V_SNOW}. */
    public static double snowContent(double flux, double rho) {
        return flux <= 0 ? 0 : flux / (rho * V_SNOW);
    }

    /** Accretion of cloud liquid ql (grid mean, kg/kg) by rain of content qr (kg/kg): K_ACC·ql·qr^0.875 (kg/kg/s). */
    public static double accretion(double ql, double qr) {
        return ql <= 0 || qr <= 0 ? 0 : K_ACC * ql * Math.pow(qr, 0.875);
    }

    /**
     * Evaporation (kg/kg/s, ≥ 0) of rain of content qr in air with vapour qv, saturation qs, at p (Pa) and density rho
     * (Klemp &amp; Wilhelmson 1978): (1 − q_v/q_vs) C (ρq_r)^0.525 / [ρ (5.4e5 + 2.55e6/(p q_vs))], C = 1.6 + 124.9 (ρq_r)^0.2046.
     */
    public static double evaporation(double qr, double qv, double qs, double pPa, double rho) {
        if (qr <= 0 || qv >= qs) return 0;
        double rq = rho * qr;
        double c = 1.6 + 124.9 * Math.pow(rq, 0.2046);
        return (1 - qv / qs) * c * Math.pow(rq, 0.525) / (rho * (5.4e5 + 2.55e6 / (pPa * qs)));
    }

    // ------------------------------------------------------------------
    // Ice
    // ------------------------------------------------------------------

    /**
     * Time (s) in which a mixed-phase cloud at tC glaciates by the Bergeron-Findeisen process (closure): 30 min near
     * −13 °C, longer towards 0 °C (few ice nuclei, small e_s,w − e_s,i) and below −30 °C; 0 below −38 °C (homogeneous
     * freezing); infinite at and above 0 °C.
     */
    public static double glaciationTime(double tC) {
        if (tC >= 0) return Double.POSITIVE_INFINITY;
        if (tC <= -38) return 0;
        double x = (tC + 13.0) / 8.0;
        return Math.min(2.0e5, 1800.0 * Math.exp(x * x));
    }

    /** Lin et al. (1983) autoconversion of cloud ice to snow (kg/kg/s): 1e-3·exp(0.025 T_C)·(q_i − q_i0). */
    public static double iceAutoconversion(double qi, double tC) {
        return qi > QI0 ? 1.0e-3 * Math.exp(0.025 * Math.min(0, tC)) * (qi - QI0) : 0;
    }

    /**
     * Collection (kg/kg/s) of cloud water or ice q (grid mean) by snow of content qs_snow: the Lin et al. (1983) form
     * E·(π a n0 Γ(3+b) / 4 λ^(3+b))·q, reduced here to a linear rate in the snow content with a bulk efficiency
     * (closure): riming (liquid) efficiency 1, aggregation (ice) 0.1 at 0 °C falling with the temperature.
     */
    public static double snowCollection(double q, double qSnow, boolean liquid, double tC) {
        if (q <= 0 || qSnow <= 0) return 0;
        double e = liquid ? 1.0 : 0.1 * Math.exp(0.025 * Math.min(0, tC));
        return 1.0 * e * q * Math.pow(qSnow, 0.875);
    }

    /** Relaxation time (s) of vapour to ice saturation on existing cloud ice qi (kg/kg) (closure, ~10 min at 10 mg/kg). */
    public static double depositionTime(double qi) {
        return 600.0 * Math.cbrt(1.0e-5 / Math.max(1.0e-8, qi));
    }

    /** Optical depth of a layer: τ = 3 WP / (2 ρ_w r_e), liquid r_e 10 µm, ice 30 µm (ρ_i taken as ρ_w for the effective size). */
    public static double opticalDepth(double lwpKgM2, double iwpKgM2) {
        return 1.5 * (lwpKgM2 / (1000.0 * 10e-6) + iwpKgM2 / (1000.0 * 30e-6));
    }
}
