package com.github.xandergos.terraindiffusionmc.village;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Form;
import com.github.xandergos.terraindiffusionmc.village.Way.Front;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;

/**
 * Third stage of a plan: the settlement grows house by house.
 *
 * <p>The loop is that of Emilien, Bernhardt, Peytavie, Cani and Galin 2012 ("Procedural generation of villages on
 * arbitrary terrains", The Visual Computer 28, sections 4 and 5): a building is seeded where a weighted sum of interests
 * (company, the church, access, slope, water, a commanding place) is high; it is joined to the streets at once by a
 * least-cost path that uses what is already there; now and then that lane is carried on to the next street ahead of it,
 * so that blocks close; then the building takes its parcel from the street backwards. Because each step sees the streets
 * and houses of all earlier ones, houses draw lanes and lanes draw houses.
 *
 * <p>Where this differs from the paper: buildings here have fixed footprints on the block grid, so a seed is accepted
 * together with its footprint; seeds are drawn along the streets more often than on open ground, and the best of n draws
 * is taken instead of an acceptance test. That n follows Courtat, Gloaguen and Douady 2011 ("Mathematics and
 * morphogenesis of the city", Phys. Rev. E 83, eq. 22): it stands for how orderly a place grows, one number per
 * settlement; their second number, the share of possible links that is really built, is the chance of a closing lane. In
 * places of more than thirty houses two seeds near each other share a lane that heads for the middle of both and forks
 * square to the line between them, and closing lanes go to the relative neighbours of a seed, both after Barthelemy and
 * Flammini 2008 ("Modeling urban street patterns", Phys. Rev. Lett. 100, eq. 2), with the ground's cost in the path.
 * Hamlets and small hill villages set part of their houses without a street, each with a piece of open ground before its
 * door that joins the open ground of another, after the idea of Hillier and Hanson 1984 ("The social logic of space").
 *
 * <p>Nothing grows by a circle: what is near and far is the way on foot ({@link PlanReach}), and the edge is where the
 * outer houses stand.
 *
 * <p><b>History.</b> The place grows by numbered entries: one building more, or something that stood there gives way to
 * something better ({@link PlanRenewal}), as in the burgage cycle of Conzen 1960 ("Alnwick, Northumberland"). What entry h
 * brings depends only on the entries before it. The history is worked out a little beyond the present, so that the ground
 * of what comes next can be kept open, and the plan is then taken back to its present entry.
 */
abstract class PlanGrowth extends PlanReach {
    /** Where the next plot along one side of a way may begin. */
    static final class Cursor {
        final Way way;
        /** Side of the line (1 right), and the way it walks along it. */
        final int side, step;
        final int i;
        /** The front it joins on to, null in the open. */
        final Front last;

        Cursor(Way way, int side, int step, int i, Front last) {
            this.way = way;
            this.side = side;
            this.step = step;
            this.i = i;
            this.last = last;
        }
    }

    /** A place to build: at a sample and side of a way, or in the open ({@code way} null). */
    record Spot(double score, Way way, int i, int side, double x, double z) {
    }

    record Due(int at, BuildingType type) {
    }

    /** One entry of the history as it happened: its number, why, what went and what came. */
    record Step(int number, String why, List<Plot> gone, List<Plot> came) {
    }

    /** Lines that houses face without being streets: the sides of the square, the back of the quay. */
    final List<Way> lines = new ArrayList<>();
    /** Houses still to come, in the order of their founding. */
    final List<Plot> later = new ArrayList<>();
    final List<Step> history = new ArrayList<>();
    final List<Due> due = new ArrayList<>();
    /** The footbridges over its streams. */
    final Crossings crossings = new Crossings(this);
    /** Seeds that share the lane of an earlier one and wait for their house. */
    private final List<Spot> waiting = new ArrayList<>();
    /** The parcel of each column: 1 + the plot's number, 0 for none. */
    short[] parcel;
    /** Draws for each seed, and the chance that a possible link between streets is built. */
    private int draws;
    private double linked;
    Tradition tr;
    private int founded;
    /** Frontage of the quays, kept for what faces them. */
    private boolean[] strand;
    /** Two houses in three stand: what the quay has not used of its frontage in the middle of the town goes to whoever wants it. */
    private boolean late;

    PlanGrowth(SettlementIndex.Settlement s) {
        super(s);
    }

    // ================================================================================================ the sequence

    /** Makes room for something new in what stands: false where nothing gives way. */
    abstract boolean renew(int k);

    /** A house for a street corner: false where none is free. */
    abstract boolean corner(int k);

    /** Makes room for a building that found no free place. */
    abstract boolean makeRoom(BuildingType b, int k);

    /** The squares that are there with the first streets, their sides and what stands on them. */
    abstract void squares(int n);

    /** One more square, where the place has outgrown those it has: false where none is wanted or none fits. */
    abstract boolean plaza(int k);

    /**
     * Grows the settlement founded for {@code n} houses to entry {@code size} of its history, 0 for the one with which it
     * first has {@code n} buildings, as far as the ground allows. What comes as entry h + 1 depends only on the first h:
     * each step has its own row of random numbers, and the ground is widened whenever the place comes near its edge. So
     * the history has no end of its own.
     */
    void grow(int n, int size, Tradition tr) {
        this.tr = tr;
        this.founded = n;
        Castles.Site c = Castles.ofTown(s);
        lord = c == null ? null : c.ground();
        parcel = new short[t.w * t.h];
        double order = 0.55 + 0.42 * rand();
        draws = (int) Math.max(8, Math.min(80, Math.round(Math.log(1 - order) / Math.log(1 - 0.05))));
        linked = (n > 24 ? 0.4 : 0.15) + 0.55 * rand();
        squares(n);
        if (!hasSquare()) middle();
        for (Quay q : quays) quaySide(q);
        reach();
        if (river != null) floods(n);
        for (Plot q : plots) q.out = way(q.midX(), q.midZ());
        strands();
        for (int q = 0; q < 16 && heart(n) > 0; q++) {
            rng = SettlementIndex.mix(s.seed() ^ 0x51ED270B9F6A3C17L, q, 0);
            if (!inner(heart(n) + 8)) break;
        }
        if (closed) for (Way w : List.copyOf(ways)) if (w.rank == 0) accesses(w);
        hold();
        castle();
        // nobody builds across the end of a road: it goes on into the country
        for (Way w : ways) {
            if (w.rank != 0 || p.form == Form.PLANNED && w.link == null || w.link == null && w.joined) continue;
            int e = w.link != null ? 0 : w.r.n - 1, in = w.link != null ? 1 : -1, far = Math.min(w.r.n - 1, 6);
            double dx = w.r.x[e] - w.r.x[e + in * far], dz = w.r.z[e] - w.r.z[e + in * far], len = Math.max(1e-6, Math.hypot(dx, dz));
            for (double a = 0; a < 26; a += 0.7)
                for (double o = -4; o <= 4; o += 0.7) keep((int) Math.floor(w.r.x[e] + (dx * a - dz * o) / len), (int) Math.floor(w.r.z[e] + (dz * a + dx * o) / len), true);
        }
        country();
        arch();
        for (int k = 0; k < 6; k++) turn[k] = rand();
        int h = 0, stop = 0;
        idle = 0;
        Present now = null;
        boolean lit = false;   // the light of a port, once all stands that it was founded with
        boolean quay = harbour != null && Apart.quayChapel(this);   // its chapel on the quay, as long as there is room in the rows
        while (true) {
            int k = count();
            if (quay && k >= 8) quay = k < 24 && !quayChapel(k);
            if (now == null && !lit && (k >= n || h > 3 * n || idle >= 24)) {
                lit = true;
                HarbourLight.place(this);
                Apart.place(this, k);
            }
            if (now == null && (size > 0 ? h >= size : k >= n || h > 3 * n) || now == null && idle >= 24) {
                now = new Present();
                p.entries = h;
                stop = h + Math.max(6, h / 3);
            }
            if (now != null && (h >= stop || idle >= 24)) break;
            if (k >= n) gates();
            schedule(k);
            if (crowded()) {
                widen(64);
                country();
            }
            l.now = h + 1;
            late = 3 * k > 2 * n;
            rng = SettlementIndex.mix(s.seed() ^ 0x2545F4914F6CDD1DL, h, idle);
            terraces.look(k);
            embank(k);
            if (h % 5 == 0 && town(k) > 0) closeUp(k);
            int had = plots.size(), told = history.size();
            Due d = null;
            for (Due e : due) if (e.at <= k && (d == null || e.at < d.at)) d = e;
            boolean done;
            if (d != null) {
                due.remove(d);
                done = special(d.type, k) || tried[d.type.ordinal()] > 0 && makeRoom(d.type, k);
                if (!done && retry(d.type)) due.add(new Due(k + 2, d.type));
            } else done = plaza(k) || rand() < (heart(k) > 0 ? 0.4 : 0.12) && corner(k) || rand() < renewal(k) && renew(k) || house(k) || renew(k);
            link(k);
            crossings.look(k);
            for (int q = had; q < plots.size(); q++) conquer(plots.get(q), q);
            if (!done) {
                idle++;
                continue;
            }
            idle = 0;
            h++;
            if (history.size() == told) history.add(new Step(h, d != null ? "founded" : "new house", List.of(), List.copyOf(plots.subList(had, plots.size()))));
        }
        gates();
        now.back();
        crossings.back(p.entries);
        courts();
        l.now = 0;
        if (size == 0 && count() < n) p.notes.add("room for " + count() + " of " + n + " houses");
    }

    /**
     * Once all houses stand, the last gaps between ways are closed ({@link PathGaps}), and what still ends in the open is
     * counted with the reason.
     */
    void closeGaps() {
        List<PathGaps.Gap> gaps = PathGaps.close(l);
        for (Way w : ways) for (PathGaps.Gap q : gaps) if (Math.hypot(w.r.x[w.r.n - 1] - q.x() - q.dx() * q.length() / 2.0, w.r.z[w.r.n - 1] - q.z() - q.dz() * q.length() / 2.0) < 6) w.joined = true;
        int lanes = 0, dead = 0, blind = 0;
        Map<String, Integer> why = new java.util.TreeMap<>();
        for (Way w : ways) if (w.rank > 0) {
            lanes++;
            if (w.blind) blind++;
            else if (!w.joined) {
                dead++;
                why.merge(ends(w), 1, Integer::sum);
            }
        }
        p.notes.add(lanes + " lanes, " + dead + " open ends" + (dead > 0 ? " " + why : "") + ", " + blind + " closed by a house, " + gaps.size() + " small gaps closed");
    }

    /** How often in a row nothing found a place: the more, the farther from the middle the next one looks. */
    private int idle;

    /** How often something is built anew rather than besides: seldom in a village, one time in three in a big old town. */
    private double renewal(int k) {
        return k < 14 ? 0 : Math.min(0.36, 0.1 + (k - 14) / 160.0) * (closed || heart(k) > 0 ? 1 : 0.5);
    }

    /** Whether the place comes near the edge of the ground it knows. */
    private boolean crowded() {
        int m = 62;
        for (Plot q : plots) if (!q.gone && (q.minX < t.x0 + m || q.minZ < t.z0 + m || q.minX + q.sizeX() > t.x0 + t.w - m || q.minZ + q.sizeZ() > t.z0 + t.h - m)) return true;
        return false;
    }

    /** Everything a later entry changes, as it is now. */
    private final class Present {
        private record Line(Way w, List<Front> fronts, List<double[]> mouths, boolean joined, boolean blind) {
        }

        final Layout l = PlanGrowth.this.l.copy();
        final short[] parcel = PlanGrowth.this.parcel.clone();
        final List<Plot> plots = new ArrayList<>(PlanGrowth.this.plots), as = new ArrayList<>();
        final List<Line> ways = new ArrayList<>(), lines = new ArrayList<>();
        final List<short[]> built = new ArrayList<>();
        final List<String> notes = new ArrayList<>(p.notes);
        final int told = history.size();
        final List<Plaza> squares = List.copyOf(plazas);

        Present() {
            for (Plot q : plots) as.add(q.copy());
            for (Way w : PlanGrowth.this.ways) ways.add(line(w));
            for (Way w : PlanGrowth.this.lines) lines.add(line(w));
            for (Quay q : quays) built.add(q.built.clone());
        }

        private Line line(Way w) {
            return new Line(w, List.copyOf(w.fronts), List.copyOf(w.mouths), w.joined, w.blind);
        }

        /** Takes the plan back to this moment; what was built since is kept in {@link #later}, its ground stays open. */
        void back() {
            Layout then = PlanGrowth.this.l;
            for (Plot q : PlanGrowth.this.plots) if (!q.gone && !plots.contains(q)) later.add(q);
            soon = new boolean[l.t.w * l.t.h];
            for (int z = l.t.z0; z < l.t.z0 + l.t.h; z++)
                for (int x = l.t.x0; x < l.t.x0 + l.t.w; x++) {
                    int i = l.t.i(x, z), j = then.t.i(x, z);
                    boolean later = l.kind[i] == Layout.NONE && then.kind[j] != Layout.NONE;
                    soon[i] = later && !l.reserved[i] && !then.reserved[j];
                    if (then.reserved[j] || later) l.reserved[i] = true;
                }
            PlanGrowth.this.l = l;
            t = l.t;
            PlanGrowth.this.parcel = parcel;
            if (river != null) banks();
            reach();
            for (int q = 0; q < plots.size(); q++) plots.get(q).become(as.get(q));
            PlanGrowth.this.ways.clear();
            for (Line w : ways) PlanGrowth.this.ways.add(w.w);
            PlanGrowth.this.lines.clear();
            for (Line w : lines) PlanGrowth.this.lines.add(w.w);
            plazas.clear();
            plazas.addAll(squares);
            for (List<Line> ls : List.of(ways, lines))
                for (Line w : ls) {
                    w.w.fronts.clear();
                    w.w.fronts.addAll(w.fronts);
                    w.w.mouths.clear();
                    w.w.mouths.addAll(w.mouths);
                    w.w.joined = w.joined;
                    w.w.blind = w.blind;
                }
            for (int q = built.size(); q < quays.size(); q++) java.util.Arrays.fill(quays.get(q).built, (short) 0);
            for (int q = 0; q < built.size(); q++) System.arraycopy(built.get(q), 0, quays.get(q).built, 0, built.get(q).length);
            p.notes.clear();
            p.notes.addAll(notes);
            settle();
        }

        /** Drops what is gone from the list of plots and numbers the rest anew. */
        private void settle() {
            short[] id = new short[plots.size() + 1];
            PlanGrowth.this.plots.clear();
            for (int q = 0; q < plots.size(); q++) {
                id[q + 1] = (short) (plots.get(q).gone ? 0 : PlanGrowth.this.plots.size() + 1);
                if (!plots.get(q).gone) PlanGrowth.this.plots.add(plots.get(q));
            }
            for (int i = 0; i < parcel.length; i++) {
                if (parcel[i] > 0) parcel[i] = id[parcel[i]];
                int o = l.owner[i];
                if (o >= 1000) l.owner[i] = (short) (o / 1000 * 1000 + id[o % 1000 + 1] - 1);
            }
            for (Plot a : PlanGrowth.this.plots)
                for (int e = 0; e < 2; e++) {
                    Plot b = beside(a, e == 0 ? -1 : a.w);
                    if (b == null || !a.type.joinable || !b.type.joinable || b.facing != a.facing && !atBack(b, a, e == 0 ? -1 : a.w, a.d / 2)) continue;
                    if (b.facing != a.facing) b.joinBack = true;
                    if (e == 0) a.joinLeft = true;
                    else a.joinRight = true;
                }
        }
    }

    /** Takes in {@code by} blocks more ground on every side. */
    private void widen(int by) {
        Terrain b = Terrain.box(beyond, t.x0 - by, t.z0 - by, t.w + 2 * by, t.h + 2 * by);
        b.marsh = new boolean[b.w * b.h];
        for (int i = 0; i < b.marsh.length; i++) b.marsh[i] = SettlementPlanner.marsh(b.biome[i]);
        short[] q = new short[b.w * b.h];
        for (int z = 0; z < t.h; z++) System.arraycopy(parcel, z * t.w, q, b.i(t.x0, t.z0 + z), t.w);
        parcel = q;
        l = l.on(b);
        t = b;
        if (river != null) banks();
        reach();
        strands();
        hold();
        castle();
        if (ground != null) ground = ground.on(t);
    }

    private final int[] tried = new int[BuildingType.values().length];

    private boolean retry(BuildingType b) {
        if (++tried[b.ordinal()] % 3 != 0) return true;
        p.notes.add("no place for " + b);
        return false;
    }

    /** Six draws made once: what this place is like. */
    private final double[] turn = new double[6];
    private int scheduled;
    /** The ground as the trades see it, and the trades it feeds, the best first. */
    private Trades ground;
    private List<BuildingType> living;
    /** How many houses it takes for each trade. */
    private static final int[] TRADE = {5, 11, 19, 28, 36, 46};

    /** What the place gets besides houses once it has {@code upTo} of them; the bigger ones get most things again. */
    private void schedule(int upTo) {
        if (ground == null) {
            ground = new Trades(p, t, span(Math.max(8, founded)) * 0.9);
            living = ground.choose(this::way);
            // one in a hamlet and not in every one, two or three in a village, several in a town
            if (founded < 8 && turn[3] < 0.45 && grain()) living = List.of();
        }
        boolean corn = p.growth.grain() > 0.05 && grain();
        // roots under earth where winters are long, doves where the farms are rich, a plain shed elsewhere
        BuildingType store = switch (tr) {
            case BOREAL, STEPPE, NORTH_COAST -> BuildingType.ROOT_CELLAR;
            case COAST, INLAND, DESERT, HIGHLAND -> BuildingType.DOVECOTE;
            default -> BuildingType.SHED;
        };
        BuildingType[] farm = corn ? new BuildingType[]{BuildingType.BARN, BuildingType.STABLE, BuildingType.GRANARY, store, BuildingType.HAY_BARN, BuildingType.CROFT, BuildingType.CART_SHED, BuildingType.COOP, BuildingType.FARMHOUSE}
                : new BuildingType[]{BuildingType.HAY_BARN, BuildingType.STABLE, store, BuildingType.CROFT};
        int fields = tr == Tradition.COAST && p.form == Form.PORT ? 16 : 8;
        for (; scheduled <= upTo; scheduled++) {
            int k = scheduled;
            for (int q = 0; q < TRADE.length && q < living.size(); q++) {
                on(k, TRADE[q], q < 2 ? 55 : 0, living.get(q));
                if (living.get(q) == BuildingType.MINE_ADIT || living.get(q) == BuildingType.MINE_SHAFT) on(k, TRADE[q] + 3, 0, BuildingType.SMELTER);
            }
            if (!grain() && s.livelihood().bySea()) {
                on(k, 1, 9, BuildingType.BOAT_SHED);
                on(k, 2, 8, BuildingType.FISH_RACKS);
                on(k, 3, 10, BuildingType.NET_SHED);
            }
            // soldiers, where there is something to hold
            boolean hold = p.form == Form.BRIDGE || p.form == Form.PORT || p.form == Form.HILL;
            if (turn[4] < (hold ? 0.6 : 0.2)) on(k, 13, 70, BuildingType.WATCHTOWER);
            if (turn[4] < (hold ? 0.35 : 0.1)) on(k, 26, 0, BuildingType.BARRACKS);
            else on(k, 48, 0, BuildingType.BARRACKS);
            if (turn[5] < (hold ? 0.12 : 0.04)) on(k, 15, 0, BuildingType.ARMY_CAMP);
            // the watch at a gate, a bridge head or the quay, and an armoury where there are arms to keep
            on(k, hold ? 26 : 48, 0, BuildingType.GUARDROOM);
            on(k, 80, 0, BuildingType.GUARDROOM);
            on(k, turn[4] < (hold ? 0.35 : 0.1) ? 27 : 49, 0, BuildingType.ARMOURY);
            on(k, 42, 60, BuildingType.HOTEL);
            // merchants' houses at the square and the main street, on top of those that come by themselves
            if (founded >= 24 && wealth > 0.3) on(k, 12, wealth > 0.5 && (waterside() || p.riverSite) ? 14 : 24, BuildingType.HOUSE_TALL);
            // a few houses let by the floor and a lane under a house, on top of those that come by themselves
            if (founded >= 50 && (closed || heart(k) > 0)) {
                on(k, 36, 15, BuildingType.TENEMENT);
                on(k, 30, 26, BuildingType.PASSAGE_HOUSE);
            }
            on(k, founded >= 20 ? 1 : founded >= 14 ? 3 : founded >= 6 ? 4 : 6, 0, founded >= 14 ? BuildingType.CHURCH : BuildingType.CHAPEL);
            // a second and smaller church in another quarter
            on(k, 52, 60, draw(k) < 0.6 ? BuildingType.CHURCH : BuildingType.CHAPEL);
            on(k, 7, 40, BuildingType.SMITHY);
            on(k, founded >= 20 ? 3 : 6, 18, BuildingType.TAVERN);
            on(k, 10, 32, BuildingType.BAKEHOUSE);
            if (founded < 40) on(k, founded >= 20 ? 2 : 16, 0, BuildingType.VILLAGE_HALL);
            on(k, founded >= 40 ? 2 : 44, 0, BuildingType.TOWN_HALL);
            on(k, 9, closed || heart(k) > 0 ? 4 : 8, BuildingType.SHOP_HOUSE);
            if (k >= 2 && (k - 2) % fields == 0) due.add(new Due(k, farm[((k - 2) / fields + (int) (turn[0] * farm.length)) % farm.length]));
            on(k, 14, 36, turn[1] < 0.5 ? BuildingType.KILN : BuildingType.WOODCUTTER_YARD);
            if (pal.cold()) on(k, 11, 30, BuildingType.SMOKEHOUSE);
            if (turn[2] < 0.6 && corn) on(k, 9, 45, BuildingType.WINDMILL);
            if (waterside() && (p.form == Form.PORT || wealth > 0.35)) on(k, p.form == Form.PORT ? 18 : 34, p.form == Form.PORT ? 16 : 34, BuildingType.WAREHOUSE);
            if (p.form == Form.PORT) {
                boolean sea = s.livelihood() == Livelihood.HARBOUR;   // trade, fishing and the fields behind the town together
                if (grain()) on(k, sea ? 2 : 4, 14, BuildingType.BOAT_SHED);
                on(k, sea ? 5 : 9, 30, BuildingType.NET_SHED);
                if (sea) on(k, 7, 26, BuildingType.FISH_RACKS);
            }
            if (p.riverSite || river != null) {
                if (corn) on(k, founded >= 20 ? 10 : 1, 45, BuildingType.WATERMILL);
                on(k, founded >= 20 ? 14 : 8, 40, BuildingType.WASH_HOUSE);
                on(k, 18, 60, BuildingType.TANNERY);
            }
        }
    }

