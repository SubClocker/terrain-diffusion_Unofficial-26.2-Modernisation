package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarvedPumpkinBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;

/**
 * What people put into squares, streets and yards: trees in tubs, fountains with a roof, sweep wells, washing, beehives,
 * wood stacks, swings. Every piece marks its columns as taken and keeps to them; where it may stand is decided in
 * {@link PlanFurniture}.
 */
final class Decor {
    private Decor() {
    }

    private static BlockState s(Block b) {
        return b.defaultBlockState();
    }

    private static BlockState b(String name) {
        return Palette.b(name);
    }

    private static void mark(Layout l, int x, int z) {
        if (l.t.in(x, z) && l.kind[l.t.i(x, z)] == Layout.NONE) {
            l.kind[l.t.i(x, z)] = Layout.THING;
            l.lv[l.t.i(x, z)] = (short) (2 * l.t.g[l.t.i(x, z)]);
        }
        l.take(x, z);
    }

    private static BlockState leaf(String name) {
        BlockState q = b(name);
        return q.hasProperty(LeavesBlock.PERSISTENT) ? q.setValue(LeavesBlock.PERSISTENT, true) : q;
    }

    private static BlockState chain(Direction.Axis a) {
        return b("iron_chain").setValue(RotatedPillarBlock.AXIS, a);
    }

    // ================================================================================================= trees in tubs

    /** Whether trees can stand in tubs all the year: not where the soil in them would freeze through for months. */
    static boolean tubs(Palette p, float mean) {
        return mean > 4 && p.tradition() != Tradition.STEPPE;
    }

    /**
     * A small clipped tree in a tub of boards with real soil: bay, olive or cypress in the south, box and little firs
     * further north. {@code h} picks one, the same for both of a pair.
     */
    static void tub(Layout l, int x, int z, int y, Palette p, float mean, long h) {
        l.o.set(x, y, z, s(Blocks.ROOTED_DIRT));
        for (Direction d : Direction.Plane.HORIZONTAL) {
            // boards only where nobody walks into them: open against the soil they take no room
            int fx = x + d.getStepX(), fz = z + d.getStepZ();
            if (l.t.in(fx, fz) && !l.taken[l.t.i(fx, fz)] && l.walkable(fx, fz) && l.y(fx, fz) == y) l.o.soft(fx, y, fz, p.trapdoor().setValue(TrapDoorBlock.FACING, d).setValue(TrapDoorBlock.OPEN, true).setValue(TrapDoorBlock.HALF, Half.BOTTOM));
        }
        int k = (int) Math.floorMod(h >>> 7, 4L);
        if (mean > 11) switch (k) {
            case 0 -> {   // cypress
                for (int q = 1; q < 5; q++) l.o.set(x, y + q, z, leaf("spruce_leaves"));
            }
            case 1 -> ball(l, x, y, z, b("oak_fence"), leaf("azalea_leaves"), 2);      // bay
            case 2 -> ball(l, x, y, z, b("oak_fence"), leaf("oak_leaves"), 2);         // olive
            default -> ball(l, x, y, z, b("jungle_fence"), leaf((h & 1) == 0 ? "flowering_azalea_leaves" : "azalea_leaves"), 1);   // orange
        }
        else if (k < 2) ball(l, x, y, z, null, leaf("azalea_leaves"), 2);               // box
        else for (int q = 1; q < 4; q++) l.o.set(x, y + q, z, leaf("spruce_leaves"));  // fir
        mark(l, x, z);
    }

    private static void ball(Layout l, int x, int y, int z, BlockState stem, BlockState leaf, int n) {
        int q = y + 1;
        if (stem != null) l.o.set(x, q++, z, stem);
        for (int k = 0; k < n; k++) l.o.set(x, q++, z, leaf);
    }

    // ================================================================================================= water

