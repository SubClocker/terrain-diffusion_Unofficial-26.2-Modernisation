package com.github.xandergos.terraindiffusionmc.weather.core;

/**
 * L4 MicroTerrain indices on fine cells (FINAL_ATMOSPHERE §6.1): TPI1/TPI5, priority-flood fill depth with flow
 * accumulation and saddles, slope and aspect, 8 horizons and SVF, valley axis/depth/TAF, coast and lake distance with the
 * outward normal, fetch in 16 directions, surface z0/canopy/albedo, water kind. Pure: the Minecraft side
 * ({@code MicroTerrain}, WP3) fills an {@link Input} from tile heightmaps or the coarse ground.
 * Owner WP3: signatures frozen in B0, bodies are WP3's.
 */
public final class TerrainIndices {
    private TerrainIndices() {}

    /** Fine cell size in blocks: the power of two nearest 240 m/mpb, clamped to 16..64 (64 at scale 8). */
    public static int cellBlocks(double mpb) {
        double blocks = 240.0 / mpb;
        int p = (int) Math.round(Math.log(blocks) / Math.log(2.0));
        return Math.max(16, Math.min(64, 1 << Math.max(0, Math.min(30, p))));
    }

    /** Fine ground around a tile: {@code grid} covers the tile plus a halo of ≥ 5 km (horizons, TPI5). Grid2 order. */
    public static final class Input {
        public Grid2 grid;
        public float[] groundM;          // natural ground a.s.l., m
        public byte[] waterKind;         // majority WaterKind ordinal per fine cell
        public float[] canopyM;          // canopy height, m (null = 0)
        public float[] forestFraction;   // 0..1 (null = 0)
        public boolean coarseSource;     // true when the ground is the coarse bicubic fallback
        /**
         * Per input cell: true where the ground is the coarse fallback (null = none). The fill pass does not let the
         * smooth coarse ground dam the detailed ground: detailed cells next to coarse ones drain there at their own
         * height, and coarse cells have no fill depth (WP3 addition).
         */
        public boolean[] coarse;
        /** How far the sea goes on past the edge of the input (null = {@link #OPEN_SEA_M}). */
        public Beyond beyond;
    }

    /** The sea outside a tile's input. */
    public interface Beyond {
        /** Metres of open sea from (xM, zM) on in the direction (ux, uz), at most {@link #OPEN_SEA_M}. */
        double open(double xM, double zM, double ux, double uz);
    }

    /** The longest fetch counted (m): the reach of the simulated weather; a storm is seldom larger. */
    public static final double OPEN_SEA_M = 300_000;

    /** A fetch as a byte: 100 m to 660 km in steps of 3.5 percent. */
    static byte fetchCode(double m) {
        return (byte) Math.min(255, Math.round(20.0 * Math.log(1.0 + m / 100.0) / Math.log(2.0)));
    }

    /** The indices of one tile in its own Grid2 order. */
    public static final class Tile {
        public final Grid2 grid;
        public final float[] groundM, tpi1M, tpi5M, fillDepthM, flowAccumulation, slope, aspectDeg, svf;
        public final float[] valleyAxisX, valleyAxisZ, valleyDepthM, taf;
        public final float[] coastDistM, coastNx, coastNz, lakeDistM, z0M, canopyM, albedo;
        public final byte[] horizonDeg;  // 8 per cell (N, NE, E, SE, S, SW, W, NW), degrees 0..90
        public final byte[] fetchLog;    // 16 per cell, fetch over water (fetchCode)
        public final byte[] waterKind;   // per fine cell
        public final boolean[] saddle;   // gap points between basins
        public boolean coarseSource;
        /**
         * WP3 additions. The closed depression holding each cell, found on the whole input grid (tile plus halo), so a
         * basin across a tile border has one floor in every tile: its spill level and its true floor (m a.s.l.; NaN
         * outside depressions). The valley floor: lowest non-sea ground within {@link #VALLEY_FLOOR_M} (m), for the
         * open-valley pools. The width of the nearest large lake (m, equivalent diameter; 0 without one).
         */
        public final float[] poolSpillM, poolFloorM, valleyFloorM, lakeWidthM;

