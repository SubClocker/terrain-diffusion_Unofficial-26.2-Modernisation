package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/**
 * The rock of a cube of 16 x 16 x 16 points, usually the blocks of a section. The caller makes it and uses it again and
 * again; one per thread. Only the parts asked for are written.
 *
 * <p>Point (i, j, k) east, up and south of the corner is at {@link #index}; its arrays are parallel.
 */
public final class RockSection {
    public static final int N = 16, SIZE = N * N * N;

    // ---- KIND
    /** {@link RockKind#ordinal()}. */
    public final byte[] kind = new byte[SIZE];
    /** As in {@link Rock}. */
    public final int[] layer = new int[SIZE];
    public final float[] hard = new float[SIZE], dissolves = new float[SIZE];
    /**
     * With {@link RockField#BLOCKS} only: metres above the base of the layer, as in {@link Rock}. Within one bed it is worked out at the corners of
     * a box of points and spread between them, so on a bent bed it may be off by a metre or so.
     */
    public final float[] above = new float[SIZE];
    /** The kind of every point if they are all of one kind, else null. */
    public RockKind single;

    // ---- PLANE
    /** Normal of the layers, (0, 1, 0) in rock without any. */
    public final float[] nx = new float[SIZE], ny = new float[SIZE], nz = new float[SIZE];

    // ---- FAULT
    /** Distance (m) to the nearest fault (infinite if none is near) and how broken the rock is (0..1). */
    public final float[] faultDistance = new float[SIZE], broken = new float[SIZE];

    /** Place of a point in the arrays; i east, j up, k south, each 0 .. 15. */
    public static int index(int i, int j, int k) {
        return j << 8 | k << 4 | i;
    }

    public RockKind kind(int index) {
        return RockKind.of(kind[index]);
    }
}
