package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Runtime access for world-scoped terrain scale.
 */
public final class WorldScaleManager {
    public static final int DEFAULT_SCALE = 2;
    private static final int MIN_SCALE = 1;
    /** Highest scale offered on the world-creation screen; 8 is experimental. */
    public static final int MAX_SCALE = 8;
    /** Scales above this lower the sea level and need their own dimension type and noise settings. */
    public static final int MAX_STANDARD_SCALE = 6;
    /** The world of 1 block = 1 metre: a kind of its own, not one of the scales offered (cubic chunks, on trial). */
    public static final int METRE = 30;
    /** The lowest block of a world of that scale (its dimension type, {@code metre}). */
    public static final int METRE_MIN_Y = -11_104;
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("terrain-diffusion-mc");

    private static volatile int currentScale = DEFAULT_SCALE;
    /** Whether the world being started had no saved chunks (set in {@link #prepareForServer}). */
    private static volatile boolean startingNewWorld = true;
    /** The continent size {@link #prepareForServer} built the terrain with, to spot a later change. */
    private static volatile ContinentSize preparedContinents = ContinentSize.DEFAULT;

    private WorldScaleManager() {
    }

    /**
     * Called when a server starts, before any level exists. Vanilla begins its stronghold
     * search (which asks the biome source, and so the terrain) while the overworld is still
     * being built, before {@link #initializeForWorld} runs. Taking the scale from the overworld's
     * dimension type and the seed from the world settings here means even those first lookups
     * see this world's terrain, not the previous world's or the defaults.
     */
    public static void prepareForServer(MinecraftServer server) {
        HeightConverter.clearWorldLimits();
        RiverWater.setActive(false);
        var settings = server.getWorldGenSettings();
        Integer typeScale = settings.dimensions().get(LevelStem.OVERWORLD)
                .map(LevelStem::type)
                .flatMap(Holder::unwrapKey)
                .map(WorldScaleManager::scaleFromKey)
                .orElse(null);
        ExactPlaces.set(settings.dimensions().get(LevelStem.OVERWORLD).map(s -> ExactPlaces.metres(s.type().value())).orElse(false));
        // the creation screen's choices belong to a world being created, never to one already played
        startingNewWorld = !hasOverworldChunks(server);
        Integer pending = startingNewWorld ? WorldScaleSelectionState.peekPendingScale() : null;
        currentScale = typeScale != null ? typeScale : pending != null ? pending : DEFAULT_SCALE;
        // the world's switches too, so those first lookups see this world's biomes and rivers
        WorldScaleSettingsState saved = readSavedSettings(server);
        if (saved != null && saved.hasExplicitScale()) {
            AzonalBiomeToggles.setDisabled(AzonalBiomeToggles.fromKeys(saved.getDisabledBiomes()));
            WorldRivers.set(saved.hasRivers());
            WorldTerrain.set(saved.getTerrainVersion());
            WorldDecor.set(saved.getDecorVersion());
            WorldStrata.set(saved.getStrataVersion());
            WorldRelief.set(saved.getReliefVersion());
            WorldBiomes.set(saved.getBiomeVersion());
            WorldGround.set(saved.getGroundVersion());
            WorldFlora.set(saved.getFloraVersion());
            WorldCoast.set(saved.getCoastVersion());
            WorldSeaIce.set(WorldSeaIce.saved(saved));   // feature versions
            WorldSoils.set(saved.getFeatureVersion(WorldSoils.KEY));
            WorldDesert.set(saved.getDesertVersion());   // feat-desert
            FeatureVersions.applySaved(saved);
            WorldFalls.set(saved.getFeatureVersion(WorldFalls.KEY));   // waterfalls
            ContinentSize.set(saved.getContinentSize());
            WorldCalendar.apply(saved.getCalendarOffsetDays());
            WorldFarming.set(saved.getFarming());
            WorldPlanet.set(saved.getPlanetVersion(), saved.getContinentSize(), currentScale);
        } else if (startingNewWorld) {   // a new world: what the creation screen chose, and today's terrain
            AzonalBiomeToggles.setDisabled(AzonalBiomeToggles.getPendingOrEmpty());
            WorldRivers.set(WorldRivers.pendingOrDefault());
            WorldTerrain.set(WorldTerrain.CURRENT);
            WorldDecor.set(WorldDecor.CURRENT);
            WorldStrata.set(WorldStrata.CURRENT);
            WorldRelief.set(WorldRelief.CURRENT);
            WorldBiomes.set(WorldBiomes.pendingOrDefault());
            WorldGround.set(WorldGround.CURRENT);
            WorldFlora.set(WorldFlora.pendingOrDefault());
            WorldCoast.set(WorldCoast.CURRENT);
            WorldSeaIce.set(WorldSeaIce.CURRENT);   // feature versions
            WorldSoils.set(WorldSoils.CURRENT);
            WorldDesert.set(WorldDesert.CURRENT);   // feat-desert
            FeatureVersions.applyNew();
            WorldFalls.set(WorldFalls.CURRENT);   // waterfalls
            ContinentSize.set(ContinentSize.pendingOrDefault());
            WorldCalendar.apply(WorldCalendar.offsetForStartMonth(WorldCalendar.pendingStartMonthOrDefault()));
            WorldFarming.set(WorldFarming.pendingOrDefault());
            Integer pendingPlanet = WorldPlanet.peekPending();
            WorldPlanet.set(pendingPlanet != null ? pendingPlanet
                            : WorldPlanet.defaultFor(ContinentSize.current(), currentScale),
                    ContinentSize.current(), currentScale);
        } else {   // a played world without saved settings: the defaults
            AzonalBiomeToggles.setDisabled(java.util.Set.of());
            WorldRivers.set(true);
            WorldTerrain.set(WorldTerrain.CURRENT);
            WorldDecor.set(WorldDecor.CURRENT);
            // its chunks already show the classic rock layers: keep them seamless
            WorldStrata.set(WorldStrata.CLASSIC);
            WorldRelief.set(WorldRelief.CLASSIC);
            WorldBiomes.set(WorldBiomes.CLASSIC);
            WorldGround.set(WorldGround.CLASSIC);
            WorldFlora.set(WorldFlora.CLASSIC);
            WorldCoast.set(WorldCoast.CLASSIC);
            WorldSeaIce.set(WorldSeaIce.CLASSIC);   // feature versions
            WorldSoils.set(WorldSoils.CLASSIC);
            WorldDesert.set(WorldDesert.CLASSIC);   // feat-desert
            FeatureVersions.applyClassic();
            WorldFalls.set(WorldFalls.NONE);   // waterfalls
            ContinentSize.set(ContinentSize.DEFAULT);
            WorldCalendar.apply(0L);
            WorldFarming.set(WorldFarming.GENTLE);
            WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, currentScale);
        }
        preparedContinents = ContinentSize.current();
        Path kept = server.getWorldPath(LevelResource.ROOT).normalize().resolve("terrain-diffusion");
        if (WorldDeltas.all()) KeptMouths.close();
        else KeptMouths.open(kept, overworldRegions(server), settings.options().seed());
        com.github.xandergos.terraindiffusionmc.pipeline.KeptPlanet.open(kept, settings.options().seed());
        com.github.xandergos.terraindiffusionmc.hydro.KeptDeltas.open(kept, settings.options().seed());
        com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.startWorld(settings.options().seed());
    }

    /**
     * Whether the overworld of the world being started already has saved chunks, i.e. it has
     * been played before (a world just made on the creation screen has none yet).
     */
    private static boolean hasOverworldChunks(MinecraftServer server) {
        try {
            Path region = overworldRegions(server);
            if (!Files.isDirectory(region)) return false;
            try (var files = Files.list(region)) {
                return files.findAny().isPresent();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private static Path overworldRegions(MinecraftServer server) {
        return DimensionType.getStorageFolder(Level.OVERWORLD, server.getWorldPath(LevelResource.ROOT).normalize()).resolve("region");
    }

    /**
     * The settings saved with the world being started, read before its overworld exists (from
     * the overworld's data folder, where {@link #initializeForWorld} keeps them); null for a new
     * world or when they cannot be read.
     */
    private static WorldScaleSettingsState readSavedSettings(MinecraftServer server) {
        try {
            Path root = server.getWorldPath(LevelResource.ROOT).normalize();
            Path data = DimensionType.getStorageFolder(Level.OVERWORLD, root).resolve("data");
            if (!Files.isDirectory(data)) return null;
            return new SavedDataStorage(data, server.getFixerUpper(), server.registryAccess())
                    .get(WorldScaleSettingsState.TYPE);
        } catch (Exception e) {
            LOGGER.warn("Terrain Diffusion: world settings not readable before the overworld loads; "
                    + "the first terrain lookups (strongholds, spawn) may use the defaults", e);
            return null;
        }
    }

    /** Forgets the per-world limits when a server stops, so nothing carries over to the next world. */
    public static void resetAfterServer() {
        HeightConverter.clearWorldLimits();
        ExactPlaces.set(false);
        RiverWater.setActive(false);
        WorldDeltas.set(WorldDeltas.CURRENT);
        WorldSeaDepth.set(WorldSeaDepth.TRUE_SHALLOWS);
        WorldReefs.set(WorldReefs.ATOLLS);
        KeptMouths.close();
        com.github.xandergos.terraindiffusionmc.hydro.KeptDeltas.close();
        // the explorer, used with no world open, shows the original continents
        ContinentSize.set(ContinentSize.DEFAULT);
        WorldCalendar.apply(0L);
        WorldFarming.set(WorldFarming.GENTLE);
        // and today's biome borders
        WorldBiomes.set(WorldBiomes.CURRENT);
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, DEFAULT_SCALE);
        WorldFlora.set(WorldFlora.CURRENT);
        WorldSeaIce.set(WorldSeaIce.CURRENT);   // feature versions
        WorldSoils.set(WorldSoils.CURRENT);
        WorldShapes.set(WorldShapes.CURRENT);
        WorldSlopes.reset();
        WorldDunes.reset();
        // --- disturbance (feat-disturbance) ---
        WorldDisturbance.reset();
    }

    /**
     * Loads or creates per-world scale settings and sets the active runtime value.
     *
     * <p>If the world has no explicit stored scale yet, this applies that of its dimension
     * type, otherwise the pending world-creation selection, otherwise {@value #DEFAULT_SCALE}.
     *
     * <p>26.1 migration: {@code ServerWorld} → {@link ServerLevel},
     * {@code getPersistentStateManager().getOrCreate(TYPE)} →
     * {@code getDataStorage().computeIfAbsent(TYPE)} ({@code DimensionDataStorage}
     * was renamed to {@code SavedDataStorage} and exposed on both the server and
     * the level).
     */
    public static void initializeForWorld(ServerLevel serverWorld) {
        WorldScaleSettingsState worldScaleSettingsState = serverWorld.getDataStorage()
                .computeIfAbsent(WorldScaleSettingsState.TYPE);
        boolean planetCreatedNow = false;

        if (!worldScaleSettingsState.hasExplicitScale() && !startingNewWorld) {
            // a played world without saved settings: the creation screen's choices are not its own
            WorldScaleSelectionState.consumePendingScale();
            AzonalBiomeToggles.consumePending();
            WorldRivers.consumePending();
            ContinentSize.consumePending();
            WorldCalendar.consumePending();
            WorldFarming.consumePending();
            WorldBiomes.consumePending();
            WorldPlanet.consumePending();
            WorldFlora.consumePending();
            Integer typeScale = scaleFromDimensionType(serverWorld);
            worldScaleSettingsState.setScale(typeScale != null ? typeScale : DEFAULT_SCALE);
            worldScaleSettingsState.setTerrainVersion(WorldTerrain.CURRENT);
            worldScaleSettingsState.setDecorVersion(WorldDecor.CURRENT);
            worldScaleSettingsState.setStrataVersion(WorldStrata.CLASSIC);
            worldScaleSettingsState.setReliefVersion(WorldRelief.CLASSIC);
            // its chunks already show the classic biome borders
            worldScaleSettingsState.setBiomeVersion(WorldBiomes.CLASSIC);
            worldScaleSettingsState.setGroundVersion(WorldGround.CLASSIC);
            // and the endless plane
            worldScaleSettingsState.setPlanetVersion(WorldPlanet.ENDLESS);
            // and the plants of the biome lists
            worldScaleSettingsState.setFloraVersion(WorldFlora.CLASSIC);
            worldScaleSettingsState.setCoastVersion(WorldCoast.CLASSIC);
            WorldSeaIce.save(worldScaleSettingsState, WorldSeaIce.CLASSIC);   // feature versions
            worldScaleSettingsState.setFeatureVersion(WorldSoils.KEY, WorldSoils.CLASSIC);
            worldScaleSettingsState.setDesertVersion(WorldDesert.CLASSIC);   // feat-desert
            FeatureVersions.storeClassic(worldScaleSettingsState);
            worldScaleSettingsState.setFeatureVersion(WorldFalls.KEY, WorldFalls.NONE);   // waterfalls
        } else if (!worldScaleSettingsState.hasExplicitScale()) {
            Integer pendingScale = WorldScaleSelectionState.consumePendingScale();
            Integer typeScale = scaleFromDimensionType(serverWorld);
            // (as in prepareForServer: a world type chosen after the scale brings its own dimension, and that is what the land has to fit)
            int resolvedScale = typeScale != null ? typeScale : pendingScale != null ? pendingScale : DEFAULT_SCALE;
            worldScaleSettingsState.setScale(resolvedScale);
            // a new world: take the biome switches chosen on the creation screen
            java.util.Set<com.github.xandergos.terraindiffusionmc.worldgen.TDBiome> pendingDisabled =
                    AzonalBiomeToggles.consumePending();
            if (pendingDisabled != null) {
                worldScaleSettingsState.setDisabledBiomes(AzonalBiomeToggles.toKeys(pendingDisabled));
            }
            Boolean pendingRivers = WorldRivers.consumePending();
            if (pendingRivers != null) worldScaleSettingsState.setRivers(pendingRivers);
            worldScaleSettingsState.setTerrainVersion(WorldTerrain.CURRENT);
            worldScaleSettingsState.setDecorVersion(WorldDecor.CURRENT);
            worldScaleSettingsState.setStrataVersion(WorldStrata.CURRENT);
            worldScaleSettingsState.setReliefVersion(WorldRelief.CURRENT);
            worldScaleSettingsState.setDesertVersion(WorldDesert.CURRENT);   // feat-desert
            Integer pendingBiomes = WorldBiomes.consumePending();
            worldScaleSettingsState.setBiomeVersion(pendingBiomes != null ? pendingBiomes : WorldBiomes.CURRENT);
            worldScaleSettingsState.setGroundVersion(WorldGround.CURRENT);
            Integer pendingFlora = WorldFlora.consumePending();
            worldScaleSettingsState.setFloraVersion(pendingFlora != null ? pendingFlora : WorldFlora.CURRENT);
            worldScaleSettingsState.setCoastVersion(WorldCoast.CURRENT);
            WorldSeaIce.save(worldScaleSettingsState, WorldSeaIce.CURRENT);   // feature versions
            worldScaleSettingsState.setFeatureVersion(WorldSoils.KEY, WorldSoils.CURRENT);
            FeatureVersions.storeNew(worldScaleSettingsState);
            worldScaleSettingsState.setFeatureVersion(WorldFalls.KEY, WorldFalls.CURRENT);   // waterfalls
            ContinentSize pendingContinents = ContinentSize.consumePending();
            if (pendingContinents != null) worldScaleSettingsState.setContinentSize(pendingContinents);
            Integer pendingStartMonth = WorldCalendar.consumePending();
            if (pendingStartMonth != null) {
                worldScaleSettingsState.setCalendarOffsetDays(WorldCalendar.offsetForStartMonth(pendingStartMonth));
            }
            WorldFarming pendingFarming = WorldFarming.consumePending();
            if (pendingFarming != null) worldScaleSettingsState.setFarming(pendingFarming);
            // a planet for the Supercontinent and Earth presets, unless "Endless" was chosen
            Integer pendingPlanet = WorldPlanet.consumePending();
            ContinentSize sizeChosen = worldScaleSettingsState.getContinentSize();
            int planet = pendingPlanet != null ? pendingPlanet : WorldPlanet.defaultFor(sizeChosen, resolvedScale);
            if (!WorldPlanet.supports(sizeChosen) || !WorldPlanet.fits(resolvedScale)) {
                if (planet != WorldPlanet.ENDLESS) {
                    LOGGER.warn("Terrain Diffusion: a planet needs the Supercontinent or Earth preset and a scale up to {}; "
                            + "this world ({}, scale {}) is endless", WorldPlanet.MAX_FIT_SCALE, sizeChosen.id, resolvedScale);
                }
                planet = WorldPlanet.ENDLESS;
            }
            worldScaleSettingsState.setPlanetVersion(planet);
            planetCreatedNow = planet != WorldPlanet.ENDLESS;
        } else {
            AzonalBiomeToggles.consumePending();
            WorldRivers.consumePending();
            ContinentSize.consumePending();
            WorldCalendar.consumePending();
            WorldFarming.consumePending();
            WorldBiomes.consumePending();
            WorldPlanet.consumePending();
            WorldFlora.consumePending();
        }

        int stored = clampScale(worldScaleSettingsState.getScale());
        boolean scaleChanged = stored != currentScale;
        if (scaleChanged) {
            LOGGER.info("Terrain Diffusion: world scale {} (server start assumed {})", stored, currentScale);
        }
        currentScale = stored;
        int seaLevel = serverWorld.getChunkSource().getGenerator().getSeaLevel();
        HeightConverter.setWorldLimits(seaLevel, serverWorld.getMaxY());
        RiverWater.setActive(SeaLevelShift.isOurs(serverWorld.getChunkSource().getGenerator()));
        if (seaLevel > HeightConverter.defaultSeaLevelForScale(currentScale)) {
            LOGGER.warn("Terrain Diffusion: scale {} expects sea level {} but this world's generator uses {}; "
                            + "the highest peaks will be compressed under the build limit (Y {}).",
                    currentScale, HeightConverter.defaultSeaLevelForScale(currentScale), seaLevel, serverWorld.getMaxY());
        }
        boolean biomesChanged = AzonalBiomeToggles.setDisabled(
                AzonalBiomeToggles.fromKeys(worldScaleSettingsState.getDisabledBiomes()));
        boolean riversChanged = WorldRivers.set(worldScaleSettingsState.hasRivers());
        boolean terrainChanged = WorldTerrain.set(worldScaleSettingsState.getTerrainVersion());
        WorldDecor.set(worldScaleSettingsState.getDecorVersion());
        WorldStrata.set(worldScaleSettingsState.getStrataVersion());
        boolean reliefChanged = WorldRelief.set(worldScaleSettingsState.getReliefVersion());
        boolean bordersChanged = WorldBiomes.set(worldScaleSettingsState.getBiomeVersion());
        boolean groundChanged = WorldGround.set(worldScaleSettingsState.getGroundVersion());
        WorldFlora.set(worldScaleSettingsState.getFloraVersion());
        if (WorldFlora.enabled()) {
            com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraFeature.prepare(serverWorld.registryAccess());
        }
        groundChanged |= WorldCoast.set(worldScaleSettingsState.getCoastVersion());
        bordersChanged |= WorldSeaIce.set(WorldSeaIce.saved(worldScaleSettingsState));   // feature versions
        // soils change blocks under the surface only, no tile
        WorldSoils.set(worldScaleSettingsState.getFeatureVersion(WorldSoils.KEY));
        bordersChanged |= WorldDesert.set(worldScaleSettingsState.getDesertVersion());   // feat-desert
        boolean featuresChanged = FeatureVersions.applySaved(worldScaleSettingsState);
        bordersChanged |= WorldFalls.set(worldScaleSettingsState.getFeatureVersion(WorldFalls.KEY));   // waterfalls
        // a changed continent size rebuilds the pipeline in LocalTerrainProvider.init, which follows
        ContinentSize.set(worldScaleSettingsState.getContinentSize());
        WorldCalendar.apply(worldScaleSettingsState.getCalendarOffsetDays());
        WorldFarming.set(worldScaleSettingsState.getFarming());
        boolean planetChanged = WorldPlanet.set(worldScaleSettingsState.getPlanetVersion(),
                worldScaleSettingsState.getContinentSize(), currentScale);
        if (WorldPlanet.active()) {
            LOGGER.info("Terrain Diffusion: planet world (version {}): {}", WorldPlanet.version(),
                    WorldPlanet.describe(currentScale));
            // a new planet: the world border beyond the margin past its edges (never in the way, still a bound)
            if (planetCreatedNow) PlanetWrap.setBorder(serverWorld);
        }
        if (ContinentSize.current() != preparedContinents) {
            LOGGER.warn("Terrain Diffusion: continent size {} differs from the {} assumed at server start; "
                            + "lookups made before the overworld loaded (strongholds, spawn) used the wrong land",
                    ContinentSize.current().id, preparedContinents.id);
        }
        if (biomesChanged || riversChanged || terrainChanged || reliefChanged || bordersChanged || groundChanged || planetChanged
                || featuresChanged || scaleChanged) {
            com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.startWorld(serverWorld.getSeed());
        }
        LOGGER.info("Terrain Diffusion: rivers and lakes {}, terrain version {}, decor version {} (ground decorations {}), "
                        + "strata version {}, relief version {}, biome version {}, ground version {}, flora version {}, continents {}, calendar offset {} days (today {}), farming {}",
                WorldRivers.enabled() ? "on" : "off", WorldTerrain.version(), WorldDecor.version(),
                WorldDecor.groundDecorations() ? "on" : "off", WorldStrata.version(), WorldRelief.version(), WorldBiomes.version(), WorldGround.version(), WorldFlora.version(), ContinentSize.current().id,
                worldScaleSettingsState.getCalendarOffsetDays(),
                com.github.xandergos.terraindiffusionmc.weather.Season.format(
                        com.github.xandergos.terraindiffusionmc.weather.Season.dayIndex(serverWorld.getOverworldClockTime())),
                WorldFarming.current().id);
        LOGGER.info("Terrain Diffusion: planet version {}, coast version {}, sea ice version {}, soil version {}, "
                        + "desert version {}, glacial version {}, waterfalls version {}, shapes version {}",
                WorldPlanet.version(), WorldCoast.version(), WorldSeaIce.version(), WorldSoils.version(),
                WorldDesert.version(), WorldGlacial.version(), WorldFalls.version(), WorldShapes.version());
        // --- disturbance (feat-disturbance) ---
        WorldDisturbance.initialize(serverWorld, startingNewWorld);
    }

    /**
     * The scale named by the overworld's dimension type ({@code terrain_diffusion_scale_N}),
     * used when no scale was stored or chosen (e.g. a world made by a dedicated server).
     */
    private static Integer scaleFromDimensionType(ServerLevel serverWorld) {
        return serverWorld.dimensionTypeRegistration().unwrapKey().map(WorldScaleManager::scaleFromKey).orElse(null);
    }

    /** N for {@code terrain-diffusion-mc:terrain_diffusion_scale_N} and the default for the world type's own {@code terrain_diffusion}, else null. */
    private static Integer scaleFromKey(ResourceKey<DimensionType> key) {
        String path = key.identifier().getPath();
        if (path.equals("metre") && "terrain-diffusion-mc".equals(key.identifier().getNamespace()) && com.github.xandergos.terraindiffusionmc.cubic.TallWorlds.ON) return METRE;
        if (!"terrain-diffusion-mc".equals(key.identifier().getNamespace())
                || !path.startsWith("terrain_diffusion_scale_")) {
            return key.identifier().toString().equals("terrain-diffusion-mc:terrain_diffusion") ? DEFAULT_SCALE : null;
        }
        try {
            return clampScale(Integer.parseInt(path.substring("terrain_diffusion_scale_".length())));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Returns the currently active world scale.
     */
    public static int getCurrentScale() {
        return currentScale;
    }

    /**
     * Updates world scale for the currently loaded world and persists it immediately.
     */
    public static void setCurrentScale(ServerLevel serverWorld, int configuredScale) {
        int clampedScale = clampScale(configuredScale);
        WorldScaleSettingsState worldScaleSettingsState = serverWorld.getDataStorage()
                .computeIfAbsent(WorldScaleSettingsState.TYPE);
        worldScaleSettingsState.setScale(clampedScale);
        currentScale = clampedScale;
    }

    /**
     * Clamps world scale to supported runtime bounds.
     */
    public static int clampScale(int configuredScale) {
        if (configuredScale == METRE && com.github.xandergos.terraindiffusionmc.cubic.TallWorlds.ON) return METRE;
        return Math.max(MIN_SCALE, Math.min(MAX_SCALE, configuredScale));
    }
}
