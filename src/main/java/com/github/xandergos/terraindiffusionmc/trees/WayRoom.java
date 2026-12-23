package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.village.ClearAir;
import com.github.xandergos.terraindiffusionmc.village.SettlementVeto;
import net.minecraft.server.level.ServerLevel;

/**
 * The air over streets and country roads near one tree: no bough, leaf or liana hangs so low there that a wagon would not
 * pass. While land is made it knows the ways that are planned already, so it does not matter whether the road or the tree is made
 * first; in finished land it reads what is written down with each chunk ({@link ClearAir}).
 */
final class WayRoom {
    /** Columns farther than this from the trunk are not looked at. */
    private static final int R = 18, W = 2 * R + 1, UNKNOWN = Integer.MIN_VALUE + 1, CHUNKS = (W + 14) / 16 + 1;

    private final int[] floor = new int[W * W];
    /** That of the chunks round a tree in finished land; null: ask the plans. */
    private final ClearAir[] air = new ClearAir[CHUNKS * CHUNKS];
    private int x0, z0;
    private boolean any;
    /** The same as {@link #air}, for the edges of ways that were only seen. */
    private ClearAir.Near near;

    /** For a tree that is made with the land. */
    void begin(int x, int z) {
        java.util.Arrays.fill(air, null);
        near = null;
        begin(x, z, SettlementVeto.ways(x - R, z - R, x + R, z + R));
    }

    /**
     * For a tree that grows in finished land. Chunks that are not finished count as free of ways: no tree is looked at whose
     * boughs reach there ({@link TreeLife}).
     */
    void begin(ServerLevel level, int x, int z) {
        boolean ways = false;
        near = ClearAir.near(level);
        for (int i = 0; i < air.length; i++) {
            int cx = (x - R >> 4) + i % CHUNKS, cz = (z - R >> 4) + i / CHUNKS;
            ClearAir a = cx <= x + R >> 4 && cz <= z + R >> 4 ? ClearAir.at(level, cx << 4, cz << 4) : null;
            air[i] = a == null ? ClearAir.NOTHING : a;
            ways |= air[i].ways();
        }
        begin(x, z, ways);
    }

    private void begin(int x, int z, boolean ways) {
        x0 = x - R;
        z0 = z - R;
        any = ways;
        if (any) java.util.Arrays.fill(floor, UNKNOWN);
    }

    private int floor(int x, int z) {
        int dx = x - x0, dz = z - z0;
        if (!any || dx < 0 || dz < 0 || dx >= W || dz >= W) return Integer.MIN_VALUE;
        int i = dz * W + dx, f = floor[i];
        if (f != UNKNOWN) return f;
        ClearAir a = air[((z >> 4) - (z0 >> 4)) * CHUNKS + (x >> 4) - (x0 >> 4)];
        return floor[i] = a != null ? ClearAir.floor(a, x, z, near) : SettlementVeto.crownFloor(x, z);
    }

    /** Whether (x, y, z) must stay free for those who pass below. */
    boolean low(int x, int y, int z) {
        return any && y < floor(x, z);
    }

    /** Whether a street or road runs through the column. */
    boolean way(int x, int z) {
        return any && floor(x, z) != Integer.MIN_VALUE;
    }
}
