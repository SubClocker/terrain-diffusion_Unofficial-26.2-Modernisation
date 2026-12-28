package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

/**
 * What stands by itself in the land on ground of its own: a monastery ({@link MonasteryStand}), a castle ({@link
 * CastleStand}). It is planned once on the finished ground, with the way from its gate to the road, and every chunk draws
 * its part. The roads were there first: where one crosses the ground, nothing is built on it.
 *
 * <p>Only the threads that make chunks ask for one ({@link Kept#of}); whoever keeps plants away looks at those that are there.
 */
abstract class LoneStand {
    /** Blocks round its ground that are looked at, for the way to the road. */
    static final int ROUND = 56;
    /** No wild tree within so many blocks of a building, as in the villages. */
    private static final int CLEAR = 12;

    private Overlay.Baked way = Overlay.Baked.NONE;
    /** Whether its way comes out on a road. */
    boolean met;
    /** The end of the road that leads here, or null: nobody comes by road. */
    SettlementIndex.Settlement end;
    /** The name and what it is, for a board beside the way near the gate; null: there is none. */
    String[] board;
    /** That way from the gate outwards, {x, z}; null where the gate is by the road, or none leads to it. */
    double[][] walk;
    /** The ground it looked at (n blocks each way), and which columns of it are in use: 2 built, planted or trodden, 1 too close for a tree. */
    private final int x0, z0, n;
    private final byte[] use;

    LoneStand(int x0, int z0, int n) {
        this.x0 = x0;
        this.z0 = z0;
        this.n = n;
        use = new byte[n * n];
    }

    /** Whether it is built on a column, or has planted or trodden it. */
    abstract boolean takes(int x, int z);

    /** What a way of its own costs over a column, beyond its length; infinite where none may lead. */
    float over(int x, int z) {
        return takes(x, z) ? Float.POSITIVE_INFINITY : 0.3f;
    }

    /** Has {@link #over} keep a way so many blocks farther off from what stands there; false when it does not. */
    boolean farther(int blocks) {
        return false;
    }

    /** Whether the middle of a way leads over nothing that is barred to it, but for the first blocks at the gate. */
    private boolean free(Route r, int gx, int gz) {
        for (int i = 0; i < r.n; i++) {
            int x = (int) Math.floor(r.x[i]), z = (int) Math.floor(r.z[i]);
            if (Math.max(Math.abs(x - gx), Math.abs(z - gz)) > 2 && takes(x, z) && over(x, z) == Float.POSITIVE_INFINITY) return false;
        }
        return true;
    }

    private Route find(Terrain t, int gx, int gz, double out, int bx, int bz, double in, Route.Params p) {
        return Route.find(t, p, gx + 0.5, gz + 0.5, out, bx + 0.5, bz + 0.5, in, (x, z) ->
                !t.in(x, z) || t.wet(x, z) || shut != null && shut[t.i(x, z)] ? Float.POSITIVE_INFINITY : Math.max(Math.abs(x - gx), Math.abs(z - gz)) > 2 ? over(x, z) : 0.3f);
    }

    /** What is built, in one chunk. */
    abstract void build(BlockSink w, int chunkX, int chunkZ);

    /** Its part of a chunk in its own frame. */
    boolean draw(BlockSink w, int chunkX, int chunkZ) {
        if (x0 >= (chunkX << 4) + 18 || z0 >= (chunkZ << 4) + 18 || x0 + n <= (chunkX << 4) - 2 || z0 + n <= (chunkZ << 4) - 2) return false;
        build(w, chunkX, chunkZ);
        way.draw(w, chunkX, chunkZ);
        return true;
    }

    private int use(int x, int z) {
        int a = x - x0, b = z - z0;
        return a < 0 || b < 0 || a >= n || b >= n ? 0 : use[b * n + a];
    }

    /** Marks what it takes, and what is too close for a wild tree: {@code bare} blocks round all of that, {@value #CLEAR} round a building. */
    void mark(Iterable<BuildingSite> sites, int bare) {
        for (int i = 0; i < use.length; i++) if (takes(x0 + i % n, z0 + i / n)) use[i] = 2;
        byte[] built = use.clone();
        for (int i = 0; i < built.length; i++) if (built[i] == 2) keep(i % n - bare, i / n - bare, i % n + bare + 1, i / n + bare + 1, bare);
        for (BuildingSite b : sites) keep(b.minX() - x0 - CLEAR, b.minZ() - z0 - CLEAR, b.minX() + b.sizeX() - x0 + CLEAR, b.minZ() + b.sizeZ() - z0 + CLEAR, CLEAR);
    }

