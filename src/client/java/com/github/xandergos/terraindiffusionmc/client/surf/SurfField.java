package com.github.xandergos.terraindiffusionmc.client.surf;

import java.util.ArrayList;
import java.util.List;

/**
 * How the waves come in over the sea floor around the player: their travel time from the open sea, the paths they take
 * ({@link Ray}), and how high they stand and where they break along each. Pure Java, made off the render thread.
 *
 * <ul>
 *   <li><b>Depth.</b> The ground under the sea in blocks (one sample per block), and the distance to the shore line (an
 *       exact Euclidean distance transform of the water's outline, smoothed over two blocks so that the outline's right
 *       angles do not show). Block heights are too coarse for a surf zone: at scale 8 a block of depth stands for 0 to
 *       3.75 m, and the first is met tens of blocks out. The depth the waves feel is the real one (blocks times metres
 *       per block, smoothed), but no more than the equilibrium profile of a sandy shore, {@code h = A d^(2/3)} (Bruun
 *       1954; Dean 1977) at the distance d from the shore line. Where the ground really falls off steeply (rocks, a
 *       cliff's foot) that cap lifts. On a shore flatter than about 1 in 40 the waves feel the depth the blocks have to the
 *       player: they break a hundred blocks out and roll in as white bores, several at once. A varies along the shore by a third (bars and rips), which is what makes a
 *       wave break here before it breaks beside.</li>
 *   <li><b>Refraction.</b> The travel time T of the crests solves the eikonal equation {@code |grad T| = 1 / c(h)}, c from
 *       linear dispersion at the swell's period, by the fast sweeping method (Zhao 2005) on two-block cells, from a plane
 *       wave at the window's seaward edges. Crests are the lines of equal T: they slow over shoals, turn towards the
 *       shore and bend round headlands and islands.</li>
 *   <li><b>Paths.</b> From points evenly spaced along the shore line, back out along -grad T. The spacing of
 *       neighbouring paths gives the refraction coefficient {@code Kr = (b0 / b)^(1/2)}: energy gathers on headlands and
 *       spreads in bays.</li>
 *   <li><b>Shelter.</b> The part of the sea's directional spectrum that reaches a place past land in its way
 *       ({@code cos^(2s)}, s = 15 for swell, 4 for wind sea; Goda 1985's diffraction by directional spreading).</li>
 *   <li><b>Shoaling and breaking.</b> {@code H = H0 Ks Kr}, Ks from the linear group speed, until H exceeds
 *       {@code 0.82 h} (between McCowan's 0.78 and the higher values of steeper shores); the Iribarren number
 *       {@code xi = tan(beta) / (H / L0)^(1/2)} at the breaking point tells spilling (under 0.4), plunging (to 2) and surging
 *       waves. Inside, the bore decays to {@code 0.4 h} (Dally, Dean and Dalrymple 1985).</li>
 * </ul>
 * Lengths are blocks, times seconds; {@code g} is 9.81 m/s2 over the metres a block has for the waves (1 when waves are
 * sized to the player).
 */
public final class SurfField {
    /** Blocks a side of the window; cell of the travel-time grid (blocks). */
    public static final int N = 256, CELL = 2, M = N / CELL;
    /** Ground heights: unknown (chunk not loaded). */
    public static final float UNKNOWN = Float.NaN;
    /** Seaward and landward length of a path (blocks) and its step. */
    public static final int SEAWARD = 150, LAND = 26;
    private static final float DEAN_A = 0.26f;
    /** On a shore whose blocks lie on a profile of twice this A or less the waves feel its own depth more and more, from this on wholly. */
    private static final double FLAT = 0.065;

    /** The sea a window's waves come from. */
    public record Sea(double hs, double tp, double dir, double spread, double g, double depthScale) {
    }

    /** Shelter of a place from waves of direction {@code dir} by land outside the window (0..1), from coarser data. */
    public interface FarLand {
        /** Whether the block (x, z) outside the window is land. */
        boolean land(double x, double z);
    }

    /** One path from the open sea (index 0) to the shore line ({@link #shore}) and up the beach. */
    public static final class Ray {
        /** World position (blocks), distance to the next sample is 1. */
        public final double[] x, z;
        /** Travel time of the crests (s), still-water depth the waves feel (blocks), actual ground over the water's surface (blocks, negative under it). */
        public final float[] time, depth, ground;
        /** Unit direction of travel. */
        public final float[] dx, dz;
        /** Height over the offshore height before breaking; the largest H0-free breaking load up to here ({@code gain / (gamma h)}). */
        public final float[] gain, load;
        /** Samples: all, and up to the shore line. */
        public final int n, shore;
        /** Chain (a stretch of shore) and the place in it; the shore line's distance along the chain (blocks). */
        public int chain, index;
        public double along;
        /** Beach slope for the run-up (rise per block, over the ground above the water), whether rock rises from the water. */
        public float beach;
        public boolean cliff;
        /** Where its wall stands (samples from the start) and how high it is, worked out when first needed. */
        float wall = -1, wallTop;
        /** How much of the front's speed squared each block past the shore line takes beyond what sand does (a share, 1 / block); null: nothing grows there. */
        private float[] slows;
        private volatile boolean told;
        /** 0 at the ends of a chain, 1 away from them: waves fade to nothing there. */
        public float edge = 1f;
        /** 0 where the drawn surf ends (its seaward border, chunks not loaded), 1 {@link #BLEND} blocks from there. */
        public final float[] fade;
        /** The water's depth to the ground (blocks), without its steps, 0 at the shore line of a beach. */
        public final float[] deep;
        /** Whose way each sample is on: this path's index, or that of the one it has joined. */
        public final int[] way;
        /** The low sand round the path that stands out of the still water before the smooth shore line (blocks, 0 none). */
        public final float[] bare;
        /** How far the land goes on past the shore line before there is water again (blocks). */
        public float land;
        /** How far the paths run beside each other on land (blocks): not past the middle of a spit, nor where they cross. */
        float beside = LAND;
        /** Offset of the travel time that keeps the crests in place when the window is made anew; decays (s). */
        public float timeShift;

        Ray(int n, int shore) {
            this.n = n;
            this.shore = shore;
            x = new double[n];
            z = new double[n];
            time = new float[n];
            depth = new float[n];
            ground = new float[n];
            dx = new float[n];
            dz = new float[n];
            gain = new float[n];
            load = new float[n];
            fade = new float[n];
            deep = new float[n];
            bare = new float[n];
            way = new int[n];
        }

        /** This path without its first samples. */
        Ray from(int cut) {
            if (cut <= 0) return this;
            Ray r = new Ray(n - cut, shore - cut);
            System.arraycopy(x, cut, r.x, 0, r.n);
            System.arraycopy(z, cut, r.z, 0, r.n);
            System.arraycopy(way, cut, r.way, 0, r.n);
            float[][] a = {time, depth, ground, dx, dz, fade}, b = {r.time, r.depth, r.ground, r.dx, r.dz, r.fade};
            for (int i = 0; i < a.length; i++) System.arraycopy(a[i], cut, b[i], 0, r.n);
            for (int k = 0; k < r.n; k++) r.fade[k] = Math.min(r.fade[k], (float) SurfMesh.smooth01(k / BLEND));
            r.along = along;
            r.beside = beside;
            return r;
        }
    }

    /** How far out from the nearest shore the waves are followed (blocks). */
    static final double OUT = 84;
    /** Blocks over which the drawn surf runs out into the still water. */
    static final double BLEND = 16;

    public final int ox, oz;
    /** The middle of the field (x, z) and the place {@link #along} the crests there. */
    private final double midX, midZ;
    private double crest;
    /** The ground's colour under each block of the window ({@link SurfMesh#bed}); null: not told. */
    public byte[] bed;
    /**
     * What the water that runs up the shore has to get through on each block of the window, thousandths of Manning's roughness; 0 bare
     * ground, null: not told. Grass as measured over a grassy knoll (Bretschneider 1980: 0.046, from wind profiles); plants that stand on the
     * ground are rougher, by how much is our own choice.
     */
    public byte[] rough;
    static final byte GRASS = 46, PLANTS = 100;
    /** Manning's roughness of the sand, which the run-up measured on beaches has in it already. */
    private static final double SAND = 0.020;
    public final Sea sea;
    public final List<List<Ray>> chains = new ArrayList<>();
    /** Ground over the water's surface (blocks), distance to the shore (blocks, positive in the water), depth felt. */
    final float[] ground, dist, depth;
    /** Land of fewer blocks than this is a rock in the waves' way: they run past it, and it has no surf of its own. */
    private static final int ROCK = 40;
    /** Water narrower than twice this (blocks) has no surf: it is too short for waves to rise and break in it. */
    private static final double ROOM = 20;
    /** Distance to the middle between two shores, and how far a place is from water with {@link #ROOM} (blocks). */
    private float[] middle, narrow;
    /** Whose paths cover each block (a number for every piece of shore, 0 none), and the last number given. */
    private short[] taken = new short[N * N];
    private short piece;
    /** Squared distance to the nearest place that is not loaded; null when all is. */
    private final float[] loaded;
    /** Travel time on the {@link #M} grid, and the shelter (0..1). */
    final float[] time = new float[M * M], shelter = new float[M * M];
    final double omega;

