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
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import org.jspecify.annotations.Nullable;

import java.util.function.Predicate;

/**
 * Moves the quads of a ground block with the corners of its cube, and gives them the light and the shade
 * of the smooth surface. For one thread; prepared for one block at a time.
 */
final class SmoothFaces implements QuadTransform {
    /**
     * What to paint a block with that grass or the like grows on. Null for any other block.
     *
     * @param other whether the picture of the turf is not the one of the block's own top: snow on grass
     */
    record Turf(TextureAtlasSprite top, int tint, TextureAtlasSprite soil, boolean other) {
    }

    /** From here on, by how deep it lies in the blurred ground, a corner belongs to a pit. */
    private static final float PIT = 110;

    /** Of the eight corners of the cube, by x + 2 y + 4 z: the move, the direction out of the ground, shade, how much the wide ground faces up, light. */
    private final float[] dx = new float[8], dy = new float[8], dz = new float[8];
    private final float[] nx = new float[8], ny = new float[8], nz = new float[8];
    private final float[] shade = new float[8], up = new float[8], hollow = new float[8], block = new float[8], sky = new float[8];
    private final int[] out = new int[SurfaceShape.VALUES];
    private final int[] seen = new int[6];
    private final float[] px = new float[4], py = new float[4], pz = new float[4], w = new float[8];
    private final LeafPicture picture = new LeafPicture();
    private final float[] mx = new float[4], my = new float[4], mz = new float[4], dark = new float[4], shoreline = new float[4];

    private BlockPos pos;
    private CardinalLighting lighting;
    private Predicate<Direction> hidden;
    private boolean rock, leaf;
    /** For a layer on the ground: one over its height. Else 0. */
    private float layer;
    private Turf turf;
    /** The rock of the wall that this soil lies on; null to show the soil. */
    private @Nullable TextureAtlasSprite stone;
    /** 0: as the block has it; 1: turf all over; 2: soil or the wall's rock all over; 3: the wall's rock under the fringe of the turf. By side. */
    private final int[] paint = new int[6];
    private int wear;
    /** Whether the block's top lies a little below the edge of its cube, as a trodden path's: it is drawn level with the ground around it. */
    private boolean low;
    /** Cuts the block's top where other ground reaches over it. */
    final GroundBorder border = new GroundBorder();

    /**
     * Reads the corners of the block at pos, whose cube starts at (x, y, z) from there.
     *
     * @return false if the block is a plain cube
     */
    boolean prepare(SmoothSections s, BlockAndTintGetter level, BlockPos pos, int bits, Predicate<Direction> hidden) {
        this.pos = pos;
        lighting = level.cardinalLighting();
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
                up[i] = hollow[i] = 0;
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
        low = false;
        turf = null;
        stone = null;
        border.clear();
        return moved;
    }

    /**
     * Reads the ground under a layer of snow or a carpet, whose block is pos: it lies on the surface, and snow is as high at a
     * corner as the snow of the blocks around it on the mean.
     *
     * @param storey 0 for one that lies on the ground, 1 for snow on a block full of snow
     * @param under  whether this is a block full of snow with more on it
     * @return false if the ground is a plain cube, and the snow on it even
     */
    boolean prepareLayer(SmoothSections s, BlockAndTintGetter level, BlockPos pos, float height, boolean snow, int storey, boolean under,
                         Predicate<Direction> hidden) {
        this.pos = pos;
        lighting = level.cardinalLighting();
        this.hidden = hidden;
        rock = leaf = false;
        layer = 1 / height;
        boolean moved = false, uneven = false;
        for (int i = 0; i < 8; i++) {
            int x = pos.getX() + (i & 1), y = pos.getY() - storey, z = pos.getZ() + (i >> 2);
            if (!s.corner(x, y, z, out)) {
                // all around it is ground, or none
                java.util.Arrays.fill(out, 0);
                out[4] = out[7] = 1000;
            }
            moved |= (out[0] | out[1] | out[2]) != 0;
            float h = snow ? s.snow(x, y, z) : height;
            // blocks full of snow let no light through: what lies on them is lit from above them
            int light = s.light(level, x, y + (int) h, z);
            if ((i & 2) == 0 && h >= 1) {
                int low = s.light(level, x, y, z);
                light = low == 0 ? light : low;
            }
            read(i, light);
            boolean top = (i & 2) != 0;
            // on level ground snow slopes where it is not of the same height all around
            uneven |= snow && top && Math.abs(under ? Math.min(h, 1) - 1 : h - storey - height) > 1.0e-3f;
            dy[i] += top && !under ? h - storey : top || storey == 1 ? Math.min(h, 1) - storey : 0;
        }
        java.util.Arrays.fill(paint, 0);
        low = false;
        turf = null;
        border.clear();
        return moved || uneven && s.slopes(pos.getX(), pos.getY() - 1 - storey, pos.getZ());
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
        hollow[i] = SurfaceShape.hollow(out[6]);
        block[i] = LightCoordsUtil.smoothBlock(light);
        sky[i] = LightCoordsUtil.smoothSky(light);
    }

