package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.lem.HillslopeEvolution;
import com.github.xandergos.terraindiffusionmc.world.WorldGround;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldRelief;
import com.github.xandergos.terraindiffusionmc.world.WorldRock;
import com.github.xandergos.terraindiffusionmc.world.WorldShapes;
import com.github.xandergos.terraindiffusionmc.world.WorldSlopes;
import com.github.xandergos.terraindiffusionmc.worldgen.JointFaces;
import com.github.xandergos.terraindiffusionmc.worldgen.RockFaces;
import com.github.xandergos.terraindiffusionmc.worldgen.WallColumn;
import com.github.xandergos.terraindiffusionmc.worldgen.WallFaces;
import com.github.xandergos.terraindiffusionmc.worldgen.WallLedges;
import com.github.xandergos.terraindiffusionmc.worldgen.WallPieces;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockField;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockKind;

import java.util.Map;

/**
 * Hills and cliffs between the terrain model's 30 m pixels, for worlds with {@link WorldRelief#HILLS} relief at scale 3
 * and up, in the place of the drawn gullies and the noise on steep slopes:
 * <ol>
 *   <li><b>Hills</b>: soil creep against running water ({@link HillslopeEvolution}) run on the 30 m ground, as the rivers
 *   have cut it, on cells of about 7.5 m: convex crests, spurs and hollows at the spacing the rock and the climate give,
 *   valleys that join. The mean height of every 120 m of ground stays what the terrain model made it.</li>
 *   <li><b>Rock faces</b>: on steep ground with little soil the beds of the rock ({@link RockFaces}) turn the even slope
 *   into cliffs and benches, and joints break the cliffs into buttresses.</li>
 * </ol>
 *
 * <p>Both are functions of the position alone. Hills are solved on fixed blocks of {@link #B} native pixels with a
 * margin and blended over a band with a partition of unity; the rock is read on a fixed lattice of 60 m. So tiles made
 * in any order join.
 */
final class HillRelief {
    private HillRelief() {
    }

    /** Native pixels along a block, half its blend band, and the margin of ground solved beyond the band. */
    private static final int B = 64, O = 4, M = 8, N = B + 2 * (O + M);
    /** Blocks are laid a quarter off the tiles, so the seams between blocks do not meet those between tiles. */
    private static final int SHIFT = B / 4;
    /** Native pixels within which valley floors and summits bound the benches. */
    private static final int AROUND = 4;
    /** Native pixels between the lattice points of the rock, and lattice points along a rock block. */
    private static final int S = 2, RB = 16;
    private static final float RES = WorldPipelineModelConfig.nativeResolution();
    /** Half width (native pixels) of the kernel that smooths the ground for the mean slope of a hillside. */
    private static final int SMOOTH = 6;

    /** Whether tiles at this scale get it. */
    static boolean on(int scale) {
        return scale >= 3 && WorldRelief.hills() && WorldGround.drainageGullies() && WorldSlopes.hills();
    }

    /** Cells of the hill model to a native pixel: 7.5 m at every world scale, so every scale has the same hills. */
    private static final int PER = 4;

    private record Key(long stamp, int bi, int bj) {
    }

    /** A solved block: the ground (m) on its cells, and what rills add to it on cells half as wide, or null: none. */
    private record Block(float[] ground, float[] rills) {
        long bytes() {
            return 4L * ((ground == null ? 0 : ground.length) + (rills == null ? 0 : rills.length));
        }
    }

    // (72 blocks without rills, and 370 of rock: enough that a view of 16 x 16 tiles works out next to nothing twice)
    private static final Map<Key, Block> HILLS = WorldCaches.kept(new ByteStore<>(24L << 20, Block::bytes));
    /** Beds under single points of the lattice (row, column), in worlds whose rock has a history. */
    private static final Map<Key, WallColumn> COLUMNS = WorldCaches.kept(new ByteStore<>(12L << 20, WallColumn::bytes));
    private static final Map<Key, RockBlock> ROCKS = WorldCaches.kept(new ByteStore<>(11L << 20, b -> RockBlock.BYTES));
    /** Nanoseconds in the hill model, its inputs, the rock lattice and the block-scale step, and tiles made (for probes). */
    static final long[] TIMES = new long[5];

    // ------------------------------------------------------------------------------------------ hills

    /** One solver of a block at a time: a second thread that wants the same block waits for it. */
    private static final Object[] SOLVING = new Object[16];

    static {
        for (int i = 0; i < SOLVING.length; i++) SOLVING[i] = new Object();
    }

    /** The ground (m) the hill model makes on the cells of block (bi, bj) with its blend band, or null: nothing to shape. */
    private static Block hills(WorldPipeline p, RiverRouter rivers, int bi, int bj, int scale, long stamp) {
        Key key = new Key(stamp, bi, bj);
        Block d = held(key);
        if (d == null) {
            synchronized (SOLVING[key.hashCode() * 31 >>> 7 & 15]) {
                d = held(key);
                if (d == null) {
                    d = solve(p, rivers, bi, bj, scale, stamp);
                    synchronized (HILLS) {
                        HILLS.put(key, d);
                    }
                }
            }
        }
        return d == FLAT ? null : d;
    }

    private static Block held(Key key) {
        synchronized (HILLS) {
            return HILLS.get(key);
        }
    }

