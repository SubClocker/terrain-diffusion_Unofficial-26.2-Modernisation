package com.github.xandergos.terraindiffusionmc.client.foliage;

import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import org.joml.Vector3f;

/**
 * Stands short grass on the top of a ground block: a few upright cards with blades on them, each with
 * its own place, heading, height and lean, all from the block's position. A card shows from its front
 * only; their headings go around the compass, so from every side about half of them show, and not the
 * same ones: as full as crossed pairs drawn from both sides, at half the quads.
 *
 * <p>Where the ground ends (a lower neighbour) cards stop at the edge, and one more leans out over it.
 */
final class GrassCards {
    /** Cards on a block at 100 % density. */
    static final int CARDS = 6;
    /** What the shortest blade shows above the snow, at least: three texels of the game's own textures. */
    private static final float CLEAR = 3f / 16f;
    private static final Direction[] EDGES = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

    private final DetailLight light = new DetailLight();
    private final DetailQuads.Quad quad = new DetailQuads.Quad();
    private final BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
    private final Vector3f normal = new Vector3f();
    private final float[] piece = new float[2];

    /**
     * How the blades of one block look.
     *
     * @param pictures how many pictures of blades there are, each with {@link DetailImages#ROWS} rows
     * @param density  cards as a share of {@link #CARDS}, thinned by distance already
     * @param height   blade height as a share of the painted one (at most half a block)
     * @param tinted   whether the block's biome colour applies
     * @param root     colour at the root, multiplied in (0xRRGGBB)
     * @param tip      the same at the tip
     * @param fringe   whether edges get a card leaning over them
     * @param snow     how deep the blades stand in snow (blocks); with it the pictures are {@link DetailImages.Blades#STALKS}
     */
    record Look(int pictures, float density, float height, boolean tinted, int root, int tip, boolean fringe, float snow) {
    }

    void emit(BlockAndTintGetter level, BlockPos pos, Look look, boolean smoothLight, DetailQuads out) {
        long seed = DetailHash.seed(pos.getX(), pos.getY(), pos.getZ());
        float wanted = look.density() * CARDS;
        // the last card is there by chance, so that density changes smoothly over the ground
        int cards = (int) wanted;
        if (DetailHash.unit(seed, 0) < wanted - cards) cards++;
        if (cards <= 0) return;

        GroundSurface ground = GroundSurface.get();
        light.prepareGround(level, pos, smoothLight);
        int open = 0;
        for (int i = 0; i < 4; i++) if (!ground.continues(level, pos, scratch, EDGES[i])) open |= 1 << i;

        float turn = DetailHash.unit(seed, 1) * Mth.TWO_PI;
        // tufts: neighbouring blocks share a patch of taller or shorter grass
        float patch = patch(pos.getX(), pos.getZ());
        for (int k = 0; k < cards; k++) {
            int n = 8 + k * 8;
            // headings by the golden angle: any number of cards goes evenly around
            float heading = turn + k * 2.39996f + 0.35f * DetailHash.signed(seed, n);
            float along = Mth.cos(heading), across = Mth.sin(heading);
            // places spread over the whole block, up to its edge, or bare spots would sit where four blocks meet:
            // a low-discrepancy pair, each card pushed off it a little
            float cx = frac(DetailHash.unit(seed, 2) + k * 0.75488f + 0.12f * DetailHash.signed(seed, n + 6));
            float cz = frac(DetailHash.unit(seed, 3) + k * 0.56984f + 0.12f * DetailHash.signed(seed, n + 7));
            float height = look.height() * (0.78f + 0.36f * DetailHash.unit(seed, n + 1)) * patch;
            // out of snow every blade stands clearly, or the card is left out: tips alone would lie on it as dashes
            if (look.snow() > 0f && height / DetailImages.ROWS * DetailImages.Blades.STALKS.shortest() < look.snow() + CLEAR) continue;
            float leanX = 0.10f * DetailHash.signed(seed, n + 2), leanZ = 0.10f * DetailHash.signed(seed, n + 3);
            card(level, pos, ground, look, out, open, cx, cz, along, across, 0.5f, 0f, height, leanX, leanZ,
                    DetailHash.unit(seed, n + 4), 0.90f + 0.10f * DetailHash.unit(seed, n + 5));
        }
        if (!look.fringe() || open == 0) return;
        for (int i = 0; i < 4; i++) {
            if ((open & 1 << i) == 0) continue;
            int n = 100 + i * 8;
            if (DetailHash.unit(seed, n) > look.density() * 1.2f) continue;
            Direction d = EDGES[i];
            float inset = 0.505f;
            float reach = look.height() * (0.05f + 0.13f * DetailHash.unit(seed, n + 2));
            float drop = 0.05f + 0.11f * DetailHash.unit(seed, n + 1);
            // rooted just below the edge and rising past it, its front to the outside: it hides the edge's straight line
            card(level, pos, ground, look, out, 0, 0.5f + d.getStepX() * inset, 0.5f + d.getStepZ() * inset,
                    d.getStepZ(), -d.getStepX(), 0.5f, drop, look.height() * (0.60f + 0.25f * DetailHash.unit(seed, n + 3)) + 1.4f * drop,
                    d.getStepX() * reach, d.getStepZ() * reach, DetailHash.unit(seed, n + 4), 0.95f);
            // and blades bent over it, their front upwards, for the view from above
            inset = 0.34f;
            reach = 0.30f + 0.16f * look.height() * DetailHash.unit(seed, n + 5);
            card(level, pos, ground, look, out, 0, 0.5f + d.getStepX() * inset, 0.5f + d.getStepZ() * inset,
                    -d.getStepZ(), d.getStepX(), 0.5f, 0f, 0.20f + 0.12f * DetailHash.unit(seed, n + 6),
                    d.getStepX() * reach, d.getStepZ() * reach, DetailHash.unit(seed, n + 7), 1f);
        }
    }