    /**
     * The shade in a hollow: none on open ground and in the hollows that single steps leave.
     *
     * @param value the value 6 that {@link SurfaceShape#corner} gives
     */
    static float shade(int value) {
        if (!Minecraft.getInstance().options.ambientOcclusion().get()) {
            return 1;
        }
        float t = Math.clamp((SurfaceShape.hollow(value) - 45) / 200f, 0f, 1f);
        // a tunnel is one single hollow: there only the corners between floor and wall are dark, as the game has it
        int touching = SurfaceShape.touching(value);
        float least = touching <= 4 ? 0.92f : touching == 5 ? 0.8f : touching == 6 ? 0.65f : 0.5f;
        return Math.max(least, 1 - 0.5f * t * (2 - t));
    }

    void low(boolean low) {
        this.low = low;
    }

    /** How much the wider ground at a side of the block faces up, 0 for a wall, 1 for level ground. */
    private float up(int k) {
        return mean(up, k);
    }

    /** The mean of a value at the four corners of a side. */
    private static float mean(float[] v, int k) {
        float sum = 0;
        for (int i = 0; i < 8; i++) {
            int side = k < 2 ? i >> 1 & 1 : k < 4 ? i >> 2 : i & 1;
            if (side == (k & 1)) {
                sum += v[i] / 4;
            }
        }
        return sum;
    }

    /** Whether one of the four upright sides shows. */
    boolean sideShows() {
        return !hidden.test(Direction.NORTH) || !hidden.test(Direction.SOUTH) || !hidden.test(Direction.WEST) || !hidden.test(Direction.EAST);
    }

    /** Whether a side that shows is part of a wall, too steep for turf. */
    boolean wall() {
        for (int k = 2; k < 6; k++) {
            if (!hidden.test(Direction.values()[k]) && Math.abs(up(k)) < GroundPatches.WALL) {
                return true;
            }
        }
        return false;
    }

    /** How far the ground behind the wall lies along x or z: the direction into it, not made of length 1. */
    float inward(boolean alongX) {
        float sum = 0;
        for (int i = 0; i < 8; i++) {
            sum -= alongX ? nx[i] : nz[i];
        }
        return sum;
    }

