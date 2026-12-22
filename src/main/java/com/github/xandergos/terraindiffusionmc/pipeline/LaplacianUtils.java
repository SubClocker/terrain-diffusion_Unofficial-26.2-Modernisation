package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * Port of terrain_diffusion/data/laplacian_encoder.py.
 *
 * <p>Implements laplacian_decode and laplacian_denoise used by WorldPipeline._compute_elev.
 * Uses bilinear interpolation and Gaussian blur on 2D float arrays.
 */
public final class LaplacianUtils {

    /**
     * laplacian_decode: upsample lowres to residual size (bilinear) and add residual.
     *
     * @param residual 2D array (H, W)
     * @param lowres   2D array (h, w) where h <= H
     * @return decoded array (H, W) = residual + bilinear_upsample(lowres, H, W)
     */
    public static float[][] laplacianDecode(float[][] residual, float[][] lowres) {
        float[][] result = bilinearResize(lowres, residual.length, residual[0].length);
        for (int r = 0; r < result.length; r++)
            for (int c = 0; c < result[r].length; c++)
                result[r][c] = residual[r][c] + result[r][c];
        return result;
    }

    /**
     * laplacian_denoise(residual, lowres, sigma) with extrapolate=True:
     * 1. decoded = laplacian_decode(residual, lowres, extrapolate=True)
     * 2. _, new_lowres = laplacian_encode(decoded, lowres.shape[-1], sigma)
     * Returns (residual unchanged, new_lowres)
     */
    public static float[][] laplacianDenoise(float[][] residual, float[][] lowres, float sigma) {
        int H = residual.length, W = residual[0].length, lH = lowres.length, lW = lowres[0].length;
        return rows(laplacianDenoise(flat(residual), H, W, flat(lowres), lH, lW, sigma), lH, lW);
    }

    /**
     * {@link #laplacianDenoise(float[][], float[][], float)} on row-major arrays. Of the decoded terrain, only the
     * pixels the encoder's downsampling reads are made: four in every 8 x 8.
     */
    static float[] laplacianDenoise(float[] residual, int H, int W, float[] lowres, int lH, int lW, float sigma) {
        // Step 1: decode with extrapolation: the low resolution with one linearly extrapolated pixel per side,
        // resized by (H / lH) in each dimension, the middle kept
        float[] padded = extrapolated(lowres, lH, lW);
        int newH = (int) Math.round(H + 2.0 * H / lH), newW = (int) Math.round(W + 2.0 * W / lW);
        int padH = (int) Math.round((double) H / lH), padW = (int) Math.round((double) W / lW);
        Resample.Axis upR = Resample.Axis.resize(lH + 2, newH, padH, H), upC = Resample.Axis.resize(lW + 2, newW, padW, W);

        // Step 2: laplacian_encode(decoded, lW, sigma)
        // = downsample to (lH, lW), blur, return blurred as new_lowres
        Resample.Axis downR = Resample.Axis.resize(H, lH, 0, lH), downC = Resample.Axis.resize(W, lW, 0, lW);
        float[] down = new float[lH * lW];
        for (int r = 0; r < lH; r++) {
            int y0 = downR.lo[r], y1 = downR.hi[r];
            float wr = downR.w[r];
            for (int c = 0; c < lW; c++) {
                int x0 = downC.lo[c], x1 = downC.hi[c];
                float wc = downC.w[c];
                down[r * lW + c] = (1 - wr) * (1 - wc) * decoded(residual, W, padded, lW + 2, upR, upC, y0, x0)
                        + (1 - wr) * wc * decoded(residual, W, padded, lW + 2, upR, upC, y0, x1)
                        + wr * (1 - wc) * decoded(residual, W, padded, lW + 2, upR, upC, y1, x0)
                        + wr * wc * decoded(residual, W, padded, lW + 2, upR, upC, y1, x1);
            }
        }
        return Resample.blur(down, lH, lW, gaussianKernel1D(sigma)[0]);
    }

    private static float decoded(float[] residual, int W, float[] low, int lowW, Resample.Axis upR, Resample.Axis upC, int r, int c) {
        float wr = upR.w[r], wc = upC.w[c];
        int a = upR.lo[r] * lowW, b = upR.hi[r] * lowW, x0 = upC.lo[c], x1 = upC.hi[c];
        return residual[r * W + c] + ((1 - wr) * (1 - wc) * low[a + x0]
                + (1 - wr) * wc * low[a + x1]
                + wr * (1 - wc) * low[b + x0]
                + wr * wc * low[b + x1]);
    }

    static float[] flat(float[][] a) {
        int W = a[0].length;
        float[] out = new float[a.length * W];
        for (int r = 0; r < a.length; r++) System.arraycopy(a[r], 0, out, r * W, W);
        return out;
    }

    static float[][] rows(float[] a, int H, int W) {
        float[][] out = new float[H][W];
        for (int r = 0; r < H; r++) System.arraycopy(a, r * W, out[r], 0, W);
        return out;
    }

    /**
     * Bicubic (Catmull-Rom) resize, with the same sample positions as {@link #bilinearResize}
     * (align_corners=False). Unlike bilinear, whose contours bend at every source pixel edge, the
     * surface is smooth across pixel edges, so level lines (a coastline, for one) come out as
     * smooth curves instead of runs of straight steps one source pixel long. Each output reads
     * the 4x4 source pixels around it; keep two source pixels of margin around the part used so
     * no edge is clamped.
     */
    public static float[][] bicubicResize(float[][] src, int dstH, int dstW) {
        float[][] dst = new float[dstH][dstW];
        Resample.bicubic(flat(src), src.length, src[0].length, dstH, dstW, 0, 0, dstH, dstW, r -> dst[r]);
        return dst;
    }

