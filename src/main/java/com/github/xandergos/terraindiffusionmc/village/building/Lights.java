package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import com.github.xandergos.terraindiffusionmc.village.building.Tower.Cap;
import com.github.xandergos.terraindiffusionmc.village.building.Tower.Make;
import com.github.xandergos.terraindiffusionmc.village.building.Tower.Skin;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Lights for ships: the {@link Tower} on a headland with its keeper's house some way behind it, the tower on a rock with its rooms
 * one above the other, the light on the round head of a harbour mole, the beacon fire of a poor coast, and the landing below them.
 * None of them has a levelled plot: towers, houses, walls and paths stand on the natural ground, each at its own height.
 */
final class Lights {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Yard yard;

    private Lights(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.yard = new Yard(sh);
        this.foot = l.weathered(Stonework.Use.DRESSED, Stonework.Form.FULL, 0);
        this.step = l.p.dressedStairs();
        this.tread = l.p.dressed();
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Lights b = new Lights(new Kit(s, c));
        switch (s.type()) {
            case HARBOUR_LIGHT -> b.harbour();
            case ROCK_LIGHT -> b.rock();
            case BEACON -> { if (s.variant() == 0) b.cairn(); else if (s.variant() == 1) b.fireFrame(); else b.oldBeacon(); }
            case LANDING -> { if (s.variant() == 0) b.quay(); else b.slip(); }
            default -> { switch (s.variant()) { case 4 -> b.cliffLight(); case 5 -> b.ridgeLight(); case 6 -> b.successor(); default -> b.station(); } }
        }
        b.k.flush();
    }

    private final Paint foot;
    private final BlockState step, tread;

    // ================================================================================================= which tower

