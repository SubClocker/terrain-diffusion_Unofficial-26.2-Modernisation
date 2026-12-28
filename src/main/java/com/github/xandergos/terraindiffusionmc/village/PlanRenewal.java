package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.Way.Front;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.level.block.state.BlockState;

/**
 * How a grown place makes room: what stands on ground worth more than itself gives way. The stages are those of the
 * burgage cycle (Conzen 1960): gardens are built over from the back lanes, wide fronts are divided into narrow ones, barns
 * and kilns move out of the middle, and poor old houses are pulled down for better ones, or two of them for one large
 * building. Church, hall, bridge, square, wells and roads stay, and so does whatever belongs to a player.
 */
abstract class PlanRenewal extends PlanGrowth {
    PlanRenewal(SettlementIndex.Settlement s) {
        super(s);
    }

    /** What one gives for a spot: most by the square and on the main street, more the bigger the place. */
    private double place(Plot q, int k) {
        double here = here(q, k);
        return (3.3 * (1 - here) + (q.rank == 0 ? 0.5 : 0) + (q.way != null && q.way.rank < 0 ? 0.4 : 0)) * Math.max(0.65, Math.min(1.15, 0.55 + k / 70.0)) * (closed || heart(k) > 0 ? 1 : 0.85);
    }

    /** What stands there is worth, 99 what stays for good. */
    double worth(Plot q) {
        double w = switch (q.type) {
            case CROFT -> 0.4;
            case COTTAGE -> 0.7;
            case BARN, STABLE, HAY_BARN, GRANARY, COOP, WOODCUTTER_YARD, KILN -> 0.2;
            case FARMHOUSE -> 0.9;
            case HOUSE -> 1.2 + 0.3 * q.variant;
            case SMITHY, SMOKEHOUSE -> 1.5;
            case ROW_HOUSE -> 2.1 + 0.1 * q.variant;
            case TOWER_HOUSE, COURTYARD_HOUSE -> 2.4 + 0.3 * q.variant;
            case HOUSE_TALL -> 3.1;
            case SHOP_HOUSE, BAKEHOUSE -> 3;
            case CORNER_HOUSE -> 3.4;
            case TENEMENT -> 3.6;
            default -> 99;
        };
        if (q.kept || q.water != 0) return 99;
        // some houses fall into neglect
        return w - (w < 90 && SettlementIndex.unit(SettlementIndex.mix(q.seed, 7, 3)) < 0.2 ? 0.6 : 0);
    }

    @Override
    boolean renew(int k) {
        if (k < 12) return false;
        if (rand() < (k < 60 ? 0.35 : 0.6) && behind(k)) return true;
        record Old(double gain, Plot q) {
        }
        List<Old> old = new ArrayList<>();
        for (Plot q : plots) {
            if (q.gone || q.front == null || l.now - q.age < 8) continue;
            double w = worth(q), gain = place(q, k) - w;
            if (w < 90 && gain > 0.75) old.add(new Old(gain + 0.6 * rand(), q));
        }
        old.sort(Comparator.comparingDouble(o -> -o.gain));
        for (int i = 0; i < Math.min(5, old.size()); i++) if (rebuild(old.get(i).q, k)) return true;
        return false;
    }

    /** Pulls one down and builds something better there, or two narrow houses on a wide front. */
    private boolean rebuild(Plot q, int k) {
        double here = here(q, k), w0 = worth(q);
        boolean yard = !q.type.dwelling();
        Way w = q.way;
        Front f = q.front;
        int had = plots.size();
        Razed z = raze(q);
        BuildingType b = null;
        int v = 0;
        for (int i = 0; i < 6 && b == null; i++) {
            int[] h = dwelling(here, k);
            Plot n = Plot.of(BuildingType.values()[h[0]], h[1], q.facing, q.gy);
            n.seed = 1;
            if (worth(n) < w0 + 0.5) continue;
            b = n.type;
            v = n.variant;
        }
        boolean row = inRows(here, k);
        if (b == null) b = row ? narrow() : BuildingType.HOUSE;
        if (!at(w, f, b, v) && !(v > 0 && at(w, f, b, 0)) && !(row && b != narrow() && at(w, f, narrow(), 0))) {
            z.back();
            return false;
        }
        // what is left of the front goes to a second house
        Front n = plots.get(plots.size() - 1).front;
        double room = f.a1 - n.a1;
        for (Front o : w.fronts) if (o != n && o.side == f.side && o.a0 >= n.a1 - 0.6 && o.a0 < f.a1 + 16) room = Math.max(room, o.a0 - n.a1);
        boolean two = room >= 6 && row && plot(new Cursor(w, f.side, 1, w.r.nearestArc(n.a1), n), narrow(), 0, 0, 0);
        if (yard) due.add(new Due(k + 1, q.type));
        note(yard ? "moved out" : two ? "front divided" : "built anew", List.of(q), had);
        return true;
    }

