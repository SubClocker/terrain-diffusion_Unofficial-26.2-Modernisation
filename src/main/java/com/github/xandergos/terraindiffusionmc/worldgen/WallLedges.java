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
    private static final double RISE = 80, UNEVEN = 0.6, WANDER = 40;
    /** Length along the wall over which ledges wander, and over which they fade in and out. */
    private static final double WAVE = 260, FADE_WAVE = 200;
    /** The part of the wall that becomes the cliff, and how many times as steep it stands there as the wall as a whole; what is left of the height is the ledge. */
    private static final double PART = 0.25, STEEPER = 3;
    /** By how much this differs along the wall. */
    private static final double FADES = 0.5;
    private static final long SEED = 0x1ED6E;
    private static final FastNoiseLite NOISE = new FastNoiseLite(63_907);

    static {
        NOISE.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        NOISE.SetFrequency(1f);
    }

    /** How far (m) the ground of height {@code height} (m) at the place (mx, mz) moves for the wall to stand in cliffs between ledges. */
    public static float move(double height, double mx, double mz) {
        double t = (height + WANDER * NOISE.GetNoise((float) (mx / WAVE), (float) (mz / WAVE))) / RISE;
        int k = (int) Math.floor(t);
        if (t < ledge(k)) k--;
        double low = ledge(k), high = ledge(k + 1), off = (t - low) / (high - low) - 0.5;
        // from the middle of the cliff: straight on to its edge, and back to nothing on the way to the ledges over and under it
        double far = Math.abs(off), move = far < 0.5 * PART ? far : 0.5 * PART * (0.5 - far) / (0.5 - 0.5 * PART);
        double cliff = 1 + FADES * NOISE.GetNoise((float) (mx / FADE_WAVE) + 71f, (float) (mz / FADE_WAVE));
        return (float) (Math.min(1, cliff) * Math.signum(off) * (STEEPER - 1) * move * (high - low) * RISE);
    }

    /** Place of ledge k, in mean heights from one to the next; neighbours never change places. */
    private static double ledge(int k) {
        return k + UNEVEN * (Geology.u01(Geology.hash(SEED, k, 0, 0, 1)) - 0.5);
    }
}
