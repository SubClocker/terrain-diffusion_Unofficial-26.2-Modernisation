package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework.Form;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A farm by itself out in the fields, beside one of their lanes: the house at the back of a yard with its front to the
 * lane, the barn at right angles to it, a kitchen garden behind, a tree and a trough, and a wall, hedge or fence round all.
 *
 * <p>{@link Land} says where one could stand, from the country's own resolution. Whether it does is seen on the finished
 * ground of the one terrain tile it lies in; every chunk that asks gets the same answer.
 */
final class Homestead {
    /** A place for a farm: a point of a lane, the side of the yard towards the lane, which end the barn is at, its size. */
    record Spot(double x, double z, Direction front, boolean mirror, int variant, int off, long seed) {
        int wide() {
            return 2 + BuildingType.FARMHOUSE.width(variant) + 3 + BuildingType.BARN.depth(0) + 2;
        }

        int deep() {
            return COURT + BuildingType.FARMHOUSE.depth(variant) + 4 + back();
        }

        /** Most farms have a second yard behind the house, for carts and stores. */
        int back() {
            return (seed >>> 40 & 7) < 5 ? 10 : 0;
        }

        /** Column {@code u} along the front, {@code v} back from it. */
        int wx(int u, int v) {
            int a = (mirror ? wide() - 1 - u : u) - gate();
            Direction al = front.getClockWise();
            return (int) Math.floor(x) + al.getStepX() * a - front.getStepX() * (off + v);
        }

        int wz(int u, int v) {
            int a = (mirror ? wide() - 1 - u : u) - gate();
            Direction al = front.getClockWise();
            return (int) Math.floor(z) + al.getStepZ() * a - front.getStepZ() * (off + v);
        }

        /** Where the gate is, along the front from its left end. */
        private int gate() {
            int g = 2 + BuildingType.FARMHOUSE.width(variant) / 2;
            return mirror ? wide() - 1 - g : g;
        }

        int gateU() {
            return 2 + BuildingType.FARMHOUSE.width(variant) / 2;
        }
    }

    /** From the front wall to the house. */
    private static final int COURT = 10;
    static final Homestead NONE = new Homestead();

    final List<BuildingSite> sites = new ArrayList<>();
    private Overlay.Baked work = Overlay.Baked.NONE;
    /** The ground it takes, with two columns round it. */
    private int x0, z0, w, d;
    private boolean[] takes = new boolean[0];

    /** Whether the crown of a tree would meet that of one of the farm's own; {@code shift}: from its frame into the world's. */
    boolean meets(KeptTree k, int shift) {
        return work.meets(k, shift);
    }

    /** Whether a crown reaching {@code r} blocks from (x, z) would meet that of one of the farm's trees; in the world's own frame. */
    boolean meets(int x, int z, float r) {
        return work.meets(x, z, r);
    }

    /** Whether anything of the farm lies within {@code pad} blocks of the column; in the world's own frame. */
    boolean near(int x, int z, int pad) {
        for (int c = Math.max(z0, z - pad); c <= Math.min(z0 + d - 1, z + pad); c++)
            for (int a = Math.max(x0, x - pad); a <= Math.min(x0 + w - 1, x + pad); a++) if (takes[(c - z0) * w + a - x0]) return true;
        return false;
    }

    /** Whether the column belongs to the farm; in the world's own frame. */
    boolean takes(int x, int z) {
        return x >= x0 && z >= z0 && x < x0 + w && z < z0 + d && takes[(z - z0) * w + x - x0];
    }

    void draw(BlockSink sink, int chunkX, int chunkZ) {
        for (BuildingSite b : sites) if (SettlementPlacer.touches(b, chunkX << 4, chunkZ << 4)) BuildingCatalogue.place(b, new Paving.Mason(sink));
        if (work.touches(chunkX, chunkZ)) work.draw(sink, chunkX, chunkZ);
    }

