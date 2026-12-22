package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * Bilinear and bicubic resampling a row at a time. The formulas, the order of every sum and so every bit are those of
 * the plain per-pixel loops; what differs is that nothing is worked out twice: positions and weights are found once
 * per column, and the source pixels beside each output column are laid out once per source row (an output row at scale
 * 8 shares them with seven others), which leaves inner loops over plain arrays that the compiler turns into vector
 * instructions. It does so only where every array of a loop is read and written at the loop's own index: with an offset
 * on one of them it has to allow for two of them being the same array. That is why the rows are arrays of their own
 * here, and why a shifted row is copied first (5 to 9 times faster than the loop with the offset).
 */
final class Resample {
    private Resample() {
    }

    /** Along one axis, for each output pixel: the two source pixels beside it (clamped) and the share of the second. */
    static final class Axis {
        final int[] lo, hi;
        final float[] w;

        private Axis(int n) {
            lo = new int[n];
            hi = new int[n];
            w = new float[n];
        }

        /** Output pixels {@code from..from + n} of {@code dst} pixels laid over {@code src} (align_corners=False, as in PyTorch). */
        static Axis resize(int src, int dst, int from, int n) {
            Axis a = new Axis(n);
            for (int k = 0; k < n; k++) {
                float p = ((from + k + 0.5f) * src / dst) - 0.5f;
                int i = (int) Math.floor(p);
                a.w[k] = p - i;
                a.lo[k] = Math.max(0, Math.min(src - 1, i));
                a.hi[k] = Math.max(0, Math.min(src - 1, i + 1));
            }
            return a;
        }

        /** Points at the given positions among {@code src} samples, held to the first and last. */
        static Axis at(float[] pos, int src) {
            Axis a = new Axis(pos.length);
            for (int k = 0; k < pos.length; k++) {
                float p = Math.max(0f, Math.min(src - 1f, pos[k]));
                int i = (int) p;
                a.lo[k] = i;
                a.hi[k] = Math.min(src - 1, i + 1);
                a.w[k] = p - i;
            }
            return a;
        }
    }

    /** Bilinear samples of a row-major source, a row of outputs at a time. */
    static final class Bilinear {
        private final float[] src;
        private final int off, stride, n;
        private final Axis rows, cols;
        private final float[] left;
        /** The source pixels left and right of every output column, of the two source rows in use. */
        private float[] l0, r0, l1, r1;
        private int row0 = -1, row1 = -1;
        private final float[] line;

        /** The source starts at {@code src[off]}, its rows {@code stride} apart. */
        Bilinear(float[] src, int off, int stride, Axis rows, Axis cols) {
            this.src = src;
            this.off = off;
            this.stride = stride;
            this.rows = rows;
            this.cols = cols;
            n = cols.w.length;
            left = new float[n];
            for (int c = 0; c < n; c++) left[c] = 1 - cols.w[c];
            l0 = new float[n];
            r0 = new float[n];
            l1 = new float[n];
            r1 = new float[n];
            line = new float[n];
        }

        private void load(int row, float[] l, float[] r) {
            int o = off + row * stride;
            for (int c = 0; c < n; c++) {
                l[c] = src[o + cols.lo[c]];
                r[c] = src[o + cols.hi[c]];
            }
        }

        /** Writes output row {@code r} to {@code out}, from {@code o}. */
        void row(int r, float[] out, int o) {
            int a = rows.lo[r], b = rows.hi[r];
            if (a != row0) {
                if (a == row1) {   // one source row on: the lower of the pair becomes the upper
                    float[] t = l0;
                    l0 = l1;
                    l1 = t;
                    t = r0;
                    r0 = r1;
                    r1 = t;
                    row1 = -1;
                } else {
                    load(a, l0, r0);
                }
                row0 = a;
            }
            if (b != row1) {
                load(b, l1, r1);
                row1 = b;
            }
            float wr = rows.w[r], up = 1 - wr;
            float[] left = this.left, right = cols.w, l0 = this.l0, r0 = this.r0, l1 = this.l1, r1 = this.r1, line = this.line;
            for (int c = 0; c < line.length; c++)
                line[c] = up * left[c] * l0[c] + up * right[c] * r0[c] + wr * left[c] * l1[c] + wr * right[c] * r1[c];
            System.arraycopy(line, 0, out, o, n);
        }
    }

