package com.github.xandergos.terraindiffusionmc.client.shader.waves;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Self-checking test (run its main): the sea the shader draws from {@link SeaTiles} has no pattern that comes back, in space or
 * time. Heights and slopes are sampled as the shader reads them ({@link SeaSample}) over windows of 64, 512 and 4096 blocks and
 * strips 4096 blocks long, for light, fresh and stormy wind, on the open sea and near a lee shore, near and far from the world's
 * origin. The limit is what truly random fields of the same size and spectrum reach (a straight sum of waves, as a counter-example, stands far above it).
 */
public class SeaPatternCheck {
    static int fails = 0;

    static void ok(boolean b, String m) {
        System.out.println((b ? "PASS " : "FAIL ") + m);
        if (!b) fails++;
    }

    record Case(String name, SeaTiles.Sea sea, SeaTiles.Sea player) {
    }

    static SeaTiles.Sea sea(double u, double fetch, double dir) {
        double[] f = SeaSpectrum.fetchLimited(u, fetch);
        return new SeaTiles.Sea(f[0], f[1], dir, u, dir, 0, 0, dir);
    }

    /** The largest departure allowed (standard deviations): random fields of these sizes reach 4 to 5. */
    static final double LIMIT = 5.5;
    static final String[] FIELD = {"height", "slope east", "slope south"};

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1;
        List<Case> cases = new ArrayList<>();
        for (double u : new double[]{3, 8.6, 18}) {
            SeaTiles.Sea open = sea(u, 200_000, 0.6), cove = sea(u, 2_000, 0.6);
            cases.add(new Case("open sea, wind " + u, open, open));
            cases.add(new Case("2 km fetch, wind " + u, cove, cove));
        }
        double[] f = SeaSpectrum.fetchLimited(8.6, 30_000);
        SeaTiles.Sea swell = new SeaTiles.Sea(f[0], f[1], 0.6, 8.6, 0.6, 1.8, 12, 2.4);
        cases.add(new Case("wind 8.6 and swell of 12 s across it", swell, swell));
        cases.add(new Case("a cove whose wind differs by 40 degrees from the player's open sea", sea(8.6, 2_000, 1.3), sea(8.6, 200_000, 0.6)));
        double worst = 0, chance = 0;
        int no = 0;
        for (Case c : cases) {
            double[][] at = {{120, -340}, {1_871_240, 611_925}, {-29_000_000, 17_000_000}};
            double[] where = at[no++ % at.length];
            SeaTiles t = new SeaTiles(0x5EA5EEDL + seed);
            SeaTiles.Frame frame = t.compute(new SeaTiles.Frame(), 1000 * seed + 17, where[0], where[1], 1, c.player, 250, SeaTiles.BANDS);
            SeaSample s = new SeaSample(frame, 1);
            double lp = 9.81 * Math.pow(Math.max(c.sea.tpWs(), c.sea.tpSw()), 2) / 6.2832;
            for (int[] w : new int[][]{{64, 64, 8}, {512, 512, 1}, {4096, 4096, 0}, {4096, 64, 2}}) {
                double d = w[2] == 0 ? 8 : 1.0 / w[2];
                int nx = (int) (w[0] / d), nz = (int) (w[1] / d);
                s.prepare(c.sea, d);
                double[][] v = window(s, nx, nz, d);
                double[] worstHere = new double[3], line = new double[3];
                boolean seen = false;
                for (int k = 0; k < 3; k++) {
                    if (PatternStats.variance(v[k]) < 1e-9) continue;   // (no wave is as long as two samples)
                    seen = true;
                    int field = k;
                    PatternStats.Power p = (kx, kz) -> power(t, s, c, kx, kz, d) * (field == 0 ? 1 : field == 1 ? kx * kx : kz * kz);
                    PatternStats.Shift q = PatternStats.shift(v[k], nx, nz, d, Math.min(0.5 * lp, 0.05 * w[1]), p);
                    double ran = PatternStats.shift(PatternStats.random(nx, nz, d, p, seed * 100 + k), nx, nz, d, Math.min(0.5 * lp, 0.05 * w[1]), p).sigmas();
                    worstHere[k] = q.sigmas();
                    line[k] = w[0] == w[1] ? PatternStats.line(v[k], nx, nz, d, p) : 0;
                    chance = Math.max(chance, ran);
                    if (args.length > 1) System.out.printf("  %s %dx%d %s: %.2f sigma at (%.1f, %.1f), correlation %.3f; random %.2f; line %.2f%n", c.name, w[0], w[1], FIELD[k], q.sigmas(), q.dx(), q.dz(), q.value(), ran, line[k]);
                }
                double m = Math.max(worstHere[0], Math.max(worstHere[1], worstHere[2])), l = Math.max(line[0], Math.max(line[1], line[2]));
                worst = Math.max(worst, m);
                if (seen) ok(m < LIMIT && l < 2, String.format("%s, %d x %d blocks: nothing comes back (highest %.1f, %.1f, %.1f sigma), no line (%.2f of the highest by chance)", c.name, w[0], w[1], worstHere[0], worstHere[1], worstHere[2], l));
            }
        }
        System.out.printf("highest of all %.2f sigma; random fields of the same spectra and sizes %.2f%n", worst, chance);

