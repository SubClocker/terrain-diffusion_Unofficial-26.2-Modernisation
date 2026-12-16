package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.axis;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Workshops, farm buildings, mills and street furniture: smithy, communal bakehouse, smokehouse, tannery,
 * woodcutter's yard, kilns, granary on staddle stones, root cellar in a mound, barn with a hay loft, stable with stalls
 * and horses, hen coop with chickens, watermill with its wheel in a race, tower windmill with sails, market stalls and
 * the well. Each has its own shape, interior and matching job block.
 */
final class Works {
    private Works() {
    }

    static void register() {
        BuildingCatalogue.register(BuildingType.SMITHY, (s, c) -> smithy(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.BAKEHOUSE, (s, c) -> bakehouse(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.SMOKEHOUSE, (s, c) -> smokehouse(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.TANNERY, (s, c) -> tannery(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.WOODCUTTER_YARD, (s, c) -> woodyard(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.KILN, (s, c) -> kiln(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.GRANARY, (s, c) -> granary(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.ROOT_CELLAR, (s, c) -> rootCellar(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.BARN, (s, c) -> barn(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.STABLE, (s, c) -> stable(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.COOP, (s, c) -> coop(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.WATERMILL, (s, c) -> watermill(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.WINDMILL, (s, c) -> windmill(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.MARKET_STALL, (s, c) -> stall(new Kit(s, c)));
        BuildingCatalogue.register(BuildingType.WELL, (s, c) -> well(new Kit(s, c)));
    }

    private static BlockState lit(BlockState s) {
        return s.trySetValue(BlockStateProperties.LIT, true);
    }

    /** A plain timber-framed box with a slab roof (the common shell of the small workshops). */
    private static void shell(Kit k, int x0, int z0, int x1, int z1, int h, int shape, boolean stone) {
        Kit.Style st = k.st;
        k.floor(x0, z0, x1, z1, -1, st.base);
        if (stone) k.masonryWalls(x0, z0, x1, z1, 0, h - 1, st.base, st.post);
        else {
            k.walls(x0, z0, x1, z1, 0, h - 1, st.infill, st.post, 3);
            k.beams(x0, z0, x1, z1, h - 1, st.beam);
            k.proudPosts(x0, z0, x1, z1, 0, h - 1, st.post, 3);
        }
        if (st.flat) {
            k.roof(x0, z0, x1, z1, h, Kit.FLAT, 2, st.roof);
            for (int x = x0; x <= x1; x++) { k.set(x, h, z0, st.infill); k.set(x, h, z1, st.infill); }
            for (int z = z0; z <= z1; z++) { k.set(x0, h, z, st.infill); k.set(x1, h, z, st.infill); }
        } else {
            k.roof(x0 - 1, z0 - 1, x1 + 1, z1 + 1, h, shape, st.pitch2, st.roof);
            k.gables(x0, z0, x1, z1, h, stone ? st.base : st.infill, stone ? st.baseSlab : st.infillSlab);
        }
    }

    // ================================================================================================= smithy

    static void smithy(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, x0 = 1, z0 = 1, x1 = w - 2, z1 = d - 2;
        int split = z0 + 4, h = 4;
        k.floor(x0, z0, x1, z1, -1, st.base);
        k.floor(x0 + 1, z0, x1 - 1, split - 1, -1, B(k.pick("gravel", "coarse_dirt", "cobblestone", "packed_mud")));
        // back room (dwelling) in masonry, open-sided forge in front under the same roof
        k.masonryWalls(x0, split, x1, z1, 0, h - 1, st.base, st.post);
        for (int y = 0; y < h; y++) { k.set(x0, y, z0, st.post); k.set(x1, y, z0, st.post); }
        for (int z = z0 + 1; z < split; z++) { k.set(x0, 0, z, k.weathered(x0, 0, z, st.base, 0)); k.set(x1, 0, z, k.weathered(x1, 0, z, st.base, 0)); }
        k.beams(x0, z0, x1, split, h - 1, st.beam);
        k.roof(0, 0, w - 1, d - 1, h, Kit.GABLE_X, st.pitch2, st.roof);
        k.gables(x0, split, x1, z1, h, st.base, st.baseSlab);
        k.gables(x0, z0, x1, z1, h, st.infill, st.infillSlab);
        // forge: lava hearth in the dividing wall, hood and chimney above
        int fx = x1 - 2;
        k.set(fx, 0, split, B("lava_cauldron"));
        k.set(fx - 1, 0, split, B("blast_furnace").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        k.chimney(fx, split, 1, st.chimneyStone, true);
        k.set(fx, 1, split - 1, stair(st.baseStair, Direction.SOUTH, true));
        k.job(fx - 1, 0, split, facing(B("blast_furnace"), Direction.NORTH), "armorer", fx - 1, split - 1);
        k.set(fx, 0, split - 2, B(k.pick("anvil", "chipped_anvil", "anvil")).trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        k.job(x0 + 1, 0, split - 1, facing(B("smithing_table"), Direction.NORTH), "toolsmith", x0 + 1, split - 2);
        k.job(x0 + 1, 0, z0 + 1, facing(B("grindstone"), Direction.NORTH).trySetValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR), "weaponsmith", x0 + 2, z0 + 1);
        k.set(x1 - 1, 0, z0 + 1, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        k.set(x1 - 1, 0, z0 + 2, facing(B("barrel"), Direction.UP));
        k.set(x1 - 1, 1, z0 + 2, B("iron_bars"));
        k.lamp((x0 + x1) / 2, 0, z0 + 1, Integer.MAX_VALUE);
        k.set((x0 + x1) / 2, 0, z0 + 1, Blocks.AIR.defaultBlockState());
        k.set(x0 + 1, 1, split - 1, B("lantern"));
        // the smith's room: door from the forge, bed, chest, window
        int dx = x0 + 2;
        k.door(dx, 0, split, Direction.NORTH, st.door);
        k.window(x0 + 2, 1, z1, Direction.SOUTH, 1, true, false);
        k.window(x1, 1, (split + z1) / 2, Direction.EAST, 1, true, true);
        k.furnish(x0 + 1, split + 1, x1 - 1, z1 - 1, 0, k.s.type().beds(k.s.variant()), List.of(new int[]{dx, split + 1}), Integer.MAX_VALUE, true);
        Dwellings.torches(k, x0 + 1, split + 1, x1 - 1, z1 - 1, 1);
        k.yardClutter(x0, split, x1, z1, 0.3);
        k.flush();
    }

    // ================================================================================================= bakehouse

    static void bakehouse(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, x0 = 1, z0 = 1, x1 = w - 2, z1 = d - 3;
        shell(k, x0, z0, x1, z1, 4, Kit.GABLE_Z, true);
        k.floor(x0 + 1, z0 + 1, x1 - 1, z1 - 1, -1, B(k.p.arid() ? "packed_mud" : "bricks"));
        int cx = (x0 + x1) / 2;
        k.door(cx, 0, z0, Direction.NORTH, st.door);
        k.air(cx, 0, 0, cx, 1, 0);
        k.window(x0, 1, z0 + 2, Direction.WEST, 1, false, true);
        k.window(x1, 1, z0 + 2, Direction.EAST, 1, false, true);
        // the oven: a brick dome built out from the back wall, mouth inside, chimney from its crown
        BlockState brick = B(k.p.arid() ? "mud_bricks" : "bricks");
        BlockState brickSlab = B(k.p.arid() ? "mud_brick_slab" : "brick_slab");
        for (int x = cx - 1; x <= cx + 1; x++) {
            for (int y = 0; y <= 1; y++) for (int z = z1; z <= z1 + 1; z++) k.set(x, y, z, brick);
            k.set(x, 2, z1 + 1, bottom(brickSlab));
            k.set(x, -1, z1 + 1, st.base);
        }
        k.set(cx, 2, z1, brick);
        k.job(cx, 0, z1, lit(facing(B("smoker"), Direction.NORTH)), "butcher", cx, z1 - 1);
        k.set(cx - 1, 0, z1, lit(facing(B("furnace"), Direction.NORTH)));
        k.set(cx + 1, 0, z1, lit(facing(B("furnace"), Direction.NORTH)));
        k.chimney(cx, z1 + 1, 2, brick, true);
        // flour sacks, kneading table, a loaf (cake) on the barrel
        k.set(x0 + 1, 0, z0 + 1, B("white_wool"));
        k.set(x0 + 1, 1, z0 + 1, B("white_wool"));
        k.set(x0 + 1, 0, z1 - 1, facing(B("barrel"), Direction.UP));
        k.set(x0 + 1, 1, z1 - 1, B("cake"));
        k.set(x1 - 1, 0, z1 - 1, B("hay_block"));
        k.set(x1 - 1, 0, z0 + 1, stair(st.woodStair, Direction.EAST, true));
        k.set(x1 - 1, 1, z0 + 1, B("lantern"));
        // woodpile for the oven and a bench outside
        for (int z = z0; z <= z1; z++) if (k.free(x1 + 1, 0, z) && z > z0) { k.set(x1 + 1, 0, z, axis(st.firewood, Direction.Axis.Z)); if (k.chance(0.6)) k.set(x1 + 1, 1, z, axis(st.firewood, Direction.Axis.Z)); }
        if (k.free(cx - 2, 0, 0)) k.set(cx - 2, 0, 0, stair(st.woodStair, Direction.SOUTH, false));
        k.flush();
    }

    // ================================================================================================= smokehouse

    static void smokehouse(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, x0 = 1, z0 = 1, x1 = w - 2, z1 = d - 2;
        k.floor(x0, z0, x1, z1, -1, st.base);
        k.floor(x0 + 1, z0 + 1, x1 - 1, z1 - 1, -1, B("coarse_dirt"));
        BlockState plank = B(k.p.cold() ? "dark_oak_planks" : "spruce_planks");
        k.walls(x0, z0, x1, z1, 0, 4, k.p.arid() ? st.infill : plank, st.post, 0);
        k.roof(0, 0, w - 1, d - 1, 5, Kit.GABLE_Z, 4, st.roof);
        k.gables(x0, z0, x1, z1, 5, k.p.arid() ? st.infill : plank, st.infillSlab);
        // vents under the eaves
        for (int z = z0 + 1; z < z1; z += 2) { k.set(x0, 4, z, facing(B("spruce_trapdoor"), Direction.WEST)); k.set(x1, 4, z, facing(B("spruce_trapdoor"), Direction.EAST)); }
        int cx = (x0 + x1) / 2;
        k.door(cx, 0, z0, Direction.NORTH, st.door);
        k.air(cx, 0, 0, cx, 1, 0);
        k.set(cx, 0, z1 - 2, B("campfire"));
        k.job(cx, 0, z1 - 1, lit(facing(B("smoker"), Direction.NORTH)), "butcher", cx, z0 + 1);
        // hanging hams: chains from the tie beam
        for (int z = z0 + 1; z < z1; z++) {
            k.set(cx, 4, z, axis(st.beam, Direction.Axis.Z));
            if (z != z1 - 2) { k.set(cx, 3, z, k.st.chain); }
        }
        k.set(cx, 3, z1 - 2, Blocks.AIR.defaultBlockState());
        // racks of firewood along the sides
        for (int z = z0; z <= z1; z++) for (int x : new int[]{0, w - 1}) if (k.free(x, 0, z)) { k.set(x, 0, z, axis(st.firewood, Direction.Axis.Z)); if (k.chance(0.5)) k.set(x, 1, z, axis(st.firewood, Direction.Axis.Z)); }
        k.flush();
    }

    // ================================================================================================= tannery

    static void tannery(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, x0 = 1, z0 = 1, x1 = w - 2, z1 = d - 2;
        int split = z1 - 3, h = 4;
        k.floor(x0, z0, x1, z1, -1, st.base);
        k.floor(x0, z0, x1, split - 1, -1, B(k.pick("mud", "coarse_dirt", "packed_mud")));
        // open shed over the vats on posts
        for (int[] q : new int[][]{{x0, z0}, {x1, z0}, {x0, (z0 + split) / 2}, {x1, (z0 + split) / 2}}) for (int y = 0; y < h; y++) k.set(q[0], y, q[1], st.post);
        k.beams(x0, z0, x1, split, h - 1, st.beam);
        k.walls(x0, split, x1, z1, 0, h - 1, st.infill, st.post, 3);
        k.roof(0, 0, w - 1, d - 1, h, Kit.GABLE_X, st.pitch2, st.roof);
        k.gables(x0, split, x1, z1, h, st.infill, st.infillSlab);
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= split; z++) if (k.at(x, h - 1, z).isAir()) k.set(x, h - 1, z, Blocks.AIR.defaultBlockState());
        // vats: rows of cauldrons (water and lime)
        boolean first = true;
        for (int x = x0 + 1; x <= x1 - 1; x += 2)
            for (int z = z0 + 1; z <= split - 2; z += 2) {
                BlockState vat = B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, k.ri(1, 3));
                if (first) { k.job(x, 0, z, vat, "leatherworker", x + 1, z); first = false; }
                else k.set(x, 0, z, k.chance(0.25) ? B("powder_snow_cauldron").isAir() ? B("cauldron") : B("cauldron") : vat);
            }
        // drying racks: fences with hides (carpets) at the sides
        for (int z = z0; z <= z1; z++) {
            for (int x : new int[]{0, w - 1}) {
                if (!k.free(x, 0, z) || z % 2 == 0) continue;
                k.set(x, 0, z, st.fence);
                k.set(x, 1, z, B(k.pick("brown_carpet", "white_carpet", "light_gray_carpet", "brown_carpet")));
            }
        }
        k.lamp((x0 + x1) / 2, 0, (z0 + split) / 2, Integer.MAX_VALUE);
        k.set((x0 + x1) / 2, 0, (z0 + split) / 2, B("lantern"));
        int dx = (x0 + x1) / 2;
        k.door(dx, 0, split, Direction.NORTH, st.door);
        k.window(x0, 1, split + 1, Direction.WEST, 1, true, false);
        k.furnish(x0 + 1, split + 1, x1 - 1, z1 - 1, 0, k.s.type().beds(k.s.variant()), List.of(new int[]{dx, split + 1}), Integer.MAX_VALUE, false);
        Dwellings.torches(k, x0 + 1, split + 1, x1 - 1, z1 - 1, 1);
        k.flush();
    }

    // ================================================================================================= woodcutter

    static void woodyard(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d;
        // fenced yard, chips on the ground
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, ((x * 7 + z * 3) % 5 == 0) ? B("dirt") : B("coarse_dirt"));
        for (int x = 0; x < w; x++) { if (Math.abs(x - w / 2) > 1) k.set(x, 0, 0, st.fence); k.set(x, 0, d - 1, st.fence); }
        for (int z = 0; z < d; z++) { k.set(0, 0, z, st.fence); k.set(w - 1, 0, z, st.fence); }
        // the woodcutter's hut at the back left
        int hx0 = 1, hz0 = d - 6, hx1 = 5, hz1 = d - 2;
        k.walls(hx0, hz0, hx1, hz1, 0, 2, st.infill, st.post, 0);
        k.floor(hx0, hz0, hx1, hz1, -1, st.base);
        k.floor(hx0 + 1, hz0 + 1, hx1 - 1, hz1 - 1, -1, st.floor);
        k.roof(hx0 - 1, hz0 - 1, hx1 + 1, hz1 + 1, 3, Kit.GABLE_X, st.pitch2, st.roof);
        k.gables(hx0, hz0, hx1, hz1, 3, st.infill, st.infillSlab);
        k.door(3, 0, hz0, Direction.NORTH, st.door);
        k.window(hx0, 1, hz0 + 2, Direction.WEST, 1, true, false);
        k.furnish(hx0 + 1, hz0 + 1, hx1 - 1, hz1 - 1, 0, k.s.type().beds(k.s.variant()), List.of(new int[]{3, hz0 + 1}), Integer.MAX_VALUE, false);
        k.torch(3, 1, hz1 - 1, Direction.NORTH);
        // open log shed at the back right: roof on posts, logs stacked under it
        int sx0 = 7, sx1 = w - 2, sz0 = d - 6, sz1 = d - 2;
        for (int[] q : new int[][]{{sx0, sz0}, {sx1, sz0}, {sx0, sz1}, {sx1, sz1}}) for (int y = 0; y < 3; y++) k.set(q[0], y, q[1], st.post);
        k.roof(sx0 - 1, sz0 - 1, sx1 + 1, sz1, 3, Kit.GABLE_X, 2, st.roof);
        BlockState log = B(Kit.Style.logOf(k.p.wood()));
        for (int x = sx0 + 1; x < sx1; x++) for (int z = sz0 + 2; z <= sz1 - 1; z++) for (int y = 0; y < 2; y++) k.set(x, y, z, axis(log, Direction.Axis.Z));
        k.job(sx0 + 1, 0, sz0 + 1, B("fletching_table"), "fletcher", sx0 + 1, sz0);
        k.set(sx1 - 1, 0, sz0 + 1, B("lantern"));
        // log piles in the yard: pyramids of trunks
        for (int pile = 0; pile < 2; pile++) {
            int pz = 2 + pile * 3, px0 = pile == 0 ? 1 : 6, len = 4;
            for (int i = 0; i < len; i++) {
                k.set(px0 + i, 0, pz, axis(log, Direction.Axis.X));
                k.set(px0 + i, 0, pz + 1, axis(log, Direction.Axis.X));
                if (i < len - 1) k.set(px0 + i, 1, pz, axis(log, Direction.Axis.X));
            }
        }
        // sawhorse, chopping block, cart of planks
        k.set(2, 0, 8 - 4, Blocks.AIR.defaultBlockState());
        int cx = w / 2;
        k.set(cx, 0, 1, B("stripped_" + Kit.Style.logOf(k.p.wood())));
        k.set(cx + 2, 0, 1, st.fence); k.set(cx + 2, 0, 2, st.fence); k.set(cx + 2, 1, 1, axis(log, Direction.Axis.Z)); k.set(cx + 2, 1, 2, axis(log, Direction.Axis.Z));
        k.set(1, 0, 1, B(k.p.wood() + "_planks")); k.set(1, 1, 1, bottom(st.woodSlab));
        k.flush();
    }

    // ================================================================================================= kilns

    static void kiln(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, cx = w / 2, cz = d / 2;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, B(k.chance(0.3) ? "gravel" : "coarse_dirt"));
        boolean charcoal = k.p.wooded() && k.chance(0.5) || k.p.cold() && k.chance(0.3);
        if (charcoal) {
            // charcoal clamp: a turf-covered mound smoking from its crown and vents
            for (int x = 0; x < w; x++)
                for (int z = 1; z < d; z++) {
                    double r = Math.hypot(x - cx, z - cz);
                    int hgt = (int) Math.floor(3.2 - r);
                    for (int y = 0; y < hgt; y++) k.set(x, y, z, B(y == hgt - 1 ? (k.h(x, y, z) < 0.5 ? "coarse_dirt" : "podzol") : "dirt"));
                }
            k.set(cx, 3, cz, B("campfire"));
            k.set(cx + 2, 1, cz, B("campfire"));
            k.set(cx - 2, 1, cz, B("campfire"));
            BlockState log = B(Kit.Style.logOf(k.p.wood()));
            for (int x = 1; x < w - 1; x++) k.set(x, 0, 0, axis(log, Direction.Axis.X));
            k.job(0, 0, 1, B("stonecutter"), "mason", 0, 2);
            for (int y = 0; y < 2; y++) k.set(w - 1, y, 1, axis(log, Direction.Axis.Y));
        } else {
            // bottle kiln of brick: round, tapering into a chimney; firing mouth to the front
            BlockState brick = B(k.p.arid() ? "mud_bricks" : k.pick("bricks", "bricks", "stone_bricks"));
            for (int y = 0; y <= 8; y++) {
                double ro = y <= 3 ? 2.6 : y <= 5 ? 1.9 : 1.2, ri = y <= 3 ? 1.5 : y <= 5 ? 0.9 : 0.4;
                for (int x = 0; x < w; x++)
                    for (int z = 0; z < d; z++) {
                        double r = Math.hypot(x - cx, z - cz);
                        if (r <= ro && r > ri) k.set(x, y, z, brick);
                        else if (r <= ri && y <= 8) k.set(x, y, z, Blocks.AIR.defaultBlockState());
                    }
            }
            k.set(cx, 8, cz, B("campfire"));
            k.air(cx, 0, cz - 2, cx, 1, cz - 2);
            k.set(cx, 0, cz - 1, lit(facing(B("furnace"), Direction.NORTH)));
            k.set(cx, -1, cz, B("magma_block").isAir() ? brick : brick);
            k.job(cx - 2, 0, 0, B("stonecutter"), "mason", cx - 1, 0);
            // wares drying outside: pots, bricks, clay
            k.set(cx + 2, 0, 0, B("decorated_pot"));
            k.set(cx + 3, 0, 0, B("decorated_pot"));
            k.set(0, 0, d - 1, B("clay"));
            k.set(1, 0, d - 1, B("bricks"));
            k.set(w - 1, 0, d - 1, B("flower_pot"));
            k.set(0, 0, cz, facing(B("barrel"), Direction.UP));
        }
        k.flush();
    }

    // ================================================================================================= granary

    static void granary(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, x0 = 1, z0 = 1, x1 = w - 2, z1 = d - 2;
        // staddle stones: stone posts with caps, the floor on top
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) k.set(x, -1, z, B("gravel"));
        for (int x = x0; x <= x1; x += Math.max(1, (x1 - x0) / 2))
            for (int z = z0; z <= z1; z += Math.max(1, (z1 - z0) / 2)) k.set(x, 0, z, st.baseWall);
        k.floor(x0, z0, x1, z1, 1, st.floor);
        k.beams(x0, z0, x1, z1, 1, st.beam);
        k.walls(x0, z0, x1, z1, 2, 4, st.infill, st.post, 3);
        k.beams(x0, z0, x1, z1, 4, st.beam);
        k.roof(0, 0, w - 1, d - 1, 5, k.chance(0.5) ? Kit.HIP : Kit.GABLE_X, Math.max(3, st.pitch2), st.roof);
        k.gables(x0, z0, x1, z1, 5, st.infill, st.infillSlab);
        int dx = (x0 + x1) / 2;
        k.door(dx, 2, z0, Direction.NORTH, st.door);
        k.set(dx - 1, 0, 0, stair(st.woodStair, Direction.EAST, false));
        k.set(dx, 1, 0, st.floor);
        k.air(dx, 2, 0, dx, 3, 0);
        k.air(dx, 0, 0, dx, 0, 0);
        k.set(dx, 0, 0, st.fence);
        // vents
        k.set(x0, 3, (z0 + z1) / 2, facing(st.shutter, Direction.WEST));
        k.set(x1, 3, (z0 + z1) / 2, facing(st.shutter, Direction.EAST));
        // grain: sacks (wool), hay, barrels; the farmer's composter
        for (int x = x0 + 1; x <= x1 - 1; x++)
            for (int z = z0 + 2; z <= z1 - 1; z++) {
                if (x == dx && z <= z0 + 2) continue;
                double q = k.rnd();
                if (q < 0.35) { k.set(x, 2, z, B("hay_block")); if (k.chance(0.5)) k.set(x, 3, z, B("hay_block")); }
                else if (q < 0.55) k.set(x, 2, z, facing(B("barrel"), Direction.UP));
                else if (q < 0.65) k.set(x, 2, z, B(k.pick("white_wool", "brown_wool")));
            }
        k.job(x0 + 1, 2, z0 + 1, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5), "farmer", dx, z0 + 1);
        k.set(x1 - 1, 2, z0 + 1, B("lantern"));
        k.flush();
    }

    // ================================================================================================= root cellar

    static void rootCellar(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, cx = w / 2;
        // mound following the bank behind
        for (int x = 0; x < w; x++)
            for (int z = 1; z < d; z++) {
                int top = Math.max(2, Math.min(4, k.s.terrain(x, z) + 1));
                if (x == 0 || x == w - 1) top = Math.max(1, top - 1);
                for (int y = -1; y <= top; y++) k.set(x, y, z, B(y == top ? "grass_block" : "dirt"));
            }
        for (int x = 0; x < w; x++) k.set(x, -1, 0, B("grass_block"));
        // the vault: stone-lined room dug below ground
        int x0 = 1, x1 = w - 2, z0 = 1, z1 = d - 1;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            k.set(x, -2, z, st.base);
            for (int y = -1; y <= 1; y++) k.set(x, y, z, (x == x0 || x == x1 || z == z1 || y == 1) ? k.weathered(x, y, z, st.base, -1) : Blocks.AIR.defaultBlockState());
        }
        // stone front with the door, a step down
        for (int x = x0; x <= x1; x++) for (int y = -1; y <= 1; y++) k.set(x, y, z0, k.weathered(x, y, z0, st.base, -1));
        k.set(x0, 2, z0, stair(st.baseStair, Direction.EAST, false));
        k.set(x1, 2, z0, stair(st.baseStair, Direction.WEST, false));
        k.set(cx, 2, z0, bottom(st.baseSlab));
        k.door(cx, -1, z0, Direction.NORTH, st.door);
        k.set(cx, -1, 0, stair(st.baseStair, Direction.NORTH, false));
        k.set(cx, -2, 0, st.base);
        k.air(cx, 0, 0, cx, 1, 0);
        // stores
        for (int x = x0 + 1; x <= x1 - 1; x++) for (int z = z0 + 1; z <= z1 - 1; z++) {
            if (x == cx && z == z0 + 1) continue;
            k.set(x, -1, z, B(k.pick("barrel", "pumpkin", "melon", "hay_block", "barrel", "carved_pumpkin")));
            if (k.at(x, -1, z).is(Blocks.BARREL)) k.set(x, -1, z, facing(B("barrel"), Direction.UP));
        }
        k.set(x0 + 1, 0, z1 - 1, hanging(B("lantern")));
        // vent pipe on the mound
        int vy = k.s.terrain(cx, d - 2);
        k.set(cx, Math.max(3, Math.min(5, vy + 2)), d - 2, st.baseWall);
        k.flush();
    }

    // ================================================================================================= barn

    static void barn(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, x0 = 1, z0 = 1, x1 = w - 2, z1 = d - 2;
        int h = w >= 13 ? 6 : 5;
        BlockState boards = B((k.p.cold() ? "spruce" : k.pick(k.p.wood(), "spruce", "dark_oak", k.p.wood())) + "_planks");
        if (k.p.arid() && k.p.stone().equals("mud_bricks")) boards = st.infill;
        k.floor(x0, z0, x1, z1, -1, st.base);
        k.floor(x0 + 1, z0 + 1, x1 - 1, z1 - 1, -1, B(k.pick("coarse_dirt", "packed_mud", "dirt")));
        k.walls(x0, z0, x1, z1, 0, h - 1, boards, st.post, 4);
        for (int x = x0; x <= x1; x++) { k.set(x, 0, z0, k.weathered(x, 0, z0, st.base, 0)); k.set(x, 0, z1, k.weathered(x, 0, z1, st.base, 0)); }
        for (int z = z0; z <= z1; z++) { k.set(x0, 0, z, k.weathered(x0, 0, z, st.base, 0)); k.set(x1, 0, z, k.weathered(x1, 0, z, st.base, 0)); }
        k.beams(x0, z0, x1, z1, h - 1, st.beam);
        k.proudPosts(x0, z0, x1, z1, 0, h - 1, st.post, 4);
        boolean gambrel = !k.p.arid() && k.chance(0.5);
        k.roof(0, 0, w - 1, d - 1, h, gambrel ? Kit.GAMBREL_Z : Kit.GABLE_Z, gambrel ? 2 : Math.max(3, st.pitch2), st.roof);
        k.gables(x0, z0, x1, z1, h, boards, B(boards.getBlock().builtInRegistryHolder().key().identifier().getPath().replace("_planks", "_slab")));
        // big doors in the gable end (3 wide, 4 high), leaves folded back outside
        int cx = (x0 + x1) / 2;
        k.air(cx - 1, 0, z0, cx + 1, 3, z0);
        k.air(cx - 1, 0, 0, cx + 1, 3, 0);
        for (int y = 0; y <= 3; y++) {
            k.set(cx - 2, y, 0, facing(st.shutter, Direction.NORTH).trySetValue(BlockStateProperties.OPEN, true));
            k.set(cx + 2, y, 0, facing(st.shutter, Direction.NORTH).trySetValue(BlockStateProperties.OPEN, true));
        }
        k.set(cx - 1, 4, z0, axis(st.beam, Direction.Axis.X)); k.set(cx, 4, z0, axis(st.beam, Direction.Axis.X)); k.set(cx + 1, 4, z0, axis(st.beam, Direction.Axis.X));
        doorsMark(k, cx, z0);
        // back door
        k.door(cx, 0, z1, Direction.SOUTH, st.door);
        k.air(cx, 0, d - 1, cx, 1, d - 1);
        // hay loft over the back half, ladder, loft door with a hoist beam in the front gable
        int lz = z0 + (z1 - z0) / 2;
        k.floor(x0 + 1, lz, x1 - 1, z1 - 1, h - 2, st.floorUpper);
        // a walkway along the loft's front rail, from the ladder; bales behind it
        for (int x = x0 + 1; x <= x1 - 1; x++) for (int z = lz + 2; z <= z1 - 1; z++) if (k.h(x, 1, z) < 0.6) { k.set(x, h - 1, z, B("hay_block")); if (k.h(x, 2, z) < 0.4) k.set(x, h, z, B("hay_block")); }
        for (int pass = 0; pass < 2; pass++)       // no dark nooks between the bales: fill cells walled in on three sides
            for (int x = x0 + 1; x <= x1 - 1; x++) for (int z = lz + 2; z <= z1 - 1; z++) {
                if (k.drawn(x, h - 1, z) && !k.at(x, h - 1, z).isAir()) continue;
                int shut = 0;
                for (int[] o : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) { int ax = x + o[0], az = z + o[1]; if (ax <= x0 || ax >= x1 || az <= lz || az >= z1 || k.drawn(ax, h - 1, az) && !k.at(ax, h - 1, az).isAir()) shut++; }
                if (shut >= 3) k.set(x, h - 1, z, B("hay_block"));
            }
        for (int x = x0 + 1; x <= x1 - 1; x++) k.set(x, h - 1, lz, st.fence);
        k.set(x0 + 1, h - 1, lz, Blocks.AIR.defaultBlockState());
        for (int y = 0; y < h - 1; y++) k.set(x0 + 1, y, lz, B("ladder").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        k.set(x0 + 1, h - 2, lz, B("ladder").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        int gy = h + 1;
        k.air(cx, gy, z0, cx, gy + 1, z0);
        k.set(cx, gy + 2, z0 - 1, axis(st.beam, Direction.Axis.Z));
        k.set(cx, gy + 1, z0 - 1, st.chain);
        // stalls along the sides of the front half, hay, trough, cows
        for (int z = z0 + 1; z < lz; z++) {
            boolean div = (z - z0) % 3 == 0;
            for (int x : new int[]{x0 + 1, x0 + 2, x1 - 1, x1 - 2}) if (div && k.free(x, 0, z)) k.set(x, 0, z, st.fence);
            if (!div) { if (k.free(x0 + 1, 0, z) && k.chance(0.5)) k.set(x0 + 1, 0, z, B("hay_block")); if (k.free(x1 - 1, 0, z) && k.chance(0.3)) k.set(x1 - 1, 0, z, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3)); }
        }
        for (int z = lz + 1; z < z1; z++) for (int x : new int[]{x0 + 1, x1 - 1}) if (k.free(x, 0, z) && k.chance(0.5)) k.set(x, 0, z, k.chance(0.5) ? B("hay_block") : facing(B("barrel"), Direction.UP));
        k.job(x1 - 1, 0, lz + 1, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 4), "farmer", x1 - 2, lz + 1);
        int cows = 1 + k.r.nextInt(2);
        for (int i = 0; i < cows; i++) k.animal(x0 + 2 + i * 2, 0, z0 + 2 + i, k.chance(0.7) ? "cow" : "sheep");
        // light
        for (int z = z0 + 2; z < z1; z += 4) { k.lamp(cx, 0, z, z >= lz ? h - 2 : Integer.MAX_VALUE); }
        k.torch(x0 + 1, 2, z0 + 2, Direction.EAST);
        k.torch(x1 - 1, 2, z0 + 2, Direction.WEST);
        k.torch(cx, h, z1 - 1, Direction.NORTH);
        k.set(x1 - 1, h - 1, lz + 1, B("lantern"));
        k.set(x0 + 2, h - 1, z1 - 1, B("lantern"));
        k.set(cx, h - 1, z1 - 1, B("lantern"));
        k.yardClutter(x0, z0, x1, z1, 0.25);
        k.flush();
    }

    private static void doorsMark(Kit k, int cx, int z0) {
        k.doors.add(new int[]{cx, 0, z0, Direction.NORTH.get2DDataValue()});
    }

    // ================================================================================================= stable

    static void stable(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, x0 = 1, z0 = 1, x1 = w - 2, z1 = d - 2;
        int h = 4;
        k.floor(x0, z0, x1, z1, -1, st.base);
        k.floor(x0 + 1, z0 + 1, x1 - 1, z1 - 1, -1, B("coarse_dirt"));
        k.walls(x0, z0, x1, z1, 0, h - 1, st.infill, st.post, 3);
        for (int x = x0; x <= x1; x++) { k.set(x, 0, z0, k.weathered(x, 0, z0, st.base, 0)); k.set(x, 0, z1, k.weathered(x, 0, z1, st.base, 0)); }
        for (int z = z0; z <= z1; z++) { k.set(x0, 0, z, k.weathered(x0, 0, z, st.base, 0)); k.set(x1, 0, z, k.weathered(x1, 0, z, st.base, 0)); }
        k.beams(x0, z0, x1, z1, h - 1, st.beam);
        k.proudPosts(x0, z0, x1, z1, 0, h - 1, st.post, 3);
        k.roof(0, 0, w - 1, d - 1, h, Kit.GABLE_Z, Math.max(3, st.pitch2), st.roof);
        k.gables(x0, z0, x1, z1, h, st.infill, st.infillSlab);
        // wide entrance to the aisle
        int ax = x0 + 2;
        k.air(ax - 1, 0, z0, ax, 2, z0);
        k.air(ax - 1, 0, 0, ax, 2, 0);
        k.doors.add(new int[]{ax, 0, z0, Direction.NORTH.get2DDataValue()});
        // stalls on the right: fence partitions, gates to the aisle, hay racks, water
        int sx0 = ax + 1;
        int stalls = 0;
        for (int z = z0 + 1; z <= z1 - 1; z++) {
            boolean div = (z - z0) % 3 == 0;
            if (div) for (int x = sx0; x <= x1 - 1; x++) k.set(x, 0, z, st.fence);
            else {
                k.set(sx0, 0, z, (z - z0) % 3 == 1 ? st.gate.trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST) : st.fence);
                if ((z - z0) % 3 == 2) {
                    k.set(x1 - 1, 0, z, B("hay_block"));
                    k.set(x1 - 1, 1, z, st.fence);
                    stalls++;
                    if (k.s.settlementSize() >= 12 && k.chance(0.75)) k.animal(sx0 + 1, 0, z - 1, k.chance(0.85) ? "horse" : "donkey");
                }
                if ((z - z0) % 3 == 1) k.set(x1 - 1, 0, z, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
            }
        }
        // tack corner: saddle rack (barrels), loom for the harness maker
        k.job(x0 + 1, 0, z1 - 1, facing(B("loom"), Direction.EAST), "shepherd", x0 + 1, z1 - 2);
        k.set(x0 + 1, 0, z0 + 2, facing(B("barrel"), Direction.UP));
        k.set(x0 + 1, 1, z0 + 2, B("lantern"));
        for (int z = z0 + 3; z < z1 - 1; z += 3) k.torch(x0 + 1, 2, z, Direction.EAST);
        k.window(x1, 1, z0 + 2, Direction.EAST, 1, true, false);
        k.window(x0, 1, z0 + 4, Direction.WEST, 1, true, false);
        k.yardClutter(x0, z0, x1, z1, 0.3);
        k.flush();
    }

    // ================================================================================================= coop

    static void coop(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d;
        // fenced run on three sides, open to the front
        for (int x = 0; x < w; x++) k.set(x, 0, d - 1, st.fence);
        for (int z = 1; z < d; z++) { k.set(0, 0, z, st.fence); k.set(w - 1, 0, z, st.fence); }
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, B(((x + z) & 1) == 0 ? "coarse_dirt" : "dirt"));
        // the hen house, raised on posts, a ramp up
        int x0 = 1, x1 = w - 2, z0 = 1, z1 = d - 2;
        for (int[] q : new int[][]{{x0, z0}, {x1, z0}, {x0, z1}, {x1, z1}}) k.set(q[0], 0, q[1], st.post);
        k.floor(x0, z0, x1, z1, 1, st.floor);
        k.walls(x0, z0, x1, z1, 2, 2, st.infill, st.post, 0);
        k.roof(x0 - 1, z0 - 1, x1 + 1, z1 + 1, 3, Kit.GABLE_X, 2, st.roof);
        k.gables(x0, z0, x1, z1, 3, st.infill, st.infillSlab);
        k.set((x0 + x1) / 2, 2, z0, Blocks.AIR.defaultBlockState());
        k.set((x0 + x1) / 2, 0, z0 - 1 + 1 - 1 + 0, Blocks.AIR.defaultBlockState());
        k.set((x0 + x1) / 2, 1, 0, bottom(st.woodSlab));
        k.set(x0 + 1, 2, z1, B("hay_block").isAir() ? st.infill : st.infill);
        k.set((x0 + x1) / 2, 2, (z0 + z1) / 2, B("hay_block"));
        k.job(x1, 0, 0, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 2), "farmer", x1 - 1, 0);
        k.set(x0, 0, 0, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 2));
        int hens = 2 + k.r.nextInt(3);
        for (int i = 0; i < hens; i++) k.animal(i % 2 == 0 ? x0 + 1 : x1 - 1 + 0, 0, z0 + (i / 2) % Math.max(1, z1 - z0), "chicken");
        k.set((x0 + x1) / 2, 0, z1, B("lantern"));
        k.flush();
    }

    // ================================================================================================= watermill

    static void watermill(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, x0 = 1, z0 = 1, x1 = w - 2, z1 = d - 3;
        int h1 = 4, h2 = 3;
        // ground floor stone, upper floor timber, roof
        k.floor(x0, z0, x1, z1, -1, st.base);
        k.floor(x0 + 1, z0 + 1, x1 - 1, z1 - 1, -1, st.floor);
        k.masonryWalls(x0, z0, x1, z1, 0, h1 - 1, st.base, null);
        k.floor(x0 + 1, z0 + 1, x1 - 1, z1 - 1, h1, st.floorUpper);
        k.beams(x0, z0, x1, z1, h1, st.beam);
        k.walls(x0, z0, x1, z1, h1 + 1, h1 + h2, st.infillUpper, st.post, 3);
        k.proudPosts(x0, z0, x1, z1, h1 + 1, h1 + h2, st.post, 3);
        k.roof(0, 0, w - 1, z1 + 1, h1 + h2 + 1, Kit.GABLE_X, st.pitch2, st.roof);
        k.gables(x0, z0, x1, z1, h1 + h2 + 1, st.infillUpper, st.infillSlab);
        int cx = (x0 + x1) / 2;
        k.door(cx, 0, z0, Direction.NORTH, st.door);
        k.air(cx, 0, 0, cx, 1, 0);
        k.window(x0 + 1, 1, z0, Direction.NORTH, 2, false, true);
        k.window(x1 - 1, 1, z0, Direction.NORTH, 2, false, true);
        k.window(x0, h1 + 2, (z0 + z1) / 2, Direction.WEST, 1, true, false);
        k.window(x1, h1 + 2, (z0 + z1) / 2, Direction.EAST, 1, true, false);
        // the race behind the mill: stone trough with water, the wheel turning in it
        int rz = d - 2, ez = d - 1, axleY = 1, R = 3;
        for (int x = 0; x < w; x++) {
            k.set(x, -4, rz, st.base);
            for (int y = -3; y <= -1; y++) k.set(x, y, rz, (x == 0 || x == w - 1) ? st.base : B("water"));
            for (int y = -4; y <= 0; y++) k.set(x, y, ez, k.weathered(x, y, ez, st.base, -4));
            k.set(x, 0, rz, Blocks.AIR.defaultBlockState());
        }
        k.set(0, 0, rz, st.base); k.set(w - 1, 0, rz, st.base);
        BlockState rim = B("stripped_" + Kit.Style.logOf(k.p.wood().equals("bamboo") ? "oak" : k.p.wood()));
        for (int x = cx - R; x <= cx + R; x++)
            for (int y = axleY - R; y <= axleY + R; y++) {
                double r = Math.hypot(x - cx, y - axleY);
                if (r > R + 0.5) continue;
                boolean ring = r > R - 0.6;
                boolean spoke = x == cx || y == axleY;
                if (ring) k.set(x, y, rz, axis(rim, Math.abs(x - cx) > Math.abs(y - axleY) ? Direction.Axis.Y : Direction.Axis.X));
                else if (spoke) k.set(x, y, rz, B(k.p.wood() + "_fence").isAir() ? st.fence : st.fence);
            }
        k.set(cx, axleY, rz, axis(B(Kit.Style.logOf(k.p.wood().equals("bamboo") ? "oak" : k.p.wood())), Direction.Axis.Z));
        k.set(cx, axleY, z1, axis(B(Kit.Style.logOf(k.p.wood().equals("bamboo") ? "oak" : k.p.wood())), Direction.Axis.Z));
        // inside: the gearing and millstones, sacks, the miller's bed and job
        k.set(cx, axleY, z1 - 1, axis(B(Kit.Style.logOf(k.p.wood().equals("bamboo") ? "oak" : k.p.wood())), Direction.Axis.Z));
        k.set(cx, 0, z1 - 2, B("smooth_stone"));
        k.set(cx, 1, z1 - 2, bottom(B("smooth_stone_slab")));
        k.set(cx, 2, z1 - 2, B("hopper"));
        k.set(cx, 3, z1 - 2, st.beam);
        k.job(x1 - 1, 0, z0 + 1, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5), "farmer", x1 - 2, z0 + 1);
        k.set(x0 + 1, 0, z1 - 1, B("white_wool"));
        k.set(x0 + 1, 1, z1 - 1, B("white_wool"));
        k.set(x0 + 2, 0, z1 - 1, facing(B("barrel"), Direction.UP));
        k.bed(x1 - 1, 0, z1 - 2, Direction.SOUTH);
        k.lamp(cx - 1, 0, z0 + 1, h1);
        k.lamp(cx + 1, 0, z1 - 1, h1);
        // ladder to the loft, sacks and hay upstairs
        for (int y = 0; y < h1; y++) k.set(x0 + 1, y, z0 + 1, B("ladder").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        k.set(x0 + 1, h1, z0 + 1, B("ladder").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        for (int x = x0 + 2; x <= x1 - 1; x++) if (k.chance(0.5)) k.set(x, h1 + 1, z1 - 1, B(k.pick("hay_block", "white_wool", "barrel")));
        k.torch(cx, h1 + 2, z1 - 1, Direction.NORTH);
        k.flush();
    }

    // ================================================================================================= windmill

    static void windmill(Kit k) {
        Kit.Style st = k.st;
        int w = k.w, d = k.d, x0 = 1, z0 = 1, x1 = w - 2, z1 = d - 2;
        int cx = (x0 + x1) / 2, cz = (z0 + z1) / 2;
        int hs = 5, ht = 9;
        boolean stoneTower = !k.p.wooded() || k.chance(0.4);
        // octagonal tower: corners cut, stone below, timber or stone above
        k.floor(x0, z0, x1, z1, -1, st.base);
        for (int y = 0; y <= ht; y++)
            for (int x = x0; x <= x1; x++)
                for (int z = z0; z <= z1; z++) {
                    boolean corner = (x == x0 || x == x1) && (z == z0 || z == z1);
                    boolean edge = x == x0 || x == x1 || z == z0 || z == z1;
                    boolean innerCorner = (x == x0 + 1 || x == x1 - 1) && (z == z0 + 1 || z == z1 - 1);
                    if (corner) continue;
                    if (edge || innerCorner && false) k.set(x, y, z, y < hs || stoneTower ? k.weathered(x, y, z, st.base, 0) : (y == hs ? axis(st.beam, Direction.Axis.X) : st.infill));
                }
        for (int[] q : new int[][]{{x0 + 1, z0 + 1}, {x1 - 1, z0 + 1}, {x0 + 1, z1 - 1}, {x1 - 1, z1 - 1}}) for (int y = 0; y <= ht; y++) k.set(q[0], y, q[1], y < hs || stoneTower ? st.base : st.post);
        k.floor(x0 + 1, z0 + 1, x1 - 1, z1 - 1, hs, st.floorUpper);
        // cap: a hipped slab roof turning on the tower
        k.roof(x0 - 1, z0 - 1, x1 + 1, z1 + 1, ht + 1, Kit.HIP, 4, st.roof);
        k.door(cx, 0, z0, Direction.NORTH, st.door);
        k.air(cx, 0, 0, cx, 1, 0);
        k.window(x0, 2, cz, Direction.WEST, 1, false, false);
        k.window(x1, 2, cz, Direction.EAST, 1, false, false);
        k.window(x1, 7, cz, Direction.EAST, 1, false, false);
        k.window(cx, 7, z1, Direction.SOUTH, 1, false, false);
        // sails on the front: four stocks with cloth, hub on the windshaft
        int hub = ht - 1;
        k.set(cx, hub, z0, axis(st.beam, Direction.Axis.Z));
        k.set(cx, hub, 0, axis(B(Kit.Style.logOf("oak")), Direction.Axis.Z));
        BlockState cloth = B(k.chance(0.7) ? "white_wool" : "light_gray_wool");
        int L = 4;
        int[][] arms = {{0, 1, 1, 0}, {1, 0, 0, -1}, {0, -1, -1, 0}, {-1, 0, 0, 1}};   // dx, dy, cloth dx, cloth dy
        for (int[] a : arms) {
            for (int i = 1; i <= L; i++) {
                int x = cx + a[0] * i, y = hub + a[1] * i;
                k.set(x, y, 0, axis(B("stripped_spruce_log"), a[0] != 0 ? Direction.Axis.X : Direction.Axis.Y));
                if (i >= 2) k.set(x + a[2], y + a[3], 0, cloth);
            }
        }
        // inside: millstones, sacks, the miller's bed, ladder, job
        k.set(cx, 0, cz, B("smooth_stone"));
        k.set(cx, 1, cz, bottom(B("smooth_stone_slab")));
        for (int y = 2; y < hs; y++) k.set(cx, y, cz, axis(st.beam, Direction.Axis.Y));
        k.bed(x1 - 1, 0, cz, Direction.SOUTH);
        k.set(x0 + 1, 0, cz + 1, B("white_wool"));
        k.job(x0 + 1, 0, cz - 1, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6), "farmer", x0 + 1, cz);
        k.torch(x0 + 1, 2, cz, Direction.EAST);
        for (int y = 0; y < hs; y++) k.set(cx + 1, y, z1 - 1, B("ladder").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        k.set(cx + 1, hs, z1 - 1, B("ladder").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        k.lamp(cx, 0, z0 + 1, hs);
        k.torch(cx - 1, hs + 2, z1 - 1, Direction.NORTH);
        k.torch(cx, 1, z1 - 1, Direction.NORTH);
        k.set(cx - 1, hs + 1, z1 - 1, B("hay_block"));
        k.flush();
    }

    // ================================================================================================= street furniture

    static void stall(Kit k) {
        Kit.Style st = k.st;
        for (int[] q : new int[][]{{0, 0}, {2, 0}, {0, 2}, {2, 2}}) { k.set(q[0], 0, q[1], st.fence); k.set(q[0], 1, q[1], st.fence); }
        String a = k.pick("red", "white", "yellow", "blue", "green", "orange", "brown"), b = k.pick("white", "yellow", "light_gray");
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) k.set(x, 2, z, B(((x + z) & 1) == 0 ? a + "_wool" : b + "_wool"));
        k.set(1, 3, 1, bottom(B(a + "_wool").isAir() ? st.woodSlab : st.woodSlab));
        // the counter and wares
        String[] wares = {"melon", "pumpkin", "hay_block", "barrel", "decorated_pot", "composter", "bee_nest", "cake"};
        k.set(1, 0, 0, stair(st.woodStair, Direction.SOUTH, true));
        BlockState ware = B(k.pick(wares));
        if (ware.is(Blocks.CAKE)) { k.set(0, 0, 1, facing(B("barrel"), Direction.UP)); k.set(0, 1, 1, ware); }
        else k.set(0, 0, 1, ware.is(Blocks.BARREL) ? facing(ware, Direction.UP) : ware);
        k.set(2, 0, 1, B(k.pick(wares)).is(Blocks.CAKE) ? B("melon") : B(k.pick("pumpkin", "melon", "hay_block", "chest")));
        k.set(1, 1, 0, B(k.pick("flower_pot", "candle", "lantern")));
        if (k.at(1, 1, 0).is(Blocks.CANDLE)) k.set(1, 1, 0, B("lantern"));
        k.flush();
    }

    static void well(Kit k) {
        Kit.Style st = k.st;
        for (int x = 0; x < 3; x++)
            for (int z = 0; z < 3; z++) {
                boolean mid = x == 1 && z == 1;
                for (int y = -5; y <= -1; y++) k.set(x, y, z, mid ? (y == -5 ? st.base : B("water")) : k.weathered(x, y, z, st.base, -5));
                if (!mid) k.set(x, 0, z, (x == 1 || z == 1) ? stair(st.baseStair, x == 1 ? (z == 0 ? Direction.NORTH : Direction.SOUTH) : (x == 0 ? Direction.WEST : Direction.EAST), false) : st.baseWall);
            }
        k.set(1, 0, 1, Blocks.AIR.defaultBlockState());
        for (int y = 1; y <= 2; y++) { k.set(0, y, 1, st.fence); k.set(2, y, 1, st.fence); }
        k.set(0, 0, 1, k.st.baseWall); k.set(2, 0, 1, k.st.baseWall);
        k.set(1, 2, 1, axis(st.beam, Direction.Axis.X));
        k.set(1, 1, 1, st.chain);
        k.roof(0, 0, 2, 2, 3, Kit.GABLE_X, 2, st.roof);
        k.set(0, 3, 1, top(st.roof.slab()));
        k.set(2, 3, 1, top(st.roof.slab()));
        k.flush();
    }
}
