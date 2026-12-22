package com.github.xandergos.terraindiffusionmc.village;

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

/**
 * The land a village works: as much as its people need, taken field by field where the yield is worth the way there.
 *
 * <p>From the last houses a front of walking cost spreads along streets, roads and over the country ({@link Country}).
 * Every field ({@link FieldNet}) has a rent for each use: what the ground yields there, by its slope, wetness and
 * climate, less the way, as in J. H. von Thuenen's isolated state (1826); how use falls off with the way follows
 * M. Chisholm ("Rural settlement and land use", 1962), and that the reach of a village is a walking time over real ground
 * and not a circle follows C. Vita-Finzi and E. S. Higgs ("Prehistoric economy in the Mount Carmel area of Palestine:
 * site catchment analysis", 1970). A field gets the use with the best rent; the best fields are taken until the need is
 * met, and none whose rent is nothing. So the farmland draws out along valleys and roads, stops at rivers, steep sides
 * and woods, and has outliers, instead of a ring.
 *
 * <p>The order in which fields are taken is fixed by the founding ground: a growing village adds fields at the end of the
 * list and never changes one.
 */
final class Land {
    enum Use { ARABLE, PASTURE, MEADOW, ORCHARD, FALLOW }

    static final Land NONE = new Land();
    /** Blocks of land to a farming household. */
    private static final double HOLDING = 4200;
    private static final int S = 4;

    /** Roads from outside inwards that the strip fields lie along. */
    final List<FieldNet.Road> roads = new ArrayList<>();
    /** The way from the houses at which nothing is worth it any more. */
    final double most;
    /** Borders with the villages next to it, and the stones that mark them where a road crosses: x, z, heading of the road. */
    List<Border.Side> borders = List.of();
    final List<double[]> stones = new ArrayList<>();
    private Country.Walk walk;
    private final Map<Long, Use> uses = new HashMap<>();
    /** Pastures without a fence. */
    private final Set<Long> open = new HashSet<>();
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

    /** The way from the last houses that a place of n buildings can afford. */
    static double most(int n) {
        return 60 + 18 * Math.sqrt(n);
    }

    /**
     * No column further than this from a settlement's listed middle belongs to it, known before it is planned: the way
     * its outer houses and its fields can be from the middle, for the most buildings the ground may add to the listed number.
     */
    static double bound(SettlementIndex.Settlement s) {
        return bound((int) Math.min(100, Math.ceil(s.buildings() * 1.36)));
    }

    static double bound(int n) {
        return 1.35 * (12 + 15 * Math.sqrt(n)) + most(n) + 45;
    }

    /** What {@link #bound} may be beyond {@link SettlementIndex.Settlement#radius()}. */
    static final int SLACK = 195;

    Use use(long field) {
        return uses.get(field);
    }

    boolean open(long field) {
        return open.contains(field);
    }

    double cost(double x, double z) {
        return walk == null ? 1e9 : walk.at(x, z);
    }

    /** Whether worked land may lie in the chunk that begins at a column. */
    boolean touches(int cx, int cz) {
        for (int z = cz - S; z < cz + 16 + S; z += S) for (int x = cx - S; x < cx + 16 + S; x += S) if (at(x, z) != null) return true;
        return false;
    }

    /** The use of the land at a column, to 4 blocks; null for none. */
    Use at(int x, int z) {
        int a = Math.floorDiv(x, S) - x0, b = Math.floorDiv(z, S) - z0;
        if (a < 0 || b < 0 || a >= w || b >= h) return null;
        byte u = use[b * w + a];
        return u == 0 ? null : Use.values()[u - 1];
    }

    /** One field as a candidate. */
    private static final class Unit {
        FieldNet.Field f;
        int n, free, core;
        double cost, steep, low, dry, good;
        boolean far, later;
        Use of;
        double rent;
    }

