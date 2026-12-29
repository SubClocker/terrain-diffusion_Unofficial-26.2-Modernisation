package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor;
import com.github.xandergos.terraindiffusionmc.world.WorldGlacial;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldTectonics;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Wave-driven evolution of sandy coastlines on the model's 30 m ground, after the Coastline Evolution Model
 * (CEM) of Ashton, Murray and Arnoult (2001, "Formation of coastline features by large-scale instabilities
 * induced by high-angle waves", Nature 414) and Ashton and Murray (2006, "High-angle wave instability and
 * emergent shoreline shapes", JGR 111, F04011 and F04012). This is an independent implementation of the
 * published equations, not a port of the CSDMS code.
 *
 * <h2>Model</h2>
 * A one-line model: the beach keeps its cross-shore profile and the shoreline moves by the divergence of the sand
 * carried along it, {@code D dy/dt = -dQ/ds}, over the depth D of the active shoreface (deeper off steep coasts, so
 * spits slow down over deep water). Waves from deep-water direction {@code phi} carry {@code Q = K H^(12/5)
 * cos^(6/5)(phi - theta) sin(phi - theta)} (the CERC formula in deep-water form) along a shore whose seaward normal
 * is {@code theta}. As in the CEM, waves that reach a place are those not shadowed by land up-wave, waves near the
 * shore normal smooth the coast into curved bays, and waves at high angles make it unstable: capes, cuspate
 * forelands and spits grow, islands are tied to the land. Where the CEM draws one wave after another, this version
 * applies the mean of the wave climate over {@link #ND} directions, which is what many small storms add up to.
 *
 * <p>The CEM's cells are full, empty or partly full, and its shoreline is as rough as its cells. Here the sand is a
 * smooth field {@code F} (1 land, 0 sea) whose middle value is the shoreline, kept a constant ~2 cells wide by the
 * conservative phase-field method (Chiu and Lin 2011, J. Comput. Phys. 230): the transport and the profile term are
 * both fluxes between cells, so sand is kept exactly, spits may join and islands be tied without special cases, and
 * the shoreline is smooth to a small part of a 60 m cell.
 *
 * <p>Wave climate: {@link #ISO} of the energy comes from all directions (distant swell, local winds), the rest as a
 * cosine-squared lobe round the prevailing direction: from the west (as the beaches of {@link CoastStep}); on planet
 * worlds by latitude: trade-wind swell from the north-east (south-east in the south) within 30 degrees of the
 * equator, westerlies to 60 degrees, polar easterlies beyond, with weaker waves in the trades and the polar band.
 * Each direction is weakened by its fetch over the sea around (energy as fetch^1.2 up to {@link #FETCH_M}), so
 * lagoons, lakes and narrow bays stay as they are. Waves have already turned towards the coast on the shelf when they
 * reach the shoreface: {@link #REFR} of the sine of their angle is left.
 *
 * <p><b>Sand and rock.</b> Ground a few metres above the sea ({@link #LOOSE_LO} to {@link #LOOSE_HI}) is loose and
 * moves freely. What stands higher is rock under its soil and wears back only as fast as waves wear that rock
 * ({@link #wearM}), in the {@link #STAND_YR} years the sea has stood at its level; what it loses becomes sand. High
 * ground (12 m and more), steep ground (5 x 5 relief of 30 m) and the cliffed coasts of planet worlds never move.
 * They still shadow, and sand may settle against them. Nothing moves where the sea-level temperature is below
 * freezing (ice-bound coasts).
 *
 * <p><b>Small islands</b> ({@link #ISLE_M}) keep their shape: a one-line model needs a coast that is nearly straight
 * over the width of its shoreface, and says so itself (the CEM's authors: not where the radius of curvature is
 * comparable to the shoreface's extent). Round a small island it only draws a disc.
 *
 * <h2>Ground</h2>
 * Where the shoreline moved, the ground follows the equilibrium beach profile (Dean 1977, {@code depth = 0.1
 * x^(2/3)}): built up to it where the coast grew, cut down to it where it wore back, but no deeper there than the
 * floor beside it, which on a flat shelf is far shallower than that profile. Where it stayed, nothing changes, but
 * that small pools without a way to the sea ({@link #POOL_M}) are filled.
 *
 * <h2>Seams</h2>
 * The change is computed per block of {@link #B} pixels, kept on the block and an overlap of {@link #O} pixels, on a
 * window with a further margin of {@link #MG} pixels (1.9 km), and blended with the neighbouring blocks by a partition
 * of unity. At a window's rim the shore cannot move and land beyond it is not seen; that error travels inward along the
 * shore and grows with the model's time, which is what the margin is for. In the overlap neighbours agree within 0.25 m
 * on 99.9 percent of the ground (two coasts; at worst 0.9 m apart, on a volcanic one). The ground is a pure function of
 * world position, the same for every tile, river cell and map, and for the wrap of planet
 * worlds (the period is a multiple of {@link #B}). Blocks whose coarse ground is all deep sea or all high land are
 * skipped without decoding anything.
 */
final class CoastEvolution {
    /** Block, overlap, margin and window (30 m pixels); the model's 60 m cells per window side. */
    static final int B = 128, O = 24, MG = 64, KEEP = B + 2 * O, N = KEEP + 2 * MG, M = N / 2;
    /** Model steps and the transport scale (cells of shoreline per step at unit transport gradient). */
    static final int STEPS = 400;
    static final float C = 0.8f;
    /** Wave directions, the share of energy from all sides, the share of the sine of a wave's angle left by the shelf. */
    static final int ND = 24;
    static final float ISO = 0.35f, REFR = 0.75f;
    /** Fetch (m) of fully grown waves; the power of the energy (H^(12/5)) in the fetch. */
    static final float FETCH_M = 50_000f, FETCH_P = 1.2f;
    /** Shoreface depth (m), shadow reach and furthest move of the coast (60 m cells), steps between wave updates. */
    static final float SHOREFACE = 10f;
    static final int SHADOW = 24, REACH = 30, EVERY = 20;
    /** Heights (m) between which low ground at the shore turns from loose sand to rock with a soil on it. */
    static final float LOOSE_LO = 3f, LOOSE_HI = 6f;
    /** Years of waves at about today's sea level, over which rock wears. */
    static final float STAND_YR = 6000f;
    /**
     * Islands no longer than this (m) stay: about one and a half times the width of the shoreface, where the profile
     * reaches its depth. Not more than the margin, so that every window that uses a part of an island sees all of it.
     */
    static final float ISLE_M = 1440f;
    /** Pools shut off from the sea that are no longer and no deeper than this (m) silt up to this height (m). */
    static final float POOL_M = 240f, POOL_D = 1.5f, POOL_H = 0.5f;
    /** Phase field: interface width (cells) and rate; smoothing of the shore normal (cells). */
    private static final float EPS = 0.9f, GAM = 0.24f, SIG = 1.5f;

    static final LongAdder NANOS = new LongAdder(), RUNS = new LongAdder(), CORE_NANOS = new LongAdder();

    private record Key(long seed, int continents, boolean planet, long before, int bi, int bj) {
    }

    /** The passes whose ground this one starts from, packed. */
    private static long before() {
        long h = WorldGlacial.on() ? WorldGlacial.version() : -1;
        h = 31 * h + WorldTectonics.version();
        return 31 * h + (LandscapeEvolutionPass.on() ? Double.doubleToLongBits(LandscapeEvolutionPass.strength()
                + 16 * LandscapeEvolutionPass.hillslopes()) : 0);
    }

    private static final float[] NONE = new float[0];
    private static final Map<Key, float[]> CACHE = WorldCaches.kept(new LinkedHashMap<Key, float[]>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, float[]> e) {
            return size() > 128;
        }
    });

    private static final float[] DX = new float[ND], DZ = new float[ND], QT = new float[1024], DQT = new float[1024];

    static {
        for (int k = 0; k < ND; k++) {
            DX[k] = (float) Math.cos(2 * Math.PI * k / ND);
            DZ[k] = (float) Math.sin(2 * Math.PI * k / ND);
        }
        for (int k = 0; k < 1024; k++) QT[k] = (float) transport((k + 0.5) / 1024 * 2 * Math.PI);
        for (int k = 0; k < 1024; k++)
            DQT[k] = (QT[(k + 4) & 1023] - QT[(k - 4) & 1023]) / (float) (8 * 2 * Math.PI / 1024);
    }

    private CoastEvolution() {
    }

    /** Sand carried along the shore by waves from an angle {@code a} off its seaward normal (unit energy). */
    static double transport(double a) {
        double c = Math.cos(a);
        if (c <= 0) return 0;
        double s = REFR * Math.sin(a), cr = Math.sqrt(1 - s * s);
        return Math.pow(cr, 1.2) * s * Math.sqrt(c);
    }

    static boolean on() {
        return com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.coastlineEvolution();
    }

    /** Adds the coastline change to {@code flat}, the elevation of native rows i1..i2, columns j1..j2. */
    static float[] apply(WorldPipeline p, int i1, int j1, int i2, int j2, float[] flat) {
        int W = j2 - j1;
        for (int bi = Math.floorDiv(i1 - O, B); bi <= Math.floorDiv(i2 - 1 + O, B); bi++)
            for (int bj = Math.floorDiv(j1 - O, B); bj <= Math.floorDiv(j2 - 1 + O, B); bj++) {
                int oi = bi * B - O, oj = bj * B - O;
                int r0 = Math.max(i1, oi), r1 = Math.min(i2, oi + KEEP);
                int c0 = Math.max(j1, oj), c1 = Math.min(j2, oj + KEEP);
                if (r0 >= r1 || c0 >= c1) continue;
                float[] d = block(p, bi, bj);
                if (d == NONE) continue;
                for (int r = r0; r < r1; r++) {
                    float wr = weight(r - oi);
                    for (int c = c0; c < c1; c++) {
                        float v = d[(r - oi) * KEEP + (c - oj)];
                        if (v != 0f) flat[(r - i1) * W + (c - j1)] += v * wr * weight(c - oj);
                    }
                }
            }
        return flat;
    }

    /** Partition-of-unity weight at offset u in 0..KEEP of a kept block region. */
    static float weight(int u) {
        float a = sm((u + 0.5f) / (2f * O)), b = sm((u + 0.5f - B) / (2f * O));
        return a * (1f - b);
    }

    private static float[] block(WorldPipeline p, int bi, int bj) {
        // planet: the inputs repeat every period, so one run serves every copy of a block
        if (p.planet() != null) bj = Math.floorMod(bj, WorldPlanet.PERIOD_PX / B);
        Key k = new Key(p.glacialSeed(), p.glacialContinents(), p.planet() != null, before(), bi, bj);
        synchronized (CACHE) {
            float[] d = CACHE.get(k);
            if (d != null) return d;
        }
        InfiniteTensor.beforePiece.run();
        long t = System.nanoTime();
        float[] d = compute(p, bi, bj);
        NANOS.add(System.nanoTime() - t);
        RUNS.increment();
        synchronized (CACHE) {
            CACHE.put(k, d);
        }
        return d;
    }

    /** The block's change over its kept region, or NONE. */
    static float[] compute(WorldPipeline p, int bi, int bj) {
        int wi0 = bi * B - O - MG, wj0 = bj * B - O - MG;
        if (!mayHaveCoast(p, wi0, wj0) || !nearSeaLevel(p, wi0, wj0)) return NONE;
        float[] z = p.groundBeforeCoast(wi0, wj0, wi0 + N, wj0 + N);
        boolean land = false, sea = false;
        for (float v : z) {
            if (v > 0f) land = true;
            else sea = true;
        }
        if (!land || !sea) return NONE;
        float[] energy = waveEnergy(p, wi0, wj0);
        boolean[] cliff = new boolean[M * M];
        PlanetMap pm = p.planet();
        if (pm != null)
            for (int r = 0; r < M; r += 8)
                for (int c = 0; c < M; c += 8) {
                    boolean k = pm.cliffedCoast((wj0 + 2 * c + 8.0) / WorldPlanet.CELL_PX,
                            (wi0 + 2 * r + 8.0) / WorldPlanet.CELL_PX) > 0.25f;
                    if (!k) continue;
                    for (int a = r; a < Math.min(M, r + 8); a++) Arrays.fill(cliff, a * M + c, a * M + Math.min(M, c + 8), true);
                }
        long t = System.nanoTime();
        float[] d = core(z, energy, cliff, (r, c) -> wearM(pm, wi0 + 2.0 * r, wj0 + 2.0 * c));
        CORE_NANOS.add(System.nanoTime() - t);
        if (d == null) return NONE;
        float[] out = new float[KEEP * KEEP];
        for (int r = 0; r < KEEP; r++) System.arraycopy(d, (r + MG) * N + MG, out, r * KEEP, KEEP);
        return out;
    }

    /** False when the coarse ground around the window is all deep sea or all high land. */
    private static boolean mayHaveCoast(WorldPipeline p, int wi0, int wj0) {
        final int S = 256;
        int ci0 = Math.floorDiv(wi0, S) - 1, cj0 = Math.floorDiv(wj0, S) - 1;
        int ci1 = Math.floorDiv(wi0 + N, S) + 2, cj1 = Math.floorDiv(wj0 + N, S) + 2;
        int n = (ci1 - ci0) * (cj1 - cj0);
        FloatTensor t = p.getCoarseSlice(ci0, cj0, ci1, cj1);
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (int k = 0; k < n; k++) {
            float wt = t.data[6 * n + k];
            float v = wt > 1e-6f ? t.data[k] / wt : 0f;
            v = Math.signum(v) * v * v;
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
        }
        return lo < 60f && hi > -200f;
    }

    /** Mean ground (m) of 240 m cells beyond which a window has no open water, or no shelf that could hold a beach. */
    static final float NEAR_SEA = 40f;

    /**
     * False when all 240 m cells of the window lie above {@link #NEAR_SEA}, or all below minus that: a cove or a rock
     * between them has no waves or no sand to work with. Asked before the 30 m ground, which is what a first visit
     * pays for (one window here also pulls in the margins of the glacial blocks it touches); the 240 m ground has to
     * be there before it in any case.
     */
    private static boolean nearSeaLevel(WorldPipeline p, int wi0, int wj0) {
        int li0 = Math.floorDiv(wi0, LC), lj0 = Math.floorDiv(wj0, LC);
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float v : p.getLowfreqElevation(li0, lj0, li0 + N / LC, lj0 + N / LC)) {
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
        }
        return lo <= NEAR_SEA && hi >= -NEAR_SEA;
    }

    // ------------------------------------------------------------------ waves

    /** Direction (radians from +X towards +Z) the waves come from, and their height factor, by native row. */
    static float[] waveClimate(int row, boolean planet) {
        if (!planet) return new float[]{(float) Math.PI, 1f};
        double lat = WorldPlanet.latitudeAt(row + 0.5, WorldPlanet.POLE_PX);
        double a = Math.abs(lat);
        // northern hemisphere, angles from +X towards +Z (north is -Z): NE trades -45, SW westerlies 135, NE polar -45
        double ang, h;
        if (a < 25) { ang = -45; h = 0.75; }
        else if (a < 35) { double t = sm((a - 25) / 10); ang = -45 + 180 * t; h = 0.75 + 0.25 * t; }
        else if (a < 55) { ang = 135; h = 1; }
        else if (a < 65) { double t = sm((a - 55) / 10); ang = 135 + 180 * t; h = 1 - 0.35 * t; }
        else { ang = 315; h = 0.65; }
        if (lat < 0) ang = -ang; // mirror north-south
        return new float[]{(float) Math.toRadians(ang), (float) h};
    }

    private static double sm(double t) {
        return t * t * (3 - 2 * t);
    }

    private static float sm(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    private static float sm(float a, float b, float x) {
        return sm((x - a) / (b - a));
    }

    /** Wave-energy lattice: one point per latent cell (240 m) of the window and a ring of one, fields k * LN * LN + ... */
    static final int LC = 8, LN = N / LC + 2;
    /** Latent cells read around the window for the near fetch; the far fetch comes from the coarse cells. */
    private static final int NEAR = 12;

    /** Energy (H^(12/5), 1 = fully grown westerly waves) from each direction on the lattice around the window. */
    static float[] waveEnergy(WorldPipeline p, int wi0, int wj0) {
        boolean planet = p.planet() != null;
        int li0 = wi0 / LC - 1, lj0 = wj0 / LC - 1;           // the window's origin is a multiple of LC
        int g0 = NEAR + 1, gn = LN + 2 * g0;                  // and one more for the smoothing
        float[] low = p.getLowfreqElevation(li0 - g0, lj0 - g0, li0 - g0 + gn, lj0 - g0 + gn);
        final int S = 256;
        int far = (int) Math.ceil(FETCH_M / (S * 30f)) + 1;
        int ci0 = Math.floorDiv((li0 - 1) * LC, S) - far, cj0 = Math.floorDiv((lj0 - 1) * LC, S) - far;
        int cn = Math.max(Math.floorDiv((li0 + LN + 1) * LC, S) + far - ci0, Math.floorDiv((lj0 + LN + 1) * LC, S) + far - cj0) + 1;
        FloatTensor ct = p.getCoarseSlice(ci0, cj0, ci0 + cn, cj0 + cn);
        boolean[] cland = new boolean[cn * cn];
        for (int k = 0; k < cn * cn; k++) cland[k] = ct.data[k] > 0f;     // the sign of the (weighted) signed root
        float[] temp = new float[LN * LN];
        float[] cb = null;
        int step = 8;
        int tn = (LN + step - 1) / step + 1;
        float[] tg = new float[tn * tn];
        for (int a = 0; a < tn; a++)
            for (int b = 0; b < tn; b++) {
                int i = (li0 + a * step) * LC, j = (lj0 + b * step) * LC;
                cb = p.getReliefClimateBase(i, j, i + 1, j + 1);
                tg[a * tn + b] = cb[0];
            }
        for (int r = 0; r < LN; r++)
            for (int c = 0; c < LN; c++) {
                int a = r / step, b = c / step;
                float fa = (r % step) / (float) step, fb = (c % step) / (float) step;
                temp[r * LN + c] = (tg[a * tn + b] * (1 - fb) + tg[a * tn + b + 1] * fb) * (1 - fa)
                        + (tg[(a + 1) * tn + b] * (1 - fb) + tg[(a + 1) * tn + b + 1] * fb) * fa;
            }
        int en = LN + 2;                                      // with the smoothing ring
        float[] raw = new float[en * en], out = new float[ND * LN * LN];
        double nearM = NEAR * LC * 30.0, stepM = 0.5 * S * 30.0;
        for (int k = 0; k < ND; k++) {
            for (int r = 0; r < en; r++)
                for (int c = 0; c < en; c++) {
                    float len = FETCH_M;
                    for (int t = 1; t <= NEAR; t++) {
                        int rr = r - 1 + g0 + Math.round(DZ[k] * t), cc = c - 1 + g0 + Math.round(DX[k] * t);
                        if (low[rr * gn + cc] > 0f && t > 4) {   // the shore's own land does not count
                            len = t * LC * 30f;
                            break;
                        }
                    }
                    if (len == FETCH_M) {
                        double pi = (li0 - 1 + r + 0.5) * LC, pj = (lj0 - 1 + c + 0.5) * LC;
                        for (double t = nearM + 0.5 * stepM; t < FETCH_M; t += stepM) {
                            int ci = (int) Math.floor((pi + DZ[k] * t / 30) / S) - ci0, cj = (int) Math.floor((pj + DX[k] * t / 30) / S) - cj0;
                            if (cland[ci * cn + cj]) {
                                len = (float) t;
                                break;
                            }
                        }
                    }
                    raw[r * en + c] = (float) Math.pow(len / FETCH_M, FETCH_P);
                }
            for (int r = 0; r < LN; r++) {
                float[] wc = waveClimate((li0 + r) * LC + LC / 2, planet);
                double lobe = Math.max(0, Math.cos(2 * Math.PI * k / ND - wc[0]));
                // the cosine-squared lobe sums to ND / 4 over the directions
                float w = (float) ((ISO / ND + (1 - ISO) * lobe * lobe * 4.0 / ND) * Math.pow(wc[1], 2.4));
                for (int c = 0; c < LN; c++) {
                    int q = (r + 1) * en + c + 1;
                    float e = 0.25f * raw[q] + 0.125f * (raw[q - 1] + raw[q + 1] + raw[q - en] + raw[q + en])
                            + 0.0625f * (raw[q - en - 1] + raw[q - en + 1] + raw[q + en - 1] + raw[q + en + 1]);
                    out[(k * LN + r) * LN + c] = w * e * sm(-1f, 2f, temp[r * LN + c]);
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ rock and islands

    /** Metres of rock the waves wear off the shore at a 60 m cell of the window over {@link #STAND_YR}. */
    interface Wear {
        float at(int r, int c);
    }

    /**
     * Metres of rock that waves wear back at native pixel (i, j) over {@link #STAND_YR}, by the rock the geology puts
     * there. Rates (m a year) after the table of cliff recession by rock of Sunamura (1983), as compiled by Carter
     * (1988): granite 0.001, limestone 0.001 to 0.01, shale and flysch 0.01, Tertiary sediments 0.1 to 1. Volcanic
     * rock is not in it: lava is taken as hard as limestone, and round a young volcano, where ash and scoria lie
     * between the flows, as soft as shale. Which rate goes to which province is this mod's choice. The medians of 1530
     * cliffs are higher (Premaillon et al. 2018: 0.03 hard, 0.1 medium, 0.23 weak), but those are cliffs known to wear.
     */
    static float wearM(PlanetMap pm, double i, double j) {
        double mx = j * 30.0, mz = i * 30.0;
        Volcanism.Field f = lava(pm);
        BiomeClassifier.Province v = f.rock(mx, mz) > BiomeClassifier.VOLCANIC_ROCK
                ? BiomeClassifier.Province.VOLCANIC : BiomeClassifier.basementProvince(mx, mz);
        if (pm != null && v != BiomeClassifier.Province.VOLCANIC) {
            double col = j / WorldPlanet.CELL_PX, row = i / WorldPlanet.CELL_PX;
            double[] belt = TectonicRelief.foldAt(pm, col, row);
            if (belt != null && Math.max(belt[0], belt[1]) >= 0.45) return 0.01f * STAND_YR;     // shales and quartzites
            if (TectonicRelief.volcanicRock(pm, col, row) > 0.5f) v = BiomeClassifier.Province.VOLCANIC;
        }
        if (v == BiomeClassifier.Province.VOLCANIC) {
            Volcanism.Sample s = new Volcanism.Sample();
            f.sample(mx, mz, s);
            if (2f * s.young - 1f > FRESH) return 0.01f * STAND_YR;
        }
        return STAND_YR * switch (v) {
            case GRANITE -> 0.001f;
            case LIMESTONE, VOLCANIC -> 0.003f;
            case SOFT_SEDIMENT -> 0.3f;
            default -> 0.01f;
        };
    }

    /** Recent volcanism ({@link BiomeClassifier#volcanicIntensity}) above which fresh ash covers the ground. */
    static final float FRESH = 0.55f;

    /** The volcanic rock of the pipeline's own world, as {@link BiomeClassifier#province} takes it of the game's. */
    static Volcanism.Field lava(PlanetMap pm) {
        return pm == null ? Volcanism.endless() : Volcanism.field();
    }

    /**
     * The share of each 60 m cell's ground that is rock, into {@code hold}, and how far (cells) it wears back over the
     * whole run, into {@code wear}; the same for the sea cells beside it, where the edge of the sand field reaches.
     */
    private static void rock(float[] z, float[] d0, boolean[] cliff, Wear rate, float[] hold, float[] wear) {
        final int n = M, nn = n * n;
        boolean[] ask = new boolean[(n / 4 + 1) * (n / 4 + 1)];
        for (int r = 0; r < n; r++)
            for (int c = 0; c < n; c++) {
                int x = r * n + c;
                if (z[x] <= 0f) continue;
                float hi = 0f, lo = Float.MAX_VALUE, by = 0f;
                for (int dr = -2; dr <= 2; dr++)
                    for (int dc = -2; dc <= 2; dc++) {
                        int rr = Math.min(n - 1, Math.max(0, r + dr)), cc = Math.min(n - 1, Math.max(0, c + dc));
                        float v = Math.max(0f, z[rr * n + cc]);
                        hi = Math.max(hi, v);
                        lo = Math.min(lo, v);
                        if (Math.abs(dr) < 2 && Math.abs(dc) < 2) by = Math.max(by, v);
                    }
                if (cliff[x] || z[x] >= 12f || hi - lo >= 30f) hold[x] = 1f;
                else {
                    // a cell at the foot of rising ground is that ground's rock too
                    hold[x] = sm(LOOSE_LO, LOOSE_HI, by);
                    if (hold[x] > 0f && d0[x] < REACH) {
                        wear[x] = -1f;
                        ask[(r >> 2) * (n / 4 + 1) + (c >> 2)] = true;
                    }
                }
            }
        for (int r = 0; r < n; r += 4)
            for (int c = 0; c < n; c += 4) {
                if (!ask[(r >> 2) * (n / 4 + 1) + (c >> 2)]) continue;
                float w = rate.at(r + 2, c + 2) / 60f;
                for (int a = r; a < Math.min(n, r + 4); a++)
                    for (int b = c; b < Math.min(n, c + 4); b++) if (wear[a * n + b] < 0f) wear[a * n + b] = w;
            }
        // islands: pieces of land that lie whole in the window and are short
        boolean[] seen = new boolean[nn];
        int[] q = new int[nn];
        for (int s = 0; s < nn; s++) {
            if (seen[s] || !(d0[s] > 0f)) continue;
            int head = 0, tail = 0, r0 = n, r1 = 0, c0 = n, c1 = 0;
            q[tail++] = s;
            seen[s] = true;
            while (head < tail) {
                int x = q[head++], r = x / n, c = x - r * n;
                r0 = Math.min(r0, r);
                r1 = Math.max(r1, r);
                c0 = Math.min(c0, c);
                c1 = Math.max(c1, c);
                for (int a = Math.max(0, r - 1); a <= Math.min(n - 1, r + 1); a++)
                    for (int b = Math.max(0, c - 1); b <= Math.min(n - 1, c + 1); b++) {
                        int y = a * n + b;
                        if (!seen[y] && d0[y] > 0f) {
                            seen[y] = true;
                            q[tail++] = y;
                        }
                    }
            }
            if (r0 == 0 || c0 == 0 || r1 == n - 1 || c1 == n - 1 || Math.max(r1 - r0, c1 - c0) + 1 > ISLE_M / 60f) continue;
            for (int k = 0; k < tail; k++) {
                hold[q[k]] = 1f;
                wear[q[k]] = 0f;
            }
        }
        for (int pass = 0; pass < 3; pass++) {
            float[] h = hold.clone();
            for (int r = 1; r < n - 1; r++)
                for (int c = 1; c < n - 1; c++) {
                    int x = r * n + c;
                    if (d0[x] > 0f || d0[x] < -4f || h[x] > 0f) continue;
                    for (int a = x - n; a <= x + n; a += n)
                        for (int y = a - 1; y <= a + 1; y++)
                            if (h[y] > hold[x]) {
                                hold[x] = h[y];
                                wear[x] = wear[y];
                            }
                }
        }
    }

    // ------------------------------------------------------------------ the model

    /**
     * The elevation change on the N x N window {@code zf} (30 m pixels), or null when nothing moved.
     *
     * @param energy wave energy by direction on the lattice (see {@link #waveEnergy})
     * @param cliff  60 m cells that never give sand (planet cliffs)
     * @param rate   how far the rock wears back
     */
    static float[] core(float[] zf, float[] energy, boolean[] cliff, Wear rate) {
        final int n = M, nn = n * n;
        float[] z = new float[nn];
        for (int r = 0; r < n; r++)
            for (int c = 0; c < n; c++) {
                int f = 2 * r * N + 2 * c;
                z[r * n + c] = 0.25f * (zf[f] + zf[f + 1] + zf[f + N] + zf[f + N + 1]);
            }
        float[] d0 = distance(z, n, REACH + 10f);
        float[] F0 = new float[nn], iD = new float[nn];
        for (int x = 0; x < nn; x++) {
            F0[x] = 1f / (1f + (float) Math.exp(-d0[x] / EPS));
            iD[x] = SHOREFACE / Math.max(SHOREFACE, -z[x]);
        }
        float[] hold = new float[nn], wear = new float[nn];
        rock(z, d0, cliff, rate, hold, wear);
        for (int x = 0; x < nn; x++) hold[x] *= F0[x];
        float[] F = F0.clone();
        boolean moved = evolve(F, hold, wear, iD, d0, energy);
        if (!moved) return null;
        float[] d = ground(zf, F0, F);
        if (d != null) fillPools(zf, d);
        return d;
    }

    /**
     * Small shallow pools (at most {@link #POOL_M} long, {@link #POOL_D} deep) shut off from the sea, as behind a beach
     * that has closed a little inlet, silt up to {@link #POOL_H} above it. Left below sea level they would get a ring of
     * beach of their own.
     */
    private static void fillPools(float[] zf, float[] d) {
        final int nn = N * N, most = Math.round(POOL_M / 30f);
        boolean[] seen = new boolean[nn];
        int[] q = new int[nn];
        for (int s = 0; s < nn; s++) {
            if (seen[s] || zf[s] + d[s] > 0f) continue;
            int head = 0, tail = 0, r0 = N, r1 = 0, c0 = N, c1 = 0;
            float low = 0f;
            q[tail++] = s;
            seen[s] = true;
            while (head < tail) {
                int x = q[head++], r = x / N, c = x - r * N;
                low = Math.min(low, zf[x] + d[x]);
                r0 = Math.min(r0, r);
                r1 = Math.max(r1, r);
                c0 = Math.min(c0, c);
                c1 = Math.max(c1, c);
                for (int a = Math.max(0, r - 1); a <= Math.min(N - 1, r + 1); a++)
                    for (int b = Math.max(0, c - 1); b <= Math.min(N - 1, c + 1); b++) {
                        int y = a * N + b;
                        if (!seen[y] && zf[y] + d[y] <= 0f) {
                            seen[y] = true;
                            q[tail++] = y;
                        }
                    }
            }
            if (r0 == 0 || c0 == 0 || r1 == N - 1 || c1 == N - 1 || Math.max(r1 - r0, c1 - c0) + 1 > most || low < -POOL_D) continue;
            for (int k = 0; k < tail; k++) d[q[k]] = POOL_H - zf[q[k]];
        }
    }

    /**
     * Runs the one-line model on the sand field {@code F}; false when no wave reaches a shore.
     *
     * @param rock the part of {@code F} that is rock; it goes over into sand as its face, where F falls from 1 to 0,
     *             wears back by {@code wear} cells over the run under full waves
     */
    private static boolean evolve(float[] F, float[] rock, float[] wear, float[] iD, float[] d0, float[] energy) {
        final int n = M, nn = n * n;
        float g1 = (float) Math.exp(-0.5 / (SIG * SIG)), g2 = (float) Math.exp(-2.0 / (SIG * SIG)), g0 = 1f / (1 + 2 * g1 + 2 * g2);
        g1 *= g0;
        g2 *= g0;
        float[] T = new float[nn], Fs = new float[nn], jx = new float[nn], jz = new float[nn], px = new float[nn],
                pz = new float[nn], fx = new float[nn], fz = new float[nn], give = new float[nn], take = new float[nn];
        // transport of the shore cells, linear in the turn of the shore since the last shadow update
        float[] q0 = new float[nn], q1 = new float[nn], nx0 = new float[nn], nz0 = new float[nn], gam = new float[nn];
        boolean[] on = new boolean[nn];
        int[] act = new int[nn];
        int m = 0;
        boolean any = false;
        for (int s = 0; s < STEPS; s++) {
            boolean refresh = s % EVERY == 0;
            if (refresh) {
                for (int i = 0; i < m; i++) {
                    int x = act[i];
                    on[x] = false;
                    jx[x] = jz[x] = px[x] = pz[x] = fx[x] = fz[x] = gam[x] = q0[x] = q1[x] = 0f;
                }
                for (int r = 5; r < n - 5; r++)
                    for (int c = 5; c < n - 5; c++) {
                        int x = r * n + c;
                        if (F[x] < 0.02f || F[x] > 0.98f) continue;
                        for (int a = x - 3 * n; a <= x + 3 * n; a += n)
                            for (int y = a - 3; y <= a + 3; y++) if (Math.abs(d0[y]) < REACH) on[y] = true;
                    }
                m = 0;
                for (int x = 0; x < nn; x++) if (on[x]) act[m++] = x;
                if (m == 0) return any;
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
                give[x] = 0f;
                take[x] = 0f;
                fx[x] = 0f;
                fz[x] = 0f;
                float gx = 0.5f * (Fs[x + 1] - Fs[x - 1]), gz = 0.5f * (Fs[x + n] - Fs[x - n]);
                float g = (float) Math.sqrt(gx * gx + gz * gz) + 1e-6f;
                gx /= g;
                gz /= g;
                if (refresh) {
                    if (w >= 0.01f) waves(x, -gx, -gz, F, energy, q0, q1, gam);
                    nx0[x] = -gx;
                    nz0[x] = -gz;
                    any |= gam[x] > 1e-4f;
                }
                // the turn of the seaward normal since the update (its sine), then the transport towards -t, t = +90 deg of n
                float turn = nx0[x] * -gz + nz0[x] * gx;
                float q = (q0[x] + q1[x] * Math.max(-0.5f, Math.min(0.5f, turn))) * w / EPS;
                jx[x] = -q * gz;
                jz[x] = q * gx;
                px[x] = w * gx;
                pz[x] = w * gz;
            }
            // fluxes between cells: the sand along the shore, and the term that keeps the shore's profile
            for (int i = 0; i < m; i++) {
                int x = act[i];
                int y = x + 1;
                if (on[y]) {
                    float v = C * 0.5f * (jx[x] + jx[y]) - 0.5f * (gam[x] + gam[y]) * (EPS * (F[y] - F[x]) - 0.5f * (px[x] + px[y]));
                    fx[x] = v;
                    if (v > 0f) { give[x] += v; take[y] += v; } else { give[y] -= v; take[x] -= v; }
                }
                y = x + n;
                if (on[y]) {
                    float v = C * 0.5f * (jz[x] + jz[y]) - 0.5f * (gam[x] + gam[y]) * (EPS * (F[y] - F[x]) - 0.5f * (pz[x] + pz[y]));
                    fz[x] = v;
                    if (v > 0f) { give[x] += v; take[y] += v; } else { give[y] -= v; take[x] -= v; }
                }
            }
            // no cell gives more sand than it has loose, nor takes more than it holds
            for (int i = 0; i < m; i++) {
                int x = act[i];
                if (rock[x] > 0f) rock[x] = Math.max(0f, rock[x] - wear[x] / STEPS * Math.max(0f, F[x] * (1f - F[x])) / EPS * gam[x] / GAM);
                float loose = F[x] - rock[x], room = 1f - F[x], a = give[x] * iD[x], b = take[x] * iD[x];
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
        return any;
    }

    /** Transport (and its change with the shore's turn) of a shore cell from the waves that reach it now. */
    private static void waves(int x, float nx, float nz, float[] F, float[] energy, float[] q0, float[] q1, float[] gam) {
        final int n = M;
        int r = x / n, c = x - r * n;
        // the lattice point is a latent cell's centre: 4 model cells apart, half a cell in, one ring out
        float u = (r + 0.5f) / 4f - 0.5f + 1f, v = (c + 0.5f) / 4f - 0.5f + 1f;
        int a = (int) u, b = (int) v;
        float fu = u - a, fv = v - b;
        int o = a * LN + b;
        double th = Math.atan2(nz, nx) / (2 * Math.PI);
        float sum = 0f, q = 0f, dq = 0f;
        for (int k = 0; k < ND; k++) {
            int e0 = k * LN * LN + o;
            float e = (energy[e0] * (1 - fv) + energy[e0 + 1] * fv) * (1 - fu) + (energy[e0 + LN] * (1 - fv) + energy[e0 + LN + 1] * fv) * fu;
            if (e < 1e-4f) continue;
            float dx = DX[k], dz = DZ[k];
            boolean shadow = false;
            for (int s = 3; s <= SHADOW; s++) {
                int rr = r + Math.round(dz * s), cc = c + Math.round(dx * s);
                if (rr < 0 || cc < 0 || rr >= n || cc >= n) break;
                if (F[rr * n + cc] > 0.5f) { shadow = true; break; }
            }
            if (shadow) continue;
            sum += e;
            double t = (double) k / ND - th;
            int i = (int) ((t - Math.floor(t)) * 1024) & 1023;
            q += e * QT[i];
            dq -= e * DQT[i];
        }
        q0[x] = q;
        q1[x] = dq;
        gam[x] = GAM * Math.min(1f, 4f * sum);
    }

    // ------------------------------------------------------------------ the ground

    /** Elevation (m) of the equilibrium beach at {@code d} metres landward (+) or seaward (-) of the shoreline. */
    static float profile(float d) {
        if (d >= 0f) return 1.6f * (1f - (float) Math.exp(-d / 45f));
        float s = -d;
        return -0.1f * (float) Math.pow(Math.min(s, 1000f), 2.0 / 3) - 0.04f * Math.max(0f, s - 1000f);
    }

    /** The change of the 30 m ground between the shorelines (middle values) of F0 and F. */
    private static float[] ground(float[] zf, float[] F0, float[] F) {
        float[] a = shore(F0), b = shore(F), flat = null;
        float[] near = new float[N * N], far = new float[N * N];
        boolean any = false;
        for (int q = 0; q < N * N; q++) {
            if (a[q] == b[q]) continue;
            // distance to the nearer of the two shorelines; none between them
            float m = a[q] > 0f == b[q] > 0f ? Math.min(Math.abs(a[q]), Math.abs(b[q])) : 0f;
            float in = 1f - sm(45f, 150f, m);
            near[q] = sm(6f, 50f, Math.abs(b[q] - a[q])) * in;
            any |= near[q] > 0f;
            if (flat == null && near[q] > 0f && b[q] < a[q] && b[q] < 0f) flat = flatness(zf, a, b);
            if (a[q] < 0f && b[q] < 0f && in < 1f) far[q] = (profile(b[q]) - profile(a[q])) * (1f - in) * (1f - sm(500f, 1100f, m));
        }
        if (!any) return null;
        far = BarrierIslands.blur(far, N, 3f, 9);
        float[] d = new float[N * N];
        for (int q = 0; q < N * N; q++) {
            float z = zf[q], g = z;
            if (near[q] > 0f) {
                float p = profile(b[q]);
                float t = b[q] > a[q] ? Math.max(z, p) : Math.min(z, b[q] < 0f ? p * flat[(q / N >> 1) * M + (q % N >> 1)] : p + 0.15f * b[q]);
                g += near[q] * (t - z);
            }
            // offshore the floor keeps its own shape and moves with the shore
            if (z < 0f && b[q] < 0f && Math.abs(far[q]) > 1e-3f)
                g = Math.min(g + far[q] * (far[q] < 0f && flat != null ? flat[(q / N >> 1) * M + (q % N >> 1)] : 1f) * (1f - near[q]), Math.max(g, -0.2f));
            d[q] = g - z;
        }
        return d;
    }

    /**
     * How deep the floor off this shore is as a share (at most 1) of the equilibrium profile, on the 60 m cells: the
     * mean over the floor within a kilometre of shores that stayed. A shelf flatter than the profile keeps its depth
     * where land is cut away, instead of a hollow in the shape of what was there.
     */
    private static float[] flatness(float[] zf, float[] a, float[] b) {
        float[] num = new float[M * M], den = new float[M * M];
        for (int r = 0; r < M; r++)
            for (int c = 0; c < M; c++) {
                int q = 2 * r * N + 2 * c;
                if (a[q] > -30f || a[q] < -900f || Math.abs(a[q] - b[q]) > 15f) continue;
                den[r * M + c] = -profile(a[q]);
                num[r * M + c] = Math.min(Math.max(0f, -zf[q]), den[r * M + c]);
            }
        num = BarrierIslands.blur(num, M, 7f, 18);
        den = BarrierIslands.blur(den, M, 7f, 18);
        for (int x = 0; x < M * M; x++) num[x] = den[x] > 1e-3f ? Math.max(0.05f, num[x] / den[x]) : 1f;
        return num;
    }

    /** Signed distance (m, landward positive) of every 30 m pixel to the middle value of a 60 m sand field. */
    private static float[] shore(float[] F) {
        final int n = M;
        float[] s = new float[N * N];
        for (int i = 0; i < N; i++) {
            int r = i >> 1;
            float[] wr = CUBIC[i & 1];
            for (int j = 0; j < N; j++) {
                int c = j >> 1;
                float[] wc = CUBIC[j & 1];
                float v = 0f;
                for (int k = 0; k < 4; k++) {
                    int rr = Math.max(0, Math.min(n - 1, r - 2 + (i & 1) + k)) * n;
                    float h = 0f;
                    for (int l = 0; l < 4; l++) h += wc[l] * F[rr + Math.max(0, Math.min(n - 1, c - 2 + (j & 1) + l))];
                    v += wr[k] * h;
                }
                s[i * N + j] = v - 0.5f;
            }
        }
        float[] d = distance(s, N, 40f);
        for (int q = 0; q < d.length; q++) d[q] *= 30f;
        return d;
    }

    /** Catmull-Rom weights at 3/4 (even pixels, from two cells back) and 1/4 (odd pixels, from one cell back) of a cell. */
    private static final float[][] CUBIC = {cubic(0.75f), cubic(0.25f)};

    private static float[] cubic(float t) {
        float t2 = t * t, t3 = t2 * t;
        return new float[]{0.5f * (-t3 + 2 * t2 - t), 0.5f * (3 * t3 - 5 * t2 + 2), 0.5f * (-3 * t3 + 4 * t2 + t), 0.5f * (t3 - t2)};
    }

    /**
     * Signed distance (cells, positive where {@code s > 0}) to the zero line of {@code s} on an n x n grid, at most
     * {@code cap}: the crossing between neighbours by linear interpolation, then four fast sweeps (Zhao 2005).
     */
    static float[] distance(float[] s, int n, float cap) {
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
        for (int sw = 0; sw < 4; sw++) {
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
