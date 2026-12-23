package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.village.SettlementVeto;

/**
 * The air over streets and country roads near one tree: no bough, leaf or liana hangs so low there that a wagon would not
 * pass. It knows the ways that are planned already, so it does not matter whether the road or the tree is made first.
 */
final class WayRoom {
    /** Columns farther than this from the trunk are not looked at. */
    private static final int R = 18, W = 2 * R + 1, UNKNOWN = Integer.MIN_VALUE + 1;

    private final int[] floor = new int[W * W];
    private int x0, z0;
    private boolean any;

    void begin(int x, int z) {
        x0 = x - R;
        z0 = z - R;
        any = SettlementVeto.ways(x0, z0, x + R, z + R);
        if (any) java.util.Arrays.fill(floor, UNKNOWN);
    }

    private int floor(int x, int z) {
        int dx = x - x0, dz = z - z0;
        if (!any || dx < 0 || dz < 0 || dx >= W || dz >= W) return Integer.MIN_VALUE;
        int i = dz * W + dx, f = floor[i];
        return f == UNKNOWN ? floor[i] = SettlementVeto.crownFloor(x, z) : f;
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
