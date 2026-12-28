package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Chunks of 176 sections handed to the game's own writer of region files as {@code ChunkMap.save} hands them over, with and
 * without {@link ClosingBrake}: how many lie in memory in their stored form at once, that every one of them is in the files
 * afterwards with all that was in it, and that a writer that is held or fails holds nobody up for good.
 */
public final class ClosingBrakeCheck {
    private static final int CHUNKS = 600, SECTIONS = 176, WIDE = 33;
    private static final int DISK = -2;
    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) failed++;
    }

    private static CompoundTag chunk(int n) {
        CompoundTag c = new CompoundTag();
        c.putInt("n", n);
        ListTag sections = new ListTag();
        for (int y = 0; y < SECTIONS; y++) {
            CompoundTag s = new CompoundTag(), blocks = new CompoundTag(), biomes = new CompoundTag(), block = new CompoundTag();
            block.putString("Name", y < 20 + n % 7 ? "minecraft:stone" : "minecraft:air");
            ListTag a = new ListTag(), b = new ListTag();
            a.add(block);
            b.add(StringTag.valueOf("minecraft:plains"));
            blocks.put("palette", a);
            biomes.put("palette", b);
            s.putByte("Y", (byte) (y - 49));
            s.put("block_states", blocks);
            s.put("biomes", biomes);
            sections.add(s);
        }
        c.put("sections", sections);
        return c;
    }

    /** What came of one closing: the most chunks that lay in memory in their stored form, and the seconds the handing over and all of it took. */
    private record Closing(int most, double handed, double all, int right) {
    }

    /**
     * @param held   milliseconds for which the writer does nothing at all after the first 100 chunks; 0 = it is not held
     * @param broken the chunk that cannot be turned into its stored form, or -1; {@link #DISK}: the file of the second region cannot be opened
     */
    private static Closing close(boolean braked, long patience, int held, int broken) throws Exception {
        Path dir = Files.createTempDirectory("closing");
        if (broken == DISK) Files.createDirectory(dir.resolve("r.1.0.mca"));   // where the game wants to open a file
        Constructor<IOWorker> make = IOWorker.class.getDeclaredConstructor(RegionStorageInfo.class, Path.class, boolean.class);
        make.setAccessible(true);
        IOWorker files = make.newInstance(new RegionStorageInfo("check", ResourceKey.create(Registries.DIMENSION, Identifier.withDefaultNamespace("overworld")), "chunk"), dir, false);
        Method submit = IOWorker.class.getDeclaredMethod("submitTask", Supplier.class);
        submit.setAccessible(true);
        ExecutorService packers = Executors.newFixedThreadPool(3);
        AtomicInteger underWay = new AtomicInteger(), inMemory = new AtomicInteger(), most = new AtomicInteger();
        ClosingBrake brake = new ClosingBrake(underWay::get, patience);
        long t0 = System.nanoTime();
        for (int k = 0; k < CHUNKS; k++) {
            int n = k;
            if (held > 0 && n == 100) {
                CountDownLatch free = new CountDownLatch(1);
                CompletableFuture.delayedExecutor(held, java.util.concurrent.TimeUnit.MILLISECONDS).execute(free::countDown);
                submit.invoke(files, (Supplier<Object>) () -> {
                    try {
                        free.await();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    return null;
                });
            }
            if (braked) brake.next();
            underWay.incrementAndGet();
            CompletableFuture<CompoundTag> packed = CompletableFuture.supplyAsync(() -> {
                most.accumulateAndGet(inMemory.incrementAndGet(), Math::max);
                if (n == broken) throw new IllegalStateException("planted fault");
                return chunk(n);
            }, packers);
            CompletableFuture<Void> written = files.store(new ChunkPos(n % WIDE, n / WIDE), packed::join);
            written.whenComplete((v, fault) -> {
                if (fault != null) brake.letGo("a chunk could not be written");
            });
            written.handle((v, fault) -> {
                inMemory.decrementAndGet();
                underWay.decrementAndGet();
                return null;
            });
        }
        double handed = (System.nanoTime() - t0) / 1e9;
        try {
            files.synchronize(true).join();
        } catch (java.util.concurrent.CompletionException e) {   // (the game itself reports it here; what can be written is written until the files are closed)
            if (broken != DISK) throw e;
        }
        double all = (System.nanoTime() - t0) / 1e9;
        files.close();
        packers.shutdown();
        IOWorker again = make.newInstance(new RegionStorageInfo("check", ResourceKey.create(Registries.DIMENSION, Identifier.withDefaultNamespace("overworld")), "chunk"), dir, false);
        int right = 0;
        for (int n = 0; n < CHUNKS; n++) if ((broken != DISK || n % WIDE < 32) && chunk(n).equals(again.loadAsync(new ChunkPos(n % WIDE, n / WIDE)).join().orElse(null))) right++;
        again.close();
        try (var all2 = Files.walk(dir)) {
            all2.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
        return new Closing(most.get(), handed, all, right);
    }

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        close(false, 1, 0, -1);   // (warm)
        Closing before = close(false, 1, 0, -1);
        System.out.println("as the game does it: " + before);
        check(before.right == CHUNKS, "without the brake every chunk is in the files");
        check(before.most > 3 * ClosingBrake.CHUNKS, "without the brake " + before.most + " of " + CHUNKS + " chunks lie in memory in their stored form at once (else this check shows nothing)");

        Closing with = close(true, 20_000_000_000L, 0, -1);
        System.out.println("with the brake: " + with);
        check(with.most <= ClosingBrake.CHUNKS, "with the brake at most " + with.most);
        check(with.right == CHUNKS, "with the brake every chunk is in the files, with all that was in it: " + with.right);
        check(with.all < 3 * before.all + 2, "with the brake it takes " + with.all + " s, without " + before.all + " s");

        Closing held = close(true, 1_500_000_000L, 4000, -1);
        System.out.println("the writer held for 4 s, patience 1.5 s: " + held);
        check(held.handed > 1.4 && held.handed < 3.9, "a writer that is held: the brake lets go after its patience, all chunks are handed over after " + held.handed + " s");
        check(held.right == CHUNKS, "and every chunk is in the files once the writer goes on: " + held.right);

        Closing pause = close(true, 20_000_000_000L, 2500, -1);
        System.out.println("the writer held for 2.5 s, patience 20 s: " + pause);
        check(pause.most <= ClosingBrake.CHUNKS + 1 && pause.right == CHUNKS, "a writer that only pauses: the brake holds (at most " + pause.most + ") and every chunk is in the files");

        Closing broken = close(true, 20_000_000_000L, 0, 200);
        System.out.println("one chunk cannot be packed: " + broken);
        check(broken.right == CHUNKS - 1 && broken.all < 15, "one chunk that cannot be packed: the others are in the files (" + broken.right + "), nobody waits");

        Closing disk = close(true, 20_000_000_000L, 0, DISK);
        int lost = CHUNKS / WIDE;
        System.out.println("a file that cannot be opened: " + disk);
        check(disk.right == CHUNKS - lost && disk.most > ClosingBrake.CHUNKS && disk.all < 15, "a file that cannot be opened: the brake lets go at once (" + disk.most + " in memory), and of the chunks of the other file "
                + disk.right + " of " + (CHUNKS - lost) + " are there");
        System.out.println(failed == 0 ? "ClosingBrakeCheck passed" : "ClosingBrakeCheck: " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
