package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import com.github.xandergos.terraindiffusionmc.worldgen.TDSurfaceRules;
import java.util.List;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Draws the part of settlements and roads that lies in one chunk. From the ground up: the fields round the villages (worked
 * out per column), the roads between them ({@link RoadTile}), the buildings, and what the plan put on its streets
 * ({@link SettlementPlan#work}). Every block depends only on the plan and on the chunk's own columns, so a settlement
 * comes out the same whatever order its chunks generate in.
 */
public final class SettlementPlacer {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private SettlementPlacer() {
    }

    /** Draws all settlements and roads that touch chunk (chunkX, chunkZ); the generator's entry point. Returns how many. */
    public static int placeChunk(BlockSink sink, int chunkX, int chunkZ) {
        int cx = (chunkX << 4) + 8, cz = (chunkZ << 4) + 8, n = 0;
        List<SettlementIndex.Placed> near = SettlementIndex.near(cx, cz, 12 + SettlementIndex.PLAN_SLACK);
        RoadTile roads = RoadNetwork.enabled() ? RoadTile.of(chunkX, chunkZ) : null;
        for (SettlementIndex.Placed pl : near) {
            SettlementPlan plan = SettlementPlanner.plan(pl.s());
            if (!plan.rejected) fields(plan, at(sink, pl), (chunkX << 4) - pl.shiftX(), chunkZ << 4, roads, pl.shiftX());
        }
        if (roads != null && roads.draw(sink, chunkX, chunkZ)) n++;
        for (SettlementIndex.Placed pl : near) {
            draw(SettlementPlanner.plan(pl.s()), at(sink, pl), (chunkX << 4) - pl.shiftX() >> 4, chunkZ);
            n++;
        }
        return n;
    }

    /** Buildings and streets of one plan in one chunk of the plan's own frame. */
    static void draw(SettlementPlan p, BlockSink sink, int chunkX, int chunkZ) {
        for (BuildingSite b : p.buildings) if (touches(b, chunkX << 4, chunkZ << 4)) BuildingCatalogue.place(b, sink);
        p.work.draw(sink, chunkX, chunkZ);
    }

    static boolean touches(BuildingSite b, int x0, int z0) {
        return b.minX() < x0 + 18 && b.minX() + b.sizeX() > x0 - 2 && b.minZ() < z0 + 18 && b.minZ() + b.sizeZ() > z0 - 2;
    }

    private static BlockSink at(BlockSink w, SettlementIndex.Placed pl) {
        return pl.shiftX() == 0 ? w : new Shifted(w, pl.shiftX());
    }

    /** The world seen from a plan's own frame. */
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
        public void sign(int x, int y, int z, BlockState s, String[] lines) { w.sign(x + shift, y, z, s, lines); }
    }

    // ================================================================================================= fields

    private static void fields(SettlementPlan p, BlockSink sink, int x0, int z0, RoadTile roads, int shift) {
        for (int z = z0; z < z0 + 16; z++)
            for (int x = x0; x < x0 + 16; x++)
                if (sink.writable(x, z) && p.inFarmland(x, z) && (roads == null || !roads.near(x + shift, z, 2))) field(p, sink, x, z);
    }

    private static long hash(SettlementPlan p, int x, int z) {
        return SettlementIndex.mix(p.settlement.seed(), x, z);
    }

    private static double slope(SettlementPlan p, int x, int z) {
        if (!p.inGrid(x - 2, z - 2) || !p.inGrid(x + 2, z + 2)) return TDSurfaceRules.SlopeRuleSource.slopeAt(x, z);
        return Math.hypot(p.groundAt(x + 2, z) - p.groundAt(x - 2, z), p.groundAt(x, z + 2) - p.groundAt(x, z - 2)) / 4;
    }

    private static void clearPlants(BlockSink sink, int x, int s, int z) {
        for (int y = s; y < s + 3; y++) {
            BlockState b = sink.get(x, y, z);
            if (!b.isAir() && (b.canBeReplaced() || b.is(BlockTags.FLOWERS) || b.is(BlockTags.LEAVES) || b.is(BlockTags.CROPS)
                    || b.getBlock() instanceof VegetationBlock || b.getBlock() instanceof StemBlock)) sink.set(x, y, z, AIR);
        }
    }

    /** One farmland column. */
    private static void field(SettlementPlan p, BlockSink sink, int x, int z) {
        if (sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
        double out = Math.max(0, Math.min(1, (Math.hypot(x - p.centreX, z - p.centreZ) - p.coreRadius) / Math.max(1.0, p.radius - p.coreRadius)));   // 0 at the village, 1 at the rim
        // fields: stretched Voronoi cells, small near the village, larger out in the country
        int F = out < 0.35 ? 16 : out < 0.7 ? 24 : 34, cx = Math.floorDiv(x, F), cz = Math.floorDiv(z, F);
        long seed = p.settlement.seed() + F, id = 0;
        double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE, turn = 0;
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                long h = SettlementIndex.mix(seed, cx + dx, cz + dz);
                double ex = x + 0.5 - (cx + dx + 0.15 + 0.7 * SettlementIndex.unit(h)) * F, ez = z + 0.5 - (cz + dz + 0.15 + 0.7 * SettlementIndex.unit(h >>> 7)) * F;
                double a = SettlementIndex.unit(h >>> 19) * Math.PI, u = ex * Math.cos(a) + ez * Math.sin(a), v = -ex * Math.sin(a) + ez * Math.cos(a), d = Math.hypot(u * 0.75, v * 1.25);
                if (d < d1) {
                    d2 = d1;
                    d1 = d;
                    id = h;
                    turn = a;
                } else if (d < d2) d2 = d;
            }
        // the fringe goes wild: woods and scrub between the outer fields
        if (out > 0.75 && SettlementIndex.unit(SettlementIndex.mix(id, 3, 4)) < (out - 0.75) * 2.5) return;
        double slope = slope(p, x, z);
        if (slope > 0.95) return;
        int s = sink.surface(x, z);
        BlockState top = sink.get(x, s - 1, z);
        if (!top.is(BlockTags.DIRT) && !top.is(Blocks.GRASS_BLOCK) && !top.is(Blocks.FARMLAND)) return;
        long h = hash(p, x, z);
        double use = SettlementIndex.unit(SettlementIndex.mix(id, 1, 2));
        if (terraced(p) && use < 0.7 && p.inGrid(x - 9, z - 9) && p.inGrid(x + 9, z + 9) && terrace(p, sink, x, z, id, h, d2 - d1 < 1)) return;
        int kind = use < 0.58 ? 0 : use < 0.78 ? 1 : use < 0.9 ? 2 : use < 0.96 && out < 0.5 ? 3 : 4;   // arable, pasture, meadow, orchard, fallow
        if (slope > 0.45 && kind == 0) kind = 1;   // too steep to plough: grazing
        clearPlants(sink, x, s, z);
        if (d2 - d1 < 1) {
            BlockState b = boundary(p, x, z);
            if (b == null) {   // ditch
                sink.set(x, s - 1, z, AIR);
                sink.set(x, s - 2, z, Blocks.MUD.defaultBlockState());
            } else {
                sink.set(x, s, z, b);
                if (b.getBlock() instanceof LeavesBlock && (h & 3) == 0) sink.set(x, s + 1, z, b);
            }
            return;
        }
        switch (kind) {
            case 0 -> {
                int row = Math.floorMod((int) Math.floor(x * Math.cos(turn) + z * Math.sin(turn)), 9);
                if (row == 4 && slope < 0.12 && (p.irrigate || SettlementIndex.unit(SettlementIndex.mix(id, 5, 6)) < 0.5)) {
                    sink.set(x, s - 1, z, Blocks.WATER.defaultBlockState());
                    return;
                }
                sink.set(x, s - 1, z, Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7));
                sink.set(x, s, z, crop(p, id, h));
            }
            case 1 -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h & 15) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
                if ((h >>> 9 & 1023) < 2) sink.spawnAnimal(x + 0.5, s, z + 0.5, (id & 3) == 0 ? "cow" : "sheep");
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
    }

    // ---- terraces --------------------------------------------------------------------------------------------------

    private static boolean terraced(SettlementPlan p) {
        Tradition t = p.palette.tradition();
        return t == Tradition.WET_HILLS || t == Tradition.COAST || t == Tradition.TROPICS || t == Tradition.HIGHLAND;
    }

    /** Level of the terrace a column lies on: steps of two blocks in the smoothed ground. */
    private static int step(SettlementPlan p, int x, int z) {
        int s = 0;
        for (int dz = -4; dz <= 4; dz += 2) for (int dx = -4; dx <= 4; dx += 2) s += p.groundAt(x + dx, z + dz);
        return Math.floorDiv(s + 25, 50) * 2;
    }

    /**
     * Terraced slope: level strips behind dry-stone walls, rows of clipped tea bushes in the warm wet hills, vegetables
     * elsewhere. False where the ground does not ask for it.
     */
    private static boolean terrace(SettlementPlan p, BlockSink sink, int x, int z, long id, long h, boolean border) {
        int gx = 0, gz = 0;
        for (int k = -6; k <= 6; k += 3) {
            gx += p.groundAt(x + 6, z + k) - p.groundAt(x - 6, z + k);
            gz += p.groundAt(x + k, z + 6) - p.groundAt(x + k, z - 6);
        }
        double g = Math.hypot(gx, gz) / 60;
        if (g < 0.16 || g > 0.7) return false;
        int lv = step(p, x, z), s = sink.surface(x, z);
        if (Math.abs(lv - s) > 3) return false;
        int low = Math.min(Math.min(step(p, x + 1, z), step(p, x - 1, z)), Math.min(step(p, x, z + 1), step(p, x, z - 1)));
        clearPlants(sink, x, s, z);
        boolean riser = low < lv;
        for (int y = lv; y <= Math.max(s, lv) + 1; y++) if (!sink.get(x, y, z).isAir()) sink.set(x, y, z, AIR);
        BlockState stone = p.palette.rubble();
        for (int y = Math.min(s, riser ? low : s) - 1; y < lv - 1; y++) sink.set(x, y, z, riser ? stone : Blocks.DIRT.defaultBlockState());
        if (riser) {
            sink.set(x, lv - 1, z, (h & 7) < 2 ? Blocks.COARSE_DIRT.defaultBlockState() : stone);
            return true;
        }
        if (border) {
            sink.set(x, lv - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
            return true;
        }
        boolean tea = p.palette.tradition() == Tradition.WET_HILLS && p.tAnn > 9;
        int row = Math.abs(gx) > Math.abs(gz) ? x : z;
        if (tea) {
            sink.set(x, lv - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
            if ((row & 1) == 0 && (h & 31) != 0) sink.set(x, lv, z, Blocks.AZALEA_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
        } else if (Math.floorMod(row, 5) == 0) sink.set(x, lv - 1, z, Blocks.COARSE_DIRT.defaultBlockState());
        else {
            sink.set(x, lv - 1, z, Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7));
            sink.set(x, lv, z, crop(p, id, h));
        }
        return true;
    }

    /** Fruit trees on a 5-block lattice, kept off chunk borders so that each lies wholly in one chunk. */
    private static void orchardTree(SettlementPlan p, BlockSink sink, int x, int z, int s) {
        int lx = x & 15, lz = z & 15;
        if (Math.floorMod(x, 5) != 2 || Math.floorMod(z, 5) != 2 || lx == 0 || lx == 15 || lz == 0 || lz == 15) return;
        BlockState log = p.palette.log(), leaves = (hash(p, x, z) & 3) == 0 ? Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState() : Blocks.OAK_LEAVES.defaultBlockState();
        if (p.palette.wood().equals("jungle") || p.palette.wood().equals("acacia")) leaves = p.palette.leaves();
        leaves = leaves.setValue(LeavesBlock.PERSISTENT, true);
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++)
                for (int y = s + 2; y <= s + 3; y++) if (sink.get(x + dx, y, z + dz).isAir()) sink.set(x + dx, y, z + dz, leaves);
        sink.set(x, s + 4, z, leaves);
        for (int y = s; y < s + 3; y++) sink.set(x, y, z, log);
    }

    /** A crop by the plan's climate weights, one to a field, at a mid-season age. */
    private static BlockState crop(SettlementPlan p, long id, long h) {
        float total = 0;
        for (float w : p.cropWeights) total += w;
        double r = SettlementIndex.unit(SettlementIndex.mix(id, 7, 8)) * total;
        String key = "wheat";
        for (int i = 0; i < p.cropWeights.length; i++) {
            if (r < p.cropWeights[i]) {
                key = p.crops[i];
                break;
            }
            r -= p.cropWeights[i];
        }
        Block b = switch (key) {
            case "potato" -> Blocks.POTATOES;
            case "carrot" -> Blocks.CARROTS;
            case "beetroot" -> Blocks.BEETROOTS;
            case "pumpkin" -> Blocks.PUMPKIN_STEM;
            case "melon" -> Blocks.MELON_STEM;
            default -> Blocks.WHEAT;
        };
        int age = 2 + (int) (h >>> 20 & 3) + (int) (id >>> 40 & 1) * 2;
        return b instanceof CropBlock c ? c.getStateForAge(Math.min(c.getMaxAge(), age)) : b.defaultBlockState();
    }

    /** Field boundary by the settlement's style: hedge, fence, dry-stone wall or (null) a ditch. */
    private static BlockState boundary(SettlementPlan p, int x, int z) {
        return switch (p.boundaryStyle) {
            case 0 -> p.palette.leaves().setValue(LeavesBlock.PERSISTENT, true);
            case 1 -> p.palette.fence();
            case 2 -> Things.wall(p.palette, p.settlement.seed(), x, z);
            default -> null;
        };
    }
}
