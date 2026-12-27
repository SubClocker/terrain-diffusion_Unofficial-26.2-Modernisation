package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import com.github.xandergos.terraindiffusionmc.village.building.Mass.Wing;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * The rooms of a garrison, one range each: quarters for the men, a stable, an armoury, a guardroom. A range fills the plot, or the part
 * of a plot ({@link Kit#view}), that it is drawn on; its front is row 0 and looks into the yard, so it stands as well in the ward of a
 * castle as at a street. Sides that lean on a wall of something else get no windows and no eaves, and a range with its back to a
 * curtain wall has a roof of one slope that falls to the yard.
 * <p>
 * Least size, eaves included: quarters 9 by 7 for two beds and 4 more cells of width for every further two (half of that with two
 * floors, which need 8 rows), stable 8 by 7 and three more for every further stall, armoury 7 by 6, guardroom 6 by 6.
 */
final class Quarters {
    enum Use { BARRACKS, STABLE, ARMOURY, GUARDROOM }

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Mass m;
    private final Inside in;
    private final Garrison g;
    private final boolean back, west, east;
    private final Box b;
    private final boolean left;

    private Quarters(Garrison g, boolean back, boolean west, boolean east) {
        this.g = g;
        this.k = g.k;
        this.sh = g.sh;
        this.f = g.f;
        this.l = g.l;
        this.m = new Mass(sh);
        this.in = m.in;
        this.back = back;
        this.west = west;
        this.east = east;
        this.b = new Box(west ? 0 : 1, 1, k.w - 1 - (east ? 0 : 1), k.d - 1 - (back ? 0 : 1));
        this.left = k.rollHere(451) < 0.5;
    }

    /** A range on a plot of its own. */
    static void draw(BuildingSite s, BuildingCanvas c) {
        Garrison g = new Garrison(new Kit(s, c));
        Use use = switch (s.type()) { case ARMOURY -> Use.ARMOURY; case GUARDROOM -> Use.GUARDROOM; case STABLE -> Use.STABLE; default -> Use.BARRACKS; };
        range(g.k, use, s.type().beds(s.variant()), s.floors(), s.joinBack(), s.joinLeft(), s.joinRight());
        g.k.flush();
    }

    /**
     * Draws a range on the present view of a larger design.
     *
     * @param beds   men who sleep here
     * @param floors one or two, 0 as the dice have it (only quarters have a second floor)
     * @param back   whether its back leans on a wall; likewise its left ({@code west}, x = 0) and right side
     */
    static void range(Kit k, Use use, int beds, int floors, boolean back, boolean west, boolean east) {
        Quarters q = new Quarters(new Garrison(k), back, west, east);
        q.sh.rhythm = (int) (4 * k.roll(452));
        k.stage(2);
        switch (use) {
            case BARRACKS -> q.barracks(beds, floors);
            case STABLE -> q.stable();
            case ARMOURY -> q.armoury();
            default -> q.guardroom(beds);
        }
    }

    // ================================================================================================= the shell

    private Wall wall(double stone) {
        if (g.earth || l.single == Wall.TURF) return l.single;
        if (k.roll(540) < stone || l.t == Tradition.NORTH_COAST) return Wall.STONE;
        return l.single == Wall.LATTICE ? Wall.BOARDS : l.single == Wall.STONE ? l.above == Wall.PLASTER || l.above == Wall.LOGS ? l.above : Wall.STONE : l.single;
    }

    private Wing shell(int high, Wall wall, boolean open) {
        Wing r = m.add(b, high, wall);
        m.pillars = !Mass.timber(wall) && k.roll(541) < 0.6;
        if (back && !l.flat && b.d() <= 7) r.pent(Direction.NORTH); else r.roof(b, b.w() >= b.d() || back, sh.ends());
        if (back) r.blank.add(Direction.SOUTH);
        if (west) r.blank.add(Direction.WEST);
        if (east) r.blank.add(Direction.EAST);
        if (open) r.open(Direction.NORTH);
        m.build();
        return r;
    }

    private int[] door(Wing r, int i) {
        Face a = r.face(Direction.NORTH);
        m.door(r, Direction.NORTH, i);
        k.doorAt(a.px(i, 0), 0, BuildingCatalogue.DOOR_FRONT);
        return new int[]{a.px(i, -1), a.pz(i, -1)};
    }

    private void lamp(Face a, int i) { if (i > 0 && i < a.n - 1 && Kit.full(a.at(i, 2, 0))) a.put(i, 2, 1, facing(B("wall_torch"), Direction.NORTH)); }

    private void banner(Face a, int i, int y) {
        for (int j = y; j > y - 2; j--) if (a.plot(i, 1) && a.free(i, j, 1) && a.free(i, j - 1, 1) && Kit.full(a.at(i, j, 0))) { a.put(i, j, 1, g.banner(Direction.NORTH)); return; }
    }

    /** Spears and halberds upright in a rack along a wall. */
    private void rack(Room r, Direction q, int n) {
        for (int i = 0; i < n; i++) {
            int[] c = r.wallSpot(q);
            if (c == null || !r.put(c[0], c[1], Kit.top(l.boardSlab))) return;
            r.on(c[0], c[1], B("lightning_rod").trySetValue(BlockStateProperties.FACING, Direction.UP));
        }
    }

    // ================================================================================================= the ranges

    /** Beds along the walls, a hearth, a long table; the men sleep upstairs where there is a second floor. */
    private void barracks(int beds, int floors) {
        boolean two = b.d() >= 7 && b.w() >= 8 && (floors == 0 ? k.rollHere(542) < 0.35 : floors > 1) && !(back && !l.flat && b.d() <= 7);
        Wall wall = wall(0.55);
        int high = two ? 8 : 4;
        Wing r = shell(high, wall, false);
        if (l.winter < 3 && !l.flat) sh.ceiling(b, high);   // under an open roof the warmth is gone
        Face a = r.face(Direction.NORTH);
        int di = two || b.w() < 10 ? left ? a.n - 3 : 2 : a.n / 2;
        int[] at = door(r, di);
        if (two) {
            for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) k.set(x, 3, z, (x - b.x0()) % 3 == 2 ? Frame.log(l.post, Direction.Axis.Z) : l.board);
            for (Direction q : Frame.SIDES) if (!r.blank.contains(q)) {
                Face s = r.face(q);
                if (Mass.timber(wall)) for (int i = 0; i < s.n; i++) s.set(i, 3, 0, Frame.log(l.post, Direction.Axis.X));
                for (int i = 2; i < s.n - 1; i += 3) if (Kit.full(s.at(i, 5, 0)) || s.at(i, 5, 0).is(l.post.getBlock())) m.pane(wall, s, i, 5, 1);
            }
            int dir = left ? 1 : -1, sx = left ? b.x0() + 1 : b.x1() - 1, z = b.z1() - 1;
            f.flight(sx, 0, z, left ? Direction.EAST : Direction.WEST, 4, l.boardStair, null);
            for (int j = 0; j < 4; j++) k.set(sx + dir * j, 4, z - 1, l.fence);
            Room g0 = in.room(b.grow(-1), 0, 3, at, new int[]{sx, z - 1}, new int[]{sx + dir, z - 1}), u = in.room(b.grow(-1), 4, high, new int[]{sx + 4 * dir, z}, new int[]{sx + 5 * dir, z}, new int[]{sx + 4 * dir, z - 1});
            for (int j = 0; j < 4; j++) { g0.take(sx + dir * j, z); u.take(sx + dir * j, z); u.take(sx + dir * j, z - 1); }
            int[] from = at;
            for (int n = l.winter < 3 && b.w() * b.d() > 150 ? 2 : 1; n > 0 && from != null; n--) {   // a great range has a flue at either end
                int[] fire = new Cot(sh).fire(u, b.grow(-1), 4, high, from);
                if (fire != null && g0.fits(fire[0], fire[1])) in.hearth(g0, fire[0], fire[1], Direction.values()[fire[2]], 4, false);   // one flue for both rooms
                from = fire;
            }
            u.beds(beds);
            u.anywhere(B("chest"));
            u.anywhere(B("chest"));
            m.lights(r, u);
            mess(g0, at, 3, r);
            return;
        }
        Room o = in.room(b.grow(-1), 0, high, at);
        int[] fire = new Cot(sh).fire(o, b.grow(-1), 0, high, at);
        if (fire != null && l.winter < 3 && b.w() * b.d() > 150) new Cot(sh).fire(o, b.grow(-1), 0, high, new int[]{fire[0], b.z1() - 1});   // a great hall has one at either end
        o.beds(beds);
        in.table(o);
        o.anywhere(B("chest"));
        rack(o, left ? Direction.EAST : Direction.WEST, 1);
        o.anywhere(Inside.barrel());
        m.lights(r, o);
        lamp(a, di + 1);
        if (Mud.built(l)) new Mud(sh).paint(b);
    }

    private void mess(Room o, int[] at, int c, Wing r) {
        o.job(in.room(b.grow(-1), 0, c).x0, b.z0() + 1, facing(B("smoker"), Direction.EAST), "butcher");
        for (int i = 0; i < Math.max(1, o.nx / 4); i++) in.table(o);
        rack(o, left ? Direction.EAST : Direction.WEST, 2);
        o.anywhere(Inside.barrel());
        in.lamps(o);
    }

    /** Stalls along the back behind an open front, or behind doors where winters are long. */
    private void stable() {
        boolean open = l.winter > -3 && k.rollHere(543) < 0.75;
        Wall wall = wall(0.4);
        Wing r = shell(b.d() > 7 ? 5 : 4, wall, open);
        Face a = r.face(Direction.NORTH), s = r.face(Direction.SOUTH);
        if (!open) m.wide(a, wall, a.n / 2 - 1, a.n / 2, 3, true);
        k.doorAt(a.px(a.n / 2, 0), 0, BuildingCatalogue.DOOR_YARD);
        Room o = m.floor(r);
        int deep = Math.max(2, Math.min(3, b.d() - 4)), beasts = 0;
        BlockState hay = B("hay_block");
        java.util.List<Runnable> set = new java.util.ArrayList<>();
        for (int i = 1; i < s.n - 1; i++) for (int j = 1; j <= deep; j++) {
            int x = s.px(i, -j), z = s.pz(i, -j);
            if (!o.has(x, z)) continue;
            o.take(x, z);
            k.set(x, -1, z, k.h(x, 1, z) < 0.6 ? B("coarse_dirt") : l.p.rubble());
            if ((i - 1) % 3 == 2) { k.set(x, 0, z, j == deep ? l.post : l.board); k.set(x, 1, z, j == deep ? l.post : l.fence); }
            else if (j == deep) k.set(x, 0, z, facing(l.gate, Direction.NORTH));
            else if (j == 1 && (i - 1) % 3 == 0) k.set(x, 0, z, hay);
            else if (j == 1 && i < s.n - 2 && beasts < 2) { beasts++; int c = i; set.add(() -> k.stall(s, c, c - 1, deep, "horse")); }
        }
        set.forEach(Runnable::run);
        for (int x = a.px(a.n / 2 - 1, -1); x <= a.px(a.n / 2, -1); x++) o.keep(x, b.z0() + 1);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) { int[] c = o.wallSpot(q); if (c != null && o.put(c[0], c[1], q == Direction.EAST ? Mass.water(3) : Inside.barrel())) o.keep(c[0] + (q == Direction.EAST ? -1 : 1), c[1]); }
        m.lights(r, o);
    }

    /** Thick door, barred slits, racks, shields on the wall, the bench where edges are ground. */
    private void armoury() {
        Wing r = shell(4, g.earth || l.single == Wall.TURF ? l.single : Wall.STONE, false);
        for (Direction q : Frame.SIDES) { Face s = r.face(q); for (int i = 1; i < s.n - 1; i++) for (int y = 0; y < 4; y++) if (Cot.glazed(s.at(i, y, 0))) s.set(i, y, 0, y == 1 && r.high > 3 ? s.at(i, 2, 0).isAir() || Cot.glazed(s.at(i, 2, 0)) ? g.stone().at(s.px(i, 0), y, s.pz(i, 0)) : l.bars : l.bars); }
        Face a = r.face(Direction.NORTH);
        int di = k.rollHere(544) < 0.5 ? a.n / 2 : left ? 2 : a.n - 3;
        int[] at = door(r, di);
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 3; y++) if (Kit.full(a.at(di + s, y, 0))) a.paint(di + s, y, g.corner());
        Room o = in.room(b.grow(-1), 0, 4, at);
        for (Direction q : new Direction[]{Direction.SOUTH, Direction.EAST, Direction.WEST}) { int[] c = o.wallSpot(q); if (c != null && o.job(c[0], c[1], facing(B("grindstone"), q.getOpposite()), "weaponsmith")) break; }
        int[] c = o.wallSpot(Direction.SOUTH);
        if (c == null) c = o.wallSpot(Direction.EAST);
        if (c != null && o.put(c[0], c[1], B("chest"))) k.mark(BuildingCatalogue.PLACE_ARMS, c[0], 0, c[1]);
        rack(o, left ? Direction.EAST : Direction.WEST, b.d() > 6 ? 3 : 2);
        o.anywhere(B("smithing_table"));
        rack(o, left ? Direction.WEST : Direction.EAST, 1);
        o.anywhere(Inside.barrel());
        o.anywhere(B("chest"));
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) {   // shields
            Face s = f.face(b.grow(-1), q);
            for (int i = 1; i < s.n - 1; i += 2) if (Kit.full(s.at(i, 3, 1)) && s.free(i, 3, 0) && s.free(i, 2, 0) && k.h(i, 81, q.ordinal()) < 0.6) s.set(i, 3, 0, facing(B(g.colour + "_wall_banner"), q.getOpposite()));
        }
        m.lights(r, o);
        lamp(a, di + (di > a.n / 2 ? -1 : 1));
        if (Mud.built(l)) new Mud(sh).paint(b);
    }

    /** A small warm room by a gate: hearth, table, a bench under the window, the horn and the keys. */
    private void guardroom(int beds) {
        Wall wall = wall(0.75);
        Wing r = shell(k.rollHere(545) < 0.5 ? 3 : 4, wall, false);
        Face a = r.face(Direction.NORTH);
        int di = b.w() < 6 ? a.n / 2 : left ? 2 : a.n - 3;
        int[] at = door(r, di);
        Room o = in.room(b.grow(-1), 0, r.high, at);
        new Cot(sh).fire(o, b.grow(-1), 0, r.high, at);
        o.beds(beds);
        if (o.against(Direction.NORTH, stair(l.boardStair, Direction.NORTH, false))) in.table(o); else in.table(o);
        int[] c = o.wallSpot(left ? Direction.EAST : Direction.WEST);
        if (c != null && o.put(c[0], c[1], B("chest"))) k.mark(BuildingCatalogue.PLACE_ARMS, c[0], 0, c[1]);
        rack(o, left ? Direction.EAST : Direction.WEST, 1);
        m.lights(r, o);
        k.mark(BuildingCatalogue.PLACE_GUARD, at[0], 0, at[1]);
        if (di + 1 < a.n - 1 || di > 1) k.mark(BuildingCatalogue.PLACE_GUARD, a.px(di > a.n / 2 ? di - 1 : di + 1, 1), 0, a.pz(di, 1));
        lamp(a, di + (di > a.n / 2 ? -1 : 1));
        banner(a, di + (di > a.n / 2 ? -2 : 2), r.high - 1);
        if (Mud.built(l)) new Mud(sh).paint(b);
    }
}
