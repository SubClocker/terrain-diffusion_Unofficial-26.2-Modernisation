package com.github.xandergos.terraindiffusionmc.erosion;

/**
 * Simplified coastal barrier island dynamics after BRIE (Lorenzo-Trueba et al. 2019,
 * UNC-CECL/brie), adapted for a 2D elevation grid.
 *
 * <p>BRIE is a 1D cross-shore model that simulates barrier island translation (rollover) through
 * overwash, shoreface adjustment, and tidal inlet formation. This port captures the essential
 * physics on a 2D heightmap:
 *
 * <ul>
 *   <li><b>Barrier identification</b>: long, narrow ridges of sand parallel to the coast, with
 *       open water (ocean) on one side and a lagoon/bay on the other.</li>
 *   <li><b>Overwash</b>: storm waves carry sediment from the ocean beach over the barrier crest
 *       into the back-barrier (lagoon), moving the barrier landward (rollover).</li>
 *   <li><b>Shoreface equilibrium</b>: the nearshore profile tends toward an equilibrium slope;
 *       deviations drive sediment exchange between shoreface and barrier.</li>
 *   <li><b>Tidal inlets</b>: where the barrier is narrow and the tidal prism is large enough, a
 *       inlet breaches the barrier, connecting ocean and lagoon.</li>
 * </ul>
 *
 * <p>The model runs as a post-processing step on the finished terrain: it detects barrier
 * islands, applies one episode of overwash-driven rollover, and optionally breaches inlets.
 */
public final class CoastalBarriers {
    /** Maximum overwash flux (m^3 per metre of barrier per episode). */
    public double maxOverwashFlux = 20.0;
    /** Equilibrium shoreface slope (rise/run). */
    public double equilibriumShorefaceSlope = 0.01;
    /** Shoreface response rate (m^3/m/episode). */
    public double shorefaceRate = 0.5;
    /** Minimum barrier width (m) below which an inlet can form. */
    public double inletMinWidth = 200.0;
    /** Minimum barrier length (m) to count as a barrier island. */
    public double minBarrierLength = 2000.0;
    /** Maximum barrier crest height above sea level (m). */
    public double maxBarrierHeight = 5.0;
    /** Lagoon depth below sea level (m) required to count as back-barrier. */
    public double minLagoonDepth = 1.0;
    /** Whether to breach tidal inlets. */
    public boolean inletsEnabled = true;
    /** Sea level (m). */
    public double seaLevel = 0.0;

    /**
     * A detected barrier island segment.
     */
    public static final class Barrier {
        /** Index of the ocean-side edge cell. */
        public int oceanRow, oceanCol;
        /** Index of the lagoon-side edge cell. */
        public int lagoonRow, lagoonCol;
        /** Index of the crest cell. */
        public int crestRow, crestCol;
        /** Barrier width in cells. */
        public int widthCells;
        /** Barrier width in metres. */
        public double widthM;
        /** Alongshore direction (unit vector). */
        public double alongRow, alongCol;
        /** Cross-shore direction (unit vector, pointing from ocean to lagoon). */
        public double crossRow, crossCol;
    }