    /** Bilinear resize (align_corners=False, as in PyTorch). */
    public static float[][] bilinearResize(float[][] src, int dstH, int dstW) {
        int srcH = src.length, srcW = src[0].length;
        float[][] dst = new float[dstH][dstW];
        Resample.Bilinear up = new Resample.Bilinear(flat(src), 0, srcW,
                Resample.Axis.resize(srcH, dstH, 0, dstH), Resample.Axis.resize(srcW, dstW, 0, dstW));
        for (int r = 0; r < dstH; r++) up.row(r, dst[r], 0);
        return dst;
    }

    /**
     * The first {@code channels} planes of a row-major (C, srcH, srcW) array resized as {@link #bilinearResize} would to
     * {@code dstH x dstW}, of which only the {@code H x W} window from row {@code r0}, column {@code c0} is made.
     */
    static float[] bilinearCrop(float[] src, int channels, int srcH, int srcW, int dstH, int dstW, int r0, int c0, int H, int W) {
        Resample.Axis rows = Resample.Axis.resize(srcH, dstH, r0, H), cols = Resample.Axis.resize(srcW, dstW, c0, W);
        float[] out = new float[channels * H * W];
        for (int ch = 0; ch < channels; ch++) {
            Resample.Bilinear up = new Resample.Bilinear(src, ch * srcH * srcW, srcW, rows, cols);
            for (int r = 0; r < H; r++) up.row(r, out, (ch * H + r) * W);
        }
        return out;
    }

    /** A low-resolution image with one pixel more on every side, linearly extrapolated (for laplacian_denoise extrapolate=True). */
    private static float[] extrapolated(float[] src, int sH, int sW) {
        int W = sW + 2;
        float[] padded = new float[(sH + 2) * W];
        for (int r = 0; r < sH; r++) System.arraycopy(src, r * sW, padded, (r + 1) * W + 1, sW);

        // Extrapolate rows
        for (int c = 1; c <= sW; c++) {
            int last = (sH - 1) * sW + c - 1;
            padded[c] = (sH > 1) ? 2 * src[c - 1] - src[sW + c - 1] : src[c - 1];
            padded[(sH + 1) * W + c] = (sH > 1) ? 2 * src[last] - src[last - sW] : src[last];
        }
        // Extrapolate cols (on already-padded rows)
        for (int r = 0; r < sH + 2; r++) {
            int o = r * W;
            padded[o] = (sW > 1) ? 2 * padded[o + 1] - padded[o + 2] : padded[o + 1];
            padded[o + sW + 1] = (sW > 1) ? 2 * padded[o + sW] - padded[o + sW - 1] : padded[o + sW];
        }
        return padded;
    }

    /** Build 1D Gaussian kernel for separable blur. */
    public static float[][] gaussianKernel1D(float sigma) {
        int ks = ((int) (sigma * 2) / 2) * 2 + 1;  // matches PyTorch gaussian_blur
        float[] k = new float[ks];
        float sum = 0;
        int half = ks / 2;
        for (int i = 0; i < ks; i++) {
            float x = i - half;
            k[i] = (float) Math.exp(-0.5 * x * x / (sigma * sigma));
            sum += k[i];
        }
        for (int i = 0; i < ks; i++) k[i] /= sum;
        return new float[][]{k};
    }

    /**
     * Windowed weighted linear regression of T on elevation e to estimate lapse rate.
     * Port of postprocessing.local_baseline_temperature_torch.
     *
     * @param T   2D temperature map (H, W)
     * @param e   2D elevation map (H, W)
     * @param win window size (odd)
     * @param fallbackThreshold minimum land fraction to use regression (else fallback)
     * @return float[2][H - win + 1][W - win + 1]: [0] = T_sea, [1] = beta
     */
    public static float[][][] localBaselineTemperature(float[][] T, float[][] e, int win, float fallbackThreshold) {
        int H = T.length, W = T[0].length;
        int outH = H - win + 1, outW = W - win + 1;
        float[][][] result = new float[2][outH][outW];

        float fallbackBeta = -0.0065f;
        float betaMin = -0.012f, betaMax = 0.0f;
        float eps = 1e-6f;

        for (int r = 0; r < outH; r++) {
            for (int c = 0; c < outW; c++) {
                // Compute windowed weighted averages (weight = land mask = e > 0)
                double muT = 0, muE = 0, muE2 = 0, muET = 0, sumW = 0;
                int n = win * win;
                for (int dr = 0; dr < win; dr++) {
                    for (int dc = 0; dc < win; dc++) {
                        float land = (e[r + dr][c + dc] > 0) ? 1.0f : 0.0f;
                        muT += T[r + dr][c + dc] * land;
                        muE += e[r + dr][c + dc] * land;
                        muE2 += e[r + dr][c + dc] * e[r + dr][c + dc] * land;
                        muET += e[r + dr][c + dc] * T[r + dr][c + dc] * land;
                        sumW += land;
                    }
                }
                double den = sumW + eps;
                muT /= den; muE /= den; muE2 /= den; muET /= den;
                double varE = muE2 - muE * muE;
                double covET = muET - muE * muT;
                double beta = (varE < 1.0 || sumW < fallbackThreshold * n) ? fallbackBeta : (covET / (varE + eps));
                beta = Math.max(betaMin, Math.min(betaMax, beta));

                int pad = (win - 1) / 2;
                float Tc = T[r + pad][c + pad];
                float ec = e[r + pad][c + pad];
                result[0][r][c] = (float) (Tc - beta * ec);
                result[1][r][c] = (float) beta;
            }
        }
        return result;
    }
}
