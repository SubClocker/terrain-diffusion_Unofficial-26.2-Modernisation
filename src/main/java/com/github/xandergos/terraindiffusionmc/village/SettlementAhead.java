package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Makes the list of settlements round every player before the ground there is made, so that no chunk has to wait for it:
 * the region a player is in and the eight round it, the nearest first, one at a time on a thread of its own. Its questions
 * to the terrain models wait behind the game's own tiles, until somebody comes to need the region being made.
 */
public final class SettlementAhead {
    private static final int EVERY = 40;
    private static final AtomicBoolean BUSY = new AtomicBoolean();

    private SettlementAhead() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(SettlementAhead::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> LocalTerrainProvider.Behind.drop());
    }

    private static void tick(MinecraftServer s) {
        if (s.getTickCount() % EVERY != 0 || BUSY.get() || !SettlementIndex.enabled()) return;
        ServerLevel ow = s.overworld();
        if (ow == null || !SeaLevelShift.isOurs(ow.getChunkSource().getGenerator())) return;
        long best = Long.MAX_VALUE;
        int[] at = null;
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            if (p.level() != ow) continue;
            int[] q = SettlementIndex.missingNear(p.getBlockX(), p.getBlockZ());
            if (q != null && q[2] < best) {
                best = q[2];
                at = q;
            }
        }
        if (at == null || !BUSY.compareAndSet(false, true)) return;
        final int x = at[0], z = at[1];
        LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
        Thread t = new Thread(() -> {
            try {
                SettlementIndex.in(x, z, x + 1, z + 1);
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
