package com.github.xandergos.terraindiffusionmc.indoor.core;

/**
 * What the room scanner reads of the world (pure: the game's adapter is {@code LevelThermalGrid}, the probe's an
 * in-memory grid). Block-space coordinates.
 */
public interface ThermalGrid {
    /** The block state id at a cell ({@link ThermalProps} index), or -1 where the chunk is not loaded. */
    int state(int x, int y, int z);

    /** The first free y above the highest motion-blocking block of the column, leaves ignored; Integer.MIN_VALUE: unknown. */
    int skyTop(int x, int z);

    /** Sky light at a cell, 0..15. */
    int skyLight(int x, int y, int z);
}
