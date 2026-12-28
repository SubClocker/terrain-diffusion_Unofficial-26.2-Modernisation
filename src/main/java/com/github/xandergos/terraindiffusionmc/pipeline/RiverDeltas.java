package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.DeltaGrowth;
import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.KeptDeltas;
import com.github.xandergos.terraindiffusionmc.hydro.RiverDelta;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor;
import com.github.xandergos.terraindiffusionmc.world.KeptMouths;
import com.github.xandergos.terraindiffusionmc.world.WorldDeltas;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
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
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("terrain-diffusion-mc");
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
        float[] waves(double i, double j);

        /** Half the range of the tide (m) at native position (i, j). */
        float tide(double i, double j);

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

    /** @param old it keeps the form it had in a world made before the deltas ({@link KeptMouths}) */
    private record Mouth(int ci, int cj, RiverRouter.Reach river, float q, float sand, float radius, boolean old) {
    }

    private static final Mouth NONE = new Mouth(0, 0, null, 0f, 0f, 0f, false);
    private final Map<Long, Mouth> mouths = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Mouth> e) {
            return size() > 4096;
        }
    };
    private final Map<Long, Float> guesses = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Float> e) {
            return size() > 16384;
        }
    };
    /** Grown deltas by the cell of their mouth (null where none). */
    private final Map<Long, RiverDelta> grown = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, RiverDelta> e) {
            return size() > 128;
        }
    };

    static final java.util.concurrent.atomic.LongAdder NANOS = new java.util.concurrent.atomic.LongAdder(), RUNS = new java.util.concurrent.atomic.LongAdder();

    /** Whether this world has deltas: asked once, when it is opened, as its rivers are laid with them or without. */
    private final boolean active = on();

    /** Whether a world opened now gets them. */
    static boolean on() {
        return com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.riverDeltas() && com.github.xandergos.terraindiffusionmc.world.WorldRivers.enabled()
                // (the rivers of older worlds bring their own)
                && com.github.xandergos.terraindiffusionmc.world.WorldTerrain.riverHierarchy();
    }

    RiverDeltas(WorldPipeline p, HydroNetwork hydro, RiverRouter rivers, long seed) {
        this(new Source() {
            @Override
            public float[] lowfreq(int li0, int lj0, int li1, int lj1) {
                return p.getLowfreqElevation(li0, lj0, li1, lj1);
            }

            @Override
            public float[] waves(double i, double j) {
                return openWaves(p, i, j);
            }

            @Override
            public float tide(double i, double j) {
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
    private static float[] openWaves(WorldPipeline p, double i, double j) {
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
        Mouth m = guess(ci, cj) <= 0f ? NONE : found(ci, cj, old(ci, cj));
        synchronized (mouths) {
            mouths.put(key, m);
        }
        return m;
    }

    /** What the drainage network alone says of a cell's mouth: the most its delta can reach (m), 0 where there is none. */
    private float guess(int ci, int cj) {
        long key = key(ci, cj);
        synchronized (guesses) {
            Float g = guesses.get(key);
            if (g != null) return g;
        }
        float g = 0f;
        HydroNetwork.Cell c = hydro.cell(ci, cj);
        if (c.discharge() >= MIN_Q && (c.is(HydroNetwork.SEA)
                || c.isRiver() && c.receiverI() != Integer.MIN_VALUE && hydro.cell(c.receiverI(), c.receiverJ()).is(HydroNetwork.SEA))) {
            g = radius(sand(c.discharge(), hydro.basin(ci, cj)));
        }
        synchronized (guesses) {
            guesses.put(key, g);
        }
        return g;
    }

    private float sand(float q, float[] basin) {
        return source.load(load(q, basin[0], basin[1], basin[2])) * SAND / 2650f;
    }

    private static float radius(float sand) {
        float area = sand * YEARS * 3.156e7f / DEPTH;
        float r = Math.min(MAX_R, 1.15f * (float) Math.sqrt(2f * area / Math.PI));
        return r < MIN_R ? 0f : r;
    }

    /** Furthest (native pixels) from its mouth a delta of reach {@code r} (m) changes anything. */
    private static float far(float r) {
        return (0.35f * r + 0.5f * Math.max(45f * N, SPAN * r)) / RES + 2f;
    }

    /** Native pixels a mouth may lie outside its cell. */
    private static final float OUTSIDE = 40f;

    /** Whether the delta of cell (ci, cj) could change anything in native rows i0..i1, columns j0..j1, as far as the network tells. */
    private boolean reaches(int ci, int cj, int i0, int j0, int i1, int j1, float more) {
        float g = guess(ci, cj);
        if (g <= 0f) return false;
        float f = far(g) + OUTSIDE + more;
        return i1 - ci * CELL > -f && i0 - (ci + 1) * CELL < f && j1 - cj * CELL > -f && j0 - (cj + 1) * CELL < f;
    }

    /** Worlds made before the deltas: whether the river mouth of a cell keeps the form it had. */
    @Override
    public boolean old(int ci, int cj) {
        return form(ci, cj) == 0;
    }

    /** Which form the delta at the river mouth of a cell has ({@link WorldDeltas#version}); 0: the mouth keeps the one it had before there were any. */
    private int form(int ci, int cj) {
        if (WorldDeltas.all()) return WorldDeltas.version();
        if (guess(ci, cj) <= 0f) return 0;
        return KeptMouths.form(seed, ci, planet ? Math.floorMod(cj, WorldPlanet.PERIOD_CELLS) : cj, () -> reach(ci, cj));
    }

    /** The blocks {x0, z0, x1, z1} within which the rivers that end in a cell's sea may have a delta, the older one or this one; null: none has. */
    private int[] reach(int ci, int cj) {
        float most = guess(ci, cj), i0 = Float.MAX_VALUE, j0 = i0, i1 = -i0, j1 = -i0;
        float[] basin = hydro.basin(ci, cj);
        for (RiverRouter.Reach r : scout(ci, cj).reaches) {
            if (!r.mouth || r.discharge == null || r.discharge[r.n - 1] < MIN_Q) continue;
            float q = r.discharge[r.n - 1], i = r.i[r.n - 1] - (ci * CELL - RiverRouter.origin(ci)), j = r.j[r.n - 1] - (cj * CELL - RiverRouter.origin(cj));
            float far = Math.max(far(Math.min(most, radius(sand(q, basin)))), RiverRouter.oldReach(q) / RES) + ROOM;
            i0 = Math.min(i0, i - far);
            j0 = Math.min(j0, j - far);
            i1 = Math.max(i1, i + far);
            j1 = Math.max(j1, j + far);
        }
        if (i1 < i0) return null;
        int s = WorldScaleManager.getCurrentScale();
        return new int[]{(cj * CELL + (int) Math.floor(j0)) * s, (ci * CELL + (int) Math.floor(i0)) * s, (cj * CELL + (int) Math.ceil(j1)) * s, (ci * CELL + (int) Math.ceil(i1)) * s};
    }

    /** Native pixels beyond a delta's furthest arm in which banks, brooks and biomes still feel it. */
    private static final float ROOM = 24f;

    private RiverRouter.CellRivers scouted;

    /** A cell's larger rivers without any delta (asked for twice in a row where the mouth keeps its form). */
    private RiverRouter.CellRivers scout(int ci, int cj) {
        RiverRouter.CellRivers r = scouted;
        if (r == null || r.ci != ci || r.cj != cj) scouted = r = rivers.bare(ci, cj);
        return r;
    }

    /** {@link #find}, or what is kept of it with the world: to find a mouth all rivers of its cell have to be laid, some seconds. */
    private Mouth found(int ci, int cj, boolean old) {
        byte[] key = madeFrom(ci, cj);
        KeptDeltas.Mouth k = KeptDeltas.read(seed, ci, cj, key);
        if (k != null && k.old == old) return k.river == null ? NONE : new Mouth(ci, cj, k.river, k.q, k.sand, k.radius, old);
        Mouth m = find(ci, cj, old);
        if (key != null) KeptDeltas.write(seed, ci, cj, key, note(m, old));
        return m;
    }

    private static KeptDeltas.Mouth note(Mouth m, boolean old) {
        KeptDeltas.Mouth k = new KeptDeltas.Mouth();
        k.old = old;
        if (m == NONE) return k;
        k.river = m.river;
        k.q = m.q;
        k.sand = m.sand;
        k.radius = m.radius;
        return k;
    }

    /**
     * The check number of what a cell's mouth and its delta are made from: the build of the mod, the settings, and the drainage network about
     * the cell, as it came from the terrain model. Null when they are not kept: no world is open, or it is another one's land.
     */
    private byte[] madeFrom(int ci, int cj) {
        if (!KeptDeltas.on(seed)) return null;
        String build = com.github.xandergos.terraindiffusionmc.explorer.ExplorerTileStore.build();
        if (build == null) return null;
        // (three cells round about: so far off another mouth's delta takes room from this one's)
        float[] v = new float[8 * 49 + 3];
        int n = 0;
        for (int a = -3; a <= 3; a++)
            for (int b = -3; b <= 3; b++) {
                HydroNetwork.Cell c = hydro.cell(ci + a, cj + b);
                for (float x : new float[]{c.discharge(), c.level(), c.p5(), c.elev(), c.temperature(), c.precipitation(), c.dir(), c.flags()}) v[n++] = x;
            }
        System.arraycopy(hydro.basin(ci, cj), 0, v, n, 3);
        return KeptDeltas.key(build + "\n" + world(seed) + " " + ci + " " + cj, v);
    }

    /** What the ground of a world hangs on besides the mod itself: its settings, seed and scale. */
    static String world(long seed) {
        return com.github.xandergos.terraindiffusionmc.explorer.ExplorerTileStore.settings() + "\n" + LocalTerrainProvider.settings() + "\n" + seed + " " + WorldScaleManager.getCurrentScale();
    }

    private Mouth find(int ci, int cj, boolean old) {
        float most = guess(ci, cj);
        if (most <= 0f) return NONE;
        RiverRouter.Reach best = null;
        float q = 0f;
        for (RiverRouter.Reach r : (old ? scout(ci, cj) : rivers.before(ci, cj)).reaches) {
            // (a river may meet the sea just inside its cell: a stretch of two points is one too)
            if (!r.mouth || r.discharge == null || r.n < 2 || r.kind == RiverRouter.OUTLET) continue;
            float d = r.discharge[r.n - 1];
            // (not what leads a river on from its mouth into the sea)
            if (d >= MIN_Q && (d > q + 1e-3f || d > q - 1e-3f && best != null && r.along[r.n - 1] > best.along[best.n - 1])) {
                best = r;
                q = d;
            }
        }
        if (best == null) return NONE;
        float i = best.i[best.n - 1] - (ci * CELL - RiverRouter.origin(ci)), j = best.j[best.n - 1] - (cj * CELL - RiverRouter.origin(cj));
        if (i < -OUTSIDE || j < -OUTSIDE || i > CELL + OUTSIDE || j > CELL + OUTSIDE) return NONE;
        float sand = sand(q, hydro.basin(ci, cj)), r = Math.min(most, radius(sand));
        return r <= 0f ? NONE : new Mouth(ci, cj, best, q, sand, r, old);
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
        InfiniteTensor.beforePiece.run();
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
        if (m == NONE || m.old) return null;
        byte[] key = madeFrom(ci, cj);
        KeptDeltas.Mouth k = KeptDeltas.read(seed, ci, cj, key);
        if (k != null && k.asked && k.river != null && !k.old) {
            if (k.growth == null) return null;
            try {
                return new RiverDelta(ci, cj, k.li, k.lj, m.river, k.head, k.reach, k.growth, form(ci, cj) >= WorldDeltas.BENDS);
            } catch (RuntimeException e) {   // (nobody has to be able to write such a file, but it must not cost the land)
                LOGGER.warn("Terrain Diffusion: the kept delta of the river mouth {}, {} does not fit and is grown anew", ci, cj, e);
            }
        }
        Plan p = plan(ci, cj, m);
        DeltaGrowth g = p == null ? null : DeltaGrowth.grow(p.site);
        if (key != null) {
            k = note(m, false);
            k.asked = true;
            if (g != null) {
                k.growth = g;
                k.li = p.li;
                k.lj = p.lj;
                k.head = p.head;
                k.reach = p.radius;
            }
            KeptDeltas.write(seed, ci, cj, key, k);
        }
        return g == null ? null : new RiverDelta(ci, cj, p.li, p.lj, m.river, p.head, p.radius, g, form(ci, cj) >= WorldDeltas.BENDS);
    }

    /** Where a delta is to grow (its grid's corner, counted as the river's places are, the river's vertex at its head, its reach in metres) and from what. */
    private record Plan(int li, int lj, int head, float radius, DeltaGrowth.Site site) {
    }

    /** The delta to grow at a mouth, or null where there is none. */
    private Plan plan(int ci, int cj, Mouth m) {
        // positions here are counted as the river's, from (fi, fj)
        int fi = RiverRouter.origin(ci), fj = RiverRouter.origin(cj), i0 = ci * CELL - fi, j0 = cj * CELL - fj;
        float mi = m.river.i[m.river.n - 1], mj = m.river.j[m.river.n - 1], radius = m.radius;
        // room between it and the deltas beside it: a mouth within a larger river's delta has none of its own
        for (int a = -3; a <= 3; a++)
            for (int b = -3; b <= 3; b++) {
                if (a == 0 && b == 0) continue;
                // (too far off for its size, whatever its rivers look like)
                float g = guess(ci + a, cj + b);
                if (g <= 0f) continue;
                float ri = Math.max(0f, Math.max(i0 + a * CELL - mi, mi - (i0 + (a + 1) * CELL)) - OUTSIDE);
                float rj = Math.max(0f, Math.max(j0 + b * CELL - mj, mj - (j0 + (b + 1) * CELL)) - OUTSIDE);
                if (0.9f * RES * (float) Math.hypot(ri, rj) >= m.radius + g) continue;
                Mouth o = mouth(ci + a, cj + b);
                if (o == NONE) continue;
                float d = (float) Math.hypot(o.river.i[o.river.n - 1] + (RiverRouter.origin(ci + a) - fi) - mi, o.river.j[o.river.n - 1] + (RiverRouter.origin(cj + b) - fj) - mj) * RES;
                if (before(o, m) && d < 0.8f * o.radius) return null;
                if (!before(m, o) || d >= 0.8f * m.radius) radius = Math.min(radius, 0.9f * d * m.radius / (m.radius + o.radius));
            }
        if (radius < MIN_R) return null;

        // the way out to sea: towards the middle of the water round the mouth
        int lc = 8, lr = Math.max(4, (int) Math.ceil(radius / RES / lc));
        int li = Math.floorDiv(fi + (int) mi, lc), lj = Math.floorDiv(fj + (int) mj, lc), ln = 2 * lr + 1;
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
        int gi = Math.round(mi + (float) di * 0.35f * radius / RES - 0.5f * N * px), gj = Math.round(mj + (float) dj * 0.35f * radius / RES - 0.5f * N * px);
        s.z = ground(fi + gi, fj + gj, px);
        // the river's course from the delta's head down: on the last flat stretch, at most a third of the delta's reach up
        RiverRouter.Reach r = m.river;
        int head = r.n - 1;
        float back = Math.min(0.4f * radius, 4000f);
        while (head > 0 && r.along[r.n - 1] - r.along[head - 1] <= back && r.level[head - 1] <= 6f && r.detail[head - 1] > 0.5f) head--;
        head = Math.max(0, Math.min(head, r.n - 3));
        s.courseR = new float[r.n - head];
        s.courseC = new float[r.n - head];
        for (int k = head; k < r.n; k++) {
            s.courseR[k - head] = (r.i[k] - gi) / px - 0.5f;
            s.courseC[k - head] = (r.j[k] - gj) / px - 0.5f;
        }
        s.dirR = (float) di;
        s.dirC = (float) dj;
        s.q = m.q;
        s.sand = m.sand;
        s.waveSand = WAVE_SAND;
        s.years = YEARS;
        s.most = 1.19f * radius * radius / (s.dx * s.dx);
        s.lattice = 2;
        float[] e = source.waves(fi + (double) mi, fj + (double) mj);
        s.energy = new float[DeltaGrowth.ND * 4];
        for (int k = 0; k < DeltaGrowth.ND; k++) for (int x = 0; x < 4; x++) s.energy[4 * k + x] = e[k];
        // water of the tide through the lowest reach, against the river's: its width and depth over the way the tide gets up it
        float slope = Math.max(3e-5f, Math.min(4e-3f, slope(m)));
        float range = 2f * source.tide(fi + (double) mi, fj + (double) mj);
        s.tide = Math.min(16f, 1.41e-4f * range * 5f * (float) Math.sqrt(m.q) * 0.35f * (float) Math.pow(m.q, 0.4) / (4f * slope) / m.q);
        // where the waves carry off many times what the river brings, its mouth stays where it was
        float sum = 0f;
        for (float v : e) sum += v;
        if (WAVE_SAND * sum * 1.2f * DeltaGrowth.QT_MAX > MOST_WAVES * m.sand) return null;
        s.seed = mix(ci, planet ? Math.floorMod(cj, WorldPlanet.PERIOD_CELLS) : cj, seed);
        return new Plan(gi, gj, head, radius, s);
    }

    private static long mix(int a, int b, long seed) {
        long h = seed * 0x9E3779B97F4A7C15L + a;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L + b;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    /** Fall of a river's lowest reach: over its way through the mouth's cell, or where that is short, down from the middle of the cell above. */
    private float slope(Mouth m) {
        RiverRouter.Reach r = m.river;
        float way = r.along[r.n - 1];
        if (way >= 0.25f * CELL * RES) return r.level[0] / Math.max(1000f, way);
        HydroNetwork.Cell up = null;
        for (int d = 0; d < 8; d++) {
            HydroNetwork.Cell c = hydro.cell(m.ci + HydroNetwork.DI[d], m.cj + HydroNetwork.DJ[d]);
            if (!c.is(HydroNetwork.SEA) && c.receiverI() == m.ci && c.receiverJ() == m.cj && (up == null || c.discharge() > up.discharge())) up = c;
        }
        if (up == null) return r.level[0] / Math.max(1000f, way);
        return Math.max(r.level[0], up.level()) / (way + 0.65f * CELL * RES);   // (a river's way is about 1.3 times the straight one)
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
    List<RiverDelta> near(int i0, int j0, int i1, int j1) {
        List<RiverDelta> out = null;
        int a0 = Math.floorDiv(i0, CELL) - AROUND, a1 = Math.floorDiv(i1 - 1, CELL) + AROUND;
        int b0 = Math.floorDiv(j0, CELL) - AROUND, b1 = Math.floorDiv(j1 - 1, CELL) + AROUND;
        for (int a = a0; a <= a1; a++)
            for (int b = b0; b <= b1; b++) {
                if (!reaches(a, b, i0, j0, i1, j1, 0f)) continue;
                Mouth m = mouth(a, b);
                if (m == NONE || m.old) continue;
                float mi = m.river.i[m.river.n - 1], mj = m.river.j[m.river.n - 1], far = far(m.radius);
                int fi = RiverRouter.origin(a), fj = RiverRouter.origin(b);
                if (mi + far < i0 - fi || mi - far > i1 - fi || mj + far < j0 - fj || mj - far > j1 - fj) continue;
                RiverDelta d = delta(a, b);
                if (d == null || !d.touches(i0, j0, i1, j1)) continue;
                if (out == null) out = new ArrayList<>(2);
                out.add(d);
            }
        return out == null ? List.of() : out;
    }

    /** Cells further on that {@link #ahead} looks at, and how far (native pixels). */
    private static final int AHEAD = 2;

    /** Grows one delta that lies a little further on than native rows i0..i1, columns j0..j1 and has not been grown yet; whether there was one. */
    boolean ahead(int i0, int j0, int i1, int j1) {
        int k = AROUND + AHEAD;
        for (int a = Math.floorDiv(i0, CELL) - k; a <= Math.floorDiv(i1 - 1, CELL) + k; a++)
            for (int b = Math.floorDiv(j0, CELL) - k; b <= Math.floorDiv(j1 - 1, CELL) + k; b++) {
                if (!reaches(a, b, i0, j0, i1, j1, AHEAD * CELL)) continue;
                synchronized (grown) {
                    if (grown.containsKey(key(a, b))) continue;
                }
                delta(a, b);
                return true;
            }
        return false;
    }

    /** Lets go of every delta grown so far (tests). */
    void forget() {
        synchronized (grown) {
            grown.clear();
        }
        synchronized (mouths) {
            mouths.clear();
        }
        synchronized (guesses) {
            guesses.clear();
        }
        scouted = null;
    }

    @Override
    public RiverRouter.CellRivers finish(RiverRouter.CellRivers b) {
        if (!active) return b;
        for (RiverDelta d : near(b.ci * CELL, b.cj * CELL, (b.ci + 1) * CELL, (b.cj + 1) * CELL)) b = d.join(b);
        return b;
    }

    // ------------------------------------------------------------------ ground

    /** How far (m) beside an arm its levees and its flood plain are worked out. */
    private static final float BESIDE = 1500f;
    /** Age (0 to 1, as the ground's) of what has filled an old arm. */
    private static final float OLD_FILL = 0.12f;
    /** What an old arm's sunken banks add to its half width (m): the lake stands over them too. */
    private static final float OLD_BANK = 18f;
    /** Way (m) from an arm over which its level counts in full, and the weight of the sea's level far from all arms. */
    private static final float LEVEL_NEAR = 60f, LEVEL_REST = 1e-6f;

    /** Lays the deltas into the ground of native rows i1..i2, columns j1..j2. */
    float[] apply(int i1, int j1, int i2, int j2, float[] flat) {
        if (!active) return flat;
        int W = j2 - j1, H = i2 - i1;
        for (RiverDelta d : near(i1, j1, i2, j2)) {
            Beside b = beside(d, H, W, i1, j1);
            float[] out = new float[6];
            int oi = i1 - d.oi, oj = j1 - d.oj;
            for (int y = 0; y < H; y++)
                for (int x = 0; x < W; x++) {
                    int p = y * W + x;
                    flat[p] = height(d, oi + y + 0.5f, oj + x + 0.5f, flat[p], b.far[p], b.level[p], b.half[p], b.old[p], b.bed[p], out);
                }
        }
        return flat;
    }

    /** For each pixel the way (m) from the edge of the nearest arm, the level (m) of the water about there and the arm's half width (m); and how open an old arm lies there, and how much of its bed is marsh (0 to 1). */
    private record Beside(float[] far, float[] level, float[] half, float[] old, float[] bed) {
    }

    private Beside beside(RiverDelta d, int H, int W, int i0, int j0) {
        // (all from the delta's corner and from the point itself: to the last bit the same whichever window asks)
        float oi = i0 - d.oi + 0.5f, oj = j0 - d.oj + 0.5f;
        float[] far = new float[H * W], level = new float[H * W], half = new float[H * W], sum = new float[H * W];
        java.util.Arrays.fill(far, BESIDE);
        java.util.Arrays.fill(sum, LEVEL_REST);
        float[] l = d.lines;
        for (int s = 0; s < d.nLines; s++) {
            int o = 8 * s;
            float ai = l[o], aj = l[o + 1], bi = l[o + 2], bj = l[o + 3];
            float reach = (BESIDE + Math.max(l[o + 4], l[o + 5])) / RES;
            int y0 = Math.max(0, (int) Math.ceil(Math.min(ai, bi) - reach - oi)), y1 = Math.min(H - 1, (int) Math.floor(Math.max(ai, bi) + reach - oi));
            int x0 = Math.max(0, (int) Math.ceil(Math.min(aj, bj) - reach - oj)), x1 = Math.min(W - 1, (int) Math.floor(Math.max(aj, bj) + reach - oj));
            float di = bi - ai, dj = bj - aj, l2 = di * di + dj * dj;
            for (int y = y0; y <= y1; y++)
                for (int x = x0; x <= x1; x++) {
                    float ci = ai - (oi + y), cj = aj - (oj + x), t = l2 > 0f ? Math.max(0f, Math.min(1f, -(ci * di + cj * dj) / l2)) : 0f;
                    float qi = ci + t * di, qj = cj + t * dj, hw = l[o + 4] + t * (l[o + 5] - l[o + 4]);
                    float v = (float) Math.sqrt(qi * qi + qj * qj) * RES - hw;
                    int p = y * W + x;
                    if (v < BESIDE) {
                        // (all arms count, the nearest by far the most: between two of them the level goes over from one to the other without a step)
                        float n = LEVEL_NEAR / (LEVEL_NEAR + Math.max(0f, v)), e = 1f - Math.max(0f, v) / BESIDE, k = n * n * n * n * e * e;
                        level[p] += k * (l[o + 6] + t * (l[o + 7] - l[o + 6]));
                        sum[p] += k;
                    }
                    if (v >= far[p]) continue;
                    far[p] = v;
                    half[p] = hw;
                }
        }
        for (int p = 0; p < H * W; p++) level[p] /= sum[p];
        float[] old = new float[H * W], q = d.olds;
        for (int o = 0; o < q.length; o += RiverDelta.OLD_NUMBERS) {
            float ai = q[o], aj = q[o + 1], bi = q[o + 2], bj = q[o + 3], hw = q[o + 4], reach = (hw + 40f) / RES;
            int y0 = Math.max(0, (int) Math.ceil(Math.min(ai, bi) - reach - oi)), y1 = Math.min(H - 1, (int) Math.floor(Math.max(ai, bi) + reach - oi));
            int x0 = Math.max(0, (int) Math.ceil(Math.min(aj, bj) - reach - oj)), x1 = Math.min(W - 1, (int) Math.floor(Math.max(aj, bj) + reach - oj));
            float di = bi - ai, dj = bj - aj, l2 = di * di + dj * dj;
            for (int y = y0; y <= y1; y++)
                for (int x = x0; x <= x1; x++) {
                    float ci = ai - (oi + y), cj = aj - (oj + x), t = l2 > 0f ? Math.max(0f, Math.min(1f, -(ci * di + cj * dj) / l2)) : 0f;
                    float qi = ci + t * di, qj = cj + t * dj;
                    float v = (float) Math.sqrt(qi * qi + qj * qj) * RES - hw;
                    old[y * W + x] = Math.max(old[y * W + x], (q[o + 5] + t * (q[o + 6] - q[o + 5])) * (1f - sm((v + 15f) / 50f)));
                }
        }
        float[] bed = new float[H * W];
        silted(d, H, W, i0 - d.oi, j0 - d.oj, 1, bed, null);
        return new Beside(far, level, half, old, bed);
    }

    /**
     * The beds of arms that silted up, on H x W blocks, {@code scale} to a native pixel, the first (i0, j0) blocks from the delta's corner: in {@code marsh} how
     * far it is marsh (0 to 1), about as wide as the arm was beside the lake that is left, with ragged edges, narrower and in pieces further away; in
     * {@code trees} (may be null) how far trees close in on it from the sides.
     */
    private void silted(RiverDelta d, int H, int W, int i0, int j0, int scale, float[] marsh, float[] trees) {
        float[] q = d.olds;
        // the nearest old arm of each point: the way (m) from its middle line, its half width, how much of its bed is marsh there
        float[] way = null, half = null, left = null;
        for (int o = 0; o < q.length; o += RiverDelta.OLD_NUMBERS) {
            float ai = q[o], aj = q[o + 1], bi = q[o + 2], bj = q[o + 3], hw = q[o + 4] + OLD_BANK;
            float far = 1.6f * hw + 40f, reach = far / RES;
            int y0 = Math.max(0, (int) Math.floor((Math.min(ai, bi) - reach) * scale) - i0), y1 = Math.min(H - 1, (int) Math.ceil((Math.max(ai, bi) + reach) * scale) - i0);
            int x0 = Math.max(0, (int) Math.floor((Math.min(aj, bj) - reach) * scale) - j0), x1 = Math.min(W - 1, (int) Math.ceil((Math.max(aj, bj) + reach) * scale) - j0);
            if (y0 > y1 || x0 > x1) continue;
            if (way == null) {
                way = new float[H * W];
                java.util.Arrays.fill(way, Float.MAX_VALUE);
                half = new float[H * W];
                left = new float[H * W];
            }
            float di = bi - ai, dj = bj - aj, l2 = di * di + dj * dj;
            for (int y = y0; y <= y1; y++)
                for (int x = x0; x <= x1; x++) {
                    // (from the point itself, so the last bit is the same whichever window asks)
                    float ci = ai - (i0 + y + 0.5f) / scale, cj = aj - (j0 + x + 0.5f) / scale, t = l2 > 0f ? Math.max(0f, Math.min(1f, -(ci * di + cj * dj) / l2)) : 0f;
                    float qi = ci + t * di, qj = cj + t * dj, v = (float) Math.sqrt(qi * qi + qj * qj) * RES;
                    int p = y * W + x;
                    if (v > far || v >= way[p]) continue;
                    way[p] = v;
                    half[p] = hw;
                    left[p] = q[o + 7] + t * (q[o + 8] - q[o + 7]);
                }
        }
        if (way == null) return;
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                int p = y * W + x;
                if (way[p] == Float.MAX_VALUE) continue;
                float v = way[p], hw = half[p], open = left[p], mi = (i0 + y + 0.5f) / scale * RES, mj = (j0 + x + 0.5f) / scale * RES;
                float bays = noise.GetNoise(mi / 45f + 71f, mj / 45f - 29f), frill = noise.GetNoise(mi / 16f - 13f, mj / 16f + 47f);
                float held = sm((open + 1.1f * (1f - open) * noise.GetNoise(mi / 90f + 5f, mj / 90f + 83f) - 0.12f) / 0.3f);
                float wide = held * (hw * (0.35f + 0.65f * open + 0.35f * bays) + 5f * frill);
                marsh[p] = sm((wide - v) / 10f + 0.5f) * sm(held / 0.3f);
                if (trees != null) trees[p] = sm((Math.max(wide, 0.8f * hw) + 14f + 12f * bays + 5f * frill - v) / 10f + 0.5f) * sm(open / 0.15f);
            }
    }

    /** What has grown in the arms that silted up, laid into the {@code age} of the ground of H x W blocks from (i0, j0): young mud with marsh, and trees closing in on it. */
    void grown(float[] age, int H, int W, int i0, int j0, int scale) {
        for (RiverDelta d : near(Math.floorDiv(i0, scale), Math.floorDiv(j0, scale), Math.floorDiv(i0 + H - 1, scale) + 1, Math.floorDiv(j0 + W - 1, scale) + 1)) {
            if (d.olds.length == 0) continue;
            float[] marsh = new float[H * W], trees = new float[H * W];
            silted(d, H, W, i0 - d.oi * scale, j0 - d.oj * scale, scale, marsh, trees);
            for (int p = 0; p < age.length; p++) {
                // (whole values, nothing in between: this is the grid the biomes read)
                if (marsh[p] > 0.5f) age[p] = OLD_FILL;
                else if (trees[p] > 0.5f) age[p] = WaterContext.DELTA_SILTED;
            }
        }
    }

    private static float sm(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    /**
     * The ground (m) at (i, j) native pixels from the corner of a delta's grid, {@code z} before the delta; {@code far} metres from the edge of an arm of
     * half width {@code half} whose water stands at {@code level}, {@code cut} how open an old arm lies there, {@code bed} how much of its bed is marsh (0 to 1). In {@code out}: how much of the ground is the river's (0 to
     * 1), its age (0 youngest to 1), its salt (0 fresh to 1 sea), beach sand (0 to 1), the way to the shore (m), and the level of the plain's water (m).
     */
    float height(RiverDelta d, float i, float j, float z, float far, float level, float half, float cut, float bed, float[] out) {
        out[0] = out[1] = out[2] = out[3] = out[5] = 0f;
        float away = d.at(d.away, i, j), dx = d.px * RES;
        // the delta's own country: its new land, the old plain beside its arms, the sea before it
        float old = 1f - sm((away - 0.12f * d.radius) / (0.25f * d.radius + 200f));
        old = Math.max(old, 1f - sm((far - 500f) / 800f));
        float rr = i / d.px, cc = j / d.px, rim = Math.min(Math.min(rr, cc), Math.min(d.n - rr, d.n - cc));
        if (old <= 0f || rim <= 1f) return z;
        // (metres from the grid's corner: the noise never sees the world's own coordinates)
        float mi = i * RES + 911f * (d.ci & 63), mj = j * RES + 517f * (d.cj & 63);
        float rough = noise.GetNoise(mi / 230f, mj / 230f), fine = noise.GetNoise(mi / 75f + 31f, mj / 75f - 17f), wide = noise.GetNoise(mi / 620f - 53f, mj / 620f + 7f);
        // it all ends before the grid's rim: where the river comes down through a lagoon and has filled it up, in a ragged shore
        float ends = sm((rim - 5.5f - 3f * wide - 1.5f * rough) / 3f);
        old *= ends;
        if (old <= 0f) return z;
        float shore = d.at(d.shore, i, j) + 0.35f * dx * rough + 0.15f * dx * fine;
        out[4] = shore;
        DeltaGrowth g = d.growth;
        // the shore's own kind, a little way into the water too (the edge of the land is drawn finer than here)
        float born = Math.max(0f, Math.min(1f, d.at(d.age, i, j)));
        float waves = sm((g.waveShare - 0.2f) / 0.35f) * Math.max(0f, Math.min(1f, d.at(d.open, i, j)));
        // salt: from the shore inland, further where the tide is strong and away from the arms' fresh water
        float salty = 250f + 2600f * g.tideShare(), salt = (float) Math.exp(-Math.max(0f, shore) / salty) * (1f - (0.55f - 0.35f * g.tideShare()) * (1f - sm(far / (4f * Math.min(half, 100f) + 150f))));
        if (shore <= 0f) {
            float own = old * (1f - sm((-shore - 100f) / 200f));
            if (away < 400f) {
                out[0] = own;
                out[1] = 1f - born;
                out[2] = salt;
                out[3] = waves;
            }
            // before the shore: a shallow platform, then the delta's front falling away to the floor there was
            float off = -shore + Math.min(-shore, 500f) * (0.45f * wide + 0.2f * rough), reach = 350f + 40f * (float) Math.sqrt(d.q);
            float floor = -0.5f - 3f * Math.min(1f, off / reach) - Math.max(0f, off - reach) * 0.02f + 0.35f * rough;
            // (never land)
            floor = Math.min(-0.3f, floor);
            if (z >= 0f) {
                // old land the tide has opened: a shallow funnel
                return z + (floor - z) * old;
            }
            // (fading out with the delta's own country, without a step in the sea floor)
            float near = (1f - sm((away - 0.2f * d.radius) / (0.5f * d.radius))) * sm(3f * old);
            return floor > z ? z + (floor - z) * near : z;
        }
        // (the river's own land passes into the old plain without a step)
        float fresh = ends * Math.max(1f - sm((away + 0.1f * dx) / (0.8f * dx)), 1f - sm((z + 0.3f) / 0.6f)), time = born;
        born *= fresh;
        waves *= fresh;
        // natural levees, higher where the river is older and larger; basins between them at the water's level
        float side = 35f + 1.3f * Math.min(half, 100f), levee = (0.75f + 0.9f * (1f - born)) * Math.min(1f, 0.5f + half / 80f);
        // (wettest in the middle between the arms, where the floods leave the least mud)
        // (and along the old shorelines, where bays were shut off: long hollows with a lake here and there)
        float o = d.at(d.ridges, i, j), fold = (float) Math.floor(o), u = sm(o - fold), a = 6.2832f * time * (float) Math.pow(2.0, fold) + 0.9f * wide;
        float ridge = 0.5f + 0.5f * ((1f - u) * (float) Math.cos(a) + u * (float) Math.cos(2f * a));
        float basin = 0.62f + 0.3f * (1f - born) - 0.42f * sm(far / 600f) + 0.34f * wide + 0.14f * rough + 0.08f * fine + 0.34f * (ridge - 0.45f) * fresh;
        float h = basin + (levee + 0.3f * rough) * (float) Math.exp(-Math.max(0f, far) / side);
        if (waves > 0f) {
            // beaches one behind the other, each a ridge the storms built, with a wet hollow behind it
            // (where they would crowd every second one is left out)
            float beach = 0.12f + 1.7f * ridge * ridge + 0.2f * rough;
            h += (beach - h) * waves * sm(far / (1.5f * side));
        }
        // down to the water's edge
        float edge = sm(shore / (0.35f * dx + 25f));
        h = h * edge + (0.15f + 0.6f * waves) * (1f - edge);
        // an arm that silted up: wet ground where it has filled, and a long lake as wide as the arm was, narrowing to its ends
        if (bed > 0f) h += (0.3f - h) * 0.8f * bed;
        if (cut > 0f) h += (0.3f - 1.7f * cut * cut * cut * cut * cut * cut - h) * Math.min(1f, 2.5f * cut);
        // a pool is a pool, not a film of water
        if (h < 0f) h = Math.min(-0.35f, 2f * h);
        // (the old plain beside a river that runs above the sea is flooded as it lies, not raised to the river)
        float water = Math.max(0f, Math.min(level, z + 0.5f));
        water += (Math.max(0f, level) - water) * fresh;
        h += water;
        out[5] = water;
        float own = old * (1f - sm((z - water - 1.5f) / 3.5f));
        if (z < water - 1f && z > -2f) own = Math.max(own, old);
        own += (1f - own) * fresh;
        out[0] = own;
        out[1] = 1f - born;
        out[2] = salt;
        out[3] = waves * (1f - sm((shore - 70f) / 90f));
        return z + (h - z) * own;
    }

    /**
     * What the biomes ask of a delta, for native rows i0.., columns j0.. of an H x W window: how much of the ground is the river's,
     * its age, its salt and its beaches ({@link #height}), one after the other; null where no delta lies.
     *
     * @param before the ground (m) there before the deltas
     */
    float[] biomes(int H, int W, int i0, int j0, float[] before) {
        if (!active) return null;
        List<RiverDelta> all = near(i0, j0, i0 + H, j0 + W);
        if (all.isEmpty()) return null;
        float[] o = new float[5 * H * W], out = new float[6];
        for (RiverDelta d : all) {
            Beside b = beside(d, H, W, i0, j0);
            int oi = i0 - d.oi, oj = j0 - d.oj;
            for (int y = 0; y < H; y++)
                for (int x = 0; x < W; x++) {
                    int p = y * W + x;
                    height(d, oi + y + 0.5f, oj + x + 0.5f, before[p], b.far[p], b.level[p], b.half[p], b.old[p], b.bed[p], out);
                    if (out[0] <= o[p]) continue;
                    for (int k = 0; k < 4; k++) o[k * H * W + p] = out[k];
                    o[4 * H * W + p] = out[5];
                }
        }
        return o;
    }

    /** Adds the water before a delta's muddy shores to that behind barrier islands: waves lose their force on the mud. {@code lagoon} may be null, and the result too. */
    byte[] sheltered(byte[] lagoon, int i0, int j0, int H, int W) {
        if (!active || near(i0, j0, i0 + H, j0 + W).isEmpty()) return lagoon;
        float[] b = biomes(H, W, i0, j0, new float[H * W]);
        if (b == null) return lagoon;
        byte[] o = lagoon != null ? lagoon.clone() : new byte[H * W];
        for (int p = 0; p < H * W; p++) if (b[p] > 0.5f && b[3 * H * W + p] < 0.5f) o[p] = 1;
        return o;
    }

    /**
     * Takes back what a later step has raised on the ground a river has laid down: the cliffs of a planet's coasts rise from any low land by the
     * sea, and would stand on the bars of a delta. The delta's own mark decides ({@link #height}: how much of the ground is the river's), not the
     * height of the ground; toward the old land the raised ground comes in as the mark fades.
     *
     * @param up     the ground (m) per block after that step, from native row {@code i0}, column {@code j0} on; changed in place
     * @param plain  the same before it
     * @param before the ground (m) per native pixel before the deltas, one pixel wider all round
     */
    void keep(float[][] up, float[][] plain, int i0, int j0, int scale, float[] before) {
        int H = up.length, W = up[0].length, nH = H / scale + 2, nW = W / scale + 2;
        float[] b = biomes(nH, nW, i0 - 1, j0 - 1, before);
        if (b == null) return;
        float[] own = WaterContext.upsample(b, 0, nH, nW, i0 - 1, j0 - 1, H, W, i0 * scale, j0 * scale, scale);
        for (int r = 0; r < H; r++)
            for (int c = 0; c < W; c++) {
                float w = own[r * W + c];
                if (w > 0f && up[r][c] != plain[r][c]) up[r][c] = plain[r][c] + (up[r][c] - plain[r][c]) * (1f - sm(2f * w));
            }
    }

    /**
     * Takes the beach off a delta's muddy shores: mud and marsh reach the water there, and no dune stands on them. Where the waves have piled up the
     * river's sand both stay, the dune coming in over the end of the beach.
     *
     * @param zones shore zones of {@link CoastStep}, per block; changed in place
     * @param elev  the ground (m) after that step, per block; changed in place
     * @param plain the same before it
     * @param d     the delta's marks per block ({@link WaterContext#delta})
     */
    static void muddy(short[] zones, float[] elev, float[] plain, float[][] d) {
        for (int p = 0; p < zones.length; p++) {
            if (d[0][p] > 0.5f && d[3][p] < 0.5f && CoastStep.isBeach(CoastStep.zone(zones[p]))) zones[p] = 0;
            if (d[0][p] > 0f && plain[p] >= 0f && elev[p] > plain[p])
                elev[p] = plain[p] + (elev[p] - plain[p]) * (1f - sm(2f * d[0][p]) * (1f - sm(2f * d[3][p] - 1f)));
        }
    }
}
