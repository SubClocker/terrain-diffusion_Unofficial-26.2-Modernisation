package com.github.xandergos.terraindiffusionmc.village;

import net.minecraft.world.level.block.state.BlockState;

/**
 * Where a settlement is drawn: the world during chunk generation ({@code SettlementFeature}) or an in-memory world in
 * the test tools. Placement code writes only the columns {@link #writable} answers true for (the chunk being
 * generated), so a settlement that spans many chunks is drawn identically whatever order they generate in.
 */
public interface BlockSink {
    /** Whether column (x, z) belongs to the chunk being drawn. */
    boolean writable(int x, int z);

    BlockState get(int x, int y, int z);

    /** Sets a block; ignored outside {@link #writable} columns and outside the world's height. */
    void set(int x, int y, int z, BlockState state);

    /** Y of the first block above the terrain surface (ignores plants, leaves and logs) in a writable column. */
    int surface(int x, int z);

    /** Y of the top of the water column + 1, or Integer.MIN_VALUE where the column holds no water at its surface. */
    int waterSurface(int x, int z);

    int minY();

    int maxY();

    /**
     * A villager standing at (x, y, z), with a profession key (vanilla: farmer, librarian, ...; null for none). Only
     * called for writable columns.
     */
    void spawnVillager(double x, double y, double z, String profession);

    /** An animal (vanilla entity id: horse, chicken, cow, sheep, pig...) standing at (x, y, z). Only for writable columns. */
    default void spawnAnimal(double x, double y, double z, String type) {
    }

    /**
     * A tree that people keep. True where it stands as a living tree, whether or not its foot lies in this chunk (the chunk of
     * its foot grows all of it); false where the caller has to draw the usual tree of blocks.
     */
    default boolean plant(KeptTree tree) {
        return false;
    }

    /** A sign with up to four lines of text. Only for writable columns. */
    default void sign(int x, int y, int z, BlockState state, String[] lines) {
        set(x, y, z, state);
    }
}
