package cubicproof.trace;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * -Dtd.trace=file: in which order each thread of the game asks for cliffs, one line whenever a thread goes on to another chunk (thread, time in
 * microseconds, step, chunk x, chunk z), and what their caches threw out and had to make a second time. A node or a column that a thread
 * makes again although it had it before, with the same rows asked for, was thrown out by another place in the same slot.
 */
public final class Trace {
    private static final long START = System.nanoTime();
    private static final ConcurrentLinkedQueue<Mine> ALL = new ConcurrentLinkedQueue<>();
    private static final ThreadLocal<Mine> MINE = ThreadLocal.withInitial(() -> {
        Mine m = new Mine(Thread.currentThread().getName());
        ALL.add(m);
        return m;
    });
    private static final StackWalker WALK = StackWalker.getInstance();

    private static final class Mine {
        final String thread;
        final List<String> lines = new ArrayList<>();
        final Map<Long, int[]> nodes = new HashMap<>();
        final Map<Long, Integer> columns = new HashMap<>();
        long at = Long.MIN_VALUE, since;
        boolean again;
        /** Nodes made the first time or for more rows, and those made again: how many, and nanoseconds; columns alike, only how many. */
        long first, firstTime, twice, twiceTime, columnFirst, columnTwice, asked;
        final java.util.Set<Long> chunks = new java.util.HashSet<>();

        Mine(String thread) {
            this.thread = thread;
        }
    }

    /** A column is asked for. */
    public static void asked(int x, int z) {
        Mine m = MINE.get();
        m.asked++;
        long at = (long) (x >> 4) << 32 | z >> 4 & 0xffffffffL;
        if (at == m.at) return;
        m.at = at;
        m.chunks.add(at);
        String step = WALK.walk(f -> f.map(StackWalker.StackFrame::getMethodName).filter(n -> n.contains("doFill") || n.contains("buildSurface") || n.contains("applyBiomeDecoration") || n.contains("applyCarvers") || n.contains("createStructures")
                || n.contains("getBaseHeight") || n.contains("getBaseColumn") || n.contains("fillFromNoise")).findFirst().orElse("other"));
        m.lines.add((System.nanoTime() - START) / 1000 + "," + step.replaceAll(".*\\$(?=[a-zA-Z])", "") + ',' + (x >> 4) + ',' + (z >> 4));
    }

    /** A column was not in its slot. */
    public static void column(int x, int z) {
        Mine m = MINE.get();
        if (m.columns.merge((long) x << 32 | z & 0xffffffffL, 1, Integer::sum) == 1) m.columnFirst++;
        else m.columnTwice++;
    }

    public static void before(int x, int z, int lo, int hi) {
        Mine m = MINE.get();
        int[] had = m.nodes.get((long) x << 32 | z & 0xffffffffL);
        m.again = had != null && had[0] <= lo && had[1] >= hi;
        if (had == null) m.nodes.put((long) x << 32 | z & 0xffffffffL, new int[]{lo, hi});
        else {
            had[0] = Math.min(had[0], lo);
            had[1] = Math.max(had[1], hi);
        }
        m.since = System.nanoTime();
    }

    public static void after() {
        Mine m = MINE.get();
        long t = System.nanoTime() - m.since;
        if (m.again) {
            m.twice++;
            m.twiceTime += t;
        } else {
            m.first++;
            m.firstTime += t;
        }
    }

    public static final boolean ON = System.getProperty("td.trace") != null;

    /** Forgets everything so far. */
    public static void reset() {
        ALL.clear();
    }

    /** Writes the lines and says the sums. */
    public static String write() {
        long[] n = new long[8];
        String machine = Runtime.getRuntime().availableProcessors() + " processors, max.bg.threads " + System.getProperty("max.bg.threads", "not set");
        StringBuilder out = new StringBuilder("# " + machine + "\nthread,microseconds,step,chunkx,chunkz\n");
        int threads = 0;
        java.util.Set<Long> chunks = new java.util.HashSet<>();
        for (Mine m : ALL) {
            threads++;
            for (String l : List.copyOf(m.lines)) out.append(m.thread).append(',').append(l).append('\n');
            long[] q = {m.first, m.firstTime, m.twice, m.twiceTime, m.columnFirst, m.columnTwice, m.asked, m.lines.size()};
            for (int i = 0; i < 8; i++) n[i] += q[i];
            chunks.addAll(m.chunks);
        }
        try {
            Files.writeString(Path.of(System.getProperty("td.trace")), out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return String.format("caches of the cliffs (" + machine + "): %d threads asked %,d times, in %d chunks, %d goings on; hardness made the first time or for more rows %d times, %.0f ms; made again because it was thrown out %d times, %.0f ms; columns %d and again %d",
                threads, n[6], chunks.size(), n[7], n[0], n[1] / 1e6, n[2], n[3] / 1e6, n[4], n[5]);
    }

    private Trace() {
    }
}
