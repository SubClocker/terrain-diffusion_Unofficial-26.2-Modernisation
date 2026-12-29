package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Rock that follows from a history. The {@link RockCalendar} lays down three piles of beds on surfaces to which the land had
 * been worn down; in between, belts of it were folded ({@link RockFolds}), broken ({@link RockSlip}) and filled with melt
 * ({@link RockPluton}, {@link RockDykes}, {@link RockSill}); last of all the young volcanoes laid their rock over it ({@link RockVolcano}). What lies at a point today is found by undoing all that, the
 * youngest first, until the point is back where its rock was made (kinematic modelling, as in the program Noddy; the method
 * only).
 *
 * <p>There are no regions. The smooth maps ({@link RockMaps}) go all over the world, and every event belongs to a cell of a
 * lattice, is drawn from the seed and that cell and does nothing at all outside its own reach. Whoever asks finds the same
 * events in the same order, so there is no seam and no first come.
 */
public final class RockHistory implements RockField {
    /** Country for which the events are listed together (m), and the heights they are listed for. */
    private static final int COUNTRY = 8192;
    private static final double DEEP = -13_000, HIGH = 16_000, MOST = 24_000;
    /** Lattices (m). All go into a planet's round. */
    private static final int FAULTS = 20_480, BELTS = 122_880, PLUTONS = 40_960, SWARMS = 81_920, SILLS = 81_920, JOINTED = 20_480;
    /** Mean width of the bands in the oldest rock (m). */
    private static final double BAND = 260;

    final RockSource source;
    final RockCalendar calendar;
    final long seed;
    final double period;
    /** Whether the source knows of plates, and so of sea floor and of where lava lies. */
    private final boolean seas;
    /** Way across the bands of the oldest rock, their width, and wavelengths of their folds, fitted into the period. */
    private final double bandX, bandZ, band, foldA, foldB;
    private final long bands;

    private record Country(long x, long z, RockEvent[] events) {
    }

    private final AtomicReferenceArray<Country> countries = new AtomicReferenceArray<>(64);
    private final AtomicReferenceArray<RockMaps> blocks = new AtomicReferenceArray<>(128);
    private final AtomicReferenceArray<RockFolds> belts = new AtomicReferenceArray<>(64);
    /**
     * What each thread needs while it asks. It is kept here and not with the thread (ThreadLocal): a desk knows its rock, and a thread that lives
     * on would keep the rock of every world it ever asked, on planets with the map of the whole planet.
     */
    private final ConcurrentHashMap<Thread, Desk> desks = new ConcurrentHashMap<>();

    /** What a thread needs while it asks. */
    private static final class Desk {
        final RockWalk walk;
        final RockEvent.Box box = new RockEvent.Box();
        final double[] n = new double[3];
        RockEvent[] near = new RockEvent[64];
        final Rock rock = new Rock();
        final Joints joints = new Joints();
        final Corners corners = new Corners();
        final double[] moving = new double[6], heat = new double[2], cuts = new double[8];
        final float[] above = new float[8];

        Desk(RockHistory h) {
            walk = new RockWalk(h);
        }
    }

    private Desk desk() {
        Thread t = Thread.currentThread();
        Desk d = desks.get(t);
        if (d == null) {
            if (desks.size() >= 64) desks.keySet().removeIf(old -> !old.isAlive());
            desks.put(t, d = new Desk(this));
        }
        return d;
    }

    /** Whether plates made this rock, as on a planet; else it follows from heights and the seed. */
    public boolean plates() {
        return seas;
    }

    public RockHistory(RockSource source) {
        this.source = source;
        seed = RockDice.mix(source.seed() ^ 0x70C4L);
        period = source.period();
        seas = source.sided();
        calendar = new RockCalendar(seed);
        double turn = Math.PI * (0.1 + 0.8 * RockDice.of(seed, 0xBA, 0, 0).next());
        if (Math.abs(turn - Math.PI / 2) < 0.15) turn += 0.3;
        bandX = Math.cos(turn);
        bandZ = Math.sin(turn);
        double round = Math.abs(period * bandX), side = Math.abs(period * bandZ);
        bands = Math.round(round / BAND);
        band = bands > 0 ? round / bands : BAND;
        foldA = period > 0 ? side / Math.round(side / 5200) : 5200;
        foldB = period > 0 ? side / Math.round(side / 1300) : 1300;
    }

    // ---- caches: fixed numbers of places, whoever comes later takes the place

    RockMaps maps(long bx, long bz) {
        int slot = (int) (RockDice.mix(bx * 31 + bz) & 127);
        RockMaps m = blocks.getAcquire(slot);
        if (m == null || m.bx != bx || m.bz != bz) blocks.setRelease(slot, m = new RockMaps(this, bx, bz));
        return m;
    }

    RockEvent[] events(double x, double z) {
        long cx = (long) Math.floor(x / COUNTRY), cz = (long) Math.floor(z / COUNTRY);
        int slot = (int) (RockDice.mix(cx * 31 + cz) & 63);
        Country c = countries.getAcquire(slot);
        if (c == null || c.x != cx || c.z != cz) {
            RockEvent.Box b = new RockEvent.Box().set(cx * (double) COUNTRY, DEEP, cz * (double) COUNTRY, (cx + 1) * (double) COUNTRY, HIGH, (cz + 1) * (double) COUNTRY);
            countries.setRelease(slot, c = new Country(cx, cz, gather(b)));
        }
        return c.events;
    }

    /** Empties what it keeps; the answers stay the same. */
    void forget() {
        for (int i = 0; i < 64; i++) countries.set(i, null);
        for (int i = 0; i < 128; i++) blocks.set(i, null);
        for (int i = 0; i < 64; i++) belts.set(i, null);
        desk().walk.forget();
    }

    // ---- the events of a country

    private RockEvent[] gather(RockEvent.Box b) {
        return gather(b, 0);
    }

