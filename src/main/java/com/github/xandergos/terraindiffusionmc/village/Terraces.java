package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;

import java.util.List;

/**
 * Terrace streets of hill towns: a retaining wall along the slope, and behind it a level strip for a street with houses on
 * its upper side. The wall comes first and makes the ground. A strip follows one contour line, so it is a {@link Quay}
 * without water: its line is known from the beginning, it is built piece by piece as the houses come, and each piece bears
 * the number of its entry. The wall is as high as the ground falls under the strip and half a house, so that what is cut
 * away behind is about what is filled in before it.
 */
final class Terraces {
    /** Slopes that are worth a wall, in blocks a block; gentler ground needs none, steeper ground is left alone. */
    private static final double LEAST = 0.13, STEEPEST = 0.5;
    /** What a house and its back door need behind the strip. */
    private static final int HOUSE = 13;

    private final PlanGrowth g;
    private int made, missed;
    /** Mean slope of the ground near the centre, once it is known. */
    private double hilly = -1;

    Terraces(PlanGrowth g) {
        this.g = g;
    }

    /** Lays out one more terrace when the houses that stand would fill those there are. */
    void look(int k) {
        if (k < 6 || made > (k - 6) / 9 || missed > 5 && g.l.now % 4 != 0) return;
        if (hilly < 0) hilly = g.slope(g.p.centreX, g.p.centreZ, 60);
        if (hilly < 0.09) return;
        Quay best = null;
        double bc = 0.9, limit = g.limit(1, k);
        for (int d = 0; d < 70; d++) {
            if (g.ways.isEmpty()) return;
            Way w = g.ways.get((int) (g.rand() * g.ways.size()));
            int i = (int) (g.rand() * w.r.n);
            double h = w.r.heading(i) + (g.rand() < 0.5 ? 1 : -1) * Math.PI / 2 + (g.rand() - 0.5), off = w.r.halfAt(i) + 12 + 34 * g.rand();
            int x = (int) Math.floor(w.r.x[i] + Math.cos(h) * off), z = (int) Math.floor(w.r.z[i] + Math.sin(h) * off);
            if (w.r.spanAt(i) != null || !g.l.free(x, z)) continue;
            double way = g.way(x, z), near = 1 - way / Math.max(40, limit);
            if (way > limit) continue;
            if (g.bank != null && g.bankAt(x, z) != 1 && !(g.bankAt(x, z) == 2 && g.farShare > 0)) continue;
            Quay q = line(x, z, k);
            if (q == null) continue;
            double c = Math.min(52, q.a1 - q.a0) / 52.0 + 1.6 * near + 0.3 * g.rand() - (Math.abs(q.y - g.levelAt(w.r.x[i], w.r.z[i])) > 9 ? 0.4 : 0);
            if (c <= bc) continue;
            bc = c;
            best = q;
        }
        if (best == null || !build(best, k)) missed++;
        else missed = 0;
    }

    /** The strip along the contour through (x, z), null where the ground is not fit for one. */
    private Quay line(int x, int z, int k) {
        Terrain t = g.t;
        if (!t.in(x - 14, z - 14) || !t.in(x + 14, z + 14)) return null;
        double gx = (t.ground(x + 7, z) - t.ground(x - 7, z)) / 14.0, gz = (t.ground(x, z + 7) - t.ground(x, z - 7)) / 14.0, s = Math.hypot(gx, gz);
        if (s < LEAST || s > STEEPEST) return null;
        Direction down = Math.abs(gx) > Math.abs(gz) ? gx > 0 ? Direction.WEST : Direction.EAST : gz > 0 ? Direction.NORTH : Direction.SOUTH;
        boolean rich = g.paved && g.wealth > 0.5 && k >= 20;
        int deep = rich ? 6 : g.paved || k >= 20 ? 5 : 4, high = Math.max(2, Math.min(g.wealth < 0.35 ? 3 : 5, (int) Math.round(s * (deep + 3))));
        int foot = t.ground(x, z), top = foot + high, far = 26 + (int) (g.rand() * 20);
        Quay all = new Quay(x, z, down, -far, far, foot, top, deep, rich ? Quay.Kind.STONE : g.wealth > 0.3 ? Quay.Kind.RUBBLE : Quay.Kind.BANK, false);
        int[] front = new int[2 * far + 1];
        int a0 = 0, a1 = 0;
        if (!fits(all, 0, 0)) return null;
        for (int dir = -1; dir <= 1; dir += 2)
            for (int a = dir, last = 0, run = 0; a >= -far && a <= far; a += dir) {
                // on along the contour; the wall steps only when the ground asks for it, and never twice in three blocks
                int want = last;
                double miss = Math.abs(t.mean(all.px(a, last), all.pz(a, last), 1) - foot);
                for (int e = -1; e <= 1 && run >= 2; e += 2) {
                    double m = Math.abs(t.mean(all.px(a, last + e), all.pz(a, last + e), 1) - foot);
                    if (m < miss - 0.3) {
                        miss = m;
                        want = last + e;
                    }
                }
                if (miss > 1.7 || !fits(all, a, want)) break;
                run = want == last ? run + 1 : 0;
                last = want;
                front[a + far] = want;
                if (dir < 0) a0 = a;
                else a1 = a;
            }
        if (a1 - a0 < 23) return null;
        Quay q = new Quay(x, z, down, a0, a1, foot, top, deep, all.kind, false);
        q.land = true;
        q.first = Math.max(a0 + 8, Math.min(a1 - 8, 0));
        for (int a = a0; a <= a1; a++) {
            q.front[a - a0] = front[a + far];
            q.ok[a - a0] = true;
        }
        return q;
    }

