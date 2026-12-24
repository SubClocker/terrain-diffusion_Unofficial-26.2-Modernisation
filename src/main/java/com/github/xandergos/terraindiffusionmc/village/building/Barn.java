package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import com.github.xandergos.terraindiffusionmc.village.building.Mass.Plan;
import com.github.xandergos.terraindiffusionmc.village.building.Mass.Wing;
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
 * The larger farm buildings: threshing barns, hay barns and ricks, stables, cart sheds. Every region has forms of its own: barns on two
 * levels with a ramp in the hills, great steep roofs on low walls on the steppe, aisled ones in the north, walled yards in the desert,
 * round ones on the savanna.
 */
final class Barn {
    private final Mass m;
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    /** Timber or stone, whatever the region builds its barns of; and what stands on the ground. */
    private final Wall wall, low;
    private final int w, d;

    private Barn(Mass m) {
        this.m = m;
        this.k = m.k;
        this.sh = m.sh;
        this.f = m.f;
        this.l = m.l;
        this.in = m.in;
        this.w = k.w;
        this.d = k.d;
        this.wall = wall(k, l);
        this.low = l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.STONE;
    }

    /** What a farmer of the region builds walls of. */
    static Wall wall(Kit k, Look l) {
        double q = k.roll(320);
        return switch (l.t) {
            case BOREAL, NORTH_COAST, STEPPE, DESERT, SAVANNA -> l.single;
            case HIGHLAND -> q < 0.45 ? Wall.STONE : Wall.LOGS;
            case COAST -> q < 0.5 ? Wall.STONE : Wall.BOARDS;
            case INLAND -> q < 0.25 ? Wall.STONE : q < 0.5 ? Wall.BRICK : Wall.BOARDS;
            case TROPICS -> Wall.WEAVE;
            default -> q < 0.2 ? Wall.STONE : Wall.BOARDS;
        };
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Barn b = new Barn(new Mass(new Shell(new Kit(s, c))));
        switch (s.type()) {
            case HAY_BARN -> b.hay();
            case STABLE -> b.stable();
            case CART_SHED -> b.carts();
            default -> b.barn();
        }
        b.k.flush();
    }

    private static BlockState hay(Direction.Axis a) { return B("hay_block").trySetValue(BlockStateProperties.AXIS, a); }

    /** Picks a form by weights in pairs {@code name, weight}. */
    private String pick(int choice, Object... of) { return pick(k, choice, of); }

    static String pick(Kit k, int choice, Object... of) {
        double sum = 0;
        for (int i = 1; i < of.length; i += 2) sum += ((Number) of[i]).doubleValue();
        double q = k.roll(choice) * sum;
        for (int i = 0; i < of.length; i += 2) if ((q -= ((Number) of[i + 1]).doubleValue()) < 0) return (String) of[i];
        return (String) of[0];
    }

    /** A form's weight where the plot has room for it. */
    private double at(double weight, int wide, int deep) { return w >= wide && d >= deep ? weight : 0; }

    // ================================================================================================= barns

    private void barn() {
        Tradition t = l.t;
        boolean slopes = !l.flat && !l.turf;
        double through = 1.5, side = 1, aisled = 0.6, bank = 0, steep = 0, yard = 0, round = 0, lean = 1;
        switch (t) {
            case COAST -> { side = 2.2; bank = 1; lean = 1.6; }
            case INLAND -> { side = 2; bank = 2.2; through = 1; yard = 1; }
            case WET_HILLS -> { bank = 3; aisled = 0.3; lean = 1.8; }
            case HIGHLAND -> { bank = 3; steep = 1.2; side = 0.7; aisled = 0; }
            case STEPPE -> { aisled = 2; steep = 3; side = 1.4; yard = 1; through = 0.8; }
            case BOREAL -> { side = 2.2; bank = 1.6; steep = 1.2; aisled = 1; }
            case NORTH_COAST -> { side = 2.5; aisled = 2; }
            case DESERT -> { yard = 4; aisled = 0; lean = 0.4; }
            case SAVANNA -> { round = 3; yard = 2; steep = 1.5; aisled = 0.3; }
            case TROPICS -> { steep = 2; aisled = 2; }
        }
        switch (pick(321, "through", at(through, 9, 9), "side", at(side, 11, 9), "aisled", at(aisled, 13, 11), "bank", at(bank, 11, 14), "steep", at(slopes ? steep : 0, 9, 9),
                "yard", at(yard, 14, 13), "round", at(round, 9, 9), "lean", at(lean, 12, 9))) {
            case "side" -> side();
            case "aisled" -> aisled();
            case "bank" -> bank();
            case "steep" -> steep();
            case "yard" -> yard();
            case "round" -> round();
            case "lean" -> lean();
            default -> through();
        }
    }

    private int high() { return k.w > 12 && k.roll(322) < 0.6 ? 5 : 4; }

    /** Cart doors in the gable to the street and through to the back, hay on both sides, a loading door above. */
    private void through() {
        int e = w > 12 && l.eave > 1 ? 2 : 1;
        Wing g = m.add(new Box(e, 1, w - 1 - e, d - 2), high(), wall).roof(new Box(e, 1, w - 1 - e, d - 2), false, sh.ends()).floor(earth());
        g.windows = g.ceiling = false;
        g.eave = e;
        m.build();
        slits(g);
        gates(g, Direction.NORTH, w > 11 && k.roll(323) < 0.5 ? 2 : 1);
        if (k.roll(324) < 0.7) gates(g, Direction.SOUTH, 1); else { Face a = g.face(Direction.SOUTH); m.door(g, Direction.SOUTH, a.n / 2); }
        hoist(g);
        threshing(g, true);
    }

    /** The ridge along the street, cart doors in the middle of the long side; some with a gabled porch over them. */
    private void side() {
        boolean porch = d > 11 && k.roll(323) < 0.45 && !l.flat;
        int z = porch ? 4 : 1, c = w / 2;
        Box b = new Box(1, z, w - 2, d - 2);
        Wing g = m.add(b, high(), wall).roof(b, true, sh.ends()).floor(earth());
        g.windows = g.ceiling = false;
        Wing p = porch ? m.add(new Box(c - 3, 1, c + 3, z), g.high, wall).open(Direction.NORTH).roof(new Box(c - 3, 1, c + 3, z + 4), false, Shell.GABLE).floor(earth()) : null;
        if (p != null) { p.windows = p.ceiling = false; p.bay = 6; }
        m.build();
        slits(g);
        Face n = g.face(Direction.NORTH), s = g.face(Direction.SOUTH);
        m.wide(n, wall, n.n / 2 - 1, n.n / 2 + 1, 3, !porch);
        m.wide(s, wall, s.n / 2 - 1, s.n / 2 + 1, 3, true);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
        k.doorAt(s.px(s.n / 2, 1), s.pz(s.n / 2, 1), BuildingCatalogue.DOOR_YARD);
        threshing(g, false);
        if (p != null) m.lights(p, m.floor(p));
    }

