package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Where people on foot cross the streams of a settlement ({@link Footbridges}). The streets of a place cross water only on
 * the bridges of its main roads; its lanes stop at every brook, so without these a stream one block wide would part
 * neighbours.
 *
 * <p>A footbridge is built where it is worth it: between two streets, squares or paths with houses near them, each reached
 * from its end over a few blocks of free ground, where the way round on foot is at least {@link #WORTH} blocks longer. So along
 * a street that follows a brook they come every {@link #FAR} blocks at the closest, which is every two or three houses; nearer
 * together only where one is the only way to a house. By a mill, a wash-house, a church or a tavern, and
 * where a lane ends at the water, less of a detour is enough. This density is a choice of the mod.
 *
 * <p>The footbridges come with the houses, entry by entry of the history, at most one with each, and follow from what stood
 * there before; drawing waits until the plan is back at its present ({@link #draw}).
 */
final class Crossings {
    /**
     * How many blocks a footbridge must save; how far the way round is followed; the widest stream; the longest paths to both its
     * ends together; the least ground between two bridges where one of them is the only way to a house, and else.
     */
    static final int WORTH = 40, ROUND = 150, WIDEST = 10, PATHS = 40, APART = 10, FAR = 22;
    /** Owner of the columns of the first path, of a hundred at most; streets have small numbers, houses large ones. */
    static final int OWNER = 900;

    /** A path from a street to the end of a footbridge, or from one end of it to the other: its middle line and levels. */
    record Path(double[] x, double[] z, double[] y, int age) {
    }

    private final PlanGrowth g;
    final List<Footbridges> built = new ArrayList<>();
    final List<Path> paths = new ArrayList<>();

    /** The ground the places below belong to, and the places on it where a stream could be crossed. */
    private Terrain known;
    private final List<Footbridges.Site> spots = new ArrayList<>();
    private boolean[] near;
    private long seen = -1;

    Crossings(PlanGrowth g) {
        this.g = g;
    }

    /** Takes the footbridges back that came after entry {@code entries} of the history. */
    void back(int entries) {
        built.removeIf(b -> b.age > entries);
        paths.removeIf(q -> q.age > entries);
    }

    /** Draws what is there now, and keeps the paths and the places where they leave the streets free of furniture. */
    void draw() {
        for (Path q : paths)
            for (int i = 0; i < q.x.length; i++) {
                int r = i < 2 || i > q.x.length - 3 ? 1 : 0, x = (int) Math.floor(q.x[i]), z = (int) Math.floor(q.z[i]);
                for (int b = -r; b <= r; b++) for (int a = -r; a <= r; a++) if (g.l.walkable(x + a, z + b)) g.l.take(x + a, z + b);
            }
        for (Footbridges b : built) {
            b.leave((x, z, foot) -> inTheWay(x, z));
            b.posts((x, z, foot) -> {
                g.l.take(x, z);
                return true;
            });
            b.build(g.l.o);
            g.p.bridges.add("footbridge " + b);
        }
    }

    /** Whether a post would stand on a street or a square, or where somebody comes along one of the paths; beside a path it may stand. */
    private boolean inTheWay(int x, int z) {
        if (!g.t.in(x, z)) return false;
        int i = g.t.i(x, z);
        boolean path = g.l.owner[i] >= OWNER && g.l.owner[i] < OWNER + 100;
        if (g.l.kind[i] == Layout.PLOT || Layout.walk(g.l.kind[i]) && g.l.kind[i] != Layout.BRIDGE && !path) return true;
        for (Path q : paths) if (Footbridges.meets(q.x, q.z, x, z)) return true;
        return false;
    }

    // ================================================================================================= places

    /** The water between (cross, c) and the next dry ground both ways along an axis, over {@code clear} rows; null where it is no stream. */
    static Footbridges.Site site(Terrain t, boolean ax, int cross, int clear, int c) {
        int a = c, b = c, wl = Terrain.DRY;
        for (boolean more = true; more; ) {
            more = false;
            for (int r = 0; r < clear; r++) {
                while (wet(t, ax, cross + r, a - 1)) {
                    a--;
                    more = true;
                }
                while (wet(t, ax, cross + r, b + 1)) {
                    b++;
                    more = true;
                }
                if (b - a >= WIDEST) return null;
            }
        }
        for (int q = a; q <= b; q++)
            for (int r = 0; r < clear; r++) {
                int x = ax ? q : cross + r, z = ax ? cross + r : q;
                if (!t.in(x, z)) return null;
                int i = t.i(x, z);
                if (t.wy[i] == Terrain.DRY) continue;
                if (t.sea[i] || wl != Terrain.DRY && wl != t.wy[i]) return null;   // no bridge over a fall
                wl = t.wy[i];
            }
        if (wl == Terrain.DRY) return null;
        // the stream's own width: the least of the ways across through the middle
        int m = (a + b) / 2, wide = b - a + 1, other = 1;
        for (int r = 0; r < clear; r++) {
            if (!wet(t, ax, cross + r, m)) continue;
            int n = 1;
            for (int d = -1; d <= 1; d += 2) for (int q = 1; q <= WIDEST && wet(t, ax, cross + r + d * q, m); q++) n++;
            other = Math.max(other, n);
        }
        return new Footbridges.Site(ax, cross, clear, a, b, wl, Math.min(wide, other));
    }

    private static boolean wet(Terrain t, boolean ax, int cross, int c) {
        int x = ax ? c : cross, z = ax ? cross : c;
        return t.in(x, z) && t.wy[t.i(x, z)] != Terrain.DRY;
    }

    /** All places where the ground lets a stream be crossed about square, two rows wide. */
    private void survey() {
        Terrain t = known = g.t;
        spots.clear();
        near = null;
        for (int o = 0; o < 2; o++) {
            boolean ax = o == 0;
            int c0 = ax ? t.x0 : t.z0, n = ax ? t.w : t.h, k0 = ax ? t.z0 : t.x0, m = ax ? t.h : t.w;
            for (int k = k0 + 2; k < k0 + m - 3; k++)
                for (int c = c0 + 10; c < c0 + n - 10; c++) {
                    if (!wet(t, ax, k, c) || wet(t, ax, k, c - 1)) continue;
                    Footbridges.Site s = site(t, ax, k, 2, c);
                    if (s != null && s.span() <= 2 * s.width() + 2) spots.add(s);
                    if (s != null) c = Math.max(c, s.to());
                }
        }
        if (spots.isEmpty()) return;
        near = new boolean[t.w * t.h];
        int R = PATHS;
        // the squares round the places, by differences along the rows
        int[] row = new int[(t.w + 1) * t.h];
        for (Footbridges.Site s : spots) {
            int m = (s.from() + s.to()) / 2, x = (s.alongX() ? m : s.cross()) - t.x0, z = (s.alongX() ? s.cross() : m) - t.z0, a = Math.max(0, x - R), b = Math.min(t.w, x + R + 1);
            for (int q = Math.max(0, z - R); q <= Math.min(t.h - 1, z + R); q++) {
                row[q * (t.w + 1) + a]++;
                row[q * (t.w + 1) + b]--;
            }
        }
        for (int z = 0; z < t.h; z++) for (int x = 0, v = 0; x < t.w; x++) near[z * t.w + x] = (v += row[z * (t.w + 1) + x]) > 0;
    }

    /** One place that people would use: its site, the ends of its paths, what it costs and what it is worth. */
    private record Chance(Footbridges.Site at, int a, int b, double cost, double worth) {
    }

    /** Builds the footbridge most worth its while, if one is; {@code k} houses stand now. */
    void look(int k) {
        long state = SettlementIndex.mix(g.plots.size(), g.ways.size(), built.size());
        if (state == seen || k < 2 || built.size() >= 2 + k / 4) return;
        seen = state;
        if (known != g.t) survey();
        if (spots.isEmpty()) return;
        reach();
        List<Chance> all = new ArrayList<>();
        Footbridges.Job rough = new Footbridges.Job(g.pal, 0.3, false, true, 0);
        for (Footbridges.Site s : spots) {
            // both banks within reach at all
            int c0 = label(s, s.from() - 1), c1 = label(s, s.to() + 1);
            if (c0 == 0 && c1 == 0 || Math.min(c0, c1) < 0 || c0 + c1 > 10 * PATHS + 80) continue;
            Footbridges f = Footbridges.fit(g.t, s, Footbridges.Kind.PLANKS, rough);
            if (f == null || !stands(f) || beside(s, APART)) continue;
            int e0 = end(f, 0), e1 = end(f, 1);
            if (e0 < 0 || e1 < 0) continue;
            double cost = (far[e0] + far[e1]) / 10.0 - 2;
            if (cost > PATHS) continue;
            all.add(new Chance(s, root(e0), root(e1), cost + 1.5 * (f.head(1) - f.head(0)), 0));
        }
        all.sort(Comparator.comparingDouble(Chance::cost).thenComparingInt(c -> c.at.cross()).thenComparingInt(c -> c.at.from()));
        List<Chance> best = new ArrayList<>();
        int asked = 0;
        for (int i = 0; i < all.size() && asked < 24; i++) {
            Chance c = all.get(i);
            boolean twin = false;
            for (int q = 0; q < i && !twin; q++) twin = all.get(q).at.alongX() == c.at.alongX() && Math.abs(all.get(q).at.cross() - c.at.cross()) + Math.abs(all.get(q).at.from() - c.at.from()) < 7;
            if (twin) continue;
            asked++;
            if (houses(c.a) == 0 || houses(c.b) == 0) continue;
            int round = round(c.a, c.b);
            if (round <= ROUND && beside(c.at, FAR)) continue;
            double saves = Math.min(ROUND, round) - c.cost, need = WORTH - use(c.a) - use(c.b);
            if (saves < need) continue;
            best.add(new Chance(c.at, c.a, c.b, c.cost, 0.4 * saves + use(c.a) + use(c.b) - 1.6 * c.cost));
        }
        best.sort(Comparator.comparingDouble(c -> -c.worth));
        for (int i = 0; i < Math.min(5, best.size()); i++) if (build(best.get(i))) return;
    }

    private int index(Footbridges.Site s, int c, int r) {
        int x = s.alongX() ? c : s.cross() + r, z = s.alongX() ? s.cross() + r : c;
        return g.t.in(x, z) ? g.t.i(x, z) : -1;
    }

    /** What the way from a street to a bank costs, -1 where there is none. */
    private int label(Footbridges.Site s, int c) {
        int best = -1;
        for (int r = 0; r < s.clear(); r++) {
            int i = index(s, c, r);
            if (i >= 0 && far[i] > 0 && (best < 0 || far[i] - 1 < best)) best = far[i] - 1;
        }
        return best;
    }

    /**
     * The column at one end of a footbridge from which the path is shortest; -1 where one of them cannot be walked on. It lies one
     * further out than the end, so that nobody has to turn beside the post of a rail, unless the end is on a street already.
     */
    private int end(Footbridges f, int e) {
        int best = -1, on = index(f.at, f.head(e), 0);
        boolean there = on >= 0 && street(g.l.kind[on]);
        for (int r = 0; r < f.at.clear(); r++) {
            int h = index(f.at, f.head(e), r), i = there ? h : index(f.at, f.head(e) + (e == 0 ? -1 : 1), r);
            if (h < 0 || far[h] == 0 || i < 0 || far[i] == 0) return -1;
            if (best < 0 || far[i] < far[best]) best = i;
        }
        return best;
    }

    /** Whether another bridge stands so near that two of them would look like a mistake. */
    private boolean beside(Footbridges.Site s, int apart) {
        for (int a = s.from() - apart; a <= s.to() + apart; a++)
            for (int b = s.cross() - apart; b <= s.cross() + s.clear() + apart; b++) {
                int x = s.alongX() ? a : b, z = s.alongX() ? b : a;
                if (g.t.in(x, z) && g.l.kind[g.t.i(x, z)] == Layout.BRIDGE) return true;
            }
        return false;
    }

    /** Whether all the ground it needs is free. */
    private boolean stands(Footbridges f) {
        Footbridges.Columns free = (x, z, foot) -> {
            if (!g.t.in(x, z)) return false;
            int i = g.t.i(x, z);
            return !g.l.taken[i] && !g.l.reserved[i] && (g.l.kind[i] == Layout.NONE || g.l.kind[i] == Layout.YARD && g.t.wy[i] == Terrain.DRY);
        };
        return f.all(free) && (!f.hung() || f.posts(free));
    }

    /** Whether a roof over it would be clear of houses and walls. */
    private boolean airy(Footbridges f) {
        return f.all((x, z, foot) -> {
            for (int b = -1; b <= 1; b++)
                for (int a = -1; a <= 1; a++) {
                    if (!g.t.in(x + a, z + b)) return false;
                    byte k = g.l.kind[g.t.i(x + a, z + b)];
                    if (k == Layout.PLOT || k == Layout.FENCE || k == Layout.WALL) return false;
                }
            return true;
        });
    }

    // ================================================================================================= ways

    /** For each column near a stream what the way to it from the nearest street costs, in tenths of a block and one more; and where it comes from. */
    private int[] far = new int[0], from;
    private final IntArrayList touched = new IntArrayList();

    private boolean open(int i) {
        return g.t.wy[i] == Terrain.DRY && !g.l.taken[i] && !g.l.reserved[i] && (g.l.kind[i] == Layout.NONE || g.l.kind[i] == Layout.YARD);
    }

    /** What a path may start from; not a quay, which lies at its own level behind a wall. */
    private static boolean street(byte k) {
        return k == Layout.STREET || k == Layout.SQUARE || k == Layout.KERB;
    }

    /** Spreads from all streets near a stream over free ground; a yard gives up a strip where there is no other way. */
    private void reach() {
        Terrain t = g.t;
        Layout l = g.l;
        int W = t.w, H = t.h, most = 10 * PATHS + 1;
        if (far.length != W * H) {
            far = new int[W * H];
            from = new int[W * H];
            touched.clear();
        }
        for (int i = 0; i < touched.size(); i++) far[touched.getInt(i)] = 0;
        touched.clear();
        IntArrayList[] at = new IntArrayList[most + 64];
        for (int i = 0; i < W * H; i++) {
            if (!near[i] || !street(l.kind[i])) continue;
            far[i] = 1;
            from[i] = i;
            touched.add(i);
            if (at[1] == null) at[1] = new IntArrayList();
            at[1].add(i);
        }
        for (int c = 1; c < most; c++) {
            if (at[c] == null) continue;
            for (int q = 0; q < at[c].size(); q++) {
                int i = at[c].getInt(q), x = i % W, z = i / W;
                if (far[i] != c) continue;
                int h = street(l.kind[i]) ? l.lv[i] : 2 * t.g[i];
                for (int d = 0; d < 8; d++) {
                    int dx = d < 4 ? (d == 0 ? 1 : d == 1 ? -1 : 0) : (d & 1) == 0 ? 1 : -1, dz = d < 4 ? (d == 2 ? 1 : d == 3 ? -1 : 0) : d < 6 ? 1 : -1;
                    int nx = x + dx, nz = z + dz, j = nz * W + nx;
                    if (nx < 1 || nz < 1 || nx >= W - 1 || nz >= H - 1 || !near[j] || !open(j)) continue;
                    int rise = Math.abs(2 * t.g[j] - h);
                    if (rise > 3 || d >= 4 && (!open(z * W + nx) || !open(nz * W + x))) continue;
                    int e = c + (d < 4 ? 10 : 14) * (l.kind[j] == Layout.YARD ? 5 : 2) / 2 + 6 * rise;
                    if (e >= most || far[j] != 0 && far[j] <= e) continue;
                    if (far[j] == 0) touched.add(j);
                    far[j] = e;
                    from[j] = i;
                    if (at[e] == null) at[e] = new IntArrayList();
                    at[e].add(j);
                }
            }
        }
    }

    private int root(int i) {
        while (from[i] != i) i = from[i];
        return i;
    }

    private int[] foot = new int[0];
    private final IntArrayList trail = new IntArrayList();
    private int start = -1;
    private long walked = -1;

    /** How far it is on foot from one street column to another, more than {@link #ROUND} if it is farther than that. */
    private int round(int a, int b) {
        int W = g.t.w, H = g.t.h;
        if (foot.length != W * H) {
            foot = new int[W * H];
            trail.clear();
        }
        if (start != a || walked != seen) {
            for (int i = 0; i < trail.size(); i++) foot[trail.getInt(i)] = 0;
            trail.clear();
            trail.add(a);
            foot[a] = 1;
            start = a;
            walked = seen;
            for (int q = 0; q < trail.size() && foot[trail.getInt(q)] <= ROUND; q++) {
                int i = trail.getInt(q), x = i % W, z = i / W;
                for (int d = 0; d < 4; d++) {
                    int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0), j = nz * W + nx;
                    if (nx < 0 || nz < 0 || nx >= W || nz >= H || foot[j] != 0 || !Layout.walk(g.l.kind[j])) continue;
                    foot[j] = foot[i] + 1;
                    trail.add(j);
                }
            }
        }
        return foot[b] == 0 ? ROUND + 1 : foot[b] - 1;
    }

    /** Houses about a place on a street. */
    private int houses(int i) {
        int x = g.t.x0 + i % g.t.w, z = g.t.z0 + i / g.t.w, n = 0;
        for (Plot q : g.plots) if (!q.gone && Math.abs(q.midX() - x) < 30 && Math.abs(q.midZ() - z) < 30) n++;
        return n;
    }

    /** How much shorter a detour is enough here: by a house where many go, or at the end of a lane. */
    private double use(int i) {
        double x = g.t.x0 + i % g.t.w + 0.5, z = g.t.z0 + i / g.t.w + 0.5;
        double u = 0;
        for (Plot q : g.plots) {
            if (q.gone || Math.abs(q.midX() - x) > 18 || Math.abs(q.midZ() - z) > 18) continue;
            if (q.type == BuildingType.WATERMILL || q.type == BuildingType.WASH_HOUSE || q.type == BuildingType.CHURCH || q.type == BuildingType.TOWN_CHURCH || q.type == BuildingType.CHAPEL || q.type == BuildingType.TAVERN) u = 6;
        }
        for (Way w : g.ways) if (w.rank > 0 && !w.joined && !w.blind && Math.hypot(w.r.x[w.r.n - 1] - x, w.r.z[w.r.n - 1] - z) < 7) return u + 8;
        return u;
    }

    // ================================================================================================= building

    private boolean build(Chance c) {
        Terrain t = g.t;
        Layout l = g.l;
        long seed = SettlementIndex.mix(g.s.seed(), c.at.cross() * 2L + (c.at.alongX() ? 1 : 0), c.at.from());
        boolean daily = houses(c.a) > 2 && houses(c.b) > 2, boats = g.harbour != null || !g.quays.isEmpty();
        double custom = SettlementIndex.unit(SettlementIndex.mix(g.s.seed(), 41, 7)), rich = Math.max(0, Math.min(1, g.wealth + 0.25 * (SettlementIndex.unit(SettlementIndex.mix(seed, 3, 3)) - 0.5) - (daily ? 0 : 0.15)));
        for (int clear = daily ? 2 : 1; clear <= 2; clear++) {
            Footbridges.Site s = clear == 2 ? c.at : site(t, c.at.alongX(), c.at.cross(), 1, wet(t, c.at.alongX(), c.at.cross(), (c.at.from() + c.at.to()) / 2) ? (c.at.from() + c.at.to()) / 2 : c.at.from());
            if (s == null) continue;
            int deep = 0, bank = Integer.MAX_VALUE;
            boolean marsh = false;
            for (int q = s.from() - 3; q <= s.to() + 3; q++)
                for (int r = 0; r < clear; r++) {
                    int i = index(s, q, r);
                    if (i < 0) continue;
                    if (t.wy[i] != Terrain.DRY) deep = Math.max(deep, t.wy[i] - t.g[i]);
                    else {
                        bank = Math.min(bank, t.g[i]);
                        marsh |= t.marsh != null && t.marsh[i];
                    }
                }
            Footbridges.Job job = new Footbridges.Job(g.pal, rich, boats, daily, seed);
            // a bare log will do at a poor place; where people can pay, and in paved streets, a carpenter or a mason builds
            boolean bare = rich < (g.paved ? 0.25 : 0.45);
            for (Footbridges.Kind k : Footbridges.kinds(s, job, bank - s.wl(), deep, marsh, custom)) {
                if (!bare && (k == Footbridges.Kind.LOG || k == Footbridges.Kind.LOGS)) continue;
                Footbridges f = Footbridges.fit(t, s, k, job);
                if (f == null || !stands(f) || k == Footbridges.Kind.ROOFED && !airy(f)) continue;
                int e0 = end(f, 0), e1 = end(f, 1);
                if (e0 < 0 || e1 < 0) continue;
                Line p0 = line(f, 0, e0), p1 = line(f, 1, e1);
                if (p0 == null || p1 == null) continue;
                f.age = l.now;
                give(f);
                lay(p0);
                lay(p1);
                f.claim(l);
                built.add(f);
                record(p0, f, p1);
                joins(p0);
                joins(p1);
                return true;
            }
        }
        return false;
    }

    /** The street it leaves knows of it: nothing is put before it, and a lane that ended there goes on now. */
    private void joins(Line p) {
        int n = p.x.length - 1;
        double x = p.x[n], z = p.z[n];
        for (Way w : g.ways) {
            Route r = w.r;
            int j = 0;
            for (int i = 1; i < r.n; i++) if (Math.hypot(r.x[i] - x, r.z[i] - z) < Math.hypot(r.x[j] - x, r.z[j] - z)) j = i;
            if (Math.hypot(r.x[j] - x, r.z[j] - z) > r.halfAt(j) + 1.5) continue;
            double side = Math.sin(Math.atan2(p.z[0] - r.z[j], p.x[0] - r.x[j]) - r.heading(j));
            w.mouths.add(new double[]{r.s[j], side > 0 ? 1 : -1, g.l.now});
            if (w.rank > 0 && r.length() - r.s[j] < 5) w.joined = true;
        }
    }

    /** Yards give up the ground under it. */
    private void give(Footbridges f) {
        Footbridges.Columns yard = (x, z, foot) -> {
            int i = g.t.i(x, z);
            if (g.l.kind[i] == Layout.YARD) g.giveUp(i);
            return true;
        };
        f.all(yard);
        if (f.hung()) f.posts(yard);
    }

    /** A path from an end of the bridge to a street: its middle line, the level at each of its points in half blocks, and how wide it is on its narrower side. */
    private record Line(double[] x, double[] z, int[] lv, double half) {
    }

    /** From an end of a footbridge back to its street: the line, smoothed where the ground allows, and a level that never jumps; null if there is none. */
    private Line line(Footbridges f, int e, int i) {
        Terrain t = g.t;
        int W = t.w;
        IntArrayList c = new IntArrayList();
        IntOpenHashSet deck = new IntOpenHashSet();
        f.all((x, z, foot) -> deck.add(t.i(x, z)) || true);
        if (f.hung()) f.posts((x, z, foot) -> deck.add(t.i(x, z)) || true);
        int head = t.i(f.headX(e, 0), f.headZ(e, 0));
        if (head != i && !street(g.l.kind[head])) c.add(head);
        for (int j = i; ; j = from[j]) {
            if (deck.contains(j) || j == head && c.size() > 1) return null;   // back beside the deck
            c.add(j);
            if (from[j] == j) break;
        }
        int n = c.size();
        double[] x = new double[n], z = new double[n];
        for (int q = 0; q < n; q++) {
            x[q] = t.x0 + c.getInt(q) % W + 0.5;
            z[q] = t.z0 + c.getInt(q) / W + 0.5;
        }
        // it begins in the middle of the deck
        double mid = f.at.cross() + f.at.clear() / 2.0;
        for (int q = 0; q < Math.min(2, n - 1); q++)
            if (f.at.alongX()) z[q] = mid;
            else x[q] = mid;
        for (int round = 0; round < 3; round++) {
            double[] sx = x.clone(), sz = z.clone();
            for (int q = 2; q < n - 1; q++) {
                double ax = (sx[q - 1] + 2 * sx[q] + sx[q + 1]) / 4, az = (sz[q - 1] + 2 * sz[q] + sz[q + 1]) / 4;
                int j = t.near((int) Math.floor(ax), (int) Math.floor(az));
                if (deck.contains(j) || !open(j) && !street(g.l.kind[j])) continue;
                x[q] = ax;
                z[q] = az;
            }
        }
        // levels: fixed at both ends, between them as near the ground as half a block for each step allows
        int[] lo = new int[n], hi = new int[n], lv = new int[n];
        int last = c.getInt(n - 1), top = f.level(f.head(e));
        for (int q = 0; q < n; q++) {
            int gr = 2 * t.g[c.getInt(q)];
            lo[q] = q == 0 ? 2 * groundAt(f, e) : q == n - 1 ? g.l.lv[last] : gr - 3;
            hi[q] = q == 0 ? 2 * groundAt(f, e) : q == n - 1 ? g.l.lv[last] : gr + 3;
        }
        if (n == 1 && Math.abs(g.l.lv[last] - top) > 1 && street(g.l.kind[last])) return null;
        for (int q = 1; q < n; q++) {
            lo[q] = Math.max(lo[q], lo[q - 1] - 1);
            hi[q] = Math.min(hi[q], hi[q - 1] + 1);
        }
        for (int q = n - 2; q >= 0; q--) {
            lo[q] = Math.max(lo[q], lo[q + 1] - 1);
            hi[q] = Math.min(hi[q], hi[q + 1] + 1);
        }
        for (int q = 0; q < n; q++) {
            if (lo[q] > hi[q]) return null;
            int want = 2 * t.g[c.getInt(q)];
            if (q > 0) want = Math.max(lv[q - 1] - 1, Math.min(lv[q - 1] + 1, want));
            lv[q] = Math.max(lo[q], Math.min(hi[q], want));
        }
        return new Line(x, z, lv, f.at.clear() == 2 ? 1.3 : 0.8);
    }

    /** The higher ground of the rows at an end. */
    private int groundAt(Footbridges f, int e) {
        int h = Integer.MIN_VALUE;
        for (int r = 0; r < f.at.clear(); r++) h = Math.max(h, g.t.ground(f.headX(e, r), f.headZ(e, r)));
        return h;
    }

    /** Wears a path along a line, over free ground and the edge of yards. */
    private void lay(Line p) {
        Terrain t = g.t;
        Layout l = g.l;
        int own = OWNER + Math.min(99, built.size());
        // never set in stone: feet have worn it, and in a paved place somebody spread gravel
        Paving.Style st = g.streetStyle(2, 1.3).with(g.paved ? Paving.Kind.GRAVEL : Paving.Kind.TRAIL);
        double x0 = 1e9, x1 = -1e9, z0 = 1e9, z1 = -1e9;
        for (int q = 0; q < p.x.length; q++) {
            x0 = Math.min(x0, p.x[q]);
            x1 = Math.max(x1, p.x[q]);
            z0 = Math.min(z0, p.z[q]);
            z1 = Math.max(z1, p.z[q]);
        }
        for (int z = (int) Math.floor(z0 - 2); z <= z1 + 2; z++)
            for (int x = (int) Math.floor(x0 - 2); x <= x1 + 2; x++) {
                if (!t.in(x, z) || !open(t.i(x, z))) continue;
                double best = 1e9, run = 0, arc = 0, off = 0;
                int at = 0, last = p.x.length - 1;
                for (int q = 0; q < p.x.length; q++) {
                    double d = Math.hypot(p.x[q] - x - 0.5, p.z[q] - z - 0.5);
                    if (q > 0) {
                        run += Math.hypot(p.x[q] - p.x[q - 1], p.z[q] - p.z[q - 1]);
                        d = Math.min(d, 0.01 + Math.hypot((p.x[q] + p.x[q - 1]) / 2 - x - 0.5, (p.z[q] + p.z[q - 1]) / 2 - z - 0.5));
                    }
                    if (d >= best) continue;
                    best = d;
                    at = q;
                    arc = run;
                    int a = Math.max(0, q - 1), b = Math.min(last, q + 1);
                    off = (p.x[b] - p.x[a]) * (z + 0.5 - p.z[q]) - (p.z[b] - p.z[a]) * (x + 0.5 - p.x[q]) < 0 ? -d : d;
                }
                int i = t.i(x, z);
                if (best > (off < 0 ? p.half : 1.3) || Math.abs(2 * t.g[i] - p.lv[at]) > 5) continue;
                if (l.kind[i] == Layout.YARD) g.giveUp(i);
                l.claim(x, z, Layout.STREET, p.lv[at], own);
                Paving.lay(l, x, z, st, arc, off, 0.2, 0);
            }
    }

    /** Keeps the whole way over the bridge as one line, for those who walk it. */
    private void record(Line a, Footbridges f, Line b) {
        int n = f.head(1) - f.head(0) - 1, m = a.x.length + n + b.x.length, k = 0;
        double[] x = new double[m], z = new double[m], y = new double[m];
        for (int q = a.x.length - 1; q >= 0; q--, k++) {
            x[k] = a.x[q];
            z[k] = a.z[q];
            y[k] = a.lv[q] / 2.0;
        }
        for (int c = f.head(0) + 1; c < f.head(1); c++, k++) {
            double mid = f.at.cross() + f.at.clear() / 2.0;
            x[k] = f.at.alongX() ? c + 0.5 : mid;
            z[k] = f.at.alongX() ? mid : c + 0.5;
            y[k] = f.level(c) / 2.0;
        }
        for (int q = 0; q < b.x.length; q++, k++) {
            x[k] = b.x[q];
            z[k] = b.z[q];
            y[k] = b.lv[q] / 2.0;
        }
        paths.add(new Path(x, z, y, g.l.now));
    }
}