    /** No wild tree from (a, b) up to before (c, d), its corners cut round by r. */
    private void keep(int a, int b, int c, int d, int r) {
        for (int z = Math.max(0, b); z < Math.min(n, d); z++)
            for (int x = Math.max(0, a); x < Math.min(n, c); x++) {
                int dx = Math.max(0, Math.max(a + r - x, x - c + 1 + r)), dz = Math.max(0, Math.max(b + r - z, z - d + 1 + r));
                if (use[z * n + x] == 0 && dx * dx + dz * dz <= r * r) use[z * n + x] = 1;
            }
    }

    // ------------------------------------------------------------------ roads

    /** The columns of a piece of ground that belong to a road. */
    static boolean[] roads(Terrain t) {
        boolean[] road = new boolean[t.w * t.h];
        if (!RoadNetwork.enabled()) return road;
        int T = Terrain.size();
        for (int tz = Math.floorDiv(t.z0, T) * T; tz < t.z0 + t.h; tz += T)
            for (int tx = Math.floorDiv(t.x0, T) * T; tx < t.x0 + t.w; tx += T) {
                RoadTile r = RoadTile.tile(tx, tz);
                if (r.kind == null) continue;
                for (int z = Math.max(tz, t.z0); z < Math.min(tz + T, t.z0 + t.h); z++)
                    for (int x = Math.max(tx, t.x0); x < Math.min(tx + T, t.x0 + t.w); x++) if (r.near(x, z, 1)) road[t.i(x, z)] = true;
            }
        return road;
    }

    /** The ground with that of the roads taken out of it; the same where none crosses. */
    static Monasteries.Ground without(Monasteries.Ground g, Terrain t, boolean[] road) {
        return without(g, t, road, 2);
    }

    /** The same, but where more than {@code most} may be done with the ground it stays as it is. */
    static Monasteries.Ground without(Monasteries.Ground g, Terrain t, boolean[] road, int most) {
        byte[] use = null;
        for (int i = 0; i < road.length; i++) {
            if (!road[i]) continue;
            int at = g.at(t.x0 + i % t.w, t.z0 + i / t.w);
            if (at < 0 || g.use()[at] == 0 || g.use()[at] > most) continue;
            if (use == null) use = g.use().clone();
            use[at] = 0;
        }
        return use == null ? g : new Monasteries.Ground(g.x0(), g.z0(), g.step(), g.columns(), g.rows(), g.y(), use);
    }

    /** Where its road ends ({x, z}), null when that is not known; and blocks round that. The way goes there, though the road may come nearer in a bend before it. */
    int[] meets;
    private static final int END = 5;
    /** Columns no way may cross while one is looked for, or null. */
    private boolean[] shut;

    /**
     * A way on from (gx, gy, gz), heading out as (ox, oz) says: to the road when one is near, else some way towards (px, pz),
     * as far as it is trodden.
     *
     * @param p how it is laid; without bridges
     */
    void way(Terrain t, boolean[] road, int gx, int gy, int gz, double ox, double oz, double px, double pz, Route.Params p, Paving.Kind kind, Palette pal, long seed) {
        double len = Math.max(1, Math.hypot(px - gx, pz - gz)), least = 1e9;
        int bx = 0, bz = 0;
        boolean to = false;
        for (int z = t.z0 + 6; z < t.z0 + t.h - 6; z += 2)
            for (int x = t.x0 + 6; x < t.x0 + t.w - 6; x += 2) {
                int i = t.i(x, z);
                double dx = x - gx, dz = z - gz, d = Math.hypot(dx, dz), ahead = dx * ox + dz * oz;
                if (t.wy[i] != Terrain.DRY || d < (road[i] ? 1 : 10) || takes(x, z)) continue;
                double c = road[i] ? d - (meets != null && Math.max(Math.abs(x - meets[0]), Math.abs(z - meets[1])) <= END ? 2000 : 1000) : d < 36 || d > 64 || ahead < 0 ? 1e9 : -(dx * (px - gx) + dz * (pz - gz)) / len - 0.4 * ahead + 3 * Math.abs(t.g[i] - gy);
                if (c >= least) continue;
                least = c;
                bx = x;
                bz = z;
                to = road[i];
            }
        if (least > 1e8) return;
        met = to;
        if (to && Math.hypot(bx - gx, bz - gz) < 4) return;   // it stands on the road already
        if (least < -1500) {   // (not along the road, or its last blocks would lead nowhere)
            shut = road.clone();
            for (int z = meets[1] - END - 2; z <= meets[1] + END + 2; z++) for (int x = meets[0] - END - 2; x <= meets[0] + END + 2; x++) if (t.in(x, z)) shut[t.i(x, z)] = false;
            boolean there = way(t, road, gx, gz, Math.atan2(oz, ox), bx, bz, Double.NaN, true, p, kind, pal, seed);
            shut = null;
            if (there) return;
        }
        met = way(t, road, gx, gz, Math.atan2(oz, ox), bx, bz, Double.NaN, to, p, kind, pal, seed) && to;
    }

