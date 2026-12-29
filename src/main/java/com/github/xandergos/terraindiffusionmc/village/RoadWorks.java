package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Builds the routed roads of one tile: bridges and causeways first, then the carriageway, then what stands along it.
 *
 * <p>What a place on a road looks like is decided by its distance along the link alone (and by the country there), so a
 * wall or an avenue runs on in the next tile. Houses, farms, inns and chapels stand at hashed distances; those tried in one
 * tile lie wholly in it.
 */
final class RoadWorks {
    /** Buildings and things keep this far from the tile's edges (the outermost chunks have a version of their own). */
    private static final int KEEP = 19;
    /** Length of the stretches along which the sides of a road stay the same. */
    private static final double STRETCH = 84;

    enum Edge { NONE, WALL, BROKEN, HEDGE, FENCE, TREES, DITCH }

    /** What waits at a distance along a link. */
    record Stop(double arc, BuildingType type, int side, long seed) {
    }

    private final RoadTile tile;
    private final Terrain t;
    private final List<RoadTile.Way> ways;
    private final boolean keep;
    final Layout l;
    private final Palette[] pals;
    private final Paving.Stones[] stones;

    /** {@code keep}: buildings, animals and notes are entered in the tile. */
    RoadWorks(RoadTile tile, Terrain t, List<RoadTile.Way> ways, boolean keep) {
        this.tile = tile;
        this.t = t;
        this.ways = ways;
        this.keep = keep;
        this.l = new Layout(t);
        if (t.marsh == null) {
            boolean[] m = new boolean[t.w * t.h];
            for (int i = 0; i < m.length; i++) m[i] = SettlementPlanner.marsh(t.biome[i]);
            t.marsh = m;
        }
        pals = new Palette[ways.size()];
        stones = new Paving.Stones[ways.size()];
        for (int i = 0; i < pals.length; i++) {
            pals[i] = palette(ways.get(i));
            stones[i] = Paving.Stones.of(pals[i]);
        }
    }

    private Palette palette(RoadTile.Way w) {
        RoadNetwork.Link k = w.pass.link();
        RoadTile.End e = w.pass.in.edge >= 0 ? w.pass.in : w.pass.out;
        double m = 30.0 / SettlementIndex.scale();
        float[] c = SiteClimate.at(e.x, e.z, SettlementIndex.coarseBlocks());
        int i = t.near((int) Math.floor(e.x), (int) Math.floor(e.z));
        return Things.works(Palette.of(TDBiome.byId(t.biome[i] & 0x3FFF), k.tAnn, c != null ? k.tAnn + c[2] : k.tAnn + 9, k.hi,
                (float) SettlementIndex.unit(SettlementIndex.mix(k.key, 21, 4)), RockCountry.around(e.x * m, e.z * m), t.seaDistance()[i] < 180));
    }

    Overlay.Baked run() {
        if (!ways.isEmpty()) l.sill = pals[0].arid() ? Things.s(Blocks.MUD_BRICK_SLAB) : stones[0].settSlab();
        l.alike = true;
        for (RoadTile.Way w : ways) crossWater(w);
        for (RoadTile.Way w : ways) surface(w);
        l.smooth(24);
        l.even();
        for (RoadTile.Way w : ways) gaps(w);
        for (RoadTile.Way w : ways) for (int e = 0; e < 2; e++) if (e == 0 ? w.shore0 : w.shore1) landing(w, e);
        for (RoadTile.Way w : ways) stops(w);
        crossroads();
        for (RoadTile.Way w : ways) junction(w);
        for (RoadTile.Way w : ways) things(w);
        for (RoadTile.Way w : ways) ditches(w);
        for (RoadTile.Way w : ways) sides(w);
        for (RoadTile.Way w : ways) Paving.rows(l, w.r, w.order + 1, Layout.STREET, pals[w.order].arid() ? Things.s(Blocks.MUD_BRICK_SLAB) : stones[w.order].settSlab());
        if (!ways.isEmpty()) Paving.sills(l, pals[ways.get(0).order].arid() ? Things.s(Blocks.MUD_BRICK_SLAB) : stones[ways.get(0).order].settSlab());
        boolean[] main = new boolean[ways.size() + 1];
        for (RoadTile.Way w : ways) main[w.order + 1] = w.cls() <= RoadNetwork.TRUNK;
        Earthworks.run(l, ways.isEmpty() ? null : pals[0], tile.x0 * 31L + tile.z0, false, false, main);
        waysOut();
        for (RoadTile.Way w : ways) if (w.cls() <= RoadNetwork.ROAD) l.carts(w.r);
        l.emit();
        return l.o.bake();
    }

    private static double u(long seed, long a, long b) {
        return SettlementIndex.unit(SettlementIndex.mix(seed, a, b));
    }

    // ================================================================================================= carriageway

    private void crossWater(RoadTile.Way w) {
        Palette pal = pals[w.order];
        RoadNetwork.Link k = w.pass.link();
        int wi = w.cls() == RoadNetwork.HIGHWAY ? 3 : w.cls() == RoadNetwork.TRUNK ? 2 : 1;
        double wealth = Math.max(w.cls() == RoadNetwork.HIGHWAY ? 0.6 : w.cls() == RoadNetwork.TRUNK ? 0.35 : 0, Math.min(1, (k.a.buildings() + k.b.buildings()) / 60.0));
        Tradition tr = pal.tradition();
        boolean stone = !(tr == Tradition.BOREAL || tr == Tradition.TROPICS || w.cls() == RoadNetwork.PATH && u(k.key, 5, 1) < 0.6);
        for (int e = 0; e < 2; e++) {
            RoadTile.End end = e == 0 ? w.in : w.out;
            if (end == null || end.wet == 0) continue;
            double y1 = w.r.y[e == 0 ? 0 : w.r.n - 1];
            int len = end.wet;
            Bridges.causeway(l, (int) Math.floor(end.x), (int) Math.floor(end.z), end.edge == 0 ? 1 : end.edge == 1 ? -1 : 0, end.edge == 2 ? 1 : end.edge == 3 ? -1 : 0, len,
                    q -> (int) Math.round(2 * (end.own + (y1 - end.own) * q / len + (end.y - end.own) * Math.max(0, 1 - q / 10.0))), wi, stone, pal, k.key);
        }
        Bridges.boards(l, w.r, wi, stone, pal, k.key);
        for (Route.Span sp : w.r.spans) {
            Bridges.Job job = new Bridges.Job(pal, 2 * wi + 1, w.cls() == RoadNetwork.PATH, w.cls() <= RoadNetwork.TRUNK, wealth, SettlementIndex.mix(k.key, sp.cross(), sp.from()));
            String s = Bridges.build(l, w.r, sp, job) + " " + sp.length();
            if (keep) tile.bridges.add(s + " at " + (sp.alongX() ? (sp.from() + sp.to()) / 2 + "," + sp.cross() : sp.cross() + "," + (sp.from() + sp.to()) / 2));
        }
    }

    /** Where a way comes to another one's deck from the side, the rail lets it through. */
    private void gaps(RoadTile.Way w) {
        for (int i = 0; i < w.r.n; i++) {
            int cx = (int) Math.floor(w.r.x[i]), cz = (int) Math.floor(w.r.z[i]);
            for (int z = cz - 1; z <= cz + 1; z++)
                for (int x = cx - 1; x <= cx + 1; x++) {
                    if (!t.in(x, z) || l.at(x, z) != Layout.BRIDGE || Math.hypot(x + 0.5 - w.r.x[i], z + 0.5 - w.r.z[i]) > 0.9) continue;
                    int y = l.lv[t.i(x, z)] + 1 >> 1;
                    BlockState b = l.o.get(x, y, z);
                    if (b != null && (b.getBlock() instanceof WallBlock || b.getBlock() instanceof FenceBlock)) l.o.set(x, y, z, Overlay.AIR);
                }
        }
    }

    /** What a road is made of at a distance along its link: better near towns, and in stretches where somebody took care of it. */
    static Paving.Kind kind(RoadNetwork.Link k, double arc) {
        double da = arc, db = k.length() - arc, d = Math.min(da, db);
        int n = da < db ? k.a.buildings() : k.b.buildings();
        double care = u(k.key, (long) Math.floor(arc / 130), 77);
        return switch (k.cls) {
            case RoadNetwork.HIGHWAY -> d < 40 + 3.0 * n ? Paving.Kind.COURSES : care < 0.22 ? Paving.Kind.GRAVEL : Paving.Kind.COBBLES;   // patched far out
            case RoadNetwork.TRUNK -> d < 30 + 2.0 * n ? Paving.Kind.COBBLES : care < 0.18 ? Paving.Kind.COBBLES : Paving.Kind.GRAVEL;
            case RoadNetwork.ROAD -> n >= 14 && d < 20 + 1.5 * n || care < 0.22 ? Paving.Kind.GRAVEL : Paving.Kind.EARTH;
            default -> Paving.Kind.TRAIL;
        };
    }