    /** Fountain under a roof on six posts, 5 x 5, with seats between the posts; open towards {@code f}. */
    static void pavilion(Layout l, int cx, int cz, int y, Direction f, Palette p) {
        for (int dz = -2; dz <= 2; dz++)
            for (int dx = -2; dx <= 2; dx++) {
                int x = cx + dx, z = cz + dz, m = Math.max(Math.abs(dx), Math.abs(dz));
                boolean corner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
                l.o.set(x, y - 1, z, p.dressed());
                if (m == 1) l.o.set(x, y, z, p.dressed());
                else if (m == 0) l.o.set(x, y, z, s(Blocks.WATER));
                else if (corner) for (int k = 0; k < 3; k++) l.o.set(x, y + k, z, k == 0 ? p.dressed() : p.strippedLog());
                else {
                    Direction out = Math.abs(dx) == 2 ? dx > 0 ? Direction.EAST : Direction.WEST : dz > 0 ? Direction.SOUTH : Direction.NORTH;
                    // seats at the back and the sides, each with a gap to walk round
                    if (out != f && (Math.abs(dx) == 2 ? dz : dx) != 0) l.o.set(x, y, z, p.woodStairs().setValue(StairBlock.FACING, out));
                }
                if (m == 2) l.o.set(x, y + 3, z, corner ? p.strippedLog() : p.strippedLog().setValue(RotatedPillarBlock.AXIS, Math.abs(dx) == 2 ? Direction.Axis.Z : Direction.Axis.X));
                mark(l, x, z);
            }
        // the spout: a pillar in the basin
        l.o.set(cx, y + 1, cz, s(Blocks.AIR));
        for (int r = 3; r >= 0; r--)
            for (int dz = -r; dz <= r; dz++)
                for (int dx = -r; dx <= r; dx++) {
                    int m = Math.max(Math.abs(dx), Math.abs(dz)), h = y + 6 - r;
                    if (m != r) continue;
                    if (r == 0) l.o.set(cx, h + 1, cz, p.roofSlab());
                    else l.o.set(cx + dx, h, cz + dz, p.roofStairs().setValue(StairBlock.FACING, Math.abs(dx) >= Math.abs(dz) ? dx > 0 ? Direction.WEST : Direction.EAST : dz > 0 ? Direction.NORTH : Direction.SOUTH));
                }
        l.o.set(cx, y + 6, cz, p.roofPlanks());
        l.o.set(cx, y + 5, cz, s(Blocks.LANTERN).setValue(LanternBlock.HANGING, true));
    }

