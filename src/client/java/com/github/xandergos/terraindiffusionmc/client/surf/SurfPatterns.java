package com.github.xandergos.terraindiffusionmc.client.surf;

import java.util.Arrays;

/**
 * The foam's patterns for the mod's own water shader (core/surf), worked out once instead of at every pixel: a texture of
 * {@link #BLOCKS} blocks a side that repeats, sixteen texels to the block. Each texel holds its rank among all: where a
 * share d of the water is to be white, that is where the pattern lies under d. Pure Java.
 *
 * <pre>
 * r  a fine net of foam, as it is behind a breaking wave: lines round holes of a third of a block, a smaller net in them
 * g  a net drawn out along v to three times its width: foam in a current or in the backwash
 * b  clots of froth of all sizes
 * a  a torn lace, holes of a hand to more than a block: old foam
 * </pre>
 */
public final class SurfPatterns {
    public static final int SIZE = 512, BLOCKS = 32, LEVELS = 6;

    private SurfPatterns() {
    }

    /** The texels (RGBA) of each level, from {@link #SIZE} a side down. */
    public static byte[][] make() {
        float[][] c = new float[4][SIZE * SIZE];
        float s = BLOCKS / (float) SIZE;
        for (int j = 0; j < SIZE; j++) {
            for (int i = 0; i < SIZE; i++) {
                float u = (i + 0.5f) * s, v = (j + 0.5f) * s;
                int k = j * SIZE + i;
                float n1 = noise(u, v, 1, 1, 1), n2 = noise(u, v, 1, 1, 2), n3 = noise(u, v, 3, 3, 3), n4 = noise(u, v, 2, 2, 4), n5 = noise(u, v, 8, 8, 5);
                float wu = 1.5f * n1 + 0.55f * n3, wv = 1.5f * n2 + 0.55f * n4;
                float e = cells(u, v, 2, 2, wu, wv, 11), fine = cells(u, v, 5, 5, 2 * wu, 2 * wv, 12);
                c[0][k] = Math.min(e + 0.2f * (n5 - 0.5f), 0.45f * e + 0.45f * fine + 0.10f);
                // (cells per block along u and v; the streaks between them)
                float g = cells2(u, v, 2, 0.5f, 0.9f * n1 + 0.35f * n3, 0.5f * n2, 13), h = cells2(u, v, 4, 1, 0.7f * n4, 0.6f * n2, 14);
                c[1][k] = Math.min(g, 0.5f * g + 0.5f * h + 0.06f) + 0.30f * (noise(u, v, 5, 0.5f, 6) - 0.5f) + 0.12f * (n5 - 0.5f);
                c[2][k] = 0.30f * n4 + 0.35f * noise(u, v, 5, 5, 7) + 0.35f * noise(u, v, 11, 11, 8);
                float o = cells(u, v, 1, 1, 0.8f * n1 + 0.3f * n3, 0.8f * n2 + 0.3f * n4, 15);
                float o3 = cells(u, v, 3, 3, 1.9f * n1 + 0.8f * n3, 1.9f * n2 + 0.8f * n4, 16);
                c[3][k] = Math.min(o + 0.36f * (o3 - 0.22f), 0.45f * o + 0.80f * o3 + 0.03f) + 0.20f * (n5 - 0.5f) + 0.22f * (noise(u, v, 0.5f, 0.5f, 9) - 0.5f);
            }
        }
        byte[][] out = new byte[LEVELS][];
        out[0] = new byte[SIZE * SIZE * 4];
        for (int q = 0; q < 4; q++) {
            // the rank of each: a share d of the texels lies under d
            float[] sorted = c[q].clone();
            Arrays.sort(sorted);
            for (int k = 0; k < sorted.length; k++) {
                int at = Arrays.binarySearch(sorted, c[q][k]);
                out[0][k * 4 + q] = (byte) Math.min(255, (int) (256L * Math.max(0, at) / sorted.length));
            }
        }
        for (int l = 1; l < LEVELS; l++) {
            int n = SIZE >> l;
            out[l] = new byte[n * n * 4];
            byte[] a = out[l - 1];
            for (int j = 0; j < n; j++) {
                for (int i = 0; i < n; i++) {
                    for (int q = 0; q < 4; q++) {
                        int o = ((2 * j) * 2 * n + 2 * i) * 4 + q, d = 2 * n * 4;
                        out[l][(j * n + i) * 4 + q] = (byte) ((a[o] & 255) + (a[o + 4] & 255) + (a[o + d] & 255) + (a[o + d + 4] & 255) + 2 >> 2);
                    }
                }
            }
        }
        return out;
    }

    private static float hash(int x, int y, int salt) {
        int h = x * 0x8da6b343 ^ y * 0xd8163841 ^ salt * 0xcb1ab31f;
        h = (h ^ h >>> 15) * 0x2c1b3c6d;
        h = (h ^ h >>> 12) * 0x297a2d39;
        return ((h ^ h >>> 15) & 0xffffff) / 16777215f;
    }

    /** Value noise of ku by kv cells to the block, 0..1; repeats with the texture. */
    private static float noise(float u, float v, float ku, float kv, int salt) {
        int pu = Math.round(BLOCKS * ku), pv = Math.round(BLOCKS * kv);
        float x = u * ku, y = v * kv;
        int i = (int) Math.floor(x), j = (int) Math.floor(y);
        float f = x - i, g = y - j;
        f = f * f * (3 - 2 * f);
        g = g * g * (3 - 2 * g);
        int i1 = Math.floorMod(i + 1, pu), j1 = Math.floorMod(j + 1, pv);
        i = Math.floorMod(i, pu);
        j = Math.floorMod(j, pv);
        float a = hash(i, j, salt), b = hash(i1, j, salt), c = hash(i, j1, salt), d = hash(i1, j1, salt);
        return a + (b - a) * f + (c - a) * g + (a - b - c + d) * f * g;
    }

    private static float cells(float u, float v, int ku, int kv, float wu, float wv, int salt) {
        return cells2(u, v, ku, kv, wu, wv, salt);
    }

    /** Distance from the edges of a cellular pattern (0 on an edge) of ku by kv cells to the block, bent by (wu, wv) cells. */
    private static float cells2(float u, float v, float ku, float kv, float wu, float wv, int salt) {
        int pu = Math.round(BLOCKS * ku), pv = Math.round(BLOCKS * kv);
        float x = u * ku + wu, y = v * kv + wv;
        int i = (int) Math.floor(x), j = (int) Math.floor(y);
        float f = x - i, g = y - j, f1 = 8, f2 = 8;
        for (int b = -1; b <= 1; b++) {
            for (int a = -1; a <= 1; a++) {
                int p = Math.floorMod(i + a, pu), q = Math.floorMod(j + b, pv);
                float dx = a + hash(p, q, salt) - f, dy = b + hash(p, q, salt + 50) - g, d = dx * dx + dy * dy;
                if (d < f1) {
                    f2 = f1;
                    f1 = d;
                } else if (d < f2) {
                    f2 = d;
                }
            }
        }
        return (float) (Math.sqrt(f2) - Math.sqrt(f1));
    }
}
