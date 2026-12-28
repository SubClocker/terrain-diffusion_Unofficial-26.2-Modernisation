package com.github.xandergos.terraindiffusionmc.client.shader.waves;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.SplittableRandom;

/**
 * The sea's surface as a random field with a continuous spectrum, pure Java: small moving pictures of the waves the
 * shader lays down without a repeat ({@code td_photon_waves.glsl}).
 *
 * <p>The wavelengths from 2 cm to 870 m are split into {@link #BANDS} bands. Each has a periodic tile of {@link #N} x
 * {@link #N} texels, the inverse Fourier transform of its share of the sea's spectrum: some thousand waves of random
 * phase, each moving at its own speed (gravity-capillary dispersion), for this very moment. The tile holds the height,
 * the same waves a quarter of a period later, and the two slopes, each with a standard deviation of one; how high the
 * band is follows from the sea where it is drawn (the shader), so a cove and the open sea share the tiles.
 *
 * <p>The tile's period is never seen: the sea is covered with triangles whose corners each show the tile from another
 * place, turned and stretched a little (one of {@link #VIEWS} ways) and maybe upside down, all drawn from a hash of the
 * corner's whole-number address (Heitz and Neyret 2018). A height is Gaussian and has a mean of zero, so the three
 * corners' shares, divided by the root of the sum of their squares, keep the field's variance and its distribution. The
 * triangles travel with the band's group velocity: as in the sea, groups of waves run on at that speed while the
 * crests run through them, and at a fixed place no wave train ever comes back.
 *
 * <p>The spectrum's shape within a band is that of the sea at the player (wind sea, swell, and the short waves in
 * balance with the wind); it follows changes smoothly, wave by wave, so nothing is ever redrawn or faded over. Phases
 * and places are kept in double precision against an anchor near the camera, whole cells as integers.
 *
 * <p>Not thread safe: one thread computes ({@link #compute}); the {@link Frame} it returns belongs to the caller until
 * handed back.
 */
public final class SeaTiles {
    /** Texels along a tile, its smaller copies (each half the size), bands, ways to lay the tile. */
    public static final int N = 128, LEVELS = 4, BANDS = 10, VIEWS = 16;
    /** The bands' limits (m), long to short: octaves for the waves that carry the sea's energy, two octaves for shorter ones. */
    static final double[] EDGE_M = {869, 411, 194, 92, 43.5, 20.5, 5.12, 1.28, 0.32, 0.08, 0.02};
    /** A tile is this many of its shortest waves wide (8 texels each); a triangle's side is this share of the tile. */
    static final double WAVES_ACROSS = 16, SIDE = 0.46;
    /** Half the width of the soft limits between bands (of ln k). */
    static final double SOFT = 0.12;
    /** What a texel's full range stands for (standard deviations). */
    public static final float RANGE = 6f;

    /** The tiles' picture: {@link #COLUMNS} bands beside each other, each a rectangle with its smaller copies below it. */
    public static final int CELL_W = N + 1, CELL_H = N + 1 + N / 2 + 1, COLUMNS = 5;
    public static final int ATLAS_W = CELL_W * COLUMNS, ATLAS_H = CELL_H * ((BANDS + COLUMNS - 1) / COLUMNS);
    /** The numbers beside them: a row a band, {@link #HEAD} texels and one for each way to lay the tile. */
    public static final int HEAD = 6, DATA_W = HEAD + VIEWS;

    private static final double TAU = 2 * Math.PI;
    /** Directional spreading of the short waves: cos^4 of half the angle, a sixth more slope along the wind than across it. */
    private static final double SHORT_S = 2;

    /** The sea the tiles' shape follows: that at the player. Directions (rad, atan2(z, x)) are the way the waves go. */
    public record Sea(double hsWs, double tpWs, double dirWs, double wind, double dirWind, double hsSw, double tpSw, double dirSw) {
    }

    /** One moment's tiles, ready for upload. */
    public static final class Frame {
        /** Per band its rectangle ({@link #CELL_W} x {@link #CELL_H}, RGBA16 signed); null: the band holds no waves. */
        public final ByteBuffer[] texels = new ByteBuffer[BANDS];
        public final boolean[] active = new boolean[BANDS];
        public final float[] data = new float[DATA_W * BANDS * 4];
        public double time, anchorX, anchorZ;
        /** The directions the tiles stand for: wind sea, swell, wind (rad); the shader turns them where they differ. */
        public double dirWs, dirSw, dirWind;
    }

