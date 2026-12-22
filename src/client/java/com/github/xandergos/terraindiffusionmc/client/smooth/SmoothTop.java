package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SurfaceShape;

/** The top of one ground block between its four moved corners. For one thread. */
final class SmoothTop {
    static final ThreadLocal<SmoothTop> OF_THREAD = ThreadLocal.withInitial(SmoothTop::new);

    /** Of the corners (0,0), (1,0), (0,1), (1,1) in x and z: the values of {@link SurfaceShape#corner}. */
    final int[][] corner = new int[4][SurfaceShape.VALUES];
    /** The point asked for last, and where it lies on the unmoved top. */
    private float atX = Float.NaN, atZ, u, v;
    /** The block read last, and of which build of which section. */
    private SmoothSections from;
    private int build, x, y, z;
    private boolean moved;

    /** Reads the corners of the top of the block (x, y, z); false if none moved. */
    boolean read(SmoothSections s, int x, int y, int z) {
        if (from == s && build == s.build() && this.x == x && this.y == y && this.z == z) {
            return moved;
        }
        from = s;
        build = s.build();
        this.x = x;
        this.y = y;
        this.z = z;
        atX = Float.NaN;
        moved = false;
        for (int i = 0; i < 4; i++) {
            int[] c = corner[i];
            if (s.corner(x + (i & 1), y + 1, z + (i >> 1), c)) {
                moved |= (c[0] | c[1] | c[2]) != 0;
            } else {
                java.util.Arrays.fill(c, 0);
                c[4] = c[7] = 1000;
            }
        }
        return moved;
    }

    /** A value (0 to 2: moves in blocks) at a point of the unmoved top. */
    float at(float x, float z, int value) {
        float a = corner[0][value], b = corner[1][value], c = corner[2][value], d = corner[3][value];
        return (a + (b - a) * x + (c - a) * z + (a - b - c + d) * x * z) / (value < 3 ? SurfaceShape.UNIT : 1000f);
    }

    /** Finds the point of the unmoved top that has moved to (x, z). */
    private void find(float x, float z) {
        if (x == atX && z == atZ) {
            return;
        }
        atX = x;
        atZ = z;
        u = x;
        v = z;
        for (int i = 0; i < 4; i++) {
            float a = u + at(u, v, 0), b = v + at(u, v, 2);
            u = Math.clamp(u + x - a, -0.2f, 1.2f);
            v = Math.clamp(v + z - b, -0.2f, 1.2f);
        }
    }

    /** The height of the surface over (x, z), from the block's floor. */
    float height(float x, float z) {
        find(x, z);
        return 1 + at(u, v, 1);
    }

    /** One of 3 to 7 of the corners' values over (x, z). */
    float over(float x, float z, int value) {
        find(x, z);
        return at(u, v, value);
    }
}
