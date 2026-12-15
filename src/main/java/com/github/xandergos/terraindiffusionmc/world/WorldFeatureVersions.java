package com.github.xandergos.terraindiffusionmc.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;

/**
 * Per-world generation versions of features added after the main settings record filled up, kept in
 * their own small saved file ({@code data/terrain-diffusion-mc/terrain_diffusion_feature_versions.dat})
 * as a name to version map. A feature missing from the map reads 0 (classic), so worlds made before
 * a feature existed keep generating the chunks they always did; a new world stores every feature's
 * current version.
 *
 * <p>Each feature owns one entry of {@link #FEATURES}: adding a feature is one line there, and
 * moving one to a top-level settings field later changes only this file.
 */
public final class WorldFeatureVersions extends SavedData {
    /** Feature name to the version a new world gets. Sibling features add one line each. */
    private static final Map<String, Integer> FEATURES = Map.of(
            "soils", WorldSoils.CURRENT   // soils by climate and rock (feat-soils)
    );

    private static final Codec<WorldFeatureVersions> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("versions", Map.of()).forGetter(s -> s.versions)
    ).apply(i, WorldFeatureVersions::new));

    public static final SavedDataType<WorldFeatureVersions> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "terrain_diffusion_feature_versions"),
            () -> new WorldFeatureVersions(Map.of()), CODEC, null);

    private final Map<String, Integer> versions;

    private WorldFeatureVersions(Map<String, Integer> versions) {
        this.versions = new HashMap<>(versions);
    }

    /** The stored version of a feature (0 when this world has never stored one). */
    public int get(String feature) {
        return versions.getOrDefault(feature, 0);
    }

    /** Applies the versions to the runtime switches. */
    private void apply() {
        WorldSoils.set(get("soils"));
    }

    /** Sets the runtime switches for a world as {@code WorldScaleManager.prepareForServer} sees it. */
    public static void prepare(MinecraftServer server, boolean newWorld) {
        WorldFeatureVersions saved = null;
        try {
            Path root = server.getWorldPath(LevelResource.ROOT).normalize();
            Path data = DimensionType.getStorageFolder(Level.OVERWORLD, root).resolve("data");
            if (Files.isDirectory(data)) {
                saved = new SavedDataStorage(data, server.getFixerUpper(), server.registryAccess()).get(TYPE);
            }
        } catch (Exception ignored) {
            // read again, properly, in initialize
        }
        if (saved != null) saved.apply();
        else if (newWorld) new WorldFeatureVersions(FEATURES).apply();
        else new WorldFeatureVersions(Map.of()).apply();
    }

    /**
     * Loads (or creates) the world's versions and sets the runtime switches. A world created now
     * stores every feature's current version; a world played before stores nothing new and so
     * reads 0 for features it never had. Called on every world load, so a world opened after
     * another in the same session never inherits the previous world's switches.
     */
    public static void initialize(ServerLevel overworld, boolean newWorld) {
        WorldFeatureVersions s = overworld.getDataStorage().computeIfAbsent(TYPE);
        if (newWorld && s.versions.isEmpty()) {
            s.versions.putAll(FEATURES);
            s.setDirty();
        }
        s.apply();
    }

    /** Back to today's versions when no world is open (the explorer). */
    public static void reset() {
        new WorldFeatureVersions(FEATURES).apply();
    }
}
