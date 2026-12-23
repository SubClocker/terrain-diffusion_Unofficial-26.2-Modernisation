package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

/**
 * A monastery as it stands in the world. {@link Monasteries} says where and on what ground, {@link MonasteryPlan} what is
 * built; here it is planned once on the finished ground, with the way from its gate to the road, and every chunk draws its
 * part. The roads were there first: where one crosses the ground, nothing is built on it.
 *
 * <p>Only the threads that make chunks ask for one ({@link #draw}); whoever keeps trees away looks at those that are there.
 */
final class MonasteryStand {
    /** Blocks round its ground that are looked at, for the way to the road. */
    private static final int ROUND = 56, MOST = 24;
    /** No wild tree within so many blocks of a building, as in the villages. */
    private static final int CLEAR = 12;
    private static final MonasteryStand NONE = new MonasteryStand(null, 0, 0, 0);

    private record Seen(MonasteryStand stand, long id, int shift) {
    }

    private static final ConcurrentHashMap<Long, CompletableFuture<MonasteryStand>> CACHE = new ConcurrentHashMap<>();
    private static volatile Seen[] seen = new Seen[0];

    final MonasteryPlan plan;
    private Overlay.Baked way = Overlay.Baked.NONE;
    /** The ground it looked at (n blocks each way), and which columns of it are in use: 2 built, planted or trodden, 1 too close for a tree. */
    private final int x0, z0, n;
    private final byte[] use;

    private MonasteryStand(MonasteryPlan plan, int x0, int z0, int n) {
        this.plan = plan;
        this.x0 = x0;
        this.z0 = z0;
        this.n = n;
        use = new byte[n * n];
    }

    static synchronized void clear() {
        CACHE.clear();
        seen = new Seen[0];
    }

    // ------------------------------------------------------------------ for the chunks

    /** Plans the monasteries that may reach into a chunk, or keep trees out of it or its neighbours; {@link #draw} draws them. */
    static List<Monasteries.Standing> near(int chunkX, int chunkZ) {
        List<Monasteries.Standing> l = Monasteries.standing((chunkX << 4) + 8, (chunkZ << 4) + 8, ROUND + 40);
        for (Monasteries.Standing s : l) of(s);
        return l;
    }

    static boolean draw(List<Monasteries.Standing> near, BlockSink sink, int chunkX, int chunkZ) {
        boolean any = false;
        for (Monasteries.Standing s : near) {
            MonasteryStand m = of(s);
            if (m != NONE) any |= m.draw(SettlementPlacer.at(sink, s.shift()), (chunkX << 4) - s.shift() >> 4, chunkZ);
        }
        return any;
    }

    /** Its part of a chunk in its own frame. */
    boolean draw(BlockSink w, int chunkX, int chunkZ) {
        if (x0 >= (chunkX << 4) + 18 || z0 >= (chunkZ << 4) + 18 || x0 + n <= (chunkX << 4) - 2 || z0 + n <= (chunkZ << 4) - 2) return false;
        plan.draw(w, chunkX, chunkZ);
        way.draw(w, chunkX, chunkZ);
        return true;
    }

    /** Whether plants have to keep off block (x, z), as far as the monasteries are known; trees keep three blocks from all and {@value #CLEAR} from a building. */
    static boolean keepsOff(int x, int z, boolean tree) {
        for (Seen s : seen) if (s.stand.use(x - s.shift, z) >= (tree ? 1 : 2)) return true;
        return false;
    }

    private int use(int x, int z) {
        int a = x - x0, b = z - z0;
        return a < 0 || b < 0 || a >= n || b >= n ? 0 : use[b * n + a];
    }

