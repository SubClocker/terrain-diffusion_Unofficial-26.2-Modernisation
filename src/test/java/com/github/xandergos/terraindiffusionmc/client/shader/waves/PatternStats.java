package com.github.xandergos.terraindiffusionmc.client.shader.waves;

import java.util.SplittableRandom;

/**
 * Tells a random field from one that repeats itself. The autocorrelation of a sample of a random Gaussian field scatters
 * around the true one by a known amount: at a shift r its variance is the sum of the squared true autocorrelation over all
 * shifts, divided by the number of pairs (Bartlett 1946; Priestley 1981, 5.3). A pattern that comes back, or a straight wave
 * train that never ends, stands above that scatter; so does a line in the power spectrum above its exponential scatter.
 */
final class PatternStats {
    private PatternStats() {
    }

    /** What a sample shows: by how much its autocorrelation stands above the true one at most (in standard deviations of a random field's), where, and its value there. */
    record Shift(double sigmas, double dx, double dz, double value) {
    }

    /** Autocorrelation test of an nx x nz sample (row by row, spacing d); power(kx, kz): the true spectrum's density in any unit. */
    static Shift shift(double[] f, int nx, int nz, double d, double near, Power power) {
        int px = 2 * nx, pz = 2 * nz;
        double[] re = new double[px * pz], im = new double[px * pz];
        double mean = 0, var = 0;
        for (double v : f) mean += v;
        mean /= f.length;
        for (int z = 0; z < nz; z++) {
            for (int x = 0; x < nx; x++) {
                double v = f[z * nx + x] - mean;
                re[z * px + x] = v;
                var += v * v;
            }
        }
        var /= f.length;
        fft(re, im, px, pz, false);
        for (int i = 0; i < re.length; i++) {
            re[i] = (re[i] * re[i] + im[i] * im[i]) / re.length;
            im[i] = 0;
        }
        fft(re, im, px, pz, true);   // (sum of pairs at each shift)
        double[] r0 = truth(px, pz, d, power);
        double all = 0;
        for (double v : r0) all += v * v;
        double best = 0, bx = 0, bz = 0, value = 0;
        for (int z = 0; z <= nz / 2; z++) {
            for (int x = -nx / 2; x <= nx / 2; x++) {
                if (Math.hypot(x, z) * d < near) continue;
                int i = z * px + (x & px - 1);
                double pairs = (double) (nx - Math.abs(x)) * (nz - z);
                double r = re[i] / pairs / var, s = (Math.abs(r) - Math.abs(r0[i])) / Math.sqrt(all / pairs);
                if (s > best) {
                    best = s;
                    bx = x * d;
                    bz = z * d;
                    value = r;
                }
            }
        }
        return new Shift(best, bx, bz, value);
    }

    interface Field {
        double at(double x, double z);
    }

