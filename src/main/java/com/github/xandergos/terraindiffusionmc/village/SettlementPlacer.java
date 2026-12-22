package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Prop;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.worldgen.TDSurfaceRules;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BellAttachType;
import net.minecraft.world.level.block.state.properties.SlabType;
import java.util.List;

/**
 * Draws the part of a settlement that lies in one chunk: streets, square, bridges and quays at their planned levels,
 * yards and gardens, the fields, field boundaries and farm tracks of the farmland ring, levelled building plots with
 * their buildings, outlying farmsteads, and the street furniture. Every block depends only on the plan and on the
 * chunk's own columns, so a settlement spanning many chunks comes out the same whatever order they generate in.
 */
public final class SettlementPlacer {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private SettlementPlacer() {
    }

    /** Statistics of one chunk's drawing (for tests). */
    public static final class Stats {
        public int streetCells, fieldCells, arableCells, buildingsTouched, villagers;
    }

    /**
     * Draws the settlement's part in chunk (chunkX, chunkZ).
     *
     * @param shiftX where the plan's frame lies in the world's: world x = plan x + shiftX
     */
    public static Stats place(SettlementPlan p, int shiftX, BlockSink world, int chunkX, int chunkZ) {
        Stats st = new Stats();
        if (p.rejected) return st;
        BlockSink sink = shiftX == 0 ? world : new Shifted(world, shiftX);
        int x0 = (chunkX << 4) - shiftX, z0 = chunkZ << 4;
        // fields keep off the farm tracks (with a verge) and off the farmyards of outlying farmsteads
        byte[] noField = fieldMask(p, x0, z0);
        // ---- 1. cells: fields, streets, yards, gardens, quays ------------------------------------------------------
        for (int z = z0; z < z0 + 16; z++)
            for (int x = x0; x < x0 + 16; x++) {
                byte k = p.kindAt(x, z);
                if (k != SettlementPlan.NONE && k != SettlementPlan.PLOT) {
                    cell(p, sink, x, z, k);
                    if (k == SettlementPlan.STREET || k == SettlementPlan.SQUARE) st.streetCells++;
                } else if (k == SettlementPlan.NONE && p.inFarmland(x, z)) {
                    int m = noField[((z - z0) << 4) | (x - x0)];
                    if (m == 2) { farmyard(p, sink, x, z); continue; }
                    if (m == 1) { verge(p, sink, x, z); continue; }
                    int r = field(p, sink, x, z);
                    if (r > 0) st.fieldCells++;
                    if (r == 2) st.arableCells++;
                }
            }
        // ---- 2. farm tracks --------------------------------------------------------------------------------------------
        for (SettlementPlan.Track t : p.tracks) track(p, sink, t, x0, z0);
        // ---- 3. buildings ------------------------------------------------------------------------------------------------
        for (BuildingSite b : p.buildings) {
            if (!touches(b, x0, z0)) continue;
            st.buildingsTouched++;
            build(sink, b);
        }
        for (SettlementPlan.Farmstead f : p.farmsteads) {
            if (Math.abs(f.x() - (x0 + 8)) > 40 || Math.abs(f.z() - (z0 + 8)) > 40) continue;
            for (BuildingSite b : SettlementPlanner.farmstead(p, f)) {
                if (!touches(b, x0, z0)) continue;
                st.buildingsTouched++;
                yardAround(sink, b, p.palette);
                build(sink, b);
            }
        }
        // ---- 4. street furniture ---------------------------------------------------------------------------------------
        for (Prop pr : p.props) {
            if (pr.x() < x0 || pr.x() >= x0 + 16 || pr.z() < z0 || pr.z() >= z0 + 16) continue;
            prop(p, sink, pr);
        }
        return st;
    }

    static boolean touches(BuildingSite b, int x0, int z0) {
        return b.minX() < x0 + 17 && b.minX() + b.sizeX() > x0 - 1 && b.minZ() < z0 + 17 && b.minZ() + b.sizeZ() > z0 - 1;
    }

    // ================================================================================================= cells

