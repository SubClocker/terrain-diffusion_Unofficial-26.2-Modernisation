package com.github.xandergos.terraindiffusionmc.client.surf;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;

/**
 * The waves that come in, one after another: when each crest passes the reference line out at sea and how high it is.
 * Pure Java.
 *
 * <p>Real waves come in groups ("sets"): the higher ones follow each other. The heights are a Markov chain (Kimura 1980):
 * a complex Gaussian envelope whose successive values correlate by {@code rho} (0.7 for swell, 0.35 for a wind sea; Goda
 * 2010 gives 0.6-0.8 and about 0.3), so each height is Rayleigh distributed with the sea's {@code H_rms = Hs / sqrt 2},
 * and periods scatter about the peak period (12 % for swell, 25 % for wind sea). Once passed, a wave keeps its height and
 * its time, so nothing jumps when the sea changes: the next waves are different.
 */
public final class SurfTrain {
    /** One wave. */
    public static final class Wave {
        public long id;
        /** When its crest passes the reference line (s, the waves' clock). */
        public double time;
        /** Offshore height (blocks), the time to the next (s). */
        public double height, period;
        /** The part all of its crest has in common: a complex amplitude (its mean square is 1), and what that is of (blocks). */
        double re, im, rms;
        /** The waves' period (s), how alike neighbours are, how long the crest is (blocks). */
        double tp, rho, crest;
    }

    private final Deque<Wave> waves = new ArrayDeque<>();
    private final Random random;
    private double re, im;
    private long ids;
    private double crest = 40;

    public SurfTrain(long seed) {
        random = new Random(seed);
        re = random.nextGaussian() * Math.sqrt(0.5);
        im = random.nextGaussian() * Math.sqrt(0.5);
    }

    public void clear() {
        waves.clear();
    }

    /**
     * How long crests are. Waves of a spread of directions add up to crests that end: along the crest their amplitude
     * keeps for about one over the standard deviation of the wavenumber along it, k0 times the spread of the directions,
     * which refraction leaves as it is (Snell's law keeps that part of the wavenumber). Other waves that cross them, which
     * every sea has, shorten the crests by about a third. In steps, so that a slow change of the sea does not shake them.
     */
    public void crests(double tp, double g, double spread) {
        double k0 = Math.pow(2 * Math.PI / Math.max(2, tp), 2) / g, wide = Math.sqrt(2 / (Math.max(1, spread) + 1));
        crest = Math.pow(2, Math.round(2 * Math.log(Math.max(6, Math.min(80, 0.65 / (k0 * wide)))) / Math.log(2)) / 2.0);
    }

    /** The share of a wave that is its own at each place of its crest; the rest all of the crest has in common. */
    private static final double OWN = 0.8;

    /**
     * The wave {@code q} blocks along its crest, into {@code out}: its height offshore (blocks) and how much later than
     * its middle it comes there (s). A complex Gaussian amplitude that wanders along the crest and from wave to wave
     * (neighbours alike by {@code rho}): so heights are Rayleigh distributed there as they are in time, a crest is high
     * in one place and runs out in another, and its line bends.
     */
    static void at(Wave w, double q, double[] out) {
        double u = q / w.crest, br = 0, bi = 0, sum = 0;
        long i0 = (long) Math.floor(u);
        double all = (1 - Math.pow(w.rho, 12)) / (1 - w.rho * w.rho);
        for (long i = i0 - 1; i <= i0 + 2; i++) {
            double k = Math.exp(-(u - i) * (u - i) / (2 * 0.65 * 0.65)), much = k;
            sum += k * k;
            for (int j = 0; j < 6; j++, much *= w.rho) {
                double a = Math.sqrt(-Math.log(1 - SurfField.hash(i, w.id - j, 41) * 0.999999)), b = 2 * Math.PI * SurfField.hash(i, w.id - j, 42);
                br += much * a * Math.cos(b);
                bi += much * a * Math.sin(b);
            }
        }
        double n = OWN / Math.sqrt(sum * all), c = Math.sqrt(1 - OWN * OWN), l = Math.max(1e-6, Math.hypot(w.re, w.im));
        double re = c * l + n * br, im = n * bi, size = Math.hypot(re, im);   // (against the common part's phase)
        out[0] = w.rms * Math.min(1.75, size);
        out[1] = 0.85 * w.tp / (2 * Math.PI) * im / (size + 0.45);
    }

    /**
     * Sends off the waves that pass the reference line up to time {@code to} and forgets those from before {@code from}.
     *
     * @param hs, tp the sea (blocks, s); {@code swell} 0 (wind sea) to 1 (swell)
     */
    public void advance(double from, double to, double hs, double tp, double swell) {
        tp = Math.max(2.0, tp);
        if (waves.isEmpty() || waves.getLast().time < from - 60 || waves.getLast().time > to + 120) {
            waves.clear();
            waves.add(make(from, hs, tp, swell));
        }
        while (waves.getLast().time + waves.getLast().period <= to) waves.add(make(waves.getLast().time + waves.getLast().period, hs, tp, swell));
        while (waves.size() > 1 && waves.getFirst().time < from) waves.removeFirst();
    }

    private Wave make(double t, double hs, double tp, double swell) {
        double rho = 0.35 + 0.35 * swell, s = Math.sqrt(0.5 * (1 - rho * rho));
        re = rho * re + s * random.nextGaussian();
        im = rho * im + s * random.nextGaussian();
        Wave w = new Wave();
        w.id = ids++;
        w.time = t;
        w.re = re;
        w.im = im;
        w.rms = hs / Math.sqrt(2);
        w.tp = tp;
        w.rho = rho;
        w.crest = crest;
        w.height = w.rms * Math.min(1.75, Math.hypot(re, im));
        w.period = tp * Math.max(0.6, Math.min(1.4, 1 + (0.25 - 0.13 * swell) * random.nextGaussian()));
        return w;
    }

    public Iterable<Wave> waves() {
        return waves;
    }
}