    private static final class Band {
        int modes;
        int[] ix, iz, partner;      // Fourier indices, and the mode of the opposite wavenumber
        double[] w, psi0;           // rad/s, cycles
        double[] kwx, kwz, k;       // wavenumber in the world (rad/m)
        double[] window, response;  // power share of the band there; power left by the bilinear filter
        float[] a;                  // amplitudes: the height's variance is 1
        double k1, k2;              // mean and root mean square wavenumber (rad/m)
        final double[] keep = new double[LEVELS];
        double cgx, cgz;            // the energy's mean group velocity (m/s)
        double driftX, driftZ;      // how far the triangles have travelled (m)
        double length, turn;        // the tile's side (m), how the tile lies (rad)
        double sum;                 // the shape's variance before it was made one (m^2)
        boolean shaped;
        Sea of;                     // the sea it was shaped for
    }

    private final Band[] bands = new Band[BANDS];
    private double hsWs, tpWs, hsSw, tpSw, wind;      // the shape's sea now, following the player's
    private final double[] toWs = new double[2], toSw = new double[2], toWind = new double[2];
    private boolean started;
    private double lastTime = Double.NaN;
    private int nextShape;
    private double anchorX = Double.NaN, anchorZ = Double.NaN;

    private final float[] cr, ci;                                    // the modes' values now
    private final float[] re = new float[N * N], im = new float[N * N];
    private final float[][] field = new float[4][N * N];
    private final float[][] half = new float[4][N * N / 4];
    private final float[] small = new float[N * N / 4];
    private final short[][] whole = new short[4][CELL_W * CELL_H];   // the band's rectangle, number by number
    private final long[] packed = new long[CELL_W * CELL_H];
    private static final int[] REV = new int[N];
    private static final float[] TWC = new float[N / 2], TWS = new float[N / 2];

    static {
        int bits = Integer.numberOfTrailingZeros(N);
        for (int i = 0; i < N; i++) REV[i] = Integer.reverse(i) >>> (32 - bits);
        for (int i = 0; i < N / 2; i++) {
            TWC[i] = (float) Math.cos(TAU * i / N);
            TWS[i] = (float) Math.sin(TAU * i / N);   // (inverse transform: + sign)
        }
    }

    public SeaTiles(long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        int most = 0;
        for (int b = 0; b < BANDS; b++) {
            bands[b] = lay(b, r.split());
            most = Math.max(most, bands[b].modes);
        }
        cr = new float[most];
        ci = new float[most];
    }

    /** The waves of a band: every whole wavenumber of its tile within the band's limits. */
    private static Band lay(int b, SplittableRandom r) {
        Band o = new Band();
        double shortest = EDGE_M[b + 1], longest = EDGE_M[b];
        o.length = WAVES_ACROSS * shortest;
        o.turn = 0.35 + b * 0.6180339887 * Math.PI / 2;   // (no two bands' texels lie the same way)
        double kLo = TAU / longest, kHi = TAU / shortest, dk = TAU / o.length;
        int m = (int) Math.ceil(kHi * Math.exp(SOFT) / dk), n = 0;
        int cap = (2 * m + 1) * (2 * m + 1);
        int[] ix = new int[cap], iz = new int[cap];
        int[][] at = new int[2 * m + 1][2 * m + 1];
        for (int z = -m; z <= m; z++) {
            for (int x = -m; x <= m; x++) {
                double k = dk * Math.hypot(x, z);
                at[z + m][x + m] = -1;
                if (k <= 0 || share(k, kLo, kHi) <= 0) continue;
                ix[n] = x;
                iz[n] = z;
                at[z + m][x + m] = n++;
            }
        }
        o.modes = n;
        o.ix = java.util.Arrays.copyOf(ix, n);
        o.iz = java.util.Arrays.copyOf(iz, n);
        o.partner = new int[n];
        o.w = new double[n];
        o.psi0 = new double[n];
        o.kwx = new double[n];
        o.kwz = new double[n];
        o.k = new double[n];
        o.window = new double[n];
        o.response = new double[n];
        o.a = new float[n];
        double c = Math.cos(o.turn), s = Math.sin(o.turn);
        for (int i = 0; i < n; i++) {
            o.partner[i] = at[-o.iz[i] + m][-o.ix[i] + m];
            double kx = dk * o.ix[i], kz = dk * o.iz[i];
            o.k[i] = Math.hypot(kx, kz);
            o.kwx[i] = c * kx + s * kz;      // tile = turn(world), so world = turned back
            o.kwz[i] = -s * kx + c * kz;
            o.w[i] = SeaSpectrum.omega(o.k[i]);
            o.psi0[i] = r.nextDouble();
            o.window[i] = share(o.k[i], kLo, kHi);
            o.response[i] = bilinear(o.ix[i], N) * bilinear(o.iz[i], N);
        }
        return o;
    }

