package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldTectonics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * The relief of a planet: where its mountains, plateaus, uplands, hills and cliffed coasts are, authored on the
 * sphere (unit vectors, great-circle km) on {@link PlanetMap}'s grid, so it wraps east-west and folds over the poles
 * exactly as the land does. {@link PlanetMap} adds it to its rank-mapped lowland elevation, so the hint the model
 * follows carries Earth's hypsometry instead of stopping near 700 m.
 *
 * <p><b>Where.</b> By the margins of the landmasses, with the rule {@link PlanetPeninsulas} places its features by
 * (the width of sea a coast faces): a coast facing a wide ocean is an active margin and gets a cordillera a little
 * inland of it (Andes, Rockies), in stretches with a high plateau and a front range behind it (Altiplano); a coast
 * facing another landmass across a narrow sea is a collision margin with a range along it (Alps, Atlas); stretches
 * of the other ocean coasts carry a rift-shoulder escarpment (Great Escarpment, Ghats, Scandes). Inside the large
 * landmasses run sutures (high ranges, most with a plateau on one side: Himalaya and Tibet), old worn ranges (Urals,
 * Appalachians) and rifts with twin shoulders. The peninsulas and walls {@link PlanetPeninsulas} gave a spine keep
 * it, and small landmasses are often mountainous (island arcs). Between them: uplands and shields against basins by
 * a slow noise, with sharp rims in places (escarpments), and hills whose height follows the ground they stand on.
 * Coastal plains stay along passive margins; active, collision, escarpment and fjord coasts rise at once (cliffs).
 * On top of these, {@link PlanetLandforms} adds regional landforms (basin and range, volcanoes, mesas, piedmonts,
 * domes), placed after the climate, which it reads.
 *
 * <p><b>From the plates.</b> With {@code plates} on, the ranges, plateaus and worn old ranges are not placed by
 * these rules but are the eroded relief of {@link PlanetTectonics} (subduction, collision, rifts, old sutures,
 * passive-margin shoulders, hotspots), the coasts take their kind (active, collision, escarpment) from the plates,
 * the sea floor is the plates' (ridges, trenches, arcs, seamount chains), and how rugged the hint says the ground is
 * follows the local relief of that eroded surface. The ground they stand on is the continental platform of
 * {@link ContinentalIsostasy}, not uplands, basins and hills of noise; small islands get no random mountains and
 * peninsulas no template spines. Cliffs and the geological provinces stay (some placed by the plates).
 *
 * <p><b>How much.</b> Without the plates, two gains (uplands, ranges) are solved per world so that the share of the
 * land outside the polar regions above 1,000 m and above 2,000 m is Earth's ({@link #TARGET_1000},
 * {@link #TARGET_2000}) in what the model makes of the hint ({@link #modelOf}). With the plates the heights are in
 * metres from the physics: no gains, the shares are only measured.
 */
final class PlanetOrogeny implements java.io.Serializable {
    static boolean enabled = !"false".equals(System.getProperty("td.planet.orogeny"));
    /** Share of the land (true area, outside the polar regions) the hint puts above 1,000 m and above 2,000 m. */
    static float TARGET_1000 = Float.parseFloat(System.getProperty("td.planet.oro1000", "0.27"));
    static float TARGET_2000 = Float.parseFloat(System.getProperty("td.planet.oro2000", "0.11"));
    /**
     * What rugged ground takes off the temperature hint (K) and adds to its seasonality hint (BIO4 x100) at full
     * ruggedness: a cool, seasonal hint is what makes the model draw relief inside a coarse cell.
     */
    static float RUG_T = Float.parseFloat(System.getProperty("td.planet.rugT", "4"));
    static float RUG_S = Float.parseFloat(System.getProperty("td.planet.rugS", "250"));

    private static final int G = PlanetMap.G, GW = PlanetMap.GW, GH = PlanetMap.GH, GR0 = PlanetMap.GR0;
    private static final int ZP = PlanetMap.ZP, NC = PlanetMap.NC;
    private static final double R_KM = PlanetPeninsulas.R_KM;
    private static final double CELL_KM = G * PlanetMap.KM_PER_CELL;
    static final int K_CORDILLERA = 0, K_COLLISION = 1, K_SUTURE = 2, K_OLD = 3, K_RIFT = 4, K_SPINE = 5;

    /** Range envelope (m), plateau base (m), share of the relief a place may have (coastal plains: 0), cliffed coast (0-1). */
    final float[] gRange, gPlat, gOpen, gCliff;
    /**
     * Whether the relief comes from the plates ({@link PlanetTectonics}): the ranges and plateaus are then the eroded
     * relief of their thickening, and the sea floor their depth.
     */
    final boolean fromPlates;
    /** With the plates: a compact read-only copy of them for maps (plate of each cell, crust age, boundaries); else null. */
    PlanetMap.Tectonics tectonics;
    /** Whether {@link #tect} is kept, for probes only: the working grids of the plates take about 210 MB for as long as the world is open. */
    static final boolean KEEP_PLATES = Boolean.getBoolean("td.planet.keepPlates");
    /** With the plates: the plates themselves, only with {@link #KEEP_PLATES} (else null, also with the plates). */
    transient PlanetTectonics tect;
    /** With the plates: how much their ranges change the rain (1 not at all), for {@link PlanetMap}, which takes it and lets it go. */
    transient float[] rain;
    /** With the plates: how rugged their eroded relief is (0-1, from its local relief). */
    private float[] gRug;
    /** With the plates: the continental platform the relief stands on (m; {@link ContinentalIsostasy}), 0 at sea. */
    private float[] gBase;
    /** With the plates: their eroded surface (m) on every coarse cell of the hint, 0 where it was not computed. */
    private short[] gFine;
    /** The plates' sea floor, sampled at any position (null without the plates). */
    PlanetSeaFloor sea;
    float gainA = 1, gainB = 1;
    /** The plates' structure below the model's reach (fold belts, volcanic fields), or null. */
    final TectonicRelief.Grids tectGrids;
    /** The placed rift chains (no plates): {x[], y[], z[]} on the sphere, grid frame (read by Volcanism). */
    final List<double[][]> riftLines = new ArrayList<>();
    /** The placed chains, for maps and tests: {kind, length km, crest m, lon0, lat0, lon1, lat1}. */
    final List<double[]> info = new ArrayList<>();
    /** Hypsometry of the calibrated land as the model is expected to make it: shares above 500, 1,000, 2,000, 3,000 m. */
    final double[] shares = new double[4];

    private final int shift;
    /** The regional landforms (basin and range, volcanoes, mesas, piedmonts, ...); null when switched off. */
    final PlanetLandforms landforms;
    private final FastNoiseLite nU1, nU2, nE, nR1, nR2, nH1, nH2, nAct, nBelt, nW1, nW2;

    private boolean[] land;
    private final double[] cosLat = new double[GH], sinLat = new double[GH], latDeg = new double[GH];
    private final double[] cosLon = new double[GW], sinLon = new double[GW];
    /** Relief weight of a grid row: none in the polar regions (a polar continent has its own surface). */
    private final double[] wLat = new double[GH];

    private static FastNoiseLite noise(int seed, float frequency, int octaves, boolean ridged) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(frequency);
        n.SetFractalType(ridged ? FastNoiseLite.FractalType.Ridged : FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(octaves);
        n.SetFractalLacunarity(2.0f);
        n.SetFractalGain(0.5f);
        return n;
    }

    private static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** Noise at a unit vector (cells of true distance, as {@link PlanetMap}'s). */
    private static double sph(FastNoiseLite n, double[] u) {
        return n.GetNoise((float) (PlanetMap.RC * u[0]), (float) (PlanetMap.RC * u[1]), (float) (PlanetMap.RC * u[2]));
    }

    private static double sph(FastNoiseLite n, double[] u, double off) {
        return n.GetNoise((float) (PlanetMap.RC * u[0] + off), (float) (PlanetMap.RC * u[1] - 0.7 * off),
                (float) (PlanetMap.RC * u[2] + 0.4 * off));
    }

    // ---- geometry on the sphere (canonical longitude)

    private double[] cellVec(int k) {
        int g = k / GW, c = k % GW;
        return new double[]{cosLat[g] * cosLon[c], cosLat[g] * sinLon[c], sinLat[g]};
    }

    /** The unit vector the noises are read at (the continents' own frame: canonical column + shift). */
    private double[] noiseVec(int k) {
        return PlanetMap.unitOf((k % GW) * G + shift, Math.max(-ZP, Math.min(ZP, GR0 + (k / GW) * G)));
    }

    private static int cellOf(double[] p) {
        double lat = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, p[2]))));
        int g = (int) Math.round((PlanetMap.rowOf(lat) - GR0) / G);
        g = Math.max(0, Math.min(GH - 1, g));
        int c = Math.floorMod((int) Math.round(Math.atan2(p[1], p[0]) / (2 * Math.PI) * GW), GW);
        return g * GW + c;
    }

    static double[] step(double[] p, double[] t, double km) {
        double a = km / R_KM, ca = Math.cos(a), sa = Math.sin(a);
        double[] q = {p[0] * ca + t[0] * sa, p[1] * ca + t[1] * sa, p[2] * ca + t[2] * sa};
        for (int i = 0; i < 3; i++) t[i] = t[i] * ca - p[i] * sa;
        return q;
    }

    static double[] turn(double[] p, double[] t, double a) {
        double ca = Math.cos(a), sa = Math.sin(a);
        return new double[]{t[0] * ca + (p[1] * t[2] - p[2] * t[1]) * sa, t[1] * ca + (p[2] * t[0] - p[0] * t[2]) * sa,
                t[2] * ca + (p[0] * t[1] - p[1] * t[0]) * sa};
    }

    static double[] northAt(double[] p) {
        double[] t = {-p[2] * p[0], -p[2] * p[1], 1 - p[2] * p[2]};
        double n = Math.sqrt(t[0] * t[0] + t[1] * t[1] + t[2] * t[2]);
        if (n < 1e-9) return new double[]{1, 0, 0};
        for (int i = 0; i < 3; i++) t[i] /= n;
        return t;
    }

    /** A chain: a line on the sphere with a half-width (km) and a height factor per vertex. */
    private static final class Chain {
        int kind;
        double[] x, y, z, w, h;
        double crest, plateau, plateauWidth, side;
        boolean warped;
    }

    PlanetOrogeny(long seed, boolean supercontinent, boolean polarNorth, boolean polarSouth, float[] gridF, float seaF,
                  float[] gridE0, int shift, PlanetPeninsulas pen, float[] gT, float[] gP, int version, boolean[] fineLand) {
        boolean plates = version >= WorldTectonics.PLATES;
        this.shift = shift;
        int s = (int) (seed ^ (seed >>> 32));
        nU1 = noise(s ^ 0x3001, 1f / 260f, 3, false);
        nU2 = noise(s ^ 0x3002, 1f / 70f, 3, false);
        nE = noise(s ^ 0x3003, 1f / 160f, 2, false);
        nR1 = noise(s ^ 0x3004, 1f / 34f, 3, true);
        nR2 = noise(s ^ 0x3005, 1f / 9f, 3, true);
        nH1 = noise(s ^ 0x3006, 1f / 12f, 3, false);
        nH2 = noise(s ^ 0x3007, 1f / 4.5f, 2, true);
        nAct = noise(s ^ 0x3008, 1f / 400f, 2, false);
        nBelt = noise(s ^ 0x3009, 1f / 110f, 2, false);
        nW1 = noise(s ^ 0x300A, 1f / 75f, 2, false);
        nW2 = noise(s ^ 0x300B, 1f / 22f, 2, false);
        SplittableRandom rnd = new SplittableRandom(seed ^ 0x0406E2A11DL);
        final int N = GW * GH;
        for (int g = 0; g < GH; g++) {
            latDeg[g] = WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G)));
            cosLat[g] = Math.cos(Math.toRadians(latDeg[g]));
            sinLat[g] = Math.sin(Math.toRadians(latDeg[g]));
        }
        for (int c = 0; c < GW; c++) {
            cosLon[c] = Math.cos(2 * Math.PI * c / GW);
            sinLon[c] = Math.sin(2 * Math.PI * c / GW);
        }
        land = new boolean[N];
        for (int k = 0; k < N; k++) land[k] = gridF[k] > seaF;
        for (int g = 0; g < GH; g++) {
            double alat = Math.abs(latDeg[g]);
            wLat[g] = (latDeg[g] > 0 ? polarNorth : polarSouth) ? smooth(64, 56, alat) : smooth(84, 76, alat);
        }
        // ---- the plates and the relief their thickening leaves after erosion
        PlanetTectonics tect = null;
        if (plates) {
            tect = PlanetTectonics.of(seed, supercontinent, gridE0, shift, gT, version >= WorldTectonics.MARGINS);
            sea = tect.sea;
            if (!tect.margins) {
                tect.erodeFirst(gridE0, gP, wLat);
                eroded(tect, gridE0, land);
            }
        }
        this.fromPlates = plates;
        this.tectGrids = tect != null ? new TectonicRelief.Grids(tect) : null;
        this.tectonics = tect == null ? null : PlanetMap.Tectonics.of(tect);
        if (KEEP_PLATES) this.tect = tect;
        final PlanetTectonics tc = tect;

        // ---- landmasses and their true areas (M km2)
        int[] comp = new int[N];
        int[] stack = new int[N];
        List<double[]> areas = new ArrayList<>();
        areas.add(new double[]{0});
        double[] cellArea = new double[GH];
        for (int g = 0; g < GH; g++) cellArea[g] = CELL_KM * CELL_KM * cosLat[g] / 1e6;
        for (int k0 = 0; k0 < N; k0++) {
            if (!land[k0] || comp[k0] != 0) continue;
            int id = areas.size(), sp = 0;
            double a = 0;
            stack[sp++] = k0;
            comp[k0] = id;
            while (sp > 0) {
                int k = stack[--sp], g = k / GW, c = k % GW;
                a += cellArea[g];
                for (int d = 0; d < 4; d++) {
                    int q = d == 0 ? g * GW + (c + 1) % GW : d == 1 ? g * GW + (c + GW - 1) % GW : d == 2 ? (g > 0 ? k - GW : -1)
                            : (g < GH - 1 ? k + GW : -1);
                    if (q >= 0 && land[q] && comp[q] == 0) {
                        comp[q] = id;
                        stack[sp++] = q;
                    }
                }
            }
            areas.add(new double[]{a});
        }
        int nComp = areas.size();
        double[] area = new double[nComp];
        for (int i = 0; i < nComp; i++) area[i] = areas.get(i)[0];

        // ---- coast cells and what each faces
        int[] coast = new int[N];
        int nc = 0;
        for (int g = 1; g < GH - 1; g++)
            for (int c = 0; c < GW; c++) {
                int k = g * GW + c;
                if (land[k] && !(land[g * GW + (c + 1) % GW] && land[g * GW + (c + GW - 1) % GW] && land[k - GW] && land[k + GW]))
                    coast[nc++] = k;
            }
        final int nCoast = nc;
        // per coast cell: cordillera, collision range, escarpment, cliffs (each 0-1, in stretches)
        float[] cAct = new float[nCoast], cCol = new float[nCoast], cEsc = new float[nCoast], cCliff = new float[nCoast];
        IntStream.range(0, nCoast).parallel().forEach(i -> {
            int k = coast[i];
            double[] p = cellVec(k), north = northAt(p);
            double sx = 0, sy = 0, sz = 0;
            int seaN = 0;
            for (int ring = 0; ring < 2; ring++)
                for (int a = 0; a < 16; a++) {
                    double[] t = turn(p, north, a * Math.PI / 8);
                    if (!land[cellOf(step(p, t.clone(), ring == 0 ? 110 : 230))]) {
                        seaN++;
                        sx += t[0];
                        sy += t[1];
                        sz += t[2];
                    }
                }
            double len = Math.sqrt(sx * sx + sy * sy + sz * sz);
            if (seaN == 0 || len < 0.2 * seaN) return;
            double[] h = {sx / len, sy / len, sz / len};
            double[] q = step(p, h, 260);
            double fetch = 9000;
            int hit = -1;
            for (double d = 260; d < 9000; d += 130) {
                int kk = cellOf(q);
                if (land[kk]) {
                    fetch = d;
                    hit = kk;
                    break;
                }
                q = step(q, h, 130);
            }
            double[] u = noiseVec(k);
            double m1 = sph(nAct, u), m2 = sph(nAct, u, 733), m3 = sph(nAct, u, 1571);
            // fjord coasts at high latitude; and stretches of rocky, high coast on any margin
            double fjord = Math.max(smooth(50, 60, Math.abs(latDeg[k / GW])) * smooth(-0.15, 0.15, m3),
                    0.8 * smooth(0.10, 0.32, sph(nAct, u, 3331)));
            if (tc != null) {
                // the margin's kind is the plates': upper plate of a subduction, collision belt, young rift shoulder
                cAct[i] = tc.act[k];
                cCol[i] = tc.col[k];
                cEsc[i] = tc.esc[k];
                double rock = smooth(-0.2, 0.2, m2);
                cCliff[i] = (float) Math.max(fjord, Math.max(cAct[i] * (0.55 + 0.45 * rock), 0.6 * Math.max(cCol[i] * rock, cEsc[i])));
            } else if (fetch >= PlanetPeninsulas.FETCH_ACTIVE) {
                cAct[i] = (float) smooth(-0.42, -0.17, m1);
                cCliff[i] = (float) Math.max(fjord, cAct[i] * (0.55 + 0.45 * smooth(-0.2, 0.2, m2)));
            } else if (fetch < PlanetPeninsulas.FETCH_COLLISION && hit >= 0 && comp[hit] != comp[k] && area[comp[hit]] > 1 && area[comp[k]] > 1) {
                cCol[i] = (float) smooth(-0.15, 0.10, m1);
                cCliff[i] = (float) Math.max(fjord, 0.6 * cCol[i] * smooth(-0.2, 0.2, m2));
            } else {
                if (fetch >= 2800) cEsc[i] = (float) smooth(0.02, 0.25, m2);
                cCliff[i] = (float) Math.max(fjord, 0.6 * cEsc[i]);
            }
        });

        if (System.getProperty("td.planet.orodebug") != null) {
            double[] sum = new double[5];
            for (int i = 0; i < nCoast; i++) {
                double w = cosLat[coast[i] / GW];
                sum[0] += w;
                sum[1] += w * cAct[i];
                sum[2] += w * cCol[i];
                sum[3] += w * cEsc[i];
                sum[4] += w * cCliff[i];
            }
            System.out.printf("OROGENY coast cells %d: active %.1f%% collision %.1f%% escarpment %.1f%% cliffed %.1f%%%n", nCoast,
                    100 * sum[1] / sum[0], 100 * sum[2] / sum[0], 100 * sum[3] / sum[0], 100 * sum[4] / sum[0]);
        }
        // ---- distance from the coastline (km, true) and the nearest coast cell, for every cell
        float[] dist = new float[N];
        int[] src = new int[N];
        Arrays.fill(dist, Float.MAX_VALUE);
        Arrays.fill(src, -1);
        for (int i = 0; i < nCoast; i++) {
            dist[coast[i]] = 0;
            src[coast[i]] = i;
        }
        float dy = (float) CELL_KM;
        float[] dx = new float[GH], dd = new float[GH];
        for (int g = 0; g < GH; g++) {
            dx[g] = (float) (CELL_KM * Math.max(0.02, cosLat[g]));
            dd[g] = (float) Math.hypot(dx[g], dy);
        }
        for (int round = 0; round < 2; round++) {
            for (int g = 0; g < GH; g++)
                for (int cc = 0; cc < 2 * GW; cc++) {
                    int c = cc % GW, k = g * GW + c, w = g * GW + (c + GW - 1) % GW;
                    relax(dist, src, k, w, dx[g]);
                    if (g > 0) {
                        relax(dist, src, k, k - GW, dy);
                        relax(dist, src, k, w - GW, dd[g]);
                        relax(dist, src, k, (g - 1) * GW + (c + 1) % GW, dd[g]);
                    }
                }
            for (int g = GH - 1; g >= 0; g--)
                for (int cc = 2 * GW - 1; cc >= 0; cc--) {
                    int c = cc % GW, k = g * GW + c, e = g * GW + (c + 1) % GW;
                    relax(dist, src, k, e, dx[g]);
                    if (g < GH - 1) {
                        relax(dist, src, k, k + GW, dy);
                        relax(dist, src, k, e + GW, dd[g]);
                        relax(dist, src, k, (g + 1) * GW + (c + GW - 1) % GW, dd[g]);
                    }
                }
        }
        float[] aAct = new float[N], aCol = new float[N], aEsc = new float[N], aCliff = new float[N];
        for (int k = 0; k < N; k++) {
            int i = src[k];
            if (i < 0 || dist[k] > 1100) continue;
            aAct[k] = cAct[i];
            aCol[k] = cCol[i];
            aEsc[k] = cEsc[i];
            aCliff[k] = cCliff[i];
        }
        PlanetMap.blur(aAct, 5, 5);
        PlanetMap.blur(aCol, 5, 5);
        PlanetMap.blur(aEsc, 5, 5);
        PlanetMap.blur(aCliff, 3, 3);
        // (the blur joins the stretches; a stretch's middle is back at full strength)
        for (int k = 0; k < N; k++) {
            aAct[k] = Math.min(1f, 1.5f * aAct[k]);
            aCol[k] = Math.min(1f, 1.7f * aCol[k]);
            aEsc[k] = Math.min(1f, 1.5f * aEsc[k]);
        }

        // ---- with the plates: uplift and erosion, the rocky coasts risen lately
        if (tc != null && tc.margins) {
            float[] up = new float[N];
            for (int k = 0; k < N; k++) {
                if (!land[k] || aCliff[k] < 0.05f || dist[k] > 400) continue;
                // (the strip along a rocky coast, not the land behind it: that takes a mountain range or an escarpment)
                double d = dist[k] / 50;
                up[k] = (float) (aCliff[k] * (80 + 220 * smooth(-0.35, 0.4, sph(nBelt, noiseVec(k), 97))) * Math.exp(-d * d));
            }
            tc.erode(fineLand, gP, gT, wLat, up);
            gFine = tc.fine;
            rain = tc.rain;
            eroded(tc, gridE0, land);
        }

        // ---- belts along the margins
        gRange = new float[N];
        gPlat = new float[N];
        float[] broad = null;
        float[] relief = null;
        if (tc != null) {
            // the relief, its steps between grid cells softened (a range front rises over a cell or two)
            relief = new float[N];
            for (int k = 0; k < N; k++) relief[k] = land[k] ? tc.relief[k] : 0f;
            PlanetMap.blur(relief, 1, 1);
            for (int k = 0; k < N; k++) if (!land[k]) relief[k] = 0f;
            // plateaus: where the relief stays high over a few hundred km
            broad = new float[N];
            for (int k = 0; k < N; k++) broad[k] = Math.max(0f, relief[k]);
            PlanetMap.blur(broad, 4, 4);
        }
        final float[] wide = broad, rel = relief;
        gOpen = new float[N];
        gCliff = aCliff;
        double[] hA = new double[nComp], hP = new double[nComp], hC = new double[nComp], hE = new double[nComp], hI = new double[nComp];
        for (int i = 1; i < nComp; i++) {
            hA[i] = 3600 + 2000 * rnd.nextDouble();
            hP[i] = 2500 + 1300 * rnd.nextDouble();
            hC[i] = 2300 + 2200 * rnd.nextDouble();
            hE[i] = 550 + 650 * rnd.nextDouble();
            // small landmasses: three in five are mountainous (island arcs, rifted blocks)
            hI[i] = area[i] < 0.4 && rnd.nextDouble() < 0.6 ? (600 + 2200 * rnd.nextDouble()) * Math.min(1, Math.sqrt(area[i] / 0.08)) : 0;
            // (with the plates, an island's relief is what its plates raised: an arc, a fragment, a hotspot volcano)
            if (plates) hI[i] = 0;
        }
        IntStream.range(0, GH).parallel().forEach(g -> {
            double wLat = this.wLat[g];
            for (int c = 0; c < GW; c++) {
                int k = g * GW + c;
                double d = dist[k];
                if (!land[k]) {
                    // land the grid does not resolve: skerries by a coast take the coast's kind, specks far out
                    // at sea are volcanic islands
                    double far = smooth(120, 220, d);
                    gOpen[k] = (float) (wLat * Math.max(far, aCliff[k]));
                    // (with the plates, volcanic islands are the sea floor's: hotspot chains and arcs)
                    gRange[k] = tc != null ? 0f : (float) (1500 * far);
                    gCliff[k] = (float) Math.max(aCliff[k], 0.8 * far);
                    continue;
                }
                int id = comp[k];
                double[] u = noiseVec(k);
                double nb = sph(nBelt, u), nb2 = sph(nBelt, u, 419), along = sph(nR1, u, 211), pm = sph(nAct, u, 2903);
                double range = 0, plat = 0;
                if (tc != null) {
                    range = rel[k];
                    plat = Math.min(Math.max(0, range), wide[k]) * smooth(1200, 2500, wide[k]);
                    if (hI[id] > 0) range = Math.max(range, hI[id] * smooth(-15, 75, d));
                    gRange[k] = (float) range;
                    gPlat[k] = (float) plat;
                    // (no coastal-plain rule: the plain is the passive margin's stretched rim, ContinentalIsostasy)
                    gOpen[k] = (float) wLat;
                    continue;
                }
                if (aAct[k] > 0.01 && area[id] > 0.4) {
                    double d0 = 150 + 55 * nb, wIn = 260 + 90 * nb2, x = (d - d0) / (d < d0 ? 85 : wIn);
                    range = hA[id] * (0.8 + 0.3 * along) * aAct[k] * Math.exp(-x * x);
                    double pmask = smooth(-0.12, 0.10, pm), wp = 380 + 260 * nb2;
                    if (pmask > 0) {
                        plat = hP[id] * aAct[k] * pmask * smooth(d0 - 30, d0 + 110, d) * smooth(d0 + wp + 140, d0 + wp, d);
                        double x2 = (d - d0 - wp) / 110;
                        range = Math.max(range, 0.62 * hA[id] * (0.8 + 0.3 * along) * aAct[k] * pmask * Math.exp(-x2 * x2));
                    }
                }
                if (aCol[k] > 0.01) {
                    double d0 = 140 + 40 * nb, x = (d - d0) / (d < d0 ? 85 : 160);
                    range = Math.max(range, hC[id] * (0.75 + 0.4 * along) * aCol[k] * Math.exp(-x * x));
                }
                if (aEsc[k] > 0.01) plat = Math.max(plat, hE[id] * aEsc[k] * smooth(25, 90, d) * smooth(480, 220, d));
                if (hI[id] > 0) range = Math.max(range, hI[id] * smooth(-15, 75, d));
                gRange[k] = (float) range;
                gPlat[k] = (float) plat;
                gOpen[k] = (float) (wLat * Math.max(smooth(30, 240, d), Math.max(aCliff[k], hI[id] > 0 ? 1 : 0)));
            }
        });

        // ---- chains inside the landmasses, and the spines the peninsulas claim
        List<Chain> chains = new ArrayList<>();
        int[][] cellsOf = new int[nComp][];
        {
            int[] cnt = new int[nComp];
            for (int k = 0; k < N; k++) if (land[k] && area[comp[k]] >= 3) cnt[comp[k]]++;
            for (int i = 1; i < nComp; i++) if (cnt[i] > 0) cellsOf[i] = new int[cnt[i]];
            Arrays.fill(cnt, 0);
            for (int k = 0; k < N; k++) if (land[k] && cellsOf[comp[k]] != null) cellsOf[comp[k]][cnt[comp[k]]++] = k;
        }
        double sc = supercontinent ? 1.3 : 1.0;
        for (int id = 1; id < nComp; id++) {
            if (cellsOf[id] == null) continue;
            double a = area[id];
            if (tc != null) continue;
            int nSut = a >= 12 ? (int) Math.min(3, Math.floor(sc * a / 38 + rnd.nextDouble())) : 0;
            int nOld = (int) Math.min(6, Math.floor(sc * a / 13 * (0.6 + 0.8 * rnd.nextDouble()) + 0.5 * rnd.nextDouble()));
            int nRift = a >= 10 ? (int) Math.min(2, Math.floor(a / 30 + 0.8 * rnd.nextDouble())) : 0;
            for (int i = 0; i < nSut; i++) {
                Chain ch = walk(rnd, cellsOf[id], dist, 250, 900, 2500 + 3500 * rnd.nextDouble(), 2000, polarNorth, polarSouth);
                if (ch == null) continue;
                ch.kind = K_SUTURE;
                ch.crest = 3800 + 2400 * rnd.nextDouble();
                widths(rnd, ch, 150 + 130 * rnd.nextDouble());
                if (rnd.nextDouble() < 0.65) {
                    ch.plateau = 2200 + 2100 * rnd.nextDouble();
                    ch.plateauWidth = 400 + 500 * rnd.nextDouble();
                }
                chains.add(ch);
            }
            for (int i = 0; i < nOld; i++) {
                Chain ch = walk(rnd, cellsOf[id], dist, 120, 0, 1200 + 2300 * rnd.nextDouble(), 1000, polarNorth, polarSouth);
                if (ch == null) continue;
                ch.kind = K_OLD;
                ch.crest = 1000 + 1300 * rnd.nextDouble();
                widths(rnd, ch, 95 + 100 * rnd.nextDouble());
                chains.add(ch);
            }
            for (int i = 0; i < nRift; i++) {
                Chain ch = walk(rnd, cellsOf[id], dist, 200, 0, 1500 + 2000 * rnd.nextDouble(), 1200, polarNorth, polarSouth);
                if (ch == null) continue;
                ch.kind = K_RIFT;
                ch.crest = 800 + 900 * rnd.nextDouble();
                widths(rnd, ch, 150);
                chains.add(ch);
            }
        }
        // (with the plates a peninsula's mountains are the plates'; its template spine is left out)
        if (pen != null && tc == null)
            for (double[][] sp : pen.spines()) {
                Chain ch = new Chain();
                ch.kind = K_SPINE;
                ch.x = sp[0];
                ch.y = sp[1];
                ch.z = sp[2];
                ch.w = sp[3];
                ch.h = sp[4];
                ch.crest = 1300 + 2400 * rnd.nextDouble();
                ch.warped = true;
                chains.add(ch);
            }
        for (Chain ch : chains) stamp(ch, pen);
        for (Chain ch : chains) {
            if (ch.kind == K_RIFT) riftLines.add(new double[][]{ch.x, ch.y, ch.z});
            int n = ch.x.length;
            double len = 0;
            for (int i = 0; i < n - 1; i++)
                len += R_KM * Math.acos(Math.max(-1, Math.min(1, ch.x[i] * ch.x[i + 1] + ch.y[i] * ch.y[i + 1] + ch.z[i] * ch.z[i + 1])));
            info.add(new double[]{ch.kind, len, ch.crest, Math.toDegrees(Math.atan2(ch.y[0], ch.x[0])), Math.toDegrees(Math.asin(ch.z[0])),
                    Math.toDegrees(Math.atan2(ch.y[n - 1], ch.x[n - 1])), Math.toDegrees(Math.asin(ch.z[n - 1]))});
        }
        if (PlanetLandforms.enabled) {
            float[] areaOf = new float[N];
            for (int k = 0; k < N; k++) areaOf[k] = land[k] ? (float) area[comp[k]] : 0f;
            landforms = new PlanetLandforms(seed, supercontinent, shift, land, dist, areaOf, aAct, gRange, gPlat, gT, gP,
                    wLat, cosLat, sinLat, cosLon, sinLon, tc);
        } else landforms = null;
        calibrate(gridE0);
        land = null;   // (only the building above needs it)
    }

    private static void relax(float[] dist, int[] src, int k, int from, float cost) {
        float v = dist[from] + cost;
        if (v < dist[k]) {
            dist[k] = v;
            src[k] = src[from];
        }
    }

    /** A wandering line through a landmass from a random inland cell, both ways; null if it comes out too short. */
    private Chain walk(SplittableRandom r, int[] cells, float[] dist, double minCoast, double follow, double length,
                       double minLength, boolean polarNorth, boolean polarSouth) {
        final double stepKm = 70;
        for (int attempt = 0; attempt < 40; attempt++) {
            int k0 = cells[r.nextInt(cells.length)];
            if (dist[k0] < minCoast || r.nextDouble() > cosLat[k0 / GW]) continue;
            if (follow > 0 && dist[k0] > follow) continue;
            double[] p0 = cellVec(k0), t0 = turn(p0, northAt(p0), 2 * Math.PI * r.nextDouble());
            double side = 0;
            if (follow > 0) {
                // a collision belt runs along its margin: start along the line of equal distance from the coast
                double bestD = Double.MAX_VALUE;
                for (int a = 0; a < 16; a++) {
                    double[] t = turn(p0, northAt(p0), a * Math.PI / 8);
                    double dv = Math.abs(dist[cellOf(step(p0, t.clone(), 150))] - dist[k0]);
                    if (dv < bestD) {
                        bestD = dv;
                        t0 = t;
                    }
                }
                side = dist[cellOf(step(p0, turn(p0, t0, Math.PI / 2), 150))] > dist[cellOf(step(p0, turn(p0, t0, -Math.PI / 2), 150))] ? 1 : -1;
            }
            List<double[]> fwd = new ArrayList<>(), back = new ArrayList<>();
            for (int dir = 0; dir < 2; dir++) {
                double[] p = p0, t = dir == 0 ? t0.clone() : new double[]{-t0[0], -t0[1], -t0[2]};
                double bend = 0;
                List<double[]> out = dir == 0 ? fwd : back;
                for (double d = 0; d < length / 2; d += stepKm) {
                    bend = 0.86 * bend + 0.035 * (r.nextDouble() + r.nextDouble() + r.nextDouble() - 1.5) * 2;
                    double steer = 0;
                    if (follow > 0) {
                        // hold the distance from the coast loosely (the inland side is to the left when side * way > 0)
                        double way = dir == 0 ? side : -side;
                        steer = Math.max(-0.07, Math.min(0.07, way * (dist[k0] - dist[cellOf(p)]) / 2500));
                    }
                    t = turn(p, t, bend + steer);
                    p = step(p, t, stepKm);
                    int k = cellOf(p);
                    double lat = latDeg[k / GW];
                    if (!land[k] || dist[k] < 45 || Math.abs(lat) > ((lat > 0 ? polarNorth : polarSouth) ? 60 : 80)) break;
                    out.add(p);
                }
            }
            int n = fwd.size() + back.size() + 1;
            if ((n - 1) * stepKm < minLength) continue;
            Chain ch = new Chain();
            ch.x = new double[n];
            ch.y = new double[n];
            ch.z = new double[n];
            int i = 0;
            for (int b = back.size() - 1; b >= 0; b--, i++) set(ch, i, back.get(b));
            set(ch, i++, p0);
            for (double[] q : fwd) set(ch, i++, q);
            ch.side = side;
            return ch;
        }
        return null;
    }

    private static void set(Chain ch, int i, double[] p) {
        ch.x[i] = p[0];
        ch.y[i] = p[1];
        ch.z[i] = p[2];
    }

    /** Half-widths and heights along a chain: massifs and passes, tapering to nothing at both ends. */
    private static void widths(SplittableRandom r, Chain ch, double w0) {
        int n = ch.x.length;
        ch.w = new double[n];
        ch.h = new double[n];
        double a = r.nextDouble(), b = r.nextDouble();
        for (int i = 0; i < n; i++) {
            a = 0.8 * a + 0.2 * r.nextDouble();
            b = 0.6 * b + 0.4 * r.nextDouble();
            double s = i / (double) (n - 1), taper = smooth(0, 0.12, s) * smooth(1, 0.88, s);
            ch.w[i] = w0 * (0.7 + 0.6 * a);
            ch.h[i] = taper * (0.4 + 0.6 * b);
        }
    }

    private void stamp(Chain ch, PlanetPeninsulas pen) {
        int n = ch.x.length;
        double zMin = 1, zMax = -1, wMax = 0;
        for (int i = 0; i < n; i++) {
            zMin = Math.min(zMin, ch.z[i]);
            zMax = Math.max(zMax, ch.z[i]);
            wMax = Math.max(wMax, ch.w[i]);
        }
        double reach = (ch.kind == K_SUTURE ? Math.max(wMax, ch.plateauWidth) : wMax) + 60 + 150;
        double latLo = Math.toDegrees(Math.asin(zMin)) - Math.toDegrees(reach / R_KM);
        double latHi = Math.toDegrees(Math.asin(zMax)) + Math.toDegrees(reach / R_KM);
        // bounding caps of runs of 8 segments
        int runs = (n + 6) / 8;
        double[] bx = new double[runs], by = new double[runs], bz = new double[runs], bc = new double[runs];
        for (int q = 0; q < runs; q++) {
            int i0 = q * 8, i1 = Math.min(n - 1, i0 + 8);
            double sx = 0, sy = 0, sz = 0;
            for (int i = i0; i <= i1; i++) {
                sx += ch.x[i];
                sy += ch.y[i];
                sz += ch.z[i];
            }
            double len = Math.sqrt(sx * sx + sy * sy + sz * sz);
            bx[q] = sx / len;
            by[q] = sy / len;
            bz[q] = sz / len;
            double ext = 0;
            for (int i = i0; i <= i1; i++)
                ext = Math.max(ext, Math.acos(Math.max(-1, Math.min(1, bx[q] * ch.x[i] + by[q] * ch.y[i] + bz[q] * ch.z[i]))));
            bc[q] = Math.cos(Math.min(Math.PI, ext + reach / R_KM));
        }
        IntStream.range(0, GH).parallel().forEach(g -> {
            if (latDeg[g] < latLo || latDeg[g] > latHi) return;
            for (int c = 0; c < GW; c++) {
                int k = g * GW + c;
                if (!land[k]) continue;
                double px = cosLat[g] * cosLon[c], py = cosLat[g] * sinLon[c], pz = sinLat[g];
                boolean near = false;
                for (int q = 0; q < runs && !near; q++) near = px * bx[q] + py * by[q] + pz * bz[q] >= bc[q];
                if (!near) continue;
                if (ch.warped) {
                    double[] w = pen.warp(px, py, pz);
                    px = w[0];
                    py = w[1];
                    pz = w[2];
                } else {
                    // bent and of uneven width: the place is moved (up to about 110 km) before the line is measured
                    float nx = (float) (PlanetMap.RC * px), ny = (float) (PlanetMap.RC * py), nz = (float) (PlanetMap.RC * pz);
                    double wx = 85 * nW1.GetNoise(nx, ny, nz) + 30 * nW2.GetNoise(nx, ny, nz);
                    double wy = 85 * nW1.GetNoise(nx + 911, ny, nz) + 30 * nW2.GetNoise(nx + 911, ny, nz);
                    double wz = 85 * nW1.GetNoise(nx, ny + 911, nz) + 30 * nW2.GetNoise(nx, ny + 911, nz);
                    px += wx / R_KM;
                    py += wy / R_KM;
                    pz += wz / R_KM;
                    double qn = 1 / Math.sqrt(px * px + py * py + pz * pz);
                    px *= qn;
                    py *= qn;
                    pz *= qn;
                }
                double best = Double.MAX_VALUE, bw = 1, bh = 0, bside = 1;
                for (int i = 0; i < n - 1; i++) {
                    double ax = ch.x[i], ay = ch.y[i], az = ch.z[i];
                    double ex = ch.x[i + 1] - ax, ey = ch.y[i + 1] - ay, ez = ch.z[i + 1] - az;
                    double t = ((px - ax) * ex + (py - ay) * ey + (pz - az) * ez) / (ex * ex + ey * ey + ez * ez);
                    t = t < 0 ? 0 : t > 1 ? 1 : t;
                    double fx = px - ax - t * ex, fy = py - ay - t * ey, fz = pz - az - t * ez;
                    double dk = Math.sqrt(fx * fx + fy * fy + fz * fz) * R_KM;
                    if (dk < best) {
                        best = dk;
                        bw = ch.w[i] + t * (ch.w[i + 1] - ch.w[i]);
                        bh = ch.h[i] + t * (ch.h[i + 1] - ch.h[i]);
                        bside = px * (ay * ch.z[i + 1] - az * ch.y[i + 1]) + py * (az * ch.x[i + 1] - ax * ch.z[i + 1])
                                + pz * (ax * ch.y[i + 1] - ay * ch.x[i + 1]) < 0 ? -1 : 1;
                    }
                }
                double range = 0, plat = 0;
                switch (ch.kind) {
                    case K_RIFT -> {
                        // twin shoulders with the floor between them; the walls face each other
                        double x = (best - 60) / (best < 60 ? 22 : 80);
                        range = ch.crest * bh * Math.exp(-x * x) * (bside > 0 ? 1 : 0.7);
                    }
                    case K_SPINE -> {
                        // the peninsula's own half-width and field height (0.1-0.45)
                        double w = 0.5 * bw + 25, x = best / w;
                        if (x < 1) range = ch.crest * Math.min(1.2, 0.5 + 1.6 * bh) * (bh > 0 ? 1 : 0) * (1 - x * x) * (1 - x * x);
                    }
                    default -> {
                        double x = best / bw;
                        if (x < 1) range = ch.crest * bh * (1 - x * x) * (1 - x * x);
                        // foothills beyond the range proper
                        range = Math.max(range, 0.14 * ch.crest * bh * Math.exp(-(best / (1.6 * bw)) * (best / (1.6 * bw))));
                        if (ch.plateau > 0 && bside * ch.side > 0)
                            plat = ch.plateau * Math.min(1, 1.6 * bh) * smooth(0, 0.6 * bw, best) * smooth(ch.plateauWidth, 0.65 * ch.plateauWidth, best);
                    }
                }
                if (range > gRange[k]) gRange[k] = (float) range;
                if (plat > gPlat[k]) gPlat[k] = (float) plat;
                // a range or plateau by a low coast leaves only a narrow coastal plain
                if (gOpen[k] > 0) gOpen[k] = (float) Math.max(gOpen[k], wLat[g] * smooth(600, 1400, Math.max(range, plat)));
            }
        });
    }

    // =========================================================================
    // Sampling
    // =========================================================================

    /**
     * The relief at canonical (col, row), read at unit vector {@code pu}: {uplands (m, before {@link #gainA}),
     * ranges (m, before {@link #gainB}), cliffed coast 0-1, landforms (m, no gain), multiplier of the rugged lever}.
     */
    private double[] shape(double col, double row, double[] pu) {
        double open = PlanetMap.bilinear(gOpen, col, row), cliff = PlanetMap.bilinear(gCliff, col, row);
        if (fromPlates) return shapePlates(col, row, pu, open, cliff);
        if (open < 1e-3) return new double[]{0, 0, cliff, 0, 1, 0};
        double env = PlanetMap.bilinear(gRange, col, row), plat = PlanetMap.bilinear(gPlat, col, row);
        double u2 = sph(nU2, pu), u = sph(nU1, pu) + 0.4 * u2;
        // uplands and shields against basins; in escarpment country their rim is a step
        double es = smooth(0.0, 0.35, sph(nE, pu));
        double up = (1 - es) * smooth(0.10, 0.42, u) + es * smooth(0.22, 0.28, u);
        double upland = up * (600 + 600 * smooth(0.2, 0.65, u));
        // a plateau's outline is ragged, with basins let into it
        plat *= smooth(-0.34, 0.02, sph(nE, pu, 517) + 0.35 * u2) * (0.9 + 0.2 * u2);
        // hills: the higher the ground they stand on, the higher
        double amp = 45 + 0.42 * upland + 0.10 * plat + 0.12 * Math.max(0, env);
        double a = Math.max(0.3 * upland, upland + amp * (0.7 * sph(nH1, pu) + 0.45 * sph(nH2, pu)));
        // a cliffed coast stands high from the shore on: a coastal upland of 100 to 500 m, uneven along the coast
        if (cliff > 0.05) a = Math.max(a, cliff * (110 + 420 * smooth(-0.35, 0.4, sph(nBelt, pu, 97))) * (0.85 + 0.3 * sph(nH1, pu)));
        double b = 0;
        if (fromPlates) {
            // the eroded relief carries its valleys and ridges at the grid's scale; finer ones vary it a little
            b = env * (0.9 + 0.2 * sph(nR2, pu));
            double[] r = {a, b, Math.max(0, env), 0, 1, plat, 0};
            if (landforms != null) landforms.apply(col, row, pu, r);
            // (a province that replaces the plateau takes it out of the relief)
            return new double[]{open * r[0], open * (r[1] - (plat - r[5])), cliff, open * r[3], r[4], open * r[6]};
        }
        if (env > 1) {
            // massifs, passes and intermontane basins along a range; ridges and valleys across it
            double r1 = 0.5 + 0.5 * sph(nR1, pu), r2 = 0.5 + 0.5 * sph(nR2, pu);
            b = env * Math.max(0.1, Math.min(1.12, 0.12 + 0.5 * r1 * Math.sqrt(r1) + 0.5 * r2 * Math.sqrt(r2)));
        }
        double[] r = {a, b, env, 0, 1, plat, 0};
        if (landforms != null) landforms.apply(col, row, pu, r);
        a = r[0];
        b = r[1];
        plat = r[5];
        // a range on a plateau stands on it with its upper part only (its roots are the plateau)
        return new double[]{open * a, open * (plat + b - 0.8 * Math.min(plat, b)), cliff, open * r[3], r[4], open * r[6]};
    }

    /**
     * With the plates: no uplands, basins or hills of noise. The ground is the continental platform
     * ({@link ContinentalIsostasy}: freeboard, stretched margins and aulacogens) plus the relief the plates' uplift,
     * dynamic topography and swells left after erosion and flexure (foreland basins and forebulges included); a
     * cliffed coast still stands high from the shore. Returns {@link #shape}'s values and, last, the platform (m).
     */
    private double[] shapePlates(double col, double row, double[] pu, double open, double cliff) {
        double base = PlanetMap.bilinear(gBase, col, row);
        double env = PlanetMap.bilinear(gRange, col, row), plat = PlanetMap.bilinear(gPlat, col, row);
        double a = 0, fine = fine(col, row);
        // (rivers, valleys and ridges at the hint's own resolution; the rocky coasts rose before they were cut)
        if (fine > 0) env = fine - base;
        // a cliffed coast stands high from the shore on: a coastal upland of 100 to 500 m, uneven along the coast
        else if (cliff > 0.05) a = Math.max(a, cliff * (110 + 420 * smooth(-0.35, 0.4, sph(nBelt, pu, 97))) * (0.85 + 0.3 * sph(nH1, pu)) - Math.max(0, base + env));
        double[] r = {a, env, Math.max(0, env), 0, 1, plat, 0};
        if (landforms != null && open > 1e-3) landforms.apply(col, row, pu, r, fine > 0);
        // (a province that replaces the plateau takes it out of the relief)
        // (the eroded surface already comes down to its coasts: only the polar regions take it away)
        double rise = fine > 0 ? latWeight(row) * env + open * (r[1] - env - (plat - r[5])) : open * (r[1] - (plat - r[5]));
        return new double[]{open * r[0], rise, cliff, open * r[3], r[4], open * r[6], base, fine > 0 ? 1 : 0};
    }

    /** What the plates' eroded relief stands on, and how rugged it is: its local relief over about 90 km. */
    private void eroded(PlanetTectonics tc, float[] e0, boolean[] land) {
        final int N = GW * GH;
        gRug = new float[N];
        gBase = new float[N];
        float[] z = tc.surface;
        for (int k = 0; k < N; k++) gBase[k] = e0[k] > 0 ? tc.iso.platform[k] : 0f;
        for (int g = 0; g < GH; g++)
            for (int c = 0; c < GW; c++) {
                int k = g * GW + c;
                if (!land[k]) continue;
                float lo = z[k], hi = z[k];
                for (int dg = -1; dg <= 1; dg++)
                    for (int dc = -1; dc <= 1; dc++) {
                        int gg = Math.max(0, Math.min(GH - 1, g + dg)), q = gg * GW + Math.floorMod(c + dc, GW);
                        if (!land[q]) continue;
                        lo = Math.min(lo, z[q]);
                        hi = Math.max(hi, z[q]);
                    }
                gRug[k] = (float) smooth(150, 1100, hi - lo);
            }
    }

    /** The plates' eroded surface (m) at canonical (col, row), between its cells; 0 where there is none. */
    private double fine(double col, double row) {
        if (gFine == null) return 0;
        double y = Math.max(0, Math.min(2 * PlanetMap.ZP, row + PlanetMap.ZP));
        int x0 = (int) Math.floor(col), y0 = Math.min(2 * PlanetMap.ZP - 1, (int) y);
        double fx = col - x0, fy = y - y0, sw = 0, s = 0;
        for (int i = 0; i < 4; i++) {
            double w = ((i & 1) == 0 ? 1 - fx : fx) * ((i & 2) == 0 ? 1 - fy : fy);
            if (w <= 0) continue;
            int e = gFine[(y0 + (i >> 1)) * PlanetMap.NC + Math.floorMod(x0 + (i & 1), PlanetMap.NC)];
            if (e <= 0) continue;
            sw += w;
            s += w * e;
        }
        return sw > 1e-6 ? s / sw : 0;
    }

    /** Whether the relief is the large relief of worlds made now ({@link WorldTectonics#MARGINS}). */
    boolean large() {
        return gFine != null;
    }

    /** Whether a canonical row takes its land and sea from the plates as they are, outside the polar regions. */
    boolean plain(double row) {
        return gFine != null && latWeight(row) >= 0.999;
    }

    /** Whether the plates' erosion run worked out the ground at canonical (col, row), outside the polar regions. */
    boolean worked(double col, double row) {
        return plain(row) && fine(col, row) > 0;
    }

    /** How much of the relief a canonical row keeps, 0-1 (it fades out towards the polar regions). */
    double latWeight(double row) {
        double gy = (Math.max(-PlanetMap.ZP, Math.min(PlanetMap.ZP, row)) - GR0) / G;
        int y0 = Math.max(0, Math.min(GH - 2, (int) Math.floor(gy)));
        double fy = Math.max(0, Math.min(1, gy - y0));
        return wLat[y0] * (1 - fy) + wLat[y0 + 1] * fy;
    }

    /** Cliffed coast, 0-1, at canonical (col, row): smooth, periodic in col; none in the polar regions. */
    double cliff(double col, double row) {
        return PlanetMap.bilinear(gCliff, col, row) * latWeight(row);
    }

    /** Targets (m) above 5,600 m, pressed towards 6,800 m: the terrain model has seen few means of a cell that high. */
    private static double pressed(double e) {
        return e > 5600 ? 5600 + 1200 * Math.tanh((e - 5600) / 1200) : e;
    }

    private static double lift(double e0, double[] ab, double ga, double gb) {
        if (ab.length > 7 && ab[7] > 0) {
            // with the plates' eroded surface: it is the ground, down to the shore
            double e = Math.max(1, ab[6] + ab[0] + ab[1] + ab[3]);
            return pressed(e);
        }
        if (ab.length > 6) {
            // with the plates: the platform and its relief; the lowland field only keeps land land at the coast
            double c1 = 1 - Math.min(1, ab[2]);
            double rel = ga * ab[0] + gb * ab[1] + ab[3];
            double e = ab[6] + smooth(0, 6 + 110 * c1 * c1, Math.max(e0, ab[6])) * rel;
            e = Math.max(e, 0.4 * e0);
            return pressed(e);
        }
        // (lowlands a fifth lower: the model lifts them; the relief comes in over the first metres above the sea on
        // a cliffed coast, over the first 100 m on a low one)
        double c1 = 1 - Math.min(1, ab[2]);
        double e = 0.8 * e0 + smooth(0, 6 + 110 * c1 * c1, e0) * (ga * ab[0] + gb * ab[1] + ab[3]);
        // (a foreland basin or graben below the lowland stays land)
        e = Math.max(e, 0.4 * e0);
        return pressed(e);
    }

    /** The sea floor (m) where the lowland elevation is {@code e0} (m, at or below the sea): the plates' depth offshore. */
    float seaFloor(float e0, double col, double row) {
        if (sea == null) return e0;
        double w = smooth(-1500, -3000, e0);
        if (w <= 0) return e0;
        double f = sea.at(col, row);
        return (float) Math.min(-30, e0 * (1 - w) + f * w);
    }

    /** The hint elevation (m) of land whose lowland elevation is {@code e0} (m, above the sea). */
    float raise(float e0, double col, double row, double[] pu) {
        return (float) lift(e0, shape(col, row, pu), gainA, gainB);
    }

    /**
     * How much the hint's climate is to say "rugged" at canonical (col, row), 0-1: hills, uplands and the flanks of
     * ranges. Not the plains, and not the high ranges and plateaus: the model draws those rugged from their height
     * alone, and a cooler hint lowers them (real-model strips, 2026-12-16: relief inside a coarse cell of uplands 97 m
     * without and 182 m with the lever; ground hinted above 3,000 m came out 280 m higher without it and 230 m lower with it).
     */
    float rugged(double col, double row, double[] pu) {
        double[] ab = shape(col, row, pu);
        double up = gainA * ab[0] + gainB * ab[1] + ab[3];
        // (the landforms set it: none on basin floors and mesa treads, all of it on their ranges and risers; cold
        // ranges get it whatever their height, for their glacial relief)
        double rug = smooth(40, 450, up) * smooth(2400, 1300, up) * Math.max(0, Math.min(1, ab[4]));
        if (gRug != null) {
            // the plates' relief says how rugged: shields and forelands little, worn ranges some, young ranges much
            double rl = PlanetMap.bilinear(gRug, col, row);
            rug = smooth(2400, 1300, up) * Math.max(0, Math.min(1, ab[4])) * Math.max(smooth(40, 450, up) * (0.25 + 0.75 * rl), rl);
        }
        return (float) Math.max(rug, Math.min(1, ab[5]));
    }

    /**
     * What the model makes of a hint elevation (m), on average: it follows the hint (r 0.93-0.96) but lifts hinted
     * uplands, most where the climate lever is on (three real-model strips, 2026-12-16, by hint class: below 300 m
     * +30 m, 300-600 m +50 to +100 m, 600-1,500 m +130 to +230 m, higher ground about as hinted).
     */
    static double modelOf(double e) {
        return e + table(MODEL_E, MODEL_D, e);
    }

    private static final double[] MODEL_E = {0, 150, 450, 1000, 1500, 2200, 3000, 6000};
    private static final double[] MODEL_D = {15, 30, 85, 200, 170, 80, 50, 0};

    private static double table(double[] xs, double[] ys, double x) {
        if (x <= xs[0]) return ys[0];
        for (int i = 1; i < xs.length; i++)
            if (x <= xs[i]) return ys[i - 1] + (x - xs[i - 1]) / (xs[i] - xs[i - 1]) * (ys[i] - ys[i - 1]);
        return ys[ys.length - 1];
    }

    /** Solves the two gains on an equal-area sample of the land outside the polar regions. */
    private void calibrate(float[] gridE0) {
        int[] rowN = new int[GH];
        int total = 0;
        for (int g = 0; g < GH; g++) total += rowN[g] = (int) Math.round(GW * Math.max(0, cosLat[g]) * (Math.abs(GR0 + g * G) > ZP ? 0 : 1));
        int[] at = new int[total];
        int m = 0;
        for (int g = 0; g < GH; g++)
            for (int i = 0; i < rowN[g]; i++) {
                int k = g * GW + (int) ((long) i * GW / rowN[g]);
                if (gridE0[k] > 0 && polarWeight(g) > 0.5) at[m++] = k;
            }
        final int n = m;
        if (n < 100) return;
        double[][] ab = new double[n][];
        IntStream.range(0, n).parallel().forEach(i -> {
            int k = at[i];
            ab[i] = shape((k % GW) * G, Math.max(-ZP, Math.min(ZP, GR0 + (k / GW) * G)), noiseVec(k));
        });
        double ga = 1, gb = 1;
        // (with the plates the relief is in metres from the physics: no gains are fitted, the shares are only measured)
        for (int it = 0; it < (fromPlates ? 0 : 4); it++) {
            double lo = 0.6, hi = 1.3;
            for (int q = 0; q < 14; q++) {
                gb = 0.5 * (lo + hi);
                if (share(gridE0, at, ab, n, ga, gb, 2000) > TARGET_2000) hi = gb;
                else lo = gb;
            }
            lo = 0.3;
            hi = 1.5;
            for (int q = 0; q < 14; q++) {
                ga = 0.5 * (lo + hi);
                if (share(gridE0, at, ab, n, ga, gb, 1000) > TARGET_1000) hi = ga;
                else lo = ga;
            }
        }
        gainA = (float) ga;
        gainB = (float) gb;
        double[] th = {500, 1000, 2000, 3000};
        for (int i = 0; i < 4; i++) shares[i] = share(gridE0, at, ab, n, ga, gb, th[i]);
    }

    /** 1 outside the polar regions, 0 in them (the grid row's relief weight, as stamped into {@link #gOpen}). */
    private double polarWeight(int g) {
        return Math.abs(latDeg[g]) < 56 ? 1 : 0;
    }

    private static double share(float[] e0, int[] at, double[][] ab, int n, double ga, double gb, double above) {
        int hit = 0;
        for (int i = 0; i < n; i++) if (modelOf(lift(e0[at[i]], ab[i], ga, gb)) > above) hit++;
        return hit / (double) n;
    }
}
