package com.github.xandergos.terraindiffusionmc.infinitetensor;

import java.util.Arrays;

/**
 * An N-dimensional float array with row-major (C-order) layout.
 * Used as the data container for InfiniteTensor computations.
 */
public class FloatTensor {
    public final int[] shape;
    public final float[] data;
    final int[] strides;

    public FloatTensor(int[] shape) {
        this.shape = shape.clone();
        int total = 1;
        for (int d : shape) total *= d;
        this.data = new float[total];
        this.strides = computeStrides(shape);
    }

    public FloatTensor(int[] shape, float[] data) {
        this.shape = shape.clone();
        this.data = data;
        this.strides = computeStrides(shape);
    }

    static int[] computeStrides(int[] shape) {
        int n = shape.length;
        int[] s = new int[n];
        int stride = 1;
        for (int i = n - 1; i >= 0; i--) {
            s[i] = stride;
            stride *= shape[i];
        }
        return s;
    }

    public int ndim() {
        return shape.length;
    }

    public long byteSize() {
        return (long) data.length * Float.BYTES;
    }

    /**
     * Add values from src into this tensor at a sub-region.
     * dstRegion[d] = {start, stop}, srcRegion[d] = {start, stop}.
     * The region sizes must match in every dimension.
     */
    public void addFrom(FloatTensor src, int[][] dstRegion, int[][] srcRegion) {
        for (int d = 0; d < shape.length; d++) if (dstRegion[d][1] <= dstRegion[d][0]) return;
        addRows(src, dstRegion, srcRegion, 0, 0, 0);
    }

    /** Walks the dimensions down to the last, whose rows lie contiguous in both tensors and are added in one loop. */
    private void addRows(FloatTensor src, int[][] dstRegion, int[][] srcRegion, int d, int dstAt, int srcAt) {
        int n = dstRegion[d][1] - dstRegion[d][0];
        dstAt += dstRegion[d][0] * strides[d];
        srcAt += srcRegion[d][0] * src.strides[d];
        if (d == shape.length - 1) {
            float[] to = data, from = src.data;
            for (int i = 0; i < n; i++) to[dstAt + i] += from[srcAt + i];
        } else {
            for (int i = 0; i < n; i++)
                addRows(src, dstRegion, srcRegion, d + 1, dstAt + i * strides[d], srcAt + i * src.strides[d]);
        }
    }

    /**
     * Extract a contiguous sub-region as a new zero-based tensor.
     * region[d] = {start, stop}.
     */
    public FloatTensor slice(int[][] region) {
        int n = shape.length;
        int[] newShape = new int[n];
        for (int d = 0; d < n; d++) {
            newShape[d] = region[d][1] - region[d][0];
        }
        FloatTensor result = new FloatTensor(newShape);
        int[][] dstRegion = new int[n][2];
        for (int d = 0; d < n; d++) {
            dstRegion[d][0] = 0;
            dstRegion[d][1] = newShape[d];
        }
        result.addFrom(this, dstRegion, region);
        return result;
    }

    @Override
    public String toString() {
        return "FloatTensor(shape=" + Arrays.toString(shape) + ")";
    }
}
