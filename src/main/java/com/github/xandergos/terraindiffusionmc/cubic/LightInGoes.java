package com.github.xandergos.terraindiffusionmc.cubic;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.Arrays;

/** The changed blocks of one light update in a tall world: side by side and from the top down; the window stops when its time is up. */
public final class LightInGoes implements LongIterator {
    /** So many blocks may wait for their new light, 8 bytes each, before they are worked through; the window looks at the clock more often. */
    public static int most = 4 << 20, mostWindow = 1 << 15;
    /** How long one go may take in the window: a third of the time from picture to picture, within these bounds. */
    public static long window = 2_000_000, windowMost = 100_000_000;
    /** For the check without a game: every engine counts as the window's. */
    public static boolean always;

    public final int mostWaiting;
    private final long[] places;
    private final long end;
    private int left;

    /** @param since when this engine's last go began, so that light goes on at the same pace where pictures are slow */
    public LightInGoes(LongOpenHashSet changed, boolean isWindow, long since) {
        places = changed.toLongArray();
        Arrays.sort(places);
        left = places.length;
        mostWaiting = isWindow || always ? mostWindow : most;
        long now = System.nanoTime();
        end = isWindow ? now + Math.clamp((now - since) / 3, window, windowMost) : always ? now + window : Long.MAX_VALUE;
    }

    @Override
    public boolean hasNext() {
        return left > 0 && (end == Long.MAX_VALUE || left == places.length || System.nanoTime() - end < 0);
    }

    @Override
    public long nextLong() {
        return places[--left];
    }

    /** What is left for the next go. */
    public void rest(LongOpenHashSet changed) {
        for (int i = 0; i < left; i++) changed.add(places[i]);
    }
}
