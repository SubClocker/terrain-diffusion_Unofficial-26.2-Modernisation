package com.github.xandergos.terraindiffusionmc.cubic;

import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.storage.DataVersion;
import org.jspecify.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.function.Predicate;

/**
 * A 1:1 world (1 block = 1 metre) opens only where it can be played; everywhere else it is refused before anything is written into it.
 *
 * <p>Whatever does not know such a world must refuse it by itself, earlier versions of this mod and the game without any mod among
 * them. Without the dimension type {@link #DIMENSION_TYPE} the game cannot read the world's own settings, takes new ones with another seed in
 * their place and goes on as soon as any data pack offers it an overworld. What it does respect, before all that and without a "try it
 * anyway", is the name of the line of versions a world belongs to, {@code Version.Series} in {@code level.dat}: it is "main" everywhere,
 * and another one stands in a 1:1 world ({@link #mark}). The game's list of worlds, its opening of a world and its server ask for it.
 */
public final class TrueSize {
    /** The line of versions that 1:1 worlds belong to. Never change it: worlds made before would open in versions that cannot play them. */
    public static final String SERIES = "terrain-diffusion-mc:true_size";
    /** The overworld's dimension type in such a world. */
    public static final String DIMENSION_TYPE = "terrain-diffusion-mc:metre";
    /** The data pack inside the mod that has it. */
    private static final String PACK = "terrain-diffusion-mc:tall";
    /**
     * Mods that put a chunk system or a light engine of their own in the place of the game's, which the tall columns are built on. Nobody has tried them
     * with a 1:1 world yet, and a wrong guess would cost somebody the world.
     */
    private static final List<String> NOT_WITH = List.of("c2me", "scalablelux", "starlight", "moonrise");
    private static final String TEXT = "terrain-diffusion-mc.true_size.";
    /** Around the version's name in {@code level.dat}: what other versions show in "last played in version ...". The list of worlds has room for its first 25 letters only. */
    private static final String NAME = "newest Terrain Diffusion (1:1 world, Minecraft ", NAME_END = ")";

    /** What {@code level.dat} is written from; knows whether its world is a 1:1 world. */
    public interface LevelData {
        void terrainDiffusionMc$setTrueSize(boolean trueSize);
    }

    private TrueSize() {
    }

    // ---- which worlds ----

    /** Whether these are the settings of a 1:1 world. */
    public static boolean is(WorldGenSettings settings) {
        return settings.dimensions().get(LevelStem.OVERWORLD).map(s -> ExactPlaces.metres(s.type().value())).orElse(false);
    }

    /** Whether the {@code level.dat} this comes from has the mark. */
    public static boolean marked(@Nullable DataVersion version) {
        return version != null && SERIES.equals(version.series());
    }

    /** Whether a world's folder holds a 1:1 world, by its overworld's dimension type (for those without the mark). Only reads. */
    public static boolean is(Path world) {
        Path file = world.resolve("data").resolve("minecraft").resolve("world_gen_settings.dat");
        if (!Files.isRegularFile(file)) return false;
        try {
            return NbtIo.readCompressed(file, NbtAccounter.uncompressedQuota()).getCompoundOrEmpty("data").getCompoundOrEmpty("dimensions")
                    .getCompoundOrEmpty("minecraft:overworld").getStringOr("type", "").equals(DIMENSION_TYPE);
        } catch (Exception e) {
            return false;   // the game says itself what is wrong with it
        }
    }

    /**
     * Puts the mark into what is about to be written to {@code level.dat}. Where this class does not exist, the game says "This world cannot be opened in this
     * version. It was last played in version", and then this name: it has to tell the player what is missing.
     */
    public static void mark(CompoundTag levelData) {
        CompoundTag version = levelData.getCompoundOrEmpty("Version");
        version.putString("Series", SERIES);
        version.putString("Name", NAME + SharedConstants.getCurrentVersion().name() + NAME_END);
        levelData.put("Version", version);
    }

    /**
     * The {@code level.dat} of any other world says nothing of 1:1 worlds: the data pack with their dimension type is in every world's list of packs while the option is
     * on, and would be named as missing wherever it is not there.
     */
    public static void leaveOut(CompoundTag levelData) {
        ListTag packs = levelData.getCompoundOrEmpty("DataPacks").getListOrEmpty("Enabled");
        packs.removeIf(p -> p.asString().orElse("").equals(PACK));
    }

    /** The version as this game's list of worlds shows it, for a name written by {@link #mark}. */
    public static MutableComponent shown(String versionName) {
        return Component.translatable(TEXT + "version", versionName.startsWith(NAME) && versionName.endsWith(NAME_END) ? versionName.substring(NAME.length(), versionName.length() - NAME_END.length()) : versionName);
    }

    /**
     * The game keeps the {@code level.dat} before the last one as {@code level.dat_old} and goes back to it when the newer one is damaged: next to a
     * marked one it must have the mark too, or a world from before the mark would open anywhere after a crash.
     */
    public static void markOld(CompoundTag written, Path old) {
        if (!SERIES.equals(series(written)) || !Files.isRegularFile(old)) return;
        try {
            CompoundTag root = NbtIo.readCompressed(old, NbtAccounter.uncompressedQuota());
            if (SERIES.equals(series(root))) return;
            CompoundTag data = root.getCompoundOrEmpty("Data");
            mark(data);
            root.put("Data", data);
            Path made = Files.createTempFile(old.getParent(), "level", ".dat");
            NbtIo.writeCompressed(root, made);
            Files.move(made, old, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger("terrain-diffusion-mc").warn("Terrain Diffusion: {} could not be marked as that of a 1:1 world", old, e);
        }
    }

    private static String series(CompoundTag root) {
        return root.getCompoundOrEmpty("Data").getCompoundOrEmpty("Version").getStringOr("Series", "");
    }

    // ---- whether they can be played here ----

    /** Why no 1:1 world can be made or opened in this game, in one sentence; null if they can. It stays the same until the game ends. */
    public static @Nullable Component obstacle() {
        return Here.OBSTACLE;
    }

    /** What stands over the reason, and under it; {@code there}: whether the world exists already. */
    public static Component title(boolean there) {
        return Component.translatable(TEXT + (there ? "title" : "title_new"));
    }

    public static Component comfort(boolean there) {
        return Component.translatable(TEXT + (there ? "untouched" : "not_made"));
    }

    /** The whole of it, for the log of a server without a window. */
    public static Component refusal(boolean there) {
        return Component.empty().append(title(there)).append(". ").append(obstacle()).append(" ").append(comfort(there));
    }

    /** Whether the option is all that is missing: true if switching it on and starting the game again helps. */
    public static boolean onlySwitchedOff() {
        return !TallSwitch.ON && System.getProperty("td.cubic") == null && obstacle(true, FabricLoader.getInstance()::isModLoaded) == null;
    }

    /** {@link #obstacle()} for a game with the hooks or without, and with these mods. */
    static @Nullable MutableComponent obstacle(boolean on, Predicate<String> loaded) {
        for (String id : NOT_WITH) if (loaded.test(id)) return Component.translatable(TEXT + "other_mod", name(id));
        return on ? null : Component.translatable(TEXT + "switched_off");
    }

    private static String name(String id) {
        return FabricLoader.getInstance().getModContainer(id).map(m -> m.getMetadata().getName()).orElse(id);
    }

    private static final class Here {
        static final Component OBSTACLE = obstacle(TallSwitch.ON, FabricLoader.getInstance()::isModLoaded);
    }
}
