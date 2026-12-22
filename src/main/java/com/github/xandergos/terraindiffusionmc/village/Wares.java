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
                        else if (u < 0.9) l.o.set(bx, y, bz, s(Blocks.FLOWER_POT));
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

    /** A low box of boards with flowers or herbs, one deep, against a wall. */
    static void box(Layout l, int x, int z, int y, Direction al, int len, Palette p, long seed) {
        for (int k = 0; k < len; k++) {
            int bx = x + al.getStepX() * k, bz = z + al.getStepZ() * k;
            long h = SettlementIndex.mix(seed, k, 3);
            l.o.set(bx, y, bz, s((h & 7) == 0 ? Blocks.POTTED_FERN : (seed & 1) == 0 ? Blocks.FLOWERING_AZALEA : Blocks.AZALEA));
            l.o.set(bx, y - 1, bz, s(Blocks.ROOTED_DIRT));
            Things.mark(l, bx, bz);
        }
    }

    /** An iron grating level with the paving, a shaft under it. */
    static void grating(Layout l, int x, int z, int y) {
        l.o.set(x, y - 2, z, s(Blocks.COBBLESTONE));
        l.o.set(x, y - 1, z, s(Blocks.IRON_TRAPDOOR).setValue(TrapDoorBlock.HALF, Half.TOP).setValue(TrapDoorBlock.OPEN, false));
    }
}
