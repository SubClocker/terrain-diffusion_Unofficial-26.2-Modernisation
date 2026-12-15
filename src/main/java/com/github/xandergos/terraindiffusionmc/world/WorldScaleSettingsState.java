package com.github.xandergos.terraindiffusionmc.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Persisted per-world settings for terrain diffusion.
 *
 * <p>This is stored in the world save via Minecraft's saved-data manager.
 *
 * <p>26.1 migration: {@code PersistentState} → {@link SavedData},
 * {@code PersistentStateType} → {@link SavedDataType}. The type now takes an
 * {@link Identifier} (resolved against the data folder, allowing subdirectories)
 * and a {@link MapCodec} rather than a {@code Codec}. {@code markDirty()} is
 * renamed to {@code setDirty()}.
 */
public final class WorldScaleSettingsState extends SavedData {
    // 26.2: SavedDataType takes a Codec<T> (not MapCodec<T>). SavedData is serialized
    // as a single NBT compound, so a plain Codec is correct here.
    /**
     * The versions added after the first fourteen fields (a codec group holds sixteen at most). Its keys sit
     * beside the others in the same compound; an absent key reads the classic value, so a world made before
     * a feature existed keeps generating as it did.
     */
    private record Later(int flora, int coast, int desert, java.util.Map<String, Integer> features) {
        static final com.mojang.serialization.MapCodec<Later> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                // their plants (chosen per biome: plants by species did not exist)
                Codec.INT.optionalFieldOf("flora_version", 0).forGetter(Later::flora),
                // their beaches (the shore profile did not exist: the classic beach strip)
                Codec.INT.optionalFieldOf("coast_version", 0).forGetter(Later::coast),
                // their decoration-step dunes (the heightmap desert landforms did not exist)
                Codec.INT.optionalFieldOf("desert_version", 0).forGetter(Later::desert),
                // one shared map for the features after that; a missing key is version 0
                Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("feature_versions", java.util.Map.of())
                        .forGetter(Later::features)
        ).apply(i, Later::new));
    }

    private static final Codec<WorldScaleSettingsState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.optionalFieldOf("scale", WorldScaleManager.DEFAULT_SCALE).forGetter(WorldScaleSettingsState::getScale),
            Codec.BOOL.optionalFieldOf("explicit_scale", false).forGetter(WorldScaleSettingsState::hasExplicitScale),
            Codec.STRING.listOf().optionalFieldOf("disabled_biomes", List.of()).forGetter(WorldScaleSettingsState::getDisabledBiomes),
            // worlds saved before the switch existed have rivers
            Codec.BOOL.optionalFieldOf("rivers", true).forGetter(WorldScaleSettingsState::hasRivers),
            // worlds saved before versions existed keep the terrain they were made with
            Codec.INT.optionalFieldOf("terrain_version", WorldTerrain.BILINEAR).forGetter(WorldScaleSettingsState::getTerrainVersion),
            // and their decorations and tree shapes (none of the ground decorations)
            Codec.INT.optionalFieldOf("decor_version", WorldDecor.CLASSIC).forGetter(WorldScaleSettingsState::getDecorVersion),
            // and their rock layers (classic strata)
            Codec.INT.optionalFieldOf("strata_version", WorldStrata.CLASSIC).forGetter(WorldScaleSettingsState::getStrataVersion),
            // and the continents they were made with (the option did not exist: the original ones)
            Codec.STRING.optionalFieldOf("continent_size", ContinentSize.DEFAULT.id)
                    .forGetter(WorldScaleSettingsState::getContinentSizeId),
            // and the calendar of the clock (1 January on day 0): the option did not exist
            Codec.LONG.optionalFieldOf("calendar_offset_days", 0L)
                    .forGetter(WorldScaleSettingsState::getCalendarOffsetDays),
            // and gentle farming (the option did not exist; gentle never makes a crop impossible)
            Codec.STRING.optionalFieldOf("farming", WorldFarming.GENTLE.id)
                    .forGetter(WorldScaleSettingsState::getFarmingId),
            // and their smooth ground (the detailed relief did not exist)
            Codec.INT.optionalFieldOf("relief_version", WorldRelief.CLASSIC).forGetter(WorldScaleSettingsState::getReliefVersion),
            // and their biome borders (the ecotones did not exist: classic, sharp borders)
            Codec.INT.optionalFieldOf("biome_version", WorldBiomes.CLASSIC).forGetter(WorldScaleSettingsState::getBiomeVersion),
            // and their ground shape (the drainage gullies did not exist: the striped gullies)
            Codec.INT.optionalFieldOf("ground_version", WorldGround.CLASSIC).forGetter(WorldScaleSettingsState::getGroundVersion),
            // and their endless plane (planets did not exist)
            Codec.INT.optionalFieldOf("planet_version", WorldPlanet.ENDLESS).forGetter(WorldScaleSettingsState::getPlanetVersion),
            Later.CODEC.forGetter(s -> new Later(s.floraVersion, s.coastVersion, s.desertVersion,
                    java.util.Map.copyOf(s.featureVersions)))
    ).apply(instance, WorldScaleSettingsState::new));

    private int scale;
    private boolean explicitScale;
    private List<String> disabledBiomes;
    private boolean rivers;
    private int terrainVersion;
    private int decorVersion;
    private int strataVersion;
    /** The saved id as read, so an id this version does not know (a newer preset) is written back unchanged. */
    private String continentSizeId;
    private ContinentSize continentSize;
    /** Days added to the clock's day count for the calendar (see {@code Season}): the start month and /td-date. */
    private long calendarOffsetDays;
    /** The saved farming mode id as read (an unknown one is written back unchanged). */
    private String farmingId;
    private WorldFarming farming;
    private int reliefVersion;
    private int biomeVersion;
    private int groundVersion;
    private int planetVersion;
    private int floraVersion;
    private int coastVersion;
    private int desertVersion;
    private final java.util.Map<String, Integer> featureVersions = new java.util.concurrent.ConcurrentSkipListMap<>();

    private WorldScaleSettingsState(int configuredScale, boolean hasExplicitScale, List<String> disabledBiomes,
                                    boolean rivers, int terrainVersion, int decorVersion, int strataVersion,
                                    String continentSize, long calendarOffsetDays, String farming, int reliefVersion,
                                    int biomeVersion, int groundVersion, int planetVersion, Later later) {
        this.scale = WorldScaleManager.clampScale(configuredScale);
        this.explicitScale = hasExplicitScale;
        this.disabledBiomes = new ArrayList<>(disabledBiomes);
        this.rivers = rivers;
        this.terrainVersion = terrainVersion;
        this.decorVersion = decorVersion;
        this.strataVersion = strataVersion;
        this.continentSizeId = continentSize;
        this.continentSize = ContinentSize.byId(continentSize);
        this.calendarOffsetDays = calendarOffsetDays;
        this.farmingId = farming;
        this.farming = WorldFarming.byId(farming);
        this.reliefVersion = reliefVersion;
        this.biomeVersion = biomeVersion;
        this.groundVersion = groundVersion;
        this.planetVersion = planetVersion;
        this.floraVersion = later.flora();
        this.coastVersion = later.coast();
        this.desertVersion = later.desert();
        this.featureVersions.putAll(later.features());
    }

    /** Which vegetation this world generates (see {@link WorldFlora}). */
    public int getFloraVersion() {
        return floraVersion;
    }

    /** Stores this world's vegetation version and marks the state dirty. */
    public void setFloraVersion(int version) {
        this.floraVersion = version;
        setDirty();
    }

    /** Which beaches and coasts this world generates (WorldCoast). */
    public int getCoastVersion() {
        return coastVersion;
    }

    /** Stores this world's coast version and marks the state dirty. */
    public void setCoastVersion(int version) {
        this.coastVersion = version;
        setDirty();
    }

    /** Which desert landforms this world generates (WorldDesert). */
    public int getDesertVersion() {
        return desertVersion;
    }

    /** Stores this world's desert version and marks the state dirty. */
    public void setDesertVersion(int version) {
        this.desertVersion = version;
        setDirty();
    }

    /** The per-feature versions as saved (sea ice, glacial, waterfalls ...); a missing key is version 0. */
    public java.util.Map<String, Integer> getFeatureVersions() {
        return featureVersions;
    }

    /** Version of one feature in this world (0 where never set: a world made before it). */
    public int getFeatureVersion(String key) {
        return featureVersions.getOrDefault(key, 0);
    }

    /** The saved version of a feature, or {@code dflt} when the world has none. */
    public int getFeatureVersion(String key, int dflt) {
        return featureVersions.getOrDefault(key, dflt);
    }

    /** Stores one feature's version and marks the state dirty. */
    public void setFeatureVersion(String key, int version) {
        featureVersions.put(key, version);
        setDirty();
    }

    /** Which walking-scale ground shape this world generates (see {@link WorldGround}). */
    public int getGroundVersion() {
        return groundVersion;
    }

    /** Stores this world's ground version and marks the state dirty. */
    public void setGroundVersion(int version) {
        this.groundVersion = version;
        setDirty();
    }

    /** Whether this world is a planet and which generation of it (see {@link WorldPlanet}). */
    public int getPlanetVersion() {
        return planetVersion;
    }

    /** Stores this world's planet version and marks the state dirty. */
    public void setPlanetVersion(int version) {
        this.planetVersion = version;
        setDirty();
    }

    /** Which biome borders this world generates (see {@link WorldBiomes}). */
    public int getBiomeVersion() {
        return biomeVersion;
    }

    /** Stores this world's biome version and marks the state dirty. */
    public void setBiomeVersion(int version) {
        this.biomeVersion = version;
        setDirty();
    }

    /** Which small-scale relief this world generates (see {@link WorldRelief}). */
    public int getReliefVersion() {
        return reliefVersion;
    }

    /** Stores this world's relief version and marks the state dirty. */
    public void setReliefVersion(int version) {
        this.reliefVersion = version;
        setDirty();
    }

    /**
     * Creates a default state for worlds that do not yet have saved terrain diffusion settings.
     */
    public static WorldScaleSettingsState createDefault() {
        return new WorldScaleSettingsState(WorldScaleManager.DEFAULT_SCALE, false, List.of(), true, WorldTerrain.BILINEAR,
                WorldDecor.CLASSIC, WorldStrata.CLASSIC, ContinentSize.DEFAULT.id, 0L,
                WorldFarming.GENTLE.id, WorldRelief.CLASSIC, WorldBiomes.CLASSIC, WorldGround.CLASSIC, WorldPlanet.ENDLESS,
                new Later(0, 0, 0, java.util.Map.of()));
    }

    /**
     * Type descriptor used by the saved-data manager.
     *
     * <p>The identifier resolves against the world's {@code data/} folder, so this
     * state is stored at {@code data/terrain-diffusion-mc/terrain_diffusion_world_settings.dat}.
     */
    public static final SavedDataType<WorldScaleSettingsState> TYPE =
            new SavedDataType<>(
                    Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "terrain_diffusion_world_settings"),
                    WorldScaleSettingsState::createDefault,
                    CODEC,
                    null);

    /**
     * Returns the currently persisted world scale.
     */
    public int getScale() {
        return scale;
    }

    /**
     * Returns whether this world has an explicitly chosen scale.
     */
    public boolean hasExplicitScale() {
        return explicitScale;
    }

    /**
     * Applies a new persisted world scale and marks the state dirty.
     */
    public void setScale(int configuredScale) {
        this.scale = WorldScaleManager.clampScale(configuredScale);
        this.explicitScale = true;
        setDirty();
    }

    /**
     * Returns the keys (biome paths) of the azonal biomes switched off in this world.
     */
    public List<String> getDisabledBiomes() {
        return disabledBiomes;
    }

    /**
     * Stores the azonal biomes switched off in this world and marks the state dirty.
     */
    public void setDisabledBiomes(List<String> keys) {
        this.disabledBiomes = new ArrayList<>(keys);
        setDirty();
    }

    /** Whether this world has rivers and lakes. */
    public boolean hasRivers() {
        return rivers;
    }

    /** Stores whether this world has rivers and marks the state dirty. */
    public void setRivers(boolean on) {
        this.rivers = on;
        setDirty();
    }

    /** How this world's terrain is built from the model's output (see {@link WorldTerrain}). */
    public int getTerrainVersion() {
        return terrainVersion;
    }

    /** Stores this world's terrain version and marks the state dirty. */
    public void setTerrainVersion(int version) {
        this.terrainVersion = version;
        setDirty();
    }

    public int getDecorVersion() {
        return decorVersion;
    }

    /** Stores this world's decor version and marks the state dirty. */
    public void setDecorVersion(int version) {
        this.decorVersion = version;
        setDirty();
    }

    /** Which rock layers this world generates (see {@link WorldStrata}). */
    public int getStrataVersion() {
        return strataVersion;
    }

    /** Stores this world's strata version and marks the state dirty. */
    public void setStrataVersion(int version) {
        this.strataVersion = version;
        setDirty();
    }

    /** How large this world's land masses are (see {@link ContinentSize}). */
    public ContinentSize getContinentSize() {
        return continentSize;
    }

    /** The saved continent size id (possibly one this version does not know). */
    public String getContinentSizeId() {
        return continentSizeId;
    }

    /** Stores this world's continent size and marks the state dirty. */
    public void setContinentSize(ContinentSize size) {
        this.continentSize = size;
        this.continentSizeId = size.id;
        setDirty();
    }

    /** Days the calendar is ahead of the clock's day count (0: day 0 of the clock is 1 January, Year 1). */
    public long getCalendarOffsetDays() {
        return calendarOffsetDays;
    }

    /** Stores this world's calendar offset and marks the state dirty. */
    public void setCalendarOffsetDays(long days) {
        this.calendarOffsetDays = days;
        setDirty();
    }

    /** How soil and climate change crop growth in this world (see {@link WorldFarming}). */
    public WorldFarming getFarming() {
        return farming;
    }

    /** The saved farming mode id (possibly one this version does not know). */
    public String getFarmingId() {
        return farmingId;
    }

    /** Stores this world's farming mode and marks the state dirty. */
    public void setFarming(WorldFarming mode) {
        this.farming = mode;
        this.farmingId = mode.id;
        setDirty();
    }
}
