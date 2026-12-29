package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldRock;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Where a world's volcanoes are and what they do to the ground: one field, a pure function of the world and the
 * position, that the volcanic rock province, the geothermal, lava and basalt biomes, black sand, soils, strata and
 * farming all read ({@link BiomeClassifier#province}, {@link BiomeClassifier#volcanicIntensity}).
 *
 * <p><b>Young centres.</b> Points where volcanism is recent (Holocene to about 1-2 Myr), each with a kind:
 * <ul>
 *   <li><b>Arc</b>: subduction-zone stratovolcanoes. About three quarters of the Holocene volcanoes stand on
 *   subduction zones (Smithsonian GVP, Volcanoes of the World; Siebert, Simkin and Kimberly 2010), on a volcanic
 *   front above the slab where it is about 100 km deep (England, Engdahl and Thatcher 2004; Syracuse and Abers 2006:
 *   72-173 km), 100-250 km from the trench, none over a flat slab (Gutscher et al. 2000), 50-70 km apart in clusters
 *   with gaps (de Bremaeker, Huchon and Le Pichon 1984). On planets these are the arc volcanoes
 *   {@link PlanetLandforms} draws, placed by exactly that rule with the plates ({@link PlanetTectonics}'s arc line)
 *   or on the seaward flank of the active-margin cordilleras without them, and the island-arc volcanoes of
 *   {@link PlanetSeaFloor}.</li>
 *   <li><b>Rift</b>: axial volcanoes of continental rifts, in magmatic segments 40-60 km long (Ebinger and Casey
 *   2001; Kenya rift: Suswa, Longonot, Olkaria, Eburru, Menengai 20-50 km apart). On planets: along the plates'
 *   continental rifts, or {@link PlanetOrogeny}'s rift chains without plates; about two segments in three volcanic
 *   (the Western branch of the East African Rift is volcanic in four provinces only).</li>
 *   <li><b>Hotspot</b>: the hotspot giants of {@link PlanetLandforms} (Kilimanjaro; with the plates the strato-shield
 *   in the middle of each continental plume's field), the vents of the plume's volcanic field (Eifel, Chaîne des
 *   Puys: fields 45-160 km across), and the young end of the ocean-island chains ({@link PlanetSeaFloor}: volcanoes
 *   less than 2 Myr old; Hawaii's active shields are under 1 Myr).</li>
 * </ul>
 * <b>Old volcanic ground</b>: flood basalts (with the plates {@link PlanetTectonics}' traps, 15-60 Myr old, 0.2-1 M
 * km2: Deccan 0.5 M km2 now, Columbia River 0.21 M km2; without plates three in five continental rifts have one at its
 * end, as the Ethiopian traps at the Afar end of the East African Rift), the extinct parts of the volcanic arcs
 * (the arc belt of {@link PlanetTectonics}), older ocean islands and the specks of land far out at sea, which are
 * volcanic islands ({@link PlanetOrogeny}). Volcanic rocks cover about 6 % of Earth's land (GLiM: Hartmann and
 * Moosdorf 2012).
 *
 * <p><b>Geothermal fields</b> are discrete, small: in the Taupō Volcanic Zone 23 high-temperature fields, about
 * 12 km2 each (5-35 km2) and about 15 km apart, discharge the zone's 4,200 MW (Bibby et al. 1995); they stand on
 * the volcanic centres' flanks and in calderas and valleys within 5-20 km of them (Taupō, Kamchatka's Valley of
 * Geysers, Yellowstone's caldera), and densest along rift axes (Iceland, Olkaria and Menengai in Kenya; the
 * convective, magmatic play types of Moeck 2014). Each young centre gets a draw of fields (arcs about one,
 * rift centres and hotspot giants more, field vents few), each a lobed patch of lognormal area (median 12 km2)
 * 0.1-0.9 of the centre's reach away. Below a field, where its water drains carbonate ground (Pamukkale, Mammoth
 * Hot Springs) or is CO2-rich (rifts, plume fields: the Eifel's and Massif Central's travertines), it lays down a
 * travertine apron about 1.2 km wide (Pamukkale's terraces: 2.7 x 0.5 km).
 *
 * <p><b>Endless worlds</b> have no plates and no placed volcanoes, so their volcanism is still noise, but
 * structured as the real kinds are: long, segmented arc belts (the zero lines of a low noise, 1,100 km, gated into
 * volcanic zones with gaps), with young centres strung along their axis; narrower rift lines; isolated hotspots with
 * a field of vents; rare flood basalt provinces; and old, extinct arc belts. Areas follow Earth's shares.
 *
 * <p>Everything is read at world metres (planets: any position; it is folded to the planet's canonical one). The
 * planet's sets are built once per world (well under a second) on {@link PlanetMap}'s grid; the endless world's
 * lattice cells are made on demand and kept in a small cache.
 */
public final class Volcanism {
    private Volcanism() {
    }

    public enum Kind { NONE, ARC, RIFT, HOTSPOT, FLOOD_BASALT, OLD }

    private static final Kind[] KINDS = Kind.values();
    public static final byte K_NONE = 0, K_ARC = 1, K_RIFT = 2, K_HOT = 3, K_FLOOD = 4, K_OLD = 5;

    /** Distance (km) reported where no young centre is near. */
    public static final float FAR_KM = 2000f;
    /** Width (km) of a geothermal field's travertine apron. */
    static final double APRON_KM = 1.2;
    /** Radius (km) of the volcanic rock round an arc volcano: arcs' volcanic cover is 80-150 km wide. */
    static final double ARC_ROCK_KM = 58;
    /** Median area (km2) of a geothermal field (Taupō: Bibby et al. 1995). */
    static final double FIELD_KM2 = 12;

    /** What the field says at a place. */
    public static final class Sample {
        /** Recent volcanism, 0 (none) .. 1 (at a young centre). */
        public float young;
        /** Distance (km) to the nearest young centre ({@link #FAR_KM} where none is near). */
        public float distKm;
        /** Volcanic bedrock, 0..1 (with its contacts wandering): the volcanic province above 0.5. */
        public float rock;
        /** Inside a geothermal field: 0 at its edge .. 1 at its middle; 0 outside. */
        public float geo;
        /** In a geothermal field's travertine apron: 1 at the field's edge .. 0 at the apron's foot; 0 elsewhere. */
        public float apron;
        /** Whether the nearest field's water is CO2-rich (rifts, hotspots and plume fields). */
        public boolean co2;
        /** Kind of the strongest young centre, else of the volcanic rock, else NONE. */
        public Kind kind = Kind.NONE;
        /** A number of that strongest young centre, its own and the same all over its reach; 0 without one. */
        public long centre;
    }

    // =========================================================================
    // Entry points
    // =========================================================================

    /** Samples the current world's field at world metres. */
    public static void sample(double mx, double mz, Sample s) {
        field().sample(mx, mz, s);
    }

    /** Volcanic bedrock (0..1, the province is volcanic above 0.5) at world metres. */
    public static float rock(double mx, double mz) {
        return field().rock(mx, mz);
    }

    /** Whether there is surely no volcanic bedrock (0.2 at most) in the square of ground {@code half} metres each way of a place. */
    static boolean none(double mx, double mz, double half) {
        return field().none(mx, mz, half);
    }

    /** Recent volcanism (0..1) at world metres. */
    public static float young(double mx, double mz) {
        Sample s = TL.get();
        field().sample(mx, mz, s);
        return s.young;
    }

    /** The number of a centre at such a place (km); to a tenth, for the last bit of a place may differ from one processor to another. */
    private static long number(double a, double b) {
        long h = Math.round(a * 10) * 0x9E3779B97F4A7C15L ^ Math.round(b * 10);
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return (h ^ h >>> 31) | 1;
    }

    private static final ThreadLocal<Sample> TL = ThreadLocal.withInitial(Sample::new);

    /** A world's field. */
    public interface Field {
        void sample(double mx, double mz, Sample s);

        float rock(double mx, double mz);

        /** See {@link Volcanism#none}; false where it is not known. */
        default boolean none(double mx, double mz, double half) {
            return false;
        }

        /** Young centres for maps and tests: {kind, x, z (world metres, canonical on planets), reach km}. */
        default List<double[]> centres() {
            return List.of();
        }
    }

    private static volatile Object[] planetCache;

    static {
        WorldCaches.also(Volcanism.class, "planetCache", () -> planetCache = null);
        WorldCaches.also(Volcanism.class, "moved", () -> moved = null);
    }

    /** The current world's field: its planet's, or the endless one. */
    public static Field field() {
        PlanetMap pm = LocalTerrainProvider.planetMap();
        return pm == null ? endless() : field(pm);
    }

    /** That of a planet; the last one asked for is kept. */
    public static Field field(PlanetMap pm) {
        Object[] c = planetCache;
        if (c != null && c[0] == pm) return (Field) c[1];
        synchronized (Volcanism.class) {
            c = planetCache;
            if (c != null && c[0] == pm) return (Field) c[1];
            planetCache = null;   // (the last planet is let go before this one's field is built, not after)
            Field f = forPlanet(pm);
            planetCache = new Object[]{pm, f};
            return f;
        }
    }

    /** The field of a planet (built now; callers keep it). */
    public static Field forPlanet(PlanetMap pm) {
        if (pm.orogeny == null) return new Folded(ENDLESS);
        return new PlanetField(pm);
    }

    /**
     * The field of the endless world that is open. In worlds whose rock follows from a history ({@link WorldRock}) the seed
     * moves it; in all made before it lies the same, with a volcano 18 km from the origin.
     */
    public static Field endless() {
        if (!WorldRock.history()) return ENDLESS;
        long seed = LocalTerrainProvider.getSeed();
        Moved m = moved;
        if (m == null || m.seed != seed) moved = m = new Moved(seed);
        return m;
    }

    /** The field of the endless world of a seed whose rock follows from a history. */
    public static Field endless(long seed) {
        return new Moved(seed);
    }

    /** The last one asked for; it says which seed it is of. */
    private static volatile Moved moved;

    // =========================================================================
    // Shared pieces
    // =========================================================================

    private static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    private static FastNoiseLite noise(int seed, int oct) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        n.SetFractalType(oct > 1 ? FastNoiseLite.FractalType.FBm : FastNoiseLite.FractalType.None);
        n.SetFractalOctaves(oct);
        return n;
    }

    /** Contacts of the volcanic rock (6 km and 1.5 km), lobes of a field's edge (1.2 km), lobes of a disc (25 km). */
    private static final FastNoiseLite N_CONTACT = noise(0x5E1C01, 2), N_FIELD = noise(0x5E1C02, 2),
            N_LOBE = noise(0x5E1C03, 2), N_TRAV = noise(0x5E1C04, 2);

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    private static int poisson(SplittableRandom r, double mean) {
        double l = Math.exp(-mean), p = 1;
        int k = 0;
        do {
            k++;
            p *= r.nextDouble();
        } while (p > l && k < 12);
        return k - 1;
    }

    private static double gaussian(SplittableRandom r) {
        return Math.sqrt(-2 * Math.log(1 - r.nextDouble())) * Math.cos(2 * Math.PI * r.nextDouble());
    }

    /** Intensity scale (km), rock radius (km) and mean number of geothermal fields of the centre kinds. */
    private static final double[] FIELDS_ARC = {1.1}, FIELDS_RIFT = {1.4}, FIELDS_GIANT = {1.8}, FIELDS_VENT = {0.35},
            FIELDS_ISLAND = {1.0};

    /** A geothermal field: centre offset (km, from its volcano along a bearing) and radius (km). */
    private static void drawFields(SplittableRandom r, double mean, double reachKm, List<double[]> out) {
        // (a hotspot giant always has one: Yellowstone, Kilimanjaro's fumaroles, Hawaii's Kilauea)
        int n = Math.max(mean >= FIELDS_GIANT[0] ? 1 : 0, poisson(r, mean));
        for (int i = 0; i < n; i++) {
            double area = Math.max(3, Math.min(60, Math.exp(Math.log(FIELD_KM2) + 0.6 * gaussian(r))));
            double rad = Math.sqrt(area / Math.PI);
            double dist = reachKm * (0.1 + 0.8 * Math.pow(r.nextDouble(), 0.7));
            double bearing = 2 * Math.PI * r.nextDouble();
            out.add(new double[]{dist * Math.cos(bearing), dist * Math.sin(bearing), rad});
        }
    }

    /** Edge noise of the volcanic rock's contacts at a 3D position (km). */
    private static float contact(double x, double y, double z) {
        return 0.16f * N_CONTACT.GetNoise((float) (x / 6), (float) (y / 6), (float) (z / 6))
                + 0.08f * N_CONTACT.GetNoise((float) (x / 1.5 + 91.7), (float) (y / 1.5 - 13.3), (float) (z / 1.5 + 47.1));
    }

    /** How far through a geothermal field (radius r km) a place d km from its middle is, with lobed edges. */
    private static void fieldAt(double d, double r, double x, double y, double z, boolean co2, Sample s) {
        if (d > r * 1.4 + APRON_KM) return;
        double lob = 1 + 0.3 * N_FIELD.GetNoise((float) (x / 1.2), (float) (y / 1.2), (float) (z / 1.2));
        double dn = d / (r * lob);
        if (dn < 1) {
            float g = (float) (1 - dn);
            if (g > s.geo) {
                s.geo = g;
                s.co2 = co2;
            }
        } else {
            float a = (float) (1 - (dn - 1) * r / APRON_KM);
            if (a > s.apron) {
                s.apron = a;
                if (s.geo <= 0) s.co2 = co2;
            }
        }
    }

    // =========================================================================
    // Planets
    // =========================================================================

    /** Metres of world per coarse cell. */
    private static final double M_PER_CELL = 30.0 * WorldPlanet.CELL_PX;

    static final class PlanetField implements Field {
        private static final int G = PlanetMap.G, GW = PlanetMap.GW, GH = PlanetMap.GH, GR0 = PlanetMap.GR0, ZP = PlanetMap.ZP;
        private static final double R_KM = PlanetPeninsulas.R_KM, CELL_KM = G * PlanetMap.KM_PER_CELL;
        /** Distance (km) to which the nearest centre is found exactly; beyond, from the grid. */
        private static final double BUCKET_KM = 100;

        private final double[] cosLat = new double[GH];
        /** Areal volcanic rock on the grid (0-1) and its kind. */
        final float[] rockG;
        final byte[] rockK;
        /** Distance (km) on the grid to the nearest young centre. */
        final float[] farG;
        // centres: unit vector, intensity scale (km), rock radius (km), kind, young
        private final double[] cx, cy, cz, cR, cRock;
        private final byte[] cKind;
        private final boolean[] cYoung;
        // geothermal fields: unit vector, radius (km), CO2-rich
        private final double[] fx, fy, fz, fr;
        private final boolean[] fCo2;
        private final byte[] fKind;
        private final int[][] cBucket, fBucket;
        final int youngCount, fieldCount;

        PlanetField(PlanetMap pm) {
            PlanetOrogeny o = pm.orogeny;
            int N = GW * GH;
            for (int g = 0; g < GH; g++)
                cosLat[g] = Math.cos(Math.toRadians(WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G)))));
            SplittableRandom rnd = new SplittableRandom(pm.seed() ^ 0x701CA2157L);
            List<double[]> cs = new ArrayList<>();   // {x, y, z, R, rockR, kind, young, fieldsMean, co2, fieldReach}
            rockG = new float[N];
            rockK = new byte[N];
            byte[] land = pm.gLand;

            // ---- arc volcanoes and hotspot giants: what PlanetLandforms drew
            PlanetLandforms lf = o.landforms;
            if (lf != null)
                for (int i = 0; i < lf.points.size(); i++) {
                    int kind = (int) lf.points.get(i)[0];
                    double r = lf.qr[i];
                    if (kind == PlanetLandforms.P_CONE)
                        cs.add(new double[]{lf.qx[i], lf.qy[i], lf.qz[i], Math.max(18, 1.1 * r), ARC_ROCK_KM, K_ARC, 1, FIELDS_ARC[0], 0, 20});
                    else
                        cs.add(new double[]{lf.qx[i], lf.qy[i], lf.qz[i], r, 1.6 * r, K_HOT, 1, FIELDS_GIANT[0], 1, 0.9 * r});
                }

            TectonicRelief.Grids tg = o.tectGrids;
            if (tg != null) {
                // ---- areal rock: arc belts, plume fields, flood basalts (PlanetTectonics' gVrock)
                for (int k = 0; k < N; k++) {
                    float a = 0.9f * tg.arc[k], v = tg.volc[k], t = tg.trap[k];
                    float m = Math.max(a, Math.max(v, t));
                    if (m <= 0) continue;
                    rockG[k] = m;
                    rockK[k] = t >= m ? K_FLOOD : v >= m ? K_HOT : K_ARC;
                }
                // ---- the plumes' volcanic fields: vents scattered over the field (monogenetic fields)
                for (double[] p : tg.plumes) {
                    double rf = p[6];
                    int n = 3 + (int) Math.round(rf / 30 + 2 * rnd.nextDouble());
                    double[] e = east(p), nn = cross3(p, e);
                    for (int i = 0; i < n; i++) {
                        double rr = 0.75 * rf * Math.sqrt(rnd.nextDouble()), b = 2 * Math.PI * rnd.nextDouble();
                        double[] q = offset(p, e, nn, rr * Math.cos(b), rr * Math.sin(b));
                        cs.add(new double[]{q[0], q[1], q[2], 10, 16, K_HOT, 1, FIELDS_VENT[0], 1, 8});
                    }
                }
                // ---- the arc line between the drawn cones: the arc's smaller volcanoes (the terrain model keeps cones
                // 50 km across and more, so these have no cone of their own), irregular, in volcanic zones with gaps
                FastNoiseLite seg = noise((int) (pm.seed() ^ 0x5E6), 1);
                List<double[]> drawnArc = new ArrayList<>();
                for (double[] c : cs) if (c[5] == K_ARC) drawnArc.add(c);
                List<Integer> cand = new ArrayList<>();
                for (int k = 0; k < N; k++) {
                    if (tg.arc[k] < 0.5 || land[k] == 0) continue;
                    double[] u = gridVec(k);
                    if (seg.GetNoise((float) (u[0] * R_KM / 400), (float) (u[1] * R_KM / 400), (float) (u[2] * R_KM / 400)) < -0.25) continue;
                    cand.add(k);
                }
                for (double[] q : cluster(cand, rnd, tg.arc, 70, 12)) {
                    boolean near = false;
                    for (double[] c : drawnArc) near |= km(q[0], q[1], q[2], c[0], c[1], c[2]) < 45;
                    if (!near && land[PlanetTectonics.cellOf(q)] != 0)
                        cs.add(new double[]{q[0], q[1], q[2], 18, ARC_ROCK_KM, K_ARC, 1, FIELDS_ARC[0], 0, 20});
                }
                // ---- continental rifts: volcanoes in magmatic segments on the rift floor and its flanks (where a young
                // rift has opened to the sea, on its margins: Afar, the Arabian harrats), about two segments in three
                cand.clear();
                for (int k = 0; k < N; k++) {
                    if (tg.riftD[k] > 120 || land[k] == 0 || tg.riftG[k] <= 0) continue;
                    double[] u = gridVec(k);
                    if (seg.GetNoise((float) (u[0] * R_KM / 180 + 31.7), (float) (u[1] * R_KM / 180), (float) (u[2] * R_KM / 180)) < -0.25) continue;
                    cand.add(k);
                }
                for (double[] q : cluster(cand, rnd, tg.riftD, 55, 15))
                    if (land[PlanetTectonics.cellOf(q)] != 0) cs.add(new double[]{q[0], q[1], q[2], 20, 30, K_RIFT, 1, FIELDS_RIFT[0], 1, 15});
            }

            // ---- the sea floor's volcanoes (plates): island arcs, young and old ocean islands
            if (o.sea != null)
                for (double[] v : o.sea.volcanoes) {
                    double lat = Math.toRadians(v[1]), lon = Math.toRadians(v[2]), cl = Math.cos(lat);
                    double x = cl * Math.cos(lon), y = cl * Math.sin(lon), z = Math.sin(lat), r = v[3];
                    int kind = (int) v[0];
                    if (kind == PlanetSeaFloor.V_ARC)
                        cs.add(new double[]{x, y, z, Math.max(12, r), Math.max(20, 1.2 * r), K_ARC, 1, FIELDS_ISLAND[0] * 0.8, 0, 0.7 * r});
                    else if (kind == PlanetSeaFloor.V_ISLAND) {
                        boolean young = v[7] < 2.0;
                        cs.add(new double[]{x, y, z, Math.max(10, 0.8 * r), 1.2 * r + 5, young ? K_HOT : K_OLD, young ? 1 : 0,
                                FIELDS_ISLAND[0], 1, 0.6 * r});
                    }
                }

            // ---- without plates: rift volcanoes along the rift chains, and three in five with a flood basalt at its end
            if (tg == null && o.riftLines != null) {
                FastNoiseLite seg = noise((int) (pm.seed() ^ 0x5E7), 1);
                for (double[][] ch : o.riftLines) {
                    double[] x = ch[0], y = ch[1], z = ch[2];
                    int n = x.length;
                    double carry = 20 * rnd.nextDouble();
                    for (int i = 0; i < n - 1; i++) {
                        double[] a = {x[i], y[i], z[i]}, b = {x[i + 1], y[i + 1], z[i + 1]};
                        double len = R_KM * Math.acos(Math.max(-1, Math.min(1, a[0] * b[0] + a[1] * b[1] + a[2] * b[2])));
                        for (double s = carry; s < len; s += 30 + 30 * rnd.nextDouble()) {
                            double t = s / Math.max(1e-6, len);
                            double[] q = norm(new double[]{a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1]), a[2] + t * (b[2] - a[2])});
                            carry = s;
                            if (seg.GetNoise((float) (q[0] * R_KM / 180), (float) (q[1] * R_KM / 180), (float) (q[2] * R_KM / 180)) < -0.25) continue;
                            double[] e = east(q), nn = cross3(q, e);
                            double[] p = offset(q, e, nn, 8 * gaussian(rnd), 8 * gaussian(rnd));
                            if (land[PlanetTectonics.cellOf(p)] == 0) continue;
                            cs.add(new double[]{p[0], p[1], p[2], 20, 30, K_RIFT, 1, FIELDS_RIFT[0], 1, 15});
                        }
                        carry = Math.max(0, carry - len);
                    }
                    if (rnd.nextDouble() < 0.6) {
                        int end = rnd.nextBoolean() ? 0 : n - 1;
                        double[] q = {x[end], y[end], z[end]};
                        double rad = 250 + 200 * rnd.nextDouble();
                        double off = 100 + 0.6 * rad * rnd.nextDouble();
                        double[] e = east(q), nn = cross3(q, e);
                        double b = 2 * Math.PI * rnd.nextDouble();
                        floodAt(offset(q, e, nn, off * Math.cos(b), off * Math.sin(b)), rad, land);
                    }
                }
            }

            // ---- without plates, plume heads that reached continents away from the rifts too (Siberia, Deccan,
            // Columbia River): one to three more flood basalts per world, inland
            if (tg == null) {
                float[] inland = distanceFrom(land, (byte) 0);
                int extra = 1 + rnd.nextInt(3);
                for (int t = 0; t < 2000 && extra > 0; t++) {
                    int k = rnd.nextInt(N);
                    double lat = Math.toDegrees(Math.asin(gridVec(k)[2]));
                    if (land[k] == 0 || inland[k] < 150 || Math.abs(lat) > 65) continue;
                    double rad = 220 + 230 * rnd.nextDouble();
                    floodAt(gridVec(k), rad, land);
                    extra--;
                }
            }

            // ---- the specks of land far out at sea are volcanic islands (PlanetOrogeny)
            float[] seaD = distanceFrom(land, (byte) 1);
            for (int k = 0; k < N; k++) {
                if (land[k] != 0 || seaD[k] < 150) continue;
                float w = (float) smooth(150, 230, seaD[k]);
                if (w > rockG[k]) {
                    rockG[k] = w;
                    rockK[k] = K_OLD;
                }
            }

            // ---- centres and their geothermal fields
            int nc = cs.size();
            cx = new double[nc];
            cy = new double[nc];
            cz = new double[nc];
            cR = new double[nc];
            cRock = new double[nc];
            cKind = new byte[nc];
            cYoung = new boolean[nc];
            List<double[]> fs = new ArrayList<>();
            List<Boolean> fc = new ArrayList<>();
            List<Byte> fk = new ArrayList<>();
            int ny = 0;
            for (int i = 0; i < nc; i++) {
                double[] c = cs.get(i);
                double[] u = norm(new double[]{c[0], c[1], c[2]});
                cx[i] = u[0];
                cy[i] = u[1];
                cz[i] = u[2];
                cR[i] = c[3];
                cRock[i] = c[4];
                cKind[i] = (byte) c[5];
                cYoung[i] = c[6] > 0;
                if (!cYoung[i]) continue;
                ny++;
                List<double[]> off = new ArrayList<>();
                drawFields(new SplittableRandom(mix(pm.seed() ^ (0x9E37L * (i + 1)))), c[7], c[9], off);
                double[] e = east(u), nn = cross3(u, e);
                for (double[] f : off) {
                    double[] q = offset(u, e, nn, f[0], f[1]);
                    fs.add(new double[]{q[0], q[1], q[2], f[2]});
                    fc.add(c[8] > 0);
                    fk.add((byte) c[5]);
                }
            }
            youngCount = ny;
            int nf = fs.size();
            fieldCount = nf;
            fx = new double[nf];
            fy = new double[nf];
            fz = new double[nf];
            fr = new double[nf];
            fCo2 = new boolean[nf];
            fKind = new byte[nf];
            for (int i = 0; i < nf; i++) {
                double[] f = fs.get(i);
                fx[i] = f[0];
                fy[i] = f[1];
                fz[i] = f[2];
                fr[i] = f[3];
                fCo2[i] = fc.get(i);
                fKind[i] = fk.get(i);
            }
            // ---- buckets: per grid cell the centres and fields that may reach it
            List<List<Integer>> cb = new ArrayList<>(N), fb = new ArrayList<>(N);
            for (int k = 0; k < N; k++) {
                cb.add(null);
                fb.add(null);
            }
            for (int i = 0; i < nc; i++) {
                final int id = i;
                double reach = Math.max(cYoung[i] ? BUCKET_KM : 0, Math.max(2.5 * cR[i], 1.3 * cRock[i]));
                disc(new double[]{cx[i], cy[i], cz[i]}, reach + 0.75 * CELL_KM, (k, d) -> {
                    if (cb.get(k) == null) cb.set(k, new ArrayList<>(2));
                    cb.get(k).add(id);
                });
            }
            for (int i = 0; i < nf; i++) {
                final int id = i;
                disc(new double[]{fx[i], fy[i], fz[i]}, 1.4 * fr[i] + APRON_KM + 0.75 * CELL_KM, (k, d) -> {
                    if (fb.get(k) == null) fb.set(k, new ArrayList<>(1));
                    fb.get(k).add(id);
                });
            }
            cBucket = pack(cb);
            fBucket = pack(fb);
            // ---- the distance to the nearest young centre on the grid (where the buckets end)
            farG = new float[N];
            java.util.Arrays.fill(farG, FAR_KM);
            for (int i = 0; i < nc; i++) {
                if (!cYoung[i]) continue;
                disc(new double[]{cx[i], cy[i], cz[i]}, 900, (k, d) -> {
                    if (d < farG[k]) farG[k] = (float) d;
                });
            }
        }

        /** Volcanoes clustered along the iso-lines of a grid field (PlanetSeaFloor.arcCluster), as unit vectors. */
        private List<double[]> cluster(List<Integer> cand, SplittableRandom rnd, float[] f, double mean, double jit) {
            return PlanetSeaFloor.arcCluster(cand, rnd, this::gridVec, k -> {
                int g = k / GW, c = k % GW;
                double gx = f[g * GW + (c + 1) % GW] - f[g * GW + (c + GW - 1) % GW];
                double gy = g > 0 && g < GH - 1 ? f[k - GW] - f[k + GW] : 0;
                if (!(Math.abs(gx) < 1e6) || !(Math.abs(gy) < 1e6)) return new double[]{0, 0};
                return new double[]{gx / Math.max(0.05, cosLat[g]), gy};
            }, mean, jit);
        }

        /** A flood basalt province of radius rad (km), lobed, on the land round unit vector c. */
        private void floodAt(double[] c, double rad, byte[] land) {
            disc(c, rad * 1.4, (k, d) -> {
                if (land[k] == 0) return;
                double[] u = gridVec(k);
                double lobe = 1 + 0.25 * N_LOBE.GetNoise((float) (u[0] * R_KM / 120), (float) (u[1] * R_KM / 120), (float) (u[2] * R_KM / 120));
                float w = (float) smooth(rad * lobe * 1.1, rad * lobe * 0.8, d);
                if (w > rockG[k]) {
                    rockG[k] = w;
                    rockK[k] = K_FLOOD;
                }
            });
        }

        private static int[][] pack(List<List<Integer>> b) {
            int[][] out = new int[b.size()][];
            for (int k = 0; k < out.length; k++) {
                List<Integer> l = b.get(k);
                if (l == null) continue;
                out[k] = new int[l.size()];
                for (int i = 0; i < out[k].length; i++) out[k][i] = l.get(i);
            }
            return out;
        }

        double[] gridVec(int k) {
            int g = k / GW, c = k % GW;
            double lat = Math.toRadians(WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G))));
            double lon = 2 * Math.PI * c / GW;
            return new double[]{Math.cos(lat) * Math.cos(lon), Math.cos(lat) * Math.sin(lon), Math.sin(lat)};
        }

        interface CellKm {
            void at(int k, double km);
        }

        /** Calls f for each grid cell within km of unit vector p, with its distance (km). */
        void disc(double[] p, double km, CellKm f) {
            int k0 = PlanetTectonics.cellOf(p);
            int g0 = k0 / GW, c0 = k0 % GW;
            int dg = (int) Math.ceil(km / CELL_KM) + 1;
            for (int g = Math.max(0, g0 - dg); g <= Math.min(GH - 1, g0 + dg); g++) {
                int dc = Math.min(GW / 2, (int) Math.ceil(km / (CELL_KM * Math.max(0.02, cosLat[g]))) + 1);
                for (int c = c0 - dc; c <= c0 + dc; c++) {
                    int k = g * GW + Math.floorMod(c, GW);
                    double[] u = gridVec(k);
                    double d = km(p[0], p[1], p[2], u[0], u[1], u[2]);
                    if (d <= km) f.at(k, d);
                }
            }
        }

        /** Distance (km, to about 400) from the cells whose land flag is {@code from}. */
        private float[] distanceFrom(byte[] land, byte from) {
            int N = GW * GH;
            float[] d = new float[N];
            java.util.Arrays.fill(d, Float.MAX_VALUE);
            java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
            for (int k = 0; k < N; k++) if (land[k] == from) {
                d[k] = 0;
                q.add(k);
            }
            // a few sweeps of a chamfer distance (good to a few percent, enough for a 150-230 km ramp)
            while (!q.isEmpty()) {
                int k = q.poll();
                int g = k / GW, c = k % GW;
                for (int dg = -1; dg <= 1; dg++) {
                    int gg = g + dg;
                    if (gg < 0 || gg >= GH) continue;
                    for (int dc = -1; dc <= 1; dc++) {
                        if (dg == 0 && dc == 0) continue;
                        int kk = gg * GW + Math.floorMod(c + dc, GW);
                        double sx = dc * CELL_KM * cosLat[g], sy = dg * CELL_KM;
                        float nd = (float) (d[k] + Math.sqrt(sx * sx + sy * sy));
                        if (nd < d[kk] && nd < 400) {
                            d[kk] = nd;
                            q.add(kk);
                        }
                    }
                }
            }
            return d;
        }

        private static double km(double ax, double ay, double az, double bx, double by, double bz) {
            double dx = ax - bx, dy = ay - by, dz = az - bz;
            double ch = Math.sqrt(dx * dx + dy * dy + dz * dz);
            return 2 * R_KM * Math.asin(Math.min(1, 0.5 * ch));
        }

        private int cellAt(double col, double row) {
            int g = (int) Math.round((Math.max(-ZP, Math.min(ZP, row)) - GR0) / G);
            g = Math.max(0, Math.min(GH - 1, g));
            return g * GW + Math.floorMod((int) Math.round(col / G), GW);
        }

        @Override
        public float rock(double mx, double mz) {
            double[] cr = PlanetMap.canon(mx / M_PER_CELL, mz / M_PER_CELL);
            double[] u = PlanetMap.unitOf(cr[0], cr[1]);
            return rockAt(cr, u, cellAt(cr[0], cr[1]), null);
        }

        /** Rock (with contacts) at canonical (col, row), unit vector u, grid cell k; its kind into s if given. */
        private float rockAt(double[] cr, double[] u, int k, Sample s) {
            float base = PlanetMap.bilinear(rockG, cr[0], cr[1]);
            byte kind = rockK[k];
            int[] b = cBucket[k];
            double px = u[0] * R_KM, py = u[1] * R_KM, pz = u[2] * R_KM;
            if (b != null) {
                double lobe = 1 + 0.2 * N_LOBE.GetNoise((float) (px / 25), (float) (py / 25), (float) (pz / 25));
                for (int i : b) {
                    double rr = cRock[i] * lobe;
                    double d = km(u[0], u[1], u[2], cx[i], cy[i], cz[i]);
                    if (d >= rr) continue;
                    float w = (float) smooth(rr, 0.55 * rr, d);
                    if (w > base) {
                        base = w;
                        kind = cKind[i] == K_HOT || cKind[i] == K_RIFT || cKind[i] == K_ARC ? cKind[i] : K_OLD;
                    }
                }
            }
            if (s != null) s.kind = base > 0.3f ? KINDS[kind] : Kind.NONE;
            if (base <= 0.2f) return base;
            return base + contact(px, py, pz);
        }

        @Override
        public void sample(double mx, double mz, Sample s) {
            double[] cr = PlanetMap.canon(mx / M_PER_CELL, mz / M_PER_CELL);
            double[] u = PlanetMap.unitOf(cr[0], cr[1]);
            int k = cellAt(cr[0], cr[1]);
            s.geo = 0;
            s.apron = 0;
            s.co2 = false;
            s.rock = rockAt(cr, u, k, s);
            float young = 0, dist = Float.MAX_VALUE;
            byte yk = K_NONE;
            int at = -1;
            int[] b = cBucket[k];
            if (b != null)
                for (int i : b) {
                    if (!cYoung[i]) continue;
                    double d = km(u[0], u[1], u[2], cx[i], cy[i], cz[i]);
                    if (d < dist) dist = (float) d;
                    double x = d / cR[i];
                    float w = x < 3 ? (float) Math.exp(-x * x) : 0f;
                    if (w > young) {
                        young = w;
                        yk = cKind[i];
                        at = i;
                    }
                }
            s.centre = at < 0 ? 0 : number(cx[at] * R_KM, cz[at] * R_KM);
            if (dist > BUCKET_KM) dist = Math.min(dist, PlanetMap.bilinear(farG, cr[0], cr[1]));
            s.young = young;
            s.distKm = Math.min(dist, FAR_KM);
            if (young > 0.05f) s.kind = KINDS[yk];
            int[] fb = fBucket[k];
            if (fb != null) {
                double px = u[0] * R_KM, py = u[1] * R_KM, pz = u[2] * R_KM;
                for (int i : fb) fieldAt(km(u[0], u[1], u[2], fx[i], fy[i], fz[i]), fr[i], px, py, pz, fCo2[i], s);
            }
        }

        @Override
        public List<double[]> centres() {
            List<double[]> out = new ArrayList<>();
            for (int i = 0; i < cx.length; i++) {
                if (!cYoung[i]) continue;
                double lat = Math.toDegrees(Math.asin(cz[i])), lon = Math.atan2(cy[i], cx[i]);
                double col = (lon < 0 ? lon + 2 * Math.PI : lon) / (2 * Math.PI) * PlanetMap.NC;
                double row = PlanetMap.rowOf(lat);
                out.add(new double[]{cKind[i], col * M_PER_CELL, row * M_PER_CELL, cR[i]});
            }
            return out;
        }

        /** Geothermal fields for maps and tests: {x, z (world metres, canonical), radius km, kind of its centre}. */
        public List<double[]> fields() {
            List<double[]> out = new ArrayList<>();
            for (int i = 0; i < fx.length; i++) {
                double lat = Math.toDegrees(Math.asin(fz[i])), lon = Math.atan2(fy[i], fx[i]);
                double col = (lon < 0 ? lon + 2 * Math.PI : lon) / (2 * Math.PI) * PlanetMap.NC;
                out.add(new double[]{col * M_PER_CELL, PlanetMap.rowOf(lat) * M_PER_CELL, fr[i], fKind[i]});
            }
            return out;
        }
    }

    // ---- small vector helpers on the unit sphere

    private static double[] norm(double[] v) {
        double l = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        return new double[]{v[0] / l, v[1] / l, v[2] / l};
    }

    private static double[] cross3(double[] a, double[] b) {
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    /** Unit east vector at p (any horizontal vector at a pole). */
    private static double[] east(double[] p) {
        double[] e = {-p[1], p[0], 0};
        double l = Math.hypot(e[0], e[1]);
        return l < 1e-9 ? new double[]{1, 0, 0} : new double[]{e[0] / l, e[1] / l, 0};
    }

    /** The point a km east and b km north (along e and n) of unit vector p. */
    private static double[] offset(double[] p, double[] e, double[] n, double a, double b) {
        double R = PlanetPeninsulas.R_KM;
        return norm(new double[]{p[0] + (a * e[0] + b * n[0]) / R, p[1] + (a * e[1] + b * n[1]) / R, p[2] + (a * e[2] + b * n[2]) / R});
    }

    /** A planet without its relief: the endless field at the canonical position (so it repeats round the planet). */
    private record Folded(Field f) implements Field {
        @Override
        public void sample(double mx, double mz, Sample s) {
            double[] cr = PlanetMap.canon(mx / M_PER_CELL, mz / M_PER_CELL);
            f.sample(cr[0] * M_PER_CELL, cr[1] * M_PER_CELL, s);
        }

        @Override
        public float rock(double mx, double mz) {
            double[] cr = PlanetMap.canon(mx / M_PER_CELL, mz / M_PER_CELL);
            return f.rock(cr[0] * M_PER_CELL, cr[1] * M_PER_CELL);
        }
    }

    // =========================================================================
    // Endless worlds: structured noise
    // =========================================================================

    private static final Endless ENDLESS = new Endless();

    /**
     * The endless field as the world of a seed has it: seen from another place, everything in it together. The noises of
     * {@link Endless} could not take the seed instead: such a noise is 0 at (0, 0) whatever its seed, arcs and rifts lie where
     * it is 0, and so every world would begin on one. What is kept of the field goes by its own places and holds for all seeds.
     */
    static final class Moved implements Field {
        /** Farthest move (cells of the rock lattice each way): 50,331 km. */
        static final int FAR = 1 << 25;
        final long seed;
        /** Place in the field of the world's origin: whole cells of the rock lattice, and km. */
        final int i, j;
        final double x0, z0;

        Moved(long seed) {
            this(seed, cells(mix(seed * 0x9E3779B97F4A7C15L + 0x7A3C)), cells(mix(seed * 0x9E3779B97F4A7C15L + 0x7A3D)));
        }

        Moved(long seed, int i, int j) {
            this.seed = seed;
            this.i = i;
            this.j = j;
            x0 = i * Endless.L_ROCK;
            z0 = j * Endless.L_ROCK;
        }

        private static int cells(long h) {
            return (int) (h >>> 38) - FAR;
        }

        @Override
        public void sample(double mx, double mz, Sample s) {
            double x = mx / 1000, z = mz / 1000;
            ENDLESS.sample(x + x0, z + z0, x, z, s);
        }

        @Override
        public float rock(double mx, double mz) {
            double x = mx / 1000, z = mz / 1000;
            return ENDLESS.rock(x + x0, z + z0, x, z);
        }

        @Override
        public boolean none(double mx, double mz, double half) {
            return ENDLESS.none(mx, mz, half, i, j);
        }
    }

    /** The endless field as the world of a seed has it. */
    static Field endless(long seed) {
        return ENDLESS;
    }

    /**
     * Place (km) in the endless field of the origin of a seed's endless world. Whoever reads the field's parts by themselves (the
     * three methods below) adds it to a place in the world first.
     */
    static double[] endlessOrigin(long seed) {
        return new double[]{0, 0};
    }

    /** Geothermal fields {x, z (m), whether CO2-rich} in the square of column cj and row ci of {@code side} metres of the endless world with this {@link #endlessOrigin}. */
    static List<double[]> endlessFields(long cj, long ci, double side, double[] origin) {
        List<double[]> out = new ArrayList<>(0);
        Endless e = (Endless) ENDLESS;
        double x0 = origin[0] + cj * side / 1000, z0 = origin[1] + ci * side / 1000, s = side / 1000;
        for (int fam = 0; fam <= 2; fam++) {
            double L = fam == 0 ? Endless.L_ARC : fam == 1 ? Endless.L_RIFT : Endless.L_HOT;
            // (as far as a field lies from the lattice cell of its volcano: 20 km, 15 km; a hotspot's 65 km of vents and 41 km of its own)
            double far = fam == 2 ? 75 : 20;
            for (int i = (int) Math.floor((x0 - far) / L); i <= (int) Math.floor((x0 + s + far) / L); i++)
                for (int j = (int) Math.floor((z0 - far) / L); j <= (int) Math.floor((z0 + s + far) / L); j++)
                    for (double[] f : e.cell(fam, i, j).fields) {
                        double x = (f[0] - origin[0]) * 1000, z = (f[1] - origin[1]) * 1000;
                        if (Math.floor(x / side) == cj && Math.floor(z / side) == ci) out.add(new double[]{x, z, f[3]});
                    }
        }
        return out;
    }

    /** Whether a young arc's or rift's line (or only a rift's) runs within so many km of a place of the endless field, on a lattice of 25 km. */
    static boolean endlessLine(double x, double z, double km, boolean riftOnly) {
        int n = (int) Math.ceil(km / 25), i0 = (int) Math.floor(x / 25), j0 = (int) Math.floor(z / 25);
        for (int i = i0 - n; i <= i0 + n; i++)
            for (int j = j0 - n; j <= j0 + n; j++) {
                double px = (i + 0.5) * 25, pz = (j + 0.5) * 25;
                if ((px - x) * (px - x) + (pz - z) * (pz - z) >= km * km) continue;
                if (Endless.gate(Endless.RIFT_G, Endless.RIFT_GATE_L, px, pz) > Endless.RIFT_ON && Endless.lineKm(Endless.RIFT, Endless.RIFT_L, px, pz) < 14) return true;
                if (!riftOnly && Endless.gate(Endless.ARC_G, Endless.ARC_GATE_L, px, pz) > Endless.ARC_YOUNG && Endless.lineKm(Endless.ARC, Endless.ARC_L, px, pz) < 14) return true;
            }
        return false;
    }

    /** Direction (radians from +x to +z) of the nearest arc's or rift's line at a place of the endless field. */
    static double endlessStrike(double x, double z) {
        double a = Endless.lineKm(Endless.ARC, Endless.ARC_L, x, z), r = Endless.lineKm(Endless.RIFT, Endless.RIFT_L, x, z);
        FastNoiseLite f = a < r ? Endless.ARC : Endless.RIFT;
        double l = a < r ? Endless.ARC_L : Endless.RIFT_L, h = 5;
        return Math.atan2(Endless.lineKm(f, l, x, z + h) - Endless.lineKm(f, l, x, z - h), Endless.lineKm(f, l, x + h, z) - Endless.lineKm(f, l, x - h, z)) + Math.PI / 2;
    }

    /** How much of an old, extinct arc belt a place of the endless field is in, 0 to 1. */
    static double endlessOldBelt(double x, double z) {
        double g = Endless.gate(Endless.ARC_G, Endless.ARC_GATE_L, x, z), w = smooth(0.21, 0.27, g) * (1 - smooth(0.39, 0.45, g));
        return w <= 0 ? 0 : w * Math.exp(-Endless.lineKm(Endless.ARC, Endless.ARC_L, x, z) / 60);
    }

    static final class Endless implements Field {
        /** Wavelength (km) of the arc and rift line noises, and of their gates. */
        static final double ARC_L = 1100, ARC_GATE_L = 1800, RIFT_L = 1600, RIFT_GATE_L = 2400;
        /** Gates: young arc zones above ARC_YOUNG, old (extinct) belts between ARC_OLD and ARC_YOUNG; rifts. */
        static final double ARC_YOUNG = 0.42, ARC_OLD = 0.24, RIFT_ON = 0.5;
        /** Lattices (km): arc centres, rift centres, hotspots, flood basalts. */
        static final double L_ARC = 34, L_RIFT = 40, L_HOT = 700, L_FLOOD = 2200;
        /** Rock lattice (km) the province reads (bilinear). */
        static final double L_ROCK = 1.5;

        private static final FastNoiseLite ARC = noise(0x7A3C01, 2), ARC_G = noise(0x7A3C02, 2),
                RIFT = noise(0x7A3C03, 2), RIFT_G = noise(0x7A3C04, 2);

        /** Signed distance proxy (km) to the zero line of a noise: |f| / |grad f|, and the noise's gate. */
        private static double lineKm(FastNoiseLite n, double L, double x, double z) {
            double h = 4;
            float f = n.GetNoise((float) (x / L), (float) (z / L));
            float fx = n.GetNoise((float) ((x + h) / L), (float) (z / L)) - n.GetNoise((float) ((x - h) / L), (float) (z / L));
            float fz = n.GetNoise((float) (x / L), (float) ((z + h) / L)) - n.GetNoise((float) (x / L), (float) ((z - h) / L));
            double g = Math.hypot(fx, fz) / (2 * h);
            return Math.abs(f) / Math.max(1e-7, g);
        }

        private static double gate(FastNoiseLite n, double L, double x, double z) {
            return n.GetNoise((float) (x / L + 17.3), (float) (z / L - 41.9));
        }

        /** A lattice cell's contents: centres {x, z (km), R, rockR, kind, young, co2} and fields {x, z, r, co2}. */
        private record Cell(long key, double[][] centres, double[][] fields) {
        }

        private static final int CACHE = 1 << 15;
        private final Cell[] cache = new Cell[CACHE];
        private final float[] rockCacheV = new float[CACHE];
        private final long[] rockCacheK = new long[CACHE];
        private final Object rockLock = new Object();

        private Cell cell(int fam, int i, int j) {
            long key = ((long) fam << 58) ^ ((long) (i & 0x1FFFFFFF) << 29) ^ (j & 0x1FFFFFFF);
            int slot = (int) (mix(key) & (CACHE - 1));
            Cell c = cache[slot];
            if (c != null && c.key == key) return c;
            c = make(fam, i, j, key);
            cache[slot] = c;
            return c;
        }

        private static final double[][] NONE = new double[0][];

        private Cell make(int fam, int i, int j, long key) {
            long h = mix(key * 0x9E3779B97F4A7C15L + 0x51ED);
            SplittableRandom r = new SplittableRandom(h);
            List<double[]> cs = new ArrayList<>(), fs = new ArrayList<>();
            switch (fam) {
                case 0 -> {   // arc centres: on the axis of a young arc belt
                    double x = (i + 0.1 + 0.8 * r.nextDouble()) * L_ARC, z = (j + 0.1 + 0.8 * r.nextDouble()) * L_ARC;
                    if (r.nextDouble() < 0.85 && gate(ARC_G, ARC_GATE_L, x, z) > ARC_YOUNG && lineKm(ARC, ARC_L, x, z) < 12)
                        cs.add(new double[]{x, z, 18 + 6 * r.nextDouble(), ARC_ROCK_KM, K_ARC, 1, 0, FIELDS_ARC[0], 20});
                }
                case 1 -> {   // rift centres
                    double x = (i + 0.1 + 0.8 * r.nextDouble()) * L_RIFT, z = (j + 0.1 + 0.8 * r.nextDouble()) * L_RIFT;
                    if (r.nextDouble() < 0.75 && gate(RIFT_G, RIFT_GATE_L, x, z) > RIFT_ON && lineKm(RIFT, RIFT_L, x, z) < 10)
                        cs.add(new double[]{x, z, 20, 30, K_RIFT, 1, 1, FIELDS_RIFT[0], 15});
                }
                case 2 -> {   // a hotspot: a giant and a field of vents round it
                    if (r.nextDouble() < 0.3) {
                        double x = (i + 0.15 + 0.7 * r.nextDouble()) * L_HOT, z = (j + 0.15 + 0.7 * r.nextDouble()) * L_HOT;
                        double rad = 26 + 20 * r.nextDouble();
                        cs.add(new double[]{x, z, rad, 1.6 * rad, K_HOT, 1, 1, FIELDS_GIANT[0], 0.9 * rad});
                        int n = 2 + r.nextInt(4);
                        for (int v = 0; v < n; v++) {
                            double d = 25 + 40 * r.nextDouble(), b = 2 * Math.PI * r.nextDouble();
                            cs.add(new double[]{x + d * Math.cos(b), z + d * Math.sin(b), 10, 16, K_HOT, 1, 1, FIELDS_VENT[0], 8});
                        }
                    }
                }
                default -> {  // a flood basalt province (old: no young centre)
                    if (r.nextDouble() < 0.2) {
                        double x = (i + 0.2 + 0.6 * r.nextDouble()) * L_FLOOD, z = (j + 0.2 + 0.6 * r.nextDouble()) * L_FLOOD;
                        cs.add(new double[]{x, z, 0, 250 + 230 * r.nextDouble(), K_FLOOD, 0, 0, 0, 0});
                    }
                }
            }
            for (double[] c : cs) {
                if (c[5] == 0) continue;
                List<double[]> off = new ArrayList<>();
                drawFields(new SplittableRandom(mix(h ^ Double.doubleToLongBits(c[0]))), c[7], c[8], off);
                for (double[] f : off) fs.add(new double[]{c[0] + f[0], c[1] + f[1], f[2], c[6]});
            }
            return new Cell(key, cs.isEmpty() ? NONE : cs.toArray(new double[0][]), fs.isEmpty() ? NONE : fs.toArray(new double[0][]));
        }

        /** Volcanic rock (0..1) and its kind at (x, z) km, without the contacts: belts, rifts, hotspots, flood basalts. */
        private double rockRaw(double x, double z, byte[] kind) {
            double best = 0;
            byte k = K_NONE;
            double ga = gate(ARC_G, ARC_GATE_L, x, z);
            if (ga > ARC_OLD - 0.03) {
                double d = lineKm(ARC, ARC_L, x, z);
                if (d < 50) {
                    double young = smooth(ARC_YOUNG - 0.03, ARC_YOUNG + 0.03, ga);
                    double w = young * smooth(40, 22, d) + (1 - young) * smooth(ARC_OLD - 0.03, ARC_OLD + 0.03, ga) * smooth(30, 16, d);
                    if (w > best) {
                        best = w;
                        k = young > 0.5 ? K_ARC : K_OLD;
                    }
                }
            }
            double gr = gate(RIFT_G, RIFT_GATE_L, x, z);
            if (gr > RIFT_ON - 0.04) {
                double d = lineKm(RIFT, RIFT_L, x, z);
                double w = smooth(RIFT_ON - 0.04, RIFT_ON + 0.02, gr) * smooth(28, 14, d);
                if (w > best) {
                    best = w;
                    k = K_RIFT;
                }
            }
            double lobe = 1 + 0.2 * N_LOBE.GetNoise((float) (x / 25), (float) (z / 25));
            for (int fam = 2; fam <= 3; fam++) {
                double L = fam == 2 ? L_HOT : L_FLOOD;
                int i0 = (int) Math.floor(x / L), j0 = (int) Math.floor(z / L);
                for (int i = i0 - 1; i <= i0 + 1; i++)
                    for (int j = j0 - 1; j <= j0 + 1; j++)
                        for (double[] c : cell(fam, i, j).centres) {
                            double rr = c[3] * (fam == 3 ? 1 + 0.25 * N_LOBE.GetNoise((float) (x / 120 + 5.1), (float) (z / 120 - 3.3)) : lobe);
                            double d = Math.hypot(x - c[0], z - c[1]);
                            if (d >= rr) continue;
                            double w = smooth(rr, 0.55 * rr, d);
                            if (w > best) {
                                best = w;
                                k = (byte) c[4];
                            }
                        }
            }
            if (kind != null) kind[0] = k;
            return best;
        }

        /** The corners of a square of the rock lattice. */
        private record Corners(int i, int j, float a, float b, float c, float d) {
        }

        /** The square asked for last: the next place is mostly in it too. (Two threads may each set it; it is read once a question.) */
        private Corners last;

        private Corners corners(int i, int j) {
            Corners q = last;
            if (q == null || q.i != i || q.j != j) last = q = new Corners(i, j, node(i, j), node(i + 1, j), node(i, j + 1), node(i + 1, j + 1));
            return q;
        }

        /** Rock without contacts, bilinear on the rock lattice (cached). */
        private float rockLattice(double x, double z) {
            double gx = x / L_ROCK, gz = z / L_ROCK;
            int i = (int) Math.floor(gx), j = (int) Math.floor(gz);
            double fx = gx - i, fz = gz - j;
            Corners q = corners(i, j);
            return (float) ((q.a * (1 - fx) + q.b * fx) * (1 - fz) + (q.c * (1 - fx) + q.d * fx) * fz);
        }

        @Override
        public boolean none(double mx, double mz, double half) {
            return none(mx, mz, half, 0, 0);
        }

        /** The same of a world whose origin lies (di, dj) cells of the rock lattice further on. */
        boolean none(double mx, double mz, double half, int di, int dj) {
            // (below 0.2 there is only what lies between the corners)
            int i0 = di + (int) Math.floor((mx - half) / 1000 / L_ROCK - 1e-6), i1 = di + (int) Math.floor((mx + half) / 1000 / L_ROCK + 1e-6);
            int j0 = dj + (int) Math.floor((mz - half) / 1000 / L_ROCK - 1e-6), j1 = dj + (int) Math.floor((mz + half) / 1000 / L_ROCK + 1e-6);
            for (int i = i0; i <= i1; i++) {
                for (int j = j0; j <= j1; j++) {
                    Corners q = corners(i, j);
                    if (Math.max(Math.max(q.a, q.b), Math.max(q.c, q.d)) > 0.19f) return false;
                }
            }
            return true;
        }

        private float node(int i, int j) {
            long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
            int slot = (int) (mix(key ^ 0x6A09E667F3BCC909L) & (CACHE - 1));
            synchronized (rockLock) {
                if (rockCacheK[slot] == key + 1) return rockCacheV[slot];
            }
            float v = (float) rockRaw(i * L_ROCK, j * L_ROCK, null);
            synchronized (rockLock) {
                rockCacheK[slot] = key + 1;
                rockCacheV[slot] = v;
            }
            return v;
        }

        @Override
        public float rock(double mx, double mz) {
            double x = mx / 1000, z = mz / 1000;
            return rock(x, z, x, z);
        }

        /** Rock at a place of the field (km); its contacts wander by the place in the world, (wx, wz): near to it their floats are fine. */
        float rock(double x, double z, double wx, double wz) {
            float base = rockLattice(x, z);
            return base <= 0.2f ? base : base + contact(wx, wz, 0);
        }

        @Override
        public void sample(double mx, double mz, Sample s) {
            double x = mx / 1000, z = mz / 1000;
            sample(x, z, x, z, s);
        }

        /** What lies at a place of the field (km), with the edges of the place (wx, wz) in the world. */
        void sample(double x, double z, double wx, double wz, Sample s) {
            s.geo = 0;
            s.apron = 0;
            s.co2 = false;
            s.rock = rock(x, z, wx, wz);
            byte[] rk = new byte[1];
            if (s.rock > 0.3f) rockRaw(x, z, rk);
            s.kind = s.rock > 0.3f ? KINDS[rk[0]] : Kind.NONE;
            float young = 0, dist = Float.MAX_VALUE;
            byte yk = K_NONE;
            double[] at = null;
            for (int fam = 0; fam <= 2; fam++) {
                double L = fam == 0 ? L_ARC : fam == 1 ? L_RIFT : L_HOT;
                int reach = fam == 2 ? 1 : 3;
                int i0 = (int) Math.floor(x / L), j0 = (int) Math.floor(z / L);
                for (int i = i0 - reach; i <= i0 + reach; i++)
                    for (int j = j0 - reach; j <= j0 + reach; j++) {
                        Cell c = cell(fam, i, j);
                        for (double[] q : c.centres) {
                            double dx = x - q[0], dz = z - q[1], d2 = dx * dx + dz * dz;
                            // (neither the nearest yet nor within three times its reach)
                            if (d2 > 1.000001 * dist * dist && d2 > 9.00001 * q[2] * q[2]) continue;
                            double d = Math.hypot(dx, dz);
                            if (d < dist) dist = (float) d;
                            double u = d / q[2];
                            float w = u < 3 ? (float) Math.exp(-u * u) : 0f;
                            if (w > young) {
                                young = w;
                                yk = (byte) q[4];
                                at = q;
                            }
                        }
                        for (double[] f : c.fields) {
                            double dx = x - f[0], dz = z - f[1], far = f[2] * 1.4 + APRON_KM;
                            if (dx * dx + dz * dz <= 1.000001 * far * far) fieldAt(Math.hypot(dx, dz), f[2], wx, wz, 0, f[3] > 0, s);
                        }
                    }
            }
            s.young = young;
            s.centre = at == null ? 0 : number(at[0], at[1]);
            s.distKm = Math.min(dist, FAR_KM);
            if (young > 0.05f) s.kind = KINDS[yk];
        }
    }
}
