package com.github.xandergos.terraindiffusionmc.client.foliage;

import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The light on the added quads. Grass takes the smooth light and the ambient occlusion of the block's
 * top face, corner by corner as the game works it out, so blades and ground are lit alike; leaf tufts
 * take the light of the open sides they stick out of.
 */
final class DetailLight {
    private static final Direction[] SIDES = Direction.values();

    private final BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
    /** At the corners (x, z) = (0,0), (1,0), (0,1), (1,1): block light and sky light 0..240, and shade 0..1. */
    private final float[] block = new float[4], sky = new float[4], shade = new float[4];
    /** Of the six sides (leaf tufts). */
    private final float[] sideBlock = new float[6], sideSky = new float[6], sideShade = new float[6];
    private final int[] packed = new int[9];
    private final float[] bright = new float[9];
    private final boolean[] solid = new boolean[9];

    /** Light found by {@link #atGround} and {@link #atTuft}: packed light and shade. */
    int light;
    float ao;

    void prepareGround(BlockAndTintGetter level, BlockPos pos, boolean smooth) {
        if (GroundSurface.get().light(level, pos, block, sky, shade)) return;
        BlockPos.MutableBlockPos p = scratch;
        if (!smooth) {
            p.setWithOffset(pos, Direction.UP);
            int l = LightCoordsUtil.getLightCoords(level, p);
            for (int c = 0; c < 4; c++) {
                block[c] = LightCoordsUtil.smoothBlock(l);
                sky[c] = LightCoordsUtil.smoothSky(l);
                shade[c] = 1f;
            }
            return;
        }
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int i = (dz + 1) * 3 + dx + 1;
                p.set(pos.getX() + dx, pos.getY() + 1, pos.getZ() + dz);
                BlockState s = level.getBlockState(p);
                packed[i] = LightCoordsUtil.getLightCoords(LightCoordsUtil.BrightnessGetter.DEFAULT, level, s, p);
                bright[i] = s.getShadeBrightness(level, p);
                solid[i] = s.isSolidRender();
            }
        }
        for (int c = 0; c < 4; c++) {
            int sx = (c & 1) == 0 ? 3 : 5, sz = c < 2 ? 1 : 7;
            int diagonal = sx + sz - 4;
            // a corner between two walls cannot see the block across it
            if (solid[sx] && solid[sz]) diagonal = sx;
            int l = LightCoordsUtil.smoothBlend(packed[sx], packed[sz], packed[diagonal], packed[4]);
            block[c] = LightCoordsUtil.smoothBlock(l);
            sky[c] = LightCoordsUtil.smoothSky(l);
            shade[c] = 0.25f * (bright[sx] + bright[sz] + bright[diagonal] + bright[4]);
        }
    }

    /** The light at (x, z) of the block's top. */
    void atGround(float x, float z) {
        x = Math.clamp(x, 0f, 1f);
        z = Math.clamp(z, 0f, 1f);
        float a = (1 - x) * (1 - z), b = x * (1 - z), c = (1 - x) * z, d = x * z;
        light = LightCoordsUtil.smoothPack(Math.round(block[0] * a + block[1] * b + block[2] * c + block[3] * d),
                Math.round(sky[0] * a + sky[1] * b + sky[2] * c + sky[3] * d));
        ao = shade[0] * a + shade[1] * b + shade[2] * c + shade[3] * d;
    }

    /** {@code open}: a bit for each side (by {@link Direction#ordinal}) that shows. */
    void prepareTuft(BlockAndTintGetter level, BlockPos pos, int open) {
        CardinalLighting lighting = level.cardinalLighting();
        for (Direction d : SIDES) {
            int i = d.ordinal();
            if ((open & 1 << i) == 0) continue;
            scratch.setWithOffset(pos, d);
            int l = LightCoordsUtil.getLightCoords(level, scratch);
            sideBlock[i] = LightCoordsUtil.smoothBlock(l);
            sideSky[i] = LightCoordsUtil.smoothSky(l);
            sideShade[i] = lighting.byFace(d) / lighting.up();
        }
    }

    /** The light at a point of a leaf tuft, from the block's middle: the open sides it lies towards count most. */
    void atTuft(float dx, float dy, float dz, int open) {
        float sum = 0, b = 0, s = 0, f = 0;
        for (Direction d : SIDES) {
            int i = d.ordinal();
            if ((open & 1 << i) == 0) continue;
            float w = d.getStepX() * dx + d.getStepY() * dy + d.getStepZ() * dz;
            w = 0.04f + (w > 0 ? w * w : 0f);
            sum += w;
            b += w * sideBlock[i];
            s += w * sideSky[i];
            f += w * sideShade[i];
        }
        light = LightCoordsUtil.smoothPack(Math.round(b / sum), Math.round(s / sum));
        ao = f / sum;
    }
}
