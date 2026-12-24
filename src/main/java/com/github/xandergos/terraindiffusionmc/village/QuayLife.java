package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;

import static com.github.xandergos.terraindiffusionmc.village.Things.s;

/**
 * Life along a quay. The strip is divided into reaches of one or two dozen blocks and each has its own business: goods are
 * landed at one, fish dries at the next, women wash at the foot of broad steps, old people sit under a row of trees, a tavern
 * has put its tables out. What a reach carries follows from {@link Quay#stage}, {@link Quay#upkeep}, sea or river, and the
 * tradition. Things stand in the rows next to the water; three columns stay free behind them for people and carts, two where
 * the quay is no wider than that.
 */
final class QuayLife {
    enum Reach { BARE, LANDING, BOATS, FISH, WASH, SEATS, TREES, TAVERN, ANGLERS }

    enum Edge { NONE, CURB, WALL, CHAINS, IRON, RAIL }

    private final PlanFurniture f;
    private final Layout l;
    private final Quay q;
    private final Palette pal;
    private final int n, rows;
    private final Plaza.Row r;
    private final Direction al, sea;
    /** Along the quay: the edge is open towards the water, for steps, ladders, jetties and boats. */
    private final boolean[] open;
    /** Where a lamp stands in the line of the edge. */
    private final boolean[] lamp;
    private final Reach[] reach;
    private int cranes, scales, jetties;