    /**
     * @param ox, oz the window's north-west corner (blocks)
     * @param ground the ground's height over the still water's surface (blocks), N x N row by row (z, then x), NaN unknown
     * @param spacing distance between paths on the shore line (blocks)
     */
    public SurfField(int ox, int oz, float[] ground, Sea sea, FarLand far, double spacing, double cx, double cz, double radius) {
        this.ox = ox;
        this.oz = oz;
        this.ground = withoutRocks(ground);
        ground = this.ground;
        this.sea = sea;
        midX = cx;
        midZ = cz;
        this.omega = 2 * Math.PI / Math.max(1.5, sea.tp);
        dist = distance(ground);
        depth = feltDepth();
        boolean[] gone = new boolean[N * N];
        boolean any = false;
        for (int k = 0; k < gone.length; k++) any |= gone[k] = Float.isNaN(ground[k]);
        loaded = any ? edt(gone, true) : null;
        shelterFrom(far);
        travel();
        shores();
        paths(spacing, cx, cz, radius);
        middle = narrow = null;
        taken = null;
        heights();
    }

    // --- shores ---------------------------------------------------------------------------------

    /** The ground with the small rocks taken down to the bottom round them. */
    private static float[] withoutRocks(float[] in) {
        float[] g = in.clone();
        boolean[] done = new boolean[N * N];
        int[] at = new int[N * N];
        for (int q = 0; q < g.length; q++) {
            if (done[q] || !(g[q] >= -0.05f)) continue;
            int n = 0, wet = 0;
            float sum = 0;
            boolean border = false;
            at[n++] = q;
            done[q] = true;
            for (int k = 0; k < n; k++) {
                int i = at[k] % N, j = at[k] / N;
                border |= i == 0 || j == 0 || i == N - 1 || j == N - 1;
                for (int d = 0; d < 9; d++) {
                    int x = i + d % 3 - 1, z = j + d / 3 - 1, o = z * N + x;
                    if (x < 0 || z < 0 || x >= N || z >= N) continue;
                    if (!(in[o] >= -0.05f)) {
                        if (Float.isNaN(in[o])) continue;
                        sum += in[o];
                        wet++;
                    } else if (!done[o]) {
                        done[o] = true;
                        at[n++] = o;
                    }
                }
            }
            if (n >= ROCK || border || wet == 0) continue;
            for (int k = 0; k < n; k++) g[at[k]] = Math.min(-0.6f, sum / wet);
        }
        return g;
    }

    /**
     * Every place in the water belongs to its nearest shore. Where two shores face each other the waves of each run out to
     * the middle between them (the ridge of the distance to the shore; Blum 1967), so that no two sheets lie in the same
     * water; and water with less than {@link #ROOM} to the middle has none.
     */
    private void shores() {
        boolean[] wet = new boolean[N * N], mark = new boolean[N * N];
        for (int k = 0; k < wet.length; k++) wet[k] = !(ground[k] >= -0.05f);
        int[] near = new int[N * N];
        float[] d = edt(wet, false, near);
        for (int j = 0; j < N - 1; j++) {
            for (int i = 0; i < N - 1; i++) {
                int a = j * N + i;
                if (!wet[a] || d[a] > 1e7f) continue;
                for (int b = a + 1; b <= a + N; b += N - 1) {
                    if (!wet[b] || near[a] == near[b]) continue;
                    double ax = near[a] % N - i, az = near[a] / N - j, bx = near[b] % N - b % N, bz = near[b] / N - b / N;
                    // (more than 100 degrees between the ways to the two shores)
                    if (ax * bx + az * bz < -0.17 * Math.sqrt(d[a] * (double) d[b])) mark[a] = mark[b] = true;
                }
            }
        }
        middle = root(edt(mark, true));
        for (int k = 0; k < mark.length; k++) mark[k] = d[k] >= ROOM * ROOM;
        narrow = root(edt(mark, true));
        for (int k = 0; k < mark.length; k++) narrow[k] -= (float) ROOM;
    }

    private static float[] root(float[] a) {
        for (int k = 0; k < a.length; k++) a[k] = (float) Math.sqrt(a[k]);
        return a;
    }

    private float cell(float[] a, double x, double z) {
        int i = Math.max(0, Math.min(N - 1, (int) Math.floor(x) - ox)), j = Math.max(0, Math.min(N - 1, (int) Math.floor(z) - oz));
        return a[j * N + i];
    }

    // --- depth ----------------------------------------------------------------------------------

    /** Signed distance to the water's outline, positive in the water, smoothed; unknown ground counts as water. */
    private static float[] distance(float[] g) {
        boolean[] wet = new boolean[N * N];
        for (int k = 0; k < g.length; k++) wet[k] = !(g[k] >= -0.05f);
        float[] a = edt(wet, false), b = edt(wet, true);
        float[] d = new float[N * N];
        for (int k = 0; k < d.length; k++) d[k] = (float) (wet[k] ? Math.sqrt(a[k]) - 0.5 : 0.5 - Math.sqrt(b[k]));
        return blur(blur(d, 2), 2);
    }

    /** Squared distance of each cell to the nearest cell whose {@code wet} equals {@code to} (Felzenszwalb and Huttenlocher 2012). */
    private static float[] edt(boolean[] wet, boolean to) {
        return edt(wet, to, null);
    }

    /** The same; near: which cell that is. */
    private static float[] edt(boolean[] wet, boolean to, int[] near) {
        float[] f = new float[N * N];
        final float inf = 1e8f;
        for (int k = 0; k < f.length; k++) f[k] = wet[k] == to ? 0f : inf;
        float[] line = new float[N], out = new float[N];
        int[] v = new int[N], from = new int[N];
        float[] zz = new float[N + 1];
        for (int pass = 0; pass < 2; pass++) {
            for (int j = 0; j < N; j++) {
                for (int i = 0; i < N; i++) line[i] = pass == 0 ? f[i * N + j] : f[j * N + i];
                int k = 0;
                v[0] = 0;
                zz[0] = -inf;
                zz[1] = inf;
                for (int q = 1; q < N; q++) {
                    float s = (line[q] + q * q - line[v[k]] - v[k] * v[k]) / (2f * q - 2f * v[k]);
                    while (s <= zz[k] && k > 0) {
                        k--;
                        s = (line[q] + q * q - line[v[k]] - v[k] * v[k]) / (2f * q - 2f * v[k]);
                    }
                    k++;
                    v[k] = q;
                    zz[k] = s;
                    zz[k + 1] = inf;
                }
                k = 0;
                for (int q = 0; q < N; q++) {
                    while (zz[k + 1] < q) k++;
                    out[q] = (q - v[k]) * (q - v[k]) + line[v[k]];
                    from[q] = v[k];
                }
                if (near != null && pass == 0) for (int i = 0; i < N; i++) near[i * N + j] = from[i] * N + j;
                if (near != null && pass == 1) {
                    for (int i = 0; i < N; i++) from[i] = near[j * N + from[i]];
                    System.arraycopy(from, 0, near, j * N, N);
                }
                for (int i = 0; i < N; i++) {
                    if (pass == 0) f[i * N + j] = out[i];
                    else f[j * N + i] = out[i];
                }
            }
        }
        return f;
    }

    /** Box blur of radius r both ways. */
    private static float[] blur(float[] a, int r) {
        float[] t = new float[a.length], o = new float[a.length];
        for (int pass = 0; pass < 2; pass++) {
            float[] in = pass == 0 ? a : t, out = pass == 0 ? t : o;
            int step = pass == 0 ? 1 : N, row = pass == 0 ? N : 1;
            for (int j = 0; j < N; j++) {
                double s = 0;
                for (int i = -r; i <= r; i++) s += in[j * row + Math.max(0, Math.min(N - 1, i)) * step];
                for (int i = 0; i < N; i++) {
                    out[j * row + i * step] = (float) (s / (2 * r + 1));
                    s += in[j * row + Math.min(N - 1, i + r + 1) * step] - in[j * row + Math.max(0, i - r) * step];
                }
            }
        }
        return o;
    }

