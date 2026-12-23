package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import net.minecraft.core.Direction;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Routes the roads of {@link RoadNetwork} over the finished ground, one terrain tile at a time, so a chunk only ever
 * reads the tile it stands in (which its own generation has made already): the rough line of a link fixes where the
 * road crosses each tile edge, and inside the tile a least-cost path joins those points.
 *
 * <p><b>Cost.</b> Distance, plus a steep price per block of climb between neighbouring columns (2+ blocks is almost
 * forbidden, so hills are taken along the contours and in zig-zags), plus side slope (roads keep to valley floors and
 * flats), plus 10 per column of river or lake (rivers are crossed where they are narrow) and 150 per column of sea. In a
 * settlement's own area the last stretch runs from the road's point on the farmland edge to the nearest street exit of
 * the planned village, around its plots and farmsteads.
 *
 * <p><b>Grading.</b> The walking level follows a running mean of the ground along the path, at most 2 blocks above or
 * below it (light cuts and embankments), at most 1 block between neighbouring path columns, and on a bridge deck just
 * above the water over rivers (never filling the channel). Tile edges are pinned to the ground so neighbouring tiles
 * join.
 */
public final class RoadRouter {
    static final byte F_WATER = 1, F_EDGE = 2, F_RAIL = 4, F_POST = 8, F_CENTRE = 16, F_OCEAN = 32;
    static final short NO_WATER = Short.MIN_VALUE;

    private RoadRouter() {
    }

    // ================================================================================================ data

    /** Ground of one terrain tile: walking level, water surface (first air above the water) and flags. */
    static final class Ground {
        final int x0, z0, T;
        final short[] g, wy, biome;
        final boolean[] ocean;
        final byte[] rough;
        /** The world it is of ({@link WorldCaches#number}). */
        int world = WorldCaches.number();

        Ground(int x0, int z0, int T) {
            this.x0 = x0;
            this.z0 = z0;
            this.T = T;
            int n = T * T;
            g = new short[n];
            wy = new short[n];
            biome = new short[n];
            ocean = new boolean[n];
            rough = new byte[n];
        }

        boolean in(int x, int z) {
            return x >= x0 && z >= z0 && x < x0 + T && z < z0 + T;
        }

        int i(int x, int z) {
            return (z - z0) * T + (x - x0);
        }

        boolean wet(int i) {
            return wy[i] != NO_WATER;
        }
    }

    /** The part of one road in one tile: centreline and painted columns, in world (caller frame) coordinates. */
    static final class Leg {
        final RoadNetwork.Link link;
        final int cls, width;
        final boolean paved, inner;
        final long order;
        final int[] cx, cz, cy;
        final int[] px, pz, py;
        final byte[] pf;
        /** Coarse arc length (blocks from Pa) at the first centreline cell and per centreline cell. */
        final double arc0, arcStep;

        Leg(RoadNetwork.Link link, int cls, int width, boolean paved, boolean inner, long order, int[] cx, int[] cz,
            int[] cy, int[] px, int[] pz, int[] py, byte[] pf, double arc0, double arcStep) {
            this.link = link;
            this.cls = cls;
            this.width = width;
            this.paved = paved;
            this.inner = inner;
            this.order = order;
            this.cx = cx;
            this.cz = cz;
            this.cy = cy;
            this.px = px;
            this.pz = pz;
            this.py = py;
            this.pf = pf;
            this.arc0 = arc0;
            this.arcStep = arcStep;
        }
    }

    /** Small roadside things: milestones, wayside crosses, signposts. */
    enum RPropKind { MILESTONE, CROSS, SIGNPOST }

    record RProp(RPropKind kind, int x, int z, int dir) {
    }

    /** Roads, props and roadside buildings of one tile (outer legs), or of one settlement's area in one tile. */
    static final class Part {
        final List<Leg> legs = new ArrayList<>();
        final List<RProp> props = new ArrayList<>();
        final List<BuildingSite> sites = new ArrayList<>();
        private java.util.HashSet<Long> set = new java.util.HashSet<>();

        /** Indexes the painted columns of the legs (call once the legs are final). */
        void index() {
            java.util.HashSet<Long> s = new java.util.HashSet<>();
            for (Leg l : legs) for (int j = 0; j < l.px.length; j++) s.add(((long) l.px[j] << 32) ^ (l.pz[j] & 0xffffffffL));
            set = s;
        }

        boolean has(int x, int z) {
            return set.contains(((long) x << 32) ^ (z & 0xffffffffL));
        }
    }

    private static final ConcurrentHashMap<Long, Ground> GROUND = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, Part> TILES = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, Part> INNER = WorldCaches.kept(new ConcurrentHashMap<>());
    /** Per tile: bit 0 road column, bit 1 within 2 columns of one (for the tree veto). */
    private static final ConcurrentHashMap<Long, byte[]> MASK = WorldCaches.kept(new ConcurrentHashMap<>());

    static void clear() {
        GROUND.clear();
        TILES.clear();
        INNER.clear();
        MASK.clear();
    }