    /**
     * The same for a pattern without a known spectrum: the autocorrelation averaged over {@code many} windows (n x n, spacing d) far
     * apart, against the scatter such a mean has; what lies within {@code near} is taken as the pattern's true correlation.
     */
    static Shift shift(Field f, int many, int n, double d, double near) {
        int p = 2 * n;
        double[] sum = new double[p * p];
        double var = 0;
        SplittableRandom r = new SplittableRandom(11);
        for (int w = 0; w < many; w++) {
            double[] re = new double[p * p], im = new double[p * p], v = new double[n * n];
            double x0 = Math.floor(100_000 * r.nextDouble()) + r.nextDouble(), z0 = Math.floor(100_000 * r.nextDouble()) + r.nextDouble();
            java.util.stream.IntStream.range(0, n).parallel().forEach(z -> {
                for (int x = 0; x < n; x++) v[z * n + x] = f.at(x0 + x * d, z0 + z * d);
            });
            double mean = 0;
            for (double a : v) mean += a;
            mean /= v.length;
            for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) re[z * p + x] = v[z * n + x] - mean;
            var += variance(v) / many;
            fft(re, im, p, p, false);
            for (int i = 0; i < re.length; i++) {
                re[i] = (re[i] * re[i] + im[i] * im[i]) / re.length;
                im[i] = 0;
            }
            fft(re, im, p, p, true);
            for (int i = 0; i < sum.length; i++) sum[i] += re[i] / many;
        }
        double all = 0;
        int reach = Math.min(n / 2, (int) (near / d));
        for (int z = -reach; z <= reach; z++) {
            for (int x = -reach; x <= reach; x++) all += Math.pow(sum[(z & p - 1) * p + (x & p - 1)] / ((n - Math.abs(x)) * (double) (n - Math.abs(z))) / var, 2);
        }
        double best = 0, bx = 0, bz = 0, value = 0;
        for (int z = 0; z <= n / 2; z++) {
            for (int x = -n / 2; x <= n / 2; x++) {
                if (Math.hypot(x, z) * d < near) continue;
                double pairs = (n - Math.abs(x)) * (double) (n - z), c = sum[z * p + (x & p - 1)] / pairs / var, s = Math.abs(c) / Math.sqrt(all / pairs / many);
                if (s > best) {
                    best = s;
                    bx = x * d;
                    bz = z * d;
                    value = c;
                }
            }
        }
        return new Shift(best, bx, bz, value);
    }

    interface Power {
        double at(double kx, double kz);
    }

    /** A spectrum looked up once for every wavenumber of a px x pz grid of spacing d. */
    static Power table(int px, int pz, double d, Power power) {
        double[] v = new double[px * pz];
        double ux = 2 * Math.PI / (px * d), uz = 2 * Math.PI / (pz * d);
        java.util.stream.IntStream.range(0, pz).parallel().forEach(z -> {
            for (int x = 0; x < px; x++) {
                if (x == 0 && z == 0) continue;
                v[z * px + x] = power.at((x < px / 2 ? x : x - px) * ux, (z < pz / 2 ? z : z - pz) * uz);
            }
        });
        return (kx, kz) -> v[((int) Math.rint(kz / uz) & pz - 1) * px + ((int) Math.rint(kx / ux) & px - 1)];
    }

    /** The true autocorrelation on a px x pz grid of spacing d (a period's worth: only shifts under half of it are used). */
    private static double[] truth(int px, int pz, double d, Power power) {
        double[] re = spectrum(px, pz, d, power), im = new double[px * pz];
        double sum = 0;
        for (double v : re) sum += v;
        for (int i = 0; i < re.length; i++) re[i] /= sum;
        fft(re, im, px, pz, true);
        return re;
    }

    private static double[] spectrum(int px, int pz, double d, Power power) {
        double[] s = new double[px * pz];
        for (int z = 0; z < pz; z++) {
            for (int x = 0; x < px; x++) {
                int ix = x < px / 2 ? x : x - px, iz = z < pz / 2 ? z : z - pz;
                if (ix == 0 && iz == 0) continue;
                double kx = 2 * Math.PI * ix / (px * d), kz = 2 * Math.PI * iz / (pz * d);
                s[z * px + x] = power.at(kx, kz) + power.at(-kx, -kz);
            }
        }
        return s;
    }

    /** A random Gaussian field of that spectrum (nx x nz cut from twice as large a period), for comparison. */
    static double[] random(int nx, int nz, double d, Power power, long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        int px = 2 * nx, pz = 2 * nz;
        double[] re = spectrum(px, pz, d, power), im = new double[px * pz];
        for (int i = 0; i < re.length; i++) {
            double a = Math.sqrt(re[i]);
            re[i] = a * r.nextGaussian();
            im[i] = a * r.nextGaussian();
        }
        fft(re, im, px, pz, true);
        double[] f = new double[nx * nz];
        for (int z = 0; z < nz; z++) System.arraycopy(re, z * px, f, z * nx, nx);
        return f;
    }

    /**
     * Highest line of the power spectrum: the largest ratio of a single wavenumber's power to what is due there, the true
     * spectrum or the mean of its neighbours (up to 6 away), whichever is larger, over the largest of m values an exponential
     * scatter gives (ln m). Hann window. A wave train that never ends is one wavenumber alone, far above both.
     */
    static double line(double[] f, int nx, int nz, double d, Power power) {
        double[] re = new double[nx * nz], im = new double[nx * nz];
        for (int z = 0; z < nz; z++) {
            for (int x = 0; x < nx; x++) {
                double w = Math.sin(Math.PI * (x + 0.5) / nx) * Math.sin(Math.PI * (z + 0.5) / nz);
                re[z * nx + x] = f[z * nx + x] * w * w;
            }
        }
        fft(re, im, nx, nz, false);
        double[] s = spectrum(nx, nz, d, power);
        double most = 0, sumS = 0, sumP = 0;
        for (double v : s) most = Math.max(most, v);
        for (int i = 0; i < s.length; i++) {
            if (s[i] < 1e-3 * most) continue;
            sumS += s[i];
            sumP += re[i] * re[i] + im[i] * im[i];
        }
        // (sums over rectangles: the power's own neighbourhood)
        double[] area = new double[(nx + 1) * (nz + 1)];
        for (int z = 0; z < nz; z++) {
            double row = 0;
            for (int x = 0; x < nx; x++) {
                int i = (z + nz / 2 & nz - 1) * nx + (x + nx / 2 & nx - 1);
                row += re[i] * re[i] + im[i] * im[i];
                area[(z + 1) * (nx + 1) + x + 1] = area[z * (nx + 1) + x + 1] + row;
            }
        }
        double best = 0;
        int m = 0;
        for (int i = 0; i < s.length; i++) {
            if (s[i] < 1e-3 * most) continue;
            m++;
            // (the truth's mean over the window's width: the Hann window mixes 3 x 3 wavenumbers)
            int x = i % nx, z = i / nx;
            double mean = 0;
            for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) mean += s[((z + a) & nz - 1) * nx + ((x + b) & nx - 1)];
            int cx = x + nx / 2 & nx - 1, cz = z + nz / 2 & nz - 1;
            double round = (sum(area, nx, nz, cx, cz, 6) - sum(area, nx, nz, cx, cz, 1)) / (13 * 13 - 9);
            best = Math.max(best, (re[i] * re[i] + im[i] * im[i]) / Math.max(sumP * mean / 9 / sumS, round));
        }
        return best / Math.log(m);
    }

    private static double sum(double[] area, int nx, int nz, int x, int z, int r) {
        int x0 = Math.max(0, x - r), x1 = Math.min(nx, x + r + 1), z0 = Math.max(0, z - r), z1 = Math.min(nz, z + r + 1), w = nx + 1;
        return area[z1 * w + x1] - area[z0 * w + x1] - area[z1 * w + x0] + area[z0 * w + x0];
    }

    static double variance(double[] f) {
        double m = 0, v = 0;
        for (double a : f) m += a;
        m /= f.length;
        for (double a : f) v += (a - m) * (a - m);
        return v / f.length;
    }

    /** Fourier transform in place (no factor), sizes powers of two. */
    static void fft(double[] re, double[] im, int nx, int nz, boolean inverse) {
        java.util.stream.IntStream.range(0, nz).parallel().forEach(z -> line(re, im, z * nx, 1, nx, inverse));
        java.util.stream.IntStream.range(0, nx).parallel().forEach(x -> {
            double[] a = new double[nz], b = new double[nz];
            for (int z = 0; z < nz; z++) {
                a[z] = re[z * nx + x];
                b[z] = im[z * nx + x];
            }
            line(a, b, 0, 1, nz, inverse);
            for (int z = 0; z < nz; z++) {
                re[z * nx + x] = a[z];
                im[z * nx + x] = b[z];
            }
        });
    }

    private static void line(double[] re, double[] im, int o, int step, int n, boolean inverse) {
        int bits = Integer.numberOfTrailingZeros(n);
        if (n == 1) return;
        for (int i = 0; i < n; i++) {
            int j = Integer.reverse(i) >>> (32 - bits);
            if (j > i) {
                double t = re[o + i];
                re[o + i] = re[o + j];
                re[o + j] = t;
                t = im[o + i];
                im[o + i] = im[o + j];
                im[o + j] = t;
            }
        }
        for (int half = 1; half < n; half *= 2) {
            double a = (inverse ? 1 : -1) * Math.PI / half, wr = Math.cos(a), wi = Math.sin(a);
            for (int g = 0; g < n; g += 2 * half) {
                double c = 1, s = 0;
                for (int j = 0; j < half; j++) {
                    int p = o + g + j, q = p + half;
                    double r = re[q] * c - im[q] * s, i = re[q] * s + im[q] * c;
                    re[q] = re[p] - r;
                    im[q] = im[p] - i;
                    re[p] += r;
                    im[p] += i;
                    double t = c * wr - s * wi;
                    s = c * wi + s * wr;
                    c = t;
                }
            }
        }
    }
}