    private float[] feltDepth() {
        float[] raw = new float[N * N];
        for (int k = 0; k < raw.length; k++) raw[k] = Float.isNaN(ground[k]) ? 12f : Math.max(0f, Math.min(24f, -ground[k]));
        float[] sm = blur(blur(raw, 4), 4);
        // how flat the shore is hereabouts: the A of the profile that its blocks lie on, from 25 blocks out on
        float[] h = new float[N * N], own = new float[N * N], some = new float[N * N];
        for (int k = 0; k < own.length; k++) {
            if (dist[k] < 25 || dist[k] > 150 || Float.isNaN(ground[k])) continue;
            own[k] = (float) (sm[k] / Math.pow(dist[k], 2.0 / 3.0));
            some[k] = 1;
        }
        own = blur(own, 30);
        some = blur(some, 30);
        for (int j = 0; j < N; j++) {
            for (int i = 0; i < N; i++) {
                int k = j * N + i;
                float d = dist[k];
                if (d <= 0) {
                    h[k] = 0;
                    continue;
                }
                double bars = 1 + 0.35 * noise((ox + i) / 38.0, (oz + j) / 38.0, 7), out = Math.pow(d, 2.0 / 3.0);
                double deep = Math.max(1.0, sm[k] / 1.25);
                double cap = DEAN_A * bars * out * deep * deep;
                h[k] = (float) Math.min(sm[k] * sea.depthScale, cap);
                double a = some[k] > 1e-3f ? own[k] / some[k] : 1, flat = 1 - (a - FLAT) / FLAT;
                if (flat > 0) {
                    flat = Math.min(1, flat);
                    flat *= flat * (3 - 2 * flat);
                    h[k] += (float) ((Math.min(h[k], Math.max(FLAT, a) * bars * out) - h[k]) * flat);
                }
            }
        }
        return h;
    }

    /** Smooth noise, -1..1. */
    static double noise(double x, double z, int salt) {
        long i = (long) Math.floor(x), j = (long) Math.floor(z);
        double fx = x - i, fz = z - j;
        fx = fx * fx * (3 - 2 * fx);
        fz = fz * fz * (3 - 2 * fz);
        double a = hash(i, j, salt), b = hash(i + 1, j, salt), c = hash(i, j + 1, salt), d = hash(i + 1, j + 1, salt);
        return (a + (b - a) * fx + (c - a) * fz + (a - b - c + d) * fx * fz) * 2 - 1;
    }

    static double hash(long i, long j, int salt) {
        long h = i * 0x9E3779B97F4A7C15L ^ j * 0xC2B2AE3D27D4EB4FL ^ salt * 0x165667B19E3779F9L;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        return (h >>> 40) / (double) (1L << 24);
    }

    // --- travel time ----------------------------------------------------------------------------

    /** Wavenumber (rad/block) of angular frequency w in depth h (Fenton and McKee 1990). */
    static double wavenumber(double w, double h, double g) {
        double k0 = w * w / g;
        return k0 / Math.pow(Math.tanh(Math.pow(Math.max(k0 * h, 1e-4), 0.75)), 2.0 / 3.0);
    }

    static double phaseSpeed(double w, double h, double g) {
        return w / wavenumber(w, Math.max(h, 0.2), g);
    }

    /** How fast the sea's waves run in a felt depth: high ones in shallow water on their own height too (a solitary wave's c^2 = g (h + H)). */
    private double speed(double h) {
        return phaseSpeed(omega, h + 0.6 * Math.min(0.75 * sea.hs, 0.8 * h + 0.25 * Math.min(1, sea.hs)), sea.g);
    }

    /** Seconds the waves take over a block of a felt depth. */
    double slowness(double h) {
        return 1 / speed(h);
    }

    /**
     * The share of the waves' energy that comes to a place past the land: over 11 directions within 75 degrees of the waves'
     * own, out to 1500 blocks. In the window every 4 blocks; past its border from the coarser land, as from every 32 blocks.
     */
    private void shelterFrom(FarLand far) {
        int A = 11, S = 2, R = M / S + 1, F = 16, Q = M / F + 1;
        double[] ux = new double[A], uz = new double[A], w = new double[A];
        double all = 0;
        for (int a = 0; a < A; a++) {
            double t = (a - 5) * Math.toRadians(15);
            ux[a] = -Math.cos(sea.dir + t);
            uz[a] = -Math.sin(sea.dir + t);
            all += w[a] = Math.pow(Math.cos(0.5 * t), 2 * sea.spread);
        }
        boolean[] land = new boolean[Q * Q * A];
        for (int q = 0; far != null && q < land.length; q++) {
            int a = q % A;
            double x0 = q / A % Q * F * CELL, z0 = q / A / Q * F * CELL;
            for (double s = 6; s < 1500 && !land[q]; s += s < 260 ? 4 : 32) {
                double x = x0 + ux[a] * s, z = z0 + uz[a] * s;
                if (!(x >= 0 && z >= 0 && x < N && z < N)) land[q] = far.land(ox + x, oz + z);
            }
        }
        float[] c = new float[R * R];
        for (int j = 0; j < R; j++) {
            for (int i = 0; i < R; i++) {
                double x0 = i * S * CELL, z0 = j * S * CELL, sum = 0;
                // (a place on land beside the shore sees what the water before it sees)
                for (int k = 0; k < 4; k++) {
                    double d = sample(dist, ox + x0, oz + z0), gx = sample(dist, ox + x0 + 1.5, oz + z0) - sample(dist, ox + x0 - 1.5, oz + z0), gz = sample(dist, ox + x0, oz + z0 + 1.5) - sample(dist, ox + x0, oz + z0 - 1.5), g = Math.hypot(gx, gz);
                    if (d > 1.5 || d < -14 || g < 1e-3) break;
                    x0 += gx / g * (2 - d);
                    z0 += gz / g * (2 - d);
                }
                int near = Math.min(Q - 1, (j * S + F / 2) / F) * Q + Math.min(Q - 1, (i * S + F / 2) / F);
                for (int a = 0; a < A; a++) {
                    boolean open = !land[near * A + a];
                    // (the distance to the shore tells how far the way is free at least)
                    for (double s = 1; open; ) {
                        double x = x0 + ux[a] * s, z = z0 + uz[a] * s;
                        if (!(x >= 0 && z >= 0 && x < N && z < N)) break;
                        float d = dist[(int) z * N + (int) x];
                        if (d <= 0) open = false;
                        s += Math.max(1.5, 0.8 * d);
                    }
                    if (open) sum += w[a];
                }
                c[j * R + i] = (float) (sum / all);
            }
        }
        for (int j = 0; j < M; j++) {
            for (int i = 0; i < M; i++) {
                float u = (float) i / S, v = (float) j / S;
                int a = Math.min(R - 2, (int) u), b = Math.min(R - 2, (int) v);
                u -= a;
                v -= b;
                shelter[j * M + i] = (c[b * R + a] * (1 - u) + c[b * R + a + 1] * u) * (1 - v) + (c[(b + 1) * R + a] * (1 - u) + c[(b + 1) * R + a + 1] * u) * v;
            }
        }
    }

    /** How much of the sea's waves come to a place (0..1, a share of their energy). */
    float open(double x, double z) {
        return sampleShelter(x, z);
    }

    /**
     * When the waves cross the window's border they come in over (west or east, else north or south), place by place, from
     * the corner they meet first. They have run over a bottom that falls off from the shore: the part of their slowness along
     * the shore is still that of deep water, the part towards it follows from the depth (Snell's law), so that waves that run
     * along a shore reach the window turned towards it already. Without one straight shore in the window they are as in
     * deep water. in: the way to the shore (x, z), its length how straight the shore is.
     */
    private float[] border(boolean west, double ux, double uz, double[] in, double c0) {
        float[] t = new float[M];
        int side = (west ? ux : uz) > 0 ? 0 : M - 1, from = (west ? uz : ux) > 0 ? 0 : M - 1, step = from == 0 ? 1 : -1;
        double at = 1000 + (((west ? side : from) * CELL - N / 2) * ux + ((west ? from : side) * CELL - N / 2) * uz) / c0, was = 0;
        double l = Math.hypot(in[0], in[1]), nx = l > 0 ? in[0] / l : 0, nz = l > 0 ? in[1] / l : 0, to = ux * nx + uz * nz, past = (ux * -nz + uz * nx) / c0;
        // (of waves that run a little off the shore those of their spread that turn to it are the ones that arrive)
        double q = SurfMesh.smooth01((l - 0.35) / 0.4) * SurfMesh.smooth01((to + 0.5) / 0.3);
        for (int n = 0; n < M; n++) {
            int k = from + n * step, i = west ? side : k, j = west ? k : side;
            float h = depth[(j * CELL + 1) * N + i * CELL + 1];
            double s = 1 / (h > 0 ? speed(h) : c0), on = Math.sqrt(Math.max(s * s - past * past, 0));
            double run = step * ((1 - q) * (west ? uz : ux) / c0 + q * (west ? past * nx + on * nz : past * -nz + on * nx));
            if (n > 0) at += 0.5 * (run + was) * CELL;
            was = run;
            t[k] = (float) at;
        }
        return t;
    }

