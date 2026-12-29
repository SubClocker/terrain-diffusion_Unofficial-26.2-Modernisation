package cubicproof;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What a thread was at while something took long: looked at every few milliseconds from outside. It waited for the terrain of a tile
 * (which one, and what the terrain's own thread was at meanwhile), for a chunk, for a lock, stood still for a memory clean-up, worked
 * itself, or was ready to work and had no core.
 */
final class Waits extends Thread {
    private static final String MOD = "com.github.xandergos.terraindiffusionmc.";
    private final Thread at;
    private final int every;
    private final Map<String, Integer> kinds = new TreeMap<>(), terrain = new TreeMap<>();
    private final TreeSet<String> tiles = new TreeSet<>();
    private int samples, land;
    private long from, cpu, clean;
    private volatile boolean on;
    private Thread maker;

    Waits(Thread at, int every) {
        super("td-waits");
        this.at = at;
        this.every = every;
        setDaemon(true);
        start();
    }

    private static long cleanUps() {
        long n = 0;
        for (var g : ManagementFactory.getGarbageCollectorMXBeans()) n += Math.max(0, g.getCollectionTime());
        return n;
    }

    private long cpu() {
        return ManagementFactory.getThreadMXBean().getThreadCpuTime(at.threadId());
    }

    synchronized void begin() {
        kinds.clear();
        terrain.clear();
        tiles.clear();
        samples = land = 0;
        clean = cleanUps();
        cpu = cpu();
        from = System.nanoTime();
        on = true;
    }

    /** Whether the terrain had a part in it: in how many of a hundred looks. */
    synchronized int land() {
        return samples == 0 ? 0 : 100 * land / samples;
    }

    synchronized String end() {
        on = false;
        double all = (System.nanoTime() - from) / 1e6, own = (cpu() - cpu) / 1e6;
        StringBuilder b = new StringBuilder(String.format("%.0f ms: %.0f ms of its own on a core, %d ms memory clean-ups, %d looks:", all, own, cleanUps() - clean, samples));
        shares(b, kinds, samples);
        if (!tiles.isEmpty()) b.append("; tiles being made: ").append(tiles);
        if (!terrain.isEmpty()) {
            b.append("; the terrain's thread meanwhile:");
            shares(b, terrain, terrain.values().stream().mapToInt(i -> i).sum());
        }
        return b.toString();
    }

    private static void shares(StringBuilder b, Map<String, Integer> m, int all) {
        m.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).limit(6).forEach(e -> b.append(String.format(" %d %% %s,", 100 * e.getValue() / Math.max(1, all), e.getKey())));
        if (b.charAt(b.length() - 1) == ',') b.setLength(b.length() - 1);
    }

    @Override
    public void run() {
        try {
            while (true) {
                Thread.sleep(every);
                if (on) look();
            }
        } catch (InterruptedException e) {
            // the end
        }
    }

    private synchronized void look() {
        if (!on) return;
        StackTraceElement[] s = at.getStackTrace();
        Thread.State state = at.getState();
        if (s.length == 0) return;
        samples++;
        boolean parked = state == State.WAITING || state == State.TIMED_WAITING, tile = false, chunk = false, pipeline = false;
        for (StackTraceElement e : s) {
            tile |= e.getMethodName().equals("genHeightmap");
            pipeline |= e.getClassName().startsWith(MOD + "pipeline.") || e.getClassName().startsWith(MOD + "hydro.");
            chunk |= e.getMethodName().startsWith("getChunk") && e.getClassName().endsWith("ServerChunkCache");
        }
        if (pipeline) land++;
        String kind = state == State.BLOCKED ? "waits for a lock at " + place(s) : parked && tile ? "waits for a tile, asked by " + asker(s) : parked && pipeline ? "waits for the terrain's thread at " + place(s)
                : parked && chunk ? "waits for a chunk, asked by " + place(s) : parked ? "waits at " + place(s) : "works at " + place(s);
        kinds.merge(kind, 1, Integer::sum);
        if (parked && pipeline) {
            try {
                var f = LocalTerrainProvider.class.getDeclaredField("PENDING");
                f.setAccessible(true);
                for (Object k : ((Map<?, ?>) f.get(null)).keySet()) {
                    var i = k.getClass().getDeclaredMethod("i1");
                    var j = k.getClass().getDeclaredMethod("j1");
                    i.setAccessible(true);
                    j.setAccessible(true);
                    tiles.add(j.invoke(k) + "," + i.invoke(k));
                }
            } catch (ReflectiveOperationException e) {
                tiles.add(e.toString());
            }
            if (maker == null || !maker.isAlive()) for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().equals("terrain-diffusion-inference")) maker = t;
            if (maker != null) terrain.merge(maker.getState() == State.RUNNABLE ? stage(maker.getStackTrace()) : maker.getState().toString().toLowerCase(java.util.Locale.ROOT), 1, Integer::sum);
        }
    }

    /** The innermost place in the mod or, without one, in the game. */
    private static String place(StackTraceElement[] s) {
        for (String own : new String[]{MOD, "net.minecraft."}) for (StackTraceElement e : s)
            if (e.getClassName().startsWith(own)) return name(e);
        return name(s[0]);
    }

    /** Who asked for a tile: the innermost place outside the terrain provider. */
    private static String asker(StackTraceElement[] s) {
        for (StackTraceElement e : s) if (e.getClassName().startsWith(MOD) && !e.getClassName().contains("LocalTerrainProvider")) return name(e);
        return place(s);
    }

    /** The step of a tile's making: the place just inside the provider, with the innermost one of the mod. */
    private static String stage(StackTraceElement[] s) {
        String step = null;
        for (StackTraceElement e : s) {
            if (e.getClassName().contains("LocalTerrainProvider")) break;
            if (e.getClassName().startsWith(MOD) || e.getClassName().contains("tdstore")) step = name(e);
        }
        return step == null ? place(s) : step;
    }

    private static String name(StackTraceElement e) {
        return e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1) + "." + e.getMethodName();
    }

    /** In the game: says of every tick of the server that took over {@code ms} what the thread was at. */
    static void ticks(int ms) {
        Waits[] w = new Waits[1];
        long[] t = new long[1];
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.START_SERVER_TICK.register(s -> {
            if (w[0] == null || w[0].at != s.getRunningThread()) {
                if (w[0] != null) w[0].interrupt();
                w[0] = new Waits(s.getRunningThread(), 10);
            }
            t[0] = System.nanoTime();
            w[0].begin();
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(s -> {
            long n = System.nanoTime() - t[0];
            ticks++;
            if (n < ms * 1_000_000L) {
                w[0].on = false;
                return;
            }
            String text = w[0].end();
            slow++;
            if (w[0].land() > 0) byLand++;
            if (slow <= 400) System.out.println("[tick] " + (w[0].land() > 0 ? "with land " : "") + text);
        });
    }

    static volatile int ticks, slow, byLand;

    static String ticks() {
        return String.format("%d ticks of the server, %d of them over 50 ms, %d of those with the terrain in them", ticks, slow, byLand);
    }
}
