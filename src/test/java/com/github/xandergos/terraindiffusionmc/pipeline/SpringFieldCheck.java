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

            @Override
            public double strike(double mx, double mz) {
                return Math.PI / 2;
            }
        };
        SpringField.Ground g = new SpringField.Ground() {
            @Override
            public double year(double mx, double mz) {
                return 10;
            }

            @Override
            public double yearAtSea(double mx, double mz) {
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
        return new SpringField.World(seed, 1, seam, l, g, List.of(new double[]{100, 5000, 1}), null);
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

    /** Pools and runnels on made-up slopes with a brook: no water beside open air, downhill all the way, the same again. */
    private static void pools() {
        int made = 0, none = 0, runs = 0, leaks = 0, up = 0, high = 0, other = 0, seen = 0, banks = 0;
        for (int k = 0; k < 600; k++) {
            long seed = 77L * k;
            double steep = 0.02 + 0.13 * (k % 7) / 6, m = new double[]{3.75, 1, 7.5}[k % 3];
            boolean dry = k % 5 == 4;
            int ox = k % 2 == 0 ? -40 : 19_999_960, oz = k % 4 < 2 ? 25 : -8_000_013;
            SpringPool.Ground g = new SpringPool.Ground() {
                private double at(int x, int z) {
                    double a = x - ox, b = z - oz, brook = 20 + 6 * Math.sin(b / 9);
                    return 90 + steep * Math.abs(a - brook) * 0.9 + 1.2 * Math.sin(a / 5 + seed) * Math.cos(b / 7 - seed)
                            + 0.8 * new SplittableRandom(seed ^ x * 341873128712L ^ z * 132897987541L).nextDouble();
                }

                @Override
                public int top(int x, int z) {
                    double a = Math.abs(x - ox - 20 - 6 * Math.sin((z - oz) / 9.0));
                    return (int) Math.floor(a < 1.5 && !dry ? 87 : at(x, z));
                }

                @Override
                public int water(int x, int z) {
                    return !dry && Math.abs(x - ox - 20 - 6 * Math.sin((z - oz) / 9.0)) < 1.5 ? 89 : SpringPool.DRY;
                }
            };
            SpringPlace.Column c = new SpringPlace.Column(ox, oz, 0, SpringPlace.pool(m));
            SpringPool one = SpringPool.plan(c, m, g), two = SpringPool.plan(c, m, g);
            if (one == null || two == null) {
                none++;
                if (one != two) other++;
                continue;
            }
            made++;
            if (one.runs) runs++;
            if (!one.cells.equals(two.cells) || one.runs != two.runs) other++;
            leaks += leaks(one.cells, g);
            for (var e : one.cells.entrySet()) {
                int x = (int) (e.getKey() >> 32), z = e.getKey().intValue();
                SpringPool.Cell v = e.getValue();
                if (v.from() != g.top(x, z) || Math.hypot(x - ox, z - oz) > SpringPool.reach(m)) other++;
                if (v.part() == SpringPool.Part.BANK) {
                    banks++;
                    if (v.y() - v.from() > 0) high++;
                } else if (v.fall() < v.y() || v.part() == SpringPool.Part.RUNNEL && v.y() < 88) up++;
            }
            // a bank taken away, or the pool filled three blocks too high
            var hurt = new java.util.HashMap<>(one.cells);
            hurt.entrySet().stream().filter(e -> e.getValue().part() == SpringPool.Part.BANK).map(java.util.Map.Entry::getKey).findFirst()
                    .ifPresentOrElse(hurt::remove, () -> hurt.replaceAll((q, v) -> v.part() == SpringPool.Part.POOL ? new SpringPool.Cell(v.part(), v.y() + 3, v.from(), v.y() + 3) : v));
            if (leaks(hurt, g) > 0) seen++;
        }
        say(leaks == 0 && up == 0 && high == 0 && other == 0, "pools on made-up ground: " + made + " laid, " + none + " do not fit, " + runs + " run to a brook, " + banks
                + " columns raised; water beside air " + leaks + ", uphill " + up + ", raised by more than one block " + high + ", other than before " + other);
        say(made > 300 && runs > 100, "  enough of them");
        say(seen == made, "  planted: a bank taken away or the pool too full is seen in " + seen + " of " + made);
    }

    /** Sides of standing water that are open air. */
    private static int leaks(java.util.Map<Long, SpringPool.Cell> cells, SpringPool.Ground g) {
        int n = 0;
        int[] dx = {1, 0, -1, 0}, dz = {0, 1, 0, -1};
        for (var e : cells.entrySet()) {
            if (e.getValue().part() == SpringPool.Part.BANK) continue;
            int x = (int) (e.getKey() >> 32), z = e.getKey().intValue(), y = e.getValue().y();
            for (int d = 0; d < 4; d++) {
                SpringPool.Cell c = cells.get(SpringPool.key(x + dx[d], z + dz[d]));
                boolean shut = c != null ? c.part() != SpringPool.Part.BANK || c.y() >= y
                        : g.top(x + dx[d], z + dz[d]) - 1 >= y || g.water(x + dx[d], z + dz[d]) != SpringPool.DRY;
                if (!shut) n++;
            }
        }
        return n;
    }

    /** In endless worlds the springs of geothermal fields lie where the biomes see those fields, wherever the seed has moved them. */
    private static void volcanoes() {
        com.github.xandergos.terraindiffusionmc.world.WorldRock.set(com.github.xandergos.terraindiffusionmc.world.WorldRock.HISTORY);   // (only there the seed moves them)
        long seed = 4242;
        SpringField.World w = SpringField.endless(seed, 1);
        Volcanism.Field field = Volcanism.endless(seed);
        List<SpringField.Spring> all = new ArrayList<>();
        for (int i = 0; all.size() < 200 && i < 400; i++)
            for (int j = 0; j < 400; j++) {
                List<SpringField.Spring> some = new ArrayList<>(2);
                w.square(j - 200, i - 200, some);
                for (SpringField.Spring s : some) if (s.kind() == SpringField.Kind.VOLCANIC) all.add(s);
            }
        Volcanism.Sample s = new Volcanism.Sample();
        int off = 0, seen = 0;
        for (SpringField.Spring q : all) {
            field.sample(q.x(), q.z(), s);
            if (!(s.geo > 0)) off++;
            field.sample(q.x() + 200_000, q.z(), s);
            if (!(s.geo > 0)) seen++;
        }
        say(off == 0 && all.size() > 50, "endless: " + all.size() + " springs of geothermal fields, " + off + " of them where the volcanoes have none");
        say(seen > all.size() / 2, "  planted: asked 200 km beside, " + seen + " have none");
    }

    public static void main(String[] args) {
        pools();
        SpringField.World e = SpringField.endless(1234567, 1), p = planet(99, true);
        double round = PlanetMap.NC * SpringField.SQUARE_M;
        say(different(e, SpringField.endless(1234567, 1), 0, 4e7) == 0, "endless: 400 places, several threads, other order");
        say(different(e, SpringField.endless(1234568, 1), 0, 4e7) > 300, "  planted: another seed is seen");
        volcanoes();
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
