package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * What one cell of wood holds, packed in an int, so that the mesh builder, the growth model and the previews work
 * without any game class.
 *
 * <p>Branches (thickness up to one block): the step to the parent cell and the radius in sixteenths of a block.
 * Trunks wider than a block fill a disc of cells: the core cell in the middle knows the radius, the shell cells
 * round it only where the core is.
 */
public final class Wood {
    public static final int NONE = 0, BRANCH = 1, CORE = 2, SHELL = 3;

    /** Thickest branch that stays one cell (sixteenths of a block). */
    public static final int MAX_BRANCH = 8;
    /** Radii of trunks wider than a block, in sixteenths. */
    public static final int[] CORE_RADII = {10, 12, 14, 16, 19, 22, 26, 30, 35, 40};
    /** Trunks up to this radius may lean from one layer to the next; thicker ones stand straight. */
    public static final int MAX_LEANING = 22;

    private Wood() {
    }

    public static int branch(int dir, int radius, int species) {
        return BRANCH | dir << 2 | radius << 7 | species << 20;
    }

    public static int core(int radius, int species) {
        return CORE | radius << 7 | species << 20;
    }

    /** A shell cell; (cx, cz) is the way from it to the core (-2..2). */
    public static int shell(int cx, int cz, int species) {
        return SHELL | (cx + 2) << 2 | (cz + 2) << 5 | species << 20;
    }

    public static int kind(int w) {
        return w & 3;
    }

    public static int dir(int w) {
        return w >> 2 & 31;
    }

    public static int radius(int w) {
        return w >> 7 & 63;
    }

    public static int species(int w) {
        return w >>> 20;
    }

    public static int toCoreX(int w) {
        return (w >> 2 & 7) - 2;
    }

    public static int toCoreZ(int w) {
        return (w >> 5 & 7) - 2;
    }

    /** The trunk radius class nearest to r (r above {@link #MAX_BRANCH}). */
    public static int coreRadius(float r) {
        int best = CORE_RADII[0];
        for (int c : CORE_RADII) if (Math.abs(c - r) < Math.abs(best - r)) best = c;
        return best;
    }

    private static final boolean[][] DISC = new boolean[64][];

    static {
        for (int r : CORE_RADII) {
            boolean[] m = new boolean[25];
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    int n = 0;
                    for (int a = 0; a < 8; a++) {
                        for (int b = 0; b < 8; b++) {
                            float px = dx * 16 - 7 + a * 2, pz = dz * 16 - 7 + b * 2;
                            if (px * px + pz * pz <= r * r) n++;
                        }
                    }
                    m[(dz + 2) * 5 + dx + 2] = n >= 14;
                }
            }
            m[12] = true;
            DISC[r] = m;
        }
    }

    /** Whether a trunk of this radius fills the cell at (dx, dz) from its core. */
    public static boolean inDisc(int radius, int dx, int dz) {
        return dx >= -2 && dx <= 2 && dz >= -2 && dz <= 2 && DISC[radius] != null && DISC[radius][(dz + 2) * 5 + dx + 2];
    }
}
