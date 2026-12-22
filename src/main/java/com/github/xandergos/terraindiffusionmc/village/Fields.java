package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.FieldNet.Field;
import com.github.xandergos.terraindiffusionmc.village.Land.Use;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework.Form;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The land round a village, worked out for one chunk at a time from the plan and the chunk's own ground.
 *
 * <p>Next to the houses lie paddocks, orchards and hay meadows. Along the roads that were there from the beginning the
 * land is cut into long strips that run away from the road, a few to one holder. Beyond them lie furlongs: blocks of
 * parallel strips, each block turned its own way, along the contour where the ground slopes, small near the village and
 * larger further out; at the rim the fields give way to scrub. Ploughland lies open, with a grass balk between strips.
 * Pasture and orchards are enclosed, each with a gate; in stony country everything is walled with what the plough turned
 * up. Hillsides of the terraced traditions are stepped instead.
 *
 * <p>How the land is cut into fields is worked out in {@link FieldNet} and does not depend on how far the village has
 * grown; which fields are worked, and for what, is chosen in {@link Land}.
 */
final class Fields {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private static final Field NONE = new Field();

    private final SettlementPlan p;
    private final BlockSink sink;
    private final int x0, z0;
    private final long seed;
    private final boolean stony;
    /** For the chunk's columns and one more row all round: the field and the place in it. */
    private static final int N = 18;
    private final Field[] at = new Field[N * N];
    private final double[] us = new double[N * N + 1], vs = new double[N * N + 1];
    private final RoadTile roads;
    private final int shift;
    private final FieldNet net;

    private Fields(SettlementPlan p, BlockSink sink, int x0, int z0, RoadTile roads, int shift) {
        this.p = p;
        this.sink = sink;
        this.x0 = x0;
        this.z0 = z0;
        this.roads = roads;
        this.shift = shift;
        this.net = new FieldNet(p);
        this.seed = p.settlement.seed();
        Tradition t = p.palette.tradition();
        this.stony = p.boundaryStyle == 2 && (t == Tradition.HIGHLAND || t == Tradition.INLAND || t == Tradition.COAST || t == Tradition.DESERT || t == Tradition.NORTH_COAST);
    }

    static void draw(SettlementPlan p, BlockSink sink, int x0, int z0, RoadTile roads, int shift) {
        for (double[] s : p.land.stones) if (s[0] > x0 - 9 && s[0] < x0 + 25 && s[1] > z0 - 9 && s[1] < z0 + 25) stone(p, sink, s, roads, shift);
        if (!p.land.touches(x0, z0)) return;
        Fields f = new Fields(p, sink, x0, z0, roads, shift);
        f.layOut();
        for (int z = 0; z < 16; z++)
            for (int x = 0; x < 16; x++) {
                int i = (z + 1) * N + x + 1;
                if (f.at[i] != NONE && sink.writable(x0 + x, z0 + z)) f.column(x0 + x, z0 + z, i);
            }
    }

