package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * {@link SpringField}: the same springs whoever asks, in any order, by several threads and on both sides of a planet's seam; the
 * nearest one is the nearest; and as many as the rates say. Every part is shown to see a planted fault. A few seconds; no planet
 * is built: the planet here is a made-up one with one straight edge.
 */
public final class SpringFieldCheck {
    private static int faults;

    private static void say(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAULT ") + what);
        if (!ok) faults++;
    }

    /** All land, limestone at every eighth place, an edge along column 0. */
    private static SpringField.World planet(long seed, boolean seam) {
        double round = PlanetMap.NC * SpringField.SQUARE_M;
        SpringField.Lines l = new SpringField.Lines() {
            @Override
            public double deep(double mx, double mz) {
                double c = mx - round * Math.floor(mx / round);
                return SpringField.ACTIVE * Math.exp(-Math.min(c, round - c) / 1000 / SpringField.REACH_KM);
            }

            @Override
            public boolean rift(double mx, double mz) {
                return false;
            }
        };
        SpringField.Ground g = new SpringField.Ground() {
            @Override
            public double year(double mx, double mz) {
                return 10;
            }

            @Override
            public boolean land(double mx, double mz) {
                return true;
            }

            @Override
            public BiomeClassifier.Province rock(double mx, double mz) {
                return (Math.floorMod((long) Math.floor(mx / 7680), 5184L) & 7) == 0 ? BiomeClassifier.Province.LIMESTONE : BiomeClassifier.Province.GRANITE;
            }
        };
        return new SpringField.World(seed, seam, l, g, List.of(new double[]{100, 5000, 1}));
    }

    private static List<SpringField.Spring> in(SpringField.World w, long j0, long i0, int n) {
        List<SpringField.Spring> all = new ArrayList<>();
        for (long i = i0; i < i0 + n; i++) for (long j = j0; j < j0 + n; j++) w.square(j, i, all);
        return all;
    }

    /** How many of 400 places get another answer from {@code b} than from {@code a}, asked in the other order by several threads, {@code dx} metres on. */
    private static long different(SpringField.World a, SpringField.World b, double dx, double span) {
        SplittableRandom r = new SplittableRandom(4);
        double[][] at = new double[400][];
        for (int k = 0; k < at.length; k++) at[k] = new double[]{(r.nextDouble() - 0.5) * span, (r.nextDouble() - 0.5) * Math.min(span, 1.5e7)};
        SpringField.Spring[] first = new SpringField.Spring[at.length];
        for (int k = 0; k < at.length; k++) first[k] = a.nearest(at[k][0], at[k][1], 150_000, 0, 0);
        return IntStream.range(0, at.length).parallel().map(k -> at.length - 1 - k).filter(k -> {
            SpringField.Spring s = b.nearest(at[k][0] + dx, at[k][1], 150_000, 0, 0), o = first[k];
            if (s == null || o == null) return s != o;
            return s.id() != o.id() || Math.abs(s.x() - dx - o.x()) > 1e-6 || s.z() != o.z() || s.tempC() != o.tempC() || s.litresPerSecond() != o.litresPerSecond();
        }).count();
    }