    /** A draw that belongs to a number of houses and to nothing else. */
    private double draw(int k) {
        return SettlementIndex.unit(SettlementIndex.mix(s.seed() ^ 0x7C15L, k, 77));
    }

    /** Whether the people plough: farmers, and those of a harbour town whose fields lie behind it. */
    private boolean grain() {
        return s.livelihood() == Livelihood.FARMING || s.livelihood() == Livelihood.HARBOUR;
    }

    /** Asks for a building at {@code first} houses and then every {@code each}, 0 for never again. */
    private void on(int k, int first, int each, BuildingType b) {
        if (k == first || each > 0 && k > first && (k - first) % each == 0) due.add(new Due(k, b));
    }

    /** Where the gatehouse of a rich town stands, on its busiest road. */
    Way arch;
    int archAt;

    /**
     * The ground of a gatehouse over a road at one of its points, its outer side away from the town: null where the road
     * climbs or bends too much there, or where a house, a garden or another street is in the way.
     */
    Plot passage(Way w, int i) {
        double h = w.r.heading(i);
        if (i < 5 || i > w.r.n - 7 || w.r.spanAt(i) != null || Math.abs(Math.sin(2 * h)) > 0.85 || Math.abs(Math.sin(w.r.heading(i - 5) - h)) > 0.35 || Math.abs(Math.sin(w.r.heading(i + 5) - h)) > 0.35) return null;
        int x = (int) Math.floor(w.r.x[i]), z = (int) Math.floor(w.r.z[i]), gy = (l.lv[t.near(x, z)] + 1) >> 1, c = BuildingType.GATEHOUSE.width(0) / 2, m = BuildingType.GATEHOUSE.depth(0) / 2;
        Plot q = Plot.of(BuildingType.GATEHOUSE, 0, Things.dir(h).getOpposite(), gy);
        q.minX = x - q.wx(c, m);
        q.minZ = z - q.wz(c, m);
        for (int lz = -4; lz < q.d + 4; lz++)
            for (int lx = 0; lx < q.w; lx++) {
                int a = q.wx(lx, lz), b = q.wz(lx, lz);
                if (!t.in(a, b)) return null;
                int j = t.i(a, b);
                boolean way = (l.kind[j] == Layout.STREET || l.kind[j] == Layout.KERB) && l.owner[j] == w.owner && l.stair[j] == 0;
                boolean open = (l.kind[j] == Layout.NONE || l.kind[j] == Layout.VERGE) && t.wy[j] == Terrain.DRY && Math.abs(t.g[j] - gy) <= 1;
                if (Math.abs(lx - c) <= 2) {
                    if (way ? Math.abs(l.lv[j] - 2 * gy) > (lz >= 0 && lz < q.d ? 1 : 2) : !open) return null;
                } else if (lz > 0 && lz < q.d - 1 && (!way && l.kind[j] != Layout.NONE && l.kind[j] != Layout.VERGE || t.wy[j] != Terrain.DRY || Math.abs(t.g[j] - gy) > 2)) return null;
            }
        // a road that joins this one just here has given it its ground, but still comes in from the side
        IntOpenHashSet walls = new IntOpenHashSet();
        for (int lz = 0; lz < q.d; lz++) for (int lx = 0; lx < q.w; lx++) if (Math.abs(lx - c) > 2) walls.add(t.i(q.wx(lx, lz), q.wz(lx, lz)));
        for (Way o : ways)
            for (int k = 0; k < o.r.n && o.rank >= -2; k++) {
                int a = (int) Math.floor(o.r.x[k]), b = (int) Math.floor(o.r.z[k]);
                if (t.in(a, b) && walls.contains(t.i(a, b))) return null;
            }
        return q;
    }

    /** Keeps the ground for a gatehouse on the busiest road of a rich town, as far out as the road allows: the town grows inside it. */
    private void arch() {
        if (founded < 50 || wealth < 0.6) return;
        List<Way> in = new ArrayList<>();
        for (Way w : ways) if (w.link != null && w.link.cls <= RoadNetwork.TRUNK) in.add(w);
        in.sort(Comparator.comparingInt((Way w) -> w.link.cls).thenComparingInt(w -> w.owner));
        for (Way w : in)
            for (int i = 5; i < w.r.n / 2; i++) {
                Plot q = passage(w, i);
                if (q == null) continue;
                arch = w;
                archAt = i;
                for (int lz = -4; lz < q.d + 4; lz++) for (int lx = 0; lx < q.w; lx++) keep(q.wx(lx, lz), q.wz(lx, lz), true);
                return;
            }
    }

    /**
     * Chooses where a gate, gateposts or a name board will stand on each road: before the first house of the founding
     * size. What is built further out later stands before the gate, as suburbs do.
     */
    private void gates() {
        if (gated) return;
        gated = true;
        // the fields lie along the slope, on level ground square to the first road
        double gx = 0, gz = 0;
        int n = 0;
        for (int z = t.z0 + 8; z < t.z0 + t.h - 8; z += 8)
            for (int x = t.x0 + 8; x < t.x0 + t.w - 8; x += 8) {
                if (t.wet(x, z)) continue;
                gx += t.ground(x + 8, z) - t.ground(x - 8, z);
                gz += t.ground(x, z + 8) - t.ground(x, z - 8);
                n++;
            }
        double fall = Math.hypot(gx, gz) / Math.max(1, n) / 16;
        p.fieldSlope = fall > 0.05;
        p.fieldAngle = p.fieldSlope ? Math.atan2(gz, gx) + Math.PI / 2 : ways.isEmpty() ? 0 : ways.get(0).r.heading(ways.get(0).r.n / 2) + 0.4 * (SettlementIndex.unit(SettlementIndex.mix(s.seed(), 9, 517)) - 0.5);
        for (Way w : ways) {
            if (w.link == null) continue;
            double first = w.r.length() - 12, bc = 1e9;
            for (Front f : w.fronts) first = Math.min(first, f.a0);
            for (double[] m : w.mouths) first = Math.min(first, m[0] - 4);
            for (Way o : ways) if (o != w) first = Math.min(first, meets(w, o) - 8);
            for (int i = 3; i < w.r.n - 3; i++) {
                if (w.r.s[i] < first - 18 || w.r.s[i] > first - 3 || w.r.spanAt(i) != null) continue;
                int x = (int) Math.floor(w.r.x[i]), z = (int) Math.floor(w.r.z[i]);
                if (l.at(x, z) != Layout.STREET || l.owner[t.i(x, z)] != w.owner) continue;
                double c = Math.abs(Math.sin(2 * w.r.heading(i))) * 3 + Math.abs(w.r.y[i + 2] - w.r.y[i - 2]) * 2 + (first - w.r.s[i]) * 0.05;
                if (c < bc) {
                    bc = c;
                    w.gate = i;
                }
            }
            w.level = bc < 2.6;
            w.begins = w.gate < 0 ? Math.max(0, first - 4) : w.r.s[w.gate];
            if (w.gate < 0) continue;
            int x = (int) Math.floor(w.r.x[w.gate]), z = (int) Math.floor(w.r.z[w.gate]);
            Direction in = Things.dir(w.r.heading(w.gate));
            for (int k = -10; k <= 10; k++)
                for (int d = -2; d <= 2; d++) keep(x + in.getStepX() * d + in.getClockWise().getStepX() * k, z + in.getStepZ() * d + in.getClockWise().getStepZ() * k, true);
        }
    }

    private boolean gated;

    /** Keeps the country roads round the place free. They are found on the same tiles of ground, and do not know its plan. */
    void country() {
        country(2.5, (x, z) -> keep(x, z, true));
    }

    @Override
    void country(double by, Column to) {
        if (!RoadNetwork.enabled()) return;
        int T = Terrain.size();
        for (int z = Math.floorDiv(t.z0, T) * T; z < t.z0 + t.h; z += T)
            for (int x = Math.floorDiv(t.x0, T) * T; x < t.x0 + t.w; x += T)
                for (RoadTile.Way w : RoadTile.tile(x, z).ways)
                    for (int i = 0; i < w.r.n; i++) {
                        double r = w.r.halfAt(i) + by;
                        for (double b = -r; b <= r; b++) for (double a = -r; a <= r; a++) if (a * a + b * b <= r * r) to.at((int) Math.floor(w.r.x[i] + a), (int) Math.floor(w.r.z[i] + b));
                    }
    }

    /** Keeps a free column from being built on, or gives it back. */
    void keep(int x, int z, boolean on) {
        if (t.in(x, z) && (!on || l.free(x, z))) l.reserved[t.i(x, z)] = on;
    }

    int founded() {
        return founded;
    }

    private boolean waterside() {
        for (Quay q : quays) if (!q.land) return true;
        return false;
    }

    final Terraces terraces = new Terraces(this);

    int count() {
        int c = 0;
        for (Plot q : plots) if (!q.gone && q.type.counts() && !Apart.of(q.type)) c++;
        return c;
    }

    /** The building whose wall stands against column {@code lx} beside a plot. */
    private Plot beside(Plot a, int lx) {
        int hit = 0;
        Plot b = null;
        for (int lz = a.type.frontWall; lz < a.d; lz++) {
            int x = a.wx(lx, lz), z = a.wz(lx, lz);
            for (Plot q : plots)
                if (q != a && !q.gone && q.housed(x, z)) {
                    b = q;
                    hit++;
                }
        }
        return hit >= 4 ? b : null;
    }

    // ================================================================================================ the riverside street

    /** The street along the water goes on, a few steps at a time on either side, as the houses come. */
    private void embank(int k) {
        for (int b = 0; b < quays.size(); b++) {
            Quay q = quays.get(b);
            double want = wanted(b, k);
            if (q.length() == 0 || q.length() >= want) continue;
            int first = Math.abs(q.end(1) - landing(q)) <= Math.abs(q.end(-1) - landing(q)) ? 1 : -1, len = 6 + (int) (rand() * 5);
            for (int dir = first, e = 0; e < 2; dir = -first, e++) {
                // where it could not go on it is not tried again after every single house
                int at = 4096 * b + 2 * (q.end(dir) + 1024) + (dir > 0 ? 1 : 0), failed = stuck.getOrDefault(at, 0);
                if (failed > 1 && l.now % 5 != 0) continue;
                if (extend(q, dir, len)) break;
                stuck.put(at, failed + 1);
            }
        }
    }

    /** How often a riverside street could not be continued at one of its ends. */
    private final Map<Integer, Integer> stuck = new HashMap<>();

    /**
     * Builds the next piece at one end of a riverside street. Where a mill or a tannery stands at the water, where the bank
     * is too steep or a bar lies before it, the street bends round behind and comes back to the water beyond.
     */
    private boolean extend(Quay q, int dir, int len) {
        int e = q.end(dir), from = 0, n = 0;
        for (int g = 1; g < 30 && n == 0; g++) {
            int m = 0;
            while (m < len && vacant(q, e + dir * (g + m))) m++;
            if (m >= 5) {
                from = e + dir * g;
                n = m;
            } else g += m;
        }
        if (n == 0 || q.land && Math.abs(from - e) > 1) return false;
        int to = from + dir * (n - 1);
        if (Math.abs(from - e) > 1) {
            int a = e - dir, b = from + dir * 2;
            double h = Math.atan2(q.side.getStepZ() * dir, q.side.getStepX() * dir);
            strip(q, false);
            Route.Params r = laneParams();
            r.half = q.deep >= 5 ? 1.8 : 1.4;
            for (int g = e + dir; g != from; g += dir) if (t.wet(q.px(g, q.mid(g)), q.pz(g, q.mid(g)))) {   // a bridge over the mouth of the river
                r.maxSpan = 40;
                r.bridgeBase = 2;
                break;
            }
            Route f = find(r, q.px(a, q.mid(a)) + 0.5, q.pz(a, q.mid(a)) + 0.5, Double.NaN, q.px(b, q.mid(b)) + 0.5, q.pz(b, q.mid(b)) + 0.5, h);
            strip(q, true);
            if (f == null || f.length() > 2.2 * Math.abs(from - e) + 34) return false;
            quay(q, from, to);
            Way w = lay(1, f, q.lvAt(a) / 2.0, q.lvAt(b) / 2.0, false, 0, null, RoadNetwork.PATH);
            if (w != null) w.joined = true;
            return true;
        }
        quay(q, from, to);
        return true;
    }

    private boolean vacant(Quay q, int a) {
        if (!q.could(a) || q.at(a)) return false;
        for (int k = q.frontAt(a) - q.deep + 1; k <= q.frontAt(a); k++) {
            byte g = l.at(q.px(a, k), q.pz(a, k));
            if (g != Layout.NONE && !Layout.walk(g) || q.land && g != Layout.NONE && Math.abs(l.lv[t.near(q.px(a, k), q.pz(a, k))] - q.lvAt(a)) > 1) return false;
        }
        return true;
    }

    // ================================================================================================ interests

    /** 1 at {@code best}, falling to 0 at {@code far} and to -1 at {@code near}: company is wanted, but not on one's doorstep. */
    private static double company(double d, double near, double best, double far) {
        return d < best ? Math.max(-1, 1 - 2 * (best - d) / Math.max(1, best - near)) : Math.max(0, 1 - (d - best) / (far - best));
    }

    /** How good a place is for a building, -1 where it is out of the question. */
    private double interest(BuildingType b, double x, double z, double access, int k, boolean quayside) {
        int xi = (int) Math.floor(x), zi = (int) Math.floor(z);
        if (!t.in(xi - 12, zi - 12) || !t.in(xi + 12, zi + 12) || t.wet(xi, zi)) return -1;
        int g = t.ground(xi, zi), lo = g, hi = g, i = t.i(xi, zi);
        for (int dz = -5; dz <= 5; dz += 5)
            for (int dx = -5; dx <= 5; dx += 5) {
                int c = t.ground(xi + dx, zi + dz);
                lo = Math.min(lo, c);
                hi = Math.max(hi, c);
            }
        if (hi - lo > 7) return -1;
        // above the floods
        if (!quayside && (river != null && low(i, lo) || harbour != null && lo < harbour.waterY)) return -1;
        double bias = 0;
        if (bank != null) {
            if (bank[i] == 0) return -1;
            int far = 0;
            if (bank[i] > 1) for (Plot q : plots) if (!q.gone && q.type.counts() && bankAt(q.midX(), q.midZ()) == bank[i]) far++;
            if (bank[i] > 1) {
                double share = bank[i] == 2 ? farShare : thirdShare;
                if (share <= 0 || k < 6 || far >= share * (k + 1)) return -1;
                bias = 1.4;
            }
        }
        boolean farm = b.farm(), rim = farm || b.siting == BuildingType.Siting.EDGE || b.siting == BuildingType.Siting.PLOT || b.siting == BuildingType.Siting.EDGE_WOODLAND || b.siting == BuildingType.Siting.HIGH_EDGE;
        double near = closed ? 6 : 9, best = farm ? 26 : closed ? 11 : p.form == Form.HAMLET ? 22 : tr == Tradition.STEPPE ? 21 : 17, soc = 0;
        for (Plot q : plots) {
            if (q.gone || !q.type.counts()) continue;
            double d = Math.hypot(q.midX() - x, q.midZ() - z);
            if (d < 70) soc += company(d, near, best, 70);
        }
        double go = way(x, z), centre;
        if (go > 1e5) return -1;
        if (rim) {
            double[] w = outer();
            centre = 1 - Math.abs(share(w, go) - 0.9) * 1.6 - Math.max(0, go - w[w.length - 1] - 14) / 40;
        } else centre = 1 - go / span(k + 2);
        double water = Math.max(0, 1 - t.waterDistance()[i] / 180.0);
        double sum = 0.7 * Math.max(-1, Math.min(1, soc / 3)) + (p.form == Form.HAMLET ? 0.5 : founded > 24 ? 1.9 : 1.2) * Math.max(-1.5, centre) + 0.8 * access + 0.6 * (1 - (hi - lo) / 3.5) + 0.25 * water + bias;
        if (b == BuildingType.WINDMILL || b == BuildingType.CHURCH || b == BuildingType.TOWER_HOUSE) sum += (b == BuildingType.WINDMILL ? 1.5 : 0.5) * commanding(xi, zi);
        return Math.max(0.001, sum + 3);
    }

    /** How many blocks above the nearest river a house has to stand here. */
    private int dry = 2;

    /** Whether a height at a column is within reach of the floods. The water falls along its way: what counts is the stretch near by. */
    private boolean low(int i, int height) {
        short water = t.freshLevel()[i];
        return water != Terrain.DRY && height < water + dry;
    }

    /** Whether the ground there lies above the floods of the river and the high water of the harbour. */
    boolean high(int x, int z) {
        int g = t.ground(x, z);
        return (river == null || !low(t.i(x, z), g)) && (harbour == null || g > harbour.waterY);
    }

    /**
     * How high the floods come: two blocks at a river, one at a stream. Where that would leave less than half of the ground
     * round the middle, the whole country lies as low as its banks; the water spreads there and people live with it, on
     * the ground that is not below the river itself.
     */
    private void floods(int n) {
        dry = river.width() > 8 ? 2 : 1;
        double reach = span(Math.max(8, n));
        for (; dry > 0; dry--) {
            int all = 0, good = 0;
            for (int z = t.z0 + 4; z < t.z0 + t.h - 4; z += 5)
                for (int x = t.x0 + 4; x < t.x0 + t.w - 4; x += 5) {
                    int i = t.i(x, z);
                    if (t.wy[i] != Terrain.DRY || bank[i] != 1 || way(x, z) > reach) continue;
                    all++;
                    if (!low(i, t.g[i])) good++;
                }
            if (2 * good >= all) break;
        }
    }

    /** Height over the ground around, -1 to 1. */
    private double commanding(int x, int z) {
        double sum = 0, w = 0;
        for (int r = 16; r <= 48; r += 16)
            for (int a = 0; a < 8; a++) {
                double f = 16.0 / r;
                sum += f * (t.ground(x, z) - t.ground((int) (x + Math.cos(a * Math.PI / 4) * r), (int) (z + Math.sin(a * Math.PI / 4) * r)));
                w += f;
            }
        return Math.max(-1, Math.min(1, sum / w / 4));
    }

    // ================================================================================================ seeding

    /** 0 in the heart of a place of {@code k} buildings, 1 where its outer houses stand. */
    double here(double x, double z, int k) {
        return Math.min(1.3, way(x, z) / span(Math.max(8, k)));
    }

    double here(Plot q, int k) {
        return here(q.midX(), q.midZ(), k);
    }

    /** Whether houses stand wall to wall there: round the square and along the first stretch of the main streets of a town. */
    boolean tight(double here, int k) {
        return closed && k >= 16 && here < 0.5 || core(here, k);
    }

    /** The same in the middle of a large town of a region whose villages stand open: what {@link #closed} says there of the whole place. */
    boolean core(double here, int k) {
        return !closed && heart(k) > 0 && here * span(Math.max(8, k)) < heart(k);
    }

    /** Whether the houses there are of the kind that stands in rows. */
    boolean inRows(double here, int k) {
        return closed || core(here, k);
    }

    /** What stands in a row where the ground is dear: narrow houses, on the steppe and in the savanna shops between houses that turn the wall of a court to the street. */
    BuildingType narrow() {
        return courts && plots.size() % 3 == 0 ? BuildingType.SHOP_HOUSE : BuildingType.ROW_HOUSE;
    }

    /**
     * How far on foot from the heart of a town its houses stand wall to wall, with paved courts behind them; gardens begin
     * beyond. 0 for a place without such a middle: towns have one from 60 buildings on, on a hillside and in dry lands,
     * where ground and shade are dear, from 30. Where villages stand open it begins as the square and the houses round it and
     * is as wide as elsewhere at 100.
     */
    double heart(int k) {
        k = Math.max(k, founded);
        double all = 8 + 4.5 * Math.sqrt(k);
        if (closed) return k >= (p.form == Form.HILL || tr == Tradition.DESERT ? 30 : 60) ? all : 0;
        return k < 60 || p.form == Form.HAMLET ? 0 : all * (0.45 + 0.55 * Math.min(1, (k - 60) / 40.0));
    }

    boolean inHeart(double x, double z, int k) {
        return way(x, z) < heart(k);
    }

    private double[] outer;
    private int outerOf = -1;

    /** The ways of all houses that stand, the nearest first; never empty. */
    private double[] outer() {
        if (outerOf == plots.size() * 1000 + count()) return outer;
        outerOf = plots.size() * 1000 + count();
        outer = plots.stream().filter(q -> !q.gone && q.type.counts() && !Trades.outlying(q.type) && !Apart.of(q.type)).mapToDouble(q -> way(q.midX(), q.midZ())).sorted().toArray();
        return outer.length == 0 ? outer = new double[]{14} : outer;
    }

    /** Which share of the houses is nearer than that. */
    private static double share(double[] w, double go) {
        int n = 0;
        while (n < w.length && w[n] < go) n++;
        return n / (double) w.length;
    }

