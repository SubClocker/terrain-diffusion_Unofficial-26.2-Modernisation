package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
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

/**
 * Places of work outside the streets, each laid out in several ways: quarries as irregular pits with benches, brickworks with clamp,
 * bottle and chamber kilns, charcoal burners between one and three stacks, peat trenches, salt pans, drying racks and net sheds. What
 * they share with the mines comes from {@link Industry}. The forms are a choice of the mod.
 */
final class Outwork {
    private final Industry g;
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final int w, d;
    private final boolean left;
    private final String wood, turf;

    private Outwork(Industry g) {
        this.g = g;
        this.k = g.k;
        this.sh = g.sh;
        this.f = g.f;
        this.l = g.l;
        this.in = g.in;
        this.w = k.w;
        this.d = k.d;
        this.left = k.roll(510) < 0.5;
        this.wood = g.wood;
        this.turf = l.t == Tradition.DESERT ? "sand" : l.p.arid() ? "coarse_dirt" : "grass_block";
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Outwork o = new Outwork(new Industry(new Kit(s, c)));
        o.sh.rhythm = (int) (4 * o.k.roll(452));
        switch (s.type()) {
            case QUARRY -> o.quarry();
            case BRICKWORKS -> o.brickworks();
            case CHARCOAL_BURNERS -> o.charcoal();
            case PEAT_CUTTING -> o.peat();
            case SALT_PANS -> o.salt();
            case FISH_RACKS -> o.racks();
            case SMELTER -> o.smelter();
            default -> o.nets();
        }
        o.k.flush();
    }

    /** Mirrors a column when the building lies the other way round. */
    private int x(int a) { return left ? a : w - 1 - a; }

    private Box m(int a0, int b0, int a1, int b1) { return left ? new Box(a0, b0, a1, b1) : new Box(w - 1 - a1, b0, w - 1 - a0, b1); }

    private Direction near() { return left ? Direction.EAST : Direction.WEST; }

    private void job(int a, int z, BlockState bench, String who) {
        if (k.free(x(a), 0, z)) k.job(x(a), 0, z, bench, who, x(a), z > 0 && k.free(x(a), 0, z - 1) ? z - 1 : z + 1);
    }

    /** A small closed hut with a door to one side, a bed when somebody sleeps here. */
    private void hut(Box b, Direction door, Wall wall, int high, int ends, boolean bed) {
        Cot c = new Cot(sh);
        c.hollow(b, high);
        c.walls(b, List.of(b), high, wall, b.w() > 4 || b.d() > 4);
        c.roof(b, high, b.w() >= b.d(), ends, b);
        Face a = f.face(b, door);
        int[] at = c.door(a, a.n / 2);
        Room r = in.room(b.grow(-1), 0, high, at);
        if (bed) {
            r.beds(k.s.type().beds(k.s.variant()));
            if (l.winter < 10) c.fire(r, b.grow(-1), 0, high, at);
        }
        r.anywhere(B("chest"));
        r.anywhere(Inside.barrel());
        in.lamps(r);
    }

    private Wall rough() { return l.single == Wall.LATTICE ? Wall.BOARDS : l.single; }

