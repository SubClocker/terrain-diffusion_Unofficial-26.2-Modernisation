package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.LightPlan;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

/**
 * A light by itself on the coast as it stands in the world: the tower with the keeper's house and yard, a landing on the
 * sheltered side, and the footpaths that lead from the door to the landing and towards the land. {@link CoastLights} says
 * where, {@link LightPlan} what is built; here it is fitted to the finished ground, once, and every chunk draws its part.
 *
 * <p>Only the threads that make chunks ask for one ({@link #draw}); whoever keeps trees away looks at those that are there.
 */
final class LightStand {
    /** Blocks round the tower that are looked at, and how far a landing may lie. */
    static final int BOX = 112;
    private static final int LANDING = 96;
    /** No wild tree within so many blocks of a building, as in the villages. */
    private static final int CLEAR = 12;
    /** A chunk asks for the lights whose ground, or whose clearing in a wood, may reach into it or its neighbours. */
    private static final int REACH = (int) (1.42 * BOX) + 40, MOST = 48;
    private static final LightStand NONE = new LightStand(0, 0);

    /** A light and where whoever draws it sees it. */
    private record Seen(LightStand stand, long id, int shift) {
    }

    private static final ConcurrentHashMap<Long, Shared<LightStand>> CACHE = WorldCaches.kept(new ConcurrentHashMap<>());
    private static volatile Seen[] seen = new Seen[0];

    static {
        WorldCaches.also(LightStand.class, "seen", LightStand::clear);
    }

    final List<BuildingSite> sites = new ArrayList<>();
    private Overlay.Baked work = Overlay.Baked.NONE;
    /** The ground it looked at, and which columns of it are in use: 2 built or trodden, 1 too close for a tree. */
    private final int x0, z0;
    private byte[] use = new byte[0];

    private LightStand(int x0, int z0) {
        this.x0 = x0;
        this.z0 = z0;
    }

    static synchronized void clear() {
        CACHE.clear();
        seen = new Seen[0];
    }

    // ------------------------------------------------------------------ for the chunks

    /** Makes the lights that may reach into a chunk; {@link #draw} draws them. */
    static List<CoastLights.Alone> near(int chunkX, int chunkZ) {
        List<CoastLights.Alone> l = CoastLights.alone((chunkX << 4) + 8, (chunkZ << 4) + 8, REACH);
        for (CoastLights.Alone a : l) of(a);
        return l;
    }

    /** What is built for one of {@link #near}: the tower's site first. */
    static List<BuildingSite> standing(CoastLights.Alone a) {
        return of(a).sites;
    }

    static boolean draw(List<CoastLights.Alone> near, BlockSink sink, int chunkX, int chunkZ) {
        boolean any = false;
        for (CoastLights.Alone a : near) {
            LightStand s = of(a);
            any |= s.draw(SettlementPlacer.at(sink, a.shift()), (chunkX << 4) - a.shift() >> 4, chunkZ);
        }
        return any;
    }

    /** Its part of a chunk in its own frame. */
    boolean draw(BlockSink w, int chunkX, int chunkZ) {
        boolean any = false;
        for (BuildingSite b : sites)
            if (SettlementPlacer.touches(b, chunkX << 4, chunkZ << 4)) {
                BuildingCatalogue.place(b, new Paving.Mason(w));
                any = true;
            }
        if (!work.touches(chunkX, chunkZ)) return any;
        work.draw(w, chunkX, chunkZ);
        return true;
    }

    /** Whether plants have to keep off block (x, z), as far as the lights are known; trees keep three blocks from a path and {@value #CLEAR} from a building. */
    static boolean keepsOff(int x, int z, boolean tree) {
        for (Seen s : seen) if (s.stand.use(x - s.shift, z) >= (tree ? 1 : 2)) return true;
        return false;
    }

    private int use(int x, int z) {
        int a = x - x0, b = z - z0, n = 2 * BOX;
        return a < 0 || b < 0 || a >= n || b >= n || use.length == 0 ? 0 : use[b * n + a];
    }

