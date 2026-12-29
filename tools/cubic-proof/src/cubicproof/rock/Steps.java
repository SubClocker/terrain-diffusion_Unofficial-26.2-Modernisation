package cubicproof.rock;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/** How many steps of the player the server hears of in each of its ticks: evenly it would be one. */
public final class Steps {
    private static int now;
    private static final java.util.concurrent.atomic.AtomicIntegerArray HEARD = new java.util.concurrent.atomic.AtomicIntegerArray(5);

    private Steps() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            HEARD.incrementAndGet(Math.min(4, now));
            now = 0;
        });
    }

    static void one() {
        now++;
    }

    public static void reset() {
        for (int i = 0; i < 5; i++) HEARD.set(i, 0);
    }

    public static String heard() {
        return "ticks in which the server heard of 0, 1, 2, 3, more steps: " + HEARD;
    }
}
