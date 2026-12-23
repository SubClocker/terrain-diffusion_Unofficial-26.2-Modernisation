package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * The land a village works: as much as its people need, taken field by field where the yield is worth the way there.
 *
 * <p>From the middle of the place a front of walking cost spreads along roads and over the country ({@link Country}).
 * Every field ({@link FieldNet}) has a rent for each use: what the ground yields there, by its slope, wetness and
 * climate, less the way, as in J. H. von Thuenen's isolated state (1826); how use falls off with the way follows
 * M. Chisholm ("Rural settlement and land use", 1962), and that the reach of a village is a walking time over real ground
 * and not a circle follows C. Vita-Finzi and E. S. Higgs ("Prehistoric economy in the Mount Carmel area of Palestine:
 * site catchment analysis", 1970). A field gets the use with the best rent; the best fields are taken until the need is
 * met, and none whose rent is nothing. So the farmland draws out along valleys and roads, stops at rivers, steep sides
 * and woods, and has outliers, instead of a ring. Most of it is grass.
 *
 * <p>The land asks nothing of the houses and nothing of the finished ground. It is the same for every size of the place
 * up to the one it was founded for; one that outgrows that adds fields and never changes one.
 */
final class Land {
    enum Use { ARABLE, PASTURE, MEADOW, ORCHARD, FALLOW, WOOD }

    /** What a field looks like: corn ripe, green and just up, roots, ploughed, stubble, rape, flax, sunflowers, gourds; hay, mown, grazed short, rough grazing; the rest. */
    enum Grows { RIPE, GREEN, YOUNG, ROOTS, PLOUGH, STUBBLE, RAPE, FLAX, SUNFLOWER, GOURDS, HAY, MOWN, TURF, ROUGH, FALLOW, TREES }

    /**
     * How the land is parted: hedges with trees in them; dry-stone walls; bundles of strips with one hedge or wall round
     * the bundle; rail fences in cleared forest; small plots between ditches; open country with a fold or two.
     */
    enum Kind { HEDGED, WALLED, STRIPS, FENCED, WATERED, OPEN }

    static final Land NONE = new Land();
    /** Blocks of land to a farming household. */
    static final double HOLDING = 10000;
    private static final int S = FieldNet.S;

    /** Roads from outside inwards. */
    final List<FieldNet.Road> roads = new ArrayList<>();
    /** The way from the houses at which nothing is worth it any more. */
    final double most;
    Kind kind = Kind.OPEN;
    /** Borders with the villages next to it, and the stones that mark them where a road crosses: x, z, heading of the road. */
    List<Border.Side> borders = List.of();
    final List<double[]> stones = new ArrayList<>();
    FieldNet net;
    private boolean[] shut = new boolean[0];
    /** Uses by cells of 4 blocks: 1 + the use, 0 for none. */
    private int x0, z0, w, h;
    private byte[] use = new byte[0];
    /** Blocks of land worked, wanted; for each use its share (for tools). */
    double worked, wanted;
    final double[] share = new double[Use.values().length];

    private Land() {
        most = 1;
    }

    Land(double most) {
        this.most = most;
    }

    /** The way beyond the houses that a place of n buildings can afford. */
    static double most(int n) {
        return 115 + 32 * Math.sqrt(n);
    }

    /**
     * No column further than this from a settlement's listed middle belongs to it, known before it is planned: the way
     * its outer houses and its fields can be from the middle, for the most buildings the ground may add to the listed number.
     */
    static double bound(SettlementIndex.Settlement s) {
        return bound(listed(s.buildings()));
    }

    static double bound(int n) {
        return 1.2 * core(n) + most(n) + 30;
    }

    private static double core(int n) {
        return 12 + 15 * Math.sqrt(n);
    }

    /** What {@link #bound} may be beyond {@link SettlementIndex.Settlement#radius()}, for a place of any size. */
    static final int SLACK = slack();

    private static int slack() {
        double most = 0;
        for (int n = 1; n <= SettlementIndex.MAX_BUILDINGS; n++) most = Math.max(most, bound(listed(n)) - SettlementIndex.footprint(SettlementIndex.coreRadius(n)));
        return (int) Math.ceil(most);
    }

    /** The most buildings that a place listed with n may have on its ground. */
    private static int listed(int n) {
        return (int) Math.min(100, Math.ceil(n * 1.36));
    }

    /** Whether a field has a hedge, wall or fence of its own. */
    boolean shut(FieldNet.Field f) {
        return f != null && f.of != null && f.index < shut.length && shut[f.index];   // (what stands for a lane or for open land has no use and no number of its own)
    }

    /** Whether worked land lies in the chunk that begins at a column, or within {@code pad} blocks of it, by the net; roads may push it on ({@link Fields#near}). */
    boolean touches(int cx, int cz, int pad) {
        for (int z = Math.max(0, Math.floorDiv(cz - pad, S) - z0), z1 = Math.min(h - 1, Math.floorDiv(cz + 15 + pad, S) - z0); z <= z1; z++)
            for (int x = Math.max(0, Math.floorDiv(cx - pad, S) - x0), x1 = Math.min(w - 1, Math.floorDiv(cx + 15 + pad, S) - x0); x <= x1; x++) if (use[z * w + x] != 0) return true;
        return false;
    }

    /** What keeps the herds in. */
    final Pens pens = new Pens();
    /** By terrain tile: the points of its roads, x and z, and how far from each the net of the fields has that road. */
    final java.util.concurrent.ConcurrentHashMap<Long, double[][]> pushed = new java.util.concurrent.ConcurrentHashMap<>();
    /** By number of a field: whether a herd is kept there behind a fence. */
    private volatile boolean[] herded;

    boolean herded(FieldNet.Field f) {
        if (f == null || net == null || f.open || f.of != Use.PASTURE) return false;
        boolean[] h = herded;
        if (h == null) {
            h = new boolean[net.fields.size()];
            for (Beast b : beasts) {
                FieldNet.Field q = net.at(b.x + 0.5, b.z + 0.5);
                if (q != null && q.index < h.length) h[q.index] = true;
            }
            herded = h;
        }
        return f.index < h.length && h[f.index];
    }

    /** The use of the land at a column, to 4 blocks; null for none. */
    Use at(int x, int z) {
        int a = Math.floorDiv(x, S) - x0, b = Math.floorDiv(z, S) - z0;
        if (a < 0 || b < 0 || a >= w || b >= h) return null;
        byte u = use[b * w + a];
        return u <= 0 ? null : Use.values()[u - 1];
    }

    private static final byte LANE = -1;

    /** Whether a field or a lane lies within {@code pad} (at most {@link #S}) blocks of (x, z). */
    boolean worked(int x, int z, int pad) {
        for (int c = 0; c < 4; c++) {
            int a = Math.floorDiv((c & 1) == 0 ? x - pad : x + pad, S) - x0, b = Math.floorDiv((c & 2) == 0 ? z - pad : z + pad, S) - z0;
            if (a >= 0 && b >= 0 && a < w && b < h && use[b * w + a] != 0) return true;
        }
        return false;
    }

    /**
     * Whether a field, a meadow, an orchard or a lane, but not a pasture or a wood, lies within {@code pad} blocks of (x, z);
     * of a fenced pasture its rim as well: a rock by the fence is a stair for the beasts, a pool under it a gap.
     */
    boolean tilled(int x, int z, int pad) {
        for (int b = Math.floorDiv(z - pad, S) - z0; b <= Math.floorDiv(z + pad, S) - z0; b++)
            for (int a = Math.floorDiv(x - pad, S) - x0; a <= Math.floorDiv(x + pad, S) - x0; a++) {
                if (a < 0 || b < 0 || a >= w || b >= h) continue;
                byte u = use[b * w + a];
                if (u == LANE || u > 0 && Use.values()[u - 1] != Use.PASTURE && Use.values()[u - 1] != Use.WOOD) return true;
                if (u == 1 + Use.PASTURE.ordinal() && rim(a, b)) return true;
            }
        return false;
    }

    /** Whether a cell of a fenced field lies within two cells of its edge. */
    private boolean rim(int a, int b) {
        int id = net.at[b * w + a];
        if (id < 1 || id > shut.length || !shut[id - 1]) return false;
        for (int k = 0; k < 25; k++) {
            int c = a + k % 5 - 2, d = b + k / 5 - 2;
            if (c < 0 || d < 0 || c >= w || d >= h || net.at[d * w + c] != id) return true;
        }
        return false;
    }

    private Kind kindOf(SettlementPlan p) {
        double u = SettlementIndex.unit(SettlementIndex.mix(p.settlement.seed(), 8, 1));
        return switch (p.palette.tradition()) {
            case COAST -> u < 0.4 ? Kind.WALLED : u < 0.8 ? Kind.HEDGED : Kind.STRIPS;
            case INLAND -> p.hi > 0.85 ? u < 0.55 ? Kind.HEDGED : Kind.STRIPS : u < 0.6 ? Kind.STRIPS : u < 0.8 ? Kind.WALLED : Kind.HEDGED;
            case WET_HILLS -> u < 0.75 ? Kind.HEDGED : Kind.WALLED;
            case TROPICS -> u < 0.6 ? Kind.HEDGED : Kind.WATERED;
            case HIGHLAND -> u < 0.85 ? Kind.WALLED : Kind.FENCED;
            case NORTH_COAST -> Kind.WALLED;
            case BOREAL -> Kind.FENCED;
            case DESERT -> Kind.WATERED;
            default -> Kind.OPEN;
        };
    }

    /** Chooses the land for {@code now} buildings of a place founded for {@code founded}. */
    void choose(SettlementPlan p, int founded, int now, double bound) {
        kind = kindOf(p);
        p.boundaryStyle = switch (kind) {
            case HEDGED -> 0;
            case WALLED -> 2;
            case STRIPS -> SettlementIndex.unit(SettlementIndex.mix(p.settlement.seed(), 8, 2)) < 0.65 ? 0 : 2;
            case WATERED -> 3;
            default -> 1;
        };
        double size = switch (kind) {
            case HEDGED, STRIPS -> 1;
            case WALLED -> 0.88;
            case FENCED -> 0.75;
            case WATERED -> 0.55;
            case OPEN -> 1.5;
        };
        double wide = Math.max(bound, bound(now)), cx = p.settlement.x() + 0.5, cz = p.settlement.z() + 0.5;
        Country.Walk walk = new Country.Walk(cx, cz, wide + 40);
        for (FieldNet.Road r : roads)
            for (int i = 1; i < r.xs().length; i++) {
                double len = Math.hypot(r.xs()[i] - r.xs()[i - 1], r.zs()[i] - r.zs()[i - 1]);
                for (double q = 0; q < len; q += 3) walk.road(r.xs()[i - 1] + (r.xs()[i] - r.xs()[i - 1]) * q / len, r.zs()[i - 1] + (r.zs()[i] - r.zs()[i - 1]) * q / len, 0.7f);
            }
        walk.start(cx, cz, 0, 0);
        walk.run(core(now) + FieldNet.BEYOND * most(now) + 40, Double.NaN, Double.NaN);
        borders = Border.of(p.settlement, wide);
        Set<Integer> taken = new HashSet<>();
        for (int n = founded, last = 0; last < now; last = n, n = Math.min(now, (int) Math.ceil(n * 1.25))) {
            int here = last == 0 ? founded : n;
            net = new FieldNet(walk, core(here), most(here), new double[]{cx, cz}, last == 0 ? bound : bound(here), roads, borders, size, p.settlement.seed(), net);
            shut = Arrays.copyOf(shut, net.fields.size());
            survey(p, walk);
            if (last == 0) net.woods(kind == Kind.OPEN || kind == Kind.WATERED ? 0 : founded < 8 ? 1 : founded < 30 ? 2 : 3);
            net.neighbours();
            take(p, here, last == 0 ? Math.min(now, founded) : here, taken);
            shut = Arrays.copyOf(shut, net.fields.size());
            grow(p);
            for (FieldNet.Field f : net.fields) shut[f.index] = f.of != null && !f.common && f.of != Use.WOOD && switch (kind) {
                case OPEN -> (f.of == Use.PASTURE || f.of == Use.ORCHARD) && !f.open;
                case WATERED -> f.of == Use.PASTURE || f.of == Use.ORCHARD || f.out < 0.2;
                default -> true;
            };
            net.lanes((x, z) -> {
                byte k = p.kindAt(x, z);
                if (Layout.walk(k)) return 1;
                if (k != Layout.NONE || p.inGrid(x, z) && p.reserved[(z - p.gz0) * p.gw + x - p.gx0]) return 2;
                return p.builtNear(x, z, 9) ? 3 : 0;
            }, kind != Kind.OPEN);
            net.gates(shut);
            if (here >= now) break;
        }
        net.trees(kind == Kind.HEDGED ? 25 : kind == Kind.STRIPS ? 38 : kind == Kind.WALLED ? 130 : kind == Kind.FENCED ? 110 : 0, shut, walk);
        w = net.w;
        h = net.h;
        x0 = net.x0;
        z0 = net.z0;
        use = new byte[w * h];
        for (double[] l : net.lanes)
            for (int i = 0; i < l.length; i += 2) {
                int a = Math.floorDiv((int) Math.floor(l[i]), S) - x0, b = Math.floorDiv((int) Math.floor(l[i + 1]), S) - z0;
                if (a >= 0 && b >= 0 && a < w && b < h) use[b * w + a] = LANE;
            }
        if (steads.isEmpty()) farms(p, founded, walk);
        double far = 0;
        for (int i = 0; i < use.length; i++) {
            FieldNet.Field f = net.at[i] == 0 ? null : net.fields.get(net.at[i] - 1);
            int x = (x0 + i % w) * S + 2, z = (z0 + i / w) * S + 2;
            if (f == null || f.of == null || use[i] < 0 || p.builtNear(x, z, SettlementPlan.VILLAGE_PAD)) continue;
            use[i] = (byte) (1 + f.of.ordinal());
            if (!f.common) {
                worked += S * S;
                share[f.of.ordinal()] += S * S;
            }
            far = Math.max(far, Math.hypot(x - p.centreX, z - p.centreZ));
        }
        for (int k = 0; k < share.length; k++) share[k] /= Math.max(1, worked);
        wanted = need(p, now);
        p.radius = (int) far;
        herds(p, now);
        net.settle();
        for (FieldNet.Road r : roads)
            for (Border.Side o : borders) {
                // from the village outwards
                for (int i = r.xs().length - 2; i > 0; i--) {
                    double x = r.xs()[i], z = r.zs()[i], dx = r.xs()[i - 1] - x, dz = r.zs()[i - 1] - z, len = Math.hypot(dx, dz);
                    if (o.at(x, z) > 0 || o.at(r.xs()[i - 1], r.zs()[i - 1]) <= 0 || len < 1e-6) continue;
                    double q = 0;
                    while (q < len && o.at(x + dx * q / len, z + dz * q / len) <= -2) q += 0.5;
                    stones.add(new double[]{x + dx * q / len, z + dz * q / len, Math.atan2(dz, dx)});
                    break;
                }
            }
    }

    /** An animal at pasture. */
    record Beast(int x, int z, String type) {
    }

    /** What grazes. */
    final List<Beast> beasts = new ArrayList<>();

    /**
     * The herds: a place keeps as many animals as its households can milk and shear, at most {@link #BEASTS}. Half of the
     * enclosed pastures rest while a few animals each are on the others; where the grazing lies open, on the steppe and the
     * savanna, there are one to five larger herds, the nearest to a farm or fold if there is one.
     */
    private void herds(SettlementPlan p, int now) {
        List<FieldNet.Field> closed = new ArrayList<>(), open = new ArrayList<>();
        for (FieldNet.Field f : net.fields) if (f.of == Use.PASTURE && !f.far) {
            if (f.open) open.add(f);
            else if ((f.id >>> 11 & 1) == 0) closed.add(f);
        }
        java.util.Comparator<FieldNet.Field> near = java.util.Comparator.<FieldNet.Field>comparingDouble(f -> f.out).thenComparingInt(f -> f.index);
        closed.sort(near);
        open.sort(near);
        int left = Math.min(BEASTS, 8 + now), herds = 1 + now / 25;
        for (int k = 0, met = 0; k < open.size() && met < herds; k++) {
            FieldNet.Field f = open.get(k);
            int n = Math.min(left, 5 + (int) (7 * SettlementIndex.unit(SettlementIndex.mix(f.id, 12, 1))));
            if (n < 1) break;
            int got = herd(p, f, n, 9);
            if (got > 0) met++;
            left -= got;
        }
        for (FieldNet.Field f : closed) {
            int n = f.n < 60 ? 1 + (int) (f.id >>> 13 & 1) : 2 + (int) (4 * SettlementIndex.unit(SettlementIndex.mix(f.id, 12, 2)));
            left -= herd(p, f, Math.max(1, Math.min(n, left)), 6);   // none stays empty
        }
    }

    private static final int BEASTS = 80;

    /** Puts a herd of n on a pasture, no further from its middle than {@code wide} blocks or so; returns how many found room. */
    private int herd(SettlementPlan p, FieldNet.Field f, int n, double wide) {
        // the middle: well inside, on the commons by a farm if one is near
        List<Integer> in = new ArrayList<>(), rim = new ArrayList<>();
        for (int i = 0; i < use.length; i++) {
            if (!grazed(i, f)) continue;
            int a = i % w, b = i / w;
            boolean all = a > 0 && b > 0 && a < w - 1 && b < h - 1;
            for (int d = 0; d < 9 && all; d++) all = grazed(i + d % 3 - 1 + (d / 3 - 1) * w, f);
            (all ? in : rim).add(i);
        }
        List<Integer> of = in.isEmpty() ? rim : in;
        if (of.isEmpty()) return 0;
        double best = 1e9, mx = 0, mz = 0;
        for (int k = 0; k < 9; k++) {
            int i = of.get((int) Math.floorMod(SettlementIndex.mix(f.id, 13, k), (long) of.size()));
            double x = (x0 + i % w) * S + 2, z = (z0 + i / w) * S + 2, d = f.open ? Math.hypot(x - p.centreX, z - p.centreZ) : k;
            for (Homestead.Spot s : steads) if (f.open) d = Math.min(d, Math.max(24, Math.hypot(x - s.x(), z - s.z())) - 200);
            if (d >= best) continue;
            best = d;
            mx = x;
            mz = z;
        }
        double kind = SettlementIndex.unit(SettlementIndex.mix(f.id, 14, 1));
        String type = switch (p.palette.tradition()) {
            case STEPPE -> f.open && kind < 0.3 ? "horse" : kind < 0.85 ? "sheep" : "cow";
            case SAVANNA -> kind < 0.7 ? "cow" : "sheep";
            case HIGHLAND, NORTH_COAST, COAST -> kind < 0.8 ? "sheep" : "cow";
            case INLAND, WET_HILLS, BOREAL -> kind < 0.45 ? "cow" : kind < 0.55 ? "horse" : "sheep";
            case TROPICS -> "cow";
            case DESERT -> "sheep";
        };
        int got = 0;
        for (int k = 0; k < 12 * n && got < n; k++) {
            double way = 2 * Math.PI * SettlementIndex.unit(SettlementIndex.mix(f.id, 15, k)), d = (wide + k / 6.0) * Math.sqrt(SettlementIndex.unit(SettlementIndex.mix(f.id, 16, k)));
            int x = (int) Math.floor(mx + d * Math.cos(way)), z = (int) Math.floor(mz + d * Math.sin(way)), a = Math.floorDiv(x, S) - x0, b = Math.floorDiv(z, S) - z0;
            if (a < 0 || b < 0 || a >= w || b >= h || !grazed(b * w + a, f)) continue;
            beasts.add(new Beast(x, z, type));
            got++;
        }
        return got;
    }

    private boolean grazed(int i, FieldNet.Field f) {
        return net.at[i] == f.index + 1 && use[i] == 1 + Use.PASTURE.ordinal();
    }

    /** Farms by themselves out in the fields, and what became of them on the finished ground. */
    final List<Homestead.Spot> steads = new ArrayList<>();
    private final java.util.concurrent.ConcurrentHashMap<Long, Homestead> built = new java.util.concurrent.ConcurrentHashMap<>();

    private final java.util.concurrent.ConcurrentHashMap<Long, LoneBridges> crossed = new java.util.concurrent.ConcurrentHashMap<>();

    /** The footbridges of the field lanes in the terrain tile that holds the chunk at a block, in the world's own frame. */
    LoneBridges crossings(SettlementPlan p, int x, int z, int shift) {
        int T = Terrain.size(), tx = Math.floorDiv(x, T), tz = Math.floorDiv(z, T);
        return net.lanes.isEmpty() ? LoneBridges.NONE : crossed.computeIfAbsent(SettlementIndex.mix(shift, tx, tz), k -> LoneBridges.of(p, tx * T, tz * T, shift));
    }

    /** Whether the crown of a wild tree at (x, z) of the plan, reaching {@code r} blocks, would meet that of a tree of the farms, hedges, small woods and orchards. */
    boolean meets(SettlementPlan p, int x, int z, int shift, float r) {
        for (int i = 0; i < steads.size(); i++) {
            Homestead h = built.get((long) i << 40 ^ shift);
            if (h != null && h != Homestead.NONE && h.meets(x + shift, z, r)) return true;
        }
        return Fields.meets(p, x, z, shift, r);
    }

    /** Whether one of the farms that are drawn already takes a column within {@code pad} blocks of (x, z). */
    boolean farmNear(int x, int z, int shift, int pad) {
        for (int i = 0; i < steads.size(); i++) {
            Homestead h = built.get((long) i << 40 ^ shift);
            if (h != null && h != Homestead.NONE && h.near(x, z, pad)) return true;
        }
        return false;
    }

    /** The farms that lie near the chunk at a block, in the world's own frame. */
    List<Homestead> steads(SettlementPlan p, int x, int z, int shift) {
        return steads(p, x + 8, z + 8, 72, shift);
    }

    /** Those within {@code reach} of a block. */
    List<Homestead> steads(SettlementPlan p, int x, int z, int reach, int shift) {
        List<Homestead> all = List.of();
        for (int i = 0; i < steads.size(); i++) {
            Homestead.Spot s = steads.get(i);
            if (Math.abs(s.x() + shift - x) > reach || Math.abs(s.z() - z) > reach) continue;
            Homestead h = built.computeIfAbsent((long) i << 40 ^ shift, k -> Homestead.of(p, s, shift));
            if (h == Homestead.NONE) continue;
            if (all.isEmpty()) all = new ArrayList<>(2);
            all.add(h);
        }
        return all;
    }

    /**
     * Where land was enclosed field by field some farmers moved out to theirs: one farm for a small place, two or three
     * for a large one, by the lanes well away from the houses and from each other. Where all plough together or water
     * comes in turns, the farms stay in the village.
     */
    private void farms(SettlementPlan p, int n, Country.Walk walk) {
        int want = n < 8 || kind == Kind.WATERED ? 0 : kind == Kind.STRIPS ? n < 30 ? 0 : 1 : n < 20 ? 1 : n < 50 ? 2 : 3;
        for (int k = 0; k < want; k++) {
            Homestead.Spot best = null;
            double most = 0;
            for (double[] l : net.lanes)
                for (int i = 4; i + 5 < l.length; i += 2) {
                    double x = l[i], z = l[i + 1], dx = l[i + 4] - l[i - 4], dz = l[i + 5] - l[i - 3], len = Math.hypot(dx, dz);
                    if (len < 1e-6 || !clear(p, x, z, 110)) continue;
                    long q = SettlementIndex.mix(p.settlement.seed() + 41, (long) x, (long) z);
                    double rate = 1 + SettlementIndex.unit(q) - Math.abs(Math.hypot(x - p.settlement.x(), z - p.settlement.z()) - 0.6 * most(n) - core(n)) / most(n);
                    if (rate <= most) continue;
                    for (int side = -1; side <= 1 && rate > most; side += 2) {
                        Homestead.Spot s = fits(p, x, z, -dz / len * side, dx / len * side, q, walk);
                        if (s == null) continue;
                        best = s;
                        most = rate;
                    }
                }
            if (best == null) return;
            steads.add(best);
        }
    }

    /** No house within {@code d} blocks, no other farm within twice as far. */
    private boolean clear(SettlementPlan p, double x, double z, int d) {
        for (Homestead.Spot o : steads) if (Math.hypot(o.x() - x, o.z() - z) < 1.6 * d) return false;
        // charcoal burners, quarries and mills stand far out, where the plan of the village itself has ended
        for (List<BuildingSite> all : List.of(p.buildings, p.next)) for (BuildingSite b : all) if (Math.hypot(b.minX() + b.sizeX() / 2.0 - x, b.minZ() + b.sizeZ() / 2.0 - z) < 75) return false;
        for (int b = -d; b <= d; b += 22) for (int a = -d; a <= d; a += 22) if (a * a + b * b <= d * d && p.builtNear((int) x + a, (int) z + b, 12)) return false;
        return true;
    }

    /** A farm whose yard has its front to the lane at (x, z), the yard on the side (nx, nz) of it; null where it finds no room. */
    private Homestead.Spot fits(SettlementPlan p, double x, double z, double nx, double nz, long q, Country.Walk walk) {
        Direction front = Direction.getApproximateNearest(-nx, 0, -nz);
        for (int off = 5; off <= 11; off += 2) {
            Homestead.Spot s = new Homestead.Spot(x, z, front, (q & 1) == 0, (q & 6) == 0 ? 1 : 0, off, q);
            int W = s.wide(), D = s.deep();
            boolean ok = true, near = false;
            for (int v = 0; v <= D && ok; v += 3)
                for (int u = 0; u <= W && ok; u += 3) {
                    int a = s.wx(Math.min(W - 1, u), Math.min(D - 1, v)), b = s.wz(Math.min(W - 1, u), Math.min(D - 1, v)), c = (Math.floorDiv(b, S) - z0) * w + Math.floorDiv(a, S) - x0;
                    int e = Math.floorDiv(a, Country.C) - walk.cx0, f = Math.floorDiv(b, Country.C) - walk.cz0;
                    if (c < 0 || c >= use.length || net.at[c] == 0 || e < 1 || f < 1 || e >= walk.n - 1 || f >= walk.n - 1 || walk.steep(f * walk.n + e) > 0.13) ok = false;
                    else {
                        FieldNet.Field g = net.fields.get(net.at[c] - 1);
                        if (g.of == null || g.common || g.of == Use.WOOD) ok = false;
                    }
                    if (ok && v == 0) for (double[] l : net.lanes) for (int i = 2; i < l.length; i += 2) if (Math.abs(l[i] - a) < 60 && FieldNet.segment(a + 0.5, b + 0.5, l[i - 2], l[i - 1], l[i], l[i + 1])[0] < 3.5) near = true;
                }
            if (!ok) return null;
            if (near) continue;
            for (int v = 0; v <= D; v += 6)
                for (int u = 0; u <= W; u += 6) {
                    int a = s.wx(Math.min(W - 1, u), Math.min(D - 1, v)), b = s.wz(Math.min(W - 1, u), Math.min(D - 1, v));
                    for (double[] l : net.lanes) for (int i = 2; i < l.length; i += 2) if (Math.abs(l[i] - a) < 60 && FieldNet.segment(a, b, l[i - 2], l[i - 1], l[i], l[i + 1])[0] < 3.5) return null;
                    for (FieldNet.Road r : roads) for (int i = 1; i < r.xs().length; i++) if (FieldNet.segment(a, b, r.xs()[i - 1], r.zs()[i - 1], r.xs()[i], r.zs()[i])[0] < 24) return null;
                }
            return s;
        }
        return null;
    }

    /** What the ground of the fields is like, and how much of each the village's houses leave. */
    private void survey(SettlementPlan p, Country.Walk walk) {
        float[] low = new float[walk.n * walk.n];
        Arrays.fill(low, -1);
        for (FieldNet.Field f : net.fields) if (f.of == null) f.low = f.dry = f.good = f.free = 0;
        for (int i = 0; i < net.at.length; i++) {
            if (net.at[i] == 0) continue;
            FieldNet.Field f = net.fields.get(net.at[i] - 1);
            if (f.of != null) continue;
            int c = (i / net.w >> 1) * walk.n + (i % net.w >> 1);
            if (low[c] < 0) low[c] = low(walk, c);
            double x = net.x(i), z = net.z(i);
            f.low += low[c] / f.n;
            f.dry += (walk.water(c) == Country.DRY ? 1.0 : 0) / f.n;
            f.good += soil(x, z) / f.n;
            if (!p.builtNear((int) x, (int) z, SettlementPlan.VILLAGE_PAD)) f.free++;
        }
    }

    /** Takes the best fields until there is enough: the need of {@code n} buildings, with the prices that give {@code first} the mix it wants. */
    private void take(SettlementPlan p, int first, int n, Set<Integer> taken) {
        List<FieldNet.Field> order = new ArrayList<>();
        double have0 = 0;
        for (FieldNet.Field f : net.fields) {
            if (f.of != null) {
                if (!f.common && f.of != Use.WOOD) have0 += f.free * S * S;
                continue;
            }
            if (f.n == 0 || f.wood || f.far || f.out > 1) continue;
            f.common = f.free < 0.3 * f.n || f.out < 0.02;
            f.cost = f.out * most;
            order.add(f);
        }
        order.sort(Comparator.comparingInt(f -> f.index));
        double[] want = mix(p), have = new double[4], best;
        if (price == null) {
            price = new double[]{1, 1, 1, 1};
            best = price.clone();
            double err = 1e9, enough = need(p, first);
            for (int round = 0; round < 20; round++) {
                for (FieldNet.Field f : order) rate(f, price, p, want);
                order.sort(Comparator.<FieldNet.Field>comparingDouble(f -> -f.rent).thenComparingInt(f -> f.index));
                Arrays.fill(have, 0);
                double sum = 0, off = 0;
                for (FieldNet.Field f : order) {
                    if (sum >= enough || f.rent <= 0) break;
                    if (f.common) continue;
                    sum += f.free * S * S;
                    have[f.of.ordinal()] += f.free * S * S;
                }
                for (int k = 0; k < 4; k++) off += Math.abs(want[k] - have[k] / Math.max(1, sum));
                if (off < err) {
                    err = off;
                    best = price.clone();
                }
                // ever smaller steps: a use that is only a little dearer takes half the fields over
                double step = 1 + 0.4 * Math.pow(0.84, round);
                for (int k = 0; k < 4; k++) if (want[k] > 0) price[k] *= Math.max(1 / step, Math.min(step, Math.sqrt((want[k] + 0.03) / (have[k] / Math.max(1, sum) + 0.03))));
            }
            price = best;
        }
        for (FieldNet.Field f : order) rate(f, price, p, want);
        order.sort(Comparator.<FieldNet.Field>comparingDouble(f -> -f.rent).thenComparingInt(f -> f.index));
        // the open ground between the houses first; then always the field that pays best, all the more if it lies against
        // land that is worked already: nobody walks round a gap
        double enough = need(p, n), sum = have0;
        for (FieldNet.Field f : order) if (f.common) {
            f.of = f.of == Use.ORCHARD ? Use.ORCHARD : Use.MEADOW;
            f.taken = true;
        }
        List<FieldNet.Field> open = new ArrayList<>();
        for (FieldNet.Field f : order) if (!f.common && f.core >= 2 && f.free >= 5) open.add(f);
        while (!open.isEmpty()) {
            FieldNet.Field next = null;
            double most = 0;
            for (FieldNet.Field f : open) {
                double held = net.held(f), r = f.rent > 0 ? f.rent + 0.45 * held : held > 0.6 ? 0.05 : 0;
                if (sum >= enough && held < 0.62) continue;
                if (r > most) {
                    most = r;
                    next = f;
                }
            }
            if (next == null) break;
            open.remove(next);
            next.taken = true;
            sum += next.free * S * S;
        }
        for (FieldNet.Field f : order) {
            if (!f.taken) f.of = null;
            // common grazing lies open on the steppe and savanna, all but a fold or two
            f.open = kind == Kind.OPEN && f.of == Use.PASTURE && (f.out > 0.35 || SettlementIndex.unit(SettlementIndex.mix(f.id, 5, 6)) > 0.4);
        }
        for (FieldNet.Field f : net.fields) {
            if (!f.wood || f.of != null || f.far) continue;
            for (int o : net.beside[f.index]) if (net.fields.get(o).of != null) f.of = Use.WOOD;
        }
    }

    private double[] price;

    /** What grows where: neighbours never the same if there is a choice. */
    private void grow(SettlementPlan p) {
        boolean mild = p.tAnn > 4 && p.tAnn < 15 && p.hi > 0.7, sun = p.warmMonth > 18.5 && p.hi > 0.35 && p.hi < 1.4;
        Tradition t = p.palette.tradition();
        double[] arable = new double[Grows.values().length], hay = new double[arable.length], grass = new double[arable.length];
        double grain = Math.max(0.1, Math.min(1, p.growth.grain()));
        arable[Grows.RIPE.ordinal()] = 3 * grain;
        arable[Grows.GREEN.ordinal()] = 2.4 * grain;
        arable[Grows.YOUNG.ordinal()] = 0.7 * grain;
        arable[Grows.ROOTS.ordinal()] = 1.2;
        arable[Grows.PLOUGH.ordinal()] = 1;
        arable[Grows.STUBBLE.ordinal()] = 0.9 * grain;
        arable[Grows.FALLOW.ordinal()] = 0.8;
        arable[Grows.RAPE.ordinal()] = mild ? 1.1 : 0;
        arable[Grows.FLAX.ordinal()] = mild && t != Tradition.COAST ? 0.4 : 0;
        arable[Grows.SUNFLOWER.ordinal()] = sun && (t == Tradition.STEPPE || t == Tradition.INLAND || t == Tradition.COAST) ? 1.3 : 0;
        arable[Grows.GOURDS.ordinal()] = p.warmMonth > 16 ? 0.35 : 0;
        hay[Grows.HAY.ordinal()] = 1.6;
        hay[Grows.MOWN.ordinal()] = 1;
        grass[Grows.TURF.ordinal()] = 2;
        grass[Grows.ROUGH.ordinal()] = 1;
        for (FieldNet.Field f : net.fields) {
            if (f.of == null || f.grows != null) continue;
            if (f.of == Use.WOOD || f.of == Use.ORCHARD) {
                f.grows = f.of == Use.WOOD ? Grows.TREES : Grows.TURF;
                continue;
            }
            double[] of = f.of == Use.ARABLE ? arable : f.of == Use.MEADOW ? hay : grass;
            for (int q = 0; q < 12; q++) {
                f.grows = draw(of, SettlementIndex.unit(SettlementIndex.mix(f.id, 9, q)), f);
                boolean same = false;
                for (int o : net.beside[f.index]) if (net.fields.get(o).grows == f.grows) same = true;
                if (!same || f.of == Use.PASTURE) break;
            }
            if (f.of == Use.PASTURE && f.steep > 0.24) f.grows = Grows.ROUGH;
            if (f.grows == Grows.FALLOW) f.of = Use.FALLOW;
            f.other = draw(arable, SettlementIndex.unit(SettlementIndex.mix(f.id, 9, 20)), f);
        }
    }

    private static Grows draw(double[] of, double u, FieldNet.Field f) {
        double sum = 0;
        for (double v : of) sum += v;
        u *= sum;
        Grows g = Grows.TURF;
        for (Grows k : Grows.values()) if (of[k.ordinal()] > 0) {
            g = k;
            if ((u -= of[k.ordinal()]) < 0) break;
        }
        return g == Grows.GOURDS && f.n > 150 ? Grows.ROOTS : g;
    }

    /** Whether the land of another village begins within {@code d} blocks. */
    boolean edge(double x, double z, double d) {
        for (Border.Side o : borders) if (o.at(x, z) > -2 * d) return true;
        return false;
    }

    /** 0 to 1: how good the soil is; the same map for every village. */
    private static double soil(double x, double z) {
        double v = 0.6 * Layout.noise(x, z, 260, 0x5011) + 0.4 * Layout.noise(x + 71, z - 38, 110, 0x5012);
        return SiteClimate.smooth((float) v, 0.25f, 0.75f);
    }

    /** How far each of the 11 by 11 cells round one is from it. */
    private static final double[] AWAY = new double[121];

    static {
        for (int i = 0; i < 121; i++) AWAY[i] = Math.hypot(i % 11 - 5, i / 11 - 5);
    }

    /** 0 to 1: how wet a cell lies, by its height over a river near it. */
    private static float low(Country.Walk walk, int cell) {
        int n = walk.n, x = cell % n, z = cell / n;
        float best = 0, g = walk.ground(cell);
        for (int dz = -5; dz <= 5; dz++)
            for (int dx = -5; dx <= 5; dx++) {
                int a = x + dx, b = z + dz;
                if (a < 0 || b < 0 || a >= n || b >= n || walk.water(a, b) == Country.DRY) continue;
                double up = Math.max(0, g - walk.ground(a, b) - 2), d = AWAY[(dz + 5) * 11 + dx + 5];
                best = (float) Math.max(best, (1 - d / 6.5) * Math.max(0, 1 - up / 5));
            }
        return best;
    }

    /** The best use of a field and what it brings. */
    private static void rate(FieldNet.Field u, double[] price, SettlementPlan p, double[] want) {
        Tradition t = p.palette.tradition();
        boolean steps = t == Tradition.WET_HILLS || t == Tradition.COAST || t == Tradition.TROPICS || t == Tradition.HIGHLAND;   // terraces
        double s = u.steep, water = p.hi < 0.4 ? 0.12 + 0.88 * Math.min(1, u.low * 1.8) : 1;   // dry country lives from its river
        double[] suit = {(1 - SiteClimate.smooth((float) s, steps ? 0.3f : 0.14f, steps ? 0.6f : 0.36f)) * (1 - 0.55 * u.low * (p.hi < 0.4 ? 0 : 1)) * water,
                1 - SiteClimate.smooth((float) s, 0.4f, 0.75f), (0.5 + 0.5 * u.low) * (1 - SiteClimate.smooth((float) s, 0.2f, 0.45f)) * water,
                (1 - SiteClimate.smooth((float) s, 0.35f, 0.6f)) * (0.85 + 0.15 * Math.min(1, s / 0.15)) * water};
        double[] reach = {0.75, 1.35, 1.05, 0.4};
        // good and poor soil lie in patches of some 100 to 300 blocks; poor soil still carries grass
        double good = 0.65 * u.good + 0.35 * SettlementIndex.unit(SettlementIndex.mix(u.id, 1, 2));
        double[] soil = {0.45 + 1.1 * good, 0.8 + 0.4 * good, 0.75 + 0.5 * good, 0.55 + 0.9 * good};
        u.rent = -1;
        u.of = null;
        for (int k = 0; k < 4; k++) {
            if (want[k] <= 0) continue;
            double r = price[k] * suit[k] * (1 - u.out / reach[k]) * (2 * u.dry - 1) * soil[k];
            if (r > u.rent) {
                u.rent = r;
                u.of = Use.values()[k];
            }
        }
        if (u.of == null) u.of = Use.PASTURE;
    }

    /** Ploughland, pasture, meadow and orchard as the region has them. */
    private static double[] mix(SettlementPlan p) {
        double[] m = p.settlement.livelihood() == Livelihood.FISHING ? new double[]{0.1, 0.5, 0.4, 0} : p.settlement.livelihood() == Livelihood.HERDING ? new double[]{0.1, 0.58, 0.32, 0} : switch (p.palette.tradition()) {
            case COAST -> new double[]{0.27, 0.41, 0.17, 0.15};
            case INLAND -> new double[]{0.34, 0.37, 0.22, 0.07};
            case WET_HILLS -> new double[]{0.23, 0.45, 0.24, 0.08};
            case STEPPE -> new double[]{0.42, 0.46, 0.12, 0};
            case BOREAL -> new double[]{0.27, 0.38, 0.35, 0};
            case NORTH_COAST -> new double[]{0.15, 0.55, 0.3, 0};
            case HIGHLAND -> new double[]{0.15, 0.6, 0.25, 0};
            case DESERT -> new double[]{0.6, 0.15, 0, 0.25};
            case SAVANNA -> new double[]{0.35, 0.6, 0.03, 0.02};
            default -> new double[]{0.5, 0.2, 0.1, 0.2};
        };
        // where grain ripens in few years or none, hay and pasture take its place; where hay does not grow either, nothing does
        double g = m[0] * (1 - (p.growth.grain() < 0.05 ? 0 : Math.min(1, 1.3 * p.growth.grain())));
        m[0] -= g;
        m[1] += 0.5 * g;
        m[2] += 0.5 * g;
        m[2] *= p.growth.hay() < 0.05 ? 0 : 1;
        return m;
    }

    /** Blocks of land the people of n buildings live from: in towns ever more of them have a trade instead. */
    private static double need(SettlementPlan p, int n) {
        double land = switch (p.palette.tradition()) {
            case STEPPE -> 1.25;
            case HIGHLAND, SAVANNA -> 0.85;
            case NORTH_COAST -> 0.7;
            case BOREAL -> 0.6;
            case TROPICS -> 0.5;
            case DESERT -> 0.3;
            default -> 1;
        };
        // herds need wide ground; who lives from the sea keeps a few sheep and a hayfield, and what does not grow is not mown
        land *= switch (p.settlement.livelihood()) {
            case FARMING, HARBOUR -> 1;
            case HERDING -> 1.3 * Math.max(0.4, p.growth.hay());
            case FISHING -> 0.3 * p.growth.hay();
        };
        return HOLDING * land * n * Math.pow(Math.max(1, n / 10.0), -0.28) * (p.form == SettlementPlan.Form.PORT ? 0.5 : 1);
    }
}