    private static LightStand of(CoastLights.Alone a) {
        CoastLights.Light light = a.site().light();
        long id = light.id();
        Shared<LightStand> f = CACHE.get(id);
        if (f == null) {
            Home h = Home.now();
            if (light.world() != h.world()) return NONE;   // a light of a world that is closed
            Shared<LightStand> mine = new Shared<>();
            f = h.put(CACHE, id, mine);
            if (f == mine) {
                LightStand s = NONE;
                int before = RoadNetwork.misses();
                boolean less = true;
                try {
                    s = build(a.site());
                    less = RoadNetwork.misses() != before || !h.still();
                    if (less) CACHE.remove(id, mine);   // the houses and roads it keeps off are not all known
                    else if (s == NONE) CoastLights.built(a.site().light(), null);
                } catch (RuntimeException e) {
                    CACHE.remove(id, mine);
                    if (!LocalTerrainProvider.letGo()) LoneStand.BROKEN.incrementAndGet();
                    if (!LocalTerrainProvider.letGo()) LoggerFactory.getLogger(LightStand.class).warn("Building the light at {}, {} failed", a.site().x(), a.site().z(), e);
                } finally {
                    mine.done(s, less);
                }
            }
        }
        LightStand s = f.join();
        if (f.again()) return of(a);
        if (CACHE.get(id) != f) SettlementIndex.miss();   // whoever made it, not all was known
        if (s != NONE) see(new Seen(s, id, a.shift()), light);
        return s;
    }

