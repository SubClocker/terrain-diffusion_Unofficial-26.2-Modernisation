package com.github.xandergos.terraindiffusionmc.client.surf;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * The ground under and beside the water around the player, one height per block, from the client's own chunks: a few chunks
 * a tick, the nearest first, looked at again now and then for what has been built. Client thread.
 */
final class Bathymetry {
    /** Blocks under and over the water's surface that are told apart; deeper is all the same to the waves. */
    static final int DOWN = 12, UP = 3;
    private static final int KEEP = 1200, NEAR_KEEP = 200;

    private static final class Column {
        final float[] ground = new float[256];
        final byte[] bed = new byte[256];
        final byte[] rough = new byte[256];
        long seen;
    }

    private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
    private int waterY = Integer.MIN_VALUE;
    /** Counts the changes. */
    int version;
    /** Whether something loaded near the player has not been looked at yet. */
    boolean missing;

    void clear() {
        columns.clear();
        version++;
    }

    /**
     * Looks at up to {@code budget} chunks within {@code r} chunks of the chunk (cx, cz).
     *
     * @param y block y of the topmost water blocks
     */
    void scan(ClientLevel level, int cx, int cz, int r, int y, long tick, int budget) {
        if (y != waterY) {
            columns.clear();
            waterY = y;
            version++;
        }
        missing = false;
        for (int ring = 0; ring <= r; ring++) {
            for (int dz = -ring; dz <= ring; dz++) {
                for (int dx = -ring; dx <= ring; dx += Math.abs(dz) == ring ? 1 : Math.max(1, 2 * ring)) {
                    long key = ChunkPos.pack(cx + dx, cz + dz);
                    Column c = columns.get(key);
                    if (c != null && tick - c.seen < (ring <= 2 ? NEAR_KEEP : KEEP)) continue;
                    LevelChunk chunk = level.getChunkSource().getChunkNow(cx + dx, cz + dz);
                    if (chunk == null) continue;
                    if (budget-- <= 0) {
                        if (c == null) missing = true;
                        return;
                    }
                    look(level, chunk, key, c, tick);
                }
            }
        }
        if (columns.size() > 2048) {
            columns.keySet().removeIf((long k) -> Math.abs(ChunkPos.getX(k) - cx) > r + 6 || Math.abs(ChunkPos.getZ(k) - cz) > r + 6);
        }
    }

    private void look(ClientLevel level, LevelChunk chunk, long key, Column c, long tick) {
        boolean fresh = c == null;
        if (fresh) {
            c = new Column();
            columns.put(key, c);
        }
        c.seen = tick;
        LevelChunkSection[] sections = chunk.getSections();
        int bottom = level.getMinY(), top = Math.min(waterY + UP, bottom + sections.length * 16 - 1), low = Math.max(waterY - DOWN, bottom);
        float still = waterY + SurfManager.SURFACE;
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        boolean changed = fresh;
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                float g = -DOWN;
                byte bed = 0, rough = 0;
                boolean water = false, plants = false;
                for (int yy = top; yy >= low; yy--) {
                    LevelChunkSection s = sections[(yy - bottom) >> 4];
                    if (s.hasOnlyAir()) {
                        plants = false;
                        yy = ((yy - bottom) & ~15) + bottom;
                        continue;
                    }
                    BlockState b = s.getBlockState(x, yy & 15, z);
                    if (yy == waterY && !b.getFluidState().isEmpty()) water = true;
                    if (b.isAir() || !b.blocksMotion() || b.is(BlockTags.LEAVES)) {
                        plants = b.getBlock() instanceof VegetationBlock || b.getBlock() instanceof SugarCaneBlock;
                        continue;
                    }
                    g = yy + 1 - still;
                    bed = SurfMesh.bed(b.getMapColor(level, at.set(chunk.getPos().getBlockX(x), yy, chunk.getPos().getBlockZ(z))).col);
                    rough = plants ? SurfField.PLANTS : b.is(Blocks.GRASS_BLOCK) ? SurfField.GRASS : 0;
                    break;
                }
                // a dry hole or a hull below the water's level is not the sea
                if (!water && g < 0) g = 0.1f;
                int k = z * 16 + x;
                if (c.ground[k] != g || c.bed[k] != bed || c.rough[k] != rough) {
                    c.ground[k] = g;
                    c.bed[k] = bed;
                    c.rough[k] = rough;
                    changed = true;
                }
            }
        }
        if (changed) version++;
    }

    /** The window of {@link SurfField#N} blocks from (ox, oz); NaN where nothing is loaded. bed, rough: get the ground's colours and what grows on it. */
    float[] window(int ox, int oz, byte[] bed, byte[] rough) {
        int n = SurfField.N;
        float[] out = new float[n * n];
        for (int bz = oz >> 4; bz <= oz + n - 1 >> 4; bz++) {
            for (int bx = ox >> 4; bx <= ox + n - 1 >> 4; bx++) {
                Column c = columns.get(ChunkPos.pack(bx, bz));
                for (int z = Math.max(oz, bz << 4); z < Math.min(oz + n, (bz << 4) + 16); z++) {
                    for (int x = Math.max(ox, bx << 4); x < Math.min(ox + n, (bx << 4) + 16); x++) {
                        out[(z - oz) * n + x - ox] = c == null ? Float.NaN : c.ground[(z & 15) * 16 + (x & 15)];
                        if (c == null) continue;
                        bed[(z - oz) * n + x - ox] = c.bed[(z & 15) * 16 + (x & 15)];
                        rough[(z - oz) * n + x - ox] = c.rough[(z & 15) * 16 + (x & 15)];
                    }
                }
            }
        }
        return out;
    }
}