    private void surface(RoadTile.Way w) {
        RoadNetwork.Link k = w.pass.link();
        double damp = Math.max(0, Math.min(1, (k.hi - 0.4) / 0.9));
        if (w.cls() >= RoadNetwork.ROAD) w.r.loosen(k.key, w.cls() == RoadNetwork.PATH ? 0.5 : 0.7, w.in != null && w.in.edge < 0, w.out != null && w.out.edge < 0);
        else w.r.broaden();
        for (int i = 0; i < w.r.n; ) {
            Paving.Kind q = kind(k, w.arcAt(i));
            int j = i;
            while (j + 1 < w.r.n && kind(k, w.arcAt(j + 1)) == q) j++;
            Paving.way(l, w.r, new Paving.Style(q, w.r.p.half, q.ordinal() <= Paving.Kind.COBBLES.ordinal(), false, w.cls() == RoadNetwork.HIGHWAY ? 0.5 : 0.7, damp, stones[w.order], pals[w.order], k.key), Math.max(0, i - 1), j, Layout.STREET, w.order + 1);
            i = j + 1;
        }
    }

    // ================================================================================================= stops

    /** Whether that end of a road is a monastery or a castle: nobody else lives near one. */
    private static boolean alone(SettlementIndex.Settlement s) {
        return MonasteryRoads.is(s) || CastleRoads.is(s);
    }

    /** Houses and inns along a link, by distance from its first settlement. */
    static List<Stop> stops(RoadNetwork.Link k) {
        List<Stop> out = new ArrayList<>();
        double len = k.length();
        if (k.cls != RoadNetwork.PATH) {
            // inns: a day's stage in the scale of the settlements
            int n = (int) Math.round(len / 1250 + u(k.key, 1, 90) * 0.6 - 0.3);
            for (int i = 1; i <= n; i++) out.add(new Stop(len * (i + (u(k.key, i, 91) - 0.5) * 0.3) / (n + 1), BuildingType.INN, (int) (SettlementIndex.mix(k.key, i, 92) & 1) * 2 - 1, SettlementIndex.mix(k.key, i, 93)));
        }
        double gap = k.cls == RoadNetwork.PATH ? 260 : 210;
        for (int i = 0; i * gap < len; i++) {
            double arc = (i + 0.15 + 0.7 * u(k.key, i, 94)) * gap, d = Math.min(arc, len - arc);
            if (d < 36 || u(k.key, i, 95) > (d < 300 ? 0.68 : 0.45)) continue;
            if (arc < 300 && alone(k.a) || len - arc < 300 && alone(k.b)) continue;
            boolean close = false;
            for (Stop s : out) if (Math.abs(s.arc - arc) < 90) close = true;
            if (close) continue;
            double q = u(k.key, i, 96);
            BuildingType b = k.cls == RoadNetwork.PATH
                    ? q < 0.35 ? BuildingType.CROFT : q < 0.6 ? BuildingType.HUT : q < 0.82 ? BuildingType.COTTAGE : BuildingType.WAYSIDE_CHAPEL
                    : q < 0.36 ? BuildingType.FARMHOUSE : q < 0.6 ? BuildingType.HOUSE : q < 0.74 ? BuildingType.COTTAGE : q < 0.86 ? BuildingType.WAYSIDE_CHAPEL : q < 0.93 ? BuildingType.SMITHY : BuildingType.CROFT;
            out.add(new Stop(arc, b, (int) (SettlementIndex.mix(k.key, i, 97) & 1) * 2 - 1, SettlementIndex.mix(k.key, i, 98)));
        }
        return out;
    }

    /** The size of what stands by a road: the busier the road, the larger. */
    private static int size(BuildingType b, int cls, long h) {
        double die = SettlementIndex.unit(SettlementIndex.mix(h, 7, 19));
        if (b == BuildingType.WAYSIDE_CHAPEL) return (int) (die * b.variants());
        return b.sizeFor(cls == RoadNetwork.HIGHWAY ? 0.8 : cls == RoadNetwork.TRUNK ? 0.6 : cls == RoadNetwork.ROAD ? 0.35 : 0.15, die);
    }

    private void stops(RoadTile.Way w) {
        for (Route.Span sp : w.r.spans) {
            // toll houses at the big bridges
            long h = SettlementIndex.mix(w.pass.link().key, sp.cross(), sp.to());
            if (w.cls() == RoadNetwork.PATH || sp.length() < 22 || SettlementIndex.unit(h) > 0.6) continue;
            boolean put = false;
            for (int i = sp.i1() + 6; i < Math.min(w.r.n - 4, sp.i1() + 26) && !put; i += 3) put = beside(w, i, 1, BuildingType.TOLL_HOUSE, size(BuildingType.TOLL_HOUSE, w.cls(), h), 2, h) != null || beside(w, i, -1, BuildingType.TOLL_HOUSE, size(BuildingType.TOLL_HOUSE, w.cls(), h), 2, h) != null;
        }
        for (Stop s : stops(w.pass.link())) {
            if (s.arc < w.pass.arc0 || s.arc >= w.pass.arc1) continue;
            int at = (int) Math.round((s.arc - w.arc) / w.rate / Math.max(1e-6, w.r.length()) * (w.r.n - 1));
            if (at < 0 || at >= w.r.n) continue;
            Plot q = null;
            for (int k = 0; k < 14 && q == null; k++) {
                int i = at + ((k & 1) == 0 ? k : -k - 1) * 3;
                if (i < 4 || i >= w.r.n - 4) continue;
                int v = size(s.type, w.cls(), s.seed);
                int set = s.type == BuildingType.INN && w.cls() <= RoadNetwork.TRUNK ? 7 : s.type == BuildingType.INN || s.type == BuildingType.SMITHY ? 4 : s.type == BuildingType.WAYSIDE_CHAPEL ? 2 : 3 + (int) (s.seed >>> 12 & 1);
                q = beside(w, i, s.side, s.type, v, set, s.seed);
                if (q == null) q = beside(w, i, -s.side, s.type, v, set, s.seed);
                if (q != null) grounds(w, i, q, s);
            }
            if (q == null && keep) tile.notes.add("no place for " + s.type);
        }
    }

    /** What belongs to a lone building: barn, pen, fields, a tree, a well. */
    private void grounds(RoadTile.Way w, int i, Plot q, Stop s) {
        Palette pal = pals[w.order];
        Direction al = q.facing.getClockWise();
        long h = s.seed;
        int side = (h & 1) == 0 ? 1 : -1;
        switch (s.type) {
            case FARMHOUSE -> {
                Plot b = next(w, q, side, BuildingType.BARN, 0, 4, h + 1);
                if (b == null) b = next(w, q, side = -side, BuildingType.BARN, 0, 4, h + 1);
                field(w, q, -side, 3, 16 + (int) (h >>> 5 & 7), 14 + (int) (h >>> 9 & 7), h, false);
                if (b != null) field(w, b, side, 3, 14 + (int) (h >>> 13 & 7), 14 + (int) (h >>> 17 & 7), h + 3, (h >>> 21 & 1) == 0);
            }
            case CROFT -> field(w, q, side, 2, 12 + (int) (h >>> 5 & 3), 11 + (int) (h >>> 9 & 3), h, false);
            case HUT -> field(w, q, side, 2, 11, 10, h, true);
            case INN -> {
                Plot b = next(w, q, side, BuildingType.STABLE, 0, 4, h + 1);
                if (b == null) next(w, q, -side, BuildingType.STABLE, 0, 4, h + 1);
            }
            case COTTAGE, HOUSE -> {
                if ((h >>> 30 & 1) == 0) field(w, q, side, 2, 10, 10, h, false);
            }
            default -> {
            }
        }
        // an old tree by the corner
        for (int k = 3; k < 8; k++) {
            int e = (h >>> 33 & 1) == 0 ? -k : q.w + k - 1, x = q.wx(e, 2), z = q.wz(e, 2);
            if (!l.free(x, z) || l.taken(x, z) || !l.free(x + 1, z + 1) || !inner(x, z, 26)) continue;
            Things.tree(l, x, z, t.ground(x, z), Things.treeOf(pal, false, SettlementIndex.unit(SettlementIndex.mix(h, 3, 239))), (h >>> 34 & 1) == 0 ? Things.Age.OLD : Things.Age.GROWN, Things.Use.YARD, h);
            break;
        }
    }

    private boolean inner(int x, int z, int d) {
        return x >= t.x0 + d && z >= t.z0 + d && x < t.x0 + t.w - d && z < t.z0 + t.h - d;
    }

