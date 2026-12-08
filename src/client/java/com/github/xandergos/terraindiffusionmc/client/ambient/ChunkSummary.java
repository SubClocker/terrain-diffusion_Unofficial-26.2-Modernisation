package com.github.xandergos.terraindiffusionmc.client.ambient;

/**
 * What sounds in one chunk column: four cells of 8x8 columns, each with its leaf mass
 * (broadleaf and needles), grass and crops, exposed sand, dust or snow, sea and lake shore,
 * river banks and water, rapids, and the height of the ground. Position sums let a cell's
 * sounds be placed at their centroid. Plain arrays, no game classes: the scanner fills it
 * column by column, and the probes fill it from synthetic grids.
 */
public final class ChunkSummary {
    public static final int CELLS = 4;

    // fields of one cell
    public static final int LEAF_B = 0, LEAF_N = 1, LEAF_X = 2, LEAF_Y = 3, LEAF_Z = 4;
    public static final int GRASS = 5, GRASS_X = 6, GRASS_Y = 7, GRASS_Z = 8;
    public static final int SAND = 9, DUST = 10, SNOW = 11, SAND_X = 12, SAND_Y = 13, SAND_Z = 14;
    public static final int SEA = 15, SEA_X = 16, SEA_Y = 17, SEA_Z = 18, SEA_NX = 19, SEA_NZ = 20;
    public static final int LAKE = 21, LAKE_X = 22, LAKE_Y = 23, LAKE_Z = 24;
    public static final int BANK = 25, BANK_X = 26, BANK_Y = 27, BANK_Z = 28;
    public static final int RIVER_WATER = 29, RIVER_STRENGTH = 30, RAPIDS = 31, RIVER_YMIN = 32, RIVER_YMAX = 33;
    public static final int TOP_SUM = 34, TOP_MAX = 35, COLUMNS = 36;
    /** River columns whose current came from the server (the strength sum counts only these). */
    public static final int RIVER_KNOWN = 37;
    public static final int FIELDS = 38;

    public final int cx, cz;
    public final float[] v = new float[CELLS * FIELDS];
    /** Tick of the last complete scan (-1: never). */
    public long scannedAt = -1;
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
            v[c * FIELDS + RIVER_YMIN] = Float.POSITIVE_INFINITY;
            v[c * FIELDS + RIVER_YMAX] = Float.NEGATIVE_INFINITY;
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

    /** A canopy column: leaf thickness t (blocks) whose middle is at y. */
    public void addLeaves(int cell, double x, double y, double z, float t, boolean needle) {
        add(cell, needle ? LEAF_N : LEAF_B, t);
        addPos(cell, LEAF_X, t, x, y, z);
    }

    public void addGrass(int cell, double x, double y, double z, float w) {
        add(cell, GRASS, w);
        addPos(cell, GRASS_X, w, x, y, z);
    }

    /** Exposed loose ground: kind 0 sand, 1 dust, 2 snow. */
    public void addSand(int cell, double x, double y, double z, int kind) {
        add(cell, kind == 0 ? SAND : kind == 1 ? DUST : SNOW, 1f);
        float w = kind == 1 ? 0.7f : 1f;
        addPos(cell, SAND_X, w, x, y, z);
    }

    /** Weight of the loose ground of a cell (sand + 0.7 dust + snow), the weight of its position sums. */
    public float sandWeight(int cell) {
        return get(cell, SAND) + 0.7f * get(cell, DUST) + get(cell, SNOW);
    }

    /** A sea column at the shore; (nx, nz) points from the water to the land beside it. */
    public void addSeaEdge(int cell, double x, double y, double z, float nx, float nz) {
        add(cell, SEA, 1f);
        addPos(cell, SEA_X, 1f, x, y, z);
        add(cell, SEA_NX, nx);
        add(cell, SEA_NZ, nz);
    }

    public void addLakeEdge(int cell, double x, double y, double z) {
        add(cell, LAKE, 1f);
        addPos(cell, LAKE_X, 1f, x, y, z);
    }

    /**
     * A river column: its current strength (0.3..1) if {@code known}, whether it lies at a
     * bank, and whether it is broken water (rapids: a drop to a neighbour, flowing water).
     */
    public void addRiver(int cell, double x, double y, double z, float strength, boolean known, boolean bank, boolean rapid) {
        add(cell, RIVER_WATER, 1f);
        if (known) {
            add(cell, RIVER_KNOWN, 1f);
            add(cell, RIVER_STRENGTH, strength);
        }
        if (rapid) add(cell, RAPIDS, 1f);
        if (bank) {
            add(cell, BANK, 1f);
            addPos(cell, BANK_X, 1f, x, y, z);
        }
        int i = cell * FIELDS;
        v[i + RIVER_YMIN] = Math.min(v[i + RIVER_YMIN], (float) y);
        v[i + RIVER_YMAX] = Math.max(v[i + RIVER_YMAX], (float) y);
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
