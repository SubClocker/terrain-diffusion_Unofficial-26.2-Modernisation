package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.Plaza.Kind;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Form;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * The market place, laid out before the streets that meet on it: which kind of square a place gets, how large, and where it
 * lies. What kinds there are, their sizes and how often each comes are choices of the mod, after the squares of old towns;
 * nothing here is copied from one place.
 */
abstract class PlanMarket extends PlanSite {
    /** The squares, the main one first if there is one. */
    final List<Plaza> plazas = new ArrayList<>();

    PlanMarket(SettlementIndex.Settlement s) {
        super(s);
    }

    /** The size the main square is meant to have at {@code n} houses, in square blocks. */
    double marketArea(int n, Kind k, Plaza.Row r) {
        double[] at = {4, 6, 10, 16, 20, 30, 45, 70, 100}, a = {62, 85, 150, 270, 340, 520, 760, 1250, 1800};
        double v = a[a.length - 1];
        for (int i = 1; i < at.length; i++)
            if (n < at[i]) {
                v = a[i - 1] + (a[i] - a[i - 1]) * Math.max(0, (n - at[i - 1]) / (at[i] - at[i - 1]));
                break;
            }
        v *= r.in(0.72, 1.28) * (0.85 + 0.4 * wealth);
        if (p.form == Form.HILL) v *= 0.62;
        // a market square is measured by the houses that live from it
        double most = 70 + 14 * n + 12 * Math.max(0, n - 60);
        if (k == Kind.GREEN) most *= 1.4;
        return Math.max(62, Math.min(Math.min(2000, most), v * switch (k) {
            case GREEN -> n < 30 ? 1.7 : 1.2;
            case LENS -> n < 24 ? 0.85 : 0.65;
            case FORK -> 0.8;
            case QUAY, TERRACE -> 0.85;
            case LINKED, LONG -> 1.15;
            default -> 1;
        }));
    }

    /** Which kind of main square; null for none. */
    private Kind marketKind(int n, Plaza.Row r) {
        double u = r.next(), v = r.next();
        Tradition tr = pal.tradition();
        boolean trade = tr == Tradition.COAST || tr == Tradition.INLAND || tr == Tradition.DESERT;
        switch (p.form) {
            case HAMLET -> {
                return n < 5 || u > 0.6 ? null : v < 0.5 ? Kind.FORK : v < 0.8 ? Kind.LENS : Kind.GREEN;
            }
            case GREEN -> {
                return Kind.GREEN;
            }
            case PLANNED -> {
                return Kind.HALL;
            }
            case STREET -> {
                return n >= 26 && v < 0.5 ? Kind.LONG : u < 0.72 ? Kind.LENS : Kind.FUNNEL;
            }
            case HILL -> {
                return n < 8 ? null : u < 0.55 ? Kind.TERRACE : v < 0.4 ? Kind.LENS : v < 0.7 ? Kind.FORK : Kind.OLD;
            }
            default -> {
                if ((p.form == Form.PORT || p.form == Form.BRIDGE) && n < 9) return null;
                if (n < 14) return u < 0.3 ? Kind.FORK : u < 0.55 ? Kind.FUNNEL : u < 0.75 ? Kind.LENS : Kind.OLD;
                if (n < 34) return u < 0.44 ? Kind.OLD : u < 0.66 ? Kind.FUNNEL : u < 0.82 ? Kind.FORK : u < 0.92 ? Kind.LINKED : Kind.LENS;
                if (wealth > 0.6 && u < 0.2) return Kind.HALL;
                return u < 0.5 ? Kind.OLD : u < 0.68 ? Kind.LINKED : u < (trade ? 0.86 : 0.76) ? Kind.LONG : u < 0.93 ? Kind.FUNNEL : Kind.FORK;
            }
        }
    }

    /**
     * The market place or green: a widening where the roads meet, on the most level ground near the centre. Where the ground
     * falls the square falls with it, or lies on two levels.
     */
    void core(int n) {
        Plaza.Row r = new Plaza.Row(s.seed() ^ 0x71A2AL);
        Kind k = marketKind(n, r);
        if (k == null) return;
        double area = marketArea(n, k, r);
        if (p.form == Form.PORT && r.next() < 0.42 && quaySquare(harbour, 0, n, true)) k = Kind.QUAY;
        for (int round = 0; round < 6 && plazas.isEmpty(); round++) {
            Plaza q = search(k, Math.max(60, area * Math.pow(0.8, round)), n, SettlementIndex.mix(s.seed(), 0x5A, round));
            if (q != null) lay(q);
            else if (round == 2 && (k == Kind.LONG || k == Kind.LINKED || k == Kind.HALL && p.form != Form.PLANNED)) k = Kind.OLD;
            else if (round == 2 && k != Kind.GREEN && p.form != Form.PLANNED) k = Kind.TERRACE;
        }
        if (plazas.isEmpty()) {
            p.notes.add("no level ground for a square");
            return;
        }
        Plaza q = plazas.get(0);
        qx0 = q.x0 + 1;   // without the empty rim of its map
        qz0 = q.z0 + 1;
        qw = q.w - 2;
        qh = q.h - 2;
        qy = q.lv((int) Math.floor(q.cx), (int) Math.floor(q.cz)) + 1 >> 1;
    }

