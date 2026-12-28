package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.Castles.Castle;
import com.github.xandergos.terraindiffusionmc.village.Castles.Holder;
import com.github.xandergos.terraindiffusionmc.village.Castles.Place;
import com.github.xandergos.terraindiffusionmc.village.Castles.Watch;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Water;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.WindField;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Where exactly a castle of {@link Castles} stands: on the finished ground of one coarse cell (7.68 km), at 30 m a pixel.
 *
 * <p>A place is worth holding when it stands clear above the land round it, falls away (or has water) on most sides and
 * can be come to on one side only, and when one sees from it what is to be watched: the roads, their crossings and
 * passes, the meeting of two rivers, the harbour, the town itself. Then the walls need room on ground gentle enough. A
 * castle of a town stands near it; one in the empty land above a road. Where nothing is good enough there is none.
 *
 * <p>It asks for settlements, lights, monasteries and the lines of the roads on the map, none of which ask for castles.
 */
final class CastleSearch {
    /** Blocks round a point whose mean height it is measured against. */
    static final int AROUND = 150;
    private static final int CELL = 256, RAYS = 32;
    /** Pixels (420 m) within which the sides of the hill fall, and (3 km) as far as a watchman makes out travellers. */
    private static final int SIDE = 14, SEE = 100;
    /** Blocks the watchman stands above the ground. */
    private static final int EYE = 12;
    /** Below this a place is not worth a castle. */
    private static final double LEAST = 0.22;
    private static final int LOOKED = 500;

    private final Castle c;
    private final SettlementIndex.Settlement town;   // where it stands; null for one in the empty land
    private final int s, i0, j0, n, edge;
    private final double up;   // blocks for a metre
    private final float[] z, slope, mean, fresh;
    private final byte[] wet;   // 1 sea, 2 river, 3 lake
    private float[] street;   // pixels to the nearest road
    private final List<SiteFeature> features;
    private final float[] climate;
    private final double[] sin = new double[RAYS], cos = new double[RAYS];
    private final float[] fall = new float[RAYS], deep = new float[RAYS], high = new float[RAYS];
    private final boolean[] water = new boolean[RAYS], guarded = new boolean[RAYS];
    private final int[] seen, from;
    private int mark;

    /** Something to watch: a pixel, how much it is worth to see it, and (for a road) which part of the whole it is. */
    private record Point(int i, int j, Watch what, double worth) {
    }

    private final List<Point> points = new ArrayList<>();

    private CastleSearch(Castle c, SettlementIndex.Settlement town) {
        this.c = c;
        this.town = town;
        s = SettlementIndex.scale();
        up = s / 30.0;
        int cb = SettlementIndex.coarseBlocks(), rim = Math.max(24, Castles.radius(Castles.AREA.length - 1) / s + 4);
        int ci = Math.floorDiv(town == null ? c.z() : town.z(), cb), cj = Math.floorDiv(town == null ? c.x() : town.x(), cb);
        edge = rim;
        n = CELL + 2 * rim;
        i0 = ci * CELL - rim;
        j0 = cj * CELL - rim;
        // (small scales: what is wider than the rim known round a cell needs the rivers beside as well)
        SiteSearch.Land l = SiteSearch.land(i0, j0, n, rim == 24 ? new int[]{ci, cj, ci + 1, cj + 1} : new int[]{ci - 1, cj - 1, ci + 2, cj + 2});
        z = l.elev();
        features = l.features() == null ? List.of() : l.features();
        wet = new byte[n * n];
        byte[] two = new byte[n * n];
        for (int k = 0; k < wet.length; k++) {
            wet[k] = (byte) (l.water() != null && l.water()[k] != 0 ? l.water()[k] == 1 ? 2 : 3 : z[k] <= 0f ? 1 : 0);
            two[k] = (byte) (wet[k] >= 2 ? 1 : 0);
        }
        slope = SiteSearch.slope(l, wet, n, 0);
        fresh = SiteSearch.distance(two, n, 1);
        mean = mean(Math.max(2, AROUND / s));
        for (int a = 0; a < RAYS; a++) {
            sin[a] = Math.sin(2 * Math.PI * a / RAYS);
            cos[a] = Math.cos(2 * Math.PI * a / RAYS);
        }
        climate = SiteClimate.at(town == null ? c.x() : town.x(), town == null ? c.z() : town.z(), cb);
        seen = new int[n * n];
        from = new int[n * n];
    }

