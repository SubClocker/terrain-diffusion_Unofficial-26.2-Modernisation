package cubicproof.cost;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.concurrent.atomic.AtomicLong;

/** Processor time (not the clock's: the machine is shared) of the light thread and of the server's ticks. */
public final class Meter {
    static final ThreadMXBean CPU = ManagementFactory.getThreadMXBean();
    public static volatile boolean wide;
    static final AtomicLong LIGHT = new AtomicLong(), TICK = new AtomicLong(), TICKS = new AtomicLong();
    private static final ThreadLocal<Long> SINCE = new ThreadLocal<>();

    public static void begin() {
        SINCE.set(CPU.getCurrentThreadCpuTime());
    }

    public static void endLight() {
        LIGHT.addAndGet(CPU.getCurrentThreadCpuTime() - SINCE.get());
    }

    static void endTick() {
        TICK.addAndGet(CPU.getCurrentThreadCpuTime() - SINCE.get());
        TICKS.incrementAndGet();
    }

    private Meter() {
    }
}
