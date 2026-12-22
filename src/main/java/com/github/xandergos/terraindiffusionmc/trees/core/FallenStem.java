package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * A stem lying on the ground: cells of branch from the butt to where the thin top broke off, each joined to the one
 * before, with a few stubs of its limbs and, when the wind threw it, some roots in the air. Wood is stiff: a stem lies in
 * a straight line on two points of the ground, one to each side of its middle, and its end hangs free. Where the ground
 * falls away under it, and wherever rot has eaten through, it is broken, and every piece is a log of its own with two
 * broken ends (decay classes of Maser and others 1979). It never gets thicker towards the top.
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
    /** Radius (sixteenths) of the thinnest wood of a stem; its stubs and roots are thinner. {@link BranchMesh} knows stems by it. */
    public static final int THIN = 6;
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
        // the crown broke to pieces when it fell and has rotted away
        int n = Math.min(MAX, (int) Math.round(length * (0.72f - 0.2f * rot) * major));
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
        boolean thick = radius >= 5f;
        for (int i = 0; i < count; i++) {
            int c = w[i], r = thick && c < 0.6f * n ? Wood.MAX_BRANCH : THIN;
            // a piece's first cell looks back along the stem at nothing: it shows the broken end
            boolean joined = i > 0 && w[i - 1] >> 16 == c - 1;
            int from = c == 0 ? 0 : c - 1, to = c == 0 ? 1 : c;
            int d = joined ? Dirs.of(x[i - 1] - x[i], y[i - 1] - y[i], z[i - 1] - z[i]) : Dirs.of(qx[from] - qx[to], 0, qz[from] - qz[to]);
            w[i] = c << 16 | Wood.branch(d, r, 0);
        }
        for (int i = 0; i < count; i++) w[i] &= 0xFFFF;
        stem = count;
        double sx = alongX ? mx : mx * side * 0.5, sz = alongX ? mz * side * 0.5 : mz;
        int px = -(int) Math.round(sz), pz = (int) Math.round(sx);
        // what is left of the limbs: a few stubs on the upper side, long and short, thick and thin, leaning to the top
        int stubs = Math.min(2 + (int) (3.99f * (1f - 0.7f * rot) * rnd(seed, 0, 1)), stem / 2), made = 0;
        for (int k = 0; k < 24 && made < stubs; k++) {
            // more of them towards the top; none at the end of a piece, no two side by side
            int i = (int) ((1f - 0.85f * rnd(seed, k, 2) * rnd(seed, k, 7)) * stem);
            if (i < 1 || i >= stem - 1 || !next(i - 1) || !next(i) || carries(i) || k < 12 && (carries(i - 1) || carries(i + 1))) continue;
            int hand = rnd(seed, k, 3) < 0.5f ? -1 : 1, r = Wood.BRANCH_RADII[1 + (int) (2.99f * rnd(seed, k, 4))];
            int len = 1 + (int) ((r - 0.5f) * rnd(seed, k, 5) * (1.2f - rot));
            float u = rnd(seed, k, 6);
            int dx = u < 0.25f ? 0 : px * hand, dz = u < 0.25f ? 0 : pz * hand, dy = u < 0.85f ? 1 : 0;
            if (u > 0.5f || u < 0.12f) {
                dx = Integer.signum(dx + x[i + 1] - x[i]);
                dz = Integer.signum(dz + z[i + 1] - z[i]);
            }
            int bx = x[i], by = y[i], bz = z[i], was = count;
            for (int j = 0; j < len && r > 0; j++, r--) {
                if (!add(ground, bx + dx, by + dy, bz + dz, -dx, -dy, -dz, r)) break;
                bx += dx;
                by += dy;
                bz += dz;
            }
            if (count > was) made++;
        }
        if (roots && x[0] == 0 && z[0] == 0) {
            // the root plate: three to five roots of all lengths, most of them torn off short
            int[][] fan = {{0, 1}, {1, 1}, {-1, 1}, {1, 0}, {-1, 0}};
            int turn = (int) (4.99f * rnd(seed, 1, 20)), want = 3 + (int) (2.99f * rnd(seed, 2, 20));
            for (int k = 0; k < want; k++) {
                int[] f = fan[(turn + 2 * k) % 5];
                int r = 2 + (int) (2.99f * rnd(seed, k, 21)), len = k == 0 && rnd(seed, k, 22) < 0.6f ? 2 : 1;
                for (int j = 1; j <= len; j++) {
                    if (!add(ground, x[0] + px * f[0] * j, y[0] + f[1] * j, z[0] + pz * f[0] * j, -px * f[0], -f[1], -pz * f[0], Math.max(1, r - 2 * (j - 1)))) break;
                }
            }
        }
        return true;
    }

    /** Whether stem cell i goes on in stem cell i + 1. */
    private boolean next(int i) {
        int d = Wood.dir(w[i + 1]);
        return x[i + 1] + Dirs.DX[d] == x[i] && y[i + 1] + Dirs.DY[d] == y[i] && z[i + 1] + Dirs.DZ[d] == z[i];
    }

    /** Whether a stub stands on stem cell i. */
    private boolean carries(int i) {
        for (int k = stem; k < count; k++) {
            int d = Wood.dir(w[k]);
            if (x[k] + Dirs.DX[d] == x[i] && y[k] + Dirs.DY[d] == y[i] && z[k] + Dirs.DZ[d] == z[i]) return true;
        }
        return false;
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
            // the lower side of the step loses a cell, so that two broken ends show
            boolean down = g[cut] < g[cut - 1];
            rest(a, down ? cut : cut - 1);
            rest(down ? cut + 1 : cut, b);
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
