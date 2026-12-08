package com.github.xandergos.terraindiffusionmc.indoor.core;

import java.util.Arrays;

/**
 * A room found by {@link RoomScanner}: its air cells and what its shell does thermally (pure, immutable). Powers in W,
 * conductances in W/K, heat capacity in J/K.
 */
public final class RoomShell {
    /** Depths (blocks below the outdoor surface) of the ground-coupling bins. */
    public static final float[] BIN_DEPTH = {0.5f, 1.5f, 2.5f, 4f, 6f, 9f};

    /** Smallest packed cell of the room (stable while the room is unchanged). */
    public final long id;
    /** Packed cells ({@link #pack}), sorted. */
    public final long[] cells;
    public final int minX, minY, minZ, maxX, maxY, maxZ;
    /** The cell nearest the room's middle, where the outdoor air is read. */
    public final int repX, repY, repZ;
    /** Conduction through the shell to the outdoor air. */
    public final float ua;
    /** Leakage of doors, gaps and openings. */
    public final float leak;
    /**
     * Openings that vent warm air by the stack effect (an open roof hatch counts 1, an open door or gate in a wall 1/2):
     * their exchange grows with the room's excess over the outdoor air ({@link RoomPhysics#VENT_K}).
     */
    public final float vents;
    /**
     * Infiltration of outdoor air through the shell as a whole, the partitions' share ({@link #partInfil}) included.
     */
    public final float infil;
    /** Heat capacity of the air, the shell and what stands inside. */
    public final float c;
    /** Heat given off by blocks (furnaces, fires, lava, torches...). */
    public final float qSrc;
    /** Sunlit glass facing up, and facing north, east, south, west (sum of the panes' transmission). */
    public final float solarUp;
    public final float[] solarSide;
    public final int floorFaces, glassFaces;
    /** Ground conductance per depth bin ({@link #BIN_DEPTH}). */
    public final float[] gBins;
    /** The outdoor ground surface around the room (block y of the top ground block). */
    public final int ysurf;
    public final int airFaces, groundFaces, interiorFaces;
    /**
     * Partitions: faces whose far side, behind one or two wall layers, is enclosed air outside this room (another room,
     * the room upstairs, a closed porch...). They are grouped by touching far cells; each group has the packed far cell
     * it is looked up by (its smallest) and its conductance {@link #partU} (conduction through the layers between two
     * inside air films, plus the leaks of its doors and gaps: the same from either side). Not in {@link #ua},
     * {@link #leak} or {@link #vents}: whoever measures the room decides what lies beyond. When that is enclosed air
     * (a room, a cave) the group exchanges {@code partU + partInfil} with it; when it turns out to be outdoors (under
     * eaves, a porch roof, in a doorway niche) the group is an outside face like any other: {@link #partOutUa},
     * {@link #partOutLeak} and {@link #partOutVents} go to the outdoor air and its infiltration stays in {@link #infil}.
     */
    public final long[] partCells;
    public final float[] partU;
    /** Per partition group: conduction with the outside air film, leak and stack vents when its far air is outdoors. */
    public final float[] partOutUa, partOutLeak, partOutVents;
    /** Per partition group: its faces' share of {@link #infil} (drawn from the air beyond when that is enclosed). */
    public final float[] partInfil;
    public final int partFaces;

    public RoomShell(long id, long[] cells, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                     int repX, int repY, int repZ, float ua, float leak, float vents, float infil, float c, float qSrc,
                     float solarUp, float[] solarSide, int floorFaces, int glassFaces, float[] gBins, int ysurf,
                     int airFaces, int groundFaces, int interiorFaces, long[] partCells, float[] partU, float[] partOutUa,
                     float[] partOutLeak, float[] partOutVents, float[] partInfil, int partFaces) {
        this.id = id;
        this.cells = cells;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.repX = repX;
        this.repY = repY;
        this.repZ = repZ;
        this.ua = ua;
        this.leak = leak;
        this.vents = vents;
        this.infil = infil;
        this.c = c;
        this.qSrc = qSrc;
        this.solarUp = solarUp;
        this.solarSide = solarSide;
        this.floorFaces = floorFaces;
        this.glassFaces = glassFaces;
        this.gBins = gBins;
        this.ysurf = ysurf;
        this.airFaces = airFaces;
        this.groundFaces = groundFaces;
        this.interiorFaces = interiorFaces;
        this.partCells = partCells;
        this.partU = partU;
        this.partOutUa = partOutUa;
        this.partOutLeak = partOutLeak;
        this.partOutVents = partOutVents;
        this.partInfil = partInfil;
        this.partFaces = partFaces;
    }

    /** Number of air cells. */
    public int size() {
        return cells.length;
    }

    public boolean contains(int x, int y, int z) {
        return Arrays.binarySearch(cells, pack(x, y, z)) >= 0;
    }

    /** Total ground conductance. */
    public float g() {
        float s = 0f;
        for (float v : gBins) s += v;
        return s;
    }

    /** Total conductance of the partitions to enclosed air beyond them (infiltration through them included). */
    public float gPart() {
        float s = 0f;
        for (int k = 0; k < partU.length; k++) s += partU[k] + partInfil[k];
        return s;
    }

    /** Conductance to the outdoor air: conduction, leaks and infiltration (partitions: their infiltration only). */
    public float uaTotal() {
        return ua + leak + infil;
    }

    public boolean hasGlass() {
        return glassFaces > 0;
    }

    public boolean hasSideGlass() {
        return solarSide[0] + solarSide[1] + solarSide[2] + solarSide[3] > 0f;
    }

    /** Packs a cell as Minecraft's {@code BlockPos.asLong} does. */
    public static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFFL);
    }

    public static int unpackX(long p) {
        return (int) (p >> 38);
    }

    public static int unpackY(long p) {
        return (int) (p << 52 >> 52);
    }

    public static int unpackZ(long p) {
        return (int) (p << 26 >> 38);
    }
}
