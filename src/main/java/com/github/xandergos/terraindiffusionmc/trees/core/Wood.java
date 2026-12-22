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
    /** Thicknesses a branch cell comes in; what lies between is made by the taper from cell to cell. */
    public static final int[] BRANCH_RADII = {1, 2, 3, 4, 6, 8};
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

    /**
     * A cell of a palm stem: a branch cell that also knows how far its middle lies off the middle of the cell
     * ({@code ox}, {@code oz}: 0..3 for -6, -2, 2 and 6 sixteenths), so that a leaning stem curves without steps.
     */
    public static int palm(int dir, int radius, int ox, int oz, int species) {
        return branch(dir, radius, species) | ox << 13 | oz << 16 | 1 << 19;
    }

    /** The cell of a crown of big leaves, on top of a palm stem; {@code size} 0..3. */
    public static int crown(int size, int species) {
        return branch(Dirs.DOWN, 1, species) | 4 << 13 | size << 16 | 1 << 19;
    }

    public static boolean isPalm(int w) {
        return (w & 3) == BRANCH && (w >> 19 & 1) != 0 && (w >> 13 & 4) == 0;
    }

    public static boolean isCrown(int w) {
        return (w & 3) == BRANCH && (w >> 19 & 1) != 0 && (w >> 13 & 4) != 0;
    }

    /** How far the middle of a palm stem lies off the middle of its cell (blocks). */
    public static float offX(int w) {
        return ((w >> 13 & 3) * 4 - 6) / 16f;
    }

    public static float offZ(int w) {
        return ((w >> 16 & 3) * 4 - 6) / 16f;
    }

    /** The offset step nearest to a distance from the cell's middle (-0.5..0.5). */
    public static int offStep(float d) {
        return Math.max(0, Math.min(3, (int) Math.floor((d + 0.5f) * 4)));
    }

    public static int crownSize(int w) {
        return w >> 16 & 3;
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

    /** Which of {@link #BRANCH_RADII} is nearest to r. */
    public static int branchClass(float r) {
        return r < 1.5f ? 0 : r < 2.5f ? 1 : r < 3.5f ? 2 : r < 5f ? 3 : r < 7f ? 4 : 5;
    }

    /** Reads cells of wood by their place. */
    public interface Cells {
        int wood(int x, int y, int z);
    }

    /**
     * The packed cell with its way to the parent filled in. Only palm stems need it: they do not store it, for the
     * parent is always the piece of stem below whose middle lies nearest to this one's.
     */
    public static int joined(Cells at, int x, int y, int z, int w) {
        if (!isPalm(w)) return w;
        float cx = offX(w), cz = offZ(w), best = 1.3f;
        int dir = Dirs.DOWN;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int o = at.wood(x + dx, y - 1, z + dz);
                if (!isPalm(o)) continue;
                float ex = dx + offX(o) - cx, ez = dz + offZ(o) - cz, d = ex * ex + ez * ez;
                if (d < best) {
                    best = d;
                    dir = Dirs.of(dx, -1, dz);
                }
            }
        }
        return w & ~(31 << 2) | dir << 2;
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
