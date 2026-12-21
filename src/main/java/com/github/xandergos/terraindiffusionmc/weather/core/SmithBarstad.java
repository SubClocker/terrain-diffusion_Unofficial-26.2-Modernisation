package com.github.xandergos.terraindiffusionmc.weather.core;

/**
 * WP2 S5: the linear theory of orographic precipitation of Smith &amp; Barstad (2004, JAS 61:1377) on a square periodic
 * window, by FFT. Pure Java, deterministic (own radix-2 FFT, StrictMath twiddles), one instance per window size and
 * thread.
 *
 * <p>In Fourier space the column condensation source of saturated flow (U, V) over terrain ĥ(k, l) is
 * <pre>  Ŝ = C_w · iσ ĥ / (1 − i m H_w),   σ = U k + V l,   m = [ (N_m² − σ²)/σ² · (k² + l²) ]^½ </pre>
 * (m real with the sign of σ where σ² &lt; N_m², propagating mountain waves, else imaginary, decaying), C_w = ρ_s Γ_m / γ the
 * uplift sensitivity and H_w = R_v T² / (L γ) the water-vapour scale height ({@link Thermo#upliftSensitivity},
 * {@link Thermo#vapourScaleHeight}). With SB04's two further factors 1/(1 + iστ_c) and 1/(1 + iστ_f) (the conversion
 * and fallout delays, τ_c = τ_f = 1000 s as recommended by SB04) the result is the paper's precipitation field P̂ (before
 * its truncation at zero, the negative part the lee's drying); the sim feeds it to its column as a condensation source
 * (positive) or drying (negative), which the column's microphysics turns into rain (WP2 §6.4: no separate rain field).
 * The delays carry the hydrometeors downwind by U τ ≈ 10-20 km, which also removes the grid-scale noise a 3 km source
 * has without them. The terrain is smoothed at the grid scale first (Gaussian σ = {@link #TERRAIN_SIGMA_M}): it is
 * bilinear between the climate's 7.68 km cells, so its slope kinks are not mountains (and the hydrostatic linear theory
 * is not valid below about 2πU/N anyway).
 *
 * <p>Blocking (closure): the terrain the linear model sees is the large-scale base (Gaussian, σ = {@link #BASE_SIGMA_M})
 * plus the relief above it compressed to the dividing-streamline scale U/N (Sheppard 1956): h_eff = h_b + (U/N)·tanh((h −
 * h_b)·N/U). For Nh/U ≪ 1 the relief is kept; a range far higher than U/N lifts air only by about U/N, the rest of the
 * low-level flow goes around (labelled a closure, as in the plan's regime switch).
 */
public final class SmithBarstad {
    public static final double BASE_SIGMA_M = 30_000.0;
    /**
     * Scale (Gaussian σ, m) above which the terrain is left out (closure): a moving window's slopes of hundreds of km
     * (a plateau rising across it) would wrap round the periodic window into a sawtooth and lift the whole window;
     * air lifted over such scales is the large-scale weather's (L2), not the mountains'.
     */
    public static final double REGIONAL_SIGMA_M = 80_000.0;
    /** Smoothing of the terrain the linear model sees (Gaussian σ, m): the grid scale. */
    public static final double TERRAIN_SIGMA_M = 3_000.0;
    /** SB04's conversion and fallout delays (s). */
    public static final double TAU_C = 1000.0, TAU_F = 1000.0;
    private final int n, logN;
    private final double dx;
    private final double[] re, im, hRe, hIm, cos, sin;
    private final double[] colRe, colIm;

    /** A window of n × n cells (n a power of two) of dx metres. */
    public SmithBarstad(int n, double dx) {
        if (Integer.bitCount(n) != 1) throw new IllegalArgumentException("n must be a power of two");
        this.n = n;
        this.logN = Integer.numberOfTrailingZeros(n);
        this.dx = dx;
        re = new double[n * n];
        im = new double[n * n];
        hRe = new double[n * n];
        hIm = new double[n * n];
        colRe = new double[n];
        colIm = new double[n];
        cos = new double[n / 2];
        sin = new double[n / 2];
        for (int k = 0; k < n / 2; k++) {
            cos[k] = StrictMath.cos(2 * Math.PI * k / n);
            sin[k] = StrictMath.sin(2 * Math.PI * k / n);
        }
    }