    private static Block solve(WorldPipeline p, RiverRouter rivers, int bi, int bj, int scale, long stamp) {
        long t0 = System.nanoTime();
        final int per = PER, n = N * per;
        double dx = RES / per;
        int i0 = bi * B + SHIFT - O - M, j0 = bj * B + SHIFT - O - M;
        int pad = 8, nn = N + 2 * pad;   // for the bicubic and the relief around (see dissection)
        float[][] g = p.getRelief(i0 - pad, j0 - pad, i0 + N + pad, j0 + N + pad);
        float hi = -Float.MAX_VALUE, lo = Float.MAX_VALUE;
        for (float v : g[0]) {
            hi = Math.max(hi, v);
            lo = Math.min(lo, v);
        }
        if (hi <= 1f || hi - lo <= 4f) return FLAT;
        int k = (B + 2 * O) * per;
        float[] out = new float[k * k];
        float[][] nat = new float[nn][nn];
        for (int r = 0; r < nn; r++) System.arraycopy(g[0], r * nn, nat[r], 0, nn);
        float[][] up = LaplacianUtils.bicubicResize(nat, nn * per, nn * per);
        HillslopeEvolution.Input in = new HillslopeEvolution.Input();
        in.w = in.h = n;
        in.z = new double[n * n];
        in.fixed = new boolean[n * n];
        // the slopes are those the rivers have left, and drain to the water at their foot
        RiverCuts.Window cuts = RiverCuts.window(p, rivers, i0 * per, j0 * per, n, n, stamp);
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) {
                float e = up[r + pad * per][c + pad * per];
                int q = r * n + c;
                boolean wet = cuts != null && cuts.wet()[q];
                in.fixed[q] = e <= 0f || wet;
                if (cuts != null) e += cuts.cut()[q];
                // unevenness for valleys to start from, the same whatever the window
                in.z[q] = in.fixed[q] ? e : e + 0.6 * bell((long) i0 * per + r, (long) j0 * per + c);
            }
        }
        float[] clay = soils(p, in, g, nn, pad, i0, j0, per, n, cuts == null ? null : cuts.cut(), new Rocks(p, i0, j0, i0 + N, j0 + N, scale, stamp), stamp);
        HillslopeEvolution.Params pr = new HillslopeEvolution.Params();
        pr.dx = dx;
        pr.pin = 4 * per;
        if (clay != null) {   // the rills will do the rest: the same time in fewer steps
            pr.steps = 4;
            pr.dt = 4500;
        }
        long t1 = System.nanoTime();
        double[] z = HillslopeEvolution.evolve(in, pr);
        TIMES[1] += t1 - t0;
        int off = M * per;
        for (int r = 0; r < k; r++) {
            for (int c = 0; c < k; c++) {
                int q = (r + off) * n + c + off;
                // as if no river had cut it: the cut is added where it is known to the block
                out[r * k + c] = (float) z[q] - (cuts == null ? 0f : cuts.cut()[q]);
            }
        }
        float[] rills = clay == null || scale < RILL_SCALE ? null : rills(z, in.fixed, clay, i0, j0);
        TIMES[0] += System.nanoTime() - t1;
        return new Block(out, rills);
    }

    /** A block with nothing to shape: sea, or ground with hardly any relief. */
    private static final Block FLAT = new Block(null, null);

    /** Smallest world scale whose blocks show rills some 15 m apart. */
    private static final int RILL_SCALE = 6;
    /** Native pixels of margin around a block where its rills are cut. */
    private static final int RM = 3;

    /**
     * Rills of bare clay (m, to be added to the hills): water runs off a crust that hardly creeps in channels some 10 to
     * 25 m apart, closer than the hill model's cells tell apart, so they are cut into its ground afterwards on cells half
     * as wide, the mean of every 30 m staying what it is.
     *
     * @param hills the hill model's ground on N x N native pixels
     * @param clay  how much of it is badland (0..1), on the lattice of the soils
     */
    private static float[] rills(double[] hills, boolean[] sea, float[] clay, int i0, int j0) {
        final int n = N * PER, fp = 2 * PER, side = B + 2 * (O + RM), f = side * fp, from = (M - RM) * PER, m = N / L + 1;
        HillslopeEvolution.Input in = new HillslopeEvolution.Input();
        in.w = in.h = f;
        in.z = new double[f * f];
        in.fixed = new boolean[f * f];
        in.d = new float[f * f];
        in.lc = new float[f * f];
        in.sc = new float[f * f];
        double[] base = new double[f * f];
        float[] bad = new float[f * f];
        for (int r = 0; r < f; r++) {
            double u = from + (r + 0.5) / 2 - 0.5;
            int a = (int) u;
            double t = u - a;
            for (int c = 0; c < f; c++) {
                double v = from + (c + 0.5) / 2 - 0.5;
                int b = (int) v, q = r * f + c, o = a * n + b;
                double s = v - b;
                base[q] = (1 - t) * ((1 - s) * hills[o] + s * hills[o + 1]) + t * ((1 - s) * hills[o + n] + s * hills[o + n + 1]);
                in.fixed[q] = sea[o];
                bad[q] = lattice(clay, m, u / (L * PER), v / (L * PER));
                in.z[q] = base[q] + 0.6 * bell((long) i0 * fp + 2 * from + r, (long) j0 * fp + 2 * from + c + 7_000_003L);
                in.d[q] = 0.0012f;
                in.lc[q] = 0.55f + 12f * (1f - bad[q]);
                in.sc[q] = 1.6f;
            }
        }
        HillslopeEvolution.Params pr = new HillslopeEvolution.Params();
        pr.dx = RES / fp;
        pr.steps = 2;
        pr.dt = 4500;
        pr.pin = fp;
        pr.maxArea = 2.0e4;
        double[] z = HillslopeEvolution.evolve(in, pr);
        int k = (B + 2 * O) * fp, off = RM * fp;
        float[] out = new float[k * k];
        for (int r = 0; r < k; r++) {
            for (int c = 0; c < k; c++) {
                int q = (r + off) * f + c + off;
                out[r * k + c] = smoothstep(0.05f, 0.5f, bad[q]) * (float) (z[q] - base[q]);
            }
        }
        return out;
    }

    private static float lattice(float[] a, int m, double u, double v) {
        int i = Math.min(m - 2, (int) u), j = Math.min(m - 2, (int) v), o = i * m + j;
        float t = (float) (u - i), s = (float) (v - j);
        return (1 - t) * ((1 - s) * a[o] + s * a[o + 1]) + t * ((1 - s) * a[o + m] + s * a[o + m + 1]);
    }

    /**
     * Where the rock of hills is cracked ({@link RockFaces#fracture}, {@link RockFaces#couloir}), cell by cell, each worked out when
     * first asked for. The windows of the hill model overlap by a quarter on each side, and these noises take as long as all else that is asked
     * about their rock; they depend on the place alone, since the lattice of the soils stands still.
     */
    private static final class Cracks {
        /** Cells along a kept block. */
        private static final int K = 32 * PER;
        // (the edge of what a player's view of 8 tiles has reached)
        private static final Map<Key, float[][]> KEPT = WorldCaches.kept(new ByteStore<>(4L << 20, b -> 8L * K * K));
        private final long stamp;
        private final RockFaces.Zones zones = new RockFaces.Zones();
        private float[][] block;
        private int bi, bj;

        Cracks(long stamp) {
            this.stamp = stamp;
        }

        /** Of cell (y, x), whose joints run along these coordinates: how open a couloir is there, or how cracked the rock. */
        float at(boolean couloir, int y, int x, double along, double across) {
            int i = Math.floorDiv(y, K), j = Math.floorDiv(x, K);
            if (block == null || i != bi || j != bj) {
                bi = i;
                bj = j;
                Key key = new Key(stamp, i, j);
                synchronized (KEPT) {
                    block = KEPT.get(key);
                    if (block == null) {
                        block = new float[][]{new float[K * K], new float[K * K]};
                        for (float[] b : block) java.util.Arrays.fill(b, Float.NaN);
                        KEPT.put(key, block);
                    }
                }
            }
            float[] b = block[couloir ? 1 : 0];
            int o = (y - i * K) * K + x - j * K;
            float v = b[o];
            if (v == v) return v;
            double mx = (x + 0.5) * RES / PER, mz = (y + 0.5) * RES / PER;
            return b[o] = couloir ? zones.couloir(mx, mz, along, across) : zones.fracture(mx, mz, along, across);
        }
    }

    /** Lattice of the soils (native pixels). */
    private static final int L = 4;

    /**
     * Diffusivity, valley length and critical gradient of every cell from the rock province, the climate, the ice of
     * the last glaciation and the fractures of hard rock.
     *
     * <p>Valley lengths are set from lidar ground of known places averaged to 30 m and grown back with this model (see
     * the wiki): 12 to 14 m gives the spur spacing of the Gabilan Range and the Driftless Area, 9 m that of the rainy
     * Great Smoky Mountains (and, not used to set it, of the Oregon Coast Range), 3 m that of the White River Badlands.
     *
     * @return how much of the ground is badland (0..1) on the lattice, or null: none
     */
    private static float[] soils(WorldPipeline p, HillslopeEvolution.Input in, float[][] g, int nn, int pad, int i0, int j0,
                              int per, int n, float[] cut, Rocks rocks, long stamp) {
        int m = N / L + 1;
        float[] ice = GlacialSculpt.fields(p, i0 - pad, j0 - pad, i0 + N + pad, j0 + N + pad);
        float[] ld = new float[m * m], ll = new float[m * m], ls = new float[m * m], lh = new float[m * m], lt = new float[m * m];
        float[] cut3 = dissection(g[0], nn, pad, m);
        float[] clay = new float[m * m];
        boolean any = false;
        double[] al = new double[m * m], ac = new double[m * m];
        int sq = nn * nn;
        for (int a = 0; a < m; a++) {
            for (int b = 0; b < m; b++) {
                int r = Math.min(nn - 1, a * L + pad), c = Math.min(nn - 1, b * L + pad), q = r * nn + c, o = a * m + b;
                double mx = (j0 + b * L) * (double) RES, mz = (i0 + a * L) * (double) RES;
                float t = g[1][q], rain = Math.max(0f, g[1][2 * sq + q]);
                float pEff = effectiveRain(t, rain);
                // sparse plants and rare heavy storms: most dissected at 200 to 500 mm
                float lnp = (float) Math.log(Math.max(20f, pEff) / 330f) / 0.75f;
                float semi = (float) Math.exp(-lnp * lnp);
                float lc, sc, d = 0.005f, hard, bad = 0f, layers = 0f;
                switch (RockCountry.at(mx, g[0][q], mz, 30)) {
                    case SOFT_SEDIMENT -> {
                        lc = 11f - 7.8f * semi;     // badlands where it is dry
                        d = 0.005f - 0.0038f * semi;
                        sc = 1.2f + 0.6f * semi;    // bare clay crusts stand steeper than soil creeps
                        hard = 0f;
                        bad = semi;
                    }
                    case VOLCANIC -> { lc = 13f; sc = 1.8f; hard = 0.7f; }
                    case SANDSTONE -> { lc = 14f; sc = 1.7f; hard = 0.8f; layers = 1f; }
                    case LIMESTONE -> { lc = 15f + 7f * smoothstep(500f, 1100f, rain); sc = 1.8f; hard = 0.8f; layers = 1f; }
                    case GRANITE -> { lc = 16f; sc = 2.4f; hard = 1f; }
                    default -> {
                        // forested mountains in heavy rain: more water cuts closer hollows into steeper sides
                        float wet = smoothstep(1000f, 1500f, pEff);
                        lc = 13.5f - 1.5f * semi - 4.5f * wet;
                        sc = 1.4f - 0.2f * wet;
                        hard = 0.4f;
                        layers = 1f;
                    }
                }
                // frozen ground creeps and flows smooth; under true desert there is little water to cut
                lc *= 1f + 0.35f * smoothstep(1f, -7f, t) + 0.25f * smoothstep(120f, 40f, pEff);
                // ice wore the spurs down and left hard, bare rock
                if (ice != null) lc *= 1f + 0.5f * ice[q];
                // a plain has no hillsides for water to gather on: only rivers cut it, elsewhere
                int ru = Math.max(0, r - 2) * nn + c, rd = Math.min(nn - 1, r + 2) * nn + c, cl = r * nn + Math.max(0, c - 2), cr = r * nn + Math.min(nn - 1, c + 2);
                float gx = (g[0][cr] - g[0][cl]) / (4 * RES), gz = (g[0][rd] - g[0][ru]) / (4 * RES);
                float steep = (float) Math.sqrt(gx * gx + gz * gz), side = 0f;
                if (cut != null) {
                    int y = a * L * per, x = b * L * per, d2 = 2 * per, last = n - 1;
                    for (int v = Math.max(0, y - 3 * per); v <= Math.min(last, y + 3 * per); v += 2) {
                        for (int w = Math.max(0, x - 3 * per); w <= Math.min(last, x + 3 * per); w += 2) side = Math.max(side, -cut[v * n + w]);
                    }
                    double cx = in.z[Math.min(last, y) * n + Math.min(last, x + d2)] - in.z[Math.min(last, y) * n + Math.max(0, x - d2)];
                    double cz = in.z[Math.min(last, y + d2) * n + Math.min(last, x)] - in.z[Math.max(0, y - d2) * n + Math.min(last, x)];
                    steep = Math.max(steep, (float) (Math.sqrt(cx * cx + cz * cz) / (4 * RES)));
                }
                lc *= 1f + (2.5f - 2.2f * bad) * smoothstep(0.09f, 0.03f, steep);
                lc *= (float) Math.exp(0.22 * PATCH.GetNoise((float) (mx / 900.0), (float) (mz / 900.0)));
                clay[o] = bad;
                any |= bad > 0.05f;
                // a hillside as even as a ramp has seen no water run yet: there it runs for longer
                float age = AGE * smoothstep(CUT, EVEN, cut3[o]) * smoothstep(0.08f, 0.2f, steep) * smoothstep(WALL, HILL, steep);
                // a dip slope sheds its water down the bed it lies on, and stays even
                if (layers > 0f && age > 0f) age *= 1f - DIP * layers * smoothstep(0.94f, 0.99f, rocks.along(i0 + a * L, j0 + b * L, gx, gz));
                // nor has the side of a valley that was drawn as an even bank along its river
                age = (1f - bad) * Math.max(age, AGE * smoothstep(5f, 20f, side));
                ld[o] = d * (1f + age);
                ll[o] = lc;
                ls[o] = sc;
                // soil and weathered rock slide where they stand steeper than some 40 degrees; bare rock stands steeper
                lt[o] = Math.max(1.2f * steep, REST * (1f + REST_VARIES * PATCH.GetNoise((float) (mx / 400.0) - 23f, (float) (mz / 400.0) + 37f)) + 1.5f * hard * rocks.bare(i0 + a * L, j0 + b * L));
                lh[o] = hard;
                double[] f = RockFaces.foliation(mx, mz);
                al[o] = f[0];
                ac[o] = f[1];
            }
        }
        double[] start = in.z;
        Cracks cracks = new Cracks(stamp);
        in.d = new float[n * n];
        in.lc = new float[n * n];
        in.sc = new float[n * n];
        in.rest = new float[n * n];
        int lp = L * per;
        for (int r = 0; r < n; r++) {
            int a = Math.min(m - 2, r / lp);
            float u = (r - a * lp) / (float) lp;
            for (int c = 0; c < n; c++) {
                int b = Math.min(m - 2, c / lp), o = a * m + b, q = r * n + c;
                float v = (c - b * lp) / (float) lp;
                float w00 = (1 - u) * (1 - v), w01 = (1 - u) * v, w10 = u * (1 - v), w11 = u * v;
                in.d[q] = w00 * ld[o] + w01 * ld[o + 1] + w10 * ld[o + m] + w11 * ld[o + m + 1];
                in.rest[q] = w00 * lt[o] + w01 * lt[o + 1] + w10 * lt[o + m] + w11 * lt[o + m + 1];
                in.sc[q] = w00 * ls[o] + w01 * ls[o + 1] + w10 * ls[o + m] + w11 * ls[o + m + 1];
                float lc = w00 * ll[o] + w01 * ll[o + 1] + w10 * ll[o + m] + w11 * ll[o + m + 1];
                float hard = w00 * lh[o] + w01 * lh[o + 1] + w10 * lh[o + m] + w11 * lh[o + m + 1];
                if (hard > 0.05f && in.z[q] > 0) {
                    double along = w00 * al[o] + w01 * al[o + 1] + w10 * al[o + m] + w11 * al[o + m + 1];
                    double across = w00 * ac[o] + w01 * ac[o + 1] + w10 * ac[o + m] + w11 * ac[o + m + 1];
                    // K up in the fracture zones and down between them: Lc = (D/K)^(1/2)
                    float k = cracks.at(false, i0 * per + r, j0 * per + c, along, across) * 0.62f;
                    lc *= 1f + hard * ((float) (1.0 / Math.sqrt(k)) - 1f);
                }
                if (hard > 0.05f && r > 1 && c > 1 && r < n - 2 && c < n - 2) {
                    // rock too steep for soil: nothing creeps, so chutes stay narrow; water cuts as elsewhere, but
                    // down a wall it falls as a film or a spray and cuts little
                    double gx = (start[q + 2] - start[q - 2]) / (4 * RES / per), gz = (start[q + 2 * n] - start[q - 2 * n]) / (4 * RES / per);
                    float s = (float) Math.sqrt(gx * gx + gz * gz), soil = 1f - 0.7f * hard * smoothstep(0.65f, 1.3f, s);
                    in.d[q] *= soil;
                    lc *= (float) Math.sqrt(soil) * (1f + 1.2f * hard * smoothstep(1.4f, 2.2f, s));
                    if (s > 0.6f) {
                        double along = w00 * al[o] + w01 * al[o + 1] + w10 * al[o + m] + w11 * al[o + m + 1];
                        double across = w00 * ac[o] + w01 * ac[o + 1] + w10 * ac[o + m] + w11 * ac[o + m + 1];
                        float open = hard * smoothstep(0.6f, 1.1f, s) * cracks.at(true, i0 * per + r, j0 * per + c, along, across);
                        lc += open * (5f - lc);
                    }
                }
                in.lc[q] = lc;
            }
        }
        return any ? clay : null;
    }

    /**
     * How much longer (times {@code 1 + AGE}) the hills are run on a hillside with less than {@link #EVEN} m of relief below
     * 210 m (see {@link #dissection}), and nothing longer with {@link #CUT} m or more; walls steeper than {@link #WALL} keep
     * their shape, from {@link #HILL} on by degrees.
     */
    private static final float AGE = 2.5f, EVEN = 3f, CUT = 7f, HILL = 0.45f, WALL = 0.75f;
    /** How much of that is spared a slope that runs with the bedding. */
    private static final float DIP = 0.8f;
    /** Gradient at which soil and weathered rock slide, and by what share it differs from place to place. */
    private static final float REST = 0.88f, REST_VARIES = 0.3f;

    /**
     * How much relief (m, root mean square) the ground has below 210 m across, around each point of a lattice whose
     * points lie {@code step} pixels apart: 8 to 14 m on hillsides cut by hollows, 3 to 6 m on even ramps.
     */
    private static float[] dissection(float[] e, int nn, int pad, int m) {
        final int a = 3, b = 4;   // half widths (pixels) of the mean that is taken off and of the window
        double[] s = sums(e, nn, false);
        float[] hp = new float[nn * nn];
        for (int r = a; r < nn - a; r++) {
            for (int c = a; c < nn - a; c++) hp[r * nn + c] = e[r * nn + c] - (float) (box(s, nn, r, c, a) / ((2 * a + 1) * (2 * a + 1)));
        }
        s = sums(hp, nn, true);
        float[] out = new float[m * m];
        for (int i = 0; i < m; i++) {
            for (int j = 0; j < m; j++) {
                int r = Math.min(nn - 1 - a - b, i * L + pad), c = Math.min(nn - 1 - a - b, j * L + pad);
                out[i * m + j] = (float) Math.sqrt(Math.max(0, box(s, nn, r, c, b)) / ((2 * b + 1) * (2 * b + 1)));
            }
        }
        return out;
    }

    private static double[] sums(float[] a, int n, boolean squared) {
        double[] s = new double[(n + 1) * (n + 1)];
        for (int r = 0; r < n; r++) {
            double row = 0;
            for (int c = 0; c < n; c++) {
                double v = a[r * n + c];
                row += squared ? v * v : v;
                s[(r + 1) * (n + 1) + c + 1] = s[r * (n + 1) + c + 1] + row;
            }
        }
        return s;
    }

    private static double box(double[] s, int n, int r, int c, int k) {
        int w = n + 1;
        return s[(r + k + 1) * w + c + k + 1] - s[(r - k) * w + c + k + 1] - s[(r + k + 1) * w + c - k] + s[(r - k) * w + c - k];
    }

    /** The same rain does more in a cool climate than in a hot one. */
    private static float effectiveRain(float t, float rain) {
        return rain * Math.max(0.45f, Math.min(1.5f, 1f - 0.035f * (t - 10f)));
    }

    private static final FastNoiseLite PATCH = noise(63_119), LATERAL = noise(63_331);

    private static FastNoiseLite noise(int seed) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(2);
        return n;
    }

    /** About a normal deviate of an absolute cell. */
    private static double bell(long i, long j) {
        long h = i * 0x9E3779B97F4A7C15L ^ j * 0xC2B2AE3D27D4EB4FL ^ 0x7A3D11L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return ((h & 0xFFFF) + (h >>> 16 & 0xFFFF) + (h >>> 32 & 0xFFFF) + (h >>> 48)) / 65536.0 * 1.73 - 3.46;
    }

    /**
     * The ground (m) the hill model makes on a window of points (rows z0.., columns x0.., h x w; {@code unit} of them to a
     * native pixel: the blocks at the world's scale), and in {@code known} how much of it is the model's (0 where the
     * blocks around are flat and were not solved).
     */
    private static float[] hillWindow(WorldPipeline p, RiverRouter rivers, float[] known, boolean[] need, int z0, int x0, int h, int w, int unit, int scale, long stamp) {
        final int per = PER, bs = B * per, k = (B + 2 * O) * per;
        final double g = unit / (double) per;   // points to a cell
        // cells covering the window, with the bicubic's reach
        int a0 = (int) Math.floor(z0 / g) - 2, a1 = (int) Math.floor((z0 + h) / g) + 3;
        int b0 = (int) Math.floor(x0 / g) - 2, b1 = (int) Math.floor((x0 + w) / g) + 3;
        int ch = a1 - a0, cw = b1 - b0, ov = O * per, sh = SHIFT * per;
        float[] cells = new float[ch * cw], sum = new float[ch * cw], fine = null;
        for (int bi = Math.floorDiv(a0 - sh - ov, bs); bi <= Math.floorDiv(a1 - 1 - sh + ov, bs); bi++) {
            for (int bj = Math.floorDiv(b0 - sh - ov, bs); bj <= Math.floorDiv(b1 - 1 - sh + ov, bs); bj++) {
                int oa = bi * bs + sh - ov, ob = bj * bs + sh - ov;
                int r0 = Math.max(a0, oa), r1 = Math.min(a1, oa + k), c0 = Math.max(b0, ob), c1 = Math.min(b1, ob + k);
                if (r0 >= r1 || c0 >= c1) continue;
                if (need != null && !any(need, h / unit, w / unit, bi * B + SHIFT - O - z0 / unit, bj * B + SHIFT - O - x0 / unit)) continue;
                Block block = hills(p, rivers, bi, bj, scale, stamp);
                if (block == null) continue;
                if (block.rills != null && unit == scale) {
                    if (fine == null) fine = new float[4 * ch * cw];
                    for (int r = 2 * r0; r < 2 * r1; r++) {
                        float wr = weight(r - 2 * oa, 2 * k, 2 * ov);
                        for (int c = 2 * c0; c < 2 * c1; c++) {
                            fine[(r - 2 * a0) * 2 * cw + c - 2 * b0] += wr * weight(c - 2 * ob, 2 * k, 2 * ov)
                                    * block.rills[(r - 2 * oa) * 2 * k + c - 2 * ob];
                        }
                    }
                }
                float[] d = block.ground;
                for (int r = r0; r < r1; r++) {
                    float wr = weight(r - oa, k, ov);
                    for (int c = c0; c < c1; c++) {
                        float q = wr * weight(c - ob, k, ov);
                        cells[(r - a0) * cw + c - b0] += q * d[(r - oa) * k + c - ob];
                        sum[(r - a0) * cw + c - b0] += q;
                    }
                }
            }
        }
        float[] out = sample(cells, ch, cw, a0, b0, g, z0, x0, h, w);
        sample(sum, known, ch, cw, a0, b0, g, z0, x0, h, w);
        if (fine != null) {
            float[] rills = sample(fine, 2 * ch, 2 * cw, 2 * a0, 2 * b0, g / 2, z0, x0, h, w);
            for (int q = 0; q < out.length; q++) out[q] += rills[q];
        }
        return out;
    }

    /** Whether one of the h x w pixels in need lies on the block, with its blend band, whose first pixel is (r0, c0). */
    private static boolean any(boolean[] need, int h, int w, int r0, int c0) {
        for (int r = Math.max(0, r0); r < Math.min(h, r0 + B + 2 * O); r++) {
            for (int c = Math.max(0, c0); c < Math.min(w, c0 + B + 2 * O); c++) if (need[r * w + c]) return true;
        }
        return false;
    }

    private static float[] sample(float[] cells, int ch, int cw, int a0, int b0, double g, int z0, int x0, int h, int w) {
        float[] out = new float[h * w];
        sample(cells, out, ch, cw, a0, b0, g, z0, x0, h, w);
        return out;
    }

    /** Cells of g blocks (first at cell row a0, column b0) read at blocks. */
    private static void sample(float[] cells, float[] out, int ch, int cw, int a0, int b0, double g, int z0, int x0, int h, int w) {
        float[] tmp = new float[ch * w];
        int[] at = new int[Math.max(h, w)];
        float[][] kr = new float[Math.max(h, w)][];
        stencil(x0, w, g, b0, at, kr);
        for (int r = 0; r < ch; r++) {
            for (int c = 0; c < w; c++) {
                int o = r * cw + at[c];
                float[] q = kr[c];
                tmp[r * w + c] = q[0] * cells[o] + q[1] * cells[o + 1] + q[2] * cells[o + 2] + q[3] * cells[o + 3];
            }
        }
        stencil(z0, h, g, a0, at, kr);
        for (int r = 0; r < h; r++) {
            int o = at[r] * w;
            float[] q = kr[r];
            for (int c = 0; c < w; c++) {
                out[r * w + c] = q[0] * tmp[o + c] + q[1] * tmp[o + w + c] + q[2] * tmp[o + 2 * w + c] + q[3] * tmp[o + 3 * w + c];
            }
        }
    }

    /** Cubic B-spline weights (no overshoot) of blocks x0.. on cells of g blocks: first cell (from b0) and four weights. */
    private static void stencil(int x0, int n, double g, int b0, int[] at, float[][] k) {
        for (int c = 0; c < n; c++) {
            double u = (x0 + c + 0.5) / g - 0.5;
            int i = (int) Math.floor(u);
            float t = (float) (u - i), t2 = t * t, t3 = t2 * t;
            at[c] = i - 1 - b0;
            // half way between interpolation (sharp) and the B-spline (smooth): keeps valley floors, draws no facets
            float s0 = (1 - 3 * t + 3 * t2 - t3) / 6f, s1 = (4 - 6 * t2 + 3 * t3) / 6f;
            float s2 = (1 + 3 * t + 3 * t2 - 3 * t3) / 6f, s3 = t3 / 6f;
            float c0 = 0.5f * (-t3 + 2 * t2 - t), c1 = 0.5f * (3 * t3 - 5 * t2 + 2);
            float c2 = 0.5f * (-3 * t3 + 4 * t2 + t), c3 = 0.5f * (t3 - t2);
            k[c] = new float[]{0.5f * (s0 + c0), 0.5f * (s1 + c1), 0.5f * (s2 + c2), 0.5f * (s3 + c3)};
        }
    }

    /** Partition-of-unity weight at cell u of a block's k cells. */
    private static float weight(int u, int k, int ov) {
        return smoothstep(0, 1, (u + 0.5f) / (2f * ov)) * smoothstep(0, 1, (k - u - 0.5f) / (2f * ov));
    }

    // ------------------------------------------------------------------------------------------ rock

    /** The rock on a block of RB x RB lattice points. */
    private static final class RockBlock {
        final RockFaces.Rock[] rock = new RockFaces.Rock[RB * RB];
        /** Mean slope of the hillside and how far its beds show (0..1). */
        final float[] slope = new float[RB * RB], bare = new float[RB * RB];
        /** Gradient of the hillside along x and z, how far (0..1) one pile of beds lies all around, and how dry it is. */
        final float[] gx = new float[RB * RB], gz = new float[RB * RB], one = new float[RB * RB], dry = new float[RB * RB];
        /** Lowest and highest smooth ground (m) within {@link #AROUND} native pixels. */
        final float[] low = new float[RB * RB], high = new float[RB * RB];
        /** Rise of the hillside per metre along and across the foliation. */
        final float[] ga = new float[RB * RB], gb = new float[RB * RB];
        /** Slopes from which the beds begin to show, and show fully. */
        final float[] from = new float[RB * RB], full = new float[RB * RB];
        /** Rise of the beds (m/m) along x and z at the ground, where the rock has a history; else null. */
        float[] riseX, riseZ;
        /** A point: thirteen numbers, a reference, and its rock. */
        static final long BYTES = RB * RB * (13 * 4 + 4 + 48L);
    }

    private static RockBlock rocks(WorldPipeline p, int bi, int bj, int scale, long stamp) {
        Key key = new Key(stamp, bi, bj);
        synchronized (ROCKS) {
            RockBlock b = ROCKS.get(key);
            if (b != null) return b;
        }
        long t0 = System.nanoTime();
        int edge = 2 * S;   // lattice points around, to see where the pile of beds changes
        int R = LandformMetrics.R_LARGE, pad = Math.max(R, SMOOTH) + edge + 1;
        int i0 = bi * RB * S, j0 = bj * RB * S, n = RB * S + 2 * pad;
        float[][] g = p.getRelief(i0 - pad, j0 - pad, i0 - pad + n, j0 - pad + n);
        float[] e = g[0];
        float[] smooth = blur(e, n, 1.5);
        double[] sum = new double[(n + 1) * (n + 1)];
        for (int r = 0; r < n; r++) {
            double row = 0;
            for (int c = 0; c < n; c++) {
                row += e[r * n + c];
                sum[(r + 1) * (n + 1) + c + 1] = sum[r * (n + 1) + c + 1] + row;
            }
        }
        int m = RB + 4;
        final boolean history = WorldRock.history();
        final RockField field = history ? com.github.xandergos.terraindiffusionmc.worldgen.rock.Rocks.history() : null;
        final Rock told = history ? new Rock() : null;
        RockFaces.Rock[] all = new RockFaces.Rock[m * m];
        for (int a = 0; a < m; a++) {
            for (int b = 0; b < m; b++) {
                int r = pad + (a - 2) * S, c = pad + (b - 2) * S;
                if (history) {
                    all[a * m + b] = RockFaces.joints((j0 + (b - 2) * S + 0.5) * RES, (i0 + (a - 2) * S + 0.5) * RES);
                    continue;
                }
                double tot = sum[(r + R + 1) * (n + 1) + c + R + 1] - sum[(r - R) * (n + 1) + c + R + 1]
                        - sum[(r + R + 1) * (n + 1) + c - R] + sum[(r - R) * (n + 1) + c - R];
                float regional = (float) (tot / ((2 * R + 1) * (2 * R + 1)));
                all[a * m + b] = RockFaces.rock((j0 + (b - 2) * S) * scale + scale / 2, (i0 + (a - 2) * S) * scale + scale / 2,
                        e[r * n + c], regional);
            }
        }
        RockBlock out = new RockBlock();
        if (history) {
            out.riseX = new float[RB * RB];
            out.riseZ = new float[RB * RB];
        }
        for (int a = 0; a < RB; a++) {
            for (int b = 0; b < RB; b++) {
                int r = pad + a * S, c = pad + b * S, q = r * n + c, o = a * RB + b;
                float gx = (smooth[q + 1] - smooth[q - 1]) / (2 * RES), gz = (smooth[q + n] - smooth[q - n]) / (2 * RES);
                float s = (float) Math.sqrt(gx * gx + gz * gz);
                int here = (a + 2) * m + b + 2;
                RockFaces.Rock k = all[here];
                double ax = all[here + 1].along - all[here - 1].along, az = all[here + m].along - all[here - m].along;
                double bx = all[here + 1].across - all[here - 1].across, bz = all[here + m].across - all[here - m].across;
                double det = ax * bz - az * bx, over = 2 * S * RES;
                if (Math.abs(det) > 0.04 * over * over) {
                    out.ga[o] = (float) ((gx * bz - gz * bx) * over / det);
                    out.gb[o] = (float) ((gz * ax - gx * az) * over / det);
                }
                int same = 0;
                boolean border = false;   // another pile next to this point: nothing of the beds shows where one takes over
                for (int da = 0; da < 5; da++) {
                    for (int db = 0; db < 5; db++) {
                        if (all[(a + da) * m + b + db].pile == k.pile) same++;
                        else border |= da > 0 && da < 4 && db > 0 && db < 4;
                    }
                }
                float t = g[1][q], dry = smoothstep(950f, 350f, effectiveRain(t, Math.max(0f, g[1][2 * n * n + q])));
                float cold = smoothstep(5f, -2f, t);
                boolean mantled = RockFaces.mantled(k.pile);
                float one = border ? 0f : smoothstep(0.55f, 1f, same / 25f);
                if (history) {
                    field.at((j0 + b * S + 0.5) * RES, e[q], (i0 + a * S + 0.5) * RES, RockField.KIND | RockField.PLANE | RockField.FAULT, told);
                    boolean bedless = RockFaces.bedless(told.kind);
                    mantled = !bedless && told.kind.group == RockKind.Group.METAMORPHIC;
                    if (told.layered && Math.abs(told.ny) > 0.05f) {
                        out.riseX[o] = -told.nx / told.ny;
                        out.riseZ[o] = -told.nz / told.ny;
                    }
                    // steep beds make ridges, not benches; and beside a fault the beds of the one side are not those of the other
                    if (!bedless) one *= smoothstep((float) Math.cos(Math.toRadians(35)), (float) Math.cos(Math.toRadians(15)), Math.abs(told.ny));
                    if (told.fault != null) one *= 1f - smoothstep(5f, 25f, (float) told.fault.slip()) * smoothstep(75f, 15f, told.faultDistance);
                }
                float grass = mantled ? 0.35f * dry : dry;
                // soil hides the beds: on gentle slopes in dry country, on steep ones under forest; frost keeps high ground bare
                float lo = Math.min(0.52f - 0.28f * grass, 0.52f - 0.15f * cold), hi = Math.min(1.0f - 0.5f * grass, 1.0f - 0.25f * cold);
                float mn = Float.MAX_VALUE, mx = -Float.MAX_VALUE;
                for (int da = -AROUND; da <= AROUND; da++) {
                    for (int db = -AROUND; db <= AROUND; db++) {
                        if (da * da + db * db > AROUND * AROUND + 1) continue;
                        float v = smooth[q + da * n + db];
                        mn = Math.min(mn, v);
                        mx = Math.max(mx, v);
                    }
                }
                out.from[o] = lo;
                out.full[o] = hi;
                out.low[o] = mn;
                out.high[o] = mx;
                out.rock[o] = k;
                out.slope[o] = s;
                out.gx[o] = gx;
                out.gz[o] = gz;
                out.dry[o] = dry;
                out.one[o] = one;
                out.bare[o] = smoothstep(lo, hi, s) * out.one[o];
            }
        }
        TIMES[2] += System.nanoTime() - t0;
        synchronized (ROCKS) {
            ROCKS.put(key, out);
        }
        return out;
    }

    private static float[] blur(float[] a, int n, double sd) {
        int r = SMOOTH;
        float[] k = new float[2 * r + 1], t = new float[n * n], o = new float[n * n];
        float s = 0;
        for (int i = -r; i <= r; i++) s += k[i + r] = (float) Math.exp(-0.5 * i * i / (sd * sd));
        for (int i = 0; i <= 2 * r; i++) k[i] /= s;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                float v = 0;
                for (int d = -r; d <= r; d++) v += k[d + r] * a[y * n + Math.max(0, Math.min(n - 1, x + d))];
                t[y * n + x] = v;
            }
        }
        for (int y = 0; y < n; y++) {
            for (int d = -r; d <= r; d++) {
                int yy = Math.max(0, Math.min(n - 1, y + d)) * n;
                float kd = k[d + r];
                for (int x = 0; x < n; x++) o[y * n + x] += kd * t[yy + x];
            }
        }
        return o;
    }

    /**
     * The rock lattice over a window, read at any place in native pixels with quadratic B-splines: cliffs follow it, and
     * a bilinear reading would show its cells as creases. Places are best read row by row.
     */
    static final class Rocks {
        private static final int SLOPE = 0, BARE = 1, LOW = 2, HIGH = 3, TOP = 4, SHEET = 5, DATUM = 6, GX = 7, GZ = 8, ONE = 9, DRY = 10, FROM = 11, FULL = 12, GA = 13, GB = 14, FIELDS = 15;
        private final int a0, b0, nb;
        /** Fields of the lattice points, {@code FIELDS} to a point, and their foliation coordinates, two to a point. */
        private final float[] f;
        private final double[] fol;
        private final int[] pile;
        /** Where the rock has a history: its beds under each lattice point, once asked for, the ground's heights they are made for, and their rise at the ground. */
        private final boolean history = WorldRock.history();
        private final WallColumn[] columns;
        private final float[] rises;
        private final long stamp;
        /** Whether another pile of beds lies within one point. */
        private final boolean[] mixed;
        // the row being read: its place and the fields and foliation of the lattice columns on it
        private double row = Double.NaN;
        private int near;
        /** Weights of the lattice rows above, nearest and below. */
        private float up, mid, down;
        private final float[] rf;
        private final double[] rfol;

        Rocks(WorldPipeline p, double i0, double j0, double i1, double j1, int scale, long stamp) {
            a0 = (int) Math.floor((i0 - 0.5) / S + 0.5) - 1;
            b0 = (int) Math.floor((j0 - 0.5) / S + 0.5) - 1;
            int na = (int) Math.floor((i1 - 0.5) / S + 0.5) + 2 - a0;
            nb = (int) Math.floor((j1 - 0.5) / S + 0.5) + 2 - b0;
            f = new float[na * nb * FIELDS];
            fol = new double[na * nb * 2];
            pile = new int[na * nb];
            mixed = new boolean[na * nb];
            columns = history ? new WallColumn[na * nb] : null;
            rises = history ? new float[na * nb * 2] : null;
            this.stamp = stamp;
            rf = new float[nb * FIELDS];
            rfol = new double[nb * 2];
            for (int bi = Math.floorDiv(a0, RB); bi <= Math.floorDiv(a0 + na - 1, RB); bi++) {
                for (int bj = Math.floorDiv(b0, RB); bj <= Math.floorDiv(b0 + nb - 1, RB); bj++) {
                    RockBlock k = rocks(p, bi, bj, scale, stamp);
                    for (int a = Math.max(a0, bi * RB); a < Math.min(a0 + na, (bi + 1) * RB); a++) {
                        for (int b = Math.max(b0, bj * RB); b < Math.min(b0 + nb, (bj + 1) * RB); b++) {
                            int s = (a - bi * RB) * RB + b - bj * RB, o = (a - a0) * nb + b - b0, q = o * FIELDS;
                            RockFaces.Rock r = k.rock[s];
                            f[q + SLOPE] = k.slope[s];
                            f[q + BARE] = k.bare[s];
                            f[q + LOW] = k.low[s];
                            f[q + HIGH] = k.high[s];
                            f[q + TOP] = r.crystalTop;
                            f[q + SHEET] = r.crystalDatum;
                            f[q + DATUM] = r.datum;
                            f[q + GX] = k.gx[s];
                            f[q + GZ] = k.gz[s];
                            f[q + ONE] = k.one[s];
                            f[q + DRY] = k.dry[s];
                            f[q + FROM] = k.from[s];
                            f[q + FULL] = k.full[s];
                            f[q + GA] = k.ga[s];
                            f[q + GB] = k.gb[s];
                            pile[o] = r.pile;
                            fol[2 * o] = r.along;
                            fol[2 * o + 1] = r.across;
                            if (history) {
                                rises[2 * o] = k.riseX[s];
                                rises[2 * o + 1] = k.riseZ[s];
                            }
                        }
                    }
                }
            }
            for (int a = 1; a < na - 1; a++) {
                for (int b = 1; b < nb - 1; b++) {
                    int o = a * nb + b;
                    for (int d = -1; d <= 1; d++) {
                        for (int e = -1; e <= 1; e++) mixed[o] |= pile[o + d * nb + e] != pile[o];
                    }
                }
            }
        }

        /** The steepest hillside (rise over run) there is at a lattice point: no place read is steeper before {@link #steepen}. */
        float steepest() {
            float s = 0f;
            for (int q = SLOPE; q < f.length; q += FIELDS) s = Math.max(s, f[q]);
            return s;
        }

        /** Mean slope of the hillside, share of the beds that shows, and foliation coordinates at a place. */
        float hillside, show;
        /** Gradient of the hillside along x and z. */
        float gx, gz;
        private float one, dry;
        /** Rise of the hillside per metre along and across the foliation, and how much relief it has already (m). */
        float ga, gb;
        private int near0;
        /** Valley floor and summit near a place (m). */
        float floor, crest;
        double along, across;

        /** Top of the unbedded rock and datum of its ledges, datum of the pile of beds and which pile it is. */
        private float top, sheet, datum;
        private int beds;
        /** World metres of the place. */
        private double mx, mz;
        /** Column of the lattice nearest to the place, and the weights of the ones before, at and after it. */
        private int column;
        private float before, middle, after;

        private void row(double i) {
            row = i;
            mz = i * RES;
            double u = (i - 0.5) / S - a0;
            int a = (int) (u + 0.5);
            float t = (float) (u - a), w0 = 0.5f * (0.5f - t) * (0.5f - t), w1 = 0.75f - t * t, w2 = 0.5f * (0.5f + t) * (0.5f + t);
            near = a * nb;
            up = w0;
            mid = w1;
            down = w2;
            int n = nb * FIELDS, o = near * FIELDS;
            for (int q = 0; q < n; q++) rf[q] = w0 * f[o - n + q] + w1 * f[o + q] + w2 * f[o + n + q];
            n = 2 * nb;
            o = near * 2;
            for (int q = 0; q < n; q++) rfol[q] = w0 * fol[o - n + q] + w1 * fol[o + q] + w2 * fol[o + n + q];
        }

        /** Reads the lattice at native row i, column j (pixel centres at + 0.5). */
        void at(double i, double j) {
            if (i != row) row(i);
            mx = j * RES;
            double v = (j - 0.5) / S - b0;
            int b = (int) (v + 0.5);
            float t = (float) (v - b), w0 = 0.5f * (0.5f - t) * (0.5f - t), w1 = 0.75f - t * t, w2 = 0.5f * (0.5f + t) * (0.5f + t);
            int q = b * FIELDS, l = q - FIELDS, r = q + FIELDS;
            near0 = q;
            column = b;
            before = w0;
            middle = w1;
            after = w2;
            hillside = w0 * rf[l + SLOPE] + w1 * rf[q + SLOPE] + w2 * rf[r + SLOPE];
            show = w0 * rf[l + BARE] + w1 * rf[q + BARE] + w2 * rf[r + BARE];
            floor = w0 * rf[l + LOW] + w1 * rf[q + LOW] + w2 * rf[r + LOW];
            crest = w0 * rf[l + HIGH] + w1 * rf[q + HIGH] + w2 * rf[r + HIGH];
            top = w0 * rf[l + TOP] + w1 * rf[q + TOP] + w2 * rf[r + TOP];
            sheet = w0 * rf[l + SHEET] + w1 * rf[q + SHEET] + w2 * rf[r + SHEET];
            gx = w0 * rf[l + GX] + w1 * rf[q + GX] + w2 * rf[r + GX];
            gz = w0 * rf[l + GZ] + w1 * rf[q + GZ] + w2 * rf[r + GZ];
            one = w0 * rf[l + ONE] + w1 * rf[q + ONE] + w2 * rf[r + ONE];
            dry = w0 * rf[l + DRY] + w1 * rf[q + DRY] + w2 * rf[r + DRY];
            ga = w0 * rf[l + GA] + w1 * rf[q + GA] + w2 * rf[r + GA];
            gb = w0 * rf[l + GB] + w1 * rf[q + GB] + w2 * rf[r + GB];
            // no bed shows where the pile changes (see one), so the nearest pile alone will do there
            int o = near + b;
            beds = pile[o];
            datum = mixed[o] ? own(o, w0, w1, w2) : w0 * rf[l + DATUM] + w1 * rf[q + DATUM] + w2 * rf[r + DATUM];
            q = 2 * b;
            along = w0 * rfol[q - 2] + w1 * rfol[q] + w2 * rfol[q + 2];
            across = w0 * rfol[q - 1] + w1 * rfol[q + 1] + w2 * rfol[q + 3];
        }

        /** The datum read from those points around lattice point o that lie on its pile, so that it goes on without a step beside it. */
        private float own(int o, float w0, float w1, float w2) {
            float sum = 0f, all = 0f;
            for (int d = -1; d <= 1; d++) {
                float wr = d < 0 ? up : d > 0 ? down : mid;
                for (int e = -1; e <= 1; e++) {
                    int k = o + d * nb + e;
                    if (pile[k] != pile[o]) continue;
                    float w = wr * (e < 0 ? w0 : e > 0 ? w2 : w1);
                    sum += w * f[k * FIELDS + DATUM];
                    all += w;
                }
            }
            return sum / all;
        }

        /** The beds under lattice point o. */
        private WallColumn column(int o) {
            WallColumn k = columns[o];
            if (k != null) return k;
            Key key = new Key(stamp, a0 + o / nb, b0 + o % nb);
            synchronized (COLUMNS) {
                k = COLUMNS.get(key);
            }
            if (k == null) {
                k = WallColumn.of(com.github.xandergos.terraindiffusionmc.worldgen.rock.Rocks.history(), (key.bj * S + 0.5) * RES, (key.bi * S + 0.5) * RES,
                        f[o * FIELDS + LOW], f[o * FIELDS + HIGH]);
                synchronized (COLUMNS) {
                    COLUMNS.put(key, k);
                }
            }
            return columns[o] = k;
        }

        /**
         * What the beds say at height e (m) of the place read last: {@link #MOVES} or a kind of {@link WallColumn}, from the nine
         * points around it. Each is asked where the bed that lies at that height here lies there, so a ledge follows its bed.
         */
        private float beds(int what, float e, float thin) {
            float sum = 0f;
            for (int d = -1; d <= 1; d++) {
                float wr = d < 0 ? up : d > 0 ? down : mid;
                for (int c = -1; c <= 1; c++) {
                    float w = wr * (c < 0 ? before : c > 0 ? after : middle);
                    int o = near + d * nb + column + c;
                    WallColumn k = column(o);
                    float y = e - k.rise(e, mx - ((b0 + o % nb) * S + 0.5) * RES, mz - ((a0 + o / nb) * S + 0.5) * RES);
                    sum += w * (what == MOVES ? k.move(y, hillside, thin) : k.kind(what, y));
                }
            }
            return sum;
        }

        private static final int MOVES = -1;

        /** How far (0..1) the rock at height e (m) has beds that shape it. */
        private float bedded(float e) {
            return history ? 1f - beds(WallColumn.BEDLESS, e, 0f) : beds <= 0 ? 0f : smoothstep(-10f, 25f, e - top);
        }

        /** How weak the rock at height e (m) is, and how good a cap (0..1). */
        private float weakness(float e) {
            return history ? beds(WallColumn.WEAK, e, 0f) : RockFaces.weakness(beds, datum - e);
        }

        private float cap(float e) {
            return history ? beds(WallColumn.CAP, e, 0f) : RockFaces.cap(beds, datum - e);
        }

        private int nearest(double i, double j) {
            return ((int) Math.round((i - 0.5) / S) - a0) * nb + (int) Math.round((j - 0.5) / S) - b0;
        }

        /** Share (0..1) of the beds that shows at the lattice point nearest to native pixel (i, j). */
        float bare(double i, double j) {
            return f[nearest(i, j) * FIELDS + BARE];
        }

        /** Cosine of the angle between the bedding near native pixel (i, j) and ground that rises by gx, gz (m/m) along x and z. */
        float along(double i, double j, float gx, float gz) {
            int o = nearest(i, j);
            if (history) {
                float rx = rises[2 * o], rz = rises[2 * o + 1];
                return (1 + gx * rx + gz * rz) / (float) Math.sqrt((1 + gx * gx + gz * gz) * (1 + rx * rx + rz * rz));
            }
            float dx = (f[(o + 1) * FIELDS + DATUM] - f[(o - 1) * FIELDS + DATUM]) / (2 * S * RES);
            float dz = (f[(o + nb) * FIELDS + DATUM] - f[(o - nb) * FIELDS + DATUM]) / (2 * S * RES);
            return (1 + gx * dx + gz * dz) / (float) Math.sqrt((1 + gx * gx + gz * gz) * (1 + dx * dx + dz * dz));
        }

        /**
         * The place read last lies on ground a river has cut: its hillside is at least {@code slope} steep, by a share
         * {@code by} (0..1), and what it stands over is the water at height {@code level} (m).
         */
        void steepen(float slope, float by, float level) {
            if (slope > hillside) hillside += by * (slope - hillside);
            float s = smoothstep(rf[near0 + FROM], rf[near0 + FULL], slope) * one;
            if (s > show) show += by * (s - show);
            floor = Math.min(floor, level);
        }

        /** How hard and bare the rock at height e (m) is where ice has cleaned it: 1 for unbedded rock, less for beds. */
        float hard(float e) {
            return 1f - 0.85f * soft(e);
        }

        /** Whether the rock at height e (m) is bedded, so that ice made till of it (0..1). */
        float soft(float e) {
            return history ? bedded(e) : smoothstep(-10f, 25f, e - top);
        }

        /**
         * What part (0..1) of the scree a hard cliff in moist country would shed is missing here at height e (m): clay and
         * shale fall to fines that wash away, and deserts have little frost and water to break rock.
         */
        float crumbles(float e) {
            float bedded = bedded(e), fines = bedded <= 0f ? 0f : bedded * weakness(e);
            return 1f - (1f - fines) * (1f - 0.7f * dry);
        }

        /** Share (0..1) by which beds at height e (m) keep sharp rims: in dry country, where no soil creeps over them. */
        float caps(float e) {
            float bedded = bedded(e);
            return bedded <= 0f ? CAP_PLAIN : (1f - bedded) * CAP_PLAIN + bedded * dry * one * cap(e);
        }

        /** Moves the ground at height e (m) by d (m), but not into the valley floor or over the summit near by. */
        float within(float e, float d) {
            float room = d < 0f ? 0.6f * (e - floor) : 0.6f * (crest - e);
            return room <= 0f ? 0f : room * (float) Math.tanh(d / room);
        }

        /** Share (0..1) by which the ground at height e (m) turns into even faces along its joints: hard beds fully, clay and shale not at all. */
        float jointed(float e) {
            float bedded = bedded(e);
            return bedded <= 0f ? EVEN_PLAIN : (1f - bedded) * EVEN_PLAIN + bedded * EVEN_IN_BEDS * (1f - smoothstep(0.35f, 0.75f, weakness(e)));
        }

        /** How far (0..1) the rock at height e (m) is one without beds. */
        float plain(float e) {
            return 1f - bedded(e);
        }

        /** Whether the rock at height e (m) is a thick sandstone whose joints stand far apart. */
        boolean thickSandstone(float e) {
            if (history) return column(near + column).thickSandstone(e);
            return beds > 0 && e > top && RockFaces.thickSandstone(beds, datum - e);
        }

        /** Share (0..1) by which the rock at height e (m) breaks in great faces along its joints. */
        float massive(float e) {
            float bedded = bedded(e);
            return smoothstep(TALL, 1.8f, hillside) * ((1f - bedded) + bedded * GREAT_IN_BEDS);
        }

        /** How readily the rock at height e (m) fails in slides (0..1). */
        float weak(float e) {
            if (history ? one * (1f - 0.85f * dry) <= 0f : beds <= 0) return 0f;
            return one * (1f - 0.85f * dry) * bedded(e) * weakness(e);
        }

        /**
         * How far the ground at height e (m) moves to stand in cliffs and benches where the beds show fully. It cannot
         * sink into the valley floor or rise over the summit near by: benches run out where the slope they are cut in ends.
         * Thin beds show by {@code thin} at most (0..1): they are lost under the soil of gentle ground.
         *
         * @param ahead how far (m) the joint-bounded blocks here stand ahead of the line of the ledges, or behind it:
         *              a rim runs from joint to joint, in corners, not along a smooth contour
         */
        float bench(float e, float thin, float ahead) {
            float d = move(e + ahead, thin), room = d < 0f ? 0.6f * (e - floor) : 0.6f * (crest - e);
            if (room <= 0f) return 0f;
            return room * (float) Math.tanh(d / room);
        }

        private float move(float e, float thin) {
            float bedded = history ? bedded(e) : smoothstep(-10f, 25f, e - top), d = 0f;
            if (history && bedded > 0f) {
                // (nothing swells or thins here but what does so in the rock: the cliff has to stand in its bed)
                d += bedded * RockFaces.outcrop(mx, mz, -e) * beds(MOVES, e, thin * Math.min(1f, 0.6f * dry + RockFaces.ledges(mx, mz, -e, hillside)));
            } else if (bedded > 0f && beds > 0) {
                float depth = (float) RockFaces.evenDepth(mx, mz, datum - e);
                d += bedded * RockFaces.outcrop(mx, mz, depth)
                        * RockFaces.displacement(beds, depth, hillside, thin * Math.min(1f, 0.6f * dry + RockFaces.ledges(mx, mz, depth, hillside)));
            }
            if (bedded < 1f) {
                float wall = smoothstep(0.7f, 1.2f, hillside);
                float level = wall * RockFaces.sheeting(mx, mz, e), lean = smoothstep(0.85f, 1.35f, hillside) * RockFaces.ramps(mx, mz, e, level);
                float ledges = thin * RockFaces.ledges(mx, mz, sheet - e, hillside);
                if (level > 0f) d += (1f - bedded) * level * RockFaces.displacement(0, sheet - e, hillside, ledges);
                if (lean > 0f) d += (1f - bedded) * lean * RockFaces.displacement(RockFaces.RAMPS, RockFaces.rampDatum(mx, mz, along, across) - e, hillside, ledges);
            }
            return d;
        }
    }

    /** Differences along a hillside in how far its beds stand out (-1..1). */
    private static float lateral(double mx, double mz) {
        return LATERAL.GetNoise((float) (mx / 190.0), (float) (mz / 190.0));
    }

    /**
     * Noises that change over 80 m and more, on a lattice of the world some 15 m wide and read between its points: the
     * bends of the joints, {@link #lateral}, where slides lie and how their ground is bent.
     */
    private static final class Slow {
        private static final int SIDE = RockFaces.BENDS, LOOSE = SIDE + 1, WX = SIDE + 2, WZ = SIDE + 3, FIELDS = SIDE + 4;
        private final int step, a0, b0, nb;
        private final float[] f, row;
        /** The values at the place read last. */
        final float[] v = new float[FIELDS];

        Slow(int z0, int x0, int h, int w, float bm) {
            step = Math.max(1, Math.round(15f / bm));
            a0 = Math.floorDiv(z0, step);
            b0 = Math.floorDiv(x0, step);
            int na = Math.floorDiv(z0 + h, step) + 2 - a0;
            nb = Math.floorDiv(x0 + w, step) + 2 - b0;
            f = new float[na * nb * FIELDS];
            row = new float[nb * FIELDS];
            for (int a = 0; a < na; a++) {
                for (int b = 0; b < nb; b++) {
                    int o = (a * nb + b) * FIELDS;
                    double mx = (b0 + b) * (double) step * bm, mz = (a0 + a) * (double) step * bm;
                    RockFaces.bends(mx, mz, f, o);
                    f[o + SIDE] = lateral(mx, mz);
                    f[o + LOOSE] = smoothstep(-0.25f, 0.15f, PATCH.GetNoise((float) (mx / 640.0) - 37f, (float) (mz / 640.0) + 11f));
                    f[o + WX] = 9f * LATERAL.GetNoise((float) (mx / 120.0) + 61f, (float) (mz / 120.0));
                    f[o + WZ] = 9f * LATERAL.GetNoise((float) (mx / 120.0), (float) (mz / 120.0) - 47f);
                }
            }
        }

        void row(int z) {
            int a = Math.floorDiv(z, step), o = (a - a0) * nb * FIELDS, n = nb * FIELDS;
            float t = (z - a * step + 0.5f) / step;
            for (int q = 0; q < n; q++) row[q] = f[o + q] + t * (f[o + n + q] - f[o + q]);
        }

        void at(int x) {
            int b = Math.floorDiv(x, step), o = (b - b0) * FIELDS;
            float t = (x - b * step + 0.5f) / step;
            for (int q = 0; q < FIELDS; q++) v[q] = row[o + q] + t * (row[o + FIELDS + q] - row[o + q]);
        }
    }

    /** Share of the bench displacement laid on, at a place read with {@link Rocks#at}; {@code lateral} is {@link #lateral} there. */
    private static float share(Rocks k, float lateral) {
        if (k.show <= 0f) return 0f;
        // near the limit already, there is no slope left to give to the benches
        float room = Math.max(0f, Math.min(1f, (13f / Math.max(0.1f, k.hillside) - 1f) / 5f));
        // changes slowly along the hillside, or a bench would tip over sideways where it fades
        float side = 1f + 0.55f * lateral;
        return k.show * room * Math.max(0f, Math.min(1f, side));
    }

    // ------------------------------------------------------------------------------------------ tiles

    /**
     * Change (m) to the smooth ground of a window of H2 x W2 blocks whose first block is (z0, x0).
     *
     * @param up  the smooth upsampled ground, its element (ci, cj) the window's first block; reaches 30 m past it
     * @param plain the same before the sea cliffs and scarps of a planet were laid on it, or null: there are none
     * @param ice the glacial fields ({@link GlacialSculpt#fields}) of native rows iceI.., columns iceJ.., iceH x iceW, or null
     * @param water the rivers here, or null: none
     */
    static float[] change(WorldPipeline p, float[][] up, float[][] plain, int ci, int cj, int H2, int W2, int z0, int x0,
                          int scale, long stamp, float[] ice, int iceI, int iceJ, int iceH, int iceW, Rivers water) {
        float[] d = changeAt(p, up, plain, ci, cj, H2, W2, z0, x0, scale, stamp, ice, iceI, iceJ, iceH, iceW, water);
        if (!WorldPlanet.active()) return d;
        // The noises and the rock are functions of the plain coordinate, which jumps where a planet's x starts anew:
        // just before that line the ground turns into the ground one circumference west, which runs on past it.
        int c = WorldPlanet.periodBlocks(), left = c / 2 - x0;
        if (left <= 0 || left - W2 >= SEAM_FADE) return d;
        float[] west = changeAt(p, up, plain, ci, cj, H2, W2, z0, x0 - c, scale, stamp, ice, iceI, iceJ - c / scale, iceH, iceW, water);
        for (int b = 0; b < W2; b++) {
            float own = smoothstep(0f, SEAM_FADE, left - b - 0.5f);
            for (int q = b; q < d.length; q += W2) d[q] = own * d[q] + (1f - own) * west[q];
        }
        return d;
    }

    /** Blocks before the line where a planet's x starts anew over which the ground turns into that past the line. */
    private static final int SEAM_FADE = 512;

    /**
     * The rivers of a window: how far they cut its blocks (m, cuts below 0) and the lowest height the ground may have by
     * the water near, or less than -1e6: none.
     */
    record Rivers(RiverRouter router, float[] cut, float[] level) {
    }

    private static float[] changeAt(WorldPipeline p, float[][] up, float[][] plain, int ci, int cj, int H2, int W2, int z0,
                                    int x0, int scale, long stamp, float[] ice, int iceI, int iceJ, int iceH, int iceW, Rivers water) {
        Step s = new Step(p, up, plain, ci, cj, H2, W2, z0, x0, scale, stamp, ice, iceI, iceJ, iceH, iceW, water);
        // First the window itself, then what is around it: only its own walls ask for that, and most ground has none. (Where
        // they are to be expected both stand on the same ground; it is the same either way.)
        Under near = s.under(0);
        if (s.past > 0 && near.rocks.steepest() > FACES) near = s.under(s.past);
        long t0 = System.nanoTime();
        for (int r = 0; r < H2; r++) s.row(near, r, 0, W2, true);
        TIMES[3] += System.nanoTime() - t0;
        TIMES[4]++;
        if (!s.walls) return s.out;
        if (near.mg < s.room + s.past) near = s.under(s.past);
        t0 = System.nanoTime();
        for (int r = -s.past; r < H2 + s.past; r++) {
            if (r < 0 || r >= H2) {
                s.row(near, r, -s.past, W2 + s.past, false);
            } else {
                s.row(near, r, -s.past, 0, false);
                s.row(near, r, W2, W2 + s.past, false);
            }
        }
        s.faces();
        TIMES[3] += System.nanoTime() - t0;
        return s.out;
    }

    /** The ground under a window and {@code mg} blocks around it, as the hills and the rivers leave it, for the slopes; how deep the rivers cut it, or null: none does; and its rock. */
    private record Under(int mg, int w, float[] z, float[] cut, Rocks rocks, Slow slow) {
    }

    /** One window of {@link #changeAt}. */
    private static final class Step {
        private final WorldPipeline p;
        private final float[][] up, plain;
        private final int ci, cj, H2, W2, z0, x0, scale, iceI, iceJ, iceH, iceW;
        private final long stamp;
        private final float[] ice;
        private final Rivers water;
        private final RiverRouter rivers;
        private final float bm;
        /** Rims, great faces and even faces: not in older worlds. */
        private final boolean measured = WorldShapes.measured();
        /** Most steep walls of rock without beds stand in calm pieces ({@link WallPieces}): only in worlds that have them so. */
        private final boolean calmer = WorldShapes.calmer();
        /** High and very steep walls of rock without beds stand in cliffs between ledges: only in worlds that have them so. */
        private final boolean cliffs = WorldShapes.fitted();
        /** Blocks of a wall take heights from places up to so many blocks off (see JointFaces; blocks of 12 m and more are wider than the joints stand apart). */
        final int past, all;
        private final int around;
        /** Blocks around a block that its slopes ask for. */
        final int room;
        private final RiverCuts.Window cuts;
        final float[] out;
        /** The water in and around the window as its walls know it (so that both sides of a tile's edge agree): its level and {@link WaterContext#nodesNear}; worked out when first asked for, most ground never does. */
        private float[] level;
        private WaterContext.Nodes river;
        private boolean levelKnown, riverKnown;
        /** Walls: the finished ground, how far a block takes the height of another, whether by the water, which one, and which way it rises there (blocks on in 'ground'); null while no steep ground was met. */
        private float[] ground, share, banks;
        private int[] from, rises;
        /** Walls of calm pieces: the block whose height a block takes, + 1; 0: its own. Null where walls are not calmer. */
        private int[] calm;
        private final int[] to = new int[2];
        private final RockFaces.Joints joints = new RockFaces.Joints();
        boolean walls = false;

        Step(WorldPipeline p, float[][] up, float[][] plain, int ci, int cj, int H2, int W2, int z0, int x0, int scale, long stamp,
             float[] ice, int iceI, int iceJ, int iceH, int iceW, Rivers water) {
            this.p = p;
            this.up = up;
            this.plain = plain;
            this.ci = ci;
            this.cj = cj;
            this.H2 = H2;
            this.W2 = W2;
            this.z0 = z0;
            this.x0 = x0;
            this.scale = scale;
            this.stamp = stamp;
            this.ice = ice;
            this.iceI = iceI;
            this.iceJ = iceJ;
            this.iceH = iceH;
            this.iceW = iceW;
            this.water = water;
            rivers = water == null ? null : water.router;
            bm = RES / scale;
            past = measured && bm < 12f ? (int) Math.ceil(JointFaces.REACH / bm) + 1 + ROWS : 0;
            all = W2 + 2 * past;
            around = Math.max(1, Math.round(30f / bm));
            room = Math.max(3, around);
            int mg = room + past;
            cuts = RiverCuts.window(p, rivers, first(z0 - mg), first(x0 - mg), cells(z0 - mg, H2 + 2 * mg), cells(x0 - mg, W2 + 2 * mg), stamp);
            out = new float[H2 * W2];
        }

        /** The first of the cells that blocks from {@code at} on are read from, and how many {@code n} blocks need. */
        private int first(int at) {
            return (int) Math.floor(at / (scale / (double) PER)) - 2;
        }

        private int cells(int at, int n) {
            return (int) Math.floor((at + n) / (scale / (double) PER)) + 3 - first(at);
        }

        /** The ground under the window and what is {@code ring} blocks around it. */
        Under under(int ring) {
            int mg = room + ring, h = H2 + 2 * mg, w = W2 + 2 * mg, far = room + past;
            float[] known = new float[h * w];
            float[] hill = hillWindow(p, rivers, known, null, z0 - mg, x0 - mg, h, w, scale, scale, stamp);
            Rocks rocks = new Rocks(p, (z0 - mg) / (double) scale, (x0 - mg) / (double) scale, (z0 + H2 + mg) / (double) scale,
                    (x0 + W2 + mg) / (double) scale, scale, stamp);
            float[] z = new float[h * w], cut = cuts == null ? null : sample(cuts.cut(), cells(z0 - far, H2 + 2 * far), cells(x0 - far, W2 + 2 * far),
                    first(z0 - far), first(x0 - far), scale / (double) PER, z0 - mg, x0 - mg, h, w);
            for (int r = 0; r < h; r++) {
                for (int c = 0; c < w; c++) {
                    float e = up[ci - mg + r][cj - mg + c];
                    int q = r * w + c;
                    // hill = known x ground, so this is the ground times (1 - known) plus the model's
                    float from = plain == null ? e : plain[ci - mg + r][cj - mg + c];
                    z[q] = e <= 0f ? e : e + smoothstep(0.5f, 8f, Math.min(e, from)) * (hill[q] - known[q] * from);
                    if (cut != null) z[q] += cut[q];
                }
            }
            return new Under(mg, w, z, cut, rocks, new Slow(z0 - ring, x0 - ring, H2 + 2 * ring, W2 + 2 * ring, bm));
        }

        /** Level (m) of the water by block (r, c), less than -1e6: none. */
        private float level(int r, int c, boolean inside) {
            if (past == 0 || cuts == null) return inside && water != null ? water.level[r * W2 + c] : -Float.MAX_VALUE;
            if (!levelKnown) level = GroundDetail.levelByWater(rivers, H2 + 2 * past, all, z0 - past, x0 - past, scale);
            levelKnown = true;
            return level[(r + past) * all + c + past];
        }

        /** How far (0..1) block (r, c), whose ground was at height {@code told} before the hills, stands out of the reach of a river: its banks stay as they are, with none of the new shapes of walls. */
        private float bank(int r, int c, boolean inside, float told) {
            float level = level(r, c, inside), bank = level < -1e6f ? 1f : smoothstep(20f, 56f, told - level);
            if (past == 0 || rivers == null) return bank;
            if (!riverKnown) river = WaterContext.nodesNear(H2 + 2 * past, all, z0 - past, x0 - past, scale, rivers);
            riverKnown = true;
            if (river != null && bank > 0f) {
                river.at(r + past, c + past);
                if (river.dist < VALLEY) bank = Math.min(bank, Math.max(smoothstep(20f, 56f, told - river.level), smoothstep(0.6f * VALLEY, VALLEY, river.dist)));
            }
            return bank;
        }

        /** Shapes the blocks c0 .. c1 of row r. */
        void row(Under under, int r, int c0, int c1, boolean inside) {
            final int mg = under.mg, w = under.w, around = this.around;
            final float bm = this.bm;
            final float[] z = under.z, cut = under.cut;
            final Rocks rocks = under.rocks;
            final Slow slow = under.slow;
            final double i = (z0 + r + 0.5) / scale, mz = (z0 + r + 0.5) * bm;
            slow.row(z0 + r);
            for (int c = c0; c < c1; c++) {
                int q = (r + mg) * w + c + mg;
                float smooth = up[ci + r][cj + c], e = z[q];
                if (smooth <= 0f) continue;
                // the ground as the river cut it, on the block itself
                float own = inside ? water == null ? 0f : water.cut[r * W2 + c] : cut == null ? 0f : cut[q], e0 = smooth + own, dug = 0f;
                if (cut != null) e += own - cut[q];
                double mx = (x0 + c + 0.5) * bm;
                rocks.at(i, (x0 + c + 0.5) / scale);
                // which way the wall rises
                float upX = rocks.gx, upZ = rocks.gz, told = smooth + (cut == null ? 0f : cut[q]);
                if (cut != null) {
                    float most = Math.max(Math.abs(cut[q]), Math.max(Math.max(Math.abs(cut[q - around]), Math.abs(cut[q + around])),
                            Math.max(Math.abs(cut[q - around * w]), Math.abs(cut[q + around * w]))));
                    dug = most;
                    if (most > 1f) {
                        float nx = z[q + around] - z[q - around], nz = z[q + around * w] - z[q - around * w];
                        float by = smoothstep(1f, 9f, most), level = level(r, c, inside);
                        rocks.steepen((float) Math.sqrt(nx * nx + nz * nz) / (2 * around * bm), by, level < -1e6f ? Float.MAX_VALUE : level);
                        upX += by * (nx / (2 * around * bm) - upX);
                        upZ += by * (nz / (2 * around * bm) - upZ);
                    }
                }
                if (!inside && rocks.hillside < WALLS) continue;
                // the hillside eases into gentle ground: no rills on plains
                float ease = smoothstep(0.025f, 0.09f, rocks.hillside);
                e = e0 + ease * (e - e0);
                float land = smoothstep(4f, 22f, e0), till = 0f;
                if (ice != null && land > 0f && rocks.hillside < 0.6f) {
                    // bare hard rock, not under moraine or on steep walls
                    double gi = i - iceI, gj = (x0 + c + 0.5) / scale - iceJ;
                    float k = nativeAt(ice, 0, iceH, iceW, gi, gj);
                    till = k * rocks.soft(e);
                    if (k > 0f) k *= land * rocks.hard(e) * smoothstep(0.6f, 0.35f, rocks.hillside)
                            * smoothstep(0.015f, 0.05f, rocks.hillside)
                            * smoothstep(0f, 0.45f, PATCH.GetNoise((float) (mx / 700.0) + 51f, (float) (mz / 700.0)));
                    if (k > 0.01f) {
                        float fx = nativeAt(ice, 3, iceH, iceW, gi, gj), fz = nativeAt(ice, 4, iceH, iceW, gi, gj);
                        float f = (float) Math.sqrt(fx * fx + fz * fz);
                        k *= smoothstep(0.3f, 0.8f, f) * (1f - nativeAt(ice, 1, iceH, iceW, gi, gj));
                        if (k > 0.01f) e += k * scoured(mx, mz, fx / f, fz / f);
                    }
                }
                float sheer = cliffs && land > 0.01f && rocks.hillside > 0.6f ? land * sheer(z, w, q) * rocks.plain(e) : 0f;
                if (land > 0f && (rocks.hillside > 0.05f || plain != null && Math.abs(smooth - plain[ci + r][cj + c]) > 1f)) {
                    slow.at(x0 + c);
                    float gx = (z[q + 2] - z[q - 2]) / (4 * bm), gz = (z[q + 2 * w] - z[q - 2 * w]) / (4 * bm);
                    float s = (float) Math.sqrt(gx * gx + gz * gz);
                    if (measured && s > 0.15f) {
                        float sharp = rocks.caps(e), over = sharp > 0f ? rim(z, w, q, gx / s, gz / s, bm) : 0f;
                        if (over > 0f) e += land * bank(r, c, inside, told) * smoothstep(0.15f, 0.35f, s) * sharp * over;
                    }
                    float faces = smoothstep(0.85f, 1.8f, s) * Math.min(1f, 0.35f + rocks.show);
                    float k = land * share(rocks, slow.v[Slow.SIDE]);
                    float block = faces > 0f || k > 0f || measured && rocks.hillside > TALL ? joints.offset(rocks.along, rocks.across, slow.v) : 0f;
                    float moved = 0.38f * land * (1f - sheer) * faces * Math.min(s, 2.2f) * block;
                    e += moved;
                    // slides: on weak rock, from some 7 to 25 degrees, here and there; hummocks of till where ice has lain
                    float loose = till * smoothstep(0.05f, 0.12f, rocks.hillside) * smoothstep(0.45f, 0.3f, rocks.hillside);
                    float weak = smoothstep(0.12f, 0.22f, rocks.hillside) * smoothstep(0.52f, 0.3f, rocks.hillside);
                    if (weak > loose) loose = Math.max(loose, weak * rocks.weak(e));
                    loose *= land * slow.v[Slow.LOOSE];
                    if (loose > 0.02f) {
                        float n = (float) Math.sqrt(rocks.gx * rocks.gx + rocks.gz * rocks.gz);
                        if (n > 0.02f) e += loose * smoothstep(0.02f, 0.12f, n) * slides(mx + slow.v[Slow.WX], mz + slow.v[Slow.WZ], -rocks.gx / n, -rocks.gz / n);
                    }
                    if (k > 0f) {
                        // on steep mountainsides beds stand out on the ribs; the chutes between are full of what fell
                        float nx = z[q + around] - z[q - around], nz = z[q + around * w] - z[q - around * w];
                        float near = (float) Math.sqrt(nx * nx + nz * nz) / (2 * around * bm);
                        float hollow = (0.25f * (z[q - around] + z[q + around] + z[q - around * w] + z[q + around * w]) - z[q]) / (around * bm);
                        // a block that stands forward carries its rims forward with it
                        float ahead = 0.75f * Math.min(1.2f, rocks.hillside) * smoothstep(0.5f, 1f, rocks.hillside) * block - moved;
                        e += k * (1f - 0.8f * smoothstep(0.65f, 1f, rocks.hillside) * smoothstep(0.02f, 0.16f, hollow))
                                * rocks.bench(e, smoothstep(0.1f, 0.3f, near), ahead);
                    }
                    float massive = measured && s > 0.4f && rocks.hillside > TALL ? (1f - sheer) * rocks.massive(e) : 0f;
                    float great = massive > 0f ? land * bank(r, c, inside, told) * smoothstep(0.4f, 1f, s) * massive : 0f;
                    if (great > 0.01f) {
                        e += rocks.within(e, great * (float) WallFaces.move(
                                rocks.along + 0.6 * slow.v[0], rocks.across + 0.6 * slow.v[1], rocks.ga, rocks.gb, block));
                    }
                }
                e = Math.max(Math.min(0f, e0), e);
                if (inside) {
                    // (cliffs between ledges come on top of the faces: a block that took half of its height from the middle of its
                    // face would stand half way up the cliff)
                    float cliff = sheer > 0f ? rocks.within(e, sheer * bank(r, c, true, told) * WallLedges.move(z[q], mx, mz)) : 0f;
                    out[r * W2 + c] = e - e0 + cliff;
                }
                if (past == 0 || rocks.hillside < WALLS) continue;
                int o = (r + past) * all + c + past;
                if (ground == null) {
                    ground = new float[(H2 + 2 * past) * all];
                    java.util.Arrays.fill(ground, Float.NaN);
                    share = new float[ground.length];
                    banks = new float[ground.length];
                    from = new int[ground.length];
                    rises = new int[ground.length];
                    if (calmer) calm = new int[ground.length];
                }
                // (outside the window the cut is known on cells of 7.5 m only: so all take it from there)
                ground[o] = dug < 0.05f || !inside ? e : e - own + cut[q];
                float even = land * smoothstep(0.75f, 1.2f, rocks.hillside) * rocks.jointed(e), ax = Math.abs(upX), az = Math.abs(upZ);
                if (even > 0.01f) {
                    // where a wall runs aslant to the blocks, whole faces along them would leave corners far too high
                    // (less so in thick sandstone, whose own faces are that high)
                    float aslant = Math.min(ax, az) / Math.max(1e-6f, Math.max(ax, az));
                    boolean thick = rocks.thickSandstone(told);
                    share[o] = even * (1f - (thick ? ASLANT_THICK * smoothstep(0.3f, 0.9f, aslant) : ASLANT * smoothstep(0.2f, 0.6f, aslant)));
                }
                if (rocks.hillside <= FACES || r < -ROWS || c < -ROWS || r >= H2 + ROWS || c >= W2 + ROWS) continue;
                float bank = bank(r, c, inside, told);
                if (bank <= 0.01f) continue;
                JointFaces.middle(x0 + c, z0 + r, ax <= az, rocks.thickSandstone(told), sheer, bm, to);
                banks[o] = bank;
                from[o] = (to[1] - z0 + past) * all + to[0] - x0 + past;
                rises[o] = ax <= az ? upZ < 0f ? -all : all : upX < 0f ? -1 : 1;
                if (calmer && rocks.hillside > GENTLE) {
                    // in rock without beds most pieces of a wall stand calm: a row of theirs is as high as the ground at its middle
                    float wall = land * bank * smoothstep(GENTLE, WALL_FULL, rocks.hillside) * rocks.plain(e) * (1f - sheer);
                    if (wall > 0f && WallPieces.middle(x0 + c, z0 + r, upX, upZ, bm, to) < wall) calm[o] = (to[1] - z0 + past) * all + to[0] - x0 + past + 1;
                }
                walls |= inside;
            }
        }

        /**
         * How far (0..1) the wall whose ground is {@code z} by block q, in rows of w, is high and very steep: by its rise over the
         * next 30 m, up the hill and down the hill. The lesser one counts: at the brink and at the foot of a wall there is no cliff.
         */
        private float sheer(float[] z, int w, int q) {
            float here = z[q], a = z[q - around], b = z[q + around], c = z[q - around * w], d = z[q + around * w];
            float upX = Math.max(0f, Math.max(a, b) - here), upZ = Math.max(0f, Math.max(c, d) - here);
            float downX = Math.max(0f, here - Math.min(a, b)), downZ = Math.max(0f, here - Math.min(c, d));
            float least = Math.min(upX * upX + upZ * upZ, downX * downX + downZ * downZ);
            return smoothstep(SHEER, SHEER_FULL, (float) Math.sqrt(least) / (around * bm));
        }

        /** Gives each block of a wall its height in its face. */
        void faces() {
            float[] face = ground.clone();
            for (int r = past - ROWS; r < past + H2 + ROWS; r++) {
                for (int o = r * all + past - ROWS, end = r * all + past + W2 + ROWS; o < end; o++) {
                    // (the middle of a face says for all its blocks how far they follow it: one in a soft bed does not stay behind;
                    // nothing is known of gentle ground past the rim or the foot of the wall: the block keeps its height)
                    float bank = banks[o], k = bank <= 0f ? 0f : bank * share[from[o]], there = k > 0f ? ground[from[o]] : Float.NaN;
                    banks[o] = there != there ? 0f : k;
                    if (there == there) face[o] += k * (there - ground[o]);
                    if (calm != null && calm[o] > 0 && ground[calm[o] - 1] == ground[calm[o] - 1]) {
                        face[o] = ground[calm[o] - 1];
                        banks[o] = 1f;
                    }
                }
            }
            for (int r = 0; r < H2; r++) {
                for (int c = 0; c < W2; c++) {
                    int o = (r + past) * all + c + past;
                    if (banks[o] <= 0f) continue;
                    // A wall falls from row to row. Where the faces above and below do not fit, a row would stand over the one
                    // behind it: so each takes the middle one of the heights of five rows, which leaves all others as they are.
                    float own = face[o], mid = middle(face, o, rises[o]);
                    out[r * W2 + c] += own + Math.min(1f, 4f * banks[o]) * (mid - own) - ground[o];
                }
            }
        }
    }

    /** How far (0..1) walls of rock without beds, and of hard beds, turn into even faces. */
    private static final float EVEN_PLAIN = 0.65f, EVEN_IN_BEDS = 1f;
    /** Slope (rise over run) of a hillside from which its ground counts as a wall's, and from which great faces stand in it. */
    private static final float WALLS = 0.45f, TALL = 1.3f;
    /** Slopes (rise over run: 40 and 50 degrees) of a hillside from which pieces of a wall begin to stand calm, and from which all do that ever will. */
    private static final float GENTLE = 0.8391f, WALL_FULL = 1.1918f;
    /**
     * Rise over run (62 and 67 degrees) over 30 m to both sides from which a wall of rock without beds begins to stand in cliffs between
     * ledges, and all of it does. Fitted, with the numbers of {@link WallLedges}, on lidar ground of two granite walls
     * (Mount Stuart, Pingora Peak): the share of the height in steps of 30 m and more by the slope of the ground.
     */
    private static final float SHEER = 1.85f, SHEER_FULL = 2.35f;
    /** Slope (rise over run) of a hillside from which its blocks stand in even faces. */
    private static final float FACES = 0.65f;
    /** How much weaker the even faces are at most where a wall runs aslant to the blocks, and in thick sandstone. */
    private static final float ASLANT = 0.8f, ASLANT_THICK = 0.65f;
    /** How strong the great faces are in thick hard beds, against 1 in rock without beds. */
    private static final float GREAT_IN_BEDS = 0.7f;
    /** How much of the sharp rim of a capping bed the rims of rock without beds have. */
    private static final float CAP_PLAIN = 0.4f;
    /** Most (m) that a rim adds, and how far (m) behind the edge the gentle ground is taken that it carries on. */
    private static final float RIM = 9f, RIM_BACK = 22f;
    /** Slope (rise over run) of the ground above a wall from which it has no rim, and that of the wall itself from which it has one. */
    private static final float RIM_ABOVE = 0.6f, RIM_BELOW = 0.7f;

    /** Distance (m) from a river from which its water has no say in how a wall stands: at the edge of a valley floor. */
    private static final float VALLEY = 250f;
    /** Rows before and behind a block that say whether it fits into the wall. */
    private static final int ROWS = 2;

    /** The middle one of the heights at o and two rows before and behind it, up blocks apart: missing ones are taken as fitting. */
    private static float middle(float[] z, int o, int up) {
        float a = z[o - 2 * up], b = z[o - up], c = z[o], d = z[o + up], e = z[o + 2 * up];
        if (a != a) a = Float.NEGATIVE_INFINITY;
        if (b != b) b = Float.NEGATIVE_INFINITY;
        if (d != d) d = Float.POSITIVE_INFINITY;
        if (e != e) e = Float.POSITIVE_INFINITY;
        if (Math.max(a, b) <= c && c <= Math.min(d, e)) return c;
        // the lowest and the highest of two pairs go: the middle one of five is the middle one of the other three
        float l1 = Math.min(a, b), h1 = Math.max(a, b), l2 = Math.min(d, e), h2 = Math.max(d, e);
        float x = Math.max(l1, l2), y = Math.min(h1, h2);
        return Math.max(Math.min(x, y), Math.min(Math.max(x, y), c));
    }

    /**
     * How far (m) the ground at q, on a steep face, lies under the gentle ground above the face carried on outwards:
     * near the rim of flat-lying beds that is where the capping bed breaks off. (ux, uz) points up the face.
     */
    private static float rim(float[] z, int w, int q, float ux, float uz, float bm) {
        float reach = RIM_BACK / bm;
        float near = bilinear(z, w, q, reach * ux, reach * uz), far = bilinear(z, w, q, (reach + 7.5f / bm) * ux, (reach + 7.5f / bm) * uz);
        float rise = Math.max(0f, (far - near) / 7.5f);
        float under = near - rise * RIM_BACK - z[q];
        // a rim stands over gentle ground only (on steep mountainsides nothing caps the face), and where a wall begins under it
        float gentle = smoothstep(RIM_ABOVE, RIM_ABOVE - 0.25f, rise);
        if (under <= 0f || gentle <= 0f) return 0f;
        float down = 15f / bm, fall = (z[q] - bilinear(z, w, q, -down * ux, -down * uz)) / 15f;
        return gentle * smoothstep(RIM_BELOW, RIM_BELOW + 0.4f, fall) * smoothstep(0.5f, 4f, under) * RIM * (float) Math.tanh(under / RIM);
    }

    /** Value of the grid z, w to a row, (dc, dr) cells right and down of the cell q. */
    private static float bilinear(float[] z, int w, int q, float dc, float dr) {
        int c = (int) Math.floor(dc), r = (int) Math.floor(dr), o = q + r * w + c;
        float u = dc - c, v = dr - r;
        return (z[o] * (1f - u) + z[o + 1] * u) * (1f - v) + (z[o + w] * (1f - u) + z[o + w + 1] * u) * v;
    }

    /** Channel ch of the glacial fields, bilinear at row u, column v (pixel centres at + 0.5). */
    private static float nativeAt(float[] f, int ch, int h, int w, double u, double v) {
        double uu = u - 0.5, vv = v - 0.5;
        int a = (int) Math.floor(uu), b = (int) Math.floor(vv);
        float tu = (float) (uu - a), tv = (float) (vv - b);
        int a0 = Math.max(0, Math.min(h - 1, a)), a1 = Math.max(0, Math.min(h - 1, a + 1));
        int b0 = Math.max(0, Math.min(w - 1, b)), b1 = Math.max(0, Math.min(w - 1, b + 1)), o = ch * h * w;
        return (f[o + a0 * w + b0] * (1 - tv) + f[o + a0 * w + b1] * tv) * (1 - tu)
                + (f[o + a1 * w + b0] * (1 - tv) + f[o + a1 * w + b1] * tv) * tu;
    }

    /**
     * Rock scoured by ice (m): roches moutonnees, knobs some 50 to 200 m long with a long abraded back facing the
     * ice and a short, steep, plucked lee, and the hollows between them. (fx, fz) is the ice flow.
     */
    private static float scoured(double mx, double mz, float fx, float fz) {
        float h = 0f;
        for (int o = 0; o < 2; o++) {
            double cell = o == 0 ? 170.0 : 74.0;
            int a0 = (int) Math.floor(mx / cell), b0 = (int) Math.floor(mz / cell);
            float top = 0f;
            for (int a = a0 - 1; a <= a0 + 1; a++) {
                for (int b = b0 - 1; b <= b0 + 1; b++) {
                    long k = GroundDetail.hash(a, b, 0x20C5E + o);
                    if ((k >>> 52 & 255) > (o == 0 ? 215 : 190)) continue;
                    double dx = mx - (a + 0.15 + 0.7 * GroundDetail.unit(k)) * cell, dz = mz - (b + 0.15 + 0.7 * GroundDetail.unit(k >>> 20)) * cell;
                    double half = cell * (0.38 + 0.34 * GroundDetail.unit(k >>> 40));
                    double t = (dx * fx + dz * fz) / half, s = (dz * fx - dx * fz) / (0.55 * half);
                    // summit a third of the way down the ice from the middle
                    double u = t < 0.35 ? (t - 0.35) / 1.35 : (t - 0.35) / 0.38;
                    double q = 1 - u * u - s * s;
                    if (q > 0) top = Math.max(top, (float) (0.13 * half * q * Math.sqrt(q)));   // runs out smoothly
                }
            }
            h += top;
        }
        return h - 2.7f;   // the mean stays
    }

    /**
     * Slide blocks (m): on weak rock whole pieces of a hillside, 35 to 250 m long, have rotated down it, each leaving a
     * hollow under its scarp and a bulging toe; the ground gone from the one is added to the other. Hummocks of till look
     * alike. (dx, dz) points down the hillside; the place (x, z) is bent beforehand, so that no two blocks are ovals.
     */
    private static float slides(double x, double z, float dx, float dz) {
        float h = 0f;
        for (int o = 0; o < 3; o++) {
            double cell = o == 0 ? 150.0 : o == 1 ? 82.0 : 43.0;
            int a0 = (int) Math.floor(x / cell), b0 = (int) Math.floor(z / cell);
            for (int a = a0 - 1; a <= a0 + 1; a++) {
                for (int b = b0 - 1; b <= b0 + 1; b++) {
                    long k = GroundDetail.hash(a, b, 0x51D3 + o);
                    if ((k >>> 52 & 255) > 190) continue;
                    double px = x - (a + 0.1 + 0.8 * GroundDetail.unit(k)) * cell, pz = z - (b + 0.1 + 0.8 * GroundDetail.unit(k >>> 20)) * cell;
                    double half = cell * (0.4 + 0.45 * GroundDetail.unit(k >>> 40)), turn = ((k >>> 56 & 15) - 7.5) / 7.5 * 0.6;
                    double ex = dx - turn * dz, ez = dz + turn * dx;   // not all straight down the hill
                    double t = (px * ex + pz * ez) / half, s = (pz * ex - px * ez) / (half * (1.0 + 0.3 * ((k >>> 60) - 7) / 8.0));
                    double q = 1 - t * t - s * s;
                    if (q > 0) h += (float) ((o == 2 ? 0.6 : 1.0) * 0.48 * half * t * q * Math.sqrt(q));
                }
            }
        }
        return h;
    }

    // ------------------------------------------------------------------------------------------ the ground for the scree

    /** Native pixels along a block of the ground that rock falls on. */
    private static final int LB = 16;
    /** Native pixels along the edge of a window of it where the smooth ground differs from what it is further in: the upsampling is held to the window. */
    private static final int HELD = 2;

    /**
     * Such a block: its ground (m) with hills, rivers' cuts, cliffs and benches, and what part of the rock comes down in
     * pieces, or null: an older world does not ask.
     */
    private record Ledges(float[] z, float[] coarse) {
        long bytes() {
            return 4L * (z.length + (coarse == null ? 0 : coarse.length));
        }
    }

    // (every tile asks for 900 m around it, so tiles beside each other want nearly the same)
    private static final Map<Key, Ledges> LEDGES = WorldCaches.kept(new ByteStore<>(12L << 20, Ledges::bytes));

    /** Hills, cliffs and benches on the smooth ground that rock falls on, on cells of which {@code per} go to a native pixel. */
    private record Scree(WorldPipeline p, RiverRouter rivers, boolean hills, int per, int scale, long stamp) {
        /**
         * Lays them on the ground z of H x W cells, the first world cell (r0, c0). What the rivers cut is taken off it first.
         *
         * @param coarse gets what part (0..1) of the rock comes down in pieces (clay and shale crumble to fines that wash
         *               away), or null: an older world, which had no hills here
         * @param need   the native pixels whose cells are asked for, or null: all; the others may lack hills and benches
         */
        void lay(float[] z, float[] coarse, float[] cut, boolean[] need, int H, int W, int r0, int c0) {
            // thirds of a pixel are no exact numbers: with them each window rounds its own way
            if (Integer.bitCount(per) != 1 || Math.min(H, W) < 4 * AROUND * per) {
                shape(z, coarse, cut, need, H, W, r0, c0, 0, H, 0, W, null, null, false);
                return;
            }
            // First the cells along the edge that see the edge, from the smooth ground, in four strips: they are what they always were.
            int in = AROUND * per, held = HELD * per;
            int[][] strips = {{0, in, 0, W}, {H - in, H, 0, W}, {in, H - in, 0, in}, {in, H - in, W - in, W}};
            Runnable[] rims = new Runnable[strips.length];
            for (int s = 0; s < strips.length; s++) {
                int a0 = strips[s][0], a1 = strips[s][1], b0 = strips[s][2], b1 = strips[s][3];
                int top = Math.max(0, a0 - in), left = Math.max(0, b0 - in), h = Math.min(H, a1 + in) - top, w = Math.min(W, b1 + in) - left;
                boolean[] ask = need == null ? null : new boolean[(h / per) * (w / per)], sure = new boolean[h * w], done = new boolean[h * w];
                boolean any = need == null;
                if (need != null) {
                    for (int r = 0; r < h / per; r++) for (int c = 0; c < w / per; c++) any |= ask[r * (w / per) + c] = need[(top / per + r) * (W / per) + left / per + c];
                }
                if (!any) continue;
                for (int r = 0; r < h; r++) {
                    for (int c = 0; c < w; c++) {
                        int y = top + r, x = left + c;
                        sure[r * w + c] = Math.min(Math.min(y, H - 1 - y), Math.min(x, W - 1 - x)) < held;
                    }
                }
                float[] ground = piece(z, W, top, left, h, w), part = coarse == null ? null : new float[h * w];
                shape(ground, part, cut == null ? null : piece(cut, W, top, left, h, w), ask, h, w, r0 + top, c0 + left,
                        a0 - top, a1 - top, b0 - left, b1 - left, sure, done, false);
                rims[s] = () -> {
                    for (int q = 0; q < done.length; q++) {
                        if (!done[q]) continue;
                        int to = (top + q / w) * W + left + q % w;
                        z[to] = ground[q];
                        if (part != null) coarse[to] = part[q];
                    }
                };
            }
            if (cut != null) for (int q = 0; q < z.length; q++) if (z[q] > 0f) z[q] = Math.max(0.1f, z[q] + cut[q]);
            // then what this window shares with those of other tiles
            int k = LB * per;
            for (int bi = Math.floorDiv(r0 + held, k); bi <= Math.floorDiv(r0 + H - held - 1, k); bi++) {
                for (int bj = Math.floorDiv(c0 + held, k); bj <= Math.floorDiv(c0 + W - held - 1, k); bj++) {
                    int a0 = Math.max(held, bi * k - r0), a1 = Math.min(H - held, bi * k + k - r0), b0 = Math.max(held, bj * k - c0), b1 = Math.min(W - held, bj * k + k - c0);
                    if (need != null && !any(need, W / per, a0 / per, a1 / per, b0 / per, b1 / per)) continue;
                    Ledges b = block(bi, bj);
                    for (int r = a0; r < a1; r++) {
                        for (int c = b0, q = r * W + b0, from = (r0 + r - bi * k) * k + c0 + b0 - bj * k; c < b1; c++, q++, from++) {
                            // (ground hardly over the sea has always been lifted to 0.1 m in a window with a river in it)
                            if (coarse == null) {
                                if (z[q] != 0.1f) z[q] = b.z[from];
                            } else {
                                z[q] = cut != null && b.z[from] > 0f ? Math.max(0.1f, b.z[from]) : b.z[from];
                                coarse[q] = b.coarse[from];
                            }
                        }
                    }
                }
            }
            for (Runnable rim : rims) if (rim != null) rim.run();
        }

        private static boolean any(boolean[] need, int w, int a0, int a1, int b0, int b1) {
            for (int r = a0; r < a1; r++) for (int c = b0; c < b1; c++) if (need[r * w + c]) return true;
            return false;
        }

        private static float[] piece(float[] a, int W, int top, int left, int h, int w) {
            float[] out = new float[h * w];
            for (int r = 0; r < h; r++) System.arraycopy(a, (top + r) * W + left, out, r * w, w);
            return out;
        }

        private Ledges block(int bi, int bj) {
            Key key = new Key(stamp, bi, bj);
            synchronized (LEDGES) {
                Ledges b = LEDGES.get(key);
                if (b != null) return b;
            }
            int world = WorldCaches.number(), in = AROUND * per, held = HELD * per, k = LB * per, n = LB + 2 * (AROUND + HELD), side = k + 2 * in;
            int i0 = bi * LB - AROUND - HELD, j0 = bj * LB - AROUND - HELD;
            float[] e = p.get(i0, j0, i0 + n, j0 + n, false)[0], z = new float[side * side];
            float[][] nat = new float[n][];
            for (int r = 0; r < n; r++) nat[r] = java.util.Arrays.copyOfRange(e, r * n, r * n + n);
            if (per > 1) nat = LaplacianUtils.bicubicResize(nat, n * per, n * per);
            for (int r = 0; r < side; r++) System.arraycopy(nat[r + held], held, z, r * side, side);
            float[] coarse = hills ? new float[side * side] : null;
            int r0 = bi * k - in, c0 = bj * k - in;
            shape(z, coarse, RiverCuts.cut(p, rivers, r0, c0, side, side, per, stamp), null, side, side, r0, c0, in, in + k, in, in + k, null, null, true);
            Ledges out = new Ledges(piece(z, side, in, in, k, k), hills ? piece(coarse, side, in, in, k, k) : null);
            WorldCaches.put(LEDGES, key, out, world);
            return out;
        }

        /**
         * Shapes the cells of rows a0 to a1, columns b0 to b1 of a piece of ground; of the rest only hills and cuts are laid on.
         *
         * @param sure the cells to shape whatever they are, the others only where a river has cut near them, or null: all
         * @param done gets which were shaped, or null
         * @param shared whether the piece is no tile's window, but a block of many
         */
        private void shape(float[] z, float[] coarse, float[] cut, boolean[] need, int H, int W, int r0, int c0, int a0, int a1, int b0, int b1,
                           boolean[] sure, boolean[] done, boolean shared) {
            Rocks rocks = new Rocks(p, r0 / (double) per, c0 / (double) per, (r0 + H) / (double) per, (c0 + W) / (double) per, scale, stamp);
            float cs = RES / per;
            if (hills) {
                float[] known = new float[z.length], hill = hillWindow(p, rivers, known, need, r0, c0, H, W, per, scale, stamp);
                for (int q = 0; q < z.length; q++) if (z[q] > 0f) z[q] += smoothstep(0.5f, 8f, z[q]) * (hill[q] - known[q] * z[q]);
            }
            float[] cutGround = null;
            if (cut != null) {
                cutGround = new float[z.length];
                for (int q = 0; q < z.length; q++) {
                    cutGround[q] = z[q] > 0f ? Math.max(0.1f, z[q] + cut[q]) : z[q];
                    if (!shared || cut[q] != 0f) z[q] = cutGround[q];
                }
            }
            for (int r = a0; r < a1; r++) {
                for (int c = b0; c < b1; c++) {
                    int q = r * W + c;
                    if (need != null && !need[r / per * (W / per) + c / per]) continue;
                    float most = 0f;
                    if (cut != null && r >= per && c >= per && r < H - per && c < W - per) {
                        most = Math.max(Math.abs(cut[q]), Math.max(Math.max(Math.abs(cut[q - per]), Math.abs(cut[q + per])),
                                Math.max(Math.abs(cut[q - per * W]), Math.abs(cut[q + per * W]))));
                    }
                    if (sure != null && !sure[q] && most <= 1f) continue;
                    if (done != null) done[q] = true;
                    float land = smoothstep(4f, 22f, z[q]);
                    if (land <= 0f) continue;
                    rocks.at((r0 + r + 0.5) / per, (c0 + c + 0.5) / per);
                    if (most > 1f) {
                        float nx = cutGround[q + per] - cutGround[q - per], nz = cutGround[q + per * W] - cutGround[q - per * W];
                        rocks.steepen((float) Math.sqrt(nx * nx + nz * nz) / (2 * RES), smoothstep(1f, 9f, most), lowest(cutGround, H, W, r, c, per));
                    }
                    if (coarse != null) coarse[q] = 1f - rocks.crumbles(z[q]);
                    if (rocks.show <= 0f) continue;
                    float k = land * share(rocks, lateral((c0 + c + 0.5) * cs, (r0 + r + 0.5) * cs));
                    if (k > 0f) z[q] = Math.max(0f, z[q] + k * rocks.bench(z[q], 1f, 0f));
                }
            }
        }
    }

    /** The ground that rock falls on ({@link Talus}). */
    static Talus.Shape forScree(WorldPipeline p, RiverRouter rivers, int scale, long stamp) {
        return new Talus.Shape() {
            @Override
            public float[] cut(int r0, int c0, int gh, int gw, int per) {
                return RiverCuts.cut(p, rivers, r0, c0, gh, gw, per, stamp);
            }

            @Override
            public float[] apply(float[] z, float[] cut, boolean[] need, int r0, int c0, int gh, int gw, int per) {
                Scree scree = new Scree(p, rivers, true, per, scale, stamp);
                float[] coarse = new float[z.length];
                // as in change(): just before the line where a planet's x starts anew the ground turns into the one past it
                int round = WorldPlanet.active() ? WorldPlanet.periodBlocks() / scale * per : 0;
                double left = 0.5 * round - c0, fade = SEAM_FADE * (double) per / scale;
                if (round <= 0 || left <= 0 || left - gw >= fade) {
                    scree.lay(z, coarse, cut, need, gh, gw, r0, c0);
                    return coarse;
                }
                float[] past = z.clone(), pastCoarse = new float[z.length];
                scree.lay(z, coarse, cut, need, gh, gw, r0, c0);
                scree.lay(past, pastCoarse, cut(r0, c0 - round, gh, gw, per), need, gh, gw, r0, c0 - round);
                for (int c = 0; c < gw; c++) {
                    float own = smoothstep(0f, (float) fade, (float) (left - c - 0.5));
                    for (int q = c; q < z.length; q += gw) {
                        z[q] = own * z[q] + (1f - own) * past[q];
                        coarse[q] = own * coarse[q] + (1f - own) * pastCoarse[q];
                    }
                }
                return coarse;
            }
        };
    }

    /** The same as it was up to preview 38, for {@link TalusBefore}: cliffs and benches without the hills. Its result is not to be changed. */
    static void benchesBefore(WorldPipeline p, RiverRouter rivers, float[] z, int H, int W, int r0, int c0, int per, int scale, long stamp) {
        new Scree(p, rivers, false, per, scale, stamp).lay(z, null, RiverCuts.cut(p, rivers, r0, c0, H, W, per, stamp), null, H, W, r0, c0);
    }

    /** Lowest ground (m) some 30, 60, 90 and 120 m off in eight directions. */
    private static float lowest(float[] z, int h, int w, int r, int c, int per) {
        float low = z[r * w + c];
        for (int k = per; k <= AROUND * per; k += per) {
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    low = Math.min(low, z[Math.max(0, Math.min(h - 1, r + a * k)) * w + Math.max(0, Math.min(w - 1, c + b * k))]);
                }
            }
        }
        return low;
    }

    private static float smoothstep(float a, float b, float x) {
        float u = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return u * u * (3f - 2f * u);
    }
}
