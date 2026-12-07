package com.github.xandergos.terraindiffusionmc.indoor;

/**
 * A change counter per 16-block section of the overworld (hashed into a fixed table): bumped when a block changes its
 * thermal properties, so a room knows it must be measured again, with the game tick of the last change. A collision
 * only causes an extra rescan.
 */
public final class SectionStamps {
    private SectionStamps() {
    }

    private static final int[] TABLE = new int[1 << 16];
    private static final int[] LAST = new int[1 << 16];

    public static int index(int secX, int secY, int secZ) {
        return (secX * 73856093 ^ secY * 19349663 ^ secZ * 83492791) & 0xFFFF;
    }

    public static int get(int index) {
        return TABLE[index];
    }

    /** Whether the section changed within {@code window} ticks before {@code tick}. */
    public static boolean changedSince(int index, long tick, int window) {
        int d = (int) tick - LAST[index];
        return TABLE[index] != 0 && d >= 0 && d <= window;
    }

    /** A block changed thermally at (x, y, z) at game tick {@code tick}. Any thread; a lost write only delays a rescan. */
    public static void bump(int x, int y, int z, long tick) {
        int i = index(x >> 4, y >> 4, z >> 4);
        TABLE[i]++;
        LAST[i] = (int) tick;
    }

    /**
     * The sections around a box (blocks, with a margin) and their stamps now: {@link #unchanged} says whether any of
     * them changed since.
     */
    static final class Watch {
        final int[] idx, stamp;

        Watch(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, int margin) {
            int sx0 = (minX - margin) >> 4, sx1 = (maxX + margin) >> 4;
            int sy0 = (minY - margin) >> 4, sy1 = (maxY + margin) >> 4;
            int sz0 = (minZ - margin) >> 4, sz1 = (maxZ + margin) >> 4;
            int n = (sx1 - sx0 + 1) * (sy1 - sy0 + 1) * (sz1 - sz0 + 1), k = 0;
            idx = new int[n];
            stamp = new int[n];
            for (int x = sx0; x <= sx1; x++) {
                for (int y = sy0; y <= sy1; y++) {
                    for (int z = sz0; z <= sz1; z++) {
                        idx[k] = index(x, y, z);
                        stamp[k] = TABLE[idx[k]];
                        k++;
                    }
                }
            }
        }

        boolean unchanged() {
            for (int i = 0; i < idx.length; i++) if (TABLE[idx[i]] != stamp[i]) return false;
            return true;
        }

        boolean changedSince(long tick, int window) {
            for (int i : idx) if (SectionStamps.changedSince(i, tick, window)) return true;
            return false;
        }
    }
}
