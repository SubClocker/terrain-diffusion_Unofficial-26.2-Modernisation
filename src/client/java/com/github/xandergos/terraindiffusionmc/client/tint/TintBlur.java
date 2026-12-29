package com.github.xandergos.terraindiffusionmc.client.tint;

/**
 * The arithmetic of the biome colour blend, free of the game so it can be tested offline: colour
 * samples one per quart (4x4 blocks), a Gaussian blur of them at quart resolution with the weights
 * renormalised over the quarts that are known (an unloaded chunk is no colour, not black), and the
 * bilinear interpolation of the blurred quart centres per block.
 *
 * <p>Sample layout: {@link #CH} floats per quart.
 * <ul>
 *   <li>0..2 grass colour (premultiplied by 1 - swamp), 3 non-swamp weight (1 - swamp), 4 swamp
 *   weight (1 for biomes whose grass takes vanilla's mottled swamp colour, which depends on the
 *   block position and is added per block, see {@link TintField});</li>
 *   <li>5..7 foliage, 8..10 dry foliage;</li>
 *   <li>11..13 water.</li>
 * </ul>
 * Colours are in linear light (or sRGB when the linear-light option is off), 0..1.
 */
public final class TintBlur {
    public static final int CH = 14;
    /** Output channels per quart: grass (3, normalised over non-swamp), swamp fraction, foliage (3), dry foliage (3), water (3). */
    public static final int OUT = 13;
    public static final int O_GRASS = 0, O_SWAMP = 3, O_FOLIAGE = 4, O_DRY = 7, O_WATER = 10;

    private TintBlur() {
    }

    /** Normalised Gaussian taps for sigma (quarts), radius ceil(3 sigma); one tap {1} for sigma 0. */
    public static float[] kernel(float sigmaQuarts) {
        if (sigmaQuarts <= 0f) return new float[]{1f};
        int r = (int) Math.ceil(3f * sigmaQuarts);
        float[] k = new float[2 * r + 1];
        double sum = 0;
        for (int i = -r; i <= r; i++) {
            double v = Math.exp(-0.5 * (i * i) / (sigmaQuarts * (double) sigmaQuarts));
            k[i + r] = (float) v;
            sum += v;
        }
        for (int i = 0; i < k.length; i++) k[i] /= (float) sum;
        return k;
    }

    /**
     * Blurs an {@code L x L} window of samples ({@link #CH} per quart, {@code known[i]} false where the
     * quart's chunk is not loaded) and writes the {@code n x n} centre quarts' colours ({@link #OUT}
     * each) into {@code out}. {@code L = n + 2 r} where r is the larger kernel's radius.
     *
     * @param k     kernel for grass, foliage and dry foliage
     * @param kw    kernel for water (radius at most that of {@code k})
     */
    public static void blur(float[] samples, boolean[] known, int L, int n, float[] k, float[] kw, float[] out) {
        blur(samples, known, L, n, k, kw, out, Math.max((k.length - 1) / 2, (kw.length - 1) / 2));
    }

    /** As above, for a window whose margin {@code R} may be wider than the kernels. */
    static void blur(float[] samples, boolean[] known, int L, int n, float[] k, float[] kw, float[] out, int R) {
        int r = (k.length - 1) / 2, rw = (kw.length - 1) / 2;
        // horizontal pass: rows L, columns n; accumulators: 11 land channels + weight, 3 water + weight
        int A = 16;
        Scratch sc = SCRATCH.get();
        float[] h = sc.h(L * n * A);
        float[] acc = sc.acc;
        for (int row = 0; row < L; row++) {
            for (int col = 0; col < n; col++) {
                java.util.Arrays.fill(acc, 0f);
                int cx = col + R;
                for (int t = -r; t <= r; t++) {
                    int i = row * L + cx + t;
                    if (!known[i]) continue;
                    float w = k[t + r];
                    int s = i * CH;
                    for (int ch = 0; ch < 11; ch++) acc[ch] += w * samples[s + ch];
                    acc[11] += w;
                }
                for (int t = -rw; t <= rw; t++) {
                    int i = row * L + cx + t;
                    if (!known[i]) continue;
                    float w = kw[t + rw];
                    int s = i * CH;
                    acc[12] += w * samples[s + 11];
                    acc[13] += w * samples[s + 12];
                    acc[14] += w * samples[s + 13];
                    acc[15] += w;
                }
                System.arraycopy(acc, 0, h, (row * n + col) * A, A);
            }
        }
        // vertical pass
        for (int row = 0; row < n; row++) {
            for (int col = 0; col < n; col++) {
                java.util.Arrays.fill(acc, 0f);
                int cy = row + R;
                for (int t = -r; t <= r; t++) {
                    int b = ((cy + t) * n + col) * A;
                    float w = k[t + r];
                    for (int ch = 0; ch < 12; ch++) acc[ch] += w * h[b + ch];
                }
                for (int t = -rw; t <= rw; t++) {
                    int b = ((cy + t) * n + col) * A;
                    float w = kw[t + rw];
                    for (int ch = 12; ch < 16; ch++) acc[ch] += w * h[b + ch];
                }
                int o = (row * n + col) * OUT;
                float wl = acc[11];
                if (wl <= 1e-6f) {
                    for (int ch = 0; ch < 10; ch++) out[o + ch] = Float.NaN;
                } else {
                    float nonSwamp = acc[3], swamp = acc[4];
                    float g = nonSwamp > 1e-6f ? 1f / nonSwamp : 0f;
                    out[o + O_GRASS] = acc[0] * g;
                    out[o + O_GRASS + 1] = acc[1] * g;
                    out[o + O_GRASS + 2] = acc[2] * g;
                    out[o + O_SWAMP] = swamp / Math.max(1e-6f, nonSwamp + swamp);
                    float f = 1f / wl;
                    for (int ch = 0; ch < 6; ch++) out[o + O_FOLIAGE + ch] = acc[5 + ch] * f;
                }
                float ww = acc[15];
                if (ww <= 1e-6f) {
                    out[o + O_WATER] = out[o + O_WATER + 1] = out[o + O_WATER + 2] = Float.NaN;
                } else {
                    float f = 1f / ww;
                    out[o + O_WATER] = acc[12] * f;
                    out[o + O_WATER + 1] = acc[13] * f;
                    out[o + O_WATER + 2] = acc[14] * f;
                }
            }
        }
    }


