package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * A stem lying on the ground: cells of branch from the butt to the tip, each joined to the one before, with the stubs
 * of its limbs and, when the wind threw it, its roots in the air. Wood is stiff: a stem lies in a straight line on two
 * points of the ground, one to each side of its middle. Where the ground falls away under it, and wherever rot has eaten
 * through, it is broken, and every piece lies by itself (decay classes of Maser and others 1979).
 *
 * <p>Its lines are straight on the grid too: along an axis, a diagonal or halfway between, level or falling by one
 * block in two or in one. {@link BranchMesh} takes the mean of neighbouring cells, which turns exactly these steps into
 * a straight line.
 */
public final class FallenStem {
    /** Ground for the stem: height of the lowest free cell of a column relative to the start, or {@link #NONE}. */
    public interface Ground {
        int NONE = Integer.MIN_VALUE;

        int at(int x, int z);
    }

    private static final int MAX = 40;
    /** Shortest piece that is left lying (cells). */
    private static final int PIECE = 3;
    public final int[] x = new int[200], y = new int[200], z = new int[200], w = new int[200];
    /** Cells in all, and how many of them, from the start, are the stem itself. */
    public int count, stem;
    private final int[] g = new int[MAX], qx = new int[MAX], qz = new int[MAX], qy = new int[MAX];
    private int pieces;

