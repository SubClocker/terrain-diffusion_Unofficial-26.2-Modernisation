package cubicproof.rock;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/**
 * The server does its own share of the making of columns only between its ticks, and only when it is not behind. How long does it get no time
 * for that at all? Counted twice: as it was in the test, where every tick also waits for the window's picture; and reckoned for a server that
 * does not wait for a window: each tick takes as long as it took here, one is due every 50 ms, and the pieces of work take their time as well.
 */
public final class Share {
    private static final long TICK = 50_000_000L, LONG = 5_000_000_000L;
    private static long start, pieces, asked, done, most, longs, since, behind, none, mostNone, longsNone, ticks, without;

    private Share() {
    }

    public static void register() {
        ServerTickEvents.START_SERVER_TICK.register(s -> {
            synchronized (Share.class) {
                start = System.nanoTime();
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(s -> tick(System.nanoTime()));
    }

    /** One look at the server's share, whether there was something to do or not; called where the server has time for it. */
    public static synchronized void piece(long nanos, boolean something) {
        long now = System.nanoTime();
        gap(now);
        asked = now;
        pieces += nanos;
        if (something) done++;
    }

    private static void gap(long now) {
        if (asked == 0) return;
        most = Math.max(most, now - asked);
        if (now - asked > LONG && since != asked) {
            longs++;
            since = asked;
        }
    }

    private static synchronized void tick(long now) {
        if (start == 0) return;
        ticks++;
        gap(now);
        long took = now - start;
        // the reckoned server: this tick and the pieces done since the last one, against the time until the next one is due
        behind = Math.max(0, behind + took + pieces - TICK);
        pieces = 0;
        if (behind > 0) {
            without++;
            long before = none;
            none += Math.max(TICK, took);
            if (none > LONG && before <= LONG) longsNone++;
            mostNone = Math.max(mostNone, none);
        } else none = 0;
    }

    public static synchronized void reset() {
        done = most = longs = since = none = mostNone = longsNone = ticks = without = pieces = behind = 0;
        asked = System.nanoTime();
        start = 0;
    }

    public static synchronized String heard() {
        gap(System.nanoTime());
        return String.format("the server's share of the columns: %d pieces; as it was in the test the longest time without any %.1f s, %d times over 5 s; reckoned without the wait for the window %d of %d ticks without any, the longest time %.2f s, %d times over 5 s",
                done, most / 1e9, longs, without, ticks, mostNone / 1e9, longsNone);
    }
}
