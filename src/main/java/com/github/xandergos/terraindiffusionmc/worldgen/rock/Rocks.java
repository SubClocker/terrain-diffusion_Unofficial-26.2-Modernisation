package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.RockToday;

/** The {@link RockField} of the world that is open, and its blocks in metres. */
public final class Rocks {
    private Rocks() {
    }

    /**
     * The rock of this world. For now the layers its blocks are made of already ({@link RockToday}): that one has no faults and
     * reads the finished terrain tile, so it must not be asked by anything the tiles are made with.
     */
    public static RockField field() {
        return RockToday.FIELD;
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