    /** A building with its front to the road near sample {@code i}, {@code set} rows back; null where it does not fit. */
    private Plot beside(RoadTile.Way w, int i, int side, BuildingType b, int v, int set, long seed) {
        if (w.r.spanAt(i) != null) return null;
        Route r = w.r;
        Direction tv = Things.dir(r.heading(i)), out = side > 0 ? tv.getClockWise() : tv.getCounterClockWise();
        boolean ax = tv.getAxis() == Direction.Axis.X;
        int sg = tv.getAxisDirection().getStep(), os = out.getAxisDirection().getStep(), wd = b.width(v), d = b.depth(v);
        int mid = (int) Math.floor(ax ? r.x[i] : r.z[i]), p0 = mid - sg * (wd / 2), j = i;
        while (j > 0 && ((int) Math.floor(ax ? r.x[j] : r.z[j]) - p0) * sg > 0) j--;
        int[] edge = new int[wd], lev = new int[wd];
        int hi = Integer.MIN_VALUE, lo = Integer.MAX_VALUE;
        for (int k = 0; k < wd; k++) {
            int q = p0 + sg * k;
            while (j < r.n && (q - (int) Math.floor(ax ? r.x[j] : r.z[j])) * sg > 0) j++;
            if (j >= r.n || Math.abs((int) Math.floor(ax ? r.x[j] : r.z[j]) - q) > 1) return null;
            int e = (int) Math.floor(ax ? r.z[j] : r.x[j]), m = 0;
            while (m < 9 && l.walkable(ax ? q : e, ax ? e : q)) {
                e += os;
                m++;
            }
            if (m == 0 || m == 9) return null;
            edge[k] = e;
            lev[k] = l.lv[t.near(ax ? q : e - os, ax ? e - os : q)];
            hi = Math.max(hi, e * os);
            lo = Math.min(lo, e * os);
        }
        if (hi - lo > 9) return null;
        int front = (hi + set) * os;
        Plot q = Plot.of(b, v, out.getOpposite(), 0);
        int pa = Math.min(p0, p0 + sg * (wd - 1)), fa = os > 0 ? front : front - d + 1;
        q.minX = ax ? pa : fa;
        q.minZ = ax ? fa : pa;
        q.seed = seed;
        int door = lev[wd / 2] / 2, room = (front - edge[wd / 2]) * os;
        if (!settle(q, door, Math.max(1, room / 2))) return null;
        q.enter = enter(q, pals[w.order]);
        // forecourt: a way to the door; around it paved ground that wears off towards its edge, trodden earth on a farm, grass at a house
        boolean court = b == BuildingType.INN || b == BuildingType.SMITHY || b == BuildingType.TOLL_HOUSE, farm = b == BuildingType.FARMHOUSE || b == BuildingType.CROFT || b == BuildingType.HUT;
        int gate = (ax ? q.wx(q.enter, 0) : q.wz(q.enter, 0)) - p0;
        gate *= sg;
        for (int k = 0; k < wd; k++) {
            boolean open = court || Math.abs(k - gate) <= 1;
            for (int c = 1; c < 3 && open; c++) {   // no strip of grass between the road and the court
                int e = edge[k] - os * c, pc = p0 + sg * k, i1 = t.near(ax ? pc : e, ax ? e : pc);
                if (l.kind[i1] == Layout.STREET && l.top[i1] != null && l.top[i1].is(Blocks.GRASS_BLOCK)) l.top[i1] = Things.s(Blocks.GRAVEL);
            }
            for (int e = edge[k], c = 1; (front - e) * os > 0; e += os, c++) {
                int pc = p0 + sg * k, x = ax ? pc : e, z = ax ? e : pc;
                if (l.at(x, z) != Layout.NONE) continue;
                int off = lev[k] - 2 * q.gy, lv = 2 * q.gy + Integer.signum(off) * Math.max(0, Math.abs(off) - c);   // half steps along the road, level before the house
                boolean way = Math.abs(k - gate) <= 1;
                if (court || way) {
                    double worn = Layout.noise(x, z, 3.5, seed), rim = Math.min(k, wd - 1 - k) + 2.4 * Layout.noise(x, z, 2.6, seed + 1);
                    l.claim(x, z, Layout.KERB, lv, w.order + 1);
                    BlockState top = way || rim > 1.6 && worn > 0.42 ? stones[w.order].sett() : rim > 1.1 ? Things.s(Blocks.GRAVEL) : Things.s(Blocks.COARSE_DIRT);
                    l.surface(x, z, top, stones[w.order].settSlab(), Things.s(Blocks.DIRT));
                } else {
                    l.claim(x, z, Layout.YARD, lv & ~1, 1000);
                    l.surface(x, z, farm ? trodden(x, z, Math.abs(k - gate) - 1.6, seed) : Things.s(Blocks.GRASS_BLOCK), null, Things.s(Blocks.DIRT));
                }
            }
        }
        apron(q, w, court ? 2 : farm ? 1 : 0, seed);
        if (b == BuildingType.INN) {
            Direction pos = SettlementPlanner.positive(out.getClockWise());
            int left = q.enter < 6 ? q.enter + 3 : 3, right = q.enter > wd - 7 ? q.enter - 4 : wd - 4;   // neither before the door
            int hx = q.wx(left, -2), hz = q.wz(left, -2);
            if (right - left > 3 && l.walkable(hx, hz)) Things.hitching(l, hx, hz, l.y(hx, hz), pos, 2, pals[w.order]);
            hx = q.wx(right, -2);
            hz = q.wz(right, -2);
            if (l.walkable(hx, hz)) Things.trough(l, hx, hz, l.y(hx, hz), pos, 2, pals[w.order]);
        }
        return q;
    }

    /** Finds a plot's floor level near {@code want}; false where the ground is taken, wet or uneven, or water beside it stands higher. */
    private boolean settle(Plot q, int want, int slack) {
        int n = 0, water = Integer.MIN_VALUE;
        int[] hs = new int[q.w * q.d];
        for (int lz = -1; lz <= q.d; lz++)
            for (int lx = -1; lx <= q.w; lx++) {
                int x = q.wx(lx, lz), z = q.wz(lx, lz);
                boolean in = lx >= 0 && lz >= 0 && lx < q.w && lz < q.d;
                if (!inner(x, z, KEEP) || in && !l.free(x, z) || !in && lz >= 0 && l.at(x, z) == Layout.PLOT) return false;
                if (in) hs[n++] = t.ground(x, z);
                else if (t.wet(x, z)) water = Math.max(water, t.wy[t.i(x, z)]);
            }
        java.util.Arrays.sort(hs);
        q.gy = Math.max(want - slack, Math.min(want + slack, hs[n / 2]));
        return hs[n - 1] - q.gy <= 5 && q.gy - hs[0] <= 4 && water <= q.gy;
    }

    /** Takes the plot; returns the column of its main door, counted along the front. */
    private int enter(Plot q, Palette pal) {
        for (int lz = 0; lz < q.d; lz++)
            for (int lx = 0; lx < q.w; lx++) l.claim(q.wx(lx, lz), q.wz(lx, lz), Layout.PLOT, 2 * q.gy, 1000);
        BuildingSite b = q.site(t, pal, 5);
        if (keep) tile.sites.add(b);
        int main = q.w / 2, best = Integer.MAX_VALUE;
        for (int[] d : BuildingCatalogue.doors(b)) {
            for (int k = 0; k < 4; k++) l.take(b.worldX(d[0], d[1] - k), b.worldZ(d[0], d[1] - k));
            int far = 8 * d[1] + Math.abs(2 * d[0] - q.w) + (d[2] != BuildingCatalogue.DOOR_FRONT ? 1000 : 0);
            if (far < best) {
                best = far;
                main = d[0];
            }
        }
        return main;
    }

    /** The strip under the eaves goes with the yard before it: 0 grass with a way to the door, 1 trodden earth, 2 flagstones. */
    private void apron(Plot q, RoadTile.Way w, int kind, long seed) {
        if (q.type.ownGround()) return;
        for (int lz = 0; lz < Math.min(q.d, q.type.frontWall); lz++)
            for (int lx = 0; lx < q.w; lx++) {
                int x = q.wx(lx, lz), z = q.wz(lx, lz);
                boolean way = Math.abs(lx - q.enter) <= 1;
                BlockState top = kind == 2 ? stones[w.order].flag() : kind == 0 && way ? stones[w.order].sett() : kind == 1 ? trodden(x, z, Math.abs(lx - q.enter) - 2.6, seed) : null;
                if (top != null && l.at(x, z) == Layout.PLOT) l.o.column(x, z, q.gy, top, pals[w.order].rubble(), -1);
            }
    }

    /** Ground of a farm's yard, {@code d} columns away from where people walk: bare earth that turns into grass, in patches. */
    private static BlockState trodden(int x, int z, double d, long seed) {
        double v = d / 3 + 1.5 * (Layout.noise(x, z, 4, seed + 2) - 0.5);
        return Things.s(v < 0.12 ? Layout.noise(x, z, 2.7, seed + 3) < 0.4 ? Blocks.GRAVEL : Blocks.COARSE_DIRT : v < 0.42 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK);
    }

