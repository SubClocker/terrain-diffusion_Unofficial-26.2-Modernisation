package com.github.xandergos.terraindiffusionmc.world;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The contents of chunk containers that hold one block or one biome throughout, once for each value: all empty sections
 * of all worlds hold the same ones. They are never written to (see {@code PalettedContainerStorageMixin}).
 */
public final class SharedContents {
    /** Both sides weak: a biome belongs to a world and goes with it, and its contents go with the last container. */
    private static final Map<Object, Shared> BY_VALUE = new WeakHashMap<>();

    private record Shared(WeakReference<Object> contents, WeakReference<Object> palette) {
    }

    private SharedContents() {
    }

    /** The contents that all containers full of {@code value} hold: {@code mine} if there are none yet. */
    public static Object of(Object value, Object mine, Object palette) {
        synchronized (BY_VALUE) {
            Shared s = BY_VALUE.get(value);
            Object theirs = s == null ? null : s.contents.get();
            if (theirs != null) return theirs;
            BY_VALUE.put(value, new Shared(new WeakReference<>(mine), new WeakReference<>(palette)));
            return mine;
        }
    }

    /** Whether this palette, which says {@code value}, belongs to shared contents. */
    public static boolean holds(Object value, Object palette) {
        synchronized (BY_VALUE) {
            Shared s = value == null ? null : BY_VALUE.get(value);
            return s != null && s.palette.get() == palette;
        }
    }
}