    /**
     * Lays a way from (gx, gz) to (bx, bz), setting out and arriving in the directions given; false when there is none.
     *
     * @param ends whether something is there; one that only leads towards the land grows over by and by
     */
    boolean way(Terrain t, boolean[] road, int gx, int gz, double out, int bx, int bz, double in, boolean ends, Route.Params p, Paving.Kind kind, Palette pal, long seed) {
        Layout l = new Layout(t);
        p.maxSpan = p.maxGap = 0;
        p.most = 9 * Math.hypot(bx - gx, bz - gz) + 150;
        Route r = null;
        for (int k = 0; k < 3; k++) {   // (between the points where the ground is looked at a way may still cut a corner)
            if (k > 0 && !farther(k)) break;
            Route q = find(t, gx, gz, out, bx, bz, in, p);
            if (q != null && (r == null || free(q, gx, gz))) r = q;
            if (q == null || r == q && free(q, gx, gz)) break;
        }
        farther(0);
        if (r == null) return false;
        r.grade(t, Double.NaN, Double.NaN);
        int end = r.n - 1;
        if (ends) while (end > 4 && road[t.near((int) Math.floor(r.x[end]), (int) Math.floor(r.z[end]))]) end--;
        else end = (int) (0.72 * r.n);
        Paving.Stones st = Paving.Stones.of(Things.works(pal));
        Paving.way(l, r, new Paving.Style(ends ? kind : Paving.Kind.TRAIL, p.half, false, false, 0.75, Math.max(0, Math.min(1, pal.wet())), st, Things.works(pal), seed), 0, end, Layout.STREET, 3);
        for (int i = end + 1; !ends && i < r.n; i++) {
            int x = (int) Math.floor(r.x[i]), z = (int) Math.floor(r.z[i]);
            if (l.at(x, z) != Layout.NONE || SettlementIndex.unit(SettlementIndex.mix(seed, x, z)) > 1 - (i - end) / (double) (r.n - end)) continue;
            l.claim(x, z, Layout.VERGE, 2 * t.ground(x, z), 3);
            l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
        }
        if (board != null) board(l, r, 4, Math.min(24, end), p.half, board, pal, road, this::takes);
        for (int i = 0; i < l.kind.length; i++) {
            if (l.kind[i] == Layout.NONE) continue;
            if (road[i] || takes(t.x0 + i % t.w, t.z0 + i / t.w)) l.clear(i);   // the road's own ground stays the road's
            else use[i] = 2;
        }
        l.smooth(24);
        Earthworks.run(l, Things.works(pal), seed, false, false);
        l.emit();
        way = l.o.bake();
        if (ends) walk = new double[][]{java.util.Arrays.copyOf(r.x, end + 1), java.util.Arrays.copyOf(r.z, end + 1)};
        return true;
    }

    /**
     * The way from the gate of the monastery or the castle at the end of a road out to it, {x, z} in its own frame; null as
     * long as none is known. Never waits. In land that is finished nobody plans it again: then it is as it was written down.
     */
    static double[][] walk(SettlementIndex.Settlement end) {
        double[][] w = RoadBook.walk(end);
        if (w != null) return w;
        long id = end.id() << 8 >> 8;   // (without its mark)
        LoneStand s = CastleRoads.is(end) ? CastleStand.peek(id) : MonasteryRoads.is(end) ? MonasteryStand.peek(id) : null;
        return s == null ? null : s.walk;
    }

    /** Takes a layout with everything on it for its own, in place of a way. */
    void lay(Layout l, Terrain t) {
        for (int i = 0; i < l.kind.length; i++) if (l.kind[i] != Layout.NONE || l.taken(t.x0 + i % t.w, t.z0 + i / t.w)) use[i] = 2;
        l.emit();
        way = l.o.bake();
    }

    /** Columns that are somebody's already. */
    interface Taken { boolean at(int x, int z); }

    /**
     * The board beside the way, read by who comes up it: at the first place with room, from step {@code from} of the way on, which
     * begins at the gate, to step {@code to}. False where there is none.
     *
     * @param road the columns of roads, or null
     */
    static boolean board(Layout l, Route r, int from, int to, double half, String[] text, Palette pal, boolean[] road, Taken taken) {
        Terrain t = l.t;
        for (int i = Math.min(from, to); i <= to; i += 2) {
            double h = r.heading(i);
            for (double off = half + 1.4; off < half + 4; off += 0.7)
                for (int side = -1; side <= 1; side += 2) {
                    int x = (int) Math.floor(r.x[i] - Math.sin(h) * side * off), z = (int) Math.floor(r.z[i] + Math.cos(h) * side * off);
                    net.minecraft.core.Direction f = Things.dir(h);
                    int sx = x + f.getStepX(), sz = z + f.getStepZ();
                    if (!t.in(x - 2, z - 2) || !t.in(x + 2, z + 2) || t.wet(x, z) || road != null && road[t.i(x, z)] || taken.at(x, z) || taken.at(sx, sz) || !l.free(x, z) || l.taken(x, z) || !l.free(sx, sz)) continue;
                    int y = t.ground(x, z);
                    if (Math.abs(y - r.y[i]) > 1.6 || t.ground(sx, sz) > y + 1) continue;
                    Things.nameBoard(l, x, z, y, f, text[0], text[1], pal);
                    return true;
                }
        }
        return false;
    }