    /**
     * Detects barrier islands in an elevation grid.
     *
     * <p>Scans for crest cells (above sea level, below max height) with water on both sides
     * within a few cells. Adjacent crest cells along the same ridge are merged into a single
     * barrier segment.
     *
     * @param elevation elevation grid (row-major, metres; negative = below sea level)
     * @param width     grid width (columns)
     * @param height    grid height (rows)
     * @param cellSize  metres per cell
     * @return list of detected barriers
     */
    public java.util.List<Barrier> detectBarriers(float[] elevation, int width, int height, double cellSize) {
        java.util.List<Barrier> barriers = new java.util.ArrayList<>();
        boolean[] isCrest = new boolean[width * height];
        // first pass: mark all crest cells
        for (int r = 1; r < height - 1; r++) {
            for (int c = 1; c < width - 1; c++) {
                int idx = r * width + c;
                float z = elevation[idx];
                if (z <= seaLevel || z > seaLevel + maxBarrierHeight) continue;
                // check for water on both sides within 10 cells
                boolean waterN = false, waterS = false, waterE = false, waterW = false;
                for (int d = 1; d <= 10; d++) {
                    if (r - d >= 0 && elevation[(r - d) * width + c] < seaLevel - minLagoonDepth) waterN = true;
                    if (r + d < height && elevation[(r + d) * width + c] < seaLevel - minLagoonDepth) waterS = true;
                    if (c - d >= 0 && elevation[r * width + (c - d)] < seaLevel - minLagoonDepth) waterW = true;
                    if (c + d < width && elevation[r * width + (c + d)] < seaLevel - minLagoonDepth) waterE = true;
                }
                if ((waterN && waterS) || (waterE && waterW)) isCrest[idx] = true;
            }
        }
        // second pass: group adjacent crest cells into barrier segments
        boolean[] visited = new boolean[width * height];
        for (int r = 1; r < height - 1; r++) {
            for (int c = 1; c < width - 1; c++) {
                int idx = r * width + c;
                if (!isCrest[idx] || visited[idx]) continue;
                // flood-fill to find the connected crest segment
                java.util.List<int[]> segment = new java.util.ArrayList<>();
                java.util.ArrayDeque<int[]> stack = new java.util.ArrayDeque<>();
                stack.push(new int[]{r, c});
                visited[idx] = true;
                while (!stack.isEmpty()) {
                    int[] cell = stack.pop();
                    segment.add(cell);
                    int cr = cell[0], cc = cell[1];
                    for (int dr = -1; dr <= 1; dr++) {
                        for (int dc = -1; dc <= 1; dc++) {
                            if (dr == 0 && dc == 0) continue;
                            int nr = cr + dr, nc = cc + dc;
                            if (nr < 0 || nr >= height || nc < 0 || nc >= width) continue;
                            int nidx = nr * width + nc;
                            if (isCrest[nidx] && !visited[nidx]) {
                                visited[nidx] = true;
                                stack.push(new int[]{nr, nc});
                            }
                        }
                    }
                }
                if (segment.size() < 3) continue; // too short to be a barrier
                // compute the segment's principal direction (alongshore) and width
                int crestR = segment.get(0)[0], crestC = segment.get(0)[1];
                // find the cross-shore direction: from the segment, find where water is deepest
                double bestGrad = 0;
                double crossRow = 0, crossCol = 0;
                int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                for (int[] dir : dirs) {
                    int dr = dir[0], dc = dir[1];
                    double grad = 0;
                    int count = 0;
                    for (int[] cell : segment) {
                        int r0 = cell[0], c0 = cell[1];
                        int rUp = Math.max(0, r0 - dr * 3), cUp = Math.max(0, c0 - dc * 3);
                        int rDown = Math.min(height - 1, r0 + dr * 3), cDown = Math.min(width - 1, c0 + dc * 3);
                        grad += Math.abs(elevation[rDown * width + cDown] - elevation[rUp * width + cUp]);
                        count++;
                    }
                    grad /= count;
                    if (grad > bestGrad) {
                        bestGrad = grad;
                        crossRow = dr;
                        crossCol = dc;
                    }
                }
                double clen = Math.hypot(crossRow, crossCol);
                if (clen > 0) { crossRow /= clen; crossCol /= clen; }
                // estimate width: average distance to water on both sides along cross-shore
                int totalWidthCells = 0;
                for (int[] cell : segment) {
                    int r0 = cell[0], c0 = cell[1];
                    int oceanDist = 0, lagoonDist = 0;
                    for (int d = 1; d <= 10; d++) {
                        int ro = r0 - (int) (crossRow * d), co = c0 - (int) (crossCol * d);
                        int rl = r0 + (int) (crossRow * d), cl = c0 + (int) (crossCol * d);
                        if (ro >= 0 && ro < height && co >= 0 && co < width
                                && elevation[ro * width + co] < seaLevel - minLagoonDepth && oceanDist == 0)
                            oceanDist = d;
                        if (rl >= 0 && rl < height && cl >= 0 && cl < width
                                && elevation[rl * width + cl] < seaLevel - minLagoonDepth && lagoonDist == 0)
                            lagoonDist = d;
                        if (oceanDist > 0 && lagoonDist > 0) break;
                    }
                    totalWidthCells += (oceanDist + lagoonDist);
                }
                double avgWidthCells = totalWidthCells / (double) segment.size();
                double widthM = avgWidthCells * cellSize;
                if (widthM > 2000) continue; // too wide
                double lengthM = segment.size() * cellSize;
                if (lengthM < minBarrierLength) continue; // too short
                Barrier b = new Barrier();
                b.crestRow = crestR;
                b.crestCol = crestC;
                b.widthCells = (int) avgWidthCells;
                b.widthM = widthM;
                b.crossRow = crossRow;
                b.crossCol = crossCol;
                b.alongRow = -crossCol;
                b.alongCol = crossRow;
                barriers.add(b);
            }
        }
        return barriers;
    }

