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
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalBlockTags;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** The model of a full block or of leaves, drawn as part of the smooth surface where the block is natural ground or belongs to a crown. */
final class SmoothModel extends WrapperBlockStateModel {
    static final ThreadLocal<SmoothFaces> FACES = ThreadLocal.withInitial(SmoothFaces::new);
    private static final Direction[] SIDES = Direction.values();

    /** For blocks with something growing on their top. */
    private final SmoothFaces.@Nullable Turf turf;
    /** The picture of the block's top; looked up when other ground beside it asks. */
    private volatile @Nullable TextureAtlasSprite top;

    SmoothModel(BlockStateModel wrapped, SmoothFaces.@Nullable Turf turf) {
        super(wrapped);
        this.turf = turf;
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                          Predicate<Direction> culled) {
        Predicate<Direction> cullTest = culled;
        int bits;
        SmoothSections s;
        if (SmoothTerrain.mode() == SmoothTerrain.Mode.OFF || ((bits = SmoothRules.bits(state)) & (SmoothCells.GROUND | SmoothCells.SOFT | SmoothCells.LEAF)) == 0
                || (bits & SmoothCells.LEAF) != 0 && !ClientSettings.smoothLeaves() || !FoliageDetail.building(level)) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        // most ground lies under other ground: said at once, without asking for each side
        if ((bits & SmoothCells.LEAF) == 0 && SmoothSections.buried(level, pos)) {
            return;
        }
        boolean banked = false;
        if ((bits & SmoothCells.LEAF) == 0 && SmoothSections.deepSnow(level) && banked(level, pos, culled)) {
            // a block full of snow may be drawn lower than its cube
            banked = true;
            cullTest = d -> culled.test(d) && (d.getAxis().isVertical() || !full(level, pos, d));
        }
        if (hidden(cullTest) || (s = (bits & SmoothCells.LEAF) != 0 ? SmoothSections.ofLeaves(level) : SmoothSections.of(level)) == null) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        SmoothFaces faces = FACES.get();
        boolean moved = faces.prepare(s, level, pos, bits, cullTest);
        boolean soil = turf != null || state.is(BlockTags.DIRT);
        // beside built blocks and trunks the ground keeps its steps; their sides are turf all the same
        boolean seam = (bits & SmoothCells.GROUND) != 0 && !cullTest.test(Direction.UP) && ClientSettings.smoothBorders() && borders(faces.border, s, level, pos, state);
        boolean low = (bits & SmoothCells.GROUND) != 0 && !state.isSolidRender();
        if (!moved && !seam && !low && !banked && !(soil && faces.sideShows())) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        faces.wear(-1);
        faces.low(low);
        if (soil) {
            TextureAtlasSprite stone = faces.wall() ? rock(faces, s, pos) : null;
            if (turf != null) {
                faces.paint(snowy(state) ? snow(turf) : turf, true, stone);
            } else {
                Over over = above(s, pos);
                if (over == null && !moved && !seam && !banked && stone == null) {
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
            if (seam) {
                faces.border.emit(emitter);
            }
        } finally {
            emitter.popTransform();
        }
        if ((bits & SmoothCells.LEAF) == 0) {
            faces.water(s, emitter, level, pos);
        }
    }

    /** Whether a side of this block is hidden by nothing but a block full of snow. */
    private static boolean banked(BlockAndTintGetter level, BlockPos pos, Predicate<Direction> culled) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (culled.test(d) && full(level, pos, d)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a block full of snow lies at a side. */
    private static boolean full(BlockAndTintGetter level, BlockPos pos, Direction side) {
        return SmoothCells.snow(SmoothRules.bits(level.getBlockState(pos.relative(side)))) == SmoothCells.FULL;
    }

    /** Finds the ground beside this block's top that reaches a little over it: grass over sand, sand over rock. False if there is none. */
    private static boolean borders(GroundBorder border, SmoothSections s, BlockAndTintGetter level, BlockPos pos, BlockState state) {
        int own = -1;
        boolean any = false;
        for (int side = 0; side < 4; side++) {
            int x = pos.getX() + GroundBorder.X[side], y = pos.getY(), z = pos.getZ() + GroundBorder.Z[side];
            BlockState b = s.state(x, y, z), over = s.state(x, y + 1, z);
            if (over != null && (SmoothRules.bits(over) & SmoothCells.SOLID) != 0) {
                // a step up
                b = over;
                over = s.state(x, ++y + 1, z);
                if (over != null && (SmoothRules.bits(over) & SmoothCells.SOLID) != 0) {
                    continue;
                }
            }
            if (b == null || b.getBlock() == state.getBlock() || (SmoothRules.bits(b) & SmoothCells.GROUND) == 0) {
                continue;
            }
            if (own == -1) {
                own = rank(state);
            }
            int other = rank(b);
            if (other <= own || !(model(b) instanceof SmoothModel m)) {
                continue;
            }
            SmoothFaces.Turf t = m.turf == null || !snowy(b) ? m.turf : snow(m.turf);
            TextureAtlasSprite sprite = t != null ? t.top() : m.top();
            int colour = t != null && t.tint() >= 0 && b.is(Blocks.GRASS_BLOCK) ? BiomeColors.getAverageGrassColor(level, new BlockPos(x, y, z)) | 0xFF000000 : -1;
            border.add(side, pos, sprite, colour, other);
            any = true;
        }
        return any;
    }

    /** Which of two kinds of ground reaches over the other where they meet: what grows over what is loose, that over soil, rock under all. */
    private static int rank(BlockState state) {
        int kind = model(state) instanceof SmoothModel m && m.turf != null && !state.is(Blocks.DIRT_PATH) || state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.PALE_MOSS_BLOCK) ? 3
                : (SmoothRules.bits(state) & SmoothCells.ROCK) != 0 ? 0 : state.is(BlockTags.DIRT) || state.is(Blocks.DIRT_PATH) ? 1 : 2;
        return kind << 24 | BuiltInRegistries.BLOCK.getId(state.getBlock());
    }

    private TextureAtlasSprite top() {
        TextureAtlasSprite s = top;
        if (s == null) {
            List<BlockStateModelPart> parts = new ArrayList<>();
            collectParts(RandomSource.create(42L), parts);
            for (BlockStateModelPart part : parts) {
                for (BakedQuad q : part.getQuads(Direction.UP)) {
                    s = q.materialInfo().sprite();
                }
                // a path's top lies a little below the edge of its block
                for (BakedQuad q : s == null ? part.getQuads(null) : List.<BakedQuad>of()) {
                    s = q.direction() == Direction.UP ? q.materialInfo().sprite() : s;
                }
            }
            top = s = s == null ? particleMaterial().sprite() : s;
        }
        return s;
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
