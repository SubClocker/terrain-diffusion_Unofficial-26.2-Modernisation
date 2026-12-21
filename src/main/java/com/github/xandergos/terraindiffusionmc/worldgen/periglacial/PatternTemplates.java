package com.github.xandergos.terraindiffusionmc.worldgen.periglacial;

import com.github.xandergos.terraindiffusionmc.worldgen.wetland.MirePatternModel;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * The periodic pattern templates of cold ground and peatlands, grown offline by the three models (Kessler and
 * Werner 2003 for sorted ground, Plug and Werner 2002 for ice-wedge networks, Rietkerk et al. 2004 / Eppinga et
 * al. 2009 with Swanson and Grigal 1988 for mire surfaces) and shipped with the mod
 * ({@value #RESOURCE}); grown on first use when the resource is missing (a development build). Each template
 * is stored with its emergent wavelength in cells (the peak of its radially averaged power spectrum), which is
 * how the world scales it to real metres ({@link Kind#metres}).
 */
public final class PatternTemplates {
    private PatternTemplates() {
    }

    /** A template kind: its model run and the real-world wavelength its emergent wavelength is mapped to. */
    public enum Kind {
        /** Low stone concentration, flat: stone islands in fine soil. */
        SORTED_ISLANDS(2.0),
        /** Middle stone concentration, flat: labyrinths. */
        SORTED_LABYRINTH(2.5),
        /** High stone concentration and confinement, flat: soil circles in a net of stone borders. */
        SORTED_CIRCLES(3.0),
        /** Middle concentration on a 7 degree slope: stone stripes down the fall line (+v). */
        SORTED_STRIPES(2.0),
        /** Ice-wedge (thermal-contraction crack) network after 16 winters; activity 0..1 (wavelength: polygon diameter). */
        ICE_WEDGE(20.0),
        /** Flat bog: hummock ridges around hollows and pools (vascular cover 0..1). */
        MIRE_MAZE(15.0),
        /** Sloping mire (flow along +v): strings across the slope, flarks between. */
        MIRE_STRINGS(25.0);

        /**
         * Real wavelength (m) the template's emergent wavelength stands for: sorted circles 1-3 m across, sorted
         * stripes 1-2 m apart (Washburn 1956; Kessler and Werner 2003, Svalbard); hummock-hollow and pool spacing
         * on bogs 5-20 m (taken as 15 m); string spacing on aapa mires 10-50 m (taken as 25 m; Sjors 1961; Foster et al.
         * 1983); ice-wedge polygons 10-30 m across (taken as 20 m; Lachenbruch 1962; Mackay 2000), for the mean polygon
         * diameter.
         */
        public final double metres;

        Kind(double metres) {
            this.metres = metres;
        }
    }

    /** A grown template: values 0..1 on a periodic n x n lattice and its emergent wavelength in cells. */
    public static final class Template {
        public final int n;
        public final float[] v;
        public final float lambdaCells;

        Template(int n, float[] v, float lambdaCells) {
            this.n = n;
            this.v = v;
            this.lambdaCells = lambdaCells;
        }

        /** Bilinear value at lattice position (u, w) in cells, wrapped. */
        public float at(double u, double w) {
            double fu = Math.floor(u), fw = Math.floor(w);
            int x0 = (int) Math.floorMod((long) fu, (long) n), y0 = (int) Math.floorMod((long) fw, (long) n);
            int x1 = x0 + 1 == n ? 0 : x0 + 1, y1 = y0 + 1 == n ? 0 : y0 + 1;
            float tx = (float) (u - fu), ty = (float) (w - fw);
            float a = v[y0 * n + x0] + tx * (v[y0 * n + x1] - v[y0 * n + x0]);
            float b = v[y1 * n + x0] + tx * (v[y1 * n + x1] - v[y1 * n + x0]);
            return a + ty * (b - a);
        }
    }

    public static final String RESOURCE = "/assets/terrain-diffusion-mc/patterns/cold_ground.bin.gz";
    /** Template side (cells / stone diameters). */
    static final int N = 128;

    /** Grows one template from its fixed seed (deterministic). */
    public static Template grow(Kind k) {
        long seed = 0x9E0_C01DL + k.ordinal() * 7919L;
        float[] v;
        switch (k) {
            case SORTED_ISLANDS -> v = sorted(0.30, 0.6, 0.0, seed);
            case SORTED_LABYRINTH -> v = sorted(0.55, 1.5, 0.0, seed);
            case SORTED_CIRCLES -> v = sorted(0.70, 3.0, 0.0, seed);
            case SORTED_STRIPES -> v = sorted(0.55, 1.5, 7.0, seed);
            case ICE_WEDGE -> {
                // a larger domain: the network cannot be decorrelated by patches (a seam would break its lines),
                // so its period has to be long (about 150 blocks at 3.75 m per block)
                int nw = 2 * N;
                IceWedgeModel m = new IceWedgeModel(nw, seed);
                m.run(16);
                float[] act = m.activity();
                // stored as the distance to the nearest active wedge (cells / WEDGE_DIST), so that the network can be
                // drawn at any sampling density without losing one-cell cracks
                return new Template(nw, wedgeDistance(act, nw), polygonDiameter(act, nw));
            }
            case MIRE_MAZE, MIRE_STRINGS -> {
                MirePatternModel m = new MirePatternModel(N, k == Kind.MIRE_STRINGS ? 1.5 : 0.0, seed);
                m.run(3000);
                v = m.strings();
                float lambda = wavelength(v, N);
                // rank-normalised: a value is the share of the area below it, so thresholds are cover fractions
                return new Template(N, rank(v), lambda);
            }
            default -> throw new IllegalStateException();
        }
        return new Template(N, v, wavelength(v, N));
    }

    private static float[] sorted(double phi, double squeeze, double slopeDeg, long seed) {
        SortedGroundModel m = new SortedGroundModel(N, phi, squeeze, slopeDeg, seed);
        m.run(500);
        return m.concentration(N, 0.8);
    }

    /** Full scale of the stored wedge distance (cells). */
    public static final float WEDGE_DIST = 16f;
    /**
     * Cracking frequency (of the most active wedge's) above which a crack counts as a developed wedge with a trough:
     * young cracks that opened in only a few winters have no wedge ice to speak of (Plug and Werner 2002, Fig. 2).
     */
    static final float WEDGE_ACTIVE = 0.7f;

    /** Distance (cells, periodic, over WEDGE_DIST) from each cell to the nearest developed wedge (activity above WEDGE_ACTIVE). */
    static float[] wedgeDistance(float[] act, int n) {
        int r = (int) WEDGE_DIST;
        float[] out = new float[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                float best = WEDGE_DIST * WEDGE_DIST;
                for (int oy = -r; oy <= r; oy++) {
                    for (int ox = -r; ox <= r; ox++) {
                        float d2 = ox * ox + oy * oy;
                        if (d2 >= best) continue;
                        if (act[Math.floorMod(y + oy, n) * n + Math.floorMod(x + ox, n)] > WEDGE_ACTIVE) best = d2;
                    }
                }
                out[y * n + x] = (float) Math.sqrt(best) / WEDGE_DIST;
            }
        }
        return out;
    }

    /** Rank normalisation: each value replaced by the share of values below it. */
    static float[] rank(float[] v) {
        Integer[] idx = new Integer[v.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        java.util.Arrays.sort(idx, (a, b) -> Float.compare(v[a], v[b]));
        float[] out = new float[v.length];
        for (int r = 0; r < idx.length; r++) out[idx[r]] = r / (float) (idx.length - 1);
        return out;
    }

    /** Wavelength (cells) at the peak of the radially averaged power spectrum. */
    static float wavelength(float[] v, int n) {
        double[] re = new double[n * n], im = new double[n * n];
        double mean = 0;
        for (float x : v) mean += x;
        mean /= v.length;
        for (int i = 0; i < re.length; i++) re[i] = v[i] - mean;
        double[] rr = new double[n], ii = new double[n];
        for (int y = 0; y < n; y++) {
            System.arraycopy(re, y * n, rr, 0, n);
            System.arraycopy(im, y * n, ii, 0, n);
            MirePatternModel.fft(rr, ii, false);
            System.arraycopy(rr, 0, re, y * n, n);
            System.arraycopy(ii, 0, im, y * n, n);
        }
        for (int x = 0; x < n; x++) {
            for (int y = 0; y < n; y++) {
                rr[y] = re[y * n + x];
                ii[y] = im[y * n + x];
            }
            MirePatternModel.fft(rr, ii, false);
            for (int y = 0; y < n; y++) {
                re[y * n + x] = rr[y];
                im[y * n + x] = ii[y];
            }
        }
        double[] ring = new double[n];
        for (int y = 0; y < n; y++) {
            int ky = y <= n / 2 ? y : y - n;
            for (int x = 0; x < n; x++) {
                int kx = x <= n / 2 ? x : x - n;
                int r = (int) Math.round(Math.hypot(kx, ky));
                if (r > 0 && r < n / 2) ring[r] += re[y * n + x] * re[y * n + x] + im[y * n + x] * im[y * n + x];
            }
        }
        int best = 1;
        for (int r = 1; r < n / 2; r++) if (ring[r] > ring[best]) best = r;
        double s = 0, w = 0;
        for (int r = Math.max(1, best - 2); r <= Math.min(n / 2 - 1, best + 2); r++) {
            s += r * ring[r];
            w += ring[r];
        }
        return (float) (n / (s / w));
    }

    /** Mean equivalent diameter (cells) of the polygons enclosed by the developed wedges (activity above WEDGE_ACTIVE). */
    static float polygonDiameter(float[] v, int n) {
        int[] lab = new int[n * n];
        int count = 0, label = 0;
        long area = 0;
        int[] stack = new int[n * n];
        for (int s = 0; s < n * n; s++) {
            if (lab[s] != 0 || v[s] >= WEDGE_ACTIVE) continue;
            label++;
            int sp = 0, a = 0;
            stack[sp++] = s;
            lab[s] = label;
            while (sp > 0) {
                int c = stack[--sp];
                a++;
                int x = c % n, y = c / n;
                int[] nb = {((y) * n + (x + 1) % n), (y * n + (x + n - 1) % n), (((y + 1) % n) * n + x), (((y + n - 1) % n) * n + x)};
                for (int q : nb) {
                    if (lab[q] == 0 && v[q] < WEDGE_ACTIVE) {
                        lab[q] = label;
                        stack[sp++] = q;
                    }
                }
            }
            // pieces smaller than 4 cells are slivers between parallel cracks, not polygons
            if (a >= 4) {
                count++;
                area += a;
            }
        }
        return count == 0 ? 0f : (float) (2 * Math.sqrt(area / (double) count / Math.PI));
    }

    private static volatile Template[] templates;

    /** The template of a kind: read from the mod's resources (grown by {@link #main}), else grown now. */
    public static Template get(Kind k) {
        Template[] t = templates;
        if (t == null) {
            synchronized (PatternTemplates.class) {
                t = templates;
                if (t == null) templates = t = load();
            }
        }
        return t[k.ordinal()];
    }

    private static Template[] load() {
        Kind[] ks = Kind.values();
        Template[] t = new Template[ks.length];
        try (InputStream raw = PatternTemplates.class.getResourceAsStream(RESOURCE)) {
            if (raw != null) {
                DataInputStream in = new DataInputStream(new GZIPInputStream(raw));
                for (Kind k : ks) {
                    int n = in.readInt();
                    float lambda = in.readFloat();
                    byte[] b = new byte[n * n];
                    in.readFully(b);
                    float[] v = new float[n * n];
                    for (int c = 0; c < v.length; c++) v[c] = (b[c] & 0xff) / 255f;
                    t[k.ordinal()] = new Template(n, v, lambda);
                }
                return t;
            }
        } catch (IOException e) {
            java.util.Arrays.fill(t, null);
        }
        java.util.Arrays.stream(ks).parallel().forEach(k -> t[k.ordinal()] = grow(k));
        return t;
    }

    static void write(Template[] t, OutputStream os) throws IOException {
        GZIPOutputStream gz = new GZIPOutputStream(os);
        DataOutputStream out = new DataOutputStream(gz);
        for (Template x : t) {
            out.writeInt(x.n);
            out.writeFloat(x.lambdaCells);
            byte[] b = new byte[x.n * x.n];
            for (int c = 0; c < b.length; c++) b[c] = (byte) Math.max(0, Math.min(255, Math.round(x.v[c] * 255f)));
            out.write(b);
        }
        out.flush();
        gz.finish();
    }

    /** Grows every template and writes the resource: {@code java ... PatternTemplates <path to cold_ground.bin.gz>}. */
    public static void main(String[] args) throws IOException {
        Kind[] ks = Kind.values();
        Template[] t = new Template[ks.length];
        java.util.Arrays.stream(ks).parallel().forEach(k -> {
            long t0 = System.nanoTime();
            t[k.ordinal()] = grow(k);
            System.out.printf(java.util.Locale.ROOT, "%s grown in %.1f s, wavelength/diameter %.1f cells%n", k,
                    (System.nanoTime() - t0) / 1e9, t[k.ordinal()].lambdaCells);
        });
        try (OutputStream os = new java.io.FileOutputStream(args[0])) {
            write(t, os);
        }
    }
}
