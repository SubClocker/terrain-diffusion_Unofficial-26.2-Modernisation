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
 * Mills. Watermills stand with their back at the river, whose water a cut leads under the wheel: behind the house, beside it, under a
 * flume on posts or arches, two wheels in a row, or a lying wheel below a small house on legs. Windmills are round towers with or
 * without a stage, eight-sided ones of boards, boxes that turn on a post, small towers with sails of cloth, towers at
 * the side of the miller's house, and in dry countries walls on a flat roof between which upright sails turn. The forms are a choice
 * of the mod after the common kinds of such mills.
 */
final class Mills {
    private enum Water { BACK, SIDE, OVER, DROP, TWO, LYING }

    private enum Wind { TOWER, STAGE, SMOCK, POST, CLOTH, HOUSE, WALLS }

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final int w, d;
    private final boolean left;
    private final String wood;

    private Mills(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.w = k.w;
        this.d = k.d;
        this.left = k.roll(451) < 0.5;
        this.wood = l.frameWood.equals("bamboo") ? "jungle" : l.frameWood;
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Mills h = new Mills(new Shell(new Kit(s, canvas)));
        h.sh.rhythm = (int) (4 * h.k.roll(452));
        h.k.stage(2);
        switch (s.type()) { case WATERMILL -> h.water(); case SAWMILL -> h.saw(); default -> h.wind(); }
        h.k.stage(30);
        new Yard(h.sh).garden();
        h.k.flush();
    }

    // ================================================================================================= water

    private boolean fits(Water p) {
        return switch (p) {
            case BACK -> true;
            case SIDE, OVER -> w >= 11;
            case DROP -> w >= 13 && d >= 11;
            case TWO -> w >= 13;
            case LYING -> w >= 9 && d >= 10 && !l.flat;
        };
    }

    private double liking(Water p) {
        return switch (l.t) {
            case COAST -> switch (p) { case DROP -> 1.4; case BACK, SIDE, OVER -> 1; case TWO -> 0.6; case LYING -> 0.4; };
            case INLAND -> switch (p) { case SIDE, OVER -> 1.3; case TWO, BACK -> 1; case DROP -> 0.5; case LYING -> 0.2; };
            case WET_HILLS -> switch (p) { case OVER, LYING -> 1.5; case SIDE -> 1; case BACK -> 0.7; case DROP -> 0.4; case TWO -> 0.3; };
            case HIGHLAND -> switch (p) { case OVER -> 1.5; case LYING -> 1.2; case SIDE, DROP -> 0.8; case BACK -> 0.6; case TWO -> 0.3; };
            case BOREAL, NORTH_COAST -> switch (p) { case LYING -> 1.5; case OVER, BACK, SIDE -> 1; case TWO -> 0.5; case DROP -> 0; };
            case STEPPE -> switch (p) { case BACK, SIDE -> 1.2; case TWO -> 1; case OVER -> 0.6; case DROP -> 0.5; case LYING -> 0.2; };
            case DESERT -> switch (p) { case DROP -> 2; case SIDE, BACK -> 0.8; case OVER -> 0.5; case TWO -> 0.4; case LYING -> 0; };
            default -> switch (p) { case BACK, SIDE -> 1; case OVER, TWO -> 0.7; case LYING -> 0.8; case DROP -> 0.4; };
        };
    }

    private void water() {
        double sum = 0;
        for (Water p : Water.values()) if (fits(p)) sum += liking(p) * (p == Water.SIDE || p == Water.OVER ? 1.4 : 1);
        double r = k.roll(580) * sum;
        Water form = Water.BACK;
        for (Water p : Water.values()) if (fits(p) && (r -= liking(p) * (p == Water.SIDE || p == Water.OVER ? 1.4 : 1)) < 0) { form = p; break; }
        switch (form) {
            case BACK -> {
                house(0, 0, w, d - 2);
                int size = w >= 13 && k.roll(581) < 0.35 ? 4 : w >= 9 && k.roll(581) < 0.8 ? 3 : 2;
                int c = k.roll(582) < 0.5 || w < 13 ? w / 2 : left ? w - 6 : 5;
                cut(c - 4, d - 1, c + 4, d - 1);
                wheel(c, d - 1, true, size, size > 3 ? 2 : 1, d - 2, -1);
            }
            case TWO -> {
                house(0, 0, w, d - 2);
                cut(1, d - 1, w - 2, d - 1);
                int size = w >= 17 ? 3 : 2;
                int o = Math.max(3, w / 4);
                for (int s = -1; s <= 1; s += 2) wheel(w / 2 + s * o, d - 1, true, size, 1, d - 2, -1);
            }
            case SIDE, OVER -> beside(form == Water.OVER);
            case DROP -> drop();
            default -> lying();
        }
    }

    /** The miller's house, in any of the forms of cottages and houses, on a part of the plot. */
    private void house(int x, int z, int wide, int deep) {
        k.view(x, z, wide, deep, Direction.NORTH, () -> {
            boolean high = wide >= 9 && deep >= 9 && !l.flat && k.roll(583) < switch (l.t) { case INLAND, HIGHLAND, COAST -> 0.6; case WET_HILLS, BOREAL -> 0.35; default -> 0.15; };
            if (high) { House h = new House(new Shell(k)); h.plain = true; h.front = 1; h.draw(); }
            else new Cot(new Shell(k)).any();
        });
    }

    /** Water of a race below the ground; at the back edge of the plot a sluice of boards holds it, as the land or the river there may lie lower. */
    private BlockState race(int z) { return z < d - 1 ? B("water") : Kit.shutter(B(wood + "_trapdoor"), Direction.NORTH).trySetValue(BlockStateProperties.WATERLOGGED, true); }

    /** Water from the river in a cut between walls. */
    private void cut(int x0, int z0, int x1, int z1) {
        x0 = Math.max(1, x0);
        x1 = Math.min(w - 2, x1);
        for (int x = x0 - 1; x <= x1 + 1; x++) for (int z = z0 - 1; z <= z1; z++) {
            boolean in = x >= x0 && x <= x1 && z >= z0;
            if (!in && Kit.full(k.at(x, 0, z))) continue;
            k.set(x, -3, z, l.p.rubble());
            k.set(x, -2, z, in ? race(z) : l.p.rubble());
            k.set(x, -1, z, in ? race(z) : l.p.dressed());
        }
    }

