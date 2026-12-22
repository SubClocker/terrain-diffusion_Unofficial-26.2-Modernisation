package com.github.xandergos.terraindiffusionmc.world;

import java.util.concurrent.atomic.AtomicReference;

/**
 * How much dead wood stands and lies in a world's forests, chosen when the world is created and kept in
 * {@link WorldScaleSettingsState} under {@code feature_versions["dead_wood"]}.
 *
 * <ul>
 *   <li>{@link #BEFORE} (0): worlds made before the setting: their forests go on as they were.</li>
 *   <li>{@link #NONE} (1): no dead trees and no fallen stems.</li>
 *   <li>{@link #FEW} (2): in old forest about one dead tree among fourteen living ones and a fallen stem here and
 *   there, in young forest none. New worlds get it.</li>
 *   <li>{@link #STANDS} (3): also whole stands that died: birch woods stripped by moths, all the stems a storm threw.
 *   (Burnt stands need {@code worldgen.forest_fires} as well.)</li>
 * </ul>
 */
public final class WorldDeadwood {
    public static final int BEFORE = 0, NONE = 1, FEW = 2, STANDS = 3;
    public static final int DEFAULT = FEW;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "dead_wood";

    private static volatile int version = DEFAULT;
    private static final AtomicReference<Integer> PENDING = new AtomicReference<>();

    private WorldDeadwood() {
    }

    public static int version() {
        return version;
    }

    /** @return true if it changed */
    public static boolean set(int v) {
        int next = Math.max(BEFORE, Math.min(STANDS, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }

    /** The share of the trees killed by a storm, a slide or a fire that is left standing or lying. */
    public static float remnants() {
        return switch (version) {
            case NONE -> 0f;
            case FEW -> 0.12f;
            default -> 1f;
        };
    }

    /**
     * Whether storms, slides, fires and debris flows lay down fallen stems of their own. With {@link #FEW} the few that lie
     * come from the flora alone ({@code FloraFeature}); a wrong soil rule kept nearly all others off grass before.
     */
    public static boolean stems() {
        return version != NONE && version != FEW;
    }

    // ---- world-creation handoff (client and integrated server share the JVM) ----

    public static void setPending(int v) {
        PENDING.set(Math.max(NONE, Math.min(STANDS, v)));
    }

    public static int pendingOrDefault() {
        Integer p = PENDING.get();
        return p == null ? DEFAULT : p;
    }

    public static void consumePending() {
        PENDING.set(null);
    }
}