    /** How far out something new is looked for: a plot beyond the outer houses, further when that failed; a town only as far as it needs ground. */
    double limit(int round, int k) {
        double[] w = outer();
        double loose = Math.max(34, w[(int) (0.93 * (w.length - 1))]) + 14, town = suburb ? 0 : town(k);
        return loose + town * (Math.min(loose, 1.06 * compact(k + 3) + 8) - loose) + 16 * round + 2.5 * idle;
    }

    /** 0 for a village, 1 for a town, which fills the ground round its square with back lanes and yards before it goes on along the roads. */
    private double town(int k) {
        return closed || heart(k) > 0 ? (closed ? 1 : 0.7) * Math.max(0, Math.min(1, (k - 20) / 10.0)) : 0;
    }

    /** One house in ten stands along the roads outside all the same. */
    private boolean suburb;

    /** One more dwelling. */
    private boolean house(int k) {
        if (!waiting.isEmpty()) {
            Spot w = waiting.remove(0);
            if (open(w, BuildingType.HOUSE, 0, k)) return true;
        }
        if (beads(k)) return true;
        // the wall of a terrace was built for the houses behind it
        List<Way> up = new ArrayList<>();
        for (Way w : lines) if (w.hill) up.add(w);
        if (!up.isEmpty() && rand() < 0.45 && above(up, k)) return true;
        if (rand() < town(k)) backLane(k);
        // the water front is the best address of a port, and a good one beside a bridge
        if (waterside() && k >= 5 && rand() < (harbour != null ? 0.5 : k < 14 ? 0.15 : 0.32)) {
            int[] h = atWater(k);
            if (inRow(k, BuildingType.values()[h[0]], h[1], true)) return true;
        }
        if (k >= 16 && (closed || heart(k) > 0) && rand() < (closed ? 0.86 : 0.5 + 0.34 * Math.min(1, (Math.max(k, founded) - 60) / 40.0))) {
            int[] h = heart(k) > 0 ? null : dwelling(0.2, k);
            if (inRow(k, h == null ? null : BuildingType.values()[h[0]], h == null ? 0 : h[1], false)) return true;
        }
        suburb = rand() < 0.1;
        for (int round = 0; round < 3; round++) {
            int most = 0;
            for (Spot o : seeds(BuildingType.HOUSE, k, round)) {
                if (most++ > 26) break;
                double here = here(o.x, o.z, k);
                int[] h = dwelling(here, k);
                BuildingType b = BuildingType.values()[h[0]];
                if (o.way == null) {
                    if (open(o, b, h[1], k)) return true;
                    continue;
                }
                if (front(o.way, o.i, o.side, b, h[1], here, k)) return true;
                if (front(o.way, o.i, o.side, inRows(here, k) ? narrow() : BuildingType.COTTAGE, 0, here, k)) return true;
            }
        }
        return false;
    }

    /** The rows that are asked for room, null for all that there are. */
    private List<Way> asked;

    /** A house on one of the terraces: the rows behind a retaining wall. */
    boolean above(List<Way> rows, int k) {
        asked = rows;
        int[] h = dwelling(0.3, k);
        boolean done = inRow(k, BuildingType.values()[h[0]], h[1], false) || inRow(k, inRows(0.3, k) ? narrow() : BuildingType.COTTAGE, 0, false);
        asked = null;
        return done;
    }

    /** Gives the ground of a building back. */
    abstract void unbuild(Plot q);

    /** Takes back the lines from {@code from} on and the plots from {@code had} on: a terrace that came to nothing. */
    void forget(int from, int had) {
        while (plots.size() > had) {
            unbuild(plots.get(plots.size() - 1));
            plots.remove(plots.size() - 1);
        }
        while (lines.size() > from) lines.remove(lines.size() - 1);
        spent.keySet().removeIf(e -> e >> 24 >= 30000 + from);
    }

    /** A public building, workshop or farm building. */
    private boolean special(BuildingType b, int k) {
        suburb = false;
        switch (b) {
            case BOAT_SHED -> {
                return harbour != null && boatShed();
            }
            case WATERMILL, WASH_HOUSE, TANNERY -> {
                return bankPlot(b);
            }
            case GUARDROOM, ARMOURY -> {
                return watch(b, k);
            }
            default -> {
                if (Trades.outlying(b)) return outpost(b);
            }
        }
        if (b == BuildingType.TAVERN && harbour != null && inRow(k, b, size(b, rand()), true)) return true;
        if (b == BuildingType.SHOP_HOUSE && (closed || heart(k) > 0) && k >= 12 && inRow(k, b, rand() < 0.6 ? 0 : 1, harbour != null && rand() < 0.4)) return true;
        if (b == BuildingType.WAREHOUSE) return inRow(k, b, down(b, stores(rand())), true);
        if (b == BuildingType.TENEMENT && Math.max(k, founded) >= 70 && rand() < 0.3) return inRow(k, b, new int[]{2, 1, 0}, false);
        if (b == BuildingType.TENEMENT || b == BuildingType.PASSAGE_HOUSE) return inRow(k, b, rand() < 0.6 ? 0 : 1, false);
        boolean first = true;
        for (Plot q : plots) if (!q.gone && (q.type == b || b == BuildingType.CHURCH && (q.type == BuildingType.TOWN_CHURCH || q.type == BuildingType.MINSTER))) first = false;
        if (b == BuildingType.CHURCH && first) {
            // as large as the place can pay for, a size smaller where that finds no ground
            int size = founded < 18 ? 0 : founded < 24 ? 1 : founded < 31 ? 2 : founded < 42 ? 3 : 4;
            size = Math.max(0, Math.min(4, size + (wealth < 0.35 ? -1 : wealth > 0.8 ? 1 : 0)));
            if (founded >= 70 && wealth > 0.8 && leading() && seat(BuildingType.MINSTER, 0, k)) return true;
            if (founded >= 40 && wealth > 0.6 && seat(BuildingType.TOWN_CHURCH, 0, k)) return true;
            for (int e = size; e >= 0; e--) if (seat(b, e, k)) return true;
            return false;
        }
        int v = switch (b) {
            case CHURCH -> rand() < 0.5 ? 1 : 0;
            case CHAPEL -> founded >= 14 ? 0 : rand() < 0.5 ? 1 : 2;
            case TOWN_HALL -> founded >= 80 ? 1 : 0;
            case HOUSE_TALL -> merchants(rand());
            default -> size(b, rand());
        };
        return seat(b, v, k);
    }

    /** A size that suits the place: larger where more people live and where they are better off. */
    private int size(BuildingType b, double die) {
        return b.sizeFor(0.5 * wealth + 0.5 * Math.max(0, Math.min(1, (founded - 6) / 60.0)), die);
    }

    /** A size and all smaller ones, the largest first. */
    private static int[] down(BuildingType b, int v) {
        int[] all = new int[b.variants()];
        int n = 0;
        for (int e = v; e >= 0; e = smaller(b, e)) all[n++] = e;
        return Arrays.copyOf(all, n);
    }

    /** The size of a warehouse: rich merchants and long quays fill the large ones. */
    private int stores(double die) {
        int shore = 0;
        for (Quay q : quays) if (!q.land) shore += q.length();
        return BuildingType.WAREHOUSE.sizeFor(Math.min(1, 0.45 * wealth + 0.55 * shore / 160.0), die);
    }

    /** The next smaller size of a building, -1 for the smallest. */
    private static int smaller(BuildingType b, int v) {
        int best = -1, area = b.width(v) * b.depth(v);
        for (int e = 0; e < b.variants(); e++) if (b.width(e) * b.depth(e) < area && (best < 0 || b.width(e) * b.depth(e) > b.width(best) * b.depth(best))) best = e;
        return best;
    }

    /**
     * The room of the watch and the armoury. The first watch sits at the gate, at the bridge or at the quay, a second one at
     * another of these; the armoury lies beside the barracks, or beside the hall.
     */
    private boolean watch(BuildingType b, int k) {
        List<double[]> at = new ArrayList<>();
        for (Plot q : plots) {
            if (q.gone) continue;
            if (b == BuildingType.ARMOURY && q.type == b) return true;
            if (q.type == BuildingType.BARRACKS) at.add(0, new double[]{q.midX(), q.midZ()});
            else if (b == BuildingType.ARMOURY && (q.type == BuildingType.TOWN_HALL || q.type == BuildingType.VILLAGE_HALL || q.type == BuildingType.MARKET_HALL)) at.add(new double[]{q.midX(), q.midZ()});
        }
        if (b == BuildingType.GUARDROOM) {
            if (harbour != null) at.add(0, new double[]{harbour.px(harbour.first, 0), harbour.pz(harbour.first, 0)});
            for (Way w : ways) if (w.rank == 0) for (Route.Span sp : w.r.spans) for (int i : new int[]{sp.i0(), sp.i1()}) at.add(0, new double[]{w.r.x[i], w.r.z[i]});
            for (Way w : ways) if (w.link != null && w.gate >= 0 && w.link.cls <= RoadNetwork.TRUNK) at.add(0, new double[]{w.r.x[w.gate], w.r.z[w.gate]});
            if (arch != null) at.add(0, new double[]{arch.r.x[archAt], arch.r.z[archAt]});
        }
        for (double[] o : at) {
            boolean kept = false;
            for (Plot q : plots) if (!q.gone && q.type == b && Math.hypot(q.midX() - o[0], q.midZ() - o[1]) < 60) kept = true;
            if (kept || way(o[0], o[1]) > span(Math.max(8, k)) * 1.5) continue;
            for (int far = 6; far <= 30; far += 4)
                for (Way w : ways) {
                    if (w.rank < 0) continue;
                    for (int i = 4; i < w.r.n - 4; i += 2) {
                        double d = Math.hypot(w.r.x[i] - o[0], w.r.z[i] - o[1]);
                        if (d > far || d <= far - 4 || w.r.spanAt(i) != null) continue;
                        int v = size(b, rand()), side = rand() < 0.5 ? -1 : 1;
                        double here = here(w.r.x[i], w.r.z[i], k);
                        if (front(w, i, side, b, v, here, k) || front(w, i, -side, b, v, here, k)) return true;
                    }
                }
        }
        return at.isEmpty();
    }

    /** Whether no town on the roads from here is larger: only such a one has a minster. */
    private boolean leading() {
        for (RoadNetwork.PlacedLink o : RoadNetwork.enabled() ? RoadNetwork.linksOf(s) : List.<RoadNetwork.PlacedLink>of()) {
            SettlementIndex.Settlement n = o.l().a.id() == s.id() ? o.l().b : o.l().a;
            if (n.buildings() > s.buildings() || n.buildings() == s.buildings() && n.id() > s.id()) return false;
        }
        return true;
    }

    /** Looks for ground for a building along the streets, the best places first. */
    boolean seat(BuildingType b, int v, int k) {
        for (int round = 0; round < 3; round++) {
            int most = 0;
            for (Spot o : seeds(b, k, round)) {
                if (o.way == null || most++ > 24) continue;
                double here = here(o.x, o.z, k);
                int less = smaller(b, v);
                if (front(o.way, o.i, o.side, b, v, here, k) || less >= 0 && front(o.way, o.i, o.side, b, less, here, k)) return true;
            }
        }
        return false;
    }

    /** Whether another street or a square opens beside a way there. */
    boolean mouthAt(Way w, int i, int side) {
        double h = w.r.heading(i) + side * Math.PI / 2, half = w.r.halfAt(i);
        for (double off = half + 3; off < half + 6.5; off += 1.5) if (!l.walkable((int) Math.floor(w.r.x[i] + Math.cos(h) * off), (int) Math.floor(w.r.z[i] + Math.sin(h) * off))) return false;
        return true;
    }

    /** Ends of rows where nothing found a place, with the entry of the last try: they are left alone for a while. */
    private final Map<Long, int[]> spent = new HashMap<>();

    private long end(Way w, int side, int step, double at) {
        return ((long) (w.rank < 0 ? 30000 + lines.indexOf(w) : w.owner) << 24 | (long) Math.round(2 * at) << 2 | (side > 0 ? 2 : 0) | (step > 0 ? 1 : 0));
    }

    private boolean full(Way w, int side, int step, double at) {
        int[] f = spent.get(end(w, side, step, at));
        return f != null && f[0] > 1 && l.now - f[1] < 14;
    }

    /** How likely an alley stays open beside the last of so many houses in a row. */
    private static final double[] PASSAGE = {0.03, 0.05, 0.08, 0.12, 0.3, 0.55, 0.8, 1};

    /** How many houses stand wall to wall behind one end of a row, that one counted. */
    private static int run(Way w, int side, int step, Front f) {
        int n = 1;
        double at = step > 0 ? f.a0 : f.a1;
        for (boolean on = f.plot.type != BuildingType.PASSAGE_HOUSE; on && n < 9; ) {
            on = false;
            for (Front o : w.fronts)
                if (o != f && o.side == side && Math.abs((step > 0 ? o.a1 : o.a0) - at) < 1.2) {
                    f = o;
                    at = step > 0 ? o.a0 : o.a1;
                    n++;
                    on = f.plot.type != BuildingType.PASSAGE_HOUSE;
                    break;
                }
        }
        return n;
    }

    /** What stands on the water front: narrow houses of all widths, and among them stores and the houses of merchants. */
    private int[] atWater(int k) {
        double u = rand(), q = rand(), rich = (harbour != null ? 0.16 : 0.1) * (0.5 + wealth) * Math.min(1, k / 20.0);
        BuildingType b = u < rich ? BuildingType.HOUSE_TALL : u < rich + 0.18 ? BuildingType.HOUSE : u < rich + 0.32 ? BuildingType.SHOP_HOUSE : BuildingType.ROW_HOUSE;
        return new int[]{b.ordinal(), switch (b) {
            case HOUSE_TALL -> merchants(q);
            case HOUSE -> q < 0.6 ? 0 : 1;
            case SHOP_HOUSE -> q < 0.5 ? 0 : 1;
            default -> (int) (q * 3);
        }};
    }

    /**
     * What stands in the closed middle of a town. By the square and on the main street, where ground is dearest, houses with
     * shops and those of merchants; in the lanes behind narrow houses; now and then a tenement, near the square but not on it.
     */
    private int[] middle(Way w, double go, int k) {
        double u = rand(), q = rand(), near = Math.max(0, 1 - go / heart(k));
        boolean square = w.rank == -1, main = w.rank <= 0;
        int flats = 0;
        for (Plot o : plots) if (!o.gone && o.type == BuildingType.TENEMENT) flats++;
        double let = Math.max(k, founded) >= 60 && !square && flats < 0.09 * k ? main ? 0.09 : 0.16 : 0, tall = (square ? 0.24 : main ? 0.12 : 0.03) * (0.4 + wealth), shop = square ? 0.36 : main ? 0.16 + 0.12 * near : 0.04;
        BuildingType b = u < let ? BuildingType.TENEMENT : u < let + tall ? BuildingType.HOUSE_TALL : u < let + tall + shop ? BuildingType.SHOP_HOUSE : u < let + tall + shop + 0.08 ? BuildingType.HOUSE : BuildingType.ROW_HOUSE;
        // (people of the steppe and the savanna live round a court; its wall and gate are the front, shops stand between)
        if (courts && near > 0.25 && (b == BuildingType.ROW_HOUSE || b == BuildingType.HOUSE || b == BuildingType.HOUSE_TALL)) b = u < let + tall + shop + 0.08 || q < 0.4 ? BuildingType.COURTYARD_HOUSE : q < 0.72 ? BuildingType.ROW_HOUSE : BuildingType.SHOP_HOUSE;
        return new int[]{b.ordinal(), switch (b) {
            case COURTYARD_HOUSE -> 0;
            case ROW_HOUSE -> courts ? 1 + (int) (rand() * 2) : (int) (q * 3);   // a court takes a plot of thirteen blocks
            case TENEMENT -> q < 0.5 ? 0 : q < 0.85 || Math.max(k, founded) < 70 ? 1 : 2;
            case HOUSE_TALL -> merchants(q);
            case HOUSE -> q < 0.6 ? 0 : 1;
            case SHOP_HOUSE -> q < 0.5 ? 0 : 1;
            default -> (int) (q * 3);
        }};
    }

    /** The size of a house that fills the rest of a row, or leaves enough for another one. */
    private static int fits(BuildingType b, int v, double room) {
        for (int e = 0; e < b.variants(); e++) {
            int c = (v + e) % b.variants();
            double left = room - b.width(c);
            if (left > -0.4 && left < 0.8 || left > 6.8) return c;
        }
        return v;
    }

    /**
     * Closes the rows of a town from the middle outwards: a narrow house against the end of a row that stands, or in a gap
     * between two. Now and then a passage of three columns stays open to the yards behind, where a lane may start later.
     * {@code water}: along the quays only.
     */
    private boolean inRow(int k, BuildingType want, int v, boolean water) {
        record End(double score, Way w, int side, int step, int i, Front f, double room) {
        }
        double heart = heart(k);
        List<End> ends = new ArrayList<>();
        List<Way> all = new ArrayList<>();
        if (asked != null) all.addAll(asked);
        else for (Way w : lines) if (w.rank == -2 && !w.hill || !water) all.add(w);
        if (!water && asked == null) for (Way w : ways) if (w.rank == 0 || w.rank == 1) all.add(w);
        for (Way w : all)
            for (int side = -1; side <= 1; side += 2) {
                if (w.only != 0 && w.only != side) continue;
                boolean quay = w.rank == -2, none = true;
                for (Front f : w.fronts) {
                    if (f.side != side) continue;
                    none = false;
                    for (int e = 0; e < 2; e++) {
                        double at = e == 0 ? f.a0 : f.a1, room = e == 0 ? at : w.r.length() - at;
                        for (Front o : w.fronts) if (o != f && o.side == side && (e == 0 ? o.a1 <= at + 0.6 : o.a0 >= at - 0.6)) room = Math.min(room, e == 0 ? at - o.a1 : o.a0 - at);
                        if (room < 6 || full(w, side, e == 0 ? -1 : 1, at)) continue;
                        int i = w.r.nearestArc(at);
                        double here = here(w.r.x[i], w.r.z[i], k);
                        boolean mid = way(w.r.x[i], w.r.z[i]) < heart;
                        if (quay ? !standing(w, Math.max(0, Math.min(w.r.n - 1, i + (e == 0 ? -7 : 7)))) : !mid && (!tight(here, k) || w.rank == 1 && here > 0.4 || town(k) > 0 && here * span(Math.max(8, k)) > 0.7 * compact(k + 3))) continue;
                        ends.add(new End((quay ? 0.7 : w.rank == 1 ? mid ? 1.1 : 1.4 : 1) * here + 0.12 * rand(), w, side, e == 0 ? -1 : 1, i, f, room));
                    }
                }
                // beyond the mouth of a lane a new row begins, where no corner house did
                if (heart > 0 && !quay) for (int i = 3; i < w.r.n - 3; i++) {
                    if (mouthAt(w, i, side) || w.r.spanAt(i) != null || way(w.r.x[i], w.r.z[i]) > heart) continue;
                    for (int step = -1; step <= 1; step += 2) {
                        if (!mouthAt(w, i - step, side) || full(w, side, step, w.r.s[i])) continue;
                        boolean taken = false;
                        for (Front f : w.fronts) taken |= f.side == side && w.r.s[i] + 9 * step > f.a0 && w.r.s[i] + 9 * step < f.a1 || f.side == side && w.r.s[i] + 2 * step > f.a0 && w.r.s[i] + 2 * step < f.a1;
                        if (!taken) ends.add(new End(1.1 * here(w.r.x[i], w.r.z[i], k) + 0.1 + 0.12 * rand(), w, side, step, i, null, 99));
                    }
                }
                if (!none || w.rank == 1 && heart == 0) continue;
                // the first house of a row: at the corner nearest to the middle
                int bi = -1;
                double bh = 9;
                for (int i = 3; i < w.r.n - 3; i += 2) {
                    double here = here(w.r.x[i], w.r.z[i], k);
                    if (here < bh && w.r.spanAt(i) == null && (!quay || standing(w, i))) {
                        bh = here;
                        bi = i;
                    }
                }
                if (bi < 0 || !quay && (heart > 0 && w.rank == 1 ? way(w.r.x[bi], w.r.z[bi]) > heart : !tight(bh, k))) continue;
                for (int step = quay ? -1 : bi > w.r.n / 2 ? -1 : 1; step <= 1; step += 2) {
                    ends.add(new End((quay ? 0.7 : 1) * bh + 0.12 * rand(), w, side, step, bi, null, 99));
                    if (!quay) break;
                }
            }
        ends.sort(Comparator.comparingDouble(e -> e.score));
        int most = 0;
        for (End e : ends) {
            if (most++ > (heart > 0 ? 36 : 22)) break;
            int[] gaps = {0};
            boolean mid = heart > 0 && e.w.rank != -2 && way(e.w.r.x[e.i], e.w.r.z[e.i]) < heart;
            BuildingType b = want;
            int v0 = v, v1 = whole ? v : 0;
            if (b == null) {
                int[] h = mid ? middle(e.w, way(e.w.r.x[e.i], e.w.r.z[e.i]), k) : dwelling(0.2, k);
                b = BuildingType.values()[h[0]];
                v0 = h[1];
            }
            if (e.f != null && e.f.plot.type == b && e.f.plot.variant == v0) v0 = (v0 + 1) % b.variants();   // no two alike side by side
            if (mid) v0 = fits(b, v0, e.room);
            if (e.f != null) {
                boolean passage = !b.joinable || !e.f.plot.type.joinable || SettlementIndex.unit(SettlementIndex.mix(e.f.plot.seed, e.step, 5)) < PASSAGE[Math.min(PASSAGE.length - 1, run(e.w, e.side, e.step, e.f) + (e.w.rank == -2 ? 1 : 0))];
                gaps = passage ? new int[]{3, 2} : new int[]{0, 3};
                // in the closed middle the way to the yards leads through a house
                if (passage && b.joinable && e.f.plot.type.joinable && (mid || e.w.rank == -2 && heart > 0)) {
                    int size = rand() < 0.6 ? 0 : 1;
                    if (plot(new Cursor(e.w, e.side, e.step, e.i, e.f), BuildingType.PASSAGE_HOUSE, size, 0, 0) || size > 0 && plot(new Cursor(e.w, e.side, e.step, e.i, e.f), BuildingType.PASSAGE_HOUSE, 0, 0, 0)) return true;
                }
            }
            if (b != BuildingType.ROW_HOUSE && mid && want == null) v1 = v0;   // a wide house that finds no room leaves the place to a narrow one
            for (int gap : gaps)
                for (int q = 0; q < (b.width(v0) > b.width(v1) ? 2 : 1); q++)
                    if (plot(new Cursor(e.w, e.side, e.step, e.i, e.f), b, q == 0 ? v0 : v1, gap, 0)) return true;
            if (mid && want == null) {
                BuildingType c = narrow();
                int n = fits(c, (int) (rand() * c.variants()), e.room);
                for (int gap : gaps)
                    for (int q = 0; q < c.variants(); q++) if (plot(new Cursor(e.w, e.side, e.step, e.i, e.f), c, (n + q) % c.variants(), gap, 0)) return true;
            }
            // where a row cannot begin at the very corner it begins a little further along
            if (e.f == null) for (int q = mid ? 1 : 3; q < 45; q += mid ? 1 : 3) {
                int i = e.i + e.step * q;
                if (i > 2 && i < e.w.r.n - 3 && plot(new Cursor(e.w, e.side, e.step, i, null), b, v0, 0, 0)) return true;
            }
            if (whole) continue;   // it is asked again for a smaller size
            int[] f = spent.computeIfAbsent(end(e.w, e.side, e.step, e.f == null ? e.w.r.s[e.i] : e.step < 0 ? e.f.a0 : e.f.a1), o -> new int[2]);
            f[0]++;
            f[1] = l.now;
        }
        // a large store stands by itself where the quay is still free; the rows grow towards it
        if (whole && water) for (Way w : all) for (int i = 3 + (int) (3 * rand()); i < w.r.n - 3; i += 3)
            if (standing(w, i) && plot(new Cursor(w, w.only != 0 ? w.only : 1, 1, i, null), want, v, 0, 0)) return true;
        return false;
    }

