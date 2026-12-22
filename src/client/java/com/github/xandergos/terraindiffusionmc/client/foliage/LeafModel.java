package com.github.xandergos.terraindiffusionmc.client.foliage;

import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.function.Predicate;

/** A leaf block's own model, and tufts of its leaves sticking out where it shows. */
final class LeafModel extends WrapperBlockStateModel {
    private static final ThreadLocal<LeafTufts> TUFTS = ThreadLocal.withInitial(LeafTufts::new);
    private static final ThreadLocal<BlockPos.MutableBlockPos> SCRATCH = ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);
    private static final Direction[] SIDES = Direction.values();

    private final TextureAtlasSprite[] pictures;
    private final float size;
    private final int tint;

    LeafModel(BlockStateModel wrapped, TextureAtlasSprite[] pictures, float size, int tint) {
        super(wrapped);
        this.pictures = pictures;
        this.size = size;
        this.tint = tint;
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                          Predicate<Direction> cullTest) {
        super.emitQuads(emitter, level, pos, state, random, cullTest);
        FoliageDetail.Options o = FoliageDetail.options();
        // leaves drawn without holes ("fast") are plain cubes on purpose
        if (!o.leaves() || !FoliageDetail.building(level) || !state.is(BlockTags.LEAVES)
                || !Minecraft.getInstance().options.cutoutLeaves().get()) return;
        int open = 0;
        BlockPos.MutableBlockPos p = SCRATCH.get();
        for (Direction d : SIDES) {
            BlockState s = level.getBlockState(p.setWithOffset(pos, d));
            // a limb of a living tree closes its side as leaves do: no tuft grows into the wood
            if (!s.is(BlockTags.LEAVES) && !s.isSolidRender() && !(s.getBlock() instanceof LivingWoodBlock)) open |= 1 << d.ordinal();
        }
        if (open == 0) return;
        float density = DetailSections.share(pos) * o.leafDensity();
        if (density <= 0f) return;
        TUFTS.get().emit(level, pos, open, pictures.length, density, size, tint >= 0, DetailEmitter.with(emitter, pictures, tint));
    }

    /** The quads depend on the place: nothing to share between blocks. */
    @Override
    public @Nullable Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return null;
    }
}
