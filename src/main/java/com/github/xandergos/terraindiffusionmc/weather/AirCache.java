package com.github.xandergos.terraindiffusionmc.weather;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The caches of {@link WeatherService}'s point diagnoses (FINAL_ATMOSPHERE §9.1), server thread only (callers on other
 * threads bypass them):
 * <ul>
 *   <li>near: the last {@value #NEAR} full results; a query within 8 blocks horizontally and 4 vertically of one, at
 *   most {@value #MAX_AGE} ticks old and of the same generation, takes it (a player asking about where it stands);</li>
 *   <li>LRU: 256 full and 256 lite results keyed by (x&gt;&gt;3, y&gt;&gt;3, z&gt;&gt;3, generation), at most
 *   {@value #MAX_AGE} ticks old (the sun and the clock move on within a generation);</li>
 *   <li>section: {@code mcTemperature} per (x&gt;&gt;4, z&gt;&gt;4, y&gt;&gt;3), 4096 entries, 100 ticks.</li>
 * </ul>
 * The generation folds the clock's, the regional view's, the micro field's and the override's, so a new view, a clock
 * jump or a {@code /weather} command never serves an older answer.
 */
final class AirCache {
    private AirCache() {}

    static final int NEAR = 32, LRU = 256, MAX_AGE = 20;
    static final int SECTION_ENTRIES = 4096, SECTION_TICKS = 100;

    private record Near(double x, double y, double z, long tick, long gen, WeatherService.AirDetail detail) {}

    private record Key(int bx, int by, int bz, long gen) {}

    private record Timed<T>(long tick, T value) {}

    private static final Near[] NEARS = new Near[NEAR];
    private static int nearNext;
    private static final LinkedHashMap<Key, Timed<WeatherService.AirDetail>> FULL = lru();
    private static final LinkedHashMap<Key, Timed<WeatherService.Air>> LITE = lru();
    private static final java.util.HashMap<Long, Timed<Float>> SECTION = new java.util.HashMap<>();
    private static long hits, misses;

    private static <T> LinkedHashMap<Key, T> lru() {
        return new LinkedHashMap<>(LRU * 2, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, T> eldest) {
                return size() > LRU;
            }
        };
    }

    private static Key key(double x, double y, double z, long gen) {
        return new Key((int) Math.floor(x) >> 3, (int) Math.floor(y) >> 3, (int) Math.floor(z) >> 3, gen);
    }

    static WeatherService.AirDetail full(double x, double y, double z, long tick, long gen) {
        for (Near n : NEARS) {
            if (n != null && n.gen == gen && tick - n.tick >= 0 && tick - n.tick < MAX_AGE
                    && Math.abs(n.x - x) <= 8 && Math.abs(n.z - z) <= 8 && Math.abs(n.y - y) <= 4) {
                hits++;
                return n.detail;
            }
        }
        Timed<WeatherService.AirDetail> t = FULL.get(key(x, y, z, gen));
        if (t != null && tick - t.tick >= 0 && tick - t.tick < MAX_AGE) {
            hits++;
            return t.value;
        }
        misses++;
        return null;
    }

    static void putFull(double x, double y, double z, long tick, long gen, WeatherService.AirDetail d) {
        NEARS[nearNext] = new Near(x, y, z, tick, gen, d);
        nearNext = (nearNext + 1) % NEAR;
        FULL.put(key(x, y, z, gen), new Timed<>(tick, d));
    }

    static WeatherService.Air lite(double x, double y, double z, long tick, long gen) {
        Timed<WeatherService.Air> t = LITE.get(key(x, y, z, gen));
        if (t != null && tick - t.tick >= 0 && tick - t.tick < MAX_AGE) {
            hits++;
            return t.value;
        }
        misses++;
        return null;
    }

    static void putLite(double x, double y, double z, long tick, long gen, WeatherService.Air a) {
        LITE.put(key(x, y, z, gen), new Timed<>(tick, a));
    }

    private static long sectionKey(int x, int y, int z) {
        return ((long) (x >> 4) & 0x3FFFFF) << 42 | ((long) (z >> 4) & 0x3FFFFF) << 20 | ((long) (y >> 3) & 0xFFFFF);
    }

    /** The cached mcTemperature of the section of block (x, y, z), NaN when none is fresh. */
    static float section(int x, int y, int z, long tick) {
        Timed<Float> t = SECTION.get(sectionKey(x, y, z));
        return t != null && tick - t.tick >= 0 && tick - t.tick < SECTION_TICKS ? t.value : Float.NaN;
    }

    static void putSection(int x, int y, int z, long tick, float v) {
        if (SECTION.size() >= SECTION_ENTRIES) SECTION.clear();
        SECTION.put(sectionKey(x, y, z), new Timed<>(tick, v));
    }

    /** Drops everything (a new generation makes old entries unreachable anyway; this frees them). */
    static void clear() {
        java.util.Arrays.fill(NEARS, null);
        FULL.clear();
        LITE.clear();
        SECTION.clear();
    }

    /** Hits and misses since start, for {@code /td-weather perf}. */
    static long[] stats() {
        return new long[]{hits, misses};
    }
}
