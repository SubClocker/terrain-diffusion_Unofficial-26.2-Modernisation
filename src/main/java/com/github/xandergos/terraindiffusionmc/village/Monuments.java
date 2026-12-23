package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;

import static com.github.xandergos.terraindiffusionmc.village.Things.b;
import static com.github.xandergos.terraindiffusionmc.village.Things.s;

/**
 * What stands in the middle of things on a square: wells, basins and their centre pieces, columns, statues, sundials. Each is
 * drawn round its middle column (cx, cz); y is the first block of air above the ground there.
 */
final class Monuments {
    private Monuments() {
    }

    /** What a square is known by, with the columns it needs on each side of its middle and from which stage on it is built. */
    enum Kind {
        NONE(0, 0), OPEN_WELL(1, 0), ROOFED_WELL(1, 1), GREAT_WELL(2, 3), SWEEP(3, 0), TROUGH(2, 0), CISTERN(2, 1), BIG_TREE(2, 0), BELL(1, 1),
        SUNDIAL(1, 3), COLUMN(1, 3), TALL_COLUMN(1, 4), OBELISK(1, 4), STATUE(1, 4), SHELTER(2, 3), FLOWERS(2, 3),
        BASIN(2, 3), LONG_BASIN(3, 3), GREAT_BASIN(3, 4), PAVILION(3, 3), POND(4, 0);

        final int half, stage;

        Kind(int half, int stage) {
            this.half = half;
            this.stage = stage;
        }

        boolean water() {
            return this == OPEN_WELL || this == ROOFED_WELL || this == GREAT_WELL || this == SWEEP || this == TROUGH || this == CISTERN || this == BASIN || this == LONG_BASIN || this == GREAT_BASIN || this == PAVILION || this == POND;
        }
    }

    /** Stone with a carved face. */
    static BlockState carved(Palette p) {
        return b(switch (p.dressedStem()) {
            case "stone_brick", "polished_andesite" -> "chiseled_stone_bricks";
            case "tuff_brick" -> "chiseled_tuff_bricks";
            case "deepslate_brick" -> "chiseled_deepslate";
            case "smooth_red_sandstone" -> "chiseled_red_sandstone";
            case "smooth_sandstone", "mud_brick" -> "chiseled_sandstone";
            default -> "chiseled_stone_bricks";
        });
    }

    private static BlockState stair(Palette p, Direction up) {
        return p.dressedStairs().setValue(StairBlock.FACING, up);
    }

    private static Direction inward(int dx, int dz) {
        return Math.abs(dx) >= Math.abs(dz) ? dx > 0 ? Direction.WEST : Direction.EAST : dz > 0 ? Direction.NORTH : Direction.SOUTH;
    }

