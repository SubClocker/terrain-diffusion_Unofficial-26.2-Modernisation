package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;

import java.util.List;
import net.minecraft.core.BlockPos;

/**
 * Keeps the biomes' trees and plants out of settlements, decided where a feature is placed (so it does not depend
 * on the order chunks are decorated in): no wild trees between the houses, within a dozen blocks of a house or garden, close
 * beside a street ({@link SettlementPlan#cleared}), in the fields or close to their edges and lanes; no other plants on built cells. Only settlements already planned
 * are consulted (all that reach a chunk are made before its first feature: {@link #ready}), so this never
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
     * Makes the plans and roads that reach into a box round a chunk (some 20 blocks beyond it), so that the questions below
     * have one answer whichever chunk was made first; false where people have nothing there. For the decoration of a chunk,
     * which knows the ground of the chunks round it already.
     */
    public static boolean ready(int x0, int z0) {
        return ready(x0 - 20, z0 - 20, x0 + 35, z0 + 35);
    }

    /**
     * Whether people laid the block at (x, y, z), so that no wild plant, litter or pebble lies on it: paving, walls, lanes, stacks.
     * Only for the chunk that is being decorated on this thread; false for all others.
     */
    public static boolean laid(int x, int y, int z) {
        return Laid.at(x, y, z);
    }

    private static boolean ready(int minX, int minZ, int maxX, int maxZ) {
        if (!SettlementIndex.enabled()) return false;
        boolean any = false;
        if (RoadNetwork.enabled()) for (int c = 0; c < 4; c++) any |= RoadTile.of(((c & 1) == 0 ? minX : maxX) >> 4, ((c & 2) == 0 ? minZ : maxZ) >> 4).kind != null;
        int x = minX + maxX >> 1, z = minZ + maxZ >> 1, pad = Math.max(maxX - minX, maxZ - minZ) * 3 / 4 + 1;
        any |= !LightStand.near(x >> 4, z >> 4).isEmpty();
        any |= !MonasteryStand.near(x >> 4, z >> 4).isEmpty();
        any |= !CastleStand.near(x >> 4, z >> 4).isEmpty();
        for (SettlementIndex.Placed pl : SettlementPlacer.near(x, z, pad)) {
            SettlementPlan p = SettlementPlanner.plan(pl.s());
            if (p.rejected) continue;
            any = true;
            p.land.steads(p, x - 8, z - 8, pl.shiftX());
        }
        return any;
    }

    /**
     * Whether a street of a settlement or a country road runs through a box (at most a chunk or two wide): the quick
     * question before {@link #crownFloor}. Like that one it looks only at plans and roads that are there already, makes
     * nothing and may be asked by any thread.
     */
    public static boolean ways(int minX, int minZ, int maxX, int maxZ) {
        if (!SettlementIndex.enabled()) return false;
        for (int c = 0; c < 4; c++) {
            RoadTile r = RoadTile.peek((c & 1) == 0 ? minX : maxX, (c & 2) == 0 ? minZ : maxZ);
            if (r != null && r.work.ways(minX, minZ, maxX, maxZ)) return true;
        }
        int x = minX + maxX >> 1, z = minZ + maxZ >> 1, pad = Math.max(maxX - minX, maxZ - minZ) * 3 / 4 + 1;
        if (nothing(x, z, pad)) return false;
        for (SettlementIndex.Placed pl : SettlementPlacer.near(x, z, pad)) {
            SettlementPlan p = SettlementPlanner.peek(pl.s().id());
            if (p != null && !p.rejected && p.work.ways(minX - pl.shiftX(), minZ, maxX - pl.shiftX(), maxZ)) return true;
        }
        return false;
    }

    /** The lowest block a bough of a tree may fill over column (x, z), so that people and wagons pass; {@link Integer#MIN_VALUE} where no way runs. */
    public static int crownFloor(int x, int z) {
        if (!SettlementIndex.enabled()) return Integer.MIN_VALUE;
        RoadTile r = RoadTile.peek(x, z);
        int y = r == null ? Integer.MIN_VALUE : r.work.crownFloor(x, z);
        if (nothing(x, z, 0)) return y;
        for (SettlementIndex.Placed pl : SettlementPlacer.near(x, z, 0)) {
            SettlementPlan p = SettlementPlanner.peek(pl.s().id());
            if (p != null && !p.rejected) y = Math.max(y, p.work.crownFloor(x - pl.shiftX(), z));
        }
        return y;
    }

    /**
     * Whether a wild tree at (x, z) whose crown reaches {@code r} blocks would grow into a tree that people keep: in streets, yards,
     * fields and along roads. They keep the air round theirs free, so the wild one is not there.
     */
    public static boolean meets(int x, int z, float r) {
        if (!SettlementIndex.enabled() || !KeptTree.living()) return false;
        RoadTile road = RoadTile.peek(x, z);
        if (road != null && road.work.meets(x, z, r)) return true;
        // the last hedge stands well inside of what bounds a settlement, and plans further off need not be made yet
        if (nothing(x, z, 8)) return false;
        for (SettlementIndex.Placed pl : SettlementPlacer.near(x, z, 8)) {
            SettlementPlan p = SettlementPlanner.peek(pl.s().id());
            if (p != null && !p.rejected && (p.work.meets(x - pl.shiftX(), z, r) || p.land.meets(p, x, z, pl.shiftX(), r))) return true;
        }
        return false;
    }

    /** Whether no settlement reaches within {@code pad} (at most 30) blocks of (x, z): kept by cells of 32 blocks. */
    private static boolean nothing(int x, int z, int pad) {
        if (pad > 30) return false;
        long cell = ((long) (x >> 5) << 32) ^ ((z >> 5) & 0xffffffffL);
        Boolean empty = EMPTY.get(cell);
        if (empty == null) {
            Home h = Home.now();
            SettlementIndex.missed();
            empty = SettlementPlacer.near((x & ~31) + 16, (z & ~31) + 16, 30).isEmpty();
            if (EMPTY.size() > 65536) EMPTY.clear();
            if (!SettlementIndex.missed()) h.put(EMPTY, cell, empty);
        }
        return empty;
    }

    /** Whether anything that people built lies within {@code pad} blocks of (x, z): ways, houses, yards, gardens, quays and landing places. */
    public static boolean built(int x, int z, int pad) {
        if (!SettlementIndex.enabled()) return false;
        // a road close by may lie in the next tile
        int T = Terrain.size();
        for (int tz = Math.floorDiv(z - pad, T); tz <= Math.floorDiv(z + pad, T); tz++)
            for (int tx = Math.floorDiv(x - pad, T); tx <= Math.floorDiv(x + pad, T); tx++) {
                RoadTile r = RoadTile.peek(tx * T, tz * T);
                if (r != null && r.near(x, z, pad)) return true;
            }
        if (LightStand.keepsOff(x, z, true)) return true;
        if (nothing(x, z, 14)) return false;
        for (SettlementIndex.Placed pl : SettlementPlacer.near(x, z, 14)) {
            SettlementPlan p = SettlementPlanner.peek(pl.s().id());
            if (p != null && !p.rejected && (p.builtNear(x - pl.shiftX(), z, pad) || p.land.farmNear(x, z, pl.shiftX(), pad))) return true;
        }
        return false;
    }

    /**
     * Whether anything that people built, or a field, meadow or orchard, lies in a rectangle or within 6 blocks of it. Unlike
     * {@link #used} it makes the plans and roads there first, so that the answer doesn't depend on what is known already; it may
     * wait for terrain.
     */
    public static boolean builtIn(int x0, int z0, int x1, int z1) {
        boolean any = false;
        // (the plans are made by boxes no larger than a tile)
        for (int z = z0; z <= z1; z += 128) for (int x = x0; x <= x1; x += 128) any |= ready(x - 6, z - 6, Math.min(x + 127, x1) + 6, Math.min(z + 127, z1) + 6);
        if (!any) return false;
        for (int z = z0; z < z1 + 8; z += 8) for (int x = x0; x < x1 + 8; x += 8) if (used(Math.min(x, x1), Math.min(z, z1), 6)) return true;
        return false;
    }

    /** Whether a place lies so deep in the rock that nobody above notices what opens there. */
    public static boolean deep(BlockPos at) {
        int ground = Terrain.over(at.getX(), at.getZ());
        return ground != Integer.MIN_VALUE && at.getY() < ground - 12;
    }

    /** The same, or a field, meadow or orchard: where no rock lies and no water or crack opens. In a pasture and a wood they may. */
    public static boolean used(int x, int z, int pad) {
        if (built(x, z, pad)) return true;
        if (!SettlementIndex.enabled() || nothing(x, z, 14)) return false;
        for (SettlementIndex.Placed pl : SettlementPlacer.near(x, z, 14)) {
            SettlementPlan p = SettlementPlanner.peek(pl.s().id());
            if (p != null && !p.rejected && p.land.tilled(x - pl.shiftX(), z, pad)) return true;
        }
        return false;
    }

    /**
     * Whether a feature at block (x, z) must not be placed.
     *
     * @param tree whether the feature is (or may place) a tree; otherwise a plant or ground decoration
     */
    public static boolean vetoed(int x, int z, boolean tree) {
        if (!SettlementIndex.enabled()) return false;
        if (RoadTile.keepsOff(x, z, tree) || LightStand.keepsOff(x, z, tree) || MonasteryStand.keepsOff(x, z, tree) || CastleStand.keepsOff(x, z, tree)) return true;
        if (nothing(x, z, tree ? 14 : 8)) return false;
        List<SettlementIndex.Placed> near = SettlementPlacer.near(x, z, tree ? 14 : 8);
        if (near.isEmpty()) return false;
        for (SettlementIndex.Placed pl : near) {
            SettlementPlan p = SettlementPlanner.peek(pl.s().id());
            if (p == null || p.rejected) continue;
            int px = x - pl.shiftX();
            if (p.land.farmNear(x, z, pl.shiftX(), tree ? 5 : 0)) return true;
            if (tree ? p.cleared(px, z) : p.builtNear(px, z, 0)) return true;
            if (tree && (p.inFarmland(px, z) || p.land.worked(px, z, 3))) return true;
        }
        return false;
    }
}
