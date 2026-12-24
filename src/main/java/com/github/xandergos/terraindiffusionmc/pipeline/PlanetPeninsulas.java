package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Peninsulas of the non-polar continents of a planet world ({@link PlanetMap}): peninsular subcontinents (India,
 * Arabia, Iberia, Alaska types), narrow peninsulas (Italy, Kamchatka, Baja California, Florida types) with the
 * islands that continue them, capes and horns, isthmuses between neighbouring continents, and the gulfs and root
 * ranges that go with them.
 *
 * <p>Everything is authored on the sphere: a feature is a chain of points (unit vectors) with a radius in km, and
 * distances are great-circle km, so a shape is the same at any latitude and nothing depends on how latitude is laid
 * out along z. The only links to the map layout are {@link WorldPlanet#latitudeOfRow} (row to latitude) and
 * {@link PlanetMap#rowOf} (latitude to row).
 *
 * <p>Placement follows the coast the continents already have (the land field before this class), by the kind of
 * margin: a coast facing a wide ocean is an active margin (mountain-spined peninsulas oblique to the coast with a gulf
 * behind them and island arcs running on), a coast facing another landmass across a narrow sea is a collision
 * margin (tapering or blocky subcontinents with a mountain wall across the root, spined peninsulas with an island at
 * the toe, isthmuses), the rest are passive margins (low blocks with a gulf cut beside them, low peninsulas, capes).
 * The number per continent grows with its area. All from this class's own random stream.
 */
final class PlanetPeninsulas implements java.io.Serializable {
    /** A/B switch: {@code -Dtd.planet.peninsulas=false} leaves the continents as they were. */
    static boolean enabled = !"false".equals(System.getProperty("td.planet.peninsulas"));

    static final double R_KM = PlanetMap.NC * PlanetMap.KM_PER_CELL / (2 * Math.PI);
    private static final int G = PlanetMap.G, GW = PlanetMap.GW, GH = PlanetMap.GH, GR0 = PlanetMap.GR0;
    private static final int ZP = PlanetMap.ZP, NC = PlanetMap.NC;
    /** Field height of a coast-to-interior step (as the continents' own coastal gradient). */
    private static final double K = 0.14;
    /** How far (km) past a land chain's edge its field still counts; and a carve's. */
    private static final double REACH_LAND = 450, REACH_CARVE = 320, WARP_MAX = 150;

    private static final int LAND = 0, CARVE = 1, RANGE = 2;
    static final int T_SUB_TAPER = 0, T_SUB_BLOCK = 1, T_NARROW = 2, T_CAPE = 3, T_ISTHMUS = 4, T_ISLAND = 5,
            T_GULF = 6, T_WALL = 7;
    static final int M_ACTIVE = 0, M_COLLISION = 1, M_PASSIVE = 2;
    /** Sea (km) a coast faces: from this much on it is an active margin, below the other a collision margin. */
    static final double FETCH_ACTIVE = 6000, FETCH_COLLISION = 2400;

    private static final class Chain implements java.io.Serializable {
        int kind;
        double[] x, y, z, rad, h;
        /** Length (km) of the coastal field ramp; interior rise (field units) of wide bodies. */
        double ramp, inner;
        /** The crest: its offset from the axis (share of the half-width, signed) and how far it is broken into massifs (0-1). */
        double off, massif;
        double cx, cy, cz, cosReach, cosNear, reach;
    }

    /** One placed feature, for maps and tests: type, margin, root longitude/latitude (deg), length and width (km), tip. */
    record Info(int type, int margin, double lon, double lat, double lengthKm, double widthKm, double tipLon, double tipLat) implements java.io.Serializable {
        Info(int type, int margin, double lon, double lat, double lengthKm, double widthKm) {
            this(type, margin, lon, lat, lengthKm, widthKm, lon, lat);
        }
    }

    private final List<Chain> list = new ArrayList<>();
    final List<Info> info = new ArrayList<>();
    private Chain[] chains;
    private byte[] near;
    /** The field value of sea level the features are built on (set by {@link PlanetMap}). */
    float sea;
    private final FastNoiseLite w1x, w1y, w1z, w2x, w2y, w2z, e1, e2, e3;

    // ---- placement state
    private final transient SplittableRandom r;
    /** Whether the north and the south pole hold a polar continent (features keep further from one). */
    private final boolean polarNorth, polarSouth;
    private boolean[] land;
    private int[] comp;
    private List<Integer> sizes;
    private double[] areaM;
    private int curId;
    /** Unit vectors of the grid cells (for stamping placed features into the land mask). */
    private double[] gx, gy, gz;
    private final List<double[]> roots = new ArrayList<>();   // x, y, z, exclusion km

    private PlanetPeninsulas(long seed, boolean polarNorth, boolean polarSouth, boolean[] land, int[] comp) {
        this.r = new SplittableRandom(seed ^ 0x9E2157A5C0A57L);
        this.polarNorth = polarNorth;
        this.polarSouth = polarSouth;
        this.land = land;
        this.comp = comp;
        int s = (int) (seed ^ (seed >>> 32));
        w1x = noise(s ^ 0x2001, 1f / 520f, 2);
        w1y = noise(s ^ 0x2002, 1f / 520f, 2);
        w1z = noise(s ^ 0x2003, 1f / 520f, 2);
        w2x = noise(s ^ 0x2004, 1f / 170f, 2);
        w2y = noise(s ^ 0x2005, 1f / 170f, 2);
        w2z = noise(s ^ 0x2006, 1f / 170f, 2);
        e1 = noise(s ^ 0x2007, 1f / 230f, 3);
        e2 = noise(s ^ 0x2008, 1f / 60f, 3);
        e3 = noise(s ^ 0x2009, 1f / 360f, 2);
    }

    private static FastNoiseLite noise(int seed, float frequency, int octaves) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(frequency);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(octaves);
        n.SetFractalLacunarity(2.0f);
        n.SetFractalGain(0.5f);
        return n;
    }

    // =========================================================================
    // The field
    // =========================================================================

    private static int gridIndex(double col, double row) {
        int g = (int) Math.round((row - GR0) / G);
        g = Math.max(0, Math.min(GH - 1, g));
        int c = Math.floorMod((int) Math.round(col / G), GW);
        return g * GW + c;
    }

    /** The warped place a unit vector is read at by the chains (as in {@link #apply}). */
    double[] warp(double px, double py, double pz) {
        float nx = (float) (px * R_KM), ny = (float) (py * R_KM), nz = (float) (pz * R_KM);
        double qx = px + (105 * w1x.GetNoise(nx, ny, nz) + 32 * w2x.GetNoise(nx, ny, nz)) / R_KM;
        double qy = py + (105 * w1y.GetNoise(nx, ny, nz) + 32 * w2y.GetNoise(nx, ny, nz)) / R_KM;
        double qz = pz + (105 * w1z.GetNoise(nx, ny, nz) + 32 * w2z.GetNoise(nx, ny, nz)) / R_KM;
        double qn = 1 / Math.sqrt(qx * qx + qy * qy + qz * qz);
        return new double[]{qx * qn, qy * qn, qz * qn};
    }

    /**
     * The lines that carry a mountain spine (spined peninsulas, isthmuses and capes; the walls across a
     * subcontinent's root): per line {x, y, z, half-width km, spine height in field units} per vertex.
     */
    List<double[][]> spines() {
        List<double[][]> out = new ArrayList<>();
        for (Chain c : list) {
            if (c.kind == CARVE) continue;
            boolean any = false;
            for (double h : c.h) any |= h > 0;
            if (any) out.add(new double[][]{c.x, c.y, c.z, c.rad, c.h});
        }
        return out;
    }

    /** Whether any feature can change the field at canonical (col, row). */
    boolean touches(double col, double row) {
        return near[gridIndex(col, row)] != 0;
    }

    /**
     * The land field with the features in: {@code f} is the continents' field at canonical (col, row) before coast
     * detail and the latitude bias, {@code d} its relief detail, {@code bias} the latitude bias added afterwards.
     */
    double apply(double f, double d, double col, double row, double bias) {
        if (near[gridIndex(col, row)] == 0) return f;
        double lat = Math.toRadians(WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, row))));
        double lon = 2 * Math.PI * (col - Math.floor(col / NC) * NC) / NC;
        double cl = Math.cos(lat);
        double px = cl * Math.cos(lon), py = cl * Math.sin(lon), pz = Math.sin(lat);
        // warp on the sphere (the same at every latitude), then back onto it
        float nx = (float) (px * R_KM), ny = (float) (py * R_KM), nz = (float) (pz * R_KM);
        double qx = px + (105 * w1x.GetNoise(nx, ny, nz) + 32 * w2x.GetNoise(nx, ny, nz)) / R_KM;
        double qy = py + (105 * w1y.GetNoise(nx, ny, nz) + 32 * w2y.GetNoise(nx, ny, nz)) / R_KM;
        double qz = pz + (105 * w1z.GetNoise(nx, ny, nz) + 32 * w2z.GetNoise(nx, ny, nz)) / R_KM;
        double qn = 1 / Math.sqrt(qx * qx + qy * qy + qz * qz);
        qx *= qn;
        qy *= qn;
        qz *= qn;
        double rough1 = Double.NaN, rough2 = 0;
        double base = sea - bias;
        double landV = Double.NEGATIVE_INFINITY, carveV = Double.POSITIVE_INFINITY, range = 0;
        for (Chain c : chains) {
            if (qx * c.cx + qy * c.cy + qz * c.cz < c.cosReach) continue;
            // nearest point of the chain: the largest (radius - distance)
            double best = Double.NEGATIVE_INFINITY, bestR = 1, bestH = 0, bestD = 0, bestSide = 1;
            int n = c.x.length;
            for (int i = 0; i < n - 1; i++) {
                double ax = c.x[i], ay = c.y[i], az = c.z[i];
                double bx = c.x[i + 1] - ax, by = c.y[i + 1] - ay, bz = c.z[i + 1] - az;
                double t = ((qx - ax) * bx + (qy - ay) * by + (qz - az) * bz) / (bx * bx + by * by + bz * bz);
                t = t < 0 ? 0 : t > 1 ? 1 : t;
                double ex = qx - ax - t * bx, ey = qy - ay - t * by, ez = qz - az - t * bz;
                double dist = Math.sqrt(ex * ex + ey * ey + ez * ez) * R_KM;
                double rad = c.rad[i] + t * (c.rad[i + 1] - c.rad[i]);
                if (rad - dist > best) {
                    best = rad - dist;
                    bestR = rad;
                    bestD = dist;
                    bestH = c.h[i] + t * (c.h[i + 1] - c.h[i]);
                    // which side of the axis: the sign of q . (a x b)
                    bestSide = qx * (ay * c.z[i + 1] - az * c.y[i + 1]) + qy * (az * c.x[i + 1] - ax * c.z[i + 1])
                            + qz * (ax * c.y[i + 1] - ay * c.x[i + 1]) < 0 ? -1 : 1;
                }
            }
            if (best < -c.reach - 0.8 * bestR) continue;
            if (c.kind == RANGE) {
                if (best > 0) {
                    // a crest with peaks and saddles, falling away to both sides
                    if (Double.isNaN(rough1)) {
                        rough1 = e1.GetNoise(nx, ny, nz);
                        rough2 = e2.GetNoise(nx, ny, nz);
                    }
                    // massifs and passes along it, the crest off the middle
                    double m = (1 - c.massif) + c.massif * smooth(-0.3, 0.15, e3.GetNoise(nx, ny, nz));
                    double u = Math.max(0, 1 - Math.abs(bestSide * bestD - c.off * bestR) / (bestR * (1 - 0.6 * Math.abs(c.off))));
                    range = Math.max(range, bestH * m * (0.8 + 0.6 * rough1 + 0.4 * rough2) * u * Math.sqrt(u));
                }
                continue;
            }
            if (Double.isNaN(rough1)) {
                rough1 = e1.GetNoise(nx, ny, nz);
                rough2 = e2.GetNoise(nx, ny, nz);
            }
            // the edge wanders by less than the local half-width (0.45 + 0.2 of it at most), so the axis of a narrow
            // peninsula stays above the sea and it is never cut into slivers
            double amp = c.kind == CARVE ? Math.min(80, 0.5 * bestR) : Math.min(150, 0.45 * bestR);
            double p = best + amp * rough1 + Math.min(22, 0.2 * bestR) * rough2;
            if (c.kind == LAND) {
                double u = p / c.ramp;
                double v = p > 0 ? K * Math.tanh(u) + c.inner * smooth(0, 5 * c.ramp, p) + 0.6 * d * smooth(0, 160, p)
                        : K * u * (1 + (p / 120) * (p / 120));
                if (p > 0) {
                    // a low flat back on every peninsula (no crest line), so coast detail cannot cut it
                    v += 0.035 * smooth(0, 0.5 * bestR, p);
                    // the range, where the form has one: off the axis towards one coast, in massifs with passes between
                    if (bestH > 0) {
                        double across = Math.abs(bestSide * bestD - c.off * bestR) / (0.45 * bestR + 20);
                        if (across < 1) {
                            double m = (1 - c.massif) + c.massif * smooth(-0.3, 0.15, e3.GetNoise(nx, ny, nz));
                            double crest = bestH * m * (0.75 + 0.5 * rough1 + 0.35 * rough2);
                            v += Math.max(0, crest) * Math.pow(1 - across, 1.4) * smooth(0, 0.3 * bestR, p);
                        }
                    }
                }
                if (v > landV) landV = v;
            } else {
                double u = p / c.ramp;
                double v = p > 0 ? -K * Math.tanh(u) : -K * u * (1 + (p / 90) * (p / 90));
                if (v < carveV) carveV = v;
            }
        }
        if (carveV < Double.POSITIVE_INFINITY) f = Math.min(f, base + carveV);
        if (landV > Double.NEGATIVE_INFINITY) {
            // a rounded maximum: no crease where a peninsula's field takes over from the continent's
            double a = base + landV, t = Math.max(0, 1 - Math.abs(f - a) / 0.05);
            f = Math.max(f, a) + 0.0125 * t * t;
        }
        if (range > 0) f += range * smooth(base + 0.02, base + 0.22, f);
        return f;
    }

    private static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    // =========================================================================
    // Sphere helpers (unit vectors; a heading is a unit tangent)
    // =========================================================================

    private static double[] vec(double latDeg, double lonRad) {
        double la = Math.toRadians(latDeg), cl = Math.cos(la);
        return new double[]{cl * Math.cos(lonRad), cl * Math.sin(lonRad), Math.sin(la)};
    }

    private static double latOf(double[] p) {
        return Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, p[2]))));
    }

    private static double lonOf(double[] p) {
        return Math.atan2(p[1], p[0]);
    }

    /** Great-circle distance in km. */
    private static double dist(double[] a, double[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return 2 * R_KM * Math.asin(Math.min(1, Math.sqrt(dx * dx + dy * dy + dz * dz) / 2));
    }

    /** p moved km along heading t; the heading there is written back into t. */
    private static double[] step(double[] p, double[] t, double km) {
        double a = km / R_KM, ca = Math.cos(a), sa = Math.sin(a);
        double[] q = {p[0] * ca + t[0] * sa, p[1] * ca + t[1] * sa, p[2] * ca + t[2] * sa};
        for (int i = 0; i < 3; i++) t[i] = t[i] * ca - p[i] * sa;
        return q;
    }

    /** p moved km along heading t (t is left as it is). */
    private static double[] go(double[] p, double[] t, double km) {
        return step(p, t.clone(), km);
    }

    /** Heading t at p turned by angle a (radians, to the left seen from outside). */
    private static double[] turn(double[] p, double[] t, double a) {
        double ca = Math.cos(a), sa = Math.sin(a);
        return new double[]{t[0] * ca + (p[1] * t[2] - p[2] * t[1]) * sa, t[1] * ca + (p[2] * t[0] - p[0] * t[2]) * sa,
                t[2] * ca + (p[0] * t[1] - p[1] * t[0]) * sa};
    }

    /** The heading at p towards q. */
    private static double[] toward(double[] p, double[] q) {
        double d = p[0] * q[0] + p[1] * q[1] + p[2] * q[2];
        double[] t = {q[0] - d * p[0], q[1] - d * p[1], q[2] - d * p[2]};
        double n = Math.sqrt(t[0] * t[0] + t[1] * t[1] + t[2] * t[2]);
        if (n < 1e-12) return new double[]{-p[1], p[0], 0};
        for (int i = 0; i < 3; i++) t[i] /= n;
        return t;
    }

    private int cellOf(double[] p) {
        double row = PlanetMap.rowOf(latOf(p));
        double col = lonOf(p) / (2 * Math.PI) * NC;
        return gridIndex(col, row);
    }

    private boolean landAt(double[] p) {
        return land[cellOf(p)];
    }

    /** The limit (degrees from the equator) on a latitude's side: nearer for a pole that holds a polar continent. */
    private double poleLimit(double lat, double withContinent, double open) {
        return (lat >= 0 ? polarNorth : polarSouth) ? withContinent : open;
    }

    /** Features keep clear of both polar regions. */
    private boolean inZone(double[] p) {
        double lat = latOf(p);
        return Math.abs(lat) < poleLimit(lat, 50, 60);
    }

    // =========================================================================
    // Placement
    // =========================================================================

    /**
     * The peninsulas of a planet: {@code gridF} is the land field on {@link PlanetMap}'s grid (canonical columns),
     * {@code sea0} its sea level. Null when there is nothing to add.
     */
    static PlanetPeninsulas build(long seed, boolean supercontinent, boolean polarNorth, boolean polarSouth,
                                  float[] gridF, float sea0) {
        if (!enabled) return null;
        boolean[] land = new boolean[GW * GH];
        for (int k = 0; k < land.length; k++) land[k] = gridF[k] > sea0;
        // landmasses (4-neighbours, wrapping east-west)
        int[] comp = new int[GW * GH];
        List<Integer> sizes = new ArrayList<>();
        sizes.add(0);
        int[] stack = new int[GW * GH];
        for (int k0 = 0; k0 < land.length; k0++) {
            if (!land[k0] || comp[k0] != 0) continue;
            int id = sizes.size(), n = 0, sp = 0;
            stack[sp++] = k0;
            comp[k0] = id;
            while (sp > 0) {
                int k = stack[--sp];
                n++;
                int g = k / GW, c = k % GW;
                int[] nb = {g * GW + (c + 1) % GW, g * GW + (c + GW - 1) % GW, g > 0 ? k - GW : -1, g < GH - 1 ? k + GW : -1};
                for (int q : nb)
                    if (q >= 0 && land[q] && comp[q] == 0) {
                        comp[q] = id;
                        stack[sp++] = q;
                    }
            }
            sizes.add(n);
        }
        PlanetPeninsulas pp = new PlanetPeninsulas(seed, polarNorth, polarSouth, land, comp);
        pp.sea = sea0;
        pp.sizes = sizes;
        pp.gx = new double[GW * GH];
        pp.gy = new double[GW * GH];
        pp.gz = new double[GW * GH];
        for (int g = 0; g < GH; g++) {
            double lat = WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G)));
            for (int c = 0; c < GW; c++) {
                double[] v = vec(lat, 2 * Math.PI * c / GW);
                pp.gx[g * GW + c] = v[0];
                pp.gy[g * GW + c] = v[1];
                pp.gz[g * GW + c] = v[2];
            }
        }
        // coast cells of each landmass
        List<List<Integer>> coasts = new ArrayList<>();
        for (int i = 0; i < sizes.size(); i++) coasts.add(null);
        for (int g = 1; g < GH - 1; g++)
            for (int c = 0; c < GW; c++) {
                int k = g * GW + c;
                if (!land[k]) continue;
                if (land[g * GW + (c + 1) % GW] && land[g * GW + (c + GW - 1) % GW] && land[k - GW] && land[k + GW]) continue;
                int id = comp[k];
                if (coasts.get(id) == null) coasts.set(id, new ArrayList<>());
                coasts.get(id).add(k);
            }
        // the area of a landmass: its cells weighted by their true size (the grid's cells are not equal in area in
        // every layout), in million km2
        double[] areaM = new double[sizes.size()];
        double cellKm = G * PlanetMap.KM_PER_CELL;
        for (int g = 0; g < GH; g++) {
            double la = WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G)));
            double lb = WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G + G)));
            // a cell: its east-west size at this latitude times its north-south size
            double a = cellKm * Math.cos(Math.toRadians(la)) * Math.abs(Math.toRadians(la - lb)) * R_KM / 1e6;
            for (int c = 0; c < GW; c++) areaM[comp[g * GW + c]] += a;
        }
        pp.areaM = areaM;
        boolean isthmus = false;
        for (int id = 1; id < sizes.size(); id++) {
            double area = areaM[id];
            List<Integer> coast = coasts.get(id);
            if (area < 0.25 || coast == null || coast.size() < 8) continue;
            pp.curId = id;
            SplittableRandom r = pp.r;
            // how many: with the continent's size. Earth's continents are already about as ragged as Earth's at the
            // scale of peninsulas, so only a few organised forms are added: per 100 M km2 about 2 subcontinents,
            // 4 narrow peninsulas and 3 capes (the supercontinent's coast is plainer, it gets a little more)
            double perSub = supercontinent ? 36 : 48, perNar = supercontinent ? 17 : 24, perCape = supercontinent ? 24 : 34;
            int nSub = (int) Math.min(supercontinent ? 5 : 3, Math.floor(area / perSub * (0.6 + 0.8 * r.nextDouble()) + 0.5 * r.nextDouble()));
            int nNar = (int) Math.min(supercontinent ? 9 : 5, Math.floor(area / perNar * (0.6 + 0.8 * r.nextDouble())
                    + r.nextDouble() * (area > 2 ? 0.9 : 0.3)));
            if (area > 6) nNar = Math.max(1, nNar);
            int nCape = (int) Math.min(5, Math.floor(area / perCape * (0.5 + r.nextDouble()) + 0.6 * r.nextDouble()));
            for (int k = 0; k < nSub; k++) pp.tryPlace(coast, id, T_SUB_BLOCK, area);
            if (!isthmus && area > 2.5 && r.nextDouble() < (supercontinent ? 0.2 : 0.5) && pp.tryPlace(coast, id, T_ISTHMUS, area))
                isthmus = true;
            for (int k = 0; k < nNar; k++) pp.tryPlace(coast, id, T_NARROW, area);
            for (int k = 0; k < nCape; k++) pp.tryPlace(coast, id, T_CAPE, area);
        }
        pp.gx = pp.gy = pp.gz = null;
        if (pp.list.isEmpty()) return null;
        pp.finish();
        // what only the building above needs
        pp.land = null;
        pp.comp = null;
        return pp;
    }

    /** Outward direction of the coast at p (unit tangent) and, in [3], the share of sea round p; null if unclear. */
    private double[] normalAt(double[] p) {
        double[] north = toward(p, new double[]{0, 0, 1});
        double sx = 0, sy = 0, sz = 0;
        int seaN = 0, n = 0;
        for (double rad : new double[]{110, 230}) {
            for (int a = 0; a < 16; a++) {
                double[] t = turn(p, north, a * Math.PI / 8);
                n++;
                if (!landAt(go(p, t, rad))) {
                    seaN++;
                    sx += t[0];
                    sy += t[1];
                    sz += t[2];
                }
            }
        }
        double len = Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (seaN == 0 || len < 0.2 * seaN) return null;
        return new double[]{sx / len, sy / len, sz / len, seaN / (double) n};
    }

    /** Sea km from p along heading t to the next land (up to max); the land's cell index in out[0]. */
    private double fetch(double[] p, double[] t, double max, int[] out) {
        double[] q = p, h = t.clone();
        q = step(q, h, 260);
        for (double s = 260; s < max; s += 130) {
            int k = cellOf(q);
            if (land[k]) {
                out[0] = k;
                return s;
            }
            q = step(q, h, 130);
        }
        out[0] = -1;
        return max;
    }

    /** Free sea (km) from p along heading t, looked at from {@code from} km out, up to max. */
    private double seaRun(double[] p, double[] t, double from, double max) {
        double[] h = t.clone();
        double[] q = step(p, h, from);
        for (double s = from; s < max; s += 60) {
            if (landAt(q)) return s;
            q = step(q, h, 60);
        }
        return max;
    }

    /** Of 12 directions round p, how many have free sea all the way from {@code from} to {@code far} km. */
    private int openDirs(double[] p, double from, double far) {
        double[] north = toward(p, new double[]{0, 0, 1});
        int n = 0;
        for (int a = 0; a < 12; a++) if (seaRun(p, turn(p, north, a * Math.PI / 6), from, far) >= far) n++;
        return n;
    }

    private boolean clearOfRoots(double[] p, double ex) {
        for (double[] q : roots) if (dist(p, q) < ex + q[3]) return false;
        return true;
    }

    /**
     * Draws a placed chain into the land mask the placement reads (without warp or edge noise), so that what comes
     * after sees it: nothing is put in the bay or strait a feature has just made, or across it.
     */
    private void stamp(Chain c) {
        if (c.kind == RANGE) return;
        double sx = 0, sy = 0, sz = 0;
        for (int i = 0; i < c.x.length; i++) {
            sx += c.x[i];
            sy += c.y[i];
            sz += c.z[i];
        }
        double n = Math.sqrt(sx * sx + sy * sy + sz * sz);
        double[] ctr = {sx / n, sy / n, sz / n};
        double ext = 0;
        for (int i = 0; i < c.x.length; i++) ext = Math.max(ext, dist(ctr, new double[]{c.x[i], c.y[i], c.z[i]}) + c.rad[i]);
        double cosR = Math.cos(Math.min(Math.PI, (ext + 60) / R_KM));
        for (int k = 0; k < land.length; k++) {
            double px = gx[k], py = gy[k], pz = gz[k];
            if (px * ctr[0] + py * ctr[1] + pz * ctr[2] < cosR) continue;
            for (int i = 0; i < c.x.length - 1; i++) {
                double ax = c.x[i], ay = c.y[i], az = c.z[i];
                double bx = c.x[i + 1] - ax, by = c.y[i + 1] - ay, bz = c.z[i + 1] - az;
                double t = ((px - ax) * bx + (py - ay) * by + (pz - az) * bz) / (bx * bx + by * by + bz * bz);
                t = t < 0 ? 0 : t > 1 ? 1 : t;
                double ex = px - ax - t * bx, ey = py - ay - t * by, ez = pz - az - t * bz;
                if (c.rad[i] + t * (c.rad[i + 1] - c.rad[i]) > Math.sqrt(ex * ex + ey * ey + ez * ez) * R_KM) {
                    if (c.kind == LAND) {
                        if (!land[k]) comp[k] = curId;
                        land[k] = true;
                    } else land[k] = false;
                    break;
                }
            }
        }
    }

    private boolean tryPlace(List<Integer> coast, int id, int type, double area) {
        for (int attempt = 0; attempt < 60; attempt++) {
            int k = coast.get(r.nextInt(coast.size()));
            int g = k / GW, c = k % GW;
            double lat = WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G)));
            // fewer at high latitude (the grid's cells crowd there)
            if (r.nextDouble() > Math.cos(Math.toRadians(lat))) continue;
            double[] p = vec(lat, 2 * Math.PI * c / GW);
            if (!inZone(p) || !land[k]) continue;
            double[] nrm = normalAt(p);
            if (nrm == null) continue;
            double open = nrm[3];
            int[] hit = new int[1];
            double fetch = fetch(p, nrm, 9000, hit);
            int margin = fetch >= FETCH_ACTIVE ? (r.nextDouble() < 0.85 ? M_ACTIVE : M_PASSIVE)
                    : fetch < FETCH_COLLISION ? (r.nextDouble() < 0.8 ? M_COLLISION : M_PASSIVE)
                    : (r.nextDouble() < 0.75 ? M_PASSIVE : r.nextBoolean() ? M_ACTIVE : M_COLLISION);
            boolean ok = switch (type) {
                case T_SUB_BLOCK -> open > 0.3 && open < 0.72 && fetch > 1700
                        && (margin != M_ACTIVE || r.nextDouble() < 0.4) && subcontinent(p, nrm, margin, area);
                case T_NARROW -> open > 0.3 && open < 0.75 && fetch > 1000 && narrow(p, nrm, margin, area, null);
                case T_CAPE -> open > 0.35 && fetch > 800 && cape(p, nrm, margin);
                case T_ISTHMUS -> fetch > 300 && fetch < 1300 && hit[0] >= 0 && comp[hit[0]] != id && comp[hit[0]] != 0
                        && areaM[comp[hit[0]]] > 1 && isthmus(p, nrm, fetch, margin);
                default -> false;
            };
            if (ok) return true;
        }
        return false;
    }

    private Chain chain(int kind, List<double[]> pts, List<Double> rad, List<Double> h, double ramp, double inner) {
        Chain c = new Chain();
        int n = pts.size();
        c.kind = kind;
        c.x = new double[n];
        c.y = new double[n];
        c.z = new double[n];
        c.rad = new double[n];
        c.h = new double[n];
        for (int i = 0; i < n; i++) {
            c.x[i] = pts.get(i)[0];
            c.y[i] = pts.get(i)[1];
            c.z[i] = pts.get(i)[2];
            c.rad[i] = rad.get(i);
            c.h[i] = h == null ? 0 : h.get(i);
        }
        c.ramp = ramp;
        c.inner = inner;
        return c;
    }

    /** A chain with a crest: {@code off} its offset from the axis, {@code massif} how broken it is. */
    private Chain chain(int kind, List<double[]> pts, List<Double> rad, List<Double> h, double ramp, double inner,
                        double off, double massif) {
        Chain c = chain(kind, pts, rad, h, ramp, inner);
        c.off = off;
        c.massif = massif;
        return c;
    }

    private void add(Chain c) {
        list.add(c);
        stamp(c);
    }

    /** All points clear of the polar regions. */
    private boolean zoneOk(List<double[]> pts, List<Double> rad) {
        for (int i = 0; i < pts.size(); i++) {
            double lat = latOf(pts.get(i));
            double deg = Math.toDegrees(rad.get(i) / R_KM);
            if (Math.abs(lat) + deg > poleLimit(lat, 54, 64)) return false;
        }
        return true;
    }

    /**
     * A narrow peninsula from root p heading out along nrm: 400-1,600 km long, 120-420 km wide, bent, with islands.
     * {@code from}: the heading to use instead (a peninsula on a subcontinent), else null.
     */
    private boolean narrow(double[] p, double[] nrm, int margin, double area, double[] from) {
        double u = r.nextDouble();
        double len = 400 + 1200 * Math.pow(u, 1.5);
        if (area < 3) len = Math.min(len, 300 + 200 * Math.sqrt(area) * (0.6 + 0.8 * r.nextDouble()));
        if (from != null) len = 350 + 500 * r.nextDouble();
        // Baja California 1:10, Italy and Malaya 1:5, Kamchatka 1:4, Florida and Korea 1:3
        double r0 = Math.max(60, Math.min(210, len * (0.08 + 0.14 * r.nextDouble())));
        if (from != null) r0 = Math.min(r0, 120);
        double side = r.nextBoolean() ? 1 : -1;
        // active margins: oblique to the coast, a gulf between the peninsula and the mainland (Baja, Kamchatka)
        double oblique = from != null ? 0 : margin == M_ACTIVE ? Math.toRadians(30 + 30 * r.nextDouble())
                : Math.toRadians(30 * r.nextDouble());
        double[] t = from != null ? from.clone() : turn(p, nrm, side * oblique);
        double excl = 0.6 * len + 150;
        if (from == null && !clearOfRoots(p, excl)) return false;
        // the sea it runs out into must be wider than it is long: not into a bay or an inland sea
        if (seaRun(p, t, 200, (margin == M_ACTIVE ? 0.85 : 1.3) * len + 350) < (margin == M_ACTIVE ? 0.85 : 1.3) * len + 350) return false;
        int n = 11;
        double ds = len / (n - 1);
        // always bent: 30-90 degrees in all
        double bend = Math.toRadians((30 + 60 * r.nextDouble()) * (r.nextBoolean() ? 1 : -1)) / n;
        // on an active margin the peninsula turns back towards the open sea
        if (margin == M_ACTIVE && from == null) bend = -side * Math.abs(bend) * 0.7;
        double hook = r.nextDouble() < 0.3 ? Math.toRadians((25 + 35 * r.nextDouble()) * (r.nextBoolean() ? 1 : -1)) / 3 : 0;
        double ph = r.nextDouble() * 6.28, fr = 1 + 2 * r.nextDouble(), bulge = 0.12 + 0.2 * r.nextDouble();
        // relief: none on passive margins and on one in five of the others; else a range off the axis, in massifs
        double spine = margin == M_PASSIVE || r.nextDouble() < 0.2 ? 0 : 0.18 + 0.27 * r.nextDouble();
        double off = (r.nextBoolean() ? 1 : -1) * (0.15 + 0.4 * r.nextDouble());
        double massif = margin == M_ACTIVE ? 0.1 + 0.6 * r.nextDouble() : 0.3 + 0.7 * r.nextDouble();
        List<double[]> pts = new ArrayList<>();
        List<Double> rad = new ArrayList<>(), hs = new ArrayList<>();
        double[] h = t.clone();
        double[] q = step(p, h, -0.7 * r0);
        boolean wide = false;
        for (int i = 0; i < n; i++) {
            double s = i / (double) (n - 1);
            double rr = r0 * (1.3 - 0.4 * s) * (1 - 0.62 * smooth(0.72, 1, s)) * (1 + bulge * Math.sin(ph + fr * 6.28 * s));
            pts.add(q);
            rad.add(rr);
            hs.add(spine * smooth(0.02, 0.25, s) * (1 - 0.55 * s));
            if (s > 0.25 && landAt(q)) return false;
            if (s > 0.38) {
                // open water on both sides of the outer part, and a wide sea on at least one: it stands out, it does
                // not fill a bay or merge into other land
                double[] left = turn(q, h, Math.PI / 2), right = turn(q, h, -Math.PI / 2);
                double w = Math.max(110, 1.1 * r0);
                double a = seaRun(q, left, rr + 40, rr + 0.4 * len), b = seaRun(q, right, rr + 40, rr + 0.4 * len);
                if (a < rr + w || b < rr + w) return false;
                if (a >= rr + 0.4 * len || b >= rr + 0.4 * len) wide = true;
                else if (s > 0.55) return false;
            }
            h = turn(q, h, bend + (s > 0.66 ? hook : 0) + Math.toRadians(16 * (r.nextDouble() - 0.5)));
            q = step(q, h, ds);
        }
        if (!wide || !zoneOk(pts, rad)) return false;
        double[] tip = pts.get(n - 1);
        double tipR = rad.get(n - 1);
        // the tip in open sea: at most a third of the horizon closed within 0.4 of the length
        if (openDirs(tip, tipR + 50, Math.max(300, 0.4 * len)) < 8) return false;
        add(chain(LAND, pts, rad, hs, Math.max(45, Math.min(110, 0.9 * r0)), 0, off, massif));
        info.add(new Info(T_NARROW, margin, Math.toDegrees(lonOf(p)), latOf(p), len, 2 * r0, Math.toDegrees(lonOf(tip)), latOf(tip)));
        roots.add(new double[]{p[0], p[1], p[2], excl});
        // an island continuing the line (Sicily, Sri Lanka, Sakhalin)
        double[] hh = h.clone();
        double[] end = tip;
        if (r.nextDouble() < 0.5) {
            double gap = tipR + 45 + 90 * r.nextDouble(), il = len * (0.1 + 0.18 * r.nextDouble());
            double ir = Math.max(24, tipR * (0.8 + 0.9 * r.nextDouble()));
            hh = turn(end, hh, Math.toRadians(50 * (r.nextDouble() - 0.5)));
            double[] a = step(end, hh, gap + ir);
            double[] b = go(a, hh, il);
            if (island(a, b, ir, spine * 0.6)) end = b;
        }
        // an island arc running on from an active margin's peninsula (Aleutians, Kurils)
        if (margin == M_ACTIVE && r.nextDouble() < 0.3) {
            int m = 4 + r.nextInt(4);
            double curve = Math.toRadians((4 + 8 * r.nextDouble()) * (r.nextBoolean() ? 1 : -1));
            double[] a = end;
            for (int i = 0; i < m; i++) {
                hh = turn(a, hh, curve + Math.toRadians(8 * (r.nextDouble() - 0.5)));
                a = step(a, hh, 120 + 120 * r.nextDouble());
                double ir = 16 + 26 * r.nextDouble() * (1 - 0.5 * i / m);
                island(a, go(a, hh, ir * (0.5 + 2 * r.nextDouble())), ir, 0.2);
            }
        }
        // islets off one flank
        if (r.nextDouble() < 0.25) {
            int m = 1 + r.nextInt(2);
            for (int i = 0; i < m; i++) {
                int j = 3 + r.nextInt(n - 4);
                double[] a = pts.get(j), ta = toward(a, pts.get(j + 1));
                double[] o = go(a, turn(a, ta, side * Math.PI / 2), rad.get(j) + 70 + 110 * r.nextDouble());
                double ir = 16 + 22 * r.nextDouble();
                island(o, go(o, ta, ir * (0.5 + 2.5 * r.nextDouble())), ir, 0);
            }
        }
        return true;
    }

    /** An island from a to b of the given radius (km), if the sea is free there. */
    private boolean island(double[] a, double[] b, double rad, double spine) {
        double[] mid = go(a, toward(a, b), dist(a, b) / 2);
        if (landAt(a) || landAt(b) || landAt(mid) || !inZone(a) || !inZone(b)) return false;
        double[] ta = toward(a, b);
        for (double ang : new double[]{Math.PI / 2, -Math.PI / 2})
            if (landAt(go(mid, turn(mid, ta, ang), rad + 45))) return false;
        if (landAt(go(a, ta, -rad - 45)) || landAt(go(b, ta, rad + 45))) return false;
        add(chain(LAND, List.of(a, mid, b), List.of(rad * 0.75, rad, rad * 0.7), List.of(spine, spine, spine),
                Math.max(22, 0.8 * rad), 0, 0.3 * (r.nextDouble() - 0.5), 0.5));
        info.add(new Info(T_ISLAND, M_PASSIVE, Math.toDegrees(lonOf(mid)), latOf(mid), dist(a, b) + 2 * rad, 2 * rad));
        return true;
    }

    /** A short tapering cape or horn. */
    private boolean cape(double[] p, double[] nrm, int margin) {
        double len = 200 + 380 * r.nextDouble();
        double r0 = len * (0.4 + 0.3 * r.nextDouble());
        if (!clearOfRoots(p, 0.5 * len + 100)) return false;
        double[] t = turn(p, nrm, Math.toRadians(80 * (r.nextDouble() - 0.5)));
        if (seaRun(p, t, 150, len + 450) < len + 450) return false;
        double bend = Math.toRadians(50 * (r.nextDouble() - 0.5)) / 6;
        List<double[]> pts = new ArrayList<>();
        List<Double> rad = new ArrayList<>(), hs = new ArrayList<>();
        double[] h = t.clone();
        double[] q = step(p, h, -0.8 * r0);
        int n = 7;
        double ds = (len + 0.8 * r0) / (n - 1);
        double spine = margin == M_PASSIVE || r.nextDouble() < 0.3 ? 0 : 0.2 + 0.2 * r.nextDouble();
        double shape = 0.8 + 0.6 * r.nextDouble();
        for (int i = 0; i < n; i++) {
            double s = i / (double) (n - 1);
            pts.add(q);
            rad.add(Math.max(20, r0 * Math.pow(1 - s, shape)));
            hs.add(spine * smooth(0.2, 0.5, s) * (1.3 - s));
            if (s > 0.6 && landAt(q)) return false;
            h = turn(q, h, bend);
            q = step(q, h, ds);
        }
        if (!zoneOk(pts, rad)) return false;
        if (openDirs(pts.get(n - 1), 80, 300) < 8) return false;
        add(chain(LAND, pts, rad, hs, Math.max(50, Math.min(120, 0.5 * r0)), 0, 0.6 * (r.nextDouble() - 0.5), 0.3 + 0.7 * r.nextDouble()));
        info.add(new Info(T_CAPE, margin, Math.toDegrees(lonOf(p)), latOf(p), len, 2 * r0));
        roots.add(new double[]{p[0], p[1], p[2], 0.5 * len + 100});
        return true;
    }

    /** A neck of land to another landmass across a narrow sea (Panama, Sinai), open sea on both sides of it. */
    private boolean isthmus(double[] p, double[] nrm, double gap, int margin) {
        if (!clearOfRoots(p, 0.5 * gap + 150)) return false;
        double len = gap + 240;
        int n = 12;
        double r0 = 45 + 35 * r.nextDouble();
        double amp = Math.toRadians((12 + 22 * r.nextDouble()) * (r.nextBoolean() ? 1 : -1));
        double spine = margin == M_PASSIVE || r.nextDouble() < 0.35 ? 0 : 0.25 + 0.2 * r.nextDouble();
        double ph = r.nextDouble() * 6.28;
        List<double[]> pts = new ArrayList<>();
        List<Double> rad = new ArrayList<>(), hs = new ArrayList<>();
        double[] h = turn(p, nrm, amp);
        double[] q = step(p, h, -120);
        double ds = len / Math.cos(amp * 0.6) / (n - 1);
        int own = comp[cellOf(p)];
        for (int i = 0; i < n; i++) {
            double s = i / (double) (n - 1);
            pts.add(q);
            // wider where it joins each continent, an S-bend between
            rad.add(r0 * (1 + 1.1 * Math.pow(Math.abs(2 * s - 1), 2.5)) * (1 + 0.2 * Math.sin(ph + 9 * s)));
            hs.add(spine);
            if (s > 0.3 && s < 0.7) {
                // a sea on each side, not a lagoon: 600 km of water both ways from the middle part
                if (landAt(q) || seaRun(q, turn(q, h, Math.PI / 2), 80, 600) < 600 || seaRun(q, turn(q, h, -Math.PI / 2), 80, 600) < 600)
                    return false;
            }
            h = turn(q, h, -2 * amp / (n - 1) * (1 + 0.6 * Math.cos(Math.PI * s)));
            q = step(q, h, ds);
        }
        // it must reach the other landmass (not its own: that would only close a bay)
        boolean reaches = false;
        for (int i = n - 3; i < n; i++) {
            int k = cellOf(pts.get(i));
            if (land[k] && comp[k] != own && comp[k] != 0 && areaM[comp[k]] > 1) reaches = true;
        }
        if (!reaches || !zoneOk(pts, rad)) return false;
        add(chain(LAND, pts, rad, hs, 50, 0, 0.5 * (r.nextDouble() - 0.5), 0.3 + 0.6 * r.nextDouble()));
        info.add(new Info(T_ISTHMUS, margin, Math.toDegrees(lonOf(p)), latOf(p), len, 2 * r0));
        roots.add(new double[]{p[0], p[1], p[2], 0.5 * gap + 150});
        double[] far = pts.get(n - 1);
        roots.add(new double[]{far[0], far[1], far[2], 0.4 * gap + 150});
        return true;
    }

    /**
     * A peninsular subcontinent: tapering (India) or a block (Arabia, Iberia, Alaska), 900-3,000 km long, with what
     * its margin gives it: a mountain wall across the root, a narrow neck, a gulf beside it, a peninsula of its own, an
     * island off the tip.
     */
    private boolean subcontinent(double[] p, double[] nrm, int margin, double area) {
        double u = r.nextDouble();
        // India 2,000 km, Arabia 2,200, Indochina 1,800, Iberia 900: none longer than about 2,300
        double len = 900 + 1400 * Math.pow(u, 1.3);
        len = Math.min(len, 500 + 330 * Math.sqrt(area));
        if (len < 800) return false;
        double w0 = Math.max(650, Math.min(1700, len * (0.5 + 0.4 * r.nextDouble())));
        // lobes along the body, so a large one is not a plain oval
        double lobePh = r.nextDouble() * 6.28, lobeFr = 1.2 + 1.6 * r.nextDouble(), lobe = 0.1 + 0.16 * r.nextDouble();
        boolean taper = margin == M_COLLISION ? r.nextDouble() < 0.6 : r.nextDouble() < 0.3;
        double excl = 0.6 * len + 0.4 * w0;
        if (!clearOfRoots(p, excl)) return false;
        double[] t = turn(p, nrm, Math.toRadians(40 * (r.nextDouble() - 0.5)));
        // room: the sea ahead is wider than the subcontinent is long
        if (seaRun(p, t, 260, len + 650) < len + 650) return false;
        double ds = Math.min(len / 9, 170);
        int n = (int) Math.ceil(len / ds) + 1;
        double bend = Math.toRadians(45 * (r.nextDouble() - 0.5)) / n;
        double neck = taper ? 1 : 0.55 + 0.45 * r.nextDouble();
        double peak = 0.45 + 0.25 * r.nextDouble();
        List<double[]> pts = new ArrayList<>();
        List<Double> rad = new ArrayList<>(), hs = new ArrayList<>();
        double[] h = t.clone();
        double back = 0.3 * w0;
        double[] q = step(p, h, -back);
        int nb = (int) Math.ceil(back / ds);
        // a range along the body: on active margins (near one coast), sometimes on collision ones
        double spine = margin == M_ACTIVE ? 0.2 + 0.25 * r.nextDouble() : margin == M_COLLISION && !taper && r.nextDouble() < 0.5 ? 0.1 + 0.2 * r.nextDouble() : 0;
        double off = (r.nextBoolean() ? 1 : -1) * (0.25 + 0.4 * r.nextDouble());
        double inner = margin == M_PASSIVE ? 0.03 + 0.07 * r.nextDouble() : 0.08 + 0.12 * r.nextDouble();
        int seaN = 0, tot = 0;
        double newKm2 = 0;
        for (int i = -nb; i < n; i++) {
            double s = Math.max(0, i / (double) (n - 1));
            double rr;
            if (taper) rr = w0 / 2 * (1 - 0.86 * Math.pow(s, 0.85 + 0.4 * u)) + 45;
            else {
                // neck at the root, widest at `peak`, a round end
                double body = s < peak ? neck + (1 - neck) * smooth(0, peak, s) : 1 - 0.55 * smooth(peak, 1.05, s);
                rr = w0 / 2 * body * (1 + lobe * Math.sin(lobePh + lobeFr * 6.28 * s));
            }
            pts.add(q);
            rad.add(rr);
            hs.add(spine * smooth(0.05, 0.3, s));
            if (s > 0.25 && landAt(q)) return false;
            double[] left = turn(q, h, Math.PI / 2);
            if (i >= 1) {
                // what it adds: its body must lie over what is sea now, or it is no peninsula, only a bulge
                for (double o : new double[]{-0.85, -0.45, 0, 0.45, 0.85}) {
                    boolean sea = !landAt(go(q, left, o * rr));
                    if (s > 0.2) {
                        tot++;
                        if (sea) seaN++;
                    }
                    if (sea) newKm2 += 0.4 * rr * ds;
                }
            }
            if (s > 0.45) {
                // open water beside the outer half
                double w = rr + Math.max(150, 0.18 * w0);
                if (seaRun(q, left, rr + 40, w) < w || seaRun(q, turn(q, h, -Math.PI / 2), rr + 40, w) < w) return false;
            }
            h = turn(q, h, bend + (i >= 1 ? Math.toRadians(14 * (r.nextDouble() - 0.5)) : 0));
            q = step(q, h, ds);
        }
        if (seaN < 0.8 * tot || newKm2 < 0.35e6 || !zoneOk(pts, rad)) return false;
        double[] tipP = pts.get(pts.size() - 1);
        if (openDirs(tipP, rad.get(pts.size() - 1) + 60, Math.max(400, 0.3 * len)) < 7) return false;
        int i0 = nb;   // the node at the root
        double[] root = pts.get(i0), tr = toward(root, pts.get(i0 + 1));
        double side = r.nextBoolean() ? 1 : -1;
        // the mountain wall across the root (Himalaya, Pyrenees, Zagros, Alaska Range): only where it stands on the
        // continent behind the root, and then built before the body is drawn into the mask
        Chain wall = null;
        Info wallInfo = null;
        if (margin == M_COLLISION || (margin == M_ACTIVE && r.nextDouble() < 0.5) || r.nextDouble() < 0.15) {
            double half = w0 * (0.5 + 0.25 * r.nextDouble()), inland = 150 + 200 * r.nextDouble();
            double arc = Math.toRadians(25 + 35 * r.nextDouble()) * (r.nextDouble() < 0.75 ? 1 : -1);
            int m = 9;
            List<double[]> wp = new ArrayList<>();
            List<Double> wr = new ArrayList<>(), wh = new ArrayList<>();
            double[] c0 = go(root, tr, -inland);
            double hgt = 0.22 + 0.25 * r.nextDouble(), wid = 110 + 120 * r.nextDouble();
            for (int k = 0; k < 2; k++) {
                // each half from the middle outwards, bowing back towards the continent
                double sg = k == 0 ? 1 : -1;
                double[] hw = turn(c0, toward(c0, root), sg * Math.PI / 2);
                double[] a = c0;
                List<double[]> half1 = new ArrayList<>();
                for (int i = 0; i <= m / 2; i++) {
                    half1.add(a);
                    hw = turn(a, hw, sg * arc / (m / 2) + Math.toRadians(8 * (r.nextDouble() - 0.5)));
                    a = step(a, hw, half / (m / 2));
                }
                if (k == 0) for (int i = half1.size() - 1; i >= 0; i--) wp.add(half1.get(i));
                else for (int i = 1; i < half1.size(); i++) wp.add(half1.get(i));
            }
            int onLand = 0;
            for (int i = 0; i < wp.size(); i++) {
                double s = Math.abs(2.0 * i / (wp.size() - 1) - 1);
                wr.add(wid * (1 - 0.4 * s));
                wh.add(hgt * (1 - 0.6 * s * s));
                if (landAt(wp.get(i))) onLand++;
            }
            if (onLand >= 0.75 * wp.size() && landAt(c0) && landAt(go(c0, tr, -150))) {
                wall = chain(RANGE, wp, wr, wh, 1, 0, 0.5 * (r.nextDouble() - 0.5), 0.2 + 0.6 * r.nextDouble());
                wallInfo = new Info(T_WALL, margin, Math.toDegrees(lonOf(c0)), latOf(c0), 2 * half, 2 * wid);
            }
        }
        add(chain(LAND, pts, rad, hs, 190, inner, off, 0.3 + 0.6 * r.nextDouble()));
        info.add(new Info(taper ? T_SUB_TAPER : T_SUB_BLOCK, margin, Math.toDegrees(lonOf(p)), latOf(p), len, w0,
                Math.toDegrees(lonOf(tipP)), latOf(tipP)));
        roots.add(new double[]{p[0], p[1], p[2], excl});
        if (wall != null) {
            add(wall);
            info.add(wallInfo);
        }
        // gulfs beside the root (Persian Gulf, Red Sea, Bay of Bengal's head, Gulf of Mexico)
        int gulfs = margin == M_ACTIVE ? (r.nextDouble() < 0.3 ? 1 : 0) : r.nextDouble() < 0.75 ? (r.nextDouble() < 0.3 ? 2 : 1) : 0;
        for (int k = 0; k < gulfs; k++) {
            double sg = k == 0 ? side : -side;
            double gl = len * (0.25 + 0.35 * r.nextDouble()), gr = 70 + 120 * r.nextDouble();
            // from the sea beside the body, back past the root into the continent, leaning away from the axis
            int j = i0 + Math.max(1, (int) ((n - 1) * 0.3));
            double[] a = pts.get(j), ta = toward(a, pts.get(j + 1));
            double[] start = go(a, turn(a, ta, sg * Math.PI / 2), rad.get(j) + gr + 60);
            double[] hg = turn(start, parallel(a, ta, start), Math.PI + sg * Math.toRadians(-10 - 25 * r.nextDouble()));
            List<double[]> gp = new ArrayList<>();
            List<Double> grd = new ArrayList<>(), gh = new ArrayList<>();
            double total = (j - i0) * ds + gl;
            int m = 8;
            double[] gq = start;
            double gb = Math.toRadians(30 * (r.nextDouble() - 0.5)) / m;
            for (int i = 0; i < m; i++) {
                double s = i / (double) (m - 1);
                gp.add(gq);
                grd.add(gr * (1.15 - 0.7 * s));
                gh.add(0.0);
                hg = turn(gq, hg, gb);
                gq = step(gq, hg, total / (m - 1));
            }
            // it opens to the sea, and land remains behind the head (no cutting the continent through)
            double[] head = gp.get(m - 1);
            if (landAt(start) || !landAt(go(head, hg, 250)) || !landAt(go(head, hg, 450)) || !zoneOk(gp, grd)) continue;
            add(chain(CARVE, gp, grd, gh, 120, 0));
            info.add(new Info(T_GULF, margin, Math.toDegrees(lonOf(start)), latOf(start), total, 2 * gr));
        }
        // a peninsula of its own (Malay on Indochina, the Alaska Peninsula, Kola)
        if (r.nextDouble() < (margin == M_ACTIVE ? 0.4 : 0.2)) {
            int j = i0 + (int) ((n - 1) * (0.55 + 0.4 * r.nextDouble()));
            j = Math.min(j, pts.size() - 2);
            double[] a = pts.get(j), ta = toward(a, pts.get(j + 1));
            double ang = side * Math.toRadians(20 + 60 * r.nextDouble());
            double[] hd = turn(a, ta, ang);
            double[] rootP = go(a, hd, rad.get(j));
            double[] hp = toward(rootP, go(a, hd, rad.get(j) + 50));
            narrow(rootP, hp, margin, 50, hp);
        }
        // an island off the tip (Sri Lanka, Socotra)
        if (r.nextDouble() < 0.4) {
            double[] tip = pts.get(pts.size() - 1);
            double[] tt = turn(tip, parallel(pts.get(pts.size() - 2), toward(pts.get(pts.size() - 2), tip), tip),
                    -side * Math.toRadians(20 + 50 * r.nextDouble()));
            double ir = 45 + 80 * r.nextDouble();
            double[] a = go(tip, tt, rad.get(pts.size() - 1) + ir + 70 + 80 * r.nextDouble());
            island(a, go(a, turn(a, toward(a, tip), Math.PI / 2 + r.nextDouble()), ir * (0.6 + 1.6 * r.nextDouble())), ir, 0.1);
        }
        return true;
    }

    /** The heading t at a, carried to b (b near a): t made tangent at b. */
    private static double[] parallel(double[] a, double[] t, double[] b) {
        double d = t[0] * b[0] + t[1] * b[1] + t[2] * b[2];
        double[] o = {t[0] - d * b[0], t[1] - d * b[1], t[2] - d * b[2]};
        double n = Math.sqrt(o[0] * o[0] + o[1] * o[1] + o[2] * o[2]);
        for (int i = 0; i < 3; i++) o[i] /= n;
        return o;
    }

    /** Bounding caps and the grid of cells any feature can reach. */
    private void finish() {
        chains = list.toArray(new Chain[0]);
        for (Chain c : chains) {
            double sx = 0, sy = 0, sz = 0;
            for (int i = 0; i < c.x.length; i++) {
                sx += c.x[i];
                sy += c.y[i];
                sz += c.z[i];
            }
            double n = Math.sqrt(sx * sx + sy * sy + sz * sz);
            c.cx = sx / n;
            c.cy = sy / n;
            c.cz = sz / n;
            double reach = 0;
            double[] ctr = {c.cx, c.cy, c.cz};
            for (int i = 0; i < c.x.length; i++)
                reach = Math.max(reach, dist(ctr, new double[]{c.x[i], c.y[i], c.z[i]}) + c.rad[i] + (c.kind == RANGE ? 0 : Math.min(150, 0.8 * c.rad[i])));
            c.reach = c.kind == LAND ? Math.min(REACH_LAND, 4.5 * c.ramp + 60) : c.kind == CARVE ? REACH_CARVE : 0;
            reach += c.reach;
            c.cosReach = Math.cos(Math.min(Math.PI, reach / R_KM));
            c.cosNear = Math.cos(Math.min(Math.PI, (reach + WARP_MAX + 400) / R_KM));
        }
        near = new byte[GW * GH];
        java.util.stream.IntStream.range(0, GH).parallel().forEach(g -> {
            double lat = WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G)));
            // margin: the warp, and the grid cell's own size (its north-south size grows towards the poles)
            double cl = Math.max(0.05, Math.cos(Math.toRadians(lat)));
            double margin = WARP_MAX + 1.5 * G * PlanetMap.KM_PER_CELL / cl;
            for (int c = 0; c < GW; c++) {
                double[] p = vec(lat, 2 * Math.PI * c / GW);
                for (Chain ch : chains) {
                    if (p[0] * ch.cx + p[1] * ch.cy + p[2] * ch.cz < ch.cosNear) continue;
                    // the chain's (radius - distance) here, without warp
                    double best = Double.NEGATIVE_INFINITY;
                    for (int i = 0; i < ch.x.length - 1; i++) {
                        double ax = ch.x[i], ay = ch.y[i], az = ch.z[i];
                        double bx = ch.x[i + 1] - ax, by = ch.y[i + 1] - ay, bz = ch.z[i + 1] - az;
                        double t = ((p[0] - ax) * bx + (p[1] - ay) * by + (p[2] - az) * bz) / (bx * bx + by * by + bz * bz);
                        t = t < 0 ? 0 : t > 1 ? 1 : t;
                        double ex = p[0] - ax - t * bx, ey = p[1] - ay - t * by, ez = p[2] - az - t * bz;
                        double rad = ch.rad[i] + t * (ch.rad[i + 1] - ch.rad[i]);
                        best = Math.max(best, rad * (ch.kind == RANGE ? 1 : 1.8) - Math.sqrt(ex * ex + ey * ey + ez * ez) * R_KM);
                    }
                    if (best > -(ch.reach + margin)) {
                        near[g * GW + c] = 1;
                        break;
                    }
                }
            }
        });
    }

    /** The grid cells (index g * GW + c) any feature can reach. */
    byte[] nearMask() {
        return near;
    }
}
