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
 * Watchtowers and gates in more than one form: square towers of different heights and heads, round ones, look-outs of timber on four
 * legs, low wide ones with a platform and a fire basket; gates with a room over the street, between two towers, under one high tower,
 * of timber, or a plain arch with a walk. The forms are a choice of the mod.
 */
final class Guard {
    private enum Tower { HEAD, BATTLED, ROUND, LEGS, LOW }

    private enum Gate { OLD, TOWERS, HIGH, TIMBER, ARCH }

    private final Garrison g;
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final int w, d;

    private Guard(Garrison g) {
        this.g = g;
        this.k = g.k;
        this.sh = g.sh;
        this.f = g.f;
        this.l = g.l;
        this.in = g.in;
        this.w = k.w;
        this.d = k.d;
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        if (s.type() == BuildingType.BARRACKS && (s.width() < 18 || s.joinBack())) { Quarters.draw(s, c); return; }   // a range without a yard
        Guard o = new Guard(new Garrison(new Kit(s, c)));
        boolean own = switch (s.type()) { case GATEHOUSE -> o.gate(); case WATCHTOWER -> o.tower(); case BARRACKS -> o.barracks(); default -> o.camp(); };
        if (!own) { Garrison.draw(s, c); return; }
        o.k.flush();
    }

    private Paint wall() { return g.stone(); }

    private void floor(Box b, int y) { for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.set(x, y, z, l.board); }

    // ================================================================================================= watchtowers

    private double liking(Tower t) {
        boolean wood = l.t == Tradition.BOREAL || l.t == Tradition.TROPICS || l.t == Tradition.STEPPE || l.t == Tradition.WET_HILLS;
        return switch (t) {
            case HEAD -> 1.2;
            case BATTLED -> l.flat ? 1.8 : l.t == Tradition.TROPICS ? 0.2 : 0.9;
            case ROUND -> l.t == Tradition.BOREAL || l.t == Tradition.TROPICS ? 0.3 : 1.1;
            case LEGS -> wood ? 2 : l.flat ? 0.2 : 0.5;
            case LOW -> w >= 9 ? l.t == Tradition.NORTH_COAST || l.t == Tradition.DESERT || l.t == Tradition.HIGHLAND ? 1.4 : 0.8 : 0;
        };
    }

    private boolean tower() {
        double sum = 0;
        for (Tower t : Tower.values()) sum += liking(t);
        double r = k.roll(520) * sum;
        Tower form = Tower.HEAD;
        for (Tower t : Tower.values()) if ((r -= liking(t)) < 0) { form = t; break; }
        if (form == Tower.HEAD && w < 8 && k.roll(521) < 0.4) return false;   // the first design
        switch (form) {
            case HEAD -> square(true);
            case BATTLED -> square(false);
            case ROUND -> round();
            case LEGS -> legs();
            default -> low();
        }
        return true;
    }

    /** Beds, the arms, lamps and a guard's place, floor by floor; {@code ladder}: its column. */
    private void rooms(Box in0, int[] floors, int top, int lx, int lz, int sx, int sz, int doorX) {
        for (int j = 0; j < floors.length; j++) {
            int y = floors[j], up = j + 1 < floors.length ? floors[j + 1] - 1 : top - 1;
            Room r = in.room(in0, y, up, j == 0 ? new int[]{doorX, in0.z0()} : new int[]{lx, lz}, new int[]{lx, lz}, new int[]{sx, sz});
            r.take(lx, lz);
            if (j == 0) {
                r.beds(k.s.type().beds(k.s.variant()));
                if (l.winter < 10) new Cot(sh).fire(r, in0, y, up, new int[]{doorX, in0.z0()}, false);
            }
            if (j == Math.min(1, floors.length - 1)) {
                int[] c = r.wallSpot(Direction.WEST);
                if (c == null) c = r.wallSpot(Direction.NORTH);
                if (c != null && r.put(c[0], c[1], B("chest"))) k.mark(BuildingCatalogue.PLACE_ARMS, c[0], y, c[1]);
                r.anywhere(Inside.barrel());
            }
            boolean lit = false;
            for (int x = in0.x0(); x <= in0.x1() && !lit; x++) for (int z = in0.z0(); z <= in0.z1() && !lit; z++) if ((x != lx || z != lz) && k.free(x, up - 1, z) && Kit.full(k.at(x, up, z)) && k.free(x, y + 1, z)) { k.set(x, up - 1, z, hanging(B("lantern"))); lit = true; }
            if (!lit) in.lamps(r);
        }
    }

    /** A ladder on the wall to the east of a cell, from the floor up to row {@code y1}, with no window behind a rung. */
    private void ladder(int x, int z, int y1) {
        for (int y = 0; y < y1; y++) {
            if (!Kit.full(k.at(x + 1, y, z))) k.set(x + 1, y, z, wall().at(x + 1, y, z));
            k.set(x, y, z, facing(B("ladder"), Direction.WEST));
        }
    }

    private void guards(int gx, int gy, int gz, int dx) {
        k.mark(BuildingCatalogue.PLACE_GUARD, gx, gy, gz);
        k.mark(BuildingCatalogue.PLACE_GUARD, dx + 1, 0, 0);
    }

