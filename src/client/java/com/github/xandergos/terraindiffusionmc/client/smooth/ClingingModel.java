package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.client.foliage.FoliageDetail;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothRules;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceShape;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.function.Predicate;

/** Vines, lichen, fire and the like, which lie against the faces around them: each corner goes with the ground there. A torch on a wall goes as a whole. */
final class ClingingModel extends WrapperBlockStateModel {
    private static final ThreadLocal<float[]> MOVES = ThreadLocal.withInitial(() -> new float[24]);
    private static final ThreadLocal<int[]> CORNER = ThreadLocal.withInitial(() -> new int[SurfaceShape.VALUES]);

    /** The side of the block a torch or a fan of coral hangs on; null for what lies against any side. */
    private final @Nullable Direction behind;

    ClingingModel(BlockStateModel wrapped, BlockState state) {
        super(wrapped);
        behind = SmoothRules.hangs(state) ? state.getValue(HorizontalDirectionalBlock.FACING).getOpposite() : null;
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                          Predicate<Direction> cullTest) {
        SmoothSections s;
        if (SmoothTerrain.mode() == SmoothTerrain.Mode.OFF || !FoliageDetail.building(level) || (s = SmoothSections.of(level)) == null || !read(s, pos)) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        float[] m = MOVES.get();
        if (behind == null) {
            emitter.pushTransform(q -> {
                for (int i = 0; i < 4; i++) {
                    float x = q.x(i), y = q.y(i), z = q.z(i);
                    q.pos(i, x + at(m, 0, x, y, z), y + at(m, 1, x, y, z), z + at(m, 2, x, y, z));
                }
                return true;
            });
        } else {
            float x = 0.5f + 0.5f * behind.getStepX(), z = 0.5f + 0.5f * behind.getStepZ();
            float dx = at(m, 0, x, 0.4f, z), dy = at(m, 1, x, 0.4f, z), dz = at(m, 2, x, 0.4f, z);
            emitter.pushTransform(q -> {
                q.translate(dx, dy, dz);
                return true;
            });
        }
        try {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
        } finally {
            emitter.popTransform();
        }
    }

    /** The moves of the block's eight corners, by x + 2 y + 4 z; false if none moved. */
    private static boolean read(SmoothSections s, BlockPos pos) {
        float[] m = MOVES.get();
        int[] c = CORNER.get();
        boolean moved = false;
        for (int i = 0; i < 8; i++) {
            boolean on = s.corner(pos.getX() + (i & 1), pos.getY() + (i >> 1 & 1), pos.getZ() + (i >> 2), c);
            for (int a = 0; a < 3; a++) {
                m[3 * i + a] = on ? c[a] / (float) SurfaceShape.UNIT : 0;
                moved |= m[3 * i + a] != 0;
            }
        }
        return moved;
    }

    private static float at(float[] m, int axis, float x, float y, float z) {
        x = Math.clamp(x, 0f, 1f);
        y = Math.clamp(y, 0f, 1f);
        z = Math.clamp(z, 0f, 1f);
        float sum = 0;
        for (int i = 0; i < 8; i++) {
            sum += m[3 * i + axis] * ((i & 1) == 0 ? 1 - x : x) * ((i & 2) == 0 ? 1 - y : y) * ((i & 4) == 0 ? 1 - z : z);
        }
        return sum;
    }

    /** The quads depend on the place: nothing to share between blocks. */
    @Override
    public @Nullable Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return SmoothTerrain.mode() == SmoothTerrain.Mode.OFF ? super.createGeometryKey(level, pos, state, random) : null;
    }
}
