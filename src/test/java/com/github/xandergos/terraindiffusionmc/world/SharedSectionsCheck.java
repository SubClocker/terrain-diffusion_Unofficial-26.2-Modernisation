package com.github.xandergos.terraindiffusionmc.world;

import com.mojang.serialization.Lifecycle;
import io.netty.buffer.Unpooled;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.Strategy;

/**
 * Nobody can write into the contents that many chunk sections share ({@link SharedContents}). Every way to change a
 * container is gone through; after each one a second container that shared with the first, and a new one, must hold what
 * they held. Then random changes to many containers at once, from several threads, against plain arrays; two threads in
 * one container, where the game's own error must come; and what empty sections weigh.
 *
 * <p>One case is better than in the game by itself: there a container of one value that is sent another one over the network
 * changes the copies made of it before.
 *
 * <p>The mod's changes to the game's classes must be in force, so it runs inside the loader before the game starts, not
 * by itself: call {@link #run} from a preLaunch entry point of a test mod. No window, server or world is made.
 */
public final class SharedSectionsCheck {
    private static BlockState AIR, STONE, DIRT;   // (set once the game's registries are filled)
    private static int faults;
    private static PalettedContainerFactory kinds;
    private static Holder<Biome> plains, desert, river;
    private static Field data;

    private SharedSectionsCheck() {
    }

    /** One way to change a container: does it, and does the same to the plain array that says what must come out. */
    private interface Way<T> {
        PalettedContainer<T> change(PalettedContainer<T> c, Object[] plain) throws Exception;
    }

