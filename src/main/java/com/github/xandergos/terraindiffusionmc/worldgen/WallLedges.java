package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;

/**
 * Cliffs between ledges on high and very steep walls of rock without beds. Such a wall is not evenly steep: upright faces stand
 * over each other, and between them run ledges, where cracks that lie nearly level have let the rock above fall away.
 *
 * <p>The ledges follow the ground, whichever way the wall runs. So a cliff goes on from block to block along the wall, turning
 * with it, and is not cut into ribs. Its height and that of its ledge rise and fall slowly along the wall and end here and
 * there: they are cracks in the rock, not beds, and no ledge goes through a whole mountain at one height.
 *
 * <p>All lengths are metres; the pattern is a pure function of the place and of the height of its ground.
 */
public final class WallLedges {
    private WallLedges() {
    }

    /** Height from one ledge to the next, by how much (share of it) each ledge lies off its place, and the longest way it wanders up or down. */
    private static final double RISE = 50, UNEVEN = 0.6, WANDER = 40;
    /** Length along the wall over which ledges wander, and over which they fade in and out. */
    private static final double WAVE = 260, FADE_WAVE = 160;
    /** How much of the height between two ledges stands in the cliff on the mean, and by how much this differs along the wall. */
    private static final double CLIFF = 1, FADES = 0.5;
    private static final long SEED = 0x1ED6E;
    private static final FastNoiseLite NOISE = new FastNoiseLite(63_907);

    static {
        NOISE.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        NOISE.SetFrequency(1f);
    }

    /** The furthest (m) that {@link #move} moves the ground. */
    public static final double MOST = 0.5 * RISE * (1 + UNEVEN);

    /** How far (m) the ground of height {@code height} (m) at the place (mx, mz) moves for the wall to stand in cliffs between ledges. */
    public static float move(double height, double mx, double mz) {
        double t = (height + WANDER * NOISE.GetNoise((float) (mx / WAVE), (float) (mz / WAVE))) / RISE;
        int k = (int) Math.floor(t);
        if (t < ledge(k)) k--;
        double low = ledge(k), high = ledge(k + 1), at = (t - low) / (high - low);
        double cliff = CLIFF * (1 + FADES * NOISE.GetNoise((float) (mx / FADE_WAVE) + 71f, (float) (mz / FADE_WAVE)));
        return (float) (Math.max(0, Math.min(1, cliff)) * (at < 0.5 ? -at : 1 - at) * (high - low) * RISE);
    }

    /** Place of ledge k, in mean heights from one to the next; neighbours never change places. */
    private static double ledge(int k) {
        return k + UNEVEN * (Geology.u01(Geology.hash(SEED, k, 0, 0, 1)) - 0.5);
    }
}
