package com.github.xandergos.terraindiffusionmc.cubic;

import com.mojang.serialization.Lifecycle;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.world.attribute.EnvironmentAttributeMap;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.storage.LevelDataAndDimensions;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelSummary;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.minecraft.world.level.storage.WorldData;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A 1:1 world opened where it cannot be played: is it refused, by the game alone and by the mod, and is not one byte of its folder different afterwards? The game's own
 * reading of worlds is run on folders made here, first as it is ({@code plain}), then with the mod's changes to it (the loader is started for that, without a
 * window, a server or a world), with the option for 1:1 worlds off and on. Fails when the mark in {@code level.dat} or the refusal is taken out.
 */
public final class TrueSizeCheck {
    private static final java.io.PrintStream OUT = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true);
    private static int failed;

    private static void check(boolean ok, String what) {
        OUT.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) failed++;
    }

    /** Without an argument: all parts, each in a program of its own (the option counts from the start of a game). */
    public static void main(String[] a) throws Exception {
        if (a.length == 0) {
            int bad = 0;
            for (String part : new String[]{"plain", "off", "on", "other"}) {
                Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx400m", "-XX:+UseSerialGC", "-cp", System.getProperty("java.class.path"),
                        "-Dtd.cubic=" + (part.equals("on") || part.equals("other")), TrueSizeCheck.class.getName(), part).inheritIO().start();
                if (p.waitFor() != 0) bad++;
            }
            System.exit(bad);
        }
        Path saves = Files.createTempDirectory("true-size");
        try {
            if (a[0].equals("plain")) run(a[0], saves.toString());
            else inTheGame(a[0], saves);
        } finally {
            try (Stream<Path> all = Files.walk(saves)) {
                for (Path f : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(f);
            }
        }
    }

    /** The same with the mod's changes to the game, as the loader puts them in for a game with a window. */
    private static void inTheGame(String part, Path saves) throws Exception {
        String[] path = System.getProperty("java.class.path").split(File.pathSeparator);
        // folders with classes and folders with resources are one mod
        System.setProperty("fabric.classPathGroups", Stream.of(path).filter(p -> Files.isDirectory(Path.of(p))).collect(Collectors.joining(File.pathSeparator)));
        System.setProperty("fabric.development", "true");
        System.setProperty("fabric.unitTest", "true");
        System.setProperty("fabric.gameDir", saves.toString());
        if (part.equals("other")) {   // a mod of that name, with nothing in it
            Path mod = Files.createDirectories(saves.resolve("mod"));
            Files.writeString(mod.resolve("fabric.mod.json"), "{\"schemaVersion\":1,\"id\":\"c2me\",\"version\":\"1\",\"name\":\"Another Mod\"}");
            System.setProperty("fabric.addMods", mod.toString());
        }
        ClassLoader game = new Knot(EnvType.CLIENT).init(new String[0]);
        Thread.currentThread().setContextClassLoader(game);
        try {
            game.loadClass(TrueSizeCheck.class.getName()).getMethod("run", String.class, String.class).invoke(null, part, saves.toString());
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof Exception x ? x : e;
        }
    }

    // ----------------------------------------------------------------

    /** (called by name: with the mod's changes it is the game's own class loader that has this class) */
    public static void run(String part, String folder) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Path saves = Path.of(folder);
        world(saves.resolve("ordinary"), "minecraft:overworld", false);
        world(saves.resolve("marked"), TrueSize.DIMENSION_TYPE, true);
        world(saves.resolve("earlier"), TrueSize.DIMENSION_TYPE, false);
        boolean plain = part.equals("plain"), on = part.equals("on");
        String who = plain ? "the game alone" : part.equals("other") ? "the mod beside C2ME" : "the mod with 1:1 worlds " + part;
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        for (String name : new String[]{"ordinary", "marked", "earlier"}) {
            Map<String, String> before = files(saves.resolve(name));
            boolean refused = !plain && !on && !name.equals("ordinary"), listed = !name.equals("marked") || on;
            try (LevelStorageSource.LevelStorageAccess world = source.validateAndCreateAccess(name)) {
                LevelSummary s = world.fixAndGetSummary();
                check(s.isCompatible() == listed && s.canEdit() == listed && s.canRecreate() == listed, who + ": the world \"" + name + "\" is " + (listed ? "" : "not ") + "one to be played, edited and created again");
                if (plain) check(s.primaryActionActive() == listed, who + ": Play is " + (listed ? "on" : "off"));
                else check(s.primaryActionActive() && s.getInfo().getString().contains("true_size.in_list") == !listed, who + ": Play is on, and the list says that it stays shut: " + !listed);
                if (!plain) check(Window.stops(world, s) == refused, who + ": opening \"" + name + "\" " + (refused ? "stops at the refusal" : "goes on"));
            }
            check(files(saves.resolve(name)).equals(before), who + ": nothing in \"" + name + "\" is different afterwards (" + before.size() + " files)");
        }
        if (plain) {
            check(why(true) == null && why(false).endsWith("switched_off") && why(true, "c2me").endsWith("other_mod") && why(false, "moonrise").endsWith("other_mod") && why(true, "lithium") == null,
                    "what stands in the way: nothing, the option, or a mod that is on the list");
        }
        if (!plain) {
            check(Window.makes(worldOf(false), false), who + ": Create makes an ordinary world");
            if (!part.equals("off")) check(Window.makes(worldOf(true), !on), who + ": Create " + (on ? "makes" : "stops at") + " a 1:1 world" + (on ? "" : " before its folder is there"));   // (switched off, the game has no dimension that tall)
            for (String name : new String[]{"ordinary", "none yet"}) try (LevelStorageSource.LevelStorageAccess place = source.validateAndCreateAccess(name)) {
                check(!serverStops(worldOf(false), place), who + ": a server without a window goes on with an ordinary world" + (name.equals("ordinary") ? "" : " that is not there yet"));
                if (!part.equals("off")) check(serverStops(worldOf(true), place) == !on, who + ": and " + (on ? "goes on with" : "stops at") + " a 1:1 world" + (name.equals("ordinary") ? "" : " that is not there yet") + (on ? "" : ", saying: " + TrueSize.refusal(place.hasWorldData()).getString()));
                check(name.equals("ordinary") || files(saves.resolve(name)).isEmpty(), who + ": nothing is written there");
            }
            String sees = Window.switchShows(), want = on ? "on, for you to choose" : "off and grey, " + (part.equals("other") ? "true_size.other_mod" : "world_settings.true_size.switched_off");
            check(sees.equals(want), who + ": the switch on the world's page, set to 1:1 before, is " + sees);
            written(source, saves, "ordinary", false);
        }
        if (on) written(source, saves, "earlier", true);   // (switched off, the game has no dimension that tall)
        if (failed > 0) System.exit(1);
    }

    /** What the game writes into {@code level.dat} and {@code level.dat_old}, and that a new name changes nothing of it. */
    private static void written(LevelStorageSource source, Path saves, String name, boolean metre) throws Exception {
        WorldData data = worldOf(metre).data();
        Path dir = saves.resolve(name);
        String want = metre ? TrueSize.SERIES : "main";
        try (LevelStorageSource.LevelStorageAccess world = source.validateAndCreateAccess(name)) {
            for (int k = 1; k <= 3; k++) {
                world.saveDataTag(data);
                if (k == 2) world.renameLevel("another name");
                String now = series(dir.resolve("level.dat")), old = series(dir.resolve("level.dat_old"));
                check(now.equals(want) && old.equals(want), "\"" + name + "\" written for the " + k + ". time" + (k == 2 ? " and renamed" : "") + ": level.dat " + now + ", level.dat_old " + old);
            }
        }
        check(NbtIo.readCompressed(dir.resolve("level.dat"), NbtAccounter.unlimitedHeap()).toString().contains("terrain-diffusion-mc") == metre, "the level.dat of \"" + name + "\" " + (metre ? "names" : "does not name") + " this mod");
    }

    /** What the game has in its hands before it starts a world, made or opened. */
    private static LevelDataAndDimensions.WorldDataAndGenSettings worldOf(boolean metre) {
        DimensionType type = new DimensionType(false, true, false, false, 1, -64, metre ? 8192 : 384, 256, HolderSet.empty(), 0, new DimensionType.MonsterSettings(ConstantInt.of(0), 0),
                DimensionType.Skybox.OVERWORLD, CardinalLighting.Type.DEFAULT, EnvironmentAttributeMap.EMPTY, HolderSet.empty(), Optional.empty());
        var settings = new WorldGenSettings(new WorldOptions(1, false, false), new WorldDimensions(Map.of(LevelStem.OVERWORLD, new LevelStem(Holder.direct(type), null))));
        var packs = new WorldDataConfiguration(new DataPackConfig(List.of("vanilla", "terrain-diffusion-mc:tall"), List.of()), FeatureFlags.DEFAULT_FLAGS);
        var data = new PrimaryLevelData(new LevelSettings("w", GameType.CREATIVE, LevelSettings.DifficultySettings.DEFAULT, true, packs), PrimaryLevelData.SpecialWorldProperty.NONE, Lifecycle.stable());
        return new LevelDataAndDimensions.WorldDataAndGenSettings(data, settings);
    }

    /** Whether the start of a server without a window ends where our change to it stands, between reading a world and writing it. No server is started: only that change is called. */
    private static boolean serverStops(LevelDataAndDimensions.WorldDataAndGenSettings world, LevelStorageSource.LevelStorageAccess folder) throws Exception {
        for (Method m : Class.forName("net.minecraft.server.Main").getDeclaredMethods()) if (m.getName().endsWith("terrainDiffusionMc$refuse")) {
            m.setAccessible(true);
            var ci = new org.spongepowered.asm.mixin.injection.callback.CallbackInfo("main", true);
            var stem = new net.minecraft.server.WorldStem(new net.minecraft.server.packs.resources.MultiPackResourceManager(net.minecraft.server.packs.PackType.SERVER_DATA, List.of()), null, null, world);
            m.invoke(null, new String[0], ci, stem, folder);
            return ci.isCancelled();
        }
        return false;   // our change is not in it
    }

    private static String why(boolean on, String... mods) {
        var o = TrueSize.obstacle(on, List.of(mods)::contains);
        return o == null ? null : ((net.minecraft.network.chat.contents.TranslatableContents) o.getContents()).getKey();
    }

    private static String series(Path file) throws Exception {
        return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompoundOrEmpty("Data").getCompoundOrEmpty("Version").getStringOr("Series", "?");
    }

    /** A folder with what the game reads before it opens a world. */
    private static void world(Path dir, String type, boolean mark) throws Exception {
        Files.createDirectories(dir.resolve("data/minecraft"));
        CompoundTag version = new CompoundTag(), data = new CompoundTag(), root = new CompoundTag();
        var now = net.minecraft.SharedConstants.getCurrentVersion();
        version.putString("Name", now.name());
        version.putInt("Id", now.dataVersion().version());
        version.putBoolean("Snapshot", !now.stable());
        version.putString("Series", now.dataVersion().series());
        data.put("Version", version);
        data.putInt("DataVersion", now.dataVersion().version());
        data.putInt("version", 19133);
        data.putLong("LastPlayed", 1);
        data.putString("LevelName", dir.getFileName().toString());
        if (mark) TrueSize.mark(data);
        root.put("Data", data);
        NbtIo.writeCompressed(root, dir.resolve("level.dat"));
        NbtIo.writeCompressed(root, dir.resolve("level.dat_old"));
        CompoundTag stem = new CompoundTag(), stems = new CompoundTag(), settings = new CompoundTag(), file = new CompoundTag();
        stem.putString("type", type);
        stems.put("minecraft:overworld", stem);
        settings.put("dimensions", stems);
        file.put("data", settings);
        NbtIo.writeCompressed(file, dir.resolve("data/minecraft/world_gen_settings.dat"));
    }

    /** Every file but the lock, which the game writes while it looks at a world. */
    private static Map<String, String> files(Path dir) throws Exception {
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> all = Files.walk(dir)) {
            for (Path f : (Iterable<Path>) all::iterator) if (Files.isRegularFile(f) && !f.endsWith("session.lock")) out.put(dir.relativize(f).toString(), java.util.Arrays.hashCode(Files.readAllBytes(f)) + " " + Files.getLastModifiedTime(f));
        }
        return out;
    }

    /** What needs the game's classes for a window; on its own, so that the first part runs without them. */
    private static final class Window {
        /** Whether the way by which the window opens a world ends at the refusal. There is no window here: whoever wants to show something breaks off, and that is how it is noticed. */
        static boolean stops(LevelStorageSource.LevelStorageAccess world, LevelSummary s) throws Exception {
            Object flows = make(net.minecraft.client.gui.screens.worldselection.WorldOpenFlows.class);
            for (Method m : flows.getClass().getDeclaredMethods()) if (m.getName().equals("openWorldCheckVersionCompatibility")) {
                m.setAccessible(true);
                try {
                    m.invoke(flows, world, s, null, (Runnable) () -> { });
                } catch (InvocationTargetException e) {
                    for (StackTraceElement f : e.getCause().getStackTrace()) if (f.getMethodName().contains("terrainDiffusionMc$refuse")) return true;
                    return false;
                }
                throw new IllegalStateException("the game opened a world without a window");
            }
            throw new IllegalStateException("openWorldCheckVersionCompatibility is not there any more");
        }

        /** Whether the button Create of the creation screen comes past the refusal ({@code stops}: whether it must not). */
        static boolean makes(LevelDataAndDimensions.WorldDataAndGenSettings world, boolean stops) throws Exception {
            Object screen = make(net.minecraft.client.gui.screens.worldselection.CreateWorldScreen.class);
            for (Method m : screen.getClass().getDeclaredMethods()) if (m.getName().equals("createWorldAndCleanup")) {
                m.setAccessible(true);
                try {
                    m.invoke(screen, null, world, Optional.empty());
                } catch (InvocationTargetException e) {
                    boolean stopped = false;
                    for (StackTraceElement f : e.getCause().getStackTrace()) stopped |= f.getMethodName().contains("terrainDiffusionMc$refuse");
                    return stopped == stops;
                }
                throw new IllegalStateException("the game made a world without a window");
            }
            throw new IllegalStateException("createWorldAndCleanup is not there any more");
        }

        /** The switch for 1:1 on the page for new worlds, opened with 1:1 chosen before. There are no letters to write with here: the page breaks off after the switch, which is all this looks at. */
        static String switchShows() throws Exception {
            Class<?> c = com.github.xandergos.terraindiffusionmc.client.WorldScaleSettingsScreen.class;
            Object page = make(c);
            var button = net.minecraft.client.gui.components.CycleButton.onOffBuilder(true).create(0, 0, 100, 20, net.minecraft.network.chat.Component.empty(), (b, v) -> { });
            set(page, "trueSize", true);
            set(page, "planet", true);
            set(page, "continents", com.github.xandergos.terraindiffusionmc.world.ContinentSize.EARTH);
            set(page, "trueSizeButton", button);
            Method m = c.getDeclaredMethod("refreshTrueSize");
            m.setAccessible(true);
            try {
                m.invoke(page);
            } catch (InvocationTargetException e) {
                // (no letters)
            }
            if (button.active) return get(page, "trueSize").equals(true) && button.getValue() ? "on, for you to choose" : "off";
            Object holder = null, text = null;
            for (Class<?> k = button.getClass(); k != null && holder == null; k = k.getSuperclass())
                for (var f : k.getDeclaredFields()) if (f.getType().getSimpleName().equals("WidgetTooltipHolder")) { f.setAccessible(true); holder = f.get(button); }
            for (var f : holder.getClass().getDeclaredFields()) if (f.getType() == net.minecraft.client.gui.components.Tooltip.class) { f.setAccessible(true); text = f.get(holder); }
            for (var f : text.getClass().getDeclaredFields()) if (f.getType() == net.minecraft.network.chat.Component.class && f.getName().equals("message")) { f.setAccessible(true); text = f.get(text); break; }
            String key = ((net.minecraft.network.chat.contents.TranslatableContents) ((net.minecraft.network.chat.Component) text).getContents()).getKey();
            return (get(page, "trueSize").equals(false) && !button.getValue() ? "off" : "on") + " and grey, " + key.replace("terrain-diffusion-mc.", "");
        }

        private static void set(Object o, String field, Object value) throws Exception {
            var f = o.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(o, value);
        }

        private static Object get(Object o, String field) throws Exception {
            var f = o.getClass().getDeclaredField(field);
            f.setAccessible(true);
            return f.get(o);
        }

        private static Object make(Class<?> c) throws Exception {
            var f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            f.setAccessible(true);
            return ((sun.misc.Unsafe) f.get(null)).allocateInstance(c);
        }
    }
}
