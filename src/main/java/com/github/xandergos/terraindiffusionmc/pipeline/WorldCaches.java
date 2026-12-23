package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Everything the mod has worked out for the world that is open and keeps in static fields. One game opens several worlds
 * one after the other, often with the same seed and other settings, and what is kept is known by its place, not by every
 * setting it depends on. So all of it goes whenever a world is opened, also when it is the same world again (options of
 * the file may have changed), when it is closed, and when the explorer shows another seed: {@link #empty}, called with
 * every change of world ({@link WorldPipeline#setWorld}, {@link LocalTerrainProvider#closeWorld}).
 *
 * <p>A static map that holds something of a world is made with {@link #kept}; anything else that does tells how it is
 * emptied with {@link #also}. What is kept by thread cannot be emptied from here: it compares {@link #number} (which is
 * part of {@link LocalTerrainProvider#cacheStamp}). {@code WorldCachesCheck}, part of the build, fails on a static field
 * that does none of this.
 */
public final class WorldCaches {
    private static volatile int number = 1;
    private static final List<Map<?, ?>> MAPS = new CopyOnWriteArrayList<>();
    private static final List<Other> OTHERS = new CopyOnWriteArrayList<>();

    private record Other(Class<?> in, String field, Runnable empty) {
    }

    private WorldCaches() {
    }

    /** The number of the world that is open: another one after every change of world. */
    public static int number() {
        return number;
    }

    /**
     * Whether something made in world {@code world} is of the world that is open. What is not is good for no further lookup:
     * a worker still busy with a closed world gives up there.
     */
    public static boolean open(int world) {
        return world == number;
    }

    /** Has {@code map} emptied at every change of world. Whoever changes the map must hold its lock or go through {@link #put}. */
    public static <M extends Map<?, ?>> M kept(M map) {
        MAPS.add(map);
        return map;
    }

    /** As {@link #kept} for a static field that is no map: {@code empty} lets go of what it holds. */
    public static void also(Class<?> in, String field, Runnable empty) {
        OTHERS.add(new Other(in, field, empty));
    }

    /**
     * Keeps what was worked out from world {@code world} on ({@link #number} before the work began), unless another world is
     * open by now: work of the last world may end after its caches were emptied.
     */
    public static <K, V> void put(Map<K, V> map, K key, V value, int world) {
        synchronized (map) {
            if (world == number) map.put(key, value);
        }
    }

    /** {@link #put} that leaves what another thread put there in the meantime. @return what is to be used */
    public static <K, V> V putIfAbsent(Map<K, V> map, K key, V value, int world) {
        synchronized (map) {
            V there = world == number ? map.putIfAbsent(key, value) : null;
            return there == null ? value : there;
        }
    }

    /** Lets go of everything worked out so far. The settings of the world to come must be set before. */
    static synchronized void empty() {
        // first the number: whoever is still at work for the last world puts nothing in from here on
        number++;
        for (Map<?, ?> m : MAPS) {
            synchronized (m) {
                m.clear();
            }
        }
        for (Other o : OTHERS) o.empty.run();
    }

    /** Whether the value of a static field is emptied from here (for the check). */
    static boolean knows(Class<?> in, String field, Object value) {
        for (Map<?, ?> m : MAPS) if (m == value) return true;
        for (Other o : OTHERS) if (o.in == in && o.field.equals(field)) return true;
        return false;
    }
}
