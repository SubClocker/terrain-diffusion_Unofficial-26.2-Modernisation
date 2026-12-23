package com.github.xandergos.terraindiffusionmc.smooth;

import com.github.xandergos.terraindiffusionmc.mixin.smooth.ClipContextAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** Looking and shooting along a line where the ground is smooth. */
public final class SmoothClip {
    /** Long lines are followed in pieces of about this length. */
    private static final double PIECE = 4;

    private SmoothClip() {
    }

    /** The first point of the smooth ground on a line; null if it meets none. */
    public static @Nullable BlockHitResult ground(SurfaceStore store, Vec3 from, Vec3 to) {
        double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
        int pieces = Math.max(1, (int) Math.ceil(Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) / PIECE));
        for (int i = 0; i < pieces; i++) {
            double a = (double) i / pieces, b = (i + 1.0) / pieces;
            double ax = from.x + dx * a, ay = from.y + dy * a, az = from.z + dz * a, bx = from.x + dx * b, by = from.y + dy * b, bz = from.z + dz * b;
            SurfaceCollider ground = SurfaceCollider.near(store, Math.min(ax, bx), Math.min(ay, by), Math.min(az, bz),
                    Math.max(ax, bx), Math.max(ay, by), Math.max(az, bz));
            double way = ground == null ? 2 : ground.ray(ax, ay, az, bx, by, bz);
            if (way <= 1) {
                int f = ground.hit();
                return new BlockHitResult(new Vec3(ax + (bx - ax) * way, ay + (by - ay) * way, az + (bz - az) * way),
                        Direction.values()[ground.side(f)], new BlockPos(ground.ownerX(f), ground.ownerY(f), ground.ownerZ(f)), false);
            }
        }
        return null;
    }

    /** The same question without the ground blocks that are no longer cubes, and with the plants where they stand now. */
    public static final class Rest extends ClipContext {
        private final ClipContext asked;
        private final SurfaceStore store;
        private final boolean plants;

        public Rest(ClipContext asked, SurfaceStore store, boolean plants) {
            super(asked.getFrom(), asked.getTo(), ((ClipContextAccessor) asked).terrainDiffusion$block(),
                    ((ClipContextAccessor) asked).terrainDiffusion$fluid(), ((ClipContextAccessor) asked).terrainDiffusion$context());
            this.asked = asked;
            this.store = store;
            this.plants = plants;
        }

        @Override
        public VoxelShape getBlockShape(BlockState state, BlockGetter level, BlockPos pos) {
            int bits = SmoothRules.bits(state);
            if ((bits & SmoothCells.GROUND) != 0 && store.open(pos.getX(), pos.getY(), pos.getZ()) >= 0) {
                return Shapes.empty();
            }
            VoxelShape shape = asked.getBlockShape(state, level, pos);
            if (plants && (bits & (SmoothCells.SOLID | SmoothCells.PINS | SmoothCells.LEAF)) == 0 && !shape.isEmpty()) {
                Vec3 by = SmoothWalk.carried(store, level, state, pos);
                return by == Vec3.ZERO ? shape : shape.move(by.x, by.y, by.z);
            }
            return shape;
        }

        @Override
        public VoxelShape getFluidShape(FluidState state, BlockGetter level, BlockPos pos) {
            return asked.getFluidShape(state, level, pos);
        }
    }
}
