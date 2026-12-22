package com.github.xandergos.terraindiffusionmc.lem;

import java.util.stream.IntStream;

/**
 * How ground changes the rain: the linear model of orographic precipitation of Smith and Barstad (2004), "A Linear
 * Theory of Orographic Precipitation", J. Atmos. Sci. 61, 1377-1391. In Fourier space, with {@code sigma = U k + V l},
 * <pre>
 *   P(k, l) = C_w i sigma h(k, l) / [ (1 - i m H_w) (1 + i sigma tau_c) (1 + i sigma tau_f) ]
 *   m = sgn(sigma) sqrt( (N_m^2 - sigma^2) / sigma^2 (k^2 + l^2) )        (i |m| where sigma^2 &gt; N_m^2: evanescent)
 * </pre>
 * air forced up a slope condenses its water; the cloud takes {@code tau_c} to turn to drops and {@code tau_f} to fall,
 * so the rain is carried downwind, and air sinking behind the crest dries out: wet windward flanks, rain shadows.
 * Checked against the Python port of R. Lange (orographic-precipitation) on a Gaussian hill.
 *
 * <p>The wind differs from place to place on a planet, so the ground is taken in overlapping windows of
 * {@link #N} cells, each with the wind of its middle, blended by Hann weights. The model gives the rain of a wet
 * spell (mm/h); over a year a place gets its climate's rain times {@code max(0, 1 + P / P0)} with P0 = 1 mm/h the
 * rain of a wet spell over flat ground, averaged over three wind directions 40 degrees apart (weights 1, 2, 1).
 */
public final class OrographicRain {
    private OrographicRain() {
    }

    /** Conversion and fall-out times (s), moist stability (1/s), water-vapour scale height (m). */
    static final double TAU_C = 1000, TAU_F = 1000, NM = 0.005, HW = 2500;
    /** Uplift sensitivity (kg/m3) at 15 degC; it goes with the water the air holds (about 6 % per K). */
    static final double CW = 0.004;
    /** Rain (mm/h) of a wet spell over flat ground. */
    static final double P0 = 1.0;
    /** Bounds of the factor. */
    static final float MIN = 0.45f, MAX = 2.5f;
    /** Window size (cells, a power of 2). */
    static final int N = 128;

