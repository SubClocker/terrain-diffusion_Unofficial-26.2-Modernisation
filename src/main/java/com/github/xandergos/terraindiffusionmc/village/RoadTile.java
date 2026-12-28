package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The roads between settlements in one terrain tile: where the lines of {@link RoadNetwork} cross the tile's edges is
 * known without any terrain, and inside the tile a {@link Route} joins those points over the finished ground. A chunk only
 * ever needs the tile it stands in, which its own generation has made already.
 *
 * <p><b>Lesser roads join greater ones.</b> Roads are routed in the order of their class; ground that already carries a road
 * is cheapest, so that they run together where that is no detour (the merging of Galin, Peytavie, Guérin and Beneš 2011,
 * "Authoring hierarchical road networks", Computer Graphics Forum 30(7)).
 *
 * <p><b>Tile edges.</b> Both tiles place a crossing at the same column with the same heading. Its level is the mean of both
 * sides' ground, which needs the neighbour's terrain: that exists by the time the outermost row of chunks is decorated, so
 * this row is drawn from a second version of the tile in which the last blocks before the edge lead to that level. Where the
 * line meets the edge in a river, both sides draw their half of a causeway whose piers follow the world's grid.
 */
final class RoadTile {
    /** Rows of chunk columns along an edge, and the blocks over which a road comes to the common level. */
    private static final int ROW = 16, FADE = 10;
    /** Over more water than this no road goes on a low deck. */
    static final int LAKE = 48;
    private static final int MAX_TILES = 48;
    private static final ConcurrentHashMap<Long, Shared<RoadTile>> CACHE = WorldCaches.kept(new ConcurrentHashMap<>());
    static final RoadTile EMPTY = new RoadTile(0, 0);

    /** An animal that belongs to a farm or a verge. */
    record Spawn(int x, int y, int z, String type) {
    }

    /** One end of a road's way through a tile. */
    static final class End {
        /** Column (its middle) and heading of the road, always from a to b along the link. */
        double x, z, heading;
        /** Tile edge it lies on: 0 west, 1 east, 2 north, 3 south, -1 a settlement's joint. */
        int edge = -1;
        /** Level at the end (NaN where there is none yet), and as this tile alone would have it. */
        double y = Double.NaN, own;
        /** Blocks of causeway between the edge and the start of the road proper (0: none). */
        int wet;
        /** Whether it lies in water with no bank ahead on one side: then the road ends on the shore on both sides. Both tiles know. */
        boolean open;
        /** Class and key of the road whose crossing this is, for the order of claims. */
        int cls;
        long key;
        /** The place in the list where no village stands after all; the roads meet at this point. */
        SettlementIndex.Settlement bare;
    }

    /** One pass of a road through the tile. */
    static final class Pass {
        final RoadNetwork.PlacedLink pl;
        final End in, out;
        final double arc0, arc1;
        /** The whole line, for those who walk it (a to b); null where no road could be built. */
        Route line;

        Pass(RoadNetwork.PlacedLink pl, End in, End out, double arc0, double arc1) {
            this.pl = pl;
            this.in = in;
            this.out = out;
            this.arc0 = arc0;
            this.arc1 = arc1;
        }

        RoadNetwork.Link link() {
            return pl.l();
        }
    }

    /** A stretch of road that runs on ground of its own. */
    static final class Way {
        final Pass pass;
        final Route r;
        /** Ends of the pass where this stretch has them, else null. */
        final End in, out;
        /** Distance along the link at the first sample, and per block of road. */
        final double arc, rate;
        final double[] level;
        final int order;
        /** Sample of the pass's line at which this stretch begins. */
        int at;
        /** Whether it ends at the shore of a wide water there. */
        boolean shore0, shore1;

        Way(Pass pass, Route r, End in, End out, double arc, double rate, int order) {
            this.pass = pass;
            this.r = r;
            this.in = in;
            this.out = out;
            this.arc = arc;
            this.rate = rate;
            this.order = order;
            this.level = r.y.clone();
        }

        int cls() {
            return pass.link().cls;
        }

        double arcAt(int i) {
            return arc + r.s[i] * rate;
        }
    }

    final int x0, z0;
    private Terrain t;
    final List<Pass> passes = new ArrayList<>();
    final List<Way> ways = new ArrayList<>();
    final List<BuildingSite> sites = new ArrayList<>();
    final List<Spawn> spawns = new ArrayList<>();
    final List<String> bridges = new ArrayList<>(), notes = new ArrayList<>();
    byte[] kind;
    Overlay.Baked work = Overlay.Baked.NONE;
    /** The version of the tile for the row of chunks along each edge, made when the first of them is drawn. */
    private final Overlay.Baked[] rows = new Overlay.Baked[4];

