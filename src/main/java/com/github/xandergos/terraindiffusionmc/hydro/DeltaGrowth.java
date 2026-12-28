package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * How a large river builds land out into the sea, against the waves and the tide of that coast.
 *
 * <p>The three forces are the corners of Galloway's triangle, as Seybold, Andrade and Herrmann (2007, "Modeling river
 * delta formation", arXiv 0711.3283) describe them: deltas ruled by their river have many arms with a lobe at each,
 * those ruled by waves a smooth shore of beaches bulging out round one or two mouths, those ruled by the tide a funnel
 * of water full of long islands lying along the stream. Here none is chosen: all three act at once, each as strong as
 * it is at that mouth.
 *
 * <h2>Model</h2>
 * A one-line model of the coast, as in the mod's coastline evolution ({@code CoastEvolution}, after Ashton and Murray
 * 2006), fed with sand at the river's mouths. The land is a smooth field {@code F} (1 land, 0 sea) on a square grid.
 * Each step
 * <ul>
 *   <li>every mouth sets down its share of the river's sand ahead of it, part of it as splays beside the arm's last
 *       stretch, in the shallow bays between the arms;</li>
 *   <li>the waves carry the new sand along the shore ({@code Q = K H^(12/5) cos^(6/5) a sin a}), out of the
 *       shadow of the land; the old coast itself does not wear;</li>
 *   <li>a mouth moves on as the shore before it does, bending a little, away from the land behind it;</li>
 *   <li>an arm that has run some widths since its last fork, and whose sand the waves there cannot carry off, forks
 *       round the bar before its mouth. As every fork halves an arm's sand, the forks stop by themselves
 *       where the waves have the better of it. Where the tide is strong the arms fork at a narrow angle and
 *       run on side by side.</li>
 * </ul>
 * Sand is kept: what the river brings is what the land gains (times the depth it is built over).
 *
 * <p>Deterministic: the only chance in it is drawn from the seed given. No world positions enter.
 */
public final class DeltaGrowth {
    /** Wave directions (from +column towards +row). */
    public static final int ND = 24;
    /** Interface width (cells) and rate of the land's edge; smoothing of its normal (cells). */
    private static final float EPS = 0.9f, GAM = 0.24f, SIG = 1.5f;
    /** Cells of shore per step at unit transport gradient; how far land up-wave shadows (cells); steps between wave updates. */
    private static final float C = 0.8f;
    private static final int SHADOW = 28, EVERY = 16;
    /** Share of the sine of a wave's angle left by the shelf (as the coastline evolution). */
    private static final float REFR = 0.75f;
    /** Most land (cells) a river sets down in a step. */
    static final float FEED = 0.9f;
    /** Most steps, arms and mouths. */
    static final int MAX_STEPS = 4200, MAX_ARMS = 60, MAX_MOUTHS = 14;
    /** An arm forks after about this many widths since its last fork. */
    static final float FORK_W = 11f;
    /** Share of an arm's sand that breaks out beside its last stretch; how far (cells) it gets. */
    static final float SPLAY = 0.15f, SPLAY_FAR = 3.5f;
    /** Smallest arm (m^3/s) that forks. */
    static final float FORK_Q = 90f;
    /** Times the sand the waves carry off that an arm must bring to fork at times, and how much more to fork always. */
    static final float RULE = 1.2f, RULE_BAND = 2f;
    /** Angle (degrees) between two arms at a fork: where the river rules, and where the tide does. */
    static final float FORK_DEG = 72f, FORK_TIDE_DEG = 14f;
    /**
     * A river breaks out of its bed (an avulsion) where the way on to its mouth has grown this many times as long as
     * the way to the nearest bay beside it; the share of the water the new arm takes.
     */
    static final float BREAK_LONG = 2.2f, BREAK_SHARE = 0.55f;
    /** An arm left with less water than this (m^3/s) silts up. */
    static final float LEAST_Q = 12f;
    /** The tide's water falls to a third every this share of the delta's length up an arm. */
    static final float TIDE_UP = 0.2f;
    /** Land that stands beside an arm, in widths of the arm, and least of it (cells); the last stretch before a mouth that has none (widths). */
    static final float BANK_W = 0.7f, BANK_LEAST = 1.3f, BANK_FREE = 1.5f;
    /** Water (cells) that silts up when banks shut it off; a larger one stays as a lagoon. */
    static final int BANK_POOL = 12;
    /** Cells of sea kept free at the grid's rim. */
    static final int RIM = 7;

    /** Transport by angle off the seaward normal (unit energy), and its slope. */
    private static final float[] QT = new float[1024], DQT = new float[1024];
    /** The largest transport to one side. */
    public static final float QT_MAX;

    static {
        float top = 0f;
        for (int k = 0; k < 1024; k++) {
            double a = (k + 0.5) / 1024 * 2 * Math.PI, c = Math.cos(a), s = REFR * Math.sin(a);
            QT[k] = c <= 0 ? 0f : (float) (Math.pow(1 - s * s, 0.6) * s * Math.sqrt(c));
            top = Math.max(top, QT[k]);
        }
        for (int k = 0; k < 1024; k++) DQT[k] = (QT[(k + 4) & 1023] - QT[(k - 4) & 1023]) / (float) (8 * 2 * Math.PI / 1024);
        QT_MAX = top;
    }

    /** One arm of the river: from its fork (or the delta's head) to its mouth. */
    public static final class Arm {
        /** Course, in cells of the grid (row, column); its first vertex is the last one of the arm it left. */
        public float[] r = new float[64], c = new float[64];
        /** Vertices that are the river's own old course: vertex {@code k} of them lies {@code given - k} quarter cells above the old mouth. */
        public int given;
        public int n;
        /** Share of the river's water, and of its sand. */
        public float share;
        /** The arm it left, or -1. */
        public int from = -1;
        /** Whether it reaches the sea (an arm that forked, or was given up, does not). */
        public boolean mouth = true;
        /** Whether it was given up while the delta grew (its water went to the arm beside it). */
        public boolean dead;
        /** Its share of the water when it silted up. */
        public float was;
        /** When it began, 0 (oldest) to 1. */
        public float born;
        float dr, dc, turn, since, next, carry;
        int stuck, close;

        void add(float rr, float cc) {
            if (n == r.length) {
                r = Arrays.copyOf(r, 2 * n);
                c = Arrays.copyOf(c, 2 * n);
            }
            r[n] = rr;
            c[n++] = cc;
        }
    }

    /** What to grow. */
    public static final class Site {
        /** Cells per side, and their size (m). */
        public int n;
        public float dx;
        /** Ground (m over the sea) of the cells. */
        public float[] z;
        /** Energy (H^(12/5), 1 for waves of {@link #waveSand}) from each direction: {@code [k * L * L + row * L + column]} on L x L points over the grid. */
        public float[] energy;
        public int lattice;
        /** The river's course from the delta's head to the old mouth, and the way out to sea there (row, column). */
        public float[] courseR, courseC;
        public float dirR, dirC;
        /** Discharge (m^3/s); sand (m^3/s as it lies); sand (m^3/s) waves of unit energy carry at unit transport. */
        public float q, sand, waveSand;
        /** Water the tide moves in the lowest reach against the river's own (0 none). */
        public float tide;
        /** Years of building; most land (cells) it may build. */
        public float years, most;
        public long seed;
    }

    public final Site s;
    /** Land (1) and sea (0) as it was and as it is. */
    public float[] before;
    public final float[] land;
    /** When each cell became land, 0 to 1 (the end); 0 for the old land, 2 for the sea. */
    public float[] born;
    /** How open to the waves each cell's shore lay when it became land, 0 to 1. */
    public float[] open;
    public final List<Arm> arms = new ArrayList<>();
    /** Years it grew, steps taken, and the waves' share of the work at the old mouth (0 none, 0.5 as much sand as the river brings). */
    public float years;
    public int steps;
    public float waveShare;

