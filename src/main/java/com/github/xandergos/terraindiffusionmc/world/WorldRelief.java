package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of small-scale relief (and, since version 4, of river channels and drainage basins) (the detail added between the model's 30 m pixels, see
 * {@link com.github.xandergos.terraindiffusionmc.pipeline.ReliefDetail}) a world uses, fixed when the
 * world is created and kept in {@link WorldScaleSettingsState}, so chunks generated later in a world
 * made before keep matching the chunks already there.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: plain noise bumps on very steep slopes only, smooth
 *   ground everywhere else.</li>
 *   <li>{@link #DETAILED} (1): gentle ground gets low swells and, by landscape, glacial hummocks,
 *   limestone sinkholes and granite knolls; slopes get gullies and spurs running downhill. Worlds
 *   made with version 2.3.0 before cliffs were added have it.</li>
 *   <li>{@link #CLIFFS} (2): as detailed, and steep faces are eroded layer by layer: hard rock
 *   stands out as ledges and overhangs over recesses cut into the soft rock (see
 *   {@link com.github.xandergos.terraindiffusionmc.worldgen.CliffRelief}).</li>
 *   <li>{@link #LANDFORMS} (3): as cliffs, with sea stacks, hoodoos and arches (see
 *   {@link com.github.xandergos.terraindiffusionmc.worldgen.Landforms}).</li>
 *   <li>{@link #CHANNELS} (4): as landforms, and river channels take their shape from their banks:
 *   wide and shallow in sand, gravel and bare dry or cold ground, narrow and deep between cohesive,
 *   vegetated banks, with boulders in steep streams.</li>
 *   <li>{@link #BASINS} (5): as channels, and drainage basins keep a real water balance: rivers lose
 *   water to their beds in proportion to their width (washes die out, big rivers cross deserts),
 *   semi-arid and drier depressions close when their inflow cannot match the evaporation from a
 *   lake filling them, and a river ending in a closed basin ends in a still lake filling the
 *   hollow to the size its inflow can keep.</li>
 *   <li>{@link #VALLEYS} (6): as basins, and rivers follow the valleys of the finished ground
 *   instead of being trenched through the spurs and ridges the coarse router could not see: a
 *   river's water level follows the 30 m ground (a stream cuts only as deep as its discharge lets
 *   it), and a stream that would cut deeper is laid anew down the way water takes on that ground
 *   (as worlds made with the experimental rivers v5 do).</li>
 *   <li>{@link #DRAINAGE} (7): as valleys, and water follows the lowest ground of the finished
 *   30 m terrain all the way: rivers cross from cell to cell over the lowest pass of the ground
 *   along the shared edge, run down the way water takes on that ground and meet at real
 *   confluences on the valley floors; small hollows on the way are cut through or hold ponds; and
 *   a dense network of streams, one block wide at their heads, rises wherever enough ground drains
 *   to a point.</li>
 *   <li>{@link #HILLS} (8): as drainage, and from scale 3 up the ground between the model's pixels is shaped by
 *   soil creep and running water on the 30 m ground, and steep ground by the beds and joints of its rock (see
 *   {@code pipeline.HillRelief}), instead of drawn gullies and noise. New worlds get it.</li>
 * </ul>
 */
public final class WorldRelief {
    public static final int CLASSIC = 0, DETAILED = 1, CLIFFS = 2, LANDFORMS = 3, CHANNELS = 4, BASINS = 5, VALLEYS = 6, DRAINAGE = 7, HILLS = 8;
    public static final int CURRENT = HILLS;

    private static volatile int version = CURRENT;

    private WorldRelief() {
    }

    public static int version() {
        return version;
    }

    /** Whether tiles generated now get the detailed relief of version 1. */
    public static boolean detailed() {
        return version >= DETAILED;
    }

    /** Whether steep faces get ledges and overhangs (version 2). */
    public static boolean cliffs() {
        return version >= CLIFFS;
    }

    /** Whether sea stacks, hoodoos and arches are placed (version 3). */
    public static boolean landforms() {
        return version >= LANDFORMS;
    }

    /** Whether river channels take their width, depth and boulders from their banks (version 4). */
    public static boolean channels() {
        return version >= CHANNELS;
    }

    /** Whether drainage basins keep the water balance of version 5. */
    public static boolean basins() {
        return version >= BASINS;
    }

    /** Whether rivers follow the valleys of the finished ground (version 6). */
    public static boolean valleys() {
        return version >= VALLEYS;
    }

    /** Whether water follows the lowest ground of the finished terrain, with a dense stream network (version 7). */
    public static boolean drainage() {
        return version >= DRAINAGE;
    }

    /** Whether hills come from hillslope and valley erosion and cliffs from the rock's beds and joints (version 8). */
    public static boolean hills() {
        return version >= HILLS;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
