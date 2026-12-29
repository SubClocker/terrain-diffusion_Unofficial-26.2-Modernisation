package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.world.WorldGlacial;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Topographic indices of the 30 m ground for the soils and the vegetation, kept per tile in its
 * {@link FloraGrid}, and for the biomes that need wet ground, till or a shore ({@link BiomeClassifier}); they change no
 * terrain:
 *
 * <ul>
 *   <li>{@link #TWI}: the topographic wetness index ln(a / tan&beta;) of Beven and Kirkby (1979), with
 *   the specific catchment area {@code a} and the local slope {@code tan&beta;} of the multiple flow
 *   direction algorithm of Quinn, Beven, Chevallier and Planchon (1991, Hydrological Processes 5, the
 *   one TOPMODEL uses): each pixel passes its accumulated area to all its lower neighbours in
 *   proportion to {@code tan&beta;_i L_i}, with the contour lengths {@code L = 0.5} of the pixel
 *   across a side and {@code 0.354} across a corner; {@code a = A / &Sigma;L_i} and
 *   {@code tan&beta; = &Sigma;tan&beta;_i L_i / &Sigma;L_i} over the lower neighbours. Depressions are filled
 *   first (Priority-Flood+&epsilon;, Barnes, Lehman and Mulla 2014), as TOPMODEL fills its DEMs;
 *   {@code tan&beta;} is held at least {@link #TAN_MIN}.</li>
 *   <li>{@link #ICE}: the weight of the LGM ice {@link GlacialSculpt} reconstructs (0..1), and
 *   {@link #FRESH}: the part of it within a few kilometres of today's ice, the ground freed last;</li>
 *   <li>{@link #SEA_DIST}: distance to the sea (m, {@link Shore#FAR} where none is near), and {@link #EXPOSURE}: how
 *   open to the waves the nearest shore is (0..1), and {@link #HIGH_WATER}: the level (m) the spring high water has when
 *   it gets there ({@link Shore#DRY} where it never does), see {@link Shore}.</li>
 * </ul>
 *
 * <p>Pure function of the seed and the absolute native position: computed per {@link #B} px block
 * aligned to absolute pixels from the finished 30 m ground of the block and a {@link #M} px margin
 * (2.9 km), so every tile that holds a pixel sees the same value: on the test world's hills the index of
 * a block differs from the one a window twice as wide gives by at most 0.02 with an 80 px margin
 * (by 0.65 with 48 px, the flow directions dispersing catchments far upslope). Catchments are capped
 * ({@link #A_MAX}) on valley floors. Closed hollows wider than the margin fill differently in the windows of two
 * blocks, so the index is worked out {@link #BAND} px beyond a block's edges, and across that band one block's gives way
 * to the other's along a wavy line. Runs on the inference thread, with the tile.
 */
public final class TopoIndices {
    /** Channels of {@link #window}. */
    public static final int TWI = 0, ICE = 1, FRESH = 2, SEA_DIST = 3, EXPOSURE = 4, HIGH_WATER = 5, CHANNELS = 6;
    static final int B = 64, M = 96, N = B + 2 * M;
    /**
     * Pixels read round the ground of the blocks and thrown away. The outermost four of any window of {@link WorldPipeline#get}
     * are up to 25 mm off, since the smoothing of the models' ground lacks what lies beyond them, and which blocks are read
     * together depends on what was asked for before: with those four pixels in it, the index of a block would depend on that too.
     */
    static final int RIM = 8;
    /** Pixels beyond the edges of a block for which its wetness index is kept, and the side of that map. */
    private static final int BAND = 12, WB = B + 2 * BAND;
    /** How far (px) the line between two blocks' wetness index strays from their edge; the rest of the band blends. */
    private static final float STRAY = 8f;
    private static final FastNoiseLite STRAY_NOISE = new FastNoiseLite(60317);

    static {
        STRAY_NOISE.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        STRAY_NOISE.SetFractalType(FastNoiseLite.FractalType.FBm);
        STRAY_NOISE.SetFractalOctaves(2);
        STRAY_NOISE.SetFrequency(1f / 14f);
    }
    /** Margin of the ice reconstruction: the 1.2 km headwall reach of {@link GlacialSculpt} and the 3 km forefield. */
    static final int MI = 112, NI = B + 2 * MI;
    private static final float RES = 30f;
    /** Least tan&beta; (flats and filled depressions). */
    static final float TAN_MIN = 0.001f;
    /** Largest specific catchment area (m) counted: valley floors and channels saturate there. */
    static final float A_MAX = 3000f;
    /** Priority-Flood+&epsilon; step across a filled flat (m). */
    private static final float EPS = 1e-3f;
    /** Distance to today's ice (m) within which LGM ice ground counts as freed last (glacier forefields). */
    static final float FRESH_NEAR = 1500f, FRESH_FAR = 3500f;

    private record Key(long stamp, int bi, int bj) {
    }

    private static final int CACHE_BLOCKS = 128;
    /** Per block its wetness index ({@link #WB} wide) and, once a window needed them, the other channels. */
    private static final Map<Key, float[][]> CACHE = WorldCaches.kept(new LinkedHashMap<Key, float[][]>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, float[][]> e) {
            return size() > CACHE_BLOCKS;
        }
    });

    private TopoIndices() {
    }

    /** {@code (CHANNELS, H, W)} of native rows i1..i2, columns j1..j2. */
    static float[] window(WorldPipeline p, long stamp, int i1, int j1, int i2, int j2) {
        int H = i2 - i1, W = j2 - j1, hw = H * W;
        float[] out = new float[CHANNELS * hw];
        int bi0 = Math.floorDiv(i1 - BAND, B), bi1 = Math.floorDiv(i2 - 1 + BAND, B);
        int bj0 = Math.floorDiv(j1 - BAND, B), bj1 = Math.floorDiv(j2 - 1 + BAND, B), nj = bj1 - bj0 + 1;
        float[][][] blocks = blocks(p, stamp, bi0, bj0, bi1, bj1, i1, j1, i2, j2);
        for (int bi = bi0; bi <= bi1; bi++)
            for (int bj = bj0; bj <= bj1; bj++) {
                float[] d = blocks[(bi - bi0) * nj + bj - bj0][1];
                int r0 = Math.max(i1, bi * B), r1 = Math.min(i2, bi * B + B);
                int c0 = Math.max(j1, bj * B), c1 = Math.min(j2, bj * B + B);
                for (int ch = TWI + 1; ch < CHANNELS; ch++)
                    for (int r = r0; r < r1; r++) {
                        int src = ch * B * B + (r - bi * B) * B - bj * B, dst = ch * hw + (r - i1) * W - j1;
                        for (int c = c0; c < c1; c++) out[dst + c] = d[src + c];
                    }
            }
        for (int r = i1; r < i2; r++) {
            int bi = Math.floorDiv(r, B), u = r - bi * B;
            boolean edgeI = u < BAND || u >= B - BAND;
            for (int c = j1; c < j2; c++) {
                int bj = Math.floorDiv(c, B), v = c - bj * B, k = (bi - bi0) * nj + bj - bj0;
                boolean edgeJ = v < BAND || v >= B - BAND;
                float a = wet(blocks[k][0], u, v);
                if (edgeI || edgeJ) {
                    // the block across the nearer edge of each direction, and how much of it counts here
                    int di = u < B / 2 ? -1 : 1, dj = v < B / 2 ? -1 : 1;
                    float wi = edgeI ? across(di < 0 ? u : B - 1 - u, di * STRAY_NOISE.GetNoise(r, c)) : 0f;
                    float wj = edgeJ ? across(dj < 0 ? v : B - 1 - v, dj * STRAY_NOISE.GetNoise(r + 7919f, c)) : 0f;
                    if (wi > 0f || wj > 0f) {
                        float ai = wi > 0f ? wet(blocks[k + di * nj][0], u - di * B, v) : 0f;
                        float aj = wj > 0f ? wet(blocks[k + dj][0], u, v - dj * B) : 0f;
                        float ij = wi > 0f && wj > 0f ? wet(blocks[k + di * nj + dj][0], u - di * B, v - dj * B) : 0f;
                        a = (1f - wi) * ((1f - wj) * a + wj * aj) + wi * ((1f - wj) * ai + wj * ij);
                    }
                }
                out[(r - i1) * W + c - j1] = a;
            }
        }
        return out;
    }

    /** The wetness index a block's window gives the pixel u rows and v columns from its corner. */
    private static float wet(float[] block, int u, int v) {
        return block[(u + BAND) * WB + v + BAND];
    }

    /** Weight of the block across an edge for the pixel {@code d} pixels inside it, with the noise there (-1..1). */
    private static float across(int d, float noise) {
        float soft = BAND - STRAY;
        // both blocks measure the same signed way to the wavy line, so their weights sum to one
        float x = 0.5f - (d + 0.5f - STRAY * Math.max(-1f, Math.min(1f, noise))) / (2f * soft);
        return x <= 0f ? 0f : x >= 1f ? 1f : x * x * (3f - 2f * x);
    }

    /**
     * The blocks bi0..bi1 x bj0..bj1, row by row: {wetness index, other channels}, the latter only for those the window
     * i1..i2 x j1..j2 lies on. Those not kept are worked out together: their ground is read in one piece, the same for each
     * whatever is read with it ({@link #RIM}), and the index and the shore of each, which need nothing else, on all cores.
     */
    private static float[][][] blocks(WorldPipeline p, long stamp, int bi0, int bj0, int bi1, int bj1, int i1, int j1, int i2, int j2) {
        int nj = bj1 - bj0 + 1, count = (bi1 - bi0 + 1) * nj;
        float[][][] out = new float[count][][];
        boolean[] full = new boolean[count];
        int mi0 = Integer.MAX_VALUE, mi1 = Integer.MIN_VALUE, mj0 = Integer.MAX_VALUE, mj1 = Integer.MIN_VALUE;
        java.util.List<Integer> missing = new java.util.ArrayList<>();
        synchronized (CACHE) {
            for (int k = 0; k < count; k++) {
                int bi = bi0 + k / nj, bj = bj0 + k % nj;
                full[k] = bi * B < i2 && bi * B + B > i1 && bj * B < j2 && bj * B + B > j1;
                float[][] held = CACHE.get(new Key(stamp, bi, bj));
                out[k] = held == null ? new float[2][] : held.clone();
                if (out[k][0] != null && (out[k][1] != null || !full[k])) continue;
                missing.add(k);
                mi0 = Math.min(mi0, bi);
                mi1 = Math.max(mi1, bi);
                mj0 = Math.min(mj0, bj);
                mj1 = Math.max(mj1, bj);
            }
        }
        if (missing.isEmpty()) return out;
        int gi = mi0 * B - M, gj = mj0 * B - M, gH = (mi1 - mi0 + 1) * B + 2 * M, gW = (mj1 - mj0 + 1) * B + 2 * M;
        float[] all = ground(p, gi, gj, gH, gW);
        int m = missing.size();
        float[] open = joined(p, all, gi, gj, gH, gW);
        byte[][] lagoon = new byte[m][];
        if (BarrierIslands.on() && hasSea(open))
            for (int q = 0; q < m; q++) {
                int k = missing.get(q), i0 = (bi0 + k / nj) * B - M, j0 = (bj0 + k % nj) * B - M;
                if (full[k] && hasSea(crop(open, gW, i0 - gi, j0 - gj))) lagoon[q] = BarrierIslands.lagoonMask(p, i0, j0, N, N);
            }
        java.util.List<java.util.List<Shore.Mouth>> mouths = new java.util.ArrayList<>();
        for (int q = 0; q < m; q++) {
            int k = missing.get(q), i0 = (bi0 + k / nj) * B - M, j0 = (bj0 + k % nj) * B - M;
            mouths.add(full[k] && hasSea(crop(open, gW, i0 - gi, j0 - gj)) ? mouths(p, i0, j0) : java.util.List.of());
        }
        boolean planet = p.planet() != null;
        long seed = p.glacialSeed();
        java.util.stream.IntStream.range(0, 2 * m).parallel().forEach(t -> {
            int q = t / 2, k = missing.get(q), bi = bi0 + k / nj, bj = bj0 + k % nj;
            boolean index = t % 2 == 0;
            if (index ? out[k][0] != null : !full[k] || out[k][1] != null) return;
            float[] ground = crop(index ? all : open, gW, bi * B - M - gi, bj * B - M - gj);
            if (index) out[k][0] = middle(twi(ground, N));
            else out[k][1] = shore(ground, lagoon[q], BarrierIslands.tideAmplitude(
                    BarrierIslands.noisePos((bi + 0.5) * B, (bj + 0.5) * B, planet), seed), mouths.get(q));
        });
        for (int k : missing) {
            int bi = bi0 + k / nj, bj = bj0 + k % nj;
            if (full[k] && WorldGlacial.on()) ice(p, bi, bj, out[k][1]);
            synchronized (CACHE) {
                CACHE.put(new Key(stamp, bi, bj), out[k].clone());
            }
        }
        return out;
    }

    /** The ground of the h x w pixels from (i0, j0) on, every one as a wider window would give it. */
    static float[] ground(WorldPipeline p, int i0, int j0, int h, int w) {
        float[] a = p.get(i0 - RIM, j0 - RIM, i0 + h + RIM, j0 + w + RIM, false)[0], out = new float[h * w];
        for (int r = 0; r < h; r++) System.arraycopy(a, (r + RIM) * (w + 2 * RIM) + RIM, out, r * w, w);
        return out;
    }

    /** The mouths of large rivers in the sea near the N x N window at native (i0, j0), in its pixels. */
    private static java.util.List<Shore.Mouth> mouths(WorldPipeline p, int i0, int j0) {
        HydroNetwork hydro = p.hydro();
        if (hydro == null) return java.util.List.of();
        java.util.List<Shore.Mouth> out = new java.util.ArrayList<>();
        final int C = HydroNetwork.CELL, far = 1 + (int) (Shore.Mouth.END / RES);
        for (int ci = Math.floorDiv(i0 - far, C); ci <= Math.floorDiv(i0 + N + far, C); ci++)
            for (int cj = Math.floorDiv(j0 - far, C); cj <= Math.floorDiv(j0 + N + far, C); cj++) {
                HydroNetwork.Cell a = hydro.cell(ci, cj);
                if (!a.isRiver() || a.dir() < 0 || !hydro.cell(a.receiverI(), a.receiverJ()).is(HydroNetwork.SEA)) continue;
                // the coast is taken half way between the two cells' centres
                Shore.Mouth m = Shore.Mouth.of(0.5f * C * (ci + a.receiverI() + 1) - i0, 0.5f * C * (cj + a.receiverJ() + 1) - j0, a.discharge());
                if (m != null) out.add(m);
            }
        return out;
    }

    /**
     * The ground {@code z} (first pixel gi, gj) with the dips that no water joins to the sea ({@link CoastStep#dips})
     * filled to sea level: only the sea, and water long enough for waves of its own, has beaches, mud and salt marsh.
     */
    private static float[] joined(WorldPipeline p, float[] z, int gi, int gj, int gH, int gW) {
        boolean[] dips = hasSea(z) ? CoastStep.dips(p, z, gi, gj, gH, gW) : null;
        if (dips == null) return z;
        float[] out = z.clone();
        for (int k = 0; k < out.length; k++) if (dips[k]) out[k] = 0f;
        return out;
    }

    /** The N x N window from row r0, column c0 of a map W wide. */
    private static float[] crop(float[] a, int W, int r0, int c0) {
        float[] g = new float[N * N];
        for (int r = 0; r < N; r++) System.arraycopy(a, (r0 + r) * W + c0, g, r * N, N);
        return g;
    }

    /** The part of a map of a block's window that is kept: the block and {@link #BAND} pixels around it. */
    private static float[] middle(float[] twi) {
        float[] d = new float[WB * WB];
        for (int r = 0; r < WB; r++) System.arraycopy(twi, (r + M - BAND) * N + M - BAND, d, r * WB, WB);
        return d;
    }

    /** The channels of a block that say where the sea is (the first one, the wetness index, stays empty). */
    private static float[] shore(float[] ground, byte[] lagoon, float tide, java.util.List<Shore.Mouth> mouths) {
        float[] d = new float[CHANNELS * B * B];
        java.util.Arrays.fill(d, SEA_DIST * B * B, (SEA_DIST + 1) * B * B, Shore.FAR);
        java.util.Arrays.fill(d, HIGH_WATER * B * B, (HIGH_WATER + 1) * B * B, Shore.DRY);
        float[][] shore = Shore.of(ground, N, lagoon, tide, mouths);
        if (shore != null)
            for (int r = 0; r < B; r++) {
                System.arraycopy(shore[0], (r + M) * N + M, d, (SEA_DIST * B + r) * B, B);
                System.arraycopy(shore[1], (r + M) * N + M, d, (EXPOSURE * B + r) * B, B);
                System.arraycopy(shore[2], (r + M) * N + M, d, (HIGH_WATER * B + r) * B, B);
            }
        return d;
    }

    /** Writes the {@link #ICE} and {@link #FRESH} channels of block (bi, bj). */
    private static void ice(WorldPipeline p, int bi, int bj, float[] d) {
        float[] ice = GlacialSculpt.iceCover(p, bi * B - MI, bj * B - MI, NI);
        if (ice == null) return;
        int nn = NI * NI;
        for (int r = 0; r < B; r++)
            for (int c = 0; c < B; c++) {
                int x = (r + MI) * NI + c + MI;
                float g = ice[x];
                d[ICE * B * B + r * B + c] = g;
                d[FRESH * B * B + r * B + c] = g * GlacialSculpt.sstep(FRESH_FAR, FRESH_NEAR, ice[nn + x]);
            }
    }

    private static boolean hasSea(float[] z) {
        for (float v : z) if (v < 0f) return true;
        return false;
    }

    static void clear() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    // ------------------------------------------------------------------------------------------

    /** D8 offsets: sides, then corners. */
    private static final int[] DI = {-1, 1, 0, 0, -1, -1, 1, 1}, DJ = {0, 0, -1, 1, -1, 1, -1, 1};
    /** Distance to each neighbour (m) and contour length across to it (m), Quinn et al. 1991. */
    private static final float[] DIST = new float[8], CONTOUR = new float[8];

    static {
        for (int k = 0; k < 8; k++) {
            boolean corner = k >= 4;
            DIST[k] = corner ? (float) (RES * Math.sqrt(2)) : RES;
            CONTOUR[k] = corner ? 0.354f * RES : 0.5f * RES;
        }
    }

    /**
     * ln(a / tan&beta;) of every pixel of an n x n window of ground (m): filled by Priority-Flood+&epsilon;
     * from the window's edge and the sea, then the multiple flow direction accumulation of Quinn et al.
     * 1991 from the highest pixel down.
     */
    public static float[] twi(float[] z, int n) {
        int nn = n * n;
        float[] f = new float[nn];
        int[] order = new int[nn];
        boolean[] seen = new boolean[nn];
        // binary heap on (fill, index)
        float[] hk = new float[nn];
        int[] hv = new int[nn];
        int hn = 0;
        for (int v = 0; v < nn; v++) {
            int i = v / n, j = v % n;
            if (i == 0 || j == 0 || i == n - 1 || j == n - 1 || z[v] <= 0f) {
                seen[v] = true;
                f[v] = z[v];
                hn = push(hk, hv, hn, f[v], v);
            }
        }
        int cnt = 0;
        while (hn > 0) {
            int v = hv[0];
            float fv = hk[0];
            hn = pop(hk, hv, hn);
            order[cnt++] = v;
            int i = v / n, j = v % n;
            for (int k = 0; k < 8; k++) {
                int ii = i + DI[k], jj = j + DJ[k];
                if (ii < 0 || jj < 0 || ii >= n || jj >= n) continue;
                int u = ii * n + jj;
                if (seen[u]) continue;
                seen[u] = true;
                f[u] = Math.max(z[u], fv + EPS);
                hn = push(hk, hv, hn, f[u], u);
            }
        }
        // accumulation, highest first (the flood's order reversed: every pixel after all above it)
        float[] area = new float[nn];
        java.util.Arrays.fill(area, RES * RES);
        float[] out = new float[nn];
        float[] w = new float[8];
        for (int q = cnt - 1; q >= 0; q--) {
            int v = order[q];
            int i = v / n, j = v % n;
            float sw = 0f, sl = 0f;
            for (int k = 0; k < 8; k++) {
                w[k] = 0f;
                int ii = i + DI[k], jj = j + DJ[k];
                if (ii < 0 || jj < 0 || ii >= n || jj >= n) continue;
                float dz = f[v] - f[ii * n + jj];
                if (dz <= 0f) continue;
                float t = dz / DIST[k];
                w[k] = t * CONTOUR[k];
                sw += w[k];
                sl += CONTOUR[k];
            }
            if (sw <= 0f) {   // an outlet: the window's edge or the sea
                out[v] = (float) Math.log(Math.min(A_MAX, area[v] / RES) / TAN_MIN);
                continue;
            }
            float a = Math.min(A_MAX, area[v] / sl);
            float tb = Math.max(TAN_MIN, sw / sl);
            out[v] = (float) Math.log(a / tb);
            for (int k = 0; k < 8; k++) {
                if (w[k] > 0f) area[(i + DI[k]) * n + j + DJ[k]] += area[v] * w[k] / sw;
            }
        }
        return out;
    }

    private static int push(float[] k, int[] v, int n, float key, int val) {
        int c = n++;
        while (c > 0) {
            int p = (c - 1) >> 1;
            if (k[p] < key || (k[p] == key && v[p] < val)) break;
            k[c] = k[p];
            v[c] = v[p];
            c = p;
        }
        k[c] = key;
        v[c] = val;
        return n;
    }

    private static int pop(float[] k, int[] v, int n) {
        n--;
        float key = k[n];
        int val = v[n];
        int c = 0;
        while (true) {
            int l = 2 * c + 1;
            if (l >= n) break;
            int r = l + 1;
            int m = r < n && (k[r] < k[l] || (k[r] == k[l] && v[r] < v[l])) ? r : l;
            if (key < k[m] || (key == k[m] && val < v[m])) break;
            k[c] = k[m];
            v[c] = v[m];
            c = m;
        }
        k[c] = key;
        v[c] = val;
        return n;
    }
}
