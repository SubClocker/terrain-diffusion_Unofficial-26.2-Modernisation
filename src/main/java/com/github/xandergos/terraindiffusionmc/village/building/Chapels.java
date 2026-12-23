package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Chapels with a purpose of their own: the one at the harbour, with a ship under its open roof, a light in the gable and a bell for foggy
 * days; and the burial ground of a village, a yard of stones and grass behind a low wall with a small chapel at its end.
 */
final class Chapels {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final int w, d, c;

    private Chapels(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.w = k.w;
        this.d = k.d;
        this.c = w / 2;
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Chapels b = new Chapels(new Kit(s, canvas));
        if (s.variant() == 3) b.harbour(); else b.rest();
        b.k.flush();
    }

    private boolean timber() { return l.t == Tradition.BOREAL || l.t == Tradition.NORTH_COAST || l.t == Tradition.TROPICS; }

    private Wall wall() {
        return l.t == Tradition.BOREAL ? Wall.LOGS : l.single == Wall.LIME || l.single == Wall.MUD ? l.single : l.t == Tradition.TROPICS || l.t == Tradition.NORTH_COAST ? Wall.BOARDS : Wall.STONE;
    }

    private BlockState candles(int n) { return B("white_candle").trySetValue(BlockStateProperties.CANDLES, n).trySetValue(BlockStateProperties.LIT, true); }

    // ================================================================================================= at the harbour