    /** The small chapel of a harbour town, its front to the water. */
    boolean quayChapel(int k) {
        whole = true;   // only this one: the other chapels turn their long side to the quay
        boolean done = inRow(k, BuildingType.CHAPEL, 3, true);
        whole = false;
        return done;
    }

    /** Starts the row of random numbers of one thing that is placed once. */
    void begin(int group) {
        rng = SettlementIndex.mix(s.seed() ^ 0x632BE59BD9B4E019L, group, 0);
    }

    /** The way from the middle to the outer houses, but for the farthest ones. */
    double edge() {
        double[] w = outer();
        return w[(int) (0.93 * (w.length - 1))];
    }

    /** Set while only the size drawn for a building will do. */
    private boolean whole;

    /** Asks every end of a row for the first of these sizes before the next is taken anywhere. */
    private boolean inRow(int k, BuildingType b, int[] sizes, boolean water) {
        for (int e = 0; e < sizes.length; e++) {
            whole = e < sizes.length - 1;
            boolean done = inRow(k, b, sizes[e], water);
            whole = false;
            if (done) return true;
        }
        return false;
    }

    /** The size of a merchants' house: room for a narrow front is found more often than for a wide one. */
    private static int merchants(double die) {
        return die < 0.35 ? 0 : die < 0.65 ? 2 : die < 0.8 ? 1 : die < 0.9 ? 4 : 3;
    }

    /** How far the end of a lane looks for another street, and how much longer the way round has to be before a path is worn. */
    private static final double REACH = 64, SPARES = 12;

    /**
     * Joins the ends of lanes to what lies near them. People take the short way: where a lane ends and there is free ground
     * between its end and another street, square, quay, passage or lane end, a path is worn across, the one first that saves
     * the longest way round. Looked at after every entry, so a gap that comes free is offered to the street before a new
     * house takes it. An end stays open only where water, a steep slope or somebody's house and yard is in the way.
     */
    private void link(int k) {
        if (k < 3) return;
        List<Way> open = new ArrayList<>();
        for (Way w : ways) {
            if (w.link != null || w.blind || w.joined || w.tries > 2 || w.r.n < 6 || w.age >= l.now - 1) continue;
            if (w.rank > 0 || k >= 10) open.add(w);
        }
        open.sort(Comparator.comparingInt((Way w) -> w.tries).thenComparingInt(w -> w.age).thenComparingInt(w -> w.owner));
        for (int q = 0; q < Math.min(4, open.size()); q++) {
            Way w = open.get(q);
            w.tries++;
            if (link(w, w.rank == 0 ? 44 : REACH)) return;
        }
    }

    /** A path from the end of a lane to where it saves most; false where the ground allows none. */
    private boolean link(Way w, double most) {
        int e = w.r.n - 1;
        double x = w.r.x[e], z = w.r.z[e];
        steps(x, z, (int) (5 * most));
        List<double[]> to = new ArrayList<>();   // what it saves less what it costs, x, z, how far
        for (Way o : ways) {
            for (int i = o.link == null ? 1 : 14; i < o.r.n - (o == w ? 24 : 1); i += 2) if (o.r.spanAt(i) == null) worth(to, x, z, o.r.x[i], o.r.z[i], most);
        }
        for (Way o : lines) for (int i = 2; i < o.r.n - 2; i += 2) if (o.rank == -1 || standing(o, i)) worth(to, x, z, o.r.x[i], o.r.z[i], most);
        for (Plot o : plots) if (!o.gone && o.type == BuildingType.PASSAGE_HOUSE) worth(to, x, z, o.wx(o.side == 'L' ? 2 : o.w - 3, o.d + 1) + 0.5, o.wz(o.side == 'L' ? 2 : o.w - 3, o.d + 1) + 0.5, most);
        to.sort(Comparator.<double[]>comparingDouble(c -> -c[0]).thenComparingDouble(c -> c[1]).thenComparingDouble(c -> c[2]));
        List<double[]> seen = new ArrayList<>();
        next:
        for (double[] m : to) {
            if (seen.size() > 7) break;
            for (double[] o : seen) if (Math.hypot(m[1] - o[1], m[2] - o[2]) < 9) continue next;
            seen.add(m);
            Route.Params r = laneParams();
            r.half = 1;
            r.grade = 0.4;
            r.most = 3.8 * m[3] + 30;
            Route f = m[3] < 9 ? Route.through(t, r, new double[]{x, z}, new double[]{m[1], m[2]}) : find(r, x, z, Double.NaN, m[1], m[2], Double.NaN);
            if (f == null || f.length() > 1.7 * m[3] + 8 || m[3] < 9 && !across(f)) continue;
            Way on = lay(w.rank == 0 ? 1 : 2, f, w.r.y[e], Double.NaN, true, 4, null, RoadNetwork.PATH);
            if (on == null) continue;
            on.joined = true;
            on.from = w;
            w.joined = true;
            return true;
        }
        return false;
    }

    private void worth(List<double[]> to, double x, double z, double tx, double tz, double most) {
        double d = Math.hypot(tx - x, tz - z);
        if (d < 5 || d > most) return;
        int f = foot[t.near((int) Math.floor(tx), (int) Math.floor(tz))];
        double round = f > 0 ? 0.82 * f : 4 * most, saves = round - d;
        if (saves > SPARES + 0.8 * d) to.add(new double[]{saves - 1.2 * d, tx, tz, d});
    }

    /** Whether a short straight path runs over free ground only, and not up a wall. */
    private boolean across(Route f) {
        for (int i = 0; i < f.n; i++) {
            int x = (int) Math.floor(f.x[i]), z = (int) Math.floor(f.z[i]);
            if (!l.free(x, z) && !l.walkable(x, z)) return false;
            if (i > 0 && Math.abs(t.ground(x, z) - t.ground((int) Math.floor(f.x[i - 1]), (int) Math.floor(f.z[i - 1]))) > 1) return false;
        }
        return true;
    }

    /** Why a lane still ends in the open, by what lies between its end and the nearest street it does not lead to. */
    private String ends(Way w) {
        int e = w.r.n - 1;
        double x = w.r.x[e], z = w.r.z[e], bd = 1e9, bx = 0, bz = 0;
        steps(x, z, (int) (5 * REACH));
        List<double[]> to = new ArrayList<>();
        for (Way o : ways) for (int i = 1; i < o.r.n - 1; i += 2) if (o != w && o.r.spanAt(i) == null) worth(to, x, z, o.r.x[i], o.r.z[i], REACH);
        for (double[] c : to) if (c[3] < bd) {
            bd = c[3];
            bx = c[1];
            bz = c[2];
        }
        if (to.isEmpty()) return "no other street near";
        int wet = 0, house = 0, yard = 0;
        double steep = 0;
        for (double u = 2; u < bd - 1; u++) {
            int cx = (int) Math.floor(x + (bx - x) * u / bd), cz = (int) Math.floor(z + (bz - z) * u / bd);
            byte g = l.at(cx, cz);
            if (t.wet(cx, cz)) wet++;
            else if (g == Layout.PLOT) house++;
            else if (g == Layout.YARD || g == Layout.GARDEN) yard++;
            steep = Math.max(steep, Math.abs(t.ground((int) Math.floor(x + (bx - x) * (u + 2) / bd), (int) Math.floor(z + (bz - z) * (u + 2) / bd)) - t.ground(cx, cz)));
        }
        return wet > 0 ? "water" : house > 0 ? "a house" : yard > 0 ? "a yard" : steep > 2 ? "a steep slope" : "another reason";
    }

    /** Whether a kind of building may face a way there. */
    private boolean suits(BuildingType b, Way w, double here, double go, int round) {
        boolean main = w.rank <= 0;
        return switch (b.siting) {
            case CENTRE, SQUARE -> {
                boolean first = true;
                for (Plot q : plots) if (!q.gone && q.type == b) first = false;
                // the great churches need open ground before them
                int before = w.plaza == null ? 0 : Math.min(w.plaza.w, w.plaza.h);
                if (b == BuildingType.MINSTER && (w.rank != -1 || before < 25 || w.r.length() < 34) || b == BuildingType.TOWN_CHURCH && (w.rank != -1 || before < 15)) yield false;
                // each to the square that was laid out for it
                Plaza.Kind own = b == BuildingType.CHURCH || b == BuildingType.TOWN_CHURCH || b == BuildingType.MINSTER ? Plaza.Kind.CHURCH : b == BuildingType.TOWN_HALL || b == BuildingType.VILLAGE_HALL ? Plaza.Kind.HALL : null;
                if (own != null && round < 2 && w.rank == -1 && w.plaza != null && w.plaza.kind != own) for (Plaza q : plazas) if (q.kind == own) yield false;
                if (w.rank == -1 && w.plaza != null && w.plaza.kind == Plaza.Kind.CHURCH && own == Plaza.Kind.HALL && round < 2) yield false;
                // church and hall look at each other across the square
                if (w.rank == -1 && great(b)) for (Front f : w.fronts) if (great(f.plot.type)) yield false;
                yield !first ? here < 0.95 && here > 0.3 : hasSquare() && round < 2 ? w.rank == -1 : here < 0.7 && main && w.rank != -2;
            }
            case MAIN_STREET -> main && here < (round < 1 ? 0.8 : 1.2);
            case NEAR_CENTRE -> b == BuildingType.HOUSE_TALL ? here < 0.7 + 0.15 * round && (round < 1 ? w.rank == -1 || w.rank == 0 : main || round > 1) : b.dwelling() || here < 0.7;
            case EDGE, EDGE_WOODLAND, HIGH_EDGE, SLOPE, PLOT -> share(outer(), go) > (round < 1 ? 0.6 : 0.45) && here > 0.3 && w.street();
            default -> true;
        };
    }

    /** The buildings that rule a square. */
    private static boolean great(BuildingType b) {
        return b == BuildingType.CHURCH || b == BuildingType.TOWN_CHURCH || b == BuildingType.MINSTER || b == BuildingType.TOWN_HALL || b == BuildingType.VILLAGE_HALL;
    }

    /** What the way counts in a town, against company, view and level ground. */
    private static final double TOWN = 12;

    /** Draws places, along the streets and on open ground, the best first. */
    private List<Spot> seeds(BuildingType b, int k, int round) {
        List<Spot> out = new ArrayList<>();
        double limit = limit(round, k), town = suburb || b.farm() || b.siting == BuildingType.Siting.EDGE || b.siting == BuildingType.Siting.EDGE_WOODLAND || b.siting == BuildingType.Siting.HIGH_EDGE ? 0 : town(k), all0 = compact(k + 3);
        double open = !b.dwelling() || p.form == Form.PLANNED ? 0 : switch (p.form) {
            case STREET -> 0.06;
            case GREEN -> 0.15;
            case HAMLET -> 0.25;
            default -> k <= 24 ? 0.35 : k % 4 == 3 ? 1 : 0.45;   // a town fills the land between its roads
        };
        // what outgrows the size it was laid out for fills the land beside its street, whatever it began as
        if (open > 0) open = Math.max(open, 0.5 * Math.min(1, (k - Math.max(14, founded)) / 14.0));
        if (count() < 4 && idle < 5) open = 0;
        open *= 1 - 0.8 * town(k);   // a town lays out its lanes from street to street
        // when nothing along the streets is left to build on, new lanes open up the ground behind
        int press = b.dwelling() && k >= 6 ? Math.max(0, idle - 2) : 0;
        if (press > 0) open = Math.max(open, 0.8);
        List<Way> all = new ArrayList<>(lines);
        all.addAll(ways);
        double sum = 0;
        double[] w = new double[all.size()];
        for (int q = 0; q < w.length; q++) {
            Way a = all.get(q);
            int in = 0;
            for (int i = 0; i < a.r.n; i += 4) if (way(a.r.x[i], a.r.z[i]) < limit && (a.rank != -2 || standing(a, i))) in++;
            sum += w[q] = in * (a.street() ? 1 : 2);
        }
        int n = draws * (1 + round) + 6 + (int) (90 * town);   // in a town few good places stay unseen
        for (int d = 0; d < n; d++) {
            double u = rand() * sum;
            int q = 0;
            while (q < w.length - 1 && (u -= w[q]) > 0) q++;
            Way a = all.get(q);
            int i = (int) (rand() * a.r.n), side = a.only != 0 ? a.only : rand() < 0.5 ? -1 : 1;
            if (a.r.spanAt(i) != null || a.link != null && a.r.s[i] < 10 || a.rank == -2 && !standing(a, i) || a.held && k <= 3 && b.siting != BuildingType.Siting.SQUARE && b.siting != BuildingType.Siting.CENTRE) continue;
            double h = a.r.heading(i);
            if (rand() < open) {
                // in the open: off the street by more than a plot
                double off = 22 + (36 + 3 * press) * rand(), on = 30 * (rand() - 0.5), x = a.r.x[i] - Math.sin(h) * side * off + Math.cos(h) * on, z = a.r.z[i] + Math.cos(h) * side * off + Math.sin(h) * on;
                if (way(x, z) > limit + 14 || !roomy(x, z, 8)) continue;
                double to = toStreet(x, z);
                if (to < (closed ? 26 : 21) - Math.min(6, press) || to > 58 + 3 * press) continue;   // nearer it would stand in somebody's garden
                double v = interest(b, x, z, 0.55 - (to - 24) / 45, k, false);
                // a new lane costs work, a third of a block's walk for every block of it
                if (v > 0) out.add(new Spot(v + town * (TOWN * (1 - (way(x, z) + 0.33 * to) * (0.92 + 0.16 * rand()) / all0) - v), null, 0, 0, x, z));
                continue;
            }
            double off = a.r.halfAt(i) + 8, x = a.r.x[i] - Math.sin(h) * side * off, z = a.r.z[i] + Math.cos(h) * side * off, go = way(x, z);
            // forges and ovens leave the closed middle to the shops
            if (round < 2 && go < heart(k) && !b.joinable && b.siting != BuildingType.Siting.CENTRE && b.siting != BuildingType.Siting.SQUARE) continue;
            if (go > limit || !suits(b, a, here(x, z, k), go, round) || !l.free((int) Math.floor(x), (int) Math.floor(z))) continue;
            double v = interest(b, x, z, a.rank < 0 ? 1.3 : a.rank == 0 ? 1 : 0.8, k, a.rank == -2);
            // rows close up before the next plot along the road is taken
            if (v > 0 && (closed || go < heart(k)) && b.joinable) for (Front f : a.fronts) if (f.side == side && f.plot.type.joinable && Math.min(Math.abs(a.r.s[i] - f.a0), Math.abs(a.r.s[i] - f.a1)) < 9) {
                v += 0.9 * (1.1 - here(x, z, k));
                break;
            }
            if (v > 0) out.add(new Spot(v + town * (0.25 * v + TOWN * (1 - go * (0.92 + 0.16 * rand()) / all0) - v), a, i, side, x, z));
        }
        out.sort(Comparator.comparingDouble(o -> -o.score));
        return out;
    }

    /** Whether a line along a quay is street there already. */
    boolean standing(Way w, int i) {
        return l.walkable((int) Math.floor(w.r.x[i]), (int) Math.floor(w.r.z[i]));
    }

    private boolean roomy(double x, double z, int r) {
        int xi = (int) Math.floor(x), zi = (int) Math.floor(z);
        for (int dz = -r; dz <= r; dz += 4) for (int dx = -r; dx <= r; dx += 4) if (!l.free(xi + dx, zi + dz)) return false;
        return true;
    }

    private double toStreet(double x, double z) {
        double d = 999;
        for (Way w : ways) for (int i = 0; i < w.r.n; i += 2) d = Math.min(d, Math.hypot(w.r.x[i] - x, w.r.z[i] - z));
        if (hasSquare()) d = Math.min(d, Math.max(Math.abs(x - midX()) - qw / 2.0, Math.abs(z - midZ()) - qh / 2.0));
        return d;
    }

    // ================================================================================================ lanes

    /** The next street of a town runs this far off, at least and at most. */
    private static final int NEAR = 24, FAR = 92;

    /**
     * A back lane of a town: it joins two streets between which the way round is long, through ground where houses find
     * room on both its sides, the nearer to the middle the sooner. Where a lane comes in from the other side already it
     * meets that one, so that some of the junctions are crossings. So the ground between the roads becomes blocks with
     * yards inside, as long as there is such ground within the place.
     */
    private boolean backLane(int k) {
        record At(Way w, int i, double x, double z, Access gap) {
        }
        record Lane(double score, At a, At b) {
        }
        double most = 0.92 * compact(k + 3) + 6;
        List<At> at = new ArrayList<>(), from = new ArrayList<>();
        int room = 0;   // free fronts along the lanes there are
        for (Access g : gaps) {
            double x = g.w.r.x[g.i], z = g.w.r.z[g.i];
            if (way(x, z) < most) at.add(new At(g.w, g.i, x, z, g));
        }
        from.addAll(at);
        for (List<Way> ws : List.of(ways, lines))
            for (Way w : ws)
                for (int i = 4; i < w.r.n - 4; i += 5) {
                    double x = w.r.x[i], z = w.r.z[i], h = w.r.heading(i) + Math.PI / 2, off = w.r.halfAt(i) + 7;
                    if (w.r.spanAt(i) != null || w.link != null && w.r.s[i] < 14 || w.rank == -2 && !standing(w, i) || way(x, z) >= most) continue;
                    boolean any = false;
                    for (int side = -1; side <= 1; side += 2) {
                        if (w.only != 0 && w.only != side) continue;
                        if (w.rank != 0 && roomy(x + Math.cos(h) * side * off, z + Math.sin(h) * side * off, 4)) room++;
                        any |= exit(x, z, w.r.halfAt(i), h + (side > 0 ? 0 : Math.PI));
                    }
                    if (any) at.add(new At(w, i, x, z, null));
                }
        if (room > 14 || at.size() < 2) return false;
        List<Lane> all = new ArrayList<>();
        for (int q = 0; q < 10; q++) {
            At a = !from.isEmpty() && rand() < 0.75 ? from.remove((int) (rand() * from.size())) : at.get((int) (rand() * at.size()));
            boolean walked = false;
            for (At b : at) {
                double dx = b.x - a.x, dz = b.z - a.z, d = Math.hypot(dx, dz);
                if (d < NEAR || d > FAR || a.gap != null && turned(a.gap, dx, dz) || b.gap != null && turned(b.gap, -dx, -dz)) continue;
                int open = 0, free = 0, n = 0;
                for (double s = 8; s < d - 6; s += 4, n++) {
                    double x = a.x + dx / d * s, z = a.z + dz / d * s;
                    if (l.free((int) Math.floor(x), (int) Math.floor(z))) free++;
                    if ((n & 1) == 0) for (int e = -10; e <= 10; e += 20) if (roomy(x - dz / d * e, z + dx / d * e, 6)) open++;
                }
                if (free < 0.8 * n || open < 4) continue;
                if (!walked) steps(a.x, a.z, (int) (2.4 * FAR));
                walked = true;
                int net = foot[t.near((int) Math.floor(b.x), (int) Math.floor(b.z))];
                if (net > 0 && net < 2 * d) continue;
                double go = way((a.x + b.x) / 2, (a.z + b.z) / 2) / most;
                all.add(new Lane(open * (1.3 - go) - 0.05 * d + 1.5 * rand() + (a.gap != null ? 2 : 0) + (b.gap != null ? 2 : 0) + (opposite(a.w, a.i, b.x, b.z) != a.i ? 1.5 : 0) + (opposite(b.w, b.i, a.x, a.z) != b.i ? 1.5 : 0), a, b));
            }
        }
        all.sort(Comparator.comparingDouble(o -> -o.score));
        for (int q = 0; q < Math.min(6, all.size()); q++) {
            At a = all.get(q).a, b = all.get(q).b;
            if (a.gap != null) a.gap.tries++;
            if (b.gap != null) b.gap.tries++;
            if (!join(a.w, a.i, b.w, b.i)) continue;
            gaps.removeIf(g -> g == a.gap || g == b.gap);
            hold();
            return true;
        }
        // a way behind the houses that leads nowhere is built over in the end
        if (gaps.removeIf(g -> g.tries > 7 && way(g.w.r.x[g.i], g.w.r.z[g.i]) < 0.7 * most)) hold();
        return false;
    }