        // the counter-example: 48 straight trains with the same spectrum must be found out
        SeaTiles.Sea open = sea(8.6, 200_000, 0.6);
        double[] w = straight(open, 48, 512, 1, 5);
        PatternStats.Power p = (kx, kz) -> SeaTiles.density(open, kx, kz);
        PatternStats.Shift q = PatternStats.shift(w, 512, 512, 1, 30, p);
        ok(q.sigmas() > 2 * LIMIT, String.format("48 straight wave trains are found out: %.1f sigma, correlation %.2f at (%.0f, %.0f) blocks", q.sigmas(), q.value(), q.dx(), q.dz()));
        time(open, seed);
        foam();
        System.out.println(fails == 0 ? "all PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    /** The true spectrum of what a pixel of that size shows. */
    static double power(SeaTiles t, SeaSample s, Case c, double kx, double kz, double d) {
        double sum = 0;
        for (int b = 0; b < SeaTiles.BANDS; b++) {
            if (s.sd[b] <= 0) continue;
            double a = -s.turn[b], x = Math.cos(a) * kx - Math.sin(a) * kz, z = Math.sin(a) * kx + Math.cos(a) * kz;
            sum += s.sd[b] * s.sd[b] * t.power(c.player, b, x, z, s.lod(b, d));
        }
        return sum;
    }

    static double[][] window(SeaSample s, int nx, int nz, double d) {
        double[][] v = new double[3][nx * nz];
        java.util.stream.IntStream.range(0, nz).parallel().forEach(z -> {
            double[] o = new double[3];
            for (int x = 0; x < nx; x++) {
                s.surface((x - nx / 2) * d, (z - nz / 2) * d, d, o);
                for (int k = 0; k < 3; k++) v[k][z * nx + x] = o[k];
            }
        });
        return v;
    }

    static double[] straight(SeaTiles.Sea s, int n, int size, double d, long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        double[] f = new double[size * size];
        for (int i = 0; i < n; i++) {
            double k = 0.02 * Math.pow(100, (i + r.nextDouble()) / n), a = s.dirWs() + (r.nextDouble() - 0.5) * 3, kx = k * Math.cos(a), kz = k * Math.sin(a);
            double amp = Math.sqrt(SeaTiles.density(s, kx, kz) * k * k), p0 = 6.2832 * r.nextDouble();
            for (int z = 0; z < size; z++) for (int x = 0; x < size; x++) f[z * size + x] += amp * Math.sin(kx * x * d + kz * z * d + p0);
        }
        return f;
    }

    /** The foam's lace and the rivers' streaks, near and far from the world's origin. */
    static void foam() {
        for (int[] at : new int[][]{{0, 0}, {1_871_240, 611_925}}) {
            FoamSample f = new FoamSample(at[0], at[1]);
            for (double[] c : new double[][]{{0.35, 0.03, 0.0625}, {0.35, 0.3, 0.5}, {0.8, 0.03, 0.0625}}) {
                PatternStats.Shift q = PatternStats.shift((x, z) -> f.foam(x, z, c[0], c[1]), 16, 512, c[2], 8);
                ok(q.sigmas() < LIMIT, String.format("foam, cover %.2f, %.0f blocks round (%d, %d): nothing comes back (highest %.1f sigma, correlation %.3f at (%.1f, %.1f))",
                        c[0], 512 * c[2], at[0], at[1], q.sigmas(), q.value(), q.dx(), q.dz()));
            }
            PatternStats.Shift q = PatternStats.shift((x, z) -> f.streaks(x, z, 0.8, 0.6, 103), 16, 512, 0.25, 6);
            ok(q.sigmas() < LIMIT, String.format("river streaks round (%d, %d): nothing comes back (highest %.1f sigma, correlation %.3f at (%.1f, %.1f))", at[0], at[1], q.sigmas(), q.value(), q.dx(), q.dz()));
        }
    }

    /** Thirty minutes at 24 places: the same test along time. */
    static void time(SeaTiles.Sea sea, long seed) {
        SeaTiles t = new SeaTiles(seed);
        SeaTiles.Frame frame = new SeaTiles.Frame();
        int n = 8192, m = 24;
        double dt = 0.22;
        double[][] h = new double[m][n];
        SplittableRandom r = new SplittableRandom(seed);
        double[] x = new double[m], z = new double[m];
        for (int i = 0; i < m; i++) {
            x[i] = 60000 * r.nextDouble();
            z[i] = 60000 * r.nextDouble();
        }
        double[] o = new double[3];
        for (int i = 0; i < n; i++) {
            t.compute(frame, i * dt, 0, 0, 1, sea, 100, 7);
            SeaSample s = new SeaSample(frame, 1);
            s.prepare(sea, 0.8);
            for (int j = 0; j < m; j++) {
                s.surface(x[j], z[j], 0.8, o);
                h[j][i] = o[0];
            }
        }
        // (the true autocorrelation: from the spectrum; averaged over the places)
        double[] sum = new double[n / 2], r0 = new double[n / 2];
        double var = 0, tot = 0;
        for (double[] a : h) {
            double[] re = java.util.Arrays.copyOf(a, 2 * n), im = new double[2 * n];
            var += PatternStats.variance(a);
            PatternStats.fft(re, im, 2 * n, 1, false);
            for (int i = 0; i < 2 * n; i++) {
                re[i] = (re[i] * re[i] + im[i] * im[i]) / (2 * n);
                im[i] = 0;
            }
            PatternStats.fft(re, im, 2 * n, 1, true);
            for (int i = 0; i < n / 2; i++) sum[i] += re[i] / (n - i);
        }
        double wp = 2 * Math.PI / sea.tpWs(), g = SeaSpectrum.gamma(sea.wind(), wp);
        for (double w = 0.2; w < 4; w += 0.002) {
            double s = SeaSpectrum.jonswap(w, wp, sea.hsWs(), g);
            tot += s;
            for (int i = 0; i < n / 2; i++) r0[i] += s * Math.cos(w * i * dt);
        }
        double all = 0, best = 0, at = 0;
        for (int i = 1; i < n / 2; i++) all += 2 * Math.pow(r0[i] / tot, 2);
        all += 1;
        for (int i = (int) (5 * sea.tpWs() / dt); i < n / 2; i++) {
            double s = Math.abs(sum[i] / var - r0[i] / tot) / Math.sqrt(all / (n - i) / m);
            if (s > best) {
                best = s;
                at = i * dt;
            }
        }
        ok(best < LIMIT, String.format("thirty minutes at %d places: nothing comes back (highest %.1f sigma, after %.0f s, correlation %.3f)", m, best, at, sum[(int) (at / dt)] / var));
    }
}
