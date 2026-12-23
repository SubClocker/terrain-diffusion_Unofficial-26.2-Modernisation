package cubicproof;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Whether a column has reached the window: the one place that knows, because {@code ClientLevel.hasChunk} always says yes. */
public final class Arrived {
    private static final Map<Long, Long> WHEN = new ConcurrentHashMap<>();
    private static boolean listening;

    private Arrived() {
    }

    public static boolean here(Minecraft mc, int cx, int cz) {
        return mc.level != null && mc.level.getChunkSource().hasChunk(cx, cz);
    }

    /** The question itself put to the test: a column a thousand columns away is not here, the player's own is. */
    public static boolean honest(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> !here(mc, mc.player.chunkPosition().x() + 1_000, mc.player.chunkPosition().z()) && !here(mc, mc.player.chunkPosition().x(), mc.player.chunkPosition().z() - 1_000));
    }

    /** Waits up to 60 seconds for the columns around one; says when each came, and names those that did not. @return whether all are here */
    public static boolean all(ClientGameTestContext ctx, int cx, int cz, int r, boolean loud) {
        if (!listening) {
            ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> WHEN.put(chunk.getPos().pack(), System.nanoTime()));
            listening = true;
        }
        long t0 = System.nanoTime();
        StringBuilder missing = new StringBuilder(), when = new StringBuilder();
        while (true) {
            missing.setLength(0);
            when.setLength(0);
            ctx.runOnClient(mc -> {
                for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) {
                    Long t = WHEN.get(ChunkPos.pack(x, z));
                    if (!here(mc, x, z)) missing.append(x).append(' ').append(z).append("; ");
                    else when.append(String.format("%d %d %s; ", x, z, t == null || t < t0 ? "before" : String.format("%.1f s", (t - t0) / 1e9)));
                }
            });
            if (missing.isEmpty() || System.nanoTime() - t0 > 60_000_000_000L) break;
            ctx.waitTicks(1);
        }
        if (loud || !missing.isEmpty()) Proof.say("columns in the window: " + when + (missing.isEmpty() ? "all there" : "NOT THERE AFTER 60 s: " + missing));
        return missing.isEmpty();
    }

    /** Below the test land's plain a column is solid from the bottom up: places there that are air, of one in every section. */
    public static int hollow(Level l, int cx, int cz, int r) {
        int air = 0;
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) for (int y = l.getMinY() + 5; y < -40; y += 16)
            if (l.getBlockState(new BlockPos(x * 16 + 5, y, z * 16 + 5)).isAir()) air++;
        return air;
    }

    /** What the machine is doing meanwhile. */
    public static String load() {
        try {
            return "load " + java.nio.file.Files.readString(java.nio.file.Path.of("/proc/loadavg")).split(" ")[0] + " on " + Runtime.getRuntime().availableProcessors() + " cores";
        } catch (java.io.IOException e) {
            return "load unknown";
        }
    }
}
