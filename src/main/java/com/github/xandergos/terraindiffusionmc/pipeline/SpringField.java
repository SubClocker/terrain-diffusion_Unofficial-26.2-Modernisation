package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Where hot springs come up, how warm and how strong: a pure function of the world's seed and the place, without the
 * terrain model, for any thread. Nothing asks it yet: whoever does has to look first whether the world was made with
 * springs.
 *
 * <p><b>How many.</b> Waring (1965, US Geological Survey Professional Paper 492) lists the thermal springs of the world.
 * Its localities per 1,000 km2: quiet old land 0.014, active faults 0.28, old ranges 0.17. A planet with plates has
 * {@link #QUIET} everywhere and {@link #ACTIVE} more at an active plate edge or continental rift, falling off over
 * {@link #REACH_KM} (Nevada, Idaho and Utah have theirs up to 1,000 km inland), and {@link #OLD} more in fold belts. In
 * endless worlds every place lies within 1,000 km of an arc or rift, so they have the plain rate of each kind of land. The
 * geothermal fields of {@link Volcanism} have one each.
 *
 * <p><b>How warm.</b> Water sinks to a depth z, warms with the rock, loses heat on the way up (more the less of it there
 * is) and cannot carry more than the rock gives. The depth was fitted on 143 springs of the western United States in
 * Waring's tables; on 172 others the quantiles are 6.2 degC off. In quiet land the springs come out warmer than Waring's.
 *
 * <p><b>Where.</b> Only the square of {@link #SQUARE_M} metres is sure; the place in it is a stand-in ({@link Spring#placed}
 * false) until the finished ground says where the lowest valley crosses the fault.
 *
 * <p>All places are world metres. On planets the grid runs through the seam; a square counts with its true area, so there are fewer
 * to a block towards the poles.
 */
public final class SpringField {
    private SpringField() {
    }

    /** Side (m) of the squares that have one spring at most, beside those of geothermal fields: a coarse cell. */
    public static final double SQUARE_M = 7680;

    /** Near a young volcano, deep water along a fault, or water from under a basin. */
    public enum Kind { VOLCANIC, DEEP, BASIN }

    /**
     * A spring.
     *
     * @param id               the same for every asker
     * @param x                place (m), on planets in the round of the asker
     * @param level            height (m) of its water, NaN until placed
     * @param tempC            warmth; in endless worlds as if the year's mean were {@link #UNKNOWN_YEAR} until placed
     * @param placed           whether the finished ground has said where it comes up
     */
    public record Spring(long id, double x, double z, float level, float tempC, float litresPerSecond, Kind kind, boolean sulphur,
                         boolean iron, boolean calcareous, boolean travertine, boolean placed) {
    }

    /**
     * The active edges of the land. The one place that is asked where faults are: the rock history takes over here once worlds
     * have it.
     */
    interface Lines {
        /** Springs of deep water per 1,000 km2, beside the quiet land's. */
        double deep(double mx, double mz);

        /** Whether the ground is being stretched there: hotter rock. */
        boolean rift(double mx, double mz);
    }

    /** What is known of the ground before the terrain model has made it. */
    interface Ground {
        /** Mean warmth of the year (degC) at the ground. */
        double year(double mx, double mz);

        /** False where there is surely sea. */
        boolean land(double mx, double mz);

        BiomeClassifier.Province rock(double mx, double mz);
    }

    static final double QUIET = 0.014, ACTIVE = 0.30, REACH_KM = 600, OLD = 0.12;
    /** Endless worlds: beside the quiet land's, within {@link #STRIP_KM} of a line, and in old belts. */
    static final double STRIP = 0.266, STRIP_KM = 200, OLD_BELT = 0.156;
    /** Planets without plates have no edges to ask: Earth's mean for all land. */
    static final double MEAN = 0.045;
    /** Limestone has three times its share of the quiet land's springs. It is 13 % of the ground. */
    private static final double LIME = 3, ELSE = (1 - 3 * 0.13) / (1 - 0.13);
    /** No place has more than this many per 1,000 km2: a square whose lot is above it needs no further look. */
    private static final double MOST = Math.max(MEAN, QUIET + Math.max(ACTIVE + OLD, STRIP)) + (LIME - 1) * QUIET;
    static final double UNKNOWN_YEAR = 12;

    /** The springs of one world. */
    static final class World {
        final long seed;
        final boolean planet;
        final Lines lines;
        final Ground ground;
        /** Geothermal fields {x, z (m), whether CO2-rich} by square; endless worlds ask {@link Volcanism}. */
        private final Map<Long, List<double[]>> fields;

        World(long seed, boolean planet, Lines lines, Ground ground, List<double[]> fields) {
            this.seed = seed;
            this.planet = planet;
            this.lines = lines;
            this.ground = ground;
            if (fields == null) this.fields = null;
            else {
                this.fields = new HashMap<>();
                for (double[] f : fields)
                    this.fields.computeIfAbsent(key((long) Math.floor(f[0] / SQUARE_M), (long) Math.floor(f[1] / SQUARE_M)), k -> new ArrayList<>(1)).add(f);
            }
        }

        private long key(long cj, long ci) {
            return ci << 32 ^ (planet ? Math.floorMod(cj, (long) PlanetMap.NC) : cj) & 0xFFFFFFFFL;
        }

        /** Adds the springs of the square in column cj and row ci: of its geothermal fields, and one more at most. */
        void square(long cj, long ci, List<Spring> out) {
            if (planet && (ci < -PlanetMap.ZP || ci >= PlanetMap.ZP)) return;
            long own = planet ? Math.floorMod(cj, (long) PlanetMap.NC) : cj;
            double round = (cj - own) * SQUARE_M;     // from the planet's first round to the asker's
            List<double[]> f = fields != null ? fields.getOrDefault(key(cj, ci), List.of()) : Volcanism.endlessFields(own, ci, SQUARE_M);
            int n = 0;
            for (double[] q : f) if (ground.land(q[0], q[1])) out.add(volcanic(mix(mix(seed ^ 0x5F81A60L, own, ci), ++n, 1), q, round));

            long h = mix(seed ^ 0x5F81A61L, own, ci);
            double x = (own + 0.1 + 0.8 * unit(h, 1)) * SQUARE_M, z = (ci + 0.1 + 0.8 * unit(h, 2)) * SQUARE_M;
            double km2 = SQUARE_M * SQUARE_M / 1e6 * (planet ? Math.cos(Math.PI / 2 * Math.min(1, Math.abs(z) / SQUARE_M / PlanetMap.ZP)) : 1);
            double lot = unit(h, 3) * 1000 / km2;
            if (lot >= MOST || !ground.land(x, z)) return;
            BiomeClassifier.Province rock = ground.rock(x, z);
            boolean lime = rock == BiomeClassifier.Province.LIMESTONE;
            double deep = lines == null ? 0 : lines.deep(x, z), basin = (lines == null ? MEAN : QUIET) * (lime ? LIME : ELSE);
            if (lot >= deep + basin) return;
            boolean fault = lot < deep, rift = fault && lines.rift(x, z);
            double q = !fault && lime ? 10 * Math.pow(10, unit(h, 4)) : 6 * Math.exp(1.98 * gauss(h, 4));
            double depth = Math.min(6, 35.0 / 30 * Math.exp(0.6 * gauss(h, 6)));
            float t = (float) warmth(depth, rift ? 45 : fault ? 30 : 20, q, Math.max(0, ground.year(x, z)));
            boolean chalk = lime || rift && unit(h, 8) < 0.5;
            boolean hardRock = rock == BiomeClassifier.Province.GRANITE || rock == BiomeClassifier.Province.SANDSTONE;
            out.add(new Spring(h, x + round, z, Float.NaN, t, (float) q, fault ? Kind.DEEP : Kind.BASIN, fault && unit(h, 9) < 1 / 3.0,
                    fault && hardRock && unit(h, 10) < 0.5, chalk, chalk && t > 30 && q > 2, false));
        }

        private Spring volcanic(long h, double[] f, double round) {
            double q = 0.5 * Math.pow(60, unit(h, 4));
            boolean chalk = f[2] > 0 && unit(h, 8) < 0.5 || ground.rock(f[0], f[1]) == BiomeClassifier.Province.LIMESTONE;
            return new Spring(h, f[0] + round, f[1], Float.NaN, (float) (60 + 38 * unit(h, 5)), (float) q, Kind.VOLCANIC, true, false, chalk, chalk && q > 2, false);
        }

        /** The nearest spring within so many metres that is at least so warm (degC) and strong (l/s), or null. */
        Spring nearest(double x, double z, double most, double tempC, double litres) {
            if (!(most >= 0)) return null;
            long cj = (long) Math.floor(x / SQUARE_M), ci = (long) Math.floor(z / SQUARE_M), rings = (long) Math.ceil(most / SQUARE_M);
            Spring best = null;
            double d2 = most * most;
            List<Spring> some = new ArrayList<>();
            for (long r = 0; r <= rings; r++) {
                // whatever lies in ring r is at least r - 1 squares away
                if (r > 1 && best != null && (r - 1) * SQUARE_M * ((r - 1) * SQUARE_M) > d2) break;
                for (long i = -r; i <= r; i++)
                    for (long j = -r; j <= r; j += Math.abs(i) == r ? 1 : 2 * r) {
                        some.clear();
                        square(cj + j, ci + i, some);
                        for (Spring s : some) {
                            if (s.tempC < tempC || s.litresPerSecond < litres) continue;
                            double dx = s.x - x, dz = s.z - z, d = dx * dx + dz * dz;
                            if (d < d2 || d == d2 && (best == null || s.id < best.id)) {
                                d2 = d;
                                best = s;
                            }
                        }
                    }
            }
            return best;
        }
    }

    /** Warmth (degC) of q l/s from z km down through rock that warms by g degC per km, where the year's mean is {@code year}. */
    static double warmth(double z, double g, double q, double year) {
        double loss = 1.4 * z / 3 / q, up = g * z * -Math.expm1(-loss) / loss, gives = 16e6 / (4186 * q);
        return Math.min(98, year + up * gives / (up + gives));
    }

    // ---- the world being played

    private static volatile Object[] current;

    static {
        WorldCaches.also(SpringField.class, "current", () -> current = null);
    }

    /** The nearest spring to a place (world metres) within so many metres, or null. Never waits for the terrain model. */
    public static Spring nearest(double x, double z, double maxMetres) {
        return world().nearest(x, z, maxMetres, Double.NEGATIVE_INFINITY, 0);
    }

    /** The nearest one that fills a bath: at least 30 degC and 1 l/s. */
    public static Spring nearestForBath(double x, double z, double maxMetres) {
        return world().nearest(x, z, maxMetres, 30, 1);
    }

    private static World world() {
        PlanetMap pm = LocalTerrainProvider.planetMap();
        long seed = LocalTerrainProvider.getSeed();
        int number = WorldCaches.number();
        Object[] c = current;
        if (c != null && c[0] == pm && (long) c[1] == seed) return (World) c[2];
        World w = pm == null ? endless(seed) : planet(pm, seed, Volcanism.field());
        if (WorldCaches.open(number)) current = new Object[]{pm, seed, w};
        return w;
    }

    // ---- planets

    /** @param v the planet's volcanoes, which take seconds to work out and are there already */
    static World planet(PlanetMap pm, long seed, Volcanism.Field v) {
        List<double[]> fields = null;
        if (v instanceof Volcanism.PlanetField p) {
            fields = new ArrayList<>();
            for (double[] f : p.fields()) fields.add(new double[]{f[0], f[1], f[3] == Volcanism.K_RIFT || f[3] == Volcanism.K_HOT ? 1 : 0});
        }
        Ground g = new Ground() {
            @Override
            public double year(double mx, double mz) {
                double c = mx / SQUARE_M, r = mz / SQUARE_M;
                return PlanetMap.bilinear(pm.yT, c, r) - 6.5 * Math.max(0, pm.trueElevation(c, r)) / 1000;
            }

            @Override
            public boolean land(double mx, double mz) {
                return pm.trueElevation(mx / SQUARE_M, mz / SQUARE_M) > 0;
            }

            @Override
            public BiomeClassifier.Province rock(double mx, double mz) {
                return BiomeClassifier.basementProvince(mx, mz);
            }
        };
        return new World(seed, true, PlateLines.of(pm), g, fields);
    }

    /** The plates' active edges and rifts, on the planet's grid of 30.7 km. */
    static final class PlateLines implements Lines {
        private final float[] edge;      // x, y, z of the edges' cells, one after the other
        private final TectonicRelief.Grids g;

        private PlateLines(float[] edge, TectonicRelief.Grids g) {
            this.edge = edge;
            this.g = g;
        }

        /** Null for a planet without plates. */
        static PlateLines of(PlanetMap pm) {
            PlanetMap.Tectonics t = pm.tectonics();
            TectonicRelief.Grids g = pm.tectonicGrids();
            if (t == null || g == null) return null;
            int n = 0;
            for (byte b : t.boundary()) if (b != 0) n++;
            float[] e = new float[3 * n];
            n = 0;
            for (int k = 0; k < t.boundary().length; k++) {
                if (t.boundary()[k] == 0) continue;
                double[] u = at(k % t.gw() * PlanetMap.G, PlanetMap.GR0 + (double) (k / t.gw()) * PlanetMap.G);
                for (double q : u) e[n++] = (float) q;
            }
            return new PlateLines(e, g);
        }

        private static double[] at(double col, double row) {
            double lon = 2 * Math.PI * col / PlanetMap.NC, lat = -Math.PI / 2 * Math.max(-1, Math.min(1, row / PlanetMap.ZP));
            return new double[]{Math.cos(lat) * Math.cos(lon), Math.cos(lat) * Math.sin(lon), Math.sin(lat)};
        }

        private double riftKm(double c, double r) {
            return PlanetMap.bilinear(g.riftG, c, r) > 0 ? PlanetMap.bilinear(g.riftD, c, r) : Double.MAX_VALUE;
        }

        /** Distance (km) to the nearest active edge or continental rift. */
        double km(double mx, double mz) {
            double c = mx / SQUARE_M, r = mz / SQUARE_M, near = 4;
            double[] u = at(c, r);
            for (int k = 0; k < edge.length; k += 3) {
                double dx = edge[k] - u[0], dy = edge[k + 1] - u[1], dz = edge[k + 2] - u[2];
                near = Math.min(near, dx * dx + dy * dy + dz * dz);
            }
            return Math.min(2 * Math.asin(Math.min(1, Math.sqrt(near) / 2)) * PlanetPeninsulas.R_KM, riftKm(c, r));
        }

        @Override
        public double deep(double mx, double mz) {
            double c = mx / SQUARE_M, r = mz / SQUARE_M;
            double old = Math.max(0, Math.min(1, Math.max(PlanetMap.bilinear(g.vr, c, r), PlanetMap.bilinear(g.vry, c, r))));
            return ACTIVE * Math.exp(-km(mx, mz) / REACH_KM) + OLD * old;
        }

        @Override
        public boolean rift(double mx, double mz) {
            return riftKm(mx / SQUARE_M, mz / SQUARE_M) < 150;
        }
    }

    // ---- endless worlds

    static World endless(long seed) {
        Ground g = new Ground() {
            @Override
            public double year(double mx, double mz) {
                return UNKNOWN_YEAR;
            }

            @Override
            public boolean land(double mx, double mz) {
                return true;
            }

            @Override
            public BiomeClassifier.Province rock(double mx, double mz) {
                return BiomeClassifier.basementProvince(mx, mz);
            }
        };
        return new World(seed, false, ENDLESS, g, null);
    }

    /** The young arcs and rifts of {@link Volcanism}'s endless world. */
    private static final Lines ENDLESS = new Lines() {
        @Override
        public double deep(double mx, double mz) {
            return Volcanism.endlessLine(mx / 1000, mz / 1000, STRIP_KM, false) ? STRIP : OLD_BELT * Volcanism.endlessOldBelt(mx / 1000, mz / 1000);
        }

        @Override
        public boolean rift(double mx, double mz) {
            return Volcanism.endlessLine(mx / 1000, mz / 1000, 150, true);
        }
    };

    // ---- lots

    private static long mix(long z) {
        z = (z ^ z >>> 30) * 0xBF58476D1CE4E5B9L;
        z = (z ^ z >>> 27) * 0x94D049BB133111EBL;
        return z ^ z >>> 31;
    }

    private static long mix(long seed, long a, long b) {
        return mix(mix(mix(seed + 0x9E3779B97F4A7C15L) + a * 0x9E3779B97F4A7C15L) + b * 0xD1B54A32D192ED03L);
    }

    private static double unit(long h, int k) {
        return (mix(h + k * 0x9E3779B97F4A7C15L) >>> 11) * 0x1p-53;
    }

    private static double gauss(long h, int k) {
        return Math.sqrt(-2 * Math.log(1 - unit(h, k))) * Math.cos(2 * Math.PI * unit(h, k + 100));
    }
}
