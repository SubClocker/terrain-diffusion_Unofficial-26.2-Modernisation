package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * Reads the wood of a tree that stands in a world back into {@link TreeGrowth}, so that it can grow on from what is
 * really there: with the limbs a player cut off missing, and the ones that grew round a wall where they are.
 */
public final class StandingTree {
    /** The blocks round a tree, relative to its foot. */
    public interface Cells {
        /** The living wood of this tree's kind in a cell ({@link Wood}, species bits 0); 0: none. */
        int wood(int x, int y, int z);

        /** Height of the lowest free cell of a column; the tree's own wood counts as free. */
        int ground(int x, int z);
    }

    private static final int R = TreeGrowth.RX, W = 2 * R + 1, Y0 = TreeGrowth.Y0, HT = TreeGrowth.Y1 - Y0 + 1;
    private static final int MAX = 9000;

    private final int[] own = new int[W * W * HT];
    private final short[] node = new short[W * W * HT];
    /** Cells of wood found, as grid places. */
    private final int[] cells = new int[MAX];
    private int count;
    private final int[] queue = new int[MAX];
    private int head, tail;
    private Cells in;
    private TreeGrowth out;

    private static int cell(int x, int y, int z) {
        return ((y - Y0) * W + z + R) * W + x + R;
    }

    private static boolean inside(int x, int y, int z) {
        return x >= -R && x <= R && z >= -R && z <= R && y >= Y0 && y < Y0 + HT;
    }

    public int count() {
        return count;
    }

    public int x(int i) {
        return cells[i] % W - R;
    }

    public int y(int i) {
        return cells[i] / (W * W) + Y0;
    }

    public int z(int i) {
        return cells[i] / W % W - R;
    }

    public int wood(int i) {
        return own[cells[i]];
    }

    /** The tree's own wood in a cell as it was read, 0 for none. */
    public int at(int x, int y, int z) {
        return inside(x, y, z) ? own[cell(x, y, z)] : 0;
    }

    /** Reads the tree at the origin into {@code g}, which has just begun; several stems from one stool if {@code multi}. */
    public void read(Cells cellsIn, TreeGrowth g, boolean multi) {
        for (int i = 0; i < count; i++) {
            own[cells[i]] = 0;
            node[cells[i]] = 0;
        }
        count = head = tail = 0;
        in = cellsIn;
        out = g;
        start(0, 0, 0);
        if (multi) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        int w = in.wood(dx, dy, dz);
                        if ((dx | dy | dz) == 0 || Wood.kind(w) != Wood.BRANCH || Wood.dir(w) != Dirs.DOWN || in.wood(dx, dy - 1, dz) != 0) continue;
                        start(dx, dy, dz);
                    }
                }
            }
        }
        while (head < tail) {
            int c = queue[head++];
            int x = c % W - R, y = c / (W * W) + Y0, z = c / W % W - R;
            int i = node[c] - 1, w = own[c];
            children(x, y, z, i);
            if (Wood.kind(w) == Wood.CORE) trunk(x, y, z, i, Wood.radius(w));
        }
    }

    private void start(int x, int y, int z) {
        int w = in.wood(x, y, z), k = Wood.kind(w);
        if (k == Wood.BRANCH || k == Wood.CORE) take(x, y, z, w, -1, false, true);
    }

    private int take(int x, int y, int z, int w, int parent, boolean root, boolean follow) {
        if (!inside(x, y, z) || count >= MAX || tail >= MAX) return -1;
        int c = cell(x, y, z);
        if (node[c] != 0) return -1;
        if (Wood.isCrown(w)) {
            // a crown is no wood: it goes where the stem's end goes
            note(c, w);
            return -1;
        }
        int i = out.restore(x, y, z, parent, root, Wood.kind(w) == Wood.SHELL ? 1 : Wood.radius(w));
        if (i < 0) return -1;
        node[c] = (short) (i + 1);
        note(c, w);
        if (follow) queue[tail++] = c;
        return i;
    }

    private void note(int c, int w) {
        if (own[c] == 0) cells[count++] = c;
        own[c] = w;
    }

    /** Branches that grew from a cell. */
    private void children(int x, int y, int z, int i) {
        for (int d = 0; d < Dirs.COUNT; d++) {
            int qx = x + Dirs.DX[d], qy = y + Dirs.DY[d], qz = z + Dirs.DZ[d];
            if (!inside(qx, qy, qz) || node[cell(qx, qy, qz)] != 0) continue;
            int w = in.wood(qx, qy, qz);
            if (Wood.kind(w) != Wood.BRANCH || Wood.dir(w) != Dirs.opposite(d)) continue;
            boolean root = (Dirs.DX[d] | Dirs.DZ[d]) != 0 && qy <= 1 && qy <= in.ground(qx, qz) && (i == 0 || out.isRoot(i));
            take(qx, qy, qz, w, i, root, true);
        }
    }

    private void trunk(int x, int y, int z, int i, int r) {
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                if ((dx | dz) == 0 || !inside(x + dx, y, z + dz)) continue;
                int w = in.wood(x + dx, y, z + dz);
                if (Wood.kind(w) != Wood.SHELL || Wood.toCoreX(w) != -dx || Wood.toCoreZ(w) != -dz) continue;
                note(cell(x + dx, y, z + dz), w);
            }
        }
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                if ((dx | dz) == 0 || !inside(x + dx, y, z + dz) || Wood.kind(own[cell(x + dx, y, z + dz)]) != Wood.SHELL) continue;
                if (!bears(x + dx, y, z + dz)) continue;
                int s = shellNode(x, y, z, dx, dz, i);
                if (s >= 0) children(x + dx, y, z + dz, s);
            }
        }
        // the next layer: straight up, or a step aside
        for (int k = 0; k < 9; k++) {
            int o = k == 0 ? 4 : k <= 4 ? k - 1 : k, dx = o % 3 - 1, dz = o / 3 - 1;
            int w = in.wood(x + dx, y + 1, z + dz);
            if (Wood.kind(w) != Wood.CORE) continue;
            if ((dx | dz) != 0 && (Wood.radius(w) > Wood.MAX_LEANING || Wood.kind(in.wood(x + dx, y, z + dz)) == Wood.CORE)) continue;
            take(x + dx, y + 1, z + dz, w, i, false, true);
            break;
        }
    }

    private boolean bears(int x, int y, int z) {
        for (int d = 0; d < Dirs.COUNT; d++) {
            int w = in.wood(x + Dirs.DX[d], y + Dirs.DY[d], z + Dirs.DZ[d]);
            if (Wood.kind(w) == Wood.BRANCH && Wood.dir(w) == Dirs.opposite(d)) return true;
        }
        return false;
    }

    /** A node of the crossing of a limb through the outer trunk. */
    private int shellNode(int x, int y, int z, int dx, int dz, int core) {
        int c = cell(x + dx, y, z + dz);
        if (node[c] != 0) return node[c] - 1;
        int from = core;
        if (Math.abs(dx) > 1 || Math.abs(dz) > 1) {
            from = shellNode(x, y, z, dx - Integer.signum(dx) * (Math.abs(dx) > 1 ? 1 : 0), dz - Integer.signum(dz) * (Math.abs(dz) > 1 ? 1 : 0), core);
            if (from < 0) return -1;
        }
        int i = out.restore(x + dx, y, z + dz, from, false, 1);
        if (i >= 0) node[c] = (short) (i + 1);
        return i;
    }
}