    /** The way to the shore, meant over the window's water: as long as 1 for a straight shore, 0 round an island. */
    private double[] shoreward() {
        double x = 0, z = 0;
        int n = 0;
        for (int j = 4; j < N - 4; j += 4) {
            for (int i = 4; i < N - 4; i += 4) {
                int k = j * N + i;
                if (dist[k] <= 1) continue;
                double gx = dist[k - 3] - dist[k + 3], gz = dist[k - 3 * N] - dist[k + 3 * N], g = Math.hypot(gx, gz);
                n++;
                if (g < 1e-3) continue;
                x += gx / g;
                z += gz / g;
            }
        }
        return n == 0 ? new double[2] : new double[]{x / n, z / n};
    }

    private void travel() {
        final float inf = 1e9f;
        float[] slow = new float[M * M];
        java.util.Arrays.fill(time, inf);
        double ux = Math.cos(sea.dir), uz = Math.sin(sea.dir), c0 = sea.g / omega;   // (in deep water)
        double[] to = shoreward();
        float[][] in = {border(true, ux, uz, to, c0), border(false, ux, uz, to, c0)};
        for (int j = 0; j < M; j++) {
            for (int i = 0; i < M; i++) {
                int k = (j * CELL + 1) * N + i * CELL + 1, m = j * M + i;
                slow[m] = dist[k] > -3 ? (float) (1.0 / speed(depth[k])) : inf;
                boolean border = i == 0 || j == 0 || i == M - 1 || j == M - 1;
                if (!border || slow[m] >= inf) continue;
                if (i == (ux > 0 ? 0 : M - 1) && Math.abs(ux) > 0.05) time[m] = in[0][j];
                if (j == (uz > 0 ? 0 : M - 1) && Math.abs(uz) > 0.05) time[m] = Math.min(time[m], in[1][i]);
            }
        }
        for (int round = 0; round < 3; round++) {
            for (int sweep = 0; sweep < 4; sweep++) {
                boolean fx = (sweep & 1) == 0, fz = (sweep & 2) == 0;
                for (int jj = 0; jj < M; jj++) {
                    int j = fz ? jj : M - 1 - jj;
                    for (int ii = 0; ii < M; ii++) {
                        int i = fx ? ii : M - 1 - ii, m = j * M + i;
                        if (slow[m] >= inf) continue;
                        float a = Math.min(i > 0 ? time[m - 1] : inf, i < M - 1 ? time[m + 1] : inf);
                        float b = Math.min(j > 0 ? time[m - M] : inf, j < M - 1 ? time[m + M] : inf);
                        if (a >= inf && b >= inf) continue;
                        float f = slow[m] * CELL, t;
                        if (Math.abs(a - b) >= f) t = Math.min(a, b) + f;
                        else t = (float) (0.5 * (a + b + Math.sqrt(2.0 * f * f - (a - b) * (double) (a - b))));
                        if (t < time[m]) time[m] = t;
                    }
                }
            }
        }
    }

    private float timeAt(double x, double z) {
        double u = (x - ox) / CELL - 0.5, v = (z - oz) / CELL - 0.5;
        int i = Math.max(0, Math.min(M - 2, (int) Math.floor(u))), j = Math.max(0, Math.min(M - 2, (int) Math.floor(v)));
        u = Math.max(0, Math.min(1, u - i));
        v = Math.max(0, Math.min(1, v - j));
        float s = 0, w = 0;
        for (int b = 0; b < 2; b++) {
            for (int a = 0; a < 2; a++) {
                float t = time[(j + b) * M + i + a];
                if (t >= 1e8f) continue;
                float ww = (float) ((a == 0 ? 1 - u : u) * (b == 0 ? 1 - v : v));
                s += t * ww;
                w += ww;
            }
        }
        return w > 1e-3f ? s / w : Float.NaN;
    }

    private float sample(float[] a, double x, double z) {
        double u = x - ox - 0.5, v = z - oz - 0.5;
        int i = Math.max(0, Math.min(N - 2, (int) Math.floor(u))), j = Math.max(0, Math.min(N - 2, (int) Math.floor(v)));
        u = Math.max(0, Math.min(1, u - i));
        v = Math.max(0, Math.min(1, v - j));
        int k = j * N + i;
        return (float) ((a[k] * (1 - u) + a[k + 1] * u) * (1 - v) + (a[k + N] * (1 - u) + a[k + N + 1] * u) * v);
    }

    private float sampleShelter(double x, double z) {
        int i = Math.max(0, Math.min(M - 1, (int) ((x - ox) / CELL))), j = Math.max(0, Math.min(M - 1, (int) ((z - oz) / CELL)));
        return shelter[j * M + i];
    }

    /**
     * The water's depth in each block of the window as the surf shows it: the steps of the ground evened out, running out to the shore,
     * at most {@link Bathymetry#DOWN}. As deep as that, too, is what is not loaded, and by degrees the {@link #UNSEEN} blocks before it and
     * before the window's border: the ground sinks out of sight there. 0 on land; null: nothing is known of its colour, or all is deep.
     */
    float[] shown() {
        if (bed == null) return null;
        float[] deep = new float[N * N], wet = new float[N * N];
        boolean some = false;
        for (int k = 0; k < deep.length; k++) {
            boolean water = !(ground[k] >= 0);
            wet[k] = water ? 1 : 0;
            deep[k] = !water ? 0 : Float.isNaN(ground[k]) ? Bathymetry.DOWN : Math.min(Bathymetry.DOWN, -ground[k]);
            some |= water && deep[k] < Bathymetry.DOWN;
        }
        if (!some) return null;
        // (only the water's own blocks: a quay or a cliff makes the water before it no shallower)
        float[] sum = blur(blur(deep, 2), 2), of = blur(blur(wet, 2), 2);
        for (int j = 0; j < N; j++) {
            for (int i = 0; i < N; i++) {
                int k = j * N + i;
                if (wet[k] == 0) continue;
                float even = sum[k] / Math.max(of[k], 1e-3f), way = Math.max(0, dist[k]), out = (0.3f + 0.12f * way) * way;
                if (even > out) even += (out - even) * (1 - (float) SurfMesh.smooth01((deep[k] - out - 1.2) / 1.5));
                double rim = Math.min(Math.min(i, N - 1 - i), Math.min(j, N - 1 - j));
                if (loaded != null) rim = Math.min(rim, Math.sqrt(loaded[k]) - 1);
                deep[k] = Bathymetry.DOWN - (Bathymetry.DOWN - even) * (float) SurfMesh.smooth01(rim / UNSEEN);
            }
        }
        // (a shader reads it between the blocks' middles: the last half of a block before the land goes by the water beside it)
        for (int k = N + 1; k < deep.length - N - 1; k++) {
            if (wet[k] != 0) continue;
            float s = 0, w = 0;
            for (int d = 0; d < 9; d++) {
                int q = k + (d / 3 - 1) * N + d % 3 - 1;
                s += wet[q] * deep[q];
                w += wet[q];
            }
            if (w > 0) deep[k] = s / w;
        }
        return deep;
    }

    private static final double UNSEEN = 20;

    float groundAt(double x, double z) {
        int i = (int) Math.floor(x) - ox, j = (int) Math.floor(z) - oz;
        return i < 0 || j < 0 || i >= N || j >= N ? UNKNOWN : ground[j * N + i];
    }

    /**
     * How far water comes over ground with plants that would run up {@code reach} blocks of bare sand. The slope takes from the square of its speed
     * the same on every block, what grows there a share of it: 2 g n2 / h^(4/3), Manning's friction for water {@code deep} blocks deep.
     */
    double through(Ray r, double reach, double deep) {
        if (rough == null || reach <= 0) return reach;
        if (!r.told) {
            float[] slows = new float[r.n - r.shore];
            boolean any = false;
            for (int k = 0; k < slows.length; k++) {
                int i = (int) Math.floor(r.x[r.shore + k]) - ox, j = (int) Math.floor(r.z[r.shore + k]) - oz;
                double n = i < 0 || j < 0 || i >= N || j >= N ? 0 : rough[j * N + i] / 1000.0;
                slows[k] = (float) (2 * 9.81 * Math.max(0, n * n - SAND * SAND));
                any |= slows[k] > 0;
            }
            r.slows = any ? slows : null;
            r.told = true;
        }
        if (r.slows == null) return reach;
        double left = reach, thin = Math.pow(deep, -4 / 3.0);
        for (int k = 0; k < r.slows.length; k++) {
            double share = r.slows[k] * thin;
            if (share < 1e-4) {
                if (left <= 1) return k + left;
                left -= 1;
            } else {
                double after = (left + 1 / share) * Math.exp(-share) - 1 / share;
                if (after <= 0) return k + Math.log(1 + left * share) / share;
                left = after;
            }
        }
        return r.slows.length;
    }