    /** Lays out a square with one side on a quay, round the {@code at} of its landing. */
    abstract boolean quaySquare(Quay q, int at, int n, boolean main);

    /** Builds a stretch of a quay. */
    abstract void quay(Quay q, int from, int to);

    /** The harbour's shore, null inland. */
    Quay harbour;

    private Plaza search(Kind k, double area, int n, long seed) {
        double best = 1e9;
        Plaza found = null;
        Plaza.Fit ground = null;
        boolean drawn = p.form == Form.PLANNED;
        int far = n < 14 ? 10 : 20;
        for (int o = 0; o < 4; o++) {   // four outlines, two along each axis
            Plaza.Row r = new Plaza.Row(seed + o);
            Plaza.Shape s = Plaza.shape(k, area, drawn ? 1 : 0.25, r);
            double turn = (o & 1) * Math.PI / 2 + (r.next() < 0.5 ? Math.PI : 0) + (drawn ? 0 : (r.next() - 0.5) * (k == Kind.HALL ? 0.1 : 0.34));
            boolean mirror = r.next() < 0.5;
            Plaza q = Plaza.place(k, s, 0.5, 0.5, turn, mirror, seed + o);
            for (int dz = -far; dz <= far; dz += 3)
                for (int dx = -far; dx <= far; dx += 3) {
                    q.move(p.centreX + dx, p.centreZ + dz);
                    Plaza.Fit f = q.fit(t, (x, z) -> l.free(x, z));
                    if (f == null) continue;
                    double fall = f.fall(), flat = k.flat() ? fall * Math.max(q.w, q.h) * 0.5 : k == Kind.TERRACE ? 2.5 - Math.min(2.5, fall * 20) : Math.max(0, fall - 0.13) * Math.max(q.w, q.h);
                    if (f.rough() > 2.2 || flat > 3.2) continue;
                    double cost = 2.2 * f.rough() + flat + 0.05 * Math.hypot(dx, dz) + 0.5 * SettlementIndex.unit(SettlementIndex.mix(seed + o, dx, dz));
                    if (cost >= best) continue;
                    best = cost;
                    ground = f;
                    found = q.copy();
                }
        }
        if (found != null) found.settle(ground);
        return found;
    }

    /** Takes the ground of a square into the layout, with the wall and the stairs of one on two levels. */
    void lay(Plaza q) {
        q.born = l.now;
        plazas.add(q);
        for (int z = q.z0; z < q.z0 + q.h; z++)
            for (int x = q.x0; x < q.x0 + q.w; x++) if (q.in(x, z) && l.at(x, z) == Layout.NONE) l.claim(x, z, Layout.SQUARE, q.lv(x, z), 0);
        if (q.rise > 0) flight(q);
    }

    /**
     * The upper level ends in a wall. One flight of steps as wide as a street goes down it, a second one where the wall is
     * long, and at one end the ground is ramped for carts.
     */
    private void flight(Plaza q) {
        Plaza.Row r = new Plaza.Row(q.seed + 77);
        Direction up = Direction.getNearest(q.ux, 0, q.uz, Direction.EAST), al = up.getClockWise();
        int len = 0;
        List<int[]> edge = new ArrayList<>();   // the lowest columns of the upper level
        for (int z = q.z0; z < q.z0 + q.h; z++)
            for (int x = q.x0; x < q.x0 + q.w; x++) if (q.in(x, z) && q.over(x + 0.5, z + 0.5) > 0 && q.in(x - q.ux, z - q.uz) && q.over(x + 0.5 - q.ux, z + 0.5 - q.uz) <= 0) edge.add(new int[]{x, z});
        edge.sort((a, b) -> (a[0] - b[0]) * al.getStepX() + (a[1] - b[1]) * al.getStepZ());
        len = edge.size();
        if (len < 6) return;
        boolean last = r.next() < 0.5;
        int ramp = len >= 13 ? 4 : 0, half = 2 * q.rise + 2;
        int stairs = len > 24 ? 2 : 1, wide = len > 16 ? 4 : 3;
        boolean[] gap = new boolean[len];
        for (int k = 0; k < stairs; k++) {
            int from = (int) ((stairs == 1 ? r.in(0.3, 0.6) : k == 0 ? 0.25 : 0.66) * (len - ramp - wide)) + (last ? 0 : ramp);
            from = Math.max(1, Math.min(len - wide - 1, from));
            for (int e = from; e < from + wide; e++) gap[e] = true;
        }
        for (int e = 0; e < len; e++) {
            int x = edge.get(e)[0], z = edge.get(e)[1];
            boolean carts = ramp > 0 && (last ? e >= len - ramp : e < ramp), cheek = ramp > 0 && (last ? e == len - ramp - 1 : e == ramp);
            if (carts || cheek) {
                // half a block to each second column or so
                for (int k = -half; k < half; k++) {
                    int cx = x + q.ux * k, cz = z + q.uz * k, v = (int) Math.round(2 * q.level + 2 * q.rise * (k + half + 0.5) / (2.0 * half)), was = l.at(cx, cz) == Layout.SQUARE ? l.lv[t.i(cx, cz)] : -9999;
                    if (was == -9999) continue;
                    if (carts) l.lv[t.i(cx, cz)] = (short) v;
                    else if (Math.abs(was - v) >= 2) {
                        l.claim(cx, cz, Layout.WALL, Math.max(was, v), 0);
                        l.surface(cx, cz, pal.dressed(), null, pal.rubble());
                    }
                }
            } else if (gap[e]) {
                for (int k = 1; k <= q.rise; k++) {
                    int cx = x - q.ux * k, cz = z - q.uz * k;
                    if (l.at(cx, cz) != Layout.SQUARE) continue;
                    l.lv[t.i(cx, cz)] = (short) (2 * (int) Math.round(q.level) + 2 * (q.rise - k + 1));
                    l.stair[t.i(cx, cz)] = (byte) (1 + up.get2DDataValue());
                }
            } else {
                l.claim(x, z, Layout.WALL, 2 * (int) Math.round(q.level) + 2 * q.rise, 0);
                l.surface(x, z, pal.dressed(), null, pal.rubble());
            }
        }
    }

