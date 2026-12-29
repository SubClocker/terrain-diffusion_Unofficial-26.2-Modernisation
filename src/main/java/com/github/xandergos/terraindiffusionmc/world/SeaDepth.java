package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;

/**
 * Depth of the sea in blocks. The bottom of a world lies only 128 blocks under its sea, so the ocean has to be flattened:
 * {@link #root}, 11 km in 102 blocks, whatever the scale. On its own that makes the water by a coast far too shallow where a
 * block is small: at 3.75 m to a block 30 m of water would be 3 blocks instead of 8.
 *
 * <p>So the sea has its true depth down to {@value #TRUE_TO} m, or the root's where that is more (the first metres, for worlds of
 * larger blocks). From there to {@value #JOINED_BY} m the slope goes over into the root's, and the blocks gained by then fade until
 * {@value #DEEPEST} m, where the floor is the root's again. The curve has no kink there, always falls and is never shallower than
 * the root. Where a block is so large that the root is deeper than the truth all the way to {@value #TRUE_TO} m (15 and 30 m to a
 * block) it is the root. The three depths are chosen, not taken from a source.
 *
 * <p>Worked out in whole metres with {@link StrictMath}: the same floor on every machine.
 */
public final class SeaDepth {
    private static final int TRUE_TO = 75, JOINED_BY = 150, DEEPEST = 11_000;

    /** By scale: blocks of water over the floor for whole metres of depth; an empty one where the root serves. */
    private static final double[][] TABLES = new double[WorldScaleManager.MAX_SCALE + 1][];

    private SeaDepth() {
    }

    /** The world's own depth in blocks for so many metres, not rounded. */
    static double blocks(double metres, int scale) {
        return blocks(metres, scale, WorldSeaDepth.trueShallows());
    }

    static double blocks(double metres, int scale, boolean trueShallows) {
        if (!trueShallows || metres >= DEEPEST) return root(metres);
        double[] t = table(WorldScaleManager.clampScale(scale));
        if (t.length == 0) return root(metres);
        if (metres <= TRUE_TO) return Math.max(root(metres), inBlocks(metres, scale));
        int d = (int) metres;
        return t[d] + (metres - d) * (t[d + 1] - t[d]);
    }

    /** {@link #blocks} for whole metres. */
    static double blocks(int metres, int scale) {
        if (!WorldSeaDepth.trueShallows() || metres >= DEEPEST) return root(metres);
        double[] t = table(WorldScaleManager.clampScale(scale));
        return t.length == 0 ? root(metres) : t[metres];
    }

    private static double root(double metres) {
        return Math.sqrt(metres + 10) - Math.sqrt(10.0);
    }

    private static double inBlocks(double metres, int scale) {
        return metres * WorldScaleManager.clampScale(scale) / WorldPipelineModelConfig.nativeResolution();
    }

    private static double[] table(int scale) {
        double[] t = TABLES[scale];
        return t != null ? t : (TABLES[scale] = make(scale));   // made twice by two threads at once: the same numbers
    }

    private static double[] make(int scale) {
        if (inBlocks(TRUE_TO, scale) <= root(TRUE_TO)) return new double[0];
        double[] t = new double[DEEPEST + 1];
        for (int d = 0; d <= TRUE_TO; d++) t[d] = Math.max(root(d), inBlocks(d, scale));
        double block = inBlocks(1, scale), before = slope(TRUE_TO, block), y = t[TRUE_TO];
        for (int d = TRUE_TO + 1; d <= DEEPEST; d++) {
            double s = slope(d, block);
            y += (before + s) / 2;
            before = s;
            t[d] = root(d) + (y - root(d)) * (1 - ease(StrictMath.log(d / (double) JOINED_BY) / StrictMath.log(DEEPEST / (double) JOINED_BY)));
        }
        return t;
    }

    /** Blocks to a metre: the true ones, and from {@value #TRUE_TO} m to {@value #JOINED_BY} m more and more the root's. */
    private static double slope(int d, double block) {
        double root = 0.5 / Math.sqrt(d + 10);
        double own = 1 - ease(StrictMath.log(d / (double) TRUE_TO) / StrictMath.log(JOINED_BY / (double) TRUE_TO));
        return own * Math.max(block, root) + (1 - own) * root;
    }

    private static double ease(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }
}
