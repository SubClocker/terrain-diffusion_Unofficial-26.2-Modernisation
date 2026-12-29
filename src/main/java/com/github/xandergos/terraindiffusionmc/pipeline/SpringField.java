package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.WorldSprings;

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
        Spring at(double x) {
            return x == this.x ? this : new Spring(id, x, z, level, tempC, litresPerSecond, kind, sulphur, iron, calcareous, travertine, placed);
        }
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

        /** Direction (radians from +x to +z) the faults run in there. */
        double strike(double mx, double mz);
    }

    /** What is known of the ground before the terrain model has made it. */
    interface Ground {
        /** Mean warmth of the year (degC) at the ground. */
        double year(double mx, double mz);

        /** The same reckoned down to the sea's height, NaN where nobody knows it without the terrain model. */
        double yearAtSea(double mx, double mz);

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
        final double times;
        final boolean planet;
        final Lines lines;
        final Ground ground;
        /** Geothermal fields {x, z (m), whether CO2-rich} by square; endless worlds ask {@link Volcanism}. */
        private final Map<Long, List<double[]>> fields;
        /** Endless worlds: {@link Volcanism#endlessOrigin}. */
        private final double[] origin;

        /**
         * @param times  how many times Earth's springs, beside those of geothermal fields
         * @param fields those of a planet, null in endless worlds
         */
        World(long seed, double times, boolean planet, Lines lines, Ground ground, List<double[]> fields, double[] origin) {
            this.seed = seed;
            this.times = times;
            this.planet = planet;
            this.lines = lines;
            this.ground = ground;
            this.origin = origin;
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

        /** The spring with the height and warmth of the column it comes up in. */
        Spring placed(Spring s, double x, double z, int height, double squareSea) {
            float t = s.tempC;
            if (s.kind != Kind.VOLCANIC) {
                double sea = ground.yearAtSea(x, z);
                if (Double.isNaN(sea)) sea = squareSea;
                t = (float) warmth(depth(s.id), s.kind == Kind.BASIN ? COLD : lines.rift(x, z) ? RIFT : FAULT, s.litresPerSecond, Math.max(0, sea - 6.5 * height / 1000));
            }
            return new Spring(s.id, x, z, height, t, s.litresPerSecond, s.kind, s.sulphur, s.iron, s.calcareous, s.calcareous && t > 30 && s.litresPerSecond > 2, true);
        }

        /** The springs of a square, kept: chunks ask for the same few over and over. */
        List<Spring> springs(long cj, long ci) {
            long k = ci << 32 ^ cj & 0xFFFFFFFFL;
            synchronized (known) {
                List<Spring> l = known.get(k);
                if (l != null) return l;
            }
            List<Spring> l = new ArrayList<>(1);
            square(cj, ci, l);
            l = List.copyOf(l);
            synchronized (known) {
                known.put(k, l);
            }
            return l;
        }

        private final Map<Long, List<Spring>> known = new java.util.LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, List<Spring>> e) {
                return size() > 256;
            }
        };

        /** Direction of the fault a spring of deep water comes up along: that of the lines there, turned by up to 20 degrees. */
        double trace(Spring s) {
            return s.kind != Kind.DEEP ? 0 : lines.strike(s.x, s.z) + Math.toRadians(40 * unit(s.id, 12) - 20);
        }

        /** Adds the springs of the square in column cj and row ci: of its geothermal fields, and one more at most. */
        void square(long cj, long ci, List<Spring> out) {
            if (planet && (ci < -PlanetMap.ZP || ci >= PlanetMap.ZP)) return;
            long own = planet ? Math.floorMod(cj, (long) PlanetMap.NC) : cj;
            double round = (cj - own) * SQUARE_M;     // from the planet's first round to the asker's
            List<double[]> f = fields != null ? fields.getOrDefault(key(cj, ci), List.of()) : Volcanism.endlessFields(own, ci, SQUARE_M, origin);
            int n = 0;
            for (double[] q : f) if (ground.land(q[0], q[1])) out.add(volcanic(mix(mix(seed ^ 0x5F81A60L, own, ci), ++n, 1), q, round));

            long h = mix(seed ^ 0x5F81A61L, own, ci);
            double x = (own + 0.1 + 0.8 * unit(h, 1)) * SQUARE_M, z = (ci + 0.1 + 0.8 * unit(h, 2)) * SQUARE_M;
            double km2 = SQUARE_M * SQUARE_M / 1e6 * (planet ? Math.cos(Math.PI / 2 * Math.min(1, Math.abs(z) / SQUARE_M / PlanetMap.ZP)) : 1);
            double lot = unit(h, 3) * 1000 / km2 / times;
            if (lot >= MOST || !ground.land(x, z)) return;
            BiomeClassifier.Province rock = ground.rock(x, z);
            boolean lime = rock == BiomeClassifier.Province.LIMESTONE;
            double deep = lines == null ? 0 : lines.deep(x, z), basin = (lines == null ? MEAN : QUIET) * (lime ? LIME : ELSE);
            if (lot >= deep + basin) return;
            boolean fault = lot < deep, rift = fault && lines.rift(x, z);
            double q = !fault && lime ? 10 * Math.pow(10, unit(h, 4)) : 6 * Math.exp(1.98 * gauss(h, 4));
            double depth = depth(h);
            float t = (float) warmth(depth, rift ? RIFT : fault ? FAULT : COLD, q, Math.max(0, ground.year(x, z)));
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

    /** How much warmer the rock gets with every km down: in quiet land, along faults, in rifts. */
    private static final double COLD = 20, FAULT = 30, RIFT = 45;

    private static double depth(long h) {
        return Math.min(6, 35.0 / 30 * Math.exp(0.6 * gauss(h, 6)));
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
        WorldCaches.also(SpringField.class, "asked", () -> asked = null);
    }

    /** The nearest spring to a place (world metres) within so many metres, or null. Never waits for the terrain model, but see {@link #ready}. */
    public static Spring nearest(double x, double z, double maxMetres) {
        if (!WorldSprings.on()) return null;
        return world().nearest(x, z, maxMetres, Double.NEGATIVE_INFINITY, 0);
    }

    /** The nearest one that fills a bath: at least 30 degC and 1 l/s. */
    public static Spring nearestForBath(double x, double z, double maxMetres) {
        if (!WorldSprings.on()) return null;
        return world().nearest(x, z, maxMetres, 30, 1);
    }

    /**
     * The spring where it comes up on the finished ground, with the height and warmth it has there; null when nothing in its
     * square fits, and there is none then. Waits for the terrain: never on the server's thread. The answer is kept.
     */
    public static Spring place(Spring s) throws Exception {
        if (s == null || s.placed) return s;
        HotSprings.Found f = HotSprings.find(s);
        return f == null ? null : f.spring().at(f.spring().x + HotSprings.round(s));
    }

    private static volatile Thread asked;

    /**
     * Whether a question is answered at once. Otherwise what it needs is begun aside: on a planet its volcanoes, which take
     * seconds and are only there when ground has been made since the world was opened. For whoever may not wait.
     */
    public static boolean ready() {
        Object[] c = current;
        if (c != null && c[0] == LocalTerrainProvider.planetMap() && (long) c[1] == LocalTerrainProvider.getSeed()) return true;
        Thread t = asked;
        if (t == null || !t.isAlive()) {
            asked = t = new Thread(SpringField::world, "terrain-diffusion-hot-springs");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        }
        return false;
    }

    static World world() {
        PlanetMap pm = LocalTerrainProvider.planetMap();
        long seed = LocalTerrainProvider.getSeed();
        int number = WorldCaches.number();
        Object[] c = current;
        if (c != null && c[0] == pm && (long) c[1] == seed) return (World) c[2];
        double times = WorldSprings.times();
        World w = pm == null ? endless(seed, times) : planet(pm, seed, times, Volcanism.field());
        if (WorldCaches.open(number)) current = new Object[]{pm, seed, w};
        return w;
    }

    // ---- planets

    /** @param v the planet's volcanoes, which take seconds to work out and are there already */
    static World planet(PlanetMap pm, long seed, double times, Volcanism.Field v) {
        List<double[]> fields = null;
        if (v instanceof Volcanism.PlanetField p) {
            fields = new ArrayList<>();
            for (double[] f : p.fields()) fields.add(new double[]{f[0], f[1], f[3] == Volcanism.K_RIFT || f[3] == Volcanism.K_HOT ? 1 : 0});
        }
        Ground g = new Ground() {
            @Override
            public double year(double mx, double mz) {
                return yearAtSea(mx, mz) - 6.5 * Math.max(0, pm.trueElevation(mx / SQUARE_M, mz / SQUARE_M)) / 1000;
            }

            @Override
            public double yearAtSea(double mx, double mz) {
                return PlanetMap.bilinear(pm.yT, mx / SQUARE_M, mz / SQUARE_M);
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
        return new World(seed, times, true, PlateLines.of(pm), g, fields, null);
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

        /** The nearest cell of an edge (its first number), or -1. */
        private int nearest(double[] u) {
            int best = -1;
            double near = 5;
            for (int k = 0; k < edge.length; k += 3) {
                double dx = edge[k] - u[0], dy = edge[k + 1] - u[1], dz = edge[k + 2] - u[2], d = dx * dx + dy * dy + dz * dz;
                if (d < near) {
                    near = d;
                    best = k;
                }
            }
            return best;
        }

        private double edgeKm(double[] u, int k) {
            return k < 0 ? Double.MAX_VALUE : 2 * Math.asin(Math.min(1, Math.sqrt(sq(edge[k] - u[0]) + sq(edge[k + 1] - u[1]) + sq(edge[k + 2] - u[2])) / 2)) * PlanetPeninsulas.R_KM;
        }

        private static double sq(double x) {
            return x * x;
        }

        /** Distance (km) to the nearest active edge or continental rift. */
        double km(double mx, double mz) {
            double[] u = at(mx / SQUARE_M, mz / SQUARE_M);
            return Math.min(edgeKm(u, nearest(u)), riftKm(mx / SQUARE_M, mz / SQUARE_M));
        }

        @Override
        public double strike(double mx, double mz) {
            double c = mx / SQUARE_M, r = mz / SQUARE_M, east, south;
            double[] u = at(c, r);
            int k = nearest(u);
            if (riftKm(c, r) <= edgeKm(u, k)) {
                // down the distance from the rift: square to it
                east = PlanetMap.bilinear(g.riftD, c + PlanetMap.G, r) - PlanetMap.bilinear(g.riftD, c - PlanetMap.G, r);
                south = PlanetMap.bilinear(g.riftD, c, r + PlanetMap.G) - PlanetMap.bilinear(g.riftD, c, r - PlanetMap.G);
            } else {
                double lon = 2 * Math.PI * c / PlanetMap.NC, flat = Math.hypot(u[0], u[1]);
                double dx = edge[k] - u[0], dy = edge[k + 1] - u[1], dz = edge[k + 2] - u[2];
                east = dy * Math.cos(lon) - dx * Math.sin(lon);
                south = u[2] * (dx * Math.cos(lon) + dy * Math.sin(lon)) - flat * dz;
            }
            return Math.atan2(south, east) + Math.PI / 2;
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

    static World endless(long seed, double times) {
        Ground g = new Ground() {
            @Override
            public double year(double mx, double mz) {
                return UNKNOWN_YEAR;
            }

            @Override
            public double yearAtSea(double mx, double mz) {
                return Double.NaN;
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
        double[] origin = Volcanism.endlessOrigin(seed);
        return new World(seed, times, false, endlessLines(origin), g, null, origin);
    }

    /** The young arcs and rifts of {@link Volcanism}'s endless field, seen from the origin (km) of a world. */
    private static Lines endlessLines(double[] origin) {
        double x0 = origin[0], z0 = origin[1];
        return new Lines() {
            @Override
            public double deep(double mx, double mz) {
                double x = mx / 1000 + x0, z = mz / 1000 + z0;
                return Volcanism.endlessLine(x, z, STRIP_KM, false) ? STRIP : OLD_BELT * Volcanism.endlessOldBelt(x, z);
            }

            @Override
            public boolean rift(double mx, double mz) {
                return Volcanism.endlessLine(mx / 1000 + x0, mz / 1000 + z0, 150, true);
            }

            @Override
            public double strike(double mx, double mz) {
                return Volcanism.endlessStrike(mx / 1000 + x0, mz / 1000 + z0);
            }
        };
    }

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
