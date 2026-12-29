package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Regional landforms of a planet, on top of {@link PlanetOrogeny}'s ranges and uplands: provinces drawn into the
 * hint's elevation, placed by a tectonic and climatic rule, with the hint's "rugged" climate lever set inside them.
 * Only what the coarse model measurably follows is here (real-model strips, 2026-12-16): it keeps relief that is
 * about 50 km across and more, and draws its own texture below that. So:
 * <ul>
 *   <li><b>Basin and range</b> in dry interiors, most behind active margins: tilted ranges with basins between them,
 *   striking along the margin, 55-75 km apart (at 34-48 km, as in the Great Basin, the model kept the province's
 *   height but not the ranges: their correlation with the hint after a high-pass was 0.14; at 70 km 0.30, with the
 *   spectral peak at the hint's own spacing).</li>
 *   <li><b>Volcanoes</b>: large cones on the seaward flank of the cordilleras of active margins, 150-250 km apart
 *   (cones 30-50 km across on the crest were lost), and isolated giants on hotspots in the interiors (Kilimanjaro).
 *   Fields of smaller cones, calderas and inselbergs 25-35 km across did not come through and are left out.</li>
 *   <li><b>Mesas and dissected plateaus</b> in dry interior uplands: a plateau cut down in steps (Colorado Plateau).</li>
 *   <li><b>Piedmonts</b> in front of every major range: a belt of foothills, then an apron falling away.</li>
 *   <li><b>Domes and massifs</b> 110-280 km across in old interiors (Black Hills, Adirondacks, Ozarks).</li>
 * </ul>
 * <b>Glacial character</b> (broad troughs between sharp ridges and the rugged lever where ranges are cold) is here but
 * off: in-cell relief in cold ranges rose 21 % on one seed and fell 1-5 % on two others, where the lever lowered the
 * ranges about 200 m ({@code -Dtd.planet.glacial=true} turns it on).
 * Cuestas (scarps a cell wide) did not come through either. Geometry is on the sphere in the grid's own frame (as
 * {@link PlanetOrogeny}'s chains), noises at the continents' frame like the rest of the relief, so all of it
 * repeats east-west and folds over the poles exactly. Each world draws its own mix: a type may be missing, and the
 * counts and sizes vary.
 */
final class PlanetLandforms implements java.io.Serializable {
    static boolean enabled = !"false".equals(System.getProperty("td.planet.landforms"));
    /** Types switched off for tests, by name (comma separated). */
    private static final String OFF = System.getProperty("td.planet.lfOff", "");

    static final int BR = 0, VOLC = 1, MESA = 2, PIED = 3, DOME = 4, GLAC = 5;
    static final String[] NAMES = {"br", "volc", "mesa", "pied", "dome", "glac"};
    /** Point features: an arc volcano, a hotspot giant. */
    static final int P_CONE = 0, P_GIANT = 1;
    /** How much of the rugged lever cold ranges get, 0-1. */
    private static final double GLAC_LEVER = 0.8;
    /** Mean of the glacial trough noise's shape (measured: 0.40), so the troughs keep a range's mean height. */
    private static final double GLAC_MEAN = 0.40;

    private static final int G = PlanetMap.G, GW = PlanetMap.GW, GH = PlanetMap.GH, GR0 = PlanetMap.GR0;
    private static final int ZP = PlanetMap.ZP, NC = PlanetMap.NC;
    private static final double R_KM = PlanetPeninsulas.R_KM;
    private static final double CELL_KM = G * PlanetMap.KM_PER_CELL;

    private static boolean on(int type) {
        // (glacial character is off unless asked for: on the final strips it did not come through on two seeds of
        // three, where it lowered cold ranges about 200 m and made them no more rugged)
        if (type == GLAC && !com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.glacialLandforms()) return false;
        return enabled && !Arrays.asList(OFF.split(",")).contains(NAMES[type]);
    }

    /** An areal province: centre and frame (grid frame), radius, and its own numbers. */
    private static final class Prov implements java.io.Serializable {
        int type;
        double cx, cy, cz, tx, ty, tz, nx, ny, nz;
        double rad, cosReach, p0, p1, p2, p3, off;
    }

    private final Prov[] provs;
    /** From the plates (null without): Laramide uplift weight and distance from the trench (km); flood basalt weight. */
    private final float[] gFlat, gFlatD, gTrap;
    /** Spacing (km) and height (m) of the Laramide uplifts; flood basalt thickness (m). */
    private double lamL, hL, trapH;
    // point features (grid frame), and per grid cell the ones that reach it
    final double[] qx, qy, qz, qr, qh;   // (read by Volcanism)
    private final int[][] bucket = new int[GW * GH][];
    /** Piedmonts: distance (km) over land from the body of the nearest major range, and that range's envelope (m). */
    final float[] gPiedD, gPiedH;
    /** Glacial: how cold each grid cell is for its ranges, 0-1. */
    final float[] gCold;
    private final boolean pied, glac;
    /**
     * Whether the plates set the provinces' heights: the ground they stand on is then the plates' (a back-arc's heat, a
     * swell), basin and range only cuts tilted blocks into it and a mesa plateau is only cut down in steps from it.
     */
    private final boolean fromPlates;
    private final double cosShift, sinShift;
    private final FastNoiseLite nEdge, nWarp, nSeg, nMesa, nMesa2, nFoot, nGlac;

    /** Placed provinces: {type, radius km, col, row}; point features: {kind, col, row, radius km, height m}. */
    final List<double[]> provinces = new ArrayList<>();
    final List<double[]> points = new ArrayList<>();

    private static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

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

    private static double sph(FastNoiseLite n, double[] u, double off) {
        return n.GetNoise((float) (PlanetMap.RC * u[0] + off), (float) (PlanetMap.RC * u[1] - 0.7 * off),
                (float) (PlanetMap.RC * u[2] + 0.4 * off));
    }

    /**
     * All arrays are on {@link PlanetMap}'s grid.
     *
     * @param land  land
     * @param dist  distance from the coast (km)
     * @param area  area (M km2) of the cell's landmass
     * @param act   active margin behind the cell, 0-1
     * @param range range envelope (m)
     * @param plat  plateau base (m)
     * @param gT    sea-level temperature (degC)
     * @param gP    precipitation (mm)
     * @param wLat  relief weight of each grid row (0 in the polar regions)
     */
    PlanetLandforms(long seed, boolean supercontinent, int shift, boolean[] land, float[] dist, float[] area, float[] act,
                    float[] range, float[] plat, float[] gT, float[] gP, double[] wLat,
                    double[] cosLat, double[] sinLat, double[] cosLon, double[] sinLon, PlanetTectonics tc) {
        int s = (int) (seed ^ (seed >>> 32));
        nEdge = noise(s ^ 0x4001, 1f / 40f, 2, false);
        nWarp = noise(s ^ 0x4002, 1f / 14f, 2, false);
        nSeg = noise(s ^ 0x4003, 1f / 15f, 2, false);
        nMesa = noise(s ^ 0x4004, 1f / 8f, 2, false);
        nMesa2 = noise(s ^ 0x4005, 1f / 2.5f, 2, false);
        nFoot = noise(s ^ 0x4006, 1f / 3.5f, 3, true);
        nGlac = noise(s ^ 0x4007, 1f / 4f, 3, true);
        double sa = 2 * Math.PI * shift / NC;
        cosShift = Math.cos(sa);
        sinShift = Math.sin(sa);
        // (with the large relief the erosion run lays the foothills and the aprons)
        final boolean large = tc != null && tc.margins;
        pied = on(PIED) && !large;
        glac = on(GLAC);
        SplittableRandom rnd = new SplittableRandom(seed ^ 0x1A2DF0A35L);
        // the plates' provinces: Laramide uplifts over flat slabs, flood basalts, basin and range where a slab rolled back
        if (tc != null) {
            gFlat = tc.gFlat;
            gFlatD = tc.gFlatD;
            gTrap = tc.gTrap;
            SplittableRandom r2 = new SplittableRandom(seed ^ 0x1A4A3D1EL);
            lamL = 150 + 50 * r2.nextDouble();
            hL = 1600 + 900 * r2.nextDouble();
            trapH = tc.traps.isEmpty() ? 900 : tc.traps.get(0)[4];
        } else {
            gFlat = gFlatD = gTrap = null;
        }
        final float[] roll = tc != null ? tc.gRoll : null;
        fromPlates = tc != null && tc.iso != null;
        // with the plates: how much the young (back-arc heat, dynamic, swell) uplift raised the platform (m)
        final float[] young = new float[GW * GH];
        if (fromPlates)
            for (int k = 0; k < young.length; k++) young[k] = tc.iso.hotNow[k] + tc.iso.dynamic[k] + tc.iso.swell[k];
        final int N = GW * GH;
        double[] latDeg = new double[GH];
        for (int g = 0; g < GH; g++) latDeg[g] = Math.toDegrees(Math.asin(sinLat[g]));
        // counts scale with the land outside the polar regions (Earth's: about 110 M km2)
        double landA = 0;
        for (int k = 0; k < N; k++) if (land[k] && wLat[k / GW] > 0.99) landA += CELL_KM * CELL_KM * cosLat[k / GW] / 1e6;
        double perEarth = (supercontinent ? 1.3 : 1.0) * landA / 110.0;
        List<Prov> out = new ArrayList<>();
        List<double[]> pts = new ArrayList<>();

        // ---- mesas and dissected plateaus: dry interior uplands
        if (on(MESA) && rnd.nextDouble() < 0.8) {
            int n = (int) Math.round(perEarth * (0.6 + 2.2 * rnd.nextDouble()));
            // (with the plates: flat-lying cover lifted by a young broad uplift, undeformed: the Colorado Plateau)
            place(out, rnd, n, MESA, 200, 420, k -> land[k] && dist[k] > 200 && range[k] < 600 && gP[k] < 620
                    && Math.abs(latDeg[k / GW]) > 10 && Math.abs(latDeg[k / GW]) < 52 && area[k] > 2 && wLat[k / GW] > 0.99
                    && (!fromPlates || young[k] > 500 && tc.thickNow[k] < 20 && tc.colFlux[k] <= 0),
                    k -> 1, dist, cosLat, sinLat, cosLon, sinLon, p -> {
                        p.p0 = 1300 + 700 * rnd.nextDouble();  // top level (m)
                        p.p1 = 260 + 200 * rnd.nextDouble();   // riser (m)
                        p.p2 = 2 + rnd.nextInt(2);             // levels below the top
                    });
        }
        // ---- basin and range: dry interiors, most behind active margins
        if (on(BR) && rnd.nextDouble() < 0.9) {
            int n = (int) Math.round(perEarth * (1 + 3 * rnd.nextDouble()));
            // (with the plates: only where the crust stretches, behind a margin whose past flat slab rolled back; the
            // climate does not decide where it is)
            place(out, rnd, n, BR, 230, 520, fromPlates
                    ? k -> land[k] && dist[k] > 150 && roll[k] > 0.3 && range[k] < 1500 && wLat[k / GW] > 0.99
                    : k -> land[k] && dist[k] > 220 && range[k] < 700 && plat[k] < 700 && gP[k] < 480
                    && Math.abs(latDeg[k / GW]) > 12 && Math.abs(latDeg[k / GW]) < 52 && area[k] > 2 && wLat[k / GW] > 0.99,
                    k -> 0.25 + act[k] + (roll != null ? 3 * roll[k] : 0), dist, cosLat, sinLat, cosLon, sinLon, p -> {
                        p.p0 = 900 + 500 * rnd.nextDouble();     // basin floor (m)
                        p.p1 = 900 + 900 * rnd.nextDouble();     // ranges above the floor (m)
                        // spacing (km): with the large relief as in the Great Basin (25-35 km), which its known ground
                        // carries; else what the model follows
                        p.p2 = large ? 26 + 9 * rnd.nextDouble() : 55 + 20 * rnd.nextDouble();
                        p.p3 = rnd.nextDouble() < 0.5 ? 1 : -1;  // which side of the blocks is the fault scarp
                    });
        }
        // ---- domes and massifs: old interiors
        // (with the plates the domes are the plume swells, ContinentalIsostasy, with their volcanic fields)
        if (on(DOME) && !fromPlates) {
            int n = (int) Math.round(perEarth * (1 + 5 * rnd.nextDouble()));
            place(out, rnd, n, DOME, 55, 140, k -> land[k] && dist[k] > 240 && range[k] < 500 && plat[k] < 500
                    && Math.abs(latDeg[k / GW]) < 60 && wLat[k / GW] > 0.99,
                    k -> 1, dist, cosLat, sinLat, cosLon, sinLon, p -> p.p0 = 700 + 900 * rnd.nextDouble());
        }
        // ---- volcanoes
        if (on(VOLC)) {
            // arcs: stratovolcanoes along the cordilleras of active margins, above the slab where it is 100-120 km
            // deep with the plates (England, Engdahl and Thatcher 2004), none over a flat slab; without them on the
            // seaward flank of a real cordillera. Irregular, as real arcs are: clusters, pairs and gaps, 50-70 km
            // between neighbours on average with a wide spread (de Bremaeker, Huchon and Le Pichon 1984; Andes,
            // Cascades), in volcanic zones with gaps between them (the Andes' four zones)
            FastNoiseLite seg = noise(s ^ 0x4010, 1f / 130f, 2, false);
            List<Integer> cand = new ArrayList<>();
            for (int k = 0; k < N; k++) {
                if (!land[k] || area[k] < 0.4 || wLat[k / GW] < 0.99) continue;
                if (tc != null) {
                    if (tc.gArc[k] < 0.5) continue;
                } else if (act[k] < 0.55 || dist[k] < 35 || dist[k] > 175) continue;
                // a range behind: the cordillera itself, not a lowland coast
                if (rangeNear(range, k, 2) < (tc != null ? 1200 : 1500) || range[k] < 700) continue;
                double[] u = cellVec(k, cosLat, sinLat, cosLon, sinLon);
                if (seg.GetNoise((float) (PlanetMap.RC * u[0]), (float) (PlanetMap.RC * u[1]), (float) (PlanetMap.RC * u[2])) < -0.25) continue;
                cand.add(k);
            }
            SplittableRandom ra = new SplittableRandom(seed ^ 0xA2CF01CAL);
            final float[] along = tc != null ? tc.dSub : dist;
            List<double[]> arc = PlanetSeaFloor.arcCluster(cand, ra, k -> cellVec(k, cosLat, sinLat, cosLon, sinLon), k -> {
                int g = k / GW, c = k % GW;
                double gx = along[g * GW + (c + 1) % GW] - along[g * GW + (c + GW - 1) % GW];
                double gy = g > 0 && g < GH - 1 ? along[k - GW] - along[k + GW] : 0;
                if (!(Math.abs(gx) < 1e6) || !(Math.abs(gy) < 1e6)) return new double[]{0, 0};
                return new double[]{gx / Math.max(0.05, cosLat[g]), gy};
            }, 72, 12);
            for (double[] q : arc) {
                int kq = PlanetTectonics.cellOf(q);
                if (!land[kq]) continue;
                // volumes: lognormal, median 120 km3 (Rainier 140, Shasta 350); cones 0.18 as high as wide in radius
                double v = Math.exp(Math.log(120) + 0.8 * gaussian(ra));
                double r = Math.max(8, Math.min(24, Math.cbrt(v / (Math.PI * 0.2 * 0.18))));
                pts.add(new double[]{P_CONE, q[0], q[1], q[2], r, Math.min(3600, 0.18 * r * 1000)});
            }
            // the plates' continental plumes: a large strato-shield volcano in the middle of each volcanic field
            // (Cantal, Mont Dore: 50-70 km across)
            if (tc != null)
                for (double[] h : tc.plumes) {
                    double[] q = {h[0], h[1], h[2]};
                    if (tooClose(pts, q, 120)) continue;
                    double big = Math.min(1, h[3] / 2.5);
                    pts.add(new double[]{P_GIANT, q[0], q[1], q[2], 26 + 14 * big + 6 * rnd.nextDouble(), 900 + 1100 * big + 300 * rnd.nextDouble()});
                }
            // hotspot giants in the interiors (Kilimanjaro, Elbrus): a few per world
            int giants = tc != null ? 0 : (int) Math.round(perEarth * (1 + 3 * rnd.nextDouble()));
            for (int t = 0; t < 400 && giants > 0; t++) {
                int k = rnd.nextInt(N);
                if (!land[k] || dist[k] < 200 || range[k] > 1500 || wLat[k / GW] < 0.99 || Math.abs(latDeg[k / GW]) > 55) continue;
                double[] q = jitter(cellVec(k, cosLat, sinLat, cosLon, sinLon), rnd);
                if (tooClose(pts, q, 250)) continue;
                double big = rnd.nextDouble();
                pts.add(new double[]{P_GIANT, q[0], q[1], q[2], 28 + 20 * big, 2600 + 2000 * big});
                giants--;
            }
        }

        provs = out.toArray(new Prov[0]);
        for (Prov p : provs) {
            int[] cr = colRow(new double[]{p.cx, p.cy, p.cz});
            provinces.add(new double[]{p.type, p.rad, cr[0], cr[1]});
        }
        int np = pts.size();
        qx = new double[np];
        qy = new double[np];
        qz = new double[np];
        qr = new double[np];
        qh = new double[np];
        List<List<Integer>> b = new ArrayList<>(N);
        for (int k = 0; k < N; k++) b.add(null);
        for (int i = 0; i < np; i++) {
            double[] q = pts.get(i);
            qx[i] = q[1];
            qy[i] = q[2];
            qz[i] = q[3];
            qr[i] = q[4];
            qh[i] = q[5];
            int[] cr = colRow(new double[]{q[1], q[2], q[3]});
            points.add(new double[]{q[0], cr[0], cr[1], qr[i], qh[i]});
            int g0 = (int) Math.round((double) (cr[1] - GR0) / G), c0 = Math.floorMod((int) Math.round(cr[0] / (double) G), GW);
            int dg = (int) Math.ceil(qr[i] / CELL_KM) + 1;
            for (int g = Math.max(0, g0 - dg); g <= Math.min(GH - 1, g0 + dg); g++) {
                int dc = Math.min(GW / 2, (int) Math.ceil(qr[i] / (CELL_KM * Math.max(0.05, cosLat[g]))) + 1);
                for (int c = c0 - dc; c <= c0 + dc; c++) {
                    int k = g * GW + Math.floorMod(c, GW);
                    if (b.get(k) == null) b.set(k, new ArrayList<>(2));
                    b.get(k).add(i);
                }
            }
        }
        for (int k = 0; k < N; k++) {
            List<Integer> l = b.get(k);
            if (l == null) continue;
            int[] a = new int[l.size()];
            for (int i = 0; i < a.length; i++) a[i] = l.get(i);
            bucket[k] = a;
        }

        // ---- piedmonts: distance over land from the body of every major range (envelope above 1,800 m)
        gPiedD = new float[N];
        gPiedH = new float[N];
        if (pied) {
            int[] src = new int[N];
            Arrays.fill(gPiedD, Float.MAX_VALUE);
            Arrays.fill(src, -1);
            for (int k = 0; k < N; k++)
                if (land[k] && range[k] > 1800) {
                    gPiedD[k] = 0;
                    src[k] = k;
                }
            float dy = (float) CELL_KM;
            for (int round = 0; round < 2; round++) {
                for (int g = 0; g < GH; g++) {
                    float dx = (float) (CELL_KM * Math.max(0.02, cosLat[g])), dd = (float) Math.hypot(dx, dy);
                    for (int cc = 0; cc < 2 * GW; cc++) {
                        int c = cc % GW, k = g * GW + c, w = g * GW + (c + GW - 1) % GW;
                        if (!land[k]) continue;
                        relax(k, w, dx, src);
                        if (g > 0) {
                            relax(k, k - GW, dy, src);
                            relax(k, w - GW, dd, src);
                            relax(k, (g - 1) * GW + (c + 1) % GW, dd, src);
                        }
                    }
                }
                for (int g = GH - 1; g >= 0; g--) {
                    float dx = (float) (CELL_KM * Math.max(0.02, cosLat[g])), dd = (float) Math.hypot(dx, dy);
                    for (int cc = 2 * GW - 1; cc >= 0; cc--) {
                        int c = cc % GW, k = g * GW + c, e = g * GW + (c + 1) % GW;
                        if (!land[k]) continue;
                        relax(k, e, dx, src);
                        if (g < GH - 1) {
                            relax(k, k + GW, dy, src);
                            relax(k, e + GW, dd, src);
                            relax(k, (g + 1) * GW + (c + GW - 1) % GW, dd, src);
                        }
                    }
                }
            }
            for (int k = 0; k < N; k++) {
                if (src[k] < 0 || gPiedD[k] > 400) {
                    gPiedD[k] = 400;
                    gPiedH[k] = 0;
                } else gPiedH[k] = range[src[k]];
            }
            // (the source's envelope varies from cell to cell: smoothed, so the apron does not show the grid)
            PlanetMap.blur(gPiedH, 1, 1);
        } else Arrays.fill(gPiedD, 400);

        // ---- glacial: ranges in cold climates (sea-level mean below about 6 degC; the lapse does the rest)
        gCold = new float[N];
        if (glac) for (int k = 0; k < N; k++) gCold[k] = (float) (smooth(9, 1, gT[k]) * wLat[k / GW]);
    }

    private void relax(int k, int from, float cost, int[] src) {
        float v = gPiedD[from] + cost;
        if (v < gPiedD[k]) {
            gPiedD[k] = v;
            src[k] = src[from];
        }
    }

    private interface CellTest {
        boolean ok(int k);
    }

    private interface CellWeight {
        double w(int k);
    }

    private interface Params {
        void set(Prov p);
    }

    /** Places up to n provinces of a type on cells that pass, apart from all others. */
    private void place(List<Prov> out, SplittableRandom rnd, int n, int type, double r0, double r1, CellTest test, CellWeight weight,
                       float[] dist, double[] cosLat, double[] sinLat, double[] cosLon, double[] sinLon, Params params) {
        int N = GW * GH, placed = 0;
        for (int t = 0; t < 3000 && placed < n; t++) {
            int k = rnd.nextInt(N);
            if (rnd.nextDouble() > cosLat[k / GW] || !test.ok(k) || rnd.nextDouble() > weight.w(k)) continue;
            double rad = r0 + (r1 - r0) * rnd.nextDouble();
            double[] c = cellVec(k, cosLat, sinLat, cosLon, sinLon);
            boolean clash = false;
            for (Prov q : out) {
                double d = R_KM * Math.acos(Math.max(-1, Math.min(1, c[0] * q.cx + c[1] * q.cy + c[2] * q.cz)));
                if (d < 0.9 * (rad + q.rad)) {
                    clash = true;
                    break;
                }
            }
            if (clash) continue;
            Prov p = new Prov();
            p.type = type;
            p.cx = c[0];
            p.cy = c[1];
            p.cz = c[2];
            p.rad = rad;
            p.cosReach = Math.cos(Math.min(Math.PI, 1.35 * rad / R_KM));
            // strike: along the nearest coast (across the gradient of the distance from it), turned a little
            int g = k / GW, cc = k % GW;
            double gx = dist[g * GW + (cc + 1) % GW] - dist[g * GW + (cc + GW - 1) % GW];
            double gy = g > 0 && g < GH - 1 ? dist[k - GW] - dist[k + GW] : 0;
            double az = (Math.abs(gx) + Math.abs(gy) > 1e-3 ? Math.atan2(gx, gy) + Math.PI / 2 : 2 * Math.PI * rnd.nextDouble())
                    + 0.35 * (rnd.nextDouble() - 0.5);
            double[] t0 = PlanetOrogeny.turn(c, PlanetOrogeny.northAt(c), az);
            p.tx = t0[0];
            p.ty = t0[1];
            p.tz = t0[2];
            p.nx = c[1] * t0[2] - c[2] * t0[1];
            p.ny = c[2] * t0[0] - c[0] * t0[2];
            p.nz = c[0] * t0[1] - c[1] * t0[0];
            p.off = 1000 * rnd.nextDouble();
            params.set(p);
            out.add(p);
            placed++;
        }
    }

    private static double[] cellVec(int k, double[] cosLat, double[] sinLat, double[] cosLon, double[] sinLon) {
        int g = k / GW, c = k % GW;
        return new double[]{cosLat[g] * cosLon[c], cosLat[g] * sinLon[c], sinLat[g]};
    }

    /** Highest range envelope (m) within +-r cells of cell k. */
    private static double rangeNear(float[] range, int k, int r) {
        int g = k / GW, c = k % GW;
        double m = 0;
        for (int gg = Math.max(0, g - r); gg <= Math.min(GH - 1, g + r); gg++)
            for (int cc = c - r; cc <= c + r; cc++) m = Math.max(m, range[gg * GW + Math.floorMod(cc, GW)]);
        return m;
    }

    private static double gaussian(SplittableRandom r) {
        return Math.sqrt(-2 * Math.log(1 - r.nextDouble())) * Math.cos(2 * Math.PI * r.nextDouble());
    }

    private static double[] jitter(double[] p, SplittableRandom rnd) {
        return PlanetOrogeny.step(p, PlanetOrogeny.turn(p, PlanetOrogeny.northAt(p), 2 * Math.PI * rnd.nextDouble()), 14 * rnd.nextDouble());
    }

    /** Canonical (col, row) of a grid-frame unit vector. */
    private static int[] colRow(double[] p) {
        double lat = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, p[2]))));
        int col = Math.floorMod((int) Math.round(Math.atan2(p[1], p[0]) / (2 * Math.PI) * NC), NC);
        return new int[]{col, (int) Math.round(PlanetMap.rowOf(lat))};
    }

    private static boolean tooClose(List<double[]> pts, double[] q, double km) {
        double c = Math.cos(km / R_KM);
        for (double[] p : pts) if (p[1] * q[0] + p[2] * q[1] + p[3] * q[2] > c) return true;
        return false;
    }

    private static <T> void shuffle(List<T> l, SplittableRandom r) {
        for (int i = l.size() - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            T t = l.get(i);
            l.set(i, l.get(j));
            l.set(j, t);
        }
    }

    /** The rugged lever inside a province of weight m: towards the target there (0 none .. 1 rugged). */
    private static double lever(double now, double m, double target) {
        return now * (1 - m) + target * m;
    }

    // =========================================================================
    // Sampling
    // =========================================================================

    /**
     * The landforms at canonical (col, row), noise vector {@code pu}, on the relief {@code r} = {uplands, ranges,
     * range envelope, landform relief (out), rugged multiplier (out), plateau base, glacial lever (out)}: uplands,
     * ranges and plateaus are changed in place where a province replaces them.
     */
    void apply(double col, double row, double[] pu, double[] r) {
        apply(col, row, pu, r, false);
    }

    /**
     * @param cut whether the ranges were cut by rivers at this map's own resolution (the large relief): their valleys
     *            and ridges are there, and the glacial ones are not laid over them a second time. (With both, cells
     *            about 5,000-5,500 m scattered by 424 and 464 m on two planets instead of 374 and 377, Earth's by 238.)
     */
    void apply(double col, double row, double[] pu, double[] r, boolean cut) {
        double rugMul = 1, add = 0, a = r[0], b = r[1], env = r[2], plat = r[5];
        // the grid frame
        double px = pu[0] * cosShift + pu[1] * sinShift, py = pu[1] * cosShift - pu[0] * sinShift, pz = pu[2];
        for (Prov p : provs) {
            double dot = px * p.cx + py * p.cy + pz * p.cz;
            if (dot < p.cosReach) continue;
            double dk = R_KM * Math.acos(Math.min(1, dot));
            if (p.type == DOME) {
                // an uneven dome
                double x = dk / (p.rad * (1 + 0.22 * sph(nEdge, pu, p.off)));
                if (x < 1) add += p.p0 * Math.pow(1 - x * x, 1.3);
                continue;
            }
            double m = smooth(1.0, 0.72, dk / p.rad + 0.22 * sph(nEdge, pu, p.off));
            if (m <= 0) continue;
            if (p.type == BR) {
                // across the strike (km), bent a little; tilted blocks: a gentle back slope, a steep fault scarp
                double s = R_KM * (px * p.nx + py * p.ny + pz * p.nz) * p.p3 + 16 * sph(nWarp, pu, p.off);
                double x = s / p.p2 - Math.floor(s / p.p2);
                double blk = x < 0.42 ? Math.pow(x / 0.42, 1.2) : x < 0.56 ? 1 - smooth(0.42, 0.56, x) : 0;
                // ranges of uneven height, broken into segments en echelon
                double seg = smooth(-0.5, 0.0, sph(nSeg, pu, p.off)) * (0.7 + 0.3 * sph(nSeg, pu, p.off + 333));
                double rel = blk * seg;
                // (with the plates the floor is the stretched back-arc's own: blocks above it, basins below its mean)
                add += fromPlates ? m * p.p1 * (rel - 0.3) : m * (p.p0 + p.p1 * rel);
                a *= 1 - m;
                plat *= 1 - m;
                rugMul = lever(rugMul, m, smooth(0.05, 0.5, rel));
            } else if (p.type == MESA) {
                // a plateau cut down in steps: flat treads, steep risers; canyons where it is cut deepest
                double nv = 0.5 + 0.5 * (0.95 * sph(nMesa, pu, p.off) + 0.12 * sph(nMesa2, pu, p.off));
                double q = Math.max(0, Math.min(p.p2 + 0.999, nv * (p.p2 + 1.6)));
                double fl = Math.floor(q), fr = q - fl;
                double lev = Math.min(p.p2, fl + smooth(0.84, 0.98, fr));
                double riser = smooth(0.78, 0.88, fr) * smooth(1.0, 0.94, fr);
                add += fromPlates ? -m * p.p1 * (p.p2 - lev) : m * (p.p0 - p.p1 * (p.p2 - lev));
                a *= 1 - m;
                b *= 1 - 0.6 * m;
                plat *= 1 - m;
                rugMul = lever(rugMul, m, riser);
            }
        }
        // Laramide basement uplifts over a flat slab: asymmetric arches (a gentle back limb, a steep reverse-faulted
        // front) with basins between, about 150-200 km apart (lithospheric buckling: Tikoff and Maxson 2001), striking
        // along the margin, in en echelon segments
        if (gFlat != null) {
            double f = PlanetMap.bilinear(gFlat, col, row);
            if (f > 0.01) {
                double s = PlanetMap.bilinear(gFlatD, col, row) / lamL + 0.45 * sph(nEdge, pu, 5.5) + 0.12 * sph(nWarp, pu, 3.3);
                double x = s - Math.floor(s);
                double arch = x < 0.32 ? smooth(0.0, 0.32, x) : x < 0.4 ? 1 - smooth(0.32, 0.4, x) : 0;
                double seg = smooth(-0.45, 0.05, sph(nSeg, pu, 777)) * (0.75 + 0.25 * sph(nSeg, pu, 919));
                double rel = arch * seg;
                add += f * (hL * rel - 120);
                a *= 1 - 0.7 * f;
                rugMul = lever(rugMul, f, smooth(0.08, 0.5, rel));
            }
        }
        // flood basalt: a lava plateau of near-flat flows, stepped at its edges where the flows end (traps)
        if (gTrap != null) {
            double t = PlanetMap.bilinear(gTrap, col, row);
            if (t > 0.01) {
                double m = Math.max(0, Math.min(1, t + 0.25 * sph(nEdge, pu, 8.1)));
                double q = m * 3.2, fl = Math.floor(q), fr = q - fl;
                double lev = Math.min(3, fl + smooth(0.82, 0.97, fr)) / 3;
                add += trapH * lev;
                a *= 1 - smooth(0.0, 0.4, m);
                b *= 1 - 0.5 * smooth(0.0, 0.4, m);
                rugMul = lever(rugMul, smooth(0.0, 0.3, m), smooth(0.78, 0.86, fr) * smooth(1.0, 0.93, fr));
            }
        }
        // volcanoes: concave flanks
        int g = (int) Math.round((Math.max(-ZP, Math.min(ZP, row)) - GR0) / G);
        int[] list = bucket[Math.max(0, Math.min(GH - 1, g)) * GW + Math.floorMod((int) Math.round(col / G), GW)];
        if (list != null)
            for (int i : list) {
                double x = R_KM * Math.acos(Math.min(1, px * qx[i] + py * qy[i] + pz * qz[i])) / qr[i];
                if (x >= 1) continue;
                add += qh[i] * Math.pow(1 - x, 1.7);
                rugMul *= 1 - 0.6 * (1 - x);
            }
        // piedmonts: a belt of foothills at the range front, then an apron
        if (pied) {
            double d = PlanetMap.bilinear(gPiedD, col, row), H = PlanetMap.bilinear(gPiedH, col, row);
            if (d < 300 && H > 0) {
                double fr = 0.5 + 0.5 * sph(nFoot, pu, 0);
                double foot = 0.13 * H * smooth(-8, 8, d) * smooth(60, 28, d) * fr * fr;
                double apron = 0.17 * H * Math.exp(-Math.max(0, d - 20) / 55) * smooth(5, 30, d) * smooth(300, 220, d);
                add += foot + apron;
                rugMul *= 1 - 0.7 * smooth(25, 50, d) * smooth(260, 160, d);
            }
        }
        // glacial: cold ranges get broad troughs between sharp ridges, and the rugged lever whatever their height
        double gl = 0;
        if (glac && env > 500) {
            gl = PlanetMap.bilinear(gCold, col, row) * smooth(700, 1800, env);
            if (gl > 0 && !cut) b *= 1 + gl * 0.6 * (Math.pow(0.5 + 0.5 * sph(nGlac, pu, 0), 2.2) - GLAC_MEAN);
        }
        r[0] = a;
        r[1] = b;
        r[3] = add;
        r[4] = rugMul;
        r[5] = plat;
        r[6] = GLAC_LEVER * gl;
    }
}