    /** The farm at a spot as the ground allows it, {@link #NONE} where it does not. */
    static Homestead of(SettlementPlan p, Spot s, int shift) {
        int W = s.wide(), D = s.deep(), T = Terrain.size(), ax = s.wx(0, -s.off) + shift, az = s.wz(0, -s.off), bx = s.wx(W - 1, D - 1) + shift, bz = s.wz(W - 1, D - 1);
        int lx = Math.min(ax, bx), hx = Math.max(ax, bx), lz = Math.min(az, bz), hz = Math.max(az, bz), tx = Math.floorDiv(lx, T) * T, tz = Math.floorDiv(lz, T) * T;
        if (lx - tx < 5 || lz - tz < 5 || hx - tx > T - 6 || hz - tz > T - 6) return NONE;
        Terrain t = Terrain.tile(tx, tz);
        RoadTile roads = RoadNetwork.enabled() ? RoadTile.tile(tx, tz) : null;
        for (int z = lz - 2; z <= hz + 2; z++)
            for (int x = lx - 2; x <= hx + 2; x++) if (t.wy[t.i(x, z)] != Terrain.DRY || roads != null && roads.near(x, z, 1)) return NONE;
        Palette pal = p.palette;
        boolean m = s.mirror;
        int hw = BuildingType.FARMHOUSE.width(s.variant);
        // the house looks to the lane, the barn door into the yard
        Plot house = plot(BuildingType.FARMHOUSE, s.variant, s.front, s, 2, COURT, hw, BuildingType.FARMHOUSE.depth(s.variant), shift);
        Direction side = m ? s.front.getClockWise() : s.front.getCounterClockWise();
        Plot barn = plot(BuildingType.BARN, 0, side, s, 2 + hw + 3, 2, BuildingType.BARN.depth(0), BuildingType.BARN.width(0), shift);
        if (!level(house, t, Integer.MIN_VALUE) || !level(barn, t, house.gy)) return NONE;
        List<Plot> all = new ArrayList<>(List.of(house, barn));
        if (s.back() > 0) {
            // carts behind the house, and by the back wall what the country has: doves, roots under earth, or a shed
            Plot carts = plot(BuildingType.CART_SHED, 0, s.front, s, 2, D - 2 - BuildingType.CART_SHED.depth(0), BuildingType.CART_SHED.width(0), BuildingType.CART_SHED.depth(0), shift);
            BuildingType k = switch (pal.tradition()) {
                case BOREAL, STEPPE, NORTH_COAST -> BuildingType.ROOT_CELLAR;
                case INLAND, COAST, DESERT, HIGHLAND -> (s.seed >>> 44 & 3) != 0 ? BuildingType.DOVECOTE : BuildingType.SHED;
                default -> BuildingType.SHED;
            };
            Plot store = plot(k, 0, s.front, s, W - 3 - k.width(0), D - 2 - k.depth(0), k.width(0), k.depth(0), shift);
            if (level(carts, t, house.gy)) all.add(carts);
            if (level(store, t, house.gy)) all.add(store);
        }
        Plot[] houses = all.toArray(new Plot[0]);
        Homestead h = new Homestead();
        h.x0 = lx - 2;
        h.z0 = lz - 2;
        h.w = hx - lx + 5;
        h.d = hz - lz + 5;
        h.takes = new boolean[h.w * h.d];
        Layout l = new Layout(t);
        for (Plot q : houses) {
            for (int b = 0; b < q.d; b++) for (int a = 0; a < q.w; a++) l.claim(q.wx(a, b), q.wz(a, b), Layout.PLOT, 2 * q.gy, 1);
            BuildingSite b = q.site(t, pal, 5);
            h.sites.add(b);
            for (int[] e : BuildingCatalogue.doors(b)) for (int k = 0; k < 5; k++) l.take(b.worldX(e[0], e[1] - k), b.worldZ(e[0], e[1] - k));
        }
        BlockState grass = Things.s(Blocks.GRASS_BLOCK), dirt = Things.s(Blocks.DIRT);
        int gate = s.gateU(), gy = 0;
        for (int v = 0; v < D; v++)
            for (int u = 0; u < W; u++) {
                int x = s.wx(u, v) + shift, z = s.wz(u, v);
                h.keep(x, z, 2);
                if (l.at(x, z) == Layout.PLOT) continue;
                int y = height(t, x, z, houses);
                long q = SettlementIndex.mix(s.seed, x, z);
                boolean rim = u == 0 || v == 0 || u == W - 1 || v == D - 1, way = Math.abs(u - gate) <= 1;
                if (rim) {
                    l.claim(x, z, Layout.FENCE, 2 * y, 1);
                    if (v == 0 && way) {
                        l.surface(x, z, Things.s((q & 3) == 0 ? Blocks.GRAVEL : Blocks.DIRT_PATH), null, dirt);
                        gy = y;
                        continue;
                    }
                    l.surface(x, z, grass, null, dirt);
                    if (v == 0 && Math.abs(u - gate) == 2) {
                        post(l, x, y, z, p, u < gate);
                        continue;
                    }
                    boolean corner = (u == 0 || u == W - 1) && (v == 0 || v == D - 1);
                    rim(l, x, y, z, p, corner, q);
                    continue;
                }
                // worn bare before the doors and from the gate, green in the corners
                int lane = 2 + hw + 1;   // between house and barn to the yard behind
                double worn = v < COURT ? 1.1 - Math.min(Math.abs(u - gate), Math.abs(v - 6) * 1.2) / 9.0
                        : s.back() > 0 && (Math.abs(u - lane) < 2 || v > D - 13 && v < D - 7) ? 0.95 - Math.max(0, Math.abs(u - lane) - 5) / 14.0 : 0.15;
                boolean garden = u > 2 + hw + 2 && v > 14 && v < D - 2 - s.back() && u < W - 2;
                l.claim(x, z, garden ? Layout.GARDEN : Layout.YARD, 2 * y, 1);
                if (garden) {
                    boolean path = u == 2 + hw + 3 || v == 15 || (v - 15) % 4 == 0;
                    l.surface(x, z, Things.s(path ? Blocks.COARSE_DIRT : Blocks.FARMLAND), null, dirt);
                    if (!path) l.o.set(x, y, z, ((CropBlock) (((v - 15) / 4 + (s.seed & 1)) % 2 == 0 ? Blocks.CARROTS : Blocks.POTATOES)).getStateForAge(3 + (int) (q >>> 9 & 3)));
                    l.take(x, z);
                    continue;
                }
                double u1 = SettlementIndex.unit(q) * 0.6 + 0.4 * Layout.noise(x, z, 5, s.seed);
                l.surface(x, z, u1 > worn ? grass : Things.s((q >>> 20 & 7) < 3 ? Blocks.COARSE_DIRT : (q >>> 20 & 7) == 3 ? Blocks.GRAVEL : Blocks.DIRT_PATH), null, dirt);
                if (u1 > worn && (q >>> 30 & 3) == 0) l.o.soft(x, y, z, Things.s(Blocks.SHORT_GRASS));
            }
        // from the gate down to the lane
        for (int v = -1; v > -s.off; v--)
            for (int k = -1; k <= 1; k++) {
                int x = s.wx(gate + k, v) + shift, z = s.wz(gate + k, v), g = t.ground(x, z);
                h.keep(x, z, 0);
                l.claim(x, z, Layout.YARD, 2 * Math.max(gy + v, Math.min(gy - v, g)), 1);
                l.surface(x, z, Things.s((SettlementIndex.mix(s.seed, x, z) & 7) < 2 ? Blocks.COARSE_DIRT : Blocks.DIRT_PATH), null, dirt);
            }
        things(l, t, p, s, shift, hw, W, D);
        l.emit();
        h.work = l.o.bake();
        return h;
    }

