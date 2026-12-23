package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;

import static com.github.xandergos.terraindiffusionmc.village.Things.b;
import static com.github.xandergos.terraindiffusionmc.village.Things.s;

/** Goods and small useful things that stand on squares, quays and before houses. */
final class Wares {
    private Wares() {
    }

    private static final String[] CLOTH = {"red", "white", "blue", "yellow", "green", "orange", "light_blue", "white"};

    static BlockState log(Palette p, Direction.Axis a) {
        return p.strippedLog().setValue(RotatedPillarBlock.AXIS, a);
    }

    static BlockState barrel(Direction f) {
        return s(Blocks.BARREL).setValue(BarrelBlock.FACING, f);
    }

    static BlockState board(Palette p, Direction f, boolean open, Half half) {
        return p.trapdoor().setValue(TrapDoorBlock.FACING, f).setValue(TrapDoorBlock.OPEN, open).setValue(TrapDoorBlock.HALF, half);
    }

    /** A heap of one sort of goods for sale on a rectangle. */
    static void lot(Layout l, int x0, int z0, int y, int w, int h, PlazaLook.Use what, Palette p, long seed) {
        boolean ax = w >= h;
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                int a = ax ? x : z, c = ax ? z : x, bx = x0 + x, bz = z0 + z;
                double u = SettlementIndex.unit(SettlementIndex.mix(seed, x, z));
                switch (what) {
                    case POTS -> {
                        if (u < 0.75) l.o.set(bx, y, bz, s(Blocks.DECORATED_POT).setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.from2DDataValue((int) (u * 40) & 3)));
                    }
                    case TIMBER -> {
                        l.o.set(bx, y, bz, log(p, ax ? Direction.Axis.X : Direction.Axis.Z));
                        if (c == 0 || h * w > 6) l.o.set(bx, y + 1, bz, a == 0 && (seed & 1) == 0 ? p.woodSlab() : log(p, ax ? Direction.Axis.X : Direction.Axis.Z));
                    }
                    case HAY -> {
                        l.o.set(bx, y, bz, s(Blocks.HAY_BLOCK).setValue(RotatedPillarBlock.AXIS, u < 0.5 ? Direction.Axis.X : Direction.Axis.Z));
                        if (a == 1 && c == 0) l.o.set(bx, y + 1, bz, s(Blocks.HAY_BLOCK).setValue(RotatedPillarBlock.AXIS, ax ? Direction.Axis.Z : Direction.Axis.X));
                    }
                    case CLOTH -> {
                        boolean post = a == 0 || a == (ax ? w : h) - 1;
                        l.o.set(bx, y, bz, post ? p.fence() : p.fence());
                        l.o.set(bx, y + 1, bz, p.fence());
                        if (!post || (seed & 2) == 0) l.o.set(bx, y + 2, bz, b(CLOTH[(int) ((seed >>> 4) + a & 7)] + "_carpet"));
                    }
                    default -> {
                    }
                }
                Things.mark(l, bx, bz);
            }
        if (what == PlazaLook.Use.WAGONS) Things.cart(l, x0 + w / 2, z0 + h / 2, y, ax ? (seed & 1) == 0 ? Direction.EAST : Direction.WEST : (seed & 1) == 0 ? Direction.SOUTH : Direction.NORTH, p, seed, false);
    }

    /** A tavern's table with two seats, in good places under a cloth on a pole. Three by three. */
    static void table(Layout l, int x, int z, int y, Direction al, Palette p, boolean cloth, long seed) {
        l.o.set(x, y, z, p.fence());
        if (cloth && (seed & 3) != 0) {
            for (int k = 1; k < 3; k++) l.o.set(x, y + k, z, p.fence());
            String c = CLOTH[(int) (seed >>> 5 & 7)];
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) l.o.set(x + dx, y + 3, z + dz, dx == 0 && dz == 0 ? b(c + "_wool") : b((Math.abs(dx) + Math.abs(dz) == 2 ? "white" : c) + "_carpet"));
            // carpets lie on boards
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) if (dx != 0 || dz != 0) {
                l.o.set(x + dx, y + 3, z + dz, board(p, Direction.NORTH, false, Half.BOTTOM));
                l.o.set(x + dx, y + 4, z + dz, Overlay.AIR);
            }
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) l.o.set(x + dx, y + 3, z + dz, b((dx + dz & 1) == 0 ? c + "_wool" : "white_wool"));
        } else l.o.set(x, y + 1, z, b("oak_pressure_plate"));
        for (int e = -1; e <= 1; e += 2) l.o.set(x + al.getStepX() * e, y, z + al.getStepZ() * e, p.woodStairs().setValue(StairBlock.FACING, e > 0 ? al : al.getOpposite()));
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) if (dx == 0 && dz == 0 || (dx != 0) == (al.getStepX() != 0) && (dz != 0) == (al.getStepZ() != 0)) Things.mark(l, x + dx, z + dz);
    }

    /** A lane of sand and grit between boards, where the old men play at bowls. */
    static void bowls(Layout l, int x0, int z0, int y, int w, int h, Palette p, long seed) {
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                double u = SettlementIndex.unit(SettlementIndex.mix(seed, x, z));
                l.o.set(x0 + x, y - 1, z0 + z, s(Blocks.SMOOTH_SANDSTONE));
                if (u < 0.12) l.o.set(x0 + x, y, z0 + z, b((seed & 1) == 0 ? "stone_button" : "polished_blackstone_button").setValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR));
                l.take(x0 + x, z0 + z);
            }
    }

    /** A pen of hurdles with a gate, straw on the ground and sometimes a trough. */
    static void pen(Layout l, int x0, int z0, int y, int w, int h, Palette p, long seed) {
        int gate = (int) (seed >>> 3 & 3), at = 1 + (int) ((seed >>> 6 & 7) % (((gate & 1) == 0 ? w : h) - 2));
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                boolean edge = x == 0 || z == 0 || x == w - 1 || z == h - 1;
                boolean g = gate == 0 && z == 0 && x == at || gate == 2 && z == h - 1 && x == at || gate == 1 && x == 0 && z == at || gate == 3 && x == w - 1 && z == at;
                double u = SettlementIndex.unit(SettlementIndex.mix(seed, x, z));
                if (g) l.o.set(x0 + x, y, z0 + z, p.fenceGate().setValue(FenceGateBlock.FACING, (gate & 1) == 0 ? Direction.SOUTH : Direction.EAST));
                else if (edge) l.o.set(x0 + x, y, z0 + z, p.fence());
                else {
                    l.o.set(x0 + x, y - 1, z0 + z, s(u < 0.5 ? Blocks.COARSE_DIRT : u < 0.7 ? Blocks.PODZOL : Blocks.DIRT));
                    if (x == 1 && z == 1 && (seed & 1) == 0) l.o.set(x0 + x, y, z0 + z, s(Blocks.WATER_CAULDRON).setValue(net.minecraft.world.level.block.LayeredCauldronBlock.LEVEL, 2));
                    else if (x == w - 2 && z == h - 2) l.o.set(x0 + x, y, z0 + z, s(Blocks.HAY_BLOCK));
                }
                Things.mark(l, x0 + x, z0 + z);
            }
    }

    /** An iron grating level with the paving, a shaft under it. */
    static void grating(Layout l, int x, int z, int y) {
        l.o.set(x, y - 2, z, s(Blocks.COBBLESTONE));
        l.o.set(x, y - 1, z, b("waxed_weathered_copper_grate"));
    }

    // ================================================================================================ at the water

    /** What is landed and shipped. */
    enum Goods { BARRELS, CRATES, TIMBER, POTS, BALES, STONES, HAY }

    /** A stack of one sort of goods on a rectangle, higher at the back; {@code sea}: the side towards the water, where it is lowest. */
    static void stack(Layout l, int x0, int z0, int y, int w, int h, Direction sea, Goods what, Palette p, long seed) {
        boolean ax = sea.getAxis() == Direction.Axis.Z;   // it lies along x
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                int a = ax ? x : z, len = ax ? w : h, deep = ax ? h : w, c = ax ? z : x;
                if (sea.getAxisDirection() == Direction.AxisDirection.POSITIVE) c = deep - 1 - c;
                int bx = x0 + x, bz = z0 + z;   // c counts from the water
                double u = SettlementIndex.unit(SettlementIndex.mix(seed, a, c));
                boolean two = c == deep - 1 && (a > 0 || (seed & 1) == 0) && (a < len - 1 || (seed & 2) == 0) && u < 0.8;
                Direction.Axis al = ax ? Direction.Axis.X : Direction.Axis.Z;
                Things.mark(l, bx, bz);
                switch (what) {
                    case BARRELS -> {
                        l.o.set(bx, y, bz, barrel(u < 0.7 ? Direction.UP : sea));
                        if (two) l.o.set(bx, y + 1, bz, barrel(u < 0.4 ? sea : Direction.UP));
                    }
                    case CRATES -> {
                        l.o.set(bx, y, bz, u < 0.6 ? p.planks() : b("spruce_planks"));
                        if (two) l.o.set(bx, y + 1, bz, u < 0.3 ? b("spruce_planks") : board(p, sea, false, Half.BOTTOM));
                        else if (u > 0.5) l.o.set(bx, y + 1, bz, board(p, sea, false, Half.BOTTOM));
                    }
                    case TIMBER -> {
                        l.o.set(bx, y, bz, log(p, al));
                        if (c == deep - 1 && len > 2 && a > 0) l.o.set(bx, y + 1, bz, (seed & 4) == 0 ? log(p, al) : p.woodSlab());
                    }
                    case POTS -> {
                        if (u < 0.84) l.o.set(bx, y, bz, s(Blocks.DECORATED_POT).setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.from2DDataValue((int) (u * 40) & 3)));
                        else l.o.set(bx, y, bz, barrel(Direction.UP));
                    }
                    case BALES -> {
                        l.o.set(bx, y, bz, b(u < 0.5 ? "white_wool" : u < 0.75 ? "light_gray_wool" : "brown_wool"));
                        if (two) l.o.set(bx, y + 1, bz, b(u < 0.4 ? "brown_carpet" : "white_wool"));
                    }
                    case STONES -> {
                        l.o.set(bx, y, bz, u < 0.75 ? p.dressed() : p.dressedSlab());
                        if (two && u < 0.5) l.o.set(bx, y + 1, bz, p.dressedSlab());
                    }
                    case HAY -> {
                        l.o.set(bx, y, bz, s(Blocks.HAY_BLOCK).setValue(RotatedPillarBlock.AXIS, u < 0.5 ? Direction.Axis.X : Direction.Axis.Z));
                        if (two) l.o.set(bx, y + 1, bz, s(Blocks.HAY_BLOCK).setValue(RotatedPillarBlock.AXIS, al));
                    }
                }
            }
    }

    /**
     * Customs booth, 3 by 3 with (x0, z0) its lowest corner: posts, a back and two sides of boards, a counter open towards
     * {@code f}, a hipped roof with a lantern under it, ledgers and a chest behind.
     */
    static void booth(Layout l, int x0, int z0, int y, Direction f, Palette p, long seed) {
        int cx = x0 + 1, cz = z0 + 1;
        Direction r = f.getClockWise();
        for (int k = -1; k <= 1; k++)
            for (int a = -1; a <= 1; a++) {
                int x = cx + f.getStepX() * k + r.getStepX() * a, z = cz + f.getStepZ() * k + r.getStepZ() * a;
                Things.mark(l, x, z);
                l.o.set(x, y - 1, z, p.dressed());
                if (a != 0 && k != 0) for (int v = 0; v < 3; v++) l.o.set(x, y + v, z, v == 0 ? p.dressed() : p.strippedLog());
                else if (k == 1) {   // the counter
                    l.o.set(x, y, z, p.planks());
                    l.o.set(x, y + 1, z, board(p, f, false, Half.BOTTOM));
                } else if (k == -1 || a != 0) for (int v = 0; v < 3; v++) l.o.set(x, y + v, z, v == 1 && a != 0 ? p.fence() : p.planks());
                else l.o.set(x, y, z, (seed & 1) == 0 ? s(Blocks.CHEST).setValue(net.minecraft.world.level.block.ChestBlock.FACING, f) : barrel(Direction.UP));
            }
        for (int dz = -2; dz <= 2; dz++)
            for (int dx = -2; dx <= 2; dx++) {
                int m = Math.max(Math.abs(dx), Math.abs(dz));
                Direction in = Math.abs(dx) >= Math.abs(dz) ? dx > 0 ? Direction.WEST : Direction.EAST : dz > 0 ? Direction.NORTH : Direction.SOUTH;
                if (m == 2) l.o.set(cx + dx, y + 3, cz + dz, p.roofStairs().setValue(StairBlock.FACING, in));
                else if (m == 1) {
                    l.o.set(cx + dx, y + 3, cz + dz, p.planks());
                    l.o.set(cx + dx, y + 4, cz + dz, p.roofStairs().setValue(StairBlock.FACING, in));
                }
            }
        l.o.set(cx, y + 3, cz, p.planks());
        l.o.set(cx, y + 2, cz, s(Blocks.LANTERN).setValue(net.minecraft.world.level.block.LanternBlock.HANGING, true));
        l.o.set(cx, y + 4, cz, p.roofPlanks());
        l.o.set(cx, y + 5, cz, p.roofSlab());
    }

    /**
     * A crane: a mast on a stone foot, a jib out over the water with a load on its chain, a winch beside the mast. The foot and
     * the winch stand in one row along the quay, at (x, z) and one further along {@code al}.
     */
    static void crane(Layout l, int x, int z, int y, Direction sea, Direction al, Palette p, int out, boolean loaded) {
        l.o.set(x, y - 1, z, p.dressed());
        l.o.set(x, y, z, p.dressed());
        for (int k = 1; k < 6; k++) l.o.set(x, y + k, z, p.strippedLog());
        for (int k = -2; k <= out; k++) l.o.set(x + sea.getStepX() * k, y + 6, z + sea.getStepZ() * k, log(p, sea.getAxis()));
        l.o.set(x + sea.getStepX(), y + 5, z + sea.getStepZ(), p.woodStairs().setValue(StairBlock.FACING, sea.getOpposite()).setValue(StairBlock.HALF, Half.TOP));
        l.o.set(x - sea.getStepX() * 2, y + 5, z - sea.getStepZ() * 2, p.dressed());   // the counterweight
        l.o.set(x, y + 7, z, p.woodSlab());
        int hx = x + sea.getStepX() * out, hz = z + sea.getStepZ() * out;
        for (int k = 5; k > 1; k--) l.o.set(hx, y + k, hz, s(Blocks.IRON_CHAIN));
        l.o.set(hx, y + 1, hz, loaded ? barrel(sea) : s(Blocks.IRON_CHAIN));
        int wx = x + al.getStepX(), wz = z + al.getStepZ();
        l.o.set(wx, y, wz, p.dressedWall());
        l.o.set(wx, y + 1, wz, log(p, al.getAxis()));
        l.o.set(wx + al.getStepX(), y + 1, wz + al.getStepZ(), board(p, al, true, Half.BOTTOM));
        l.o.set(wx, y + 2, wz, s(Blocks.IRON_CHAIN));
        for (int k = 3; k < 6; k++) l.o.set(wx, y + k, wz, s(Blocks.IRON_CHAIN));
        l.o.set(wx, y + 6, wz, log(p, al.getAxis()));
        Things.mark(l, x, z);
        Things.mark(l, wx, wz);
    }

    /** The town's scales: a beam on a post, two pans on chains. Three columns along {@code al}, (x, z) in the middle. */
    static void scales(Layout l, int x, int z, int y, Direction al, Palette p) {
        l.o.set(x, y, z, p.dressedWall());
        for (int k = 1; k < 3; k++) l.o.set(x, y + k, z, p.fence());
        l.o.set(x, y + 3, z, log(p, al.getAxis()));
        for (int e = -1; e <= 1; e += 2) {
            int bx = x + al.getStepX() * e, bz = z + al.getStepZ() * e;
            l.o.set(bx, y + 3, bz, log(p, al.getAxis()));
            l.o.set(bx, y + 2, bz, s(Blocks.IRON_CHAIN));
            l.o.set(bx, y + 1, bz, s(Blocks.IRON_CHAIN));
            l.o.set(bx, y, bz, e < 0 ? board(p, al, false, Half.TOP) : p.dressedSlab());
            Things.mark(l, bx, bz);
        }
        Things.mark(l, x, z);
    }

    /**
     * What lies about where boats come in, one or two columns along {@code al} from (x, z): a heap of nets, weed drying
     * for the fields, tubs, barrels, boards, firewood.
     */
    static void odd(Layout l, int x, int z, int y, Direction al, int len, boolean sea, int stage, Palette p, long seed) {
        double u = SettlementIndex.unit(SettlementIndex.mix(seed, x, z));
        if (!sea) u = 0.5 + 0.5 * u;
        else if (stage > 2) u = 0.25 + 0.75 * u;
        boolean high = (seed >>> 9 & 1) == 0;
        for (int k = 0; k < len; k++) {
            int cx = x + al.getStepX() * k, cz = z + al.getStepZ() * k;
            boolean top = high == (k == 0);
            if (u < 0.2) {
                l.o.set(cx, y, cz, top ? b("brown_wool") : b("brown_carpet"));   // a heap of nets
            } else if (u < 0.34) {
                l.o.set(cx, y, cz, s(Blocks.DRIED_KELP_BLOCK));
            } else if (u < 0.66) {
                l.o.set(cx, y, cz, top ? s(Blocks.COMPOSTER) : barrel(Direction.UP));   // a tub and a barrel
            } else if (u < 0.8) {
                l.o.set(cx, y, cz, p.woodSlab().setValue(net.minecraft.world.level.block.SlabBlock.TYPE, net.minecraft.world.level.block.state.properties.SlabType.DOUBLE));
                if (len > 1) l.o.set(cx, y + 1, cz, p.woodSlab());
            } else if (u < 0.9 && p.wooded()) {
                l.o.set(cx, y, cz, log(p, al.getAxis()));
                if (top && len > 1) l.o.set(cx, y + 1, cz, log(p, al.getAxis()));
            } else {
                l.o.set(cx, y, cz, barrel(top ? Direction.UP : al));
                if (top && len > 1) l.o.set(cx, y + 1, cz, barrel(Direction.UP));
            }
            Things.mark(l, cx, cz);
        }
    }

    /** Fish drying: a beam on two posts, the split fish hanging in the wind. */
    static void rack(Layout l, int x, int z, int y, Direction al, int len, Palette p, long seed) {
        for (int k = 0; k < len; k++) {
            int bx = x + al.getStepX() * k, bz = z + al.getStepZ() * k;
            boolean post = k == 0 || k == len - 1;
            l.o.set(bx, y + 2, bz, log(p, al.getAxis()));
            if (post) for (int v = 0; v < 2; v++) l.o.set(bx, y + v, bz, p.fence());
            else if (SettlementIndex.unit(SettlementIndex.mix(seed, k, 1)) < 0.85) l.o.set(bx, y + 1, bz, s(Blocks.PALE_HANGING_MOSS));
            Things.mark(l, bx, bz);
        }
    }

    /** A table for cleaning fish or folding linen: boards on two trestles, a tub under it or beside it. */
    static void trestle(Layout l, int x, int z, int y, Direction al, Palette p, boolean fish) {
        for (int k = 0; k < 2; k++) {
            l.o.set(x + al.getStepX() * k, y, z + al.getStepZ() * k, p.woodSlab().setValue(SlabBlock.TYPE, SlabType.TOP));
            Things.mark(l, x + al.getStepX() * k, z + al.getStepZ() * k);
        }
        l.o.set(x, y + 1, z, fish ? b("brown_carpet") : b("white_carpet"));
        int bx = x + al.getStepX() * 2, bz = z + al.getStepZ() * 2;
        l.o.set(bx, y, bz, fish ? barrel(Direction.UP) : s(Blocks.WATER_CAULDRON).setValue(net.minecraft.world.level.block.LayeredCauldronBlock.LEVEL, 3));
        Things.mark(l, bx, bz);
    }

    /** A boat drawn up on land with the props under its sides. */
    static void ashore(Layout l, int x, int z, int y, Direction f, Palette p, long seed) {
        Things.boat(l, x, z, y, f, p, seed | 4);
        for (int k = -2; k <= 2; k++) for (int e = -1; e <= 1; e++) l.take(x + f.getStepX() * k + f.getClockWise().getStepX() * e, z + f.getStepZ() * k + f.getClockWise().getStepZ() * e);
    }
}
