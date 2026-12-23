package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Where an ice shelf may float in an open-seas world ({@code WorldSeaIce} 1): on sea fed by a land ice sheet that
 * reaches the coast.
 *
 * <p>Read from the coarse grid (one cell = 256 native pixels, 7.68 km), the same tensor the drainage network reads.
 * A coarse cell is <em>ice sheet</em> when it is land with its warmest month below freezing
 * ({@code t + 1.414 tStd < ICE_TMAX + 0.5}, the classifier's perennial-ice test with a half-degree margin). Only
 * ice-sheet cells that touch the sea (8-neighbour) are sources, and the distance from them is measured through sea
 * cells only (8-neighbour chamfer, at most {@value #MAX_CELLS} cells): an inland ice cap, or one across a strait,
 * feeds no shelf on a coast without a glacier.
 *
 * <p>A pixel is shelf when its distance (bilinear between the 4 surrounding cell centres, over those that are a source or sea within reach) is at most {@code Dmax(t) * (1 + 0.25 warp)} with
 * {@code Dmax = 20 km * smoothstep(-8, -10, t) + 100 km * smoothstep(-9, -20, t)}: no step at the -9 degC viability
 * limit, 20 km at -10 degC, 120 km at -20 degC and colder. Distances are from cell centres and not reduced by half a
 * cell, so the coarse grid's error (about half a cell) makes shelves smaller, never larger.
 *
 * <p>Pure function of the coarse grid and position (no tile or chunk seams). The distances are solved once per block
 * of {@value #B} x {@value #B} cells and kept in a small LRU, dropped when the pipeline changes. Runs only on the
 * inference thread (where all classification runs), like the drainage network's own coarse reads.
 */
final class SeaIceField {
    /** Shelves start to appear below this mean annual temperature (degC); full 20 km reach at -10. */
    static final float SHELF_T_START = -8f;
    /** Deepest sea floor (m) a shelf floats over. */
    static final float MAX_DEPTH_M = -1200f;
    static final int MAX_CELLS = 16;
    /** A source cell's warmest month must be this far below ICE_TMAX, so the ice sheet (not tundra) reaches the coast at pixel level. */
    static float SEED_MARGIN = Float.parseFloat(System.getProperty("td.seaice.margin", "3"));
    static final int B = 16;
    private static final float FAR = 1000f;
    private static final int MAX_BLOCKS = 256;

    private static final FastNoiseLite WARP = noise();
    private static Object owner;
    private static final Map<Long, float[]> BLOCKS = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, float[]> e) {
            return size() > MAX_BLOCKS;
        }
    };

    static {
        WorldCaches.also(SeaIceField.class, "BLOCKS", SeaIceField::forget);
    }

    private SeaIceField() {
    }

    /** The pipeline goes on to another world: what is kept is of the last one. */
    static synchronized void forget() {
        BLOCKS.clear();
    }

    private static FastNoiseLite noise() {
        FastNoiseLite n = new FastNoiseLite(70411);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(2);
        n.SetFractalLacunarity(2f);
        n.SetFractalGain(0.5f);
        return n;
    }

    static float cellKm() {
        return WorldPipelineModelConfig.nativeResolution() * 256f / 1000f;
    }

    /** Shelf reach (km) at mean annual temperature t. */
    static float dmaxKm(float t) {
        return 20f * smooth(-8f, -10f, t) + 100f * smooth(-9f, -20f, t);
    }

    private static float smooth(float a, float b, float v) {
        float s = Math.max(0f, Math.min(1f, (v - a) / (b - a)));
        return s * s * (3f - 2f * s);
    }

    /** Whether sea at world position (metres) with mean temperature t lies on an ice shelf. */
    static boolean iceShelfAt(double mx, double mz, float t) {
        float dmax = dmaxKm(t);
        if (dmax <= 0f) return false;
        float d = distanceKm(mx, mz);
        if (d > 1.25f * dmax) return false;
        float warp = WARP.GetNoise((float) (mx / 25000.0), (float) (mz / 25000.0));
        return d <= dmax * (1f + 0.25f * warp);
    }

    /** Distance (km) through the sea to an ice sheet that reaches the coast; large where there is none. */
    static synchronized float distanceKm(double mx, double mz) {
        Object p = testSource != null ? testSource : LocalTerrainProvider.livePipeline();
        if (p == null) return FAR;
        if (owner != p) {
            BLOCKS.clear();
            owner = p;
        }
        double cs = WorldPipelineModelConfig.nativeResolution() * 256.0;
        double u = mz / cs - 0.5, v = mx / cs - 0.5;   // cell centres at (c + 0.5) cells
        int ci = (int) Math.floor(u), cj = (int) Math.floor(v);
        float fu = (float) (u - ci), fv = (float) (v - cj);
        float d00 = node(p, ci, cj), d01 = node(p, ci, cj + 1), d10 = node(p, ci + 1, cj), d11 = node(p, ci + 1, cj + 1);
        // land that is not a source (and sea out of reach) is left out of the interpolation, so the shelf meets the coast
        float w00 = d00 < FAR ? (1 - fu) * (1 - fv) : 0f, w01 = d01 < FAR ? (1 - fu) * fv : 0f;
        float w10 = d10 < FAR ? fu * (1 - fv) : 0f, w11 = d11 < FAR ? fu * fv : 0f;
        float ws = w00 + w01 + w10 + w11;
        if (ws < 1e-4f) return FAR;
        float d = (w00 * d00 + w01 * d01 + w10 * d10 + w11 * d11) / ws;
        return d * cellKm();
    }

    private static float node(Object p, int ci, int cj) {
        int bi = Math.floorDiv(ci, B), bj = Math.floorDiv(cj, B);
        long key = ((long) bi << 32) ^ (bj & 0xffffffffL);
        float[] blk = BLOCKS.get(key);
        if (blk == null) {
            blk = solve(p, bi * B, bj * B);
            BLOCKS.put(key, blk);
        }
        return blk[(ci - bi * B) * B + (cj - bj * B)];
    }

    /** Distances (cells) for the block of cells [ci0, ci0+B) x [cj0, cj0+B). */
    static float[] solve(Object p, int ci0, int cj0) {
        int pad = MAX_CELLS + 1, W = B + 2 * pad, n = W * W;
        int ai = ci0 - pad, aj = cj0 - pad;
        FloatTensor t = coarse(p, ai, aj, ai + W, aj + W);
        boolean[] sea = new boolean[n], ice = new boolean[n];
        for (int k = 0; k < n; k++) {
            float w = t.data[6 * n + k];
            if (w <= 1e-6f) continue;
            float e = t.data[k] / w;
            float elev = Math.signum(e) * e * e;
            float temp = t.data[2 * n + k] / w;
            float std = Math.max(0f, t.data[3 * n + k] / w) / 100f;
            sea[k] = elev < 0f;
            ice[k] = elev > 0f && temp + 1.414f * std < BiomeClassifier.ICE_TMAX - SEED_MARGIN;
        }
        float[] dist = new float[n];
        java.util.Arrays.fill(dist, FAR);
        PriorityQueue<long[]> q = new PriorityQueue<>((a, b) -> Float.compare(Float.intBitsToFloat((int) a[0]), Float.intBitsToFloat((int) b[0])));
        for (int r = 1; r < W - 1; r++)
            for (int c = 1; c < W - 1; c++) {
                int k = r * W + c;
                if (!ice[k]) continue;
                boolean coast = false;
                for (int dr = -1; dr <= 1 && !coast; dr++)
                    for (int dc = -1; dc <= 1; dc++) if (sea[k + dr * W + dc]) { coast = true; break; }
                if (coast) {
                    dist[k] = 0f;
                    q.add(new long[]{Float.floatToIntBits(0f), k});
                }
            }
        final float diag = (float) Math.sqrt(2.0);
        while (!q.isEmpty()) {
            long[] e = q.poll();
            float d = Float.intBitsToFloat((int) e[0]);
            int k = (int) e[1];
            if (d > dist[k]) continue;
            int r = k / W, c = k % W;
            for (int dr = -1; dr <= 1; dr++)
                for (int dc = -1; dc <= 1; dc++) {
                    if (dr == 0 && dc == 0) continue;
                    int rr = r + dr, cc = c + dc;
                    if (rr < 0 || cc < 0 || rr >= W || cc >= W) continue;
                    int kk = rr * W + cc;
                    if (!sea[kk]) continue;   // through the sea only
                    float nd = d + (dr != 0 && dc != 0 ? diag : 1f);
                    if (nd > MAX_CELLS || nd >= dist[kk]) continue;
                    dist[kk] = nd;
                    q.add(new long[]{Float.floatToIntBits(nd), kk});
                }
        }
        float[] out = new float[B * B];
        for (int r = 0; r < B; r++)
            System.arraycopy(dist, (r + pad) * W + pad, out, r * B, B);
        return out;
    }

    /**
     * The coarse cells read (channels as {@link WorldPipeline#getCoarseSlice}). In a planet world with the planet's
     * true temperatures put back (the model saw them compressed, and would show too mild a pole for any ice sheet);
     * every other world gets the plain slice.
     */
    static FloatTensor coarse(Object p, int ci0, int cj0, int ci1, int cj1) {
        if (p instanceof Source s) return s.get(ci0, cj0, ci1, cj1);
        return ((WorldPipeline) p).getClimateCoarse(ci0, cj0, ci1, cj1);
    }

    /** Coarse slices [7, h, w] (weighted channels, weight in 6). Tests only: replaces the pipeline when set. */
    interface Source {
        FloatTensor get(int ci0, int cj0, int ci1, int cj1);
    }

    static volatile Source testSource;
}