    /** A high nave with a low aisle on each side under one long sweep of roof: cattle in the aisles, corn in the middle. */
    private void aisled() {
        int s = w > 16 ? 4 : 2, high = s == 4 ? 5 : 4;
        Box b = new Box(1 + s, 1, w - 2 - s, d - 2);
        Wing g = m.add(b, high, wall).roof(b, false, sh.ends()).open(Direction.EAST, Direction.WEST).floor(earth());
        g.windows = g.ceiling = false;
        g.bay = 3.5;
        for (int i = 0; i < 2; i++) {
            Wing a = m.add(i == 0 ? new Box(1, 1, 1 + s, d - 2) : new Box(w - 2 - s, 1, w - 2, d - 2), high - s / 2, wall).pent(i == 0 ? Direction.WEST : Direction.EAST).floor(earth());
            a.windows = false;
        }
        m.build();
        gates(g, Direction.NORTH, 1);
        gates(g, Direction.SOUTH, 1);
        hoist(g);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) {
            Face a = m.wings.get(q == Direction.WEST ? 1 : 2).face(q);
            for (int i = 2; i < a.n - 1; i += 3) a.set(i, 1, 0, l.fence);
        }
        // mangers and beasts in the aisles, open to the nave
        String beast = dry() ? "goat" : k.pick("cow", "sheep");
        int n = 0;
        for (int i = 0; i < 2; i++) for (int z = 3; z < d - 3; z++) {
            int x = i == 0 ? 2 : w - 3;
            if (z % 4 == 0) k.set(x, 0, z, hay(Direction.Axis.Z));
            else if (z % 4 == 2 && k.h(x, 0, z) < 0.5) k.set(x, 0, z, Inside.barrel());
            else if (n < 2 && z % 5 == 1) { k.animal(x, 0, z, beast); n++; }
        }
        ties(g, 5);
        Room r = in.room(g.inner(), 0, high);
        for (int z = 2; z < d - 2; z++) for (int x = b.x0() + 1; x < b.x1(); x++) if (Math.abs(x - w / 2) < 2) r.keep(x, z);
        r.job(b.x1() - 1, 3, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6), "farmer");
        r.anywhere(Inside.barrel());
    }

    /** Barn on two levels: byre in the stone storey below, entered from the side; the threshing floor above, reached by an earth ramp from the street. */
    private void bank() {
        int c = w / 2, z0 = 6, back = d > 14 && k.roll(323) < 0.55 ? 2 : 0, y = 4;
        Box up = new Box(1, z0, w - 2, d - 2), b = new Box(1, z0, w - 2, d - 2 - back);
        Wing g = m.add(b, 3, low).under().floor(f.mix("coarse_dirt", "gravel", 30));
        g.windows = g.ceiling = false;
        m.build();
        Wall over = Mass.timber(wall) || wall != Wall.STONE ? wall : k.roll(325) < 0.5 ? wall : l.t == Tradition.HIGHLAND ? Wall.LOGS : Wall.BOARDS;
        if (over == Wall.TURF) over = Wall.BOARDS;
        // the upper floor, on posts behind where it stands out over the byre door
        for (int x = up.x0(); x <= up.x1(); x++) for (int z = up.z0(); z <= up.z1(); z++) k.set(x, 3, z, b.in(x, z) && !b.inside(x, z) || z == up.z1() ? Frame.log(l.post, z == up.z0() || z == up.z1() ? Direction.Axis.X : Direction.Axis.Z) : l.board);
        if (back > 0) for (int x : Frame.posts(up.w(), 4)) { k.set(up.x0() + x, 0, up.z1(), l.p.dressed()); for (int j = 1; j < 3; j++) k.set(up.x0() + x, j, up.z1(), l.post); }
        f.hollow(up, y, y + 3);
        sh.storey(up, java.util.List.of(up), y, y + 2, over, false);
        for (Direction q : Frame.SIDES) sh.plate(f.face(up, q), y + 3, over);
        sh.roof(up, y + 4, up.w() >= up.d(), k.roll(326) < l.hip, 1, false);
        // ramp: steps of stone between low walls, the earth sloping away on both sides
        for (int j = 0; j < 5; j++) for (int o = -4; o <= 4; o++) {
            int x = c + o, z = 1 + j, h = j == 4 ? 3 : j, side = Math.abs(o);
            if (side < 2) {
                for (int q = 0; q < h; q++) k.set(x, q, z, l.p.rubble());
                k.set(x, h, z, j < 4 ? stair(l.p.rubbleStairs(), Direction.SOUTH, false) : l.p.rubble());
            } else if (side == 2) {
                for (int q = 0; q <= h; q++) k.set(x, q, z, l.stone.at(x, q, z));
                if (j % 2 == 0) k.set(x, h + 1, z, bottom(l.stoneSlab));
            } else if (x > 0 && x < w - 1) for (int q = 0; q <= h - side + 2; q++) k.set(x, q, z, B(q == h - side + 2 ? k.h(x, 1, z) < 0.85 ? "grass_block" : "coarse_dirt" : "dirt"));
        }
        Face n = f.face(up, Direction.NORTH);
        int i0 = n.n / 2;
        for (int i = i0 - 2; i <= i0 + 2; i++) for (int j = y; j < y + 4; j++) n.set(i, j, 0, Math.abs(i - i0) < 2 ? j < y + 3 ? Frame.AIR : Frame.log(l.post, Direction.Axis.X) : l.post);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
        // byre
        Direction q = k.roll(327) < 0.5 ? Direction.EAST : Direction.WEST;
        Face a = f.face(b, q), o = f.face(b, q.getOpposite());
        int di = a.n / 2;
        m.door(g, q, di);
        for (Face e : new Face[]{a, o, f.face(b, Direction.SOUTH)}) for (int i = 2; i < e.n - 1; i += 3) if (Kit.full(e.at(i, 1, 0)) && Math.abs(i - di) > 2) e.set(i, 1, 0, l.fence);
        Room r = m.floor(g);
        for (int j = 0; j < 2; j++) in.byre(r, j == 0 ? r.x0 : r.x0 + r.nx - 1, r.z0 + r.nz - 1, dry() ? "goat" : "cow", "sheep");
        in.lamps(r);
        // the floor above
        Room u = in.room(up.grow(-1), y, y + 3);
        for (int z = up.z0() + 1; z < up.z1(); z++) for (int x = c - 1; x <= c + 1; x++) u.keep(x, z);
        for (int x = up.x0() + 1; x < up.x1(); x++) for (int z = up.z0() + 1; z < up.z1(); z++) {
            int s = Math.abs(x - c);
            int top = s < 3 ? 0 : Math.min(2, s - 1 - (int) (k.h(x, 2, z) * 2));
            for (int j = 0; j < top; j++) k.set(x, y + j, z, hay(Direction.Axis.X));
            if (top > 0) u.take(x, z);
        }
        int[] job = {c + 2, up.z1() - 1};
        if (!u.job(job[0], job[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6), "farmer")) u.anywhere(B("composter"));
        for (int z = up.z0() + 2; z < up.z1(); z += 4) {
            for (int x = up.x0() + 1; x < up.x1(); x++) k.set(x, y + 3, z, Frame.log(l.post, Direction.Axis.X));
            k.set(c, y + 2, z, hanging(B("lantern")));
        }
    }

    /** Low walls, and over them a steep roof nearly to the ground. */
    private void steep() {
        l.pitch = 2;
        boolean gable = k.roll(323) < 0.65 || w < 12;
        Box b = new Box(1, 1, w - 2, d - 2);
        Wing g = m.add(b, 2, wall == Wall.TURF ? Wall.TURF : wall).roof(b, !gable, k.roll(328) < 0.5 ? Shell.HALF : Shell.GABLE).floor(earth());
        g.windows = g.ceiling = false;
        m.build();
        int c = w / 2;
        if (gable) for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) {
            Face a = g.face(q);
            m.wide(a, wall, a.n / 2 - 1, a.n / 2 + (a.n % 2 == 0 ? 0 : 1), 3, false);
            k.doorAt(a.px(a.n / 2, 1), a.pz(a.n / 2, 1), q == Direction.NORTH ? BuildingCatalogue.DOOR_CART : BuildingCatalogue.DOOR_YARD);
        } else {   // a gabled gateway cut into the long slope
            Box p = new Box(c - 2, 1, c + 2, 6);
            sh.cover(4, false, new Shell.Part(p, false, Shell.GABLE, 1, 1));
            for (int x = c - 1; x <= c + 1; x++) for (int z = 1; z < 7; z++) for (int y = 0; y < 3; y++) k.set(x, y, z, Frame.AIR);
            for (int s = -2; s <= 2; s += 4) for (int y = 0; y < 4; y++) k.set(c + s, y, 1, l.post);
            for (int x = c - 1; x <= c + 1; x++) k.set(x, 3, 1, Frame.log(l.post, Direction.Axis.X));
            for (int z = 2; z < 6; z++) for (int s = -2; s <= 2; s += 4) for (int y = 0; y < 3; y++) if (k.free(c + s, y, z)) { if (y < 3 && k.roofUnderY(c + s, z) >= y) k.set(c + s, y, z, l.board); }
            Face a = g.face(Direction.SOUTH);
            m.door(g, Direction.SOUTH, a.n / 2);
            k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
        }
        threshing(g, gable);
    }

    /** A yard with an open range for the harvest and a closed store or byre. */
    private void yard() {
        Plan p = m.choose(300, Plan.BAY, 0, Plan.GABLE, 0, Plan.LEAN, 0, Plan.PORCH, 0, Plan.HALL, 0, Plan.TEE, 0, Plan.TALL, 0, Plan.SHED, 0);
        m.lay(p == Plan.BAY ? Plan.ELL : p, wall, low, w > 16 ? 7 : 6, 4);
        Room r = m.floor(m.shop);
        mow(r, m.back, 2);
        Room o = m.ground(m.court);
        o.job(o.x0 + o.nx / 2, o.z0 + o.nz / 2, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6), "farmer");
        cart(o, false);
        m.lights(m.shop, r);
        Room q = in.room(m.room.inner(), 0, m.room.high);
        in.byre(q, q.x0, q.z0 + q.nz - 1, dry() ? "goat" : "sheep", dry() ? "goat" : "cow");
        q.anywhere(Inside.barrel());
        in.lamps(q);
        if (m.store != null) { Room s = m.floor(m.store); in.stores(s); }
    }

    /** Round barn under a high cone. */
    private void round() {
        int n = Math.min(w, d);
        double r = (n - 2) / 2.0 - (n % 2 == 0 ? 0 : 0.1), cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
        int high = 3 + (n > 11 ? 1 : 0);
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            double q = Math.hypot(x - cx, z - cz);
            if (q > r) continue;
            boolean edge = q > r - 1.05;
            k.set(x, -1, z, edge ? l.p.rubble() : B(k.h(x, 1, z) < 0.6 ? "packed_mud" : "coarse_dirt"));
            for (int y = 0; y <= high; y++) k.set(x, y, z, !edge ? Frame.AIR : (y == 0 ? l.foot : l.infill).at(x, y, z));
        }
        f.cone(cx, cz, r + 1.1, high + 1, 2, l.tile);
        int c = (int) cx, z0 = (int) Math.ceil(cz - r);
        for (int z = z0; z < z0 + 2; z++) for (int x = c - 1; x <= c + 1; x++) for (int y = 0; y < 4; y++) if (y < 3 || z == z0) k.set(x, y, z, y == 3 ? Frame.log(l.post, Direction.Axis.X) : Frame.AIR);
        for (int s = -2; s <= 2; s += 4) for (int y = 0; y < 4; y++) k.set(c + s, y, z0, l.post);
        // hay round the wall, the middle free
        for (int x = 1; x < w - 1; x++) for (int z = z0 + 2; z < d - 1; z++) {
            double q = Math.hypot(x - cx, z - cz);
            if (q > r - 1.05 || q < r - 2.6 || Math.abs(x - cx) < 2 && z < cz) continue;
            int t = Math.min(high - 1, 1 + (int) (k.h(x, 3, z) * 2.4));
            for (int y = 0; y < t; y++) k.set(x, y, z, hay(Direction.Axis.Y));
        }
        k.job(c, 0, (int) cz + 1, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6), "farmer", c, (int) cz);
        for (int x = 0; x < w; x++) if (Math.abs(x - cx) < r - 0.9 && k.free(x, high, (int) cz)) k.set(x, high, (int) cz, Frame.log(l.post, Direction.Axis.X));
        k.set(c, high - 1, (int) cz, hanging(B("lantern")));
        for (int z = z0 - 1; z >= 0; z--) k.set(c, -1, z, B("packed_mud"));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
    }

    /** A barn with an open shelter for carts along one side. */
    private void lean() {
        m.lay(Plan.LEAN, wall, low, 5, 4);
        Wing g = m.room;
        Face a = g.face(Direction.NORTH);
        // in place of the room's window and door: a cart door
        for (int i = 1; i < a.n - 1; i++) for (int y = 1; y < 3; y++) if (!Kit.full(a.at(i, y, 0))) a.set(i, y, 0, l.boards.at(a.px(i, 0), y, a.pz(i, 0)));
        for (int i = -1; i <= a.n; i++) for (int y = 0; y < 3; y++) if (a.plot(i, 1) && Kit.isShutter(a.at(i, y, 1))) a.set(i, y, 1, Frame.AIR);
        if (Mass.timber(g.wall) || g.wall == Wall.TURF) { Wall was = g.wall; for (int i = 1; i < a.n - 1; i++) for (int y = 1; y < 3; y++) if (was == Wall.LOGS) a.set(i, y, 0, Frame.log(l.log, Direction.Axis.X)); }
        m.wide(a, g.wall, a.n / 2 - 1, a.n / 2 + 1, 3, true);
        k.doorAt(a.px(a.n / 2, 1), a.pz(a.n / 2, 1), BuildingCatalogue.DOOR_CART);
        Room q = m.floor(g);
        mow(q, Direction.SOUTH, 2);
        q.anywhere(B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6));
        in.lamps(q);
        Room r = m.floor(m.shop);
        cart(r, false);
        r.anywhere(Inside.barrel());
        m.lights(m.shop, r);
    }

    private boolean dry() { return l.t == Tradition.DESERT || l.t == Tradition.SAVANNA; }

    /** Beaten earth and loam. */
    private Frame.Paint earth() { return f.mix("packed_mud", "coarse_dirt", 30, "dirt", 12); }

    /** Slits for air in the long walls. */
    private void slits(Wing g) {
        for (Direction q : Frame.SIDES) {
            Face a = g.face(q);
            int[] p = Frame.posts(a.n, 4);
            if (a.n < 7) continue;
            for (int j = 0; j + 1 < p.length; j++) { int i = (p[j] + p[j + 1]) / 2; if (Math.abs(i - a.n / 2) > 3 || q.getAxis() == Direction.Axis.X) a.set(i, 2, 0, l.fence); }
        }
    }

    /** Cart doors in the middle of a gable. */
    private void gates(Wing g, Direction q, int half) {
        Face a = g.face(q);
        int c = a.n / 2;
        half = Math.min(half, (a.n - 4) / 2);
        m.wide(a, g.wall, c - half, c + half - (a.n % 2 == 0 ? 1 : 0), Math.min(3, g.high), a.n > 8);
        k.doorAt(a.px(c, 1), a.pz(c, 1), q == Direction.NORTH ? BuildingCatalogue.DOOR_CART : BuildingCatalogue.DOOR_YARD);
    }

    /** A loading door high in the gable under a beam with a pulley. */
    private void hoist(Wing g) {
        if (l.flat) return;
        Face a = g.face(Direction.NORTH);
        int c = a.n / 2, y = g.high + 1;
        if (k.roofUnderY(a.px(c, 0), a.pz(c, 0)) < y + 3) return;
        for (int j = y; j < y + 2; j++) a.set(c, j, 0, Kit.shutter(l.trap, Direction.NORTH));
        if (k.roll(329) < 0.5) { a.put(c, y + 2, 1, Frame.log(l.post, Direction.Axis.Z)); a.put(c, y + 1, 1, B("iron_chain")); }
    }

    /** Beams from wall to wall with lanterns under them, every {@code step} blocks. */
    private void ties(Wing g, int step) {
        Box b = g.b;
        boolean along = b.d() >= b.w();
        for (int q = along ? b.z0() + 3 : b.x0() + 3; q < (along ? b.z1() : b.x1()) - 1; q += step) {
            for (int o = along ? b.x0() + 1 : b.z0() + 1; o < (along ? b.x1() : b.z1()); o++) { int x = along ? o : q, z = along ? q : o; if (k.free(x, g.high, z)) k.set(x, g.high, z, Frame.log(l.post, along ? Direction.Axis.X : Direction.Axis.Z)); }
            int x = along ? (b.x0() + b.x1()) / 2 : q, z = along ? q : (b.z0() + b.z1()) / 2;
            if (g.high > 2) k.set(x, g.high - 1, z, hanging(B("lantern"))); else k.set(x, g.high + 1, z, B("lantern"));
        }
    }

    /** The way through with bays of hay, stores and tools beside it. {@code gable}: it runs from front to back in a building with its gable to the street. */
    private void threshing(Wing g, boolean gable) {
        Box b = g.b;
        int cx = (b.x0() + b.x1()) / 2;
        boolean along = b.d() >= b.w();
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) {
            int s = Math.abs(x - cx), bay = gable ? Math.floorDiv(z - b.z0(), 4) + (x < cx ? 0 : 1) : x < cx ? 0 : 1;
            int free = gable ? 1 : 2;
            if (s <= free) { if (s < 2) k.set(x, -1, z, B(k.roll(330) < 0.5 || dry() ? "packed_mud" : "spruce_planks")); continue; }
            if (gable && bay % 2 != 0) continue;
            boolean beam = Math.floorMod(along ? z - b.z0() - 3 : x - b.x0() - 3, 5) % 4 <= 1;
            int depth = gable ? s - free : s - free, room = gable ? 3 : 3;
            int h = Math.min(room, depth + (k.h(x, 1, z) < 0.4 ? 0 : 1) - (gable && b.w() < 10 ? 0 : 1));
            h = Math.min(h, beam ? g.high - 1 : g.high);   // nobody climbs from the hay to the beams
            for (int y = 0; y < h; y++) k.set(x, y, z, hay(gable ? Direction.Axis.Z : Direction.Axis.X));
        }
        ties(g, 5);
        Room r = m.floor(g);
        for (int z = b.z0() + 1; z < b.z1(); z++) for (int x = cx - 1; x <= cx + 1; x++) r.keep(x, z);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH}) {
            int[] at = r.wallSpot(q);
            if (at != null && r.job(at[0], at[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6), "farmer")) break;
        }
        for (int i = 0; i < (w > 12 ? 4 : 2); i++) r.anywhere(i == 2 ? B("crafting_table") : Inside.barrel());
    }

    /** Hay heaped against a side, {@code deep} cells, higher at the wall. */
    private void mow(Room r, Direction side, int deep) {
        for (int x = r.x0; x < r.x0 + r.nx; x++) for (int z = r.z0; z < r.z0 + r.nz; z++) {
            int o = switch (side) { case SOUTH -> r.z0 + r.nz - 1 - z; case NORTH -> z - r.z0; case EAST -> r.x0 + r.nx - 1 - x; default -> x - r.x0; };
            if (o >= deep || !r.fits(x, z)) continue;
            int t = deep - o + (k.h(x, 1, z) < 0.35 ? -1 : 0);
            for (int y = 0; y < t; y++) k.set(x, y, z, hay(side.getAxis()));
            if (t > 0) r.take(x, z);
        }
    }

    /** A cart or, longer, a waggon standing in a free place; loaded or empty. */
    private boolean cart(Room r, boolean waggon) {
        int len = waggon ? 3 : 2;
        for (int z = r.z0 + r.nz - len; z > r.z0; z--) for (int x = r.x0 + 1; x < r.x0 + r.nx - 1; x++) {
            int[] c = new int[2 * (len + (waggon ? 4 : 2))];
            int n = 0;
            for (int j = 0; j < len; j++) { c[n++] = x; c[n++] = z + j; }
            for (int s = -1; s <= 1; s += 2) { c[n++] = x + s; c[n++] = z; if (waggon) { c[n++] = x + s; c[n++] = z + len - 1; } }
            if (!r.fits(c)) continue;
            for (int i = 0; i < n; i += 2) r.take(c[i], c[i + 1]);
            for (int j = 0; j < len; j++) k.set(x, 0, z + j, top(l.boardSlab));
            for (int s = -1; s <= 1; s += 2) for (int j = 0; j < len; j += len - 1) if (j == 0 || waggon) k.set(x + s, 0, z + j, Kit.shutter(B("spruce_trapdoor"), s < 0 ? Direction.WEST : Direction.EAST));
            if (r.fits(x, z - 1)) r.put(x, z - 1, l.fence);
            BlockState load = switch ((int) (k.roll(331) * 4)) { case 0 -> B("hay_block"); case 1 -> Inside.barrel(); case 2 -> B("melon"); default -> null; };
            if (load != null) for (int j = waggon ? 1 : 1; j < len; j++) k.set(x, 1, z + j, load);
            return true;
        }
        return false;
    }

    // ================================================================================================= hay

    private void hay() {
        double posts = 1, ricks = 0.5, barrack = 0, rack = 0, loft = 0, half = 0.6;
        switch (l.t) {
            case STEPPE -> { barrack = 3; ricks = 2; }
            case BOREAL -> { barrack = 1.5; rack = 2; half = 1.5; }
            case NORTH_COAST -> { ricks = 2; half = 1.5; }
            case HIGHLAND -> { rack = 2.5; ricks = 1.5; half = 1.2; }
            case WET_HILLS -> { loft = 2.5; ricks = 2; }
            case INLAND, COAST -> { ricks = 1.5; loft = 0.7; half = 1.2; }
            case DESERT, SAVANNA -> { ricks = 1.5; posts = 1.5; }
            case TROPICS -> { loft = 2; }
        }
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, B(k.h(x, 5, z) < 0.35 ? "coarse_dirt" : k.h(x, 5, z) < 0.42 ? "dirt" : "grass_block"));
        switch (pick(340, "posts", posts, "ricks", ricks, "barrack", barrack, "rack", at(rack, 9, 7), "loft", at(l.flat ? 0 : loft, 7, 7), "half", at(half, 9, 7))) {
            case "ricks" -> ricks();
            case "barrack" -> barrack();
            case "rack" -> racks();
            case "loft" -> dryingLoft();
            case "half" -> slatted();
            default -> posts();
        }
    }

    /** Where the farmer works beside a stack. */
    private void compost(int x, int z, int sx, int sz) { if (k.free(x, 0, z)) k.job(x, 0, z, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 3), "farmer", sx, sz); }

    /** A roof on posts, open all round, the hay stacked in the bays behind. */
    private void posts() {
        Box b = new Box(1, 1, w - 2, d - 2);
        boolean wide = w >= d;
        Wing g = m.add(b, k.roll(341) < 0.5 ? 4 : 5, low).open(Frame.SIDES).roof(b, wide, sh.ends()).floor(earth());
        g.ceiling = false;
        g.bay = 3.5;
        m.build();
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) {
            int o = Math.min(3, z - b.z0() - 2);
            if (o <= 0) continue;
            int t = o - (k.h(x, 0, z) < 0.3 ? 1 : 0);
            for (int y = 0; y < t; y++) k.set(x, y, z, hay(k.h(x, y, z) < 0.5 ? Direction.Axis.X : Direction.Axis.Z));
        }
        ties(g, 4);
        compost(b.x0() + 1, b.z0() + 1, b.x0() + 2, b.z0() + 1);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** Haystacks built round a pole: broad at the shoulder, pointed on top. */
    private void ricks() {
        int nx = Math.max(1, w / 6), nz = Math.max(1, (d - 1) / 6), n = 0;
        for (int i = 0; i < nx; i++) for (int j = 0; j < nz; j++) {
            if (n > 0 && k.h(i, 0, j) < 0.25) continue;
            int cx = (2 * i + 1) * w / (2 * nx), cz = 1 + (2 * j + 1) * (d - 1) / (2 * nz);
            rick(cx, Math.min(cz, d - 3), 3 + (int) (k.h(i, 1, j) * 2.4), n++);
        }
        k.put(1, 0, 0, l.fence);
        k.put(1, 1, 0, B("lantern"));
        compost(w - 2, 0, w - 3, 0);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    private void rick(int cx, int cz, int high, int which) {
        boolean cut = which == 0 && k.roll(342) < 0.5;   // one has been cut into
        double[] body = high < 4 ? new double[]{2.0, 2.4, 1.9, 1.3, 0.4} : high < 5 ? new double[]{1.9, 2.4, 2.4, 1.9, 1.3, 0.4} : new double[]{1.9, 2.3, 2.4, 2.4, 1.8, 1.2, 0.4};
        for (int y = 0; y < body.length; y++) for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            if (Math.hypot(x, z) > body[y] || cut && x > 0 && z < 0 && y > 0) continue;
            k.set(cx + x, y, cz + z, hay(Math.abs(x) > Math.abs(z) ? Direction.Axis.X : Math.abs(x) < Math.abs(z) ? Direction.Axis.Z : Direction.Axis.Y));
        }
        k.set(cx, body.length, cz, l.fence);
    }

    /** Four poles and a roof between them that is let down as the hay is used up. */
    private void barrack() {
        int n = w > 11 ? 2 : 1;
        for (int i = 0; i < n; i++) {
            int size = Math.min(7, Math.min(w / n - 2, d - 2)), x0 = (2 * i + 1) * w / (2 * n) - size / 2, z0 = Math.max(1, (d - size) / 2);
            Box b = new Box(x0, z0, x0 + size - 1, z0 + size - 1);
            int fill = 2 + (int) (k.h(i, 7, 3) * 3), roof = fill + 1 + (int) (k.h(i, 8, 3) * 2), poles = Math.max(7, roof + 2);
            for (int x : new int[]{b.x0(), b.x1()}) for (int z : new int[]{b.z0(), b.z1()}) { k.set(x, 0, z, l.p.rubble()); for (int y = 1; y < poles; y++) k.set(x, y, z, l.fence); }
            Frame.Cover c = l.flat ? l.tile : l.tile;
            f.roofs(c, new Roof(b.x0() - (b.x0() > 0 ? 1 : 0), b.z0() - 1, b.x1() + (b.x1() < w - 1 ? 1 : 0), b.z1() + (b.z1() < d - 1 ? 1 : 0), roof, 1, 0, Frame.SIDES));
            for (int x : new int[]{b.x0(), b.x1()}) for (int z : new int[]{b.z0(), b.z1()}) for (int y = roof; y < poles; y++) k.set(x, y, z, l.fence);
            for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) for (int y = 0; y < fill; y++) {
                if ((x == b.x0() || x == b.x1()) && (z == b.z0() || z == b.z1())) continue;
                boolean edge = !b.inside(x, z);
                if (edge && (y == fill - 1 && k.h(x, y, z) < 0.5 || z == b.z0() && x == (b.x0() + b.x1()) / 2)) continue;
                k.set(x, y, z, hay(k.h(x, y, z) < 0.5 ? Direction.Axis.X : Direction.Axis.Z));
            }
        }
        k.put(0, 0, 0, l.fence);
        k.put(0, 1, 0, B("lantern"));
        compost(w - 1, 0, w - 2, 0);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** Long racks of poles under a narrow roof, the hay hung over the rails to dry. */
    private void racks() {
        int n = d > 8 ? 2 : 1;
        for (int j = 0; j < n; j++) {
            int z = n == 1 ? d / 2 : 2 + j * (d - 5), high = 5;
            for (int x = 1; x < w - 1; x++) {
                boolean post = (x - 1) % 3 == 0 || x == w - 2;
                for (int y = 0; y < high; y++) {
                    if (post) k.set(x, y, z, y == 0 ? l.p.dressed() : l.post);
                    else if (y > 0) k.set(x, y, z, k.h(x / 3, y, j) < 0.62 && y < high - 1 ? hay(Direction.Axis.X) : l.fence);
                }
                k.set(x, high, z, Frame.log(l.post, Direction.Axis.X));
            }
            f.roofs(l.tile, new Roof(0, z - 1, w - 1, z + 1, high, l.pitch == 1 ? 1 : 1, 0, Direction.NORTH, Direction.SOUTH));
            k.put(1, 2, z - 1, facing(B("wall_torch"), Direction.NORTH));
        }
        compost(w - 2, 1, w - 3, 1);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** A slatted loft on posts for maize, leaf or hay, with a stair; the cart stands below. */
    private void dryingLoft() {
        Box b = new Box(2, 1, w - 2, d - 2);
        int y0 = 3;
        for (int i : Frame.posts(b.w(), 3.5)) for (int j : Frame.posts(b.d(), 3.5)) {
            if (i > 0 && i < b.w() - 1 && j > 0 && j < b.d() - 1) continue;
            k.set(b.x0() + i, 0, b.z0() + j, l.p.dressed());
            for (int y = 1; y < y0; y++) k.set(b.x0() + i, y, b.z0() + j, l.post);
        }
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            boolean e = !b.inside(x, z);
            k.set(x, y0, z, e ? Frame.log(l.post, z == b.z0() || z == b.z1() ? Direction.Axis.X : Direction.Axis.Z) : l.board);
            for (int y = y0 + 1; y < y0 + 4; y++) k.set(x, y, z, !e ? Frame.AIR : (x == b.x0() || x == b.x1()) && (z == b.z0() || z == b.z1()) ? l.post : y == y0 + 1 ? l.board : l.fence);
        }
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), y0 + 4, Wall.BOARDS);
        sh.roof(b, y0 + 5, w >= d, k.roll(343) < l.hip, 1, false);
        // the stair outside, along the side
        stairs(k, l, 1, 1, y0);
        for (int y = y0 + 1; y < y0 + 3; y++) k.set(2, y, 5, Frame.AIR);
        k.set(2, y0 + 1, 5, facing(l.gate, Direction.WEST));
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) if (x > b.x0() + 1 && k.h(x, 1, z) < 0.55 && z != 5) k.set(x, y0 + 1, z, hay(Direction.Axis.Y));
        k.set((b.x0() + b.x1()) / 2, y0 + 3, 5, hanging(B("lantern")));
        for (int x = b.x0() + 1; x < b.x1(); x++) k.set(x, y0 + 4, 5, Frame.log(l.post, Direction.Axis.X));
        k.set((b.x0() + b.x1()) / 2, y0 - 1, (b.z0() + b.z1()) / 2, hanging(B("lantern")));
        Room r = in.room(new Box(b.x0() + 1, b.z0() + 1, b.x1() - 1, b.z1() - 1), 0, y0);
        cart(r, false);
        compost(b.x1() - 1, b.z1() - 1, b.x1() - 2, b.z1() - 1);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** A stair of boards along the side of a building up to a landing before a door whose floor lies in row {@code y0}; returns the row z of the landing. */
    static int stairs(Kit k, Look l, int x, int z0, int y0) {
        for (int j = 0; j <= y0; j++) {
            k.set(x, j, z0 + j, stair(l.boardStair, Direction.SOUTH, false));
            for (int y = j - 1; y >= 0 && j > 1; y--) k.put(x, y, z0 + j, l.fence);
        }
        int z = z0 + y0 + 1;
        k.set(x, y0, z, top(l.boardSlab));
        for (int y = 0; y < y0; y++) k.put(x, y, z, l.fence);
        k.put(x, y0, z + 1, top(l.boardSlab));
        k.put(x, y0 + 1, z + 1, l.fence);
        return z;
    }

    /** Walls of slats on a stone foot, open at the front only. */
    private void slatted() {
        Box b = new Box(1, 1, w - 2, d - 2);
        Wing g = m.add(b, 4, low).open(Direction.NORTH).roof(b, true, sh.ends()).floor(earth());
        g.windows = g.ceiling = false;
        m.build();
        for (Direction q : new Direction[]{Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            Face a = g.face(q);
            int[] p = Frame.posts(a.n, 3);
            for (int i = 0; i < a.n; i++) for (int y = 1; y < 4; y++) if (!Frame.has(p, i)) a.set(i, y, 0, y == 1 ? l.board : l.fence); else a.set(i, y, 0, l.post);
        }
        Room r = m.floor(g);
        mow(r, Direction.SOUTH, Math.min(3, r.nz - 2));
        ties(g, 5);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) { int[] at = r.wallSpot(q); if (at != null && r.job(at[0], at[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 3), "farmer")) break; }
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    // ================================================================================================= stables

    private void stable() {
        double row = 1.5, aisle = 1, yard = 1.2, long2 = 1;
        switch (l.t) {
            case DESERT -> { yard = 4; row = 1; aisle = 0; }
            case STEPPE, INLAND -> { yard = 2; }
            case NORTH_COAST, BOREAL -> { row = 2.5; yard = 0.5; aisle = 1.5; }
            case HIGHLAND, WET_HILLS -> { long2 = 2.5; }
            case SAVANNA -> { yard = 2.5; aisle = 0; }
            default -> { }
        }
        switch (pick(350, "row", at(row, 9, 7), "aisle", at(aisle, 11, 11), "yard", at(yard, 13, 13), "loft", at(l.flat ? 0 : long2, 9, 10))) {
            case "aisle" -> aisle();
            case "yard" -> stableYard();
            case "loft" -> stableLoft();
            default -> row();
        }
    }

    private String mount() { return dry() ? k.pick("donkey", "horse", "goat") : k.pick("horse", "horse", "donkey", "cow"); }

    private int beasts;

    /** Stalls along a wall: hay at the wall, partitions, gates to the way before them. {@code deep}: cells from the wall to the gates. */
    private void stalls(Room r, Face a, int deep, int bay) {
        java.util.List<Runnable> set = new java.util.ArrayList<>();
        for (int i = 1; i < a.n - 1; i++) {
            boolean post = (i - 1) % bay == bay - 1;
            for (int o = 1; o <= deep; o++) {
                int x = a.px(i, -o), z = a.pz(i, -o);
                if (!r.has(x, z) || !k.free(x, 0, z)) continue;
                r.take(x, z);
                if (post) { a.set(i, 0, -o, o == deep ? l.post : l.board); a.set(i, 1, -o, o == deep ? l.post : l.fence); }
                else if (o == deep) a.set(i, 0, -o, facing(l.gate, Direction.NORTH));
                else if (o == 1 && (i - 1) % bay == 0) a.set(i, 0, -o, hay(Direction.Axis.X));
                else if (o == 1 && (i - 1) % bay == 1 && beasts < 2) { beasts++; int c = i; String m = mount(); set.add(() -> k.stall(a, c, c - 1, deep, m)); }
            }
        }
        set.forEach(Runnable::run);
    }

    /** A groom's corner: trough, saddle rack, someone at work. */
    private void groom(Room r) {
        for (Direction q : Frame.SIDES) { int[] at = r.wallSpot(q); if (at != null && r.job(at[0], at[1], facing(B("loom"), q.getOpposite()), "shepherd")) break; }
        for (Direction q : Frame.SIDES) { int[] at = r.wallSpot(q); if (at != null && r.use(at[0], at[1], Mass.water(3))) break; }
        r.anywhere(Inside.barrel());
    }

    /** Stalls behind a roofed walk along the front, a hayloft over them. */
    private void row() {
        Box b = new Box(1, 1, w - 2, d - 2);
        Wing g = m.add(b, k.roll(351) < 0.4 ? 3 : 4, wall == Wall.WEAVE || wall == Wall.LATTICE ? Wall.BOARDS : wall).open(Direction.NORTH).roof(b, true, sh.ends()).floor(m.work());
        g.windows = false;
        m.pillars = l.t == Tradition.COAST && k.roll(352) < 0.5;
        if (d < 9 && !l.flat && k.roll(353) < 0.5) g.pent(Direction.NORTH);
        m.build();
        Face a = g.face(Direction.SOUTH);
        for (Direction q : new Direction[]{Direction.EAST, Direction.SOUTH, Direction.WEST}) { Face s = g.face(q); for (int i = 2; i < s.n - 1; i += 3) s.set(i, 2, 0, l.fence); }
        Room r = m.floor(g);
        stalls(r, a, Math.max(3, d - 7), 3);
        groom(r);
        m.lights(g, r);
        if (g.ceiling || l.flat) for (int i = 2; i < a.n - 1; i += 6) if (a.free(i, g.high - 1, -2)) a.set(i, g.high - 1, -2, hanging(B("lantern")));
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** Stalls on both sides of a middle way from gable to gable. */
    private void aisle() {
        Box b = new Box(1, 1, w - 2, d - 2);
        Wing g = m.add(b, 4, wall == Wall.WEAVE || wall == Wall.LATTICE ? Wall.BOARDS : wall).roof(b, false, sh.ends()).floor(m.work());
        g.windows = false;
        m.build();
        slits(g);
        gates(g, Direction.NORTH, 1);
        if (k.roll(354) < 0.6) gates(g, Direction.SOUTH, 1);
        hoist(g);
        Room r = m.floor(g);
        for (int z = b.z0() + 1; z < b.z1(); z++) for (int x = w / 2 - 1; x <= w / 2 + (w % 2 == 0 ? 0 : 1); x++) r.keep(x, z);
        int deep = w / 2 - 3;
        java.util.List<Runnable> set = new java.util.ArrayList<>();
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) {
            Face a = g.face(q);
            for (int i = 1; i < a.n - 1; i++) {
                int e = q == Direction.EAST ? i : a.n - 1 - i;   // counted from the front on both sides
                boolean post = e % 3 == 0;
                if (e > (a.n - 2) / 3 * 3) continue;
                for (int o = 1; o <= deep; o++) {
                    int x = a.px(i, -o), z = a.pz(i, -o);
                    if (!r.has(x, z)) continue;
                    r.take(x, z);
                    if (post) { a.set(i, 0, -o, o == deep ? l.post : l.board); a.set(i, 1, -o, o == deep ? l.post : l.fence); }
                    else if (o == deep) a.set(i, 0, -o, facing(l.gate, Direction.NORTH));
                    else if (o == 1 && e % 3 == 1) a.set(i, 0, -o, hay(Direction.Axis.X));
                    else if (o == 1 && beasts < 2 && e % 3 == 2) { beasts++; int c = i, hay = q == Direction.EAST ? i - 1 : i + 1; String m = mount(); set.add(() -> k.stall(a, c, hay, deep, m)); }
                }
            }
        }
        set.forEach(Runnable::run);
        groom(r);
        in.lamps(r);
    }

    /** Stalls in an open range, a room for tack and groom, a yard between. */
    private void stableYard() {
        Plan p = m.choose(300, Plan.BAY, 0, Plan.GABLE, 0, Plan.LEAN, 0, Plan.PORCH, 0, Plan.HALL, 0, Plan.TEE, 0, Plan.TALL, 0, Plan.SHED, 0);
        if (p == Plan.BAY) p = Plan.ELL;
        m.lay(p, wall == Wall.WEAVE || wall == Wall.LATTICE ? Wall.BOARDS : wall, low, w > 16 ? 6 : 5, 4);
        Room r = m.floor(m.shop);
        Face a = m.shop.face(m.back);
        stalls(r, a, Math.max(2, Math.min(3, (m.back.getAxis() == Direction.Axis.Z ? r.nz : r.nx) - 1)), 3);
        m.lights(m.shop, r);
        Room o = m.ground(m.court);
        groom(o);
        cart(o, w > 15);
        Room q = in.room(m.room.inner(), 0, m.room.high);
        in.stores(q);
        if (m.store != null) { Room s = m.floor(m.store); s.anywhere(hay(Direction.Axis.X)); s.anywhere(hay(Direction.Axis.Z)); s.anywhere(Inside.barrel()); in.lamps(s); }
    }

    /** Stalls below, and above them a loft that stands out over the front on posts, with a door for the hay. */
    private void stableLoft() {
        Box b = new Box(1, 3, w - 2, d - 2), up = new Box(1, 1, w - 2, d - 2);
        Wing g = m.add(b, 3, low).under().floor(m.work());
        g.windows = g.ceiling = false;
        m.build();
        Wall over = l.single == Wall.TURF || l.single == Wall.STONE ? Wall.BOARDS : l.single == Wall.LATTICE ? Wall.BOARDS : l.single;
        for (int x = up.x0(); x <= up.x1(); x++) for (int z = up.z0(); z <= up.z1(); z++) k.set(x, 3, z, z == up.z0() || z == up.z1() ? Frame.log(l.post, Direction.Axis.X) : x == up.x0() || x == up.x1() ? Frame.log(l.post, Direction.Axis.Z) : l.board);
        for (int i : Frame.posts(up.w(), 4)) { k.set(up.x0() + i, 0, 1, l.p.dressed()); for (int y = 1; y < 3; y++) k.set(up.x0() + i, y, 1, l.post); }
        f.hollow(up, 4, 6);
        sh.storey(up, java.util.List.of(up), 4, 5, over, false);
        for (Direction q : Frame.SIDES) sh.plate(f.face(up, q), 6, over);
        boolean wide = up.w() >= up.d();
        sh.roof(up, 7, wide, k.roll(355) < l.hip, 1, false);
        Face n = f.face(up, Direction.NORTH);
        int c = n.n / 2;
        for (int y = 4; y < 6; y++) n.set(c, y, 0, Kit.shutter(l.trap, Direction.NORTH));
        for (int i = 2; i < n.n - 1; i += 3) if (i != c) n.set(i, 5, 0, l.fence);
        // a ladder, a way of one block to the loading door, all else full of hay
        int wx = w - 3;
        for (int x = up.x0() + 1; x < up.x1(); x++) for (int z = up.z0() + 1; z < up.z1(); z++) {
            if (x == wx && z <= d - 3 || z == up.z0() + 1 && x >= up.x0() + c - 0 && x <= wx) continue;
            for (int y = 0; y < (Math.abs(z - d / 2) > 1 && x < wx - 1 && z > 3 && k.h(x, 3, z) < 0.6 ? 2 : 1); y++) k.set(x, 4 + y, z, hay(Direction.Axis.X));
        }
        for (int x = up.x0() + 1; x < up.x1(); x++) k.set(x, 6, d / 2, Frame.log(l.post, Direction.Axis.X));
        for (int x = wx; x > up.x0() + 1; x -= 5) k.set(x, 5, d / 2, hanging(B("lantern")));
        int lx = w - 3, lz = d - 3;
        for (int y = 0; y < 5; y++) k.set(lx, y, lz, facing(B("ladder"), Direction.NORTH));
        Face a = g.face(Direction.NORTH);
        m.wide(a, low, a.n / 2 - 1, a.n / 2 + (a.n % 2 == 0 ? 0 : 1), 3, false);
        for (int i = 2; i < a.n - 1; i++) if (Math.abs(i - a.n / 2) > 2 && i % 2 == 0) a.set(i, 1, 0, l.fence);
        Room r = m.floor(g);
        r.take(lx, lz);
        r.keep(lx, lz - 1);
        r.keep(lx - 1, lz - 1);
        stalls(r, new Bounded(g.face(Direction.SOUTH)).upTo(5), Math.max(2, Math.min(3, r.nz - 2)), 3);
        groom(r);
        in.lamps(r);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** A side without its last cells, where a ladder stands. */
    private final class Bounded {
        private final Face a;

        Bounded(Face a) { this.a = a; }

        Face upTo(int left) {   // the south side counts from the east: leave the first cells
            return f.new Face(a.px(left - 1, 0), a.pz(left - 1, 0), Math.max(3, a.n - left + 1), a.out);
        }
    }

    // ================================================================================================= cart sheds

    private void carts() {
        for (int x = 0; x < w; x++) for (int z = 1; z < d; z++) k.set(x, -1, z, B(k.h(x, 2, z) < 0.5 ? "coarse_dirt" : "gravel"));
        Box b = new Box(1, 1, w - 2, d - 2);
        String form = pick(360, "pent", 1.5, "ridge", at(1.5, 8, 6), "gable", w <= 9 ? 1.5 : 0.2, "pillars", l.t == Tradition.COAST || l.t == Tradition.INLAND || l.t == Tradition.DESERT ? 2 : 0.3);
        if (form.equals("pent") || d < 6) b = new Box(w > 6 ? 1 : 0, 1, w - (w > 6 ? 2 : 1), d - (d > 6 ? 2 : 1));
        boolean gable = form.equals("gable");
        Wing g = m.add(b, form.equals("pent") || k.roll(361) < 0.6 ? 3 : 4, k.roll(362) < 0.4 ? low : Mass.timber(wall) && wall != Wall.LATTICE ? wall : low).open(Direction.NORTH).roof(b, !gable, sh.ends()).floor(f.mix("coarse_dirt", "gravel", 45));
        g.windows = g.ceiling = false;
        m.pillars = form.equals("pillars");
        if (form.equals("pent") && !l.flat) g.pent(Direction.NORTH);
        if (k.roll(363) < 0.4) g.open(k.roll(364) < 0.5 ? Direction.EAST : Direction.WEST);
        g.bay = 4;
        m.build();
        Room r = m.floor(g);
        cart(r, d > 8);
        if (w > 10) cart(r, false);
        stackWood(r);
        r.anywhere(Inside.barrel());
        m.lights(g, r);
        k.doorAt(2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** Split wood stacked at the back. */
    private void stackWood(Room r) {
        int[] at = r.wallSpot(Direction.SOUTH);
        if (at == null) return;
        BlockState wood = Frame.log(B(l.p.wood().equals("bamboo") ? "oak_log" : l.p.wood() + "_log"), Direction.Axis.Z);
        for (int j = 0; j < 2; j++) if (r.put(at[0] + j, at[1], wood)) k.set(at[0] + j, 1, at[1], wood);
    }
}
