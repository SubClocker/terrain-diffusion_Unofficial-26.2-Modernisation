package com.github.xandergos.terraindiffusionmc.client.surf;

import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * A {@link SurfMesh} in the layout of the graphics card's buffers. The layout is Iris's for terrain (52 bytes), so that the
 * mesh runs in a shader pack's water program; the game's own rendering uses the same buffer with the mod's shader.
 *
 * <pre>
 * Position       3 float   blocks, from the origin
 * Color          4 ubyte   foam, air, thickness (its root, 12 blocks = 1), 0..1/4 the sheet's own waves, from there to 0.49 the froth's speed, 0.55 on the sand
 *                          (there air is the distance to the edge of the wet: 0.5 + blocks / 8), 0.7 a river, 1 spray
 * UV0            2 float   along the shore, across the wave (spray: -1..1; river: its flow, blocks/s)
 * UV2            2 short   the surface's normal, octahedral
 * Normal         4 byte    up (the packs' tangent frame is the still water's)
 * mc_Entity      2 short   nothing (see {@link #MARK})
 * mc_midTexCoord 2 float   the middle of the water's sprite in the block atlas + how far the waves have carried the water (x, z), whole numbers, 1/64 block
 * at_tangent     4 byte    east; {@link #MARK}
 * at_midBlock    4 byte    the water's tint (0..127 a channel); the ground's colour (SurfMesh.bed), below 0 in a thrown lip
 * </pre>
 */
final class SurfVertices {
    static final int BYTES = 52;
    /**
     * Tells the packs' patched water program that a vertex is the surf's: the tangent's fourth number, which is 127 or -127
     * on the game's own blocks. Not in mc_Entity: Iris (1.11) fixes that attribute's place under this name, but calls it
     * iris_Entity in the program, so that the graphics driver is free to look for it anywhere. Mesa finds it, others read
     * nothing: the sheet was then drawn as a plain block with its own coordinates taken for the atlas's.
     */
    static final int MARK = 64;
    /** The furthest way a wave's water is told (blocks): the number shares a float with the sprite's place. */
    static final float WAY = 8;

    ByteBuffer vertices = MemoryUtil.memAlloc(1 << 20), indices = MemoryUtil.memAlloc(1 << 19);
    int vertexCount, indexCount;
    double originX, originY, originZ;

    /** The next frame's data; the buffers grow and are kept. */
    void write(SurfMesh m, int tint, int riverTint, float spriteU, float spriteV) {
        vertexCount = m.vertexCount;
        indexCount = m.indexCount;
        originX = m.originX;
        originY = m.originY;
        originZ = m.originZ;
        if (vertices.capacity() < vertexCount * BYTES) vertices = grow(vertices, vertexCount * BYTES);
        if (indices.capacity() < indexCount * 4) indices = grow(indices, indexCount * 4);
        vertices.clear();
        indices.clear();
        long p = MemoryUtil.memAddress(vertices);
        float[] v = m.vertices;
        int colour = half(tint), river = half(riverTint);
        for (int i = 0; i < vertexCount; i++, p += BYTES) {
            int o = i * SurfMesh.STRIDE;
            MemoryUtil.memPutFloat(p, v[o + SurfMesh.X]);
            MemoryUtil.memPutFloat(p + 4, v[o + SurfMesh.Y]);
            MemoryUtil.memPutFloat(p + 8, v[o + SurfMesh.Z]);
            float kind = v[o + SurfMesh.KIND];
            MemoryUtil.memPutByte(p + 12, unit(v[o + SurfMesh.FOAM]));
            // (on the sand it is the distance to the edge of the wet)
            MemoryUtil.memPutByte(p + 13, unit(kind == SurfMesh.SAND ? 0.5f + v[o + SurfMesh.AIR] / 8f : v[o + SurfMesh.AIR]));
            // (by its root: fine steps where the water is thin)
            MemoryUtil.memPutByte(p + 14, unit((float) Math.sqrt(Math.abs(v[o + SurfMesh.THICK]) / SurfMesh.DEEP)));
            MemoryUtil.memPutByte(p + 15, unit(kind == SurfMesh.RIVER ? 0.7f : kind == SurfMesh.SAND ? 0.55f : kind >= 1f ? 1f : 0.5f * kind));
            MemoryUtil.memPutFloat(p + 16, v[o + SurfMesh.U]);
            MemoryUtil.memPutFloat(p + 20, v[o + SurfMesh.V]);
            // octahedral about y
            float nx = v[o + SurfMesh.NX], ny = v[o + SurfMesh.NY], nz = v[o + SurfMesh.NZ];
            float s = 1f / Math.max(1e-6f, Math.abs(nx) + Math.abs(ny) + Math.abs(nz));
            float a = nx * s, b = nz * s;
            if (ny < 0) {
                float c = (1 - Math.abs(b)) * (a >= 0 ? 1 : -1);
                b = (1 - Math.abs(a)) * (b >= 0 ? 1 : -1);
                a = c;
            }
            MemoryUtil.memPutShort(p + 24, (short) Math.round(a * 32000));
            MemoryUtil.memPutShort(p + 26, (short) Math.round(b * 32000));
            MemoryUtil.memPutInt(p + 28, 0x00007F00);
            MemoryUtil.memPutInt(p + 32, 0);
            // (after the point the sprite's middle, before it how far the water has moved, in 64ths of a block)
            MemoryUtil.memPutFloat(p + 36, spriteU + steps(v[o + SurfMesh.DX]));
            MemoryUtil.memPutFloat(p + 40, spriteV + steps(v[o + SurfMesh.DZ]));
            MemoryUtil.memPutInt(p + 44, MARK << 24 | 0x7F);
            int bed = m.bedAt(o);
            MemoryUtil.memPutInt(p + 48, (kind == SurfMesh.RIVER ? river : colour) | (v[o + SurfMesh.THICK] < 0 ? -Math.max(1, bed) : bed) << 24);
        }
        long q = MemoryUtil.memAddress(indices);
        for (int i = 0; i < indexCount; i++) MemoryUtil.memPutInt(q + 4L * i, m.indices[i]);
        vertices.limit(vertexCount * BYTES);
        indices.limit(indexCount * 4);
    }

    private static ByteBuffer grow(ByteBuffer b, int size) {
        ByteBuffer more = MemoryUtil.memAlloc(size + size / 2);
        MemoryUtil.memFree(b);
        return more;
    }

    /** Gives the memory back, which the collector does not see; the object is of no use after it. */
    void free() {
        MemoryUtil.memFree(vertices);
        MemoryUtil.memFree(indices);
        vertices = indices = null;
        vertexCount = indexCount = 0;
    }

    private static int half(int rgb) {
        return (rgb >> 17 & 0x7f) | (rgb >> 9 & 0x7f) << 8 | (rgb >> 1 & 0x7f) << 16;
    }

    /** A way in whole 64ths of a block (0 for what is not a number). */
    private static int steps(float way) {
        return Math.round(64 * Math.max(-WAY, Math.min(WAY, way)));
    }

    private static byte unit(float f) {
        return (byte) Math.round(255f * Math.max(0f, Math.min(1f, f)));
    }
}
