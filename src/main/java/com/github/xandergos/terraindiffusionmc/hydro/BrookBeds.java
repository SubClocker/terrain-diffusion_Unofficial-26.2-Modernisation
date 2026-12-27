package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.Arrays;

/**
 * Metre worlds: bed, banks and water of small streams, column by column, from their courses.
 *
 * <p>A brook one to three metres wide with bends of eighteen metres is lost on the three-metre ground the carver works on
 * there. So the carver shapes only the valley of channels up to {@link #BROOK_M} wide, and the last pass, a metre to the
 * column, draws the channel itself with this. Between {@link #BROOK_M} and {@link #RIVER_M} both draw, the one fading out
 * as the other comes in ({@code share}), so a stream that grows into a river does not change its look at one point.
 *
 * <p>Every column is worked out from the courses alone, in doubles from the corner of the courses' own square, so all tiles
 * that ask for a column get the same answer.
 */
public final class BrookBeds {
    /** Channel width (m) up to which a stream is drawn here alone, and from which it is left to the carver. */
    public static final float BROOK_M = 9f, RIVER_M = 12f;
    /**
     * Least half width (m) of the water: every column whose middle lies this near to the course is wet, which joins them
     * side to side, not only at corners, whichever way the course runs.
     */
    public static final float LEAST_HALF_M = 0.7072f;
    /** What {@code beyond} holds where no small stream is near. */
    public static final float NONE = Float.MAX_VALUE;

    private static final double METRES = RiverRouter.RES;

    private BrookBeds() {
    }

    /** How far a channel of this width (m) is drawn here and not by the carver: 1 for a brook, falling to 0 for a river. */
    public static float share(float width) {
        return 1f - RiverRouter.smoothstepPublic(Math.max(0f, Math.min(1f, (width - BROOK_M) / (RIVER_M - BROOK_M))));
    }