    /** What stands for a monastery in its own frame; {@link #NONE} where nothing found room. */
    static MonasteryStand of(Monasteries.Standing at) {
        long id = at.site().of().id();
        CompletableFuture<MonasteryStand> f = CACHE.get(id);
        if (f == null) {
            CompletableFuture<MonasteryStand> mine = new CompletableFuture<>();
            f = CACHE.putIfAbsent(id, mine);
            if (f == null) {
                f = mine;
                MonasteryStand s = NONE;
                try {
                    s = build(at.site());
                    if (s == NONE) Monasteries.none(at.site().of());
                } catch (RuntimeException e) {
                    CACHE.remove(id, mine);
                    LoggerFactory.getLogger(MonasteryStand.class).warn("Building the monastery at {}, {} failed", at.site().x(), at.site().z(), e);
                } finally {
                    mine.complete(s);
                }
            }
        }
        MonasteryStand s = f.join();
        if (s != NONE) see(new Seen(s, id, at.shift()));
        return s;
    }

    private static void see(Seen s) {
        for (Seen o : seen) if (o.equals(s)) return;
        synchronized (MonasteryStand.class) {
            Seen[] old = seen;
            for (Seen o : old) if (o.equals(s)) return;
            int from = old.length >= MOST ? 1 : 0;
            if (from == 1) CACHE.remove(old[0].id);
            Seen[] now = new Seen[old.length - from + 1];
            System.arraycopy(old, from, now, 0, old.length - from);
            now[now.length - 1] = s;
            seen = now;
        }
    }

    // ------------------------------------------------------------------ on the ground

    static MonasteryStand build(Monasteries.Site s) {
        int r = s.radius() + ROUND;
        Terrain t = Terrain.box(s.x() - r, s.z() - r, 2 * r, 2 * r);
        boolean[] road = roads(t);
        Palette pal = LightStand.palette(t, s.of().near().s());
        MonasteryPlan plan = MonasteryPlan.of(without(s, t, road), pal, t);
        if (plan == null) return NONE;
        MonasteryStand m = new MonasteryStand(plan, t.x0, t.z0, 2 * r);
        m.way(t, road, s, pal);
        for (int i = 0; i < m.use.length; i++) {
            int x = t.x0 + i % t.w, z = t.z0 + i / t.w;
            if (plan.takes(x, z) || plan.fields(x, z)) m.use[i] = 2;
        }
        byte[] built = m.use.clone();
        for (int i = 0; i < built.length; i++) if (built[i] == 2) m.keep(i % m.n - 3, i / m.n - 3, i % m.n + 4, i / m.n + 4, 9);
        for (BuildingSite b : plan.sites)
            m.keep(b.minX() - t.x0 - CLEAR, b.minZ() - t.z0 - CLEAR, b.minX() + b.sizeX() - t.x0 + CLEAR, b.minZ() + b.sizeZ() - t.z0 + CLEAR, CLEAR);
        return m;
    }

    /** No wild tree from (a, b) up to before (c, d), its corners cut round by r. */
    private void keep(int a, int b, int c, int d, int r) {
        for (int z = Math.max(0, b); z < Math.min(n, d); z++)
            for (int x = Math.max(0, a); x < Math.min(n, c); x++) {
                int dx = Math.max(0, Math.max(a + r - x, x - c + 1 + r)), dz = Math.max(0, Math.max(b + r - z, z - d + 1 + r));
                if (use[z * n + x] == 0 && dx * dx + dz * dz <= r * r) use[z * n + x] = 1;
            }
    }

