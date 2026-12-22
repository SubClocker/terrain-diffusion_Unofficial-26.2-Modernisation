package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework.Form;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework.Use;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import com.github.xandergos.terraindiffusionmc.worldgen.TDSurfaceRules;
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
 * <p>None of it depends on how far the village has grown, only on its founding: later houses take fields, they do not move them.
 */
final class Fields {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private enum Of { ARABLE, PASTURE, MEADOW, ORCHARD, FALLOW, WILD }

    private final SettlementPlan p;
    private final BlockSink sink;
    private final int x0, z0;
    private final long seed;
    private final boolean stony;
    /** For the chunk's columns and one more row to the north and west: what field each belongs to. */
    private static final int N = 17;
    private final long[] id = new long[N * N];
    private final Of[] of = new Of[N * N];
    /** Strip number, place across the strip, and the point the field is laid out from. */
    private final int[] strip = new int[N * N];
    private final boolean[] balk = new boolean[N * N];
    private final double[] mx = new double[N * N], mz = new double[N * N];

    private Fields(SettlementPlan p, BlockSink sink, int x0, int z0) {
        this.p = p;
        this.sink = sink;
        this.x0 = x0;
        this.z0 = z0;
        this.seed = p.settlement.seed();
        Tradition t = p.palette.tradition();
        this.stony = p.boundaryStyle == 2 && (t == Tradition.HIGHLAND || t == Tradition.INLAND || t == Tradition.COAST || t == Tradition.DESERT);
    }

    static void draw(SettlementPlan p, BlockSink sink, int x0, int z0, RoadTile roads, int shift) {
        double far = Math.hypot(x0 + 8 - p.centreX, z0 + 8 - p.centreZ);
        if (far > p.radius * 1.13 + 12) return;
        Fields f = new Fields(p, sink, x0, z0);
        f.layOut();
        for (int z = 0; z < 16; z++)
            for (int x = 0; x < 16; x++)
                if (sink.writable(x0 + x, z0 + z) && p.inFarmland(x0 + x, z0 + z) && (roads == null || !roads.near(x0 + x + shift, z0 + z, 2))) f.column(x0 + x, z0 + z, (z + 1) * N + x + 1);
    }

    // ================================================================================================ layout

    /** Pieces of the old roads near the chunk: {x0, z0, x1, z1, distance along, road}. */
    private double[][] near;

    private void layOut() {
        java.util.List<double[]> all = new java.util.ArrayList<>();
        double cx = x0 + 8, cz = z0 + 8, best = 1e9;
        for (int w = 0; w < p.streets.size(); w++) {
            SettlementPlan.Street s = p.streets.get(w);
            if (s.age() != 0 || s.rank() != 0) continue;
            double along = 0;
            for (int i = 1; i < s.xs().length; i++) {
                double len = Math.hypot(s.xs()[i] - s.xs()[i - 1], s.zs()[i] - s.zs()[i - 1]), d = segment(cx, cz, s.xs()[i - 1], s.zs()[i - 1], s.xs()[i], s.zs()[i])[0];
                if (d < 96) {
                    all.add(new double[]{s.xs()[i - 1], s.zs()[i - 1], s.xs()[i], s.zs()[i], along, w, d});
                    best = Math.min(best, d);
                }
                along += len;
            }
        }
        double most = best + 25;
        all.removeIf(q -> q[6] > most);
        near = all.toArray(new double[0][]);
        for (int z = 0; z < N; z++) for (int x = 0; x < N; x++) field(x0 + x - 1, z0 + z - 1, z * N + x);
    }