    /** A new house where a front was: against the neighbour before it if that is near, else where the old one began. */
    private boolean at(Way w, Front f, BuildingType b, int v) {
        Front before = null;
        int mid = w.r.nearestArc((f.a0 + f.a1) / 2);
        boolean row = inRows(here(w.r.x[mid], w.r.z[mid], count()), count());
        for (Front o : w.fronts) if (o.side == f.side && o.a1 <= f.a0 + 0.6 && (before == null || o.a1 > before.a1)) before = o;
        if (before != null && f.a0 - before.a1 < 7) {
            boolean join = b.joinable && before.plot.type.joinable && row;
            if (plot(new Cursor(w, f.side, 1, w.r.nearestArc(before.a1), before), b, v, join ? 0 : 3, 0)) return true;
            if (join && plot(new Cursor(w, f.side, 1, w.r.nearestArc(before.a1), before), b, v, 3, 0)) return true;
        }
        for (int e = 0; e < 5; e++) if (plot(new Cursor(w, f.side, 1, w.r.nearestArc(f.a0 + e), null), b, v, 0, row ? 0 : 1)) return true;
        return false;
    }

    /** A small house at the back of a deep plot, facing the lane behind it: the garden there is given up. */
    private boolean behind(int k) {
        List<Plot> deep = new ArrayList<>();
        for (Plot q : plots) if (!q.gone && !q.kept && q.water == 0 && q.garden >= 3 && q.way != null && q.type != BuildingType.CHURCH && here(q, k) < 0.75) deep.add(q);
        for (int i = 0; i < Math.min(12, deep.size()); i++) {
            Plot q = deep.get((int) (rand() * deep.size()));
            double bx = q.wx(q.w / 2, q.d + q.garden + 2) + 0.5, bz = q.wz(q.w / 2, q.d + q.garden + 2) + 0.5;
            for (Way w : ways) {
                if (w == q.way || w.rank < 1) continue;
                int j = w.r.nearest(bx, bz);
                if (Math.hypot(w.r.x[j] - bx, w.r.z[j] - bz) > 12 || j < 4 || j > w.r.n - 5 || w.r.spanAt(j) != null) continue;
                double h = w.r.heading(j);
                int side = Math.cos(h) * (q.midZ() - w.r.z[j]) - Math.sin(h) * (q.midX() - w.r.x[j]) > 0 ? 1 : -1, id = plots.indexOf(q), had = plots.size();
                Razed z = yard(q, id);
                BuildingType b = inRows(here(q, k), k) ? narrow() : BuildingType.COTTAGE;
                for (int e : new int[]{-4, 0, -8, 4})
                    if (plot(new Cursor(w, side, 1, w.r.nearestArc(Math.max(1, w.r.s[j] + e)), null), b, 0, 0, 0)) {
                        note("back of a plot built over", List.of(), had);
                        return true;
                    }
                z.back();
            }
        }
        return false;
    }

    /** Corners looked at in vain. */
    private final Map<Long, Integer> refused = new HashMap<>();

