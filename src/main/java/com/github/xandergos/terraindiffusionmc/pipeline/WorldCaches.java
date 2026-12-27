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
 *
 * <p>The same question for every kind of file of a world that is not written on the server's own thread: does it go into the
 * folder of the world it was worked out from? Two rules answer it. The folder, the settings in the file's head and
 * {@link #number} are taken when the work starts, never asked for at its end. And the work is whole only if the number is still
 * the same once its last value is known: then it is written, into its own folder also when the world has been closed a moment
 * later; otherwise it is dropped (half of it may be another world's) and done again the next time. How each kind does it:
 * <ul>
 * <li>explorer names and waypoints: the path comes from the server that got the request, list and file change under one lock
 * <li>explorer tiles, the rivers' blocks and their pieces of coarse terrain: the folder is named after the world's key, taken at
 *     the start; what was made while the world changed is not kept
 * <li>explorer exports: a file of their own, given up when the world is closed
 * <li>gcm/boundary.bin, state.bin and climatology.bin of a planet: folder and seed belong to the service, which waits for its
 *     threads when it stops
 * <li>planet/map.bin (the finished map of a planet, {@link KeptPlanet}): folder and seed are taken before the map is made, and
 *     what is being written is given up when the world is closed
 * <li>settlements/r.x.z.dat and l.x.z.dat (where settlements and coast lights stand): their {@code Home} is taken before the
 *     region is made and asked after its last value; written into the home's folder
 * <li>settlement_maps/&lt;id&gt;.dat: the planner takes the folder before it plans, and drops the map with the plan
 * <li>the settlements' book (Minecraft's saved data): the planner holds the book of the world it plans for
 * <li>Minecraft's saved data (weather clock, indoor melt, the world's settings): the world's own, server thread only
 * <li>the snowpack's points (also Minecraft's saved data): written by the snow's thread too, which takes the save and the number
 *     when its work is handed over
 * </ul>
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