    /** A second building beside the first, {@code gap} columns away on its right (side 1) or left. */
    private Plot next(RoadTile.Way w, Plot a, int side, BuildingType b, int v, int gap, long seed) {
        Plot q = Plot.of(b, v, a.facing, 0);
        int lx = side > 0 ? a.w + gap : -gap - q.w, x0 = a.wx(lx, 0), z0 = a.wz(lx, 0), x1 = a.wx(lx + q.w - 1, q.d - 1), z1 = a.wz(lx + q.w - 1, q.d - 1);
        q.minX = Math.min(x0, x1);
        q.minZ = Math.min(z0, z1);
        q.seed = seed;
        if (!settle(q, a.gy, 2)) return null;
        q.enter = enter(q, pals[w.order]);
        apron(q, w, 1, seed);
        // the yard between them, and the way from door to door: it climbs by half steps where one house stands higher
        int to = side > 0 ? a.w + gap + q.enter : -gap - q.w + q.enter, k0 = Math.min(a.enter, to), k1 = Math.max(a.enter, to);
        for (int k = Math.min(k0 - 3, side > 0 ? 0 : -gap); k <= Math.max(k1 + 3, a.w + (side > 0 ? gap : 0) - 1); k++) {
            int c = side > 0 ? k - a.w + 1 : -k, dy = 2 * (q.gy - a.gy);
            int lv = 2 * a.gy + (c <= 0 ? 0 : Integer.signum(dy) * Math.min(Math.abs(dy), c));
            for (int lz = -5; lz < (c > 0 && c <= gap ? Math.min(a.d, q.d) : 0); lz++) {
                double d = lz < 0 ? Math.hypot(Math.max(0, Math.max(k0 - k, k - k1)), lz + 2) - 1.4 : 0.25 * lz;
                if (d < 5) yard(w, a.wx(k, lz), a.wz(k, lz), lv, d, seed);
            }
        }
        return q;
    }

    private void yard(RoadTile.Way w, int x, int z, int lv, double d, long seed) {
        BlockState s = trodden(x, z, d, seed);
        if (l.free(x, z) && Math.abs(t.ground(x, z) - (lv >> 1)) <= 3) l.claim(x, z, (lv & 1) == 0 ? Layout.YARD : Layout.KERB, lv, (lv & 1) == 0 ? 1000 : w.order + 1);
        else if (l.at(x, z) != Layout.YARD || s.is(Blocks.GRASS_BLOCK)) return;
        l.surface(x, z, s, stones[w.order].settSlab(), Things.s(Blocks.DIRT));
    }

    /** A fenced field (or a pen with sheep) beside a building, on the natural ground. */
    private void field(RoadTile.Way w, Plot a, int side, int gap, int wide, int deep, long seed, boolean pen) {
        Palette pal = pals[w.order];
        for (int try0 = 0; try0 < 3; try0++, wide -= 3, deep -= 2) {
            int from = side > 0 ? a.w + gap : -gap - wide, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            boolean ok = wide >= 7 && deep >= 7;
            for (int k = 0; k < wide && ok; k++)
                for (int lz = 0; lz < deep; lz++) {
                    int x = a.wx(from + k, lz), z = a.wz(from + k, lz);
                    if (!inner(x, z, KEEP) || !l.free(x, z) || l.taken(x, z)) {
                        ok = false;
                        break;
                    }
                    lo = Math.min(lo, t.ground(x, z));
                    hi = Math.max(hi, t.ground(x, z));
                }
            if (!ok || hi - lo > (pen ? 7 : 5)) continue;
            boolean wall = pal.tradition() == Tradition.COAST || pal.tradition() == Tradition.INLAND || pal.tradition() == Tradition.HIGHLAND || pal.tradition() == Tradition.NORTH_COAST;
            int crop = (int) (seed >>> 25 & 3), put = 0;
            for (int k = 0; k < wide; k++)
                for (int lz = 0; lz < deep; lz++) {
                    int x = a.wx(from + k, lz), z = a.wz(from + k, lz), g = t.ground(x, z);
                    boolean rim = k == 0 || lz == 0 || k == wide - 1 || lz == deep - 1;
                    l.claim(x, z, rim ? Layout.FENCE : Layout.GARDEN, 2 * g, 1000);
                    l.take(x, z);
                    long h = SettlementIndex.mix(seed, x, z);
                    if (rim) {
                        boolean gate = lz == 0 && k == wide / 2;
                        l.o.set(x, g, z, gate ? pal.fenceGate().setValue(FenceGateBlock.FACING, a.facing) : wall ? Things.wall(pal, seed, x, z) : pal.fence());
                        continue;
                    }
                    if (pen) {
                        if ((h & 7) == 0) l.o.set(x, g, z, Things.s(Blocks.SHORT_GRASS));
                        if (put < 3 && (h >>> 5 & 31) == 0) {
                            put++;
                            if (keep) tile.spawns.add(new RoadTile.Spawn(x, g, z, (seed >>> 28 & 1) == 0 ? "sheep" : "cow"));
                        }
                    } else if (lz % 6 == 5) l.o.set(x, g - 1, z, Things.s(Blocks.COARSE_DIRT));
                    else {
                        l.o.set(x, g - 1, z, Things.s(Blocks.FARMLAND).setValue(FarmlandBlock.MOISTURE, 7));
                        int strip = (lz / 6 + crop) & 3, age = 3 + (int) (h >>> 40 & 3);
                        l.o.set(x, g, z, strip == 0 || strip == 3 ? ((net.minecraft.world.level.block.CropBlock) Blocks.WHEAT).getStateForAge(age)
                                : strip == 1 ? ((net.minecraft.world.level.block.CropBlock) Blocks.POTATOES).getStateForAge(age) : ((net.minecraft.world.level.block.CropBlock) Blocks.CARROTS).getStateForAge(age));
                    }
                }
            return;
        }
    }

    // ================================================================================================= junctions

    /**
     * Where the list has a place but the ground none for a village, its roads meet all the same: at an inn where three or
     * more come together, at a chapel or a lone house where one passes through, at a farm where one ends. The spot keeps the
     * name of the place, so the signs along the roads stay true.
     */
    private void crossroads() {
        java.util.Set<Long> done = new java.util.HashSet<>();
        for (RoadTile.Way w : ways)
            for (int e = 0; e < 2; e++) {
                RoadTile.End end = e == 0 ? w.in : w.out;
                if (end == null || end.bare == null || !done.add(end.bare.id())) continue;
                List<Things.Way> all = new ArrayList<>();
                boolean big = false;
                for (RoadTile.Way o : ways)
                    for (int q = 0; q < 2; q++) {
                        RoadTile.End g = q == 0 ? o.in : o.out;
                        if (g == null || g.bare == null || g.bare.id() != end.bare.id()) continue;
                        RoadNetwork.Link k = o.pass.link();
                        all.add(to(k, q == 1, q == 0 ? 0 : k.length(), towards(o.r, q == 0 ? 0 : o.r.n - 1, q == 1)));
                        big |= o.cls() <= RoadNetwork.TRUNK;
                    }
                long h = SettlementIndex.mix(end.bare.seed(), 0xC4055, 1);
                BuildingType b = all.size() > 2 || big ? BuildingType.INN : all.size() == 1 ? BuildingType.FARMHOUSE : (h >>> 7 & 1) == 0 ? BuildingType.WAYSIDE_CHAPEL : BuildingType.HOUSE;
                Plot q = null;
                for (int k = 5; k < 46 && q == null; k += 3)
                    for (int side = -1; side <= 1 && q == null; side += 2) {
                        int i = e == 0 ? k : w.r.n - 1 - k;
                        if (i < 4 || i >= w.r.n - 4) continue;
                        q = beside(w, i, (h & 1) == 0 ? side : -side, b, b == BuildingType.WAYSIDE_CHAPEL ? (int) (h >>> 11 & 1) : size(b, w.cls(), h), b == BuildingType.INN && w.cls() <= RoadNetwork.TRUNK ? 7 : b == BuildingType.WAYSIDE_CHAPEL ? 2 : 4, h);
                        if (q != null) grounds(w, i, q, new Stop(0, b, side, h));
                    }
                if (q == null && !halt(w, e, end.bare.seed()) && keep) tile.notes.add("nothing stands at the crossroads of " + SettlementNames.of(end.bare));
                int i = e == 0 ? 0 : w.r.n - 1;
                if (all.size() > 1) post(w, i, all);
                board(w, e == 0 ? Math.min(9, w.r.n - 1) : Math.max(0, w.r.n - 10), SettlementNames.of(end.bare));
            }
    }

