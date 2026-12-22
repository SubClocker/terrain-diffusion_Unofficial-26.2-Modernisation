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

    /** The largest departure allowed (standard deviations): of 30 random fields of a young sea's spectrum, 4096 x 64 blocks, the highest reached 5.65. */
    static final double LIMIT = 6.5;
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
        if (args.length < 4) {
            spectrum();
            whitecaps();
        }
        double worst = 0, chance = 0;
        int no = 0;
        for (Case c : cases) {
            if (args.length > 3 && no != Integer.parseInt(args[3])) {
                no++;
                continue;
            }
            double[][] at = {{120, -340}, {1_871_240, 611_925}, {-29_000_000, 17_000_000}};
            double[] where = at[no++ % at.length];
            SeaTiles t = new SeaTiles(0x5EA5EEDL + seed);
            SeaTiles.Frame frame = t.compute(new SeaTiles.Frame(), 1000 * seed + 17, where[0], where[1], 1, c.player, 250, SeaTiles.BANDS);
            SeaSample s = new SeaSample(frame, 1);
            double lp = 9.81 * Math.pow(Math.max(c.sea.tpWs(), c.sea.tpSw()), 2) / 6.2832;
            for (int[] w : new int[][]{{64, 64, 8}, {512, 512, 1}, {4096, 4096, 0}, {4096, 64, 2}}) {
                double d = w[2] == 0 ? 8 : 1.0 / w[2], near = Math.min(3 * lp, 0.25 * w[1]);   // (nearer, the waves themselves are alike)
                if (lp < 3 * d) continue;   // (none of its waves would be seen at that spacing: the long strip has them)
                int nx = (int) (w[0] / d), nz = (int) (w[1] / d);
                s.prepare(c.sea);
                double[][] v = window(s, nx, nz, d);
                double[] worstHere = new double[3], line = new double[3];
                boolean seen = false;
                PatternStats.Power height = PatternStats.table(2 * nx, 2 * nz, d, (kx, kz) -> power(t, s, c, kx, kz, d));
                for (int k = 0; k < 3; k++) {
                    if (PatternStats.variance(v[k]) < 1e-9) continue;   // (no wave is as long as two samples)
                    seen = true;
                    int field = k;
                    PatternStats.Power p = (kx, kz) -> height.at(kx, kz) * (field == 0 ? 1 : field == 1 ? kx * kx : kz * kz);
                    PatternStats.Shift q = PatternStats.shift(v[k], nx, nz, d, near, p);
                    double ran = PatternStats.shift(PatternStats.random(nx, nz, d, p, seed * 100 + k), nx, nz, d, near, p).sigmas();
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
        double alone = PatternStats.line(w, 512, 512, 1, p);
        ok(q.sigmas() > LIMIT && alone > 4, String.format("48 straight wave trains are found out: %.1f sigma, correlation %.2f at (%.0f, %.0f) blocks; lines %.1f of the highest by chance", q.sigmas(), q.value(), q.dx(), q.dz(), alone));
        if (args.length < 3) {
            time(open, seed);
            speed(open, seed);
            foam();
        }
        System.out.println(fails == 0 ? "all PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    /** Elfouhaily et al.'s (1997) curvature spectrum of the whole sea, as published. */
    static double elfouhaily(double k, double u, double age) {
        double c = SeaSpectrum.omega(k) / k, kp = SeaSpectrum.windPeak(u, age), cp = Math.sqrt(9.81 / kp), q = Math.sqrt(k / kp) - 1, wide = 0.08 * (1 + 4 / Math.pow(age, 3));
        double peak = Math.exp(-1.25 * kp * kp / (k * k)) * Math.pow(age < 1 ? 1.7 : 1.7 + 6 * Math.log10(age), Math.exp(-q * q / (2 * wide * wide)));
        double us = 0.42 * u / Math.log(10 / (3.7e-5 * u * u / 9.81 * Math.pow(age, 0.9))), l = Math.log(us / 0.23), z = k / 370 - 1;
        return peak * (3e-3 * Math.sqrt(age) * cp / c * Math.exp(-age / Math.sqrt(10) * q) + 0.5 * Math.max(0, 0.01 * (1 + (l < 0 ? 1 : 3) * l)) * 0.23 / c * Math.exp(-0.25 * z * z));
    }

    /**
     * No size of wave is missing or in excess: the slope variance of the sea as drawn (the tiles' spectra at the heights the shader
     * gives them), octave by octave from its longest waves to 2 cm, beside Elfouhaily et al. (1997); all of it beside Cox and Munk (1954).
     */
    static void spectrum() {
        String[] name = {"lake, 2 km", "coast, 20 km", "open sea"};
        for (double u : new double[]{2, 5, 8, 15}) {
            for (int i = 0; i < 3; i++) {
                SeaTiles.Sea sea = sea(u, new double[]{2_000, 20_000, 1_000_000}[i], 0.6);
                SeaTiles t = new SeaTiles(3);
                SeaSample s = new SeaSample(t.compute(new SeaTiles.Frame(), 0, 0, 0, 1, sea, 9.81 * sea.tpWs() * sea.tpWs() / 6.2832, SeaTiles.BANDS), 1);
                s.prepare(sea);
                Case c = new Case("", sea, sea);
                double wp = 2 * Math.PI / sea.tpWs(), age = SeaSpectrum.inverseAge(u, wp), sum = 0, all = 0, least = 9, most = 0;
                StringBuilder line = new StringBuilder();
                for (double l = 0.02; l < 2 * 9.81 * sea.tpWs() * sea.tpWs() / 6.2832; l *= 2) {
                    double drawn = 0, ref = 0;
                    for (int a = 0; a < 24; a++) {
                        double k = 2 * Math.PI / l / Math.pow(2, (a + 0.5) / 24), dl = Math.log(2) / 24;
                        ref += elfouhaily(k, u, age) * dl;
                        for (int q = 0; q < 48; q++) drawn += power(t, s, c, k * Math.cos(q * Math.PI / 24), k * Math.sin(q * Math.PI / 24), 0) * k * k * k * k * dl * Math.PI / 24;
                    }
                    sum += drawn;
                    all += ref;
                    line.append(String.format(" %.2g:%.4f/%.4f", l, drawn, ref));
                    // (at the peak itself the two differ in shape; a young sea's waves near it are up to twice as steep in the growth
                    // laws the weather follows as in Elfouhaily's)
                    if (l < 0.25 * 9.81 * sea.tpWs() * sea.tpWs() / 6.2832) {
                        least = Math.min(least, drawn / ref);
                        most = Math.max(most, drawn / ref);
                    }
                }
                double munk = SeaSpectrum.coxMunkMss(u);
                System.out.println("  octaves from (m): drawn/Elfouhaily" + line);
                ok(least > 0.4 && most < 2.3 && sum < 1.2 * munk, String.format("wind %.0f, %s: no octave missing (%.2f to %.2f of Elfouhaily's); slopes of the waves drawn %.4f, Cox and Munk's whole sea %.4f, Elfouhaily's to 2 cm %.4f",
                        u, name[i], least, most, sum, munk, all));
            }
        }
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

    /**
     * As much of the sea is white as over the real one: Monahan and O'Muircheartaigh (1980), less for young seas (Zhao and Toba 2001),
     * without the lines the wind draws the foam out in. And the caps are of many sizes: no octave of waves makes more than half of them
     * in a grown sea.
     */
    static void whitecaps() {
        for (double[] q : new double[][]{{8, 20_000}, {12, 30_000}, {12, 300_000}, {15, 300_000}, {18, 300_000}, {22, 300_000}}) {
            SeaTiles.Sea sea = sea(q[0], q[1], 0.6);
            SeaTiles t = new SeaTiles(3);
            double sum = 0, want = 0, most = 0;
            int n = 0;
            for (int i = 0; i < 6; i++) {
                SeaSample s = new SeaSample(t.compute(new SeaTiles.Frame(), 40 + 971.3 * i, 0, 0, 1, sea, 9.81 * sea.tpWs() * sea.tpWs() / 6.2832, SeaTiles.BANDS), 1);
                s.prepare(sea);
                want = s.white * (1 - s.lined);
                for (double c : s.caps) most = Math.max(most, c);
                SplittableRandom r = new SplittableRandom(i);
                for (int k = 0; k < 40_000; k++, n++) sum += s.whitecaps(8000 * r.nextDouble() - 4000, 8000 * r.nextDouble() - 4000, 0.05);
            }
            ok(sum / n > 0.7 * want && sum / n < 1.4 * want && (q[1] < 1e5 || most < 0.5), String.format(
                    "wind %.0f, fetch %.0f km: %.2f %% of the sea under whitecaps (measured at sea: %.2f %%), at most %.0f %% of them from one octave of waves", q[0], q[1] / 1000, 100 * sum / n, 100 * want, 100 * most));
        }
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
            for (double[] c : new double[][]{{2, 0.62, 103}, {5, 0.12, 96}}) {
                PatternStats.Shift q = PatternStats.shift((x, z) -> f.streaks(x, z, 0.8, 0.6, (int) c[0], c[1], (int) c[2]), 16, 512, 0.5 / c[0], 6);
                ok(q.sigmas() < LIMIT, String.format("river streaks, %.0f cells a block, round (%d, %d): nothing comes back (highest %.1f sigma, correlation %.3f at (%.1f, %.1f))", c[0], at[0], at[1], q.sigmas(), q.value(), q.dx(), q.dz()));
            }
            for (int[] c : new int[][]{{2, 91}, {4, 92}, {1, 94}}) {
                PatternStats.Shift q = PatternStats.shift((x, z) -> f.patches(x, z, c[0], c[1]), 16, 512, 0.25 * (1 << c[0]), 3 * (1 << c[0]));
                ok(q.sigmas() < LIMIT, String.format("where foam bunches, %d blocks wide, round (%d, %d): nothing comes back (highest %.1f sigma, correlation %.3f at (%.1f, %.1f))", 1 << c[0], at[0], at[1], q.sigmas(), q.value(), q.dx(), q.dz()));
            }
        }
    }

    /**
     * Each size of wave moves at its own speed and lasts: two moments of a band, their spectra compared wavenumber by wavenumber. The
     * turn of the phases over an eighth of a period gives the speed; what is still alike after five periods, when each has gone its
     * own way, tells waves that run on (1) from a surface that boils (0).
     */
    static void speed(SeaTiles.Sea sea, long seed) {
        SeaTiles t = new SeaTiles(seed);
        int n = 256;
        double worst = 0, least = 1;
        StringBuilder line = new StringBuilder();
        for (int b = 1; b < SeaTiles.BANDS; b++) {
            double longest = SeaTiles.EDGE_M[b], shortest = SeaTiles.EDGE_M[b + 1], d = shortest / 3;
            double period = 2 * Math.PI / SeaSpectrum.omega(2 * Math.PI / Math.sqrt(longest * shortest));
            double[][][] f = new double[3][2][];
            boolean there = true;
            double[] when = {500, 500 + period / 8, 500 + 5 * period};
            for (int i = 0; i < 3 && there; i++) {
                SeaTiles.Frame frame = t.compute(new SeaTiles.Frame(), when[i], 0, 0, 1, sea, 9.81 * sea.tpWs() * sea.tpWs() / 6.2832, SeaTiles.BANDS);
                there = frame.active[b];
                if (!there) break;
                SeaSample s = new SeaSample(frame, 1);
                s.prepare(sea);
                double[] re = new double[n * n], o = new double[4];
                for (int z = 0; z < n; z++) {
                    for (int x = 0; x < n; x++) {
                        s.sample(b, x * d, z * d, 0, o);
                        re[z * n + x] = o[0] * Math.sin(Math.PI * (x + 0.5) / n) * Math.sin(Math.PI * (z + 0.5) / n);
                    }
                }
                f[i][0] = re;
                f[i][1] = new double[n * n];
                PatternStats.fft(f[i][0], f[i][1], n, n, false);
            }
            if (!there) continue;
            // (the waves that go within 45 degrees of the wind, in three parts of the band)
            double[][] sum = new double[3][6];
            for (int z = 0; z < n; z++) {
                for (int x = 0; x < n; x++) {
                    double kx = 2 * Math.PI * (x < n / 2 ? x : x - n) / (n * d), kz = 2 * Math.PI * (z < n / 2 ? z : z - n) / (n * d), k = Math.hypot(kx, kz), l = 2 * Math.PI / k;
                    if (l < shortest * 1.05 || l > longest / 1.05 || kx * Math.cos(sea.dirWind()) + kz * Math.sin(sea.dirWind()) < 0.7 * k) continue;
                    int i = z * n + x, part = Math.min(2, (int) (3 * Math.log(l / shortest) / Math.log(longest / shortest)));
                    double w = SeaSpectrum.omega(k);
                    for (int j = 1; j < 3; j++) {
                        // (the later moment times the first one's conjugate, turned back by what the wave should have turned)
                        double re = f[j][0][i] * f[0][0][i] + f[j][1][i] * f[0][1][i], im = f[j][1][i] * f[0][0][i] - f[j][0][i] * f[0][1][i];
                        double c = Math.cos(w * (when[j] - when[0])), q = Math.sin(w * (when[j] - when[0]));
                        sum[part][j == 1 ? 0 : 3] += re * c - im * q;
                        sum[part][j == 1 ? 1 : 4] += re * q + im * c;
                    }
                    sum[part][2] += f[0][0][i] * f[0][0][i] + f[0][1][i] * f[0][1][i];
                    sum[part][5] += w * (f[0][0][i] * f[0][0][i] + f[0][1][i] * f[0][1][i]);
                }
            }
            double all = sum[0][2] + sum[1][2] + sum[2][2];
            for (int p = 2; p >= 0; p--) {
                if (sum[p][2] < 0.03 * all) continue;
                double off = -Math.atan2(sum[p][1], sum[p][0]) / (period / 8) / (sum[p][5] / sum[p][2]), alike = Math.hypot(sum[p][3], sum[p][4]) / sum[p][2];
                worst = Math.max(worst, Math.abs(off));
                least = Math.min(least, alike);
                line.append(String.format(" %.2g m: %+.1f %%, %.2f;", shortest * Math.pow(longest / shortest, (p + 0.5) / 3), 100 * off, alike));
            }
        }
        System.out.println("  speed against the dispersion relation, likeness after five periods:" + line);
        ok(worst < 0.05 && least > 0.6, String.format("each size of wave runs at its own speed (within %.1f %%) and runs on (likeness after five periods at least %.2f)", 100 * worst, least));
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
            s.prepare(sea);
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
            double k = SeaSpectrum.wavenumber(w), age = SeaSpectrum.inverseAge(sea.wind(), wp), b = SeaSpectrum.balanced(k, SeaSpectrum.windPeak(sea.wind(), age));
            double s = (1 - b) * SeaSpectrum.jonswap(w, wp, sea.hsWs(), g) + b * SeaSpectrum.balance(k, sea.wind(), age) / (k * k * k * SeaSpectrum.groupVelocity(k));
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
