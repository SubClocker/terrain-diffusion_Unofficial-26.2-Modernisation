package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

import java.nio.file.Path;
import java.util.concurrent.ConcurrentMap;

/**
 * The world somebody works for: the folder its list of settlements is kept in (null: nowhere), the number of the settings
 * the list depends on, and which of the worlds opened in this game it is. The same world opened again is another one.
 *
 * <p>Work on a list goes on for minutes on threads of its own, and it may end after another world has been opened. So whoever
 * works something out that is to be kept takes the home first, before anything is looked up, and asks {@link #still} once the
 * last value is known. If it is, all of it is of this world, and it goes into this world's folder, however late; if not, part of
 * it may be another world's, and it is dropped and worked out again when somebody needs it. What the worker holds from before
 * (a {@link SettlementIndex.Settlement}, a {@link CoastLights.Light}) says itself which world it is of.
 */
record Home(Path dir, long stamp, int world) {
    private static volatile Home now = new Home(null, Long.MIN_VALUE, 0);

    /** The world that is open, as far as {@link SettlementIndex#checkStamp} has looked. */
    static Home now() {
        return now;
    }

    /** Another world, or other settings, from here on. To be called before anything of the last one is cleared away. */
    static Home next(Path dir, long stamp) {
        synchronized (Home.class) {
            return now = new Home(dir, stamp, now.world + 1);
        }
    }

    /**
     * Whether this world is open and its settings are the same, asked once the last value of some work is known. Not for who has
     * been let go ({@link LocalTerrainProvider#letGo}): until he is through he goes on with less than there is, and writes nothing down.
     */
    boolean still() {
        SettlementIndex.checkStamp();
        return this == now && !LocalTerrainProvider.letGo();
    }

    /**
     * Keeps a value in one of the maps that are cleared for another world, unless one has been opened already.
     *
     * @return what is to be used: what another thread has put there in the meantime, else {@code value}
     */
    <K, V> V put(ConcurrentMap<K, V> map, K key, V value) {
        synchronized (Home.class) {
            V there = this == now ? map.putIfAbsent(key, value) : null;
            return there == null ? value : there;
        }
    }
}