    /** All that may touch a box, the youngest first; looks {@code more} metres further for them than it needs to. */
    RockEvent[] gather(RockEvent.Box b, double more) {
        List<RockEvent> all = new ArrayList<>();
        RockEvent.Box wide = new RockEvent.Box();
        cells(b, FAULTS, 56_000 + more, (cx, cz) -> faults(cx, cz, all));
        cells(b, BELTS, 125_000 + more, (cx, cz) -> {
            for (int i = 0; i < 4; i++) belt(cx, cz, i, all);
        });
        cells(b, PLUTONS, 21_000 + more, (cx, cz) -> plutons(cx, cz, all));
        cells(b, SWARMS, 62_000 + more, (cx, cz) -> swarm(cx, cz, all));
        cells(b, SILLS, 36_000 + more, (cx, cz) -> sill(cx, cz, all));
        all.sort(null);
        wide.set(b.x0, b.y0, b.z0, b.x1, b.y1, b.z1);
        List<RockEvent> kept = new ArrayList<>();
        for (RockEvent e : all) if (e.reaches(wide)) kept.add(e);
        // The first ground laid down after an event ends what it did. (It is asked for by the event itself: a country beside this
        // one, with others besides, must not know more grounds that matter.)
        boolean[] ends = new boolean[calendar.stages];
        for (RockEvent e : kept) {
            int s = 0;
            while (s < calendar.stages && calendar.from[s] > e.age) s++;
            if (s < calendar.stages) ends[s] = true;
        }
        for (int e = 0; e < RockCalendar.PILES; e++) {
            int first = calendar.first[e];
            for (int s = first; s < calendar.first[e + 1]; s++) if (s == first || ends[s]) kept.add(new RockCover(calendar, e, s));
        }
        RockEvent volcano = RockVolcano.of(this, b);
        if (volcano != null) kept.add(volcano);
        kept.sort(null);
        return kept.toArray(new RockEvent[0]);
    }

    @FunctionalInterface
    private interface Cell {
        void at(long cx, long cz);
    }

    /** Cells of a lattice whose events, {@code reach} metres around them, may come near a box, points of it being moved by up to {@link #MOST}. */
    private static void cells(RockEvent.Box b, int size, double reach, Cell go) {
        double r = reach + MOST;
        long x1 = (long) Math.floor((b.x1 + r) / size), z1 = (long) Math.floor((b.z1 + r) / size);
        for (long cz = (long) Math.floor((b.z0 - r) / size); cz <= z1; cz++) for (long cx = (long) Math.floor((b.x0 - r) / size); cx <= x1; cx++) go.at(cx, cz);
    }

    /** The number of a cell, the same after going round the world. */
    private long round(long cx, int size) {
        return period > 0 ? Math.floorMod(cx, Math.round(period / size)) : cx;
    }

    private static long id(long what, long cx, long cz, int i) {
        return RockDice.mix(RockDice.mix(RockDice.mix(what) + cx) + cz * 0xD1B54A32D192ED03L + i);
    }

    /** Faults of a cell: lengths by a power law, movement a few parts in a hundred of the length. */
    private void faults(long cx, long cz, List<RockEvent> to) {
        long rx = round(cx, FAULTS);
        RockDice d = RockDice.of(seed, 0xFA, rx, cz);
        double mx = (cx + 0.5) * FAULTS, mz = (cz + 0.5) * FAULTS, pulled = source.stretched(mx, mz);
        int n = (int) (0.6 + 5.5 * pulled + d.next());
        for (int i = 0; i < n; i++) {
            RockDice f = new RockDice(d.bits());
            double x = (cx + f.next()) * FAULTS, z = (cz + f.next()) * FAULTS;
            double length = Math.min(44_000, 2500 * Math.pow(1 - f.next(), -1 / 1.6)), part = Math.min(0.06, Math.max(0.006, 0.023 * Math.exp(0.45 * f.bell())));
            double when = f.next();
            int stage = when < 0.65 ? calendar.first[2] + 1 + (int) (f.next() * (calendar.stages - calendar.first[2] - 1))
                    : calendar.first[1] + 1 + (int) (f.next() * (calendar.first[2] - calendar.first[1] - 1));
            double age = when < 0.2 ? 0 : calendar.from[stage];
            boolean thrust = source.pressed(mx, mz) > 0.35 && f.next() < 0.7;
            // (known plates: thrusts fall back to the core of their belt, but for one in ten, and most faults of a rift to its floor)
            double strike = (thrust ? source.strike(x, z) : source.strikeTorn(x, z)) + Math.toRadians(14) * f.bell() + (f.next() < (source.sided() ? thrust ? 0.1 : 0.35 : 0.5) ? Math.PI : 0);
            double ago = thrust ? source.pressedSince(x, z) : source.stretchedAgo(x, z);
            if (thrust ? ago >= 0 : ago >= 0 && pulled > 0.1) age = ago < 6 || when < 0.2 && ago < 60 ? 0 : calendar.near(ago * f.between(thrust ? 0.15 : 0.7, 1));
            double dip = Math.toRadians(thrust ? Math.min(45, Math.max(20, 29 + 5.5 * f.bell())) : Math.min(80, Math.max(42, 61 + 7 * f.bell())));
            double reach = Math.min(thrust ? 5000 : 9000, Math.max(900, Math.max(0.3 * length, 5 * part * length)));
            to.add(new RockSlip(age, id(0xFA, rx, cz, i), thrust ? RockFault.Kind.THRUST : RockFault.Kind.NORMAL, x, source.height(x, z), z, strike, dip, 0.5 * length, reach,
                    part * length, thrust ? 0.8 : 0.65, 0.012 * length * f.between(0.3, 1), f.between(0.7, 1.6), f.next()));
        }
    }

