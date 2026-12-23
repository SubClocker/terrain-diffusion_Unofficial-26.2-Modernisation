package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.world.level.dimension.DimensionType;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.MutableCallSite;

/**
 * Whether the land of this world is reckoned from places kept exactly (doubles, or floats from an origin near by).
 *
 * <p>A float knows every block up to 16.7 million and only every second one beyond: enough for worlds of scale 1 to 8,
 * which end at 5.0 million blocks, not for a metre world (one block, one metre), which ends at 19.9 million. Worlds of
 * scale 1 to 8 keep reckoning in floats, bit for bit as they were made, so that new land joins the old; a metre world
 * takes the exact way.
 *
 * <p>The answer is fixed for a world, and the compiler takes it as a constant (a call site, bound anew when a world of
 * the other kind is opened): compiled code holds one of the two ways and asks nothing.
 */
public final class ExactPlaces {
    private static final MutableCallSite SITE = new MutableCallSite(MethodType.methodType(boolean.class));
    private static final MethodHandle ON;
    private static boolean now;

    static {
        SITE.setTarget(MethodHandles.constant(boolean.class, false));
        ON = SITE.dynamicInvoker();
    }

    private ExactPlaces() {
    }

    /** Whether this is a metre world. */
    public static boolean on() {
        try {
            return (boolean) ON.invokeExact();
        } catch (Throwable t) {
            throw new AssertionError(t);
        }
    }

    /**
     * A place as the land is reckoned from: the nearest float in worlds of scale 1 to 8, itself in a metre world. One call
     * after each step reckons in doubles what used to be reckoned in floats, with the same result (a double holds more
     * than twice the digits, so rounding twice is rounding once).
     */
    public static double of(double v) {
        return on() ? v : (float) v;
    }

    /** The place {@code off} blocks beyond a block, like {@link #of(double)}. */
    public static double of(int block, float off) {
        return on() ? block + (double) off : block + off;
    }

    /**
     * Where the middle of a block lies on a row of native pixels of {@code scale} blocks, counted from the middle of pixel
     * {@code first}: to be used within such a window, where a float holds it.
     */
    public static float pixel(int block, int scale, int first) {
        return on() ? (float) ((block + 0.5) / scale - 0.5 - first) : (block + 0.5f) / scale - 0.5f - first;
    }

    /** A metre world is known by one thing: its overworld is higher than the 4,064 blocks the game allows. */
    public static boolean metres(DimensionType overworld) {
        return overworld.height() > 4064;   // (not DimensionType.Y_SIZE, which cubic chunks may raise)
    }

    /** Set when a world is opened, before any of its land is made. */
    public static synchronized void set(boolean exact) {
        if (exact == now) return;
        now = exact;
        SITE.setTarget(MethodHandles.constant(boolean.class, exact));
        MutableCallSite.syncAll(new MutableCallSite[]{SITE});
    }
}
