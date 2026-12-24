package com.github.xandergos.terraindiffusionmc.golden;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * A 64-bit checksum of everything an object holds, bit by bit: arrays of any depth, records and plain objects (every
 * instance field, private ones too, in the order of the class), lists, and maps (whatever their order). Two values have the
 * same sum only if every float in them has the same bits (NaN and -0 included).
 */
public final class Digest {
    private long h = 0x243F6A8885A308D3L;
    private final IdentityHashMap<Object, Integer> seen = new IdentityHashMap<>();

    private Digest() {
    }

    public static String of(Object... values) {
        Digest d = new Digest();
        for (Object v : values) d.add(v);
        return String.format("%016x", d.h);
    }

    private void mix(long v) {
        h = (h ^ v) * 0x9E3779B97F4A7C15L;
        h ^= h >>> 29;
    }

    private void add(Object o) {
        if (o == null) {
            mix(-7);
            return;
        }
        if (o instanceof Float f) {
            mix(Float.floatToRawIntBits(f));
            return;
        }
        if (o instanceof Double f) {
            mix(Double.doubleToRawLongBits(f));
            return;
        }
        if (o instanceof Number n) {
            mix(n.longValue());
            return;
        }
        if (o instanceof Boolean || o instanceof Character || o instanceof CharSequence) {
            for (char c : o.toString().toCharArray()) mix(c);
            return;
        }
        if (o instanceof Enum<?> e) {
            mix(e.ordinal());
            return;
        }
        Integer at = seen.putIfAbsent(o, seen.size());
        if (at != null) {
            mix(at + 0x5000_0000_0000L);
            return;
        }
        if (o instanceof RiverRouter.Lake l) {
            lake(l);
            return;
        }
        Class<?> c = o.getClass();
        if (c.isArray()) {
            array(o);
            return;
        }
        if (o instanceof Collection<?> l) {
            mix(l.size());
            for (Object x : l) add(x);
            return;
        }
        if (o instanceof Map<?, ?> m) {
            // the sum of the entries' own sums: the same whatever order the map keeps them in
            long s = 0;
            for (Map.Entry<?, ?> e : m.entrySet()) s += Long.parseUnsignedLong(of(e.getKey(), e.getValue()), 16);
            mix(m.size());
            mix(s);
            return;
        }
        if (!c.getName().startsWith("com.github.xandergos")) throw new IllegalArgumentException("cannot sum a " + c.getName());
        for (Field f : fields(c)) {
            try {
                f.setAccessible(true);
                add(f.get(o));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** A lake by what it answers, not by how it keeps its pixels. */
    private void lake(RiverRouter.Lake l) {
        mix(l.ci);
        mix(l.cj);
        for (float f : new float[]{l.level, l.minI, l.minJ, l.maxI, l.maxJ}) mix(Float.floatToRawIntBits(f));
        mix(l.samples());
        mix(l.finePixels());
        for (float i = l.minI - 1.5f; i <= l.maxI + 2; i++)
            for (float j = l.minJ - 1.5f; j <= l.maxJ + 2; j++) mix(l.covers(i, j) ? 1 : 0);
    }

    /** Where a cell's rivers are counted from: the middle of the world at scales 1 to 8, so no part of the sums made before it was kept; and how much of the store it takes. */
    private static final java.util.Set<String> COUNTED_FROM = java.util.Set.of("oi", "oj", "seen", "kept");

    private static List<Field> fields(Class<?> c) {
        List<Field> out = new ArrayList<>();
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass())
            for (Field f : k.getDeclaredFields())
                if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic() && !(k == RiverRouter.CellRivers.class && COUNTED_FROM.contains(f.getName()))) out.add(f);
        return out;
    }

    private void array(Object a) {
        int n = Array.getLength(a);
        mix(n);
        switch (a) {
            case float[] v -> { for (float x : v) mix(Float.floatToRawIntBits(x)); }
            case double[] v -> { for (double x : v) mix(Double.doubleToRawLongBits(x)); }
            case int[] v -> { for (int x : v) mix(x); }
            case short[] v -> { for (short x : v) mix(x); }
            case byte[] v -> { for (byte x : v) mix(x); }
            case long[] v -> { for (long x : v) mix(x); }
            case char[] v -> { for (char x : v) mix(x); }
            case boolean[] v -> { for (boolean x : v) mix(x ? 1 : 0); }
            default -> { for (Object x : (Object[]) a) add(x); }
        }
    }
}