    /**
     * Chooses for each side whether turf or soil shows: turf where the wider ground is not steep, in patches; under it
     * soil, or the rock of the wall.
     *
     * @param turf  null for soil with no turf over it
     * @param own   whether the turf grows on this block, not on one above it
     */
    void paint(@Nullable Turf turf, boolean own, @Nullable TextureAtlasSprite stone) {
        this.turf = turf;
        this.stone = stone;
        for (int k = 0; k < 6; k++) {
            // in a hole that somebody dug nothing grows on the walls
            if (turf != null && k != 0 && (k == 1 || mean(hollow, k) < PIT) && GroundPatches.grown(pos.getX(), pos.getY(), pos.getZ(), up(k))) {
                paint[k] = 1;
            } else if (own && k > 1 && paint[1] == 1) {
                // the block's own side: soil with the fringe of the turf at its upper edge
                paint[k] = stone != null ? 3 : 0;
            } else {
                paint[k] = stone != null || own && k == 1 || own && k > 1 ? 2 : 0;
            }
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
        for (int i = 0; low && i < 4; i++) {
            if (q.y(i) > 0.9f) {
                q.pos(i, q.x(i), 1, q.z(i));
            }
        }
        boolean piece = border.emitting();
        Direction face = piece ? Direction.UP : q.cullFace() != null ? q.cullFace() : q.lightFace();
        int k = face.ordinal();
        boolean first = !piece && seen[k]++ == 0;
        // the block's own top is turf already
        boolean painted = !piece && paint[k] != 0 && !(k == 1 && paint[k] == 1 && wear == -1 && !turf.other);
        if (painted && !first && paint[k] != 3) {
            // one picture all over in place of the block's own layers
            return false;
        }
        if (painted && first) {
            boolean grown = paint[k] == 1;
            TextureAtlasSprite s = grown ? turf.top : stone != null ? stone : turf.soil;
            for (int i = 0; i < 4; i++) {
                float x = q.x(i), y = q.y(i), z = q.z(i);
                float u = k < 2 ? x : k == 2 ? 1 - x : k == 3 ? x : k == 4 ? z : 1 - z, v = k == 1 ? z : k == 0 ? 1 - z : 1 - y;
                q.uv(i, s.getU(Math.clamp(u, 0f, 1f)), s.getV(Math.clamp(v, 0f, 1f)));
                q.color(i, grown && wear != -1 ? wear | 0xFF000000 : -1);
            }
            q.tintIndex(grown && wear == -1 ? turf.tint : -1);
            q.chunkLayer(ChunkSectionLayer.SOLID);
        }
        if (k == 1 && !piece && border.keep(q)) {
            // drawn in pieces afterwards
            return false;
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
            dark[i] = sum(shade);
            if (!q.emissive()) {
                q.lightmap(i, LightCoordsUtil.smoothPack(Math.round(sum(block)), Math.round(sum(sky))));
            }
        }
        if (leaf) {
            for (int i = 0; i < 4; i++) {
                picture.corner(i, k, q.x(i), q.y(i), q.z(i), px[i], py[i], pz[i], q.u(i), q.v(i));
            }
            if (picture.lay()) {
                for (int i = 0; i < 4; i++) {
                    q.uv(i, picture.u[i], picture.v[i]);
                }
            }
        }
        if (piece) {
            Overlap.widen(px, py, pz);
        }
        // the plane of the quad, by its diagonals
        float ax = px[2] - px[0], ay = py[2] - py[0], az = pz[2] - pz[0], bx = px[3] - px[1], by = py[3] - py[1], bz = pz[3] - pz[1];
        float gx = ay * bz - az * by, gy = az * bx - ax * bz, gz = ax * by - ay * bx;
        float g = (float) Math.sqrt(gx * gx + gy * gy + gz * gz);
        // soil and walls are shaded as round, other rock half by its own faces
        float facets = rock ? 0.1f + 0.45f * SurfaceShape.keeps(Math.round(1000 * up(k))) / 1000f : 0.1f, own = g < 1e-5f ? 0 : facets / g;
        for (int i = 0; i < 4; i++) {
            float x = mx[i] * (1 - facets) + gx * own, y = my[i] * (1 - facets) + gy * own, z = mz[i] * (1 - facets) + gz * own;
            float n = (float) Math.sqrt(x * x + y * y + z * z);
            if (n < 1e-5f) {
                x = face.getStepX();
                y = face.getStepY();
                z = face.getStepZ();
                n = 1;
            }
            q.pos(i, px[i], py[i], pz[i]);
            q.normal(i, x / n, y / n, z / n);
            float bright = q.diffuseShade() ? dark[i] * toward(x, y, z) : dark[i];
            if (apart) {
                data.shade[i] = bright;
                data.light[i] = q.emissive() ? -1 : q.lightmap(i);
            } else if (bright < 1) {
                q.color(i, ARGB.scaleRGB(q.color(i), bright));
            }
        }
        q.cullFace(null);
        q.ambientOcclusion(TriState.FALSE);
        // the renderers would shade it by the nearest side of a cube: each quad of a slope another way
        q.diffuseShade(false);
        q.shadeMode(ShadeMode.VANILLA);
        q.tag(DetailVertexData.GROUND);
        return true;
    }

    /** The game's light from the sides, for a surface that faces any way: that of the sides it faces, by its share of each. */
    private float toward(float x, float y, float z) {
        float ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
        return (ax * lighting.byFace(x > 0 ? Direction.EAST : Direction.WEST) + ay * lighting.byFace(y > 0 ? Direction.UP : Direction.DOWN)
                + az * lighting.byFace(z > 0 ? Direction.SOUTH : Direction.NORTH)) / (ax + ay + az);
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

    /**
     * Draws the water of the blocks beside also in this one, where its side recedes from them or its edge dips: the shore is then where both meet.
     * Its corners lie as high as those of the water they touch.
     */
    void water(SmoothSections s, QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos) {
        if (!s.anyWater()) {
            return;
        }
        boolean moved = false;
        for (int i = 0; i < 8; i++) {
            moved |= dx[i] != 0 || dz[i] != 0 || (i & 2) != 0 && dy[i] < 0;
        }
        if (!moved) {
            return;
        }
        int x = pos.getX(), y = pos.getY(), z = pos.getZ(), light = -1;
        float mean = 0;
        int known = 0;
        for (int i = 0; i < 4; i++) {
            float h = s.waterHeight(x + (i >> 1), y, z + (i == 1 || i == 2 ? 1 : 0));
            shoreline[i] = h;
            if (h > 0) {
                mean += h;
                known++;
            }
        }
        if (known == 0) {
            return;
        }
        mean /= known;
        for (int i = 0; i < 9 && light == -1; i++) {
            int a = x + i % 3 - 1, b = z + i / 3 - 1;
            if (s.waterTop(a, y, b)) {
                light = LightCoordsUtil.getLightCoords(level, new BlockPos(a, y + 1, b));
            }
        }
        if (light == -1) {
            // deep under the surface
            return;
        }
        BlockState water = Fluids.WATER.defaultFluidState().createLegacyBlock();
        FluidModel model = Minecraft.getInstance().getModelManager().getFluidStateModelSet().get(water.getFluidState());
        TextureAtlasSprite sprite = model.stillMaterial().sprite();
        int colour = 0xFF000000 | (model.tintSource() != null ? BiomeColors.getAverageWaterColor(level, pos) : 0xFFFFFF);
        for (int i = 0; i < 4; i++) {
            float u = i < 2 ? 0 : 1, v = i == 0 || i == 3 ? 0 : 1;
            emitter.pos(i, u, (shoreline[i] > 0 ? shoreline[i] : mean) - 0.001f, v);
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
