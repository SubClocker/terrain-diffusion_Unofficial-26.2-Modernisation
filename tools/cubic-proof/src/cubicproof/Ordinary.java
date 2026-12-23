package cubicproof;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The game's own land in an ordinary world of one fixed seed (hills, caves, ores, trees, structures), chunk by chunk: a number for
 * its blocks, biomes, sky light and block light, on the server and on the client. The files of a game with the switch off and of one
 * with it on must be equal. World time stands still, so that no water flows; -Dmax.bg.threads=1 keeps the order in which chunks are
 * decorated, which otherwise differs from start to start in the game itself.
 */
final class Ordinary {
    private static final int R = 3;
    private static final int[][] AT = {{2_000, 2_000}, {-3_000, 1_000}};
    private static final String[] WHAT = {"blocks", "biomes", "sky light", "block light", "blocks on the client", "biomes on the client", "sky light on the client", "block light on the client"};
    private static Map<String, long[]> first;

    static void run(ClientGameTestContext ctx, String name) {
        Map<String, long[]> all = new TreeMap<>();
        Map<String, int[]> blocks = new TreeMap<>();
        try (TestSingleplayerContext sp = Proof.create(ctx, "minecraft:normal")) {
            Worlds.quiet(sp);
            sp.getServer().runCommand("tick freeze");
            for (int[] at : AT) {
                sp.getServer().runCommand("gamemode spectator @a");
                sp.getServer().runCommand("tp @a " + at[0] + ".5 200 " + at[1] + ".5 0 60");
                int cx = at[0] >> 4, cz = at[1] >> 4;
                ctx.waitTicks(10);
                ctx.waitFor(mc -> {
                    for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) if (!mc.level.getChunkSource().hasChunk(cx + x, cz + z)) return false;
                    return true;
                }, 12_000);
                Worlds.light(ctx, sp);
                for (int x = cx - R; x <= cx + R; x++) for (int z = cz - R; z <= cz + R; z++) {
                    int px = x, pz = z;
                    long[] s = sp.getServer().computeOnServer(q -> sums(q.overworld(), px, pz)), c = ctx.computeOnClient(mc -> sums(mc.level, px, pz));
                    blocks.put(x + " " + z, sp.getServer().computeOnServer(q -> blocks(q.overworld(), px, pz)));
                    all.put(x + " " + z, new long[]{s[0], s[1], s[2], s[3], c[0], c[1], c[2], c[3]});
                }
            }
        }
        List<String> lines = all.entrySet().stream().map(e -> e.getKey() + " " + String.join(" ", java.util.Arrays.stream(e.getValue()).mapToObj(Long::toHexString).toList())).toList();
        try {
            Files.write(Path.of("ordinary_" + name + ".txt"), lines);
            // every block as well: where two worlds differ, the kind of block says whether it is a tree, ore or a structure
            try (var o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.util.zip.GZIPOutputStream(Files.newOutputStream(Path.of("ordinary_" + name + ".blocks.gz")))))) {
                for (var e : blocks.entrySet()) {
                    o.writeUTF(e.getKey());
                    o.writeInt(e.getValue().length);
                    for (int b : e.getValue()) o.writeInt(b);
                }
            }
            if (!Files.exists(Path.of("ordinary_names.txt")))
                Files.write(Path.of("ordinary_names.txt"), java.util.stream.IntStream.range(0, Block.BLOCK_STATE_REGISTRY.size()).mapToObj(i -> Block.stateById(i).toString()).toList());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        long kinds = all.values().stream().map(v -> v[0]).distinct().count();
        Proof.say("ordinary world " + name + ": " + all.size() + " chunks written down, " + kinds + " of them different from each other");
        if (first == null) first = all;
        else Proof.say("ordinary world " + name + " against the first of this game: " + compare(first, all));
    }

    private static String compare(Map<String, long[]> a, Map<String, long[]> b) {
        int[] n = new int[WHAT.length];
        for (var e : a.entrySet()) {
            long[] q = b.get(e.getKey());
            for (int i = 0; i < n.length; i++) if (q == null || q[i] != e.getValue()[i]) n[i]++;
        }
        StringBuilder s = new StringBuilder("chunks that differ:");
        for (int i = 0; i < n.length; i++) s.append(i == 0 ? " " : ", ").append(n[i]).append(" in ").append(WHAT[i]);
        return s.toString();
    }

    /** From the bottom up, each layer row by row. */
    private static int[] blocks(Level l, int cx, int cz) {
        int[] b = new int[l.getHeight() * 256];
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < b.length; i++) b[i] = Block.getId(l.getBlockState(p.set((cx << 4) + (i & 15), l.getMinY() + (i >> 8), (cz << 4) + (i >> 4 & 15))));
        return b;
    }

    private static long[] sums(Level l, int cx, int cz) {
        long[] h = new long[4];
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int x0 = cx << 4, z0 = cz << 4;
        for (int y = l.getMinY(); y <= l.getMaxY(); y++) for (int k = 0; k < 256; k++) {
            p.set(x0 + (k & 15), y, z0 + (k >> 4));
            h[0] = h[0] * 1_000_003 + Block.getId(l.getBlockState(p));
            if ((p.getX() & 3) == 0 && (y & 3) == 0 && (p.getZ() & 3) == 0)
                h[1] = h[1] * 1_000_003 + l.getChunk(cx, cz).getNoiseBiome(p.getX() >> 2, y >> 2, p.getZ() >> 2).unwrapKey().map(b -> b.identifier().hashCode()).orElse(0);
            h[2] = h[2] * 1_000_003 + l.getBrightness(LightLayer.SKY, p);
            h[3] = h[3] * 1_000_003 + l.getBrightness(LightLayer.BLOCK, p);
        }
        return h;
    }
}