    /** Whether something was missing when it was made; no other tile is made of it, and it is not kept. */
    private boolean less;

    private RoadTile(int x0, int z0) {
        this.x0 = x0;
        this.z0 = z0;
    }

    // ================================================================================================= access

    static void clear() {
        CACHE.clear();
    }

    private static long key(int tx, int tz) {
        return ((long) tx << 32) ^ (tz & 0xffffffffL);
    }

    /** The roads of the tile chunk (chunkX, chunkZ) lies in. */
    static RoadTile of(int chunkX, int chunkZ) {
        int T = Terrain.size();
        return tile(Math.floorDiv(chunkX << 4, T) * T, Math.floorDiv(chunkZ << 4, T) * T);
    }

    static RoadTile tile(int tx, int tz) {
        long k = key(tx, tz);
        Shared<RoadTile> f = CACHE.get(k);
        if (f == null) {
            Home h = Home.now();
            Shared<RoadTile> mine = new Shared<>();
            f = h.put(CACHE, k, mine);
            if (f == mine) {
                if (CACHE.size() > MAX_TILES) for (Long o : new ArrayList<>(CACHE.keySet())) {
                    if (CACHE.size() <= MAX_TILES * 3 / 4) break;
                    CompletableFuture<RoadTile> g = CACHE.get(o);
                    if (o != k && g != null && g.isDone()) CACHE.remove(o);
                }
                RoadTile r = EMPTY;
                int before = RoadNetwork.misses();
                boolean whole = false;   // (asked once: what others are given as whole is written down too)
                try {
                    r = build(tx, tz);
                    whole = RoadNetwork.misses() == before && h.still();
                    if (whole) RoadBook.note(h, tx, tz, r);   // (a tile that lacks something is not written down)
                } catch (RuntimeException e) {
                    whole = RoadNetwork.misses() == before && h.still();
                    if (!LocalTerrainProvider.letGo()) org.slf4j.LoggerFactory.getLogger(RoadTile.class).warn("Laying the roads of tile {}, {} failed", tx, tz, e);
                } finally {
                    if (!whole) {   // the list or the ground could not be read, or another world was opened
                        CACHE.remove(k, mine);
                        if (r == EMPTY) r = new RoadTile(tx, tz);
                        r.less = true;
                    }
                    mine.done(r, r.less);
                }
            }
        }
        RoadTile r = f.join();
        if (r.less && f.again()) return tile(tx, tz);
        if (r.less) SettlementIndex.miss();   // whoever made it: what is worked out from it is not to be kept either
        return r;
    }

    /** The roads around a block if their tile is known, else null (never makes it). */
    static RoadTile peek(int x, int z) {
        int T = Terrain.size();
        CompletableFuture<RoadTile> f = CACHE.get(key(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T));
        return f != null && f.isDone() ? f.getNow(null) : null;
    }

    /** Whether anything of a road lies within {@code pad} columns. */
    boolean near(int x, int z, int pad) {
        if (kind == null) return false;
        int T = t.w;
        for (int c = Math.max(z0, z - pad); c <= Math.min(z0 + T - 1, z + pad); c++)
            for (int a = Math.max(x0, x - pad); a <= Math.min(x0 + T - 1, x + pad); a++) if (kind[(c - z0) * T + a - x0] != Layout.NONE) return true;
        return false;
    }

    /** Whether a road leaves the tile over one of its edges (0 west, 1 east, 2 north, 3 south) right beside a column there; not one that runs along the edge. */
    boolean crosses(int x, int z, int edge) {
        for (Pass p : passes)
            for (int k = 0; k < 2; k++) {
                End e = k == 0 ? p.in : p.out;
                if (e == null || e.edge != edge || p.line == null) continue;
                double away = edge < 2 ? e.z - z - 0.5 : e.x - x - 0.5, over = Math.abs(edge < 2 ? Math.cos(e.heading) : Math.sin(e.heading));
                if (over > 0.45 && Math.abs(away) < (p.line.p.half + 6.5) / over) return true;
            }
        return false;
    }