    /**
     * An upright wheel: middle at {@code a} along its plane and {@code cy} high, the plane {@code p}, along x or z. Its axle runs
     * {@code toward} (-1, 1) from the plane into the wall of the mill, at the latest at {@code to}.
     */
    private void wheel(int a, int p, boolean alongX, int r, int cy, int to, int toward) {
        String w0 = l.t == Tradition.TROPICS || l.t == Tradition.SAVANNA ? wood : k.roll(585) < 0.55 || wood.equals("dark_oak") ? "spruce" : "oak";
        String pale = l.t == Tradition.TROPICS ? "bamboo" : w0.equals("spruce") ? "oak" : "birch";   // spokes of fresher wood than the wet rim
        BlockState rim = B(w0 + "_planks"), spoke = B(pale + "_fence");
        double from = r == 4 ? 3.1 : r - 0.55;   // the rim one block thick, so that one looks through between the spokes
        for (int u = -r; u <= r; u++) for (int v = -r; v <= r; v++) {
            double q = Math.sqrt(u * u + v * v);
            if (q > r + 0.25) continue;
            int x = alongX ? a + u : p, y = cy + v, z = alongX ? p : a + u;
            if (q > from) k.set(x, y, z, rim);
            else if (u == 0 || v == 0) k.set(x, y, z, spoke);
            else if (y >= 0) k.put(x, y, z, Frame.AIR);
        }
        Direction.Axis ax = alongX ? Direction.Axis.Z : Direction.Axis.X;
        BlockState axle = Frame.log(B("stripped_" + w0 + "_log"), ax);
        int j = p, m = 0;
        for (; m < 6; j += toward, m++) {
            int x = alongX ? a : j, z = alongX ? j : a;
            if (x < 0 || z < 0 || x >= this.w || z >= d) break;
            boolean wall = Kit.full(k.at(x, cy, z)) && j != p;
            k.set(x, cy, z, axle);
            if (wall || j == to) break;
        }
        k.set(alongX ? a : p, cy, alongX ? p : a, Frame.log(B(w0 + "_log"), ax));
        int bx = alongX ? a : p + toward, bz = alongX ? p + toward : a;   // the bearing
        for (int y = 0; y < cy; y++) k.put(bx, y, bz, l.stone.at(bx, y, bz));
    }

    /** The wheel at the side of the house, seen from the street, its race cut in from the river; with a flume above it where water comes from the hill. */
    private void beside(boolean over) { beside(over, null); }

    private void beside(boolean over, Box built) {
        int hw = w - 4, x = left ? w - 2 : 1, in = left ? -1 : 1;
        int r = w >= 13 ? 3 : 2;
        if (built == null) house(left ? 0 : 4, 0, hw, d);
        int a = d >= 13 && k.roll(582) < 0.5 ? d - 7 : d - 5, cy = over ? 2 : 1, z0 = Math.max(2, a - 4);
        int reach = 1;
        if (built == null) {   // close to the wall, also where the house is narrower than its place
            int gap = 1;
            while (gap < 6 && !Kit.full(k.at(x + in * gap, cy, a))) gap++;
            boolean clear = gap > 1 && gap < 6;
            for (int g = 1; clear && g < gap; g++) for (int z = z0; z < d; z++) for (int y = 0; y < cy + 4; y++) if (!k.free(x + in * g, y, z)) clear = false;
            if (clear) x += in * (gap - 1); else reach = gap;
        }
        cut(x, z0, x, d - 1);
        for (int z = z0; z < d; z++) if (k.free(x + in, 0, z)) k.set(x + in, -1, z, l.p.dressed());
        wheel(a, x, false, r, cy, x + in * reach, in);
        if (over) flume(x, 1, a + r + 1, cy + r + 1);
        // a plank to cross the race, a rail
        for (int z = d - 1; z > d - 3; z--) if (z > a + r + 1) k.put(x, 0, z, bottom(B(wood + "_slab")));
    }

    /** Water led to the wheel above the ground, by its level in the game; no longer in a ruin, where the trough has gaps. */
    private BlockState led(int level) { return l.repair == 0 ? Frame.AIR : B("water").trySetValue(BlockStateProperties.LEVEL, level); }

    /** A trough of boards or stone from the front of the plot to {@code z1}, where its water falls into the race. */
    private void flume(int x, int z0, int z1, int y) {
        z1 = Math.min(z1, d - 1);
        boolean arches = l.t == Tradition.COAST || l.t == Tradition.INLAND || l.t == Tradition.DESERT ? k.roll(586) < 0.7 : k.roll(586) < 0.2;
        BlockState bed = arches ? l.p.dressed() : B(wood + "_planks");
        for (int z = z0; z <= z1; z++) {
            if (z < z1) {
                k.set(x, y, z, z == z0 && arches ? l.p.dressed() : bed);
                k.set(x, y + 1, z, z == z0 ? arches ? l.p.dressed() : bed : led(0));
            } else {
                k.set(x, y + 1, z, led(1));
                for (int j = y; j >= 0; j--) if (k.free(x, j, z)) k.set(x, j, z, led(8));
            }
            for (int s = -1; s <= 1; s += 2) {
                if (x + s < 0 || x + s >= w || !k.free(x + s, y + 1, z)) continue;
                k.set(x + s, y + 1, z, arches ? l.p.dressedWall() : Kit.shutter(B(wood + "_trapdoor"), s < 0 ? Direction.WEST : Direction.EAST));
            }
        }
        if (z1 + 1 < d) k.set(x, y + 1, z1 + 1, arches ? l.p.dressedWall() : Kit.shutter(B(wood + "_trapdoor"), Direction.SOUTH));
        for (int z = z0; z < z1; z += 4) {
            boolean ground = k.free(x, 0, z) || z == z0;
            if (!ground) continue;
            for (int j = 0; j < y; j++) if (k.free(x, j, z)) k.set(x, j, z, arches || z == z0 ? l.stone.at(x, j, z) : j == 0 ? l.p.dressed() : l.post);
            for (int s = -1; s <= 1; s += 2) if (z + s > z0 - 1 && z + s < z1) k.put(x, y - 1, z + s, stair(arches ? l.stoneStair : l.boardStair, s < 0 ? Direction.SOUTH : Direction.NORTH, true));
        }
    }

    // ---- sawmills

