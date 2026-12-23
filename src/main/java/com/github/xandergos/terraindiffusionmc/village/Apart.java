package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * What belongs to a place and stands a little apart from its houses: the burial ground at its edge, a chapel on the hill
 * above it, what is left of an older church out in the fields, and the small chapel on the quay of a harbour town. They
 * find their ground once, at the moment when all the place was founded with stands, like the light of a port; only the
 * chapel on the quay comes early. The only calls are in {@link PlanGrowth#grow}; without them a place has none of them.
 *
 * <p>How often each comes, from how many houses on and how far out are choices of the mod.
 */
final class Apart {
    /** Blocks on foot beyond the outer houses: the farthest a hill chapel lies, the nearest and the farthest an old church does. */
    private static final int HILL = 60, NEAR = 24, FAR = 100;
    /** Blocks from a well within which nobody is buried. */
    static final int WELL = 24;

    private final PlanGrowth r;
    private final Terrain t;
    private final Layout l;
    /** The way on foot from the middle to the outer houses. */
    private final double edge;

    private Apart(PlanGrowth r) {
        this.r = r;
        t = r.t;
        l = r.l;
        edge = r.edge();
    }

    /** Whether a building stands apart: it says nothing about how far the houses reach. */
    static boolean of(BuildingType b) {
        return b == BuildingType.BURIAL_GROUND || b == BuildingType.HILL_CHAPEL || b == BuildingType.OLD_CHURCH;
    }

    /** Whether a well can be dug there: not beside graves. */
    static boolean clean(List<Plot> plots, int x, int z) {
        for (Plot q : plots) if (!q.gone && q.type == BuildingType.BURIAL_GROUND && x > q.minX - WELL && x < q.minX + q.sizeX() + WELL && z > q.minZ - WELL && z < q.minZ + q.sizeZ() + WELL) return false;
        return true;
    }

    /** Whether a harbour town has a small chapel on its quay; built early on, before the rows there close. */
    static boolean quayChapel(PlanGrowth r) {
        return r.founded() >= 16 && u(r, 1) < 0.4;
    }

    static void place(PlanGrowth r, int k) {
        Apart a = new Apart(r);
        int n = r.founded();
        r.begin(31);
        if (n >= 14 && !a.graves(n, k)) r.p.notes.add("no place for BURIAL_GROUND");
        boolean hill = n >= 8 && a.u(2) < 1 / 3.0 && a.hill(n);
        boolean dry = r.tr == Tradition.DESERT || r.tr == Tradition.SAVANNA;
        if (!hill && n >= 20 && a.u(3) < (dry ? 1 / 18.0 : 1 / 6.0)) a.old();
    }

    private double u(int salt) {
        return u(r, salt);
    }

    private static double u(PlanGrowth r, int salt) {
        return SettlementIndex.unit(SettlementIndex.mix(r.s.seed() ^ 0x4A71L, salt, 5));
    }

    /**
     * Beside a lane at the edge, on dry ground and never by a well; the smaller yard where the larger finds no room. Where
     * every lane is built up, as in a port between the shore and the hill, a little way out with a path of its own.
     */
    private boolean graves(int n, int k) {
        int most = n < 24 ? 0 : n < 50 ? 1 : 2;
        for (int v = most; v >= 0; v--) if (r.seat(BuildingType.BURIAL_GROUND, v, k)) return true;
        for (int v = most; v >= 0; v--) {
            List<Spot> all = out(BuildingType.BURIAL_GROUND, v, 0.8 * edge, edge + HILL, 2);
            all.removeIf(s -> !r.high((int) s.at.midX(), (int) s.at.midZ()) || well(s.at));
            if (first(all)) return true;
        }
        return false;
    }

    /** Whether a well stands too near a plot. */
    private boolean well(Plot q) {
        for (Plot w : r.plots) if (!w.gone && w.type == BuildingType.WELL && !clean(List.of(q), (int) w.midX(), (int) w.midZ())) return true;
        return false;
    }

    private record Spot(Plot at, double worth) {
    }

    /** On a slope that rises by four to ten blocks behind the lane, not under the walls of the church nor on the only field. */
    private boolean hill(int n) {
        int v = u(4) < 0.6 ? 0 : 1;
        List<Spot> all = new ArrayList<>();
        for (int z = t.z0 + 30; z < t.z0 + t.h - 30; z += 4)
            for (int x = t.x0 + 30; x < t.x0 + t.w - 30; x += 4) {
                double go = r.way(x + 0.5, z + 0.5);
                if (!l.free(x, z) || go < 0.75 * edge || go > edge + HILL) continue;
                for (Direction f : Direction.Plane.HORIZONTAL) {
                    Plot q = Plot.of(BuildingType.HILL_CHAPEL, v, f, t.ground(x, z));
                    q.minX = x - q.wx(q.w / 2, 0);
                    q.minZ = z - q.wz(q.w / 2, 0);
                    double rise = rise(q);
                    if (Double.isNaN(rise) || churchNear(q)) continue;
                    double view = Trades.commanding(t, q.wx(q.w / 2, q.d - 5), q.wz(q.w / 2, q.d - 5));
                    all.add(new Spot(q, view + 0.5 * Math.min(1, (rise - 3) / 4) - 0.6 * Math.max(0, go - edge) / HILL + 0.1 * SettlementIndex.unit(SettlementIndex.mix(r.s.seed(), x, z))));
                }
            }
        return first(all);
    }

    /** How far the ground at the chapel lies above the lane; NaN where a path with steps cannot climb to it, or the ground is taken or wet. */
    private double rise(Plot q) {
        int c = q.w / 2, top = q.d - 6;
        for (int lz = 0; lz < q.d; lz++)
            for (int lx = 0; lx < q.w; lx++) {
                int x = q.wx(lx, lz), z = q.wz(lx, lz);
                if (!l.free(x, z) || t.wet(x, z)) return Double.NaN;
            }
        double low = 0, high = 0;
        for (int a = -2; a <= 2; a++) {
            low += t.ground(q.wx(c + a, 0), q.wz(c + a, 0)) / 5.0;
            high += t.ground(q.wx(c + a, top), q.wz(c + a, top)) / 5.0;
        }
        if (Math.abs(low - q.gy) > 1 || high - low < 4 || high - low > 10) return Double.NaN;
        for (int lz = 1; lz < q.d; lz++) if (Math.abs(t.ground(q.wx(c, lz), q.wz(c, lz)) - t.ground(q.wx(c, lz - 1), q.wz(c, lz - 1))) > 2) return Double.NaN;
        return high - low;
    }

    private boolean churchNear(Plot q) {
        for (Plot o : r.plots) if (!o.gone && (o.type == BuildingType.CHURCH || o.type == BuildingType.TOWN_CHURCH || o.type == BuildingType.MINSTER || o.type == BuildingType.CHAPEL) && Math.hypot(o.midX() - q.midX(), o.midZ() - q.midZ()) < 45) return true;
        return false;
    }

    /** On level ground out in the fields, with a footpath of its own. */
    private void old() {
        first(out(BuildingType.OLD_CHURCH, r.founded() >= 40 && u(5) < 0.6 ? 1 : 0, edge + NEAR, edge + FAR, 1));
    }

    /** Free ground no more than {@code most} blocks uneven, {@code from} to {@code to} blocks on foot from the middle, seen from afar rather than hidden. */
    private List<Spot> out(BuildingType b, int v, double from, double to, int most) {
        List<Spot> all = new ArrayList<>();
        for (int z = t.z0 + 30; z < t.z0 + t.h - 30; z += 5)
            for (int x = t.x0 + 30; x < t.x0 + t.w - 30; x += 5) {
                double go = r.way(x + 0.5, z + 0.5);
                if (!l.free(x, z) || go < from || go > to) continue;
                double[] road = r.nearest(x, z);
                Direction f = Things.dir(Math.atan2((road == null ? r.p.centreZ : road[1]) - z, (road == null ? r.p.centreX : road[0]) - x));
                Plot q = Plot.of(b, v, f, t.ground(x, z));
                q.minX = x - q.wx(q.w / 2, q.d / 2);
                q.minZ = z - q.wz(q.w / 2, q.d / 2);
                if (!r.level(q, most)) continue;
                all.add(new Spot(q, 0.6 * Trades.commanding(t, x, z) + 0.5 * SettlementIndex.unit(SettlementIndex.mix(r.s.seed() ^ 77, x, z))));
            }
        return all;
    }

    /** Builds on the best spot to which a path can be laid. */
    private boolean first(List<Spot> all) {
        all.sort(Comparator.comparingDouble(s -> -s.worth));
        List<Plot> seen = new ArrayList<>();
        for (Spot s : all) {
            boolean again = false;
            for (Plot q : seen) if (Math.hypot(q.midX() - s.at.midX(), q.midZ() - s.at.midZ()) < 14) again = true;
            if (again) continue;
            if (seen.size() >= 8) return false;
            seen.add(s.at);
            if (r.withPath(s.at)) return true;
        }
        return false;
    }

    /** The large tree beside a hill chapel. */
    static void tree(PlanFurniture f) {
        if (f.tr == Tradition.NORTH_COAST) return;   // the wind leaves none
        for (Plot q : f.plots) {
            if (q.gone || q.type != BuildingType.HILL_CHAPEL) continue;
            for (int[] c : BuildingCatalogue.places(q.site(f.t, f.p.palette, f.count()))) {
                if (c[3] != BuildingCatalogue.PLACE_TREE) continue;
                int x = q.wx(c[0], c[2]), z = q.wz(c[0], c[2]);
                Things.Tree k = Things.treeOf(f.pal, true, SettlementIndex.unit(SettlementIndex.mix(q.seed, 5, 9)));
                if (k == Things.Tree.NONE || !f.l.free(x, z) || f.l.taken(x, z) || !f.l.alone(x, z)) continue;
                Things.tree(f.l, x, z, f.t.ground(x, z), k, Things.Age.OLD, Things.Use.YARD, SettlementIndex.mix(q.seed, x, z));
            }
        }
    }
}
