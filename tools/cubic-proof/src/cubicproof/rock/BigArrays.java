package cubicproof.rock;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Who holds the largest arrays of numbers: goes from the server and the window through everything they hold and writes down the way to each. */
final class BigArrays {
    private static final Map<Class<?>, List<Field>> FIELDS = new HashMap<>();

    static String find(int leastBytes, Object... roots) {
        IdentityHashMap<Object, Object> from = new IdentityHashMap<>(1 << 20);
        ArrayDeque<Object> todo = new ArrayDeque<>();
        List<Object> big = new ArrayList<>();
        for (Object r : roots) if (r != null && from.put(r, r) == null) todo.add(r);
        while (!todo.isEmpty() && from.size() < 6_000_000) {
            Object o = todo.poll();
            if (bytes(o) >= leastBytes) big.add(o);
            if (o.getClass().isArray()) {
                if (o instanceof Object[] a) for (Object x : a) add(from, todo, o, x);
                continue;
            }
            for (Field f : fields(o.getClass())) {
                try {
                    add(from, todo, o, f.get(o));
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
            try { // what Java keeps closed is asked by its own means
                if (o instanceof Collection<?> c) for (Object x : c.toArray()) add(from, todo, o, x);
                else if (o instanceof Map<?, ?> m) for (var e : new ArrayList<>(m.entrySet())) {
                    add(from, todo, o, e.getKey());
                    add(from, todo, o, e.getValue());
                }
                else if (o instanceof java.util.concurrent.atomic.AtomicReference<?> r) add(from, todo, o, r.get());
                else if (o instanceof java.util.concurrent.atomic.AtomicReferenceArray<?> r) for (int i = 0; i < r.length(); i++) add(from, todo, o, r.get(i));
                else if (o instanceof java.util.Optional<?> r) add(from, todo, o, r.orElse(null));
                else if (o instanceof java.util.concurrent.CompletableFuture<?> r && r.isDone() && !r.isCompletedExceptionally()) add(from, todo, o, r.join());
            } catch (RuntimeException e) {
                // somebody else is at it: what it holds is missed this time
            }
        }
        big.sort((a, b) -> Long.compare(bytes(b), bytes(a)));
        StringBuilder s = new StringBuilder("gone through " + from.size() + " objects; ");
        for (Object a : big.subList(0, Math.min(14, big.size()))) {
            s.append(String.format("%.2f MB %s by ", bytes(a) / 1e6, a.getClass().getSimpleName()));
            Object at = a;
            for (int i = 0; i < 7 && from.get(at) != at; i++) {
                Object p = from.get(at);
                s.append(name(p, at)).append(i < 6 ? " < " : "");
                at = p;
            }
            s.append("; ");
        }
        return s.toString();
    }

    private static void add(IdentityHashMap<Object, Object> from, ArrayDeque<Object> todo, Object by, Object x) {
        if (x == null || x instanceof String || x instanceof Number || x instanceof Class<?> || x instanceof ClassLoader || x instanceof Thread || x instanceof ThreadLocal<?> || x instanceof java.lang.ref.Reference<?> || x instanceof Enum<?>) return;
        if (from.putIfAbsent(x, by) == null) todo.add(x);
    }

    private static long bytes(Object o) {
        return switch (o) {
            case long[] a -> a.length * 8L;
            case int[] a -> a.length * 4L;
            case byte[] a -> a.length;
            case short[] a -> a.length * 2L;
            case float[] a -> a.length * 4L;
            case double[] a -> a.length * 8L;
            case Object[] a -> a.length * 4L;
            default -> 0;
        };
    }

    private static String name(Object by, Object x) {
        String c = by.getClass().getName().replaceAll(".*\\.", "");
        for (Field f : fields(by.getClass())) {
            try {
                if (f.get(by) == x) return c + "." + f.getName();
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        return c;
    }

    private static List<Field> fields(Class<?> type) {
        return FIELDS.computeIfAbsent(type, k -> {
            List<Field> l = new ArrayList<>();
            for (Class<?> c = k; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                    try {
                        f.setAccessible(true);
                        l.add(f);
                    } catch (RuntimeException e) {
                        break; // Java's own, closed
                    }
                }
            }
            return l;
        });
    }
}
