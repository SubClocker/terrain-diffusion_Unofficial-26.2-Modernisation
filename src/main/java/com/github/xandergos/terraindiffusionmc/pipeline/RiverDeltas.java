package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.DeltaGrowth;
import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverDelta;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deltas: the land the larger rivers have built at their mouths since the sea has stood at its level.
 *
 * <p>Every river of {@link #MIN_Q} and more that reaches the open sea builds one. How large it is and what it looks like
 * follow from three things at that mouth:
 * <ul>
 *   <li><b>the river's sand</b>: the load a basin of this size, height and warmth sends down with this much water, in the
 *       form of the equation used by the program HydroTrend ({@code Qs = w B Q^0.31 A^0.5 R max(T, 2)}), {@link #SAND} of
 *       it sand;</li>
 *   <li><b>the waves</b>: what they can carry along the shore there, from the same wind and fetch as the mod's coastline
 *       evolution ({@link CoastEvolution#waveEnergy});</li>
 *   <li><b>the tide</b>: the water it moves through the river's lowest reach against the river's own, from the range of the
 *       tide ({@link BarrierIslands#tideAmplitude}) and the river's slope.</li>
 * </ul>
 * {@link DeltaGrowth} then lets it grow, all three at work together. Chance decides only details.
 *
 * <h2>Ground</h2>
 * The river's land is low: natural levees a metre or two high along the arms, wet basins between them that lie at the
 * water's level and in places under it, ridges of old beaches where waves have the better of the river. The valley floor
 * behind the old coast belongs to it, up to where the ground rises. Before its shore lies a shallow platform.
 *
 * <p>The ground is a pure function of world position: a delta is grown once, on its own grid, and every tile takes its part.
 */
public final class RiverDeltas implements RiverRouter.Deltas {
    /** Smallest river (m^3/s) that builds a delta. */
    public static final float MIN_Q = 40f;
    /** Share of a river's load that is sand and stays at its mouth. */
    static final float SAND = 0.15f;
    /** Years the sea has stood at about its level. */
    static final float YEARS = 6000f;
    /** Mean depth (m) a delta is built over. */
    static final float DEPTH = 10f;
    /** Furthest (m) a delta is planned to reach, and the least that is worth one. */
    static final float MAX_R = 9000f, MIN_R = 700f;
    /** Cells of its grid; metres of the grid per metre of its reach. */
    static final int N = 128;
    static final float SPAN = 2.7f;
    /** Cells round a mouth's cell its delta may touch. */
    static final int AROUND = 2;
    /** A river whose sand the waves carry off this many times over builds nothing. */
    static final float MOST_WAVES = 6f;
    /** Sand (m^3/s as it lies) that waves a metre high carry along the shore at unit transport. */
    static final float WAVE_SAND = 0.0955f;
    private static final float RES = WorldPipelineModelConfig.nativeResolution();
    private static final int CELL = HydroNetwork.CELL;

    /** What the deltas are made from. */
    interface Source {
        /** Mean ground (m) of 240 m cells, rows li0..li1, columns lj0..lj1. */
        float[] lowfreq(int li0, int lj0, int li1, int lj1);

        /** Energy of the waves from each of {@link DeltaGrowth#ND} directions round native position (i, j), over open water. */
        float[] waves(float i, float j);

        /** Half the range of the tide (m) at native position (i, j). */
        float tide(float i, float j);

        /** A river's load (kg/s), given the one its basin sends down (tests set their own). */
        default float load(float kg) {
            return kg;
        }
    }

    private final Source source;
    private final HydroNetwork hydro;
    private final RiverRouter rivers;
    private final long seed;
    private final boolean planet;
    private final FastNoiseLite noise;

    private record Mouth(int ci, int cj, RiverRouter.Reach river, float q, float sand, float radius) {
    }

    private static final Mouth NONE = new Mouth(0, 0, null, 0f, 0f, 0f);
    private final Map<Long, Mouth> mouths = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Mouth> e) {
            return size() > 4096;
        }
    };
    /** Grown deltas by the cell of their mouth (null where none). */
    private final Map<Long, RiverDelta> grown = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, RiverDelta> e) {
            return size() > 256;
        }
    };

    static final java.util.concurrent.atomic.LongAdder NANOS = new java.util.concurrent.atomic.LongAdder(), RUNS = new java.util.concurrent.atomic.LongAdder();

    static boolean on() {
        return com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.riverDeltas();
    }

    RiverDeltas(WorldPipeline p, HydroNetwork hydro, RiverRouter rivers, long seed) {
        this(new Source() {
            @Override
            public float[] lowfreq(int li0, int lj0, int li1, int lj1) {
                return p.getLowfreqElevation(li0, lj0, li1, lj1);
            }

            @Override
            public float[] waves(float i, float j) {
                return openWaves(p, i, j);
            }

            @Override
            public float tide(float i, float j) {
                return BarrierIslands.tideAmplitude(BarrierIslands.noisePos(i, j, p.planet() != null), p.glacialSeed());
            }
        }, hydro, rivers, seed, p.planet() != null);
    }

    RiverDeltas(Source source, HydroNetwork hydro, RiverRouter rivers, long seed, boolean planet) {
        this.source = source;
        this.hydro = hydro;
        this.rivers = rivers;
        this.seed = seed;
        this.planet = planet;
        noise = new FastNoiseLite((int) (seed ^ (seed >>> 32)) ^ 0x0de17a);
        noise.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        noise.SetFrequency(1f);
    }

    /** The waves' energy by direction over the open water within some kilometres of a mouth. */
    private static float[] openWaves(WorldPipeline p, float i, float j) {
        int lc = CoastEvolution.LC, ln = CoastEvolution.LN;
        int wi0 = Math.floorDiv((int) i - CoastEvolution.N / 2, lc) * lc, wj0 = Math.floorDiv((int) j - CoastEvolution.N / 2, lc) * lc;
        float[] e = CoastEvolution.waveEnergy(p, wi0, wj0);
        int li0 = wi0 / lc - 1, lj0 = wj0 / lc - 1;
        float[] low = p.getLowfreqElevation(li0, lj0, li0 + ln, lj0 + ln);
        float[] out = new float[CoastEvolution.ND];
        int wet = 0;
        for (int x = 0; x < ln * ln; x++) {
            if (low[x] >= -1f) continue;
            wet++;
            for (int k = 0; k < out.length; k++) out[k] += e[k * ln * ln + x];
        }
        for (int k = 0; k < out.length; k++) out[k] /= Math.max(1, wet);
        return out;
    }

    private static long key(int ci, int cj) {
        return ((long) ci << 32) ^ (cj & 0xffffffffL);
    }

    // ------------------------------------------------------------------ mouths

    /** The river of a cell that reaches the sea there and may build a delta, or {@link #NONE}. */
    private Mouth mouth(int ci, int cj) {
        long key = key(ci, cj);
        synchronized (mouths) {
            Mouth m = mouths.get(key);
            if (m != null) return m;
        }
        Mouth m = find(ci, cj);
        synchronized (mouths) {
            mouths.put(key, m);
        }
        return m;
    }

    private Mouth find(int ci, int cj) {
        HydroNetwork.Cell c = hydro.cell(ci, cj);
        if (c.discharge() < MIN_Q) return NONE;
        if (!c.is(HydroNetwork.SEA)) {
            if (!c.isRiver() || c.receiverI() == Integer.MIN_VALUE || !hydro.cell(c.receiverI(), c.receiverJ()).is(HydroNetwork.SEA)) return NONE;
        }
        RiverRouter.Reach best = null;
        float q = 0f;
        for (RiverRouter.Reach r : rivers.before(ci, cj).reaches) {
            if (!r.mouth || r.discharge == null || r.n < 4) continue;
            float d = r.discharge[r.n - 1];
            // (not what leads a river on from its mouth into the sea)
            if (d >= MIN_Q && (d > q + 1e-3f || d > q - 1e-3f && best != null && r.along[r.n - 1] > best.along[best.n - 1])) {
                best = r;
                q = d;
            }
        }
        if (best == null) return NONE;
        float[] b = hydro.basin(ci, cj);
        float sand = source.load(load(q, b[0], b[1], b[2])) * SAND / 2650f;
        float area = sand * YEARS * 3.156e7f / DEPTH;
        float r = Math.min(MAX_R, 1.15f * (float) Math.sqrt(2f * area / Math.PI));
        return r < MIN_R ? NONE : new Mouth(ci, cj, best, q, sand, r);
    }

    /**
     * A river's load (kg/s) from its water (m^3/s), and its basin's area (km²), highest ground (m) and mean temperature (degC).
     * The form of the equation as in the program HydroTrend; the constant is of the usual order of size.
     */
    static float load(float q, float area, float top, float warm) {
        return 0.02f * (float) (Math.pow(q * 3.156e7 / 1e9, 0.31) * Math.sqrt(area)) * (top / 1000f) * Math.max(2f, warm);
    }

    /** Whether mouth a comes before mouth b: the larger river, else the first by row and column. */
    private static boolean before(Mouth a, Mouth b) {
        if (a.q != b.q) return a.q > b.q;
        return a.ci != b.ci ? a.ci < b.ci : a.cj < b.cj;
    }

    /** The delta of a cell's river, or null. */
    RiverDelta delta(int ci, int cj) {
        long key = key(ci, cj);
        synchronized (grown) {
            if (grown.containsKey(key)) return grown.get(key);
        }
        long t = System.nanoTime();
        RiverDelta d = grow(ci, cj);
        if (d != null) {
            NANOS.add(System.nanoTime() - t);
            RUNS.increment();
        }
        synchronized (grown) {
            grown.put(key, d);
        }
        return d;
    }

    private RiverDelta grow(int ci, int cj) {
        Mouth m = mouth(ci, cj);
        if (m == NONE) return null;
        float mi = m.river.i[m.river.n - 1], mj = m.river.j[m.river.n - 1], radius = m.radius;
        // room between it and the deltas beside it: a mouth within a larger river's delta has none of its own
        for (int a = -3; a <= 3; a++)
            for (int b = -3; b <= 3; b++) {
                if (a == 0 && b == 0) continue;
                Mouth o = mouth(ci + a, cj + b);
                if (o == NONE) continue;
                float d = (float) Math.hypot(o.river.i[o.river.n - 1] - mi, o.river.j[o.river.n - 1] - mj) * RES;   // other cell
                if (before(o, m) && d < 0.8f * o.radius) return null;
                if (!before(m, o) || d >= 0.8f * m.radius) radius = Math.min(radius, 0.9f * d * m.radius / (m.radius + o.radius));
            }
        if (radius < MIN_R) return null;

        // the way out to sea: towards the middle of the water round the mouth
        int lc = 8, lr = Math.max(4, (int) Math.ceil(radius / RES / lc));
        int li = Math.floorDiv((int) mi, lc), lj = Math.floorDiv((int) mj, lc), ln = 2 * lr + 1;
        float[] low = source.lowfreq(li - lr, lj - lr, li + lr + 1, lj + lr + 1);
        double di = 0, dj = 0;
        int wet = 0, all = 0;
        for (int r = 0; r < ln; r++)
            for (int c = 0; c < ln; c++) {
                int y = r - lr, x = c - lr;
                if (y * y + x * x > lr * lr) continue;
                all++;
                if (low[r * ln + c] >= 0f) continue;
                wet++;
                double l = Math.hypot(y, x) + 0.5;
                di += y / l;
                dj += x / l;
            }
        double l = Math.hypot(di, dj);
        // (a river that ends in a narrow inlet has no room to build)
        if (wet < 0.12f * all || l < 1e-3) return null;
        di /= l;
        dj /= l;

        DeltaGrowth.Site s = new DeltaGrowth.Site();
        s.n = N;
        s.dx = Math.max(45f, SPAN * radius / N);
        float px = s.dx / RES;
        int oi = Math.round(mi + (float) di * 0.35f * radius / RES - 0.5f * N * px), oj = Math.round(mj + (float) dj * 0.35f * radius / RES - 0.5f * N * px);
        s.z = ground(oi, oj, px);
        // the river's course from the delta's head down: on the last flat stretch, at most a third of the delta's reach up
        RiverRouter.Reach r = m.river;
        int head = r.n - 1;
        float back = Math.min(0.4f * radius, 4000f);
        while (head > 0 && r.along[r.n - 1] - r.along[head - 1] <= back && r.level[head - 1] <= 6f && r.detail[head - 1] > 0.5f) head--;
        head = Math.min(head, r.n - 3);
        s.courseR = new float[r.n - head];
        s.courseC = new float[r.n - head];
        for (int k = head; k < r.n; k++) {
            s.courseR[k - head] = (r.i[k] - oi) / px - 0.5f;
            s.courseC[k - head] = (r.j[k] - oj) / px - 0.5f;
        }
        s.dirR = (float) di;
        s.dirC = (float) dj;
        s.q = m.q;
        s.sand = m.sand;
        s.waveSand = WAVE_SAND;
        s.years = YEARS;
        s.most = 1.19f * radius * radius / (s.dx * s.dx);
        s.lattice = 2;
        float[] e = source.waves(mi, mj);
        s.energy = new float[DeltaGrowth.ND * 4];
        for (int k = 0; k < DeltaGrowth.ND; k++) for (int x = 0; x < 4; x++) s.energy[4 * k + x] = e[k];
        // water of the tide through the lowest reach, against the river's: its width and depth over the way the tide gets up it
        float slope = Math.max(3e-5f, Math.min(4e-3f, r.level[0] / Math.max(1000f, r.along[r.n - 1])));
        float range = 2f * source.tide(mi, mj);
        s.tide = Math.min(6f, 1.41e-4f * range * 5f * (float) Math.sqrt(m.q) * 0.35f * (float) Math.pow(m.q, 0.4) / (4f * slope) / m.q);
        // where the waves carry off many times what the river brings, its mouth stays where it was
        float sum = 0f;
        for (float v : e) sum += v;
        if (WAVE_SAND * sum * 1.2f * DeltaGrowth.QT_MAX > MOST_WAVES * m.sand) return null;
        s.seed = mix(ci, planet ? Math.floorMod(cj, WorldPlanet.PERIOD_CELLS) : cj, seed);
        return new RiverDelta(ci, cj, oi, oj, r, head, radius, s);
    }

    private static long mix(int a, int b, long seed) {
        long h = seed * 0x9E3779B97F4A7C15L + a;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L + b;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    /** The mean ground (m) on a grid of N cells of {@code px} native pixels from (oi, oj). */
    private float[] ground(int oi, int oj, float px) {
        int lc = 8;
        int a = Math.floorDiv(oi, lc) - 1, b = Math.floorDiv(oj, lc) - 1;
        int w = (int) Math.ceil(N * px / lc) + 4;
        float[] low = source.lowfreq(a, b, a + w, b + w), z = new float[N * N];
        for (int r = 0; r < N; r++) {
            float y = (oi - a * lc + (r + 0.5f) * px) / lc - 0.5f;
            int y0 = (int) y;
            float u = y - y0;
            for (int c = 0; c < N; c++) {
                float x = (oj - b * lc + (c + 0.5f) * px) / lc - 0.5f;
                int x0 = (int) x, p = y0 * w + x0;
                float v = x - x0;
                z[r * N + c] = (low[p] * (1 - v) + low[p + 1] * v) * (1 - u) + (low[p + w] * (1 - v) + low[p + w + 1] * v) * u;
            }
        }
        return z;
    }

    /** The deltas that change ground or water in native rows i0..i1, columns j0..j1. */
    List<RiverDelta> near(float i0, float j0, float i1, float j1) {
        List<RiverDelta> out = null;
        int a0 = Math.floorDiv((int) Math.floor(i0), CELL) - AROUND, a1 = Math.floorDiv((int) Math.ceil(i1) - 1, CELL) + AROUND;
        int b0 = Math.floorDiv((int) Math.floor(j0), CELL) - AROUND, b1 = Math.floorDiv((int) Math.ceil(j1) - 1, CELL) + AROUND;
        for (int a = a0; a <= a1; a++)
            for (int b = b0; b <= b1; b++) {
                Mouth m = mouth(a, b);
                if (m == NONE) continue;
                float mi = m.river.i[m.river.n - 1], mj = m.river.j[m.river.n - 1], far = 1.75f * m.radius / RES;
                if (mi + far < i0 || mi - far > i1 || mj + far < j0 || mj - far > j1) continue;
                RiverDelta d = delta(a, b);
                if (d == null || !d.touches(i0, j0, i1, j1)) continue;
                if (out == null) out = new ArrayList<>(2);
                out.add(d);
            }
        return out == null ? List.of() : out;
    }

    @Override
    public RiverRouter.CellRivers finish(RiverRouter.CellRivers b) {
        if (!on()) return b;
        for (RiverDelta d : near(b.ci * CELL, b.cj * CELL, (b.ci + 1) * CELL, (b.cj + 1) * CELL)) b = d.join(b);
        return b;
    }

    // ------------------------------------------------------------------ ground

    /** How far (m) beside an arm its levees and its flood plain are worked out. */
    private static final float BESIDE = 1500f;

    /** Lays the deltas into the ground of native rows i1..i2, columns j1..j2. */
    float[] apply(int i1, int j1, int i2, int j2, float[] flat) {
        if (!on()) return flat;
        int W = j2 - j1, H = i2 - i1;
        for (RiverDelta d : near(i1, j1, i2, j2)) {
            Beside b = beside(d, H, W, i1, j1, 1f);
            float[] out = new float[5];
            for (int y = 0; y < H; y++)
                for (int x = 0; x < W; x++) {
                    int p = y * W + x;
                    flat[p] = height(d, i1 + y + 0.5f, j1 + x + 0.5f, flat[p], b.far[p], b.level[p], b.half[p], out);
                }
        }
        return flat;
    }

    /** For each pixel the way (m) from the edge of the nearest arm, the water's level there and the arm's half width (m). */
    private record Beside(float[] far, float[] level, float[] half) {
    }

    private static Beside beside(RiverDelta d, int H, int W, float i0, float j0, float step) {
        float[] far = new float[H * W], level = new float[H * W], half = new float[H * W];
        java.util.Arrays.fill(far, BESIDE);
        float[] l = d.lines;
        for (int s = 0; s < d.nLines; s++) {
            int o = 8 * s;
            float ai = (l[o] - i0) / step - 0.5f, aj = (l[o + 1] - j0) / step - 0.5f, bi = (l[o + 2] - i0) / step - 0.5f, bj = (l[o + 3] - j0) / step - 0.5f;
            float reach = (BESIDE + Math.max(l[o + 4], l[o + 5])) / RES / step;
            int y0 = Math.max(0, (int) Math.ceil(Math.min(ai, bi) - reach)), y1 = Math.min(H - 1, (int) Math.floor(Math.max(ai, bi) + reach));
            int x0 = Math.max(0, (int) Math.ceil(Math.min(aj, bj) - reach)), x1 = Math.min(W - 1, (int) Math.floor(Math.max(aj, bj) + reach));
            float di = bi - ai, dj = bj - aj, l2 = di * di + dj * dj;
            for (int y = y0; y <= y1; y++)
                for (int x = x0; x <= x1; x++) {
                    float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((y - ai) * di + (x - aj) * dj) / l2)) : 0f;
                    float qi = ai + t * di - y, qj = aj + t * dj - x, hw = l[o + 4] + t * (l[o + 5] - l[o + 4]);
                    float v = (float) Math.sqrt(qi * qi + qj * qj) * step * RES - hw;
                    int p = y * W + x;
                    if (v >= far[p]) continue;
                    far[p] = v;
                    level[p] = l[o + 6] + t * (l[o + 7] - l[o + 6]);
                    half[p] = hw;
                }
        }
        return new Beside(far, level, half);
    }

    private static float sm(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    /**
     * The ground (m) at native position (i, j), {@code z} before the delta; {@code far} metres from the edge of an arm of
     * half width {@code half} whose water stands at {@code level}. In {@code out}: how much of the ground is the river's (0 to
     * 1), its age (0 youngest to 1), its salt (0 fresh to 1 sea), beach sand (0 to 1), and the way to the shore (m).
     */
    float height(RiverDelta d, float i, float j, float z, float far, float level, float half, float[] out) {
        out[0] = out[1] = out[2] = out[3] = 0f;
        float away = d.at(d.away, i, j), dx = d.px * RES;
        // the delta's own country: its new land, the old plain beside its arms, the sea before it
        float old = 1f - sm((away - 0.12f * d.radius) / (0.25f * d.radius + 200f));
        old = Math.max(old, 1f - sm((far - 500f) / 800f));
        // (fading out before the grid's rim)
        float rr = (i - d.oi) / d.px, cc = (j - d.oj) / d.px, rim = Math.min(Math.min(rr, cc), Math.min(d.n - rr, d.n - cc));
        old *= sm((rim - 1f) / 5f);
        if (old <= 0f) return z;
        // (metres from the grid's corner: the noise never sees the world's own coordinates)
        float mi = (i - d.oi) * RES + 911f * (d.ci & 63), mj = (j - d.oj) * RES + 517f * (d.cj & 63);
        float rough = noise.GetNoise(mi / 230f, mj / 230f), fine = noise.GetNoise(mi / 75f + 31f, mj / 75f - 17f), wide = noise.GetNoise(mi / 620f - 53f, mj / 620f + 7f);
        float shore = d.at(d.shore, i, j) + 0.35f * dx * rough + 0.15f * dx * fine;
        out[4] = shore;
        DeltaGrowth g = d.growth;
        if (shore <= 0f) {
            // before the shore: a shallow platform, then the delta's front falling away to the floor there was
            float off = -shore, reach = 350f + 40f * (float) Math.sqrt(d.q);
            float bed = -0.5f - 3f * Math.min(1f, off / reach) - Math.max(0f, off - reach) * 0.02f + 0.35f * rough;
            // (never land)
            bed = Math.min(-0.3f, bed);
            if (z >= 0f) {
                // old land the tide has opened: a shallow funnel
                return z + (bed - z) * old;
            }
            float near = 1f - sm((away - 0.2f * d.radius) / (0.5f * d.radius));
            return bed > z ? z + (bed - z) * near : z;
        }
        int r = Math.max(0, Math.min(d.n - 1, (int) rr)), c = Math.max(0, Math.min(d.n - 1, (int) cc)), x = r * d.n + c;
        boolean fresh = away <= 0f || g.born[x] > 0f && g.born[x] <= 1f;
        float born = fresh ? age(d, rr - 0.5f, cc - 0.5f) : 0f;
        float waves = sm((g.waveShare - 0.2f) / 0.35f) * (fresh ? g.open[x] : 0f);
        // natural levees, higher where the river is older and larger; basins between them at the water's level
        float side = 35f + 1.3f * half, levee = (0.75f + 0.9f * (1f - born)) * Math.min(1f, 0.5f + half / 80f);
        // (wettest in the middle between the arms, where the floods leave the least mud)
        float basin = 0.62f + 0.3f * (1f - born) - 0.5f * sm(far / 600f) + 0.38f * wide + 0.28f * rough + 0.12f * fine;
        float h = basin + (levee + 0.3f * rough) * (float) Math.exp(-Math.max(0f, far) / side);
        if (waves > 0f) {
            // beaches one behind the other, each a ridge the storms built, with a wet hollow behind it
            float count = d.radius / 190f, phase = born * count + 0.25f * wide;
            float ridge = 0.5f + 0.5f * (float) Math.cos(6.2832f * phase);
            float beach = 0.12f + 1.7f * ridge * ridge + 0.2f * rough;
            h += (beach - h) * waves * sm(far / (1.5f * side));
        }
        // down to the water's edge
        float edge = sm(shore / (0.35f * dx + 25f));
        h = h * edge + (0.15f + 0.6f * waves) * (1f - edge);
        // a pool is a pool, not a film of water
        if (h < 0f) h = Math.min(-0.35f, 2f * h);
        // (the old plain beside a river that runs above the sea is flooded as it lies, not raised to the river)
        float water = fresh ? Math.max(0f, level) : Math.max(0f, Math.min(level, z + 0.5f));
        h += water;
        float own = fresh ? 1f : old * (1f - sm((z - water - 1.5f) / 3.5f));
        if (!fresh && z < water - 1f && z > -2f) own = Math.max(own, old);
        out[0] = own;
        out[1] = fresh ? 1f - born : 1f;
        // salt: from the shore inland, further where the tide is strong and away from the arms' fresh water
        float salty = 250f + 2600f * g.tideShare();
        out[2] = (float) Math.exp(-shore / salty) * (0.45f + 0.55f * sm(far / (4f * half + 150f)));
        out[3] = waves * (1f - sm((shore - 70f) / 90f));
        return z + (h - z) * own;
    }

    /** When the ground at row, column of the grid became land, 0 (old) to 1 (now), between the cells that are the river's. */
    private static float age(RiverDelta d, float r, float c) {
        int a = Math.max(0, Math.min(d.n - 2, (int) Math.floor(r))), b = Math.max(0, Math.min(d.n - 2, (int) Math.floor(c)));
        float u = r - a, v = c - b, sum = 0f, ws = 0f;
        for (int k = 0; k < 4; k++) {
            float t = d.growth.born[(a + (k >> 1)) * d.n + b + (k & 1)], w = ((k >> 1) == 0 ? 1 - u : u) * ((k & 1) == 0 ? 1 - v : v) + 1e-4f;
            if (t > 1f) t = 1f;
            sum += w * t;
            ws += w;
        }
        return sum / ws;
    }

    /**
     * What the biomes ask of a delta, for H x W pixels of {@code step} native pixels from (i0, j0): how much of the ground is the
     * river's, its age, its salt and its beaches ({@link #height}); null where no delta lies.
     */
    float[][] biomes(int H, int W, float i0, float j0, float step, float[] elev) {
        if (!on()) return null;
        List<RiverDelta> all = near(i0, j0, i0 + H * step, j0 + W * step);
        if (all.isEmpty()) return null;
        float[][] o = new float[4][H * W];
        float[] out = new float[5];
        for (RiverDelta d : all) {
            Beside b = beside(d, H, W, i0, j0, step);
            for (int y = 0; y < H; y++)
                for (int x = 0; x < W; x++) {
                    int p = y * W + x;
                    height(d, i0 + (y + 0.5f) * step, j0 + (x + 0.5f) * step, elev == null ? 0f : elev[p], b.far[p], b.level[p], b.half[p], out);
                    if (out[0] <= o[0][p]) continue;
                    for (int k = 0; k < 4; k++) o[k][p] = out[k];
                }
        }
        return o;
    }
}