    /** A boundary stone beside the road where the land of the next village begins. */
    private static void stone(SettlementPlan p, BlockSink sink, double[] s, RoadTile roads, int shift) {
        for (double off = 3; off < 8; off++) {
            int x = (int) Math.floor(s[0] - Math.sin(s[2]) * off), z = (int) Math.floor(s[1] + Math.cos(s[2]) * off);
            if (roads != null && roads.near(x + shift, z, 1)) continue;
            if (!sink.writable(x, z) || sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
            int y = sink.surface(x, z);
            double damp = Stonework.damp(p.palette, 0, null, false, 99);
            sink.set(x, y, z, Stonework.block(p.palette, Stonework.Use.DRESSED, Form.FULL, x, y, z, 0, damp, 0.5));
            sink.set(x, y + 1, z, Stonework.block(p.palette, Stonework.Use.DRESSED, Form.WALL, x, y + 1, z, 1, damp, 0.3));
            return;
        }
    }

    // ================================================================================================ layout

    private void layOut() {
        net.around(x0 + 8, z0 + 8, 12);
        for (int z = 0; z < N; z++)
            for (int x = 0; x < N; x++) {
                int wx = x0 + x - 1, wz = z0 + z - 1, i = z * N + x;
                at[i] = NONE;
                if (p.builtNear(wx, wz, SettlementPlan.VILLAGE_PAD) || roads != null && roads.near(wx + shift, wz, 2)) continue;
                Field q = net.at(wx + 0.5, wz + 0.5);
                us[i] = net.u;
                vs[i] = net.v;
                Land.Use use = p.land.use(q.id);
                if (use == null) continue;
                q.of = use;
                q.open = p.land.open(q.id);
                at[i] = q;
            }
    }

    // ================================================================================================ one column

    private void column(int x, int z, int i) {
        if (sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
        Field f = at[i];
        Use k = f.of;
        int s = sink.surface(x, z);
        BlockState top = sink.get(x, s - 1, z);
        if (!top.is(BlockTags.DIRT) && !top.is(Blocks.GRASS_BLOCK) && !top.is(Blocks.FARMLAND)) return;
        // the boundary belongs to the field east or south of it, against open land to the field itself
        int j = -1, sides = 0;
        for (int e : new int[]{i - 1, i - N, i - N - 1}) if (at[e] != f) {
            if (j < 0) j = e;
            sides++;
        }
        for (int e : new int[]{i + 1, i + N, i + N + 1, i + N - 1, i - N + 1}) if (j < 0 && at[e] == NONE) j = e;
        boolean border = j >= 0;
        double slope = slope(x, z);
        long h = SettlementIndex.mix(seed, x, z), id = f.id;
        if (slope > 0.95) return;
        double across = f.along ? (vs[i] - f.v0) / (f.v1 - f.v0) : (us[i] - f.u0) / (f.u1 - f.u0), wide = (f.along ? f.v1 - f.v0 : f.u1 - f.u0) / f.strips;
        int strip = (int) Math.floor(across * f.strips);
        boolean balk = (across * f.strips - strip) * wide < 1;
        if (terraced() && k != Use.PASTURE && p.inGrid(x - 9, z - 9) && p.inGrid(x + 9, z + 9) && terrace(x, z, id, h, border)) return;
        if (k == Use.ARABLE && slope > 0.45) k = Use.PASTURE;   // too steep to plough
        clearPlants(x, s, z);
        if (border) {
            Field o = at[j];
            boolean rim = o == NONE, tight = enclosed(f) || !rim && enclosed(o);
            // against the village's own walls and gardens only where animals are kept: a green way runs round behind the houses
            boolean behind = rim && p.builtNear(x, z, SettlementPlan.VILLAGE_PAD + 1), shut = tight || stony && !behind && !((f.common || f.open) && (rim || o.common || o.open));
            if (shut) barrier(x, s, z, gate(i, f, o), sides == 3 && at[i - 1] != at[i - N] && at[i - N - 1] != at[i - 1], tight, h);
            else {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h & 3) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
            }
            return;
        }
        switch (k) {
            case ARABLE -> {
                if (balk && strip > 0) {
                    if (p.irrigate && slope < 0.12 && Math.floorMod(strip, 2) == 0) sink.set(x, s - 1, z, Blocks.WATER.defaultBlockState());
                    else sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                    return;
                }
                long g = SettlementIndex.mix(id, Math.floorMod(strip, 5), 9);   // neighbours in one furlong grow different things
                if (SettlementIndex.unit(g) < 0.12) {
                    fallow(x, s, z, h);
                    return;
                }
                if (wide > 5 && (h >>> 20 & 2047) == 0) {
                    sink.set(x, s - 1, z, Blocks.COARSE_DIRT.defaultBlockState());
                    Decor.scarecrow(sink, x, z, s, Direction.from2DDataValue((int) (h >>> 34 & 3)), p.palette);
                    return;
                }
                sink.set(x, s - 1, z, Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7));
                sink.set(x, s, z, crop(SettlementIndex.unit(g >>> 9) < 0.55 ? id : g, h));
            }
            case PASTURE -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h & 15) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
                if (!f.open && (h >>> 9 & 1023) < 2) sink.spawnAnimal(x + 0.5, s, z + 0.5, (id >>> 5 & 3) == 0 ? "cow" : "sheep");
            }
            case MEADOW -> meadow(x, s, z, h);
            case ORCHARD -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h >>> 40 & 7) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
                orchardTree(x, z, s);
            }
            default -> fallow(x, s, z, h);
        }
    }

    /**
     * Which way a gate opens between field f and its neighbour o at a column, or null: two columns in the middle of the
     * stretch they share; against a road or the village in the middle of the field's own side.
     */
    private Direction gate(int i, Field f, Field o) {
        double u = us[i], v = vs[i], mu, mv;
        boolean acrossU;   // the boundary is crossed going along u
        double du = Math.min(u - f.u0, f.u1 - u), dv = Math.min(v - f.v0, f.v1 - v);
        if (o == NONE || o.frame != f.frame) {
            acrossU = o == NONE ? f.frame == 0 && du < dv : false;
            mu = (f.u0 + f.u1) / 2;
            mv = (f.v0 + f.v1) / 2;
            if (o != NONE && f.frame == 0) return null;   // seen from the strips only
        } else {
            acrossU = du < dv;
            mu = (Math.max(f.u0, o.u0) + Math.min(f.u1, o.u1)) / 2;
            mv = (Math.max(f.v0, o.v0) + Math.min(f.v1, o.v1)) / 2;
            if ((acrossU ? Math.min(f.v1, o.v1) - Math.max(f.v0, o.v0) : Math.min(f.u1, o.u1) - Math.max(f.u0, o.u0)) < 6) return null;
        }
        if (Math.abs(acrossU ? v - mv : u - mu) > 1.05) return null;
        // the way through, in the world
        int w = at[i - 1] != f || at[i + 1] == NONE ? 1 : 0, n = at[i - N] != f || at[i + N] == NONE ? 1 : 0;
        if (w == n) return (acrossU ? Math.abs(net.cos) : Math.abs(net.sin)) > 0.7 ? Direction.EAST : Direction.SOUTH;
        return w == 1 ? Direction.EAST : Direction.SOUTH;
    }

    private void meadow(int x, int s, int z, long h) {
        sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
        int r = (int) (h & 31);
        double bloom = Layout.noise(x, z, 9, seed + 3);   // flowers stand in drifts
        BlockState b = r < 16 ? Blocks.SHORT_GRASS.defaultBlockState() : bloom < 0.6 ? AIR : r < 20 ? Blocks.OXEYE_DAISY.defaultBlockState()
                : r < 22 ? Blocks.DANDELION.defaultBlockState() : r < 24 ? (bloom > 0.8 ? Blocks.POPPY : Blocks.CORNFLOWER).defaultBlockState() : AIR;
        if (!b.isAir()) sink.set(x, s, z, b);
    }

    private void fallow(int x, int s, int z, long h) {
        double q = Layout.noise(x, z, 4, seed + 8);
        sink.set(x, s - 1, z, q < 0.4 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
        if (q > 0.55 && (h & 3) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
    }

    private static boolean enclosed(Field f) {
        return !f.common && !f.open && (f.of == Use.PASTURE || f.of == Use.ORCHARD);
    }

    // ================================================================================================ boundaries

    /** Wall, hedge, fence or ditch between two fields, with one gate between any two of them. */
    private void barrier(int x, int s, int z, Direction gate, boolean corner, boolean tight, long h) {
        int style = p.boundaryStyle == 3 && tight ? 1 : p.boundaryStyle;
        if (gate != null) {
            sink.set(x, s - 1, z, Blocks.COARSE_DIRT.defaultBlockState());
            if (tight) sink.set(x, s, z, p.palette.fenceGate().setValue(FenceGateBlock.FACING, gate));
            return;
        }
        double wild = Layout.noise(x, z, 6, seed + 21);
        switch (style) {
            case 0 -> {
                BlockState b = p.palette.leaves().setValue(LeavesBlock.PERSISTENT, true);
                sink.set(x, s, z, b);
                if (wild > 0.35) sink.set(x, s + 1, z, b);
                if (corner) standard(x, s, z, b);
            }
            case 1 -> sink.set(x, s, z, corner ? p.palette.strippedLog() : p.palette.fence());
            case 2 -> {
                // cleared stones: a rough wall, tumbled here and there where no animals are kept, heaps in the corners
                double damp = Stonework.damp(p.palette, 0, null, false, 99);
                Stonework.Use use = p.palette.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE;
                if (corner) {
                    sink.set(x, s, z, Stonework.block(p.palette, use, Form.FULL, x, s, z, 0, damp, 0.6));
                    sink.set(x, s + 1, z, Stonework.block(p.palette, use, Form.SLAB, x, s + 1, z, 1, damp, 0.6));
                } else if (!tight && wild < 0.2) {
                    if (wild > 0.12) sink.set(x, s, z, Stonework.block(p.palette, use, Form.SLAB, x, s, z, 0, damp, 0.6));
                } else sink.set(x, s, z, Stonework.block(p.palette, use, Form.WALL, x, s, z, 0, damp, 0.6));
            }
            default -> {
                sink.set(x, s - 1, z, AIR);
                sink.set(x, s - 2, z, Blocks.MUD.defaultBlockState());
            }
        }
    }

    /** A tree left standing in a hedge, where it has room within its chunk. */
    private void standard(int x, int s, int z, BlockState leaf) {
        int lx = x & 15, lz = z & 15;
        if (lx < 2 || lx > 13 || lz < 2 || lz > 13) return;
        for (int y = 3; y < 7; y++)
            for (int dz = -2; dz <= 2; dz++)
                for (int dx = -2; dx <= 2; dx++) {
                    int r = Math.abs(dx) + Math.abs(dz);
                    if (r <= (y == 6 ? 1 : y == 3 ? 2 : 3) && sink.get(x + dx, s + y, z + dz).isAir()) sink.set(x + dx, s + y, z + dz, leaf);
                }
        for (int y = 0; y < 5; y++) sink.set(x, s + y, z, p.palette.log());
    }

    // ================================================================================================ terraces

    private boolean terraced() {
        Tradition t = p.palette.tradition();
        return t == Tradition.WET_HILLS || t == Tradition.COAST || t == Tradition.TROPICS || t == Tradition.HIGHLAND;
    }

    /** Level of the terrace a column lies on: steps of two blocks in the smoothed ground. */
    private int step(int x, int z) {
        int s = 0;
        for (int dz = -4; dz <= 4; dz += 2) for (int dx = -4; dx <= 4; dx += 2) s += p.groundAt(x + dx, z + dz);
        return Math.floorDiv(s + 25, 50) * 2;
    }

    /**
     * Terraced slope: level strips behind dry-stone walls, rows of clipped tea bushes in the warm wet hills, vegetables
     * elsewhere, a stepped path through the walls now and then. False where the ground does not ask for it.
     */
    private boolean terrace(int x, int z, long f, long h, boolean border) {
        int gx = 0, gz = 0;
        for (int k = -6; k <= 6; k += 3) {
            gx += p.groundAt(x + 6, z + k) - p.groundAt(x - 6, z + k);
            gz += p.groundAt(x + k, z + 6) - p.groundAt(x + k, z - 6);
        }
        double g = Math.hypot(gx, gz) / 60;
        if (g < 0.16 || g > 0.7) return false;
        int lv = step(x, z), s = sink.surface(x, z);
        if (Math.abs(lv - s) > 3) return false;
        int low = Math.min(Math.min(step(x + 1, z), step(x - 1, z)), Math.min(step(x, z + 1), step(x, z - 1)));
        clearPlants(x, s, z);
        boolean riser = low < lv;
        for (int y = lv; y <= Math.max(s, lv) + 1; y++) if (!sink.get(x, y, z).isAir()) sink.set(x, y, z, AIR);
        // up and down the slope, winding, with gaps
        boolean alongX = Math.abs(gx) < Math.abs(gz);
        double across = (alongX ? x : z) + 34 * Layout.noise(x, z, 41, seed + 77);
        boolean path = across - 52 * Math.floor(across / 52) < 2.2 && Layout.noise(x, z, 60, seed + 78) > 0.3;
        double damp = Stonework.damp(p.palette, 0, null, false, 99) * 0.8;
        for (int y = Math.min(s, riser ? low : s) - 1; y < lv - 1; y++)
            sink.set(x, y, z, riser ? Stonework.block(p.palette, p.palette.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE, Form.FULL, x, y, z, y - low, damp, 0.4) : Blocks.DIRT.defaultBlockState());
        if (riser) {
            if (path) sink.set(x, lv - 1, z, AIR);
            else sink.set(x, lv - 1, z, Stonework.block(p.palette, p.palette.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE, Form.FULL, x, lv - 1, z, 1, damp, 0.4));
            return true;
        }
        if (border || path) {
            sink.set(x, lv - 1, z, path ? Blocks.DIRT_PATH.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
            return true;
        }
        boolean tea = p.palette.tradition() == Tradition.WET_HILLS && p.tAnn > 9;
        int row = alongX ? z : x;
        if (tea) {
            sink.set(x, lv - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
            if ((row & 1) == 0 && (h & 31) != 0) sink.set(x, lv, z, Blocks.AZALEA_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
        } else {
            sink.set(x, lv - 1, z, Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7));
            sink.set(x, lv, z, crop(SettlementIndex.mix(f, lv, 4), h));   // a crop to each step
        }
        return true;
    }

    // ================================================================================================ what grows

    private double slope(int x, int z) {
        if (!p.inGrid(x - 2, z - 2) || !p.inGrid(x + 2, z + 2)) {
            // outside the plan's window, from the finished ground of the tile this column lies in
            int n = Terrain.size();
            Terrain t = Terrain.tile(Math.floorDiv(x, n) * n, Math.floorDiv(z, n) * n);
            int w = Math.max(t.x0, x - 2), e = Math.min(t.x0 + t.w - 1, x + 2), a = Math.max(t.z0, z - 2), b = Math.min(t.z0 + t.h - 1, z + 2);
            return Math.hypot((t.g[t.i(e, z)] - t.g[t.i(w, z)]) / (double) (e - w), (t.g[t.i(x, b)] - t.g[t.i(x, a)]) / (double) (b - a));
        }
        return Math.hypot(p.groundAt(x + 2, z) - p.groundAt(x - 2, z), p.groundAt(x, z + 2) - p.groundAt(x, z - 2)) / 4;
    }

    private void clearPlants(int x, int s, int z) {
        for (int y = s; y < s + 3; y++) {
            BlockState b = sink.get(x, y, z);
            if (!b.isAir() && (b.canBeReplaced() || b.is(BlockTags.FLOWERS) || b.is(BlockTags.LEAVES) || b.is(BlockTags.CROPS)
                    || b.getBlock() instanceof VegetationBlock || b.getBlock() instanceof StemBlock)) sink.set(x, y, z, AIR);
        }
    }

    /** Fruit trees on a 5-block lattice, kept off chunk borders so that each lies wholly in one chunk. */
    private void orchardTree(int x, int z, int s) {
        int lx = x & 15, lz = z & 15;
        if (Math.floorMod(x, 5) != 2 || Math.floorMod(z, 5) != 2 || lx == 0 || lx == 15 || lz == 0 || lz == 15) return;
        BlockState log = p.palette.log(), leaves = (SettlementIndex.mix(seed, x, z) & 3) == 0 ? Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState() : Blocks.OAK_LEAVES.defaultBlockState();
        if (p.palette.wood().equals("jungle") || p.palette.wood().equals("acacia")) leaves = p.palette.leaves();
        leaves = leaves.setValue(LeavesBlock.PERSISTENT, true);
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++)
                for (int y = s + 2; y <= s + 3; y++) if (sink.get(x + dx, y, z + dz).isAir()) sink.set(x + dx, y, z + dz, leaves);
        sink.set(x, s + 4, z, leaves);
        for (int y = s; y < s + 3; y++) sink.set(x, y, z, log);
    }

    /** A crop by the plan's climate weights, one to a strip, at a mid-season age. */
    private BlockState crop(long f, long h) {
        float total = 0;
        for (float w : p.cropWeights) total += w;
        double r = SettlementIndex.unit(SettlementIndex.mix(f, 7, 8)) * total;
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
        int age = 2 + (int) (h >>> 20 & 3) + (int) (f >>> 40 & 1) * 2;
        return b instanceof CropBlock c ? c.getStateForAge(Math.min(c.getMaxAge(), age)) : b.defaultBlockState();
    }
}
