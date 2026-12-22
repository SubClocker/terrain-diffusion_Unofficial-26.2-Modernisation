package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.LoggerFactory;

/**
 * Where a settlement that lives from the sea can land its boats. {@link SettlementIndex} asks in two steps, each of
 * which reads what the terrain of the area is made from anyway:
 *
 * <ol>
 *   <li>{@link #coast}: does the coast of the coarse elevation (one value per 7.68 km) pass through a candidate cell?
 *   That coast lies within one candidate cell (3.84 km) of the real one.</li>
 *   <li>{@link #landings}: the best landing places near the cell in the elevation the finished ground is a refinement of
 *   (one value per 240 m): gently rising land behind a sheltered shore, or none.</li>
 * </ol>
 *
 * <p>No glacier needs to be looked for: people fish only where the warmest month is at least 3 degC at the shore
 * ({@link SiteClimate#fishingDensity}), and the mod's ice lies where it is below -0.5 degC, at least 540 m higher.
 */
public final class HarbourSites {
    /** The elevation (m) the two steps read, replaceable for tools. */
    public interface Ground {
        /** Mean elevation of the {@code n x n} coarse cells from row {@code ci0} and column {@code cj0}, or null. */
        float[] coarse(int ci0, int cj0, int n) throws Exception;

        /** Elevation of the {@code n x n} points (8 x scale blocks apart) from row {@code li0} and column {@code lj0}, or null. */
        float[] fine(int li0, int lj0, int n) throws Exception;
    }

    /** The world being played. Waits for the terrain models where the area has not been worked on yet. */
    public static final Ground WORLD = new Ground() {
        @Override
        public float[] coarse(int ci0, int cj0, int n) throws Exception {
            FloatTensor t = LocalTerrainProvider.getPipelineCoarse(ci0, cj0, ci0 + n, cj0 + n);
            float[] out = new float[n * n];
            for (int i = 0; i < out.length; i++) {
                float w = t.data[6 * n * n + i], v = w > 1e-6f ? t.data[i] / w : 0f;
                out[i] = Math.signum(v) * v * v;
            }
            return out;
        }

        @Override
        public float[] fine(int li0, int lj0, int n) throws Exception {
            return LocalTerrainProvider.getLowfreq(li0, lj0, li0 + n, lj0 + n);
        }
    };

    /** A landing place: the middle of the settlement (blocks), how good it is (0..1) and how sheltered its water. */
    record Landing(int x, int z, float score, float shelter) {
    }

    private static final int BLOCK = 16;
    private static volatile Ground ground = WORLD;
    private static final ConcurrentHashMap<Long, float[]> COARSE = new ConcurrentHashMap<>();
    private static volatile boolean warned;

    private HarbourSites() {
    }

    public static void setGround(Ground g) {
        ground = g;
        COARSE.clear();
    }

    static void clear() {
        COARSE.clear();
    }

    private static float[] failed(Exception e) {
        if (!warned) LoggerFactory.getLogger(HarbourSites.class).warn("No elevation for the harbours of cold coasts", e);
        warned = true;
        return null;
    }

    // ------------------------------------------------------------------ the coarse coast

    private static float coarseCell(int ci, int cj) {
        int bi = Math.floorDiv(ci, BLOCK), bj = Math.floorDiv(cj, BLOCK);
        long k = ((long) bi << 32) ^ (bj & 0xffffffffL);
        float[] b = COARSE.get(k);
        if (b == null) {
            try {
                b = ground.coarse(bi * BLOCK, bj * BLOCK, BLOCK);
            } catch (Exception e) {
                b = failed(e);
            }
            if (b == null) return Float.NaN;
            if (COARSE.size() > 1024) COARSE.clear();
            COARSE.put(k, b);
        }
        return b[Math.floorMod(ci, BLOCK) * BLOCK + Math.floorMod(cj, BLOCK)];
    }

    /**
     * The point of candidate cell (cx, cz) nearest sea level on the land side of the coarse coast, as
     * {@code {x, z}} in blocks, or null when the cell is all land or all sea.
     */
    static int[] coast(int cx, int cz) {
        int C = SettlementIndex.cellBlocks(), cb = SettlementIndex.coarseBlocks();
        final int N = 5;
        float low = Float.MAX_VALUE, best = Float.MAX_VALUE;
        int[] at = null;
        for (int j = 0; j < N; j++)
            for (int i = 0; i < N; i++) {
                double x = (cx + (i + 0.5) / N) * C, z = (cz + (j + 0.5) / N) * C;
                double fx = x / cb - 0.5, fz = z / cb - 0.5;
                int cj = (int) Math.floor(fx), ci = (int) Math.floor(fz);
                float tx = (float) (fx - cj), tz = (float) (fz - ci);
                float e = (coarseCell(ci, cj) * (1 - tx) + coarseCell(ci, cj + 1) * tx) * (1 - tz)
                        + (coarseCell(ci + 1, cj) * (1 - tx) + coarseCell(ci + 1, cj + 1) * tx) * tz;
                low = Math.min(low, e);
                if (e > 0f && e < best) {
                    best = e;
                    at = new int[]{(int) x, (int) z};
                }
            }
        return at == null || !(low < 0f) ? null : at;
    }