    private void keep(int x, int z, int pad) {
        for (int b = z - pad; b <= z + pad; b++) for (int a = x - pad; a <= x + pad; a++) takes[(b - z0) * w + a - x0] = true;
    }

    /** A building whose part of the yard begins at (u, v), {@code a} along the front and {@code b} deep. */
    private static Plot plot(BuildingType k, int variant, Direction f, Spot s, int u, int v, int a, int b, int shift) {
        Plot q = Plot.of(k, variant, f, 0);
        q.minX = Math.min(s.wx(u, v), s.wx(u + a - 1, v + b - 1)) + shift;
        q.minZ = Math.min(s.wz(u, v), s.wz(u + a - 1, v + b - 1));
        q.seed = SettlementIndex.mix(s.seed, k.ordinal(), 3);
        return q;
    }

    private static boolean level(Plot q, Terrain t, int near) {
        int[] g = new int[q.w * q.d];
        int n = 0;
        for (int b = 0; b < q.d; b++) for (int a = 0; a < q.w; a++) g[n++] = t.ground(q.wx(a, b), q.wz(a, b));
        java.util.Arrays.sort(g);
        q.gy = near == Integer.MIN_VALUE ? g[n / 2] : Math.max(near - 1, Math.min(near + 1, g[n / 2]));
        return g[n - 1] - q.gy <= 4 && q.gy - g[0] <= 3;
    }