    /**
     * Bicubic (Catmull-Rom) resize of a row-major source: output rows {@code r0..r0 + H} and columns {@code c0..c0 + W}
     * of {@code dstH x dstW}. Every source row is interpolated along its length once and kept while output rows need it.
     */
    static void bicubic(float[] src, int srcH, int srcW, int dstH, int dstW, int r0, int c0, int H, int W, RowSink out) {
        int[] at = new int[W];
        float[] k0 = new float[W], k1 = new float[W], k2 = new float[W], k3 = new float[W], w = new float[4];
        for (int c = 0; c < W; c++) {
            float p = ((c0 + c + 0.5f) * srcW / dstW) - 0.5f;
            at[c] = (int) Math.floor(p);
            catmullRom(p - at[c], w);
            k0[c] = w[0];
            k1[c] = w[1];
            k2[c] = w[2];
            k3[c] = w[3];
        }
        float[][] kept = new float[4][W];
        int[] of = {-1, -1, -1, -1};   // which source row each holds
        float[][] use = new float[4][];
        for (int r = 0; r < H; r++) {
            float p = ((r0 + r + 0.5f) * srcH / dstH) - 0.5f;
            int y = (int) Math.floor(p);
            catmullRom(p - y, w);
            for (int a = 0; a < 4; a++) {
                int row = Math.max(0, Math.min(srcH - 1, y - 1 + a)), slot = row & 3;
                float[] h = kept[slot];
                if (of[slot] != row) {   // the four rows in use follow each other, so no two share a slot
                    of[slot] = row;
                    int o = row * srcW;
                    for (int c = 0; c < W; c++) {
                        int x = at[c];
                        if (x >= 1 && x < srcW - 2) {
                            h[c] = 0f + k0[c] * src[o + x - 1] + k1[c] * src[o + x] + k2[c] * src[o + x + 1] + k3[c] * src[o + x + 2];
                        } else {
                            h[c] = 0f + k0[c] * src[o + clamp(x - 1, srcW)] + k1[c] * src[o + clamp(x, srcW)]
                                    + k2[c] * src[o + clamp(x + 1, srcW)] + k3[c] * src[o + clamp(x + 2, srcW)];
                        }
                    }
                }
                use[a] = h;
            }
            float[] d = out.row(r), h0 = use[0], h1 = use[1], h2 = use[2], h3 = use[3];
            float w0 = w[0], w1 = w[1], w2 = w[2], w3 = w[3];
            for (int c = 0; c < W; c++) d[c] = 0f + w0 * h0[c] + w1 * h1[c] + w2 * h2[c] + w3 * h3[c];
        }
    }

    /** Where a row of output goes. */
    interface RowSink {
        float[] row(int r);
    }

    private static int clamp(int x, int n) {
        return Math.max(0, Math.min(n - 1, x));
    }

    /** Catmull-Rom weights of the samples at -1, 0, 1, 2 for a point t (0..1) past sample 0. */
    private static void catmullRom(float t, float[] w) {
        float t2 = t * t, t3 = t2 * t;
        w[0] = 0.5f * (-t3 + 2f * t2 - t);
        w[1] = 0.5f * (3f * t3 - 5f * t2 + 2f);
        w[2] = 0.5f * (-3f * t3 + 4f * t2 + t);
        w[3] = 0.5f * (t3 - t2);
    }

    /**
     * Bilinear values of a row-major grid {@code gW} wide at rows {@code y0 + fy} and columns {@code x0 + fx}: along the
     * rows first, then between them, {@code (a (1 - fx) + b fx) (1 - fy) + (c (1 - fx) + d fx) fy}.
     */
    static float[] grid(float[] g, int gW, int[] y0, float[] fy, int[] x0, float[] fx) {
        int H = y0.length, W = x0.length, have = Integer.MIN_VALUE;
        float[] out = new float[H * W], a = new float[W], b = new float[W], line = new float[W];
        for (int i = 0; i < H; i++) {
            int y = y0[i];
            if (y != have) {
                if (y == have + 1) {
                    float[] t = a;
                    a = b;
                    b = t;
                } else {
                    along(g, y * gW, x0, fx, a);
                }
                along(g, (y + 1) * gW, x0, fx, b);
                have = y;
            }
            float f = fy[i], e = 1 - f;
            for (int j = 0; j < W; j++) line[j] = a[j] * e + b[j] * f;
            System.arraycopy(line, 0, out, i * W, W);
        }
        return out;
    }

    private static void along(float[] g, int o, int[] x0, float[] fx, float[] out) {
        for (int j = 0; j < out.length; j++) out[j] = g[o + x0[j]] * (1 - fx[j]) + g[o + x0[j] + 1] * fx[j];
    }

    /** Separable blur with kernel {@code k} (odd length), the edge pixels repeated outwards, of a row-major {@code H x W}. */
    static float[] blur(float[] src, int H, int W, float[] k) {
        int pad = k.length / 2;
        float[][] tmp = new float[H][W], taps = new float[k.length][];
        float[][] shifted = new float[k.length][W];
        float[] wide = new float[W + 2 * pad], out = new float[H * W], sum = new float[W];
        for (int r = 0; r < H; r++) {
            java.util.Arrays.fill(wide, 0, pad, src[r * W]);
            System.arraycopy(src, r * W, wide, pad, W);
            java.util.Arrays.fill(wide, pad + W, W + 2 * pad, src[r * W + W - 1]);
            for (int q = 0; q < k.length; q++) System.arraycopy(wide, q, shifted[q], 0, W);
            weighted(shifted, k, tmp[r]);
        }
        for (int r = 0; r < H; r++) {
            for (int q = 0; q < k.length; q++) taps[q] = tmp[Math.max(0, Math.min(H - 1, r + q - pad))];
            weighted(taps, k, sum);
            System.arraycopy(sum, 0, out, r * W, W);
        }
        return out;
    }

    /** {@code sum = 0 + rows[0] k[0] + rows[1] k[1] + ...}, added in that order, four rows to a pass. */
    private static void weighted(float[][] rows, float[] k, float[] sum) {
        java.util.Arrays.fill(sum, 0f);
        int q = 0;
        for (; q + 4 <= k.length; q += 4) add4(sum, rows[q], rows[q + 1], rows[q + 2], rows[q + 3], k[q], k[q + 1], k[q + 2], k[q + 3]);
        for (; q < k.length; q++) add1(sum, rows[q], k[q]);
    }

    private static void add4(float[] s, float[] a, float[] b, float[] c, float[] d, float ka, float kb, float kc, float kd) {
        for (int i = 0; i < s.length; i++) s[i] = s[i] + a[i] * ka + b[i] * kb + c[i] * kc + d[i] * kd;
    }

    private static void add1(float[] s, float[] a, float ka) {
        for (int i = 0; i < s.length; i++) s[i] += a[i] * ka;
    }
}
