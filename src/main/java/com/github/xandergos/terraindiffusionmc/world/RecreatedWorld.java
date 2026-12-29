package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.village.SettlementBook;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.sun.SunWorld;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * "Re-create" in the list of worlds: a new world with the choices of an old one. The game itself takes over the seed, the game rules (body temperature
 * and wind hazards among them) and the dimensions, and with those the scale. All else stands in this mod's own files and would be lost: a world of the Earth
 * would come back with the ordinary continents, and without a planet.
 *
 * <p>What the creation screen offers becomes its choice there ({@link #choose}). What it does not offer waits here until the first start of the new world:
 * the relief of the hills, scree slopes, dunes, caves and the kind of rock, which a new world otherwise takes from the mod's settings of the day, and the sun and the
 * explorer's villages, which are chosen inside a world.
 */
public final class RecreatedWorld {
    /** The choices of a world: its settings, the mode of its sun, and whether its explorer shows every village. */
    record Choices(WorldScaleSettingsState settings, String sun, boolean allVillages) {
    }

    static volatile @Nullable Choices read, waiting, starting;

    private RecreatedWorld() {
    }

    /**
     * The world type the creation screen starts with. The game takes every world with noise for its own "Default" one and would throw the dimensions of the old
     * world away: an ordinary Minecraft world with the same seed. For ours it is "Terrain Diffusion", which has a screen of its own and so keeps the dimensions.
     */
    public static Optional<ResourceKey<WorldPreset>> worldType(WorldDimensions old, Optional<ResourceKey<WorldPreset>> found) {
        boolean ours = old.get(LevelStem.OVERWORLD).filter(s -> s.generator() instanceof NoiseBasedChunkGenerator).flatMap(s -> s.type().unwrapKey())
                .map(ResourceKey::identifier).map(Identifier::getNamespace).filter("terrain-diffusion-mc"::equals).isPresent();
        return ours ? Optional.of(ResourceKey.create(Registries.WORLD_PRESET, Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "terrain_diffusion"))) : found;
    }

    /** Reads the choices of the world in this folder; none if it is not one of ours. */
    public static void read(Path world) {
        read = null;
        Path data = DimensionType.getStorageFolder(Level.OVERWORLD, world).resolve("data");
        CompoundTag settings = file(data, WorldScaleSettingsState.TYPE);
        if (settings == null) return;
        CompoundTag sun = file(data, SunWorld.Settings.TYPE), villages = file(data, SettlementBook.TYPE);
        WorldScaleSettingsState.TYPE.codec().parse(NbtOps.INSTANCE, settings)
                .resultOrPartial(e -> org.slf4j.LoggerFactory.getLogger("terrain-diffusion-mc").warn("Terrain Diffusion: the choices of the world to be created again are not readable: {}", e))
                .filter(WorldScaleSettingsState::hasExplicitScale)
                .ifPresent(s -> read = new Choices(s, sun == null ? "default" : sun.getStringOr("mode", "default"), villages == null || villages.getBooleanOr("maps_show_all", true)));
    }

    private static @Nullable CompoundTag file(Path data, SavedDataType<?> type) {
        Path file = type.id().withSuffix(".dat").resolveAgainst(data);
        if (!Files.isRegularFile(file)) return null;
        try {
            return NbtIo.readCompressed(file, NbtAccounter.uncompressedQuota()).getCompoundOrEmpty("data");
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger("terrain-diffusion-mc").warn("Terrain Diffusion: {} is not readable, the world to be created again starts without its choices", file, e);
            return null;
        }
    }

    /** What was read becomes the choices of the creation screen that has just been opened, where they can be changed like any others. */
    public static void choose() {
        Choices c = read;
        read = null;
        if (c == null) return;
        WorldScaleSettingsState s = c.settings;
        WorldScaleSelectionState.setPendingScale(s.getScale());
        AzonalBiomeToggles.setPending(AzonalBiomeToggles.fromKeys(s.getDisabledBiomes()));
        WorldRivers.setPending(s.hasRivers());
        ContinentSize.setPending(s.getContinentSize());
        WorldPlanet.setPending(s.getPlanetVersion() == WorldPlanet.ENDLESS ? WorldPlanet.ENDLESS : WorldPlanet.CURRENT);
        WorldCalendar.setPendingStartMonth(Season.monthOfDoy(Season.dayOfYearOfDay(s.getCalendarOffsetDays())));
        WorldFarming.setPending(s.getFarming());
        WorldBiomes.setPending(s.getBiomeVersion());
        WorldFlora.setPending(s.getFloraVersion());
        int wood = s.getFeatureVersion(WorldDeadwood.KEY, WorldDeadwood.BEFORE);
        WorldDeadwood.setPending(wood == WorldDeadwood.BEFORE ? WorldDeadwood.DEFAULT : wood);   // (a new world has a say in it)
        WorldStructures.setPending(s.getFeatureVersion(WorldStructures.KEY, WorldStructures.DEFAULT));
        WorldSprings.setPending(s.getFeatureVersion(WorldSprings.KEY, WorldSprings.DEFAULT));
        waiting = c;
    }

    /** A new creation screen starts from the usual choices: what was chosen on an earlier one, for a world that was then not created, is forgotten. */
    public static void forget() {
        WorldScaleSelectionState.consumePendingScale();
        AzonalBiomeToggles.consumePending();
        WorldRivers.consumePending();
        ContinentSize.clearPending();
        WorldPlanet.consumePending();
        WorldCalendar.clearPending();
        WorldFarming.clearPending();
        WorldBiomes.consumePending();
        WorldFlora.consumePending();
        WorldDeadwood.consumePending();
        WorldStructures.consumePending();
        WorldSprings.consumePending();
        waiting = null;
    }

    /** A new world's land is about to be made: the shapes of the ground that the creation screen does not offer. */
    static void applyLand() {
        Choices c = waiting;
        if (c == null) return;
        WorldSlopes.setFromWorld(c.settings);
        WorldDunes.setFromWorld(c.settings);
        WorldRock.setFromOld(c.settings);
        WorldCaves.setFromWorld(c.settings);
    }

    /** The new world's settings are being stored: from here on nothing is left for a later one. */
    static void take() {
        starting = waiting;
        waiting = null;
    }

    /** The world runs. */
    public static void started(MinecraftServer server) {
        Choices c = starting;
        starting = null;
        if (c == null) return;
        if (!c.sun.equals("default")) SunWorld.setMode(server, c.sun);
        if (!c.allVillages && SettlementBook.get() != null) SettlementBook.get().setShowAll(false);
    }
}