    /** A saw frame in an open shed, the wheel behind it or at its side, logs coming in on one end and boards going out on the other. */
    private void saw() {
        double q = k.roll(580);
        boolean side = w >= 11 && q >= 0.4, over = q > 0.72 && l.t != Tradition.STEPPE && l.t != Tradition.DESERT, lodge = k.roll(581) < 0.5;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) { double e = k.h(x, 1, z); k.set(x, -1, z, e < 0.5 ? B(l.p.arid() ? "packed_mud" : "coarse_dirt") : e < 0.8 ? B("gravel") : l.p.rubble()); }
        Box b = side ? left ? new Box(1, 1, w - 5, d - 2) : new Box(4, 1, w - 2, d - 2) : new Box(1, 2, w - 2, d - 3);
        int high = 4 + (k.roll(582) < 0.35 ? 1 : 0);
        Mass m = new Mass(sh);
        Wall hard = l.single == Wall.MUD || l.single == Wall.LIME ? l.single : Wall.STONE;
        boolean alongX = !side && k.roll(583) < 0.8;
        Mass.Wing shed = m.add(b, high, hard).open(Direction.NORTH).roof(b, alongX, sh.ends()).floor(l.floor);
        shed.open(left ? Direction.WEST : Direction.EAST);
        if (!side && k.roll(584) < 0.6) shed.open(left ? Direction.EAST : Direction.WEST);
        if (side && k.roll(584) < 0.5) shed.open(Direction.SOUTH);
        shed.windows = false;
        m.build();
        Room r = m.floor(shed);
        // the sawyers' room in a corner of the larger ones
        Box in0 = b.grow(-1), room = null;
        if (lodge && (side ? d >= 13 : w >= 13)) {
            room = side ? new Box(in0.x0(), d - 6, in0.x1(), in0.z1()) : left ? new Box(in0.x1() - 3, in0.z0(), in0.x1(), in0.z1()) : new Box(in0.x0(), in0.z0(), in0.x0() + 3, in0.z1());
            int p = side ? room.z0() - 1 : left ? room.x0() - 1 : room.x1() + 1;
            for (int i = side ? b.x0() : b.z0(); i <= (side ? b.x1() : b.z1()); i++) for (int y = 0; y < high; y++) { int x = side ? i : p, z = side ? p : i; if (k.free(x, y, z)) k.set(x, y, z, in.boarding(x, y, z)); }
            for (Direction s : Frame.SIDES) { Face a = f.face(room.grow(1), s); for (int i = 0; i < a.n; i++) for (int y = 0; y < high; y++) if (k.free(a.px(i, 0), y, a.pz(i, 0))) k.set(a.px(i, 0), y, a.pz(i, 0), y == 1 && i == a.n / 2 ? l.pane : in.boarding(a.px(i, 0), y, a.pz(i, 0))); }
            Face a = f.face(room.grow(1), side ? Direction.NORTH : left ? Direction.WEST : Direction.EAST);
            int i = a.n / 2 + 1;
            for (int y = 0; y < 3; y++) a.set(i, y, 1, Frame.AIR);
            f.door(a, i, 0, l.door, false);
            a.set(i, 2, 0, l.board);
            Room o = in.room(room, 0, high, new int[]{a.px(i, -1), a.pz(i, -1)});
            o.anywhere(B("chest"));
            o.anywhere(B("crafting_table"));
            in.lamps(o);
            for (int x = room.x0() - 1; x <= room.x1() + 1; x++) for (int z = room.z0() - 1; z <= room.z1() + 1; z++) if (r.has(x, z)) r.take(x, z);
            r.keep(a.px(i, 1), a.pz(i, 1));
            r.keep(a.px(i, 2), a.pz(i, 2));
        }
        Box work = room == null ? in0 : side ? new Box(in0.x0(), in0.z0(), in0.x1(), room.z0() - 2) : left ? new Box(in0.x0(), in0.z0(), room.x0() - 2, in0.z1()) : new Box(room.x1() + 2, in0.z0(), in0.x1(), in0.z1());
        // the frame with its blades and the log on its carriage
        boolean along = work.w() >= work.d();
        int cx = (work.x0() + work.x1()) / 2, cz = (work.z0() + work.z1()) / 2, half = ((along ? work.w() : work.d()) - 1) / 2;
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < high; y++) k.set(along ? cx : cx + s, y, along ? cz + s : cz, l.post);
        BlockState log = Frame.log(B("stripped_" + wood + "_log"), along ? Direction.Axis.X : Direction.Axis.Z), bark = Frame.log(B(wood + "_log"), along ? Direction.Axis.X : Direction.Axis.Z);
        k.set(cx, 0, cz, l.fence);
        k.set(cx, 1, cz, log);
        k.set(cx, 2, cz, B("iron_bars"));
        k.set(cx, 3, cz, Frame.log(l.post, along ? Direction.Axis.Z : Direction.Axis.X));
        for (int i = 1; i <= Math.min(3, half); i++) for (int s = -1; s <= 1; s += 2) {
            int x = along ? cx + s * i : cx, z = along ? cz : cz + s * i;
            if (!r.has(x, z)) continue;
            r.put(x, z, top(B(wood + "_slab")));
            if (s < 0) k.set(x, 1, z, bark); else if (i < 3) k.set(x, 1, z, bottom(B(wood + "_slab")));
        }
        for (int s = -1; s <= 1; s++) r.take(along ? cx : cx + s, along ? cz + s : cz);
        if (side) beside(over, b); else {
            int c = Math.max(4, Math.min(w - 5, cx));
            cut(c - 4, d - 1, c + 4, d - 1);
            wheel(c, d - 1, true, w >= 13 && k.roll(581) < 0.6 ? 3 : 2, 1, d - 2, -1);
        }
        int[] at = r.wallSpot(Direction.SOUTH);
        if (at == null) at = r.wallSpot(Direction.WEST);
        if (at == null) at = r.wallSpot(Direction.EAST);
        if (at != null) r.job(at[0], at[1], facing(B("fletching_table"), Direction.NORTH), "fletcher");
        r.anywhere(Inside.barrel());
        // stacks: boards ready for the cart, logs waiting
        int bx = left ? b.x1() - 1 : b.x0() + 1;
        for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) if (r.free(bx - (left ? i : -i), b.z0() + 1 + j) && r.put(bx - (left ? i : -i), b.z0() + 1 + j, B(wood + "_planks"))) k.set(bx - (left ? i : -i), 1, b.z0() + 1 + j, i == 0 ? B(wood + "_planks") : bottom(B(wood + "_slab")));
        int lx = left ? 0 : w - 1;
        for (int z = 1; z < Math.min(d - 3, 6); z++) if (k.free(lx, 0, z)) k.set(lx, 0, z, Frame.log(B(wood + "_log"), Direction.Axis.Z));
        m.lights(shed, r);
        k.doorAt((b.x0() + b.x1()) / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** Water on arches, a tower in which it drops, and the lying wheel under the vault of a small stone house. */
    private void drop() {
        int x = left ? w - 3 : 2, tz = Math.max(4, d - 7), y = 5 + (d >= 13 ? 1 : 0), hw = w - 5;
        house(left ? 0 : 5, 0, hw, d - 1);
        for (int j = -1; j <= y + 1; j++) for (int a = -1; a <= 1; a++) for (int z = tz - 1; z <= tz + 1; z++) {
            boolean mid = a == 0 && z == tz;
            if (j > y - 2 && a != 0 && z != tz) continue;
            k.set(x + a, j, z, mid && j > y - 1 ? led(0) : l.stone.at(x + a, j, z));
        }
        for (int s = -1; s <= 1; s += 2) k.put(x + s, y + 2, tz, l.p.dressedWall());
        for (int z = 1; z < tz - 1; z++) {   // the arches
            k.set(x, y, z, l.p.dressed());
            k.set(x, y + 1, z, z == 1 ? l.p.dressed() : led(0));
            for (int s = -1; s <= 1; s += 2) k.set(x + s, y + 1, z, l.p.dressedWall());
        }
        k.set(x, y + 1, tz - 1, led(0));
        for (int s = -1; s <= 1; s += 2) k.set(x + s, y + 1, tz - 1, l.p.dressedWall());   // where the channel enters the tower
        for (int z = 1; z < tz - 1; z += 4) {
            for (int j = 0; j < y; j++) k.set(x, j, z, l.stone.at(x, j, z));
            for (int s = -1; s <= 1; s += 2) if (z + s > 0 && z + s < tz - 1) k.put(x, y - 1, z + s, stair(l.stoneStair, s < 0 ? Direction.SOUTH : Direction.NORTH, true));
        }
        if (k.free(x, y - 1, tz - 2)) k.put(x, y - 1, tz - 2, stair(l.stoneStair, Direction.SOUTH, true));
        // the wheel in its pit at the foot of the tower, open to the river
        cut(x - 1, tz + 2, x + 1, d - 1);
        lyingWheel(x, tz + 3);
        for (int s = -1; s <= 1; s += 2) for (int j = 0; j < 2; j++) k.set(x + s, j, tz + 2, l.stone.at(x + s, j, tz + 2));
        k.set(x, 2, tz + 2, l.p.dressed());
        for (int s = -1; s <= 1; s++) k.put(x + s, s == 0 ? 3 : 2, tz + 2, bottom(l.stoneSlab));
        if (l.repair > 0) for (int j = 0; j < 2; j++) k.put(x, j, tz + 2, led(8));
    }

    /** Eight blades round an upright shaft, just above the water. */
    private void lyingWheel(int x, int z) {
        if (z + 1 >= d) return;
        BlockState blade = B("spruce_slab");
        for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) k.set(x + a, 0, z + b, a == 0 && b == 0 ? Frame.log(B("stripped_spruce_log"), Direction.Axis.Y) : bottom(blade));
        k.put(x, 1, z, B("spruce_fence"));
        k.put(x, 2, z, B("spruce_fence"));
    }

    /** A house on legs across the cut, the lying wheel under its floor, a chute of boards that brings the water. */
    private void lying() {
        Cot[] c = new Cot[1];
        k.view(0, 0, w, d - 1, Direction.NORTH, () -> { c[0] = new Cot(new Shell(k)); c[0].legs(); });
        int x = w / 2;
        for (int z = 4; z < d; z++) for (int a = x - 1; a <= x + 1; a++) {
            if (!k.free(a, 0, z)) { if (!Kit.full(k.at(a, 0, z)) || k.at(a, 0, z).is(net.minecraft.tags.BlockTags.SLABS) || z > 5 && k.at(a, 0, z).is(B("hay_block").getBlock())) k.set(a, 0, z, Frame.AIR); else continue; }
            k.set(a, -3, z, l.p.rubble());
            k.set(a, -2, z, race(z));
            k.set(a, -1, z, race(z));
        }
        int m = d / 2 + 1;
        for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) if (k.free(x + a, 0, m + b)) k.set(x + a, 0, m + b, a == 0 && b == 0 ? Frame.log(B("stripped_spruce_log"), Direction.Axis.Y) : bottom(B("spruce_slab")));
        for (int y = 1; y < 3; y++) if (k.free(x, y, m)) k.set(x, y, m, B("spruce_fence"));
        // the chute, down from the side
        int s = left ? 1 : -1;
        for (int j = 2; x + s * j >= 0 && x + s * j < w; j++) {
            int cx = x + s * j, y = Math.min(2, (j - 1) / 2);
            if (!k.free(cx, y, m)) continue;
            k.set(cx, y, m, (j & 1) == 0 ? bottom(B(wood + "_slab")) : top(B(wood + "_slab")));
            for (int b = -1; b <= 1; b += 2) if (k.free(cx, y, m + b)) k.put(cx, y, m + b, Kit.shutter(B(wood + "_trapdoor"), b < 0 ? Direction.NORTH : Direction.SOUTH));
        }
    }

    // ================================================================================================= wind

    private boolean fits(Wind p) {
        return switch (p) {
            case TOWER, CLOTH -> true;
            case POST -> w >= 11 && d >= 13;
            case STAGE -> w >= 15 && d >= 15;
            case SMOCK -> w >= 11 && d >= 13;
            case HOUSE -> w >= 15 && d >= 13;
            case WALLS -> w >= 11;
        };
    }

    private double liking(Wind p) {
        return switch (l.t) {
            case COAST -> switch (p) { case CLOTH -> 2; case TOWER -> 1.2; case HOUSE -> 0.8; case STAGE -> 0.4; case POST -> 0.2; default -> 0; };
            case INLAND -> switch (p) { case TOWER, STAGE -> 1.3; case POST, SMOCK -> 1; case HOUSE -> 0.8; case CLOTH -> 0.1; default -> 0; };
            case STEPPE -> switch (p) { case POST -> 1.5; case SMOCK, STAGE -> 1; case TOWER, HOUSE -> 0.7; case WALLS -> 0.3; case CLOTH -> 0; };
            case BOREAL -> switch (p) { case POST -> 1.8; case SMOCK -> 1.4; case STAGE -> 0.8; case TOWER, HOUSE -> 0.5; default -> 0; };
            case NORTH_COAST -> switch (p) { case SMOCK, STAGE -> 1.3; case POST -> 1.2; case TOWER -> 1; case HOUSE -> 0.8; default -> 0; };
            case DESERT -> switch (p) { case WALLS -> 2.2; case TOWER, CLOTH -> 0.7; case HOUSE -> 0.4; default -> 0; };
            case SAVANNA -> switch (p) { case TOWER, CLOTH -> 1; case HOUSE -> 0.8; case POST, WALLS -> 0.5; default -> 0.3; };
            case TROPICS -> switch (p) { case SMOCK, POST -> 1; case TOWER, STAGE -> 0.8; case HOUSE -> 0.8; case CLOTH -> 0.3; default -> 0; };
            default -> switch (p) { case TOWER, POST -> 1; case SMOCK -> 0.8; case HOUSE, STAGE -> 0.7; case CLOTH -> 0; default -> 0; };
        };
    }

    private void wind() {
        double sum = 0;
        for (Wind p : Wind.values()) if (fits(p)) sum += liking(p);
        double r = k.roll(590) * sum;
        Wind form = Wind.TOWER;
        for (Wind p : Wind.values()) if (fits(p) && (r -= liking(p)) < 0) { form = p; break; }
        int cx = w / 2;
        switch (form) {
            case TOWER -> { int R = Math.min(w >= 15 ? 5 : w >= 13 ? 4 : 3, (d - 5) / 2); mill(cx, R + 4, R, k.roll(591) < 0.5 ? 0.24 : 0.12, false, 0, false); }
            case CLOTH -> mill(cx, 7, 3, 0.05, false, 0, true);
            case SMOCK -> { int R = d >= 15 ? 5 : 4; mill(cx, R + 4, R, 0.3, true, k.roll(591) < 0.5 ? 1 : 3, false); }
            case STAGE -> { int R = d >= 17 ? 4 : 3; mill(cx, R + 6, R, 0.12, k.roll(592) < 0.5, 4, false); }
            case HOUSE -> {
                int R = 3, x = left ? w - 5 : 4;
                k.view(left ? 0 : 8, 3, w - 8, d - 3, Direction.NORTH, () -> { Cot c = new Cot(new Shell(k)); c.want = 1; c.any(); });
                homed = true;
                mill(x, 7, R, 0.1, false, 0, k.roll(592) < (l.t == Tradition.COAST || l.t == Tradition.DESERT ? 0.6 : 0.1));
            }
            case POST -> post(cx);
            default -> walls();
        }
    }

    /** The miller lives in the house beside the mill. */
    private boolean homed;

    /**
     * A mill whose body stands on the ground: outer radius {@code R} at the foot, narrowing by {@code lean} of it, round or
     * eight-sided, {@code foot} rows of masonry below boards (0: one material), a stage round it in row 4 where there is ground for
     * it; lattice sails or, on small white towers, cloth on four arms with thin spars between.
     */
    private void mill(int cx, int cz, int R, double lean, boolean eight, int foot, boolean cloth) {
        boolean stage = foot == 4;
        int side = Math.min(cx, w - 1 - cx), arm = Math.min(side, cloth ? 5 : stage ? 7 : R + 3), hub = cloth ? 2 + arm : stage ? 7 + arm : Math.max(8, 2 + arm + (R > 4 ? 2 : 1)), tall = hub + (cloth ? 1 : 2);
        double r0 = R + 0.4, r1 = Math.max(2.6, r0 * (1 - lean));
        boolean stone = !eight && (cloth || l.t != Tradition.BOREAL && k.roll(593) < 0.75);
        Paint base = l.single == Wall.MUD ? l.infill : l.stone, body = l.single == Wall.LIME || l.single == Wall.MUD || cloth && l.t == Tradition.COAST ? l.single == Wall.STONE ? l.stone : l.infill : stone ? l.stone : l.boards;
        if (cloth && !l.flat && l.single != Wall.MUD) { body = k.roll(593) < 0.7 ? Frame.plain(B("calcite")) : l.stone; foot = 1; }   // white towers
        boolean timber = body == l.boards;
        int[] floors = stage ? new int[]{3, 7, hub - 2} : tall < 9 ? new int[]{3} : hub < 13 ? new int[]{3, 7} : new int[]{3, 7, hub - 2};
        double top = r1;
        for (int y = -1; y <= tall; y++) {
            double r = y < 3 ? r0 : r0 + (r1 - r0) * (y - 2) / (tall - 2);
            for (int x = -R - 1; x <= R + 1; x++) for (int z = -R - 1; z <= R + 1; z++) {
                double q = eight ? Math.max(Math.max(Math.abs(x), Math.abs(z)), (Math.abs(x) + Math.abs(z)) / 1.42) : Math.sqrt(x * x + z * z);
                if (q > r) continue;
                boolean in = q <= r - 1.12, floor = is(floors, y);
                if (y == -1) k.set(cx + x, y, cz + z, l.floor.at(x, y, z));
                else if (in) k.set(cx + x, y, cz + z, floor ? l.board : Frame.AIR);
                else if (timber && floor && y >= foot) k.set(cx + x, y, cz + z, Frame.log(l.post, Math.abs(x) > Math.abs(z) ? Direction.Axis.Z : Direction.Axis.X));
                else k.set(cx + x, y, cz + z, (y < foot || timber && y < 1 ? base : body).at(cx + x, y, cz + z));
            }
            if (y == tall) top = r;
        }
        // the cap
        double cap = k.roll(594);
        Frame.Cover cover = l.flat || l.turf || l.t == Tradition.STEPPE ? new Frame.Cover(Frame.plain(B("spruce_slab")), Frame.plain(B("spruce_stairs")), Frame.plain(B("spruce_planks")), B("spruce_slab")) : l.tile;
        if (cap < 0.3 && !cloth) f.dome(cx, cz, top + 0.7, tall + 1, 1, cover);
        else f.cone(cx, cz, top + 1.05, tall + 1, cloth ? 1.2 : cap < 0.65 ? 2 : 1.4, cover);
        // door and windows
        int zf = cz - R;
        Face a = f.new Face(cx, zf, 1, Direction.NORTH);
        for (int s = -1; s <= 1; s++) k.set(cx + s, 2, zf, timber && foot < 3 ? Frame.log(l.post, Direction.Axis.X) : l.quoin.at(cx + s, 2, zf));
        for (int z = zf; z <= cz - 1; z++) for (int y = 0; y < 2; y++) if (!k.free(cx, y, z) && z > zf) k.set(cx, y, z, Frame.AIR);
        f.door(a, 0, 0, l.door, false);
        for (int j = 0; j <= floors.length; j++) {
            int y = j == 0 ? 1 : floors[j - 1] + 2;
            if (y >= tall) break;
            for (int s = -1; s <= 1; s += 2) {
                boolean set = false;
                for (int x = R + 1; x >= 2; x--) if (!k.free(cx + s * x, y, cz)) { if (set) k.set(cx + s * x, y, cz, Frame.AIR); else k.set(cx + s * x, y, cz, l.pane); set = true; }
            }
        }
        // the ladder through all floors
        int in0 = (int) Math.floor(top - 1.12), lz = cz + in0, last = floors[floors.length - 1];
        for (int y = 0; y <= last; y++) {
            if (!Kit.full(k.at(cx, y, lz + 1))) k.set(cx, y, lz + 1, l.board);
            k.set(cx, y, lz, facing(B("ladder"), Direction.NORTH));
        }
        // rooms
        int ir = (int) Math.floor(r0 - 1.12 - 0.2);
        Room r = in.room(new Box(cx - ir, cz - ir, cx + ir, cz + ir), 0, 3, new int[]{cx, cz - ir}, new int[]{cx, lz - 1}, new int[]{cx, lz});
        if (!homed) {
            r.beds(k.s.type().beds(k.s.variant()));
            if (l.winter < 10) new Cot(sh).fire(r, new Box(cx - ir, cz - ir, cx + ir, cz + ir), 0, 3, new int[]{cx, cz - ir}, false);
        }
        int[] at = r.wallSpot(Direction.EAST);
        if (at == null) at = r.wallSpot(Direction.WEST);
        if (at != null) r.job(at[0], at[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5), "farmer");
        r.anywhere(B("chest"));
        r.anywhere(Inside.barrel());
        r.lamp(cx - 1, cz);
        for (int j = 0; j < floors.length; j++) {
            int y = floors[j], up = j + 1 < floors.length ? floors[j + 1] : tall + 1;
            double q = r0 + (r1 - r0) * (y - 1) / (tall - 2);
            int n = (int) Math.floor(q - 1.12);
            Room u = in.room(new Box(cx - n, cz - n, cx + n, cz + n), y + 1, up, new int[]{cx, lz}, new int[]{cx, lz - 1});
            if (u.has(cx, lz + 1)) u.take(cx, lz + 1);
            if (j == 0 || floors.length > 2 && j == 1) {
                if (n > 1 && u.put(cx, cz - 1, B("smooth_stone"))) k.set(cx, y + 2, cz - 1, bottom(B("smooth_stone_slab")));
                u.anywhere(Inside.barrel());
                if (n > 1) u.anywhere(B("hay_block"));
            }
            u.lamp(cx + 1, cz);
        }
        if (stage) stage(cx, cz, R, r0 + (r1 - r0) * 2 / (tall - 2));
        int plane = cz - R - (stage ? 4 : 2);
        for (int z = plane; z < cz; z++) if (z < cz - 1 || k.free(cx, hub, z)) k.set(cx, hub, z, Frame.log(B("stripped_spruce_log"), Direction.Axis.Z));
        if (cloth) spars(cx, hub, plane, arm); else sails(cx, hub, plane, arm);
        k.doorAt(cx, zf - 1, BuildingCatalogue.DOOR_FRONT);
    }

    private static boolean is(int[] ys, int y) {
        for (int q : ys) if (q == y) return true;
        return false;
    }

    /** A walk of boards round the mill above its foot, with a rail, braces below and a door. */
    private void stage(int cx, int cz, int R, double r) {
        int y = 3, n = R + 3;
        for (int x = -n; x <= n; x++) for (int z = -n; z <= n; z++) {
            double q = Math.sqrt(x * x + z * z);
            if (q > R + 2.5 || !k.free(cx + x, y, cz + z)) continue;
            k.set(cx + x, y, cz + z, l.board);
            boolean rim = false;
            for (Direction s : Frame.SIDES) { int i = x + s.getStepX(), j = z + s.getStepZ(); rim |= Math.sqrt(i * i + j * j) > R + 2.5; }
            if (rim) k.put(cx + x, y + 1, cz + z, l.fence);
        }
        for (Direction s : Frame.SIDES) for (int o = -2; o <= 2; o += 4) {   // braces
            int px = s.getStepX() != 0 ? s.getStepX() * (R + 1) : o, pz = s.getStepZ() != 0 ? s.getStepZ() * (R + 1) : o;
            for (int e = R + 1; e > 1 && k.free(cx + px, y - 1, cz + pz) && k.free(cx + px - s.getStepX(), y - 1, cz + pz - s.getStepZ()); e--) { px -= s.getStepX(); pz -= s.getStepZ(); }
            k.put(cx + px, y - 1, cz + pz, stair(l.boardStair, s.getOpposite(), true));
        }
        for (Direction s : new Direction[]{Direction.EAST, Direction.WEST}) {
            boolean set = false;
            for (int e = R + 1; e > 1; e--) {
                int x = cx + s.getStepX() * e;
                if (k.free(x, y + 1, cz) && k.free(x, y + 2, cz)) continue;
                if (!set) f.door(f.new Face(x, cz, 1, s), 0, y + 1, l.door, false); else for (int j = 1; j < 3; j++) k.set(x, y + j, cz, Frame.AIR);
                set = true;
            }
        }
    }

    /** Four arms with a lattice, upright or stopped slantwise; cloth spread over them, or none. */
    private void sails(int cx, int hub, int plane, int arm) {
        double q = k.roll(595), c = k.roll(596);
        boolean slant = q < 0.35;
        int wide = arm >= 7 ? 2 : 1, spread = c < 0.35 ? 2 : c < 0.6 ? 1 : 0;   // all cloth, half furled, bare
        BlockState slat = B((l.t == Tradition.TROPICS ? "bamboo" : "oak") + "_trapdoor"), sail = canvas(), spar = B("spruce_fence");
        k.set(cx, hub, plane - 1, Frame.log(B("spruce_log"), Direction.Axis.Z));
        int n = slant ? (int) Math.round(arm * 0.78) : arm;
        for (int s = 0; s < 4; s++) {
            int ax = s == 0 ? 1 : s == 2 ? -1 : 0, ay = s == 1 ? 1 : s == 3 ? -1 : 0, px = -ay, py = ax;
            if (slant) { ax = s == 0 || s == 3 ? 1 : -1; ay = s < 2 ? 1 : -1; }
            for (int i = 1; i <= n; i++) {
                int x = cx + ax * i, y = hub + ay * i;
                if (slant) {   // each step of the arm: a beam cell and the lattice beside it
                    BlockState beam = Kit.shutter(B("spruce_trapdoor"), Direction.NORTH);
                    k.set(x, y, plane, i == 1 ? B("stripped_spruce_wood") : beam);
                    k.set(x - (s % 2 == 0 ? ax : 0), y - (s % 2 == 0 ? 0 : ay), plane, i == 1 ? spar : beam);
                    if (i > 1) for (int e = 1; e <= wide + 1; e++) cell(x - (s % 2 == 0 ? e * ax : 0), y - (s % 2 == 0 ? 0 : e * ay), plane - 1, slat, sail, spread == 2 || spread == 1 && e == 1);
                    continue;
                }
                k.set(x, y, plane, spar);
                if (i < 2) continue;
                for (int e = 0; e <= wide; e++) cell(x + px * e, y + py * e, plane - 1, slat, sail, e > 0 && i > 2 && (spread == 2 || spread == 1 && e == 1 && i < arm - 1));
            }
        }
    }

    /** Sailcloth, thin as it is: light panels, brown ones where sails are tanned. */
    private BlockState canvas() {
        boolean tanned = k.roll(597) < (l.t == Tradition.STEPPE || l.t == Tradition.NORTH_COAST ? 0.6 : 0.1);
        return B(tanned ? "spruce_trapdoor" : "pale_oak_trapdoor");
    }

    private void cell(int x, int y, int z, BlockState slat, BlockState sail, boolean cloth) {
        if (k.free(x, y, z)) k.set(x, y, z, Kit.shutter(cloth ? sail : slat, Direction.NORTH));
    }

    /** Four long arms with a three-cornered sail of cloth on each, whole or half rolled up, or bare; four thin spars between them. */
    private void spars(int cx, int hub, int plane, int arm) {
        double set = k.roll(595);
        BlockState sail = Kit.shutter(canvas(), Direction.NORTH), spar = B("spruce_fence");
        k.set(cx, hub, plane - 1, Frame.log(B("spruce_log"), Direction.Axis.Z));
        for (int t = 0; t < 4; t++) {
            for (int i = 1; i <= arm; i++) turned(cx, hub, plane, t, 0, i, spar);
            for (int i = 1; i < arm - 1; i++) { turned(cx, hub, plane, t, -i, i, spar); if (i > 1) turned(cx, hub, plane, t, -i, i - 1, spar); }
            if (set < 0.15) continue;
            for (int i = 2; i <= arm; i++) for (int e = 1; e <= (set < 0.4 || i < arm - 1 ? 1 : 2); e++) turned(cx, hub, plane, t, e, i, sail);
        }
    }

    private void turned(int cx, int hub, int plane, int quarters, int x, int y, BlockState s) {
        for (int i = 0; i < quarters; i++) { int o = x; x = y; y = -o; }
        k.set(cx + x, hub + y, plane, s);
    }

    /** A boarded box on a post that is turned into the wind as a whole; steps at its back. */
    private void post(int cx) {
        boolean big = w >= 13 && d >= 13, base = k.roll(591) < 0.4 && big;
        int half = big && w >= 15 ? 3 : 2, floor = big ? 4 : 3, z0 = 3, deep = Math.min(half * 2 + (k.roll(592) < 0.5 ? 1 : 2), d - 1 - floor - z0 - 1), z1 = z0 + deep, high = floor + 1 + (big ? 5 : 4), m = (z0 + z1) / 2;
        Box b = new Box(cx - half, z0, cx + half, z1);
        // the ground below: a trestle on stones, or a round house of stone
        for (int x = b.x0() - 1; x <= b.x1() + 1; x++) for (int z = z0 - 1; z <= z1 + 1; z++) k.set(x, -1, z, k.h(x, 5, z) < 0.5 ? B("coarse_dirt") : B(l.p.arid() ? "coarse_dirt" : "grass_block"));
        if (base) {
            double r = half + 0.9;
            for (int x = -half - 1; x <= half + 1; x++) for (int z = -half - 1; z <= half + 1; z++) {
                double q = Math.sqrt(x * x + z * z);
                if (q > r) continue;
                k.set(cx + x, -1, m + z, l.p.rubble());
                for (int y = 0; y < floor; y++) k.set(cx + x, y, m + z, q > r - 1.1 ? l.stone.at(cx + x, y, m + z) : y == floor - 1 ? l.board : Frame.AIR);
            }
            for (int z = m - half; z < m; z++) for (int y = 0; y < 2; y++) if (Kit.full(k.at(cx, y, z))) { if (k.free(cx, y, z - 1) && z == m - half) continue; k.set(cx, y, z, Frame.AIR); }
            f.door(f.new Face(cx, m - half, 1, Direction.NORTH), 0, 0, l.door, false);
            Room r2 = in.room(new Box(cx - half + 1, m - half + 1, cx + half - 1, m + half - 1), 0, floor - 1, new int[]{cx, m - half + 1});
            r2.take(cx, m);
            r2.anywhere(Inside.barrel());
            r2.anywhere(B("hay_block"));
            r2.lamp(cx + 1, m);
        } else for (Direction s : Frame.SIDES) {
            int x = cx + 2 * s.getStepX(), z = m + 2 * s.getStepZ();
            k.set(x, 0, z, l.p.dressed());
            k.set(x, 1, z, stair(B("spruce_stairs"), s.getOpposite(), false));
            k.set(x - s.getStepX(), 0, z - s.getStepZ(), Frame.log(B("stripped_spruce_log"), s.getAxis()));
            k.set(x - s.getStepX(), 2, z - s.getStepZ(), stair(B("spruce_stairs"), s.getOpposite(), false));
            k.set(x - s.getStepX(), 1, z - s.getStepZ(), B("spruce_planks"));
        }
        for (int y = 0; y < floor; y++) k.set(cx, y, m, Frame.log(B("stripped_spruce_log"), Direction.Axis.Y));
        // the box
        Wall wall = l.boards != null ? Wall.BOARDS : l.single;
        f.floor(b, floor, l.floorUp);
        for (Direction s : Frame.SIDES) { Face a = f.face(b, s); for (int i = 0; i < a.n; i++) a.set(i, floor, 0, Frame.log(l.post, Direction.Axis.X)); }
        f.hollow(b, floor + 1, high);
        for (Direction s : Frame.SIDES) {
            Face a = f.face(b, s);
            sh.side(a, floor + 1, high - 1, wall, new boolean[a.n], Farm.filled(a.n), false);
            sh.plate(a, high, wall);
        }
        int ends = k.roll(594) < 0.7 ? Shell.GABLE : Shell.HALF;
        Shell.Part roof = new Shell.Part(b, false, ends, 1, 1);
        if (l.flat) f.roofs(new Frame.Cover(Frame.plain(B("spruce_slab")), Frame.plain(B("spruce_stairs")), Frame.plain(B("spruce_planks")), B("spruce_slab")), new Frame.Roof(b.x0() - 1, b.z0() - 1, b.x1() + 1, b.z1() + 1, high + 1, 2, 0, Direction.EAST, Direction.WEST));
        else sh.cover(high + 1, false, roof);
        for (Direction s : new Direction[]{Direction.NORTH, Direction.SOUTH}) f.upToRoof(f.face(b, s), high + 1, l.boards != null ? l.boards : l.infill, l.boardSlab);
        sh.ceiling(b, high);
        for (Direction s : new Direction[]{Direction.EAST, Direction.WEST}) { Face a = f.face(b, s); int i = a.n / 2; if (Kit.full(a.at(i, floor + 2, 0))) a.set(i, floor + 2, 0, l.pane); }
        // steps and door at the back
        Face back = f.face(b, Direction.SOUTH);
        f.door(back, back.n / 2, floor + 1, l.door, false);
        for (int s = -1; s <= 1; s += 2) k.put(cx + s, floor, z1 + 1, l.boardSlab.trySetValue(BlockStateProperties.SLAB_TYPE, net.minecraft.world.level.block.state.properties.SlabType.TOP));
        for (int j = 0; j <= floor; j++) { int z = z1 + 1 + j, y = floor - j; if (z < d) { k.set(cx, y, z, stair(l.boardStair, Direction.NORTH, false)); if (y > 1) k.put(cx + 1, y, z, l.fence); if (y > 0) k.put(cx, y - 1, z, stair(l.boardStair, Direction.SOUTH, true)); } }
        k.set(cx + 1, floor + 1, z1 + 1, l.fence);
        k.set(cx - 1, floor + 1, z1 + 1, l.fence);
        // inside
        Room r = in.room(b.grow(-1), floor + 1, high, new int[]{cx, z1 - 1});
        r.beds(k.s.type().beds(k.s.variant()));
        if (l.winter < 10) new Cot(sh).fire(r, b.grow(-1), floor + 1, high, new int[]{cx, z1 - 1}, false);
        int[] at = r.wallSpot(Direction.EAST);
        if (at == null) at = r.wallSpot(Direction.WEST);
        if (at == null) at = r.wallSpot(Direction.NORTH);
        if (at != null) r.job(at[0], at[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5), "farmer");
        if (r.put(cx, z0 + 1, B("smooth_stone"))) k.set(cx, floor + 2, z0 + 1, bottom(B("smooth_stone_slab")));
        r.anywhere(Inside.barrel());
        in.lamps(r);
        int hub = high - 1, arm = Math.min(w / 2, hub - 1);
        for (int z = z0 - 2; z <= z0; z++) k.set(cx, hub, z, Frame.log(B("stripped_spruce_log"), Direction.Axis.Z));
        sails(cx, hub, z0 - 2, Math.min(arm, big ? 7 : 5));
        k.doorAt(Math.min(w - 1, cx + 2), Math.min(d - 1, z1 + 2 + floor), BuildingCatalogue.DOOR_FRONT);
    }

    /** A long flat-roofed mill; on its roof walls stand across the wind, and between them upright shafts with sails of boards or reed. */
    private void walls() {
        int deep = Math.min(7, d - 5), z0 = d - 2 - deep, high = 4, n = (w - 3) / 4, x1 = 1 + 4 * n, tall = 4 + (k.roll(591) < 0.5 ? 1 : 0);
        Box b = new Box(1, z0, x1, d - 2);
        Wall wall = l.single == Wall.LATTICE || l.single == Wall.BOARDS || l.single == Wall.LOGS ? Wall.STONE : l.single;
        Paint m = wall == Wall.STONE ? l.stone : l.infill;
        Cot c = new Cot(new Shell(k));
        c.hollow(b, high);
        c.walls(b, List.of(b), high, wall, true);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.set(x, high, z, m.at(x, high, z));
        for (int j = 0; j <= n; j++) for (int z = z0; z <= d - 2; z++) for (int y = 1; y <= tall; y++) {
            boolean back = z > z0 + 1 && z < d - 3;
            if (j == 0 || j == n || back || y < tall) k.set(1 + 4 * j, high + y, z, m.at(1 + 4 * j, high + y, z));
        }
        for (int x = 1; x <= x1; x++) for (int z : new int[]{z0 + 1, d - 3}) if ((x - 1) % 4 != 0) k.set(x, high + tall + 1, z, z == z0 + 1 ? Frame.log(l.post, Direction.Axis.X) : Frame.log(l.post, Direction.Axis.X));
        for (int j = 0; j <= n; j++) for (int z = z0; z <= d - 2; z++) k.put(1 + 4 * j, high + tall + 1, z, k.h(j, 6, z) < 0.75 ? bottom(l.infillSlab) : Frame.AIR);
        int cz = (z0 + d - 2) / 2;
        BlockState blade = B(k.roll(592) < 0.5 ? "spruce_planks" : "stripped_bamboo_block");
        for (int j = 0; j < n; j++) {
            int cx = 3 + 4 * j, turn = (int) (2 * k.h(j, 8, 3));
            for (int y = 1; y <= tall; y++) {
                k.set(cx, high + y, cz, Frame.log(B("stripped_spruce_log"), Direction.Axis.Y));
                if (y == 1) continue;
                for (Direction s : Frame.SIDES) {
                    if (turn == 1 && s.getAxis() == Direction.Axis.X && y == tall) continue;
                    k.set(cx + s.getStepX(), high + y, cz + s.getStepZ(), s.getAxis() == Direction.Axis.X ? B("spruce_fence") : blade);
                }
            }
            k.set(cx, high + tall + 1, cz, Frame.log(l.post, Direction.Axis.Z));
            for (int z = z0 + 2; z < d - 3; z++) k.put(cx, high + tall + 1, z, Frame.log(l.post, Direction.Axis.Z));
        }
        Face a = f.face(b, Direction.NORTH);
        int i = c.spot(a.n);
        int[] at = c.door(a, i);
        c.doorX = a.px(i, 0);
        k.doorAt(a.px(i, 0), z0 - 1, BuildingCatalogue.DOOR_FRONT);
        c.want = k.s.type().beds(k.s.variant());
        c.dwell(b.grow(-1), 0, high, at);
        c.outside(b, false);
        if (Mud.built(l)) new Mud(sh).paint(b);
        k.stage(6);
        for (int z = z0 - 1; z >= 0; z--) k.set(a.px(i, 0), -1, z, l.p.rubble());
        for (int q = 0; q < 2; q++) { int x = i > a.n / 2 ? 2 + q : x1 - 1 - q; if (!k.nearDoor(x, z0 - 1)) k.put(x, 0, z0 - 1, q == 0 ? Inside.barrel() : B("hay_block")); }
    }
}