    /** Mean power left of a wave of {@code i} periods along {@code n} texels read between the texels (linear filter). */
    private static double bilinear(int i, int n) {
        return (2 + Math.cos(TAU * i / n)) / 3;
    }

    /** The band's share of the power at k: the shares of all bands add up to one. */
    static double share(double k, double kLo, double kHi) {
        return rise(Math.log(k / kLo)) * (1 - rise(Math.log(k / kHi)));
    }

    private static double rise(double x) {
        double t = Math.max(0, Math.min(1, 0.5 + 0.5 * x / SOFT));
        return t * t * (3 - 2 * t);
    }

    /** The directional spectrum (m^4) of a sea at wavenumber (kx, kz) rad/m: what the tiles' shape and the checks use. */
    public static double density(Sea s, double kx, double kz) {
        double k = Math.hypot(kx, kz), th = Math.atan2(kz, kx), w = SeaSpectrum.omega(k), sum = 0;
        double wp = s.tpWs > 0.05 ? TAU / s.tpWs : 100;
        if (s.hsWs > 1e-4 && s.tpWs > 0.05) {
            sum += SeaSpectrum.jonswap(w, wp, s.hsWs, SeaSpectrum.gamma(s.wind, wp))
                    * SeaSpectrum.spread(SeaStateMemory.angle(s.dirWs, th), SeaSpectrum.spreadS(w, wp, s.wind));
        }
        if (s.hsSw > 1e-4 && s.tpSw > 0.05) {
            sum += SeaSpectrum.jonswap(w, TAU / s.tpSw, s.hsSw, 5) * SeaSpectrum.spread(SeaStateMemory.angle(s.dirSw, th), 15);
        }
        {
            double u = Math.max(s.wind, 0.6), age = SeaSpectrum.inverseAge(u, wp), t = SeaSpectrum.balanced(k, SeaSpectrum.windPeak(u, age));
            // (S(w) = B k^-3 dk/dw)
            double eq = SeaSpectrum.onset(s.wind) * SeaSpectrum.balance(k, u, age) / (k * k * k * SeaSpectrum.groupVelocity(k));
            sum = sum * (1 - t) + t * eq * SeaSpectrum.spread(SeaStateMemory.angle(s.dirWind, th), SHORT_S);
        }
        // (a trace everywhere: a band without waves here may have some elsewhere)
        sum += 1e-7 / Math.pow(w, 5) * SeaSpectrum.spread(SeaStateMemory.angle(s.dirWind, th), 4);
        return sum * SeaSpectrum.groupVelocity(k) / k;
    }