    /** Nine by thirteen: one room seven wide, the gable and the door to the water, a paved step before it. */
    private void harbour() {
        Box b = new Box(1, 3, w - 2, d - 2);
        Wall q = wall();
        int high = l.flat ? 6 : 5, back = b.z1() - 1;
        for (int x = 1; x < w - 1; x++) for (int z = 0; z < 3; z++) k.set(x, -1, z, z == 0 || x == 1 || x == w - 2 ? l.p.dressed() : l.stone.at(x, -1, z));
        sh.simple(b, high, q, false, false, 1, false, l.flat);
        Face front = f.face(b, Direction.NORTH);
        int m = front.n / 2;
        sh.door(front, m, k.roll(1) < 0.5);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        // narrow windows, and one over the altar
        for (Direction e : new Direction[]{Direction.EAST, Direction.WEST}) {
            Face a = f.face(b, e);
            for (int i : new int[]{2, a.n - 3}) if (a.free(i, 2, 1)) for (int y = 2; y < 4; y++) a.set(i, y, 0, l.flat ? l.bars : l.pane);
        }
        Face end = f.face(b, Direction.SOUTH);
        for (int y = 2; y < 4; y++) end.set(end.n / 2, y, 0, l.flat ? l.bars : l.pane);
        // the light for those who come home late: a lamp behind glass over the door
        if (!l.flat) {
            front.set(m, high + 1, 0, l.pane);
            k.set(c, high, b.z0() + 1, Frame.log(l.post, Direction.Axis.X));
            for (int s = -1; s <= 1; s += 2) for (int x = 1; x < 3; x++) k.set(c + s * x, high, b.z0() + 1, Frame.log(l.post, Direction.Axis.X));
            k.set(c, high + 1, b.z0() + 1, B("lantern"));
        } else front.set(m, 4, 0, B("lantern"));
        // the bell for foggy days between two posts, a seat to look over the water from
        boolean left = k.roll(2) < 0.5;
        int s = left ? -1 : 1, x0 = c + 3 * s;
        for (int x : new int[]{x0, x0 - 2 * s}) { k.set(x, 0, 1, l.stoneWall); for (int y = 1; y < 3; y++) k.set(x, y, 1, l.fence); }
        for (int x = Math.min(x0, x0 - 2 * s); x <= Math.max(x0, x0 - 2 * s); x++) k.set(x, 3, 1, Frame.log(l.post, Direction.Axis.X));
        k.set(x0 - s, 2, 1, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING).trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        k.set(x0, 4, 1, B("lantern"));   // seen from the water at night
        for (int x = 2; x < 4; x++) k.set(c - s * x, 0, b.z0() - 1, stair(l.boardStair, Direction.SOUTH, false));
        // ---- inside
        Room r = new Inside(sh).room(b.grow(-1), 0, high, new int[]{c, b.z0() + 1});
        for (int z = b.z0() + 1; z < back; z++) r.keep(c, z);
        BlockState cloth = B(k.roll(3) < 0.5 ? "blue_carpet" : "red_carpet");
        r.put(c, back, l.p.dressed());
        r.on(c, back, candles(4));
        for (int o = -1; o <= 1; o += 2) {
            r.put(c + o, back, k.flowerPot());
            for (int z = b.z0() + 3; z < back - 1; z += 2) for (int x = 1; x < 3; x++) r.put(c + o * x, z, stair(l.boardStair, Direction.NORTH, false));
        }
        r.put(c - 2, b.z0() + 1, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        r.put(c + 2, b.z0() + 1, Inside.barrel());
        for (int z = b.z0() + 1; z < back; z++) if (k.free(c, 0, z)) k.set(c, 0, z, cloth);
        ship((b.z0() + b.z1()) / 2, high, b);
        for (int o = -1; o <= 1; o += 2) k.set(c + 2 * o, high - 1, back, hanging(B("lantern")));
        for (int o = -2; o <= 2; o++) if (!l.flat) k.set(c + o, high, back, Frame.log(l.post, Direction.Axis.X));
    }

    /** A ship on two chains from the tie beams, a lamp under its keel. */
    private void ship(int z, int high, Box b) {
        int y = l.flat ? high - 3 : high - 2;
        for (int e = -2; e <= 2; e += 4) {
            if (!l.flat) for (int x = b.x0() + 1; x < b.x1(); x++) k.set(x, high, z + e, Frame.log(l.post, Direction.Axis.X));
            for (int v = y + 1; v < high; v++) k.set(c, v, z + e, B("iron_chain"));
            k.set(c, y, z + e, stair(l.boardStair, e < 0 ? Direction.SOUTH : Direction.NORTH, true));
        }
        for (int q = z - 1; q <= z + 1; q++) k.set(c, y, q, l.board);
        k.set(c, y + 1, z + 1, bottom(l.boardSlab));
        k.set(c, y + 1, z, B("white_banner"));
        k.set(c, y - 1, z, hanging(B("lantern")));
    }

    // ================================================================================================= where the dead of a village lie

    /** Fifteen by nineteen: rows of stones on either side of a path, a chapel at its end, a tree, a low wall round it all. */
    private void rest() {
        boolean dry = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA;
        BlockState ground = B(dry ? l.t == Tradition.DESERT ? "sand" : "coarse_dirt" : "grass_block");
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) { if (dry && l.t == Tradition.DESERT) k.set(x, -2, z, B("sandstone")); k.set(x, -1, z, ground); }
        edge(dry);
        // the path, worn at its edges
        Box b = new Box(c - 2, 12, c + 2, 16);
        for (int z = 0; z < b.z0(); z++) for (int x = c - 1; x <= c + 1; x++) if (x == c || z < 2 || z > b.z0() - 3 || k.h(x, 3, z) < 0.35) k.set(x, -1, z, x == c ? l.stone.at(x, -1, z) : B(dry ? "coarse_dirt" : "gravel"));
        // the chapel, one small room with a light
        Wall q = wall();
        sh.simple(b, 3, q, false, false, 1, false, true);
        Face front = f.face(b, Direction.NORTH);
        sh.door(front, front.n / 2, k.roll(1) < 0.5);
        if (q == Wall.LOGS) front.set(front.n / 2, 2, 0, Frame.log(l.log, Direction.Axis.X));   // no white block under the white plate: the two would make a sign
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        for (Direction e : new Direction[]{Direction.EAST, Direction.WEST}) f.face(b, e).set(2, 1, 0, l.flat ? l.bars : l.pane);
        Room r = new Inside(sh).room(b.grow(-1), 0, 3, new int[]{c, 13});
        r.keep(c, 14);
        r.put(c, 15, l.p.dressed());
        r.on(c, 15, candles(3));
        for (int o = -1; o <= 1; o += 2) r.put(c + o, 14, stair(l.boardStair, o < 0 ? Direction.WEST : Direction.EAST, false));
        r.put(c - 1, 15, k.flowerPot());
        r.lamp(c, 14);
        // a tree on one side, stones everywhere else
        boolean left = k.roll(2) < 0.5;
        int tx = left ? 2 : w - 3, tz = 15;
        k.set(tx, -1, tz, B("grass_block"));
        if (!k.tree(tx, 0, tz, l.t)) bush(tx, tz);
        for (int o = -1; o <= 1; o += 2) for (int x = 3; x < 6; x += 2) for (int z = 4; z < d - 1; z += 3) {
            int gx = c + o * x;
            if (Math.abs(gx - tx) < 3 && Math.abs(z - tz) < 4 || z > b.z0() - 2 && x < 4 || k.h(gx, 5, z) < 0.18) continue;
            grave(gx, z, dry);
        }
        // a seat by the chapel, water for the flowers
        int bx = left ? c + 4 : c - 4;
        if (k.free(bx, 0, 17)) for (int z = 16; z < 18; z++) k.set(left ? c + 3 : c - 3, 0, z, stair(l.boardStair, left ? Direction.WEST : Direction.EAST, false));
        k.set(left ? c + 2 : c - 2, 0, 3, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 2));
    }

    /** What closes the yard: dry stones, a hedge or pales, knee-high, with a gap at the path between two posts. */
    private void edge(boolean dry) {
        double q = k.roll(3);
        int kind = timber() ? q < 0.65 ? 2 : 0 : !dry && q < 0.25 ? 1 : 0;   // 0 stones, 1 hedge, 2 pales
        BlockState leaf = B(l.t == Tradition.TROPICS ? "jungle_leaves" : l.t == Tradition.INLAND ? "oak_leaves" : "azalea_leaves").trySetValue(BlockStateProperties.PERSISTENT, true);
        for (int x = 0; x < w; x++) for (int z = 1; z < d; z++) {
            if (x > 0 && x < w - 1 && z > 1 && z < d - 1 || z == 1 && x == c) continue;
            boolean post = z == 1 && Math.abs(x - c) == 1, corner = (x == 0 || x == w - 1) && (z == 1 || z == d - 1);
            if (post) {
                k.set(x, 0, z, kind == 2 ? l.post : l.quoin.at(x, 0, z));
                k.set(x, 1, z, kind == 2 ? l.fence : l.stoneWall);
                k.set(x, 2, z, B("lantern"));
            } else if (kind == 1) k.set(x, 0, z, leaf);
            else if (kind == 2) k.set(x, 0, z, corner ? l.post : l.fence);
            else if (corner || k.h(x / 3, 7, z / 3) < 0.6) { k.set(x, 0, z, l.stone.at(x, 0, z)); if (k.h(x, 8, z) < 0.9) k.set(x, 1, z, bottom(l.stoneSlab)); }
            else k.set(x, 0, z, l.stoneWall);
        }
    }

    /** A stone at the head, the ground before it raised and planted, or a slab over all of it. */
    private void grave(int x, int z, boolean dry) {
        double q = k.h(x, 6, z), u = k.h(x, 7, z);
        boolean old = k.h(x, 8, z) < 0.3 + 0.15 * l.age;
        if (timber() && q < 0.4) k.set(x, 0, z, B(old ? "spruce_fence" : "dark_oak_fence"));   // a post of wood
        else if (q < 0.5) k.set(x, 0, z, old && !dry ? B("mossy_cobblestone_wall") : l.stoneWall);
        else if (q < 0.92) k.set(x, 0, z, stair(old && !dry ? B("mossy_cobblestone_stairs") : l.stoneStair, Direction.SOUTH, false));
        else k.set(x, 0, z, l.p.dressed());
        if (u < 0.25) k.set(x, 0, z - 1, bottom(l.stoneSlab));
        else if (dry) { k.set(x, -1, z - 1, B("coarse_dirt")); if (u < 0.6) k.set(x, 0, z - 1, bottom(l.infill == null ? l.stoneSlab : l.infillSlab)); }
        else {
            k.set(x, -1, z - 1, B(u < 0.45 ? "podzol" : u < 0.7 ? "coarse_dirt" : "grass_block"));
            String[] plants = {"azure_bluet", "oxeye_daisy", "lily_of_the_valley", "white_tulip", "short_grass", "moss_carpet", "fern", "cornflower"};
            if (u > 0.35) k.set(x, 0, z - 1, B(plants[(int) (k.h(x, 9, z) * plants.length)]));
        }
    }

    private void bush(int x, int z) {
        BlockState leaf = B("azalea_leaves").trySetValue(BlockStateProperties.PERSISTENT, true);
        k.set(x, 0, z, leaf);
        k.set(x, 1, z, leaf);
    }
}