    // ---- a chunk's field ----

    /** Quarts per side of a chunk's field: its 4 plus a one-quart apron each side. */
    public static final int N = 6;
    public static final int GRASS = 0, FOLIAGE = 1, DRY_FOLIAGE = 2, WATER = 3;
    /** Raw ints per quart: grass (-1 for swamp grass), foliage, dry foliage, water (0xRRGGBB). */
    public static final int RAW_PER_QUART = 4;
    /**
     * Flag on a quart's foliage entry: its biome is a narrow landform biome (river banks, beaches,
     * marshes, oases) that keeps its own colour, blended only over {@link #NARROW_SIGMA_BLOCKS}.
     */
    public static final int NARROW = 1 << 24;
    /** Blend distance (blocks) of the narrow biomes' colours into their surroundings. */
    public static final float NARROW_SIGMA_BLOCKS = 4f;
    public static final char NONE = 0xFFFF;

    /** The raw quart samples of a chunk (16 quarts, {@link #RAW_PER_QUART} each), or null if not loaded. */
    public interface RawLookup {
        int[] get(int cx, int cz);
    }

    /**
     * Vanilla's mottled swamp grass colour at a block, or -1 if unknown. The game gives it with its top
     * byte filled (0xFFRRGGBB, a negative number): only -1 itself means unknown.
     */
    public interface SwampColour {
        int get(double x, double z);
    }

    /** Per-thread work arrays (fields are made on the meshing threads), grown as needed. */
    private static final class Scratch {
        float[] samples = new float[0], h = new float[0], narrow = new float[0];
        boolean[] known = new boolean[0];
        final float[] acc = new float[16];

        float[] narrow(int n) {
            if (narrow.length < n) narrow = new float[n];
            java.util.Arrays.fill(narrow, 0, n, 0f);
            return narrow;
        }

