package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.foliage.FoliageDetail;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothCells;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothRules;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.function.Predicate;

/** The model of a full block or of leaves, drawn as part of the smooth surface where the block is natural ground or belongs to a crown. */
final class SmoothModel extends WrapperBlockStateModel {
    private static final ThreadLocal<SmoothFaces> FACES = ThreadLocal.withInitial(SmoothFaces::new);
    private static final Direction[] SIDES = Direction.values();

    /** For blocks with something growing on their top. */
    private final SmoothFaces.@Nullable Turf turf;

    SmoothModel(BlockStateModel wrapped, SmoothFaces.@Nullable Turf turf) {
        super(wrapped);
        this.turf = turf;
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                          Predicate<Direction> cullTest) {
        int bits;
        SmoothSections s;
        if (SmoothTerrain.mode() == SmoothTerrain.Mode.OFF || ((bits = SmoothRules.bits(state)) & (SmoothCells.GROUND | SmoothCells.LEAF)) == 0
                || (bits & SmoothCells.LEAF) != 0 && !ClientSettings.smoothLeaves() || hidden(cullTest) || !FoliageDetail.building(level)
                || (s = (bits & SmoothCells.LEAF) != 0 ? SmoothSections.ofLeaves(level) : SmoothSections.of(level)) == null) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        SmoothFaces faces = FACES.get();
        if (!faces.prepare(s, level, pos, bits, cullTest)) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        faces.wear(-1);
        if (turf != null) {
            faces.paint(turf, false);
        } else if (state.is(BlockTags.DIRT)) {
            under(faces, s, level, pos);
        }
        emitter.pushTransform(faces);
        try {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
        } finally {
            emitter.popTransform();
        }
        if ((bits & SmoothCells.LEAF) == 0) {
            faces.water(s, emitter, level, pos);
        }
    }

    /** Soil close under turf wears it too, where the slope is not steep: a high step shows no band of soil. */
    private static void under(SmoothFaces faces, SmoothSections s, BlockAndTintGetter level, BlockPos pos) {
        for (int up = 1; up <= 2; up++) {
            BlockState over = s.state(pos.getX(), pos.getY() + up, pos.getZ());
            if (over != null && Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(over) instanceof SmoothModel m && m.turf != null) {
                faces.wear(over.is(Blocks.GRASS_BLOCK) && m.turf.tint() >= 0 ? BiomeColors.getAverageGrassColor(level, pos) & 0xFFFFFF : 0xFFFFFF);
                faces.paint(m.turf, true);
                return;
            }
            if (over == null || !over.is(BlockTags.DIRT)) {
                return;
            }
        }
    }

    private static boolean hidden(Predicate<Direction> cullTest) {
        for (Direction d : SIDES) {
            if (!cullTest.test(d)) {
                return false;
            }
        }
        return true;
    }

    /** The quads depend on the place: nothing to share between blocks. */
    @Override
    public @Nullable Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return SmoothTerrain.mode() == SmoothTerrain.Mode.OFF ? super.createGeometryKey(level, pos, state, random) : null;
    }
}
