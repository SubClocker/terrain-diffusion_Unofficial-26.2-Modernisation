package com.github.xandergos.terraindiffusionmc.smooth;

/**
 * What the smooth ground has to know of a block, and nothing else: the surface is a function of these
 * few bits alone, so a server and a client that hold the same blocks work out the same surface.
 */
@FunctionalInterface
public interface SmoothCells {
    /** The block fills its cube: ground, or a built block that ground may lean on. */
    int SOLID = 1;
    /** A built thing: the ground keeps its cube corners where it touches this block, so that both join without a gap. */
    int PINS = 2;
    /** Leaves, which have a surface of their own. */
    int LEAF = 4;
    /** Part of the ground surface (a solid block that is not built). */
    int GROUND = 8;
    /** Solid rock: its edges are bevelled where soil is rounded off. */
    int ROCK = 16;

    /** Part of the ground surface to look at, but with a body of its own: powder snow, which things sink into. Goes with {@link #SOLID}. */
    int SOFT = 32;
    /** Snow that lies on the ground and lifts what walks there: its height in eighths of a block, 0 to 7, in the bits from here up. */
    int SNOW = 64;

    /** The bits of the block at (x, y, z). */
    int at(int x, int y, int z);
}
