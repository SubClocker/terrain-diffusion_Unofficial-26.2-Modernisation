package com.github.xandergos.terraindiffusionmc.world;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Per-world farming mode: how much soil and climate change how fast crops grow (see {@code farming.FarmModel}).
 *
 * <p>Chosen on the world-creation screen, saved in {@link WorldScaleSettingsState} ({@code farming}) and changed later
 * with {@code /td-farming}. Worlds made before the option existed, and worlds without saved settings, are
 * {@link #GENTLE}: it never makes a crop impossible and changes vanilla's timing by at most about half.
 */
public enum WorldFarming {
    /** Crops grow as in vanilla. */
    OFF("off"),
    /** Soil and climate speed crops up or slow them down by up to about half; frost only pauses growth. */
    GENTLE("gentle"),
    /** Soil, season, temperature and water decide closely; hard frost sets crops back, heat stresses cool crops. */
    REALISTIC("realistic");

    /** Saved name, also the suffix of the language keys. */
    public final String id;

    WorldFarming(String id) {
        this.id = id;
    }

    /** The mode saved under {@code id}, or null when the id is not one of these. */
    public static WorldFarming byIdOrNull(String id) {
        for (WorldFarming f : values()) if (f.id.equals(id)) return f;
        return null;
    }

    /** The mode saved under {@code id}; {@link #GENTLE} for anything unknown. */
    public static WorldFarming byId(String id) {
        WorldFarming f = byIdOrNull(id);
        return f != null ? f : GENTLE;
    }

    // ---- the current world's mode ----

    private static volatile WorldFarming current = GENTLE;
    private static final AtomicReference<WorldFarming> PENDING = new AtomicReference<>();

    /** The current world's farming mode. */
    public static WorldFarming current() {
        return current;
    }

    /** Sets the current world's farming mode; true if that changed. */
    public static boolean set(WorldFarming mode) {
        boolean changed = mode != current;
        current = mode;
        return changed;
    }

    // ---- world-creation handoff (client and integrated server share the JVM) ----

    public static void setPending(WorldFarming mode) {
        PENDING.set(mode);
    }

    /** The choice made on the creation screen, or {@link #GENTLE} when none was made. */
    public static WorldFarming pendingOrDefault() {
        WorldFarming p = PENDING.get();
        return p != null ? p : GENTLE;
    }

    /** Forgets the pending choice (a fresh world-creation screen starts from {@link #GENTLE}). */
    public static void clearPending() {
        PENDING.set(null);
    }

    /** Returns and clears the pending choice; null when nothing was chosen. */
    public static WorldFarming consumePending() {
        return PENDING.getAndSet(null);
    }
}
