package com.github.xandergos.terraindiffusionmc.worldgen.wetland;

import java.util.SplittableRandom;

/**
 * Surface patterning of peatlands (hummock-hollow mazes and pools on flat bogs, strings and flarks across the
 * slope of aapa mires), run offline on a periodic lattice to make the templates {@link PeatBog} samples.
 *
 * <p>The core is the nutrient-accumulation model of Rietkerk et al. (2004, "A putative mechanism for bog
 * patterning", Am. Nat. 163, 699-708) and Eppinga et al. (2009, "Nutrients and hydrology indicate the driving
 * mechanisms of peatland surface patterning", Am. Nat. 173, 803-818): vascular plants (biomass {@code B}) on
 * the hummocks transpire more than the bryophytes of the hollows, which lowers the hydraulic head under them, so
 * groundwater, and the nutrients ({@code N}) it carries, flows towards them; the nutrients feed the vascular
 * plants (positive feedback at short range), while the drawdown is screened over a length set by the leakage
 * to the regional water table (the inhibitor at longer range). In a periodic, flat domain this gives the
 * reticulate (maze) pattern of hummock ridges around hollows Eppinga et al. found on flat bogs:
 * <pre>
 *   k lap(h) - c h = e (B - mean B)                       (head under transpiring plants, screened)
 *   q = -k grad(h)                                         (groundwater flux)
 *   dN/dt = N_in - r_N N - u B N/(N+h_N) - div(q N) + D_N lap(N)
 *   dB/dt = g u B N/(N+h_N) (1 - B/K) W - m B + D_B lap(B)
 * </pre>
 * On a slope ({@code S > 0}) the through-flow of the mire is added in the way of Swanson and Grigal (1988,
 * "A simulation model of mire patterning", Oikos 53, 309-314): string peat conducts water less well than flark
 * peat, so the downslope flow ponds behind every string, raising the water table ({@code phi}) just upslope of it:
 * <pre>
 *   div(k_s(B) grad(phi)) - c_d phi = S d k_s / dy,   k_s = 1 - (1 - k_r) B / B_max
 * </pre>
 * and waterlogging, {@code W = exp(-max(phi, 0) / w_0)}, stops vascular growth there. Strings that lie across
 * the flow dam most and win: the maze straightens into arcuate strings perpendicular to the slope (+y) with
 * the wavelength the nutrient feedback selects.
 *
 * <p>Parameter values are dimensionless; they were chosen (by a linear stability analysis of the flat model)
 * so that the pattern-forming instability is present with a wavelength of about 12 cells. The papers' own
 * dimensional values were not available here; the cell size is calibrated to real string spacing in
 * {@link com.github.xandergos.terraindiffusionmc.worldgen.periglacial.PatternTemplates}.
 */
public final class MirePatternModel {
    static final double E = 6.0, K = 1.0, C = 0.02, DN = 0.5, DB = 0.02, NIN = 0.25, RN = 0.03, U = 1.0,
            HN = 0.5, G = 1.0, KB = 3.0, M = 0.15;
    /** String/flark conductivity ratio, dam leakage, waterlogging depth, biomass of a full string. */
    static final double KR = 0.2, CD = 0.05, W0 = 0.3, BMAX = 2.5;
    static final double DT = 0.03;

    final int n;
    final double slope;
    public final double[] b, nu, h, phi;
    private final double[] qx, qy, fx, fy, tmp;
    private final double[] re, im;   // FFT scratch
    private final double[] greenRe;  // 1 / (k * eigen(lap) - c)

    public MirePatternModel(int n, double slope, long seed) {
        if (Integer.bitCount(n) != 1) throw new IllegalArgumentException("n must be a power of two");
        this.n = n;
        this.slope = slope;
        SplittableRandom rnd = new SplittableRandom(seed);
        int nn = n * n;
        b = new double[nn];
        nu = new double[nn];
        h = new double[nn];
        phi = new double[nn];
        qx = new double[nn];
        qy = new double[nn];
        fx = new double[nn];
        fy = new double[nn];
        tmp = new double[nn];
        re = new double[nn];
        im = new double[nn];
        greenRe = new double[nn];
        for (int i = 0; i < nn; i++) {
            b[i] = 0.7 + 0.05 * gauss(rnd);
            nu[i] = 0.3;
        }
        for (int y = 0; y < n; y++) {
            double ly = 2 - 2 * Math.cos(2 * Math.PI * y / n);
            for (int x = 0; x < n; x++) {
                double lx = 2 - 2 * Math.cos(2 * Math.PI * x / n);
                greenRe[y * n + x] = (x == 0 && y == 0) ? 0 : 1.0 / (-K * (lx + ly) - C);
            }
        }
    }

    private static double gauss(SplittableRandom r) {
        double u1 = Math.max(1e-12, r.nextDouble()), u2 = r.nextDouble();
        return Math.sqrt(-2 * Math.log(u1)) * Math.cos(2 * Math.PI * u2);
    }

    private int at(int x, int y) {
        return (y & (n - 1)) * n + (x & (n - 1));
    }

    /** Runs {@code steps} time steps. */
    public void run(int steps) {
        for (int s = 0; s < steps; s++) step();
    }