    /** Whether a chunk lies within so many blocks each way of (x, z), or so close that trees in it would be kept away from there. */
    static boolean reaches(int x, int z, int half, int chunkX, int chunkZ) {
        return Math.max(Math.abs((chunkX << 4) + 8 - x), Math.abs((chunkZ << 4) + 8 - z)) <= half + 24;
    }

    /** A footpath of a width. */
    static Route.Params path(double half) {
        Route.Params p = RoadTile.params(RoadNetwork.PATH);
        p.half = half;
        return p;
    }

    // ------------------------------------------------------------------ those that are there

    /** How many plans have broken off with an error since the game started; for the checks. */
    static final java.util.concurrent.atomic.AtomicInteger BROKEN = new java.util.concurrent.atomic.AtomicInteger();

    /** The stands of one sort that have been planned, by their id. */
    static final class Kept<S extends LoneStand> {
        private static final int MOST = 24;

        private record Seen(LoneStand stand, long id, int shift) {
        }

        private final ConcurrentHashMap<Long, Shared<S>> all = new ConcurrentHashMap<>();
        private final String what;
        private volatile Seen[] seen = new Seen[0];

        Kept(String what) {
            this.what = what;
        }

        synchronized void clear() {
            all.clear();
            seen = new Seen[0];
        }

        /**
         * The one with this id in its own frame, planned now if it is not there; null where nothing found room. Null too,
         * with {@link SettlementIndex#missed}, where the plan lacked something of the ground, the roads or the houses, as when the
         * world is being closed: nothing of that is kept, and it is planned again for the next who asks.
         *
         * @param world the opened world it was found in
         * @param shift how far west of the caller's frame its own lies
         * @param none  is told once that nothing did, which is written down for good
         */
        S of(long id, int world, int shift, Supplier<S> plan, Runnable none) {
            Shared<S> f = all.get(id);
            if (f == null) {
                Home h = Home.now();
                if (world != h.world()) {   // one of a world that is closed
                    SettlementIndex.miss();
                    return null;
                }
                Shared<S> mine = new Shared<>();
                f = h.put(all, id, mine);
                if (f == mine) {
                    int before = RoadNetwork.misses();
                    S s = null;
                    boolean known = false;
                    try {
                        s = plan.get();
                        known = RoadNetwork.misses() == before && h.still();
                        if (known && s == null) none.run();
                        else if (known && s.end != null) RoadBook.note(h, s.end, s.walk);   // (not where a road was left out)
                    } catch (RuntimeException e) {
                        known = false;
                        if (!LocalTerrainProvider.letGo()) BROKEN.incrementAndGet();
                        if (!LocalTerrainProvider.letGo()) LoggerFactory.getLogger(LoneStand.class).warn("Planning the {} {} failed", what, id, e);
                    } finally {
                        if (!known) all.remove(id, mine);
                        mine.done(known ? s : null, !known);
                    }
                }
            }
            S s = f.join();
            if (f.again()) return of(id, world, shift, plan, none);
            if (s != null) see(new Seen(s, id, shift), world);
            else if (all.get(id) != f) SettlementIndex.miss();   // it was given up, by whichever thread
            return s;
        }

        /** The one with this id if it is there already; never waits. */
        S peek(long id) {
            CompletableFuture<S> f = all.get(id);
            return f == null ? null : f.getNow(null);
        }

        private void see(Seen s, int world) {
            for (Seen o : seen) if (o.equals(s)) return;
            synchronized (this) {
                if (world != Home.now().world()) return;
                Seen[] old = seen;
                for (Seen o : old) if (o.equals(s)) return;
                int from = old.length >= MOST ? 1 : 0;
                if (from == 1) all.remove(old[0].id);
                Seen[] now = new Seen[old.length - from + 1];
                System.arraycopy(old, from, now, 0, old.length - from);
                now[now.length - 1] = s;
                seen = now;
            }
        }

        /** Whether plants have to keep off block (x, z), as far as these are known; trees keep farther away. */
        boolean keepsOff(int x, int z, boolean tree) {
            for (Seen s : seen) if (s.stand.use(x - s.shift, z) >= (tree ? 1 : 2)) return true;
            return false;
        }
    }
}
