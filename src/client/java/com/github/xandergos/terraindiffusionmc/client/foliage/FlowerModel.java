package com.github.xandergos.terraindiffusionmc.client.foliage;

import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Leaves with flowers (window boxes, garden hedges) that are without them in the cold part of the year: drawn as the same
 * leaves without flowers then, with the model the resource pack has for those. Box by box as the season cools and warms;
 * where no month is cold they flower all year ({@link WinterSections}).
 */
final class FlowerModel extends WrapperBlockStateModel {
    /** The models of the leaves without flowers: emptied and filled when models are made. */
    private static final ConcurrentHashMap<BlockState, BlockStateModel> PLAIN = new ConcurrentHashMap<>();

    private final BlockState plain;

    private FlowerModel(BlockStateModel wrapped, BlockState plain) {
        super(wrapped);
        this.plain = plain;
    }

    /** All models are about to be made anew. */
    static void forget() {
        PLAIN.clear();
    }

    static BlockStateModel wrap(BlockStateModel model, BlockState state) {
        if (state.is(Blocks.AZALEA_LEAVES) || state.is(Blocks.AZALEA)) PLAIN.put(state, model);
        Block without = state.is(Blocks.FLOWERING_AZALEA_LEAVES) ? Blocks.AZALEA_LEAVES : state.is(Blocks.FLOWERING_AZALEA) ? Blocks.AZALEA : null;
        return without == null ? model : new FlowerModel(model, without.withPropertiesOf(state));
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                          Predicate<Direction> cullTest) {
        BlockStateModel leaves = PLAIN.get(plain);
        if (leaves != null && FoliageDetail.building(level) && !out(pos, WinterSections.at(pos, WinterSections.FLOWERS))) {
            leaves.emitQuads(emitter, level, pos, plain, random, cullTest);
        } else {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
        }
    }

    /** Whether the flowers at a place are among those that are out: alike for the two or three blocks of one box. */
    static boolean out(BlockPos pos, int eighths) {
        if (eighths >= WinterSections.ALL_OUT) return true;
        return DetailHash.unit(DetailHash.seed(pos.getX() >> 2, pos.getY() >> 1, pos.getZ() >> 2), 0) * WinterSections.ALL_OUT < eighths;
    }

    /** The quads depend on the place and the season: nothing to share between blocks. */
    @Override
    public @Nullable Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return null;
    }
}
