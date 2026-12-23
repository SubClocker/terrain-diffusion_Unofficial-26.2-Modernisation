package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.Plaza.Kind;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Form;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * The other squares of a place, and what is built on them. A square at the landing and one before the church are laid out
 * with the first streets of a town; small courts of the neighbours, a beast market at the edge and courts behind a passage
 * come one at a time as entries of its history, on free ground beside a street or where a poor house is pulled down.
 */
abstract class PlanSquares extends PlanRenewal {
    PlanSquares(SettlementIndex.Settlement s) {
        super(s);
    }

    // ================================================================================================ with the first streets

    @Override
    void squares(int n) {
        Plaza main = plazas.isEmpty() ? null : plazas.get(0);
        if (main != null) buildOn(main, n);
        for (Plaza q : plazas) sides(q);
        if (n >= 40) {   // a town keeps the best side of its market for the hall or the church it will build
            Way best = null;
            for (Way w : lines) if (w.plaza == main && main != null && w.r.length() >= 18 && (best == null || w.r.length() > best.r.length())) best = w;
            if (best != null && lines.size() > 1) best.held = true;
        }
        double u = rand(), v = rand();
        if (harbour != null && n >= 22 && (main == null || main.kind != Kind.QUAY) && u < 0.75) quaySquare(harbour, harbour.first + (int) ((v - 0.5) * 20), n, false);
        if (harbour == null && river != null && !quays.isEmpty() && !quays.get(0).land && n >= 26 && u < 0.7) for (int e = 0; e < 4 && !quaySquare(quays.get(0), (e % 2 == 0 ? 1 : -1) * (v < 0.5 ? 1 : -1) * (13 + 5 * e), n, false); e++) ;
        // the point between two rivers is kept open as well: the ferries came in there before the bridges were built
        if (tipBank == 1 && n >= 24)
            point:
            for (Quay q : quays) {
                int at = q.along(tipX, tipZ), in = at > (q.a0 + q.a1) / 2 ? -1 : 1;
                if (bankAt(q.px(0, q.frontAt(0) - q.deep), q.pz(0, q.frontAt(0) - q.deep)) != 1) continue;
                for (int e = 0; e < 5; e++) if (quaySquare(q, Math.max(q.a0, Math.min(q.a1, at)) + in * (10 + 6 * e), n, false)) break point;
            }
        if ((n >= 28 && p.form != Form.HILL || n >= 44) && (n >= 58 || chance(1) < 0.75)) churchSquare(n);
    }

    /** Houses face a square from all its sides but the open ones; two sides that bend a little into each other are one. */
    void sides(Plaza q) {
        int n = q.corners(), first = 0;
        for (int i = n - 1; i >= 0; i--) if (turns(q, i)) first = i;
        for (int e = 0; e < n; ) {
            int i = (first + e) % n, c = 1;
            while (e + c < n && !turns(q, (i + c) % n)) c++;
            if (!q.open[i]) side(q, i, c);
            e += c;
        }
    }

    private static boolean turns(Plaza q, int i) {
        int n = q.corners(), a = (i + n - 1) % n, b = (i + 1) % n;
        double u = Math.atan2(q.zs[i] - q.zs[a], q.xs[i] - q.xs[a]), v = Math.atan2(q.zs[b] - q.zs[i], q.xs[b] - q.xs[i]);
        return q.open[a] != q.open[i] || Math.abs(Math.IEEEremainder(v - u, 2 * Math.PI)) > 0.42;
    }

    /** One line just inside the square: outside is to its left. */
    private void side(Plaza q, int i, int c) {
        int n = q.corners();
        double[][] at = new double[c + 1][];
        double len = 0;
        for (int k = 0; k <= c; k++) {
            int a = (i + k) % n, b = (i + Math.min(k, c - 1)) % n, d = (b + 1) % n;
            double l = Math.max(1e-6, Math.hypot(q.xs[d] - q.xs[b], q.zs[d] - q.zs[b])), ux = (q.xs[d] - q.xs[b]) / l, uz = (q.zs[d] - q.zs[b]) / l, in = k == 0 ? 0.5 : k == c ? -0.5 : 0;
            at[k] = new double[]{q.xs[a] + in * ux - 1.5 * uz, q.zs[a] + in * uz + 1.5 * ux};
            if (k > 0) len += Math.hypot(at[k][0] - at[k - 1][0], at[k][1] - at[k - 1][1]);
        }
        if (len < 5) return;
        Route r = Route.through(t, laneParams(), at);
        for (int k = 0; k < r.n; k++) {
            int x = (int) Math.floor(r.x[k]), z = (int) Math.floor(r.z[k]);
            r.y[k] = (l.at(x, z) == Layout.SQUARE ? l.lv[t.i(x, z)] : q.lv(x, z)) / 2.0;
        }
        Way w = new Way(-1, 0, r, null, -1);
        w.plaza = q;
        w.age = l.now;
        lines.add(w);
    }

