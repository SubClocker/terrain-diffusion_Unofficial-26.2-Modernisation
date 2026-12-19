package com.github.xandergos.terraindiffusionmc.erosion;

import java.util.PriorityQueue;

/**
 * Flow routing after Landlab's {@code FlowRouter} with {@code DepressionFinderAndRouter}:
 * a priority flood (Barnes et al. 2014) from the sea and the window edge fills every closed
 * depression to its spill level, an epsilon gradient lets water cross the filled flat of a lake
 * toward its outlet, and D8 gives every cell one receiver, the steepest way down the filled
 * surface. Drainage area accumulates from local runoff.
 *
 * <p>The window edge and the sea are outlets: water leaving the window is exported, as in
 * {@code HydroNetwork}. The pop order of the flood is downstream-first (a receiver always has a
 * lower filled elevation than its cell); the reverse order is upstream-first. Both are kept.
 */
public final class FlowRouter {
    /** Filled elevations, row-major. */
    public final float[] filled;
    /** Filled depth above the ground (m); positive in depressions and lakes. */
    public final float[] fillDepth;
    /** Receiver index, or -1 for an outlet (window edge or sea). */
    public final int[] receiver;
    /** Distance to the receiver in metres (cell size or its diagonal). */
    public final float[] receiverDist;
    /** Drainage area (m^2), including the cell's own runoff. */
    public final double[] area;
    /** Discharge (m^3/yr), runoff-weighted drainage area, or null when runoff was not given. */
    public final double[] discharge;
    /** Reference runoff (m/yr): the land mean, so uniform runoff reproduces uniform behaviour. */
    public final double runoffRef;
    /** Pop order of the flood: downstream-first. */
    public final int[] downstreamFirst;
    /** The same order reversed: upstream-first. */
    public final int[] upstreamFirst;
    /** True where the cell is standing water of a filled depression (a lake), not ground to incise. */
    public final boolean[] lake;
    /** True where the cell is a fixed base level: sea or window edge outlet. */
    public final boolean[] outlet;
    public final int height, width;

    private FlowRouter(float[] filled, float[] fillDepth, int[] receiver, float[] receiverDist,
                       double[] area, double[] discharge, double runoffRef, int[] downstreamFirst,
                       int[] upstreamFirst, boolean[] lake, boolean[] outlet, int height, int width) {
        this.filled = filled;
        this.fillDepth = fillDepth;
        this.receiver = receiver;
        this.receiverDist = receiverDist;
        this.area = area;
        this.discharge = discharge;
        this.runoffRef = runoffRef;
        this.downstreamFirst = downstreamFirst;
        this.upstreamFirst = upstreamFirst;
        this.lake = lake;
        this.outlet = outlet;
        this.height = height;
        this.width = width;
    }

    /** Runoff-weighted contributing area (m^2): discharge over the reference runoff, else plain area. */
    public double effectiveArea(int i) {
        return discharge != null ? discharge[i] / runoffRef : area[i];
    }

    /**
     * Routes flow on {@code h} (row-major H*W, metres).
     *
     * @param seaLevel cells at or below it are the sea: fixed outlets
     * @param cellSize metres per cell
     * @param lakeMinDepth filled depth (m) above which a depression counts as a lake
     */
    public static FlowRouter route(float[] h, int H, int W, double seaLevel, double cellSize, double lakeMinDepth) {
        return route(h, H, W, seaLevel, cellSize, lakeMinDepth, null);
    }

