package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.LeftUndone;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Works out the settlements round every player before the ground there is made, so that no chunk has to wait for them:
 * the list for the region a player is in and the eight round it, and for the settlements within {@link #SITES} blocks
 * where exactly they stand; the nearest first, one at a time on a thread of its own. Its questions to the terrain models
 * wait behind the game's own tiles, until somebody comes to need the region being made.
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
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            LeftUndone.stop();
            LocalTerrainProvider.Behind.drop();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
            LeftUndone.closed();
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
        long best = Long.MAX_VALUE;
        int[] at = null;
        SettlementIndex.Placed site = null;
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            if (p.level() != ow) continue;
            int[] q = SettlementIndex.missingNear(p.getBlockX(), p.getBlockZ());
            if (q != null && q[2] < best) {
                best = q[2];
                at = q;
                site = null;
            }
            SettlementIndex.Undecided u = SettlementIndex.undecidedNear(p.getBlockX(), p.getBlockZ(), SITES);
            if (u != null && u.blocks() < best) {
                best = u.blocks();
                site = u.place();
            }
        }
        // the lights of the coast, the monasteries and the castles follow from the settlements, so they come after them
        Runnable more = null;
        if (at == null && site == null) for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            if (more == null && p.level() == ow) more = CoastLights.undecidedNear(p.getBlockX(), p.getBlockZ(), SITES);
            if (more == null && p.level() == ow) more = Monasteries.undecidedNear(p.getBlockX(), p.getBlockZ(), SITES);
            if (more == null && p.level() == ow) more = Castles.undecidedNear(p.getBlockX(), p.getBlockZ(), SITES);
            if (more == null && p.level() == ow) more = MonasteryRoads.undecidedNear(p.getBlockX(), p.getBlockZ(), ROADS);
        }
        SettlementIndex.missed();   // (what these did not know is nobody else's question)
        if (at == null && site == null && more == null || !BUSY.compareAndSet(false, true)) return;
        final int x = at == null ? 0 : at[0], z = at == null ? 0 : at[1];
        final SettlementIndex.Placed of = site;
        final Runnable then = more;
        LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
        Thread t = new Thread(() -> {
            try {
                if (then != null) then.run();
                else if (of != null) SettlementIndex.onGround(of);
                else SettlementIndex.in(x, z, x + 1, z + 1);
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
}