    public static void main(String[] args) {
        SpringField.World e = SpringField.endless(1234567), p = planet(99, true);
        double round = PlanetMap.NC * SpringField.SQUARE_M;
        say(different(e, SpringField.endless(1234567), 0, 4e7) == 0, "endless: 400 places, several threads, other order");
        say(different(e, SpringField.endless(1234568), 0, 4e7) > 300, "  planted: another seed is seen");
        say(different(p, planet(99, true), round, 3e6) == 0 && different(p, p, -7 * round, 3e6) == 0, "planet: the same one and seven rounds on, across the seam");
        long over = different(p, planet(99, false), round, 3e6);
        // (west of the seam the wrong number happens to be the right one: half of the places)
        say(over > 150, "  planted: columns that don't run round are seen (" + over + " of 400)");

        long wrong = 0, planted = 0;
        List<SpringField.Spring> all = in(p, -60, -60, 120);
        SplittableRandom r = new SplittableRandom(8);
        for (int k = 0; k < 300; k++) {
            double x = (r.nextDouble() - 0.5) * 5e5, z = (r.nextDouble() - 0.5) * 5e5, far = 1.9e5 * r.nextDouble();
            SpringField.Spring n = null, second = null;
            for (SpringField.Spring s : all) {
                if (Math.hypot(s.x() - x, s.z() - z) > far) continue;
                if (n == null || Math.hypot(s.x() - x, s.z() - z) < Math.hypot(n.x() - x, n.z() - z)) {
                    second = n;
                    n = s;
                } else if (second == null || Math.hypot(s.x() - x, s.z() - z) < Math.hypot(second.x() - x, second.z() - z)) second = s;
            }
            SpringField.Spring s = p.nearest(x, z, far, Double.NEGATIVE_INFINITY, 0);
            if (s == null ? n != null : n == null || s.id() != n.id()) wrong++;
            if (s == null ? second != null : second == null || s.id() != second.id()) planted++;
        }
        say(wrong == 0, "nearest: 300 places against all springs of " + all.size() + " counted out, " + wrong + " wrong");
        say(planted > 200, "  planted: the second nearest is seen (" + planted + ")");

        // 1,200 x 1,200 squares round the equator, away from the edge: 9,216 km and more
        List<SpringField.Spring> quiet = in(p, 2000, -600, 1200);
        double km2 = 0, want = 0;
        for (int i = -600; i < 600; i++) {
            double a = 58.9824 * Math.cos(Math.PI / 2 * (i + 0.5) / PlanetMap.ZP);
            for (int j = 2000; j < 3200; j++) {
                double d = Math.min(j + 0.5, 5184 - j - 0.5) * 7.68;
                want += a / 1000 * (SpringField.ACTIVE * Math.exp(-d / SpringField.REACH_KM) + SpringField.QUIET * ((j & 7) == 0 ? 3 : 0.61 / 0.87));
                km2 += a;
            }
        }
        say(Math.abs(quiet.size() - want) < 4 * Math.sqrt(want), String.format("planet, quiet land: %d springs, the rates say %.0f (%.4f per 1,000 km2)", quiet.size(), want, 1000 * quiet.size() / km2));
        say(Math.abs(quiet.size() - 1.25 * want) > 4 * Math.sqrt(want), "  planted: a quarter more is seen");
        long bad = quiet.stream().filter(s -> !(s.tempC() >= 10 && s.tempC() <= 98) || !(s.litresPerSecond() > 0) || s.travertine() && !s.calcareous()).count();
        say(bad == 0, "warmth, flow and minerals within reason: " + bad + " wrong");
        double w1 = SpringField.warmth(1.2, 30, 5, 10), w2 = SpringField.warmth(1.2, 30, 0.2, 10), w3 = SpringField.warmth(1.2, 30, 300, 10);
        say(w1 > w2 && w1 > w3, String.format("warmest in the middle: %.0f degC at 5 l/s, %.0f at 0.2, %.0f at 300", w1, w2, w3));

        for (SpringField.World w : new SpringField.World[]{e, p}) {
            long t0 = System.nanoTime();
            for (int k = 0; k < 2000; k++) w.nearest(r.nextDouble() * 1e7, r.nextDouble() * 5e6, 20_000, 30, 1);
            System.out.printf("cost  %s: %.3f ms a question within 20 km%n", w.planet ? "made-up planet" : "endless", (System.nanoTime() - t0) / 2e9);
        }
        System.out.println(faults == 0 ? "SpringFieldCheck: all ok" : "SpringFieldCheck: " + faults + " faults");
        System.exit(faults == 0 ? 0 : 1);
    }
}
