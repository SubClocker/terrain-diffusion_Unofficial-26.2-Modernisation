package com.github.xandergos.terraindiffusionmc.world;

import com.mojang.serialization.Codec;
import java.util.HashMap;
import java.util.Map;

/**
 * Per-world versions of the newer worldgen features, stored as one nested compound
 * {@code feature_versions} (name -> int) in {@link WorldScaleSettingsState}, so that each feature
 * adds a key here instead of a field to the settings codec (which allows at most 16 fields).
 * A world without a key reads the feature's classic version 0: worlds made before a feature keep
 * generating the chunks they had.
 *
 * <p>To add a feature: a holder like {@link WorldGlacial} with a {@code KEY}, and one line in each
 * of {@link #applySaved}, {@link #applyNew}, {@link #applyClassic} and {@link #storeNew}.
 */
public final class FeatureVersions {
    public static final Codec<Map<String, Integer>> CODEC = Codec.unboundedMap(Codec.STRING, Codec.INT);

    private FeatureVersions() {
    }

    /** A copy safe to mutate. */
    static Map<String, Integer> copy(Map<String, Integer> m) {
        return new HashMap<>(m);
    }

    /** Sets the static holders from a world's saved versions; true if any changed. */
    public static boolean applySaved(WorldScaleSettingsState s) {
        boolean changed = false;
        changed |= WorldGlacial.set(s.getFeatureVersion(WorldGlacial.KEY, WorldGlacial.CLASSIC));
        changed |= WorldErosion.set(s.getFeatureVersion(WorldErosion.KEY, WorldErosion.CLASSIC));
        changed |= WorldTectonics.set(s.getFeatureVersion(WorldTectonics.KEY, WorldTectonics.CLASSIC));
        changed |= WorldFluvial.set(s.getFeatureVersion(WorldFluvial.KEY, WorldFluvial.CLASSIC));
        return changed;
    }

    /** A world being created: every feature at its current version. */
    public static void applyNew() {
        WorldGlacial.set(WorldGlacial.CURRENT);
        WorldErosion.set(WorldErosion.CURRENT);
        WorldTectonics.set(WorldTectonics.CURRENT);
        WorldFluvial.set(WorldFluvial.CURRENT);
    }

    /** A played world without saved settings: the classic versions. */
    public static void applyClassic() {
        WorldGlacial.set(WorldGlacial.CLASSIC);
        WorldErosion.set(WorldErosion.CLASSIC);
        WorldTectonics.set(WorldTectonics.CLASSIC);
        WorldFluvial.set(WorldFluvial.CLASSIC);
    }

    /** Stores the current versions in a new world's settings. */
    public static void storeNew(WorldScaleSettingsState s) {
        s.setFeatureVersion(WorldGlacial.KEY, WorldGlacial.CURRENT);
        s.setFeatureVersion(WorldErosion.KEY, WorldErosion.CURRENT);
        s.setFeatureVersion(WorldTectonics.KEY, WorldTectonics.CURRENT);
        s.setFeatureVersion(WorldFluvial.KEY, WorldFluvial.CURRENT);
    }

    /** Stores the classic versions in the settings of a played world that had none. */
    public static void storeClassic(WorldScaleSettingsState s) {
        s.setFeatureVersion(WorldGlacial.KEY, WorldGlacial.CLASSIC);
        s.setFeatureVersion(WorldErosion.KEY, WorldErosion.CLASSIC);
        s.setFeatureVersion(WorldTectonics.KEY, WorldTectonics.CLASSIC);
        s.setFeatureVersion(WorldFluvial.KEY, WorldFluvial.CLASSIC);
    }
}