    /** One of the belts of a cell: 0 and 1 young ones, 2 and 3 old ones, with the thrusts that broke their steep limbs. */
    private void belt(long cx, long cz, int i, List<RockEvent> to) {
        long rx = round(cx, BELTS);
        RockDice d = RockDice.of(seed, 0xBE + i, rx, cz);
        double x = (cx + d.next()) * BELTS, z = (cz + d.next()) * BELTS;
        boolean old = i >= 2;
        double force = old ? source.pressedOnce(x, z) : source.pressed(x, z);
        if (d.next() >= force) return;
        long id = id(0xBE + i, rx, cz, 0), at = Double.doubleToLongBits(x);
        int slot = (int) (RockDice.mix(id ^ at) & 63);
        RockDice more = new RockDice(d.bits()), shape = new RockDice(d.bits());
        double age, middle = source.height(x, z);
        if (old) age = calendar.worn[1] + d.between(0.1, 0.9) * (calendar.ended[0] - calendar.worn[1]);
        else if (d.next() < 0.6) age = calendar.worn[2] + d.between(0.1, 0.9) * (calendar.ended[1] - calendar.worn[2]);
        else age = calendar.from[calendar.first[2] + 1 + (int) (d.next() * 3)];
        double ago = old ? source.pressedAgo(x, z) : source.pressedSince(x, z);
        if (ago >= 0) age = calendar.near(old ? ago : ago * d.between(0.3, 1));
        double along = (old ? source.strikeOnce(x, z) : source.strike(x, z)) + 0.15 * d.bell(), half = d.between(34_000, 88_000);
        RockFolds f = belts.getAcquire(slot);
        if (f == null || f.id != id || f.cx != x) {
            int n = 9 + 2 * (int) (shape.next() * 6);
            double[] a = new double[n], steep = new double[n];
            double sum = 0, wide = shape.between(2300, 4200);
            for (int k = 1; k < n; k++) a[k] = sum += wide * Math.exp(0.22 * shape.bell());
            double hard = (seas ? 0.92 + 0.08 * force : 0.7 + 0.3 * force) * shape.between(0.92, 1.2);
            for (int k = 0; k < n; k++) {
                a[k] -= 0.5 * sum;
                // (steepest a third of the way in from the inner side; the outer folds are gentle)
                double p = k / (n - 1.0), here = RockSource.ramp(0, 0.3, p) * (1 - RockSource.ramp(0.35, 1, p) * 0.6) * (k == n - 1 ? 0 : 1);
                steep[k] = Math.toRadians(Math.max(0.3, here * hard * ((k & 1) == 0 ? shape.between(26, 50) : shape.between(45, old ? 84 : 78))));
            }
            for (int k = 1; k < n; k += 2) steep[k] = Math.min(steep[k], Math.toRadians(115) - Math.max(steep[k - 1], k + 1 < n ? steep[k + 1] : 0));
            double under = RockMaps.left(this, 1, x, z, middle, source.pressed(x, z)) + (old ? RockMaps.left(this, 0, x, z, middle, source.pressed(x, z)) : 0);
            f = new RockFolds(age, id, x, z, along, shape.next() < 0.5 && !source.sided(), half, middle - under + shape.between(700, 1300), a, steep, shape.between(0.4, 0.75), shape);
            belts.setRelease(slot, f);
        }
        to.add(f);
        // thrusts come out of the steep limbs and fall back towards the inner side
        for (int k = 1; k < f.folds() - 1; k += 2) {
            RockDice t = new RockDice(more.bits());
            double steep = f.steep(k);
            if (t.next() >= RockSource.ramp(0.45, 1.1, steep)) continue;
            double slip = 250 + 2300 * Math.pow(t.next(), 2), length = Math.min(44_000, slip / t.between(0.022, 0.05)), v = t.between(-0.6, 0.6) * f.halfLength;
            double u = f.turning(k), px = f.cx + u * f.ux + v * f.vx, pz = f.cz + u * f.uz + v * f.vz;
            // (a fault falls to the right of its strike: here against u)
            double strike = Math.atan2(-f.ux, f.uz) + Math.PI;
            to.add(new RockSlip(age, id(0xBE + i, rx, cz, k), RockFault.Kind.THRUST, px, f.level, pz, strike, Math.toRadians(t.between(22, 38)), 0.5 * length,
                    Math.min(7000, Math.max(2500, 4 * slip)), slip, 0.85, 0.012 * length, t.between(0.7, 1.6), t.next()));
        }
    }

    private void plutons(long cx, long cz, List<RockEvent> to) {
        long rx = round(cx, PLUTONS);
        RockDice d = RockDice.of(seed, 0x91, rx, cz);
        for (int i = 0; i < 7; i++) {
            RockDice p = new RockDice(d.bits());
            double x = (cx + p.next()) * PLUTONS, z = (cz + p.next()) * PLUTONS;
            // (the first three belong to the melt of later times; the oldest rock is full of them everywhere)
            boolean first = i > 2;
            if (p.next() >= (first ? 0.9 : source.molten(x, z))) continue;
            double a = Math.min(16_000, (first ? 7000 : 4200) * Math.exp(0.55 * p.bell())), b = a * p.between(0.55, 0.95), when = p.next(), age;
            if (first) age = p.between(calendar.worn[0] + 20, 1900);
            else if (when < 0.35) age = p.between(15, calendar.worn[2] + 40);
            else age = p.between(calendar.worn[1], calendar.worn[1] + 130);
            // (the floor of the sea is younger than most, and has none of the continents' old granite)
            if (seas && source.sea(x, z) > 0.5 && (first || age > source.seaAge(x, z))) continue;
            double c = p.next(), size = a * b / 1e7;
            RockKind middle = size < 0.35 ? c < 0.5 ? RockKind.DIORITE : c < 0.7 ? RockKind.GABBRO : RockKind.GRANITE : c < 0.6 ? RockKind.GRANITE : c < 0.93 ? RockKind.GRANODIORITE : RockKind.GABBRO;
            RockKind rim = middle == RockKind.GRANITE ? RockKind.GRANODIORITE : middle == RockKind.GRANODIORITE ? RockKind.DIORITE : middle;
            double dome = p.between(500, 1800), top = source.height(x, z) + (first ? 3000 : 1200) - 3600 * p.next();
            to.add(new RockPluton(age, id(0x91, rx, cz, i), x, z, source.strike(x, z), a, b, top - dome, dome, Math.min(1500, 0.22 * b), middle, rim, p));
        }
    }

    private void swarm(long cx, long cz, List<RockEvent> to) {
        long rx = round(cx, SWARMS);
        RockDice d = RockDice.of(seed, 0xD1, rx, cz);
        double x = (cx + d.next()) * SWARMS, z = (cz + d.next()) * SWARMS;
        if (d.next() >= 0.15 + 0.6 * source.molten(x, z)) return;
        double age = d.next() < 0.5 ? d.between(12, calendar.worn[2] + 60) : d.between(calendar.worn[1], 1500);
        to.add(new RockDykes(age, id(0xD1, rx, cz, 0), x, z, source.strikeTorn(x, z) + 0.5 * d.bell(), d.between(15_000, 55_000), d.between(4000, 18_000), d.between(350, 1500), d.bits()));
    }

    private void sill(long cx, long cz, List<RockEvent> to) {
        long rx = round(cx, SILLS);
        RockDice d = RockDice.of(seed, 0x51, rx, cz);
        double x = (cx + d.next()) * SILLS, z = (cz + d.next()) * SILLS;
        if (d.next() >= 0.1 + 0.6 * source.molten(x, z)) return;
        int stage = calendar.first[1] + (int) (d.next() * (calendar.first[2] - calendar.first[1] - 2));
        to.add(new RockSill(calendar.ended[1] - 0.01, id(0x51, rx, cz, 0), x, z, d.between(7000, 34_000), d.between(12, 110), 1, stage, 0));
    }

    // ---- the way back

    static void walk(RockEvent[] events, int n, RockWalk w) {
        for (int i = 0; i < n; i++) {
            if (events[i].undo(w)) {
                w.in = events[i];
                return;
            }
        }
        w.pile = -1;
    }

    @Override
    public void at(double x, double y, double z, int parts, Rock out) {
        Desk d = desk();
        RockEvent[] e = events(x, z, y, y, d);
        point(e, e.length, x, y, z, parts, d, out);
        if ((parts & JOINTS) != 0) d.joints.at(this, e, x, y, z, d, out);
    }

    private RockEvent[] events(double x, double z, double low, double high, Desk d) {
        if (low >= DEEP && high <= HIGH) return events(x, z);
        return gather(d.box.set(x, low, z, x, high, z));
    }