    /**
     * A house for a corner, with a front on either street. The corners of a town are its best plots, those nearest to the
     * middle are taken first; a village has one or two such houses where its roads meet. What stood there and is worth less
     * is pulled down for it.
     */
    @Override
    boolean corner(int k) {
        double heart = heart(k);
        int have = 0;
        for (Plot q : plots) if (!q.gone && q.type == BuildingType.CORNER_HOUSE) have++;
        if (k < 12 || !BuildingType.CORNER_HOUSE.joinable || heart == 0 && have >= (closed ? k / 14 : k / 30)) return false;
        record Nook(double score, Way w, int side, int step, int i) {
        }
        List<Nook> all = new ArrayList<>();
        for (List<Way> ws : List.of(lines, ways))
            for (Way w : ws) {
                if (w.rank > (heart > 0 ? 1 : 0)) continue;
                for (int side = -1; side <= 1; side += 2) {
                    if (w.only != 0 && w.only != side) continue;
                    boolean[] m = new boolean[w.r.n];
                    for (int i = 0; i < m.length; i++) m[i] = mouthAt(w, i, side);
                    for (int i = 3; i < m.length - 3; i++) {
                        if (m[i] || w.r.spanAt(i) != null || w.rank == -2 && !standing(w, i)) continue;
                        for (int step = -1; step <= 1; step += 2) {
                            if (!m[i - step]) continue;
                            double go = way(w.r.x[i], w.r.z[i]);
                            if (heart > 0 ? go > heart : go > 0.4 * span(Math.max(8, k))) continue;
                            if (refused.getOrDefault(key(w, side, step, i), 0) > 1) continue;
                            int at = Math.max(0, Math.min(w.r.n - 1, i + 6 * step));
                            double h = w.r.heading(at) + side * Math.PI / 2, off = w.r.halfAt(at) + 5;
                            Plot there = plotAt((int) Math.floor(w.r.x[at] + Math.cos(h) * off), (int) Math.floor(w.r.z[at] + Math.sin(h) * off));
                            if (there != null && (there.type == BuildingType.CORNER_HOUSE || worth(there) > 3.2 || l.now - there.age < 6)) continue;
                            all.add(new Nook(go + 10 * rand() + (there == null ? 0 : 8) + (w.rank > 0 ? 6 : 0), w, side, step, i));
                        }
                    }
                }
            }
        all.sort(Comparator.comparingDouble(o -> o.score));
        for (int q = 0; q < Math.min(6, all.size()); q++) {
            Nook o = all.get(q);
            int had = plots.size();
            if (nook(o.w, o.side, o.step, o.i)) {
                note("corner house", List.of(), had);
                return true;
            }
            // one or two small houses give way
            List<Plot> old = new ArrayList<>();
            for (int e = 2; e < 14; e += 3) {
                int at = Math.max(0, Math.min(o.w.r.n - 1, o.i + e * o.step));
                double h = o.w.r.heading(at) + o.side * Math.PI / 2;
                for (double off = o.w.r.halfAt(at) + 3; off < o.w.r.halfAt(at) + 12; off += 4) {
                    Plot b = plotAt((int) Math.floor(o.w.r.x[at] + Math.cos(h) * off), (int) Math.floor(o.w.r.z[at] + Math.sin(h) * off));
                    if (b != null && !old.contains(b)) old.add(b);
                }
            }
            boolean may = !old.isEmpty() && old.size() < 3;
            for (Plot b : old) may &= b.front != null && worth(b) < 3.2 && l.now - b.age >= 6;
            if (may) {
                List<Razed> z = new ArrayList<>();
                for (Plot b : old) z.add(raze(b));
                if (nook(o.w, o.side, o.step, o.i)) {
                    note("corner house", old, had);
                    return true;
                }
                for (int e = z.size() - 1; e >= 0; e--) z.get(e).back();
            }
            refused.merge(key(o.w, o.side, o.step, o.i), 1, Integer::sum);
        }
        return false;
    }

    private long key(Way w, int side, int step, int i) {
        return ((long) (w.rank < 0 ? 30000 + lines.indexOf(w) : w.owner) << 20 | i << 2 | (side > 0 ? 2 : 0) | (step > 0 ? 1 : 0));
    }

    /** The house at the corner itself, or as near to it as the streets let it come. */
    private boolean nook(Way w, int side, int step, int i) {
        int v = rand() < 0.45 ? 1 : rand() < 0.4 ? 2 : 0;
        for (int size : v == 0 ? new int[]{0} : new int[]{v, 0})
            for (int e = 0; e < 7; e++) {
                int at = i + step * e;
                if (at < 2 || at > w.r.n - 3) break;
                if (plot(new Cursor(w, side, step, at, null), BuildingType.CORNER_HOUSE, size, 0, 0)) return true;
            }
        return false;
    }

    @Override
    boolean makeRoom(BuildingType b, int k) {
        if (b.farm() || b.siting == BuildingType.Siting.EDGE || b.siting == BuildingType.Siting.EDGE_WOODLAND || b.siting == BuildingType.Siting.HIGH_EDGE || b == BuildingType.BOAT_SHED || b == BuildingType.WATERMILL || b == BuildingType.WASH_HOUSE || b == BuildingType.TANNERY) return false;
        List<Plot> old = new ArrayList<>();
        for (Plot q : plots) if (!q.gone && q.front != null && worth(q) < (b == BuildingType.SHOP_HOUSE ? 2.6 : 90) && q.way.rank <= 0 && here(q, k) < 0.7 && l.now - q.age >= 6) old.add(q);
        double u = rand();
        old.sort(Comparator.comparingDouble(q -> worth(q) + 3 * here(q, k) + 0.4 * SettlementIndex.unit(SettlementIndex.mix(q.seed, (long) (u * 1e9), 1))));
        for (int i = 0; i < Math.min(8, old.size()); i++) {
            Plot q = old.get(i), n = null;
            int had = plots.size();
            Way w = q.way;
            Front f = q.front;
            List<Razed> z = new ArrayList<>(List.of(raze(q)));
            boolean done = at(w, f, b, 0);
            if (!done) {
                for (Front o : w.fronts) if (o.side == f.side && Math.min(Math.abs(o.a0 - f.a1), Math.abs(o.a1 - f.a0)) < 5 && worth(o.plot) < 90) n = o.plot;
                if (n != null) {
                    Front g = n.front.a0 < f.a0 ? n.front : f;
                    z.add(raze(n));
                    done = at(w, g, b, 0);
                }
            }
            if (done) {
                note(n == null ? "a house gave way" : "two houses gave way", n == null ? List.of(q) : List.of(q, n), had);
                return true;
            }
            for (int e = z.size() - 1; e >= 0; e--) z.get(e).back();
        }
        return false;
    }