    QuayLife(PlanFurniture f, Quay q, int n, int number) {
        this.f = f;
        this.l = f.l;
        this.q = q;
        this.pal = f.pal;
        this.n = n;
        rows = Math.max(1, Math.min(3, q.deep - 3));
        r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x9C, number));
        al = SettlementPlanner.positive(q.side);
        sea = q.sea;
        open = new boolean[q.a1 - q.a0 + 1];
        reach = new Reach[open.length];
        lamp = new boolean[open.length];
    }

    /** Stage and upkeep of a quay; the only place where they are set. */
    static void develop(PlanFurniture f, Quay q, int n, int number) {
        Plaza.Row r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x9D, number));
        double v = 2.2 * f.wealth + Math.max(-0.5, Math.min(1.6, (n - 7) / 26.0)) + (f.paved ? 0.8 : 0) + (q.river ? 0 : 0.3) + 0.8 * (r.next() - 0.5);
        int least = q.kind == Quay.Kind.BANK ? 0 : q.kind == Quay.Kind.STONE ? 3 : 1, most = q.kind == Quay.Kind.BANK ? 1 : q.kind == Quay.Kind.STONE ? 5 : 3;
        q.stage = (int) Math.max(least, Math.min(most, v));
        q.upkeep = Math.max(0.05, Math.min(1, 0.3 + 0.5 * f.wealth + 0.5 * (r.next() - 0.5)));
    }

    private int x(int a, int k) {
        return q.px(a, k);
    }

    private int z(int a, int k) {
        return q.pz(a, k);
    }

    private boolean is(int a, int k) {
        byte b = l.at(x(a, k), z(a, k));
        return q.at(a) && (b == Layout.QUAY || b == Layout.QUAY_EDGE) && !l.taken(x(a, k), z(a, k)) && !f.over(x(a, k), z(a, k));
    }

    /** Whether {@code len} by {@code deep} columns are free from row {@code back} on, level, clear of trunks, with room to pass behind. */
    private boolean fits(int a, int len, int back, int deep) {
        int y = q.lvAt(a);
        if ((y & 1) != 0) return false;
        for (int e = a; e < a + len; e++) {
            int w = q.frontAt(e);
            if (w != q.frontAt(a) || q.lvAt(e) != y) return false;
            for (int k = 0; k < deep; k++) if (!is(e, w - back + k) || l.trunk(x(e, w - back + k), z(e, w - back + k)) || l.lv[l.t.i(x(e, w - back + k), z(e, w - back + k))] != y) return false;
            int free = 0;
            for (int k = back + 1; k < 9; k++) {
                int cx = x(e, w - k), cz = z(e, w - k);
                if (!l.walkable(cx, cz) || l.taken(cx, cz)) break;
                free++;
            }
            if (free < Math.min(3, q.deep - 1)) return false;
        }
        return true;
    }

    /** The first place in a stretch where something fits, looking on from {@code from}; NO without. */
    private int find(int from, int to, int len, int back, int deep) {
        for (int a = from; a + len <= to; a++) if (fits(a, len, back, deep)) return a;
        return NO;
    }

    private static final int NO = -9999;

    private int[] rect(int a, int len, int back, int deep) {
        int w = q.frontAt(a), ax = x(a, w - back), az = z(a, w - back), bx = x(a + len - 1, w - back + deep - 1), bz = z(a + len - 1, w - back + deep - 1);
        return new int[]{Math.min(ax, bx), Math.min(az, bz), Math.abs(ax - bx) + 1, Math.abs(az - bz) + 1};
    }

    void run() {
        int lo = q.end(-1), hi = q.end(1);
        if (hi - lo < 6) {
            ashore();
            return;
        }
        // landing stages first: they need the widest gap
        if (!q.river) for (int k = 0; k < 30 && jetties < 1 + n / 22; k++) {
            int a = lo + 4 + (int) (r.next() * Math.max(1, hi - lo - 8));
            if (f.jetty(q, a, 9 + (int) (r.next() * 7), k)) {
                jetties++;
                gap(a - 1, a + 2);
            }
        }
        Reach last = null;
        for (int a = lo; a <= hi; ) {
            int len = 12 + (int) (r.next() * 11), to = Math.min(hi + 1, a + len);
            if (hi + 1 - to < 8) to = hi + 1;
            Reach k = choose(a, to, last);
            // a poor sea quay lives by its fish: at the latest the last stretch dries it
            if (!q.river && q.stage < 4 && to == hi + 1 && k != Reach.TAVERN && !Arrays.asList(reach).contains(Reach.FISH)) k = Reach.FISH;
            for (int e = a; e < to; e++) reach[e - q.a0] = k;
            fill(k, a, to);
            last = k;
            a = to;
        }
        lamps(lo, hi);
        odds(lo, hi);
        gaps(lo, hi);
        edge(lo, hi);
        face(lo, hi);
        ashore();
    }

    /** Small things in the gaps between the others, more of them on a quay that lives by fishing than on a rich one kept clear. */
    private void odds(int lo, int hi) {
        for (int a = lo + 2 + (int) (r.next() * 4); a < hi - 2; a++) {
            Reach k = reach[a - q.a0];
            if (k == Reach.SEATS || k == Reach.TREES || k == Reach.TAVERN || rows == 1 && open[a - q.a0]) continue;
            int len = r.next() < 0.6 && fits(a, 2, rows - 1, 1) && !(rows == 1 && open[a + 1 - q.a0]) ? 2 : 1, w = q.frontAt(a) - rows + 1, e = al == q.side ? a : a + len - 1;
            if (!fits(a, len, rows - 1, 1)) continue;
            Wares.odd(l, x(e, w), z(e, w), q.yAt(a), al, len, !q.river, q.stage, pal, r.own());
            a += len + (q.stage < 3 ? 2 + (int) (r.next() * 4) : 4 + (int) (r.next() * 11));
        }
    }

    /**
     * Where a stretch found no room for what it is for, as on a bank that runs askew, single things break the long empty row:
     * a bush in the ground where one sits and strolls, else what lies about on a quay.
     */
    private void gaps(int lo, int hi) {
        for (int a = lo, since = lo; a <= hi; a++) {
            if (stands(a)) since = a;
            if (a - since < 9) continue;
            for (int e = a - 3; e <= a; e++) {
                if (rows == 1 && open[e - q.a0] || !fits(e, 1, rows - 1, 1)) continue;
                int w = q.frontAt(e) - rows + 1;
                Reach k = reach[e - q.a0];
                if (q.stage >= 2 && (k == Reach.SEATS || k == Reach.TREES || k == Reach.TAVERN || k == Reach.BARE)) Greens.bed(l, x(e, w), z(e, w), q.yAt(e), al, 1, pal, f.p.tAnn, r.own());
                else Wares.odd(l, x(e, w), z(e, w), q.yAt(e), al, 1, !q.river, q.stage, pal, r.own());
                l.take(x(e, w), z(e, w));
                since = e;
                break;
            }
        }
    }

    /** Whether anything stands on the quay at a place along it. */
    private boolean stands(int a) {
        if (!q.at(a)) return true;
        for (int k = 0, y = q.yAt(a); k < q.deep; k++) {
            BlockState s = l.o.get(x(a, q.frontAt(a) - k), y, z(a, q.frontAt(a) - k));
            if (s != null && !s.isAir()) return true;
        }
        return false;
    }

    private void gap(int a, int b) {
        for (int e = Math.max(q.a0, a); e <= Math.min(q.a1, b); e++) open[e - q.a0] = true;
    }

    // ================================================================================================ what a reach is for

    private Reach choose(int a, int b, Reach last) {
        for (Plot p : f.plots)
            if (p.type == BuildingType.TAVERN || p.type == BuildingType.INN || p.type == BuildingType.HOTEL) {
                int at = q.along(p.wx(p.w / 2, -1) + 0.5, p.wz(p.w / 2, -1) + 0.5);
                if (at >= a + 2 && at < b - 2 && q.at(at) && l.at(p.wx(p.w / 2, -2), p.wz(p.w / 2, -2)) == Layout.QUAY && last != Reach.TAVERN) return Reach.TAVERN;
            }
        Tradition tr = pal.tradition();
        boolean trees = q.stage >= 3 && tr != Tradition.NORTH_COAST;
        double[] w = q.river
                ? new double[]{1.2, q.stage >= 2 && q.stage < 5 ? 1 : 0.5, 1.2, 0.3, 1.6, 1.7, trees ? 2.4 : 0, 0, 1.2}
                : new double[]{0.7, 2.2 + 0.4 * q.stage, 2, q.stage < 4 ? 2.6 : 1.2, 0.6, 1.2, trees ? 0.9 : 0, 0, 0.5};
        if (q.a1 - q.a0 < 90) w[0] *= 0.3;
        if (last != null) w[last.ordinal()] = 0;
        double sum = 0, u = r.next();
        for (double e : w) sum += e;
        for (int i = 0; i < w.length; i++) if ((u -= w[i] / sum) < 0) return Reach.values()[i];
        return Reach.BARE;
    }

    private void fill(Reach k, int a, int b) {
        switch (k) {
            case LANDING -> landing(a, b);
            case BOATS -> boats(a, b);
            case FISH -> fish(a, b);
            case WASH -> wash(a, b);
            case SEATS -> seats(a, b);
            case TREES -> trees(a, b);
            case TAVERN -> tables(a, b);
            case ANGLERS -> anglers(a, b);
            default -> {
                if (q.kind != Quay.Kind.BANK && r.next() < 0.5) steps(a + 3, b - 5, 0);
            }
        }
    }

    private Wares.Goods goods() {
        double u = r.next();
        boolean dry = pal.arid();
        if (pal.wooded() && u < 0.2) return Wares.Goods.TIMBER;
        if (dry && u < 0.35) return Wares.Goods.POTS;
        return u < 0.45 ? Wares.Goods.BARRELS : u < 0.66 ? Wares.Goods.CRATES : u < 0.86 ? Wares.Goods.BALES : u < 0.93 && q.stage > 2 ? Wares.Goods.STONES : u < 0.95 ? Wares.Goods.HAY : Wares.Goods.TIMBER;
    }

    private void landing(int a, int b) {
        int from = a + 1;
        if (q.kind != Quay.Kind.BANK && r.next() < 0.6) steps(a + 2, b - 5, 0);
        if (q.stage >= 3 && cranes < 1 + n / 45 && (!q.river || n >= 34)) {
            int back = Math.min(1, rows - 1), c = find(from + 2, b - 2, 3, back, 1);
            if (c != NO && l.t.wet(x(c, q.frontAt(c) + 2), z(c, q.frontAt(c) + 2))) {
                int w = q.frontAt(c);
                boolean pos = al == q.side;
                int at = pos ? c : c + 1;   // the winch stands one further along the positive axis
                Wares.crane(l, x(at, w - back), z(at, w - back), q.yAt(c), sea, al, pal, back + 2, r.next() < 0.6);
                gap(c - 1, c + 2);
                cranes++;
            }
        }
        if (q.stage >= 3 && scales == 0 && r.next() < 0.6) {
            int c = find(from, b, 3, rows - 1, 1);
            if (c != NO) {
                Wares.scales(l, x(c + 1, q.frontAt(c) - rows + 1), z(c + 1, q.frontAt(c) - rows + 1), q.yAt(c), al, pal);
                scales++;
            }
        }
        if (q.stage >= 4 && rows >= 3 && f.booths == 0 && n >= 24) {
            int c = find(from, b, 3, rows - 1, 3);
            if (c != NO) {
                int[] at = rect(c, 3, rows - 1, 3);
                Wares.booth(l, at[0], at[1], q.yAt(c), sea.getOpposite(), pal, r.own());
                f.booths++;
                from = c + 5;
            }
        }
        int most = 1 + Math.min(3, (b - a) / 7) + (q.stage >= 4 ? 1 : 0);
        Wares.Goods g = goods();
        for (int k = 0; k < most; k++) {
            int len = 2 + (int) (r.next() * 3), deep = Math.min(rows, 1 + (int) (r.next() * 2)), c = find(from + (int) (r.next() * 3), b, len, rows - 1, deep);
            if (c == NO) break;
            int[] at = rect(c, len, rows - 1, deep);
            Wares.stack(l, at[0], at[1], q.yAt(c), at[2], at[3], sea, r.next() < 0.6 ? g : goods(), pal, r.own());
            from = c + len + 1 + (int) (r.next() * 3);
        }
        moor(a, b, 1);
        ladder(a + 2, b - 2);
    }

    /** Boats alongside in a stretch. */
    private void moor(int a, int b, int most) {
        for (int k = 0, done = 0; k < 6 && done < most; k++) {
            int at = a + 3 + (int) (r.next() * Math.max(1, b - a - 6));
            if (!q.at(at) || shaded(at - 2, at + 2)) continue;
            if (!f.boat(q, at, q.frontAt(at) + 2, al, (int) (r.next() * 8))) continue;
            done++;
            gap(at - 1, at + 1);
        }
    }

    private void boats(int a, int b) {
        moor(a, b, q.river ? 1 + (int) (r.next() * 2) : 2 + (int) (r.next() * 2));
        ladder(a + 3, b - 3);
        int c = find(a + 2 + (int) (r.next() * 4), b, 3, rows - 1, 1);
        if (c != NO && r.next() < 0.7) {
            int[] at = rect(c, 2, rows - 1, 1);
            Wares.stack(l, at[0], at[1], q.yAt(c), at[2], at[3], sea, r.next() < 0.6 ? Wares.Goods.BARRELS : Wares.Goods.CRATES, pal, r.own());
        }
        c = find(a + 6 + (int) (r.next() * 5), b, 5, rows - 1, 1);
        if (c != NO && !q.river) line(c, 5, true);
    }

    private void line(int c, int len, boolean nets) {
        int w = q.frontAt(c) - rows + 1, e = al == q.side ? c : c + len - 1;
        Decor.line(l, x(e, w), z(e, w), q.yAt(c), al, len, pal, nets, r.own());
    }

    private void fish(int a, int b) {
        moor(a, b, 2);
        int from = a + 1;
        for (int k = 0; k < 1 + (b - a) / 9; k++) {
            int len = 4 + (int) (r.next() * 2), c = find(from, b, len, rows - 1, 1);
            if (c == NO) break;
            int w = q.frontAt(c) - rows + 1, e = al == q.side ? c : c + len - 1;
            if (k == 1 && r.next() < 0.7) Decor.line(l, x(e, w), z(e, w), q.yAt(c), al, len, pal, true, r.own());
            else Wares.rack(l, x(e, w), z(e, w), q.yAt(c), al, len, pal, r.own());
            from = c + len + 1;
            c = find(from, b, 3, rows - 1, 1);
            if (c == NO) break;
            w = q.frontAt(c) - rows + 1;
            e = al == q.side ? c : c + 2;
            if (r.next() < 0.6) {
                Wares.trestle(l, x(e, w), z(e, w), q.yAt(c), al, pal, true);
                from = c + 4;
            }
        }
        if (q.kind != Quay.Kind.BANK) steps(a + 3, b - 5, 0);
    }

    private void wash(int a, int b) {
        steps(a + 2, b - 7, q.stage >= 1 ? 1 : 0);
        int c = find(a + 1, b, 5, rows - 1, 1);
        if (c != NO && r.next() < 0.75) line(c, 5, false);
        c = find(a + 4 + (int) (r.next() * 6), b, 3, rows - 1, 1);
        if (c != NO) Wares.trestle(l, x(al == q.side ? c : c + 2, q.frontAt(c) - rows + 1), z(al == q.side ? c : c + 2, q.frontAt(c) - rows + 1), q.yAt(c), al, pal, false);
    }

    private void bench(int c) {
        int w = q.frontAt(c) - (rows > 1 ? 1 : 0), e = al == q.side ? c : c + 1;
        Things.bench(l, x(e, w), z(e, w), q.yAt(c), al, sea, 2, pal, q.stage >= 5 && (q.cx & 1) == 0);
    }

    private void seats(int a, int b) {
        for (int from = a + 2 + (int) (r.next() * 3); ; ) {
            int c = find(from, b, 2, rows > 1 ? 1 : 0, 1);
            if (c == NO) return;
            bench(c);
            // between the benches a tree with room to pass behind it, else a bush in the ground
            if (q.stage >= 2 && r.next() < 0.6 && fits(c + 4, 1, rows > 1 ? 1 : 0, 1)) {
                int w = q.frontAt(c + 4) - (rows > 1 ? 1 : 0), y = q.yAt(c + 4);
                Things.Tree kind = Things.treeOf(pal, false, SettlementIndex.unit(SettlementIndex.mix(f.s.seed(), q.cx, q.cz)));   // one kind to a quay
                if (q.stage >= 3 && stands(c + 4, w, y) && KeptTree.grows(l, x(c + 4, w), z(c + 4, w), kind)) {
                    Greens.pit(l, x(c + 4, w), z(c + 4, w), y, Greens.pit(q.stage, q.cx * 31L + q.cz), false, pal, f.stones, f.p.tAnn);
                    Things.tree(l, x(c + 4, w), z(c + 4, w), y, kind, Things.ageOf(0, r.own()), Things.Use.STREET, r.own());
                } else Greens.bed(l, x(c + 4, w), z(c + 4, w), y, al, 1, pal, f.p.tAnn, r.own());
            }
            from = c + 7 + (int) (r.next() * 4);
        }
    }

    /** Whether a tree has room for its bed, clear of what stands about, and a cart its way behind it. */
    private boolean stands(int a, int w, int y) {
        int x = x(a, w), z = z(a, w);
        for (int e = Math.max(q.a0, a - 2); e <= Math.min(q.a1, a + 2); e++) if (open[e - q.a0]) return false;   // a boat lies there, or steps go down
        return f.room(x, z, 4) && l.alone(x, z) && !f.stall(x, z) && !f.faces(x, z) && Greens.sits(l, x, z, y);
    }

    private void trees(int a, int b) {
        Things.Tree k = Things.treeOf(pal, r.next() < 0.5, r.next());
        if (k == Things.Tree.FRUIT) k = Things.treeOf(pal, true, 0.5);
        int gap = 7 + (int) (r.next() * 3);
        for (int c = a + 2; c < b - 1; c += gap) {
            int in = rows > 1 ? 1 : 0, y = q.yAt(c);
            // (where the bank runs askew the coping cuts into the bed: one further in)
            if (!(fits(c, 1, in, 1) && stands(c, q.frontAt(c) - in, y))) in++;
            int w = q.frontAt(c) - in;
            if (fits(c, 1, in, 1) && stands(c, w, y) && KeptTree.grows(l, x(c, w), z(c, w), k)) {
                Greens.pit(l, x(c, w), z(c, w), y, Greens.pit(q.stage, q.cx * 31L + q.cz), false, pal, f.stones, f.p.tAnn);
                Things.tree(l, x(c, w), z(c, w), y, k, Things.ageOf(0, r.own()), Things.Use.STREET, r.own());
            }
            if (c + 4 < b && fits(c + 3, 2, rows > 1 ? 1 : 0, 1)) bench(c + 3);
        }
    }

    private void tables(int a, int b) {
        for (int from = a + 1, k = 0; k < 4; k++) {
            int c = find(from, b, 3, rows - 1, 1);
            if (c == NO) return;
            int w = q.frontAt(c) - rows + 1;
            Wares.table(l, x(c + 1, w), z(c + 1, w), q.yAt(c), al, pal, q.stage >= 2, r.own());
            from = c + 4 + (int) (r.next() * 2);
        }
    }

    private void anglers(int a, int b) {
        for (int from = a + 2, k = 0; k < 2; k++) {
            int c = find(from + (int) (r.next() * 4), b, 2, 0, 1);
            if (c == NO) return;
            int w = q.frontAt(c), y = q.yAt(c);
            l.o.set(x(c, w), y, z(c, w), pal.woodStairs().setValue(StairBlock.FACING, sea.getOpposite()));
            l.o.set(x(c + 1, w), y, z(c + 1, w), r.next() < 0.5 ? Wares.barrel(Direction.UP) : s(Blocks.WATER_CAULDRON).setValue(net.minecraft.world.level.block.LayeredCauldronBlock.LEVEL, 2));
            for (int e = 0; e < 2; e++) l.take(x(c + e, w), z(c + e, w));
            from = c + 6;
        }
        if (q.kind != Quay.Kind.BANK) steps(a + 4, b - 5, 0);
    }

    // ================================================================================================ down to the water

    /** Whether a trunk stands at the edge there: where one lands and goes down to the water it stays free. */
    private boolean shaded(int a, int b) {
        for (int e = a; e <= b; e++) if (l.trunk(x(e, q.frontAt(e)), z(e, q.frontAt(e)), 2)) return true;
        return false;
    }

    /** Steps in the first place of a stretch where they can go down; {@code foot} 1: a broad shelf at the water for washing. */
    private void steps(int a, int b, int foot) {
        for (int e = a; e < b; e++) {
            if (shaded(e - 1, e + 4) || !f.steps(q, e)) continue;
            int y = q.yAt(e), drop = y - water(e), w = q.frontAt(e);
            gap(e - 1, e + drop + 1);
            boolean stage = foot == 0 && !(q.stage < 2) && r.next() < 0.4;
            if (foot == 0 && !stage) return;
            // a shelf of flags or boards along the foot of the wall
            int top = water(e) - 1, len = 5 + (int) (r.next() * 3), from = e + drop;
            for (int c = from; c < from + len; c++) if (!q.at(c) || q.frontAt(c) != w || water(c) != water(e) || !l.t.wet(x(c, w + 1), z(c, w + 1)) || !l.t.wet(x(c, w + 2), z(c, w + 2)) || l.taken(x(c, w + 1), z(c, w + 1)) || l.at(x(c, w + 1), z(c, w + 1)) != Layout.NONE || l.taken(x(c, w + 2), z(c, w + 2)) || l.at(x(c, w + 2), z(c, w + 2)) != Layout.NONE) return;
            for (int c = from; c < from + len; c++)
                for (int k = 1; k <= (stage ? 2 : 1); k++) {
                    int cx = x(c, w + k), cz = z(c, w + k);
                    if (stage) {
                        l.o.raw(cx, top, cz, pal.woodSlab().setValue(net.minecraft.world.level.block.SlabBlock.TYPE, net.minecraft.world.level.block.state.properties.SlabType.TOP).setValue(BlockStateProperties.WATERLOGGED, true));
                        if (k == 2 && (c == from || c == from + len - 1)) {
                            for (int v = top; v >= l.t.ground(cx, cz) - 1; v--) l.o.raw(cx, v, cz, pal.log());
                            l.o.set(cx, top + 1, cz, pal.fence());
                        }
                    } else {
                        for (int v = top; v >= l.t.ground(cx, cz) - 1; v--) l.o.raw(cx, v, cz, v == top ? Stonework.block(pal, Stonework.Use.DRESSED, Stonework.Form.FULL, cx, v, cz, 0, 0.9, 0.4) : pal.rubble());
                    }
                    l.take(cx, cz);
                }
            if (!stage) {
                int c = from + len - 1;
                l.o.set(x(c, w + 1), top + 1, z(c, w + 1), s(Blocks.WATER_CAULDRON).setValue(net.minecraft.world.level.block.LayeredCauldronBlock.LEVEL, 3));
                l.o.set(x(c - 1, w + 1), top + 1, z(c - 1, w + 1), Things.b((q.cx & 1) == 0 ? "white_carpet" : "light_blue_carpet"));
            } else moorAt(from + len / 2, w + 4);
            return;
        }
    }

    private void moorAt(int a, int k) {
        f.boat(q, a, k, al, (int) (r.next() * 8));
    }

    private int water(int a) {
        return f.waterAt(q, a);
    }

    /** Rungs down the wall to a boat. */
    private void ladder(int a, int b) {
        if (q.kind == Quay.Kind.BANK || b <= a) return;
        for (int k = 0; k < 8; k++) {
            int c = a + (int) (r.next() * (b - a)), w = q.frontAt(c), y = q.yAt(c), wl = water(c);
            if (!face(c) || y - wl < 1 || y - wl > 5 || (q.lvAt(c) & 1) != 0 || l.taken(x(c, w), z(c, w)) || open[c - q.a0]) continue;
            for (int v = wl - 1; v < y; v++) l.o.set(x(c, w + 1), v, z(c, w + 1), s(Blocks.LADDER).setValue(LadderBlock.FACING, sea).setValue(LadderBlock.WATERLOGGED, v < wl));
            l.take(x(c, w + 1), z(c, w + 1));
            gap(c, c);
            return;
        }
    }

    /** Whether open water lies right before the wall, and the wall goes on straight. */
    private boolean face(int a) {
        int w = q.frontAt(a);
        return q.at(a) && q.at(a - 1) && q.at(a + 1) && l.t.in(x(a, w + 1), z(a, w + 1)) && l.t.wet(x(a, w + 1), z(a, w + 1)) && l.at(x(a, w + 1), z(a, w + 1)) == Layout.NONE && !l.taken(x(a, w + 1), z(a, w + 1)) && l.at(x(a, w), z(a, w)) == Layout.QUAY_EDGE;
    }

    // ================================================================================================ edge, lamps, wall

    private void lamps(int lo, int hi) {
        if (q.stage == 0 && n < 8) return;
        double u = r.next();
        int style = q.stage < 2 ? 1 : q.stage < 4 ? u < 0.6 ? 1 : u < 0.8 ? 0 : 4 : u < 0.5 ? 4 : u < 0.8 ? 5 : 2;
        for (int a = lo + 3 + (int) (r.next() * 4); a < hi - 1; a++) {
            // at the edge itself, so that the way behind stays wide
            if (open[a - q.a0] || !fits(a, 1, 0, 1) || l.trunk(x(a, q.frontAt(a)), z(a, q.frontAt(a)))) continue;
            Things.lamp(l, x(a, q.frontAt(a)), z(a, q.frontAt(a)), q.yAt(a), sea.getOpposite(), pal, style == 0 && q.deep < 4 ? 1 : style);
            lamp[a - q.a0] = true;
            a += 10 + (int) (r.next() * 4);
        }
    }

    /** What keeps people from falling in: one sort to a quay; none where boats land. */
    private void edge(int lo, int hi) {
        double u = r.next();
        Edge e = switch (q.kind) {
            case BANK -> Edge.NONE;
            case TIMBER -> u < 0.6 ? Edge.RAIL : Edge.NONE;
            case RUBBLE -> u < 0.4 ? Edge.WALL : u < 0.6 ? Edge.RAIL : Edge.NONE;
            default -> u < 0.24 ? Edge.CURB : u < 0.5 ? Edge.CHAINS : u < 0.74 ? Edge.WALL : Edge.IRON;
        };
        // where a line of it stands at all, asked before the first block of it is put up
        boolean[] line = new boolean[hi - lo + 3], shut = new boolean[hi - lo + 3];
        int steps = 0;
        for (int a = lo; a <= hi; a++) {
            Reach k = reach[a - q.a0];
            line[a - lo + 1] = q.kind != Quay.Kind.BANK && e != Edge.NONE && k != Reach.LANDING && k != Reach.BOATS && k != Reach.FISH && k != Reach.WASH
                    && is(a, q.frontAt(a)) && !open[a - q.a0] && (q.lvAt(a) & 1) == 0;
            shut[a - lo + 1] = line[a - lo + 1] || lamp[a - q.a0] && q.kind != Quay.Kind.BANK && e != Edge.NONE;
            if (a > lo && q.frontAt(a) != q.frontAt(a - 1)) steps++;
        }
        // chains and bars hang only along straight pieces; a bank that runs askew has a kerb or a low wall all along
        Edge bent = e == Edge.IRON ? Edge.WALL : e == Edge.CHAINS ? Edge.CURB : e;
        if (steps * 6 > hi - lo) e = bent;
        boolean ok = q.upkeep > 0.35;
        for (int a = lo; a <= hi; a++) {
            int w = q.frontAt(a), cx = x(a, w), cz = z(a, w), y = q.yAt(a), i = a - lo + 1;
            if (!is(a, w) || open[a - q.a0] || (q.lvAt(a) & 1) != 0) continue;
            if (q.kind == Quay.Kind.BANK) {
                if (Math.floorMod(a, 4) == 0 && q.stage > 0) post(cx, cz, y);
                continue;
            }
            if (!line[i]) {
                if (Math.floorMod(a, 5) == 0) {
                    if (q.kind == Quay.Kind.STONE || (q.cx & 2) == 0) Things.bollard(l, cx, cz, y, pal);
                    else post(cx, cz, y);
                }
                continue;
            }
            if (!ok && SettlementIndex.unit(SettlementIndex.mix(f.s.seed(), cx, cz)) < 0.18) continue;   // broken away
            int from = a, to = a;
            while (line[from - 1 - lo + 1] && q.frontAt(from - 1) == w) from--;
            while (line[to + 1 - lo + 1] && q.frontAt(to + 1) == w) to++;
            boolean straight = to - from >= 5, end = !shut[i - 1] || !shut[i + 1] || Math.abs(q.frontAt(a - 1) - w) > 2 || Math.abs(q.frontAt(a + 1) - w) > 2;
            Edge here = straight ? e : bent;
            boolean pier = here == Edge.WALL ? end || straight && (a - from) % 5 == 2 && to - a > 1 : end || a == from || a == to || (a - from) % 4 == 0 && to - a > 1;
            rim(here, pier, cx, cz, y);
        }
        // where the bank steps in or out, the line goes round the corner block by block
        for (int a = lo; a < hi; a++) {
            int w = q.frontAt(a), next = q.frontAt(a + 1), out = next > w ? a + 1 : a, less = Math.min(w, next), more = Math.max(w, next);
            if (!shut[a - lo + 1] || !shut[a - lo + 2] || more == less || more - less > 2 || q.lvAt(a + 1) != q.lvAt(a)) continue;
            if (!ok && SettlementIndex.unit(SettlementIndex.mix(f.s.seed(), x(out, less), z(out, less))) < 0.18) continue;
            boolean walk = true;
            for (int k = 1; k < 3; k++) walk &= l.walkable(x(out, less - k), z(out, less - k)) && !l.taken(x(out, less - k), z(out, less - k));
            for (int k = less; k < more; k++) walk &= is(out, k) && l.lv[l.t.i(x(out, k), z(out, k))] == q.lvAt(out);
            if (walk) for (int k = less; k < more; k++) rim(bent, false, x(out, k), z(out, k), q.yAt(out));
        }
    }

    /** One column of what guards the edge. */
    private void rim(Edge e, boolean pier, int cx, int cz, int y) {
        switch (e) {
            case CURB -> l.o.set(cx, y, cz, Stonework.block(pal, Stonework.Use.DRESSED, Stonework.Form.SLAB, cx, y, cz, 2, 0.4, 0.5 - 0.3 * q.upkeep));
            case WALL -> l.o.set(cx, y, cz, q.kind == Quay.Kind.STONE ? stone(pier, cx, y, cz) : Things.wall(pal, f.s.seed(), cx, cz));
            case CHAINS -> l.o.set(cx, y, cz, pier ? stone(false, cx, y, cz) : s(Blocks.IRON_CHAIN).setValue(RotatedPillarBlock.AXIS, al.getAxis()));
            case IRON -> l.o.set(cx, y, cz, pier ? stone(false, cx, y, cz) : s(Blocks.IRON_BARS));
            default -> l.o.set(cx, y, cz, pal.fence());
        }
        l.take(cx, cz);
    }

    /** A stone of what guards the edge: squared, or of the same mix as the walls of the town where the local stone is soft and light. */
    private BlockState stone(boolean pier, int x, int y, int z) {
        if (!f.soft()) return pier ? pal.dressed() : pal.dressedWall();
        return Stonework.block(pal, Stonework.Use.RUBBLE, pier ? Stonework.Form.FULL : Stonework.Form.WALL, x, y, z, 1, Stonework.damp(pal, 1, sea, false, 1), 0.5 - 0.3 * q.upkeep);
    }

    /** A mooring post of oak, tarred at the top. */
    private void post(int x, int z, int y) {
        l.o.set(x, y - 1, z, pal.log());
        l.o.set(x, y, z, pal.log());
        l.take(x, z);
    }

    /** The wall seen from the water: rings, gratings, weed in the joints. */
    private void face(int lo, int hi) {
        if (q.kind == Quay.Kind.BANK) return;
        Direction in = sea.getOpposite();
        boolean stone = q.kind == Quay.Kind.STONE || q.kind == Quay.Kind.RUBBLE;
        for (int a = lo + 1; a < hi; a++) {
            if (!face(a) || open[a - q.a0]) continue;
            int w = q.frontAt(a), y = q.yAt(a) - (q.lvAt(a) & 1), wl = water(a), cx = x(a, w + 1), cz = z(a, w + 1);
            double u = SettlementIndex.unit(SettlementIndex.mix(f.s.seed() + 5, cx, cz));
            if (Math.floorMod(a, 6) == 3 && y - 2 >= wl && u < 0.7) {
                l.o.set(cx, y - 2, cz, s(Blocks.TRIPWIRE_HOOK).setValue(BlockStateProperties.HORIZONTAL_FACING, sea));
            } else if (stone && Math.floorMod(a, 17) == 8 && y - 2 >= wl) {
                l.o.set(x(a, w), wl, z(a, w), pal.dressedStairs().setValue(StairBlock.FACING, in).setValue(StairBlock.HALF, Half.TOP));   // the mouth of a drain
            } else if (stone && f.damp > 0.12 && u < 0.34 * (1.2 - q.upkeep)) {
                BlockState vine = s(Blocks.VINE).setValue(VineBlock.getPropertyForFace(in), true);
                for (int v = wl; v < y - (u < 0.1 ? 0 : 1); v++) l.o.set(cx, v, cz, vine);
            }
        }
    }

    // ================================================================================================ beside the quay

    /** Boats drawn up on the bank past the ends of a poor quay or on the beach, a rack or a net beside them. */
    private void ashore() {
        if (q.river && q.stage > 2) return;
        int most = q.river ? 1 : 2 + (q.stage < 3 ? 2 : 0), done = 0, lo = q.end(-1), hi = q.end(1);
        if (lo == Integer.MIN_VALUE) return;
        for (int k = 0; k < 160 && done < most; k++) {
            boolean left = r.next() < 0.5;
            int a = left ? lo - 5 - (int) (r.next() * 22) : hi + 5 + (int) (r.next() * 22), c = q.frontAt(Math.max(q.a0, Math.min(q.a1, a))) - 2 - (int) (r.next() * 9);
            int x = x(a, c), z = z(a, c);
            Direction h = r.next() < 0.75 ? sea : al;
            if (!dry(x, z, h)) continue;
            Wares.ashore(l, x, z, l.t.ground(x, z), r.next() < 0.3 ? h.getOpposite() : h, pal, r.own());
            done++;
            if (r.next() < 0.6) {
                int bx = x(a + 4, c), bz = z(a + 4, c), by = l.t.ground(bx, bz), len = 4;
                boolean ok = true;
                for (int e = 0; e < len; e++) ok &= dryAt(bx + sea.getStepX() * e, bz + sea.getStepZ() * e, by);
                Direction d = sea.getAxisDirection() == Direction.AxisDirection.POSITIVE ? sea : sea.getOpposite();
                int sx = d == sea ? bx : bx + sea.getStepX() * (len - 1), sz = d == sea ? bz : bz + sea.getStepZ() * (len - 1);
                if (ok && r.next() < 0.6) Wares.rack(l, sx, sz, by, d, len, pal, r.own());
                else if (ok) Decor.line(l, sx, sz, by, d, len, pal, true, r.own());
            }
        }
    }

    private boolean dryAt(int x, int z, int y) {
        return l.t.in(x, z) && l.free(x, z) && !l.taken(x, z) && !l.t.wet(x, z) && l.t.ground(x, z) == y;
    }

    private boolean dry(int x, int z, Direction h) {
        if (!l.t.in(x, z)) return false;
        int y = l.t.ground(x, z);
        if (y > q.waterY + 3) return false;
        for (int k = -3; k <= 3; k++) for (int e = -2; e <= 2; e++) if (!dryAt(x + h.getStepX() * k + h.getClockWise().getStepX() * e, z + h.getStepZ() * k + h.getClockWise().getStepZ() * e, y)) return false;
        return true;
    }

    /** What the reaches are, for tools. */
    List<String> reaches() {
        List<String> all = new ArrayList<>();
        for (int i = 0; i < reach.length; i++) if (reach[i] != null && (i == 0 || reach[i] != reach[i - 1])) all.add(reach[i].name());
        return all;
    }
}
