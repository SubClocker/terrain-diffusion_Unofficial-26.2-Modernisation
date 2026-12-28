package com.github.xandergos.terraindiffusionmc.client.ambient;

/**
 * What sounds in one chunk column: four cells of 8x8 columns, each with what there is of every
 * {@link NatureGroup} (crowns by their leaves, grasses, loose ground, running and falling water,
 * boulders in it), the sea's shore and the height of the ground. Position sums let a cell's
 * sounds be placed at their centroid. Plain arrays, no game classes: the scanner fills it
 * column by column, and the probes fill it from synthetic grids.
 */
public final class ChunkSummary {
    public static final int CELLS = 4;

    // fields of one cell
    public static final int SEA = 0, SEA_X = 1, SEA_Y = 2, SEA_Z = 3, SEA_NX = 4, SEA_NZ = 5;
    public static final int TOP_SUM = 6, TOP_MAX = 7, COLUMNS = 8;
    /** Then for each {@link NatureGroup} that is scanned: its weight, the weighed sums of x, y, z and of two numbers of its own. */
    private static final int GROUPS = 9, EACH = 6;
    public static final int FIELDS = GROUPS + EACH * NatureGroup.SCANNED;

    public final int cx, cz;
    public final float[] v = new float[CELLS * FIELDS];
    /** Tick of the last complete scan (-1: never). */
    public long scannedAt = -1;
    /** Whether a river runs here, and whether grass is dry here. */
    public boolean river, dry;
    /** Next column (0..255) to scan; 256 when complete. */
    public int nextColumn;

    public ChunkSummary(int cx, int cz) {
        this.cx = cx;
        this.cz = cz;
        reset();
    }

    public void reset() {
        java.util.Arrays.fill(v, 0f);
        for (int c = 0; c < CELLS; c++) {
            v[c * FIELDS + TOP_MAX] = Float.NEGATIVE_INFINITY;
        }
        nextColumn = 0;
    }

    /** Cell of a column within the chunk (lx, lz in 0..15). */
    public static int cell(int lx, int lz) {
        return ((lz >> 3) << 1) | (lx >> 3);
    }

    public float get(int cell, int field) {
        return v[cell * FIELDS + field];
    }

    private void add(int cell, int field, float a) {
        v[cell * FIELDS + field] += a;
    }

    private void addPos(int cell, int fx, float w, double x, double y, double z) {
        add(cell, fx, (float) (w * x));
        add(cell, fx + 1, (float) (w * y));
        add(cell, fx + 2, (float) (w * z));
    }

    /** The ground's top at a column (for ridges). */
    public void addTop(int cell, int top) {
        add(cell, TOP_SUM, top);
        add(cell, COLUMNS, 1f);
        v[cell * FIELDS + TOP_MAX] = Math.max(v[cell * FIELDS + TOP_MAX], top);
    }

    /** Something that sounds at (x, y, z), of weight w, with two numbers of its own (what they are: {@link NatureSpot}). */
    public void add(int cell, NatureGroup group, double x, double y, double z, float w, float a, float b) {
        int i = GROUPS + EACH * group.ordinal();
        add(cell, i, w);
        addPos(cell, i + 1, w, x - (cx << 4), y, z - (cz << 4));   // (from the chunk's corner: far out a float is coarse)
        add(cell, i + 4, w * a);
        add(cell, i + 5, w * b);
    }

    public float weight(int cell, int group) {
        return v[cell * FIELDS + GROUPS + EACH * group];
    }

    /** Weighed sum k of a group: 1 to 3 x, y, z (x and z from the chunk's corner); 4 and 5 its own numbers. */
    float of(int cell, int group, int k) {
        return v[cell * FIELDS + GROUPS + EACH * group + k];
    }

    /** A sea column at the shore; (nx, nz) points from the water to the land beside it. */
    public void addSeaEdge(int cell, double x, double y, double z, float nx, float nz) {
        add(cell, SEA, 1f);
        addPos(cell, SEA_X, 1f, x - (cx << 4), y, z - (cz << 4));   // (from the chunk's corner, as in add)
        add(cell, SEA_NX, nx);
        add(cell, SEA_NZ, nz);
    }

    /** Minimum x of the cell in blocks. */
    public int cellX(int cell) {
        return (cx << 4) + ((cell & 1) << 3);
    }

    public int cellZ(int cell) {
        return (cz << 4) + ((cell >> 1) << 3);
    }

    /** A stable key for a cell of this chunk. */
    public long cellKey(int cell) {
        return ((cx & 0xffffffL) << 26) | ((cz & 0xffffffL) << 2) | cell;
    }
}
