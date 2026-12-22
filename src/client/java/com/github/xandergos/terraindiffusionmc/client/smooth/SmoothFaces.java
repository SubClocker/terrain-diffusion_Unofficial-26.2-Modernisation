package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.client.foliage.DetailVertexData;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothCells;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceShape;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadTransform;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.ShadeMode;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

import java.util.function.Predicate;

/**
 * Moves the quads of a ground block with the corners of its cube, and gives them the light and the shade
 * of the smooth surface. For one thread; prepared for one block at a time.
 */
final class SmoothFaces implements QuadTransform {
    /** Water fills its block to here. */
    private static final float WATER = 8f / 9f;

    /** What to paint a block with that grass or the like grows on. Null for any other block. */
    record Turf(TextureAtlasSprite top, int tint, TextureAtlasSprite soil) {
    }

    /** Of the eight corners of the cube, by x + 2 y + 4 z: the move, the direction out of the ground, shade, how much the wide ground faces up, light. */
    private final float[] dx = new float[8], dy = new float[8], dz = new float[8];
    private final float[] nx = new float[8], ny = new float[8], nz = new float[8];
    private final float[] shade = new float[8], up = new float[8], block = new float[8], sky = new float[8];
    private final int[] out = new int[SurfaceShape.VALUES];
    private final int[] seen = new int[6];
    private final float[] px = new float[4], py = new float[4], pz = new float[4], w = new float[8];
    private final float[] mx = new float[4], my = new float[4], mz = new float[4];

    private BlockPos pos;
    private Predicate<Direction> hidden;
    private boolean rock, leaf;
    /** For a layer on the ground: one over its height. Else 0. */
    private float layer;
    private Turf turf;
    /** 0: as the block has it; 1: turf all over; 2: soil all over. By side. */
    private final int[] paint = new int[6];
    private int wear;

    /**
     * Reads the corners of the block at pos, whose cube starts at (x, y, z) from there.
     *
     * @return false if the block is a plain cube
     */
    boolean prepare(SmoothSections s, BlockAndTintGetter level, BlockPos pos, int bits, Predicate<Direction> hidden) {
        this.pos = pos;
        this.hidden = hidden;
        rock = (bits & SmoothCells.ROCK) != 0;
        leaf = (bits & SmoothCells.LEAF) != 0;
        layer = 0;
        boolean moved = false;
        for (int i = 0; i < 8; i++) {
            int x = pos.getX() + (i & 1), y = pos.getY() + (i >> 1 & 1), z = pos.getZ() + (i >> 2);
            if (!(leaf ? s.leafCorner(x, y, z, out) : s.corner(x, y, z, out))) {
                dx[i] = dy[i] = dz[i] = 0;
                nx[i] = ny[i] = nz[i] = 0;
                // inside: seen only through the holes of leaves
                shade[i] = leaf ? 0.6f : 1;
                up[i] = 0;
                int l = leaf ? s.light(level, x, y, z) : 0;
                block[i] = LightCoordsUtil.smoothBlock(l);
                sky[i] = LightCoordsUtil.smoothSky(l);
                continue;
            }
            moved |= (out[0] | out[1] | out[2]) != 0;
            read(i, s.light(level, x, y, z));
        }
        java.util.Arrays.fill(seen, 0);
        java.util.Arrays.fill(paint, 0);
        turf = null;
        return moved;
    }

    /**
     * Reads the ground under a layer of snow or a carpet, whose block is pos: it lies on the surface, and snow is as high at a
     * corner as the snow of the blocks around it on the mean.
     *
     * @return false if the ground is a plain cube
     */
    boolean prepareLayer(SmoothSections s, BlockAndTintGetter level, BlockPos pos, float height, boolean snow, Predicate<Direction> hidden) {
        this.pos = pos;
        this.hidden = hidden;
        rock = leaf = false;
        layer = 1 / height;
        boolean moved = false;
        for (int i = 0; i < 8; i++) {
            int x = pos.getX() + (i & 1), y = pos.getY(), z = pos.getZ() + (i >> 2);
            if (!s.corner(x, y, z, out)) {
                // all around it is ground, or none
                java.util.Arrays.fill(out, 0);
                out[4] = out[7] = 1000;
            }
            moved |= (out[0] | out[1] | out[2]) != 0;
            read(i, s.light(level, x, y, z));
            if ((i & 2) != 0) {
                dy[i] += snow ? s.snow(x, y, z) : height;
            }
        }
        java.util.Arrays.fill(paint, 0);
        turf = null;
        return moved;
    }