    /**
     * The factor by which ground {@code z} (m) changes each cell's yearly rain (1 = not at all).
     *
     * @param w,h   columns (periodic) and rows
     * @param dx,dy spacing (m), east-west per row
     * @param u,v   prevailing wind (m/s, east and north) per row
     * @param t     sea-level temperature (degC)
     */
    public static float[] factor(float[] z, int w, int h, double[] dx, double dy, double[] u, double[] v, float[] t) {
        final int nx = (w + N / 2 - 1) / (N / 2), ny = (h + N / 2 - 1) / (N / 2) + 1;
        final float[] win = new float[N], taper = new float[N];
        for (int i = 0; i < N; i++) {
            win[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * (i + 0.5) / N));
            taper[i] = Math.min(1f, Math.min(i + 0.5f, N - i - 0.5f) / 10f);
        }
        final float[] num = new float[w * h], den = new float[w * h];
        // rows of windows two apart do not touch: each half in parallel
        for (int half = 0; half < 2; half++) {
            final int h0 = half;
            IntStream.range(0, (ny + 1 - half) / 2).parallel().forEach(q -> {
                int wy = 2 * q + h0, r0 = wy * (N / 2) - N / 2;
                double[] re = new double[N * N], im = new double[N * N], pr = new double[N * N], pi = new double[N * N];
                Fft fft = new Fft(N);
                float[] f = new float[N * N];
                for (int wx = 0; wx < nx; wx++) {
                    int c0 = (int) Math.round((double) wx * w / nx);
                    float hi = 0;
                    for (int r = 0; r < N; r++) {
                        int rr = r0 + r;
                        for (int c = 0; c < N; c++) {
                            float e = rr < 0 || rr >= h ? 0f : z[rr * w + (c0 + c) % w];
                            hi = Math.max(hi, e);
                            re[r * N + c] = e * taper[r] * taper[c];
                            im[r * N + c] = 0;
                        }
                    }
                    int rm = Math.max(0, Math.min(h - 1, r0 + N / 2));
                    java.util.Arrays.fill(f, 1f);
                    if (hi > 150) {
                        fft.forward2(re, im);
                        double cw = CW * Math.exp(0.06 * (Math.max(-10, Math.min(28, t[rm * w + (c0 + N / 2) % w])) - 15));
                        double sp = Math.max(5, Math.hypot(u[rm], v[rm])), dir = Math.atan2(v[rm], u[rm]);
                        java.util.Arrays.fill(f, 0f);
                        for (int a = -1; a <= 1; a++) {
                            double th = dir + a * 0.7;
                            System.arraycopy(re, 0, pr, 0, pr.length);
                            System.arraycopy(im, 0, pi, 0, pi.length);
                            transfer(pr, pi, dx[rm], dy, sp * Math.cos(th), sp * Math.sin(th), cw);
                            fft.inverse2(pr, pi);
                            float wt = a == 0 ? 0.5f : 0.25f;
                            for (int k = 0; k < f.length; k++) f[k] += wt * (float) Math.max(0, 1 + pr[k] * 3600 / P0);
                        }
                    }
                    for (int r = 0; r < N; r++) {
                        int rr = r0 + r;
                        if (rr < 0 || rr >= h) continue;
                        for (int c = 0; c < N; c++) {
                            int k = rr * w + (c0 + c) % w;
                            float wt = win[r] * win[c];
                            num[k] += wt * Math.max(MIN, Math.min(MAX, f[r * N + c]));
                            den[k] += wt;
                        }
                    }
                }
            });
        }
        for (int k = 0; k < num.length; k++) num[k] = den[k] > 0 ? num[k] / den[k] : 1f;
        return num;
    }

    /** Multiplies the transform of the ground (rows southwards) by the model's transfer function (kg/m2/s = mm/s). */
    static void transfer(double[] re, double[] im, double dx, double dy, double u, double v, double cw) {
        int n = (int) Math.round(Math.sqrt(re.length));
        for (int r = 0; r < n; r++) {
            double l = -2 * Math.PI * (r <= n / 2 ? r : r - n) / (n * dy);
            for (int c = 0; c < n; c++) {
                double k = 2 * Math.PI * (c <= n / 2 ? c : c - n) / (n * dx), s = u * k + v * l;
                int i = r * n + c;
                if (Math.abs(s) < 1e-12) {
                    re[i] = im[i] = 0;
                    continue;
                }
                double m2 = (NM * NM - s * s) / (s * s) * (k * k + l * l), m = Math.sqrt(Math.abs(m2));
                // 1 - i m Hw: m real (propagating) or i |m| (evanescent)
                double ar = m2 >= 0 ? 1 : 1 + m * HW, ai = m2 >= 0 ? -Math.signum(s) * m * HW : 0;
                double br = 1 - s * s * TAU_C * TAU_F, bi = s * (TAU_C + TAU_F);
                double dr = ar * br - ai * bi, di = ar * bi + ai * br, d = dr * dr + di * di;
                // i s cw / (dr + i di)
                double tr = cw * s * di / d, ti = cw * s * dr / d;
                double x = re[i] * tr - im[i] * ti;
                im[i] = re[i] * ti + im[i] * tr;
                re[i] = x;
            }
        }
    }

    /** Radix-2 complex transform of n x n fields. */
    static final class Fft {
        final int n;
        final double[] cos, sin;
        final int[] rev;
        final double[] tr, ti;

        Fft(int n) {
            this.n = n;
            cos = new double[n / 2];
            sin = new double[n / 2];
            rev = new int[n];
            tr = new double[n];
            ti = new double[n];
            for (int i = 0; i < n / 2; i++) {
                cos[i] = Math.cos(2 * Math.PI * i / n);
                sin[i] = Math.sin(2 * Math.PI * i / n);
            }
            int bits = Integer.numberOfTrailingZeros(n);
            for (int i = 0; i < n; i++) rev[i] = Integer.reverse(i) >>> (32 - bits);
        }

        void forward2(double[] re, double[] im) {
            pass(re, im, 1);
        }

        void inverse2(double[] re, double[] im) {
            pass(re, im, -1);
            double s = 1.0 / ((double) n * n);
            for (int i = 0; i < re.length; i++) {
                re[i] *= s;
                im[i] *= s;
            }
        }

        private void pass(double[] re, double[] im, int sign) {
            for (int r = 0; r < n; r++) line(re, im, r * n, 1, sign);
            for (int c = 0; c < n; c++) line(re, im, c, n, sign);
        }

        private void line(double[] re, double[] im, int at, int step, int sign) {
            for (int i = 0; i < n; i++) {
                tr[rev[i]] = re[at + i * step];
                ti[rev[i]] = im[at + i * step];
            }
            for (int len = 2; len <= n; len <<= 1) {
                int half = len / 2, st = n / len;
                for (int i = 0; i < n; i += len)
                    for (int j = 0; j < half; j++) {
                        double c = cos[j * st], s = -sign * sin[j * st];
                        int a = i + j, b = a + half;
                        double x = tr[b] * c - ti[b] * s, y = tr[b] * s + ti[b] * c;
                        tr[b] = tr[a] - x;
                        ti[b] = ti[a] - y;
                        tr[a] += x;
                        ti[a] += y;
                    }
            }
            for (int i = 0; i < n; i++) {
                re[at + i * step] = tr[i];
                im[at + i * step] = ti[i];
            }
        }
    }
}