    /** Points on the middles of the roads within {@code reach} of a place, some 2 blocks apart. */
    List<double[]> middles(double x, double z, double reach) {
        List<double[]> out = new ArrayList<>();
        for (Pass p : passes) {
            if (p.line == null) continue;
            int step = Math.max(1, (int) Math.round(2 / Math.max(0.2, p.line.n < 2 ? 2 : Math.hypot(p.line.x[1] - p.line.x[0], p.line.z[1] - p.line.z[0]))));
            for (int i = 0; i < p.line.n; i += step) if (Math.abs(p.line.x[i] - x) < reach && Math.abs(p.line.z[i] - z) < reach) out.add(new double[]{p.line.x[i], p.line.z[i]});
        }
        return out;
    }

    /** Whether plants have to keep off block (x, z); trees keep 3 blocks away. */
    static boolean keepsOff(int x, int z, boolean tree) {
        RoadTile r = peek(x, z);
        return r != null && r.near(x, z, tree ? 3 : 0);
    }

    // ================================================================================================= drawing

    /** Draws what lies in a chunk; false where nothing does. */
    boolean draw(BlockSink sink, int chunkX, int chunkZ) {
        if (kind == null) return false;
        int cx = chunkX << 4, cz = chunkZ << 4;
        boolean any = false;
        for (BuildingSite b : sites)
            if (SettlementPlacer.touches(b, cx, cz)) {
                BuildingCatalogue.place(b, new Paving.Mason(sink));
                any = true;
            }
        Overlay.Baked o = version(cx, cz);
        o.draw(sink, chunkX, chunkZ);   // (also where the road only comes close: a pool there may not run onto it)
        any |= o.touches(chunkX, chunkZ);
        for (Spawn s : spawns) {
            if (!sink.writable(s.x, s.z)) continue;
            int y = sink.surface(s.x, s.z);   // several share the height of one column in the notes
            if (Math.abs(y - s.y) <= 2 && !sink.get(s.x, y, s.z).blocksMotion() && !sink.get(s.x, y + 1, s.z).blocksMotion()) sink.spawnAnimal(s.x + 0.5, y, s.z + 0.5, s.type);
        }
        return any;
    }

    /** Which version of the tile a chunk is drawn from. */
    private Overlay.Baked version(int cx, int cz) {
        int T = t.w;
        for (Way w : ways)
            for (End e : new End[]{w.in, w.out}) {
                if (e == null || e.edge < 0) continue;
                boolean row = switch (e.edge) {
                    case 0 -> cx == x0;
                    case 1 -> cx + ROW == x0 + T;
                    case 2 -> cz == z0;
                    default -> cz + ROW == z0 + T;
                };
                if (!row || Math.abs((e.edge < 2 ? cz : cx) + 8 - (e.edge < 2 ? e.z : e.x)) > 40) continue;
                synchronized (rows) {
                    if (rows[e.edge] == null) rows[e.edge] = edgeVersion(e.edge);
                    return rows[e.edge];
                }
            }
        return work;
    }

    private Overlay.Baked edgeVersion(int edge) {
        int T = t.w;
        Terrain nb = Terrain.tile(x0 + (edge == 0 ? -T : edge == 1 ? T : 0), z0 + (edge == 2 ? -T : edge == 3 ? T : 0));
        for (Way w : ways) {
            System.arraycopy(w.level, 0, w.r.y, 0, w.r.n);
            for (int k = 0; k < 2; k++) {
                End e = k == 0 ? w.in : w.out;
                if (e == null || e.edge != edge) continue;
                double common = common(edgeLevel(t, e, edge), edgeLevel(nb, e, edge ^ 1));
                e.y = common;
                if (e.wet > 0) continue;
                double d = common - w.level[k == 0 ? 0 : w.r.n - 1];
                int reach = FADE;
                for (Route.Span sp : w.r.spans) reach = Math.min(reach, k == 0 ? sp.i0() : w.r.n - 1 - sp.i1());
                Route.Span own = w.r.deck == null ? null : w.r.spanAt(k == 0 ? 0 : w.r.n - 1);   // it wades at the edge itself
                for (int i = 0; i < w.r.n; i++) {
                    double s = k == 0 ? w.r.s[i] : w.r.length() - w.r.s[i];
                    if (s >= reach || w.r.spanAt(i) != null && own == null) continue;
                    w.r.y[i] += d * Math.min(1, 1 - (s - 2) / Math.max(1, reach - 2.0));
                }
            }
        }
        Overlay.Baked b = new RoadWorks(this, t, ways, false).run();
        for (Way w : ways) {
            System.arraycopy(w.level, 0, w.r.y, 0, w.r.n);
            for (End e : new End[]{w.in, w.out}) if (e != null && e.edge == edge) e.y = e.own;
        }
        return b;
    }