    /** Blocks beyond the houses of its town within which a castle stands (2.6 km; more blocks at small, fewer at large scales). */
    static int far() {
        return Math.max(200, Math.min(700, 87 * SettlementIndex.scale()));
    }

    /** The best place, or null when none is worth a castle. */
    static Castles.Site best(Castle c) {
        SettlementIndex.Settlement town = null;
        if (c.ofTown()) {
            boolean before = SettlementIndex.missed();
            SettlementIndex.Placed p = SettlementIndex.onGround(c.town());
            if (SettlementIndex.missed()) throw new SiteSearch.NoGround(null);
            if (before) SettlementIndex.miss();
            if (p == null || p.s().buildings() < Castles.LEAST) return null;   // the ground carries no such town
            town = p.s();
        }
        return new CastleSearch(c, town).search();
    }

    private double x(int k) {
        return (j0 + k % n + 0.5) * s;
    }

    private double y(int k) {
        return (i0 + k / n + 0.5) * s;
    }

    private static float smooth(double v, double a, double b) {
        return SiteClimate.smooth((float) v, (float) a, (float) b);
    }

    /** Mean height over the squares of 2 r + 1 pixels. */
    private float[] mean(int r) {
        double[] t = new double[(n + 1) * (n + 1)];
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                int o = (i + 1) * (n + 1) + j + 1;
                t[o] = t[o - 1] + t[o - n - 1] - t[o - n - 2] + Math.max(0f, z[i * n + j]);
            }
        float[] out = new float[n * n];
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                int a = Math.max(0, i - r), b = Math.min(n, i + r + 1), e = Math.max(0, j - r), g = Math.min(n, j + r + 1);
                out[i * n + j] = (float) ((t[b * (n + 1) + g] - t[a * (n + 1) + g] - t[b * (n + 1) + e] + t[a * (n + 1) + e]) / ((b - a) * (g - e)));
            }
        return out;
    }

    // ------------------------------------------------------------------ how the ground lies

    /** What lies in every direction from pixel k; {@code in}: pixels its walls take. */
    private void look(int k, int in) {
        int i = k / n, j = k % n;
        float e = Math.max(0f, z[k]);
        for (int a = 0; a < RAYS; a++) {
            float f = 0, d = 0, h = 0;
            boolean w = false;
            for (int r = 2; r <= in + SIDE; r++) {
                int y = (int) Math.round(i + r * sin[a]), x = (int) Math.round(j + r * cos[a]);
                if (y < 0 || x < 0 || y >= n || x >= n) break;
                int o = y * n + x;
                float g = e - Math.max(0f, z[o]);
                f = Math.max(f, g / (30f * Math.max(2, r - in / 2)));   // (as steep as from the wall, not from the middle)
                d = Math.max(d, g);
                h = Math.max(h, -g);
                w |= wet[o] != 0 && r <= in + 7;
            }
            fall[a] = f;
            deep[a] = d;
            high[a] = h;
            water[a] = w;
            guarded[a] = w || f >= 0.25f && d >= 18f;
        }
    }

    /** How the last looked at pixel can be come to: the middle of the widest open side, its width in rays, and the open sides. */
    private int[] open() {
        int best = -1, wide = 0, arcs = 0;
        for (int a = 0; a < RAYS; a++) {
            if (guarded[a] || !guarded[(a + RAYS - 1) % RAYS]) continue;
            int m = 0;
            while (!guarded[(a + m) % RAYS]) m++;
            arcs++;
            if (m > wide) {
                wide = m;
                best = (a + (m - 1) / 2) % RAYS;
            }
        }
        if (arcs == 0 && !guarded[0]) return new int[]{0, RAYS, 1};
        if (arcs > 0) return new int[]{best, wide, arcs};
        for (int a = 0; a < RAYS; a++) if (!water[a] && (best < 0 || fall[a] < fall[best])) best = a;   // the gentlest slope
        return new int[]{Math.max(0, best), 0, 0};
    }

    private static int turn(int a, int b) {
        int d = Math.abs(a - b) % RAYS;
        return Math.min(d, RAYS - d);
    }

    /** What kind of place the last looked at pixel is, or null when it commands nothing; its worth goes to {@code out[0]}. */
    private Place rate(int k, double[] out) {
        int g = 0, w = 0, dry = 0;
        double mid = 0;
        for (int a = 0; a < RAYS; a++) {
            if (guarded[a]) g++;
            if (water[a]) w++;
            else {
                dry++;
                mid += Math.min(1.2, fall[a]);
            }
        }
        double over = z[k] - mean[k], part = g / (double) RAYS, sea = w / (double) RAYS;
        int[] o = open();
        double other = 0, behind = 0;
        for (int a = 0; a < RAYS; a++) {
            if (o[1] > 0 && turn(a, o[0]) <= Math.max(5, o[1] / 2 + 1)) behind = Math.max(behind, high[a]);
            else other = Math.max(other, high[a]);
        }
        // nobody likes to be shot at from above; behind the neck that can be borne
        double above = (1 - 0.75 * smooth(other, 8, 40)) * (1 - 0.45 * smooth(behind, 15, 80));
        double hold = smooth(over, 12, 60) * smooth(over * up, 1.5, 7) * smooth(part, 0.4, 0.8) * (o[2] <= 1 ? 1 : o[2] == 2 ? 0.9 : 0.6) * above;
        double low = sea < 0.5 ? 0 : 0.35 * smooth(sea, 0.5, 0.85) * smooth(lift(k), 0.8, 2.5) * above;
        out[0] = Math.max(hold, low);
        if (out[0] <= 0.03) return null;
        if (low > hold || sea >= 0.6 && over < 25) return Place.WATER;
        if (dry > 0 && mid / dry >= 0.62) return Place.CRAG;
        if (o[1] <= 1) return Place.HILLTOP;
        if (o[2] >= 2) for (int a = 0; a < RAYS; a++) if (!guarded[a] && turn(a, o[0]) >= 11) return Place.RIDGE;
        return Place.SPUR;
    }

    /** Blocks pixel k lies above the water nearest to it, as far as that matters. */
    private double lift(int k) {
        float low = Float.MAX_VALUE;
        int i = k / n, j = k % n, r = 8;
        for (int a = -r; a <= r; a++)
            for (int b = -r; b <= r; b++) {
                int y = i + a, x = j + b;
                if (y >= 0 && x >= 0 && y < n && x < n && wet[y * n + x] != 0) low = Math.min(low, Math.max(0f, z[y * n + x]));
            }
        return low == Float.MAX_VALUE ? 99 : (z[k] - low) * up;
    }

    // ------------------------------------------------------------------ what there is to watch

    private int pixel(double x, double z) {
        int j = (int) Math.floor(x / s) - j0, i = (int) Math.floor(z / s) - i0;
        return i < 0 || j < 0 || i >= n || j >= n ? -1 : i * n + j;
    }

    private void point(double x, double z, Watch what, double worth) {
        int k = pixel(x, z);
        if (k >= 0 && worth > 0) points.add(new Point(k / n, k % n, what, worth));
    }

    private void points() {
        if (town != null) {
            point(town.x(), town.z(), Watch.TOWN, 0.3);
            if (town.livelihood().bySea()) point(town.waterX(), town.waterZ(), Watch.HARBOUR, 0.5);
            else if (town.kind().byWater()) point(town.waterX(), town.waterZ(), town.kind() == SiteKind.CONFLUENCE ? Watch.MEETING : Watch.CROSSING, 0.4);
        }
        for (SiteFeature f : features) if (f.kind() == SiteKind.CONFLUENCE) point(f.x(), f.z(), Watch.MEETING, 0.45 * f.worth());
        int x0 = j0 * s, z0 = i0 * s;
        java.util.HashSet<Long> had = new java.util.HashSet<>();
        List<RoadNetwork.PlacedLink> all = new ArrayList<>();
        // (what was left out before says nothing about these roads, and whoever asks for it later still has to hear of it)
        boolean before = SettlementIndex.missed();
        int misses = RoadNetwork.misses();
        if (town != null) for (RoadNetwork.PlacedLink l : RoadNetwork.away(town)) if (had.add(l.l().key)) all.add(l);
        for (RoadNetwork.PlacedLink l : RoadNetwork.linksIn(x0, z0, x0 + n * s, z0 + n * s, 0)) if (had.add(l.l().key)) all.add(l);
        if (RoadNetwork.misses() != misses) throw new SiteSearch.NoGround(null);
        if (before) SettlementIndex.miss();
        byte[] on = new byte[n * n];
        for (RoadNetwork.PlacedLink l : all) road(l.l(), l.shiftX(), on);
        street = SiteSearch.distance(on, n, 1);
    }

    /** The points of a road: a crossing of a river, a pass between two heights, and the road itself every 300 m. */
    private void road(RoadNetwork.Link l, int shift, byte[] on) {
        double much = l.cls == RoadNetwork.HIGHWAY ? 1 : l.cls == RoadNetwork.TRUNK ? 0.9 : l.cls == RoadNetwork.ROAD ? 0.7 : 0.45;
        List<int[]> way = new ArrayList<>();
        for (int a = 0; a + 1 < l.xs.length; a++) {
            double dx = l.xs[a + 1] - l.xs[a], dz = l.zs[a + 1] - l.zs[a];
            int m = Math.max(1, (int) (Math.hypot(dx, dz) / s));
            for (int b = 0; b < m; b++) {
                int k = pixel(l.xs[a] + shift + dx * b / m, l.zs[a] + dz * b / m);
                if (k >= 0 && (way.isEmpty() || way.get(way.size() - 1)[0] != k)) way.add(new int[]{k});
            }
        }
        int m = way.size();
        for (int[] p : way) on[p[0]] = 1;
        for (int a = 0; a < m; a += 10) point(x(way.get(a)[0]), y(way.get(a)[0]), Watch.ROAD, 0.11 * much);
        for (int a = 0; a < m; a++) {
            if (wet[way.get(a)[0]] != 2) continue;
            int b = a;
            while (b + 1 < m && wet[way.get(b + 1)[0]] == 2) b++;
            int k = way.get((a + b) / 2)[0];
            point(x(k), y(k), Watch.CROSSING, 0.55 * much);
            a = b + 6;
        }
        for (int a = 20; a < m - 20; a++) {   // highest between two lower stretches, with higher ground on both sides
            int k = way.get(a)[0], i = k / n, j = k % n;
            boolean top = true;
            float left = 1e9f, right = 1e9f;
            for (int b = -20; b <= 20 && top; b++) {
                float e = z[way.get(a + b)[0]];
                top = b < 0 ? e <= z[k] : e < z[k] || b == 0;
                if (b < 0) left = Math.min(left, e);
                if (b > 0) right = Math.min(right, e);
            }
            if (!top || z[k] - Math.max(left, right) < 25) continue;
            int p = way.get(a - 5)[0], q = way.get(a + 5)[0];
            double di = q / n - p / n, dj = q % n - p % n, d = Math.max(1, Math.hypot(di, dj));
            double least = 1e9;
            for (int side = -1; side <= 1; side += 2) {
                float rise = 0;
                for (int r = 3; r <= 14; r++) {
                    int y = (int) Math.round(i + side * r * dj / d), x = (int) Math.round(j - side * r * di / d);
                    if (y >= 0 && x >= 0 && y < n && x < n) rise = Math.max(rise, z[y * n + x] - z[k]);
                }
                least = Math.min(least, rise);
            }
            if (least >= 20) point(x(k), y(k), Watch.PASS, 0.6 * much);
        }
    }

    /** Whether one sees the ground at (i, j) from pixel k. */
    private boolean sees(int k, int i, int j) {
        int ki = k / n, kj = k % n, m = Math.max(Math.abs(i - ki), Math.abs(j - kj));
        double e = Math.max(0, z[k]) + EYE / up, t = Math.max(0, z[i * n + j]) + 2;
        for (int a = 1; a < m; a++) {
            double q = a / (double) m;
            int o = (int) Math.round(ki + (i - ki) * q) * n + (int) Math.round(kj + (j - kj) * q);
            if (z[o] > e + (t - e) * q) return false;
        }
        return true;
    }

    /** How much of what there is to watch is seen from pixel k, 0..1; the most worth of it goes to {@code what[0]}. */
    private double view(int k, Point[] what) {
        double not = 1, most = 0, road = 0;
        Point way = null;
        for (Point p : points) {
            double d = Math.hypot(p.i - k / n, p.j - k % n);
            if (d > SEE || !sees(k, p.i, p.j)) continue;
            double w = p.worth * (1 - 0.7 * smooth(d * 30, 900, 3000));
            not *= 1 - w;
            if (p.what == Watch.ROAD) {
                road += w;
                if (way == null || w > way.worth) way = p;
            } else if (w > most) {
                most = w;
                what[0] = p;
            }
        }
        if (way != null && Math.min(0.45, road) > most) what[0] = way;
        // and how far one looks round at all
        int all = 0, open = 0;
        double e = Math.max(0, z[k]) + EYE / up;
        for (int a = 0; a < RAYS; a += 2) {
            double top = -1e9;
            for (int r = 2; r <= 50; r++) {
                int y = (int) Math.round(k / n + r * sin[a]), x = (int) Math.round(k % n + r * cos[a]);
                if (y < 0 || x < 0 || y >= n || x >= n) break;
                double g = (Math.max(0, z[y * n + x]) - e) / r;
                all++;
                if (g >= top) {
                    open++;
                    top = g;
                }
            }
        }
        return (0.25 + 0.75 * (1 - not)) * (0.55 + 0.45 * smooth(open / (double) Math.max(1, all), 0.15, 0.6));
    }

    // ------------------------------------------------------------------ the search

    private record Spot(int k, Place place, double q) {
    }

    private Castles.Site search() {
        points();
        final int cb = SettlementIndex.coarseBlocks(), step = Math.max(2, 16 / s), in = (int) Math.round(Castles.walls(c.size()) / s), rim = (int) Castles.walls(c.size());
        boolean before = SettlementIndex.missed();
        int mx = (j0 + n / 2) * s, mz = (i0 + n / 2) * s;
        List<SettlementIndex.Placed> all = SettlementIndex.in(mx - 3 * cb, mz - 3 * cb, mx + 3 * cb, mz + 3 * cb);
        if (SettlementIndex.missed()) throw new SiteSearch.NoGround(null);
        if (before) SettlementIndex.miss();
        final int may = SettlementIndex.cellBlocks() * 3 / 4;
        final double core = town == null ? 0 : town.coreRadius();
        List<Spot> spots = new ArrayList<>();
        double[] q = new double[1];
        for (int i = edge; i < n - edge; i += step)
            for (int j = edge; j < n - edge; j += step) {
                int k = i * n + j;
                if (wet[k] != 0 || slope[k] > Castles.STEEPEST[0] || z[k] - mean[k] < 10 && fresh[k] > in + 7) continue;
                double x = x(k), y = y(k), near;
                if (town != null) {
                    double d = Math.hypot(x - town.x(), y - town.z());
                    if (d < 0.75 * core + rim + 8 || d > core + far()) continue;
                    near = 1 - 0.55 * smooth(d - core, 100, far());
                } else {
                    double away = Math.max(Math.abs(x - c.x()), Math.abs(y - c.z()));
                    if (away > may) continue;
                    near = 1 - 0.15 * away / may;
                }
                boolean free = true;
                for (SettlementIndex.Placed p : all) free &= town != null && p.s().id() == town.id() || SettlementIndex.toFields(p, (int) x, (int) y) > rim + 20;
                if (!free) continue;
                look(k, in);
                Place place = rate(k, q);
                if (place == null) continue;
                spots.add(new Spot(k, place, q[0] * near * (0.96 + 0.04 * SettlementIndex.unit(SettlementIndex.mix(c.seed(), i0 + i, j0 + j)))));
            }
        spots.sort((a, b) -> a.q != b.q ? Double.compare(b.q, a.q) : Integer.compare(a.k, b.k));
        double most = LEAST;
        Spot best = null;
        Point watch = null;
        int[] room = null;
        int size = 0, tried = 0;
        for (Spot p : spots) {
            if (p.q <= most || tried++ > LOOKED) break;
            Point[] what = new Point[1];
            double v = p.q * view(p.k, what);
            if (c.holder() == Holder.PILLAGERS && (what[0] == null || what[0].what == Watch.TOWN || what[0].what == Watch.MEETING)) v *= 0.3;   // (nobody comes by)
            if (v <= most) continue;
            int[] walls = walls(p.k);
            int carries = carries(walls);
            if (carries < 0) continue;
            v *= Math.pow(Math.min(1, (carries + 1.0) / (c.size() + 1)), 0.6);
            if (v <= most || taken(p.k, Castles.walls(carries))) continue;
            most = v;
            best = p;
            watch = what[0];
            room = walls;
            size = carries;
        }
        return best == null ? null : site(best, watch, size, Arrays.copyOf(room, need(size)), all, most);
    }

    /** Whether a light or a monastery stands there. */
    private boolean taken(int k, double r) {
        boolean before = SettlementIndex.missed();
        int x = (int) x(k), y = (int) y(k), far = (int) r + 40;
        boolean out = !CoastLights.near(x, y, far).isEmpty() || !Monasteries.near(x, y, far).isEmpty();
        if (SettlementIndex.missed()) throw new SiteSearch.NoGround(null);
        if (before) SettlementIndex.miss();
        return out;
    }

    /** Pixels within the walls of a size. */
    private int need(int size) {
        return Math.max(1, (int) Math.round(Castles.AREA[size] / (double) (s * s)));
    }

    private int carries(int[] walls) {
        int size = -1;
        while (size + 1 < Castles.AREA.length && walls.length >= need(size + 1)) size++;
        return size;
    }

    private record Step(int k, double cost) {
    }

    /** The ground within the walls round pixel k, the nearest and highest first, as much as it carries of the largest size: the more, the gentler it has to be, and the more it may fall. */
    private int[] walls(int k0) {
        final int need = need(Castles.AREA.length - 1);
        int[] out = new int[need];
        int top = 0;
        float lo = z[k0], hi = z[k0];
        PriorityQueue<Step> queue = new PriorityQueue<>((a, b) -> a.cost != b.cost ? Double.compare(a.cost, b.cost) : Integer.compare(a.k, b.k));
        mark++;
        queue.add(new Step(k0, 0));
        seen[k0] = mark;
        List<Step> far = new ArrayList<>();   // too far out for the size it has got to
        int size = 0;
        while (top < need) {
            if (size < Castles.AREA.length - 1 && top >= need(size)) {
                size++;
                queue.addAll(far);
                far.clear();
            }
            if (queue.isEmpty()) break;
            Step p = queue.poll();
            if (Math.hypot(p.k / n - k0 / n, p.k % n - k0 % n) * s > Castles.radius(size)) {
                far.add(p);
                continue;
            }
            if (wet[p.k] != 0 || street[p.k] * s < 24 || slope[p.k] > Castles.STEEPEST[size] || (Math.max(hi, z[p.k]) - Math.min(lo, z[p.k])) * up > Castles.FALL[size]) continue;
            lo = Math.min(lo, z[p.k]);
            hi = Math.max(hi, z[p.k]);
            out[top++] = p.k;
            int i = p.k / n, j = p.k % n;
            for (int a = -1; a <= 1; a++)
                for (int b = -1; b <= 1; b++) {
                    int o = p.k + a * n + b;
                    if (a != 0 && b != 0 || i + a < 1 || j + b < 1 || i + a >= n - 1 || j + b >= n - 1 || seen[o] == mark || wet[o] != 0) continue;
                    seen[o] = mark;
                    queue.add(new Step(o, Math.hypot(i + a - k0 / n, j + b - k0 % n) * s + 4 * Math.abs(z[o] - z[k0]) * up));
                }
        }
        return Arrays.copyOf(out, top);
    }

    // ------------------------------------------------------------------ what is told about it

    private int level(double metres) {
        return HeightConverter.convertToMinecraftHeight((short) Math.max(-9000, Math.min(9000, Math.round(metres))), s);
    }

    private Castles.Site site(Spot at, Point watch, int most, int[] room, List<SettlementIndex.Placed> all, double q) {
        int k = at.k, size = Math.min(c.size(), most);
        if (!c.ofTown() || c.holder() != Holder.TOWN) {   // (nobody builds on)
            most = size;
            room = Arrays.copyOf(room, need(size));
        }
        boolean[] in = new boolean[n * n];
        double height = 0;
        int low = k;
        for (int o : room) {
            in[o] = true;
            height += z[o] / room.length;
            if (z[o] < z[low]) low = o;
        }
        look(k, (int) Math.round(Castles.walls(most) / s));
        int[] open = open();
        int radius = Castles.radius(most);
        float facing = watch == null ? (float) Math.atan2(-Math.sin(open[0] * 2 * Math.PI / RAYS), -Math.cos(open[0] * 2 * Math.PI / RAYS)) : (float) Math.atan2(watch.i - k / n, watch.j - k % n);
        int seenAt = watch == null ? k : watch.i * n + watch.j;
        float[] cl = climate == null ? new float[]{0, 10, 9, 700, 1} : SiteClimate.atHeight(climate, (float) height);
        // the garrison fetches it from the stream when that runs by the wall; else a well where the ground water is near, else the rain
        int w = fresh[k] * s <= Castles.walls(most) + 40 ? water(k) : -1;
        Water water = w >= 0 && Math.abs(z[k] - z[w]) * up <= 10 ? wet[w] == 3 ? Water.LAKE : Water.STREAM : cl[4] > (at.place == Place.CRAG ? 0.9f : 0.4f) ? Water.SPRING : Water.NONE;
        if (water == Water.SPRING || water == Water.NONE) w = low;
        double away = 1e18;
        for (SettlementIndex.Placed p : all) away = Math.min(away, Math.hypot(p.x() - x(k), p.s().z() - y(k)));
        if (town != null) away = Math.min(away, Math.hypot(town.x() - x(k), town.z() - y(k)));
        else if (away > 1e17) away = Math.hypot(c.town().x() - x(k), c.town().s().z() - y(k));
        int X = (int) Math.floor(x(k)), Z = (int) Math.floor(y(k));
        return new Castles.Site(c, at.place, watch == null ? Watch.TOWN : watch.what, X, Z, level(z[k]), size, most, radius, ground(k, radius, in, most), facing,
                (float) Math.IEEEremainder(2 * Math.PI * open[0] / RAYS, 2 * Math.PI), (int) Math.round((z[k] - mean[k]) * up),
                (float) Math.IEEEremainder(WindField.dirAt(SettlementIndex.worldSeed(), X, Z) + Math.PI, 2 * Math.PI), water, (int) Math.floor(x(w)), (int) Math.floor(y(w)), level(z[w]),
                (int) Math.floor(x(seenAt)), (int) Math.floor(y(seenAt)), road(k, in, room, open[0], most), cl[1], cl[4], (int) Math.round(away));
    }

    /** The fresh water nearest to pixel k, or -1. */
    private int water(int k) {
        while (fresh[k] > 0f) {
            int best = k, i = k / n, j = k % n;
            for (int a = -1; a <= 1; a++)
                for (int b = -1; b <= 1; b++) if (i + a >= 0 && j + b >= 0 && i + a < n && j + b < n && fresh[k + a * n + b] < fresh[best]) best = k + a * n + b;
            if (best == k) return -1;
            k = best;
        }
        return k;
    }

    /** Blocks from its middle at which the road to a castle of a size ends: clear of the outermost gate, with room for the way down from it. */
    private static final int[] OUT = {46, 64, 104, 156};

    /**
     * Where the way to the town, or to the road it lies above, leaves the hill: on the easiest line of the 30 m ground, which
     * climbs along the slope, some blocks outside the walls.
     */
    private Monasteries.Road road(int k, boolean[] in, int[] room, int neck, int most) {
        float[] cost = new float[n * n];
        Arrays.fill(cost, Float.MAX_VALUE);
        PriorityQueue<Step> queue = new PriorityQueue<>((a, b) -> a.cost != b.cost ? Double.compare(a.cost, b.cost) : Integer.compare(a.k, b.k));
        for (int o : room) {   // out at the neck: elsewhere it is a detour
            double d = Math.atan2(o / n - k / n, o % n - k % n) - 2 * Math.PI * neck / RAYS;
            cost[o] = o == k ? 6 : (float) (6 * (1 - Math.cos(d)));
            from[o] = o;
            queue.add(new Step(o, cost[o]));
        }
        while (!queue.isEmpty()) {
            Step p = queue.poll();
            if (p.cost > cost[p.k]) continue;
            int i = p.k / n, j = p.k % n;
            for (int a = -1; a <= 1; a++)
                for (int b = -1; b <= 1; b++) {
                    int o = p.k + a * n + b;
                    if (a == 0 && b == 0 || i + a < 0 || j + b < 0 || i + a >= n || j + b >= n || wet[o] == 1 || wet[o] == 3) continue;
                    double d = a != 0 && b != 0 ? 1.414 : 1, g = wet[o] == 2 || wet[p.k] == 2 ? 0 : Math.abs(z[o] - z[p.k]) / (30 * d);
                    if (g > 0.42) continue;
                    float t = (float) (p.cost + d * (1 + g * g / 0.02 + (g > 0.2 ? 4 : 0)) + (wet[o] == 2 ? 6 : 0));   // (a bridge or a ford)
                    if (t < cost[o]) {
                        cost[o] = t;
                        from[o] = p.k;
                        queue.add(new Step(o, t));
                    }
                }
        }
        int goal = -1;
        double least = Double.MAX_VALUE;
        if (town != null) {
            int T = pixel(town.x(), town.z()), r = (int) Math.ceil(0.5 * town.coreRadius() / s);
            for (int a = -r; a <= r; a++)
                for (int b = -r; b <= r; b++) {
                    int i = T / n + a, j = T % n + b;
                    if (T >= 0 && i >= 0 && j >= 0 && i < n && j < n && cost[i * n + j] + 3 * Math.hypot(a, b) < least) {
                        least = cost[i * n + j] + 3 * Math.hypot(a, b);
                        goal = i * n + j;
                    }
                }
        } else {
            for (Point p : points) if (p.what == Watch.ROAD && cost[p.i * n + p.j] < least) least = cost[goal = p.i * n + p.j];
            double tj = c.town().x() / (double) s - j0, ti = c.town().s().z() / (double) s - i0;
            if (goal < 0) for (int o = 0; o < cost.length; o++) {   // no road near: out of the square towards the next settlement
                int i = o / n, j = o % n;
                if (cost[o] == Float.MAX_VALUE || i > 0 && j > 0 && i < n - 1 && j < n - 1) continue;
                double d = cost[o] + 1.3 * Math.hypot(i - ti, j - tj);
                if (d < least) {
                    least = d;
                    goal = o;
                }
            }
        }
        if (goal >= 0 && cost[goal] == Float.MAX_VALUE) goal = -1;
        double out = OUT[most];
        if (goal < 0) {   // the neck at least
            int r = (int) Math.round(out / s), i = Math.max(0, Math.min(n - 1, (int) Math.round(k / n + r * sin[neck]))), j = Math.max(0, Math.min(n - 1, (int) Math.round(k % n + r * cos[neck])));
            int o = i * n + j;
            return new Monasteries.Road((int) Math.floor(x(o)), (int) Math.floor(y(o)), level(z[o]), (float) (2 * Math.PI * neck / RAYS), false);
        }
        List<Integer> way = new ArrayList<>();
        for (int o = goal; !in[o]; o = from[o]) way.add(o);
        int at = way.size() - 1;
        while (at > 0 && Math.hypot(way.get(at) / n - k / n, way.get(at) % n - k % n) * s < out) at--;
        int o = way.isEmpty() ? k : way.get(at), look = way.isEmpty() ? k : way.get(Math.max(0, at - Math.max(2, 40 / s)));
        float dir = look == o ? (float) (2 * Math.PI * neck / RAYS) : (float) Math.atan2(look / n - o / n, look % n - o % n);
        return new Monasteries.Road((int) Math.floor(x(o)), (int) Math.floor(y(o)), level(z[o]), dir, true);
    }

    /** The ground round it in squares of 4 blocks, its heights between the pixels' middles read off evenly. */
    private Monasteries.Ground ground(int k, int radius, boolean[] in, int most) {
        final int g = 4, h = (radius + g - 1) / g, m = 2 * h + 1, x0 = Math.floorDiv((int) x(k), g) * g - h * g, z0 = Math.floorDiv((int) y(k), g) * g - h * g;
        short[] y = new short[m * m];
        byte[] use = new byte[m * m];
        for (int a = 0; a < m; a++)
            for (int b = 0; b < m; b++) {
                double fx = (x0 + (b + 0.5) * g) / s - j0 - 0.5, fz = (z0 + (a + 0.5) * g) / s - i0 - 0.5;
                int j = Math.max(0, Math.min(n - 2, (int) Math.floor(fx))), i = Math.max(0, Math.min(n - 2, (int) Math.floor(fz)));
                double u = Math.max(0, Math.min(1, fx - j)), v = Math.max(0, Math.min(1, fz - i));
                int o = i * n + j, p = (v < 0.5 ? i : i + 1) * n + (u < 0.5 ? j : j + 1);
                y[a * m + b] = (short) level((z[o] * (1 - u) + z[o + 1] * u) * (1 - v) + (z[o + n] * (1 - u) + z[o + n + 1] * u) * v);
                boolean round = Math.hypot(a - h, b - h) * g <= radius;
                use[a * m + b] = (byte) (in[p] ? 2 : round && wet[p] == 0 && slope[p] <= 0.6f ? 1 : 0);
            }
        return new Monasteries.Ground(x0, z0, g, m, m, y, use);
    }
}
