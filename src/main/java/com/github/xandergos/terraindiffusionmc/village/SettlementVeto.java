package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;

import java.util.List;

/**
 * Keeps the biomes' trees and plants out of settlements, decided where a feature is placed (so it does not depend
 * on the order chunks are decorated in): no wild trees between the houses, within a dozen blocks of a house or garden, close
 * beside a street ({@link SettlementPlan#cleared}) or in the fields; no other plants on built cells. Only settlements already planned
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
        if (RoadTile.keepsOff(x, z, tree) || LightStand.keepsOff(x, z, tree)) return true;
        long cell = ((long) (x >> 5) << 32) ^ ((z >> 5) & 0xffffffffL);
        Boolean empty = EMPTY.get(cell);
        if (empty == null) {
            Home h = Home.now();
            SettlementIndex.missed();
            empty = SettlementPlacer.near((x & ~31) + 16, (z & ~31) + 16, 30).isEmpty();
            if (EMPTY.size() > 65536) EMPTY.clear();
            if (!SettlementIndex.missed()) h.put(EMPTY, cell, empty);
        }
        if (empty) return false;
        List<SettlementIndex.Placed> near = SettlementPlacer.near(x, z, tree ? 14 : 8);
        if (near.isEmpty()) return false;
        for (SettlementIndex.Placed pl : near) {
            SettlementPlan p = SettlementPlanner.peek(pl.s().id());
            if (p == null || p.rejected) continue;
            int px = x - pl.shiftX();
            if (tree ? p.cleared(px, z) : p.builtNear(px, z, 0)) return true;
            if (tree && p.inFarmland(px, z)) return true;
        }
        return false;
    }
}
