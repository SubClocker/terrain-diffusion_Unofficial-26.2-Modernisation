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
 * road leads there the way goes down to a landing for boats; where the shore takes none, nothing is built.
 */
final class MonasteryStand extends LoneStand {
    private static final Kept<MonasteryStand> KEPT = new Kept<>("monastery");

    static {
        WorldCaches.also(MonasteryStand.class, "KEPT", MonasteryStand::clear);
    }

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

    private static MonasteryStand plan(Monasteries.Site s) {
        int r = s.radius() + ROUND;
        Terrain t = Terrain.box(s.x() - r, s.z() - r, 2 * r, 2 * r);
        boolean[] road = roads(t);
        Palette pal = LightStand.palette(t, s.of().near().s());
        Monasteries.Ground g = without(s.ground(), t, road);
        MonasteryPlan plan = MonasteryPlan.of(g == s.ground() ? s : s.on(g), pal, t);
        if (plan == null) return null;
        MonasteryStand m = new MonasteryStand(plan, t);
        if (s.road().reached()) m.end = MonasteryRoads.end(s.of());
        // the name the signposts give the end of its road, with what it is
        if (!s.of().ruin()) m.board = new String[]{SettlementNames.of(MonasteryRoads.end(s.of())), plan.size == 0 ? "Hermitage" : plan.size < 4 ? "Monastery" : "Abbey"};
        MonasteryPlan.Gate o = plan.gate();
        Route.Params how = path(plan.size < 2 ? 0.6 : plan.size < 4 ? 1.1 : 1.6);
        Paving.Kind kind = plan.size > 1 ? Paving.Kind.EARTH : Paving.Kind.TRAIL;
        if (!s.road().reached()) {
            if (o == null || !m.lands(t, road, s, o, how, kind, pal)) return null;
        } else if (o != null) m.way(t, road, o.x(), o.y(), o.z(), o.out().getStepX(), o.out().getStepZ(), s.of().near().x(), s.of().near().s().z(), how, kind, pal, s.of().seed());
        List<BuildingSite> all = new ArrayList<>(plan.sites);
        if (m.pier != null) all.add(m.pier);
        m.mark(all, 3);
        return m;
    }

    @Override
    boolean takes(int x, int z) {
        return plan.takes(x, z) || plan.fields(x, z) || pier != null && x >= pier.minX() && z >= pier.minZ() && x < pier.minX() + pier.sizeX() && z < pier.minZ() + pier.sizeZ();
    }

    @Override
    void build(BlockSink w, int chunkX, int chunkZ) {
        plan.draw(w, chunkX, chunkZ);
        if (pier != null && SettlementPlacer.touches(pier, chunkX << 4, chunkZ << 4)) BuildingCatalogue.place(pier, new Paving.Mason(w));
    }

    // ------------------------------------------------------------------ the landing

    /** Blocks round the place that was found within which the shore is tried, and between two tries. */
    private static final int ALONG = 48, STEP = 7;

    /** Sets a landing on the shore near the place found for it and lays the way from the gate down to it; false where neither goes. */
    private boolean lands(Terrain t, boolean[] road, Monasteries.Site s, MonasteryPlan.Gate o, Route.Params how, Paving.Kind kind, Palette pal) {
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
                if (way(t, road, o.x(), o.z(), Math.atan2(o.out().getStepZ(), o.out().getStepX()), d[0], d[1], Math.atan2(-d[3], -d[2]), true, how, kind, pal, s.of().seed())) return true;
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
