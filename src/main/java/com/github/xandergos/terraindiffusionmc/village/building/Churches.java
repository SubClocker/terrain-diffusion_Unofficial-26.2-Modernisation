package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BellAttachType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.axis;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.slab;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Rural churches. A chapel for hamlets (aisleless nave, narrower chancel, bell-cote on the west gable) and a parish
 * church for large villages: west tower with belfry and spire or pyramid cap, buttressed nave with tall narrow
 * windows, lower and narrower chancel, pews, altar; the larger size stands in a walled churchyard with graves and a
 * yew. Stone in most regions, timber (stave-church fashion) in cold wooded country, adobe in the dry south.
 */
final class Churches {
    private Churches() {
    }

    static void register() {
        BuildingCatalogue.register(BuildingType.CHAPEL, (s, c) -> chapel(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.CHURCH, (s, c) -> church(new Kit(s, c)));
    }

    /** Wall material of a church: masonry, or timber in cold wooded regions. */
    private static boolean timber(Kit k) {
        return k.p.cold() && k.p.wooded() && k.chance(0.6);
    }

    private static void stoneOrTimberWalls(Kit k, boolean timber, int x0, int z0, int x1, int z1, int y0, int y1) {
        if (timber) {
            k.walls(x0, z0, x1, z1, y0, y1, k.st.infill.is(Blocks.CALCITE) ? B(k.p.wood() + "_planks") : k.st.infill, k.st.post, 3);
            for (int x = x0; x <= x1; x++) { k.set(x, y0, z0, k.weathered(x, y0, z0, k.st.base, y0)); k.set(x, y0, z1, k.weathered(x, y0, z1, k.st.base, y0)); }
            for (int z = z0; z <= z1; z++) { k.set(x0, y0, z, k.weathered(x0, y0, z, k.st.base, y0)); k.set(x1, y0, z, k.weathered(x1, y0, z, k.st.base, y0)); }
        } else k.masonryWalls(x0, z0, x1, z1, y0, y1, k.st.base, null);
    }

    private static Kit.Mat churchRoof(Kit k, boolean timber) {
        Kit.Mat m = k.st.roof;
        if (timber || k.p.arid()) return m;
        // slate or the regional covering; churches keep the darker, older roofs
        if (k.chance(0.5)) return new Kit.Mat(B("cobbled_deepslate_slab"), B("deepslate_tile_slab"), 0.15, B("cobbled_deepslate"), B("cobbled_deepslate"), B("cobbled_deepslate_stairs"), null);
        return m;
    }

    private static void tallWindow(Kit k, int x, int y, int z, Direction out, int h) {
        for (int i = 0; i < h; i++) k.set(x, y + i, z, k.p.arid() ? B("glass_pane") : B(k.chance(0.25) ? "light_blue_stained_glass_pane" : "glass_pane"));
        if (k.at(x, y + h, z).is(Blocks.AIR) || k.drawn(x, y + h, z)) k.set(x, y + h, z, k.st.base);
        // a sill
        int ox = x + out.getStepX(), oz = z + out.getStepZ();
        if (k.free(ox, y - 1, oz)) k.set(ox, y - 1, oz, stair(k.st.baseStair, out.getOpposite(), false));
    }

    private static void pews(Kit k, int x0, int x1, int z0, int z1, int aisle) {
        for (int z = z0; z <= z1; z += 2)
            for (int x = x0; x <= x1; x++) if (Math.abs(x - aisle) >= 1 && k.free(x, 0, z)) k.set(x, 0, z, stair(k.st.woodStair, Direction.NORTH, false));
    }

    private static void altar(Kit k, int x, int z) {
        BlockState top = B(k.p.arid() ? "chiseled_sandstone" : k.pick("chiseled_stone_bricks", "polished_andesite", "quartz_block"));
        k.set(x - 1, 0, z, top);
        k.set(x + 1, 0, z, top);
        k.set(x - 1, 1, z, B("candle").trySetValue(BlockStateProperties.CANDLES, 3).trySetValue(BlockStateProperties.LIT, true));
        k.set(x + 1, 1, z, B("candle").trySetValue(BlockStateProperties.CANDLES, 2).trySetValue(BlockStateProperties.LIT, true));
        k.job(x, 0, z, B("brewing_stand"), "cleric", x, z - 1);
        k.set(x, -1, z - 1, B("red_carpet").isAir() ? k.st.floor : k.st.floor);
        k.set(x, 0, z - 1, B("red_carpet"));
    }

    // ================================================================================================= chapel

    static void chapel(Kit k) {
        int w = k.w, d = k.d;
        boolean timber = timber(k);
        Kit.Mat roof = churchRoof(k, timber);
        int cx = w / 2;
        int nx0 = 1, nx1 = w - 2, nz0 = 1, nz1 = d - 4;         // nave
        int cx0 = cx - 1, cx1 = cx + 1, cz1 = d - 2;            // chancel
        int h = 4;
        BlockState floor = B(k.p.arid() ? "smooth_sandstone" : k.pick("stone_bricks", "polished_andesite", "spruce_planks"));
        k.floor(nx0, nz0, nx1, nz1, -1, k.st.base);
        k.floor(cx0 - 1, nz1, cx1 + 1, cz1, -1, k.st.base);
        k.floor(nx0 + 1, nz0 + 1, nx1 - 1, nz1 - 1, -1, floor);
        k.floor(cx0, nz1, cx1, cz1 - 1, -1, floor);
        stoneOrTimberWalls(k, timber, cx0 - 1, nz1, cx1 + 1, cz1, 0, h - 2);
        stoneOrTimberWalls(k, timber, nx0, nz0, nx1, nz1, 0, h - 1);
        k.air(cx0, 0, nz1, cx1, h - 2, nz1);                     // chancel arch
        k.roof(cx0 - 2, nz1 - 1, cx1 + 2, d - 1, h - 1, Kit.GABLE_Z, 4, roof);
        k.roof(0, 0, w - 1, nz1 + 1, h, Kit.GABLE_Z, 4, roof);
        k.gables(nx0, nz0, nx1, nz1, h, timber ? k.st.infill : k.st.base, timber ? k.st.infillSlab : k.st.baseSlab);
        k.gables(cx0 - 1, nz1, cx1 + 1, cz1, h - 1, timber ? k.st.infill : k.st.base, timber ? k.st.infillSlab : k.st.baseSlab);
        k.air(cx0, 0, nz1, cx1, h - 2, nz1);
        // door, windows
        k.door(cx, 0, nz0, Direction.NORTH, k.st.door);
        k.air(cx, 0, 0, cx, 1, 0);
        k.set(cx, 2, nz0, k.st.base);
        for (int z = nz0 + 2; z < nz1 - 1; z += 3) { tallWindow(k, nx0, 1, z, Direction.WEST, 2); tallWindow(k, nx1, 1, z, Direction.EAST, 2); }
        tallWindow(k, cx, 1, cz1, Direction.SOUTH, 2);
        k.set(cx, h + 1, nz0, B("glass_pane"));
        // bell-cote on the west gable
        int ty = k.roofTopY(cx, nz0) + 1;
        k.set(cx, ty, nz0, k.st.base);
        k.set(cx - 1, ty, nz0, k.st.base); k.set(cx + 1, ty, nz0, k.st.base);
        k.set(cx - 1, ty + 1, nz0, k.st.baseWall); k.set(cx + 1, ty + 1, nz0, k.st.baseWall);
        k.set(cx, ty + 1, nz0, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, BellAttachType.CEILING).trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        k.fill(cx - 1, ty + 2, nz0, cx + 1, ty + 2, nz0, k.st.base);
        k.set(cx, ty + 3, nz0, bottom(k.st.baseSlab));
        for (int x = cx - 1; x <= cx + 1; x++) for (int y = k.roofTopY(x, nz0) + 1; y < ty; y++) k.set(x, y, nz0, k.st.base);
        // interior
        pews(k, nx0 + 1, nx1 - 1, nz0 + 3, nz1 - 2, cx);
        altar(k, cx, cz1 - 1);
        k.torch(nx0 + 1, 2, nz0 + 3, Direction.EAST);
        k.torch(nx1 - 1, 2, nz0 + 3, Direction.WEST);
        k.torch(nx0 + 1, 2, nz1 - 1, Direction.EAST);
        k.torch(nx1 - 1, 2, nz1 - 1, Direction.WEST);
        k.set(cx, -1, nz0 + 1, floor);
        // outside: a bench, flowers
        if (k.free(cx - 2, 0, 0)) k.set(cx - 2, 0, 0, stair(k.st.woodStair, Direction.SOUTH, false));
        if (k.free(cx + 2, 0, 0)) k.set(cx + 2, 0, 0, k.flowerPot());
        k.flush();
    }

    // ================================================================================================= parish church

    static void church(Kit k) {
        boolean yard = k.s.variant() >= 1;
        int ox = yard ? 3 : 0, oz = yard ? 3 : 0;
        boolean timber = timber(k);
        Kit.Mat roof = churchRoof(k, timber);
        BlockState wall = timber ? k.st.infill : k.st.base;
        BlockState wallSlab = timber ? k.st.infillSlab : k.st.baseSlab;
        int cw = 11;
        int cx = ox + cw / 2;                           // axis
        int tx0 = cx - 2, tx1 = cx + 2, tz0 = oz + 1, tz1 = oz + 5;           // tower
        int nx0 = ox + 1, nx1 = ox + cw - 2, nz0 = tz1, nz1 = oz + 15;        // nave
        int chx0 = cx - 2, chx1 = cx + 2, chz1 = oz + 19;                     // chancel
        int hn = 6, hc = 5, ht = 14;
        BlockState floor = B(k.p.arid() ? "smooth_sandstone" : k.pick("stone_bricks", "polished_andesite", "polished_diorite"));
        // ---- floors
        k.floor(nx0, nz0, nx1, nz1, -1, k.st.base);
        k.floor(chx0, nz1, chx1, chz1, -1, k.st.base);
        k.floor(nx0 + 1, nz0 + 1, nx1 - 1, nz1 - 1, -1, floor);
        k.floor(chx0 + 1, nz1, chx1 - 1, chz1 - 1, -1, floor);
        // ---- chancel, nave
        stoneOrTimberWalls(k, timber, chx0, nz1, chx1, chz1, 0, hc - 1);
        stoneOrTimberWalls(k, timber, nx0, nz0, nx1, nz1, 0, hn - 1);
        k.roof(chx0 - 1, nz1 - 1, chx1 + 1, chz1 + 1, hc, Kit.GABLE_Z, 4, roof);
        k.roof(nx0 - 1, nz0 - 1, nx1 + 1, nz1 + 1, hn, Kit.GABLE_Z, 4, roof);
        k.gables(nx0, nz0, nx1, nz1, hn, wall, wallSlab);
        k.gables(chx0, nz1, chx1, chz1, hc, wall, wallSlab);
        k.air(cx - 1, 0, nz1, cx + 1, hc - 2, nz1);   // chancel arch
        // ---- buttresses and windows on the nave sides
        int[] wz = {nz0 + 2, nz0 + 5, nz0 + 8};
        for (int z : wz) {
            if (z >= nz1) continue;
            tallWindow(k, nx0, 1, z, Direction.WEST, 3);
            tallWindow(k, nx1, 1, z, Direction.EAST, 3);
        }
        for (int z = nz0 + 1; z < nz1; z++) {
            boolean between = false;
            for (int q : wz) if (z == q + 1 || z == q - 2 && q == wz[0]) between = true;
            if (!between || timber) continue;
            for (int side = 0; side < 2; side++) {
                int x = side == 0 ? nx0 - 1 : nx1 + 1;
                Direction out = side == 0 ? Direction.WEST : Direction.EAST;
                for (int y = 0; y <= 2; y++) k.set(x, y, z, k.weathered(x, y, z, k.st.base, 0));
                k.set(x, 3, z, stair(k.st.baseStair, out.getOpposite(), false));
            }
        }
        for (int x = chx0 + 1; x < chx1; x += 2) { }
        tallWindow(k, chx0, 1, chz1 - 2, Direction.WEST, 2);
        tallWindow(k, chx1, 1, chz1 - 2, Direction.EAST, 2);
        tallWindow(k, cx, 1, chz1, Direction.SOUTH, 3);
        tallWindow(k, cx - 1, 1, chz1, Direction.SOUTH, 2);
        tallWindow(k, cx + 1, 1, chz1, Direction.SOUTH, 2);
        // ---- tower: clear the nave roof out of it, walls, belfry, spire or cap
        k.air(tx0, 0, tz0, tx1, ht + 2, tz1 - 1);
        k.masonryWalls(tx0, tz0, tx1, tz1, 0, ht, timber ? k.st.base : wall, null);
        for (int y = 0; y <= ht; y += 1) { }
        k.floor(tx0 + 1, tz0 + 1, tx1 - 1, tz1 - 1, -1, floor);
        // string courses
        for (int yc : new int[]{4, 9}) {
            for (int x = tx0 - 1; x <= tx1 + 1; x++) {
                if (k.free(x, yc, tz0 - 1)) k.set(x, yc, tz0 - 1, slab(k.st.baseSlab, SlabType.BOTTOM));
            }
            for (int z = tz0; z <= tz1 - 1; z++) {
                if (k.free(tx0 - 1, yc, z)) k.set(tx0 - 1, yc, z, slab(k.st.baseSlab, SlabType.BOTTOM));
                if (k.free(tx1 + 1, yc, z)) k.set(tx1 + 1, yc, z, slab(k.st.baseSlab, SlabType.BOTTOM));
            }
        }
        // corner buttresses of the tower foot
        for (int[] q : new int[][]{{tx0 - 1, tz0}, {tx1 + 1, tz0}}) for (int y = 0; y < 3; y++) k.set(q[0], y, q[1], k.weathered(q[0], y, q[1], k.st.base, 0));
        k.door(cx, 0, tz0, Direction.NORTH, B(k.p.cold() ? "spruce_door" : "dark_oak_door"));
        k.air(cx, 0, tz0 - 1, cx, 1, tz0 - 1);
        k.set(cx, 2, tz0, stair(k.st.baseStair, Direction.SOUTH, true));
        k.air(cx, 0, tz1, cx, 2, tz1);                         // into the nave
        tallWindow(k, cx, 6, tz0, Direction.NORTH, 2);
        // belfry
        int bf = ht - 3;
        k.floor(tx0 + 1, tz0 + 1, tx1 - 1, tz1 - 1, bf - 1, B("spruce_planks"));
        for (Direction dd : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            int ax = dd == Direction.EAST ? tx1 : dd == Direction.WEST ? tx0 : cx;
            int az = dd == Direction.NORTH ? tz0 : dd == Direction.SOUTH ? tz1 : (tz0 + tz1) / 2;
            for (int y = bf; y <= bf + 1; y++) k.set(ax, y, az, facing(B("spruce_trapdoor"), dd).trySetValue(BlockStateProperties.OPEN, true));
            k.set(ax, bf + 2, az, stair(k.st.baseStair, dd.getOpposite(), true));
        }
        int bz = (tz0 + tz1) / 2;
        k.set(cx, bf + 2, bz, axis(B("spruce_log"), Direction.Axis.X));
        k.set(cx, bf + 1, bz, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, BellAttachType.CEILING).trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        k.torch(tx0 + 1, bf, tz1 - 1, Direction.EAST);
        // ladder up the inside of the tower
        for (int y = 0; y < bf; y++) k.set(tx1 - 1, y, tz0 + 1, B("ladder").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST));
        k.set(tx1 - 1, bf - 1, tz0 + 1, B("ladder").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST));
        k.torch(tx0 + 1, 2, tz0 + 1, Direction.EAST);
        k.torch(tx0 + 1, 7, tz0 + 1, Direction.EAST);
        // top: spire, or battlements with a low pyramid cap
        if (k.chance(k.p.arid() ? 0.2 : 0.65)) {
            Kit.Mat spire = new Kit.Mat(roof.slab(), roof.alt(), roof.altShare(), roof.full(), roof.under(), roof.stair(), null);
            k.roof(tx0 - 1, tz0 - 1, tx1 + 1, tz1 + 1, ht + 1, Kit.HIP, 6, spire);
            int top = k.roofTopY(cx, bz);
            k.set(cx, top + 1, bz, B("lightning_rod"));
        } else {
            for (int x = tx0; x <= tx1; x++) for (int z = tz0; z <= tz1; z++) {
                boolean edge = x == tx0 || x == tx1 || z == tz0 || z == tz1;
                if (!edge) continue;
                k.set(x, ht + 1, z, ((x + z) & 1) == 0 ? k.st.base : k.st.baseWall);
            }
            k.roof(tx0 + 1, tz0 + 1, tx1 - 1, tz1 - 1, ht + 1, Kit.HIP, 3, roof);
        }
        // ---- interior
        pews(k, nx0 + 1, nx1 - 1, nz0 + 2, nz1 - 3, cx);
        for (int z = nz0 + 1; z < nz1; z++) k.set(cx, 0, z, B("red_carpet"));
        altar(k, cx, chz1 - 2);
        k.set(chx0 + 1, 0, chz1 - 1, facing(B("lectern"), Direction.NORTH));
        for (int z : new int[]{nz0 + 4, nz0 + 7}) { k.torch(nx0 + 1, 3, z, Direction.EAST); k.torch(nx1 - 1, 3, z, Direction.WEST); }
        k.torch(chx0 + 1, 2, nz1 + 1, Direction.EAST);
        k.torch(chx1 - 1, 2, nz1 + 1, Direction.WEST);
        k.lamp(cx, 0, nz0 + 3, Integer.MAX_VALUE);
        if (yard) churchyard(k, cx, tz0);
        k.flush();
    }

    /** Walled churchyard round the church: graves in rows, a yew, a lych-gate in front. */
    private static void churchyard(Kit k, int cx, int tz0) {
        int w = k.w, d = k.d;
        BlockState wall = k.st.baseWall;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            if (!k.drawn(x, -1, z)) k.set(x, -1, z, B("grass_block"));
            boolean edge = x == 0 || z == 0 || x == w - 1 || z == d - 1;
            if (edge) k.set(x, 0, z, wall);
        }
        // gate and path to the tower door
        k.air(cx - 1, 0, 0, cx + 1, 0, 0);
        k.set(cx - 1, 0, 0, k.st.post);
        k.set(cx + 1, 0, 0, k.st.post);
        k.set(cx, 0, 0, k.st.gate);
        for (int y = 1; y <= 2; y++) { k.set(cx - 1, y, 0, k.st.post); k.set(cx + 1, y, 0, k.st.post); }
        k.set(cx - 1, 3, 0, bottom(k.st.roof.slab())); k.set(cx, 3, 0, bottom(k.st.roof.slab())); k.set(cx + 1, 3, 0, bottom(k.st.roof.slab()));
        k.set(cx, 2, 0, Kit.hanging(B("lantern")));
        for (int z = 0; z < tz0; z++) k.set(cx, -1, z, B("gravel"));
        // graves: headstones in rows on the sides and behind
        for (int x = 1; x < w - 1; x++)
            for (int z = 2; z < d - 1; z++) {
                if (k.drawn(x, 0, z) || (x == cx && z < tz0)) continue;
                boolean nearChurch = false;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if (k.drawn(x + dx, 0, z + dz) && !k.at(x + dx, 0, z + dz).is(Blocks.AIR) && (dx != 0 || dz != 0)) nearChurch = true;
                if (nearChurch || (x % 2) != 0 || (z % 3) != 0) continue;
                if (!k.chance(0.6)) continue;
                k.set(x, 0, z, B(k.pick("stone_brick_wall", "mossy_stone_brick_wall", "cobblestone_wall", "andesite_wall", "mossy_cobblestone_wall")));
                if (k.chance(0.35)) k.set(x, 0, z + 1, B(k.pick("poppy", "dandelion", "oxeye_daisy", "cornflower", "lily_of_the_valley")));
            }
        // a yew in a back corner
        int yx = w - 3, yz = d - 3;
        for (int y = 0; y < 4; y++) k.set(yx, y, yz, B("dark_oak_log"));
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int y = 2; y <= 5; y++) {
            if (Math.abs(dx) + Math.abs(dz) + Math.max(0, y - 4) * 2 > 3) continue;
            int x = yx + dx, z = yz + dz;
            if (x <= 0 || z <= 0 || x >= w - 1 || z >= d - 1) continue;
            if (!k.drawn(x, y, z) || k.at(x, y, z).is(Blocks.AIR)) k.set(x, y, z, B("spruce_leaves"));
        }
        k.set(yx, 4, yz, B("dark_oak_log"));
    }
}
