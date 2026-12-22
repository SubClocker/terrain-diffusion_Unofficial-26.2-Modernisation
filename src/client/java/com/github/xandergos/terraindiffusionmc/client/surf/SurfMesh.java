package com.github.xandergos.terraindiffusionmc.client.surf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The surface of the surf zone at one moment: from the open sea over each wave, standing up, breaking and running in as a
 * bore, to the swash on the sand, as one sheet of quads per stretch of shore, with foam and spray. Pure Java; the renderer
 * ({@link SurfRenderer}) uploads it. The sheet lies a finger over the still water's surface and hides it.
 *
 * <ul>
 *   <li>Each crest is where the travel time along a path equals the time since the wave passed the reference line.
 *       Offshore it is a solitary wave of its height and depth ({@code sech^2}, {@code kappa = (3 H / 4 h^3)^(1/2)}: long flat
 *       troughs, peaked crests); as it nears the place where it breaks it takes the simulated shapes of
 *       {@link BreakerTable}. A wave breaks at another place on each path, so it peels along its crest.</li>
 *   <li>The Iribarren number of the breaking wave decides how far it throws its lip: spilling under 0.3, a full tube
 *       from 0.5 up.</li>
 *   <li>The bore's height falls towards 0.42 of the depth. At the shore line its front climbs the beach
 *       ballistically (Shen and Meyer 1963: {@code x = u0 t - g beta t^2 / 2}), to Stockdon et al.'s (2006) run-up height, and
 *       runs back, leaving a wet film and lines of foam.</li>
 *   <li>Foam stays where a wave broke and thins out in some seconds; the water it leaves is full of bubbles
 *       (paler, greener) for longer.</li>
 *   <li>On rocks and walls the water shoots up, and a part of each wave runs back out.</li>
 * </ul>
 */
public final class SurfMesh {
    private static final int P = BreakerTable.POINTS, K = 5, LAND = SurfField.LAND;
    /** Height of the sheet over the still water (blocks). */
    static final float LIFT = 0.025f;
    /** Floats per vertex: x, y, z (from the origin), foam, aeration, thickness (blocks), kind, u, v, nx, ny, nz. */
    public static final int STRIDE = 12;
    /** {@code kind} of a river's surface: u and v are its flow. */
    static final float RIVER = 2f;
    /** The speed of the froth at the top of its range of {@code kind} (blocks/s); the shaders know it too. */
    static final float FROTH = 8f;
    /**
     * {@code kind}: 0 the plain sea's waves show in full .. 0.5 only its ripples do (the sheet's own waves carry the rest),
     * from there to 0.98 the froth moves along with the wave, at {@link #FROTH} blocks/s at the top; 1 spray.
     */
    public static final int X = 0, Y = 1, Z = 2, FOAM = 3, AIR = 4, THICK = 5, KIND = 6, U = 7, V = 8, NX = 9, NY = 10, NZ = 11;

    public float[] vertices = new float[1 << 16];
    public int[] indices = new int[1 << 17];
    public int vertexCount, indexCount;
    /** The origin the vertices are relative to (whole blocks). */
    public double originX, originY, originZ;

    /** A wave that has just come down: for the sounds and the spray. */
    public record Impact(double x, double z, float height, boolean plunging, boolean rock) {
    }

    public final List<Impact> impacts = new ArrayList<>();

    /** How one wave goes along the paths of one chain. */
    private static final class Front {
        /** Offshore height, breaking height (blocks), travel time to the breaking point, depth there, plunge 0..1; per path. */
        final float[] h0, hb, tb, db, plunge;
        /** Seconds from the vertical face to the lip's touching the water. */
        final float[] touch;
        /** How quickly its foam goes: high waves stir bubbles down that come up for longer. */
        final float[] quick;
        final boolean[] hit;

        Front(int n) {
            h0 = new float[n];
            hb = new float[n];
            tb = new float[n];
            touch = new float[n];
            quick = new float[n];
            db = new float[n];
            plunge = new float[n];
            hit = new boolean[n];
        }
    }

    private SurfField field;
    private final List<Map<Long, Front>> fronts = new ArrayList<>();
    private final BreakerTable table = BreakerTable.get();
    private final float[] fx = new float[P], fy = new float[P];
    private double last = Double.NaN;
    private final Random random = new Random(41);

    // spray: position, velocity (blocks, blocks/s), age, life, size
    private static final int SPRAY = 1400;
    private final double[] sx = new double[SPRAY], sy = new double[SPRAY], sz = new double[SPRAY];
    private final float[] svx = new float[SPRAY], svy = new float[SPRAY], svz = new float[SPRAY], sAge = new float[SPRAY], sLife = new float[SPRAY], sSize = new float[SPRAY];
    private int sprayNext;
    /** Wind over the water (blocks/s) that carries the spray. */
    public float windX, windZ;
    private double eyeX, eyeZ;
    public float surfaceY;

    public void setField(SurfField f) {
        field = f;
        fronts.clear();
        for (int i = 0; f != null && i < f.chains.size(); i++) fronts.add(new HashMap<>());
    }

    public SurfField field() {
        return field;
    }

