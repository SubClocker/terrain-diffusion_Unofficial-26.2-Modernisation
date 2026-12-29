package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Self-checking test (run its main with a game folder that holds the terrain models; only their settings are read): the plans of
 * settlements are the same made ahead of time ({@link SettlementAhead}) as when a chunk asks for them, in any order, with others
 * at the same time, after a failure and after a closing in the middle; what is made ahead reads no ground that would not be read
 * anyway, is not told of or written down before somebody needs it, and ends soon after its world. On the made-up coast of
 * {@link WorldChangeCheck}. With {@code ahead.places} the number of settlements (6), with {@code ahead.closing} one of the moments of
 * closing (all).
 */
public final class SettlementAheadCheck {
    private static final int R = WorldChangeCheck.R;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        System.out.flush();
        if (!ok) bad++;
    }

    // ------------------------------------------------------------------ what a plan is

    /** A number made of everything a plan holds, but which of the worlds opened in this game it is of. */
    private static long sum(SettlementPlan p) {
        try {
            return sum(p, new IdentityHashMap<>());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long mix(long a, long b) {
        long h = a * 0x9E3779B97F4A7C15L + b;
        h = (h ^ h >>> 29) * 0xBF58476D1CE4E5B9L;
        return h ^ h >>> 32;
    }

    private static long sum(Object o, IdentityHashMap<Object, Integer> seen) throws IllegalAccessException {
        switch (o) {
            case null -> {
                return 1;
            }
            case Double d -> {
                return Double.doubleToRawLongBits(d);
            }
            case Float f -> {
                return Float.floatToRawIntBits(f);
            }
            case Number n -> {
                return n.longValue();
            }
            case Boolean b -> {
                return b ? 3 : 2;
            }
            case Enum<?> e -> {
                return e.name().hashCode();
            }
            case String s -> {
                return s.hashCode();
            }
            default -> {
            }
        }
        Class<?> c = o.getClass();
        if (c.isHidden()) return 4;   // (a function)
        if (c.getName().startsWith("net.minecraft.")) return o.toString().hashCode();
        Integer at = seen.putIfAbsent(o, seen.size());
        if (at != null) return mix(at, 5);
        long h = c.getSimpleName().hashCode();
        if (c.isArray()) {
            for (int i = 0; i < Array.getLength(o); i++) h = mix(h, sum(Array.get(o, i), seen));
            return h;
        }
        if (o instanceof List<?> l) {
            for (Object q : l) h = mix(h, sum(q, seen));
            return h;
        }
        if (o instanceof Map<?, ?> m) {
            List<Map.Entry<?, ?>> l = new ArrayList<>(m.entrySet());
            l.sort(Comparator.comparing(e -> String.valueOf(e.getKey())));
            for (Map.Entry<?, ?> e : l) h = mix(mix(h, sum(e.getKey(), seen)), sum(e.getValue(), seen));
            return h;
        }
        if (o instanceof Collection<?> s) {
            for (Object q : s) h += mix(sum(q, new IdentityHashMap<>()), 6);
            return h;
        }
        if (!c.getName().startsWith("com.github.xandergos.")) return mix(h, o.toString().hashCode());
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass())
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getName().equals("world")) continue;
                f.setAccessible(true);
                h = mix(h, sum(f.get(o), seen));
            }
        return h;
    }

    // ------------------------------------------------------------------ the world

    /** Ground of the finished world that was read, how often, and which time from here it is refused (1: the next), as when the terrain models fail once. */
    private static final Set<Long> READ = Collections.synchronizedSet(new TreeSet<>());
    private static final AtomicInteger ASKED = new AtomicInteger(), FAIL = new AtomicInteger();

    /** Whether it is the memory that fails: nobody notes that as ground that is missing. */
    private static volatile boolean MEMORY;
    /** How much the one who works ahead had computed at each of his questions. */
    private static final List<Long> WHEN = Collections.synchronizedList(new ArrayList<>());

    private static void setup(Path game) throws Exception {
        SettlementListCheck.game(game);
        SettlementListCheck.castles(true);
        SettlementListCheck.blocks();
        Field f = WorldScaleManager.class.getDeclaredField("currentScale");
        f.setAccessible(true);
        f.set(null, WorldChangeCheck.SCALE);
        Method submit = LocalTerrainProvider.class.getDeclaredMethod("submitToInferenceThread", Callable.class);
        submit.setAccessible(true);
        // reading ground is a question to the terrain models, as in the game: it is refused to who is let go
        WorldChangeCheck.read = () -> {
            if (Thread.currentThread() == WorldChangeCheck.late) WHEN.add(ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime());
            try {
                submit.invoke(null, (Callable<Void>) () -> null);
            } catch (InvocationTargetException e) {
                throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        };
        WorldChangeCheck.land();
        var land = Terrain.source;
        Terrain.source = (x, z, t) -> {
            ASKED.incrementAndGet();
            if (FAIL.get() > 0 && FAIL.decrementAndGet() == 0) {
                if (MEMORY) throw new OutOfMemoryError("for once, on purpose");
                throw new IllegalStateException("refused once, on purpose");
            }
            READ.add(SettlementIndex.key(x, z));
            return land.tile(x, z, t);
        };
    }

    /** The world that was closed is open again: what is asked for its land is not refused any more. */
    private static void again() throws ReflectiveOperationException {
        Field f = LocalTerrainProvider.class.getDeclaredField("world");
        f.setAccessible(true);
        f.set(null, LocalTerrainProvider.Wish.withTiles());
    }

    /** The settlements that are planned: a port, the largest, and each with the nearest of its neighbours. */
    private static List<long[]> places(int n) {
        List<SettlementIndex.Placed> all = new ArrayList<>(SettlementIndex.in(0, 0, R, R));
        all.removeIf(p -> SettlementIndex.onGround(p) == null);
        all.sort(Comparator.comparingInt((SettlementIndex.Placed p) -> -p.s().buildings()).thenComparingLong(p -> p.s().id()));
        long port = WorldChangeCheck.port(0).id();
        List<SettlementIndex.Placed> out = new ArrayList<>(all.stream().filter(p -> p.s().id() == port).toList());
        for (SettlementIndex.Placed p : all) {
            if (out.size() >= n) break;
            if (!out.contains(p)) out.add(p);
            all.stream().filter(q -> !out.contains(q)).min(Comparator.comparingDouble(q -> Math.hypot(q.x() - p.x(), q.s().z() - p.s().z()))).ifPresent(out::add);
        }
        return out.stream().map(p -> new long[]{p.x(), p.s().z(), p.s().id()}).toList();
    }

    private static SettlementIndex.Placed listed(long[] q) {
        return SettlementIndex.in((int) q[0], (int) q[1], (int) q[0] + 1, (int) q[1] + 1).stream().filter(p -> p.s().id() == q[2]).findFirst().orElseThrow();
    }

    private static SettlementPlan demand(long[] q) {
        return SettlementPlanner.plan(SettlementIndex.onGround(listed(q)).s());
    }

    /** Plans a place ahead of time, held at step {@code at} of reading ground (-1: not held). */
    private static Thread ahead(long[] q, int at) {
        CountDownLatch known = new CountDownLatch(1);
        WorldChangeCheck.steps = 0;
        WorldChangeCheck.stop = at;
        WorldChangeCheck.held = new CountDownLatch(1);
        WorldChangeCheck.go = new CountDownLatch(1);
        Thread t = SettlementAhead.PLANS.start(() -> {
            try {
                known.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return () -> SettlementAhead.plan(listed(q), (int) q[0], (int) q[1]);
        });
        WorldChangeCheck.late = t;
        known.countDown();
        return t;
    }

    /** The plan of a place that is being made or is made, whoever makes it; null for none. */
    @SuppressWarnings("unchecked")
    private static Shared<SettlementPlan> begun(long id) throws ReflectiveOperationException {
        return (Shared<SettlementPlan>) making(id, "plan");
    }

    /** Whether the log says that somebody waited for the plan of a place. */
    private static boolean waited(long id) throws ReflectiveOperationException {
        return (Long) making(id, "waited") != 0;
    }

    private static Object making(long id, String field) throws ReflectiveOperationException {
        Field all = SettlementPlanner.class.getDeclaredField("CACHE");
        all.setAccessible(true);
        Object making = ((Map<Long, ?>) all.get(null)).get(id);
        if (making == null) return null;
        Field f = making.getClass().getDeclaredField(field);
        f.setAccessible(true);
        return f.get(making);
    }

    /** What is known of a place to whoever does not plan it. */
    private static String told(long[] q, Path w) throws Exception {
        return (SettlementPlanner.peek(q[2]) == null ? "" : " a plan") + written(q, w);
    }

    /** What is written down of the plan of a place. */
    private static String written(long[] q, Path w) throws Exception {
        String s = "";
        if (SettlementBook.of(q[2]) != null) s += " an entry in the book";
        Path maps = w.resolve("settlement_maps");
        if (Files.isDirectory(maps)) try (Stream<Path> l = Files.list(maps)) {
            if (l.anyMatch(f -> f.getFileName().toString().equals(Long.toHexString(q[2]) + ".dat"))) s += " a map";
        }
        return s;
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("ahead");
        long t0 = System.nanoTime();
        var cpu = ManagementFactory.getThreadMXBean();
        try {
            setup(Path.of(args[0]));
            final long A = WorldChangeCheck.seed(42);
            SettlementIndex.setForTools(WorldChangeCheck.SCALE, A, 1);
            SettlementIndex.open(null, null);
            WorldChangeCheck.about = WorldChangeCheck.about();
            List<long[]> places = places(Integer.getInteger("ahead.places", 6));
            final int n = places.size();
            long[] want = new long[n];
            int[] steps = new int[n];

            // on demand, one after the other
            Path w = tmp.resolve("demand");
            WorldChangeCheck.open(w, A);
            READ.clear();
            int largest = 0, most = 0;
            for (int k = 0; k < n; k++) {
                long[] q = places.get(k);
                SettlementIndex.onGround(listed(q));
                SettlementPlan[] p = new SettlementPlan[1];
                WorldChangeCheck.worker(() -> p[0] = demand(q), -1).join();
                steps[k] = WorldChangeCheck.steps;
                want[k] = sum(p[0]);
                if (p[0].buildings.size() > most) {
                    most = p[0].buildings.size();
                    largest = k;
                }
                System.out.printf("   %d: %s, %d buildings%s, ground read %d times%n", k, p[0].name, p[0].buildings.size(), p[0].rejected ? ", REJECTED" : "", steps[k]);
            }
            Set<Long> land = new TreeSet<>(READ);
            WorldChangeCheck.all();
            WorldChangeCheck.close(w);
            Map<String, String> files = WorldChangeCheck.files(w);
            check("the sum of a plan tells settlements apart", java.util.Arrays.stream(want).distinct().count() == n);

            // ahead of time, in the other order; nobody is told, until somebody asks
            w = tmp.resolve("ahead");
            WorldChangeCheck.open(w, A);
            for (long[] q : places) SettlementIndex.onGround(listed(q));
            READ.clear();
            String told = "";
            for (int k = n - 1; k >= 0; k--) {
                ahead(places.get(k), -1).join();
                told += told(places.get(k), w);
            }
            Set<Long> read = new TreeSet<>(READ);
            read.removeAll(land);
            check("made ahead of time nobody is told of a plan:" + told, told.isEmpty());
            check("ground read ahead of time that no chunk would have asked for: " + read.size() + " of " + land.size() + " tiles", read.isEmpty() && !land.isEmpty());
            READ.clear();
            for (int k = 0; k < n; k++) {
                SettlementPlan p = demand(places.get(k));
                check("made ahead of time, in the other order: plan " + k + " is the same, and nobody waited", sum(p) == want[k] && !waited(places.get(k)[2]));
            }
            check("and nothing is left to be read for them: " + READ.size(), READ.isEmpty());
            told = told(places.get(0), w);
            check("asked for, it is told of:" + told, told.contains("plan") && told.contains("book"));
            WorldChangeCheck.all();
            WorldChangeCheck.close(w);
            String d = WorldChangeCheck.difference(files, WorldChangeCheck.files(w));
            check("the world's folder is the same" + d, d.isEmpty());

            // chunks ask for it and for its neighbour while it is being made
            for (int part = 0; part < 3; part++) {
                w = tmp.resolve("together" + part);
                WorldChangeCheck.open(w, A);
                for (int k = 0; k + 1 < n; k += 2) {
                    int at = part == 0 ? 1 : Math.max(1, steps[k] * part / 3), a = k, b = k + 1;
                    Thread t = ahead(places.get(k), at);
                    WorldChangeCheck.held.await(120, TimeUnit.SECONDS);
                    long[] got = new long[4];
                    List<Thread> all = new ArrayList<>();
                    for (int i = 0; i < got.length; i++) {
                        int m = i;
                        Thread c = new Thread(() -> got[m] = sum(demand(places.get(m % 2 == 0 ? a : b))), "chunk " + i);
                        all.add(c);
                        c.start();
                    }
                    Thread.sleep(100);
                    WorldChangeCheck.go.countDown();
                    for (Thread c : all) c.join();
                    t.join();
                    check("asked for at step " + at + " of " + steps[k] + " while it is made, and its neighbour too: " + k + " and " + b, got[0] == want[a] && got[2] == want[a] && got[1] == want[b] && got[3] == want[b]);
                    // (held at the first question it may only look yet where the place stands, and no chunk is held up by that)
                    boolean early = begun(places.get(a)[2]).early();
                    check("   and the log says that " + (early ? "somebody waited" : "a chunk planned it itself"), early == waited(places.get(a)[2]) && (early || part == 0));
                }
                for (int k = 0; k < n; k++) if (sum(demand(places.get(k))) != want[k]) check("plan " + k + " afterwards", false);
                WorldChangeCheck.all();
                WorldChangeCheck.close(w);
                d = WorldChangeCheck.difference(files, WorldChangeCheck.files(w));
                check("the world's folder is the same" + d, d.isEmpty());
            }

            // the ground can not be had, once: at the first question, in the middle and at the last (known from an undisturbed plan), there for want of memory
            for (int turn = 0, last = 0; turn < 4; turn++) {
                int at = turn < 2 ? turn : turn == 2 ? (last + 1) / 2 : last;
                w = tmp.resolve("failed" + turn);
                WorldChangeCheck.open(w, A);
                SettlementIndex.onGround(listed(places.get(0)));
                ASKED.set(0);
                MEMORY = turn == 3;
                FAIL.set(at);
                ahead(places.get(0), -1).join();
                if (turn == 0) {
                    last = ASKED.get();
                    WorldChangeCheck.all();
                    WorldChangeCheck.close(w);
                    check("undisturbed it asks for ground " + last + " times", last > 3);
                    continue;
                }
                check((MEMORY ? "the memory" : "the terrain") + " fails at question " + at + " of " + last + " while it is made ahead: nothing is kept", FAIL.get() == 0 && told(places.get(0), w).isEmpty());
                check("and who needs it gets all of it", sum(demand(places.get(0))) == want[0]);
                FAIL.set(0);
                for (int k = 1; k < n; k++) demand(places.get(k));
                WorldChangeCheck.all();
                WorldChangeCheck.close(w);
                d = WorldChangeCheck.difference(files, WorldChangeCheck.files(w));
                check("the world's folder is the same" + d, d.isEmpty());
            }

            // where he computes longest between two questions for ground, nobody but himself can find out that the world is closed
            long[] big = places.get(largest);
            w = tmp.resolve("busy");
            WorldChangeCheck.open(w, A);
            SettlementIndex.onGround(listed(big));
            WHEN.clear();
            ahead(big, -1).join();
            int busy = 1;
            for (int k = 1; k < WHEN.size(); k++) if (WHEN.get(k) - WHEN.get(k - 1) > WHEN.get(busy) - WHEN.get(busy - 1)) busy = k;
            System.out.printf("   longest without a question: %.0f ms of computing, after step %d of %d%n", (WHEN.get(busy) - WHEN.get(busy - 1)) / 1e6, busy, WHEN.size());
            WorldChangeCheck.all();
            WorldChangeCheck.close(w);

            // the world is closed in the middle: there (0), at a question for ground, and some time after the last
            int[] moments = {0, 1, steps[largest] / 2, steps[largest], -5, -20, -40};
            Integer only = Integer.getInteger("ahead.closing");
            for (int at : only == null ? moments : new int[]{only}) for (boolean waits : new boolean[]{false, true}) {
                Path a = tmp.resolve("closed" + at + waits);
                WorldChangeCheck.open(a, A);
                SettlementIndex.onGround(listed(big));
                Thread t = ahead(big, at > 0 ? at : at == 0 ? busy : steps[largest]);
                boolean there = WorldChangeCheck.held.await(120, TimeUnit.SECONDS);
                if (at <= 0) {
                    WorldChangeCheck.go.countDown();
                    long c = cpu.getThreadCpuTime(t.threadId());
                    while (t.isAlive() && cpu.getThreadCpuTime(t.threadId()) - c < Math.max(5, -at) * 1_000_000L) Thread.onSpinWait();
                }
                boolean under = t.isAlive();
                Shared<SettlementPlan> begun = begun(big[2]);
                long[] got = new long[1];
                Thread chunk = new Thread(() -> got[0] = sum(demand(big)), "finishes a chunk");
                if (waits) {
                    chunk.start();
                    chunk.join(100);
                }
                LocalTerrainProvider.Behind.drop();
                LocalTerrainProvider.dropWorld();
                long s = System.nanoTime(), c = Math.max(0, cpu.getThreadCpuTime(t.threadId())), used = 0;
                WorldChangeCheck.go.countDown();
                while (t.isAlive()) {
                    used = Math.max(used, cpu.getThreadCpuTime(t.threadId()) - c);
                    Thread.sleep(1);
                }
                double wall = (System.nanoTime() - s) / 1e6;
                String how = at > 0 ? "at step " + at + " of " + steps[largest] : at == 0 ? "5 ms after step " + busy + " of " + steps[largest] : "after " + -at + " ms of computing" + (under ? "" : " (it was through)");
                check(String.format("closed %s: the thread ends after %.0f ms, with %.0f ms of computing", how, wall, used / 1e6), there && used < 300_000_000L);
                if (at == 0) check("   he has found that out himself", under && begun != null && begun.getNow(null).reason.contains("given up"));
                chunk.join();
                if (waits) check("   who finishes a chunk gets the whole plan", got[0] == want[largest]);
                String left = "";
                if (!waits) left = written(big, a);
                WorldChangeCheck.close(a);
                if (!waits) {   // (the list and the lights it needed are, whole)
                    left += written(big, a);
                    if (Files.readString(a.resolve("book.txt")).contains("id=" + big[2])) left += " an entry in the book";
                    for (String f : WorldChangeCheck.files(a).values()) if (f.contains("settlement " + big[2] + " ")) left += " its place in the book of roads";
                    check("   and nothing of it is written down" + left, left.isEmpty());
                }
                again();
                WorldChangeCheck.open(a, A);
                for (int k = 0; k < n; k++) if (sum(demand(places.get(k))) != want[k]) check("plan " + k + " afterwards", false);
                WorldChangeCheck.all();
                WorldChangeCheck.close(a);
                d = WorldChangeCheck.difference(files, WorldChangeCheck.files(a));
                check("   opened again the world is as if never disturbed" + d, d.isEmpty());
            }

            // what is made next: only where there is new ground, the nearest to the players first
            WorldChangeCheck.open(tmp.resolve("next"), A);
            for (SettlementIndex.Placed p : SettlementIndex.in(0, 0, R, R)) SettlementIndex.onGround(p);
            int x = (int) big[0], z = (int) big[1];
            check("no new ground: nothing is planned, though a player stands there", SettlementAhead.wanted(new int[]{x, z}, 256) == null);
            SettlementAhead.made(x + 300, z);
            check("new ground far from all players: nothing is planned", SettlementAhead.wanted(new int[]{x + 20_000, z}, 256) == null);
            SettlementAhead.made(x + 300, z);
            Runnable next = SettlementAhead.wanted(new int[]{x + 300, z}, 256);
            check("new ground beside a settlement: a plan is wanted", next != null);
            int made = 0;
            for (; next != null && made < 20; made++) {
                Runnable r = next;
                SettlementAhead.PLANS.start(() -> r).join();
                if (made == 0) {
                    READ.clear();
                    check("   that of this settlement: " + READ.size(), sum(demand(big)) == want[largest] && READ.isEmpty());
                }
                SettlementAhead.made(x + 300, z);
                next = SettlementAhead.wanted(new int[]{x + 300, z}, 256);
            }
            check("   each once: " + made, made > 0 && made < 20);
            WorldChangeCheck.close(tmp.resolve("next"));
        } finally {
            SettlementIndex.close();
            TownMap.open(null);
            try (Stream<Path> s = Files.walk(tmp)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.printf("%s, %.0f s%n", bad == 0 ? "ALL PASS" : bad + " FAILED", (System.nanoTime() - t0) / 1e9);
        System.exit(bad == 0 ? 0 : 1);
    }
}
