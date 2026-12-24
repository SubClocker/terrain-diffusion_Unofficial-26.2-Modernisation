package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.LightPlan;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import java.util.ArrayList;
import java.util.List;

/**
 * A monastery as it stands in the world. {@link Monasteries} says where and on what ground, {@link MonasteryPlan} what is
 * built; here it is planned on the finished ground, with the way from its gate to the road ({@link LoneStand}). Where no
 * road leads there the way goes down to a landing for boats; where the shore takes none, nothing is built. A road ends at
 * a place to rest where no house has room ({@link #rest}).
 */
final class MonasteryStand extends LoneStand {
    private static final Kept<MonasteryStand> KEPT = new Kept<>("monastery");

    static {
        WorldCaches.also(MonasteryStand.class, "KEPT", MonasteryStand::clear);
    }

    /** What is built; null for a place to rest. */
    final MonasteryPlan plan;
    /** The landing of one without a road, else null. */
    BuildingSite pier;

    private MonasteryStand(MonasteryPlan plan, Terrain t) {
        super(t.x0, t.z0, t.w);
        this.plan = plan;
    }

    static void clear() {
        KEPT.clear();
    }

    /** Plans the monasteries that may reach into a chunk, or keep trees out of it or its neighbours; {@link #draw} draws them. */
    static List<Monasteries.Standing> near(int chunkX, int chunkZ) {
        // (the corner of what it looks at lies 1.42 times as far away as the side)
        List<Monasteries.Standing> l = Monasteries.standing((chunkX << 4) + 8, (chunkZ << 4) + 8, 3 * ROUND);
        l.removeIf(s -> !reaches(s.site().x() + s.shift(), s.site().z(), s.site().radius() + ROUND, chunkX, chunkZ));
        for (Monasteries.Standing s : l) of(s);
        return l;
    }

    static boolean draw(List<Monasteries.Standing> near, BlockSink sink, int chunkX, int chunkZ) {
        boolean any = false;
        for (Monasteries.Standing s : near) {
            MonasteryStand m = of(s);
            if (m != null) any |= m.draw(SettlementPlacer.at(sink, s.shift()), (chunkX << 4) - s.shift() >> 4, chunkZ);
        }
        return any;
    }

    /** Whether plants have to keep off block (x, z), as far as the monasteries are known. */
    static boolean keepsOff(int x, int z, boolean tree) {
        return KEPT.keepsOff(x, z, tree);
    }

    /** The one with this id if it is planned already. */
    static MonasteryStand peek(long id) {
        return KEPT.peek(id);
    }

    /** What stands for a monastery in its own frame; null where nothing found room. */
    static MonasteryStand of(Monasteries.Standing at) {
        Monasteries.Site s = at.site();
        return KEPT.of(s.of().id(), s.of().world(), at.shift(), () -> plan(s), () -> Monasteries.none(s.of()));
    }

    /** Blocks round the ground for the houses which a road goes round too, for what stands at its edge. */
    private static final int EDGE = 8;

    /** The columns of a tile that are kept for the houses and gardens of monasteries, so that roads go round them; null: none. Waits until it is decided where they stand. */
    static boolean[] quiet(Terrain t) {
        boolean[] q = null;
        for (Monasteries.Site s : Monasteries.near(t.x0 + t.w / 2, t.z0 + t.h / 2, 3 * t.w / 4)) {
            Monasteries.Ground g = s.ground();
            for (int k = 0; k < g.use().length; k++) {
                if (g.use()[k] != 2) continue;
                int x = g.x0() + k % g.columns() * g.step(), z = g.z0() + k / g.columns() * g.step();
                for (int b = Math.max(t.z0, z - EDGE); b < Math.min(t.z0 + t.h, z + g.step() + EDGE); b++)
                    for (int a = Math.max(t.x0, x - EDGE); a < Math.min(t.x0 + t.w, x + g.step() + EDGE); a++) {
                        if (q == null) q = new boolean[t.w * t.h];
                        q[t.i(a, b)] = true;
                    }
            }
        }
        return q;
    }

    private static Terrain ground(Monasteries.Site s) {
        int r = s.radius() + ROUND;
        return Terrain.box(s.x() - r, s.z() - r, 2 * r, 2 * r);
    }

