package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

/**
 * Patches of another ground, some tens of metres wide and ragged at the edge: on a desert plain and on scree, soil and
 * stones lie apart from each other over that distance and are not mixed block by block. Of a place in the world alone,
 * so the patches run on over chunk and tile borders.
 */
final class GroundPatches {
    /** From one patch to the next, metres; never under {@link #MIN_BLOCKS} blocks, or the patches of a coarse world were single blocks. */
    private static final double APART_M = 150;
    private static final double MIN_BLOCKS = 16;

    /** The noise is above these on 20, 15 and 10 % of the ground. */
    private static final float EARTH = 0.281f, SOIL_FROM = 0.341f, STONES_FROM = 0.412f;

    private static final FastNoiseLite REG = noise(61_301), SOIL = noise(61_302), STONES = noise(61_303);

    private GroundPatches() {
    }

    /** Bare earth in the stones of a desert plain (20 %). */
    static boolean earth(int x, int z) {
        return at(REG, x, z) > EARTH;
    }

    /** Soil on the fine scree of wet forest country (15 %). */
    static boolean soil(int x, int z) {
        return at(SOIL, x, z) > SOIL_FROM;
    }

    /** Flints and stained rubble on white scree (10 %, by eye: without them it is one flat colour). */
    static boolean stones(int x, int z) {
        return at(STONES, x, z) > STONES_FROM;
    }

    /** Patch noise (-1 to 1) at a column. */
    private static float at(FastNoiseLite kind, int x, int z) {
        double f = Math.min(WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale() / APART_M, 1 / MIN_BLOCKS);
        return kind.at(x * f, z * f);
    }

    private static FastNoiseLite noise(int seed) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(4);
        n.SetFractalGain(0.6f);   // (ragged: patches of 20 m and of 200)
        n.SetFrequency(1f);
        return n;
    }
}
