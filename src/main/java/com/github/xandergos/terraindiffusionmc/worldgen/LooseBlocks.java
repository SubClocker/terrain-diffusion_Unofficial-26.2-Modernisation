package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import com.github.xandergos.terraindiffusionmc.world.WorldRelief;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * Cliff relief ({@link CliffRelief}) moves the rows of steep faces independently, which on the steepest walls can leave
 * a piece of rock joined to nothing, floating off the face. After the noise fill and before the surface rules, the steep
 * columns of a chunk are scanned around their surface and every piece of up to {@link #LARGEST} blocks that touches no
 * other rock is taken away (water below the sea, air above it).
 *
 * <p>Pieces that cross a chunk border are followed into the next chunk on the terrain's own density, so both chunks
 * find the same piece and take away their part of it.
 *
 * <p>A single block that sticks out of a face, held by one neighbour at its side and nothing else, falls too: nothing can
 * hang on it, so it is taken away without looking further.
 */
public final class LooseBlocks {
    private LooseBlocks() {
    }

    /** Largest floating piece looked for, blocks: bigger ones (arches, big overhangs) are always joined to the ground. */
    private static final int LARGEST = 48;
    private static final byte UNKNOWN = 0, OPEN = 1, ROCK = 2, HELD = 3;
    private static final int[] DX = {0, 1, -1, 0, 0, 0}, DY = {1, 0, 0, 0, 0, -1}, DZ = {0, 0, 0, 1, -1, 0};

    public static void clean(ChunkAccess chunk) {
        if (!WorldRelief.cliffs()) return;
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        int[] from = new int[256], to = new int[256];
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int k = 0; k < 256; k++) {
            int[] band = CliffRelief.band(x0 + (k & 15), z0 + (k >> 4));
            if (band == null) {
                from[k] = 1;
                continue;
            }
            from[k] = Math.max(chunk.getMinY() + 1, band[0]);
            to[k] = Math.min(chunk.getMaxY() - 1, band[1]);
            lo = Math.min(lo, from[k]);
            hi = Math.max(hi, to[k]);
        }
        if (lo > hi) return;
        Scan s = new Scan(chunk, x0, z0, lo - 1, hi + 1);
        final boolean single = com.github.xandergos.terraindiffusionmc.world.WorldShapes.measured();
        int[] knobs = new int[16];
        int n = 0;
        for (int k = 0; k < 256; k++) {
            for (int y = from[k]; y <= to[k]; y++) {
                byte b = s.at(k & 15, y, k >> 4);
                if (b == OPEN || s.at(k & 15, y - 1, k >> 4) != OPEN) continue;
                // the lowest block of a loose piece has nothing under it
                if (b == ROCK) s.follow(k & 15, y, k >> 4);
                if (single && s.knob(k & 15, y, k >> 4)) {
                    if (n == knobs.length) knobs = java.util.Arrays.copyOf(knobs, 2 * n);
                    knobs[n++] = (y - s.lo) << 8 | k;
                }
            }
        }
        // only now, so that each is judged by the face as it was, on both sides of a chunk border alike
        for (int i = 0; i < n; i++) s.take(knobs[i] & 15, (knobs[i] >> 8) + s.lo, (knobs[i] >> 4) & 15);
    }

    private static final class Scan {
        final ChunkAccess chunk;
        final int x0, z0, lo, hi, sea = HeightConverter.seaLevel();
        /** State of the chunk's blocks in rows lo .. hi, filled as asked. */
        final byte[] state;
        final BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        final int[] px = new int[LARGEST], py = new int[LARGEST], pz = new int[LARGEST];
        TerrainDiffusionDensityFunction density;

        Scan(ChunkAccess chunk, int x0, int z0, int lo, int hi) {
            this.chunk = chunk;
            this.x0 = x0;
            this.z0 = z0;
            this.lo = lo;
            this.hi = hi;
            state = new byte[256 * (hi - lo + 1)];
        }

        /** State of a block, x and z from the chunk's corner. */
        byte at(int x, int y, int z) {
            if (((x | z) & ~15) != 0) {
                if (density == null) density = new TerrainDiffusionDensityFunction();
                return density.compute(new DensityFunction.SinglePointContext(x0 + x, y, z0 + z)) > 0 ? ROCK : OPEN;
            }
            if (y < lo) return HELD;     // below everything that cliff relief moves here
            if (y > hi) return OPEN;
            int i = (y - lo) << 8 | z << 4 | x;
            byte b = state[i];
            if (b == UNKNOWN) {
                BlockState s = chunk.getBlockState(p.set(x0 + x, y, z0 + z));
                state[i] = b = !s.isAir() && s.getFluidState().isEmpty() ? ROCK : OPEN;
            }
            return b;
        }

        /** Whether a block with nothing under it has nothing over it either and a single neighbour at its sides. */
        boolean knob(int x, int y, int z) {
            if (at(x, y, z) == OPEN || at(x, y + 1, z) != OPEN) return false;
            int sides = 0;
            for (int d = 1; d < 5 && sides < 2; d++) if (at(x + DX[d], y, z + DZ[d]) != OPEN) sides++;
            return sides == 1;
        }

        void take(int x, int y, int z) {
            chunk.setBlockState(p.set(x0 + x, y, z0 + z), y < sea ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState());
        }

        /** Follows the piece a block belongs to: takes it away if it ends, else marks it as held. */
        void follow(int x, int y, int z) {
            int n = 1;
            px[0] = x;
            py[0] = y;
            pz[0] = z;
            boolean held = false;
            // breadth does not matter, only that a big piece is given up quickly
            for (int i = 0; i < n && !held; i++) {
                for (int d = 0; d < 6 && !held; d++) {
                    int qx = px[i] + DX[d], qy = py[i] + DY[d], qz = pz[i] + DZ[d];
                    byte b = at(qx, qy, qz);
                    if (b == OPEN) continue;
                    if (b == HELD) {
                        held = true;
                        break;
                    }
                    boolean known = false;
                    for (int k = 0; k < n && !known; k++) known = px[k] == qx && py[k] == qy && pz[k] == qz;
                    if (known) continue;
                    if (n == LARGEST) {
                        held = true;
                        break;
                    }
                    px[n] = qx;
                    py[n] = qy;
                    pz[n++] = qz;
                }
            }
            for (int i = 0; i < n; i++) {
                if (((px[i] | pz[i]) & ~15) != 0) continue;
                state[(py[i] - lo) << 8 | pz[i] << 4 | px[i]] = held ? HELD : OPEN;
                if (!held) take(px[i], py[i], pz[i]);
            }
        }
    }
}