    private void shape(Band o, Sea s) {
        double sum = 0, s1 = 0, s2 = 0, gx = 0, gz = 0, dk = TAU / o.length;
        double[] e = new double[o.modes];
        for (int i = 0; i < o.modes; i++) {
            e[i] = density(s, o.kwx[i], o.kwz[i]) * dk * dk * o.window[i];
            sum += e[i];
            s1 += e[i] * o.k[i];
            s2 += e[i] * o.k[i] * o.k[i];
            double cg = SeaSpectrum.groupVelocity(o.k[i]) / o.k[i];
            gx += e[i] * o.kwx[i] * cg;
            gz += e[i] * o.kwz[i] * cg;
        }
        o.sum = sum;
        o.k1 = s1 / sum;
        o.k2 = Math.sqrt(s2 / sum);
        o.cgx = gx / sum;
        o.cgz = gz / sum;
        java.util.Arrays.fill(o.keep, 0);
        for (int i = 0; i < o.modes; i++) {
            o.a[i] = (float) Math.sqrt(2 * e[i] / sum / o.response[i]);
            // what each smaller copy keeps of the slopes: two rounds of (1 2 1) / 4 a step, then the linear filter
            double left = 1, q = e[i] * o.k[i] * o.k[i] / s2;
            for (int l = 0; l < LEVELS; l++) {
                o.keep[l] += q * left * bilinear(o.ix[i] << l, N) * bilinear(o.iz[i] << l, N) / o.response[i];
                double cx = Math.cos(Math.PI * (o.ix[i] << l) / N), cz = Math.cos(Math.PI * (o.iz[i] << l) / N);
                left *= cx * cx * cx * cx * cz * cz * cz * cz;
            }
        }
        o.shaped = true;
    }

    /**
     * The true spectrum of what band b shows of a sea (its variance one), as density over (kx, kz) rad/m, read from its
     * smaller copy {@code lod} (fractions: mixed as the shader mixes them): for the checks.
     */
    double power(Sea s, int b, double kx, double kz, double lod) {
        Band o = bands[b];
        double k = Math.hypot(kx, kz), in = share(k, TAU / EDGE_M[b], TAU / EDGE_M[b + 1]);
        if (in <= 0 || lod >= LEVELS) return 0;
        double c = Math.cos(o.turn), t = Math.sin(o.turn), u = o.length / TAU;
        double x = u * (c * kx - t * kz), z = u * (t * kx + c * kz), left = 1, first = 0, a = 0, l0 = Math.min(Math.floor(lod), LEVELS - 1);
        for (int l = 0; l < LEVELS && l <= l0 + 1; l++) {
            int n = N >> l;
            double r = left * (2 + Math.cos(TAU * x / n)) / 3 * (2 + Math.cos(TAU * z / n)) / 3;
            if (l == 0) first = r;
            if (l == l0) a += Math.sqrt(r) * (l0 == LEVELS - 1 ? LEVELS - lod : 1 - (lod - l0));
            if (l == l0 + 1) a += Math.sqrt(r) * (lod - l0);
            double cx = Math.cos(Math.PI * x / n), cz = Math.cos(Math.PI * z / n);
            left *= cx * cx * cx * cx * cz * cz * cz * cz;
        }
        return density(s, kx, kz) * in / o.sum * a * a / first;
    }

    public void reset() {
        started = false;
        lastTime = Double.NaN;
        anchorX = anchorZ = Double.NaN;
    }

    /**
     * The tiles at time {@code t} (s, the waves' own clock) for a camera at (camX, camZ) blocks. {@code here}: the sea
     * at the player; {@code longestM}: the longest peak wavelength anywhere in sight (m): longer bands lie idle;
     * {@code finest}: how many bands from the longest on are wanted ({@link #BANDS}: all).
     */
    public Frame compute(Frame f, double t, double camX, double camZ, double mpb, Sea here, double longestM, int finest) {
        double dt = Double.isNaN(lastTime) ? 0 : Math.max(0, Math.min(1, t - lastTime));
        lastTime = t;
        follow(here, dt);
        Sea sea = new Sea(hsWs, tpWs, angle(toWs), wind, angle(toWind), hsSw, tpSw, angle(toSw));
        if (!(Math.abs(camX - anchorX) <= 64 && Math.abs(camZ - anchorZ) <= 64)) {
            anchorX = Math.floor(camX);
            anchorZ = Math.floor(camZ);
        }
        f.time = t;
        f.anchorX = anchorX;
        f.anchorZ = anchorZ;
        f.dirWs = sea.dirWs;
        f.dirSw = sea.dirSw;
        f.dirWind = sea.dirWind;
        // the shapes follow one band a time: a change of the sea takes minutes, the round a sixth of a second
        nextShape = (nextShape + 1) % BANDS;
        for (int b = 0; b < BANDS; b++) {
            Band o = bands[b];
            if (!o.shaped || b == nextShape && differs(o.of, sea)) {
                shape(o, sea);
                o.of = sea;
            }
            o.driftX += o.cgx * dt;
            o.driftZ += o.cgz * dt;
            f.active[b] = b < finest && EDGE_M[b + 1] < 2.2 * longestM;
            if (f.active[b]) {
                transform(o, t);
                if (f.texels[b] == null) f.texels[b] = ByteBuffer.allocateDirect(CELL_W * CELL_H * 8).order(ByteOrder.nativeOrder());
                pack(f.texels[b].asLongBuffer());
            }
            put(f, b, o, mpb);
        }
        return f;
    }