    /** Level of the yard: the ground, brought to the floors near the buildings in steps of one. */
    private static int height(Terrain t, int x, int z, Plot... near) {
        int sum = 0;
        for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) sum += t.ground(x + a, z + b);
        int y = Math.floorDiv(2 * sum + 9, 18);
        for (int k = near.length - 1; k >= 0; k--) {
            Plot q = near[k];
            int w = q.facing.getAxis() == Direction.Axis.Z ? q.w : q.d, d = q.facing.getAxis() == Direction.Axis.Z ? q.d : q.w;
            int e = Math.max(Math.max(q.minX - x, x - q.minX - w + 1), Math.max(q.minZ - z, z - q.minZ - d + 1)), far = Math.max(0, e - 1) / 2;
            y = Math.max(q.gy - far, Math.min(q.gy + far, y));
        }
        return y;
    }

    private static void post(Layout l, int x, int y, int z, SettlementPlan p, boolean light) {
        if (p.boundaryStyle == 2 || p.palette.arid()) {
            double damp = Stonework.damp(p.palette, 0, null, false, 99);
            for (int k = 0; k < 2; k++) l.o.set(x, y + k, z, Stonework.block(p.palette, Stonework.Use.DRESSED, Form.FULL, x, y + k, z, k, damp, 0.3));
            l.o.set(x, y + 2, z, Stonework.block(p.palette, Stonework.Use.DRESSED, Form.SLAB, x, y + 2, z, 2, damp, 0.3));
            return;
        }
        l.o.set(x, y, z, p.palette.strippedLog());
        l.o.set(x, y + 1, z, p.palette.strippedLog());
        l.o.set(x, y + 2, z, light ? Things.s(Blocks.LANTERN) : p.palette.fence());
    }

    private static void rim(Layout l, int x, int y, int z, SettlementPlan p, boolean corner, long q) {
        Palette pal = p.palette;
        switch (p.boundaryStyle) {
            case 0 -> {
                BlockState b = pal.leaves().setValue(LeavesBlock.PERSISTENT, true);
                l.o.set(x, y, z, b);
                if (corner || (q & 7) != 0) l.o.set(x, y + 1, z, b);
            }
            case 2 -> {
                double damp = Stonework.damp(pal, 0, null, false, 99);
                Stonework.Use use = pal.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE;
                l.o.set(x, y, z, Stonework.block(pal, use, corner ? Form.FULL : Form.WALL, x, y, z, 0, damp, 0.6));
                if (corner) l.o.set(x, y + 1, z, Stonework.block(pal, use, Form.SLAB, x, y + 1, z, 1, damp, 0.6));
            }
            default -> l.o.set(x, y, z, corner ? pal.strippedLog() : pal.fence());
        }
    }

    private static void things(Layout l, Terrain t, SettlementPlan p, Spot s, int shift, int hw, int W, int D) {
        Palette pal = p.palette;
        long h = s.seed;
        Direction al = SettlementPlanner.positive(s.front.getClockWise());
        // the tree in the front corner, away from the barn
        Things.Tree k = Things.treeOf(pal, false, SettlementIndex.unit(SettlementIndex.mix(h, 3, 273)));
        int x = s.wx(3, 3) + shift, z = s.wz(3, 3);
        if (k != Things.Tree.NONE && !l.taken(x, z)) Things.tree(l, x, z, l.y(x, z), k, (h >>> 34 & 1) == 0 ? Things.Age.OLD : Things.Age.GROWN, Things.Use.YARD, h);
        // a trough by the barn's yard end, a cart with its shafts to the gate
        x = s.wx(2 + hw, 1) + shift;
        z = s.wz(2 + hw, 1);
        int x1 = x + al.getStepX(), z1 = z + al.getStepZ();
        if (!l.taken(x, z) && !l.taken(x1, z1) && l.at(x1, z1) == Layout.YARD && l.y(x, z) == l.y(x1, z1)) Things.trough(l, x, z, l.y(x, z), al, 2, pal);
        if ((h >>> 36 & 3) != 0) {
            x = s.wx(hw - 1, 5) + shift;
            z = s.wz(hw - 1, 5);
            boolean flat = true;
            for (int b = -2; b <= 2; b++) for (int a = -2; a <= 2; a++) flat &= !l.taken(x + a, z + b) && l.at(x + a, z + b) == Layout.YARD && l.y(x + a, z + b) == l.y(x, z);
            if (flat) Things.cart(l, x, z, l.y(x, z), s.front, pal, h, false);
        }
        // hay against the barn's back
        for (int a = 0; a < 3; a++) for (int e = 0; e < (a == 1 ? 2 : 1); e++) {
            x = s.wx(2 + hw + 5 + a, 13) + shift;
            z = s.wz(2 + hw + 5 + a, 13);
            if (l.at(x, z) == Layout.YARD && !l.taken(x, z)) l.o.set(x, l.y(x, z) + e, z, Things.s(Blocks.HAY_BLOCK));
        }
    }
}