    private void point(RockEvent[] e, int n, double x, double y, double z, int parts, Desk d, Rock out) {
        RockWalk w = d.walk;
        w.start(x, y, z, (parts & PLANE) != 0);
        walk(e, n, w);
        if ((parts & (KIND | PLANE)) != 0) home(w, parts, d.n, out);
        if ((parts & FAULT) != 0) {
            boolean near = w.faultDistance <= FAULT_REACH;
            out.fault = near ? w.fault : null;
            out.faultDistance = near ? (float) w.faultDistance : Float.POSITIVE_INFINITY;
            out.broken = (float) w.broken;
        }
    }

    private static double under(RockWalk w) {
        w.place();
        return w.map(RockMaps.SEA);
    }

    /** What the rock is where the way back ended. */
    private void home(RockWalk w, int parts, double[] n, Rock out) {
        RockKind kind;
        int layer;
        double hard = 0, age, above = Double.NaN, thick = Double.NaN, pure = 1;
        boolean planes = (parts & PLANE) != 0;
        n[0] = 0;
        n[1] = 1;
        n[2] = 0;
        if (w.in instanceof RockCover) {
            RockCalendar c = calendar;
            int e = w.pile, o = e * RockMaps.PILE, lo = c.first[e], hi = w.stage;
            w.place();
            double base = w.map(o + RockMaps.BASE), h = w.y - base, end = w.map(RockMaps.TOPS + hi);
            double mud = w.map(o + RockMaps.MUD), molten = w.map(RockMaps.MOLTEN);
            int lower, upper = RockMaps.TOPS + hi;
            double part;
            if (h > end) {
                // above the ground of its time: what filled the hollow that folds and faults had made
                int bed = (int) ((h - end) / 22);
                long r = RockDice.mix(seed ^ hi * 1009L + bed);
                double p = RockDice.unit(r);
                kind = p < 0.3 ? RockKind.CONGLOMERATE : p < 0.65 ? RockKind.SANDSTONE : p < 0.85 ? RockKind.MUDSTONE : RockKind.RED_BEDS;
                layer = 1000 + hi * 1024 + bed;
                age = c.to[hi];
                above = h - end - bed * 22;
                thick = 22;
                lower = upper;
                part = 0;
            } else {
                while (lo < hi) {
                    int m = lo + hi >> 1;
                    if (h <= w.map(RockMaps.TOPS + m)) hi = m;
                    else lo = m + 1;
                }
                upper = RockMaps.TOPS + lo;
                lower = lo == c.first[e] ? -1 : upper - 1;
                double from = lower < 0 ? 0 : w.map(lower), room = w.map(upper) - from;
                part = room > 0 ? Math.max(0, (h - from) / room) : 0;
                int bed = c.firstBed[lo], last = c.firstBed[lo + 1] - 1;
                while (bed < last && part > c.top[bed]) bed++;
                double foot = bed == c.firstBed[lo] ? 0 : c.top[bed - 1];
                kind = c.kind(lo, bed, w.map(o + RockMaps.GROUND), mud, molten, seas ? w.map(RockMaps.LAVA) : 0, seas ? w.map(RockMaps.ARC) : 0);
                layer = bed;
                hard = c.harder[bed];
                age = c.from[lo] + part * (c.to[lo] - c.from[lo]);
                above = (part - foot) * room;
                thick = (c.top[bed] - foot) * room;
                if (e == 0) {
                    RockKind was = kind;
                    kind = cooked(kind, w.map(RockMaps.COOKED));
                    if (kind != was) age = 0.5 * (c.worn[1] + c.ended[0]);
                }
            }
            pure = 1 - 0.35 * Math.min(1, Math.max(0, mud));
            if (planes) {
                double gx = w.mapX(o + RockMaps.BASE), gz = w.mapZ(o + RockMaps.BASE), lx = lower < 0 ? 0 : w.mapX(lower), lz = lower < 0 ? 0 : w.mapZ(lower);
                n[0] = -(gx + lx + part * (w.mapX(upper) - lx));
                n[2] = -(gz + lz + part * (w.mapZ(upper) - lz));
            }
        } else if (w.in instanceof RockVolcano v) {
            w.place();
            double h = w.y - w.map(RockMaps.FLOWS);
            long k = v.flowAt(h);
            kind = v.rock(k, w.map(RockMaps.ARCS), w.map(RockMaps.PALE));
            layer = RockVolcano.layer(k);
            age = RockVolcano.AGE;
            above = v.above(k, h);
            thick = v.thick(k);
            if (planes) {
                n[0] = -w.mapX(RockMaps.FLOWS);
                n[2] = -w.mapZ(RockMaps.FLOWS);
            }
        } else if (w.in instanceof RockPluton p) {
            kind = p.kind(w.inPart);
            layer = 0x20000000 | (int) (p.id + w.inPart) & 0x1FFFFFFF;
            age = p.age;
        } else if (w.in != null) {
            kind = RockKind.DOLERITE;
            layer = 0x20000000 | (int) (w.in.id + w.inPart * 7919L) & 0x1FFFFFFF;
            age = w.in.age;
        } else if (seas && under(w) > 0.5) {
            // the floor of the sea as it came up at a ridge: lava, the dykes that fed it, and what stayed below
            double deep = w.map(RockMaps.BASE) - w.y;
            int part = deep < 600 ? 0 : deep < 1900 ? 1 : 2;
            kind = part == 0 ? RockKind.BASALT : part == 1 ? RockKind.DOLERITE : RockKind.GABBRO;
            layer = 0x40000000 | part;
            age = source.seaAge(w.x, w.z);
            above = part == 0 ? 600 - deep : part == 1 ? 1900 - deep : 6000 - deep;
            thick = part == 0 ? 600 : part == 1 ? 1300 : 4100;
        } else {
            w.place();
            double f = w.x * bandX + w.z * bandZ, g = w.z * bandX - w.x * bandZ, ta = (g + 0.4 * w.y) / foldA, tb = (g - 0.3 * w.y) / foldB + 0.3;
            f += w.map(RockMaps.BEND) + 0.45 * w.y + 300 * RockDice.wave(ta) + 45 * RockDice.wave(tb);
            // (band k begins somewhere near k times the mean width)
            long k = (long) Math.floor(f / band);
            double at = f / band - k, start = 0.5 * RockDice.unit(bandHash(k));
            if (at < start) {
                k--;
                at += 1;
                start = 0.5 * RockDice.unit(bandHash(k));
            }
            long r = RockDice.mix(bandHash(k) + 5);
            double next = 1 + 0.5 * RockDice.unit(bandHash(k + 1));
            kind = bandKind(r);
            layer = 0x40000000 | (int) (r >>> 34);
            hard = 0.15 * (2 * RockDice.unit(RockDice.mix(r)) - 1);
            age = 1200 + 900 * RockDice.unit(RockDice.mix(seed + 77));
            above = (at - start) * band;
            thick = (next - start) * band;
            if (planes) {
                double sa = 300 / foldA * RockDice.waveSlope(ta), sb = 45 / foldB * RockDice.waveSlope(tb), sg = sa + sb;
                n[0] = bandX - sg * bandZ + w.mapX(RockMaps.BEND);
                n[1] = 0.45 + 0.4 * sa - 0.3 * sb;
                n[2] = bandZ + sg * bandX + w.mapZ(RockMaps.BEND);
                if (n[1] < 0) {   // (nobody knows which side of a gneiss is the younger one: up)
                    n[0] = -n[0];
                    n[1] = -n[1];
                    n[2] = -n[2];
                }
            }
        }
        if (w.baked > 0) {
            RockKind was = kind;
            kind = baked(kind, w.baked);
            if (kind != was) age = w.bakedAge;
        }
        if (w.crushed) {
            kind = RockKind.FAULT_ROCK;
            layer = 0x10000000 | (int) w.fault.id & 0x0FFFFFFF;
            hard = 0;
            age = w.fault.age;
            above = thick = Double.NaN;
        }
        if ((parts & KIND) != 0) {
            out.kind = kind;
            out.layer = layer;
            out.age = (float) age;
            out.hard = (float) Math.max(-1, Math.min(1, kind.mass.hard + hard));
            out.dissolves = (float) (kind.dissolves * pure);
            out.above = (float) above;
            out.thick = (float) thick;
        }
        if (planes) {
            out.layered = kind.layered;
            if (!kind.layered) {
                out.nx = out.nz = 0;
                out.ny = 1;
                return;
            }
            w.forward(n);
            double l = 1 / Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
            out.nx = (float) (n[0] * l);
            out.ny = (float) (n[1] * l);
            out.nz = (float) (n[2] * l);
        }
    }

