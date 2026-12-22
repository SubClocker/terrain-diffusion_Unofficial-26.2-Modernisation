package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;

/**
 * Placeholder buildings: a plain box per type with the reserved footprint, timber walls on log corner posts (masonry
 * ground floor for two-storey houses), a door in the middle of the street front, windows, a gabled roof of stairs with
 * a slab ridge, beds and the type's job-site blocks. Wells, stalls and windmills get their own simple shapes. They
 * exist so the settlement layer is complete and testable; the real designs replace them per type.
 */
public final class PlaceholderDesigns implements BuildingDesign {
    public static final PlaceholderDesigns INSTANCE = new PlaceholderDesigns();

    private PlaceholderDesigns() {
    }

    @Override
    public void build(BuildingSite s, BuildingCanvas c) {
        switch (s.type()) {
            case WELL -> well(s, c);
            case MARKET_STALL -> stall(s, c);
            case WINDMILL -> { box(s, c, 9, false); sails(s, c); }
            case ROOT_CELLAR -> cellar(s, c);
            case WOODCUTTER_YARD -> yard(s, c);
            case MARKET_HALL, CART_SHED, WASH_HOUSE -> open(s, c);
            default -> box(s, c, wallHeight(s.type()), s.type() == BuildingType.HOUSE_TALL || s.type() == BuildingType.CHURCH);
        }
    }

    /** A roof on posts, open on every side. */
    private static void open(BuildingSite s, BuildingCanvas c) {
        int w = s.width(), d = s.depth(), h = 4;
        for (int z = 0; z < d; z += Math.max(1, (d - 1) / 3))
            for (int x = 0; x < w; x += w - 1) c.fill(x, 0, z, x, h - 1, z, s.palette().log());
        c.fill(0, -1, 0, w - 1, -1, d - 1, s.palette().rubble());
        roof(s, c, h);
        c.set(w / 2, h, d / 2, Blocks.LANTERN.defaultBlockState().setValue(net.minecraft.world.level.block.LanternBlock.HANGING, true));
    }

    private static int wallHeight(BuildingType t) {
        return switch (t) {
            case HOUSE_TALL, ROW_HOUSE, SHOP_HOUSE, INN -> 7;
            case TOWER_HOUSE -> 12;
            case CHURCH -> 8;
            case BARN, VILLAGE_HALL -> 6;
            case COOP, SMOKEHOUSE, HUT, SHED -> 3;
            default -> 4;
        };
    }

