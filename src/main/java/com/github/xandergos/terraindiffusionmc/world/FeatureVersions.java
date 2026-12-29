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
        changed |= WorldShapes.set(s.getFeatureVersion(WorldShapes.KEY, WorldShapes.BEFORE));
        changed |= WorldTectonics.set(s.getFeatureVersion(WorldTectonics.KEY, WorldTectonics.PLACED));
        // changes no terrain tile
        WorldDeadwood.set(s.getFeatureVersion(WorldDeadwood.KEY, WorldDeadwood.BEFORE));
        WorldDeadwood.consumePending();
        changed |= WorldSlopes.setFromWorld(s);
        changed |= WorldDunes.setFromWorld(s);
        changed |= WorldBrooks.set(s.getFeatureVersion(WorldBrooks.KEY, WorldBrooks.SWINGING));
        changed |= WorldDeltas.set(s.getFeatureVersion(WorldDeltas.KEY, WorldDeltas.BY_MOUTH));
        changed |= WorldRock.set(s.getFeatureVersion(WorldRock.KEY, WorldRock.PROVINCES));
        changed |= WorldFalls.set(s.getFeatureVersion(WorldFalls.KEY, WorldFalls.NONE));
        changed |= WorldSeaDepth.set(s.getFeatureVersion(WorldSeaDepth.KEY, WorldSeaDepth.ROOT));
        changed |= WorldReefs.set(s.getFeatureVersion(WorldReefs.KEY, WorldReefs.NONE));
        WorldPatches.set(s.getFeatureVersion(WorldPatches.KEY, WorldPatches.SCATTERED));
        WorldCaves.set(s.getFeatureVersion(WorldCaves.KEY, WorldCaves.GAME));
        WorldCastles.set(s.getFeatureVersion(WorldCastles.KEY, WorldCastles.POINTED));
        // worlds made before the setting too: what is not built yet follows it
        WorldStructures.set(s.getFeatureVersion(WorldStructures.KEY, WorldStructures.DEFAULT));
        WorldStructures.consumePending();
        changed |= WorldSprings.set(s.getFeatureVersion(WorldSprings.KEY, WorldSprings.NONE));
        WorldSprings.consumePending();
        return changed;
    }

    /** A world being created: every feature at its current version. */
    public static void applyNew() {
        WorldGlacial.set(WorldGlacial.CURRENT);
        WorldShapes.set(WorldShapes.CURRENT);
        WorldTectonics.set(WorldTectonics.forNewWorld());
        WorldDeadwood.set(WorldDeadwood.pendingOrDefault());
        WorldSlopes.setFromConfig();
        WorldDunes.setFromConfig();
        WorldBrooks.set(WorldBrooks.CURRENT);
        WorldDeltas.set(WorldDeltas.forNewWorld());
        WorldRock.set(WorldRock.forNewWorld());
        WorldFalls.set(WorldFalls.CURRENT);
        WorldSeaDepth.set(WorldSeaDepth.forNewWorld());
        WorldReefs.set(WorldReefs.forNewWorld());
        WorldPatches.set(WorldPatches.CURRENT);
        WorldCaves.set(WorldCaves.forNewWorld());
        WorldCastles.set(WorldCastles.CURRENT);
        WorldStructures.set(WorldStructures.pendingOrDefault());
        WorldSprings.set(WorldSprings.pendingOrDefault());
        RecreatedWorld.applyLand();
    }

    /** A played world without saved settings: the classic versions. */
    public static void applyClassic() {
        WorldGlacial.set(WorldGlacial.CLASSIC);
        WorldShapes.set(WorldShapes.BEFORE);
        WorldTectonics.set(WorldTectonics.PLACED);
        WorldDeadwood.set(WorldDeadwood.BEFORE);
        WorldSlopes.setFromConfig();
        WorldDunes.setFromOldOption();
        WorldBrooks.set(WorldBrooks.SWINGING);
        WorldDeltas.set(WorldDeltas.BY_MOUTH);
        WorldRock.set(WorldRock.PROVINCES);
        WorldFalls.set(WorldFalls.NONE);
        WorldSeaDepth.set(WorldSeaDepth.ROOT);
        WorldReefs.set(WorldReefs.NONE);
        WorldPatches.set(WorldPatches.SCATTERED);
        WorldCaves.set(WorldCaves.GAME);
        WorldCastles.set(WorldCastles.POINTED);
        WorldStructures.set(WorldStructures.DEFAULT);
        WorldSprings.set(WorldSprings.NONE);
    }

    /** Stores the current versions in a new world's settings. */
    public static void storeNew(WorldScaleSettingsState s) {
        s.setFeatureVersion(WorldGlacial.KEY, WorldGlacial.CURRENT);
        s.setFeatureVersion(WorldShapes.KEY, WorldShapes.CURRENT);
        s.setFeatureVersion(WorldTectonics.KEY, WorldTectonics.version());
        s.setFeatureVersion(WorldDeadwood.KEY, WorldDeadwood.pendingOrDefault());
        WorldSlopes.store(s);
        WorldDunes.store(s);
        s.setFeatureVersion(WorldBrooks.KEY, WorldBrooks.CURRENT);
        s.setFeatureVersion(WorldDeltas.KEY, WorldDeltas.version());
        s.setFeatureVersion(WorldRock.KEY, WorldRock.version());
        s.setFeatureVersion(WorldFalls.KEY, WorldFalls.CURRENT);
        s.setFeatureVersion(WorldSeaDepth.KEY, WorldSeaDepth.version());
        s.setFeatureVersion(WorldReefs.KEY, WorldReefs.version());
        s.setFeatureVersion(WorldPatches.KEY, WorldPatches.CURRENT);
        s.setFeatureVersion(WorldCaves.KEY, WorldCaves.version());
        s.setFeatureVersion(WorldCastles.KEY, WorldCastles.CURRENT);
        s.setFeatureVersion(WorldStructures.KEY, WorldStructures.pendingOrDefault());
        s.setFeatureVersion(WorldSprings.KEY, WorldSprings.pendingOrDefault());
        RecreatedWorld.take();
    }

    /** Stores the classic versions in the settings of a played world that had none. */
    public static void storeClassic(WorldScaleSettingsState s) {
        s.setFeatureVersion(WorldGlacial.KEY, WorldGlacial.CLASSIC);
        s.setFeatureVersion(WorldShapes.KEY, WorldShapes.BEFORE);
        s.setFeatureVersion(WorldTectonics.KEY, WorldTectonics.PLACED);
        s.setFeatureVersion(WorldDeadwood.KEY, WorldDeadwood.BEFORE);
        WorldSlopes.store(s);
        WorldDunes.store(s);
        s.setFeatureVersion(WorldBrooks.KEY, WorldBrooks.SWINGING);
        s.setFeatureVersion(WorldDeltas.KEY, WorldDeltas.BY_MOUTH);
        s.setFeatureVersion(WorldRock.KEY, WorldRock.PROVINCES);
        s.setFeatureVersion(WorldFalls.KEY, WorldFalls.NONE);
        s.setFeatureVersion(WorldSeaDepth.KEY, WorldSeaDepth.ROOT);
        s.setFeatureVersion(WorldReefs.KEY, WorldReefs.NONE);
        s.setFeatureVersion(WorldPatches.KEY, WorldPatches.SCATTERED);
        s.setFeatureVersion(WorldCaves.KEY, WorldCaves.GAME);
        s.setFeatureVersion(WorldCastles.KEY, WorldCastles.POINTED);
        s.setFeatureVersion(WorldStructures.KEY, WorldStructures.DEFAULT);
        s.setFeatureVersion(WorldSprings.KEY, WorldSprings.NONE);
    }
}