    private long bandHash(long k) {
        return RockDice.mix(seed ^ 0xBADL + (bands > 0 ? Math.floorMod(k, bands) : k) * 0x9E3779B97F4A7C15L);
    }

    /** What heat and pressure at depth make of a rock, by their strength (0..1). */
    private static RockKind cooked(RockKind k, double t) {
        if (t < 0.35) return k;
        return switch (k) {
            case SHALE, MUDSTONE, CLAY, SILTSTONE, MARL, COAL_MEASURES -> t < 0.8 ? RockKind.SLATE : RockKind.SCHIST;
            case SANDSTONE, ARKOSE, CONGLOMERATE, RED_BEDS -> t < 0.55 ? k : RockKind.QUARTZITE;
            case LIMESTONE, DOLOMITE, CHALK -> t < 0.55 ? k : RockKind.MARBLE;
            case BASALT, ANDESITE, TUFF, RHYOLITE, VOLCANIC_BRECCIA -> t < 0.6 ? k : RockKind.SCHIST;
            default -> k;
        };
    }

    /** What an intrusion makes of the rock beside it, 1 at its wall. */
    private static RockKind baked(RockKind k, double t) {
        return switch (k) {
            case SHALE, MUDSTONE, CLAY, SILTSTONE, MARL, COAL_MEASURES -> t < 0.2 ? k : RockKind.HORNFELS;
            case SLATE, SCHIST, BASALT, ANDESITE, TUFF, VOLCANIC_BRECCIA -> t < 0.6 ? k : RockKind.HORNFELS;
            case SANDSTONE, ARKOSE, CONGLOMERATE, RED_BEDS -> t < 0.55 ? k : RockKind.QUARTZITE;
            case LIMESTONE, DOLOMITE, CHALK -> t < 0.35 ? k : RockKind.MARBLE;
            default -> k;
        };
    }

    /** The family of colours of a layer, by its number ({@link Rock#layer}). */
    public RockTone tone(int layer) {
        return RockTone.of(calendar, layer);
    }

    /** How likely (0..1) a place lies in the old, quiet core of a continent; without plates nobody knows, and it is the same small chance everywhere. */
    public double old(double x, double z) {
        return seas ? source.quiet(x, z) : 0.25;
    }

    // ---- many points

    private static final int SMALL = 4;

    @Override
    public boolean whole(double x0, double y0, double z0, double step, Rock out) {
        int last = RockSection.N - 1;
        double xa = x0 + 0.5 * step, za = z0 + 0.5 * step, ya = y0 + 0.5 * step, xb = x0 + (last + 0.5) * step, zb = z0 + (last + 0.5) * step, yb = y0 + (last + 0.5) * step;
        if (Math.floor(xa / COUNTRY) != Math.floor(xb / COUNTRY) || Math.floor(za / COUNTRY) != Math.floor(zb / COUNTRY) || ya < DEEP || yb > HIGH) return false;
        Desk d = desk();
        int n = near(events(xa, za), d.box.set(xa - 1e-3, ya - 1e-3, za - 1e-3, xb + 1e-3, yb + 1e-3, zb + 1e-3), d);
        return whole(xa, ya, za, xb, yb, zb, n, d, out);
    }

    /** The same for a box, given its corners and the events that may touch it (the first n of the desk's). */
    private boolean whole(double xa, double ya, double za, double xb, double yb, double zb, int n, Desk d, Rock out) {
        RockWalk w = d.walk;
        Corners c = d.corners;
        double[] b = d.moving;
        b[0] = 0.5 * (xa + xb);
        b[1] = 0.5 * (ya + yb);
        b[2] = 0.5 * (za + zb);
        b[3] = 0.5 * (xb - xa);
        b[4] = 0.5 * (yb - ya);
        b[5] = 0.5 * (zb - za);
        double[] heat = d.heat;
        heat[0] = heat[1] = 0;
        boolean known = false;
        int hi = calendar.stages - 1;
        for (int i = 0; i < n; i++) {
            if (d.near[i] instanceof RockSlip f) {
                if (!f.undo(b)) return false;
                known = false;
                continue;
            }
            if (d.near[i] instanceof RockPluton p) {
                int side = p.side(b, heat);
                if (side < 0) return false;
                if (side == 2) continue;
                out.kind = p.kind(side);
                out.layer = 0x20000000 | (int) (p.id + side) & 0x1FFFFFFF;
                return true;
            }
            if (d.near[i] instanceof RockFolds f) {
                if (f.misses(b)) continue;
                if (!f.undo(b, d.cuts, w.near)) return false;
                known = false;
                continue;
            }
            if (d.near[i] instanceof RockDykes y) {
                if (!y.misses(b)) return false;
                continue;
            }
            if (!known && !c.set(w, b[0] - b[3], b[2] - b[5], b[0] + b[3], b[2] + b[5], RockMaps.TOPS + calendar.stages)) return false;
            known = true;
            if (d.near[i] instanceof RockVolcano v) {
                int side = RockVolcano.side(c, b[1] - b[4], b[1] + b[4]);
                if (side < 0) continue;
                return side > 0 && v.flow(c, b[1] - b[4], b[1] + b[4], out);
            }
            if (d.near[i] instanceof RockSill s) {
                if (!s.misses(b, c)) return false;
                continue;
            }
            RockCover e = (RockCover) d.near[i];
            int side = e.side(c, b[1] - b[4], b[1] + b[4]);
            if (side == 0) return false;
            if (side > 0) return bed(c, e.pile, hi, b[1] - b[4], b[1] + b[4], out) && heated(heat, out);
            hi = e.stage - 1;
        }
        if (!known && !c.set(w, b[0] - b[3], b[2] - b[5], b[0] + b[3], b[2] + b[5], RockMaps.TOPS + calendar.stages)) return false;
        return oldest(c, w, b[0], b[1], b[2], b[3], b[4], b[5], out) && heated(heat, out);
    }

