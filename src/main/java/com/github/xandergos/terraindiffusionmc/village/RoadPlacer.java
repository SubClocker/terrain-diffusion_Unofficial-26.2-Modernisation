package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import java.util.ArrayList;
import java.util.List;

/**
 * Draws the roads between settlements in one chunk ({@link RoadRouter} routes them): the road surface at its graded
 * level with light cuts and embankments, plank bridges just above rivers (on posts that let the water through),
 * guard fences on high embankments, milestones, wayside crosses, crossroads signposts and the roadside houses and inns.
 * Like the settlements, every block depends only on the routed roads and the chunk's own columns.
 */
public final class RoadPlacer {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private RoadPlacer() {
    }

    /** Road statistics of one chunk (for tests). */
    public static final class Stats {
        public int cells, bridgeCells, blocked;
    }

    /** Draws the roads of chunk (chunkX, chunkZ); {@code near} are the settlements the chunk drew (world frame). */
    public static Stats drawChunk(BlockSink sink, int chunkX, int chunkZ, List<SettlementIndex.Placed> near) {
        Stats st = new Stats();
        if (!RoadNetwork.enabled()) return st;
        int T = RoadRouter.T();
        int x0 = chunkX << 4, z0 = chunkZ << 4;
        int tx = Math.floorDiv(x0, T) * T, tz = Math.floorDiv(z0, T) * T;
        List<RoadRouter.Part> parts = new ArrayList<>();
        RoadRouter.Part outer = RoadRouter.tile(tx, tz);
        List<SettlementPlan> plans = new ArrayList<>();
        List<Integer> shifts = new ArrayList<>();
        for (SettlementIndex.Placed pl : near) {
            double d = Math.hypot(pl.x() - (x0 + 8), pl.s().z() - (z0 + 8));
            if (d <= RoadNetwork.zone(pl.s()) + 12) parts.add(RoadRouter.inner(pl, tx, tz));
            SettlementPlan p = SettlementPlanner.peek(pl.s().id());
            if (p != null && !p.rejected) {
                plans.add(p);
                shifts.add(pl.shiftX());
            }
        }
        parts.add(outer);
        // ---- columns: the first leg (by class, then order) to claim a column draws it ------------------------------
        RoadRouter.Leg[] who = new RoadRouter.Leg[256];
        int[] y = new int[256];
        byte[] f = new byte[256];
        for (RoadRouter.Part part : parts)
            for (RoadRouter.Leg leg : part.legs)
                for (int j = 0; j < leg.px.length; j++) {
                    int x = leg.px[j], z = leg.pz[j];
                    if (x < x0 || z < z0 || x >= x0 + 16 || z >= z0 + 16) continue;
                    int i = ((z - z0) << 4) | (x - x0);
                    if (who[i] != null && (who[i].cls < leg.cls || who[i].cls == leg.cls && who[i].order <= leg.order)) continue;
                    who[i] = leg;
                    y[i] = leg.py[j];
                    f[i] = leg.pf[j];
                }
        // ---- blocked by settlements: streets, plots, yards, building footprints ----------------------------------
        for (int i = 0; i < 256; i++) {
            if (who[i] == null) continue;
            int x = x0 + (i & 15), z = z0 + (i >> 4);
            for (int k = 0; k < plans.size(); k++) {
                SettlementPlan p = plans.get(k);
                int px = x - shifts.get(k);
                boolean b = p.kindAt(px, z) != SettlementPlan.NONE;
                if (!b) for (BuildingSite s : p.buildings) if (inside(s, px, z, 1)) { b = true; break; }
                if (!b) for (var fs : p.farmsteadSites.values()) for (BuildingSite s : fs) if (inside(s, px, z, 2)) { b = true; break; }
                if (b) {
                    who[i] = null;
                    st.blocked++;
                    break;
                }
            }
        }
        for (RoadRouter.Part part : parts)
            for (BuildingSite s : part.sites)
                for (int i = 0; i < 256; i++)
                    if (who[i] != null && inside(s, x0 + (i & 15), z0 + (i >> 4), 0)) who[i] = null;
        // ---- surface ---------------------------------------------------------------------------------------------------
        for (int i = 0; i < 256; i++) {
            RoadRouter.Leg leg = who[i];
            if (leg == null) continue;
            int x = x0 + (i & 15), z = z0 + (i >> 4);
            if (!sink.writable(x, z)) continue;
            st.cells++;
            int s = sink.surface(x, z), ws = sink.waterSurface(x, z);
            long h = SettlementIndex.mix(leg.link.key, x, z);
            if (ws != Integer.MIN_VALUE) {
                // bridge: a deck just above the water (never in it), rails along the sides, posts that let water through
                int deck = Math.max(ws, y[i] - 1);
                if (deck > ws + 3) deck = ws;
                st.bridgeCells++;
                sink.set(x, deck, z, deckBlock(leg));
                for (int yy = deck + 1; yy <= deck + 3; yy++) {
                    BlockState b = sink.get(x, yy, z);
                    if (!b.isAir() && b.getFluidState().isEmpty()) sink.set(x, yy, z, AIR);
                }
                if ((f[i] & RoadRouter.F_RAIL) != 0 && leg.cls != RoadNetwork.PATH) sink.set(x, deck + 1, z, fence(leg));
                if ((f[i] & RoadRouter.F_POST) != 0) {
                    for (int yy = deck - 1; yy > deck - 24; yy--) {
                        BlockState b = sink.get(x, yy, z);
                        if (!b.is(Blocks.WATER)) break;
                        sink.set(x, yy, z, fence(leg).setValue(BlockStateProperties.WATERLOGGED, true));
                    }
                }
                continue;
            }
            int yy = y[i];
            if (Math.abs(yy - s) > 3) yy = s;
            // embankment
            for (int k = s; k < yy - 1; k++) sink.set(x, k, z, Blocks.DIRT.defaultBlockState());
            // cut and clear: plants, snow, the bank above the road
            int top = Math.max(yy + 2, s + 1);
            for (int k = yy; k <= top; k++) {
                BlockState b = sink.get(x, k, z);
                if (!b.isAir() && !b.is(BlockTags.LOGS)) sink.set(x, k, z, AIR);
            }
            for (int k = top + 1; k <= top + 3; k++) {
                BlockState b = sink.get(x, k, z);
                if (b.is(BlockTags.LEAVES) || b.canBeReplaced() && !b.isAir() && b.getFluidState().isEmpty()) sink.set(x, k, z, AIR);
                else break;
            }
            boolean edge = (f[i] & RoadRouter.F_EDGE) != 0;
            sink.set(x, yy - 1, z, surface(leg, h, edge, x, z));
            // half steps on paved roads where the next column is a block higher
            if (leg.paved && !edge) {
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int nx = x + d[0] - x0, nz = z + d[1] - z0;
                    if (nx < 0 || nz < 0 || nx > 15 || nz > 15) continue;
                    int ni = (nz << 4) | nx;
                    if (who[ni] != null && y[ni] == yy + 1) {
                        sink.set(x, yy, z, pavedSlab(h));
                        break;
                    }
                }
            }
            // guard fence on the edge of a high embankment
            if (edge && yy - s >= 2 && leg.cls != RoadNetwork.PATH) sink.set(x, yy, z, fence(leg));
        }
        // ---- props and roadside buildings -----------------------------------------------------------------------
        for (RoadRouter.Part part : parts) {
            for (RoadRouter.RProp pr : part.props) {
                if (pr.x() < x0 || pr.z() < z0 || pr.x() >= x0 + 16 || pr.z() >= z0 + 16) continue;
                prop(sink, pr);
            }
            for (BuildingSite b : part.sites) {
                if (!SettlementPlacer.touches(b, x0, z0)) continue;
                SettlementPlacer.yardAround(sink, b, b.palette());
                SettlementPlacer.build(sink, b);
            }
        }
        return st;
    }

    static boolean inside(BuildingSite s, int x, int z, int pad) {
        return x >= s.minX() - pad && z >= s.minZ() - pad && x < s.minX() + s.sizeX() + pad && z < s.minZ() + s.sizeZ() + pad;
    }

    private static boolean arid(RoadRouter.Leg leg) {
        return leg.link.hi < 0.45f;
    }

    private static BlockState surface(RoadRouter.Leg leg, long h, boolean edge, int x, int z) {
        int u = (int) ((h >>> 20) & 99);
        if (leg.paved) {
            if (edge && u < 40) return Blocks.COARSE_DIRT.defaultBlockState();
            if (arid(leg)) return u < 55 ? Blocks.PACKED_MUD.defaultBlockState() : u < 85 ? Blocks.MUD_BRICKS.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
            return u < 55 ? Blocks.COBBLESTONE.defaultBlockState() : u < 75 ? Blocks.STONE_BRICKS.defaultBlockState()
                    : u < 90 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
        }
        switch (leg.cls) {
            case RoadNetwork.TRUNK -> {
                if (edge) return u < 50 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.DIRT_PATH.defaultBlockState();
                if (arid(leg)) return u < 45 ? Blocks.COARSE_DIRT.defaultBlockState() : u < 80 ? Blocks.DIRT_PATH.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
                return u < 50 ? Blocks.GRAVEL.defaultBlockState() : u < 72 ? Blocks.COARSE_DIRT.defaultBlockState()
                        : u < 92 ? Blocks.DIRT_PATH.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
            }
            case RoadNetwork.ROAD -> {
                if (edge) return u < 35 ? Blocks.GRASS_BLOCK.defaultBlockState() : u < 55 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.DIRT_PATH.defaultBlockState();
                return u < 65 ? Blocks.DIRT_PATH.defaultBlockState() : u < 88 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
            }
            default -> {
                return u < 78 ? Blocks.DIRT_PATH.defaultBlockState() : u < 92 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
            }
        }
    }

    private static BlockState pavedSlab(long h) {
        return ((h >>> 9) & 3) == 0 ? Blocks.STONE_BRICK_SLAB.defaultBlockState() : Blocks.COBBLESTONE_SLAB.defaultBlockState();
    }

    private static String wood(RoadRouter.Leg leg) {
        if (leg.link.tAnn < 5f) return "spruce";
        if (leg.link.hi < 0.45f && leg.link.tAnn > 18f) return "acacia";
        if (leg.link.tAnn > 22f && leg.link.hi > 1f) return "jungle";
        return "oak";
    }

    private static BlockState deckBlock(RoadRouter.Leg leg) {
        return switch (wood(leg)) {
            case "spruce" -> Blocks.SPRUCE_PLANKS.defaultBlockState();
            case "acacia" -> Blocks.ACACIA_PLANKS.defaultBlockState();
            case "jungle" -> Blocks.JUNGLE_PLANKS.defaultBlockState();
            default -> Blocks.OAK_PLANKS.defaultBlockState();
        };
    }

    private static BlockState fence(RoadRouter.Leg leg) {
        return switch (wood(leg)) {
            case "spruce" -> Blocks.SPRUCE_FENCE.defaultBlockState();
            case "acacia" -> Blocks.ACACIA_FENCE.defaultBlockState();
            case "jungle" -> Blocks.JUNGLE_FENCE.defaultBlockState();
            default -> Blocks.OAK_FENCE.defaultBlockState();
        };
    }

    private static void prop(BlockSink sink, RoadRouter.RProp pr) {
        int x = pr.x(), z = pr.z();
        if (!sink.writable(x, z) || sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
        int y = sink.surface(x, z);
        for (int k = y; k < y + 4; k++) {
            BlockState b = sink.get(x, k, z);
            if (b.canBeReplaced() && !b.isAir() && b.getFluidState().isEmpty()) sink.set(x, k, z, AIR);
        }
        switch (pr.kind()) {
            case MILESTONE -> {
                sink.set(x, y - 1, z, Blocks.COBBLESTONE.defaultBlockState());
                sink.set(x, y, z, ((x ^ z) & 1) == 0 ? Blocks.MOSSY_COBBLESTONE_WALL.defaultBlockState() : Blocks.COBBLESTONE_WALL.defaultBlockState());
            }
            case CROSS -> {
                sink.set(x, y - 1, z, Blocks.COBBLESTONE.defaultBlockState());
                sink.set(x, y, z, Blocks.MOSSY_STONE_BRICKS.defaultBlockState());
                BlockState post = Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState();
                sink.set(x, y + 1, z, post);
                sink.set(x, y + 2, z, post);
                sink.set(x, y + 3, z, post);
                // arms along x (or z), fences joined to the post
                // (arms only where both stay in this chunk, the only one that draws the cross)
                boolean xOk = (x & 15) != 0 && (x & 15) != 15, zOk = (z & 15) != 0 && (z & 15) != 15;
                if (!xOk && !zOk) break;
                boolean ax = xOk && (!zOk || ((x * 31 + z) & 1) == 0);
                BlockState arm = Blocks.DARK_OAK_FENCE.defaultBlockState();
                if (ax) {
                    sink.set(x + 1, y + 2, z, arm.setValue(CrossCollisionBlock.WEST, true));
                    sink.set(x - 1, y + 2, z, arm.setValue(CrossCollisionBlock.EAST, true));
                } else {
                    sink.set(x, y + 2, z + 1, arm.setValue(CrossCollisionBlock.NORTH, true));
                    sink.set(x, y + 2, z - 1, arm.setValue(CrossCollisionBlock.SOUTH, true));
                }
            }
            case SIGNPOST -> {
                sink.set(x, y, z, Blocks.SPRUCE_FENCE.defaultBlockState());
                sink.set(x, y + 1, z, Blocks.SPRUCE_FENCE.defaultBlockState());
                sink.set(x, y + 2, z, Blocks.SPRUCE_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION, pr.dir() & 15));
            }
        }
    }
}
