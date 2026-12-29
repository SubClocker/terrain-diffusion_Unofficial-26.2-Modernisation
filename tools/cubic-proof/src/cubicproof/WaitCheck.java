package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.LandFirst;
import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.TallLand;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import com.github.xandergos.terraindiffusionmc.worldgen.CliffRelief;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Columns at the edges of tiles, made by one worker thread, once as the game begins them and once when their ground is there ({@link LandFirst}):
 * are they the same blocks, and how long does the worker stand still for the terrain? -Dtd.places=x,z;x,z: corners of tiles. The first way
 * has to show it standing still, or the check sees nothing.
 */
final class WaitCheck {
    static void main(String[] a) throws Exception {
        BedCheck.open();
        DensityFunction o = DensityFunctions.zero(), land = new TerrainDiffusionDensityFunction();
        var settings = new NoiseGeneratorSettings(NoiseSettings.create(WidePos.MIN_Y, WidePos.HEIGHT, 1, 2), Blocks.STONE.defaultBlockState(), Blocks.WATER.defaultBlockState(),
                new NoiseRouter(o, o, o, o, o, o, o, o, o, o, land, land, o, o, o), null, List.of(), 0, false, false, false, false);
        var m = NoiseBasedChunkGenerator.class.getDeclaredMethod("createFluidPicker", NoiseGeneratorSettings.class);
        m.setAccessible(true);
        Aquifer.FluidPicker fluids = (Aquifer.FluidPicker) m.invoke(null, settings);
        List<ChunkPos> at = new ArrayList<>();
        for (String p : System.getProperty("td.places").split(";")) {
            int x = Integer.parseInt(p.split(",")[0]) >> 8 << 4, z = Integer.parseInt(p.split(",")[1]) >> 8 << 4;
            for (int k = 0; k < 16; k++) at.add(new ChunkPos(x + 15, z + k)); // (its east edge)
            for (int k = 0; k < 15; k++) at.add(new ChunkPos(x + k, z + 15)); // (its south edge)
        }
        Thread[] worker = new Thread[1];
        ExecutorService one = Executors.newSingleThreadExecutor(r -> worker[0] = new Thread(r, "td-worker"));
        one.submit(() -> { }).get();
        long[][] sums = new long[2][at.size()];
        long[] still = new long[2];
        int cliffs = 0;
        for (int way = 0; way < 2; way++) {
            LocalTerrainProvider.clearCache();
            long[] stood = new long[1];
            boolean[] on = {true};
            Thread look = new Thread(() -> {
                long last = System.nanoTime();
                while (on[0]) {
                    boolean waits = false;
                    for (StackTraceElement e : worker[0].getStackTrace()) waits |= e.getMethodName().equals("genHeightmap");
                    long now = System.nanoTime();
                    if (waits) stood[0] += now - last;
                    last = now;
                    try {
                        Thread.sleep(2);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });
            look.start();
            long t = System.nanoTime();
            List<CompletableFuture<Long>> all = new ArrayList<>();
            for (ChunkPos c : at) {
                java.util.function.Supplier<CompletableFuture<Long>> step = () -> CompletableFuture.supplyAsync(() -> {
                    ProtoChunk p = new ProtoChunk(c, UpgradeData.EMPTY, GroundCheck.TALL, LightCheck.FACTORY, null);
                    TallLand.fill(p, settings, fluids);
                    return sum(p);
                }, one);
                all.add(way == 0 ? step.get() : LandFirst.blocks(c, step));
            }
            for (int k = 0; k < at.size(); k++) sums[way][k] = all.get(k).get(20, java.util.concurrent.TimeUnit.MINUTES);
            on[0] = false;
            look.join();
            still[way] = stood[0];
            System.out.printf("[wait] %s: %d columns in %.1f s, the worker stood still for the terrain %.2f s%n", way == 0 ? "begun at once" : "begun when their ground is there", at.size(),
                    (System.nanoTime() - t) / 1e9, stood[0] / 1e9);
        }
        one.shutdown();
        int wrong = 0;
        for (int k = 0; k < at.size(); k++) {
            if (sums[0][k] != sums[1][k]) wrong++;
            boolean c = false;
            for (int q = 0; q < 256 && !c; q++) c = CliffRelief.band(at.get(k).getMinBlockX() + (q & 15), at.get(k).getMinBlockZ() + (q >> 4)) != null;
            if (c) cliffs++;
        }
        System.out.printf("[wait] %d columns at tiles' edges, %d of them with cliffs: %d with other blocks%n", at.size(), cliffs, wrong);
        Proof.compared(at.size(), 1, "columns");
        System.out.println("[wait] RESULT " + (wrong == 0 && cliffs > 0 && still[0] > 0 && still[1] < still[0] / 20 ? "pass" : "FAIL"));
    }

    private static long sum(ProtoChunk p) {
        long h = 1;
        for (LevelChunkSection s : p.getSections()) {
            if (s instanceof SharedSection) h = h * 31 + Block.getId(s.getBlockState(0, 0, 0));
            else for (int k = 0; k < 4096; k++) h = h * 31 + Block.getId(s.getBlockState(k & 15, k >> 8, k >> 4 & 15));
        }
        for (var e : p.getHeightmaps()) for (long l : e.getValue().getRawData()) h = h * 31 + l;
        return h;
    }
}