    /** {level, 1 where it is a deck above water} of a crossing as one side sees it. */
    static double[] edgeLevel(Terrain t, End e, int edge) {
        boolean ns = edge >= 2;
        int row = edge == 0 ? t.x0 : edge == 1 ? t.x0 + t.w - 1 : edge == 2 ? t.z0 : t.z0 + t.h - 1, mid = (int) Math.floor(ns ? e.x : e.z);
        double sum = 0;
        int n = 0, wl = Terrain.DRY;
        for (int k = -2; k <= 2; k++) {
            int i = ns ? t.near(mid + k, row) : t.near(row, mid + k);
            if (t.wy[i] != Terrain.DRY) wl = Math.max(wl, t.wy[i]);
            else {
                sum += t.g[i];
                n++;
            }
        }
        return wl != Terrain.DRY ? new double[]{wl + 2, 1} : new double[]{sum / n, 0};
    }

    private static double common(double[] a, double[] b) {
        if (a[1] > 0 || b[1] > 0) return Math.max(a[0], b[0]);
        return Math.round(a[0] + b[0]) / 2.0;
    }

    // ================================================================================================= crossings

    /** A place where a link's line crosses an edge line of the tile grid. */
    private static final class Cross {
        final boolean ns;
        final int line, cell;
        final double arc, heading;
        double at;
        End end;

        /** {@code ns}: the edge runs along x (at z = line). */
        Cross(boolean ns, int line, double at, double arc, double heading) {
            int T = Terrain.size();
            this.ns = ns;
            this.line = line;
            this.cell = Math.floorDiv((int) Math.floor(at), T);
            this.at = Math.floor(Math.max(cell * T + 24, Math.min(cell * T + T - 24, at))) + 0.5;
            this.arc = arc;
            // square to the edge, or one step of the compass off it
            double n = ns ? (Math.sin(heading) > 0 ? Math.PI / 2 : -Math.PI / 2) : Math.cos(heading) > 0 ? 0 : Math.PI;
            double d = Math.IEEEremainder(heading - n, 2 * Math.PI);
            this.heading = Route.ANGLE[Route.nearestDir(n + Math.max(-0.47, Math.min(0.47, d)))];
        }
    }

    /** All crossings of a link in a frame, in order from a to b, without short trips over an edge and back. */
    private static List<Cross> crossings(RoadNetwork.PlacedLink pl) {
        int T = Terrain.size();
        RoadNetwork.Link l = pl.l();
        List<Cross> out = new ArrayList<>();
        for (int i = 0; i + 1 < l.xs.length; i++) {
            double ax = l.xs[i] + pl.shiftX(), az = l.zs[i], bx = l.xs[i + 1] + pl.shiftX(), bz = l.zs[i + 1];
            double len = l.cum[i + 1] - l.cum[i], h = Math.atan2(bz - az, bx - ax);
            List<double[]> here = new ArrayList<>();
            for (int k = Math.floorDiv((int) Math.floor(Math.min(ax, bx)), T) + 1; k * T <= Math.max(ax, bx); k++) here.add(new double[]{(k * T - ax) / (bx - ax), 0, k * T});
            for (int k = Math.floorDiv((int) Math.floor(Math.min(az, bz)), T) + 1; k * T <= Math.max(az, bz); k++) here.add(new double[]{(k * T - az) / (bz - az), 1, k * T});
            here.sort(Comparator.<double[]>comparingDouble(q -> q[0]).thenComparingDouble(q -> q[1]));
            for (double[] q : here) {
                boolean ns = q[1] == 1;
                Cross c = new Cross(ns, (int) q[2], ns ? ax + q[0] * (bx - ax) : az + q[0] * (bz - az), l.cum[i] + q[0] * len, h);
                Cross p = out.isEmpty() ? null : out.get(out.size() - 1);
                if (p != null && p.ns == ns && p.line == c.line && p.cell == c.cell && Math.abs(p.at - c.at) < 80 && c.arc - p.arc < 260) out.remove(out.size() - 1);
                else out.add(c);
            }
        }
        return out;
    }