    /** Sweep well of the plains: a ring of stones, and a forked post with a long beam that lifts the bucket. Along {@code f}, 7 long. */
    static void sweep(Layout l, int x, int z, int y, Direction f, Palette p) {
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                boolean in = dx == 0 && dz == 0;
                l.o.set(x + dx, y - 1, z + dz, in ? s(Blocks.WATER) : p.dressed());
                l.o.set(x + dx, y - 2, z + dz, p.dressed());
                if (!in) l.o.set(x + dx, y, z + dz, p.dressedSlab());
                mark(l, x + dx, z + dz);
            }
        int px = x - f.getStepX() * 3, pz = z - f.getStepZ() * 3;
        for (int k = 0; k < 4; k++) l.o.set(px, y + k, pz, p.fence());
        BlockState beam = p.strippedLog().setValue(RotatedPillarBlock.AXIS, f.getAxis());
        for (int k = -2; k <= 3; k++) l.o.set(px + f.getStepX() * k, y + 4, pz + f.getStepZ() * k, beam);
        // the stone that balances it, and the bucket on its chain
        l.o.set(px - f.getStepX() * 2, y + 3, pz - f.getStepZ() * 2, p.dressedSlab().setValue(SlabBlock.TYPE, SlabType.TOP));
        for (int k = 1; k < 4; k++) l.o.set(x, y + k, z, chain(Direction.Axis.Y));
        mark(l, px, pz);
    }

    /** A spring caught in a niche beside a road, 3 wide: water behind a low curb under an arch of rough stone; faces {@code f}. */
    static void spring(Layout l, int x, int z, int y, Direction f, Palette p) {
        Direction r = f.getClockWise();
        for (int a = -1; a <= 1; a++)
            for (int k = 0; k < 3; k++) {
                int bx = x + r.getStepX() * a - f.getStepX() * k, bz = z + r.getStepZ() * a - f.getStepZ() * k;
                boolean pool = a == 0 && k == 1;
                l.o.set(bx, y - 1, bz, pool ? p.dressed() : p.rubble());
                if (k == 0) l.o.set(bx, y, bz, a == 0 ? p.dressedSlab() : p.rubble());
                else if (pool) l.o.set(bx, y, bz, s(Blocks.WATER));
                else l.o.set(bx, y, bz, p.rubble());
                if (!pool && !(k == 0 && a == 0)) l.o.set(bx, y + 1, bz, p.rubble());
                l.o.set(bx, y + 2, bz, k == 0 && a != 0 ? p.rubbleStairs().setValue(StairBlock.FACING, a < 0 ? r : r.getOpposite()) : k == 2 && a != 0 ? p.rubbleSlab() : p.rubble());
                mark(l, bx, bz);
            }
        // the curb keeps the water in: a full block, with a cup's room above it
        l.o.set(x, y, z, p.dressed());
    }

    // ================================================================================================= squares

    /** Market column: three steps, a shaft and a cap of stone; the point from which a town measures its roads. */
    static void column(Layout l, int x, int z, int y, Palette p, boolean tall) {
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                l.o.set(x + dx, y - 1, z + dz, p.dressed());
                boolean mid = dx == 0 && dz == 0, corner = dx != 0 && dz != 0;
                if (!mid) l.o.set(x + dx, y, z + dz, corner ? p.dressedSlab() : p.dressedStairs().setValue(StairBlock.FACING, dx > 0 ? Direction.WEST : dx < 0 ? Direction.EAST : dz > 0 ? Direction.NORTH : Direction.SOUTH));
                mark(l, x + dx, z + dz);
            }
        int h = tall ? 5 : 3;
        l.o.set(x, y, z, p.dressed());
        for (int k = 1; k < h; k++) l.o.set(x, y + k, z, p.dressedWall());
        l.o.set(x, y + h, z, p.dressed());
        l.o.set(x, y + h + 1, z, p.dressedSlab());
    }

    /** A platform of boards for players and speakers, 5 x 3, a step at one end, a cloth on posts behind. */
    static void stage(Layout l, int x, int z, int y, Direction f, Palette p, long h) {
        Direction r = f.getClockWise();
        BlockState wool = b(new String[]{"red_wool", "white_wool", "blue_wool", "yellow_wool"}[(int) Math.floorMod(h, 4L)]);
        for (int a = -2; a <= 2; a++)
            for (int k = 0; k < 3; k++) {
                int bx = x + r.getStepX() * a - f.getStepX() * k, bz = z + r.getStepZ() * a - f.getStepZ() * k;
                l.o.set(bx, y, bz, p.woodSlab().setValue(SlabBlock.TYPE, SlabType.TOP));
                if (k == 2) for (int v = 1; v < 4; v++) l.o.set(bx, y + v, bz, Math.abs(a) == 2 ? p.fence() : v == 3 ? p.woodSlab() : Math.floorMod(a, 2) == 0 ? wool : b("white_wool"));
                mark(l, bx, bz);
            }
        for (int a = -1; a <= 1; a++) {
            int bx = x + r.getStepX() * a + f.getStepX(), bz = z + r.getStepZ() * a + f.getStepZ();
            if (a == 0) l.o.set(bx, y, bz, p.woodSlab());
            mark(l, bx, bz);
        }
    }

    /** A swing on a frame of poles, 5 wide: where the children of the place meet. */
    static void swing(Layout l, int x, int z, int y, Direction r, Palette p) {
        for (int a = -2; a <= 2; a++) {
            int bx = x + r.getStepX() * a, bz = z + r.getStepZ() * a;
            if (Math.abs(a) == 2) for (int k = 0; k < 3; k++) l.o.set(bx, y + k, bz, p.fence());
            else {
                for (int k = 1; k < 3; k++) if (a != 0) l.o.set(bx, y + k, bz, chain(Direction.Axis.Y));
                if (a != 0) l.o.set(bx, y, bz, p.woodSlab());
            }
            l.o.set(bx, y + 3, bz, p.strippedLog().setValue(RotatedPillarBlock.AXIS, r.getAxis()));
            mark(l, bx, bz);
        }
    }

    // ================================================================================================= yards

    /** Washing over a line between two posts, or nets drying where {@code nets}; along {@code r}, {@code len} long. */
    static void line(Layout l, int x, int z, int y, Direction r, int len, Palette p, boolean nets, long h) {
        String[] cloth = nets ? new String[]{"brown_carpet", "gray_carpet", "brown_carpet", "green_carpet"} : new String[]{"white_carpet", "white_carpet", "light_blue_carpet", "red_carpet", "yellow_carpet", "light_gray_carpet"};
        for (int k = 0; k < len; k++) {
            int bx = x + r.getStepX() * k, bz = z + r.getStepZ() * k;
            if (k == 0 || k == len - 1) {
                l.o.set(bx, y, bz, p.fence());
                l.o.set(bx, y + 1, bz, p.fence());
            } else {
                l.o.set(bx, y + 1, bz, chain(r.getAxis()));
                long q = SettlementIndex.mix(h, k, 2);
                if ((q & 7) != 0) l.o.set(bx, y + 2, bz, b(cloth[(int) Math.floorMod(q >>> 5, (long) cloth.length)]));
            }
            mark(l, bx, bz);
        }
    }

    /** Firewood stacked under a cover of boards against a wall. */
    static void wood(Layout l, int x, int z, int y, Direction r, int len, Palette p, long h) {
        BlockState log = b(p.wood().equals("birch") ? "spruce_log" : p.wood().equals("mangrove") ? "oak_log" : p.wood() + "_log");
        if (log.isAir()) log = p.log();
        Direction.Axis a = r.getClockWise().getAxis();
        for (int k = 0; k < len; k++) {
            int bx = x + r.getStepX() * k, bz = z + r.getStepZ() * k;
            l.o.set(bx, y, bz, log.setValue(RotatedPillarBlock.AXIS, a));
            if (k < len - 1 || (h & 1) == 0) {
                l.o.set(bx, y + 1, bz, log.setValue(RotatedPillarBlock.AXIS, a));
                l.o.set(bx, y + 2, bz, p.roofSlab());
            } else l.o.set(bx, y + 1, bz, p.roofSlab());
            mark(l, bx, bz);
        }
    }

    /** Beehives in a row on a bank of boards, their holes towards {@code f}. */
    static void hives(Layout l, int x, int z, int y, Direction f, int len, Palette p) {
        Direction r = f.getClockWise();
        for (int k = 0; k < len; k++) {
            int bx = x + r.getStepX() * k, bz = z + r.getStepZ() * k;
            l.o.set(bx, y, bz, k % 2 == 0 ? b("beehive").setValue(net.minecraft.world.level.block.BeehiveBlock.FACING, f) : p.woodSlab());
            if (k % 2 == 0) l.o.set(bx, y + 1, bz, p.roofSlab());
            mark(l, bx, bz);
        }
    }

    /** Scarecrow: a pole with arms, a sack and a gourd for a head. */
    static void scarecrow(BlockSink w, int x, int z, int y, Direction f, Palette p) {
        w.set(x, y, z, p.fence());
        w.set(x, y + 1, z, s(Blocks.HAY_BLOCK));
        w.set(x, y + 2, z, s(Blocks.CARVED_PUMPKIN).setValue(CarvedPumpkinBlock.FACING, f));
    }

    /** A vine-covered arbour, 3 x 3, with a bench: in the warm countries over the yard, where people sit in summer. */
    static void arbour(Layout l, int x, int z, int y, Direction f, Palette p, long h) {
        Direction r = f.getClockWise();
        BlockState leaf = leaf((h & 2) == 0 ? "oak_leaves" : "flowering_azalea_leaves");
        for (int a = -1; a <= 1; a++)
            for (int k = 0; k < 3; k++) {
                int bx = x + r.getStepX() * a - f.getStepX() * k, bz = z + r.getStepZ() * a - f.getStepZ() * k;
                if (a != 0 && k != 1) for (int v = 0; v < 3; v++) l.o.set(bx, y + v, bz, p.fence());
                if (SettlementIndex.unit(SettlementIndex.mix(h, a, k)) < 0.8 || a != 0 && k != 1) l.o.set(bx, y + 3, bz, leaf);
                else l.o.set(bx, y + 3, bz, p.trapdoor().setValue(TrapDoorBlock.HALF, Half.BOTTOM));
                if (k == 2 && a == 0) l.o.set(bx, y, bz, p.woodStairs().setValue(StairBlock.FACING, f.getOpposite()));
                mark(l, bx, bz);
            }
    }

    /** A heap for the garden, a barrel for the rain, a stack of hay: one block of something useful in a corner. */
    static void corner(Layout l, int x, int z, int y, Palette p, boolean farm, long h) {
        int k = (int) Math.floorMod(h, farm ? 5L : 3L);
        switch (k) {
            case 0 -> l.o.set(x, y, z, s(Blocks.COMPOSTER));
            case 1 -> l.o.set(x, y, z, s(Blocks.WATER_CAULDRON).setValue(net.minecraft.world.level.block.LayeredCauldronBlock.LEVEL, 2));
            case 2 -> l.o.set(x, y, z, s(Blocks.BARREL).setValue(net.minecraft.world.level.block.BarrelBlock.FACING, Direction.UP));
            default -> {
                l.o.set(x, y, z, s(Blocks.HAY_BLOCK).setValue(RotatedPillarBlock.AXIS, (h & 32) == 0 ? Direction.Axis.X : Direction.Axis.Z));
                if (k == 4) l.o.set(x, y + 1, z, s(Blocks.HAY_BLOCK));
            }
        }
        mark(l, x, z);
    }

    /** Lantern on a chain over the middle of a lane, between two posts that lean to its edges. */
    static void archLamp(Layout l, int x0, int z0, int x1, int z1, int y, Palette p) {
        Direction r = x0 == x1 ? z1 > z0 ? Direction.SOUTH : Direction.NORTH : x1 > x0 ? Direction.EAST : Direction.WEST;
        int n = Math.abs(x1 - x0) + Math.abs(z1 - z0);
        for (int k = 0; k <= n; k++) {
            int bx = x0 + r.getStepX() * k, bz = z0 + r.getStepZ() * k;
            if (k == 0 || k == n) {
                for (int v = 0; v < 4; v++) l.o.set(bx, y + v, bz, v == 0 ? p.dressedWall() : p.fence());
                mark(l, bx, bz);
            } else {
                l.o.set(bx, y + 4, bz, chain(r.getAxis()));
                if (k == n / 2) l.o.set(bx, y + 3, bz, s(Blocks.LANTERN).setValue(LanternBlock.HANGING, true));
            }
            if (k == 0 || k == n) l.o.set(bx, y + 4, bz, p.fence());
        }
    }
}
