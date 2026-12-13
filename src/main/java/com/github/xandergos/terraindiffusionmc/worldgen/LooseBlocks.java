package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldRelief;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Cliff relief ({@link CliffRelief}) moves the rows of steep faces independently, which on the
 * steepest walls can leave a block, or a pair, touching nothing: rock floating off the face.
 * After the noise fill and before the surface rules, the steep columns of a chunk are scanned
 * around their surface and such blocks are taken away (water below the sea, air above it).
 * Neighbours in other chunks are not visible here and count as solid, so a loose block on a chunk
 * border may stay; that is rare.
 */
public final class LooseBlocks {
    private LooseBlocks() {
    }

    private static final int[][] DIRS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    public static void clean(ChunkAccess chunk) {
        if (!WorldRelief.cliffs()) return;
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        int minY = chunk.getMinY(), maxY = chunk.getMaxY();
        int sea = HeightConverter.seaLevel();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(), q = new BlockPos.MutableBlockPos();
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = x0 + lx, z = z0 + lz;
                int[] band = CliffRelief.band(x, z);
                if (band == null) continue;
                int lo = Math.max(minY + 1, band[0]), hi = Math.min(maxY - 1, band[1]);
                for (int y = lo; y <= hi; y++) {
                    p.set(x, y, z);
                    BlockState s = chunk.getBlockState(p);
                    if (!solid(s)) continue;
                    int n = 0, nx = 0, ny = 0, nz = 0;
                    for (int[] d : DIRS) {
                        if (solidAt(chunk, q, x0, z0, x + d[0], y + d[1], z + d[2])) {
                            n++;
                            nx = d[0];
                            ny = d[1];
                            nz = d[2];
                            if (n > 1) break;
                        }
                    }
                    boolean loose = n == 0;
                    if (n == 1) {
                        // a pair touching only each other
                        int ox = x + nx, oy = y + ny, oz = z + nz;
                        int m = 0;
                        for (int[] d : DIRS) {
                            if (solidAt(chunk, q, x0, z0, ox + d[0], oy + d[1], oz + d[2])) m++;
                        }
                        loose = m == 1;
                    }
                    if (loose) chunk.setBlockState(p, y < sea ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    private static boolean solidAt(ChunkAccess chunk, BlockPos.MutableBlockPos q, int x0, int z0, int x, int y, int z) {
        if (x < x0 || x >= x0 + 16 || z < z0 || z >= z0 + 16) return true;   // unknown: assume rock
        if (y < chunk.getMinY() || y >= chunk.getMaxY()) return true;
        return solid(chunk.getBlockState(q.set(x, y, z)));
    }

    private static boolean solid(BlockState s) {
        return !s.isAir() && s.getFluidState().isEmpty();
    }
}