    /** Whether a sea is another than the one a band was shaped for, by more than a thousandth. */
    private static boolean differs(Sea a, Sea b) {
        return a == null || other(a.hsWs, b.hsWs) || other(a.tpWs, b.tpWs) || other(a.hsSw, b.hsSw) || other(a.tpSw, b.tpSw) || other(a.wind, b.wind)
                || Math.abs(SeaStateMemory.angle(a.dirWs, b.dirWs)) + Math.abs(SeaStateMemory.angle(a.dirSw, b.dirSw)) + Math.abs(SeaStateMemory.angle(a.dirWind, b.dirWind)) > 1e-3;
    }

    private static boolean other(double a, double b) {
        return Math.abs(a - b) > 1e-3 * Math.max(Math.abs(a), Math.abs(b)) + 1e-6;
    }

    /** The shape's sea runs after the player's within some ten seconds (a page of the weather is five). */
    private void follow(Sea s, double dt) {
        double f = started ? 1 - Math.exp(-dt / 8) : 1;
        started = true;
        hsWs += (s.hsWs - hsWs) * f;
        hsSw += (s.hsSw - hsSw) * f;
        wind += (s.wind - wind) * f;
        // (where there is no sea yet or any more, its period and direction are the last known)
        if (s.tpWs > 0.05) tpWs = tpWs > 0.05 ? tpWs * Math.pow(s.tpWs / tpWs, f) : s.tpWs;
        if (s.tpSw > 0.05) tpSw = tpSw > 0.05 ? tpSw * Math.pow(s.tpSw / tpSw, f) : s.tpSw;
        turn(toWs, s.dirWs, f);
        turn(toSw, s.dirSw, f);
        turn(toWind, s.dirWind, f);
    }

    private static void turn(double[] v, double dir, double f) {
        if (Double.isNaN(dir)) return;
        if (v[0] == 0 && v[1] == 0) f = 1;
        v[0] += (Math.cos(dir) - v[0]) * f;
        v[1] += (Math.sin(dir) - v[1]) * f;
    }

    private static double angle(double[] v) {
        return Math.atan2(v[1], v[0]);
    }

    // --- the tile now -----------------------------------------------------------------------------

    private void transform(Band o, double t) {
        int n = o.modes;
        for (int i = 0; i < n; i++) {
            double c = o.psi0[i] - o.w[i] * t / TAU;
            c = (c - Math.floor(c)) * TAU;
            cr[i] = o.a[i] * (float) Math.cos(c);
            ci[i] = o.a[i] * (float) Math.sin(c);
        }
        // height and, a quarter of a period later, the height's partner: h = sum a sin(phase), q = sum a cos(phase)
        java.util.Arrays.fill(re, 0f);
        java.util.Arrays.fill(im, 0f);
        for (int i = 0; i < n; i++) {
            int at = REV[o.iz[i] & N - 1] * N + REV[o.ix[i] & N - 1];
            re[at] = cr[i];
            im[at] = ci[i];
        }
        inverse(re, im);
        float[] h = field[0], q = field[1], sx = field[2], sz = field[3];
        for (int i = 0; i < N * N; i++) {
            h[i] = re[i];
            q[i] = -im[i];
        }
        // the slopes along the tile's sides, both in one transform
        java.util.Arrays.fill(re, 0f);
        java.util.Arrays.fill(im, 0f);
        float u = (float) (TAU / o.length / o.k2);
        for (int i = 0; i < n; i++) {
            int p = o.partner[i];
            float hr = 0.5f * (cr[i] + cr[p]), hi = 0.5f * (ci[i] - ci[p]);
            float kx = u * o.ix[i], kz = u * o.iz[i];
            int at = REV[o.iz[i] & N - 1] * N + REV[o.ix[i] & N - 1];
            re[at] = -kz * hr - kx * hi;   // (i kx - kz)(hr + i hi)
            im[at] = kx * hr - kz * hi;
        }
        inverse(re, im);
        System.arraycopy(re, 0, sx, 0, N * N);
        System.arraycopy(im, 0, sz, 0, N * N);
    }

