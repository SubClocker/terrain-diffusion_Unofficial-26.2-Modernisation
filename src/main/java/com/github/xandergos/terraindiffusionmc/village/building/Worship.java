package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Cover;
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
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Older churches, plain and without texts, each after the one plan its region had: a steep stone hall with a bell gable in the
 * mountains; stacked steep shingle roofs in the north; white boards and a pointed tower on the cold coast; earthen halls with a
 * tower in the dry countries; stepped pyramid roofs over an open hall in the tropics. And the small chapel by the road.
 * {@link Church} draws all others.
 */
final class Worship {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    /** 0 wayside, 1 chapel, 2 church, 3 large church. */
    private final int size;

    private Worship(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.size = switch (k.s.type()) { case WAYSIDE_CHAPEL -> 0; case CHAPEL -> 1; default -> k.s.width() < 19 ? 2 : 3; };
    }

    /** Whether a church is built after the old plan of its region; it was made for three of the sizes. */
    static boolean old(Kit k) {
        BuildingSite s = k.s;
        if (s.type() == BuildingType.WAYSIDE_CHAPEL) return true;
        return switch (s.palette().tradition()) { case HIGHLAND, BOREAL, DESERT, SAVANNA, TROPICS, NORTH_COAST -> true; default -> false; } && (s.type() == BuildingType.CHAPEL ? s.variant() == 0 : s.type() == BuildingType.CHURCH && (s.variant() == 1 || s.variant() == 3)) && k.roll(209) < 0.2;
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        if (s.type() == BuildingType.WAYSIDE_CHAPEL && s.variant() > 0) { Wayside.draw(s, c); return; }
        if (s.type() == BuildingType.CHAPEL && s.variant() > 2) { Chapels.draw(s, c); return; }
        if (!old(new Kit(s, c))) { Church.draw(s, c); return; }
        Worship b = new Worship(new Kit(s, c));
        if (b.size == 0) b.wayside();
        else switch (s.palette().tradition()) {
            case HIGHLAND -> b.mountain();
            case BOREAL -> b.stave();
            case DESERT, SAVANNA -> b.earthen();
            case TROPICS -> b.stepped();
            default -> b.boarded();
        }
        if (s.garden() > 0) new Yard(b.sh).garden();
        b.k.flush();
    }

    // ================================================================================================= shared parts

    private void put(int x, int y, int z, BlockState b) { if (k.free(x, y, z)) k.set(x, y, z, b); }

