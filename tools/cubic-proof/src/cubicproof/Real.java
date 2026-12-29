package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * -Dtd.run=real -Dtd.spawn=x,z: the mod's own land in the world of 1 block = 1 metre: made, looked at and saved. With
 * -Dtd.open=folder in a game of its own: that saved world opened again and compared with its files. There a vein of ore is set on purpose
 * across borders of unopened rock and compared with the same vein in rock that was opened before.
 */
final class Real {
    private static final int VIEW = Integer.getInteger("td.view", 12), R = 4;
    /** -Dtd.coast=true: only the checks that need no pictures, at a place with sea, beach and land. */
    private static final boolean COAST = Boolean.getBoolean("td.coast");
    private static int bad;

    private static volatile boolean waiting;
    private static volatile long between, betweenTime;
    private static int wide, high;
    static volatile net.minecraft.client.CloudStatus clouds = net.minecraft.client.CloudStatus.FAST;

    /**
     * While columns come and light settles nobody looks: the window is tiny then. The software renderer needs seconds for a large picture,
     * and here every tick of the game waits for one. The server also measures how fast the window takes columns, and with such a window it
     * goes down to one column in a hundred ticks; meanwhile it sends as fast as it may. And the server does its own share of the making of
     * columns only in the time left over before its next tick: thousands of ticks behind, as it is here, it has none left at all. So it gets
     * after every tick what a server that keeps up has.
     */
    static void small(ClientGameTestContext ctx, boolean on) {
        if (wide == 0) {
            int[] now = ctx.computeOnClient(mc -> new int[]{mc.getWindow().getWidth(), mc.getWindow().getHeight()});
            wide = now[0];
            high = now[1];
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.START_SERVER_TICK.register(s -> {
                if (!waiting) return;
                try {
                    var f = net.minecraft.server.network.PlayerChunkSender.class.getDeclaredField("desiredChunksPerTick");
                    f.setAccessible(true);
                    for (var p : s.getPlayerList().getPlayers()) f.setFloat(p.connection.chunkSender, 64);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            });
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(s -> {
                if (!waiting) return;
                long t = System.nanoTime(), end = t + 200_000_000L;
                while (System.nanoTime() < end && s.overworld().getChunkSource().pollTask()) between++;
                betweenTime += System.nanoTime() - t;
            });
        }
        waiting = on;
        ctx.runOnClient(mc -> {
            mc.options.cloudStatus().set(on ? net.minecraft.client.CloudStatus.OFF : clouds);
            mc.options.particles().set(net.minecraft.server.level.ParticleStatus.MINIMAL);
        });
        ctx.getInput().resizeWindow(on ? 320 : wide, on ? 180 : high);
        ctx.waitTicks(2);
    }

    static void must(boolean ok, String what) {
        Proof.judged++;
        if (!ok) bad++;
        Proof.say((ok ? "ok    " : "FAIL  ") + what);
    }

    /** What must be reported by the end; the script that starts the run names those that are missing. */
    private static final String CHECKS = "scale; left out; ground and rock; look 5; three views at 12, with nothing in sight left undrawn; look 12; memory and files";

    static void run(ClientGameTestContext ctx) {
        if (System.getProperty("td.open") != null) {
            again(ctx, System.getProperty("td.open"));
            return;
        }
        LinkCheck.keptWindows();
        Worlds.clocks(ctx);
        Waits.ticks(50);
        Proof.say("checks to come: " + CHECKS);
        String[] at = System.getProperty("td.spawn").split(",");
        int x = Integer.parseInt(at[0]), z = Integer.parseInt(at[1]);
        ctx.runOnClient(mc -> mc.options.renderDistance().set(5));
        long t = System.nanoTime();
        Starts starts = new Starts();
        java.nio.file.Path save;
        Map<Long, SavedColumns.Column> last;
        small(ctx, true); // (loading a world waits for the window's pictures too)
        try (TestSingleplayerContext sp = Proof.create(ctx, "terrain-diffusion-mc:metre_land", System.getProperty("td.seed", "5225971578199142948"),
                () -> com.github.xandergos.terraindiffusionmc.world.ContinentSize.setPending(com.github.xandergos.terraindiffusionmc.world.ContinentSize.EARTH), s -> s.setGenerateStructures(false))) {
            Proof.say(String.format("the world is there after %.0f s; scale %d", (System.nanoTime() - t) / 1e9, WorldScaleManager.getCurrentScale()));
            small(ctx, true);
            game = sp;
            shot(ctx, "world_there");
            Proof.meanwhile = c -> {
                if (System.nanoTime() - lastShot > 120_000_000_000L) shot(c, "waiting");
            };
            starts.end();
            must(WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE, "scale: the world knows that it is one of 1 block = 1 metre");
            save = sp.getWorldSave().getSaveDirectory();
            Worlds.quiet(sp);
            for (String c : new String[]{"time set noon", "weather clear", "gamemode spectator @a"}) sp.getServer().runCommand(c);
            if (COAST) { // (short: a second place, for what the first one has none of)
                int[] at0 = shore(sp, x, z);
                stand(ctx, sp, at0[0], at0[1]);
                if (Boolean.getBoolean("td.seaviews")) { // (the pictures first: somebody waits for them; then the check of the ground they show)
                    clouds = net.minecraft.client.CloudStatus.FANCY; // as a player has them
                    double[][] spots = sea(sp, at0[0], at0[1]);
                    lowSun(ctx, spots[3]);
                    String[] names = {"beach", "from_the_sea", "along_the_coast", "beach_low_sun"};
                    java.util.List<String> want = java.util.List.of(System.getProperty("td.pictures", String.join(",", names)).split(","));
                    int[] pick = java.util.stream.IntStream.range(0, 4).filter(k -> want.contains(names[k])).toArray();
                    views(ctx, sp, java.util.Arrays.stream(pick).mapToObj(k -> spots[k]).toArray(double[][]::new), java.util.Arrays.stream(pick).mapToObj(k -> names[k]).toArray(String[]::new), VIEW);
                    Proof.say("PICTURES of the sea are done");
                    if (cubicproof.trace.Watch.ON) cubicproof.trace.Watch.tell();
                    if (cubicproof.trace.Trace.ON) Proof.say(cubicproof.trace.Trace.write());
                    Proof.distance(ctx, R + 1);
                    sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(R + 1));
                    stand(ctx, sp, at0[0], at0[1]);
                }
                count(sp, at0[0], at0[1], "coast");
                cliff(sp, at0[0] >> 4, at0[1] >> 4);
                look(sp, at0[0], at0[1], R + 1);
                shot(ctx, "coast");
                last = standing(sp);
            } else {
            stand(ctx, sp, x, z);
            shot(ctx, "columns_stand");
            // what needs no picture first: a run that is cut off has at least this
            int out = sp.getServer().computeOnServer(s -> s.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE).get(com.github.xandergos.terraindiffusionmc.cubic.TallWorlds.OUT).map(h -> h.size()).orElse(0));
            must(out == 10, "left out: " + out + " of 10 features of the deep rock are on the list");
            out(sp);
            count(sp, x, z, "first");
            look(sp, x, z, R + 1);
            views(ctx, sp, x, z, VIEW);
            look(sp, x, z, VIEW);
            Proof.say(Waits.ticks());
            last = standing(sp);
            }
        }
        Proof.meanwhile = null;
        written(save, last);
        if (COAST) { // (short enough to be opened again in the same game)
            var file = SavedColumns.read(save, BOTTOM, SECTIONS);
            t = System.nanoTime();
            try (TestSingleplayerContext sp = new net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl(ctx, save).open()) {
                Proof.say(String.format("the saved world is open after %.0f s", (System.nanoTime() - t) / 1e9));
                game = sp;
                Worlds.quiet(sp);
                var p = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition());
                stand(ctx, sp, p.getX(), p.getZ());
                loaded(sp, save, file, file.keySet(), "after loading, all columns");
                named(sp, save, file);
                if (Boolean.getBoolean("td.clouds")) {
                    String no = Skies.look(ctx, sp);
                    must(no.isEmpty(), "clouds: at the weather's base and over the highest ground in view" + (no.isEmpty() ? "" : ", but " + no));
                }
            }
        }
        result();
    }

    static final int BOTTOM = -694, SECTIONS = 1443;

    /** The finished columns that the server holds, as they stand. */
    static Map<Long, SavedColumns.Column> standing(TestSingleplayerContext sp) {
        return sp.getServer().computeOnServer(s -> {
            java.util.Set<Long> at = new java.util.HashSet<>();
            var p = s.getPlayerList().getPlayers().get(0).chunkPosition();
            for (int i = -26; i <= 26; i++) for (int j = -26; j <= 26; j++) at.add(net.minecraft.world.level.ChunkPos.pack(p.x() + i, p.z() + j));
            return SavedColumns.live(s.overworld(), at);
        });
    }

    /** After the world was closed: the files against what stood in memory just before. */
    static void written(java.nio.file.Path save, Map<Long, SavedColumns.Column> last) {
        var file = SavedColumns.read(save, BOTTOM, SECTIONS);
        int both = 0;
        for (long at : last.keySet()) if (file.containsKey(at)) both++;
        StringBuilder names = new StringBuilder();
        int wrong = SavedColumns.differ(last, file, BOTTOM, names);
        must(wrong == 0 && both > 80 && both == last.size(), String.format("memory and files: %d columns stood when the world was closed, %d of them are in its files; %d sections or height lists differ%s", last.size(), both, wrong, names));
    }

    private static final String AGAIN = "after loading; the wrong block set on purpose; ground and rock, after loading; three views at 12; the section un-made on purpose; after loading, all columns; look 12; veins; three views at 20; look 20; memory and files";

    /** A new game on a world that an earlier one saved: what comes back is what the files say, and it is all drawn. */
    private static void again(ClientGameTestContext ctx, String name) {
        LinkCheck.keptWindows();
        Worlds.clocks(ctx);
        Waits.ticks(50);
        Proof.say("checks to come: " + AGAIN);
        String[] at = System.getProperty("td.spawn").split(",");
        int x = Integer.parseInt(at[0]), z = Integer.parseInt(at[1]);
        java.nio.file.Path save = ctx.computeOnClient(mc -> mc.gameDirectory.toPath().toAbsolutePath().normalize()).resolve("saves").resolve(name);
        long t = System.nanoTime();
        var file = SavedColumns.read(save, BOTTOM, SECTIONS);
        double own = file.values().stream().mapToInt(SavedColumns.Column::own).average().orElse(0);
        Proof.say(String.format("the files of the saved world hold %d finished columns, %.1f sections of more than one block each; read in %.0f s, before the game opens them", file.size(), own, (System.nanoTime() - t) / 1e9));
        ctx.runOnClient(mc -> mc.options.renderDistance().set(5));
        small(ctx, true);
        Map<Long, SavedColumns.Column> last;
        t = System.nanoTime();
        try (TestSingleplayerContext sp = new net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl(ctx, save).open()) {
            Proof.say(String.format("the saved world is open after %.0f s; scale %d", (System.nanoTime() - t) / 1e9, WorldScaleManager.getCurrentScale()));
            game = sp;
            Proof.meanwhile = c -> {
                if (System.nanoTime() - lastShot > 120_000_000_000L) shot(c, "waiting");
            };
            must(WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE, "scale: the opened world is one of 1 block = 1 metre");
            Worlds.quiet(sp);
            stand(ctx, sp, x, z);
            java.util.Set<Long> near = new java.util.HashSet<>();
            for (int i = -R; i <= R; i++) for (int j = -R; j <= R; j++) near.add(net.minecraft.world.level.ChunkPos.pack((x >> 4) + i, (z >> 4) + j));
            loaded(sp, save, file, near, "after loading");
            // the comparison itself: one block changed by hand, behind the back of everything
            BlockPos there = new BlockPos(x, top(x, z) - 40, z);
            BlockState was = sp.getServer().computeOnServer(s -> s.overworld().getBlockState(there));
            String planted = sp.getServer().computeOnServer(s -> {
                s.overworld().setBlock(there, Blocks.GOLD_BLOCK.defaultBlockState(), 2 | 16);
                StringBuilder b = new StringBuilder();
                int n = SavedColumns.differ(SavedColumns.live(s.overworld(), near), file, BOTTOM, b);
                s.overworld().setBlock(there, was, 2 | 16);
                return n + b.toString();
            });
            must(planted.startsWith("1;"), "the wrong block set on purpose, at " + there.toShortString() + ", is found: " + planted);
            count(sp, x, z, "after loading");
            shot(ctx, "after_loading");
            views(ctx, sp, x, z, VIEW);
            loaded(sp, save, file, file.keySet(), "after loading, all columns");
            look(sp, x, z, VIEW);
            ore(sp, x, z);
            // a minute with the small window and without the aids of small(): what this machine makes of it by itself
            Proof.meanwhile = null;
            waiting = false;
            int from = sp.getServer().computeOnServer(s -> s.getTickCount());
            long still = System.nanoTime();
            while (System.nanoTime() - still < 60_000_000_000L) ctx.waitTicks(1);
            int ticks = sp.getServer().computeOnServer(s -> s.getTickCount()) - from;
            Proof.say(String.format("standing still, aids off, window 320 x 180: %.1f ticks a second over %.0f s; load %s; ", ticks / ((System.nanoTime() - still) / 1e9), (System.nanoTime() - still) / 1e9, Arrived.load()) + Waits.ticks());
            result();
            // last, because it needs the most memory and time: if it breaks off, the result above stands
            Proof.meanwhile = c -> {
                if (System.nanoTime() - lastShot > 120_000_000_000L) shot(c, "waiting");
            };
            views(ctx, sp, x, z, FAR);
            look(sp, x, z, FAR);
            last = standing(sp);
        }
        Proof.meanwhile = null;
        written(save, last);
        result();
    }

    /**
     * The columns that came from the files against the files. Only those that were done with when the world was saved have to be the same;
     * what the game has gone on with in the others since is listed, with the reason the file itself gives.
     */
    static void loaded(TestSingleplayerContext sp, java.nio.file.Path save, Map<Long, SavedColumns.Column> file, java.util.Set<Long> which, String name) {
        String text = sp.getServer().computeOnServer(s -> {
            var live = SavedColumns.live(s.overworld(), which);
            live.keySet().retainAll(file.keySet());
            var open = new java.util.HashMap<>(live);
            open.keySet().removeIf(at -> file.get(at).open().isEmpty());
            live.keySet().removeAll(open.keySet());
            StringBuilder names = new StringBuilder();
            int wrong = SavedColumns.differ(live, file, BOTTOM, names);
            String light = SavedColumns.light(save, s.overworld(), live.keySet());
            java.nio.file.Path dir = java.nio.file.Path.of("").toAbsolutePath();
            String at_ = clock();
            if (wrong > 0 || !light.contains(" in the files, 0 of them other")) names.append("; judged columns: ").append(SavedColumns.all(save, s.overworld(), live.keySet(), BOTTOM, SECTIONS, dir.resolve("differ_" + at_ + "_judged.txt")));
            int contents = 0, columns = 0;
            for (var e : open.entrySet()) {
                int n = SavedColumns.differ(Map.of(e.getKey(), e.getValue()), file, BOTTOM, new StringBuilder());
                contents += n;
                if (n > 0) columns++;
            }
            Proof.say(name + ": " + live.size() + " columns are judged; " + open.size() + " are left out, because they were not done with when the world was saved"
                    + (open.isEmpty() ? "" : "; " + contents + " contents of " + columns + " of them are other now: " + SavedColumns.all(save, s.overworld(), open.keySet(), BOTTOM, SECTIONS, dir.resolve("differ_" + at_ + "_left_out.txt"))));
            return wrong + " of " + live.size() * (2 * SECTIONS + 4) + " section contents and height lists differ in " + live.size() + " columns, " + open.size() + " left out; " + light + names;
        });
        must(text.startsWith("0 of ") && !text.contains(" in 0 columns") && text.contains(" in the files, 0 of them other"), name + ": " + text);
    }

    /** Whether a difference is told by name: one block set on purpose in a judged column has to be in the list with its place and both values. */
    static void named(TestSingleplayerContext sp, java.nio.file.Path save, Map<Long, SavedColumns.Column> file) {
        String text = sp.getServer().computeOnServer(s -> {
            for (var e : file.entrySet()) {
                var c = s.overworld().getChunkSource().getChunkNow(net.minecraft.world.level.ChunkPos.getX(e.getKey()), net.minecraft.world.level.ChunkPos.getZ(e.getKey()));
                if (c == null || !e.getValue().open().isEmpty()) continue;
                BlockPos at = new BlockPos(c.getPos().getMinBlockX() + 5, c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR, 5, 9), c.getPos().getMinBlockZ() + 9);
                var was = s.overworld().getBlockState(at);
                s.overworld().setBlock(at, Blocks.GOLD_BLOCK.defaultBlockState(), 2 | 16);
                String all = SavedColumns.all(save, s.overworld(), java.util.Set.of(e.getKey()), BOTTOM, SECTIONS, java.nio.file.Path.of("").toAbsolutePath().resolve("differ_planted.txt"));
                s.overworld().setBlock(at, was, 2 | 16);
                return (all.contains("block " + at.getX() + ' ' + at.getY() + ' ' + at.getZ() + " was " + was + ", is Block{minecraft:gold_block}") ? "yes: " : "no: ") + all;
            }
            return "no: no judged column";
        });
        must(text.startsWith("yes"), "the block set on purpose is told by name, " + text);
    }

    static void result() {
        Proof.compared(Proof.judged, 1, "things judged in this game");
        Proof.say(bad == 0 ? "RESULT pass" : "RESULT " + bad + " failed");
    }

    private static final int FAR = Integer.getInteger("td.far", 20);
    static TestSingleplayerContext game;
    private static long lastShot = System.nanoTime(), lastTicks;

    static String clock() {
        return java.time.LocalTime.now().toString().substring(0, 8).replace(":", "");
    }

    /** A picture of whatever is there, with the time and the columns that stand in its name; and one line on how far things are. */
    static void shot(ClientGameTestContext ctx, String what) {
        boolean was = waiting;
        int columns = ctx.computeOnClient(mc -> mc.level == null ? 0 : mc.level.getChunkSource().getLoadedChunksCount());
        int[] tick = new int[1];
        String server = game.getServer().computeOnServer(s -> {
            tick[0] = s.getTickCount();
            Map<String, Integer> steps = new TreeMap<>();
            try {
                var f = net.minecraft.server.level.ChunkMap.class.getDeclaredField("visibleChunkMap");
                f.setAccessible(true);
                for (Object h : ((Map<?, ?>) f.get(s.overworld().getChunkSource().chunkMap)).values()) {
                    var at = ((net.minecraft.server.level.ChunkHolder) h).getLatestStatus();
                    steps.merge(at == null ? "nothing" : at.toString().replace("minecraft:", ""), 1, Integer::sum);
                }
            } catch (ReflectiveOperationException e) {
                steps.put(e.toString(), 0);
            }
            return steps + ", " + s.overworld().getChunkSource().getPendingTasksCount() + " tasks for its thread";
        });
        double seconds = (System.nanoTime() - lastShot) / 1e9;
        Proof.say(String.format("%s: %d columns in the window; the server's columns by the last step done %s; %.1f ticks a second in the last %.0f s; %d pieces of work for columns between the ticks so far, %.1f s together; load %s",
                what, columns, server, (tick[0] - lastTicks) / seconds, seconds, between, betweenTime / 1e9, Arrived.load()));
        boolean large = !what.equals("waiting"); // (a large picture takes the software renderer up to half a minute)
        if (large) small(ctx, false);
        Proof.say("picture " + ctx.takeScreenshot("real_" + clock() + "_" + columns + "columns_" + what));
        if (large) small(ctx, was);
        lastTicks = tick[0];
        lastShot = System.nanoTime();
    }

    /** Over the place until 9 x 9 columns are there. */
    static void stand(ClientGameTestContext ctx, TestSingleplayerContext sp, int x, int z) {
        Worlds.clock();
        int ground = sp.getServer().computeOnServer(s -> top(x, z));
        sp.getServer().runCommand("tp @a " + x + ".5 " + (ground + 60) + " " + z + ".5 0 60");
        ctx.waitTicks(10);
        long t = System.nanoTime();
        for (int i = 0; !Arrived.all(ctx, x >> 4, z >> 4, R, true); i++) if (i == 20) throw new IllegalStateException("columns did not come");
        Proof.say(String.format("81 columns stand after %.0f s; ", (System.nanoTime() - t) / 1e9) + Worlds.clocks() + "; " + Waits.ticks());
    }

    /** The finished cliff against its rule, both ways round; then with a block taken away that belongs there and one put where the cliff took it away. */
    private static void cliff(TestSingleplayerContext sp, int cx, int cz) {
        sp.getServer().runOnServer(s -> {
            var l = s.overworld();
            java.util.function.Predicate<BlockPos> chalk = p -> l.getBiome(p).unwrapKey().map(k -> k.identifier().getPath().equals("chalk_cliffs")).orElse(false);
            CliffGround.Found f = CliffGround.judge(cx, cz, R, l::getBlockState, b -> true, chalk);
            must(f.good() && f.gone() > 0 && f.gone() == f.explained(), "the cliff stands as its rule says: " + f);
            BlockPos[] at = CliffGround.plants(cx, cz, R);
            CliffGround.Found g = planted(l, cx, cz, chalk, at[0], Blocks.AIR.defaultBlockState(), at[1], Blocks.STONE.defaultBlockState());
            must(g.missing() == f.missing() + 1 && g.standing() == f.standing() + 1, "both planted faults in the cliff are told: one taken away at " + at[0].toShortString() + ", one put at " + at[1].toShortString() + ": " + g.missing() + " missing, " + g.standing() + " standing: " + String.join("; ", g.names()));
            // the two things the check lets pass must not hide a fault of the same kind: chalk two blocks high where the cliff took the ground away, and a hollow that goes on down into a real hole
            g = planted(l, cx, cz, chalk, at[1], Blocks.CALCITE.defaultBlockState(), at[1].above(), Blocks.CALCITE.defaultBlockState());
            must(g.standing() > f.standing(), "chalk two blocks high, put at " + at[1].toShortString() + ", is no loose block: " + g.standing() + " standing, " + g.loose() + " loose");
            if (f.pool() == null) Proof.say("NOT COMPARED: no wet hollow here to dig on");
            else {
                g = planted(l, cx, cz, chalk, f.pool().below(), Blocks.AIR.defaultBlockState(), f.pool().below(), Blocks.AIR.defaultBlockState());
                must(g.missing() > f.missing(), "a real hole dug under the wet hollow at " + f.pool().toShortString() + " is told: " + g.missing() + " missing");
            }
        });
    }

    /** The check once more with two blocks changed by hand, and both put back. */
    private static CliffGround.Found planted(ServerLevel l, int cx, int cz, java.util.function.Predicate<BlockPos> chalk, BlockPos a, BlockState as, BlockPos b, BlockState bs) {
        BlockState wasA = l.getBlockState(a), wasB = l.getBlockState(b);
        l.setBlock(a, as, 2 | 16);
        l.setBlock(b, bs, 2 | 16);
        CliffGround.Found g = CliffGround.judge(cx, cz, R, l::getBlockState, x -> true, chalk);
        l.setBlock(a, wasA, 2 | 16);
        l.setBlock(b, wasB, 2 | 16);
        return g;
    }

    /** What the 9 x 9 columns are made of. */
    static Map<String, Long> count(TestSingleplayerContext sp, int x, int z, String name) {
        Map<String, Long> sums = new TreeMap<>();
        String text = sp.getServer().computeOnServer(s -> {
            int own = 0, lo = 99_999, hi = -99_999, wrong = 0, wet = 0, all = 0, deep = 0, taken = 0, loose = 0;
            var land = new TerrainDiffusionDensityFunction();
            StringBuilder where = new StringBuilder();
            int[] rows = new int[3];
            for (int cx = (x >> 4) - R; cx <= (x >> 4) + R; cx++) for (int cz = (z >> 4) - R; cz <= (z >> 4) + R; cz++) {
                LevelChunk c = s.overworld().getChunk(cx, cz);
                long sum = 17;
                LevelChunkSection[] q = c.getSections();
                for (int i = 0; i < q.length; i++) {
                    if (q[i] instanceof SharedSection h) sum = sum * 31 + h.block.hashCode();
                    else {
                        own++;
                        for (int k = 0; k < 4096; k++) sum = sum * 31 + net.minecraft.world.level.block.Block.getId(q[i].getBlockState(k & 15, k >> 8, k >> 4 & 15));
                    }
                }
                for (int k = 0; k < 256; k++) {
                    int bx = c.getPos().getMinBlockX() + (k & 15), bz = c.getPos().getMinBlockZ() + (k >> 4);
                    TerrainDiffusionDensityFunction.column(bx, bz, rows);
                    lo = Math.min(lo, rows[0]);
                    hi = Math.max(hi, rows[0]);
                    all++;
                    // the ground block that the tile names: solid, whatever grows on it, unless a cliff or a landform has taken it away (its rule
                    // says so for this very block); and far below it rock
                    if (rows[1] <= rows[2] && land.compute(new net.minecraft.world.level.levelgen.DensityFunction.SinglePointContext(bx, rows[0] - 1, bz)) <= 0) taken++;
                    else if (c.getBlockState(new BlockPos(bx, rows[0] - 1, bz)).isAir() && cutUnder(c, land, bx, rows[0] - 1, bz)) loose++;
                    else if (c.getBlockState(new BlockPos(bx, rows[0] - 1, bz)).isAir() && wrong++ < 12) where.append("; ").append(bx).append(' ').append(rows[0] - 1).append(' ').append(bz);
                    if (c.getBlockState(new BlockPos(bx, rows[0] - 300, bz)).isAir() || c.getBlockState(new BlockPos(bx, c.getMinY(), bz)) != Blocks.BEDROCK.defaultBlockState()) deep++;
                    if (RiverWater.surface(bx, bz) != Integer.MIN_VALUE) wet++;
                    sum = sum * 31 + c.getHeight(Heightmap.Types.MOTION_BLOCKING, k & 15, k >> 4);
                }
                sums.put(cx + " " + cz, sum);
            }
            return String.format("%d columns: ground from %d to %d m; %.1f sections of their own each; %d of %d places without ground where the tile has it (%d more where a cliff or a landform took it away, %d where a piece of the edge hung loose over such a cut and was cleared), %d without rock 300 m deeper or without the world's floor; %d with river or lake",
                    sums.size(), lo, hi, own / (double) sums.size(), wrong, all, taken, loose, deep, wet) + where;
        });
        Proof.say(name + ": " + text);
        must(text.contains("; 0 of ") && text.contains(" 0 without rock"), "ground and rock, " + name + ": ground where the terrain has it, rock down to the world's floor everywhere");
        return sums;
    }

    /** The place within 160 blocks whose surroundings are most nearly half sea and half land. */
    static int[] shore(TestSingleplayerContext sp, int x, int z) {
        return sp.getServer().computeOnServer(s -> {
            int[] best = {x, z}, rows = new int[3];
            double most = -1;
            for (int i = -160; i <= 160; i += 32) for (int j = -160; j <= 160; j += 32) {
                int sea = 0, all = 0;
                for (int a = -80; a <= 80; a += 16) for (int b = -80; b <= 80; b += 16) {
                    TerrainDiffusionDensityFunction.column(x + i + a, z + j + b, rows);
                    all++;
                    if (rows[0] < 0) sea++;
                }
                double part = Math.min(sea, all - sea) / (double) all;
                if (part > most) {
                    most = part;
                    best = new int[]{x + i, z + j};
                }
            }
            Proof.say(String.format("coast at %d %d: %.0f %% of the places around are of the rarer kind", best[0], best[1], 100 * most));
            return best;
        });
    }

    static int top(int x, int z) {
        int[] rows = new int[3];
        TerrainDiffusionDensityFunction.column(x, z, rows);
        return Math.max(rows[0], RiverWater.surface(x, z));
    }

    /** The same vein twice: in rock that nobody opened, and 64 blocks beside it in rock whose sections were opened first. */
    private static void ore(TestSingleplayerContext sp, int x, int z) {
        String text = sp.getServer().computeOnServer(s -> {
            ServerLevel l = s.overworld();
            var vein = s.registryAccess().lookupOrThrow(Registries.CONFIGURED_FEATURE).getOrThrow(net.minecraft.resources.ResourceKey.create(Registries.CONFIGURED_FEATURE, net.minecraft.resources.Identifier.withDefaultNamespace("ore_granite"))).value();
            StringBuilder b = new StringBuilder();
            int failed = 0;
            for (int n = 0; n < 6; n++) {
                BlockPos a = new BlockPos(x & ~15, -3_008 - 64 * n, z & ~15), o = a.offset(64, 0, 0); // (further than the sections of either reach)
                int opened = 0, shared = 0;
                for (int i = -2; i <= 1; i++) for (int j = -2; j <= 1; j++) for (int k = -2; k <= 1; k++) {
                    BlockPos q = o.offset(i * 16 + 3, j * 16 + 3, k * 16 + 3);
                    BlockState was = l.getBlockState(q);
                    l.setBlock(q, Blocks.GLASS.defaultBlockState(), 2);
                    l.setBlock(q, was, 2);
                    LevelChunk c = l.getChunkAt(a.offset(i * 16, 0, k * 16));
                    if (c.getSection(c.getSectionIndex(a.getY() + j * 16)) instanceof SharedSection) shared++;
                }
                TreeMap<String, String> natural = new TreeMap<>();
                for (BlockPos p : new BlockPos[]{a, o}) blocks(l, p, natural);
                if (!natural.isEmpty()) b.append(" (").append(natural.size()).append(" places were not deepslate before)");
                for (BlockPos p : new BlockPos[]{a, o}) vein.place(l, l.getChunkSource().getGenerator(), RandomSource.create(77 + n), p);
                TreeMap<String, String> one = new TreeMap<>(), two = new TreeMap<>();
                blocks(l, a, one);
                blocks(l, o, two);
                for (int i = -2; i <= 1; i++) for (int j = -2; j <= 1; j++) for (int k = -2; k <= 1; k++) {
                    LevelChunk c = l.getChunkAt(a.offset(i * 16, 0, k * 16));
                    if (!(c.getSection(c.getSectionIndex(a.getY() + j * 16)) instanceof SharedSection)) opened++;
                }
                String differs = first(one, two), planted = "";
                if (n == 0) { // the comparison itself: one block of the second vein moved by one
                    BlockPos from = null, to = null;
                    for (int i = 0; i < 32_768 * 8 && to == null; i++) {
                        BlockPos q = o.offset((i & 63) - 32, (i >> 12) - 32, (i >> 6 & 63) - 32);
                        if (l.getBlockState(q).is(Blocks.GRANITE) && !l.getBlockState(q.above()).is(Blocks.GRANITE)) {
                            from = q;
                            to = q.above();
                        }
                    }
                    BlockState f = l.getBlockState(from), g = l.getBlockState(to);
                    l.setBlock(from, g, 2);
                    l.setBlock(to, f, 2);
                    TreeMap<String, String> moved = new TreeMap<>();
                    blocks(l, o, moved);
                    planted = "; with one block moved on purpose: " + first(one, moved);
                    if (first(one, moved).isEmpty()) {
                        failed++;
                        planted = "; the block moved on purpose was NOT seen";
                    }
                }
                if (!differs.isEmpty() || one.isEmpty() || shared != 64) failed++;
                b.append(String.format(" %d and %d places other than deepslate, %s, in %d sections, %d of 64 unopened before%s;", one.size(), two.size(), differs.isEmpty() ? "all the same" : "FIRST DIFFERENCE " + differs, opened, shared, planted));
            }
            return "veins: " + failed + " of 6 across unopened rock differ from the same vein in opened rock:" + b;
        });
        must(text.startsWith("veins: 0 "), text);
    }

    /** Every block round a place that is not deepslate, by its place relative to it. */
    private static void blocks(ServerLevel l, BlockPos p, TreeMap<String, String> into) {
        for (int i = 0; i < 32_768 * 8; i++) {
            BlockPos d = new BlockPos((i & 63) - 32, (i >> 12) - 32, (i >> 6 & 63) - 32);
            BlockState b = l.getBlockState(p.offset(d));
            if (!b.is(Blocks.DEEPSLATE)) into.put(d.toShortString(), b.toString());
        }
    }

    /** The first place at which two maps differ, with both blocks; empty when they are the same. */
    private static String first(TreeMap<String, String> one, TreeMap<String, String> two) {
        TreeSet<String> all = new TreeSet<>(one.keySet());
        all.addAll(two.keySet());
        for (String p : all) if (!java.util.Objects.equals(one.get(p), two.get(p))) return "at " + p + ": " + one.getOrDefault(p, "deepslate") + " and " + two.getOrDefault(p, "deepslate");
        return "";
    }

    /** All columns that the server holds round the place: no lava, the sea's surface at 0, one set of biomes a column. */
    private static void look(TestSingleplayerContext sp, int x, int z, int v) {
        String text = sp.getServer().computeOnServer(s -> {
            int columns = 0, lava = 0, sea = 0, land = 0, beach = 0, gap = 0, high = 0, sets = 0, own = 0, mixed = 0, most = 0;
            int[] rows = new int[3];
            java.util.Random r = new java.util.Random(5);
            Map<String, Integer> biomes = new TreeMap<>();
            for (int cx = (x >> 4) - v; cx <= (x >> 4) + v; cx++) for (int cz = (z >> 4) - v; cz <= (z >> 4) + v; cz++) {
                LevelChunk c = s.overworld().getChunkSource().getChunkNow(cx, cz);
                if (c == null) continue;
                columns++;
                var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                int o = 0;
                for (LevelChunkSection q : c.getSections()) {
                    if (q instanceof SharedSection h) {
                        seen.add(q.getBiomes()); // (a section of its own has a copy)
                        if (h.block == Blocks.LAVA.defaultBlockState()) lava += 4096;
                        continue;
                    }
                    o++;
                    if (q.maybeHas(b -> b.is(Blocks.LAVA))) for (int k = 0; k < 4096; k++) if (q.getBlockState(k & 15, k >> 8, k >> 4 & 15).is(Blocks.LAVA)) lava++;
                }
                own += o;
                most = Math.max(most, o);
                sets += seen.size();
                int bx = c.getPos().getMinBlockX(), bz = c.getPos().getMinBlockZ();
                for (int k = 0; k < 256; k += 17) {
                    TerrainDiffusionDensityFunction.column(bx + (k & 15), bz + (k >> 4), rows);
                    if (rows[0] >= 0 && RiverWater.surface(bx + (k & 15), bz + (k >> 4)) == Integer.MIN_VALUE) {
                        land++;
                        if (c.getBlockState(new BlockPos(bx + (k & 15), rows[0] - 1, bz + (k >> 4))).is(Blocks.SAND) || c.getBlockState(new BlockPos(bx + (k & 15), rows[0] - 1, bz + (k >> 4))).is(Blocks.GRAVEL)) beach++;
                    }
                    if (rows[0] < 0 && RiverWater.surface(bx + (k & 15), bz + (k >> 4)) == Integer.MIN_VALUE) {
                        sea++;
                        // water down to the bed, and the bed under it is ground
                        int y = -1;
                        while (y > rows[0] - 3 && !c.getFluidState(new BlockPos(bx + (k & 15), y, bz + (k >> 4))).isEmpty()) y--;
                        if (Math.abs(y - (rows[0] - 1)) > 1 || !c.getBlockState(new BlockPos(bx + (k & 15), y, bz + (k >> 4))).canOcclude()) gap++;
                        if (!c.getFluidState(new BlockPos(bx + (k & 15), -1, bz + (k >> 4))).is(net.minecraft.world.level.material.Fluids.WATER) || !c.getFluidState(new BlockPos(bx + (k & 15), 0, bz + (k >> 4))).isEmpty()) high++;
                    }
                    var at = c.getNoiseBiome(bx + (k & 15) >> 2, rows[0] >> 2, bz + (k >> 4) >> 2);
                    biomes.merge(at.unwrapKey().map(q -> q.identifier().getPath()).orElse("?"), 1, Integer::sum);
                    for (int n = 0; n < 4; n++) if (c.getNoiseBiome(bx + (k & 15) >> 2, r.nextInt(23_088) - 11_104 >> 2, bz + (k >> 4) >> 2) != at) mixed++;
                }
            }
            return String.format("%d columns: %d blocks of lava; %d places in the sea, %d of them with a surface that is not at 0, %d without water down to the bed or without a bed; %d on land, %d of them sand or gravel; %.2f sets of biomes a column among the shared sections, %d places whose biome changes with height; %.1f sections of their own a column, at most %d; biomes %s",
                    columns, lava, sea, high, gap, land, beach, sets / (double) columns, mixed, own / (double) columns, most, biomes);
        });
        must(text.contains(": 0 blocks of lava") && text.contains(", 0 of them with a surface") && text.contains(", 0 without water down") && (!COAST || !text.contains("; 0 places in the sea") && !text.contains("; 0 on land")) && text.contains("; 1.00 sets") && text.contains(", 0 places whose"), "look " + v + ": " + text);
    }

    /** What stays out: the names behind the tag, as the game reads them. */
    private static void out(TestSingleplayerContext sp) {
        Proof.say("left out of the tall world: " + sp.getServer().computeOnServer(s -> {
            StringBuilder b = new StringBuilder();
            s.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE).get(com.github.xandergos.terraindiffusionmc.cubic.TallWorlds.OUT).ifPresent(t -> t.forEach(h -> b.append(h.unwrapKey().map(k -> k.identifier().toString()).orElse("?")).append(' ')));
            return b.toString();
        }));
    }

    /** Eye height on the bank, over the river, and from the highest ground in sight over to the lowest: x, y, z, turn, tilt. */
    private static double[][] spots(TestSingleplayerContext sp, int x, int z, int far, int view) {
        // so low that the haze at the end of the view does not hide the ground: the middle of the picture is 0.7 of the view away
        int height = (int) Math.min(200, 0.45 * 16 * view);
        return sp.getServer().computeOnServer(s -> {
            int[] rows = new int[3];
            double[] bank = Bank.find(s.overworld(), x, z);
            int hi = -99_999, lo = 99_999;
            int[] h = null, l = null;
            for (int i = -far; i <= far; i += 8) for (int j = -far; j <= far; j += 8) {
                TerrainDiffusionDensityFunction.column(x + i, z + j, rows);
                if (rows[0] > hi) {
                    hi = rows[0];
                    h = new int[]{x + i, z + j};
                }
                if (rows[0] < lo) {
                    lo = rows[0];
                    l = new int[]{x + i, z + j};
                }
            }
            // over the middle of the river, looking along it
            double mx = 0, mz = 0, xx = 0, zz = 0, xz = 0, water = 0;
            for (int i = -160; i <= 160; i += 4) for (int j = -160; j <= 160; j += 4) if (RiverWater.surface(x + i, z + j) != Integer.MIN_VALUE) {
                water++;
                mx += i;
                mz += j;
                xx += i * i;
                zz += j * j;
                xz += i * j;
            }
            double[] over = {x, top(x, z) + height, z, 0, 38};
            if (water > 0) {
                mx /= water;
                mz /= water;
                double turn = Math.toDegrees(0.5 * Math.atan2(2 * (xz / water - mx * mz), xx / water - mx * mx - (zz / water - mz * mz)));
                over = new double[]{Math.round(x + mx), top(x, z) + height, Math.round(z + mz), turn - 90, 38};
            }
            double[] across = {h[0], hi + 25, h[1], Math.toDegrees(Math.atan2(h[0] - l[0], l[1] - h[1])), 7};
            Proof.say(String.format("within %d m of the place the ground goes from %d to %d m; %.0f %% of the ground within 160 m is river; bank %s", far, lo, hi, water / 65.61, bank == null ? "not found" : (int) bank[0] + ", " + (int) bank[2]));
            return bank == null ? new double[][]{over, across} : new double[][]{bank, over, across};
        });
    }

    /** Where the sea is looked at from: at the water's edge along the beach, from 70 m out at sea to the land, and along the coast from 45 m above. */
    static double[][] sea(TestSingleplayerContext sp, int x, int z) {
        return sp.getServer().computeOnServer(s -> {
            int[] rows = new int[3];
            double sx = 0, sz = 0;
            int lo = 99_999, hi = -99_999, wet = 0, all = 0;
            for (int i = -160; i <= 160; i += 4) for (int j = -160; j <= 160; j += 4) {
                TerrainDiffusionDensityFunction.column(x + i, z + j, rows);
                all++;
                lo = Math.min(lo, rows[0]);
                hi = Math.max(hi, rows[0]);
                if (rows[0] >= 0) continue;
                wet++;
                if (Math.abs(i) <= 96 && Math.abs(j) <= 96) {
                    sx += i;
                    sz += j;
                }
            }
            double n = Math.max(1, Math.hypot(sx, sz)), dx = sx / n, dz = sz / n;
            // the water's edge: from the place towards the land until dry, then towards the sea until wet
            double k = 0;
            while (k > -120 && ground(x + dx * k, z + dz * k) < 0) k--;
            while (k < 120 && ground(x + dx * k, z + dz * k) >= 0) k++;
            double ex = x + dx * (k - 4), ez = z + dz * (k - 4), tx = -dz, tz = dx;
            Proof.say(String.format("sea and land within 160 m: from %d to %d m, %.0f %% under the sea; the water's edge at %.0f %.0f, the sea lies towards %.2f %.2f", lo, hi, 100.0 * wet / all, ex, ez, dx, dz));
            return new double[][]{
                    {Math.floor(ex), ground(ex, ez), Math.floor(ez), turn(tx - 0.15 * dx, tz - 0.15 * dz), 4},
                    {Math.floor(ex + 74 * dx), 7, Math.floor(ez + 74 * dz), turn(-dx + 0.25 * tx, -dz + 0.25 * tz), 3},
                    {Math.floor(ex - 90 * tx + 20 * dx), 45, Math.floor(ez - 90 * tz + 20 * dz), turn(tx, tz), 17},
                    // the sun about 6 degrees over the sea: rising where the sea lies in the east, else setting
                    {Math.floor(ex), ground(ex, ez), Math.floor(ez), turn(0.6 * Math.signum(dx) + 0.4 * dx, 0.4 * dz), 0, dx > 0 ? 23_600 : 12_400}};
        });
    }

    /**
     * The time of day at which the sun of this place and season lights a view best: at least 25 degrees high (or four fifths of its highest where it
     * never gets there), and behind the eye to one side, so that slopes show. "Noon" is another hour at every longitude.
     */
    static int light(ClientGameTestContext ctx, double x, double z, double turn) {
        return ctx.computeOnClient(mc -> {
            var sky = new com.github.xandergos.terraindiffusionmc.weather.sun.CelestialFrame.Sky();
            double phi = com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun.phiAtBlock(mc.level, x, z);
            double ahead = com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun.longitudeOffsetHours(mc.level, x) * com.github.xandergos.terraindiffusionmc.weather.core.SolarTime.TICKS_PER_HOUR;
            double vx = -Math.sin(Math.toRadians(turn)), vz = Math.cos(Math.toRadians(turn)), highest = -99, best = 99, altitude = 0;
            int first = 24_000 * Integer.getInteger("td.day", 0), at = first + 6_000; // (-Dtd.day: another day of the year, for its weather)
            for (int pass = 0; pass < 2; pass++) for (int t = first; t < first + 24_000; t += 100) {
                com.github.xandergos.terraindiffusionmc.weather.sun.CelestialFrame.compute(t + ahead, phi, sky);
                if (pass == 0) highest = Math.max(highest, sky.sunAltitudeDeg);
                else if (sky.sunAltitudeDeg >= Math.min(25, 0.8 * highest)) {
                    double h = Math.hypot(sky.sunDir.x, sky.sunDir.z), off = Math.abs((sky.sunDir.x * vx + sky.sunDir.z * vz) / Math.max(1e-6, h) + 0.45);
                    if (off < best) {
                        best = off;
                        at = t;
                        altitude = sky.sunAltitudeDeg;
                    }
                }
            }
            Proof.say(String.format(java.util.Locale.ROOT, "light: latitude %.1f, sun at most %.1f degrees high; picture at tick %d, sun %.1f degrees high", phi, highest, at, altitude));
            return at;
        });
    }

    /** The same views, each at the hour that lights it best. */
    static double[][] lit(ClientGameTestContext ctx, double[][] spots) {
        for (int i = 0; i < spots.length; i++) if (spots[i].length < 6) spots[i] = new double[]{spots[i][0], spots[i][1], spots[i][2], spots[i][3], spots[i][4], light(ctx, spots[i][0], spots[i][2], spots[i][3])};
        return spots;
    }

    /** The hour (and the turn) at which the sun of this place and season stands about 5 degrees high, as nearly over the sea as it gets. */
    private static void lowSun(ClientGameTestContext ctx, double[] spot) {
        double sea = Math.toRadians(spot[3]), sx = -Math.sin(sea), sz = Math.cos(sea);
        double[] best = ctx.computeOnClient(mc -> {
            var sky = new com.github.xandergos.terraindiffusionmc.weather.sun.CelestialFrame.Sky();
            double phi = com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun.phiAtBlock(mc.level, spot[0], spot[2]);
            double ahead = com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun.longitudeOffsetHours(mc.level, spot[0]) * com.github.xandergos.terraindiffusionmc.weather.core.SolarTime.TICKS_PER_HOUR;
            double[] b = {-1, 0, 0, 0}, high = {-99, 0};
            double most = -9;
            for (int t = 0; t < 24_000; t += 50) {
                com.github.xandergos.terraindiffusionmc.weather.sun.CelestialFrame.compute(t + ahead, phi, sky);
                if (sky.sunAltitudeDeg > high[0]) high = new double[]{sky.sunAltitudeDeg, t};
                if (sky.sunAltitudeDeg < 3.5 || sky.sunAltitudeDeg > 6.5) continue;
                double over = sky.sunDir.x * sx + sky.sunDir.z * sz;
                if (over > most) {
                    most = over;
                    b = new double[]{t, turn(sky.sunDir.x, sky.sunDir.z), sky.sunAltitudeDeg, over};
                }
            }
            Proof.say(String.format(java.util.Locale.ROOT, "the sun here: latitude %.1f, highest %.1f degrees at %.0f ticks; ", phi, high[0], high[1]) + (b[0] < 0 ? "never between 3.5 and 6.5 degrees high" : String.format(java.util.Locale.ROOT, "%.1f degrees high at %.0f ticks, %.0f degrees beside the way to the sea", b[2], b[0], Math.toDegrees(Math.acos(Math.min(1, b[3]))))));
            return b;
        });
        must(best[0] >= 0, "an hour with a low sun is found");
        if (best[0] < 0) return;
        spot[5] = best[0];
        spot[3] = best[1];
    }

    private static int ground(double x, double z) {
        int[] rows = new int[3];
        TerrainDiffusionDensityFunction.column((int) Math.floor(x), (int) Math.floor(z), rows);
        return rows[0];
    }

    /** The turn of a player who looks towards (dx, dz). */
    static double turn(double dx, double dz) {
        return Math.toDegrees(Math.atan2(-dx, dz));
    }

    private static void views(ClientGameTestContext ctx, TestSingleplayerContext sp, int x, int z, int v) {
        Proof.distance(ctx, v);
        sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(v));
        await(ctx, sp, (int) (Math.PI * v * v * 0.95)); // the bank is looked for among the plants that stand there
        clouds = net.minecraft.client.CloudStatus.OFF; // the game's own ones hang at y 192, between the eye and the land
        views(ctx, sp, spots(sp, x, z, v * 8, v), new String[]{"bank", "over", "across"}, v);
    }

    static void views(ClientGameTestContext ctx, TestSingleplayerContext sp, double[][] spots, String[] names, int v) {
        Proof.distance(ctx, v);
        sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(v));
        await(ctx, sp, (int) (Math.PI * v * v * 0.95));
        for (int i = 0; i < spots.length; i++) {
            double[] p = spots[i];
            String name = names[i + names.length - spots.length];
            Worlds.clock();
            sp.getServer().runCommand(String.format(java.util.Locale.ROOT, "tp @a %.1f %.1f %.1f %.0f %.0f", p[0] + 0.5, p[1], p[2] + 0.5, p[3], p[4]));
            small(ctx, true);
            ctx.waitTicks(20);
            int have = await(ctx, sp, (int) (Math.PI * v * v * 0.95));
            Proof.say(String.format("view distance %d, %s: %d columns in the window; %s; as it stands: %s", v, name, have, Worlds.clocks(), Sights.look(ctx)));
            String lacks = Sights.all(ctx, sp, "view distance " + v + ", " + name);
            sp.getServer().runCommand("time set " + (p.length > 5 ? "" + (int) p[5] : "noon"));
            Proof.settle(ctx, 1_200);
            small(ctx, false);
            Proof.settle(ctx, 40);
            ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
            ctx.waitTicks(2);
            Sights.Seen seen = Sights.look(ctx); // (once more, in the large window that the picture is taken of)
            must(lacks.isEmpty() && seen.bad() == 0, "drawn, view distance " + v + ", " + name + ": " + (lacks.isEmpty() ? seen.toString() : lacks));
            Proof.say("picture " + ctx.takeScreenshot("real_" + clock() + "_" + have + "columns_view" + v + "_" + name) + String.format(java.util.Locale.ROOT, " from %.0f %.0f %.0f, turn %.0f, tilt %.0f", p[0], p[1], p[2], p[3], p[4]));
            if (i == 0 && v == VIEW && name.equals("bank")) {
                String planted = Sights.planted(ctx);
                must(planted.startsWith("found, and made"), "the section un-made on purpose: " + planted);
            }
            if (i == 0) {
                ctx.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F3);
                ctx.waitTicks(4);
                ctx.takeScreenshot("real_" + clock() + "_view" + v + "_" + i + "_f3");
                ctx.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F3);
            }
        }
        sp.getServer().runCommand("time set noon");
        small(ctx, true);
    }

    /** Waits until so many columns are in the window, but only as long as something still comes: five minutes without a new one are the end. */
    /**
     * The ground is missing here, and right over the ground that is there the terrain is open by its own rule: what stood above that cut hung loose, and the mod clears such pieces
     * (LooseBlocks). Without a cut under it the ground is missing for no reason.
     */
    private static boolean cutUnder(LevelChunk c, TerrainDiffusionDensityFunction land, int x, int y, int z) {
        int t = y;
        while (t > y - 49 && c.getBlockState(new BlockPos(x, t, z)).isAir()) t--;
        return t > y - 49 && land.compute(new net.minecraft.world.level.levelgen.DensityFunction.SinglePointContext(x, t + 1, z)) <= 0;
    }

    /** The columns the window has round the player within its view; not all it holds: after a flight those behind are still among them. */
    private static int around(net.minecraft.client.Minecraft mc) {
        int n = 0, r = mc.options.getEffectiveRenderDistance() + 1, x = mc.player.chunkPosition().x(), z = mc.player.chunkPosition().z();
        for (int i = -r; i <= r; i++) for (int j = -r; j <= r; j++) if (mc.level.getChunkSource().getChunkNow(x + i, z + j) != null) n++;
        return n;
    }

    static int await(ClientGameTestContext ctx, TestSingleplayerContext sp, int want) {
        long t = System.nanoTime(), last = t, said = t;
        int have = 0;
        while (true) {
            Proof.meanwhile(ctx);
            int now = ctx.computeOnClient(Real::around);
            long n = System.nanoTime();
            if (now > have) last = n;
            have = now;
            if (have >= want) return have;
            boolean end = n - last > 300_000_000_000L;
            if (end || n - said > 30_000_000_000L) {
                Proof.say(String.format("%s for columns: %d of %d in the window after %.0f s, the last new one %.0f s ago; %s", end ? "FAIL  waited in vain" : "waiting", have, want, (n - t) / 1e9, (n - last) / 1e9,
                        sp.getServer().computeOnServer(s -> "the server's distance is " + s.getPlayerList().getViewDistance() + ", the window asked for " + s.getPlayerList().getPlayers().get(0).requestedViewDistance() + ", the server holds " + s.overworld().getChunkSource().getLoadedChunksCount())));
                said = n;
            }
            if (end) {
                bad++;
                return have;
            }
            ctx.waitTicks(5);
        }
    }

    private Real() {
    }
}
