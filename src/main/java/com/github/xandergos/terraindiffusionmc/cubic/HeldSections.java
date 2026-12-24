package com.github.xandergos.terraindiffusionmc.cubic;

import net.minecraft.world.level.ChunkPos;

import java.util.stream.IntStream;

/** The game's store of points of interest, asked which sections of a column hold any. */
public interface HeldSections {
    /** Only for the proof: while set, tall worlds ask every section as the game does, so that both ways can be compared. */
    java.util.concurrent.atomic.AtomicBoolean ASK_ALL = new java.util.concurrent.atomic.AtomicBoolean();

    /** From below to above, as the game goes through them. Reads the column from the disk if need be. Null in a world of ordinary height. */
    IntStream td$held(ChunkPos column);
}