    // --- paths ----------------------------------------------------------------------------------

    /** The shore line (zero of the distance) as chains of points, by marching squares, water on the left. */
    private List<List<double[]>> shoreLines(double cx, double cz, double radius) {
        java.util.HashMap<Long, long[]> next = new java.util.HashMap<>();
        java.util.HashMap<Long, double[]> pts = new java.util.HashMap<>();
        java.util.HashSet<Long> ends = new java.util.HashSet<>();
        int lo0 = Math.max(1, (int) (cx - ox - radius)), hi0 = Math.min(N - 3, (int) (cx - ox + radius));
        int lo1 = Math.max(1, (int) (cz - oz - radius)), hi1 = Math.min(N - 3, (int) (cz - oz + radius));
        for (int j = lo1; j <= hi1; j++) {
            for (int i = lo0; i <= hi0; i++) {
                float a = dist[j * N + i], b = dist[j * N + i + 1], c = dist[(j + 1) * N + i + 1], d = dist[(j + 1) * N + i];
                int code = (a > 0 ? 1 : 0) | (b > 0 ? 2 : 0) | (c > 0 ? 4 : 0) | (d > 0 ? 8 : 0);
                if (code == 0 || code == 15) continue;
                // edges: 0 top (a-b), 1 right (b-c), 2 bottom (d-c), 3 left (a-d); segments with the water on the left
                int[][] seg = switch (code) {
                    case 1 -> new int[][]{{0, 3}};
                    case 2 -> new int[][]{{1, 0}};
                    case 3 -> new int[][]{{1, 3}};
                    case 4 -> new int[][]{{2, 1}};
                    case 5 -> new int[][]{{0, 3}, {2, 1}};
                    case 6 -> new int[][]{{2, 0}};
                    case 7 -> new int[][]{{2, 3}};
                    case 8 -> new int[][]{{3, 2}};
                    case 9 -> new int[][]{{0, 2}};
                    case 10 -> new int[][]{{1, 0}, {3, 2}};
                    case 11 -> new int[][]{{1, 2}};
                    case 12 -> new int[][]{{3, 1}};
                    case 13 -> new int[][]{{0, 1}};
                    default -> new int[][]{{3, 0}};
                };
                for (int[] s : seg) {
                    long p = edge(i, j, s[0], pts), q = edge(i, j, s[1], pts);
                    next.put(p, new long[]{q});
                    ends.add(q);
                }
            }
        }
        List<List<double[]>> out = new ArrayList<>();
        java.util.HashSet<Long> done = new java.util.HashSet<>();
        // open lines from their starts first, then closed ones (islands)
        for (int pass = 0; pass < 2; pass++) {
            for (Long s : new java.util.TreeSet<>(next.keySet())) {
                if (done.contains(s) || pass == 0 && ends.contains(s)) continue;
                List<double[]> line = new ArrayList<>();
                Long p = s;
                while (p != null && done.add(p)) {
                    line.add(pts.get(p));
                    long[] q = next.get(p);
                    if (q == null) break;
                    if (!next.containsKey(q[0])) {
                        line.add(pts.get(q[0]));
                        break;
                    }
                    p = q[0];
                }
                if (line.size() > 6) out.add(line);
            }
        }
        return out;
    }

    private long edge(int i, int j, int e, java.util.HashMap<Long, double[]> pts) {
        int x = e == 1 ? i + 1 : i, y = e == 2 ? j + 1 : j;
        boolean across = e == 0 || e == 2;   // the point lies along x
        long key = (long) (y * N + x) * 2 + (across ? 0 : 1);
        if (!pts.containsKey(key)) {
            float a = dist[y * N + x], b = across ? dist[y * N + x + 1] : dist[(y + 1) * N + x];
            double t = a == b ? 0.5 : a / (a - b);
            pts.put(key, new double[]{ox + x + 0.5 + (across ? t : 0), oz + y + 0.5 + (across ? 0 : t)});
        }
        return key;
    }

    private void paths(double spacing, double cx, double cz, double radius) {
        List<List<double[]>> lines = shoreLines(cx, cz, radius);
        lines.sort((a, b) -> b.size() - a.size());
        for (List<double[]> line : lines) {
            // even spacing along the line, the line smoothed first
            int n = line.size();
            double[] px = new double[n], pz = new double[n];
            for (int k = 0; k < n; k++) {
                double sx = 0, sz = 0, w = 0;
                for (int q = -4; q <= 4; q++) {
                    int kk = Math.max(0, Math.min(n - 1, k + q));
                    double ww = 5 - Math.abs(q);
                    sx += line.get(kk)[0] * ww;
                    sz += line.get(kk)[1] * ww;
                    w += ww;
                }
                px[k] = sx / w;
                pz[k] = sz / w;
            }
            List<double[]> seeds = new ArrayList<>();
            double run = 0, at = 0;
            for (int k = 1; k < n; k++) {
                double l = Math.hypot(px[k] - px[k - 1], pz[k] - pz[k - 1]);
                while (at <= run + l && l > 0) {
                    double t = (at - run) / l;
                    seeds.add(new double[]{px[k - 1] + t * (px[k] - px[k - 1]), pz[k - 1] + t * (pz[k] - pz[k - 1]), at});
                    at += spacing;
                }
                run += l;
            }
            List<Ray> chain = new ArrayList<>();
            for (double[] s : seeds) {
                Ray r = cell(narrow, s[0], s[1]) > 6 ? null : trace(s[0], s[1]);
                if (r == null || !chain.isEmpty() && !beside(chain.get(chain.size() - 1), r, spacing)) {
                    part(chain, spacing);
                    chain = new ArrayList<>();
                }
                if (r == null) continue;
                r.along = s[2];
                chain.add(r);
            }
            part(chain, spacing);
        }
    }

    /** Shortest path (blocks before the shore). */
    private static final int SHORT = 14;

    /**
     * Makes one surface without folds of a chain's paths: they end where two of them cross or part too far, or where they
     * come into water that is covered already; from path to path their length changes by a block at most. A chain falls into
     * pieces where paths get too short.
     */
    private void part(List<Ray> chain, double spacing) {
        int m = chain.size();
        if (m < 6) return;
        for (int j = 0; j < m; j++) java.util.Arrays.fill(chain.get(j).way, j);
        for (int j = 1; j < m; j++) join(chain.get(j - 1), chain.get(j), 0.4 * spacing);
        int[] keep = new int[m], land = new int[m];
        double turn = 0;
        for (int j = 0; j < m; j++) {
            Ray r = chain.get(j);
            keep[j] = r.shore;
            // (on land: not past the middle of a spit)
            int k = 1;
            while (k < LAND && sample(dist, r.x[r.shore + k], r.z[r.shore + k]) < sample(dist, r.x[r.shore + k - 1], r.z[r.shore + k - 1]) - 0.15) k++;
            land[j] = k;
            if (j + 1 < m) turn += side(r, chain.get(j + 1), 1, -1);
        }
        for (int j = 0; j + 1 < m; j++) {
            Ray a = chain.get(j), b = chain.get(j + 1);
            for (int k = 1; k <= Math.min(keep[j], keep[j + 1]); k++) {
                if (one(a, b, k)) continue;
                int p = a.shore - k, q = b.shore - k;
                double wide = Math.abs((b.x[q] - a.x[p]) * a.dz[p] - (b.z[q] - a.z[p]) * a.dx[p]);
                if (side(a, b, k, -1) * turn > 0 && wide < 3 * spacing + 0.15 * k) continue;
                keep[j] = Math.min(keep[j], k - 1);
                keep[j + 1] = Math.min(keep[j + 1], k - 1);
            }
            for (int k = 1; k <= Math.min(land[j], land[j + 1]); k++) {
                if (side(a, b, k, 1) * turn < 0) continue;
                land[j] = land[j + 1] = k - 1;
            }
        }
        even(keep);
        even(land);
        piece++;
        for (int j = 0; j + 1 < m; j++) {
            Ray a = chain.get(j), b = chain.get(j + 1);
            for (int k = 1; k <= Math.min(keep[j], keep[j + 1]); k++) {
                if (one(a, b, k) || take(a, b, k)) continue;
                keep[j] = Math.min(keep[j], k - 1);
                keep[j + 1] = Math.min(keep[j + 1], k - 1);
            }
        }
        even(keep);
        List<Ray> out = new ArrayList<>();
        for (int j = 0; j < m; j++) {
            Ray r = chain.get(j);
            if (keep[j] < SHORT) {
                close(out, spacing);
                out = new ArrayList<>();
                continue;
            }
            r.beside = land[j];
            out.add(r.from(r.shore - keep[j]));
        }
        close(out, spacing);
    }

