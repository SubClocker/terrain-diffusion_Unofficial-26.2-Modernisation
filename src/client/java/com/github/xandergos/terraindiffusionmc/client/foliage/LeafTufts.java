package com.github.xandergos.terraindiffusionmc.client.foliage;

import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;

/**
 * Makes a crown shaggy: tilted cards with a ragged round tuft of the block's own leaves, around the
 * middle of each leaf block that shows, moved towards its open sides. As with the grass, a card shows
 * from its front only and the headings go around the compass.
 */
final class LeafTufts {
    /** Cards on a leaf block at 100 % density. */
    static final int CARDS = 4;

    private final DetailLight light = new DetailLight();
    private final DetailQuads.Quad quad = new DetailQuads.Quad();

    /** {@code open}: a bit for each side (by {@link Direction#ordinal}) that shows; {@code size} 1 is tufts up to 1.6 blocks across. */
    void emit(BlockAndTintGetter level, BlockPos pos, int open, int pictures, float density, float size, boolean tinted, DetailQuads out) {
        if (open == 0) return;
        long seed = DetailHash.mix(DetailHash.seed(pos.getX(), pos.getY(), pos.getZ()) ^ 0x5DEECE66DL);
        float wanted = density * CARDS;
        int cards = (int) wanted;
        if (DetailHash.unit(seed, 0) < wanted - cards) cards++;
        if (cards <= 0) return;
        light.prepareTuft(level, pos, open);

        float ox = 0, oy = 0, oz = 0;
        for (Direction d : Direction.values()) {
            if ((open & 1 << d.ordinal()) == 0) continue;
            ox += d.getStepX();
            oy += d.getStepY();
            oz += d.getStepZ();
        }
        float len = Mth.sqrt(ox * ox + oy * oy + oz * oz);
        float out0 = len < 0.5f ? 0f : 0.30f / len;
        float turn = DetailHash.unit(seed, 1) * Mth.TWO_PI;
        DetailQuads.Quad q = quad;
        q.tinted = tinted;
        q.plant = false;
        for (int k = 0; k < cards; k++) {
            int n = 8 + k * 8;
            float heading = turn + k * 2.39996f + 0.5f * DetailHash.signed(seed, n);
            // the card's own axes: right along the heading, up tilted away from the vertical
            float rx = Mth.cos(heading), rz = Mth.sin(heading);
            float tilt = 0.75f * DetailHash.signed(seed, n + 1);
            float ux = -rz * Mth.sin(tilt), uy = Mth.cos(tilt), uz = rx * Mth.sin(tilt);
            // and turned within its plane, so that the leaves do not all lie level
            float roll = 0.55f * DetailHash.signed(seed, n + 2);
            float c = Mth.cos(roll), s = Mth.sin(roll);
            float ax = rx * c + ux * s, ay = uy * s, az = rz * c + uz * s;
            float bx = ux * c - rx * s, by = uy * c, bz = uz * c - rz * s;
            float half = size * (0.88f + 0.24f * DetailHash.unit(seed, n + 3));
            float mx = ox * out0 + 0.13f * DetailHash.signed(seed, n + 4);
            float my = oy * out0 + 0.13f * DetailHash.signed(seed, n + 5);
            float mz = oz * out0 + 0.13f * DetailHash.signed(seed, n + 6);
            // the outer tenth of the picture is empty: leave it out
            float e = 0.90f * half;
            float tone = 0.90f + 0.10f * DetailHash.unit(seed, n + 7);
            int colour = DetailImages.scaled(0xFFFFFF, tone);
            for (int i = 0; i < 4; i++) {
                float sa = i < 2 ? -e : e, sb = i == 0 || i == 3 ? e : -e;
                float x = mx + ax * sa + bx * sb, y = my + ay * sa + by * sb, z = mz + az * sa + bz * sb;
                q.x[i] = 0.5f + x;
                q.y[i] = 0.5f + y;
                q.z[i] = 0.5f + z;
                q.u[i] = i < 2 ? 0.05f : 0.95f;
                q.v[i] = i == 0 || i == 3 ? 0.05f : 0.95f;
                q.colour[i] = colour;
                light.atTuft(x, y, z, open);
                q.light[i] = light.light;
                q.ao[i] = light.ao;
            }
            q.picture = Math.min((int) (DetailHash.unit(seed, 200 + k) * pictures), pictures - 1);
            out.put(q);
        }
    }
}