    private static boolean[] roads(Terrain t) {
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

    /** The site with the ground of the roads taken out of it. */
    private static Monasteries.Site without(Monasteries.Site s, Terrain t, boolean[] road) {
        Monasteries.Ground g = s.ground();
        byte[] use = null;
        for (int i = 0; i < road.length; i++) {
            if (!road[i]) continue;
            int at = g.at(t.x0 + i % t.w, t.z0 + i / t.w);
            if (at < 0 || g.use()[at] == 0) continue;
            if (use == null) use = g.use().clone();
            use[at] = 0;
        }
        return use == null ? s : s.on(new Monasteries.Ground(g.x0(), g.z0(), g.step(), g.columns(), g.rows(), g.y(), use));
    }

    /** From the gate to the road when one is near, else some way towards the settlement it belongs to, as far as it is trodden. */
    private void way(Terrain t, boolean[] road, Monasteries.Site s, Palette pal) {
        MonasteryPlan.Gate g = plan.gate();
        if (g == null) return;
        double px = s.of().near().x() - g.x(), pz = s.of().near().s().z() - g.z(), len = Math.max(1, Math.hypot(px, pz)), least = 1e9;
        int bx = 0, bz = 0;
        boolean to = false;
        for (int z = t.z0 + 6; z < t.z0 + t.h - 6; z += 2)
            for (int x = t.x0 + 6; x < t.x0 + t.w - 6; x += 2) {
                int i = t.i(x, z);
                double dx = x - g.x(), dz = z - g.z(), d = Math.hypot(dx, dz), ahead = dx * g.out().getStepX() + dz * g.out().getStepZ();
                if (t.wy[i] != Terrain.DRY || d < 10 || plan.takes(x, z) || plan.fields(x, z)) continue;
                double c = road[i] ? d - 1000 : d < 36 || d > 64 || ahead < 0 ? 1e9 : -(dx * px + dz * pz) / len - 0.4 * ahead + 3 * Math.abs(t.g[i] - g.y());
                if (c >= least) continue;
                least = c;
                bx = x;
                bz = z;
                to = road[i];
            }
        if (least > 1e8) return;
        final boolean ends = to;
        Layout l = new Layout(t);
        Route.Params p = RoadTile.params(RoadNetwork.PATH);
        p.half = plan.size < 2 ? 0.6 : plan.size < 4 ? 1.1 : 1.6;
        p.maxSpan = p.maxGap = 0;
        p.most = 9 * Math.hypot(bx - g.x(), bz - g.z()) + 150;
        Route r = Route.find(t, p, g.x() + 0.5, g.z() + 0.5, Math.atan2(g.out().getStepZ(), g.out().getStepX()), bx + 0.5, bz + 0.5, Double.NaN, (x, z) ->
                !t.in(x, z) || t.wet(x, z) || (plan.takes(x, z) || plan.fields(x, z)) && Math.max(Math.abs(x - g.x()), Math.abs(z - g.z())) > 2 ? Float.POSITIVE_INFINITY : 0.3f);
        if (r == null) return;
        r.grade(t, Double.NaN, Double.NaN);
        int end = r.n - 1;
        if (ends) while (end > 4 && road[t.near((int) Math.floor(r.x[end]), (int) Math.floor(r.z[end]))]) end--;
        else end = (int) (0.72 * r.n);
        Paving.Stones st = Paving.Stones.of(Things.works(pal));
        Paving.way(l, r, new Paving.Style(ends && plan.size > 1 ? Paving.Kind.EARTH : Paving.Kind.TRAIL, p.half, false, false, 0.75, Math.max(0, Math.min(1, pal.wet())), st, Things.works(pal), s.of().seed()), 0, end, Layout.STREET, 3);
        // one that only leads towards the land grows over by and by
        for (int i = end + 1; !ends && i < r.n; i++) {
            int x = (int) Math.floor(r.x[i]), z = (int) Math.floor(r.z[i]);
            if (l.at(x, z) != Layout.NONE || SettlementIndex.unit(SettlementIndex.mix(s.of().seed(), x, z)) > 1 - (i - end) / (double) (r.n - end)) continue;
            l.claim(x, z, Layout.VERGE, 2 * t.ground(x, z), 3);
            l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
        }
        for (int i = 0; i < l.kind.length; i++) {
            if (l.kind[i] == Layout.NONE) continue;
            if (road[i] || plan.takes(t.x0 + i % t.w, t.z0 + i / t.w)) l.clear(i);   // the road's own ground stays the road's
            else use[i] = 2;
        }
        l.smooth(24);
        Earthworks.run(l, Things.works(pal), s.of().seed(), false, false);
        l.emit();
        way = l.o.bake();
    }
}