    /** Lets a length change by 1 at most from path to path. */
    private static void even(int[] a) {
        for (int j = 1; j < a.length; j++) a[j] = Math.min(a[j], a[j - 1] + 1);
        for (int j = a.length - 2; j >= 0; j--) a[j] = Math.min(a[j], a[j + 1] + 1);
    }

    /** Whether two paths are on one way at the k-th step before the shore. */
    private static boolean one(Ray a, Ray b, int k) {
        return a.way[a.shore - k] == b.way[b.shore - k] && a.way[a.shore - k + 1] == b.way[b.shore - k + 1];
    }

    /** Which side of path a its neighbour b is on along the k-th step from the shore (to: -1 out to sea, 1 up the land), as an area; 0: they cross. */
    private static double side(Ray a, Ray b, int k, int to) {
        int p = a.shore + k * to, q = b.shore + k * to;
        double ax = a.x[p] - a.x[p - to], az = a.z[p] - a.z[p - to], bx = b.x[q] - b.x[q - to], bz = b.z[q] - b.z[q - to];
        double one = ax * (b.z[q - to] - a.z[p - to]) - az * (b.x[q - to] - a.x[p - to]), two = bx * (b.z[q] - a.z[p]) - bz * (b.x[q] - a.x[p]);
        return one * two < 0 && Math.min(Math.abs(one), Math.abs(two)) > 1e-3 ? 0 : one + two;
    }

    /** Takes the blocks between two paths along the k-th step for their chain; false: one of them is taken already. */
    private boolean take(Ray a, Ray b, int k) {
        int p = a.shore - k, q = b.shore - k, n = 0;
        double[] x = {a.x[p + 1], a.x[p], b.x[q], b.x[q + 1]}, z = {a.z[p + 1], a.z[p], b.z[q], b.z[q + 1]};
        int x0 = (int) Math.floor(Math.min(Math.min(x[0], x[1]), Math.min(x[2], x[3]))) - ox, x1 = (int) Math.floor(Math.max(Math.max(x[0], x[1]), Math.max(x[2], x[3]))) - ox;
        int z0 = (int) Math.floor(Math.min(Math.min(z[0], z[1]), Math.min(z[2], z[3]))) - oz, z1 = (int) Math.floor(Math.max(Math.max(z[0], z[1]), Math.max(z[2], z[3]))) - oz;
        int[] mine = new int[Math.max(1, (x1 - x0 + 1) * (z1 - z0 + 1))];
        for (int j = Math.max(0, z0); j <= Math.min(N - 1, z1); j++) {
            for (int i = Math.max(0, x0); i <= Math.min(N - 1, x1); i++) {
                // (a place in the block that no path of a straight shore runs along)
                double px = ox + i + 0.5137, pz = oz + j + 0.4871;
                boolean in = false;
                for (int e = 0, f = 3; e < 4; f = e++) {
                    if (z[e] > pz != z[f] > pz && px < (x[f] - x[e]) * (pz - z[e]) / (z[f] - z[e]) + x[e]) in = !in;
                }
                if (!in) continue;
                if (taken[j * N + i] == piece) return false;
                for (int d = 0; d < 9; d++) {
                    int o = Math.max(0, Math.min(N - 1, j + d / 3 - 1)) * N + Math.max(0, Math.min(N - 1, i + d % 3 - 1));
                    if (taken[o] != 0 && taken[o] != piece) return false;
                }
                mine[n++] = j * N + i;
            }
        }
        for (int i = 0; i < n; i++) taken[mine[i]] = piece;
        return true;
    }

    /** Whether two paths begin side by side on the shore. */
    private static boolean beside(Ray a, Ray b, double spacing) {
        return Math.hypot(a.x[a.shore] - b.x[b.shore], a.z[a.shore] - b.z[b.shore]) < 3 * spacing;
    }

    private Ray trace(double sx, double sz) {
        int max = SEAWARD;
        double[] xs = new double[max + 1], zs = new double[max + 1];
        double x = sx, z = sz, dx = 0, dz = 0;
        int n = 0;
        for (; n <= max; n++) {
            xs[n] = x;
            zs[n] = z;
            // the shore line's normal near the shore, the waves' own direction further out
            double e = 1.5;
            double nx = sample(dist, x + e, z) - sample(dist, x - e, z), nz = sample(dist, x, z + e) - sample(dist, x, z - e);
            double nl = Math.hypot(nx, nz);
            if (nl > 1e-6) {
                nx /= nl;
                nz /= nl;
            }
            double gx = 0, gz = 0, e2 = 3;
            float a = timeAt(x + e2, z), b = timeAt(x - e2, z), c = timeAt(x, z + e2), d = timeAt(x, z - e2);
            if (!Float.isNaN(a + b + c + d)) {
                gx = b - a;
                gz = d - c;
                double gl = Math.hypot(gx, gz);
                if (gl > 1e-6) {
                    gx /= gl;
                    gz /= gl;
                }
            }
            double w = Math.min(1, Math.max(0, (n - 3) / 14.0));
            if (gx == 0 && gz == 0) w = 0;
            double vx = nx * (1 - w) + gx * w, vz = nz * (1 - w) + gz * w;
            // smooth turning
            if (n > 0) {
                vx = 0.35 * vx + 0.65 * dx;
                vz = 0.35 * vz + 0.65 * dz;
            }
            double vl = Math.hypot(vx, vz);
            if (vl < 0.05) break;
            dx = vx / vl;
            dz = vz / vl;
            double qx = x + dx, qz = z + dz;
            if (qx < ox + 3 || qz < oz + 3 || qx > ox + N - 3 || qz > oz + N - 3) break;
            double out = sample(dist, qx, qz);
            if (n > 4 && out < 0.5 || out > OUT || cell(middle, qx, qz) < 1.5) break;   // land across the way; far enough out; another shore's water
            x = qx;
            z = qz;
        }
        if (n > max) n = max;
        if (n < SHORT) return null;
        int land = LAND;
        Ray r = new Ray(n + 1 + land, n);
        for (int k = 0; k <= n; k++) {
            r.x[k] = xs[n - k];
            r.z[k] = zs[n - k];
        }
        // up the beach along the shore's normal
        double e = 2, nx = sample(dist, sx + e, sz) - sample(dist, sx - e, sz), nz = sample(dist, sx, sz + e) - sample(dist, sx, sz - e);
        double nl = Math.max(1e-6, Math.hypot(nx, nz));
        for (int k = 1; k <= land; k++) {
            r.x[n + k] = sx - nx / nl * k;
            r.z[n + k] = sz - nz / nl * k;
        }
        for (int k = 0; k < r.n; k++) {
            int a = Math.max(0, k - 1), b = Math.min(r.n - 1, k + 1);
            double vx = r.x[b] - r.x[a], vz = r.z[b] - r.z[a], vl = Math.max(1e-6, Math.hypot(vx, vz));
            r.dx[k] = (float) (vx / vl);
            r.dz[k] = (float) (vz / vl);
            float g = groundAt(r.x[k], r.z[k]);
            r.ground[k] = Float.isNaN(g) ? k <= n ? -12f : 0.1f : g;
            r.depth[k] = k <= n ? sample(depth, r.x[k], r.z[k]) : 0f;
            double away = Math.min(Math.min(k, OUT - sample(dist, r.x[k], r.z[k])), 3 + Math.min(Math.min(r.x[k] - ox - 3, ox + N - 3 - r.x[k]), Math.min(r.z[k] - oz - 3, oz + N - 3 - r.z[k])));
            if (loaded != null) {
                int i = Math.max(0, Math.min(N - 1, (int) Math.floor(r.x[k]) - ox)), j = Math.max(0, Math.min(N - 1, (int) Math.floor(r.z[k]) - oz));
                away = Math.min(away, Math.sqrt(loaded[j * N + i]) - 1);
            }
            r.fade[k] = (float) SurfMesh.smooth01(away / BLEND);
        }
        float t0 = timeAt(r.x[0], r.z[0]);
        if (Float.isNaN(t0)) return null;
        // the travel time is the field's, so that every path tells the same at a place; along the path itself only near the shore
        r.time[0] = t0;
        for (int k = 1; k <= n; k++) {
            float at = k < n - 6 ? timeAt(r.x[k], r.z[k]) : Float.NaN;
            double own = 1.0 / speed(0.5 * (r.depth[k] + r.depth[k - 1]));
            r.time[k] = Float.isNaN(at) ? r.time[k - 1] + (float) own : Math.max(at, r.time[k - 1] + 0.1f * (float) own);
        }
        for (int k = n + 1; k < r.n; k++) r.time[k] = r.time[n] + (k - n) * 0.5f;
        return r;
    }