    /** Inverse Fourier transform in place, rows and columns given in bit-reversed order. */
    private static void inverse(float[] re, float[] im) {
        for (int z = 0; z < N; z++) {
            int o = z * N;
            boolean any = false;
            for (int x = 0; x < N; x++) any |= re[o + x] != 0f || im[o + x] != 0f;
            if (!any) continue;
            for (int half = 1; half < N; half <<= 1) {
                int step = N / 2 / half;
                for (int g = 0; g < N; g += 2 * half) {
                    for (int j = 0; j < half; j++) {
                        float c = TWC[j * step], s = TWS[j * step];
                        int a = o + g + j, b = a + half;
                        float r = re[b] * c - im[b] * s, i = re[b] * s + im[b] * c;
                        re[b] = re[a] - r;
                        im[b] = im[a] - i;
                        re[a] += r;
                        im[a] += i;
                    }
                }
            }
        }
        for (int half = 1; half < N; half <<= 1) {
            int step = N / 2 / half;
            for (int g = 0; g < N; g += 2 * half) {
                for (int j = 0; j < half; j++) butterfly(re, im, (g + j) * N, (g + j + half) * N, TWC[j * step], TWS[j * step]);
            }
        }
    }

    /** One butterfly of whole rows (the loop the compiler can run many at a time). */
    private static void butterfly(float[] re, float[] im, int a, int b, float c, float s) {
        for (int x = 0; x < N; x++) {
            float br = re[b + x], bi = im[b + x], ar = re[a + x], ai = im[a + x];
            float r = br * c - bi * s, i = br * s + bi * c;
            re[b + x] = ar - r;
            im[b + x] = ai - i;
            re[a + x] = ar + r;
            im[a + x] = ai + i;
        }
    }

