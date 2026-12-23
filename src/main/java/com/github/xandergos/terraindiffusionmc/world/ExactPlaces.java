package com.github.xandergos.terraindiffusionmc.world;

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

    /** Set when a world is opened, before any of its land is made. */
    public static synchronized void set(boolean exact) {
        if (exact == now) return;
        now = exact;
        SITE.setTarget(MethodHandles.constant(boolean.class, exact));
        MutableCallSite.syncAll(new MutableCallSite[]{SITE});
    }
}
