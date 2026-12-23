package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Barrier islands, lagoons and tidal inlets on gentle sandy coasts of the model's 30 m ground, after BRIE, the
 * Barrier-Inlet-Environment model of Nienhuis and Lorenzo-Trueba (2019, Geoscientific Model Development 12, 4013;
 * ported in {@link Brie}). BRIE is one-dimensional along the shore; this pass maps its equilibrium onto the
 * two-dimensional coast of the world.
 *
 * <h2>Where</h2>
 * The background is the model's low-frequency ground (one value per 240 m latent cell, smoothed over about
 * 500 m): its slope {@code beta} is BRIE's background cross-shore slope. A barrier forms where
 * <ul>
 *   <li>the shelf is gentle: the lagoon BRIE's geometry puts behind the barrier is at least ~300 m wide (on steep
 *   shelves the barrier welds to the mainland and stays a beach);</li>
 *   <li>waves dominate: wave height {@code H} (the latitude band of the wave climate, less on sheltered seas) of at
 *   least ~0.4 m and a micro- to meso-tidal range (tide amplitude below ~1.2 m; a smooth regional field);</li>
 *   <li>the coast is low and soft: a plain behind the lagoon, no high ground at the shore, no cliffed coast of a planet world, no
 *   sea-level temperature below ~4 degC (sea ice), and no delta-building river within ~10 km.</li>
 * </ul>
 *
 * <h2>Cross-shore geometry (BRIE, Lorenzo-Trueba and Ashton 2014)</h2>
 * The shoreface reaches the toe depth {@code d_sf = 8.9 H} (Hallermeier) at the equilibrium slope {@code s_sf}
 * (Ortiz and Ashton 2016), and its toe sits on the background, so the ocean shoreline of the barrier lies where the
 * background is {@code D = d_sf (1 - beta / s_sf)} deep, exactly as in BRIE's initial and equilibrium state. Seaward
 * of it the shoreface is built up to the straight equilibrium profile; the barrier is the BRIE barrier of the
 * equilibrium width and height for the local {@code H}, tide and {@code beta}; behind it the lagoon floor is no deeper
 * than BRIE's back-barrier depth (3 m), and half its width is marsh (BRIE's marsh cover): a platform behind the
 * barrier and a fringe along the mainland, cut by tidal creeks that branch
 * and wind like a drainage tree ({@link #creeks}).
 *
 * <h2>Inlets</h2>
 * The full BRIE model, run to equilibrium (1000 years) over a table of wave height, tide amplitude and background
 * slope ({@link #TABLE}), gives the number of open inlets per 100 km, their cross-section, the barrier width and
 * height, and the widening of the barrier updrift of an inlet by the flood-tidal deltas it left behind while
 * migrating. In 2-D, as in BRIE, inlets open at the narrowest place of the barrier at least half the minimum inlet
 * spacing ({@code Jmin / 2}) from other inlets: an inlet is a point of the barrier line whose barrier volume (width
 * times height plus inlet depth) is the least within that distance; where BRIE keeps fewer inlets open (small tides,
 * narrow lagoons: the Escoffier closure), each is kept with the probability of the table's count over the saturated
 * count. Each inlet has BRIE's equilibrium cross-section ({@code w_i = sqrt(a_i) / sqrt(0.005)}), a flood-tidal
 * delta of BRIE's volume ({@code (x_b - x_s + w_b,crit) w_i d_b}, at most Johnson's limit) as a shoal in the lagoon,
 * and the updrift drumstick widening.
 *
 * <h2>Seams and cost</h2>
 * Everything is a pure function of world position and the seed: the fields are computed per region of 32 latent
 * cells (256 px, one coarse cell) from the low-frequency ground of the region and a margin of {@link #K} cells
 * (cached by the pipeline, so it is never inferred twice; near the region's own tiles it is already made), the inlets of a
 * region are those of every barrier point within reach, decided from points within {@link #R_SEL_M} of them, all
 * inside the margin; pixels read the fields by a cubic B-spline. Noises are read on the planet's cylinder on planet
 * worlds, so the wrap stays seamless. Regions whose coarse ground has no shallow coast are skipped, and the river
 * network (for the delta test) is only consulted where a barrier is otherwise possible.
 */
final class BarrierIslands {
    private BarrierIslands() {
    }

    // ---- BRIE parameters (the model's defaults)
    static final double T_WAVE = 10, W_B_CRIT = 200, BB_DEPTH = 3, JMIN = 10_000, OMEGA = 1.4e-4, MARSH = 0.5, GRAIN = 2e-4;
    /** Offshore wave height (m) of the open-ocean westerlies (BRIE's default), scaled by band and shelter. */
    static final double H0 = 1.0;

    static final float PX = 30f;
    static final int LC = 8;
    /** Latent cells per region, B-spline ring, computation margin (latent cells). */
    static final int RC = 32, RING = 3, K = RING + 48;
    /** Validity lost to smoothing at the window edge (cells), reach of an inlet's changes (cells). */
    static final int VALID = 26, INF = 8;
    /** Exclusion radius of the inlet rule (m): Jmin / 2 shrunk to what the saturated BRIE spacing calls for (see calibrate). */
    static final double R_SEL_M = 3000;
    /** BRIE's saturated count of inlets per 100 km (Jmin = 10 km). */
    static final double N_SAT = 17.0;

    /**
     * Equilibrium of the full BRIE model ({@link Brie}, 1000 years, 100 km of coast, defaults otherwise) by wave height
     * {@code H} (0.5, 0.75, 1, 1.25 m), tide amplitude {@code a0} (0.25 .. 1.25 m) and background slope {@code beta}
     * (0.001, 0.002, 0.004, 0.008): {open inlets per 100 km, mean inlet cross-section m^2, mean barrier width m,
     * mean barrier height m, mean width over 1 km updrift of an inlet m}, averaged over the last 500 years.
     * Regenerated by the {@code BrieTable} tool.
     */
    static final double[] TH = {0.5, 0.75, 1.0, 1.25}, TA = {0.25, 0.5, 0.75, 1.0, 1.25}, TB = {0.001, 0.002, 0.004, 0.008};
    static final float[][] TABLE = TableData.ROWS;

    static final LongAdder NANOS = new LongAdder(), RUNS = new LongAdder(), APPLY_NANOS = new LongAdder(),
            LOW_NANOS = new LongAdder(), CELL_NANOS = new LongAdder(), CLIM_NANOS = new LongAdder(),
            HYDRO_NANOS = new LongAdder();

    static boolean on() {
        return com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.barrierIslands();
    }

    // ------------------------------------------------------------------ regions

    record Inlet(double i, double j, double ni, double nj, double wi, double di, double rf, double ui, double uj,
                 double dw, double back) {
    }

    /** Fields of one region on (RC + 2 RING)^2 latent cells, from latent (li0, lj0). */
    static final class Region {
        final int li0, lj0, n;
        final float[] phi, s, ls, h, wm, hb, wl, dw;
        /** How sheltered from waves the water is, 0-1 ({@link BarrierIslands#shelter}). */
        float[] sh;
        final Inlet[] inlets;
        /** The tidal creeks' nodes ({@link BarrierIslands#creeks}), or null. */
        float[][] creeks;

        Region(int li0, int lj0, int n, float[] phi, float[] s, float[] ls, float[] h, float[] wm, float[] hb, float[] wl,
               float[] dw, Inlet[] inlets) {
            this.li0 = li0;
            this.lj0 = lj0;
            this.n = n;
            this.phi = phi;
            this.s = s;
            this.ls = ls;
            this.h = h;
            this.wm = wm;
            this.hb = hb;
            this.wl = wl;
            this.dw = dw;
            this.inlets = inlets;
        }
    }

    private static final Region EMPTY = new Region(0, 0, 0, null, null, null, null, null, null, null, null, new Inlet[0]);

    private record Key(long seed, int continents, boolean planet, int ri, int rj) {
    }

    private static final Map<Key, Region> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Region> e) {
            return size() > 96;
        }
    };

    private static Region region(WorldPipeline p, int ri, int rj) {
        Key k = new Key(p.glacialSeed(), p.glacialContinents(), p.planet() != null, ri, rj);
        synchronized (CACHE) {
            Region r = CACHE.get(k);
            if (r != null) return r;
        }
        long t = System.nanoTime();
        Region r = compute(p, ri, rj);
        NANOS.add(System.nanoTime() - t);
        RUNS.increment();
        synchronized (CACHE) {
            CACHE.put(k, r);
        }
        return r;
    }

    // ------------------------------------------------------------------ apply

    /** Builds the barriers, lagoons and inlets into {@code flat}, the elevation of native rows i1..i2, columns j1..j2. */
    static float[] apply(WorldPipeline p, int i1, int j1, int i2, int j2, float[] flat) {
        return apply(p, i1, j1, i2, j2, flat, null);
    }

    /** As {@link #apply}, also writing each pixel's zone ({@code Z_*}) into {@code zones} when not null. */
    static float[] apply(WorldPipeline p, int i1, int j1, int i2, int j2, float[] flat, byte[] zones) {
        int W = j2 - j1;
        int span = RC * LC;
        int ri0 = Math.floorDiv(i1, span), ri1 = Math.floorDiv(i2 - 1, span);
        int rj0 = Math.floorDiv(j1, span), rj1 = Math.floorDiv(j2 - 1, span);
        long t = System.nanoTime();
        boolean planet = p.planet() != null;
        long seed = p.glacialSeed();
        for (int ri = ri0; ri <= ri1; ri++)
            for (int rj = rj0; rj <= rj1; rj++) {
                Region g = region(p, ri, rj);
                if (g == EMPTY) continue;
                int r0 = Math.max(i1, ri * span), r1 = Math.min(i2, (ri + 1) * span);
                int c0 = Math.max(j1, rj * span), c1 = Math.min(j2, (rj + 1) * span);
                Px px = new Px();
                for (int r = r0; r < r1; r++)
                    for (int c = c0; c < c1; c++) {
                        int q = (r - i1) * W + (c - j1);
                        flat[q] = pixel(g, r, c, flat[q], px, planet, seed);
                        if (zones != null) zones[q] = (byte) LAST_ZONE.get()[0];
                    }
            }
        APPLY_NANOS.add(System.nanoTime() - t);
        return flat;
    }

    /** Scratch of one pixel's interpolation. */
    static final class Px {
        final float[] w = new float[4], v = new float[4], d = new float[4], e = new float[4];
        float phi, dphiI, dphiJ, s, ls, h, wm, hb, wl, dw, sh;
    }

    /** What the pass does to one pixel (also used by the tools): zone codes. */
    static final int Z_NONE = 0, Z_SHOREFACE = 1, Z_BARRIER = 2, Z_BACK = 3, Z_MARSH = 4, Z_LAGOON = 5, Z_INLET = 6,
            Z_FLOOD = 7, Z_CREEK = 8;
    static final ThreadLocal<int[]> LAST_ZONE = ThreadLocal.withInitial(() -> new int[1]);

    private static void bspline(float f, float[] w, float[] d) {
        float g = 1 - f, f2 = f * f, f3 = f2 * f;
        w[0] = g * g * g / 6f;
        w[1] = (3 * f3 - 6 * f2 + 4) / 6f;
        w[2] = (-3 * f3 + 3 * f2 + 3 * f + 1) / 6f;
        w[3] = f3 / 6f;
        d[0] = -g * g / 2f;
        d[1] = (3 * f2 - 4 * f) / 2f;
        d[2] = (-3 * f2 + 2 * f + 1) / 2f;
        d[3] = f2 / 2f;
    }

    /** Interpolates the region's fields at native pixel centre (r, c); false when outside the barrier zone. */
    static boolean sample(Region g, double r, double c, Px x) {
        double u = (r + 0.5) / LC - 0.5 - g.li0, v = (c + 0.5) / LC - 0.5 - g.lj0;
        int ku = (int) Math.floor(u), kv = (int) Math.floor(v);
        float fu = (float) (u - ku), fv = (float) (v - kv);
        float[] wu = new float[4], du = new float[4];
        bspline(fu, wu, du);
        bspline(fv, x.w, x.d);
        int n = g.n;
        float s = 0f;
        for (int a = 0; a < 4; a++) {
            int row = (ku - 1 + a) * n + kv - 1;
            float rs = 0f;
            for (int b = 0; b < 4; b++) rs += x.w[b] * g.s[row + b];
            s += wu[a] * rs;
        }
        x.s = s;
        if (s < 0.45f) return false;
        float phi = 0f, pi = 0f, pj = 0f, ls = 0f, h = 0f, wm = 0f, hb = 0f, wl = 0f, dw = 0f, sh = 0f;
        for (int a = 0; a < 4; a++) {
            int row = (ku - 1 + a) * n + kv - 1;
            float rp = 0f, rpd = 0f, rl = 0f, rh = 0f, rw = 0f, rb = 0f, rwl = 0f, rdw = 0f, rsh = 0f;
            for (int b = 0; b < 4; b++) {
                float wb = x.w[b];
                float ph = g.phi[row + b];
                rp += wb * ph;
                rpd += x.d[b] * ph;
                rl += wb * g.ls[row + b];
                rh += wb * g.h[row + b];
                rw += wb * g.wm[row + b];
                rb += wb * g.hb[row + b];
                rwl += wb * g.wl[row + b];
                rdw += wb * g.dw[row + b];
                rsh += wb * g.sh[row + b];
            }
            phi += wu[a] * rp;
            pi += du[a] * rp;
            pj += wu[a] * rpd;
            ls += wu[a] * rl;
            h += wu[a] * rh;
            wm += wu[a] * rw;
            hb += wu[a] * rb;
            wl += wu[a] * rwl;
            dw += wu[a] * rdw;
            sh += wu[a] * rsh;
        }
        x.phi = phi;
        x.dphiI = pi / (LC * PX);
        x.dphiJ = pj / (LC * PX);
        x.ls = ls;
        x.h = h;
        x.wm = wm;
        x.hb = hb;
        x.wl = wl;
        x.dw = dw;
        x.sh = sh;
        return true;
    }

    private static float sm(float e0, float e1, float x) {
        float t = Math.max(0f, Math.min(1f, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** Width (m) of the overwash apron behind the island. */
    private static final float BACK = 120f;

    /** Width (m) of the island without the drumstick at its inlets; it narrows to a point at the ends of a chain. */
    private static float width(Px x, double[] pos, float wS, long seed) {
        return x.wm * (1f + 0.15f * noise(N_WIDTH, pos, 1600, seed)) * (1f + 0.25f * noise(N_SEL, pos, 1100, seed))
                * (0.15f + 0.85f * (float) Math.sqrt(wS));
    }

    /** The new elevation of native pixel (r, c), whose elevation so far is {@code z}. */
    static float pixel(Region g, int r, int c, float z, Px x, boolean planet, long seed) {
        int[] zone = LAST_ZONE.get();
        zone[0] = Z_NONE;
        if (!sample(g, r, c, x)) return z;
        float wS = sm(0.5f, 0.75f, x.s);
        if (wS <= 0f) return z;
        float gl = (float) Math.hypot(x.dphiI, x.dphiJ);
        gl = Math.max(gl, 4e-4f);
        float sd = x.phi / gl;                                // metres seaward of the ocean shoreline
        float ni = x.dphiI / gl, nj = x.dphiJ / gl;           // seaward normal
        double H = x.h;
        float dsf = (float) Brie.shorefaceDepth(H), ssf = (float) Brie.shorefaceSlopeEq(H, T_WAVE, GRAIN);
        float lsf = dsf / ssf;
        if (sd > lsf + 30f) return z;
        float wl = Math.max(0f, x.wl);
        if (sd < -(x.wm * 2.5f + 1500f + 1.8f * wl)) return z;
        double[] pos = noisePos(r + 0.5, c + 0.5, planet);
        // barrier width: BRIE's mean, a little alongshore variation, the drumstick updrift of inlets
        float width = width(x, pos, wS, seed);
        float hb = x.hb * wS;
        Inlet near = null;
        float inletA = Float.MAX_VALUE, cut = 0f;
        for (Inlet in : g.inlets) {
            double di = r + 0.5 - in.i, dj = c + 0.5 - in.j;
            if (Math.abs(di) > 2500 / PX || Math.abs(dj) > 2500 / PX) continue;
            double a = (di * in.nj - dj * in.ni) * PX;        // alongshore offset (m), along (nj, -ni)
            double up = (di * in.ui + dj * in.uj) * PX;       // towards updrift (m)
            double cr = (di * in.ni + dj * in.nj) * PX;       // seaward (m)
            if (up > in.wi / 2 && Math.abs(cr) < 1500) width += (float) (in.dw * Math.exp(-(up - in.wi / 2) / 650.0));
            if (Math.abs(a) < Math.abs(inletA)) {
                inletA = (float) a;
                near = in;
            }
        }
        final float back = BACK;
        float out;
        if (sd >= 0f) {
            // the shoreface: built up to BRIE's straight equilibrium profile
            float zsf = -Math.min(dsf, sd * ssf);
            out = z + wS * Math.max(0f, zsf - z);
            zone[0] = Z_SHOREFACE;
        } else if (sd >= -width) {
            // the barrier: BRIE's height, a short beach face and a back slope (the beach itself is CoastStep's)
            float u = -sd;
            float rise = sm(0f, 40f, u), fall = 1f - 0.5f * sm(width - 60f, width, u);
            float zb = hb * rise * fall;
            out = z + Math.max(0f, zb - z);
            zone[0] = Z_BARRIER;
        } else if (sd >= -width - back) {
            // overwash apron: down to the marsh that has grown onto it, or to the lagoon floor
            float t = (-sd - width) / back;
            float foot = -(float) BB_DEPTH * 0.6f * wS;
            foot += sm(-60f, 0f, marshInner(x, gl, 0f, z, pos, seed)) * (MARSH_Z - foot);
            float zb = (0.5f * hb) * (1 - t) + foot * t;
            out = z + Math.max(0f, zb - z);
            zone[0] = Z_BACK;
        } else {
            if (z >= 0f) return z;                            // the mainland
            if (x.phi >= 0f) return z;
            // the lagoon: no deeper than BRIE's back-barrier depth; marsh behind the barrier and along the mainland
            float u = -sd - width - back;
            float lagoonEdge = 1f - sm(1.3f * wl + 300f, 1.8f * wl + 1500f, u);
            if (lagoonEdge <= 0f) return z;
            float wgt = wS * lagoonEdge;
            if (marshInner(x, gl, u, z, pos, seed) > 0f) {
                float k = g.creeks == null ? 0f : creek(g, r + 0.5, c + 0.5, pos, seed);
                float floor = MARSH_Z + k * (CREEK_Z - MARSH_Z);
                zone[0] = k > 0.5f ? Z_CREEK : Z_MARSH;
                out = z + wgt * (k > 0f ? floor - z : Math.max(0f, floor - z));
            } else {
                zone[0] = Z_LAGOON;
                out = z + wgt * Math.max(0f, -(float) BB_DEPTH - z);
            }
        }
        // flood-tidal delta: a sand shoal in the lagoon behind the inlet
        if (near != null && sd < -width * 0.5f) {
            double bi = near.i - near.ni * (near.back / PX), bj = near.j - near.nj * (near.back / PX);
            double di = (r + 0.5 - bi) * PX, dj = (c + 0.5 - bj) * PX;
            double dd = Math.hypot(di, dj), land = -(di * near.ni + dj * near.nj);
            if (dd < near.rf && land > -60) {
                float lobe = (float) (1 - dd / near.rf);
                float k = Math.abs(noise(N_CREEK, pos, 300, seed + 3));
                float shoal = Math.abs(inletA) < near.wi * 0.22 * (1 - dd / near.rf) || k < 0.06f ? -1.5f : -0.4f;
                if (out < shoal) {
                    out = out + Math.min(1f, 3f * lobe) * (shoal - out);
                    zone[0] = Z_FLOOD;
                }
            }
        }
        // the inlet: BRIE's equilibrium cross-section cut through the barrier
        if (near != null) {
            double di = (r + 0.5 - near.i) * PX, dj = (c + 0.5 - near.j) * PX;
            double cr = di * near.ni + dj * near.nj;
            // the throat is narrowest across the barrier and flares towards the lagoon and the sea
            double mid = -0.5 * near.back, flare = (cr - mid) / (0.5 * near.back + 60);
            float half = (float) (near.wi / 2 * (1 + 0.45 * flare * flare));
            if (cr > -(near.back + 80) && cr < lsf * 0.6 && Math.abs(inletA) < half + 40f) {
                float t = 1f - sm(half - 30f, half + 40f, Math.abs(inletA));
                float depth = (float) Math.max(1.6, near.di);
                // the channel shoals towards the lagoon and the sea
                float ends = 1f - 0.5f * sm((float) near.back, (float) near.back + 80f, (float) -cr);
                float zc = -depth * ends;
                if (out > zc) {
                    out = out + t * (zc - out);
                    zone[0] = Z_INLET;
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ biomes

    /**
     * Gives the columns of a barrier island the biome of their place in its cross-section, after the general
     * classifier, which knows no barriers: beach, dunes, the flat behind them and marsh on the lagoon side (its creeks
     * too), or mangroves on frost-free coasts and bare flats on dry ones. The beach proper and the foredune stay
     * {@link CoastStep}'s, which runs afterwards. One answer per 4 x 4 blocks of the world, as biomes are stored.
     *
     * @param elev    final elevation (m) of the blocks, H x W from block row {@code i1}, column {@code j1}
     * @param climate (4, H, W): temperature, its SD x 100, precipitation (mm), its CV
     */
    static void biomes(WorldPipeline p, short[] ids, float[] elev, float[] climate, int i1, int j1, int H, int W, int scale) {
        int span = RC * LC, hw = H * W, lastI = Integer.MIN_VALUE, lastJ = 0;
        boolean planet = p.planet() != null;
        long seed = p.glacialSeed();
        Region g = EMPTY;
        Px x = new Px();
        for (int a = Math.floorDiv(i1, 4) * 4; a < i1 + H; a += 4)
            for (int b = Math.floorDiv(j1, 4) * 4; b < j1 + W; b += 4) {
                double r = (a + 2.0) / scale, c = (b + 2.0) / scale;
                int ri = Math.floorDiv((int) Math.floor(r), span), rj = Math.floorDiv((int) Math.floor(c), span);
                if (ri != lastI || rj != lastJ) {
                    g = region(p, ri, rj);
                    lastI = ri;
                    lastJ = rj;
                }
                if (g == EMPTY || !sample(g, r - 0.5, c - 0.5, x)) continue;
                float wS = sm(0.5f, 0.75f, x.s), gl = Math.max((float) Math.hypot(x.dphiI, x.dphiJ), 4e-4f), u = -x.phi / gl;
                if (wS <= 0f || u < -60f) continue;
                double[] pos = noisePos(r, c, planet);
                float width = width(x, pos, wS, seed);
                for (Inlet in : g.inlets) {
                    double di = r - in.i, dj = c - in.j, up = (di * in.ui + dj * in.uj) * PX;
                    if (Math.hypot(di, dj) < 2500 / PX && up > in.wi / 2 && Math.abs(di * in.ni + dj * in.nj) * PX < 1500)
                        width += (float) (in.dw * Math.exp(-(up - in.wi / 2) / 650.0));
                }
                int o = Math.max(0, Math.min(H - 1, a + 2 - i1)) * W + Math.max(0, Math.min(W - 1, b + 2 - j1));
                float t = climate[o], cold = t - 1.41f * climate[hw + o] / 100f, rain = climate[2 * hw + o];
                boolean wet = rain > 0.7f * (20f * Math.max(t, 0f) + 140f);
                boolean marsh = u > width + 0.3f * BACK && marshInner(x, gl, Math.max(0f, u - width - BACK), 0f, pos, seed) > 0f;
                com.github.xandergos.terraindiffusionmc.worldgen.TDBiome to;
                if (marsh) to = t >= 20f && cold > 13f && rain > 700f ? com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.MANGROVE_FOREST
                        : t >= 3f && wet ? com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.SALT_MARSH
                        : com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.TIDAL_MUDFLATS;
                else if (u > width + BACK) continue;
                else if (u < 45f) to = com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.SANDY_BEACH;
                // the flat behind the dunes lies near the water table: damp grassland where it rains enough
                else to = u > width * (0.6f + 0.15f * noise(N_MARSH, pos, 500, seed + 17)) && wet && t >= 3f && t < 20f
                        ? com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.WET_MEADOW
                        : com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.COASTAL_DUNE_FIELD;
                for (int k = Math.max(a, i1); k < Math.min(a + 4, i1 + H); k++)
                    for (int m = Math.max(b, j1); m < Math.min(b + 4, j1 + W); m++) {
                        int q = (k - i1) * W + m - j1;
                        // water keeps its sea, but for the creeks of the marsh; older, higher ground keeps its own
                        if (elev[q] >= (marsh ? CREEK_Z - 0.3f : 0f) && elev[q] < 12f) ids[q] = to.id();
                    }
            }
    }

    // ------------------------------------------------------------------ marsh and tidal creeks

    /** Elevation (m) of the marsh platform and of a creek's bed. */
    private static final float MARSH_Z = 0.3f, CREEK_Z = -1.6f;

    /**
     * How far (m) a lagoon point lies inside the marsh, negative in the open lagoon: a platform behind the barrier
     * ({@code u} metres from its back) and a fringe along the mainland where the smooth ground is shallow (islets too
     * small for the 240 m ground have none). Both need shelter from the waves, which wear an open marsh edge back.
     */
    private static float marshInner(Px x, float gl, float u, float z, double[] pos, long seed) {
        float platform = Math.min(1200f, 0.3f * Math.max(0f, x.wl)) * (0.75f + 0.5f * noise(N_MARSH, pos, 900, seed)) - u;
        float fringe = (x.ls + 0.25f * (float) BB_DEPTH * (1.1f + 0.7f * noise(N_MARSH, pos, 700, seed + 7))) / gl;
        platform = platform * sm(0.35f, 0.6f, x.sh) - 300f * (1f - sm(0.35f, 0.6f, x.sh));
        fringe = Math.min(fringe, 1500f) * sm(0.65f, 0.85f, x.sh) - 300f * (1f - sm(0.65f, 0.85f, x.sh));
        // a fringe grows only on flats, where the bay floor {@code z} lies within reach of the tide
        if (z < -1.5f - 0.7f * noise(N_MARSH, pos, 500, seed + 11)) return platform;
        return Math.max(platform, fringe);
    }

    /**
     * How sheltered from waves each water cell of a window is: the share of 16 directions in which land or a barrier
     * lies within {@link #SHELTER} cells (~3 km), a longer reach of shallow water counting a quarter and an opening of
     * the barrier line to the sea nothing; at most 0.6 (no fringe, {@link #marshInner}) beside islands and rocky
     * shores, which shed too little mud for a marsh. Cells
     * {@code a0} .. {@code a1} - 1 both ways; 0 elsewhere.
     */
    private static float[] shelter(float[] Ls, float[] phi, float[] S, float[] hard, int NW, int a0, int a1) {
        float[] sh = new float[NW * NW];
        for (int a = a0; a < a1; a++)
            for (int b = a0; b < a1; b++) {
                float sum = 0f, near = 0f;
                for (int k = 0; k < 16; k++) {
                    double ca = Math.cos(k * Math.PI / 8), sa = Math.sin(k * Math.PI / 8);
                    float v = 0.25f;
                    for (int t = 1; t <= SHELTER; t++) {
                        int q = (a + (int) Math.round(ca * t)) * NW + b + (int) Math.round(sa * t);
                        if (Ls[q] > 0f) { v = 1f; break; }
                        if (phi[q] >= 0f) { v = sm(0.5f, 0.7f, S[q]); break; }
                    }
                    sum += v;
                    for (int t = 1; t <= SHELTER; t++) {
                        int q = (a + (int) Math.round(ca * t)) * NW + b + (int) Math.round(sa * t);
                        if (Ls[q] > 0f) near += t * (1f - hard[q]);
                    }
                }
                // the share of low land around: islands and rocky shores shed too little mud for a marsh
                float land = near / (16f * SHELTER * (SHELTER + 1) / 2f);
                sh[a * NW + b] = Math.min(sum / 16f, 0.6f + 0.4f * sm(0.32f, 0.44f, land));
            }
        return sh;
    }

    private static final int SHELTER = 12;

    /** Rings of creek nodes round the region's cells: enough for the pruning below to agree between regions. */
    private static final int NODES = 5;

    /**
     * The tidal creeks of a region: one node per latent cell (240 m, jittered), each draining to the neighbour with
     * the steepest way out of the marsh, so that creeks form branching trees that empty into the lagoon and never
     * close on themselves (the drainage of a tidal platform runs to its nearest channel edge, Rinaldo et al. 1999). Half
     * of the heads that take no other creek are dropped, twice over, so creeks differ in length and spacing.
     * Per node {i, j from the region's corner, m inside the marsh, index drained to}, over the region's cells and
     * {@link #NODES} more all round; null when the region has no marsh.
     */
    private static float[][] creeks(Region w, int li0, int lj0, int n, boolean planet, long seed) {
        final int e = n + 2 * NODES;
        long[] hs = new long[e * e];
        float[][] nd = new float[e * e][];
        Px x = new Px();
        boolean any = false;
        for (int a = 0; a < e; a++)
            for (int b = 0; b < e; b++) {
                int li = li0 - NODES + a, lj = lj0 - NODES + b;
                long h = 0x9E3779B97F4A7C15L * (li * 31L + 7) ^ 0xC2B2AE3D27D4EB4FL
                        * ((planet ? Math.floorMod(lj, WorldPlanet.PERIOD_PX / LC) : lj) + 13L) ^ seed;
                h = (h ^ h >>> 31) * 0xBF58476D1CE4E5B9L;
                h ^= h >>> 29;
                hs[a * e + b] = h;
                double i = (li + 0.5 + 0.7 * ((h & 0xFFFF) / 65536.0 - 0.5)) * LC, j = (lj + 0.5 + 0.7 * ((h >>> 16 & 0xFFFF) / 65536.0 - 0.5)) * LC;
                if (!sample(w, i - 0.5, j - 0.5, x)) continue;
                float gl = Math.max((float) Math.hypot(x.dphiI, x.dphiJ), 4e-4f);
                double[] pos = noisePos(i, j, planet);
                float wS = sm(0.5f, 0.75f, x.s);
                float in = marshInner(x, gl, -x.phi / gl - width(x, pos, wS, seed) - BACK, 0f, pos, seed);
                nd[a * e + b] = new float[]{(float) (i - li0 * LC), (float) (j - lj0 * LC), in, -1f};
                any |= in > 0f;
            }
        if (!any) return null;
        for (int a = 1; a < e - 1; a++)
            for (int b = 1; b < e - 1; b++) {
                float[] m = nd[a * e + b];
                if (m == null || m[2] <= 0f) continue;
                float best = 0.05f;
                for (int da = -1; da <= 1; da++)
                    for (int db = -1; db <= 1; db++) {
                        float[] o = nd[(a + da) * e + b + db];
                        if (o == null || o == m) continue;
                        float s = (m[2] - o[2]) / (PX * (float) Math.hypot(m[0] - o[0], m[1] - o[1]));
                        if (s > best) {
                            best = s;
                            m[3] = (a + da) * e + b + db;
                        }
                    }
            }
        for (int it = 0; it < 2; it++) {
            boolean[] fed = new boolean[e * e];
            for (float[] m : nd) if (m != null && m[3] >= 0f) fed[(int) m[3]] = true;
            for (int q = 0; q < e * e; q++) if (nd[q] != null && !fed[q] && (hs[q] >>> 40 + it & 1) == 0) nd[q][3] = -1f;
        }
        return nd;
    }

    /** 1 in a tidal creek, 0 on the marsh, at native (i, j): creeks of 45 m at their heads and 80 m at their mouths. */
    private static float creek(Region g, double i, double j, double[] pos, long seed) {
        final int e = g.n + 2 * NODES;
        // the creeks wind: read them at a position displaced by up to ~45 m
        float y = (float) (i - g.li0 * LC) + 1.8f * noise(N_CREEK, pos, 330, seed);
        float x = (float) (j - g.lj0 * LC) + 1.8f * noise(N_CREEK, pos, 330, seed + 5);
        int a0 = (int) Math.floor((i - g.li0 * LC) / LC) + NODES, b0 = (int) Math.floor((j - g.lj0 * LC) / LC) + NODES;
        float best = 0f;
        for (int a = a0 - 2; a <= a0 + 2; a++)
            for (int b = b0 - 2; b <= b0 + 2; b++) {
                float[] m = g.creeks[a * e + b];
                if (m == null || m[3] < 0f) continue;
                float[] o = g.creeks[(int) m[3]];
                float vi = o[0] - m[0], vj = o[1] - m[1];
                float t = Math.max(0f, Math.min(1f, ((y - m[0]) * vi + (x - m[1]) * vj) / (vi * vi + vj * vj)));
                float d = (float) Math.hypot(y - m[0] - t * vi, x - m[1] - t * vj);
                float half = 0.75f + 0.6f * (1f - sm(0f, 700f, m[2] + t * (o[2] - m[2])));
                best = Math.max(best, 1f - sm(half - 0.4f, half + 0.4f, d));
            }
        return best;
    }

    // ------------------------------------------------------------------ the region model

    /** The fields of a region, or EMPTY when it has no barrier coast. */
    static Region compute(WorldPipeline p, int ri, int rj) {
        int li0 = ri * RC - RING, lj0 = rj * RC - RING, n = RC + 2 * RING;
        int wi0 = ri * RC - K, wj0 = rj * RC - K, NW = RC + 2 * K;
        boolean planet = p.planet() != null;
        long seed = p.glacialSeed();
        if (!mayHaveShelf(p, ri, rj)) return EMPTY;
        long tl = System.nanoTime();
        float[] L = p.getLowfreqElevation(wi0, wj0, wi0 + NW, wj0 + NW);
        LOW_NANOS.add(System.nanoTime() - tl);
        // a shallow sea beside land in the region and its ring?
        boolean shallow = false, land = false;
        for (int a = K - RING - 4; a < K + RC + RING + 4; a++)
            for (int b = K - RING - 4; b < K + RC + RING + 4; b++) {
                float v = L[a * NW + b];
                if (v > 0) land = true;
                else if (v > -12f) shallow = true;
            }
        if (!shallow) return EMPTY;
        float[] Ls = blur(L, NW, 2f, 5);
        float[] beta = new float[NW * NW];
        for (int a = 1; a < NW - 1; a++)
            for (int b = 1; b < NW - 1; b++) {
                int q = a * NW + b;
                float gi = (Ls[q + NW] - Ls[q - NW]) / (2 * LC * PX), gj = (Ls[q + 1] - Ls[q - 1]) / (2 * LC * PX);
                beta[q] = (float) Math.hypot(gi, gj);
            }
        beta = blur(beta, NW, 2f, 5);
        // rocky or high shore: land within 2 cells of the sea standing above ~15-40 m, felt 6 cells out to sea
        float[] rock = new float[NW * NW];
        // the same for the mean of the land within 8 cells (about 2 km), felt by the barrier in front of that shore: barrier
        // islands belong to coastal plains
        float[] plain = new float[NW * NW], isLand = new float[NW * NW], high = new float[NW * NW];
        for (int q = 0; q < NW * NW; q++)
            if (Ls[q] > 0f) {
                plain[q] = Ls[q];
                isLand[q] = 1f;
            }
        plain = blur(plain, NW, 4f, 8);
        isLand = blur(isLand, NW, 4f, 8);
        for (int a = 2; a < NW - 2; a++)
            for (int b = 2; b < NW - 2; b++) {
                int q = a * NW + b;
                if (Ls[q] <= 0f) continue;
                boolean nearSea = false;
                for (int da = -2; da <= 2 && !nearSea; da++)
                    for (int db = -2; db <= 2; db++)
                        if (Ls[q + da * NW + db] < 0f) { nearSea = true; break; }
                if (!nearSea) continue;
                rock[q] = sm(15f, 40f, Ls[q]);
                high[q] = sm(15f, 40f, plain[q] / isLand[q]);
            }
        rock = dilate(rock, NW, 6);
        high = dilate(high, NW, 2);
        // distance to land (m) walking up the background slope, up to LAND_R cells: a barrier needs its
        // mainland (or island) behind the lagoon, not just the crest of an offshore shoal
        int[] shore = new int[NW * NW];
        float[] dLand = landDistance(Ls, NW, shore);
        // the regional fields: climate, waves, tide, rivers, planet cliffs
        long tc = System.nanoTime();
        Coarse cf = coarseFields(p, wi0, wj0, NW, planet, seed);
        CELL_NANOS.add(System.nanoTime() - tc);
        float[] shelf = shelfWidth(p, wi0, wj0, NW);
        float sMax = 0f;
        float[] S = new float[NW * NW], phi = new float[NW * NW], WL = new float[NW * NW], WM = new float[NW * NW];
        for (int a = 0; a < NW; a++)
            for (int b = 0; b < NW; b++) {
                int q = a * NW + b;
                float H = cf.h[q], a0 = cf.a0[q], be = Math.max(2e-4f, beta[q]);
                double dsf = Brie.shorefaceDepth(H), ssf = Brie.shorefaceSlopeEq(H, T_WAVE, GRAIN);
                float rel = (float) (be / ssf);
                float D = (float) (dsf * Math.max(0.05, 1 - rel));
                float[] tb = table(H, a0, be);
                float wl = (D - be * tb[2]) / be;
                float s = sm(2f, 6f, cf.t[q]) * (1f - sm(1.0f, 1.4f, a0)) * sm(0.3f, 0.5f, H) * sm(250f, 500f, wl)
                        * (1f - sm(0.7f, 0.85f, rel)) * (1f - sm(0.85f * SHELF_MAX, 1.15f * SHELF_MAX, -SHELF_EDGE / shelf[q])) * (1f - Math.max(rock[q], shore[q] < 0 ? 0f : high[shore[q]])) * (1f - cf.cliff[q])
                        * sm(60f, 120f, tb[2])                  // BRIE's barrier drowns (no width left)
                        * (1f - sm(Math.min(1.3f * wl + 600f, 0.75f * LAND_M), Math.min(1.7f * wl + 1500f, LAND_M), dLand[q]));
                S[q] = s;
                sMax = Math.max(sMax, s);
                phi[q] = -Ls[q] - D;
                WL[q] = Math.max(0f, wl);
                WM[q] = Math.max(60f, tb[2]);
            }
        // nothing reaches a barrier's suitability even before the delta test (which can only lower it)
        if (sMax < 0.5f) return EMPTY;
        if (!keepOffLava(p, S, NW, wi0, wj0)) return EMPTY;
        // no delta-building river nearby (the river network is only consulted here, where it matters)
        tc = System.nanoTime();
        float[] delta = deltaField(p, wi0, wj0, NW, planet, seed);
        CELL_NANOS.add(System.nanoTime() - tc);
        for (int q = 0; q < NW * NW; q++) S[q] *= delta[q];
        S = blur(S, NW, 1.5f, 4);
        // region arrays
        float[] rphi = new float[n * n], rs = new float[n * n], rls = new float[n * n], rh = new float[n * n],
                rwm = new float[n * n], rhb = new float[n * n], rwl = new float[n * n], rdw = new float[n * n];
        boolean any = false;
        for (int a = 0; a < n; a++)
            for (int b = 0; b < n; b++) {
                int q = (a + K - RING) * NW + (b + K - RING), o = a * n + b;
                float H = cf.h[q], a0 = cf.a0[q], be = Math.max(2e-4f, beta[q]);
                float[] tb = table(H, a0, be);
                double dsf = Brie.shorefaceDepth(H), ssf = Brie.shorefaceSlopeEq(H, T_WAVE, GRAIN);
                float D = (float) (dsf * Math.max(0.05, 1 - be / ssf));
                rphi[o] = phi[q];
                rs[o] = S[q];
                rls[o] = Ls[q];
                rh[o] = H;
                rwm[o] = Math.max(60f, tb[2]);
                rhb[o] = tb[3];
                rwl[o] = Math.max(0f, (D - be * tb[2]) / be);
                rdw[o] = Math.max(0f, tb[4] - Math.max(60f, tb[2]));
                any |= S[q] > 0.45f;
            }
        if (!any) return EMPTY;
        // ---- inlets: barrier points (where phi crosses zero between neighbouring cells) of the valid window
        List<double[]> pts = new ArrayList<>();
        int v0 = VALID, v1 = NW - VALID;
        for (int a = v0; a < v1; a++)
            for (int b = v0; b < v1; b++) {
                int q = a * NW + b;
                for (int k = 0; k < 2; k++) {
                    int a2 = a + (k == 0 ? 1 : 0), b2 = b + (k == 0 ? 0 : 1);
                    if (a2 >= v1 || b2 >= v1) continue;
                    int q2 = a2 * NW + b2;
                    if ((phi[q] < 0f) == (phi[q2] < 0f)) continue;
                    if (S[q] < 0.5f || S[q2] < 0.5f) continue;
                    float t = phi[q] / (phi[q] - phi[q2]);
                    double la = wi0 + a + t * (a2 - a), lb = wj0 + b + t * (b2 - b);   // latent coords
                    double ni = (la + 0.5) * LC, nj = (lb + 0.5) * LC;                 // native coords
                    float H = lerp(cf.h[q], cf.h[q2], t), a0 = lerp(cf.a0[q], cf.a0[q2], t);
                    float be = Math.max(2e-4f, lerp(beta[q], beta[q2], t));
                    float[] tb = table(H, a0, be);
                    double[] pos = noisePos(ni, nj, planet);
                    double wb = tb[2] * (1 + 0.15 * noise(N_WIDTH, pos, 1600, seed)) * (1 + 0.25 * noise(N_SEL, pos, 1100, seed));
                    double vol = wb * (tb[3] + 2);
                    pts.add(new double[]{ni, nj, vol, tb[0], tb[1], H, tb[2], tb[4], a0, be, hash(pos, seed)});
                }
            }
        List<Inlet> inlets = new ArrayList<>();
        double rsel = R_SEL_M / PX, r2 = rsel * rsel;
        double ci0 = (ri * RC - RING - INF) * LC, ci1 = ((ri + 1) * RC + RING + INF) * LC;
        double cj0 = (rj * RC - RING - INF) * LC, cj1 = ((rj + 1) * RC + RING + INF) * LC;
        for (double[] pt : pts) {
            if (pt[0] < ci0 || pt[0] >= ci1 || pt[1] < cj0 || pt[1] >= cj1) continue;
            boolean min = true;
            for (double[] o : pts) {
                if (o == pt) continue;
                double di = o[0] - pt[0], dj = o[1] - pt[1];
                if (di * di + dj * dj >= r2) continue;
                if (o[2] < pt[2] || o[2] == pt[2] && o[10] < pt[10]) { min = false; break; }
            }
            if (!min) continue;
            // BRIE keeps fewer inlets open where the Escoffier closure says so
            if (pt[10] >= Math.min(1.0, pt[3] / N_SAT)) continue;
            Inlet in = inlet(p, pt, ri, rj, phi, S, NW, wi0, wj0, planet);
            if (in != null) inlets.add(in);
        }
        Region out = new Region(li0, lj0, n, rphi, rs, rls, rh, rwm, rhb, rwl, rdw, inlets.toArray(new Inlet[0]));
        float[] SH = shelter(Ls, phi, S, rock, NW, K - RING - NODES - 2, K + RC + RING + NODES + 2);
        out.sh = new float[n * n];
        for (int a = 0; a < n; a++) System.arraycopy(SH, (a + K - RING) * NW + K - RING, out.sh, a * n, n);
        Region w = new Region(wi0, wj0, NW, phi, S, Ls, phi, WM, phi, WL, phi, new Inlet[0]);
        w.sh = SH;
        out.creeks = creeks(w, li0, lj0, n, planet, seed);
        return out;
    }

    /** Depth of the shelf's edge (m), and the steepest mean fall of a shelf (m/m) that carries barrier islands. */
    static final float SHELF_EDGE = -130f, SHELF_MAX = 0.0059f;
    /** Shelves wider than this (m) are all alike; spacing (latent cells) and margin of the lattice they are measured on. */
    private static final float SHELF_WIDE = 30_000f;
    private static final int SG = 8, SG_MARGIN = 17;

    /**
     * Width of the shelf (m, at most {@link #SHELF_WIDE}) off every latent cell of the window: the way by sea to where
     * the coarse ground is {@link #SHELF_EDGE} deep. The limit is that of Glaeser (1978, J. Geol. 86), who measured the
     * shelf at 2619 places: of the barrier islands on trailing margins 75 % stand on coasts whose shelf falls 0.57 m/km
     * on average, 19 % on such of 2.4 m/km and 6 % on such of 5.9 m/km, the steepest group that has any.
     */
    private static float[] shelfWidth(WorldPipeline p, int wi0, int wj0, int NW) {
        int a0 = Math.floorDiv(wi0, SG) - SG_MARGIN, b0 = Math.floorDiv(wj0, SG) - SG_MARGIN, n = NW / SG + 2 + 2 * SG_MARGIN;
        int ci0 = Math.floorDiv(a0 * SG - RC / 2, RC), cj0 = Math.floorDiv(b0 * SG - RC / 2, RC);
        int cn = Math.max(Math.floorDiv((a0 + n) * SG - RC / 2, RC) - ci0, Math.floorDiv((b0 + n) * SG - RC / 2, RC) - cj0) + 2;
        FloatTensor ct = p.getCoarseSlice(ci0, cj0, ci0 + cn, cj0 + cn);
        float[] ce = new float[cn * cn];
        for (int k = 0; k < cn * cn; k++) {
            float w = ct.data[6 * cn * cn + k], v = w > 1e-6f ? ct.data[k] / w : 0f;
            ce[k] = Math.signum(v) * v * v;
        }
        float[] e = new float[n * n], d = new float[n * n];
        for (int a = 0; a < n; a++) {
            float u = (float) ((double) ((a0 + a) * SG) / RC - 0.5 - ci0);
            int ku = (int) u;
            for (int b = 0; b < n; b++) {
                float v = (float) ((double) ((b0 + b) * SG) / RC - 0.5 - cj0);
                int kv = (int) v, k = ku * cn + kv;
                e[a * n + b] = bil(ce[k], ce[k + 1], ce[k + cn], ce[k + cn + 1], u - ku, v - kv);
                d[a * n + b] = e[a * n + b] <= SHELF_EDGE ? 0f : SHELF_WIDE;
            }
        }
        // shortest ways over the sea, by sweeps to and fro until nothing changes
        final float h = SG * LC * PX, x = (float) (h * Math.sqrt(2));
        for (boolean more = true; more; ) {
            more = false;
            for (int k = 0; k < 2 * n * n; k++) {
                int q = k < n * n ? k : 2 * n * n - 1 - k, r = q / n, c = q - r * n;
                if (e[q] >= 0f || r == 0 || c == 0 || r == n - 1 || c == n - 1) continue;
                float m = Math.min(Math.min(Math.min(way(e, d, q - 1), way(e, d, q + 1)), Math.min(way(e, d, q - n), way(e, d, q + n))) + h,
                        Math.min(Math.min(way(e, d, q - n - 1), way(e, d, q - n + 1)), Math.min(way(e, d, q + n - 1), way(e, d, q + n + 1))) + x);
                if (m < d[q]) {
                    d[q] = m;
                    more = true;
                }
            }
        }
        // the land beside the sea takes the mean of the sea's values around it, ring by ring
        boolean[] set = new boolean[n * n];
        for (int q = 0; q < n * n; q++) set[q] = e[q] < 0f;
        for (int ring = 0; ring < 4; ring++) {
            boolean[] was = set.clone();
            for (int a = 1; a < n - 1; a++)
                for (int b = 1; b < n - 1; b++) {
                    int q = a * n + b, k = 0;
                    if (was[q]) continue;
                    float sum = 0f;
                    for (int y = q - n; y <= q + n; y += n)
                        for (int z = y - 1; z <= y + 1; z++) if (was[z]) { sum += d[z]; k++; }
                    if (k == 0) continue;
                    d[q] = sum / k;
                    set[q] = true;
                }
        }
        float[] out = new float[NW * NW];
        for (int a = 0; a < NW; a++) {
            float u = (float) ((wi0 + a + 0.5) / SG - a0);
            int ku = (int) u;
            for (int b = 0; b < NW; b++) {
                float v = (float) ((wj0 + b + 0.5) / SG - b0);
                int kv = (int) v, k = ku * n + kv;
                out[a * NW + b] = Math.max(1f, bil(d[k], d[k + 1], d[k + n], d[k + n + 1], u - ku, v - kv));
            }
        }
        return out;
    }

    private static float way(float[] e, float[] d, int q) {
        return e[q] < 0f ? d[q] : SHELF_WIDE;
    }

    /**
     * Takes barriers off volcanic shores, two kilometres round: lava coasts are steep and young and have no store of
     * sand. The test is that of {@link CoastStep}'s black sand, so a barrier's beach and dunes are of one sand. False
     * when nothing is left.
     */
    private static boolean keepOffLava(WorldPipeline p, float[] S, int n, int wi0, int wj0) {
        final int R = 8;
        float[] at = dilate(S, n, R), lava = new float[n * n];
        Volcanism.Field f = CoastEvolution.lava(p.planet());
        Volcanism.Sample v = new Volcanism.Sample();
        boolean any = false;
        for (int a = 0; a < n; a += 2)
            for (int b = 0; b < n; b += 2) {
                if (at[a * n + b] < 0.3f) continue;
                double mz = (wi0 + a + 1.0) * LC * PX, mx = (wj0 + b + 1.0) * LC * PX;
                if (f.rock(mx, mz) <= BiomeClassifier.VOLCANIC_ROCK) {
                    f.sample(mx, mz, v);
                    if (2f * v.young - 1f <= CoastEvolution.FRESH) continue;
                }
                any = true;
                lava[a * n + b] = lava[a * n + b + 1] = lava[(a + 1) * n + b] = lava[(a + 1) * n + b + 1] = 1f;
            }
        if (!any) return true;
        lava = dilate(lava, n, R);
        float max = 0f;
        for (int q = 0; q < S.length; q++) max = Math.max(max, S[q] *= 1f - lava[q]);
        return max >= 0.5f;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    /** One inlet at barrier point {@code pt}: placed on the B-spline shoreline, with BRIE's cross-section and delta. */
    private static Inlet inlet(WorldPipeline p, double[] pt, int ri, int rj, float[] phi, float[] S, int NW, int wi0, int wj0,
                               boolean planet) {
        // Newton steps onto the B-spline zero line of phi (the shoreline the pixels see)
        Region tmp = new Region(wi0, wj0, NW, phi, S, phi, phi, phi, phi, phi, phi, new Inlet[0]);
        Px x = new Px();
        double i = pt[0], j = pt[1];
        for (int it = 0; it < 3; it++) {
            sampleAll(tmp, i - 0.5, j - 0.5, x);
            double g2 = x.dphiI * (double) x.dphiI + x.dphiJ * (double) x.dphiJ;
            if (g2 < 1e-12) return null;
            double step = x.phi / g2 / PX;                       // native pixels
            i -= step * x.dphiI;
            j -= step * x.dphiJ;
        }
        sampleAll(tmp, i - 0.5, j - 0.5, x);
        double gl = Math.hypot(x.dphiI, x.dphiJ);
        if (gl < 1e-6 || Math.abs(x.phi) > 0.5) return null;
        double ni = x.dphiI / gl, nj = x.dphiJ / gl;
        double ai = Math.max(150, pt[4]);
        double wi = Math.sqrt(ai) / Brie.INLET_ASP, di = ai / wi;
        double wb = pt[6];
        double db = BB_DEPTH;
        // flood-tidal delta: BRIE's volume, at most Johnson's limit, spread at the lagoon floor depth
        double vfld = Math.min((wb + W_B_CRIT) * wi * db, Brie.floodDeltaMax(ai, OMEGA));
        double rf = Math.sqrt(2 * vfld / db / Math.PI);
        // updrift: against the alongshore part of the wave travel
        float[] wc = CoastEvolution.waveClimate((int) Math.floor(i), planet);
        double pj = -Math.cos(wc[0]), pi = -Math.sin(wc[0]);   // wave travel (x = j, z = i)
        double ti = nj, tj = -ni;                                // a tangent
        double along = pi * ti + pj * tj;
        double ui = along >= 0 ? -ti : ti, uj = along >= 0 ? -tj : tj;
        return new Inlet(i, j, ni, nj, wi, di, rf, ui, uj, pt[7] - pt[6] > 0 ? pt[7] - pt[6] : 0, wb + 120);
    }

    /** As {@link #sample} without the suitability cut-off (phi and its gradient only are used). */
    private static void sampleAll(Region g, double r, double c, Px x) {
        double u = (r + 0.5) / LC - 0.5 - g.li0, v = (c + 0.5) / LC - 0.5 - g.lj0;
        int ku = (int) Math.floor(u), kv = (int) Math.floor(v);
        float fu = (float) (u - ku), fv = (float) (v - kv);
        float[] wu = new float[4], du = new float[4];
        bspline(fu, wu, du);
        bspline(fv, x.w, x.d);
        int n = g.n;
        float phi = 0f, pi = 0f, pj = 0f;
        for (int a = 0; a < 4; a++) {
            int row = (ku - 1 + a) * n + kv - 1;
            float rp = 0f, rpd = 0f;
            for (int b = 0; b < 4; b++) {
                float ph = g.phi[row + b];
                rp += x.w[b] * ph;
                rpd += x.d[b] * ph;
            }
            phi += wu[a] * rp;
            pi += du[a] * rp;
            pj += wu[a] * rpd;
        }
        x.phi = phi;
        x.dphiI = pi / (LC * PX);
        x.dphiJ = pj / (LC * PX);
    }

    // ------------------------------------------------------------------ BRIE table

    /** {inlets per 100 km, inlet cross-section, barrier width, barrier height, updrift width} at (H, a0, beta). */
    static float[] table(float H, float a0, float beta) {
        double fh = frac(TH, H), fa = frac(TA, a0);
        double lb = Math.log(beta / TB[0]) / Math.log(2);       // TB doubles
        double fb = Math.max(0, Math.min(TB.length - 1.0001, lb));
        int ih = (int) fh, ia = (int) fa, ib = (int) fb;
        double th = fh - ih, ta = fa - ia, tb = fb - ib;
        float[] out = new float[5];
        for (int dh = 0; dh <= 1; dh++)
            for (int da = 0; da <= 1; da++)
                for (int dbb = 0; dbb <= 1; dbb++) {
                    double w = (dh == 0 ? 1 - th : th) * (da == 0 ? 1 - ta : ta) * (dbb == 0 ? 1 - tb : tb);
                    if (w == 0) continue;
                    float[] row = TABLE[((ih + dh) * TA.length + ia + da) * TB.length + ib + dbb];
                    for (int k = 0; k < 5; k++) out[k] += (float) (w * row[k]);
                }
        return out;
    }

    private static double frac(double[] axis, double v) {
        if (v <= axis[0]) return 0;
        for (int k = 0; k < axis.length - 1; k++)
            if (v <= axis[k + 1]) return k + (v - axis[k]) / (axis[k + 1] - axis[k]);
        return axis.length - 1.0001;
    }

    // ------------------------------------------------------------------ regional fields

    private record Coarse(float[] t, float[] h, float[] a0, float[] cliff) {
    }

    private static final Map<Long, float[]> CELL = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, float[]> e) {
            return size() > 1024;
        }
    };
    private static volatile long cellSeed = Long.MIN_VALUE;

    /**
     * Per coarse cell (256 px): sea-level temperature, wave height, tide amplitude, distance to the nearest
     * delta-building river mouth (m; filled in by {@link #mouth} when first needed) and planet cliffiness, at the
     * cell's centre.
     */
    private static float[] cell(WorldPipeline p, int ci, int cj, boolean planet, long seed) {
        long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
        long ws = seed * 31 + (planet ? 1 : 0) + p.glacialContinents() * 7L;
        synchronized (CELL) {
            if (cellSeed != ws) {
                CELL.clear();
                cellSeed = ws;
            }
            float[] v = CELL.get(key);
            if (v != null) return v;
        }
        int S = RC * LC;
        int i = ci * S + S / 2, j = cj * S + S / 2;
        long t0 = System.nanoTime();
        float t = p.getReliefClimateBase(i, j, i + 1, j + 1)[0];
        CLIM_NANOS.add(System.nanoTime() - t0);
        // shelter: the share of sea among the coarse cells within ~25 km
        FloatTensor ct = p.getCoarseSlice(ci - 3, cj - 3, ci + 4, cj + 4);
        int m = 49, sea = 0, tot = 0;
        for (int a = 0; a < 7; a++)
            for (int b = 0; b < 7; b++) {
                if ((a - 3) * (a - 3) + (b - 3) * (b - 3) > 10) continue;
                int k = a * 7 + b;
                float wt = ct.data[6 * m + k];
                float e = wt > 1e-6f ? ct.data[k] / wt : 0f;
                tot++;
                if (e < 0f) sea++;
            }
        float open = sea / (float) tot;
        float band = CoastEvolution.waveClimate(i, planet)[1];
        float h = (float) (H0 * band * (0.45f + 0.55f * sm(0.3f, 0.7f, open)));
        double[] pos = noisePos(i + 0.5, j + 0.5, planet);
        float a0 = tideAmplitude(pos, seed);
        float cliff = 0f;
        PlanetMap pm = p.planet();
        if (pm != null)
            cliff = sm(0.12f, 0.38f, pm.cliffedCoast((j + 0.5) / WorldPlanet.CELL_PX, (i + 0.5) / WorldPlanet.CELL_PX));
        float[] v = {t, h, a0, Float.NaN, cliff};
        synchronized (CELL) {
            CELL.put(key, v);
        }
        return v;
    }

    /** Amplitude (m) of the mean tide at a place of {@link #noisePos}: a regional field, 0.2 .. 1.4 m (micro- to meso-tidal over most coasts). */
    static float tideAmplitude(double[] pos, long seed) {
        return (float) (0.55 * Math.exp(0.85 * noise(N_TIDE, pos, 900_000, seed)));
    }

    /** The regional fields on the window's latent cells, bilinear between coarse-cell centres. */
    private static Coarse coarseFields(WorldPipeline p, int wi0, int wj0, int NW, boolean planet, long seed) {
        int ci0 = Math.floorDiv(wi0 - RC / 2, RC), cj0 = Math.floorDiv(wj0 - RC / 2, RC);
        int ci1 = Math.floorDiv(wi0 + NW - 1 - RC / 2, RC) + 1, cj1 = Math.floorDiv(wj0 + NW - 1 - RC / 2, RC) + 1;
        int ch = ci1 - ci0 + 1, cw = cj1 - cj0 + 1;
        float[][] cv = new float[ch * cw][];
        for (int a = 0; a < ch; a++)
            for (int b = 0; b < cw; b++) cv[a * cw + b] = cell(p, ci0 + a, cj0 + b, planet, seed);
        float[] t = new float[NW * NW], h = new float[NW * NW], a0 = new float[NW * NW], cl = new float[NW * NW];
        for (int a = 0; a < NW; a++) {
            double u = (wi0 + a + 0.5) / RC - 0.5 - ci0;
            int ku = (int) Math.floor(u);
            float fu = (float) (u - ku);
            for (int b = 0; b < NW; b++) {
                double v = (wj0 + b + 0.5) / RC - 0.5 - cj0;
                int kv = (int) Math.floor(v);
                float fv = (float) (v - kv);
                float[] c00 = cv[ku * cw + kv], c01 = cv[ku * cw + kv + 1], c10 = cv[(ku + 1) * cw + kv], c11 = cv[(ku + 1) * cw + kv + 1];
                int q = a * NW + b;
                t[q] = bil(c00[0], c01[0], c10[0], c11[0], fu, fv);
                h[q] = bil(c00[1], c01[1], c10[1], c11[1], fu, fv);
                a0[q] = bil(c00[2], c01[2], c10[2], c11[2], fu, fv);
                cl[q] = bil(c00[4], c01[4], c10[4], c11[4], fu, fv);
            }
        }
        return new Coarse(t, h, a0, cl);
    }

    /**
     * 1 far from a delta-building river mouth, falling to 0 within ~6 km of one (DeltaRCM builds a delta there),
     * on the window's latent cells, bilinear between coarse-cell centres.
     */
    private static float[] deltaField(WorldPipeline p, int wi0, int wj0, int NW, boolean planet, long seed) {
        int ci0 = Math.floorDiv(wi0 - RC / 2, RC), cj0 = Math.floorDiv(wj0 - RC / 2, RC);
        int ci1 = Math.floorDiv(wi0 + NW - 1 - RC / 2, RC) + 1, cj1 = Math.floorDiv(wj0 + NW - 1 - RC / 2, RC) + 1;
        int ch = ci1 - ci0 + 1, cw = cj1 - cj0 + 1;
        float[] dm = new float[ch * cw];
        for (int a = 0; a < ch; a++)
            for (int b = 0; b < cw; b++) dm[a * cw + b] = mouth(p, ci0 + a, cj0 + b, planet, seed);
        float[] dl = new float[NW * NW];
        for (int a = 0; a < NW; a++) {
            double u = (wi0 + a + 0.5) / RC - 0.5 - ci0;
            int ku = (int) Math.floor(u);
            float fu = (float) (u - ku);
            for (int b = 0; b < NW; b++) {
                double v = (wj0 + b + 0.5) / RC - 0.5 - cj0;
                int kv = (int) Math.floor(v);
                float fv = (float) (v - kv);
                float d = bil(dm[ku * cw + kv], dm[ku * cw + kv + 1], dm[(ku + 1) * cw + kv], dm[(ku + 1) * cw + kv + 1], fu, fv);
                dl[a * NW + b] = sm(6000f, 12000f, d);
            }
        }
        return dl;
    }

    /** Distance (m) from coarse cell (ci, cj) to the nearest river mouth that builds a delta (RiverRouter: 40 m^3/s). */
    private static float mouth(WorldPipeline p, int ci, int cj, boolean planet, long seed) {
        float[] v = cell(p, ci, cj, planet, seed);
        synchronized (CELL) {
            if (!Float.isNaN(v[3])) return v[3];
        }
        int S = RC * LC;
        float dMouth = 40_000f;
        var hydro = p.hydro();
        long th = System.nanoTime();
        if (hydro != null) {
            for (int a = -2; a <= 2; a++)
                for (int b = -2; b <= 2; b++) {
                    var cc = hydro.cell(ci + a, cj + b);
                    if (cc == null || !cc.isRiver() || cc.discharge() < 40f || cc.dir() < 0) continue;
                    var rc = hydro.cell(cc.receiverI(), cc.receiverJ());
                    if (rc == null || !rc.is(com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.SEA)) continue;
                    dMouth = Math.min(dMouth, (float) Math.hypot(a * S * PX, b * S * PX));
                }
        }
        HYDRO_NANOS.add(System.nanoTime() - th);
        synchronized (CELL) {
            v[3] = dMouth;
        }
        return dMouth;
    }

    private static float bil(float a, float b, float c, float d, float fu, float fv) {
        return (a * (1 - fv) + b * fv) * (1 - fu) + (c * (1 - fv) + d * fv) * fu;
    }

    /** False when the coarse ground around the region has no shallow sea beside land. */
    private static boolean mayHaveShelf(WorldPipeline p, int ri, int rj) {
        FloatTensor t = p.getCoarseSlice(ri - 1, rj - 1, ri + 2, rj + 2);
        int n = 9;
        boolean land = false, sea = false;
        for (int k = 0; k < n; k++) {
            float wt = t.data[6 * n + k];
            float v = wt > 1e-6f ? t.data[k] / wt : 0f;
            v = Math.signum(v) * v * v;
            if (v > 0f) land = true;
            else if (v > -600f) sea = true;
        }
        return land && sea;
    }

    // ------------------------------------------------------------------ helpers

    static float[] blur(float[] src, int n, float sigma, int rad) {
        float[] k = new float[2 * rad + 1];
        float sum = 0f;
        for (int x = -rad; x <= rad; x++) sum += k[x + rad] = (float) Math.exp(-0.5 * x * x / (sigma * sigma));
        for (int x = 0; x < k.length; x++) k[x] /= sum;
        float[] t = new float[n * n], o = new float[n * n];
        for (int a = 0; a < n; a++)
            for (int b = 0; b < n; b++) {
                float acc = 0f, ws = 0f;
                for (int x = -rad; x <= rad; x++) {
                    int bb = b + x;
                    if (bb < 0 || bb >= n) continue;
                    acc += k[x + rad] * src[a * n + bb];
                    ws += k[x + rad];
                }
                t[a * n + b] = acc / ws;
            }
        for (int a = 0; a < n; a++)
            for (int b = 0; b < n; b++) {
                float acc = 0f, ws = 0f;
                for (int x = -rad; x <= rad; x++) {
                    int aa = a + x;
                    if (aa < 0 || aa >= n) continue;
                    acc += k[x + rad] * t[aa * n + b];
                    ws += k[x + rad];
                }
                o[a * n + b] = acc / ws;
            }
        return o;
    }

    /** Cells walked landward looking for land (the cap of the land distance). */
    static final int LAND_R = 16;
    /** A barrier needs land (mainland or island) within this distance (m): a lagoon, not a ring round a shoal. */
    static final float LAND_M = LAND_R * LC * PX;

    /**
     * Metres from each sea cell to land, walking up the smoothed background (the landward direction of the
     * barrier's cross-shore profile) in half-cell steps; at most LAND_R cells. A walk that reaches the crest
     * of an underwater shoal, or flat ground, never finds land: LAND_R + 1 cells. {@code shore} gets the cell where
     * each walk comes ashore, or -1.
     */
    static float[] landDistance(float[] ls, int n, int[] shore) {
        java.util.Arrays.fill(shore, -1);
        float far = (LAND_R + 1) * LC * PX;
        float[] d = new float[n * n];
        for (int a = 0; a < n; a++)
            for (int b = 0; b < n; b++) {
                if (ls[a * n + b] > 0f) continue;
                double x = a, y = b, top = ls[a * n + b], len = 0;
                float v = far;
                for (int k = 0; k < 2 * LAND_R; k++) {
                    double gx = bil(ls, n, x + 0.5, y) - bil(ls, n, x - 0.5, y), gy = bil(ls, n, x, y + 0.5) - bil(ls, n, x, y - 0.5);
                    double g = Math.hypot(gx, gy);
                    if (g < 1e-3) break;
                    x += 0.5 * gx / g;
                    y += 0.5 * gy / g;
                    len += 0.5;
                    if (x < 0 || y < 0 || x > n - 1 || y > n - 1) break;
                    double h = bil(ls, n, x, y);
                    if (h > 0) {
                        v = (float) (len * LC * PX);
                        shore[a * n + b] = (int) Math.round(x) * n + (int) Math.round(y);
                        break;
                    }
                    if (h < top - 0.5) break;
                    top = Math.max(top, h);
                }
                d[a * n + b] = v;
            }
        return d;
    }

    static double bil(float[] f, int n, double x, double y) {
        x = Math.max(0, Math.min(n - 1.001, x));
        y = Math.max(0, Math.min(n - 1.001, y));
        int i = (int) x, j = (int) y;
        double u = x - i, w = y - j;
        int q = i * n + j;
        return (1 - u) * ((1 - w) * f[q] + w * f[q + 1]) + u * ((1 - w) * f[q + n] + w * f[q + n + 1]);
    }

    static float[] dilate(float[] src, int n, int rad) {
        float[] t = new float[n * n], o = new float[n * n];
        for (int a = 0; a < n; a++)
            for (int b = 0; b < n; b++) {
                float m = 0f;
                for (int x = Math.max(0, b - rad); x <= Math.min(n - 1, b + rad); x++) m = Math.max(m, src[a * n + x]);
                t[a * n + b] = m;
            }
        for (int a = 0; a < n; a++)
            for (int b = 0; b < n; b++) {
                float m = 0f;
                for (int x = Math.max(0, a - rad); x <= Math.min(n - 1, a + rad); x++) m = Math.max(m, t[x * n + b]);
                o[a * n + b] = m;
            }
        return o;
    }

    private static final FastNoiseLite N_WIDTH = noise(0xB21E01), N_SEL = noise(0xB21E02), N_MARSH = noise(0xB21E03),
            N_CREEK = noise(0xB21E04), N_TIDE = noise(0xB21E06);

    private static FastNoiseLite noise(int s) {
        FastNoiseLite n = new FastNoiseLite(s);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(2);
        n.SetFrequency(1f);
        return n;
    }

    private static final double CIRC_M = (double) WorldPlanet.PERIOD_PX * PX, RAD_M = CIRC_M / (2 * Math.PI);

    /** A place in metres for the noises: the plane, or the planet's cylinder (exactly periodic east-west). */
    static double[] noisePos(double i, double j, boolean planet) {
        if (!planet) return new double[]{j * PX, i * PX, 0};
        double[] cr = PlanetMap.canon(j / WorldPlanet.CELL_PX, i / WorldPlanet.CELL_PX);
        double c = cr[0] - WorldPlanet.PERIOD_CELLS * Math.floor(cr[0] / WorldPlanet.PERIOD_CELLS);
        double lam = 2 * Math.PI * c / WorldPlanet.PERIOD_CELLS;
        return new double[]{RAD_M * Math.cos(lam), RAD_M * Math.sin(lam), cr[1] * WorldPlanet.CELL_PX * PX};
    }

    /** Noise in about -1..1 of wavelength {@code wl} (m), offset by the seed. */
    static float noise(FastNoiseLite f, double[] p, double wl, long seed) {
        double o = Math.floorMod(seed, 1009) * 1.37;
        return f.GetNoise((float) (p[0] / wl + o), (float) (p[1] / wl - o), (float) (p[2] / wl + 0.5 * o));
    }

    /** A uniform 0..1 hash of a place (quantised to 1 m) and the seed. */
    static double hash(double[] p, long seed) {
        long h = seed * 0x9E3779B97F4A7C15L;
        for (double v : p) {
            h ^= Math.round(v);
            h *= 0xBF58476D1CE4E5B9L;
            h ^= h >>> 31;
        }
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 29;
        return (h >>> 11) * 0x1.0p-53;
    }

    /**
     * Per native pixel of rows i1..i1+H, columns j1..j1+W: 1 where the water is a lagoon behind a barrier (sheltered
     * from the sea's waves), else 0; null when no barrier is near.
     */
    static byte[] lagoonMask(WorldPipeline p, int i1, int j1, int H, int W) {
        int span = RC * LC;
        byte[] m = null;
        Px x = new Px();
        for (int ri = Math.floorDiv(i1, span); ri <= Math.floorDiv(i1 + H - 1, span); ri++)
            for (int rj = Math.floorDiv(j1, span); rj <= Math.floorDiv(j1 + W - 1, span); rj++) {
                Region g = region(p, ri, rj);
                if (g == EMPTY) continue;
                int r0 = Math.max(i1, ri * span), r1 = Math.min(i1 + H, (ri + 1) * span);
                int c0 = Math.max(j1, rj * span), c1 = Math.min(j1 + W, (rj + 1) * span);
                for (int r = r0; r < r1; r++)
                    for (int c = c0; c < c1; c++) {
                        if (!sample(g, r, c, x) || x.s < 0.5f || x.phi >= 0f) continue;
                        float gl = Math.max(4e-4f, (float) Math.hypot(x.dphiI, x.dphiJ));
                        if (x.phi / gl > -0.5f * x.wm) continue;
                        if (m == null) m = new byte[H * W];
                        m[(r - i1) * W + (c - j1)] = 1;
                    }
            }
        return m;
    }

    /** The inlets of the regions over native rows i1..i2, columns j1..j2 (for the tools). */
    static List<Inlet> inlets(WorldPipeline p, int i1, int j1, int i2, int j2) {
        int span = RC * LC;
        List<Inlet> out = new ArrayList<>();
        for (int ri = Math.floorDiv(i1, span); ri <= Math.floorDiv(i2 - 1, span); ri++)
            for (int rj = Math.floorDiv(j1, span); rj <= Math.floorDiv(j2 - 1, span); rj++)
                for (Inlet in : region(p, ri, rj).inlets)
                    if (in.i() >= ri * span && in.i() < (ri + 1) * span && in.j() >= rj * span && in.j() < (rj + 1) * span)
                        out.add(in);
        return out;
    }

    static void clear() {
        synchronized (CACHE) {
            CACHE.clear();
        }
        synchronized (CELL) {
            CELL.clear();
        }
    }
}
