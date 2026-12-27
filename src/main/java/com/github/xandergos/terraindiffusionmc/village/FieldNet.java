package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.Land.Use;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How the land round a place is cut into fields, worked out once for each place on cells of 4 blocks, from the country
 * at the terrain model's own resolution alone. It never asks for a finished terrain tile.
 *
 * <p>Water, the old roads and the foot of a slope part the land first. Each part is then cut in two again and again,
 * across its longer side: on a slope along the contour or straight up it, on level ground square to the nearest road or to
 * the longer side, never quite straight. How far this goes depends on the way from the houses: crofts beside them, fields
 * of a few acres in the middle distance, large ones further out. A cut ends at the one before it, so boundaries meet in T's
 * and the fields have four to six sides and unequal sizes, as in land that was enclosed piece by piece.
 *
 * <p>Between the fields run lanes ({@link #lanes}), along their boundaries, from the roads and the houses to fields that
 * nothing else leads to. The cutting in two follows the way plots are split in Y. I. H. Parish and P. Mueller ("Procedural
 * modeling of cities", 2001), with contour lines and bent cuts instead of straight ones.
 */
final class FieldNet {
    /** One field. */
    static final class Field {
        int index;
        long id;
        /** Cells, and those of them that no house, yard or street takes; those with the field all round. */
        int n, free, core;
        /** Middle, and the way the plough goes (radians). */
        double x, z, dir;
        /** 0 beside the houses to 1 at the end of what is worth going to; the walk there in blocks; slope, wetness, share of dry cells, soil. */
        double out, cost, steep, low, dry, good;
        /** What grows in every fourth strip or so. */
        Land.Grows other;
        /** Further than the place may reach; between the houses, open ground of the village; a small wood. */
        boolean far, common, wood;
        /** Common grazing without a fence. */
        boolean open;
        /** Nothing leads to it but the way through another field. */
        boolean behind, gated, taken;
        Use of;
        Land.Grows grows;
        double rent;
    }

    /** A road from outside inwards: its line, and which. */
    record Road(double[] xs, double[] zs, int way) {
    }

    /** A gate: a point on a boundary, the way through it, and how far from the point along that way it reaches. */
    record Gate(double x, double z, double nx, double nz, double from, double to) {
    }

    /** A tree in a hedge, on a bank or in a wood: where, its kind's draw, whether it is an old one and in a wood. */
    record Tree(int x, int z, double kind, boolean old, boolean wood, long seed) {
    }

    /** The living trees among {@link #trees} as their neighbours see them, by column; one without a kind stands for none. */
    final java.util.concurrent.ConcurrentHashMap<Long, KeptTree> outlines = new java.util.concurrent.ConcurrentHashMap<>();

    static final int S = 4;
    /** The land is cut this much further out than anybody goes, so that the last fields end at a cut like all others. */
    static final double BEYOND = 1.45;
    private static final int NONE = -1, OUT = -2, ROAD = -3;
    private static final int[] DX = {1, 0, -1, 0}, DZ = {0, 1, 0, -1};

    final int x0, z0, w, h;
    /** For every cell 1 + its field, or 0. */
    final short[] at;
    final List<Field> fields = new ArrayList<>();
    /** Middle lines of the field lanes, from their far end inwards: x, z, x, z... */
    final List<double[]> lanes = new ArrayList<>();
    final List<Gate> gates = new ArrayList<>();
    final List<Tree> trees = new ArrayList<>();
    private final long seed;
    /** Fields before this number are those of the place when it was smaller. */
    private final int first;
    private float[] g;
    private int[] who;
    private double[] out;
    private final List<Road> roads;
    private final double size;

    /**
     * {@code walk}: ways on foot from the middle; fields reach as far as they cost {@code core + most}. {@code size}: how
     * large fields are in this kind of country, 1 for enclosed farmland. {@code before}: the net of the same place when
     * it was smaller, whose fields stay as they are.
     */
    FieldNet(Country.Walk walk, double core, double most, double[] middle, double bound, List<Road> roads, List<Border.Side> borders, double size, long seed, FieldNet before) {
        this.seed = seed;
        this.roads = roads;
        this.size = size;
        w = h = walk.n * Country.C / S;
        x0 = walk.cx0 * Country.C / S;
        z0 = walk.cz0 * Country.C / S;
        at = new short[w * h];
        g = new float[w * h];
        who = new int[w * h];
        out = new double[w * h];
        Arrays.fill(who, OUT);
        int m = walk.n;
        for (int i = 0; i < who.length; i++) {
            int a = i % w, b = i / w, c = (b >> 1) * m + (a >> 1);
            if (walk.cost[c] > 1e8 || walk.water(c) != Country.DRY) continue;
            // the walk was counted from cell to cell, its rounds have straight sides: they are bent here
            double x = x(i), z = z(i), end = 0.72 * BEYOND + 0.56 * BEYOND * (0.65 * Layout.noise(x, z, 74, seed + 31) + 0.35 * Layout.noise(x, z, 31, seed + 32));
            double way = walk.at(x, z);
            if (way > core + end * most) continue;
            boolean mine = true;
            for (Border.Side o : borders) if (o.at(x, z) > -Border.GAP) mine = false;
            if (!mine) continue;
            who[i] = NONE;
            out[i] = Math.min(BEYOND, Math.max(0, way - core) / most);
        }
        first = before == null ? 0 : before.fields.size();
        if (before != null) keep(before);
        heights(walk);
        for (Road r : roads) lay(r);
        List<int[]> parts = parts(walk);
        for (int[] c : parts) {
            double[] mid = middle(c);
            split(c, c.length, SettlementIndex.mix(seed + 5, Math.round(mid[0] / 16), Math.round(mid[1] / 16)), 0);
        }
        merge();
        trim();
        measure(walk, middle, bound);
    }

    double x(int i) {
        return (x0 + i % w + 0.5) * S;
    }

    double z(int i) {
        return (z0 + i / w + 0.5) * S;
    }

    private void keep(FieldNet o) {
        fields.addAll(o.fields);
        lanes.addAll(o.lanes);
        for (int i = 0; i < o.at.length; i++) {
            int a = i % o.w + o.x0 - x0, b = i / o.w + o.z0 - z0;
            if (o.at[i] == 0 || a < 0 || b < 0 || a >= w || b >= h) continue;
            at[b * w + a] = o.at[i];
            who[b * w + a] = OUT;
        }
    }

    /** The ground at the cells, between the middles of the wider cells of the country, a little smoothed. */
    private void heights(Country.Walk walk) {
        int m = walk.n;
        float[] s = new float[m * m];
        for (int z = 0; z < m; z++)
            for (int x = 0; x < m; x++) {
                if (walk.cost[z * m + x] > 1e8) {
                    s[z * m + x] = Float.NaN;
                    continue;
                }
                double sum = 0;
                int n = 0;
                for (int b = Math.max(0, z - 1); b <= Math.min(m - 1, z + 1); b++) for (int a = Math.max(0, x - 1); a <= Math.min(m - 1, x + 1); a++) {
                    if (walk.cost[b * m + a] > 1e8) continue;
                    sum += walk.ground(b * m + a);
                    n++;
                }
                s[z * m + x] = (float) (sum / n);
            }
        for (int i = 0; i < who.length; i++) {
            if (who[i] == OUT) continue;
            double u = (i % w - 0.5) / 2, v = (i / w - 0.5) / 2, sum = 0, k = 0;
            int a = (int) Math.floor(u), b = (int) Math.floor(v);
            for (int q = 0; q < 4; q++) {
                int c = a + (q & 1), d = b + (q >> 1);
                if (c < 0 || d < 0 || c >= m || d >= m || Float.isNaN(s[d * m + c])) continue;
                double e = ((q & 1) == 0 ? 1 - (u - a) : u - a) * ((q >> 1) == 0 ? 1 - (v - b) : v - b);
                sum += e * s[d * m + c];
                k += e;
            }
            g[i] = k > 0 ? (float) (sum / k) : walk.ground((i / w >> 1) * m + (i % w >> 1));
        }
    }

    /** Parts the land along a road. */
    private void lay(Road r) {
        for (int i = 1; i < r.xs.length; i++) {
            double len = Math.hypot(r.xs[i] - r.xs[i - 1], r.zs[i] - r.zs[i - 1]);
            for (double q = 0; q <= len; q += 1.5) {
                double u = len < 1e-6 ? 0 : q / len;
                int a = Math.floorDiv((int) Math.floor(r.xs[i - 1] + (r.xs[i] - r.xs[i - 1]) * u), S) - x0, b = Math.floorDiv((int) Math.floor(r.zs[i - 1] + (r.zs[i] - r.zs[i - 1]) * u), S) - z0;
                if (a < 0 || b < 0 || a >= w || b >= h) continue;
                if (who[b * w + a] == NONE) who[b * w + a] = ROAD;
                // no gap at a corner
                if (a > 0 && who[b * w + a - 1] == NONE && b > 0 && who[b * w - w + a] == ROAD) who[b * w + a - 1] = ROAD;
                if (a < w - 1 && who[b * w + a + 1] == NONE && b > 0 && who[b * w - w + a] == ROAD) who[b * w + a + 1] = ROAD;
            }
        }
    }

    /** Pieces of land between water, roads and the foot of the slopes. */
    private List<int[]> parts(Country.Walk walk) {
        int m = walk.n;
        boolean[] side = new boolean[who.length];
        float[] mean = new float[m * m];
        for (int z = 0; z < m; z++)
            for (int x = 0; x < m; x++) {
                double sum = 0;
                int n = 0;
                for (int d = Math.max(0, z - 2); d <= Math.min(m - 1, z + 2); d++) for (int c = Math.max(0, x - 2); c <= Math.min(m - 1, x + 2); c++) {
                    if (walk.cost[d * m + c] > 1e8) continue;
                    sum += walk.steep(d * m + c);
                    n++;
                }
                mean[z * m + x] = (float) (sum / Math.max(1, n));
            }
        for (int i = 0; i < who.length; i++) {
            if (who[i] != NONE) continue;
            double u = (i % w - 0.5) / 2, v = (i / w - 0.5) / 2;
            int c = Math.max(0, Math.min(m - 2, (int) Math.floor(u))), d = Math.max(0, Math.min(m - 2, (int) Math.floor(v)));
            u -= c;
            v -= d;
            side[i] = (mean[d * m + c] * (1 - u) + mean[d * m + c + 1] * u) * (1 - v) + (mean[d * m + m + c] * (1 - u) + mean[d * m + m + c + 1] * u) * v + 0.03 * (Layout.noise(x(i), z(i), 40, seed + 3) - 0.5) > 0.24;
        }
        // a bank of a few steps is no hillside, and a shelf of a few steps no plain
        for (int[] c : regions(i -> who[i] == NONE, (i, j) -> side[i] == side[j])) if (c.length < 260) for (int i : c) side[i] = !side[i];
        return regions(i -> who[i] == NONE, (i, j) -> side[i] == side[j]);
    }

    private interface Pick {
        boolean is(int i);
    }

    private interface Joined {
        boolean are(int i, int j);
    }

    private List<int[]> regions(Pick in, Joined same) {
        List<int[]> all = new ArrayList<>();
        boolean[] seen = new boolean[who.length];
        int[] q = new int[who.length];
        for (int o = 0; o < who.length; o++) {
            if (seen[o] || !in.is(o)) continue;
            int a = 0, e = 0;
            q[e++] = o;
            seen[o] = true;
            while (a < e) {
                int i = q[a++];
                for (int d = 0; d < 4; d++) {
                    int j = next(i, d);
                    if (j < 0 || seen[j] || !in.is(j) || !same.are(i, j)) continue;
                    seen[j] = true;
                    q[e++] = j;
                }
            }
            all.add(Arrays.copyOf(q, e));
        }
        return all;
    }

    private int next(int i, int d) {
        int a = i % w + DX[d], b = i / w + DZ[d];
        return a < 0 || b < 0 || a >= w || b >= h ? -1 : b * w + a;
    }

    private double[] middle(int[] c) {
        double x = 0, z = 0;
        for (int i : c) {
            x += x(i);
            z += z(i);
        }
        return new double[]{x / c.length, z / c.length};
    }

    /** The side in blocks that a field has at a share of the way out: crofts of 25 to 45, then 60 to 100, then up to 180. */
    private double wide(double o) {
        o = Math.min(1, o);
        double s = o < 0.12 ? 34 + 90 * o : o < 0.55 ? 45 + (o - 0.12) * 105 : 90 + (o - 0.55) * 95;
        return s * size;
    }

    // ================================================================================================= cutting

    private int[] stamp, seen;
    private int stamps;

    /** Connected pieces of cells with the same one of two marks. */
    private List<int[]> pieces(int[] all, int low, int high) {
        List<int[]> out = new ArrayList<>();
        int done = ++stamps;
        int[] queue = new int[all.length];
        for (int o : all) {
            if (seen[o] == done) continue;
            int a = 0, e = 0, mark = stamp[o];
            queue[e++] = o;
            seen[o] = done;
            while (a < e) {
                int i = queue[a++];
                for (int d = 0; d < 4; d++) {
                    int j = next(i, d);
                    if (j < 0 || seen[j] == done || stamp[j] != mark) continue;
                    seen[j] = done;
                    queue[e++] = j;
                }
            }
            out.add(Arrays.copyOf(queue, e));
        }
        return out;
    }

    private void split(int[] c, int n, long k, int depth) {
        double mx = 0, mz = 0, mg = 0, o = 0;
        for (int q = 0; q < n; q++) {
            int i = c[q];
            mx += x(i);
            mz += z(i);
            mg += g[i];
            o += out[i];
        }
        mx /= n;
        mz /= n;
        mg /= n;
        o /= n;
        double side = wide(o), aim = side * side / (S * S), u = SettlementIndex.unit(SettlementIndex.mix(k, 1, depth));
        if (n < aim * (1.05 + 0.85 * u) || n < 24 || depth > 14) {
            field(c, n, k);
            return;
        }
        // the lie of the land
        double xx = 0, zz = 0, xz = 0, xg = 0, zg = 0;
        for (int q = 0; q < n; q++) {
            double x = x(c[q]) - mx, z = z(c[q]) - mz, e = g[c[q]] - mg;
            xx += x * x;
            zz += z * z;
            xz += x * z;
            xg += x * e;
            zg += z * e;
        }
        double det = xx * zz - xz * xz, sx = det < 1e-6 ? 0 : (xg * zz - zg * xz) / det, sz = det < 1e-6 ? 0 : (zg * xx - xg * xz) / det, fall = Math.hypot(sx, sz);
        double axis;
        if (fall > 0.05) axis = Math.atan2(sz, sx) + Math.PI / 2;   // along the contour
        else {
            double[] r = road(mx, mz);
            axis = r[0] < 110 ? r[1] : 0.5 * Math.atan2(2 * xz, xx - zz);
            axis += (SettlementIndex.unit(SettlementIndex.mix(k, 2, depth)) - 0.5) * (r[0] < 110 ? 0.3 : 0.55);
        }
        double ax = Math.cos(axis), az = Math.sin(axis), s1 = xx * ax * ax + 2 * xz * ax * az + zz * az * az, s2 = xx * az * az - 2 * xz * ax * az + zz * ax * ax;
        boolean across = s1 > s2 * (0.85 + 0.3 * SettlementIndex.unit(SettlementIndex.mix(k, 3, depth)));   // the longer side is cut
        double dx = across ? ax : -az, dz = across ? az : ax, bend = Math.min(27, 0.27 * Math.sqrt(n) * S), wave = 70 + 60 * u;
        float[] f = new float[n];
        float lo = Float.MAX_VALUE, hi = -lo;
        for (int q = 0; q < n; q++) {
            double x = x(c[q]), z = z(c[q]), v = (x - mx) * dx + (z - mz) * dz;
            // a cut across a slope keeps to one height as long as that does not lead it far astray
            if (!across && fall > 0.05) {
                double e = (g[c[q]] - mg) / fall * ((sx * dx + sz * dz) < 0 ? -1 : 1) - v;
                v += Math.max(-26, Math.min(26, 0.85 * e));
            }
            v += 2 * bend * (Layout.noise(x, z, wave, k + 7) - 0.5);
            f[q] = (float) v;
            lo = Math.min(lo, f[q]);
            hi = Math.max(hi, f[q]);
        }
        double share = 0.36 + 0.28 * SettlementIndex.unit(SettlementIndex.mix(k, 4, depth));
        int[] bins = new int[128];
        for (int q = 0; q < n; q++) bins[(int) Math.min(127, (f[q] - lo) / Math.max(1e-3, hi - lo) * 128)]++;
        int sum = 0, b = 0;
        while (b < 127 && (sum += bins[b]) < share * n) b++;
        double cut = lo + (b + 1) * (hi - lo) / 128;
        if (stamp == null) {
            stamp = new int[who.length];
            seen = new int[who.length];
        }
        int low = ++stamps, high = ++stamps;
        for (int q = 0; q < n; q++) stamp[c[q]] = f[q] < cut ? low : high;
        // what a cut leaves in several pieces: the small ones go to the other side
        int[] all = Arrays.copyOf(c, n);
        for (int[] p : pieces(all, low, high)) if (p.length < Math.max(14, 0.12 * n)) for (int i : p) stamp[i] = low + high - stamp[i];
        List<int[]> pieces = pieces(all, low, high);
        if (pieces.size() < 2) {
            field(all, n, k);
            return;
        }
        for (int[] p : pieces) {
            double[] mid = middle(p);
            split(p, p.length, SettlementIndex.mix(k, Math.round(mid[0] / S), Math.round(mid[1] / S)), depth + 1);
        }
    }

    /** {distance to the nearest old road, its heading there}. */
    double[] road(double x, double z) {
        double best = 1e9, a = 0;
        for (Road r : roads)
            for (int i = 1; i < r.xs.length; i++) {
                if (beyond(x, z, r.xs[i - 1], r.zs[i - 1], r.xs[i], r.zs[i], best)) continue;
                double[] q = segment(x, z, r.xs[i - 1], r.zs[i - 1], r.xs[i], r.zs[i]);
                if (q[0] < best) {
                    best = q[0];
                    a = Math.atan2(r.zs[i] - r.zs[i - 1], r.xs[i] - r.xs[i - 1]);
                }
            }
        return new double[]{best, a};
    }

    /** {distance to a piece of a line, share along it}. */
    static double[] segment(double x, double z, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az, q = dx * dx + dz * dz, u = q < 1e-9 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (z - az) * dz) / q));
        return new double[]{Math.hypot(x - ax - u * dx, z - az - u * dz), u};
    }

    /**
     * Whether a piece of a line lies at least {@code d} away by its extent in x or in z alone, with room for rounding:
     * most pieces are ruled out by this before the distance itself is worked out.
     */
    static boolean beyond(double x, double z, double ax, double az, double bx, double bz, double d) {
        d += 1e-6;
        return x - Math.max(ax, bx) > d || Math.min(ax, bx) - x > d || z - Math.max(az, bz) > d || Math.min(az, bz) - z > d;
    }

    private void field(int[] c, int n, long k) {
        Field f = new Field();
        f.index = fields.size();
        f.id = k | 1;
        fields.add(f);
        for (int q = 0; q < n; q++) {
            who[c[q]] = f.index;
            at[c[q]] = (short) (f.index + 1);
        }
        f.n = n;
    }

    /** Remainders too small for a field go to the neighbour they share most of their edge with; then the road cells to who lies beside them. */
    private void merge() {
        for (int round = 0; round < 3; round++) {
            Map<Long, Integer> edge = new HashMap<>();
            for (int i = 0; i < who.length; i++) {
                if (who[i] < 0) continue;
                for (int d = 0; d < 4; d++) {
                    int j = next(i, d);
                    if (j >= 0 && who[j] >= 0 && who[j] != who[i]) edge.merge((long) who[i] << 32 | who[j], 1, Integer::sum);
                }
            }
            int[] to = new int[fields.size()], len = new int[fields.size()];
            Arrays.fill(to, -1);
            for (Map.Entry<Long, Integer> e : edge.entrySet()) {
                int a = (int) (e.getKey() >> 32), b = (int) (long) e.getKey();
                if (fields.get(a).n >= 26) continue;
                if (e.getValue() > len[a] || e.getValue() == len[a] && b < to[a]) {
                    len[a] = e.getValue();
                    to[a] = b;
                }
            }
            boolean any = false;
            for (int a = 0; a < to.length; a++) {
                if (to[a] < 0 || fields.get(a).n == 0 || fields.get(to[a]).n < fields.get(a).n || fields.get(to[a]).n < 26 && to[a] > a) to[a] = -1;
                if (to[a] >= 0) any = true;
            }
            if (!any) break;
            for (int i = 0; i < who.length; i++) if (who[i] >= 0 && to[who[i]] >= 0) {
                fields.get(who[i]).n--;
                who[i] = to[who[i]];
                fields.get(who[i]).n++;
                at[i] = (short) (who[i] + 1);
            }
        }
        for (int round = 0; round < 2; round++) {
            List<int[]> late = new ArrayList<>();
            for (int i = 0; i < who.length; i++) {
                if (who[i] != ROAD) continue;
                int best = -1;
                for (int d = 0; d < 4; d++) {
                    int j = next(i, d);
                    if (j >= 0 && who[j] >= 0 && (best < 0 || who[j] < best)) best = who[j];
                }
                if (best >= 0) late.add(new int[]{i, best});
            }
            for (int[] l : late) {
                who[l[0]] = l[1];
                at[l[0]] = (short) (l[1] + 1);
                fields.get(l[1]).n++;
            }
        }
    }

    /** No field runs out in a point: what is narrower than 16 blocks goes to who lies beside it, or is left wild. */
    private void trim() {
        boolean[] firm = new boolean[who.length];
        for (int b = 0; b < h; b++)
            for (int a = 0; a < w; a++) {
                int k = who[b * w + a];
                if (k < 0) continue;
                int q = fields.get(k).n < 90 ? 3 : 4;
                if (a + q > w || b + q > h) continue;
                boolean all = true;
                for (int d = 0; d < q && all; d++) for (int c = 0; c < q; c++) all &= who[(b + d) * w + a + c] == k;
                if (all) for (int d = 0; d < q; d++) for (int c = 0; c < q; c++) firm[(b + d) * w + a + c] = true;
            }
        for (int round = 0; round < 9; round++) {
            List<int[]> late = new ArrayList<>();
            boolean last = round == 8;
            for (int i = 0; i < who.length; i++) {
                if (who[i] < 0 || firm[i]) continue;
                int best = -1, most = 0;
                for (int d = 0; d < 4 && !last; d++) {
                    int j = next(i, d), c = 0;
                    if (j < 0 || who[j] < 0 || !firm[j]) continue;
                    for (int e = 0; e < 4; e++) {
                        int o = next(i, e);
                        if (o >= 0 && who[o] == who[j] && firm[o]) c++;
                    }
                    if (who[j] == who[i] && c >= 2) c += 2;
                    if (c > most || c == most && who[j] < best) {
                        most = c;
                        best = who[j];
                    }
                }
                if (best >= 0 || last) late.add(new int[]{i, best});
            }
            for (int[] l : late) {
                fields.get(who[l[0]]).n--;
                if (l[1] >= 0) {
                    who[l[0]] = l[1];
                    fields.get(l[1]).n++;
                    firm[l[0]] = true;
                } else who[l[0]] = OUT;
                at[l[0]] = (short) (l[1] + 1);
            }
        }
    }

    private void measure(Country.Walk walk, double[] middle, double bound) {
        int m = walk.n;
        for (int i = 0; i < who.length; i++) {
            if (who[i] < 0) continue;
            Field f = fields.get(who[i]);
            f.x += x(i);
            f.z += z(i);
            f.out += out[i];
            if (Math.hypot(x(i) - middle[0], z(i) - middle[1]) > bound - 4) f.far = true;
            int c = (i / w >> 1) * m + (i % w >> 1);
            f.cost += walk.cost[c];
            f.steep += walk.steep(c);
            boolean in = true;
            for (int d = 0; d < 4; d++) {
                int j = next(i, d);
                in &= j >= 0 && who[j] == who[i];
            }
            if (in) f.core++;
        }
        for (Field f : fields) {
            if (f.n == 0 || f.index < first) continue;
            f.x /= f.n;
            f.z /= f.n;
            f.out /= f.n;
            f.cost /= f.n;
            f.steep /= f.n;
        }
        // the plough goes along the contour, on level ground the long way
        double[][] q = new double[fields.size()][5];
        for (int i = 0; i < who.length; i++) {
            if (who[i] < 0) continue;
            Field f = fields.get(who[i]);
            double x = x(i) - f.x, z = z(i) - f.z;
            double[] v = q[who[i]];
            v[0] += x * x;
            v[1] += z * z;
            v[2] += x * z;
            v[3] += x * g[i];
            v[4] += z * g[i];
        }
        for (Field f : fields) {
            if (f.n == 0 || f.index < first) continue;
            double[] v = q[f.index];
            double det = v[0] * v[1] - v[2] * v[2], sx = det < 1e-6 ? 0 : (v[3] * v[1] - v[4] * v[2]) / det, sz = det < 1e-6 ? 0 : (v[4] * v[0] - v[3] * v[2]) / det;
            f.dir = Math.hypot(sx, sz) > 0.05 ? Math.atan2(sz, sx) + Math.PI / 2 : 0.5 * Math.atan2(2 * v[2], v[0] - v[1]);
        }
    }

    // ================================================================================================= what is there

    /** The field at a place, its edges rounded over the cells: each cell counts by a bell of 12 blocks. Null for none. */
    Field at(double x, double z) {
        double u = x / S - 0.5 - x0, v = z / S - 0.5 - z0;
        int a = (int) Math.rint(u), b = (int) Math.rint(v);
        double fu = u - a, fv = v - b;
        double u0 = 0.5 * (0.5 - fu) * (0.5 - fu), u1 = 0.75 - fu * fu, u2 = 0.5 * (0.5 + fu) * (0.5 + fu);
        double v0 = 0.5 * (0.5 - fv) * (0.5 - fv), v1 = 0.75 - fv * fv, v2 = 0.5 * (0.5 + fv) * (0.5 + fv);
        int best = 0;
        double most = -1;
        // the few different fields there are among nine cells
        for (int q = 0; q < 9; q++) {
            int k = cell(a + q % 3 - 1, b + q / 3 - 1);
            boolean first = true;
            for (int r = 0; r < q && first; r++) if (cell(a + r % 3 - 1, b + r / 3 - 1) == k) first = false;
            if (!first) continue;
            double sum = 0;
            for (int r = q; r < 9; r++) if (cell(a + r % 3 - 1, b + r / 3 - 1) == k) sum += (r % 3 == 0 ? u0 : r % 3 == 1 ? u1 : u2) * (r / 3 == 0 ? v0 : r / 3 == 1 ? v1 : v2);
            if (sum > most) {
                most = sum;
                best = k;
            }
        }
        return best == 0 ? null : fields.get(best - 1);
    }

    int cell(int a, int b) {
        return a < 0 || b < 0 || a >= w || b >= h ? 0 : at[b * w + a];
    }

    /** Lets go of what is only needed while the net is made. */
    void settle() {
        g = null;
        who = null;
        out = null;
        stamp = seen = null;
        lined = null;
    }

    // ================================================================================================= woods

    /**
     * Two or three small woods: a piece between two roads or by the water that nobody would plough, or else the corner of
     * a large field.
     */
    void woods(int number) {
        List<Field> small = new ArrayList<>(), big = new ArrayList<>();
        for (Field f : fields) {
            if (f.n == 0 || f.out < 0.1 || f.index < first || f.far) continue;
            if (f.n >= 14 && f.n < 90 && f.core > 3) small.add(f);
            if (f.n > 330) big.add(f);
        }
        small.sort(Comparator.<Field>comparingDouble(f -> -(f.steep + f.low + 0.4 * SettlementIndex.unit(f.id))).thenComparingInt(f -> f.index));
        big.sort(Comparator.<Field>comparingDouble(f -> SettlementIndex.unit(SettlementIndex.mix(f.id, 5, 5))).thenComparingInt(f -> f.index));
        for (Field f : small) {
            if (number <= 0) return;
            f.wood = true;
            number--;
        }
        for (Field f : big) {
            if (number <= 0) return;
            // its furthest corner from the houses, or the wettest
            double a = 2 * Math.PI * SettlementIndex.unit(SettlementIndex.mix(f.id, 5, 6)), best = -1e9;
            int o = -1;
            for (int i = 0; i < who.length; i++) if (who[i] == f.index) {
                double v = (x(i) - f.x) * Math.cos(a) + (z(i) - f.z) * Math.sin(a) + 60 * out[i];
                if (v > best) {
                    best = v;
                    o = i;
                }
            }
            double r = 22 + 14 * SettlementIndex.unit(SettlementIndex.mix(f.id, 5, 7)), ox = x(o), oz = z(o);
            List<Integer> in = new ArrayList<>();
            for (int i = 0; i < who.length; i++) if (who[i] == f.index && Math.hypot(x(i) - ox, z(i) - oz) + 14 * (Layout.noise(x(i), z(i), 22, seed + 41) - 0.5) < r) in.add(i);
            if (in.size() < 14 || in.size() > f.n / 2) continue;
            int[] c = in.stream().mapToInt(Integer::intValue).toArray();
            f.n -= c.length;
            field(c, c.length, SettlementIndex.mix(f.id, 5, 8));
            Field t = fields.get(fields.size() - 1);
            double[] mid = middle(c);
            t.x = mid[0];
            t.z = mid[1];
            t.out = f.out;
            t.cost = f.cost;
            t.steep = f.steep;
            t.low = f.low;
            t.good = f.good;
            t.dry = 1;
            t.core = 9;
            t.wood = true;
            number--;
        }
    }

    // ================================================================================================= lanes and gates

    /**
     * Lanes along the boundaries of the worked fields. {@code village}: 1 on a street, 2 where a house or yard is in the
     * way, else 0. One search from all roads, streets and the village at once finds the shortest way along the
     * boundaries to every corner; then the fields without a way get one, the furthest first.
     */
    void lanes(Village village, boolean between) {
        int W = w + 1, N = W * (h + 1);
        int[] cost = new int[N], back = new int[N];
        Arrays.fill(cost, Integer.MAX_VALUE);
        Arrays.fill(back, -1);
        boolean[] road = new boolean[N], shut = new boolean[N];
        for (Road r : roads)
            for (int i = 1; i < r.xs.length; i++) {
                double len = Math.hypot(r.xs[i] - r.xs[i - 1], r.zs[i] - r.zs[i - 1]);
                for (double q = 0; q <= len; q += 2) {
                    int a = (int) Math.rint((r.xs[i - 1] + (r.xs[i] - r.xs[i - 1]) * q / Math.max(1e-6, len)) / S) - x0, b = (int) Math.rint((r.zs[i - 1] + (r.zs[i] - r.zs[i - 1]) * q / Math.max(1e-6, len)) / S) - z0;
                    if (a > 0 && b > 0 && a < w && b < h) road[b * W + a] = true;
                }
            }
        for (int b = 1; b < h; b++) for (int a = 1; a < w; a++) {
            int k = village.at((x0 + a) * S, (z0 + b) * S);
            if (k == 1) road[b * W + a] = true;
            else if (k == 2) {
                shut[b * W + a] = true;
                road[b * W + a] = false;
            }
        }
        // one queue for each cost, first in first out; a step costs 2 to 12, so sixteen of them go round
        int[][] bucket = new int[16][256];
        int[] size = new int[16];
        for (int i = 0; i < N; i++) if (road[i]) {
            cost[i] = 0;
            push(bucket, size, 0, i);
        }
        int left = 1;
        for (int c = 0; left > 0 && c < 6000; c++) {
            int[] q = bucket[c & 15];
            int end = size[c & 15];
            size[c & 15] = 0;
            for (int o = 0; o < end; o++) {
                int i = q[o];
                if (cost[i] != c) continue;
                int a = i % W, b = i / W;
                for (int d = 0; d < 4; d++) {
                    int na = a + DX[d], nb = b + DZ[d];
                    if (na < 1 || nb < 1 || na >= w || nb >= h) continue;
                    // the cells on both sides of the step
                    int p = d == 0 ? cell(a, b - 1) : d == 2 ? cell(na, b - 1) : d == 1 ? cell(a - 1, b) : cell(a - 1, nb), s = d == 0 ? cell(a, b) : d == 2 ? cell(na, b) : d == 1 ? cell(a, b) : cell(a, nb);
                    int j = nb * W + na;
                    if (shut[j] || !worked(p) && !worked(s) && village.at((x0 + na) * S, (z0 + nb) * S) != 3) continue;
                    int e = c + (p != s ? 2 : 11) + (int) (SettlementIndex.mix(seed, j, 77) & 1);
                    if (e >= cost[j]) continue;
                    cost[j] = e;
                    back[j] = i;
                    push(bucket, size, e & 15, j);
                }
            }
            left = 0;
            for (int o : size) left += o;
        }
        // who has a way already, and the nearest corner of those who have not
        boolean[] reached = new boolean[fields.size()], lane = new boolean[N];
        int[] near = new int[fields.size()];
        Arrays.fill(near, -1);
        for (int i = 0; i < N; i++) {
            if (cost[i] == Integer.MAX_VALUE) continue;
            for (int q = 0; q < 4; q++) {
                int k = cell(i % W - (q & 1), i / W - (q >> 1));
                if (!worked(k)) continue;
                if (road[i]) reached[k - 1] = true;
                if (near[k - 1] < 0 || cost[i] < cost[near[k - 1]]) near[k - 1] = i;
            }
        }
        List<Field> order = new ArrayList<>();
        for (Field f : fields) if (worked(f.index + 1) && near[f.index] >= 0) order.add(f);
        order.sort(Comparator.<Field>comparingInt(f -> -cost[near[f.index]]).thenComparingInt(f -> f.index));
        for (Field f : order) {
            if (!between) break;
            if (reached[f.index] || !f.open && f.common) continue;
            // it is enough if the way leads through one other field
            if (SettlementIndex.unit(SettlementIndex.mix(f.id, 6, 1)) < 0.3 && beside(f.index, reached)) continue;
            List<double[]> p = new ArrayList<>();
            for (int i = near[f.index]; i >= 0; i = back[i]) {
                p.add(new double[]{(x0 + i % W) * S, (z0 + i / W) * S});
                boolean met = lane[i] || road[i];
                lane[i] = true;
                for (int q = 0; q < 4; q++) {
                    int k = cell(i % W - (q & 1), i / W - (q >> 1));
                    if (k > 0) reached[k - 1] = true;
                }
                if (met) break;
            }
            if (p.size() > 5) lanes.add(smooth(p));
        }
        for (Field f : fields) f.behind = f.index < reached.length && !reached[f.index];
    }

    private static void push(int[][] bucket, int[] size, int b, int i) {
        if (size[b] == bucket[b].length) bucket[b] = Arrays.copyOf(bucket[b], 2 * size[b]);
        bucket[b][size[b]++] = i;
    }

    interface Village {
        int at(int x, int z);
    }

    private boolean worked(int k) {
        return k > 0 && fields.get(k - 1).of != null;
    }

    private boolean beside(int f, boolean[] reached) {
        for (int o : beside[f]) if (reached[o] && worked(o + 1)) return true;
        return false;
    }

    /** For each field the fields it touches, by number, how many cells long, and its whole edge but the parts along water. */
    int[][] beside, shared;
    int[] edge;

    void neighbours() {
        List<java.util.TreeMap<Integer, Integer>> all = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) all.add(new java.util.TreeMap<>());
        edge = new int[fields.size()];
        for (int i = 0; i < at.length; i++) {
            if (at[i] == 0) continue;
            for (int d = 0; d < 4; d++) {
                int j = next(i, d);
                if (j < 0 || at[j] == at[i]) continue;
                edge[at[i] - 1]++;
                if (at[j] != 0) all.get(at[i] - 1).merge(at[j] - 1, 1, Integer::sum);
            }
        }
        beside = new int[all.size()][];
        shared = new int[all.size()][];
        for (int i = 0; i < beside.length; i++) {
            beside[i] = all.get(i).keySet().stream().mapToInt(Integer::intValue).toArray();
            shared[i] = all.get(i).values().stream().mapToInt(Integer::intValue).toArray();
        }
    }

    /** How much of a field's edge lies against fields that are worked already, 0 to 1. */
    double held(Field f) {
        int sum = 0;
        for (int k = 0; k < beside[f.index].length; k++) if (fields.get(beside[f.index][k]).taken) sum += shared[f.index][k];
        return sum / (double) Math.max(1, edge[f.index]);
    }

    /** A line along cells made to run as a cart would: every third corner kept, then cut twice. */
    private static double[] smooth(List<double[]> p) {
        List<double[]> c = new ArrayList<>();
        for (int i = 0; i < p.size(); i += 3) c.add(p.get(i));
        if ((p.size() - 1) % 3 != 0) c.add(p.get(p.size() - 1));
        for (int round = 0; round < 2; round++) {
            List<double[]> d = new ArrayList<>();
            d.add(c.get(0));
            for (int i = 1; i < c.size(); i++) {
                double[] a = c.get(i - 1), b = c.get(i);
                if (i > 1) d.add(new double[]{0.75 * a[0] + 0.25 * b[0], 0.75 * a[1] + 0.25 * b[1]});
                if (i < c.size() - 1) d.add(new double[]{0.25 * a[0] + 0.75 * b[0], 0.25 * a[1] + 0.75 * b[1]});
            }
            d.add(c.get(c.size() - 1));
            c = d;
        }
        double[] out = new double[2 * c.size()];
        for (int i = 0; i < c.size(); i++) {
            out[2 * i] = c.get(i)[0];
            out[2 * i + 1] = c.get(i)[1];
        }
        return out;
    }

    /**
     * One gate for every field that has a boundary round it: to the lane, road or village where it touches one, else to the
     * neighbour that is reached. {@code shut}: whether a field has a boundary of its own.
     */
    void gates(boolean[] shut) {
        // cell edges of each field by what lies across: other field, lane or road (-1), open land (0)
        List<Map<Integer, List<double[]>>> edges = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) edges.add(null);
        for (int i = 0; i < at.length; i++) {
            if (!worked(at[i]) || !shut[at[i] - 1]) continue;
            Map<Integer, List<double[]>> m = edges.get(at[i] - 1);
            if (m == null) edges.set(at[i] - 1, m = new HashMap<>());
            for (int d = 0; d < 4; d++) {
                int j = next(i, d), k = j < 0 ? 0 : at[j];
                if (k == at[i]) continue;
                double x = x(i) + DX[d] * S / 2.0, z = z(i) + DZ[d] * S / 2.0;
                double[] near = line(x, z);
                m.computeIfAbsent(near[0] < 7 ? -1 : k, q -> new ArrayList<>()).add(new double[]{x, z, DX[d], DZ[d], near[1], near[2]});
            }
        }
        for (Field f : fields) {
            Map<Integer, List<double[]>> m = f.index < edges.size() ? edges.get(f.index) : null;
            if (m == null || f.gated) continue;
            f.gated = true;
            List<double[]> e = m.get(-1);
            if (e == null || e.size() < 3) {
                e = null;
                int size = 0;
                List<Integer> ks = new ArrayList<>(m.keySet());
                Collections.sort(ks);
                for (int k : ks) if (k > 0 && worked(k) && m.get(k).size() > size && (!fields.get(k - 1).behind || k - 1 < f.index)) {
                    e = m.get(k);
                    size = e.size();
                }
                if (e == null) e = m.get(0);
            }
            if (e == null) continue;
            // a third along the stretch, away from corners
            double cx = 0, cz = 0;
            for (double[] q : e) {
                cx += q[0];
                cz += q[1];
            }
            cx /= e.size();
            cz /= e.size();
            double u = SettlementIndex.unit(SettlementIndex.mix(f.id, 6, 3)), best = 1e9;
            double[] at = null;
            for (double[] q : e) {
                double v = Math.abs(Math.hypot(q[0] - cx, q[1] - cz) - 6 - 14 * u) + 3 * SettlementIndex.unit(SettlementIndex.mix(f.id, Math.round(q[0]), Math.round(q[1])));
                // the boundary goes on the same way on both sides
                int beside = 0;
                for (double[] o : e) if (o != q && Math.hypot(o[0] - q[0], o[1] - q[1]) < 6.5) beside++;
                if (beside < 2) v += 30;
                for (Gate g : gates) if (Math.hypot(g.x - q[0], g.z - q[1]) < 7) v += 25;   // nor beside a neighbour's gate
                if (v < best) {
                    best = v;
                    at = q;
                }
            }
            double nx = at[2], nz = at[3], ox = at[0], oz = at[1];
            if (line(ox, oz)[0] < 7) {   // straight to the lane
                double dx = at[4] - ox, dz = at[5] - oz, l = Math.hypot(dx, dz);
                if (l > 1.2) {
                    nx = dx / l;
                    nz = dz / l;
                }
                gates.add(new Gate(ox, oz, nx, nz, -7, 7));
            } else {
                // square to the boundary as it runs over a few cells
                double sx = 0, sz = 0;
                for (double[] o : e) if (Math.hypot(o[0] - ox, o[1] - oz) < 13) {
                    sx += o[2];
                    sz += o[3];
                }
                double l = Math.hypot(sx, sz);
                if (l > 1e-6) {
                    nx = sx / l;
                    nz = sz / l;
                }
                gates.add(new Gate(ox, oz, nx, nz, -4.5, 4.5));
            }
        }
    }

    /** Cells within about 12 blocks of a road or lane. */
    private volatile boolean[] lined;

    private void line() {
        boolean[] lined = new boolean[at.length];
        List<double[]> all = new ArrayList<>(lanes);
        for (Road r : roads) {
            double[] l = new double[2 * r.xs.length];
            for (int i = 0; i < r.xs.length; i++) {
                l[2 * i] = r.xs[i];
                l[2 * i + 1] = r.zs[i];
            }
            all.add(l);
        }
        for (double[] l : all)
            for (int i = 2; i < l.length; i += 2) {
                double len = Math.hypot(l[i] - l[i - 2], l[i + 1] - l[i - 1]);
                for (double q = 0; q <= len; q += 4) {
                    double u = q / Math.max(1e-6, len);
                    int a = Math.floorDiv((int) Math.floor(l[i - 2] + u * (l[i] - l[i - 2])), S) - x0, b = Math.floorDiv((int) Math.floor(l[i - 1] + u * (l[i + 1] - l[i - 1])), S) - z0;
                    for (int d = Math.max(0, b - 3); d <= Math.min(h - 1, b + 3); d++) for (int c = Math.max(0, a - 3); c <= Math.min(w - 1, a + 3); c++) lined[d * w + c] = true;
                }
            }
        this.lined = lined;
    }

    /** {distance to the nearest road or lane, the point on it}; far away where none is near. */
    double[] line(double x, double z) {
        if (lined == null) line();
        int ca = Math.floorDiv((int) Math.floor(x), S) - x0, cb = Math.floorDiv((int) Math.floor(z), S) - z0;
        if (ca < 0 || cb < 0 || ca >= w || cb >= h || !lined[cb * w + ca]) return new double[]{1e9, x, z};
        double best = 1e9, px = 0, pz = 0;
        for (Road r : roads)
            for (int i = 1; i < r.xs.length; i++) {
                if (beyond(x, z, r.xs[i - 1], r.zs[i - 1], r.xs[i], r.zs[i], best)) continue;
                double[] q = segment(x, z, r.xs[i - 1], r.zs[i - 1], r.xs[i], r.zs[i]);
                if (q[0] >= best) continue;
                best = q[0];
                px = r.xs[i - 1] + q[1] * (r.xs[i] - r.xs[i - 1]);
                pz = r.zs[i - 1] + q[1] * (r.zs[i] - r.zs[i - 1]);
            }
        for (double[] l : lanes)
            for (int i = 2; i < l.length; i += 2) {
                if (beyond(x, z, l[i - 2], l[i - 1], l[i], l[i + 1], best)) continue;
                double[] q = segment(x, z, l[i - 2], l[i - 1], l[i], l[i + 1]);
                if (q[0] >= best) continue;
                best = q[0];
                px = l[i - 2] + q[1] * (l[i] - l[i - 2]);
                pz = l[i - 1] + q[1] * (l[i + 1] - l[i - 1]);
            }
        return new double[]{best, px, pz};
    }

    // ================================================================================================= trees

    /** Trees in the boundaries, one every {@code every} blocks or so, along the water and in the woods. */
    void trees(double every, boolean[] shut, Country.Walk walk) {
        trees.clear();
        for (int i = 0; i < at.length; i++) {
            int a = i % w, b = i / w, k = at[i];
            if (k == 0 || !worked(k)) continue;
            Field f = fields.get(k - 1);
            long q = SettlementIndex.mix(seed + 61, i % w + x0, i / w + z0);
            double u = SettlementIndex.unit(q);
            if (f.wood) {
                // one to about 30 square blocks, never two side by side
                if ((a + x0 & 1) == 0 && (b + z0 & 1) == 0 || u < 0.12) add(x(i) + jitter(q, 1), z(i) + jitter(q, 2), q, u < 0.35, true);
                continue;
            }
            boolean edge = false, wet = false;
            for (int d = 0; d < 4; d++) {
                int j = next(i, d), o = j < 0 ? 0 : at[j];
                if (d < 2 && o != k && (shut[k - 1] || o > 0 && shut[o - 1])) edge = true;
            }
            for (int d = -1; d <= 1 && !wet; d++) for (int c = -1; c <= 1; c++) {
                int e = (a >> 1) + c, o = (b >> 1) + d;
                if (e >= 0 && o >= 0 && e < walk.n && o < walk.n && walk.water(o * walk.n + e) == Country.RIVER) wet = true;
            }
            if (edge && every > 0 && u < 1.35 * S / every) add(x(i) + 2 + 0.4 * jitter(q, 1), z(i) + 2 + 0.4 * jitter(q, 2), q, (q >>> 40 & 3) != 0, false);
            else if (wet && u < 0.24) add(x(i) + jitter(q, 1), z(i) + jitter(q, 2), q, false, false);
        }
    }

    private static double jitter(long q, int k) {
        return 2.4 * (SettlementIndex.unit(SettlementIndex.mix(q, 7, k)) - 0.5);
    }

    private void add(double x, double z, long q, boolean old, boolean wood) {
        for (Gate t : gates) if (Math.hypot(t.x - x, t.z - z) < 5.5) return;
        for (int i = trees.size() - 1; i >= 0 && i > trees.size() - 120; i--) if (Math.hypot(trees.get(i).x - x, trees.get(i).z - z) < 4) return;
        if (line(x, z)[0] < 3.2) return;
        trees.add(new Tree((int) Math.floor(x), (int) Math.floor(z), SettlementIndex.unit(SettlementIndex.mix(q, 7, 9)), old, wood, q));
    }
}
