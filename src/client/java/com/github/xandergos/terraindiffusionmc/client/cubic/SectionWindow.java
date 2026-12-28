package com.github.xandergos.terraindiffusionmc.client.cubic;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/**
 * Which sections of a tall world Sodium gets to know. It makes an object for every section of every column the window holds: 1,443 a column,
 * 900,000 at view distance 12. It draws none that lies farther up or down than the view distance, so it is only told those round the camera: as many
 * up and down as to the sides, and a few more, so that they do not change with every step.
 */
public final class SectionWindow {
    /** What a renderer does with one section. */
    @FunctionalInterface
    public interface Section {
        void at(int x, int y, int z);
    }

    /** Sections the camera may climb or fall before the window follows. */
    static final int SLACK = 2;

    private final LongOpenHashSet columns = new LongOpenHashSet();
    private final int reach, worldLow, worldHigh;
    private int middle, low, high;

    /** @param viewDistance in columns; the renderer looks one section farther */
    public SectionWindow(int viewDistance, int worldLow, int worldHigh, int cameraSection) {
        this.reach = viewDistance + 1 + SLACK;
        this.worldLow = worldLow;
        this.worldHigh = worldHigh;
        lie(cameraSection);
    }

    /** The most sections of one column that are known at a time. */
    public static int most(int viewDistance) {
        return 2 * (viewDistance + 1 + SLACK) + 1;
    }

    private void lie(int cameraSection) {
        middle = Math.clamp(cameraSection, worldLow, worldHigh);
        low = Math.max(worldLow, middle - reach);
        high = Math.min(worldHigh, middle + reach);
    }

    public void columnAdded(int x, int z, Section add) {
        columns.add(key(x, z));
        for (int y = low; y <= high; y++) add.at(x, y, z);
    }

    public void columnRemoved(int x, int z, Section remove) {
        columns.remove(key(x, z));
        for (int y = low; y <= high; y++) remove.at(x, y, z);
    }

    /** Before a picture: lets the window follow the camera. What is left behind goes first, so that its places are free. */
    public boolean follow(int cameraSection, Section add, Section remove) {
        int c = Math.clamp(cameraSection, worldLow, worldHigh);
        if (Math.abs(c - middle) <= SLACK) return false;
        int oldLow = low, oldHigh = high;
        lie(c);
        for (int step = 0; step < 2; step++) {
            for (LongIterator i = columns.iterator(); i.hasNext(); ) {
                long k = i.nextLong();
                int x = (int) k, z = (int) (k >> 32);
                if (step == 0) {
                    for (int y = oldLow; y <= oldHigh; y++) if (y < low || y > high) remove.at(x, y, z);
                } else {
                    for (int y = low; y <= high; y++) if (y < oldLow || y > oldHigh) add.at(x, y, z);
                }
            }
        }
        return true;
    }

    public int columns() {
        return columns.size();
    }

    public int low() {
        return low;
    }

    public int high() {
        return high;
    }

    private static long key(int x, int z) {
        return x & 0xffffffffL | (long) z << 32;
    }
}
