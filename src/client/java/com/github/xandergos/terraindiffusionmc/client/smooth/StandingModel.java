package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.client.foliage.FoliageDetail;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothCells;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothRules;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.function.Predicate;

/** A plant, a torch, a layer of snow or the like: stands on the smooth ground below it. */
final class StandingModel extends WrapperBlockStateModel {
    /** Plants of several blocks: how far down to look for their ground. */
    private static final int TALLEST = 26;

    /** Whether it lies flat over the block's whole top (snow, carpets) and follows the ground there. */
    private final boolean lies;

    StandingModel(BlockStateModel wrapped, boolean lies) {
        super(wrapped);
        this.lies = lies;
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                          Predicate<Direction> cullTest) {
        SmoothSections s;
        if (SmoothTerrain.mode() == SmoothTerrain.Mode.OFF || SmoothRules.bits(state) != 0
                || !FoliageDetail.building(level) || (s = SmoothSections.of(level)) == null) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        int x = pos.getX(), y = pos.getY() - 1, z = pos.getZ();
        BlockState below = s.state(x, y, z);
        for (int i = 1; i < TALLEST && below != null && below.is(state.getBlock()) && !lies; i++) {
            below = s.state(x, --y, z);
        }
        SmoothTop top = SmoothTop.OF_THREAD.get();
        if (below == null || (SmoothRules.bits(below) & SmoothCells.GROUND) == 0 || !top.read(s, x, y, z)) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        if (lies) {
            emitter.pushTransform(q -> {
                for (int i = 0; i < 4; i++) {
                    float u = q.x(i), v = q.z(i);
                    q.pos(i, u + top.at(u, v, 0), q.y(i) + top.at(u, v, 1), v + top.at(u, v, 2));
                }
                q.cullFace(null);
                return true;
            });
        } else {
            Vec3 off = state.getOffset(pos);
            float up = top.height(0.5f + (float) off.x, 0.5f + (float) off.z) - 1;
            emitter.pushTransform(q -> {
                q.translate(0, up, 0);
                return true;
            });
        }
        try {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
        } finally {
            emitter.popTransform();
        }
    }

    /** The quads depend on the place: nothing to share between blocks. */
    @Override
    public @Nullable Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return SmoothTerrain.mode() == SmoothTerrain.Mode.OFF ? super.createGeometryKey(level, pos, state, random) : null;
    }
}