    /** Square, two or three floors, narrowing in one course; a gallery under a roof, or battlements with a sentry's hood. */
    private void square(boolean head) {
        int m = 1, floors = 2 + (k.roll(522) < (w > 7 ? 0.6 : 0.4) ? 1 : 0), step = 4 + (k.roll(523) < 0.3 && floors == 2 ? 1 : 0), top = floors * step + 1;
        Box b = new Box(m, m, w - 1 - m, d - 1 - m);
        double mat = k.roll(524);
        Paint up = !g.earth && mat < 0.3 && l.boards != null ? l.boards : wall(), corner = up == wall() ? g.corner() : Frame.plain(l.post);
        f.floor(b, -1, l.floor);
        f.hollow(b, 0, top);
        for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) for (int y = -1; y < top; y++) a.paint(i, y, y < step ? i == 0 || i == a.n - 1 ? g.corner() : wall() : i == 0 || i == a.n - 1 ? corner : up); }
        int[] fl = new int[floors];
        for (int j = 0; j < floors; j++) { fl[j] = j == 0 ? 0 : j * step + 1; if (j > 0) floor(b, j * step); }
        floor(b, top - 1);
        if (mat > 0.6) for (int j = 1; j < floors; j++) for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) a.set(i, j * step, 0, g.earth ? l.infill.at(i, 0, 0) : l.p.dressed()); }   // string courses
        Face a = f.face(b, Direction.NORTH);
        f.door(a, a.n / 2, 0, l.door, false);
        a.set(a.n / 2, 2, 0, g.corner().at(a.px(a.n / 2, 0), 2, a.pz(a.n / 2, 0)));
        for (int j = 0; j < floors; j++) for (Direction q : Frame.SIDES) if (j > 0 || q == Direction.EAST) { Face s = f.face(b, q); s.set(s.n / 2, fl[j] + (j == 0 ? 2 : 1), 0, l.bars); }
        int lx = b.x1() - 1, lz = b.z1() - 1;
        ladder(lx, lz, top);
        rooms(b.grow(-1), fl, top - 1 + 1, lx, lz, lx - 1, lz, a.px(a.n / 2, 0));
        k.doorAt(a.px(a.n / 2, 0), 0, BuildingCatalogue.DOOR_FRONT);
        int c = (b.x0() + b.x1()) / 2;
        f.hollow(b, top, top + 3);
        for (Direction q : Frame.SIDES) { Face s = f.face(b, q); for (int i = 0; i < s.n; i++) for (int y = top; y < top + 5; y++) s.set(i, y, 0, Frame.AIR); }
        if (!head) {
            double kind = k.roll(525);
            boolean out = kind < 0.45;   // the parapet on brackets
            Box p = out ? b.grow(1) : b;
            if (out) for (Direction q : Frame.SIDES) { Face s = f.face(b, q); for (int i = -1; i <= s.n; i++) { if (i >= 0 && i < s.n && i % 2 == 0) s.set(i, top - 2, 1, stair(g.earth ? l.arch : l.p.dressedStairs(), Direction.SOUTH, true)); s.set(i, top - 1, 1, wall().at(s.px(i, 1), top - 1, s.pz(i, 1))); } }
            for (Direction q : Frame.SIDES) { Face s = f.face(p, q); for (int i = 0; i < s.n; i++) { s.paint(i, top, wall()); if (i == 0 || i == s.n - 1 || i % 2 == (s.n - 1) / 2 % 2) s.paint(i, top + 1, wall()); } }
            if (k.roll(526) < 0.5 && b.w() > 5) {   // a hood over the ladder
                for (int s = 0; s < 2; s++) for (int y = top; y < top + 2; y++) k.put(lx - 2 * s, y, lz - 2 * (1 - s), l.fence);
                for (int x = lx - 2; x <= lx; x++) for (int z = lz - 2; z <= lz; z++) k.put(x, top + 2, z, bottom(l.boardSlab));
            }
            k.put(b.x0() + 1, top, b.z1() - 1, B("lantern"));
            fire(b.x0() + 1, top, b.z0() + 1);
            guards(c, top, b.z0() + 1, a.px(a.n / 2, 0));
        } else {
            boolean jut = k.roll(525) < 0.6;
            Box p = jut ? b.grow(1) : b;
            if (jut) for (Direction q : Frame.SIDES) { Face s = f.face(b, q); for (int i = -1; i <= s.n; i++) { if (i >= 0 && i < s.n && i % 2 == 0) s.set(i, top - 2, 1, stair(l.bracket, Direction.SOUTH, true)); s.set(i, top - 1, 1, l.board); } }
            Paint rail = k.roll(527) < 0.45 && l.boards != null ? l.boards : null;
            for (Direction q : Frame.SIDES) { Face s = f.face(p, q); for (int i = 0; i < s.n; i++) if (rail != null) s.paint(i, top, rail); else s.set(i, top, 0, l.fence); }
            for (int x : new int[]{p.x0(), p.x1()}) for (int z : new int[]{p.z0(), p.z1()}) for (int y = top; y < top + 3; y++) k.set(x, y, z, l.post);
            for (Direction q : Frame.SIDES) sh.plate(f.face(p, q), top + 3, Wall.BOARDS);
            roof(p, top + 4, k.roll(528));
            bell(c, top + 2, (b.z0() + b.z1()) / 2, p);
            guards(c, top, b.z0(), a.px(a.n / 2, 0));
        }
        banner(a, a.n / 2 + 1);
        if (Mud.built(l)) new Mud(sh).paint(b);
    }

    private void roof(Box p, int y, double kind) {
        if (l.flat) { for (int x = p.x0(); x <= p.x1(); x++) for (int z = p.z0(); z <= p.z1(); z++) k.set(x, y, z, bottom(l.infillSlab)); return; }
        sh.cover(y, false, new Shell.Part(p, p.w() >= p.d(), kind < 0.55 ? Shell.HIP : kind < 0.8 ? Shell.GABLE : Shell.HALF, p.x0() > 0 ? 1 : 0, p.x0() > 0 ? 1 : 0));
        if (kind >= 0.55) for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) f.upToRoof(f.face(p, q), y, l.boards != null ? l.boards : l.infill, l.boardSlab);
    }

    private void bell(int c, int y, int z, Box p) {
        for (int x = p.x0(); x <= p.x1(); x++) k.set(x, y + 1, z, Frame.log(l.post, Direction.Axis.X));
        k.set(c, y, z, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
        k.set(c - 1, y, z, hanging(B("lantern")));
    }

    /** A fire basket for signals. */
    private void fire(int x, int y, int z) {
        k.set(x, y, z, l.p.dressedWall());
        k.set(x, y + 1, z, B("campfire").trySetValue(BlockStateProperties.SIGNAL_FIRE, false));
    }

    private void banner(Face a, int i) { if (Kit.full(a.at(i, 3, 0)) && a.free(i, 3, 1) && a.free(i, 2, 1)) a.put(i, 3, 1, g.banner(Direction.NORTH)); }

    /** A round tower with a cone, a battlement or a hood of boards on it. */
    private void round() {
        int R = (Math.min(w, d) - 1) / 2, cx = w / 2, cz = d / 2, floors = 2 + (k.roll(522) < 0.5 ? 1 : 0), top = floors * 4 + 1;
        double r = R + 0.3 - (R > 3 ? 0.4 : 0);
        Paint skin = Mud.built(l) ? new Mud(sh).round(wall()) : wall();
        for (int y = -1; y < top; y++) for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) {
            double q = Math.sqrt(x * x + z * z);
            if (q > r) continue;
            boolean core = q <= r - 1.1;
            k.set(cx + x, y, cz + z, !core ? (y > 0 && y % 4 == 0 && k.roll(524) < 0.4 ? g.corner() : skin).at(cx + x, y, cz + z) : y == -1 ? l.floor.at(x, y, z) : y > 0 && y % 4 == 0 ? l.board : Frame.AIR);
        }
        int n = (int) Math.floor(r - 1.1), zf = cz - (int) Math.floor(r);
        Face a = f.new Face(cx, zf, 1, Direction.NORTH);
        for (int z = zf + 1; z < cz; z++) for (int y = 0; y < 2; y++) k.set(cx, y, z, Frame.AIR);
        f.door(a, 0, 0, l.door, false);
        for (int j = 0; j < floors; j++) for (int s = -1; s <= 1; s += 2) { if (j == 0 && s < 0) continue; for (int x = R; x > 1; x--) if (!k.free(cx + s * x, 4 * j + 2, cz)) { k.set(cx + s * x, 4 * j + 2, cz, l.bars); break; } }
        int lz = cz + n;
        for (int y = 0; y < top; y++) k.set(cx, y, lz, facing(B("ladder"), Direction.NORTH));
        int[] fl = new int[floors];
        for (int j = 0; j < floors; j++) fl[j] = j == 0 ? 0 : 4 * j + 1;
        rooms(new Box(cx - n, cz - n, cx + n, cz + n), fl, top, cx, lz, cx, lz - 1, cx);
        double kind = k.roll(525);
        boolean out = kind < 0.5 && r + 1 < Math.min(w, d) / 2.0 + 0.6;
        double e = out ? r + 1 : r;
        for (int x = -R - 1; x <= R + 1; x++) for (int z = -R - 1; z <= R + 1; z++) {
            double q = Math.sqrt(x * x + z * z);
            if (q > e || q <= e - 1.1) continue;
            if (out && q > r) k.set(cx + x, top - 1, cz + z, l.flat || kind < 0.25 ? wall().at(cx + x, top - 1, cz + z) : l.board);
            boolean merlon = Math.floorMod(x + z, 2) == 0;
            if (kind < 0.25 || kind > 0.75 || l.flat) { k.set(cx + x, top, cz + z, wall().at(cx + x, top, cz + z)); if (merlon) k.set(cx + x, top + 1, cz + z, wall().at(cx + x, top + 1, cz + z)); }
            else { k.set(cx + x, top, cz + z, l.fence); if (Math.abs(x) == Math.abs(z) || Math.min(Math.abs(x), Math.abs(z)) == 0) for (int y = top; y < top + 3; y++) k.set(cx + x, y, cz + z, y == top + 2 ? l.board : l.fence); }
        }
        if (kind >= 0.25 && kind <= 0.75 && !l.flat) {
            f.cone(cx, cz, e + 0.9, top + 3, l.pitch == 2 ? 2 : 1.2, l.tile);
            // the beam of the bell lies on the posts to both sides; where the roof reaches that far down it ends in the roof
            for (int x = -(int) e; x <= (int) e; x++) if (Math.abs(x) <= n || k.free(cx + x, top + 3, cz)) k.set(cx + x, top + 3, cz, Frame.log(l.post, Direction.Axis.X));
            k.set(cx, top + 2, cz, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
            k.set(cx + 1, top + 2, cz, hanging(B("lantern")));
        } else { fire(cx + (n > 1 ? 1 : 0), top, cz - 1); k.put(cx - 1, top, cz, B("lantern")); }
        guards(cx, top, cz, cx);
        k.doorAt(cx, Math.max(0, zf - 1), BuildingCatalogue.DOOR_FRONT);
    }

    /** A look-out of timber on four legs with braces, a boarded room under its roof, a ladder up the middle of the back. */
    private void legs() {
        int up = 6 + (int) (3 * k.roll(522)), c = w / 2;
        Box b = new Box(1, 1, w - 2, d - 2), foot = b;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) if (b.in(x, z)) k.set(x, -1, z, k.h(x, 1, z) < 0.6 ? B("coarse_dirt") : l.p.rubble());
        for (int x : new int[]{b.x0(), b.x1()}) for (int z : new int[]{b.z0(), b.z1()}) for (int y = 0; y < up; y++) k.set(x, y, z, y == 0 ? l.p.dressed() : l.post);
        for (Direction q : Frame.SIDES) {   // braces under the floor, a rail between the posts
            Face a = f.face(foot, q);
            if (up > 7) for (int i = 1; i < a.n - 1; i++) a.set(i, 5, 0, i == 1 || i == a.n - 2 ? stair(l.boardStair, i == 1 ? Direction.WEST : Direction.EAST, false) : bottom(l.boardSlab));
            for (int i = 1; i < a.n - 1; i += a.n - 3) a.set(i, up - 1, 0, stair(l.boardStair, i == 1 ? Direction.WEST : Direction.EAST, true));
        }
        boolean walk = w >= 9;   // a gallery round the room
        Box plat = new Box(0, 0, w - 1, d - 1), hut = walk ? new Box(2, 2, w - 3, d - 3) : b;
        for (int x = plat.x0(); x <= plat.x1(); x++) for (int z = plat.z0(); z <= plat.z1(); z++) if (walk || b.in(x, z)) k.set(x, up, z, l.board);
        for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) a.set(i, up, 0, Frame.log(l.post, Direction.Axis.X)); }
        int high = up + 4;
        f.hollow(hut, up + 1, high);
        boolean logs = l.above == Wall.LOGS && k.roll(524) < 0.6;
        for (Direction q : Frame.SIDES) {
            Face a = f.face(hut, q);
            for (int i = 0; i < a.n; i++) for (int y = up + 1; y < high; y++) {
                boolean post = i == 0 || i == a.n - 1;
                if (post) a.set(i, y, 0, l.post);
                else if (y == up + 1 || logs && y == up + 1) a.paint(i, y, l.boards != null ? l.boards : l.infill);
                else a.set(i, y, 0, Frame.AIR);   // open to look out
            }
            sh.plate(a, high, Wall.BOARDS);
        }
        roof(hut, high + 1, k.roll(528));
        int lz = hut.z1() - 1;
        Room r = in.room(hut.grow(-1), up + 1, high, new int[]{c, lz}, new int[]{c, lz - 1});
        for (int y = 0; y <= up; y++) { k.set(c, y, lz, facing(B("ladder"), Direction.NORTH)); if (y < up) k.set(c, y, lz + 1, l.post); }
        if (Kit.full(k.at(c, up, lz + 1))) k.set(c, up, lz + 1, Frame.log(l.post, Direction.Axis.X));
        r.take(c, lz);
        r.anywhere(Inside.barrel());
        for (int x = hut.x0() + 1; x < hut.x1(); x++) if (r.put(x, hut.z0() + 1, B("chest"))) { k.mark(BuildingCatalogue.PLACE_ARMS, x, up + 1, hut.z0() + 1); break; }
        bell(c, high - 1, (hut.z0() + hut.z1()) / 2, hut);
        if (walk) {
            for (Direction q : Frame.SIDES) { Face a = f.face(plat, q); for (int i = 0; i < a.n; i++) a.set(i, up + 1, 0, l.fence); }
            Face a = f.face(hut, Direction.NORTH);
            for (int y = up + 1; y < up + 3; y++) a.set(a.n / 2, y, 0, Frame.AIR);
            k.put(1, up + 1, 1, B("lantern"));
        }
        // the guard sleeps at the foot, in a room between the posts
        Paint low = k.roll(523) < 0.4 || l.boards == null ? wall() : l.boards;
        f.floor(b, -1, l.floor);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) if (x != c || z != lz) k.set(x, 3, z, l.board);
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 1; i < a.n - 1; i++) for (int y = 0; y < 3; y++) a.paint(i, y, y == 0 ? wall() : low);
            for (int i = 0; i < a.n; i++) a.set(i, 3, 0, Frame.log(l.post, Direction.Axis.X));
            int o = q != Direction.SOUTH ? a.n / 2 : a.px(2, 0) != c ? 2 : a.n - 3;   // not behind the ladder
            if (q != Direction.NORTH && a.px(o, 0) != (q == Direction.SOUTH ? c : -1) && o > 0 && o < a.n - 1) a.set(o, 1, 0, l.pane);
        }
        Face a = f.face(b, Direction.NORTH);
        f.door(a, a.n / 2, 0, l.door, false);
        a.set(a.n / 2, 2, 0, l.board);
        Room s = in.room(b.grow(-1), 0, 3, new int[]{c, b.z0() + 1}, new int[]{c, lz}, new int[]{c, lz - 1});
        s.take(c, lz);
        s.beds(k.s.type().beds(k.s.variant()));
        if (l.winter < 10) new Cot(sh).fire(s, b.grow(-1), 0, 3, new int[]{c, b.z0() + 1}, false);
        s.anywhere(Inside.barrel());
        in.lamps(s);
        k.put(b.x1(), 2, b.z0() - 1, g.banner(Direction.NORTH));
        k.mark(BuildingCatalogue.PLACE_GUARD, walk ? c : c, up + 1, walk ? 1 : hut.z0() + 1);
        k.mark(BuildingCatalogue.PLACE_GUARD, c + 1, 0, 0);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Low and wide: thick walls that lean in, one room, a platform with a parapet, a fire basket and a sentry box. */
    private void low() {
        int high = 4, c = w / 2;
        Box o = new Box(0, 0, w - 1, d - 1), b = o.grow(-1);
        f.floor(b, -1, l.floor);
        for (int y = -1; y <= high; y++) for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            int e = Math.min(Math.min(x, w - 1 - x), Math.min(z, d - 1 - z));
            if (e == 0 ? y > 0 : false) continue;
            if (e == 0) { k.set(x, y, z, y == 0 ? stair(g.earth ? l.arch : l.stoneStair, x == 0 ? Direction.EAST : x == w - 1 ? Direction.WEST : z == 0 ? Direction.SOUTH : Direction.NORTH, false) : l.p.rubble()); continue; }
            k.set(x, y, z, e == 1 ? wall().at(x, y, z) : y == high ? l.board : y == -1 ? l.floor.at(x, y, z) : Frame.AIR);
        }
        Face a = f.face(b, Direction.NORTH);
        int di = k.roll(523) < 0.5 ? a.n / 2 : 2;
        for (int i = di - 1; i <= di + 1; i++) k.set(a.px(i, 1), 0, 0, i == di ? Frame.AIR : l.p.dressedWall());
        f.door(a, di, 0, l.door, false);
        a.set(di, 2, 0, g.corner().at(a.px(di, 0), 2, a.pz(di, 0)));
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) { Face s = f.face(b, q); for (int i = 2; i < s.n - 1; i += 3) s.set(i, 2, 0, l.bars); }
        int lx = b.x1() - 1, lz = b.z1() - 1;
        ladder(lx, lz, high + 1);
        Room r = in.room(b.grow(-1), 0, high, new int[]{a.px(di, -1), a.pz(di, -1)}, new int[]{lx, lz}, new int[]{lx - 1, lz});
        r.take(lx, lz);
        new Cot(sh).fire(r, b.grow(-1), 0, high, new int[]{a.px(di, -1), a.pz(di, -1)});
        r.beds(k.s.type().beds(k.s.variant()));
        int[] s = r.wallSpot(Direction.WEST);
        if (s == null) s = r.wallSpot(Direction.EAST);
        if (s != null && r.put(s[0], s[1], B("chest"))) k.mark(BuildingCatalogue.PLACE_ARMS, s[0], 0, s[1]);
        in.table(r);
        r.anywhere(Inside.barrel());
        in.lamps(r);
        for (Direction q : Frame.SIDES) { Face p = f.face(b, q); for (int i = 0; i < p.n; i++) { if (!k.free(p.px(i, 0), high + 1, p.pz(i, 0))) continue; p.paint(i, high + 1, wall()); if (i == 0 || i == p.n - 1 || i % 2 == 0) p.paint(i, high + 2, wall()); } }
        // a turret over the ladder, roofed
        int t = k.roll(526) < 0.6 ? 3 : 0, x0 = b.x1() - 2, z0 = b.z1() - 2;
        for (int y = high + 1; y < high + 1 + t; y++) for (int x = x0 - 1; x <= b.x1(); x++) for (int z = z0 - 1; z <= b.z1(); z++) {
            boolean rim = x == x0 - 1 || z == z0 - 1 || x == b.x1() || z == b.z1();
            if (rim) k.set(x, y, z, x == x0 - 1 && z == z0 && y < high + 3 ? Frame.AIR : wall().at(x, y, z)); else k.set(x, y, z, Frame.AIR);
        }
        if (t > 0) {
            Box q = new Box(x0 - 1, z0 - 1, b.x1(), b.z1());
            for (int x = q.x0(); x <= q.x1(); x++) for (int z = q.z0(); z <= q.z1(); z++) k.set(x, high + 4, z, l.board);
            k.set(x0, high + 3, z0, hanging(B("lantern")));
            if (!l.flat) f.roofs(l.tile, new Frame.Roof(q.x0() - 1, q.z0() - 1, Math.min(w - 1, q.x1() + 1), Math.min(d - 1, q.z1() + 1), high + 5, l.pitch, 0, Frame.SIDES));
            else for (Direction s2 : Frame.SIDES) { Face p = f.face(q, s2); for (int i = 0; i < p.n; i += 1) if (i == 0 || i == p.n - 1) p.paint(i, high + 5, wall()); }
        } else k.put(lx - 2, high + 1, lz, B("lantern"));
        fire(b.x0() + 2, high + 1, b.z0() + 2);
        k.put(b.x0() + 1, high + 1, b.z1() - 1, Inside.barrel());
        k.put(b.x1() - 1, high + 1, b.z0() + 1, B("lantern"));
        banner(a, di + (di > a.n / 2 ? -2 : 2));
        guards(c, high + 1, b.z0() + 1, a.px(di, 0));
        k.doorAt(a.px(di, 0), 0, BuildingCatalogue.DOOR_FRONT);
        if (Mud.built(l)) new Mud(sh).paint(b);
    }

    // ================================================================================================= gates

    /**
     * The street always runs through five wide between two piers, with four blocks of air below whatever hangs or springs there, so that
     * a loaded wagon passes. Over it one room or two, two towers, or a walk; before it buttresses, pilasters under a cornice, a small roof
     * over the arch or a bay in which the guard looks out.
     */
    private boolean gate() {
        double q = k.roll(520);
        boolean wood = !g.earth && (l.t == Tradition.BOREAL || l.t == Tradition.TROPICS || l.t == Tradition.STEPPE || l.t == Tradition.WET_HILLS);
        Gate form = wood ? q < 0.45 ? Gate.TIMBER : q < 0.65 ? Gate.OLD : q < 0.85 ? Gate.HIGH : Gate.ARCH : q < 0.25 ? Gate.OLD : q < 0.5 ? Gate.TOWERS : q < 0.75 ? Gate.HIGH : q < 0.9 ? Gate.ARCH : g.earth ? Gate.TOWERS : Gate.TIMBER;
        boolean tall = form != Gate.HIGH && form != Gate.TOWERS && k.roll(560) < 0.5;
        int z0 = 1, z1 = d - 2, room = tall ? 7 : 6, span = room - 2, c = w / 2, lz = (z0 + z1) / 2, walk = room + (form == Gate.HIGH ? 9 : form == Gate.ARCH ? 0 : 4);
        boolean timber = form == Gate.TIMBER;
        Box all = new Box(0, z0, w - 1, z1);
        Paint up = timber ? l.boards != null ? l.boards : l.infill : form == Gate.HIGH && k.roll(521) < 0.35 && !g.earth && l.boards != null ? l.boards : wall(), corner = up == wall() ? g.corner() : Frame.plain(l.post);
        for (int x0 : new int[]{0, w - 3}) for (int x = x0; x < x0 + 3; x++) for (int z = z0; z <= z1; z++) for (int y = -1; y < room; y++) {
            boolean e = (x == x0 || x == x0 + 2) && (z == z0 || z == z1);
            k.set(x, y, z, timber && y > 0 ? e ? l.post : (l.boards != null ? l.boards : l.infill).at(x, y, z) : (e ? g.corner() : wall()).at(x, y, z));
        }
        for (int x = 3; x < w - 3; x++) for (int z = z0; z <= z1; z++) {
            for (int y = 0; y <= span; y++) k.set(x, y, z, Frame.AIR);
            k.set(x, span + 1, z, z == z0 || z == z1 ? timber ? Frame.log(l.post, Direction.Axis.X) : g.corner().at(x, span + 1, z) : l.board);
        }
        BlockState arch = timber ? l.boardStair : g.earth ? l.arch : l.p.dressedStairs();
        boolean round = tall && !timber, vault = !timber && k.roll(561) < 0.4;
        for (int z = z0; z <= z1; z++) if (vault || z == z0 || z == z1) for (int s = 0; s < 2; s++) {
            int x = s == 0 ? 3 : w - 4, on = s == 0 ? 1 : -1;
            Direction side = s == 0 ? Direction.WEST : Direction.EAST;
            k.set(x, round ? span - 1 : span, z, stair(arch, side, true));
            if (round) { k.set(x, span, z, (z == z0 || z == z1 ? g.corner() : wall()).at(x, span, z)); k.set(x + on, span, z, stair(arch, side, true)); }
        }
        if (!timber && form != Gate.ARCH) for (int x = 4; x < w - 4; x++) if (k.free(x, span, z0 + 1)) k.set(x, span, z0 + 1, B("iron_bars"));
        if (timber || form == Gate.ARCH) for (int s = 0; s < 2; s++) for (int y = 0; y < 3; y++) k.set(s == 0 ? 3 : w - 4, y, z1 - 1, Kit.shutter(l.trap, s == 0 ? Direction.EAST : Direction.WEST));   // leaves folded back
        k.set(c, span, lz, hanging(B("lantern")));
        // the ladder in the left pier, its door to the passage
        int last = form == Gate.HIGH ? walk : form == Gate.TOWERS ? walk : room;
        for (int y = 0; y < last; y++) k.set(1, y, lz, facing(B("ladder"), Direction.EAST));
        k.set(1, last, lz, Frame.AIR);
        for (int y = 2; y < room; y++) if (k.free(2, y, lz)) k.set(2, y, lz, wall().at(2, y, lz));
        f.door(f.new Face(2, lz, 1, Direction.EAST), 0, 0, l.door, false);
        if (form == Gate.ARCH) {   // a walk behind battlements, open to the sky
            for (int x = 1; x < w - 1; x++) for (int z = z0 + 1; z < z1; z++) if (x != 1 || z != lz) k.set(x, room - 1, z, l.p.dressed());
            g.crown(all, room);
            k.set(w - 2, room, z0 + 1, B("chest"));
            k.mark(BuildingCatalogue.PLACE_ARMS, w - 2, room, z0 + 1);
            k.set(w - 2, room, z1 - 1, B("lantern"));
            k.set(3, room, z0 + 1, B("lantern"));
            if (k.roll(522) < 0.5) {   // a gable with a bell over the middle
                for (int x = c - 2; x <= c + 2; x++) for (int y = room; y < room + 4 - Math.max(0, Math.abs(x - c) - 1); y++) k.set(x, y, z0, wall().at(x, y, z0));
                k.set(c, room + 1, z0, Frame.AIR);
                k.set(c, room + 2, z0, Frame.AIR);
                k.set(c, room + 2, z0, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
                k.set(c, room + 4, z0, bottom(g.earth ? l.infillSlab : l.p.dressedSlab()));
            }
        } else {
            for (int y : form == Gate.HIGH ? new int[]{room, room + 5} : new int[]{room}) chamber(all, y, y + (form == Gate.HIGH && y == room ? 4 : 3), up, corner, lz, y == room, y + 5 < walk || form == Gate.TOWERS);
            int y = form == Gate.HIGH ? room + 9 : room + 4;
            if (form == Gate.TOWERS) towers(z0, z1, y, lz);
            else if (l.flat || !timber && k.roll(523) < 0.4) {
                for (int x = 1; x < w - 1; x++) for (int z = z0 + 1; z < z1; z++) if (form != Gate.HIGH || x != 1 || z != lz) k.set(x, y, z, l.flat ? l.floor.at(x, 0, z) : l.p.dressed());
                k.set(1, y, lz, l.flat ? l.floor.at(1, 0, lz) : l.p.dressed());
                g.walls(all, y, y);
                double top = k.roll(564);
                if (top < 0.4) {   // battlements on brackets, one before the wall
                    for (Direction s : new Direction[]{Direction.NORTH, Direction.SOUTH}) {
                        Face a = f.face(all, s);
                        for (int i = 0; i < a.n; i++) { before(a, i, y, wall()); if (i % 2 == 0) a.set(i, y - 1, 1, stair(g.earth ? l.bracket : arch, Direction.SOUTH, true)); }
                    }
                    g.crown(new Box(0, z0 - 1, w - 1, z1 + 1), y + 1);
                } else g.crown(all, y + 1);
                if (top > 0.7) for (int x : new int[]{0, w - 1}) for (int z : new int[]{z0, z1}) {   // pointed corners
                    k.set(x, y + 3, z, g.corner().at(x, y + 3, z));
                    k.set(x, y + 4, z, bottom(g.earth ? l.infillSlab : l.p.dressedSlab()));
                }
            } else {
                boolean across = form != Gate.HIGH && (l.pitch == 1 || !tall) && k.roll(565) < 0.35;   // a gable to the street
                sh.gable = up;
                sh.cover(y, false, new Shell.Part(all, !across, across || k.roll(524) < 0.4 ? Shell.GABLE : k.roll(524) < 0.6 ? Shell.HALF : Shell.HIP, 1, 0));
                sh.ceiling(all, y - 1);
                if (across) for (int z : new int[]{z0, z1}) if (Kit.full(k.at(c, y + 1, z))) k.set(c, y + 1, z, l.bars);
            }
        }
        dress(all, room, form, timber, up);
        k.mark(BuildingCatalogue.PLACE_GUARD, c, room, lz);
        k.mark(BuildingCatalogue.PLACE_GUARD, c - 1, 0, 0);
        Face front = f.face(all, Direction.NORTH);
        for (int i : new int[]{1, front.n - 2}) front.put(i, 3, 1, g.banner(Direction.NORTH));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
        return true;
    }

    /** A block in the row before a wall. */
    private void before(Face a, int i, int y, Paint p) { k.set(a.px(i, 1), y, a.pz(i, 1), p.at(a.px(i, 1), y, a.pz(i, 1))); }

    /** What stands before the walls of a gate, in the row between them and the street. */
    private void dress(Box all, int room, Gate form, boolean timber, Paint up) {
        double q = k.roll(563);
        BlockState st = timber ? l.bracket : g.earth ? l.arch : l.p.dressedStairs();
        Paint foot = timber ? Frame.plain(l.post) : g.corner();
        for (Direction s : new Direction[]{Direction.NORTH, Direction.SOUTH}) {
            Face a = f.face(all, s);
            if (q < 0.4 && !timber) {   // buttresses at the corners, or also beside the arch
                for (int i : q < 0.22 ? new int[]{0, a.n - 1} : new int[]{0, 2, a.n - 3, a.n - 1}) {
                    int high = i == 0 || i == a.n - 1 ? room - 1 : room - 2;
                    for (int y = -1; y < high; y++) before(a, i, y, foot);
                    a.set(i, high, 1, stair(st, Direction.SOUTH, false));
                }
            } else if (q < 0.55 && !timber) {   // pilasters under a cornice
                for (int i : new int[]{0, a.n - 1}) for (int y = -1; y < room - 1; y++) before(a, i, y, foot);
                for (int i = 0; i < a.n; i++) a.set(i, room - 1, 1, stair(st, Direction.SOUTH, true));
            } else if (q < (timber ? 0.45 : 0.85) && form != Gate.ARCH) {   // a bay over the arch
                if (s == Direction.SOUTH && q > 0.7) continue;
                Paint bay = !g.earth && l.boards != null ? l.boards : up;
                for (int i = 3; i < a.n - 3; i++) {
                    boolean end = i == 3 || i == a.n - 4;
                    a.set(i, room - 1, 1, stair(l.bracket, Direction.SOUTH, true));
                    for (int y = room; y < room + 3; y++) if (!end && y == room + 1) a.set(i, y, 1, l.bars); else before(a, i, y, bay);
                    if (!end) for (int y = room; y < room + 2; y++) a.set(i, y, 0, Frame.AIR);
                    if (k.free(a.px(i, 1), room + 3, a.pz(i, 1))) a.set(i, room + 3, 1, l.flat ? bottom(l.infillSlab) : bottom(l.tile.slab().at(i, room + 3, 0)));
                }
            } else if (timber && q > 0.72) {   // posts to the eaves with braces between them
                for (int i : new int[]{0, 2, a.n - 3, a.n - 1}) for (int y = -1; y < room + 3; y++) before(a, i, y, y < 1 ? Frame.plain(l.p.dressed()) : foot);
                for (int i = 0; i < a.n; i++) if (k.free(a.px(i, 1), room + 2, a.pz(i, 1))) a.set(i, room + 2, 1, stair(st, i == 1 || i == 3 || i == 4 ? Direction.EAST : Direction.WEST, true));
            } else if (!l.flat) for (int i = 2; i < a.n - 2; i++) a.set(i, room - 1, 1, bottom(l.tile.slab().at(i, room - 1, 0)));   // a small roof over the arch
        }
    }

    /** A guard room over the arch. */
    private void chamber(Box all, int y0, int y1, Paint up, Paint corner, int lz, boolean arms, boolean through) {
        for (Direction q : Frame.SIDES) { Face a = f.face(all, q); for (int i = 0; i < a.n; i++) for (int y = y0; y <= y1; y++) a.paint(i, y, i == 0 || i == a.n - 1 ? corner : up); }
        for (int x = 1; x < w - 1; x++) for (int z = all.z0() + 1; z < all.z1(); z++) {
            boolean shaft = x == 1 && z == lz;
            if (!shaft) k.set(x, y0 - 1, z, l.board);
            for (int y = y0; y <= y1; y++) if (!shaft || !through) k.set(x, y, z, shaft && y < y0 ? k.at(x, y, z) : Frame.AIR);
        }
        int n = 2 + (int) (2 * k.roll(526));
        for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) { Face a = f.face(all, q); for (int i = 2; i < a.n - 1; i += n == 2 ? 3 : 2) { a.set(i, y0 + 1, 0, l.bars); if (n == 2 && up != wall()) a.set(i + 1 < a.n - 1 ? i + 1 : i, y0 + 1, 0, l.bars); } }
        Room r = in.room(new Box(1, all.z0() + 1, w - 2, all.z1() - 1), y0, y1 + 1, new int[]{1, lz}, new int[]{2, lz}, new int[]{1, lz - 1}, new int[]{1, lz + 1});
        r.put(w - 2, all.z0() + 1, B("chest"));
        r.put(w - 2, all.z1() - 1, Inside.barrel());
        in.table(r);
        in.lamps(r);
        if (arms) k.mark(BuildingCatalogue.PLACE_ARMS, w - 2, y0, all.z0() + 1);
    }

    /** Two flanking towers that rise over the room, with a walk between them. */
    private void towers(int z0, int z1, int y, int lz) {
        for (int x = 1; x < w - 1; x++) for (int z = z0; z <= z1; z++) k.set(x, y, z, x == 1 && z == lz ? k.at(x, y - 1, z) : z == z0 || z == z1 ? wall().at(x, y, z) : l.flat ? l.floor.at(x, 0, z) : l.p.dressed());
        k.set(1, y, lz, facing(B("ladder"), Direction.EAST));
        for (int x : new int[]{0, w - 1}) for (int z = z0; z <= z1; z++) k.set(x, y, z, g.corner().at(x, y, z));
        for (int x = 3; x < w - 3; x++) for (int z : new int[]{z0, z1}) { k.set(x, y + 1, z, wall().at(x, y + 1, z)); if (x % 2 == 1) k.set(x, y + 2, z, wall().at(x, y + 2, z)); }
        boolean cap = !l.flat && k.roll(523) < 0.65;
        for (int x0 : new int[]{0, w - 3}) {
            Box t = new Box(x0, z0, x0 + 2, z1);
            for (int x = t.x0(); x <= t.x1(); x++) for (int z = z0; z <= z1; z++) {
                boolean rim = x == t.x0() || x == t.x1() || z == z0 || z == z1, open = x == (x0 == 0 ? 2 : w - 3) && z == lz;
                for (int j = 1; j < 4; j++) k.set(x, y + j, z, rim && !(open && j < 3) ? ((z == z0 || z == z1) && x != x0 + 1 ? g.corner() : wall()).at(x, y + j, z) : Frame.AIR);
                k.set(x, y + 4, z, cap ? l.board : rim ? wall().at(x, y + 4, z) : l.p.dressed());
                if (!cap && rim && ((x + z) % 2 == 0 || (z == z0 || z == z1) && x != x0 + 1)) k.set(x, y + 5, z, wall().at(x, y + 5, z));
            }
            for (int z : new int[]{z0, z1}) k.set(x0 + 1, y + 2, z, l.bars);
            k.set(x0 + 1, y + 3, lz + 1, hanging(B("lantern")));
            if (cap) f.roofs(l.tile, new Frame.Roof(Math.max(0, x0 - 1), z0 - 1, Math.min(w - 1, x0 + 3), z1 + 1, y + 5, l.pitch, 0, Frame.SIDES));
        }
        k.set(1, y + 1, lz, Frame.AIR);
    }

    // ================================================================================================= barracks

    private boolean left;

    private Box m(int a0, int b0, int a1, int b1) { return left ? new Box(a0, b0, a1, b1) : new Box(w - 1 - a1, b0, w - 1 - a0, b1); }

    /** Quarters and arms store at the back, round a corner, or along one side of a walled drill yard. */
    private boolean barracks() {
        double q = k.roll(520);
        if (q < 0.2 && w == 21) return false;
        left = k.roll(521) < 0.5;
        sh.rhythm = (int) (4 * k.roll(452));
        int plan = q < 0.45 ? 0 : q < 0.72 ? 1 : 2, back = d - 8, high = 4 + (k.roll(522) < 0.4 ? 1 : 0), ends = sh.ends();
        Wall wall = g.earth || l.single == Wall.STONE || l.single == Wall.TURF ? l.single : l.t == Tradition.BOREAL || l.t == Tradition.HIGHLAND ? Wall.LOGS : l.t == Tradition.TROPICS ? Wall.BOARDS : k.roll(523) < 0.6 ? Wall.STONE : l.single;
        Mass m = new Mass(sh);
        m.pillars = k.roll(524) < 0.5 && !l.t.equals(Tradition.TROPICS);
        Mass.Wing hall, arms, porch = null;
        Box court;
        Direction look;
        switch (plan) {
            case 0 -> {
                hall = m.add(m(1, back, w - 9, d - 2), high, wall).roof(new Box(1, back, w - 2, d - 2), true, ends);
                arms = m.add(m(w - 9, back, w - 2, d - 2), high, wall).under();
                look = Direction.NORTH;
                if (k.roll(525) < 0.6) { porch = m.add(new Box(1, back - 3, w - 2, back), high - 1, wall).pent(Direction.NORTH).open(Direction.NORTH, Direction.EAST, Direction.WEST); porch.bay = m.pillars ? 3 : 4; }
                court = new Box(1, 1, w - 2, back - (porch == null ? 1 : 4));
            }
            case 1 -> {
                hall = m.add(new Box(1, back, w - 2, d - 2), high, wall).roof(new Box(1, back, w - 2, d - 2), true, ends);
                arms = m.add(m(1, 3, 7, back), high, wall).roof(m(1, 3, 7, back + 3), false, ends == Shell.HIP ? Shell.HIP : Shell.GABLE);
                look = left ? Direction.EAST : Direction.WEST;
                court = m(8, 1, w - 2, back - 1);
            }
            default -> {
                hall = m.add(m(1, 1, 8, d - 8), high, wall).roof(m(1, 1, 8, d - 2), false, ends);
                arms = m.add(m(1, d - 8, 8, d - 2), high, wall).under();
                look = left ? Direction.EAST : Direction.WEST;
                court = m(9, 1, w - 2, d - 2);
            }
        }
        m.build();
        for (int x = court.x0(); x <= court.x1(); x++) for (int z = 1; z <= court.z1(); z++) {
            int e = Math.min(Math.min(x - court.x0(), court.x1() - x), Math.min(z - 1, court.z1() - z));
            k.set(x, -1, z, e < 2 ? k.h(x, 1, z) < 0.7 ? l.p.rubble() : l.p.dressed() : B(k.h(x, 2, z) < 0.6 ? "coarse_dirt" : k.h(x, 2, z) < 0.85 ? "packed_mud" : "gravel"));
        }
        // walls round the yard, a gate of two posts with a beam or an arch
        int c = plan == 0 ? w / 2 : (court.x0() + court.x1()) / 2, side = left ? w - 1 : 0, wh = 2 + (k.roll(526) < 0.4 ? 1 : 0);
        g.yard.wall(court.x0(), 1, c - 2, 1, wh);
        g.yard.wall(c + 3, 1, court.x1(), 1, wh);
        g.yard.wall(side, 1, side, plan == 2 ? d - 2 : back + 1, wh);
        if (plan == 0) g.yard.wall(w - 1 - side, 1, w - 1 - side, back + 1, wh);
        if (plan == 1) g.yard.wall(m(0, 0, 0, 0).x0() + (left ? 1 : -1), 1, m(7, 0, 7, 0).x0(), 1, wh);
        if (plan == 2) g.yard.wall(court.x0(), d - 1, court.x1(), d - 1, wh);
        boolean arch = !g.earth ? k.roll(527) < 0.4 : k.roll(527) < 0.7;
        for (int x : new int[]{c - 1, c + 2}) for (int y = -1; y < 4; y++) k.set(x, y, 1, g.corner().at(x, y, 1));
        for (int x = c - 1; x <= c + 2; x++) k.set(x, 4, 1, arch ? g.corner().at(x, 4, 1) : Frame.log(l.post, Direction.Axis.X));
        for (int x = c; x <= c + 1; x++) k.set(x, 0, 1, facing(l.gate, Direction.NORTH).trySetValue(BlockStateProperties.OPEN, true));
        if (arch) { for (int x = c; x <= c + 1; x++) k.set(x, 3, 1, stair(g.earth ? l.arch : l.p.dressedStairs(), x == c ? Direction.WEST : Direction.EAST, true)); k.put(c, 5, 1, bottom(g.earth ? l.infillSlab : l.p.dressedSlab())); k.put(c + 1, 5, 1, bottom(g.earth ? l.infillSlab : l.p.dressedSlab())); }
        else k.set(c, 3, 1, hanging(B("lantern")));
        k.put(c - 1, 2, 0, g.banner(Direction.NORTH));
        k.put(c + 2, 2, 0, g.banner(Direction.NORTH));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        k.mark(BuildingCatalogue.PLACE_GUARD, left ? c - 2 : c + 3, 0, 0);
        // doors to the yard
        Face ha = hall.face(plan == 1 ? Direction.NORTH : look), aa = arms.face(look);
        int hi = plan == 1 ? m.along(ha, c) : ha.n / 2, ai = aa.n / 2;
        m.door(hall, plan == 1 ? Direction.NORTH : look, hi);
        m.door(arms, look, ai);
        int[] hat = {ha.px(hi, -1), ha.pz(hi, -1)}, aat = {aa.px(ai, -1), aa.pz(ai, -1)};
        Room r = in.room(hall.inner(), 0, high, hat);
        new Cot(sh).fire(r, hall.inner(), 0, high, hat);
        r.beds(k.s.type().beds(k.s.variant()));
        in.table(r);
        r.anywhere(B("chest"));
        r.anywhere(Inside.barrel());
        in.lamps(r);
        Room s = in.room(arms.inner(), 0, high, aat);
        for (Direction o : new Direction[]{Direction.SOUTH, Direction.EAST, Direction.WEST}) { int[] at = s.wallSpot(o); if (at != null && s.job(at[0], at[1], facing(B("grindstone"), o.getOpposite()), "weaponsmith")) break; }
        for (Direction o : new Direction[]{Direction.WEST, Direction.SOUTH, Direction.EAST}) { int[] at = s.wallSpot(o); if (at != null && s.put(at[0], at[1], B("chest"))) { k.mark(BuildingCatalogue.PLACE_ARMS, at[0], 0, at[1]); break; } }
        s.anywhere(B("smithing_table"));
        in.lamps(s);
        // the drill yard
        int px = left ? court.x1() - 1 : court.x0() + 1, n = 0;
        for (int z = 4; z < court.z1() - 1 && n < 3; z += 2, n++) {   // targets on their butts, or straw men
            if (!way(px, z)) continue;
            boolean man = k.h(n, 71, 1) < 0.5;
            k.put(px, 0, z, man ? l.fence : B("hay_block"));
            k.put(px, 1, z, man ? B("hay_block") : facing(B("target"), Direction.EAST));
            if (man) k.put(px, 2, z, facing(B("carved_pumpkin"), left ? Direction.WEST : Direction.EAST));
        }
        int fx = left ? court.x0() + 1 : court.x1() - 1;
        if (way(fx, 3)) { for (int y = 0; y < 6; y++) k.set(fx, y, 3, y == 0 ? l.p.dressed() : l.fence); k.set(fx + (left ? 1 : -1), 5, 3, g.banner(left ? Direction.EAST : Direction.WEST)); }
        for (int x : new int[]{court.x0(), court.x1()}) if (way(x, court.z1())) { k.put(x, 0, court.z1(), x == court.x0() == left ? B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3) : l.fence); if (x == court.x0() != left) k.put(x, 1, court.z1(), B("lantern")); }
        if (way(court.x0(), 2)) { k.put(left ? court.x1() : court.x0(), 0, 2, l.fence); k.put(left ? court.x1() : court.x0(), 1, 2, B("lantern")); }
        if (porch != null) m.lights(porch, m.floor(porch));
        k.mark(BuildingCatalogue.PLACE_GUARD, c, 0, 4);
        if (Mud.built(l)) new Mud(sh).paint(hall.b, arms.b);
        return true;
    }

    /** No door within two steps. */
    private boolean way(int x, int z) {
        for (int[] o : k.doors) if (o[1] == 0 && Math.abs(o[0] - x) + Math.abs(o[2] - z) < 3) return false;
        return k.free(x, 0, z);
    }

    // ================================================================================================= in the field

    /** Camps with a palisade, a bank or a dry wall, and tents after the custom of the country: ridge tents in rows, round ones in a ring, low wide ones of dark cloth. */
    private boolean camp() {
        double q = k.roll(520);
        if (q < 0.25 && w >= 23) return false;
        left = k.roll(521) < 0.5;
        int c = w / 2, fence = l.p.arid() || l.t == Tradition.NORTH_COAST ? 2 : k.roll(522) < 0.5 ? 1 : 0;
        double t = k.roll(523);
        int tents = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA ? t < 0.6 ? 2 : 1 : l.t == Tradition.STEPPE ? t < 0.75 ? 1 : 0 : t < 0.5 ? 0 : 1;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            double e = k.h(x, 1, z), r = Math.hypot(x - c, z - d / 2.0);
            k.set(x, -1, z, B(l.p.arid() ? e < 0.6 ? "packed_mud" : "coarse_dirt" : (r < 5 || Math.abs(x - c) < 2 && z < d / 2) && e < 0.7 ? "coarse_dirt" : e < 0.1 ? "coarse_dirt" : "grass_block"));
        }
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            boolean rim = x == 0 || z == 0 || x == w - 1 || z == d - 1, line = !rim && (x == 1 || z == 1 || x == w - 2 || z == d - 2), way = z < 2 && Math.abs(x - c) < 2;
            if (way || !rim && !line) continue;
            switch (fence) {
                case 0 -> { if (rim) { k.set(x, -1, z, Frame.AIR); k.set(x, -2, z, B("coarse_dirt")); } else { int h = 2 + (k.h(x, 4, z) < 0.35 ? 1 : 0); for (int y = 0; y < h; y++) k.set(x, y, z, B(g.wood + "_log")); k.set(x, h, z, B(g.wood + "_fence")); } }
                case 1 -> { if (rim) { k.set(x, -1, z, Frame.AIR); k.set(x, -2, z, B("coarse_dirt")); } else { k.set(x, 0, z, B(l.p.arid() ? "packed_mud" : "coarse_dirt")); k.set(x, 1, z, (x + z) % 3 != 0 ? B(g.wood + "_fence") : Frame.log(B(g.wood + "_log"), Direction.Axis.Y)); if ((x + z) % 3 == 0) k.set(x, 2, z, B(g.wood + "_fence")); } }
                default -> { if (line) { k.set(x, 0, z, l.p.rubble()); k.set(x, 1, z, k.h(x, 4, z) < 0.6 ? l.p.rubbleWall() : l.p.rubble()); } }
            }
        }
        for (int s = -2; s <= 2; s += 4) { for (int y = 0; y < 4; y++) k.set(c + s, y, 1, y == 0 ? l.p.dressed() : Frame.log(B("stripped_" + g.wood + "_log"), Direction.Axis.Y)); k.put(c + s, 2, 0, g.banner(Direction.NORTH)); k.put(c + s, 4, 1, B("lantern")); }
        for (int x = c - 1; x <= c + 1; x++) k.set(x, 0, 1, facing(B(g.wood + "_fence_gate"), Direction.NORTH).trySetValue(BlockStateProperties.OPEN, true));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        k.mark(BuildingCatalogue.PLACE_GUARD, c - 1, 0, 2);
        k.mark(BuildingCatalogue.PLACE_GUARD, c + 1, 0, 2);
        // tents along both sides, their open ends to the fire; the last stand holds the horses
        int beds = k.s.type().beds(k.s.variant()), rows = (d - 10) / 5, m = 0;
        String cloth = tents == 2 ? k.roll(524) < 0.5 ? "brown_wool" : "black_wool" : k.roll(524) < 0.7 ? "white_wool" : "light_gray_wool";
        for (int j = 0; j < rows; j++) for (int s = 0; s < 2; s++) {
            int x = s == 0 ? 3 : w - 8, z = 3 + 5 * j + (tents == 1 && j == 0 && w > 20 ? 0 : 0), n = Math.min(2, beds);
            beds -= n;
            if (n == 0) { if (m++ == 0) g.horses(x, z); else { k.put(x + 2, 0, z + 2, Inside.barrel()); k.put(x + 3, 0, z + 2, B("hay_block")); } continue; }
            k.view(x, z, 5, 5, s == 0 ? Direction.EAST : Direction.WEST, () -> tent(tents, n, cloth));
        }
        k.view(c - 3, d - 9, 7, 6, Direction.NORTH, () -> {
            g.tent(7, 6, 0, g.colour + "_wool");
            k.set(2, 0, 4, B("cartography_table"));
            k.set(3, 0, 4, B("chest"));
            k.set(4, 0, 4, Inside.barrel());
        });
        k.mark(BuildingCatalogue.PLACE_ARMS, c, 0, d - 5);
        int fz = Math.min(d - 12, 7);
        k.set(c, 0, fz, B("campfire"));
        for (int s = -2; s <= 2; s += 4) k.set(c + s, 0, fz, Frame.log(B("stripped_" + g.wood + "_log"), Direction.Axis.Z));
        int gx = c + (left ? 2 : -2);
        k.job(gx, 0, 4, facing(B("grindstone"), Direction.NORTH), "weaponsmith", gx, 3);
        for (int[] at : new int[][]{{c - (left ? 2 : -2), 4}, {c - 2, w < 21 ? 8 : d - 11}, {c + 2, w < 21 ? 8 : d - 11}}) if (k.free(at[0], 0, at[1])) { k.set(at[0], 0, at[1], l.fence); k.set(at[0], 1, at[1], B("lantern")); }
        return true;
    }

    /** One tent on a stand of five by five, open to its front. */
    private void tent(int kind, int beds, String cloth) {
        if (kind == 0) { g.tent(5, 5, beds, cloth); return; }
        BlockState skin = B(cloth);
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
            boolean corner = (x == 0 || x == 4) && (z == 0 || z == 4), rim = x == 0 || x == 4 || z == 0 || z == 4;
            if (!corner || kind == 2) k.set(x, -1, z, B("coarse_dirt"));
            if (kind == 1) {   // round, with a cone
                if (corner) continue;
                for (int y = 0; y < 2; y++) k.set(x, y, z, rim && !(x == 2 && z == 0) ? skin : Frame.AIR);
                k.set(x, 2, z, rim ? bottom(l.boardSlab) : x == 2 && z == 2 ? Frame.AIR : skin);
            } else {   // low and wide on poles
                for (int y = 0; y < 2; y++) k.set(x, y, z, z == 4 || (x == 0 || x == 4) && z > 0 ? skin : corner ? l.fence : Frame.AIR);
                k.set(x, z == 0 || z == 4 ? 2 : 3, z, skin);
                if (z > 0 && z < 4) k.set(x, 2, z, x == 0 || x == 4 ? skin : Frame.AIR);
            }
        }
        if (kind == 1) { k.set(2, 3, 2, skin); k.set(2, 4, 2, l.fence); for (int x = 1; x < 4; x++) for (int z = 1; z < 4; z++) if (x == 2 != (z == 2)) k.set(x, 3, z, bottom(l.boardSlab)); }
        for (int i = 0; i < beds; i++) k.bed(i == 0 ? 1 : 3, 0, 2, Direction.SOUTH);
        k.set(2, 2, 2, hanging(B("lantern")));
        if (beds == 1) k.set(3, 0, 3, B("chest"));   // the way to the pillows stays free
        else if (beds > 1) k.set(1, 0, 1, B("chest"));
    }
}
