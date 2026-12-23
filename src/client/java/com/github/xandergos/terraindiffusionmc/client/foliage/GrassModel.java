package com.github.xandergos.terraindiffusionmc.client.foliage;

import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.function.Predicate;

/** A ground block's own model, and short grass on it where its top is open. */
final class GrassModel extends WrapperBlockStateModel {
    private static final ThreadLocal<GrassCards> CARDS = ThreadLocal.withInitial(GrassCards::new);
    /** Blades reach through this many layers of snow (each an eighth of a block), and are thinned there; deeper snow buries them. */
    private static final int MAX_SNOW = 1;
    private static final float SNOW_DENSITY = 0.40f;
    /** Height of the blades on a block that carries a plant, a torch or the like. */
    private static final float AROUND_PLANTS = 0.65f;

    private final GroundKind kind;
    private final TextureAtlasSprite[] pictures;
    private final TextureAtlasSprite[] stalks;
    private final int tint;
    private final int colour;

    GrassModel(BlockStateModel wrapped, GroundKind kind, TextureAtlasSprite[] pictures, TextureAtlasSprite[] stalks, int tint, int colour) {
        super(wrapped);
        this.kind = kind;
        this.pictures = pictures;
        this.stalks = stalks;
        this.tint = tint;
        this.colour = colour;
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                          Predicate<Direction> cullTest) {
        super.emitQuads(emitter, level, pos, state, random, cullTest);
        FoliageDetail.Options o = FoliageDetail.options();
        if (!o.grass() || !FoliageDetail.building(level)) return;
        BlockPos above = pos.above();
        BlockState over = level.getBlockState(above);
        boolean snow = over.is(Blocks.SNOW);
        int layers = snow ? over.getValue(SnowLayerBlock.LAYERS) : 0;
        if (snow ? layers > MAX_SNOW || stalks.length == 0 : !over.isAir() && !clear(level, above, over)) return;
        float density = DetailSections.share(pos) * o.grassDensity() * kind.density;
        if (density <= 0f || !GroundSurface.get().grown(level, pos)) return;

        int root = colour, tip = colour, index = tint;
        float height = o.grassHeight();
        if (snow) {
            // rimed: the ground's colour at the root, near white at the tip
            if (kind == GroundKind.GRASS) root = ARGB.multiply(BiomeColors.getAverageGrassColor(level, pos) | 0xFF000000, colour | 0xFF000000);
            tip = ARGB.linearLerp(0.72f, root | 0xFF000000, 0xFFFFFFFF);
            index = -1;
            density *= SNOW_DENSITY;
            height = Math.max(height, 0.7f) * 1.25f;
        } else if (!over.isAir()) {
            // a flower or a torch is not to drown in it
            height *= AROUND_PLANTS;
        }
        TextureAtlasSprite[] shown = snow ? stalks : pictures;
        CARDS.get().emit(level, pos, new GrassCards.Look(shown.length, density, height, index >= 0, root & 0xFFFFFF, tip & 0xFFFFFF,
                        !snow, layers / 8f),
                Minecraft.getInstance().options.ambientOcclusion().get(), DetailEmitter.with(emitter, shown, index));
    }

    /** Plants, torches and the like leave the ground open; water, carpets and slabs do not. */
    private static boolean clear(BlockAndTintGetter level, BlockPos pos, BlockState s) {
        return s.getFluidState().isEmpty() && !s.isSolidRender() && s.getCollisionShape(level, pos).isEmpty();
    }

    /** The quads depend on the place: nothing to share between blocks. */
    @Override
    public @Nullable Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return null;
    }
}