    /** One card: its foot on the ground along (along, across) through (cx, cz), its top moved by the lean. */
    private void card(BlockAndTintGetter level, BlockPos pos, GroundSurface ground, Look look, DetailQuads out, int open,
                      float cx, float cz, float along, float across, float half, float drop, float height, float leanX, float leanZ,
                      float pick, float tone) {
        float from = -half, to = half;
        // the foot must stay on the ground: cut the card where the ground ends
        if (open != 0) {
            piece[0] = from;
            piece[1] = to;
            if ((open & 1) != 0) clip(piece, cz, across, 0.02f, false);
            if ((open & 2) != 0) clip(piece, cz, across, 0.98f, true);
            if ((open & 4) != 0) clip(piece, cx, along, 0.02f, false);
            if ((open & 8) != 0) clip(piece, cx, along, 0.98f, true);
            from = piece[0];
            to = piece[1];
            if (to - from < 0.12f) return;
        }
        float x0 = cx + from * along, z0 = cz + from * across, x1 = cx + to * along, z1 = cz + to * across;
        if (!ground.carries(level, pos, x0, z0) || !ground.carries(level, pos, x1, z1)) return;
        int variant = Math.min((int) (pick * look.pictures() * DetailImages.ROWS), look.pictures() * DetailImages.ROWS - 1);
        int row = variant % DetailImages.ROWS;
        DetailQuads.Quad q = quad;
        q.picture = variant / DetailImages.ROWS;
        q.tinted = look.tinted();
        q.plant = true;
        float u0 = 0.5f + from, u1 = 0.5f + to;
        foot(level, pos, ground, 0, 1, x0, z0, drop, height, leanX, leanZ);
        foot(level, pos, ground, 3, 2, x1, z1, drop, height, leanX, leanZ);
        q.u[0] = q.u[1] = u0;
        q.u[2] = q.u[3] = u1;
        // a hair inside its row, so that the row above never shows as a line under the roots
        float v0 = (float) row / DetailImages.ROWS + 0.002f, v1 = (row + 1f) / DetailImages.ROWS - 0.002f;
        q.v[0] = q.v[3] = v0;
        q.v[1] = q.v[2] = v1;
        int root = DetailImages.scaled(look.root(), tone), tip = DetailImages.scaled(look.tip(), tone);
        q.colour[0] = q.colour[3] = tip;
        q.colour[1] = q.colour[2] = root;
        out.put(q);
    }

    private void foot(BlockAndTintGetter level, BlockPos pos, GroundSurface ground, int top, int bottom, float x, float z,
                      float drop, float height, float leanX, float leanZ) {
        DetailQuads.Quad q = quad;
        float y = ground.height(level, pos, x, z) - drop;
        ground.normal(level, pos, x, z, normal);
        q.x[bottom] = x - 0.01f * normal.x;
        q.y[bottom] = y - 0.01f;
        q.z[bottom] = z - 0.01f * normal.z;
        // grass grows upwards, a little out of the slope
        float up = height / DetailImages.ROWS;
        q.x[top] = x + leanX + 0.4f * up * normal.x;
        q.y[top] = y + up * (0.6f + 0.4f * normal.y) - 0.5f * (leanX * leanX + leanZ * leanZ);
        q.z[top] = z + leanZ + 0.4f * up * normal.z;
        light.atGround(x, z);
        q.light[top] = q.light[bottom] = light.light;
        q.ao[top] = q.ao[bottom] = light.ao;
    }

    /** Cuts the piece r[0]..r[1] of the line centre + t * step to the side of limit that is allowed. */
    private static void clip(float[] r, float centre, float step, float limit, boolean below) {
        if (Math.abs(step) < 1e-4f) return;
        float t = (limit - centre) / step;
        if (step > 0 == below) r[1] = Math.min(r[1], t);
        else r[0] = Math.max(r[0], t);
    }

    private static float frac(float v) {
        return v - (float) Math.floor(v);
    }

    /** Height of the grass over patches a few blocks wide, about 0.72 to 1.2. */
    private static float patch(int x, int z) {
        // in double: far from the origin a float has steps wider than a tuft
        double px = x / 5.3, pz = z / 5.3;
        int xi = Mth.floor(px), zi = Mth.floor(pz);
        float fx = (float) (px - xi), fz = (float) (pz - zi);
        fx = fx * fx * (3 - 2 * fx);
        fz = fz * fz * (3 - 2 * fz);
        float a = corner(xi, zi), b = corner(xi + 1, zi), c = corner(xi, zi + 1), d = corner(xi + 1, zi + 1);
        return 0.72f + 0.48f * (a + (b - a) * fx + (c - a) * fz + (a - b - c + d) * fx * fz);
    }

    private static float corner(int x, int z) {
        return DetailHash.unit(DetailHash.seed(x, 911, z), 0);
    }
}