    /** Whether the least and the most heat a box had make the same of its rock; if so, it is that. */
    private static boolean heated(double[] heat, Rock out) {
        if (heat[1] <= 0) return true;
        RockKind k = heat[0] > 0 ? baked(out.kind, heat[0]) : out.kind;
        if (baked(out.kind, heat[1]) != k) return false;
        out.kind = k;
        return true;
    }

    /** Whether a box between {@code ya} and {@code yb} lies in one bed of a pile, of one kind. */
    private boolean bed(Corners at, int pile, int hi, double ya, double yb, Rock out) {
        RockCalendar c = calendar;
        int o = pile * RockMaps.PILE, lo = c.first[pile], base = o + RockMaps.BASE;
        double even = RockCover.EVEN;
        if (yb - at.least(base, RockMaps.TOPS + hi) > -even) return false;
        while (lo < hi && yb - at.least(base, RockMaps.TOPS + lo) > -even) lo++;
        boolean lowest = lo == c.first[pile];
        if (!lowest && ya - at.most(base, RockMaps.TOPS + lo - 1) < even) return false;
        int bed = c.firstBed[lo], last = c.firstBed[lo + 1] - 1;
        while (bed < last && !under(at, base, lo, lowest, c.top[bed], yb)) bed++;
        if (bed > c.firstBed[lo] && !over(at, base, lo, lowest, c.top[bed - 1], ya)) return false;
        if (c.mixed(bed, at, o + RockMaps.GROUND, o + RockMaps.MUD, RockMaps.MOLTEN, RockMaps.LAVA, RockMaps.ARC)) return false;
        RockKind kind = c.kind(lo, bed, at.at(0, o + RockMaps.GROUND), at.at(0, o + RockMaps.MUD), at.at(0, RockMaps.MOLTEN), at.at(0, RockMaps.LAVA), at.at(0, RockMaps.ARC));
        if (pile == 0) {
            if (at.crosses(RockMaps.COOKED, 1, 0, 0.35, 0.55, 0.6, 0.8)) return false;
            kind = cooked(kind, at.at(0, RockMaps.COOKED));
        }
        out.kind = kind;
        out.layer = bed;
        return true;
    }

    /** Height above a pile's base at which a part of a stage ends, at a corner. */
    private static double face(Corners at, int corner, int stage, boolean lowest, double part) {
        double from = lowest ? 0 : at.at(corner, RockMaps.TOPS + stage - 1);
        return from + part * (at.at(corner, RockMaps.TOPS + stage) - from);
    }

    private static boolean under(Corners at, int base, int stage, boolean lowest, double part, double y) {
        for (int c = 0; c < 4; c++) if (y - at.at(c, base) - face(at, c, stage, lowest, part) > -RockCover.EVEN) return false;
        return true;
    }

    private static boolean over(Corners at, int base, int stage, boolean lowest, double part, double y) {
        for (int c = 0; c < 4; c++) if (y - at.at(c, base) - face(at, c, stage, lowest, part) < RockCover.EVEN) return false;
        return true;
    }

    /** Whether a box around (x, y, z) lies in one band of the oldest rock, or one part of the sea's floor. */
    private boolean oldest(Corners at, RockWalk w, double x, double y, double z, double hx, double hy, double hz, Rock out) {
        if (seas && at.most(RockMaps.SEA) > 0.5) {
            if (at.least(RockMaps.SEA) <= 0.5 + 1e-9 || at.crosses(RockMaps.BASE, 1, -y - hy, 600, 1900) || at.crosses(RockMaps.BASE, 1, -y + hy, 600, 1900)) return false;
            double low = at.least(RockMaps.BASE) - y - hy, high = at.most(RockMaps.BASE) - y + hy;
            int part = low < 600 ? 0 : low < 1900 ? 1 : 2;
            if (part != (high < 600 ? 0 : high < 1900 ? 1 : 2)) return false;
            out.kind = part == 0 ? RockKind.BASALT : part == 1 ? RockKind.DOLERITE : RockKind.GABBRO;
            out.layer = 0x40000000 | part;
            return true;
        }
        w.x = x;
        w.y = y;
        w.z = z;
        w.place();
        double g = z * bandX - x * bandZ, ta = (g + 0.4 * y) / foldA, tb = (g - 0.3 * y) / foldB + 0.3;
        double f = x * bandX + z * bandZ + w.map(RockMaps.BEND) + 0.45 * y + 300 * RockDice.wave(ta) + 45 * RockDice.wave(tb);
        double sa = 300 / foldA * RockDice.waveSlope(ta), sb = 45 / foldB * RockDice.waveSlope(tb), sg = sa + sb;
        // it grows across the box as at its middle, but for the bend of the waves (at most 32) and of the map
        double da = (Math.abs(bandX) * hz + Math.abs(bandZ) * hx + 0.4 * hy) / foldA, db = (Math.abs(bandX) * hz + Math.abs(bandZ) * hx + 0.3 * hy) / foldB;
        double turn = Math.abs(at.at(0, RockMaps.BEND) - at.at(1, RockMaps.BEND) - at.at(2, RockMaps.BEND) + at.at(3, RockMaps.BEND));
        double off = Math.abs(bandX - sg * bandZ + w.mapX(RockMaps.BEND)) * hx + Math.abs(0.45 + 0.4 * sa - 0.3 * sb) * hy + Math.abs(bandZ + sg * bandX + w.mapZ(RockMaps.BEND)) * hz
                + 16 * (300 * da * da + 45 * db * db) + turn + 1e-3;
        long k = bandAt(f - off);
        if (bandAt(f + off) != k) return false;
        long r = RockDice.mix(bandHash(k) + 5);
        out.kind = bandKind(r);
        out.layer = 0x40000000 | (int) (r >>> 34);
        return true;
    }

    /** Number of the band in which a place across them lies: band k begins somewhere near k times the mean width. */
    private long bandAt(double f) {
        long k = (long) Math.floor(f / band);
        return f / band - k < 0.5 * RockDice.unit(bandHash(k)) ? k - 1 : k;
    }

