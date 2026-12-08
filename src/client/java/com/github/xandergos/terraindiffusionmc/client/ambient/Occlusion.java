package com.github.xandergos.terraindiffusionmc.client.ambient;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What stands between the ear and a sound: a voxel walk (Amanatides and Woo) from the ear to the
 * sound, skipping the blocks at both ends. Opaque full blocks count 1, other solid blocks 0.5,
 * leaves 0.12 and water 0.3 (when the ear is out of it); the count, capped at 6, becomes the
 * occlusion 1 - exp(-0.55 count) ({@link AmbientMix#occlusion}). Vanilla has no per-sound
 * low-pass filter, so occlusion lowers the volume and the pitch a little.
 */
final class Occlusion {
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();

    private Occlusion() {
    }

    /** Weighted count of blocks between (ax, ay, az) and (bx, by, bz). */
    static float count(ClientLevel level, double ax, double ay, double az, double bx, double by, double bz, boolean earInWater) {
        int x = (int) Math.floor(ax), y = (int) Math.floor(ay), z = (int) Math.floor(az);
        int ex = (int) Math.floor(bx), ey = (int) Math.floor(by), ez = (int) Math.floor(bz);
        double dx = bx - ax, dy = by - ay, dz = bz - az;
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double tdx = dx != 0 ? Math.abs(1.0 / dx) : Double.POSITIVE_INFINITY;
        double tdy = dy != 0 ? Math.abs(1.0 / dy) : Double.POSITIVE_INFINITY;
        double tdz = dz != 0 ? Math.abs(1.0 / dz) : Double.POSITIVE_INFINITY;
        double tmx = dx != 0 ? ((sx > 0 ? x + 1 - ax : ax - x) * tdx) : Double.POSITIVE_INFINITY;
        double tmy = dy != 0 ? ((sy > 0 ? y + 1 - ay : ay - y) * tdy) : Double.POSITIVE_INFINITY;
        double tmz = dz != 0 ? ((sz > 0 ? z + 1 - az : az - z) * tdz) : Double.POSITIVE_INFINITY;
        float count = 0f;
        // one voxel crossing per step: |dx| + |dy| + |dz| of them to reach the far end
        int maxSteps = Math.abs(ex - x) + Math.abs(ey - y) + Math.abs(ez - z) + 3;
        for (int step = 0; step < maxSteps; step++) {
            double t;
            if (tmx < tmy && tmx < tmz) {
                t = tmx;
                x += sx;
                tmx += tdx;
            } else if (tmy < tmz) {
                t = tmy;
                y += sy;
                tmy += tdy;
            } else {
                t = tmz;
                z += sz;
                tmz += tdz;
            }
            if (t > 1.0) break;   // past the sound
            if (x == ex && y == ey && z == ez) break;   // the sound's own block
            if (!level.hasChunk(x >> 4, z >> 4)) continue;
            BlockState st = level.getBlockState(POS.set(x, y, z));
            if (st.isAir()) continue;
            if (st.is(BlockTags.LEAVES)) count += 0.12f;
            else if (st.canOcclude() && st.isCollisionShapeFullBlock(level, POS)) count += 1f;
            else if (st.blocksMotion()) count += 0.5f;
            else if (!earInWater && st.getFluidState().is(FluidTags.WATER)) count += 0.3f;
            if (count >= 6f) break;
        }
        return count;
    }
}
