package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;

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
            Proof.meanwhile(ctx);
            ctx.waitTicks(1);
        }
        if (loud || !missing.isEmpty()) Proof.say("columns in the window: " + when + (missing.isEmpty() ? "all there" : "NOT THERE AFTER 60 s: " + missing));
        return missing.isEmpty();
    }

    /** Waits until every column around one has come once more since a moment. */
    static boolean again(ClientGameTestContext ctx, long since, int cx, int cz, int r) {
        int n = 0;
        while (System.nanoTime() - since < 60_000_000_000L) {
            n = 0;
            for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) if (WHEN.getOrDefault(ChunkPos.pack(x, z), 0L) > since) n++;
            if (n == (2 * r + 1) * (2 * r + 1)) return true;
            ctx.waitTicks(1);
        }
        Proof.say("only " + n + " columns came a second time within 60 s");
        return false;
    }

    /** How many sections of the columns around one are such as all columns share. */
    static int shared(Level l, int cx, int cz, int r) {
        int n = 0;
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) for (var s : l.getChunk(x, z).getSections()) if (s instanceof SharedSection) n++;
        return n;
    }

    /** The light of the columns around one, as the very objects. @param twice counts those that stand for more than one section */
    static java.util.Set<Object> light(Level l, int cx, int cz, int r, int[] twice) {
        java.util.Set<Object> all = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (LightLayer k : LightLayer.values()) for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) for (int y = l.getMinSectionY() - 1; y <= l.getMaxSectionY() + 1; y++) {
            Object d = l.getLightEngine().getLayerListener(k).getDataLayerData(SectionPos.of(x, y, z));
            if (d != null && !all.add(d)) twice[0]++;
        }
        return all;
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