    /** Whether the wall, the strip and a house behind it have free ground at one column of the line. */
    private boolean fits(Quay q, int a, int f) {
        Terrain t = g.t;
        for (int k = f + 2; k > f - q.deep - HOUSE; k -= k > f - q.deep ? 1 : 3) {
            int x = q.px(a, k), z = q.pz(a, k);
            if (!t.in(x, z) || t.wet(x, z)) return false;
            int up = t.ground(x, z) - q.y;
            if (up > 6 || up < -8) return false;
            if (!g.l.free(x, z) || g.held != null && g.held[t.i(x, z)]) return false;
            // above the floods, and not where water comes down
            if (g.river != null && q.y - 2 < g.river.wl() + 2) return false;
        }
        return true;
    }

    /** Lays the first piece of the strip, a house behind it and the lane that leads there; nothing where one of them finds no room. */
    private boolean build(Quay q, int k) {
        int lines = g.lines.size(), plots = g.plots.size();
        Way lane = null;
        for (int e = 0; e < 5 && lane == null; e++) {
            int at = Math.max(q.a0 + 8, Math.min(q.a1 - 8, q.first + (e + 1) / 2 * (e % 2 == 0 ? 9 : -9)));
            q.first = at;
            g.quay(q, at - 8, at + 8);
            g.strip(q, true);
            g.quaySide(q);
            if (!g.above(List.copyOf(g.lines.subList(lines, g.lines.size())), k)) {
                g.forget(lines, plots);
                undo(q);
                continue;
            }
            // to the nearer end first, along the slope; then to the middle, up or down it
            for (int c = 0; c < 3 && lane == null; c++) {
                int to = c == 2 ? at : at + (c == 0 ? 6 : -6);
                lane = g.reach(q.px(to, q.mid(to)) + 0.5, q.pz(to, q.mid(to)) + 0.5, Double.NaN, q.y);
            }
            if (lane == null) {
                g.forget(lines, plots);
                undo(q);
            }
        }
        if (lane == null) return false;
        lane.joined = true;
        g.quays.add(q);
        made++;
        return true;
    }

    /** How many stand and how long they are together, for the notes of a plan; empty without one. */
    String told() {
        int n = 0, long_ = 0, houses = 0;
        for (Quay q : g.quays) if (q.land && q.length() > 0) {
            n++;
            long_ += q.length();
        }
        for (Way w : g.lines) if (w.hill) houses += w.fronts.size();
        return n == 0 ? "" : n + " terraces, " + long_ + " blocks, " + houses + " houses on them";
    }

    private void undo(Quay q) {
        g.strip(q, false);
        for (int a = q.a0; a <= q.a1; a++) {
            if (!q.at(a)) continue;
            for (int k = q.frontAt(a) - q.deep + 1; k <= q.frontAt(a); k++) {
                int x = q.px(a, k), z = q.pz(a, k), i = g.t.i(x, z);
                if (g.l.kind[i] == Layout.QUAY || g.l.kind[i] == Layout.QUAY_EDGE) g.l.clear(i);
            }
            q.built[a - q.a0] = 0;
        }
    }

    // ================================================================================================ the wall

    /** Keeps the foot of the walls as it is: the earthworks would lay a bank before them. */
    void guard() {
        for (Quay q : g.quays) if (q.land)
            for (int a = q.a0; a <= q.a1; a++) {
                if (!q.at(a)) continue;
                int k = q.frontAt(a) + 1, x = q.px(a, k), z = q.pz(a, k);
                if (g.t.in(x, z) && q.y - g.t.ground(x, z) >= 2 && !g.l.walkable(x, z)) g.l.take(x, z);
            }
    }