    static int T() {
        return TerrainDiffusionConfig.tileSize();
    }

    static long tileKey(int tx, int tz) {
        return ((long) tx << 32) ^ (tz & 0xffffffffL);
    }

    // ================================================================================================ ground

    static Ground ground(int tx, int tz) {
        long k = tileKey(tx, tz);
        Ground g = GROUND.get(k);
        if (g != null) return g;
        int T = T(), world = WorldCaches.number();
        LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(tz, tx, tz + T, tx + T);
        g = new Ground(tx, tz, T);
        g.world = world;
        int sea = HeightConverter.seaLevel();
        for (int lz = 0; lz < T; lz++)
            for (int lx = 0; lx < T; lx++) {
                int ax = Math.min(d.width - 1, lx), az = Math.min(d.height - 1, lz);
                int i = lz * T + lx;
                int h = HeightConverter.convertToMinecraftHeight(d.heightmap[az][ax]);
                g.g[i] = (short) h;
                g.biome[i] = d.biomeIds[az][ax];
                short wv = d.water != null ? d.water[az][ax] : LocalTerrainProvider.HeightmapData.NO_WATER;
                g.wy[i] = NO_WATER;
                if (wv != LocalTerrainProvider.HeightmapData.NO_WATER) {
                    int w = HeightConverter.convertToMinecraftHeight(wv);
                    if (w > h) g.wy[i] = (short) w;
                } else if (h < sea) {
                    g.wy[i] = (short) sea;
                    g.ocean[i] = true;
                }
            }
        for (int lz = 0; lz < T; lz++)
            for (int lx = 0; lx < T; lx++) {
                int i = lz * T + lx, h = g.g[i], r = 0;
                if (lx > 0) r = Math.max(r, Math.abs(h - g.g[i - 1]));
                if (lx < T - 1) r = Math.max(r, Math.abs(h - g.g[i + 1]));
                if (lz > 0) r = Math.max(r, Math.abs(h - g.g[i - T]));
                if (lz < T - 1) r = Math.max(r, Math.abs(h - g.g[i + T]));
                g.rough[i] = (byte) Math.min(100, r);
            }
        if (GROUND.size() > 12) GROUND.clear();
        WorldCaches.put(GROUND, k, g, world);
        return g;
    }

    // ================================================================================================ tile runs

    /** Where a polyline crosses tile (tx, tz): entry and exit columns and coarse arc lengths of each pass. */
    record Run(int ex, int ez, int xx, int xz, double arcIn, double arcOut, boolean startEnd, boolean endEnd, int idx) {
    }

    static List<Run> runs(double[] xs, double[] zs, int shift, int tx, int tz, int T) {
        List<Run> out = new ArrayList<>();
        boolean inside = false;
        int ex = 0, ez = 0, lx = 0, lz = 0;
        double arcIn = 0, arc = 0, lastArc = 0;
        boolean startEnd = false;
        int idx = 0;
        for (int i = 0; i + 1 < xs.length; i++) {
            double ax = xs[i] + shift, az = zs[i], bx = xs[i + 1] + shift, bz = zs[i + 1];
            double sl = Math.hypot(bx - ax, bz - az);
            boolean touch = Math.max(ax, bx) >= tx - 1 && Math.min(ax, bx) <= tx + T + 1 && Math.max(az, bz) >= tz - 1 && Math.min(az, bz) <= tz + T + 1;
            if (!touch && !inside) {
                arc += sl;
                continue;
            }
            int n = Math.max(1, (int) Math.ceil(sl / 0.5));
            for (int k = 0; k <= n; k++) {
                if (k == n && i + 2 < xs.length) break;   // shared with the next segment
                double t = (double) k / n;
                int x = (int) Math.floor(ax + t * (bx - ax)), z = (int) Math.floor(az + t * (bz - az));
                double a = arc + t * sl;
                boolean in = x >= tx && z >= tz && x < tx + T && z < tz + T;
                if (in && !inside) {
                    inside = true;
                    ex = x;
                    ez = z;
                    arcIn = a;
                    startEnd = i == 0 && k == 0;
                } else if (!in && inside) {
                    inside = false;
                    out.add(new Run(ex, ez, lx, lz, arcIn, lastArc, startEnd, false, idx++));
                }
                if (in) {
                    lx = x;
                    lz = z;
                    lastArc = a;
                }
            }
            arc += sl;
        }
        if (inside) out.add(new Run(ex, ez, lx, lz, arcIn, lastArc, startEnd, true, idx));
        return out;
    }

    // ================================================================================================ A*

    /** Extra cost of a column (world coordinates); +infinity forbids it. */
    interface Extra {
        float at(int x, int z);
    }

