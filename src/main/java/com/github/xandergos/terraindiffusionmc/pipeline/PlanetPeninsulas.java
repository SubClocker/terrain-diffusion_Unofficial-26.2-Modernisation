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
final class PlanetPeninsulas {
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

    private static final class Chain {
        int kind;
        double[] x, y, z, rad, h;
        /** Length (km) of the coastal field ramp; interior rise (field units) of wide bodies. */
        double ramp, inner;
        double cx, cy, cz, cosReach, cosNear, reach;
    }

    /** One placed feature, for maps and tests: type, margin, root longitude/latitude (deg), length and width (km), tip. */
    record Info(int type, int margin, double lon, double lat, double lengthKm, double widthKm, double tipLon, double tipLat) {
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
    private final FastNoiseLite w1x, w1y, w1z, w2x, w2y, w2z, e1, e2;

    // ---- placement state
    private final SplittableRandom r;
    private final boolean landNorth;
    private final boolean[] land;
    private final int[] comp;
    private final List<double[]> roots = new ArrayList<>();   // x, y, z, exclusion km

    private PlanetPeninsulas(long seed, boolean landNorth, boolean[] land, int[] comp) {
        this.r = new SplittableRandom(seed ^ 0x9E2157A5C0A57L);
        this.landNorth = landNorth;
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
            double best = Double.NEGATIVE_INFINITY, bestR = 1, bestH = 0, bestD = 0;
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
                    double u = best / bestR;
                    range = Math.max(range, bestH * (0.8 + 0.6 * rough1 + 0.4 * rough2) * u * Math.sqrt(u));
                }
                continue;
            }
            if (Double.isNaN(rough1)) {
                rough1 = e1.GetNoise(nx, ny, nz);
                rough2 = e2.GetNoise(nx, ny, nz);
            }
            // the edge wanders by up to a third of the local half-width, so a narrow neck is never cut
            double amp = c.kind == CARVE ? Math.min(80, 0.6 * bestR) : Math.min(150, 0.8 * bestR);
            double p = best + amp * rough1 + Math.min(22, 0.3 * bestR) * rough2;
            if (c.kind == LAND) {
                double u = p / c.ramp;
                double v = p > 0 ? K * Math.tanh(u) + c.inner * smooth(0, 5 * c.ramp, p) + 0.6 * d * smooth(0, 160, p)
                        : K * u * (1 + (p / 120) * (p / 120));
                // the spine: a ridge along the axis (a low one on every peninsula, so coast detail cannot cut it)
                if (p > 0) {
                    double across = bestD / (0.5 * bestR + 25);
                    if (across < 1) {
                        // peaks and saddles along the crest
                        double crest = bestH * (0.75 + 0.5 * rough1 + 0.35 * rough2);
                        v += (0.04 + Math.max(0, crest)) * Math.pow(1 - across, 1.4) * smooth(0, 0.3 * bestR, p);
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

    /** Latitude towards the land pole (degrees): features keep clear of both polar regions. */
    private boolean inZone(double[] p) {
        double tl = landNorth ? latOf(p) : -latOf(p);
        return tl < 50 && tl > -60;
    }

    // =========================================================================
    // Placement
    // =========================================================================

    /**
     * The peninsulas of a planet: {@code gridF} is the land field on {@link PlanetMap}'s grid (canonical columns),
     * {@code sea0} its sea level. Null when there is nothing to add.
     */
    static PlanetPeninsulas build(long seed, boolean supercontinent, boolean landNorth, float[] gridF, float sea0) {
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
        PlanetPeninsulas pp = new PlanetPeninsulas(seed, landNorth, land, comp);
        pp.sea = sea0;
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
        double cellM = (G * PlanetMap.KM_PER_CELL) * (G * PlanetMap.KM_PER_CELL) / 1e6;
        int isthmuses = 0;
        for (int id = 1; id < sizes.size(); id++) {
            double area = sizes.get(id) * cellM;
            List<Integer> coast = coasts.get(id);
            if (area < 0.25 || coast == null || coast.size() < 8) continue;
            SplittableRandom r = pp.r;
            // how many: with the continent's size (a Eurasia: several subcontinents and many peninsulas)
            // (the supercontinent's coast is plainer to start with, so it gets more per area)
            double perSub = supercontinent ? 14 : 20, perNar = supercontinent ? 6.5 : 10, perCape = supercontinent ? 9 : 13;
            int nSub = (int) Math.min(supercontinent ? 9 : 5, Math.floor(area / perSub * (0.6 + 0.8 * r.nextDouble()) + 0.8 * r.nextDouble()));
            int nNar = (int) Math.min(supercontinent ? 16 : 9, Math.floor(area / perNar * (0.6 + 0.8 * r.nextDouble())
                    + r.nextDouble() * (area > 2 ? 1.5 : 0.6)));
            if (area > 3) nNar = Math.max(1, nNar);
            int nCape = (int) Math.min(8, Math.floor(area / perCape * (0.5 + r.nextDouble()) + r.nextDouble()));
            for (int k = 0; k < nSub; k++) pp.tryPlace(coast, id, T_SUB_BLOCK, area);
            if (isthmuses < 2 && area > 2.5 && r.nextDouble() < (supercontinent ? 0.25 : 0.7) && pp.tryPlace(coast, id, T_ISTHMUS, area))
                isthmuses++;
            for (int k = 0; k < nNar; k++) pp.tryPlace(coast, id, T_NARROW, area);
            for (int k = 0; k < nCape; k++) pp.tryPlace(coast, id, T_CAPE, area);
        }
        if (pp.list.isEmpty()) return null;
        pp.finish();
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

    private boolean clearOfRoots(double[] p, double ex) {
        for (double[] q : roots) if (dist(p, q) < ex + q[3]) return false;
        return true;
    }

    private boolean tryPlace(List<Integer> coast, int id, int type, double area) {
        for (int attempt = 0; attempt < 50; attempt++) {
            int k = coast.get(r.nextInt(coast.size()));
            int g = k / GW, c = k % GW;
            double lat = WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G)));
            // fewer at high latitude (the grid's cells crowd there)
            if (r.nextDouble() > Math.cos(Math.toRadians(lat))) continue;
            double[] p = vec(lat, 2 * Math.PI * c / GW);
            if (!inZone(p)) continue;
            double[] nrm = normalAt(p);
            if (nrm == null) continue;
            double open = nrm[3];
            int[] hit = new int[1];
            double fetch = fetch(p, nrm, 9000, hit);
            int margin = fetch >= 6000 ? (r.nextDouble() < 0.85 ? M_ACTIVE : M_PASSIVE)
                    : fetch < 2400 ? (r.nextDouble() < 0.8 ? M_COLLISION : M_PASSIVE)
                    : (r.nextDouble() < 0.75 ? M_PASSIVE : r.nextBoolean() ? M_ACTIVE : M_COLLISION);
            boolean ok = switch (type) {
                case T_SUB_BLOCK -> open > 0.3 && open < 0.72 && fetch > 1400
                        && (margin != M_ACTIVE || r.nextDouble() < 0.4) && subcontinent(p, nrm, margin, area);
                case T_NARROW -> open > 0.25 && open < 0.8 && fetch > 700 && narrow(p, nrm, margin, area, null);
                case T_CAPE -> open > 0.3 && fetch > 500 && cape(p, nrm, margin);
                case T_ISTHMUS -> fetch > 300 && fetch < 1500 && hit[0] >= 0 && comp[hit[0]] != id
                        && isthmus(p, nrm, fetch, margin);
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

    /** All points clear of the polar regions. */
    private boolean zoneOk(List<double[]> pts, List<Double> rad) {
        for (int i = 0; i < pts.size(); i++) {
            double tl = landNorth ? latOf(pts.get(i)) : -latOf(pts.get(i));
            double deg = Math.toDegrees(rad.get(i) / R_KM);
            if (tl + deg > 54 || tl - deg < -64) return false;
        }
        return true;
    }

    /**
     * A narrow peninsula from root p heading out along nrm: 300-1,500 km long, 50-300 km wide, bent, with islands.
     * {@code from}: the heading to use instead (a peninsula on a subcontinent), else null.
     */
    private boolean narrow(double[] p, double[] nrm, int margin, double area, double[] from) {
        double u = r.nextDouble();
        double len = 300 + 1200 * Math.pow(u, 1.6);
        if (area < 3) len = Math.min(len, 250 + 180 * Math.sqrt(area) * (0.6 + 0.8 * r.nextDouble()));
        if (from != null) len = 300 + 600 * r.nextDouble();
        double r0 = Math.max(34, Math.min(150, len * (0.06 + 0.09 * r.nextDouble())));
        double side = r.nextBoolean() ? 1 : -1;
        // active margins: oblique to the coast, a gulf between the peninsula and the mainland (Baja, Kamchatka)
        double oblique = from != null ? 0 : margin == M_ACTIVE ? Math.toRadians(35 + 30 * r.nextDouble())
                : Math.toRadians(32 * r.nextDouble());
        double[] t = from != null ? from.clone() : turn(p, nrm, side * oblique);
        if (from == null && !clearOfRoots(p, 0.42 * len)) return false;
        int n = 11;
        double ds = len / (n - 1);
        double bend = Math.toRadians((20 + 70 * r.nextDouble()) * (r.nextBoolean() ? 1 : -1)) / n;
        // on an active margin the peninsula curls back along the coast
        if (margin == M_ACTIVE && from == null) bend = -side * Math.abs(bend) * 0.6;
        double hook = r.nextDouble() < 0.3 ? Math.toRadians((25 + 35 * r.nextDouble()) * (r.nextBoolean() ? 1 : -1)) / 3 : 0;
        double ph = r.nextDouble() * 6.28, fr = 1 + 2 * r.nextDouble(), bulge = 0.12 + 0.2 * r.nextDouble();
        double spine = margin == M_PASSIVE ? (r.nextDouble() < 0.25 ? 0.1 : 0) : 0.18 + 0.27 * r.nextDouble();
        List<double[]> pts = new ArrayList<>();
        List<Double> rad = new ArrayList<>(), hs = new ArrayList<>();
        double[] h = t.clone();
        double[] q = step(p, h, -0.7 * r0);
        for (int i = 0; i < n; i++) {
            double s = i / (double) (n - 1);
            double rr = r0 * (1.3 - 0.4 * s) * (1 - 0.62 * smooth(0.72, 1, s)) * (1 + bulge * Math.sin(ph + fr * 6.28 * s));
            pts.add(q);
            rad.add(rr);
            hs.add(spine * smooth(0.02, 0.25, s) * (1 - 0.55 * s));
            if (s > 0.18 && landAt(q)) return false;
            if (s > 0.4) {
                // open water on both sides of the outer part: it stands out, it does not merge into other land
                double w = rr + 80;
                if (landAt(go(q, turn(q, h, Math.PI / 2), w)) && landAt(go(q, turn(q, h, -Math.PI / 2), w))) return false;
            }
            h = turn(q, h, bend + (s > 0.66 ? hook : 0) + Math.toRadians(16 * (r.nextDouble() - 0.5)));
            q = step(q, h, ds);
        }
        if (!zoneOk(pts, rad)) return false;
        double[] tip = pts.get(n - 1);
        double tipR = rad.get(n - 1);
        list.add(chain(LAND, pts, rad, hs, Math.max(45, Math.min(110, 0.9 * r0)), 0));
        info.add(new Info(T_NARROW, margin, Math.toDegrees(lonOf(p)), latOf(p), len, 2 * r0, Math.toDegrees(lonOf(tip)), latOf(tip)));
        roots.add(new double[]{p[0], p[1], p[2], 0.42 * len});
        // an island continuing the line (Sicily, Sri Lanka, Sakhalin)
        double[] hh = h.clone();
        double[] end = tip;
        if (r.nextDouble() < 0.55) {
            double gap = tipR + 45 + 90 * r.nextDouble(), il = len * (0.1 + 0.18 * r.nextDouble());
            double ir = Math.max(18, tipR * (0.8 + 0.9 * r.nextDouble()));
            hh = turn(end, hh, Math.toRadians(50 * (r.nextDouble() - 0.5)));
            double[] a = step(end, hh, gap + ir);
            double[] b = go(a, hh, il);
            if (island(a, b, ir, spine * 0.6)) end = b;
        }
        // an island arc running on from an active margin's peninsula (Aleutians, Kurils)
        if (margin == M_ACTIVE && r.nextDouble() < 0.35) {
            int m = 4 + r.nextInt(5);
            double curve = Math.toRadians((4 + 8 * r.nextDouble()) * (r.nextBoolean() ? 1 : -1));
            double[] a = end;
            for (int i = 0; i < m; i++) {
                hh = turn(a, hh, curve + Math.toRadians(8 * (r.nextDouble() - 0.5)));
                a = step(a, hh, 110 + 110 * r.nextDouble());
                double ir = 12 + 26 * r.nextDouble() * (1 - 0.5 * i / m);
                island(a, go(a, hh, ir * (0.5 + 2 * r.nextDouble())), ir, 0.2);
            }
        }
        // islets off one flank
        if (r.nextDouble() < 0.4) {
            int m = 1 + r.nextInt(3);
            for (int i = 0; i < m; i++) {
                int j = 3 + r.nextInt(n - 4);
                double[] a = pts.get(j), ta = toward(a, pts.get(j + 1));
                double[] o = go(a, turn(a, ta, side * Math.PI / 2), rad.get(j) + 60 + 110 * r.nextDouble());
                double ir = 10 + 22 * r.nextDouble();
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
            if (landAt(go(mid, turn(mid, ta, ang), rad + 35))) return false;
        list.add(chain(LAND, List.of(a, mid, b), List.of(rad * 0.75, rad, rad * 0.7), List.of(spine, spine, spine),
                Math.max(22, 0.8 * rad), 0));
        info.add(new Info(T_ISLAND, M_PASSIVE, Math.toDegrees(lonOf(mid)), latOf(mid), dist(a, b) + 2 * rad, 2 * rad));
        return true;
    }

    /** A short tapering cape or horn. */
    private boolean cape(double[] p, double[] nrm, int margin) {
        double len = 180 + 380 * r.nextDouble();
        double r0 = len * (0.4 + 0.3 * r.nextDouble());
        if (!clearOfRoots(p, 0.35 * len)) return false;
        double[] t = turn(p, nrm, Math.toRadians(90 * (r.nextDouble() - 0.5)));
        double bend = Math.toRadians(40 * (r.nextDouble() - 0.5)) / 6;
        List<double[]> pts = new ArrayList<>();
        List<Double> rad = new ArrayList<>(), hs = new ArrayList<>();
        double[] h = t.clone();
        double[] q = step(p, h, -0.8 * r0);
        int n = 7;
        double ds = (len + 0.8 * r0) / (n - 1);
        double spine = margin == M_PASSIVE ? 0 : 0.2 + 0.2 * r.nextDouble();
        double shape = 0.8 + 0.6 * r.nextDouble();
        for (int i = 0; i < n; i++) {
            double s = i / (double) (n - 1);
            pts.add(q);
            rad.add(Math.max(14, r0 * Math.pow(1 - s, shape)));
            hs.add(spine * smooth(0.2, 0.5, s) * (1.3 - s));
            if (s > 0.6 && landAt(q)) return false;
            h = turn(q, h, bend);
            q = step(q, h, ds);
        }
        if (!zoneOk(pts, rad)) return false;
        list.add(chain(LAND, pts, rad, hs, Math.max(50, Math.min(120, 0.5 * r0)), 0));
        info.add(new Info(T_CAPE, margin, Math.toDegrees(lonOf(p)), latOf(p), len, 2 * r0));
        roots.add(new double[]{p[0], p[1], p[2], 0.35 * len});
        return true;
    }

    /** A neck of land to the landmass across a narrow sea (Panama, Sinai). */
    private boolean isthmus(double[] p, double[] nrm, double gap, int margin) {
        if (!clearOfRoots(p, 0.4 * gap)) return false;
        double len = gap + 240;
        int n = 12;
        double r0 = 32 + 45 * r.nextDouble();
        double amp = Math.toRadians((25 + 40 * r.nextDouble()) * (r.nextBoolean() ? 1 : -1));
        double spine = margin == M_PASSIVE || r.nextDouble() < 0.35 ? 0 : 0.25 + 0.2 * r.nextDouble();
        double ph = r.nextDouble() * 6.28;
        List<double[]> pts = new ArrayList<>();
        List<Double> rad = new ArrayList<>(), hs = new ArrayList<>();
        double[] h = turn(p, nrm, amp);
        double[] q = step(p, h, -120);
        double ds = len / Math.cos(amp * 0.6) / (n - 1);
        for (int i = 0; i < n; i++) {
            double s = i / (double) (n - 1);
            pts.add(q);
            // wider where it joins each continent, an S-bend between
            rad.add(r0 * (1 + 1.1 * Math.pow(Math.abs(2 * s - 1), 2.5)) * (1 + 0.2 * Math.sin(ph + 9 * s)));
            hs.add(spine);
            h = turn(q, h, -2 * amp / (n - 1) * (1 + 0.6 * Math.cos(Math.PI * s)));
            q = step(q, h, ds);
        }
        // it must reach the other land
        if (!landAt(pts.get(n - 1)) && !landAt(pts.get(n - 2)) && !landAt(pts.get(n - 3))) return false;
        if (!zoneOk(pts, rad)) return false;
        list.add(chain(LAND, pts, rad, hs, 50, 0));
        info.add(new Info(T_ISTHMUS, margin, Math.toDegrees(lonOf(p)), latOf(p), len, 2 * r0));
        roots.add(new double[]{p[0], p[1], p[2], 0.4 * gap});
        double[] far = pts.get(n - 1);
        roots.add(new double[]{far[0], far[1], far[2], 0.3 * gap});
        return true;
    }

    /**
     * A peninsular subcontinent: tapering (India) or a block (Arabia, Iberia, Alaska), 700-2,800 km long, with what
     * its margin gives it: a mountain wall across the root, a narrow neck, a gulf beside it, a peninsula of its own, an
     * island off the tip.
     */
    private boolean subcontinent(double[] p, double[] nrm, int margin, double area) {
        double u = r.nextDouble();
        double len = 700 + 2100 * Math.pow(u, 1.3);
        len = Math.min(len, 500 + 330 * Math.sqrt(area));
        double w0 = Math.max(480, Math.min(2100, len * (0.45 + 0.5 * r.nextDouble())));
        boolean taper = margin == M_COLLISION ? r.nextDouble() < 0.6 : r.nextDouble() < 0.3;
        if (!clearOfRoots(p, 0.55 * len + 0.3 * w0)) return false;
        double[] t = turn(p, nrm, Math.toRadians(50 * (r.nextDouble() - 0.5)));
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
        // a spine along the body: on active margins (a range along it), sometimes on collision ones
        double spine = margin == M_ACTIVE ? 0.2 + 0.25 * r.nextDouble() : margin == M_COLLISION && !taper ? 0.25 * r.nextDouble() : 0;
        double inner = margin == M_PASSIVE ? 0.03 + 0.07 * r.nextDouble() : 0.08 + 0.12 * r.nextDouble();
        for (int i = -nb; i < n; i++) {
            double s = Math.max(0, i / (double) (n - 1));
            double rr;
            if (taper) rr = w0 / 2 * (1 - 0.86 * Math.pow(s, 0.85 + 0.4 * u)) + 45;
            else {
                // neck at the root, widest at `peak`, a round end
                double body = s < peak ? neck + (1 - neck) * smooth(0, peak, s) : 1 - 0.55 * smooth(peak, 1.05, s);
                rr = w0 / 2 * body;
            }
            pts.add(q);
            rad.add(rr);
            hs.add(spine * smooth(0.05, 0.3, s));
            if (s > 0.3 && landAt(q)) return false;
            if (s > 0.55) {
                double w = 0.6 * rr;
                if (landAt(go(q, turn(q, h, Math.PI / 2), w)) || landAt(go(q, turn(q, h, -Math.PI / 2), w))) return false;
            }
            h = turn(q, h, bend);
            q = step(q, h, ds);
        }
        if (!zoneOk(pts, rad)) return false;
        int i0 = nb;   // the node at the root
        double[] root = pts.get(i0), tr = toward(root, pts.get(i0 + 1));
        double rootR = rad.get(i0);
        list.add(chain(LAND, pts, rad, hs, 190, inner));
        info.add(new Info(taper ? T_SUB_TAPER : T_SUB_BLOCK, margin, Math.toDegrees(lonOf(p)), latOf(p), len, w0));
        roots.add(new double[]{p[0], p[1], p[2], 0.55 * len + 0.3 * w0});
        double side = r.nextBoolean() ? 1 : -1;
        // the mountain wall across the root (Himalaya, Pyrenees, Zagros, Alaska Range)
        if (margin == M_COLLISION || (margin == M_ACTIVE && r.nextDouble() < 0.5) || r.nextDouble() < 0.15) {
            double half = w0 * (0.5 + 0.25 * r.nextDouble()), inland = 120 + 200 * r.nextDouble();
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
            for (int i = 0; i < wp.size(); i++) {
                double s = Math.abs(2.0 * i / (wp.size() - 1) - 1);
                wr.add(wid * (1 - 0.4 * s));
                wh.add(hgt * (1 - 0.6 * s * s));
            }
            list.add(chain(RANGE, wp, wr, wh, 1, 0));
            info.add(new Info(T_WALL, margin, Math.toDegrees(lonOf(c0)), latOf(c0), 2 * half, 2 * wid));
        }
        // gulfs beside the root (Persian Gulf, Red Sea, Bay of Bengal's head, Gulf of Mexico)
        int gulfs = margin == M_ACTIVE ? (r.nextDouble() < 0.3 ? 1 : 0) : r.nextDouble() < 0.75 ? (r.nextDouble() < 0.3 ? 2 : 1) : 0;
        for (int k = 0; k < gulfs; k++) {
            double sg = k == 0 ? side : -side;
            double gl = len * (0.25 + 0.35 * r.nextDouble()), gr = 60 + 120 * r.nextDouble();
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
            // land must remain behind the head (no cutting the continent through)
            double[] head = gp.get(m - 1);
            if (!landAt(go(head, hg, 250)) || !landAt(go(head, hg, 450)) || !zoneOk(gp, grd)) continue;
            list.add(chain(CARVE, gp, grd, gh, 120, 0));
            info.add(new Info(T_GULF, margin, Math.toDegrees(lonOf(start)), latOf(start), total, 2 * gr));
        }
        // a peninsula of its own (Malay on Indochina, the Alaska Peninsula, Kola)
        if (r.nextDouble() < (margin == M_ACTIVE ? 0.7 : 0.4)) {
            int j = i0 + (int) ((n - 1) * (0.55 + 0.4 * r.nextDouble()));
            j = Math.min(j, pts.size() - 2);
            double[] a = pts.get(j), ta = toward(a, pts.get(j + 1));
            double ang = side * Math.toRadians(20 + 60 * r.nextDouble());
            double[] hd = turn(a, ta, ang);
            double[] rootP = go(a, hd, rad.get(j) * 0.85);
            double[] hp = toward(rootP, go(a, hd, rad.get(j) * 0.85 + 50));
            narrow(rootP, hp, margin, 50, hp);
        }
        // an island off the tip (Sri Lanka, Socotra)
        if (r.nextDouble() < 0.45) {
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
