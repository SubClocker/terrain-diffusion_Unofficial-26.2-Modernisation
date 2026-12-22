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
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalBlockTags;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jspecify.annotations.Nullable;

import java.util.function.Predicate;

/** The model of a full block or of leaves, drawn as part of the smooth surface where the block is natural ground or belongs to a crown. */
final class SmoothModel extends WrapperBlockStateModel {
    static final ThreadLocal<SmoothFaces> FACES = ThreadLocal.withInitial(SmoothFaces::new);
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
        if (SmoothTerrain.mode() == SmoothTerrain.Mode.OFF || ((bits = SmoothRules.bits(state)) & (SmoothCells.GROUND | SmoothCells.SOFT | SmoothCells.LEAF)) == 0
                || (bits & SmoothCells.LEAF) != 0 && !ClientSettings.smoothLeaves() || hidden(cullTest) || !FoliageDetail.building(level)
                || (s = (bits & SmoothCells.LEAF) != 0 ? SmoothSections.ofLeaves(level) : SmoothSections.of(level)) == null) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        SmoothFaces faces = FACES.get();
        boolean moved = faces.prepare(s, level, pos, bits, cullTest);
        boolean soil = turf != null || state.is(BlockTags.DIRT);
        // beside built blocks and trunks the ground keeps its steps; their sides are turf all the same
        if (!moved && !(soil && faces.sideShows())) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        faces.wear(-1);
        if (soil) {
            TextureAtlasSprite stone = faces.wall() ? rock(faces, s, pos) : null;
            if (turf != null) {
                faces.paint(snowy(state) ? snow(turf) : turf, true, stone);
            } else {
                Over over = above(s, pos);
                if (over == null && !moved && stone == null) {
                    super.emitQuads(emitter, level, pos, state, random, cullTest);
                    return;
                }
                if (over != null) {
                    SmoothFaces.Turf t = snowy(over.state) ? snow(over.turf) : over.turf;
                    faces.wear(over.state.is(Blocks.GRASS_BLOCK) && t.tint() >= 0 ? BiomeColors.getAverageGrassColor(level, pos) & 0xFFFFFF : 0xFFFFFF);
                    faces.paint(t, false, stone);
                } else {
                    faces.paint(null, false, stone);
                }
            }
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

    /** The turf close over this soil, which wears it too where the slope is not steep: a high step shows no band of soil. Null if there is none. */
    private static @Nullable Over above(SmoothSections s, BlockPos pos) {
        for (int up = 1; up <= 2; up++) {
            BlockState over = s.state(pos.getX(), pos.getY() + up, pos.getZ());
            if (over == null) {
                return null;
            }
            if (model(over) instanceof SmoothModel m && m.turf != null) {
                return new Over(m.turf, over);
            }
            if (!over.is(BlockTags.DIRT)) {
                return null;
            }
        }
        return null;
    }

    /** Turf and the block it grows on. */
    private record Over(SmoothFaces.Turf turf, BlockState state) {
    }

    /** The rock that soil lies on as a thin coat, on a wall. Null if there is none within two blocks behind it. */
    private static @Nullable TextureAtlasSprite rock(SmoothFaces faces, SmoothSections s, BlockPos pos) {
        float x = faces.inward(true), z = faces.inward(false);
        boolean first = Math.abs(x) >= Math.abs(z);
        for (int away = 1; away <= 2; away++) {
            for (int i = 0; i < 2; i++) {
                boolean alongX = first == (i == 0);
                float into = alongX ? x : z;
                if (Math.abs(into) < 0.5f) {
                    continue;
                }
                int d = into > 0 ? away : -away;
                BlockState b = s.state(pos.getX() + (alongX ? d : 0), pos.getY(), pos.getZ() + (alongX ? 0 : d));
                if (b != null && (SmoothRules.bits(b) & SmoothCells.ROCK) != 0 && !b.is(ConventionalBlockTags.ORES)) {
                    return model(b).particleMaterial().sprite();
                }
            }
        }
        return null;
    }

    private static BlockStateModel model(BlockState state) {
        return Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state);
    }

    private static boolean snowy(BlockState state) {
        return state.getValueOrElse(BlockStateProperties.SNOWY, false);
    }

    /** The same ground with snow for turf. */
    private static SmoothFaces.Turf snow(SmoothFaces.Turf turf) {
        return new SmoothFaces.Turf(model(Blocks.SNOW_BLOCK.defaultBlockState()).particleMaterial().sprite(), -1, turf.soil(), true);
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