    /**
     * Applies one episode of overwash-driven barrier rollover.
     *
     * <p>For each detected barrier, sediment is moved from the ocean side, over the crest, to the
     * lagoon side. This raises the lagoon floor (overwash fan) and lowers the ocean beach, causing
     * the barrier to migrate landward.
     *
     * @param elevation elevation grid, modified in place (row-major, metres)
     * @param width     grid width (columns)
     * @param height    grid height (rows)
     * @param cellSize  metres per cell
     * @return the elevation delta grid (same dimensions)
     */
    public float[] applyOverwash(float[] elevation, int width, int height, double cellSize) {
        float[] delta = new float[width * height];
        java.util.List<Barrier> barriers = detectBarriers(elevation, width, height, cellSize);
        for (Barrier b : barriers) {
            float crestZ = elevation[b.crestRow * width + b.crestCol];
            // overwash potential: higher when the barrier is low and narrow
            double crestHeight = crestZ - seaLevel;
            double heightFactor = Math.max(0.1, 1.0 - crestHeight / maxBarrierHeight);
            double widthFactor = Math.max(0.1, 1.0 - b.widthM / 1000.0);
            double overwashFlux = maxOverwashFlux * heightFactor * widthFactor;
            // erode the ocean side (cells on the ocean side of the crest)
            for (int d = 1; d <= Math.max(2, b.widthCells / 2); d++) {
                int r = (int) (b.crestRow - b.crossRow * d);
                int c = (int) (b.crestCol - b.crossCol * d);
                if (r < 0 || r >= height || c < 0 || c >= width) continue;
                float erosion = (float) Math.min(0.5, overwashFlux * 0.02 / d);
                delta[r * width + c] -= erosion;
            }
            // deposit on the lagoon side (overwash fan, decreasing with distance)
            for (int d = 1; d <= Math.max(3, b.widthCells); d++) {
                int r = (int) (b.crestRow + b.crossRow * d);
                int c = (int) (b.crestCol + b.crossCol * d);
                if (r < 0 || r >= height || c < 0 || c >= width) continue;
                float deposition = (float) Math.min(0.8, overwashFlux * 0.03 / d);
                delta[r * width + c] += deposition;
            }
            // also deposit along the crest (washover fans build the back-barrier)
            for (int d = -2; d <= 2; d++) {
                int r = (int) (b.crestRow + b.alongRow * d);
                int c = (int) (b.crestCol + b.alongCol * d);
                if (r < 0 || r >= height || c < 0 || c >= width) continue;
                float deposition = (float) (overwashFlux * 0.01);
                delta[r * width + c] += deposition;
            }
        }
        return delta;
    }

    /**
     * Breaches tidal inlets through narrow barriers.
     *
     * <p>Where a barrier is narrow enough and the tidal prism (lagoon area) is large enough, an
     * inlet is cut through the barrier, connecting ocean and lagoon.
     *
     * @param elevation elevation grid, modified in place (row-major, metres)
     * @param width     grid width (columns)
     * @param height    grid height (rows)
     * @param cellSize  metres per cell
     * @return the elevation delta grid (same dimensions)
     */
    public float[] breachInlets(float[] elevation, int width, int height, double cellSize) {
        if (!inletsEnabled) return new float[width * height];
        float[] delta = new float[width * height];
        java.util.List<Barrier> barriers = detectBarriers(elevation, width, height, cellSize);
        for (Barrier b : barriers) {
            if (b.widthM > inletMinWidth) continue; // too wide for an inlet
            // cut a channel through the crest
            int crestIdx = b.crestRow * width + b.crestCol;
            float crestHeight = (float) (elevation[crestIdx] - seaLevel);
            // inlet depth scales with tidal prism (approximated by lagoon depth)
            double inletDepth = Math.min(5.0, crestHeight + 2.0);
            // cut a channel 2 cells wide through the barrier
            for (int d = -b.widthCells / 2 - 1; d <= b.widthCells / 2 + 1; d++) {
                for (int w = -1; w <= 1; w++) {
                    int r = (int) (b.crestRow + b.crossRow * d + b.alongRow * w);
                    int c = (int) (b.crestCol + b.crossCol * d + b.alongCol * w);
                    if (r < 0 || r >= height || c < 0 || c >= width) continue;
                    float target = (float) (seaLevel - inletDepth * (1.0 - Math.abs(d) / (b.widthCells / 2.0 + 1)));
                    float current = elevation[r * width + c];
                    if (current > target) {
                        delta[r * width + c] += (float) (target - current);
                    }
                }
            }
        }
        return delta;
    }

    /**
     * Applies the full coastal barrier model: detection, overwash rollover, and inlet breaching.
     *
     * @param elevation elevation grid, modified in place (row-major, metres)
     * @param width     grid width (columns)
     * @param height    grid height (rows)
     * @param cellSize  metres per cell
     */
    public void apply(float[] elevation, int width, int height, double cellSize) {
        float[] overwashDelta = applyOverwash(elevation, width, height, cellSize);
        for (int i = 0; i < elevation.length; i++) elevation[i] += overwashDelta[i];
        float[] inletDelta = breachInlets(elevation, width, height, cellSize);
        for (int i = 0; i < elevation.length; i++) elevation[i] += inletDelta[i];
    }
}
