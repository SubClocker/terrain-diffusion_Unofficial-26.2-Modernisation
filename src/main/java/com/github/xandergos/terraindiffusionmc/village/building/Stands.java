package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * The small things of a square: wells with and without a roof, under an arch, a lattice or a dome, steps down to the water in dry
 * countries, springs with a trough; stalls under cloth, boards or a parasol, a tent, a booth with
 * shelves, a hooded wagon, open tables, a cart or a mat, each selling one kind of goods.
 */
final class Stands {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final int w, d;
    private final boolean clay, warm;

    private Stands(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.w = k.w;
        this.d = k.d;
        this.clay = l.single == Look.Wall.MUD || l.single == Look.Wall.LIME;
        this.warm = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA || l.t == Tradition.TROPICS || l.t == Tradition.STEPPE;
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Stands o = new Stands(new Shell(new Kit(s, c)));
        if (s.type() == BuildingType.MARKET_STALL) o.stall();
        else if (!o.well()) { Civic.draw(s, c); return; }
        o.k.flush();
    }

    // ================================================================================================= wells

    /** The shaft: water a few blocks down between squared stones; the rim is drawn by each kind. */
    private void shaft(int x, int z) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) for (int y = -4; y < 0; y++) k.set(x + i, y, z + j, i == 0 && j == 0 ? y == -1 ? Frame.AIR : B("water") : l.stone.at(x + i, y, z + j));
    }

    private void rim(int x, int z, int kind) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) if (i != 0 || j != 0) {
            boolean corner = i != 0 && j != 0;
            k.set(x + i, 0, z + j, switch (kind) {
                case 0 -> corner ? l.p.dressed() : l.p.dressedWall();
                case 1 -> clay ? l.infill.at(x + i, 0, z + j) : l.stone.at(x + i, 0, z + j);
                case 2 -> corner ? bottom(l.p.dressedSlab()) : l.p.rubbleWall();
                default -> corner ? l.post : B(l.frameWood.equals("bamboo") ? "jungle_fence" : l.frameWood + "_fence");
            });
        }
    }

    /** Rope and bucket over the middle from row y down. */
    private void rope(int x, int y, int z) { for (int j = y; j > 0; j--) k.set(x, j, z, B("iron_chain")); }

    private boolean well() {
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, l.p.dressed());
        double q = k.roll(520);
        int c = w / 2, rim = clay ? 1 : (int) (4 * k.roll(521));
        BlockState beam = Frame.log(l.post, Direction.Axis.X);
        if (w < 5) {
            if (q < 0.2) return false;
            shaft(1, 1);
            rim(1, 1, rim);
            BlockState post = clay ? l.infill.at(0, 1, 1) : rim == 1 ? l.stone.at(0, 1, 1) : l.fence;
            if (q < 0.4) {   // two posts and a windlass, no roof
                for (int s = 0; s <= 2; s += 2) { k.set(s, 0, 1, clay || rim == 1 ? post : l.p.dressed()); k.set(s, 1, 1, l.fence); k.set(s, 2, 1, l.fence); }
                k.set(1, 2, 1, beam);
                rope(1, 1, 1);
                k.set(0, 1, 0, bottom(l.boardSlab));
            } else if (q < 0.6) {   // an arch of stone
                for (int s = 0; s <= 2; s += 2) { k.set(s, 0, 1, l.p.dressed()); k.set(s, 1, 1, clay ? post : l.p.dressedWall()); k.set(s, 2, 1, clay ? post : l.p.dressed()); }
                k.set(1, 3, 1, bottom(clay ? l.infillSlab : l.p.dressedSlab()));
                k.set(1, 2, 1, stair(clay ? l.arch : l.p.dressedStairs(), Direction.SOUTH, true));
                rope(1, 1, 1);
            } else if (q < 0.8) {   // one post with an arm
                k.set(0, 0, 2, l.p.dressed());
                for (int y = 1; y < 4; y++) k.set(0, y, 2, l.fence);
                k.set(0, 3, 1, l.fence);
                k.set(1, 3, 1, l.fence);
                rope(1, 2, 1);
                k.set(0, 2, 1, hanging(B("lantern")));
            } else {   // a little roof with four slopes on corner posts
                for (int x = 0; x <= 2; x += 2) for (int z = 0; z <= 2; z += 2) { k.set(x, 0, z, l.p.dressed()); for (int y = 1; y < 3; y++) k.set(x, y, z, l.fence); }
                for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) k.set(x, 3, z, x == 1 && z == 1 ? l.board : l.flat ? bottom(l.infillSlab) : bottom(l.tile.slab().at(x, 3, z)));
                k.set(1, 4, 1, bottom(l.flat ? l.infillSlab : l.tile.slab().at(1, 4, 1)));
                rope(1, 2, 1);
            }
            return true;
        }
        if (q < 0.35) return false;
        if (warm && q < 0.6 && l.t != Tradition.STEPPE) { steps(); return true; }
        if (q < 0.55) {   // an eight-sided well house of lattice
            shaft(c, c);
            rim(c, c, rim);
            for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
                boolean edge = x == 0 || z == 0 || x == 4 || z == 4, corner = (x == 0 || x == 4) && (z == 0 || z == 4);
                if (!edge || corner) continue;
                boolean mid = x == 2 || z == 2;
                if (!mid) { k.set(x, 0, z, l.p.dressed()); for (int y = 1; y < 3; y++) k.set(x, y, z, l.post); }
                k.set(x, 3, z, Frame.log(l.post, x == 0 || x == 4 ? Direction.Axis.Z : Direction.Axis.X));
                if (mid && z != 0) k.set(x, 0, z, l.fence);
            }
            f.cone(2, 2, 2.9, 4, l.pitch == 2 ? 2 : 1.2, l.flat ? new Frame.Cover(Frame.plain(B("spruce_slab")), Frame.plain(B("spruce_stairs")), Frame.plain(B("spruce_planks")), B("spruce_slab")) : l.tile);
            for (int x = 1; x < 4; x++) k.set(x, 3, 2, beam);
            rope(2, 2, 2);
            k.set(1, 2, 2, hanging(B("lantern")));
        } else if (q < 0.75) {   // four pillars and a roof of stone
            shaft(c, c);
            rim(c, c, rim == 3 ? 0 : rim);
            for (int x : new int[]{0, 4}) for (int z : new int[]{0, 4}) for (int y = 0; y < 3; y++) k.set(x, y, z, y == 0 || clay ? clay ? l.infill.at(x, y, z) : l.p.dressed() : l.p.dressedWall());
            BlockState st = clay ? l.arch : l.p.dressedStairs();
            for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
                int e = Math.min(x, 4 - x), y = 3 + e;
                boolean gable = z == 0 || z == 4;
                k.set(x, y, z, e == 2 ? bottom(clay ? l.infillSlab : l.p.dressedSlab()) : stair(st, x < 2 ? Direction.EAST : Direction.WEST, false));
                if (e > 0 && (gable || e == 1)) k.set(x, 3, z, gable ? clay ? l.infill.at(x, 3, z) : l.p.dressed() : k.at(x, 3, z));
                if (gable && e == 2) k.set(x, 4, z, clay ? l.infill.at(x, 4, z) : l.p.dressed());
            }
            k.set(2, 4, 2, l.p.dressed());
            rope(2, 3, 2);
        } else spring();
        return true;
    }

    /** Broad steps down to a pool, as dry countries build them. */
    private void steps() {
        BlockState st = clay ? l.arch : l.p.dressedStairs();
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
            int e = Math.min(Math.min(x, 4 - x), 4 - z);   // open to the front, where the steps come down
            for (int y = -4; y < 0; y++) k.set(x, y, z, l.stone.at(x, y, z));
            boolean in = x > 0 && x < 4 && z > 0 && z < 4;
            if (!in) { if (z > 0) k.set(x, 0, z, (x == 0 || x == 4) && z == 4 ? l.p.dressed() : clay ? l.infill.at(x, 0, z) : l.p.dressedWall()); continue; }
            if (z < 3) { k.set(x, -z, z, stair(st, Direction.NORTH, false)); for (int y = -z + 1; y < 0; y++) k.set(x, y, z, Frame.AIR); }
            else { k.set(x, -3, z, B("water")); for (int y = -2; y < 0; y++) k.set(x, y, z, Frame.AIR); }
        }
        for (int x = 0; x < 5; x += 4) { k.set(x, 0, 0, l.p.dressed()); k.set(x, 1, 0, B("lantern")); }
        for (int y = 1; y < 3; y++) for (int x = 0; x < 5; x += 4) k.set(x, y, 4, clay ? l.infill.at(x, y, 4) : l.p.dressed());
        for (int x = 0; x < 5; x++) k.set(x, 3, 4, x == 0 || x == 4 ? bottom(clay ? l.infillSlab : l.p.dressedSlab()) : clay ? l.infill.at(x, 3, 4) : l.p.dressed());
    }

    /** A spring caught in a small vault; water runs into a trough before it. */
    private void spring() {
        for (int x = 0; x < 5; x++) for (int z = 2; z < 5; z++) for (int y = 0; y < 3; y++) k.set(x, y, z, x == 0 || x == 4 || z == 4 ? (clay ? l.infill : x == 0 || x == 4 ? z == 2 ? l.quoin : l.stone : l.stone).at(x, y, z) : Frame.AIR);
        for (int x = 0; x < 5; x++) for (int z = 2; z < 5; z++) {
            int e = Math.min(x, 4 - x);
            BlockState st = clay ? l.arch : l.p.dressedStairs();
            k.set(x, e == 0 ? 3 : 3, z, e == 0 ? stair(st, x == 0 ? Direction.EAST : Direction.WEST, false) : clay ? l.infill.at(x, 3, z) : l.p.dressed());
            if (e > 0) k.set(x, 4, z, e == 2 || clay ? bottom(clay ? l.infillSlab : l.p.dressedSlab()) : stair(st, x == 1 ? Direction.EAST : Direction.WEST, false));
        }
        for (int x = 1; x < 4; x += 2) k.set(x, 2, 2, stair(clay ? l.arch : l.p.dressedStairs(), x == 1 ? Direction.WEST : Direction.EAST, true));
        for (int x = 1; x < 4; x++) { k.set(x, 0, 3, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3)); }
        k.set(2, 1, 3, facing(B("tripwire_hook"), Direction.NORTH));
        k.set(1, 0, 1, stair(l.p.dressedStairs(), Direction.SOUTH, false));
        k.set(3, 0, 1, stair(l.p.dressedStairs(), Direction.SOUTH, false));
        k.set(2, 2, 3, hanging(B("lantern")));
    }

    // ================================================================================================= stalls

    /** What a stall sells, in heaps and tubs as high as its counter: fruit, cloth, fish, pots, honey, bread, wool. */
    private BlockState heap(int kind, int x, int z) {
        double q = k.h(x, 31, z);
        return switch (kind) {
            case 0 -> B(q < 0.5 ? "melon" : "pumpkin");
            case 3 -> B("decorated_pot");
            case 4 -> q < 0.5 ? B("honeycomb_block") : Inside.barrel();
            case 5 -> q < 0.5 ? B("hay_block") : Inside.barrel();
            default -> Inside.barrel();
        };
    }

    /** What lies on the counter: never higher than half a block, so that one sees the seller. */
    private BlockState ware(int kind, int x, int z) {
        double q = k.h(x, 37, z);
        return switch (kind) {
            case 0 -> B(q < 0.6 ? "moss_carpet" : "lime_carpet");   // greens
            case 1 -> B(new String[]{"red", "blue", "yellow", "green", "white", "orange", "cyan"}[(int) (7 * q)] + "_carpet");
            case 2 -> q < 0.4 && w > 3 ? B("heavy_weighted_pressure_plate") : B("light_gray_carpet");   // the scales, and fish on a cloth
            case 3 -> B(q < 0.6 ? "brown_carpet" : "orange_carpet");   // a cloth; the pots stand beside the counter
            case 4 -> B("candle").trySetValue(BlockStateProperties.CANDLES, 1 + (int) (4 * q));
            case 5 -> q < 0.75 || w == 3 ? B("cake") : B("light_weighted_pressure_plate");
            default -> B(q < 0.6 ? "white_carpet" : "brown_carpet");
        };
    }

    /** Four posts; before a narrow stall they stand on the ends of the counter, so that it reaches from side to side. */
    private void posts(int high) {
        for (int x : new int[]{0, w - 1}) for (int z : new int[]{0, d - 1}) for (int y = 0; y < high; y++) k.set(x, y, z, w == 3 && z == 0 && y == 0 ? l.board : l.fence);
    }

    /** A tent with four slopes, tables under the open sky, a booth with shelves at its back or a wagon under a hood of cloth; true when the counter is still to come. */
    private boolean booth(int form, int kind, String[] cloth) {
        int c = w / 2;
        BlockState bed = top(l.boardSlab);
        switch (form) {
            case 0 -> {
                posts(2);
                for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
                    boolean rim = x == 0 || z == 0 || x == w - 1 || z == d - 1;
                    k.set(x, rim ? 2 : 3, z, B(cloth[x & 1] + "_wool"));
                }
                k.set(c, 4, 1, l.fence);
                return true;
            }
            case 1 -> {
                for (int x = 0; x < w; x++) {
                    k.set(x, 0, 0, bed);
                    k.set(x, 1, 0, ware(kind, x, 0));
                    if (k.h(x, 39, 2) < 0.75) { k.set(x, 0, 2, heap(kind, x, 2)); if (k.h(x, 40, 2) < 0.4) k.set(x, 1, 2, heap(kind, x, 3)); }
                }
                k.put(0, 0, 1, B(cloth[0] + "_carpet"));
                return false;
            }
            case 2 -> {
                for (int x = 0; x < w; x++) {
                    k.set(x, 0, 2, heap(kind, x, 2));
                    k.set(x, 1, 2, x == 0 || x == w - 1 ? l.board : x % 2 == 0 ? B("bookshelf") : Inside.barrel());
                    k.set(x, 2, 2, l.board);
                    for (int z = 1; z < 3; z++) k.set(x, 3, z, bottom(l.boardSlab));
                    k.set(x, 2, 0, B(cloth[x & 1] + "_wool"));
                    k.set(x, 3, 0, B(cloth[x & 1] + "_carpet"));
                }
                for (int x = 0; x < w; x += w - 1) for (int y = 0; y < 2; y++) k.set(x, y, 0, w == 3 && y == 0 ? l.board : l.fence);
                return true;
            }
            default -> {
                for (int x = 0; x < w; x++) for (int z = 0; z < 2; z++) k.set(x, 0, z, bed);
                for (int x = 0; x < w; x += Math.max(2, w - 1)) k.set(x, 0, 2, Kit.shutter(B((l.frameWood.equals("bamboo") ? "jungle" : l.frameWood) + "_trapdoor"), Direction.SOUTH));
                for (int x = 0; x < w; x++) {
                    k.set(x, 1, 0, ware(kind, x, 0));
                    k.set(x, 1, 1, B(cloth[x & 1] + "_wool"));
                    k.set(x, 2, 1, B(cloth[x & 1] + "_wool"));
                    k.set(x, 2, 0, B(cloth[x & 1] + "_wool"));
                    k.set(x, 3, x == 0 || x == w - 1 ? 1 : 0, B(cloth[x & 1] + "_carpet"));
                }
                return false;
            }
        }
    }

    /** A stall: one of ten stands, one of seven trades, one of seven pairs of colours. */
    private void stall() {
        double q = k.roll(520);
        int kind = (int) (7 * k.roll(521));
        String[][] pairs = {{"red", "white"}, {"blue", "white"}, {"green", "white"}, {"yellow", "white"}, {"orange", "brown"}, {"white", "light_gray"}, {"cyan", "white"}};
        String[] cloth = pairs[(int) (k.roll(522) * pairs.length)];
        double mat = warm ? 0.42 : 0.24;
        int c = w / 2, booth = (int) (8 * k.roll(523));
        if (booth < 4 && !booth(booth, kind, cloth)) return;
        if (booth < 4) q = 0.6;
        else if (q < mat) {   // goods on a mat, the seller on a cushion under a small awning
            for (int x = 0; x < w; x++) for (int z = 0; z < 2; z++) { boolean pile = z == 1 && k.h(x, 32, z) < 0.6; k.set(x, 0, z, pile ? heap(kind, x, z) : B(cloth[(x + z) & 1] + "_carpet")); }
            for (int x : new int[]{0, w - 1}) for (int y = 0; y < 2; y++) k.set(x, y, 2, l.fence);
            for (int x = 0; x < w; x++) k.set(x, 2, 2, bottom(l.boardSlab));
            for (int x = 0; x < w; x++) k.set(x, 2, 1, top(l.boardSlab));
            return;
        }
        boolean slope = q >= 0.42 && q < 0.55, ridge = q < 0.42;
        if (booth < 4) ;   // stands already
        else if (slope) {   // an awning that falls to the front
            for (int x : new int[]{0, w - 1}) for (int z : new int[]{0, d - 1}) for (int y = 0; y < (z == 0 ? 2 : 3); y++) k.set(x, y, z, w == 3 && z == 0 && y == 0 ? l.board : l.fence);
            for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
                if (z == 0) { k.set(x, 2, z, B(cloth[x & 1] + "_wool")); continue; }
                if (z < d - 1 || x > 0 && x < w - 1) k.set(x, 2, z, top(l.boardSlab));
                k.set(x, 3, z, B(cloth[x & 1] + "_carpet"));
            }
        } else if (ridge) {   // a ridge of cloth over a counter that runs round three sides
            posts(2);
            for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
                BlockState s = B(cloth[x & 1] + "_wool");
                if (z == 1) { k.set(x, 3, z, B(cloth[x & 1] + "_carpet")); k.set(x, 2, z, x == 0 || x == w - 1 ? s : l.board); } else k.set(x, 2, z, s);
            }
        } else if (q < 0.72) {   // a roof of boards on four posts
            posts(3);
            for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, 3, z, z == 1 ? top(l.boardSlab) : bottom(l.boardSlab));
        } else if (q < 0.86) {   // a parasol
            for (int y = 0; y < 3; y++) k.set(c, y, 1, l.fence);
            for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) if (Math.abs(x - c) < 2) k.set(x, 3, z, B(cloth[(x + z) & 1] + "_carpet"));
            for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) if (Math.abs(x - c) < 2 && (x != c || z != 1)) k.set(x, 2, z, B(l.frameWood.equals("bamboo") ? "jungle_trapdoor" : l.frameWood + "_trapdoor").trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.TOP));   // the ribs the cloth lies on
        } else {   // a hand cart with its shafts down
            for (int x = 0; x < w - 1; x++) for (int z = 0; z < 2; z++) { k.set(x, 0, z, top(l.boardSlab)); if (k.h(x, 33, z) < 0.8) k.set(x, 1, z, ware(kind, x, z)); }
            k.set(w - 1, 0, 0, l.fence);
            k.set(w - 1, 0, 1, l.fence);
            for (int x = w > 3 ? 1 : 0; x < w - 1; x += 2) k.set(x, 0, 2, Kit.shutter(B((l.frameWood.equals("bamboo") ? "jungle" : l.frameWood) + "_trapdoor"), Direction.SOUTH));
            return;
        }
        for (int x = 0; x < w; x++) {   // the counter
            boolean end = x == 0 || x == w - 1, tub = !end && (k.h(x, 38, 0) < 0.45 || w == 3 && (kind == 0 || kind == 3));
            if (k.free(x, 0, 0)) k.set(x, 0, 0, end ? l.board : tub ? heap(kind, x, 0) : top(l.boardSlab));
            if (k.free(x, 1, 0) && !(tub && kind == 3)) k.set(x, 1, 0, ware(kind, x, 0));
        }
        if (k.free(0, 0, 1)) { k.set(0, 0, 1, top(l.boardSlab)); if (k.free(0, 1, 1)) k.set(0, 1, 1, ware(kind, 0, 1)); }
        if (k.free(w - 1, 0, 1)) k.set(w - 1, 0, 1, heap(kind, w - 1, 1));
        if (q < 0.72 && w > 3 && k.free(c, 1, 1)) k.set(c, q < 0.55 ? 1 : 2, 1, hanging(B("lantern")));
    }
}