    /**
     * Draws the small streams of a tile.
     *
     * @param cells  the rivers of the coarse cells ci0..ci1, cj0..cj1 ({@code LocalTerrainProvider.getRiverCells}): those
     *               the tile lies in and those within {@code rim} of it
     * @param z0     the tile's first row and column (blocks, a metre each)
     * @param rows   its size
     * @param rim    how far (m) beyond a bank a column is still told about it
     * @param beyond out: distance beyond the nearest bank (m), negative in the channel; {@link #NONE} farther than the rim
     * @param level  out: the water's level there (m)
     * @param depth  out: how deep the bed lies under it (m): 0 at the bank and beyond
     * @param share  out, or null: how far the stream is drawn here, 1 for a brook, falling to 0 for a river
     * @param bend   out, or null: which side of a bend this is, -1 inside to 1 outside, by how sharp it is; 0 on the middle
     *               line and where the stream runs straight. Beyond the banks too, up to the rim
     * @return false where no small stream is near: then nothing was written
     */
    public static boolean draw(RiverRouter.CellRivers[] cells, int ci0, int cj0, int ci1, int cj1, int z0, int x0, int rows, int cols,
                               float rim, float[] beyond, float[] level, float[] depth, float[] share, float[] bend) {
        boolean any = false;
        for (int c = 0; c < cells.length; c++) {
            RiverRouter.CellRivers cr = cells[c];
            if (cr == null) continue;
            // the tile's corner, counted from where this cell's places are (round the planet the cell asked for may lie
            // whole turns from the one that came)
            int row = ci0 + c / (cj1 - cj0), col = cj0 + c % (cj1 - cj0);
            double cz = z0 - (cr.oi + (row - cr.ci) * (double) HydroNetwork.CELL) * METRES;
            double cx = x0 - (cr.oj + (col - cr.cj) * (double) HydroNetwork.CELL) * METRES;
            // (native pixels in which a course must lie to matter, two pixels to spare: a quick look before the exact one)
            float more = (rim + 0.5f * RIVER_M) / RiverRouter.RES + 2f;
            float i0 = (float) (cz / METRES) - more, i1 = (float) ((cz + rows) / METRES) + more;
            float j0 = (float) (cx / METRES) - more, j1 = (float) ((cx + cols) / METRES) + more;
            for (RiverRouter.Reach r : cr.reaches) {
                if (r.kind == RiverRouter.OXBOW || r.n < 2 || r.maxI < i0 || r.minI > i1 || r.maxJ < j0 || r.minJ > j1) continue;
                for (int k = 0; k + 1 < r.n; k++) {
                    float ia = r.i[k], ib = r.i[k + 1], ja = r.j[k], jb = r.j[k + 1];
                    if (ia < i0 && ib < i0 || ia > i1 && ib > i1 || ja < j0 && jb < j0 || ja > j1 && jb > j1) continue;
                    float most = Math.max(r.halfWidth[k], r.halfWidth[k + 1]);
                    if (2f * Math.min(r.halfWidth[k], r.halfWidth[k + 1]) >= RIVER_M) continue;
                    double ay = r.i[k] * METRES - cz, ax = r.j[k] * METRES - cx, by = r.i[k + 1] * METRES - cz, bx = r.j[k + 1] * METRES - cx;
                    double lim = Math.max(LEAST_HALF_M, most) + rim;
                    int y0 = Math.max(0, (int) Math.ceil(Math.min(ay, by) - lim - 0.5)), y1 = Math.min(rows - 1, (int) Math.floor(Math.max(ay, by) + lim - 0.5));
                    if (y0 > y1) continue;
                    int xa = Math.max(0, (int) Math.ceil(Math.min(ax, bx) - lim - 0.5)), xb = Math.min(cols - 1, (int) Math.floor(Math.max(ax, bx) + lim - 0.5));
                    if (xa > xb) continue;
                    if (!any) {
                        Arrays.fill(beyond, 0, rows * cols, NONE);
                        Arrays.fill(level, 0, rows * cols, 0f);
                        Arrays.fill(depth, 0, rows * cols, 0f);
                        if (share != null) Arrays.fill(share, 0, rows * cols, 0f);
                        if (bend != null) Arrays.fill(bend, 0, rows * cols, 0f);
                        any = true;
                    }
                    double dy = by - ay, dx = bx - ax, l2 = dy * dy + dx * dx, l = Math.sqrt(l2);
                    for (int y = y0; y <= y1; y++) {
                        for (int x = xa; x <= xb; x++) {
                            double py = y + 0.5 - ay, px = x + 0.5 - ax;
                            double t = l2 > 0 ? Math.max(0, Math.min(1, (py * dy + px * dx) / l2)) : 0;
                            double d = Math.hypot(py - t * dy, px - t * dx);
                            float hw = (float) (r.halfWidth[k] + t * (r.halfWidth[k + 1] - r.halfWidth[k]));
                            if (2f * hw >= RIVER_M) continue;
                            float half = Math.max(LEAST_HALF_M, hw), out = (float) (d - half);
                            int p = y * cols + x;
                            if (out > rim || out >= beyond[p]) continue;
                            beyond[p] = out;
                            level[p] = (float) (r.level[k] + t * (r.level[k + 1] - r.level[k]));
                            if (share != null) share[p] = share(2f * hw);
                            double u = d / half, side = l > 0 ? Math.signum(py * dx - px * dy) * Math.min(1, u) : 0;
                            double turn = Math.max(-1, Math.min(1, (r.curvature[k] + t * (r.curvature[k + 1] - r.curvature[k])) * 4 * half));
                            if (bend != null) bend[p] = (float) (turn * side);
                            if (out >= 0f) {
                                depth[p] = 0f;
                                continue;
                            }
                            // a hollow across, deeper towards the outer bank of a bend
                            double deep = r.depth[k] + t * (r.depth[k + 1] - r.depth[k]);
                            depth[p] = (float) (deep * (1 - u * u) * (1 + 0.5 * turn * side));
                        }
                    }
                }
            }
        }
        return any;
    }
}