    private static RockKind bandKind(long r) {
        double p = RockDice.unit(r);
        return p < 0.62 ? RockKind.GNEISS : p < 0.82 ? RockKind.SCHIST : p < 0.89 ? RockKind.QUARTZITE : p < 0.92 ? RockKind.MARBLE : RockKind.GRANODIORITE;
    }

    /** Those events of the country that may touch a box; the others would do nothing to any of its points. */
    private int near(RockEvent[] events, RockEvent.Box b, Desk d) {
        if (d.near.length < events.length) d.near = new RockEvent[events.length + 32];
        int n = 0;
        for (RockEvent e : events) if (e instanceof RockFolds f ? f.carries(b, d.cuts, d.walk.near) : e instanceof RockSlip s ? s.carries(b) : e.reaches(b)) d.near[n++] = e;
        return n;
    }

    @Override
    public void section(double x0, double y0, double z0, double step, int parts, RockSection out) {
        int last = RockSection.N - 1;
        double xa = x0 + 0.5 * step, za = z0 + 0.5 * step, ya = y0 + 0.5 * step, xb = x0 + (last + 0.5) * step, zb = z0 + (last + 0.5) * step, yb = y0 + (last + 0.5) * step;
        if (Math.floor(xa / COUNTRY) != Math.floor(xb / COUNTRY) || Math.floor(za / COUNTRY) != Math.floor(zb / COUNTRY) || ya < DEEP || yb > HIGH) {
            RockField.super.section(x0, y0, z0, step, parts, out);
            return;
        }
        Desk d = desk();
        // (a millimetre more: rounding)
        int n = near(events(xa, za), d.box.set(xa - 1e-3, ya - 1e-3, za - 1e-3, xb + 1e-3, yb + 1e-3, zb + 1e-3), d);
        RockEvent[] near = d.near;
        Rock r = d.rock;
        if ((parts & BLOCKS) != 0) {
            part(x0, y0, z0, step, 0, 0, 0, RockSection.N, n, d, out);
            RockKind first = RockKind.values()[out.kind[0]];
            boolean one = true;
            for (int q = 1; q < RockSection.SIZE && one; q++) one = out.kind[q] == out.kind[0];
            out.single = one ? first : null;
            return;
        }
        RockKind first = null;
        boolean one = true, kinds = (parts & KIND) != 0, planes = (parts & PLANE) != 0, faults = (parts & FAULT) != 0;
        int ask = parts & ~JOINTS;
        for (int k = 0; k <= last; k++) {
            double z = z0 + (k + 0.5) * step;
            for (int i = 0; i <= last; i++) {
                double x = x0 + (i + 0.5) * step;
                for (int j = 0; j <= last; j++) {
                    point(near, n, x, y0 + (j + 0.5) * step, z, ask, d, r);
                    int q = RockSection.index(i, j, k);
                    if (kinds) {
                        out.kind[q] = (byte) r.kind.ordinal();
                        out.layer[q] = r.layer;
                        out.hard[q] = r.hard;
                        out.dissolves[q] = r.dissolves;
                        if (first == null) first = r.kind;
                        one &= r.kind == first;
                    }
                    if (planes) {
                        out.nx[q] = r.nx;
                        out.ny[q] = r.ny;
                        out.nz[q] = r.nz;
                    }
                    if (faults) {
                        out.faultDistance[q] = r.faultDistance;
                        out.broken[q] = r.broken;
                    }
                }
            }
        }
        r.fault = null;
        if (kinds) out.single = one ? first : null;
    }

    /**
     * The kinds of rock of a cube of blocks in a section. Where not all of it is one bed or body its eight parts are looked at, down to cubes of {@value #SMALL}.
     */
    private void part(double x0, double y0, double z0, double step, int i0, int j0, int k0, int size, int n, Desk d, RockSection out) {
        double xa = x0 + (i0 + 0.5) * step, ya = y0 + (j0 + 0.5) * step, za = z0 + (k0 + 0.5) * step, more = (size - 1) * step;
        Rock r = d.rock;
        if (whole(xa, ya, za, xa + more, ya + more, za + more, n, d, r)) {
            byte kind = (byte) r.kind.ordinal();
            int layer = r.layer;
            // the place in the layer from the corners of the box
            float[] c = d.above;
            if (r.kind.layered) for (int q = 0; q < 8; q++) {
                point(d.near, n, (q & 1) == 0 ? xa : xa + more, (q & 2) == 0 ? ya : ya + more, (q & 4) == 0 ? za : za + more, KIND, d, r);
                c[q] = r.above;
            }
            else Arrays.fill(c, Float.NaN);
            float part = 1f / (size - 1);
            for (int j = 0; j < size; j++) {
                float v = j * part, e0 = c[0] + v * (c[2] - c[0]), e1 = c[1] + v * (c[3] - c[1]), e2 = c[4] + v * (c[6] - c[4]), e3 = c[5] + v * (c[7] - c[5]);
                for (int k = 0; k < size; k++) {
                    float w = k * part, low = e0 + w * (e2 - e0), more1 = (e1 + w * (e3 - e1) - low) * part;
                    int q = RockSection.index(i0, j0 + j, k0 + k);
                    for (int i = 0; i < size; i++, q++) {
                        out.kind[q] = kind;
                        out.layer[q] = layer;
                        out.above[q] = low + i * more1;
                    }
                }
            }
            return;
        }
        if (size > SMALL) {
            int half = size / 2;
            for (int q = 0; q < 8; q++) part(x0, y0, z0, step, i0 + (q & 1) * half, j0 + (q >> 1 & 1) * half, k0 + (q >> 2) * half, half, n, d, out);
            return;
        }
        for (int k = k0; k < k0 + size; k++) {
            for (int i = i0; i < i0 + size; i++) {
                for (int j = j0; j < j0 + size; j++) {
                    point(d.near, n, x0 + (i + 0.5) * step, y0 + (j + 0.5) * step, z0 + (k + 0.5) * step, KIND, d, r);
                    put(r, out, RockSection.index(i, j, k));
                }
            }
        }
    }

    private static void put(Rock r, RockSection out, int q) {
        out.kind[q] = (byte) r.kind.ordinal();
        out.layer[q] = r.layer;
        out.above[q] = r.above;
    }

    @Override
    public List<RockFault> faults(double x0, double z0, double x1, double z1) {
        RockEvent.Box b = new RockEvent.Box().set(x0, DEEP, z0, x1, HIGH, z1);
        List<RockFault> out = new ArrayList<>();
        RockEvent.Box here = new RockEvent.Box().set(x0, DEEP, z0, x1, HIGH, z1);
        for (RockEvent e : gather(b)) if (e instanceof RockSlip s && s.crosses(here)) out.add(s);
        return out;
    }

    // ---- joints

