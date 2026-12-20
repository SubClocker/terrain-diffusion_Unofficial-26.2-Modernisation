package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.ArrayList;
import java.util.List;

/**
 * A reduced-complexity delta at the mouth of a large river, after pyDeltaRCM
 * (https://github.com/DeltaRCM/pyDeltaRCM, MIT License; Moodie et al. 2021, "pyDeltaRCM: a flexible
 * numerical delta model", JOSS; Liang et al. 2015, "A reduced-complexity model for river delta
 * formation", Earth Surface Dynamics). This is an independent, much smaller rewrite, not a port.
 *
 * <p>On a small grid laid along the river's bearing at its delta apex (cells a few hundred metres
 * across), water parcels walk from the inlet by weighted random steps that favour deeper cells and
 * the local flow direction (inertia), then sand parcels walk the same way, preferring the deepest
 * cells more strongly, depositing where the flow per depth is slow (mouth bars, levees) and scouring
 * where it is fast (channels). Over some tens of rounds the inlet's flow splits around its own bars
 * into distributaries. Wave exposure (open sea ahead) diffuses the bed along the shore each round,
 * which smooths a bird-foot delta into a lobate or cuspate one. A last round of water parcels gives
 * the flow between cells, from which the distributary channels are traced as polylines with their
 * share of the river's water.
 *
 * <p>Deterministic: the walks draw from a local generator seeded from the mouth's hash. The grid is
 * owned by the river's mouth (laid from its apex and bearing in the river's own frame), so every
 * chunk near it sees the same delta. About a few milliseconds per delta.
 */
public final class DeltaRCM {

    /** Ground height (m, relative to sea level) at a point of the river's frame (r, c in samples). */
    public interface Ground {
        float at(float r, float c);
    }

    /** A distributary channel: its course in the river's frame and its share of the water. */
    public static final class Channel {
        public final float[] r, c;
        public final float share;

        Channel(float[] r, float[] c, float share) {
            this.r = r;
            this.c = c;
            this.share = share;
        }
    }

    private static final int N = 40;                    // cells along the bearing
    private static final int M = 40;                    // cells across
    private static final int[] DU = {1, 1, 0, -1, -1, -1, 0, 1};
    private static final int[] DV = {0, 1, 1, 1, 0, -1, -1, -1};

    /** The last grown bed (depths), for inspection. */
    public static float[] debugH;

    private DeltaRCM() {}