    /**
     * Chooses the land for {@code now} buildings of a place founded for {@code founded}. {@code start}: points beside the
     * outermost founding houses, x, z, x, z...
     */
    void choose(SettlementPlan p, int founded, int now, List<double[]> start, double bound) {
        // a place that has outgrown the size it was laid out for goes on taking land beyond the first bound
        double wide = Math.max(bound, bound(now)), afar = Math.max(most, most(now) + 18 * (Math.sqrt(now) - Math.sqrt(founded)));
        walk = new Country.Walk(p.settlement.x() + 0.5, p.settlement.z() + 0.5, wide + 40);
        for (FieldNet.Road r : roads)
            for (int i = 1; i < r.xs().length; i++) {
                double len = Math.hypot(r.xs()[i] - r.xs()[i - 1], r.zs()[i] - r.zs()[i - 1]);
                for (double q = 0; q < len; q += 3) walk.road(r.xs()[i - 1] + (r.xs()[i] - r.xs()[i - 1]) * q / len, r.zs()[i - 1] + (r.zs()[i] - r.zs()[i - 1]) * q / len, 0.6f);
            }
        for (double[] s : start) walk.start(s[0], s[1], 0, 0);
        walk.run(afar + 80, Double.NaN, Double.NaN);
        borders = Border.of(p.settlement, wide);
        // ---- the fields within reach, by samples 4 blocks apart ----
        w = h = walk.n * Country.C / S;
        x0 = walk.cx0 * Country.C / S;
        z0 = walk.cz0 * Country.C / S;
        use = new byte[w * h];
        Map<Long, Unit> units = new HashMap<>();
        Unit[] of = new Unit[w * h];
        FieldNet net = new FieldNet(p);
        double cx = p.settlement.x() + 0.5, cz = p.settlement.z() + 0.5;
        float[] low = new float[walk.n * walk.n];
        Arrays.fill(low, -1);
        for (int bz = 0; bz < h; bz += 4)
            for (int bx = 0; bx < w; bx += 4) {
                boolean ready = false;
                for (int b = bz; b < Math.min(h, bz + 4); b++)
                    for (int a = bx; a < Math.min(w, bx + 4); a++) {
                        int cell = b * S / Country.C * walk.n + a * S / Country.C;
                        float c = walk.cost[cell];
                        if (c > afar + 80) continue;
                        if (!ready) net.around((x0 + bx + 2) * S, (z0 + bz + 2) * S, 12);
                        ready = true;
                        double x = (x0 + a + 0.5) * S, z = (z0 + b + 0.5) * S;
                        FieldNet.Field f = net.at(x, z);
                        Unit u = units.computeIfAbsent(f.id, k -> new Unit());
                        of[b * w + a] = u;
                        u.f = f;
                        u.n++;
                        u.cost += c;
                        u.steep += walk.steep(cell);
                        u.good += soil(x, z);
                        if (low[cell] < 0) low[cell] = low(cell);
                        u.low += low[cell];
                        if (walk.water(cell) == Country.DRY) u.dry++;
                        double d = Math.hypot(x - cx, z - cz);
                        if (d > wide - 3) u.far = true;
                        if (d > bound - 3) u.later = true;
                        for (Border.Side o : borders) if (o.at(x, z) > -Border.GAP) u.far = true;
                        if (!p.builtNear((int) x, (int) z, SettlementPlan.VILLAGE_PAD)) u.free++;
                        else of[b * w + a] = null;
                    }
            }
        // what is left of a field between houses and roads must be a field still, not a corner
        for (int b = 1; b < h - 1; b++)
            for (int a = 1; a < w - 1; a++) {
                Unit u = of[b * w + a];
                if (u != null && of[b * w + a - 1] == u && of[b * w + a + 1] == u && of[b * w - w + a] == u && of[b * w + w + a] == u) u.core++;
            }
        List<Unit> all = new ArrayList<>(), more = new ArrayList<>();
        for (Unit u : units.values()) {
            u.cost /= u.n;
            u.steep /= u.n;
            u.low /= u.n;
            u.dry /= u.n;
            u.good /= u.n;
            if (!u.far && !u.later && u.cost < most) all.add(u);
            else if (!u.far && u.cost < afar) more.add(u);
        }
        all.sort(Comparator.comparingLong(u -> u.f.id));
        more.sort(Comparator.comparingLong(u -> u.f.id));
        // ---- prices, so that the founding village has the mix it wants ----
        double[] want = mix(p), price = new double[4], have = new double[4];
        Arrays.fill(price, 1);
        double first = need(p, founded);
        List<Unit> order = new ArrayList<>(all);
        double[] best = price.clone();
        double err = 1e9;
        for (int round = 0; round <= 20; round++) {
            boolean last = round == 20;   // once more with the prices that came nearest to the mix
            if (last) System.arraycopy(best, 0, price, 0, 4);
            for (Unit u : all) rate(u, price, p, want, most);
            order.sort(Comparator.<Unit>comparingDouble(u -> -u.rent).thenComparingLong(u -> u.f.id));
            if (last) break;
            Arrays.fill(have, 0);
            double sum = 0, off = 0;
            for (Unit u : order) {
                if (sum >= first || u.rent <= 0) break;
                sum += u.n * S * S;
                have[u.of.ordinal()] += u.n * S * S;
            }
            for (int k = 0; k < 4; k++) off += Math.abs(want[k] - have[k] / Math.max(1, sum));
            if (off < err) {
                err = off;
                System.arraycopy(price, 0, best, 0, 4);
            }
            // ever smaller steps: a use that is only a little dearer takes half the fields over
            double step = 1 + 0.4 * Math.pow(0.84, round);
            for (int k = 0; k < 4; k++) if (want[k] > 0) price[k] *= Math.max(1 / step, Math.min(step, Math.sqrt((want[k] + 0.03) / (have[k] / Math.max(1, sum) + 0.03))));
        }
        if (now > founded) {
            for (Unit u : more) rate(u, price, p, want, afar);
            more.sort(Comparator.<Unit>comparingDouble(u -> -u.rent).thenComparingLong(u -> u.f.id));
            order.addAll(more);
        }
        // ---- the best fields, until there is enough ----
        wanted = need(p, now);
        for (Unit u : order) {
            boolean enough = worked >= wanted || u.rent <= 0;
            if (enough && !u.f.common || u.core < 2) continue;
            Use k = u.of;
            if (u.f.common) k = k == Use.ORCHARD ? k : Use.MEADOW;
            else {
                worked += u.free * S * S;
                share[k.ordinal()] += u.free * S * S;
                if (k == Use.ARABLE && SettlementIndex.unit(SettlementIndex.mix(u.f.id, 3, 4)) < 0.14) k = Use.FALLOW;
            }
            // common grazing lies open: on the steppe and savanna all but a fold or two, elsewhere far out
            if (k == Use.PASTURE && !u.f.common && (p.palette.tradition() == Tradition.STEPPE || p.palette.tradition() == Tradition.SAVANNA
                    ? SettlementIndex.unit(SettlementIndex.mix(u.f.id, 5, 6)) > 0.1 || u.cost > 0.5 * most : u.cost > 0.72 * most)) open.add(u.f.id);
            uses.put(u.f.id, k);
        }
        for (int i = 0; i < of.length; i++) if (of[i] != null && uses.containsKey(of[i].f.id)) use[i] = (byte) (1 + uses.get(of[i].f.id).ordinal());
        for (int k = 0; k < share.length; k++) share[k] /= Math.max(1, worked);
        double far = 0;
        for (int i = 0; i < use.length; i++) if (use[i] != 0) far = Math.max(far, Math.hypot((x0 + i % w + 0.5) * S - p.centreX, (z0 + i / w + 0.5) * S - p.centreZ));
        p.radius = (int) far;
        walk.settle();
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

    /** 0 to 1: how wet a cell lies, by its height over a river near it. */
    private float low(int cell) {
        int n = walk.n, x = cell % n, z = cell / n;
        float best = 0, g = walk.ground(cell);
        for (int dz = -5; dz <= 5; dz++)
            for (int dx = -5; dx <= 5; dx++) {
                int a = x + dx, b = z + dz;
                if (a < 0 || b < 0 || a >= n || b >= n || walk.water(b * n + a) == Country.DRY) continue;
                double up = Math.max(0, g - walk.ground(b * n + a) - 2), d = Math.hypot(dx, dz);
                best = (float) Math.max(best, (1 - d / 6.5) * Math.max(0, 1 - up / 5));
            }
        return best;
    }

    /** The best use of a field and what it brings. */
    private static void rate(Unit u, double[] price, SettlementPlan p, double[] want, double most) {
        Tradition t = p.palette.tradition();
        boolean steps = t == Tradition.WET_HILLS || t == Tradition.COAST || t == Tradition.TROPICS || t == Tradition.HIGHLAND;   // terraces
        double s = u.steep, water = p.hi < 0.4 ? 0.12 + 0.88 * Math.min(1, u.low * 1.8) : 1;   // dry country lives from its river
        double[] suit = {(1 - SiteClimate.smooth((float) s, steps ? 0.3f : 0.14f, steps ? 0.6f : 0.36f)) * (1 - 0.55 * u.low * (p.hi < 0.4 ? 0 : 1)) * water,
                1 - SiteClimate.smooth((float) s, 0.4f, 0.75f), (0.5 + 0.5 * u.low) * (1 - SiteClimate.smooth((float) s, 0.2f, 0.45f)) * water,
                (1 - SiteClimate.smooth((float) s, 0.35f, 0.6f)) * (0.85 + 0.15 * Math.min(1, s / 0.15)) * water};
        double[] reach = {0.85, 1.15, 1, 0.55};
        // good and poor soil lie in patches of some 100 to 300 blocks; poor soil still carries grass
        double good = 0.65 * u.good + 0.35 * SettlementIndex.unit(SettlementIndex.mix(u.f.id, 1, 2));
        double[] soil = {0.45 + 1.1 * good, 0.8 + 0.4 * good, 0.75 + 0.5 * good, 0.55 + 0.9 * good};
        u.rent = -1;
        for (int k = 0; k < 4; k++) {
            if (want[k] <= 0) continue;
            double r = price[k] * suit[k] * (1 - u.cost / (most * reach[k])) * (2 * u.dry - 1) * soil[k];
            if (r > u.rent) {
                u.rent = r;
                u.of = Use.values()[k];
            }
        }
        if (u.of == null) u.of = Use.PASTURE;
    }

    /** Ploughland, pasture, meadow and orchard as the region has them. */
    private static double[] mix(SettlementPlan p) {
        double[] m = p.settlement.livelihood() == Livelihood.FISHING ? new double[]{0.15, 0.35, 0.5, 0} : p.settlement.livelihood() == Livelihood.HERDING ? new double[]{0.2, 0.42, 0.38, 0} : switch (p.palette.tradition()) {
            case COAST -> new double[]{0.38, 0.2, 0.12, 0.3};
            case INLAND -> new double[]{0.56, 0.2, 0.15, 0.09};
            case WET_HILLS -> new double[]{0.42, 0.24, 0.2, 0.14};
            case STEPPE -> new double[]{0.48, 0.38, 0.14, 0};
            case BOREAL -> new double[]{0.4, 0.25, 0.35, 0};
            case NORTH_COAST -> new double[]{0.3, 0.35, 0.35, 0};
            case HIGHLAND -> new double[]{0.32, 0.43, 0.25, 0};
            case DESERT -> new double[]{0.62, 0.13, 0, 0.25};
            case SAVANNA -> new double[]{0.52, 0.4, 0.04, 0.04};
            default -> new double[]{0.6, 0.1, 0.1, 0.2};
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
            case HIGHLAND -> 0.9;
            case BOREAL, NORTH_COAST -> 0.85;
            case DESERT -> 0.6;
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