    /**
     * The place with the gate its road leads to, when a church or chapel and a house have room there; else null. {@link
     * Monasteries} asks this before it takes a place, so whatever is taken can be built: {@link #plan} asks the same
     * question on the same ground.
     */
    static Monasteries.Site fits(Monasteries.Site s) {
        Terrain t = ground(s);
        Palette pal = LightStand.palette(t, s.of().near().s());
        MonasteryPlan p = s.road().reached() ? MonasteryPlan.room(s, pal, t) : MonasteryPlan.of(s, pal, t);
        // (without a road there has to be a landing one gets to)
        if (p == null || !s.road().reached() && !new MonasteryStand(p, t).lands(t, new boolean[t.w * t.h], s, pal)) return null;
        MonasteryPlan.Gate g = p.gate();
        return s.with(new Monasteries.Gate(g.x(), g.z(), (float) Math.atan2(g.out().getStepZ(), g.out().getStepX()), p.size));
    }

    private static MonasteryStand plan(Monasteries.Site s) {
        java.nio.file.Path maps = TownMap.folder();
        Terrain t = ground(s);
        boolean[] road = roads(t);
        Palette pal = LightStand.palette(t, s.of().near().s());
        if (s.rest()) return rest(s, t, road, pal);
        // no field lies on a road; the houses stand as they were planned when the place was chosen, for the road leads to that gate
        Monasteries.Ground g = without(s.ground(), t, road, 1);
        MonasteryPlan plan = MonasteryPlan.of(g == s.ground() ? s : s.on(g), pal, t);
        if (plan != null && crossed(plan, t, road)) {   // (where a road could not go round, they make way for it as far as they can)
            MonasteryPlan o = MonasteryPlan.of(s.on(without(s.ground(), t, road, 2)), pal, t);
            if (o != null) plan = o;
        }
        if (plan == null) return null;
        MonasteryStand m = new MonasteryStand(plan, t);
        if (s.road().reached()) {
            m.end = MonasteryRoads.end(s.of());
            SettlementIndex.Placed e = MonasteryRoads.at(s.of(), s, 0);
            m.meets = new int[]{e.x(), e.s().z()};
        }
        // the name the signposts give the end of its road, with what it is
        if (!s.of().ruin()) m.board = new String[]{SettlementNames.of(MonasteryRoads.end(s.of())), plan.size == 0 ? "Hermitage" : plan.size < 4 ? "Monastery" : "Abbey"};
        MonasteryPlan.Gate o = plan.gate();
        if (!s.road().reached()) {
            if (!m.lands(t, road, s, pal) && !m.lands(t, new boolean[road.length], s, pal)) return null;
        } else if (o != null) m.way(t, road, o.x(), o.y(), o.z(), o.out().getStepX(), o.out().getStepZ(), s.of().near().x(), s.of().near().s().z(), m.how(), m.kind(), pal, s.of().seed());
        List<BuildingSite> all = new ArrayList<>(plan.sites);
        if (m.pier != null) all.add(m.pier);
        m.mark(all, 3);
        TownMap.note("a monastery", () -> m.plan.map(all), maps);
        return m;
    }

    /** Water, a bench and a tree where the road ends, and no house. */
    private static MonasteryStand rest(Monasteries.Site s, Terrain t, boolean[] road, Palette pal) {
        MonasteryStand m = new MonasteryStand(null, t);
        m.end = MonasteryRoads.end(s.of());
        m.lay(RoadRest.lay(t, road, s.x(), s.z(), pal, s.of().seed()), t);
        m.mark(List.of(), 3);
        return m;
    }

    /** How its own way is laid. */
    private Route.Params how() {
        return path(plan.size < 2 ? 0.6 : plan.size < 4 ? 1.1 : 1.6);
    }

    private Paving.Kind kind() {
        return plan.size > 1 ? Paving.Kind.EARTH : Paving.Kind.TRAIL;
    }

    /** Whether a road runs over what is built. */
    private static boolean crossed(MonasteryPlan p, Terrain t, boolean[] road) {
        for (int i = 0; i < road.length; i++) if (road[i] && p.takes(t.x0 + i % t.w, t.z0 + i / t.w)) return true;
        return false;
    }

    @Override
    boolean takes(int x, int z) {
        return plan != null && (plan.takes(x, z) || plan.fields(x, z)) || pier != null && x >= pier.minX() && z >= pier.minZ() && x < pier.minX() + pier.sizeX() && z < pier.minZ() + pier.sizeZ();
    }

    /** Blocks between a way and what stands beside it. */
    private int apart;

    @Override
    boolean farther(int blocks) {
        apart = blocks;
        return true;
    }

