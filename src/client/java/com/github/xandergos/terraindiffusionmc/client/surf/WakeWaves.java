package com.github.xandergos.terraindiffusionmc.client.surf;

import com.github.xandergos.terraindiffusionmc.hydro.WakeFlow;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The waves that stand round a thing in running water, worked out from the equations of water waves instead of drawn. Pure
 * Java; metres are blocks.
 *
 * <p>The water has to flow round the thing: its pressure rises to {@code rho U^2 / 2} in front, falls beside it and stays
 * low in the slack behind. A lid on the water would take that up; without one the surface gives way, and gives way as a
 * running water's surface does, by waves. In wavenumbers, with the lid's pressure head P (the double-body flow of the
 * theory of ships' waves),
 * <pre>  zeta = P g k T / (g k T - (U kx - i nu)^2),   T = tanh(k h),   nu = 2 nu_t k^2,</pre>
 * the steady answer of a stream U of depth h (Lamb, Hydrodynamics, 256). All the known patterns come out of that by
 * themselves: slow and hydrostatic round a large thing; behind it the waves of {@code 2 pi U^2 / g} inside Kelvin's 19.5
 * degrees, their highest ones on a narrower V behind a thing that is short against them (Rabaud and Moisy 2013); no waves
 * across the stream but Mach's V where the water runs faster than waves in it can, {@code U > (g h)^(1/2)}. The turbulence
 * of a river takes them down, short ones first ({@code nu_t = 0.07 u* h}, less for waves shorter than the river is deep: the
 * large eddies only carry them about).
 *
 * <p>A rock under the surface lifts the water over it instead: {@code zeta = b (U kx)^2 / ((U kx)^2 cosh k h - g k sinh k h)}
 * for a bed raised by b (Lamb, 246).
 */
final class WakeWaves {
    /** The slowest water with waves long enough for the picture's grid (m/s). */
    static final double SLOWEST = 0.85;
    /** Samples per block, and the part of the plane that is kept: along the stream from -BEFORE, sideways from 0 on. */
    static final int PER = 8, BEFORE = 8, ALONG = 44, ASIDE = 14, W = (BEFORE + ALONG) * PER, H = ASIDE * PER + 1;
    private static final int NS = 512, NN = 256, AT = 104;
    private static final double SURFACE_TENSION = 7.3e-5;
    /** Tables kept (190 KB each), and how many may be made for one picture: beyond that the next like one serves. */
    private static final int KEEP = 96, FRESH = 64;

    /** How much of the white water stays as a thin veil when the rest is gone. */
    private static final double VEIL = 0.48;

    /**
     * The pattern of one kind of thing: height over the still water (blocks), and the white water (0..255) of the first wave
     * with what the stream takes along of it, and of those after it.
     */
    static final class Table {
        final short[] height = new short[W * H];
        final byte[] foam = new byte[W * H], later = new byte[W * H];
        double u;
    }

    /** What is told apart: speed, width, length, depth, and the depth over a thing under the surface (0: it stands out). */
    record Key(int u, int d, int l, int h, int over) {
    }

    private final Map<Key, Table> tables = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Table> e) {
            return size() > KEEP;
        }
    };
    /** Tables made so far. */
    int made;
    private int fresh;

    private static final double[] WIDTHS = {0.25, 0.5, 1, 1.45, 2, 3, 4.3, 6, 8.5}, LENGTHS = {0.3, 1, 2, 4, 8}, DEPTHS = {0.6, 1.2, 2, 3.4, 8}, OVER = {0, 0.15, 0.4, 0.89};

    private static final double STEP = 0.12;

    /**
     * What stands in most rivers, made before it is needed: rocks and posts of one block, straight or askew to the current,
     * and of two, at up to 2.7 m/s, and one block in fast shallow water. {width, length, depth, first speed, last speed}.
     */
    private static final int[][] COMMON = {{2, 1, 4, 0, 9}, {2, 2, 4, 0, 9}, {4, 2, 4, 1, 8}, {2, 1, 2, 7, 11}, {2, 2, 2, 8, 10}};
    private int prepared;

    /** Makes the next of the usual tables; false when all are there. */
    boolean prepare() {
        int n = prepared++;
        for (int[] c : COMMON) {
            int speeds = c[4] - c[3] + 1;
            if (n >= speeds) {
                n -= speeds;
                continue;
            }
            Key k = new Key(c[3] + n, c[0], c[1], c[2], 0);
            if (!tables.containsKey(k)) tables.put(k, make(k));
            return true;
        }
        return false;
    }

    private static Table make(Key k) {
        return make(SLOWEST * Math.exp(STEP * k.u), WIDTHS[k.d], LENGTHS[k.l], DEPTHS[k.h], OVER[k.over]);
    }

    /** A new picture is begun. */
    void begin() {
        fresh = 0;
    }

    private static int nearest(double[] of, double v) {
        int best = 0;
        for (int i = 1; i < of.length; i++) {
            if (Math.abs(Math.log((of[i] + 0.02) / (v + 0.02))) < Math.abs(Math.log((of[best] + 0.02) / (v + 0.02)))) best = i;
        }
        return best;
    }

    /** The table next to a thing {@code d} wide and {@code l} long in water of speed {@code u} (m/s) and depth {@code h}; {@code over}: the water's depth on top of it. */
    Table table(double u, double d, double l, double h, double over) {
        // (the picture is stretched from the table's speed to the thing's: a table for every eighth is enough)
        int iu = (int) Math.round(Math.log(u / SLOWEST) / STEP);
        // (water deeper than the waves are long is all the same to them)
        double deep = WakeFlow.G * h / (u * u) > 4 && over <= 0 ? 8 : h;
        Key k = new Key(Math.max(0, Math.min(20, iu)), nearest(WIDTHS, d), nearest(LENGTHS, l), nearest(DEPTHS, deep), over <= 0 ? 0 : Math.max(1, nearest(OVER, over)));
        Table t = tables.get(k);
        if (t == null) {
            if (fresh >= FRESH) {
                Key like = null;
                int least = Integer.MAX_VALUE;
                for (Key o : tables.keySet()) {
                    int far = 3 * Math.abs(o.u - k.u) + 2 * Math.abs(o.d - k.d) + Math.abs(o.l - k.l) + 2 * Math.abs(o.h - k.h) + 9 * Math.abs(o.over - k.over);
                    if (far < least) {
                        least = far;
                        like = o;
                    }
                }
                return tables.get(like);
            }
            t = make(k);
            tables.put(k, t);
            made++;
            fresh++;
        }
        return t;
    }

    /** The pressure head under a lid over the velocity head, 1 where the water is brought to rest; (s, n) from the thing's middle. */
    static double pressure(double s, double n, double d, double l) {
        double a = 0.5 * d, nose = -0.5 * l + Math.min(a, 0.5 * l), tail = 0.5 * l, m = Math.abs(n);
        double x = s - nose, r = Math.hypot(x, n), front;
        if (x <= 0) {
            double q = Math.max(r, a), c = x / Math.max(r, 1e-6), sn = n / Math.max(r, 1e-6), k = a * a / (q * q);
            // potential flow round a cylinder: 1 - |q|^2, held at what real water keeps beside a rough one
            double u = 1 - k * (c * c - sn * sn), v = 2 * k * c * sn;
            front = Math.max(-1.0, 1 - u * u - v * v);
        } else {
            double q = Math.max(m, a), k = a * a / (q * q + 0.25 * x * x);
            front = Math.max(-1.0, 1 - (1 + k) * (1 + k)) * Math.exp(-(x * x) / (1.2 * d * d));
        }
        double b = s - tail;
        double back = s < nose ? 0 : -0.75 * Math.exp(-Math.pow(Math.max(b, 0) / (1.1 * d), 2)) * Math.exp(-Math.pow(Math.max(0, m - 0.8 * a) / (0.5 * a), 2));
        return x <= 0 ? front : Math.min(front, back);
    }

    /**
     * One table. The thing is alike on both sides and its waves are real numbers, so half the rows and half the wavenumbers
     * along the stream hold all there is to know: a third of the work of a plain transform there and back.
     */
    private static Table make(double u, double d, double l, double h, double over) {
        int rows = NN / 2 + 1, half = NS / 2 + 1;
        double ds = 1.0 / PER, head = WakeFlow.head(u);
        double[] source = new double[rows * NS];
        for (int j = 0; j < rows; j++) {
            double y = j * ds;
            for (int i = 0; i < NS; i++) {
                double s = (i - AT) * ds;
                if (over > 0) {
                    double p = Math.pow(2 * s / l, 4) + Math.pow(2 * y / d, 4);
                    source[j * NS + i] = (h - over) * Math.exp(-0.7 * p);
                } else {
                    source[j * NS + i] = head * pressure(s, y, d, l);
                }
            }
        }
        double[] re = new double[rows * half], im = new double[rows * half], a = new double[NS], b = new double[NS];
        // along the stream, two rows in one transform: one as its real part, one as its imaginary part
        for (int j = 0; j < rows; j += 2) {
            boolean two = j + 1 < rows;
            System.arraycopy(source, j * NS, a, 0, NS);
            if (two) System.arraycopy(source, (j + 1) * NS, b, 0, NS);
            else java.util.Arrays.fill(b, 0);
            fft(a, b, NS, false);
            for (int i = 0; i < half; i++) {
                int m = NS - i & NS - 1, o = j * half + i;
                re[o] = 0.5 * (a[i] + a[m]);
                im[o] = 0.5 * (b[i] - b[m]);
                if (two) {
                    re[o + half] = 0.5 * (b[i] + b[m]);
                    im[o + half] = 0.5 * (a[m] - a[i]);
                }
            }
        }
        double nu = 0.07 * u * Math.sqrt(0.5 * WakeFlow.friction(h));
        double soft = 0.08 * Math.min(d, 1.5);
        for (int i = 0; i < half; i++) {
            double kx = 2 * Math.PI * i / (NS * ds);
            // across it, there and back; what is on the other side is the same
            for (int j = 0; j < rows; j++) {
                a[j] = a[NN - j & NN - 1] = re[j * half + i];
                b[j] = b[NN - j & NN - 1] = im[j * half + i];
            }
            fft(a, b, NN, false);
            for (int j = 0; j < rows; j++) {
                double ky = 2 * Math.PI * j / (NN * ds), k = Math.sqrt(kx * kx + ky * ky);
                if (k < 1e-9) {
                    a[j] = b[j] = 0;
                    continue;
                }
                // (u kx - i gamma)^2, gamma the damping
                double g = 2 * nu * h / (1 + k * h / 2) * k * k + 0.02 * u, w = u * kx, qr = w * w - g * g, qi = -2 * w * g;
                double grav = (WakeFlow.G + SURFACE_TENSION * k * k) * k, nr, ni, dr, di;
                if (over > 0) {
                    double kh = Math.min(k * h, 30), c = Math.cosh(kh), sh = Math.sinh(kh);
                    nr = qr;
                    ni = qi;
                    dr = qr * c - grav * sh;
                    di = qi * c;
                } else {
                    double w0 = k * h > 19 ? grav : grav * Math.tanh(k * h);
                    nr = w0;
                    ni = 0;
                    dr = w0 - qr;
                    di = -qi;
                }
                double m = 1 / (dr * dr + di * di), ar = (nr * dr + ni * di) * m, ai = (ni * dr - nr * di) * m, low = Math.exp(-0.5 * k * k * soft * soft);
                double x = a[j], y = b[j];
                a[j] = a[NN - j & NN - 1] = (x * ar - y * ai) * low;
                b[j] = b[NN - j & NN - 1] = (x * ai + y * ar) * low;
            }
            fft(a, b, NN, true);
            for (int j = 0; j < rows; j++) {
                re[j * half + i] = a[j];
                im[j * half + i] = i == half - 1 ? 0 : b[j];
            }
        }
        Table t = new Table();
        t.u = u;
        float[] high = new float[W * H];
        double most = over > 0 ? 0.6 * over : head, least = over > 0 ? 0.7 * over : 1.1 * head;
        for (int j = 0; j < H; j++) {
            double y = j * ds;
            if (j % 2 == 0) {
                for (int i = 0; i < half; i++) {
                    int o = j * half + i, m = NS - i & NS - 1;
                    double r = re[o], q = im[o], r2 = re[o + half], q2 = im[o + half];
                    a[m] = r + q2;
                    b[m] = r2 - q;
                    a[i] = r - q2;
                    b[i] = q + r2;
                }
                fft(a, b, NS, true);
            }
            double[] row = j % 2 == 0 ? a : b;
            for (int i = 0; i < W; i++) {
                double s = i * ds - BEFORE, z = row[i + AT - BEFORE * PER];
                if (over <= 0) {
                    // right at the thing the water stands as high as its pressure says (Bernoulli), whatever the waves farther off
                    double out = Math.max(Math.max(-0.5 * l - s, s - 0.5 * l), y - 0.5 * d), r = Math.max(0, out) / (0.42 * d);
                    if (r < 4) z += (source[j * NS + i + AT - BEFORE * PER] - z) * Math.exp(-r * r);
                }
                // waves cannot stand higher than the head that makes them, nor sink deeper
                z = z > 0 ? most * Math.tanh(z / most) : least * Math.tanh(z / least);
                // (they end before the kept part does)
                double end = WakeFlow.smooth((ALONG - 1 - s) / 14) * WakeFlow.smooth((ASIDE - 0.5 - y) / 5) * WakeFlow.smooth((s + BEFORE - 0.5) / 3);
                high[j * W + i] = (float) (z * end);
                t.height[j * W + i] = Float.floatToFloat16(high[j * W + i]);
            }
        }
        // where the water climbs a wave too steeply, it breaks on the side it comes from, and carries the foam on: most of it
        // is gone after half a second, but a thin veil stays for two or three and drifts down the river
        double less = Math.exp(-ds / (0.3 + 0.35 * u)), thin = Math.exp(-ds / (1.0 + 2.2 * u)), wave = 0.64 * u * u;
        for (int j = 0; j < H; j++) {
            double now = 0, left = 0, after = 0;
            for (int i = 1; i < W - 1; i++) {
                int o = j * W + i;
                double sl = (high[o + 1] - high[o - 1]) / (2 * ds), sn = (high[Math.min(j + 1, H - 1) * W + i] - high[Math.abs(j - 1) * W + i]) / (2 * ds);
                double steep = sl > 0 ? Math.hypot(sl, 0.7 * sn) : 0.4 * Math.abs(sn);
                double src = WakeFlow.smooth((steep - 0.30) / 0.36), far = Math.max(0, i * ds - BEFORE - 0.5 * l) / wave, first = Math.exp(-far * far);
                now = Math.max(src * first, now * less);
                left = Math.max(VEIL * src * first, left * thin);
                after = Math.max(src * (1 - first), after * less);
                t.foam[o] = (byte) Math.round(255 * Math.max(now, left));
                t.later[o] = (byte) Math.round(255 * after);
            }
        }
        return t;
    }

    // --- Fourier transform ----------------------------------------------------------------------------

    private static final double[] COS = new double[NS / 2], SIN = new double[NS / 2];

    static {
        for (int i = 0; i < NS / 2; i++) {
            COS[i] = Math.cos(2 * Math.PI * i / NS);
            SIN[i] = Math.sin(2 * Math.PI * i / NS);
        }
    }

    /** In place, {@code n} a power of two up to {@link #NS}. */
    private static void fft(double[] re, double[] im, int n, boolean back) {
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            int half = len / 2, step = NS / len;
            for (int i = 0; i < n; i += len) {
                for (int k = 0; k < half; k++) {
                    double c = COS[k * step], s = back ? SIN[k * step] : -SIN[k * step];
                    int p = i + k, q = p + half;
                    double x = re[q] * c - im[q] * s, y = re[q] * s + im[q] * c;
                    re[q] = re[p] - x;
                    im[q] = im[p] - y;
                    re[p] += x;
                    im[p] += y;
                }
            }
        }
        if (back) {
            for (int i = 0; i < n; i++) {
                re[i] /= n;
                im[i] /= n;
            }
        }
    }
}
