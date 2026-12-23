package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.WorldRivers;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Measures one frontier (a MapFrontiers polygon or chunk set, sent by the explorer page) on the real ground of the
 * world: true areas (total, land, sea, lakes, rivers), perimeter, length and width, and the temperature, rainfall and
 * elevation inside it. Everything is read from the tiles the explorer's layers are drawn from; nothing is generated
 * for the world and nothing here changes it.
 *
 * <p>The frontier is rasterised (even-odd, exact coverage along x, sub-rows along z) on the grid of the finest data
 * the work cap allows: native detail tiles for small frontiers, the coarse climate cells for country-size ones, the
 * planet's own longitude/latitude grid for anything larger on a planet world. On a planet world every cell is weighed
 * by {@link WorldPlanet#areaWeight} (cos latitude): the flat layout stretches the ground east-west towards the poles.
 */
final class ExplorerFrontierStats {

    private ExplorerFrontierStats() {}

    static final int MAX_POINTS = 200_000;
    /** Detail tiles one answer may make the pipeline generate, and how many it may read in all. */
    static final int FINE_NEW = 16, FINE_ALL = 96;
    /** The same for climate tiles (far cheaper: the coarse model only). */
    static final int COARSE_NEW = 150, COARSE_ALL = 900;
    private static final long MAX_CELLS = 6_000_000L;

    private static final LinkedHashMap<String, Map<String, Object>> CACHE = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Map<String, Object>> e) {
            return size() > 256;
        }
    };
    private static final Object FINE_LOCK = new Object();
    private static volatile long fineSerial;

    /** Thrown when a newer detailed request replaced this one. */
    static final class Superseded extends RuntimeException {}

    // =========================================================================
    // Shape
    // =========================================================================

    /** Boundary edges (block coordinates) of everything the frontier covers, even-odd. */
    private static final class Shape {
        double[] x0, z0, x1, z1;
        int n;
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        String hash;

        void edge(double ax, double az, double bx, double bz) {
            if (n == x0.length) {
                int m = n * 2;
                x0 = Arrays.copyOf(x0, m); z0 = Arrays.copyOf(z0, m); x1 = Arrays.copyOf(x1, m); z1 = Arrays.copyOf(z1, m);
            }
            x0[n] = ax; z0[n] = az; x1[n] = bx; z1[n] = bz; n++;
            minX = Math.min(minX, Math.min(ax, bx)); maxX = Math.max(maxX, Math.max(ax, bx));
            minZ = Math.min(minZ, Math.min(az, bz)); maxZ = Math.max(maxZ, Math.max(az, bz));
        }
    }

    private static Shape parse(JsonObject req) throws Exception {
        Shape s = new Shape();
        s.x0 = new double[256]; s.z0 = new double[256]; s.x1 = new double[256]; s.z1 = new double[256];
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        ByteBuffer hb = ByteBuffer.allocate(8);
        int points = 0;
        if (req.has("rings") && req.get("rings").isJsonArray()) {
            for (JsonElement re : req.getAsJsonArray("rings")) {
                JsonArray ring = re.getAsJsonArray();
                int m = ring.size();
                if (m < 3) continue;
                points += m;
                if (points > MAX_POINTS) throw new IllegalArgumentException("too many points");
                double[] px = new double[m], pz = new double[m];
                for (int k = 0; k < m; k++) {
                    JsonArray p = ring.get(k).getAsJsonArray();
                    px[k] = coord(p.get(0).getAsDouble());
                    pz[k] = coord(p.get(1).getAsDouble());
                    md.update(hb.putDouble(0, px[k]).array());
                    md.update(hb.putDouble(0, pz[k]).array());
                }
                md.update((byte) 1);
                for (int k = 0; k < m; k++) s.edge(px[k], pz[k], px[(k + 1) % m], pz[(k + 1) % m]);
            }
        }
        if (req.has("chunks") && req.get("chunks").isJsonArray()) {
            JsonArray ch = req.getAsJsonArray("chunks");
            if (points + ch.size() > MAX_POINTS) throw new IllegalArgumentException("too many chunks");
            Set<Long> set = new HashSet<>(ch.size() * 2);
            for (JsonElement ce : ch) {
                JsonArray p = ce.getAsJsonArray();
                int cx = (int) coord(p.get(0).getAsDouble()), cz = (int) coord(p.get(1).getAsDouble());
                set.add(((long) cx << 32) | (cz & 0xFFFFFFFFL));
                md.update(hb.putLong(0, ((long) cx << 32) | (cz & 0xFFFFFFFFL)).array());
            }
            md.update((byte) 2);
            for (long k : set) {
                int cx = (int) (k >> 32), cz = (int) k;
                double ax = cx * 16.0, az = cz * 16.0, bx = ax + 16, bz = az + 16;
                if (!set.contains(((long) (cx - 1) << 32) | (cz & 0xFFFFFFFFL))) s.edge(ax, az, ax, bz);
                if (!set.contains(((long) (cx + 1) << 32) | (cz & 0xFFFFFFFFL))) s.edge(bx, az, bx, bz);
                if (!set.contains(((long) cx << 32) | ((cz - 1) & 0xFFFFFFFFL))) s.edge(ax, az, bx, az);
                if (!set.contains(((long) cx << 32) | ((cz + 1) & 0xFFFFFFFFL))) s.edge(ax, bz, bx, bz);
            }
        }
        if (s.n < 3 || !(s.maxX > s.minX) || !(s.maxZ > s.minZ)) throw new IllegalArgumentException("the frontier has no area");
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        s.hash = sb.toString();
        return s;
    }

    private static double coord(double v) {
        if (!(Math.abs(v) <= 1.0e8)) throw new IllegalArgumentException("coordinate out of range");
        return v;
    }

    // =========================================================================
    // Rasteriser
    // =========================================================================

    /**
     * Coverage (0..1) of each cell of an nx x ny grid whose cell (0, 0) starts at block (gx, gz), cells {@code cs}
     * blocks wide: even-odd fill, exact along x, {@code ss} sample rows per cell along z.
     */
    private static float[] raster(Shape s, double gx, double gz, double cs, int nx, int ny) {
        int ss = ny > 8000 ? 1 : ny > 3000 ? 2 : 4;
        int rows = ny * ss;
        double h = cs / ss;
        int[] start = new int[rows + 1];
        for (int pass = 0; pass < 2; pass++) {
            double[] xs = pass == 1 ? new double[start[rows]] : null;
            int[] fill = pass == 1 ? Arrays.copyOf(start, rows) : null;
            for (int e = 0; e < s.n; e++) {
                double za = s.z0[e], zb = s.z1[e];
                if (za == zb) continue;
                double lo = Math.min(za, zb), hi = Math.max(za, zb);
                int k0 = Math.max(0, (int) Math.ceil((lo - gz) / h - 0.5)), k1 = Math.min(rows - 1, (int) Math.ceil((hi - gz) / h - 0.5) - 1);
                for (int k = k0; k <= k1; k++) {
                    if (pass == 0) { start[k + 1]++; continue; }
                    double z = gz + (k + 0.5) * h;
                    xs[fill[k]++] = s.x0[e] + (s.x1[e] - s.x0[e]) * (z - za) / (zb - za);
                }
            }
            if (pass == 0) {
                for (int k = 0; k < rows; k++) start[k + 1] += start[k];
                continue;
            }
            float[] cov = new float[nx * ny];
            float unit = (float) (1.0 / (cs * ss));
            for (int k = 0; k < rows; k++) {
                int a = start[k], b = start[k + 1];
                if (b - a < 2) continue;
                Arrays.sort(xs, a, b);
                int row = (k / ss) * nx;
                for (int q = a; q + 1 < b; q += 2) {
                    double xa = (xs[q] - gx) / cs, xb = (xs[q + 1] - gx) / cs;
                    if (xb <= 0 || xa >= nx) continue;
                    xa = Math.max(0, xa); xb = Math.min(nx, xb);
                    int ca = (int) xa, cb = Math.min(nx - 1, (int) xb);
                    if (ca == cb) { cov[row + ca] += (float) ((xb - xa) * cs) * unit; continue; }
                    cov[row + ca] += (float) ((ca + 1 - xa) * cs) * unit;
                    for (int c = ca + 1; c < cb; c++) cov[row + c] += (float) cs * unit;
                    cov[row + cb] += (float) ((xb - cb) * cs) * unit;
                }
            }
            return cov;
        }
        throw new IllegalStateException();
    }

    /** A rasterised frontier on a data grid and the tiles of that grid it touches. */
    private static final class Plan {
        double cs;
        long gi0, gj0;
        int nx, ny;
        float[] cov;
        double[] cos;
        float th;
        List<long[]> tiles = new ArrayList<>();
        int fresh;
    }

    private interface TileTest { boolean cached(int ti, int tj) throws Exception; }

    /** Null when the grid would be too large or touch more tiles than allowed. */
    private static Plan plan(Shape s, double cs, int tileCells, int capNew, int capAll, TileTest test) throws Exception {
        Plan p = new Plan();
        p.cs = cs;
        p.gj0 = (long) Math.floor(s.minX / cs);
        p.gi0 = (long) Math.floor(s.minZ / cs);
        long nx = Math.max(1, (long) Math.ceil(s.maxX / cs) - p.gj0), ny = Math.max(1, (long) Math.ceil(s.maxZ / cs) - p.gi0);
        if (nx * ny > MAX_CELLS) return null;
        if (tileCells > 0 && ((nx / tileCells + 2) * (ny / tileCells + 2) > 40L * capAll)) return null;
        p.nx = (int) nx; p.ny = (int) ny;
        p.cov = raster(s, p.gj0 * cs, p.gi0 * cs, cs, p.nx, p.ny);
        p.cos = new double[p.ny];
        boolean planet = WorldPlanet.active();
        for (int r = 0; r < p.ny; r++)
            p.cos[r] = planet ? WorldPlanet.areaWeight(WorldPlanet.latitudeDeg((p.gi0 + r + 0.5) * cs)) : 1.0;
        float max = 0;
        Set<Long> seen = new LinkedHashSet<>();
        for (int r = 0; r < p.ny; r++) {
            if (p.cos[r] <= 0) continue;
            long ti = tileCells > 0 ? Math.floorDiv(p.gi0 + r, (long) tileCells) : 0;
            for (int c = 0; c < p.nx; c++) {
                float v = p.cov[r * p.nx + c];
                if (v <= 0) continue;
                if (v > max) max = v;
                if (tileCells > 0) seen.add((ti << 32) | (Math.floorDiv(p.gj0 + c, (long) tileCells) & 0xFFFFFFFFL));
            }
        }
        if (max <= 0) return null;
        p.th = Math.min(0.5f, max);
        if (seen.size() > capAll) return null;
        for (long k : seen) {
            int ti = (int) (k >> 32), tj = (int) k;
            if (!test.cached(ti, tj)) p.fresh++;
            p.tiles.add(new long[]{ti, tj});
        }
        return p.fresh > capNew ? null : p;
    }

    // =========================================================================
    // Sums
    // =========================================================================

    private static final class Acc {
        double total, land, sea, lake, river, flat;
        double tSum, pSum, eSum, cx, cz;
        double tMin = 1e9, tMax = -1e9, cold = 1e9, warm = -1e9, pMin = 1e9, pMax = -1e9, eMin = 1e9, eMax = -1e9;
        double[] tMinAt, tMaxAt, coldAt, warmAt, pMinAt, pMaxAt, eMinAt, eMaxAt;
        boolean seasons;

        /** kind: 0 none, 1 river, 2 lake (as in the base tiles); riverShare: the part of a river cell that is water. */
        void add(double x, double z, float cov, double cos, boolean extremes, float e, float t, float amp, float p, int kind, double riverShare) {
            double w = cov * cos;
            flat += cov;
            total += w;
            cx += w * x; cz += w * z;
            double landW = 0;
            if (kind == 2) lake += w;
            else if (e < 0) sea += w;
            else if (kind == 1) { river += w * riverShare; landW = w * (1 - riverShare); }
            else landW = w;
            land += landW;
            eSum += landW * e;
            tSum += w * t;
            pSum += w * p;
            if (!extremes) return;
            if (t < tMin) { tMin = t; tMinAt = new double[]{x, z}; }
            if (t > tMax) { tMax = t; tMaxAt = new double[]{x, z}; }
            if (t - amp < cold) { cold = t - amp; coldAt = new double[]{x, z}; }
            if (t + amp > warm) { warm = t + amp; warmAt = new double[]{x, z}; }
            if (p < pMin) { pMin = p; pMinAt = new double[]{x, z}; }
            if (p > pMax) { pMax = p; pMaxAt = new double[]{x, z}; }
            if (e < eMin) { eMin = e; eMinAt = new double[]{x, z}; }
            if (e > eMax) { eMax = e; eMaxAt = new double[]{x, z}; }
        }
    }

    private static List<Long> at(double[] p) {
        return p == null ? null : List.of(Math.round(p[0]), Math.round(p[1]));
    }

    private static double r1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    // =========================================================================
    // Entry
    // =========================================================================

    /**
     * {@code req}: {rings: [[[x, z], ...], ...] and/or chunks: [[cx, cz], ...], mode: "coarse" | "fine"}. "coarse"
     * answers at once from the climate cells (or from detail tiles when they are all in the cache already) and says
     * in {@code finer} whether "fine" would read detail tiles; "fine" reads them, generating at most
     * {@link #FINE_NEW}. Areas in square metres, distances in metres, positions in blocks.
     */
    static Map<String, Object> stats(JsonObject req) throws Exception {
        Shape s = parse(req);
        boolean fine = req.has("mode") && "fine".equals(req.get("mode").getAsString());
        String key = ExplorerTiles.worldKey() + ":" + s.hash;
        int opened = WorldCaches.number();
        synchronized (CACHE) {
            Map<String, Object> hit = CACHE.get(key + ":fine");
            if (hit == null && !fine) hit = CACHE.get(key + ":coarse");
            if (hit != null) return hit;
        }
        int scale = WorldScaleManager.getCurrentScale();
        double mpb = WorldPipelineModelConfig.nativeResolution() / (double) scale;
        boolean planet = WorldPlanet.active();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("planet", planet);
        out.put("metres_per_block", mpb);
        geometry(s, mpb, planet, out);

        // the finest detail level whose tiles fit the cap
        Plan fp = null;
        int level = -1;
        for (int L = 0; L <= ExplorerTiles.MAX_LEVEL && fp == null; L++) {
            final int lv = L;
            fp = plan(s, (double) scale * (1 << L), ExplorerTiles.T, FINE_NEW, FINE_ALL,
                    (ti, tj) -> ExplorerTiles.validIndex(lv, ti, tj) && ExplorerTiles.isCached("b", lv, ti, tj));
            if (fp != null) {
                for (long[] t : fp.tiles) if (!ExplorerTiles.validIndex(L, (int) t[0], (int) t[1])) fp = null;
            }
            if (fp != null) level = L;
        }
        Acc acc = null;
        String tier = "none";
        Plan used = null;
        boolean didFine = false;
        if (fp != null && (fine || fp.fresh == 0)) {
            acc = fineSums(fp, level, scale, fine);
            tier = "detail";
            used = fp;
            didFine = true;
        }
        if (acc == null) {
            Plan cp = plan(s, 256.0 * scale, ExplorerTiles.C, COARSE_NEW, COARSE_ALL,
                    (ti, tj) -> ExplorerTiles.validClimateIndex(ti, tj) && ExplorerTiles.isCached("c", 0, ti, tj));
            if (cp != null) for (long[] t : cp.tiles) if (!ExplorerTiles.validClimateIndex((int) t[0], (int) t[1])) cp = null;
            if (cp != null) {
                acc = coarseSums(cp, scale);
                tier = "climate";
                used = cp;
            } else if (planet && ExplorerPlanet.active()) {
                Plan pp = plan(s, (double) WorldPlanet.periodBlocks() / ExplorerPlanet.GW, 0, 0, 0, (a, b) -> true);
                if (pp != null) {
                    acc = planetSums(pp);
                    tier = "planet";
                    used = pp;
                }
            }
        }
        out.put("tier", tier);
        out.put("level", didFine ? level : -1);
        out.put("finer", !didFine && fp != null);
        if (!didFine && fp != null) {
            out.put("finer_tiles", fp.tiles.size());
            out.put("finer_new", fp.fresh);
            out.put("finer_resolution_m", fp.cs * mpb);
        }
        if (acc != null && acc.total > 0) {
            double cell = used.cs * used.cs * mpb * mpb;
            out.put("resolution_m", used.cs * mpb);
            out.put("tiles", used.tiles.size());
            // exact to the terrain only at one native pixel per cell; rivers narrower than a cell are shared out
            out.put("estimate", !(didFine && level == 0));
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("total_m2", acc.total * cell);
            a.put("land_m2", acc.land * cell);
            a.put("sea_m2", acc.sea * cell);
            a.put("lake_m2", acc.lake * cell);
            a.put("river_m2", acc.river * cell);
            a.put("inland_water", didFine);
            a.put("blocks", Math.round(acc.flat * used.cs * used.cs));
            out.put("area", a);
            out.put("centroid", List.of(Math.round(acc.cx / acc.total), Math.round(acc.cz / acc.total)));
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("mean", r1(acc.tSum / acc.total));
            t.put("min", r1(acc.tMin)); t.put("min_at", at(acc.tMinAt));
            t.put("max", r1(acc.tMax)); t.put("max_at", at(acc.tMaxAt));
            t.put("coldest_month", r1(acc.cold)); t.put("coldest_month_at", at(acc.coldAt));
            t.put("warmest_month", r1(acc.warm)); t.put("warmest_month_at", at(acc.warmAt));
            out.put("temp", t);
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("mean", Math.round(acc.pSum / acc.total));
            p.put("min", Math.round(acc.pMin)); p.put("min_at", at(acc.pMinAt));
            p.put("max", Math.round(acc.pMax)); p.put("max_at", at(acc.pMaxAt));
            out.put("precip", p);
            Map<String, Object> e = new LinkedHashMap<>();
            if (acc.land > 0) e.put("mean_land", Math.round(acc.eSum / acc.land));
            e.put("min", Math.round(acc.eMin)); e.put("min_at", at(acc.eMinAt));
            e.put("max", Math.round(acc.eMax)); e.put("max_at", at(acc.eMaxAt));
            out.put("elev", e);
        } else {
            // nothing to read the ground from at this size: the outline alone, on a grid of about a million cells
            double cs = Math.max(1.0, Math.sqrt((s.maxX - s.minX) * (s.maxZ - s.minZ) / 1.0e6));
            Plan op = plan(s, cs, 0, 0, 0, (ti, tj) -> true);
            if (op != null) {
                double tot = 0, flat = 0;
                for (int r = 0; r < op.ny; r++)
                    for (int c = 0; c < op.nx; c++) { flat += op.cov[r * op.nx + c]; tot += op.cov[r * op.nx + c] * op.cos[r]; }
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("total_m2", tot * cs * cs * mpb * mpb);
                a.put("blocks", Math.round(flat * cs * cs));
                out.put("area", a);
                out.put("resolution_m", cs * mpb);
                out.put("estimate", true);
            }
            out.put("tier", "none");
        }
        synchronized (CACHE) {
            if (opened == WorldCaches.number()) CACHE.put(key + (didFine ? ":fine" : ":coarse"), out);
        }
        return out;
    }

    // =========================================================================
    // Data tiers
    // =========================================================================

    private static Acc fineSums(Plan p, int level, int scale, boolean serialised) throws Exception {
        if (!serialised) return fineSums(p, level, scale, -1);
        long mine;
        synchronized (ExplorerFrontierStats.class) { mine = ++fineSerial; }
        synchronized (FINE_LOCK) {
            return fineSums(p, level, scale, mine);
        }
    }

    private static Acc fineSums(Plan p, int level, int scale, long serial) throws Exception {
        final int T = ExplorerTiles.T, S = ExplorerTiles.S, PAD = ExplorerTiles.PAD;
        Acc acc = new Acc();
        double share = 1.0 / (1 << level);   // a river is about one native pixel wide in a cell that shows it
        for (long[] t : p.tiles) {
            if (serial >= 0 && fineSerial != serial) throw new Superseded();
            int ti = (int) t[0], tj = (int) t[1];
            ByteBuffer b = ByteBuffer.wrap(ExplorerTiles.baseTile(level, ti, tj)).order(ByteOrder.LITTLE_ENDIAN);
            int oWater = S * S * 4 + T * T * 2, oTemp = oWater + T * T, oAmp = oTemp + T * T * 2, oPre = oAmp + T * T * 2;
            for (int r = 0; r < T; r++) {
                long gr = (long) ti * T + r - p.gi0;
                if (gr < 0 || gr >= p.ny || p.cos[(int) gr] <= 0) continue;
                for (int c = 0; c < T; c++) {
                    long gc = (long) tj * T + c - p.gj0;
                    if (gc < 0 || gc >= p.nx) continue;
                    float cov = p.cov[(int) gr * p.nx + (int) gc];
                    if (cov <= 0) continue;
                    int o = r * T + c;
                    acc.add((p.gj0 + gc + 0.5) * p.cs, (p.gi0 + gr + 0.5) * p.cs, cov, p.cos[(int) gr], cov >= p.th,
                            b.getFloat(((r + PAD) * S + c + PAD) * 4), b.getShort(oTemp + o * 2) / 100f, b.getShort(oAmp + o * 2) / 100f,
                            b.getChar(oPre + o * 2), b.get(oWater + o), share);
                }
            }
        }
        return acc;
    }

    private static Acc coarseSums(Plan p, int scale) throws Exception {
        final int C = ExplorerTiles.C, n = C * C * 4;
        Acc acc = new Acc();
        for (long[] t : p.tiles) {
            int ti = (int) t[0], tj = (int) t[1];
            ByteBuffer b = ByteBuffer.wrap(ExplorerTiles.climateTile(ti, tj)).order(ByteOrder.LITTLE_ENDIAN);
            for (int r = 0; r < C; r++) {
                long gr = (long) ti * C + r - p.gi0;
                if (gr < 0 || gr >= p.ny || p.cos[(int) gr] <= 0) continue;
                for (int c = 0; c < C; c++) {
                    long gc = (long) tj * C + c - p.gj0;
                    if (gc < 0 || gc >= p.nx) continue;
                    float cov = p.cov[(int) gr * p.nx + (int) gc];
                    if (cov <= 0) continue;
                    int o = (r * C + c) * 4;
                    acc.add((p.gj0 + gc + 0.5) * p.cs, (p.gi0 + gr + 0.5) * p.cs, cov, p.cos[(int) gr], cov >= p.th,
                            b.getFloat(o), b.getFloat(n + o), b.getFloat(5 * n + o), b.getFloat(3 * n + o), 0, 0);
                }
            }
        }
        return acc;
    }

    /** From the planet's own grid (elevation, yearly temperature and its spread, rainfall): x wraps round the planet. */
    private static Acc planetSums(Plan p) throws Exception {
        short[][] g = ExplorerPlanet.channels();
        if (g == null) return null;
        final int GW = ExplorerPlanet.GW, GH = ExplorerPlanet.GH;
        long colShift = GW / 2, rowShift = GH / 2;   // grid column 0 is longitude -180, row 0 the north pole
        Acc acc = new Acc();
        for (int r = 0; r < p.ny; r++) {
            long row = p.gi0 + r + rowShift;
            if (row < 0 || row >= GH || p.cos[r] <= 0) continue;
            for (int c = 0; c < p.nx; c++) {
                float cov = p.cov[r * p.nx + c];
                if (cov <= 0) continue;
                int o = (int) row * GW + (int) Math.floorMod(p.gj0 + c + colShift, (long) GW);
                float t = g[1][o] / 100f;
                acc.add((p.gj0 + c + 0.5) * p.cs, (p.gi0 + r + 0.5) * p.cs, cov, p.cos[r], cov >= p.th,
                        g[0][o], t, 1.414f * g[2][o] / 100f, g[3][o], 0, 0);
            }
        }
        return acc;
    }

    // =========================================================================
    // Geometry: perimeter, length, width, extents
    // =========================================================================

    private static double[] vec(double x, double z) {
        double lon = Math.toRadians(360.0 * x / WorldPlanet.periodBlocks());
        double lat = Math.toRadians(WorldPlanet.latitudeDeg(z));
        return new double[]{Math.cos(lat) * Math.cos(lon), Math.cos(lat) * Math.sin(lon), Math.sin(lat)};
    }

    /** Block position of a unit vector, on the copy of the planet nearest to block x {@code near}. */
    private static List<Long> blockOf(double[] v, double near) {
        double per = WorldPlanet.periodBlocks();
        double x = Math.toDegrees(Math.atan2(v[1], v[0])) / 360.0 * per;
        x += Math.round((near - x) / per) * per;
        return List.of(Math.round(x), Math.round(WorldPlanet.blockZOf(Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, v[2])))))));
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double[] unit(double[] a) {
        double l = Math.sqrt(dot(a, a));
        return l < 1e-15 ? null : new double[]{a[0] / l, a[1] / l, a[2] / l};
    }

    private static double[] mix(double[] a, double ca, double[] b, double cb) {
        return new double[]{a[0] * ca + b[0] * cb, a[1] * ca + b[1] * cb, a[2] * ca + b[2] * cb};
    }

    /** Convex hull (monotone chain) of the edge end points, as indices into (px, pz). */
    private static int[] hull(double[] px, double[] pz, int n) {
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> px[a] != px[b] ? Double.compare(px[a], px[b]) : Double.compare(pz[a], pz[b]));
        int[] h = new int[2 * n + 2];
        int k = 0;
        for (int pass = 0; pass < 2; pass++) {
            int base = k;
            for (int q = 0; q < n; q++) {
                int i = idx[pass == 0 ? q : n - 1 - q];
                while (k - base >= 2) {
                    int a = h[k - 2], b = h[k - 1];
                    if ((px[b] - px[a]) * (pz[i] - pz[a]) - (pz[b] - pz[a]) * (px[i] - px[a]) > 0) break;
                    k--;
                }
                h[k++] = i;
            }
            k--;
        }
        return Arrays.copyOf(h, Math.max(1, k));
    }

    private static void geometry(Shape s, double mpb, boolean planet, Map<String, Object> out) {
        double pole = planet ? WorldPlanet.poleBlocks() : 0;
        double radius = planet ? WorldPlanet.periodMetres() / (2 * Math.PI) : 0;

        // perimeter: every boundary edge at its true ground length
        double per = 0;
        for (int e = 0; e < s.n; e++) {
            double dx = s.x1[e] - s.x0[e], dz = s.z1[e] - s.z0[e];
            if (!planet) { per += Math.hypot(dx, dz) * mpb; continue; }
            int steps = (int) Math.max(1, Math.min(64, Math.ceil(Math.abs(dz) / (pole / 90.0))));
            for (int k = 0; k < steps; k++) {
                double zm = s.z0[e] + dz * (k + 0.5) / steps;
                per += Math.hypot(dx / steps * WorldPlanet.areaWeight(WorldPlanet.latitudeDeg(zm)), dz / steps) * mpb;
            }
        }
        out.put("perimeter_m", per);

        // candidate points: all end points of a small frontier, the convex hull of a large one
        int n = s.n * 2;
        double[] px = new double[n], pz = new double[n];
        for (int e = 0; e < s.n; e++) { px[2 * e] = s.x0[e]; pz[2 * e] = s.z0[e]; px[2 * e + 1] = s.x1[e]; pz[2 * e + 1] = s.z1[e]; }
        int[] cand;
        if (n <= 2400) {
            cand = new int[n];
            for (int i = 0; i < n; i++) cand[i] = i;
        } else {
            cand = hull(px, pz, n);
            if (cand.length > 2400) {
                int step = (cand.length + 2399) / 2400;
                int[] c2 = new int[(cand.length + step - 1) / step];
                for (int i = 0; i < c2.length; i++) c2[i] = cand[i * step];
                cand = c2;
            }
        }
        int m = cand.length;
        Map<String, Object> len = new LinkedHashMap<>(), wid = new LinkedHashMap<>();
        double mid = (s.minX + s.maxX) / 2;
        if (!planet) {
            int ia = 0, ib = 0;
            double best = -1;
            for (int i = 0; i < m; i++)
                for (int j = i + 1; j < m; j++) {
                    double d = Math.hypot(px[cand[i]] - px[cand[j]], pz[cand[i]] - pz[cand[j]]);
                    if (d > best) { best = d; ia = cand[i]; ib = cand[j]; }
                }
            double ax = px[ia], az = pz[ia], ux = (px[ib] - ax) / best, uz = (pz[ib] - az) / best;
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE, tlo = 0, thi = 0;
            for (int i = 0; i < n; i++) {
                double rx = px[i] - ax, rz = pz[i] - az, o = -rx * uz + rz * ux, t = rx * ux + rz * uz;
                if (o < lo) { lo = o; tlo = t; }
                if (o > hi) { hi = o; thi = t; }
            }
            double tm = Math.max(0, Math.min(best, (tlo + thi) / 2)), bx = ax + ux * tm, bz = az + uz * tm;
            len.put("m", best * mpb);
            len.put("bearing", (Math.toDegrees(Math.atan2(ux, -uz)) + 360) % 360);
            len.put("line", List.of(List.of(Math.round(ax), Math.round(az)), List.of(Math.round(px[ib]), Math.round(pz[ib]))));
            wid.put("m", (hi - lo) * mpb);
            wid.put("line", List.of(List.of(Math.round(bx - uz * lo), Math.round(bz + ux * lo)), List.of(Math.round(bx - uz * hi), Math.round(bz + ux * hi))));
            out.put("ns_m", (s.maxZ - s.minZ) * mpb);
            out.put("ew_m", (s.maxX - s.minX) * mpb);
        } else {
            double[][] v = new double[m][];
            for (int i = 0; i < m; i++) v[i] = vec(px[cand[i]], pz[cand[i]]);
            int ia = 0, ib = 0;
            double best = 2;
            for (int i = 0; i < m; i++)
                for (int j = i + 1; j < m; j++) {
                    double d = dot(v[i], v[j]);
                    if (d < best) { best = d; ia = i; ib = j; }
                }
            double[] a = v[ia], b = v[ib];
            double ang = Math.acos(Math.max(-1, Math.min(1, best)));
            double[] nrm = unit(cross(a, b));
            if (nrm == null) nrm = unit(cross(a, new double[]{0, 0, 1}));
            if (nrm == null) nrm = new double[]{1, 0, 0};
            double[] along = cross(nrm, a);   // unit, perpendicular to a in the plane of the great circle
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE, tlo = 0, thi = 0;
            for (int i = 0; i < n; i++) {
                double[] q = vec(px[i], pz[i]);
                double o = Math.asin(Math.max(-1, Math.min(1, dot(q, nrm)))), t = Math.atan2(dot(q, along), dot(q, a));
                if (o < lo) { lo = o; tlo = t; }
                if (o > hi) { hi = o; thi = t; }
            }
            double tm = Math.max(0, Math.min(ang, (tlo + thi) / 2));
            double[] base = mix(a, Math.cos(tm), along, Math.sin(tm));
            List<List<Long>> lline = new ArrayList<>(), wline = new ArrayList<>();
            double near = px[cand[ia]];
            for (int k = 0; k <= 32; k++) {
                double t = ang * k / 32;
                List<Long> q = blockOf(mix(a, Math.cos(t), along, Math.sin(t)), near);
                near = q.get(0);
                lline.add(q);
            }
            near = mid;
            for (int k = 0; k <= 32; k++) {
                double o = lo + (hi - lo) * k / 32;
                List<Long> q = blockOf(mix(base, Math.cos(o), nrm, Math.sin(o)), near);
                near = q.get(0);
                wline.add(q);
            }
            // initial bearing from a towards b
            double[] north = unit(mix(new double[]{0, 0, 1}, 1, a, -a[2]));
            double bearing = 0;
            if (north != null) {
                double[] east = cross(north, a);
                bearing = (Math.toDegrees(Math.atan2(dot(along, east), dot(along, north))) + 360) % 360;
            }
            len.put("m", ang * radius);
            len.put("bearing", bearing);
            len.put("line", lline);
            wid.put("m", (hi - lo) * radius);
            wid.put("line", wline);
            double zn = Math.max(-pole, Math.min(pole, s.minZ)), zs = Math.max(-pole, Math.min(pole, s.maxZ));
            out.put("ns_m", (zs - zn) * mpb);
            // east-west: the widest row of the frontier at its own latitude
            int rows = s.n > 20000 ? 48 : 192;
            double ew = 0;
            for (int r = 0; r < rows; r++) {
                double z = s.minZ + (s.maxZ - s.minZ) * (r + 0.5) / rows, x0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE;
                for (int e = 0; e < s.n; e++) {
                    double za = s.z0[e], zb = s.z1[e];
                    if (za == zb || z < Math.min(za, zb) || z >= Math.max(za, zb)) continue;
                    double x = s.x0[e] + (s.x1[e] - s.x0[e]) * (z - za) / (zb - za);
                    x0 = Math.min(x0, x); x1 = Math.max(x1, x);
                }
                if (x1 > x0) ew = Math.max(ew, Math.min(x1 - x0, WorldPlanet.periodBlocks()) * WorldPlanet.areaWeight(WorldPlanet.latitudeDeg(z)) * mpb);
            }
            out.put("ew_m", ew);
            out.put("lat_north", WorldPlanet.latitudeDeg(zn));
            out.put("lat_south", WorldPlanet.latitudeDeg(zs));
        }
        out.put("length", len);
        out.put("width", wid);
        out.put("bbox", List.of(Math.round(s.minX), Math.round(s.minZ), Math.round(s.maxX), Math.round(s.maxZ)));
        out.put("centre", List.of(Math.round(mid), Math.round((s.minZ + s.maxZ) / 2)));
    }

    // =========================================================================
    // Longest river (coarse drainage network)
    // =========================================================================

    /** Coarse cells one river answer may read. */
    private static final int RIVER_MAX_CELLS = 40_000;
    /** Cells followed out of the frontier to a river's mouth or source. */
    private static final int RIVER_MAX_OUTSIDE = 4_000;

    /**
     * The longest river inside the frontier on the drainage network (cells of 256 native pixels): the longest
     * chain of river cells inside it, each flowing to the next. Its length inside, its whole length (up its largest
     * branch to the source and down to its mouth), the mouth, and the main stem and its tributaries inside the
     * frontier as block-coordinate lines (x continuous across a planet's seam).
     */
    static Map<String, Object> river(JsonObject req) throws Exception {
        Shape s = parse(req);
        String key = ExplorerTiles.worldKey() + ":" + s.hash + ":river";
        int opened = WorldCaches.number();
        synchronized (CACHE) {
            Map<String, Object> hit = CACHE.get(key);
            if (hit != null) return hit;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        int scale = WorldScaleManager.getCurrentScale();
        double cs = (double) HydroNetwork.CELL * scale;
        double cellKm = HydroNetwork.CELL * WorldPipelineModelConfig.nativeResolution() / 1000.0;
        out.put("cell_km", cellKm);
        if (!WorldRivers.enabled()) { out.put("status", "no_rivers"); return out; }
        Plan p = plan(s, cs, 0, 0, 0, (a, b) -> true);
        if (p == null) { out.put("status", "too_small"); return out; }
        if ((long) p.nx * p.ny > RIVER_MAX_CELLS) { out.put("status", "too_large"); return out; }
        float maxCov = 0;
        for (float v : p.cov) maxCov = Math.max(maxCov, v);
        final float inTh = Math.min(0.5f, maxCov);
        final boolean planet = WorldPlanet.active();
        final int nx = p.nx, ny = p.ny;
        final long gi0 = p.gi0, gj0 = p.gj0;
        Map<String, Object> res = LocalTerrainProvider.withHydro(net -> {
            Map<String, Object> o = new LinkedHashMap<>();
            if (net == null) { o.put("status", "no_rivers"); return o; }
            java.util.function.BiFunction<Long, Long, HydroNetwork.Cell> at = (ci, cj) -> net.cell((int) (long) ci,
                    planet ? WorldPlanet.wrap((int) (long) cj, WorldPlanet.PERIOD_CELLS) : (int) (long) cj);
            int n = nx * ny;
            HydroNetwork.Cell[] cell = new HydroNetwork.Cell[n];
            boolean[] in = new boolean[n];
            for (int r = 0; r < ny; r++)
                for (int c = 0; c < nx; c++) {
                    int k = r * nx + c;
                    if (p.cov[k] < inTh || p.cos[r] <= 0) continue;
                    HydroNetwork.Cell h = at.apply(gi0 + r, gj0 + c);
                    if (h.isRiver() && !h.is(HydroNetwork.SEA)) { cell[k] = h; in[k] = true; }
                }
            // receiver index inside the grid (-1 when it leaves the frontier or the river ends)
            int[] rec = new int[n];
            double[] step = new double[n];
            int[] donors = new int[n];
            for (int k = 0; k < n; k++) {
                rec[k] = -1;
                if (!in[k] || cell[k].dir() < 0) continue;
                int r = k / nx, c = k % nx, r2 = r + HydroNetwork.DI[cell[k].dir()], c2 = c + HydroNetwork.DJ[cell[k].dir()];
                double dx = HydroNetwork.DJ[cell[k].dir()] * cellKm * p.cos[r], dz = HydroNetwork.DI[cell[k].dir()] * cellKm;
                step[k] = Math.hypot(dx, dz);
                if (r2 < 0 || r2 >= ny || c2 < 0 || c2 >= nx || !in[r2 * nx + c2]) continue;
                rec[k] = r2 * nx + c2;
                donors[rec[k]]++;
            }
            // longest chain upstream of each cell (km inside), in topological order from the sources
            double[] up = new double[n];
            int[] best = new int[n];
            Arrays.fill(best, -1);
            int[] left = donors.clone();
            int[] queue = new int[n];
            int qh = 0, qt = 0;
            for (int k = 0; k < n; k++) if (in[k] && left[k] == 0) queue[qt++] = k;
            while (qh < qt) {
                int k = queue[qh++], d = rec[k];
                if (d < 0) continue;
                double v = up[k] + step[k];
                if (best[d] < 0 || v > up[d] || (v == up[d] && cell[k].discharge() > cell[best[d]].discharge())) { up[d] = v; best[d] = k; }
                if (--left[d] == 0) queue[qt++] = d;
            }
            int end = -1;
            for (int k = 0; k < n; k++) if (in[k] && (end < 0 || up[k] > up[end])) end = k;
            if (end < 0 || up[end] <= 0) { o.put("status", "none"); return o; }
            // the main stem inside: from the end up the longest chain
            List<Integer> stem = new ArrayList<>();
            boolean[] onStem = new boolean[n];
            for (int k = end; k >= 0; k = best[k]) { stem.add(k); onStem[k] = true; }
            java.util.Collections.reverse(stem);
            double inside = up[end] + 0;
            // the part past the frontier's edge: down to the mouth, and up the largest branch to the source
            HydroNetwork.Cell h = cell[end];
            double down = 0;
            String mouthKind = "edge";
            HydroNetwork.Cell mouth = h;
            for (int i = 0; i < RIVER_MAX_OUTSIDE; i++) {
                if (h.dir() < 0) { mouthKind = h.is(HydroNetwork.ENDORHEIC) || h.is(HydroNetwork.LAKE) ? "basin" : "sea"; mouth = h; break; }
                double lat = planet ? WorldPlanet.areaWeight(WorldPlanet.latitudeDeg((h.ci() + 0.5) * cs)) : 1.0;
                down += Math.hypot(HydroNetwork.DJ[h.dir()] * cellKm * lat, HydroNetwork.DI[h.dir()] * cellKm);
                HydroNetwork.Cell nxt = net.cell(h.ci() + HydroNetwork.DI[h.dir()], planet
                        ? WorldPlanet.wrap(h.cj() + HydroNetwork.DJ[h.dir()], WorldPlanet.PERIOD_CELLS) : h.cj() + HydroNetwork.DJ[h.dir()]);
                mouth = nxt;
                if (nxt.is(HydroNetwork.SEA)) { mouthKind = "sea"; break; }
                if (nxt.is(HydroNetwork.LAKE) && !nxt.isRiver()) { mouthKind = "lake"; break; }
                h = nxt;
            }
            double upKm = 0;
            int top = stem.get(0);
            HydroNetwork.Cell src = cell[top];
            for (int i = 0; i < RIVER_MAX_OUTSIDE; i++) {
                HydroNetwork.Cell bestD = null;
                for (int d = 0; d < 8; d++) {
                    int ci = src.ci() - HydroNetwork.DI[d], cj = src.cj() - HydroNetwork.DJ[d];
                    int r = (int) (ci - gi0), c = (int) (cj - gj0);
                    // only branches outside the frontier: those inside were already weighed
                    if (r >= 0 && r < ny && c >= 0 && c < nx && in[r * nx + c]) continue;
                    HydroNetwork.Cell dc = at.apply((long) ci, (long) cj);
                    if (dc.isRiver() && dc.dir() == d && (bestD == null || dc.discharge() > bestD.discharge())) bestD = dc;
                }
                if (bestD == null) break;
                double lat = planet ? WorldPlanet.areaWeight(WorldPlanet.latitudeDeg((bestD.ci() + 0.5) * cs)) : 1.0;
                upKm += Math.hypot(HydroNetwork.DJ[bestD.dir()] * cellKm * lat, HydroNetwork.DI[bestD.dir()] * cellKm);
                src = bestD;
            }
            // tributaries inside: river cells draining to the stem, above a share of its discharge
            float minQ = Math.max(HydroNetwork.riverMinQ(), 0.01f * cell[end].discharge());
            byte[] joins = new byte[n];   // 0 unknown, 1 reaches the stem, 2 does not
            List<List<Long>> tribs = new ArrayList<>();
            for (int k = 0; k < n; k++) {
                if (!in[k] || onStem[k] || cell[k].discharge() < minQ) continue;
                int j = k;
                List<Integer> path = new ArrayList<>();
                while (j >= 0 && !onStem[j] && joins[j] == 0) { path.add(j); joins[j] = 3; j = rec[j]; }
                byte v = (j >= 0 && (onStem[j] || joins[j] == 1)) ? (byte) 1 : (byte) 2;
                for (int q : path) joins[q] = v;
                if (joins[k] == 1 && rec[k] >= 0) {
                    int r = k / nx, c = k % nx, r2 = rec[k] / nx, c2 = rec[k] % nx;
                    tribs.add(List.of(Math.round((gj0 + c + 0.5) * cs), Math.round((gi0 + r + 0.5) * cs),
                            Math.round((gj0 + c2 + 0.5) * cs), Math.round((gi0 + r2 + 0.5) * cs)));
                }
            }
            List<List<Long>> line = new ArrayList<>();
            for (int k : stem) line.add(List.of(Math.round((gj0 + k % nx + 0.5) * cs), Math.round((gi0 + k / nx + 0.5) * cs)));
            int last = stem.get(stem.size() - 1);
            if (rec[last] < 0 && cell[last].dir() >= 0) {   // run the line on to the frontier's edge
                line.add(List.of(Math.round((gj0 + last % nx + HydroNetwork.DJ[cell[last].dir()] + 0.5) * cs),
                        Math.round((gi0 + last / nx + HydroNetwork.DI[cell[last].dir()] + 0.5) * cs)));
            }
            o.put("status", "ok");
            o.put("inside_km", r1(inside));
            o.put("total_km", r1(inside + down + upKm));
            o.put("complete", down + upKm < RIVER_MAX_OUTSIDE * cellKm);
            o.put("mouth", mouthKind);
            long mx = Math.round((mouth.cj() + 0.5) * cs), mz = Math.round((mouth.ci() + 0.5) * cs);
            if (planet) {   // the copy of the mouth nearest the river's end inside
                long per = WorldPlanet.periodBlocks(), ex = line.get(line.size() - 1).get(0);
                mx += Math.round((ex - mx) / (double) per) * per;
            }
            o.put("mouth_at", List.of(mx, mz));
            o.put("discharge", Math.round(cell[end].discharge()));
            o.put("line", line);
            o.put("tributaries", tribs);
            o.put("tributary_min_q", Math.round(minQ));
            return o;
        });
        out.putAll(res);
        synchronized (CACHE) {
            if (opened == WorldCaches.number()) CACHE.put(key, out);
        }
        return out;
    }
}