    /**
     * Paths from the lee of a headland all come round its tip and run out to sea side by side, too close to tell apart: from
     * where one comes that close to the one before it, it takes that one's way.
     */
    private static void join(Ray host, Ray r, double close) {
        for (int k = r.shore - 4; k >= 0; k--) {
            int from = host.shore - (r.shore - k), at = -1;
            double best = close * close;
            for (int q = Math.max(0, from - 5); q <= Math.min(host.shore - 1, from + 5); q++) {
                double d = (host.x[q] - r.x[k]) * (host.x[q] - r.x[k]) + (host.z[q] - r.z[k]) * (host.z[q] - r.z[k]);
                if (d >= best) continue;
                best = d;
                at = q;
            }
            if (at < 0) continue;
            float shift = host.time[at] - r.time[k];
            for (int i = k + 1; i < r.n; i++) r.time[i] += shift;
            for (int i = k; i >= 0; i--) {
                int q = Math.max(0, at - (k - i));
                r.x[i] = host.x[q];
                r.z[i] = host.z[q];
                r.dx[i] = host.dx[q];
                r.dz[i] = host.dz[q];
                r.depth[i] = host.depth[q];
                r.ground[i] = host.ground[q];
                r.fade[i] = host.fade[q];
                r.way[i] = host.way[q];
                r.time[i] = host.time[q] - 0.1f * Math.max(0, k - i - at);
            }
            return;
        }
    }

    private void close(List<Ray> chain, double spacing) {
        int m = chain.size();
        if (m < 6) return;
        // the travel time and the depth vary smoothly from path to path
        for (int pass = 0; pass < 2; pass++) {
            float[][] tt = new float[m][];
            for (int j = 0; j < m; j++) {
                Ray r = chain.get(j), a = chain.get(Math.max(0, j - 1)), b = chain.get(Math.min(m - 1, j + 1));
                tt[j] = r.time.clone();
                for (int k = 0; k <= r.shore; k++) {
                    int ka = a.shore - r.shore + k, kb = b.shore - r.shore + k;
                    if (ka < 0 || kb < 0) continue;
                    tt[j][k] = 0.5f * r.time[k] + 0.25f * (a.time[ka] + b.time[kb]);
                }
                for (int k = 1; k < r.n; k++) tt[j][k] = Math.max(tt[j][k], tt[j][k - 1] + 0.02f);
            }
            for (int j = 0; j < m; j++) System.arraycopy(tt[j], 0, chain.get(j).time, 0, tt[j].length);
        }
        double g = sea.g, k0 = omega * omega / g, cg0 = 0.5 * omega / k0, L0 = 2 * Math.PI / k0;
        for (int j = 0; j < m; j++) {
            Ray r = chain.get(j), a = chain.get(Math.max(0, j - 2)), b = chain.get(Math.min(m - 1, j + 2));
            r.chain = chains.size();
            r.index = j;
            double bOff = Double.NaN;
            for (int k = 0; k <= r.shore; k++) {
                double h = Math.max(0.05, r.depth[k]);
                double kk = wavenumber(omega, h, g), kh2 = 2 * kk * h;
                double cg = 0.5 * (1 + kh2 / Math.sinh(Math.min(kh2, 50))) * omega / kk;
                double ks = Math.sqrt(cg0 / Math.max(cg, 0.05));
                int ka = a.shore - r.shore + k, kb = b.shore - r.shore + k;
                double kr = 1;
                if (ka >= 0 && kb >= 0 && a != b) {
                    // spacing across the direction of travel
                    double bx = b.x[kb] - a.x[ka], bz = b.z[kb] - a.z[ka];
                    double w = Math.abs(bx * -r.dz[k] + bz * r.dx[k]) + 0.3 * spacing;
                    if (Double.isNaN(bOff)) bOff = w;
                    kr = Math.max(0.6, Math.min(1.45, Math.sqrt(bOff / w)));
                }
                r.gain[k] = (float) (Math.min(2.2, ks) * Math.sqrt(sampleShelter(r.x[k], r.z[k])));
                int c = cellAt(r.x[k], r.z[k]);
                spread[c] += (float) kr;
                spreads[c]++;
            }
            // the beach above the water
            float rise = Math.max(0, r.ground[Math.min(r.n - 1, r.shore + 12)]);
            r.beach = Math.max(0.06f, Math.min(0.2f, 0.04f + rise / 14f));
            float wall = -1;
            for (int k = 0; k <= 4; k++) wall = Math.max(wall, r.ground[Math.min(r.n - 1, r.shore + k)]);
            r.cliff = wall > 2.2f;
            r.land = r.n - 1 - r.shore;
            boolean up = false;
            for (int k = r.shore; k < r.n; k++) {
                up |= r.ground[k] >= -0.05f;
                if (r.ground[k] >= -0.05f || !up && k < r.shore + 3) continue;
                r.land = k - r.shore - 0.6f;
                break;
            }
            r.land = Math.min(r.land, r.beside);
            // (where hardly any wave gets to, the water is left to the sea's own look)
            double most = 0;
            for (int k = Math.max(0, r.shore - 40); k <= r.shore; k += 4) most = Math.max(most, sampleShelter(r.x[k], r.z[k]));
            r.edge = (float) (SurfMesh.smooth01(Math.min(j, m - 1 - j) * spacing / 10) * SurfMesh.smooth01((sea.hs * Math.sqrt(most) - 0.1) / 0.12));
            for (int k = 0; k <= r.shore; k++) {
                float sum = 0;
                // (the ground's block steps evened out over some blocks)
                for (int q = -4; q <= 4; q++) sum += (5 - Math.abs(q)) * Math.max(0f, -r.ground[Math.max(0, Math.min(r.shore, k + q))]);
                for (int q = 0; q < 9 && !r.cliff && k > r.shore - 9; q++) {
                    float at = groundAt(r.x[k] + (q % 3 - 1) * 0.7, r.z[k] + (q / 3 - 1) * 0.7);
                    if (at > 0 && at < 0.35f) r.bare[k] = Math.max(r.bare[k], at);
                }
                r.deep[k] = r.cliff ? sum / 25 : Math.min(sum / 25, (0.3f + 0.12f * (r.shore - k)) * (r.shore - k));
            }
        }
        for (Ray r : chain) {
            if (r.edge <= 0) continue;
            rim(chain, spacing);
            chains.add(chain);
            return;
        }
    }

    /** Blocks over which the drawn surf runs out at the sides of its sheet, at least. */
    private static final double RIM = 5;

    /**
     * Lets a chain's surf run out all along the border of its sheet: at its first and last path, and where the paths begin.
     * (Each path fades from its own beginning on; but where they run side by side and each begins a step further out than the
     * next, the border runs along them, and those further in come close to it in the middle of their way.)
     */
    private void rim(List<Ray> chain, double spacing) {
        int m = chain.size();
        java.util.Arrays.fill(near, -1);
        for (int j = 0; j < m; j++) {
            Ray r = chain.get(j);
            // (further from the viewer the sheet has but every second to fourth path)
            for (int step = 1; step <= 4; step++) {
                if (j % step != 0) continue;
                Ray b = chain.get(Math.min(m - 1, j + step));
                int n = 1 + (int) (1.5 * Math.hypot(b.x[0] - r.x[0], b.z[0] - r.z[0]));
                for (int q = 0; q < n; q++) mark(r.x[0] + (b.x[0] - r.x[0]) * q / n, r.z[0] + (b.z[0] - r.z[0]) * q / n);
            }
            if (j == 0 || j == m - 1) for (int k = 0; k <= r.shore; k++) mark(r.x[k], r.z[k]);
        }
        for (int j = 0; j < m; j++) {
            Ray r = chain.get(j);
            double in = SurfMesh.smooth01(Math.min(j, m - 1 - j) * spacing / 10);
            for (int k = 0; k <= r.shore; k++) {
                int c = near[cell(r.x[k], r.z[k])];
                if (c < 0) continue;
                double at = SurfMesh.smooth01(Math.hypot(r.x[k] - markX[c], r.z[k] - markZ[c]) / RIM);
                if (at < in) r.fade[k] = Math.min(r.fade[k], (float) (at / in));
            }
        }
    }

    /** Of each block the block of the border that is nearest to it, -1 where none is near; and where in it the border runs. */
    private final int[] near = new int[N * N];
    private final double[] markX = new double[N * N], markZ = new double[N * N];

    private void mark(double x, double z) {
        int i = Math.max(0, Math.min(N - 1, (int) Math.floor(x) - ox)), j = Math.max(0, Math.min(N - 1, (int) Math.floor(z) - oz)), c = j * N + i;
        markX[c] = x;
        markZ[c] = z;
        if (near[c] == c) return;
        int reach = (int) RIM + 2;
        for (int v = Math.max(0, j - reach); v <= Math.min(N - 1, j + reach); v++) {
            for (int u = Math.max(0, i - reach); u <= Math.min(N - 1, i + reach); u++) {
                int o = near[v * N + u], du = o % N - u, dv = o / N - v;
                if (o < 0 || (u - i) * (u - i) + (v - j) * (v - j) < du * du + dv * dv) near[v * N + u] = c;
            }
        }
    }

