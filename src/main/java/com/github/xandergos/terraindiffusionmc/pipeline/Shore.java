package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * Where the shore is and how hard the waves break on it, per 30 m pixel, for the coastal biomes: beaches, dunes, salt
 * marsh, mangroves, spray-swept scrub ({@link BiomeClassifier}).
 *
 * <p><b>Exposure</b> E (0..1) is the one {@link CoastStep} builds its beaches from, with a longer reach: from every sea
 * pixel on the shore, rays in 16 directions run up to {@link #RAY} pixels (960 m) over open water, weighted by the same
 * wave climate ({@link CoastStep#WIND_V1}); a ray that meets land carries only the short waves of its fetch. The values are
 * smoothed along the shore and every land pixel takes those of its nearest shore pixel. Shores of lagoons behind barrier
 * islands ({@link BarrierIslands}) get little.
 *
 * <p><b>Widths</b> follow {@link CoastStep}'s profile: breakers {@code Hb = 0.3 + 2.2 E} m, a beach of
 * {@code 40 + 90 E} m (narrower in pockets), then a foredune belt of {@code 40 + 8 Hd} m whose height Hd grows with the
 * exposure. Nothing here changes the terrain.
 *
 * <p><b>Tides</b>: the spring high water stands {@link #SPRING} times the amplitude of the mean tide above the sea
 * ({@link BarrierIslands#tideAmplitude}, 0.2-1.4 m). It comes ashore where the waves are small (E under
 * {@link #SHELTERED}); elsewhere they pile the beach up to a berm that keeps it out. From there it floods the land pixel
 * by pixel over ground lower than itself and loses {@link #LOSS} on its way to the friction of the marsh, so low ground
 * behind a higher rim, or too far inland, stays out of its reach, while the lagoon side of a spit has its marsh.
 *
 * <p><b>River mouths</b>: large rivers bring mud faster than waves carry it off, and its banks damp the waves themselves
 * (the Guianas, the Mississippi: Wright and Coleman 1973; Anthony et al. 2010; the river and wave ends of Galloway's
 * deltas), so {@link Mouth}s lower the exposure of the shores around them.
 */
final class Shore {
    private Shore() {
    }

    /**
     * A river's mouth at row {@code i} and column {@code j} of a window (pixels) and the share of the waves its mud takes
     * away there (0..1).
     */
    record Mouth(float i, float j, float mud) {
        /** Discharge (m3/s) from which a river's mud is felt, and at which it takes most of the waves. */
        private static final double Q0 = Math.log(200), Q1 = Math.log(3000);
        /** Distance (m) from the mouth to which that holds in full, and where it ends (the mouth is known to half a cell). */
        static final float FULL = 5000f, END = 11_500f;

        static Mouth of(float i, float j, float discharge) {
            float m = 0.85f * CoastStep.smoothstep(0f, 1f, (float) ((Math.log(Math.max(1f, discharge)) - Q0) / (Q1 - Q0)));
            return m <= 0f ? null : new Mouth(i, j, m);
        }

        /** Share of the waves left at a pixel. */
        float left(int pi, int pj) {
            float d = 30f * (float) Math.hypot(pi - i, pj - j);
            return d >= END ? 1f : 1f - mud * (1f - CoastStep.smoothstep(FULL, END, d));
        }
    }

    /** Distance (m) reported where no sea is near. */
    static final float FAR = 3000f;
    /** Reach of the rays (pixels), and of the smoothing along the shore. */
    static final int RAY = 32, SMOOTH = 5;
    /** Share of the open sea's waves that reach a lagoon's shores. */
    private static final float LAGOON = 0.2f;

    /** Height of the spring high water over the mean sea, in amplitudes of the mean (M2) tide: the solar tide adds some 40 %. */
    static final float SPRING = 1.4f;
    /** Fall (m) of the high water per metre of its way over marsh and mud (0.05-0.4 m per km, Leonardi et al. 2018). */
    private static final float LOSS = 0.25f / 1000f;
    /** Farthest way (m) followed; the windows' margins hold it, so neighbouring windows agree. */
    private static final float REACH = 2500f;
    /** {@link #highWater} where the tide never comes. */
    static final float DRY = -1f;

    /** Exposure under which waves no longer keep a beach of sand and mud can settle. */
    static final float SHELTERED = 0.22f;

    /** Beach width (m), from the water to the toe of the dunes. */
    static float beachWidth(float e) {
        return Math.max(18f, (40f + 90f * e) * (0.3f + 0.7f * Math.min(1f, 1.6f * e)));
    }

    /** Width (m) of the dune belt behind the beach; 0 on shores too quiet to build one. */
    static float duneWidth(float e) {
        float f = CoastStep.smoothstep(0.2f, 0.5f, e);
        return f <= 0f ? 0f : (40f + 8f * 10f * e) * f;
    }

    /**
     * {distance to the sea (m; 0 at sea), exposure of the nearest shore, level (m) of the spring high water at the place
     * ({@link #DRY} where it never comes)} of an n x n window of ground (m), or null when the window holds no sea or no
     * land.
     *
     * @param lagoon 1 per pixel of lagoon water behind a barrier; may be null
     * @param tide   amplitude (m) of the mean tide
     * @param mouths of large rivers near by
     */
    static float[][] of(float[] z, int n, byte[] lagoon, float tide, java.util.List<Mouth> mouths) {
        int nn = n * n;
        boolean[] sea = new boolean[nn];
        int ns = 0;
        for (int p = 0; p < nn; p++) {
            sea[p] = z[p] < 0f;
            if (sea[p]) ns++;
        }
        if (ns == 0 || ns == nn) return null;
        // the shore: sea pixels with land beside them, with the exposure of each
        boolean[] shore = new boolean[nn];
        double[] se = new double[(n + 1) * (n + 1)], sc = new double[(n + 1) * (n + 1)];
        float[] e = new float[nn];
        int cnt = 0;
        for (int i = 1; i < n - 1; i++) {
            for (int j = 1; j < n - 1; j++) {
                int p = i * n + j;
                if (!sea[p] || sea[p - 1] && sea[p + 1] && sea[p - n] && sea[p + n]) continue;
                shore[p] = true;
                e[p] = exposure(sea, n, i, j) * (lagoon != null && lagoon[p] != 0 ? LAGOON : 1f);
                for (Mouth m : mouths) e[p] *= m.left(i, j);
                cnt++;
            }
        }
        if (cnt == 0) return null;
        for (int i = 0; i < n; i++) {
            double re = 0, rc = 0;
            for (int j = 0; j < n; j++) {
                int p = i * n + j;
                if (shore[p]) {
                    re += e[p];
                    rc++;
                }
                se[(i + 1) * (n + 1) + j + 1] = se[i * (n + 1) + j + 1] + re;
                sc[(i + 1) * (n + 1) + j + 1] = sc[i * (n + 1) + j + 1] + rc;
            }
        }
        float[] d2 = new float[nn], q2 = new float[nn];
        int[] near = new int[nn];
        CoastStep.edtIdx(sea, n, n, d2, null);
        CoastStep.edtIdx(shore, n, n, q2, near);
        float[] dist = new float[nn], ex = new float[nn];
        for (int p = 0; p < nn; p++) {
            dist[p] = sea[p] ? 0f : Math.min(FAR, 30f * (float) Math.sqrt(d2[p]) - 15f);
            int q = near[p], qi = q / n, qj = q % n;
            int i0 = Math.max(0, qi - SMOOTH), i1 = Math.min(n, qi + SMOOTH + 1);
            int j0 = Math.max(0, qj - SMOOTH), j1 = Math.min(n, qj + SMOOTH + 1);
            double c = box(sc, n, i0, j0, i1, j1);
            ex[p] = c > 0 ? (float) (box(se, n, i0, j0, i1, j1) / c) : e[q];
        }
        return new float[][]{dist, ex, highWater(z, sea, ex, n, SPRING * tide)};
    }

    /**
     * Level (m) of a high water of {@code hw} m at each pixel it comes to: from the sea over the shores without a berm (by
     * their exposure {@code ex}) and every pixel lower than what is left of it (shortest way, 5-7 chamfer distances in
     * buckets). The dry pixels along its edge get its level too, so the ground's finer detail decides there.
     */
    private static float[] highWater(float[] z, boolean[] sea, float[] ex, int n, float hw) {
        int nn = n * n, last = (int) (REACH / 6f);   // a bucket per fifth of a pixel (6 m)
        float[] level = new float[nn];
        java.util.Arrays.fill(level, DRY);
        int[] way = new int[nn], next = new int[nn], head = new int[last + 8];
        java.util.Arrays.fill(way, Integer.MAX_VALUE);
        java.util.Arrays.fill(head, -1);
        boolean[] tidal = tidal(sea, n);
        for (int p = 0; p < nn; p++) {
            if (!sea[p]) continue;
            level[p] = hw;
            if (!tidal[p]) continue;
            way[p] = 0;
            next[p] = head[0];
            head[0] = p;
        }
        int[] prev = new int[nn];
        java.util.Arrays.fill(prev, -1);
        for (int p = 0; p < nn; p++) if (tidal[p] && next[p] >= 0) prev[next[p]] = p;
        for (int w = 0; w <= last; w++) {
            for (int p = head[w]; p >= 0; p = head[w]) {
                head[w] = next[p];
                if (next[p] >= 0) prev[next[p]] = -1;
                if (!sea[p]) {
                    level[p] = hw - w * 6f * LOSS;
                    if (z[p] >= level[p]) continue;   // the water stops at its foot
                }
                int i = p / n, j = p % n;
                for (int k = 0; k < 8; k++) {
                    int ii = i + DI[k], jj = j + DJ[k];
                    if (ii < 0 || jj < 0 || ii >= n || jj >= n) continue;
                    int q = ii * n + jj, v = w + (k < 4 ? 5 : 7);
                    if (v > last || v >= way[q] || sea[p] && ex[q] >= SHELTERED) continue;
                    if (way[q] != Integer.MAX_VALUE) {   // out of its old bucket
                        if (prev[q] >= 0) next[prev[q]] = next[q];
                        else head[way[q]] = next[q];
                        if (next[q] >= 0) prev[next[q]] = prev[q];
                    }
                    way[q] = v;
                    prev[q] = -1;
                    next[q] = head[v];
                    if (head[v] >= 0) prev[head[v]] = q;
                    head[v] = q;
                }
            }
        }
        return level;
    }

    /** Fewest pixels (0.06 km2) of water inside a window that count as an arm of the sea; smaller ones are ponds. */
    private static final int POND = 64;

    /** The sea without the ponds: patches of ground below 0 m that lie wholly inside the window and are small. */
    private static boolean[] tidal(boolean[] sea, int n) {
        int nn = n * n;
        boolean[] out = sea.clone(), seen = new boolean[nn];
        int[] queue = new int[nn];
        for (int s = 0; s < nn; s++) {
            if (!sea[s] || seen[s]) continue;
            int a = 0, b = 0;
            boolean edge = false;
            queue[b++] = s;
            seen[s] = true;
            while (a < b) {
                int p = queue[a++], i = p / n, j = p % n;
                edge |= i == 0 || j == 0 || i == n - 1 || j == n - 1;
                for (int k = 0; k < 8; k++) {
                    int ii = i + DI[k], jj = j + DJ[k];
                    if (ii < 0 || jj < 0 || ii >= n || jj >= n) continue;
                    int q = ii * n + jj;
                    if (!sea[q] || seen[q]) continue;
                    seen[q] = true;
                    queue[b++] = q;
                }
            }
            if (!edge && b < POND) for (int k = 0; k < b; k++) out[queue[k]] = false;
        }
        return out;
    }

    private static final int[] DI = {0, 0, 1, -1, 1, 1, -1, -1}, DJ = {1, -1, 0, 0, 1, -1, 1, -1};

    private static double box(double[] s, int n, int i0, int j0, int i1, int j1) {
        int w = n + 1;
        return s[i1 * w + j1] - s[i0 * w + j1] - s[i1 * w + j0] + s[i0 * w + j0];
    }

    /** Wave exposure of the shore's sea pixel (i, j): {@link CoastStep}'s, over rays of {@link #RAY} pixels. */
    private static float exposure(boolean[] sea, int n, int i, int j) {
        // seaward normal: towards the sea pixels around
        float nx = 0f, nz = 0f;
        for (int di = -4; di <= 4; di++) {
            int ii = i + di;
            if (ii < 0 || ii >= n) continue;
            for (int dj = -4; dj <= 4; dj++) {
                int jj = j + dj;
                if (jj < 0 || jj >= n || !sea[ii * n + jj]) continue;
                float w = (float) Math.exp(-(di * di + dj * dj) / 8f);
                nx += w * dj;
                nz += w * di;
            }
        }
        float l = (float) Math.sqrt(nx * nx + nz * nz);
        if (l < 1e-6f) return 0f;
        nx /= l;
        nz /= l;
        float num = 0f, den = 0f;
        for (int k = 0; k < 16; k++) {
            double a = k * Math.PI / 8;
            float cx = (float) Math.cos(a), cz = (float) Math.sin(a), c = cx * nx + cz * nz;
            if (c <= 0f) continue;
            int len = RAY;
            for (int s = 1; s <= RAY; s++) {
                int ii = Math.round(i + cz * s), jj = Math.round(j + cx * s);
                if (ii < 0 || jj < 0 || ii >= n || jj >= n) break;   // past the window: as open as it was
                if (!sea[ii * n + jj]) {
                    len = s;
                    break;
                }
            }
            float f = len >= RAY ? 1f : 0.35f * len / RAY;
            num += (0.55f * CoastStep.WIND_V1[k] + 0.45f / 16f) * c * f;
            den += c / 16f;
        }
        return den > 0f ? Math.max(0f, Math.min(1f, num / den / 1.66f)) : 0f;
    }
}
