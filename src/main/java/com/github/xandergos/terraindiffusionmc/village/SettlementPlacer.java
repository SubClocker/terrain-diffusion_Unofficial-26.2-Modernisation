package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import java.util.List;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Draws the part of settlements and roads that lies in one chunk. From the ground up: the fields round the villages (worked
 * out per column), the roads between them ({@link RoadTile}), the buildings, and what the plan put on its streets
 * ({@link SettlementPlan#work}). Every block depends only on the plan and on the chunk's own columns, so a settlement
 * comes out the same whatever order its chunks generate in.
 */
public final class SettlementPlacer {
    private SettlementPlacer() {
    }

    /** Draws all settlements and roads that touch chunk (chunkX, chunkZ); the generator's entry point. Returns how many. */
    public static int placeChunk(BlockSink sink, int chunkX, int chunkZ) {
        int cx = (chunkX << 4) + 8, cz = (chunkZ << 4) + 8, n = 0;
        List<SettlementIndex.Placed> near = near(cx, cz, 12);
        RoadTile roads = RoadNetwork.enabled() ? RoadTile.of(chunkX, chunkZ) : null;
        List<CoastLights.Alone> lights = LightStand.near(chunkX, chunkZ);
        List<Monasteries.Standing> monasteries = MonasteryStand.near(chunkX, chunkZ);
        for (SettlementIndex.Placed pl : near) {
            SettlementPlan plan = SettlementPlanner.plan(pl.s());
            if (!plan.rejected) for (Homestead h : plan.land.steads(plan, chunkX << 4, chunkZ << 4, pl.shiftX())) h.draw(sink, chunkX, chunkZ);
            if (!plan.rejected) Fields.draw(plan, new Paving.Mason(at(sink, pl)), (chunkX << 4) - pl.shiftX(), chunkZ << 4, roads, pl.shiftX());
        }
        if (roads != null && roads.draw(sink, chunkX, chunkZ)) n++;
        for (SettlementIndex.Placed pl : near) {
            draw(SettlementPlanner.plan(pl.s()), at(sink, pl), (chunkX << 4) - pl.shiftX() >> 4, chunkZ);
            n++;
        }
        if (LightStand.draw(lights, sink, chunkX, chunkZ)) n++;
        if (MonasteryStand.draw(monasteries, sink, chunkX, chunkZ)) n++;
        return n;
    }

    /**
     * The settlements whose houses or fields may lie within {@code reach} of a column, by what is known before any of them
     * is planned. Their real outline is in their plans ({@link Land#touches}).
     */
    static List<SettlementIndex.Placed> near(int x, int z, int reach) {
        List<SettlementIndex.Placed> all = SettlementIndex.near(x, z, reach + Land.SLACK);
        if (!all.isEmpty()) all.removeIf(p -> Math.hypot(p.x() - x, p.s().z() - z) > Land.bound(p.s()) + reach);
        return all;
    }

    /** Buildings and streets of one plan in one chunk of the plan's own frame. */
    static void draw(SettlementPlan p, BlockSink sink, int chunkX, int chunkZ) {
        BlockSink mason = new Paving.Mason(sink);
        for (BuildingSite b : p.buildings) if (touches(b, chunkX << 4, chunkZ << 4)) BuildingCatalogue.place(b, mason);
        p.work.draw(sink, chunkX, chunkZ);
    }

    static boolean touches(BuildingSite b, int x0, int z0) {
        return b.minX() < x0 + 18 && b.minX() + b.sizeX() > x0 - 2 && b.minZ() < z0 + 18 && b.minZ() + b.sizeZ() > z0 - 2;
    }

    private static BlockSink at(BlockSink w, SettlementIndex.Placed pl) {
        return at(w, pl.shiftX());
    }

    static BlockSink at(BlockSink w, int shift) {
        return shift == 0 ? w : new Shifted(w, shift);
    }

    /** The world seen from a plan's own frame. */
    private record Shifted(BlockSink w, int shift) implements BlockSink {
        public boolean writable(int x, int z) { return w.writable(x + shift, z); }
        public BlockState get(int x, int y, int z) { return w.get(x + shift, y, z); }
        public void set(int x, int y, int z, BlockState s) { w.set(x + shift, y, z, s); }
        public int surface(int x, int z) { return w.surface(x + shift, z); }
        public int waterSurface(int x, int z) { return w.waterSurface(x + shift, z); }
        public int minY() { return w.minY(); }
        public int maxY() { return w.maxY(); }
        public void spawnVillager(double x, double y, double z, String prof) { w.spawnVillager(x + shift, y, z, prof); }
        public void spawnAnimal(double x, double y, double z, String type) { w.spawnAnimal(x + shift, y, z, type); }
        public boolean plant(KeptTree t) { return w.plant(t.moved(shift)); }
        public void sign(int x, int y, int z, BlockState s, String[] lines) { w.sign(x + shift, y, z, s, lines); }
    }
}
