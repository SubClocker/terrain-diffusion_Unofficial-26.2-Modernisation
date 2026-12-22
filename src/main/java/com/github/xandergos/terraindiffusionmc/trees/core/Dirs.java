package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * The 26 steps from a cell to its neighbours, numbered 0..25. A branch cell remembers the step to the cell it grew
 * from (its parent), so a tree is a set of rooted chains that can be walked both ways without any stored graph.
 */
public final class Dirs {
    public static final int COUNT = 26;
    public static final int[] DX = new int[COUNT], DY = new int[COUNT], DZ = new int[COUNT];
    private static final int[] INDEX = new int[27];
    public static final int DOWN, UP;

    static {
        int n = 0;
        for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
                for (int x = -1; x <= 1; x++) {
                    int c = (y + 1) * 9 + (z + 1) * 3 + x + 1;
                    if (c == 13) {
                        INDEX[c] = -1;
                        continue;
                    }
                    DX[n] = x;
                    DY[n] = y;
                    DZ[n] = z;
                    INDEX[c] = n++;
                }
            }
        }
        DOWN = of(0, -1, 0);
        UP = of(0, 1, 0);
    }

    private Dirs() {
    }

    /** Index of the step (each component -1..1, not all zero), or -1. */
    public static int of(int dx, int dy, int dz) {
        if (dx < -1 || dx > 1 || dy < -1 || dy > 1 || dz < -1 || dz > 1) return -1;
        return INDEX[(dy + 1) * 9 + (dz + 1) * 3 + dx + 1];
    }

    public static int opposite(int d) {
        return COUNT - 1 - d;
    }

    /** The step after quarter turns about the vertical axis (clockwise seen from above). */
    public static int rotate(int d, int quarters) {
        int x = DX[d], z = DZ[d];
        for (int i = quarters & 3; i > 0; i--) {
            int t = x;
            x = -z;
            z = t;
        }
        return of(x, DY[d], z);
    }

    public static int mirror(int d, boolean flipX, boolean flipZ) {
        return of(flipX ? -DX[d] : DX[d], DY[d], flipZ ? -DZ[d] : DZ[d]);
    }
}