    private final int n;
    private float[] iD;
    /** The arm (its number + 1) that runs over each cell, 0 where none does. */
    private short[] bed;
    /** Share of the waves that reach each shore cell; the land when its age was last noted. */
    private float[] reached, last;
    private int mouths = 1;
    private long rng;

    private DeltaGrowth(Site s) {
        this.s = s;
        n = s.n;
        before = new float[n * n];
        born = new float[n * n];
        open = new float[n * n];
        reached = new float[n * n];
        last = new float[n * n];
        iD = new float[n * n];
        bed = new short[n * n];
        land = new float[n * n];
        rng = s.seed;
    }

    /** Lets go of what only the growing needed. */
    void trim() {
        before = born = open = iD = reached = last = null;
        bed = null;
        s.z = s.energy = null;
    }

    /** Writes the finished delta, before {@link #trim}: all that {@link RiverDelta} is made from ({@link KeptDeltas}). */
    void write(java.io.DataOutputStream o) throws java.io.IOException {
        o.writeInt(n);
        for (float v : new float[]{s.dx, s.dirR, s.dirC, s.q, s.sand, s.waveSand, s.tide, s.years, s.most, years, waveShare, length}) o.writeFloat(v);
        o.writeInt(s.lattice);
        o.writeLong(s.seed);
        for (int v : new int[]{steps, banked, reopened}) o.writeInt(v);
        KeptDeltas.numbers(o, s.courseR);
        KeptDeltas.numbers(o, s.courseC);
        for (float[] f : new float[][]{before, land, born, open}) KeptDeltas.numbers(o, f);
        o.writeInt(arms.size());
        for (int a = 0; a < arms.size(); a++) {
            Arm m = arms.get(a);
            KeptDeltas.numbers(o, Arrays.copyOf(m.r, m.n));
            KeptDeltas.numbers(o, Arrays.copyOf(m.c, m.n));
            for (int v : new int[]{m.given, m.from}) o.writeInt(v);
            for (float v : new float[]{m.share, m.was, m.born, below[a]}) o.writeFloat(v);
            o.writeBoolean(m.mouth);
            o.writeBoolean(m.dead);
        }
    }

    /** A delta as it was written, without the ground and the waves it was grown from. */
    static DeltaGrowth read(java.io.DataInputStream o) throws java.io.IOException {
        Site s = new Site();
        s.n = KeptDeltas.cells(o);
        float[] v = new float[12];
        for (int k = 0; k < v.length; k++) v[k] = KeptDeltas.number(o);
        s.dx = v[0];
        s.dirR = v[1];
        s.dirC = v[2];
        s.q = v[3];
        s.sand = v[4];
        s.waveSand = v[5];
        s.tide = v[6];
        s.years = v[7];
        s.most = v[8];
        if (!(s.dx >= 1f && s.dx <= 1e4f)) throw new java.io.IOException("cells of " + s.dx + " m");
        s.lattice = o.readInt();
        s.seed = o.readLong();
        int steps = o.readInt(), banked = o.readInt(), reopened = o.readInt(), nn = s.n * s.n;
        s.courseR = KeptDeltas.course(o, s.n);
        s.courseC = KeptDeltas.course(o, s.n);
        DeltaGrowth g = new DeltaGrowth(s);
        g.steps = steps;
        g.banked = banked;
        g.reopened = reopened;
        g.years = v[9];
        g.waveShare = v[10];
        g.length = v[11];
        g.before = KeptDeltas.field(o, nn);
        System.arraycopy(KeptDeltas.field(o, nn), 0, g.land, 0, nn);
        g.born = KeptDeltas.field(o, nn);
        g.open = KeptDeltas.field(o, nn);
        int count = KeptDeltas.arms(o);
        g.below = new float[count];
        for (int a = 0; a < count; a++) {
            Arm m = new Arm();
            m.r = KeptDeltas.course(o, s.n);
            m.c = KeptDeltas.course(o, s.n);
            m.n = m.r.length;
            m.given = o.readInt();
            m.from = o.readInt();
            m.share = KeptDeltas.number(o);
            m.was = KeptDeltas.number(o);
            m.born = KeptDeltas.number(o);
            g.below[a] = KeptDeltas.number(o);
            m.mouth = o.readBoolean();
            m.dead = o.readBoolean();
            if (m.c.length != m.n || m.given < 0 || m.given > m.n + 1 || m.from < -1 || m.from >= count) throw new java.io.IOException("arm " + a);
            g.arms.add(m);
        }
        return g;
    }

    /** Grows the delta of a site. */
    public static DeltaGrowth grow(Site s) {
        DeltaGrowth g = new DeltaGrowth(s);
        g.run();
        return g;
    }

