package com.github.xandergos.terraindiffusionmc.weather.planet;

/**
 * Spherical-harmonic transforms on a Gaussian grid with triangular truncation: the transform of the SPEEDY spectral
 * core (Molteni 2003; the same numerics as SpeedyWeather.jl v0.18, MIT): T{@link #trunc} with one extra total degree
 * kept ({@link #lmax} = trunc + 1) so that u cos(lat), v cos(lat) of a truncated stream function are exact.
 *
 * <p>Conventions. Latitudes j = 0..nlat-1 from north to south, longitudes i = 0..nlon-1 from 0 eastwards, grid
 * arrays row-major {@code [j * nlon + i]}. Spectral coefficients are complex (separate re, im arrays) for m = 0..trunc,
 * l = m..lmax at index {@link #idx}. The associated Legendre functions are orthonormal on [-1, 1]
 * ({@code integral P^2 dmu = 1}), so f(lon, mu) = sum_m sum_l a_lm P_lm(mu) e^{i m lon} over m = -trunc..trunc with
 * a_{l,-m} = conj(a_lm), and a_lm = sum_j w_j F_m(mu_j) P_lm(mu_j) with F_m the Fourier coefficient (1/N sum).
 * H_lm = (1 - mu^2) dP_lm/dmu. Hemispheric symmetry (P_lm(-mu) = (-1)^(l+m) P_lm(mu)) halves the Legendre work.
 */
final class Spectral {
    final int trunc, lmax, nlon, nlat, nh, nspec;
    final double radius;
    /** Offset of order m in the spectral arrays: idx(m, l) = off[m] + l - m. */
    final int[] off;
    /** Degree and order of each spectral index. */
    final int[] degree, order;
    /** sin(lat), cos(lat), Gaussian weights, latitude in degrees, per row (north to south). */
    final double[] mu, coslat, w, latDeg;
    /** Longitude (radians) per column. */
    final double[] lon;
    /** Legendre P and H tables for the northern rows: [jn][idx]. */
    final double[][] P, H;
    /** -l(l+1)/a^2 per spectral index (the Laplacian's eigenvalue). */
    final double[] lap;
    private final Fft fft;

    Spectral(int trunc, int nlon, int nlat, double radius) {
        this.trunc = trunc;
        this.lmax = trunc + 1;
        this.nlon = nlon;
        this.nlat = nlat;
        this.nh = nlat / 2;
        this.radius = radius;
        off = new int[trunc + 1];
        int n = 0;
        for (int m = 0; m <= trunc; m++) {
            off[m] = n;
            n += lmax - m + 1;
        }
        nspec = n;
        degree = new int[nspec];
        order = new int[nspec];
        lap = new double[nspec];
        for (int m = 0; m <= trunc; m++)
            for (int l = m; l <= lmax; l++) {
                int k = idx(m, l);
                degree[k] = l;
                order[k] = m;
                lap[k] = -l * (l + 1.0) / (radius * radius);
            }
        mu = new double[nlat];
        w = new double[nlat];
        coslat = new double[nlat];
        latDeg = new double[nlat];
        gauss(nlat, mu, w);
        for (int j = 0; j < nlat; j++) {
            coslat[j] = Math.sqrt(1 - mu[j] * mu[j]);
            latDeg[j] = Math.toDegrees(Math.asin(mu[j]));
        }
        lon = new double[nlon];
        for (int i = 0; i < nlon; i++) lon[i] = 2 * Math.PI * i / nlon;
        P = new double[nh][nspec];
        H = new double[nh][nspec];
        double[] p = new double[lmax + 3];
        for (int j = 0; j < nh; j++) {
            double x = mu[j], s = coslat[j];
            for (int m = 0; m <= trunc; m++) {
                legendre(m, x, s, p);
                for (int l = m; l <= lmax; l++) {
                    int k = idx(m, l);
                    P[j][k] = p[l - m];
                    double lower = l - 1 >= m ? p[l - 1 - m] : 0.0;
                    H[j][k] = -l * eps(l + 1, m) * p[l + 1 - m] + (l + 1) * eps(l, m) * lower;
                }
            }
        }
        fft = new Fft(nlon);
    }