    boolean hasSquare() {
        return qy != Integer.MIN_VALUE;
    }

    double midX() {
        return hasSquare() ? plazas.get(0).cx : p.centreX + 0.5;
    }

    double midZ() {
        return hasSquare() ? plazas.get(0).cz : p.centreZ + 0.5;
    }

    /**
     * Where a street from (x, z) comes into the main square: x, z, heading into it, level. Each corner takes one street
     * before any takes a second.
     */
    double[] mouth(double fromX, double fromZ) {
        return mouth(plazas.get(0), fromX, fromZ);
    }

    double[] mouth(Plaza q, double fromX, double fromZ) {
        double best = 1.9;
        double[] at = null;
        double full = Math.hypot(fromX - q.cx, fromZ - q.cz);
        for (double[] m : q.mouths) {
            double dx = fromX - m[0], dz = fromZ - m[1], off = Math.abs(Math.IEEEremainder(Math.atan2(dz, dx) - m[2] - Math.PI, 2 * Math.PI));
            double c = off / 1.25 + 0.8 * m[3] + 0.9 * (Math.hypot(dx, dz) - full) / Math.max(8, Math.sqrt(q.area)) + 0.25 * rand();
            if (c >= best) continue;
            best = c;
            at = m;
        }
        if (at != null) {
            at[3]++;
            return new double[]{at[0], at[1], at[2], levelOf(q, at[0], at[1])};
        }
        return side(q, towards(fromX, fromZ), (rand() - 0.5) * 0.5 * Math.min(q.w, q.h));
    }

    private double levelOf(Plaza q, double x, double z) {
        int cx = (int) Math.floor(x), cz = (int) Math.floor(z);
        return l.at(cx, cz) == Layout.SQUARE ? l.lv[t.i(cx, cz)] / 2.0 : q.lv(cx, cz) / 2.0;
    }

    /** The side of the square that looks towards a point. */
    Direction towards(double x, double z) {
        double dx = x - midX(), dz = z - midZ();
        return Math.abs(dx) * qh >= Math.abs(dz) * qw ? dx > 0 ? Direction.EAST : Direction.WEST : dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    double[] side(Direction d, double off) {
        return side(plazas.get(0), d, off);
    }

    /** The point on one side of a square, {@code off} from its middle, the heading into the square and the level. */
    double[] side(Plaza q, Direction d, double off) {
        boolean ax = d.getAxis() == Direction.Axis.X;
        int x = ax ? d.getStepX() > 0 ? q.x0 + q.w - 1 : q.x0 : (int) Math.floor(q.cx + off), z = !ax ? d.getStepZ() > 0 ? q.z0 + q.h - 1 : q.z0 : (int) Math.floor(q.cz + off);
        for (int k = 0; k < Math.max(q.w, q.h) && !q.in(x, z); k++) {
            x -= d.getStepX();
            z -= d.getStepZ();
        }
        return new double[]{x + 0.5, z + 0.5, Math.atan2(-d.getStepZ(), -d.getStepX()), levelOf(q, x + 0.5, z + 0.5)};
    }

    /** Whether a column belongs to any square. */
    Plaza plazaAt(int x, int z) {
        for (Plaza q : plazas) if (q.in(x, z)) return q;
        return null;
    }
}