    /**
     * The tile and its smaller copies into the band's rectangle; each repeats its first row and column at the end. Number by
     * number into arrays first (loops the compiler can run many at a time), then all four together.
     */
    private void pack(java.nio.LongBuffer out) {
        float[][] src = field;
        int n = N, x0 = 0, y0 = 0;
        for (int l = 0; l < LEVELS; l++) {
            for (int c = 0; c < 4; c++) {
                short[] to = whole[c];
                for (int z = 0; z <= n; z++) {
                    int at = (y0 + z) * CELL_W + x0;
                    texels(src[c], (z % n) * n, to, at, n);
                    to[at + n] = to[at];
                }
            }
            if (l == LEVELS - 1) break;
            for (int c = 0; c < 4; c++) shrink(src[c], half[c], n);
            src = half;
            if (l == 0) {
                y0 = N + 1;
            } else {
                x0 += n + 1;
            }
            n /= 2;
        }
        short[] heights = whole[0], q = whole[1], sx = whole[2], sz = whole[3];
        if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) {
            for (int i = 0; i < packed.length; i++) packed[i] = heights[i] & 0xffffL | (q[i] & 0xffffL) << 16 | (sx[i] & 0xffffL) << 32 | (long) sz[i] << 48;
        } else {
            for (int i = 0; i < packed.length; i++) packed[i] = sz[i] & 0xffffL | (sx[i] & 0xffffL) << 16 | (q[i] & 0xffffL) << 32 | (long) heights[i] << 48;
        }
        out.put(0, packed);
    }

    private static void texels(float[] from, int at, short[] to, int o, int n) {
        // (rounded to the nearest: cut off above zero)
        for (int x = 0; x < n; x++) to[o + x] = (short) ((int) (Math.max(-32767f, Math.min(32767f, from[at + x] * (32767f / RANGE))) + 32768.5f) - 32768);
    }

    /** Half the size, each texel from (1 2 1) / 4 in both directions round the one it stands on. In place when {@code to} is {@code from}. */
    private void shrink(float[] from, float[] to, int n) {
        int m = n / 2;
        for (int z = 0; z < n; z += 2) {
            int a = (z == 0 ? n - 1 : z - 1) * n, b = z * n, c = b + n, o = z / 2 * m;
            for (int x = 0, l = n - 1; x < n; l = x + 1, x += 2) {
                small[o++] = 0.0625f * (from[a + l] + 2 * from[a + x] + from[a + x + 1]
                        + 2 * (from[b + l] + 2 * from[b + x] + from[b + x + 1]) + from[c + l] + 2 * from[c + x] + from[c + x + 1]);
            }
        }
        System.arraycopy(small, 0, to, 0, m * m);
    }

    /*
        A band's row: (G: blocks to the triangles' skewed cells, 2 x 2 by columns), (the anchor's place in them: fraction u, v; cell mod 4096 u, v),
        (cell / 4096 u, v; mean and root mean square wavenumber, rad/m), (what the smaller copies keep of the slopes, 1..3; ln of the limits' ratio),
        (w from, w to, rad/s; a texel in blocks; 1: has waves), (the way the tiles' wind sea, swell and wind go, rad; middle wavenumber, rad/m), then per way to lay it (blocks to tiles: x -> u, x -> v; the anchor's place on the tile u, v).
    */
    private void put(Frame f, int b, Band o, double mpb) {
        float[] d = f.data;
        int at = b * DATA_W * 4;
        double side = SIDE * o.length / mpb, ta = o.turn + 0.7, c = Math.cos(ta) / side, s = Math.sin(ta) / side;
        // turned, then skewed: u = x - y / sqrt 3, v = 2 y / sqrt 3
        double k3 = 1 / Math.sqrt(3);
        double gxu = c - s * k3, gxv = 2 * s * k3, gzu = -s - c * k3, gzv = 2 * c * k3;
        double ax = anchorX - o.driftX / mpb, az = anchorZ - o.driftZ / mpb;
        double u = gxu * ax + gzu * az, v = gxv * ax + gzv * az, fu = Math.floor(u), fv = Math.floor(v);
        double hu = Math.floor(fu / 4096), hv = Math.floor(fv / 4096);
        set(d, at, gxu, gxv, gzu, gzv);
        set(d, at + 4, u - fu, v - fv, fu - 4096 * hu, fv - 4096 * hv);
        set(d, at + 8, hu, hv, o.k1, o.k2);
        set(d, at + 12, o.keep[1] / o.keep[0], o.keep[2] / o.keep[0], o.keep[3] / o.keep[0], Math.log(EDGE_M[b] / EDGE_M[b + 1]));
        set(d, at + 16, SeaSpectrum.omega(TAU / EDGE_M[b]), SeaSpectrum.omega(TAU / EDGE_M[b + 1]), o.length / N / mpb, f.active[b] ? 1 : 0);
        set(d, at + 20, f.dirWs, f.dirSw, f.dirWind, TAU / Math.sqrt(EDGE_M[b] * EDGE_M[b + 1]));
        for (int j = 0; j < VIEWS; j++) {
            double a = viewTurn(b, j), z = viewStretch(b, j) * mpb / o.length;
            double mc = Math.cos(o.turn + a) * z, ms = Math.sin(o.turn + a) * z;
            double pu = mc * anchorX - ms * anchorZ, pv = ms * anchorX + mc * anchorZ;
            set(d, at + 4 * (HEAD + j), mc, ms, pu - Math.floor(pu), pv - Math.floor(pv));
        }
    }

    /** How far way {@code j} turns the tile (rad) and stretches it: less for the long bands, whose direction is narrower. */
    static double viewTurn(int b, int j) {
        double w = EDGE_M[b + 1] > 12 ? 0.12 : 0.24;
        return w * (2 * (j + 0.5) / VIEWS - 1);
    }

    static double viewStretch(int b, int j) {
        double w = EDGE_M[b + 1] > 12 ? 0.04 : 0.07;
        return 1 + w * (2 * ((j * 7 % VIEWS) + 0.5) / VIEWS - 1);
    }

    private static void set(float[] d, int at, double a, double b, double c, double e) {
        d[at] = (float) a;
        d[at + 1] = (float) b;
        d[at + 2] = (float) c;
        d[at + 3] = (float) e;
    }
}
