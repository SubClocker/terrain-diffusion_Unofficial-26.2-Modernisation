package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import java.util.List;

/**
 * Keeps the biomes' trees and plants out of settlements, decided where a feature is placed (so it does not depend
 * on the order chunks are decorated in): no trees on or within 3 blocks of anything built (streets, plots, yards,
 * gardens, quays) nor in the farmland ring's fields; no other plants on built cells. Only settlements already planned
 * are consulted (a chunk's own settlement drawing, which runs earlier in the same chunk, plans them), so this never
 * starts planning or terrain generation.
 */
public final class SettlementVeto {
    /** 32-block cells with no settlement footprint near them (the index is fixed per world, so this is too). */
    private static final java.util.concurrent.ConcurrentHashMap<Long, Boolean> EMPTY = WorldCaches.kept(new java.util.concurrent.ConcurrentHashMap<>());

    private SettlementVeto() {
    }

    public static void clear() {
        EMPTY.clear();
    }

    /**
     * Whether a feature at block (x, z) must not be placed.
     *
     * @param tree whether the feature is (or may place) a tree; otherwise a plant or ground decoration
     */
    public static boolean vetoed(int x, int z, boolean tree) {
        if (!SettlementIndex.enabled()) return false;
        if (RoadRouter.nearRoad(x, z, tree)) return true;
        long cell = ((long) (x >> 5) << 32) ^ ((z >> 5) & 0xffffffffL);
        Boolean empty = EMPTY.get(cell);
        if (empty == null) {
            int world = WorldCaches.number();
            empty = SettlementIndex.near((x & ~31) + 16, (z & ~31) + 16, 30 + SettlementIndex.PLAN_SLACK).isEmpty();
            if (EMPTY.size() > 65536) EMPTY.clear();
            WorldCaches.put(EMPTY, cell, empty, world);
        }
        if (empty) return false;
        List<SettlementIndex.Placed> near = SettlementIndex.near(x, z, 8 + SettlementIndex.PLAN_SLACK);
        if (near.isEmpty()) return false;
        for (SettlementIndex.Placed pl : near) {
            SettlementPlan p = SettlementPlanner.peek(pl.s().id());
            if (p == null || p.rejected) continue;
            int px = x - pl.shiftX();
            if (p.builtNear(px, z, tree ? 3 : 0)) return true;
            if (tree && p.inFarmland(px, z) && Math.hypot(px - p.centreX, z - p.centreZ) < p.radius * 0.8) return true;
        }
        return false;
    }
}