    void step() {
        int nn = n * n;
        // head under the transpiring plants (screened Poisson, by FFT)
        double mean = 0;
        for (double v : b) mean += v;
        mean /= nn;
        for (int i = 0; i < nn; i++) {
            re[i] = E * (b[i] - mean);
            im[i] = 0;
        }
        fft2(re, im, false);
        for (int i = 0; i < nn; i++) {
            re[i] *= greenRe[i];
            im[i] *= greenRe[i];
        }
        fft2(re, im, true);
        System.arraycopy(re, 0, h, 0, nn);
        // dam head of the slope's through-flow
        if (slope > 0) damHead(4);
        // fluxes at the faces i+1/2 (x) and j+1/2 (y)
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int i = y * n + x;
                qx[i] = -K * (h[at(x + 1, y)] - h[at(x - 1, y)]) / 2;
                qy[i] = -K * (h[at(x, y + 1)] - h[at(x, y - 1)]) / 2;
            }
        }
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int i = y * n + x;
                fx[i] = muscl(nu[at(x - 1, y)], nu[i], nu[at(x + 1, y)], nu[at(x + 2, y)], qx[i]);
                fy[i] = muscl(nu[at(x, y - 1)], nu[i], nu[at(x, y + 1)], nu[at(x, y + 2)], qy[i]);
            }
        }
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int i = y * n + x;
                double N = nu[i], B = b[i];
                double lapN = nu[at(x + 1, y)] + nu[at(x - 1, y)] + nu[at(x, y + 1)] + nu[at(x, y - 1)] - 4 * N;
                double lapB = b[at(x + 1, y)] + b[at(x - 1, y)] + b[at(x, y + 1)] + b[at(x, y - 1)] - 4 * B;
                double div = fx[i] - fx[at(x - 1, y)] + fy[i] - fy[at(x, y - 1)];
                double up = U * B * N / (N + HN);
                double wet = slope > 0 ? Math.exp(-Math.max(phi[i], 0) / W0) : 1.0;
                tmp[i] = Math.max(0, N + DT * (NIN - RN * N - up + DN * lapN - div));
                re[i] = Math.max(0, B + DT * (G * up * (1 - B / KB) * wet - M * B + DB * lapB));
            }
        }
        System.arraycopy(tmp, 0, nu, 0, nn);
        System.arraycopy(re, 0, b, 0, nn);
    }

    private static double minmod(double a, double b) {
        return a * b > 0 ? Math.signum(a) * Math.min(Math.abs(a), Math.abs(b)) : 0;
    }

    /** Second-order upwind flux at the face between cells 0 and 1 (minmod limiter). */
    private static double muscl(double nm, double n0, double n1, double n2, double q) {
        if (q > 0) return q * (n0 + 0.5 * minmod(n0 - nm, n1 - n0));
        return q * (n1 - 0.5 * minmod(n1 - n0, n2 - n1));
    }

    /** A few red-black SOR sweeps of the dam head, warm-started (the biomass changes slowly). */
    private void damHead(int sweeps) {
        for (int s = 0; s < sweeps; s++) {
            for (int colour = 0; colour < 2; colour++) {
                for (int y = 0; y < n; y++) {
                    for (int x = (y + colour) & 1; x < n; x += 2) {
                        int i = y * n + x;
                        double k0 = ks(i), kxp = 0.5 * (k0 + ks(at(x + 1, y))), kxm = 0.5 * (k0 + ks(at(x - 1, y)));
                        double kyp = 0.5 * (k0 + ks(at(x, y + 1))), kym = 0.5 * (k0 + ks(at(x, y - 1)));
                        double num = kxp * phi[at(x + 1, y)] + kxm * phi[at(x - 1, y)] + kyp * phi[at(x, y + 1)]
                                + kym * phi[at(x, y - 1)] + slope * (kyp - kym);
                        double v = num / (kxp + kxm + kyp + kym + CD);
                        phi[i] += 1.6 * (v - phi[i]);
                    }
                }
            }
        }
        double mean = 0;
        for (double v : phi) mean += v;
        mean /= phi.length;
        for (int i = 0; i < phi.length; i++) phi[i] -= mean;
    }

    private double ks(int i) {
        double f = Math.min(1, b[i] / BMAX);
        return (1 - f) + KR * f;
    }

    // ---- 2-D FFT (radix 2, in place) ----

    private void fft2(double[] r, double[] i, boolean inverse) {
        double[] rr = new double[n], ii = new double[n];
        for (int y = 0; y < n; y++) {
            System.arraycopy(r, y * n, rr, 0, n);
            System.arraycopy(i, y * n, ii, 0, n);
            fft(rr, ii, inverse);
            System.arraycopy(rr, 0, r, y * n, n);
            System.arraycopy(ii, 0, i, y * n, n);
        }
        for (int x = 0; x < n; x++) {
            for (int y = 0; y < n; y++) {
                rr[y] = r[y * n + x];
                ii[y] = i[y * n + x];
            }
            fft(rr, ii, inverse);
            for (int y = 0; y < n; y++) {
                r[y * n + x] = rr[y];
                i[y * n + x] = ii[y];
            }
        }
    }

    public static void fft(double[] re, double[] im, boolean inverse) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = 2 * Math.PI / len * (inverse ? 1 : -1);
            double wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int j = 0; j < len / 2; j++) {
                    int a = i + j, c = a + len / 2;
                    double ur = re[a], ui = im[a];
                    double vr = re[c] * cr - im[c] * ci, vi = re[c] * ci + im[c] * cr;
                    re[a] = ur + vr;
                    im[a] = ui + vi;
                    re[c] = ur - vr;
                    im[c] = ui - vi;
                    double t = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = t;
                }
            }
        }
        if (inverse) {
            for (int i = 0; i < n; i++) {
                re[i] /= n;
                im[i] /= n;
            }
        }
    }

    /** Vascular (hummock/string) cover 0..1: the biomass over its full-string value. */
    public float[] strings() {
        float[] out = new float[n * n];
        for (int i = 0; i < out.length; i++) out[i] = (float) Math.min(1, b[i] / BMAX);
        return out;
    }
}
