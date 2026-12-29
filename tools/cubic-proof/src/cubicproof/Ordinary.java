package cubicproof;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPOutputStream;

/**
 * Land of one fixed seed (hills, caves, ores, trees, structures), chunk by chunk: a number for its blocks, biomes, sky light and
 * block light, on the server and on the client. The files of a game with the switch off and of one with it on, or of an older jar,
 * must be equal. World time stands still, so that no water flows; -Dmax.bg.threads=1 keeps the order in which chunks are decorated,
 * which otherwise differs from start to start in the game itself.
 *
 * <p>-Dtd.run=ordinary writes down two new worlds, so that what the game itself varies is known. If saves/old_&lt;kind&gt; is there, a
 * world kept from another jar, that is opened first: two of its places come from the disk, the third is new. -Dkind=ours takes a
 * world of the mod at scale 8 (with the kept windows of the terrain models), otherwise it is the game's own land.
 */
final class Ordinary {
    static final boolean OURS = System.getProperty("kind", "").equals("ours");
    private static final int R = OURS ? 1 : 3;
    /** The two places of old, and one that the kept world has never seen. */
    private static final int[][] AT = OURS ? new int[][]{{256, 0}, {256, 256}, {0, -384}} : new int[][]{{2_000, 2_000}, {-3_000, 1_000}, {2_000, -2_000}};
    private static final String[] WHAT = {"blocks", "biomes", "sky light", "block light", "blocks on the client", "biomes on the client", "sky light on the client", "block light on the client"};
    private static Map<String, long[]> first;

    static void both(ClientGameTestContext ctx, String name) {
        Path old = Path.of("saves", OURS ? "old_ours" : "old_ordinary");
        if (Files.exists(old.resolve("level.dat"))) {
            try (TestSingleplayerContext sp = new net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl(ctx, old).open()) {
                write(ctx, sp, name + "_old", 3);
            }
        }
        try (TestSingleplayerContext sp = create(ctx)) {
            write(ctx, sp, name + "_1", 2);
            int[] at = place(sp, 0); // what a player built, for the world that is kept
            for (String c : new String[]{"fill X 210 Z X 214 Z gold_block", "setblock X 215 Z torch", "setblock X 100 Z diamond_block"})
                sp.getServer().runCommand(c.replace("X", "" + at[0]).replace("Z", "" + at[1]));
            write(ctx, sp, name + "_kept", 2);
            Proof.say("kept world: " + sp.getWorldSave().getSaveDirectory().getFileName());
        }
        run(ctx, name + "_2");
    }

    static void run(ClientGameTestContext ctx, String name) {
        try (TestSingleplayerContext sp = create(ctx)) {
            write(ctx, sp, name, 3);
        }
    }

    static TestSingleplayerContext create(ClientGameTestContext ctx) {
        if (!OURS) return Proof.create(ctx, "minecraft:normal");
        return Proof.create(ctx, "terrain-diffusion-mc:terrain_diffusion", "4940325895194806924", () -> com.github.xandergos.terraindiffusionmc.world.WorldScaleSelectionState.setPendingScale(8), s -> s.updateDimensions((r, d) -> scale8(r, d)));
    }

