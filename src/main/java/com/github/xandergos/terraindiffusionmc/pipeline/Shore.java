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
 */
final class Shore {
    private Shore() {
    }

    /** Distance (m) reported where no sea is near. */
    static final float FAR = 3000f;
    /** Reach of the rays (pixels), and of the smoothing along the shore. */
    static final int RAY = 32, SMOOTH = 5;
    /** Share of the open sea's waves that reach a lagoon's shores. */
    private static final float LAGOON = 0.2f;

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
     * {distance to the sea (m; 0 at sea), exposure of the nearest shore} of an n x n window of ground (m), or null when
     * the window holds no sea or no land.
     *
     * @param lagoon 1 per pixel of lagoon water behind a barrier; may be null
     */
    static float[][] of(float[] z, int n, byte[] lagoon) {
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
        return new float[][]{dist, ex};
    }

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