        float[] h(int n) {
            if (h.length < n) h = new float[n];
            return h;
        }
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    /**
     * The blurred field of chunk (cx, cz): {@code N x N} quarts of {@link #OUT} channels, from the raw
     * samples of the chunks around it; null when the chunk itself has no samples.
     */
    public static float[] field(RawLookup lookup, int cx, int cz, float sigmaBlocks, float waterSigmaBlocks, boolean linear) {
        float[] k = kernel(sigmaBlocks / 4f), kw = kernel(waterSigmaBlocks / 4f);
        int r = (k.length - 1) / 2, rw = (kw.length - 1) / 2, R = Math.max(r, rw);
        int L = N + 2 * R;
        int q0x = (cx << 2) - 1 - R, q0z = (cz << 2) - 1 - R;   // first quart of the window
        Scratch sc = SCRATCH.get();
        if (sc.samples.length < L * L * CH) sc.samples = new float[L * L * CH];
        if (sc.known.length < L * L) sc.known = new boolean[L * L];
        float[] samples = sc.samples;
        boolean[] known = sc.known;
        java.util.Arrays.fill(samples, 0, L * L * CH, 0f);
        java.util.Arrays.fill(known, 0, L * L, false);
        int c0x = q0x >> 2, c1x = (q0x + L - 1) >> 2, c0z = q0z >> 2, c1z = (q0z + L - 1) >> 2;
        boolean own = false, anyNarrow = false;
        float[] narrow = sc.narrow(L * L);
        for (int ccz = c0z; ccz <= c1z; ccz++) {
            for (int ccx = c0x; ccx <= c1x; ccx++) {
                int[] raw = lookup.get(ccx, ccz);
                if (raw == null) continue;
                if (ccx == cx && ccz == cz) own = true;
                for (int qz = 0; qz < 4; qz++) {
                    int wz = (ccz << 2) + qz - q0z;
                    if (wz < 0 || wz >= L) continue;
                    for (int qx = 0; qx < 4; qx++) {
                        int wx = (ccx << 2) + qx - q0x;
                        if (wx < 0 || wx >= L) continue;
                        int i = wz * L + wx;
                        known[i] = true;
                        int s = (qz * 4 + qx) * RAW_PER_QUART, o = i * CH;
                        if ((raw[s + 1] & NARROW) != 0) {
                            narrow[i] = 1f;
                            anyNarrow = true;
                        }
                        if (raw[s] < 0) {
                            samples[o + 4] = 1f;
                        } else {
                            unpack(raw[s], linear, samples, o);
                            samples[o + 3] = 1f;
                        }
                        unpack(raw[s + 1], linear, samples, o + 5);
                        unpack(raw[s + 2], linear, samples, o + 8);
                        unpack(raw[s + 3], linear, samples, o + 11);
                    }
                }
            }
        }
        if (!own) return null;
        float[] out = new float[N * N * OUT];
        blur(samples, known, L, N, k, kw, out, R);
        if (anyNarrow && r > 0) keepNarrow(samples, known, narrow, L, R, out);
        return out;
    }

    /**
     * Narrow landform biomes (a riverside forest a few quarts wide, a beach) would vanish under a wide
     * blur: where they are, the colour is mostly that of a short blur, by the share of narrow biome
     * around (itself blurred over {@link #NARROW_SIGMA_BLOCKS}), so they keep their colour and still
     * meet their surroundings softly.
     */
    private static void keepNarrow(float[] samples, boolean[] known, float[] narrow, int L, int R, float[] out) {
        float[] ks = kernel(NARROW_SIGMA_BLOCKS / 4f);
        int rs = (ks.length - 1) / 2;
        float[] near = new float[N * N * OUT];
        blur(samples, known, L, N, ks, new float[]{1f}, near, R);
        for (int row = 0; row < N; row++) {
            for (int col = 0; col < N; col++) {
                float sum = 0f, wsum = 0f;
                for (int a = -rs; a <= rs; a++) {
                    for (int b = -rs; b <= rs; b++) {
                        int i = (row + R + a) * L + col + R + b;
                        if (!known[i]) continue;
                        float w = ks[a + rs] * ks[b + rs];
                        sum += w * narrow[i];
                        wsum += w;
                    }
                }
                float c = wsum > 1e-6f ? sum / wsum : 0f;
                if (c <= 0f) continue;
                c = Math.min(1f, 1.5f * c);   // the strip itself (share ~0.6-1) takes its own colour fully
                int o = (row * N + col) * OUT;
                // the grass counts by its share beside the swamp's: a blur that holds swamp alone has no grass colour, not black
                float ga = (1f - out[o + O_SWAMP]) * (1f - c), gb = (1f - near[o + O_SWAMP]) * c;
                float grass = ga + gb > 1e-6f ? gb / (ga + gb) : c;
                for (int ch = 0; ch < O_WATER; ch++) {
                    float a = out[o + ch], b = near[o + ch];
                    if (Float.isNaN(a) || Float.isNaN(b)) continue;
                    out[o + ch] = a + (b - a) * (ch < O_SWAMP ? grass : c);
                }
            }
        }
    }

    /** A field in 16-bit fixed point: 0..1 as 0..65534, {@link #NONE} where no colour is known. */
    public static char[] quantise(float[] grid) {
        char[] q = new char[grid.length];
        for (int i = 0; i < grid.length; i++) {
            float v = grid[i];
            q[i] = Float.isNaN(v) ? NONE : (char) Math.round(Math.max(0f, Math.min(1f, v)) * 65534f);
        }
        return q;
    }

