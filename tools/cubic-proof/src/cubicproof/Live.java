package cubicproof;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.StartProgress;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * -Dtd.run=live -Dtd.live=true -Dtd.hidden=file: a metre world with the terrain models at work inside the game. Some windows under the first place are taken as not kept, so the
 * models have to make them while the world is opened. The tiles made of them are compared with the same tiles made of the kept windows, after the world was opened again.
 */
final class Live {
    private static final int REACH = 256, FALLS = 12;
    private static final String CHECKS = "scale; made by the models inside the game; the comparison itself; windows as the kept ones; falling through nothing; walking, flying, digging, building; memory and files; after loading, all columns; shaft, pillar and torch after loading; tiles as with the kept windows; no tick waited for land";

    static void run(ClientGameTestContext ctx) {
        Worlds.clocks(ctx);
        Waits.ticks(50);
        Proof.say("checks to come: " + CHECKS);
        int[] top = Peak.place("td.spawn");
        ctx.runOnClient(mc -> mc.options.renderDistance().set(5));
        Real.small(ctx, true);
        stages();
        java.nio.file.Path save;
        Map<Long, SavedColumns.Column> last;
        Map<String, LocalTerrainProvider.HeightmapData> live = new LinkedHashMap<>();
        Hands.Done done;
        long t = System.nanoTime();
        try (TestSingleplayerContext sp = Proof.create(ctx, "terrain-diffusion-mc:metre_land", System.getProperty("td.seed"), () -> ContinentSize.setPending(ContinentSize.EARTH), s -> s.setGenerateStructures(true))) {
            Proof.say(String.format("the world is there after %.0f s; scale %d; %s", (System.nanoTime() - t) / 1e9, WorldScaleManager.getCurrentScale(), memory()));
            Real.game = sp;
            Real.must(WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE, "scale: the world knows that it is one of 1 block = 1 metre");
            save = sp.getWorldSave().getSaveDirectory();
            Worlds.quiet(sp);
            for (String c : new String[]{"time set noon", "weather clear", "gamemode spectator @a"}) sp.getServer().runCommand(c);
            Real.stand(ctx, sp, top[0], top[1]);
            Proof.say(String.format("LIVE: ground stands after %.0f s from the press of the button; %s", (System.nanoTime() - t) / 1e9, memory()));
            tiles(ctx, top, live);
            windows();
            falls(ctx, sp, top[0], top[1]);
            done = Hands.work(ctx, sp, top[0], top[1], "summit");
            Proof.say(Waits.ticks());
            System.gc();
            Proof.say(String.format("MEMORY: %d MB of the heap used after cleaning, %d allowed, view distance 5; ", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory() >> 20, Runtime.getRuntime().maxMemory() >> 20) + memory());
            last = Real.standing(sp);
        }
        Real.written(save, last);
        var file = SavedColumns.read(save, Real.BOTTOM, Real.SECTIONS);
        // from here on every window is read from the folder: the same tiles once more, without the models
        store("hide", false);
        int made = made().size();
        t = System.nanoTime();
        try (TestSingleplayerContext sp = new net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl(ctx, save).open()) {
            Proof.say(String.format("the saved world is open after %.0f s", (System.nanoTime() - t) / 1e9));
            Real.game = sp;
            Worlds.quiet(sp);
            var p = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition());
            Real.stand(ctx, sp, p.getX(), p.getZ());
            Real.loaded(sp, save, file, file.keySet(), "after loading, all columns");
            Hands.again(ctx, sp, done);
            Real.named(sp, save, file);
            Map<String, LocalTerrainProvider.HeightmapData> kept = new LinkedHashMap<>();
            tiles(ctx, top, kept);
            Real.must(made().size() == made, "the comparison itself: the second time " + (made().size() - made) + " windows were made by the models, 0 are wanted");
            same(live, kept);
            Proof.say(Waits.ticks());
            Real.must(Waits.byLand == 0, "no tick of the server had to wait for the land: " + Waits.byLand + " did");
        }
        Real.result();
    }

    /** What the loading line has to say, whenever it changes, with the seconds since the last change. */
    static void stages() {
        Thread t = new Thread(() -> {
            StartProgress.Stage was = StartProgress.stage();
            int tiles = 0;
            long from = System.nanoTime();
            while (true) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    return;
                }
                StartProgress.Stage now = StartProgress.stage();
                if (now != was || StartProgress.tilesMade() != tiles && now != StartProgress.Stage.NONE) {
                    Proof.say(String.format(Locale.ROOT, "STAGE %s -> %s, tiles %d, after %.1f s; %s", was, now, StartProgress.tilesMade(), (System.nanoTime() - from) / 1e9, memory()));
                    from = System.nanoTime();
                }
                was = now;
                tiles = StartProgress.tilesMade();
            }
        }, "td-stages");
        t.setDaemon(true);
        t.start();
    }

    /** The program's memory as the system counts it, now and at most so far. */
    static String memory() {
        long now = -1, most = -1;
        try {
            for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of("/proc/self/status"))) {
                if (l.startsWith("VmRSS")) now = Long.parseLong(l.replaceAll("\\D", "")) >> 10;
                if (l.startsWith("VmHWM")) most = Long.parseLong(l.replaceAll("\\D", "")) >> 10;
            }
        } catch (java.io.IOException e) {
            // (stays -1)
        }
        long heap = Runtime.getRuntime().totalMemory();
        return String.format("memory of the program %d MB, at most so far %d, Java's heap %d MB taken, %d in use", now, most, heap >> 20, heap - Runtime.getRuntime().freeMemory() >> 20);
    }

    /** The nine tiles round the place, as they are kept in memory; those that nobody asked for yet are asked for. */
    private static void tiles(ClientGameTestContext ctx, int[] at, Map<String, LocalTerrainProvider.HeightmapData> into) {
        long t = System.nanoTime();
        while (into.size() < 9) {
            for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
                int x = at[0] + i * REACH, z = at[1] + j * REACH;
                var d = LocalTerrainProvider.peekTile(x, z);
                if (d != null) into.putIfAbsent((x >> 8 << 8) + "," + (z >> 8 << 8), d);
            }
            if (into.size() == 9) break;
            if (System.nanoTime() - t > 1_200_000_000_000L) throw new IllegalStateException("only " + into.size() + " of 9 tiles in 20 minutes");
            LocalTerrainProvider.requestTiles(at[0] - REACH, at[1] - REACH, at[0] + REACH, at[1] + REACH);
            ctx.waitTicks(20);
        }
        Proof.say(String.format(Locale.ROOT, "nine tiles are at hand after %.0f s: %s", (System.nanoTime() - t) / 1e9, into.keySet()));
    }

    @SuppressWarnings("unchecked")
    private static List<Object[]> made() {
        try {
            return new ArrayList<>((List<Object[]>) Class.forName("com.github.xandergos.terraindiffusionmc.infinitetensor.MemoryTileStore").getField("MADE").get(null));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void store(String field, boolean on) {
        try {
            Class.forName("com.github.xandergos.terraindiffusionmc.infinitetensor.MemoryTileStore").getField(field).setBoolean(null, on);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What the models made in this game: all that were taken away are there, how long one took, and how far it is off the kept one. */
    private static void windows() {
        Map<String, double[]> sum = new TreeMap<>();
        int hidden = 0, asked = 0, other = 0, bare = 0;
        try {
            for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of(System.getProperty("td.hidden")))) if (!l.isBlank()) asked++;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        for (Object[] m : made()) {
            String kind = ((String) m[0]).split(" ")[0];
            double[] v = sum.computeIfAbsent(kind, k -> new double[6]);
            v[0]++;
            v[1] += (double) m[1];
            v[2] += (double) m[2];
            v[3] += (long) m[3];
            v[4] += (long) m[4];
            v[5] = Math.max(v[5], (double) m[5]);
            if ((boolean) m[7]) hidden++;
            else if (!kind.equals("init_latent_map")) other++;
            if ((long) m[3] == 0 && !kind.equals("init_latent_map")) bare++;
        }
        sum.forEach((k, v) -> Proof.say(String.format(Locale.ROOT, "WINDOWS %s: %.0f made, %.1f s each by the clock, %.1f s each of processor time; %.0f of %.0f values differ from the kept ones, largest %.3g", k, v[0], v[1] / v[0], v[2] / v[0], v[4], v[3], v[5])));
        Real.must(hidden >= asked && asked > 0 && sum.size() == 4, "made by the models inside the game: " + hidden + " of " + asked + " windows that were taken away, of " + sum.size() + " of 4 kinds; besides " + other + " others, " + bare + " of all without a kept one to compare with");
        double differ = sum.values().stream().mapToDouble(v -> v[4]).sum(), values = sum.values().stream().mapToDouble(v -> v[3]).sum();
        Proof.compared((long) values, 100_000, "values of windows");
        Real.must(differ == 0, String.format(Locale.ROOT, "windows as the kept ones: %.0f of %.0f values differ", differ, values));
    }

    /** From four blocks over the ground at twelve places: the player has to come to rest on it, for the server and for the window (on snow he stands up to a block higher: its layers are no ground in the game's list). */
    private static void falls(ClientGameTestContext ctx, TestSingleplayerContext sp, int x, int z) {
        sp.getServer().runCommand("gamemode creative @a");
        StringBuilder no = new StringBuilder();
        int tried = 0, powder = 0;
        for (int k = 0; tried < FALLS && k < 60; k++) {
            double a = k * 2.399963, r = 5 + 55 * Math.sqrt((k + 0.5) / 60);
            int px = x + (int) Math.round(r * Math.cos(a)), pz = z + (int) Math.round(r * Math.sin(a));
            int[] g = sp.getServer().computeOnServer(s -> {
                int y = s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, px, pz);
                for (int i = -1; i <= 3; i++) if (s.overworld().getBlockState(new BlockPos(px, y + i, pz)).is(Blocks.POWDER_SNOW)) return new int[]{y, 1};
                return new int[]{y, 0};
            });
            if (g[1] == 1) {
                powder++;
                continue;
            }
            tried++;
            sp.getServer().runCommand(String.format(Locale.ROOT, "tp @a %d.5 %d %d.5 0 30", px, g[0] + 4, pz));
            int waited = 0;
            boolean down = false;
            for (; waited < 60 && !down; waited++) {
                ctx.runOnClient(mc -> {
                    mc.player.getAbilities().flying = false;
                    mc.player.onUpdateAbilities();
                });
                ctx.waitTicks(10);
                down = ctx.computeOnClient(mc -> mc.player.onGround() && !mc.player.isSpectator() && Math.abs(mc.player.getX() - px - 0.5) < 1.5 && Math.abs(mc.player.getZ() - pz - 0.5) < 1.5);
            }
            ctx.waitTicks(20);
            Vec3 here = ctx.computeOnClient(mc -> mc.player.position()), there = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).position());
            int[] now = sp.getServer().computeOnServer(s -> {
                int hi = -99_999, lo = 99_999;
                for (double i : new double[]{-0.3, 0.3}) for (double j : new double[]{-0.3, 0.3}) {
                    int y = s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(there.x + i), (int) Math.floor(there.z + j));
                    hi = Math.max(hi, y);
                    lo = Math.min(lo, y);
                }
                return new int[]{lo, hi};
            });
            if (!down || here.distanceTo(there) > 0.3 || there.y > now[1] + 1.01 || there.y < now[0] - 1.01) no.append(String.format(Locale.ROOT, "; at %d %d: %s, server y %.2f, window y %.2f, ground %d to %d", px, pz, down ? "on the ground" : "never came to rest", there.y, here.y, now[0], now[1]));
        }
        Proof.compared(tried, FALLS, "places to fall on");
        Real.must(no.isEmpty(), "falling through nothing: at " + tried + " places from 4 blocks over the ground" + (no.isEmpty() ? " the player came to rest on it, server and window alike" : no) + "; " + powder + " places with loose snow left out");
    }

    private static void same(Map<String, LocalTerrainProvider.HeightmapData> live, Map<String, LocalTerrainProvider.HeightmapData> kept) {
        // the comparison itself: one height of one tile raised by a metre has to be found
        var some = live.values().iterator().next();
        String at = live.keySet().iterator().next();
        some.heightmap[17][23]++;
        TreeMap<String, long[]> planted = new TreeMap<>();
        differ("", some, kept.get(at), planted, 0);
        some.heightmap[17][23]--;
        long found = planted.values().stream().mapToLong(v -> v[1]).sum();
        TreeMap<String, long[]> all = new TreeMap<>();
        long before = 0;
        for (var e : live.entrySet()) {
            if (e.getValue() == kept.get(e.getKey())) throw new IllegalStateException("NOTHING COMPARED: the tile " + e.getKey() + " is the same object, it was not made again");
            if (e.getKey().equals(at)) {
                TreeMap<String, long[]> one = new TreeMap<>();
                differ("", e.getValue(), kept.get(at), one, 0);
                before = one.values().stream().mapToLong(v -> v[1]).sum();
            }
            differ("", e.getValue(), kept.get(e.getKey()), all, 0);
        }
        Real.must(Math.abs(found - before) == 1, "the comparison itself: a height changed by one metre on purpose changes the count by " + Math.abs(found - before));
        long values = all.values().stream().mapToLong(v -> v[0]).sum(), other = all.values().stream().mapToLong(v -> v[1]).sum();
        Proof.compared(values, 9 * 65_536, "values of tiles");
        StringBuilder b = new StringBuilder();
        all.forEach((k, v) -> b.append(k).append(' ').append(v[1]).append(" of ").append(v[0]).append(v[1] > 0 ? ", largest " + v[2] / 1000.0 : "").append("; "));
        Real.must(other == 0, "tiles as with the kept windows: " + other + " of " + values + " values of " + live.size() + " tiles differ: " + b);
    }

    /** Counts for every field of a tile: values compared, how many differ, and by how much at most (in thousandths). */
    private static void differ(String name, Object a, Object b, TreeMap<String, long[]> out, int deep) {
        long[] v = out.computeIfAbsent(name.isEmpty() ? "tile" : name, k -> new long[3]);
        if (a == null || b == null || a.getClass() != b.getClass()) {
            v[0]++;
            if (a != b) v[1]++;
            return;
        }
        Class<?> c = a.getClass();
        if (a instanceof Number || a instanceof Boolean || a instanceof Character || a instanceof String || a instanceof Enum) {
            v[0]++;
            if (!a.equals(b)) {
                v[1]++;
                if (a instanceof Number n) v[2] = Math.max(v[2], Math.round(1000 * Math.abs(n.doubleValue() - ((Number) b).doubleValue())));
            }
        } else if (c.isArray()) {
            int n = Array.getLength(a);
            if (n != Array.getLength(b)) {
                v[0]++;
                v[1]++;
                return;
            }
            for (int i = 0; i < n; i++) differ(name, Array.get(a, i), Array.get(b, i), out, deep + 1);
        } else if (c.getName().startsWith("com.github.xandergos.") && deep < 12) {
            for (Class<?> k = c; k != Object.class && k != Record.class; k = k.getSuperclass()) for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    differ(name.isEmpty() ? f.getName() : name + "." + f.getName(), f.get(a), f.get(b), out, deep + 1);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        } else {
            v[0]++;
            if (!a.equals(b)) v[1]++;
        }
    }

    private Live() {
    }
}
