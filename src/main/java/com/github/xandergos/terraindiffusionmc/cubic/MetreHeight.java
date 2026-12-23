package com.github.xandergos.terraindiffusionmc.cubic;

/**
 * From metres to blocks in a world of 1 block = 1 metre. Both methods give the upper face of the top block, in blocks above the
 * sea level. The sea floor goes the same way, one block a metre at any depth; the sea is a water level of 0.
 *
 * <p>Heights must come with their decimals: a height already rounded to whole metres no longer says on which side of the water
 * a column was.
 */
public final class MetreHeight {
    private MetreHeight() {
    }

    /** A water level, or ground with no water near. */
    public static int face(float metres) {
        return (int) Math.floor(metres + 0.5); // in double: as floats 0.49999997 + 0.5 is 1
    }

    /**
     * Ground beside or under water whose level is {@code level} metres (NaN: none near). Ground below the water keeps at least one
     * block of water over it, ground at or above it stays dry, and higher ground never gives a lower block.
     */
    public static int ground(float ground, float level) {
        int g = face(ground);
        if (Float.isNaN(level)) return g;
        int l = face(level);
        return ground < level ? Math.min(g, l - 1) : Math.max(g, l);
    }
}