    /**
     * Routes flow on {@code h} (row-major H*W, metres), with optional per-cell effective runoff
     * (m/yr) that weights the discharge each cell contributes downstream.
     */
    public static FlowRouter route(float[] h, int H, int W, double seaLevel, double cellSize,
                                   double lakeMinDepth, double[] runoff) {
        final int n = H * W;
        final float eps = 1e-4f;   // gradient across filled flats; stays far below lakeMinDepth over a window
        float[] filled = new float[n];
        boolean[] closed = new boolean[n];
        int[] receiver = new int[n];
        java.util.Arrays.fill(receiver, -1);
        boolean[] outlet = new boolean[n];
        PriorityQueue<int[]> pq = new PriorityQueue<>((a, b) -> {
            int c = Float.compare(filled[a[0]], filled[b[0]]);
            return c != 0 ? c : Integer.compare(a[0], b[0]);
        });
        for (int i = 0; i < n; i++) filled[i] = h[i];
        // seed the flood: the window edge and the sea are outlets
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int p = r * W + c;
                boolean edge = r == 0 || c == 0 || r == H - 1 || c == W - 1;
                if (edge || h[p] <= seaLevel) {
                    closed[p] = true;
                    outlet[p] = true;
                    pq.add(new int[]{p});
                }
            }
        }
        int[] popOrder = new int[n];
        int popped = 0;
        while (!pq.isEmpty()) {
            int p = pq.poll()[0];
            popOrder[popped++] = p;
            int r = p / W, c = p % W;
            for (int dr = -1; dr <= 1; dr++) {
                for (int dc = -1; dc <= 1; dc++) {
                    if (dr == 0 && dc == 0) continue;
                    int rr = r + dr, cc = c + dc;
                    if (rr < 0 || cc < 0 || rr >= H || cc >= W) continue;
                    int q = rr * W + cc;
                    if (closed[q]) continue;
                    closed[q] = true;
                    filled[q] = Math.max(h[q], filled[p] + eps);
                    pq.add(new int[]{q});
                }
            }
        }
        // D8 receivers on the filled surface: the lowest neighbour, which the epsilon gradient
        // guarantees to exist for every non-outlet cell
        float[] receiverDist = new float[n];
        double diag = cellSize * Math.sqrt(2.0);
        for (int p = 0; p < n; p++) {
            if (outlet[p]) continue;
            int r = p / W, c = p % W;
            float best = filled[p];
            int rec = -1;
            float dist = (float) cellSize;
            for (int dr = -1; dr <= 1; dr++) {
                for (int dc = -1; dc <= 1; dc++) {
                    if (dr == 0 && dc == 0) continue;
                    int rr = r + dr, cc = c + dc;
                    if (rr < 0 || cc < 0 || rr >= H || cc >= W) continue;
                    int q = rr * W + cc;
                    if (filled[q] < best) {
                        best = filled[q];
                        rec = q;
                        dist = (dr != 0 && dc != 0) ? (float) diag : (float) cellSize;
                    }
                }
            }
            receiver[p] = rec;
            receiverDist[p] = dist;
        }
        // drainage area, upstream-first: a cell's contributors are all higher, so they come earlier
        double[] area = new double[n];
        double cellArea = cellSize * cellSize;
        java.util.Arrays.fill(area, cellArea);
        double[] discharge = null;
        double runoffRef = 1;
        if (runoff != null) {
            discharge = new double[n];
            double sum = 0;
            int land = 0;
            for (int i = 0; i < n; i++) {
                discharge[i] = runoff[i] * cellArea;
                if (h[i] > seaLevel) {   // the reference runoff is the land mean
                    sum += runoff[i];
                    land++;
                }
            }
            if (land > 0 && sum > 0) runoffRef = sum / land;
        }
        int[] upstreamFirst = new int[n];
        for (int k = 0; k < n; k++) upstreamFirst[k] = popOrder[n - 1 - k];
        for (int k = 0; k < n; k++) {
            int p = upstreamFirst[k];
            int rec = receiver[p];
            if (rec >= 0) {
                area[rec] += area[p];
                if (discharge != null) discharge[rec] += discharge[p];
            }
        }
        float[] fillDepth = new float[n];
        boolean[] lake = new boolean[n];
        for (int p = 0; p < n; p++) {
            fillDepth[p] = Math.max(0f, filled[p] - h[p]);
            lake[p] = !outlet[p] && fillDepth[p] > lakeMinDepth;
        }
        return new FlowRouter(filled, fillDepth, receiver, receiverDist, area, discharge, runoffRef,
                popOrder, upstreamFirst, lake, outlet, H, W);
    }
}
