package com.github.xandergos.terraindiffusionmc.client.foliage;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.ShadeMode;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;

/**
 * A stair, a slab, a path or tilled ground with snow drawn on it in winter ({@link SnowCaps}). The world does not know of
 * it: no block, no outline, no collision. It lies where the sky is open, not beside a chimney or a lamp, and not where
 * something stands on the block (crops stick out of it).
 */
final class SnowCapModel extends WrapperBlockStateModel {
    /** What snow can be drawn on, with the heights of its top by quarters: emptied and filled when models are made. */
    private static final ConcurrentHashMap<BlockState, Integer> TOPS = new ConcurrentHashMap<>();
    /** Light of lamps and fires (of 15) at which roofs, about two blocks from them, and the ground are bare. */
    private static final int LAMP_ON_ROOF = 13, LAMP_ON_GROUND = 10;
    /** Sky light that a path keeps under trees. */
    private static final int UNDER_TREES = 13;
    /** Faces drawn since the start, and blocks that have some (for measurements). */
    static final LongAdder FACES = new LongAdder(), BLOCKS = new LongAdder();

    private static final class Work {
        final DetailLight light = new DetailLight();
        final BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(), n = new BlockPos.MutableBlockPos();
    }

    private static final ThreadLocal<Work> WORK = ThreadLocal.withInitial(Work::new);

    private final TextureAtlasSprite picture;
    private final SnowCaps.Kind kind;
    private final int tops;

    private SnowCapModel(BlockStateModel wrapped, TextureAtlasSprite picture, SnowCaps.Kind kind, int tops) {
        super(wrapped);
        this.picture = picture;
        this.kind = kind;
        this.tops = tops;
    }

    /** All models are about to be made anew. */
    static void forget() {
        TOPS.clear();
    }

    /** The model with snow in winter, or the model itself where its outline is not the usual one of such a block. */
    static BlockStateModel wrap(BlockStateModel model, BlockState state, SnowCaps.Kind kind, List<BlockStateModelPart> parts, TextureAtlasSprite snow) {
        int tops = SnowCaps.tops(state, kind);
        if (snow == null || !usual(parts, tops)) return model;
        TOPS.put(state, tops);
        return new SnowCapModel(model, snow, kind, tops);
    }

    /** Whether a model has the outline its block should have: nothing stands out of it, and its top is whole. */
    static boolean usual(List<BlockStateModelPart> parts, int tops) {
        float[] whole = new float[4];
        for (BlockStateModelPart part : parts) {
            for (int d = 0; d <= 6; d++) {
                for (BakedQuad q : part.getQuads(d == 6 ? null : Direction.values()[d])) {
                    float x0 = 2, x1 = -1, z0 = 2, z1 = -1, y0 = 2, y1 = -1;
                    for (int i = 0; i < 4; i++) {
                        Vector3fc v = q.position(i);
                        x0 = Math.min(x0, v.x());
                        x1 = Math.max(x1, v.x());
                        y0 = Math.min(y0, v.y());
                        y1 = Math.max(y1, v.y());
                        z0 = Math.min(z0, v.z());
                        z1 = Math.max(z1, v.z());
                    }
                    final float e = 0.01f;
                    if (x0 < -e || z0 < -e || y0 < -e || x1 > 1 + e || z1 > 1 + e) return false;
                    float over = 0;   // the highest top it touches
                    for (int c = 0; c < 4; c++) {
                        float wide = Math.min(x1, 0.5f * (c & 1) + 0.5f) - Math.max(x0, 0.5f * (c & 1));
                        float deep = Math.min(z1, 0.5f * (c >> 1) + 0.5f) - Math.max(z0, 0.5f * (c >> 1));
                        if (wide < -e || deep < -e) continue;
                        float top = SnowCaps.top(tops, c) / 16f;
                        over = Math.max(over, top);
                        if (wide <= e || deep <= e) continue;
                        if (y1 > top + e) return false;
                        if (y0 > top - e) whole[c] += wide * deep;
                    }
                    if (y1 > over + e) return false;
                }
            }
        }
        // (a layer over another counts twice: that is no less whole)
        for (float w : whole) if (w < 0.24f) return false;
        return true;
    }