    /** Returns the number of faults. {@code shares}: whether equal containers must hold the same contents. */
    public static int run(boolean shares) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        AIR = Blocks.AIR.defaultBlockState();
        STONE = Blocks.STONE.defaultBlockState();
        DIRT = Blocks.DIRT.defaultBlockState();
        MappedRegistry<Biome> biomes = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
        plains = biome(biomes, "plains");
        desert = biome(biomes, "desert");
        river = biome(biomes, "river");
        for (int i = 0; i < 20; i++) biome(biomes, "more" + i);
        biomes.freeze();
        kinds = new PalettedContainerFactory(Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY), AIR,
                PalettedContainer.codecRW(BlockState.CODEC, Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY), AIR),
                Strategy.createForBiomes(biomes.asHolderIdMap()), plains,
                PalettedContainer.codecRO(biomes.holderByNameCodec(), Strategy.createForBiomes(biomes.asHolderIdMap()), plains));
        data = PalettedContainer.class.getDeclaredField("data");
        data.setAccessible(true);

        ways("blocks", kinds.blockStatesStrategy(), 16, AIR, STONE, DIRT, shares);
        ways("biomes", kinds.biomeStrategy(), 4, plains, desert, river, shares);
        sections();
        if (shares) same();
        random();
        twoThreads();
        weight();
        System.out.println(faults == 0 ? "SharedSectionsCheck PASS" : "SharedSectionsCheck FAIL, " + faults + " faults");
        return faults;
    }

    private static Holder<Biome> biome(MappedRegistry<Biome> in, String name) {
        return in.register(ResourceKey.create(Registries.BIOME, Identifier.withDefaultNamespace(name)), new Biome.BiomeBuilder().hasPrecipitation(true)
                .temperature(0.5f).downfall(0.5f).specialEffects(new BiomeSpecialEffects.Builder().waterColor(1).build())
                .mobSpawnSettings(MobSpawnSettings.EMPTY).generationSettings(BiomeGenerationSettings.EMPTY).build(), RegistrationInfo.BUILT_IN);
    }

    // ------------------------------------------------------------------ every way in

    private static <T> void ways(String what, Strategy<T> kind, int n, T a, T b, T c, boolean shares) throws Exception {
        Map<String, Way<T>> w = new java.util.LinkedHashMap<>();
        w.put("set another value", (p, q) -> { p.set(1, 2, 3, b); q[at(n, 1, 2, 3)] = b; return p; });
        w.put("set the value that is there", (p, q) -> { p.set(1, 2, 3, a); return p; });
        w.put("getAndSet", (p, q) -> { p.getAndSet(0, 0, 0, b); q[0] = b; return p; });
        w.put("getAndSetUnchecked", (p, q) -> { p.getAndSetUnchecked(3, 3, 3, b); q[at(n, 3, 3, 3)] = b; return p; });
        w.put("change every place, one after the other", (p, q) -> { for (int i = 0; i < q.length; i++) { p.set(i % n, i / n / n, i / n % n, i % 2 == 0 ? b : c); q[i] = i % 2 == 0 ? b : c; } return p; });
        w.put("there and back again", (p, q) -> { p.set(0, 0, 0, b); p.set(0, 0, 0, a); return p; });
        w.put("onResize called from outside", (p, q) -> { p.onResize(1, b); return p; });
        w.put("network: one other value", (p, q) -> { p.read(sent(full(kind, b))); Arrays.fill(q, b); return p; });
        w.put("network: the same value", (p, q) -> { p.read(sent(full(kind, a))); return p; });
        w.put("network: several values", (p, q) -> { PalettedContainer<T> m = full(kind, a); m.set(2, 2, 2, c); p.read(sent(m)); q[at(n, 2, 2, 2)] = c; return p; });
        w.put("network: several values, then one", (p, q) -> { PalettedContainer<T> m = full(kind, a); m.set(2, 2, 2, c); p.read(sent(m)); p.read(sent(full(kind, c))); Arrays.fill(q, c); return p; });
        w.put("network: one after the other", (p, q) -> { for (T v : List.of(b, c, a, c)) p.read(sent(full(kind, v))); Arrays.fill(q, c); return p; });
        w.put("network: one value, then set", (p, q) -> { p.read(sent(full(kind, b))); p.set(1, 1, 1, c); Arrays.fill(q, b); q[at(n, 1, 1, 1)] = c; return p; });
        w.put("network: breaks off", (p, q) -> {
            FriendlyByteBuf all = sent(full(kind, b)), cut = new FriendlyByteBuf(all.copy(0, 1));
            try { p.read(cut); fault("a cut message was read without an error"); } catch (IndexOutOfBoundsException e) { /* as in the game */ }
            return p;
        });
        w.put("network: an unknown value", (p, q) -> {
            FriendlyByteBuf bad = new FriendlyByteBuf(Unpooled.buffer());
            bad.writeByte(0); bad.writeVarInt(99_999_999);
            try { p.read(bad); fault("an unknown value was read without an error"); } catch (RuntimeException e) { /* as in the game */ }
            return p;
        });
        w.put("disk: read back, then set", (p, q) -> { PalettedContainer<T> r = PalettedContainer.unpack(kind, p.pack(kind)).getOrThrow(); r.set(3, 2, 1, b); q[at(n, 3, 2, 1)] = b; return r; });
        w.put("a copy is changed", (p, q) -> { PalettedContainer<T> r = p.copy(); r.set(3, 2, 1, b); q[at(n, 3, 2, 1)] = b; return r; });
        w.put("changed after it was copied", (p, q) -> { PalettedContainer<T> r = p.copy(); p.set(3, 2, 1, b); return r; });
        w.put("network, after it was copied", (p, q) -> { PalettedContainer<T> r = p.copy(); p.read(sent(full(kind, b))); return r; });
        w.put("a new one of its kind is changed", (p, q) -> { PalettedContainer<T> r = p.recreate(); r.set(3, 2, 1, b); q[at(n, 3, 2, 1)] = b; return r; });
        w.put("written, counted and searched only", (p, q) -> { sent(p); p.pack(kind); p.count((v, k) -> { }); p.getAll(v -> { }); p.maybeHas(v -> false); p.forEachInPalette(v -> { }); p.getSerializedSize(); return p; });
        PalettedContainer<T> old = full(kind, a), oldB = full(kind, b), oldC = full(kind, c);
        for (var e : w.entrySet()) {
            PalettedContainer<T> p = full(kind, a), beside = full(kind, a);
            Object[] q = new Object[n * n * n];
            Arrays.fill(q, a);
            PalettedContainer<T> r = e.getValue().change(p, q);
            boolean good = holds(r, n, q) & holds(beside, n, fill(n, a)) & holds(full(kind, a), n, fill(n, a)) & holds(old, n, fill(n, a))
                    & holds(oldB, n, fill(n, b)) & holds(oldC, n, fill(n, c)) & holds(full(kind, b), n, fill(n, b)) & holds(full(kind, c), n, fill(n, c));
            // (the game's containers share the palette with their copies, so this one change comes through in the game itself)
            boolean known = !shares && e.getKey().equals("network, after it was copied");
            System.out.println("  " + what + ", " + e.getKey() + ": " + (good ? "good" : known ? "changes the copy, as the game does by itself" : "FAULT"));
            if (!good && !known) faults++;
        }
    }

    /** The same through whole sections: set, network, copy, biomes from the generator. */
    private static void sections() throws Exception {
        LevelChunkSection one = new LevelChunkSection(kinds), beside = new LevelChunkSection(kinds), sent = new LevelChunkSection(kinds);
        one.setBlockState(4, 5, 6, STONE);
        one.setBlockState(4, 5, 7, DIRT, false);
        one.fillBiomesFromNoise((x, y, z, s) -> (x + y + z) % 2 == 0 ? desert : river, null, 0, 0, 0);
        FriendlyByteBuf b = new FriendlyByteBuf(Unpooled.buffer());
        one.write(b);
        sent.read(b);
        LevelChunkSection copy = beside.copy();
        copy.setBlockState(1, 1, 1, STONE);
        copy.recalcBlockCounts();
        FriendlyByteBuf bio = new FriendlyByteBuf(Unpooled.buffer());
        one.getBiomes().write(bio);
        LevelChunkSection third = new LevelChunkSection(kinds);
        third.readBiomes(bio);
        boolean good = one.getBlockState(4, 5, 6) == STONE && one.getBlockState(4, 5, 7) == DIRT && one.getBlockState(0, 0, 0) == AIR && !one.hasOnlyAir()
                && sent.getBlockState(4, 5, 6) == STONE && sent.getNoiseBiome(0, 0, 0) == desert && sent.getNoiseBiome(1, 0, 0) == river && third.getNoiseBiome(1, 0, 0) == river
                && copy.getBlockState(1, 1, 1) == STONE && beside.hasOnlyAir() && holds(beside.getStates(), 16, fill(16, AIR));
        for (int i = 0; i < 64; i++) good &= beside.getNoiseBiome(i & 3, i >> 2 & 3, i >> 4) == plains;
        LevelChunkSection fresh = new LevelChunkSection(kinds);
        good &= fresh.hasOnlyAir() && holds(fresh.getStates(), 16, fill(16, AIR)) && fresh.getNoiseBiome(2, 2, 2) == plains;
        System.out.println("  whole sections: " + (good ? "good" : "FAULT"));
        if (!good) faults++;
    }

    /** That the ways above really were tried on shared contents. */
    private static void same() throws Exception {
        Strategy<BlockState> k = kinds.blockStatesStrategy();
        PalettedContainer<BlockState> a = full(k, AIR), net = full(k, STONE);
        net.read(sent(full(k, AIR)));
        boolean good = data.get(a) == data.get(full(k, AIR)) && data.get(a) == data.get(a.copy()) && data.get(a) == data.get(PalettedContainer.unpack(k, a.pack(k)).getOrThrow())
                && data.get(a) == data.get(net) && data.get(a) != data.get(full(k, STONE)) && data.get(kinds.createForBiomes()) == data.get(kinds.createForBiomes());
        System.out.println("  equal containers hold the same contents, made, copied, loaded or sent: " + (good ? "good" : "FAULT"));
        if (!good) faults++;
        // and the last guard: writing into the palette itself ends in an error, whoever does it
        var palette = data.get(a).getClass().getDeclaredMethod("palette");
        palette.setAccessible(true);
        FriendlyByteBuf b = new FriendlyByteBuf(Unpooled.buffer());
        b.writeVarInt(Block.BLOCK_STATE_REGISTRY.getId(STONE));
        boolean stopped = false;
        try {
            ((net.minecraft.world.level.chunk.Palette<BlockState>) palette.invoke(data.get(a))).read(b, Block.BLOCK_STATE_REGISTRY);
        } catch (IllegalStateException e) {
            stopped = true;
        }
        stopped &= holds(a, 16, fill(16, AIR));
        System.out.println("  writing into the shared palette itself is stopped: " + (stopped ? "good" : "FAULT"));
        if (!stopped) faults++;
    }

    // ------------------------------------------------------------------ at random, from several threads

    private static void random() throws Exception {
        Strategy<BlockState> k = kinds.blockStatesStrategy();
        int threads = 4, each = 24, steps = 60_000;
        BlockState[] v = new BlockState[40];
        for (int i = 0; i < v.length; i++) v[i] = i < 3 ? new BlockState[]{AIR, STONE, DIRT}[i] : Block.BLOCK_STATE_REGISTRY.byId(i * 97);
        AtomicReference<String> bad = new AtomicReference<>();
        List<Thread> all = new ArrayList<>();
        CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < threads; t++) {
            int seed = t;
            Thread h = new Thread(() -> {
                try {
                    Random r = new Random(4711 + seed);
                    List<PalettedContainer<BlockState>> cs = new ArrayList<>();
                    Object[][] q = new Object[each][];
                    for (int i = 0; i < each; i++) { cs.add(full(k, v[i % 3])); q[i] = fill(16, v[i % 3]); }
                    go.await();
                    for (int s = 0; s < steps; s++) {
                        int i = r.nextInt(each), at = r.nextInt(4096), u = r.nextInt(400);
                        PalettedContainer<BlockState> c = cs.get(i);
                        if (u < 6) { BlockState w = v[r.nextInt(3)]; cs.set(i, full(k, w)); q[i] = fill(16, w); }
                        else if (u < 12) { int j = r.nextInt(each); cs.set(i, cs.get(j).copy()); q[i] = q[j].clone(); }
                        else if (u < 18) { int j = r.nextInt(each); c.read(sent(cs.get(j))); q[i] = q[j].clone(); }
                        else if (u < 22) cs.set(i, PalettedContainer.unpack(k, c.pack(k)).getOrThrow());
                        else if (u < 26) { cs.set(i, c.recreate()); q[i] = fill(16, firstOf(c)); }
                        else { BlockState w = v[r.nextInt(u < 200 ? 3 : v.length)]; if (c.getAndSet(at & 15, at >> 8, at >> 4 & 15, w) != q[i][at]) bad.set("getAndSet gave another block"); q[i][at] = w; }
                        if (s % 500 == 0) for (int j = 0; j < each; j++) if (!holds(cs.get(j), 16, q[j])) bad.set("thread " + seed + ", container " + j + " after step " + s);
                    }
                    for (int j = 0; j < each; j++) if (!holds(cs.get(j), 16, q[j])) bad.set("thread " + seed + ", container " + j + " at the end");
                } catch (Throwable e) {
                    e.printStackTrace(System.out);
                    bad.set(e.toString());
                }
            });
            all.add(h);
            h.start();
        }
        go.countDown();
        for (Thread h : all) h.join();
        System.out.println("  " + threads * steps + " random changes by " + threads + " threads: " + (bad.get() == null ? "good" : "FAULT, " + bad.get()));
        if (bad.get() != null) faults++;
        PalettedContainer<BlockState> air = full(k, AIR);
        if (!holds(air, 16, fill(16, AIR))) fault("a new container of air is not all air afterwards");
    }

    /** What {@code recreate} fills the new container with: the first value of the palette. */
    private static BlockState firstOf(PalettedContainer<BlockState> c) {
        BlockState[] f = {null};
        c.forEachInPalette(s -> { if (f[0] == null) f[0] = s; });
        return f[0];
    }

    /** Two threads in one container on purpose: the game's own error comes, as without the mod (not with Lithium, which takes the guard out). */
    private static void twoThreads() throws Exception {
        PalettedContainer<BlockState> c = full(kinds.blockStatesStrategy(), AIR);
        AtomicInteger errors = new AtomicInteger();
        CountDownLatch in = new CountDownLatch(1);
        c.acquire();
        Thread h = new Thread(() -> {
            in.countDown();
            try { c.set(0, 0, 0, STONE); } catch (RuntimeException e) { errors.incrementAndGet(); }
        });
        h.start();
        in.await();
        h.join(300);
        try { c.release(); } catch (RuntimeException e) { errors.incrementAndGet(); }
        h.join();
        System.out.println("  two threads in one container: " + (errors.get() > 0 ? "the game's error came" : "no error"));
    }

    // ------------------------------------------------------------------ what it saves

    private static void weight() {
        int n = 100_000;
        LevelChunkSection[] keep = new LevelChunkSection[n];
        for (int i = 0; i < 20_000; i++) keep[i] = new LevelChunkSection(kinds);
        Arrays.fill(keep, null);
        long m0 = used(), t0 = System.nanoTime();
        for (int i = 0; i < n; i++) keep[i] = new LevelChunkSection(kinds);
        long t = System.nanoTime() - t0, m = used() - m0;
        System.out.printf("  an empty section: %d bytes, made in %d ns%n", Math.round(m / (double) n), t / n);
        if (keep[n - 1] == null) throw new IllegalStateException();
    }

    private static long used() {
        for (int i = 0; i < 3; i++) System.gc();
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }

    // ------------------------------------------------------------------ helpers

    private static void fault(String s) {
        faults++;
        System.out.println("  FAULT: " + s);
    }

    private static int at(int n, int x, int y, int z) {
        return (y * n + z) * n + x;
    }

    private static Object[] fill(int n, Object v) {
        Object[] q = new Object[n * n * n];
        Arrays.fill(q, v);
        return q;
    }

    private static <T> PalettedContainer<T> full(Strategy<T> kind, T v) {
        return new PalettedContainer<>(v, kind);
    }

    private static <T> boolean holds(PalettedContainer<T> c, int n, Object[] q) {
        for (int y = 0; y < n; y++) for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) if (c.get(x, y, z) != q[at(n, x, y, z)]) return false;
        return true;
    }

    private static <T> FriendlyByteBuf sent(PalettedContainer<T> c) {
        FriendlyByteBuf b = new FriendlyByteBuf(Unpooled.buffer());
        c.write(b);
        return b;
    }
}
