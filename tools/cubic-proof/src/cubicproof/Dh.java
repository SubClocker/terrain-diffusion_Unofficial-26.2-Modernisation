package cubicproof;

import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.config.IDhApiConfigValue;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * -Dtd.run=dh -Dtd.spawn=x,z, with Distant Horizons in the mods folder: what it does in a world of 1 block = 1 metre. With -Dtd.dh=alone nobody tells it to rest, and
 * the run only says what happens; else it has to rest there (draw nothing, make nothing, take in no chunk: its data on the disk do not grow), have all its settings
 * back outside, unchanged on the disk too, and work in an ordinary world after it; then the first world once more.
 */
final class Dh {
    private static final boolean ALONE = System.getProperty("td.dh", "").equals("alone");
    private static final int VIEW = Integer.getInteger("td.view", 8);

    static void run(ClientGameTestContext ctx) {
        Proof.say("Distant Horizons " + DhApi.getModVersion() + ", its interface " + DhApi.getApiMajorVersion() + "." + DhApi.getApiMinorVersion() + "." + DhApi.getApiPatchVersion() + (ALONE ? ", left to itself" : ""));
        ctx.waitFor(mc -> DhApi.Delayed.configs != null, 1200);
        Real.must(DhApi.Delayed.configs != null, "Distant Horizons has started");
        noWindows();
        String[] at = System.getProperty("td.spawn").split(",");
        int x = Integer.parseInt(at[0]), z = Integer.parseInt(at[1]);
        String before = settings(), file = file();
        Proof.say("on the title screen: " + before + "; " + heap(ctx));
        net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
        try (TestSingleplayerContext sp = Proof.create(ctx, "terrain-diffusion-mc:metre_land", System.getProperty("td.seed"), () -> ContinentSize.setPending(ContinentSize.EARTH), s -> s.setGenerateStructures(false))) {
            Real.must(WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE, "a world of 1 block = 1 metre");
            Worlds.quiet(sp);
            save = sp.getWorldSave();
            metre(ctx, sp, x, z, "new");
        }
        ctx.waitTicks(40);
        if (!ALONE) back(before, file);
        try (TestSingleplayerContext sp = Proof.create(ctx, "minecraft:flat", "ordinary", () -> {
        })) {
            Worlds.quiet(sp);
            Proof.distance(ctx, VIEW);
            long first = data();
            fly(ctx, sp, 0, 100, 0);
            long last = first;
            for (int i = 0; i < 60 && last <= first; i++) {
                ctx.waitTicks(20);
                last = data();
            }
            Proof.say("an ordinary world: " + heap(ctx));
            Proof.say("an ordinary world after it: " + state() + "; its data " + first + " -> " + last + " bytes");
            if (!ALONE) Real.must(drawing() && !DhApi.Delayed.worldProxy.getReadOnly() && last > first, "Distant Horizons works as before in an ordinary world after it");
        }
        ctx.waitTicks(40);
        try (TestSingleplayerContext sp = save.open()) {
            metre(ctx, sp, x + 700, z, "opened again");
        }
        ctx.waitTicks(40);
        if (!ALONE) back(before, file);
        Real.result();
    }