    /** A trough with water and a bench, under a tree if there is room for one, near an end of a road where no house stands; whether they are there. */
    private boolean halt(RoadTile.Way w, int e, long seed) {
        Palette pal = pals[w.order];
        for (int k = 3; k < 46; k += 2) {
            int i = e == 0 ? k : w.r.n - 1 - k;
            if (i < 3 || i > w.r.n - 4 || w.r.spanAt(i) != null) continue;
            double h = w.r.heading(i);
            Direction al = SettlementPlanner.positive(Things.dir(h));
            for (double off = w.r.p.half + 1.6; off < w.r.p.half + 6; off += 0.5)
                for (int side = -1; side <= 1; side += 2) {
                    int x = (int) Math.floor(w.r.x[i] - Math.sin(h) * side * off), z = (int) Math.floor(w.r.z[i] + Math.cos(h) * side * off), y = t.ground(x, z);
                    int bx = x + al.getStepX() * 4, bz = z + al.getStepZ() * 4, by = t.ground(bx, bz);
                    if (!inner(x, z, KEEP) || !inner(bx, bz, KEEP) || !open(x, z, 1, y) || !open(bx, bz, 1, by) || Math.abs(y - w.r.y[i]) > 1.6 || Math.abs(by - y) > 1) continue;
                    Direction in = Things.dir(Math.atan2(w.r.z[i] - z - 0.5, w.r.x[i] - x - 0.5));
                    Things.trough(l, x, z, y, al, 2, pal);
                    Things.bench(l, bx, bz, by, al, in, 2, pal, (seed & 3) == 0);
                    int tx = bx - in.getStepX() * 3, tz = bz - in.getStepZ() * 3;
                    if (open(tx, tz, 1, t.ground(tx, tz))) Things.tree(l, tx, tz, t.ground(tx, tz), Things.treeOf(pal, false, u(seed, 1, 1)), Things.Age.GROWN, Things.Use.WAYSIDE, seed);
                    return true;
                }
        }
        return false;
    }

    /** A board with a name beside a road. */
    private void board(RoadTile.Way w, int i, String name) {
        double h = w.r.heading(i);
        for (double off = w.r.p.half + 1.4; off < w.r.p.half + 6; off += 0.7)
            for (int side = -1; side <= 1; side += 2) {
                int x = (int) Math.floor(w.r.x[i] - Math.sin(h) * side * off), z = (int) Math.floor(w.r.z[i] + Math.cos(h) * side * off);
                if (!inner(x, z, KEEP) || !open(x, z, 0, t.ground(x, z)) || Math.abs(t.ground(x, z) - w.r.y[i]) > 1.6 || l.trunk(x, z)) continue;
                Things.nameBoard(l, x, z, t.ground(x, z), Things.dir(h + Math.PI), name, pals[w.order]);
                return;
            }
    }

    /** Where a road ends at a wide water: a landing stage with a boat, and a bench for those who wait for one. */
    private void landing(RoadTile.Way w, int e) {
        int i = e == 0 ? 0 : w.r.n - 1, x0 = (int) Math.floor(w.r.x[i]), z0 = (int) Math.floor(w.r.z[i]), wide = w.cls() <= RoadNetwork.TRUNK ? 3 : 2;
        double h = w.r.heading(i) + (e == 0 ? Math.PI : 0);
        Palette pal = pals[w.order];
        long seed = SettlementIndex.mix(w.pass.link().key, x0, z0);
        Direction ahead = Things.dir(h), turn = Math.sin(h) * ahead.getStepX() - Math.cos(h) * ahead.getStepZ() > 0 ? ahead.getClockWise() : ahead.getCounterClockWise();
        for (Direction f : new Direction[]{ahead, turn, turn.getOpposite()}) {
            Direction side = f.getClockWise();
            int k0 = 0;
            while (k0 < 9 && t.in(x0 + f.getStepX() * k0, z0 + f.getStepZ() * k0) && !t.wet(x0 + f.getStepX() * k0, z0 + f.getStepZ() * k0)) k0++;
            if (k0 == 9 || !room(x0, z0, f, k0 + 2, k0 + 6, -wide / 2, wide - wide / 2 - 1)) continue;
            // a boat on the side where there is water enough
            int berth = 0;
            for (int o : (seed & 8) == 0 ? new int[]{wide - wide / 2 + 1, -wide / 2 - 2} : new int[]{-wide / 2 - 2, wide - wide / 2 + 1})
                if (berth == 0 && room(x0, z0, f, k0 + 1, k0 + 6, o - 1, o + 1)) berth = o;
            int wl = t.wy[t.i(x0 + f.getStepX() * k0, z0 + f.getStepZ() * k0)], lv = (int) Math.round(2 * w.r.y[i]), top = Math.max(wl + 1, Math.min(wl + 2, lv >> 1));
            if (Math.abs(2 * top - lv) > 2) continue;   // a cliff, no landing
            for (int k = 0; k < k0 + 6; k++)
                for (int b = 0; b < wide; b++) {
                    int x = x0 + f.getStepX() * k + side.getStepX() * (b - wide / 2), z = z0 + f.getStepZ() * k + side.getStepZ() * (b - wide / 2);
                    if (!t.in(x, z) || l.at(x, z) != Layout.NONE) continue;
                    boolean head = k == k0 + 5, edge = b == 0 || b == wide - 1;
                    l.claim(x, z, Layout.JETTY, 2 * top, w.order + 1);
                    for (int y = top; y < top + 3; y++) l.o.set(x, y, z, Overlay.AIR);
                    l.o.set(x, top - 1, z, pal.planks());
                    if (k < k0) for (int y = t.ground(x, z) - 1; y < top - 1; y++) l.o.set(x, y, z, pal.rubble());
                    else if (edge && ((k - k0) % 3 == 2 || head)) for (int y = top - 2; y >= t.ground(x, z) - 2; y--) l.o.set(x, y, z, pal.log());
                    if (head && edge) l.o.set(x, top, z, pal.fence());
                    if (head && b == 0) l.o.set(x, top + 1, z, Things.s(Blocks.LANTERN));
                    l.take(x, z);
                }
            step(x0, z0, f, side, wide, lv, top, pal);
            if (berth != 0) Things.boat(l, x0 + f.getStepX() * (k0 + 3) + side.getStepX() * berth, z0 + f.getStepZ() * (k0 + 3) + side.getStepZ() * berth, wl - 1, (seed & 16) == 0 ? f : f.getOpposite(), pal, seed);
            for (int b = 1; b >= -1; b -= 2) {
                int off = b * ((int) Math.ceil(w.r.halfAt(i)) + 2), x = x0 + side.getStepX() * off - f.getStepX(), z = z0 + side.getStepZ() * off - f.getStepZ();
                if (!l.free(x, z) || !l.free(x - f.getStepX(), z - f.getStepZ()) || t.ground(x, z) != t.ground(x - f.getStepX(), z - f.getStepZ())) continue;
                Things.bench(l, x, z, t.ground(x, z), f.getOpposite(), b > 0 ? side.getOpposite() : side, 2, pal, false);
                break;
            }
            if (keep) tile.notes.add("a landing at " + (x0 + f.getStepX() * k0) + "," + (z0 + f.getStepZ() * k0));
            return;
        }
        if (keep) tile.notes.add("no landing at " + x0 + "," + z0);
    }

    /** A stair where a landing stage lies a whole block above or below the road's end. */
    private void step(int x0, int z0, Direction f, Direction side, int wide, int lv, int top, Palette pal) {
        if (Math.abs(2 * top - lv) < 2) return;
        boolean up = 2 * top > lv;
        for (int k = 0; k < 9; k++) {
            boolean put = false;
            for (int b = 0; b < wide; b++) {
                int x = x0 + f.getStepX() * k + side.getStepX() * (b - wide / 2), z = z0 + f.getStepZ() * k + side.getStepZ() * (b - wide / 2);
                if (l.at(x, z) != Layout.JETTY) continue;
                put = true;
                l.o.set(x, up ? top - 1 : top, z, pal.woodStairs().setValue(net.minecraft.world.level.block.StairBlock.FACING, up ? f : f.getOpposite()));
            }
            if (put) return;
        }
    }

    /** Whether free water lies ahead of a point: from one distance to another, between two offsets to the side. */
    private boolean room(int x0, int z0, Direction f, int k0, int k1, int b0, int b1) {
        Direction side = f.getClockWise();
        for (int k = k0; k < k1; k++)
            for (int b = b0; b <= b1; b++) {
                int x = x0 + f.getStepX() * k + side.getStepX() * b, z = z0 + f.getStepZ() * k + side.getStepZ() * b;
                if (!t.in(x, z) || l.taken(x, z) || l.at(x, z) != Layout.NONE || !t.wet(x, z)) return false;
            }
        return true;
    }