    private static RoadTile build(int tx, int tz) {
        int T = Terrain.size();
        List<RoadNetwork.PlacedLink> links = RoadNetwork.onGround(tx, tz, tx + T, tz + T, 60);
        if (links.isEmpty()) return EMPTY;
        RoadTile r = new RoadTile(tx, tz);
        List<Cross> all = new ArrayList<>();
        for (RoadNetwork.PlacedLink pl : links) {
            RoadNetwork.Link l = pl.l();
            List<Cross> cs = crossings(pl);
            for (Cross c : cs) {
                c.end = new End();
                c.end.cls = l.cls;
                c.end.key = l.key;
                boolean mine = c.ns ? c.cell * T == tx && (c.line == tz || c.line == tz + T) : c.cell * T == tz && (c.line == tx || c.line == tx + T);
                if (!mine) continue;
                c.end.edge = c.ns ? (c.line == tz ? 2 : 3) : c.line == tx ? 0 : 1;
                all.add(c);
            }
            for (int i = 0; i <= cs.size(); i++) {
                Cross a = i == 0 ? null : cs.get(i - 1), b = i == cs.size() ? null : cs.get(i);
                // is it this tile the road is in between a and b?
                if (a != null && !leadsInto(a, tx, tz, T) || a == null && !inTile(l.pax + pl.shiftX(), l.paz, tx, tz, T)) continue;
                if (b == null && !inTile(l.pbx + pl.shiftX(), l.pbz, tx, tz, T)) continue;
                if (a != null && a.end.edge < 0 || b != null && b.end.edge < 0) continue;
                End ea = a != null ? a.end : joint(l, l.a, pl.shiftX()), eb = b != null ? b.end : joint(l, l.b, pl.shiftX() + l.bShift);
                if (ea == null || eb == null) {
                    r.notes.add("no dry joint");
                    continue;
                }
                if (b == null) eb.heading += Math.PI;   // towards the settlement
                if (a == null && l.bareA) ea.bare = l.a;
                if (b == null && l.bareB) eb.bare = l.b;
                r.passes.add(new Pass(pl, ea, eb, a == null ? 0 : a.arc, b == null ? l.length() : b.arc));
            }
        }
        if (r.passes.isEmpty()) return EMPTY;
        // roads that cross an edge close together cross it as one
        all.sort(Comparator.<Cross>comparingInt(c -> c.end.cls).thenComparingLong(c -> c.end.key).thenComparingDouble(c -> c.arc));
        for (int i = 0; i < all.size(); i++) {
            Cross c = all.get(i);
            double at = c.at, h = c.heading;
            for (int j = 0; j < i; j++) {
                Cross o = all.get(j);
                if (o.end.edge != c.end.edge || Math.abs(o.at - c.at) > 16) continue;
                c.at = o.at;
                at = o.at;
                h = Math.cos(o.end.heading - c.heading) > 0 ? o.end.heading : o.end.heading + Math.PI;
                break;
            }
            c.end.heading = h;
            c.end.x = c.ns ? at : c.end.edge == 0 ? tx + 0.5 : tx + T - 0.5;
            c.end.z = !c.ns ? at : c.end.edge == 2 ? tz + 0.5 : tz + T - 0.5;
        }
        r.passes.sort(Comparator.<Pass>comparingInt(p -> p.link().cls).thenComparingLong(p -> p.link().key).thenComparingDouble(p -> p.arc0));
        r.t = Terrain.tile(tx, tz);
        r.route();
        if (r.ways.isEmpty()) return EMPTY;   // no way through for any of them, as at open water
        RoadWorks w = new RoadWorks(r, r.t, r.ways, true);
        r.work = w.run();
        r.kind = w.l.kind;
        for (Way q : r.ways) {
            System.arraycopy(q.r.y, 0, q.pass.line.y, q.at, q.r.n);
            if (q.r.wide != null) {
                if (q.pass.line.wide == null) {
                    q.pass.line.wide = new double[q.pass.line.n];
                    java.util.Arrays.fill(q.pass.line.wide, q.r.p.half);
                }
                System.arraycopy(q.r.wide, 0, q.pass.line.wide, q.at, q.r.n);
            }
        }
        return r;
    }

    /** Whether a road enters tile (tx, tz) at a crossing. */
    private static boolean leadsInto(Cross a, int tx, int tz, int T) {
        int ax = a.ns ? a.cell * T : Math.cos(a.heading) > 0 ? a.line : a.line - T, az = !a.ns ? a.cell * T : Math.sin(a.heading) > 0 ? a.line : a.line - T;
        return ax == tx && az == tz;
    }

    private static boolean inTile(double x, double z, int tx, int tz, int T) {
        return x >= tx && z >= tz && x < tx + T && z < tz + T;
    }

    private static End joint(RoadNetwork.Link l, SettlementIndex.Settlement s, int shift) {
        RoadNetwork.Joint j = RoadNetwork.joint(l, s);
        if (j == null) return null;
        End e = new End();
        e.x = j.x() + shift;
        e.z = j.z();
        e.y = j.y();
        e.heading = j.heading();
        return e;
    }