    private Front front(int chain, List<SurfField.Ray> rays, SurfTrain.Wave w) {
        Front f = fronts.get(chain).get(w.id);
        if (f != null) return f;
        int n = rays.size();
        f = new Front(n);
        double g = field.sea.g();
        for (int j = 0; j < n; j++) {
            SurfField.Ray r = rays.get(j);
            // crests are short: higher here, lower there along each, another way for every wave
            double x = r.x[r.shore], z = r.z[r.shore];
            double var = 1 + 0.30 * SurfField.noise(x / 26 + w.id * 7.31, z / 26 - w.id * 3.7, 11) + 0.12 * SurfField.noise(x / 9 + w.id * 1.7, z / 9 + w.id * 5.1, 12);
            float h0 = (float) (w.height * var * r.edge);
            f.h0[j] = h0;
            int k = 0;
            while (k < r.shore && r.load[k] * h0 < 1f) k++;
            f.hb[j] = Math.max(0.02f, h0 * r.gain[k]);
            f.tb[j] = r.time[k];
            f.db[j] = Math.max(0.1f, r.depth[k]);
            double xi = field.iribarren(r, k, f.hb[j]);
            double pl = (xi - 0.27) / 0.2;
            f.plunge[j] = (float) (h0 < 0.12 ? 0 : Math.max(0, Math.min(1, pl)));
        }
        // the breaking runs along the crest without jumps
        smooth(f.tb, 3);
        smooth(f.hb, 2);
        smooth(f.plunge, 3);
        smooth(f.db, 2);
        for (int j = 0; j < n; j++) {
            f.touch[j] = (float) (table.touch * Math.sqrt(f.hb[j] / g));
            f.quick[j] = 1 / Math.max(0.8f, Math.min(2.2f, 0.4f + 0.5f * f.hb[j]));
        }
        fronts.get(chain).put(w.id, f);
        return f;
    }

    private static void smooth(float[] a, int passes) {
        for (int p = 0; p < passes; p++) {
            float before = a[0];
            for (int i = 0; i < a.length; i++) {
                float next = a[Math.min(a.length - 1, i + 1)], v = 0.25f * before + 0.5f * a[i] + 0.25f * next;
                before = a[i];
                a[i] = v;
            }
        }
    }

    /** The place (samples from the start) a path's crest is at after travelling for time tt: below 0 not there yet, past n - 1 gone. */
    private static double place(SurfField.Ray r, double tt) {
        float[] t = r.time;
        tt -= r.timeShift;
        if (tt <= t[0]) return (tt - t[0]) * 5.0;
        int lo = 0, hi = r.n - 1;
        if (tt >= t[hi]) return hi + (tt - t[hi]) * 2.0;
        while (hi - lo > 1) {
            int m = (lo + hi) >>> 1;
            if (t[m] <= tt) lo = m;
            else hi = m;
        }
        return lo + (tt - t[lo]) / Math.max(1e-4, t[hi] - t[lo]);
    }

    /** The height of a wave at a stage of its breaking and a depth (blocks). */
    private float height(Front f, int j, SurfField.Ray r, double s, double p, double tb) {
        int k = (int) Math.max(0, Math.min(r.shore, s));
        float h;
        if (p <= 0) {
            h = Math.min(f.h0[j] * r.gain[k], f.hb[j] * 1.1f);
        } else {
            // the bore, falling towards the stable 0.42 of the depth
            float stable = Math.min(f.hb[j], 0.42f * r.depth[k] + 0.12f * f.hb[j]);
            double gone = p * table.touch * Math.sqrt(f.hb[j] / field.sea.g());   // seconds since the face stood
            float keep = (float) Math.exp(-Math.max(0, gone - 1.2 * Math.sqrt(f.hb[j])) / (2.2 * Math.sqrt(Math.max(0.2, f.hb[j]))));
            h = stable + (f.hb[j] - stable) * keep;
        }
        double in = Math.min(1, Math.max(0, s / 20));
        return (float) (h * in * in * (3 - 2 * in));
    }

    // --- building -------------------------------------------------------------------------------

    /** Paths of a chain used now, by distance. */
    private int[] use = new int[512];

    /**
     * @param t     the waves' clock (s)
     * @param foam  0 without foam (the setting)
     * @param radius how far the surf is drawn (blocks)
     */
    public void build(SurfTrain train, double t, double ex, double ey, double ez, float stillY, double radius, boolean foam) {
        vertexCount = indexCount = 0;
        impacts.clear();
        surfaceY = stillY;
        eyeX = ex;
        eyeZ = ez;
        originX = Math.floor(ex);
        originY = Math.floor(ey);
        originZ = Math.floor(ez);
        double dt = Double.isNaN(last) ? 0 : Math.max(0, Math.min(0.1, t - last));
        last = t;
        if (field == null) return;
        // what a new field moved the crests by is made up for slowly
        for (List<SurfField.Ray> rays : field.chains) {
            for (SurfField.Ray r : rays) r.timeShift -= (float) (Math.signum(r.timeShift) * Math.min(Math.abs(r.timeShift), dt * Math.min(0.2, 0.03 + Math.abs(r.timeShift) / 12)));
        }
        List<SurfTrain.Wave> waves = new ArrayList<>();
        for (SurfTrain.Wave w : train.waves()) waves.add(w);
        for (int c = 0; c < field.chains.size(); c++) {
            List<SurfField.Ray> rays = field.chains.get(c);
            fronts.get(c).keySet().removeIf(id -> waves.isEmpty() || id < waves.get(0).id);
            chain(c, rays, waves, t, dt, ex, ez, radius, foam);
        }
        spray(dt, ex, ey, ez);
    }

    private void chain(int c, List<SurfField.Ray> rays, List<SurfTrain.Wave> waves, double t, double dt, double ex, double ez, double radius, boolean foam) {
        // the paths near the viewer, thinner further out
        int m = 0;
        if (use.length < rays.size()) use = new int[rays.size()];
        int prevGap = -1;
        List<int[]> runs = new ArrayList<>();
        int start = 0;
        for (int j = 0; j < rays.size(); j++) {
            SurfField.Ray r = rays.get(j);
            double d = nearest(r, ex, ez);
            if (d > radius) {
                if (m > start) runs.add(new int[]{start, m});
                start = m;
                continue;
            }
            int step = d < 40 ? 1 : d < 75 ? 2 : 3;
            if (step > 1 && j % step != 0 && m > start && j - use[m - 1] < step) continue;
            use[m++] = j;
        }
        if (m > start) runs.add(new int[]{start, m});
        for (int[] run : runs) if (run[1] - run[0] >= 4) sheet(c, rays, run[0], run[1], waves, t, dt, ex, ez, radius, foam);
    }