    /** A signpost where this road leaves an earlier one. */
    private void junction(RoadTile.Way w) {
        RoadNetwork.Link k = w.pass.link();
        for (int e = 0; e < 2; e++) {
            if ((e == 0 ? w.in : w.out) != null || (e == 0 ? w.shore0 : w.shore1)) continue;
            int i = e == 0 ? 0 : w.r.n - 1;
            RoadTile.Way o = null;
            int oi = 0;
            double bd = 5;
            for (RoadTile.Way q : ways) {
                if (q.order >= w.order) break;
                int j = q.r.nearest(w.r.x[i], w.r.z[i]);
                double d = Math.hypot(q.r.x[j] - w.r.x[i], q.r.z[j] - w.r.z[i]);
                if (d < bd) {
                    bd = d;
                    o = q;
                    oi = j;
                }
            }
            if (o == null || !inner((int) w.r.x[i], (int) w.r.z[i], KEEP + 4)) continue;
            RoadNetwork.Link m = o.pass.link();
            double oa = o.arcAt(oi), wa = w.arcAt(i);
            List<Things.Way> all = new ArrayList<>();
            all.add(to(m, false, oa, towards(o.r, oi, false)));
            all.add(to(m, true, oa, towards(o.r, oi, true)));
            all.add(to(k, e == 1, wa, towards(w.r, i, e == 1)));
            post(w, i, all);
        }
    }

    /** Which way a road goes from one of its samples, as somebody at a signpost there sees it: to where it is fourteen blocks on; it may turn right behind the post. */
    private static double towards(Route r, int i, boolean back) {
        int j = i, end = back ? 0 : r.n - 1, by = back ? -1 : 1;
        double far = 0;
        while (j != end && far < 14) {
            far += Math.hypot(r.x[j + by] - r.x[j], r.z[j + by] - r.z[j]);
            j += by;
        }
        return far < 3 ? r.heading(i) + (back ? Math.PI : 0) : Math.atan2(r.z[j] - r.z[i], r.x[j] - r.x[i]);
    }

    /** A signpost near sample {@code i} of a road, on free ground beside the roads that meet there. */
    private void post(RoadTile.Way w, int i, List<Things.Way> all) {
        for (int r = 3; r < 9; r++)
            for (int a = 0; a < 16; a++) {
                int x = (int) Math.floor(w.r.x[i] + Math.cos(a * Math.PI / 8) * r), z = (int) Math.floor(w.r.z[i] + Math.sin(a * Math.PI / 8) * r);
                if (!l.free(x, z) || l.taken(x, z) || Math.abs(t.ground(x, z) - l.y((int) Math.floor(w.r.x[i]), (int) Math.floor(w.r.z[i]))) > 1 || l.trunk(x, z) || !clear(x, z)) continue;
                Direction f = null;
                for (Direction d : Direction.Plane.HORIZONTAL) if (l.walkable(x + 2 * d.getStepX(), z + 2 * d.getStepZ()) || l.walkable(x + d.getStepX(), z + d.getStepZ())) f = d;
                if (f == null) continue;
                Things.signpost(l, x, z, t.ground(x, z), f, all, pals[w.order]);
                return;
            }
    }

    /** Whether a wagon on a main road passes a thing in this column with room to spare. */
    private boolean clear(int x, int z) {
        for (RoadTile.Way q : ways) {
            if (q.cls() > RoadNetwork.TRUNK) continue;
            int j = q.r.nearest(x + 0.5, z + 0.5);
            if (Math.hypot(q.r.x[j] - x - 0.5, q.r.z[j] - z - 0.5) < Math.max(3.5, q.r.p.half + 1)) return false;
        }
        return true;
    }

    /** Blocks from a point of a road to the middle of the place at one of its ends. */
    static double rest(RoadNetwork.Link k, boolean toA, double arc) {
        return k.left(toA, arc) + (toA ? k.a : k.b).coreRadius() + RoadNetwork.JOINT;
    }

    /** What a signpost says on a road at a point of it: the place at its beginning or its end, how far, and where to. */
    static Things.Way to(RoadNetwork.Link k, boolean toA, double arc, double angle) {
        return new Things.Way(SettlementNames.sign(toA ? k.a : k.b), rest(k, toA, arc), k.about(toA, arc), angle);
    }

    // ================================================================================================= along the road

    /** Single things at hashed distances: milestones, shrines, benches under trees, troughs, a broken cart. */
    private void things(RoadTile.Way w) {
        RoadNetwork.Link k = w.pass.link();
        Palette pal = pals[w.order];
        double slot = w.cls() == RoadNetwork.PATH ? 74 : 52, a0 = w.arcAt(0), a1 = w.arcAt(w.r.n - 1);
        for (int q = (int) Math.floor(a0 / slot); q * slot < a1; q++) {
            double arc = (q + 0.2 + 0.6 * u(k.key, q, 41)) * slot;
            if (arc < a0 || arc > a1 || u(k.key, q, 42) > 0.62) continue;
            int i = index(w, arc), side = u(k.key, q, 43) < 0.5 ? 1 : -1;
            if (i < 3 || i > w.r.n - 4 || w.r.spanAt(i) != null) continue;
            double h = w.r.heading(i);
            Direction al = SettlementPlanner.positive(Things.dir(h));
            double v = u(k.key, q, 44);
            long seed = SettlementIndex.mix(k.key, q, 45);
            for (double off = w.r.p.half + 1.6; off < w.r.p.half + 4; off += 0.5) {
                int x = (int) Math.floor(w.r.x[i] - Math.sin(h) * side * off), z = (int) Math.floor(w.r.z[i] + Math.cos(h) * side * off), y = t.ground(x, z);
                Direction in = Things.dir(Math.atan2(w.r.z[i] - z - 0.5, w.r.x[i] - x - 0.5));
                if (!inner(x, z, KEEP) || !open(x, z, 1, y) || Math.abs(y - w.r.y[i]) > 1.6) continue;
                if (v < 0.16) Things.shrine(l, x, z, y, in, pal, seed);
                else if (v < 0.42) {
                    Things.bench(l, x, z, y, al, in, 2, pal, (seed & 3) == 0);
                    int tx = x - in.getStepX() * 3, tz = z - in.getStepZ() * 3;
                    if (open(tx, tz, 1, t.ground(tx, tz))) Things.tree(l, tx, tz, t.ground(tx, tz), Things.treeOf(pal, (seed & 4) == 0, u(seed, 1, 1)), (seed & 8) == 0 ? Things.Age.OLD : Things.Age.GROWN, Things.Use.WAYSIDE, seed);
                } else if (v < 0.54 && w.cls() != RoadNetwork.PATH) Things.trough(l, x, z, y, al, 2, pal);
                else if (v < 0.58 && !pal.arid() && open(x - in.getStepX(), z - in.getStepZ(), 1, y)) Decor.spring(l, x, z, y, in, pal);
                else if (v < 0.62 && w.cls() != RoadNetwork.PATH) Things.wallFountain(l, x - in.getStepX(), z - in.getStepZ(), y, in, pal);
                else if (v < 0.68 && w.cls() != RoadNetwork.PATH) Things.cart(l, x, z, y, al, pal, seed, true);
                else if (v < 0.84) boulders(x, z, y, seed, pal);
                else if (k.cls != RoadNetwork.PATH && keep) {
                    // cattle on the verge
                    for (int c = 0; c < 2 + (seed & 1); c++) tile.spawns.add(new RoadTile.Spawn(x + (c & 1), y, z + (c >> 1), (seed & 16) == 0 ? "cow" : "goat"));
                }
                break;
            }
        }
        // milestones: every 250 blocks from the first settlement
        if (w.cls() == RoadNetwork.PATH) return;
        for (int q = (int) Math.ceil(a0 / 250); q * 250 < a1; q++) {
            int i = index(w, q * 250.0);
            if (q == 0 || i < 3 || i > w.r.n - 4 || w.r.spanAt(i) != null) continue;
            double h = w.r.heading(i), off = w.r.p.half + 1.2;
            int x = (int) Math.floor(w.r.x[i] - Math.sin(h) * off), z = (int) Math.floor(w.r.z[i] + Math.cos(h) * off), y = t.ground(x, z);
            if (!inner(x, z, KEEP) || !l.free(x, z) || l.taken(x, z) || Math.abs(y - w.r.y[i]) > 1.6) continue;
            boolean big = k.a.buildings() > k.b.buildings();
            Things.milestone(l, x, z, y, Things.dir(Math.atan2(w.r.z[i] - z - 0.5, w.r.x[i] - x - 0.5)), SettlementNames.sign(big ? k.a : k.b), Things.distance(rest(k, big, q * 250.0), k.about(big, q * 250.0)), pal);
        }
    }

    private void boulders(int x, int z, int y, long seed, Palette pal) {
        for (int c = 0; c < 3; c++) {
            int bx = x + (int) (seed >>> 3 * c & 1), bz = z + (int) (seed >>> 5 * c + 1 & 1);
            if (l.free(bx, bz) && !l.taken(bx, bz) && t.ground(bx, bz) == y) {
                l.o.set(bx, y, bz, c == 0 ? Things.rubble(pal, seed, bx, y, bz) : pal.rubbleSlab());
                l.take(bx, bz);
            }
        }
    }