    /** Bilinear read of {@code count} channels from {@code ch} at block offset (lx, lz) in the chunk; NaN where none. */
    public static void bilinear(char[] grid, int ch, int count, float lx, float lz, float[] dst) {
        // quart centres at block 2 + 4 (q - 1): grid index u = (lx - 2) / 4 + 1
        float u = (lx - 2f) * 0.25f + 1f, v = (lz - 2f) * 0.25f + 1f;
        int u0 = Math.max(0, Math.min(N - 2, (int) Math.floor(u)));
        int v0 = Math.max(0, Math.min(N - 2, (int) Math.floor(v)));
        float fu = Math.max(0f, Math.min(1f, u - u0)), fv = Math.max(0f, Math.min(1f, v - v0));
        int a = (v0 * N + u0) * OUT + ch, b = a + OUT, c = a + N * OUT, d = c + OUT;
        for (int i = 0; i < count; i++) {
            char ga = grid[a + i], gb = grid[b + i], gc = grid[c + i], gd = grid[d + i];
            if (ga == NONE || gb == NONE || gc == NONE || gd == NONE) {
                dst[i] = Float.NaN;
                continue;
            }
            float top = ga + (gb - ga) * fu, bot = gc + (gd - gc) * fu;
            dst[i] = (top + (bot - top) * fv) * (1f / 65534f);
        }
    }

    private static final ThreadLocal<float[]> TMP = ThreadLocal.withInitial(() -> new float[3]);

    /**
     * The colour (0xRRGGBB) of a channel at block offset (lx, lz) of a chunk's field, or -1 where the
     * field has none. Swamp grass: vanilla's mottled colour at block (x, z), faded with the share of
     * swamp around (-1 too where all is swamp and its colour is unknown).
     */
    public static int colour(char[] g, int channel, float lx, float lz, boolean linear, SwampColour swampColour,
                             double x, double z) {
        float[] t = TMP.get();
        switch (channel) {
            case GRASS -> {
                bilinear(g, O_SWAMP, 1, lx, lz, t);
                float swamp = t[0];
                if (Float.isNaN(swamp)) return -1;
                float sr = 0f, sg = 0f, sb = 0f;
                int sc = swamp > 0.002f ? swampColour.get(x, z) : -1;
                if (sc != -1) {
                    unpack(sc, linear, t, 0);
                    sr = t[0]; sg = t[1]; sb = t[2];
                } else {
                    if (swamp >= 0.998f) return -1;   // no other grass around to take the colour of
                    swamp = 0f;
                }
                if (swamp >= 0.998f) return pack(sr, sg, sb, linear);
                bilinear(g, O_GRASS, 3, lx, lz, t);
                float k = 1f - swamp;
                return pack(k * t[0] + swamp * sr, k * t[1] + swamp * sg, k * t[2] + swamp * sb, linear);
            }
            case FOLIAGE, DRY_FOLIAGE, WATER -> {
                int ch = channel == FOLIAGE ? O_FOLIAGE : channel == DRY_FOLIAGE ? O_DRY : O_WATER;
                bilinear(g, ch, 3, lx, lz, t);
                if (Float.isNaN(t[0])) return -1;
                return pack(t[0], t[1], t[2], linear);
            }
            default -> {
                return -1;
            }
        }
    }

    // ---- sRGB <-> linear ----

    private static final float[] TO_LINEAR = new float[256];
    private static final int LUT = 4096;
    private static final byte[] TO_SRGB = new byte[LUT + 1];

    static {
        for (int i = 0; i < 256; i++) {
            double c = i / 255.0;
            TO_LINEAR[i] = (float) (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
        for (int i = 0; i <= LUT; i++) {
            double l = i / (double) LUT;
            double c = l <= 0.0031308 ? 12.92 * l : 1.055 * Math.pow(l, 1 / 2.4) - 0.055;
            TO_SRGB[i] = (byte) Math.max(0, Math.min(255, Math.round(c * 255)));
        }
    }

    public static float toLinear(int c8) {
        return TO_LINEAR[c8 & 0xFF];
    }

    /** Linear 0..1 to sRGB 0..255 (a 4097-entry table, at most one step off near black). */
    public static int toSrgb(float l) {
        int i = Math.round(Math.max(0f, Math.min(1f, l)) * LUT);
        return TO_SRGB[i] & 0xFF;
    }

    /** Unpacks a 0xRRGGBB colour into dst[at..at+2], in linear light when {@code linear}. */
    public static void unpack(int rgb, boolean linear, float[] dst, int at) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        if (linear) {
            dst[at] = TO_LINEAR[r];
            dst[at + 1] = TO_LINEAR[g];
            dst[at + 2] = TO_LINEAR[b];
        } else {
            dst[at] = r / 255f;
            dst[at + 1] = g / 255f;
            dst[at + 2] = b / 255f;
        }
    }

    /** Packs dst[at..at+2] (linear light when {@code linear}) into 0xRRGGBB. */
    public static int pack(float r, float g, float b, boolean linear) {
        int ri, gi, bi;
        if (linear) {
            ri = toSrgb(r);
            gi = toSrgb(g);
            bi = toSrgb(b);
        } else {
            ri = Math.max(0, Math.min(255, Math.round(r * 255f)));
            gi = Math.max(0, Math.min(255, Math.round(g * 255f)));
            bi = Math.max(0, Math.min(255, Math.round(b * 255f)));
        }
        return (ri << 16) | (gi << 8) | bi;
    }
}
