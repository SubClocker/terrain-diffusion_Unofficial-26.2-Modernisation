package com.github.xandergos.terraindiffusionmc.indoor;

/**
 * A change counter per 16-block section (hashed into a fixed table): bumped when a block changes its thermal
 * properties, so a room knows it must be measured again. A collision only causes an extra rescan.
 */
public final class SectionStamps {
    private SectionStamps() {
    }

    private static final int[] TABLE = new int[1 << 16];

    public static int index(int secX, int secY, int secZ) {
        return (secX * 73856093 ^ secY * 19349663 ^ secZ * 83492791) & 0xFFFF;
    }

    public static int get(int index) {
        return TABLE[index];
    }

    /** A block changed thermally at (x, y, z). Any thread; a lost increment only delays a rescan. */
    public static void bump(int x, int y, int z) {
        TABLE[index(x >> 4, y >> 4, z >> 4)]++;
    }
}