    /** {distance to a piece of road, share along it, side}. */
    private static double[] segment(double x, double z, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az, q = dx * dx + dz * dz, u = q < 1e-9 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (z - az) * dz) / q));
        double ex = x - ax - u * dx, ez = z - az - u * dz;
        return new double[]{Math.hypot(ex, ez), u, dx * ez - dz * ex > 0 ? 1 : -1};
    }

    private void field(int x, int z, int i) {
        double px = x + 0.5, pz = z + 0.5, dist = Math.hypot(px - p.centreX, pz - p.centreZ);
        double out = Math.max(0, Math.min(1, (dist - p.coreRadius) / Math.max(1.0, p.radius - p.coreRadius)));   // 0 at the village, 1 at the rim
        // ---- strips along the old roads ----
        double bd = 1e9;
        double[] bs = null, bq = null;
        for (double[] q : near) {
            double[] g = segment(px, pz, q[0], q[1], q[2], q[3]);
            if (g[0] < bd) {
                bd = g[0];
                bs = q;
                bq = g;
            }
        }
        if (bs != null) {
            int way = (int) bs[5], side = (int) bq[2];
            double s = bs[4] + bq[1] * Math.hypot(bs[2] - bs[0], bs[3] - bs[1]);
            long h = SettlementIndex.mix(seed + 31, way, side);
            double w = 8 + 3 * SettlementIndex.unit(h), deep = 42 + 34 * SettlementIndex.unit(SettlementIndex.mix(h, (int) Math.floor(s / 70), 3));
            if (bd < deep) {
                int k = (int) Math.floor(s / w);
                if (s < w * k + edge(h, k)) k--;
                else if (s >= w * (k + 1) + edge(h, k + 1)) k++;
                int g = Math.floorDiv(k, 3), first = 3 * g;
                double mid = w * (first + 1.5), u = mid - s;
                id[i] = SettlementIndex.mix(h, g, 11) | 1;
                strip[i] = k - first;
                balk[i] = s - w * k - edge(h, k) < 1;
                // the gate is on the road, in the middle of the three strips
                double len = Math.max(1e-6, Math.hypot(bs[2] - bs[0], bs[3] - bs[1])), tx = (bs[2] - bs[0]) / len, tz = (bs[3] - bs[1]) / len;
                mx[i] = px + tx * u + tz * side * bd;
                mz[i] = pz + tz * u - tx * side * bd;
                of[i] = use(id[i], out, dist);
                return;
            }
        }
        // ---- furlongs ----
        int F = out < 0.35 ? 27 : out < 0.7 ? 36 : 50, cx = Math.floorDiv(x, F), cz = Math.floorDiv(z, F);
        double d1 = 1e9, bx = 0, bz = 0;
        long bh = 1;
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                long h = SettlementIndex.mix(seed + F, cx + dx, cz + dz);
                double sx = (cx + dx + 0.2 + 0.6 * SettlementIndex.unit(h)) * F, sz = (cz + dz + 0.2 + 0.6 * SettlementIndex.unit(h >>> 7)) * F, d = Math.hypot(px - sx, pz - sz) + 0.12 * F * SettlementIndex.unit(h >>> 23);
                if (d >= d1) continue;
                d1 = d;
                bh = h;
                bx = sx;
                bz = sz;
            }
        id[i] = bh | 1;
        mx[i] = bx;
        mz[i] = bz;
        of[i] = use(id[i], out, dist);
        if (out > 0.75 && SettlementIndex.unit(SettlementIndex.mix(bh, 3, 4)) < (out - 0.75) * 2.5) of[i] = Of.WILD;
        double a = turn((int) bx, (int) bz, bh), u = -(px - bx) * Math.sin(a) + (pz - bz) * Math.cos(a), w = 5 + 4 * SettlementIndex.unit(bh >>> 29);
        strip[i] = (int) Math.floor(u / w);
        balk[i] = u - w * strip[i] < 1;
    }

    private static double edge(long h, int k) {
        return 3 * SettlementIndex.unit(SettlementIndex.mix(h, k, 5)) - 1.5;
    }

    /** Which way the strips of a furlong run: along the contour, on level ground as it came. */
    private double turn(int x, int z, long h) {
        if (p.inGrid(x - 8, z - 8) && p.inGrid(x + 8, z + 8)) {
            double gx = p.groundAt(x + 8, z) - p.groundAt(x - 8, z), gz = p.groundAt(x, z + 8) - p.groundAt(x, z - 8);
            if (Math.hypot(gx, gz) > 1.4) return Math.atan2(gz, gx) + Math.PI / 2;
        }
        // not quite any way: with, across or aslant of the neighbours
        return Math.floorMod(h >>> 11, 4L) * Math.PI / 4 + 0.35 * SettlementIndex.unit(h >>> 19);
    }

    private Of use(long h, double out, double dist) {
        double u = SettlementIndex.unit(SettlementIndex.mix(h, 1, 2));
        boolean infield = dist < p.coreRadius * 0.85 + 6;
        if (infield) return u < 0.3 ? Of.ORCHARD : u < 0.62 ? Of.PASTURE : u < 0.85 ? Of.MEADOW : Of.ARABLE;
        return u < 0.6 ? Of.ARABLE : u < 0.74 ? Of.PASTURE : u < 0.86 ? Of.MEADOW : u < 0.91 && out < 0.5 ? Of.ORCHARD : Of.FALLOW;
    }

    // ================================================================================================ one column

    private void column(int x, int z, int i) {
        if (sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
        Of k = of[i];
        int s = sink.surface(x, z);
        BlockState top = sink.get(x, s - 1, z);
        if (!top.is(BlockTags.DIRT) && !top.is(Blocks.GRASS_BLOCK) && !top.is(Blocks.FARMLAND)) return;
        double slope = slope(x, z);
        long h = SettlementIndex.mix(seed, x, z), f = id[i];
        boolean w = id[i - 1] != f, n = id[i - N] != f, nw = id[i - N - 1] != f, border = w || n || nw;
        if (k == Of.WILD && !border || slope > 0.95) return;
        // ground kept for the next houses: open meadow
        if (p.inGrid(x, z) && p.reserved.length > 0 && p.reserved[(z - p.gz0) * p.gw + x - p.gx0]) {
            clearPlants(x, s, z);
            meadow(x, s, z, h);
            return;
        }
        if (terraced() && k != Of.PASTURE && k != Of.WILD && p.inGrid(x - 9, z - 9) && p.inGrid(x + 9, z + 9) && terrace(x, z, f, h, border)) return;
        if (k == Of.ARABLE && slope > 0.45) k = Of.PASTURE;   // too steep to plough
        clearPlants(x, s, z);
        if (border) {
            int j = w ? i - 1 : n ? i - N : i - N - 1;
            Of o = of[j];
            boolean shut = enclosed(k) || enclosed(o) || stony && k != Of.WILD && o != Of.WILD || p.builtNear(x, z, SettlementPlan.VILLAGE_PAD + 1);
            if (shut) barrier(x, s, z, i, j, w && n && nw && id[i - 1] != id[i - N] && id[i - N - 1] != id[i - 1], enclosed(k) || enclosed(o), h);
            else {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h & 3) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
            }
            return;
        }
        switch (k) {
            case ARABLE -> {
                if (balk[i]) {
                    if (p.irrigate && slope < 0.12 && Math.floorMod(strip[i], 2) == 0) sink.set(x, s - 1, z, Blocks.WATER.defaultBlockState());
                    else sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                    return;
                }
                long g = SettlementIndex.mix(f, Math.floorMod(strip[i], 5), 9);   // neighbours in one furlong grow different things
                if (SettlementIndex.unit(g) < 0.12) {
                    fallow(x, s, z, h);
                    return;
                }
                sink.set(x, s - 1, z, Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7));
                sink.set(x, s, z, crop(SettlementIndex.unit(g >>> 9) < 0.55 ? f : g, h));
            }
            case PASTURE -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h & 15) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
                if ((h >>> 9 & 1023) < 2) sink.spawnAnimal(x + 0.5, s, z + 0.5, (f >>> 5 & 3) == 0 ? "cow" : "sheep");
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

    private static boolean enclosed(Of k) {
        return k == Of.PASTURE || k == Of.ORCHARD;
    }

    // ================================================================================================ boundaries

    /** Wall, hedge, fence or ditch between two fields, with one gate between any two of them. */
    private void barrier(int x, int s, int z, int i, int j, boolean corner, boolean tight, long h) {
        // the gate lies where the line between the two fields' middles crosses the boundary
        double ax = mx[i] - mx[j], az = mz[i] - mz[j], len = Math.hypot(ax, az), cx = (mx[i] + mx[j]) / 2, cz = (mz[i] + mz[j]) / 2;
        boolean gate = len > 6 && Math.abs((x + 0.5 - cx) * -az + (z + 0.5 - cz) * ax) / len < 1.05;
        int style = p.boundaryStyle == 3 && tight ? 1 : p.boundaryStyle;
        if (gate) {
            sink.set(x, s - 1, z, Blocks.COARSE_DIRT.defaultBlockState());
            if (tight) sink.set(x, s, z, p.palette.fenceGate().setValue(FenceGateBlock.FACING, Math.abs(ax) > Math.abs(az) ? Direction.EAST : Direction.SOUTH));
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
                Use use = p.palette.arid() ? Use.BRICK : Use.RUBBLE;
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
        // up and down the slope every thirty blocks or so
        boolean alongX = Math.abs(gx) < Math.abs(gz);
        int across = alongX ? x : z;
        boolean path = Math.floorMod(across + (int) (SettlementIndex.mix(seed, 5, 5) & 31), 32) < 2;
        double damp = Stonework.damp(p.palette, 0, null, false, 99) * 0.8;
        for (int y = Math.min(s, riser ? low : s) - 1; y < lv - 1; y++)
            sink.set(x, y, z, riser ? Stonework.block(p.palette, p.palette.arid() ? Use.BRICK : Use.RUBBLE, Form.FULL, x, y, z, y - low, damp, 0.4) : Blocks.DIRT.defaultBlockState());
        if (riser) {
            if (path) sink.set(x, lv - 1, z, AIR);
            else sink.set(x, lv - 1, z, Stonework.block(p.palette, p.palette.arid() ? Use.BRICK : Use.RUBBLE, Form.FULL, x, lv - 1, z, 1, damp, 0.4));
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
        if (!p.inGrid(x - 2, z - 2) || !p.inGrid(x + 2, z + 2)) return TDSurfaceRules.SlopeRuleSource.slopeAt(x, z);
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