    // ================================================================================================= routes

    static Route.Params params(int cls) {
        Route.Params q = new Route.Params();
        switch (cls) {
            case RoadNetwork.HIGHWAY -> {   // carts must get up it: cuttings and banks instead of steps
                q.half = 3.9;
                q.grade = 0.1;
                q.gradeLimit = 0.16;
                q.maxSpan = 90;
                q.maxGap = 56;
                q.slopeCost = 9;
                q.turnCost = 10;
                q.maxWork = 7;
                q.bend = 8;
            }
            case RoadNetwork.TRUNK -> {
                q.half = 2.7;
                q.grade = 0.11;
                q.gradeLimit = 0.166;
                q.maxSpan = 72;
                q.maxGap = 48;
                q.slopeCost = 8;
                q.turnCost = 9;
                q.maxWork = 6;
                q.bend = 8;
            }
            case RoadNetwork.ROAD -> {
                q.half = 1.6;
                q.grade = 0.14;
                q.gradeLimit = 0.42;
                q.maxSpan = 46;
                q.maxGap = 38;
            }
            default -> {
                q.half = 1;
                q.grade = 0.24;
                q.gradeLimit = 0.68;   // stairs in rows along the grid climb no steeper than that, seen along a way that runs aslant
                q.maxSpan = 34;
                q.maxGap = 40;
                q.slopeCost = 4;
                q.turnCost = 3;
                q.sideCost = 1;
                q.gapBase = 40;
                q.maxWork = 2.5;
            }
        }
        return q;
    }