    /** A wall of one paint with squared corners. */
    private void walls(Box b, int y0, int y1, Paint p, Paint corner) {
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) for (int y = y0; y <= y1; y++) a.paint(i, y, i == 0 || i == a.n - 1 ? corner : p);
        }
    }

    /** A tall window: glass in the wall under a level hood mould, a sill below. */
    private void window(Face a, int i, int y0, int y1, BlockState mould, int sill) {
        for (int y = y0; y <= y1; y++) a.set(i, y, 0, l.pane);
        int half = l.t == Tradition.STEPPE ? 0 : 1;
        for (int j = i - half; j <= i + half; j++) a.put(j, y1 + 1, 1, bottom(sill(mould)));
        if (sill > 0) a.put(i, y0 - 1, 1, top(sill(mould)));
    }

    private BlockState sill(BlockState stairs) {
        BlockState s = B(Look.name(stairs).replace("_stairs", "_slab"));
        return s.isAir() ? l.stoneSlab : s;
    }

    /** An opening from i0 to i1 with rounded upper corners, {@code h} blocks high. */
    private void arch(Face a, int i0, int i1, int h, BlockState mould) {
        for (int i = i0; i <= i1; i++) for (int y = 0; y < h; y++) a.set(i, y, 0, Frame.AIR);
        if (i1 - i0 < 1) return;
        a.set(i0, h - 1, 0, stair(mould, Direction.WEST, true));
        a.set(i1, h - 1, 0, stair(mould, Direction.EAST, true));
    }

    /** Benches on both sides of a middle aisle, looking to the far end. */
    private void benches(Room r, int cx, int half, int z0, int z1) {
        for (int z = z0; z <= z1; z += 2) for (int x = r.x0; x < r.x0 + r.nx; x++) {
            if (Math.abs(x - cx) <= half || !r.has(x, z)) continue;
            if (x == r.x0 || x == r.x0 + r.nx - 1) continue;
            r.put(x, z, stair(l.boardStair, Direction.NORTH, false));
        }
    }

    /** The table at the far end on a step, two candles, the reader's desk. */
    private void sanctuary(Room r, int cx, int z) {
        r.put(cx, z, B(Look.name(l.p.dressed()).contains("diorite") ? "polished_diorite" : "chiseled_stone_bricks"));
        r.on(cx, z, B("white_candle").trySetValue(BlockStateProperties.LIT, true).trySetValue(BlockStateProperties.CANDLES, 3));
        r.job(cx + 1, z, B("brewing_stand"), "cleric");
        r.put(cx - 1, z, B(l.cloth + "_carpet"));
        r.job(cx - 2, z - 2, Kit.facing(B("lectern"), Direction.NORTH), "librarian");
    }

    /** Lamps on chains down the middle of a high room. */
    private void lamps(int x, int z0, int z1, int step, int roof, int y) {
        for (int z = z0; z <= z1; z += step) {
            if (!k.free(x, y, z)) continue;
            k.set(x, y, z, hanging(B("lantern")));
            for (int yy = y + 1; (yy < roof || k.roofTopY(x, z) > yy) && k.free(x, yy, z); yy++) k.set(x, yy, z, B("iron_chain"));
        }
    }

    /** A bell under a beam, and the floor it is rung from. */
    private void bell(int x, int y, int z) {
        k.set(x, y, z, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
    }

    /** Ladder on the north side of the wall cell (x, z + 1), rows y0..y1, through any floor. */
    private void ladder(int x, int z, int y0, int y1) {
        for (int y = y0; y <= y1; y++) k.set(x, y, z, Kit.facing(B("ladder"), Direction.NORTH));
    }

    private Cover shingles(String wood) {
        return new Cover(Frame.plain(B(wood + "_slab")), Frame.plain(B(wood + "_stairs")), Frame.plain(B(wood + "_planks")), B("spruce_slab"));
    }

    /** Round solid layers from row y0 up: bulbs, spires, finials. */
    private void turned(int cx, int cz, int y0, Paint p, double... radius) {
        for (int i = 0; i < radius.length; i++) for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++)
            if (x * x + z * z <= radius[i] * radius[i] + 0.1) k.set(cx + x, y0 + i, cz + z, p.at(cx + x, y0 + i, cz + z));
    }

    private Room nave(Box b, int ceiling, int doorX, int doorZ) {
        return in.room(b.grow(-1), 0, ceiling, new int[]{doorX, doorZ}, new int[]{doorX, doorZ + 1});
    }

    // ================================================================================================= by the road

    /** Wayside chapel: one small room open to the road under an arch, a bench, a light. */
    private void wayside() {
        int w = k.w, d = k.d, c = w / 2;
        Box b = new Box(0, 1, w - 1, d - 1);
        Wall q = l.t == Tradition.BOREAL ? Wall.LOGS : l.single == Wall.LIME || l.single == Wall.MUD ? l.single : l.t == Tradition.TROPICS ? Wall.BOARDS : Wall.STONE;
        sh.simple(b, 3, q, false, false, 1, l.t == Tradition.INLAND || l.t == Tradition.WET_HILLS || l.t == Tradition.STEPPE || l.t == Tradition.TROPICS, true);
        Face a = f.face(b, Direction.NORTH);
        sh.opening(a, c, c, 3);
        if (q == Wall.STONE || q == Wall.LIME || q == Wall.MUD) a.paint(c, 3, l.quoin);
        for (int s = -1; s <= 1; s += 2) a.set(c + s, 1, 0, l.bars);
        Room r = in.room(b.grow(-1), 0, 3);
        r.keep(c, 2);
        r.put(c, d - 2, l.p.dressed());
        r.on(c, d - 2, B("lantern"));
        r.put(c - 1, d - 2, k.flowerPot());
        r.put(c + 1, d - 2, k.flowerPot());
        for (int s = -1; s <= 1; s += 2) r.put(c + s, 3, stair(l.boardStair, s < 0 ? Direction.WEST : Direction.EAST, false));
        r.lamp(c, 3);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        if (!l.flat && (l.t == Tradition.COAST || l.t == Tradition.HIGHLAND)) {   // a bell in a little arch over the gable
            int t = k.roofTopY(c, 1) + 1;
            for (int s = -1; s <= 1; s += 2) for (int y = k.roofTopY(c + s, 1) + 1; y <= t; y++) k.set(c + s, y, 1, l.stoneWall);
            for (int x = c - 1; x <= c + 1; x++) k.set(x, t + 1, 1, bottom(l.tile.slab().at(x, t + 1, 1)));
            bell(c, t, 1);
        }
        if (l.flat) f.dome(c, (b.z0() + b.z1()) / 2, 1.6, 5, 1, new Cover(Frame.plain(l.infillSlab), Frame.plain(l.infillSlab), l.infill, l.infillSlab));
    }

    /** A board ceiling with the round opening of a dome in it. */
    private void ceilingAround(Box b, int y, int cx, int cz, double r) {
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) {
            double q = (x - cx) * (x - cx) + (z - cz) * (z - cz);
            if (r > 0 && q < (r - 0.7) * (r - 0.7)) continue;
            k.set(x, y, z, bottom(l.boardSlab));
        }
    }

    /** The double door (single in a chapel) under a round head. */
    private void door(Face a, int i, BlockState mould) {
        for (int y = 0; y < 4; y++) for (int j = i - 1; j <= i + 1; j++) if (a.plot(j, 1)) a.set(j, y, 1, Frame.AIR);
        a.set(i, 2, 0, l.p.dressed());
        f.door(a, i, 0, l.door, false);
        int half = l.t == Tradition.STEPPE ? 0 : 1;
        for (int j = i - half; j <= i + half; j++) a.put(j, 2, 1, top(sill(mould)));
        k.doorAt(a.px(i, 1), 0, BuildingCatalogue.DOOR_FRONT);
    }

    private void furnish(Room r, int cx, int altar, int z0, int z1) {
        for (int z = r.z0; z < r.z0 + r.nz; z++) r.keep(cx, z);
        r.cell[cx - r.x0][altar - r.z0] = 0;
        sanctuary(r, cx, altar);
        benches(r, cx, size == 1 ? 0 : 1, z0, Math.min(altar - 3, z1 + 40));
    }

    // ================================================================================================= mountains

    /** A steep stone hall under slate with stepped buttresses, a bell in the gable. */
    private void mountain() {
        int w = k.w, d = k.d, c = w / 2, high = size == 1 ? 4 : size == 2 ? 5 : 6, e = size == 1 ? 1 : size == 2 ? 2 : 3;
        int z0 = size == 1 ? 1 : 4, z1 = d - 2 - (size == 1 ? 0 : 3);
        Box b = new Box(e, z0, w - 1 - e, z1);
        BlockState mould = B(l.p.dressedStem() + "_stairs");
        Cover slate = new Cover(Frame.plain(B("deepslate_tile_slab")), Frame.plain(B("deepslate_tile_stairs")), Frame.plain(B("deepslate_tiles")), B("spruce_slab"));
        Cover roof = k.chance(0.6) ? slate : l.tile;
        f.floor(b, -1, f.mix(Look.name(l.p.dressed()), Look.name(l.p.rubble()), 25));
        f.hollow(b, 0, high + 1);
        walls(b, 0, high, l.stone, l.quoin);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) {
            Face a = f.face(b, q);
            int[] ps = Frame.posts(a.n, 4);
            for (int i : ps) {   // buttresses, stepped back
                for (int y = 0; y < high - 1; y++) a.put(i, y, 1, l.quoin.at(a.px(i, 1), y, a.pz(i, 1)));
                a.put(i, high - 1, 1, stair(mould, Direction.SOUTH, false));
                if (size > 1) { for (int y = 0; y < 2; y++) a.put(i, y, 2, l.quoin.at(a.px(i, 2), y, a.pz(i, 2))); a.put(i, 2, 2, stair(mould, Direction.SOUTH, false)); }
            }
            for (int j = 0; j + 1 < ps.length; j++) window(a, (ps[j] + ps[j + 1]) / 2, 2, high - 2, mould, 1);
        }
        l.pitch = 2;
        Shell.Part main = new Shell.Part(b, false, false, 1, 1);
        Cover kept = l.tile;
        l.tile = roof;
        Paint old = sh.gable;
        sh.gable = l.stone;
        sh.cover(high + 1, false, main);
        sh.gable = old;
        // the choir, lower and narrower
        if (size > 1) {
            Box ch = new Box(b.x0() + 2, z1, b.x1() - 2, d - 2);
            f.floor(ch, -1, Frame.plain(l.p.dressed()));
            f.hollow(ch, 0, high - 1);
            walls(ch, 0, high - 1, l.stone, l.quoin);
            f.roofs(roof, new Roof(ch.x0() - 1, z1 + 1, ch.x1() + 1, d - 1, high - 1, 2, 0, Direction.WEST, Direction.EAST));
            f.upToRoof(f.face(ch, Direction.SOUTH), high, l.stone, l.stoneSlab);
            for (int x = ch.x0() + 1; x < ch.x1(); x++) { for (int y = 0; y < high - 1; y++) k.set(x, y, z1, Frame.AIR); for (int z = z1 + 1; z < d - 2; z++) k.set(x, high - 1, z, bottom(l.boardSlab)); }
            Face s = f.face(ch, Direction.SOUTH);
            window(s, s.n / 2, 1, high - 2, mould, 0);
        }
        l.tile = kept;
        ceilingAround(b, high + 1, c, 0, 0);
        Face front = f.face(b, Direction.NORTH);
        int di = c - b.x0();
        // a bell in an open arch on top of the front gable
        int g = k.roofTopY(c, z0) + 1;
        for (int s = -1; s <= 1; s += 2) for (int y = k.roofTopY(c + s, z0); y <= g + 1; y++) k.set(c + s, y, z0, l.quoin.at(c + s, y, z0));
        k.set(c, g + 2, z0, l.quoin.at(c, g + 2, z0));
        for (int s = -1; s <= 1; s += 2) k.set(c + s, g + 2, z0, stair(B("deepslate_tile_stairs"), s < 0 ? Direction.EAST : Direction.WEST, false));
        k.set(c, g + 3, z0, bottom(B("deepslate_tile_slab")));
        bell(c, g + 1, z0);
        front.set(di, high + 1, 0, l.pane);
        front.set(di, high + 2, 0, l.pane);
        door(front, di, mould);
        if (size > 1) {   // a gabled wooden porch
            Box po = new Box(c - 2, 1, c + 2, z0);
            for (int x = c - 2; x <= c + 2; x++) for (int z = 1; z < z0; z++) k.set(x, -1, z, l.p.dressed());
            for (int s = -1; s <= 1; s += 2) for (int z = 1; z < z0; z++) {
                k.set(c + 2 * s, 0, z, l.stone.at(c + 2 * s, 0, z));
                if (z % 2 == 1) for (int y = 1; y < 3; y++) k.set(c + 2 * s, y, z, l.post);
                k.set(c + 2 * s, 3, z, Frame.log(l.post, Direction.Axis.Z));
            }
            f.roofs(l.tile, new Roof(c - 3, 0, c + 3, z0 - 1, 3, 2, 0, Direction.WEST, Direction.EAST));
            k.set(c, 3, 2, hanging(B("lantern")));
        }
        Room r = nave(b, high, c, z0 + 1);
        furnish(r, c, z1 - 1, z0 + 2, z1);
        for (int s = -1; s <= 1; s += 2) lamps(c + s * (size == 1 ? 1 : 2), z0 + 3, z1 - 2, 6, high + 1, 4);
        if (size > 1) put(c, 3, d - 4, hanging(B("lantern")));
        if (size > 1) for (int y = 4; y < high - 1; y++) put(c, y, d - 4, B("iron_chain"));
    }

    // ================================================================================================= cold coast

    /** A small church of white boards on a stone foot, a tower with a pointed roof over the door, dark or red roofs. */
    private void boarded() {
        int w = k.w, d = k.d, c = w / 2, high = size == 1 ? 4 : size == 2 ? 5 : 6, e = size == 1 ? 1 : size == 2 ? 2 : 3, z0 = size == 1 ? 1 : 5, z1 = d - 2;
        Box b = new Box(e, z0, w - 1 - e, z1);
        Paint white = Frame.plain(B("pale_oak_planks")), corner = Frame.plain(B("stripped_pale_oak_log"));
        BlockState mould = B("pale_oak_stairs");
        Cover kept = l.tile, roof = shingles(k.chance(0.5) ? "mangrove" : "dark_oak");
        boolean turf = l.turf;
        l.turf = false;
        l.tile = roof;
        l.pitch = 2;
        f.floor(b, -1, Frame.plain(B("spruce_planks")));
        f.hollow(b, 0, high);
        walls(b, 0, high, white, corner);
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) a.paint(i, 0, l.plinth);
            if (q == Direction.NORTH) continue;
            int[] ps = Frame.posts(a.n, 4);
            for (int j = 0; j + 1 < ps.length; j++) if (q != Direction.SOUTH) window(a, (ps[j] + ps[j + 1]) / 2, 2, high - 2, mould, 1);
        }
        Paint old = sh.gable;
        sh.gable = white;
        sh.cover(high + 1, false, new Shell.Part(b, false, false, 1, 1));
        ceilingAround(b, high, c, 0, 0);
        Face front = f.face(b, Direction.NORTH);
        if (size == 1) {   // a little open turret on the ridge
            int g = k.roofTopY(c, 2);
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = g - 1; y <= g + 2; y++)
                k.set(c + x, y, 2 + z, x == 0 && z == 0 ? y == g - 1 ? B("spruce_planks") : Frame.AIR : y > g && (x == 0 || z == 0) && y < g + 2 ? Frame.AIR : white.at(0, 0, 0));
            k.set(c, g + 2, 2, B("spruce_planks"));
            bell(c, g + 1, 2);
            f.roofs(roof, new Roof(c - 2, 0, c + 2, 4, g + 3, 2, 0, Frame.SIDES));
            k.set(c, k.roofTopY(c, 2) + 1, 2, B("lightning_rod"));
            door(front, c - b.x0(), mould);
        } else {
            Box tw = new Box(c - 2, 1, c + 2, 5);
            int th = high + (size == 2 ? 7 : 9);
            for (int x = c - 1; x <= c + 1; x++) for (int z = 2; z < 5; z++) for (int y = 0; y <= th; y++) k.set(x, y, z, Frame.AIR);
            walls(tw, 0, th, white, corner);
            f.floor(tw, -1, Frame.plain(B("spruce_planks")));
            for (Direction q : Frame.SIDES) {
                Face a = f.face(tw, q);
                for (int i = 0; i < a.n; i++) { if (q != Direction.SOUTH) a.paint(i, 0, l.plinth); a.put(i, th - 4, 1, top(B("pale_oak_slab"))); }
                for (int y = th - 3; y < th; y++) a.set(2, y, 0, y == th - 3 ? B("pale_oak_fence") : Frame.AIR);
                if (q != Direction.SOUTH) window(a, 2, q == Direction.NORTH ? 4 : 5, 5, mould, 1);
            }
            for (int x = c - 1; x <= c + 1; x++) for (int z = 2; z < 5; z++) k.set(x, th - 4, z, B("spruce_planks"));
            for (int x = c - 1; x <= c + 1; x++) for (int y = 0; y < 3; y++) k.set(x, y, 5, y == 2 && x != c ? stair(mould, x < c ? Direction.WEST : Direction.EAST, true) : Frame.AIR);
            for (int x = c - 1; x <= c + 1; x++) k.set(x, th, 3, Frame.log(B("spruce_log"), Direction.Axis.X));
            bell(c, th - 1, 3);
            k.set(c + 1, th - 3, 3, B("lantern"));
            ladder(c + 1, 4, 0, th - 4);
            f.roofs(roof, new Roof(c - 3, 0, c + 3, 6, th + 1, 2, 0, Frame.SIDES));
            int g = k.roofTopY(c, 3) + 1;
            k.set(c, g, 3, B("dark_oak_fence"));
            k.set(c, g + 1, 3, B("lightning_rod"));
            door(f.face(tw, Direction.NORTH), 2, mould);
            k.set(c, 3, 3, hanging(B("lantern")));
            for (int y = 4; y < th - 4; y++) k.set(c, y, 3, B("iron_chain"));
        }
        sh.gable = old;
        l.tile = kept;
        l.turf = turf;
        Room r = nave(b, high, c, z0 + 1);
        furnish(r, c, z1 - 1, z0 + 2, z1);
        for (int s = -1; s <= 1; s += 2) lamps(c + s * (size == 1 ? 1 : 2), z0 + 2, z1 - 1, 5, high, 3);
    }

    // ================================================================================================= north

    /** Steep shingle roofs one above the other over a high timber hall with a low gallery round it. */
    private void stave() {
        int w = k.w, d = k.d, c = w / 2, low = 4, e = size == 1 ? 1 : 1;
        int in0 = size == 1 ? 1 : size == 2 ? 3 : 4, high = size == 1 ? 5 : size == 2 ? 9 : 11;
        l.pitch = 2;
        Cover shingle = new Cover(Frame.plain(B("dark_oak_slab")), Frame.plain(B("dark_oak_stairs")), Frame.plain(B("dark_oak_planks")), B("spruce_slab"), shingles("spruce"));
        Cover kept = l.tile;
        Paint board = Frame.plain(B("spruce_planks")), post = Frame.plain(B("spruce_log"));
        int z1 = d - 2;
        Box out = new Box(e, 1, w - 1 - e, z1), nave = size == 1 ? out : new Box(in0, 4, w - 1 - in0, z1 - 3);
        f.floor(out, -1, Frame.plain(B("spruce_planks")));
        f.hollow(out, 0, low);
        walls(out, 1, low - 1, board, post);
        for (Direction q : Frame.SIDES) {
            Face a = f.face(out, q);
            for (int i = 0; i < a.n; i++) { a.paint(i, 0, l.plinth); a.set(i, low, 0, Frame.log(B("spruce_log"), Direction.Axis.X)); }
            int[] ps = Frame.posts(a.n, 3);
            for (int i : ps) for (int y = 1; y < low; y++) a.set(i, y, 0, B("spruce_log"));
            for (int j = 0; j + 1 < ps.length; j++) { int i = (ps[j] + ps[j + 1]) / 2; if (!(q == Direction.NORTH && Math.abs(a.px(i, 0) - c) < 2)) a.set(i, 2, 0, l.pane); }
        }
        l.tile = shingle;
        if (size == 1) {
            sh.gable = board;
            sh.cover(low + 1, false, new Shell.Part(out, false, false, 1, 1));
            ceilingAround(out, low, c, 0, 0);
        } else {
            // the gallery's roof leans against the hall
            f.roofs(shingle, new Roof(0, 0, w - 1, d - 1, low, 2, 0, Frame.SIDES));
            for (int x = nave.x0(); x <= nave.x1(); x++) for (int z = nave.z0(); z <= nave.z1(); z++) for (int y = low; y < low + 14; y++) k.set(x, y, z, Frame.AIR);
            for (Direction q : Frame.SIDES) {
                Face a = f.face(nave, q);
                int[] ps = Frame.posts(a.n, 3);
                for (int i = 0; i < a.n; i++) {
                    boolean p = Frame.has(ps, i);
                    for (int y = low; y <= high; y++) a.set(i, y, 0, y == high ? Frame.log(B("spruce_log"), Direction.Axis.X) : p ? B("spruce_log") : B("spruce_planks"));
                    if (!p && y(i, ps)) for (int y = high - 2; y < high; y++) a.set(i, y, 0, l.pane);
                    if (p) for (int y = 0; y < low; y++) a.set(i, y, 0, B("stripped_spruce_log"));
                    else a.set(i, low - 1, 0, stair(B("spruce_stairs"), Frame.has(ps, i - 1) ? Direction.WEST : Direction.EAST, true));
                }
            }
            ringCeiling(out, nave, low);
            sh.gable = board;
            sh.cover(high + 1, false, new Shell.Part(nave, false, false, 1, 1));
            ceilingAround(nave, high, c, 0, 0);
        }
        l.tile = kept;
        // ridge turret with a spire
        int cz = size == 1 ? 3 : (nave.z0() + nave.z1()) / 2, g = k.roofTopY(c, cz), th = size == 1 ? 2 : 4;
        int half = size == 3 ? 2 : 1;
        for (int y = g - 1; y <= g + th; y++) for (int x = -half; x <= half; x++) for (int z = -half; z <= half; z++) {
            boolean edge = Math.max(Math.abs(x), Math.abs(z)) == half, corner = Math.abs(x) == half && Math.abs(z) == half;
            if (edge) k.set(c + x, y, cz + z, corner ? B("spruce_log") : y > g && y < g + th ? l.fence : B("spruce_planks"));
            else k.set(c + x, y, cz + z, y == g - 1 ? bottom(B("spruce_slab")) : Frame.AIR);
        }
        bell(c, g + th - 1, cz);
        for (int x = -half; x <= half; x++) k.set(c + x, g + th, cz, Frame.log(B("spruce_log"), Direction.Axis.X));
        f.roofs(shingle, new Roof(c - half - 1, cz - half - 1, c + half + 1, cz + half + 1, g + th + 1, 2, 0, Frame.SIDES));
        int s = k.roofTopY(c, cz) + 1;
        for (int y = 0; y < (size == 1 ? 1 : 3); y++) k.set(c, s + y, cz, B("dark_oak_fence"));
        k.set(c, s + (size == 1 ? 1 : 3), cz, B("lightning_rod"));
        Face front = f.face(out, Direction.NORTH);
        front.set(c - out.x0(), 2, 0, Frame.log(B("spruce_log"), Direction.Axis.X));
        f.door(front, c - out.x0(), 0, l.door, false);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        if (size > 1) {   // gable over the door
            f.roofs(shingle, new Roof(c - 3, 0, c + 3, 3, low, 2, 0, Direction.WEST, Direction.EAST));
            f.upToRoof(f.new Face(c - 2, 1, 5, Direction.NORTH), low + 1, board, B("spruce_slab"));
        }
        Room r = in.room(out.grow(-1), 0, low, new int[]{c, 2});
        furnish(r, c, z1 - (size == 1 ? 1 : 4), size == 1 ? 4 : 6, size == 1 ? z1 - 3 : z1 - 7);
        if (size == 1) lamps(c, 4, z1 - 2, 5, low, 3);
        else {
            for (int z = nave.z0() + 2; z < nave.z1(); z += 5) { put(c, 5, z, hanging(B("lantern"))); for (int y = 6; y < high; y++) put(c, y, z, B("iron_chain")); }
            for (int z = 3; z < d - 2; z += 5) for (int x : new int[]{e + 1, w - 2 - e}) put(x, low - 1, z, hanging(B("lantern")));
            put(c - 2, low - 1, z1 - 1, hanging(B("lantern")));
        }
    }

    private static boolean y(int i, int[] ps) {
        for (int j = 0; j + 1 < ps.length; j++) if (i == (ps[j] + ps[j + 1]) / 2) return true;
        return false;
    }

    /** Boards over the aisle between two boxes. */
    private void ringCeiling(Box out, Box inner, int y) {
        for (int x = out.x0() + 1; x < out.x1(); x++) for (int z = out.z0() + 1; z < out.z1(); z++) if (!inner.in(x, z)) k.set(x, y, z, bottom(B("spruce_slab")));
    }

    // ================================================================================================= dry countries

    /** An earthen hall of pillars behind a walled court, a square tower; tapering spires and beam ends in the grasslands. */
    private void earthen() {
        int w = k.w, d = k.d, c = w / 2, high = size == 1 ? 4 : size == 2 ? 5 : 6;
        boolean sudan = l.t == Tradition.SAVANNA;
        l.flat = true;
        int court = size == 1 ? 1 : d / 3 + 1;
        Box b = new Box(1, court, w - 2, d - 2);
        BlockState slab = l.infillSlab, mould = B(Look.name(slab).replace("_slab", "_stairs"));
        f.floor(b, -1, l.floor);
        f.hollow(b, 0, high);
        walls(b, 0, high, l.infill, l.infill);
        for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) a.paint(i, 0, l.foot); }
        sh.flat(b, List.of(), high, false);
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            int[] ps = Frame.posts(a.n, sudan ? 3 : 4);
            for (int i : ps) if (q == Direction.NORTH && Math.abs(a.px(i, 0) - c) < 2) continue; else if (sudan) {   // rounded buttresses ending in points over the parapet
                for (int y = 0; y <= high; y++) a.put(i, y, 1, l.infill.at(a.px(i, 1), y, a.pz(i, 1)));
                a.set(i, high + 2, 0, l.infill.at(a.px(i, 0), high + 2, a.pz(i, 0)));
                a.set(i, high + 3, 0, B(Look.name(slab).replace("_slab", "_wall")));
            } else a.set(i, high + 2, 0, l.infill.at(a.px(i, 0), high + 2, a.pz(i, 0)));
            for (int j = 0; j + 1 < ps.length; j++) {
                int i = (ps[j] + ps[j + 1]) / 2;
                if (q == Direction.NORTH && Math.abs(a.px(i, 0) - c) < 2 || q == Direction.SOUTH && Math.abs(a.px(i, 0) - c) < 2) continue;
                a.set(i, high - 2, 0, l.bars);
                if (sudan && size > 1) for (int y : new int[]{3, high - 1}) a.put(i, y, 1, Frame.log(B("stripped_acacia_log"), Direction.Axis.Z).trySetValue(BlockStateProperties.AXIS, Direction.Axis.Z));
            }
        }
        // the court
        if (size > 1) {
            Box y = new Box(1, 1, w - 2, court);
            for (int x = 1; x < w - 1; x++) for (int z = 1; z < court; z++) { k.set(x, -1, z, l.floor.at(x, -1, z)); }
            for (Direction q : new Direction[]{Direction.EAST, Direction.NORTH, Direction.WEST}) {
                Face a = f.face(y, q);
                for (int i = 0; i < a.n; i++) {
                    if (a.pz(i, 0) == court) continue;
                    for (int h = 0; h < 3; h++) a.paint(i, h, h == 0 ? l.foot : l.infill);
                    a.set(i, 3, 0, i % 2 == 0 ? l.infill.at(a.px(i, 0), 3, a.pz(i, 0)) : bottom(slab));
                }
            }
            Face gate = f.face(y, Direction.NORTH);
            int m = gate.n / 2;
            for (int i = m - 2; i <= m + 2; i++) for (int h = 0; h < 5; h++) gate.paint(i, h, l.infill);
            for (int i = m - 2; i <= m + 2; i++) gate.set(i, 5, 0, i % 2 == 0 ? l.infill.at(i, 5, 0) : bottom(slab));
            arch(gate, m - 1, m + 1, 3, mould);
            k.doorAt(gate.px(m, 1), 0, BuildingCatalogue.DOOR_FRONT);
            // a basin in the middle
            int bz = court / 2 + 1;
            if (court >= 7) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) k.set(c - 3 + x, 0, bz + z, x == 0 && z == 0 ? B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3) : bottom(slab));
            for (int s = -1; s <= 1; s += 2) { k.set(c + s * (w / 2 - 2), 0, court - 1, l.foot.at(0, 0, 0)); k.set(c + s * (w / 2 - 2), 1, court - 1, B("lantern")); }
        }
        // front: a high middle part, arches into the court
        Face front = f.face(b, Direction.NORTH);
        int m = front.n / 2;
        if (size == 1) { front.set(m, 2, 0, l.p.dressed()); f.door(front, m, 0, l.door, false); k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT); }
        else {
            for (int i = 0; i < front.n; i++) for (int y = 0; y < high; y++) if (front.plot(i, 1) && !front.free(i, y, 1) && Math.abs(i - m) < front.n / 2 - 1) front.set(i, y, 1, Frame.AIR);
            for (int i = 0; i < front.n; i++) if (k.at(front.px(i, 1), 0, front.pz(i, 1)).isAir()) front.set(i, -1, 1, l.floor.at(0, 0, 0));
            for (int j = -1; j <= 1; j++) { int at = m + j * 4; if (at - 1 > 0 && at + 1 < front.n - 1) arch(front, at - 1, at + 1, 3, mould); }
            for (int i = m - 2; i <= m + 2; i++) { front.paint(i, high + 1, l.infill); front.paint(i, high + 2, l.infill); front.set(i, high + 3, 0, i == m ? l.infill.at(0, 0, 0) : bottom(slab)); }
        }
        // pillars inside
        Room r = in.room(b.grow(-1), 0, high, new int[]{c, b.z0() + 1});
        for (int x = c - 4; x <= c + 4; x += 4) for (int z = b.z0() + 3; z < b.z1() - 1; z += 4) {
            if (x == c || size == 1 || !r.has(x, z) || !r.has(x - 1, z) || !r.has(x + 1, z)) continue;
            for (int y = 0; y < high; y++) k.set(x, y, z, l.infill.at(x, y, z));
            for (int s = -1; s <= 1; s += 2) k.set(x + s, high - 1, z, stair(mould, s < 0 ? Direction.EAST : Direction.WEST, true));
            r.take(x, z);
        }
        for (int z = b.z0() + 2; z < b.z1() - 1; z++) for (int x = b.x0() + 1; x < b.x1(); x++) if (k.free(x, 0, z) && (z - b.z0()) % 2 == 0) k.set(x, 0, z, B(l.cloth.equals("white") ? "red_carpet" : l.cloth + "_carpet"));
        r.job(c + 2, b.z1() - 1, B("brewing_stand"), "cleric");
        r.put(c - 2, b.z1() - 1, stair(l.boardStair, Direction.SOUTH, false));
        lamps(c, b.z0() + 3, b.z1() - 2, 4, high, 3);
        if (size > 1) for (int s = -1; s <= 1; s += 2) lamps(c + s * (w / 2 - 3), b.z0() + 3, b.z1() - 2, 5, high, 3);
        // niche at the far end, showing outside; the tower over it or at a corner
        int th = size == 1 ? 7 : size == 2 ? 11 : 14, half = size == 3 ? 2 : 1;
        int tx = sudan ? c : k.chance(0.5) ? b.x0() + half : b.x1() - half, tz = b.z1() - half + (sudan ? 1 : 0);
        for (int y = high; y <= th; y++) for (int x = -half; x <= half; x++) for (int z = -half; z <= half; z++) {
            int in = sudan && y > th - 2 ? 1 : 0;
            if (Math.max(Math.abs(x), Math.abs(z)) > half - in + (half == 1 && in == 1 ? 1 : 0)) continue;
            k.set(tx + x, y, tz + z, l.infill.at(tx + x, y, tz + z));
        }
        if (sudan) {
            for (int y = 0; y < high; y++) for (int x = -half; x <= half; x++) k.set(tx + x, y, d - 1, l.infill.at(tx + x, y, d - 1));
            for (int y = high + 2; y < th - 1; y += 3) for (int s = -1; s <= 1; s++) if (half > 1 || s != 0) { k.set(tx + s, y, tz - half - 1, Frame.log(B("stripped_acacia_log"), Direction.Axis.Z)); if (tx + half + 1 < w) k.set(tx + half + 1, y, tz + s, Frame.log(B("stripped_acacia_log"), Direction.Axis.X)); k.set(tx - half - 1, y, tz + s, Frame.log(B("stripped_acacia_log"), Direction.Axis.X)); }
            k.set(tx, th + 1, tz, l.infill.at(tx, th + 1, tz));
            k.set(tx, th + 2, tz, B(Look.name(slab).replace("_slab", "_wall")));
        } else {
            // openings and a stepped top with a small dome
            for (Direction q : Frame.SIDES) k.set(tx + q.getStepX() * half, th - 1, tz + q.getStepZ() * half, l.fence);
            k.set(tx, th - 1, tz, B("lantern"));
            for (int x = -half; x <= half; x++) for (int z = -half; z <= half; z++) if (Math.abs(x) == half && Math.abs(z) == half) k.set(tx + x, th + 1, tz + z, B(Look.name(slab).replace("_slab", "_wall")));
            turned(tx, tz, th + 1, l.infill, half == 1 ? 0 : 1.1, 0);
            if (size > 1) {   // dome before the niche
                int dz = b.z1() - 3, dx = c;
                f.dome(dx, dz, 2.45, high + 1, 1, new Cover(Frame.plain(slab), Frame.plain(mould), l.infill, slab));
            }
        }
    }

    // ================================================================================================= tropics

    /** An open hall on a low platform under a pyramid of two or three roofs, four tall posts in the middle. */
    private void stepped() {
        int w = k.w, d = k.d, c = w / 2, m = Math.min(w, d) / 2 - 1, cz = size == 1 ? d / 2 : d / 2 + 1;
        int high = 4, tiers = size == 1 ? 2 : 3;
        Box out = new Box(c - m, cz - m, c + m, cz + m), room = out.grow(size == 1 ? -1 : -2);
        Cover cover = k.chance(0.5) ? l.tile : shingles("dark_oak");
        for (int x = out.x0(); x <= out.x1(); x++) for (int z = out.z0(); z <= out.z1(); z++) k.set(x, -1, z, out.inside(x, z) ? l.board : l.p.dressed());
        for (int z = 0; z < out.z0(); z++) for (int x = c - 1; x <= c + 1; x++) k.set(x, -1, z, l.p.dressed());
        for (int z = out.z1() + 1; z < d; z++) for (int x = 0; x < w; x++) k.set(x, -1, z, B(k.h(x, 1, z) < 0.3 ? "moss_block" : "grass_block"));
        f.hollow(room, 0, high);
        Wall q0 = l.single == Wall.WEAVE ? Wall.WEAVE : Wall.BOARDS;
        for (Direction q : Frame.SIDES) {
            Face a = f.face(room, q);
            int[] ps = Frame.posts(a.n, 3);
            for (int i = 0; i < a.n; i++) for (int y = 0; y <= high; y++) {
                boolean p = Frame.has(ps, i);
                a.set(i, y, 0, y == high ? Frame.log(l.post, Direction.Axis.X) : p ? l.post : y == 2 || y == 3 ? B(l.frameWood + "_trapdoor").trySetValue(BlockStateProperties.OPEN, true).trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH) : (q0 == Wall.WEAVE ? l.infill : l.boards).at(i, y, 0));
            }
            Face o = f.face(out, q);
            for (int i : Frame.posts(o.n, 4)) { o.set(i, 0, 0, l.p.dressed()); for (int y = 1; y < high - 1; y++) o.set(i, y, 0, l.fence); }
            for (int i = 0; i < o.n; i++) o.set(i, high - 1, 0, Frame.log(l.post, Direction.Axis.X));
        }
        int y = high - 1, x0 = out.x0() - 1, z0 = out.z0() - 1, x1 = out.x1() + 1, z1 = out.z1() + 1;
        // each roof is a ring of slope; the next one starts higher on a band of boards
        for (int t = 0; t < tiers; t++) {
            int width = Math.min(x1 - x0, z1 - z0), rise = Math.max(2, width / 2 / (tiers + 1) + (t == 0 ? 1 : 0));
            boolean last = t == tiers - 1 || width - 2 * rise - 2 < 4;
            Roof r = new Roof(Math.max(0, x0), Math.max(0, z0), Math.min(w - 1, x1), Math.min(d - 1, z1), y + 1, 2, t == 0 ? 2 : 0, Frame.SIDES);
            f.roofs(cover, r);
            if (last) break;
            int nx0 = x0 + rise + 1, nz0 = z0 + rise + 1, nx1 = x1 - rise - 1, nz1 = z1 - rise - 1, top = y + 1 + rise + (t == 0 ? 0 : 1);
            for (int x = nx0; x <= nx1; x++) for (int z = nz0; z <= nz1; z++) for (int yy = top - 1; yy < top + 16; yy++) k.set(x, yy, z, Frame.AIR);
            Box band = new Box(nx0 + 1, nz0 + 1, nx1 - 1, nz1 - 1);
            for (Direction q : Frame.SIDES) { Face a = f.face(band, q); for (int i = 0; i < a.n; i++) for (int yy = top - 2; yy <= top + 1; yy++) a.set(i, yy, 0, i == 0 || i == a.n - 1 ? l.post : yy == top ? l.fence : l.board); }
            for (int x = nx0; x <= nx1; x++) for (int z = nz0; z <= nz1; z++) if (x == nx0 || x == nx1 || z == nz0 || z == nz1) k.set(x, top - 1, z, l.board);
            k.roofBottom = new Columns(w, d);
            k.roofTop = new Columns(w, d);
            x0 = nx0; z0 = nz0; x1 = nx1; z1 = nz1; y = top + 1;
        }
        int g = k.roofTopY(c, cz) + 1;
        k.set(c, g, cz, B(l.frameWood + "_fence"));
        k.set(c, g + 1, cz, B("lightning_rod"));
        for (int x = room.x0() + 1; x < room.x1(); x++) for (int z = room.z0() + 1; z < room.z1(); z++) k.set(x, high, z, bottom(l.boardSlab));
        Face front = f.face(room, Direction.NORTH);
        sh.opening(front, c - room.x0(), c - room.x0(), 3);
        f.door(front, c - room.x0(), 0, l.door, false);
        front.set(c - room.x0(), 2, 0, Frame.log(l.post, Direction.Axis.X));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        Room r = in.room(room.grow(-1), 0, high, new int[]{c, room.z0() + 1});
        if (size > 1) for (int s = -1; s <= 1; s += 2) for (int v = -1; v <= 1; v += 2) { for (int yy = 0; yy < high; yy++) k.set(c + 2 * s, yy, cz + 2 * v, l.log); r.take(c + 2 * s, cz + 2 * v); }
        r.job(c + 1, room.z1() - 1, B("brewing_stand"), "cleric");
        r.put(c, room.z1() - 1, l.p.dressed());
        r.on(c, room.z1() - 1, B("white_candle").trySetValue(BlockStateProperties.LIT, true).trySetValue(BlockStateProperties.CANDLES, 4));
        for (int x = room.x0() + 2; x < room.x1() - 1; x++) for (int z = room.z0() + 2; z < room.z1() - 1; z++) if (k.free(x, 0, z)) k.set(x, 0, z, B(l.cloth + "_carpet"));
        in.lamps(r);
        for (int s = -1; s <= 1; s += 2) { put(c + s * (m - 1), high - 2, cz - m + 1, hanging(B("lantern"))); put(c + s * (m - 1), high - 1, cz - m + 1, l.board); }
    }
}
