package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Footbridges by themselves in open country: where a field lane or a path between two hamlets crosses a small stream. Carts
 * drive through the water beside them; every lane has its own, but never two within {@link #APART} blocks, so a lane that
 * winds along a brook has one and fords the rest.
 *
 * <p>The lanes are known from the plan of their village, the streams only from the finished ground. So the footbridges are
 * worked out for one terrain tile at a time ({@link #of}), from this tile alone, and every chunk that asks gets the same ones;
 * one that would reach into the next tile is left out.
 */
final class LoneBridges {
    static final LoneBridges NONE = new LoneBridges(null);
    private static final int APART = 48, REACH = 22;

    /** The ground while they are worked out; afterwards only the columns they take are kept. */
    private Layout l;
    private final LongOpenHashSet takes = new LongOpenHashSet();
    private Overlay.Baked work = Overlay.Baked.NONE;
    /** Both ends of each and its deck, for those who check them: x, z and level of each point of the way over. */
    final List<Crossings.Path> paths = new ArrayList<>();
    /** Their kinds, spans and places, one for each path. */
    final List<Footbridges> built = new ArrayList<>();

    private LoneBridges(Layout l) {
        this.l = l;
    }

    /** Whether a column belongs to one of them, in the world's own frame. */
    boolean takes(int x, int z) {
        return takes.contains((long) x << 32 | z & 0xFFFFFFFFL);
    }

    void draw(BlockSink sink, int chunkX, int chunkZ) {
        if (work.touches(chunkX, chunkZ)) work.draw(sink, chunkX, chunkZ);
    }

    /** The footbridges of a village's field lanes in the terrain tile at (tx, tz). */
    static LoneBridges of(SettlementPlan p, int tx, int tz, int shift) {
        int T = Terrain.size();
        Terrain t = null;
        RoadTile roads = null;
        List<Homestead> farms = List.of();
        LoneBridges all = null;
        List<double[]> had = new ArrayList<>();
        for (double[] q : p.land.net.lanes) {
            double run = 0;   // since the last dry point
            double[] dry = null;
            for (int i = 2; i < q.length; i += 2) {
                double ax = q[i - 2] + shift, az = q[i - 1], bx = q[i] + shift, bz = q[i + 1], len = Math.hypot(bx - ax, bz - az);
                if (Math.max(ax, bx) < tx || Math.min(ax, bx) >= tx + T || Math.max(az, bz) < tz || Math.min(az, bz) >= tz + T) {
                    dry = null;
                    continue;
                }
                if (t == null) {
                    t = Terrain.tile(tx, tz);
                    roads = RoadNetwork.enabled() ? RoadTile.tile(tx, tz) : null;
                    farms = p.land.steads(p, tx + T / 2, tz + T / 2, T, shift);
                }
                for (double s = 0; s < len; s += 0.5) {
                    double x = ax + (bx - ax) * s / len, z = az + (bz - az) * s / len;
                    int cx = (int) Math.floor(x), cz = (int) Math.floor(z);
                    if (!t.in(cx, cz)) {
                        dry = null;
                        continue;
                    }
                    if (t.wy[t.i(cx, cz)] != Terrain.DRY) {
                        run += 0.5;
                        continue;
                    }
                    if (dry != null && run > 0 && run < 16) {
                        double mx = (dry[0] + x) / 2, mz = (dry[1] + z) / 2;
                        boolean near = mx - tx < REACH || mz - tz < REACH || mx - tx > T - REACH || mz - tz > T - REACH;
                        for (double[] h : had) near |= Math.hypot(h[0] - mx, h[1] - mz) < APART;
                        if (!near) {
                            if (all == null) all = new LoneBridges(new Layout(t));
                            if (all.over(p, q, mx, mz, shift, roads, farms)) had.add(new double[]{mx, mz});
                        }
                    }
                    run = 0;
                    dry = new double[]{x, z};
                }
            }
        }
        if (had.isEmpty()) return NONE;
        all.l.emit();
        all.work = all.l.o.bake();
        for (int i = 0; i < T * T; i++) if (all.l.kind[i] != Layout.NONE) all.takes.add((long) (tx + i % T) << 32 | tz + i / T & 0xFFFFFFFFL);
        all.l = null;
        return all;
    }

    /** Builds one near the point (mx, mz) of a lane if the ground lets it stand there. */
    private boolean over(SettlementPlan p, double[] lane, double mx, double mz, int shift, RoadTile roads, List<Homestead> farms) {
        Terrain t = l.t;
        Palette pal = Things.works(p.palette);
        long seed = SettlementIndex.mix(p.settlement.seed() + 43, (long) Math.floor(mx) - shift, (long) Math.floor(mz));
        double rich = Math.max(0, Math.min(1, p.placedBuildings / 90.0 + 0.4 * SettlementIndex.unit(seed) - 0.05)), custom = SettlementIndex.unit(SettlementIndex.mix(p.settlement.seed(), 41, 7));
        Footbridges best = null;
        double least = 1e9;
        for (int o = 0; o < 2; o++) {
            boolean ax = o == 0;
            int c = (int) Math.floor(ax ? mx : mz), k = (int) Math.floor(ax ? mz : mx);
            for (int d = -4; d <= 4; d++)
                for (int e = -3; e <= 3; e++) {
                    if (!wet(t, ax, k + d, c + e)) continue;
                    Footbridges.Site s = Crossings.site(t, ax, k + d, 1, c + e);
                    if (s == null || s.span() > 2 * s.width() + 2) break;
                    Footbridges.Job job = new Footbridges.Job(pal, rich, false, false, seed);
                    double off = Math.max(off(lane, s, s.from() - 2, shift), off(lane, s, s.to() + 2, shift)), cost = s.span() + 3 * off;
                    if (off > 4.5 || cost >= least) break;
                    Footbridges f = choose(t, s, job, custom);
                    if (f != null && f.all((x, z, foot) -> t.in(x, z) && l.at(x, z) == Layout.NONE && p.kindAt(x - shift, z) == Layout.NONE && (roads == null || !roads.near(x, z, 3)) && !takes(farms, x, z))) {
                        best = f;
                        least = cost;
                    }
                    break;
                }
        }
        if (best == null) return false;
        // from both ends to the middle of the lane, over ground that is nearly level
        Crossings.Path way = way(best, lane, shift);
        if (way == null) return false;
        for (int i = 0; i < way.x().length; i++) {
            int x = (int) Math.floor(way.x()[i]), z = (int) Math.floor(way.z()[i]);
            if (!t.in(x, z) || p.kindAt(x - shift, z) != Layout.NONE || takes(farms, x, z)) return false;
        }
        // nor against a post of its own rail; where the roof or the ropes hang on that, carts and people go through the water
        best.leave((x, z, foot) -> Footbridges.meets(way.x(), way.z(), x, z));
        if (!best.posts((x, z, foot) -> !Footbridges.meets(way.x(), way.z(), x, z))) return false;
        best.claim(l);
        BlockState path = Things.s(Blocks.DIRT_PATH), dirt = Things.s(Blocks.DIRT);
        for (int i = 0; i < way.x().length; i++) {
            int x = (int) Math.floor(way.x()[i]), z = (int) Math.floor(way.z()[i]);
            if (!l.free(x, z)) continue;
            l.claim(x, z, Layout.STREET, 2 * t.ground(x, z), 1);
            l.surface(x, z, path, null, dirt);
        }
        best.build(l.o);
        paths.add(way);
        built.add(best);
        return true;
    }

    private static boolean takes(List<Homestead> farms, int x, int z) {
        for (Homestead h : farms) if (h.takes(x, z)) return true;
        return false;
    }

    private static boolean wet(Terrain t, boolean ax, int cross, int c) {
        int x = ax ? c : cross, z = ax ? cross : c;
        return t.in(x, z) && t.wy[t.i(x, z)] != Terrain.DRY;
    }

    /** The likeliest kind that can stand there. */
    static Footbridges choose(Terrain t, Footbridges.Site s, Footbridges.Job job, double custom) {
        int deep = 0, bank = Integer.MAX_VALUE;
        boolean marsh = false;
        for (int c = s.from() - 3; c <= s.to() + 3; c++)
            for (int r = 0; r < s.clear(); r++) {
                int x = s.alongX() ? c : s.cross() + r, z = s.alongX() ? s.cross() + r : c;
                if (!t.in(x, z)) return null;
                int i = t.i(x, z);
                if (t.wy[i] != Terrain.DRY) deep = Math.max(deep, t.wy[i] - t.g[i]);
                else {
                    bank = Math.min(bank, t.g[i]);
                    marsh |= t.marsh != null && t.marsh[i];
                }
            }
        for (Footbridges.Kind k : Footbridges.kinds(s, job, bank - s.wl(), deep, marsh, custom)) {
            Footbridges f = Footbridges.fit(t, s, k, job);
            if (f != null) return f;
        }
        return null;
    }

    /** How far a point in the line of a footbridge lies from the middle of the lane. */
    private static double off(double[] lane, Footbridges.Site s, int c, int shift) {
        double[] q = nearest(lane, (s.alongX() ? c : s.cross()) + 0.5 - shift, (s.alongX() ? s.cross() : c) + 0.5);
        return q[0];
    }

    /** {distance, x, z} of the nearest point of a lane, in the plan's frame. */
    private static double[] nearest(double[] lane, double x, double z) {
        double[] best = {1e9, 0, 0};
        for (int i = 2; i < lane.length; i += 2) {
            double[] q = FieldNet.segment(x, z, lane[i - 2], lane[i - 1], lane[i], lane[i + 1]);
            if (q[0] < best[0]) best = new double[]{q[0], lane[i - 2] + q[1] * (lane[i] - lane[i - 2]), lane[i - 1] + q[1] * (lane[i + 1] - lane[i - 1])};
        }
        return best;
    }

    /** The whole way over, from the lane to the lane; null where a step of it would be higher than half a block or lie in the water. */
    private Crossings.Path way(Footbridges f, double[] lane, int shift) {
        List<double[]> a = foot(f, 0, lane, shift), b = foot(f, 1, lane, shift);
        if (a == null || b == null) return null;
        List<double[]> all = new ArrayList<>(a.reversed());
        for (int c = f.head(0) + 1; c < f.head(1); c++) all.add(new double[]{f.at.alongX() ? c + 0.5 : f.at.cross() + 0.5, f.at.alongX() ? f.at.cross() + 0.5 : c + 0.5, f.level(c) / 2.0});
        all.addAll(b);
        double[] x = new double[all.size()], z = new double[x.length], y = new double[x.length];
        for (int i = 0; i < x.length; i++) {
            x[i] = all.get(i)[0];
            z[i] = all.get(i)[1];
            y[i] = all.get(i)[2];
        }
        return new Crossings.Path(x, z, y, 0);
    }

    /** From an end of the deck column by column to the middle of the lane. */
    private List<double[]> foot(Footbridges f, int end, double[] lane, int shift) {
        List<double[]> r = new ArrayList<>();
        int x = f.headX(end, 0), z = f.headZ(end, 0), sg = end == 0 ? -1 : 1, was = l.t.ground(x, z);
        for (int k = 0; k < 9; k++) {
            if (!l.t.in(x, z) || l.t.wy[l.t.i(x, z)] != Terrain.DRY || Math.abs(l.t.ground(x, z) - was) > 0) return null;
            for (double[] o : r) if (Math.floor(o[0]) == x && Math.floor(o[1]) == z) return null;   // back under the deck
            r.add(new double[]{x + 0.5, z + 0.5, l.t.ground(x, z)});
            double[] q = nearest(lane, x + 0.5 - shift, z + 0.5);
            if (q[0] < 1 && k > 0) return r;
            double dx = q[1] + shift - x - 0.5, dz = q[2] - z - 0.5;
            // straight on for the first two steps, then towards the lane
            if (k < 1) {
                if (f.at.alongX()) x += sg;
                else z += sg;
            } else if (Math.abs(dx) > Math.abs(dz)) x += dx > 0 ? 1 : -1;
            else z += dz > 0 ? 1 : -1;
        }
        return null;
    }

    // ================================================================================================= country paths

    /**
     * A country path crosses a small stream on a footbridge instead of a bridge for carts. The stretch of the road that was
     * kept for a bridge is path up to its ends; the levels are written back into the route. Returns what was built, null where it cannot stand.
     */
    static String path(Layout l, Route r, Route.Span sp, Bridges.Job job) {
        Terrain t = l.t;
        boolean ax = sp.alongX();
        int lo = Math.min(sp.from(), sp.to()), hi = Math.max(sp.from(), sp.to()), k = sp.cross(), c = lo;
        if (sp.water() == Terrain.DRY) return null;
        while (c <= hi && !wet(t, ax, k, c)) c++;
        Footbridges.Site s = c > hi ? null : Crossings.site(t, ax, k, 1, c);
        if (s == null || s.from() <= lo + 1 || s.to() >= hi - 1) return null;
        for (int q = lo; q <= hi; q++) if ((q < s.from() || q > s.to()) && (wet(t, ax, k, q) || wet(t, ax, k - 1, q) && wet(t, ax, k + 1, q))) return null;
        Footbridges f = choose(t, s, new Footbridges.Job(Things.works(job.pal()), 0.8 * job.wealth(), false, false, job.seed()), SettlementIndex.unit(SettlementIndex.mix(job.seed(), 41, 7)));
        if (f == null || f.head(0) < lo || f.head(1) > hi || !f.all((x, z, foot) -> t.in(x, z) && l.at(x, z) == Layout.NONE && !l.taken(x, z))) return null;
        boolean up = sp.from() <= sp.to();
        int[] lv = new int[hi - lo + 1];
        for (int e = 0; e < 2; e++) {
            int from = e == 0 ? lo : hi, to = f.head(e), n = Math.abs(to - from), sg = to > from ? 1 : -1;
            int y0 = (int) Math.round(2 * r.y[(e == 0) == up ? sp.i0() : sp.i1()]), y1 = 2 * t.ground(ax ? to : k, ax ? k : to);
            if (Math.abs(y1 - y0) > n) return null;
            for (int i = 0; i <= n; i++) {
                int q = from + sg * i, g = 2 * t.ground(ax ? q : k, ax ? k : q), v = Math.max(Math.max(y0 - i, y1 - (n - i)), Math.min(Math.min(y0 + i, y1 + (n - i)), g));
                if (Math.abs(v - g) > 5) return null;
                lv[q - lo] = v;
            }
        }
        for (int q = f.head(0) + 1; q < f.head(1); q++) lv[q - lo] = f.level(q);
        f.claim(l);
        Paving.Style st = new Paving.Style(Paving.Kind.TRAIL, 1.3, false, false, 0.7, 0.5, Paving.Stones.of(job.pal()), job.pal(), job.seed());
        for (int q = lo; q <= hi; q++) {
            if (q > f.head(0) && q < f.head(1)) continue;
            for (int b = -1; b <= 1; b++) {
                int x = ax ? q : k + b, z = ax ? k + b : q;
                if (!l.free(x, z) || l.taken(x, z) || b != 0 && Math.abs(2 * t.ground(x, z) - lv[q - lo]) > 5) continue;
                l.claim(x, z, Layout.STREET, lv[q - lo], 0);
                Paving.lay(l, x, z, st, q - lo, b, 0.2, 0);
            }
        }
        f.build(l.o);
        l.o.stage = 0;
        for (int i = sp.i0(); i <= sp.i1(); i++) r.y[i] = lv[Math.max(0, Math.min(hi - lo, (int) Math.floor(ax ? r.x[i] : r.z[i]) - lo))] / 2.0;
        return "footbridge " + f.kind;
    }
}
