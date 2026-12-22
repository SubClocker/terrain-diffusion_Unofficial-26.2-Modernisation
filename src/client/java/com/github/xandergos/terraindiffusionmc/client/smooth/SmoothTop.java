package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SurfaceShape;

/** The top of one ground block between its four moved corners. For one thread. */
final class SmoothTop {
    /** How far past a face a point still counts as on it. */
    private static final float EDGE = 0.02f;
    /** The steepest rise beside the top that is still ground to stand on, not a wall. */
    private static final float STEEP = 1.75f;
    static final ThreadLocal<SmoothTop> OF_THREAD = ThreadLocal.withInitial(SmoothTop::new);

    /** Of the corners (0,0), (1,0), (0,1), (1,1) in x and z: the values of {@link SurfaceShape#corner}. */
    final int[][] corner = new int[4][SurfaceShape.VALUES];
    /** The point asked for last, and where it lies on the unmoved top. */
    private float atX = Float.NaN, atZ, u, v;
    /** The same of the point before. */
    private float beforeX = Float.NaN, beforeZ, beforeU, beforeV, beforeLevel;
    private boolean beforeCarried;
    /** The height there, and whether there is ground there at all, on this top or beside it. */
    private float level;
    private boolean carried;
    /** A face beside the top: its corners in turn, from the block's floor. */
    private final float[] face = new float[12];
    private final int[] out = new int[SurfaceShape.VALUES];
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
        atX = beforeX = Float.NaN;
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
        // a card asks for its two ends in turn
        float ox = atX, oz = atZ, ou = u, ov = v, ol = level;
        boolean oc = carried;
        if (x == beforeX && z == beforeZ) {
            atX = x;
            atZ = z;
            u = beforeU;
            v = beforeV;
            level = beforeLevel;
            carried = beforeCarried;
        } else {
            solve(x, z);
        }
        beforeX = ox;
        beforeZ = oz;
        beforeU = ou;
        beforeV = ov;
        beforeLevel = ol;
        beforeCarried = oc;
    }

    private void solve(float x, float z) {
        atX = x;
        atZ = z;
        u = x;
        v = z;
        for (int i = 0; i < 4; i++) {
            float a = u + at(u, v, 0), b = v + at(u, v, 2);
            u = Math.clamp(u + x - a, -0.2f, 1.2f);
            v = Math.clamp(v + z - b, -0.2f, 1.2f);
        }
        level = 1 + at(u, v, 1);
        carried = u > -EDGE && v > -EDGE && u < 1 + EDGE && v < 1 + EDGE && Math.abs(u + at(u, v, 0) - x) < 0.03f && Math.abs(v + at(u, v, 2) - z) < 0.03f;
        if (!carried) {
            // on a steep slope the tops are narrow, and the sides between them are most of the ground. First the side past which the point lies
            float west = -u, east = u - 1, north = -v, south = v - 1;
            int first = Math.max(west, east) >= Math.max(north, south) ? east > west ? 1 : 0 : south > north ? 3 : 2;
            float h = beside(first, x, z);
            for (int side = 0; side < 4 && Float.isNaN(h); side++) {
                h = side == first ? h : beside(side, x, z);
            }
            carried = !Float.isNaN(h);
            // before a wall what stands here runs on into it at its own height, and does not climb it
            float a = Math.clamp(u, 0f, 1f), b = Math.clamp(v, 0f, 1f), rim = 1 + at(a, b, 1);
            float away = Math.abs(x - a - at(a, b, 0)) + Math.abs(z - b - at(a, b, 2));
            level = carried ? h - rim > STEEP * away + 0.1f ? rim : h : level;
        }
    }

    /** The height of the ground over (x, z) that joins this top at a side, west, east, north or south; not a number if it is not there. */
    private float beside(int side, float px, float pz) {
        int edge = side & 1, step = 2 * edge - 1, dx = side < 2 ? step : 0, dz = side < 2 ? 0 : step;
        boolean same = from.solid(x + dx, y, z + dz), over = same && from.solid(x + dx, y + 1, z + dz);
        float h = Float.NaN;
        int floor = 1;
        if (over || !same) {
            floor = over ? 2 : 0;
            h = hit(side, edge, 1, edge, floor, px, pz);
        }
        return Float.isNaN(h) ? hit(side, edge, floor, edge + step, floor, px, pz) : h;
    }

    /** The height at which the face between two edges lies over (x, z): along z from (a, h) to (b, i) in x and y, or along x for the sides 2 and 3. */
    private float hit(int side, int a, int h, int b, int i, float px, float pz) {
        for (int k = 0; k < 4; k++) {
            int across = k < 2 ? a : b, up = k < 2 ? h : i, along = k == 1 || k == 2 ? 1 : 0;
            int cx = side < 2 ? across : along, cz = side < 2 ? along : across;
            if (!from.corner(x + cx, y + up, z + cz, out)) {
                return Float.NaN;
            }
            face[3 * k] = cx + out[0] / (float) SurfaceShape.UNIT;
            face[3 * k + 1] = up + out[1] / (float) SurfaceShape.UNIT;
            face[3 * k + 2] = cz + out[2] / (float) SurfaceShape.UNIT;
        }
        for (int t = 3; t < 9; t += 3) {
            float ux = face[t] - face[0], uy = face[t + 1] - face[1], uz = face[t + 2] - face[2];
            float vx = face[t + 3] - face[0], vy = face[t + 4] - face[1], vz = face[t + 5] - face[2];
            float area = ux * vz - uz * vx;
            if (Math.abs(area) < 1e-4f) {
                continue;
            }
            float wx = px - face[0], wz = pz - face[2], p = (wx * vz - wz * vx) / area, q = (ux * wz - uz * wx) / area;
            if (p > -EDGE && q > -EDGE && p + q < 1 + EDGE) {
                return face[1] + p * uy + q * vy;
            }
        }
        return Float.NaN;
    }

    /** The height of the surface over (x, z), from the block's floor. */
    float height(float x, float z) {
        find(x, z);
        return level;
    }

    /** Whether there is ground over (x, z), on this top or on what joins it. */
    boolean carries(float x, float z) {
        find(x, z);
        return carried;
    }

    /** One of 3 to 7 of the corners' values over (x, z). */
    float over(float x, float z, int value) {
        find(x, z);
        return at(u, v, value);
    }
}
