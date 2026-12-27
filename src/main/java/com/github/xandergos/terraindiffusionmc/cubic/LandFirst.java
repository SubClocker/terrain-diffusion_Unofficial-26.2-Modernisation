package com.github.xandergos.terraindiffusionmc.cubic;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import net.minecraft.world.level.ChunkPos;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * A column of a metre world is not begun before the ground it asks for is made. Cliffs measure the slope two blocks to each side, so a column
 * at a tile's edge asks for the next tile too, and a tile takes a second or more: with the game's few workers all waiting inside such columns,
 * nothing else would go on. Here a thread that takes nothing from the game waits instead.
 *
 * <p>It changes when a column is begun, never what is in it: a column that needs more than was foreseen still waits by itself.
 */
public final class LandFirst {
    /** How far (blocks) around a column every one asks for heights, and how far those with cliffs do. */
    private static final int SLOPE = 3, CLIFF = 40;
    /** (steeper than this over four blocks, in blocks squared, there may be a cliff: 0.6 a block, as cliffs begin) */
    private static final float STEEP = 0.6f * 0.6f * 16;
    private static final Executor WAITING = task -> Thread.ofVirtual().name("td-waits-for-land").start(task);

    private LandFirst() {
    }

    /** Begins {@code step} when the ground of the column's own biomes is there. */
    public static <T> CompletableFuture<T> biomes(ChunkPos at, Supplier<CompletableFuture<T>> step) {
        return then(at, 0, step);
    }

    /** Begins {@code step} when all ground is there that the column's blocks are made from. */
    public static <T> CompletableFuture<T> blocks(ChunkPos at, Supplier<CompletableFuture<T>> step) {
        return then(at, SLOPE, step);
    }

    private static <T> CompletableFuture<T> then(ChunkPos at, int reach, Supplier<CompletableFuture<T>> step) {
        if (ready(at, reach) && (reach == 0 || !steep(at) || ready(at, CLIFF))) return step.get();
        return CompletableFuture.runAsync(() -> {
            bring(at, reach);
            if (reach > 0 && steep(at)) bring(at, CLIFF);
        }, WAITING).handle((done, failed) -> null).thenCompose(v -> step.get()); // (ground that could not be made: the column meets the fault itself, as ever)
    }

    private static boolean ready(ChunkPos at, int reach) {
        return LocalTerrainProvider.atHand(at.getMinBlockX() - reach, at.getMinBlockZ() - reach, at.getMaxBlockX() + reach, at.getMaxBlockZ() + reach);
    }

    private static void bring(ChunkPos at, int reach) {
        LocalTerrainProvider p = LocalTerrainProvider.getInstance();
        int size = TerrainDiffusionConfig.tileSize(), shift = Integer.numberOfTrailingZeros(size);
        for (int z = at.getMinBlockZ() - reach >> shift; z <= at.getMaxBlockZ() + reach >> shift; z++)
            for (int x = at.getMinBlockX() - reach >> shift; x <= at.getMaxBlockX() + reach >> shift; x++)
                p.fetchHeightmap(z << shift, x << shift, (z << shift) + size, (x << shift) + size);
    }

    /** Whether one of the column's places is as steep as cliffs are, measured as they do. */
    private static boolean steep(ChunkPos at) {
        for (int z = at.getMinBlockZ(); z <= at.getMaxBlockZ(); z++) {
            for (int x = at.getMinBlockX(); x <= at.getMaxBlockX(); x++) {
                float a = height(x + 2, z) - height(x - 2, z), b = height(x, z + 2) - height(x, z - 2);
                if (a * a + b * b > STEEP) return true;
            }
        }
        return false;
    }

    private static float height(int x, int z) {
        HeightmapData d = LocalTerrainProvider.peekTile(x, z);
        int in = TerrainDiffusionConfig.tileSize() - 1;
        return d == null ? 0 : d.heightmap[z & in][x & in];
    }
}