    private void note(String why, List<Plot> gone, int had) {
        history.add(new Step(l.now, why, gone, List.copyOf(plots.subList(had, plots.size()))));
    }

    // ================================================================================================ pulling down

    /** What stood on some columns, to put it back. */
    final class Razed {
        private record Col(int i, byte kind, short lv, short owner, short age, byte stair, boolean pass, short parcel, BlockState top, BlockState half, BlockState fill) {
        }

        final Plot q;
        final Plot as;
        final List<Col> cols = new ArrayList<>();

        Razed(Plot q) {
            this.q = q;
            this.as = q.copy();
        }

        void take(int i) {
            cols.add(new Col(i, l.kind[i], l.lv[i], l.owner[i], l.age[i], l.stair[i], l.pass[i], parcel[i], l.top[i], l.half[i], l.fill[i]));
            l.clear(i);
            parcel[i] = 0;
        }

        void back() {
            for (Col c : cols) {
                l.kind[c.i] = c.kind;
                l.lv[c.i] = c.lv;
                l.owner[c.i] = c.owner;
                l.age[c.i] = c.age;
                l.stair[c.i] = c.stair;
                l.pass[c.i] = c.pass;
                l.top[c.i] = c.top;
                l.half[c.i] = c.half;
                l.fill[c.i] = c.fill;
                parcel[c.i] = c.parcel;
            }
            boolean was = q.gone;
            q.become(as);
            if (was && q.front != null) q.way.fronts.add(q.front);
            if (was && q.front2 != null) q.way2.fronts.add(q.front2);
        }
    }

    /** Pulls a building down: its ground, yard and garden are free again. */
    Razed raze(Plot q) {
        Razed z = new Razed(q);
        int id = plots.indexOf(q), m = 26;
        for (int[] c : q.court) if (l.at(c[0], c[1]) == Layout.KERB || l.at(c[0], c[1]) == Layout.YARD) z.take(t.i(c[0], c[1]));
        for (int zz = q.minZ - m; zz < q.minZ + q.sizeZ() + m; zz++)
            for (int x = q.minX - m; x < q.minX + q.sizeX() + m; x++) {
                if (!t.in(x, zz)) continue;
                int i = t.i(x, zz);
                if (l.owner[i] == 1000 + id || l.owner[i] == 2000 + id || parcel[i] == id + 1) z.take(i);
            }
        q.gone = true;
        q.way.fronts.remove(q.front);
        if (q.front2 != null) q.way2.fronts.remove(q.front2);
        // a way that found no place before may find one now
        for (Way w : ways) if (!w.joined && Math.hypot(w.r.x[w.r.n - 1] - q.midX(), w.r.z[w.r.n - 1] - q.midZ()) < 60) w.tries = 0;
        return z;
    }

    @Override
    void unbuild(Plot q) {
        raze(q);
    }

    /** Gives up garden and yard behind a building. */
    private Razed yard(Plot q, int id) {
        Razed z = new Razed(q);
        int m = 26;
        for (int zz = q.minZ - m; zz < q.minZ + q.sizeZ() + m; zz++)
            for (int x = q.minX - m; x < q.minX + q.sizeX() + m; x++) {
                if (!t.in(x, zz) || q.housed(x, zz)) continue;
                int i = t.i(x, zz);
                byte k = l.kind[i];
                if ((k == Layout.GARDEN || k == Layout.YARD) && (l.owner[i] == 1000 + id || parcel[i] == id + 1) && !front(q, x, zz)) z.take(i);
            }
        if (q.facing == net.minecraft.core.Direction.SOUTH) q.minZ += q.garden;
        if (q.facing == net.minecraft.core.Direction.EAST) q.minX += q.garden;
        q.garden = 0;
        return z;
    }

    private static boolean front(Plot q, int x, int z) {
        for (int[] c : q.court) if (c[0] == x && c[1] == z) return true;
        return false;
    }
}