    /** Fall of the ground over the plot: a low shore or a cliff. */
    private static int fall(BuildingSite s) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int z = 0; z < s.depth(); z += 3) for (int x = 0; x < s.width(); x += 3) { int g = s.terrain(x, z); lo = Math.min(lo, g); hi = Math.max(hi, g); }
        return hi - lo;
    }

    /** Width of the squares of the world within which lights share a day mark, in blocks. */
    private static final int CELL = 4096;

    /**
     * The day mark of a place, 0 to 24: five faces times five colours of the cap. Squares side by side get other faces, and within five
     * squares, some 20 000 blocks, no two marks are the same, so that a sailor never takes one light for its neighbour.
     */
    static int mark(int x, int z) {
        int a = Math.floorDiv(x, CELL), b = Math.floorDiv(z, CELL);
        return 5 * Math.floorMod(a + 2 * b, 5) + Math.floorMod(a + 3 * b, 5);
    }

    private int mark() { return k.s.light() % 1000 >= 100 ? k.s.light() / 100 % 10 - 1 : mark(k.worldX(k.w / 2, k.d / 2), k.worldZ(k.w / 2, k.d / 2)); }

    /** Height of the lantern's floor above the tower's floor as the site asks for it, 0 where the tower may choose. */
    private int asked() { return k.s.light() % 100; }

    /** The face of a day mark: bands are for low shores, where nothing else tells one light from the next, boards for the wooded north. */
    private Skin skin() {
        Tradition t = k.s.palette().tradition();
        Province rock = k.s.palette().rock();
        Skin[] s = t == Tradition.BOREAL || t == Tradition.NORTH_COAST ? new Skin[]{Skin.BOARDS, Skin.RED_BOARDS, Skin.WHITE, Skin.SHINGLES, Skin.STONE}
                : k.s.palette().arid() ? new Skin[]{Skin.WHITE, Skin.CLAY, Skin.HALF, Skin.BELT, rock == Province.SANDSTONE ? Skin.STONE : Skin.OCHRE}
                : fall(k.s) < 9 ? new Skin[]{Skin.WHITE, Skin.RED_BANDS, rock == Province.SOFT_SEDIMENT ? Skin.BRICK : Skin.STONE, Skin.BLACK_BANDS, Skin.HALF}
                : new Skin[]{Skin.WHITE, Skin.STONE, Skin.HALF, rock == Province.SANDSTONE ? Skin.BRICK : Skin.OCHRE, Skin.BELT};
        return s[mark() / 5];
    }

    private static boolean wooden(Skin q) { return q == Skin.BOARDS || q == Skin.RED_BOARDS || q == Skin.SHINGLES; }

    private Cap cap() { double c = k.roll(154); return c < 0.4 ? Cap.CONE : c < 0.8 || k.s.type() == BuildingType.HARBOUR_LIGHT || asked() > 0 && asked() < 24 ? Cap.DOME : Cap.SPIRE; }   // a spire would weigh a short tower down

    /**
     * The tower by its height, the lie of the land, the wealth of the place and the seed: 4.5 to 6 times as high as wide at the foot on a
     * low shore, 3 to 4 times on a cliff. Wooden ones are hexagons or octagons and stay low, dry countries build drums with a cupola,
     * rich ports on soft ground an iron frame.
     */
    private Tower tower() {
        boolean mole = k.s.type() == BuildingType.HARBOUR_LIGHT, low = fall(k.s) < 9, arid = k.s.palette().arid();
        int v = k.s.variant(), colour = mark() % 5, high = asked();
        Skin q = skin();
        if (mole && v == 1) return new Tower(sh, wooden(q) ? Make.EIGHT : Make.ROUND, 4, 3, high > 0 ? Math.max(7, Math.min(14, high)) : 8 + (int) (3 * k.roll(150)), q == Skin.STONE || q == Skin.BOARDS || q == Skin.RED_BOARDS ? q : Skin.WHITE, cap() == Cap.CONE ? Cap.CONE : Cap.DOME, colour % 3);
        if (mole && v == 2) q = wooden(q) ? q : Skin.BOARDS;
        double slim = mole ? 2.2 + 0.7 * k.roll(150) : low ? 4.6 + 1.1 * k.roll(150) : 3.1 + 0.8 * k.roll(150);
        int r0;
        if (mole) { r0 = 3; high = high > 0 ? Math.max(9, Math.min(26, high)) : (int) Math.round(slim * 7 * (v == 0 ? 1 : 0.72)); }
        else if (high > 0) { r0 = Math.max(3, Math.min(5, (int) Math.round((high / slim - 1) / 2))); high = Math.max(14, Math.min(60, high)); }
        else { r0 = 3 + (int) (3 * k.roll(157)); high = (int) Math.round(slim * (2 * r0 + 1)); }
        double form = k.roll(153);
        if (!mole && arid && high <= 26 && form < 0.75) return new Tower(sh, Make.DRUM, high > 18 || r0 > 3 ? 4 : 3, high > 18 ? 3 : r0 > 3 ? 4 : 3, high, q, Cap.CUPOLA, colour);
        if (!mole && (k.s.light() >= 1000 || high >= 26 && k.s.light() == 0 && form < 0.3 && !wooden(q) && k.s.palette().rock() == Province.SOFT_SEDIMENT)) return new Tower(sh, Make.FRAME, high > 40 ? 9 : high > 32 ? 8 : 7, 3, high, Skin.WHITE, cap(), colour);
        if (!mole && wooden(q)) { if (high <= 26) return new Tower(sh, form < 0.7 ? Make.SIX : Make.EIGHT, high > 16 ? 5 : 4, 3, high, q, cap(), colour); high = Math.min(high, 34); r0 = Math.max(4, r0); }
        boolean eight = wooden(q) || form < (q == Skin.BRICK ? 0.6 : 0.2);
        int r1 = r0 == 5 || r0 == 4 && k.roll(156) < 0.5 ? 3 : 2;
        return new Tower(sh, eight ? Make.EIGHT : Make.ROUND, r0, r1, high, q, cap(), colour);
    }

    // ================================================================================================= ground

    /** Rock of the shore. */
    private BlockState rock(int x, int y, int z) {
        double q = Stonework.patch(k.worldX(x, z), y, k.worldZ(x, z), 3, 3, 41), h = Stonework.hash(k.worldX(x, z), y, k.worldZ(x, z), 42);
        return switch (l.p.rock()) {
            case LIMESTONE -> B(q < 0.5 ? "calcite" : q < 0.8 ? "diorite" : "stone");
            case SANDSTONE -> B(l.p.stone().equals("red_sandstone") ? "red_sandstone" : q < 0.6 ? "sandstone" : "smooth_sandstone");
            case VOLCANIC -> B(q < 0.5 ? "tuff" : q < 0.8 ? "blackstone" : "cobbled_deepslate");
            case GRANITE -> B(q < 0.45 ? "granite" : q < 0.8 ? "andesite" : "stone");
            default -> B(q < 0.4 ? "stone" : q < 0.7 ? "andesite" : h < 0.3 && l.p.wet() > 0.4 ? "mossy_cobblestone" : "cobblestone");
        };
    }

    /** Boulders and loose stones round a foot, thickest at the foot and towards the sea, thinning out into the sand or the rock. */
    private void boulders(int cx, int cz, double in, double out, int n) {
        for (int i = 0; i < n; i++) {
            double t = 2 * Math.PI * k.h(i, 71, 0), q = k.h(i, 72, 0), rr = in + (out - in) * q * q;
            double bx = cx + rr * Math.cos(t), bz = cz + rr * Math.sin(t), a = 0.7 + 1.9 * Math.pow(k.h(i, 73, 0), 2) * (Math.sin(t) > -0.3 ? 1 : 0.6), b = a * (0.75 + 0.5 * k.h(i, 74, 0)), up = a * (0.5 + 0.5 * k.h(i, 75, 0));
            int g0 = k.ground((int) Math.floor(bx), (int) Math.floor(bz));
            for (int x = (int) Math.floor(bx - a); x <= bx + a; x++) for (int z = (int) Math.floor(bz - b); z <= bz + b; z++) {
                double e = (x + 0.5 - bx) * (x + 0.5 - bx) / (a * a) + (z + 0.5 - bz) * (z + 0.5 - bz) / (b * b);
                int g = k.ground(x, z);
                if (e > 1 || x < 0 || z < 0 || x >= k.w || z >= k.d || k.drawn(x, g - 1, z) || k.drawn(x, g, z) || weak.contains(1000 * x + z) || Math.abs(g - g0) > 2) continue;
                double h = g0 + up * Math.sqrt(1 - e);
                int to = (int) Math.floor(h);
                for (int y = g - 1; y < to; y++) k.set(x, y, z, rock(x, y, z));
                if (h - to > 0.45 && to >= g && a > 0.9) k.set(x, to, z, l.p.rubbleSlab());
            }
        }
    }

    /** Levels a rectangle for a house at row 0: earth and rough stone below, open above. */
    private void level(int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            int g = k.ground(x, z);
            boolean edge = x == x0 || z == z0 || x == x1 || z == z1;
            for (int y = Math.max(-30, g - 1); y < -1; y++) k.set(x, y, z, edge ? l.stone.at(x, y, z) : B("dirt"));
            if (g != 0) k.set(x, -1, z, B("grass_block"));
            for (int y = 0; y <= g; y++) k.set(x, y, z, Frame.AIR);
        }
    }

    /** A path over the natural ground from corner to corner; where the ground is steeper than a stair it is dug in or banked up. */
    private void trail(int level, int[]... p) {
        List<int[]> c = new ArrayList<>();
        for (int i = 0; i + 1 < p.length; i++) {
            int x = p[i][0], z = p[i][1], tx = p[i + 1][0], tz = p[i + 1][1], n = Math.abs(tx - x) + Math.abs(tz - z), sx = 0, sz = 0;
            for (int j = 0; j < n; j++) {
                c.add(new int[]{x, z});
                boolean along = tx == x || tz != z && Math.abs(sz + 1) * Math.abs(tx - p[i][0]) <= Math.abs(sx + 1) * Math.abs(tz - p[i][1]);
                if (along) { z += Integer.signum(tz - z); sz++; } else { x += Integer.signum(tx - x); sx++; }
            }
        }
        c.add(p[p.length - 1]);
        int y = level;
        for (int i = 0; i < c.size(); i++) {
            int x = c.get(i)[0], z = c.get(i)[1], g = k.ground(x, z), to = i == 0 ? level : Math.max(y - 1, Math.min(y + 1, g));
            Direction go = i == 0 ? null : Tower.toward(c.get(i - 1), c.get(i));
            if (i > 0 && to != y) {
                int[] b = to > y ? c.get(i - 1) : c.get(i);
                int low = Math.min(y, to);
                if (k.free(b[0], low, b[1])) k.set(b[0], low, b[1], stair(l.p.rubbleStairs(), to > y ? go : go.getOpposite(), false));
            }
            y = to;
            pave(x, y, z);
            if (go != null && k.h(x, 5, z) < 0.6) { Direction s = go.getClockWise(); if (Math.abs(k.ground(x + s.getStepX(), z + s.getStepZ()) - y) < 1) pave(x + s.getStepX(), y, z + s.getStepZ()); }
        }
    }

    private void pave(int x, int y, int z) {
        if (k.drawn(x, y - 1, z) && !k.at(x, y - 1, z).is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)) return;
        double q = Stonework.patch(k.worldX(x, z), 0, k.worldZ(x, z), 3, 1, 43);
        int g = k.ground(x, z);
        for (int j = Math.max(-30, g - 1); j < y - 1; j++) k.set(x, j, z, l.stone.at(x, j, z));
        k.set(x, y - 1, z, q < 0.4 ? l.p.rubble() : q < 0.7 ? B("gravel") : B(l.p.arid() ? "coarse_dirt" : "dirt_path"));
        for (int j = y; j <= Math.max(y + 1, g); j++) if (j > y || !(k.at(x, j, z).getBlock() instanceof net.minecraft.world.level.block.StairBlock)) k.set(x, j, z, Frame.AIR);
    }

    /** A dry stone wall from point to point on the natural ground, one block high and two where the wind stands on it, broken here and there. */
    private void dyke(double[]... p) {
        for (int i = 0; i + 1 < p.length; i++) {
            double dx = p[i + 1][0] - p[i][0], dz = p[i + 1][1] - p[i][1];
            int n = (int) Math.ceil(2.5 * Math.hypot(dx, dz)), lx = Integer.MIN_VALUE, lz = 0;
            for (int j = 0; j <= n; j++) {
                int x = (int) Math.floor(p[i][0] + dx * j / n), z = (int) Math.floor(p[i][1] + dz * j / n);
                if (x == lx && z == lz) continue;
                if (lx != Integer.MIN_VALUE && x != lx && z != lz) course(x, lz);
                course(x, z);
                lx = x;
                lz = z;
            }
        }
    }

    /** Cells of a dry wall that fall first: nothing else is put there. */
    private final java.util.Set<Integer> weak = new java.util.HashSet<>();

    private void course(int x, int z) {
        int y = k.ground(x, z);
        if (x < 0 || z < 0 || x >= k.w || z >= k.d || k.drawn(x, y - 1, z) || k.drawn(x, y, z)) return;
        double q = Stonework.patch(k.worldX(x, z), 0, k.worldZ(x, z), 4, 1, 44);
        if (q < 0.2) weak.add(1000 * x + z);
        if (l.repair < 2 && q < 0.2) return;
        int high = q > 0.6 ? 2 : 1;
        k.apart(155, () -> {   // a neglected one has gaps
            for (int j = -1; j < high; j++) k.set(x, y + j, z, l.stone.at(x, Math.max(y + j, 1), z));
            if (q > 0.35 && q < 0.6 || q > 0.8) k.set(x, y + high, z, l.p.rubbleSlab());
        });
    }

    /** A low wall along the edge of a cliff. */
    private void parapet(int z0, int level) {
        for (int z = Math.max(1, z0); z < k.d - 1; z++) for (int x = 1; x < k.w - 1; x++) {
            int g = k.ground(x, z);
            if (g < level - 6 || k.drawn(x, g, z) || k.drawn(x, g - 1, z)) continue;
            int lo = Math.min(Math.min(k.ground(x - 1, z), k.ground(x + 1, z)), Math.min(k.ground(x, z - 1), k.ground(x, z + 1)));
            int xx = x, zz = z;
            if (lo <= g - 4 && k.h(x, 8, z) >= (l.repair < 2 ? 0.3 : 0.06)) k.apart(156, () -> k.set(xx, g, zz, l.p.rubbleWall()));
        }
    }

    // ================================================================================================= the station

    /**
     * A light and those who keep it: the tower free at the seaward end of the plot, the house 6 to 14 blocks behind it on the lee side,
     * with a path from one to the other over the natural ground, or a low roofed passage; oil store, garden behind an uneven wall on the
     * weather side, well or cistern, washing line, flagpole or fog bell. Variant 1 has a long house for two families, 2 the passage, 3 no house.
     */
    private void station() {
        int w = k.w, d = k.d, v = k.s.variant();
        Tower t = tower();
        int r = t.reach(), tz = d - 3 - r;
        boolean left = k.roll(155) < 0.5;   // the house stands on the right, path and tower to the left of it
        if (v == 3) {
            int c = w / 2, base = base(t, c, tz - 1);
            t.draw(c, tz - 1, base, Direction.NORTH);
            trail(0, new int[]{c, 0}, new int[]{c, Math.max(1, foot(c, tz - 1 - t.r0))});
            k.doorAt(c, -1, BuildingCatalogue.DOOR_FRONT);
            boulders(c, tz - 1, r - 0.5, r + 4, 26);
            parapet(tz - r, base);
            return;
        }
        int hw = v == 1 ? 17 : 10, hd = 9, hx = left ? w - 1 - hw : 1, hz = 2;
        level(hx - 1, hz - 1, hx + hw, hz + hd);
        int[] door = {hx + hw / 2, hz};
        Direction face = v == 2 ? Direction.SOUTH : Direction.NORTH;
        k.view(hx, hz, hw, hd, face, () -> {
            Low.part(sh);
            for (int[] q : k.doors) if (q[1] == 0) { door[0] = k.plotX(q[0], q[2]); door[1] = k.plotZ(q[0], q[2]); break; }
        });
        k.stage(30);
        int cx = v == 2 ? Math.max(r + 1, Math.min(w - 2 - r, door[0])) : left ? r + 2 : w - 3 - r, gate = v == 2 ? left ? 2 : w - 3 : left ? Math.max(3, hx - 5) : Math.min(w - 4, hx + hw + 4);
        int base = v == 2 && Math.abs(base(t, cx, tz) - 1) < 5 ? 1 : base(t, cx, tz);
        t.draw(cx, tz, base, Direction.NORTH);
        k.doorAt(gate, -1, BuildingCatalogue.DOOR_FRONT);
        int end = foot(cx, tz - t.r0), mid = hz + hd + 2;
        if (v == 2) {
            passage(door[0], door[1] + 1, cx, tz - t.r0 - 1, base);
            trail(0, new int[]{gate, 0}, new int[]{gate, hz + hd + 1}, new int[]{door[0] + (gate < door[0] ? -2 : 2), hz + hd + 1});
        } else {
            trail(0, new int[]{gate, 0}, new int[]{gate, mid}, new int[]{cx, Math.max(mid + 1, end - 3)}, new int[]{cx, end});
            trail(0, new int[]{gate, 1}, new int[]{door[0], 1});
            if (door[1] - 1 > 1) trail(0, new int[]{door[0], 1}, new int[]{door[0], door[1] - 1});
        }
        // ---- the oil store by itself, away from the fires
        int ox = v == 2 ? left ? w - 6 : 1 : left ? 0 : w - 5, oz = mid + (v == 2 ? 1 : 0), og = Math.max(-12, Math.min(12, k.ground(ox + 2, oz + 2)));
        boolean room = oz + 5 < tz - t.r0 - 2 && (v == 2 || Math.abs(gate - (left ? 4 : w - 5)) > 0);
        if (room) k.lift(og, () -> { level(ox, oz, ox + 4, oz + 4); k.view(ox, oz, 5, 5, v == 2 == left ? Direction.WEST : Direction.EAST, this::store); });
        // ---- garden in the lee of the house, its wall on the weather side only
        int gx0 = left ? hx + (v == 2 ? 0 : 1) : v == 2 ? hx + 1 : hx, gx1 = gx0 + (v == 1 ? 14 : 8), gz = hz + hd + 2, gz1 = Math.min(gz + 6, tz - r - 1);
        if (v == 2) { gx0 = left ? 1 : door[0] + 3; gx1 = left ? door[0] - 3 : w - 2; if (gx1 - gx0 > 8) { if (left) gx0 = gx1 - 8; else gx1 = gx0 + 8; } gz++; }
        if (gz1 - gz >= 3 && gx1 - gx0 >= 4) {
            double j1 = 1.5 * k.roll(170), j2 = 1.5 * k.roll(171), j3 = 1.8 * k.roll(172), j4 = 1.6 * k.roll(173);
            double a = left != (v == 2) ? gx1 + 1.2 : gx0 - 0.8, o = left != (v == 2) ? gx0 : gx1 + 0.5, s = Math.signum(a - o);
            dyke(new double[]{a - s * j1, gz - 1}, new double[]{a + s * 0.5 * j2, gz + 2.4}, new double[]{a - s * j3, gz1 + 0.4}, new double[]{(a + o) / 2, gz1 + 1.2 + 0.8 * j4}, new double[]{o + s * 0.5 * j1, gz1 + 0.2 + 0.4 * j2});
            bed(Math.min(gx0, gx1) + 2, gz + 1, gx1 - 3, Math.min(gz + 3, gz1 - 1));
            if (gz1 - gz > 4) line(gx0 + 2, gx0 + 5, gz1 - 1);
        }
        int qx = left ? w - 4 : 1, qz = tz - r - 2;
        if (v != 2 && k.roll(158) < 0.5) cistern(left ? hx - 4 > gate ? hx - 4 : w - 4 : hx + hw + 1 < gate - 3 ? hx + hw + 1 : 1, hz + hd + 1);
        if (k.roll(156) < 0.5) flag(qx, qz); else bell(qx + 1, qz);
        boulders(cx, tz, r - 0.5, r + 4, 26);
        parapet(tz - r, base);
    }

    /** A bed of vegetables where the ground is nearly level: it is dug even, a step up or down at its edge. */
    private void bed(int x0, int z0, int x1, int z1) {
        int lo = 99, hi = -99;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) { int g = k.ground(x, z); lo = Math.min(lo, g); hi = Math.max(hi, g); }
        if (hi - lo > 2 || lo < -20) return;
        int at = (lo + hi + 1) / 2;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            if (k.drawn(x, at - 1, z) || k.drawn(x, at, z)) continue;
            for (int y = k.ground(x, z) - 1; y < at - 1; y++) k.set(x, y, z, B("dirt"));
            for (int y = at; y <= hi; y++) k.set(x, y, z, Frame.AIR);
        }
        k.lift(at, () -> yard.bed(x0, z0, x1, z1));
    }

    /** A washing line between two posts that stand equally high. */
    private void line(int x0, int x1, int z) {
        int g = k.ground(x0, z);
        if (g != k.ground(x1, z) || g < -20) return;
        for (int x = x0; x <= x1; x++) if (k.ground(x, z) > g || k.drawn(x, g - 1, z)) return;
        k.lift(g, () -> yard.line(x0, x1, z));
    }

    /** Row of the tower's floor: two courses of the plinth above the ground before its door, one above the highest ground under it. */
    private int base(Tower t, int cx, int cz) {
        int hi = Integer.MIN_VALUE;
        for (int x = -t.r0; x <= t.r0; x++) for (int z = -t.r0; z <= t.r0; z++) if (t.in(Tower.full(t.r0), x, z)) hi = Math.max(hi, k.ground(cx + x, cz + z));
        return Math.max(k.ground(cx, cz - t.r0 - 4) + 2, hi + 1);
    }

    /** The last cell of a path before the steps of a tower whose face is at row {@code z}: where the ground is free again. */
    private int foot(int x, int z) {
        int e = z - 1;
        while (e > 1 && k.drawn(x, k.ground(x, e) - 1, e)) e--;
        return e;
    }

    /** One room for oil, wicks and paint. */
    private void store() {
        Box b = new Box(0, 1, 4, 4);
        sh.simple(b, 3, l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.STONE, false, true, 0, false, true);
        sh.door(f.face(b, Direction.NORTH), 2, false);
        Room r = new Inside(sh).room(b.grow(-1), 0, 3);
        r.put(1, 3, Inside.barrel());
        r.put(3, 3, Inside.barrel());
        r.lamp();
    }

    /** A low roofed passage from the house door to the tower door, a door of its own to the yard at the house end. */
    private void passage(int x0, int z0, int x1, int z1, int base) {
        BlockState roof = l.p.dressedSlab();
        int x = x0, turn = (z0 + z1) / 2;
        for (int z = z0; z <= z1; z++) {
            int y = z1 - z < base ? base - (z1 - z) : 0, high = z1 - z > 0 && z1 - z <= base ? 4 : 3;   // more air over the steps
            int from = x, to = z == turn ? x1 : x;
            for (int i = Math.min(from, to) - 1; i <= Math.max(from, to) + 1; i++) {
                boolean in = i >= Math.min(from, to) && i <= Math.max(from, to);
                for (int j = Math.max(-30, Math.min(-1, k.ground(i, z) - 2)); j < y; j++) k.set(i, j, z, j == y - 1 && in ? tread : l.stone.at(i, j, z));
                for (int j = y; j < y + high; j++) if (in || !(k.drawn(i, j, z) && k.free(i, j, z) && passed(i, z, x0, x1, turn))) k.set(i, j, z, in ? Frame.AIR : j == y + 1 && (z - z0) % 4 == 3 && z != turn ? l.pane : l.stone.at(i, j, z));
                k.set(i, y + high, z, in ? tread : roof);
                for (int j = y + high + 1; j < k.ground(i, z) + 1; j++) k.set(i, j, z, Frame.AIR);
            }
            if (y > 0 && y < base) k.set(x, y - 1, z, tread);
            if (z1 - z <= base && z1 - z > 0) k.set(z >= turn ? x1 : x, y, z, stair(step, Direction.SOUTH, false));
            if ((z - z0) % 5 == 2 && z1 - z > base) k.set(z >= turn ? x1 : x, y + 2, z, hanging(B("lantern")));
            x = to;
        }
        int s = x1 >= x0 ? -1 : 1;
        f.door(f.new Face(x0 + s, z0, 1, s < 0 ? Direction.WEST : Direction.EAST), 0, 0, l.door, false);
        k.set(x0 + s, 2, z0, tread);
        for (int y = 0; y < 2; y++) k.set(x0 + 2 * s, y, z0, Frame.AIR);
    }

    private boolean passed(int x, int z, int x0, int x1, int turn) { return z != turn && x == (z < turn ? x0 : x1); }

    /** Rain water from the roofs in a stone tank. */
    private void cistern(int x, int z) {
        int y = k.ground(x + 1, z + 1);
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) for (int b = k.ground(x + i, z + j) - 1; b < y; b++) k.set(x + i, b, z + j, l.stone.at(x + i, b, z + j));
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
            boolean mid = i == 1 && j == 1;
            k.set(x + i, y, z + j, mid ? B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3) : l.p.dressed());
            if (!mid) k.set(x + i, y + 1, z + j, l.p.dressedSlab());
        }
    }

    // ================================================================================================= the light at a harbour mouth

    /** Whether the bottom of a column lies under water when its top is at row {@code y}. */
    private boolean wet(int x, int z, int y) {
        return y <= -1 - Math.max(1, k.s.floors()) && k.ground(x, z) <= y;   // a mole that carries on a quay may lie higher over the water than one block
    }

    /** Masonry from the bed of the sea, or the ground, up to a row. */
    private void pile(int x, int z, int top, Paint p) { for (int y = Math.max(-30, Math.min(top, k.ground(x, z) - 2)); y <= top; y++) k.set(x, y, z, p.at(x, y, z)); }

    /**
     * A mole of rough stone from the shore to its round head with the light on it: battered sides, a parapet against the waves on one side,
     * bollards and steps on the other, boulders heaped along its foot. Variant 1 is smaller, 2 the jetty of a poor place: piles and planks,
     * the head a crib of timber filled with stones, the light of boards. The ground level is the deck, one block above the water.
     */
    private void harbour() {
        int w = k.w, d = k.d, v = k.s.variant(), c = w / 2, R = v == 0 ? 7 : v == 1 ? 6 : 5, hz = d - 2 - R, half = v == 2 ? 1 : 2;
        boolean poor = v == 2, lee = k.roll(155) < 0.5;   // the sheltered side is the left one
        Tower t = tower();
        int s = lee ? -1 : 1;
        BlockState plank = B("spruce_planks"), log = B("spruce_log");
        Paint big = l.weathered(Stonework.Use.RUBBLE, Stonework.Form.FULL, 0);
        // ---- the way out
        for (int z = 0; z <= hz; z++) for (int x = -half - 3; x <= half + 3; x++) {
            int a = Math.abs(x), px = c + x;
            if (px < 0 || px >= w) continue;
            if (poor) {
                if (a > half) continue;
                k.set(px, -1, z, plank);
                clear(px, z);
                if (a == half && z % 4 == 1) { for (int y = Math.max(-30, k.ground(px, z) - 3); y < -1; y++) k.set(px, y, z, log); if (x == -s * half) { k.set(px, 0, z, B("spruce_fence")); if (z % 8 == 5) k.set(px, 1, z, B("lantern")); } }
                continue;
            }
            if (a <= half) { pile(px, z, -1, a == half ? foot : big); clear(px, z); if (a < half && k.h(px, 3, z) < 0.7) k.set(px, -1, z, l.p.rubble()); }
            else {   // sides that widen downwards, big stones
                int top = -1 - 2 * (a - half) + (k.h(px, 9, z) < 0.35 ? 1 : 0) + (x * s < 0 && k.h(px, 10, z) < 0.3 ? 1 : 0);
                if (k.ground(px, z) <= top) pile(px, z, top, (xx, yy, zz) -> rock(xx, yy, zz));
            }
        }
        if (!poor) for (int z = 2; z <= hz - R + 1; z++) {   // parapet on the weather side, bollards on the other
            int px = c - s * half;
            k.set(px, 0, z, foot.at(px, 0, z));
            k.set(px, 1, z, z % 9 == 4 ? tread : l.p.dressedSlab());
            if (z % 9 == 4) k.set(px, 2, z, B("lantern"));
            if (z % 5 == 3) k.set(c + s * half, 0, z, l.p.dressedWall());
        }
        // ---- the round head
        for (int x = -R - 1; x <= R + 1; x++) for (int z = -R - 1; z <= R + 1; z++) {
            int px = c + x, pz = hz + z;
            if (!t.in(Tower.full(R), x, z)) {
                if (poor || px < 0 || px >= w || pz >= d || !round(R + 1, x, z)) continue;
                int top = -2 - (k.h(px, 9, pz) < 0.4 ? 1 : 0);
                if (k.ground(px, pz) <= top) pile(px, pz, top, (xx, yy, zz) -> rock(xx, yy, zz));
                continue;
            }
            boolean edge = t.rim(Tower.full(R), x, z);
            if (poor) for (int y = Math.max(-30, Math.min(-1, k.ground(px, pz) - 2)); y < 0; y++) k.set(px, y, pz, y == -1 ? plank : edge ? log : rock(px, y, pz));
            else { pile(px, pz, -1, edge ? foot : big); if (!edge && k.h(px, 3, pz) < 0.7) k.set(px, -1, pz, l.p.rubble()); }
            clear(px, pz);
            if (edge && z > -R + 1 && x * s < 2) k.set(px, 0, pz, poor ? B("spruce_fence") : foot.at(px, 0, pz));   // open towards the sheltered side
            if (edge && !poor && z > -R + 1 && x * s < 2) k.set(px, 1, pz, l.p.dressedSlab());
        }
        if (!poor) boulders(c, hz, R + 0.5, R + 4, 24);
        t.stand(c, hz, 1, Direction.NORTH);
        // ---- down to the boats, gear
        int bx = c + s * R;
        for (int y = -3 - Math.max(1, k.s.floors()); y < 0; y++) if (k.ground(bx + s, hz) <= y + 1) k.set(bx + s, y, hz, facing(B("ladder"), s > 0 ? Direction.EAST : Direction.WEST).trySetValue(BlockStateProperties.WATERLOGGED, wet(bx + s, hz, y)));
        for (int o = -2; o <= 2; o += 4) k.set(bx - (Math.abs(o) > 1 && !t.in(Tower.full(R), s * R, o) ? s : 0), 0, hz + o, poor ? log : l.p.dressedWall());
        k.set(c + s * (R - 1), 0, hz - 3, Inside.barrel());
        k.set(c + s * (R - 2), 0, hz - 4, Inside.barrel());
        k.set(c + s * (R - 1), 1, hz - 3, B("lantern"));
        k.doorAt(c, -1, BuildingCatalogue.DOOR_FRONT);
    }

    private void clear(int x, int z) { for (int y = 0; y < Math.max(1, k.ground(x, z) + 1); y++) k.set(x, y, z, Frame.AIR); }

    static boolean round(int r, int x, int z) { return x * x + z * z <= Tower.ROUND[r]; }

    // ================================================================================================= a light on a rock

    /**
     * A tower alone on a skerry: its rooms stand one above the other, five cells wide, store, kitchen, bedroom, more stores, and the stair
     * climbs along the walls from floor to floor. The masonry foot follows the rock down below the water, and steps lead from it to the boat.
     * The ground level lies one block above the water.
     */
    private void rock() {
        Skin q = skin();
        if (wooden(q) || q == Skin.BRICK || q == Skin.CLAY) q = Skin.STONE;
        int h = asked() > 0 ? asked() : 26 + (int) (15 * k.roll(150)), cx = k.w / 2;
        if (k.s.variant() == 1) { trunk(cx, h, q == Skin.WHITE || q == Skin.HALF ? Skin.STONE : q); return; }
        int n = Math.max(6, Math.min(11, (h + 2) / 4)), cz = 9;
        Tower t = new Tower(sh, Make.ROUND, 6, 4, 4 * n, q, cap(), mark() % 5);
        // ---- the rock is cut to a level round the foot
        for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) {
            int px = cx + x, pz = cz + z, g = k.ground(px, pz);
            if (!round(8, x, z)) continue;
            pile(px, pz, -1, t.in(Tower.full(7), x, z) ? foot : (xx, yy, zz) -> rock(xx, yy, zz));
            for (int y = 0; y < Math.min(12, g + 1); y++) k.set(px, y, pz, Frame.AIR);
            if (t.rim(17, x, z) && !(z < 0 && Math.abs(x) < 2) && (x + z & 1) == 0) k.set(px, 0, pz, l.p.dressedWall());
        }
        for (int z = 0; z < 2; z++) for (int x = cx - 1; x <= cx + 1; x++) {   // steps from the boat
            int y = z - 2;
            boolean wet = y < -1 && k.ground(x, z) < y + 1;
            k.set(x, y, z, stair(step, Direction.SOUTH, false).trySetValue(BlockStateProperties.WATERLOGGED, wet));
            for (int j = Math.max(-30, Math.min(y - 1, k.ground(x, z) - 2)); j < y; j++) k.set(x, j, z, foot.at(x, j, z));
            for (int j = y + 1; j < 2; j++) if (j > -2) k.set(x, j, z, Frame.AIR);
        }
        for (int s = -1; s <= 1; s += 2) { k.set(cx + 2 * s, 0, 2, l.p.dressedWall()); k.set(cx + 2 * s, 1, 2, B("lantern")); }
        t.rooms(cx, cz, 1, Direction.NORTH);
        for (int s = 0; s < n; s++) { int m = s % 2 == 0 ? 1 : -1, y0 = 1 + 4 * s, ss = s; k.lift(y0, () -> storey(cx, cz, ss, m, 0, n)); }
        boulders(cx, cz, 7.5, 10, 16);
        k.doorAt(cx, -1, BuildingCatalogue.DOOR_FRONT);
    }

    /**
     * The light in the surf: a trunk of granite that swells towards its foot like an oak, solid up to a door high above the highest
     * waves, rungs up to it; no house, no wall, only the rock with a landing step.
     */
    private void trunk(int cx, int h, Skin q) {
        int up = 9, n = Math.max(5, Math.min(11, (h - up + 2) / 4)), cz = 12;
        Tower t = new Tower(sh, Make.TRUNK, 7, 4, up + 4 * n, q, cap() == Cap.SPIRE ? Cap.DOME : cap(), mark() % 5);
        int base = 0;
        for (int x = -11; x <= 11; x++) for (int z = -11; z <= 11; z++) {   // the reef: ledges round the foot, lower and broken outwards
            double r = Math.sqrt(x * x + z * z), e = 11.4 - 2.6 * k.h(cx + x >> 1, 21, cz + z >> 1);
            if (r > e || cz + z < 0) continue;
            int top = r < 8.7 ? -1 : r < 9.8 ? -1 - (k.h(cx + x, 22, cz + z) < 0.5 ? 1 : 0) : -2 - (k.h(cx + x, 22, cz + z) < 0.4 ? 1 : 0);
            pile(cx + x, cz + z, top, (xx, yy, zz) -> rock(xx, yy, zz));
            for (int y = 0; y < Math.min(14, k.ground(cx + x, cz + z) + 1); y++) if (r < 9.5) k.set(cx + x, y, cz + z, Frame.AIR);
        }
        for (int x = cx - 1; x <= cx + 1; x++) {   // the step where a boat can lie in calm weather
            for (int z = 1; z < 4; z++) { pile(x, z, -1, foot); for (int y = 0; y < 3; y++) k.set(x, y, z, Frame.AIR); }
            k.set(x, -2, 0, stair(step, Direction.SOUTH, false).trySetValue(BlockStateProperties.WATERLOGGED, k.ground(x, 0) < -1));
            pile(x, 0, -3, foot);
        }
        t.rock(cx, cz, base, Direction.NORTH, up);
        for (int s = 0; s < n; s++) { int m = s % 2 == 0 ? 1 : -1, y0 = up + 4 * s, ss = s; k.lift(y0, () -> storey(cx, cz, ss, m, 0, n)); }
        k.set(cx + 1, 0, 2, l.p.dressedWall());
        k.doorAt(cx, -1, BuildingCatalogue.DOOR_FRONT);
    }

    /** What stands in a storey of the rock light; the side away from the stairs ({@code m}) is free. */
    private void storey(int cx, int cz, int s, int m, int y, int n) {
        k.set(cx, y + 2, cz, hanging(B("lantern")));
        int x = cx + 2 * m;
        switch (s) {
            case 0 -> {
                k.set(x, y, cz - 2, Inside.barrel());
                k.set(x, y + 1, cz - 2, Inside.barrel());
                k.set(x, y, cz - 1, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
                k.set(cx - 2 * m, y, cz - 2, B("chest"));
            }
            case 1 -> {
                k.set(x, y, cz + 1, facing(B("furnace"), m > 0 ? Direction.WEST : Direction.EAST).trySetValue(BlockStateProperties.LIT, l.lit));
                k.mark(BuildingCatalogue.PLACE_HEARTH, x, y, cz + 1);
                k.set(x, y + 1, cz + 1, B("bricks"));
                k.set(x, y + 2, cz + 1, B("bricks"));
                k.set(x, y, cz, l.fence);
                k.set(x, y + 1, cz, l.plate);
                k.set(x - m, y, cz, stair(l.boardStair, m > 0 ? Direction.WEST : Direction.EAST, false));
            }
            case 2 -> {
                k.bed(x - m, y, cz + (n == 3 ? 0 : 1), m > 0 ? Direction.EAST : Direction.WEST);
                k.set(x, y, cz + (n == 3 ? 1 : 0), B("bookshelf"));
            }
            default -> {
                for (int j = 0; j < 2; j++) k.set(x, y + j, cz + (s == n - 1 ? 0 : 1), Inside.barrel());
                k.set(x, y, cz - 1, Inside.barrel());
                k.set(x, y + 1, cz - 1, s % 2 == 0 ? B("candle").trySetValue(BlockStateProperties.LIT, true) : B("decorated_pot"));
            }
        }
    }

    // ================================================================================================= short lights, old lights

    /**
     * On a high cliff the light needs no height: a short, thick tower built onto a low service room with a round end, where the keeper
     * on watch sits by his stove. No other house; a wall along the edge, a cistern, a flagpole or a bell.
     */
    private void cliffLight() {
        int cx = k.w / 2, r0 = k.roll(156) < 0.5 ? 6 : 5, tz = k.d - 4 - r0, high = asked() > 0 ? Math.max(9, Math.min(18, asked())) : 11 + (int) (5 * k.roll(150));
        Skin q = skin();
        if (wooden(q) || q == Skin.RED_BANDS || q == Skin.BLACK_BANDS) q = Skin.WHITE;
        Tower t = new Tower(sh, Make.ROUND, r0, 4, high, q, cap(), mark() % 5);
        int len = 6, zc = tz - r0 - len + 1, base = base(t, cx, tz);
        for (int z = zc - 4; z < tz - r0; z++) for (int x = cx - 4; x <= cx + 4; x++) base = Math.max(base, Math.min(6, k.ground(x, z)));
        t.draw(cx, tz, base, Direction.NORTH);
        int b = base;
        k.lift(base, () -> room(cx, zc, tz - r0, t));
        trail(0, new int[]{cx, 0}, new int[]{cx, Math.max(1, zc - 6 - Math.max(0, b - 1))});
        steps(cx, zc - 5, b);
        k.doorAt(cx, -1, BuildingCatalogue.DOOR_FRONT);
        if (k.roll(158) < 0.7) cistern(cx - 8 < 0 ? 0 : cx - 8, zc);
        if (k.roll(155) < 0.5) flag(cx + 7, zc + 1); else bell(cx + 7, zc + 1);
        dyke(new double[]{1.5, zc + 5}, new double[]{0.6, tz - 2}, new double[]{2.4, tz + 4});
        boulders(cx, tz, r0 + 1.5, r0 + 5, 18);
        parapet(tz - r0, base);
    }

    /** Steps down to the north from a floor at row {@code base} until the ground is reached. */
    private void steps(int cx, int z, int base) {
        for (int o = 0; o < 10 && z - o >= 0; o++) {
            int y = base - 1 - o;
            boolean done = true;
            for (int x = cx - 1; x <= cx + 1; x++) if (k.ground(x, z - o) <= y) done = false;
            if (done) return;
            for (int x = cx - 1; x <= cx + 1; x++) {
                for (int j = Math.max(-30, Math.min(y - 1, k.ground(x, z - o) - 2)); j < y; j++) k.set(x, j, z - o, l.stone.at(x, j, z - o));
                k.set(x, y, z - o, stair(step, Direction.SOUTH, false));
                for (int j = y + 1; j < Math.max(base + 2, k.ground(x, z - o) + 1); j++) k.set(x, j, z - o, Frame.AIR);
            }
        }
    }

    /** The service room of such a light: nine wide, its landward end a half round, walls of the same make, a low roof of slabs. */
    private void room(int cx, int zc, int zt, Tower t) {
        int r = 4, high = 3;
        BlockState full = l.p.dressed();
        for (int x = -r - 1; x <= r + 1; x++) for (int z = zc - r - 1; z < zt; z++) {
            double q = z < zc ? Math.sqrt(x * x + (z - zc) * (z - zc)) : Math.abs(x);
            int px = cx + x;
            if (q > r + 1.4) continue;
            boolean in = apse(x, z - zc), wall = in && !(apse(x - 1, z - zc) && apse(x + 1, z - zc) && apse(x, z - zc - 1) && apse(x - 1, z - zc - 1) && apse(x + 1, z - zc - 1));
            if (in) {
                for (int y = Math.max(-30, Math.min(-2, k.ground(px, z) - 2)); y < 0; y++) k.set(px, y, z, y == -1 && !wall ? tread : l.stone.at(px, y, z));
                for (int y = 0; y < high; y++) k.set(px, y, z, wall ? y == 0 ? l.stone.at(px, y, z) : t.face().at(px, y, z) : Frame.AIR);
                k.set(px, high, z, wall ? full : l.board);
                for (int y = high + 1; y < k.ground(px, z) + 1; y++) k.set(px, y, z, Frame.AIR);
            }
            int half = (int) Math.floor((r + 1.4 - q) * 0.8);   // a low cone running into a low ridge
            for (int i = 0; i <= half; i++) if (in || i == half) { int y = high + (in ? 1 : 0) + i / 2; k.set(px, y, z, i == half && i % 2 == 0 ? Kit.bottom(l.tile.slab().at(px, y, z)) : l.tile.full().at(px, y, z)); }
        }
        Face door = f.new Face(cx, zc - r, 1, Direction.NORTH);
        f.door(door, 0, 0, l.door, false);
        for (int s = -1; s <= 1; s += 2) for (int z = zc + 1; z < zt - 1; z += 3) { k.set(cx + s * r, 1, z, l.pane); k.set(cx + s * r, 2, z, z == zc + 1 ? l.pane : k.at(cx + s * r, 2, z)); }
        // ---- stove, bed for the watch, desk with the log, oil
        k.set(cx - 3, 0, zc, facing(B("furnace"), Direction.EAST).trySetValue(BlockStateProperties.LIT, l.lit));
        k.mark(BuildingCatalogue.PLACE_HEARTH, cx - 3, 0, zc);
        for (int y = 1; y < high + 3; y++) k.set(cx - 3, y, zc, B(y < high + 2 ? "bricks" : "brick_wall"));
        k.bed(cx + 2, 0, zc, Direction.EAST);
        k.set(cx + 3, 0, zc + 2, B("chest"));
        k.set(cx - 3, 0, zc + 2, l.fence);
        k.set(cx - 3, 1, zc + 2, l.plate);
        k.set(cx - 2, 0, zc + 2, stair(l.boardStair, Direction.EAST, false));
        for (int z = zt - 2; z < zt; z++) k.set(cx + 3, 0, z, Inside.barrel());
        k.set(cx + 3, 1, zt - 1, Inside.barrel());
        k.set(cx - 3, 0, zt - 1, B("bookshelf"));
        k.set(cx - 3, 1, zt - 1, B("bookshelf"));
        k.set(cx, 2, zc - 1, hanging(B("lantern")));
        k.set(cx, 2, zt - 2, hanging(B("lantern")));
    }

    /** Whether a cell, counted from the middle of the half round, lies under the roof of the service room. */
    private static boolean apse(int x, int z) { return z < 0 ? x * x + z * z <= Tower.ROUND[4] : Math.abs(x) <= 4; }

    /** The keeper's house with a small glazed lantern on the ridge of its own roof: for a sheltered water or a poor coast. */
    private void ridgeLight() {
        int w = k.w, cx = w / 2, cz = 6;
        level(1, 1, w - 2, 11);
        Box b = new Box(2, 2, w - 3, 10);
        int high = 3, top = sh.simple(b, high, l.single, true, true, 1, false, true);
        int part = cx + 1;
        sh.door(f.face(b, Direction.NORTH), cx - 2 - b.x0(), true);
        Inside in = new Inside(sh);
        Box i = b.grow(-1);
        in.partition(i, true, part, i.z1(), 0, high);
        for (int z : new int[]{b.z0(), b.z1()}) for (int y = 0; y < high; y++) if (!Kit.full(k.at(part, y, z)) && !k.free(part, y, z)) k.set(part, y, z, l.post);
        // ---- ladder through the loft into the lantern
        int ridge = Math.max(k.roofTopY(cx, cz), high), lamp = ridge + 3;
        for (int y = 0; y < ridge; y++) { if (y >= high) k.set(part, y, cz, l.board); k.set(cx, y, cz, facing(B("ladder"), Direction.WEST)); }
        BlockState post = B("quartz_pillar"), sill = B("smooth_quartz");
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            if (x == 0 && z == 0) continue;
            for (int y = ridge - 1; y <= lamp; y++) k.set(cx + x, y, cz + z, y <= ridge ? sill : x != 0 && z != 0 ? post : B("glass"));
        }
        for (int y = ridge; y < lamp; y++) k.set(cx, y, cz, facing(B("ladder"), Direction.WEST));
        k.set(cx, lamp, cz, l.wealth == 0 ? B("lantern").trySetValue(BlockStateProperties.HANGING, true) : B("ochre_froglight"));
        k.mark(BuildingCatalogue.PLACE_LIGHT, cx, lamp, cz);
        String m = Tower.capStem(l, mark() % 5, l.wealth == 0);
        BlockState s = B(m + "_stairs"), slab = Kit.bottom(B(m + "_slab")), full = Tower.capFull(m);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) k.set(cx + x, lamp + 1, cz + z, x == 0 && z == 0 ? full : stair(s, Tower.inward(x, z), false));
        k.set(cx, lamp + 2, cz, slab);
        k.set(cx, lamp + 3, cz, B("lightning_rod"));
        // ---- rooms
        Room c = in.room(new Box(part + 1, i.z0(), i.x1(), i.z1()), 0, high), h = in.room(new Box(i.x0(), i.z0(), part - 1, i.z1()), 0, high);
        h.keep(cx, cz).keep(cx - 1, cz);
        in.chamber(c, k.s.type().beds(k.s.variant()));
        in.hearth(h, i.x0(), cz, Direction.WEST, l.flat ? high + 1 : high);
        in.hall(h, false);
        // ---- outside
        int door = cx - 2;
        trail(0, new int[]{door, 0}, new int[]{door, 1});
        k.doorAt(door, -1, BuildingCatalogue.DOOR_FRONT);
        dyke(new double[]{0.5, 9}, new double[]{0.8, k.d - 3.5}, new double[]{5, k.d - 0.6}, new double[]{w - 1.2, k.d - 1.4}, new double[]{w - 0.6, 12});
        bed(3, 13, 7, 14);
        line(w - 7, w - 3, 13);
        if (k.roll(156) < 0.5) flag(w - 2, 1); else bell(w - 2, 0);
        boulders(cx, k.d + 1, 3, 7, 12);
    }

    /** A tower beside the stump of the older, lower one that it took over from. */
    private void successor() {
        int w = k.w, d = k.d;
        boolean left = k.roll(155) < 0.5;
        Tower t = tower();
        int r = t.reach(), cx = left ? r + 1 : w - 2 - r, tz = d - 3 - r, base = base(t, cx, tz);
        t.draw(cx, tz, base, Direction.NORTH);
        trail(0, new int[]{w / 2, 0}, new int[]{w / 2, 3}, new int[]{cx, Math.max(4, foot(cx, tz - t.r0) - 2)}, new int[]{cx, Math.max(4, foot(cx, tz - t.r0))});
        k.doorAt(w / 2, -1, BuildingCatalogue.DOOR_FRONT);
        int ox = left ? w - 7 : 6, oz = tz - 1 - (int) (3 * k.roll(158));
        ruin(ox, oz, 4);
        boulders(cx, tz, r - 0.5, r + 4, 20);
        parapet(tz - r, base);
    }

    /** What is left of a round tower: a wall that crumbles from one side to the other, rubble and grass within, stones lying about. */
    private void ruin(int cx, int cz, int r) {
        int base = Integer.MIN_VALUE;
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) if (round(r, x, z)) base = Math.max(base, k.ground(cx + x, cz + z));
        double low = 2 * Math.PI * k.roll(170);
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (!round(r, x, z)) continue;
            int px = cx + x, pz = cz + z, g = k.ground(px, pz);
            boolean wall = !round(r - 1, x, z) || Math.max(Math.abs(x), Math.abs(z)) > 2;
            double side = 0.5 - 0.5 * Math.cos(Math.atan2(z, x) - low), n = Stonework.patch(k.worldX(px, pz), 0, k.worldZ(px, pz), 2, 1, 45);
            int top = base + (wall ? (int) (1 + 6 * side * side + 2.6 * n) : n > 0.6 ? 1 : 0);
            if (x == 0 && z < 0 && wall) top = base;   // where the door was
            for (int y = Math.max(-30, g - 2); y < top; y++) k.set(px, y, pz, wall ? l.stone.at(px, y, pz) : y == base - 1 && n < 0.45 ? B("grass_block") : l.p.rubble());
            for (int y = top; y <= Math.max(top, g); y++) k.set(px, y, pz, Frame.AIR);
            if (wall && top > base && n > 0.5) k.set(px, top, pz, l.p.rubbleSlab());
            else if (!wall && n < 0.45) k.set(px, base, pz, B(n < 0.12 ? "fern" : "short_grass"));
        }
        boulders(cx, cz, r + 0.6, r + 3.4, 14);
    }

    // ================================================================================================= beacon fires

    /** The old beacon of a small place: a low round tower of rough stone, an iron basket with a fire of coals on a pillar above its parapet. */
    private void oldBeacon() {
        int cx = k.w / 2, cz = k.d - 7, high = asked() > 0 ? Math.max(6, Math.min(12, asked())) : 6 + (int) (4 * k.roll(150));
        Tower t = new Tower(sh, Make.ROUND, 4, 3, high, Skin.ROUGH, Cap.BASKET, 1);
        yard.grass(0, 0, k.w - 1, k.d - 1);
        t.draw(cx, cz, 2, Direction.NORTH);
        for (int z = 5; z < 8; z++) { k.put(0, 0, z, Frame.log(B("spruce_log"), Direction.Axis.X)); if (z == 6) k.put(0, 1, z, Frame.log(B("spruce_log"), Direction.Axis.X)); }
        k.doorAt(cx, -1, BuildingCatalogue.DOOR_FRONT);
    }

    /** A drum or a cone of rough stones with steps in front and an iron basket of coals on it. */
    private void cairn() {
        int c = k.w / 2, z0 = 6, h = 4;
        boolean cone = k.roll(151) < 0.5;
        yard.grass(0, 0, k.w - 1, k.d - 1);
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 2; z++) for (int y = -1; y < h; y++) if (round(cone && y < 2 ? 3 : 2, x, z)) k.set(c + x, y, z0 + z, l.stone.at(c + x, y, z0 + z));
        if (cone) for (int x = -3; x <= 3; x++) for (int z = -3; z <= 2; z++) if (round(3, x, z) && !round(2, x, z) && k.h(c + x, 2, z0 + z) < 0.6) k.set(c + x, 2, z0 + z, l.p.rubbleSlab());
        for (int z = 0; z < 4; z++) {
            k.set(c, z, z, stair(l.stoneStair, Direction.SOUTH, false));
            for (int y = 0; y < z; y++) k.set(c, y, z, l.stone.at(c, y, z));
            for (int s = -1; s <= 1; s += 2) for (int y = 0; y <= z; y++) k.set(c + s, y, z, y == z ? l.p.rubbleWall() : l.stone.at(c + s, y, z));
        }
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) if (round(2, x, z) && edge2(x, z) && !(x == 0 && z == -2)) k.set(c + x, h, z0 + z, l.p.rubbleWall());
        basket(c, h, z0);
        for (int z = 4; z < 8; z++) { k.put(0, 0, z, Frame.log(B("spruce_log"), Direction.Axis.X)); if (z > 4 && z < 7) k.put(0, 1, z, Frame.log(B("spruce_log"), Direction.Axis.X)); }
        k.doorAt(c, -1, BuildingCatalogue.DOOR_FRONT);
    }

    /** A timber frame with a platform for the fire, a ladder and a shelter for the watch and his wood. */
    private void fireFrame() {
        int c = k.w / 2, m = 5, h = 6;
        yard.grass(0, 0, k.w - 1, k.d - 1);
        BlockState post = B(l.p.wood().equals("bamboo") ? "jungle_log" : l.p.wood() + "_log"), brace = l.fence;
        for (int y = -1; y < h; y++) for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) k.set(c + 2 * sx, y, m + 2 * sz, y < 1 ? l.p.dressed() : post);
        for (int i = -1; i <= 1; i++) for (int s = -1; s <= 1; s += 2) { k.set(c + i, 3, m + 2 * s, brace); k.set(c + 2 * s, 3, m + i, brace); }
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            k.set(c + x, h, m + z, Math.max(Math.abs(x), Math.abs(z)) < 2 ? l.stone.at(c + x, h, m + z) : l.board);
            if (Math.max(Math.abs(x), Math.abs(z)) == 2 && !(x == 0 && z == -2)) k.set(c + x, h + 1, m + z, brace);
        }
        for (int s = -1; s <= 1; s += 2) for (int z = m - 2; z <= m + 2; z += 4) k.set(c + s, h - 1, z, stair(l.boardStair, s < 0 ? Direction.WEST : Direction.EAST, true));
        for (int y = 0; y < h; y++) k.set(c, y, m - 1, post);
        for (int y = 0; y <= h; y++) k.set(c, y, m - 2, facing(B("ladder"), Direction.NORTH));
        basket(c, h + 1, m);
        for (int x = c - 1; x <= c + 1; x++) for (int y = 0; y < 2; y++) k.put(x, y, m + 1, Frame.log(post, Direction.Axis.Z));
        k.set(c - 1, 0, m, Inside.barrel());
        k.set(c - 1, 1, m, B("lantern"));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Coals in an iron basket: on straw they send up smoke that is seen by day as well. */
    private void basket(int x, int y, int z) {
        k.set(x, y, z, l.p.dressed());
        k.set(x, y - 1, z, B("hay_block"));
        k.set(x, y, z, B("campfire").trySetValue(BlockStateProperties.SIGNAL_FIRE, true));
        for (Direction q : Frame.SIDES) if (q != Direction.NORTH) k.set(x + q.getStepX(), y, z + q.getStepZ(), B("iron_bars"));
        k.mark(BuildingCatalogue.PLACE_LIGHT, x, y, z);
    }

    private static boolean edge2(int x, int z) { return Math.abs(x) == 2 || Math.abs(z) == 2; }

    // ================================================================================================= landings

    /**
     * A short stone quay below a light: the ground level is its deck, one block above the water; steps along its side to the water,
     * a crane, bollards and a lantern at the head.
     */
    private void quay() {
        boolean left = k.roll(155) < 0.5;
        int w = k.w, d = k.d, a = left ? 3 : 0, b = left ? w - 1 : w - 4, in = left ? 2 : w - 3, out = left ? 1 : w - 2;   // deck, steps, open water
        for (int z = 0; z < d; z++) for (int x = a; x <= b; x++) {
            boolean edge = x == a || x == b || z == d - 1;
            pile(x, z, -1, edge ? foot : l.stone);
            for (int y = 0; y < Math.max(1, k.ground(x, z) + 1); y++) k.set(x, y, z, Frame.AIR);
            if (!edge && k.h(x, 3, z) < 0.75) k.set(x, -1, z, l.p.rubble());
        }
        for (int z = 0; z < 4; z++) { pile(in, z, -1, foot); pile(out, z, -1, l.stone); for (int x : new int[]{in, out}) for (int y = 0; y < Math.max(1, k.ground(x, z) + 1); y++) k.set(x, y, z, Frame.AIR); }
        for (int j = 0; j < 3; j++) {   // down along the side
            int z = 4 + j, y = -1 - j;
            pile(in, z, y - 1, foot);
            for (int i = y + 1; i < Math.max(1, k.ground(in, z) + 1); i++) if (i > -2 || k.ground(in, z) > i) k.set(in, i, z, Frame.AIR);
            k.set(in, y, z, j == 2 ? top(l.p.dressedSlab()).trySetValue(BlockStateProperties.WATERLOGGED, wet(in, z, y)) : stair(step, Direction.NORTH, false).trySetValue(BlockStateProperties.WATERLOGGED, wet(in, z, y)));
        }
        // ---- crane, bollards, goods
        int px = left ? a + 1 : b - 1, pz = d - 4, dir = left ? -1 : 1;
        for (int y = 0; y < 5; y++) k.set(px, y, pz, y == 0 ? l.p.dressed() : post());
        for (int i = -1; i < 4; i++) k.set(px + dir * i, 5, pz, Frame.log(B("stripped_spruce_log"), Direction.Axis.X));
        k.set(px + dir, 4, pz, stair(B("spruce_stairs"), left ? Direction.EAST : Direction.WEST, true));
        k.set(px - dir, 4, pz, B("cobbled_deepslate"));
        for (int y = 4; y > 1; y--) k.set(px + dir * 3, y, pz, B("iron_chain"));
        k.set(px + dir * 3, 1, pz, Inside.barrel());
        int e = left ? b : a;
        for (int z = 2; z < d - 1; z += 4) k.set(e, 0, z, l.p.dressedWall());
        k.set(a, 0, d - 1, l.p.dressedWall());
        k.set(b, 0, d - 1, l.p.dressedWall());
        k.set(left ? b : a, 1, d - 1, B("lantern"));
        k.set(e, 0, 3, Inside.barrel());
        k.set(e, 0, 5, Inside.barrel());
        k.set(e, 1, 5, B("lantern"));
        k.set(in, 0, 0, l.p.dressedWall());
        k.set(in, 1, 0, B("lantern"));
        k.animal(out, -1, d - 3, l.p.wood().equals("bamboo") ? "bamboo_raft" : l.p.wood() + "_boat");
        k.doorAt((a + b) / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    private BlockState post() { return B("spruce_log"); }

    /** A slip: skids of timber running down into the water, a boat drawn up on them, a winch at the top. */
    private void slip() {
        int w = k.w, d = k.d, c = w / 2;
        BlockState skid = Frame.log(B("stripped_spruce_log"), Direction.Axis.X), hull = B("spruce_stairs"), side = B("spruce_slab");
        for (int z = 0; z < d; z++) {
            int y = z < 5 ? -1 : -1 - (z - 3) / 2;   // one down on two
            for (int x = c - 3; x <= c + 3; x++) {
                boolean rail = Math.abs(x - c) == 3;
                if (rail && z >= 5) { pile(x, z, y + 1, foot); for (int j = y + 2; j < Math.max(1, k.ground(x, z) + 1); j++) if (j > -2) k.set(x, j, z, Frame.AIR); continue; }
                if (y < -4) continue;
                pile(x, z, y, (xx, yy, zz) -> yy == y && zz % 2 == 0 && Math.abs(xx - c) < 3 ? skid : l.stone.at(xx, yy, zz));
                for (int j = y + 1; j < Math.max(1, k.ground(x, z) + 1); j++) if (j > -2 || k.ground(x, z) > j) k.set(x, j, z, Frame.AIR);
            }
        }
        // ---- the boat on the level part, bow to the land
        for (int z = 3; z <= 6; z++) {
            boolean bow = z == 3, stern = z == 6;
            int y = 0;
            if (z >= 5) k.put(c, -1, z, B("spruce_log"));
            k.set(c, y, z, bow ? stair(hull, Direction.NORTH, true) : stern ? stair(hull, Direction.SOUTH, true) : bottom(side));
            if (!bow) { k.set(c - 1, y, z, stair(hull, Direction.WEST, true)); k.set(c + 1, y, z, stair(hull, Direction.EAST, true)); }
            else k.set(c, 1, z, bottom(side));
        }
        k.set(c, 1, 5, bottom(side));
        // ---- the winch and its gear
        for (int s = -1; s <= 1; s += 2) k.set(c + s, 0, 1, l.p.dressed());
        k.set(c, 0, 1, Frame.log(B("stripped_oak_log"), Direction.Axis.X));
        k.set(c, 0, 2, B("iron_chain").trySetValue(BlockStateProperties.AXIS, Direction.Axis.Z));
        k.set(c - 3, 0, 1, Inside.barrel());
        k.set(c + 3, 0, 1, l.p.dressedWall());
        k.set(c + 3, 1, 1, B("lantern"));
        k.doorAt(c + 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    private static BlockState bottom(BlockState s) { return Kit.bottom(s); }

    private void flag(int x, int z) {
        k.lift(k.ground(x, z), () -> {
            k.set(x, -1, z, l.p.dressed());
            for (int y = 0; y < 9; y++) k.set(x, y, z, y == 0 ? l.p.dressedWall() : B("spruce_fence"));
            k.set(x, 8, z - 1, facing(B((l.cloth.equals("white") ? "red" : l.cloth) + "_wall_banner"), Direction.NORTH));
        });
    }

    /** A bell in a small frame, rung in fog. */
    private void bell(int x, int z) {
        k.lift(k.ground(x, z), () -> {
            for (int s = -1; s <= 1; s += 2) for (int y = Math.min(0, k.ground(x + s, z) - 1); y < 3; y++) k.set(x + s, y, z, y <= 0 ? l.p.dressed() : B("spruce_fence"));
            for (int s = -1; s <= 1; s++) k.set(x + s, 3, z, top(B("spruce_slab")));
            k.set(x, 3, z, B("spruce_planks"));
            k.set(x, 2, z, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
        });
    }
}
