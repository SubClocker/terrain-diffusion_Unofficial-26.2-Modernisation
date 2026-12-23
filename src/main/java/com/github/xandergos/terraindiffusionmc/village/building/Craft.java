package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/** Workshops: smithy, tannery, woodcutter's yard, bakehouse, smokehouse, wash-house, kiln, boat shed, the two mills. */
final class Craft {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final Yard yard;

    private Craft(Kit k) { this(new Shell(k)); }

    Craft(Shell sh) {
        this.k = sh.k;
        this.sh = sh;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.yard = new Yard(sh);
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Craft b = new Craft(new Kit(s, c));
        switch (s.type()) {
            case SMITHY -> b.smithy();
            case TANNERY -> b.tannery();
            case POTTERY -> b.pottery();
            case WOODCUTTER_YARD -> b.woodcutter();
            case BAKEHOUSE -> b.bakehouse();
            case SMOKEHOUSE -> b.smokehouse();
            case WASH_HOUSE -> b.washHouse();
            case KILN -> b.kiln();
            case BOAT_SHED -> b.boatShed();
            case WATERMILL -> b.watermill();
            default -> b.windmill();
        }
        b.yard.garden();
        b.k.flush();
    }

    // ================================================================================================= workshop with a room

    private Box room, shop;
    private boolean left;