    /** Market hall, and down the middle of a market street a row of houses that were stalls once. */
    private void buildOn(Plaza q, int n) {
        if (n < 18 || q.kind == Kind.GREEN) return;
        if (q.kind == Kind.LONG && closed && n >= 34 && row(q)) return;
        BuildingType hall = BuildingType.MARKET_HALL;
        // one of the sizes the square has room for, by its seed, then the smaller ones
        int most = n >= 60 && q.area > 900 ? 999 : q.area > 700 ? 171 : 143;
        int[] sizes = java.util.stream.IntStream.range(0, hall.variants()).filter(e -> hall.width(e) * hall.depth(e) <= most).boxed()
                .sorted(java.util.Comparator.comparingInt(e -> -hall.width(e) * hall.depth(e))).mapToInt(e -> e).toArray();
        for (int e = (int) (SettlementIndex.unit(SettlementIndex.mix(q.seed, 97, 3)) * sizes.length); e < sizes.length; e++) {
            int v = sizes[e];
            PlazaGround g = new PlazaGround(l, q, ways);
            for (int o = 0; o < 2; o++) {
                boolean wide = (Math.abs(Math.cos(q.along)) > 0.7) == (o == 0);
                Plot b = Plot.of(hall, v, wide ? Direction.EAST : Direction.SOUTH, 0);
                int[] at = g.spot(b.sizeX(), b.sizeZ(), 3, 0.35, q.seed + 5);
                if (at == null) continue;
                b.minX = at[0];
                b.minZ = at[1];
                b.gy = l.y(at[0], at[1]);
                add(b);
                return;
            }
        }
    }

    private boolean row(Plaza q) {
        boolean ax = Math.abs(Math.cos(q.along)) > 0.7;
        Plaza.Row r = new Plaza.Row(q.seed + 31);
        Direction f = ax ? r.next() < 0.5 ? Direction.NORTH : Direction.SOUTH : r.next() < 0.5 ? Direction.EAST : Direction.WEST;
        int want = 2 + (int) (r.next() * 3), v = 0, d = BuildingType.SHOP_HOUSE.depth(v), one = BuildingType.SHOP_HOUSE.width(v);
        PlazaGround g = new PlazaGround(l, q, List.of());   // the streets go round it
        for (int k = Math.min(want, (ax ? q.w : q.h) / one); k >= 2; k--) {
            int[] at = g.spot(ax ? k * one : d, ax ? d : k * one, 4, 0.8, q.seed + 6);
            if (at == null) continue;
            for (int e = 0; e < k; e++) {
                Plot b = Plot.of(BuildingType.SHOP_HOUSE, v, f, l.y(at[0], at[1]));
                b.minX = at[0] + (ax ? e * one : 0);
                b.minZ = at[1] + (ax ? 0 : e * one);
                b.rank = 0;
                b.kept = true;
                add(b);
            }
            return true;
        }
        return false;
    }

    // ================================================================================================ beside a street or a quay

    /** Whether a square may take a column: free ground, the edge of the street it lies on, a yard. */
    private boolean give(Plaza q, int x, int z, boolean yards) {
        if (l.free(x, z)) return true;
        if (!t.in(x, z) || t.wy[t.i(x, z)] != Terrain.DRY) return false;
        byte k = l.at(x, z);
        return k == Layout.STREET && q.rim(x, z) <= 2 || yards && k == Layout.YARD && !l.taken(x, z);
    }

