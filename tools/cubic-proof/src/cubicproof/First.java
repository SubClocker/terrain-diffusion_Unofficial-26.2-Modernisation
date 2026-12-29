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
 * planet's map and all windows of the models made on the way, to the world's own spawn; then closed while tiles are being made. Limits: -Dtd.limit=minutes to the first ground (80), 60 s to close.
 */
final class First {
    private static final long LIMIT = Integer.getInteger("td.limit", 80) * 60_000_000_000L;
    private static final String CHECKS = "nothing kept; Earth and the switch; the loading line; the world's own spawn; ground stands; the player stands on ground; no tick waited for land; closed while tiles are made; memory and files";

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
            if (ctx.computeOnClient(mc -> mc.level != null && mc.player != null && mc.gui.screen() == null)) break;
            if (System.nanoTime() - said > 60_000_000_000L) {
                said = System.nanoTime();
                Proof.say(String.format(Locale.ROOT, "waiting: %.0f s; %s for %d s, %d tiles made, %d waiting, %d runs of the models; %s; %s", (said - t) / 1e9, stage, StartProgress.seconds(), StartProgress.tilesMade(), LocalTerrainProvider.tilesWaiting(),
                        OnnxModel.totalRuns() - runs, Live.memory(), ctx.computeOnClient(mc -> mc.gui.screen() == null ? "no screen" : mc.gui.screen().getClass().getSimpleName())));
            }
            if (System.nanoTime() - t > LIMIT) throw new IllegalStateException("not in the world after " + LIMIT / 60_000_000_000L + " minutes");
            ctx.waitTick();
        }
        Proof.say(String.format(Locale.ROOT, "FIRST: in the world after %.0f s from the press of the button; %d tiles, %d runs of the models, %.0f s in them; %s", (System.nanoTime() - t) / 1e9, StartProgress.tilesMade(), OnnxModel.totalRuns() - runs, OnnxModel.totalRunNanos() / 1e9, Live.memory()));
        // (models that were ready before the button was pressed are nothing to wait for: then there is no line about them)
        Real.must(seen.contains(StartProgress.Stage.PLANET_MAP) && seen.contains(StartProgress.Stage.LAND), "the loading line: it spoke of " + seen + (seen.contains(StartProgress.Stage.MODELS) ? "" : "; the models were ready before the button was pressed"));
        var server = ctx.computeOnClient(Minecraft::getSingleplayerServer);
        Path save = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
        Map<Long, SavedColumns.Column> last;
        long close;
        TestSingleplayerContext sp = new TestSingleplayerContextImpl(ctx, new TestWorldSaveImpl(ctx, save), server);
        try (sp) {
            Real.game = sp;
            BlockPos at = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition()), spawn = sp.getServer().computeOnServer(s -> s.getRespawnData().pos());
            for (int i = 0; !Arrived.all(ctx, at.getX() >> 4, at.getZ() >> 4, 4, true); i++) if (System.nanoTime() - t > LIMIT) throw new IllegalStateException("columns did not come");
            Proof.say(String.format(Locale.ROOT, "FIRST: 81 columns stand after %.0f s from the press of the button; %d tiles, %d runs of the models; %s", (System.nanoTime() - t) / 1e9, StartProgress.tilesMade(), OnnxModel.totalRuns() - runs, Live.memory()));
            Real.must(WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE && Math.hypot(at.getX() - spawn.getX(), at.getZ() - spawn.getZ()) < 48, "the world's own spawn: " + spawn.toShortString() + ", the player came to " + at.toShortString() + ", scale " + WorldScaleManager.getCurrentScale());
            shot(ctx, size, "world");
            int[] h = sp.getServer().computeOnServer(s -> {
                var p = s.getPlayerList().getPlayers().get(0);
                int g = s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, p.getBlockX(), p.getBlockZ()), holes = 0;
                for (int i = -40; i <= 40; i++) for (int j = -40; j <= 40; j++) if (s.overworld().getHeight(Heightmap.Types.OCEAN_FLOOR, p.getBlockX() + i, p.getBlockZ() + j) <= s.overworld().getMinY()) holes++;
                return new int[]{g, holes, p.onGround() ? 1 : 0, p.isInWater() ? 1 : 0, p.isAlive() ? 1 : 0};
            });
            boolean own = ctx.computeOnClient(mc -> mc.player.onGround());
            double y = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getY());
            Real.must(h[4] == 1 && (h[2] == 1 && own || h[3] == 1) && y > h[0] - 2.1 && y < h[0] + 1.1 && h[1] == 0, String.format(Locale.ROOT, "the player stands on ground: y %.2f, the ground there ends at %d; on the ground for the server %s, for the window %s, in water %s; columns without any ground within 40 m: %d", y, h[0], h[2] == 1, own, h[3] == 1, h[1]));
            Worlds.quiet(sp);
            Proof.say(Waits.ticks());
            Real.must(Waits.byLand == 0, "no tick of the server had to wait for the land: " + Waits.byLand + " did");
            // away, so that new tiles are wanted; and closed as soon as a model is at work for them
            last = Real.standing(sp);
            int tiles = StartProgress.tilesMade();
            long runsNow = OnnxModel.totalRuns();
            sp.getServer().runCommand("gamemode spectator @a");
            sp.getServer().runCommand(String.format(Locale.ROOT, "tp @a %d 3000 %d", at.getX() + 9_000, at.getZ()));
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

    private static void shot(ClientGameTestContext ctx, int[] size, String what) {
        ctx.getInput().resizeWindow(size[0], size[1]);
        ctx.waitTicks(3);
        Proof.say("picture " + ctx.takeScreenshot("first_" + Real.clock() + "_" + what));
        ctx.getInput().resizeWindow(320, 180);
    }

    private First() {
    }
}