    public int size() {
        return n;
    }

    /**
     * The orographic precipitation source (kg m⁻² s⁻¹, negative where the air descends and dries) over the window's terrain h (m,
     * row-major [j * n + i], i along x; values outside the held cells should be filled, e.g. with the window mean).
     *
     * @param u   wind towards +x (m/s)
     * @param v   wind towards +z (m/s)
     * @param nm  moist static stability N_m (1/s)
     * @param nd  dry static stability N (1/s), for the blocking
     * @param cw  uplift sensitivity C_w (kg/m³)
     * @param hw  vapour scale height H_w (m)
     * @param out source, same layout
     */
    public void source(float[] h, double u, double v, double nm, double nd, double cw, double hw, float[] out) {
        source(h, u, v, nm, nd, cw, hw, out, null);
    }

    /**
     * As {@link #source(float[], double, double, double, double, double, double, float[])}; also writes the condensation
     * rate without the delays (C_w times the uplift at the condensation level) into {@code cond} unless it is null.
     */
    public void source(float[] h, double u, double v, double nm, double nd, double cw, double hw, float[] out, float[] cond) {
        int nn = n * n;
        double mean = 0;
        for (int k = 0; k < nn; k++) mean += h[k];
        mean /= nn;
        // edge taper (the window is periodic): relief fades to the mean over the outer eighth
        int edge = Math.max(2, n / 8);
        for (int j = 0; j < n; j++) {
            double tj = taper(j, edge);
            for (int i = 0; i < n; i++) {
                int k = j * n + i;
                re[k] = (h[k] - mean) * tj * taper(i, edge);
                im[k] = 0;
            }
        }
        fft2(re, im, false);
        // large-scale base: Gaussian low-pass
        double dk = 2 * Math.PI / (n * dx);
        double s2 = BASE_SIGMA_M * BASE_SIGMA_M;
        for (int j = 0; j < n; j++) {
            double l = dk * (j <= n / 2 ? j : j - n);
            for (int i = 0; i < n; i++) {
                double k = dk * (i <= n / 2 ? i : i - n);
                double g = Math.exp(-0.5 * (k * k + l * l) * s2);
                int idx = j * n + i;
                hRe[idx] = re[idx] * g;
                hIm[idx] = im[idx] * g;
            }
        }
        fft2(hRe, hIm, true);   // the base in real space (taper included)
        double speed = Math.hypot(u, v);
        double hs = speed / Math.max(1e-3, nd);   // the dividing-streamline scale U/N
        for (int j = 0; j < n; j++) {
            double tj = taper(j, edge);
            for (int i = 0; i < n; i++) {
                int k = j * n + i;
                double full = (h[k] - mean) * tj * taper(i, edge);
                double base = hRe[k];
                re[k] = base + hs * Math.tanh((full - base) / Math.max(1.0, hs));
                im[k] = 0;
            }
        }
        fft2(re, im, false);
        if (cond != null) {
            System.arraycopy(re, 0, hRe, 0, nn);
            System.arraycopy(im, 0, hIm, 0, nn);
        }
        double nm2 = nm * nm;
        for (int j = 0; j < n; j++) {
            double l = dk * (j <= n / 2 ? j : j - n);
            for (int i = 0; i < n; i++) {
                double k = dk * (i <= n / 2 ? i : i - n);
                int idx = j * n + i;
                double sigma = u * k + v * l;
                double k2 = k * k + l * l;
                double hp = (1 - Math.exp(-0.5 * k2 * REGIONAL_SIGMA_M * REGIONAL_SIGMA_M))
                        * Math.exp(-0.5 * k2 * TERRAIN_SIGMA_M * TERRAIN_SIGMA_M);
                if (k2 == 0 || Math.abs(sigma) < 1e-12) {
                    re[idx] = 0;
                    im[idx] = 0;
                    hRe[idx] = 0;
                    hIm[idx] = 0;
                    continue;
                }
                double s2w = sigma * sigma;
                // denominator 1 − i m H_w with m real (propagating) or imaginary (evanescent)
                double dRe, dIm;
                if (s2w < nm2) {
                    double m = Math.signum(sigma) * Math.sqrt((nm2 - s2w) / s2w * k2);
                    dRe = 1;
                    dIm = -m * hw;
                } else {
                    double mi = Math.sqrt((s2w - nm2) / s2w * k2);   // m = i·mi → −i m H_w = mi H_w
                    dRe = 1 + mi * hw;
                    dIm = 0;
                }
                if (cond != null) {   // without the delays
                    double cRe = -cw * hp * sigma * hIm[idx], cIm = cw * hp * sigma * hRe[idx];
                    double cd = dRe * dRe + dIm * dIm;
                    hRe[idx] = (cRe * dRe + cIm * dIm) / cd;
                    hIm[idx] = (cIm * dRe - cRe * dIm) / cd;
                }
                // the delays: (1 − i m H_w)(1 + iστ_c)(1 + iστ_f)
                double ac = sigma * TAU_C, af = sigma * TAU_F;
                double eRe = 1 - ac * af, eIm = ac + af;
                double tRe = dRe * eRe - dIm * eIm, tIm = dRe * eIm + dIm * eRe;
                dRe = tRe;
                dIm = tIm;
                // numerator C_w · iσ · ĥ
                double nRe = -cw * hp * sigma * im[idx], nIm = cw * hp * sigma * re[idx];
                double den = dRe * dRe + dIm * dIm;
                re[idx] = (nRe * dRe + nIm * dIm) / den;
                im[idx] = (nIm * dRe - nRe * dIm) / den;
            }
        }
        fft2(re, im, true);
        for (int k = 0; k < nn; k++) out[k] = (float) re[k];
        if (cond != null) {
            fft2(hRe, hIm, true);
            for (int k = 0; k < nn; k++) cond[k] = (float) hRe[k];
        }
    }