    private static void metre(ClientGameTestContext ctx, TestSingleplayerContext sp, int x, int z, String which) {
        Proof.distance(ctx, VIEW);
        sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(VIEW));
        long first = data();
        Proof.say(which + ": " + state() + "; its data " + first + " bytes; levels " + levels());
        if (!ALONE) rests(which);
        sp.getServer().runCommand("gamemode spectator @a");
        fly(ctx, sp, x, 120, z);
        int columns = Real.await(ctx, sp, (int) (Math.PI * VIEW * VIEW * 0.9));
        // (it takes in a chunk when it is loaded, changed or saved)
        sp.getServer().runCommand(String.format(Locale.ROOT, "fill %d 150 %d %d 150 %d minecraft:gold_block", x - 8, z - 8, x + 8, z + 8));
        sp.getServer().runCommand("save-all flush");
        for (int i = 0; i < 30; i++) {
            sp.getServer().runCommand(String.format(Locale.ROOT, "tp @a %d 120 %d -90 10", x + i * 10, z));
            ctx.waitTicks(20);
            Proof.meanwhile(ctx);
        }
        long last = data();
        Proof.say(which + ": " + heap(ctx));
        // (from 120 m up the ground lies under the lower edge of the picture)
        sp.getServer().runCommand(String.format(Locale.ROOT, "tp @a %d 60 %d -90 30", x + 300, z));
        ctx.waitTicks(60);
        Path picture = ctx.takeScreenshot("dh_" + (ALONE ? "alone_" : "rests_") + which.replace(' ', '_'));
        Proof.say(which + ": " + columns + " columns stood; after 300 m of flight its data " + first + " -> " + last + " bytes; " + state() + "; picture " + picture.getFileName());
        if (!ALONE) Real.must(last == first, which + ": its data did not grow: " + first + " -> " + last + " bytes");
    }

    private static void fly(ClientGameTestContext ctx, TestSingleplayerContext sp, int x, int y, int z) {
        sp.getServer().runCommand(String.format(Locale.ROOT, "tp @a %d %d %d -90 10", x, y, z));
        ctx.waitTicks(20);
    }

    /** The heap after cleaning, how much of it are objects of Distant Horizons' own classes (its arrays of numbers are not told apart), and what our distant view holds. */
    static String heap(ClientGameTestContext ctx) {
        try {
            String all = (String) java.lang.management.ManagementFactory.getPlatformMBeanServer().invoke(new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"),
                    "gcClassHistogram", new Object[]{new String[0]}, new String[]{String[].class.getName()});   // (cleans first)
            long total = 0, theirs = 0, numbers = 0, kinds = 0;
            for (String line : all.split("\n")) {
                String[] q = line.trim().split("\\s+");
                if (q.length < 4 || !q[0].endsWith(":")) continue;
                long bytes = Long.parseLong(q[2]);
                total += bytes;
                if (q[3].contains("com.seibel") || q[3].contains("DistantHorizons") || q[3].contains("distanthorizons")) {
                    theirs += bytes;
                    kinds++;
                } else if (q[3].matches("\\[+[BSIJFD]")) numbers += bytes;
            }
            if (total == 0) throw new IllegalStateException("no line of the list was understood: " + all.lines().limit(5).toList());
            Runtime r = Runtime.getRuntime();
            long direct = 0;
            for (var b : java.lang.management.ManagementFactory.getPlatformMXBeans(java.lang.management.BufferPoolMXBean.class)) direct += b.getMemoryUsed();
            return String.format(Locale.ROOT, "heap after cleaning %d MB of %d allowed, of it %d MB arrays of numbers (anybody's) and %.1f MB in %d classes of Distant Horizons; %d MB beside the heap; our distant view: %s",
                    total >> 20, r.maxMemory() >> 20, numbers >> 20, theirs / 1048576.0, kinds, direct >> 20, Photon.land(ctx));
        } catch (javax.management.JMException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Distant Horizons wants windows of Java's own; the Java of this test machine has none (libawt_xawt.so), and the first picture it reads would end the game. */
    static void noWindows() {
        System.setProperty("java.awt.headless", "true");
        try {
            var f = java.awt.GraphicsEnvironment.class.getDeclaredField("headless");
            f.setAccessible(true);
            f.set(null, Boolean.TRUE);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        Proof.say("Java without windows of its own: " + java.awt.GraphicsEnvironment.isHeadless());
    }

    static void rests(String which) {
        Real.must(!drawing() && DhApi.Delayed.worldProxy.getReadOnly() && !generating(), which + ": Distant Horizons rests: " + state());
    }

    /** What is to be the same outside, before a world and after it. */
    static String[] outside() {
        return new String[]{settings(), file()};
    }

    static void back(String before, String file) {
        Real.must(settings().equals(before), "outside: its settings are back: " + settings());
        Real.must(file().equals(file), "outside: its settings file is the same to the byte");
    }

    private static List<IDhApiConfigValue<Boolean>> both() {
        return List.of(DhApi.Delayed.configs.graphics().renderingEnabled(), DhApi.Delayed.configs.worldGenerator().enableDistantWorldGeneration());
    }

    private static boolean drawing() {
        return both().get(0).getValue();
    }

    private static boolean generating() {
        return both().get(1).getValue();
    }

    private static String settings() {
        return both().stream().map(v -> v.getValue() + " (own " + v.getTrueValue() + ", from outside " + v.getApiValue() + ")").collect(Collectors.joining(", ", "draws, makes land: ", ""));
    }

    private static String state() {
        return settings() + ", only reads: " + DhApi.Delayed.worldProxy.getReadOnly();
    }

    private static String levels() {
        TreeMap<String, String> m = new TreeMap<>();
        for (IDhApiLevelWrapper l : DhApi.Delayed.worldProxy.getAllLoadedLevelWrappers()) m.put(l.getDimensionName() + " " + l.getLevelType(), l.getMinHeight() + ".." + l.getMaxHeight());
        return m.toString();
    }

    /** All it has on the disk for the world that is open. */
    private static long data() {
        long n = 0;
        for (File dir : (Iterable<File>) () -> folders().iterator()) {
            File[] f = dir.listFiles();
            if (f != null) n += Arrays.stream(f).filter((Predicate<File>) File::isFile).filter(a -> a.getName().toLowerCase(Locale.ROOT).contains("distant")).mapToLong(File::length).sum();
        }
        return n;
    }

    private static java.util.stream.Stream<File> folders() {
        Map<String, File> m = new TreeMap<>();
        for (IDhApiLevelWrapper l : DhApi.Delayed.worldProxy.getAllLoadedLevelWrappers()) if (l.getDhSaveFolder() != null) m.put(l.getDhSaveFolder().getAbsolutePath(), l.getDhSaveFolder());
        return m.values().stream();
    }

    private static String file() {
        try {
            return Files.readString(Path.of("config/DistantHorizons.toml"));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private Dh() {
    }
}