    private void route() {
        int T = t.w;
        short[] who = new short[T * T];   // 1 + index of the way that has painted a column
        float[] lvl = new float[T * T];
        boolean[] rail = new boolean[T * T];   // the sides of the bridges: nobody comes onto a deck through its parapet
        boolean[] force = new boolean[1];
        float[][] dear = new float[1][];
        List<SettlementIndex.Placed> near = SettlementIndex.near(x0 + T / 2, z0 + T / 2, T);
        double[] reach = near.stream().mapToDouble(s -> s.s().coreRadius() + RoadNetwork.JOINT - 12).toArray();
        boolean[] quiet = MonasteryStand.quiet(t);
        for (Pass p : passes) {
            Route.Params q = CastleRoads.is(p.link().b) ? CastleRoads.params(p.link().cls) : params(p.link().cls);
            Route.Cost cost = (x, z) -> {
                float c = who[t.i(x, z)] != 0 ? 0f : ways.isEmpty() ? 0f : 0.45f;
                if (rail[t.i(x, z)]) c = force[0] ? 12f : Float.POSITIVE_INFINITY;
                if (dear[0] != null) c += dear[0][t.i(x, z)];
                if (quiet != null && quiet[t.i(x, z)]) c += 6;
                for (int k = 0; k < reach.length; k++) {
                    double dx = x - near.get(k).x(), dz = z - near.get(k).s().z(), r = reach[k];
                    if (Math.abs(dx) >= r || Math.abs(dz) >= r) continue;   // so is the distance
                    double d = Math.hypot(dx, dz);
                    if (d < r) c += (float) Math.min(6, (r - d) * 0.3);
                }
                return c;
            };
            force[0] = false;
            dear[0] = null;
            double[] a = start(p.in, 1), b = start(p.out, -1);
            Route r = a == null || b == null ? null : Route.find(t, q, a[0], a[1], p.in.heading, b[0], b[1], p.out.heading, cost);
            if (r == null && a != null && b != null) {
                q.half = 0.4;   // squeeze by
                r = Route.find(t, q, a[0], a[1], p.in.heading, b[0], b[1], p.out.heading, cost);
                q.half = params(p.link().cls).half;
            }
            if (r == null) {
                // The tile beyond the edge has built its road up to there and cannot know of this: some way there must be,
                // if need be through the water on a deck.
                if (a == null) a = new double[]{p.in.x, p.in.z, p.in.y};
                if (b == null) b = new double[]{p.out.x, p.out.z, p.out.y};
                q.wade = force[0] = true;
                q.gradeLimit = 0.68;
                r = Route.find(t, q, a[0], a[1], p.in.heading, b[0], b[1], p.out.heading, cost);
                if (r == null) r = Route.find(t, q, a[0], a[1], Double.NaN, b[0], b[1], Double.NaN, cost);
                if (r != null) notes.add("a road of class " + p.link().cls + " wades from " + (int) a[0] + "," + (int) a[1] + " to " + (int) b[0] + "," + (int) b[1]);
            }
            if (r == null) {
                notes.add("no way for a road of class " + p.link().cls + " from " + (int) a[0] + "," + (int) a[1] + " to " + (int) b[0] + "," + (int) b[1]);
                continue;
            }
            // no short cut from one bend of an older road up to the next where it would be steeper than any stairs
            for (int k = 0; k < 3 && scarps(who, lvl, r, q.gradeLimit, dear); k++) {
                Route o = Route.find(t, q, a[0], a[1], p.in.heading, b[0], b[1], p.out.heading, cost);
                if (o == null) break;
                r = o;
            }
            p.line = r;
            // where it runs on an older road, that one's level; elsewhere the ground's or the water's until it is graded below
            for (int i = 0; i < r.n; i++) {
                int c = cell(r, i);
                r.y[i] = who[c] != 0 ? lvl[c] : t.wy[c] == Terrain.DRY ? t.g[c] : Math.max(t.g[c], t.wy[c]);
            }
            double rate = (p.arc1 - p.arc0) / Math.max(1, r.length());
            boolean[] lake = r.lakes(LAKE);
            // the tile beyond the edge has seen the open water too and lays nothing over it
            if (p.in.open) for (int i = 0; i < r.n && r.wades(i); i++) lake[i] = true;
            if (p.out.open) for (int i = r.n - 1; i >= 0 && r.wades(i); i--) lake[i] = true;
            // the stretches that run on ground of their own
            for (int i = 0; i < r.n; ) {
                if (on(who, r, i) || lake[i]) {
                    i++;
                    continue;
                }
                int j = i;
                while (j + 1 < r.n && !lake[j + 1] && !(on(who, r, j + 1) && r.spanAt(j + 1) == null)) j++;
                boolean from0 = i > 0 && lake[i - 1], to0 = j < r.n - 1 && lake[j + 1];
                int from = from0 ? i : Math.max(0, i - 1), to = to0 ? j : Math.min(r.n - 1, j + 1);
                boolean first = i == 0, last = j == r.n - 1;
                if (to - from < 4 && !(first && last)) {
                    // (nothing is laid here: from the one road straight over to the other)
                    if (!from0 && !to0) for (int k = i; k <= j; k++) r.y[k] = r.y[from] + (r.y[to] - r.y[from]) * (k - from) / Math.max(1, to - from);
                    i = j + 1;
                    continue;
                }
                Route s = r.part(from, to);
                s.grade(t, first ? a[2] : from0 ? Double.NaN : Math.round(2 * lvl[cell(r, from)]) / 2.0, last ? b[2] : to0 ? Double.NaN : Math.round(2 * lvl[cell(r, to)]) / 2.0);
                Way w = new Way(p, s, first && !p.in.open ? p.in : null, last && !p.out.open ? p.out : null, p.arc0 + r.s[from] * rate, rate, ways.size());
                w.at = from;
                w.shore0 = from0 || first && p.in.open;
                w.shore1 = to0 || last && p.out.open;
                ways.add(w);
                paint(who, lvl, w);
                rails(rail, w);
                i = j + 1;
            }
        }
    }

    /** Whether a road leaves an older one and comes back to it steeper than it may climb; the ground of such short cuts is made dear. */
    private boolean scarps(short[] who, float[] lvl, Route r, double most, float[][] dear) {
        boolean any = false;
        for (int i = 1, from = -1; i < r.n; i++) {
            boolean on = on(who, r, i), was = on(who, r, i - 1);
            if (was && !on) from = i - 1;
            if (was || !on || from < 0) continue;
            if (Math.abs(lvl[cell(r, i)] - lvl[cell(r, from)]) > (most + 0.05) * (r.s[i] - r.s[from])) {
                any = true;
                if (dear[0] == null) dear[0] = new float[who.length];
                for (int j = from + 1; j < i; j++) {
                    int cx = (int) Math.floor(r.x[j]), cz = (int) Math.floor(r.z[j]);
                    for (int z = cz - 3; z <= cz + 3; z++) for (int x = cx - 3; x <= cx + 3; x++) if (t.in(x, z) && who[t.i(x, z)] == 0) dear[0][t.i(x, z)] = 12;
                }
            }
            from = -1;
        }
        return any;
    }

    private int cell(Route r, int i) {
        return t.near((int) Math.floor(r.x[i]), (int) Math.floor(r.z[i]));
    }

    private boolean on(short[] who, Route r, int i) {
        return who[cell(r, i)] != 0;
    }