    private int cell(double x, double z) {
        return Math.max(0, Math.min(N - 1, (int) Math.floor(z) - oz)) * N + Math.max(0, Math.min(N - 1, (int) Math.floor(x) - ox));
    }

    /** What the paths' parting and coming together make of the waves, summed and counted on the {@link #M} grid. */
    private float[] spread = new float[M * M], spreads = new float[M * M];

    private static int clampCell(double c) {
        return (int) Math.max(0, Math.min(M - 1, c));
    }

    private int cellAt(double x, double z) {
        return clampCell((z - oz) / CELL) * M + clampCell((x - ox) / CELL);
    }

    /** The waves' heights: refraction averaged over some blocks, so that paths beside each other tell the same. */
    private void heights() {
        for (int pass = 0; pass < 2; pass++) {
            spread = around(spread, 2);
            spreads = around(spreads, 2);
        }
        for (List<Ray> chain : chains) {
            for (Ray r : chain) {
                // waves that run past a shore hardly break on it
                int out = Math.max(1, r.shore - 14), in = Math.min(r.shore, out + 2);
                double nx = r.x[r.shore] - r.x[r.shore - 3], nz = r.z[r.shore] - r.z[r.shore - 3], tx = r.x[in] - r.x[out - 1], tz = r.z[in] - r.z[out - 1];
                double face = (nx * tx + nz * tz) / Math.max(1e-6, Math.hypot(nx, nz) * Math.hypot(tx, tz)), on = 0.25 + 0.75 * SurfMesh.smooth01((face - 0.1) / 0.6);
                float load = 0;
                for (int k = 0; k <= r.shore; k++) {
                    int c = cellAt(r.x[k], r.z[k]);
                    double kr = spreads[c] > 0 ? spread[c] / spreads[c] : 1;
                    r.gain[k] *= (float) (kr * (1 + (on - 1) * SurfMesh.smooth01((k - r.shore + 16) / 12.0)));
                    load = Math.max(load, r.gain[k] / (0.82f * Math.max(0.05f, r.depth[k])));
                    r.load[k] = load;
                }
                for (int k = r.shore + 1; k < r.n; k++) {
                    r.gain[k] = r.gain[r.shore];
                    r.load[k] = 1e6f;
                }
            }
        }
        spread = spreads = null;
    }

    /** Sums over a square of radius n on the {@link #M} grid. */
    private static float[] around(float[] a, int n) {
        float[] t = new float[a.length], o = new float[a.length];
        for (int j = 0; j < M; j++) {
            for (int i = 0; i < M; i++) for (int q = Math.max(0, i - n); q <= Math.min(M - 1, i + n); q++) t[j * M + i] += a[j * M + q];
        }
        for (int j = 0; j < M; j++) {
            for (int q = Math.max(0, j - n); q <= Math.min(M - 1, j + n); q++) for (int i = 0; i < M; i++) o[j * M + i] += t[q * M + i];
        }
        return o;
    }

    /** Moves all travel times by dt (s). */
    public void rebase(double dt) {
        for (List<Ray> chain : chains) for (Ray r : chain) for (int k = 0; k < r.n; k++) r.time[k] += (float) dt;
    }

    /**
     * Carries on from the field before: the crests stay where they are at the shore line. The common part of the difference
     * goes into the travel times, what is left of each path's into its {@link Ray#timeShift}, which dies away.
     */
    public void follow(SurfField before) {
        java.util.HashMap<Long, Ray> old = new java.util.HashMap<>();
        if (before != null) {
            // (the crests' ups and downs stay with them when the sea turns)
            crest = before.along(midX, midZ);
            for (List<Ray> chain : before.chains) for (Ray r : chain) old.put(cell(r, 0, 0), r);
        }
        List<Double> diff = new ArrayList<>();
        List<Ray> met = new ArrayList<>();
        // the places along the shore are counted on from the old ones: the patterns drawn by them stay put
        for (List<Ray> chain : chains) {
            List<Double> by = new ArrayList<>();
            for (Ray r : chain) {
                Ray o = old.get(cell(r, 0, 0));
                if (o != null) by.add(o.along - r.along);
            }
            if (by.isEmpty()) continue;
            java.util.Collections.sort(by);
            double shift = by.get(by.size() / 2);
            for (Ray r : chain) r.along += shift;
        }
        double first = Double.MAX_VALUE;
        for (List<Ray> chain : chains) {
            for (Ray r : chain) {
                first = Math.min(first, r.time[0]);
                Ray o = null;
                for (int d = 0; d < 9 && o == null; d++) o = old.get(cell(r, d % 3 - 1, d / 3 - 1));
                if (o == null) continue;
                diff.add((double) (o.time[o.shore] + o.timeShift - r.time[r.shore]));
                met.add(r);
            }
        }
        if (diff.isEmpty()) {
            if (first < Double.MAX_VALUE) rebase(-first);
            return;
        }
        List<Double> sorted = new ArrayList<>(diff);
        java.util.Collections.sort(sorted);
        double mid = sorted.get(sorted.size() / 2);
        rebase(mid);
        for (int i = 0; i < met.size(); i++) met.get(i).timeShift = (float) (diff.get(i) - mid);
        // paths without one before take their neighbours' shift
        for (List<Ray> chain : chains) {
            for (int pass = 0; pass < 3; pass++) {
                float[] t = new float[chain.size()];
                for (int j = 0; j < t.length; j++) {
                    t[j] = 0.5f * chain.get(j).timeShift + 0.25f * (chain.get(Math.max(0, j - 1)).timeShift + chain.get(Math.min(t.length - 1, j + 1)).timeShift);
                }
                for (int j = 0; j < t.length; j++) chain.get(j).timeShift = t[j];
            }
        }
    }

    private static long cell(Ray r, int dx, int dz) {
        return (long) ((int) Math.floor(r.x[r.shore] / 2) + dx) << 32 | ((int) Math.floor(r.z[r.shore] / 2) + dz) & 0xffffffffL;
    }

    /** The place along the crests of the open sea (blocks), turned about the middle of the field, not about the world's. */
    double along(double x, double z) {
        return crest + (z - midZ) * Math.cos(sea.dir) - (x - midX) * Math.sin(sea.dir);
    }

    /** The way the waves run onto the shore nearest to (x, z), in degrees from east towards south; NaN without one. */
    double shoreward(double x, double z) {
        double best = Double.MAX_VALUE, way = Double.NaN;
        for (List<Ray> chain : chains) {
            for (Ray r : chain) {
                double away = Math.hypot(r.x[r.shore] - x, r.z[r.shore] - z);
                if (away >= best) continue;
                best = away;
                way = Math.toDegrees(Math.atan2(r.dz[r.shore], r.dx[r.shore]));
            }
        }
        return way;
    }

    /** First and last travel time over all paths (s), with their shifts. */
    public double[] span() {
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (List<Ray> chain : chains) {
            for (Ray r : chain) {
                lo = Math.min(lo, r.time[0] + r.timeShift);
                hi = Math.max(hi, r.time[r.shore] + r.timeShift);
            }
        }
        return new double[]{lo, hi};
    }

    /**
     * The Iribarren number of a wave of height {@code hb} breaking at sample k of a path. The slope is between that of the
     * profile the waves feel, which is a steep beach's everywhere (tubes need one), and the ground's own out to beyond the
     * breakers, as beaches have bars steeper than themselves: so waves plunge on steep shores and in long swell, and spill on
     * flat ones and in a short wind sea.
     */
    public double iribarren(Ray r, int k, double hb) {
        int a = Math.max(0, k - 6), b = Math.min(r.shore, k + 6);
        double slope = Math.max(0.005, (r.depth[a] - r.depth[b]) / Math.max(1, b - a));
        // (the ground from the shore to beyond the breakers; its first block stands half a step under the water)
        a = Math.max(2, Math.min(r.shore - 45, k - 10));
        double own = (-level(r, a) - 0.39) / Math.max(1, r.shore - a);
        if (!Double.isNaN(own)) slope = Math.sqrt(slope * Math.max(0.004, Math.min(0.5, own)));
        double l0 = 2 * Math.PI * sea.g / (omega * omega);
        return slope / Math.sqrt(Math.max(hb, 0.05) / l0);
    }

    /** The ground round sample k of a path (blocks), without its single steps. */
    private static double level(Ray r, int k) {
        double sum = 0;
        for (int i = -2; i <= 2; i++) sum += r.ground[Math.max(0, Math.min(r.n - 1, k + i))];
        return sum / 5;
    }
}
