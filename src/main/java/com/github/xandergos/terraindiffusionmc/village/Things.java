package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;

/**
 * Everything small that stands on streets, squares and roadsides, drawn into a {@link Layout}. Coordinates are those of
 * the thing's foot: {@code y} is the first free block above the ground it stands on. What it takes of the ground is
 * marked, so that two things never stand in each other.
 */
final class Things {
    private Things() {
    }

    // ================================================================================================= helpers

    static BlockState s(Block b) {
        return b.defaultBlockState();
    }

    /** The stairs that go with a slab. */
    static BlockState stairs(BlockState slab) {
        Identifier id = slab == null ? null : Identifier.withDefaultNamespace(BuiltInRegistries.BLOCK.getKey(slab.getBlock()).getPath().replace("_slab", "_stairs"));
        return id != null && BuiltInRegistries.BLOCK.containsKey(id) && BuiltInRegistries.BLOCK.getValue(id) instanceof net.minecraft.world.level.block.StairBlock ? BuiltInRegistries.BLOCK.getValue(id).defaultBlockState() : s(Blocks.COBBLESTONE_STAIRS);
    }

    /** The whole block of a kind of stairs. */
    static BlockState whole(BlockState stairs) {
        String s = BuiltInRegistries.BLOCK.getKey(stairs.getBlock()).getPath().replace("_stairs", "");
        for (String n : new String[]{s + "s", s, s + "_planks"}) {
            Identifier id = Identifier.withDefaultNamespace(n);
            if (BuiltInRegistries.BLOCK.containsKey(id)) return BuiltInRegistries.BLOCK.getValue(id).defaultBlockState();
        }
        return s(Blocks.COBBLESTONE);
    }

    static BlockState b(String name) {
        return Palette.b(name);
    }

    /** Reserves a column for a thing; street columns keep their kind. */
    static void mark(Layout l, int x, int z) {
        if (l.t.in(x, z) && l.kind[l.t.i(x, z)] == Layout.NONE) {
            l.kind[l.t.i(x, z)] = Layout.THING;
            l.lv[l.t.i(x, z)] = (short) (2 * l.t.g[l.t.i(x, z)]);
        }
        l.take(x, z);
    }

