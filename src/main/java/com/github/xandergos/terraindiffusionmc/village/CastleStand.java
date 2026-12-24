package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * A castle as it stands in the world. {@link Castles} says where, for whom and on what ground, {@link CastlePlan} what is
 * built and how one gets down the hill; here it is planned on the finished ground, with the rest of the way to the road
 * ({@link LoneStand}): to the one that its town keeps up for it ({@link CastleRoads}), or to one that passes by.
 */
final class CastleStand extends LoneStand {
    private static final Kept<CastleStand> KEPT = new Kept<>("castle");

    static {
        WorldCaches.also(CastleStand.class, "KEPT", CastleStand::clear);
    }

    final CastlePlan plan;

    private CastleStand(CastlePlan plan, Terrain t) {
        super(t.x0, t.z0, t.w);
        this.plan = plan;
    }

    static void clear() {
        KEPT.clear();
    }

    /** Plans the castles that may reach into a chunk, or keep trees out of it or its neighbours; {@link #draw} draws them. */
    static List<Castles.Standing> near(int chunkX, int chunkZ) {
        List<Castles.Standing> l = Castles.standing((chunkX << 4) + 8, (chunkZ << 4) + 8, ROUND + 64);   // (the way goes on from the road's end, which lies outside the radius)
        for (Castles.Standing s : l) of(s);
        return l;
    }

    static boolean draw(List<Castles.Standing> near, BlockSink sink, int chunkX, int chunkZ) {
        boolean any = false;
        for (Castles.Standing s : near) {
            CastleStand m = of(s);
            if (m != null) any |= m.draw(SettlementPlacer.at(sink, s.shift()), (chunkX << 4) - s.shift() >> 4, chunkZ);
        }
        return any;
    }

    /** Whether plants have to keep off block (x, z), as far as the castles are known. */
    static boolean keepsOff(int x, int z, boolean tree) {
        return KEPT.keepsOff(x, z, tree);
    }

    /** The one with this id if it is planned already. */
    static CastleStand peek(long id) {
        return KEPT.peek(id);
    }

    /** What stands for a castle in its own frame; null where nothing found room. */
    static CastleStand of(Castles.Standing at) {
        Castles.Site s = at.site();
        return KEPT.of(s.of().id(), s.of().world(), at.shift(), () -> plan(s), () -> Castles.none(s.of()));
    }

    /** Blocks from the middle, each way, that a plan looks at: it leads its way down to the road's end and has to look some blocks beyond it. */
    static int window(Castles.Site s) { return Math.max(s.radius() + ROUND, Math.max(Math.abs(s.road().x() - s.x()), Math.abs(s.road().z() - s.z())) + 48); }

    private static CastleStand plan(Castles.Site s) {
        java.nio.file.Path maps = TownMap.folder();
        int r = window(s);
        Terrain t = Terrain.box(s.x() - r, s.z() - r, 2 * r, 2 * r);
        boolean[] road = roads(t);
        Palette pal = LightStand.palette(t, s.of().town().s());
        Monasteries.Ground g = without(s.ground(), t, road);
        CastlePlan plan = CastlePlan.of(g == s.ground() ? s : s.on(g), pal, t);
        if (plan == null) return null;
        CastleStand m = new CastleStand(plan, t);
        if (s.of().ofTown() && s.road().reached()) m.end = CastleRoads.end(s.of().town().s(), s);
        if (s.of().holder() == Castles.Holder.TOWN) m.board = new String[]{SettlementNames.of(s.of().town().s().id()), plan.stage == 0 ? "Watch Tower" : "Castle"};
        CastlePlan.Gate o = plan.gate();
        if (o != null) {
            int[] e = o.end();
            double out = s.road().from();
            Direction d = o.out();
            Castles.Castle c = s.of();
            boolean wagons = c.holder() == Castles.Holder.TOWN && plan.stage > 0;
            Paving.Kind kind = wagons ? Paving.Kind.EARTH : Paving.Kind.TRAIL;
            Route.Params how = wagons ? CastleRoads.params(RoadNetwork.ROAD) : path(c.holder() != Castles.Holder.TOWN ? 0.6 : 1.1);
            if (e != null) m.way(t, road, e[0], e[1], e[2], Math.cos(out), Math.sin(out), c.town().x(), c.town().s().z(), how, kind, pal, c.seed());
            else m.way(t, road, o.x(), o.y(), o.z(), d.getStepX(), d.getStepZ(), c.town().x(), c.town().s().z(), how, kind, pal, c.seed());
        }
        m.mark(plan.sites, 8);   // (no cover for anybody before the walls)
        TownMap.note("a castle", plan::map, maps);
        return m;
    }

    @Override
    boolean takes(int x, int z) {
        return plan.takes(x, z);
    }

    @Override
    void build(BlockSink w, int chunkX, int chunkZ) {
        plan.draw(w, chunkX, chunkZ);
    }
}
