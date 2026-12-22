package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * A stem lying on the ground: cells of branch from the butt to the tip, each joined to the one before, with the stubs
 * of its limbs and, when the wind threw it, its roots in the air. A sound stem lies straight on the highest points
 * under it; a rotten one has sunk to the shape of the ground (decay classes of Maser and others 1979).
 */
public final class FallenStem {
    /** Ground for the stem: height of the lowest free cell of a column relative to the start, or {@link #NONE}. */
    public interface Ground {
        int NONE = Integer.MIN_VALUE;

        int at(int x, int z);
    }

    private static final int MAX = 40;
    public final int[] x = new int[200], y = new int[200], z = new int[200], w = new int[200];
    /** Cells in all, and how many of them, from the start, are the stem itself. */
    public int count, stem;
    private final int[] g = new int[MAX];

    /**
     * Lays a stem of {@code length} blocks and {@code radius} sixteenths (at the butt) from the origin towards
     * {@code angle}; false if the ground is too broken for it.
     */
    public boolean lay(Ground ground, float angle, float length, float radius, float rot, boolean roots, long seed) {
        count = stem = 0;
        double cx = Math.cos(angle), cz = Math.sin(angle), major = Math.max(Math.abs(cx), Math.abs(cz));
        int n = Math.min(MAX, (int) Math.round(length * major));
        if (n < 2) return false;
        double sx = cx / major, sz = cz / major;
        for (int i = 0; i < n; i++) {
            x[i] = (int) Math.round(i * sx);
            z[i] = (int) Math.round(i * sz);
            g[i] = ground.at(x[i], z[i]);
            if (g[i] == Ground.NONE || Math.abs(g[i]) > 24) {
                n = i;
                break;
            }
        }
        if (n < 3 && n < length * major - 0.5) return false;
        if (rot < 0.55f) n = rigid(n);
        else {
            y[0] = g[0];
            for (int i = 1; i < n; i++) {
                y[i] = g[i];
                if (Math.abs(y[i] - y[i - 1]) > 1) n = i;
            }
        }
        if (n < 3) return false;
        radius = Math.min(Wood.MAX_BRANCH, radius);
        for (int i = 0; i < n; i++) {
            float r = Math.max(2f, radius * (1f - 0.75f * (float) i / Math.max(n, length)));
            int d = i == 0 ? Dirs.of(-(int) Math.signum(Math.round(sx)), 0, -(int) Math.signum(Math.round(sz)))
                    : Dirs.of(x[i - 1] - x[i], y[i - 1] - y[i], z[i - 1] - z[i]);
            w[i] = Wood.branch(d, Wood.BRANCH_RADII[Wood.branchClass(r)], 0);
        }
        count = stem = n;
        int px = -(int) Math.round(sz), pz = (int) Math.round(sx);
        // stubs of the limbs, shorter and fewer the longer it lies
        for (int i = Math.max(2, n / 4); i < n; i++) {
            float u = rnd(seed, i, 1);
            if (u > 0.5f - 0.4f * rot) continue;
            int side = rnd(seed, i, 2) < 0.5f ? -1 : 1, up = rnd(seed, i, 3) < 0.65f ? 1 : 0;
            int len = 1 + (int) ((3.2f - 2.8f * rot) * rnd(seed, i, 4));
            int r = Math.min(Wood.radius(w[i]) - 1, 1 + (int) (2.6f * rnd(seed, i, 5)));
            int bx = x[i], by = y[i], bz = z[i];
            for (int k = 0; k < len && r > 0; k++, r--) {
                int dx = px * side, dz = pz * side, dy = up;
                if (k > 0 && rnd(seed, i, 6 + k) < 0.5f) dy = 1 - dy;
                if (rnd(seed, i, 9 + k) < 0.3f) {
                    dx = (int) Math.round(sx);
                    dz = (int) Math.round(sz);
                    dy = 1;
                }
                if (!add(ground, bx + dx, by + dy, bz + dz, -dx, -dy, -dz, r)) break;
                bx += dx;
                by += dy;
                bz += dz;
            }
        }
        if (roots) {
            int r = Wood.radius(w[0]);
            int[][] fan = {{0, 1, 0, 1}, {1, 0, 0, 2}, {-1, 0, 0, 2}, {1, 1, 0, 3}, {-1, 1, 0, 3}, {0, 2, 0, 3}, {2, 1, 0, 5}, {-2, 1, 0, 5}, {1, 2, 0, 5}, {-1, 2, 0, 5}};
            for (int[] f : fan) {
                if (rnd(seed, f[0] * 7 + f[1], 20) < (f[3] > 2 ? 0.35f : 0.08f)) continue;
                int fx = Integer.compare(f[0], 0), fy = f[1] > 0 && (f[0] == 0 || Math.abs(f[0]) == 1 && f[1] > 1 || f[3] == 3) ? 1 : 0;
                int tx = f[0], ty = f[1], qx = tx - fx, qy = ty - fy;
                if (!has(x[0] + px * qx, y[0] + qy, z[0] + pz * qx)) continue;
                add(ground, x[0] + px * tx, y[0] + ty, z[0] + pz * tx, -px * fx, -fy, -pz * fx, Math.max(1, r - f[3]));
            }
        }
        return true;
    }

    /** Lets the sound stem rest on the two points of the ground that carry it. */
    private int rigid(int n) {
        while (n >= 3) {
            double mid = 0.42 * (n - 1);
            int a = 0, b = n - 1;
            // the edge of the hull over the ground that passes the middle of the weight
            double best = -1e9;
            for (int i = 0; i <= mid; i++) {
                for (int j = (int) Math.ceil(mid + 0.01); j < n; j++) {
                    double h = g[i] + (g[j] - g[i]) * (mid - i) / (j - i);
                    if (h > best) {
                        best = h;
                        a = i;
                        b = j;
                    }
                }
            }
            double slope = (g[b] - g[a]) / (double) (b - a);
            double gap = 0;
            for (int i = 0; i < n; i++) {
                y[i] = Math.max(g[i], (int) Math.round(g[a] + slope * (i - a)));
                gap = Math.max(gap, y[i] - g[i]);
            }
            boolean good = Math.abs(slope) <= 0.75 && gap <= 4;
            for (int i = 1; i < n && good; i++) good = Math.abs(y[i] - y[i - 1]) <= 1;
            if (good) return n;
            n = n * 2 / 3;
        }
        return 0;
    }

    private boolean has(int px, int py, int pz) {
        for (int i = 0; i < count; i++) if (x[i] == px && y[i] == py && z[i] == pz) return true;
        return false;
    }

    private boolean add(Ground ground, int px, int py, int pz, int dx, int dy, int dz, int r) {
        int h = ground.at(px, pz);
        if (count >= x.length || h == Ground.NONE || py < h || has(px, py, pz)) return false;
        x[count] = px;
        y[count] = py;
        z[count] = pz;
        w[count++] = Wood.branch(Dirs.of(dx, dy, dz), Wood.BRANCH_RADII[Wood.branchClass(r)], 0);
        return true;
    }

    private static float rnd(long seed, int a, int b) {
        long h = seed ^ a * 0x9E3779B97F4A7C15L ^ b * 0xC2B2AE3D27D4EB4FL;
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return ((h ^ h >>> 31) >>> 40) / (float) (1 << 24);
    }
}