    /**
     * A square on one side of a street at a sample of it; null where the ground does not allow it.
     *
     * @param yards how much of it may be taken from yards, 0 to 1
     */
    private Plaza beside(Kind k, double area, Way w, int i, int side, double yards, long seed) {
        Route r = w.r;
        double h = r.heading(i) + (side > 0 ? 0 : Math.PI), snap = Math.round(h / (Math.PI / 2)) * (Math.PI / 2), half = r.halfAt(i);
        // a church stands square to its place, and houses stand along the axes
        if (k == Kind.CHURCH && Math.abs(Math.IEEEremainder(h - snap, 2 * Math.PI)) > 0.62) return null;
        if (k == Kind.CHURCH || Math.abs(Math.IEEEremainder(h - snap, 2 * Math.PI)) < 0.3) h = snap;
        double x = r.x[i] - Math.sin(h) * half, z = r.z[i] + Math.cos(h) * half;
        Plaza q = Plaza.place(k, Plaza.shape(k, area, k == Kind.CHURCH ? 0.5 : 0.3, new Plaza.Row(seed)), x, z, h, false, seed);
        Plaza.Fit f = q.fit(t, (a, b) -> give(q, a, b, yards > 0));
        double at = l.lv[t.near((int) Math.floor(r.x[i]), (int) Math.floor(r.z[i]))] / 2.0;
        if (f == null || f.rough() > 1.7 || Math.abs(f.mean() - at) > 2.6 || k != Kind.CHURCH && k != Kind.COURT && k != Kind.ANIMALS && f.fall() > 0.1 || f.fall() > 0.2) return null;
        if (yards > 0) {
            int n = 0;
            for (int cz = q.z0; cz < q.z0 + q.h; cz++) for (int cx = q.x0; cx < q.x0 + q.w; cx++) if (q.in(cx, cz) && l.at(cx, cz) == Layout.YARD) n++;
            if (n > yards * q.area) return null;
        }
        q.settle(f);
        // its ground goes on from that of the street
        q.level += at - (q.level + q.gx * (x - q.cx) + q.gz * (z - q.cz));
        q.level = Math.round(2 * q.level) / 2.0;
        return q;
    }

    /** Takes the ground, out of yards as well. */
    private void take(Plaza q) {
        for (int z = q.z0; z < q.z0 + q.h; z++)
            for (int x = q.x0; x < q.x0 + q.w; x++) if (q.in(x, z) && l.at(x, z) == Layout.YARD) giveUp(t.i(x, z));
        lay(q);
        sides(q);
    }

    /** Blocks from a point to the nearest square. */
    private double toPlaza(double x, double z) {
        double d = 1e9;
        for (Plaza q : plazas) d = Math.min(d, Math.hypot(q.cx - x, q.cz - z) - 0.5 * Math.sqrt(q.area));
        return d;
    }

    /** The open ground before the church, on a main street some way from the market. */
    private void churchSquare(int n) {
        Plaza.Row r = new Plaza.Row(s.seed() ^ 0x6C1L);
        double area = n < 40 ? 250 : n < 58 ? 370 : n < 84 || wealth < 0.6 ? 580 : 960;
        for (int round = 0; round < 3; round++, area *= 0.72) {
            Plaza best = null;
            double bc = 1e9;
            for (Way w : ways) {
                if (w.rank != 0) continue;
                for (int i = 8; i < w.r.n - 8; i += 4)
                    for (int side = -1; side <= 1; side += 2) {
                        if (w.r.spanAt(i) != null || bankAt(w.r.x[i], w.r.z[i]) > 1) continue;
                        double off = plazas.isEmpty() ? way(w.r.x[i], w.r.z[i]) : toPlaza(w.r.x[i], w.r.z[i]);
                        if (off < 16 || off > 62) continue;
                        double c = Math.abs(off - 30) / 14 + 0.6 * r.next() - (tipBank == 1 ? 1.5 * Math.max(0, 1 - Math.hypot(w.r.x[i] - tipX, w.r.z[i] - tipZ) / 80) : 0);
                        if (c >= bc) continue;
                        Plaza q = beside(Kind.CHURCH, area, w, i, side, 0, SettlementIndex.mix(s.seed(), 0xC8, 64 * i + 2 * w.owner + side));
                        // behind it the church itself needs ground
                        if (q == null || !behind(q, n >= 58 ? 40 : 26)) continue;
                        bc = c;
                        best = q;
                    }
            }
            if (best == null) continue;
            take(best);
            return;
        }
    }

    /** Whether free, fairly level ground lies beyond the far side of a square. */
    private boolean behind(Plaza q, int deep) {
        double dx = -Math.sin(q.along), dz = Math.cos(q.along), g0 = q.level;
        for (int k = 0; k < deep; k += 5)
            for (int e = -8; e <= 8; e += 4) {
                double off = 0.5 * Math.min(q.w, q.h) + 1 + k;
                int x = (int) Math.floor(q.cx + dx * off + Math.cos(q.along) * e), z = (int) Math.floor(q.cz + dz * off + Math.sin(q.along) * e);
                if (!q.in(x, z) && (!l.free(x, z) || Math.abs(t.ground(x, z) - g0) > 5)) return false;
            }
        return true;
    }

