package cubicproof;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.OnnxModel;
import com.github.xandergos.terraindiffusionmc.pipeline.StartProgress;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.impl.client.gametest.context.TestSingleplayerContextImpl;
import net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;

import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;

/**
 * -Dtd.run=first -Dtd.seed=a seed nobody has used, and neither -Dtd.spawn nor kept windows: the very first start as a player has it. Through the creation screen into a world of 1:1, the
 * planet's map and all windows of the models made on the way, to the world's own spawn: where that is, what the search for it took, walking from there, a picture; there again after closing and opening and after
 * dying; then closed while tiles are being made. Limits: -Dtd.limit=minutes to the first ground (80), 60 s to close.
 */
final class First {
    private static final long LIMIT = Integer.getInteger("td.limit", 80) * 60_000_000_000L;
    private static final String CHECKS = "nothing kept; Earth and the switch; the loading line; the world's own spawn; the player stands on ground; dry land, no deep snow, no cliff, no summit; walking 20 blocks in four of eight directions; memory and files; the same place after opening again; on ground after dying; no tick waited for land; closed while tiles are made; memory and files";

    static void run(ClientGameTestContext ctx) {
        if (System.getProperty("td.spawn") != null || System.getProperty("tdstore") != null) throw new IllegalStateException("a first start has no kept windows and no place that is given");
        Worlds.clocks(ctx);
        Waits.ticks(50);
        Proof.say("checks to come: " + CHECKS);
        Path saves = ctx.computeOnClient(mc -> mc.gameDirectory.toPath().toAbsolutePath().normalize()).resolve("saves");
        try (var list = java.nio.file.Files.exists(saves) ? java.nio.file.Files.list(saves) : java.util.stream.Stream.<Path>empty()) {
            long n = list.count();
            Real.must(n == 0, "nothing kept: " + n + " worlds in the game's folder, no store of windows");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        Live.stages();
        Search search = new Search();
        ctx.runOnClient(mc -> {
            mc.options.renderDistance().set(Integer.getInteger("td.view", 5));
            mc.options.guiScale().set(1);
        });
        Menu.choose(ctx, System.getProperty("td.seed"));
        // (a small window while nothing is looked at: this machine draws with its processor; no other help for the server or the window here)
        int[] size = ctx.computeOnClient(mc -> new int[]{mc.getWindow().getWidth(), mc.getWindow().getHeight()});
        ctx.getInput().resizeWindow(320, 180);
        ctx.clickScreenButton("selectWorld.create");
        long t = System.nanoTime();
        // what the player sees until he stands in the world; a picture whenever the line begins to speak of something else
        EnumSet<StartProgress.Stage> seen = EnumSet.noneOf(StartProgress.Stage.class);
        long said = t, runs = OnnxModel.totalRuns();
        while (true) {
            StartProgress.Stage stage = StartProgress.stage();
            boolean line = ctx.computeOnClient(mc -> mc.gui.screen() instanceof LevelLoadingScreen) && stage != StartProgress.Stage.NONE && (stage != StartProgress.Stage.LAND || LocalTerrainProvider.tilesWaiting() > 0);
            if (line && seen.add(stage)) {
                Proof.say(String.format(Locale.ROOT, "LINE %s is on the screen after %.1f s", stage, (System.nanoTime() - t) / 1e9));
                shot(ctx, size, stage.toString());
            }
            if (ctx.computeOnClient(mc -> mc.gui.screen() instanceof net.minecraft.client.gui.screens.ConfirmScreen)) {
                Proof.say("the game asks first: " + ctx.computeOnClient(mc -> mc.gui.screen().getTitle().getString()));
                ctx.clickScreenButton("gui.yes");
            }
            if (ctx.computeOnClient(mc -> mc.level != null && mc.player != null && mc.gui.screen() == null)) break;
            if (System.nanoTime() - said > 60_000_000_000L) {
                said = System.nanoTime();
                Proof.say(String.format(Locale.ROOT, "waiting: %.0f s; %s for %d s, %d tiles made, %d waiting, %d runs of the models; %s; %s", (said - t) / 1e9, stage, StartProgress.seconds(), StartProgress.tilesMade(), LocalTerrainProvider.tilesWaiting(),
                        OnnxModel.totalRuns() - runs, Live.memory(), ctx.computeOnClient(mc -> mc.gui.screen() == null ? "no screen" : mc.gui.screen().getClass().getSimpleName())));
            }
            if (System.nanoTime() - t > LIMIT) throw new IllegalStateException("not in the world after " + LIMIT / 60_000_000_000L + " minutes");
            ctx.waitTick();
        }
        Proof.say(search.end());
        Proof.say(String.format(Locale.ROOT, "FIRST: in the world after %.0f s from the press of the button; %d tiles, %d runs of the models, %.0f s in them; %s", (System.nanoTime() - t) / 1e9, StartProgress.tilesMade(), OnnxModel.totalRuns() - runs, OnnxModel.totalRunNanos() / 1e9, Live.memory()));
        // (models that were ready before the button was pressed are nothing to wait for: then there is no line about them)
        Proof.say(LoadingLine.said());
        // (the server's thread is waited for while it opens a world: only the drawing itself can tell what stood there)
        Real.must(LoadingLine.ran("spawn", 60, 10), "the loading line speaks of the place to begin, and its seconds run: at least 60 times another number, never the same for 10 s");
        net.minecraft.client.server.IntegratedServer server = ctx.computeOnClient(Minecraft::getSingleplayerServer);
        Path save = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
        Map<Long, SavedColumns.Column> last;
        long close;
        net.minecraft.world.phys.Vec3 left;
        TestSingleplayerContext sp = new TestSingleplayerContextImpl(ctx, new TestWorldSaveImpl(ctx, save), server);
        try (TestSingleplayerContext first = sp) {
            Real.game = sp;
            BlockPos at = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition()), spawn = sp.getServer().computeOnServer(s -> s.getRespawnData().pos());
            for (int i = 0; !Arrived.all(ctx, at.getX() >> 4, at.getZ() >> 4, 4, true); i++) if (System.nanoTime() - t > LIMIT) throw new IllegalStateException("columns did not come");
            Proof.say(String.format(Locale.ROOT, "FIRST: 81 columns stand after %.0f s from the press of the button; %d tiles, %d runs of the models; %s", (System.nanoTime() - t) / 1e9, StartProgress.tilesMade(), OnnxModel.totalRuns() - runs, Live.memory()));
            Real.must(WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE && Math.hypot(at.getX() - spawn.getX(), at.getZ() - spawn.getZ()) < 48, "the world's own spawn: " + spawn.toShortString() + ", the player came to " + at.toShortString() + ", scale " + WorldScaleManager.getCurrentScale());
            shot(ctx, size, "world");
            Proof.say(LoadingLine.said());
            ground(ctx, sp, "the player stands on ground");
            boolean dry = place(ctx, sp, spawn);
            if (!dry) { // (told to stop there)
                Real.result();
                throw new IllegalStateException("the world begins in the water: nothing more is tried");
            }
            walk(ctx, sp, at);
            Worlds.quiet(sp);
            if (Boolean.getBoolean("td.haze")) { // (the distant view while its tiles are being made, with Photon; nothing after it)
                ctx.getInput().resizeWindow(size[0], size[1]);
                ctx.waitTicks(3);
                Photon.first(ctx, sp, spawn, t);
                Real.result();
                Proof.say("END of the test at " + Real.clock());
                return;
            }
            ctx.getInput().resizeWindow(size[0], size[1]); // (from here on the tests' own way with the window: it keeps the size it finds first)
            ctx.waitTicks(3);
            Real.small(ctx, true);
            Real.clouds = net.minecraft.client.CloudStatus.FANCY; // as a player has them
            sp.getServer().runCommand("gamemode spectator @a");
            double y = sp.getServer().computeOnServer(s -> (double) Real.top(spawn.getX(), spawn.getZ())) + 1;
            Real.views(ctx, sp, Real.lit(ctx, new double[][]{{spawn.getX(), y, spawn.getZ(), 0, 4}, {spawn.getX(), y, spawn.getZ(), 90, 4}, {spawn.getX(), y, spawn.getZ(), 180, 4}, {spawn.getX(), y, spawn.getZ(), 270, 4}}),
                    new String[]{"spawn_south", "spawn_west", "spawn_north", "spawn_east"}, Integer.getInteger("td.far", 12));
            Proof.distance(ctx, 5);
            sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(5));
            Real.small(ctx, false);
            ctx.getInput().resizeWindow(320, 180);
            sp.getServer().runCommand(String.format(Locale.ROOT, "tp @a %.2f %.2f %.2f", at.getX() + 0.5, y0(sp, at), at.getZ() + 0.5));
            sp.getServer().runCommand("gamemode creative @a");
            stop(ctx);
            ground(ctx, sp, "on ground again before closing");
            left = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).position());
            Proof.say(Waits.ticks());
            last = Real.standing(sp);
        }
        Real.written(save, last);
        t = System.nanoTime();
        try (TestSingleplayerContext again = new TestWorldSaveImpl(ctx, save).open()) {
            sp = again;
            Real.game = sp;
            server = ctx.computeOnClient(Minecraft::getSingleplayerServer);
            Proof.say(String.format(Locale.ROOT, "AGAIN: in the world after %.0f s", (System.nanoTime() - t) / 1e9));
            BlockPos at = BlockPos.containing(left);
            for (int i = 0; !Arrived.all(ctx, at.getX() >> 4, at.getZ() >> 4, 4, true); i++) if (System.nanoTime() - t > LIMIT) throw new IllegalStateException("columns did not come");
            Proof.say(String.format(Locale.ROOT, "AGAIN: 81 columns stand after %.0f s", (System.nanoTime() - t) / 1e9));
            var now = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).position());
            Real.must(now.distanceTo(left) < 0.6, String.format(Locale.ROOT, "the same place after opening again: %.2f m from where he was", now.distanceTo(left)));
            ground(ctx, sp, "on ground after opening again");
            // dying: once, at the place itself, then the button of the death screen
            BlockPos spawn = sp.getServer().computeOnServer(s -> s.getRespawnData().pos());
            sp.getServer().runCommand("gamemode survival @a");
            ctx.waitTicks(5);
            sp.getServer().runCommand("kill @a");
            ctx.waitFor(mc -> mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen || mc.player.isDeadOrDying(), 1_200);
            ctx.waitTicks(5);
            long k = System.nanoTime();
            ctx.runOnClient(mc -> mc.player.respawn());
            ctx.waitFor(mc -> mc.player != null && mc.player.isAlive() && mc.gui.screen() == null, 6_000);
            double back = (System.nanoTime() - k) / 1e9;
            BlockPos woke = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition());
            for (int i = 0; !Arrived.all(ctx, woke.getX() >> 4, woke.getZ() >> 4, 4, true); i++) if (System.nanoTime() - k > LIMIT) throw new IllegalStateException("columns did not come");
            Real.must(Math.hypot(woke.getX() - spawn.getX(), woke.getZ() - spawn.getZ()) < 48 && back < 30, String.format(Locale.ROOT, "after dying: awake after %.1f s at %s, 81 columns after %.1f s; the world's spawn is %s", back, woke.toShortString(), (System.nanoTime() - k) / 1e9, spawn.toShortString()));
            ground(ctx, sp, "on ground after dying");
            BlockPos from = woke;
            Worlds.quiet(sp);
            last = Real.standing(sp);
            Proof.say(Waits.ticks());
            Real.must(Waits.byLand == 0, "no tick of the server had to wait for the land: " + Waits.byLand + " did");
            // away, so that new tiles are wanted; and closed as soon as a model is at work for them
            int tiles = StartProgress.tilesMade();
            long runsNow = OnnxModel.totalRuns();
            sp.getServer().runCommand("gamemode spectator @a");
            sp.getServer().runCommand(String.format(Locale.ROOT, "tp @a %d 3000 %d", from.getX() + 9_000, from.getZ()));
            long w = System.nanoTime();
            while (LocalTerrainProvider.tilesWaiting() == 0 || OnnxModel.totalRuns() == runsNow) {
                if (System.nanoTime() - w > 900_000_000_000L) throw new IllegalStateException("NOTHING COMPARED: no tile was being made 15 minutes after the way to new land");
                ctx.waitTick();
            }
            Proof.say("CLOSE: " + LocalTerrainProvider.tilesWaiting() + " tiles are being made or wait, " + (StartProgress.tilesMade() - tiles) + " were finished on the way, the models have run " + (OnnxModel.totalRuns() - runsNow) + " times for them");
            close = System.nanoTime();
        }
        double took = (System.nanoTime() - close) / 1e9;
        while (server.getRunningThread().isAlive() && System.nanoTime() - close < 120_000_000_000L) ctx.waitTick();
        double all = (System.nanoTime() - close) / 1e9;
        Real.must(all < 60 && !server.getRunningThread().isAlive(), String.format(Locale.ROOT, "closed while tiles are made: back on the title after %.1f s, the server's thread gone after %.1f s, 60 are allowed", took, all));
        Real.written(save, last);
        Real.result();
        Proof.say("END of the test at " + Real.clock());
    }

    /** He comes to rest: told again and again that he does not fly, as a window that is late forgets it. */
    private static void stop(ClientGameTestContext ctx) {
        for (int i = 0; i < 60; i++) {
            ctx.runOnClient(mc -> {
                mc.player.getAbilities().flying = false;
                mc.player.onUpdateAbilities();
            });
            ctx.waitTicks(10);
            if (ctx.computeOnClient(mc -> mc.player.onGround() && !mc.player.isSpectator())) return;
        }
    }

    private static double y0(TestSingleplayerContext sp, BlockPos at) {
        return sp.getServer().computeOnServer(s -> (double) s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, at.getX(), at.getZ())) + 1;
    }

    /** The player is alive, on ground or on snow over it, not in water, and there is ground all round him. */
    private static void ground(ClientGameTestContext ctx, TestSingleplayerContext sp, String name) {
        for (int i = 0; i < 40 && !ctx.computeOnClient(mc -> mc.player.onGround()); i++) ctx.waitTicks(5);
        ctx.waitTicks(10);
        int[] h = sp.getServer().computeOnServer(s -> {
            var p = s.getPlayerList().getPlayers().get(0);
            int hi = -99_999, lo = 99_999, holes = 0;
            for (double i : new double[]{-0.3, 0.3}) for (double j : new double[]{-0.3, 0.3}) {
                int g = s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(p.getX() + i), (int) Math.floor(p.getZ() + j));
                hi = Math.max(hi, g);
                lo = Math.min(lo, g);
            }
            for (int i = -40; i <= 40; i++) for (int j = -40; j <= 40; j++) if (s.overworld().getHeight(Heightmap.Types.OCEAN_FLOOR, p.getBlockX() + i, p.getBlockZ() + j) <= s.overworld().getMinY()) holes++;
            return new int[]{lo, hi, holes, p.onGround() ? 1 : 0, p.isInWater() ? 1 : 0, p.isAlive() ? 1 : 0};
        });
        boolean own = ctx.computeOnClient(mc -> mc.player.onGround());
        double y = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getY());
        Real.must(h[5] == 1 && h[3] == 1 && own && h[4] == 0 && y > h[0] - 1.01 && y < h[1] + 1.01 && h[2] == 0, String.format(Locale.ROOT, "%s: y %.2f, the ground there ends at %d to %d; on the ground for the server %s, for the window %s; in water %s; columns without any ground within 40 m: %d",
                name, y, h[0], h[1], h[3] == 1, own, h[4] == 1, h[2]));
    }

    /** What kind of place the world begins at. False: in or under water. */
    private static boolean place(ClientGameTestContext ctx, TestSingleplayerContext sp, BlockPos spawn) {
        String[] got = sp.getServer().computeOnServer(s -> {
            var l = s.overworld();
            int x = spawn.getX(), z = spawn.getZ(), y = Real.top(x, z), lo8 = 99_999, hi8 = -99_999, lo = 99_999, hi = -99_999, steep = 0, wet = 0, all = 0, snow = 0;
            for (int i = -40; i <= 40; i++) for (int j = -40; j <= 40; j++) {
                int g = l.getHeight(Heightmap.Types.OCEAN_FLOOR, x + i, z + j) - 1;
                all++;
                lo = Math.min(lo, g);
                hi = Math.max(hi, g);
                if (Math.abs(i) <= 8 && Math.abs(j) <= 8) {
                    lo8 = Math.min(lo8, g);
                    hi8 = Math.max(hi8, g);
                }
                if (Math.abs(g - (l.getHeight(Heightmap.Types.OCEAN_FLOOR, x + i + 1, z + j) - 1)) > 1) steep++;
                if (!l.getFluidState(new BlockPos(x + i, g + 1, z + j)).isEmpty()) wet++;
            }
            for (int k = 0; k <= 4; k++) {
                var b = l.getBlockState(new BlockPos(x, y + k, z));
                if (b.is(net.minecraft.world.level.block.Blocks.SNOW)) snow += b.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS);
                if (b.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK) || b.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)) snow += 8;
            }
            boolean water = !l.getFluidState(new BlockPos(x, y + 1, z)).isEmpty() || !l.getFluidState(new BlockPos(x, y + 2, z)).isEmpty();
            boolean cliff = hi8 - lo8 > 12, summit = hi - (l.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z) - 1) < 1 && hi - lo > 25;
            return new String[]{String.format(Locale.ROOT, "SPAWN: x %d, z %d, the ground at %d m, spawn's own y %d; biome %s; on %s; ground within 8 m from %d to %d, within 40 m from %d to %d; %d of %d places there with a step of more than one block, %d under water; snow on it %d layers (8 are a block)",
                    x, z, y, spawn.getY(), l.getBiome(new BlockPos(x, y + 1, z)).unwrapKey().map(k -> k.identifier().toString()).orElse("?"), l.getBlockState(new BlockPos(x, y, z)), lo8, hi8, lo, hi, steep, all, wet, snow),
                    water ? "y" : "n", cliff ? "y" : "n", summit ? "y" : "n", "" + snow};
        });
        Proof.say(got[0]);
        Real.must(got[1].equals("n") && got[2].equals("n") && got[3].equals("n") && Integer.parseInt(got[4]) < 8, "dry land: " + got[1].equals("n") + "; no deep snow: " + (Integer.parseInt(got[4]) < 8) + "; no cliff (12 m within 8 m): " + got[2].equals("n") + "; no summit: " + got[3].equals("n"));
        return got[1].equals("n");
    }

    /** With the key, from where the player came to: he has to get 20 blocks away in four of eight directions; the game's own setting to jump up a step is on. */
    private static void walk(ClientGameTestContext ctx, TestSingleplayerContext sp, BlockPos at) {
        ctx.runOnClient(mc -> mc.options.autoJump().set(true));
        StringBuilder b = new StringBuilder();
        int far = 0, tried = 0;
        for (int a = 0; a < 8; a++) {
            float turn = new int[]{0, 180, 90, 270, 45, 225, 135, 315}[a];
            tried++;
            sp.getServer().runCommand(String.format(Locale.ROOT, "tp @a %d.5 %.1f %d.5 %.0f 10", at.getX(), y0(sp, at), at.getZ(), turn));
            stop(ctx);
            ctx.runOnClient(mc -> {
                mc.player.setYRot(turn);
                mc.player.setXRot(10);
            });
            var from = ctx.computeOnClient(mc -> mc.player.position());
            ctx.getInput().holdKeyFor((net.minecraft.client.Options o) -> o.keyUp, 130);
            ctx.waitTicks(10);
            var to = ctx.computeOnClient(mc -> mc.player.position());
            var there = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).position());
            double way = Math.hypot(to.x - from.x, to.z - from.z);
            if (way >= 20 && to.distanceTo(there) < 0.5) far++;
            b.append(String.format(Locale.ROOT, "; turn %.0f: %.1f m, %+.1f up", turn, way, to.y - from.y));
        }
        Real.must(far >= 4, "walking from the spawn: 20 blocks away in " + far + " of " + tried + " directions tried, in 6.5 seconds each" + b);
    }

    /** What the search for the spawn took: the land's rough map, and the tile that gives the height there; the models' runs meanwhile. Looked at every 20 ms from outside. */
    private static final class Search extends Thread {
        private static final int NONE = 0, ROUGH = 1, HEIGHT = 2;
        private final long[] nanos = new long[3];
        private final long[][] runs = new long[3][3];
        private volatile boolean over;

        Search() {
            super("td-search");
            setDaemon(true);
            start();
        }

        private static long[] now() {
            var m = com.github.xandergos.terraindiffusionmc.pipeline.PipelineModels.getInstance();
            return m == null ? new long[3] : new long[]{m.getCoarseModel().runs(), m.getBaseModel().runs(), m.getDecoderModel().runs()};
        }

        @Override
        public void run() {
            int was = NONE;
            long last = System.nanoTime();
            long[] before = now();
            Thread server = null;
            while (!over) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    return;
                }
                if (server == null || !server.isAlive()) for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().equals("Server thread")) server = t;
                int is = NONE;
                if (server != null) for (StackTraceElement e : server.getStackTrace()) {
                    if (!e.getClassName().endsWith("SpawnSelector")) continue;
                    if (e.getMethodName().equals("heightmapY")) is = HEIGHT;
                    else if (is == NONE) is = ROUGH;
                }
                long n = System.nanoTime();
                long[] r = now();
                nanos[was] += n - last;
                for (int i = 0; i < 3; i++) runs[was][i] += r[i] - before[i];
                last = n;
                before = r;
                was = is;
            }
        }

        String end() {
            over = true;
            return String.format(Locale.ROOT, "SEARCH for the spawn: %.1f s for the rough map with %d runs of the coarse model (20 a window), %d of the base model, %d of the decoder; then %.1f s for the height there with %d, %d and %d runs; outside the search %d, %d and %d", nanos[ROUGH] / 1e9, runs[ROUGH][0], runs[ROUGH][1], runs[ROUGH][2],
                    nanos[HEIGHT] / 1e9, runs[HEIGHT][0], runs[HEIGHT][1], runs[HEIGHT][2], runs[NONE][0], runs[NONE][1], runs[NONE][2]);
        }
    }

    private static void shot(ClientGameTestContext ctx, int[] size, String what) {
        ctx.getInput().resizeWindow(size[0], size[1]);
        ctx.waitTicks(3);
        Proof.say("picture " + ctx.takeScreenshot("first_" + Real.clock() + "_" + what));
        ctx.getInput().resizeWindow(320, 180);
    }

    private First() {
    }
}
