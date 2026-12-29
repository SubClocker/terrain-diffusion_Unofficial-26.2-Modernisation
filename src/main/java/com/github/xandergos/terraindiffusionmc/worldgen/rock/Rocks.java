package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.pipeline.PlateHistory;
import com.github.xandergos.terraindiffusionmc.pipeline.Volcanism;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldRock;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.RockToday;

/** The {@link RockField} of the world that is open, and its blocks in metres. */
public final class Rocks {
    private Rocks() {
    }

    private record Open(RockHistory rock, int world, long seed) {
    }

    private static volatile Open open;

    static {
        WorldCaches.also(Rocks.class, "open", () -> open = null);
    }

    /**
     * The rock of this world: its {@link #history}, or in worlds made before that the layers their blocks are made of ({@link RockToday}).
     * That one has no faults and reads the finished terrain tile, so it must not be asked by anything the tiles are made with.
     */
    public static RockField field() {
        return WorldRock.history() ? history() : RockToday.FIELD;
    }

    /** The rock of a world whose rock follows from a history ({@link WorldRock}). It reads no finished tile, so the tiles may ask it. */
    public static RockHistory history() {
        int world = WorldCaches.number();
        long seed = LocalTerrainProvider.getSeed();
        Open o = open;
        if (o == null || o.world != world || o.seed != seed) {
            synchronized (Rocks.class) {
                o = open;
                if (o == null || o.world != world || o.seed != seed) {
                    o = new Open(new RockHistory(source(seed)), world, seed);
                    if (WorldCaches.open(world)) open = o;
                }
            }
        }
        return o.rock;
    }

    /** What made the rock of the world that is open: its plates, or where it has none its heights and the seed. */
    private static RockSource source(long seed) {
        PlanetMap map = LocalTerrainProvider.planetMap();
        if (map == null) return new RockSource.Seeded(seed, new CellHeights((col, row) -> LocalTerrainProvider.coarseHeights((int) row, (int) col, (int) row + 16, (int) col + 16), false));
        PlateHistory plates = LocalTerrainProvider.plateHistory();
        if (plates != null) return new PlanetSource(seed, plates, map);
        return new RockSource.Seeded(seed, WorldPlanet.PERIOD_CELLS * CellHeights.CELL, new CellHeights((col, row) -> {
            float[] out = new float[256];
            for (int k = 0; k < 256; k++) out[k] = PlateHistory.height(map, col + (k & 15) + 0.5, row + (k >> 4) + 0.5);
            return out;
        }, true), Volcanism.field(map));
    }

    /** Metres per block. */
    public static double metresPerBlock() {
        return WorldPipelineModelConfig.nativeResolution() / (double) WorldScaleManager.getCurrentScale();
    }

    /** World metres (x or z) of the middle of a block. */
    public static double metres(int block) {
        return (block + 0.5) * metresPerBlock();
    }

    /** Metres above sea level of the middle of a block at height {@code blockY}. */
    public static double elevation(int blockY) {
        return (blockY - HeightConverter.seaLevel() + 0.5) * metresPerBlock();
    }

    /** The rock of the blocks of a section, by the block coordinates of its lowest corner. */
    public static void section(RockField field, int blockX, int blockY, int blockZ, int parts, RockSection out) {
        double m = metresPerBlock();
        field.section(blockX * m, (blockY - HeightConverter.seaLevel()) * m, blockZ * m, m, parts, out);
    }
}