    /** The square at the water's edge: one side of it is the quay. */
    @Override
    boolean quaySquare(Quay q, int at, int n, boolean main) {
        Plaza.Row r = new Plaza.Row(SettlementIndex.mix(s.seed(), 0x9A, at));
        double area = Math.max(70, (main ? marketArea(n, Kind.QUAY, r) : 90 + 5.5 * n) * (0.8 + 0.4 * r.next()));
        for (int round = 0; round < 10; round++) {
            int a = at + (round % 5 - 2) * 4 * (round % 2 == 0 ? 1 : -1);
            double size = area * (round < 5 ? 1 : 0.6), wide = Math.sqrt(size) * 0.7;
            if (a - wide < q.a0 + 2 || a + wide > q.a1 - 2) continue;
            int f = -999, part = (int) wide;
            boolean ok = true;
            for (int e = -part; e <= part; e++) {
                ok &= q.could(a + e);
                f = Math.max(f, q.frontAt(a + e));
            }
            if (!ok) continue;
            Direction in = q.sea.getOpposite();
            double x = q.px(a, f - q.deep) + 0.5 - 0.5 * in.getStepX(), z = q.pz(a, f - q.deep) + 0.5 - 0.5 * in.getStepZ();
            // u along the water with the land to its right
            double h = Math.atan2(in.getStepZ(), in.getStepX()) - Math.PI / 2;
            long seed = SettlementIndex.mix(s.seed(), 0x9B, round);
            Plaza w = Plaza.place(Kind.QUAY, Plaza.shape(Kind.QUAY, size, 0.4, new Plaza.Row(seed)), x, z, h, false, seed);
            Plaza.Fit g = w.fit(t, (cx, cz) -> {
                if (l.free(cx, cz)) return true;
                if (!t.in(cx, cz)) return false;
                int c = q.along(cx + 0.5, cz + 0.5), k = (cx - q.cx) * q.sea.getStepX() + (cz - q.cz) * q.sea.getStepZ();
                return q.could(c) && k > q.frontAt(c) - q.deep && k <= q.frontAt(c) && (l.at(cx, cz) == Layout.NONE || l.at(cx, cz) == Layout.QUAY || l.at(cx, cz) == Layout.QUAY_EDGE) || l.at(cx, cz) == Layout.STREET;
            });
            double lv = q.lvAt(a) / 2.0;
            if (g == null || g.rough() > 2.2 || Math.abs(g.mean() - lv) > 3.2 || g.fall() > 0.24) continue;
            quay(q, a - part - 3, a + part + 3);
            if (main) q.first = a;
            w.level = lv;
            if (g.mean() - lv > 1.2) {   // it climbs a little from the water
                double up = Math.min(0.12, (g.mean() - lv) / Math.min(w.w, w.h));
                w.gx = in.getStepX() * up;
                w.gz = in.getStepZ() * up;
                w.level = Math.round(2 * (lv + up * Math.hypot(w.cx - x, w.cz - z))) / 2.0;
            }
            lay(w);
            if (!main) sides(w);
            return true;
        }
        return false;
    }

    // ================================================================================================ in the course of time

    private final int[] next = new int[Kind.values().length];

    /** A number of the place itself, the same at every size. */
    private double chance(int what) {
        return SettlementIndex.unit(SettlementIndex.mix(s.seed(), 0x5C, what));
    }

    private int wanted(Kind k, int n) {
        Tradition tr = pal.tradition();
        boolean herds = tr == Tradition.STEPPE || tr == Tradition.SAVANNA || tr == Tradition.DESERT;
        return switch (k) {
            case ANIMALS -> n >= (herds ? 11 : 21) + (int) (8 * chance(2)) && busy() && chance(3) < (herds ? 0.85 : 0.65) ? 1 : 0;
            case COURT -> (int) Math.max(0, (n - 6 - 18 * chance(4)) / (closed ? 13 : 20));
            case PASSAGE -> closed ? (int) Math.max(0, (n - 22 * chance(5)) / 32) : 0;
            default -> 0;
        };
    }