    /** The wall itself: courses of stone with buttresses and holes for the water, a parapet on it, cellars in the face of a high one. */
    void wall(Quay q) {
        Terrain t = g.t;
        Layout l = g.l;
        Palette pal = g.pal;
        Stonework.Use use = pal.arid() ? Stonework.Use.BRICK : q.kind == Quay.Kind.STONE ? Stonework.Use.DRESSED : Stonework.Use.RUBBLE;
        BitSet trodden = trodden(q);
        for (int a = q.a0; a <= q.a1; a++) {
            if (!q.at(a)) continue;
            int f = q.frontAt(a), x = q.px(a, f), z = q.pz(a, f), i = t.i(x, z);
            boolean open = !q.at(a - 1) || !q.at(a + 1);
            // what is filled in under the street
            for (int k = f - q.deep + 1; k <= f; k++) {
                int cx = q.px(a, k), cz = q.pz(a, k), j = t.i(cx, cz);
                if (l.kind[j] != Layout.QUAY && l.kind[j] != Layout.QUAY_EDGE) continue;
                l.o.stage = k == f ? 1 : 2;
                for (int y = t.g[j] - 1; y < q.y - 1; y++)
                    l.o.set(cx, y, cz, k == f || open ? stone(use, cx, y, cz, y - q.waterY, 0.35) : Things.s(Blocks.DIRT));
                l.o.stage = 3;
                l.o.set(cx, q.y - 1, cz, l.top[j]);
            }
            l.o.stage = 1;
            int nx = q.px(a, f + 1), nz = q.pz(a, f + 1), foot = t.in(nx, nz) ? t.ground(nx, nz) : q.waterY, drop = q.y - foot;
            boolean way = l.walkable(nx, nz);
            if (l.kind[i] != Layout.QUAY_EDGE) continue;
            for (int y = foot - 1; y < q.y - 1; y++) l.o.set(x, y, z, stone(use, x, y, z, y - foot, 0.35));
            if (!way && drop >= 3 && Math.floorMod(a, 5) == 1) l.o.set(x, foot + 1, z, Stonework.block(pal, Stonework.Use.RUBBLE, Stonework.Form.WALL, x, foot + 1, z, 1, damp(1), 0.6));
            if (!way && drop >= 3 && Math.floorMod(a, 9) == 3 && l.at(nx, nz) == Layout.NONE) {   // a buttress
                for (int y = foot - 1; y < q.y - 2; y++) l.o.set(nx, y, nz, stone(use, nx, y, nz, y - foot, 0.4));
                l.o.set(nx, q.y - 2, nz, Stonework.block(pal, use, Stonework.Form.STAIRS, nx, q.y - 2, nz, drop, damp(drop), 0.3).setValue(StairBlock.FACING, q.sea.getOpposite()));
            }
            if (!way && drop >= 2 && !trodden.get(i)) {   // nobody falls off
                boolean pier = Math.floorMod(a, 9) == 3 || open;
                BlockState low = Stonework.block(pal, use, Stonework.Form.WALL, x, q.y, z, 2, damp(3), 0.3);
                l.o.set(x, q.y, z, g.wealth < 0.3 && !pier ? pal.fence() : low);
                if (pier && q.kind != Quay.Kind.BANK && Math.floorMod(a, 18) == 3) l.o.set(x, q.y + 1, z, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, false));
                l.take(x, z);
            }
            if (q.kind == Quay.Kind.STONE && Math.floorMod(a, 18) == 12) cellar(q, a, foot);
        }
        l.o.stage = 0;
    }

    /** How far from the middle of a street its walkers need the ground free, in blocks. */
    private static final double TREAD = 1.2;

    /**
     * The columns where streets, lanes and paths pass at the height of a terrace: along their middle as they are laid, and along
     * the coarser line of every third point that the plan keeps for those who walk there. One at the foot of the wall is not in its way.
     */
    private BitSet trodden(Quay q) {
        BitSet on = new BitSet();
        List<Way> all = new ArrayList<>(g.ways);
        for (Way w : g.lines) if (!w.hill) all.add(w);
        for (Way w : all) {
            Route r = w.r;
            for (int i = 1; i < r.n; i++) tread(on, q, r.x[i - 1], r.z[i - 1], r.y[i - 1], r.x[i], r.z[i], r.y[i]);
            for (int k = Math.max(2, r.n / 3), i = 1, last = 0; i < k; i++) {
                int j = i * (r.n - 1) / (k - 1);
                tread(on, q, r.x[last], r.z[last], r.y[last], r.x[j], r.z[j], r.y[j]);
                last = j;
            }
        }
        for (Crossings.Path c : g.crossings.paths)
            for (int i = 1; i < c.x().length; i++) tread(on, q, c.x()[i - 1], c.z()[i - 1], c.y()[i - 1], c.x()[i], c.z()[i], c.y()[i]);
        return on;
    }

    private void tread(BitSet on, Quay q, double x0, double z0, double y0, double x1, double z1, double y1) {
        if (Math.min(y0, y1) > q.y + 1.5 || Math.max(y0, y1) < q.y - 1.5) return;
        int n = (int) Math.ceil(4 * Math.hypot(x1 - x0, z1 - z0));
        for (int k = 0; k <= n; k++) {
            double f = n == 0 ? 0 : k / (double) n, x = x0 + f * (x1 - x0), z = z0 + f * (z1 - z0);
            if (Math.abs(y0 + f * (y1 - y0) - q.y) > 1.5) continue;
            for (int cz = (int) Math.floor(z) - 1; cz <= Math.floor(z) + 1; cz++)
                for (int cx = (int) Math.floor(x) - 1; cx <= Math.floor(x) + 1; cx++)
                    if (g.t.in(cx, cz) && Math.hypot(cx + 0.5 - x, cz + 0.5 - z) <= TREAD) on.set(g.t.i(cx, cz));
        }
    }

    private double damp(int above) {
        return Stonework.damp(g.pal, above, null, false, 99);
    }

    private BlockState stone(Stonework.Use use, int x, int y, int z, int above, double wear) {
        return Stonework.block(g.pal, use, Stonework.Form.FULL, x, y, z, above, damp(above), wear);
    }

    /** A vault under the street with its door in the wall, where the wall is high enough and somebody can come to it. */
    private void cellar(Quay q, int a, int foot) {
        Layout l = g.l;
        if (q.y - foot < 4) return;
        int f = q.frontAt(a);
        for (int e = -2; e <= 2; e++) {
            if (!q.at(a + e) || q.frontAt(a + e) != f || l.at(q.px(a + e, f), q.pz(a + e, f)) != Layout.QUAY_EDGE) return;
            for (int k = 1; k <= 2; k++) if (l.walkable(q.px(a + e, f + k), q.pz(a + e, f + k)) || Math.abs(g.t.ground(q.px(a + e, f + k), q.pz(a + e, f + k)) - foot) > 1) return;
        }
        for (int e = -1; e <= 1; e++)
            for (int k = f - 3; k < f; k++) {
                int x = q.px(a + e, k), z = q.pz(a + e, k);
                if (l.at(x, z) != Layout.QUAY) return;
            }
        BlockState air = Overlay.AIR, wood = g.pal.planks();
        for (int e = -2; e <= 2; e++)
            for (int k = f - 4; k < f; k++) {
                int x = q.px(a + e, k), z = q.pz(a + e, k);
                boolean shell = Math.abs(e) == 2 || k == f - 4;
                l.o.set(x, foot - 1, z, g.stones.sett());
                for (int y = foot; y < q.y - 1; y++) l.o.set(x, y, z, shell || y > foot + 1 ? stone(Stonework.Use.RUBBLE, x, y, z, y - foot, 0.2) : air);
            }
        int x = q.px(a, f), z = q.pz(a, f);
        l.o.set(x, foot - 1, z, g.stones.sett());
        BlockState door = g.pal.door().setValue(DoorBlock.FACING, q.sea.getOpposite());
        l.o.set(x, foot, z, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        l.o.set(x, foot + 1, z, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        l.o.set(x, foot + 2, z, Stonework.block(g.pal, Stonework.Use.DRESSED, Stonework.Form.STAIRS, x, foot + 2, z, 3, damp(3), 0.1).setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.FACING, q.sea.getOpposite()));
        l.o.set(q.px(a - 1, f - 2), foot, q.pz(a - 1, f - 2), Things.s(Blocks.BARREL));
        l.o.set(q.px(a - 1, f - 3), foot, q.pz(a - 1, f - 3), Things.s(Blocks.BARREL));
        l.o.set(q.px(a + 1, f - 3), foot, q.pz(a + 1, f - 3), wood);
        l.o.set(q.px(a + 1, f - 3), foot + 1, q.pz(a + 1, f - 3), Blocks.LANTERN.defaultBlockState());
    }
}