    // ------------------------------------------------------------------ the landing place

    /** Points of the fine field across a candidate cell, and read beyond it on every side. */
    private static final int CELL = 16, MARGIN = 12;
    /** How far beyond its candidate cell a landing place may lie, in points: a quarter of a cell. */
    static final int REACH = CELL / 4;
    /** The field is read between its points: this many samples a point. */
    private static final int SUB = 4;
    /** How far a boat looks for shelter, in points (1.9 km): waves need a longer way over the water to grow. */
    private static final int FETCH = 8;
    /** Water smaller than this many points (3.7 km2, a quarter where it leaves the window) is no sea. */
    private static final int LAGOON = 64;

    /**
     * The best places, at most three, for a settlement of the given built-up radius (blocks) near candidate cell
     * (cx, cz), the best first and each a cell's half away from the others.
     */
    static List<Landing> landings(int cx, int cz, int core, long seed, SiteSearch.Area area) {
        final int n = CELL + 2 * MARGIN;
        float[] e;
        try {
            e = ground.fine(cz * CELL - MARGIN, cx * CELL - MARGIN, n);
        } catch (Exception ex) {
            e = failed(ex);
        }
        if (e == null) return List.of();
        boolean[] sea = sea(e, n);
        final int m = (n - 1) * SUB + 1;                      // samples from the first point to the last
        final double step = 8.0 * SettlementIndex.scale() / SUB;   // blocks between samples
        float[] z = new float[m * m];
        boolean[] wet = new boolean[m * m];
        for (int i = 0; i < m; i++)
            for (int j = 0; j < m; j++) {
                int a = Math.min(n - 2, i / SUB), b = Math.min(n - 2, j / SUB);
                float u = (i - a * SUB) / (float) SUB, v = (j - b * SUB) / (float) SUB;
                int k = a * n + b;
                float h = (e[k] * (1 - v) + e[k + 1] * v) * (1 - u) + (e[k + n] * (1 - v) + e[k + n + 1] * v) * u;
                z[i * m + j] = h;
                wet[i * m + j] = h < 0f && (sea[k] || sea[k + 1] || sea[k + n] || sea[k + n + 1]);
            }
        int[] shore = new int[m * m];
        float[] dist = distance(wet, m, shore);
        double want = Math.min(50, 15 + 0.6 * core);         // the square a short way behind the quay
        int r = Math.max(1, (int) Math.round(core / step));
        int lo = (MARGIN - REACH) * SUB, hi = (MARGIN + CELL + REACH) * SUB;
        List<Landing> all = new ArrayList<>();
        for (int i = lo; i < hi; i++)
            for (int j = lo; j < hi; j++) {
                int k = i * m + j;
                if (z[k] <= 0f || shore[k] < 0) continue;
                double d = dist[k] * step;
                float near = 1f - SiteClimate.smooth((float) Math.abs(d - want), (float) (0.2 * want), (float) (0.9 * want + step));
                if (near <= 0f) continue;
                float level = level(z, wet, m, i, j, r);
                if (near * level < 0.12f) continue;
                float shelter = shelter(wet, m, shore[k]);
                float score = near * level * (0.35f + 0.65f * SiteClimate.smooth(shelter, 0.45f, 0.85f))
                        * (0.95f + 0.05f * (float) SettlementIndex.unit(SettlementIndex.mix(seed, i, j)));
                if (score < 0.12f) continue;
                // (sample 0 is the middle of the first point)
                double px = (cx * CELL - MARGIN + 0.5) * SUB * step + j * step, pz = (cz * CELL - MARGIN + 0.5) * SUB * step + i * step;
                if (area.has(px, pz)) all.add(new Landing((int) Math.round(px), (int) Math.round(pz), score, shelter));
            }
        all.sort((a, b) -> Float.compare(b.score, a.score));
        List<Landing> out = new ArrayList<>(3);
        double apart = CELL / 2.0 * SUB * step;
        for (Landing l : all) {
            if (out.size() == 3) break;
            boolean near = false;
            for (Landing o : out) near |= Math.hypot(l.x - o.x, l.z - o.z) < apart;
            if (!near) out.add(l);
        }
        return out;
    }