    private void read(int i, int light) {
        dx[i] = out[0] / (float) SurfaceShape.UNIT;
        dy[i] = out[1] / (float) SurfaceShape.UNIT;
        dz[i] = out[2] / (float) SurfaceShape.UNIT;
        nx[i] = out[3] / 1000f;
        ny[i] = out[4] / 1000f;
        nz[i] = out[5] / 1000f;
        shade[i] = shade(out[6]);
        up[i] = out[7] / 1000f;
        block[i] = LightCoordsUtil.smoothBlock(light);
        sky[i] = LightCoordsUtil.smoothSky(light);
    }

    /** The shade in a hollow: none on open ground and in the hollows that single steps leave. */
    static float shade(int hollow) {
        if (!Minecraft.getInstance().options.ambientOcclusion().get()) {
            return 1;
        }
        float t = Math.clamp((hollow - 45) / 200f, 0f, 1f);
        return 1 - 0.5f * t * (2 - t);
    }

    /** Chooses for each side whether turf or soil shows: turf where the wider ground is not steep, in patches. */
    void paint(Turf turf, boolean soilOnly) {
        this.turf = turf;
        for (int k = 0; k < 6; k++) {
            float sum = 0;
            for (int i = 0; i < 8; i++) {
                int side = k < 2 ? i >> 1 & 1 : k < 4 ? i >> 2 : i & 1;
                if (side == (k & 1)) {
                    sum += up[i] / 4;
                }
            }
            boolean grown = GroundPatches.grown(pos.getX(), pos.getY(), pos.getZ(), sum);
            paint[k] = grown ? 1 : soilOnly ? 0 : 2;
        }
    }

    /** The colour of turf that this block, soil under it, wears: 0xRRGGBB. */
    void wear(int colour) {
        wear = colour;
    }

    @Override
    public boolean transform(MutableQuadView q) {
        int tag = q.tag();
        if (leaf && tag == DetailVertexData.TUFT) {
            for (int i = 0; i < 4; i++) {
                weigh(q.x(i), q.y(i), q.z(i));
                q.pos(i, q.x(i) + sum(dx), q.y(i) + sum(dy), q.z(i) + sum(dz));
            }
            return true;
        }
        if (tag == DetailVertexData.PLANT || tag == DetailVertexData.TUFT) {
            return true;
        }
        if (q.cullFace() != null && hidden.test(q.cullFace())) {
            // the renderer asks this too, but only after the quad has lost its face here
            return false;
        }
        Direction face = q.cullFace() != null ? q.cullFace() : q.lightFace();
        int k = face.ordinal();
        boolean first = seen[k]++ == 0;
        if (turf != null && paint[k] != 0 && !(k == 1 && paint[k] == 1 && wear == -1)) {
            // one picture all over in place of the block's own layers
            if (!first) {
                return false;
            }
            boolean grown = paint[k] == 1;
            TextureAtlasSprite s = grown ? turf.top : turf.soil;
            for (int i = 0; i < 4; i++) {
                float x = q.x(i), y = q.y(i), z = q.z(i);
                float u = k < 2 ? x : k == 2 ? 1 - x : k == 3 ? x : k == 4 ? z : 1 - z, v = k == 1 ? z : k == 0 ? 1 - z : 1 - y;
                q.uv(i, s.getU(Math.clamp(u, 0f, 1f)), s.getV(Math.clamp(v, 0f, 1f)));
                q.color(i, grown && wear != -1 ? wear | 0xFF000000 : -1);
            }
            q.tintIndex(grown && wear == -1 ? turf.tint : -1);
            q.chunkLayer(ChunkSectionLayer.SOLID);
        }
        boolean apart = DetailVertexData.available();
        DetailVertexData data = apart ? DetailVertexData.ofThread() : null;
        for (int i = 0; i < 4; i++) {
            weigh(q.x(i), layer == 0 ? q.y(i) : q.y(i) * layer, q.z(i));
            px[i] = q.x(i) + sum(dx);
            py[i] = (layer == 0 ? q.y(i) : 0) + sum(dy);
            pz[i] = q.z(i) + sum(dz);
            mx[i] = sum(nx);
            my[i] = sum(ny);
            mz[i] = sum(nz);
            float dark = sum(shade);
            if (apart) {
                data.shade[i] = dark;
            } else if (dark < 1) {
                q.color(i, ARGB.scaleRGB(q.color(i), dark));
            }
            if (!q.emissive()) {
                q.lightmap(i, LightCoordsUtil.smoothPack(Math.round(sum(block)), Math.round(sum(sky))));
            }
        }
        // the plane of the quad, by its diagonals
        float ax = px[2] - px[0], ay = py[2] - py[0], az = pz[2] - pz[0], bx = px[3] - px[1], by = py[3] - py[1], bz = pz[3] - pz[1];
        float gx = ay * bz - az * by, gy = az * bx - ax * bz, gz = ax * by - ay * bx;
        float g = (float) Math.sqrt(gx * gx + gy * gy + gz * gz);
        // soil is shaded as round, rock half by its own faces
        float own = g < 1e-5f ? 0 : (rock ? 0.55f : 0.1f) / g;
        for (int i = 0; i < 4; i++) {
            float x = mx[i] * (rock ? 0.45f : 0.9f) + gx * own, y = my[i] * (rock ? 0.45f : 0.9f) + gy * own, z = mz[i] * (rock ? 0.45f : 0.9f) + gz * own;
            float n = (float) Math.sqrt(x * x + y * y + z * z);
            if (n < 1e-5f) {
                x = face.getStepX();
                y = face.getStepY();
                z = face.getStepZ();
                n = 1;
            }
            q.pos(i, px[i], py[i], pz[i]);
            q.normal(i, x / n, y / n, z / n);
        }
        q.cullFace(null);
        q.ambientOcclusion(TriState.FALSE);
        q.shadeMode(ShadeMode.VANILLA);
        q.tag(DetailVertexData.GROUND);
        return true;
    }

