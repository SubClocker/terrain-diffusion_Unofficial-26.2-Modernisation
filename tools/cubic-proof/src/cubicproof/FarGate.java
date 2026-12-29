package cubicproof;

import java.util.concurrent.atomic.AtomicInteger;

/** Holds the making of the distant view's tiles, so that a picture can be taken of what a player sees meanwhile. */
public final class FarGate {
    /** Which tiles may be made: of the coarse cells; of smooth ground; how many of the finest; the others. */
    public static volatile boolean smooth = true, rest = true;
    public static volatile int finest = Integer.MAX_VALUE;
    public static final AtomicInteger FINEST = new AtomicInteger();

    private FarGate() {
    }

    /** From the thread that makes them, before each. */
    public static void pass(int level) {
        if (level == 0) FINEST.incrementAndGet();
        while (level == 3 && !smooth || level == 0 && FINEST.get() > finest || (level == 1 || level == 2) && !rest) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    public static void open() {
        smooth = rest = true;
        finest = Integer.MAX_VALUE;
    }
}