    int idx(int m, int l) {
        return off[m] + l - m;
    }

    static double eps(int l, int m) {
        if (l < m || l == 0) return 0.0;
        return Math.sqrt((double) (l * l - m * m) / (4.0 * l * l - 1.0));
    }

    /** Orthonormal P_lm(x) for l = m..lmax+1 into p[l-m] (x = mu, s = sqrt(1-x^2)). */
    private void legendre(int m, double x, double s, double[] p) {
        double pmm = Math.sqrt(0.5);
        for (int k = 1; k <= m; k++) pmm *= Math.sqrt((2.0 * k + 1) / (2.0 * k)) * s;
        p[0] = pmm;
        if (lmax + 1 >= m + 1) p[1] = Math.sqrt(2.0 * m + 3) * x * pmm;
        for (int l = m + 2; l <= lmax + 1; l++) {
            p[l - m] = (x * p[l - 1 - m] - eps(l - 1, m) * p[l - 2 - m]) / eps(l, m);
        }
    }

    /** Gauss-Legendre nodes (descending: north first) and weights (summing to 2). */
    static void gauss(int n, double[] x, double[] w) {
        for (int i = 0; i < (n + 1) / 2; i++) {
            double z = Math.cos(Math.PI * (i + 0.75) / (n + 0.5)), pp = 0;
            for (int it = 0; it < 100; it++) {
                double p1 = 1, p2 = 0;
                for (int k = 1; k <= n; k++) {
                    double p3 = p2;
                    p2 = p1;
                    p1 = ((2.0 * k - 1) * z * p2 - (k - 1.0) * p3) / k;
                }
                pp = n * (z * p1 - p2) / (z * z - 1);
                double z1 = z;
                z = z1 - p1 / pp;
                if (Math.abs(z - z1) < 1e-15) break;
            }
            x[i] = z;
            x[n - 1 - i] = -z;
            w[i] = 2.0 / ((1 - z * z) * pp * pp);
            w[n - 1 - i] = w[i];
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Synthesis: spectral -> grid
    // ------------------------------------------------------------------------------------------------------------

    /** Scratch for one thread. */
    static final class Work {
        final double[] fnRe, fnIm, fsRe, fsIm;      // Fourier coefficients north/south row, m = 0..trunc
        final double[][] zr, zi, br, bi;            // FFT buffers [column][pair of rows]
        final double[][] fa, fb, fc;                // Fourier coefficients of up to three grid fields [row][2*(trunc+1)]

        Work(Spectral s) {
            int mm = s.trunc + 1;
            fnRe = new double[mm];
            fnIm = new double[mm];
            fsRe = new double[mm];
            fsIm = new double[mm];
            zr = new double[s.nlon][s.nh];
            zi = new double[s.nlon][s.nh];
            br = new double[s.nlon][s.nh];
            bi = new double[s.nlon][s.nh];
            fa = new double[s.nlat][2 * mm];
            fb = new double[s.nlat][2 * mm];
            fc = new double[s.nlat][2 * mm];
        }
    }

    /**
     * Grid values of F = sum (a P + b H) with modes: a times (i m) if aIm, b times (i m) if bIm; scaled by
     * {@code scale}; b may be null. Optionally divided by cos(lat) per row ({@code perCos}).
     */
    void synth(double[] aRe, double[] aIm, boolean aTimesIm, double[] bRe, double[] bIm, boolean bTimesIm,
               double scale, boolean perCos, double[] out, Work wk) {
        int mm = trunc + 1;
        for (int jn = 0; jn < nh; jn++) {
            double[] pj = P[jn], hj = H[jn];
            for (int m = 0; m < mm; m++) {
                double eR = 0, eI = 0, oR = 0, oI = 0;     // even (l+m even) and odd sums, P part
                int o = off[m];
                for (int l = m; l <= lmax; l++) {
                    int k = o + l - m;
                    double re = aRe[k], im = aIm[k];
                    if (aTimesIm) {
                        double t = re;
                        re = -m * im;
                        im = m * t;
                    }
                    double v = pj[k];
                    if (((l + m) & 1) == 0) {
                        eR += re * v;
                        eI += im * v;
                    } else {
                        oR += re * v;
                        oI += im * v;
                    }
                }
                double nR = eR + oR, nI = eI + oI, sR = eR - oR, sI = eI - oI;
                if (bRe != null) {
                    double hER = 0, hEI = 0, hOR = 0, hOI = 0;
                    for (int l = m; l <= lmax; l++) {
                        int k = o + l - m;
                        double re = bRe[k], im = bIm[k];
                        if (bTimesIm) {
                            double t = re;
                            re = -m * im;
                            im = m * t;
                        }
                        double v = hj[k];
                        if (((l + m) & 1) == 0) {
                            hER += re * v;
                            hEI += im * v;
                        } else {
                            hOR += re * v;
                            hOI += im * v;
                        }
                    }
                    // H has the opposite parity: south = -even + odd
                    nR += hER + hOR;
                    nI += hEI + hOI;
                    sR += -hER + hOR;
                    sI += -hEI + hOI;
                }
                wk.fnRe[m] = nR * scale;
                wk.fnIm[m] = nI * scale;
                wk.fsRe[m] = sR * scale;
                wk.fsIm[m] = sI * scale;
            }
            spectrum(wk, jn);
        }
        fft.forward(wk.zr, wk.zi, wk.br, wk.bi);
        for (int jn = 0; jn < nh; jn++) {
            int rowN = jn * nlon, rowS = (nlat - 1 - jn) * nlon;
            double mul = perCos ? 1.0 / coslat[jn] : 1.0;
            for (int i = 0; i < nlon; i++) {
                out[rowN + i] = wk.zr[i][jn] * mul;
                out[rowS + i] = -wk.zi[i][jn] * mul;   // conj
            }
        }
    }

    /** Plain scalar synthesis. */
    void synth(double[] re, double[] im, double[] out, Work wk) {
        synth(re, im, false, null, null, false, 1.0, false, out, wk);
    }

    /** The spectrum of a northern and a southern row (two real rows in one complex transform) from their Fourier coefficients. */
    private void spectrum(Work wk, int jn) {
        int n = nlon, mm = trunc + 1;
        double[][] zr = wk.zr, zi = wk.zi;
        for (int i = mm; i <= n - mm; i++) {
            zr[i][jn] = 0;
            zi[i][jn] = 0;
        }
        // Z_m = Fn_m + i Fs_m ; Z_{N-m} = conj(Fn_m) + i conj(Fs_m); we need z = sum Z_m e^{+i...} = conj(FFT(conj Z))
        for (int m = 0; m < mm; m++) {
            double ar = wk.fnRe[m] - wk.fsIm[m], ai = wk.fnIm[m] + wk.fsRe[m];
            zr[m][jn] = ar;
            zi[m][jn] = -ai;    // conj
            if (m > 0) {
                double br = wk.fnRe[m] + wk.fsIm[m], bi = -wk.fnIm[m] + wk.fsRe[m];
                zr[n - m][jn] = br;
                zi[n - m][jn] = -bi;
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Analysis: grid -> spectral
    // ------------------------------------------------------------------------------------------------------------

    /** Fourier coefficients (m = 0..trunc, /N) of a grid field into dst[row][2m], [2m+1]. */
    private void fourier(double[] g, double[][] dst, Work wk) {
        int n = nlon, mm = trunc + 1;
        double inv = 1.0 / n;
        for (int jn = 0; jn < nh; jn++) {
            int rowN = jn * n, rowS = (nlat - 1 - jn) * n;
            for (int i = 0; i < n; i++) {
                wk.zr[i][jn] = g[rowN + i];
                wk.zi[i][jn] = g[rowS + i];
            }
        }
        fft.forward(wk.zr, wk.zi, wk.br, wk.bi);
        for (int jn = 0; jn < nh; jn++) {
            double[] a = dst[jn], b = dst[nlat - 1 - jn];
            for (int m = 0; m < mm; m++) {
                int q = m == 0 ? 0 : n - m;
                double zr = wk.zr[m][jn], zi = wk.zi[m][jn], cr = wk.zr[q][jn], ci = -wk.zi[q][jn];
                a[2 * m] = 0.5 * (zr + cr) * inv;
                a[2 * m + 1] = 0.5 * (zi + ci) * inv;
                // (Z - conj Z')/(2i)
                double dr = zr - cr, di = zi - ci;
                b[2 * m] = 0.5 * di * inv;
                b[2 * m + 1] = -0.5 * dr * inv;
            }
        }
    }

    /**
     * Spectral coefficients of {@code scalar + sign * div(A, B)} (or curl when {@code curl}), where (A, B) are the
     * components of a vector multiplied by cos(lat)/(1 - mu^2) = 1/cos(lat) (i.e. u/cos(lat), v/cos(lat)) and
     * div = (1/a)[(1/(1-mu^2)) d(U)/dlon + d(V)/dmu]. Any input may be null. Writes (or adds to) out.
     */
    void analyze(double[] scalar, double[] vA, double[] vB, boolean curl, double sign, double[] outRe, double[] outIm,
                 boolean add, Work wk) {
        if (scalar != null) fourier(scalar, wk.fc, wk);
        if (vA != null) fourier(vA, wk.fa, wk);
        if (vB != null) fourier(vB, wk.fb, wk);
        int mm = trunc + 1;
        double ra = sign / radius;
        if (!add) {
            java.util.Arrays.fill(outRe, 0);
            java.util.Arrays.fill(outIm, 0);
        }
        for (int jn = 0; jn < nh; jn++) {
            int js = nlat - 1 - jn;
            double wj = w[jn];
            double[] pj = P[jn], hj = H[jn];
            for (int m = 0; m < mm; m++) {
                // P-weighted inputs: scalar C and (i m) * (A or B); H-weighted: -B (div) or +A (curl)
                double pnR = 0, pnI = 0, psR = 0, psI = 0, hnR = 0, hnI = 0, hsR = 0, hsI = 0;
                if (scalar != null) {
                    pnR += wk.fc[jn][2 * m];
                    pnI += wk.fc[jn][2 * m + 1];
                    psR += wk.fc[js][2 * m];
                    psI += wk.fc[js][2 * m + 1];
                }
                double[][] pv = curl ? wk.fb : wk.fa, hv = curl ? wk.fa : wk.fb;
                boolean hasP = curl ? vB != null : vA != null, hasH = curl ? vA != null : vB != null;
                if (hasP) {   // + ra * i m X
                    pnR += -ra * m * pv[jn][2 * m + 1];
                    pnI += ra * m * pv[jn][2 * m];
                    psR += -ra * m * pv[js][2 * m + 1];
                    psI += ra * m * pv[js][2 * m];
                }
                if (hasH) {
                    double s = curl ? ra : -ra;
                    hnR = s * hv[jn][2 * m];
                    hnI = s * hv[jn][2 * m + 1];
                    hsR = s * hv[js][2 * m];
                    hsI = s * hv[js][2 * m + 1];
                }
                // P: l+m even uses north+south, odd north-south; H: opposite
                double pSR = pnR + psR, pSI = pnI + psI, pDR = pnR - psR, pDI = pnI - psI;
                double hSR = hnR + hsR, hSI = hnI + hsI, hDR = hnR - hsR, hDI = hnI - hsI;
                int o = off[m];
                for (int l = m; l <= lmax; l++) {
                    int k = o + l - m;
                    boolean even = ((l + m) & 1) == 0;
                    double vp = pj[k] * wj, vh = hj[k] * wj;
                    outRe[k] += (even ? pSR : pDR) * vp + (even ? hDR : hSR) * vh;
                    outIm[k] += (even ? pSI : pDI) * vp + (even ? hDI : hSI) * vh;
                }
            }
        }
        // m = 0 coefficients are real
        for (int l = 0; l <= lmax; l++) outIm[idx(0, l)] = 0;
    }

    /** Plain scalar analysis. */
    void analyze(double[] g, double[] outRe, double[] outIm, Work wk) {
        analyze(g, null, null, false, 1, outRe, outIm, false, wk);
    }

    /** Zero the extra degree l = lmax (kept only for vector quantities). */
    void zeroLast(double[] re, double[] im) {
        for (int m = 0; m <= trunc; m++) {
            int k = idx(m, lmax);
            re[k] = 0;
            im[k] = 0;
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Mixed-radix FFT (Stockham autosort, radix 2 and 3)
    // ------------------------------------------------------------------------------------------------------------

    static final class Fft {
        final int n;
        final int[] radix;
        final double[] cosT, sinT;   // exp(-2 pi i k / n)

        Fft(int n) {
            this.n = n;
            java.util.List<Integer> f = new java.util.ArrayList<>();
            int r = n;
            while (r % 4 == 0) {
                f.add(4);
                r /= 4;
            }
            while (r % 2 == 0) {
                f.add(2);
                r /= 2;
            }
            while (r % 3 == 0) {
                f.add(3);
                r /= 3;
            }
            if (r != 1) throw new IllegalArgumentException("FFT length must be 2^p 3^q: " + n);
            radix = f.stream().mapToInt(Integer::intValue).toArray();
            cosT = new double[n];
            sinT = new double[n];
            for (int k = 0; k < n; k++) {
                cosT[k] = Math.cos(2 * Math.PI * k / n);
                sinT[k] = -Math.sin(2 * Math.PI * k / n);
            }
        }

        /**
         * In-place forward DFT X_k = sum x_j e^{-2 pi i jk/n} of many series at once: xr[j][c] is element j of series c
         * (buffers br, bi alike). Every series goes through the same steps, so the innermost loops run over the series and
         * the compiler does several at a time.
         */
        void forward(double[][] xr, double[][] xi, double[][] br, double[][] bi) {
            double[][] ar = xr, ai = xi, cr = br, ci = bi;
            int len = n, s = 1;
            for (int r : radix) {
                int m = len / r, sm = s * m;
                int tw = n / len;   // twiddle stride: omega_len^{pk} = omega_n^{pk * n/len}
                for (int p = 0; p < m; p++) {
                    int t1 = (p * tw) % n, t2 = (2 * p * tw) % n, t3 = (3 * p * tw) % n;
                    for (int q = 0; q < s; q++) {
                        int i = q + s * p, o = q + s * (r * p);
                        if (r == 2) {
                            two(ar[i], ai[i], ar[i + sm], ai[i + sm], cr[o], ci[o], cr[o + s], ci[o + s], cosT[t1], sinT[t1]);
                        } else if (r == 4) {
                            four(ar[i], ai[i], ar[i + sm], ai[i + sm], ar[i + 2 * sm], ai[i + 2 * sm], ar[i + 3 * sm], ai[i + 3 * sm],
                                    cr[o], ci[o], cr[o + s], ci[o + s], cr[o + 2 * s], ci[o + 2 * s], cr[o + 3 * s], ci[o + 3 * s],
                                    cosT[t1], sinT[t1], cosT[t2], sinT[t2], cosT[t3], sinT[t3]);
                        } else {
                            three(ar[i], ai[i], ar[i + sm], ai[i + sm], ar[i + 2 * sm], ai[i + 2 * sm],
                                    cr[o], ci[o], cr[o + s], ci[o + s], cr[o + 2 * s], ci[o + 2 * s],
                                    cosT[t1], sinT[t1], cosT[t2], sinT[t2]);
                        }
                    }
                }
                double[][] t = ar;
                ar = cr;
                cr = t;
                t = ai;
                ai = ci;
                ci = t;
                len = m;
                s *= r;
            }
            if (ar != xr) {   // the result stands in the buffers: change them over, column by column
                for (int j = 0; j < n; j++) {
                    double[] t = xr[j];
                    xr[j] = br[j];
                    br[j] = t;
                    t = xi[j];
                    xi[j] = bi[j];
                    bi[j] = t;
                }
            }
        }

        private static void two(double[] a0r, double[] a0i, double[] a1r, double[] a1i, double[] c0r, double[] c0i,
                                double[] c1r, double[] c1i, double wr, double wi) {
            for (int c = 0; c < a0r.length; c++) {
                double dr = a0r[c] - a1r[c], di = a0i[c] - a1i[c];
                c0r[c] = a0r[c] + a1r[c];
                c0i[c] = a0i[c] + a1i[c];
                c1r[c] = dr * wr - di * wi;
                c1i[c] = dr * wi + di * wr;
            }
        }

        private static void four(double[] a0r, double[] a0i, double[] a1r, double[] a1i, double[] a2r, double[] a2i,
                                 double[] a3r, double[] a3i, double[] c0r, double[] c0i, double[] c1r, double[] c1i,
                                 double[] c2r, double[] c2i, double[] c3r, double[] c3i,
                                 double w1r, double w1i, double w2r, double w2i, double w3r, double w3i) {
            for (int c = 0; c < a0r.length; c++) {
                double t0r = a0r[c] + a2r[c], t0i = a0i[c] + a2i[c], t1r = a0r[c] - a2r[c], t1i = a0i[c] - a2i[c];
                double t2r = a1r[c] + a3r[c], t2i = a1i[c] + a3i[c], t3r = a1r[c] - a3r[c], t3i = a1i[c] - a3i[c];
                // y0 = t0 + t2; y1 = t1 - i t3; y2 = t0 - t2; y3 = t1 + i t3
                double y1r = t1r + t3i, y1i = t1i - t3r;
                double y2r = t0r - t2r, y2i = t0i - t2i;
                double y3r = t1r - t3i, y3i = t1i + t3r;
                c0r[c] = t0r + t2r;
                c0i[c] = t0i + t2i;
                c1r[c] = y1r * w1r - y1i * w1i;
                c1i[c] = y1r * w1i + y1i * w1r;
                c2r[c] = y2r * w2r - y2i * w2i;
                c2i[c] = y2r * w2i + y2i * w2r;
                c3r[c] = y3r * w3r - y3i * w3i;
                c3i[c] = y3r * w3i + y3i * w3r;
            }
        }

        private static void three(double[] a0r, double[] a0i, double[] a1r, double[] a1i, double[] a2r, double[] a2i,
                                  double[] c0r, double[] c0i, double[] c1r, double[] c1i, double[] c2r, double[] c2i,
                                  double w1r, double w1i, double w2r, double w2i) {
            final double h = -0.5, sn = -Math.sqrt(3) / 2;   // e^{-2 pi i/3} = h + i sn
            for (int c = 0; c < a0r.length; c++) {
                double sr = a1r[c] + a2r[c], si = a1i[c] + a2i[c], dr = a1r[c] - a2r[c], di = a1i[c] - a2i[c];
                double mr = a0r[c] + h * sr, mi = a0i[c] + h * si;
                // y1 = m + i sn d ; y2 = m - i sn d
                double y1r = mr - sn * di, y1i = mi + sn * dr;
                double y2r = mr + sn * di, y2i = mi - sn * dr;
                c0r[c] = a0r[c] + sr;
                c0i[c] = a0i[c] + si;
                c1r[c] = y1r * w1r - y1i * w1i;
                c1i[c] = y1r * w1i + y1i * w1r;
                c2r[c] = y2r * w2r - y2i * w2i;
                c2i[c] = y2r * w2i + y2i * w2r;
            }
        }
    }
}