    /**
     * Joints are upright planes of the rock as it was laid down (or cooled), so folds and faults have carried them along. In one
     * country of some 20 km they all run the same way; each is in pieces that end and go on a little further aside.
     */
    private static final class Joints {
        /** The country or body of the place asked last, sets, and for each: direction, spacing, length of a piece. */
        private long family;
        private int sets;
        private final double[] dirX = new double[3], dirZ = new double[3], apart = new double[3], piece = new double[3];
        private double cx, cz;
        private final double[] g = new double[3];

        private void family(RockHistory h, RockWalk w) {
            sets = 0;
            family = 0;
            if (w.crushed) return;
            double turn, scale = 1;
            RockDice d;
            if (w.in == null || w.in instanceof RockCover || w.in instanceof RockVolcano) {
                if (w.in instanceof RockVolcano) scale = 0.4;   // (lava cracks closely as it cools)
                // the nearest of the points strewn over a lattice
                long gx = (long) Math.floor(w.x / JOINTED), gz = (long) Math.floor(w.z / JOINTED);
                double best = Double.POSITIVE_INFINITY;
                for (long j = gz - 1; j <= gz + 1; j++) {
                    for (long i = gx - 1; i <= gx + 1; i++) {
                        long r = h.round(i, JOINTED), f = id(0x70 + w.pile, r, j, 0) ^ h.seed;
                        RockDice c = new RockDice(f);
                        double px = (i + c.between(0.15, 0.85)) * JOINTED, pz = (j + c.between(0.15, 0.85)) * JOINTED, e = (px - w.x) * (px - w.x) + (pz - w.z) * (pz - w.z);
                        if (e < best) {
                            best = e;
                            family = f;
                            cx = px;
                            cz = pz;
                        }
                    }
                }
                d = new RockDice(family + 1);
                turn = h.source.strike(cx, cz) + 0.35 * d.bell();
            } else {
                family = w.in.id + w.inPart * 7919L;
                if (w.in instanceof RockPluton p) {
                    cx = p.cx;
                    cz = p.cz;
                } else {
                    cx = w.in instanceof RockDykes k ? k.cx : ((RockSill) w.in).cx;
                    cz = w.in instanceof RockDykes k ? k.cz : ((RockSill) w.in).cz;
                    scale = 0.12;   // (columns)
                }
                d = new RockDice(family + 1);
                turn = 2 * Math.PI * d.next();
            }
            sets = 2;
            for (int s = 0; s < 2; s++) {
                double t = turn + (s == 0 ? 0 : Math.PI / 2 + 0.12 * d.bell());
                dirX[s] = Math.cos(t);
                dirZ[s] = Math.sin(t);
                apart[s] = scale * d.between(32, 58) * (s == 0 ? 1 : 1.3);
                piece[s] = scale * (s == 0 ? d.between(500, 1500) : d.between(90, 320));
            }
        }

        private double along(RockWalk w, int s) {
            return (w.x - cx) * dirX[s] + (w.z - cz) * dirZ[s];
        }

        /** Number of the piece of joint k beside the point. */
        private long number(RockWalk w, int s, long k) {
            double run = (w.z - cz) * dirX[s] - (w.x - cx) * dirZ[s];
            long m = (long) Math.floor(run / piece[s] + RockDice.unit(RockDice.mix(family + 31 * s + k)));
            return RockDice.mix(RockDice.mix(family + s * 0x9E37L + k * 0xD1B54A32D192ED03L) + m);
        }

        private double place(int s, long k, long number) {
            return (k + 0.5 + 0.3 * (2 * RockDice.unit(RockDice.mix(number)) - 1)) * apart[s];
        }

        void at(RockHistory h, RockEvent[] all, double x, double y, double z, Desk desk, Rock out) {
            // (the joints near a point are looked for up to 200 m off; events beyond that do nothing there)
            RockEvent.Box b = desk.box.set(x - 201, y - 201, z - 201, x + 201, y + 201, z + 201);
            boolean here = Math.floor((x - 201) / COUNTRY) == Math.floor((x + 201) / COUNTRY) && Math.floor((z - 201) / COUNTRY) == Math.floor((z + 201) / COUNTRY)
                    && y - 201 >= DEEP && y + 201 <= HIGH;
            int n;
            RockEvent[] e;
            if (here) {
                n = h.near(all, b, desk);
                e = desk.near;
            } else {
                e = h.gather(b);
                n = e.length;
            }
            RockWalk w = desk.walk;
            w.start(x, y, z, true);
            walk(e, n, w);
            family(h, w);
            out.joints = sets;
            long home = family;
            for (int s = 0; s < out.joints; s++) {
                slope(w, s);
                double l = Math.sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2]), nx = g[0] / l, ny = g[1] / l, nz = g[2] / l, q = along(w, s);
                out.jointNormal[3 * s] = (float) nx;
                out.jointNormal[3 * s + 1] = (float) ny;
                out.jointNormal[3 * s + 2] = (float) nz;
                out.jointSpacing[s] = (float) (apart[s] / l);
                out.jointLength[s] = (float) piece[s];
                long middle = (long) Math.floor(q / apart[s]);
                double best = 200;
                long which = 0;
                for (int c = 0; c < 5; c++) {   // (0, 1, -1, 2, -2 joints on)
                    long k = middle + ((c & 1) == 0 ? -(c >> 1) : c + 1 >> 1);
                    w.start(x, y, z, true);
                    walk(e, n, w);
                    family(h, w);
                    long number = number(w, s, k);
                    double to = place(s, k, number), d = (to - q) / l;
                    if (Math.abs(d) > 1.3 * best) continue;
                    for (int turn = 0; turn < 12; turn++) {
                        if (!(Math.abs(d) < 200)) break;
                        w.start(x + d * nx, y + d * ny, z + d * nz, true);
                        walk(e, n, w);
                        family(h, w);
                        if (family != home) break;
                        slope(w, s);
                        double off = to - along(w, s), steep = g[0] * nx + g[1] * ny + g[2] * nz;
                        if (Math.abs(off) < 0.01 * Math.abs(steep)) {
                            if (Math.abs(d) < best && number(w, s, k) == number) {
                                best = Math.abs(d);
                                out.jointDistance[s] = (float) d;
                                which = number;
                            }
                            break;
                        }
                        if (steep < 0.1 * l) break;
                        d += off / steep;
                    }
                }
                if (which == 0) out.jointDistance[s] = Float.POSITIVE_INFINITY;
                out.jointNumber[s] = (int) (which >>> 32);
                w.start(x, y, z, true);
                walk(e, n, w);
                family(h, w);
            }
        }

        /** Which way, and how fast, the place across the joints of a set grows at the point where the walk began. */
        private void slope(RockWalk w, int s) {
            g[0] = dirX[s];
            g[1] = 0;
            g[2] = dirZ[s];
            w.forward(g);
        }
    }
}
