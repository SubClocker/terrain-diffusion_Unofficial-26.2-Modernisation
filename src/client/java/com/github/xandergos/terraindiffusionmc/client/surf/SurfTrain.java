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
    }

    private final Deque<Wave> waves = new ArrayDeque<>();
    private final Random random;
    private double re, im;
    private long ids;

    public SurfTrain(long seed) {
        random = new Random(seed);
        re = random.nextGaussian() * Math.sqrt(0.5);
        im = random.nextGaussian() * Math.sqrt(0.5);
    }

    public void clear() {
        waves.clear();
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
        w.height = hs / Math.sqrt(2) * Math.min(1.75, Math.hypot(re, im));
        w.period = tp * Math.max(0.6, Math.min(1.4, 1 + (0.25 - 0.13 * swell) * random.nextGaussian()));
        return w;
    }

    public Iterable<Wave> waves() {
        return waves;
    }
}