    /**
     * A closed room and an open working bay under one roof; the bay has a back and an outer wall of stone and looks to the
     * street between posts.
     */
    private void workshop(Wall roomWall, int roomWidth) {
        int w = k.w, d = k.d, high = 4;
        left = k.chance(0.5);   // the room on the left
        Box b = new Box(1, 1, w - 2, d - 2);
        room = left ? new Box(1, 1, roomWidth, d - 2) : new Box(w - 1 - roomWidth, 1, w - 2, d - 2);
        shop = left ? new Box(roomWidth, 1, w - 2, d - 2) : new Box(1, 1, w - 1 - roomWidth, d - 2);
        f.floor(b, -1, f.mix(Look.name(l.p.rubble()), Look.name(l.p.dressed()), 25, "gravel", 10));
        for (int x = b.x0(); x <= b.x1(); x++) k.set(x, -1, 1, l.p.dressed());
        f.hollow(b, 0, high);
        Direction outer = left ? Direction.EAST : Direction.WEST;
        List<Box> all = List.of(room);
        for (Direction q : new Direction[]{Direction.SOUTH, outer}) {
            Face a = f.face(shop, q);
            sh.side(a, 0, high - 1, Wall.STONE, new boolean[a.n], Farm.filled(a.n), false);
            for (int i = 2; i < a.n - 2; i += 3) if (q != Direction.SOUTH) a.set(i, 1, 0, l.bars);
        }
        f.floor(room, -1, l.floor);
        boolean timber = roomWall != Wall.STONE && roomWall != Wall.LIME && roomWall != Wall.MUD;
        if (timber) for (Direction q : Frame.SIDES) { Face a = f.face(room, q); for (int i = 0; i < a.n; i++) a.paint(i, 0, l.plinth); }
        sh.storey(room, all, timber ? 1 : 0, high - 1, roomWall, false);
        Face rf = f.face(room, Direction.NORTH);
        rf.set(rf.n / 2, 1, 0, l.pane);
        if (timber) { rf.put(rf.n / 2 - 1, 1, 1, Kit.shutter(l.shutter, Direction.NORTH)); rf.put(rf.n / 2 + 1, 1, 1, Kit.shutter(l.shutter, Direction.NORTH)); }
        for (int i : new int[]{room.d() / 3, room.d() - 3}) { Face a = f.face(room, outer.getOpposite()); a.set(i, 1, 0, l.pane); }
        for (Direction q : new Direction[]{Direction.EAST, Direction.SOUTH, Direction.WEST}) sh.plate(f.face(b, q), high, q == Direction.SOUTH ? Wall.STONE : Wall.BOARDS);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) sh.plate(f.face(room, q), high, Wall.BOARDS);
        Face front = f.face(b, Direction.NORTH);
        for (int i = 0; i < front.n; i++) front.set(i, high, 0, Frame.log(l.post, Direction.Axis.X));
        Face sf = f.face(shop, Direction.NORTH);
        for (int i : Frame.posts(sf.n, 4)) if (sf.px(i, 0) != (left ? room.x1() : room.x0())) {
            sf.set(i, 0, 0, l.quoin.at(0, 0, 0));
            for (int y = 1; y < high; y++) sf.set(i, y, 0, l.post);
            for (int s = -1; s <= 1; s += 2) if (i + s > 0 && i + s < sf.n - 1) sf.set(i + s, high - 1, 0, stair(l.boardStair, s < 0 ? Direction.EAST : Direction.WEST, true));
        }
        sh.roof(b, high + 1, true, false, 1, true);
        // the room's door opens to the bay
        Face inner = f.face(room, outer);
        int i = outer == Direction.EAST ? 2 : inner.n - 3;
        inner.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
        for (int y = 0; y < 3; y++) inner.set(i, y, 1, Frame.AIR);
        f.door(inner, i, 0, l.door, false);
        k.doorAt((shop.x0() + shop.x1()) / 2, 0, BuildingCatalogue.DOOR_CART);
        Room r = in.room(room.grow(-1), 0, high);
        in.chamber(r, k.s.type().beds(k.s.variant()));
        k.apart(99, () -> r.anywhere(B("crafting_table")));
    }

    private Wall roomWall() { return l.single == Wall.LATTICE ? Wall.BOARDS : l.single; }

    /** Smithy: forge with hood and chimney at the back, anvil before it, water trough, grindstone. */
    private void smithy() {
        workshop(roomWall(), 5);
        Box s = new Box(left ? room.x1() + 1 : shop.x0() + 1, 2, left ? shop.x1() - 1 : room.x0() - 1, shop.z1() - 1);
        Room r = in.room(s, 0, 4);
        int cx = (s.x0() + s.x1()) / 2, z = s.z1();
        for (int x = s.x0(); x <= s.x1(); x++) r.keep(x, s.z0());
        // the forge: masonry table with the fire, a hood on it
        for (int x = cx - 1; x <= cx + 1; x++) {
            k.set(x, 0, z, x == cx ? B("bricks") : l.p.dressed());
            r.take(x, z);
            k.set(x, 2, z, stair(B("brick_stairs"), Direction.SOUTH, true));
            k.set(x, 3, z, B("bricks"));
        }
        k.set(cx, 1, z, B("campfire"));
        k.set(cx - 1, 1, z, facing(B("blast_furnace"), Direction.NORTH));
        k.set(cx + 1, 1, z, B("brick_wall"));
        k.set(cx - 1, 2, z, B("bricks"));
        k.jobs++;
        f.chimney(cx, z, 4, l, 2);
        r.put(cx, z - 2, facing(B("anvil"), Direction.EAST));
        r.job(left ? s.x1() : s.x0(), z - 1, B("smithing_table"), "toolsmith");
        r.put(left ? s.x1() : s.x0(), z - 2, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        r.put(left ? s.x1() : s.x0(), z - 3, facing(B("grindstone"), left ? Direction.WEST : Direction.EAST));
        r.against(left ? Direction.EAST : Direction.WEST, Inside.barrel());
        r.lamp(cx, s.z0() + 1);
        r.lamp(cx + 1, s.z1() - 2);
        k.put(left ? k.w - 1 : 0, 0, 3, Kit.shutter(B("iron_trapdoor"), left ? Direction.EAST : Direction.WEST));
    }

    /** Tannery: vats let into the floor of the bay, hides on racks. */
    private void tannery() {
        workshop(roomWall(), 5);
        Box s = new Box(left ? room.x1() + 1 : shop.x0() + 1, 2, left ? shop.x1() - 1 : room.x0() - 1, shop.z1() - 1);
        Room r = in.room(s, 0, 4);
        for (int x = s.x0(); x <= s.x1(); x++) r.keep(x, s.z0());
        String[] vat = {"water_cauldron", "water_cauldron", "cauldron"};
        for (int i = 0; i < 3; i++) for (int j = 0; j < 2; j++) {
            int x = s.x0() + (left ? s.w() - 1 - 2 * j : 2 * j), z = s.z1() - 2 * i;
            BlockState v = B(vat[i]).trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3 - i % 2);
            if (i == 0 && j == 0) r.job(x, z, v, "leatherworker"); else r.put(x, z, v);
        }
        for (int x = s.x0(); x <= s.x1(); x++) {   // hides drying under the beam
            if (x % 2 == 0) continue;
            k.put(x, 3, 3, Frame.log(l.post, Direction.Axis.X));
        }
        r.against(Direction.SOUTH, Inside.barrel());
        r.lamp((s.x0() + s.x1()) / 2, s.z0() + 1);
        r.lamp((s.x0() + s.x1()) / 2, s.z1() - 2);
        // racks with hides outside against the wall
        Face o = f.face(shop, left ? Direction.EAST : Direction.WEST);
        for (int i = 1; i < o.n - 1; i++) if (i % 3 != 2) { o.put(i, 1, 1, facing(B(k.pick("brown_wall_banner", "orange_wall_banner", "brown_wall_banner")), Direction.NORTH)); }
    }

    /** Pottery: the wheel by the light, wares on boards, the kiln at the back of the bay. */
    private void pottery() {
        workshop(roomWall(), 5);
        Box s = new Box(left ? room.x1() + 1 : shop.x0() + 1, 2, left ? shop.x1() - 1 : room.x0() - 1, shop.z1() - 1);
        Room r = in.room(s, 0, 4);
        for (int x = s.x0(); x <= s.x1(); x++) r.keep(x, s.z0());
        int cx = (s.x0() + s.x1()) / 2, z = s.z1();
        for (int x = cx - 1; x <= cx + 1; x++) for (int y = 0; y < 3; y++) for (int zz = z - 1; zz <= z; zz++) {
            if (y == 2 && x != cx) { k.set(x, 2, zz, stair(B("brick_stairs"), x < cx ? Direction.EAST : Direction.WEST, false)); continue; }
            k.set(x, y, zz, B("bricks"));
            r.take(x, zz);
        }
        k.set(cx, 0, z - 1, B("campfire"));
        k.set(cx, 1, z - 1, stair(B("brick_stairs"), Direction.SOUTH, true));
        k.set(cx, 3, z, B("bricks"));
        f.chimney(cx, z, 4, l, 2);
        r.job(left ? s.x1() : s.x0(), s.z0() + 1, facing(B("stonecutter"), left ? Direction.WEST : Direction.EAST), "mason");
        Direction wall = left ? Direction.EAST : Direction.WEST;
        for (int i = 0; i < 3; i++) r.against(wall, B("decorated_pot"));
        r.anywhere(B("clay"));
        r.lamp(cx, s.z0() + 1);
        r.lamp(cx, s.z1() - 3);
        for (int i = 0; i < 2; i++) k.put(left ? k.w - 1 : 0, 0, 3 + 2 * i, B("decorated_pot"));
    }

    /** Woodcutter: cabin, open store of timber sorted by kind, saw trestles in the yard. */
    private void woodcutter() {
        int w = k.w, d = k.d;
        left = k.chance(0.5);
        yard.grass(0, 0, w - 1, d - 1);
        for (int x = 1; x < w - 1; x++) for (int z = 0; z < d - 7; z++) k.set(x, -1, z, B(k.h(x, 1, z) < 0.45 ? "coarse_dirt" : k.h(x, 2, z) < 0.5 ? "podzol" : "dirt"));
        int hx = left ? 0 : w - 8;
        k.view(hx, d - 8, 8, 8, Direction.NORTH, () -> {
            Box b = new Box(1, 1, 6, 6);
            sh.simple(b, 3, roomWall(), true, true, 1);
            Face a = f.face(b, Direction.NORTH);
            sh.door(a, 2, false);
            Room r = in.room(b.grow(-1), 0, 3);
            in.hearth(r, 5, 3, Direction.EAST, 3);
            r.beds(k.s.type().beds(k.s.variant()));
            r.anywhere(B("chest"));
            r.anywhere(B("crafting_table"));
            in.lamps(r);
        });
        // timber store: a lean-to with stacks of logs and boards
        int sx = left ? 8 : 0;
        k.view(sx, d - 7, 5, 7, Direction.NORTH, () -> {
            Box b = new Box(0, 1, 4, 6);
            for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) sh.posts(f.face(b, q), 3, 4);
            for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) sh.plate(f.face(b, q), 3, Wall.BOARDS);
            sh.roof(b, 4, true, false, 1, false);
            String wood = l.p.wood().equals("bamboo") ? "jungle" : l.p.wood();
            for (int z = 2; z <= 5; z++) for (int y = 0; y < 3; y++) {
                for (int x = 0; x < 2; x++) if (y < 2 || x == 0) k.set(x, y, z, Frame.log(B(wood + "_log"), Direction.Axis.Z));
                if (y < 2) k.set(3 + (y == 1 ? 1 : 0), y, z, B(wood + "_planks"));
                if (y == 0) k.set(4, 0, z, B(wood + "_planks"));
            }
        });
        // saw trestle: a log on two horses with the saw
        int tx = left ? 8 : 2, tz = 2;
        for (int i = 0; i < 3; i++) {
            if (i != 1) k.set(tx + i, 0, tz, l.fence);
            k.set(tx + i, 1, tz, Frame.log(B("stripped_" + (l.p.wood().equals("bamboo") ? "jungle" : l.p.wood()) + "_log"), Direction.Axis.X));
        }
        int jx = left ? 4 : w - 5;
        k.job(jx, 0, 2, facing(B("fletching_table"), Direction.NORTH), "fletcher", jx, 1);
        k.set(jx + 1, 0, 2, facing(B("stonecutter"), Direction.NORTH));
        k.set(jx - 1, 0, 2, Inside.barrel());
        k.set(jx - 1, 1, 2, B("lantern"));
        k.set(tx + (left ? 3 : -1), 0, tz + 1, l.fence);
        k.set(tx + (left ? 3 : -1), 1, tz + 1, B("lantern"));
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    // ================================================================================================= ovens

    /** Communal bakehouse: a small stone house with the domed oven built out behind it. */
    private void bakehouse() {
        int w = k.w, c = w / 2;
        Box b = new Box(1, 1, w - 2, 5);
        Wall q = l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.STONE;
        BlockState brick = B(l.t == Tradition.DESERT || l.t == Tradition.SAVANNA ? "mud_bricks" : "bricks");
        // the oven first: the house stands before it
        for (int x = -2; x <= 2; x++) for (int z = 0; z < 3; z++) for (int y = 0; y < 3; y++) {
            double r = x * x / 6.2 + z * z / 7.5 + y * y / 7.0;
            if (r < 1) k.set(c + x, y, 6 + z, brick);
        }
        for (int x = -2; x <= 2; x++) if (Math.abs(x) < 2) k.put(c + x, 0, 8, stair(B(Look.name(brick).equals("bricks") ? "brick_stairs" : "mud_brick_stairs"), Direction.NORTH, false));
        sh.simple(b, 3, q, true, true, 1);
        sh.door(f.face(b, Direction.NORTH), k.chance(0.5) ? 2 : w - 5, false);
        Room r = in.room(b.grow(-1), 0, 3);
        k.set(c, 0, 5, brick);
        k.set(c, 1, 5, facing(B("smoker"), Direction.NORTH));
        k.set(c, 0, 4, bottom(B("brick_slab")));
        r.take(c, 4);
        r.take(c, 5);
        for (int s = -1; s <= 1; s += 2) { k.set(c + s, 1, 5, brick); k.set(c + s, 2, 5, brick); k.set(c + s, 0, 5, brick); }
        k.set(c, 2, 5, brick);
        f.chimney(c + 1, 5, 3, l, 1);
        r.job(b.x0() + 1, 4, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 4), "farmer");
        in.table(r);
        r.anywhere(Inside.barrel());
        r.anywhere(Inside.barrel());
        in.lamps(r);
        yard.woodpile(1, 7, 2, Direction.SOUTH);
        yard.woodpile(w - 1, 7, 2, Direction.SOUTH);
    }

    /** Smokehouse: tall and narrow, black boards, slits under the roof, the fire on the floor. */
    private void smokehouse() {
        int w = k.w;
        Box b = new Box(1, 1, w - 2, k.d - 2);
        int high = 5, c = w / 2;
        Wall q = l.single == Wall.LIME || l.single == Wall.MUD ? l.single : l.single == Wall.LOGS ? Wall.LOGS : Wall.BOARDS;
        sh.simple(b, high, q, false, false, 1, false, false);
        for (Direction s : Frame.SIDES) { Face a = f.face(b, s); for (int i = 1; i < a.n - 1; i++) if (i % 2 == 0) a.set(i, high - 1, 0, l.fence); for (int i = 0; i < a.n; i++) { a.paint(i, 0, l.stone); a.paint(i, 1, l.stone); } }
        sh.door(f.face(b, Direction.NORTH), 2, false);
        for (int x = 2; x <= w - 3; x++) for (int z = 2; z < k.d - 2; z++) k.set(x, -1, z, l.p.rubble());
        k.set(c, -1, c, B("bricks"));
        k.set(c, 0, c, B("campfire"));
        for (int x = 2; x <= w - 3; x++) for (int z = 2; z <= k.d - 3; z += 2) k.set(x, 3, z, Frame.log(l.post, Direction.Axis.X));
        for (int x = 2; x <= w - 3; x += 2) k.put(x, 2, 4, hanging(B("lantern")));
        Room r = in.room(b.grow(-1), 0, 3);
        r.job(b.x1() - 1, b.z1() - 1, facing(B("smoker"), Direction.NORTH), "butcher");
        r.anywhere(Inside.barrel());
        yard.woodpile(w - 1, 2, 3, Direction.EAST);
    }

    /** Wash-house: a roof on posts over a stone basin with washing stones. */
    private void washHouse() {
        int w = k.w, d = k.d;
        Box b = new Box(1, 1, w - 2, d - 2);
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, (b.in(x, z) ? l.quoin : f.mix(Look.name(l.p.rubble()), Look.name(l.p.dressed()), 20)).at(x, -1, z));
        for (Direction q : new Direction[]{Direction.EAST, Direction.NORTH, Direction.WEST}) sh.posts(f.face(b, q), 3, 3);
        Face back = f.face(b, Direction.SOUTH);
        sh.side(back, 0, 2, Wall.STONE, new boolean[back.n], Farm.filled(back.n), false);
        sh.plate(back, 3, Wall.STONE);
        sh.roof(b, 4, true, l.pitch == 1, 1, true);
        for (int x = 2; x <= w - 3; x++) for (int z = 3; z <= d - 3; z++) {
            boolean rim = x == 2 || x == w - 3 || z == 3;
            k.set(x, -1, z, l.p.rubble());
            k.set(x, 0, z, rim ? (z == 3 && x % 2 == 1 ? stair(l.stoneStair, Direction.SOUTH, false) : l.quoin.at(x, 0, z)) : B("water"));
        }
        k.set(w / 2, 1, d - 2, l.quoin.at(0, 0, 0));
        k.set(w / 2, 2, 2, hanging(B("lantern")));
        k.set(w / 2, 2, d - 3, hanging(B("lantern")));
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Kiln: a round, tapering stone oven with a stoking arch, sticks and wares beside it. */
    private void kiln() {
        int c = k.w / 2;
        for (int x = 0; x < k.w; x++) for (int z = 0; z < k.d; z++) k.set(x, -1, z, B(k.h(x, 1, z) < 0.4 ? "coarse_dirt" : k.h(x, 1, z) < 0.7 ? "gravel" : Look.name(l.p.rubble())));
        Paint m = l.p.rock() == com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.LIMESTONE ? l.stone : f.mix("bricks", Look.name(l.p.rubble()), 25);
        double[] r = {3.3, 3.3, 3.2, 2.8, 2.4, 1.8, 1.45};
        for (int y = 0; y < r.length; y++) for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            double q = Math.sqrt(x * x + z * z);
            if (q > r[y]) continue;
            boolean wallCell = q > r[y] - 1.25 || y > 0 && q > r[Math.min(y + 1, r.length - 1)] - 0.6;
            k.set(c + x, y, c + z, wallCell ? (y < 2 ? l.stone : m).at(c + x, y, c + z) : l.p.rubble());   // stacked ware inside
        }
        // stoking arch
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 2; y++) k.set(c + s, y, 1, l.p.dressed());
        k.set(c, 2, 1, l.p.dressed());
        k.set(c, 1, 1, stair(l.p.dressedStairs(), Direction.SOUTH, true));
        k.set(c, 0, 1, Frame.AIR);
        k.set(c, 0, 2, B("campfire"));
        k.set(c, 1, 2, l.p.dressed());
        k.set(c, 6, c, B("campfire"));
        k.set(c, 5, c, m.at(0, 0, 0));
        k.job(1, 0, 1, facing(B("stonecutter"), Direction.NORTH), "mason", 1, 0);
        k.set(k.w - 2, 0, 1, B("decorated_pot"));
        k.set(k.w - 1, 0, 2, B("decorated_pot"));
        k.set(k.w - 1, 0, 1, B("bricks"));
        k.set(0, 0, 1, l.fence);
        k.set(0, 1, 1, B("lantern"));
        yard.woodpile(k.w - 1, 4, 3, Direction.EAST);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    // ================================================================================================= at the water

    /** Boat shed: board walls, open to the water, a boat on the slip. */
    private void boatShed() {
        int w = k.w, d = k.d, c = w / 2;
        Box b = new Box(0, 1, w - 1, d - 1);
        for (int x = 1; x < w - 1; x++) for (int z = 1; z < d; z++) k.set(x, -1, z, x == c - 1 || x == c + 1 ? Frame.log(l.post, Direction.Axis.Z) : B(k.h(x, 1, z) < 0.5 ? "gravel" : "coarse_dirt"));
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) {
            Face a = f.face(b, q);
            int[] p = Frame.posts(a.n, 3);
            for (int i = 0; i < a.n; i++) { a.paint(i, 0, l.plinth); for (int y = 1; y < 3; y++) a.set(i, y, 0, Frame.has(p, i) ? l.post : y == 1 || i % 3 != 1 ? l.board : l.fence); }
            sh.plate(a, 3, Wall.BOARDS);
        }
        for (int z : new int[]{1, d - 1}) for (int x = 0; x < w; x++) k.set(x, 3, z, Frame.log(l.post, Direction.Axis.X));
        if (l.flat) sh.roof(b, 4, false, false, 0, false);
        else { boolean t = l.turf; sh.cover(4, false, new Shell.Part(new Box(1, 1, w - 2, d - 1), false, false, 1, 0)); }
        // boat on the stocks
        BlockState hull = B("spruce_stairs"), side = B("spruce_slab");
        for (int z = 4; z <= 8 && z < d - 1; z++) {
            boolean bow = z == 4, stern = z == Math.min(8, d - 2);
            k.set(c, 0, z, bow ? stair(hull, Direction.NORTH, true) : stern ? stair(hull, Direction.SOUTH, true) : bottom(side));
            if (!bow) { k.set(c - 1, 0, z, stair(hull, Direction.WEST, true)); k.set(c + 1, 0, z, stair(hull, Direction.EAST, true)); }
            if (bow) k.set(c, 1, z, bottom(side));
        }
        k.put(c, 1, 6, bottom(side));
        k.job(1, 0, 2, Inside.barrel(), "fisherman", 2, 2);
        k.set(w - 2, 0, 2, Inside.barrel());
        k.set(w - 2, 1, 2, B("lantern"));
        k.set(c, 2, d - 2, hanging(B("lantern")));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
    }

    /** Watermill: stone below, timber above, the wheel on its axle behind the house over the water. */
    private void watermill() {
        int w = k.w, c = w / 2, hd = k.d - 2;
        k.view(0, 0, w, hd, Direction.NORTH, () -> {
            House h = new House(sh);
            h.plain = true;
            h.front = 1;
            h.draw();
        });
        wheel(c, k.d - 1, hd);
        // millstones inside, on the ground floor
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** The water wheel in row z on its axle, which goes into the wall in row {@code wall}. */
    void wheel(int c, int z, int wall) {
        int cy = 2, w = k.w;
        BlockState rim = B("spruce_planks"), board = B("spruce_slab"), axle = Frame.log(B("stripped_spruce_log"), Direction.Axis.Z);
        for (int x = -4; x <= 4; x++) for (int y = -4; y <= 4; y++) {
            double r = Math.sqrt(x * x + y * y);
            if (r > 3.6 || c + x < 0 || c + x >= w) continue;
            int yy = cy + y;
            if (r > 2.5) k.set(c + x, yy, z, (x + y & 1) == 0 ? rim : y > 0 ? top(board) : bottom(board));
            else if (x == 0 || y == 0) k.set(c + x, yy, z, B("spruce_fence"));
            else k.put(c + x, yy, z, Frame.AIR);
        }
        for (int q = z; q >= wall - 2; q--) if (q >= z - 2 || k.at(c, cy, q).isAir() || Kit.full(k.at(c, cy, q))) k.set(c, cy, q, axle);
        // the bearing post of the axle and the flume above the wheel
        k.set(c, cy, z, Frame.log(B("spruce_log"), Direction.Axis.Z));
        for (int y = -1; y < cy; y++) k.set(c, y, z - 1, l.stone.at(c, y, z - 1));
    }

    // ================================================================================================= windmill

    /** Windmill: a tapering round tower of stone or boards, a turning cap, four lattice sails before the front. */
    private void windmill() {
        int cx = k.w / 2, cz = 8, tall = 10;
        boolean stone = l.t != Tradition.BOREAL && l.t != Tradition.WET_HILLS && k.chance(0.7);
        Paint m = l.single == Wall.LIME || l.single == Wall.MUD ? l.infill : stone ? l.stone : l.boards, base = l.stone;
        double r0 = 4.35, r1 = 3.35;
        for (int y = -1; y <= tall; y++) {
            double r = r0 + (r1 - r0) * Math.max(0, y) / tall;
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                double q = Math.sqrt(x * x + z * z);
                if (q > r) continue;
                boolean in = q <= r - 1.12;
                boolean floor = y == 3 || y == 7;
                if (y == -1) k.set(cx + x, y, cz + z, l.floor.at(x, y, z));
                else if (!in) k.set(cx + x, y, cz + z, y == 3 || y == 7 ? Frame.log(l.post, Math.abs(x) > Math.abs(z) ? Direction.Axis.Z : Direction.Axis.X) : (y < 3 ? base : m).at(cx + x, y, cz + z));
                else k.set(cx + x, y, cz + z, floor ? l.board : Frame.AIR);
            }
        }
        // cap
        f.cone(cx, cz, 4.4, tall + 1, 2, l.flat || l.t == Tradition.STEPPE ? shingle() : l.tile);
        // door, windows
        Face a = f.new Face(cx, cz - 4, 1, Direction.NORTH);
        for (int s = -1; s <= 1; s++) k.set(cx + s, 2, cz - 4, Frame.log(l.post, Direction.Axis.X));
        f.door(a, 0, 0, l.door, false);
        for (int y : new int[]{5, 9}) for (int s = -1; s <= 1; s += 2) {
            for (int x = 4; x >= 2; x--) if (!k.free(cx + s * x, y, cz)) { k.set(cx + s * x, y, cz, l.pane); break; }
        }
        // ladder up through both floors
        for (int y = 0; y <= 7; y++) k.set(cx, y, cz + 2, y == 3 || y == 7 ? facing(B("ladder"), Direction.NORTH) : facing(B("ladder"), Direction.NORTH));
        for (int y = 0; y <= 8; y++) if (k.free(cx, y, cz + 3)) k.set(cx, y, cz + 3, l.board);
        // rooms
        Room r = in.room(new Box(cx - 2, cz - 2, cx + 2, cz + 2), 0, 3, new int[]{cx, cz - 2}, new int[]{cx, cz - 3}, new int[]{cx, cz + 1});
        r.beds(k.s.type().beds(k.s.variant()));
        r.job(cx + 2, cz, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5), "farmer");
        r.anywhere(B("chest"));
        r.anywhere(Inside.barrel());
        r.lamp(cx - 1, cz);
        Room u = in.room(new Box(cx - 2, cz - 2, cx + 2, cz + 1), 4, 7);
        u.put(cx, cz - 1, B("smooth_stone"));
        k.set(cx, 5, cz - 1, bottom(B("smooth_stone_slab")));
        u.anywhere(Inside.barrel());
        u.anywhere(B("hay_block"));
        u.lamp(cx + 1, cz);
        Room t = in.room(new Box(cx - 1, cz - 1, cx + 1, cz + 1), 8, 11);
        t.lamp(cx + 1, cz);
        // axle and sails
        int hub = 9, sz = 2;   // the arms, the lattice lies on their front
        boolean spread = k.chance(0.4);
        for (int z = sz; z <= cz - 1; z++) k.set(cx, hub, z, Frame.log(B("stripped_spruce_log"), Direction.Axis.Z));
        k.set(cx, hub, sz - 1, Frame.log(B("spruce_log"), Direction.Axis.Z));
        BlockState slat = l.t == Tradition.TROPICS ? B("bamboo_trapdoor") : B("oak_trapdoor"), cloth = B("white_wool");
        for (int arm = 0; arm < 4; arm++) {
            int ax = arm == 0 ? 1 : arm == 2 ? -1 : 0, ay = arm == 1 ? 1 : arm == 3 ? -1 : 0, px = -ay, py = ax;
            for (int i = 1; i <= 6; i++) {
                int x = cx + ax * i, y = hub + ay * i;
                k.set(x, y, sz, B("spruce_fence"));
                if (i < 2) continue;
                for (int q = 0; q < 2; q++) k.set(x + px * q, y + py * q, sz - 1, q == 1 && i > 2 && spread ? cloth : Kit.shutter(slat, Direction.NORTH));
            }
        }
        k.doorAt(cx, cz - 5, BuildingCatalogue.DOOR_FRONT);
    }

    private Frame.Cover shingle() {
        return new Frame.Cover(Frame.plain(B("spruce_slab")), Frame.plain(B("spruce_stairs")), Frame.plain(B("spruce_planks")), B("spruce_slab"));
    }
}
