package com.github.xandergos.terraindiffusionmc.weather.core;

/**
 * How the L3 snow and ice state is applied to blocks (FINAL_ATMOSPHERE §7.5, §7.6): snow layers that follow the snow
 * depth, still-water ice, river ice. Pure rules; the world hooks ({@code WorldHooks}, WP1) apply them.
 * Owner WP1: signatures frozen in B0, bodies are WP1's.
 */
public final class SnowIce {
    private SnowIce() {}

    /** Snow depth (m) below which no layer lies. */
    public static final double MIN_DEPTH_M = 0.02;
    /** Ice that forms (m) and ice that bears a player (m). */
    public static final double ICE_FORMS_M = 0.05, ICE_STANDS_M = 0.10;
    /** River reaches flowing faster than this stay open (0..1 flow strength). */
    public static final double RIVER_OPEN_STRENGTH = 0.5;

    /**
     * Snow layers a column should carry: 0 below 2 cm of snow depth, else
     * {@code clamp(1 + floor(depthM / (mpb / 8)), 1, maxLayers)}.
     */
    public static int targetLayers(double snowDepthM, double mpb, int maxLayers) {
        if (!(snowDepthM >= MIN_DEPTH_M) || maxLayers < 1) return 0;
        double perLayer = mpb / 8.0;
        double n = 1 + Math.floor(snowDepthM / perLayer);
        return (int) Math.max(1, Math.min(maxLayers, n));
    }

    /**
     * Whether still water of a {@link WaterKind} (ordinal) is frozen: LAKE or SEA with ice ≥ 5 cm; RIVER only through
     * the river owner's flow-strength accessor ({@code riverStrength} NaN = no accessor: never).
     */
    public static boolean frozen(byte waterKind, double iceThicknessM, double riverStrength) {
        if (!(iceThicknessM >= ICE_FORMS_M)) return false;
        if (waterKind == WaterKind.LAKE.ordinal() || waterKind == WaterKind.SEA.ordinal()) return true;
        if (waterKind == WaterKind.RIVER.ordinal()) return !Double.isNaN(riverStrength) && riverStrength <= RIVER_OPEN_STRENGTH;
        return false;
    }

    /** Whether ice of this thickness bears a player (≥ 10 cm). */
    public static boolean standable(double iceThicknessM) {
        return iceThicknessM >= ICE_STANDS_M;
    }

    /**
     * Hysteresis for snow layers (§16 R14): the layers a column should change to, given its current layers and the
     * target. Adds only while it snows here (precipType 2, or 3 at a snow band), removes only above 0 °C; one layer per visit.
     */
    public static int nextLayers(int current, int target, boolean snowingHere, double tempC) {
        if (target > current && snowingHere) return current + 1;
        if (target < current && tempC > 0) return current - 1;
        return current;
    }
}
