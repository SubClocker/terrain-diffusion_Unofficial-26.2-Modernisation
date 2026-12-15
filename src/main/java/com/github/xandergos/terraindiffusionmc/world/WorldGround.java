package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of walking-scale ground shape a world uses (see
 * {@link com.github.xandergos.terraindiffusionmc.pipeline.GroundDetail}), fixed when the world is
 * created and kept in {@link WorldScaleSettingsState} as {@code ground_version}, so chunks generated
 * later in a world made before keep matching the chunks already there. It only acts in worlds with
 * detailed relief ({@link WorldRelief#detailed()}).
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: the slopes keep the evenly spaced gullies of
 *   {@link WorldRelief#DETAILED} relief, drawn as oriented stripes.</li>
 *   <li>{@link #DRAINAGE} (1): those stripes are gone; gullies grow where water gathers on the
 *   finished ground instead: they head in concave hollows below the crest with a headcut, follow
 *   the way water runs, join downslope, deepen and widen as they go and end in small fans at the
 *   foot of the slope, with broad smooth spurs between. How many there are follows the rock, the
 *   climate and the plant cover. New worlds get it.</li>
 * </ul>
 */
public final class WorldGround {
    public static final int CLASSIC = 0, DRAINAGE = 1;
    public static final int CURRENT = DRAINAGE;

    private static volatile int version = CURRENT;

    private WorldGround() {
    }

    public static int version() {
        return version;
    }

    /** Whether tiles generated now get the drainage gullies of version 1 (detailed relief worlds only). */
    public static boolean drainageGullies() {
        return version >= DRAINAGE && WorldRelief.detailed();
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