    /** Cosine taper weight of index i in a window of n with an edge band of {@code edge} cells. */
    private double taper(int i, int edge) {
        int d = Math.min(i, n - 1 - i);
        if (d >= edge) return 1.0;
        return 0.5 - 0.5 * Math.cos(Math.PI * (d + 0.5) / edge);
    }

    // ------------------------------------------------------------------
    // FFT (radix-2, in place, row-column)
    // ------------------------------------------------------------------

    private void fft2(double[] r, double[] i, boolean inverse) {
        for (int j = 0; j < n; j++) fft1(r, i, j * n, 1, inverse);
        for (int c = 0; c < n; c++) {
            for (int j = 0; j < n; j++) {
                colRe[j] = r[j * n + c];
                colIm[j] = i[j * n + c];
            }
            fft1(colRe, colIm, 0, 1, inverse);
            for (int j = 0; j < n; j++) {
                r[j * n + c] = colRe[j];
                i[j * n + c] = colIm[j];
            }
        }
        if (inverse) {
            double s = 1.0 / ((double) n * n);
            for (int k = 0; k < n * n; k++) {
                r[k] *= s;
                i[k] *= s;
            }
        }
    }

    private void fft1(double[] r, double[] i, int off, int stride, boolean inverse) {
        // bit reversal
        for (int a = 0; a < n; a++) {
            int b = Integer.reverse(a) >>> (32 - logN);
            if (b > a) {
                int pa = off + a * stride, pb = off + b * stride;
                double t = r[pa]; r[pa] = r[pb]; r[pb] = t;
                t = i[pa]; i[pa] = i[pb]; i[pb] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            int half = len >> 1, step = n / len;
            for (int s = 0; s < n; s += len) {
                for (int k = 0; k < half; k++) {
                    double wr = cos[k * step], wi = inverse ? sin[k * step] : -sin[k * step];
                    int pa = off + (s + k) * stride, pb = off + (s + k + half) * stride;
                    double xr = r[pb] * wr - i[pb] * wi, xi = r[pb] * wi + i[pb] * wr;
                    r[pb] = r[pa] - xr;
                    i[pb] = i[pa] - xi;
                    r[pa] += xr;
                    i[pa] += xi;
                }
            }
        }
    }
}