    /** How much each corner of the cube counts at a point in it. */
    private void weigh(float x, float y, float z) {
        x = Math.clamp(x, 0f, 1f);
        y = Math.clamp(y, 0f, 1f);
        z = Math.clamp(z, 0f, 1f);
        for (int i = 0; i < 8; i++) {
            w[i] = ((i & 1) == 0 ? 1 - x : x) * ((i & 2) == 0 ? 1 - y : y) * ((i & 4) == 0 ? 1 - z : z);
        }
    }

    private float sum(float[] v) {
        float s = 0;
        for (int i = 0; i < 8; i++) {
            if (w[i] != 0) {
                s += w[i] * v[i];
            }
        }
        return s;
    }

    /** Draws the water of the blocks beside also in this one, where its ground dips below it: the shore is then where both meet. */
    void water(SmoothSections s, QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos) {
        if (Math.min(Math.min(dy[2], dy[3]), Math.min(dy[6], dy[7])) >= WATER - 1 || !s.anyWater()) {
            return;
        }
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        boolean near = false;
        for (int a = -2; a <= 2 && !near; a++) {
            for (int b = -2; b <= 2 && !near; b++) {
                near = s.waterTop(x + a, y, z + b);
            }
        }
        if (!near) {
            return;
        }
        BlockState water = Fluids.WATER.defaultFluidState().createLegacyBlock();
        FluidModel model = Minecraft.getInstance().getModelManager().getFluidStateModelSet().get(water.getFluidState());
        TextureAtlasSprite sprite = model.stillMaterial().sprite();
        int colour = 0xFF000000 | (model.tintSource() != null ? BiomeColors.getAverageWaterColor(level, pos) : 0xFFFFFF);
        BlockPos above = pos.above();
        int light = LightCoordsUtil.getLightCoords(level, above);
        for (int i = 0; i < 4; i++) {
            float u = i < 2 ? 0 : 1, v = i == 0 || i == 3 ? 0 : 1;
            emitter.pos(i, u, WATER - 0.001f, v);
            emitter.uv(i, sprite.getU(u), sprite.getV(v));
            emitter.color(i, colour);
            emitter.lightmap(i, light);
            emitter.normal(i, 0, 1, 0);
        }
        emitter.cullFace(null);
        emitter.tintIndex(-1);
        emitter.chunkLayer(ChunkSectionLayer.TRANSLUCENT);
        emitter.ambientOcclusion(TriState.FALSE);
        emitter.diffuseShade(false);
        emitter.shadeMode(ShadeMode.VANILLA);
        emitter.tag(DetailVertexData.WATER);
        emitter.emit();
    }
}
