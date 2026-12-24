package com.github.xandergos.terraindiffusionmc.cubic;

import net.minecraft.world.level.ChunkPos;

import java.util.stream.IntStream;

/** The game's store of points of interest, asked which sections of a column hold any. */
public interface HeldSections {
    /** From below to above, as the game goes through them. Reads the column from the disk if need be. Null in a world of ordinary height. */
    IntStream td$held(ChunkPos column);
}
