package com.github.xandergos.terraindiffusionmc.client.smooth;

import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;

/**
 * The top of a ground block that other ground lies beside, cut along a line of teeth: grass creeps over sand and sand over rock,
 * where the pictures of blocks would meet in a straight line. The pictures are the ones of the resource pack; the
 * teeth follow its pixels. For one thread and one block at a time.
 */
final class GroundBorder {
    /** The sides, north, south, west and east. */
    static final int[] X = {0, 0, -1, 1}, Z = {-1, 1, 0, 0};
    /** Pixels along a block. */
    private static final int N = 16, TEETH = 4;
    /** How far the pieces reach over each other and over the edge of the block: where they only touch, single pixels stay open. */
    private static final float OVER = 0.002f;

    private final @Nullable TextureAtlasSprite[] sprite = new TextureAtlasSprite[4];
    private final int[] colour = new int[4], rank = new int[4];
    private int sides;
    /** Of the whole top, which pixels belong to each side, and last which are left to the block: a row along x for each z. */
    private final int[][] rows = new int[5][N];
    /** The block's own top as its model has it, at most two pictures over each other: where u and v start and how they change along x and z. */
    private final float[][] own = new float[2][6];
    private final int[] ownColour = new int[2], ownTint = new int[2];
    private final @Nullable ChunkSectionLayer[] ownLayer = new ChunkSectionLayer[2];
    private int kept;
    private boolean emitting;

    void clear() {
        sides = 0;
        kept = 0;
        emitting = false;
    }

    boolean emitting() {
        return emitting;
    }

    /** Ground of a higher rank lies at a side. */
    void add(int side, BlockPos pos, TextureAtlasSprite picture, int tint, int order) {
        if (sides == 0) {
            for (int[] r : rows) {
                Arrays.fill(r, 0);
            }
        }
        sides |= 1 << side;
        sprite[side] = picture;
        colour[side] = tint;
        rank[side] = order;
        boolean alongX = Z[side] != 0;
        // the line is the same whatever is built around it: by the place of the edge
        int at = alongX ? pos.getZ() + (side == 1 ? 1 : 0) : pos.getX() + (side == 3 ? 1 : 0), from = alongX ? pos.getX() : pos.getZ();
        for (int t = 0, start = 0; t < TEETH; t++) {
            int n = from * TEETH + t, end = t == TEETH - 1 ? N : 4 * t + 3 + (int) (3 * GroundPatches.hash(n, at, side | 1));
            float wide = GroundPatches.hash(n >> 1, at, 7 + side), fine = GroundPatches.hash(n, at, 17 + side);
            int deep = 1 + (int) (3.5f * wide + 3.5f * fine);
            for (int i = start; i < end; i++) {
                if (alongX) {
                    for (int d = 0; d < deep; d++) {
                        rows[side][side == 0 ? d : N - 1 - d] |= 1 << i;
                    }
                } else {
                    rows[side][i] |= side == 2 ? (1 << deep) - 1 : (1 << deep) - 1 << N - deep;
                }
            }
            start = end;
        }
    }

    /** Takes a picture of the block's own top out of what is drawn; false if it is to be drawn as it is. */
    boolean keep(MutableQuadView q) {
        if (sides == 0 || kept == 2) {
            return false;
        }
        int a = -1, b = -1, c = -1;
        for (int i = 0; i < 4; i++) {
            float x = q.x(i), z = q.z(i);
            if (q.y(i) < 0.999f || x > 0.001f && x < 0.999f || z > 0.001f && z < 0.999f) {
                return false;
            }
            if (x < 0.5f && z < 0.5f) {
                a = i;
            } else if (x > 0.5f && z < 0.5f) {
                b = i;
            } else if (x < 0.5f) {
                c = i;
            }
        }
        if (a < 0 || b < 0 || c < 0) {
            return false;
        }
        float[] m = own[kept];
        m[0] = q.u(a);
        m[1] = q.u(b) - m[0];
        m[2] = q.u(c) - m[0];
        m[3] = q.v(a);
        m[4] = q.v(b) - m[3];
        m[5] = q.v(c) - m[3];
        ownColour[kept] = q.color(0);
        ownTint[kept] = q.tintIndex();
        ownLayer[kept++] = q.chunkLayer();
        return true;
    }

    /** Draws the top in pieces. The transform of the block has to be in force. */
    void emit(QuadEmitter out) {
        if (kept == 0) {
            return;
        }
        emitting = true;
        int[] left = rows[4];
        Arrays.fill(left, (1 << N) - 1);
        for (int done = 0; done != sides; ) {
            int best = -1;
            for (int i = 0; i < 4; i++) {
                if ((sides & ~done) >> i != 0 && ((sides & ~done) >> i & 1) != 0 && (best < 0 || rank[i] > rank[best])) {
                    best = i;
                }
            }
            done |= 1 << best;
            int[] r = rows[best];
            for (int z = 0; z < N; z++) {
                r[z] &= left[z];
                left[z] &= ~r[z];
            }
            pieces(out, r, best);
        }
        pieces(out, left, 4);
        emitting = false;
    }

    /** Covers the pixels set in the rows with rectangles. */
    private void pieces(QuadEmitter out, int[] r, int of) {
        for (int z = 0; z < N; z++) {
            while (r[z] != 0) {
                int x0 = Integer.numberOfTrailingZeros(r[z]), x1 = x0 + Integer.numberOfTrailingZeros(~(r[z] >>> x0)), run = (1 << x1) - (1 << x0), z1 = z;
                // as far down as the same pixels are set
                while (z1 < N && (r[z1] & run) == run) {
                    r[z1++] &= ~run;
                }
                if (of < 4) {
                    piece(out, x0, z, x1, z1, of);
                } else {
                    for (int l = 0; l < kept; l++) {
                        piece(out, x0, z, x1, z1, 4 + l);
                    }
                }
            }
        }
    }

    private void piece(QuadEmitter out, int x0, int z0, int x1, int z1, int of) {
        TextureAtlasSprite s = of < 4 ? sprite[of] : null;
        for (int i = 0; i < 4; i++) {
            float x = (i < 2 ? x0 : x1) / (float) N, z = (i == 0 || i == 3 ? z0 : z1) / (float) N;
            out.pos(i, x + (i < 2 ? -OVER : OVER), 1, z + (i == 0 || i == 3 ? -OVER : OVER));
            if (s != null) {
                out.uv(i, s.getU(x), s.getV(z));
                out.color(i, colour[of]);
            } else {
                float[] m = own[of - 4];
                out.uv(i, m[0] + x * m[1] + z * m[2], m[3] + x * m[4] + z * m[5]);
                out.color(i, ownColour[of - 4]);
            }
            out.lightmap(i, 0);
        }
        out.cullFace(null);
        out.tintIndex(s != null ? -1 : ownTint[of - 4]);
        out.chunkLayer(s != null ? ChunkSectionLayer.SOLID : ownLayer[of - 4]);
        out.emit();
    }
}