    /** Which points lie in the sea: below zero, in a large enough piece of water. */
    private static boolean[] sea(float[] e, int n) {
        boolean[] out = new boolean[n * n], seen = new boolean[n * n];
        int[] stack = new int[n * n];
        for (int s = 0; s < n * n; s++) {
            if (seen[s] || !(e[s] < 0f)) continue;
            int top = 0, size = 0;
            boolean open = false;
            stack[top++] = s;
            seen[s] = true;
            // (the stack doubles as the list of the water's points: popped ones are kept by moving a read mark)
            for (int q = 0; q < top; q++) {
                int k = stack[q], i = k / n, j = k % n;
                size++;
                open |= i == 0 || j == 0 || i == n - 1 || j == n - 1;
                if (i > 0 && !seen[k - n] && e[k - n] < 0f) { seen[k - n] = true; stack[top++] = k - n; }
                if (i < n - 1 && !seen[k + n] && e[k + n] < 0f) { seen[k + n] = true; stack[top++] = k + n; }
                if (j > 0 && !seen[k - 1] && e[k - 1] < 0f) { seen[k - 1] = true; stack[top++] = k - 1; }
                if (j < n - 1 && !seen[k + 1] && e[k + 1] < 0f) { seen[k + 1] = true; stack[top++] = k + 1; }
            }
            if (size >= (open ? LAGOON / 4 : LAGOON)) for (int q = 0; q < top; q++) out[stack[q]] = true;
        }
        return out;
    }

    /** Distance (samples) of every sample to the nearest wet one, whose index goes into {@code from} (-1: none). */
    private static float[] distance(boolean[] wet, int m, int[] from) {
        float[] d = new float[m * m];
        for (int k = 0; k < d.length; k++) {
            d[k] = wet[k] ? 0f : 1e9f;
            from[k] = wet[k] ? k : -1;
        }
        // two sweeps that hand on the nearest wet sample itself, so the distance is a true one
        int[] di = {-1, -1, -1, 0, 0, 1, 1, 1}, dj = {-1, 0, 1, -1, 1, -1, 0, 1};
        for (int pass = 0; pass < 2; pass++)
            for (int q = 0; q < d.length; q++) {
                int k = pass == 0 ? q : d.length - 1 - q, i = k / m, j = k % m;
                for (int a = 0; a < 8; a++) {
                    int y = i + di[a], x = j + dj[a];
                    if (y < 0 || x < 0 || y >= m || x >= m) continue;
                    int f = from[y * m + x];
                    if (f < 0) continue;
                    float c = (float) Math.hypot(i - f / m, j - f % m);
                    if (c < d[k]) {
                        d[k] = c;
                        from[k] = f;
                    }
                }
            }
        return d;
    }

    /** 1 on level ground, 0 at a mean slope of 0.3, over the land within r samples; 0 where most of that is water (islets, spits). */
    private static float level(float[] z, boolean[] wet, int m, int i, int j, int r) {
        double sum = 0;
        int c = 0, of = 0, dry = 0;
        for (int a = -r; a <= r; a++)
            for (int b = -r; b <= r; b++) {
                if (a * a + b * b > r * r || i + a < 0 || j + b < 0 || i + a >= m || j + b >= m) continue;
                of++;
                if (!wet[(i + a) * m + j + b]) dry++;
            }
        float room = SiteClimate.smooth((float) dry / of, 0.5f, 0.8f);
        if (room <= 0f) return 0f;
        double run = 2.0 * 240.0 / SUB;   // metres between the two samples of a central difference
        for (int a = -2; a <= 2; a++)
            for (int b = -2; b <= 2; b++) {
                int y = i + a * r / 2, x = j + b * r / 2;
                if (a * a + b * b > 5 || y < 1 || x < 1 || y > m - 2 || x > m - 2) continue;
                int k = y * m + x;
                if (z[k] <= 0f) continue;
                sum += Math.hypot(z[k + 1] - z[k - 1], z[k + m] - z[k - m]) / run;
                c++;
            }
        return c == 0 ? 0f : room * (1f - SiteClimate.smooth((float) (sum / c), 0.04f, 0.3f));
    }

    /** Share of the directions from the water at the landing in which land lies within {@link #FETCH} points. */
    private static float shelter(boolean[] wet, int m, int shore) {
        int hit = 0;
        for (int a = 0; a < 16; a++) {
            double ui = Math.sin(a * Math.PI / 8), uj = Math.cos(a * Math.PI / 8);
            for (int s = 1; s <= FETCH * SUB; s++) {
                int y = (int) Math.round(shore / m + ui * s), x = (int) Math.round(shore % m + uj * s);
                if (y < 0 || x < 0 || y >= m || x >= m) break;
                if (!wet[y * m + x]) {
                    hit++;
                    break;
                }
            }
        }
        return hit / 16f;
    }
}
