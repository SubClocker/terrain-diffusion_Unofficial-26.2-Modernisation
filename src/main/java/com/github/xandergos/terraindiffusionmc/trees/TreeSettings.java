package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/** The settings of living trees in {@code terrain-diffusion-mc.properties}. */
public final class TreeSettings {
    private TreeSettings() {
    }

    /** Speed of growth: 1 as described in the wiki, 0 stops all growth. */
    public static double growthSpeed() {
        return Math.max(0, Math.min(100, TerrainDiffusionConfig.readDouble("trees.growth_speed", 1.0)));
    }

    /** Whether a cut tree comes down as a whole. */
    public static boolean felling() {
        return TerrainDiffusionConfig.readBoolean("trees.felling", true);
    }

    /** Whether falling trees and leaves are shown falling (off: they turn into items at once). */
    public static boolean fallingShown() {
        return TerrainDiffusionConfig.readBoolean("trees.falling_animation", true);
    }

    public static float cutTime() {
        return (float) Math.max(0.05, Math.min(10, TerrainDiffusionConfig.readDouble("trees.cut_time", 1.0)));
    }

    /** Whether trees seed themselves. */
    public static boolean seeding() {
        return TerrainDiffusionConfig.readBoolean("trees.seeding", true);
    }
}