    static Direction dir(double angle) {
        double c = Math.cos(angle), s = Math.sin(angle);
        return Math.abs(c) >= Math.abs(s) ? (c > 0 ? Direction.EAST : Direction.WEST) : (s > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    /** The palette of public works: grey stone where the local rock would be too bright or too even for a street or a bridge. */
    static Palette works(Palette p) {
        boolean plain = p.rock() == Province.LIMESTONE || p.rock() == Province.VOLCANIC && !p.stone().equals("deepslate");
        return plain && !p.arid() ? new Palette(p.wood(), p.stone(), false, p.cold(), p.wooded(), Province.ORDINARY, p.tradition()) : p;
    }

    private static BlockState axis(BlockState log, Direction.Axis a) {
        return log.setValue(RotatedPillarBlock.AXIS, a);
    }

    private static double u(long seed, int a, int b) {
        return SettlementIndex.unit(SettlementIndex.mix(seed, a, b));
    }

    /** Wood that signs, doors and gates are made of in a palette. */
    private static String wood(Palette p) {
        return p.wood();
    }

    // ================================================================================================= walls

    /** A block of low dry wall, mossy here and there. */
    static BlockState wall(Palette p, long seed, int x, int z) {
        if (p.rubbleStem().equals("cobblestone") && Layout.noise(x, z, 5, seed) > 0.6) return s(Blocks.MOSSY_COBBLESTONE_WALL);
        return p.rubbleWall();
    }

    static BlockState rubble(Palette p, long seed, int x, int y, int z) {
        if (p.rubbleStem().equals("cobblestone")) {
            double n = Layout.noise(x + y * 3, z - y * 2, 4, seed);
            if (n > 0.68) return s(Blocks.MOSSY_COBBLESTONE);
            if (n < 0.16) return s(Blocks.ANDESITE);
        }
        return p.rubble();
    }

    static BlockState leaves(String name) {
        return b(name).setValue(LeavesBlock.PERSISTENT, true);
    }

    // ================================================================================================= light and seats

    /** Street lamp: 0 post with an arm, 1 post with the lantern on top, 2 stone pillar, 3 post with two arms, 4 iron post on a stone foot, 5 the same with two arms. */
    static void lamp(Layout l, int x, int z, int y, Direction toStreet, Palette p, int style) {
        Overlay o = l.o;
        switch (style) {
            case 0 -> {
                o.set(x, y, z, p.dressedWall());
                for (int k = 1; k < 5; k++) o.set(x, y + k, z, p.fence());
                int ax = x + toStreet.getStepX(), az = z + toStreet.getStepZ();
                o.set(ax, y + 4, az, p.fence());
                o.set(ax, y + 3, az, s(Blocks.LANTERN).setValue(LanternBlock.HANGING, true));
            }
            case 1 -> {
                o.set(x, y, z, p.dressedWall());
                o.set(x, y + 1, z, p.fence());
                o.set(x, y + 2, z, p.fence());
                o.set(x, y + 3, z, s(Blocks.LANTERN));
            }
            case 3, 5 -> {
                boolean iron = style == 5;
                Direction r = toStreet.getClockWise();
                o.set(x, y, z, iron ? p.dressed() : p.dressedWall());
                for (int k = 1; k < 5; k++) o.set(x, y + k, z, iron ? b("nether_brick_fence") : p.fence());
                if (iron) o.set(x, y + 1, z, p.dressedWall());
                for (int e = -1; e <= 1; e += 2) {
                    o.set(x + r.getStepX() * e, y + 4, z + r.getStepZ() * e, iron ? b("nether_brick_fence") : p.fence());
                    o.set(x + r.getStepX() * e, y + 3, z + r.getStepZ() * e, s(Blocks.LANTERN).setValue(LanternBlock.HANGING, true));
                }
            }
            case 4 -> {
                o.set(x, y, z, p.dressed());
                o.set(x, y + 1, z, p.dressedWall());
                for (int k = 2; k < 4; k++) o.set(x, y + k, z, b("nether_brick_fence"));
                o.set(x, y + 4, z, s(Blocks.LANTERN));
            }
            default -> {
                o.set(x, y, z, p.dressed());
                o.set(x, y + 1, z, p.dressedWall());
                o.set(x, y + 2, z, s(Blocks.LANTERN));
            }
        }
        mark(l, x, z);
    }

    /** Bench of {@code len} blocks along {@code along}, the sitter looking towards {@code look}. */
    static void bench(Layout l, int x, int z, int y, Direction along, Direction look, int len, Palette p, boolean stone) {
        for (int k = 0; k < len; k++) {
            int bx = x + along.getStepX() * k, bz = z + along.getStepZ() * k;
            BlockState st = stone ? p.dressedSlab() : p.woodStairs().setValue(StairBlock.FACING, look.getOpposite());
            l.o.set(bx, y, bz, st);
            mark(l, bx, bz);
        }
    }

    // ================================================================================================= water

    /** Trough of dressed stone with water, along {@code along}. */
    static void trough(Layout l, int x, int z, int y, Direction along, int len, Palette p) {
        for (int k = 0; k < len; k++) {
            int bx = x + along.getStepX() * k, bz = z + along.getStepZ() * k;
            l.o.set(bx, y, bz, s(Blocks.WATER_CAULDRON).setValue(LayeredCauldronBlock.LEVEL, 3));
            mark(l, bx, bz);
        }
    }

    /** Wall fountain: a stone stele with an arched niche, a spout and a basin before it; faces {@code f}, 3 wide, 2 deep. */
    static void wallFountain(Layout l, int x, int z, int y, Direction f, Palette p) {
        Direction r = f.getClockWise();
        BlockState d = p.dressed();
        for (int a = -1; a <= 1; a++) {
            int bx = x + r.getStepX() * a, bz = z + r.getStepZ() * a;
            for (int k = -1; k < 3; k++) l.o.set(bx, y + k, bz, a == 0 && k == 1 ? p.rubble() : d);
            l.o.set(bx, y + 3, bz, a == 0 ? d : p.dressedStairs().setValue(StairBlock.FACING, a < 0 ? r : r.getOpposite()));
            if (a == 0) l.o.set(bx, y + 4, bz, p.dressedSlab());
            mark(l, bx, bz);
            int fx = bx + f.getStepX(), fz = bz + f.getStepZ();
            l.o.set(fx, y - 1, fz, d);
            l.o.set(fx, y, fz, a == 0 ? s(Blocks.WATER_CAULDRON).setValue(LayeredCauldronBlock.LEVEL, 3) : p.dressedStairs().setValue(StairBlock.FACING, a < 0 ? r : r.getOpposite()));
            mark(l, fx, fz);
        }
        l.o.set(x + f.getStepX(), y + 1, z + f.getStepZ(), s(Blocks.TRIPWIRE_HOOK).setValue(TripWireHookBlock.FACING, f));
    }

    /** Fountain of a square: an eight-sided basin with a column; radius 2 or 3. */
    static void fountain(Layout l, int cx, int cz, int y, int r, Palette p) {
        for (int dz = -r - 1; dz <= r + 1; dz++)
            for (int dx = -r - 1; dx <= r + 1; dx++) {
                int x = cx + dx, z = cz + dz, m = Math.max(Math.abs(dx), Math.abs(dz)), s = Math.abs(dx) + Math.abs(dz);
                boolean in = m <= r && s <= r + r / 2 + 1, step = !in && m <= r + 1 && s <= r + r / 2 + 3;
                if (in) {
                    boolean rim = m == r || s == r + r / 2 + 1;
                    l.o.set(x, y - 1, z, p.dressed());
                    if (rim) l.o.set(x, y, z, p.dressed());
                    else l.o.set(x, y, z, s(Blocks.WATER));
                    mark(l, x, z);
                } else if (step) {
                    l.o.set(x, y - 1, z, p.dressed());
                    l.take(x, z);
                }
            }
        l.o.set(cx, y, cz, p.dressed());
        l.o.set(cx, y + 1, cz, p.dressedWall());
        l.o.set(cx, y + 2, cz, p.dressed());
        for (Direction d : Direction.Plane.HORIZONTAL) l.o.set(cx + d.getStepX(), y + 2, cz + d.getStepZ(), p.dressedSlab().setValue(SlabBlock.TYPE, SlabType.TOP));
        l.o.set(cx, y + 3, cz, r > 2 ? p.dressedWall() : p.dressedSlab());
        if (r > 2) l.o.set(cx, y + 4, cz, s(Blocks.LANTERN));
    }

    // ================================================================================================= street things

    static void barrels(Layout l, int x, int z, int y, Direction along, long h) {
        BlockState up = s(Blocks.BARREL).setValue(BarrelBlock.FACING, Direction.UP);
        l.o.set(x, y, z, up);
        mark(l, x, z);
        int bx = x + along.getStepX(), bz = z + along.getStepZ();
        if ((h & 1) == 0) {
            l.o.set(bx, y, bz, (h & 2) == 0 ? up : s(Blocks.BARREL).setValue(BarrelBlock.FACING, along));
            mark(l, bx, bz);
            if ((h & 4) == 0) l.o.set(x, y + 1, z, s(Blocks.BARREL).setValue(BarrelBlock.FACING, along.getClockWise()));
        }
    }

    /** A flower for the joints and meadows of a square. */
    static BlockState flower(long h) {
        return s(switch ((int) Math.floorMod(h, 9L)) {
            case 0, 1 -> Blocks.POPPY;
            case 2 -> Blocks.RED_TULIP;
            case 3 -> Blocks.PINK_TULIP;
            case 4 -> Blocks.ALLIUM;
            case 5 -> Blocks.OXEYE_DAISY;
            case 6 -> Blocks.CORNFLOWER;
            case 7 -> Blocks.AZURE_BLUET;
            default -> Blocks.DANDELION;
        });
    }

    /** Rail to tie horses to: two posts and a bar, {@code len} long. */
    static void hitching(Layout l, int x, int z, int y, Direction along, int len, Palette p) {
        for (int k = 0; k < len; k++) {
            int bx = x + along.getStepX() * k, bz = z + along.getStepZ() * k;
            l.o.set(bx, y, bz, p.fence());
            mark(l, bx, bz);
        }
    }

    /** Two-wheeled cart, its shafts towards {@code f}: 1 wide bed, 3 long; {@code broken}: a wheel off and the bed on the ground. */
    static void cart(Layout l, int x, int z, int y, Direction f, Palette p, long h, boolean broken) {
        Direction r = f.getClockWise();
        BlockState bed = p.woodSlab().setValue(SlabBlock.TYPE, broken ? SlabType.BOTTOM : SlabType.TOP);
        for (int k = 0; k < 2; k++) {
            int bx = x - f.getStepX() * k, bz = z - f.getStepZ() * k;
            l.o.set(bx, y, bz, bed);
            mark(l, bx, bz);
            if (!broken && k == 1 || !broken && (h & 3) == 0) l.o.set(bx, y + 1, bz, (h & 4) == 0 ? s(Blocks.HAY_BLOCK).setValue(RotatedPillarBlock.AXIS, r.getAxis()) : s(Blocks.BARREL).setValue(BarrelBlock.FACING, Direction.UP));
        }
        for (int side = -1; side <= 1; side += 2) {
            if (broken && side > 0) continue;
            int wx = x + r.getStepX() * side, wz = z + r.getStepZ() * side;
            l.o.set(wx, y, wz, b("dark_oak_trapdoor").setValue(TrapDoorBlock.FACING, side > 0 ? r : r.getOpposite()).setValue(TrapDoorBlock.OPEN, true));
            mark(l, wx, wz);
        }
        int sx = x + f.getStepX(), sz = z + f.getStepZ();
        l.o.set(sx, y, sz, p.fenceGate().setValue(FenceGateBlock.FACING, r).setValue(FenceGateBlock.OPEN, false));
        mark(l, sx, sz);
    }

    /** Round block of stone at a corner, a quay's edge or a gate, against wheels. */
    static void bollard(Layout l, int x, int z, int y, Palette p) {
        l.o.set(x, y, z, p.dressedWall());
        mark(l, x, z);
    }

    /** Board for notices under a little roof, 3 wide, read from {@code f}. */
    static void noticeBoard(Layout l, int x, int z, int y, Direction f, Palette p, String title) {
        Direction r = f.getClockWise();
        for (int a = -1; a <= 1; a++) {
            int bx = x + r.getStepX() * a, bz = z + r.getStepZ() * a;
            if (a != 0) {
                l.o.set(bx, y, bz, p.fence());
                l.o.set(bx, y + 1, bz, p.fence());
            } else {
                l.o.set(bx, y + 1, bz, p.strippedLog());
                l.o.sign(bx + f.getStepX(), y + 1, bz + f.getStepZ(), b(wood(p) + "_wall_sign").setValue(WallSignBlock.FACING, f), "", title, "", "");
            }
            l.o.set(bx, y + 2, bz, p.roofStairs().setValue(StairBlock.FACING, f.getOpposite()));
            mark(l, bx, bz);
        }
    }

    /** Bell in a timber frame, 3 wide. */
    static void bell(Layout l, int x, int z, int y, Direction f, Palette p) {
        Direction r = f.getClockWise();
        for (int a = -1; a <= 1; a++) {
            int bx = x + r.getStepX() * a, bz = z + r.getStepZ() * a;
            if (a != 0) {
                l.o.set(bx, y, bz, p.dressed());
                l.o.set(bx, y + 1, bz, p.fence());
                l.o.set(bx, y + 2, bz, p.fence());
                l.o.set(bx, y + 4, bz, p.roofSlab());
            } else {
                l.o.set(bx, y + 2, bz, s(Blocks.BELL).setValue(BellBlock.ATTACHMENT, BellAttachType.CEILING).setValue(BellBlock.FACING, r));
                l.o.set(bx, y + 4, bz, p.roofSlab());
            }
            l.o.set(bx, y + 3, bz, axis(p.strippedLog(), r.getAxis()));
            mark(l, bx, bz);
        }
    }

    // ================================================================================================= road signs

    /** A distance on foot that is only known to within {@code about} blocks, as people say it; exact ones as {@link #distance(double)} has them. */
    static String distance(double blocks, double about) {
        if (about <= 0) return distance(blocks);
        long parts = Math.round(blocks / about);
        double km = Math.max(1, parts) * about / 1000;
        String say = parts < 1 ? "under " : "about ";   // a town may stand five kilometres from where it is listed: no "about 5 km" to one round the corner
        if (km < 1) return say + Math.round(km * 1000) + " m";
        return say + (km % 1 == 0 ? Long.toString((long) km) : String.format(java.util.Locale.ROOT, "%.1f", km)) + " km";
    }

    /** Rounded name of a distance on foot: a block is a metre. */
    static String distance(double blocks) {
        if (blocks < 950) return Math.max(50, Math.round(blocks / 50) * 50) + " m";
        double km = blocks / 1000;
        return km < 9.95 ? String.format(java.util.Locale.ROOT, "%.1f km", km) : Math.round(km) + " km";
    }

    /** Where a road goes: name, blocks, to within how many that is known, compass angle of the road from the post (0 east, pi/2 south). */
    record Way(String name, double blocks, double about, double angle) {
    }

    /**
     * Signpost: a post with boards on two sides, each naming up to four places with an arrow for a reader who stands before
     * it.
     */
    static void signpost(Layout l, int x, int z, int y, Direction front, java.util.List<Way> ways, Palette p) {
        int boards = Math.min(2, (ways.size() + 1) / 2), top = y + 1 + boards;
        l.o.set(x, y, z, p.dressed());   // as thick as the post it carries, else that reads as a box on a stick
        for (int k = 1; k <= boards; k++) l.o.set(x, y + k, z, p.strippedLog());
        l.o.set(x, top, z, p.roofSlab());
        for (Direction f : new Direction[]{front, front.getOpposite()})
            for (int k = 0; k < boards; k++) {
                String[] t = {"", "", "", ""};
                for (int j = 0; j < 2 && 2 * k + j < ways.size(); j++) {
                    Way w = ways.get(2 * k + j);
                    t[2 * j] = arrow(f, w.angle, w.name);
                    t[2 * j + 1] = distance(w.blocks, w.about);
                }
                l.o.sign(x + f.getStepX(), y + boards - k, z + f.getStepZ(), b(wood(p) + "_wall_sign").setValue(WallSignBlock.FACING, f), t);
            }
        mark(l, x, z);
    }

    /** A name with the arrow that is right for a reader looking at a board that faces {@code f}. */
    static String arrow(Direction f, double angle, String name) {
        double look = Math.atan2(-f.getStepZ(), -f.getStepX()), d = Math.IEEEremainder(angle - look, 2 * Math.PI);
        if (Math.abs(d) < Math.PI / 4) return "\u2191 " + name;
        if (Math.abs(d) > 3 * Math.PI / 4) return "\u2193 " + name;
        return d > 0 ? name + " \u2192" : "\u2190 " + name;
    }

    /** Name board at the way into a small place: a post on a stone, a board, facing {@code f}. */
    static void nameBoard(Layout l, int x, int z, int y, Direction f, String name, Palette p) {
        nameBoard(l, x, z, y, f, name, "", p);
    }

    /** The same with a word below the name on what stands there. */
    static void nameBoard(Layout l, int x, int z, int y, Direction f, String name, String what, Palette p) {
        l.o.set(x, y, z, p.dressed());
        l.o.set(x, y + 1, z, p.strippedLog());
        l.o.set(x, y + 2, z, p.roofSlab());
        BlockState w = b(wood(p) + "_wall_sign");
        l.o.sign(x + f.getStepX(), y + 1, z + f.getStepZ(), w.setValue(WallSignBlock.FACING, f), "", name, what, "");
        mark(l, x, z);
    }

    /** Milestone with the distance to a place. */
    static void milestone(Layout l, int x, int z, int y, Direction f, String name, String dist, Palette p) {
        l.o.set(x, y - 1, z, p.dressed());
        l.o.set(x, y, z, p.dressed());
        l.o.set(x, y + 1, z, p.dressedSlab());
        l.o.sign(x + f.getStepX(), y, z + f.getStepZ(), b(wood(p) + "_wall_sign").setValue(WallSignBlock.FACING, f), "", name, dist, "");
        mark(l, x, z);
    }

    /** Wayside shrine: a little roofed niche with a light on a stone pillar, flowers at its foot. */
    static void shrine(Layout l, int x, int z, int y, Direction f, Palette p, long h) {
        Direction r = f.getClockWise();
        l.o.set(x, y - 1, z, p.dressed());
        l.o.set(x, y, z, p.dressed());
        l.o.set(x, y + 1, z, s(Blocks.LANTERN));
        int bx = x - f.getStepX(), bz = z - f.getStepZ();
        for (int k = -1; k < 2; k++) l.o.set(bx, y + k, bz, p.rubble());
        for (int a = -1; a <= 1; a += 2) {
            int sx = x + r.getStepX() * a, sz = z + r.getStepZ() * a;
            l.o.set(sx, y, sz, p.dressedWall());
            l.o.set(sx, y + 1, sz, p.dressedWall());
            l.o.set(sx, y + 2, sz, p.roofStairs().setValue(StairBlock.FACING, a < 0 ? r : r.getOpposite()));
            mark(l, sx, sz);
        }
        l.o.set(x, y + 2, z, p.roofPlanks());
        l.o.set(bx, y + 2, bz, p.roofStairs().setValue(StairBlock.FACING, f));
        l.o.set(x, y + 3, z, p.roofSlab());
        mark(l, x, z);
        mark(l, bx, bz);
    }

    // ================================================================================================= gates

    /**
     * Gate over a street: two piers with an arch between them, a little roof or battlement, wall stubs that run down on both
     * sides. The street (half width {@code half}) passes along {@code along}; the clear way is as wide as the street.
     */
    static void gate(Layout l, int x, int z, int y, Direction along, int half, String name, Palette p, boolean stone, boolean walls, long seed) {
        Direction r = along.getClockWise();
        int in = half + 1, clear = 5;   // (a loaded wagon is four high, and the lantern hangs below the beam)
        for (int side = -1; side <= 1; side += 2)
            for (int a = in; a <= in + 1; a++)
                for (int d = -1; d <= 1; d++) {
                    if (!stone && (a > in || d != 0)) continue;
                    int px = x + r.getStepX() * a * side + along.getStepX() * d, pz = z + r.getStepZ() * a * side + along.getStepZ() * d;
                    if (!l.t.in(px, pz)) continue;
                    int g = l.t.ground(px, pz);
                    boolean corner = a == in || Math.abs(d) == 1;
                    for (int k = Math.min(g, y) - 2; k < y + clear + 1; k++) l.o.set(px, k, pz, !stone ? (k < y + 1 ? p.dressed() : p.strippedLog()) : corner ? p.dressed() : rubble(p, seed, px, k, pz));
                    mark(l, px, pz);
                }
        for (int a = -in - (stone ? 1 : 0); a <= in + (stone ? 1 : 0); a++) {
            for (int d = -1; d <= 1; d++) {
                if (!stone && d != 0) continue;
                int px = x + r.getStepX() * a + along.getStepX() * d, pz = z + r.getStepZ() * a + along.getStepZ() * d;
                int q = Math.abs(a);
                if (stone) {
                    // the arch: quarter circles springing from the piers
                    if (q == in - 1) l.o.set(px, y + clear - 1, pz, p.dressedStairs().setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.FACING, a > 0 ? r : r.getOpposite()));
                    if (q <= in - 1) l.o.set(px, y + clear, pz, p.dressed());
                    l.o.set(px, y + clear + 1, pz, d == 0 ? rubble(p, seed, px, y + clear + 1, pz) : p.rubble());
                } else l.o.set(px, y + clear, pz, axis(p.strippedLog(), r.getAxis()));
            }
        }
        // a pitched roof along the wall
        int over = in + (stone ? 2 : 1), ry = y + clear + (stone ? 2 : 1), wide = stone ? 2 : 1;
        for (int a = -over; a <= over; a++)
            for (int d = -wide; d <= wide; d++) {
                int px = x + r.getStepX() * a + along.getStepX() * d, pz = z + r.getStepZ() * a + along.getStepZ() * d;
                int up = wide - Math.abs(d);
                if (d == 0) {
                    for (int k = 0; k < up; k++) l.o.set(px, ry + k, pz, p.roofPlanks());
                    l.o.set(px, ry + up, pz, p.roofSlab());
                } else {
                    for (int k = 0; k < up; k++) l.o.set(px, ry + k, pz, p.roofPlanks());
                    l.o.set(px, ry + up, pz, p.roofStairs().setValue(StairBlock.FACING, d < 0 ? along : along.getOpposite()));
                }
            }
        // name boards over the way in and out
        for (int e = -1; e <= 1; e += 2) {
            Direction f = e < 0 ? along.getOpposite() : along;
            int off = stone ? 2 : 1;
            l.o.sign(x + f.getStepX() * off, y + clear, z + f.getStepZ() * off, b(wood(p) + "_wall_sign").setValue(WallSignBlock.FACING, f), "", name, "", "");
        }
        for (int side = -1; side <= 1; side += 2) l.o.set(x + r.getStepX() * side * (in - 1), y + clear - 1, z + r.getStepZ() * side * (in - 1),
                stone ? p.dressedStairs().setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.FACING, side > 0 ? r : r.getOpposite()) : p.woodStairs().setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.FACING, side > 0 ? r : r.getOpposite()));
        l.o.set(x, y + clear - 1, z, s(Blocks.LANTERN).setValue(LanternBlock.HANGING, true));
        if (stone && !walls) return;
        // the town wall, or what is left of it, runs down on both sides
        for (int side = -1; side <= 1; side += 2) {
            int len = stone ? 6 + (int) Math.floorMod(seed + side, 4L) : 4;
            for (int k = 0; k < len; k++) {
                int a = (in + (stone ? 2 : 1) + k) * side, px = x + r.getStepX() * a, pz = z + r.getStepZ() * a;
                if (!l.free(px, pz) || l.taken(px, pz)) break;
                int g = l.t.ground(px, pz);
                if (Math.abs(g - y) > 4) break;
                if (stone) {
                    int h = Math.max(1, 4 - k * 4 / len);
                    for (int q = -2; q < h; q++) l.o.set(px, g + q, pz, rubble(p, seed, px, g + q, pz));
                    l.o.set(px, g + h, pz, k * 4 % len == 0 || h == 1 ? p.rubbleSlab() : wall(p, seed, px, pz));
                } else l.o.set(px, g, pz, p.fence());
                mark(l, px, pz);
            }
        }
    }

    /** Two posts beside the way with the name on one of them: the entrance of a small place. */
    static void gateposts(Layout l, int x, int z, int y, Direction along, int half, String name, Palette p) {
        Direction r = along.getClockWise();
        for (int side = -1; side <= 1; side += 2) {
            int px = x + r.getStepX() * (half + 1) * side, pz = z + r.getStepZ() * (half + 1) * side;
            if (!l.t.in(px, pz)) continue;
            int g = Math.min(l.t.ground(px, pz), y);
            for (int k = g - 2; k < y + 2; k++) l.o.set(px, k, pz, p.dressed());
            l.o.set(px, y + 2, pz, p.dressedSlab());
            mark(l, px, pz);
            for (int e = -1; e <= 1; e += 2) {
                Direction f = e < 0 ? along.getOpposite() : along;
                if ((e < 0) == (side > 0)) l.o.sign(px + f.getStepX(), y + 1, pz + f.getStepZ(), b(wood(p) + "_wall_sign").setValue(WallSignBlock.FACING, f), "", name, "", "");
            }
        }
    }

    /**
     * Courtyard wall along {@code along} from (x, z), {@code len} long, with a roofed gate in its middle if it is long enough;
     * faces the street towards {@code out}. Tiled coping.
     */
    static void courtWall(Layout l, int x, int z, int y, Direction along, Direction out, int len, Palette p, boolean gated, long seed) {
        int g0 = gated && len >= 5 ? (len - 3) / 2 : -9;
        for (int k = 0; k < len; k++) {
            int bx = x + along.getStepX() * k, bz = z + along.getStepZ() * k;
            if (!l.t.in(bx, bz)) continue;
            int g = l.t.ground(bx, bz), base = Math.min(g, y) - 2;
            boolean gate = k > g0 && k < g0 + 2 || k == g0 + 1, post = k == g0 || k == g0 + 2;
            if (gate) {
                for (int q = base; q < y; q++) l.o.set(bx, q, bz, p.rubble());
                BlockState door = p.door().setValue(DoorBlock.FACING, out.getOpposite());
                l.o.set(bx, y, bz, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
                l.o.set(bx, y + 1, bz, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
                l.o.set(bx, y + 2, bz, axis(p.strippedLog(), along.getAxis()));
            } else {
                int h = post ? 3 : 2;
                for (int q = base; q < y + h; q++) l.o.set(bx, q, bz, post && q >= y ? p.dressed() : rubble(p, seed, bx, q, bz));
                if (!post) l.o.set(bx, y + 2, bz, p.roofSlab());
            }
            if (gate || post) {
                l.o.set(bx, y + 3, bz, p.roofPlanks());
                l.o.set(bx, y + 4, bz, p.roofSlab());
                for (Direction d : new Direction[]{out, out.getOpposite()})
                    l.o.soft(bx + d.getStepX(), y + 3, bz + d.getStepZ(), p.roofStairs().setValue(StairBlock.FACING, d.getOpposite()));
            }
            mark(l, bx, bz);
        }
    }

    // ================================================================================================= trees

    enum Tree {
        PLANE, LINDEN, OAK, WALNUT, CHESTNUT, WILLOW, POPLAR, CYPRESS, OLIVE, FRUIT, BIRCH, PINE, STONE_PINE, ACACIA, PALM, COCONUT, SHADE,
        APPLE, PEAR, CHERRY, ALMOND, ORANGE, MULBERRY, FIG, HAZEL, NONE;

        /** The kind that stands for it where trees are drawn as blocks. */
        Tree plain() {
            return switch (this) {
                case APPLE, PEAR, CHERRY, ALMOND, ORANGE, MULBERRY, FIG, HAZEL -> FRUIT;
                case CHESTNUT -> WALNUT;
                case STONE_PINE -> PINE;
                case COCONUT -> PALM;
                case SHADE, OAK, WILLOW -> LINDEN;
                default -> this;
            };
        }
    }

    /** Street and garden trees of a tradition: {@code grand} for the tree of a square. */
    static Tree treeOf(Palette p, boolean grand, double u) {
        Tree k = usual(p, grand, u);
        if (!KeptTree.living()) return k;
        double v = u * 97 - Math.floor(u * 97);
        return switch (k) {
            case FRUIT -> fruit(p.tradition(), Double.NaN, v);
            case WALNUT -> p.tradition() == Tradition.WET_HILLS && v < 0.4 ? Tree.CHESTNUT : k;
            case PLANE -> p.tradition() == Tradition.COAST && !grand && v < 0.35 ? Tree.STONE_PINE : p.tradition() == Tradition.INLAND && grand && v < 0.55 ? v < 0.3 ? Tree.LINDEN : Tree.OAK : k;
            case PALM -> p.tradition() == Tradition.TROPICS ? Tree.COCONUT : k;
            case LINDEN -> p.tradition() == Tradition.TROPICS ? Tree.SHADE : k;
            default -> k;
        };
    }

    /** Fruit trees of a tradition; {@code tAnn} (NaN: not known) tells where oranges stand the winter. */
    static Tree fruit(Tradition t, double tAnn, double u) {
        return switch (t) {
            case COAST -> u < 0.3 ? tAnn < 14.5 ? Tree.ALMOND : Tree.ORANGE : u < 0.5 ? Tree.ALMOND : u < 0.68 ? Tree.FIG : u < 0.84 ? Tree.CHERRY : Tree.PEAR;
            case INLAND -> u < 0.32 ? Tree.APPLE : u < 0.48 ? Tree.PEAR : u < 0.64 ? Tree.CHERRY : u < 0.82 ? Tree.MULBERRY : Tree.ALMOND;
            case WET_HILLS -> u < 0.34 ? Tree.HAZEL : u < 0.62 ? Tree.APPLE : u < 0.78 ? Tree.PEAR : Tree.CHERRY;
            case STEPPE -> u < 0.4 ? Tree.APPLE : u < 0.65 ? Tree.MULBERRY : u < 0.85 ? Tree.PEAR : Tree.CHERRY;
            case HIGHLAND -> u < 0.45 ? Tree.APPLE : u < 0.65 ? Tree.PEAR : Tree.CHERRY;
            case DESERT -> u < 0.35 ? Tree.FIG : u < 0.65 ? Tree.ORANGE : u < 0.85 ? Tree.ALMOND : Tree.MULBERRY;
            case SAVANNA, TROPICS -> Tree.ORANGE;
            default -> u < 0.7 ? Tree.APPLE : Tree.CHERRY;
        };
    }

    private static Tree usual(Palette p, boolean grand, double u) {
        return switch (p.tradition()) {
            case COAST -> grand ? Tree.PLANE : u < 0.3 ? Tree.CYPRESS : u < 0.6 ? Tree.OLIVE : u < 0.8 ? Tree.PLANE : Tree.FRUIT;
            case INLAND -> grand ? Tree.PLANE : u < 0.35 ? Tree.POPLAR : u < 0.65 ? Tree.WALNUT : Tree.FRUIT;
            case WET_HILLS -> grand ? Tree.PLANE : u < 0.5 ? Tree.WALNUT : u < 0.8 ? Tree.FRUIT : Tree.LINDEN;
            case STEPPE -> grand ? Tree.LINDEN : u < 0.5 ? Tree.POPLAR : Tree.FRUIT;
            case HIGHLAND -> grand ? Tree.LINDEN : u < 0.6 ? Tree.PINE : Tree.BIRCH;
            case BOREAL -> grand ? Tree.LINDEN : u < 0.6 ? Tree.BIRCH : Tree.PINE;
            case NORTH_COAST -> Tree.NONE;   // the wind leaves none
            case DESERT -> u < 0.7 ? Tree.PALM : Tree.OLIVE;
            case SAVANNA -> Tree.ACACIA;
            case TROPICS -> u < 0.5 ? Tree.PALM : Tree.LINDEN;
        };
    }

    /** Radius of the crown, for the room a tree needs. */
    static int crown(Tree k, boolean old) {
        return switch (k.plain()) {
            case PLANE -> old ? 6 : 4;
            case LINDEN, WALNUT -> old ? 5 : 3;
            case ACACIA -> 4;
            case PALM, PINE, BIRCH, OLIVE, FRUIT -> 2;
            default -> 1;
        };
    }

    enum Age { YOUNG, GROWN, OLD }

    /** What a tree is there for, which decides how it is kept: pollarded on a square, in a row along a street, cut with a hedge, trained against a wall. */
    enum Use { SQUARE, STREET, AVENUE, HEDGE, YARD, ORCHARD, WOOD, WAYSIDE, WALL }

    /**
     * A planted tree: its foot, what it is, and the room it has.
     *
     * @param y     first block of the trunk
     * @param room  free radius round the trunk up to the next wall or roof, at most {@link #ROOM}
     * @param clear blocks that stay free of leaves and boughs above the foot: three over ways, two elsewhere
     */
    record Planting(int x, int y, int z, Tree kind, Age age, Use use, int room, int clear, long seed) {
        boolean old() {
            return age == Age.OLD;
        }

        /** Whether the trunk fills two blocks each way. */
        boolean thick() {
            return kind == Tree.PLANE && old();
        }
    }

    static final int ROOM = 12;

    /**
     * Plants a tree. The only way by which a tree gets into a village, a road or a yard: the layout keeps it until everything
     * else stands ({@link Layout#emit}), then finds out how much room it has and hands it to {@link Overlay#tree}.
     */
    static void tree(Layout l, int x, int z, int y, Tree k, Age age, Use use, long seed) {
        if (!l.t.in(x, z) || k == Tree.NONE) return;
        mark(l, x, z);
        if (age == Age.OLD && k == Tree.PLANE) {
            mark(l, x + 1, z);
            mark(l, x, z + 1);
            mark(l, x + 1, z + 1);
        }
        l.trees.add(new Planting(x, y, z, k, age, use, ROOM, 2, seed));
    }

    /** Old in {@code old} of the cases, else grown, one in seven young. */
    static Age ageOf(double old, long seed) {
        double v = u(seed, 11, 3);
        return v < old ? Age.OLD : v > 0.86 ? Age.YOUNG : Age.GROWN;
    }

    /** Where the blocks of a tree go: {@code soft} only where nothing is yet. */
    interface Put {
        void set(int x, int y, int z, BlockState s);

        void soft(int x, int y, int z, BlockState s);
    }

    /** The same tree at the same place whoever asks, so that each chunk can draw its own part of it. */
    static void tree(Put to, Planting t) {
        int x = t.x, y = t.y, z = t.z;
        boolean street = (t.use == Use.STREET || t.use == Use.SQUARE) && !t.old();
        // over a street the lowest boughs hang five blocks up, on a square four, those of slender trees three
        int bare = street ? t.kind.plain() == Tree.POPLAR || t.kind.plain() == Tree.CYPRESS ? 3 : t.use == Use.SQUARE ? 4 : 5 : 0;
        Put o = bare == 0 ? to : new Put() {
            public void set(int bx, int by, int bz, BlockState s) {
                if (by - y >= bare || bx == x && bz == z && !(s.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock)) to.set(bx, by, bz, s);
            }

            public void soft(int bx, int by, int bz, BlockState s) {
                if (by - y >= bare) to.soft(bx, by, bz, s);
            }
        };
        Tree k = t.kind.plain();
        long seed = t.seed;
        boolean old = t.old();
        if (k == Tree.NONE) return;
        if (t.use == Use.ORCHARD) {
            small(o, t);
            return;
        }
        String log = switch (k) {
            case BIRCH -> "birch_log";
            case PINE -> "spruce_log";
            case CYPRESS -> "spruce_log";
            case ACACIA -> "acacia_log";
            case PALM -> "jungle_log";
            case WALNUT -> "dark_oak_log";
            default -> "oak_log";
        };
        BlockState trunk = b(log), bough = b(log.replace("_log", "_wood")), leaf = leaves(switch (k) {
            case PLANE, OLIVE -> "oak_leaves";
            case LINDEN -> "azalea_leaves";
            case WALNUT -> "dark_oak_leaves";
            case POPLAR, BIRCH -> "birch_leaves";
            case CYPRESS, PINE -> "spruce_leaves";
            case ACACIA -> "acacia_leaves";
            case PALM -> "jungle_leaves";
            default -> k == Tree.FRUIT && (seed & 3) == 0 ? "cherry_leaves" : "oak_leaves";
        });
        o.set(x, y - 1, z, s(Blocks.ROOTED_DIRT));
        double r1 = u(seed, 1, 1), r2 = u(seed, 1, 2);
        switch (k) {
            case POPLAR -> {
                int h = 9 + (int) (r1 * 6);
                for (int q = 0; q < h - 1; q++) o.set(x, y + q, z, trunk);
                for (int q = 2; q <= h; q++) {
                    double rr = 1.45 * Math.sin(Math.PI * Math.min(1, (q - 1.0) / (h - 0.5)) * 0.92 + 0.22);
                    disc(o, x, y + q, z, rr, leaf, seed, 0.12);
                    if (rr < 0.8) o.set(x, y + q, z, leaf);   // the tip: no bare wood above the last ring of leaves
                }
            }
            case CYPRESS -> {
                int h = 7 + (int) (r1 * 5);
                for (int q = 0; q < h - 1; q++) o.set(x, y + q, z, trunk);
                for (int q = 1; q <= h; q++) disc(o, x, y + q, z, q < h - 2 ? 1.1 : q < h ? 0.9 : 0.2, leaf, seed, 0.05);
            }
            case PINE -> {
                int h = 9 + (int) (r1 * 4);
                for (int q = 0; q < h; q++) o.set(x, y + q, z, trunk);
                for (int q = 3; q <= h; q++) disc(o, x, y + q, z, (q & 1) == 0 ? 0.8 : 0.8 + (h - q) * 0.32, leaf, seed, 0.1);
                o.set(x, y + h, z, leaf);
            }
            case PALM -> {
                int h = (street ? 6 : 5) + (int) (r1 * 3);
                for (int q = 0; q < h; q++) o.set(x, y + q, z, trunk);
                o.set(x, y + h, z, leaf);
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    for (int q = 1; q <= 2; q++) o.soft(x + d.getStepX() * q, y + h, z + d.getStepZ() * q, leaf);
                    o.soft(x + d.getStepX() * 3, y + h - 1, z + d.getStepZ() * 3, leaf);
                    Direction c = d.getClockWise();
                    o.soft(x + d.getStepX() + c.getStepX(), y + h, z + d.getStepZ() + c.getStepZ(), leaf);
                    o.soft(x + 2 * (d.getStepX() + c.getStepX()), y + h - 1, z + 2 * (d.getStepZ() + c.getStepZ()), leaf);
                }
            }
            case ACACIA -> {
                int h = 5 + (int) (r1 * 2);
                for (int q = 0; q < h; q++) o.set(x, y + q, z, trunk);
                disc(o, x, y + h, z, 3.8, leaf, seed, 0.15);
                disc(o, x, y + h + 1, z, 2.2, leaf, seed, 0.1);
            }
            case BIRCH -> {
                int h = (street ? 8 : 6) + (int) (r1 * 2);
                for (int q = 0; q < h; q++) o.set(x, y + q, z, trunk);
                blob(o, x, y + h - 1, z, 2.1, 2.6, leaf, seed);
            }
            default -> {
                boolean big = old && k == Tree.PLANE;
                int stem = street ? (k == Tree.OLIVE || k == Tree.FRUIT ? 4 : 6) - (t.use == Use.SQUARE ? 1 : 0) : k == Tree.OLIVE || k == Tree.FRUIT ? 2 : old ? 4 + (int) (r1 * 2) : 3 + (int) (r1 * 2);
                double rad = k == Tree.PLANE ? (old ? 4.6 : 3.2) : k == Tree.OLIVE || k == Tree.FRUIT ? 1.9 : old ? 4.0 : 2.7;
                for (int q = 0; q <= stem + 1; q++) {
                    o.set(x, y + q, z, trunk);
                    if (big && q < stem) {
                        o.set(x + 1, y + q, z, trunk);
                        o.set(x, y + q, z + 1, trunk);
                        o.set(x + 1, y + q, z + 1, trunk);
                    }
                }
                // limbs carrying the lobes of the crown
                int lobes = rad > 3 ? 4 : rad > 2.2 ? 3 : 0;
                double a0 = r2 * Math.PI * 2;
                for (int q = 0; q < lobes; q++) {
                    double a = a0 + q * 2 * Math.PI / lobes + (u(seed, 2, q) - 0.5) * 0.7, out = rad * 0.5;
                    double ex = x + 0.5 + Math.cos(a) * out, ez = z + 0.5 + Math.sin(a) * out;
                    int ey = y + stem + 1 + (int) (u(seed, 3, q) * 2);
                    for (int m = 1; m <= 3; m++) o.set((int) Math.floor(x + 0.5 + (ex - x - 0.5) * m / 3), y + stem - 1 + (ey - y - stem + 1) * m / 3, (int) Math.floor(z + 0.5 + (ez - z - 0.5) * m / 3), bough);
                    blob(o, (int) Math.floor(ex), ey + 1, (int) Math.floor(ez), rad * 0.62, rad * 0.45, leaf, seed + q);
                }
                blob(o, x, y + stem + (int) Math.round(rad * 0.55), z, rad * (lobes > 0 ? 0.75 : 1), rad * (lobes > 0 ? 0.6 : 0.8), leaf, seed + 9);
            }
        }
    }

    /** A fruit tree of an orchard, kept low and narrow. */
    private static void small(Put o, Planting t) {
        BlockState leaf = leaves(t.kind.plain() == Tree.PALM ? "jungle_leaves" : t.kind.plain() == Tree.ACACIA ? "acacia_leaves" : (t.seed & 3) == 0 ? "flowering_azalea_leaves" : "oak_leaves");
        BlockState trunk = b(t.kind.plain() == Tree.PALM ? "jungle_log" : t.kind.plain() == Tree.ACACIA ? "acacia_log" : "oak_log");
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++)
                for (int q = 2; q <= 3; q++) o.soft(t.x + dx, t.y + q, t.z + dz, leaf);
        o.soft(t.x, t.y + 4, t.z, leaf);
        for (int q = 0; q < 3; q++) o.set(t.x, t.y + q, t.z, trunk);
    }

    private static void disc(Put o, int cx, int y, int cz, double r, BlockState leaf, long seed, double gaps) {
        int R = (int) Math.ceil(r);
        for (int dz = -R; dz <= R; dz++)
            for (int dx = -R; dx <= R; dx++) {
                double d = Math.hypot(dx, dz);
                if (d > r + 0.2 || d > r - 0.5 && u(seed + y, cx + dx, cz + dz) < gaps) continue;
                o.soft(cx + dx, y, cz + dz, leaf);
            }
    }

    private static void blob(Put o, int cx, int cy, int cz, double r, double v, BlockState leaf, long seed) {
        int R = (int) Math.ceil(r), V = (int) Math.ceil(v);
        for (int dy = -V; dy <= V; dy++)
            for (int dz = -R; dz <= R; dz++)
                for (int dx = -R; dx <= R; dx++) {
                    double d = Math.sqrt((dx * dx + dz * dz) / (r * r) + dy * dy / (v * v));
                    double e = 1.08 - 0.28 * u(seed + dy, cx + dx, cz + dz);
                    if (d < e) o.soft(cx + dx, cy + dy, cz + dz, leaf);
                }
    }

    // ================================================================================================= boats

    /** A small rowing or fishing boat afloat or drawn up, 5 long, bow towards {@code f}; {@code y} is the water's surface block. */
    static void boat(Layout l, int x, int z, int y, Direction f, Palette p, long h) {
        Direction r = f.getClockWise();
        String w = (h & 1) == 0 ? "spruce" : (h & 2) == 0 ? "dark_oak" : p.wood();
        BlockState st = b(w + "_stairs"), sl = b(w + "_slab");
        for (int k = -2; k <= 2; k++) {
            int cx = x + f.getStepX() * k, cz = z + f.getStepZ() * k;
            if (k == 2) l.o.raw(cx, y, cz, st.setValue(StairBlock.FACING, f));
            else if (k == -2) l.o.raw(cx, y, cz, st.setValue(StairBlock.FACING, f.getOpposite()));
            else {
                l.o.raw(cx, y, cz, sl);
                for (int s = -1; s <= 1; s += 2)
                    l.o.raw(cx + r.getStepX() * s, y, cz + r.getStepZ() * s, st.setValue(StairBlock.FACING, s > 0 ? r : r.getOpposite()));
            }
            l.take(cx, cz);
        }
        if ((h & 4) == 0) {
            l.o.raw(x, y + 1, z, b(w + "_fence"));
            for (int k = 2; k < 5; k++) l.o.raw(x, y + k, z, b(w + "_fence"));
        }
    }
}
