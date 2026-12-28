package cubicproof;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import java.util.List;

/**
 * -Dtd.run=flight: 35 metres a second over real land of a metre world where nobody has been, at view distances 5 and 10, then once more in a new world
 * while the terrain's own thread stands still for ten seconds, as it does when a model has to work out a new window. The land comes from windows that the
 * models worked out before (-Dtdstore); no model runs here. Asked: does the server's tick ever wait for the land, do the game's workers stand still for
 * it, how near did a missing column come?
 */
final class Flight {
    /** The square of 1,280 m whose windows are kept, and two lines through it far enough apart that the second one is new land. */
    private static final int X = Integer.getInteger("td.x", 2_437_632), Z = Integer.getInteger("td.z", 4_523_520), SIDE = 1_280;
    private static final int[] VIEWS = {5, 10}, LINE = {300, 940};
    private static volatile boolean on;
    private static long looks, still, server, serverLooks;
    private static int bad;

    static void run(ClientGameTestContext ctx) {
        LinkCheck.keptWindows();
        Worlds.clocks(ctx);
        Waits.ticks(50);
        Feel.listen();
        Thread t = new Thread(Flight::look, "td-flight-looks");
        t.setDaemon(true);
        t.start();
        ctx.runOnClient(mc -> mc.options.renderDistance().set(5));
        for (int round = 0; round < 2; round++) {
            try (TestSingleplayerContext sp = Proof.create(ctx, "terrain-diffusion-mc:metre_land", System.getProperty("td.seed", "5225971578199142948"),
                    () -> ContinentSize.setPending(ContinentSize.EARTH), s -> s.setGenerateStructures(false))) {
                must(WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE, "a world of 1 block = 1 metre");
                Worlds.quiet(sp);
                sp.getServer().runCommand("gamemode spectator @a");
                for (int i = 0; i < (round == 0 ? 2 : 1); i++) one(ctx, sp, VIEWS[i], Z + LINE[i], round == 1);
            }
        }
        Proof.say(Waits.ticks());
        must(Waits.byLand == 0, "no tick of the server had to wait for the land: " + Waits.byLand + " did");
        Proof.compared(Proof.judged, 1, "things judged in this game");
        Proof.say(bad == 0 ? "RESULT flight: pass" : "RESULT flight: " + bad + " failed");
    }

    private static void one(ClientGameTestContext ctx, TestSingleplayerContext sp, int v, int z, boolean stop) {
        int rim = 16 * (v + 9), seconds = (SIDE - 2 * rim) / 35;
        double from = X + rim + 0.5;
        Proof.distance(ctx, v);
        sp.getServer().runCommand("tp @a " + from + " 160 " + z + ".5 -90 20");
        ctx.waitTicks(20);
        boolean there = Arrived.all(ctx, (int) from >> 4, z >> 4, v, false);
        must(there, "view distance " + v + ": the columns around the start are there");
        synchronized (Flight.class) {
            looks = still = server = serverLooks = 0;
        }
        on = true;
        if (stop) new Thread(() -> {
            try {
                Thread.sleep(4_000);
                LocalTerrainProvider.withHydro(n -> {
                    try {
                        Thread.sleep(10_000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return null;
                });
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }, "td-stops-the-terrain").start();
        String how = Feel.fly(ctx, v, from, 35, seconds);
        on = false;
        long end = System.nanoTime();
        int x = ctx.computeOnClient(mc -> mc.player.getBlockX());
        boolean back = Arrived.all(ctx, x >> 4, z >> 4, v, false);
        synchronized (Flight.class) {
            Proof.say(String.format("view distance %d, 35 m/s for %d s%s: %s; all columns around the end were there %.1f s later; the game's workers stood still for the land in %.2f %% of %d looks at them; the server in %d of %d looks", v, seconds,
                    stop ? ", the terrain's thread stopped for 10 s after 4 s" : "", how, (System.nanoTime() - end) / 1e9, 100.0 * still / Math.max(1, looks), looks, server, serverLooks));
            must(back && (stop || still * 100 < looks), "view distance " + v + (stop ? ", with a stop of 10 s: the land comes back" : ": the workers stand still for the land in less than one of a hundred looks"));
        }
    }

    private static void must(boolean ok, String what) {
        Proof.judged++;
        if (!ok) bad++;
        Proof.say((ok ? "ok    " : "FAIL  ") + what);
    }

    /** Every 10 ms: which of the game's threads are inside the question for a tile that is not made yet? */
    private static void look() {
        try {
            for (List<Thread> at = null; ; Thread.sleep(10)) {
                if (!on) {
                    at = null;
                    continue;
                }
                if (at == null) at = Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().startsWith("Worker-Main") || t.getName().equals("Server thread")).toList();
                for (Thread t : at) {
                    boolean in = false;
                    for (StackTraceElement e : t.getStackTrace()) in |= e.getMethodName().equals("genHeightmap") && t.getState() != Thread.State.RUNNABLE;
                    synchronized (Flight.class) {
                        if (t.getName().equals("Server thread")) {
                            serverLooks++;
                            if (in) server++;
                        } else {
                            looks++;
                            if (in) still++;
                        }
                    }
                }
            }
        } catch (InterruptedException e) {
            // the end
        }
    }

    private Flight() {
    }
}
