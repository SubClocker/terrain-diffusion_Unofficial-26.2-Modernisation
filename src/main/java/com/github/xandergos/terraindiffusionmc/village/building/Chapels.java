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

/** The chapel at a harbour, with a ship under its open roof, a light in the gable and a bell for foggy days. */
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
        b.harbour();
        b.k.flush();
    }

    /** Walls of the region that suit one plain room. */
    static Wall wall(Look l) {
        return l.t == Tradition.BOREAL ? Wall.LOGS : l.single == Wall.LIME || l.single == Wall.MUD ? l.single : l.t == Tradition.TROPICS || l.t == Tradition.NORTH_COAST ? Wall.BOARDS : Wall.STONE;
    }

    private BlockState candles(int n) { return B("white_candle").trySetValue(BlockStateProperties.CANDLES, n).trySetValue(BlockStateProperties.LIT, true); }

    // ================================================================================================= at the harbour

    /** Nine by thirteen: one room seven wide, the gable and the door to the water, a paved step before it. */
    private void harbour() {
        Box b = new Box(1, 3, w - 2, d - 2);
        Wall q = wall(l);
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
        // the bell for foggy days between two posts, on a flat roof in an arch over the door; a seat to look over the water from
        int s = k.roll(2) < 0.5 ? -1 : 1, x0 = c + 3 * s;
        BlockState bell = B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING).trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        if (l.flat) {
            rim(k, l, b, high);
            if (l.t == Tradition.DESERT && k.roll(4) < 0.6) f.dome(c, b.z1() - 3, 2.35, high + 1, 0.8, new Frame.Cover(Frame.plain(l.infillSlab), Frame.plain(l.infillSlab), l.infill, l.infillSlab));
            for (int x = -1; x <= 1; x += 2) { for (int y = 1; y < 3; y++) k.set(c + x, high + y, b.z0(), l.infill.at(c + x, high + y, b.z0())); k.set(c + x, high + 3, b.z0(), bottom(l.infillSlab)); }
            k.set(c, high + 1, b.z0(), Frame.AIR);
            k.set(c, high + 3, b.z0(), l.infill.at(c, high + 3, b.z0()));
            k.set(c, high + 4, b.z0(), bottom(l.infillSlab));
            k.set(c, high + 2, b.z0(), bell);
        } else {
            for (int x : new int[]{x0, x0 - 2 * s}) { k.set(x, 0, 1, l.stoneWall); for (int y = 1; y < 3; y++) k.set(x, y, 1, l.fence); }
            for (int x = Math.min(x0, x0 - 2 * s); x <= Math.max(x0, x0 - 2 * s); x++) k.set(x, 3, 1, Frame.log(l.post, Direction.Axis.X));
            k.set(x0 - s, 2, 1, bell);
            k.set(x0, 4, 1, B("lantern"));   // seen from the water at night
        }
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
        int mid = (b.z0() + b.z1()) / 2, beam = l.flat ? high : high + 1;
        if (!l.flat) for (int z = mid - 1; z <= mid + 1; z += 2) for (int x = b.x0() + 1; x < b.x1(); x++) if (k.free(x, beam, z)) k.set(x, beam, z, Frame.log(l.post, Direction.Axis.X));
        ship(k, l, c, l.flat ? beam - 3 : beam - 2, mid, 1, beam, beam, !l.flat);
        if (l.flat) k.set(c, high - 1, b.z0() + 1, hanging(B("lantern")));
        for (int o = -1; o <= 1; o += 2) k.set(c + 2 * o, high - 1, back, hanging(B("lantern")));
        for (int o = -2; o <= 2; o++) if (!l.flat) k.set(c + o, high, back, Frame.log(l.post, Direction.Axis.X));
    }

    /** A ship three or five long ({@code half} 1 or 2) on two chains that end below the rows given: hull, sail, a raised deck on the longer one, a lamp under the keel. */
    static void ship(Kit k, Look l, int c, int y, int z, int half, int bow, int stern, boolean lamp) {
        for (int e = -half; e <= half; e += 2 * half) {
            for (int v = y + 1; v < (e < 0 ? bow : stern); v++) k.set(c, v, z + e, B("iron_chain"));
            k.set(c, y, z + e, stair(l.boardStair, e < 0 ? Direction.SOUTH : Direction.NORTH, true));
        }
        for (int q = z - half + 1; q < z + half; q++) k.set(c, y, q, l.board);
        if (half > 1) k.set(c, y + 1, z + 1, bottom(l.boardSlab));
        k.set(c, y + 1, z, B("white_banner"));
        if (lamp) k.set(c, y - 1, z, hanging(B("lantern")));
    }

    /** The edge of a flat roof as a low, even rim. */
    static void rim(Kit k, Look l, Box b, int deck) {
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            if (b.inside(x, z)) continue;
            k.set(x, deck + 1, z, bottom(l.infillSlab));
            for (int y = 2; y < 4; y++) k.set(x, deck + y, z, Frame.AIR);
        }
    }
}
