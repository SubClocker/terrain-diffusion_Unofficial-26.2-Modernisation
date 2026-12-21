package com.github.xandergos.terraindiffusionmc.pipeline;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.SplittableRandom;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Werner's (1995) cellular sand-slab dune model, run on small periodic lattices ("templates") that
 * {@link DesertDunes} samples in place of its drawn dune shapes when {@code worldgen.werner_dunes} is on.
 *
 * <p>The rules are those of Werner (1995, Geology 23, 1107-1110):
 * <ol>
 *   <li>a cell is picked at random; if it holds sand and is not in a shadow zone, its top slab is eroded;</li>
 *   <li>the slab is carried L cells downwind; it is deposited with probability {@link #PS} where the cell holds
 *   sand, {@link #PNS} where it is bare, and always in a shadow zone; otherwise it hops another L cells;</li>
 *   <li>a cell is in a shadow zone when it lies below a line dipping 15 degrees downwind from the top of any
 *   upwind cell;</li>
 *   <li>after every erosion and deposition the sand avalanches down the steepest descent wherever two
 *   neighbouring stacks differ by more than {@link #REPOSE} slabs (the angle of repose: slabs are a third of a
 *   cell high, so 2 slabs over a cell is 33.7 degrees).</li>
 * </ol>
 * Two refinements are taken from the later work: the avalanche looks at all eight neighbours (Momiji et al.
 * 2000; Bishop et al. 2002), which keeps the slip faces from following the lattice axes; and the wind need not
 * blow along a lattice axis: the slab hops along the digital line of any direction, and the regime is a cycle
 * of winds (Werner 1995 alternated winds the same way for his linear and star dunes).
 *
 * <p>The lattice is periodic, so a template tiles the plane without seams; sand is conserved and the supply is
 * the mean number of slabs per cell placed at random at the start. Everything is deterministic (fixed seeds,
 * {@link SplittableRandom}), so every world and every machine grows the same templates; worlds differ by how the
 * templates are laid out.
 */
public final class WernerDunes {
    private WernerDunes() {
    }

    /** Deposition probability on sand and on bare ground (Werner 1995). */
    public static final float PS = 0.6f, PNS = 0.4f;
    /** Transport (hop) length in cells. */
    public static final int L = 5;
    /** Shadow-zone angle (degrees) and the drop in slabs per cell of distance it allows (slab = cell / 3). */
    public static final double SHADOW_DEG = 15.0;
    static final double CELL_IN_SLABS = 3.0;
    static final double SHADOW = Math.tan(Math.toRadians(SHADOW_DEG)) * CELL_IN_SLABS;
    /** Largest stable height difference to a neighbour, in slabs (33.7 degrees for a nearest neighbour). */
    public static final int REPOSE = 2;

    /** One wind of a regime: direction (degrees from the template's x axis) and share of the time it blows. */
    public record Wind(double deg, double share) {
    }

    /** A sand-slab lattice. */
    public static final class Sim {
        public final int n;
        public final short[] h;
        final SplittableRandom rnd;
        int hmax;
        // the current wind: hop offsets and the upwind ray (cells) used by the shadow test
        double cos, sin;
        int[] rayX = new int[0], rayY = new int[0];
        // worklist for the avalanches
        int[] stack = new int[1024];
        public long events, moved;

        public Sim(int n, long seed, double meanSlabs) {
            this.n = n;
            h = new short[n * n];
            rnd = new SplittableRandom(seed);
            long total = Math.round(meanSlabs * n * n);
            for (long k = 0; k < total; k++) h[rnd.nextInt(n * n)]++;
            for (int c = 0; c < n * n; c++) hmax = Math.max(hmax, h[c]);
            relaxAll();
        }

        /**
         * A lattice whose sand starts as a random sheet of {@code meanSlabs} per cell plus {@code piles} conical
         * heaps of about {@code height} slabs at the angle of repose, centred on a jittered grid: the start for
         * isolated dunes (star dunes grow from such heaps under winds from several directions; Zhang et al. 2012).
         */
        public Sim(int n, long seed, double meanSlabs, int piles, int height) {
            this.n = n;
            h = new short[n * n];
            rnd = new SplittableRandom(seed);
            long total = Math.round(meanSlabs * n * n);
            for (long k = 0; k < total; k++) h[rnd.nextInt(n * n)]++;
            int g = (int) Math.round(Math.sqrt(piles));
            double cell = n / (double) g;
            double R = height * 1.5;
            for (int a = 0; a < g; a++) {
                for (int b = 0; b < g; b++) {
                    double cx = (a + 0.5 + 0.5 * (rnd.nextDouble() - 0.5)) * cell;
                    double cy = (b + 0.5 + 0.5 * (rnd.nextDouble() - 0.5)) * cell;
                    double hh = height * (0.7 + 0.6 * rnd.nextDouble());
                    for (int y = (int) (cy - R - 1); y <= cy + R + 1; y++) {
                        for (int x = (int) (cx - R - 1); x <= cx + R + 1; x++) {
                            double r = Math.hypot(x - cx, y - cy);
                            int v = (int) Math.round(hh - r / 1.5);
                            if (v > 0) h[wrap(y) * n + wrap(x)] += (short) v;
                        }
                    }
                }
            }
            for (int c = 0; c < n * n; c++) hmax = Math.max(hmax, h[c]);
            relaxAll();
        }

        void wind(double deg) {
            cos = Math.cos(Math.toRadians(deg));
            sin = Math.sin(Math.toRadians(deg));
            int K = n / 2;
            rayX = new int[K + 1];
            rayY = new int[K + 1];
            for (int k = 1; k <= K; k++) {
                rayX[k] = (int) Math.round(-k * cos);
                rayY[k] = (int) Math.round(-k * sin);
            }
        }

        int wrap(int v) {
            v %= n;
            return v < 0 ? v + n : v;
        }

        /** Below a 15-degree line from the top of some upwind cell. */
        boolean shadowed(int x, int y, int hc) {
            int K = (int) Math.ceil((hmax - hc) / SHADOW);
            if (K > rayX.length - 1) K = rayX.length - 1;
            for (int k = 1; k <= K; k++) {
                int u = wrap(y + rayY[k]) * n + wrap(x + rayX[k]);
                if (h[u] - hc > k * SHADOW) return true;
            }
            return false;
        }

        /** One event of the model: a cell picked at random. */
        public void step() {
            events++;
            int c = rnd.nextInt(n * n);
            if (h[c] == 0) return;
            int x = c % n, y = c / n;
            if (shadowed(x, y, h[c])) return;
            h[c]--;
            relax(c);
            moved++;
            double fx = x, fy = y;
            for (int guard = 0; guard < 100000; guard++) {
                fx += L * cos;
                fy += L * sin;
                int tx = wrap((int) Math.round(fx)), ty = wrap((int) Math.round(fy));
                int t = ty * n + tx;
                boolean dep = shadowed(tx, ty, h[t]) || rnd.nextFloat() < (h[t] > 0 ? PS : PNS);
                if (dep) {
                    h[t]++;
                    if (h[t] > hmax) hmax = h[t];
                    relax(t);
                    return;
                }
            }
        }

        /** Avalanches until every neighbour pair around the changed cell is at or below the angle of repose. */
        void relax(int c0) {
            sp = 0;
            push(c0);
            while (sp > 0) {
                int c = stack[--sp];
                int x = c % n, y = c / n;
                // the steepest too-steep descent from c (a slab leaves c) and ascent into c (a slab arrives)
                int down = -1, dd = REPOSE, up = -1, ud = REPOSE;
                int o = rnd.nextInt(8);
                for (int k = 0; k < 8; k++) {
                    int d = (k + o) & 7;
                    int nb = wrap(y + DY[d]) * n + wrap(x + DX[d]);
                    int diff = h[c] - h[nb];
                    if (diff > dd) {
                        dd = diff;
                        down = nb;
                    } else if (-diff > ud) {
                        ud = -diff;
                        up = nb;
                    }
                }
                int from = down >= 0 ? c : up, to = down >= 0 ? down : c;
                if (from < 0) continue;
                h[from]--;
                h[to]++;
                pushAround(from);
                pushAround(to);
            }
        }

        private int sp;

        private void push(int c) {
            if (sp == stack.length) stack = java.util.Arrays.copyOf(stack, sp * 2);
            stack[sp++] = c;
        }

        private void pushAround(int c) {
            push(c);
            int x = c % n, y = c / n;
            for (int d = 0; d < 8; d++) push(wrap(y + DY[d]) * n + wrap(x + DX[d]));
        }

        void relaxAll() {
            for (int c = 0; c < n * n; c++) relax(c);
        }

        /** Runs {@code iterations} x n^2 events, cycling through the winds once per {@code cycle} iterations. */
        public void run(Wind[] winds, double iterations, double cycle) {
            long nn = (long) n * n;
            long total = (long) (iterations * nn);
            long per = Math.max(1, (long) (cycle * nn));
            double sum = 0;
            for (Wind w : winds) sum += w.share;
            long done = 0;
            while (done < total) {
                for (Wind w : winds) {
                    wind(w.deg);
                    long m = Math.max(1, Math.round(per * w.share / sum));
                    for (long k = 0; k < m && done < total; k++, done++) step();
                    if (done >= total) break;
                }
            }
        }
    }

    static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1};
    static final int[] DY = {0, 1, 1, 1, 0, -1, -1, -1};
    // ---- templates -------------------------------------------------------------------------------------

    /** The dune types grown as templates; the x axis of each is the resultant (or only) sand-moving wind. */
    public enum Kind {
        /** Unidirectional wind, low supply: barchans on bare ground. */
        BARCHAN(512, 1.5, 0, 0, 250, new Wind[]{new Wind(0, 1)}),
        /** Unidirectional wind, high supply: transverse (crescentic) ridges. */
        TRANSVERSE(512, 4.0, 0, 0, 250, new Wind[]{new Wind(0, 1)}),
        /** Bimodal wind (two winds 135 degrees apart): linear dunes along the resultant. */
        LINEAR(512, 4.0, 0, 0, 600, new Wind[]{new Wind(67.5, 1), new Wind(-67.5, 1)}),
        /** Three winds 120 degrees apart, high supply: star dunes, peaks with arms, grown from heaps on a sheet. */
        STAR(512, 1.0, 64, 20, 150, new Wind[]{new Wind(10, 1), new Wind(130, 0.9), new Wind(250, 0.9)}),
        /** The same winds on low supply: small pyramidal (dome-like) dunes on bare ground. */
        DOME(512, 0.0, 144, 10, 200, new Wind[]{new Wind(10, 1), new Wind(130, 0.9), new Wind(250, 0.9)});

        final int n;
        final double mean;
        final int piles, pileHeight;
        final double iterations;
        final Wind[] winds;

        Kind(int n, double mean, int piles, int pileHeight, double iterations, Wind[] winds) {
            this.n = n;
            this.mean = mean;
            this.piles = piles;
            this.pileHeight = pileHeight;
            this.iterations = iterations;
            this.winds = winds;
        }
    }

    /** A grown template: the time-averaged surface in slabs, periodic in both directions. */
    public static final class Template {
        public final int n;
        public final float[] h;

        Template(int n, float[] h) {
            this.n = n;
            this.h = h;
        }

        /** Bilinear height in slabs at lattice position (u, v) in cells, wrapped. */
        public float at(double u, double v) {
            double fu = Math.floor(u), fv = Math.floor(v);
            int x0 = Math.floorMod((long) fu, n), y0 = Math.floorMod((long) fv, n);
            int x1 = x0 + 1 == n ? 0 : x0 + 1, y1 = y0 + 1 == n ? 0 : y0 + 1;
            float tx = (float) (u - fu), ty = (float) (v - fv);
            float a = h[y0 * n + x0] + tx * (h[y0 * n + x1] - h[y0 * n + x0]);
            float b = h[y1 * n + x0] + tx * (h[y1 * n + x1] - h[y1 * n + x0]);
            return a + ty * (b - a);
        }
    }

    /** Snapshots averaged at the end of a run (one every half iteration): the mean surface, without single slabs. */
    static final int SNAPSHOTS = 8;

    /**
     * Grows a template from its fixed seed (deterministic): the run, the time average of the last four iterations,
     * a 3 x 3 binomial filter and a soft floor that turns the streaks of slabs in transit into a thin sheet.
     */
    public static Template grow(Kind k) {
        long seed = 0x5EED_D00EL + k.ordinal() * 7919L;
        Sim s = k.piles > 0 ? new Sim(k.n, seed, k.mean, k.piles, k.pileHeight) : new Sim(k.n, seed, k.mean);
        s.run(k.winds, k.iterations, 1.0);
        int nn = k.n * k.n;
        float[] acc = new float[nn];
        for (int i = 0; i < SNAPSHOTS; i++) {
            s.run(k.winds, 0.5, 1.0);
            for (int c = 0; c < nn; c++) acc[c] += s.h[c];
        }
        for (int c = 0; c < nn; c++) acc[c] /= SNAPSHOTS;
        float[] out = new float[nn];
        int n = k.n;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                float v = 0f;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        float w = (dx == 0 ? 2f : 1f) * (dy == 0 ? 2f : 1f);
                        v += w * acc[Math.floorMod(y + dy, n) * n + Math.floorMod(x + dx, n)];
                    }
                }
                // slabs in transit leave faint streaks downwind of the horns and arms (at most ~2 slabs of
                // time-averaged sand on bare ground): fold them into a thin sheet so that they do not stand out as
                // single-block ribs once the surface is rounded to blocks; dunes lose one slab at the toe
                v /= 16f;
                out[y * n + x] = v < 2f ? v * v / 4f : v - 1f;
            }
        }
        return new Template(n, out);
    }

    static final String RESOURCE = "/assets/terrain-diffusion-mc/dunes/werner.bin.gz";
    /** Stored heights: quarter slabs in an unsigned byte. */
    static final float Q = 4f;

    private static volatile Template[] templates;

    /** The template of a kind: read from the mod's resources (grown by {@link #main}), else grown now. */
    public static Template template(Kind k) {
        Template[] t = templates;
        if (t == null) {
            synchronized (WernerDunes.class) {
                t = templates;
                if (t == null) templates = t = load();
            }
        }
        return t[k.ordinal()];
    }

    private static Template[] load() {
        Kind[] ks = Kind.values();
        Template[] t = new Template[ks.length];
        try (InputStream raw = WernerDunes.class.getResourceAsStream(RESOURCE)) {
            if (raw != null) {
                DataInputStream in = new DataInputStream(new GZIPInputStream(raw));
                for (Kind k : ks) {
                    int n = in.readInt();
                    byte[] b = new byte[n * n];
                    in.readFully(b);
                    float[] h = new float[n * n];
                    for (int c = 0; c < h.length; c++) h[c] = (b[c] & 0xff) / Q;
                    t[k.ordinal()] = new Template(n, h);
                }
                return t;
            }
        } catch (IOException e) {
            java.util.Arrays.fill(t, null);
        }
        // no resource (a development build): grow them, in parallel
        java.util.Arrays.stream(ks).parallel().forEach(k -> t[k.ordinal()] = grow(k));
        return t;
    }

    static void write(Template[] t, OutputStream os) throws IOException {
        GZIPOutputStream gz = new GZIPOutputStream(os);
        DataOutputStream out = new DataOutputStream(gz);
        for (Template x : t) {
            out.writeInt(x.n);
            byte[] b = new byte[x.n * x.n];
            for (int c = 0; c < b.length; c++) b[c] = (byte) Math.max(0, Math.min(255, Math.round(x.h[c] * Q)));
            out.write(b);
        }
        out.flush();
        gz.finish();
    }

    /** Grows every template and writes the resource: {@code java ... WernerDunes <path to werner.bin.gz>}. */
    public static void main(String[] args) throws IOException {
        Kind[] ks = Kind.values();
        Template[] t = new Template[ks.length];
        java.util.Arrays.stream(ks).parallel().forEach(k -> {
            long t0 = System.nanoTime();
            t[k.ordinal()] = grow(k);
            System.out.printf(java.util.Locale.ROOT, "%s grown in %.1f s%n", k, (System.nanoTime() - t0) / 1e9);
        });
        try (OutputStream os = new java.io.FileOutputStream(args[0])) {
            write(t, os);
        }
    }
}