    /**
     * One more lane of a closed middle, laid with the founding. It leaves one street square, runs behind the houses that
     * will stand there, and turns once to come square to another one: so the blocks come out as deep as two rows of houses
     * back to back, about thirty blocks, and houses stand on all their sides.
     */
    private boolean inner(double most) {
        record At(Way w, int i, double x, double z, double hx, double hz) {
        }
        record Lane(double score, At a, At b, double x, double z) {
        }
        short[] off = offStreets();
        List<At> at = new ArrayList<>();
        for (List<Way> ws : List.of(ways, lines))
            for (Way w : ws)
                for (int i = 3; i < w.r.n - 3; i += 3) {
                    double x = w.r.x[i], z = w.r.z[i], h = w.r.heading(i);
                    if (w.r.spanAt(i) != null || way(x, z) >= most || w.rank == -2 && !standing(w, i) || w.link != null && w.r.s[i] < 14) continue;
                    for (int side = -1; side <= 1; side += 2)
                        if (apart(w, i, side, 27) && leaves(w, i, h + side * Math.PI / 2)) at.add(new At(w, i, x, z, -Math.sin(h) * side, Math.cos(h) * side));
                }
        List<Lane> all = new ArrayList<>();
        for (int q = 0; q < at.size(); q++)
            for (int e = q + 1; e < at.size(); e++) {
                At a = at.get(q), b = at.get(e);
                double dx = b.x - a.x, dz = b.z - a.z, d = Math.hypot(dx, dz), cross = a.hx * b.hz - a.hz * b.hx, vx, vz;
                if (d < 26 || d > 2.1 * most || a.w == b.w && Math.abs(a.w.r.s[a.i] - a.w.r.s[b.i]) < 1.3 * d) continue;
                if (a.hx * dx + a.hz * dz > 0.93 * d && -b.hx * dx - b.hz * dz > 0.93 * d) {
                    vx = (a.x + b.x) / 2;   // straight across
                    vz = (a.z + b.z) / 2;
                } else {
                    if (Math.abs(cross) < 0.35) continue;
                    double u = (dx * b.hz - dz * b.hx) / cross, v = (dx * a.hz - dz * a.hx) / cross;
                    if (u < 22 || v < 22 || u + v > 2.5 * most || a.hx * b.hx + a.hz * b.hz < -0.4 && u + v > 1.6 * d) continue;
                    vx = a.x + a.hx * u;
                    vz = a.z + a.hz * u;
                }
                double la = Math.hypot(vx - a.x, vz - a.z), lb = Math.hypot(vx - b.x, vz - b.z), len = la + lb, sum = 0, up = 0;
                int n = 0, last = Integer.MIN_VALUE;
                for (double u = 8; u < len - 7 && sum > -1e6; u += 4, n++) {
                    boolean f = u < la;
                    double k = f ? u / la : (len - u) / lb, sx = f ? a.x : b.x, sz = f ? a.z : b.z, edge = Math.min(u, len - u);
                    int x = (int) Math.floor(sx + (vx - sx) * k), z = (int) Math.floor(sz + (vz - sz) * k);
                    if (!l.free(x, z) || strand != null && edge > 18 && strand[t.i(x, z)]) {   // the ground by the water is for the row on the quay
                        sum = -1e9;
                        break;
                    }
                    int o = off[t.i(x, z)], g = t.ground(x, z);
                    sum += edge < 27 ? o >= 0.86 * (edge - 5) ? 0.6 : -1.6 : o >= 27 && o <= 38 ? 1 : o > 38 ? 0.6 : o >= 23 ? 0.2 : o >= 18 ? -1 : -3;
                    if (last != Integer.MIN_VALUE) up = Math.max(up, Math.abs(g - last));
                    last = g;
                }
                if (n < 4 || sum < 0.5 * n || up > 3) continue;
                double mid = way(vx, vz);
                if (mid > 1.1 * most) continue;
                // houses stand along the axes: a lane at a slant between them never closes
                double slant = (la * Math.abs(a.hx * a.hz) + lb * Math.abs(b.hx * b.hz)) / len;
                all.add(new Lane(sum / n + Math.min(1, n / 14.0) - 0.12 * up - 0.8 * mid / most - 1.4 * slant, a, b, vx, vz));
            }
        all.sort(Comparator.comparingDouble(o -> -o.score));
        for (int q = 0; q < Math.min(16, all.size()); q++) {
            Lane o = all.get(q);
            if (bent(o.a.w, o.a.i, o.b.w, o.b.i, o.x, o.z)) return true;
        }
        return false;
    }

    /** Whether no lane leaves a way on that side within {@code d} blocks. */
    private static boolean apart(Way w, int i, int side, double d) {
        for (double[] m : w.mouths) if (m[1] == side && Math.abs(m[0] - w.r.s[i]) < d) return false;
        return true;
    }

    /** Lays such a lane, a little out of true everywhere. */
    private boolean bent(Way a, int i, Way b, int j, double vx, double vz) {
        double ax = a.r.x[i], az = a.r.z[i], bx = b.r.x[j], bz = b.r.z[j], ha = square(a, i, vx, vz), hb = square(b, j, vx, vz);
        if (!leaves(a, i, ha) || !leaves(b, j, hb)) return false;
        double la = Math.hypot(vx - ax, vz - az), lb = Math.hypot(vx - bx, vz - bz);
        List<double[]> c = new ArrayList<>();
        c.add(new double[]{ax, az, ha});
        for (double u = 12; u < la + lb - 11; u += 9) {
            boolean f = u < la;
            double k = f ? u / la : (la + lb - u) / lb, x = f ? ax + (vx - ax) * k : bx + (vx - bx) * k, z = f ? az + (vz - az) * k : bz + (vz - bz) * k;
            c.add(new double[]{x + 4.4 * (rand() - 0.5), z + 4.4 * (rand() - 0.5)});
        }
        c.add(new double[]{bx, bz, hb + Math.PI});
        Route.Params q = laneParams();
        q.half = rand() < 0.4 ? 1.7 : 1.2;
        Route f = Route.through(t, q, c.toArray(new double[0][]));
        double end = f.length() - b.r.halfAt(j) - 3;
        for (int e = 0; e < f.n; e++) {
            if (f.s[e] <= a.r.halfAt(i) + 3 || f.s[e] >= end) continue;
            if (!l.free((int) Math.floor(f.x[e]), (int) Math.floor(f.z[e]))) return false;
        }
        Way lane = lay(1, f, levelAt(ax, az), levelAt(bx, bz), true, 5, null, RoadNetwork.PATH);
        if (lane == null) return false;
        lane.from = a;
        lane.joined = true;
        a.mouths.add(new double[]{a.r.s[i], Math.sin(ha - a.r.heading(i)) > 0 ? 1 : -1, l.now});
        b.mouths.add(new double[]{b.r.s[j], Math.sin(hb - b.r.heading(j)) > 0 ? 1 : -1, l.now});
        return true;
    }

