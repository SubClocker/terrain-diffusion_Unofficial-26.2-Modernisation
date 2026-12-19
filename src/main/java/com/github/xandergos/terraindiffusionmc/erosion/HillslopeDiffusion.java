package com.github.xandergos.terraindiffusionmc.erosion;

/**
 * Linear hillslope diffusion after Landlab's {@code LinearDiffuser}: d h/d t = D laplacian(h).
 * Soil creep and rain splash move material from convex to concave ground, which smooths
 * hillslopes and, together with alluviation, keeps valley floors flat.
 *
 * <p>The explicit 5-point stencil is stable for D dt / dx^2 <= 1/4, so the step is substepped
 * automatically. The window edge is zero-flux (no material leaves sideways) and the sea is
 * fixed base level: its cells do not move.
 */
public final class HillslopeDiffusion {
    private HillslopeDiffusion() {
    }

    /** One diffusion step on {@code h} (in place); sea cells (at or below sea level) stay fixed. */
    public static void step(float[] h, int H, int W, double cellSize, ErosionParams p) {
        final int n = h.length;
        final double dx2 = cellSize * cellSize;
        int substeps = Math.max(1, (int) Math.ceil(p.diffusivity * p.dt / (0.2 * dx2)));
        double r = p.diffusivity * p.dt / (substeps * dx2);
        float[] a = h;
        float[] b = new float[n];
        for (int s = 0; s < substeps; s++) {
            for (int row = 0; row < H; row++) {
                for (int col = 0; col < W; col++) {
                    int i = row * W + col;
                    if (a[i] <= p.seaLevel) { b[i] = a[i]; continue; }
                    float c = a[i];
                    float sum = 0f;
                    sum += row > 0 ? a[i - W] : c;
                    sum += row < H - 1 ? a[i + W] : c;
                    sum += col > 0 ? a[i - 1] : c;
                    sum += col < W - 1 ? a[i + 1] : c;
                    b[i] = (float) (c + r * (sum - 4.0 * c));
                }
            }
            float[] t = a;
            a = b;
            b = t;
        }
        if (a != h) System.arraycopy(a, 0, h, 0, n);
    }
}