    private int index(RoadTile.Way w, double arc) {
        return (int) Math.round((arc - w.arc) / w.rate / Math.max(1e-6, w.r.length()) * (w.r.n - 1));
    }

    private boolean open(int x, int z, int r, int y) {
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) if (!l.free(x + dx, z + dz) && !l.walkable(x + dx, z + dz) || l.taken(x + dx, z + dz) || Math.abs(t.ground(x + dx, z + dz) - y) > 1) return false;
        return l.free(x, z);
    }

    /** What lines a side of the road along one stretch. */
    private static Edge edge(RoadNetwork.Link k, long stretch, int side, Tradition tr) {
        double both = u(k.key, stretch, 61), u = u(k.key, stretch * 2 + (side > 0 ? 1 : 0), 62), near = Math.min(stretch, k.length() / STRETCH - 1 - stretch);
        if (u > (near < 3 ? 0.8 : 0.5)) return Edge.NONE;
        boolean stony = tr == Tradition.COAST || tr == Tradition.INLAND || tr == Tradition.HIGHLAND || tr == Tradition.WET_HILLS || tr == Tradition.DESERT;
        if (k.cls <= RoadNetwork.TRUNK && both < 0.45 || k.cls == RoadNetwork.ROAD && both < 0.2) return tr == Tradition.HIGHLAND ? Edge.WALL : Edge.TREES;
        if (stony) return both < 0.55 ? Edge.WALL : both < 0.85 ? Edge.BROKEN : tr == Tradition.WET_HILLS ? Edge.HEDGE : Edge.FENCE;
        if (tr == Tradition.STEPPE) return both < 0.6 ? Edge.TREES : both < 0.8 ? Edge.DITCH : Edge.FENCE;
        return both < 0.6 ? Edge.FENCE : both < 0.8 ? Edge.HEDGE : Edge.BROKEN;
    }

    /** Walls, hedges, fences, rows of trees and ditches along the road, a stretch at a time. */
    private void sides(RoadTile.Way w) {
        RoadNetwork.Link k = w.pass.link();
        Palette pal = pals[w.order];
        Route r = w.r;
        double shift = u(k.key, 8, 60) * STRETCH;
        for (int side = -1; side <= 1; side += 2) {
            int px = Integer.MIN_VALUE, pz = 0;
            double next = Math.ceil(w.arcAt(0) / 9) * 9;
            Set<Long> seen = new HashSet<>();
            for (int i = 0; i < 4 * r.n - 3; i++) {
                double f = i / 4.0;
                int a = (int) f, b = Math.min(r.n - 1, a + 1);
                double x0 = r.x[a] + (f - a) * (r.x[b] - r.x[a]), z0 = r.z[a] + (f - a) * (r.z[b] - r.z[a]), h = r.heading(a), arc = w.arcAt(a) + (f - a) * w.rate;
                long st = (long) Math.floor((arc + shift) / STRETCH);
                Edge e = edge(k, st, side, pal.tradition());
                double within = (arc + shift) - st * STRETCH;
                if (e == Edge.NONE || r.spanAt(a) != null || r.deck != null && r.deck[a] != Terrain.DRY || within < 3 || within > STRETCH - 3) {
                    px = Integer.MIN_VALUE;
                    continue;
                }
                double off = r.p.half + (e == Edge.TREES ? 2.6 : 1.9) + (ditched(k, pal) ? 2 : 0);
                int x = (int) Math.floor(x0 - Math.sin(h) * side * off), z = (int) Math.floor(z0 + Math.cos(h) * side * off);
                if (e == Edge.TREES) {
                    if (arc < next || !t.in(x, z)) continue;
                    next += 9;
                    if (!l.free(x, z) || l.taken(x, z) || Math.abs(t.ground(x, z) - r.y[a]) > 3 || !inner(x, z, KEEP)) continue;
                    Things.tree(l, x, z, t.ground(x, z), Things.treeOf(pal, false, u(k.key, st, 63) * 0.6), Things.ageOf(0, SettlementIndex.mix(k.key, x, z)), Things.Use.AVENUE, SettlementIndex.mix(k.key, x, z));
                    continue;
                }
                if (x == px && z == pz) continue;
                if (px != Integer.MIN_VALUE && x != px && z != pz) rim(w, e, px, z, r.y[a], arc, side, seen);   // keep the line connected
                rim(w, e, x, z, r.y[a], arc, side, seen);
                px = x;
                pz = z;
            }
        }
    }

    private static boolean ditched(RoadNetwork.Link k, Palette pal) {
        return k.cls <= RoadNetwork.TRUNK && !pal.arid();
    }

    /** A main road stands a little proud of its ditches; every so often a slab leads over them into the field. */
    private void ditches(RoadTile.Way w) {
        RoadNetwork.Link k = w.pass.link();
        Palette pal = pals[w.order];
        if (!ditched(k, pal)) return;
        Route r = w.r;
        for (int side = -1; side <= 1; side += 2) {
            int[][] at = new int[2 * r.n - 1][];
            for (int i = 0; i < at.length; i++) at[i] = ditch(w, i, side);
            // a short piece between two gaps would only be a pit; one that goes on in the next tile is left to its length there
            double least = 16 / Math.max(0.1, w.rate) * 2;
            for (int i = 0; i < at.length; ) {
                if (at[i] == null) {
                    i++;
                    continue;
                }
                int from = i, last = i;
                for (; i < at.length && i - last <= 8; i++) if (at[i] != null) last = i;
                boolean on = from < 8 && w.in != null && w.in.edge >= 0 || last > at.length - 9 && w.out != null && w.out.edge >= 0;
                if (!on && last - from < least) for (int e = from; e <= last; e++) at[e] = null;
            }
            for (int i = 0; i < at.length; i++) {
                if (at[i] == null) continue;
                int a = i / 2, x = at[i][0], z = at[i][1], g = t.ground(x, z);
                if (l.taken(x, z)) continue;
                double arc = w.arcAt(a) + (i / 2.0 - a) * w.rate, over = Math.floorMod((int) Math.floor(arc) + side * 9, 41);
                if (over < 3) l.o.set(x, g - 1, z, pal.dressedSlab().setValue(net.minecraft.world.level.block.SlabBlock.TYPE, net.minecraft.world.level.block.state.properties.SlabType.TOP));
                else {
                    double n = Layout.noise(x, z, 7, k.key), fine = u(k.key, x, z);
                    l.o.set(x, g - 1, z, Overlay.AIR);
                    l.o.set(x, g - 2, z, Things.s(n < 0.35 ? Blocks.MUD : n < 0.6 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK));
                    if (n >= 0.6 && fine < 0.4) l.o.set(x, g - 1, z, Things.s(fine < 0.12 ? Blocks.FERN : Blocks.SHORT_GRASS));
                }
                l.take(x, z);
                l.claim(x, z, Layout.FENCE, 2 * g, 1000);
            }
        }
    }

    /** Where the ditch runs beside a half step of a road, or null where there can be none. */
    private int[] ditch(RoadTile.Way w, int i, int side) {
        Route r = w.r;
        double f = i / 2.0;
        int a = (int) f, b = Math.min(r.n - 1, a + 1);
        if (r.spanAt(a) != null || r.spanAt(b) != null || a < 3 && w.in != null && w.in.edge < 0 || a > r.n - 4 && w.out != null && w.out.edge < 0) return null;
        double h = r.heading(a), off = r.p.half + 1.9, cx = r.x[a] + (f - a) * (r.x[b] - r.x[a]), cz = r.z[a] + (f - a) * (r.z[b] - r.z[a]);
        int x = (int) Math.floor(cx - Math.sin(h) * side * off), z = (int) Math.floor(cz + Math.cos(h) * side * off), g = t.ground(x, z);
        if (!l.free(x, z) || l.taken(x, z) || g > r.y[a] + 0.6 || g < r.y[a] - 1.6 || t.ground(x + 1, z) < g || t.ground(x - 1, z) < g || t.ground(x, z + 1) < g || t.ground(x, z - 1) < g) return null;
        return new int[]{x, z};
    }

    private void rim(RoadTile.Way w, Edge e, int x, int z, double road, double arc, int side, Set<Long> seen) {
        if (!l.free(x, z) || l.taken(x, z) || !seen.add((long) x << 32 ^ z & 0xffffffffL)) return;
        int g = t.ground(x, z);
        if (Math.abs(g - road) > 2.6) return;
        Palette pal = pals[w.order];
        long key = w.pass.link().key;
        double n = Layout.noise(x, z, 6, key), fine = u(key, x, z);
        BlockState b;
        boolean gate = Math.floorMod((int) Math.floor(arc), 31) == 7;
        switch (e) {
            case WALL -> b = gate ? pal.fenceGate().setValue(FenceGateBlock.FACING, Things.dir(w.r.heading(index(w, arc) < 0 ? 0 : Math.min(w.r.n - 1, index(w, arc))) + Math.PI / 2)) : Things.wall(pal, key, x, z);
            case BROKEN -> {
                if (n < 0.36) return;
                b = n < 0.45 ? pal.rubbleSlab() : Things.wall(pal, key, x, z);
            }
            case HEDGE -> {
                if (n < 0.2) return;
                b = Things.leaves(pal.cold() ? "spruce_leaves" : fine < 0.12 ? "flowering_azalea_leaves" : "oak_leaves");
            }
            case FENCE -> b = gate ? pal.fenceGate().setValue(FenceGateBlock.FACING, Things.dir(w.r.heading(Math.max(0, Math.min(w.r.n - 1, index(w, arc)))) + Math.PI / 2)) : pal.fence();
            case DITCH -> {
                l.o.set(x, g - 1, z, Overlay.AIR);
                l.o.set(x, g - 2, z, Things.s(fine < 0.5 ? Blocks.MUD : Blocks.COARSE_DIRT));
                l.take(x, z);
                l.claim(x, z, Layout.FENCE, 2 * g, 1000);
                return;
            }
            default -> {
                return;
            }
        }
        l.o.set(x, g, z, b);
        if (e == Edge.HEDGE && fine > 0.45) l.o.set(x, g + 1, z, b);
        l.take(x, z);
        l.claim(x, z, Layout.FENCE, 2 * g, 1000);
        lined.set(t.i(x, z));
    }

    // ================================================================================================= ways out

    /** The columns in which a wall, a hedge or a fence lines a road. */
    final BitSet lined = new BitSet();
    /** What people and animals climb in one jump, and what they climb out of water. */
    private static final double JUMP = 1.125, SWIM = 0.5;
    /** How far from any road the open country begins, and how many blocks whoever has slipped off a road may have to walk back to it or out there. */
    private static final int OPEN = 6, WAY = 24;
    /** Where one stands in a column, infinite where something is in the way; and how many blocks it is from there back to a road or into the open. */
    private double[] stand;
    private int[] way;

    /**
     * Between a raised road and the line along it whoever slips off its edge may be shut in, where a deck begins or two
     * lines meet, or has a long way to the end of the line. There single pieces of the lining are left out. What lies
     * beyond the edge of the tile is not counted on: the next one opens its own part.
     */
    void waysOut() {
        if (lined.isEmpty()) return;
        int n = t.w * t.h;
        BitSet trunks = new BitSet();
        for (Things.Planting p : l.trees) if (t.in(p.x(), p.z())) trunks.set(t.i(p.x(), p.z()));
        byte[] off = new byte[n];
        java.util.Arrays.fill(off, (byte) OPEN);
        IntArrayFIFOQueue q = new IntArrayFIFOQueue();
        for (int i = 0; i < n; i++) if (Layout.walk(l.kind[i])) {
            off[i] = 0;
            q.enqueue(i);
        }
        while (!q.isEmpty()) {
            int i = q.dequeueInt();
            for (int k = 0; k < 8; k++) {
                int j = beside(i, k);
                if (j < 0 || off[j] <= off[i] + 1) continue;
                off[j] = (byte) (off[i] + 1);
                q.enqueue(j);
            }
        }
        stand = new double[n];
        way = new int[n];
        java.util.Arrays.fill(way, Integer.MAX_VALUE);
        for (int i = 0; i < n; i++) {
            boolean near = off[i] < OPEN;
            for (int k = 0; k < 8 && !near; k++) near = beside(i, k) >= 0 && off[beside(i, k)] < OPEN;
            if (!near) continue;   // (never looked at)
            stand[i] = stand(i, trunks);
            if (stand[i] < 1e6 && (off[i] == 0 || off[i] == OPEN)) {
                way[i] = 0;
                q.enqueue(i);
            }
        }
        lead(q);
        // the nearest of those that have too far to go first: a gap there serves the next ones as well
        List<Integer> far = new ArrayList<>();
        for (int i = 0; i < n; i++) if (off[i] < OPEN && way[i] > WAY && stand[i] < 1e6) far.add(i);
        far.sort(java.util.Comparator.<Integer>comparingInt(i -> way[i]).thenComparingInt(i -> i));
        for (int i : far) if (way[i] > WAY) gap(i, off);
    }

    /** The column on one side of another or over a corner of it (4 to 7), -1 beyond the edge. */
    private int beside(int i, int k) {
        int x = i % t.w + (k == 0 || k == 4 || k == 5 ? 1 : k == 1 || k > 5 ? -1 : 0), z = i / t.w + (k == 2 || k == 4 || k == 6 ? 1 : k == 3 || k == 5 || k == 7 ? -1 : 0);
        return x < 0 || z < 0 || x >= t.w || z >= t.h ? -1 : z * t.w + x;
    }

    /** Whether one gets from a column where one stands at {@code from} onto one at {@code to}. */
    private boolean climbs(int i, double from, double to) {
        return to - from <= (t.wy[i] != Terrain.DRY && !Layout.walk(l.kind[i]) ? SWIM : JUMP);
    }

    /** Carries the ways on from the columns in the queue. */
    private void lead(IntArrayFIFOQueue q) {
        while (!q.isEmpty()) {
            int i = q.dequeueInt();
            for (int k = 0; k < 4; k++) {
                int j = beside(i, k);
                if (j < 0 || way[j] <= way[i] + 1 || stand[j] > 1e6 || !climbs(j, stand[j], stand[i])) continue;
                way[j] = way[i] + 1;
                q.enqueue(j);
            }
        }
    }

    /** Leaves out the piece of the lining that gives the shortest way out of a column, if there is one. */
    private void gap(int from, byte[] off) {
        java.util.Map<Integer, Integer> at = new java.util.HashMap<>();
        IntArrayFIFOQueue q = new IntArrayFIFOQueue();
        at.put(from, 0);
        q.enqueue(from);
        int best = -1, least = way[from] == Integer.MAX_VALUE ? Integer.MAX_VALUE : WAY + 1, beyond = 0;
        while (!q.isEmpty()) {
            int i = q.dequeueInt(), d = at.get(i) + 1;
            if (d >= WAY || d >= least) break;
            for (int k = 0; k < 4; k++) {
                int j = beside(i, k);
                if (j < 0 || off[j] >= OPEN || at.containsKey(j)) continue;
                if (stand[j] < 1e6) {
                    if (!climbs(i, stand[i], stand[j])) continue;
                    at.put(j, d);
                    q.enqueue(j);
                } else if (lined.get(j) && climbs(i, stand[i], t.g[j])) {
                    for (int o = 0; o < 4; o++) {
                        int b = beside(j, o);
                        if (b < 0 || way[b] == Integer.MAX_VALUE || !climbs(j, t.g[j], stand[b]) || (long) d + 1 + way[b] >= least) continue;
                        best = j;
                        least = d + 1 + way[b];
                        beyond = way[b] + 1;
                    }
                }
            }
        }
        if (best < 0) return;   // the ground itself is in the way
        int x = t.x0 + best % t.w, z = t.z0 + best / t.w;
        for (int y = t.g[best]; y < t.g[best] + 2; y++) l.o.remove(x, y, z);
        l.clear(best);
        l.taken[best] = false;
        lined.clear(best);
        stand[best] = t.g[best];
        way[best] = beyond;
        q.clear();
        q.enqueue(best);
        lead(q);
    }

    private double stand(int i, BitSet trunks) {
        if (trunks.get(i) || l.kind[i] == Layout.PLOT) return Double.POSITIVE_INFINITY;
        boolean walk = Layout.walk(l.kind[i]);
        double level = walk ? l.lv[i] / 2.0 : t.wy[i] != Terrain.DRY ? t.wy[i] : l.fill[i] != null ? l.lv[i] >> 1 : t.g[i];
        int x = t.x0 + i % t.w, z = t.z0 + i / t.w, y = (int) Math.ceil(level);
        BlockState b = l.o.get(x, y - 1, z);
        while (!walk && b != null && b.isAir() && y > level - 3) b = l.o.get(x, --y - 1, z);   // a ditch
        if (!walk) level = y;
        double up = high(x, y, z);
        if (up > 0 && up <= 1) level = y++ + up;   // a slab or a low hedge is climbed
        return up > 1 || high(x, y, z) > 0 || high(x, y + 1, z) > 0 ? Double.POSITIVE_INFINITY : level;
    }

    /** How high a block of the drawing is to who walks into it, 0 where there is none. */
    private double high(int x, int y, int z) {
        BlockState b = l.o.get(x, y, z);
        VoxelShape s = b == null ? Shapes.empty() : b.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return s.isEmpty() ? 0 : s.max(Direction.Axis.Y);
    }
}