    /** A roof on posts over a box, open on all sides. */
    private void shed(Box b, int high, boolean alongX, int ends) {
        for (Direction q : b.w() >= b.d() ? new Direction[]{Direction.NORTH, Direction.SOUTH} : new Direction[]{Direction.EAST, Direction.WEST}) sh.posts(f.face(b, q), high, 4);
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), high, Wall.BOARDS);
        if (l.flat) { g.mat(b, high + 1); return; }
        sh.cover(high + 1, false, new Shell.Part(b, alongX, ends, 1, 1));
        if (ends == Shell.GABLE) for (Direction q : alongX ? new Direction[]{Direction.EAST, Direction.WEST} : new Direction[]{Direction.NORTH, Direction.SOUTH}) f.upToRoof(f.face(b, q), high + 1, l.boards != null ? l.boards : l.infill, l.boardSlab);
    }

    /** A lantern at a row, on a chain from whatever covers the place. */
    private void lampUnder(int px, int z, int y) {
        for (int j = y + 1; j < y + 7; j++) {
            if (k.free(px, j, z)) continue;
            if (!k.free(px, y, z)) return;
            for (int c = y + 1; c < j; c++) k.set(px, c, z, B("iron_chain"));
            k.set(px, y, z, hanging(B("lantern")));
            return;
        }
    }

    // ================================================================================================= quarry

    /** How far inside the outline of the pit a cell lies: an uneven ring, every quarry its own. */
    private double inside(int a, int z, double cx, double cz, double rx, double rz) {
        double u = (a - cx) / rx, v = (z - cz) / rz, r = Math.sqrt(u * u + v * v), t = Math.atan2(v, u);
        double edge = 1 + 0.16 * Math.sin(2 * t + 6.28 * k.roll(511)) + 0.13 * Math.sin(3 * t + 6.28 * k.roll(512)) + 0.08 * Math.sin(5 * t + 6.28 * k.roll(513));
        return (edge - r) * Math.min(rx, rz);
    }

    /**
     * Quarries, all with a ramp down one side, a crane or a sledge and the masons' place at the edge: an uneven pit with benches; steps
     * cut dead straight along two sides, as for squared blocks; a long trench beside its heap of waste; a small new pit beside an old one
     * that has filled with water and grown green; and a shallow bowl where loose stone is dug by hand.
     */
    private void quarry() {
        g.trodden(0, 0, w - 1, 3);
        int big = Math.min(w, d), bench = k.roll(514) < 0.5 ? 2 : 3, deep = Math.min(big >= 15 ? 6 : 4, 3 + (int) (5 * k.roll(515)));
        if (deep < 3) deep = 3;
        double form = k.roll(560);
        boolean steps = form >= 0.28 && form < 0.52, trench = form >= 0.52 && form < 0.7 && w >= 15, twin = form >= 0.7 && form < 0.88 && w >= 15, bowl = form >= 0.88 || form >= 0.7 && w < 15;
        if (bowl) deep = 3;
        int half = w / 2 + (k.roll(561) < 0.5 ? 0 : 1), wide = k.roll(562) < 0.5 ? 2 : 3;
        double cx = twin ? 1 + half / 2.0 : w * 0.56, cz = (d + 4) / 2.0, rx = twin ? half / 2.0 : w / 2.0 - 1.3, rz = (d - 4) / 2.0 - 0.4, step = 1.3 + 1.2 * k.roll(516);
        double ox = half + (w - half) / 2.0 + 0.4, oz = d - 1 - (d - 5) * 0.4, or = Math.min((w - half) / 2.0 - 0.6, (d - 5) * 0.4);   // the old pit
        int[][] low = new int[w][d];   // depth of each cell, a counted from the side of the ramp
        boolean[][] old = new boolean[w][d];
        for (int a = 0; a < w; a++) for (int z = 0; z < d; z++) {
            boolean rim = a == 0 || a == w - 1 || z == d - 1 || z < 4;
            double t = inside(a / 2 * 2 + 1, z / 2 * 2, cx, cz, rx, rz) + 0.7 * (k.h(a / 2, 3, z / 2) - 0.5);   // split off in blocks two wide
            if (rim) continue;
            if (steps) low[a][z] = Math.min(deep, bench * (1 + Math.min(w - 2 - a, d - 2 - z) / wide));
            else if (trench) low[a][z] = a > 3 && a <= half ? Math.min(deep, bench * (1 + (d - 2 - z) / wide)) : 0;
            else if (bowl) low[a][z] = Math.max(0, Math.min(deep, (int) Math.ceil(inside(a, z, cx, cz, rx, rz))));
            else if (t > 0 && (!twin || a < half)) low[a][z] = Math.min(deep, bench * (1 + (int) (t / step)));
            if (a >= 1 && a <= 3) low[a][z] = z - 4 <= deep ? Math.max(1, Math.min(deep, z - 4)) : z <= 6 + deep ? deep : low[a][z];
            if (a > 3 && a < (twin ? half : w / 2 + 1) && z >= 4 + deep && z <= 6 + deep) low[a][z] = deep;   // from the ramp to the floor
            double q = twin && a > half + 1 ? inside(a, z, ox, oz, or, or) : 0;
            if (q > 0) { old[a][z] = true; low[a][z] = Math.min(4, (int) Math.ceil(q)); }
        }
        for (int a = 0; a < w; a++) for (int z = 0; z < d; z++) for (int y = -(twin ? Math.max(4, deep) : deep) - 1; y <= -1; y++) {
            if (z < 4 && y == -1) continue;
            boolean air = y >= -low[a][z], floor = y == -low[a][z] - 1, way = a >= 1 && a <= 3 && z >= 4;
            if (old[a][z] || bowl && floor && !way && low[a][z] > 0) {   // the old pit, filled with water and green; loose ground in the bowl
                double q = k.h(a, 4, z);
                k.set(x(a), y, z, air ? y < -2 ? B("water") : Frame.AIR : !floor ? g.face(a, y, z) : bowl ? B(q < 0.45 ? "gravel" : q < 0.7 ? l.p.arid() ? "sand" : "coarse_dirt" : "cobblestone") : B(l.p.arid() ? q < 0.5 ? "sand" : "gravel" : low[a][z] > 2 ? "gravel" : q < 0.6 ? "moss_block" : turf));
                if (old[a][z] && floor && low[a][z] < 3 && !l.p.arid() && q < 0.45) k.put(x(a), y + 1, z, B(q < 0.12 ? "azalea" : q < 0.28 ? "fern" : "short_grass"));
                continue;
            }
            k.set(x(a), y, z, air ? Frame.AIR : y == -1 ? B(turf) : floor && way ? B(k.h(a, y, z) < 0.6 ? "gravel" : "packed_mud") : floor && k.h(a, y, z) < 0.3 ? B("gravel") : g.face(a, y, z));
        }
        BlockState cut = l.p.dressed();
        for (int z = 5; z < d - 1; z++) if (low[4][z] > low[3][z]) g.lay(x(4), -low[4][z], z, Frame.AIR);
        for (int z = 6; z < Math.min(d - 1, 4 + deep); z++) if (low[4][z] > low[3][z] + 1) g.lay(x(3), -low[3][z], z, l.p.rubbleWall());   // a parapet along the ramp
        // blocks split off, on the floor
        for (int j = 0; j < 7; j++) {
            int a = 4 + (int) ((w - 6) * k.h(j, 21, 1)), z = 6 + (int) ((d - 8) * k.h(j, 22, 1));
            if (old[a][z] || low[a][z] != deep || low[Math.min(w - 1, a + 1)][z] != deep || low[a][z - 1] != deep || z >= 4 + deep && z <= 6 + deep) continue;
            g.lay(x(a), -deep, z, k.h(j, 23, 1) < 0.7 ? cut : l.p.dressedSlab());
            if (k.h(j, 24, 1) < 0.35) g.lay(x(a), -deep + 1, z, l.p.dressedSlab());
        }
        for (int a = 5; a < w; a += 5) for (int z = 6; z < d; z += 5) for (int o = 0; o < 9; o++) {   // light on every level
            int b = Math.min(w - 1, a + o % 3), e = Math.min(d - 1, z + o / 3);
            if (low[b][e] > 0 && !old[b][e]) { g.lantern(x(b), -low[b][e], e); break; }
        }
        for (int z = 5; z < d - 1; z += 5) if (low[1][z] > 0) g.lantern(x(1), -low[1][z], z);
        // the crane
        double q = bowl ? 1 : k.roll(517);
        int c = trench || twin ? Math.max(6, half - 1) : w >= 15 ? Math.max(6, Math.min((int) cx, w - 8)) : Math.max(6, (int) cx), top = 4;
        if (q < 0.4) {   // a jib on a post, a stone as counterweight
            for (int y = 0; y <= top; y++) k.set(x(c), y, 2, y == 0 ? cut : Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.Y));
            for (int z = 1; z < 8; z++) if (z != 2) k.set(x(c), top, z, Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.Z));
            k.set(x(c), top - 1, 3, stair(B(wood + "_stairs"), Direction.NORTH, true));
            k.set(x(c), top - 1, 1, B("cobbled_deepslate"));
            hook(x(c), top - 1, 7, low[c][7], cut);
        } else if (q < 0.75) {   // a frame of two posts with a windlass between them
            BlockState beam = B("stripped_" + wood + "_log");
            for (int s = -2; s <= 2; s += 4) {
                for (int y = 0; y < top; y++) k.set(x(c + s), y, 3, y == 0 ? cut : l.post);
                for (int y = 0; y < 2; y++) k.set(x(c + s), y, 2, y == 0 ? cut : B(wood + "_fence"));
                k.set(x(c + s / 2), top - 1, 3, stair(B(wood + "_stairs"), (s < 0) == (x(1) > x(0)) ? Direction.WEST : Direction.EAST, true));
            }
            for (int s = -2; s <= 2; s++) k.set(x(c + s), top, 3, Frame.log(beam, Direction.Axis.X));
            for (int s = -1; s <= 1; s++) k.set(x(c + s), 1, 2, Frame.log(beam, Direction.Axis.X));
            for (int z = 2; z < 7; z++) k.set(x(c), top + 1, z, Frame.log(beam, Direction.Axis.Z));   // the arm lies on the frame and reaches over the pit
            hook(x(c), top, 6, low[c][6], cut);
        } else {   // no crane: a sledge with a block on the ramp's head
            for (int z = 1; z < 3; z++) k.set(x(2), 0, z, bottom(B(wood + "_slab")));
            k.set(x(3), 0, 1, bottom(B(wood + "_slab")));
            for (int s = 0; s < 3; s++) g.lay(x(c + s), 0, 1, cut);
            g.lay(x(c + 1), 1, 1, cut);
        }
        for (int a = 0; a < w; a++) if (low[a][4] > 0 && a > 3) g.lay(x(a), 0, 3, B(wood + "_fence"));
        if (trench) {   // the waste, thrown up beside the cut
            double hr = Math.min((w - half) / 2.0, 4.6);
            g.heap(x(0) < x(1) ? w - 1 - hr : hr, d - 2 - hr, hr, 3.4, (i, y, z) -> k.h(i, y, z) < 0.45 ? l.p.rubble() : B(k.h(i, y, z) < 0.7 ? "gravel" : turf), l.p.rubbleSlab());
        }
        if (bowl) for (int j = 0; j < 2; j++) g.heap(x(w - 3 - 4 * j), 2, 1.9, 2.2 - 0.7 * j, Frame.plain(B(l.p.arid() && j == 0 ? "sand" : "gravel")), null);
        // the masons' shelter
        if (w >= 15 && !bowl && k.roll(518) < 0.6) {
            Box b = m(w - 5, 0, w - 2, 2);
            shed(b, 3, true, Shell.GABLE);
            job(w - 4, 1, facing(B("stonecutter"), Direction.NORTH), "mason");
            g.lay(x(w - 3), 0, 1, Inside.barrel());
            lampUnder(x(w - 3), 1, 2);
        } else {
            job(5 + (c < 7 ? 3 : 0), 1, facing(B("stonecutter"), Direction.NORTH), "mason");
            g.lampPost(x(4), 1);
        }
        for (int j = 0; j < 2; j++) g.lay(x(w - 1), j, 0, cut);
        k.doorAt(x(2), 0, BuildingCatalogue.DOOR_CART);
    }

    /** The crane's chain, its load standing on the ground below, ready to be lifted. */
    private void hook(int px, int y, int z, int low, BlockState load) {
        for (; y > -low; y--) k.set(px, y, z, B("iron_chain"));
        k.set(px, -low, z, load);
    }

    // ================================================================================================= clay

    private void brickworks() {
        g.trodden(0, 0, w - 1, d - 1);
        double q = k.roll(511);
        int lay = q < 0.4 ? 0 : q < 0.75 ? 1 : 2, kiln = (int) (3 * k.roll(512));
        // drying roofs: down one side, across the back, or two short ones
        Box a, b = null;
        switch (lay) {
            case 0 -> a = m(1, 1, 5, d - 2);
            case 1 -> a = new Box(1, d - 6, w - 2, d - 2);
            default -> { a = m(1, 1, 5, d / 2 - 1); b = m(1, d / 2 + 1, 5, d - 2); }
        }
        dry(a);
        if (b != null) dry(b);
        int free0 = lay == 1 ? 1 : 7, fx = (free0 + w - 2) / 2;
        // the kiln
        Paint brick = f.mix("bricks", "granite", 14, "mud_bricks", 10);
        int kx = lay == 1 ? w - 6 : Math.min(w - 5, fx), zk = 4;
        switch (kiln) {
            case 0 -> {   // a clamp: a block of bricks with fire holes and a sloping crown
                for (int i = -2; i <= 2; i++) for (int z = 1; z < 6; z++) for (int y = 0; y < 4; y++) {
                    if (y == 3 && Math.abs(i) == 2) { k.set(kx(kx, i), 3, z, stair(B("brick_stairs"), k.w > 0 && kx(kx, i) < kx(kx, 0) ? Direction.EAST : Direction.WEST, false)); continue; }
                    k.set(kx(kx, i), y, z, brick.at(kx + i, y, z));
                }
                for (int i = -1; i <= 1; i += 2) { k.set(kx(kx, i), 0, 1, B("campfire")); k.set(kx(kx, i), 1, 1, stair(B("brick_stairs"), Direction.SOUTH, true)); }
                k.set(x(kx), 4, 3, B("bricks"));
                k.set(x(kx), 5, 3, B("campfire"));
            }
            case 1 -> {   // a round one that narrows like a bottle
                double[] r = {2.7, 2.7, 2.7, 2.3, 1.8, 1.3, 1.3, 1.3};
                for (int y = 0; y < r.length; y++) for (int i = -3; i <= 3; i++) for (int j = -3; j <= 3; j++) if (i * i + j * j <= r[y] * r[y]) k.set(kx(kx, i), y, zk + j, brick.at(kx + i, y, zk + j));
                k.set(x(kx), 0, zk - 2, B("campfire"));
                k.set(x(kx), 1, zk - 2, stair(B("brick_stairs"), Direction.SOUTH, true));
                k.set(x(kx), r.length, zk, B("campfire"));
            }
            default -> {   // a long chamber under a barrel, a chimney at its end
                for (int i = -2; i <= 2; i++) for (int z = 1; z < 7; z++) for (int y = 0; y < 3; y++) if (y < 2 || Math.abs(i) < 2) k.set(kx(kx, i), y, z, brick.at(kx + i, y, z)); else k.set(kx(kx, i), y, z, stair(B("brick_stairs"), kx(kx, i) < x(kx) ? Direction.EAST : Direction.WEST, false));
                for (int z = 1; z < 7; z++) k.set(x(kx), 3, z, bottom(B("brick_slab")));
                for (int y = 0; y < 2; y++) k.set(x(kx), y, 1, y == 0 ? B("campfire") : stair(B("brick_stairs"), Direction.SOUTH, true));
                for (int y = 3; y < 7; y++) k.set(x(kx), y, 6, B("bricks"));
                k.set(x(kx), 7, 6, B("campfire"));
            }
        }
        // finished bricks and the bench
        int sx = lay == 1 ? 2 : 7;
        for (int i = 0; i < 2; i++) for (int z = 1; z < 3; z++) for (int y = 0; y < 2 - i; y++) if (Math.abs(sx + i - kx) > 3) k.put(x(sx + i), y, z, B("bricks"));
        int bench = lay == 1 ? 5 : 6;
        if (Math.abs(bench - kx) > 3) job(bench, 2, facing(B("stonecutter"), Direction.NORTH), "mason"); else job(lay == 1 ? 1 : w - 2, 8, facing(B("stonecutter"), Direction.NORTH), "mason");
        // the clay pit, an uneven hole with water in its lowest part
        double px = lay == 1 ? 4 : (free0 + w - 2) / 2.0, pz = lay == 1 ? 5.5 : (8 + d - 2) / 2.0, rx = lay == 1 ? 3.2 : (w - 2 - free0) / 2.0, rz = lay == 1 ? 2.4 : (d - 2 - 8) / 2.0 + 0.4;
        for (int i = 1; i < w - 1; i++) for (int z = 3; z < d - 1; z++) {
            double t = inside(i, z, px, pz, rx, rz);
            if (t <= 0 || !k.free(x(i), 0, z)) continue;
            k.set(x(i), -3, z, B("clay"));
            k.set(x(i), -2, z, t > 1.3 && k.free(x(i), 0, z) ? B("water") : B("clay"));
            k.set(x(i), -1, z, t > 0.55 ? Frame.AIR : B("clay"));
        }
        for (int i = 1; i < w - 1; i++) for (int z = 3; z < d - 1; z++) if (k.at(x(i), -2, z).is(B("water").getBlock())) for (Direction s : Frame.SIDES) if (k.free(x(i) + s.getStepX(), -2, z + s.getStepZ())) { k.set(x(i), -2, z, B("clay")); break; }
        g.lampPost(x(lay == 1 ? 0 : 6), lay == 1 ? 4 : d - 1);
        g.yard.woodpile(x(w - 1), 2, 4, near());
        k.doorAt(x(lay == 1 ? 6 : 6), 0, BuildingCatalogue.DOOR_CART);
    }

    /** Column i steps beside the middle column of a thing that is not mirrored itself. */
    private int kx(int c, int i) { return x(c) + i; }

    /** Rows of raw bricks under a long roof. */
    private void dry(Box b) {
        boolean along = b.w() > b.d();
        shed(b, 3, along, k.roll(513) < 0.6 ? Shell.GABLE : Shell.HIP);
        int n = along ? b.w() : b.d();
        for (int i = 1; i < n - 1; i++) for (int s = -1; s <= 1; s += 2) {
            if (i % 3 == 0) continue;
            int px = along ? b.x0() + i : (b.x0() + b.x1()) / 2 + s, pz = along ? (b.z0() + b.z1()) / 2 + s : b.z0() + i;
            k.put(px, 0, pz, B("mud_bricks"));
            if (k.h(px, 1, pz) < 0.55 && k.at(px, 0, pz).is(B("mud_bricks").getBlock())) k.put(px, 1, pz, bottom(B("mud_brick_slab")));
        }
        for (int i = 2; i < n; i += 6) lampUnder(along ? b.x0() + i : (b.x0() + b.x1()) / 2, along ? (b.z0() + b.z1()) / 2 : b.z0() + i, 2);
    }

    // ================================================================================================= smelter

    /** The hall in one of the forms of workshops, one or two furnace stacks against it, ore, charcoal and slag in heaps. */
    private void smelter() {
        g.trodden(0, 0, w - 1, d - 1);
        int hw = w - 6;
        boolean twin = d >= 14 && k.roll(511) < 0.5, round = k.roll(512) < 0.45;
        int high = 4 + (k.roll(513) < 0.4 ? 1 : 0), z0 = k.roll(514) < 0.3 ? 3 : 1;
        Box b = m(1, z0, hw, d - 2);
        Wall q = l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.STONE;
        Mass mass = new Mass(sh);
        boolean open = k.roll(515) < 0.4;
        Mass.Wing hall = mass.add(b, high, q).roof(b, k.roll(516) < 0.35 || l.flat, sh.ends());
        mass.pillars = k.roll(517) < 0.5 || l.single == Wall.MUD;
        if (open) hall.open(Direction.NORTH);
        hall.blank.add(near());
        mass.build();
        Face a = hall.face(Direction.NORTH);
        if (!open) mass.wide(a, q, a.n / 2 - 1, a.n / 2 + 1, 3, true);
        int cx = b.x0() + a.n / 2;
        k.doorAt(cx, 0, BuildingCatalogue.DOOR_CART);
        int sx = x(hw + 2), into = left ? -1 : 1;
        int[] zs = twin ? new int[]{4, d - 5} : new int[]{d / 2};
        Paint brick = f.mix("bricks", "granite", 16);
        for (int zz : zs) {
            int tall = 7 + (int) (3 * k.roll(518));
            for (int y = 0; y < tall; y++) {
                double r = round ? y < 4 ? 2.4 : 1.5 : y < 4 ? 2 : 1;
                for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) {
                    if (round ? i * i + j * j > r * r : Math.max(Math.abs(i), Math.abs(j)) > r) continue;
                    boolean corner = Math.abs(i) == 2 && Math.abs(j) == 2;
                    if (hall.b.in(sx + i, zz + j) && y >= high) continue;
                    k.set(sx + i, y, zz + j, y < 4 ? (corner ? l.quoin : l.stone).at(sx + i, y, zz + j) : brick.at(sx + i, y, zz + j));
                }
            }
            k.set(sx, tall, zz, B("campfire"));
            int wx = sx + 2 * into;   // the hearth in the wall of the hall
            for (int s = -1; s <= 1; s++) for (int y = 0; y < 3; y++) k.set(wx, y, zz + s, B("bricks"));
            k.set(wx, 0, zz, B("campfire"));
            k.set(wx, 1, zz, stair(B("brick_stairs"), near(), true));
            for (int s = -1; s <= 1; s++) k.set(wx + into, -1, zz + s, B("bricks"));
        }
        Room r = mass.floor(hall);
        for (int zz : zs) for (int s = -1; s <= 1; s++) r.keep(sx + 3 * into, zz + s);
        r.keep(cx, z0 + 1);
        r.keep(cx, z0 + 2);
        int[] c = r.wallSpot(near());
        if (c != null) r.job(c[0], c[1], facing(B("blast_furnace"), near().getOpposite()), "armorer");
        r.put((b.x0() + b.x1()) / 2, zs[0] - (d > 12 ? 2 : 1), facing(B("anvil"), Direction.NORTH));
        c = r.wallSpot(Direction.SOUTH);
        if (c != null) r.put(c[0], c[1], B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        r.anywhere(Inside.barrel());
        r.anywhere(B("chest"));
        r.anywhere(Inside.barrel());
        mass.lights(hall, r);
        double e = k.roll(519);
        if (!twin) {
            g.heap(x(w - 3) , e < 0.5 ? 1.4 : d - 2.4, 2.4, 1.8, f.mix("blackstone", "coal_ore", 8), B("blackstone_slab"));
            g.heap(x(w - 3), e < 0.5 ? d - 2.4 : 1.4, 2.5, 2.2, f.mix("cobbled_deepslate", "blackstone", 35, "basalt", 12), B("cobbled_deepslate_slab"));
        } else g.heap(x(w - 2), d / 2.0, 1.9, 1.6, f.mix("cobbled_deepslate", "blackstone", 35), B("cobbled_deepslate_slab"));
        if (z0 > 1) g.yard.woodpile(b.x0() + 1, z0 - 1, 3, Direction.NORTH);
        g.lampPost(x(w - 1), d / 2 + 3 < d ? 0 : 3);
        if (Mud.built(l)) new Mud(sh).paint(b);
    }

    // ================================================================================================= charcoal and peat

    /**
     * Wood that smoulders under earth: round stacks, one to three of them, some not yet covered or raked out, a long clamp, or an oven of
     * stone; the burners' hut of logs, sods or poles before or behind the wood for the next stack.
     */
    private void charcoal() {
        double q = k.roll(512);
        int kind = q < 0.4 && l.single != Wall.LIME && l.single != Wall.MUD ? 2 : q < 0.6 && !l.p.arid() ? 1 : 0;   // logs or walls; sods; poles
        double form = k.roll(516);
        boolean clamp = form >= 0.4 && form < 0.62, oven = form >= 0.86, front = k.roll(517) < 0.45;
        int n = clamp || oven && w < 16 ? 0 : w >= 16 || form >= 0.62 && !oven ? 2 : 1;
        for (int i = 0; i < w; i++) for (int z = 0; z < d; z++) k.set(i, -1, z, B(turf));
        BlockState earth = B("coarse_dirt");
        if (clamp) clamp(w - 7, 2, w - 3, Math.min(d - 3, 10));
        if (oven) oven(w - 4 - (w > 13 ? 1 : 0), w >= 16 ? d - 4 : 4);
        for (int j = 0; j < (oven ? Math.min(n, 1) : n); j++) {
            double r = j == 0 && w >= 16 ? 3.2 : 2.3;   // the hut keeps a few blocks away from the fire
            int cx = w - 1 - (r > 3 ? 3 : 2) - (w > 13 ? 1 : 0), cz = j == 0 ? r > 3 ? 4 : 3 : d - 4;
            int state = j == 0 ? 0 : k.h(j, 31, 1) < 0.6 ? 1 : 2;
            for (int i = -4; i <= 4; i++) for (int z = -4; z <= 4; z++) {
                double e = Math.sqrt(i * i + z * z);
                if (e > r + 0.9) continue;
                k.set(x(cx + i), -1, cz + z, B(state == 2 && e < r && k.h(cx + i, 34, cz + z) < 0.6 ? "blackstone" : "coarse_dirt"));   // bare earth round the stack and nowhere else
                if (e > r) continue;
                for (int y = 0; y < 4 && e * e + 1.1 * y * y <= r * r; y++) {
                    if (state == 0) k.set(x(cx + i), y, cz + z, earth);
                    else if (state == 1) k.set(x(cx + i), y, cz + z, Frame.log(B(wood + "_log"), Direction.Axis.Y));
                    else if (y == 0 && k.h(cx + i, 35, cz + z) < 0.35) k.set(x(cx + i), 0, cz + z, bottom(B("blackstone_slab")));
                }
            }
            if (state != 0) continue;
            int top = 0;
            while (top < 5 && !k.free(x(cx), top, cz)) top++;
            if (!l.p.arid()) for (int i = -2; i <= 2; i++) for (int z = -2; z <= 2; z++) {   // turf laid flat round the smoke hole
                int y = 3;
                while (y >= 0 && k.free(x(cx + i), y, cz + z)) y--;
                if (y == (r > 3 ? 2 : 1) && i * i + z * z < (r - 0.8) * (r - 0.8)) k.set(x(cx + i), y, cz + z, B("grass_block"));
            }
            k.set(x(cx), top - 1, cz, B("campfire").trySetValue(BlockStateProperties.SIGNAL_FIRE, false));
        }
        if (kind == 0) hut(front ? m(1, 1, 5, 5) : m(1, d - 6, 5, d - 2), front ? near() : Direction.NORTH, l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.LOGS, 3, Shell.GABLE, true);
        else {   // a round hut of poles, under sods or bark
            int cx = 3, cz = front ? 3 : d - 4, px = x(cx);
            BlockState sod = B("rooted_dirt"), bark = B("stripped_spruce_wood");
            Paint skin = kind == 1 ? f.mix("rooted_dirt", "coarse_dirt", 40) : f.mix("stripped_spruce_wood", "spruce_planks", 30);
            Frame.Cover cone = kind == 1 ? new Frame.Cover(Frame.plain(bottom(B("mud_brick_slab"))), Frame.plain(B("mud_brick_stairs")), Frame.plain(sod), sod)
                    : new Frame.Cover(Frame.plain(B("spruce_slab")), Frame.plain(B("spruce_stairs")), Frame.plain(bark), top(B("spruce_slab")));
            for (int i = -2; i <= 2; i++) for (int z = -2; z <= 2; z++) {
                double e = Math.hypot(i, z);
                if (e > 2.5) continue;
                k.set(px + i, -1, cz + z, B("coarse_dirt"));
                for (int y = 0; y < 3; y++) k.set(px + i, y, cz + z, e > 1.5 ? skin.at(px + i, y, cz + z) : Frame.AIR);
            }
            f.field(px - 3, cz - 3, px + 3, cz + 3, 2, (i, z) -> { double e = Math.hypot(i - px, z - cz); return e > 3.3 ? Frame.OPEN : 5 + (int) Math.floor(2.1 * (3.2 - e)); }, cone);
            Face a = f.new Face(x(cx), cz - 2, 1, Direction.NORTH);
            f.door(a, 0, 0, l.door, false);
            Room r = in.room(new Box(x(cx) - 1, cz - 1, x(cx) + 1, cz + 1), 0, 3, new int[]{x(cx), cz - 1});
            r.beds(k.s.type().beds(k.s.variant()));
            if (l.winter < 10) new Cot(sh).fire(r, new Box(x(cx) - 1, cz - 1, x(cx) + 1, cz + 1), 0, 3, new int[]{x(cx), cz - 1}, false);
            r.anywhere(B("chest"));
            r.lamp(x(cx), cz);
        }
        // wood for the next stack, the place where the coal is bagged
        int z0 = front ? d - 3 : 1;
        if (k.roll(518) < 0.5) { for (int i = 0; i < 3; i++) for (int y = 0; y < (i == 2 ? 1 : 2); y++) for (int z = z0; z < z0 + 2; z++) k.put(x(1 + i), y, z, Frame.log(B(wood + "_log"), Direction.Axis.Z)); }
        else for (int i = 0; i < 4; i++) for (int y = 0; y < (i % 3 == 0 ? 1 : 2); y++) k.put(x(1 + i), y, front ? d - 2 : 1, Frame.log(B(wood + "_log"), Direction.Axis.Z));
        job(w / 2 - 1, 1, facing(B("fletching_table"), Direction.NORTH), "fletcher");
        for (int z : new int[]{0, d - 2}) for (int i : new int[]{w / 2 + 2, w / 2 - 2, w / 2 + 3}) if (k.free(x(i), 0, z) && k.free(x(i), 2, z)) { g.lampPost(x(i), z); break; }   // beside the way in
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** A long clamp: billets laid across under earth, open at the end that is still being stacked. */
    private void clamp(int a0, int z0, int a1, int z1) {
        for (int z = z0; z <= z1; z++) for (int y = 0; y < 3; y++) for (int a = a0 + y; a <= a1 - y; a++) {
            boolean bare = z < z0 + 2, skin = y == 2 || a == a0 + y || a == a1 - y;
            if (z == z1 && y > 0 || z == z1 - 1 && y == 2) continue;   // it slopes down to the back
            k.set(x(a), y, z, bare || !skin ? Frame.log(B(wood + "_log"), Direction.Axis.Z) : !l.p.arid() && y > 0 && k.h(a, 36, z) < 0.6 ? B("grass_block") : B("coarse_dirt"));
        }
        for (int z = z0 + 3; z < z1 - 1; z += 3) k.set(x((a0 + a1) / 2), 2, z, B("campfire").trySetValue(BlockStateProperties.SIGNAL_FIRE, false));
        for (int z = z0; z <= z1; z++) for (int a = a0 - 1; a <= a1 + 1; a++) k.set(x(a), -1, z, B("coarse_dirt"));
    }

    /** An oven of rough stone like a beehive, its mouth walled up with bricks while it burns. */
    private void oven(int a, int z) {
        for (int i = -3; i <= 3; i++) for (int j = -3; j <= 3; j++) {
            double e = Math.hypot(i, j);
            if (e > 3.3 || a + i >= w || z + j >= d) continue;
            k.set(x(a + i), -1, z + j, B("coarse_dirt"));
            for (int y = 0; y < 4; y++) {
                double r = y < 2 ? 2.6 : y < 3 ? 2.1 : 1.1;
                if (e <= r) k.set(x(a + i), y, z + j, l.stone.at(x(a + i), y, z + j));
            }
        }
        k.set(x(a), 0, z - 2, B("bricks"));
        k.set(x(a), 1, z - 2, B("bricks"));
        k.set(x(a), 3, z, B("campfire").trySetValue(BlockStateProperties.SIGNAL_FIRE, false));
        for (int i = -1; i <= 1; i += 2) k.set(x(a + i), 0, z - 3, bottom(B("blackstone_slab")));
    }

    /** One or two trenches in steps, narrow ribs side by side or an old pit full of water; the turves in rows, rings or beehive stacks, a hut or a sledge. */
    private void peat() {
        for (int i = 0; i < w; i++) for (int z = 0; z < d; z++) { double q = k.h(i, 1, z); k.set(i, -1, z, B(q < 0.5 ? "grass_block" : q < 0.8 ? "podzol" : "moss_block")); }
        boolean hut = w >= 15 && k.roll(511) < 0.7;
        int n = k.roll(512) < 0.45 ? 1 : 2, x1 = hut ? w - 7 : w - 2;
        double form = k.roll(516);
        if (form < 0.3) {   // narrow cuts from side to side, a bank left between them for the barrow
            for (int z = 4; z < d - 1; z += 3) for (int a = 1; a <= x1; a++) for (int j = 0; j < 2 && z + j < d - 1; j++) {
                int deep = Math.min(2, Math.min(a, x1 + 1 - a)) - (j == 0 && a % 4 == 0 ? 1 : 0);
                for (int y = -4; y < 0; y++) k.set(x(a), y, z + j, y >= -deep ? Frame.AIR : y == -deep - 1 && k.h(a, 2, z + j) < 0.3 ? B("mud") : B("packed_mud"));
            }
        } else if (form < 0.55) {   // the old pit has filled: open water between rushes, one fresh cut at its edge
            double cx = (x1 + 1) / 2.0, cz = (d + 3) / 2.0, rx = (x1 - 1) / 2.0 + 0.4, rz = (d - 6) / 2.0 + 0.6;
            for (int a = 1; a <= x1; a++) for (int z = 4; z < d - 1; z++) {
                double e = Math.pow((a - cx) / rx, 2) + Math.pow((z - cz) / rz, 2) + 0.35 * (k.h(a / 2, 44, z / 2) - 0.5);
                if (e >= 1) continue;
                k.set(x(a), -3, z, B("packed_mud"));
                k.set(x(a), -2, z, e > 0.7 ? B("mud") : B("water"));
                k.set(x(a), -1, z, Frame.AIR);
                if (e <= 0.7 && k.h(a, 45, z) < 0.2) k.set(x(a), -1, z, B("lily_pad"));
            }
            for (int a = 1; a <= x1; a++) for (int z = 4; z < d - 1; z++) if (k.free(x(a), -1, z) && !k.free(x(a), -2, z) && Look.name(k.at(x(a), -2, z)).equals("mud") && k.h(a, 46, z) < 0.35) k.set(x(a), -1, z, B(k.h(a, 47, z) < 0.5 ? "fern" : "short_grass"));
        } else for (int j = 0; j < n; j++) {
            int a0 = n == 1 ? 1 : 1 + j * (x1 / 2 + 1), a1 = n == 1 ? x1 : a0 + x1 / 2 - 2, z0 = 4 + (n > 1 && (j == 1) == k.roll(513) < 0.5 ? 1 : 0), z1 = d - 2;
            boolean wet = k.h(j, 41, 1) < 0.5;
            for (int a = a0; a <= a1; a++) for (int z = z0; z <= z1; z++) {
                int deep = Math.min(Math.min(a - a0 + 1, a1 - a + 1), Math.min(z - z0 + 1, 2));
                if (k.h(a / 2, 42, z / 2) < 0.18 && deep > 1) deep--;
                for (int y = -4; y < 0; y++) k.set(x(a), y, z, y >= -deep ? Frame.AIR : y == -deep - 1 && k.h(a, 2, z) < 0.3 ? B("mud") : B("packed_mud"));
                if (wet && z == z1 && deep == 2 && a > a0 + 1 && a < a1 - 1) k.set(x(a), -3, z, B("mud"));
            }
        }
        int kind = (int) (3 * k.roll(514));
        for (int j = 0; j < (x1 + 1) / 4; j++) {
            int a = 2 + 4 * j, z = 1 + (j & 1);
            if (Math.abs(a - w / 2) < 2) continue;
            switch (kind) {
                case 0 -> { for (int i = 0; i < 2; i++) { k.set(x(a + i), 0, z, B("packed_mud")); if (i == 0 || (j & 1) == 0) k.set(x(a + i), 1, z, bottom(B("mud_brick_slab"))); } }
                case 1 -> { for (int i = -1; i <= 1; i++) for (int e = -1; e <= 1; e++) if (i == 0 || e == 0) g.lay(x(a + i), 0, 1 + e, i == 0 && e == 0 ? B("packed_mud") : B("mud_brick_stairs").trySetValue(BlockStateProperties.HORIZONTAL_FACING, i == 0 ? e < 0 ? Direction.SOUTH : Direction.NORTH : x(a + i) < x(a) ? Direction.EAST : Direction.WEST)); k.set(x(a), 1, 1, bottom(B("mud_brick_slab"))); }
                default -> { for (int i = 0; i < 3; i++) g.lay(x(a + i - 1), 0, z, i == 1 ? B("packed_mud") : B("mud_brick_wall")); g.lay(x(a), 1, z, B("mud_brick_wall")); }
            }
        }
        if (hut) hut(m(w - 6, 3, w - 2, d - 3), Direction.NORTH, l.single == Wall.LIME || l.single == Wall.LATTICE ? Wall.BOARDS : l.single, 3, Shell.GABLE, false);
        else { g.lay(x(w - 2), 0, 1, Inside.barrel()); for (int i = 0; i < 2; i++) g.lay(x(w - 4 + i), 0, 2, bottom(B(wood + "_slab"))); }
        for (int z = 1; z < d; z++) if (k.free(w / 2, 0, z) && !k.free(w / 2, -1, z) && k.h(1, 43, z) < 0.75) k.set(w / 2, -1, z, B(wood + "_planks"));   // boards over the soft ground
        g.lampPost(x(w - 1), 0);
        g.lampPost(x(0), 3);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    // ================================================================================================= at the sea

    /** Beds of brine between boards or stones in different grids, white where they have dried; heaps; a store, or in cold countries a house where brine is boiled. */
    private void salt() {
        g.trodden(0, 0, w - 1, d - 1);
        boolean boil = l.t == Tradition.BOREAL || l.t == Tradition.NORTH_COAST || l.t == Tradition.HIGHLAND || k.roll(511) < 0.2, stone = k.roll(512) < 0.4;
        int bw = boil ? 6 : 4, cw = 3 + (int) (3 * k.roll(513)), cd = 3 + (int) (2 * k.roll(514)), z0 = boil && k.roll(515) < 0.5 ? 1 : 4;
        BlockState edge = stone ? l.p.dressed() : l.board;
        int right = w - 2 - (z0 == 1 ? bw : 0);
        for (int a = 1; a <= right; a++) for (int z = z0; z <= d - 2; z++) {
            int i = (a - 1) / (cw + 1), j = (z - z0) / (cd + 1);
            boolean rim = (a - 1) % (cw + 1) == 0 || (z - z0) % (cd + 1) == 0 || a == right || z == d - 2;
            double q = k.h(i, 51, j);
            k.set(x(a), -2, z, B("clay"));
            k.set(x(a), -1, z, rim ? edge : q < 0.3 ? B(k.h(a, 1, z) < 0.75 ? "calcite" : "smooth_quartz") : q < 0.4 && !l.p.arid() ? B("clay") : B("water"));
        }
        int hx = w - 1 - bw;
        if (boil) {
            Box b = m(hx, z0 == 1 ? 2 : 0, w - 2, z0 == 1 ? Math.min(d - 3, 8) : 3);
            if (b.d() < 5) b = new Box(b.x0(), 0, b.x1(), 4);
            for (int i = b.x0(); i <= b.x1(); i++) for (int z = b.z0(); z <= b.z1(); z++) { k.set(i, -1, z, l.p.rubble()); }
            Mass m = new Mass(sh);
            Mass.Wing h = m.add(b, 3, rough() == Wall.TURF ? Wall.STONE : rough()).open(left ? Direction.WEST : Direction.EAST).roof(b, b.w() >= b.d(), Shell.GABLE);
            m.build();
            int c = (b.x0() + b.x1()) / 2, z = (b.z0() + b.z1()) / 2;
            for (int i = 0; i < 2; i++) { k.set(c + i, 0, z, i == 0 ? B("campfire") : l.p.rubble()); if (i == 1) k.set(c + i, 1, z, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3)); }
            Room r = m.floor(h);
            r.anywhere(Inside.barrel());
            m.lights(h, r);
        } else k.view(left ? w - 4 : 0, 0, 4, 4, Direction.NORTH, () -> { g.lean(new Box(0, 0, 3, 3), 2); k.set(1, 0, 2, Inside.barrel()); k.set(2, 0, 2, Inside.barrel()); });
        for (int j = 0; j < 2 + (int) (2 * k.roll(516)); j++) {
            int a = z0 == 4 ? 4 + 3 * j : 0, z = z0 == 4 ? 1 + (j & 1) : 0;
            if (z0 == 4 && a < hx - 1) g.heap(x(a), z, 1.6 + 0.4 * k.h(j, 52, 1), 1.7, Frame.plain(B("calcite")), B("smooth_quartz_slab"));
        }
        if (k.free(x(1), 0, 1)) { k.set(x(1), 0, z0 == 4 ? 1 : 0, l.fence); k.set(x(1), 1, z0 == 4 ? 1 : 0, B("lantern")); }
        k.put(x(2), 0, z0 == 4 ? 2 : 0, B("cauldron"));
        k.doorAt(x(3), 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Fish drying on rails, on high frames in tiers, on poles set like tents, or under a roof. */
    private void racks() {
        for (int i = 0; i < w; i++) for (int z = 0; z < d; z++) k.set(i, -1, z, B(k.h(i, 1, z) < 0.5 ? "gravel" : l.p.arid() ? "sand" : k.h(i, 1, z) < 0.75 ? "coarse_dirt" : "grass_block"));
        double q = k.roll(511);
        int kind = q < 0.3 ? 0 : q < 0.55 ? 1 : q < 0.8 ? 2 : 3;
        BlockState pole = bottom(B("spruce_slab")), fish = B("hanging_roots");
        boolean across = w >= d && k.roll(512) < 0.7;
        int n = across ? w : d, o = across ? d : w;
        for (int row = 2; row < o - 1; row += kind == 1 ? 4 : 3) for (int i = 1; i < n - 1; i++) {
            boolean post = (i - 1) % 4 == 0 || i == n - 2;
            int tall = kind == 1 ? 5 : 3;
            if (kind == 2) {   // two rows of leaning poles that meet under a ridge pole
                for (int s = -1; s <= 0; s++) if (post) for (int y = 0; y < 2; y++) put(across, i, y, row + s, l.fence);
                if (post) put(across, i, 2, row, l.fence);
                put(across, i, post ? 3 : 2, row, pole);
                put(across, i, 2, row - 1, pole);
                if (!post) { hang(across, i, 1, row, fish); hang(across, i, 1, row - 1, fish); }
                continue;
            }
            if (post) for (int y = 0; y < tall; y++) put(across, i, y, row, y == 0 && kind == 1 ? l.p.dressed() : l.fence);
            put(across, i, tall, row, pole);
            if (!post) hang(across, i, tall - 1, row, fish);
            if (kind == 1 && !post) { put(across, i, 2, row, pole); hang(across, i, 1, row, fish); }
            if (kind == 1 && !post && i % 4 == 3 && row + 1 < o) put(across, i, 2, row + 1, pole);
        }
        if (kind == 3) {   // a roof of boards over the rows
            Box b = new Box(0, 1, w - 1, d - 1);
            for (int i : new int[]{0, w - 1}) for (int z = 1; z < d; z += Math.max(2, d - 2)) for (int y = 0; y < 4; y++) k.set(i, y, z, y == 0 ? l.p.dressed() : l.post);
            for (int i = 0; i < w; i++) for (int z = 1; z < d; z++) { int e = Math.min(z - 1, d - 1 - z), y = 4 + e / 2; if (e < 4) k.put(i, y, z, (e & 1) == 0 ? bottom(B("spruce_slab")) : top(B("spruce_slab"))); else k.put(i, 5, z, top(B("spruce_slab"))); }
        }
        k.job(x(w - 1), 0, 0, Inside.barrel(), "fisherman", x(w - 2), 0);
        for (int[] c : new int[][]{{0, 0}, {w - 1, d - 1}, {0, d - 1}}) { if (!k.free(x(c[0]), 0, c[1])) continue; k.set(x(c[0]), 0, c[1], l.fence); k.put(x(c[0]), 1, c[1], B("lantern")); }
        if (w > 11) { k.put(x(w - 1), 0, 2, Inside.barrel()); }
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    private void put(boolean across, int i, int y, int row, BlockState s) { k.put(across ? i : row, y, across ? row : i, s); }

    private void hang(boolean across, int i, int y, int row, BlockState fish) { if (k.h(i, y, row) < 0.85) put(across, i, y, row, fish); }

    /** Sheds for nets and oars: narrow and high, low with its gable to the water, on posts over the shore, two side by side, or a roof that reaches the ground. */
    private void nets() {
        Wall wall = l.single == Wall.LIME || l.single == Wall.MUD || l.single == Wall.STONE ? l.single : Wall.BOARDS;
        double q = k.roll(511);
        int kind = w >= 11 && q < 0.4 ? 3 : q < 0.6 ? 0 : q < 0.8 ? 1 : 2;
        Cot c = new Cot(sh);
        List<Box> bs = kind == 3 ? List.of(m(1, 1, w / 2 - 1, d - 2), m(w / 2 + 1, k.roll(512) < 0.5 ? 1 : 2, w - 2, d - 2)) : List.of(new Box(1, kind == 1 ? 3 : 1, w - 2, d - 2));
        int j = 0;
        for (Box b : bs) {
            int high = kind == 0 ? 5 : kind == 3 ? 3 + (int) (2 * k.h(j, 61, 1)) : kind == 1 ? 3 : 4;
            Wall ww = j == 1 && Mass.timber(wall) && k.roll(513) < 0.5 ? Wall.STONE : wall;
            c.hollow(b, high);
            c.walls(b, List.of(b), high, ww, false);
            boolean along = kind == 1 ? b.w() >= b.d() : false;
            if (l.flat) sh.flat(b, List.of(), high, false);
            else {
                sh.cover(high + 1, false, new Shell.Part(b, along, kind == 2 ? Shell.HALF : Shell.GABLE, 1, 1));
                sh.ceiling(b, high);
            }
            Face a = f.face(b, Direction.NORTH);
            int i = b.w() > 5 && k.roll(514) < 0.5 ? 2 : a.n / 2;
            int[] at = c.door(a, i);
            if (j == 0) { c.doorX = a.px(i, 0); k.doorAt(a.px(i, 0), Math.max(0, b.z0() - 1), BuildingCatalogue.DOOR_FRONT); }
            Face e = f.face(b, near());
            if (Kit.full(e.at(e.n / 2, 1, 0))) e.set(e.n / 2, 1, 0, l.pane);
            Room r = in.room(b.grow(-1), 0, high, at);
            int[] s = r.wallSpot(Direction.SOUTH);
            if (s != null) if (j == 0) r.job(s[0], s[1], Inside.barrel(), "fisherman"); else r.put(s[0], s[1], Inside.barrel());
            r.anywhere(B("chest"));
            r.anywhere(j == 0 ? B("loom") : Inside.barrel());
            in.lamps(r);
            j++;
        }
        if (kind == 1) {   // a rail with nets before it
            for (int i = 1; i < w - 1; i++) { if (Math.abs(i - c.doorX) < 2) continue; boolean post = i == 1 || i == w - 2 || Math.abs(i - c.doorX) == 2; k.put(i, 0, 1, post ? l.fence : Frame.AIR); if (post) k.put(i, 1, 1, l.fence); k.put(i, 2, 1, bottom(B("spruce_slab"))); if (!post) k.put(i, 1, 1, B("hanging_roots")); }
        }
        for (int[] o : new int[][]{{w - 1, 1}, {w - 1, 2}, {0, d - 2}}) if (k.h(o[0], 62, o[1]) < 0.6 && k.free(x(o[0]), 0, o[1])) k.put(x(o[0]), 0, o[1], Inside.barrel());
    }
}