        public Tile(Grid2 grid) {
            this.grid = grid;
            int n = grid.size();
            groundM = grid.newField();
            tpi1M = grid.newField();
            tpi5M = grid.newField();
            fillDepthM = grid.newField();
            flowAccumulation = grid.newField();
            slope = grid.newField();
            aspectDeg = grid.newField();
            svf = grid.newField();
            valleyAxisX = grid.newField();
            valleyAxisZ = grid.newField();
            valleyDepthM = grid.newField();
            taf = grid.newField();
            coastDistM = grid.newField();
            coastNx = grid.newField();
            coastNz = grid.newField();
            lakeDistM = grid.newField();
            z0M = grid.newField();
            canopyM = grid.newField();
            albedo = grid.newField();
            horizonDeg = new byte[8 * n];
            fetchLog = new byte[16 * n];
            waterKind = new byte[n];
            saddle = new boolean[n];
            poolSpillM = grid.newField();
            poolFloorM = grid.newField();
            valleyFloorM = grid.newField();
            lakeWidthM = grid.newField();
        }
    }

    /** Half-width (m) of the box in which a cell's valley floor (its lowest ground) is looked for. */
    public static final double VALLEY_FLOOR_M = 1500.0;

    /** Computes every index of {@code out.grid} from {@code in} (1-3 ms per 32×32 tile). */
    public static void build(Input in, Tile out) {
        Grid2 g = in.grid, o = out.grid;
        int nx = g.nx, nz = g.nz, n = g.size();
        double cell = g.cellM;
        int oi = (int) Math.round((o.x0M - g.x0M) / cell), oj = (int) Math.round((o.z0M - g.z0M) / cell);
        float[] h = in.groundM;
        byte[] wk = in.waterKind != null ? in.waterKind : new byte[n];
        out.coarseSource = in.coarseSource;
        float[] past = new float[16 * n];   // the sea past the input's edge, per edge cell and direction; NaN: not asked yet
        java.util.Arrays.fill(past, Float.NaN);

        // TPI over 1 km and 5 km (box means from a summed-area table, clamped to the grid)
        double[] sat = new double[(nx + 1) * (nz + 1)];
        for (int j = 0; j < nz; j++) {
            double row = 0;
            for (int i = 0; i < nx; i++) {
                row += h[g.idx(i, j)];
                sat[(i + 1) + (j + 1) * (nx + 1)] = sat[(i + 1) + j * (nx + 1)] + row;
            }
        }
        int r1 = Math.max(1, (int) Math.round(1000.0 / cell)), r5 = Math.max(2, (int) Math.round(5000.0 / cell));

        // priority flood (Barnes et al. 2014): fill level, the downstream neighbour of every cell, the pop order
        float[] fill = new float[n];
        int[] down = new int[n], order = new int[n];
        boolean[] seed = new boolean[n];
        for (int k = 0; k < n; k++) {
            int i = k % nx, j = k / nx;
            seed[k] = i == 0 || j == 0 || i == nx - 1 || j == nz - 1 || wk[k] == SEA;
        }
        int popped = flood(g, h, seed, fill, down, order);
        // the fill depth with the coarse ground as an outlet: the detailed cells next to coarse ones (and the coarse
        // cells) drain at their own height, so the smooth coarse ring cannot dam a detailed valley into a fake basin
        boolean[] coarse = in.coarse != null && in.coarse.length == n ? in.coarse : null;
        boolean anyCoarse = false;
        if (coarse != null) for (int k = 0; k < n && !anyCoarse; k++) anyCoarse = coarse[k];
        if (anyCoarse) {
            boolean[] seedC = seed.clone();
            for (int k = 0; k < n; k++) {
                if (coarse[k]) {
                    seedC[k] = true;
                    continue;
                }
                int i = k % nx, j = k / nx;
                for (int d = 0; d < 8 && !seedC[k]; d++) {
                    int a = i + DX[d], b = j + DZ[d];
                    if (a >= 0 && b >= 0 && a < nx && b < nz && coarse[g.idx(a, b)]) seedC[k] = true;
                }
            }
            fill = new float[n];
            flood(g, h, seedC, fill, new int[n], new int[n]);
        }
        // closed depressions on the whole input grid: 8-connected filled cells share one spill level; their floor is
        // the lowest of them
        float[] floorOf = new float[n];
        java.util.Arrays.fill(floorOf, Float.NaN);
        {
            int[] stack = new int[n], comp = new int[n];
            boolean[] seen = new boolean[n];
            for (int s0 = 0; s0 < n; s0++) {
                if (seen[s0] || !(fill[s0] > h[s0])) continue;
                int sp = 0, cn = 0;
                stack[sp++] = s0;
                seen[s0] = true;
                float lo = h[s0];
                while (sp > 0) {
                    int k = stack[--sp];
                    comp[cn++] = k;
                    lo = Math.min(lo, h[k]);
                    int i = k % nx, j = k / nx;
                    for (int d = 0; d < 8; d++) {
                        int a = i + DX[d], b = j + DZ[d];
                        if (a < 0 || b < 0 || a >= nx || b >= nz) continue;
                        int q = g.idx(a, b);
                        if (!seen[q] && fill[q] > h[q]) {
                            seen[q] = true;
                            stack[sp++] = q;
                        }
                    }
                }
                for (int c = 0; c < cn; c++) floorOf[comp[c]] = lo;
            }
        }
        // flow accumulation (cells, the cell itself included) in reverse pop order
        float[] acc = new float[n];
        java.util.Arrays.fill(acc, 1f);
        for (int t = popped - 1; t >= 0; t--) {
            int k = order[t];
            if (down[k] >= 0) acc[down[k]] += acc[k];
        }

        // horizons in 8 directions over 20 steps to 5 km
        int steps = 20;
        double stepM = 5000.0 / steps;

        // distances to the sea and to large lakes (vector propagation, two passes) with the nearest water cell
        int[] lakeSize = new int[n];
        boolean[] lake = largeLakes(g, wk, (int) Math.ceil(Math.PI * 1e6 / (cell * cell)), lakeSize);
        int rv = Math.max(1, (int) Math.round(VALLEY_FLOOR_M / cell));
        int[] nearSea = nearest(g, wk, null), nearLake = nearest(g, null, lake);

        for (int jo = 0; jo < o.nz; jo++) {
            for (int io = 0; io < o.nx; io++) {
                int i = io + oi, j = jo + oj;
                int ko = o.idx(io, jo);
                if (i < 0 || j < 0 || i >= nx || j >= nz) continue;
                int k = g.idx(i, j);
                float z = h[k];
                out.groundM[ko] = z;
                out.tpi1M[ko] = (float) (z - boxMean(sat, nx, nz, i, j, r1));
                out.tpi5M[ko] = (float) (z - boxMean(sat, nx, nz, i, j, r5));
                out.fillDepthM[ko] = Math.min(500f, Math.max(0f, fill[k] - z));
                out.poolSpillM[ko] = Float.isNaN(floorOf[k]) ? Float.NaN : fill[k];
                out.poolFloorM[ko] = floorOf[k];
                float vf = z;
                for (int b = Math.max(0, j - rv); b <= Math.min(nz - 1, j + rv); b++)
                    for (int a = Math.max(0, i - rv); a <= Math.min(nx - 1, i + rv); a++) {
                        int q = g.idx(a, b);
                        if (wk[q] != SEA && h[q] < vf) vf = h[q];
                    }
                out.valleyFloorM[ko] = vf;
                out.flowAccumulation[ko] = acc[k];
                // slope and aspect (aspect = the direction the slope faces, clockwise from north = −z)
                float ze = h[g.idx(Math.min(nx - 1, i + 1), j)], zw = h[g.idx(Math.max(0, i - 1), j)];
                float zs = h[g.idx(i, Math.min(nz - 1, j + 1))], zn = h[g.idx(i, Math.max(0, j - 1))];
                double dhdx = (ze - zw) / (cell * (Math.min(nx - 1, i + 1) - Math.max(0, i - 1)));
                double dhdz = (zs - zn) / (cell * (Math.min(nz - 1, j + 1) - Math.max(0, j - 1)));
                double grad = Math.hypot(dhdx, dhdz);
                out.slope[ko] = (float) Math.toDegrees(Math.atan(grad));
                out.aspectDeg[ko] = grad < 1e-6 ? 0f : (float) ((Math.toDegrees(Math.atan2(-dhdx, dhdz)) + 360.0) % 360.0);
                // horizons and sky-view factor
                double sin2 = 0;
                for (int d = 0; d < 8; d++) {
                    double ux = HX[d], uz = HZ[d], best = 0;
                    for (int s = 1; s <= steps; s++) {
                        double dist = s * stepM;
                        int a = i + (int) Math.round(ux * dist / cell), b = j + (int) Math.round(uz * dist / cell);
                        if (a < 0 || b < 0 || a >= nx || b >= nz) break;
                        best = Math.max(best, (h[g.idx(a, b)] - z) / dist);
                    }
                    double ang = Math.atan(best);
                    out.horizonDeg[8 * ko + d] = (byte) Math.min(90, Math.round(Math.toDegrees(ang)));
                    double sa = Math.sin(ang);
                    sin2 += sa * sa;
                }
                out.svf[ko] = (float) (1.0 - sin2 / 8.0);
                // valley: depth below the 5 km mean, the thermal amplification factor, the up-valley axis (against the
                // smoothed drainage)
                float vd = Math.max(0f, -out.tpi5M[ko]);
                out.valleyDepthM[ko] = vd;
                out.taf[ko] = Math.max(1f, Math.min(2.5f, 1f + vd / 500f));
                double ax = 0, az = 0;
                for (int b = Math.max(0, j - 1); b <= Math.min(nz - 1, j + 1); b++) {
                    for (int a = Math.max(0, i - 1); a <= Math.min(nx - 1, i + 1); a++) {
                        int q = g.idx(a, b);
                        if (down[q] < 0) continue;
                        double w = Math.sqrt(acc[q]);
                        ax += w * ((a - down[q] % nx));
                        az += w * ((b - down[q] / nx));
                    }
                }
                double al = Math.hypot(ax, az);
                out.valleyAxisX[ko] = al > 1e-9 ? (float) (ax / al) : 0f;
                out.valleyAxisZ[ko] = al > 1e-9 ? (float) (az / al) : 0f;
                // coast: distance and the unit vector towards the nearest sea; large lakes
                coast(g, k, nearSea[k], out.coastDistM, out.coastNx, out.coastNz, ko);
                out.lakeDistM[ko] = nearLake[k] < 0 ? Float.POSITIVE_INFINITY
                        : (float) (cell * Math.hypot(nearLake[k] % nx - i, nearLake[k] / nx - j));
                out.lakeWidthM[ko] = nearLake[k] < 0 ? 0f : (float) (2.0 * cell * Math.sqrt(lakeSize[nearLake[k]] / Math.PI));
                // fetch over water in 16 directions (towards which the wind blows FROM: direction d is where the water lies)
                for (int d = 0; d < 16; d++) {
                    double ang = 2 * Math.PI * d / 16.0, ux = Math.sin(ang), uz = -Math.cos(ang);
                    int s = wk[k] == SEA || wk[k] == LAKE ? 0 : 1;
                    double f = 0;
                    for (int last = -1; ; s++) {
                        int a = i + (int) Math.round(ux * s), b = j + (int) Math.round(uz * s);
                        if (a < 0 || b < 0 || a >= nx || b >= nz) {
                            // out of the input, which reaches 5 km past the tile only: the sea goes on
                            if (last >= 0 && wk[last] == SEA) {
                                int q = 16 * last + d;
                                if (Float.isNaN(past[q])) {
                                    past[q] = in.beyond == null ? (float) OPEN_SEA_M
                                            : (float) in.beyond.open(g.x0M + (last % nx + 0.5) * cell, g.z0M + (last / nx + 0.5) * cell, ux, uz);
                                }
                                f = Math.min(OPEN_SEA_M, f + past[q]);
                            }
                            break;
                        }
                        last = g.idx(a, b);
                        if (wk[last] != SEA && wk[last] != LAKE) break;
                        f = (s + 1) * cell;
                    }
                    out.fetchLog[16 * ko + d] = fetchCode(f);
                }
                // surface: canopy, roughness, albedo, water kind
                float forest = in.forestFraction == null ? 0f : in.forestFraction[k];
                float canopy = in.canopyM == null ? 0f : in.canopyM[k];
                byte w = wk[k];
                out.waterKind[ko] = w;
                out.canopyM[ko] = canopy;
                boolean water = w == SEA || w == LAKE || w == RIVER;
                double z0 = water ? 0.0002 : (1 - forest) * (0.03 + 0.05 * Math.min(1.0, grad)) + forest * Math.max(0.5, 0.1 * canopy);
                out.z0M[ko] = (float) z0;
                out.albedo[ko] = water ? 0.06f : 0.12f * forest + 0.2f * (1 - forest);
            }
        }
        // saddles: spill points of depressions (a cell with no fill whose upstream neighbour is filled) between ridges
        // ≥ 300 m above it within 5 km
        for (int jo = 0; jo < o.nz; jo++) {
            for (int io = 0; io < o.nx; io++) {
                int i = io + oi, j = jo + oj;
                if (i < 1 || j < 1 || i >= nx - 1 || j >= nz - 1) continue;
                int k = g.idx(i, j);
                if (fill[k] - h[k] > 1f) continue;
                boolean spill = false;
                for (int d = 0; d < 8 && !spill; d++) {
                    int q = g.idx(i + DX[d], j + DZ[d]);
                    spill = down[q] == k && fill[q] - h[q] > 10f;
                }
                if (!spill) continue;
                // ridges on both sides across the gap: the highest ground within 5 km on either side of the flow line
                int q = down[k];
                double fx = q < 0 ? 1 : (q % nx - i), fz = q < 0 ? 0 : (q / nx - j), fl = Math.hypot(fx, fz);
                double px = -fz / Math.max(1e-9, fl), pz = fx / Math.max(1e-9, fl);
                double left = 0, right = 0;
                for (int s = 1; s * cell <= 5000.0; s++) {
                    int a = i + (int) Math.round(px * s), b = j + (int) Math.round(pz * s);
                    if (a >= 0 && b >= 0 && a < nx && b < nz) left = Math.max(left, h[g.idx(a, b)] - h[k]);
                    a = i - (int) Math.round(px * s);
                    b = j - (int) Math.round(pz * s);
                    if (a >= 0 && b >= 0 && a < nx && b < nz) right = Math.max(right, h[g.idx(a, b)] - h[k]);
                }
                out.saddle[o.idx(io, jo)] = left >= 300.0 && right >= 300.0;
            }
        }
    }