    private float next() {
        long h = rng += 0x9E3779B97F4A7C15L;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 40) / (float) (1 << 24);
    }

    private static float sm(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    /** Bilinear value of a field at (row, column), cell centres at whole numbers. */
    private float at(float[] f, float r, float c) {
        r = Math.max(0f, Math.min(n - 1.001f, r));
        c = Math.max(0f, Math.min(n - 1.001f, c));
        int a = (int) r, b = (int) c, x = a * n + b;
        float u = r - a, v = c - b;
        return (f[x] * (1 - v) + f[x + 1] * v) * (1 - u) + (f[x + n] * (1 - v) + f[x + n + 1] * v) * u;
    }

    /** Wave energy from direction k at a cell. */
    private float energy(int k, int r, int c) {
        int L = s.lattice;
        float u = r * (L - 1f) / (n - 1f), v = c * (L - 1f) / (n - 1f);
        int a = Math.min(L - 2, (int) u), b = Math.min(L - 2, (int) v), o = (k * L + a) * L + b;
        u -= a;
        v -= b;
        return (s.energy[o] * (1 - v) + s.energy[o + 1] * v) * (1 - u) + (s.energy[o + L] * (1 - v) + s.energy[o + L + 1] * v) * u;
    }

    private void run() {
        int nn = n * n;
        // the depth (m) land is built over: the shoreface's, or the water's where that is deeper
        float ref = 10f;
        for (int x = 0; x < nn; x++) iD[x] = ref / Math.max(ref, -s.z[x]);
        float[] d = distance(s.z, n, 40f);
        for (int x = 0; x < nn; x++) {
            before[x] = 1f / (1f + (float) Math.exp(-d[x] / EPS));
            land[x] = last[x] = before[x];
            born[x] = before[x] > 0.5f ? 0f : 2f;
        }
        funnel();
        // the longest step the waves here allow
        float top = 0f;
        int L = s.lattice;
        for (int p = 0; p < L * L; p++) {
            float e = 0f;
            for (int k = 0; k < ND; k++) e += s.energy[k * L * L + p];
            top = Math.max(top, e);
        }
        float cE = C / Math.max(1e-3f, top);
        float yr = 3.156e7f, cellM3 = s.dx * s.dx * ref;
        float dt = cE * cellM3 / s.waveSand;                       // seconds a step
        float feed = s.sand * dt / cellM3;                         // cells of land a step
        // (no mouth may set down more than the shore before it takes up in a step)
        if (feed > FEED) {
            dt *= FEED / feed;
            cE *= FEED / feed;
            feed = FEED;
        }
        int want = Math.max(1, (int) Math.min(MAX_STEPS, Math.min(s.most / feed, s.years * yr / dt)));

        Arm trunk = new Arm();
        trunk.share = 1f;
        float l = (float) Math.hypot(s.dirR, s.dirC);
        s.dirR /= l;
        s.dirC /= l;
        trunk.dr = s.dirR;
        trunk.dc = s.dirC;
        trunk.add(s.courseR[0], s.courseC[0]);
        bed[clamp(s.courseR[0]) * n + clamp(s.courseC[0])] = 1;
        for (int k = 1; k < s.courseR.length; k++) {
            while (true) {
                float r = trunk.r[trunk.n - 1], c = trunk.c[trunk.n - 1], a = s.courseR[k] - r, b = s.courseC[k] - c;
                float w = (float) Math.hypot(a, b);
                if (w < 0.25f) break;
                trunk.add(r + 0.25f * a / w, c + 0.25f * b / w);
                int x = clamp(trunk.r[trunk.n - 1]) * n + clamp(trunk.c[trunk.n - 1]);
                bed[x] = 1;
            }
        }
        trunk.given = trunk.n;
        trunk.next = fork(1f);
        arms.add(trunk);
        waveShare = 1f / (1f + against(trunk, trunk.r[trunk.n - 1], trunk.c[trunk.n - 1]));

        Shore w = new Shore(cE);
        for (steps = 0; steps < want; steps++) {
            float t = steps / (float) want;
            boolean full = false;
            int count = arms.size();
            for (int a = 0; a < count; a++) {
                Arm m = arms.get(a);
                if (!m.mouth) continue;
                advance(a, m, t, feed);
                full |= m.r[m.n - 1] < RIM || m.c[m.n - 1] < RIM || m.r[m.n - 1] > n - 1 - RIM || m.c[m.n - 1] > n - 1 - RIM;
            }
            if (steps % 25 == 24) avulse(t);
            w.step(steps % EVERY == 0);
            if (steps % 8 == 7 || full || steps == want - 1) note(t);
            if (full) break;
        }
        float end = steps / (float) want;
        for (int x = 0; x < nn; x++) {
            if (born[x] > 0f && born[x] <= 1f) born[x] = Math.min(1f, born[x] / Math.max(end, 1e-3f));
        }
        for (Arm m : arms) m.born = Math.min(1f, m.born / Math.max(end, 1e-3f));
        years = steps * dt / yr;
        shut(pools());
        measure();
        for (int a = 0; a < arms.size(); a++) wind(a);
        banks();
    }

    /** Notes the cells that have become land since the last time: when, and how open their shore lay. */
    private void note(float t) {
        for (int x = 0; x < n * n; x++) {
            float f = land[x];
            if (f > 0.5f && born[x] > 1f) {
                float a = last[x];
                born[x] = lastT + (t - lastT) * Math.max(0f, Math.min(1f, (0.5f - a) / Math.max(1e-6f, f - a)));
                open[x] = reached[x];
            } else if (f <= 0.5f && born[x] > 0f && born[x] <= 1f) {
                born[x] = 2f;
            }
            last[x] = f;
        }
        lastT = t;
    }

    private float lastT;

    /**
     * Water the delta has shut off. A long lake stays: a lagoon behind a spit, a bay between two old arms. A round one
     * is a gap no arm happened to fill: it silts up from the floods round it. Returns the cells of the open sea.
     */
    private boolean[] pools() {
        int[] q = new int[n * n];
        boolean[] seen = new boolean[n * n], sea = new boolean[n * n];
        for (int x0 = 0; x0 < n * n; x0++) {
            if (seen[x0] || land[x0] > 0.5f) continue;
            int head = 0, tail = 0;
            boolean out = false;
            double sr = 0, sc = 0, rr = 0, cc = 0, rc = 0;
            q[tail++] = x0;
            seen[x0] = true;
            while (head < tail) {
                int x = q[head++], r = x / n, c = x - r * n;
                sr += r;
                sc += c;
                rr += r * r;
                cc += c * c;
                rc += r * c;
                if (r == 0 || c == 0 || r == n - 1 || c == n - 1) {
                    out = true;
                    continue;
                }
                for (int d = 0; d < 4; d++) {
                    int y = x + (d == 0 ? 1 : d == 1 ? -1 : d == 2 ? n : -n);
                    if (!seen[y] && land[y] <= 0.5f) {
                        seen[y] = true;
                        q[tail++] = y;
                    }
                }
            }
            if (out) {
                for (int k = 0; k < tail; k++) sea[q[k]] = true;
                continue;
            }
            double m = tail, vr = rr / m - sr * sr / m / m + 0.08, vc = cc / m - sc * sc / m / m + 0.08, v = rc / m - sr * sc / m / m;
            double a = 0.5 * (vr + vc), b = Math.sqrt(0.25 * (vr - vc) * (vr - vc) + v * v);
            if (m >= 8 && a + b > 5.5 * (a - b)) continue;
            // (as old as the youngest of its rim)
            float age = 0f;
            for (int k = 0; k < tail; k++) for (int d = -1; d <= 1; d++) for (int e = -1; e <= 1; e++) if (born[q[k] + d * n + e] <= 1f) age = Math.max(age, born[q[k] + d * n + e]);
            for (int k = 0; k < tail; k++) {
                land[q[k]] = Math.max(land[q[k]], 0.8f);
                born[q[k]] = Math.min(age, 0.9f);
                open[q[k]] = 0f;
            }
            // (and its rim, half land, with it)
            for (int k = 0; k < tail; k++) for (int d = -1; d <= 1; d++) for (int e = -1; e <= 1; e++) land[q[k] + d * n + e] = Math.max(land[q[k] + d * n + e], 0.8f);
        }
        return sea;
    }

    /** Arms that end before the open sea, in a bay the others have filled up round them, leave their water to those. */
    private void shut(boolean[] sea) {
        for (boolean more = true; more; ) {
            more = false;
            for (int a = 1; a < arms.size() && mouths > 1; a++) {
                Arm m = arms.get(a);
                if (!m.mouth || m.from < 0) continue;
                int r = clamp(m.r[m.n - 1]), c = clamp(m.c[m.n - 1]);
                boolean open = false;
                for (int d = -4; d <= 4 && !open; d++)
                    for (int e = -4; e <= 4 && !open; e++)
                        open = d * d + e * e <= 16 && r + d >= 0 && c + e >= 0 && r + d < n && c + e < n && sea[(r + d) * n + c + e];
                if (open && !blind(m)) continue;
                silt(a);
                more = true;
            }
        }
        // (and one that has only just forked still ends as one)
        for (int a = 0; a < arms.size(); a++) {
            Arm m = arms.get(a);
            if (m.dead || m.mouth) continue;
            int young = 0, old = 0;
            for (Arm o : arms)
                if (o.from == a && !o.dead) {
                    if (o.mouth && o.n < 6) young++;
                    else old++;
                }
            if (young == 0) continue;
            for (int b = 0; b < arms.size(); b++) {
                Arm o = arms.get(b);
                if (o.from != a || o.dead || !o.mouth || o.n >= 6) continue;
                if (old > 0) silt(b);
                else {
                    o.dead = true;
                    o.mouth = false;
                    o.share = 0f;
                    mouths--;
                }
            }
            if (old == 0) {
                m.mouth = true;
                mouths++;
            }
        }
    }

    /**
     * Where the tide is strong it has kept the drowned valley open: a funnel from the head to the old coast, which
     * the river then fills with long islands. The stronger the tide, the wider it opens (none at no tide).
     */
    private void funnel() {
        float l = (float) Math.hypot(s.dirR, s.dirC), dr = s.dirR / l, dc = s.dirC / l, t = tideShare();
        int way = 0;
        while (way < n && at(land, s.courseR[0] + way * dr, s.courseC[0] + way * dc) > 0.5f) way++;
        float wide = 0.75f * t * t * way;
        if (wide < 1f) return;
        for (int r = 0; r < n; r++)
            for (int c = 0; c < n; c++) {
                float u = (r - s.courseR[0]) * dr + (c - s.courseC[0]) * dc, v = Math.abs((c - s.courseC[0]) * dr - (r - s.courseR[0]) * dc);
                if (u < 0f) continue;
                float h = wide * (float) Math.exp(Math.min(1f, (u - way) / (0.45f * way)));
                float f = 1f / (1f + (float) Math.exp(-(v - h) / EPS));
                int x = r * n + c;
                if (f < land[x]) {
                    before[x] = land[x] = last[x] = f;
                    if (f <= 0.5f) born[x] = 2f;
                }
            }
    }

    /** Way (cells) an arm of this share runs before it may fork. */
    private float fork(float share) {
        return Math.max(5f, FORK_W * (0.7f + 0.7f * next()) * HydroNetwork.width(share * s.q) / s.dx);
    }

    /** The sand an arm brings against what the waves could carry off to both sides of a place. */
    private float against(Arm m, float r, float c) {
        float e = 0f;
        for (int k = 0; k < ND; k++) e += energy(k, clamp(r), clamp(c));
        return s.sand * m.share / Math.max(1e-9f, s.waveSand * e * 1.2f * QT_MAX);
    }

    /** Whether another arm runs within {@code room} cells to either side of an arm's tip. */
    private boolean beside(int id, Arm m, float room) {
        float r = m.r[m.n - 1], c = m.c[m.n - 1];
        for (float u = 0.75f; u <= room + 0.5f; u += 0.5f)
            if (taken(id, m, r + u * m.dc, c - u * m.dr) || taken(id, m, r - u * m.dc, c + u * m.dr)) return true;
        return false;
    }

    /** Whether another arm lies at a place: not this one, nor the one it left close to where it left it. */
    private boolean taken(int id, Arm m, float r, float c) {
        int o = bed[clamp(r) * n + clamp(c)] - 1;
        if (o < 0 || o == id) return false;
        float a = r - m.r[0], b = c - m.c[0];
        float far = 3f + 7f * tideShare();
        return a * a + b * b > far * far;
    }

    private void advance(int id, Arm m, float t, float feed) {
        for (int k = 0; k < 3; k++) {
            float r = m.r[m.n - 1], c = m.c[m.n - 1];
            if (at(land, r + 0.8f * m.dr, c + 0.8f * m.dc) <= 0.5f) {
                m.stuck = 0;
                break;
            }
            // over old land it keeps to low ground
            float best = 0f, cost = Float.MAX_VALUE;
            {
                for (int a = -2; a <= 2; a++) {
                    double g = Math.toRadians(16 * a);
                    float rr = (float) (m.dr * Math.cos(g) - m.dc * Math.sin(g)), cc = (float) (m.dr * Math.sin(g) + m.dc * Math.cos(g));
                    float hi = 0f;
                    for (int u = 2; u <= 6; u += 2) hi = Math.max(hi, Math.min(30f, at(s.z, r + u * rr, c + u * cc)));
                    float v = hi + 0.25f * Math.abs(a);
                    // (never back towards the land the river comes from)
                    float on = rr * s.dirR + cc * s.dirC;
                    if (on < 0.1f) v += 8f * (0.1f - on);
                    // (and off the beds of the other arms)
                    for (float u = 1.5f; u <= 4.5f; u += 1f) if (taken(id, m, r + u * rr, c + u * cc)) v += 12f / u;
                    if (v < cost) {
                        cost = v;
                        best = (float) g;
                    }
                }
            }
            m.turn = 0.86f * m.turn + 0.30f * (next() - 0.5f);
            double g = 0.45 * best + 0.12 * m.turn;
            float rr = (float) (m.dr * Math.cos(g) - m.dc * Math.sin(g)), cc = (float) (m.dr * Math.sin(g) + m.dc * Math.cos(g));
            // away from the land behind and beside it
            float gr = at(land, r + 3f, c) - at(land, r - 3f, c), gc = at(land, r, c + 3f) - at(land, r, c - 3f);
            rr -= 0.05f * gr;
            cc -= 0.05f * gc;
            // where the tide runs in and out, along its stream
            rr += 0.08f * tideShare() * s.dirR;
            cc += 0.08f * tideShare() * s.dirC;
            // and out to sea, across the old land
            if (m.stuck > 24) {
                rr += 0.1f * s.dirR;
                cc += 0.1f * s.dirC;
            }
            float l = (float) Math.hypot(rr, cc) + 1e-6f;
            m.dr = rr / l;
            m.dc = cc / l;
            if (taken(id, m, r + 0.9f * m.dr, c + 0.9f * m.dc)) {
                // nowhere to go but into another arm: it silts up
                silt(id);
                return;
            }
            m.add(r + 0.25f * m.dr, c + 0.25f * m.dc);
            int x = clamp(m.r[m.n - 1]) * n + clamp(m.c[m.n - 1]);
            if (bed[x] == 0) bed[x] = (short) (id + 1);
            // side by side with another arm, with no room for land between them: the two are one
            float room = 1.2f + 0.8f * HydroNetwork.width(m.share * s.q) / s.dx;
            m.close = beside(id, m, room) ? m.close + 1 : Math.max(0, m.close - 1);
            if (m.close > 14 && m.from >= 0) {
                silt(id);
                return;
            }
            m.since += 0.25f;
            m.stuck++;
        }
        float r = m.r[m.n - 1], c = m.c[m.n - 1];
        if (at(land, r + 2.5f * m.dr, c + 2.5f * m.dc) >= 0.5f) {
            // (no sea before it yet: it fills the hollows beside it)
            m.carry = Math.min(splay(m, feed * m.share + m.carry), 6f * feed);
        } else {
            float give = feed * m.share + m.carry, w = HydroNetwork.width(m.share * s.q) / s.dx;
            m.carry = 0f;
            // the tide takes part of the sand out along the stream, below the water
            give *= 1f - 0.5f * tideShare();
            float side = SPLAY * (1f - tideShare()) * give;
            // (the ebb draws the bar out along the stream)
            float ahead = 1.1f + 5f * tideShare() * next();
            m.carry += put(r + ahead * m.dr, c + ahead * m.dc, Math.max(1f, 0.6f * w), give - side);
            m.carry += splay(m, side);
            m.carry = Math.min(m.carry, 6f * feed);
        }
        if (m.since < m.next || m.share * s.q < FORK_Q || arms.size() + 2 > MAX_ARMS || mouths >= MAX_MOUTHS * (1f - 0.6f * tideShare())) return;
        float ratio = against(m, r, c);
        float p = Math.max(sm((ratio - RULE) / RULE_BAND), 0.8f * tideShare());
        if (next() >= p) {
            m.next += 0.5f * fork(m.share);
            return;
        }
        float a = 0.5f + 0.17f * next(), angle = (float) Math.toRadians(FORK_DEG + (FORK_TIDE_DEG - FORK_DEG) * tideShare()) * (0.85f + 0.3f * next());
        int big = next() < 0.5f ? -1 : 1;
        for (int k = 0; k < 2; k++) {
            float sh = k == 0 ? a : 1f - a;
            // (the larger arm turns less)
            double g = (k == 0 ? big : -big) * angle * (1f - sh);
            Arm b = new Arm();
            b.share = m.share * sh;
            b.from = id;
            b.born = t;
            b.dr = (float) (m.dr * Math.cos(g) - m.dc * Math.sin(g));
            b.dc = (float) (m.dr * Math.sin(g) + m.dc * Math.cos(g));
            b.add(r, c);
            b.next = fork(b.share);
            arms.add(b);
        }
        mouths++;
        m.mouth = false;
    }

    /**
     * Where an arm has built its bed far out, the river finds a shorter way: it breaks out of it further up, towards
     * the nearest bay, and builds a new arm there. The old one keeps the rest of the water, and silts up where that is
     * too little.
     */
    private void avulse(float t) {
        if (arms.size() + 2 > MAX_ARMS || mouths >= MAX_MOUTHS * (1f - 0.6f * tideShare())) return;
        // a mouth, by its share of the water
        float pick = next(), sum = 0f;
        int id = -1;
        for (int a = 0; a < arms.size() && id < 0; a++) {
            Arm m = arms.get(a);
            if (m.mouth && (sum += m.share) >= pick) id = a;
        }
        // (where the tide keeps the arms open and wide, they stay in their beds)
        if (id < 0 || next() < tideShare()) return;
        // a place on its way up to the head
        float below = 0f;
        float want = (8f + 50f * next());
        int a = id, k = arms.get(a).n - 1;
        while (below < want) {
            if (k == 0) {
                a = arms.get(a).from;
                if (a < 0) return;
                k = arms.get(a).n - 1;
                continue;
            }
            k--;
            below += 0.25f;
        }
        Arm m = arms.get(a);
        // (nor a river whose every new mouth the waves would shut)
        if (next() >= sm((against(m, m.r[k], m.c[k]) - RULE) / RULE_BAND)) return;
        if (k < 8 || k > m.n - 9 || m.share * s.q * BREAK_SHARE < 1.5f * LEAST_Q) return;
        float dr = m.r[k + 4] - m.r[k - 4], dc = m.c[k + 4] - m.c[k - 4], l = (float) Math.hypot(dr, dc);
        if (l < 1e-3f) return;
        dr /= l;
        dc /= l;
        // the nearest open water to either side, forward of its bearing
        float bestU = Float.MAX_VALUE, br = 0f, bc = 0f;
        for (int side = -1; side <= 1; side += 2)
            for (int deg = 40; deg <= 85; deg += 15) {
                double g = Math.toRadians(side * deg);
                float rr = (float) (dr * Math.cos(g) - dc * Math.sin(g)), cc = (float) (dr * Math.sin(g) + dc * Math.cos(g));
                for (float u = 2f; u < bestU && u < 40f; u += 0.5f) {
                    float r = m.r[k] + u * rr, c = m.c[k] + u * cc;
                    if (r < RIM + 6 || c < RIM + 6 || r > n - 7 - RIM || c > n - 7 - RIM) break;
                    if (at(s.z, r, c) > 4f || u > 2f && taken(a, m, r, c)) break;
                    if (at(land, r, c) < 0.5f && at(land, r + 3f * rr, c + 3f * cc) < 0.5f) {
                        bestU = u;
                        br = rr;
                        bc = cc;
                        break;
                    }
                }
            }
        if (below < BREAK_LONG * bestU) return;
        // the bay must be the river's own to fill: not one the waves would shut
        Arm low = new Arm();
        low.share = m.share;
        low.from = a;
        low.born = m.born;
        low.mouth = m.mouth;
        low.given = Math.max(0, m.given - k);
        m.given = Math.min(m.given, k + 1);
        for (int i = k; i < m.n; i++) low.add(m.r[i], m.c[i]);
        low.dr = m.dr;
        low.dc = m.dc;
        low.since = m.since;
        low.next = m.next;
        low.carry = m.carry;
        int lowId = arms.size();
        for (Arm o : arms) if (o.from == a) o.from = lowId;
        arms.add(low);
        for (int i = 1; i < low.n; i++) {
            int x = clamp(low.r[i]) * n + clamp(low.c[i]);
            if (bed[x] == a + 1) bed[x] = (short) (lowId + 1);
        }
        m.n = k + 1;
        m.mouth = false;
        m.carry = 0f;
        Arm b = new Arm();
        b.share = m.share * BREAK_SHARE;
        b.from = a;
        b.born = t;
        b.dr = br;
        b.dc = bc;
        b.add(m.r[k], m.c[k]);
        b.next = fork(b.share);
        arms.add(b);
        mouths++;
        scale(lowId, 1f - BREAK_SHARE);
        for (int i = arms.size() - 1; i >= 0; i--) if (arms.get(i).mouth && arms.get(i).share * s.q < LEAST_Q) silt(i);
    }

    /** Leaves an arm, and those that fork from it, this share of their water. */
    private void scale(int id, float f) {
        arms.get(id).share *= f;
        for (int a = 0; a < arms.size(); a++) if (arms.get(a).from == id && a != id) scale(a, f);
    }

    /** An arm silts up; the others carry what it had. */
    private void silt(int id) {
        Arm m = arms.get(id);
        if (m.from < 0) return;
        m.mouth = false;
        m.dead = true;
        mouths--;
        float share = m.was = m.share;
        m.share = 0f;
        lose(m.from, id, share);
    }

    /** The water an arm no longer takes goes to those that fork where it did, or down the arm above as it was. */
    private void lose(int up, int gone, float share) {
        if (up < 0) return;
        float others = 0f;
        for (int a = 0; a < arms.size(); a++) if (a != gone && arms.get(a).from == up && !arms.get(a).dead) others += arms.get(a).share;
        if (others > 0f) {
            for (int a = 0; a < arms.size(); a++)
                if (a != gone && arms.get(a).from == up && !arms.get(a).dead) scale(a, (others + share) / others);
            return;
        }
        Arm m = arms.get(up);
        if (m.from < 0) return;
        m.dead = true;
        float all = m.was = Math.max(m.share, share);
        m.share = 0f;
        lose(m.from, up, all);
    }

    /**
     * Width (m) of an arm at vertex {@code k} once the delta is grown. The river's part follows the river's own width law. The
     * tide moves {@link Site#tide} times as much water again through the mouth and less and less further up; as the bed
     * stays about as deep and the water about as fast, the arm widens in proportion, a funnel open to the sea.
     */
    public float width(int id, int k) {
        Arm m = arms.get(id);
        float w = HydroNetwork.width(Math.max(LEAST_Q, m.share * s.q));
        if (s.tide <= 0f) return w;
        float d = below[id] + 0.25f * (m.n - 1 - k);
        return w * (1f + s.tide * (float) Math.exp(-d / Math.max(4f, TIDE_UP * length)));
    }

    /**
     * Lets an arm wind: bends of eleven widths' length (Leopold and Wolman 1960), swinging out by half a width to one
     * width, less where another arm lies near; none at its ends, nor on the river's own old course.
     */
    private void wind(int id) {
        Arm m = arms.get(id);
        int from = m.given;
        if (m.n - from < 24) return;
        float w = HydroNetwork.width(Math.max(LEAST_Q, m.share * s.q)) / s.dx;
        float wave = 11f * w, a = next() * 6.2832f, b = next() * 6.2832f, amp = 0.45f + 0.4f * next();
        float[] r = m.r.clone(), c = m.c.clone();
        for (int k = from + 2; k < m.n - 2; k++) {
            float u = 0.25f * (k - from), left = 0.25f * (m.n - 1 - k);
            float dr = r[k + 2] - r[k - 2], dc = c[k + 2] - c[k - 2], l = (float) Math.hypot(dr, dc);
            if (l < 1e-4f) continue;
            float off = amp * w * ((float) Math.sin(6.2832f * u / wave + a) + 0.6f * (float) Math.sin(6.2832f * u / (1.63f * wave) + b));
            off *= sm(u / (0.4f * wave + 1f)) * sm(left / (0.3f * wave + 1f));
            float keep = 0f;
            for (float v = Math.abs(off) + w + 0.5f; v > Math.abs(off); v -= 0.4f)
                if (taken(id, m, r[k] - Math.signum(off) * v * dc / l, c[k] + Math.signum(off) * v * dr / l)) keep = 1f;
            if (keep > 0f) off *= 0.2f;
            m.r[k] = r[k] - off * dc / l;
            m.c[k] = c[k] + off * dr / l;
        }
        // (where it was held back beside another arm it must not jump)
        for (int pass = 0; pass < 3; pass++)
            for (int k = from + 2; k < m.n - 2; k++) {
                m.r[k] = 0.25f * m.r[k - 1] + 0.5f * m.r[k] + 0.25f * m.r[k + 1];
                m.c[k] = 0.25f * m.c[k - 1] + 0.5f * m.c[k] + 0.25f * m.c[k + 1];
            }
    }

    /** Cells of new land the banks made, and mouths kept open through them. */
    public int banked, reopened;

    /**
     * The banks of every arm that runs, from the head down to just before its mouths. A river keeps its banks as long as it runs: every
     * flood sets mud down beside it. In the steps above an arm can leave a tongue of sand narrower than its bed, and the waves can wear
     * its sides off again once its mouth has moved on; the arm would then cross the open sea and run into land again. The mud is as old as the arm there.
     * A bay that the banks shut off stays as a lagoon, a small gap silts up. No bank shuts the mouth of another arm off from the sea.
     */
    private void banks() {
        float[] was = land.clone();
        // the sea before every mouth stays free
        boolean[] free = new boolean[n * n];
        for (Arm m : arms) {
            if (!m.mouth || m.dead) continue;
            float[] o = out(m);
            float room = o[3] + 0.8f;
            for (float u = 0f; u <= o[2] + 1.5f; u += 0.5f) {
                float r = m.r[m.n - 1] + u * o[0], c = m.c[m.n - 1] + u * o[1];
                for (int y = Math.max(0, (int) (r - room)); y <= Math.min(n - 1, (int) (r + room) + 1); y++)
                    for (int z = Math.max(0, (int) (c - room)); z <= Math.min(n - 1, (int) (c + room) + 1); z++)
                        if ((y - r) * (y - r) + (z - c) * (z - c) <= room * room) free[y * n + z] = true;
            }
        }
        for (int id = 0; id < arms.size(); id++) {
            Arm m = arms.get(id);
            if (m.dead || m.share <= 0f || m.n < 3) continue;
            float end = 1f, a = next() * 6.2832f, b = next() * 6.2832f;
            for (Arm o : arms) if (o.from == id && !o.dead) end = Math.min(end, o.born);
            end = Math.max(end, m.born);
            for (int k = 0; k < m.n; k++) {
                float w = width(id, k) / s.dx, left = below[id] + 0.25f * (m.n - 1 - k), on = sm((left - BANK_FREE * w) / (2f * w));
                if (on <= 0f) continue;
                int k0 = Math.max(0, k - 2), k1 = Math.min(m.n - 1, k + 2);
                float r = m.r[k], c = m.c[k], dr = m.r[k1] - m.r[k0], dc = m.c[k1] - m.c[k0];
                float beside = Math.max(BANK_LEAST, BANK_W * w), turn = 0.25f * k * 6.2832f / (6f * w + 8f), age = m.born + (end - m.born) * k / (m.n - 1f);
                int reach = (int) Math.ceil(0.5f * w + 1.4f * beside + 2f);
                int r0 = Math.max(1, Math.round(r) - reach), r1 = Math.min(n - 2, Math.round(r) + reach), c0 = Math.max(1, Math.round(c) - reach), c1 = Math.min(n - 2, Math.round(c) + reach);
                for (int y = r0; y <= r1; y++)
                    for (int z = c0; z <= c1; z++) {
                        float dy = y - r, dz = z - c;
                        // (wider here and narrower there, each side for itself)
                        float wide = beside * (1f + 0.4f * (float) Math.sin(dy * dc - dz * dr >= 0f ? turn + a : 1.3f * turn + b));
                        float f = 1f / (1f + (float) Math.exp(-(on * (0.5f * w + wide) - Math.sqrt(dy * dy + dz * dz)) / (0.5f * EPS)));
                        int x = y * n + z;
                        if (f <= land[x] || free[x]) continue;
                        land[x] = f;
                        if (f > 0.5f && born[x] > 1f) {
                            born[x] = age;
                            open[x] = 0f;
                        }
                    }
            }
        }
        boolean[] before = sea(was), now = sea(land);
        for (Arm m : arms) {
            if (!m.mouth || m.dead) continue;
            // the water nearest to its mouth must still lead out to sea
            int from = -1, r = clamp(m.r[m.n - 1]), c = clamp(m.c[m.n - 1]);
            float best = Float.MAX_VALUE;
            for (int y = Math.max(0, r - 5); y <= Math.min(n - 1, r + 5); y++)
                for (int z = Math.max(0, c - 5); z <= Math.min(n - 1, c + 5); z++) {
                    float d = (y - m.r[m.n - 1]) * (y - m.r[m.n - 1]) + (z - m.c[m.n - 1]) * (z - m.c[m.n - 1]);
                    if (before[y * n + z] && d < best) {
                        best = d;
                        from = y * n + z;
                    }
                }
            if (from < 0 || now[from]) continue;
            clear(from, before, now, was, 1f + 0.5f * HydroNetwork.width(m.share * s.q) / s.dx);
            now = sea(land);
            reopened++;
        }
        slivers(before, now);
        for (int x = 0; x < n * n; x++) {
            if (land[x] <= 0.5f && was[x] <= 0.5f) born[x] = 2f;
            else if (was[x] <= 0.5f) banked++;
        }
    }

    /** The water that is joined to the grid's rim. */
    private boolean[] sea(float[] f) {
        boolean[] out = new boolean[n * n];
        int[] q = new int[n * n];
        int tail = 0;
        for (int k = 0; k < n; k++)
            for (int x : new int[]{k, (n - 1) * n + k, k * n, k * n + n - 1})
                if (f[x] <= 0.5f && !out[x]) {
                    out[x] = true;
                    q[tail++] = x;
                }
        for (int head = 0; head < tail; head++) {
            int x = q[head], r = x / n, c = x - r * n;
            for (int d = 0; d < 4; d++) {
                int rr = r + (d == 0 ? 1 : d == 1 ? -1 : 0), cc = c + (d == 2 ? 1 : d == 3 ? -1 : 0), y = rr * n + cc;
                if (rr < 0 || cc < 0 || rr >= n || cc >= n || out[y] || f[y] > 0.5f) continue;
                out[y] = true;
                q[tail++] = y;
            }
        }
        return out;
    }

    /** The way out of an arm's mouth into the sea, as {@link RiverDelta} lays it: its direction and length (cells), and half the arm's width there. */
    private float[] out(Arm m) {
        float w = HydroNetwork.width(Math.max(LEAST_Q, m.share * s.q)) * (1f + Math.max(0f, s.tide)) / s.dx;
        int e = m.n - 1, b = Math.max(0, e - Math.max(1, Math.round(6f * w)));
        float dr = m.r[e] - m.r[b], dc = m.c[e] - m.c[b], l = (float) Math.hypot(dr, dc) + 1e-6f;
        return new float[]{dr / l, dc / l, RiverDelta.OUT * Math.min(150f / s.dx, 0.7f * w), 0.5f * w};
    }

    /** Whether the whole way out of an arm's mouth lies on land that others have built before it, over the arm's width. */
    private boolean blind(Arm m) {
        float[] o = out(m);
        for (int k = 1; k <= 4; k++)
            for (int side = -1; side <= 1; side++) {
                float u = 0.25f * k * o[2], v = 0.7f * side * o[3];
                if (at(land, m.r[m.n - 1] + u * o[0] + v * o[1], m.c[m.n - 1] + u * o[1] - v * o[0]) <= 0.5f) return false;
            }
        return true;
    }

    /** Takes the banks away again along the shortest way over water that was open before, from a cell to the open sea. */
    private void clear(int from, boolean[] before, boolean[] now, float[] was, float room) {
        int[] q = new int[n * n], back = new int[n * n];
        Arrays.fill(back, -2);
        int tail = 0, end = -1;
        q[tail++] = from;
        back[from] = -1;
        for (int head = 0; head < tail && end < 0; head++) {
            int x = q[head], r = x / n, c = x - r * n;
            if (now[x]) end = x;
            for (int d = 0; d < 4; d++) {
                int rr = r + (d == 0 ? 1 : d == 1 ? -1 : 0), cc = c + (d == 2 ? 1 : d == 3 ? -1 : 0), y = rr * n + cc;
                if (rr < 0 || cc < 0 || rr >= n || cc >= n || back[y] != -2 || !before[y]) continue;
                back[y] = x;
                q[tail++] = y;
            }
        }
        int far = (int) Math.ceil(room);
        for (int x = end; x >= 0; x = back[x]) {
            int r = x / n, c = x - r * n;
            for (int y = Math.max(0, r - far); y <= Math.min(n - 1, r + far); y++)
                for (int z = Math.max(0, c - far); z <= Math.min(n - 1, c + far); z++)
                    if ((y - r) * (y - r) + (z - c) * (z - c) <= room * room) land[y * n + z] = was[y * n + z];
        }
    }

    /** Small gaps that the banks shut off from the sea silt up. */
    private void slivers(boolean[] before, boolean[] now) {
        int[] q = new int[n * n];
        boolean[] seen = new boolean[n * n];
        for (int x0 = 0; x0 < n * n; x0++) {
            if (seen[x0] || !before[x0] || now[x0] || land[x0] > 0.5f) continue;
            int tail = 0;
            float age = 0f;
            q[tail++] = x0;
            seen[x0] = true;
            for (int head = 0; head < tail; head++) {
                int x = q[head];
                for (int d = 0; d < 4; d++) {
                    // (never at the grid's rim: that is the open sea's)
                    int y = x + (d == 0 ? 1 : d == 1 ? -1 : d == 2 ? n : -n);
                    if (land[y] > 0.5f) {
                        if (born[y] <= 1f) age = Math.max(age, born[y]);
                    } else if (!seen[y]) {
                        seen[y] = true;
                        q[tail++] = y;
                    }
                }
            }
            if (tail >= BANK_POOL) continue;
            for (int k = 0; k < tail; k++)
                for (int d = -1; d <= 1; d++)
                    for (int e = -1; e <= 1; e++) {
                        int x = q[k] + d * n + e;
                        if (d != 0 || e != 0) {
                            if (land[x] > 0.5f) land[x] = Math.max(land[x], 0.8f);
                            continue;
                        }
                        land[x] = 0.8f;
                        born[x] = Math.min(age, 0.9f);
                        open[x] = 0f;
                    }
        }
    }

    /** Way (cells) from an arm's end down to the nearest mouth, and from the head down to the farthest. */
    private float[] below;
    private float length;

    private void measure() {
        below = new float[arms.size()];
        // (an arm always stands after the one it left, but for the lower halves of broken ones: a few rounds settle it)
        float[] up = new float[arms.size()];
        for (int round = 0; round < arms.size(); round++) {
            boolean same = true;
            for (int a = 0; a < arms.size(); a++) {
                Arm m = arms.get(a);
                float low = m.mouth ? 0f : Float.MAX_VALUE;
                for (int b = 0; b < arms.size(); b++) {
                    Arm o = arms.get(b);
                    if (o.from == a && !o.dead) low = Math.min(low, below[b] + 0.25f * (o.n - 1));
                }
                float u = (m.from < 0 ? 0f : up[m.from]) + 0.25f * (m.n - 1);
                if (low == Float.MAX_VALUE) low = 0f;
                same &= low == below[a] && u == up[a];
                below[a] = low;
                up[a] = u;
            }
            if (same) break;
        }
        for (int a = 0; a < arms.size(); a++) if (arms.get(a).mouth) length = Math.max(length, up[a]);
    }

    private int clamp(float v) {
        return Math.max(0, Math.min(n - 1, Math.round(v)));
    }

    /** How much of the water's work at the mouth is the tide's, 0 to 1. */
    public float tideShare() {
        return s.tide / (1f + s.tide);
    }

    /** Sets sand down round (r, c); what finds no room is given back. */
    private float put(float r, float c, float sig, float v) {
        if (v <= 0f) return 0f;
        int R = (int) Math.ceil(2f * sig), a0 = Math.max(1, Math.round(r) - R), a1 = Math.min(n - 2, Math.round(r) + R);
        int b0 = Math.max(1, Math.round(c) - R), b1 = Math.min(n - 2, Math.round(c) + R);
        float sum = 0f, k = -0.5f / (sig * sig);
        for (int a = a0; a <= a1; a++)
            for (int b = b0; b <= b1; b++) sum += (float) Math.exp(k * ((a - r) * (a - r) + (b - c) * (b - c))) * (1f - land[a * n + b]);
        if (sum < 0.05f) return v;
        float left = 0f;
        for (int a = a0; a <= a1; a++)
            for (int b = b0; b <= b1; b++) {
                int x = a * n + b;
                float g = v * (float) Math.exp(k * ((a - r) * (a - r) + (b - c) * (b - c))) * (1f - land[x]) / sum;
                float add = Math.min(g * iD[x], 1f - land[x]);
                land[x] += add;
                left += g - add / iD[x];
            }
        return left;
    }

    /** Sand that breaks out beside an arm's last stretch, into the bay there. */
    private float splay(Arm m, float v) {
        int back = Math.min(m.n - 1, 90), k = m.n - 1 - (int) (back * next());
        if (k < 1) return v;
        float dr = m.r[k] - m.r[k - 1], dc = m.c[k] - m.c[k - 1], l = (float) Math.hypot(dr, dc) + 1e-6f;
        float side = next() < 0.5f ? -1f : 1f, r = m.r[k], c = m.c[k];
        for (float u = 0.8f; u <= SPLAY_FAR; u += 0.5f) {
            float rr = r + side * u * dc / l, cc = c - side * u * dr / l;
            if (rr < 2 || cc < 2 || rr > n - 3 || cc > n - 3) break;
            if (at(land, rr, cc) < 0.5f) return put(rr, cc, 1.1f, v);
        }
        return v;
    }

    // ------------------------------------------------------------------ the waves

    /** The new sand carried along the shore by the waves. */
    private final class Shore {
        final float cE;
        final int nn = n * n;
        final float g0, g1, g2;
        final float[] T = new float[nn], Fs = new float[nn], jx = new float[nn], jz = new float[nn], px = new float[nn], pz = new float[nn],
                fx = new float[nn], fz = new float[nn], give = new float[nn], take = new float[nn], q0 = new float[nn], q1 = new float[nn],
                nx0 = new float[nn], nz0 = new float[nn], gam = new float[nn];
        final boolean[] on = new boolean[nn];
        final int[] act = new int[nn];
        int m;

        Shore(float cE) {
            this.cE = cE;
            float a = (float) Math.exp(-0.5 / (SIG * SIG)), b = (float) Math.exp(-2.0 / (SIG * SIG));
            g0 = 1f / (1 + 2 * a + 2 * b);
            g1 = a * g0;
            g2 = b * g0;
        }

        void step(boolean refresh) {
            final float[] F = land;
            final int n = DeltaGrowth.this.n;
            if (refresh) {
                for (int i = 0; i < m; i++) {
                    int x = act[i];
                    on[x] = false;
                    jx[x] = jz[x] = px[x] = pz[x] = fx[x] = fz[x] = gam[x] = q0[x] = q1[x] = 0f;
                }
                for (int r = 5; r < n - 5; r++)
                    for (int c = 5; c < n - 5; c++) {
                        int x = r * n + c;
                        // the land's edge, where there is new sand
                        if (F[x] < 0.02f || F[x] > 0.98f || F[x] - before[x] < 1e-3f) continue;
                        for (int a = x - 3 * n; a <= x + 3 * n; a += n) for (int y = a - 3; y <= a + 3; y++) on[y] = true;
                    }
                m = 0;
                for (int r = 2; r < n - 2; r++) for (int x = r * n + 2; x < r * n + n - 2; x++) if (on[x]) act[m++] = x;
                System.arraycopy(F, 0, T, 0, nn);
                System.arraycopy(F, 0, Fs, 0, nn);
            }
            for (int i = 0; i < m; i++) {
                int x = act[i];
                T[x] = g0 * F[x] + g1 * (F[x - 1] + F[x + 1]) + g2 * (F[x - 2] + F[x + 2]);
            }
            for (int i = 0; i < m; i++) {
                int x = act[i];
                Fs[x] = g0 * T[x] + g1 * (T[x - n] + T[x + n]) + g2 * (T[x - 2 * n] + T[x + 2 * n]);
            }
            for (int i = 0; i < m; i++) {
                int x = act[i];
                float w = F[x] * (1f - F[x]);
                give[x] = take[x] = fx[x] = fz[x] = 0f;
                float gx = 0.5f * (Fs[x + 1] - Fs[x - 1]), gz = 0.5f * (Fs[x + n] - Fs[x - n]);
                float g = (float) Math.sqrt(gx * gx + gz * gz) + 1e-6f;
                gx /= g;
                gz /= g;
                if (refresh) {
                    if (w >= 0.01f) waves(x, -gx, -gz);
                    nx0[x] = -gx;
                    nz0[x] = -gz;
                }
                float turn = nx0[x] * -gz + nz0[x] * gx;
                float q = (q0[x] + q1[x] * Math.max(-0.5f, Math.min(0.5f, turn))) * w / EPS;
                jx[x] = -q * gz;
                jz[x] = q * gx;
                px[x] = w * gx;
                pz[x] = w * gz;
            }
            for (int i = 0; i < m; i++) {
                int x = act[i], y = x + 1;
                if (on[y]) {
                    float v = cE * 0.5f * (jx[x] + jx[y]) - 0.5f * (gam[x] + gam[y]) * (EPS * (F[y] - F[x]) - 0.5f * (px[x] + px[y]));
                    fx[x] = v;
                    if (v > 0f) { give[x] += v; take[y] += v; } else { give[y] -= v; take[x] -= v; }
                }
                y = x + n;
                if (on[y]) {
                    float v = cE * 0.5f * (jz[x] + jz[y]) - 0.5f * (gam[x] + gam[y]) * (EPS * (F[y] - F[x]) - 0.5f * (pz[x] + pz[y]));
                    fz[x] = v;
                    if (v > 0f) { give[x] += v; take[y] += v; } else { give[y] -= v; take[x] -= v; }
                }
            }
            // no cell gives more than its new sand, nor takes more than it holds
            for (int i = 0; i < m; i++) {
                int x = act[i];
                float loose = F[x] - before[x], room = 1f - F[x], a = give[x] * iD[x], b = take[x] * iD[x];
                give[x] = a > loose ? Math.max(0f, loose) / a : 1f;
                take[x] = b > room ? Math.max(0f, room) / b : 1f;
            }
            for (int i = 0; i < m; i++) {
                int x = act[i];
                float v = fx[x];
                if (v != 0f) {
                    int y = x + 1;
                    v *= v > 0f ? Math.min(give[x], take[y]) : Math.min(give[y], take[x]);
                    F[x] -= v * iD[x];
                    F[y] += v * iD[y];
                }
                v = fz[x];
                if (v != 0f) {
                    int y = x + n;
                    v *= v > 0f ? Math.min(give[x], take[y]) : Math.min(give[y], take[x]);
                    F[x] -= v * iD[x];
                    F[y] += v * iD[y];
                }
            }
        }

        /** Transport (and its change with the shore's turn) of a shore cell from the waves that reach it. */
        private void waves(int x, float nx, float nz) {
            int r = x / n, c = x - r * n;
            double th = Math.atan2(nz, nx) / (2 * Math.PI);
            float q = 0f, dq = 0f, all = 0f, got = 0f;
            for (int k = 0; k < ND; k++) {
                float e = energy(k, r, c);
                all += e;
                if (e < 1e-4f) continue;
                float dx = DX[k], dz = DZ[k];
                boolean shadow = false;
                for (int u = 3; u <= SHADOW; u++) {
                    int rr = r + Math.round(dz * u), cc = c + Math.round(dx * u);
                    if (rr < 0 || cc < 0 || rr >= n || cc >= n) break;
                    if (land[rr * n + cc] > 0.5f) {
                        shadow = true;
                        break;
                    }
                }
                if (shadow) continue;
                got += e;
                double t = (double) k / ND - th;
                int i = (int) ((t - Math.floor(t)) * 1024) & 1023;
                q += e * QT[i];
                dq -= e * DQT[i];
            }
            q0[x] = q;
            q1[x] = dq;
            // (a shore no wave reaches keeps the shape the river gave it)
            reached[x] = got / Math.max(1e-6f, all);
            gam[x] = GAM * Math.min(1f, 0.1f + 6f * reached[x]);
        }
    }

    private static final float[] DX = new float[ND], DZ = new float[ND];

    static {
        for (int k = 0; k < ND; k++) {
            DX[k] = (float) Math.cos(2 * Math.PI * k / ND);
            DZ[k] = (float) Math.sin(2 * Math.PI * k / ND);
        }
    }

    /**
     * Signed distance (cells, positive where {@code s > 0}) to the zero line of {@code s} on an n x n grid, at most
     * {@code cap}: the crossing between neighbours by linear interpolation, then two rounds of fast sweeps (Zhao 2005).
     */
    public static float[] distance(float[] s, int n, float cap) {
        float[] d = new float[n * n];
        Arrays.fill(d, cap);
        for (int r = 0; r < n; r++)
            for (int c = 0; c < n; c++) {
                int x = r * n + c;
                boolean pos = s[x] > 0f;
                float v = Math.abs(s[x]), b = Float.MAX_VALUE, e = Float.MAX_VALUE;
                if (c > 0 && s[x - 1] > 0f != pos) b = Math.min(b, v / (v + Math.abs(s[x - 1]) + 1e-9f));
                if (c < n - 1 && s[x + 1] > 0f != pos) b = Math.min(b, v / (v + Math.abs(s[x + 1]) + 1e-9f));
                if (r > 0 && s[x - n] > 0f != pos) e = Math.min(e, v / (v + Math.abs(s[x - n]) + 1e-9f));
                if (r < n - 1 && s[x + n] > 0f != pos) e = Math.min(e, v / (v + Math.abs(s[x + n]) + 1e-9f));
                if (b < 2f && e < 2f) d[x] = b * e / (float) Math.sqrt(b * b + e * e + 1e-12f);
                else if (b < 2f || e < 2f) d[x] = Math.min(b, e);
            }
        boolean[] fixed = new boolean[n * n];
        for (int x = 0; x < n * n; x++) fixed[x] = d[x] < cap;
        for (int sw = 0; sw < 8; sw++) {
            int r0 = (sw & 1) != 0 ? n - 1 : 0, dr = (sw & 1) != 0 ? -1 : 1, c0 = (sw & 2) != 0 ? n - 1 : 0, dc = (sw & 2) != 0 ? -1 : 1;
            for (int r = r0; r >= 0 && r < n; r += dr)
                for (int c = c0; c >= 0 && c < n; c += dc) {
                    int x = r * n + c;
                    if (fixed[x]) continue;
                    float a = Math.min(c > 0 ? d[x - 1] : cap, c < n - 1 ? d[x + 1] : cap);
                    float b = Math.min(r > 0 ? d[x - n] : cap, r < n - 1 ? d[x + n] : cap);
                    float v = Math.abs(a - b) >= 1f ? Math.min(a, b) + 1f : 0.5f * (a + b + (float) Math.sqrt(2f - (a - b) * (a - b)));
                    if (v < d[x]) d[x] = v;
                }
        }
        for (int x = 0; x < n * n; x++) if (!(s[x] > 0f)) d[x] = -d[x];
        return d;
    }
}
