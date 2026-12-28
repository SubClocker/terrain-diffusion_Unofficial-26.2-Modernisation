package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * What was asked for last, up to so many bytes: when another value would take more, those not asked for the longest go. For
 * pieces of ground that neighbouring tiles share. Tiles are made by their distance from a player, in rings, so what a ring
 * shares with the next must still be here when that is made: a store too small for a ring helps next to nothing, and its
 * pieces are worked out again and again. Whoever uses it holds its lock, as with any map ({@link WorldCaches#kept} empties it).
 */
final class ByteStore<K, V> extends LinkedHashMap<K, V> {
    /** What an entry takes besides its value: the key, its links, the headers of arrays. */
    private static final long ENTRY = 160;

    private final long most;
    private final transient ToLongFunction<V> size;
    private long bytes, highest;

    /** @param size bytes of a value */
    ByteStore(long most, ToLongFunction<V> size) {
        super(64, 0.75f, true);
        this.most = most;
        this.size = size;
    }

    @Override
    public V put(K key, V value) {
        V was = super.put(key, value);
        bytes += size.applyAsLong(value) + (was == null ? ENTRY : -size.applyAsLong(was));
        for (Iterator<Map.Entry<K, V>> i = entrySet().iterator(); bytes > most && i.hasNext(); ) {
            bytes -= size.applyAsLong(i.next().getValue()) + ENTRY;
            i.remove();
        }
        highest = Math.max(highest, bytes);
        return was;
    }

    @Override
    public V remove(Object key) {
        V was = super.remove(key);
        if (was != null) bytes -= size.applyAsLong(was) + ENTRY;
        return was;
    }

    @Override
    public void clear() {
        super.clear();
        bytes = 0;
    }

    /** Bytes held now, the most there may be, and the most there were. */
    long bytes() {
        return bytes;
    }

    long most() {
        return most;
    }

    long highest() {
        return highest;
    }
}
