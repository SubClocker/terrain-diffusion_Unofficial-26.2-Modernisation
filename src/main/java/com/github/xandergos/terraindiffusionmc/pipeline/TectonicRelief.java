package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * Structure of a planet world below the terrain model's reach, from its plates ({@link PlanetTectonics}): drawn on
 * the native (30 m) ground after the model, before the rivers cut it, so rivers cross it in gorges and water gaps.
 * <ul>
 *   <li><b>Valley and ridge</b> (fold-thrust belts in the forelands of old orogens, the Appalachians): the cover was
 *   folded into long, plunging folds parallel to the old suture, 5-15 km apart, en echelon (fault-bend folds over a
 *   basal detachment: Rich 1934, Suppe 1983); erosion has since cut them down to a common level, and the hard beds
 *   (sandstone, quartzite) it cut stand as long even-crested ridges while the soft ones (shale, limestone) are worn
 *   into valleys (differential erosion: at steady state a bed's relief grows as its erodibility falls). The beds a
 *   place exposes are the fold surface cut at that level, so ridges run along the limbs and swing round in zigzags
 *   where a fold plunges. {@link com.github.xandergos.terraindiffusionmc.worldgen.Geology} draws the same beds.</li>
 *   <li><b>Young folds</b> in front of young collision belts (Jura, Zagros): the anticlines themselves stand as long
 *   whaleback ridges, the synclines as valleys.</li>
 *   <li><b>Volcanic fields</b> over continental plumes (Chaîne des Puys, Eifel): scoria cones a few hundred metres
 *   across, as high as 0.18 of their base and with a crater 0.4 of it (Porter 1972; Wood 1980), and maars, craters cut
 *   below the ground with a low tuff ring.</li>
 * </ul>
 * Every value is a function of the position on the planet and of the plates' grids alone (noises on the cylinder
 * round the planet, as {@link PlanetCliffs}; cones on a lattice that divides the planet's period), so tiles join.
 */
public final class TectonicRelief {
    private TectonicRelief() {
    }

    /** Test switch: {@code -Dtd.planet.tectRelief=false}. */
    static volatile boolean ON = !"false".equals(System.getProperty("td.planet.tectRelief"));

    private static final float PX = 30f;
    private static final double CIRC_M = (double) WorldPlanet.PERIOD_PX * PX, RAD_M = CIRC_M / (2 * Math.PI);

    /**
     * The folded cover of a fold-thrust belt, top down: thickness (m) and how hard each bed is (0 soft .. 1 hard).
     * Sandstone and quartzite hold ridges; shale and limestone floor the valleys.
     */
    public static final float[] LAYER_M = {110f, 170f, 90f, 230f, 220f};
    public static final float[] LAYER_HARD = {1.0f, 0.0f, 0.75f, 0.05f, 0.12f};
    public static final float PERIOD_M;

    static {
        float p = 0f;
        for (float t : LAYER_M) p += t;
        PERIOD_M = p;
    }

    /** Amplitude (m) of the old and young folds; relief (m) differential erosion gives a hard bed; the young anticlines. */
    static final double FOLD_AMP = 650, FOLD_AMP_Y = 420, RIDGE_M = 300, ANTICLINE_M = 380;
    /** Horizontal reach (m) of a ridge's flanks beyond its hard bed. */
    static final double SHOULDER_M = 420;

    private static final FastNoiseLite N_PH = noise(0x7EC701, 2), N_PH2 = noise(0x7EC702, 1), N_PL = noise(0x7EC703, 2);

    private static FastNoiseLite noise(int seed, int oct) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFractalType(oct > 1 ? FastNoiseLite.FractalType.FBm : FastNoiseLite.FractalType.None);
        n.SetFractalOctaves(oct);
        n.SetFrequency(1f);
        return n;
    }

    private static float n(FastNoiseLite f, double[] p, double wl) {
        return f.GetNoise((float) (p[0] / wl), (float) (p[1] / wl), (float) (p[2] / wl));
    }

    /** The plates' grids this needs (on {@link PlanetMap}'s grid), or null. */
    public static final class Grids implements java.io.Serializable {
        final float[] vr, vry, vrd, vrlam, volc, vrock;
        /** For Volcanism: arc line weight, flood basalt, distance (km) from a continental rift and its strength (0-1.5). */
        final float[] arc, trap, riftD, riftG;
        /** For Volcanism: the continental plumes {x, y, z, B, swell km, swell m, field radius km}. */
        final java.util.List<double[]> plumes;
        /** The sea floor (abyssal hills), or null. */
        final PlanetSeaFloor sea;

        Grids(PlanetTectonics t) {
            sea = t.sea;
            vr = t.gVR;
            vry = t.gVRy;
            vrd = t.gVRd;
            vrlam = t.gVRlam;
            volc = t.gVolc;
            vrock = t.gVrock;
            arc = t.gArc;
            trap = t.gTrap;
            riftD = t.dRift;
            plumes = t.plumes;
            riftG = new float[t.dRift.length];
            for (int k = 0; k < riftG.length; k++) {
                int e = t.sRift[k];
                if (e >= 0 && t.dRift[k] < 900) riftG[k] = (float) Math.min(1.5, Math.max(0.4, -t.eConv[e] / 10));
            }
        }
    }

    private static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** Canonical (col, row) of a native pixel position, and its point on the cylinder (m). */
    private static void at(double col, double row, double[] cr, double[] cyl) {
        double[] c = PlanetMap.canon(col, row);
        cr[0] = c[0];
        cr[1] = c[1];
        double cc = c[0] - WorldPlanet.PERIOD_CELLS * Math.floor(c[0] / WorldPlanet.PERIOD_CELLS);
        double lam = 2 * Math.PI * cc / WorldPlanet.PERIOD_CELLS;
        cyl[0] = RAD_M * Math.cos(lam);
        cyl[1] = RAD_M * Math.sin(lam);
        cyl[2] = c[1] * WorldPlanet.CELL_PX * PX;
    }

    /**
     * The folds at a place: {old belt weight, young belt weight, fold surface F (m, + up), |grad F|, phase (cycles)};
     * false if there are none. {@code cr} canonical (col, row), {@code cyl} the cylinder point.
     */
    static boolean fold(Grids g, double[] cr, double[] cyl, double[] out) {
        double wo = PlanetMap.bilinear(g.vr, cr[0], cr[1]), wy = PlanetMap.bilinear(g.vry, cr[0], cr[1]);
        if (wo < 1e-3 && wy < 1e-3) return false;
        double dKm = PlanetMap.bilinear(g.vrd, cr[0], cr[1]), lam = 1000 * Math.max(4, PlanetMap.bilinear(g.vrlam, cr[0], cr[1]));
        // folds parallel to the suture (the distance from it), their axes stepping en echelon every few tens of km
        double ph = dKm * 1000 / lam + 0.9 * n(N_PH, cyl, 38000) + 0.12 * n(N_PH2, cyl, 7000);
        // doubly plunging: culminations and depressions along each fold
        double pl = 0.2 + 0.8 * smooth(-0.45, 0.35, n(N_PL, cyl, 21000));
        double amp = (wo >= wy ? FOLD_AMP : FOLD_AMP_Y) * pl;
        double c = Math.cos(2 * Math.PI * ph);
        out[0] = wo;
        out[1] = wy;
        out[2] = amp * c;
        out[3] = amp * 2 * Math.PI / lam * Math.abs(Math.sin(2 * Math.PI * ph)) + 0.025 * amp / FOLD_AMP;
        out[4] = ph;
        return true;
    }

    /**
     * Rock of a fold belt at a block column (Geology): {old weight, young weight, F (m)}, or null outside one. The beds
     * at the ground are those at depth F below the datum (in metres, mod {@link #PERIOD_M}).
     */
    public static double[] foldAt(PlanetMap pm, double col, double row) {
        Grids g = pm == null ? null : pm.tectonicGrids();
        if (g == null) return null;
        double[] cr = new double[2], cyl = new double[3], o = new double[5];
        at(col, row, cr, cyl);
        if (!fold(g, cr, cyl, o)) return null;
        return new double[]{o[0], o[1], o[2]};
    }

    /** Volcanic rock (0-1) a place's bedrock has: plume fields, flood basalts, arcs; 0 without the plates. */
    public static float volcanicRock(PlanetMap pm, double col, double row) {
        Grids g = pm == null ? null : pm.tectonicGrids();
        if (g == null) return 0f;
        double[] cr = PlanetMap.canon(col, row);
        return PlanetMap.bilinear(g.vrock, cr[0], cr[1]);
    }

    /** Index of the bed at depth u (m) below the datum. */
    public static int layerAt(double u) {
        u = u - PERIOD_M * Math.floor(u / PERIOD_M);
        double top = 0;
        for (int i = 0; i < LAYER_M.length; i++) {
            top += LAYER_M[i];
            if (u < top) return i;
        }
        return LAYER_M.length - 1;
    }

    /** Hardness (0-1) felt at depth u (m) below the datum, a bed's reach widened by {@code sh} metres of depth. */
    static double hardness(double u, double sh) {
        u = u - PERIOD_M * Math.floor(u / PERIOD_M);
        double best = 0, top = 0;
        for (int rep = -1; rep <= 1; rep++)
            for (int i = 0; i < LAYER_M.length; i++) {
                double t = LAYER_M[i];
                double c = rep * PERIOD_M + top(i) + 0.5 * t;
                double x = Math.abs(u - c) / (0.5 * t + sh);
                if (x < 1) best = Math.max(best, LAYER_HARD[i] * Math.pow(1 - x * x, 1.5));
            }
        return best;
    }

    private static double top(int i) {
        double t = 0;
        for (int j = 0; j < i; j++) t += LAYER_M[j];
        return t;
    }

    /** Native-pixel lattice of the volcanic field cones (divides the planet's period). */
    static final int CONE_CELL = 64;

    /** Adds the structure to {@code flat} (native rows i1..i2, columns j1..j2), in place. */
    static float[] apply(WorldPipeline p, int i1, int j1, int i2, int j2, float[] flat) {
        return apply(p.planet(), i1, j1, i2, j2, flat);
    }

    static float[] apply(PlanetMap pm, int i1, int j1, int i2, int j2, float[] flat) {
        Grids g = pm == null || !ON ? null : pm.tectonicGrids();
        if (g == null) return flat;
        int W = j2 - j1;
        double[] cr = new double[2], cyl = new double[3], o = new double[5];
        boolean anyVolc = false;
        for (int i = i1; i < i2; i++) {
            double row = (i + 0.5) / WorldPlanet.CELL_PX;
            float wl = pm.reliefWeight(0, row);
            if (wl <= 0f) continue;
            for (int j = j1; j < j2; j++) {
                int q = (i - i1) * W + (j - j1);
                float z = flat[q];
                double col = (j + 0.5) / WorldPlanet.CELL_PX;
                at(col, row, cr, cyl);
                if (!anyVolc && PlanetMap.bilinear(g.volc, cr[0], cr[1]) > 0.02f) anyVolc = true;
                if (z <= 0f || !fold(g, cr, cyl, o)) continue;
                double land = smooth(3, 60, z) * wl;
                double dz = 0;
                if (o[0] > 0) {
                    // the beds cut at the erosion level, each hard bed's reach widened by its flanks across the dip
                    double h = hardness(o[2], SHOULDER_M * o[3]);
                    dz += o[0] * RIDGE_M * (h - 0.22);
                }
                if (o[1] > 0) {
                    double c = Math.cos(2 * Math.PI * o[4]);
                    double anti = Math.pow(Math.max(0, c), 1.4) * (Math.abs(o[2]) / FOLD_AMP_Y);
                    dz += o[1] * ANTICLINE_M * (anti - 0.18);
                }
                flat[q] = (float) Math.max(Math.min(z, 2.0), z + land * dz);
            }
        }
        if (anyVolc) cones(g, flat, i1, j1, i2, j2, pm);
        if (g.sea != null && HILLS) hills(g.sea, flat, i1, j1, i2, j2);
        return flat;
    }

    /** Test switch: {@code -Dtd.planet.abyssalHills=false}. */
    static volatile boolean HILLS = !"false".equals(System.getProperty("td.planet.abyssalHills"));
    /** Lattice (native pixels) on which the ridge frame is found; pixels between take it bilinearly on one segment. */
    private static final int HL = 16;

    /**
     * Abyssal hills on the deep sea floor ({@link PlanetSeaFloor#hills}): ridge-parallel fabric below the terrain
     * model's reach, fading in below 1,500 m (the shelves and slopes are left as the model draws them).
     */
    static void hills(PlanetSeaFloor sea, float[] flat, int i1, int j1, int i2, int j2) {
        int W = j2 - j1;
        boolean any = false;
        for (float z : flat) if (z < -1500f) {
            any = true;
            break;
        }
        if (!any) return;
        int a0 = Math.floorDiv(i1, HL), a1 = Math.floorDiv(i2 - 1, HL) + 1, b0 = Math.floorDiv(j1, HL), b1 = Math.floorDiv(j2 - 1, HL) + 1;
        int LW = b1 - b0 + 1;
        OceanRidges.Info[] lat = new OceanRidges.Info[(a1 - a0 + 1) * LW];
        for (int a = a0; a <= a1; a++)
            for (int b = b0; b <= b1; b++) {
                OceanRidges.Info in = new OceanRidges.Info();
                double[] c = PlanetMap.canon((double) b * HL / WorldPlanet.CELL_PX, (double) a * HL / WorldPlanet.CELL_PX);
                sea.ridgeAt(c[0], c[1], in);
                lat[(a - a0) * LW + (b - b0)] = in;
            }
        OceanRidges.Info ex = new OceanRidges.Info(), mix = new OceanRidges.Info();
        for (int i = i1; i < i2; i++) {
            int a = Math.floorDiv(i, HL);
            double fy = (i - a * HL) / (double) HL;
            for (int j = j1; j < j2; j++) {
                int q = (i - i1) * W + (j - j1);
                float z = flat[q];
                if (z >= -1500f) continue;
                int b = Math.floorDiv(j, HL);
                double fx = (j - b * HL) / (double) HL;
                OceanRidges.Info c00 = lat[(a - a0) * LW + (b - b0)], c01 = lat[(a - a0) * LW + (b - b0) + 1],
                        c10 = lat[(a - a0 + 1) * LW + (b - b0)], c11 = lat[(a - a0 + 1) * LW + (b - b0) + 1];
                OceanRidges.Info in;
                if (c00.ridge >= 0 && same(c00, c01) && same(c00, c10) && same(c00, c11)
                        && Math.abs(c00.across - c11.across) < 40 && Math.abs(c01.across - c10.across) < 40) {
                    double w00 = (1 - fx) * (1 - fy), w01 = fx * (1 - fy), w10 = (1 - fx) * fy, w11 = fx * fy;
                    mix.ridge = c00.ridge;
                    mix.bin = c00.bin;
                    mix.age = w00 * c00.age + w01 * c01.age + w10 * c10.age + w11 * c11.age;
                    mix.rate = w00 * c00.rate + w01 * c01.rate + w10 * c10.rate + w11 * c11.rate;
                    mix.across = w00 * c00.across + w01 * c01.across + w10 * c10.across + w11 * c11.across;
                    mix.along = w00 * c00.along + w01 * c01.along + w10 * c10.along + w11 * c11.along;
                    in = mix;
                } else {
                    double[] c = PlanetMap.canon((j + 0.5) / WorldPlanet.CELL_PX, (i + 0.5) / WorldPlanet.CELL_PX);
                    sea.ridgeAt(c[0], c[1], ex);
                    in = ex;
                }
                if (in.ridge < 0) continue;
                double w = smooth(-1500, -2600, z);
                flat[q] = (float) (z + w * PlanetSeaFloor.hills(in, 0));
            }
        }
    }

    private static boolean same(OceanRidges.Info a, OceanRidges.Info b) {
        return a.ridge == b.ridge && a.bin == b.bin;
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    private static double u01(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    /** Scoria cones and maars of the volcanic fields, one chance per lattice cell. */
    private static void cones(Grids g, float[] flat, int i1, int j1, int i2, int j2, PlanetMap pm) {
        int W = j2 - j1, C = CONE_CELL, reach = 40;
        int period = WorldPlanet.PERIOD_PX / C;
        double[] cr = new double[2];
        for (int a = Math.floorDiv(i1 - reach, C); a <= Math.floorDiv(i2 + reach, C); a++)
            for (int b = Math.floorDiv(j1 - reach, C); b <= Math.floorDiv(j2 + reach, C); b++) {
                long h = mix(0x5C0E1A5L ^ ((long) a * 0x9E3779B97F4A7C15L) ^ ((long) Math.floorMod(b, period) * 0xC2B2AE3D27D4EB4FL));
                double ci = (a + 0.15 + 0.7 * u01(mix(h + 1))) * C, cj = (b + 0.15 + 0.7 * u01(mix(h + 2))) * C;
                double[] c = PlanetMap.canon(cj / WorldPlanet.CELL_PX, ci / WorldPlanet.CELL_PX);
                double v = PlanetMap.bilinear(g.volc, c[0], c[1]);
                if (v < 0.03 || u01(h) > 0.24 * v) continue;
                boolean maar = u01(mix(h + 3)) < 0.3;
                double s = u01(mix(h + 4));
                double r = maar ? 10 + 18 * s : 8 + 11 * s;            // native pixels
                double hgt = maar ? 35 + 100 * u01(mix(h + 5)) : 0.18 * 2 * r * PX * (0.75 + 0.5 * u01(mix(h + 5)));
                double out = maar ? 1.7 * r : r;
                for (int i = Math.max(i1, (int) Math.floor(ci - out)); i < Math.min(i2, (int) Math.ceil(ci + out) + 1); i++)
                    for (int j = Math.max(j1, (int) Math.floor(cj - out)); j < Math.min(j2, (int) Math.ceil(cj + out) + 1); j++) {
                        double d = Math.hypot(i + 0.5 - ci, j + 0.5 - cj) / r;
                        int q = (i - i1) * W + (j - j1);
                        float z = flat[q];
                        if (z <= 2f) continue;
                        if (maar) {
                            // a crater below the ground, its tuff ring a little above it
                            double dz = d < 1 ? -hgt * (1 - d * d) + 22 * smooth(0.7, 1.0, d) : 22 * smooth(1.7, 1.0, d);
                            flat[q] = (float) Math.max(2.0, z + dz);
                        } else if (d < 1) {
                            // a cone, its crater 0.4 of the base, a fifth of its height deep
                            double cone = d > 0.4 ? (1 - d) / 0.6 : 1 - 0.2 * (1 - d / 0.4) * (1 - d / 0.4);
                            flat[q] = (float) (z + hgt * Math.pow(cone, 1.15));
                        }
                    }
            }
    }
}