    /** Least-cost 8-connected path inside the tile from s to t (tile indices), or null. */
    static int[] astar(Ground G, int s, int t, Extra extra) {
        int T = G.T, n = T * T;
        float[] cost = new float[n];
        Arrays.fill(cost, Float.POSITIVE_INFINITY);
        int[] prev = new int[n];
        boolean[] done = new boolean[n];
        int tx = t % T, tz = t / T;
        // binary heap of (f, idx)
        float[] hf = new float[n * 2 + 16];
        int[] hi = new int[n * 2 + 16];
        int hs = 0;
        cost[s] = 0;
        prev[s] = -1;
        hf[0] = (float) Math.hypot(s % T - tx, s / T - tz);
        hi[0] = s;
        hs = 1;
        int sx = s % T, sz = s / T;
        while (hs > 0) {
            int cur = hi[0];
            // pop
            hs--;
            if (hs > 0) {
                float lf = hf[hs];
                int li = hi[hs];
                int p = 0;
                while (true) {
                    int c = 2 * p + 1;
                    if (c >= hs) break;
                    if (c + 1 < hs && hf[c + 1] < hf[c]) c++;
                    if (hf[c] >= lf) break;
                    hf[p] = hf[c];
                    hi[p] = hi[c];
                    p = c;
                }
                hf[p] = lf;
                hi[p] = li;
            }
            if (done[cur]) continue;
            done[cur] = true;
            if (cur == t) break;
            int cx = cur % T, cz = cur / T;
            int ch = G.wet(cur) ? G.wy[cur] + 1 : G.g[cur];
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = cx + dx, nz = cz + dz;
                    if (nx < 0 || nz < 0 || nx >= T || nz >= T) continue;
                    int ni = nz * T + nx;
                    if (done[ni]) continue;
                    boolean diag = dx != 0 && dz != 0;
                    float base = diag ? 1.4142f : 1f;
                    float c;
                    if (G.wet(ni)) {
                        c = base * (G.ocean[ni] ? 150f : 10f);
                    } else {
                        int dh = Math.abs(G.g[ni] - ch);
                        c = base + 4f * dh + (dh >= 2 ? 40f * (dh - 1) * (dh - 1) : 0f);
                        int r = G.rough[ni];
                        if (r > 1) c += 0.8f * (r - 1) * base;
                        if (diag && dh > 0) c += 2f;   // climbs straight, not across corners
                    }
                    // keep off the tile edges except near the ends (the next tile starts at the end point)
                    if ((nx < 2 || nz < 2 || nx >= T - 2 || nz >= T - 2)
                            && Math.abs(nx - sx) + Math.abs(nz - sz) > 4 && Math.abs(nx - tx) + Math.abs(nz - tz) > 4) c += 3f;
                    if (extra != null) {
                        float e = extra.at(G.x0 + nx, G.z0 + nz);
                        if (e == Float.POSITIVE_INFINITY) continue;
                        c += e;
                    }
                    float nc = cost[cur] + c;
                    if (nc >= cost[ni]) continue;
                    cost[ni] = nc;
                    prev[ni] = cur;
                    float f = nc + (float) Math.hypot(nx - tx, nz - tz);
                    // push
                    if (hs >= hf.length) {
                        hf = Arrays.copyOf(hf, hf.length * 2);
                        hi = Arrays.copyOf(hi, hi.length * 2);
                    }
                    int p = hs++;
                    while (p > 0) {
                        int q = (p - 1) / 2;
                        if (hf[q] <= f) break;
                        hf[p] = hf[q];
                        hi[p] = hi[q];
                        p = q;
                    }
                    hf[p] = f;
                    hi[p] = ni;
                }
        }
        if (!done[t]) return null;
        int len = 0;
        for (int c = t; c != -1; c = prev[c]) len++;
        int[] path = new int[len];
        for (int c = t, k = len - 1; c != -1; c = prev[c]) path[k--] = c;
        return path;
    }

    // ================================================================================================ legs

    /** Grades a path (tile indices) and paints it to its width; null if it would cross too much open water. */
    static Leg makeLeg(Ground G, int[] path, RoadNetwork.Link link, int cls, int width, boolean paved, boolean inner,
                       long order, int pinStart, int pinEnd, double arc0, double arc1, Extra clip) {
        int n = path.length, T = G.T;
        // long water crossings (lakes, the sea): no road here
        int run = 0;
        for (int c : path) {
            if (G.wet(c)) {
                if (G.ocean[c] && ++run > 12 || !G.ocean[c] && ++run > 40) return null;
            } else run = 0;
        }
        int[] h = new int[n];
        boolean[] pin = new boolean[n];
        for (int i = 0; i < n; i++) {
            int c = path[i];
            if (G.wet(c)) {
                h[i] = G.wy[c] + 1;
                pin[i] = true;
            } else h[i] = G.g[c];
        }
        int[] y = new int[n];
        for (int i = 0; i < n; i++) {
            if (pin[i]) {
                y[i] = h[i];
                continue;
            }
            double sum = 0;
            int cnt = 0;
            for (int k = Math.max(0, i - 4); k <= Math.min(n - 1, i + 4); k++) {
                if (pin[k]) continue;
                sum += h[k];
                cnt++;
            }
            int m = (int) Math.round(sum / cnt);
            y[i] = Math.max(h[i] - 2, Math.min(h[i] + 2, m));
        }
        if (pinStart != Integer.MIN_VALUE) y[0] = pinStart;
        else y[0] = h[0];
        if (pinEnd != Integer.MIN_VALUE) y[n - 1] = pinEnd;
        else y[n - 1] = h[n - 1];
        pin[0] = true;
        pin[n - 1] = true;
        for (int pass = 0; pass < 4; pass++) {
            for (int i = 1; i < n; i++)
                if (!pin[i]) y[i] = Math.max(y[i - 1] - 1, Math.min(y[i - 1] + 1, y[i]));
            for (int i = n - 2; i >= 0; i--)
                if (!pin[i]) y[i] = Math.max(y[i + 1] - 1, Math.min(y[i + 1] + 1, y[i]));
        }
        int[] cx = new int[n], cz = new int[n];
        for (int i = 0; i < n; i++) {
            cx[i] = G.x0 + path[i] % T;
            cz[i] = G.z0 + path[i] / T;
        }
        // paint: every column within (width-1)/2 + 0.3 of a centreline column takes its nearest centre's level
        double r = (width - 1) / 2.0 + 0.3;
        int ri = (int) Math.ceil(r);
        java.util.HashMap<Long, int[]> best = new java.util.HashMap<>();
        for (int i = 0; i < n; i++)
            for (int dz = -ri; dz <= ri; dz++)
                for (int dx = -ri; dx <= ri; dx++) {
                    int d2 = dx * dx + dz * dz;
                    if (d2 > r * r) continue;
                    int x = cx[i] + dx, z = cz[i] + dz;
                    if (!G.in(x, z)) continue;
                    if (clip != null && clip.at(x, z) == Float.POSITIVE_INFINITY) continue;
                    long k = ((long) x << 32) ^ (z & 0xffffffffL);
                    int[] b = best.get(k);
                    if (b == null || d2 < b[0]) best.put(k, new int[]{d2, i, x, z});
                }
        List<int[]> cells = new ArrayList<>(best.values());
        cells.sort(Comparator.<int[]>comparingInt(a -> a[3]).thenComparingInt(a -> a[2]));
        int m = cells.size();
        int[] px = new int[m], pz = new int[m], py = new int[m];
        byte[] pf = new byte[m];
        for (int j = 0; j < m; j++) {
            int[] c = cells.get(j);
            px[j] = c[2];
            pz[j] = c[3];
            py[j] = y[c[1]];
            int gi = G.i(c[2], c[3]);
            byte f = 0;
            if (G.wet(gi)) f |= F_WATER;
            if (G.wet(gi) && G.ocean[gi]) f |= F_OCEAN;
            if (c[0] == 0) f |= F_CENTRE;
            boolean edge = false;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                long k = ((long) (c[2] + d[0]) << 32) ^ ((c[3] + d[1]) & 0xffffffffL);
                if (!best.containsKey(k) && G.in(c[2] + d[0], c[3] + d[1])) edge = true;
            }
            if (edge) f |= F_EDGE;
            if (edge && G.wet(gi)) f |= F_RAIL;
            if (c[0] == 0 && G.wet(gi) && c[1] % 6 == 3) f |= F_POST;
            pf[j] = f;
        }
        double step = n > 1 ? (arc1 - arc0) / (n - 1) : 0;
        Leg leg = new Leg(link, cls, width, paved, inner, order, cx, cz, y, px, pz, py, pf, arc0, step);
        markMask(G, leg);
        return leg;
    }

    private static void markMask(Ground G, Leg leg) {
        if (G.world != WorldCaches.number()) return;   // (routed for the last world)
        long k = tileKey(G.x0, G.z0);
        byte[] m = MASK.computeIfAbsent(k, q -> new byte[G.T * G.T]);
        if (MASK.size() > 256) {
            MASK.clear();
            MASK.put(k, m);
        }
        for (int j = 0; j < leg.px.length; j++)
            for (int dz = -2; dz <= 2; dz++)
                for (int dx = -2; dx <= 2; dx++) {
                    int x = leg.px[j] + dx, z = leg.pz[j] + dz;
                    if (!G.in(x, z)) continue;
                    int i = G.i(x, z);
                    m[i] |= (dx == 0 && dz == 0) ? 3 : 2;
                }
    }

    /** Whether (x, z) is on a road (pad 0) or near one (pad > 0), from roads already routed (never routes). */
    public static boolean nearRoad(int x, int z, boolean wide) {
        int T = T();
        int tx = Math.floorDiv(x, T) * T, tz = Math.floorDiv(z, T) * T;
        byte[] m = MASK.get(tileKey(tx, tz));
        if (m == null) return false;
        return (m[(z - tz) * T + (x - tx)] & (wide ? 2 : 1)) != 0;
    }

    // ================================================================================================ outer legs

    /** The outer legs, milestones and wayside crosses of tile (tx, tz) (routed once, from that tile alone). */
    static Part tile(int tx, int tz) {
        long k = tileKey(tx, tz);
        Part p = TILES.get(k);
        if (p != null) return p;
        int world = WorldCaches.number();
        p = computeTile(tx, tz);
        if (TILES.size() > 1024) TILES.clear();
        return WorldCaches.putIfAbsent(TILES, k, p, world);
    }

    /** The outer legs of tile (tx, tz) if already routed, else null (never routes). */
    static Part peekTile(int tx, int tz) {
        return TILES.get(tileKey(tx, tz));
    }

    /** The roads of settlement pl's area in tile (tx, tz) if already routed, else null (never routes). */
    static Part peekInner(SettlementIndex.Placed pl, int tx, int tz) {
        return INNER.get(SettlementIndex.mix(pl.s().id() ^ pl.shiftX(), tx, tz));
    }

    private static Part computeTile(int tx, int tz) {
        Part part = new Part();
        int T = T();
        List<RoadNetwork.PlacedLink> links = RoadNetwork.linksIn(tx, tz, tx + T, tz + T, 2);
        if (links.isEmpty()) return part;
        Ground G = ground(tx, tz);
        for (RoadNetwork.PlacedLink pl : links) {
            RoadNetwork.Link l = pl.l();
            for (Run r : runs(l.xs, l.zs, pl.shiftX(), tx, tz, T)) {
                int[] path = astar(G, G.i(r.ex(), r.ez()), G.i(r.xx(), r.xz()), null);
                if (path == null) continue;
                Leg leg = makeLeg(G, path, l, l.cls, l.width, false, false, l.key * 64 + r.idx(), Integer.MIN_VALUE,
                        Integer.MIN_VALUE, r.arcIn(), r.arcOut(), null);
                if (leg != null) part.legs.add(leg);
            }
        }
        part.legs.sort(Comparator.<Leg>comparingInt(a -> a.cls).thenComparingLong(a -> a.order));
        part.index();
        // milestones every 500 blocks of road on roads and trunk roads; one wayside cross on some long links
        for (Leg leg : part.legs) {
            if (leg.cls == RoadNetwork.PATH) continue;
            for (int i = 1; i < leg.cx.length; i++) {
                double a0 = leg.arc0 + (i - 1) * leg.arcStep, a1 = leg.arc0 + i * leg.arcStep;
                boolean mile = Math.floor(a0 / 500.0) != Math.floor(a1 / 500.0) && a1 > 120 && leg.link.length() - a1 > 120;
                double mid = leg.link.length() / 2;
                boolean cross = leg.link.length() > 900 && SettlementIndex.unit(SettlementIndex.mix(leg.link.key, 9, 9)) < 0.4
                        && a0 < mid && a1 >= mid;
                if (!mile && !cross) continue;
                RProp pr = beside(G, part, leg, i, cross ? RPropKind.CROSS : RPropKind.MILESTONE);
                if (pr != null) part.props.add(pr);
            }
        }
        return part;
    }

    /** A prop just beyond the road's edge at centreline column i (left side, else right), or null. */
    private static RProp beside(Ground G, Part part, Leg leg, int i, RPropKind kind) {
        int a = Math.max(0, i - 3), b = Math.min(leg.cx.length - 1, i + 3);
        double dx = leg.cx[b] - leg.cx[a], dz = leg.cz[b] - leg.cz[a];
        double l = Math.hypot(dx, dz);
        if (l == 0) return null;
        double nx = -dz / l, nz = dx / l;
        double off = (leg.width - 1) / 2.0 + 1.6;
        for (int side : new int[]{1, -1}) {
            int x = (int) Math.round(leg.cx[i] + nx * off * side), z = (int) Math.round(leg.cz[i] + nz * off * side);
            if (!G.in(x, z) || G.wet(G.i(x, z)) || painted(part, x, z)) continue;
            if (Math.abs(G.g[G.i(x, z)] - leg.cy[i]) > 1) continue;
            int dir = Math.abs(nx) > Math.abs(nz) ? (nx * side > 0 ? 1 : 3) : (nz * side > 0 ? 2 : 0);   // facing the road
            dir = (dir + 2) & 3;
            return new RProp(kind, x, z, dir);
        }
        return null;
    }

    static boolean painted(Part part, int x, int z) {
        return part.has(x, z);
    }

    // ================================================================================================ inner legs

    /**
     * The roads inside settlement {@code pl}'s own area within tile (tx, tz): from each road's point on the farmland
     * edge to a street exit (or, where the site was rejected, to a crossroads at its centre), with roadside houses
     * along roads of large villages and a wayside cross, signpost and maybe an inn at crossroads. Only for chunks
     * inside the area ({@link RoadNetwork#zone}), which plan the settlement anyway.
     */
    static Part inner(SettlementIndex.Placed pl, int tx, int tz) {
        long k = SettlementIndex.mix(pl.s().id() ^ pl.shiftX(), tx, tz);
        Part p = INNER.get(k);
        if (p != null) return p;
        if (!pl.s().current()) return new Part();
        p = computeInner(pl, tx, tz);
        if (INNER.size() > 512) INNER.clear();
        return WorldCaches.putIfAbsent(INNER, k, p, pl.s().world());
    }

    private static Part computeInner(SettlementIndex.Placed pl, int tx, int tz) {
        Part part = new Part();
        SettlementIndex.Settlement s = pl.s();
        int sh = pl.shiftX();
        List<RoadNetwork.PlacedLink> links = RoadNetwork.linksOf(s);
        if (links.isEmpty()) return part;
        int T = T();
        int Z = RoadNetwork.zone(s);
        double ccx = s.x() + sh, ccz = s.z();
        if (Math.max(Math.abs(ccx - (tx + T / 2.0)), Math.abs(ccz - (tz + T / 2.0))) > Z + T / 2.0 + 2) return part;
        SettlementPlan plan = SettlementPlanner.plan(s);
        Ground G = ground(tx, tz);
        Extra zoneClip = (x, z) -> Math.hypot(x - ccx, z - ccz) > Z - 3 ? Float.POSITIVE_INFINITY : 0f;
        boolean paved = !plan.rejected && s.buildings() >= 25;
        int ji = 0;
        for (RoadNetwork.PlacedLink l : links) {
            double[] P = RoadNetwork.exitPoint(l.l(), s);
            int ptx = (int) Math.floor(P[0] + sh), ptz = (int) Math.floor(P[1]);
            int gx, gz, gy = Integer.MIN_VALUE;
            if (plan.rejected || plan.exits.isEmpty()) {
                gx = (int) ccx;
                gz = (int) ccz;
            } else {
                double want = Math.atan2(ptz - (plan.centreZ), ptx - (plan.centreX + sh));
                SettlementPlan.RoadExit best = null;
                double bd = Double.MAX_VALUE;
                for (SettlementPlan.RoadExit e : plan.exits) {
                    double ang = Math.atan2(e.z() - plan.centreZ, e.x() - plan.centreX);
                    double d = Math.abs(Math.IEEEremainder(ang - want, 2 * Math.PI));
                    if (d < bd) {
                        bd = d;
                        best = e;
                    }
                }
                gx = best.x() + sh;
                gz = best.z();
                gy = best.y();
            }
            final int fgx = gx, fgz = gz;
            Extra extra = (x, z) -> {
                double dc = Math.hypot(x - ccx, z - ccz);
                if (dc > Z - 3) return Float.POSITIVE_INFINITY;
                if (plan.rejected) return 0f;
                int px = x - sh;
                float e = 0f;
                if (Math.abs(x - fgx) + Math.abs(z - fgz) > 3 && plan.kindAt(px, z) != SettlementPlan.NONE) e += 60f;
                for (SettlementPlan.Farmstead f : plan.farmsteads)
                    if (Math.abs(f.x() - px) < 18 && Math.abs(f.z() - z) < 18) e += 40f;
                return e;
            };
            for (Run r : runs(new double[]{gx - sh, P[0]}, new double[]{gz, P[1]}, sh, tx, tz, T)) {
                if (Math.hypot(r.ex() - ccx, r.ez() - ccz) > Z - 3 || Math.hypot(r.xx() - ccx, r.xz() - ccz) > Z - 3) continue;
                int[] path = astar(G, G.i(r.ex(), r.ez()), G.i(r.xx(), r.xz()), extra);
                if (path == null) continue;
                Leg leg = makeLeg(G, path, l.l(), l.l().cls, l.l().width, paved && l.l().cls != RoadNetwork.PATH, true,
                        l.l().key * 64 + 63 - (ji++), r.startEnd() ? gy : Integer.MIN_VALUE, Integer.MIN_VALUE, 0, 0, zoneClip);
                if (leg != null) part.legs.add(leg);
            }
        }
        part.legs.sort(Comparator.<Leg>comparingInt(a -> a.cls).thenComparingLong(a -> a.order));
        part.index();
        Part outer = tile(tx, tz);
        // ---- crossroads where the site was rejected -------------------------------------------------------------
        if (plan.rejected && G.in((int) ccx, (int) ccz) && links.size() >= 2) {
            junction(G, part, outer, s, sh, links);
        } else if (plan.rejected && links.size() == 1) {
            // a road to a site that could not hold a village: it ends at a lone farmstead (when one fits)
            loneFarm(G, part, outer, s, sh);
        }
        // ---- roadside houses along the roads of large villages -------------------------------------------------
        if (!plan.rejected && s.buildings() >= 15) {
            roadside(G, part, outer, plan, s, sh, Z);
        }
        return part;
    }

    private static boolean paintedAny(Part a, Part b, int x, int z) {
        return painted(a, x, z) || painted(b, x, z);
    }

    private static void junction(Ground G, Part part, Part outer, SettlementIndex.Settlement s, int sh,
                                 List<RoadNetwork.PlacedLink> links) {
        int cx = s.x() + sh, cz = s.z();
        int cy = G.g[G.i(cx, cz)];
        List<int[]> ring = new ArrayList<>();
        for (int dz = -6; dz <= 6; dz++)
            for (int dx = -6; dx <= 6; dx++) {
                double d = Math.hypot(dx, dz);
                if (d < 3.5 || d > 6) continue;
                int x = cx + dx, z = cz + dz;
                if (!G.in(x, z) || G.wet(G.i(x, z)) || paintedAny(part, outer, x, z)) continue;
                if (Math.abs(G.g[G.i(x, z)] - cy) > 1) continue;
                boolean nextToRoad = false;
                for (int[] o : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                    if (paintedAny(part, outer, x + o[0], z + o[1])) nextToRoad = true;
                if (nextToRoad) ring.add(new int[]{x, z, (int) Math.round(d * 10)});
            }
        ring.sort(Comparator.<int[]>comparingInt(a -> a[2]).thenComparingInt(a -> a[1]).thenComparingInt(a -> a[0]));
        if (!ring.isEmpty()) part.props.add(new RProp(RPropKind.CROSS, ring.get(0)[0], ring.get(0)[1], 0));
        if (ring.size() > 1) {
            int[] r = ring.get(ring.size() / 2);
            part.props.add(new RProp(RPropKind.SIGNPOST, r[0], r[1], (int) Math.floorMod(SettlementIndex.mix(s.seed(), 3, 3), 16L)));
        }
        boolean trunk = false;
        for (RoadNetwork.PlacedLink l : links) if (l.l().cls == RoadNetwork.TRUNK) trunk = true;
        if (links.size() >= 3 && trunk) {
            float[] c = SiteClimate.at(cx + 0.5, cz + 0.5, SettlementIndex.coarseBlocks());
            float tAnn = c != null ? c[1] : 10f, hi = c != null ? c[4] : 1f;
            Palette pal = Palette.of(TDBiome.byId(G.biome[G.i(cx, cz)] & 0x3FFF), tAnn, hi,
                    (float) SettlementIndex.unit(SettlementIndex.mix(s.seed(), 5, 5)));
            List<Leg> all = new ArrayList<>(part.legs);
            for (Leg leg : all) {
                BuildingSite b = siteBeside(G, part, outer, null, leg, 0, leg.cx.length, BuildingType.TAVERN, 0,
                        pal, 20, s.seed() ^ 0x1AA, cx, cz, 40);
                if (b != null) {
                    part.sites.add(b);
                    break;
                }
            }
        }
    }

    private static Palette paletteAt(Ground G, SettlementIndex.Settlement s, int x, int z) {
        float[] c = SiteClimate.at(x + 0.5, z + 0.5, SettlementIndex.coarseBlocks());
        float tAnn = c != null ? c[1] : 10f, hi = c != null ? c[4] : 1f;
        return Palette.of(TDBiome.byId(G.biome[G.i(x, z)] & 0x3FFF), tAnn, hi,
                (float) SettlementIndex.unit(SettlementIndex.mix(s.seed(), 5, 5)));
    }

    private static void loneFarm(Ground G, Part part, Part outer, SettlementIndex.Settlement s, int sh) {
        int cx = s.x() + sh, cz = s.z();
        for (Leg leg : new ArrayList<>(part.legs)) {
            int x = leg.cx[0], z = leg.cz[0];
            if (Math.hypot(x - cx, z - cz) > 4 || !G.in(x, z)) continue;
            Palette pal = paletteAt(G, s, x, z);
            int n = Math.min(leg.cx.length, 40);
            BuildingSite b = siteBeside(G, part, outer, null, leg, 0, n, BuildingType.FARMHOUSE,
                    (int) Math.floorMod(s.seed(), 2L), pal, 4, s.seed() ^ 0xFA4L, cx, cz, 60);
            if (b == null) b = siteBeside(G, part, outer, null, leg, 0, n, BuildingType.HOUSE, 0, pal, 4, s.seed() ^ 0xFA5L, cx, cz, 60);
            if (b == null) return;
            part.sites.add(b);
            BuildingSite barn = siteBeside(G, part, outer, null, leg, 0, n, BuildingType.BARN, 0, pal, 4, s.seed() ^ 0xFA6L, cx, cz, 70);
            if (barn != null) part.sites.add(barn);
            return;
        }
    }

    private static void roadside(Ground G, Part part, Part outer, SettlementPlan plan, SettlementIndex.Settlement s,
                                 int sh, int Z) {
        int quota = s.buildings() >= 30 ? 2 : 1;
        int minD = plan.coreRadius + 14;
        List<Leg> legs = new ArrayList<>(part.legs);
        for (Leg l : outer.legs) if (l.link.a.id() == s.id() || l.link.b.id() == s.id()) legs.add(l);
        int k = 0;
        for (Leg leg : legs) {
            int placed = 0;
            long h = SettlementIndex.mix(s.seed(), leg.order, 0x5EED);
            int start = (int) Math.floorMod(h, 13L);
            for (int i = start; i < leg.cx.length && placed < quota; i += 9) {
                double dc = Math.hypot(leg.cx[i] - (plan.centreX + sh), leg.cz[i] - plan.centreZ);
                if (dc < minD || Math.hypot(leg.cx[i] - (s.x() + sh), leg.cz[i] - s.z()) > Z - 34) continue;
                long hh = SettlementIndex.mix(h, i, 1);
                BuildingType t = SettlementIndex.unit(hh) < 0.3 ? BuildingType.FARMHOUSE : BuildingType.HOUSE;
                int v = (int) Math.floorMod(hh >>> 8, (long) t.variants());
                BuildingSite b = siteBeside(G, part, outer, plan, leg, i, i + 1, t, v, plan.palette, s.buildings(),
                        SettlementIndex.mix(hh, 7, k++), s.x() + sh, s.z(), Z - 30);
                if (b != null) {
                    part.sites.add(b);
                    placed++;
                    i += 30;
                }
            }
        }
    }

    /**
     * A building plot beside the road at centreline columns [i0, i1) of {@code leg}, its front to the road, wholly in
     * this tile and within {@code maxD} of (cx, cz); dry, fairly flat, clear of roads, plots and other sites.
     */
    private static BuildingSite siteBeside(Ground G, Part part, Part outer, SettlementPlan plan, Leg leg, int i0, int i1,
                                           BuildingType t, int v, Palette pal, int size, long seed, int cx, int cz, int maxD) {
        int w = t.width(v), dep = t.depth(v);
        for (int i = i0; i < i1; i++) {
            int a = Math.max(0, i - 3), b = Math.min(leg.cx.length - 1, i + 3);
            int dx = leg.cx[b] - leg.cx[a], dz = leg.cz[b] - leg.cz[a];
            if (dx == 0 && dz == 0) continue;
            int gap = (leg.width + 1) / 2 + 2;
            for (int side = 0; side < 2; side++) {
                Direction facing;
                int minX, minZ;
                boolean alongX = Math.abs(dx) >= Math.abs(dz);
                int rx = leg.cx[i], rz = leg.cz[i];
                if (alongX) {
                    // road runs east-west: house north (faces south) or south (faces north)
                    facing = side == 0 ? Direction.SOUTH : Direction.NORTH;
                    int sx = w, sz = dep;
                    minX = rx - sx / 2;
                    minZ = side == 0 ? rz - gap - sz + 1 : rz + gap;
                } else {
                    facing = side == 0 ? Direction.EAST : Direction.WEST;
                    int sx = dep, sz = w;
                    minZ = rz - sz / 2;
                    minX = side == 0 ? rx - gap - sx + 1 : rx + gap;
                }
                BuildingSite tmp = new BuildingSite(t, v, minX, minZ, facing, 0, 0, pal, size, (char) 0, new short[w * dep]);
                int sx = tmp.sizeX(), sz = tmp.sizeZ();
                // the yard ring and any overhang stay inside this tile (only this tile's chunks know the site)
                if (!G.in(minX - 3, minZ - 3) || !G.in(minX + sx + 2, minZ + sz + 2)) continue;
                boolean ok = true;
                int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                int[] hs = new int[sx * sz];
                int c = 0;
                for (int z = minZ - 1; z <= minZ + sz && ok; z++)
                    for (int x = minX - 1; x <= minX + sx && ok; x++) {
                        if (Math.hypot(x - cx, z - cz) > maxD) ok = false;
                        else if (paintedAny(part, outer, x, z)) ok = false;
                        else if (plan != null && (plan.kindAt(x - (cx - plan.settlement.x()) , z) != SettlementPlan.NONE)) ok = false;
                        boolean inner = x >= minX && x < minX + sx && z >= minZ && z < minZ + sz;
                        if (!ok || !inner) continue;
                        int gi = G.i(x, z);
                        if (G.wet(gi)) ok = false;
                        lo = Math.min(lo, G.g[gi]);
                        hi = Math.max(hi, G.g[gi]);
                        hs[c++] = G.g[gi];
                    }
                if (!ok) continue;
                if (plan != null) {
                    int sh = cx - plan.settlement.x();
                    for (SettlementPlan.Farmstead f : plan.farmsteads)
                        if (Math.abs(f.x() + sh - (minX + sx / 2)) < 22 && Math.abs(f.z() - (minZ + sz / 2)) < 22) ok = false;
                    for (BuildingSite o : plan.buildings)
                        if (o.minX() + sh < minX + sx + 2 && minX < o.minX() + sh + o.sizeX() + 2
                                && o.minZ() < minZ + sz + 2 && minZ < o.minZ() + o.sizeZ() + 2) ok = false;
                }
                for (BuildingSite o : part.sites)
                    if (o.minX() < minX + sx + 3 && minX < o.minX() + o.sizeX() + 3 && o.minZ() < minZ + sz + 3 && minZ < o.minZ() + o.sizeZ() + 3)
                        ok = false;
                if (!ok) continue;
                Arrays.sort(hs);
                int gy = hs[hs.length / 2];
                if (hi - gy > 3 || gy - lo > 3) continue;
                short[] terr = new short[w * dep];
                for (int lz = 0; lz < dep; lz++)
                    for (int lx = 0; lx < w; lx++)
                        terr[lz * w + lx] = G.g[G.i(tmp.worldX(lx, lz), tmp.worldZ(lx, lz))];
                return new BuildingSite(t, v, minX, minZ, facing, gy, seed, pal, size, (char) 0, terr);
            }
        }
        return null;
    }
}
