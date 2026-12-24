package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.Monasteries.Living;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Monastery;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Patch;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Place;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Water;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.WindField;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Where exactly a monastery of {@link Monasteries} stands: on the finished ground of one coarse cell (7.68 km), at 30 m
 * a pixel.
 *
 * <p>Every point is rated as each kind of {@link Place}: by how far the ground rises and falls in {@value #RAYS}
 * directions and by what lies round it. The rating is multiplied by the room for the walls (terraces are allowed, the
 * steeper the smaller the house), drinking water within reach, height above the stream, safety from rock falls and
 * avalanches, and distance to the settlements. The kind that differs from the neighbours' counts more.
 *
 * <p>Somebody has to get there: where a road leads towards it ({@link MonasteryRoads#leads}) it stands where one walks on
 * from that road; where the sea lies between, or nothing serves on this side of the water, it stands beside a low shore on
 * which boats land. Without either there is none. A road that is on the list is there, though, so where nothing has room
 * at the end of one there is something smaller ({@link #least}): nobody who lays its farther part need know what.
 *
 * <p>The pixels say how the land lies, not whether houses fit on it. So of the best rated the first is taken on which the
 * monastery finds room when it is planned on the finished ground, block by block ({@link Room}).
 */
final class MonasterySearch {
    private static final int CELL = 256, RAYS = 32;
    /** Pixels (1 km) a direction is followed. */
    private static final int FAR = 33;
    /** Blocks within which drinking water is fetched, and the most it may lie higher or lower. */
    private static final int FETCH = 250, LIFT = 40;
    /** Blocks between a monastery and the square a lighthouse is looked for in. */
    private static final int LIGHT = 60;
    private static final int BIGGEST = Monasteries.BUILDINGS.length - 1;
    private static final Place[] PLACES = Place.values();
    /** Kinds of place and trades in three groups each; which of them a monastery prefers follows from its number, so its neighbours prefer others. */
    private static final int[] PLACE_GROUP = {0, 1, 2, 1, 2, 1, 0, 0, 2}, LIVING_GROUP = {0, 1, 1, 2, 2, 0, 0, 2, 1};

    private final Monastery m;
    private final int s, ci, cj, i0, j0, n, f, far;
    private final double up;   // blocks for a metre
    private final float[] z, slope, fresh, open, mean;
    private final byte[] wet;   // 1 sea, 2 river, 3 lake
    private final double[] sin = new double[RAYS], cos = new double[RAYS];
    private final float[] rise = new float[RAYS], near = new float[RAYS], fall = new float[RAYS];
    private final float[] climate;
    private final int[] seen, from;
    private int mark;
    /** Whether the list has a road that leads towards it; and where from, without one the nearest settlement. */
    private boolean road;
    private SettlementIndex.Placed to;
    /** The ground one can walk about without crossing the sea or a lake, in pieces numbered from 1; and which of them lead out of the square, or to the settlement. */
    private int[] part;
    private boolean[] leads;

    private MonasterySearch(Monastery m) {
        this.m = m;
        s = SettlementIndex.scale();
        up = s / 30.0;
        int cb = SettlementIndex.coarseBlocks(), rim = Math.max(24, Monasteries.radius(m.size()) / s + 4);
        ci = Math.floorDiv(m.z(), cb);
        cj = Math.floorDiv(m.x(), cb);
        n = CELL + 2 * rim;
        i0 = ci * CELL - rim;
        j0 = cj * CELL - rim;
        // small scales: what is wider than the rim known round a cell needs the rivers beside as well
        SiteSearch.Land l = SiteSearch.land(i0, j0, n, rim == 24 ? new int[]{ci, cj, ci + 1, cj + 1} : new int[]{ci - 1, cj - 1, ci + 2, cj + 2});
        z = l.elev();
        wet = new byte[n * n];
        byte[] two = new byte[n * n], big = new byte[n * n], still = new byte[n * n];
        for (int k = 0; k < wet.length; k++) {
            wet[k] = (byte) (l.water() != null && l.water()[k] != 0 ? l.water()[k] == 1 ? 2 : 3 : z[k] <= 0f ? 1 : 0);
            still[k] = (byte) (wet[k] == 3 ? 0 : 1);
        }
        // standing water nowhere wider than 240 m is the slow end of a river, no lake
        float[] shore = SiteSearch.distance(still, n, 1);
        for (int k = 0; k < wet.length; k++) still[k] = (byte) (shore[k] >= 4 && shore[k] < 1e5f ? 1 : 0);
        float[] wide = SiteSearch.distance(still, n, 1);
        for (int k = 0; k < wet.length; k++) {
            if (wet[k] == 3 && wide[k] > 6) wet[k] = 2;
            two[k] = (byte) (wet[k] >= 2 ? 1 : 0);
            big[k] = (byte) (wet[k] == 1 || wet[k] == 3 ? 1 : 0);
        }
        slope = SiteSearch.slope(z, wet, n, 0);
        fresh = SiteSearch.distance(two, n, 1);
        open = SiteSearch.distance(big, n, 1);
        int walls = (int) Math.ceil(Monasteries.walls(m.size()) / s);
        f = Math.max(8, 3 * walls / 2);
        far = Math.max(FAR, 4 * f);
        mean = mean(f);
        for (int a = 0; a < RAYS; a++) {
            sin[a] = Math.sin(2 * Math.PI * a / RAYS);
            cos[a] = Math.cos(2 * Math.PI * a / RAYS);
        }
        climate = SiteClimate.at(m.x(), m.z(), cb);
        seen = new int[n * n];
        from = new int[n * n];
        floods = new byte[n * n];
    }

    /** The best place within reach of its place in the list, or null when there is none. */
    static Monasteries.Site best(Monastery m) {
        return new MonasterySearch(m).search();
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

    /** What lies in every direction from pixel k: how steeply the ground rises over all, and rises and falls near by. */
    private void look(int k) {
        int i = k / n, j = k % n;
        float e = Math.max(0f, z[k]);
        for (int a = 0; a < RAYS; a++) {
            float most = -1f, up = 0f, down = 0f;
            for (int r = 2; r <= far; r++) {
                int y = (int) Math.round(i + r * sin[a]), x = (int) Math.round(j + r * cos[a]);
                if (y < 0 || x < 0 || y >= n || x >= n) break;
                float g = (Math.max(0f, z[y * n + x]) - e) / (30f * r);
                if (r >= 6 && g * 30f * r > 25f || g < most) most = Math.max(most, g);   // (hills, not the banks of a gully)
                else most = Math.max(most, Math.min(g, 0.09f));
                if (r <= f) {
                    up = Math.max(up, g);
                    down = Math.min(down, g);
                }
            }
            rise[a] = most;
            near[a] = up;
            fall[a] = down;
        }
    }

    private static final double FULL = 1.0 / RAYS;

    /** How well pixel k serves as a place of every kind, after {@link #look}. */
    private void rate(int k, double[] out) {
        double shut = 0, wide = 0, drop = 0, sea = 0, wall = 0;
        int arcs = 0, high = 0, deep = 0;
        for (int a = 0; a < RAYS; a++) {
            boolean b = rise[a] > 0.1f;
            if (b) shut += FULL;
            if (!b && rise[(a + 1) % RAYS] > 0.1f) arcs++;
            if (rise[a] < 0.04f) wide += FULL;
            if (fall[a] < -0.12f) drop += FULL;
            if (near[a] > near[high]) high = a;
            if (fall[a] < fall[deep]) deep = a;
            int y = (int) Math.round(k / n + 1.5 * f * sin[a]), x = (int) Math.round(k % n + 1.5 * f * cos[a]);
            if (y >= 0 && x >= 0 && y < n && x < n && (wet[y * n + x] == 1 || wet[y * n + x] == 3)) sea += FULL;
        }
        for (int a = RAYS * 3 / 8; a <= RAYS * 5 / 8; a++) wall = Math.max(wall, near[(high + a) % RAYS]);
        double over = z[k] - mean[k], hi = climate == null ? 1 : climate[4], warm = climate == null ? 15 : climate[1] + climate[2];
        double level = 1 - smooth(slope[k], 0.08, 0.3), side = Math.cos(2 * Math.PI * (high - deep) / RAYS);
        Arrays.fill(out, 0);
        out[Place.VALLEY_HEAD.ordinal()] = smooth(shut, 0.5, 0.75) * (arcs <= 1 ? 1 : arcs == 2 ? 0.55 : 0.4) * smooth(-over, -2, 10) * (1 - smooth(fresh[k] * 30, 150, 450));
        out[Place.SPUR.ordinal()] = smooth(wide, 0.4, 0.7) * smooth(over, 4, 25) * (0.4 + 0.6 * smooth(drop, 0.3, 0.65));
        out[Place.LEDGE.ordinal()] = m.size() > 3 ? 0 : smooth(near[high], 0.45, 0.85) * smooth(-fall[deep], 0.35, 0.7) * smooth(-side, 0.2, 0.8) * level;
        out[Place.GORGE.ordinal()] = smooth(Math.min(near[high], wall), 0.3, 0.65) * (1 - smooth(hi, 0.35, 0.6)) * (0.3 + 0.7 * level);
        out[Place.CAPE.ordinal()] = smooth(sea, 0.5, 0.75) * smooth(z[k], 2, 8);
        out[Place.SLOPE.ordinal()] = 0.7 * smooth(slope[k], 0.06, 0.12) * (1 - smooth(slope[k], 0.28, 0.4)) * (0.6 + 0.4 * smooth(toSun(k, 3), -0.02, 0.12));
        double flat = 1 - smooth(slope[k], 0.05, 0.14);
        out[Place.CLEARING.ordinal()] = 0.55 * flat * smooth(hi, 0.5, 0.75) * smooth(warm, 10, 13);
        out[Place.LEVEL.ordinal()] = 0.45 * flat;
        if (island[k] > 0) {
            out[Place.ISLAND.ordinal()] = 1;
            out[Place.CAPE.ordinal()] = 0;
        }
    }

    /** How much the ground falls towards the noon sun, over g pixels each way (rise over run). */
    private double toSun(int k, int g) {
        int i = k / n, j = k % n;
        if (i < g || i >= n - g || j < g || j >= n - g) return 0;
        return (z[k - g * n] - z[k + g * n]) / (60.0 * g) * (Monasteries.sun(m.z()) > 0 ? 1 : -1);
    }

    /** Pixels of the island a pixel lies on, 0 on the mainland and where that is not known. */
    private int[] island;

    private void islands() {
        island = new int[n * n];
        int[] queue = new int[n * n];
        boolean[] done = new boolean[n * n];
        final int most = 4500;   // (4 km2)
        for (int k0 = 0; k0 < z.length; k0++) {
            if (done[k0] || wet[k0] == 1 || wet[k0] == 3) continue;
            int top = 0;
            boolean edge = false;
            queue[top++] = k0;
            done[k0] = true;
            for (int q = 0; q < top; q++) {
                int k = queue[q], i = k / n, j = k % n;
                if (i == 0 || j == 0 || i == n - 1 || j == n - 1) {
                    edge = true;
                    continue;
                }
                for (int a = -1; a <= 1; a++)
                    for (int b = -1; b <= 1; b++) {
                        int o = k + a * n + b;
                        if (!done[o] && wet[o] != 1 && wet[o] != 3) {
                            done[o] = true;
                            queue[top++] = o;
                        }
                    }
            }
            if (!edge && top <= most) for (int q = 0; q < top; q++) island[queue[q]] = top;
        }
    }

    /** The water nearest to pixel k, or -1. */
    private int water(int k) {
        if (fresh[k] > Math.max(40, FETCH / s + 2)) return -1;
        while (fresh[k] > 0f) {
            int best = k, i = k / n, j = k % n;
            for (int a = -1; a <= 1; a++)
                for (int b = -1; b <= 1; b++) if (i + a >= 0 && j + b >= 0 && i + a < n && j + b < n && fresh[k + a * n + b] < fresh[best]) best = k + a * n + b;
            if (best == k) return -1;
            k = best;
        }
        return k;
    }

    /** How wide the river is at a pixel of it: 0 for one of a single pixel, 1 from about 150 m. */
    private double wide(int w) {
        int i = w / n, j = w % n, count = 0;
        for (int a = -3; a <= 3; a++)
            for (int b = -3; b <= 3; b++) if (i + a >= 0 && j + b >= 0 && i + a < n && j + b < n && wet[w + a * n + b] == 2) count++;
        return smooth(count, 9, 28);
    }

    private Water kindOf(int k, int w) {
        if (w >= 0 && fresh[k] * s <= FETCH && Math.abs(z[k] - z[w]) * up <= LIFT) return wet[w] == 3 ? Water.LAKE : Water.STREAM;
        float most = 0f;
        for (float a : near) most = Math.max(most, a);
        return climate == null || climate[4] > 0.45f && most > 0.06f || most > 0.4f && climate[4] > 0.08f ? Water.SPRING : Water.NONE;
    }

    /** How dry pixel k stays when the river (its nearest water is w) or the sea is high, 0..1. The wider the river, the higher and the farther its floods. */
    private double dry(int k, int w) {
        double q = 1;
        if (w >= 0) {
            double high = 1.5 + 3.5 * wide(w), near = 1 - smooth(fresh[k], 5 + 20 * wide(w), 9 + 32 * wide(w));
            q -= near * (1 - smooth(z[k] - z[w], 0.5 * high, 1.3 * high));
        }
        return q * (1 - (1 - smooth(open[k], 6, 20)) * (1 - smooth(z[k], 1.5, 5)));
    }

    private final byte[] floods;   // 1 dry, 2 not, 0 not looked at yet

    private boolean floods(int k) {
        if (floods[k] == 0) floods[k] = (byte) (dry(k, water(k)) < 0.4 ? 2 : 1);
        return floods[k] == 2;
    }

    /** Safety from floods, rock falls and avalanches, 0..1. */
    private double safe(int k, int w, boolean ledge) {
        double q = 0.05 + 0.95 * dry(k, w);
        int hit = 0, i = k / n, j = k % n;
        for (int a = 0; a < RAYS; a += 2)
            for (int r = 2; r <= 14; r++) {
                int y = (int) Math.round(i + r * sin[a]), x = (int) Math.round(j + r * cos[a]);
                if (y < 0 || x < 0 || y >= n || x >= n) break;
                if (slope[y * n + x] > 0.6f && z[y * n + x] - z[k] > 0.45f * 30 * r) {   // (a slope of 31 degrees that a stone runs out from at 24)
                    hit++;
                    break;
                }
            }
        return q * (1 - (ledge ? 0.35 : 0.9) * Math.min(1, hit / 4.0));
    }

    // ------------------------------------------------------------------ the search

    /** @param most the largest size it has water for */
    private record Spot(int k, Place place, double q, int most) {
    }

    /** Whether there is room at a place, on the ground as it will be found by whoever builds there; replaceable for tools. */
    interface Room {
        /** The same place with the gate of what is built there, or null when nothing has room. */
        Monasteries.Site in(Monasteries.Site s);
    }

    static final Room BUILT = MonasteryStand::fits;
    static volatile Room room = BUILT;
    /** Places tried on the finished ground before one is given up. */
    private static final int TRIES = 12;

    private Monasteries.Site search() {
        final int may = Monasteries.reach(), cb = SettlementIndex.coarseBlocks(), step = Math.max(2, 16 / s), edge = (n - CELL) / 2;
        final int rim = Monasteries.radius(m.size());
        boolean before = SettlementIndex.missed();
        int misses = RoadNetwork.misses();
        List<SettlementIndex.Placed> all = SettlementIndex.in(m.x() - 3 * cb, m.z() - 3 * cb, m.x() + 3 * cb, m.z() + 3 * cb);
        List<CoastLights.Light> lights = CoastLights.in(m.x() - 2 * cb, m.z() - 2 * cb, m.x() + 2 * cb, m.z() + 2 * cb);
        road = MonasteryRoads.leads(m);
        to = road ? MonasteryRoads.to(m) : m.near();
        if (RoadNetwork.misses() != misses) throw new SiteSearch.NoGround(null);
        if (before) SettlementIndex.miss();
        islands();
        parts();
        List<Spot> spots = new ArrayList<>();
        double[] q = new double[PLACES.length];
        for (int i = edge; i < n - edge; i += step)
            for (int j = edge; j < n - edge; j += step) {
                int k = i * n + j;
                double x = x(k), y = y(k), away = Math.max(Math.abs(x - m.x()), Math.abs(y - m.z()));
                if (wet[k] != 0 || away > may || slope[k] > Monasteries.STEEPEST[0]) continue;
                double clear = Double.MAX_VALUE;
                for (SettlementIndex.Placed p : all) clear = Math.min(clear, SettlementIndex.toFields(p, (int) x, (int) y));
                if (clear < Monasteries.GAP + rim) continue;
                boolean lit = false;
                for (CoastLights.Light l : lights) lit |= l.kind() != CoastLights.Kind.HARBOUR && Math.max(Math.abs(l.x() - x), Math.abs(l.z() - y)) < CoastLights.reach() + rim + LIGHT;
                if (lit) continue;
                look(k);
                rate(k, q);
                int w = water(k);
                Water kind = kindOf(k, w);
                double drink = switch (kind) {
                    case STREAM, LAKE -> 1 - 0.4 * smooth(fresh[k] * s, 60, FETCH);
                    case SPRING -> 0.8;
                    case NONE -> climate != null && climate[4] > 0.25f ? 0.35 : 0.1;
                };
                int carry = kind != Water.NONE ? BIGGEST : climate != null && climate[4] > 0.25f ? 2 : 1;   // (what the rain from the roofs is enough for)
                double rest = drink * (1 - 0.15 * away / may) * (0.96 + 0.04 * SettlementIndex.unit(SettlementIndex.mix(m.seed(), i0 + i, j0 + j)));
                double most = 0;
                Place best = null;
                double safe = -1;
                for (Place p : PLACES) {
                    double v = q[p.ordinal()];
                    if (v < 0.15) continue;
                    v *= (PLACE_GROUP[p.ordinal()] == m.shape() / 3 ? 1.6 : 1) * (0.9 + 0.2 * SettlementIndex.unit(SettlementIndex.mix(m.seed(), p.ordinal(), 21)));
                    if (p == Place.LEDGE || p == Place.GORGE) v *= safe(k, w, true);
                    else v *= safe < 0 ? safe = safe(k, w, false) : safe;
                    if (v > most) {
                        most = v;
                        best = p;
                    }
                }
                if (best != null && most * rest > 0.05) spots.add(new Spot(k, best, most * rest * share(carry), carry));
            }
        float bears = 0;
        if (climate != null) {
            float[] can = bears(climate);
            for (Living l : Living.values()) if (l != Living.FISH) bears = Math.max(bears, can[l.ordinal()]);
        }
        final int feeds = climate == null || bears > 0.2f ? BIGGEST : 1;   // (where next to nothing grows a few live from gifts)
        spots.sort((a, b) -> a.q != b.q ? Double.compare(b.q, a.q) : Integer.compare(a.k, b.k));
        if (!road) return choose(spots, feeds, true, all);
        Monasteries.Site s = choose(spots, feeds, false, all);
        return s != null ? s : least(all, rim);
    }

    /**
     * What there is at the end of a road where nothing of that had room, for the road is there: a hermit's house on the
     * nearest ground that takes one; else, where the road was to lead or as near to that as one gets with dry feet, a place
     * to rest by the way ({@link Monasteries.Site#rest}).
     */
    private Monasteries.Site least(List<SettlementIndex.Placed> all, int rim) {
        int edge = (n - CELL) / 2, may = Monasteries.reach(), last = -1;
        List<Spot> spots = new ArrayList<>();
        double most = -Double.MAX_VALUE;
        for (int i = edge; i < n - edge; i++)
            for (int j = edge; j < n - edge; j++) {
                int k = i * n + j;
                double x = x(k), y = y(k), away = Math.max(Math.abs(x - m.x()), Math.abs(y - m.z()));
                if (wet[k] != 0 || away > may) continue;
                double q = -Math.hypot(x - m.x(), y - m.z()) - 1500 * slope[k] - (leads[part[k]] ? 0 : 1e5) - (floods(k) ? 400 : 0);
                if (q > most) {
                    most = q;
                    last = k;
                }
                if (!leads[part[k]] || slope[k] > Monasteries.STEEPEST[0] || floods(k)) continue;
                double clear = Double.MAX_VALUE;
                for (SettlementIndex.Placed p : all) clear = Math.min(clear, SettlementIndex.toFields(p, (int) x, (int) y));
                if (clear >= rim) spots.add(new Spot(k, Place.LEVEL, q, 0));
            }
        spots.sort((a, b) -> a.q != b.q ? Double.compare(b.q, a.q) : Integer.compare(a.k, b.k));
        List<Integer> had = new ArrayList<>();
        for (Spot p : spots) {
            if (had.size() == TRIES) break;
            boolean close = false;
            for (int o : had) close |= Math.hypot(o / n - p.k / n, o % n - p.k % n) * s < 48;
            int[] walls = close ? null : walls(p.k, p.place);
            if (walls == null || walls.length < need(0)) continue;
            Monasteries.Site t = room.in(site(p.place, 0, Arrays.copyOf(walls, need(0)), all, false));
            if (t != null) return t;
            had.add(p.k);
        }
        if (last < 0) last = Math.max(0, Math.min(n - 1, m.z() / s - i0)) * n + Math.max(0, Math.min(n - 1, m.x() / s - j0));   // (water all round: there the road has a landing stage)
        Monasteries.Site t = site(Place.LEVEL, 0, new int[]{last}, all, false);
        return t.resting((float) Math.atan2(to.s().z() - t.z(), to.x() - t.x()));
    }

    /** A spot with the ground that is reached from it, and what that is worth. */
    private record Seat(Spot at, int[] ground, int size, double q, int order) {
    }

    /**
     * The best of the spots with room for it: of those the road leads to, or, {@code boat}, of those beside a landing. The
     * spots come with the best rated first; what one is worth with the ground round it is never more than its rating.
     */
    private Monasteries.Site choose(List<Spot> spots, int feeds, boolean boat, List<SettlementIndex.Placed> all) {
        PriorityQueue<Seat> seats = new PriorityQueue<>((a, b) -> a.q != b.q ? Double.compare(b.q, a.q) : Integer.compare(a.order, b.order));
        List<Seat> had = new ArrayList<>();
        int next = 0, looked = 0, tried = 0;
        while (tried < TRIES) {
            while (next < spots.size() && looked <= 400 && (seats.isEmpty() || spots.get(next).q > seats.peek().q)) {
                Spot p = spots.get(next++);
                if (boat ? open[p.k] * s > pier(m.size()) + Monasteries.walls(m.size()) : !leads[part[p.k]]) continue;
                looked++;
                Seat t = seat(p, feeds, next);
                if (t != null) seats.add(t);
            }
            Seat t = seats.poll();
            if (t == null) return null;
            if (boat && landing(middle(t.ground), pier(t.size)) < 0) continue;
            boolean same = false;   // (hardly any other ground than one that was too small)
            for (Seat o : had) same |= o.size <= t.size && Math.hypot(o.at.k / n - t.at.k / n, o.at.k % n - t.at.k % n) * s < Math.max(12, 0.6 * Monasteries.walls(t.size));
            if (same) continue;
            Monasteries.Site site = room.in(site(t.at.place, t.size, t.ground, all, boat));
            if (site != null) return site;
            had.add(t);
            tried++;
        }
        return null;
    }

    /** What stands on a spot: the largest size its ground carries; null where that is none. */
    private Seat seat(Spot p, int feeds, int order) {
        int[] walls = walls(p.k, p.place);
        int carries = -1;
        while (carries < Math.min(m.size(), Math.min(p.most, feeds)) && walls.length >= need(carries + 1)) carries++;
        if (carries < 0) return null;
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (int c = 0; c < need(carries); c++) {
            lo = Math.min(lo, z[walls[c]]);
            hi = Math.max(hi, z[walls[c]]);
        }
        return new Seat(p, Arrays.copyOf(walls, need(carries)), carries, p.q / share(p.most) * share(carries) * (1 - 0.6 * smooth((hi - lo) * up, 14, 45)), order);
    }

    /** Blocks each way from the middle of one of a size within which the landing has to lie, so that the way down belongs to it. */
    private static int pier(int size) {
        return Monasteries.radius(size) + LoneStand.ROUND - 24;
    }

    /** Whether one can walk from a pixel to the next, d pixels away, as {@link #ways} has it. */
    private boolean walks(int a, int b, double d) {
        return wet[a] == 2 || wet[b] == 2 || Math.abs(z[a] - z[b]) / (30 * d) <= 0.8;
    }

    private void parts() {
        part = new int[n * n];
        leads = new boolean[n * n + 1];
        double tj = to.x() / (double) s - j0, ti = to.s().z() / (double) s - i0;
        int[] queue = new int[n * n];
        int count = 0;
        for (int k0 = 0; k0 < part.length; k0++) {
            if (part[k0] != 0 || wet[k0] == 1 || wet[k0] == 3) continue;
            int top = 0;
            part[k0] = ++count;
            queue[top++] = k0;
            for (int q = 0; q < top; q++) {
                int k = queue[q], i = k / n, j = k % n;
                leads[count] |= i == 0 || j == 0 || i == n - 1 || j == n - 1 || Math.hypot(i - ti, j - tj) <= 12;
                for (int a = -1; a <= 1; a++)
                    for (int b = -1; b <= 1; b++) {
                        int o = k + a * n + b;
                        if (i + a < 0 || j + b < 0 || i + a >= n || j + b >= n || part[o] != 0 || wet[o] == 1 || wet[o] == 3 || !walks(k, o, a != 0 && b != 0 ? 1.414 : 1)) continue;
                        part[o] = count;
                        queue[top++] = o;
                    }
            }
        }
    }

    /** The pixel of some ground nearest to its middle. */
    private int middle(int[] room) {
        double mi = 0, mj = 0, least = 1e18;
        for (int k : room) {
            mi += k / n;
            mj += k % n;
        }
        mi /= room.length;
        mj /= room.length;
        int k = room[0];
        for (int o : room) {
            double d = Math.hypot(o / n - mi, o % n - mj);
            if (d >= least) continue;
            least = d;
            k = o;
        }
        return k;
    }

    /** What a place is worth that carries no more than a size. */
    private double share(int size) {
        return Math.pow(Math.min(1, (size + 1.0) / (m.size() + 1)), 0.6);
    }

    /** Pixels within the walls of a size. */
    private int need(int size) {
        return Math.max(1, (int) Math.round(Monasteries.AREA[size] / (double) (s * s)));
    }

    private boolean stands(int k, float steep) {
        return wet[k] == 0 && slope[k] <= steep;
    }

    private record Step(int k, double cost) {
    }

    /**
     * The ground within the walls round pixel k, the nearest first: what is reached over ground gentle enough, along the
     * slope rather than up and down it. At most as much as the size asks for.
     */
    private int[] walls(int k0, Place place) {
        final int need = need(m.size());
        int[] out = new int[need];
        int top = 0;
        final double wide = 1.9 * Math.sqrt(need / Math.PI) + 2;
        final float more = place == Place.LEDGE || place == Place.SPUR || place == Place.GORGE ? 0.08f : 0f;
        PriorityQueue<Step> queue = new PriorityQueue<>((a, b) -> a.cost != b.cost ? Double.compare(a.cost, b.cost) : Integer.compare(a.k, b.k));
        mark++;
        queue.add(new Step(k0, 0));
        seen[k0] = mark;
        while (!queue.isEmpty() && top < need) {
            Step p = queue.poll();
            // (the more ground a house takes, the gentler it has to be)
            int size = 0;
            while (size < m.size() && top >= need(size)) size++;
            if (!stands(p.k, Monasteries.STEEPEST[size] + more) || floods(p.k)) continue;
            out[top++] = p.k;
            int i = p.k / n, j = p.k % n;
            for (int a = -1; a <= 1; a++)
                for (int b = -1; b <= 1; b++) {
                    int o = p.k + a * n + b;
                    if (a != 0 && b != 0 || i + a < 1 || j + b < 1 || i + a >= n - 1 || j + b >= n - 1 || seen[o] == mark || wet[o] != 0) continue;
                    double d = Math.hypot(i + a - k0 / n, j + b - k0 % n);
                    if (d > wide) continue;
                    seen[o] = mark;
                    queue.add(new Step(o, d * s + 3 * Math.abs(z[o] - z[k0]) * up));
                }
        }
        return Arrays.copyOf(out, top);
    }

    // ------------------------------------------------------------------ what is told about it

    private int level(double metres) {
        return HeightConverter.convertToMinecraftHeight((short) Math.max(-9000, Math.min(9000, Math.round(metres))), s);
    }

    private Monasteries.Site site(Place place, int size, int[] room, List<SettlementIndex.Placed> all, boolean boat) {
        // the middle of the walls, on their ground
        final int k = middle(room);
        double gi = 0, gj = 0, height = 0;
        boolean[] in = new boolean[n * n];
        for (int o : room) {
            in[o] = true;
            height += z[o] / room.length;
            gi += (z[Math.min(n - 1, o / n + 1) * n + o % n] - z[Math.max(0, o / n - 1) * n + o % n]) / 60 / room.length;
            gj += (z[o / n * n + Math.min(n - 1, o % n + 1)] - z[o / n * n + Math.max(0, o % n - 1)]) / 60 / room.length;
        }
        look(k);
        int high = 0, deep = 0;
        double ox = 0, oy = 0;
        for (int a = 0; a < RAYS; a++) {
            if (near[a] > near[high]) high = a;
            if (fall[a] < fall[deep]) deep = a;
            double w = Math.max(0, 0.25 - Math.max(0, rise[a])) + 0.3 * Math.max(0, -fall[a]);
            ox += w * cos[a];
            oy += w * sin[a];
        }
        float down = (float) Math.atan2(-gi, -gj), steep = (float) Math.hypot(gi, gj);
        float facing = Math.hypot(ox, oy) < 0.3 ? (steep > 0.03f ? down : Monasteries.sun(m.z())) : (float) Math.atan2(oy, ox);
        int wallHigh = 0, dropDeep = 0;
        for (int r = 1; r <= f; r++) {
            wallHigh = Math.max(wallHigh, (int) Math.round((at(k, high, r) - z[k]) * up));
            dropDeep = Math.max(dropDeep, (int) Math.round((z[k] - at(k, deep, r)) * up));
        }
        if (near[high] < 0.45f) wallHigh = 0;
        if (fall[deep] > -0.35f) dropDeep = 0;

        int w = water(k);
        Water water = kindOf(k, w);
        if (water == Water.SPRING) w = spring(k, in, room.length);
        else if (water == Water.NONE) w = k;

        float[] cost = ways(room);
        int radius = Monasteries.radius(size), land = landing(k, boat ? pier(size) : FETCH);
        Monasteries.Road road = road(k, in, cost, land, boat);
        float[] c = climate == null ? new float[]{0, 10, 9, 700, 1} : SiteClimate.atHeight(climate, (float) height);
        double away = 1e18;
        for (SettlementIndex.Placed p : all) away = Math.min(away, Math.hypot(p.x() - x(k), p.s().z() - y(k)));
        if (away > 1e17) away = Math.hypot(m.near().x() - x(k), m.near().s().z() - y(k));
        int X = (int) Math.floor(x(k)), Z = (int) Math.floor(y(k)), e = land < 0 ? k : land;
        return new Monasteries.Site(m, place, X, Z, level(z[k]), size, radius, ground(k, radius, in, cost, size), facing, down, steep, Monasteries.sun(m.z()),
                (float) Math.IEEEremainder(WindField.dirAt(SettlementIndex.worldSeed(), X, Z) + Math.PI, 2 * Math.PI), water, (int) Math.floor(x(w)), (int) Math.floor(y(w)), level(z[w]),
                (float) Math.atan2(sin[high], cos[high]), wallHigh, (float) Math.atan2(sin[deep], cos[deep]), dropDeep, land >= 0, (int) Math.floor(x(e)), (int) Math.floor(y(e)),
                road, living(k, radius, in, cost, size, c, height), c[1], c[4], (int) Math.round(away));
    }

    private float at(int k, int a, int r) {
        int y = (int) Math.round(k / n + r * sin[a]), x = (int) Math.round(k % n + r * cos[a]);
        return y < 0 || x < 0 || y >= n || x >= n ? z[k] : Math.max(0f, z[y * n + x]);
    }

    /** A hollow a little above the walls, where water comes out of the slope. */
    private int spring(int k, boolean[] in, int area) {
        int r = (int) (Math.sqrt(area) + 10), best = k;
        double most = -1e9;
        float[] flat = mean;
        for (int a = -r; a <= r; a++)
            for (int b = -r; b <= r; b++) {
                int i = k / n + a, j = k % n + b, o = i * n + j;
                double d = Math.hypot(a, b);
                if (i < 1 || j < 1 || i >= n - 1 || j >= n - 1 || d > r || in[o] || wet[o] != 0) continue;
                double h = (z[o] - z[k]) * up;
                if (h < 0.5 || h > 30) continue;
                double q = (z[o - 1] + z[o + 1] + z[o - n] + z[o + n]) / 4 - z[o] + 0.05 * (flat[o] - z[o]) - 0.15 * d - 0.05 * h;
                if (q > most) {
                    most = q;
                    best = o;
                }
            }
        return best;
    }

    /** What the way to every pixel costs on foot, from the walls: pixels, more on steep ground and over a river; endless where nobody walks. */
    private float[] ways(int[] room) {
        float[] cost = new float[n * n];
        Arrays.fill(cost, Float.MAX_VALUE);
        PriorityQueue<Step> queue = new PriorityQueue<>((a, b) -> a.cost != b.cost ? Double.compare(a.cost, b.cost) : Integer.compare(a.k, b.k));
        for (int k : room) {
            cost[k] = 0;
            from[k] = k;
            queue.add(new Step(k, 0));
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
                    if (g > 0.8) continue;
                    float t = (float) (p.cost + d * (1 + g * g / 0.0144) + (wet[o] == 2 ? 6 : 0));   // (a bridge or a ford)
                    if (t < cost[o]) {
                        cost[o] = t;
                        from[o] = p.k;
                        queue.add(new Step(o, t));
                    }
                }
        }
        return cost;
    }

    /** A low shore in the lee where boats land and one walks up from, within so many blocks each way; -1: none. */
    private int landing(int k, int reach) {
        int r = reach / s, best = -1;
        double most = 0.15;
        for (int a = -r; a <= r; a++)
            for (int b = -r; b <= r; b++) {
                int i = k / n + a, j = k % n + b, o = i * n + j;
                double d = Math.hypot(a, b) / r;
                if (i < 1 || j < 1 || i >= n - 1 || j >= n - 1 || d > 1.42 || part[o] != part[k] || wet[o] != 0 || open[o] > 1.5f || bank(o) * up > 6) continue;
                int lee = 0;
                for (int c = 0; c < RAYS; c += 2)
                    for (int t = 2; t <= 20; t++) {
                        int y = (int) Math.round(i + t * sin[c]), x = (int) Math.round(j + t * cos[c]);
                        if (y < 0 || x < 0 || y >= n || x >= n) break;
                        if (wet[y * n + x] == 0) {
                            lee++;
                            break;
                        }
                    }
                double q = (0.25 + 0.75 * lee / (RAYS / 2.0)) * (1 - 0.35 * d) * (1 - 0.6 * smooth(slope[o], 0.1, 0.5));
                if (q > most) {
                    most = q;
                    best = o;
                }
            }
        return best;
    }

    /** Metres from a shore pixel down to the lowest water of a sea or lake beside it. */
    private float bank(int k) {
        float low = z[k];
        for (int a = -1; a <= 1; a++)
            for (int b = -1; b <= 1; b++) {
                int o = k + a * n + b;
                if (wet[o] == 1 || wet[o] == 3) low = Math.min(low, wet[o] == 1 ? 0 : z[o]);
            }
        return z[k] - low;
    }

    private Monasteries.Road road(int k, boolean[] in, float[] cost, int land, boolean boat) {
        double tj = to.x() / (double) s - j0, ti = to.s().z() / (double) s - i0, least = Double.MAX_VALUE;
        int goal = -1;
        for (int o = 0; o < cost.length && !boat; o++) {
            int i = o / n, j = o % n;
            if (cost[o] == Float.MAX_VALUE || in[o]) continue;
            double d = Math.hypot(i - ti, j - tj);
            if (i > 0 && j > 0 && i < n - 1 && j < n - 1 && d > 12) continue;
            if (cost[o] + 1.3 * d < least) {
                least = cost[o] + 1.3 * d;
                goal = o;
            }
        }
        int foot = goal >= 0 ? goal : land;   // (without a road the way comes up from the landing)
        if (foot < 0) return new Monasteries.Road((int) Math.floor(x(k)), (int) Math.floor(y(k)), level(z[k]), Monasteries.sun(m.z()), false);
        List<Integer> way = new ArrayList<>();
        int o = foot;
        while (!in[o]) {
            way.add(o);
            o = from[o];
        }
        int look = way.isEmpty() ? k : way.get(Math.max(0, way.size() - Math.max(2, 40 / s)));
        return new Monasteries.Road((int) Math.floor(x(o)), (int) Math.floor(y(o)), level(z[o]), (float) Math.atan2(look / n - o / n, look % n - o % n), goal >= 0);
    }

    private Monasteries.Ground ground(int k, int radius, boolean[] in, float[] cost, int size) {
        int p = Math.max(1, 8 / s), g = p * s, h = (radius + g - 1) / g, m = 2 * h + 1, ai = k / n - h * p - p / 2, aj = k % n - h * p - p / 2;
        short[] y = new short[m * m];
        byte[] use = new byte[m * m];
        float steep = Math.max(0.4f, Monasteries.STEEPEST[size]);
        for (int a = 0; a < m; a++)
            for (int b = 0; b < m; b++) {
                double t = 0;
                int wide = 0, walls = 0, all = 0;
                for (int c = 0; c < p; c++)
                    for (int d = 0; d < p; d++) {
                        int i = Math.max(0, Math.min(n - 1, ai + a * p + c)), j = Math.max(0, Math.min(n - 1, aj + b * p + d)), o = i * n + j;
                        t += z[o];
                        all++;
                        if (in[o]) walls++;
                        if (cost[o] < 2.5 * radius / s + 4 && stands(o, steep)) wide++;
                    }
                y[a * m + b] = (short) level(t / all);
                boolean round = Math.hypot(a - h, b - h) * g <= radius;
                use[a * m + b] = (byte) (2 * walls >= all ? 2 : round && 2 * wide >= all ? 1 : 0);
            }
        return new Monasteries.Ground((j0 + aj) * s, (i0 + ai) * s, g, m, m, y, use);
    }

    // ------------------------------------------------------------------ what it lives from

    /**
     * How well each of the things grows in a climate {elevation, mean degC, amplitude K, rain mm, rain over evaporation}:
     * assumed limits. Vines want a warm summer and no hard winter, olives a mild winter and a dry summer, dates heat and
     * drought with water at their feet.
     */
    static float[] bears(float[] c) {
        double t = c[1], warm = t + c[2], cold = t - c[2], hi = c[4];
        SiteClimate.Growth g = SiteClimate.growth(c, c[0]);
        float[] w = new float[Living.values().length];
        w[Living.VINES.ordinal()] = smooth(warm, 16.5, 19) * smooth(cold, -9, -2) * (1 - smooth(t, 18, 22)) * smooth(hi, 0.2, 0.4) * (1 - 0.7f * smooth(hi, 1.2, 2));
        w[Living.GRAIN.ordinal()] = 0.75f * g.grain();
        w[Living.OLIVES.ordinal()] = smooth(cold, 1, 5) * smooth(t, 12.5, 15) * (1 - smooth(t, 21, 25)) * smooth(hi, 0.12, 0.3) * (1 - smooth(hi, 0.8, 1.3));
        w[Living.PASTURE.ordinal()] = 0.7f * Math.max(g.hay(), 0.7f * smooth(hi, 0.1, 0.3) * smooth(warm, 8, 14));
        w[Living.WOOD.ordinal()] = 0.6f * smooth(hi, 0.45, 0.8) * smooth(warm, 9.5, 12.5);
        w[Living.FISH.ordinal()] = 0.7f;
        w[Living.DATES.ordinal()] = smooth(t, 18, 21) * smooth(cold, 6, 10) * (1 - smooth(hi, 0.15, 0.4));
        w[Living.ORCHARD.ordinal()] = 0.65f * smooth(warm, 14, 17) * smooth(cold, -14, -6) * (1 - smooth(t, 17, 21)) * smooth(hi, 0.35, 0.6);
        w[Living.BEES.ordinal()] = 0.45f * smooth(warm, 13, 16) * smooth(hi, 0.18, 0.4) * (1 - smooth(hi, 1.5, 2.5));
        return w;
    }

    /** How well pixel o serves for a thing, 0..1. */
    private double serves(Living l, int o, float[] cost) {
        boolean reach = cost[o] < Float.MAX_VALUE;
        double soft = slope[o];
        if (l == Living.FISH) {   // a pond beside a stream, or the shore
            if (wet[o] != 0 || !reach) return 0;
            if (open[o] * s < 24) return 1 - smooth(soft, 0.15, 0.5);
            int w = fresh[o] < 5 ? water(o) : -1;
            return w < 0 ? 0 : 0.85 * (1 - smooth(soft, 0.04, 0.12)) * (1 - smooth(Math.abs(z[o] - z[w]) * up, 1.5, 5));
        }
        if (wet[o] != 0 || !reach) return 0;
        return switch (l) {
            case VINES -> (0.25 + 0.75 * smooth(toSun(o, 1), 0, 0.12)) * (1 - smooth(soft, 0.35, 0.5));
            case GRAIN -> 1 - smooth(soft, 0.06, 0.16);
            case OLIVES -> 1 - smooth(soft, 0.25, 0.45);
            case PASTURE -> 1 - smooth(soft, 0.35, 0.6);
            case WOOD -> 0.7 + 0.3 * smooth(soft, 0.1, 0.35);
            case DATES -> (1 - smooth(soft, 0.06, 0.2)) * (1 - 0.8 * smooth(fresh[o] * s, 60, 200));
            case ORCHARD -> 1 - smooth(soft, 0.12, 0.3);
            default -> 0.5 + 0.5 * smooth(toSun(o, 1), -0.05, 0.1);
        };
    }

    private List<Patch> living(int k, int radius, boolean[] in, float[] cost, int size, float[] c, double height) {
        float[] can = bears(c);
        int patch = new int[]{8, 10, 13, 17, 23, 30}[size], r = Math.max(1, patch / s), wide = (radius - patch) / s;
        List<Patch> all = new ArrayList<>();
        int[] taken = new int[0];
        Living[] order = Living.values().clone();
        double[] first = new double[order.length];
        for (Living l : order) first[l.ordinal()] = can[l.ordinal()] * (LIVING_GROUP[l.ordinal()] == m.trade() % 3 ? 1.5 : 1) * (0.85 + 0.3 * SettlementIndex.unit(SettlementIndex.mix(m.seed(), l.ordinal(), 31)));
        Arrays.sort(order, (a, b) -> first[a.ordinal()] != first[b.ordinal()] ? Double.compare(first[b.ordinal()], first[a.ordinal()]) : a.compareTo(b));
        for (Living l : order) {   // the best patch for each, clear of the walls and of the patches before it
            if (first[l.ordinal()] < 0.12) break;
            int best = -1;
            double most = 0.2;
            for (int a = -wide; a <= wide; a++)
                for (int b = -wide; b <= wide; b++) {
                    int i = k / n + a, j = k % n + b;
                    double d = Math.hypot(a, b);
                    if (d > wide || i - r < 1 || j - r < 1 || i + r >= n - 1 || j + r >= n - 1) continue;
                    boolean clear = true;
                    for (int t : taken) clear &= Math.hypot(t / n - i, t % n - j) >= 2 * r;
                    if (!clear) continue;
                    double sum = 0;
                    int count = 0, step = Math.max(1, r / 3);
                    for (int e = -r; e <= r && clear; e += step)
                        for (int g = -r; g <= r; g += step) {
                            if (e * e + g * g > r * r) continue;
                            int o = (i + e) * n + j + g;
                            if (in[o]) {
                                clear = false;
                                break;
                            }
                            sum += serves(l, o, cost);
                            count++;
                        }
                    if (!clear) continue;
                    double q = sum / count * (1 - 0.3 * d / Math.max(1, wide));
                    if (q > most) {
                        most = q;
                        best = i * n + j;
                    }
                }
            if (best < 0) continue;
            taken = Arrays.copyOf(taken, taken.length + 1);
            taken[taken.length - 1] = best;
            all.add(new Patch(l, (int) Math.floor(x(best)), (int) Math.floor(y(best)), patch, (float) Math.min(1, first[l.ordinal()] * most)));
        }
        all.sort((a, b) -> Float.compare(b.worth(), a.worth()));
        return List.copyOf(all.subList(0, Math.min(3, all.size())));
    }
}