    private void paint(short[] who, float[] lvl, Way w) {
        double h = w.r.p.half;
        int R = (int) Math.ceil(h);
        for (int i = 0; i < w.r.n; i++) {
            int cx = (int) Math.floor(w.r.x[i]), cz = (int) Math.floor(w.r.z[i]);
            for (int z = cz - R; z <= cz + R; z++)
                for (int x = cx - R; x <= cx + R; x++) {
                    if (!t.in(x, z) || Math.hypot(x + 0.5 - w.r.x[i], z + 0.5 - w.r.z[i]) > h) continue;
                    int k = t.i(x, z);
                    if (who[k] != 0 && who[k] != w.order + 1) continue;
                    who[k] = (short) (w.order + 1);
                    lvl[k] = (float) w.level[i];
                }
        }
    }

    /** Marks the columns along both sides of a way's bridges, up to two blocks before their ends. */
    private void rails(boolean[] rail, Way w) {
        double h = w.r.p.half;
        int R = (int) Math.ceil(h + 1.6);
        for (Route.Span sp : w.r.spans)
            for (int pass = 0; pass < 2; pass++)
                for (int i = pass == 0 ? sp.i0() + 2 : Math.max(0, sp.i0() - 3); i <= (pass == 0 ? sp.i1() - 2 : Math.min(w.r.n - 1, sp.i1() + 3)); i++) {
                    int cx = (int) Math.floor(w.r.x[i]), cz = (int) Math.floor(w.r.z[i]);
                    for (int z = cz - R; z <= cz + R; z++)
                        for (int x = cx - R; x <= cx + R; x++) {
                            double d = Math.hypot(x + 0.5 - w.r.x[i], z + 0.5 - w.r.z[i]);
                            if (t.in(x, z) && d <= (pass == 0 ? h + 1.6 : h - 0.2)) rail[t.i(x, z)] = pass == 0;
                        }
                }
    }

    /**
     * Where the road proper begins behind an end: {x, z, level}; at the end itself, or on the far bank where the edge lies
     * in or close to water. Null at the sea.
     */
    private double[] start(End e, int sg) {
        if (e.edge < 0) return new double[]{e.x, e.z, e.y};
        double[] lv = edgeLevel(t, e, e.edge);
        e.y = lv[1] > 0 ? lv[0] : Math.round(2 * lv[0]) / 2.0;
        int dx = inward(e.edge, 0), dz = inward(e.edge, 2), xi = (int) Math.floor(e.x), zi = (int) Math.floor(e.z), k = bank(t, e, e.edge), T = t.w;
        e.open = k < 0 || k > 0 && bank(Terrain.tile(x0 - dx * T, z0 - dz * T), e, e.edge ^ 1) < 0;
        if (k < 0) return null;
        e.own = e.y;
        if (k == 0) return new double[]{e.x, e.z, e.y};
        e.heading = Math.atan2(dz * sg, dx * sg);
        double land = Math.round(t.mean(xi + dx * k, zi + dz * k, 1));
        if (e.open) return new double[]{e.x + dx * k, e.z + dz * k, land};
        e.wet = k;
        if (lv[1] == 0) {   // the edge is dry, the water comes after it
            int wl = Terrain.DRY;
            for (int j = 0; j <= k; j++) wl = Math.max(wl, t.wy[t.i(xi + dx * j, zi + dz * j)]);
            if (wl != Terrain.DRY) e.own = e.y = Math.max(e.y, wl + 1);
        }
        return new double[]{e.x + dx * k, e.z + dz * k, Math.max(land, e.y - k * 0.3)};
    }

    /** One step from an edge into its tile, along x (axis 0) or z (axis 2). */
    private static int inward(int edge, int axis) {
        return edge == axis ? 1 : edge == axis + 1 ? -1 : 0;
    }

    /** Blocks from a crossing straight into the tile on one side of it to the first ground clear of water; -1 at the sea and where there is none near. */
    static int bank(Terrain t, End e, int edge) {
        int dx = inward(edge, 0), dz = inward(edge, 2), x = Math.max(t.x0, Math.min(t.x0 + t.w - 1, (int) Math.floor(e.x))), z = Math.max(t.z0, Math.min(t.z0 + t.h - 1, (int) Math.floor(e.z)));
        short[] dw = t.waterDistance();
        for (int k = 0; k < 60; k++) {
            int c = t.i(x + dx * k, z + dz * k);
            if (t.sea[c]) return -1;
            if (dw[c] > (k == 0 ? 2 : 5)) return k;   // the crossing itself may lie on the bank
        }
        return -1;
    }
}