    private static void see(Seen s, CoastLights.Light light) {
        for (Seen o : seen) if (o.equals(s)) return;
        synchronized (LightStand.class) {
            if (!light.current()) return;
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

    /** The light on the finished ground; {@link #NONE} where a village or a road has taken the place, or no sea is near. */
    static LightStand build(CoastLights.Site s) {
        LightStand h = new LightStand(s.x() - BOX, s.z() - BOX);
        Terrain t = Terrain.box(h.x0, h.z0, 2 * BOX, 2 * BOX);
        int before = RoadNetwork.misses();
        boolean[] full = taken(t);
        boolean all = RoadNetwork.misses() == before;   // else it may have to stand elsewhere, and that is not written down
        int sea = Integer.MIN_VALUE;   // topmost block of water
        for (int i = 0; i < t.sea.length && sea == Integer.MIN_VALUE; i++) if (t.sea[i]) sea = t.wy[i] - 1;
        if (sea == Integer.MIN_VALUE) return NONE;   // what looked like the sea at 30 m a pixel is a dry flat at its level
        int[] at = foot(t, full, s, sea);
        if (at == null) return NONE;
        CoastLights.Light l = s.light();
        Palette pal = palette(t, l.port().s());
        LightPlan.Kind kind = switch (s.kind()) {
            case ROCK -> LightPlan.Kind.ROCK;
            case BEACON -> LightPlan.Kind.BEACON;
            default -> LightPlan.Kind.HEADLAND;
        };
        boolean landing = s.landing() && Math.max(Math.abs(s.landX() - s.x()), Math.abs(s.landZ() - s.z())) <= LANDING;
        // where the house or the landing would stand in something else, the light stands without
        for (int k = 0; k < 3; k++) {
            boolean house = k < 2 && (s.houseX() != s.x() || s.houseZ() != s.z()), land = landing && k == 0;
            h.sites.clear();
            h.sites.addAll(LightPlan.sites(new LightPlan.Ask(kind, at[0], at[1], s.height(), house ? s.houseX() : at[0], house ? s.houseZ() : at[1], land, s.landX(), s.landZ(), 0,
                    l.wealth(), SettlementIndex.unit(SettlementIndex.mix(l.seed(), 31, 7)) < 0.15, l.seed()), pal, t::ground, sea));
            boolean fits = true;
            for (BuildingSite b : h.sites) fits &= fits(t, full, b, b.type() == BuildingType.LANDING || kind == LightPlan.Kind.ROCK);
            if (fits) {
                h.paths(t, full, s, pal, sea);
                if (all && (at[0] != s.x() || at[1] != s.z())) CoastLights.built(l, new CoastLights.Site(l, s.kind(), at[0], at[1], s.height(), s.houseX(), s.houseZ(), s.landX(), s.landZ(), s.landing(), s.path(), s.lamp()));
                return h;
            }
        }
        return NONE;
    }

    /** What villages, their farms and roads have taken of the ground, with a little room round it. */
    private static boolean[] taken(Terrain t) {
        boolean[] full = new boolean[t.w * t.h];
        int T = Terrain.size(), mx = t.x0 + BOX, mz = t.z0 + BOX;
        for (SettlementIndex.Placed pl : SettlementPlacer.near(mx, mz, BOX + 8)) {
            SettlementPlan p = SettlementPlanner.plan(pl.s());
            if (p.rejected) continue;
            Set<Homestead> farms = new HashSet<>();
            for (int z = t.z0; z < t.z0 + t.h; z += 16) for (int x = t.x0; x < t.x0 + t.w; x += 16) farms.addAll(p.land.steads(p, x & ~15, z & ~15, pl.shiftX()));
            for (int i = 0; i < full.length; i++) {
                int x = t.x0 + i % t.w, z = t.z0 + i / t.w;
                if (!full[i]) full[i] = p.builtNear(x - pl.shiftX(), z, 2);
                for (Homestead h : farms) full[i] |= h.takes(x, z);
            }
        }
        if (RoadNetwork.enabled())
            for (int tz = Math.floorDiv(t.z0, T) * T; tz < t.z0 + t.h; tz += T)
                for (int tx = Math.floorDiv(t.x0, T) * T; tx < t.x0 + t.w; tx += T) {
                    RoadTile r = RoadTile.tile(tx, tz);
                    if (r.kind == null) continue;
                    for (int z = Math.max(tz, t.z0); z < Math.min(tz + T, t.z0 + t.h); z++)
                        for (int x = Math.max(tx, t.x0); x < Math.min(tx + T, t.x0 + t.w); x++) if (r.near(x, z, 1)) full[t.i(x, z)] = true;
                }
        return full;
    }

    /** The column under the lamp: the one asked for, or the nearest that is dry and free, within ten blocks. */
    private static int[] foot(Terrain t, boolean[] full, CoastLights.Site s, int sea) {
        int[] best = null;
        int least = 101;
        for (int dz = -10; dz <= 10; dz++)
            for (int dx = -10; dx <= 10; dx++) {
                int d = dx * dx + dz * dz, x = s.x() + dx, z = s.z() + dz, i = t.i(x, z);
                if (d >= least || t.wy[i] != Terrain.DRY || t.g[i] < sea + 2 || full[i]) continue;
                least = d;
                best = new int[]{x, z};
            }
        return best;
    }

    private static boolean fits(Terrain t, boolean[] full, BuildingSite b, boolean water) {
        int wet = 0;
        for (int z = b.minZ(); z < b.minZ() + b.sizeZ(); z++)
            for (int x = b.minX(); x < b.minX() + b.sizeX(); x++) {
                if (!t.in(x - 2, z - 2) || !t.in(x + 2, z + 2)) return false;
                int i = t.i(x, z);
                if (full[i]) return false;
                if (t.wy[i] != Terrain.DRY && !t.sea[i]) return false;   // no river or pond through the yard
                if (t.wy[i] != Terrain.DRY) wet++;
            }
        return water || wet < 0.45 * b.sizeX() * b.sizeZ();
    }

    /** The style of the settlement something by itself belongs to, on the ground of a box. */
    static Palette palette(Terrain t, SettlementIndex.Settlement p) {
        Map<Short, Integer> n = new HashMap<>();
        for (int i = 0; i < t.g.length; i += 5) {
            if (t.wy[i] != Terrain.DRY) continue;
            TDBiome b = TDBiome.byId(t.biome[i] & 0x3FFF);
            if (b == null || b.ocean || b.base().path.contains("beach") || b.base().path.contains("cliff")) continue;
            n.merge((short) (t.biome[i] & 0x3FFF), 1, Integer::sum);
        }
        short most = -1;
        for (Map.Entry<Short, Integer> e : n.entrySet()) if (most < 0 || e.getValue() > n.get(most) || e.getValue().equals(n.get(most)) && e.getKey() < most) most = e.getKey();
        float[] c = SiteClimate.at(p.x() + 0.5, p.z() + 0.5, SettlementIndex.coarseBlocks());
        float tAnn = c != null ? c[1] : 10f, warm = c != null ? c[1] + c[2] : 18f, hi = c != null ? c[4] : 1f;
        double m = 30.0 / SettlementIndex.scale();
        return Palette.of(most < 0 ? null : TDBiome.byId(most), tAnn, warm, hi, (float) SettlementIndex.unit(SettlementIndex.mix(p.seed(), 41, 3)), RockCountry.around(p.x() * m, p.z() * m), true);
    }

    // ------------------------------------------------------------------ footpaths

    private void paths(Terrain t, boolean[] full, CoastLights.Site s, Palette pal, int sea) {
        Layout l = new Layout(t);
        for (BuildingSite b : sites)
            for (int z = b.minZ(); z < b.minZ() + b.sizeZ(); z++)
                for (int x = b.minX(); x < b.minX() + b.sizeX(); x++) l.claim(x, z, Layout.THING, 2 * t.ground(x, z), 1);
        if (s.kind() != CoastLights.Kind.ROCK) {
            int[] door = door(sites.get(0));
            // down to the landing; where no path can lead there nobody lands
            if (sites.size() > 1 && !path(l, t, full, door, door(sites.get(1)), s, pal, 2)) {
                BuildingSite b = sites.remove(1);
                for (int z = b.minZ(); z < b.minZ() + b.sizeZ(); z++) for (int x = b.minX(); x < b.minX() + b.sizeX(); x++) l.clear(t.i(x, z));
            }
            int[] to = inland(t, full, door, s, sea);
            if (to != null) path(l, t, full, door, to, s, pal, 3);
        }
        l.smooth(24);
        Earthworks.run(l, Things.works(pal), s.light().seed(), false, false);
        l.emit();
        work = l.o.bake();
        // what trees and plants keep off
        int n = 2 * BOX;
        use = new byte[n * n];
        for (int i = 0; i < use.length; i++) {
            if (l.kind[i] == Layout.NONE) continue;
            use[i] = 2;
            int x = i % n, z = i / n;
            for (int b = Math.max(0, z - 3); b <= Math.min(n - 1, z + 3); b++) for (int a = Math.max(0, x - 3); a <= Math.min(n - 1, x + 3); a++) if (use[b * n + a] == 0) use[b * n + a] = 1;
        }
        // a light has to be seen, and what falls from a tree close by would lie on its stairs
        for (BuildingSite b : sites)
            for (int z = Math.max(z0, b.minZ() - CLEAR); z < Math.min(z0 + n, b.minZ() + b.sizeZ() + CLEAR); z++)
                for (int x = Math.max(x0, b.minX() - CLEAR); x < Math.min(x0 + n, b.minX() + b.sizeX() + CLEAR); x++) {
                    int dx = Math.max(0, Math.max(b.minX() - x, x - b.minX() - b.sizeX() + 1)), dz = Math.max(0, Math.max(b.minZ() - z, z - b.minZ() - b.sizeZ() + 1)), i = (z - z0) * n + x - x0;
                    if (use[i] == 0 && dx * dx + dz * dz <= CLEAR * CLEAR) use[i] = 1;
                }
    }

    /** The column before the front door of a site, or of its yard, and the way out of it. */
    static int[] door(BuildingSite b) {
        int lx = b.width() / 2;
        for (int[] d : BuildingCatalogue.doors(b))
            if (d[2] == BuildingCatalogue.DOOR_FRONT && d[1] <= 0) {
                lx = d[0];
                break;
            }
        return new int[]{b.worldX(lx, -1), b.worldZ(lx, -1), b.facing().getStepX(), b.facing().getStepZ()};
    }

    /** Where the path to the land leads: to the nearest road, else some way inland and towards the port, as far as it is trodden. */
    private static int[] inland(Terrain t, boolean[] full, int[] door, CoastLights.Site s, int sea) {
        double best = 1e9, px = s.light().port().x() - door[0], pz = s.light().port().s().z() - door[1], len = Math.max(1, Math.hypot(px, pz));
        int[] to = null;
        for (int z = t.z0 + 6; z < t.z0 + t.h - 6; z += 2)
            for (int x = t.x0 + 6; x < t.x0 + t.w - 6; x += 2) {
                int i = t.i(x, z);
                double dx = x - door[0], dz = z - door[1], d = Math.hypot(dx, dz);
                if (t.wy[i] != Terrain.DRY || t.g[i] < sea + 2 || d < 24) continue;
                double c = full[i] ? d - 1000 : !s.path() || d < 60 || d > 90 ? 1e9
                        : -0.5 * (dx * px + dz * pz) / len - Math.min(60, t.seaDistance()[i] / 2.0) + 3 * Math.abs(t.g[i] - t.ground(door[0], door[1]));
                if (c >= best) continue;
                best = c;
                to = new int[]{x, z, full[i] ? 1 : 0};
            }
        return to;
    }

    private static boolean path(Layout l, Terrain t, boolean[] full, int[] a, int[] b, CoastLights.Site s, Palette pal, int owner) {
        boolean poor = s.kind() == CoastLights.Kind.BEACON || s.light().wealth() < 0.3, road = owner == 3 && b[2] == 1;
        Route.Params p = RoadTile.params(RoadNetwork.PATH);
        p.half = poor ? 0.6 : 1.1;
        p.maxSpan = p.maxGap = 0;
        double d = Math.hypot(b[0] - a[0], b[1] - a[1]);
        p.most = 9 * d + 150;
        Route r = d < 6 ? Route.through(t, p, new double[]{a[0] + 0.5, a[1] + 0.5}, new double[]{b[0] + 0.5, b[1] + 0.5})
                : Route.find(t, p, a[0] + 0.5, a[1] + 0.5, Math.atan2(a[3], a[2]), b[0] + 0.5, b[1] + 0.5, owner == 2 ? Math.atan2(-b[3], -b[2]) : Double.NaN, (x, z) -> {
            if (!t.in(x, z) || t.wet(x, z)) return Float.POSITIVE_INFINITY;
            byte k = l.at(x, z);
            return k == Layout.THING ? Float.POSITIVE_INFINITY : k == Layout.STREET ? 0f : 0.3f;
        });
        if (r == null) return false;
        r.grade(t, Double.NaN, Double.NaN);
        // it ends where the road begins; one that leads only towards the land grows over by and by
        int end = r.n - 1;
        if (road) while (end > 4 && full[t.near((int) Math.floor(r.x[end]), (int) Math.floor(r.z[end]))]) end--;
        else if (owner == 3) end = (int) (0.72 * r.n);
        Paving.Stones st = Paving.Stones.of(Things.works(pal));
        double damp = Math.max(0, Math.min(1, pal.wet()));
        Paving.way(l, r, new Paving.Style(poor || owner == 3 && !road ? Paving.Kind.TRAIL : Paving.Kind.EARTH, p.half, false, false, 0.75, damp, st, Things.works(pal), s.light().seed()), 0, end, Layout.STREET, owner);
        for (int i = end + 1; owner == 3 && !road && i < r.n; i++) {
            int x = (int) Math.floor(r.x[i]), z = (int) Math.floor(r.z[i]);
            if (l.at(x, z) != Layout.NONE || SettlementIndex.unit(SettlementIndex.mix(s.light().seed(), x, z)) > 1 - (i - end) / (double) (r.n - end)) continue;
            l.claim(x, z, Layout.VERGE, 2 * t.ground(x, z), owner);
            l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
        }
        for (int i = 0; i < l.kind.length; i++) if (l.kind[i] == Layout.STREET && full[i]) l.clear(i);   // the road's own ground stays the road's
        return true;
    }
}
