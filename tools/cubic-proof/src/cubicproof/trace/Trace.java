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
 * -Dtd.trace=file: in which order each thread of the game works on chunks where cliffs are asked for, one line a step (thread, begin and end in
 * microseconds, step, chunk x, chunk z), and what the caches of the cliffs threw out and had to make a second time. A node or a column that a thread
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
    private static final class Mine {
        final String thread;
        final List<String> lines = new ArrayList<>();
        final Map<Long, int[]> nodes = new HashMap<>();
        final Map<Long, Integer> columns = new HashMap<>();
        long since;
        boolean again;
        /** Nodes made the first time or for more rows, and those made again: how many, and nanoseconds; columns alike, only how many. */
        long first, firstTime, twice, twiceTime, columnFirst, columnTwice, asked;

        Mine(String thread) {
            this.thread = thread;
        }
    }

    /** A column is asked for. */
    public static void asked() {
        MINE.get().asked++;
    }

    /** A thread has done one step of a chunk, begun at {@code since} (nanoseconds). */
    public static void step(String step, int cx, int cz, long since) {
        List<String> lines = MINE.get().lines;
        synchronized (lines) {
            lines.add((since - START) / 1000 + "," + (System.nanoTime() - START) / 1000 + ',' + step + ',' + cx + ',' + cz);
        }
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
        StringBuilder out = new StringBuilder("# " + machine + "\nthread,begin,end,step,chunkx,chunkz\n");
        int threads = 0;
        for (Mine m : ALL) {
            threads++;
            synchronized (m.lines) {
                for (String l : m.lines) out.append(m.thread).append(',').append(l).append('\n');
            }
            long[] q = {m.first, m.firstTime, m.twice, m.twiceTime, m.columnFirst, m.columnTwice, m.asked, m.lines.size()};
            for (int i = 0; i < 8; i++) n[i] += q[i];
        }
        try {
            Files.writeString(Path.of(System.getProperty("td.trace")), out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return String.format("caches of the cliffs (" + machine + "): %d threads asked %,d times, %d steps of chunks; hardness made the first time or for more rows %d times, %.0f ms; made again because it was thrown out %d times, %.0f ms; columns %d and again %d",
                threads, n[6], n[7], n[0], n[1] / 1e6, n[2], n[3] / 1e6, n[4], n[5]);
    }

    private Trace() {
    }
}