    /** Steps round a foot: one row of stairs, {@code r} columns from the middle, slabs at its corners. */
    private static void step(Layout l, int cx, int cz, int y, int r, Palette p) {
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) {
                int m = Math.max(Math.abs(dx), Math.abs(dz));
                l.o.set(cx + dx, y - 1, cz + dz, p.dressed());
                Things.mark(l, cx + dx, cz + dz);
                if (m < r) l.o.set(cx + dx, y, cz + dz, p.dressed());
                else l.o.set(cx + dx, y, cz + dz, Math.abs(dx) == Math.abs(dz) ? p.dressedSlab() : stair(p, inward(dx, dz)));
            }
    }

    // ================================================================================================= wells

    /** A ring of stone round the shaft; over it a beam on two posts with bucket and chain, {@code roof}: boards over that. */
    static void openWell(Layout l, int cx, int cz, int y, Palette p, boolean along, boolean gear) {
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                boolean in = dx == 0 && dz == 0, corner = dx != 0 && dz != 0;
                l.o.set(cx + dx, y - 1, cz + dz, in ? s(Blocks.WATER) : p.rubble());
                l.o.set(cx + dx, y - 2, cz + dz, p.rubble());
                if (!in) l.o.set(cx + dx, y, cz + dz, corner ? p.rubbleSlab() : p.rubbleWall());
                Things.mark(l, cx + dx, cz + dz);
            }
        if (!gear) return;
        int ux = along ? 1 : 0, uz = 1 - ux;
        for (int e = -1; e <= 1; e += 2) for (int k = 1; k < 3; k++) l.o.set(cx + ux * e, y + k, cz + uz * e, p.fence());
        for (int e = -1; e <= 1; e++) l.o.set(cx + ux * e, y + 3, cz + uz * e, p.strippedLog().setValue(RotatedPillarBlock.AXIS, along ? Direction.Axis.X : Direction.Axis.Z));
        l.o.set(cx, y + 2, cz, b("iron_chain"));
        l.o.set(cx, y + 1, cz, b("iron_chain"));
    }

    /** Whether the ground within {@code r} blocks lies level, so that a pond stays in its hollow. */
    static boolean level(Layout l, int cx, int cz, int r) {
        int v = l.lv[l.t.near(cx, cz)];
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            if (!l.t.in(cx + dx, cz + dz)) return false;
            int i = l.t.i(cx + dx, cz + dz);
            if (l.kind[i] != Layout.SQUARE || l.lv[i] != v || l.stair[i] != 0) return false;
        }
        return (v & 1) == 0;
    }

    /** The pond of a green: two deep in the middle, a trodden and muddy bank, lilies and a few reeds. */
    static void pond(Layout l, int cx, int cz, int y, Palette p, boolean cold, long seed) {
        for (int dz = -4; dz <= 4; dz++)
            for (int dx = -4; dx <= 4; dx++) {
                int x = cx + dx, z = cz + dz;
                double d = Math.hypot(dx, dz * 1.15) - 1.5 * (Layout.noise(x, z, 4, seed) - 0.5), u = SettlementIndex.unit(SettlementIndex.mix(seed, dx, dz));
                if (d > 4.2 || Math.max(Math.abs(dx), Math.abs(dz)) == 4 && d > 3.4) continue;
                Things.mark(l, x, z);
                if (d > 3.2 || Math.max(Math.abs(dx), Math.abs(dz)) == 4) {
                    l.o.set(x, y - 1, z, s(u < 0.4 ? Blocks.MUD : u < 0.7 ? Blocks.CLAY : Blocks.GRASS_BLOCK));
                    if (u > 0.7 && u < 0.9 && d < 3.9 && !cold) {
                        int high = 1 + (int) (u * 97) % 3;
                        boolean by = false;
                        for (Direction e : Direction.Plane.HORIZONTAL) by |= water(x + e.getStepX() - cx, z + e.getStepZ() - cz, cx, cz, seed);
                        if (by) for (int k = 0; k < high; k++) l.o.set(x, y + k, z, s(Blocks.SUGAR_CANE));
                    }
                    continue;
                }
                boolean deep = d < 1.8;
                l.o.set(x, y - 1, z, s(Blocks.WATER));
                l.o.set(x, y - 2, z, deep ? s(Blocks.WATER) : s(Blocks.CLAY));
                if (deep) l.o.set(x, y - 3, z, s(Blocks.CLAY));
                if (u < 0.14) l.o.set(x, y, z, s(Blocks.LILY_PAD));
            }
    }

    private static boolean water(int dx, int dz, int cx, int cz, long seed) {
        return Math.max(Math.abs(dx), Math.abs(dz)) < 4 && Math.hypot(dx, dz * 1.15) - 1.5 * (Layout.noise(cx + dx, cz + dz, 4, seed) - 0.5) <= 3.2;
    }

    /** A covered cistern of the dry countries: a low dome over the water, an opening on each side with a step before it. */
    static void cistern(Layout l, int cx, int cz, int y, Palette p) {
        for (int dz = -2; dz <= 2; dz++)
            for (int dx = -2; dx <= 2; dx++) {
                int ax = Math.abs(dx), az = Math.abs(dz), m = Math.max(ax, az);
                int x = cx + dx, z = cz + dz;
                if (ax + az == 4) {   // off the corners stands a short pillar
                    l.o.set(x, y, z, p.dressedWall());
                    Things.mark(l, x, z);
                    continue;
                }
                l.o.set(x, y - 1, z, m < 2 ? s(Blocks.WATER) : p.dressed());
                l.o.set(x, y - 2, z, p.dressed());
                if (m == 2) {
                    boolean door = ax == 0 || az == 0;
                    l.o.set(x, y, z, door ? p.dressedSlab() : p.dressed());
                    if (!door) l.o.set(x, y + 1, z, p.dressed());
                    l.o.set(x, y + 2, z, stair(p, inward(dx, dz)));
                } else l.o.set(x, y + 3, z, m == 0 ? p.dressed() : ax + az == 2 ? p.dressedSlab() : stair(p, inward(dx, dz)));
                Things.mark(l, x, z);
            }
        l.o.set(cx, y + 4, cz, p.dressedSlab());
    }

    /** A long trough with a stone spout at one end, for beasts; along {@code al}, five long. */
    static void trough(Layout l, int cx, int cz, int y, Direction al, Palette p, boolean dry) {
        for (int k = -2; k <= 2; k++) {
            int x = cx + al.getStepX() * k, z = cz + al.getStepZ() * k;
            l.o.set(x, y - 1, z, p.dressed());
            if (k == -2) {
                l.o.set(x, y, z, p.dressed());
                l.o.set(x, y + 1, z, carved(p));
                l.o.set(x, y + 2, z, p.dressedSlab());
                l.o.set(x + al.getStepX(), y + 1, z + al.getStepZ(), s(Blocks.TRIPWIRE_HOOK).setValue(BlockStateProperties.HORIZONTAL_FACING, al));
            } else if (k < 2) l.o.set(x, y, z, dry ? s(Blocks.CAULDRON) : s(Blocks.WATER_CAULDRON).setValue(LayeredCauldronBlock.LEVEL, 3));
            else l.o.set(x, y, z, p.dressedSlab());
            Things.mark(l, x, z);
        }
    }

    // ================================================================================================= basins

    /**
     * A fountain: a basin and what stands in it.
     *
     * @param shape 0 eight-sided, 1 square, 2 round, 3 cut like a cross
     * @param r     columns from the middle to its rim
     * @param piece 0 column with a bowl, 1 obelisk, 2 statue, 3 two bowls, 4 lamp on a pillar, 5 urn with a plant, 6 four spouts
     * @param dry   no water: moss and leaves in it
     */
    static void basin(Layout l, int cx, int cz, int y, int shape, int r, int piece, Palette p, boolean dry, long seed) {
        BlockState rim = r > 2 && (seed & 1) == 0 ? p.dressed() : p.dressed();
        for (int dz = -r - 1; dz <= r + 1; dz++)
            for (int dx = -r - 1; dx <= r + 1; dx++) {
                int x = cx + dx, z = cz + dz;
                boolean in = inside(dx, dz, r, shape), edge = in && !(inside(dx + 1, dz, r, shape) && inside(dx - 1, dz, r, shape) && inside(dx, dz + 1, r, shape) && inside(dx, dz - 1, r, shape));
                if (in) {
                    l.o.set(x, y - 1, z, p.dressed());
                    boolean pond = !edge && (Math.abs(dx) + Math.abs(dz) > 0);
                    if (edge) l.o.set(x, y, z, rim);
                    else if (pond) l.o.set(x, y, z, dry ? moss(seed, dx, dz) : s(Blocks.WATER));
                    Things.mark(l, x, z);
                } else if (inside(dx, dz, r + 1, shape == 3 ? 1 : shape)) {   // a step of flags round it
                    if (l.walkable(x, z)) l.o.set(x, y - 1, z, p.dressed());
                }
            }
        piece(l, cx, cz, y, piece, r, p, seed);
    }

    private static BlockState moss(long seed, int dx, int dz) {
        double u = SettlementIndex.unit(SettlementIndex.mix(seed, dx, dz));
        return u < 0.4 ? s(Blocks.MOSS_CARPET) : u < 0.55 ? s(Blocks.LEAF_LITTER) : Overlay.AIR;
    }

    static boolean inside(int dx, int dz, int r, int shape) {
        int ax = Math.abs(dx), az = Math.abs(dz), m = Math.max(ax, az);
        return switch (shape) {
            case 0 -> m <= r && ax + az <= r + r / 2 + 1;
            case 1 -> m <= r;
            case 2 -> Math.hypot(ax, az) <= r + 0.3;
            default -> m <= r && Math.min(ax, az) <= r - 1 - (r > 2 ? 1 : 0);
        };
    }

    private static void piece(Layout l, int cx, int cz, int y, int piece, int r, Palette p, long seed) {
        l.o.set(cx, y, cz, p.dressed());
        BlockState slab = p.dressedSlab().setValue(SlabBlock.TYPE, SlabType.TOP);
        switch (piece) {
            case 1 -> {
                l.o.set(cx, y + 1, cz, carved(p));
                for (int k = 2; k < 3 + r; k++) l.o.set(cx, y + k, cz, k == 2 ? p.dressed() : p.dressedWall());
            }
            case 2 -> {
                l.o.set(cx, y + 1, cz, carved(p));
                figure(l, cx, cz, y + 2, p, seed);
            }
            case 3 -> {
                l.o.set(cx, y + 1, cz, p.dressedWall());
                l.o.set(cx, y + 2, cz, p.dressed());
                for (Direction d : Direction.Plane.HORIZONTAL) l.o.set(cx + d.getStepX(), y + 2, cz + d.getStepZ(), slab);
                l.o.set(cx, y + 3, cz, p.dressedWall());
                l.o.set(cx, y + 4, cz, p.dressedSlab());
            }
            case 4 -> {
                for (int k = 1; k < 3; k++) l.o.set(cx, y + k, cz, p.dressedWall());
                l.o.set(cx, y + 3, cz, s(Blocks.LANTERN));
            }
            case 5 -> {
                l.o.set(cx, y + 1, cz, p.dressedWall());
                l.o.set(cx, y + 2, cz, s(Blocks.DECORATED_POT));
            }
            case 6 -> {
                l.o.set(cx, y + 1, cz, p.dressed());
                l.o.set(cx, y + 2, cz, carved(p));
                l.o.set(cx, y + 3, cz, p.dressedSlab());
                for (Direction d : Direction.Plane.HORIZONTAL) l.o.set(cx + d.getStepX(), y + 1, cz + d.getStepZ(), s(Blocks.TRIPWIRE_HOOK).setValue(BlockStateProperties.HORIZONTAL_FACING, d));
            }
            default -> {
                l.o.set(cx, y + 1, cz, p.dressedWall());
                l.o.set(cx, y + 2, cz, p.dressed());
                for (Direction d : Direction.Plane.HORIZONTAL) l.o.set(cx + d.getStepX(), y + 2, cz + d.getStepZ(), slab);
                l.o.set(cx, y + 3, cz, r > 2 ? p.dressedWall() : p.dressedSlab());
                if (r > 2) l.o.set(cx, y + 4, cz, s(Blocks.LANTERN));
            }
        }
    }

    /** A long basin with a stele at one end, seven by three, along {@code al}. */
    static void longBasin(Layout l, int cx, int cz, int y, Direction al, Palette p, boolean dry, long seed) {
        Direction r = al.getClockWise();
        for (int k = -3; k <= 3; k++)
            for (int e = -1; e <= 1; e++) {
                int x = cx + al.getStepX() * k + r.getStepX() * e, z = cz + al.getStepZ() * k + r.getStepZ() * e;
                l.o.set(x, y - 1, z, p.dressed());
                Things.mark(l, x, z);
                if (k == -3) {
                    for (int v = 0; v < (e == 0 ? 3 : 2); v++) l.o.set(x, y + v, z, e == 0 && v == 1 ? carved(p) : p.dressed());
                    l.o.set(x, y + (e == 0 ? 3 : 2), z, e == 0 ? p.dressedSlab() : stair(p, e < 0 ? r : r.getOpposite()));
                } else if (k == 3 || e != 0) l.o.set(x, y, z, p.dressed());
                else l.o.set(x, y, z, dry ? moss(seed, k, e) : s(Blocks.WATER));
            }
        l.o.set(cx - al.getStepX() * 2, y + 1, cz - al.getStepZ() * 2, s(Blocks.TRIPWIRE_HOOK).setValue(BlockStateProperties.HORIZONTAL_FACING, al));
    }

    // ================================================================================================= stones of memory

    /** A robed figure, a horse, a lion or an anchor, two or three blocks high. */
    static void figure(Layout l, int x, int z, int y, Palette p, long seed) {
        Direction f = Direction.from2DDataValue((int) (seed >>> 9 & 3));
        switch ((int) (seed >>> 5 & 3)) {
            case 0 -> {
                l.o.set(x, y, z, p.dressedWall());
                l.o.set(x, y + 1, z, p.dressed());
                l.o.set(x, y + 2, z, p.dressedWall());
            }
            case 1 -> {   // a rider's horse, one foreleg up
                l.o.set(x, y, z, p.dressedWall());
                l.o.set(x, y + 1, z, p.dressed());
                l.o.set(x - f.getStepX(), y + 1, z - f.getStepZ(), p.dressedSlab().setValue(SlabBlock.TYPE, SlabType.TOP));
                l.o.set(x + f.getStepX(), y + 1, z + f.getStepZ(), p.dressedSlab().setValue(SlabBlock.TYPE, SlabType.TOP));
                l.o.set(x, y + 2, z, p.dressedStairs().setValue(StairBlock.FACING, f));
            }
            case 2 -> {   // a lion sitting
                l.o.set(x, y, z, p.dressedStairs().setValue(StairBlock.FACING, f));
                l.o.set(x, y + 1, z, p.dressedStairs().setValue(StairBlock.FACING, f));
            }
            default -> {
                l.o.set(x, y, z, carved(p));
                l.o.set(x, y + 1, z, p.dressedWall());
                l.o.set(x, y + 2, z, p.dressedSlab());
            }
        }
    }

    static void statue(Layout l, int cx, int cz, int y, Palette p, long seed) {
        step(l, cx, cz, y, 1, p);
        l.o.set(cx, y + 1, cz, carved(p));
        figure(l, cx, cz, y + 2, p, seed);
    }

    static void obelisk(Layout l, int cx, int cz, int y, Palette p, int high) {
        step(l, cx, cz, y, 1, p);
        for (int k = 1; k < high; k++) l.o.set(cx, y + k, cz, k == 1 ? carved(p) : k < high - 2 ? p.dressed() : p.dressedWall());
    }

    /** A dial of stone: a round table with a rod whose shadow shows the hour. */
    static void sundial(Layout l, int cx, int cz, int y, Palette p, Direction north) {
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                l.o.set(cx + dx, y - 1, cz + dz, p.dressed());
                if (dx != 0 || dz != 0) l.o.set(cx + dx, y, cz + dz, dx != 0 && dz != 0 ? p.dressedSlab() : stair(p, inward(dx, dz)));
                Things.mark(l, cx + dx, cz + dz);
            }
        l.o.set(cx, y, cz, p.dressed());
        l.o.set(cx, y + 1, cz, b("lightning_rod"));
    }

    /** A roof on four posts over a stone table: the first dealers sat here before there was a market hall. */
    static void shelter(Layout l, int cx, int cz, int y, Palette p, boolean stone) {
        for (int dz = -2; dz <= 2; dz++)
            for (int dx = -2; dx <= 2; dx++) {
                int ax = Math.abs(dx), az = Math.abs(dz), x = cx + dx, z = cz + dz;
                boolean post = ax == 1 && az == 1;
                if (Math.max(ax, az) < 2) {
                    l.o.set(x, y - 1, z, p.dressed());
                    Things.mark(l, x, z);
                    if (post) for (int k = 0; k < 3; k++) l.o.set(x, y + k, z, stone ? p.dressedWall() : k == 0 ? p.dressed() : p.strippedLog());
                    l.o.set(x, y + 3, z, ax + az == 0 ? p.roofPlanks() : p.roofPlanks());
                    l.o.set(x, y + 4, z, ax + az == 0 ? p.roofPlanks() : p.roofStairs().setValue(StairBlock.FACING, inward(dx, dz)));
                } else if (ax + az < 4) l.o.set(x, y + 3, z, p.roofStairs().setValue(StairBlock.FACING, inward(dx, dz)));
                else l.o.set(x, y + 3, z, p.roofSlab());
            }
        l.o.set(cx, y, cz, p.dressedSlab());
        l.o.set(cx, y + 2, cz, s(Blocks.LANTERN).setValue(LanternBlock.HANGING, true));
        l.o.set(cx, y + 5, cz, p.roofSlab());
    }

    /** A round or square bed of bushes and flowers in a low curb, an urn or a small tree in its midst. */
    static void flowers(Layout l, int cx, int cz, int y, Palette p, float mean, int r, long seed) {
        BlockState two = Things.flower(seed >>> 7);
        Greens.Bush one = Greens.pick(p, mean, seed);
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) {
                if (!inside(dx, dz, r, (int) (seed >>> 3 & 1) * 2)) continue;
                boolean edge = !inside(dx + 1, dz, r, (int) (seed >>> 3 & 1) * 2) || !inside(dx - 1, dz, r, (int) (seed >>> 3 & 1) * 2) || !inside(dx, dz + 1, r, (int) (seed >>> 3 & 1) * 2) || !inside(dx, dz - 1, r, (int) (seed >>> 3 & 1) * 2);
                int x = cx + dx, z = cz + dz;
                Things.mark(l, x, z);
                if (edge) {
                    l.o.set(x, y - 1, z, p.dressed());
                    l.o.set(x, y, z, p.dressedSlab());
                    continue;
                }
                l.o.set(x, y - 1, z, s(Blocks.GRASS_BLOCK));
                if (dx != 0 || dz != 0) if ((dx + dz & 1) == 0) Greens.bush(l, x, z, y, one, p);
                else l.o.set(x, y, z, two);
            }
        if ((seed >>> 11 & 1) == 0) {
            l.o.set(cx, y - 1, cz, p.dressed());
            l.o.set(cx, y, cz, p.dressedWall());
            l.o.set(cx, y + 1, cz, s(Blocks.DECORATED_POT));
        } else {
            l.o.set(cx, y - 1, cz, s(Blocks.ROOTED_DIRT));
            l.o.set(cx, y, cz, p.fence());
            for (int k = 1; k < 3; k++) l.o.set(cx, y + k, cz, Things.leaves("azalea_leaves"));
        }
    }
}