    private static double nearest(SurfField.Ray r, double x, double z) {
        double best = 1e18;
        for (int k = 0; k < r.n; k += 8) best = Math.min(best, (r.x[k] - x) * (r.x[k] - x) + (r.z[k] - z) * (r.z[k] - z));
        return Math.sqrt(best);
    }

    private void sheet(int c, List<SurfField.Ray> rays, int a, int b, List<SurfTrain.Wave> all, double t, double dt, double ex, double ez,
                       double radius, boolean foam) {
        // the waves on any of these paths now
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (int i = a; i < b; i++) {
            SurfField.Ray r = rays.get(use[i]);
            lo = Math.min(lo, r.time[0] + r.timeShift);
            hi = Math.max(hi, r.time[r.shore] + r.timeShift);
        }
        List<SurfTrain.Wave> on = new ArrayList<>(), past = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0; i--) {
            SurfTrain.Wave w = all.get(i);
            double tt = t - w.time;
            if (tt >= lo - 1 && tt <= hi + 2.5) on.add(w);   // from the sea inwards: the latest first
            if (tt >= lo && tt < hi + 24) past.add(w);
        }
        int cols = 1 + on.size() * (K + P) + K + LAND + 1, rows = b - a;
        need(cols * rows, (cols - 1) * (rows - 1) * 6);
        int first = vertexCount;
        Front[] fs = new Front[on.size()], ps = new Front[past.size()];
        for (int i = 0; i < fs.length; i++) fs[i] = front(c, rays, on.get(i));
        for (int i = 0; i < ps.length; i++) ps[i] = front(c, rays, past.get(i));
        double[] at = new double[on.size()];
        for (int row = 0; row < rows; row++) {
            int j = use[a + row];
            SurfField.Ray r = rays.get(j);
            double fadeFar = 1 - smooth01((Math.hypot(r.x[r.shore] - ex, r.z[r.shore] - ez) - radius * 0.8) / (radius * 0.2));
            double fade = Math.min(1, Math.min(row, rows - 1 - row) / 3.0) * fadeFar;
            int col = 0;
            for (int i = 0; i < at.length; i++) at[i] = place(r, t - on.get(i).time);
            put(first, row, cols, col++, r, 0, -0.04f, 0, 0, 4f, 0, past, ps, j, t, foam);
            double from = 0;
            for (int i = 0; i < on.size(); i++) {
                double s = Math.max(0, Math.min(r.shore, at[i]));
                // room up to half way to the waves before and after
                double back = i == 0 ? 0 : 0.5 * (Math.max(0, Math.min(r.shore, at[i - 1])) + s);
                double ahead = i + 1 < at.length ? 0.5 * (s + Math.max(0, Math.min(r.shore, at[i + 1]))) : r.shore;
                Front f = fs[i];
                SurfTrain.Wave w = on.get(i);
                double tb = f.touch[j];
                double p = (t - w.time - r.timeShift - f.tb[j]) / tb;
                boolean here = at[i] > 0 && at[i] < r.shore + 1.5;
                float h = here ? (float) (height(f, j, r, at[i], p, tb) * fade) : 0f;
                // (on sand it ends as swash, at a wall it stands until the reflected wave has taken over)
                h *= (float) (1 - smooth01(r.cliff ? (at[i] - r.shore) / 0.9 : (at[i] - r.shore + 2.5) / 3.5));
                shape(p, f.plunge[j], h, r.depth[(int) s]);
                float speed = (float) Math.sqrt(field.sea.g() * (r.depth[(int) s] + h));
                double rear = Math.max(back, Math.min(ahead, s + fx[0])), frontS = Math.max(rear, Math.min(ahead, s + fx[P - 1]));
                for (int k = 1; k <= K; k++) trough(first, row, cols, col++, r, from + (rear - from) * k / (K + 1.0), past, ps, j, t, foam, h > 0.05f || at[i] > 0 ? 1 : 0);
                for (int q = 0; q < P; q++) {
                    double sq = Math.max(back, Math.min(ahead, s + fx[q]));
                    float yq = fy[q] * h;
                    // (its ends run out to nothing half way to the waves before and after)
                    if (back > 0) yq *= (float) smooth01((sq - back) / (0.4 * (s - back) + 1e-3));
                    if (i + 1 < at.length) yq *= (float) smooth01((ahead - sq) / (0.4 * (ahead - s) + 1e-3));
                    float thick = 4f, white = 0, air = 0, kind = 0.5f * Math.min(1f, h / 0.25f);
                    boolean lip = q >= BreakerTable.REAR - 1 && q < P - BreakerTable.FACE;
                    if (lip) {
                        // how much water there is behind the surface: the lip runs out to a thin edge
                        int e = q - BreakerTable.REAR + 1;
                        float th = e <= BreakerTable.TOP ? 0.6f - 0.56f * e / BreakerTable.TOP : 0.04f + 0.4f * (e - BreakerTable.TOP) / BreakerTable.UNDER;
                        thick = (float) (4 + (h * th - 4) * smooth01((p + 0.35) / 0.5) * f.plunge[j]);
                    } else if (q >= P - BreakerTable.FACE) {
                        // (the light in the face comes a long way through the wave)
                        thick = (float) (4 + (0.6 + h * (0.7 + 0.5 * (q - P + BreakerTable.FACE)) - 4) * smooth01((p + 0.35) / 0.5));
                    }
                    if (foam && h > 0.04f) {
                        white = roller(p, f.plunge[j], q);
                        air = (float) smooth01((p - 0.6) / 1.2);
                        // the roller goes with the wave; behind it the foam stays where it is
                        if (h > 0.25f) kind += (float) (0.48 * Math.min(1, speed / FROTH) * smooth01((white - 0.5) / 0.4) * smooth01((q - 0.35 * BreakerTable.REAR) / (0.5 * BreakerTable.REAR)));
                        // the roller is a heap of tumbling lumps, not a ramp
                        double rough = h * 0.26 * smooth01((p - 0.7) / 0.6) * smooth01((white - 0.55) / 0.4) * Math.min(1, 4 * fy[q]);
                        if (rough > 0.01) {
                            double lu = r.along / (0.35 + 0.65 * h), lq = 0.8 * q - 1.6 * t / Math.sqrt(0.3 + h);
                            double n1 = SurfField.noise(lu * 0.75 + w.id * 5.7, lq, 21), n2 = SurfField.noise(lu * 1.9 + w.id * 3.1, 2.1 * lq + 7, 22);
                            yq += (float) (rough * (0.35 + n1 + 0.55 * n2));
                            sq = Math.max(back, Math.min(ahead, sq + rough * (0.9 * n2 + 0.5 * n1)));
                        }
                    }
                    put(first, row, cols, col++, r, sq, yq, white, air, Math.max(0.15f, Math.min(4f, thick)), kind, past, ps, j, t, foam);
                }
                from = frontS;
                // coming down
                if (here && dt > 0 && h > 0.25f && f.h0[j] > 0) impact(r, f, j, at[i], p, dt / tb, h, t);
            }
            for (int k = 1; k <= K; k++) trough(first, row, cols, col++, r, from + (r.shore - from) * k / (double) K, past, ps, j, t, foam, 1);
            swash(first, row, cols, col, r, past, ps, j, t, fade, foam);
        }
        vertexCount += cols * rows;
        // seen from the shore, what lies behind (the face) comes before what stands in front of it (the lip)
        for (int row = 0; row + 1 < rows; row++) {
            for (int col = cols - 2; col >= 0; col--) {
                int v0 = first + row * cols + col, v1 = v0 + 1, v2 = v0 + cols, v3 = v2 + 1;
                if (flat(v0, v1, v2, v3)) continue;
                indices[indexCount++] = v0;
                indices[indexCount++] = v1;
                indices[indexCount++] = v3;
                indices[indexCount++] = v0;
                indices[indexCount++] = v3;
                indices[indexCount++] = v2;
            }
        }
        normals(first, cols, rows);
    }

    /** A quad without a face (points that have run together at the ends of a path). */
    private boolean flat(int a, int b, int c, int d) {
        float[] v = vertices;
        a *= STRIDE;
        b *= STRIDE;
        c *= STRIDE;
        d *= STRIDE;
        return Math.abs(v[a] - v[b]) + Math.abs(v[a + 1] - v[b + 1]) + Math.abs(v[a + 2] - v[b + 2]) < 2e-3f
                && Math.abs(v[c] - v[d]) + Math.abs(v[c + 1] - v[d + 1]) + Math.abs(v[c + 2] - v[d + 2]) < 2e-3f;
    }

    /** The wave's points: along the path (blocks from the crest) and over the trough (of its height), into fx and fy. */
    private void shape(double p, double plunge, float h, float depth) {
        double p0 = table.firstStage();
        table.sample(Math.max(p, p0), plunge, fx, fy);
        for (int i = 0; i < P; i++) fx[i] *= Math.max(h, 0.05f);
        double old = 1 - smooth01((p - p0 + 2.5) / 2.8);
        if (old > 0) {
            double hh = Math.max(h, 0.05), d = Math.max(depth, hh), len = Math.sqrt(field.sea.g() * d) * field.sea.tp();
            double kappa = Math.max(Math.sqrt(0.75 * hh / (d * d * d)), 6.5 / len);
            for (int i = 0; i < P; i++) {
                double yy = Math.max(0.004, Math.min(0.9999, table.firstY(i)));
                double xx = Math.log(1 / Math.sqrt(yy) + Math.sqrt(1 / yy - 1)) / kappa;
                if (i < BreakerTable.REAR) xx = -xx;
                fx[i] += (float) ((xx - fx[i]) * old);
                fy[i] += (float) ((yy - fy[i]) * old);
            }
        }
    }

    /** Foam on the wave itself: the lip's edge as it throws, all of the front after it has come down. */
    private static float roller(double p, double plunge, int q) {
        float front = q >= BreakerTable.REAR - 2 ? 1f : (float) Math.pow(Math.max(0, (q - 2) / (double) BreakerTable.REAR), 2);
        double after = smooth01((p - 1.0) / 0.35);
        // spilling: white water starts at the crest and slides down the face
        double spill = (1 - plunge) * smooth01((p + 0.3) / 0.6) * (q >= BreakerTable.REAR - 1
                ? smooth01(1.6 * (p + 0.4) - (q - BreakerTable.REAR) / (double) (P - BreakerTable.REAR)) : front);
        double edge = q >= BreakerTable.REAR + 3 && q <= BreakerTable.REAR + BreakerTable.TOP ? 0.55 * smooth01((p - 0.1) / 0.5) : 0;
        return (float) Math.max(Math.max(after * front, spill), edge);
    }

    private void trough(int first, int row, int cols, int col, SurfField.Ray r, double s, List<SurfTrain.Wave> past, Front[] ps, int j, double t,
                        boolean foam, float in) {
        put(first, row, cols, col, r, s, 0f, 0f, 0f, 4f, in * 0.35f, past, ps, j, t, foam);
    }

    /** Foam and air bubbles a broken wave leaves, by the seconds since it passed (32 steps each). */
    private static final float[] LEFT_FOAM = new float[26 * 32 + 2], LEFT_AIR = new float[26 * 32 + 2];

    static {
        for (int i = 0; i < LEFT_FOAM.length; i++) {
            LEFT_FOAM[i] = (float) (0.72 * Math.exp(-i / 32.0 / 1.3) + 0.42 * Math.exp(-i / 32.0 / 9));
            LEFT_AIR[i] = (float) Math.exp(-i / 32.0 / 7);
        }
    }

    /** Writes a vertex; adds the foam the waves before have left there. */
    private void put(int first, int row, int cols, int col, SurfField.Ray r, double s, float y, float white, float air, float thick, float kind,
                     List<SurfTrain.Wave> past, Front[] ps, int j, double t, boolean foam) {
        s = Math.max(0, Math.min(r.n - 1.001, s));
        int k = (int) s;
        float f = (float) (s - k);
        double x = r.x[k] + (r.x[k + 1] - r.x[k]) * f, z = r.z[k] + (r.z[k + 1] - r.z[k]) * f;
        float time = r.time[k] + (r.time[k + 1] - r.time[k]) * f + r.timeShift;
        if (foam) {
            for (int i = 0; i < ps.length; i++) {
                double age = t - past.get(i).time - time;
                if (age < -0.3) continue;
                if (age > 26) break;
                double tb = ps[i].touch[j], broke = smooth01((time - r.timeShift - ps[i].tb[j] - 0.7 * tb) / (0.6 * tb));
                if (broke <= 0) continue;
                broke *= Math.min(1f, ps[i].hb[j] / 0.8f);
                int o = Math.min(LEFT_FOAM.length - 1, (int) (Math.max(0, age) * 32 * ps[i].quick[j]));
                white = Math.max(white, Math.min(1f, (float) broke * LEFT_FOAM[o]));
                air = Math.max(air, (float) broke * LEFT_AIR[o]);
            }
        }
        // where waves break the water is never clear: sand and bubbles
        air = Math.max(air, (float) (0.38 * smooth01((r.load[k] * field.sea.hs() - 0.75) / 0.5)));
        // the part of each wave that a rock face throws back
        if (r.cliff && y >= 0) {
            for (int i = 0; i < ps.length && i < 3; i++) {
                double home = r.time[r.shore] + r.timeShift, back = home - (t - past.get(i).time - home);
                if (back > home || back < r.time[0]) continue;
                double sr = place(r, back), d = (s - sr) / 3.0, sc = 1 / Math.cosh(Math.min(20, Math.abs(d)));
                y += (float) (0.45 * ps[i].h0[j] * smooth01((home - back) / 0.45) * sc * sc * Math.exp(-(r.shore - sr) / 22));
                // what was thrown up comes down white in front of the wall
                double off = r.shore - s, down = t - past.get(i).time - home - 0.25 - off / 6;
                if (foam && down > 0 && off < 24) {
                    int o = Math.min(LEFT_FOAM.length - 1, (int) (down * 32 * ps[i].quick[j]));
                    double most = Math.min(1, ps[i].h0[j] / 0.9) * Math.exp(-off * off / Math.pow(2 + 3 * ps[i].h0[j], 2)) * smooth01(down / 0.4);
                    white = Math.max(white, Math.min(1f, (float) most * LEFT_FOAM[o]));
                    air = Math.max(air, (float) most * LEFT_AIR[o]);
                }
            }
        }
        int v = (first + row * cols + col) * STRIDE;
        vertices[v + X] = (float) (x - originX);
        vertices[v + Y] = (float) (surfaceY + LIFT + y - originY);
        vertices[v + Z] = (float) (z - originZ);
        vertices[v + FOAM] = white;
        vertices[v + AIR] = air;
        vertices[v + THICK] = thick;
        vertices[v + KIND] = kind;
        vertices[v + U] = (float) r.along;
        // (the way over the surface, for the foam's pattern: ahead and down the front)
        vertices[v + V] = (float) (s - y);
    }

    /** The water on the sand: the front's run up and back, the film it leaves. */
    private void swash(int first, int row, int cols, int col, SurfField.Ray r, List<SurfTrain.Wave> past, Front[] ps, int j, double t, double fade, boolean foam) {
        double g = field.sea.g(), reach = 0, film = 0, thick0 = 0, edgeFoam = 0, h1 = 0;
        double home = r.time[r.shore] + r.timeShift;
        double l0 = g * field.sea.tp() * field.sea.tp() / (2 * Math.PI);
        for (int i = 0; i < ps.length; i++) {
            double age = t - past.get(i).time - home;
            if (age < 0) continue;
            double h0 = Math.max(0.02, ps[i].h0[j]), b = r.beach;
            // Stockdon et al. (2006): run-up of the higher waves, scaled to this one's height
            double run = 1.1 * (0.35 * b * Math.sqrt(h0 * l0) + 0.5 * Math.sqrt(h0 * l0 * (0.563 * b * b + 0.004)));
            // the front runs up in tongues, others with every wave
            run *= 1 + 0.26 * SurfField.noise(r.along / 6.5 + past.get(i).id * 2.71, past.get(i).id * 1.37, 31)
                    + 0.10 * SurfField.noise(r.along / 1.9 + past.get(i).id * 4.1, past.get(i).id * 0.77, 32);
            run = Math.min(run, 1.4 * h0 + 0.1) * fade;
            double u0 = Math.sqrt(2 * g * run), top = u0 / (g * b);   // time to the highest point
            double x = u0 * age - 0.5 * g * b * age * age;
            double most = age < top ? x : run / b;
            most *= 1 - 0.75 * smooth01((age - top) / 18);
            film = Math.max(film, most);
            if (x > reach) {
                reach = x;
                h1 = h0;
                thick0 = 0.28 * Math.min(1, h0) * Math.max(0, 1 - 0.45 * age / Math.max(top, 0.1));
                edgeFoam = age < top ? 1 : Math.max(0.25, 1 - (age - top) / 4);
            }
        }
        reach = Math.min(reach, LAND - 1);
        film = Math.min(film, LAND - 1);
        // no further than the ground lets it: a step higher than the water that comes ends it
        float level = 0.35f;
        for (int k = 0; k <= LAND; k++) {
            double s = Math.min(k, film), sr = r.shore + s;
            int q = (int) Math.min(r.n - 1, Math.round(sr));
            float ground = Math.max(0f, Math.max(r.ground[q], r.ground[Math.max(0, q - 1)]));
            // (up to a low step of the sand already in front of it, else a strip of it would stay dry)
            if (k == 0 && film > 0.3 && q + 1 < r.n && r.ground[q + 1] < 0.35f) ground = Math.max(ground, r.ground[q + 1]);
            float climb = (float) (level + reach * r.beach * 1.2);
            float y, white = 0;
            float d = reach > 0.01 ? (float) Math.max(0, 1 - s / reach) : 0;
            if (r.cliff || ground > climb + 0.05f) {
                // a wall: the sheet ends at its foot
                y = -0.06f;
                d = 0;
            } else {
                y = ground + 0.012f + (float) (thick0 * Math.pow(d, 0.7));
                double e = (reach - s) / 1.1;
                if (e > -0.2 && s > 0) {
                    white = (float) (edgeFoam * Math.exp(-Math.max(0, e) * 0.55));
                    // (the front carries a roll of foam)
                    y += (float) (0.05 * edgeFoam * Math.min(1, h1) * Math.exp(-(e - 0.4) * (e - 0.4) * 5));
                }
                white = Math.max(white, (float) (0.38 * d));
            }
            if (!foam) white = 0;
            int v = (first + row * cols + col++) * STRIDE;
            double ss = Math.max(0, Math.min(r.n - 1.001, sr));
            int kk = (int) ss;
            float f = (float) (ss - kk);
            vertices[v + X] = (float) (r.x[kk] + (r.x[kk + 1] - r.x[kk]) * f - originX);
            vertices[v + Y] = (float) (surfaceY + (k == 0 ? LIFT : 0) + y - originY);
            vertices[v + Z] = (float) (r.z[kk] + (r.z[kk + 1] - r.z[kk]) * f - originZ);
            vertices[v + FOAM] = white;
            vertices[v + AIR] = (float) (0.5 * d);
            vertices[v + THICK] = 0.02f + (float) (0.28 * thick0 * d);
            vertices[v + KIND] = 0.5f;
            vertices[v + U] = (float) r.along;
            vertices[v + V] = (float) (sr - y);
        }
    }

    private void normals(int first, int cols, int rows) {
        float[] v = vertices;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int o = (first + row * cols + col) * STRIDE;
                // the next points along the path either way that lie apart from this one
                int a = o, b = o;
                for (int k = col - 1; k >= 0 && k >= col - 6; k--) {
                    a = (first + row * cols + k) * STRIDE;
                    if (apart(a, o)) break;
                }
                for (int k = col + 1; k < cols && k <= col + 6; k++) {
                    b = (first + row * cols + k) * STRIDE;
                    if (apart(b, o)) break;
                }
                int c = (first + Math.max(0, row - 1) * cols + col) * STRIDE, d = (first + Math.min(rows - 1, row + 1) * cols + col) * STRIDE;
                float ax = v[b] - v[a], ay = v[b + 1] - v[a + 1], az = v[b + 2] - v[a + 2];
                float bx = v[d] - v[c], by = v[d + 1] - v[c + 1], bz = v[d + 2] - v[c + 2];
                float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
                float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (l < 1e-6f) {
                    nx = 0;
                    ny = 1;
                    nz = 0;
                    l = 1;
                }
                v[o + NX] = nx / l;
                v[o + NY] = ny / l;
                v[o + NZ] = nz / l;
            }
        }
        // the chain runs with the water on its left: which way the cross product points depends on it; the troughs look up
        double up = 0;
        for (int row = 0; row < rows; row++) up += v[(first + row * cols) * STRIDE + NY];
        if (up < 0) {
            for (int i = first; i < first + cols * rows; i++) {
                int o = i * STRIDE;
                v[o + NX] = -v[o + NX];
                v[o + NY] = -v[o + NY];
                v[o + NZ] = -v[o + NZ];
            }
        }
    }

    private boolean apart(int a, int b) {
        float x = vertices[a] - vertices[b], y = vertices[a + 1] - vertices[b + 1], z = vertices[a + 2] - vertices[b + 2];
        return x * x + y * y + z * z > 4e-4f;
    }

    private void need(int v, int i) {
        if ((vertexCount + v) * STRIDE > vertices.length) vertices = java.util.Arrays.copyOf(vertices, Math.max(vertices.length * 2, (vertexCount + v) * STRIDE));
        if (indexCount + i > indices.length) indices = java.util.Arrays.copyOf(indices, Math.max(indices.length * 2, indexCount + i));
    }

    static double smooth01(double v) {
        v = v < 0 ? 0 : Math.min(1, v);
        return v * v * (3 - 2 * v);
    }

    // --- rivers ---------------------------------------------------------------------------------

    /**
     * Adds the running water near the viewer as flat quads that carry its flow and white water: without a shader pack the
     * mod's shader draws the streaks and foam that run with it. Call after {@link #build}.
     */
    void rivers(RiverSurface r, double ex, double ez, int radius) {
        int n = RiverSurface.N, x0 = Math.max(1, (int) ex - radius - r.ox), x1 = Math.min(n - 1, (int) ex + radius - r.ox);
        int z0 = Math.max(1, (int) ez - radius - r.oz), z1 = Math.min(n - 1, (int) ez + radius - r.oz);
        for (int z = z0; z < z1; z++) {
            for (int x = x0; x < x1; x++) {
                int k = z * n + x, level = r.level[k];
                if (level == Integer.MIN_VALUE) continue;
                double dx = r.ox + x + 0.5 - ex, dz = r.oz + z + 0.5 - ez, d = Math.sqrt(dx * dx + dz * dz);
                if (d > radius) continue;
                float fade = (float) (1 - smooth01((d - 0.7 * radius) / (0.3 * radius)));
                need(4, 6);
                int first = vertexCount;
                float y = (float) (level + SurfManager.SURFACE + 0.008 - originY);
                for (int c = 0; c < 4; c++) {
                    int cx = x + (c == 1 || c == 2 ? 1 : 0), cz = z + (c >= 2 ? 1 : 0), m = 0;
                    // the mean of the running columns round the corner, so that neighbours meet
                    float u = 0, v = 0, w = 0;
                    for (int q = 0; q < 4; q++) {
                        int o = (cz - (q >> 1)) * n + cx - (q & 1);
                        if (r.level[o] != level) continue;
                        u += r.texels[o * 4];
                        v += r.texels[o * 4 + 1];
                        w += Math.max(0, r.texels[o * 4 + 2]);
                        m++;
                    }
                    int o = vertexCount++ * STRIDE;
                    vertices[o + X] = (float) (r.ox + cx - originX);
                    vertices[o + Y] = y;
                    vertices[o + Z] = (float) (r.oz + cz - originZ);
                    vertices[o + FOAM] = w / m;
                    vertices[o + AIR] = fade;
                    vertices[o + THICK] = 1f;
                    vertices[o + KIND] = RIVER;
                    vertices[o + U] = u / m;
                    vertices[o + V] = v / m;
                    vertices[o + NX] = 0f;
                    vertices[o + NY] = 1f;
                    vertices[o + NZ] = 0f;
                }
                int[] order = {0, 1, 2, 0, 2, 3};
                for (int o : order) indices[indexCount++] = first + o;
            }
        }
    }

    // --- spray ----------------------------------------------------------------------------------

    private void impact(SurfField.Ray r, Front f, int j, double s, double p, double dp, float h, double t) {
        int k = (int) Math.max(0, Math.min(r.shore, s));
        double x = r.x[k], z = r.z[k];
        double fall = f.plunge[j], away = Math.hypot(x - eyeX, z - eyeZ);
        double part = away < 40 ? 1 : away < 70 ? 0.5 : 0.25;   // less of it far off
        double c = Math.sqrt(field.sea.g() * (r.depth[k] + h));
        if (p >= 1 && p - dp < 1) {
            impacts.add(new Impact(x, z, h, fall > 0.4, false));
            int n = f.hit[j] ? 0 : (int) (part * fall * (3 + 4 * h) + random.nextDouble());
            for (int i = 0; i < n; i++) {
                double ahead = 1.6 * h + random.nextDouble() * h;
                throwSpray(x + r.dx[k] * ahead, surfaceY + 0.2 * h, z + r.dz[k] * ahead, r.dx[k] * c * (0.6 + 0.6 * random.nextDouble()),
                        Math.sqrt(2 * field.sea.g() * h) * (0.35 + 0.6 * random.nextDouble()), r.dz[k] * c * (0.6 + 0.6 * random.nextDouble()), 0.35f + 0.35f * h);
            }
        } else if (p > 0.3 && p < 4 && !f.hit[j] && random.nextDouble() < 9 * dp * (0.4 + fall) * part) {
            // blown off the lip and out of the roller
            double ahead = p < 1 ? h : 1.8 * h * random.nextDouble();
            throwSpray(x + r.dx[k] * ahead, surfaceY + h * (p < 1 ? 0.95 : 0.5 + 0.4 * random.nextDouble()), z + r.dz[k] * ahead, r.dx[k] * c * 0.8,
                    Math.sqrt(2 * field.sea.g() * h) * 0.40 * random.nextDouble(), r.dz[k] * c * 0.8, 0.18f + 0.16f * h);
        }
        if (r.cliff && s >= r.shore - 1.2 && !f.hit[j]) {
            f.hit[j] = true;
            impacts.add(new Impact(x, z, Math.max(h, 0.6f * f.h0[j]), true, true));
            double up = Math.sqrt(2 * field.sea.g() * 2.6 * Math.max(0.3, f.h0[j]));
            // (off the wall and against the wind that would blow it into the rock)
            double wind = Math.max(0, windX * r.dx[k] + windZ * r.dz[k]);
            for (int i = (int) (14 * part); i > 0; i--) {
                double off = 0.9 + 0.8 * random.nextDouble(), v = 0.6 + 1.8 * random.nextDouble() + 0.5 * wind;
                throwSpray(r.x[r.shore] - r.dx[k] * off, surfaceY + 0.3, r.z[r.shore] - r.dz[k] * off, -r.dx[k] * v,
                        up * (0.35 + 0.65 * random.nextDouble()), -r.dz[k] * v, 0.5f + 0.4f * f.h0[j]);
            }
        }
    }

    private void throwSpray(double x, double y, double z, double vx, double vy, double vz, float size) {
        int i = sprayNext;
        sprayNext = (sprayNext + 1) % SPRAY;
        sx[i] = x + (random.nextDouble() - 0.5) * 0.8;
        sy[i] = y;
        sz[i] = z + (random.nextDouble() - 0.5) * 0.8;
        svx[i] = (float) (vx + random.nextGaussian() * 0.5);
        svy[i] = (float) vy;
        svz[i] = (float) (vz + random.nextGaussian() * 0.5);
        sAge[i] = 0;
        sLife[i] = 0.7f + 0.9f * random.nextFloat();
        sSize[i] = Math.min(1.6f, size) * (0.7f + 0.6f * random.nextFloat());
    }

    /** Moves the spray and adds it as quads that face the viewer. */
    private void spray(double dt, double ex, double ey, double ez) {
        double g = field == null ? 9.81 : field.sea.g();
        for (int i = 0; i < SPRAY; i++) {
            if (sLife[i] <= 0) continue;
            sAge[i] += (float) dt;
            double nx = sx[i] + svx[i] * dt, nz = sz[i] + svz[i] * dt;
            if (field != null && surfaceY + field.groundAt(nx, nz) > sy[i] + 0.3) {
                // a wall: up it and back
                svy[i] = Math.max(svy[i], 0.7f * (float) Math.hypot(svx[i], svz[i]));
                svx[i] *= -0.25f;
                svz[i] *= -0.25f;
            } else {
                sx[i] = nx;
                sz[i] = nz;
            }
            sy[i] += svy[i] * dt;
            // drops of a millimetre or two: they fall, and the wind takes them within a second
            svy[i] -= (float) (g * dt * 0.85);
            float drag = (float) (1 - Math.exp(-dt * 0.9));
            svx[i] += (windX - svx[i]) * drag;
            svz[i] += (windZ - svz[i]) * drag;
            if (sAge[i] >= sLife[i] || sy[i] < surfaceY - 0.3) {
                sLife[i] = 0;
                continue;
            }
            double dx = sx[i] - ex, dy = sy[i] - ey, dz = sz[i] - ez, l = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (l < 0.7 || l > 110) continue;
            need(4, 6);
            float q = sAge[i] / sLife[i], size = sSize[i] * (0.6f + 1.1f * q);
            // right and up of the quad: up leans along the drops' path
            double rx = dz / l, rz = -dx / l, rl = Math.max(1e-4, Math.hypot(rx, rz));
            rx /= rl;
            rz /= rl;
            double ux = -dy * dx / (l * l), uy = (dx * dx + dz * dz) / (l * l), uz = -dy * dz / (l * l), ul = Math.max(1e-4, Math.sqrt(ux * ux + uy * uy + uz * uz));
            float dense = (float) (Math.min(1, sAge[i] * 9) * Math.min(1, (l - 0.7) / 3) * (1 - q) * (1 - q * q));
            int first = vertexCount;
            for (int c = 0; c < 4; c++) {
                float a = (c == 1 || c == 2) ? 1 : -1, b = c >= 2 ? 1 : -1;
                int o = vertexCount++ * STRIDE;
                vertices[o + X] = (float) (sx[i] + (rx * a + ux / ul * b) * size - originX);
                vertices[o + Y] = (float) (sy[i] + uy / ul * b * size - originY);
                vertices[o + Z] = (float) (sz[i] + (rz * a + uz / ul * b) * size - originZ);
                vertices[o + FOAM] = dense;
                vertices[o + AIR] = (i * 0.618f) % 1f;
                vertices[o + THICK] = size;
                vertices[o + KIND] = 1f;
                vertices[o + U] = a;
                vertices[o + V] = b;
                vertices[o + NX] = (float) (-dx / l * 0.5);
                vertices[o + NY] = 0.85f;
                vertices[o + NZ] = (float) (-dz / l * 0.5);
            }
            int[] order = {0, 1, 2, 0, 2, 3};
            for (int o : order) indices[indexCount++] = first + o;
        }
    }

    // --- what the surf does to a swimmer --------------------------------------------------------

    /**
     * The water's velocity in the surf at (x, z), blocks per second into {@code out} (x, z): shoreward under the crests
     * and in the bores, back out between them (the undertow and backwash), along the shore where the waves come in at a
     * slant (Longuet-Higgins 1970; Komar and Inman 1970's {@code V = 1.17 (g H)^(1/2) sin a cos a}). Returns the height of
     * the water over its still level there; NaN away from the surf.
     */
    public float water(SurfTrain train, double t, double x, double z, double[] out) {
        out[0] = out[1] = 0;
        if (field == null) return Float.NaN;
        SurfField.Ray best = null;
        double bd = 9;
        int bs = 0;
        for (List<SurfField.Ray> rays : field.chains) {
            for (SurfField.Ray r : rays) {
                for (int k = 0; k < r.n; k += 2) {
                    double d = (r.x[k] - x) * (r.x[k] - x) + (r.z[k] - z) * (r.z[k] - z);
                    if (d < bd) {
                        bd = d;
                        best = r;
                        bs = k;
                    }
                }
            }
        }
        if (best == null) return Float.NaN;
        SurfField.Ray r = best;
        List<SurfField.Ray> rays = field.chains.get(r.chain);
        double g = field.sea.g(), h = Math.max(0.3, r.depth[bs]), u = 0;
        float eta = 0;
        for (SurfTrain.Wave w : train.waves()) {
            Front f = front(r.chain, rays, w);
            double s = place(r, t - w.time);
            if (s < 0 || s > r.shore + 1) continue;
            double tb = table.touch * Math.sqrt(f.hb[r.index] / g), p = (t - w.time - r.timeShift - f.tb[r.index]) / tb;
            float hh = height(f, r.index, r, s, p, tb);
            double d = (bs - s) / Math.max(1.0, p > 1 ? (bs > s ? 1.4 : 3.5) * Math.max(hh, 0.4) : 2.2 * h);
            double e = hh / Math.pow(Math.cosh(Math.min(20, Math.abs(d))), 2);
            double c = Math.sqrt(g * (h + hh));
            eta += (float) e;
            u += c * e / (h + e) * (p > 1 ? 1.3 : 1);
            // the undertow: what the waves bring in runs back out below (mass flux of the waves over the depth)
            if (p > 0.5) u -= 0.35 * Math.sqrt(g / h) * hh * hh / 8 / h * 2;
        }
        // along the shore, inside the breakers
        double nx = r.dx[r.shore], nz = r.dz[r.shore], sinA = Math.cos(field.sea.dir()) * -nz + Math.sin(field.sea.dir()) * nx;
        double broken = r.load[Math.min(bs, r.shore)] * field.sea.hs() * 0.7;
        double v = broken > 1 && bs <= r.shore ? 1.17 * Math.sqrt(g * 0.4 * h) * 0.35 * sinA : 0;
        out[0] = r.dx[bs] * u + -nz * v;
        out[1] = r.dz[bs] * u + nx * v;
        return eta;
    }
}