    private boolean busy() {
        for (Entry e : entries) if (e.cls() <= RoadNetwork.ROAD) return true;
        return false;
    }

    /** Lays out one more square where the place has outgrown those it has. */
    @Override
    boolean plaza(int k) {
        for (Kind d : new Kind[]{Kind.ANIMALS, Kind.COURT, Kind.PASSAGE}) {
            if (k < next[d.ordinal()]) continue;
            int had = 0;
            for (Plaza q : plazas) if (q.kind == d) had++;
            if (had >= wanted(d, k)) continue;
            boolean done = switch (d) {
                case ANIMALS -> animals(k);
                case COURT -> court(k) || instead(k);
                default -> passage(k);
            };
            next[d.ordinal()] = k + (done ? 2 : 4);
            if (done) return true;
        }
        return false;
    }

    private void told(String why, List<Plot> gone, int had) {
        history.add(new Step(l.now, why, gone, List.copyOf(plots.subList(had, plots.size()))));
    }

    /** At the edge, on the busiest road: a wide place of trodden earth. */
    private boolean animals(int k) {
        double area = Math.min(1100, 260 + 9 * k) * (0.8 + 0.5 * rand());
        for (int round = 0; round < 3; round++, area *= 0.7) {
            Plaza best = null;
            double bc = 1e9;
            for (Way w : ways) {
                if (w.rank != 0 || w.age != 0) continue;
                double cls = w.link == null ? 1.5 : w.link.cls * 0.5;
                for (int i = 10; i < w.r.n - 10; i += 5)
                    for (int side = -1; side <= 1; side += 2) {
                        double here = here(w.r.x[i], w.r.z[i], k);
                        if (here < 0.55 || here > 1.25 || w.r.spanAt(i) != null || toPlaza(w.r.x[i], w.r.z[i]) < 26 || bankAt(w.r.x[i], w.r.z[i]) == 2) continue;
                        double c = cls + 2.5 * Math.abs(here - 0.95) + 0.5 * rand();
                        if (c >= bc) continue;
                        Plaza q = beside(Kind.ANIMALS, area, w, i, side, 0, SettlementIndex.mix(s.seed(), 0xA7, 64 * i + 2 * w.owner + side));
                        if (q == null) continue;
                        bc = c;
                        best = q;
                    }
            }
            if (best == null) continue;
            take(best);
            told("a beast market laid out", List.of(), plots.size());
            return true;
        }
        return false;
    }

    /** How many houses round a point have no square near them. */
    private int without(double x, double z) {
        int n = 0;
        for (Plot q : plots) if (!q.gone && q.type.counts() && Math.hypot(q.midX() - x, q.midZ() - z) < 34 && toPlaza(q.midX(), q.midZ()) > 20) n++;
        return n;
    }

    /** A court for the neighbours on free ground beside a lane. */
    private boolean court(int k) {
        record At(double score, Way w, int i, int side) {
        }
        List<At> all = new ArrayList<>();
        for (Way w : ways) {
            if (w.age >= l.now) continue;
            for (int i = 6; i < w.r.n - 6; i += 4) {
                double x = w.r.x[i], z = w.r.z[i];
                if (w.r.spanAt(i) != null || toPlaza(x, z) < 30 || here(x, z, k) > 1) continue;
                int n = without(x, z);
                if (n < 5) continue;
                for (int side = -1; side <= 1; side += 2) all.add(new At(n + (w.rank == 0 ? -2 : 0) + 3 * rand(), w, i, side));
            }
        }
        all.sort(java.util.Comparator.comparingDouble(a -> -a.score));
        for (int e = 0; e < Math.min(40, all.size()); e++) {
            At a = all.get(e);
            Plaza q = beside(Kind.COURT, 74 + 95 * rand() + 30 * wealth, a.w, a.i, a.side, 0.5, SettlementIndex.mix(rng, 3, e));
            if (q == null) continue;
            take(q);
            told("a court laid out", List.of(), plots.size());
            return true;
        }
        return false;
    }

