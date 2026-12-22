package com.github.xandergos.terraindiffusionmc.client.foliage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import org.joml.Vector3f;

/**
 * Where the ground's surface is under a blade of grass. The short grass is placed on and tilted by
 * this alone, so a ground drawn in another shape (rounded meshes in place of cubes) only has to put
 * its own surface here, with {@link #set}, for the grass to stand on it.
 *
 * <p>Asked from the threads that build chunk sections: implementations must be safe for that.
 */
public interface GroundSurface {
    /** The game's cubes: the flat top of the block. */
    GroundSurface BLOCK_TOP = new GroundSurface() {
        @Override
        public float height(BlockGetter level, BlockPos pos, float x, float z) {
            return 1f;
        }

        @Override
        public void normal(BlockGetter level, BlockPos pos, float x, float z, Vector3f out) {
            out.set(0f, 1f, 0f);
        }

        @Override
        public boolean continues(BlockGetter level, BlockPos pos, BlockPos.MutableBlockPos scratch, Direction side) {
            return level.getBlockState(scratch.setWithOffset(pos, side)).isSolidRender();
        }
    };

    /** Height of the ground at (x, z) of the block at {@code pos}, in blocks above the block's floor; x and z may reach a little past 0..1. */
    float height(BlockGetter level, BlockPos pos, float x, float z);

    /** The direction straight out of the ground there (length 1). */
    void normal(BlockGetter level, BlockPos pos, float x, float z, Vector3f out);

    /** Whether the ground goes on past this side of the block at much the same height, so that blades may stand across the edge. */
    boolean continues(BlockGetter level, BlockPos pos, BlockPos.MutableBlockPos scratch, Direction side);

    /** The surface in use. */
    static GroundSurface get() {
        return Holder.current;
    }

    /** Puts another surface under the grass (null: the block tops again). Sections built before keep their grass until they are built again. */
    static void set(GroundSurface surface) {
        Holder.current = surface == null ? BLOCK_TOP : surface;
    }

    /** Keeps the surface in use. */
    final class Holder {
        private static volatile GroundSurface current = BLOCK_TOP;

        private Holder() {
        }
    }
}