    private static final byte SEA = 1, LAKE = 2, RIVER = 3;   // WaterKind ordinals
    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1}, DZ = {0, 0, 1, -1, 1, -1, 1, -1};
    /** The 8 horizon directions N, NE, E, SE, S, SW, W, NW as unit vectors (N = −z). */
    private static final double[] HX = {0, 0.7071, 1, 0.7071, 0, -0.7071, -1, -0.7071};
    private static final double[] HZ = {-1, -0.7071, 0, 0.7071, 1, 0.7071, 0, -0.7071};

    private static double boxMean(double[] sat, int nx, int nz, int i, int j, int r) {
        int a0 = Math.max(0, i - r), a1 = Math.min(nx - 1, i + r), b0 = Math.max(0, j - r), b1 = Math.min(nz - 1, j + r);
        int w = nx + 1;
        double s = sat[(a1 + 1) + (b1 + 1) * w] - sat[a0 + (b1 + 1) * w] - sat[(a1 + 1) + b0 * w] + sat[a0 + b0 * w];
        return s / ((a1 - a0 + 1) * (b1 - b0 + 1));
    }

    /**
     * The priority flood from the seed cells (Barnes et al. 2014): fill level, downstream neighbour (−1 at seeds) and
     * pop order of every cell; returns the number of cells popped.
     */
    private static int flood(Grid2 g, float[] h, boolean[] seed, float[] fill, int[] down, int[] order) {
        int nx = g.nx, nz = g.nz, n = g.size();
        boolean[] done = new boolean[n];
        java.util.PriorityQueue<long[]> pq = new java.util.PriorityQueue<>((a, b) -> Double.compare(Double.longBitsToDouble(a[0]), Double.longBitsToDouble(b[0])) != 0
                ? Double.compare(Double.longBitsToDouble(a[0]), Double.longBitsToDouble(b[0])) : Long.compare(a[1], b[1]));
        long seq = 0;
        for (int k = 0; k < n; k++) {
            if (!seed[k]) continue;
            fill[k] = h[k];
            down[k] = -1;
            done[k] = true;
            pq.add(new long[]{Double.doubleToLongBits(h[k]), seq++, k});
        }
        int popped = 0;
        while (!pq.isEmpty()) {
            long[] e = pq.poll();
            int k = (int) e[2];
            order[popped++] = k;
            int i = k % nx, j = k / nx;
            for (int d = 0; d < 8; d++) {
                int a = i + DX[d], b = j + DZ[d];
                if (a < 0 || b < 0 || a >= nx || b >= nz) continue;
                int q = g.idx(a, b);
                if (done[q]) continue;
                done[q] = true;
                fill[q] = Math.max(h[q], fill[k]);
                down[q] = k;
                pq.add(new long[]{Double.doubleToLongBits(fill[q]), seq++, q});
            }
        }
        return popped;
    }

    /** Lake cells of connected lakes of at least minCells cells; {@code sizeOut} gets each lake cell's lake size (cells). */
    private static boolean[] largeLakes(Grid2 g, byte[] wk, int minCells, int[] sizeOut) {
        int n = g.size();
        boolean[] out = new boolean[n], seen = new boolean[n];
        int[] stack = new int[n], comp = new int[n];
        for (int s = 0; s < n; s++) {
            if (seen[s] || wk[s] != LAKE) continue;
            int sp = 0, cn = 0;
            stack[sp++] = s;
            seen[s] = true;
            while (sp > 0) {
                int k = stack[--sp];
                comp[cn++] = k;
                int i = k % g.nx, j = k / g.nx;
                for (int d = 0; d < 4; d++) {
                    int a = i + DX[d], b = j + DZ[d];
                    if (a < 0 || b < 0 || a >= g.nx || b >= g.nz) continue;
                    int q = g.idx(a, b);
                    if (!seen[q] && wk[q] == LAKE) {
                        seen[q] = true;
                        stack[sp++] = q;
                    }
                }
            }
            for (int c = 0; c < cn; c++) sizeOut[comp[c]] = cn;
            if (cn >= minCells) for (int c = 0; c < cn; c++) out[comp[c]] = true;
        }
        return out;
    }

    /** Nearest target cell of every cell (−1 if none): sea cells (wk SEA) or the given mask; two-pass vector propagation. */
    private static int[] nearest(Grid2 g, byte[] wk, boolean[] mask) {
        int n = g.size(), nx = g.nx, nz = g.nz;
        int[] near = new int[n];
        float[] d2 = new float[n];
        for (int k = 0; k < n; k++) {
            boolean t = mask != null ? mask[k] : wk[k] == SEA;
            near[k] = t ? k : -1;
            d2[k] = t ? 0f : Float.POSITIVE_INFINITY;
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int jj = 0; jj < nz; jj++) {
                int j = pass == 0 ? jj : nz - 1 - jj;
                for (int ii = 0; ii < nx; ii++) {
                    int i = pass == 0 ? ii : nx - 1 - ii;
                    int k = g.idx(i, j);
                    for (int d = 0; d < 8; d++) {
                        int a = i + DX[d], b = j + DZ[d];
                        if (a < 0 || b < 0 || a >= nx || b >= nz) continue;
                        int c = near[g.idx(a, b)];
                        if (c < 0) continue;
                        float dd = (float) ((c % nx - i) * (c % nx - i) + (c / nx - j) * (c / nx - j));
                        if (dd < d2[k]) {
                            d2[k] = dd;
                            near[k] = c;
                        }
                    }
                }
            }
        }
        return near;
    }

    private static void coast(Grid2 g, int k, int sea, float[] dist, float[] nx, float[] nz, int ko) {
        if (sea < 0) {
            dist[ko] = Float.POSITIVE_INFINITY;
            nx[ko] = nz[ko] = 0f;
            return;
        }
        double dx = sea % g.nx - k % g.nx, dz = sea / g.nx - k / g.nx, l = Math.hypot(dx, dz);
        dist[ko] = (float) (l * g.cellM);
        nx[ko] = l > 0 ? (float) (dx / l) : 0f;
        nz[ko] = l > 0 ? (float) (dz / l) : 0f;
    }
}