    /**
     * Lays a stem of {@code length} blocks and {@code radius} sixteenths (at the butt) from the origin towards
     * {@code angle}, {@code rot} 0 fresh to 1 almost gone; false if the ground is too broken for it.
     */
    public boolean lay(Ground ground, float angle, float length, float radius, float rot, boolean roots, long seed) {
        count = stem = pieces = 0;
        // one of 16 ways
        double way = Math.round(angle * 8 / Math.PI) * Math.PI / 8, cx = Math.cos(way), cz = Math.sin(way);
        double major = Math.max(Math.abs(cx), Math.abs(cz)), minor = Math.min(Math.abs(cx), Math.abs(cz)) / major;
        int side = minor < 0.2 ? 0 : minor > 0.8 ? 2 : 1;
        boolean alongX = Math.abs(cx) >= Math.abs(cz);
        int mx = (int) Math.signum(Math.round(cx * 100)), mz = (int) Math.signum(Math.round(cz * 100));
        int n = Math.min(MAX, (int) Math.round(length * major));
        if (n < PIECE) return false;
        for (int i = 0; i < n; i++) {
            int aside = side * i >> 1;
            qx[i] = mx * (alongX ? i : aside);
            qz[i] = mz * (alongX ? aside : i);
            g[i] = ground.at(qx[i], qz[i]);
            if (g[i] == Ground.NONE || Math.abs(g[i]) > 24) {
                n = i;
                break;
            }
        }
        if (n < PIECE) return false;
        // rot breaks a stem into shorter and shorter pieces
        int start = 0;
        for (int i = PIECE; i + PIECE < n && rot > 0.45f; i++) {
            if (i - start < PIECE + 1 || rnd(seed, i, 30) > 0.5f * (rot - 0.3f)) continue;
            rest(start, i);
            start = i + 1;
        }
        rest(start, n);
        if (count == 0) return false;
        radius = Math.min(Wood.MAX_BRANCH, radius);
        for (int i = 0; i < count; i++) {
            int c = w[i];
            float r = Math.max(2f, radius * (1f - 0.75f * (float) c / Math.max(n, length)));
            // a piece's first cell looks back along the stem at nothing: it shows the broken end
            boolean joined = i > 0 && w[i - 1] >> 16 == c - 1;
            int from = c == 0 ? 0 : c - 1, to = c == 0 ? 1 : c;
            int d = joined ? Dirs.of(x[i - 1] - x[i], y[i - 1] - y[i], z[i - 1] - z[i]) : Dirs.of(qx[from] - qx[to], 0, qz[from] - qz[to]);
            w[i] = c << 16 | Wood.branch(d, Wood.BRANCH_RADII[Wood.branchClass(r)], 0);
        }
        for (int i = 0; i < count; i++) w[i] &= 0xFFFF;
        stem = count;
        double sx = alongX ? mx : mx * side * 0.5, sz = alongX ? mz * side * 0.5 : mz;
        int px = -(int) Math.round(sz), pz = (int) Math.round(sx);
        // stubs of the limbs, shorter and fewer the longer it lies
        for (int i = Math.max(2, stem / 4); i < stem; i++) {
            float u = rnd(seed, i, 1);
            if (u > 0.5f - 0.4f * rot) continue;
            int hand = rnd(seed, i, 2) < 0.5f ? -1 : 1, up = rnd(seed, i, 3) < 0.65f ? 1 : 0;
            int len = 1 + (int) ((3.2f - 2.8f * rot) * rnd(seed, i, 4));
            int r = Math.min(Wood.radius(w[i]) - 1, 1 + (int) (2.6f * rnd(seed, i, 5)));
            int bx = x[i], by = y[i], bz = z[i];
            for (int k = 0; k < len && r > 0; k++, r--) {
                int dx = px * hand, dz = pz * hand, dy = up;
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
        if (roots && x[0] == 0 && z[0] == 0) {
            int r = Wood.radius(w[0]);
            int[][] fan = {{0, 1, 0, 1}, {1, 0, 0, 2}, {-1, 0, 0, 2}, {1, 1, 0, 3}, {-1, 1, 0, 3}, {0, 2, 0, 3}, {2, 1, 0, 5}, {-2, 1, 0, 5}, {1, 2, 0, 5}, {-1, 2, 0, 5}};
            for (int[] f : fan) {
                if (rnd(seed, f[0] * 7 + f[1], 20) < (f[3] > 2 ? 0.35f : 0.08f)) continue;
                int fx = Integer.compare(f[0], 0), fy = f[1] > 0 && (f[0] == 0 || Math.abs(f[0]) == 1 && f[1] > 1 || f[3] == 3) ? 1 : 0;
                int tx = f[0], ty = f[1], ux = tx - fx, uy = ty - fy;
                if (!has(x[0] + px * ux, y[0] + uy, z[0] + pz * ux)) continue;
                add(ground, x[0] + px * tx, y[0] + ty, z[0] + pz * tx, -px * fx, -fy, -pz * fx, Math.max(1, Math.round(r * (f[3] <= 2 ? 0.55f : f[3] == 3 ? 0.4f : 0.25f))));
            }
        }
        return true;
    }

    /** The straight lines a piece may lie in: level, one block up or down in two (two ways to start), one in one. */
    private static final int[] HALVES = {0, 1, 1, -1, -1, 2, -2}, PHASE = {0, 0, 1, 0, 1, 0, 0};

    /** Height of such a line {@code i} cells on. */
    private static int line(int l, int i) {
        return HALVES[l] * i + PHASE[l] >> 1;
    }

    /**
     * Lays the cells from {@code a} up to {@code b} down as one stiff piece: of the lines that lie on the ground on both
     * sides of the piece's middle the one that lies closest. Where even that one leaves more than a block of air it
     * breaks. The cells go to the result with their number in {@link #w}.
     */
    private void rest(int a, int b) {
        int n = b - a;
        if (n < PIECE) return;
        int best = 99, bestSum = 9999, bestLine = 0, bestY = 0, worst = a + n / 2;
        double mid = 0.45 * (n - 1);
        for (int l = 0; l < HALVES.length; l++) {
            int up = Integer.MIN_VALUE;
            for (int i = 0; i < n; i++) up = Math.max(up, g[a + i] - line(l, i));
            int first = n, last = -1, gap = 0, sum = 0, at = 0;
            for (int i = 0; i < n; i++) {
                int air = up + line(l, i) - g[a + i];
                if (air == 0) {
                    first = Math.min(first, i);
                    last = i;
                }
                if (air > gap) {
                    gap = air;
                    at = i;
                }
                sum += air;
            }
            // it would tip over
            if (first > mid || last < mid) continue;
            if (gap < best || gap == best && sum < bestSum) {
                best = gap;
                bestSum = sum;
                bestLine = l;
                bestY = up;
                worst = a + at;
            }
        }
        if (best <= 1 && bestSum <= Math.max(2, n / 2)) {
            for (int i = 0; i < n; i++) {
                x[count] = qx[a + i];
                y[count] = bestY + line(bestLine, i);
                z[count] = qz[a + i];
                w[count++] = a + i;
            }
            pieces++;
            return;
        }
        // where the ground steps most, or else in the middle of the hollow
        int cut = -1, step = 1;
        for (int i = a + 1; i < b; i++) {
            int d = Math.abs(g[i] - g[i - 1]);
            if (d > step) {
                step = d;
                cut = i;
            }
        }
        if (cut >= 0) {
            rest(a, cut);
            rest(cut, b);
            return;
        }
        cut = Math.max(a + Math.min(PIECE, n / 2), Math.min(b - 1 - Math.min(PIECE, n / 2), worst));
        rest(a, cut);
        rest(cut + 1, b);
    }

    /** How many pieces the stem lies in. */
    public int pieces() {
        return pieces;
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