    // ------------------------------------------------------------------ in the world

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                          Predicate<Direction> cullTest) {
        super.emitQuads(emitter, level, pos, state, random, cullTest);
        if (!FoliageDetail.options().roofSnow() || !FoliageDetail.building(level)) return;
        int most = WinterSections.at(pos, kind.ordinal());
        if (most == 0) return;
        Work w = WORK.get();
        int deep = deep(level, pos, state, kind, most, w.p);
        if (deep == 0) return;
        w.light.prepareGround(level, pos, Minecraft.getInstance().options.ambientOcclusion().get());
        BLOCKS.increment();
        SnowCaps.draw(tops, deep, (side, quarter) -> covers(level, pos, side, quarter, w), (side, x0, y0, z0, x1, y1, z1) ->
                face(emitter, w.light, side, x0 / 16f, y0 / 16f, z0 / 16f, x1 / 16f, y1 / 16f, z1 / 16f));
    }

    /** Pixels of snow on a block. */
    private static int deep(BlockAndTintGetter level, BlockPos pos, BlockState state, SnowCaps.Kind kind, int most, BlockPos.MutableBlockPos p) {
        if (most == 0) return 0;
        BlockState over = level.getBlockState(p.setWithOffset(pos, Direction.UP));
        boolean ground = kind == SnowCaps.Kind.GROUND;
        if (!over.isAir() && (!ground || over.is(Blocks.SNOW) || !over.getFluidState().isEmpty() || !over.getCollisionShape(level, p).isEmpty())) return 0;
        if (ground && SmoothTerrain.mode() != SmoothTerrain.Mode.OFF) return 0;   // drawn at another height there
        int light = LightCoordsUtil.getLightCoords(level, p);
        if (LightCoordsUtil.smoothSky(light) < 16 * (ground ? UNDER_TREES : 15)
                || LightCoordsUtil.smoothBlock(light) >= 16 * (ground ? LAMP_ON_GROUND : LAMP_ON_ROOF)) return 0;
        if (kind == SnowCaps.Kind.STAIRS) {
            // two blocks up for one across, or a wall: nothing stays
            Direction back = state.getValue(StairBlock.FACING);
            int x = pos.getX() + back.getStepX(), z = pos.getZ() + back.getStepZ();
            if (level.getBlockState(p.set(x, pos.getY() + 1, z)).isSolidRender() && !level.getBlockState(p.set(x, pos.getY() + 2, z)).isAir()) return 0;
        }
        return ground ? most : walked(level, pos, state, kind, p) ? Math.min(SnowCaps.WALKED, most) : most;
    }

    /** Whether a slab or stair is a step of a street, not of a roof: it lies on the ground, and one walks onto it from a whole block. */
    private static boolean walked(BlockAndTintGetter level, BlockPos pos, BlockState state, SnowCaps.Kind kind, BlockPos.MutableBlockPos p) {
        if (!level.getBlockState(p.setWithOffset(pos, Direction.DOWN)).isSolidRender()) return false;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (kind == SnowCaps.Kind.STAIRS && d != state.getValue(StairBlock.FACING).getOpposite()) continue;
            if (!level.getBlockState(p.setWithOffset(pos, d)).isAir()) continue;
            BlockState foot = level.getBlockState(p.set(pos.getX() + d.getStepX(), pos.getY() - 1, pos.getZ() + d.getStepZ()));
            if (foot.isSolidRender() || TOPS.containsKey(foot) && SnowCaps.kind(foot) == SnowCaps.Kind.GROUND) return true;
        }
        return false;
    }

    /** How high the block on a side hides the edge of the snow beside one of its quarters (pixels over this block's floor). */
    private static int covers(BlockAndTintGetter level, BlockPos pos, Direction side, int quarter, Work w) {
        BlockPos.MutableBlockPos n = w.n.setWithOffset(pos, side);
        BlockState s = level.getBlockState(n);
        if (s.isAir()) return 0;
        if (s.is(Blocks.SNOW)) return 2 * s.getValue(SnowLayerBlock.LAYERS);
        int beside = quarter ^ (side.getAxis() == Direction.Axis.X ? 1 : 2);
        Integer tops = TOPS.get(s);
        if (tops != null) {
            SnowCaps.Kind k = SnowCaps.kind(s);
            return SnowCaps.top(tops, beside) + deep(level, n, s, k, WinterSections.beside(n, k.ordinal()), w.p);
        }
        if (!s.isSolidRender()) return 0;
        BlockState over = level.getBlockState(w.p.setWithOffset(n, Direction.UP));
        if (over.is(Blocks.SNOW)) return 16 + 2 * over.getValue(SnowLayerBlock.LAYERS);
        tops = TOPS.get(over);
        return tops != null ? 16 + SnowCaps.top(tops, beside) : over.isSolidRender() ? 32 : 16;
    }

    private void face(QuadEmitter e, DetailLight light, Direction side, float x0, float y0, float z0, float x1, float y1, float z1) {
        boolean apart = DetailVertexData.available();
        DetailVertexData data = apart ? DetailVertexData.ofThread() : null;
        // corners in the order top left, bottom left, bottom right, top right, as seen from the front
        for (int i = 0; i < 4; i++) {
            boolean right = i >= 2, low = i == 1 || i == 2;
            float x, y, z;
            if (side == Direction.UP) {
                x = right ? x1 : x0;
                y = y1;
                z = low ? z1 : z0;
                e.uv(i, picture.getU(x), picture.getV(z));
            } else {
                boolean turned = side == Direction.NORTH || side == Direction.EAST;   // seen from the front the coordinate falls to the right
                x = side.getAxis() == Direction.Axis.X ? x0 : right != turned ? x1 : x0;
                z = side.getAxis() == Direction.Axis.Z ? z0 : right != turned ? z1 : z0;
                y = low ? y0 : y1;
                e.uv(i, picture.getU(side.getAxis() == Direction.Axis.X ? z : x), picture.getV(low ? y1 - y0 : 0f));
            }
            light.atGround(x, z);
            e.pos(i, x, y, z);
            e.color(i, 0xFF000000 | (apart ? 0xFFFFFF : DetailImages.scaled(0xFFFFFF, light.ao)));
            e.lightmap(i, light.light);
            if (apart) data.shade[i] = light.ao;
        }
        e.tintIndex(-1);
        e.cullFace(null);
        e.chunkLayer(ChunkSectionLayer.SOLID);
        e.ambientOcclusion(TriState.FALSE);   // it is in the colour, or handed to Sodium
        e.diffuseShade(true);
        e.shadeMode(ShadeMode.VANILLA);
        e.tag(DetailVertexData.TUFT);
        e.emit();
        FACES.increment();
    }

    /** The quads depend on the place: nothing to share between blocks. */
    @Override
    public @Nullable Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return null;
    }
}