    /**
     * Grows a delta and traces its distributaries.
     *
     * @param ar, ac   apex in the river's frame (samples)
     * @param br, bc   unit bearing of the river at the apex
     * @param lenS     length of the delta domain along the bearing (samples)
     * @param q        the river's discharge (m^3/s)
     * @param exposure wave exposure 0 (sheltered) to 1 (open ocean ahead)
     * @param seed     the mouth's hash
     */
    public static List<Channel> grow(float ar, float ac, float br, float bc, float lenS, float q, float exposure,
                                     long seed, Ground ground) {
        float dx = lenS / N;    // samples per cell
        float[] h = new float[N * M];       // flow depth, in channel depths
        boolean[] sea0 = new boolean[N * M];
        int v0 = M / 2;
        for (int u = 0; u < N; u++) {
            for (int v = 0; v < M; v++) {
                float g = ground.at(ar + (u * br - (v - v0) * bc) * dx, ac + (u * bc + (v - v0) * br) * dx);
                int i = u * M + v;
                if (g < 0f) {
                    h[i] = Math.min(3f, 0.3f - g / 4f);
                    sea0[i] = g < -1.5f;
                } else if (g < 4f) {
                    h[i] = 0.25f * (1f - g / 4f) + 0.03f;   // the plain: floodable, shallow
                }
            }
        }
        for (int u = 0; u < 3; u++) h[u * M + v0] = Math.max(h[u * M + v0], 1f);
        float[] fu = new float[N * M], fv = new float[N * M];
        for (int i = 0; i < N * M; i++) fu[i] = 1f;
        float[] cnt = new float[N * M];
        int[] stamp = new int[N * M];
        int[] path = new int[4 * N];
        long[] rng = {seed ^ 0x5DEECE66DL};
        int stampId = 0;
        int rounds = 28, np = 80, ns = 90;
        // more water erodes more: big rivers keep more, longer distributaries
        float ero = 0.04f * Math.min(1.6f, Math.max(0.7f, (float) Math.log10(Math.max(10f, q)) - 1.2f));
        for (int it = 0; it < rounds; it++) {
            java.util.Arrays.fill(cnt, 0f);
            float[] qu = new float[N * M], qv = new float[N * M];
            for (int p = 0; p < np; p++) {
                int len = walk(h, fu, fv, stamp, ++stampId, path, rng, 1f, v0);
                for (int k = 0; k < len; k++) {
                    int i = path[k];
                    cnt[i] += 1f;
                    if (k + 1 < len) {
                        qu[i] += path[k + 1] / M - i / M;
                        qv[i] += path[k + 1] % M - i % M;
                    }
                }
            }
            for (int i = 0; i < N * M; i++) {
                float l = (float) Math.hypot(qu[i], qv[i]);
                if (l > 0f) {
                    fu[i] = 0.5f * fu[i] + 0.5f * qu[i] / l;
                    fv[i] = 0.5f * fv[i] + 0.5f * qv[i] / l;
                    float fl = (float) Math.hypot(fu[i], fv[i]);
                    if (fl > 1e-4f) {
                        fu[i] /= fl;
                        fv[i] /= fl;
                    }
                }
            }
            // sand: deposits where the flow per depth is slow, scours where fast
            for (int p = 0; p < ns; p++) {
                int len = walk(h, fu, fv, stamp, ++stampId, path, rng, 2f, v0);
                float load = 1f;
                for (int k = 3; k < len && load > 0f; k++) {
                    int i = path[k];
                    float share = cnt[i] / np;
                    float vel = share / Math.max(0.05f, h[i]);
                    if (vel < 0.5f) {
                        float d = Math.min(load, 0.02f * (1f - vel / 0.5f));
                        h[i] = Math.max(0f, h[i] - d);
                        load -= d;
                    } else if (vel > 0.9f && h[i] < 1f) {
                        h[i] += ero * Math.min(1f, vel - 0.7f);
                    }
                }
            }
            // waves rework the shore: diffuse the bed along the coast
            if (exposure > 0.05f) {
                float kd = 0.15f * exposure;
                float[] nh = h.clone();
                for (int u = 1; u < N - 1; u++) {
                    for (int v = 1; v < M - 1; v++) {
                        int i = u * M + v;
                        if (!sea0[i] || cnt[i] > 0.3f * np) continue;
                        float a = h[i - 1] + h[i + 1];
                        nh[i] += kd * (0.5f * a - h[i]);
                    }
                }
                h = nh;
            }
        }
        // the flow between cells, from a last, larger round of water
        int nf = 300;
        float[] edge = new float[N * M * 8];
        java.util.Arrays.fill(cnt, 0f);
        for (int p = 0; p < nf; p++) {
            int len = walk(h, fu, fv, stamp, ++stampId, path, rng, 1f, v0);
            for (int k = 0; k < len; k++) {
                int i = path[k];
                cnt[i] += 1f;
                if (k + 1 < len) edge[i * 8 + dirOf(i, path[k + 1])] += 1f;
            }
        }
        debugH = h;
        List<Channel> out = new ArrayList<>();
        boolean[] seen = new boolean[N * M];
        trace(0 * M + v0, 1f, cnt, edge, nf, sea0, h, seen, ar, ac, br, bc, dx, v0, out, new ArrayList<>());
        return out;
    }

    private static int dirOf(int a, int b) {
        int du = b / M - a / M, dv = b % M - a % M;
        for (int d = 0; d < 8; d++) if (DU[d] == du && DV[d] == dv) return d;
        return 0;
    }

    /** One parcel's walk from the inlet; returns how many cells it visited (into {@code path}). */
    private static int walk(float[] h, float[] fu, float[] fv, int[] stamp, int id, int[] path, long[] rng, float theta,
                            int v0) {
        int i = v0, len = 0;
        float[] w = new float[8];
        while (len < path.length) {
            path[len++] = i;
            stamp[i] = id;
            int u = i / M, v = i % M;
            if (u >= N - 1 || v <= 0 || v >= M - 1) break;
            float sum = 0f;
            for (int d = 0; d < 8; d++) {
                if (u + DU[d] < 0) {
                    w[d] = 0f;
                    continue;
                }
                int j = (u + DU[d]) * M + v + DV[d];
                float hd = h[j];
                if (stamp[j] == id || hd <= 0.02f) {
                    w[d] = 0f;
                    continue;
                }
                float inv = (d & 1) == 1 ? 0.7071f : 1f;
                float dot = (fu[i] * DU[d] + fv[i] * DV[d]) * inv;
                float x = (float) (theta == 1f ? hd : hd * hd) * Math.max(0f, dot + 0.15f) * inv;
                w[d] = x;
                sum += x;
            }
            if (sum <= 0f) break;
            float t = next(rng) * sum;
            int pick = 7;
            for (int d = 0; d < 8; d++) {
                t -= w[d];
                if (t <= 0f) {
                    pick = d;
                    break;
                }
            }
            i = (u + DU[pick]) * M + v + DV[pick];
        }
        return len;
    }

