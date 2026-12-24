package cubicproof;

import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What making the map of a planet costs before a world can start, step by step and without the game: the time that passes, the work of the
 * thread that makes it and the work of all threads together. Time that passes without work is waiting for a core or for the other threads.
 */
public final class PlanetStart {
    private static final String MOD = "com.github.xandergos.terraindiffusionmc.";
    private static final int DEEP = Integer.getInteger("td.deep", 2);

    public static void main(String[] a) throws Exception {
        // (a game folder without a game; the files of the models are taken as they lie there, nothing is fetched)
        Class<?> fabric = net.fabricmc.loader.impl.FabricLoaderImpl.class;
        var dir = java.nio.file.Path.of(a[3]);
        var set = fabric.getDeclaredMethod("setGameDir", java.nio.file.Path.class);
        set.setAccessible(true);
        set.invoke(net.fabricmc.loader.impl.FabricLoaderImpl.INSTANCE, dir);
        var config = fabric.getDeclaredField("configDir");
        config.setAccessible(true);
        config.set(net.fabricmc.loader.impl.FabricLoaderImpl.INSTANCE, dir.resolve("config"));
        var ready = com.github.xandergos.terraindiffusionmc.pipeline.ModelAssetManager.class.getDeclaredField("READY");
        ready.setAccessible(true);
        ((java.util.concurrent.atomic.AtomicBoolean) ready.get(null)).set(true);
        long seed = Long.parseLong(a[0]);
        ContinentSize size = ContinentSize.valueOf(a[1]);
        var cpu = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        var threads = ManagementFactory.getThreadMXBean();
        for (int run = 1; run <= Integer.parseInt(a[2]); run++) {
            Thread me = Thread.currentThread();
            Map<String, double[]> steps = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
            boolean[] over = {false};
            Thread watch = new Thread(() -> {
                long wall = System.nanoTime(), own = threads.getThreadCpuTime(me.threadId()), all = cpu.getProcessCpuTime();
                while (!over[0]) {
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException e) {
                        return;
                    }
                    String s = step(me.getStackTrace());
                    long w = System.nanoTime(), o = threads.getThreadCpuTime(me.threadId()), l = cpu.getProcessCpuTime();
                    double[] v = steps.computeIfAbsent(s, k -> new double[3]);
                    v[0] += (w - wall) / 1e9;
                    v[1] += (o - own) / 1e9;
                    v[2] += (l - all) / 1e9;
                    wall = w;
                    own = o;
                    all = l;
                }
            }, "watch");
            watch.setDaemon(true);
            long t = System.nanoTime(), own = threads.getCurrentThreadCpuTime(), all = cpu.getProcessCpuTime();
            Thread cut = new Thread(() -> {
                System.out.printf("CUT OFF after %.1f s, own work of the thread %.1f s, all threads %.1f s; load %.0f; what it had done by then:%n", (System.nanoTime() - t) / 1e9,
                        (threads.getThreadCpuTime(me.threadId()) - own) / 1e9, (cpu.getProcessCpuTime() - all) / 1e9, cpu.getSystemLoadAverage());
                print(steps);
            });
            Runtime.getRuntime().addShutdownHook(cut);
            watch.start();
            PlanetMap m = new PlanetMap(seed, size, true);
            double s = (System.nanoTime() - t) / 1e9;
            over[0] = true;
            watch.join();
            System.out.printf("run %d: %.1f s, own work %.1f s, all threads %.1f s; load %.0f on %d cores; %s%n", run, s, (threads.getCurrentThreadCpuTime() - own) / 1e9,
                    (cpu.getProcessCpuTime() - all) / 1e9, cpu.getSystemLoadAverage(), Runtime.getRuntime().availableProcessors(), m.polarSummary());
            Runtime.getRuntime().removeShutdownHook(cut);
            print(steps);
        }
    }

    private static void print(Map<String, double[]> steps) {
        new ArrayList<>(steps.entrySet()).stream().sorted((x, y) -> Double.compare(y.getValue()[0], x.getValue()[0])).limit(16)
                .forEach(e -> System.out.printf("  %5.1f s, own %5.1f, all %5.1f  %s%n", e.getValue()[0], e.getValue()[1], e.getValue()[2], e.getKey()));
    }

    private static String step(StackTraceElement[] s) {
        List<String> own = new ArrayList<>();
        for (int i = s.length - 1; i >= 0 && own.size() <= DEEP; i--) {
            String c = s[i].getClassName();
            if (!c.startsWith(MOD)) continue;
            String n = c.substring(c.lastIndexOf('.') + 1) + "." + s[i].getMethodName().replaceAll("lambda\\$(\\w+)\\$\\d+", "$1");
            if (!own.contains(n)) own.add(n);
        }
        return own.isEmpty() ? "?" : String.join(" > ", own);
    }
}
