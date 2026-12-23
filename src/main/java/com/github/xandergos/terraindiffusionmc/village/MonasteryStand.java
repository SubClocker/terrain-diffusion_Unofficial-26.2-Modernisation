package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import java.util.List;

/**
 * A monastery as it stands in the world. {@link Monasteries} says where and on what ground, {@link MonasteryPlan} what is
 * built; here it is planned on the finished ground, with the way from its gate to the road ({@link LoneStand}).
 */
final class MonasteryStand extends LoneStand {
    private static final Kept<MonasteryStand> KEPT = new Kept<>("monastery");

    static {
        WorldCaches.also(MonasteryStand.class, "KEPT", MonasteryStand::clear);
    }

    final MonasteryPlan plan;

    private MonasteryStand(MonasteryPlan plan, Terrain t) {
        super(t.x0, t.z0, t.w);
        this.plan = plan;
    }

    static void clear() {
        KEPT.clear();
    }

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
            if (m != null) any |= m.draw(SettlementPlacer.at(sink, s.shift()), (chunkX << 4) - s.shift() >> 4, chunkZ);
        }
        return any;
    }

    /** Whether plants have to keep off block (x, z), as far as the monasteries are known. */
    static boolean keepsOff(int x, int z, boolean tree) {
        return KEPT.keepsOff(x, z, tree);
    }

    /** What stands for a monastery in its own frame; null where nothing found room. */
    static MonasteryStand of(Monasteries.Standing at) {
        Monasteries.Site s = at.site();
        return KEPT.of(s.of().id(), s.of().world(), at.shift(), () -> plan(s), () -> Monasteries.none(s.of()));
    }

    private static MonasteryStand plan(Monasteries.Site s) {
        java.nio.file.Path maps = TownMap.folder();
        int r = s.radius() + ROUND;
        Terrain t = Terrain.box(s.x() - r, s.z() - r, 2 * r, 2 * r);
        boolean[] road = roads(t);
        Palette pal = LightStand.palette(t, s.of().near().s());
        Monasteries.Ground g = without(s.ground(), t, road);
        MonasteryPlan plan = MonasteryPlan.of(g == s.ground() ? s : s.on(g), pal, t);
        if (plan == null) return null;
        MonasteryStand m = new MonasteryStand(plan, t);
        MonasteryPlan.Gate o = plan.gate();
        if (o != null) m.way(t, road, o.x(), o.y(), o.z(), o.out().getStepX(), o.out().getStepZ(), s.of().near().x(), s.of().near().s().z(), path(plan.size < 2 ? 0.6 : plan.size < 4 ? 1.1 : 1.6),
                plan.size > 1 ? Paving.Kind.EARTH : Paving.Kind.TRAIL, pal, s.of().seed());
        m.mark(plan.sites, 3);
        TownMap.note("a monastery", plan::map, maps);
        return m;
    }

    @Override
    boolean takes(int x, int z) {
        return plan.takes(x, z) || plan.fields(x, z);
    }

    @Override
    void build(BlockSink w, int chunkX, int chunkZ) {
        plan.draw(w, chunkX, chunkZ);
    }
}
