package com.github.xandergos.terraindiffusionmc.client.surf;

import java.util.ArrayList;
import java.util.Arrays;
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
    /** Floats per vertex: x, y, z (from the origin), foam, aeration, thickness (blocks; below 0: a thrown lip's), kind, u, v, nx, ny, nz, and how far the waves have carried the water from its place (x, z; blocks). */
    public static final int STRIDE = 14;
    /** {@code kind} of a river's surface: u and v are its flow. */
    static final float RIVER = 2f;
    /** {@code kind} of the water on the sand: its aeration is the distance to the edge of what is wet (blocks, positive inside). */
    static final float SAND = 3f;
    /** The speed of the froth at the top of its range of {@code kind} (blocks/s); the shaders know it too. */
    static final float FROTH = 8f;
    /**
     * {@code kind}: 0 the plain sea's waves show in full .. 0.5 only its ripples do (the sheet's own waves carry the rest),
     * from there to 0.98 the froth moves along with the wave, at {@link #FROTH} blocks/s at the top; 1 spray.
     */
    /** As thick as the vertices can tell (blocks): water down to the ground, however deep. */
    public static final float DEEP = 12f;
    public static final int X = 0, Y = 1, Z = 2, FOAM = 3, AIR = 4, THICK = 5, KIND = 6, U = 7, V = 8, NX = 9, NY = 10, NZ = 11, DX = 12, DZ = 13;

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
        /** How much later than the wave's own time its crest comes here (s): crests are no straight lines. */
        final float[] late;
        /** How much earlier than its crest its white front comes to the shore line, from where it runs up the sand (s). */
        final float[] lead;
        /** Seconds from the vertical face to the lip's touching the water. */
        final float[] touch;
        /** How much higher the broken wave stands here than on the mean along its crest: it swells and sinks within some metres. */
        final float[] swell;
        /** How quickly its foam goes: high waves stir bubbles down that come up for longer. */
        final float[] quick;
        /** The wind at the crest when it breaks: 0 none, towards 1 off the land, towards -1 onto it ({@link #blown}). */
        final float[] wind;
        final boolean[] hit;

        Front(int n) {
            h0 = new float[n];
            late = new float[n];
            lead = new float[n];
            hb = new float[n];
            tb = new float[n];
            touch = new float[n];
            swell = new float[n];
            quick = new float[n];
            wind = new float[n];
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
    private static final int SPRAY = 4000;
    private final double[] sx = new double[SPRAY], sy = new double[SPRAY], sz = new double[SPRAY];
    private final float[] svx = new float[SPRAY], svy = new float[SPRAY], svz = new float[SPRAY], sAge = new float[SPRAY], sLife = new float[SPRAY], sSize = new float[SPRAY];
    private int sprayNext;
    /** Wind over the water (blocks/s) that carries the spray. */
    public float windX, windZ;
    /** The wind at the shore (m/s, towards x and z): with the ground it decides how the waves break. */
    public float shoreU, shoreV;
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

    private final double[] crest = new double[2];

    private Front front(int chain, List<SurfField.Ray> rays, SurfTrain.Wave w) {
        Front f = fronts.get(chain).get(w.id);
        if (f != null) return f;
        int n = rays.size();
        f = new Front(n);
        double g = field.sea.g();
        for (int j = 0; j < n; j++) {
            SurfField.Ray r = rays.get(j);
            // crests are short: high here, low there along each, another way for every wave
            // (told by the place on the crest out at sea, so that paths that part round an obstacle carry the same wave)
            double q = field.along(r.x[0], r.z[0]);
            SurfTrain.at(w, q, crest);
            double var = 1 + 0.16 * SurfField.noise(q / 19 + w.id * 7.31, w.id * 3.7, 11) + 0.10 * SurfField.noise(q / 7 + w.id * 1.7, w.id * 5.1, 12);
            float h0 = (float) (crest[0] * var * r.edge);
            f.late[j] = (float) crest[1];
            f.swell[j] = (float) (1 + 0.26 * SurfField.noise(q / 8 + w.id * 4.3, w.id * 2.9, 13) + 0.13 * SurfField.noise(q / 3.2 + w.id * 2.3, w.id * 6.1, 14));
            f.h0[j] = h0;
            int k = 0;
            while (k < r.shore && r.load[k] * h0 < 1f) k++;
            double blown = blown(r, k, h0 * r.gain[k]), stands = Math.exp(STANDS * blown);
            if (blown != 0) for (k = 0; k < r.shore && r.load[k] * h0 < stands; ) k++;
            f.wind[j] = (float) blown;
            f.hb[j] = Math.max(0.02f, h0 * r.gain[k]);
            f.tb[j] = r.time[k];
            f.db[j] = Math.max(0.1f, r.depth[k]);
            // (the wind tips over what is near the border between spilling and plunging; a flat beach's waves spill all the same)
            double xi = field.iribarren(r, k, f.hb[j]) * stands;
            double pl = (xi - 0.27) / 0.2;
            f.plunge[j] = (float) (h0 < 0.12 ? 0 : Math.max(0, Math.min(1, pl)));
        }
        spread(f, rays);
        // the breaking runs along the crest without jumps
        smooth(f.late, 1);
        smooth(f.tb, 3);
        smooth(f.hb, 2);
        smooth(f.plunge, 3);
        smooth(f.db, 2);
        smooth(f.wind, 2);
        for (int j = 0; j < n; j++) {
            f.touch[j] = (float) (table.touch * Math.sqrt(f.hb[j] / g));
            f.quick[j] = 1 / Math.max(0.8f, Math.min(2.2f, 0.4f + 0.5f * f.hb[j]));
            f.lead[j] = (float) lead(f, j, rays.get(j));
        }
        smooth(f.lead, 3);
        fronts.get(chain).put(w.id, f);
        return f;
    }

    /** How long before the crest the foot of the white front, which lies ahead of it, comes to the shore line (s). */
    private double lead(Front f, int j, SurfField.Ray r) {
        double foot = 0;
        for (int i = 0; i < 3 && !r.cliff; i++) {
            double s = Math.max(0, r.shore - foot);
            int k = (int) Math.min(r.shore - 1, s);
            double at = r.time[k] + (r.time[k + 1] - r.time[k]) * (s - k), p = (at - f.tb[j]) / f.touch[j];
            if (i == 2) return Math.min(2.5, r.time[r.shore] - at);
            float h = height(f, j, r, s, p, f.touch[j]);
            if (p < 0.6 || h < 0.04f) return 0;
            shape(p, f.plunge[j], h, r.depth[k], f.wind[j]);
            int q = P - 1;
            while (q > TIP + 1 && fy[q - 1] < 0.1f) q--;
            foot = Math.max(0, fx[q]);
        }
        return 0;
    }

    /**
     * Breaking spreads sideways along the crest, about as fast as the wave runs: no part of it stands for long beside white
     * water. On a very flat bottom the next path, its wave a little lower, else breaks dozens of blocks further in, and the
     * white water ends as if cut off. But only where the wave is near its own breaking: over a deep channel beside a reef it
     * runs on.
     */
    private void spread(Front f, List<SurfField.Ray> rays) {
        int n = rays.size();
        boolean[] caught = new boolean[n];
        for (int way = 1; way >= -1; way -= 2) {
            for (int j = way > 0 ? 1 : n - 2; j >= 0 && j < n; j += way) {
                SurfField.Ray r = rays.get(j), b = rays.get(j - way);
                double at = f.tb[j - way] + f.late[j - way] + b.timeShift - f.late[j] - r.timeShift;   // (when it breaks beside, in this path's time)
                if (at >= f.tb[j]) continue;
                int kb = (int) Math.max(0, Math.min(b.shore, place(b, f.tb[j - way] + b.timeShift)));
                int kr = (int) Math.max(0, Math.min(r.shore, place(r, at + r.timeShift)));
                double gap = Math.hypot(r.x[kr] - b.x[kb], r.z[kr] - b.z[kb]);
                at += gap / Math.max(0.5, Math.sqrt(field.sea.g() * b.depth[kb]));
                int ripe = 0;
                while (ripe < r.shore && r.load[ripe] * f.h0[j] < RIPE) ripe++;
                at = Math.max(at, r.time[ripe]);
                if (at >= f.tb[j]) continue;
                f.tb[j] = (float) at;
                caught[j] = true;
            }
        }
        for (int j = 0; j < n; j++) {
            if (!caught[j]) continue;
            SurfField.Ray r = rays.get(j);
            int k = (int) Math.max(0, Math.min(r.shore, place(r, f.tb[j] + r.timeShift)));
            f.hb[j] = Math.max(0.02f, f.h0[j] * r.gain[k]);
            f.db[j] = Math.max(0.1f, r.depth[k]);
        }
    }

    /** From which share of the height that breaks of itself a wave is tipped over by the white water beside it. */
    private static final float RIPE = 0.7f;

    /**
     * How much deeper into the shallows the strongest wind off the land lets a wave run before it breaks (log): with
     * Douglass and Weggel (1988) the surf zone is up to twice as wide in a wind onto the land as in one off it.
     */
    private static final double STANDS = 0.5 * Math.log(2);

    /**
     * The wind across a breaking wave, measured by the wave's own speed: 0 none, towards 1 off the land (it holds the face
     * up: the wave breaks later, in shallower water, and rather plunges), towards -1 onto it (it pushes the crest over: earlier,
     * in deeper water, spilling). It shows from about 0.7 of the wave's speed on (Feddersen and others 2023), where this is a third.
     */
    private double blown(SurfField.Ray r, int k, double h) {
        double c = Math.sqrt(field.sea.g() * (r.depth[k] + h)) * 9.81 / field.sea.g();   // (m/s)
        return Math.tanh(-0.5 * (shoreU * r.dx[k] + shoreV * r.dz[k]) / Math.max(1, c));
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
            float keep = (float) Math.exp(-Math.max(0, gone - 0.6 * Math.sqrt(f.hb[j])) / (1.0 * Math.sqrt(Math.max(0.2, f.hb[j]))));
            h = stable + (f.hb[j] - stable) * keep;
            h = Math.min(f.hb[j] * 1.1f, h * (float) (1 + (f.swell[j] - 1) * smooth01((p - 0.9) / 1.2)));
        }
        return h;
    }

    // --- building -------------------------------------------------------------------------------

    /** Paths of a chain used now, by distance. */
    private int[] use = new int[512];
    /** The profile's points that are drawn: all; fewer far off; fewer still of a wave that is only a round hump. */
    private static final int[] ALL = new int[P], FAR = {0, 3, 6, 8, 9, 11, 13, 15, 16, 18, 21, 24, 26, 28, 30, 32, 33},
            HUMP = {0, 3, 5, 7, 9, 13, 17, 21, 25, 28, 31, 33};
    /** Share of the whole number of drops. */
    public float drops = 1f;
    /** The view: inward normals of its four side planes through the eye (12 numbers); null: everything is drawn. */
    public float[] view;

    static {
        for (int i = 0; i < P; i++) ALL[i] = i;
    }

    /** The side planes of a view along yaw and pitch (radians; yaw 0 towards +x, 90 degrees towards +z), opened by a margin. */
    public static float[] planes(double yaw, double pitch, double halfWide, double halfHigh, double margin) {
        double cy = Math.cos(yaw), sy = Math.sin(yaw), cp = Math.cos(pitch), sp = Math.sin(pitch);
        double fx = cy * cp, fy = sp, fz = sy * cp, rx = -sy, rz = cy, ux = -cy * sp, uy = cp, uz = -sy * sp;
        float[] out = new float[12];
        for (int i = 0; i < 4; i++) {
            double a = Math.min(Math.toRadians(89), (i < 2 ? halfWide : halfHigh) + margin), s = Math.sin(a), c = Math.cos(a) * ((i & 1) == 0 ? 1 : -1);
            out[i * 3] = (float) (fx * s + (i < 2 ? rx : ux) * c);
            out[i * 3 + 1] = (float) (fy * s + (i < 2 ? 0 : uy) * c);
            out[i * 3 + 2] = (float) (fz * s + (i < 2 ? rz : uz) * c);
        }
        return out;
    }

    /** Whether any of a path may be in view. */
    private boolean seen(SurfField.Ray r) {
        if (view == null) return true;
        for (int i = 0; i < 12; i += 3) {
            double y = (surfaceY - eyeY + (view[i + 1] > 0 ? 5 : -1)) * view[i + 1], best = -1e9;
            for (int k = 0; k < r.n; k += 8) best = Math.max(best, (r.x[k] - eyeX) * view[i] + (r.z[k] - eyeZ) * view[i + 2]);
            if (best + y < -8) return false;
        }
        return true;
    }

    /**
     * @param t     the waves' clock (s)
     * @param foam  0 without foam (the setting)
     * @param radius how far the surf is drawn (blocks)
     */
    public void build(SurfTrain train, double t, double ex, double ey, double ez, float stillY, double radius, boolean foam) {
        vertexCount = indexCount = 0;
        impacts.clear();
        heard = null;
        surfaceY = stillY;
        eyeX = ex;
        eyeY = ey;
        eyeZ = ez;
        reach = radius;
        this.foam = foam;
        originX = Math.floor(ex);
        originY = Math.floor(ey);
        originZ = Math.floor(ez);
        double dt = Double.isNaN(last) ? 0 : Math.max(0, Math.min(0.1, t - last));
        last = t;
        if (field == null) {
            strength = 0;
            return;
        }
        double full = smooth01((field.sea.hs() - LEAST) / 0.22);
        strength = Double.isNaN(strength) ? full : strength + Math.max(-0.4 * dt, Math.min(0.4 * dt, full - strength));
        // what a new field moved the crests by is made up for slowly
        for (List<SurfField.Ray> rays : field.chains) {
            for (SurfField.Ray r : rays) r.timeShift -= (float) (Math.signum(r.timeShift) * Math.min(Math.abs(r.timeShift), dt * Math.min(0.2, 0.03 + Math.abs(r.timeShift) / 12)));
        }
        List<SurfTrain.Wave> waves = new ArrayList<>();
        for (SurfTrain.Wave w : train.waves()) waves.add(w);
        noFilm();
        clodCount = 0;
        for (int c = 0; c < field.chains.size(); c++) {
            List<SurfField.Ray> rays = field.chains.get(c);
            fronts.get(c).keySet().removeIf(id -> waves.isEmpty() || id < waves.get(0).id);
            chain(c, rays, waves, t, dt);
        }
        film();
        if (nearFirst) nearFirst();
        listen(waves, t);
        spray(dt, ex, ey, ez);
        clods(ex, ey, ez);
    }

    /**
     * Whether the sheet's faces are put in order, the nearest first: for a pack's water, which blends and is drawn once. A
     * wave hides parts of itself; drawn in any order these would shine through here and not there.
     */
    public boolean nearFirst;
    private long[] quads = new long[0];
    private int[] sorted = new int[0];

    private void nearFirst() {
        int n = indexCount / 6;
        if (quads.length < n) {
            quads = new long[n + n / 2];
            sorted = new int[quads.length * 6];
        }
        float[] v = vertices;
        float ex = (float) (eyeX - originX), ey = (float) (eyeY - originY), ez = (float) (eyeZ - originZ);
        for (int i = 0; i < n; i++) {
            int a = indices[i * 6] * STRIDE, b = indices[i * 6 + 2] * STRIDE;
            float x = 0.5f * (v[a + X] + v[b + X]) - ex, y = 0.5f * (v[a + Y] + v[b + Y]) - ey, z = 0.5f * (v[a + Z] + v[b + Z]) - ez;
            float d = (float) Math.sqrt(x * x + y * y + z * z), kind = v[a + KIND];
            // (the thrown lip before the face behind it, however large the faces are)
            if (kind > 0.2f && kind < 0.3f) d -= 1.5f;
            quads[i] = (long) (Math.max(0, d + 2) * 1024) << 32 | i;
        }
        Arrays.sort(quads, 0, n);
        for (int i = 0; i < n; i++) System.arraycopy(indices, (int) quads[i] * 6, sorted, i * 6, 6);
        System.arraycopy(sorted, 0, indices, 0, n * 6);
    }

    private double eyeY, reach;
    private boolean foam;

    private void chain(int c, List<SurfField.Ray> rays, List<SurfTrain.Wave> waves, double t, double dt) {
        // the paths near the viewer, thinner further out; those out of view only tell what breaks on them (for the sounds)
        int m = 0;
        if (use.length < rays.size()) use = new int[rays.size()];
        boolean[] seen = new boolean[rays.size()];
        for (int j = 0; j < seen.length; j++) seen[j] = seen(rays.get(j));
        List<int[]> runs = new ArrayList<>();
        int start = 0, level = -1, lap = 0;
        double after = rays.isEmpty() ? Double.MAX_VALUE : nearest(rays.get(0), eyeX, eyeZ);
        for (int j = 0; j <= rays.size(); j++) {
            SurfField.Ray r = j < rays.size() ? rays.get(j) : null;
            double d = after;
            after = j + 1 < rays.size() ? nearest(rays.get(j + 1), eyeX, eyeZ) : Double.MAX_VALUE;
            if (d > reach) {
                if (m - start >= 2) runs.add(new int[]{start, m, level, lap});
                start = m;
                level = -1;
                lap = 0;
                continue;
            }
            if (!seen[j] && !(j > 0 && seen[j - 1]) && !(j + 1 < seen.length && seen[j + 1])) {
                heard(c, rays, j, waves, t, dt);
                if (m - start >= 2) runs.add(new int[]{start, m, level, lap});
                start = m;
                level = -1;
                lap = 0;
                continue;
            }
            int step = d < 32 ? 1 : d < 56 ? 2 : d < 80 ? 3 : 4, now = d < 44 ? 0 : 1;
            if (step > 1 && j % step != 0 && m > start && j - use[m - 1] < step && after <= reach && seen[j + 1]) continue;
            use[m++] = j;
            // from near to far the sheet has fewer points across: the two parts share a path
            if (level >= 0 && now != level && m - start >= 2) {
                runs.add(new int[]{start, m, level, lap});
                start = m - 1;
                lap = 1;
            }
            level = now;
        }
        int[] before = null;
        for (int[] run : runs) {
            int first = vertexCount, rows = run[1] - run[0];
            sheet(c, rays, run[0], run[1], run[2], waves, t, dt);
            int cols = (vertexCount - first) / rows;
            if (run[3] != 0 && before != null) {
                // the path the two parts share: the last of the one, the first of the other
                int a = before[0] + (before[2] - 1) * before[1];
                if (run[2] == 0) stitch(first, cols, a, before[1]);
                else stitch(a, before[1], first, cols);
                boolean wall = rays.get(use[run[0]]).cliff;
                seam(a, wall ? before[1] : before[3], first, wall ? cols : seaward);
            }
            before = new int[]{first, cols, rows, seaward};
        }
    }

    /** Lays the points of a fine part's border onto the line of the coarse part's, or the water beneath shows between them. */
    private void stitch(int fine, int n, int coarse, int m) {
        float[] v = vertices;
        for (int i = fine * STRIDE; i < (fine + n) * STRIDE; i += STRIDE) {
            float best = Float.MAX_VALUE, x = v[i], y = v[i + 1], z = v[i + 2];
            for (int k = coarse * STRIDE; k < (coarse + m - 1) * STRIDE; k += STRIDE) {
                float ax = v[k], ay = v[k + 1], az = v[k + 2], bx = v[k + STRIDE] - ax, by = v[k + STRIDE + 1] - ay, bz = v[k + STRIDE + 2] - az;
                float l = bx * bx + by * by + bz * bz, f = l < 1e-9f ? 0 : Math.max(0, Math.min(1, ((v[i] - ax) * bx + (v[i + 1] - ay) * by + (v[i + 2] - az) * bz) / l));
                float px = ax + bx * f, py = ay + by * f, pz = az + bz * f, d = (px - v[i]) * (px - v[i]) + (py - v[i + 1]) * (py - v[i + 1]) + (pz - v[i + 2]) * (pz - v[i + 2]);
                if (d >= best) continue;
                best = d;
                x = px;
                y = py;
                z = pz;
            }
            v[i] = x;
            v[i + 1] = y;
            v[i + 2] = z;
        }
    }

    /** Closes what is left open between the two rows: the one line has corners where the other has none. */
    private void seam(int a, int n, int b, int m) {
        need(0, 3 * (n + m) + 3);
        int from = indexCount;
        for (int i = 0, j = 0; i + 1 < n || j + 1 < m; ) {
            boolean on = j + 1 == m || i + 1 < n && far(a + i + 1, b + j) < far(a + i, b + j + 1);
            int next = on ? a + i + 1 : b + j + 1;
            // (nothing where they lie on each other)
            if (face(a + i, b + j, next) > 1e-6) {
                indices[indexCount++] = a + i;
                indices[indexCount++] = b + j;
                indices[indexCount++] = next;
            }
            if (on) i++;
            else j++;
        }
        // (faces go in twos)
        if ((indexCount - from) % 6 != 0) for (int i = 0; i < 3; i++) indices[indexCount++] = b;
    }

    private float far(int a, int b) {
        float x = vertices[a * STRIDE] - vertices[b * STRIDE], y = vertices[a * STRIDE + 1] - vertices[b * STRIDE + 1], z = vertices[a * STRIDE + 2] - vertices[b * STRIDE + 2];
        return x * x + y * y + z * z;
    }

    /** Four times the square of a face's area. */
    private double face(int a, int b, int c) {
        float[] v = vertices;
        a *= STRIDE;
        b *= STRIDE;
        c *= STRIDE;
        double ax = v[b] - v[a], ay = v[b + 1] - v[a + 1], az = v[b + 2] - v[a + 2], bx = v[c] - v[a], by = v[c + 1] - v[a + 1], bz = v[c + 2] - v[a + 2];
        double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
        return nx * nx + ny * ny + nz * nz;
    }

    private static double nearest(SurfField.Ray r, double x, double z) {
        double best = 1e18;
        for (int k = 0; k < r.n; k += 8) best = Math.min(best, (r.x[k] - x) * (r.x[k] - x) + (r.z[k] - z) * (r.z[k] - z));
        return Math.sqrt(best);
    }

    /** Waves lower than this (blocks) are not drawn as a sheet: the sea's own look has them. */
    static final double LEAST = 0.08;

    /** How much of the sheet there is: low waves are the sea's own, which it shows the less the more it carries itself. */
    private double strength = Double.NaN;

    /** How much of the surf is drawn at a place of a path (0..1): it runs out into the still water at its borders. */
    private double drawn(SurfField.Ray r, int k, double x, double z) {
        return strength * r.fade[k] * r.edge * smooth01((reach - Math.hypot(x - eyeX, z - eyeZ)) / rim());
    }

    /** Over how many blocks the sheet, waves and colour together, runs out into the sea at the end of its reach. */
    private double rim() {
        return Math.min(24, reach / 3);
    }

    /** What breaks on a path that is out of view. */
    private void heard(int c, List<SurfField.Ray> rays, int j, List<SurfTrain.Wave> waves, double t, double dt) {
        if (dt <= 0 || j % 3 != 0) return;
        SurfField.Ray r = rays.get(j);
        for (int i = waves.size() - 1; i >= 0; i--) {
            SurfTrain.Wave w = waves.get(i);
            Front f = front(c, rays, w);
            double tw = w.time + f.late[j], at = place(r, t - tw);
            if (at <= 0 || at >= r.shore + 1.5) continue;
            double tb = f.touch[j], p = (t - tw - r.timeShift - f.tb[j]) / tb;
            if (p < 0.9 && !r.cliff) continue;
            float h = (float) (height(f, j, r, at, p, tb) * drawn(r, r.shore, r.x[r.shore], r.z[r.shore]));
            if (h > 0.25f && f.h0[j] > 0) impact(r, f, w.id, j, at, p, dt / tb, h, false);
        }
    }

    /** The most a wave comes later or sooner than its own time (s). */
    private static double late(SurfTrain.Wave w) {
        return 0.85 / (2 * Math.PI) * w.tp;
    }

    /** Whose way each vertex of a sheet is on. */
    private int[] way = new int[0];

    private void sheet(int c, List<SurfField.Ray> rays, int a, int b, int level, List<SurfTrain.Wave> all, double t, double dt) {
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
            if (tt >= lo - 1 - late(w) && tt <= hi + 2.5 + late(w)) on.add(w);   // from the sea inwards: the latest first
            if (tt >= lo - late(w) && tt < hi + 24) past.add(w);
        }
        int rows = b - a, gaps = K;
        Front[] fs = new Front[on.size()], ps = new Front[past.size()];
        for (int i = 0; i < fs.length; i++) fs[i] = front(c, rays, on.get(i));
        for (int i = 0; i < ps.length; i++) ps[i] = front(c, rays, past.get(i));
        // which of the profile's points each wave needs
        int[][] pick = new int[fs.length][];
        boolean[] fine = new boolean[fs.length];
        int cols = 1 + gaps;
        for (int i = 0; i < fs.length; i++) {
            double most = -1e9;
            for (int row = a; row < b; row++) {
                SurfField.Ray r = rays.get(use[row]);
                most = Math.max(most, (t - on.get(i).time - fs[i].late[use[row]] - r.timeShift - fs[i].tb[use[row]]) / fs[i].touch[use[row]]);
            }
            pick[i] = most < table.firstStage() - 2.5 ? HUMP : level == 0 ? ALL : FAR;
            // (round a tube near the viewer twice as many: its corners would show in the foam's threads)
            for (int row = a; row < b && pick[i] == ALL && !fine[i]; row++) {
                SurfField.Ray r = rays.get(use[row]);
                double p = (t - on.get(i).time - fs[i].late[use[row]] - r.timeShift - fs[i].tb[use[row]]) / fs[i].touch[use[row]], s = place(r, t - on.get(i).time - fs[i].late[use[row]]);
                if (p < -0.4 || p > 1.5 || fs[i].plunge[use[row]] < 0.3 || s < 0 || s > r.shore) continue;
                fine[i] = Math.hypot(r.x[(int) s] - eyeX, r.z[(int) s] - eyeZ) < 12;
            }
            cols += gaps + pick[i].length + (fine[i] ? pick[i].length - 1 : 0);
        }
        double furthest = runUp(rays, a, rows, past, ps, t);
        int land = (int) Math.min(LAND - 1, Math.max(FILLED, Math.ceil(furthest) + 2)), sea = cols;
        cols += land + 2;
        need(cols * rows, (cols - 1) * (rows - 1) * 6);
        if (way.length < cols * rows) way = new int[cols * rows * 3 / 2];
        int first = vertexCount;
        double[] at = new double[on.size()];
        for (int row = 0; row < rows; row++) {
            int j = use[a + row];
            SurfField.Ray r = rays.get(j);
            int col = 0;
            for (int i = 0; i < at.length; i++) at[i] = place(r, t - on.get(i).time - fs[i].late[j]);
            put(first, row, cols, col++, r, 0, 0, 0, 0, DEEP, 0, 0, past, ps, j, t);
            double from = 0;
            for (int i = 0; i < on.size(); i++) {
                double s = Math.max(0, Math.min(r.shore, at[i]));
                // room up to half way to the waves before and after
                double back = i == 0 ? 0 : 0.5 * (Math.max(0, Math.min(r.shore, at[i - 1])) + s);
                double ahead = i + 1 < at.length ? 0.5 * (s + Math.max(0, Math.min(r.shore, at[i + 1]))) : r.shore;
                Front f = fs[i];
                SurfTrain.Wave w = on.get(i);
                double tb = f.touch[j];
                double p = (t - w.time - f.late[j] - r.timeShift - f.tb[j]) / tb;
                boolean here = at[i] > 0 && at[i] < r.shore + 1.5;
                float h = here ? height(f, j, r, at[i], p, tb) : 0f;
                // (on sand it ends as swash, at a wall it stands until the reflected wave has taken over)
                h *= (float) (1 - smooth01(r.cliff ? (at[i] - r.shore) / 0.9 : (at[i] - r.shore + 2.5) / 3.5));
                double old = shape(p, f.plunge[j], h, r.depth[(int) s], f.wind[j]);
                if (old > 0) {
                    // where the waves run past the path rather than along it, they are longer on it
                    int k0 = (int) Math.max(1, Math.min(r.shore - 1, s));
                    double along = (r.time[k0 + 1] - r.time[k0 - 1]) * 0.5 * Math.sqrt(field.sea.g() * r.depth[k0]);
                    if (along < 0.8) for (int q = 0; q < P; q++) fx[q] *= (float) (1 + (1 / Math.max(0.3, along / 0.8) - 1) * old);
                }
                lay(h, p);
                float speed = (float) Math.sqrt(field.sea.g() * (r.depth[(int) s] + h));
                int count = pick[i].length, beyond = 0;
                // (the last wave to come in: a long back has one point past the path's beginning and the next far in, and none where the
                // surf fades in. The points up to there go to the first behind it, and those of the gap before it lie on its back)
                while (i == 0 && beyond < count && s + fx[pick[i][beyond]] < 0.6 * SurfField.BLEND) beyond++;
                if (beyond == count || h == 0) beyond = 0;
                double rear = Math.max(back, Math.min(ahead, s + fx[pick[i][beyond]])), frontS = Math.max(rear, Math.min(ahead, s + fx[P - 1]));
                for (int k = 1, q = 0; k <= gaps; k++) {
                    // (closer together at the sheet's border)
                    double sk = from + (rear - from) * (from < 0.5 ? Math.pow(k / (gaps + 1.0), 1.5) : k / (gaps + 1.0));
                    while (q < beyond && s + fx[pick[i][q]] < sk) q++;
                    float yk = 0;
                    if (q > 0) {
                        int q0 = pick[i][q - 1], q1 = pick[i][q];
                        yk = h * (float) (fy[q0] + (fy[q1] - fy[q0]) * Math.max(0, Math.min(1, (sk - s - fx[q0]) / Math.max(1e-6, fx[q1] - fx[q0]))));
                    }
                    put(first, row, cols, col++, r, sk, yk, 0, 0, DEEP, 0.35f, 0, past, ps, j, t);
                }
                for (int m = 0; m < count; m++) {
                    int q = pick[i][Math.max(m, beyond)];
                    double sq = Math.max(back, Math.min(ahead, s + fx[q]));
                    float yq = fy[q] * h;
                    // (its ends run out to nothing half way to the waves before and after)
                    if (back > 0) yq *= (float) smooth01((sq - back) / (0.4 * (s - back) + 1e-3));
                    if (i + 1 < at.length) yq *= (float) smooth01((ahead - sq) / (0.4 * (ahead - s) + 1e-3));
                    else if (!r.cliff && p > 0.6) yq *= (float) (1 - smooth01((p - 0.6) / 0.6) * (1 - smooth01((r.shore - sq + 0.1) / (0.3 + 0.9 * h))));   // (no wall of water at the shore line)
                    if (f.wind[j] < 0 && h > 0.25f && p < 1) {
                        // a wind onto the land: its short waves run with the wave and make the face rough
                        double chop = 0.16 * h * f.wind[j] * smooth01(4 * fy[q]) * (1 - smooth01(p));
                        yq += (float) (chop * SurfField.noise(r.along / 2.7 + w.id * 2.3, (sq - s) / 1.5 - 0.7 * t, 23));
                    }
                    float down = Math.min(DEEP, deep(r, sq) + yq), thick = DEEP, white = 0, air = 0, kind = Math.max(0.35f, 0.5f * Math.min(1f, h / 0.25f));
                    boolean lip = q >= BreakerTable.REAR - 1 && q < P - BreakerTable.FACE;
                    if (lip) {
                        // how much water there is behind the surface: the lip runs out to a thin edge
                        int e = q - BreakerTable.REAR + 1;
                        // and on its underside grows into the wave's face
                        float in = Math.max(0, (e - BreakerTable.TOP) / (float) BreakerTable.UNDER);
                        float th = e <= BreakerTable.TOP ? 0.6f - 0.5f * e / BreakerTable.TOP : 0.1f + (0.6f + 0.6f / Math.max(0.3f, h)) * in * in;
                        double thrown = smooth01((p + 0.35) / 0.5) * f.plunge[j];
                        thick = (float) (down + (h * th - down) * thrown);
                        // (tells the shaders that air is under it, not the ground)
                        kind += (float) ((0.24 - kind) * Math.min(1, 4 * thrown) * (1 - smooth01(2 * in - 1)));
                    } else if (q >= P - BreakerTable.FACE) {
                        // (the light in the face comes a long way through the wave)
                        thick = (float) (down + (0.6 + h * (0.6 + 0.24 * (q - P + BreakerTable.FACE)) - down) * smooth01((p + 0.35) / 0.5));
                    }
                    double body = 0;
                    if (foam && h > 0.04f) {
                        white = roller(p, f.plunge[j], q);
                        body = q >= RUNS ? smooth01((white - 0.4) / 0.4) : 0;
                        air = (float) smooth01((p - 0.6) / 1.2);
                        // the roller goes with the wave; behind it the foam stays where it is
                        // (on the lip only once it has come down: before that it would pass for shallow water over sand; at one
                        // speed from its rear to its toe: where the speed changed the pattern would be drawn out into silk)
                        if (h > 0.25f) kind += (float) ((lip ? smooth01((p - 1) / 0.3) : 1) * 0.48 * Math.min(1, speed / FROTH) * smooth01((white - 0.5) / 0.4) * (q >= RUNS ? 1 : 0));
                        // the roller is a heap of tumbling lumps, not a ramp: here the broad ones, which the paths can carry
                        // without corners; the shader makes the small ones
                        double rough = (level == 0 ? 0.15 : 0.24) * h * smooth01((p - 0.7) / 0.6) * smooth01((white - 0.4) / 0.4) * Math.min(1, 3 * fy[q]);
                        if (rough > 0.01) {
                            double up, on2;
                            if (level == 0) {
                                // near the viewer heaps from two steps wide down to one, as wide as they are long (what is drawn out
                                // down the flank looks like the folds of a cloth), round on top with creases between them, and
                                // they stand out from the slope, not up; the smaller ones come later, between the paths
                                double way = sq - slip[q] - s;
                                double n1 = SurfField.noise(r.along / 3.1 + w.id * 5.7, way / 2.3 - 0.8 * t, 21), n2 = SurfField.noise(r.along / 1.9 + w.id * 3.1, way / 1.5 - 1.2 * t, 22);
                                double out = 0.05 + 0.55 * n1 + 0.60 * n2 + 0.7 * (2 * Math.abs(SurfField.noise(r.along / 1.3 + w.id * 1.7, way / 1.1 - 1.7 * t, 24)) - 0.45);
                                int qa = Math.max(0, q - 2), qb = Math.min(P - 1, q + 2);
                                double tx = fx[qb] - fx[qa], ty = (fy[qb] - fy[qa]) * h, tl = Math.max(1e-6, Math.hypot(tx, ty));
                                up = out * Math.abs(tx) / tl;
                                on2 = -out * ty / tl;
                            } else {
                                double lq = 0.16 * q - 1.1 * t / Math.sqrt(0.3 + h);
                                double n1 = SurfField.noise(r.along / 5.2 + w.id * 5.7, lq, 21), n2 = SurfField.noise(r.along / 3.4 + w.id * 3.1, 1.7 * lq + 7, 22);
                                up = 0.2 + 0.8 * n1 + 0.45 * n2;
                                on2 = 0.8 * n2 + 0.6 * n1;
                            }
                            yq += (float) (rough * up);
                            sq = Math.max(back, Math.min(ahead, sq + rough * on2));
                        }
                        // the white grows down the front within two falls of the lip; its toe stays torn: clots run ahead of it here,
                        // it lags behind there
                        if (q >= P - BreakerTable.FACE && p > 1) {
                            double torn = 0.12 + 0.34 * (1 - smooth01((p - 1) / 1.5)) + 0.10 * SurfField.noise(r.along / 1.6 + w.id * 2.9, 0.9 * t, 26) + 0.07 * SurfField.noise(r.along / 0.9 + w.id, 1.6 * t, 27);
                            white *= (float) (1 - 0.8 * smooth01((torn - fy[q]) / 0.15) * smooth01((p - 1) / 0.4));
                        }
                    }
                    int o = m * EACH;
                    outline[o] = sq;
                    outline[o + 1] = yq;
                    outline[o + 2] = white;
                    outline[o + 3] = air;
                    outline[o + 4] = Math.max(0.2f, thick);
                    outline[o + 5] = kind;
                    outline[o + 6] = sq - slip[q];
                    hold[m] = body;
                }
                int kc = (int) Math.max(0, Math.min(r.n - 2, s));
                heldAt = r.cliff || h < 0.04f ? 0 : carriedAll(r, s, (float) (r.time[kc] + (r.time[kc + 1] - r.time[kc]) * (s - kc) + r.timeShift), past, ps, j, t);
                for (int m = 0; m < count; m++) {
                    double[] e = outline;
                    int o = m * EACH;
                    held = hold[m];
                    put(first, row, cols, col++, r, e[o], (float) e[o + 1], (float) e[o + 2], (float) e[o + 3], (float) e[o + 4], (float) e[o + 5], e[o] - e[o + 6], past, ps, j, t);
                    if (!fine[i] || m + 1 == count) continue;
                    // half way to the next on a smooth curve through them, which breaks off at the lip's edge
                    int n = o + EACH, before = m > 0 && m != TIP ? o - EACH : -1, then = m + 2 < count && m + 1 != TIP ? n + EACH : -1;
                    double sm = between(e, before, o, n, then), ym = between(e, before < 0 ? -1 : before + 1, o + 1, n + 1, then < 0 ? -1 : then + 1);
                    double flat = m == TIP ? e[n + 6] : 0.5 * (e[o + 6] + e[n + 6]);
                    held = 0.5 * (hold[m] + hold[m + 1]);
                    put(first, row, cols, col++, r, sm, (float) ym, (float) (e[o + 2] + e[n + 2]) / 2, (float) (e[o + 3] + e[n + 3]) / 2, (float) (e[o + 4] + e[n + 4]) / 2, (float) (e[o + 5] + e[n + 5]) / 2, sm - flat, past, ps, j, t);
                }
                held = 0;
                from = frontS;
                if (level == 0 && foam && h > 0.3f && p > 0.8 && s < r.shore) toss(r, s, h, p, w.id, count, t);
                // coming down
                if (here && dt > 0 && h > 0.25f && f.h0[j] > 0) impact(r, f, w.id, j, at[i], p, dt / tb, h, true);
            }
            for (int k = 1; k <= gaps; k++) {
                // (close together before the shore line, where the ground comes up)
                double s = k > gaps - 3 ? Math.max(from, r.shore - 1.2 * (gaps - k)) : from + (Math.max(from, r.shore - 3.6) - from) * k / (gaps - 2.0);
                put(first, row, cols, col++, r, s, 0, 0, 0, DEEP, 0.35f, 0, past, ps, j, t);
            }
            swash(first, row, cols, col, land, r, j, t);
        }
        if (of.length < 2 * rows) of = new int[3 * rows];
        int split = level == 0 && foam ? split(first, cols, rows, a, sea, rays, t) : rows;
        if (split == rows) for (int row = 0; row < rows; row++) of[row] = use[a + row];
        boolean close = split > rows;
        rows = split;
        vertexCount += cols * rows;
        // seen from the shore, what lies behind (the face) comes before what stands in front of it (the lip)
        for (int row = 0; row + 1 < rows; row++) {
            for (int col = cols - 2; col >= 0; col--) {
                if (col == sea - 1) continue;   // from the sea's kind of vertices to the sand's: no surface
                int v0 = first + row * cols + col, v1 = v0 + 1, v2 = v0 + cols, v3 = v2 + 1;
                if (col >= sea && !rays.get(of[row]).cliff && !rays.get(of[row + 1]).cliff) {
                    int e0 = first + row * cols + sea - 1, e1 = e0 + cols;
                    gather(v0, v1, v3, e0, e0, e1);
                    gather(v0, v3, v2, e0, e1, e1);
                    continue;
                }
                int w0 = row * cols + col;
                if (col < sea - 1 && way[w0 + 1] == way[w0 + cols + 1] && way[w0] == way[w0 + cols] && line(v0, v1, v2, v3)) continue;   // the two paths are one here
                if (col >= sea && rays.get(of[row]).cliff != rays.get(of[row + 1]).cliff) continue;   // (a beach beside a wall)
                if (flat(v0, v1, v2, v3) || past(v0) && past(v1) && past(v2) && past(v3) || turned(v0, v1, v3) && turned(v0, v3, v2) || dry(v0) && dry(v1) && dry(v2) && dry(v3)) continue;
                indices[indexCount++] = v0;
                indices[indexCount++] = v1;
                indices[indexCount++] = v3;
                indices[indexCount++] = v0;
                indices[indexCount++] = v3;
                indices[indexCount++] = v2;
            }
            if (rays.get(of[row]).cliff || rays.get(of[row + 1]).cliff) nook(first + row * cols + sea - 1, row * cols + sea - 1, cols);
        }
        seaward = sea;
        normals(first, cols, rows, sea, rays, close ? 1 : 3);
    }

    /** How many points of each row of the last sheet are the sea's; those on the sand come after them. */
    private int seaward;
    /** The path each row of a sheet is, or the first of the two between which it lies. */
    private int[] of = new int[256];
    /** So close to the viewer the sheet has twice as many rows, and four times as many still closer (blocks). */
    private static final double CLOSE = 10;

    /**
     * Rows between the paths close to the viewer, where a roller's clods are seen one by one and smaller than the paths lie
     * apart: the mean of the two beside. Then all the froth there is heaped up in clods from a step to a hand or two wide, round
     * on top with creases between them. Returns how many rows there are.
     */
    private int split(int first, int cols, int rows, int a, int sea, List<SurfField.Ray> rays, double t) {
        boolean rolls = false;
        for (int i = first * STRIDE + KIND, end = (first + cols * rows) * STRIDE; i < end && !rolls; i += STRIDE) rolls = vertices[i] > 0.52f && vertices[i] < 1;
        // (from high above none of it is close)
        double high = Math.max(0, eyeY - surfaceY - 3), near = CLOSE * CLOSE - high * high;
        if (!rolls || near <= 0) return rows;
        for (int row = 0; row < rows; row++) of[row] = use[a + row];
        int all = between(first, cols, rows, rays, Math.sqrt(near), 1);
        if (all == rows) return rows;
        all = between(first, cols, all, rays, Math.sqrt(Math.max(0, 0.36 * CLOSE * CLOSE - high * high)), 2);
        float[] v = vertices;
        for (int row = 0; row < all; row++) {
            SurfField.Ray r = rays.get(of[row]);
            double here = 1 - smooth01((Math.hypot(nearest(r, eyeX, eyeZ), high) - 0.55 * CLOSE) / (0.45 * CLOSE));
            if (here <= 0) continue;
            int line = (first + row * cols) * STRIDE;
            float bx = v[line + X], by = v[line + Y], bz = v[line + Z];
            for (int col = 1; col < sea - 1; col++) {
                int o = line + col * STRIDE, n = o + STRIDE;
                float ox = v[o + X], oy = v[o + Y], oz = v[o + Z];
                double tx = v[n + X] - bx, ty = v[n + Y] - by, tz = v[n + Z] - bz, flat = Math.hypot(tx, tz), tl = Math.hypot(flat, ty);
                bx = ox;
                by = oy;
                bz = oz;
                double much = here * smooth01((v[o + FOAM] - 0.5) / 0.3) * smooth01((oy + originY - surfaceY - 0.05) / 0.4) * smooth01((v[o + KIND] - 0.45) / 0.15);
                if (much <= 0 || flat < 1e-4 || v[o + KIND] >= 1) continue;
                // (right before the eye the corners between two rows would show)
                much *= 0.3 + 0.7 * smooth01((Math.hypot(ox + originX - eyeX, oz + originZ - eyeZ) - 1.5) / 3);
                double out = much * (0.18 * (Math.abs(SurfField.noise(v[o + U] / 0.95, v[o + V] / 0.8 + 1.3 * t, 40)) - 0.22) + 0.15 * (Math.abs(SurfField.noise(v[o + U] / 0.6 + 9, v[o + V] / 0.5 - 1.9 * t, 43)) - 0.22));
                v[o + X] -= (float) (out * ty / tl * tx / flat);
                v[o + Y] += (float) (out * flat / tl);
                v[o + Z] -= (float) (out * ty / tl * tz / flat);
            }
        }
        return all;
    }

    /** Lays a row between every two that are nearer to the viewer than this, on the curve through them and the next on either side. */
    private int between(int first, int cols, int rows, List<SurfField.Ray> rays, double within, int time) {
        int more = 0;
        if (nears.length < rows) nears = new boolean[2 * rows];
        for (int row = 0; row < rows; row++) {
            nears[row] = row > 0 && of[row] == of[row - 1] ? nears[row - 1] : nearest(rays.get(of[row]), eyeX, eyeZ) < within;
            if (row > 0 && nears[row] && nears[row - 1] && rays.get(of[row]).cliff == rays.get(of[row - 1]).cliff) more++;
        }
        if (more == 0) return rows;
        int all = rows + more;
        need(cols * all, (cols - 1) * (all - 1) * 6);
        if (way.length < cols * all) way = java.util.Arrays.copyOf(way, cols * all * 3 / 2);
        if (ahead.length < 2 * cols * all) ahead = java.util.Arrays.copyOf(ahead, 3 * cols * all);
        if (of.length < all) of = java.util.Arrays.copyOf(of, 2 * all);
        float[] v = vertices;
        int to = all - 1, next = -1;
        for (int row = rows - 1; row >= 0; row--) {
            int here = to--, high = (first + here * cols) * STRIDE;
            System.arraycopy(v, (first + row * cols) * STRIDE, v, high, cols * STRIDE);
            System.arraycopy(way, row * cols, way, here * cols, cols);
            System.arraycopy(ahead, 2 * row * cols, ahead, 2 * here * cols, 2 * cols);
            of[here] = of[row];
            boolean cliff = rays.get(of[row]).cliff;
            if (row > 0 && nears[row] && nears[row - 1] && cliff == rays.get(of[row - 1]).cliff) {
                int low = (first + (row - 1) * cols) * STRIDE, mid = (first + to * cols) * STRIDE;
                for (int i = 0; i < cols * STRIDE; i++) v[mid + i] = 0.5f * (v[low + i] + v[high + i]);
                // (a lip's mark is no number to be mixed: what lies half on a lip has it)
                for (int i = THICK; i < cols * STRIDE; i += STRIDE) if (v[low + i] < 0 != v[high + i] < 0) v[mid + i] = -0.5f * (Math.abs(v[low + i]) + Math.abs(v[high + i]));
                if (row > 1 && next >= 0 && rays.get(of[row - 2]).cliff == cliff && rays.get(of[next]).cliff == cliff) {
                    int before = low - cols * STRIDE, after = (first + next * cols) * STRIDE;
                    for (int o = 0; o < cols * STRIDE; o += STRIDE) {
                        float far = 0.1f * (Math.abs(v[high + o + X] - v[low + o + X]) + Math.abs(v[high + o + Y] - v[low + o + Y]) + Math.abs(v[high + o + Z] - v[low + o + Z]));
                        for (int q = X; q <= Z; q++) v[mid + o + q] += Math.clamp((v[low + o + q] + v[high + o + q] - v[before + o + q] - v[after + o + q]) / 16, -far, far);
                    }
                }
                for (int col = 0; col < cols; col++) {
                    // (a path of its own, but where the two beside it are one)
                    int one = way[(row - 1) * cols + col];
                    way[to * cols + col] = one == way[here * cols + col] ? one : -2 - 65536 * time - row;
                    for (int q = 0; q < 2; q++) ahead[2 * (to * cols + col) + q] = 0.5f * (ahead[2 * ((row - 1) * cols + col) + q] + ahead[2 * (here * cols + col) + q]);
                }
                of[to--] = of[row - 1];
            }
            next = here;
        }
        return all;
    }

    private boolean[] nears = new boolean[128];

    /** A face of still water that lies the wrong way round, between places far apart on two paths: others cover the water there. */
    private boolean turned(int a, int b, int c) {
        a *= STRIDE;
        b *= STRIDE;
        c *= STRIDE;
        if (vertices[a + KIND] + vertices[b + KIND] + vertices[c + KIND] > 0.03f) return false;
        return (vertices[b + Z] - vertices[a + Z]) * (vertices[c + X] - vertices[a + X]) - (vertices[b + X] - vertices[a + X]) * (vertices[c + Z] - vertices[a + Z]) > 0;
    }

    /** Further out than the surf reaches: the sheet is as flat as the water beneath it there. */
    private boolean past(int v) {
        v *= STRIDE;
        double x = vertices[v + X] + originX - eyeX, z = vertices[v + Z] + originZ - eyeZ;
        return x * x + z * z > (reach + 1) * (reach + 1);
    }

    /** The colour of the ground at a vertex, 0: not told. */
    int bedAt(int o) {
        if (field == null || field.bed == null || vertices[o + KIND] == RIVER) return 0;
        int x = (int) Math.floor(vertices[o + X] + originX) - field.ox, z = (int) Math.floor(vertices[o + Z] + originZ) - field.oz;
        return x < 0 || z < 0 || x >= SurfField.N || z >= SurfField.N ? 0 : field.bed[z * SurfField.N + x];
    }

    /**
     * The colour of ground under water in seven bits, from the colour the block has on a map: 32 times its kind (0 grey, 1 sandy,
     * 2 brown or red, 3 greenish) and 31 times the root of twice the light it sends back when wet, at least 1.
     */
    public static byte bed(int rgb) {
        double r = Math.pow((rgb >> 16 & 255) / 255.0, 2.2), g = Math.pow((rgb >> 8 & 255) / 255.0, 2.2), b = Math.pow((rgb & 255) / 255.0, 2.2);
        double most = Math.max(r, Math.max(g, b)), least = Math.min(r, Math.min(g, b)), light = 0.03 + 0.47 * Math.pow(0.21 * r + 0.72 * g + 0.07 * b, 0.85);
        int kind = most - least < 0.3 * most ? 0 : r < most || b > g ? 3 : (r - g) < 0.35 * (r - b) ? 1 : 2;
        return (byte) (32 * kind + Math.max(1, Math.min(31, Math.round(31 * Math.sqrt(2 * light)))));
    }

    /** The light the ground sends back for a {@link #bed}, as the packs read it (td_photon_surf_vertex.glsl); 0: sand. */
    static float[] bedColour(int bed) {
        if (bed == 0) return new float[]{0.44f, 0.42f, 0.30f};
        float light = (bed & 31) / 31f, l = 0.5f * light * light;
        return switch (bed >> 5) {
            case 0 -> new float[]{l, l, l};
            case 1 -> new float[]{1.05f * l, l, 0.71f * l};
            case 2 -> new float[]{1.45f * l, 0.92f * l, 0.55f * l};
            default -> new float[]{0.82f * l, 1.05f * l, 0.95f * l};
        };
    }

    /** Past the edge of the wet sand, where its shader draws nothing whatever its noise. */
    private boolean dry(int v) {
        v *= STRIDE;
        return vertices[v + KIND] == SAND && vertices[v + AIR] < -0.55f;
    }

    /** Whether a quad seen from above is no more than a line. (Two rows on one bent way have their points at different places of it: between them lies open water.) */
    private boolean line(int a, int b, int c, int d) {
        float[] v = vertices;
        a *= STRIDE;
        b *= STRIDE;
        c *= STRIDE;
        d *= STRIDE;
        float x = v[d + X] - v[a + X], z = v[d + Z] - v[a + Z];
        return Math.abs((v[b + X] - v[a + X]) * z - (v[b + Z] - v[a + Z]) * x) + Math.abs((v[c + X] - v[a + X]) * z - (v[c + Z] - v[a + Z]) * x) < 2e-4f;
    }

    /** A quad without a face (points that have run together at the ends of a path). */
    private boolean flat(int a, int b, int c, int d) {
        float[] v = vertices;
        a *= STRIDE;
        b *= STRIDE;
        c *= STRIDE;
        d *= STRIDE;
        return Math.abs(v[a] - v[b]) + Math.abs(v[a + 1] - v[b + 1]) + Math.abs(v[a + 2] - v[b + 2]) < 5e-5f
                && Math.abs(v[c] - v[d]) + Math.abs(v[c + 1] - v[d + 1]) + Math.abs(v[c + 2] - v[d + 2]) < 5e-5f;
    }

    /** The wave's points: along the path (blocks from the crest) and over the trough (of its height), into fx and fy; returns how far it is still a round hump. */
    private double shape(double p, double plunge, float h, float depth, float wind) {
        double p0 = table.firstStage();
        table.sample(Math.max(p, p0), plunge, fx, fy);
        for (int i = 0; i < P; i++) fx[i] *= Math.max(h, 0.05f);
        if (wind != 0 && p > -0.6 && p < 1.4) {
            // the lip is thrown further in a wind off the land, less far in one onto it (Feddersen and others 2023)
            float wall = fx[P - BreakerTable.FACE], more = (float) (0.2 * wind * plunge * smooth01((1.4 - p) / 0.4));
            for (int q = BreakerTable.REAR - 1; q < P - BreakerTable.FACE; q++) if (fx[q] > wall) fx[q] += (fx[q] - wall) * more;
        }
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
        return Math.max(0, old);
    }

    /** The points of a wave on one path before they are written: place, height, foam, air, thickness, kind, place laid out flat. */
    private static final int RUNS = BreakerTable.REAR * 6 / 10;   // from this point of its outline on a roller's foam runs with it
    private static final int EACH = 7, TIP = BreakerTable.REAR + BreakerTable.TOP - 1;
    private final double[] outline = new double[EACH * P], hold = new double[P];

    /** Half way from b to c on the curve through a, b, c, d (-1: none). */
    private static double between(double[] v, int a, int b, int c, int d) {
        if (a >= 0 && d >= 0) return (9 * (v[b] + v[c]) - v[a] - v[d]) / 16;
        if (a >= 0) return (6 * v[b] + 3 * v[c] - v[a]) / 8;
        if (d >= 0) return (3 * v[b] + 6 * v[c] - v[d]) / 8;
        return (v[b] + v[c]) / 2;
    }

    /** How far each of the wave's points lies ahead of where it would lie if the wave's surface were laid out flat (blocks). */
    private final double[] slip = new double[P];

    /**
     * Lays the wave's outline out flat for the foam's pattern, which would smear where the surface turns back under the lip.
     * From the trough behind to the lip's edge and from the trough ahead up the face and round the tube to that edge the
     * pattern is drawn out by a little more than half at most; what the surface is longer still is left out at the edge itself.
     * Once the lip has come down (p: time in falls of it) there is one skin of tumbling froth from the toe over the top to its
     * rear, nowhere drawn out, so that its clods are as long as they are wide on the steep sides too; the rest is spread over
     * the long back behind it.
     */
    private void lay(float h, double p) {
        int tip = TIP;
        double all = 0;
        for (int q = 1; q < P; q++) all += Math.hypot(fx[q] - fx[q - 1], (fy[q] - fy[q - 1]) * h);
        double tight = Math.max(0.62, Math.min(1, (fx[P - 1] - fx[0]) / Math.max(1e-6, all))), way = 0;
        slip[0] = slip[P - 1] = 0;
        for (int q = 1; q <= tip; q++) {
            way += tight * Math.hypot(fx[q] - fx[q - 1], (fy[q] - fy[q - 1]) * h);
            slip[q] = fx[q] - fx[0] - way;
        }
        way = 0;
        for (int q = P - 2; q > tip; q--) {
            way += tight * Math.hypot(fx[q] - fx[q + 1], (fy[q] - fy[q + 1]) * h);
            slip[q] = fx[q] - fx[P - 1] + way;
        }
        double down = smooth01((p - 0.9) / 0.6);
        if (down <= 0) return;
        way = 0;
        double more = 0;
        for (int q = P - 2; q >= RUNS; q--) {
            // (steep parts a little more: there the froth falls over itself in layers)
            way += Math.hypot(fx[q] - fx[q + 1], 1.4 * (fy[q] - fy[q + 1]) * h);
            more = down * (fx[q] - fx[P - 1] + way - slip[q]);
            slip[q] += more;
        }
        for (int q = 1; q < RUNS; q++) slip[q] += more * (fx[q] - fx[0]) / Math.max(1e-6, fx[RUNS] - fx[0]);
    }

    /**
     * How long a spilling wave takes until all its front is white water, in falls of a lip of its height. The bore stands
     * after several breaker depths (Stive 1984, the outer region of the surf zone); eight of them is our choice.
     */
    private static final double SPILLS = 12;

    /** Foam on the wave itself: the lip's edge as it throws, all of the front after it has come down. */
    private static float roller(double p, double plunge, int q) {
        float front = q >= BreakerTable.REAR - 2 ? 1f : (float) Math.pow(Math.max(0, (q - 2) / (double) BreakerTable.REAR), 2);
        double slow = 1 - plunge, after = smooth01((p - 1.0 - 2.0 * slow) / (0.35 + SPILLS * slow));
        // spilling: white water starts as a little at the crest and slides down the face, many times slower than a lip falls
        double spill = slow * smooth01((p + 0.3) / (0.6 + 0.5 * SPILLS * slow)) * (q >= BreakerTable.REAR - 1
                ? smooth01((1.6 * plunge + 2 / SPILLS * slow) * (p + 0.4) - (q - BreakerTable.REAR) / (double) (P - BreakerTable.REAR)) : front);
        double edge = q >= BreakerTable.REAR + 3 && q <= BreakerTable.REAR + BreakerTable.TOP ? 0.6 * smooth01((p - 0.1) / 0.5) * Math.pow((q - BreakerTable.REAR - 2) / (BreakerTable.TOP - 2.0), 1.5) : 0;
        return (float) Math.max(Math.max(after * front, spill), edge);
    }

    /** Foam and air bubbles a broken wave leaves, by the seconds since it passed (32 steps each). */
    private static final float[] LEFT_FOAM = new float[26 * 32 + 2], LEFT_AIR = new float[26 * 32 + 2];

    static {
        for (int i = 0; i < LEFT_FOAM.length; i++) {
            LEFT_FOAM[i] = (float) (0.62 * Math.exp(-i / 32.0 / 2.6) + 0.42 * Math.exp(-i / 32.0 / 13));
            LEFT_AIR[i] = (float) Math.exp(-i / 32.0 / 7);
        }
    }

    /**
     * How far a wave has carried the water, and the foam on it, towards the shore, by the seconds since its crest passed
     * (blocks). A solitary wave of height h moves the water by its volume over the depth, (16 d^3 h / 3)^(1/2) / (d + h)
     * (Munk 1949); a broken wave takes the water along at c h / (d + h) for about a second more. Until the next wave comes
     * all of it runs back, faster and faster, fastest just in front of that wave.
     */
    private double carried(double age, double h, double d, double broke) {
        h = Math.min(h, d + 0.1);
        if (h < 0.03) return 0;
        double c = Math.sqrt(field.sea.g() * (d + h)), w = Math.max(0.25, Math.min(1.5, 2 / Math.sqrt(0.75 * h / (d * d * d)) / c)), tp = field.sea.tp();
        if (age < -4 * w) return 0;
        double far = Math.min(5, 2.31 * Math.sqrt(d * d * d * h) / (d + h) + 1.2 * broke * c * h / (d + h)), pass = smooth01((age + w) / (2 * w));
        double back = 1 - Math.pow(Math.max(0, Math.min(1, (age - w) / (tp - w))), 1.8);
        return far * (pass * back - 0.35 * smooth01((age + 4 * w) / (3 * w)) * (1 - pass));
    }

    /** The smoothed depth of the still water at a place of a path. */
    private static float deep(SurfField.Ray r, double s) {
        int k = (int) Math.max(0, s);
        return k < r.shore ? (float) (r.deep[k] + (r.deep[k + 1] - r.deep[k]) * Math.max(0, s - k)) : r.deep[r.shore];
    }

    /** The way each vertex of a sheet's path runs there (x, z). */
    private float[] ahead = new float[0];

    private void ahead(int at, SurfField.Ray r, int k) {
        if (ahead.length < 2 * at + 2) ahead = java.util.Arrays.copyOf(ahead, 3 * at + 64);
        ahead[2 * at] = r.dx[k];
        ahead[2 * at + 1] = r.dz[k];
    }

    /** How far all the waves have carried the water at a place of a path. */
    private double carriedAll(SurfField.Ray r, double s, float time, List<SurfTrain.Wave> past, Front[] ps, int j, double t) {
        double moved = 0;
        for (int i = 0; i < ps.length && !r.cliff; i++) {
            double age = t - past.get(i).time - ps[i].late[j] - time;
            if (age > field.sea.tp()) break;
            double tb = ps[i].touch[j], broke = smooth01((time - r.timeShift - ps[i].tb[j] - 0.2 * tb) / (1.1 * tb));
            moved += carried(age, Math.min(ps[i].hb[j], ps[i].h0[j] * r.gain[(int) s]), Math.max(0.15, deep(r, s)), broke);
        }
        return moved;
    }

    /**
     * A roller is one body: its foam goes with the wave, not with the water under each place of it, or its pattern would be drawn out
     * to silk where the waves have just begun to carry the water along. How far (0..1) the next vertices belong to one, and how far
     * the water is carried at its crest.
     */
    private double held, heldAt;

    /** The furthest place along the path that has been written, and how far the water has been carried there. */
    private double drawnAt, drawnTo;

    /** Writes a vertex; adds the foam the waves before have left there. */
    private void put(int first, int row, int cols, int col, SurfField.Ray r, double s, float y, float white, float air, float thick, float kind, double slip,
                     List<SurfTrain.Wave> past, Front[] ps, int j, double t) {
        s = Math.max(0, Math.min(r.n - 1.001, s));
        int k = (int) s;
        float f = (float) (s - k);
        double x = r.x[k] + (r.x[k + 1] - r.x[k]) * f, z = r.z[k] + (r.z[k + 1] - r.z[k]) * f;
        float time = r.time[k] + (r.time[k + 1] - r.time[k]) * f + r.timeShift;
        float on = (float) drawn(r, Math.min(k, r.shore), x, z);
        if (foam) {
            for (int i = 0; i < ps.length; i++) {
                double age = t - past.get(i).time - ps[i].late[j] - time;
                if (age < -0.3) continue;
                if (age > 26) break;
                double tb = ps[i].touch[j], slow = 1 - ps[i].plunge[j], broke = smooth01((time - r.timeShift - ps[i].tb[j] - (0.7 + 1.3 * slow) * tb) / ((0.6 + 0.8 * SPILLS * slow) * tb));
                if (broke <= 0) continue;
                broke *= Math.min(1f, ps[i].hb[j] / 0.8f);
                int o = Math.min(LEFT_FOAM.length - 1, (int) (Math.max(0, age) * 32 * ps[i].quick[j]));
                white = Math.max(white, Math.min(1f, (float) broke * LEFT_FOAM[o]));
                air = Math.max(air, (float) broke * LEFT_AIR[o]);
            }
        }
        double moved = held >= 1 ? 0 : carriedAll(r, s, time, past, ps, j, t);
        if (held > 0) moved += (heldAt - moved) * held;
        moved *= on;
        // (foam is drawn out to twice its length at most and pushed together to two thirds: where one wave reaches further than
        // the next its threads would become straight bars, and between the foam behind a roller and the roller long hairs)
        double flat = s - slip;
        if (col > 0) {
            double on2 = Math.max(0, flat - drawnAt);
            moved = Math.max(drawnTo - 0.5 * on2, Math.min(drawnTo + 0.5 * on2, moved));
        }
        if (col == 0 || flat > drawnAt) {
            drawnAt = flat;
            drawnTo = moved;
        }
        moved += slip;
        // where waves break the water is never clear: sand and bubbles
        // (told by the depth alone: paths that converge would show as rays that run out to sea)
        air = Math.max(air, (float) (0.38 * smooth01((Math.min(1.1f, r.gain[k]) * field.sea.hs() / (0.82 * Math.max(0.05, r.depth[k])) - 0.75) / 0.5)));
        // (nor is the lip sandy, which is drawn out of the clear water of the face: there is less water behind it than down to the ground)
        air *= 1 - (1 - white) * (float) smooth01((deep(r, s) + y - thick) / 0.5 - 0.4);
        // the part of each wave that a rock face throws back
        if (r.cliff) {
            for (int i = 0; i < ps.length && i < 3; i++) {
                double home = r.time[r.shore] + r.timeShift, back = home - (t - past.get(i).time - ps[i].late[j] - home);
                if (back > home || back < r.time[0]) continue;
                double sr = place(r, back), d = (s - sr) / 3.0, sc = 1 / Math.cosh(Math.min(20, Math.abs(d)));
                y += (float) (0.45 * ps[i].h0[j] * smooth01((home - back) / 0.45) * sc * sc * Math.exp(-(r.shore - sr) / 22));
                // what was thrown up comes down white in front of the wall
                double off = r.shore - s, down = t - past.get(i).time - ps[i].late[j] - home - 0.25 - off / 6;
                if (foam && down > 0 && off < 24) {
                    int o = Math.min(LEFT_FOAM.length - 1, (int) (down * 32 * ps[i].quick[j]));
                    double most = Math.min(1, ps[i].h0[j] / 0.7) * Math.exp(-off * off / Math.pow(2 + 3 * ps[i].h0[j], 2)) * smooth01(down / 0.4);
                    // (each wave stirs it up again before it is gone)
                    white = Math.max(white, Math.min(1f, (float) most * (LEFT_FOAM[o] + 0.25f * LEFT_AIR[o])));
                    air = Math.max(air, (float) most * LEFT_AIR[o]);
                }
            }
        }
        // (while the water runs up the sand the sea stands as high at the shore line as the sheet that comes out of it)
        if (!r.cliff && s > r.shore - 2 && stands[row] > 0) {
            float near = (float) smooth01((s - r.shore + 2) / 2);
            y = Math.max(y, stands[row] * near);
            if (foam) white = Math.max(white, white0[row] * near * Math.min(1, 5 * thick0[row]) * (float) Math.exp(-0.5 * up[row]));
        }
        // (sand that stands out of the water before the shore line has the water over it, too)
        y = Math.max(y, k < r.shore ? Math.max(r.bare[k], r.bare[k + 1]) : r.bare[r.shore]) * on;
        float deep = deep(r, s);
        // (between two steps it is on the other's way only if the next step is, too)
        way[row * cols + col] = r.way[f > 1e-4f ? k + 1 : k];
        ahead(row * cols + col, r, k);
        int v = (first + row * cols + col) * STRIDE;
        vertices[v + X] = (float) (x - originX);
        // (neighbours differ by a hair, so that sheets of two shores that lie over each other are never at the same height)
        vertices[v + Y] = (float) (surfaceY + LIFT + 0.006 * (r.index & 1) + 0.003 * (r.chain & 3) + y - originY);
        vertices[v + Z] = (float) (z - originZ);
        vertices[v + FOAM] = white * on;
        vertices[v + AIR] = air * on;
        float deepest = Math.min(thick, deep + Math.max(0, y));
        // (below 0: of a thrown lip, for whose kind the shaders would take any crest that fades out at the sheet's border)
        vertices[v + THICK] = kind > 0 && kind < 0.345f || kind < 0.4999f && y > 0.2f ? -deepest : deepest;
        vertices[v + KIND] = kind * on;
        vertices[v + U] = (float) r.along;
        // (the way over the surface, for the foam's pattern)
        vertices[v + V] = (float) (s - moved);
        vertices[v + DX] = (float) (moved * r.dx[k]);
        vertices[v + DZ] = (float) (moved * r.dz[k]);
    }

    /** How far the water is up the sand on each path of a sheet, how far it was, how thick, how white and how high its wave was. */
    private float[] up = new float[64], wet = up.clone(), thick0 = up.clone(), white0 = up.clone(), high = up.clone(), run0 = up.clone(), climbs = up.clone(), step = up.clone(), stands = up.clone(), sharp = up.clone(), next = up.clone(), white1 = up.clone();
    /** Which wave's front it is, told by a number of 0..4: every wave's line is another one. */
    private float[] whose = up.clone();

    /** Works them out; returns the furthest wet place. */
    private double runUp(List<SurfField.Ray> rays, int a, int rows, List<SurfTrain.Wave> past, Front[] ps, double t) {
        if (up.length < rows) {
            up = new float[rows * 2];
            wet = new float[rows * 2];
            thick0 = new float[rows * 2];
            white0 = new float[rows * 2];
            high = new float[rows * 2];
            run0 = new float[rows * 2];
            climbs = new float[rows * 2];
            step = new float[rows * 2];
            stands = new float[rows * 2];
            sharp = new float[rows * 2];
            next = new float[rows * 2];
            white1 = new float[rows * 2];
            whose = new float[rows * 2];
        }
        double g = field.sea.g(), l0 = g * field.sea.tp() * field.sea.tp() / (2 * Math.PI);
        for (int row = 0; row < rows; row++) {
            int j = use[a + row];
            SurfField.Ray r = rays.get(j);
            double home = r.time[r.shore] + r.timeShift, on = drawn(r, r.shore, r.x[r.shore], r.z[r.shore]);
            double reach = 0, film = 0, thick = 0, edge = 0, h1 = 0, furthest = 0, climb = 0, sent = 0, blunt = 1, behind = 0, froth = 0;
            whose[row] = 0;
            for (int i = 0; i < ps.length && r.cliff; i++) {
                // up the wall like something thrown, more slowly down again, where it drains from the rock
                double age = t - past.get(i).time - ps[i].late[j] - home + 0.15, h0 = ps[i].h0[j] * on;
                if (age < 0 || h0 < 0.12) continue;
                double top = h0 * (1.35 + 0.8 * SurfField.noise(r.along / 4.5 + past.get(i).id * 3.3, past.get(i).id * 2.1, 33)), u0 = Math.sqrt(2 * g * top), rise = u0 / g;
                double y = age < rise ? u0 * age - 0.5 * g * age * age : top * (1 - smooth01((age - rise) / (2.2 * rise)));
                film = Math.max(film, age < rise ? y : top * (1 - 0.6 * smooth01((age - rise) / 18)));
                if (y > climb) {
                    climb = y;
                    furthest = top;
                    edge = Math.min(1, h0 / 0.4) * (age < rise ? 1 : 1 - 0.45 * smooth01((age - rise) / (2 * rise)));
                }
            }
            for (int i = 0; i < ps.length && !r.cliff; i++) {
                double age = t - past.get(i).time - ps[i].late[j] - home + ps[i].lead[j];
                // (its toe is torn: a clot comes a little earlier here than there)
                age += 0.14 * SurfField.noise(r.along / 2.1 + past.get(i).id * 1.93, past.get(i).id * 4.7, 35) * smooth01(3 * ps[i].h0[j]);
                if (age < 0) continue;
                double h0 = Math.max(0.02, ps[i].h0[j]), b = r.beach;
                double run = height(h0, b, l0);
                // the front runs up in tongues, others with every wave (the small ones the shader draws)
                run *= 1 + 0.26 * SurfField.noise(r.along / 6.5 + past.get(i).id * 2.71, past.get(i).id * 1.37, 31);
                run = Math.min(run, 1.4 * h0 + 0.1) * on;
                double u0 = Math.sqrt(2 * g * run), top = u0 / (g * b);   // time to the highest point
                double x = u0 * age - 0.5 * g * b * age * age, on1 = Math.min(1, age / Math.max(top, 0.1)), fresh = age < top ? 1 : Math.max(0.25, 1 - (age - top) / 4);
                // (its line starts out even and draws out into rounded tongues on the way)
                double lobe = Math.min(2.2, 0.22 * run / b) * on1 * Math.sqrt(on1) * tongues(r.along, past.get(i).id);
                if (x > 0) x = Math.max(0.05 * x, x + lobe);
                double most = age < top ? x : run / b + lobe;
                most *= 1 - 0.75 * smooth01((age - top) / 18);
                film = Math.max(film, most);
                if (x > reach) {
                    // (the wave before, whose front the new one has overtaken, is gone in it)
                    behind = 0;
                    reach = x;
                    sent = u0 * age;
                    furthest = run / b;
                    h1 = h0;
                    thick = 0.28 * Math.min(1, h0) * Math.max(0, 1 - 0.45 * age / Math.max(top, 0.1));
                    edge = fresh;
                    // (blunt as long as it runs up; on its way back it drains away in a wedge)
                    blunt = 0.7 + 0.9 * smooth01((age / Math.max(top, 0.1) - 0.7) / 0.6);
                    whose[row] = (float) (4 * frac(past.get(i).id * 0.6180339887));
                } else if (x > behind && age < top) {
                    // (a new wave comes up through what runs back of the one before)
                    behind = x;
                    froth = Math.min(1, h0 / 0.4);
                }
            }
            if (!r.cliff && past.size() > 0) {
                // the sand does not dry between two waves: it stays wet as far as a middling one comes
                double h0 = Math.max(0.02, 0.6 * field.sea.hs() * r.edge);
                film = Math.max(film, Math.min(height(h0, r.beach, l0) * (1 + 0.26 * SurfField.noise(r.along / 9.5, 4.7, 34)), 1.4 * h0 + 0.1) * on / r.beach);
            }
            if (!r.cliff && field.rough != null) {
                // (grass and plants brake it)
                double deep = braked(r);
                reach = field.through(r, reach, deep);
                film = field.through(r, film, deep);
                furthest = field.through(r, furthest, deep);
                behind = field.through(r, behind, deep);
            }
            double land = Math.max(0, Math.min(r.land, LAND - 3)), low = 0;
            // (the lowest sand: where the line cuts through a block of water it begins a step further on)
            for (int k = 0; k < 3 && low <= 0; k++) low = Math.max(0, r.ground[Math.min(r.n - 1, r.shore + k)]);
            if (!r.cliff && past.size() > 0 && low < 0.40) {
                // Between two waves, too, the water laps over the lowest sand: where waves break they hold the sea higher at the shore than
                // it is outside (the set-up, Stockdon et al. 2006), and what is left of them never lies still.
                double hs = field.sea.hs() * r.edge, brim = 0.35 * r.beach * Math.sqrt(hs * l0) + 0.15 * hs, laps = smooth01((brim - low) / 0.12 + 0.5) * on;
                double lap = laps * (0.62 + 0.38 * SurfField.noise(r.along / 2.9, t * 0.23, 36));
                if (lap > reach) {
                    reach = lap;
                    furthest = Math.max(furthest, lap);
                    edge = Math.max(edge, 0.12);
                }
                thick = Math.max(thick, 0.02 * laps);
                film = Math.max(film, lap);
            }
            step[row] = (float) (0.35f + Math.min(Math.max(reach, film), land) * r.beach * 1.2);
            // (before a step it rises until it runs over its top; when the front is some steps up the sand it has sunk again)
            double top0 = Math.max(0, r.ground[r.shore]), over = Math.max(0, top0 - 0.40) / (1.2 * Math.max(r.beach, 1e-3));
            // (at a step it is up at the top just when the front runs over it: one surface with the water there)
            double up1 = Math.min(top0, sent * r.beach * 1.2 * (top0 >= 0.40 ? top0 / (top0 - 0.40 + 1e-3) : 1)), front = r.cliff ? 0 : overSteps(r, Math.min(reach, land));
            stands[row] = (float) (r.cliff ? 0 : Math.min(1, 3 * sent) * (1 - smooth01((sent - over - 2) / 5)) * (up1 + thick * risen(r, front)));
            // (one surface with the water that lies on the sand, not a step up to it)
            if (!r.cliff && low < 0.40) stands[row] = (float) Math.max(stands[row], (low + thick) * smooth01(reach / 0.5));
            up[row] = (float) (r.cliff ? Math.min(reach, land) : front);
            wet[row] = (float) (r.cliff ? film : overSteps(r, Math.min(film, land)));
            thick0[row] = (float) thick;
            white0[row] = (float) (edge * on);
            high[row] = (float) h1;
            run0[row] = (float) furthest;
            sharp[row] = (float) blunt;
            next[row] = (float) (r.cliff ? 0 : overSteps(r, Math.min(behind, land)));
            white1[row] = (float) (froth * on);
            climbs[row] = (float) climb;
        }
        // one line from path to path, whichever wave was the last on each
        double most = 0;
        for (float[] f : new float[][]{up, wet, thick0, white0, high, run0, climbs, step, stands, sharp, next, white1}) {
            for (int pass = 0; pass < 2; pass++) {
                float before = f[0];
                for (int i = 0; i < rows; i++) {
                    float here = f[i];
                    f[i] = 0.25f * before + 0.5f * here + 0.25f * f[Math.min(rows - 1, i + 1)];
                    before = here;
                }
            }
        }
        for (int i = 0; i < rows; i++) most = Math.max(most, rays.get(use[a + i]).cliff ? wet[i] > 0.05f ? 5 : 0 : wet[i]);
        return most;
    }

    /** How deep the water is that runs up this shore, where plants brake it (blocks): our own choice, a fifth of the waves' height. */
    private double braked(SurfField.Ray r) {
        return Math.max(0.05, 0.2 * Math.min(1, field.sea.hs() * r.edge));
    }

    private static double frac(double x) {
        return x - Math.floor(x);
    }

    /**
     * The line in which water runs out over sand: rounded tongues towards the land, no two as wide or as long, that meet in notches
     * (-0.5..0.5); others for every wave.
     */
    private static double tongues(double along, long wave) {
        double q = along / 4.6 + frac(wave * 0.7548776662) * 31;
        q += 0.45 * SurfField.noise(q * 0.8, wave * 1.37, 37);
        double i = Math.floor(q), p = 2 * (q - i) - 1;
        return (1 - p * p) * (0.45 + 0.55 * (0.5 + 0.5 * SurfField.noise(i + 0.5, wave * 2.71 + 0.5, 38))) - 0.5;
    }

    /** How high a wave of height h0 runs up a beach of slope b (blocks): Stockdon et al. (2006), for the higher waves, scaled to this one's height. */
    private static double height(double h0, double b, double l0) {
        return 1.1 * (0.35 * b * Math.sqrt(h0 * l0) + 0.5 * Math.sqrt(h0 * l0 * (0.563 * b * b + 0.004)));
    }

    /**
     * How far water comes that would run up {@code reach} blocks of an even slope, where the ground goes up in steps: at each it
     * waits until it stands high enough, then it runs on over the block's top and catches up.
     */
    private static double overSteps(SurfField.Ray r, double reach) {
        double held = 0, from = 0;
        for (int k = 0; k < reach; k++) {
            double need = (r.ground[Math.min(r.n - 1, r.shore + k)] - 0.40) / (1.2 * Math.max(r.beach, 1e-3));
            if (need > held) {
                if (need >= reach) return Math.min(reach, k + 0.1);
                held = need;
                from = k;
            }
            if (k - from > 3 * (reach - held)) return from + 3 * (reach - held);
        }
        return Math.min(reach, held > 0 ? from + 3 * (reach - held) : reach);
    }

    /**
     * How much of its thickness the water has at the edge of a step that stands at the shore line (0..1), when its front has come
     * {@code reach} blocks: none as long as it waits before the step (else it would stand on the sand as a wall, a curtain's
     * back), all of it a block and a half further on. Without a step there it always has all of it.
     */
    private static double risen(SurfField.Ray r, double reach) {
        for (int k = 0; k < 3; k++) {
            float g = r.ground[Math.min(r.n - 1, r.shore + k)];
            if (g > 0) return g < 0.40f ? 1 : smooth01((reach - k - 0.1) / 1.5);
        }
        return 1;
    }

    /**
     * The water on the sand: the front's run up and back, the film it leaves. Only what the path knows of it, the ground's
     * steps left out: {@link #gather} and {@link #film} lay it onto the blocks. In NX the way from the shore line, in NY how
     * high a step may be that it gets over; Y is the water's own thickness.
     */
    private void swash(int first, int row, int cols, int col, int land, SurfField.Ray r, int j, double t) {
        if (r.cliff) {
            climb(first, row, cols, col, land, r);
            return;
        }
        double reach = up[row], film = wet[row], end = film, risen = risen(r, reach), risen1 = risen(r, next[row]);
        float climb = step[row];
        for (int k = -1; k <= land; k++) {
            // (from a little before the shore line, for the blocks that lie across it)
            double s = k < 0 ? -1.5 : Math.min(k, Math.max(FILLED, film + 1.5)), sr = Math.max(0, Math.min(r.n - 1.001, r.shore + s));
            // a wall: the water goes to its foot
            if (k >= 0 && end == film && r.ground[(int) Math.min(r.n - 1, Math.round(sr))] > climb + 0.05f) end = Math.min(film, s + 0.6);
            double d = reach > 0.01 ? Math.max(0, Math.min(1, 1 - s / reach)) : 0, e = (reach - s) / 1.1;
            float y = (float) (risen * thick0[row] * Math.pow(d, sharp[row])), white = 0;
            // (a little beyond the front, too: where it really ends the shaders draw)
            if (e > -1) {
                white = (float) (white0[row] * Math.exp(-Math.max(0, e) * 0.55));
                // (the front carries a roll of foam)
                y += (float) (risen * 0.03 * white0[row] * Math.min(1, high[row]) * Math.exp(-(e - 0.4) * (e - 0.4) * 5));
            }
            double e1 = (next[row] - s) / 1.1;
            if (next[row] > 0.05 && e1 > -0.4) {
                white = Math.max(white, (float) (white1[row] * Math.exp(-Math.max(0, e1) * 0.55) * smooth01((e1 + 0.4) / 0.4)));
                y += (float) (risen1 * 0.07 * white1[row] * Math.exp(-(e1 - 0.5) * (e1 - 0.5) * 3));
            }
            // what the water leaves on the sand on its way back
            white = Math.max(white, (float) (white0[row] * Math.max(0.24 * d, 0.13 * smooth01((film - s) / 2))));
            int kk = (int) sr;
            ahead(row * cols + col, r, kk);
            int v = (first + row * cols + col++) * STRIDE;
            float f = (float) (sr - kk);
            vertices[v + X] = (float) (r.x[kk] + (r.x[kk + 1] - r.x[kk]) * f - originX);
            vertices[v + Y] = y;
            vertices[v + Z] = (float) (r.z[kk] + (r.z[kk + 1] - r.z[kk]) * f - originZ);
            vertices[v + FOAM] = foam ? white : 0;
            vertices[v + AIR] = (float) Math.max(-1.5, Math.min(4, end - s));
            vertices[v + THICK] = 0.02f + (float) (0.28 * thick0[row] * d);
            vertices[v + KIND] = SAND;
            vertices[v + U] = (float) r.along;
            vertices[v + DX] = (float) (reach - s);
            vertices[v + DZ] = whose[row];
            // its foam goes with the water: a place in the sheet keeps its share of the way to the front
            vertices[v + V] = (float) (r.shore + (s <= reach ? s * run0[row] / Math.max(reach, 0.4) : run0[row] * Math.min(1, reach / 0.4) + s - reach));
            vertices[v + NX] = (float) s;
            vertices[v + NY] = climb;
        }
    }

    /** What the paths tell of the water on the sand at the blocks' corners round the viewer: where each corner's numbers are (1 + place), and them. */
    private int[] corners = new int[0];
    private float[] told = new float[1 << 12];
    private int[] cornerAt = new int[1 << 9];
    /** Whether a corner belongs to a block of the sea, too: there the water on the sand stands exactly as high as the sea. */
    private boolean[] shared = new boolean[1 << 9];
    private int cornerCount, cornersWide;
    private static final int[] TOLD = {AIR, Y, FOAM, THICK, U, V, NX, NY, DX, DZ};
    /** And what they tell of the sea's edge on the shore line there. */
    private static final int[] EDGE = {Y, FOAM, AIR, THICK, KIND, V, DX, DZ};
    private static final int EACH_CORNER = TOLD.length + EDGE.length;

    private void noFilm() {
        cornersWide = 2 * ((int) Math.ceil(reach) + 6) + 1;
        if (corners.length != cornersWide * cornersWide) corners = new int[cornersWide * cornersWide];
        else java.util.Arrays.fill(corners, 0);
        cornerCount = 0;
    }

    /** Behind the line between two paths of which one ends at a wall: no water on sand there, but the sea in the nooks. */
    private void nook(int edge, int at, int cols) {
        need(6, 0);
        for (int i = 0; i < 6; i++) {
            int e = (edge + i / 3 * cols) * STRIDE, w = 2 * (at + i / 3 * cols), v = (vertexCount + i) * STRIDE;
            float s = i % 3 == 0 ? -1.5f : i % 3 == 1 ? 0 : FILLED;
            java.util.Arrays.fill(vertices, v, v + STRIDE, 0);
            vertices[v + X] = vertices[e + X] + s * ahead[w];
            vertices[v + Z] = vertices[e + Z] + s * ahead[w + 1];
            vertices[v + U] = vertices[e + U];
            vertices[v + AIR] = -1.5f;
            vertices[v + DX] = -SurfVertices.WAY;
            vertices[v + NX] = s;
        }
        for (int i = 0; i < 2; i++) {
            int v = vertexCount + i;
            gather(v, v + 1, v + 4, edge, edge, edge + cols);
            gather(v, v + 4, v + 3, edge, edge + cols, edge + cols);
        }
    }

    /** Takes over at the blocks' corners what the four places of two paths tell that lie round them (and the sea's edge on their paths); the wettest where several do. */
    private void gather(int a, int b, int c, int ea, int eb, int ec) {
        float[] v = vertices;
        a *= STRIDE;
        b *= STRIDE;
        c *= STRIDE;
        ea *= STRIDE;
        eb *= STRIDE;
        ec *= STRIDE;
        float ax = v[a + X], az = v[a + Z], bx = v[b + X] - ax, bz = v[b + Z] - az, cx = v[c + X] - ax, cz = v[c + Z] - az, det = bx * cz - bz * cx;
        if (Math.abs(det) < 1e-5f) return;
        int half = cornersWide / 2, x0 = (int) Math.ceil(ax + Math.min(0, Math.min(bx, cx)) - 1e-3), x1 = (int) Math.floor(ax + Math.max(0, Math.max(bx, cx)) + 1e-3);
        int z0 = (int) Math.ceil(az + Math.min(0, Math.min(bz, cz)) - 1e-3), z1 = (int) Math.floor(az + Math.max(0, Math.max(bz, cz)) + 1e-3);
        for (int z = Math.max(-half, z0); z <= Math.min(half, z1); z++) {
            for (int x = Math.max(-half, x0); x <= Math.min(half, x1); x++) {
                float p = ((x - ax) * cz - (z - az) * cx) / det, q = (bx * (z - az) - bz * (x - ax)) / det;
                if (p < -1e-3f || q < -1e-3f || p + q > 1.001f) continue;
                int at = (z + half) * cornersWide + x + half, o = corners[at] - 1;
                float wet = v[a + AIR] + p * (v[b + AIR] - v[a + AIR]) + q * (v[c + AIR] - v[a + AIR]);
                if (o < 0) {
                    o = cornerCount++;
                    corners[at] = o + 1;
                    if (told.length < cornerCount * EACH_CORNER) told = java.util.Arrays.copyOf(told, told.length * 2);
                    if (cornerAt.length < cornerCount) cornerAt = java.util.Arrays.copyOf(cornerAt, cornerAt.length * 2);
                    cornerAt[o] = at;
                } else if (told[o * EACH_CORNER] >= wet) continue;
                for (int i = 0; i < TOLD.length; i++) {
                    float here = v[a + TOLD[i]];
                    told[o * EACH_CORNER + i] = here + p * (v[b + TOLD[i]] - here) + q * (v[c + TOLD[i]] - here);
                }
                for (int i = 0; i < EDGE.length; i++) {
                    float here = v[ea + EDGE[i]], there = v[eb + EDGE[i]], then = v[ec + EDGE[i]];
                    if (EDGE[i] == THICK) {   // (a lip's mark is no number to be mixed)
                        here = Math.abs(here);
                        there = Math.abs(there);
                        then = Math.abs(then);
                    }
                    told[o * EACH_CORNER + TOLD.length + i] = here + p * (there - here) + q * (then - here);
                }
            }
        }
    }

    private int corner(int x, int z) {
        return x < 0 || z < 0 || x >= cornersWide || z >= cornersWide ? -1 : corners[z * cornersWide + x] - 1;
    }

    private static final int[] RIGHT = {0, 1, 1, 0}, ON = {0, 0, 1, 1};

    /** After which share of the way the water runs up a third is left of the foam it brought from the sea (our own choice). */
    private static final double CARRIED = 0.35;

    /** How far the water of {@link #fill} reaches under the sheet's edge (blocks), whose line runs in other corners than its own. */
    private static final float UNDER = 0.1f;

    /**
     * Lays the water onto the sand's blocks: their tops, and their sides where it goes up or down a step. Where the shore's
     * blocks of water stand out over the line, which is smooth, it fills them as high as the sea stands at the line.
     */
    private void film() {
        int half = cornersWide / 2;
        int[] at = new int[4];
        // (the foam the sea brings to the line goes on over the sand with the water that crosses it: the further, the further that
        // runs up, here more, there less, so that the white does not end along the line)
        for (int i = 0; i < cornerCount; i++) {
            int o = i * EACH_CORNER;
            float in = Math.max(0, told[o + 6]), ends = told[o + 8], sea = Math.max(told[o + TOLD.length + 1], told[o + TOLD.length + 2]);
            if (sea <= told[o + 2] || ends <= -0.5f) continue;
            double far = 1.6 + CARRIED * Math.max(0, ends + in) * (1 + 0.7 * SurfField.noise(told[o + 4] / 5.2, told[o + 9] * 1.7, 39));
            told[o + 2] = Math.max(told[o + 2], sea * (float) (Math.exp(-in / far) * smooth01(ends + 0.5)));
        }
        if (shared.length < cornerCount) shared = new boolean[cornerAt.length];
        for (int i = 0; i < cornerCount; i++) {
            shared[i] = told[i * EACH_CORNER + 6] < 1;
            double x = originX + cornerAt[i] % cornersWide - half, z = originZ + cornerAt[i] / cornersWide - half;
            for (int q = 0; q < 4 && !shared[i]; q++) shared[i] = field.groundAt(x + RIGHT[q] - 0.5, z + ON[q] - 0.5) < -0.05f;
        }
        for (int i = 0; i < cornerCount; i++) {
            int x = cornerAt[i] % cornersWide, z = cornerAt[i] / cornersWide;
            boolean all = true;
            float wettest = -9, climb = 0, nearest = 9, landward = -9;
            for (int q = 0; q < 4 && all; q++) {
                at[q] = corner(x + RIGHT[q], z + ON[q]) * EACH_CORNER;
                all = at[q] >= 0;
                if (!all) break;
                wettest = Math.max(wettest, told[at[q]]);
                nearest = Math.min(nearest, told[at[q] + 6]);
                landward = Math.max(landward, told[at[q] + 6]);
                climb = Math.max(climb, told[at[q] + 7]);
            }
            if (!all || landward <= 0) continue;
            double cx = originX + x - half + 0.5, cz = originZ + z - half + 0.5;
            float ground = field.groundAt(cx, cz);
            if (Float.isNaN(ground) || ground > climb + 0.05f) continue;
            need(21, 36);
            if (ground < -0.05f) {
                if (nearest < FILLED) fill(at, x - half, z - half);
                continue;
            }
            if (wettest < -0.55f) continue;
            // its sides go down where the sand (or the sea, a tenth of a block lower) lies lower; to them reaches the top
            for (int q = 0; q < 4; q++) {
                int o = at[q], p = at[(q + 1) & 3];
                float next = field.groundAt(cx + OUT_X[q], cz + OUT_Z[q]);
                side[q] = !(told[o + 6] < 0 && told[p + 6] < 0 || told[o] < 0 && told[p] < 0 || Float.isNaN(next) || ground - next < 0.4f);
                below[q] = Math.max(next, -0.05f);
                // (the sea before it stands as high as the water on the block: one surface, no side)
                if (side[q] && next < -0.05f && stands(o) >= ground + told[o + 1] - 1e-3f && stands(p) >= ground + told[p + 1] - 1e-3f) side[q] = false;
            }
            int from = vertexCount;
            // (cut off along the shore line, up to which the sea's own sheet goes, or a little under it where both are one surface)
            float under = ground < 0.40f ? UNDER : 0;
            for (int q = 0; q < 4; q++) {
                int o = at[q], p = at[(q + 1) & 3], l = (q + 3) & 3;
                float s = told[o + 6] + under, n = told[p + 6] + under, x0 = x + RIGHT[q] - half, z0 = z + ON[q] - half, outX = side[q] ? OFF * OUT_X[q] : 0, outZ = side[q] ? OFF * OUT_Z[q] : 0;
                if (s >= 0) lay(o, o, 0, x0 + outX + (side[l] ? OFF * OUT_X[l] : 0), z0 + outZ + (side[l] ? OFF * OUT_Z[l] : 0), ground, 0, 0, true);
                if (s >= 0 != n >= 0) {
                    float f = s / (s - n);
                    lay(o, p, f, x0 + f * (RIGHT[(q + 1) & 3] - RIGHT[q]) + outX, z0 + f * (ON[(q + 1) & 3] - ON[q]) + outZ, ground, 0, 0, true);
                }
            }
            face(from);
            for (int q = 0; q < 4; q++) {
                if (!side[q]) continue;
                int o = at[q], p = at[(q + 1) & 3], dx = OUT_X[q], dz = OUT_Z[q];
                float s = told[o + 6], n = told[p + 6], a = s < 0 ? s / (s - n) : 0, b = n < 0 ? s / (s - n) : 1;
                float x0 = x + RIGHT[q] - half + OFF * dx, z0 = z + ON[q] - half + OFF * dz, wx = RIGHT[(q + 1) & 3] - RIGHT[q], wz = ON[(q + 1) & 3] - ON[q];
                from = vertexCount;
                lay(o, p, a, x0 + a * wx, z0 + a * wz, ground, dx, dz, true);
                lay(o, p, b, x0 + b * wx, z0 + b * wz, ground, dx, dz, true);
                lay(o, p, b, x0 + b * wx, z0 + b * wz, below[q], dx, dz, false);
                lay(o, p, a, x0 + a * wx, z0 + a * wz, below[q], dx, dz, false);
                face(from);
            }
        }
    }

    /** The four sides of a block: which way they look, whether water runs down them, and how far; and how far it stands off (blocks). */
    private static final int[] OUT_X = {0, 1, 0, -1}, OUT_Z = {-1, 0, 1, 0};
    private static final float OFF = 0.012f;
    private final boolean[] side = new boolean[4];
    private final float[] below = new float[4];

    /** So far behind the line the water still stands higher than the still sea (blocks). */
    private static final float FILLED = 3;

    /** The sea in a block that lies on the land's side of the line, or partly so. */
    private void fill(int[] at, int x, int z) {
        int from = vertexCount;
        for (int q = 0; q < 4; q++) {
            int o = at[q], p = at[(q + 1) & 3];
            float s = told[o + 6] + UNDER, n = told[p + 6] + UNDER;
            if (s >= 0) sea(o, o, 0, x + RIGHT[q], z + ON[q]);
            if (s >= 0 != n >= 0) {
                float f = s / (s - n);
                sea(o, p, f, x + RIGHT[q] + f * (RIGHT[(q + 1) & 3] - RIGHT[q]), z + ON[q] + f * (ON[(q + 1) & 3] - ON[q]));
            }
        }
        face(from);
    }

    /** How high the sea stands at a corner (over its still surface): as on the line, further in as high as the water on the sand is thick. */
    private float stands(int o) {
        float edge = Math.min(0.5f, told[o + TOLD.length] - (float) (surfaceY - originY) - LIFT);
        return Math.max(told[o + 1], edge * (float) (1 - smooth01((told[o + 6] - 1) / (FILLED - 1))));
    }

    /** A point of it: the sea's edge goes on as it is on the line. */
    private void sea(int o, int p, float f, float x, float z) {
        int v = vertexCount++ * STRIDE;
        for (int i = 0; i < EDGE.length; i++) vertices[v + EDGE[i]] = told[o + TOLD.length + i] + f * (told[p + TOLD.length + i] - told[o + TOLD.length + i]);
        float s = told[o + 6] + f * (told[p + 6] - told[o + 6]);
        vertices[v + X] = x;
        vertices[v + Z] = z;
        vertices[v + Y] = (float) (surfaceY - originY) + LIFT + stands(o) + f * (stands(p) - stands(o)) - 0.02f * Math.min(1, Math.max(0, -s / UNDER));
        vertices[v + U] = told[o + 4] + f * (told[p + 4] - told[o + 4]);
        vertices[v + V] += s;
        int half = cornersWide / 2, i = Math.round(x) + half, j = Math.round(z) + half, w = corner(i - 1, j), e = corner(i + 1, j), n = corner(i, j - 1), d = corner(i, j + 1);
        vertices[v + NX] = w >= 0 && e >= 0 ? 0.5f * (stands(w * EACH_CORNER) - stands(e * EACH_CORNER)) : 0;
        vertices[v + NY] = 1;
        vertices[v + NZ] = n >= 0 && d >= 0 ? 0.5f * (stands(n * EACH_CORNER) - stands(d * EACH_CORNER)) : 0;
    }

    /** The points since {@code from}, three to five of them, as faces of four. */
    private void face(int from) {
        for (int n = vertexCount - from, k = 1; k + 1 < n; k += 2) {
            indices[indexCount++] = from;
            indices[indexCount++] = from + k;
            indices[indexCount++] = from + k + 1;
            indices[indexCount++] = from;
            indices[indexCount++] = from + k + 1;
            indices[indexCount++] = from + Math.min(n - 1, k + 2);
        }
    }

    /** A point of the water on the sand, {@code f} of the way from the one corner to the other; on a step's side (dx, dz) is its direction. */
    private void lay(int o, int p, float f, float x, float z, float ground, int dx, int dz, boolean top) {
        int v = vertexCount++ * STRIDE;
        for (int i = 0; i < TOLD.length; i++) if (i < 6 || i > 7) vertices[v + TOLD[i]] = told[o + i] + f * (told[p + i] - told[o + i]);
        vertices[v + X] = x;
        vertices[v + Z] = z;
        float y = ground + (top ? vertices[v + Y] : 0);
        if (top && ground < 0.40f && shared[o / EACH_CORNER] && shared[p / EACH_CORNER]) {
            float s = told[o + 6] + f * (told[p + 6] - told[o + 6]);
            y = Math.max(y, stands(o) + f * (stands(p) - stands(o))) - 0.02f * Math.min(1, Math.max(0, -s / UNDER));
        }
        vertices[v + Y] = (float) (surfaceY - originY) + LIFT + y;
        vertices[v + KIND] = SAND;
        float nx = dx, nz = dz;
        if (dx == 0 && dz == 0) {
            int half = cornersWide / 2, i = Math.round(x) + half, j = Math.round(z) + half, w = corner(i - 1, j), e = corner(i + 1, j), n = corner(i, j - 1), s = corner(i, j + 1);
            if (w >= 0 && e >= 0) nx = 0.5f * (told[w * EACH_CORNER + 1] - told[e * EACH_CORNER + 1]);
            if (n >= 0 && s >= 0) nz = 0.5f * (told[n * EACH_CORNER + 1] - told[s * EACH_CORNER + 1]);
        }
        vertices[v + NX] = nx;
        vertices[v + NY] = dx == 0 && dz == 0 ? 1 : 0;
        vertices[v + NZ] = nz;
    }

    /** The water that shoots up a wall and runs back down it, a sheet that bends from the sea's surface up against the rock, and the wet rock over it. */
    private void climb(int first, int row, int cols, int col, int land, SurfField.Ray r) {
        if (r.wall < 0) {
            // before whatever stands out furthest between this path and its neighbours, else it would stick out of the sheet
            double[] at = new double[7];
            float[] top = new float[7];
            double nearest = Math.min(r.n - 1.01, r.shore + 2.5);
            for (int i = 0; i < 7; i++) {
                double end = nearest + 1.3, aside = 0.4 * (i - 3);
                for (at[i] = Math.max(0, r.shore - 4); at[i] < end; at[i] += 0.125) {
                    int k = (int) Math.min(r.n - 2, at[i]);
                    double f = at[i] - k;
                    top[i] = field.groundAt(r.x[k] + (r.x[k + 1] - r.x[k]) * f - r.dz[k] * aside, r.z[k] + (r.z[k + 1] - r.z[k]) * f + r.dx[k] * aside);
                    if (top[i] > 0.4f) break;
                }
                nearest = Math.min(nearest, at[i]);
            }
            float high = 0;
            for (int i = 0; i < 7; i++) if (at[i] < nearest + 1.3) high = Math.max(high, top[i]);
            r.wall = (float) (nearest - 0.16);
            r.wallTop = Math.max(0.3f, high + 0.1f);
        }
        int sea = (first + row * cols + col - 1) * STRIDE;
        double water = climbs[row], film = Math.max(water, wet[row]);
        // (no higher than the rock: what goes over it is spray)
        double high = Math.min(film + 0.7, r.wallTop), from = Math.min(r.wall, r.shore) - 0.7;
        float y0 = vertices[sea + Y];
        for (int k = -1; k <= land; k++) {
            double f = (k + 1.0) / (land + 1), s = Math.max(0, Math.min(r.n - 1.001, from + (r.wall - from) * (1 - Math.pow(1 - f, 3))));
            int q = (int) s;
            ahead(row * cols + col, r, q);
            int v = (first + row * cols + col++) * STRIDE;
            float g = (float) (s - q);
            double y = high * Math.pow(f, 1.3), d = water > 0.05 ? Math.max(0, 1 - y / water) : 0, e = (water - y) / 0.7;
            float white = d <= 0 ? 0 : (float) (white0[row] * Math.max(Math.exp(-Math.max(0, e) * 0.8), 0.45 + 0.4 * d));
            vertices[v + X] = (float) (r.x[q] + (r.x[q + 1] - r.x[q]) * g - originX);
            vertices[v + Y] = (float) (y0 + 0.01 + y);
            vertices[v + Z] = (float) (r.z[q] + (r.z[q + 1] - r.z[q]) * g - originZ);
            vertices[v + FOAM] = foam ? Math.max(white, 0.12f * (float) smooth01((film - y) * 2)) : 0;
            vertices[v + AIR] = (float) Math.max(-1.5, Math.min(4, film - y));
            vertices[v + THICK] = 0.02f + (float) (0.28 * Math.min(1, 2 * d));
            vertices[v + KIND] = SAND;
            vertices[v + U] = (float) r.along;
            vertices[v + DX] = (float) (water - y);
            vertices[v + DZ] = whose[row];
            // (the streaks run down with the water)
            vertices[v + V] = (float) (r.shore + (y <= water ? y * run0[row] / Math.max(water, 0.4) : run0[row] * Math.min(1, water / 0.4) + y - water));
        }
    }

    private float[] mean = new float[0];

    private void normals(int first, int cols, int rows, int sea, List<SurfField.Ray> rays, int soften) {
        float[] v = vertices;
        float level = (float) (surfaceY - originY) + 0.1f;
        for (int row = 0; row < rows; row++) {
            // (the points on a beach's sand only tell of the water there: they are no part of the surface)
            int end = rays.get(of[row]).cliff ? cols : sea;
            for (int col = 0; col < end; col++) {
                int o = (first + row * cols + col) * STRIDE;
                // the next points along the path either way that lie apart from this one
                int a = o, b = o;
                for (int k = col - 1; k >= 0 && k >= col - 6; k--) {
                    a = (first + row * cols + k) * STRIDE;
                    if (apart(a, o)) break;
                }
                for (int k = col + 1; k < end && k <= col + 6; k++) {
                    b = (first + row * cols + k) * STRIDE;
                    if (apart(b, o)) break;
                }
                int c = (first + Math.max(0, row - 1) * cols + col) * STRIDE, d = (first + Math.min(rows - 1, row + 1) * cols + col) * STRIDE;
                float ax = v[b] - v[a], ay = v[b + 1] - v[a + 1], az = v[b + 2] - v[a + 2];
                float bx = v[d] - v[c], by = v[d + 1] - v[c + 1], bz = v[d + 2] - v[c + 2];
                float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
                // which side is up: the water's own way along the path and that to the path beside tell it. (The paths of
                // waves that come slanting to the shore run in bundles and cross: their order does not tell it.) Where the
                // sheet bends back over itself, under the lip, it looks down
                float tx = ahead[(row * cols + col) * 2], tz = ahead[(row * cols + col) * 2 + 1], apart = tz * bx - tx * bz;
                float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (Math.abs(apart) < 0.4f) {
                    // paths side by side in a bundle, or one behind the other: the slope along them alone
                    float ah = ax * tx + az * tz;
                    nx = -ay * tx;
                    ny = ah;
                    nz = -ay * tz;
                    l = (float) Math.sqrt(ay * ay + ah * ah);
                } else if (apart < 0) {
                    nx = -nx;
                    ny = -ny;
                    nz = -nz;
                }
                // (level water has its underside nowhere; only a lip has)
                if (ny < 0 && v[o + Y] < level && (v[o + KIND] < 0.2f || v[o + KIND] > 0.3f)) {
                    nx = -nx;
                    ny = -ny;
                    nz = -nz;
                }
                if (l < 1e-6f) {
                    nx = 0;
                    ny = 1;
                    nz = 0;
                    l = 1;
                }
                v[o + NX] = nx / l;
                v[o + NY] = ny / l;
                v[o + NZ] = nz / l;
                // (where the waves run out at the end of its reach the sheet comes down from their height all along a circle:
                // that is no slope of the water's, and would mirror the sky as a bright ring)
                double ox = v[o + X] + originX - eyeX, oz = v[o + Z] + originZ - eyeZ, off = Math.sqrt(ox * ox + oz * oz), q = (reach - off) / rim();
                if (q <= 0.02 || q >= 1 || v[o + NY] < 0.5f) continue;
                double down = 6 * (1 - q) / ((3 - 2 * q) * q * rim()) * (v[o + Y] - level + 0.1 - LIFT) * v[o + NY] / off;
                nx = (float) (v[o + NX] - down * ox);
                nz = (float) (v[o + NZ] - down * oz);
                l = (float) Math.sqrt(nx * nx + v[o + NY] * v[o + NY] + nz * nz);
                v[o + NX] = nx / l;
                v[o + NY] /= l;
                v[o + NZ] = nz / l;
            }
        }
        // froth has no sharp folds: its normals are the mean of the neighbours'
        if (mean.length < cols * rows * 3) mean = new float[cols * rows * 3];
        for (int pass = 0; pass < soften; pass++) {
            for (int row = 0; row < rows; row++) {
                int end = rays.get(of[row]).cliff ? cols : sea;
                for (int col = 0; col < cols; col++) {
                    int o = (first + row * cols + col) * STRIDE, m = (row * cols + col) * 3;
                    float soft = v[o + KIND] == SAND ? 0 : (float) smooth01((v[o + FOAM] - 0.45) / 0.3);
                    if (soft <= 0) {
                        mean[m] = Float.NaN;
                        continue;
                    }
                    int l = (first + row * cols + Math.max(0, col - 1)) * STRIDE, r = (first + row * cols + Math.min(end - 1, col + 1)) * STRIDE;
                    int a = (first + Math.max(0, row - 1) * cols + col) * STRIDE, b = (first + Math.min(rows - 1, row + 1) * cols + col) * STRIDE;
                    float sum = 0;
                    for (int q = NX; q <= NZ; q++) {
                        mean[m + q - NX] = v[o + q] + 0.5f * soft * (v[l + q] + v[r + q] + v[a + q] + v[b + q]);
                        sum += mean[m + q - NX] * mean[m + q - NX];
                    }
                    if (sum < 1e-4f) {
                        mean[m] = Float.NaN;
                        continue;
                    }
                    sum = (float) (1 / Math.sqrt(sum));
                    for (int q = 0; q < 3; q++) mean[m + q] *= sum;
                }
            }
            for (int i = 0; i < cols * rows; i++) {
                if (mean[i * 3] != mean[i * 3]) continue;
                System.arraycopy(mean, i * 3, v, (first + i) * STRIDE + NX, 3);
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

    /** The vertices at the corners of the running columns, by corner; one level at a corner is kept, others get their own. */
    private int[] corner = new int[0];
    private int[] cornerLevel = new int[0];

    /**
     * Adds the running water near the viewer as flat quads that carry its flow and white water: without a shader pack the
     * mod's shader draws the streaks and foam that run with it. Call after {@link #build}.
     */
    void rivers(RiverSurface r, double ex, double ez, int radius) {
        int n = RiverSurface.N, x0 = Math.max(1, (int) ex - radius - r.ox), x1 = Math.min(n - 1, (int) ex + radius - r.ox);
        int z0 = Math.max(1, (int) ez - radius - r.oz), z1 = Math.min(n - 1, (int) ez + radius - r.oz);
        int w = x1 - x0 + 1;
        if (w < 2 || z1 <= z0) return;
        if (corner.length < w * (z1 - z0 + 1)) {
            corner = new int[w * (z1 - z0 + 1)];
            cornerLevel = new int[corner.length];
        }
        java.util.Arrays.fill(cornerLevel, Integer.MIN_VALUE);
        int[] v = new int[4];
        for (int z = z0; z < z1; z++) {
            for (int x = x0; x < x1; x++) {
                int level = r.level[z * n + x];
                if (level == Integer.MIN_VALUE) continue;
                double dx = r.ox + x + 0.5 - ex, dz = r.oz + z + 0.5 - ez, d = Math.sqrt(dx * dx + dz * dz);
                if (d > radius) continue;
                need(4, 6);
                for (int c = 0; c < 4; c++) {
                    int cx = x + (c == 1 || c == 2 ? 1 : 0), cz = z + (c >= 2 ? 1 : 0), at = (cz - z0) * w + cx - x0;
                    if (cornerLevel[at] == level) {
                        v[c] = corner[at];
                        continue;
                    }
                    v[c] = vertexCount;
                    corner[at] = vertexCount;
                    cornerLevel[at] = level;
                    // the mean of the running columns round the corner, so that neighbours meet
                    float u = 0, vv = 0, white = 0;
                    int m = 0;
                    boolean foot = false;
                    for (int q = 0; q < 4; q++) {
                        int o = (cz - (q >> 1)) * n + cx - (q & 1);
                        foot |= r.level[o] > level;
                        if (r.level[o] != level) continue;
                        u += r.texels[o * 4];
                        vv += r.texels[o * 4 + 1];
                        white += Math.max(0, r.texels[o * 4 + 2]);
                        m++;
                    }
                    float fade = (float) (1 - smooth01((Math.hypot(r.ox + cx - ex, r.oz + cz - ez) - 0.7 * radius) / (0.3 * radius)));
                    // (the game draws a water block full to the top where it meets a higher one)
                    vertex(r.ox + cx, level + (foot ? 1 : SurfManager.SURFACE) + 0.008, r.oz + cz, white / m, fade, 1f, RIVER, u / m, vv / m, 0, 1, 0);
                }
                quad(v[0], v[1], v[2], v[3]);
            }
        }
    }

    /**
     * Adds the water that falls where a river's surface drops: a sheet that leaves the upper edge level, bends over and
     * comes down before the step's wall, white by its speed and height; its froth runs down at the speed of the fall.
     */
    void falls(RiverSurface r, double ex, double ez, int radius) {
        int n = RiverSurface.N;
        for (int e = 0; e < r.falls.size(); e++) {
            int[] f = r.falls.get(e);
            float top = r.fallTop[e];
            double drop = top - r.fallFoot[e];
            if (!(drop > 0)) continue;   // (NaN: no water falls there)
            int x = f[0], z = f[1], dx = f[2], dz = f[3], k = z * n + x;
            double mx = r.ox + x + 0.5 + 0.5 * dx, mz = r.oz + z + 0.5 + 0.5 * dz, away = Math.hypot(mx - ex, mz - ez);
            if (away > radius) continue;
            double speed = Math.hypot(r.texels[k * 4], r.texels[k * 4 + 1]);
            // thrown out level at the river's speed, falling freely (blocks, blocks/s)
            double out = Math.min(0.7, 0.18 + 0.12 * speed);
            float white = (float) Math.min(0.88, 0.3 + 0.2 * speed + 0.15 * drop);
            float fast = (float) Math.min(FROTH, 1.5 + speed + 1.6 * Math.sqrt(drop));
            // (over the edge it is as white as the river above)
            double above = r.texels[k * 4 + 2];
            int parts = Math.min(8, 3 + (int) Math.round(drop)), first = vertexCount;
            need(2 * (parts + 1), 6 * parts);
            for (int i = 0; i <= parts; i++) {
                double t = i / (double) parts, x1 = -0.12 + (0.14 + out) * t, y = drop * t * t;
                double along = 0.5 + 0.5 * t * t;
                double nx = drop * 2 * t, ny = 0.14 + out, l = Math.hypot(nx, ny);
                for (int c = -1; c <= 1; c += 2) {
                    double px = mx + dx * x1 - dz * 0.5 * c, pz = mz + dz * x1 + dx * 0.5 * c;
                    vertex(px, top + 0.012 - y - (i == parts ? 0.05 : 0), pz, (float) (above + (white - above) * smooth01(2.5 * t)), 0.6f, 1.4f,
                            (float) (0.5 + 0.48 * Math.min(1, fast * along / FROTH)), (float) (Math.floorMod(dx == 0 ? r.ox + x : r.oz + z, 256) + 0.5 + (dx == 0 ? -dz : dx) * 0.5 * c),
                            (float) (x1 + y), (float) (dx * nx / l), (float) (ny / l), (float) (dz * nx / l));
                }
            }
            for (int i = 0; i < parts; i++) quad(first + 2 * i, first + 2 * i + 1, first + 2 * i + 3, first + 2 * i + 2);
        }
    }

    private void vertex(double x, double y, double z, float white, float air, float thick, float kind, float u, float v, float nx, float ny, float nz) {
        int o = vertexCount++ * STRIDE;
        vertices[o + X] = (float) (x - originX);
        vertices[o + Y] = (float) (y - originY);
        vertices[o + Z] = (float) (z - originZ);
        vertices[o + FOAM] = white;
        vertices[o + AIR] = air;
        vertices[o + THICK] = thick;
        vertices[o + KIND] = kind;
        vertices[o + U] = u;
        vertices[o + V] = v;
        vertices[o + NX] = nx;
        vertices[o + NY] = ny;
        vertices[o + NZ] = nz;
        vertices[o + DX] = vertices[o + DZ] = 0;
    }

    private void quad(int a, int b, int c, int d) {
        indices[indexCount++] = a;
        indices[indexCount++] = b;
        indices[indexCount++] = c;
        indices[indexCount++] = a;
        indices[indexCount++] = c;
        indices[indexCount++] = d;
    }

    // --- spray ----------------------------------------------------------------------------------

    private void impact(SurfField.Ray r, Front f, long w, int j, double s, double p, double dp, float h, boolean shown) {
        int k = (int) Math.max(0, Math.min(r.shore, s));
        double x = r.x[k], z = r.z[k];
        double fall = f.plunge[j], away = Math.hypot(x - eyeX, z - eyeZ);
        double part = (away < 40 ? 1 : away < 70 ? 0.5 : 0.25) * (shown ? drops : 0);   // less of it far off
        double c = Math.sqrt(field.sea.g() * (r.depth[k] + h));
        if (p >= 1 && p - dp < 1) {
            impacts.add(new Impact(x, z, h, fall > 0.4, false));
            // a ragged curtain where the lip lands: much of it here, little there, most of it low, a few jets high
            double much = 0.25 + 1.5 * Math.pow(0.5 + 0.5 * SurfField.noise(r.along / 2.3 + 7.1 * w, 3.3 * w, 51), 2);
            int n = f.hit[j] ? 0 : (int) (part * fall * much * (11 + 9 * h) + random.nextDouble());
            for (int i = 0; i < n; i++) {
                double ahead = fx[TIP] + (0.9 * random.nextDouble() - 0.2) * h, aside = 3.2 * (random.nextDouble() - 0.5), high = random.nextDouble();
                throwSpray(x + r.dx[k] * ahead - r.dz[k] * aside, surfaceY + 0.15 * h, z + r.dz[k] * ahead + r.dx[k] * aside, r.dx[k] * c * (0.3 + 0.9 * random.nextDouble()),
                        Math.sqrt(2 * field.sea.g() * h) * (0.2 + 0.9 * high * high), r.dz[k] * c * (0.3 + 0.9 * random.nextDouble()), size(0.07f + 0.10f * h));
            }
        } else if (p > 0.45 && p < 1 && !f.hit[j]) {
            // torn off the lip's edge, along all of it: many, small; the wind takes them
            for (int i = (int) (90 * dp * fall * part * Math.min(1, h) + random.nextDouble()); i > 0; i--) {
                double aside = 2.4 * (random.nextDouble() - 0.5), quick = c * (0.75 + 0.35 * random.nextDouble());
                throwSpray(x + r.dx[k] * fx[TIP] - r.dz[k] * aside, surfaceY + h * fy[TIP] + 0.1 * random.nextDouble(), z + r.dz[k] * fx[TIP] + r.dx[k] * aside,
                        r.dx[k] * quick, Math.sqrt(2 * field.sea.g() * h) * (0.30 * random.nextDouble() - 0.1), r.dz[k] * quick, size(0.03f + 0.025f * h));
            }
        } else if (p >= 1 && p < 4 && !f.hit[j] && random.nextDouble() < 16 * dp * (0.4 + fall) * part) {
            // out of the roller: shreds side by side along the crest, not single balls
            for (int i = 0; i < 4; i++) {
                double ahead = 1.8 * h * random.nextDouble(), aside = 2.6 * (random.nextDouble() - 0.5), quick = c * (0.6 + 0.35 * random.nextDouble());
                throwSpray(x + r.dx[k] * ahead - r.dz[k] * aside, surfaceY + h * (0.4 + 0.5 * random.nextDouble()), z + r.dz[k] * ahead + r.dx[k] * aside,
                        r.dx[k] * quick, Math.sqrt(2 * field.sea.g() * h) * 0.40 * random.nextDouble(), r.dz[k] * quick, size(0.05f + 0.06f * h));
            }
        }
        double torn = f.wind[j] * smooth01((p + 1.5) / 1.0) * smooth01((1.6 - p) / 0.4);
        if (torn > 0.12 && !f.hit[j] && random.nextDouble() < 14 * dp * (torn - 0.12) * part) {
            // a wind off the land tears the thin lip's edge off and blows it back over the crest
            for (int i = 0; i < 2; i++) {
                double ahead = h * 0.5 * random.nextDouble(), aside = 2.6 * (random.nextDouble() - 0.5), quick = 0.35 + 0.4 * random.nextDouble();
                throwSpray(x + r.dx[k] * ahead - r.dz[k] * aside, surfaceY + h * (0.95 + 0.1 * random.nextDouble()), z + r.dz[k] * ahead + r.dx[k] * aside,
                        r.dx[k] * c * 0.4 + windX * quick, Math.sqrt(2 * field.sea.g() * h) * (0.25 + 0.35 * random.nextDouble()), r.dz[k] * c * 0.4 + windZ * quick,
                        (0.10f + 0.10f * h) * (0.7f + 0.8f * random.nextFloat()));
            }
        }
        if (r.cliff && s >= r.shore - 1.2 && !f.hit[j]) {
            f.hit[j] = true;
            impacts.add(new Impact(x, z, Math.max(h, 0.6f * f.h0[j]), true, true));
            double up = Math.sqrt(2 * field.sea.g() * 2.6 * Math.max(0.3, f.h0[j]));
            // (off the wall and against the wind that would blow it into the rock)
            double wind = Math.max(0, windX * r.dx[k] + windZ * r.dz[k]);
            for (int i = (int) (34 * part); i > 0; i--) {
                double off = 0.9 + 0.8 * random.nextDouble(), v = 0.6 + 1.8 * random.nextDouble() + 0.5 * wind;
                throwSpray(r.x[r.shore] - r.dx[k] * off, surfaceY + 0.3, r.z[r.shore] - r.dz[k] * off, -r.dx[k] * v,
                        up * (0.35 + 0.65 * random.nextDouble()), -r.dz[k] * v, size(0.22f + 0.2f * f.h0[j]));
            }
        }
    }

    /** A size round {@code middle}: many small, few large. */
    private float size(float middle) {
        return middle * (float) Math.exp(0.45 * Math.max(-2, Math.min(2, random.nextGaussian())));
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
        sSize[i] = Math.min(1.2f, size);
    }

    /** Clods of froth over a roller's top near the viewer, each: x, y, z, size, how dense, number. */
    private float[] clods = new float[6 * 256];
    private int clodCount;

    /**
     * The clods a roller is made of, near the viewer: a hand or two wide, half sunk in the sheet, from behind its top down its
     * front, down which they tumble; they break the smooth outline the sheet has. They go with the wave, up and down as the
     * froth boils.
     */
    private void toss(SurfField.Ray r, double s, float h, double p, long w, int points, double t) {
        int k = (int) Math.max(0, Math.min(r.n - 2, s));
        double x = r.x[k] + (r.x[k + 1] - r.x[k]) * (s - k), z = r.z[k] + (r.z[k + 1] - r.z[k]) * (s - k), away = Math.hypot(x - eyeX, z - eyeZ);
        double much = smooth01((p - 0.8) / 0.5) * (1 - smooth01((away - 18) / 8)) * smooth01((h - 0.3) / 0.3) * smooth01((r.shore - s) / 1.5) * Math.min(1, drops);
        if (much < 0.05) return;
        // (from where to where the froth is thick and high: between the points, else all would jump whenever one of them joins)
        double from = -1, to = -1, before = 0;
        for (int m = 0; m < points; m++) {
            double is = Math.min(outline[m * EACH + 2] - 0.6, 2 * (outline[m * EACH + 1] / h - 0.35));
            if (is > 0) {
                if (from < 0) from = m > 0 ? m - is / (is - before) : m;
                to = m;
            } else if (m > 0 && before > 0) to = m - 1 + before / (before - is);
            before = is;
        }
        if (to - from < 4) return;
        int n = away < 9 ? 24 : away < 16 ? 12 : 5;
        for (int i = 0; i < n; i++) {
            double a = r.along * 2.17 + i * 5.3 + w * 7.7, id = SurfField.noise(a * 3.1, i + 0.5, 41) * 6.1 + i * 0.618, u = id + 0.22 * t * (1 + 0.4 * SurfField.noise(a, 7.7, 42)), turn = Math.floor(u);
            u -= turn;
            double here = Math.sin(Math.PI * u), boil = SurfField.noise(a + 3.3 * turn, 2.1 * t + i, 36);
            double at = from + u * (to - from);
            int m = (int) Math.min(points - 2, at), o = m * EACH;
            double f = at - m, sq = outline[o] + (outline[o + EACH] - outline[o]) * f, yq = outline[o + 1] + (outline[o + EACH + 1] - outline[o + 1]) * f;
            double size = (0.035 + 0.06 * Math.min(1.4, h)) * (1 + 0.7 * SurfField.noise(a + 40, turn * 1.7, 37)), aside = 0.5 * SurfField.noise(a + 120, turn * 2.3, 39);
            if (clods.length < 6 * clodCount + 6) clods = java.util.Arrays.copyOf(clods, clods.length * 2);
            int c = 6 * clodCount++;
            clods[c] = (float) (x + r.dx[k] * (sq - s) - r.dz[k] * aside - originX);
            clods[c + 1] = (float) (surfaceY + yq + size * (0.40 + 0.9 * boil) - originY);
            clods[c + 2] = (float) (z + r.dz[k] * (sq - s) + r.dx[k] * aside - originZ);
            clods[c + 3] = (float) size;
            clods[c + 4] = (float) (much * smooth01(3 * here));
            clods[c + 5] = (float) (0.52 + 0.46 * (((a * 0.618 + turn * 0.37) % 1 + 1) % 1));
        }
    }

    /** A quad that faces the viewer, with the flying drops' marks: its middle (from the origin), its two half sides, how dense, its number. */
    private void puff(double x, double y, double z, double ax, double ay, double az, double bx, double by, double bz, float size, float dense, float number, double nx, double nz) {
        need(4, 6);
        int first = vertexCount;
        for (int c = 0; c < 4; c++) {
            float a = (c == 1 || c == 2) ? 1 : -1, b = c >= 2 ? 1 : -1;
            int o = vertexCount++ * STRIDE;
            vertices[o + X] = (float) (x + ax * a + bx * b);
            vertices[o + Y] = (float) (y + ay * a + by * b);
            vertices[o + Z] = (float) (z + az * a + bz * b);
            vertices[o + FOAM] = dense;
            vertices[o + AIR] = number;
            vertices[o + THICK] = size;
            vertices[o + KIND] = 1f;
            vertices[o + U] = a;
            vertices[o + V] = b;
            vertices[o + NX] = (float) nx;
            vertices[o + NY] = 0.85f;
            vertices[o + NZ] = (float) nz;
            vertices[o + DX] = vertices[o + DZ] = 0;
        }
        int[] order = {0, 1, 2, 0, 2, 3};
        for (int o : order) indices[indexCount++] = first + o;
    }

    /** The clods as quads, upright. */
    private void clods(double ex, double ey, double ez) {
        for (int i = 0; i < clodCount; i++) {
            int o = 6 * i;
            double dx = clods[o] + originX - ex, dy = clods[o + 1] + originY - ey, dz = clods[o + 2] + originZ - ez, l = Math.sqrt(dx * dx + dy * dy + dz * dz), flat = Math.max(1e-4, Math.hypot(dx, dz));
            if (l < 0.9) continue;
            float size = clods[o + 3];
            double rx = -dz / flat, rz = dx / flat, ux = -dx * dy / (flat * l), uy = flat / l, uz = -dz * dy / (flat * l);
            puff(clods[o], clods[o + 1], clods[o + 2], rx * size, 0, rz * size, ux * size, uy * size, uz * size, size, clods[o + 4], clods[o + 5], -dx / l * 0.5, -dz / l * 0.5);
        }
        clodCount = 0;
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
            float q = sAge[i] / sLife[i], size = sSize[i] * (0.6f + 1.1f * q);
            // right and up of the quad: up is the way the drops fly, as the viewer sees it, and it is drawn out along it
            double qx = dx / l, qy = dy / l, qz = dz / l, vv = svx[i] * qx + svy[i] * qy + svz[i] * qz;
            double ux = svx[i] - vv * qx, uy = svy[i] - vv * qy + 0.3, uz = svz[i] - vv * qz, ul = Math.max(1e-4, Math.sqrt(ux * ux + uy * uy + uz * uz));
            double rx = (uy * qz - uz * qy) / ul, ry = (uz * qx - ux * qz) / ul, rz = (ux * qy - uy * qx) / ul, longer = Math.min(1.5, 1 + 0.09 * ul);
            ux *= longer * longer;
            uy *= longer * longer;
            uz *= longer * longer;
            size /= (float) longer;
            float dense = (float) (Math.min(1, sAge[i] * 9) * Math.min(1, (l - 0.7) / 3) * (1 - q) * (1 - q * q));
            puff(sx[i] - originX, sy[i] - originY, sz[i] - originZ, rx * size, ry * size, rz * size, ux / ul * size, uy / ul * size, uz / ul * size,
                    size, dense, 0.49f * ((i * 0.618f) % 1f), -dx / l * 0.5, -dz / l * 0.5);
        }
    }

    // --- what is heard of it ---------------------------------------------------------------------

    /** Metres of a wave for a block of it. */
    public float metres = 1;
    /** What the ear at the viewer's place has of the surf, some twenty times a second; null: nothing new. */
    public SurfSound.Heard heard;
    private double heardAt = Double.NaN;
    /** For each piece of a breaking crest: x, y, z, power of the low and of the high sounds at the ear, place on the crest, wave, height (m), plunge. */
    private double[] pieces = new double[9 * 256];
    private double[] stages = new double[0], heardX = new double[0], heardZ = new double[0];
    /** Tubes that have spat of late: wave, place on the crest, time. */
    private final List<double[]> spat = new ArrayList<>();

    /** Goes along every crest near the ear, in view or not, and tells what it does to the air there. */
    private void listen(List<SurfTrain.Wave> waves, double t) {
        double step = t - heardAt;
        if (step >= 0 && step < 0.045) return;
        heardAt = t;
        if (!(step > 0 && step < 0.5)) step = 0;
        List<SurfSound.Shot> shots = new ArrayList<>();
        double inside = 0, radius = 0, aside = 1;
        boolean drowned = false;
        int n = 0;
        java.util.Arrays.fill(edge, 0);
        SurfField.Ray closest = null;
        double close = Double.MAX_VALUE;
        for (int c = 0; c < field.chains.size(); c++) {
            List<SurfField.Ray> rays = field.chains.get(c);
            int count = rays.size();
            edge(c, rays, waves, t);
            for (SurfField.Ray r : rays) {
                double x = r.x[r.shore] - eyeX, z = r.z[r.shore] - eyeZ, d = x * x + z * z;
                if (d >= close) continue;
                close = d;
                closest = r;
            }
            if (stages.length < count) {
                stages = new double[count];
                heardX = new double[count];
                heardZ = new double[count];
            }
            boolean[] near = new boolean[count];
            boolean any = false;
            for (int j = 0; j < count; j++) any |= near[j] = nearest(rays.get(j), eyeX, eyeZ) < reach;
            if (!any) continue;
            for (SurfTrain.Wave w : waves) {
                Front f = front(c, rays, w);
                double lx = Double.NaN, lz = 0;
                for (int j = 0; j < count; j++) {
                    stages[j] = Double.NaN;
                    SurfField.Ray r = rays.get(j);
                    double s = near[j] && f.h0[j] > 0 ? place(r, t - w.time - f.late[j]) : -1;
                    if (s <= 0 || s >= r.shore + 1.5) {
                        lx = Double.NaN;
                        continue;
                    }
                    double tb = f.touch[j], p = (t - w.time - f.late[j] - r.timeShift - f.tb[j]) / tb;
                    int k = (int) Math.min(r.shore, s);
                    double x = r.x[k], z = r.z[k], ds = Double.isNaN(lx) ? 1 : Math.min(4, Math.hypot(x - lx, z - lz));
                    lx = x;
                    lz = z;
                    if (p < -0.6) continue;
                    float h = (float) (height(f, j, r, s, p, tb) * drawn(r, k, x, z));
                    double high = h * metres, broke = f.hb[j] * metres, plunge = f.plunge[j];
                    if (high < 0.03) continue;
                    stages[j] = p;
                    heardX[j] = x;
                    heardZ[j] = z;
                    // the ear in this wave's outline
                    double fall = r.x[k] + (s - k) * r.dx[k], along = (eyeX - fall) * r.dx[k] + (eyeZ - r.z[k] - (s - k) * r.dz[k]) * r.dz[k];
                    double off = Math.abs(-(eyeX - fall) * r.dz[k] + (eyeZ - r.z[k] - (s - k) * r.dz[k]) * r.dx[k]);
                    if (off < aside && Math.abs(along) < 4 * h && eyeY < surfaceY + 1.2 * h) {
                        shape(p, plunge, h, r.depth[k], f.wind[j]);
                        double in = SurfSound.inside(fx, fy, h, along, eyeY - surfaceY);
                        if (in != 0) {
                            aside = off;
                            inside = Math.max(0, in);
                            drowned = in < 0;
                            radius = table.tube() * broke;
                        }
                    }
                    double ahead = h * (p < 1 ? 0.6 + 0.7 * Math.max(0, p) : 1.3), after = (p - 1) * tb, left = Math.min(1, h / Math.max(0.02, f.hb[j]));
                    double px = x + r.dx[k] * ahead, py = surfaceY + 0.35 * h, pz = z + r.dz[k] * ahead;
                    double d2 = (px - eyeX) * (px - eyeX) + (py - eyeY) * (py - eyeY) + (pz - eyeZ) * (pz - eyeZ), at = SurfSound.near(d2) * ds;
                    double low = SurfSound.power(broke) * at, bright = SurfSound.powerHigh(broke) * at * SurfSound.air(Math.sqrt(d2));
                    if (n * 9 + 9 > pieces.length) pieces = Arrays.copyOf(pieces, pieces.length * 2);
                    int o = 9 * n++;
                    pieces[o] = px;
                    pieces[o + 1] = py;
                    pieces[o + 2] = pz;
                    pieces[o + 3] = f.hit[j] ? 0.1 * low : low * SurfSound.roar(p, after, plunge, left, broke);
                    pieces[o + 4] = bright * SurfSound.rush(p, after, plunge, left, broke);
                    pieces[o + 5] = r.along;
                    pieces[o + 6] = w.id;
                    pieces[o + 7] = broke;
                    pieces[o + 8] = plunge;
                    if (step == 0) continue;
                    double before = p - step / tb;
                    boolean shuts = plunge > 0.4 && broke >= SurfSound.THUMP_FROM && !f.hit[j];
                    if (shuts && p >= 0.3 && before < 0.3) shots.add(new SurfSound.Shot(SurfSound.LIP, px, py + 0.6 * h, pz, 0.25 * bright * plunge, (float) broke));
                    if (p >= 1 && before < 1 && !f.hit[j]) {
                        if (shuts) shots.add(new SurfSound.Shot(SurfSound.LAND, px, py, pz, low * plunge, (float) broke));
                        else if (broke < 0.6) shots.add(new SurfSound.Shot(SurfSound.SLAP, px, py, pz, 4 * low, (float) broke));
                    }
                    if (r.cliff && s >= r.shore - 1.2 && place(r, t - step - w.time - f.late[j]) < r.shore - 1.2) {
                        double hits = Math.max(high, 0.6 * f.h0[j] * metres);
                        shots.add(new SurfSound.Shot(SurfSound.ROCK, r.x[r.shore], surfaceY + 0.4, r.z[r.shore], 1.5 * SurfSound.power(hits) * at, (float) hits));
                    }
                }
                if (step > 0) spit(rays, f, w, t, shots);
            }
        }
        spat.removeIf(s -> t - s[2] > 3);
        List<SurfSound.Edge> edges = new ArrayList<>(2);
        for (int o = 0; o < edge.length; o += 7) {
            double q = edge[o];
            if (q > 1e-3) edges.add(new SurfSound.Edge(edge[o + 1] / q, surfaceY + 0.2, edge[o + 2] / q, edge[o + 3], edge[o + 4], (float) (edge[o + 5] / q), (float) q));
        }
        heard = new SurfSound.Heard(sections(n), shots, (float) inside, (float) radius, drowned, edges, closest == null ? null : new SurfSound.Shore(closest.x[closest.shore], surfaceY + 1, closest.z[closest.shore],
                -closest.dz[closest.shore], closest.dx[closest.shore], Math.sqrt(close), field.sea.hs() * metres));
    }

    /** For the left and the right of the ear: weight, x, z, way up and way back (blocks/s), height (m), each times the weight; 0. */
    private final double[] edge = new double[14];

    /** The water's edge on the sand near the ear, as {@link #runUp} has it: how fast it goes up or back. */
    private void edge(int c, List<SurfField.Ray> rays, List<SurfTrain.Wave> waves, double t) {
        double g = field.sea.g(), l0 = g * field.sea.tp() * field.sea.tp() / (2 * Math.PI), reach = SurfSound.EDGE_REACH + 8;
        double lx = Double.NaN, lz = 0;
        for (int j = 0; j < rays.size(); j++) {
            SurfField.Ray r = rays.get(j);
            double sx = r.x[r.shore], sz = r.z[r.shore];
            if (Math.abs(sx - eyeX) > reach || Math.abs(sz - eyeZ) > reach) {
                lx = Double.NaN;
                continue;
            }
            double ds = Double.isNaN(lx) ? 1 : Math.min(3, Math.hypot(sx - lx, sz - lz)), on = drawn(r, r.shore, sx, sz), home = r.time[r.shore] + r.timeShift;
            lx = sx;
            lz = sz;
            double far = 0, speed = 0, high = 0;
            for (SurfTrain.Wave w : waves) {
                double least = t - w.time - home;
                if (least < -6 || least > 40) continue;
                Front f = front(c, rays, w);
                double age = least - f.late[j] + f.lead[j], h0 = Math.max(0.02, f.h0[j]);
                if (age <= 0) continue;
                double run = Math.min(height(h0, r.beach, l0), 1.4 * h0 + 0.1) * on, u0 = Math.sqrt(2 * g * run), b = r.cliff ? 1 : r.beach;
                double x = u0 * age - 0.5 * g * b * age * age;
                if (x <= far) continue;
                far = x;
                speed = u0 - g * b * age;
                high = h0;
            }
            if (!r.cliff && far > 0) {
                double deep = braked(r), over = field.through(r, far, deep);
                speed *= Math.min(1, (field.through(r, far + 0.1, deep) - over) / 0.1);
                far = over;
            }
            // (between two waves it lies still at the foot of the shore)
            int k = (int) Math.min(r.n - 1, r.shore + (r.cliff ? 0 : Math.min(far, Math.max(0, r.land))));
            double x = r.x[k], z = r.z[k], d2 = (x - eyeX) * (x - eyeX) + (z - eyeZ) * (z - eyeZ) + (surfaceY - eyeY) * (surfaceY - eyeY), q = ds * SurfSound.edge(d2);
            if (q <= 0) continue;
            int o = (z - eyeZ) * r.dx[r.shore] - (x - eyeX) * r.dz[r.shore] < 0 ? 0 : 7;
            edge[o] += q;
            edge[o + 1] += q * x;
            edge[o + 2] += q * z;
            edge[o + 3] += q * Math.max(0, speed) * metres;
            edge[o + 4] += q * Math.max(0, -speed) * metres;
            edge[o + 5] += q * high * metres;
        }
    }

    /**
     * Where a long piece of a tube has shut in a moment beside one that is still open, its air goes out through that one
     * and takes the spray along.
     */
    private void spit(List<SurfField.Ray> rays, Front f, SurfTrain.Wave w, double t, List<SurfSound.Shot> shots) {
        int count = rays.size();
        for (int j = 1; j < count - 1; j++) {
            if (!(stages[j] > 0.1 && stages[j] < 1) || f.plunge[j] < 0.6 || f.hb[j] * metres * table.tube() < SurfSound.SPIT_FROM) continue;
            for (int way = -1; way <= 1; way += 2) {
                double shut = 0;
                for (int i = j - way; i >= 0 && i < count && stages[i] >= 1 && (stages[i] - 1) * f.touch[i] < 0.4 && f.plunge[i] > 0.6; i -= way) {
                    shut += Math.min(4, Math.hypot(heardX[i] - heardX[i + way], heardZ[i] - heardZ[i + way]));
                }
                if (shut < Math.max(4, 3 * f.hb[j])) continue;
                int m = j;   // the mouth: where the lip only starts to come over
                while (m + way >= 0 && m + way < count && stages[m + way] > 0.45 && stages[m + way] < 1) m += way;
                double along = rays.get(m).along;
                boolean again = false;
                for (double[] s : spat) again |= s[0] == w.id && Math.abs(s[1] - along) < 15;
                if (again) continue;
                spat.add(new double[]{w.id, along, t});
                SurfField.Ray r = rays.get(m);
                double h = f.hb[m], tx = heardX[m] - heardX[m - way], tz = heardZ[m] - heardZ[m - way], l = Math.max(1e-6, Math.hypot(tx, tz));
                if (Double.isNaN(tx) || l > 8) continue;
                int k = (int) Math.max(0, Math.min(r.shore, place(r, t - w.time - f.late[m])));
                double x = heardX[m] + r.dx[k] * 0.7 * h, z = heardZ[m] + r.dz[k] * 0.7 * h, y = surfaceY + 0.5 * h;
                double d2 = (x - eyeX) * (x - eyeX) + (y - eyeY) * (y - eyeY) + (z - eyeZ) * (z - eyeZ);
                shots.add(new SurfSound.Shot(SurfSound.SPIT, x, y, z, 3 * SurfSound.powerHigh(h * metres) * SurfSound.near(d2), (float) (h * metres)));
                for (int i = (int) (drops * Math.min(26, 10 * h)); i > 0; i--) {
                    double quick = 3 + 6 * random.nextDouble(), up = 0.35 * h * (random.nextDouble() - 0.4);
                    throwSpray(x + tx / l * 0.5, y + up, z + tz / l * 0.5, tx / l * quick + r.dx[k] * 2, 1.2 * random.nextDouble(), tz / l * quick + r.dz[k] * 2,
                            (0.12f + 0.10f * (float) h) * (0.7f + 0.8f * random.nextFloat()));
                }
            }
        }
    }

    /** The loudest pieces with what is beside each on its crest, as few places. */
    private List<SurfSound.Section> sections(int n) {
        List<SurfSound.Section> out = new ArrayList<>();
        double first = 0;
        for (int i = 0; i < SurfSound.SECTIONS; i++) {
            int best = -1;
            for (int k = 0; k < n; k++) if (best < 0 || pieces[9 * k + 3] + pieces[9 * k + 4] > pieces[9 * best + 3] + pieces[9 * best + 4]) best = k;
            if (best < 0) break;
            double along = pieces[9 * best + 5], wave = pieces[9 * best + 6], x = 0, y = 0, z = 0, low = 0, high = 0, sum = 0;
            float height = (float) pieces[9 * best + 7], plunge = (float) pieces[9 * best + 8];
            for (int o = 0; o < 9 * n; o += 9) {
                if (pieces[o + 6] != wave || Math.abs(pieces[o + 5] - along) > SurfSound.REACH) continue;
                double q = pieces[o + 3] + pieces[o + 4];
                x += q * pieces[o];
                y += q * pieces[o + 1];
                z += q * pieces[o + 2];
                sum += q;
                low += pieces[o + 3];
                high += pieces[o + 4];
                pieces[o + 3] = pieces[o + 4] = 0;
            }
            if (sum < 1e-6 || sum < 0.002 * first) break;
            if (i == 0) first = sum;
            out.add(new SurfSound.Section((long) wave, x / sum, y / sum, z / sum, low, high, height, plunge));
        }
        return out;
    }

    // --- what the surf does to a swimmer --------------------------------------------------------

    /**
     * The water's velocity in the surf at (x, z), blocks per second into {@code out} (x, z, and how fast its surface rises):
     * shoreward under the crests and in the bores, back out between them (the undertow: what a crest brought in runs out
     * again until the next), along the shore where the waves come in at a slant (Longuet-Higgins 1970; Komar and Inman
     * 1970's {@code V = 1.17 (g H)^(1/2) sin a cos a}). Returns the height of the water over its still level there; NaN away
     * from the surf.
     */
    public float water(SurfTrain train, double t, double x, double z, double[] out) {
        out[0] = out[1] = out[2] = 0;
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
        double up = 0, back = 0.4 * field.sea.tp();
        for (SurfTrain.Wave w : train.waves()) {
            if (place(r, t - w.time + late(w)) < 0) continue;   // (far out yet, however early its crest is here)
            Front f = front(r.chain, rays, w);
            double tw = w.time + f.late[r.index], tt = t - tw - r.timeShift, s = place(r, t - tw), since = tt - r.time[Math.min(bs, r.shore)];
            if (s < 0 || since > 4 * back) continue;
            double tb = f.touch[r.index], p = (tt - f.tb[r.index]) / tb;
            // the crest's water, and how the surface rises before it and falls behind it
            if (s <= r.shore + 1) {
                float hh = height(f, r.index, r, s, p, tb);
                double l = Math.max(1.0, p > 1 ? (bs > s ? 1.4 : 4.0) * Math.max(hh, 0.4) : 2.2 * h), d = Math.max(-20, Math.min(20, (bs - s) / l));
                double e = hh / Math.pow(Math.cosh(d), 2), c = Math.sqrt(g * (h + hh));
                eta += (float) e;
                u += c * e / (h + e) * (p > 1 ? 1.3 : 1);
                up += 2 * e * Math.tanh(d) * c / l;
            }
            // the undertow: the water that the crest brought in runs back out until the next one comes, all but what stays in
            // the upper layer, where a swimmer is
            if (since > 0) {
                double pb = (r.time[Math.min(bs, r.shore)] - f.tb[r.index]) / tb;
                float was = height(f, r.index, r, Math.min(bs, r.shore), pb, tb);
                double brought = was * (pb > 1 ? 5.4 * Math.max(was, 0.4) : 4.4 * h);
                u -= 0.8 * brought / (h * back) * (1 - Math.exp(-since / 0.8)) * Math.exp(-since / back);
            }
        }
        // along the shore, inside the breakers
        double nx = r.dx[r.shore], nz = r.dz[r.shore], sinA = Math.cos(field.sea.dir()) * -nz + Math.sin(field.sea.dir()) * nx;
        double broken = r.load[Math.min(bs, r.shore)] * field.sea.hs() * 0.7;
        double v = broken > 1 && bs <= r.shore ? 1.17 * Math.sqrt(g * 0.4 * h) * 0.35 * sinA : 0;
        out[0] = r.dx[bs] * u + -nz * v;
        out[1] = r.dz[bs] * u + nx * v;
        out[2] = up;
        return eta;
    }
}
