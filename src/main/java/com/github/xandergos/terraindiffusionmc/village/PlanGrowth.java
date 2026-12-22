package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.SettlementPlan.Form;
import com.github.xandergos.terraindiffusionmc.village.Way.Front;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayDeque;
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

    PlanGrowth(SettlementIndex.Settlement s) {
        super(s);
    }

    // ================================================================================================ the sequence

    /** Makes room for something new in what stands: false where nothing gives way. */
    abstract boolean renew(int k);

    /** Makes room for a building that found no free place. */
    abstract boolean makeRoom(BuildingType b, int k);

    /**
     * Grows the settlement founded for {@code n} houses to entry {@code size} of its history, 0 for the one with which it
     * first has {@code n} buildings, as far as the ground allows. What comes as entry h + 1 depends only on the first h:
     * each step has its own row of random numbers, and the ground is widened whenever the place comes near its edge. So
     * the history has no end of its own.
     */
    void grow(int n, int size, Tradition tr) {
        this.tr = tr;
        this.founded = n;
        parcel = new short[t.w * t.h];
        double order = 0.55 + 0.42 * rand();
        draws = (int) Math.max(8, Math.min(80, Math.round(Math.log(1 - order) / Math.log(1 - 0.05))));
        linked = (n > 24 ? 0.4 : 0.15) + 0.55 * rand();
        if (hasSquare() && n >= 18 && p.form != Form.GREEN) marketHall();
        if (hasSquare()) squareSides();
        else middle();
        for (Quay q : quays) quaySide(q);
        reach();
        for (Plot q : plots) q.out = way(q.midX(), q.midZ());
        strands();
        if (closed) for (Way w : List.copyOf(ways)) if (w.rank == 0) accesses(w);
        hold();
        // nobody builds across the end of a road: it goes on into the country
        for (Way w : ways) {
            if (w.rank != 0 || p.form == Form.PLANNED && w.link == null || w.link == null && w.joined) continue;
            int e = w.link != null ? 0 : w.r.n - 1, in = w.link != null ? 1 : -1, far = Math.min(w.r.n - 1, 6);
            double dx = w.r.x[e] - w.r.x[e + in * far], dz = w.r.z[e] - w.r.z[e + in * far], len = Math.max(1e-6, Math.hypot(dx, dz));
            for (double a = 0; a < 26; a += 0.7)
                for (double o = -4; o <= 4; o += 0.7) keep((int) Math.floor(w.r.x[e] + (dx * a - dz * o) / len), (int) Math.floor(w.r.z[e] + (dz * a + dx * o) / len), true);
        }
        for (int k = 0; k < 6; k++) turn[k] = rand();
        int h = 0, stop = 0;
        idle = 0;
        Present now = null;
        boolean lit = false;   // the light of a port, once all stands that it was founded with
        while (true) {
            int k = count();
            if (now == null && !lit && (k >= n || h > 3 * n || idle >= 24)) {
                lit = true;
                HarbourLight.place(this);
            }
            if (now == null && (size > 0 ? h >= size : k >= n || h > 3 * n) || now == null && idle >= 24) {
                now = new Present();
                p.entries = h;
                stop = h + Math.max(6, h / 3);
            }
            if (now != null && (h >= stop || idle >= 24)) break;
            if (k >= n) gates();
            schedule(k);
            if (crowded()) widen(64);
            l.now = h + 1;
            rng = SettlementIndex.mix(s.seed() ^ 0x2545F4914F6CDD1DL, h, idle);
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
            } else done = rand() < renewal(k) && renew(k) || house(k) || renew(k);
            tie(k);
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
        int lanes = 0, dead = 0, blind = 0;
        for (Way w : ways) if (w.rank > 0) {
            lanes++;
            if (w.blind) blind++;
            else if (!w.joined) dead++;
        }
        p.notes.add(lanes + " lanes, " + dead + " open ends, " + blind + " closed by a house");
        l.now = 0;
        if (size == 0 && count() < n) p.notes.add("room for " + count() + " of " + n + " houses");
    }

    /** How often in a row nothing found a place: the more, the farther from the middle the next one looks. */
    private int idle;

    /** How often something is built anew rather than besides: seldom in a village, one time in three in a big old town. */
    private double renewal(int k) {
        return k < 14 ? 0 : Math.min(0.36, 0.1 + (k - 14) / 160.0) * (closed ? 1 : 0.5);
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
            for (int z = l.t.z0; z < l.t.z0 + l.t.h; z++)
                for (int x = l.t.x0; x < l.t.x0 + l.t.w; x++) {
                    int i = l.t.i(x, z), j = then.t.i(x, z);
                    if (then.reserved[j] || l.kind[i] == Layout.NONE && then.kind[j] != Layout.NONE) l.reserved[i] = true;
                }
            PlanGrowth.this.l = l;
            t = l.t;
            PlanGrowth.this.parcel = parcel;
            if (river != null) banks();
            reach();
            for (int q = 0; q < plots.size(); q++) plots.get(q).become(as.get(q));
            PlanGrowth.this.ways.clear();
            for (Line w : ways) PlanGrowth.this.ways.add(w.w);
            for (List<Line> ls : List.of(ways, lines))
                for (Line w : ls) {
                    w.w.fronts.clear();
                    w.w.fronts.addAll(w.fronts);
                    w.w.mouths.clear();
                    w.w.mouths.addAll(w.mouths);
                    w.w.joined = w.joined;
                    w.w.blind = w.blind;
                }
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
                    if (b == null || !a.type.joinable || !b.type.joinable || b.facing != a.facing) continue;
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
        BuildingType[] farm = corn ? new BuildingType[]{BuildingType.BARN, BuildingType.STABLE, BuildingType.GRANARY, BuildingType.HAY_BARN, BuildingType.CROFT, BuildingType.COOP, BuildingType.FARMHOUSE}
                : new BuildingType[]{BuildingType.HAY_BARN, BuildingType.STABLE, BuildingType.CROFT};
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
            on(k, 42, 60, BuildingType.HOTEL);
            on(k, founded >= 20 ? 1 : founded >= 14 ? 3 : founded >= 6 ? 4 : 6, 60, founded >= 14 ? BuildingType.CHURCH : BuildingType.CHAPEL);
            on(k, 7, 40, BuildingType.SMITHY);
            on(k, founded >= 20 ? 3 : 6, 18, BuildingType.TAVERN);
            on(k, 10, 32, BuildingType.BAKEHOUSE);
            on(k, founded >= 20 ? 2 : 16, 0, BuildingType.VILLAGE_HALL);
            on(k, 9, closed ? 4 : 8, BuildingType.SHOP_HOUSE);
            if (k >= 2 && (k - 2) % fields == 0) due.add(new Due(k, farm[((k - 2) / fields + (int) (turn[0] * farm.length)) % farm.length]));
            on(k, 14, 36, turn[1] < 0.5 ? BuildingType.KILN : BuildingType.WOODCUTTER_YARD);
            if (pal.cold()) on(k, 11, 30, BuildingType.SMOKEHOUSE);
            if (turn[2] < 0.6 && corn) on(k, 9, 45, BuildingType.WINDMILL);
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

    /** Whether the people plough: farmers, and those of a harbour town whose fields lie behind it. */
    private boolean grain() {
        return s.livelihood() == Livelihood.FARMING || s.livelihood() == Livelihood.HARBOUR;
    }

    /** Asks for a building at {@code first} houses and then every {@code each}, 0 for never again. */
    private void on(int k, int first, int each, BuildingType b) {
        if (k == first || each > 0 && k > first && (k - first) % each == 0) due.add(new Due(k, b));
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
        p.fieldAngle = p.fieldSlope ? Math.atan2(gz, gx) + Math.PI / 2 : ways.isEmpty() ? 0 : ways.get(0).r.heading(ways.get(0).r.n / 2) + 0.4 * (SettlementIndex.unit(s.seed() >>> 9) - 0.5);
        for (Way w : ways) {
            if (w.link == null) continue;
            double first = w.r.length() - 12, bc = 1e9;
            for (Front f : w.fronts) first = Math.min(first, f.a0);
            for (double[] m : w.mouths) first = Math.min(first, m[0] - 4);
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

    /** Keeps a free column from being built on, or gives it back. */
    void keep(int x, int z, boolean on) {
        if (t.in(x, z) && (!on || l.free(x, z))) l.reserved[t.i(x, z)] = on;
    }

    int founded() {
        return founded;
    }

    int count() {
        int c = 0;
        for (Plot q : plots) if (!q.gone && q.type.counts()) c++;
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
        if (n == 0) return false;
        int to = from + dir * (n - 1);
        if (Math.abs(from - e) > 1) {
            int a = e - dir, b = from + dir * 2;
            double h = Math.atan2(q.side.getStepZ() * dir, q.side.getStepX() * dir);
            strip(q, false);
            Route.Params r = laneParams();
            r.half = q.deep >= 5 ? 1.8 : 1.4;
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
            if (g != Layout.NONE && !Layout.walk(g)) return false;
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
        if (!quayside && (river != null && lo < river.wl() + 2 || harbour != null && lo < harbour.waterY)) return -1;
        double bias = 0;
        if (bank != null) {
            if (bank[i] == 0) return -1;
            int far = 0;
            for (Plot q : plots) if (!q.gone && q.type.counts() && bankAt(q.midX(), q.midZ()) == 2) far++;
            if (bank[i] == 2) {
                if (farShare <= 0 || k < 6 || far >= farShare * (k + 1)) return -1;
                bias = 1.4;
            }
        }
        boolean farm = b.farm(), rim = farm || b.siting == BuildingType.Siting.EDGE || b.siting == BuildingType.Siting.EDGE_WOODLAND || b.siting == BuildingType.Siting.HIGH_EDGE;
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
        return closed && k >= 16 && here < 0.5;
    }

    private double[] outer;
    private int outerOf = -1;

    /** The ways of all houses that stand, the nearest first; never empty. */
    private double[] outer() {
        if (outerOf == plots.size() * 1000 + count()) return outer;
        outerOf = plots.size() * 1000 + count();
        outer = plots.stream().filter(q -> !q.gone && q.type.counts() && !Trades.outlying(q.type)).mapToDouble(q -> way(q.midX(), q.midZ())).sorted().toArray();
        return outer.length == 0 ? outer = new double[]{14} : outer;
    }

    /** Which share of the houses is nearer than that. */
    private static double share(double[] w, double go) {
        int n = 0;
        while (n < w.length && w[n] < go) n++;
        return n / (double) w.length;
    }

    /** How far out something new is looked for: a plot beyond the outer houses, further when that failed; a town only as far as it needs ground. */
    private double limit(int round, int k) {
        double[] w = outer();
        double loose = Math.max(34, w[(int) (0.93 * (w.length - 1))]) + 14, town = suburb ? 0 : town(k);
        return loose + town * (Math.min(loose, 1.06 * compact(k + 3) + 8) - loose) + 16 * round + 2.5 * idle;
    }

    /** 0 for a village, 1 for a town, which fills the ground round its square with back lanes and yards before it goes on along the roads. */
    private double town(int k) {
        return closed ? Math.max(0, Math.min(1, (k - 20) / 10.0)) : 0;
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
        if (rand() < town(k)) backLane(k);
        // the water front is the best address of a port, and a good one beside a bridge
        if (!quays.isEmpty() && k >= 5 && rand() < (harbour != null ? 0.5 : k < 14 ? 0.15 : 0.32)) {
            int[] h = atWater(k);
            if (inRow(k, BuildingType.values()[h[0]], h[1], true)) return true;
        }
        if (closed && k >= 16 && rand() < 0.86) {
            int[] h = dwelling(0.2, k);
            if (inRow(k, BuildingType.values()[h[0]], h[1], false)) return true;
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
                if (front(o.way, o.i, o.side, closed ? BuildingType.ROW_HOUSE : BuildingType.COTTAGE, 0, here, k)) return true;
            }
        }
        return false;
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
            default -> {
                if (Trades.outlying(b)) return outpost(b);
            }
        }
        if (b == BuildingType.TAVERN && harbour != null && inRow(k, b, 0, true)) return true;
        if (b == BuildingType.SHOP_HOUSE && closed && k >= 12 && inRow(k, b, rand() < 0.6 ? 0 : 1, harbour != null && rand() < 0.4)) return true;
        int v = switch (b) {
            case CHURCH -> founded >= 32 ? 1 : 0;
            case TAVERN -> founded >= 24 ? 1 : 0;
            default -> (int) (rand() * b.variants());
        };
        for (int round = 0; round < 3; round++) {
            int most = 0;
            for (Spot o : seeds(b, k, round)) {
                if (o.way == null || most++ > 24) continue;
                double here = here(o.x, o.z, k);
                if (front(o.way, o.i, o.side, b, v, here, k) || v > 0 && front(o.way, o.i, o.side, b, 0, here, k)) return true;
            }
        }
        return false;
    }

    /** How likely an alley stays open beside the last of so many houses in a row. */
    private static final double[] PASSAGE = {0.03, 0.05, 0.08, 0.12, 0.3, 0.55, 0.8, 1};

    /** How many houses stand wall to wall behind one end of a row, that one counted. */
    private static int run(Way w, int side, int step, Front f) {
        int n = 1;
        double at = step > 0 ? f.a0 : f.a1;
        for (boolean on = true; on && n < 9; ) {
            on = false;
            for (Front o : w.fronts)
                if (o != f && o.side == side && Math.abs((step > 0 ? o.a1 : o.a0) - at) < 1.2) {
                    f = o;
                    at = step > 0 ? o.a0 : o.a1;
                    n++;
                    on = true;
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
            case HOUSE_TALL -> q < 0.75 ? 0 : 1;
            case HOUSE -> q < 0.6 ? 0 : 1;
            case SHOP_HOUSE -> q < 0.5 ? 0 : 1;
            default -> (int) (q * 3);
        }};
    }

    /**
     * Closes the rows of a town from the middle outwards: a narrow house against the end of a row that stands, or in a gap
     * between two. Now and then a passage of three columns stays open to the yards behind, where a lane may start later.
     * {@code water}: along the quays only.
     */
    private boolean inRow(int k, BuildingType b, int v, boolean water) {
        record End(double score, Way w, int side, int step, int i, Front f) {
        }
        List<End> ends = new ArrayList<>();
        List<Way> all = new ArrayList<>();
        for (Way w : lines) if (w.rank == -2 == water || !water) all.add(w);
        if (!water) for (Way w : ways) if (w.rank == 0 || w.rank == 1) all.add(w);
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
                        if (room < 6) continue;
                        int i = w.r.nearestArc(at);
                        double here = here(w.r.x[i], w.r.z[i], k);
                        if (quay ? !standing(w, Math.max(0, Math.min(w.r.n - 1, i + (e == 0 ? -7 : 7)))) : !tight(here, k) || w.rank == 1 && here > 0.4 || town(k) > 0 && here * span(Math.max(8, k)) > 0.7 * compact(k + 3)) continue;
                        ends.add(new End((quay ? 0.7 : w.rank == 1 ? 1.4 : 1) * here + 0.12 * rand(), w, side, e == 0 ? -1 : 1, i, f));
                    }
                }
                if (!none || w.rank == 1) continue;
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
                if (bi < 0 || !quay && !tight(bh, k)) continue;
                for (int step = quay ? -1 : bi > w.r.n / 2 ? -1 : 1; step <= 1; step += 2) {
                    ends.add(new End((quay ? 0.7 : 1) * bh + 0.12 * rand(), w, side, step, bi, null));
                    if (!quay) break;
                }
            }
        ends.sort(Comparator.comparingDouble(e -> e.score));
        int most = 0;
        for (End e : ends) {
            if (most++ > 22) break;
            int[] gaps = {0};
            int v0 = v;
            if (e.f != null && e.f.plot.type == b && e.f.plot.variant == v) v0 = (v + 1) % b.variants();   // no two alike side by side
            if (e.f != null) {
                boolean passage = !b.joinable || !e.f.plot.type.joinable || SettlementIndex.unit(SettlementIndex.mix(e.f.plot.seed, e.step, 5)) < PASSAGE[Math.min(PASSAGE.length - 1, run(e.w, e.side, e.step, e.f) + (e.w.rank == -2 ? 1 : 0))];
                gaps = passage ? new int[]{3, 2} : new int[]{0, 3};
            }
            for (int gap : gaps)
                for (int q = 0; q < (b.width(v0) > b.width(0) ? 2 : 1); q++)
                    if (plot(new Cursor(e.w, e.side, e.step, e.i, e.f), b, q == 0 ? v0 : 0, gap, 0)) return true;
            // where a row cannot begin at the very corner it begins a little further along
            if (e.f == null) for (int q = 3; q < 45; q += 3) {
                int i = e.i + e.step * q;
                if (i > 2 && i < e.w.r.n - 3 && plot(new Cursor(e.w, e.side, e.step, i, null), b, v, 0, 0)) return true;
            }
        }
        return false;
    }

    /**
     * Footways: where a lane ends near another street and the way round is long, its people wear a path across once there
     * are enough of them. Kept up until no more than about a quarter of the ends are dead ones, as in old towns.
     */
    private void tie(int k) {
        if (founded < 20 || k < 10) return;
        int lanes = 0, dead = 0;
        List<Way> open = new ArrayList<>();
        for (Way w : ways) {
            if (w.rank <= 0 || w.link != null) continue;
            lanes++;
            if (w.joined && !w.blind) continue;
            dead++;
            if (!w.blind && w.tries < 6 && w.age < l.now - 1) open.add(w);
        }
        // an end close to another street is joined to it in any case
        double most = dead <= (0.3 - 0.1 * town(k)) * lanes ? 28 * town(k) : 78;
        if (most < 9) return;
        open.sort(Comparator.comparingInt((Way w) -> w.tries).thenComparingInt(w -> w.age));
        for (int q = 0; q < Math.min(3, open.size()); q++) {
            Way w = open.get(q);
            w.tries++;
            int e = w.r.n - 1;
            double x = w.r.x[e], z = w.r.z[e];
            List<double[]> to = new ArrayList<>();
            for (Way o : ways) {
                if (o == w || o == w.from && w.r.length() < 24) continue;
                for (int i = o.link == null ? 2 : 14; i < o.r.n - 2; i += 3) {
                    double d = Math.hypot(o.r.x[i] - x, o.r.z[i] - z);
                    if (d > 9 && d < most && o.r.spanAt(i) == null) to.add(new double[]{d, o.r.x[i], o.r.z[i]});
                }
            }
            for (Way o : lines) if (o.rank == -2) for (int i = 2; i < o.r.n - 2; i += 3) if (standing(o, i)) {
                double d = Math.hypot(o.r.x[i] - x, o.r.z[i] - z);
                if (d > 9 && d < most) to.add(new double[]{d, o.r.x[i], o.r.z[i]});
            }
            to.sort(Comparator.comparingDouble(c -> c[0]));
            double[] last = null;
            for (int c = 0, n = 0; c < to.size() && n < 6; c++) {
                double[] m = to.get(c);
                if (last != null && Math.hypot(m[1] - last[1], m[2] - last[2]) < 12) continue;
                last = m;
                n++;
                if (walk(x, z, m[1], m[2], 1.7 * m[0] + 6)) continue;
                Route.Params r = laneParams();
                r.half = 1;
                r.grade = 0.4;
                Route f = find(r, x, z, Double.NaN, m[1], m[2], Double.NaN);
                if (f == null || f.length() > 1.7 * m[0] + 8) continue;
                Way on = lay(2, f, w.r.y[e], Double.NaN, true, 5, null, RoadNetwork.PATH);
                if (on == null) continue;
                on.joined = true;
                on.from = w;
                w.joined = true;
                return;
            }
        }
    }

    /** Whether a kind of building may face a way there. */
    private boolean suits(BuildingType b, Way w, double here, double go, int round) {
        boolean main = w.rank <= 0;
        return switch (b.siting) {
            case CENTRE, SQUARE -> {
                boolean first = true;
                for (Plot q : plots) if (!q.gone && q.type == b) first = false;
                yield !first ? here < 0.95 && here > 0.3 : hasSquare() && round < 2 ? w.rank == -1 : here < 0.7 && main && w.rank != -2;
            }
            case MAIN_STREET -> main && here < (round < 1 ? 0.8 : 1.2);
            case NEAR_CENTRE -> b.dwelling() || here < 0.7;
            case EDGE, EDGE_WOODLAND, HIGH_EDGE, SLOPE -> share(outer(), go) > (round < 1 ? 0.6 : 0.45) && here > 0.3 && w.street();
            default -> true;
        };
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
            if (a.r.spanAt(i) != null || a.link != null && a.r.s[i] < 10 || a.rank == -2 && !standing(a, i)) continue;
            double h = a.r.heading(i);
            if (rand() < open) {
                // in the open: off the street by more than a plot
                double off = 22 + 36 * rand(), on = 30 * (rand() - 0.5), x = a.r.x[i] - Math.sin(h) * side * off + Math.cos(h) * on, z = a.r.z[i] + Math.cos(h) * side * off + Math.sin(h) * on;
                if (way(x, z) > limit + 14 || !roomy(x, z, 8)) continue;
                double to = toStreet(x, z);
                if (to < (closed ? 26 : 21) || to > 58) continue;   // nearer it would stand in somebody's garden
                double v = interest(b, x, z, 0.55 - (to - 24) / 45, k, false);
                // a new lane costs work, a third of a block's walk for every block of it
                if (v > 0) out.add(new Spot(v + town * (TOWN * (1 - (way(x, z) + 0.33 * to) * (0.92 + 0.16 * rand()) / all0) - v), null, 0, 0, x, z));
                continue;
            }
            double off = a.r.halfAt(i) + 8, x = a.r.x[i] - Math.sin(h) * side * off, z = a.r.z[i] + Math.cos(h) * side * off, go = way(x, z);
            if (go > limit || !suits(b, a, here(x, z, k), go, round) || !l.free((int) Math.floor(x), (int) Math.floor(z))) continue;
            double v = interest(b, x, z, a.rank < 0 ? 1.3 : a.rank == 0 ? 1 : 0.8, k, a.rank == -2);
            // rows close up before the next plot along the road is taken
            if (v > 0 && closed && b.joinable) for (Front f : a.fronts) if (f.side == side && f.plot.type.joinable && Math.min(Math.abs(a.r.s[i] - f.a0), Math.abs(a.r.s[i] - f.a1)) < 9) {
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
        Route f = find(laneParams(), ax, az, ha, bx, bz, hb + Math.PI);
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
        if (lane == null || !atEnd(lane, b, v, here, k) && !atEnd(lane, closed ? BuildingType.ROW_HOUSE : BuildingType.COTTAGE, 0, here, k)) {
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

    private double[] nearest(double x, double z) {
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
        List<double[]> from = new ArrayList<>();   // cost, way, sample
        for (int w = 0; w < ways.size(); w++) {
            Route r = ways.get(w).r;
            for (int i = 0; i < r.n; i += 2) {
                double d = Math.hypot(r.x[i] - x, r.z[i] - z);
                if (d < 64 && d > 8) from.add(new double[]{d + 0.7 * Math.abs(r.y[i] - t.ground((int) x, (int) z)) + 3 * ways.get(w).rank, w, i});
            }
        }
        for (int w = 0; w < lines.size(); w++) {
            Route r = lines.get(w).r;
            if (lines.get(w).rank == -2) for (int i = 4; i < r.n - 4; i += 2) {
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
        for (int q = 0; q < f.n; q++) if (f.s[q] > half + 3 && l.walkable((int) Math.floor(f.x[q]), (int) Math.floor(f.z[q]))) return null;
        Way lane = lay(end && w.rank > 0 ? w.rank : Math.max(1, Math.min(2, w.rank + 1)), f, levelAt(sx, sz), Double.NaN, false, 0, null, RoadNetwork.PATH);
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
                if (nx < 0 || nz < 0 || nx >= W || nz >= t.h || foot[j] != 0 || !Layout.walk(l.kind[j])) continue;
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
            if (!join && could && closed && plot(c, b, v, 0, 0)) return true;
        }
        if (Math.min(da, db) < b.width(v) / 2.0) return false;
        int start = w.r.nearestArc(at - b.width(v) / 2.0);
        for (int e : new int[]{0, 3, -3, 6, -6}) if (plot(new Cursor(w, side, 1, Math.max(0, Math.min(w.r.n - 1, start + e)), null), b, v, 0, set)) return true;
        return false;
    }

    /** Chance that a house joins its neighbour. */
    private double row(double here) {
        return p.form == Form.HAMLET ? 0.15 : closed ? 1.2 - here : tr == Tradition.STEPPE || tr == Tradition.BOREAL ? 0.25 - 0.3 * here : 0.35 - 0.4 * here;
    }

    /**
     * Columns between two houses that do not touch. In the towns the frontages come out in quarters of one measure of
     * 8.5 blocks, as the frontages of old burgage plots do (Conzen 1960 found 28 to 32 feet and its fractions in Alnwick).
     */
    private int gap(BuildingType b, int v, double here) {
        if (closed || p.form == Form.PLANNED) {
            double q = 8.5 / 4;
            int w = b.width(v), g = (int) Math.round(Math.ceil((w + 2) / q) * q) - w;
            return here > 0.55 ? g + (int) Math.round(q * (1 + (int) (rand() * (here > 0.75 ? 6 : 3)))) : g;
        }
        return 4 + (int) (rand() * (5 + 7 * here));
    }

    private int setback(BuildingType b, double here) {
        if (closed && here < 0.7 || b == BuildingType.SHOP_HOUSE || b == BuildingType.COURTYARD_HOUSE) return 0;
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
        for (int e = 0; e < 2; e++) {
            int touch = 0, tight = 0;
            for (int lz = 0; lz < q.d; lz++) {
                Plot n = plotAt(q.wx(e == 0 ? -1 : q.w, lz), q.wz(e == 0 ? -1 : q.w, lz));
                if (n != null) {
                    if (!n.type.joinable || !q.type.joinable || n.facing != q.facing) return false;
                    touch++;
                } else if (plotAt(q.wx(e == 0 ? -2 : q.w + 1, lz), q.wz(e == 0 ? -2 : q.w + 1, lz)) != null) tight++;
            }
            if (touch > 0 ? touch < 4 : tight > 0) return false;
        }
        for (int lx = 0; lx < q.w; lx++)
            for (int k = 0; k < 2; k++) if (l.at(q.wx(lx, q.d + k), q.wz(lx, q.d + k)) == Layout.PLOT || l.at(q.wx(lx, -1 - k), q.wz(lx, -1 - k)) == Layout.PLOT) return false;
        return true;
    }

    /** Free ground, and not the frontage of a quay unless the plot faces it. */
    private boolean open(Plot q, int x, int z) {
        return l.free(x, z) && !held[t.i(x, z)] && (q.way != null && q.way.rank == -2 || strand == null || !strand[t.i(x, z)]);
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
    private boolean[] held;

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
                if (w.r.spanAt(i) == null) gaps.add(new Access(w, i, side));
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

    /** Marks the first dozen blocks behind the quays, as far as those will reach at the founding size. */
    private void strands() {
        strand = null;
        if (quays.isEmpty()) return;
        strand = new boolean[t.w * t.h];
        for (int b = 0; b < quays.size(); b++) {
            Quay q = quays.get(b);
            if (q.length() == 0 || q.river && founded < 14) continue;
            int half = (int) (wanted(b, founded) / 2) + 6;
            for (int a = Math.max(q.a0, landing(q) - half); a <= Math.min(q.a1, landing(q) + half); a++)
                if (q.could(a)) for (int k = q.frontAt(a) - q.deep - 11; k <= q.frontAt(a) - q.deep; k++) if (t.in(q.px(a, k), q.pz(a, k))) strand[t.i(q.px(a, k), q.pz(a, k))] = true;
        }
    }

    /** Where a quay began. */
    private int landing(Quay q) {
        return q.river ? 0 : q.first;
    }

    /** How long the street along the water is at {@code k} buildings. */
    private double wanted(int b, int k) {
        Quay q = quays.get(b);
        return !q.river ? 34 + 2.4 * k : b == 0 ? 18 + 1.4 * k : farShare <= 0 ? 0 : 16 + 0.8 * k;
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
        q.rank = Math.max(0, c.way.rank);
        int id = add(q);
        double here = here(q, count());
        garden(q, id, here);
        forecourt(c.way, q, id, edge, lev, front, p0, sg, os, ax, paved && (here < 0.75 || set <= 2));
        double a0 = r.s[j0], a1 = r.s[j];
        int past = p0 + sg * w, prior = p0 - sg;
        q.front = new Front(q, Math.min(a0, a1), Math.max(a0, a1), c.side, forward, c.step > 0 ? past : prior, c.step > 0 ? prior : past, front);
        c.way.fronts.add(q.front);
        return true;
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
            for (int lx = 0; lx < q.w; lx++) l.claim(q.wx(lx, lz), q.wz(lx, lz), Layout.PLOT, 2 * q.gy, 1000 + id);
        return id;
    }

    /** Lines just inside the square along its sides, clockwise: outside is to the left. */
    private void squareSides() {
        double[][] c = {{qx0 + skew[7], qz0 + skew[0]}, {qx0 + qw - skew[2], qz0 + skew[1]}, {qx0 + qw - skew[3], qz0 + qh - skew[4]}, {qx0 + skew[6], qz0 + qh - skew[5]}};
        for (int d = 0; d < 4; d++) {
            double[] a = c[d], b = c[(d + 1) & 3];
            double len = Math.hypot(b[0] - a[0], b[1] - a[1]), ux = (b[0] - a[0]) / len, uz = (b[1] - a[1]) / len;
            Route r = Route.through(t, laneParams(), new double[]{a[0] + 0.5 * ux - 1.5 * uz, a[1] + 0.5 * uz + 1.5 * ux}, new double[]{b[0] - 0.5 * ux - 1.5 * uz, b[1] - 0.5 * uz + 1.5 * ux});
            Arrays.fill(r.y, qy);
            lines.add(new Way(-1, 0, r, null, -1));
        }
    }

    /** Lines along the back of a quay, the land to their right. */
    private void quaySide(Quay q) {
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
                lines.add(new Way(-2, 0, r, null, 1));
            }
            a = e;
        }
    }

    /** The strip between the street and a front: flagstones, or grass with a path to the door. */
    private void forecourt(Way w, Plot q, int id, int[] edge, int[] lev, int front, int p0, int sg, int os, boolean ax, boolean stone) {
        for (int k = 0; k < q.w; k++)
            for (int e = edge[k]; (front - e) * os > 0; e += os) {
                int pc = p0 + sg * k, x = ax ? pc : e, z = ax ? e : pc;
                if (l.at(x, z) != Layout.NONE) continue;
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
        int want = Math.min(q.type.gardenMax, closed && here < 0.5 ? 4 + (int) (rand() * 5) : 6 + (int) (rand() * 8)), g = 0;
        Direction back = q.facing.getOpposite();
        rows:
        for (; g < want; g++)
            for (int lx = 0; lx < q.w; lx++) {
                int x = q.wx(lx, q.d - 1) + back.getStepX() * (g + 1), z = q.wz(lx, q.d - 1) + back.getStepZ() * (g + 1);
                if (!open(q, x, z) || Math.abs(t.ground(x, z) - q.gy) > 5) break rows;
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
        BuildingType b = tight(here, k) ? (u < 0.84 ? BuildingType.ROW_HOUSE : u < 0.93 || wealth < 0.4 ? BuildingType.HOUSE : BuildingType.HOUSE_TALL) : switch (tr) {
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
            case HOUSE -> q < 0.4 ? 0 : q < 0.75 ? 1 : q < 0.93 || wealth < 0.4 ? 2 : 3;
            case ROW_HOUSE -> q < 0.45 ? 0 : q < 0.8 ? 1 : 2;
            case COURTYARD_HOUSE, HOUSE_TALL -> q < 0.7 - 0.3 * wealth ? 0 : 1;
            default -> (int) (q * b.variants());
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
        boolean tight = closed && here < 0.6;
        int side = farm ? 7 : tight && q.type.joinable ? 0 : !home ? 2 : closed ? 5 : 5 + (int) (4 * here), own = q.d + q.garden;
        int deep = own + (farm ? 16 : !home ? 2 : tight(here, count()) ? 6 : closed && here < 0.5 ? 3 : 5 + (int) (7 * here)), W = q.w + 2 * side, D = deep + 1;
        double[] cost = new double[W * D];
        Arrays.fill(cost, 1e9);
        ArrayDeque<Integer> open = new ArrayDeque<>();
        int wing = Math.max(0, Math.min(q.d - 1, q.type.frontWall));   // porch and steps stand before the parcel's front line
        for (int lz = 0; lz < own; lz++)
            for (int lx = 0; lx < q.w; lx++) {
                cost[lz * W + lx + side] = 0;
                open.add(lz * W + lx + side);
            }
        while (!open.isEmpty()) {
            int i = open.poll(), cx = i % W, cz = i / W;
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
                open.add(j);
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

    /** As a town grows together the ground beside the houses of its middle is given up: there the next ones of the row will stand. */
    private void closeUp(int k) {
        for (int id = 0; id < plots.size(); id++) {
            Plot q = plots.get(id);
            if (q.gone || q.kept || q.water != 0 || q.front == null || q.type.farm() || here(q, k) > 0.6) continue;
            for (int lz = 0; lz < q.d + q.garden + 8; lz++)
                for (int lx = -8; lx < q.w + 8; lx++) {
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

    /** The market hall stands free on the square, at one end of it. */
    private void marketHall() {
        boolean wide = qw >= qh;
        Plot q = Plot.of(BuildingType.MARKET_HALL, 0, wide ? Direction.EAST : Direction.SOUTH, qy);
        if (qw < q.sizeX() + 6 || qh < q.sizeZ() + 6) return;
        for (int e = 0; e < 8; e++) {
            q.minX = wide ? qx0 + 2 + e : qx0 + (qw - q.sizeX()) / 2;
            q.minZ = wide ? qz0 + (qh - q.sizeZ()) / 2 : qz0 + 2 + e;
            int x1 = q.minX + q.sizeX() - 1, z1 = q.minZ + q.sizeZ() - 1;
            if (Math.min(Math.min(rim(q.minX, q.minZ), rim(x1, q.minZ)), Math.min(rim(q.minX, z1), rim(x1, z1))) < 2) continue;
            add(q);
            return;
        }
    }

    /** A boat shed past the ends of the quay: its back, with the slip, in the water. */
    private boolean boatShed() {
        Quay k = harbour;
        // beyond where the quay will end
        int half = (int) (wanted(0, founded) / 2), hi = Math.min(k.a1, landing(k) + half), lo = Math.max(k.a0, landing(k) - half);
        boolean done = false;
        strip(k, false);
        for (int e = 2; e < 40 && !done; e++) done = shed(k, hi + 1 + e) || shed(k, lo - 8 - e);
        strip(k, true);
        return done;
    }

    private boolean shed(Quay k, int a) {
        Plot q = Plot.of(BuildingType.BOAT_SHED, 0, k.sea.getOpposite(), k.waterY + 1);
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

    /** Whether a plot's ground is free, dry and within {@code most} of its floor. */
    boolean level(Plot q, int most) {
        for (int lz = 0; lz < q.d; lz++)
            for (int lx = 0; lx < q.w; lx++) if (!l.free(q.wx(lx, lz), q.wz(lx, lz)) || Math.abs(t.ground(q.wx(lx, lz), q.wz(lx, lz)) - q.gy) > most) return false;
        return true;
    }

    /** Watermill, wash-house or tannery with its back on a river bank, where there is one. */
    private boolean bankPlot(BuildingType b) {
        for (Quay q : quays) strip(q, false);
        boolean done = byTheWater(b);
        for (Quay q : quays) strip(q, true);
        return done;
    }

    private boolean byTheWater(BuildingType b) {
        short[] df = Trades.salt(b) ? t.seaDistance() : t.freshDistance();
        boolean trade = Trades.wet(b);
        List<Plot> found = new ArrayList<>();
        List<Double> rank = new ArrayList<>();
        double[] w0 = outer();
        double most = w0[w0.length - 1] + 70 + (trade ? 30 : 0);
        for (int z = t.z0 + 24; z < t.z0 + t.h - 24; z += 3)
            for (int x = t.x0 + 24; x < t.x0 + t.w - 24; x += 3) {
                int f = df[t.i(x, z)];
                double k = way(x, z) + SettlementIndex.unit(SettlementIndex.mix(s.seed() + b.ordinal(), x, z)) * 24;
                // the stretch where the street along the water will run belongs to the houses
                for (int q = 0; q < quays.size(); q++) if (Math.abs(quays.get(q).along(x, z) - landing(quays.get(q))) < wanted(q, founded) / 2 + 4) k += founded >= 14 ? 1000 : 0;
                if (trade && f >= 2 && f <= 7) k += 70 * (1 - ground.worth(b, x, z, way(x, z)));
                if (f < 2 || f > 7 || k > most || !l.free(x, z) || bank != null && bankAt(x, z) != 1) continue;
                for (Direction w : Direction.Plane.HORIZONTAL) {
                    int e = 1;   // blocks to the water that way
                    while (e < 5 && !t.wet(x + w.getStepX() * e, z + w.getStepZ() * e)) e++;
                    if (e == 5) continue;
                    int wl = t.wy[t.i(x + w.getStepX() * e, z + w.getStepZ() * e)], bx = x + w.getStepX() * (e - 1), bz = z + w.getStepZ() * (e - 1);
                    Plot q = Plot.of(b, 0, w.getOpposite(), wl + 1);
                    q.water = 'B';
                    boolean al = w.getAxis() == Direction.Axis.Z;
                    q.minX = al ? bx - q.w / 2 : w.getStepX() > 0 ? bx - q.d + 1 : bx;
                    q.minZ = !al ? bz - q.w / 2 : w.getStepZ() > 0 ? bz - q.d + 1 : bz;
                    int back = 0;
                    for (int lx = 0; lx < q.w; lx++) if (t.wet(q.wx(lx, q.d), q.wz(lx, q.d))) back++;
                    if (back < q.w / 2 || !level(q, 3)) continue;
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
                Plot q = Plot.of(b, (int) (SettlementIndex.mix(s.seed(), x, z) >>> 9 & 1) % b.variants(), f, 0);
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
        ArrayDeque<Integer> q = new ArrayDeque<>();
        q.add(R * W + R);
        seen[R * W + R] = true;
        while (!q.isEmpty() && out.size() < 3) {
            int i = q.poll(), cx = i % W, cz = i / W, g = t.ground(ox + cx, oz + cz);
            for (int e = 0; e < 4; e++) {
                int nx = cx + (e == 0 ? 1 : e == 1 ? -1 : 0), nz = cz + (e == 2 ? 1 : e == 3 ? -1 : 0), j = nz * W + nx, x = ox + nx, z = oz + nz;
                if (nx < 0 || nz < 0 || nx >= W || nz >= W || seen[j] || !t.in(x, z)) continue;
                seen[j] = true;
                byte k = l.at(x, z);
                if (Layout.walk(k) && k != Layout.BRIDGE && k != Layout.KERB) {
                    boolean near = false;
                    for (double[] o : out) near |= Math.hypot(o[0] - x, o[1] - z) < 14;
                    if (!near && out.size() < 3) out.add(new double[]{x + 0.5, z + 0.5});
                } else if ((l.free(x, z) || Math.abs(nx - R) + Math.abs(nz - R) < 4) && Math.abs(t.ground(x, z) - g) <= 2) q.add(j);
            }
        }
        return out;
    }

    /** Enters a building away from the streets, with a path from its front to the nearest street or quay; false where no path can be laid. */
    private boolean withPath(Plot q) {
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