    private static float next(long[] s) {
        long x = s[0] += 0x9E3779B97F4A7C15L;
        x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L;
        x = (x ^ (x >>> 27)) * 0x94D049BB133111EBL;
        x ^= x >>> 31;
        return (x >>> 40) / (float) (1L << 24);
    }

    /** Follows the flow from cell {@code i}, splitting where two directions each carry a good part. */
    private static void trace(int i, float share, float[] cnt, float[] edge, int nf, boolean[] sea0, float[] h,
                              boolean[] seen, float ar, float ac, float br, float bc, float dx, int v0, List<Channel> out,
                              List<Integer> cells) {
        List<Integer> course = new ArrayList<>(cells);
        while (true) {
            course.add(i);
            seen[i] = true;
            int u = i / M, v = i % M;
            boolean done = u >= N - 1 || v <= 0 || v >= M - 1;
            if (!done && sea0[i] && course.size() > 4) {
                // out past the bars and levees, in open water
                int bars = 0;
                for (int d = 0; d < 8; d++) if (h[(u + DU[d]) * M + v + DV[d]] < 0.3f) bars++;
                done = bars == 0;
            }
            if (done) break;
            float tot = 0f;
            for (int d = 0; d < 8; d++) tot += edge[i * 8 + d];
            if (tot <= 0f) break;
            int a = -1, b = -1;
            for (int d = 0; d < 8; d++) {
                float e = edge[i * 8 + d];
                if (a < 0 || e > edge[i * 8 + a]) {
                    b = a;
                    a = d;
                } else if (b < 0 || e > edge[i * 8 + b]) b = d;
            }
            float ea = edge[i * 8 + a] / tot, eb = b >= 0 ? edge[i * 8 + b] / tot : 0f;
            int ja = (u + DU[a]) * M + v + DV[a];
            int gap = b >= 0 ? (a - b + 8) % 8 : 0;
            boolean split = b >= 0 && eb >= 0.22f && cnt[i] / nf * eb >= 0.06f && out.size() < 5
                    && gap >= 2 && gap <= 6 && course.size() > 2;
            if (split) {
                int jb = (u + DU[b]) * M + v + DV[b];
                if (!seen[jb]) {
                    List<Integer> stem = new ArrayList<>(course.subList(Math.max(0, course.size() - 2), course.size()));
                    trace(jb, share * eb / (ea + eb), cnt, edge, nf, sea0, h, seen, ar, ac, br, bc, dx, v0, out, stem);
                    share *= ea / (ea + eb);
                }
            }
            if (seen[ja]) break;
            i = ja;
        }
        if (course.size() < 4 || share < 0.06f) return;
        // cell centres, smoothed twice (corner cutting) so no channel runs on the grid's axes
        int n = course.size();
        float[] pu = new float[n], pv = new float[n];
        for (int k = 0; k < n; k++) {
            pu[k] = course.get(k) / M;
            pv[k] = course.get(k) % M - v0;
        }
        for (int round = 0; round < 3; round++) {
            float[] su = pu.clone(), sv = pv.clone();
            for (int k = 1; k < n - 1; k++) {
                su[k] = 0.25f * pu[k - 1] + 0.5f * pu[k] + 0.25f * pu[k + 1];
                sv[k] = 0.25f * pv[k - 1] + 0.5f * pv[k] + 0.25f * pv[k + 1];
            }
            pu = su;
            pv = sv;
        }
        float[] r = new float[n], c = new float[n];
        for (int k = 0; k < n; k++) {
            r[k] = ar + (pu[k] * br - pv[k] * bc) * dx;
            c[k] = ac + (pu[k] * bc + pv[k] * br) * dx;
        }
        out.add(new Channel(r, c, share));
    }
}