    /** Where the houses stand close, one of the poorer ones is pulled down for it. */
    private boolean instead(int k) {
        record Old(double score, Plot q) {
        }
        List<Old> old = new ArrayList<>();
        for (Plot q : plots) {
            if (q.gone || q.front == null || !q.way.street() || worth(q) > 2.5 || l.now - q.age < 10 || here(q, k) > 0.9 || toPlaza(q.midX(), q.midZ()) < 30) continue;
            int n = without(q.midX(), q.midZ());
            if (n >= 6) old.add(new Old(n - 2 * worth(q) + 2 * rand(), q));
        }
        old.sort(java.util.Comparator.comparingDouble(a -> -a.score));
        for (int e = 0; e < Math.min(6, old.size()); e++) {
            Plot q = old.get(e).q;
            Razed z = raze(q);
            int i = q.way.r.nearestArc((q.front.a0 + q.front.a1) / 2);
            for (double area = q.w * (q.d + 2) * 1.25; area > 58; area *= 0.8) {
                Plaza c = beside(Kind.COURT, area, q.way, i, q.front.side, 0.35, SettlementIndex.mix(rng, 5, e));
                if (c == null) continue;
                take(c);
                told("a house gave way to a square", List.of(q), plots.size());
                return true;
            }
            z.back();
        }
        return false;
    }

    /** A court behind the houses, with a passage through one of them as its only way in. */
    private boolean passage(int k) {
        for (int e = 0; e < 60; e++) {
            List<Way> all = new ArrayList<>(ways);
            all.addAll(lines);
            Way w = all.get((int) (rand() * all.size()));
            int i = (int) (rand() * w.r.n), side = w.only != 0 ? w.only : rand() < 0.5 ? -1 : 1, v = rand() < 0.5 ? 0 : 1;
            if (w.rank > 1 || w.rank == -2 && !standing(w, i) || i < 4 || i > w.r.n - 5 || here(w.r.x[i], w.r.z[i], k) > 0.75 || w.r.spanAt(i) != null) continue;
            int had = plots.size();
            if (!plot(w, i, side, BuildingType.PASSAGE_HOUSE, v)) continue;
            Plot q = plots.get(had);
            int back = q.d + q.garden;
            // the lane through the house is three wide, from its second column
            double lane = 2.5, far = back + 0.5;
            for (int s2 = 0; s2 < 4; s2++) {
                long seed = SettlementIndex.mix(rng, e, s2);
                Plaza.Shape s = Plaza.shape(Kind.PASSAGE, 80 + 90 * rand(), 0.5, new Plaza.Row(seed));
                // set down so that the lane comes out near one end of its first side
                double wide = s.at.get(1)[0] - s.at.get(0)[0], off = (wide / 2 - 2.6) * (s2 % 2 == 0 ? -1 : 1);
                double u = Math.atan2(q.facing.getStepZ(), q.facing.getStepX()) + Math.PI / 2, bx = mid(q, lane, far, true), bz = mid(q, lane, far, false);
                Plaza c = Plaza.place(Kind.PASSAGE, s, bx + Math.cos(u) * off + q.facing.getStepX() * -0.9, bz + Math.sin(u) * off + q.facing.getStepZ() * -0.9, u, false, seed);
                Plaza.Fit f = c.fit(t, (x, z) -> give(c, x, z, true) && l.at(x, z) != Layout.STREET || q.garden > 0 && l.at(x, z) == Layout.GARDEN && l.owner[t.i(x, z)] == 1000 + had);
                if (f == null || f.rough() > 1.5 || Math.abs(f.mean() - q.gy) > 1.6) continue;
                c.level = q.gy;
                for (int z = c.z0; z < c.z0 + c.h; z++) for (int x = c.x0; x < c.x0 + c.w; x++) if (c.in(x, z) && l.at(x, z) == Layout.GARDEN) giveUp(t.i(x, z));
                dropGarden(q);
                take(c);
                c.mouths.add(new double[]{bx, bz, u + Math.PI / 2, 1});
                told("a court behind a passage", List.of(), had);
                return true;
            }
            raze(q);
            plots.remove(had);
        }
        return false;
    }

    private static void dropGarden(Plot q) {
        if (q.facing == Direction.SOUTH) q.minZ += q.garden;
        if (q.facing == Direction.EAST) q.minX += q.garden;
        q.garden = 0;
    }

    /** World coordinate of a point in a plot's own frame. */
    private static double mid(Plot q, double lx, double lz, boolean x) {
        int ax = q.wx(0, 0), az = q.wz(0, 0), ux = q.wx(1, 0) - ax, uz = q.wz(1, 0) - az, vx = q.wx(0, 1) - ax, vz = q.wz(0, 1) - az;
        return x ? ax + 0.5 + (lx - 0.5) * ux + (lz - 0.5) * vx : az + 0.5 + (lx - 0.5) * uz + (lz - 0.5) * vz;
    }
}