    /** What the mod's own screen does when somebody chooses scale 8: its build height, sea level and generator. */
    private static net.minecraft.world.level.levelgen.WorldDimensions scale8(net.minecraft.core.HolderLookup.Provider r, net.minecraft.world.level.levelgen.WorldDimensions d) {
        try {
            Class<?> c = com.github.xandergos.terraindiffusionmc.client.WorldScaleSettingsScreen.class;
            var u = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            u.setAccessible(true);
            for (var m : c.getDeclaredMethods()) if (m.getName().equals("updateOverworld")) {
                m.setAccessible(true);
                return (net.minecraft.world.level.levelgen.WorldDimensions) m.invoke(((sun.misc.Unsafe) u.get(null)).allocateInstance(c), r.lookup(Registries.DIMENSION_TYPE).orElseThrow(), r.lookup(Registries.NOISE_SETTINGS).orElseThrow(), d, 8);
            }
            throw new IllegalStateException("updateOverworld has gone");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static int[] place(TestSingleplayerContext sp, int i) {
        BlockPos p = OURS ? sp.getServer().computeOnServer(s -> s.overworld().getRespawnData().pos()) : BlockPos.ZERO;
        return new int[]{p.getX() + AT[i][0], p.getZ() + AT[i][1]};
    }

    private static void write(ClientGameTestContext ctx, TestSingleplayerContext sp, String name, int places) {
        Map<String, long[]> all = new TreeMap<>();
        Worlds.quiet(sp);
        sp.getServer().runCommand("tick freeze");
        // every block as well: where two worlds differ, the kind of block says whether it is a tree, ore or a structure
        try (var o = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(Path.of("ordinary_" + name + ".blocks.gz")))))) {
            for (int k = 0; k < places; k++) {
                int[] at = place(sp, k);
                sp.getServer().runCommand("gamemode spectator @a");
                sp.getServer().runCommand("tp @a " + at[0] + ".5 200 " + at[1] + ".5 0 60");
                int cx = at[0] >> 4, cz = at[1] >> 4;
                ctx.waitTicks(10);
                for (int i = 0; !Arrived.all(ctx, cx, cz, R, false); i++) if (i == 9) throw new IllegalStateException("columns did not come");
                Worlds.light(ctx, sp);
                int dark = ctx.computeOnClient(mc -> { // light that the window knows nothing of yet
                    int n = 0;
                    for (int x = cx - R; x <= cx + R; x++) for (int z = cz - R; z <= cz + R; z++) if (!mc.level.getLightEngine().lightOnInColumn(net.minecraft.core.SectionPos.getZeroNode(x, z))) n++;
                    return n;
                });
                if (dark > 0) Proof.say(dark + " columns are still without light in the window");
                for (int x = cx - R; x <= cx + R; x++) for (int z = cz - R; z <= cz + R; z++) {
                    int px = x, pz = z;
                    long[] s = sp.getServer().computeOnServer(q -> sums(q.overworld(), px, pz)), c = ctx.computeOnClient(mc -> sums(mc.level, px, pz));
                    all.put(x + " " + z, new long[]{s[0], s[1], s[2], s[3], c[0], c[1], c[2], c[3]});
                    int[] b = sp.getServer().computeOnServer(q -> blocks(q.overworld(), px, pz));
                    o.writeUTF(x + " " + z);
                    o.writeInt(sp.getServer().computeOnServer(q -> q.overworld().getMinY()));
                    o.writeInt(b.length);
                    for (int v : b) o.writeShort(v);
                }
            }
            Files.write(Path.of("ordinary_" + name + ".txt"), all.entrySet().stream().map(e -> e.getKey() + " " + String.join(" ", java.util.Arrays.stream(e.getValue()).mapToObj(Long::toHexString).toList())).toList());
            names();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        String tall = sp.getServer().computeOnServer(s -> {
            List<String> l = new java.util.ArrayList<>();
            s.registryAccess().lookupOrThrow(Registries.DIMENSION_TYPE).listElementIds().filter(k -> k.identifier().getPath().contains("metre")).forEach(k -> l.add("dimension type " + k.identifier()));
            s.registryAccess().lookupOrThrow(Registries.WORLD_PRESET).listElementIds().filter(k -> k.identifier().getNamespace().equals("terrain-diffusion-mc") && k.identifier().getPath().contains("metre")).forEach(k -> l.add("world preset " + k.identifier()));
            s.getPackRepository().getAvailableIds().stream().filter(k -> k.contains("tall")).forEach(k -> l.add("data pack " + k));
            return l.toString();
        });
        Proof.say("of the tall world this game knows " + tall + "; heights " + sp.getServer().computeOnServer(s -> s.overworld().getMinY() + " to " + s.overworld().getMaxY()));
        long kinds = all.values().stream().map(v -> v[0]).distinct().count();
        Proof.say("world " + name + ": " + all.size() + " chunks written down, " + kinds + " of them different from each other");
        if (first == null) first = all;
        else Proof.say("world " + name + " against the first of this game: " + compare(first, all));
    }

    static void names() throws IOException {
        if (!Files.exists(Path.of("ordinary_names.txt")))
            Files.write(Path.of("ordinary_names.txt"), java.util.stream.IntStream.range(0, Block.BLOCK_STATE_REGISTRY.size()).mapToObj(i -> Block.stateById(i).toString()).toList());
    }

    private static String compare(Map<String, long[]> a, Map<String, long[]> b) {
        int[] n = new int[WHAT.length];
        for (var e : a.entrySet()) {
            long[] q = b.get(e.getKey());
            if (q == null) continue;
            for (int i = 0; i < n.length; i++) if (q[i] != e.getValue()[i]) n[i]++;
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