    /** A walled box with a door, windows, a gabled roof, beds and job sites. */
    private static void box(BuildingSite s, BuildingCanvas c, int h, boolean masonryBase) {
        Palette p = s.palette();
        int w = s.width(), d = s.depth();
        boolean craft = s.type() == BuildingType.SMITHY || s.type() == BuildingType.KILN || s.type() == BuildingType.BAKEHOUSE;
        c.fill(0, -1, 0, w - 1, -1, d - 1, craft ? p.masonry() : p.planks());
        for (int y = 0; y < h; y++)
            for (int z = 0; z < d; z++)
                for (int x = 0; x < w; x++) {
                    boolean edgeX = x == 0 || x == w - 1, edgeZ = z == 0 || z == d - 1;
                    if (!edgeX && !edgeZ) continue;
                    BlockState wall = (masonryBase && y < 3) || (s.type() == BuildingType.CHURCH) ? p.masonry() : p.planks();
                    c.set(x, y, z, edgeX && edgeZ ? p.log() : wall);
                }
        // windows on every second column of each wall, at eye level
        for (int x = 2; x < w - 2; x += 2) {
            c.set(x, 1, 0, p.window());
            c.set(x, 1, d - 1, p.window());
        }
        for (int z = 2; z < d - 2; z += 2) {
            c.set(0, 1, z, p.window());
            c.set(w - 1, 1, z, p.window());
        }
        // door in the middle of the front
        int dx = w / 2;
        BlockState door = p.door().setValue(DoorBlock.FACING, Direction.NORTH);
        c.set(dx, 0, 0, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        c.set(dx, 1, 0, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        c.doorAt(dx, -1, BuildingCatalogue.DOOR_FRONT);
        roof(s, c, h);
        interior(s, c, h);
        if (s.type() == BuildingType.CHURCH) tower(s, c, h);
    }

    /** Gabled roof over the footprint, ridge along the front (local x), stairs on both slopes, slab ridge. */
    private static void roof(BuildingSite s, BuildingCanvas c, int h) {
        Palette p = s.palette();
        int w = s.width(), d = s.depth();
        BlockState north = p.roofStairs().setValue(StairBlock.FACING, Direction.SOUTH);
        BlockState south = p.roofStairs().setValue(StairBlock.FACING, Direction.NORTH);
        int k = 0;
        for (; k < d / 2; k++) {
            int y = h + k;
            for (int x = 0; x < w; x++) {
                c.set(x, y, k, north);
                c.set(x, y, d - 1 - k, south);
            }
            // gable ends
            for (int z = k + 1; z < d - 1 - k; z++) {
                c.set(0, y, z, p.planks());
                c.set(w - 1, y, z, p.planks());
            }
        }
        if (d % 2 == 1) for (int x = 0; x < w; x++) c.set(x, h + k, k, p.roofSlab().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
    }

    private static void interior(BuildingSite s, BuildingCanvas c, int h) {
        BuildingType t = s.type();
        int w = s.width(), d = s.depth();
        int beds = t.beds(s.variant());
        BlockState bed = Blocks.BED.asList().get(bedColour(s.seed()).getId()).defaultBlockState();
        for (int i = 0; i < beds; i++) {
            int x = 1 + (i * 2) % Math.max(1, w - 2);
            if (x >= w - 1) x = w - 2;
            c.bed(x, 0, d - 3, Direction.SOUTH, bed);
        }
        int mx = w / 2, mz = Math.max(1, d / 2);
        switch (t) {
            case SMITHY -> { c.workstation(1, 0, 1, Blocks.BLAST_FURNACE.defaultBlockState(), "armorer");
                c.workstation(w - 2, 0, 1, Blocks.SMITHING_TABLE.defaultBlockState(), "toolsmith");
                c.workstation(mx, 0, d - 2, Blocks.GRINDSTONE.defaultBlockState(), "weaponsmith"); }
            case BAKEHOUSE, SMOKEHOUSE -> c.workstation(mx, 0, d - 2, Blocks.SMOKER.defaultBlockState(), "butcher");
            case TANNERY -> c.workstation(mx, 0, d - 2, Blocks.CAULDRON.defaultBlockState(), "leatherworker");
            case KILN -> c.workstation(mx, 0, d - 2, Blocks.STONECUTTER.defaultBlockState(), "mason");
            case CHURCH, CHAPEL, WAYSIDE_CHAPEL -> c.workstation(mx, 0, d - 2, Blocks.BREWING_STAND.defaultBlockState(), "cleric");
            case VILLAGE_HALL -> { c.workstation(2, 0, d - 2, Blocks.LECTERN.defaultBlockState(), "librarian");
                c.workstation(w - 3, 0, d - 2, Blocks.CARTOGRAPHY_TABLE.defaultBlockState(), "cartographer"); }
            case TAVERN -> c.workstation(1, 0, mz, Blocks.BARREL.defaultBlockState(), "fisherman");
            case GRANARY, BARN, COOP, WATERMILL, WINDMILL, FARMHOUSE ->
                    c.workstation(w - 2, 0, 1, Blocks.COMPOSTER.defaultBlockState(), "farmer");
            case STABLE -> { c.set(1, 0, mz, Blocks.HAY_BLOCK.defaultBlockState());
                c.workstation(w - 2, 0, d - 2, Blocks.LOOM.defaultBlockState(), "shepherd"); }
            case HOUSE, HOUSE_TALL -> {
                if ((s.seed() & 7) == 0) c.workstation(w - 2, 0, 1, Blocks.LOOM.defaultBlockState(), "shepherd");
                c.set(1, 0, 1, Blocks.CRAFTING_TABLE.defaultBlockState());
            }
            default -> { }
        }
        c.set(mx, h - 1, mz, Blocks.LANTERN.defaultBlockState().setValue(net.minecraft.world.level.block.LanternBlock.HANGING, true));
    }

    private static void tower(BuildingSite s, BuildingCanvas c, int h) {
        Palette p = s.palette();
        int w = s.width(), tw = 5, x0 = (w - tw) / 2;
        int top = h + s.depth() / 2 + 5;
        for (int y = h; y < top; y++)
            for (int z = 0; z < tw; z++)
                for (int x = x0; x < x0 + tw; x++) {
                    boolean edge = x == x0 || x == x0 + tw - 1 || z == 0 || z == tw - 1;
                    c.set(x, y, z, edge ? p.masonry() : Blocks.AIR.defaultBlockState());
                }
        c.fill(x0, top, 0, x0 + tw - 1, top, tw - 1, p.masonrySlab());
    }

    private static void well(BuildingSite s, BuildingCanvas c) {
        Palette p = s.palette();
        for (int z = 0; z < 3; z++)
            for (int x = 0; x < 3; x++) {
                boolean mid = x == 1 && z == 1;
                for (int y = -4; y <= -1; y++) c.set(x, y, z, mid ? Blocks.WATER.defaultBlockState() : p.masonry());
                if (!mid) c.set(x, 0, z, p.masonryWall());
            }
        c.set(0, 1, 0, p.fence()); c.set(2, 1, 2, p.fence()); c.set(0, 1, 2, p.fence()); c.set(2, 1, 0, p.fence());
        c.fill(0, 2, 0, 2, 2, 2, p.roofSlab());
    }

    private static void stall(BuildingSite s, BuildingCanvas c) {
        Palette p = s.palette();
        c.set(0, 0, 0, p.fence()); c.set(2, 0, 0, p.fence()); c.set(0, 0, 2, p.fence()); c.set(2, 0, 2, p.fence());
        c.set(0, 1, 0, p.fence()); c.set(2, 1, 0, p.fence()); c.set(0, 1, 2, p.fence()); c.set(2, 1, 2, p.fence());
        BlockState wool = Blocks.WOOL.asList().get((int) Math.floorMod(s.seed() >> 8, 16L)).defaultBlockState();
        c.fill(0, 2, 0, 2, 2, 2, wool);
        c.set(1, 0, 1, Blocks.BARREL.defaultBlockState());
    }

    private static void cellar(BuildingSite s, BuildingCanvas c) {
        Palette p = s.palette();
        int w = s.width(), d = s.depth();
        for (int z = 0; z < d; z++)
            for (int x = 0; x < w; x++)
                for (int y = 0; y < 3; y++) {
                    boolean inside = x > 0 && x < w - 1 && z > 0 && z < d - 1 && y < 2;
                    c.set(x, y, z, inside ? Blocks.AIR.defaultBlockState() : z == 0 ? p.foundation() : Blocks.DIRT.defaultBlockState());
                }
        for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) c.set(x, 3, z, Blocks.GRASS_BLOCK.defaultBlockState());
        BlockState door = p.door().setValue(DoorBlock.FACING, Direction.NORTH);
        c.set(w / 2, 0, 0, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        c.set(w / 2, 1, 0, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        c.set(1, 0, d - 2, Blocks.BARREL.defaultBlockState());
    }

    private static void yard(BuildingSite s, BuildingCanvas c) {
        Palette p = s.palette();
        int w = s.width(), d = s.depth();
        for (int x = 0; x < w; x++) { c.set(x, 0, d - 1, p.fence()); }
        for (int z = 0; z < d; z++) { c.set(0, 0, z, p.fence()); c.set(w - 1, 0, z, p.fence()); }
        for (int x = 2; x < w - 3; x++) for (int y = 0; y < 2; y++) c.set(x, y, d - 3, p.log().setValue(
                net.minecraft.world.level.block.RotatedPillarBlock.AXIS, Direction.Axis.X));
        // the shed
        for (int x = w - 5; x < w - 1; x++) c.set(x, 3, 1, p.roofSlab());
        c.set(w - 5, 0, 1, p.fence()); c.set(w - 5, 1, 1, p.fence()); c.set(w - 5, 2, 1, p.fence());
        c.workstation(w - 3, 0, 2, Blocks.FLETCHING_TABLE.defaultBlockState(), "fletcher");
    }

    private static void sails(BuildingSite s, BuildingCanvas c) {
        int cx = s.width() / 2, hub = 12;
        for (int i = -3; i <= 3; i++) {
            c.set(cx + i, hub, 0, Blocks.WOOL.asList().get(0).defaultBlockState());
            c.set(cx, hub + i, 0, Blocks.WOOL.asList().get(0).defaultBlockState());
        }
    }

    private static DyeColor bedColour(long seed) {
        DyeColor[] c = {DyeColor.RED, DyeColor.WHITE, DyeColor.BROWN, DyeColor.GREEN, DyeColor.BLUE, DyeColor.YELLOW};
        return c[(int) Math.floorMod(seed >> 16, (long) c.length)];
    }
}
