package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.client.foliage.FoliageDetail;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothCells;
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
import net.minecraft.world.level.block.FlowerBedBlock;
import net.minecraft.world.level.block.LeafLitterBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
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
        Predicate<Direction> cull = cullTest;
        if (lies && FoliageDetail.building(level) && (s = SmoothSections.of(level)) != null) {
            // the ground beside may lie lower than its cube: only the same layer going on hides a side
            SmoothSections around = s;
            boolean piled = piled(around, pos, state);
            cull = d -> d == null || d.getAxis().isVertical() ? cullTest.test(d) : goesOn(around, pos, state, piled, d);
        }
        if (SmoothTerrain.mode() == SmoothTerrain.Mode.OFF || (SmoothRules.bits(state) & (SmoothCells.SOLID | SmoothCells.PINS)) != 0
                || !FoliageDetail.building(level) || (s = SmoothSections.of(level)) == null || !push(emitter, s, level, pos, state, cull)) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        try {
            super.emitQuads(emitter, level, pos, state, random, cull);
        } finally {
            emitter.popTransform();
        }
    }

    private static boolean goesOn(SmoothSections s, BlockPos pos, BlockState state, boolean piled, Direction side) {
        int x = pos.getX() + side.getStepX(), z = pos.getZ() + side.getStepZ();
        BlockState b = s.state(x, pos.getY(), z);
        if (b == null) {
            return true;
        }
        // of two on ground of different height, or of which one lies on a plain cube, one ends lower than the other
        if (!b.is(state.getBlock()) || SmoothRules.piled(b, s.at(x, pos.getY() - 1, z)) != piled) {
            return false;
        }
        int y = pos.getY() - (piled ? 1 : 0), ax = Math.max(x, pos.getX()), az = Math.max(z, pos.getZ());
        return s.slopes(x, pos.getY() - 1 - (piled ? 1 : 0), z) || s.moved(ax, y, az) || s.moved(side.getStepX() == 0 ? ax + 1 : ax, y, side.getStepZ() == 0 ? az + 1 : az);
    }

    /** Whether this is snow that lies on a block full of snow. */
    private static boolean piled(SmoothSections s, BlockPos pos, BlockState state) {
        return SmoothRules.piled(state, s.at(pos.getX(), pos.getY() - 1, pos.getZ()));
    }

    /** Makes the quads to come follow the ground; false if they stay where they are. */
    private boolean push(QuadEmitter emitter, SmoothSections s, BlockAndTintGetter level, BlockPos pos, BlockState state, Predicate<Direction> cullTest) {
        int x = pos.getX(), y = pos.getY() - 1, z = pos.getZ();
        boolean piled = lies && piled(s, pos, state);
        BlockState below = s.state(x, piled ? y - 1 : y, z);
        for (int i = 1; i < TALLEST && !lies && below != null && SmoothRules.stands(below); i++) {
            below = s.state(x, --y, z);
        }
        if (below == null || (SmoothRules.bits(below) & (SmoothCells.GROUND | SmoothCells.SOFT)) == 0) {
            return !lies && hang(emitter, s, pos);
        }
        if (lies) {
            boolean snow = state.getBlock() instanceof SnowLayerBlock;
            SmoothFaces faces = SmoothModel.FACES.get();
            int layers = snow ? state.getValue(SnowLayerBlock.LAYERS) : 0;
            BlockState over = layers == 8 ? s.state(x, y + 2, z) : null;
            if (!faces.prepareLayer(s, level, pos, snow ? layers / 8f : 1 / 16f, snow, piled ? 1 : 0,
                    over != null && over.getBlock() instanceof SnowLayerBlock, cullTest)) {
                return false;
            }
            emitter.pushTransform(faces);
            return true;
        }
        SmoothTop top = SmoothTop.OF_THREAD.get();
        if (!top.read(s, x, y, z)) {
            return false;
        }
        if (state.getBlock() instanceof LeafLitterBlock || state.getBlock() instanceof FlowerBedBlock) {
            // spread over the whole top: each point goes with its place on it
            emitter.pushTransform(q -> {
                for (int i = 0; i < 4; i++) {
                    float a = Math.clamp(q.x(i), 0f, 1f), b = Math.clamp(q.z(i), 0f, 1f);
                    q.pos(i, q.x(i) + top.at(a, b, 0), q.y(i) + top.at(a, b, 1), q.z(i) + top.at(a, b, 2));
                }
                return true;
            });
            return true;
        }
        // every edge that stands upright moves up or down as a whole, so what is wide neither floats nor sinks at one end
        Vec3 off = state.getOffset(pos);
        float ox = (float) off.x, oz = (float) off.z;
        emitter.pushTransform(q -> {
            for (int i = 0; i < 4; i++) {
                q.pos(i, q.x(i), q.y(i) + top.height(Math.clamp(q.x(i), 0f, 1f) + ox, Math.clamp(q.z(i), 0f, 1f) + oz) - 1, q.z(i));
            }
            return true;
        });
        return true;
    }

    /** Roots and vines that grow down from the ground above them. */
    private static boolean hang(QuadEmitter emitter, SmoothSections s, BlockPos pos) {
        int x = pos.getX(), y = pos.getY() + 1, z = pos.getZ();
        BlockState above = s.state(x, y, z);
        for (int i = 1; i < TALLEST && above != null && SmoothRules.stands(above); i++) {
            above = s.state(x, ++y, z);
        }
        if (above == null || (SmoothRules.bits(above) & SmoothCells.GROUND) == 0) {
            return false;
        }
        int[] c = new int[SurfaceShape.VALUES];
        int sum = 0;
        for (int i = 0; i < 4; i++) {
            sum += s.corner(x + (i & 1), y, z + (i >> 1), c) ? c[1] : 0;
        }
        if (sum == 0) {
            return false;
        }
        float up = sum / (4f * SurfaceShape.UNIT);
        emitter.pushTransform(q -> {
            q.translate(0, up, 0);
            return true;
        });
        return true;
    }

    /** The quads depend on the place: nothing to share between blocks. */
    @Override
    public @Nullable Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return SmoothTerrain.mode() == SmoothTerrain.Mode.OFF ? super.createGeometryKey(level, pos, state, random) : null;
    }
}