    /** Blocks from each column to the nearest street, square or quay. */
    private short[] offStreets() {
        short[] d = new short[t.w * t.h];
        Arrays.fill(d, Short.MAX_VALUE);
        IntArrayFIFOQueue q = new IntArrayFIFOQueue();
        for (int i = 0; i < d.length; i++) if (Layout.walk(l.kind[i])) {
            d[i] = 0;
            q.enqueue(i);
        }
        while (!q.isEmpty()) {
            int i = q.dequeueInt(), cx = i % t.w, cz = i / t.w;
            if (d[i] > 60) continue;
            for (int e = 0; e < 4; e++) {
                int nx = cx + (e == 0 ? 1 : e == 1 ? -1 : 0), nz = cz + (e == 2 ? 1 : e == 3 ? -1 : 0), j = nz * t.w + nx;
                if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h || d[j] <= d[i] + 1) continue;
                d[j] = (short) (d[i] + 1);
                q.enqueue(j);
            }
        }
        return d;
    }

    /** Whether a gap opens to the other side than a direction. */
    private static boolean turned(Access g, double dx, double dz) {
        double h = g.w.r.heading(g.i) + g.side * Math.PI / 2;
        return Math.cos(h) * dx + Math.sin(h) * dz < 0.35 * Math.hypot(dx, dz);
    }

    /** A lane from one street to another; false where it finds no way or would keep company with a third. */
    private boolean join(Way a, int i, Way b, int j) {
        double bx = b.r.x[j], bz = b.r.z[j];
        i = opposite(a, i, bx, bz);
        j = opposite(b, j, a.r.x[i], a.r.z[i]);
        double ax = a.r.x[i], az = a.r.z[i], d = Math.hypot(b.r.x[j] - ax, b.r.z[j] - az);
        bx = b.r.x[j];
        bz = b.r.z[j];
        double ha = square(a, i, bx, bz), hb = square(b, j, ax, az);
        if (!leaves(a, i, ha) || !leaves(b, j, hb)) return false;
        Route.Params way = laneParams();
        way.most = 3.4 * d + 40;   // only a lane that goes there without a detour joins anything
        Route f = find(way, ax, az, ha, bx, bz, hb + Math.PI);
        if (f == null || f.length() < 16 || f.length() > 1.5 * d + 8) return false;
        int close = 0, n = 0, shore = 0;
        double end = f.length() - b.r.halfAt(j) - 3;
        for (int q = 0; q < f.n; q++) {
            if (f.s[q] <= a.r.halfAt(i) + 3 || f.s[q] >= end) continue;
            int x = (int) Math.floor(f.x[q]), z = (int) Math.floor(f.z[q]);
            if (l.walkable(x, z)) return false;
            if (strand != null && t.in(x, z) && strand[t.i(x, z)] && ++shore > 17) return false;   // across the front at the water, not along it
            if (f.s[q] < 16 || f.s[q] > end - 13 || (q & 1) != 0) continue;
            n++;
            if (toStreet(f.x[q], f.z[q]) < 13) close++;
        }
        if (close > 0.3 * n) return false;
        Way lane = lay(1, f, levelAt(ax, az), levelAt(bx, bz), true, 5, null, RoadNetwork.PATH);
        if (lane == null) return false;
        lane.from = a;
        lane.joined = true;
        if (f.length() > 54) accesses(lane);
        a.mouths.add(new double[]{a.r.s[i], Math.sin(ha - a.r.heading(i)) > 0 ? 1 : -1, l.now});
        b.mouths.add(new double[]{b.r.s[j], Math.sin(hb - b.r.heading(j)) > 0 ? 1 : -1, l.now});
        return true;
    }

    /** The heading square off a way towards a point. */
    private static double square(Way w, int i, double x, double z) {
        double h = w.r.heading(i);
        return h + (Math.sin(Math.atan2(z - w.r.z[i], x - w.r.x[i]) - h) > 0 ? Math.PI / 2 : -Math.PI / 2);
    }

    /** The sample straight across from a lane that comes in from the other side near by, else the one given. */
    private static int opposite(Way w, int i, double x, double z) {
        double side = Math.sin(Math.atan2(z - w.r.z[i], x - w.r.x[i]) - w.r.heading(i)) > 0 ? 1 : -1;
        for (double[] m : w.mouths) if (Math.abs(m[0] - w.r.s[i]) < 8 && m[1] * side < 0) return w.r.nearestArc(m[0]);
        return i;
    }

    /** Whether a lane can leave a way at a sample in heading {@code h}: no other mouth close by, and free ground before the houses. */
    private boolean leaves(Way w, int i, double h) {
        double half = w.r.halfAt(i), at = w.r.s[i], side = Math.sin(h - w.r.heading(i)) > 0 ? 1 : -1;
        if (w.only != 0 && side != w.only) return false;
        for (double[] m : w.mouths) {
            double d = Math.abs(m[0] - at);
            if (m[1] == side ? d < 12 : d < 7 && d > 1.2) return false;
        }
        return exit(w.r.x[i], w.r.z[i], half, h);
    }

    private boolean exit(double x, double z, double half, double h) {
        for (double k = half + 1.5; k < half + 7; k++)
            for (int e = -1; e <= 1; e++) if (!l.free((int) Math.floor(x + Math.cos(h) * k - Math.sin(h) * e), (int) Math.floor(z + Math.sin(h) * k + Math.cos(h) * e))) return false;
        return true;
    }

    /** A house in the open: first the lane that leads there, then the house at its end. */
    private boolean open(Spot o, BuildingType b, int v, int k) {
        if (!roomy(o.x, o.z, 4)) return false;
        Spot twin = k > 30 && waiting.isEmpty() ? twin(o, k) : null;
        double[] fork = twin == null ? null : fork(o, twin);
        Way stem = null, lane;
        if (fork == null) lane = reach(o.x, o.z, Double.NaN);
        else {
            stem = reach(fork[0], fork[1], fork[2]);
            if (stem == null) return false;
            stem.joined = true;
            lane = branch(stem, stem.r.n - 1, o.x, o.z, Double.NaN, true, Math.atan2(o.z - fork[1], o.x - fork[0]));
        }
        double here = here(o.x, o.z, k);
        if (lane == null || !atEnd(lane, b, v, here, k) && !atEnd(lane, inRows(here, k) ? narrow() : BuildingType.COTTAGE, 0, here, k)) {
            if (lane != null) undo(lane);
            if (stem != null) undo(stem);
            return false;
        }
        if (stem != null) waiting.add(twin);
        else if (!lane.joined) carryOn(lane);
        return true;
    }

    /** Another promising seed so near that both would start from the same point of the network. */
    private Spot twin(Spot o, int k) {
        double[] m = nearest(o.x, o.z);
        if (m == null) return null;
        for (int q = 0; q < 24; q++) {
            double a = rand() * 2 * Math.PI, r = 18 + rand() * 24, x = o.x + Math.cos(a) * r, z = o.z + Math.sin(a) * r;
            if (!roomy(x, z, 8) || toStreet(x, z) < 22 || interest(BuildingType.HOUSE, x, z, 0.3, k, false) < 0) continue;
            double[] e = nearest(x, z);
            if (e != null && Math.hypot(e[0] - m[0], e[1] - m[1]) < 14) return new Spot(0, null, 0, 0, x, z);
        }
        return null;
    }

    double[] nearest(double x, double z) {
        double bd = 70;
        double[] b = null;
        for (Way w : ways)
            for (int i = 2; i < w.r.n - 2; i += 2) {
                double d = Math.hypot(w.r.x[i] - x, w.r.z[i] - z);
                if (d < bd && w.r.spanAt(i) == null) {
                    bd = d;
                    b = new double[]{w.r.x[i], w.r.z[i]};
                }
            }
        return b;
    }

    /**
     * Where the common lane of two seeds forks: from the nearest point of the network it goes on along the sum of the unit
     * vectors to both, which bends it until it meets the line between them at a right angle. {x, z, heading there}.
     */
    private double[] fork(Spot a, Spot b) {
        double[] m = nearest((a.x + b.x) / 2, (a.z + b.z) / 2);
        if (m == null) return null;
        double x = m[0], z = m[1], h = 0;
        for (int q = 0; q < 90; q++) {
            double ax = a.x - x, az = a.z - z, bx = b.x - x, bz = b.z - z, la = Math.hypot(ax, az), lb = Math.hypot(bx, bz);
            if (la < 9 || lb < 9) return null;
            double ux = ax / la + bx / lb, uz = az / la + bz / lb, u = Math.hypot(ux, uz);
            if (u < 0.35) return Math.hypot(x - m[0], z - m[1]) < 14 || !roomy(x, z, 4) ? null : new double[]{x, z, h};
            h = Math.atan2(uz, ux);
            x += ux / u;
            z += uz / u;
        }
        return null;
    }

    /** A lane from the streets to a point: from the nearest place where one can branch off, or on from the end of a street. */
    private Way reach(double x, double z, double arrive) {
        return reach(x, z, arrive, Double.NaN);
    }

    /** A lane from the nearest fit place of a street to (x, z), which it reaches at a level of its own or at {@code level}. */
    Way reach(double x, double z, double arrive, double level) {
        arriving = level;
        try {
            return reaches(x, z, arrive);
        } finally {
            arriving = Double.NaN;
        }
    }

    private double arriving = Double.NaN;

    private Way reaches(double x, double z, double arrive) {
        List<double[]> from = new ArrayList<>();   // cost, way, sample
        for (int w = 0; w < ways.size(); w++) {
            Route r = ways.get(w).r;
            for (int i = 0; i < r.n; i += 2) {
                double d = Math.hypot(r.x[i] - x, r.z[i] - z);
                if (d < 64 && d > 8) from.add(new double[]{d + 0.7 * Math.abs(r.y[i] - t.ground((int) x, (int) z)) + 3 * ways.get(w).rank, w, i});
            }
        }
        for (int w = 0; w < lines.size(); w++) {
            Route r = lines.get(w).r;   // a lane begins at a square or a quay as well as at a street
            for (int i = 4; i < r.n - 4; i += 2) {
                double d = Math.hypot(r.x[i] - x, r.z[i] - z);
                if (d < 64 && d > 8 && standing(lines.get(w), i)) from.add(new double[]{d + 0.7 * Math.abs(r.y[i] - t.ground((int) x, (int) z)), -1 - w, i});
            }
        }
        from.sort(Comparator.comparingDouble(c -> c[0]));
        List<double[]> seen = new ArrayList<>();
        for (double[] c : from) {
            Way w = c[1] < 0 ? lines.get(-1 - (int) c[1]) : ways.get((int) c[1]);
            int i = (int) c[2];
            boolean again = false;
            for (double[] q : seen) if (Math.hypot(q[0] - w.r.x[i], q[1] - w.r.z[i]) < 7) again = true;
            if (again) continue;
            if (seen.size() > 5) break;
            boolean end = w.street() && !w.joined && i >= w.r.n - 4 && w.link == null;
            if (end) i = w.r.n - 1;
            if (!end && (i < 4 || i > w.r.n - 5 || w.r.spanAt(i) != null || w.link != null && w.r.s[i] < 14)) continue;
            if (!end) i = opposite(w, i, x, z);
            seen.add(new double[]{w.r.x[i], w.r.z[i]});
            double h = end ? w.r.heading(i) : square(w, i, x, z);
            Way lane = branch(w, i, x, z, arrive, end, h);
            if (lane != null) return lane;
        }
        return null;
    }

    /** A lane that leaves a way at sample {@code i} in heading {@code h}; {@code end}: it goes on from the way's end. */
    private Way branch(Way w, int i, double x, double z, double arrive, boolean end, double h) {
        double sx = w.r.x[i], sz = w.r.z[i], half = w.r.halfAt(i), at = w.r.s[i], side = Math.sin(h - w.r.heading(i)) > 0 ? 1 : -1;
        if (end ? w.only != 0 && side != w.only || !exit(sx, sz, half, h) : !leaves(w, i, h)) return null;
        Route f = find(laneParams(), sx, sz, h, x, z, arrive);
        if (f == null || f.length() < 10 || f.length() > 1.6 * Math.hypot(x - sx, z - sz) + 8) return null;
        for (int q = 0; q < f.n; q++) if (f.s[q] > half + 3 && l.walkable((int) Math.floor(f.x[q]), (int) Math.floor(f.z[q]))) {
            // the terrace it is meant to lead to: it ends at its edge
            if (Double.isNaN(arriving) || q < 8 || Math.hypot(f.x[q] - x, f.z[q] - z) > 14 || Math.abs(levelAt(f.x[q], f.z[q]) - arriving) > 0.1) return null;
            f = f.part(0, Math.min(q + 1, f.n - 1));
            break;
        }
        Way lane = lay(end && w.rank > 0 ? w.rank : Math.max(1, Math.min(2, w.rank + 1)), f, levelAt(sx, sz), arriving, false, 0, null, RoadNetwork.PATH);
        if (lane == null) return null;
        lane.from = w;
        lane.onward = end && !w.joined;
        if (end) w.joined = true;
        else w.mouths.add(new double[]{at, side, l.now});
        return lane;
    }

    private void undo(Way w) {
        ways.remove(w);
        for (int i = 0; i < l.kind.length; i++) if (l.owner[i] == w.owner && l.kind[i] == Layout.STREET) l.clear(i);
        if (w.from == null) return;
        w.from.mouths.removeIf(m -> m[2] == l.now);
        if (w.onward) w.from.joined = false;
    }

    /**
     * Carries a new lane on to other streets, where that saves a long way round: to the nearest one ahead within a cone, in
     * bigger places to those that have no other street between them and the lane's end.
     */
    private void carryOn(Way w) {
        int e = w.r.n - 1;
        double x = w.r.x[e], z = w.r.z[e], h = w.r.heading(e);
        List<double[]> to = new ArrayList<>();   // distance, x, z
        for (Way o : ways) {
            if (o == w) continue;
            for (int i = o.link == null ? 2 : 14; i < o.r.n - 2; i += 3) {
                double dx = o.r.x[i] - x, dz = o.r.z[i] - z, d = Math.hypot(dx, dz);
                if (d < 12 || d > 52 || o.r.spanAt(i) != null) continue;
                if (founded <= 30 && Math.abs(Math.IEEEremainder(Math.atan2(dz, dx) - h, 2 * Math.PI)) > 0.95) continue;
                to.add(new double[]{d, o.r.x[i], o.r.z[i]});
            }
        }
        to.sort(Comparator.comparingDouble(c -> c[0]));
        int links = 0, most = founded > 30 ? 2 : 1;
        for (int q = 0; q < to.size() && links < most; q++) {
            double[] c = to.get(q);
            boolean between = false;
            for (int u = 0; u < q && !between; u++) between = Math.hypot(to.get(u)[1] - c[1], to.get(u)[2] - c[2]) < c[0];
            if (between) continue;
            links++;
            if (rand() > linked || walk(x, z, c[1], c[2], 2.4 * c[0])) continue;
            Route.Params r = laneParams();
            r.grade = 0.22;
            Route f = find(r, x, z, founded <= 30 ? h : Double.NaN, c[1], c[2], Double.NaN);
            if (f == null || f.length() > 1.6 * c[0] + 8) continue;
            // not along the lane that is there already
            int close = 0;
            for (int i = 8; i < f.n - 6; i += 2) for (int j = 0; j < w.r.n - 8; j += 2) if (Math.hypot(f.x[i] - w.r.x[j], f.z[i] - w.r.z[j]) < 12) close++;
            if (close > 3) continue;
            Way on = lay(Math.min(2, w.rank + (rand() < 0.5 ? 0 : 1)), f, w.r.y[e], Double.NaN, true, 5, null, RoadNetwork.PATH);
            if (on == null) continue;
            on.joined = true;
            w.joined = true;
        }
    }

    /** Whether the streets already lead from one point to another within {@code most} blocks. */
    private boolean walk(double x0, double z0, double x1, double z1, double most) {
        steps(x0, z0, (int) (most * 1.15));
        return foot[t.near((int) Math.floor(x1), (int) Math.floor(z1))] > 0;
    }

    /** How many steps along the streets the columns lie from the point last asked for, that one 1; 0 farther off. */
    private int[] foot = new int[0], trail = new int[0];
    private int trod;

    private void steps(double x0, double z0, int most) {
        if (foot.length != l.kind.length) {
            foot = new int[l.kind.length];
            trail = new int[l.kind.length];
            trod = 0;
        }
        for (int q = 0; q < trod; q++) foot[trail[q]] = 0;
        int a = t.near((int) Math.floor(x0), (int) Math.floor(z0)), W = t.w;
        trail[0] = a;
        foot[a] = trod = 1;
        for (int q = 0; q < trod && foot[trail[q]] <= most; q++) {
            int i = trail[q], cx = i % W, cz = i / W;
            for (int e = 0; e < 4; e++) {
                int nx = cx + (e == 0 ? 1 : e == 1 ? -1 : 0), nz = cz + (e == 2 ? 1 : e == 3 ? -1 : 0), j = nz * W + nx;
                if (nx < 0 || nz < 0 || nx >= W || nz >= t.h || foot[j] != 0 || !Layout.walk(l.kind[j]) && !l.pass[j]) continue;
                foot[j] = foot[i] + 1;
                trail[trod++] = j;
            }
        }
    }

    // ================================================================================================ houses round open ground

    /** A house without a street: the open ground before its door joins other open ground along at least three columns, never by a corner only. */
    private boolean beads(int k) {
        if (k < 2 || p.form != Form.HAMLET && (p.form != Form.HILL || founded > 16) || rand() > (p.form == Form.HAMLET ? 0.5 : 0.35)) return false;
        int[] h = dwelling(0.8, k);
        BuildingType b = BuildingType.values()[h[0]];
        double bs = 0;
        Plot best = null;
        int deep = 0;
        for (int q = 0; q < 6 * draws; q++) {
            // near a house that stands already
            Plot by = plots.get((int) (rand() * plots.size()));
            if (by.gone) continue;
            int hx = (int) Math.floor(by.midX() + 44 * (rand() - 0.5)), hz = (int) Math.floor(by.midZ() + 44 * (rand() - 0.5));
            Direction d = Direction.from2DDataValue((int) (rand() * 4)), f = Direction.from2DDataValue((int) (rand() * 4));
            for (int e = 0; e < 14 && !l.walkable(hx, hz); e++) {
                hx -= d.getStepX();
                hz -= d.getStepZ();
            }
            if (f == d || !l.walkable(hx, hz) || l.at(hx, hz) == Layout.BRIDGE || !l.free(hx + d.getStepX(), hz + d.getStepZ())) continue;
            int cd = 3 + (int) (rand() * 3);
            Plot c = Plot.of(b, h[1], f, (l.lv[t.i(hx, hz)] + 1) >> 1);
            c.gy += (int) Math.round(Math.max(-1, Math.min(1, t.ground(hx + d.getStepX() * 7, hz + d.getStepZ() * 7) - c.gy)));
            // the column beyond the open ground there becomes one of this one's: of its outer row, or of one of its ends
            boolean ahead = f == d.getOpposite();
            int lz = ahead ? -cd : -1 - (int) (rand() * cd), lx = ahead ? (int) (rand() * c.w) : 0;
            if (!ahead && (c.wx(1, 0) - c.wx(0, 0)) * d.getStepX() + (c.wz(1, 0) - c.wz(0, 0)) * d.getStepZ() < 0) lx = c.w - 1;
            c.minX += hx + d.getStepX() - c.wx(lx, lz);
            c.minZ += hz + d.getStepZ() - c.wz(lx, lz);
            if (!buildable(c)) continue;
            int touch = 0;
            boolean ok = true;
            for (int z = -cd; z < 0 && ok; z++)
                for (int x = 0; x < c.w && ok; x++) {
                    int wx = c.wx(x, z), wz = c.wz(x, z);
                    ok = l.free(wx, wz) && Math.abs(t.ground(wx, wz) - c.gy) <= 2;
                    if (z > -cd && x > 0 && x < c.w - 1) continue;
                    for (Direction n : Direction.Plane.HORIZONTAL) if (l.walkable(wx + n.getStepX(), wz + n.getStepZ())) touch++;
                }
            if (!ok || touch < 3) continue;
            double v = interest(b, c.midX(), c.midZ(), 0.8, k, false);
            if (v > bs) {
                bs = v;
                best = c;
                deep = cd;
            }
        }
        if (best == null) return false;
        int id = add(best);
        garden(best, id, 0.8);
        for (int z = -deep; z < 0; z++)
            for (int x = 0; x < best.w; x++) {
                int wx = best.wx(x, z), wz = best.wz(x, z);
                l.claim(wx, wz, Layout.KERB, 2 * best.gy, 2000 + id);
                if (paved) l.surface(wx, wz, SettlementIndex.unit(SettlementIndex.mix(best.seed, wx, wz)) < 0.7 ? stones.sett() : stones.other(), stones.settSlab(), Things.s(Blocks.DIRT));
                else l.surface(wx, wz, Layout.noise(wx, wz, 5, s.seed()) < 0.55 ? Things.s(Blocks.DIRT_PATH) : Things.s(Blocks.COARSE_DIRT), null, Things.s(Blocks.DIRT));
            }
        return true;
    }

    // ================================================================================================ plots

    /** A building at a sample of a way: against the next front, or by itself. */
    private boolean front(Way w, int i, int side, BuildingType b, int v, double here, int k) {
        double at = w.r.s[i];
        Front before = null, after = null;
        for (Front f : w.fronts) {
            if (f.side != side) continue;
            if (at > f.a0 && at < f.a1) return false;
            if (f.a1 <= at && (before == null || f.a1 > before.a1)) before = f;
            if (f.a0 >= at && (after == null || f.a0 < after.a0)) after = f;
        }
        double db = before == null ? 999 : at - before.a1, da = after == null ? 999 : after.a0 - at, row = row(here);
        int set = setback(b, here);
        for (int e = 0; e < 2; e++) {
            boolean back = (db <= da) == (e == 0);
            Front f = back ? before : after;
            if (f == null || (back ? db : da) > 16) continue;
            boolean could = b.joinable && f.plot.type.joinable, join = could && rand() < row;
            Cursor c = new Cursor(w, side, back ? 1 : -1, w.r.nearestArc(back ? f.a1 : f.a0), f);
            int gap = join ? 0 : gap(b, v, here);
            if (plot(c, b, v, gap, join ? Math.min(set, 1) : set)) return true;
            if (!join && plot(c, b, v, gap + 3, set)) return true;
            if (!join && could && inRows(here, count()) && plot(c, b, v, 0, 0)) return true;
        }
        if (Math.min(da, db) < b.width(v) / 2.0) return false;
        int start = w.r.nearestArc(at - b.width(v) / 2.0);
        for (int e : new int[]{0, 3, -3, 6, -6}) if (plot(new Cursor(w, side, 1, Math.max(0, Math.min(w.r.n - 1, start + e)), null), b, v, 0, set)) return true;
        return false;
    }

    /** Chance that a house joins its neighbour. */
    private double row(double here) {
        return p.form == Form.HAMLET ? 0.15 : inRows(here, count()) ? 1.2 - here : tr == Tradition.STEPPE || tr == Tradition.BOREAL ? 0.25 - 0.3 * here : 0.35 - 0.4 * here;
    }

    /**
     * Columns between two houses that do not touch. In the towns the frontages come out in quarters of one measure of
     * 8.5 blocks, as the frontages of old burgage plots do (Conzen 1960 found 28 to 32 feet and its fractions in Alnwick).
     */
    private int gap(BuildingType b, int v, double here) {
        if (inRows(here, count()) || p.form == Form.PLANNED) {
            double q = 8.5 / 4;
            int w = b.width(v), g = (int) Math.round(Math.ceil((w + 2) / q) * q) - w;
            return here > 0.55 ? g + (int) Math.round(q * (1 + (int) (rand() * (here > 0.75 ? 6 : 3)))) : g;
        }
        return 4 + (int) (rand() * (5 + 7 * here));
    }

    private int setback(BuildingType b, double here) {
        if (closed && here < 0.7 || core(here, count()) || b == BuildingType.SHOP_HOUSE || b == BuildingType.COURTYARD_HOUSE) return 0;
        if (b.farm() || !b.dwelling()) return 1;
        return (tr == Tradition.STEPPE ? 3 : 1) + (int) (rand() * 3);
    }

    /** A building at the end of a lane: across its end, or along one side. */
    private boolean atEnd(Way w, BuildingType b, int v, double here, int k) {
        int e = w.r.n - 1, side = rand() < 0.5 ? -1 : 1;
        if (rand() < (founded >= 20 ? 0.12 : 0.3) && across(w, b, v)) return true;
        for (int back = 0; back < 15; back += 2)
            for (int q = 0; q < 2; q++) if (plot(new Cursor(w, q == 0 ? side : -side, -1, Math.max(0, e - back), null), b, v, 0, setback(b, here))) return true;
        return false;
    }

    /** A building across the end of a lane, which stops at its door. */
    private boolean across(Way w, BuildingType b, int v) {
        int e = w.r.n - 1;
        Direction d = Things.dir(w.r.heading(e));
        int x = (int) Math.floor(w.r.x[e]), z = (int) Math.floor(w.r.z[e]);
        while (l.at(x, z) == Layout.STREET) {
            x += d.getStepX();
            z += d.getStepZ();
        }
        Plot q = Plot.of(b, v, d.getOpposite(), (int) Math.round(w.r.y[e]));
        q.minX = x - q.wx(q.w / 2, 0);
        q.minZ = z - q.wz(q.w / 2, 0);
        if (!buildable(q)) return false;
        garden(q, add(q), 0.8);
        w.joined = true;
        w.blind = true;
        return true;
    }

    /** Whether a building can stand there: free ground near its floor, and to every other building either a party wall or room to pass. */
    private boolean buildable(Plot q) {
        for (int lz = 0; lz < q.d; lz++)
            for (int lx = 0; lx < q.w; lx++) {
                int x = q.wx(lx, lz), z = q.wz(lx, lz);
                if (!open(q, x, z) || Math.abs(t.ground(x, z) - q.gy) > 6) return false;
            }
        if (!dry(q)) return false;
        for (int e = 0; e < 2; e++) {
            int touch = 0, tight = 0;
            for (int lz = 0; lz < q.d; lz++) {
                Plot n = plotAt(q.wx(e == 0 ? -1 : q.w, lz), q.wz(e == 0 ? -1 : q.w, lz));
                if (n != null) {
                    if (!n.type.joinable || !q.type.joinable || n.facing != q.facing && !atBack(n, q, e == 0 ? -1 : q.w, lz)) return false;
                    touch++;
                } else if (plotAt(q.wx(e == 0 ? -2 : q.w + 1, lz), q.wz(e == 0 ? -2 : q.w + 1, lz)) != null) tight++;
            }
            if (touch > 0 ? touch < 4 : tight > 0) return false;
        }
        for (int lx = 0; lx < q.w; lx++)
            for (int k = 0; k < 2; k++) if (l.at(q.wx(lx, q.d + k), q.wz(lx, q.d + k)) == Layout.PLOT || l.at(q.wx(lx, -1 - k), q.wz(lx, -1 - k)) == Layout.PLOT) return false;
        return true;
    }

    /** Whether a column beside a plot belongs to the back wall of a corner house on the same street. */
    private static boolean atBack(Plot n, Plot q, int lx, int lz) {
        if (n.type != BuildingType.CORNER_HOUSE || n.facing.getAxis() == q.facing.getAxis()) return false;
        int k = n.d - 1, x = q.wx(lx, lz), z = q.wz(lx, lz);
        return n.facing.getAxis() == Direction.Axis.Z ? z == n.wz(0, k) : x == n.wx(0, k);
    }

    /** Free ground, and not the frontage of a quay unless the plot faces it. */
    private boolean open(Plot q, int x, int z) {
        return l.free(x, z) && (held == null || !held[t.i(x, z)]) && (q.way != null && q.way.rank == -2 || strand == null || !strand[t.i(x, z)] || late && inHeart(x, z, founded));
    }

    /** A gap in the fronts of a street, through which people drive to the fields behind: a sample and a side. */
    private static final class Access {
        final Way w;
        final int i, side;
        int tries;

        Access(Way w, int i, int side) {
            this.w = w;
            this.i = i;
            this.side = side;
        }
    }

    /** The gaps that no lane has taken yet, and the ground they keep. */
    private final List<Access> gaps = new ArrayList<>();
    boolean[] held;

    /**
     * Along the streets of the towns with closed fronts a gap stays open every 34 to 50 blocks on either side, in one case
     * of three straight across from each other. The lanes of a grown town begin in these old field ways.
     */
    private void accesses(Way w) {
        boolean in = w.link != null;   // such a way runs towards the middle
        for (int side = -1; side <= 1; side += 2) {
            double a = 24 + 12 * SettlementIndex.unit(SettlementIndex.mix(s.seed(), w.owner, side));
            for (int n = 0; a < w.r.length() - 16; n++) {
                int i = w.r.nearestArc(in ? w.r.length() - a : a);
                if (side > 0 && SettlementIndex.unit(SettlementIndex.mix(s.seed() + w.owner, n, 3)) < 0.34)
                    for (Access o : gaps) if (o.w == w && o.side < 0 && Math.abs(w.r.s[o.i] - w.r.s[i]) < 17) i = o.i;
                if (w.r.spanAt(i) == null && !inHeart(w.r.x[i], w.r.z[i], founded)) gaps.add(new Access(w, i, side));
                a += 34 + 16 * SettlementIndex.unit(SettlementIndex.mix(s.seed() + w.owner, side, 100 + n));
            }
        }
    }

    /** Marks the ground of the gaps: four columns wide, as deep as a house and its garden. */
    private void hold() {
        held = new boolean[t.w * t.h];
        for (Access a : gaps) {
            double h = a.w.r.heading(a.i) + a.side * Math.PI / 2, half = a.w.r.halfAt(a.i);
            for (double k = half; k < half + 26; k += 0.6)
                for (double e = -1.7; e <= 1.7; e += 0.6) {
                    int x = (int) Math.floor(a.w.r.x[a.i] + Math.cos(h) * k - Math.sin(h) * e), z = (int) Math.floor(a.w.r.z[a.i] + Math.sin(h) * k + Math.cos(h) * e);
                    if (t.in(x, z)) held[t.i(x, z)] = true;
                }
        }
    }

    /** The ground of the castle that the place runs; it is found without asking for this plan. */
    private Monasteries.Ground lord;

    /** Nobody builds where the castle of the place stands or may still grow to. */
    private void castle() {
        if (lord == null) return;
        for (int i = 0; i < lord.rows(); i++)
            for (int j = 0; j < lord.columns(); j++) {
                if (lord.use()[i * lord.columns() + j] != 2) continue;
                for (int dz = 0; dz < lord.step(); dz++) for (int dx = 0; dx < lord.step(); dx++) keep(lord.x0() + j * lord.step() + dx, lord.z0() + i * lord.step() + dz, true);
            }
    }

    /** Marks the first dozen blocks behind the quays, as far as those will reach at the founding size. */
    private void strands() {
        strand = null;
        if (quays.isEmpty()) return;
        strand = new boolean[t.w * t.h];
        for (int b = 0; b < quays.size(); b++) {
            Quay q = quays.get(b);
            if (q.length() == 0 || q.land || q.river && founded < 14) continue;
            int half = (int) (wanted(b, founded) / 2) + 6;
            for (int a = Math.max(q.a0, landing(q) - half); a <= Math.min(q.a1, landing(q) + half); a++)
                if (q.could(a)) for (int k = q.frontAt(a) - q.deep - 11; k <= q.frontAt(a) - q.deep; k++) if (t.in(q.px(a, k), q.pz(a, k))) strand[t.i(q.px(a, k), q.pz(a, k))] = true;
        }
    }

    /** A guard's post on each waterfront where boats land: on the free strip by the landing, looking out over the water. */
    List<Trades.Post> watch(int n) {
        List<Trades.Post> out = new ArrayList<>();
        if (n < 13) return out;
        for (Quay q : quays) {
            if (q.land || q.kind == Quay.Kind.BANK || q.length() < 12) continue;
            for (int k = 0; k < 24; k++) {
                int a = landing(q) + ((k & 1) == 0 ? k / 2 : -(k + 1) / 2), d = q.mid(a), x = q.px(a, d), z = q.pz(a, d);
                if (!q.at(a) || !t.in(x, z) || !l.walkable(x, z) || l.taken(x, z)) continue;
                out.add(new Trades.Post("quay", x + 0.5, q.lvAt(a) / 2.0, z + 0.5, Math.atan2(q.sea.getStepZ(), q.sea.getStepX())));
                break;
            }
        }
        return out;
    }

    /** Where a quay began. */
    private int landing(Quay q) {
        return q.river ? 0 : q.first;
    }

    /** How long the street along the water is at {@code k} buildings. */
    private double wanted(int b, int k) {
        Quay q = quays.get(b);
        if (q.land) {   // a terrace goes on when what there is has filled with houses
            double full = 0;
            for (Way w : lines) if (w.hill) for (Front f : w.fronts) if (Math.abs(q.along(w.r.x[0], w.r.z[0]) - q.a0) < 12 && q.along(f.plot.midX(), f.plot.midZ()) >= q.a0 - 6 && q.along(f.plot.midX(), f.plot.midZ()) <= q.a1 + 6 && Math.abs(f.plot.gy - q.y) < 2) full += f.a1 - f.a0;
            return 13 + full;   // and room for the next one
        }
        return !q.river ? 34 + 2.4 * k : b == 0 || b == 2 ? 18 + 1.4 * k : farShare <= 0 ? 0 : 16 + 0.8 * k;
    }

    Plot plotAt(int x, int z) {
        if (l.at(x, z) != Layout.PLOT) return null;
        int id = l.owner[t.i(x, z)] - 1000;
        return id >= 0 && id < plots.size() ? plots.get(id) : null;
    }

    /** One plot at the cursor, {@code gap} columns after the last one and {@code set} rows behind the street's edge. */
    boolean plot(Cursor c, BuildingType b, int v, int gap, int set) {
        Route r = c.way.r;
        Direction forward = Things.dir(r.heading(c.i)), out = c.side > 0 ? forward.getClockWise() : forward.getCounterClockWise(), tv = c.step > 0 ? forward : forward.getOpposite();
        boolean ax = tv.getAxis() == Direction.Axis.X, cont = c.last != null && c.last.dir == forward;
        int sg = tv.getAxisDirection().getStep(), os = out.getAxisDirection().getStep(), w = b.width(v), d = b.depth(v);
        int p0 = (!cont ? (int) Math.floor(ax ? r.x[c.i] : r.z[c.i]) : c.step > 0 ? c.last.after : c.last.before) + sg * gap;
        // the street's edge before each column of the front
        int j = c.i, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, j0 = -1;
        while (j - c.step >= 0 && j - c.step < r.n && ((int) Math.floor(ax ? r.x[j] : r.z[j]) - p0) * sg > 0) j -= c.step;
        int[] edge = new int[w], lev = new int[w];
        for (int k = 0; k < w; k++) {
            int q = p0 + sg * k;
            while (j >= 0 && j < r.n && (q - (int) Math.floor(ax ? r.x[j] : r.z[j])) * sg > 0) j += c.step;
            if (j < 0 || j >= r.n || Math.abs((int) Math.floor(ax ? r.x[j] : r.z[j]) - q) > 1) return false;   // the street ends or turns away
            if (j0 < 0) j0 = j;
            int e = (int) Math.floor(ax ? r.z[j] : r.x[j]), m = 0;
            while (m < 9 && l.walkable(ax ? q : e, ax ? e : q)) {
                e += os;
                m++;
            }
            if (m == 0 || m == 9) return false;
            edge[k] = e;
            lev[k] = l.lv[t.near(ax ? q : e - os, ax ? e - os : q)];
            lo = Math.min(lo, e * os);
            hi = Math.max(hi, e * os);
        }
        if (hi - lo > 7) return false;
        int front = (hi + set) * os;
        if (cont && gap == 0 && Math.abs(front - c.last.line) == 1 && c.last.line * os >= hi) front = c.last.line;   // not a step of one block between two houses
        // the floor stands at the street's level before the door
        int lv = Integer.MIN_VALUE;
        for (int k = w / 3; k < w - w / 3; k++) lv = Math.max(lv, lev[k]);
        Plot q = Plot.of(b, v, out.getOpposite(), (lv + 1) >> 1);
        q.way = c.way;
        int pa = Math.min(p0, p0 + sg * (w - 1)), fa = os > 0 ? front : front - d + 1;
        q.minX = ax ? pa : fa;
        q.minZ = ax ? fa : pa;
        if (!buildable(q)) return false;
        for (int k = 0; k < w; k++)
            for (int e = edge[k]; (front - e) * os > 0; e += os) if (!l.free(ax ? p0 + sg * k : e, ax ? e : p0 + sg * k)) return false;
        if (b == BuildingType.CORNER_HOUSE && !flank(q) || b == BuildingType.PASSAGE_HOUSE && !lane(q)) return false;
        if (b == BuildingType.TAVERN) flank(q);   // at a corner its door looks both ways
        // the large churches stand on level ground
        if (d > 24) for (int lz = 0; lz < d; lz += 4) for (int lx = 0; lx < w; lx += 4) if (Math.abs(t.ground(q.wx(lx, lz), q.wz(lx, lz)) - q.gy) > 2) return false;
        q.rank = Math.max(0, c.way.rank);
        int id = add(q);
        if (b == BuildingType.CORNER_HOUSE || b == BuildingType.TAVERN && q.side != 0) secondFront(q, id);
        if (b == BuildingType.PASSAGE_HOUSE) through(q, id);
        double here = here(q, count());
        garden(q, id, here);
        forecourt(c.way, q, id, edge, lev, front, p0, sg, os, ax, paved && (here < 0.75 || set <= 2));
        double a0 = r.s[j0], a1 = r.s[j];
        int past = p0 + sg * w, prior = p0 - sg;
        q.front = new Front(q, Math.min(a0, a1), Math.max(a0, a1), c.side, forward, c.step > 0 ? past : prior, c.step > 0 ? prior : past, front);
        c.way.fronts.add(q.front);
        return true;
    }

    /** Free columns between a side of a corner house and the street along it, row by row; null where something stands between them. */
    private int[] beyond(Plot q, boolean left) {
        int[] g = new int[q.d];
        for (int lz = 0; lz < q.d; lz++) {
            int m = 0;
            while (m < 8) {
                int x = q.wx(left ? -1 - m : q.w + m, lz), z = q.wz(left ? -1 - m : q.w + m, lz);
                if (l.walkable(x, z)) break;
                if (!l.free(x, z)) return null;
                m++;
            }
            g[lz] = m;
        }
        return g;
    }

    /** Whether a street runs along one side of a corner house, near enough and level enough all the way back; that is its second front. */
    private boolean flank(Plot q) {
        double best = 1e9;
        for (int e = 0; e < 2; e++) {
            int[] g = beyond(q, e == 0);
            if (g == null) continue;
            int sum = 0, far = 0;
            boolean level = true;
            for (int lz = 1; lz < q.d; lz++) {
                sum += g[lz];
                if (g[lz] > 6) far++;
                else {
                    int lx = e == 0 ? -1 - g[lz] : q.w + g[lz];
                    level &= Math.abs(l.lv[t.near(q.wx(lx, lz), q.wz(lx, lz))] - 2 * q.gy) <= 3;
                }
            }
            if (far > 1 || !level || sum > 3.6 * q.d || sum >= best) continue;
            best = sum;
            q.side = e == 0 ? 'L' : 'R';
        }
        return best < 1e9;
    }

    /** Paves the wedge between a corner house and its second street, and lets the row along that street begin at the back of the house. */
    private void secondFront(Plot q, int id) {
        boolean left = q.side == 'L';
        int[] g = beyond(q, left);
        if (g == null) return;
        Way w = null;
        for (int lz = 0; lz < q.d; lz++)
            for (int m = 0; m <= g[lz] && m < 8; m++) {
                int lx = left ? -1 - m : q.w + m, x = q.wx(lx, lz), z = q.wz(lx, lz), i = t.near(x, z);
                if (m == g[lz]) {
                    if (w == null || lz == q.d / 2) for (Way o : ways) if (o.owner == l.owner[i]) w = o;
                    continue;
                }
                l.claim(x, z, Layout.KERB, 2 * q.gy, 2000 + id);
                if (paved) l.surface(x, z, stones.flag(), stones.flagSlab(), Things.s(Blocks.DIRT));
                else l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
                q.court.add(new int[]{x, z});
            }
        if (w == null || w == q.way) return;
        int lx = left ? 0 : q.w - 1, in = left ? 1 : -1;
        int i = w.r.nearest(q.wx(lx, 0) + 0.5, q.wz(lx, 0) + 0.5), j = w.r.nearest(q.wx(lx, q.d - 1) + 0.5, q.wz(lx, q.d - 1) + 0.5);
        Direction f = Things.dir(w.r.heading((i + j) / 2));
        if (i == j || f.getAxis() != q.facing.getAxis()) return;
        // from the second street into the house
        int dx = q.wx(lx + in, 0) - q.wx(lx, 0), dz = q.wz(lx + in, 0) - q.wz(lx, 0);
        int side = f.getClockWise().getStepX() * dx + f.getClockWise().getStepZ() * dz > 0 ? 1 : -1, sg = f.getAxisDirection().getStep();
        boolean x = f.getAxis() == Direction.Axis.X;
        int lo = x ? q.minX : q.minZ, hi = lo + (x ? q.sizeX() : q.sizeZ()) - 1;
        q.way2 = w;
        q.front2 = new Front(q, Math.min(w.r.s[i], w.r.s[j]), Math.max(w.r.s[i], w.r.s[j]), side, f, sg > 0 ? hi + 1 : lo - 1, sg > 0 ? lo - 1 : hi + 1, x ? q.wz(lx, 0) : q.wx(lx, 0));
        w.fronts.add(q.front2);
    }

    /** On which side the lane through a passage house can run: there has to be room behind it. */
    private boolean lane(Plot q) {
        boolean left = rand() < 0.5;
        for (int e = 0; e < 2; e++, left = !left) {
            boolean ok = true;
            for (int lz = 0; lz < 4 && ok; lz++)
                for (int k = 1; k <= 3 && ok; k++) {
                    int lx = left ? k : q.w - 1 - k, x = q.wx(lx, q.d + lz), z = q.wz(lx, q.d + lz);
                    ok = l.free(x, z) && Math.abs(t.ground(x, z) - q.gy) <= 1 + lz;
                }
            if (!ok) continue;
            q.side = left ? 'L' : 'R';
            return true;
        }
        return false;
    }

    /** The columns people walk through under a house, and the landing behind it, from where a lane may go on. */
    private void through(Plot q, int id) {
        for (int k = 1; k <= 3; k++) {
            int lx = q.side == 'L' ? k : q.w - 1 - k;
            for (int lz = 0; lz < q.d; lz++) l.pass[t.i(q.wx(lx, lz), q.wz(lx, lz))] = true;
            for (int lz = q.d; lz < q.d + 2; lz++) {
                int x = q.wx(lx, lz), z = q.wz(lx, lz);
                l.claim(x, z, Layout.KERB, 2 * q.gy, 2000 + id);
                if (paved) l.surface(x, z, stones.sett(), stones.settSlab(), Things.s(Blocks.DIRT));
                else l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
                q.court.add(new int[]{x, z});
            }
        }
    }

    /** A building standing alone at a sample of a way. */
    boolean plot(Way w, int i, int side, BuildingType b, int set) {
        return plot(new Cursor(w, side, 1, i, null), b, 0, 0, set);
    }

    /** Enters a plot in the layout. */
    int add(Plot q) {
        q.seed = SettlementIndex.mix(s.seed(), q.minX, q.minZ);
        q.age = l.now;
        q.out = way(q.midX(), q.midZ());
        int id = plots.size();
        plots.add(q);
        for (int lz = 0; lz < q.d; lz++)
            for (int lx = 0; lx < q.w; lx++) {
                int x = q.wx(lx, lz), z = q.wz(lx, lz);
                l.claim(x, z, Layout.PLOT, 2 * (q.type == BuildingType.HILL_CHAPEL ? t.ground(x, z) : q.gy), 1000 + id);   // (a hill is not levelled)
            }
        return id;
    }

    /** Lines along the back of a quay, the land to their right. */
    void quaySide(Quay q) {
        for (int a = q.a0; a <= q.a1; a++) {
            if (!q.could(a)) continue;
            int e = a;
            while (q.could(e + 1) && Math.abs(q.frontAt(e + 1) - q.frontAt(e)) <= 2) e++;
            if (e - a >= 6) {
                // one line for the whole length, bending with the bank
                int n = Math.max(1, (e - a) / 8);
                double[][] c = new double[n + 1][];
                for (int k = 0; k <= n; k++) {
                    int u = a + (e - a) * k / n, f = q.frontAt(u) - q.deep + 2;
                    c[k] = new double[]{q.px(u, f) + 0.5, q.pz(u, f) + 0.5};
                }
                Route r = Route.through(t, laneParams(), c);
                for (int k = 0; k < r.n; k++) r.y[k] = q.lvAt(q.along(r.x[k], r.z[k])) / 2.0;
                Way w = new Way(-2, 0, r, null, 1);
                w.hill = q.land;
                lines.add(w);
            }
            a = e;
        }
    }

    /** The strip between the street and a front: flagstones, or grass with a path to the door. */
    private void forecourt(Way w, Plot q, int id, int[] edge, int[] lev, int front, int p0, int sg, int os, boolean ax, boolean stone) {
        for (int k = 0; k < q.w; k++)
            for (int e = edge[k]; (front - e) * os > 0; e += os) {
                int pc = p0 + sg * k, x = ax ? pc : e, z = ax ? e : pc;
                if (l.at(x, z) != Layout.NONE || t.wet(x, z)) continue;
                q.court.add(new int[]{x, z});
                if (stone || Math.abs(k - (q.w - 1) / 2.0) <= 1.2) {
                    l.claim(x, z, Layout.KERB, lev[k], w.owner);
                    if (paved) l.surface(x, z, stones.flag(), stones.flagSlab(), Things.s(Blocks.DIRT));
                    else l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
                    if ((front - edge[k]) * os > 2) parcel[t.i(x, z)] = (short) (id + 1);
                } else {
                    if ((front - edge[k]) * os > 2) parcel[t.i(x, z)] = (short) (id + 1);
                    l.claim(x, z, Layout.YARD, 2 * (lev[k] >> 1), 1000 + id);
                    l.surface(x, z, Things.s(Blocks.GRASS_BLOCK), null, Things.s(Blocks.DIRT));
                }
            }
    }

    /** Gives a plot as many rows of garden as there is room for. */
    void garden(Plot q, int id, double here) {
        beds(q, id, inHeart(q.midX(), q.midZ(), count()) ? 0 : Math.min(q.type.gardenMax, closed && here < 0.5 ? 4 + (int) (rand() * 5) : 6 + (int) (rand() * 8)));
    }

    private void beds(Plot q, int id, int want) {
        int g = 0;
        Direction back = q.facing.getOpposite();
        rows:
        for (; g < want; g++) {
            // it ends before a brook that stands higher than the floor
            if (water(q.wx(0, q.d + g), q.wz(0, q.d + g), q.wx(q.w - 1, q.d + g), q.wz(q.w - 1, q.d + g)) > q.gy) break;
            for (int lx = 0; lx < q.w; lx++) {
                int x = q.wx(lx, q.d - 1) + back.getStepX() * (g + 1), z = q.wz(lx, q.d - 1) + back.getStepZ() * (g + 1);
                if (!open(q, x, z) || Math.abs(t.ground(x, z) - q.gy) > 5) break rows;
            }
        }
        if (g < 3) return;
        for (int k = 1; k <= g; k++)
            for (int lx = 0; lx < q.w; lx++) {
                int x = q.wx(lx, q.d - 1) + back.getStepX() * k, z = q.wz(lx, q.d - 1) + back.getStepZ() * k;
                l.claim(x, z, Layout.GARDEN, 2 * t.ground(x, z), 1000 + id);
            }
        if (q.facing == Direction.SOUTH) q.minZ -= g;
        if (q.facing == Direction.EAST) q.minX -= g;
        q.garden = g;
    }

    /** A dwelling for this distance from the centre: {type, variant}. */
    int[] dwelling(double here, int k) {
        double u = rand(), q = rand();
        BuildingType b = courts && core(here, k) ? (u < 0.6 ? BuildingType.COURTYARD_HOUSE : BuildingType.SHOP_HOUSE) : tight(here, k) ? (u < 0.84 ? BuildingType.ROW_HOUSE : u < 0.93 || wealth < 0.4 ? BuildingType.HOUSE : BuildingType.HOUSE_TALL) : switch (tr) {
            case COAST -> here < 0.5 ? (u < 0.6 ? BuildingType.ROW_HOUSE : u < 0.75 ? BuildingType.HOUSE : u < 0.87 && k > 14 ? BuildingType.HOUSE_TALL : BuildingType.ROW_HOUSE)
                    : here < 0.8 ? (u < 0.4 ? BuildingType.HOUSE : u < 0.6 ? BuildingType.COURTYARD_HOUSE : u < 0.85 ? BuildingType.ROW_HOUSE : BuildingType.COTTAGE)
                    : u < 0.5 ? BuildingType.HOUSE : u < 0.85 ? BuildingType.COTTAGE : BuildingType.CROFT;
            case INLAND -> here < 0.5 ? (u < 0.42 ? BuildingType.ROW_HOUSE : u < 0.62 ? BuildingType.HOUSE : u < 0.82 && k > 12 ? BuildingType.HOUSE_TALL : BuildingType.COURTYARD_HOUSE)
                    : here < 0.8 ? (u < 0.45 ? BuildingType.HOUSE : u < 0.75 ? BuildingType.COURTYARD_HOUSE : BuildingType.ROW_HOUSE)
                    : u < 0.55 ? BuildingType.HOUSE : u < 0.8 ? BuildingType.COTTAGE : BuildingType.CROFT;
            case DESERT, SAVANNA -> here < 0.6 ? (u < 0.45 ? BuildingType.COURTYARD_HOUSE : u < 0.75 && tr == Tradition.DESERT ? BuildingType.ROW_HOUSE : BuildingType.HOUSE)
                    : u < 0.5 ? BuildingType.HOUSE : u < 0.75 ? BuildingType.COURTYARD_HOUSE : BuildingType.COTTAGE;
            case HIGHLAND -> u < 0.14 && k >= 3 ? BuildingType.TOWER_HOUSE : u < 0.62 ? BuildingType.HOUSE : u < 0.75 && here < 0.4 ? BuildingType.HOUSE_TALL : BuildingType.COTTAGE;
            case STEPPE -> u < 0.55 ? BuildingType.HOUSE : u < 0.8 ? BuildingType.COTTAGE : here > 0.5 ? BuildingType.CROFT : BuildingType.HOUSE;
            default -> here < 0.35 && u < 0.2 && k > 14 ? BuildingType.HOUSE_TALL : u < 0.62 ? BuildingType.HOUSE : u < 0.9 ? BuildingType.COTTAGE : BuildingType.CROFT;
        };
        int v = switch (b) {
            case ROW_HOUSE -> q < 0.45 ? 0 : q < 0.8 ? 1 : 2;
            // the better off live near the middle
            default -> b.sizeFor(0.6 * wealth + 0.3 * (1 - Math.min(1, here)), q);
        };
        return new int[]{b.ordinal(), v};
    }

    // ================================================================================================ parcels

    /**
     * The parcel of a new building: from its share of the street it spreads backwards over free ground, as far as its fund
     * lasts. Distance is measured along the building's own axes, the greater of the two counting, so parcels come out
     * four-sided; climbing costs extra; water, streets and older parcels stop it.
     */
    void conquer(Plot q, int id) {
        if (q.gone || !q.type.counts() || q.type == BuildingType.MARKET_HALL) return;
        double here = Math.min(1, here(q, count()));
        boolean farm = q.type.farm() || q.type == BuildingType.FARMHOUSE || q.type == BuildingType.CROFT, home = q.type.dwelling();
        // in the middle of a town the ground beside a house stays free for the next one of the row
        boolean mid = inHeart(q.midX(), q.midZ(), count()), tight = closed && here < 0.6 || mid;
        int side = farm ? 7 : tight && q.type.joinable ? 0 : !home ? 2 : closed ? 5 : 5 + (int) (4 * here), own = q.d + q.garden;
        int deep = own + (farm ? 16 : !home ? 2 : mid ? 5 : tight(here, count()) ? 6 : closed && here < 0.5 ? 3 : 5 + (int) (7 * here)), W = q.w + 2 * side, D = deep + 1;
        double[] cost = new double[W * D];
        Arrays.fill(cost, 1e9);
        IntArrayFIFOQueue open = new IntArrayFIFOQueue();
        int wing = Math.max(0, Math.min(q.d - 1, q.type.frontWall));   // porch and steps stand before the parcel's front line
        for (int lz = 0; lz < own; lz++)
            for (int lx = 0; lx < q.w; lx++) {
                cost[lz * W + lx + side] = 0;
                open.enqueue(lz * W + lx + side);
            }
        while (!open.isEmpty()) {
            int i = open.dequeueInt(), cx = i % W, cz = i / W;
            for (int e = 0; e < 4; e++) {
                int nx = cx + (e == 0 ? 1 : e == 1 ? -1 : 0), nz = cz + (e == 2 ? 1 : e == 3 ? -1 : 0);
                if (nx < 0 || nz < 0 || nx >= W || nz >= D || nz < wing && (nx < side || nx >= side + q.w)) continue;
                int lx = nx - side, j = nz * W + nx, x = q.wx(lx, nz), z = q.wz(lx, nz);
                if (cost[j] == 0 || !open(q, x, z)) continue;
                double climb = t.ground(x, z) - t.ground(q.wx(cx - side, cz), q.wz(cx - side, cz));
                double across = lx < 0 ? -lx / (double) side : lx >= q.w ? (lx - q.w + 1) / (double) Math.max(1, side) : 0, back = Math.max(0, nz - own + 1) / (double) (deep - own + 1);
                double c = Math.max(Math.max(across, back), cost[i]) + 0.12 * climb * climb;
                if (c > 1 || c >= cost[j] - 1e-9) continue;
                cost[j] = c;
                open.enqueue(j);
            }
        }
        // no tongues: every column has neighbours of its own parcel on two sides that meet
        for (int round = 0; round < 3; round++)
            for (int i = 0; i < cost.length; i++) {
                if (cost[i] == 0 || cost[i] >= 1e9) continue;
                int cx = i % W, cz = i / W;
                if ((has(cost, W, D, cx - 1, cz) || has(cost, W, D, cx + 1, cz)) && (has(cost, W, D, cx, cz - 1) || has(cost, W, D, cx, cz + 1))) continue;
                cost[i] = 1e9;
            }
        for (int i = 0; i < cost.length; i++) {
            if (cost[i] >= 1e9) continue;
            int x = q.wx(i % W - side, i / W), z = q.wz(i % W - side, i / W), g = t.i(x, z);
            parcel[g] = (short) (id + 1);
            if (l.kind[g] == Layout.NONE) l.claim(x, z, Layout.YARD, 2 * t.ground(x, z), 1000 + id);
        }
    }

    @Override
    void giveUp(int c) {
        super.giveUp(c);
        parcel[c] = 0;
    }

    /** Ground that is open today and built on by an entry of the history still to come. */
    private boolean[] soon;

    /** How far back and to the side a yard of the closed middle reaches. */
    private static final double YARD = 15;

    /**
     * The ground behind the fronts of the closed middle. Nothing there is nobody's: as long as the place grows it stays
     * open for the next house of the row, but at any moment the houses that stand have divided it among themselves. Each
     * takes what lies nearest behind its back and beside it, measured along its own walls, so the yards come out
     * four-sided and end where the neighbour's begins; the wall round them ({@link Boundaries}) closes the gaps in the
     * rows. Stone lies close to the house, where people work and carts are unloaded; behind it are garden and grass.
     */
    private void courts() {
        double heart = heart(count());
        if (heart == 0) return;
        int w = t.w;
        List<Integer> of = new ArrayList<>();
        for (int id = 0; id < plots.size(); id++) {
            Plot q = plots.get(id);
            if (q.gone || q.water != 0 || !q.type.counts() || q.type == BuildingType.MARKET_HALL || q.type.ownGround() || way(q.midX(), q.midZ()) > heart + 6) continue;
            of.add(id);
            long h = SettlementIndex.mix(q.seed, 41, 7);
            if (q.type.dwelling() && q.garden == 0 && !q.kept && SettlementIndex.unit(h) < 0.4) beds(q, id, Math.min(q.type.gardenMax, 4 + (int) (h & 3)));
        }
        double[] cost = new double[w * t.h];
        int[] own = new int[w * t.h];
        Arrays.fill(cost, 1e9);
        java.util.PriorityQueue<double[]> open = new java.util.PriorityQueue<>(Comparator.<double[]>comparingDouble(c -> c[0]).thenComparingDouble(c -> c[1]).thenComparingDouble(c -> c[2]));
        for (int id : of) {
            Plot q = plots.get(id);
            for (int lz = 0; lz < q.d + q.garden; lz++) for (int lx = 0; lx < q.w; lx++) if (t.in(q.wx(lx, lz), q.wz(lx, lz))) {
                int i = t.i(q.wx(lx, lz), q.wz(lx, lz));
                cost[i] = 0;
                own[i] = id + 1;
                open.add(new double[]{0, id + 1, i});
            }
        }
        while (!open.isEmpty()) {
            double[] c = open.poll();
            int i = (int) c[2], id = (int) c[1];
            if (own[i] != id || c[0] > cost[i]) continue;
            Plot q = plots.get(id - 1);
            for (int s : new int[]{1, -1, w, -w}) {
                int j = i + s;
                if (j < 0 || j >= cost.length || Math.abs(j % w - i % w) > 1 || cost[j] == 0) continue;
                boolean mine = parcel[j] == id && l.kind[j] == Layout.YARD;
                if (!mine && (l.kind[j] != Layout.NONE || t.wy[j] != Terrain.DRY || l.reserved[j] && !(soon != null && soon[j]) || held != null && held[j])) continue;
                double far = beside(q, t.x0 + j % w, t.z0 + j / w), climb = t.g[j] - (cost[i] == 0 ? q.gy : t.g[i]), v = mine ? c[0] : Math.max(c[0], far) + 0.4 * climb * climb;
                if (far < 0 || v > YARD || v > cost[j] || v == cost[j] && id >= own[j]) continue;
                cost[j] = v;
                own[j] = id;
                open.add(new double[]{v, id, j});
            }
        }
        // no tongues
        for (int round = 0; round < 3; round++)
            for (int i = w; i < cost.length - w; i++) {
                if (own[i] == 0 || l.kind[i] != Layout.NONE) continue;
                if ((own[i + 1] == own[i] || own[i - 1] == own[i]) && (own[i + w] == own[i] || own[i - w] == own[i])) continue;
                own[i] = 0;
            }
        double good = paved ? 0.3 + 0.3 * wealth : 0.12;
        for (int i = 0; i < own.length; i++) {
            if (own[i] == 0 || l.kind[i] != Layout.NONE && (l.kind[i] != Layout.YARD || l.top[i] != null)) continue;
            int x = t.x0 + i % w, z = t.z0 + i / w;
            Plot q = plots.get(own[i] - 1);
            parcel[i] = (short) own[i];
            if (l.kind[i] == Layout.NONE) l.claim(x, z, Layout.YARD, 2 * t.g[i], 999 + own[i]);
            if (beside(q, x, z) <= (q.type.dwelling() ? 2 + (q.seed & 1) : 5)) trodden(x, z, good);
        }
        pockets(heart, good);
    }

    /** Blocks from the walls and beds of a plot, along its own axes; those to the side count more. Below 0 before its front. */
    private static double beside(Plot q, int x, int z) {
        int dx = x - q.wx(0, 0), dz = z - q.wz(0, 0), lz = -(dx * q.facing.getStepX() + dz * q.facing.getStepZ());
        int lx = dx * (q.wx(1, 0) - q.wx(0, 0)) + dz * (q.wz(1, 0) - q.wz(0, 0)), a = lx < 0 ? -lx : Math.max(0, lx - q.w + 1);
        return lz < 0 ? -1 : Math.max(1.4 * a, lz - q.d - q.garden + 1);
    }

    /** Ground people work on: setts where the place is paved, worn to gravel and earth. */
    private void trodden(int x, int z, double good) {
        double n = 0.65 * Layout.noise(x, z, 7, s.seed() ^ 0x33) + 0.35 * Layout.noise(x, z, 2.6, s.seed() ^ 0x77);
        l.surface(x, z, n < good ? stones.sett() : n < good + 0.12 ? Things.s(Blocks.GRAVEL) : n < 0.62 ? Things.s(Blocks.COARSE_DIRT) : n < 0.74 ? Things.s(Blocks.DIRT_PATH) : Things.s(Blocks.GRASS_BLOCK), null, Things.s(Blocks.DIRT));
    }

    /** Corners of the middle too small to be anybody's yard go with the street they open on. */
    private void pockets(double heart, double good) {
        int w = t.w;
        boolean[] seen = new boolean[w * t.h];
        for (int from = 0; from < seen.length; from++) {
            if (!pocket(from, heart) || seen[from]) continue;
            List<Integer> c = new ArrayList<>(List.of(from));
            seen[from] = true;
            boolean street = false;
            for (int k = 0; k < c.size() && c.size() < 400; k++) for (int s : new int[]{1, -1, w, -w}) {
                int j = c.get(k) + s;
                if (j < 0 || j >= seen.length) continue;
                street |= Layout.walk(l.kind[j]);
                if (seen[j] || !pocket(j, heart + 12)) continue;
                seen[j] = true;
                c.add(j);
            }
            if (!street || c.size() > 26) continue;
            for (int i : c) {
                l.claim(t.x0 + i % w, t.z0 + i / w, Layout.YARD, 2 * t.g[i], 0);
                trodden(t.x0 + i % w, t.z0 + i / w, good);
            }
        }
    }

    private boolean pocket(int i, double heart) {
        return l.kind[i] == Layout.NONE && t.wy[i] == Terrain.DRY && !l.reserved[i] && way(t.x0 + i % t.w, t.z0 + i / t.w) < heart;
    }

    /** As a town grows together the ground beside the houses of its middle is given up: there the next ones of the row will stand. */
    private void closeUp(int k) {
        for (int id = 0; id < plots.size(); id++) {
            Plot q = plots.get(id);
            if (q.gone || q.kept || q.water != 0 || q.front == null || q.type.farm() || (closed ? here(q, k) > 0.6 : !inHeart(q.midX(), q.midZ(), k))) continue;
            for (int lz = 0; lz < q.d + q.garden + 13; lz++)
                for (int lx = -10; lx < q.w + 10; lx++) {
                    if (lx >= 0 && lx < q.w) continue;
                    int x = q.wx(lx, lz), z = q.wz(lx, lz);
                    if (!t.in(x, z)) continue;
                    int i = t.i(x, z);
                    if (parcel[i] != id + 1 || l.kind[i] != Layout.YARD) continue;
                    l.clear(i);
                    parcel[i] = 0;
                }
        }
    }

    private static boolean has(double[] c, int w, int d, int x, int z) {
        return x >= 0 && z >= 0 && x < w && z < d && c[z * w + x] < 1e9;
    }

    // ================================================================================================ by the water and on the square

    /** Places without a square: a well and an old tree beside the way near the centre, there from the beginning. */
    private void middle() {
        for (int r = 3; r < 26; r++)
            for (int a = 0; a < 12; a++) {
                double g = a * Math.PI / 6 + (s.seed() & 7);
                int x = (int) Math.floor(p.centreX + Math.cos(g) * r), z = (int) Math.floor(p.centreZ + Math.sin(g) * r), y = t.ground(x, z);
                boolean ok = clear(x - 1, z - 1, 3, 3, Layout.NONE), beside = false;
                for (int dz = -2; dz <= 2; dz++)
                    for (int dx = -2; dx <= 2; dx++) {
                        if (l.walkable(x + dx, z + dz)) beside = true;
                        else if (Math.abs(t.ground(x + dx, z + dz) - y) > 1) ok = false;
                    }
                if (!ok || !beside || !well(x, z, y)) continue;
                for (int q = 4; q < 8; q++)
                    for (Direction d : Direction.Plane.HORIZONTAL) {
                        int ux = x + d.getStepX() * q, uz = z + d.getStepZ() * q;
                        if (!clear(ux - 1, uz - 1, 4, 4, Layout.NONE)) continue;
                        Things.tree(l, ux, uz, t.ground(ux, uz), Things.treeOf(pal, true, rand()), Things.Age.OLD, Things.Use.SQUARE, s.seed());
                        for (int dz = -1; dz <= 2; dz++) for (int dx = -1; dx <= 2; dx++) l.claim(ux + dx, uz + dz, Layout.THING, 2 * t.ground(ux + dx, uz + dz), 0);
                        return;
                    }
                return;
            }
    }

    /** Whether nothing stands on a rectangle and it is all of one kind. */
    boolean clear(int x0, int z0, int w, int h, byte kind) {
        for (int z = z0; z < z0 + h; z++)
            for (int x = x0; x < x0 + w; x++) if (l.at(x, z) != kind || l.taken(x, z)) return false;
        return true;
    }

    boolean well(int x, int z, int y) {
        Plot q = Plot.of(BuildingType.WELL, 0, Direction.SOUTH, y);
        q.minX = x - 1;
        q.minZ = z - 1;
        byte k = l.at(x, z);
        if (!clear(q.minX, q.minZ, q.w, q.d, k) || t.wet(x, z)) return false;
        add(q);
        for (int lz = 0; lz < q.d; lz++) for (int lx = 0; lx < q.w; lx++) l.take(q.minX + lx, q.minZ + lz);
        return true;
    }

    /** A boat shed past the ends of the quay: its back, with the slip, in the water. */
    private boolean boatShed() {
        Quay k = harbour;
        // beyond where the quay will end
        int half = (int) (wanted(0, founded) / 2), hi = Math.min(k.a1, landing(k) + half), lo = Math.max(k.a0, landing(k) - half);
        boolean done = false;
        strip(k, false);
        int v = size(BuildingType.BOAT_SHED, rand()), less = smaller(BuildingType.BOAT_SHED, v);
        for (int e = 2; e < 40 && !done; e++) done = shed(k, hi + 1 + e, v) || shed(k, lo - 1 - BuildingType.BOAT_SHED.width(v) - e, v);
        for (int e = 2; e < 40 && !done && less >= 0; e++) done = shed(k, hi + 1 + e, less) || shed(k, lo - 1 - BuildingType.BOAT_SHED.width(less) - e, less);
        strip(k, true);
        return done;
    }

    private boolean shed(Quay k, int a, int size) {
        Plot q = Plot.of(BuildingType.BOAT_SHED, size, k.sea.getOpposite(), k.waterY + 1);
        q.water = 'B';
        int lo = 999, hi = -1;
        for (int e = 0; e < q.w; e++) {
            int f = 4;
            while (f < 100 && t.in(k.px(a + e, f), k.pz(a + e, f)) && !t.wet(k.px(a + e, f), k.pz(a + e, f))) f++;
            if (f == 100 || !t.in(k.px(a + e, f), k.pz(a + e, f)) || t.wy[t.i(k.px(a + e, f), k.pz(a + e, f))] != k.waterY) return false;
            lo = Math.min(lo, f);
            hi = Math.max(hi, f);
        }
        if (hi - lo > 3) return false;
        q.minX = Math.min(k.px(a, lo - q.d), k.px(a + q.w - 1, lo - 1));
        q.minZ = Math.min(k.pz(a, lo - q.d), k.pz(a + q.w - 1, lo - 1));
        return level(q, 3) && withPath(q);
    }

    /** Whether a plot's ground is free, dry and within {@code most} of its floor, and no water at its edge stands higher than that. */
    boolean level(Plot q, int most) {
        return even(q, most) && dry(q);
    }

    /** Whether no water in a plot or beside it stands higher than its floor: a brook that falls along a house would run in. */
    private boolean dry(Plot q) {
        return water(q) <= q.gy;
    }

    private boolean even(Plot q, int most) {
        for (int lz = 0; lz < q.d; lz++)
            for (int lx = 0; lx < q.w; lx++) if (!l.free(q.wx(lx, lz), q.wz(lx, lz)) || Math.abs(t.ground(q.wx(lx, lz), q.wz(lx, lz)) - q.gy) > most) return false;
        return true;
    }

    /** The first block of air above the highest water in a plot and one block round it; far below everything where there is none. */
    int water(Plot q) {
        return water(q.minX, q.minZ, q.minX + q.sizeX() - 1, q.minZ + q.sizeZ() - 1);
    }

    private int water(int x0, int z0, int x1, int z1) {
        int high = Integer.MIN_VALUE;
        for (int z = Math.min(z0, z1) - 1; z <= Math.max(z0, z1) + 1; z++)
            for (int x = Math.min(x0, x1) - 1; x <= Math.max(x0, x1) + 1; x++) if (t.wet(x, z)) high = Math.max(high, t.wy[t.near(x, z)]);
        return high;
    }

    /** Watermill, wash-house or tannery with its back on a river bank, where there is one. */
    private boolean bankPlot(BuildingType b) {
        for (Quay q : quays) strip(q, false);
        int v = size(b, rand()), less = smaller(b, v);
        boolean done = byTheWater(b, v) || less >= 0 && byTheWater(b, less);
        for (Quay q : quays) strip(q, true);
        return done;
    }

    private boolean byTheWater(BuildingType b, int size) {
        short[] df = Trades.salt(b) ? t.seaDistance() : t.freshDistance();
        boolean trade = Trades.wet(b);
        List<Plot> found = new ArrayList<>();
        List<Double> rank = new ArrayList<>();
        double[] w0 = outer();
        double most = w0[w0.length - 1] + 70 + (trade ? 30 : 0);
        // the stretch where the street along the water will run belongs to the houses
        double[] mid = new double[quays.size()], kept = new double[quays.size()];
        for (int q = 0; q < mid.length; q++) {
            mid[q] = landing(quays.get(q));
            kept[q] = founded >= 14 ? wanted(q, founded) / 2 + 4 : 0;
        }
        for (int z = t.z0 + 24; z < t.z0 + t.h - 24; z += 3)
            for (int x = t.x0 + 24; x < t.x0 + t.w - 24; x += 3) {
                int f = df[t.i(x, z)];
                if (f < 2 || f > 7 || !l.free(x, z) || bank != null && bankAt(x, z) != 1) continue;
                double k = way(x, z) + SettlementIndex.unit(SettlementIndex.mix(s.seed() + b.ordinal(), x, z)) * 24;
                for (int q = 0; q < mid.length && k <= most; q++) if (Math.abs(quays.get(q).along(x, z) - mid[q]) < kept[q]) k += 1000;
                if (k > most) continue;
                if (trade) k += 70 * (1 - ground.worth(b, x, z, way(x, z)));
                if (k > most) continue;
                for (Direction w : Direction.Plane.HORIZONTAL) {
                    int e = 1;   // blocks to the water that way
                    while (e < 5 && !t.wet(x + w.getStepX() * e, z + w.getStepZ() * e)) e++;
                    if (e == 5) continue;
                    int wl = t.wy[t.i(x + w.getStepX() * e, z + w.getStepZ() * e)], bx = x + w.getStepX() * (e - 1), bz = z + w.getStepZ() * (e - 1);
                    Plot q = Plot.of(b, size, w.getOpposite(), wl + 1);
                    q.water = 'B';
                    boolean al = w.getAxis() == Direction.Axis.Z;
                    q.minX = al ? bx - q.w / 2 : w.getStepX() > 0 ? bx - q.d + 1 : bx;
                    q.minZ = !al ? bz - q.w / 2 : w.getStepZ() > 0 ? bz - q.d + 1 : bz;
                    int back = 0;
                    for (int lx = 0; lx < q.w; lx++) if (t.wet(q.wx(lx, q.d), q.wz(lx, q.d))) back++;
                    if (back < q.w / 2 || !even(q, 3)) continue;
                    // a brook may fall along the back of it: where it stands higher than the floor it would run in
                    int high = water(q);
                    if (high > q.gy + (b == BuildingType.WATERMILL ? 0 : 1)) continue;
                    q.gy = Math.max(q.gy, high);
                    int at = 0;
                    while (at < rank.size() && rank.get(at) < k) at++;
                    if (at > 7) continue;
                    rank.add(at, k);
                    found.add(at, q);
                }
            }
        for (int i = 0; i < Math.min(8, found.size()); i++) if (level(found.get(i), 3) && withPath(found.get(i))) return true;
        return false;
    }

    /** A pit, a workshop or a post out on the ground that suits it, with a path to the nearest street; false where there is none. */
    private boolean outpost(BuildingType b) {
        if (Trades.wet(b)) return bankPlot(b);
        boolean slope = b == BuildingType.QUARRY || b == BuildingType.MINE_ADIT, pit = b == BuildingType.MINE_ADIT || b == BuildingType.MINE_SHAFT;
        List<double[]> at = new ArrayList<>();   // worth, x, z
        for (int z = t.z0 + 28; z < t.z0 + t.h - 28; z += 5)
            for (int x = t.x0 + 28; x < t.x0 + t.w - 28; x += 5) {
                if (!l.free(x, z) || bank != null && bankAt(x, z) != 1) continue;
                double v = ground.worth(b, x, z, way(x, z)) * (0.9 + 0.1 * SettlementIndex.unit(SettlementIndex.mix(s.seed() + b.ordinal(), x, z)));
                if (v > 0.25) at.add(new double[]{v, x, z});
            }
        at.sort(Comparator.<double[]>comparingDouble(c -> -c[0]).thenComparingDouble(c -> c[1]).thenComparingDouble(c -> c[2]));
        List<double[]> seen = new ArrayList<>();
        for (double[] c : at) {
            boolean again = false;
            for (double[] q : seen) if (Math.hypot(q[1] - c[1], q[2] - c[2]) < 12) again = true;
            if (again) continue;
            seen.add(c);
            if (seen.size() > 14) return false;
            int x = (int) c[1], z = (int) c[2];
            if (pit && ground.ore(x, z) < 0.15) continue;
            // a pit opens downhill, everything else towards the nearest street
            double dx, dz;
            if (slope) {
                dx = t.ground(x - 8, z) - t.ground(x + 8, z);
                dz = t.ground(x, z - 8) - t.ground(x, z + 8);
            } else {
                double[] n = nearest(x, z);
                dx = (n == null ? p.centreX : n[0]) - x;
                dz = (n == null ? p.centreZ : n[1]) - z;
            }
            Direction to = Things.dir(Math.atan2(dz, dx));
            for (Direction f : slope ? new Direction[]{to} : new Direction[]{to, to.getClockWise(), to.getCounterClockWise()}) {
                Plot q = Plot.of(b, size(b, SettlementIndex.unit(SettlementIndex.mix(s.seed(), x, z))), f, 0);
                q.minX = x - (f.getAxis() == Direction.Axis.X ? q.d : q.w) / 2;
                q.minZ = z - (f.getAxis() == Direction.Axis.X ? q.w : q.d) / 2;
                int[] hs = new int[q.w];
                for (int lx = 0; lx < q.w; lx++) hs[lx] = t.ground(q.wx(lx, slope ? 1 : q.d / 2), q.wz(lx, slope ? 1 : q.d / 2));
                Arrays.sort(hs);
                q.gy = hs[q.w / 2];
                if (!level(q, slope ? 9 : 3) || !withPath(q)) continue;
                if (pit) {
                    ground.mine = q;
                    ground.ore(x, z);
                }
                return true;
            }
        }
        return false;
    }

    /** Where along {@code w} another way runs into it, a large number where it does not. */
    private double meets(Way w, Way o) {
        double at = 1e9;
        for (int e = 0; e < 2; e++) {
            int k = e == 0 ? 0 : o.r.n - 1, j = w.r.nearest(o.r.x[k], o.r.z[k]);
            if (Math.hypot(w.r.x[j] - o.r.x[k], w.r.z[j] - o.r.z[k]) < w.r.halfAt(j) + o.r.halfAt(k) + 3) at = Math.min(at, w.r.s[j]);
        }
        return at;
    }

    /** What the trades and camps of the place are, for whoever works or serves there. */
    List<Trades.Mark> trades() {
        List<Trades.Mark> out = new ArrayList<>();
        for (Plot q : plots) if (!q.gone && Trades.outlying(q.type)) out.add(new Trades.Mark(q.type, (int) q.midX(), q.gy, (int) q.midZ(), Math.max(q.w, q.d), ground.worth(q.type, (int) q.midX(), (int) q.midZ(), q.out)));
        return out;
    }

    /** The nearest points of streets and quays, at most three and well apart, that can be walked to over open ground. */
    private List<double[]> streetsNear(double x0, double z0) {
        final int R = 110, W = 2 * R + 1, ox = (int) Math.floor(x0) - R, oz = (int) Math.floor(z0) - R;
        List<double[]> out = new ArrayList<>();
        boolean[] seen = new boolean[W * W];
        IntArrayFIFOQueue q = new IntArrayFIFOQueue();
        q.enqueue(R * W + R);
        seen[R * W + R] = true;
        while (!q.isEmpty() && out.size() < 3) {
            int i = q.dequeueInt(), cx = i % W, cz = i / W, g = t.ground(ox + cx, oz + cz);
            for (int e = 0; e < 4; e++) {
                int nx = cx + (e == 0 ? 1 : e == 1 ? -1 : 0), nz = cz + (e == 2 ? 1 : e == 3 ? -1 : 0), j = nz * W + nx, x = ox + nx, z = oz + nz;
                if (nx < 0 || nz < 0 || nx >= W || nz >= W || seen[j] || !t.in(x, z)) continue;
                seen[j] = true;
                byte k = l.at(x, z);
                if (Layout.walk(k) && k != Layout.BRIDGE && k != Layout.KERB) {
                    boolean near = false;
                    for (double[] o : out) near |= Math.hypot(o[0] - x, o[1] - z) < 14;
                    if (!near && out.size() < 3) out.add(new double[]{x + 0.5, z + 0.5});
                } else if ((l.free(x, z) || Math.abs(nx - R) + Math.abs(nz - R) < 4) && Math.abs(t.ground(x, z) - g) <= 2) q.enqueue(j);
            }
        }
        return out;
    }

    /** Enters a building away from the streets, with a path from its front to the nearest street or quay; false where no path can be laid. */
    boolean withPath(Plot q) {
        double fx = q.wx(q.w / 2, -2) + 0.5, fz = q.wz(q.w / 2, -2) + 0.5, h = Math.atan2(q.facing.getStepZ(), q.facing.getStepX());
        int id = add(q);
        if (l.walkable((int) Math.floor(fx), (int) Math.floor(fz))) return true;
        List<double[]> to = streetsNear(fx, fz);
        for (int lz = -2; lz < 0; lz++)
            for (int lx = q.w / 2 - 1; lx <= q.w / 2 + 1; lx++) {
                int x = q.wx(lx, lz), z = q.wz(lx, lz);
                if (!l.free(x, z)) continue;
                l.claim(x, z, Layout.KERB, 2 * q.gy, 2000 + id);
                l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
            }
        Way path = null;
        for (int i = 0; i < to.size() && path == null; i++) {
            double[] c = to.get(i);
            // it leaves the door half turned towards where it goes, else it would come back round a sharp point
            double turn = Math.max(-1.2, Math.min(1.2, Math.IEEEremainder(Math.atan2(c[1] - fz, c[0] - fx) - h, 2 * Math.PI)));
            path = street(2, laneParams(), fx, fz, q.gy, h + turn, c[0], c[1], Double.NaN, Double.NaN, true, 4, null, RoadNetwork.PATH);
            if (path == null) path = street(2, laneParams(), fx, fz, q.gy, h, c[0], c[1], Double.NaN, Double.NaN, true, 4, null, RoadNetwork.PATH);
        }
        if (path != null) {
            path.joined = true;
            return true;
        }
        plots.remove(id);
        for (int i = 0; i < l.kind.length; i++) if (l.owner[i] == 1000 + id || l.owner[i] == 2000 + id) l.clear(i);
        return false;
    }
}