    private static void cell(SettlementPlan p, BlockSink sink, int x, int z, byte k) {
        if (!sink.writable(x, z)) return;
        int i = p.idx(x, z);
        int y = p.streetY[i];
        int s = sink.surface(x, z);
        int ws = sink.waterSurface(x, z);
        Palette pal = p.palette;
        long h = hash(p, x, z);
        switch (k) {
            case SettlementPlan.STREET, SettlementPlan.SQUARE -> {
                if (ws != Integer.MIN_VALUE) return;   // never fill water
                grade(sink, x, z, s, y, 4, Blocks.DIRT.defaultBlockState());
                sink.set(x, y - 1, z, paving(p, x, z, p.material[i], h, edge(p, x, z, k)));
                // half steps where the next street cell is a block higher
                if (p.material[i] != SettlementPlan.DIRT_PATH && p.material[i] != SettlementPlan.COARSE) {
                    for (Direction d : Direction.Plane.HORIZONTAL) {
                        int nx = x + d.getStepX(), nz = z + d.getStepZ();
                        byte nk = p.kindAt(nx, nz);
                        if ((nk == SettlementPlan.STREET || nk == SettlementPlan.SQUARE) && p.streetY[p.idx(nx, nz)] == y + 1) {
                            BlockState slab = slabFor(p.material[i]);
                            if (slab != null) sink.set(x, y, z, slab);
                            break;
                        }
                    }
                }
            }
            case SettlementPlan.BRIDGE -> {
                BlockState deck = p.material[i] == SettlementPlan.STONE_BRICK || p.material[i] == SettlementPlan.COBBLE
                        ? pal.masonry() : pal.planks();
                sink.set(x, y - 1, z, deck);
                for (int yy = y; yy < y + 4; yy++) sink.set(x, yy, z, AIR);
                boolean rail = false;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    byte nk = p.kindAt(x + d.getStepX(), z + d.getStepZ());
                    if (nk == SettlementPlan.NONE && waterCell(p, x + d.getStepX(), z + d.getStepZ())) rail = true;
                }
                if (rail) sink.set(x, y, z, deck == pal.planks() ? pal.fence() : pal.masonryWall());
            }
            case SettlementPlan.QUAY_EDGE -> {
                if (ws != Integer.MIN_VALUE && ws >= y) return;
                BlockState wall = p.material[i] == SettlementPlan.PLANKS ? pal.log() : pal.masonry();
                for (int yy = Math.min(s, y) - 3; yy < y; yy++) sink.set(x, yy, z, wall);
                for (int yy = y; yy < y + 4; yy++) sink.set(x, yy, z, AIR);
                if (p.material[i] == SettlementPlan.PLANKS) sink.set(x, y - 1, z, pal.planks());
            }
            case SettlementPlan.QUAY -> {
                if (ws != Integer.MIN_VALUE) return;
                grade(sink, x, z, s, y, 4, Blocks.DIRT.defaultBlockState());
                BlockState top = p.material[i] == SettlementPlan.PLANKS ? pal.planks()
                        : (h & 15) < 3 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
                sink.set(x, y - 1, z, top);
            }
            case SettlementPlan.JETTY -> {
                if (ws == Integer.MIN_VALUE) return;
                sink.set(x, y - 1, z, pal.woodSlab().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
                for (int yy = y; yy < y + 3; yy++) sink.set(x, yy, z, AIR);
                if (Math.floorMod(x + z, 3) == 0) {
                    for (int yy = y - 2; yy > y - 12; yy--) {
                        BlockState b = sink.get(x, yy, z);
                        if (!b.is(Blocks.WATER) && !b.isAir()) break;
                        sink.set(x, yy, z, pal.fence());
                    }
                }
            }
            case SettlementPlan.YARD -> {
                if (ws != Integer.MIN_VALUE || Math.abs(s - y) > 3) return;
                grade(sink, x, z, s, y, 3, Blocks.DIRT.defaultBlockState());
                BlockState top = (h & 7) < 2 ? Blocks.COARSE_DIRT.defaultBlockState()
                        : (h & 31) == 5 ? Blocks.DIRT_PATH.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
                if (pal.arid() && (h & 3) != 0) top = Blocks.COARSE_DIRT.defaultBlockState();
                sink.set(x, y - 1, z, top);
            }
            case SettlementPlan.GARDEN -> {
                if (ws != Integer.MIN_VALUE) return;
                clearPlants(sink, x, s, z);
                int row = rowCoord(p, x, z);
                if (Math.floorMod(row, 3) == 2) {
                    sink.set(x, s - 1, z, Blocks.COARSE_DIRT.defaultBlockState());
                } else {
                    sink.set(x, s - 1, z, Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7));
                    sink.set(x, s, z, crop(p, h >>> 8, true));
                }
            }
            case SettlementPlan.FENCE -> {
                if (ws != Integer.MIN_VALUE) return;
                clearPlants(sink, x, s, z);
                sink.set(x, s, z, boundary(p, h, true));
            }
            default -> { }
        }
    }

    /** Raises or cuts the column to walking level y: fill from the surface up, air above (up to {@code clear} blocks). */
    private static void grade(BlockSink sink, int x, int z, int s, int y, int clear, BlockState fill) {
        for (int yy = s; yy < y - 1; yy++) sink.set(x, yy, z, fill);
        int top = Math.max(s, y) + 1;
        for (int yy = y; yy <= Math.max(top, y + clear); yy++) {
            BlockState b = sink.get(x, yy, z);
            if (!b.isAir()) sink.set(x, yy, z, AIR);
        }
    }

    private static void clearPlants(BlockSink sink, int x, int s, int z) {
        for (int yy = s; yy < s + 3; yy++) {
            BlockState b = sink.get(x, yy, z);
            if (!b.isAir() && (b.canBeReplaced() || b.is(BlockTags.FLOWERS) || b.is(BlockTags.LEAVES) || b.is(BlockTags.CROPS)
                    || b.getBlock() instanceof net.minecraft.world.level.block.VegetationBlock
                    || b.getBlock() instanceof net.minecraft.world.level.block.StemBlock))
                sink.set(x, yy, z, AIR);
        }
    }

    /** Farmyard half-widths around a farmstead's yard point (covers the farmhouse, barn and third building plus a margin). */
    static final int YARD_W = 24, YARD_N = 26, YARD_S = 14;

    /**
     * Per column of the chunk: 0 field allowed, 1 verge of a farm track (grass, no crops), 2 farmyard of an outlying
     * farmstead. Worked out from the plan alone (no terrain), so every chunk agrees.
     */
    static byte[] fieldMask(SettlementPlan p, int x0, int z0) {
        byte[] m = new byte[256];
        for (SettlementPlan.Farmstead f : p.farmsteads) {
            int ax = f.x() - YARD_W, bx = f.x() + YARD_W, az = f.z() - YARD_N, bz = f.z() + YARD_S;
            if (bx < x0 || ax > x0 + 15 || bz < z0 || az > z0 + 15) continue;
            for (int z = Math.max(az, z0); z <= Math.min(bz, z0 + 15); z++)
                for (int x = Math.max(ax, x0); x <= Math.min(bx, x0 + 15); x++) {
                    // rounded corners
                    int cx = Math.max(0, Math.max(ax + 6 - x, x - (bx - 6))), cz = Math.max(0, Math.max(az + 6 - z, z - (bz - 6)));
                    if (cx * cx + cz * cz <= 36) m[((z - z0) << 4) | (x - x0)] = 2;
                }
        }
        for (SettlementPlan.Track t : p.tracks) {
            double hw = t.width() / 2.0 + 1.6;
            for (int i = 0; i < t.xs().length - 1; i++) {
                double ax = t.xs()[i], az = t.zs()[i], bx = t.xs()[i + 1], bz = t.zs()[i + 1];
                if (Math.max(ax, bx) + hw < x0 || Math.min(ax, bx) - hw > x0 + 16 || Math.max(az, bz) + hw < z0 || Math.min(az, bz) - hw > z0 + 16) continue;
                double dx = bx - ax, dz = bz - az, l2 = dx * dx + dz * dz;
                for (int z = z0; z < z0 + 16; z++)
                    for (int x = x0; x < x0 + 16; x++) {
                        double px = x + 0.5 - ax, pz = z + 0.5 - az;
                        double u = l2 == 0 ? 0 : Math.max(0, Math.min(1, (px * dx + pz * dz) / l2));
                        double ex = px - u * dx, ez = pz - u * dz;
                        int c = ((z - z0) << 4) | (x - x0);
                        if (ex * ex + ez * ez <= hw * hw && m[c] == 0) m[c] = 1;
                    }
            }
        }
        return m;
    }

    /** Grass verge beside a farm track: no crops, a few weeds. */
    private static void verge(SettlementPlan p, BlockSink sink, int x, int z) {
        if (!sink.writable(x, z) || sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
        int s = sink.surface(x, z);
        BlockState top = sink.get(x, s - 1, z);
        if (!(top.is(BlockTags.DIRT) || top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.FARMLAND))) return;
        clearPlants(sink, x, s, z);
        sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
        if ((hash(p, x, z) & 7) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
    }

    /** The trodden yard of an outlying farmstead: grass and coarse dirt, no crops. */
    private static void farmyard(SettlementPlan p, BlockSink sink, int x, int z) {
        if (!sink.writable(x, z) || sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
        int s = sink.surface(x, z);
        BlockState top = sink.get(x, s - 1, z);
        if (!(top.is(BlockTags.DIRT) || top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.FARMLAND))) return;
        clearPlants(sink, x, s, z);
        long h = hash(p, x, z);
        sink.set(x, s - 1, z, (h & 7) < 2 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
        if ((h & 31) == 3) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
    }

    private static boolean waterCell(SettlementPlan p, int x, int z) {
        return p.inGrid(x, z) && p.waterY[p.idx(x, z)] != SettlementPlan.NO_WATER;
    }

    private static boolean edge(SettlementPlan p, int x, int z, byte k) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            byte nk = p.kindAt(x + d.getStepX(), z + d.getStepZ());
            if (nk != SettlementPlan.STREET && nk != SettlementPlan.SQUARE && nk != SettlementPlan.BRIDGE) return true;
        }
        return false;
    }

    /** Street surface: the planned material, worn at the edges, patched, with puddles of mud and gravel. */
    private static BlockState paving(SettlementPlan p, int x, int z, byte mat, long h, boolean edge) {
        int r = (int) (h & 255);
        // puddles and worn patches in clusters (a coarse hash), more on unpaved streets
        long cl = SettlementIndex.mix(p.settlement.seed(), Math.floorDiv(x, 3), Math.floorDiv(z, 3));
        boolean patch = (cl & 63) < 3;
        switch (mat) {
            case SettlementPlan.COBBLE:
                if (edge && r < 70) return r < 35 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.DIRT_PATH.defaultBlockState();
                if (patch) return r < 128 ? Blocks.GRAVEL.defaultBlockState() : Blocks.MUD.defaultBlockState();
                return r < 30 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : r < 45 ? Blocks.ANDESITE.defaultBlockState()
                        : r < 52 ? Blocks.GRAVEL.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
            case SettlementPlan.STONE_BRICK:
                if (edge && r < 60) return r < 30 ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
                if (patch) return Blocks.COBBLESTONE.defaultBlockState();
                return r < 40 ? Blocks.CRACKED_STONE_BRICKS.defaultBlockState() : r < 70 ? Blocks.MOSSY_STONE_BRICKS.defaultBlockState()
                        : r < 90 ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE_BRICKS.defaultBlockState();
            case SettlementPlan.GRAVEL:
                if (edge && r < 80) return Blocks.COARSE_DIRT.defaultBlockState();
                if (patch) return Blocks.MUD.defaultBlockState();
                return r < 40 ? Blocks.COARSE_DIRT.defaultBlockState() : r < 60 ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
            case SettlementPlan.PACKED_MUD:
                if (edge && r < 70) return Blocks.COARSE_DIRT.defaultBlockState();
                return r < 40 ? Blocks.MUD_BRICKS.defaultBlockState() : r < 70 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.PACKED_MUD.defaultBlockState();
            case SettlementPlan.SANDSTONE:
                if (edge && r < 70) return Blocks.SAND.defaultBlockState();
                return r < 50 ? Blocks.SMOOTH_SANDSTONE.defaultBlockState() : r < 80 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState();
            case SettlementPlan.COARSE:
                if (patch) return Blocks.GRAVEL.defaultBlockState();
                return r < 60 ? Blocks.DIRT_PATH.defaultBlockState() : r < 80 ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
            case SettlementPlan.PLANKS:
                return p.palette.planks();
            default:   // dirt path
                if (edge && r < 90) return r < 45 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
                if (patch) return r < 128 ? Blocks.MUD.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
                return r < 30 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.DIRT_PATH.defaultBlockState();
        }
    }

    private static BlockState slabFor(byte mat) {
        return switch (mat) {
            case SettlementPlan.COBBLE, SettlementPlan.GRAVEL -> Blocks.COBBLESTONE_SLAB.defaultBlockState();
            case SettlementPlan.STONE_BRICK -> Blocks.STONE_BRICK_SLAB.defaultBlockState();
            case SettlementPlan.PACKED_MUD -> Blocks.MUD_BRICK_SLAB.defaultBlockState();
            case SettlementPlan.SANDSTONE -> Blocks.SANDSTONE_SLAB.defaultBlockState();
            default -> null;
        };
    }

    // ================================================================================================= fields

    /** One farmland column: 0 nothing, 1 pasture/meadow/boundary, 2 arable. */
    private static int field(SettlementPlan p, BlockSink sink, int x, int z) {
        if (!sink.writable(x, z)) return 0;
        if (sink.waterSurface(x, z) != Integer.MIN_VALUE) return 0;
        double dC = Math.hypot(x - p.centreX, z - p.centreZ);
        double outer = Math.max(0, Math.min(1, (dC - p.coreRadius) / Math.max(1.0, p.radius - p.coreRadius)));   // 0 at the village, 1 at the rim
        // fields: Voronoi cells, small near the village, larger out in the country
        int F = outer < 0.35 ? 14 : outer < 0.7 ? 22 : 32;
        long seed = p.settlement.seed() + F;
        int cx = Math.floorDiv(x, F), cz = Math.floorDiv(z, F);
        double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE;
        long id = 0;
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                long hh = SettlementIndex.mix(seed, cx + dx, cz + dz);
                double px = (cx + dx + 0.15 + 0.7 * SettlementIndex.unit(hh)) * F;
                double pz = (cz + dz + 0.15 + 0.7 * SettlementIndex.unit(hh >>> 7)) * F;
                // stretched cells: strip fields
                double ex = (x + 0.5 - px), ez = (z + 0.5 - pz);
                double ang = SettlementIndex.unit(hh >>> 19) * Math.PI;
                double u = ex * Math.cos(ang) + ez * Math.sin(ang), v = -ex * Math.sin(ang) + ez * Math.cos(ang);
                double d = Math.hypot(u * 0.75, v * 1.25);
                if (d < d1) { d2 = d1; d1 = d; id = hh; }
                else if (d < d2) d2 = d;
            }
        double use = SettlementIndex.unit(SettlementIndex.mix(id, 1, 2));
        // the fringe goes wild: woods and scrub between the outer fields
        if (outer > 0.75 && SettlementIndex.unit(SettlementIndex.mix(id, 3, 4)) < (outer - 0.75) * 2.5) return 0;
        float slope = TDSurfaceRules.SlopeRuleSource.slopeAt(x, z);
        if (slope > 0.9f) return 0;
        int s = sink.surface(x, z);
        BlockState top = sink.get(x, s - 1, z);
        boolean soil = top.is(BlockTags.DIRT) || top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.FARMLAND);
        if (!soil) return 0;
        long h = hash(p, x, z);
        boolean boundary = d2 - d1 < 1.1 * 0.9;
        int kind;   // 0 arable, 1 pasture, 2 meadow, 3 orchard, 4 fallow
        if (use < 0.58) kind = 0;
        else if (use < 0.78) kind = 1;
        else if (use < 0.9) kind = 2;
        else if (use < 0.95 && outer < 0.4) kind = 3;
        else kind = 4;
        if (kind == 0 && p.settlement.livelihood() != Livelihood.FARMING) kind = 2;   // too cold for grain: hay
        if (slope > 0.45f && kind == 0) kind = 1;   // too steep to plough: grazing
        clearPlants(sink, x, s, z);
        if (boundary) {
            BlockState b = boundary(p, h, false);
            if (b == null) {   // ditch
                sink.set(x, s - 1, z, AIR);
                sink.set(x, s - 2, z, Blocks.MUD.defaultBlockState());
            } else {
                sink.set(x, s, z, b);
                if (b.getBlock() instanceof LeavesBlock && (h & 3) == 0) sink.set(x, s + 1, z, b);
            }
            return 1;
        }
        switch (kind) {
            case 0 -> {
                int row = Math.floorMod((int) Math.floor((x * Math.cos(SettlementIndex.unit(id >>> 19) * Math.PI)
                        + z * Math.sin(SettlementIndex.unit(id >>> 19) * Math.PI))), 9);
                boolean irrigated = p.irrigate || SettlementIndex.unit(SettlementIndex.mix(id, 5, 6)) < 0.5;
                if (row == 4 && irrigated && slope < 0.15f) {
                    sink.set(x, s - 1, z, Blocks.WATER.defaultBlockState());
                    return 2;
                }
                sink.set(x, s - 1, z, Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7));
                sink.set(x, s, z, crop(p, id, false, h));
                return 2;
            }
            case 1 -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h & 15) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
            }
            case 2 -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                int r = (int) (h & 31);
                sink.set(x, s, z, r < 18 ? Blocks.SHORT_GRASS.defaultBlockState() : r < 20 ? Blocks.DANDELION.defaultBlockState()
                        : r < 22 ? Blocks.POPPY.defaultBlockState() : r < 23 ? Blocks.CORNFLOWER.defaultBlockState() : AIR);
            }
            case 3 -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                orchardTree(p, sink, x, z, s);
            }
            default -> sink.set(x, s - 1, z, (h & 3) == 0 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
        }
        return 1;
    }

    /** Fruit trees on a 5-block lattice, kept off chunk borders so each lies wholly in one chunk. */
    private static void orchardTree(SettlementPlan p, BlockSink sink, int x, int z, int s) {
        int lx = x & 15, lz = z & 15;
        if (Math.floorMod(x, 5) != 2 || Math.floorMod(z, 5) != 2 || lx == 0 || lx == 15 || lz == 0 || lz == 15) return;
        BlockState log = p.palette.log(), leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
        if (p.palette.wood().equals("jungle") || p.palette.wood().equals("acacia")) leaves = p.palette.leaves().setValue(LeavesBlock.PERSISTENT, true);
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++)
                for (int y = s + 2; y <= s + 3; y++)
                    if (sink.get(x + dx, y, z + dz).isAir()) sink.set(x + dx, y, z + dz, leaves);
        sink.set(x, s + 4, z, leaves);
        sink.set(x, s, z, log);
        sink.set(x, s + 1, z, log);
        sink.set(x, s + 2, z, log);
    }

    private static int rowCoord(SettlementPlan p, int x, int z) {
        int o = p.owner[p.idx(x, z)];
        if (o >= 0 && o < p.buildings.size() && p.buildings.get(o).facing().getAxis() == Direction.Axis.X) return x;
        return z;
    }

    private static BlockState crop(SettlementPlan p, long id, boolean garden) {
        return crop(p, id, garden, id);
    }

    /** A crop chosen by the plan's climate weights (per field), at a mid-season age. */
    private static BlockState crop(SettlementPlan p, long id, boolean garden, long h) {
        float total = 0;
        for (int i = 0; i < p.cropWeights.length; i++) total += garden && i == 0 ? p.cropWeights[i] * 0.3f : p.cropWeights[i];
        double r = SettlementIndex.unit(SettlementIndex.mix(id, 7, 8)) * total;
        String key = "wheat";
        for (int i = 0; i < p.cropWeights.length; i++) {
            float w = garden && i == 0 ? p.cropWeights[i] * 0.3f : p.cropWeights[i];
            if (r < w) { key = p.crops[i]; break; }
            r -= w;
        }
        int age = 2 + (int) ((h >>> 20) & 3) + (int) ((id >>> 40) & 1) * 2;
        Block b = switch (key) {
            case "potato" -> Blocks.POTATOES;
            case "carrot" -> Blocks.CARROTS;
            case "beetroot" -> Blocks.BEETROOTS;
            case "pumpkin" -> Blocks.PUMPKIN_STEM;
            case "melon" -> Blocks.MELON_STEM;
            default -> Blocks.WHEAT;
        };
        if (b instanceof CropBlock c) return c.getStateForAge(Math.min(c.getMaxAge(), age));
        return b.defaultBlockState();
    }

    /** Field boundary by the settlement's style: hedge, fence, dry-stone wall or (null) a ditch. */
    private static BlockState boundary(SettlementPlan p, long h, boolean garden) {
        int style = garden ? (p.boundaryStyle == 3 ? 1 : p.boundaryStyle) : p.boundaryStyle;
        return switch (style) {
            case 0 -> p.palette.leaves().setValue(LeavesBlock.PERSISTENT, true);
            case 1 -> p.palette.fence();
            case 2 -> (h & 7) < 2 ? Blocks.MOSSY_COBBLESTONE_WALL.defaultBlockState() : Blocks.COBBLESTONE_WALL.defaultBlockState();
            default -> null;
        };
    }

    // ================================================================================================= tracks

    private static void track(SettlementPlan p, BlockSink sink, SettlementPlan.Track t, int x0, int z0) {
        double hw = t.width() / 2.0;
        for (int i = 0; i < t.xs().length - 1; i++) {
            double ax = t.xs()[i], az = t.zs()[i], bx = t.xs()[i + 1], bz = t.zs()[i + 1];
            if (Math.max(ax, bx) + hw < x0 || Math.min(ax, bx) - hw > x0 + 16 || Math.max(az, bz) + hw < z0 || Math.min(az, bz) - hw > z0 + 16) continue;
            double dx = bx - ax, dz = bz - az, l2 = dx * dx + dz * dz;
            for (int z = z0; z < z0 + 16; z++)
                for (int x = x0; x < x0 + 16; x++) {
                    double px = x + 0.5 - ax, pz = z + 0.5 - az;
                    double u = l2 == 0 ? 0 : Math.max(0, Math.min(1, (px * dx + pz * dz) / l2));
                    double ex = px - u * dx, ez = pz - u * dz;
                    if (ex * ex + ez * ez > hw * hw) continue;
                    if (!sink.writable(x, z) || p.kindAt(x, z) != SettlementPlan.NONE) continue;
                    if (sink.waterSurface(x, z) != Integer.MIN_VALUE) continue;
                    int s = sink.surface(x, z);
                    clearPlants(sink, x, s, z);
                    // the track goes round obstacles placed above (no blocks over its surface)
                    long h = hash(p, x, z);
                    boolean centre = ex * ex + ez * ez < 0.3;   // grass down the middle
                    sink.set(x, s - 1, z, centre && (h & 3) != 0 ? Blocks.GRASS_BLOCK.defaultBlockState()
                            : (h & 7) < 2 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.DIRT_PATH.defaultBlockState());
                }
        }
    }

    // ================================================================================================= buildings

    /** Levels the plot (foundation up to the floor, air above) and draws the building. */
    static void build(BlockSink sink, BuildingSite b) {
        int gy = b.groundY();
        BlockState found = b.palette().foundation(), alt = b.palette().foundationAlt();
        int clear = b.type().height + b.depth() / 2 + 4;
        for (int z = b.minZ(); z < b.minZ() + b.sizeZ(); z++)
            for (int x = b.minX(); x < b.minX() + b.sizeX(); x++) {
                if (!sink.writable(x, z)) continue;
                int s = sink.surface(x, z);
                for (int y = Math.min(s, gy) - 2; y < gy; y++) {
                    if (y >= s - 1 || y >= gy - 1) sink.set(x, y, z, ((x * 31 + y * 7 + z) & 7) == 0 ? alt : found);
                }
                for (int y = gy; y < gy + clear; y++) sink.set(x, y, z, AIR);
            }
        BuildingCatalogue.build(b, sink);
    }

    /** Farmsteads: a ring of trodden yard around each building at its level. */
    static void yardAround(BlockSink sink, BuildingSite b, Palette pal) {
        int gy = b.groundY();
        for (int z = b.minZ() - 2; z < b.minZ() + b.sizeZ() + 2; z++)
            for (int x = b.minX() - 2; x < b.minX() + b.sizeX() + 2; x++) {
                boolean inside = x >= b.minX() && x < b.minX() + b.sizeX() && z >= b.minZ() && z < b.minZ() + b.sizeZ();
                if (inside || !sink.writable(x, z) || sink.waterSurface(x, z) != Integer.MIN_VALUE) continue;
                int s = sink.surface(x, z);
                if (Math.abs(s - gy) > 2) continue;
                grade(sink, x, z, s, gy, 3, Blocks.DIRT.defaultBlockState());
                sink.set(x, gy - 1, z, ((x ^ z) & 3) == 0 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
            }
    }

    // ================================================================================================= props

    private static void prop(SettlementPlan p, BlockSink sink, Prop pr) {
        int x = pr.x(), z = pr.z(), y = pr.y();
        if (!sink.writable(x, z) || sink.waterSurface(x, z) != Integer.MIN_VALUE && pr.kind() != SettlementPlan.PropKind.MOORING_POST
                && pr.kind() != SettlementPlan.PropKind.STEPS) return;
        Palette pal = p.palette;
        Direction dir = Direction.from2DDataValue(pr.dir());
        switch (pr.kind()) {
            case LAMP -> {
                sink.set(x, y - 1, z, pal.foundation());
                sink.set(x, y, z, pal.fence());
                sink.set(x, y + 1, z, pal.fence());
                sink.set(x, y + 2, z, Blocks.LANTERN.defaultBlockState());
            }
            case BENCH -> sink.set(x, y, z, pal.woodStairs().setValue(StairBlock.FACING, dir));
            case TROUGH -> sink.set(x, y, z, Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL, 3));
            case HAY -> {
                sink.set(x, y, z, Blocks.HAY_BLOCK.defaultBlockState());
                if ((hash(p, x, z) & 1) == 0) sink.set(x, y + 1, z, Blocks.HAY_BLOCK.defaultBlockState());
            }
            case CART -> {
                sink.set(x, y, z, Blocks.BARREL.defaultBlockState());
                sink.set(x, y + 1, z, Blocks.HAY_BLOCK.defaultBlockState());
            }
            case SIGNPOST -> {
                sink.set(x, y, z, pal.fence());
                sink.set(x, y + 1, z, Blocks.OAK_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION, pr.dir() & 15));
            }
            case BARREL -> sink.set(x, y, z, Blocks.BARREL.defaultBlockState());
            case FLOWERS -> {
                sink.set(x, y - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                Block[] fl = {Blocks.POPPY, Blocks.DANDELION, Blocks.AZURE_BLUET, Blocks.OXEYE_DAISY, Blocks.CORNFLOWER, Blocks.ALLIUM};
                sink.set(x, y, z, fl[(int) Math.floorMod(hash(p, x, z), (long) fl.length)].defaultBlockState());
            }
            case SMALL_TREE -> {
                sink.set(x, y - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                sink.set(x, y, z, (hash(p, x, z) & 1) == 0 ? Blocks.FLOWERING_AZALEA.defaultBlockState() : Blocks.AZALEA.defaultBlockState());
            }
            case BELL -> {
                sink.set(x, y - 1, z, pal.masonry());
                sink.set(x, y, z, Blocks.BELL.defaultBlockState().setValue(BellBlock.ATTACHMENT, BellAttachType.FLOOR)
                        .setValue(BellBlock.FACING, dir));
            }
            case MOORING_POST -> {
                sink.set(x, y, z, pal.fence());
            }
            case STEPS -> {
                BlockState stair = pal.masonryStairs().setValue(StairBlock.FACING, dir.getOpposite());
                sink.set(x, y - 1, z, stair);
            }
            default -> sink.set(x, y, z, Blocks.BARREL.defaultBlockState());
        }
        if (pr.kind() == SettlementPlan.PropKind.LAMP) {
            sink.set(x, y + 2, z, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, false));
        }
    }

    static long hash(SettlementPlan p, int x, int z) {
        return SettlementIndex.mix(p.settlement.seed() ^ 0xA5A5L, x, z);
    }

    /** A sink seen from a plan frame shifted by {@code shift} blocks in x. */
    private record Shifted(BlockSink w, int shift) implements BlockSink {
        public boolean writable(int x, int z) { return w.writable(x + shift, z); }
        public BlockState get(int x, int y, int z) { return w.get(x + shift, y, z); }
        public void set(int x, int y, int z, BlockState s) { w.set(x + shift, y, z, s); }
        public int surface(int x, int z) { return w.surface(x + shift, z); }
        public int waterSurface(int x, int z) { return w.waterSurface(x + shift, z); }
        public int minY() { return w.minY(); }
        public int maxY() { return w.maxY(); }
        public void spawnVillager(double x, double y, double z, String prof) { w.spawnVillager(x + shift, y, z, prof); }
        public void spawnAnimal(double x, double y, double z, String type) { w.spawnAnimal(x + shift, y, z, type); }
    }

    /** Settlements touching chunk (chunkX, chunkZ) and draws each (the generator's entry point). */
    public static int placeChunk(BlockSink sink, int chunkX, int chunkZ) {
        int cx = (chunkX << 4) + 8, cz = (chunkZ << 4) + 8;
        List<SettlementIndex.Placed> near = SettlementIndex.near(cx, cz, 12 + SettlementIndex.PLAN_SLACK);
        int n = 0;
        for (SettlementIndex.Placed pl : near) {
            SettlementPlan plan = SettlementPlanner.plan(pl.s());
            if (plan.rejected) continue;
            place(plan, pl.shiftX(), sink, chunkX, chunkZ);
            n++;
        }
        if (RoadNetwork.enabled()) n += RoadPlacer.drawChunk(sink, chunkX, chunkZ, near).cells > 0 ? 1 : 0;
        return n;
    }
}