    /** The lanes to the fields begin at the gate too; and rather not so close to a wall or a hedge that the edge of the way lies in it. */
    @Override
    float over(int x, int z) {
        if (plan.lane(x, z)) return 0.3f;
        if (takes(x, z)) return Float.POSITIVE_INFINITY;
        float c = 0.3f;
        for (int b = -apart - 1; b <= apart + 1; b++)
            for (int a = -apart - 1; a <= apart + 1; a++) {
                if (!takes(x + a, z + b) || plan.lane(x + a, z + b)) continue;
                if (Math.max(Math.abs(a), Math.abs(b)) <= apart) return Float.POSITIVE_INFINITY;
                c = 3f;
            }
        return c;
    }

    @Override
    void build(BlockSink w, int chunkX, int chunkZ) {
        if (plan != null) plan.draw(w, chunkX, chunkZ);
        if (pier != null && SettlementPlacer.touches(pier, chunkX << 4, chunkZ << 4)) BuildingCatalogue.place(pier, new Paving.Mason(w));
    }

    // ------------------------------------------------------------------ the landing

    /** Blocks round the place that was found within which the shore is tried, and between two tries. */
    private static final int ALONG = 48, STEP = 7;

    /** Sets a landing on the shore near the place found for it and lays the way from the gate down to it; false where neither goes. */
    private boolean lands(Terrain t, boolean[] road, Monasteries.Site s, Palette pal) {
        MonasteryPlan.Gate o = plan.gate();
        if (o == null) return false;
        List<int[]> shore = new ArrayList<>();
        for (int z = Math.max(t.z0 + 1, s.landZ() - ALONG); z < Math.min(t.z0 + t.h - 1, s.landZ() + ALONG); z++)
            for (int x = Math.max(t.x0 + 1, s.landX() - ALONG); x < Math.min(t.x0 + t.w - 1, s.landX() + ALONG); x++) {
                int i = t.i(x, z);
                if (t.wy[i] != Terrain.DRY) continue;
                for (int k : new int[]{i - 1, i + 1, i - t.w, i + t.w})
                    if (t.wy[k] != Terrain.DRY && t.g[i] - t.wy[k] <= 4) {
                        int dx = x - s.landX(), dz = z - s.landZ();
                        shore.add(new int[]{x, z, t.wy[k], dx * dx + dz * dz});
                        break;
                    }
            }
        shore.sort((a, b) -> a[3] != b[3] ? Integer.compare(a[3], b[3]) : a[1] != b[1] ? Integer.compare(a[1], b[1]) : Integer.compare(a[0], b[0]));
        List<int[]> had = new ArrayList<>();
        int ways = 0;
        for (int[] p : shore) {
            boolean close = false;
            for (int[] h : had) close |= Math.max(Math.abs(h[0] - p[0]), Math.abs(h[1] - p[1])) < STEP;
            if (close) continue;
            had.add(p);
            // (a light plan of which only the landing is taken)
            for (BuildingSite b : LightPlan.sites(new LightPlan.Ask(LightPlan.Kind.BEACON, p[0], p[1], 8, p[0], p[1], true, p[0], p[1], 0, s.of().wealth(), false, s.of().seed()), pal, t::ground, p[2] - 1)) {
                if (b.type() != BuildingType.LANDING || !fits(t, road, b, p[2])) continue;
                int[] d = LightStand.door(b);
                if (!t.in(d[0], d[1]) || t.wet(d[0], d[1]) || takes(d[0], d[1]) || Math.abs(t.ground(d[0], d[1]) - b.groundY()) > 3) continue;
                pier = b;
                if (way(t, road, o.x(), o.z(), Math.atan2(o.out().getStepZ(), o.out().getStepX()), d[0], d[1], Math.atan2(-d[3], -d[2]), true, how(), kind(), pal, s.of().seed())) return true;
                pier = null;
                if (++ways > 5) return false;
            }
        }
        return false;
    }

    /** Whether a landing stands with its head in the water and its foot on free ground. */
    private boolean fits(Terrain t, boolean[] road, BuildingSite b, int water) {
        int wet = 0;
        for (int z = b.minZ(); z < b.minZ() + b.sizeZ(); z++)
            for (int x = b.minX(); x < b.minX() + b.sizeX(); x++) {
                if (!t.in(x - 2, z - 2) || !t.in(x + 2, z + 2)) return false;
                int i = t.i(x, z);
                if (road[i] || takes(x, z) || t.wy[i] != Terrain.DRY && t.wy[i] != water) return false;
                if (t.wy[i] != Terrain.DRY) wet++;
            }
        return wet > 0.3 * b.sizeX() * b.sizeZ();
    }
}
