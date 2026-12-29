package cubicproof;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPOutputStream;

/**
 * -Dtd.run=fixed: land made without chance. The game lets it depend on the order in which neighbouring chunks are decorated where ore,
 * a patch of granite or a tree reaches across a border, and that order differs from start to start. Here the server is asked for one chunk after
 * the other, each only when the one before is finished, far from the player: first all of them up to the state before decorations, then the
 * decorations one by one, then the finished chunks with their light. Two worlds of one jar must then be equal, and only then a comparison of two jars says something.
 *
 * <p>A world kept from another jar (saves/old_&lt;kind&gt;) is opened first and read from the disk at the same places, without a player near and with the time standing still.
 *
 * <p>With -Dfault=true the second world has a single block set wrongly at the moment its chunk is decorated: the comparison must find it.
 */
final class FixedOrder {
    private static final int R = 4;
    /** The 5 x 5 chunks in the Nether; no place of the overworld has such numbers, so they need no name of their own in the lists. */
    private static final int NETHER = 1_000;

    static void run(ClientGameTestContext ctx, String name) {
        String worlds = System.getProperty("worlds");
        if (worlds != null) {
            String[] w = worlds.split(",");
            for (int i = 0; i < w.length; i++) {
                String n = w[i].split(":")[0];
                Path from = null;
                if (n.equals("same")) from = Path.of("saves", "fkept");
                if (n.equals("again")) try {
                    from = Path.of("saves", Files.readAllLines(Path.of("ordinary_" + name + "_1.info")).getFirst().substring(12));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                java.util.List<String> todo = new java.util.ArrayList<>();
                for (char c : w[i].split(":")[1].toCharArray()) todo.add(c == 'N' ? "Nether" : "place " + c);
                world(ctx, name + "_" + n, todo, false, from, i == w.length - 1);
            }
            return;
        }
        boolean fault = Boolean.getBoolean("fault");
        Path old = Path.of("saves", Ordinary.OURS ? "old_ours" : "old_ordinary");
        if (Files.exists(old.resolve("level.dat"))) world(ctx, name + "_old", 2, false, old);
        Path same = Path.of("saves", "fkept"); // the first world of the other jar's game
        if (Files.exists(same.resolve("level.dat"))) world(ctx, name + "_same", 2, false, same);
        Map<String, long[]> a = world(ctx, name + "_1", 2, false, null);
        world(ctx, name + "_again", 2, false, kept); // the same world, closed and read from the disk
        if (Boolean.getBoolean("nosecond")) return; // the second new world is there already, from another start of the same jar
        Map<String, long[]> b = world(ctx, name + (fault ? "_fault" : "_2"), fault ? 1 : 2, fault, null);
        int[] n = new int[6];
        for (var e : b.entrySet()) for (int i = 0; i < 6; i++) if (a.get(e.getKey())[i] != e.getValue()[i]) n[i]++;
        Proof.say("fixed order, " + (fault ? "one block planted wrongly in the second world" : "two worlds of this jar") + ": of " + b.size() + " chunks differ " + n[0] + " in blocks, " + n[1] + " in biomes, " + n[2] + " in sky light, " + n[3]
                + " in block light; before decorations " + n[4] + " in blocks, " + n[5] + " in biomes");
    }

    /**
     * One world. Every place goes into the world's files the moment it is ready: the blocks, the sums, and a line of its own in the .info file with the world's heights, sea level and
     * dimension type and the number of blocks planted. A game that was cut off leaves them behind; started again in the same folder it only makes the places that are missing.
     */
    private static Map<String, long[]> world(ClientGameTestContext ctx, String name, int places, boolean fault, Path old) {
        java.util.List<String> todo = new java.util.ArrayList<>();
        for (int k = 1; k <= places; k++) todo.add("place " + k);
        if (!fault) todo.add("Nether");
        return world(ctx, name, todo, fault, old, false);
    }

    /**
     * @param last the game ends with this world, without closing it: at scale 8 one place fills most of the memory, and closing would write more than a thousand chunks at once.
     *             With -Dkeep=true it is written to the disk in small goes first, for another game to open
     */
    private static Map<String, long[]> world(ClientGameTestContext ctx, String name, java.util.List<String> todo, boolean fault, Path old, boolean last) {
        Map<String, long[]> all = new TreeMap<>();
        Path info = Path.of("ordinary_" + name + ".info"), sums = Path.of("ordinary_" + name + ".txt"), blocks = Path.of("ordinary_" + name + ".blocks.gz");
        try {
            java.util.List<String> done = Files.exists(info) ? Files.readAllLines(info) : java.util.List.of();
            if (done.isEmpty()) {
                Files.deleteIfExists(blocks);
                Files.deleteIfExists(sums);
            } else for (String l : Files.readAllLines(sums)) {
                String[] q = l.split(" ");
                all.put(q[0] + " " + q[1], java.util.Arrays.stream(q, 2, q.length).mapToLong(x -> Long.parseUnsignedLong(x, 16)).toArray());
            }
            for (String l : done) if (name.endsWith("_1") && l.startsWith("kept world: ")) {
                kept = Path.of("saves", l.substring(12));
                Proof.say(l);
                old = kept;
            }
            for (String l : done) todo.remove(l.split(":")[0]);
            if (todo.isEmpty()) {
                Proof.say("world " + name + ": all places are there already");
                return all;
            }
            if (Ordinary.OURS) ctx.runOnClient(mc -> mc.options.renderDistance().set(2)); // nothing near the player is compared, and his land takes as much memory as a place (the test's window asks for 5, whatever options.txt says)
            try (TestSingleplayerContext sp = old == null ? Ordinary.create(ctx) : new net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl(ctx, old).open()) {
                Worlds.quiet(sp);
                sp.getServer().runCommand("tick freeze");
                sp.getServer().runCommand("gamemode spectator @a");
                Worlds.light(ctx, sp); // the land around the player is finished
                kept = sp.getWorldSave().getSaveDirectory();
                String how = sp.getServer().computeOnServer(s -> "heights " + s.overworld().getMinY() + " to " + s.overworld().getMaxY() + ", sea level " + s.overworld().getSeaLevel() + ", " + s.overworld().dimensionTypeRegistration().unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
                Proof.say("world " + name + ": " + how);
                if (name.endsWith("_1") && old == null) {
                    Proof.say("kept world: " + kept.getFileName());
                    add(info, "kept world: " + kept.getFileName());
                    Files.write(sums, java.util.List.of());
                }
                Ordinary.names();
                for (String what : todo) {
                    boolean nether = what.equals("Nether");
                    int[] at = nether ? new int[]{NETHER << 4, NETHER << 4} : Ordinary.OURS ? places(sp)[what.charAt(6) - '1'] : Ordinary.place(sp, what.charAt(6) - '1');
                    var bytes = new java.io.ByteArrayOutputStream(); // to the file in one piece: a game that is cut off leaves no half place there
                    String said = sp.getServer().computeOnServer(s -> {
                        ServerLevel l = nether ? s.getLevel(net.minecraft.world.level.Level.NETHER) : s.overworld();
                        try (var o = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(bytes)))) {
                            return make(l, at[0] >> 4, at[1] >> 4, nether ? 2 : R, fault, all, o);
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    });
                    Files.write(blocks, bytes.toByteArray(), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                    Files.write(sums, all.entrySet().stream().map(e -> e.getKey() + " " + String.join(" ", java.util.Arrays.stream(e.getValue()).mapToObj(Long::toHexString).toList())).toList());
                    add(info, what + ": " + how + ", planted blocks " + (fault ? 1 : 0) + "; " + said);
                    Proof.say("world " + name + ", " + what + ": " + said);
                    if (Boolean.getBoolean("plant") && what.equals("place 1") && name.endsWith("_1")) plant(sp, name.substring(0, name.length() - 1) + "fault", at[0] >> 4, at[1] >> 4, how, all);
                    if (last && !Boolean.getBoolean("keep")) continue;
                    said = sp.getServer().computeOnServer(s -> drop(nether ? s.getLevel(net.minecraft.world.level.Level.NETHER) : s.overworld(), at[0] >> 4, at[1] >> 4, nether ? 2 : R));
                    Proof.say("world " + name + ", " + what + ", dropped: " + said);
                    if (said.contains("NOT DROPPED") && !last) {
                        ctx.waitTicks(5); // the log is written
                        Runtime.getRuntime().halt(3);
                    }
                }
                if (last) {
                    Proof.say("RESULT fixed: done");
                    ctx.waitTicks(10); // the log is written
                    Runtime.getRuntime().halt(0);
                }
                sp.getServer().runOnServer(s -> caughtUp(s));
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return all;
    }

    /** One block set wrongly in a place that is ready, and the place read once more: the comparison must find just this one. */
    private static void plant(TestSingleplayerContext sp, String name, int cx, int cz, String how, Map<String, long[]> all) throws IOException {
        Map<String, long[]> bad = new TreeMap<>(), bare = new TreeMap<>();
        all.forEach((k, v) -> bare.put(k, new long[]{v[4], v[5]}));
        var bytes = new java.io.ByteArrayOutputStream();
        String said = sp.getServer().computeOnServer(s -> {
            try (var o = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(bytes)))) {
                ServerLevel l = s.overworld();
                BlockPos p = new BlockPos((cx << 4) + 8, l.getMinY() + 40, (cz << 4) + 8);
                String was = l.getChunk(cx, cz, ChunkStatus.FULL, true).getBlockState(p).toString();
                l.getChunk(cx, cz, ChunkStatus.FULL, true).setBlockState(p, Blocks.EMERALD_BLOCK.defaultBlockState(), 0);
                read(l, cx, cz, R, bare, bad, o);
                return "an emerald block at " + p.toShortString() + " in place of " + was;
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });
        Files.write(Path.of("ordinary_" + name + ".blocks.gz"), bytes.toByteArray());
        Files.write(Path.of("ordinary_" + name + ".txt"), bad.entrySet().stream().map(e -> e.getKey() + " " + String.join(" ", java.util.Arrays.stream(e.getValue()).mapToObj(Long::toHexString).toList())).toList());
        Files.writeString(Path.of("ordinary_" + name + ".info"), "place 1: " + how + ", planted blocks 1; " + said + "\n");
        Proof.say("world " + name + ", place 1: " + said);
    }

    private static void add(Path f, String line) throws IOException {
        Files.writeString(f, line + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
    }

    /** A server far behind its time runs no tasks between two ticks, and the test's window waits for one when it closes the world: both would stand for ever. */
    private static void caughtUp(net.minecraft.server.MinecraftServer s) {
        try {
            var f = net.minecraft.server.MinecraftServer.class.getDeclaredField("nextTickTimeNanos");
            f.setAccessible(true);
            f.setLong(s, net.minecraft.util.Util.getNanos() + 50_000_000);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path kept;

    /** Two places in the mod's own land, 9 x 9 chunks each: one with a river and hills, one with a coast and hills. Looked for once (by the older jar) and written down, so that both jars make the same. */
    private static int[][] places(TestSingleplayerContext sp) throws IOException {
        Path f = Path.of("places.txt");
        if (Files.exists(f)) return Files.readAllLines(f).stream().map(l -> new int[]{Integer.parseInt(l.split(" ")[0]), Integer.parseInt(l.split(" ")[1])}).toArray(int[][]::new);
        BlockPos spawn = sp.getServer().computeOnServer(s -> s.overworld().getRespawnData().pos());
        var land = com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.getInstance();
        String[] line = new String[2];
        double[] best = {-1, -1};
        long t = System.nanoTime();
        int looked = 0;
        search:
        for (int r = 1; r <= 6; r++) for (int i = -r; i <= r; i++) for (int side = 0; side < 4; side++) {
            if (i == r) continue; // the corner belongs to the next side
            int gx = side == 0 ? i : side == 1 ? r : side == 2 ? -i : -r, gz = side == 0 ? -r : side == 1 ? i : side == 2 ? r : -i;
            int bx = (spawn.getX() + gx * 1_024) >> 8 << 8, bz = (spawn.getZ() + gz * 1_024) >> 8 << 8;
            var d = land.fetchHeightmap(bz, bx, bz + 256, bx + 256);
            int river = 0, sea = 0, lo = 9_999, hi = -9_999;
            for (int z = 56; z < 200; z++) for (int x = 56; x < 200; x++) {
                int h = d.heightmap[z][x];
                if (h <= 0) sea++;
                else if (d.water != null && d.water[z][x] != Short.MIN_VALUE) river++;
                lo = Math.min(lo, h);
                hi = Math.max(hi, h);
            }
            looked++;
            double coast = Math.min(sea, 144 * 144 - sea) / (144.0 * 144), relief = Math.min(1, (hi - lo) / 60.0);
            double[] now = {Math.min(1, river / 300.0) * relief, Math.min(1, coast / 0.2) * relief};
            for (int k = 0; k < 2; k++) if (now[k] > best[k]) {
                best[k] = now[k];
                line[k] = (bx + 128) + " " + (bz + 128) + " : " + (k == 0 ? "river" : "coast") + " and hills; of 144 x 144 columns " + river + " with river water, " + sea + " at or under the sea's level, heights " + lo + " to " + hi + " m";
            }
            if (best[0] >= 1 && best[1] >= 1 || System.nanoTime() - t > 600_000_000_000L) break search;
        }
        Files.write(f, java.util.List.of(line));
        Proof.say(String.format("places looked for in %d tiles, %.0f s: %s; %s", looked, (System.nanoTime() - t) / 1e9, line[0], line[1]));
        return places(sp);
    }

    /**
     * Writes a place to the disk and drops it. While time stands still the game itself drops nothing that nobody needs any more: two places of a world 2,816 blocks
     * high filled the whole memory, and closing the world did not come to an end. Twenty chunks a go, then the disk catches up. Counted are the chunks of the place and
     * its rim only: the land around the player comes and goes by itself.
     */
    private static String drop(ServerLevel l, int cx, int cz, int r) {
        var chunks = l.getChunkSource();
        int most = held(chunks.chunkMap, cx, cz, r), others = chunks.getLoadedChunksCount() - most, left = most, low = most;
        long t = System.nanoTime(), moved = t;
        while (left > 0 && System.nanoTime() - moved < 60_000_000_000L && System.nanoTime() - t < 400_000_000_000L) {
            int[] n = {20};
            chunks.tick(() -> n[0]-- > 0, false);
            while (chunks.pollTask()) ;
            chunks.chunkMap.synchronize(false).join();
            left = held(chunks.chunkMap, cx, cz, r);
            if (left < low) {
                low = left;
                moved = System.nanoTime();
            }
        }
        l.save(null, true, false);
        System.gc();
        Runtime m = Runtime.getRuntime();
        return String.format("of the place's %d chunks %d are still held after %.0f s%s; elsewhere %d, now %d; memory taken %d of %d MB", most, left, (System.nanoTime() - t) / 1e9,
                left > 0 ? " NOT DROPPED" : "", others, chunks.getLoadedChunksCount() - left, m.totalMemory() - m.freeMemory() >> 20, m.maxMemory() >> 20);
    }

    /** Chunks of a place and of the rim that finished chunks need around them, that are loaded or wait to be written. */
    private static int held(net.minecraft.server.level.ChunkMap m, int cx, int cz, int r) {
        int n = 0, w = r + net.minecraft.server.level.ChunkLevel.RADIUS_AROUND_FULL_CHUNK;
        try {
            for (String name : new String[]{"updatingChunkMap", "pendingUnloads"}) {
                var f = net.minecraft.server.level.ChunkMap.class.getDeclaredField(name);
                f.setAccessible(true);
                for (long k : ((it.unimi.dsi.fastutil.longs.Long2ObjectMap<?>) f.get(m)).keySet().toLongArray()) {
                    var p = net.minecraft.world.level.ChunkPos.unpack(k);
                    if (Math.abs(p.x() - cx) <= w && Math.abs(p.z() - cz) <= w) n++;
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return n;
    }

    private static String make(ServerLevel l, int cx, int cz, int r, boolean fault, Map<String, long[]> all, DataOutputStream o) throws IOException {
        long t = System.nanoTime();
        int early = 0, own = r + 1;
        Map<String, long[]> bare = new TreeMap<>();
        for (int x = cx - own; x <= cx + own; x++) for (int z = cz - own; z <= cz + own; z++) {
            ChunkAccess c = l.getChunk(x, z, ChunkStatus.CARVERS, true);
            if (c.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) early++;
            if (Math.abs(x - cx) <= r && Math.abs(z - cz) <= r) bare.put(x + " " + z, land(c));
        }
        for (int x = cx - own; x <= cx + own; x++) for (int z = cz - own; z <= cz + own; z++) {
            if (l.getChunk(x, z, ChunkStatus.CARVERS, true).getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) early++;
            ChunkAccess c = l.getChunk(x, z, ChunkStatus.FEATURES, true);
            if (fault && x == cx && z == cz) c.setBlockState(new BlockPos((x << 4) + 8, l.getMinY() + 40, (z << 4) + 8), Blocks.EMERALD_BLOCK.defaultBlockState(), 0);
        }
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) l.getChunk(x, z, ChunkStatus.FULL, true);
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) {
            var done = l.getChunkSource().getLightEngine().waitForPendingTasks(x, z);
            while (!done.isDone()) if (!l.getChunkSource().pollTask()) java.util.concurrent.locks.LockSupport.parkNanos(100_000); // this also sets the light going
        }
        boolean dark = l.getChunkSource().getLightEngine().hasLightWork();
        read(l, cx, cz, r, bare, all, o);
        return String.format("%d x %d chunks at %d %d in %.0f s; decorated by somebody else before their turn: %d; the light %s", 2 * r + 1, 2 * r + 1, cx, cz, (System.nanoTime() - t) / 1e9, early, dark ? "IS NOT FINISHED" : "is finished");
    }

    /** Every block, biome and light value of a finished place. */
    private static void read(ServerLevel l, int cx, int cz, int r, Map<String, long[]> bare, Map<String, long[]> all, DataOutputStream o) throws IOException {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) {
            ChunkAccess c = l.getChunk(x, z, ChunkStatus.FULL, true);
            long[] h = land(c), b = bare.get(x + " " + z);
            long sky = 0, block = 0;
            int n = l.getHeight() * 256;
            o.writeUTF(x + " " + z);
            o.writeInt(l.getMinY());
            o.writeInt(n);
            for (int i = 0; i < n; i++) {
                p.set((x << 4) + (i & 15), l.getMinY() + (i >> 8), (z << 4) + (i >> 4 & 15));
                o.writeShort(Block.getId(c.getBlockState(p)));
                sky = sky * 1_000_003 + l.getBrightness(LightLayer.SKY, p) + 1;
                block = block * 1_000_003 + l.getBrightness(LightLayer.BLOCK, p) + 1;
            }
            all.put(x + " " + z, new long[]{h[0], h[1], sky, block, b[0], b[1]});
        }
    }

    /** Blocks and biomes of one chunk, in whatever state it is. */
    private static long[] land(ChunkAccess c) {
        long[] h = new long[2];
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int y = c.getMinY(); y <= c.getMaxY(); y++) for (int k = 0; k < 256; k++) {
            p.set(c.getPos().getMinBlockX() + (k & 15), y, c.getPos().getMinBlockZ() + (k >> 4));
            h[0] = h[0] * 1_000_003 + Block.getId(c.getBlockState(p)) + 1;
            if ((k & 51) == 0 && (y & 3) == 0)
                h[1] = h[1] * 1_000_003 + c.getNoiseBiome(p.getX() >> 2, y >> 2, p.getZ() >> 2).unwrapKey().map(b -> b.identifier().hashCode()).orElse(0);
        }
        return h;
    }
}
