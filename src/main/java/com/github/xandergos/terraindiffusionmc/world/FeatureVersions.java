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
 * of {@link #applySaved}, {@link #applyNew}, {@link #applyClassic}, {@link #storeNew} and {@link #storeClassic}.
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
        changed |= WorldHollows.set(s.getFeatureVersion(WorldHollows.KEY, WorldHollows.BEFORE));
        changed |= WorldTectonics.set(s.getFeatureVersion(WorldTectonics.KEY, WorldTectonics.PLACED));
        // changes no terrain tile
        WorldDeadwood.set(s.getFeatureVersion(WorldDeadwood.KEY, WorldDeadwood.BEFORE));
        WorldDeadwood.consumePending();
        changed |= WorldSlopes.setFromWorld(s);
        // worlds made before the setting too: what is not built yet follows it
        WorldStructures.set(s.getFeatureVersion(WorldStructures.KEY, WorldStructures.DEFAULT));
        WorldStructures.consumePending();
        return changed;
    }

    /** A world being created: every feature at its current version. */
    public static void applyNew() {
        WorldGlacial.set(WorldGlacial.CURRENT);
        WorldHollows.set(WorldHollows.CURRENT);
        WorldTectonics.set(WorldTectonics.forNewWorld());
        WorldDeadwood.set(WorldDeadwood.pendingOrDefault());
        WorldSlopes.setFromConfig();
        WorldStructures.set(WorldStructures.pendingOrDefault());
    }

    /** A played world without saved settings: the classic versions. */
    public static void applyClassic() {
        WorldGlacial.set(WorldGlacial.CLASSIC);
        WorldHollows.set(WorldHollows.BEFORE);
        WorldTectonics.set(WorldTectonics.PLACED);
        WorldDeadwood.set(WorldDeadwood.BEFORE);
        WorldSlopes.setFromConfig();
        WorldStructures.set(WorldStructures.DEFAULT);
    }

    /** Stores the current versions in a new world's settings. */
    public static void storeNew(WorldScaleSettingsState s) {
        s.setFeatureVersion(WorldGlacial.KEY, WorldGlacial.CURRENT);
        s.setFeatureVersion(WorldHollows.KEY, WorldHollows.CURRENT);
        s.setFeatureVersion(WorldTectonics.KEY, WorldTectonics.version());
        s.setFeatureVersion(WorldDeadwood.KEY, WorldDeadwood.pendingOrDefault());
        WorldSlopes.store(s);
        s.setFeatureVersion(WorldStructures.KEY, WorldStructures.pendingOrDefault());
    }

    /** Stores the classic versions in the settings of a played world that had none. */
    public static void storeClassic(WorldScaleSettingsState s) {
        s.setFeatureVersion(WorldGlacial.KEY, WorldGlacial.CLASSIC);
        s.setFeatureVersion(WorldHollows.KEY, WorldHollows.BEFORE);
        s.setFeatureVersion(WorldTectonics.KEY, WorldTectonics.PLACED);
        s.setFeatureVersion(WorldDeadwood.KEY, WorldDeadwood.BEFORE);
        WorldSlopes.store(s);
        s.setFeatureVersion(WorldStructures.KEY, WorldStructures.DEFAULT);
    }
}
