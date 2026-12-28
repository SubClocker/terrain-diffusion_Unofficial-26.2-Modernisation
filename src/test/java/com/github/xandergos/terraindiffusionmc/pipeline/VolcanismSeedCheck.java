package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.WorldRock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockFieldCheck;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockSource;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Whether the seed moves the volcanoes of endless worlds whose rock follows from a history, and leaves those of all other
 * worlds where they are; no game, no model, half a minute. The limits were written down before the first run.
 *
 * <pre>java ... VolcanismSeedCheck &lt;folder for the settings&gt;
 * java ... VolcanismSeedCheck sum        a sum over the field of worlds made before, to hold against that of other classes</pre>
 */
public final class VolcanismSeedCheck {
    /** Square of the field that random places are taken from (km each way): as far as seeds move it. */
    private static final double FAR = 50_331;
    private static int bad;

    private interface Move {
        Volcanism.Field of(long seed);
    }

    public static void main(String[] a) throws Exception {
        if (a[0].equals("sum")) {
            System.out.printf("SUM %016x%n", sum(Volcanism.endless(), 200_000));
            return;
        }
        RockFieldCheck.gameDir(Path.of(a[0]));
        double[] at = random(100_000), kinds = shares(Volcanism.endless(), FAR * 1000, 400_000, new Random(9));
        System.out.printf(Locale.ROOT, "random places of the field: nearness over 0.3 on %.2f %%, over 0.4 on %.2f %%%n", 100 * at[0], 100 * at[1]);
        say("the origin of 2,000 worlds lies on a young volcano as often as any place does, to a third", origins(Volcanism::endless, 2000, at, 1 / 3.0));
        say("the origin of 50,000 worlds, to a tenth", origins(Volcanism::endless, 50_000, at, 0.1));
        say("ground of each kind as in the whole field, to three standard errors of twenty worlds", kinds(kinds));
        say("neighbouring seeds have different fields", neighbours(Volcanism::endless));
        say("the same asked again, in another order and by four threads", again());
        say("every door gives the moved field where the rock follows from a history", doors(true));
        say("and the old one in all other worlds", doors(false));
        System.out.println("planted:");
        say("seeds that move nothing are found", !origins(s -> new Volcanism.Moved(s, 0, 0), 2000, at, 1 / 3.0));
        say("other noises instead of a move are found: the origin lies on a line of arcs with every seed", !reseeded());
        say("a move by the seed itself, a cell for each, is found", !neighbours(s -> new Volcanism.Moved(s, (int) s, 0)));
        say("a door left on the old field is found", !sameAs(Volcanism.endless(), Volcanism.endless(77)));
        System.out.println(bad == 0 ? "VolcanismSeedCheck: all right" : "VolcanismSeedCheck: " + bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static void say(String what, boolean good) {
        if (!good) bad++;
        System.out.println((good ? "ok    " : "FAIL  ") + what);
    }

    /** Share of places of the field where a young volcano is nearer than 0.3 and than 0.4. */
    private static double[] random(int n) {
        Random r = new Random(4);
        Volcanism.Sample s = new Volcanism.Sample();
        int a = 0, b = 0;
        for (int i = 0; i < n; i++) {
            Volcanism.endless().sample((2 * r.nextDouble() - 1) * FAR * 1000, (2 * r.nextDouble() - 1) * FAR * 1000, s);
            if (s.young > 0.3f) a++;
            if (s.young > 0.4f) b++;
        }
        return new double[]{a / (double) n, b / (double) n};
    }

    private static boolean origins(Move m, int worlds, double[] at, double off) {
        Volcanism.Sample s = new Volcanism.Sample();
        int a = 0, b = 0;
        for (int w = 1; w <= worlds; w++) {
            m.of(w).sample(0, 0, s);
            if (s.young > 0.3f) a++;
            if (s.young > 0.4f) b++;
        }
        double x = a / (double) worlds, y = b / (double) worlds;
        System.out.printf(Locale.ROOT, "      seeds 1 to %d: over 0.3 at %d origins, %.2f %%; over 0.4 at %d, %.2f %%%n", worlds, a, 100 * x, b, 100 * y);
        return Math.abs(x / at[0] - 1) <= off && Math.abs(y / at[1] - 1) <= off;
    }

    /** Share of the ground by kind, NONE first, on places within so many metres of the origin. */
    private static double[] shares(Volcanism.Field f, double far, int n, Random r) {
        double[] out = new double[Volcanism.Kind.values().length];
        Volcanism.Sample s = new Volcanism.Sample();
        for (int i = 0; i < n; i++) {
            f.sample((2 * r.nextDouble() - 1) * far, (2 * r.nextDouble() - 1) * far, s);
            out[s.rock > 0.5f ? s.kind.ordinal() : 0] += 1.0 / n;
        }
        return out;
    }

    private static boolean kinds(double[] whole) {
        double[][] v = new double[20][];
        for (int w = 0; w < 20; w++) v[w] = shares(Volcanism.endless(w + 1), 3e6, 20_000, new Random(100 + w));
        double[] old = shares(Volcanism.endless(), 3e6, 20_000, new Random(7));
        boolean good = true;
        for (int k = 1; k < whole.length; k++) {
            double m = 0, q = 0;
            for (double[] x : v) m += x[k] / 20;
            for (double[] x : v) q += (x[k] - m) * (x[k] - m) / 19;
            double e = Math.sqrt(q / 20);
            boolean ok = Math.abs(m - whole[k]) <= 3 * e;
            good &= ok;
            System.out.printf(Locale.ROOT, "      %-12s %5.2f %% on the mean of 20 worlds (give or take %.2f), whole field %5.2f, the field unmoved %5.2f%s%n", Volcanism.Kind.values()[k], 100 * m, 100 * e, 100 * whole[k], 100 * old[k],
                    ok ? "" : "   OFF");
        }
        return good;
    }

    private static boolean neighbours(Move m) {
        Random r = new Random(5);
        double sum = 0, most = 0;
        int pairs = 0;
        for (int w = 1; w <= 200; w++) {
            Volcanism.Field a = m.of(w), b = m.of(w + 1);
            int both = 0, either = 0;
            for (int i = 0; i < 2000; i++) {
                double x = (2 * r.nextDouble() - 1) * 3e6, z = (2 * r.nextDouble() - 1) * 3e6;
                boolean p = a.rock(x, z) > 0.5f, q = b.rock(x, z) > 0.5f;
                if (p && q) both++;
                if (p || q) either++;
            }
            if (either < 50) continue;
            pairs++;
            sum += both / (double) either;
            most = Math.max(most, both / (double) either);
        }
        System.out.printf(Locale.ROOT, "      %d pairs: %.1f %% of the volcanic ground of either is in both, at most %.1f %%%n", pairs, 100 * sum / pairs, 100 * most);
        return pairs > 150 && sum / pairs <= 0.15 && most <= 0.5;
    }

    private static long bits(Volcanism.Field f, double x, double z, Volcanism.Sample s) {
        f.sample(x, z, s);
        long h = Float.floatToRawIntBits(s.young);
        for (float v : new float[]{s.rock, s.distKm, s.geo, s.apron, f.rock(x, z)}) h = h * 0x9E3779B97F4A7C15L + Float.floatToRawIntBits(v);
        return h * 31 + s.kind.ordinal() * 2L + (s.co2 ? 1 : 0);
    }

    private static long sum(Volcanism.Field f, int n) {
        Random r = new Random(1);
        Volcanism.Sample s = new Volcanism.Sample();
        long h = 0;
        for (int i = 0; i < n; i++) {
            double far = i % 4 == 0 ? 2e4 : i % 4 == 1 ? 1e6 : i % 4 == 2 ? 2e7 : 1e8;
            h = h * 0x100000001B3L + bits(f, (2 * r.nextDouble() - 1) * far, (2 * r.nextDouble() - 1) * far, s);
        }
        return h;
    }

    private static boolean again() throws Exception {
        int n = 40_000;
        double[] x = new double[n], z = new double[n];
        long[] first = new long[n];
        Random r = new Random(6);
        Volcanism.Field f = Volcanism.endless(4711);
        Volcanism.Sample s = new Volcanism.Sample();
        for (int i = 0; i < n; i++) {
            x[i] = (2 * r.nextDouble() - 1) * 3e6;
            z[i] = (2 * r.nextDouble() - 1) * 3e6;
            first[i] = bits(f, x[i], z[i], s);
        }
        int other = 0;
        ExecutorService pool = Executors.newFixedThreadPool(4);
        Future<?>[] jobs = new Future<?>[4];
        for (int t = 0; t < 4; t++) {
            int step = new int[]{1, -1, 7, 13}[t], from = t * 9973;
            jobs[t] = pool.submit((Callable<Integer>) () -> {
                Volcanism.Field g = Volcanism.endless(4711), h = Volcanism.endless(step);
                Volcanism.Sample q = new Volcanism.Sample();
                int off = 0;
                for (int i = 0; i < n; i++) {
                    int k = Math.floorMod(from + (long) i * step, n);
                    if (i % 5 == 0) h.sample(x[k], z[k], q);   // (another world in between)
                    if (bits(g, x[k], z[k], q) != first[k]) off++;
                }
                return off;
            });
        }
        for (Future<?> j : jobs) other += (Integer) j.get();
        pool.shutdown();
        System.out.println("      160000 answers, " + other + " other than the first");
        return other == 0;
    }

    private static boolean sameAs(Volcanism.Field a, Volcanism.Field b) {
        Random r = new Random(8);
        Volcanism.Sample s = new Volcanism.Sample();
        for (int i = 0; i < 20_000; i++) {
            double x = (2 * r.nextDouble() - 1) * 3e6, z = (2 * r.nextDouble() - 1) * 3e6;
            if (bits(a, x, z, s) != bits(b, x, z, s)) return false;
        }
        return true;
    }

    /** What the rest of the mod asks, in a world with the rock's history and in one without. */
    private static boolean doors(boolean history) throws Exception {
        Field seed = LocalTerrainProvider.class.getDeclaredField("instanceSeed");
        seed.setAccessible(true);
        long before = seed.getLong(null);
        Volcanism.Field old = Volcanism.endless(), want = history ? Volcanism.endless(77) : old;
        seed.setLong(null, 77);
        WorldRock.set(history ? WorldRock.HISTORY : WorldRock.PROVINCES);
        try {
            Volcanism.Field statics = new Volcanism.Field() {
                @Override
                public void sample(double mx, double mz, Volcanism.Sample s) {
                    Volcanism.sample(mx, mz, s);
                }

                @Override
                public float rock(double mx, double mz) {
                    return Volcanism.rock(mx, mz);
                }
            };
            boolean good = sameAs(statics, want) && sameAs(Volcanism.field(), want) && sameAs(Volcanism.endless(), want) && sameAs(CoastEvolution.lava(null), want)
                    && (!history || sameAs(new RockSource.Seeded(77, (x, z) -> 0).volcanoes(), want));
            Random r = new Random(3);
            Volcanism.Sample s = new Volcanism.Sample();
            int volcanic = 0;
            for (int i = 0; i < 20_000 && good; i++) {
                double x = (2 * r.nextDouble() - 1) * 3e6, z = (2 * r.nextDouble() - 1) * 3e6;
                want.sample(x, z, s);
                boolean lava = s.rock > BiomeClassifier.VOLCANIC_ROCK;
                if (lava) volcanic++;
                good = Volcanism.young(x, z) == s.young && lava == (BiomeClassifier.province(x, z) == BiomeClassifier.Province.VOLCANIC)
                        && BiomeClassifier.volcanicIntensity(x, z) == 2f * s.young - 1f && !(Volcanism.none(x, z, 100) && s.rock > 0.2f);
            }
            return good && volcanic > 100;
        } finally {
            seed.setLong(null, before);
            WorldRock.set(WorldRock.PROVINCES);
        }
    }

    /**
     * Whether other noises would do in place of a move: how often the origin lies in a belt of young arcs (its gate open, its
     * line within 12 km) with 2,000 seeds of the noises, against places elsewhere.
     */
    private static boolean reseeded() throws Exception {
        var noise = Volcanism.class.getDeclaredMethod("noise", int.class, int.class);
        var gate = Volcanism.Endless.class.getDeclaredMethod("gate", FastNoiseLite.class, double.class, double.class, double.class);
        var line = Volcanism.Endless.class.getDeclaredMethod("lineKm", FastNoiseLite.class, double.class, double.class, double.class);
        for (var m : Arrays.asList(noise, gate, line)) m.setAccessible(true);
        int here = 0, there = 0;
        Random r = new Random(2);
        for (int s = 1; s <= 2000; s++) {
            Object n = noise.invoke(null, s * 7919, 2), g = noise.invoke(null, s * 104_729, 2);
            for (int k = 0; k < 2; k++) {
                double x = k == 0 ? 0 : (2 * r.nextDouble() - 1) * FAR, z = k == 0 ? 0 : (2 * r.nextDouble() - 1) * FAR;
                boolean in = (double) gate.invoke(null, g, Volcanism.Endless.ARC_GATE_L, x, z) > Volcanism.Endless.ARC_YOUNG && (double) line.invoke(null, n, Volcanism.Endless.ARC_L, x, z) < 12;
                if (in && k == 0) here++;
                else if (in) there++;
            }
        }
        System.out.println("      in a belt of young arcs with 2000 seeds of the noises: the origin " + here + " times, a random place " + there + " times");
        return here <= there * 4 / 3.0 && here >= there * 2 / 3.0;
    }
}
