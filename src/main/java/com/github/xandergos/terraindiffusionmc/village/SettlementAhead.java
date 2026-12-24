package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Works out the settlements round every player before the ground there is made, so that no chunk has to wait for them:
 * the list for the region a player is in and the eight round it, and for the settlements within {@link #SITES} blocks
 * (monasteries: {@value #ROADS}) where exactly they stand; the nearest first, one at a time on a thread of its own, which
 * also looks what is missing: that may read regions from the world's folder. Its questions to the terrain models wait
 * behind the game's own tiles, until somebody comes to need the region being made.
 */
public final class SettlementAhead {
    private static final int EVERY = 40, SITES = 3000, ROADS = 1500;
    /** Ticks without a new attempt after one that failed. */
    private static final int PAUSE = 1200;
    private static volatile boolean failed;
    private static int pausedUntil;
    private static final AtomicBoolean BUSY = new AtomicBoolean();

    private SettlementAhead() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(SettlementAhead::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> LocalTerrainProvider.Behind.drop());
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
            failed = false;
            pausedUntil = 0;
        });
    }

    private static void tick(MinecraftServer s) {
        if (s.getTickCount() % EVERY != 0 || BUSY.get() || !SettlementIndex.enabled()) return;
        ServerLevel ow = s.overworld();
        if (ow == null || !SeaLevelShift.isOurs(ow.getChunkSource().getGenerator())) return;
        if (failed) {
            failed = false;
            pausedUntil = s.getTickCount() + PAUSE;
        }
        if (s.getTickCount() < pausedUntil) return;
        int[] at = s.getPlayerList().getPlayers().stream().filter(p -> p.level() == ow)
                .flatMapToInt(p -> java.util.stream.IntStream.of(p.getBlockX(), p.getBlockZ())).toArray();
        if (at.length == 0 || !BUSY.compareAndSet(false, true)) return;
        LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
        Thread t = new Thread(() -> {
            try {
                Runnable next = next(at);
                SettlementIndex.missed();   // (what the search did not know is nobody else's question)
                if (next == null) return;
                next.run();
                failed = SettlementIndex.missed();
            } finally {
                b[0].close();
                BUSY.set(false);
            }
        }, "settlements-ahead");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        b[0] = LocalTerrainProvider.Behind.open(t);
        t.start();
    }

    /** What is to be worked out next for players at these blocks (x, z of each); null: nothing. */
    private static Runnable next(int[] players) {
        long best = Long.MAX_VALUE;
        int[] at = null;
        SettlementIndex.Placed site = null;
        for (int k = 0; k < players.length; k += 2) {
            int[] q = SettlementIndex.missingNear(players[k], players[k + 1]);
            if (q != null && q[2] < best) {
                best = q[2];
                at = q;
                site = null;
            }
            SettlementIndex.Undecided u = SettlementIndex.undecidedNear(players[k], players[k + 1], SITES);
            if (u != null && u.blocks() < best) {
                best = u.blocks();
                site = u.place();
            }
        }
        if (site != null) {
            SettlementIndex.Placed of = site;
            return () -> SettlementIndex.onGround(of);
        }
        if (at != null) {
            int x = at[0], z = at[1];
            return () -> SettlementIndex.in(x, z, x + 1, z + 1);
        }
        // the lights of the coast, the monasteries and the castles follow from the settlements, so they come after them
        for (int k = 0; k < players.length; k += 2) {
            Runnable more = CoastLights.undecidedNear(players[k], players[k + 1], SITES);
            if (more == null) more = Monasteries.undecidedNear(players[k], players[k + 1], ROADS);
            if (more == null) more = Castles.undecidedNear(players[k], players[k + 1], SITES);
            if (more == null) more = MonasteryRoads.undecidedNear(players[k], players[k + 1], ROADS);
            if (more != null) return more;
        }
        return null;
    }
}
