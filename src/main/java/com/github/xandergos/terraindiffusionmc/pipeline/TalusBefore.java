package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.Arrays;

/**
 * The scree of worlds made up to preview 38 ({@link com.github.xandergos.terraindiffusionmc.world.WorldShapes#BEFORE}): {@link Talus} as it was then,
 * kept as it was, so that what such a world generates later meets what it has. Nothing may change here; TalusBeforeCheck
 * compares its results with those of preview 38.
 *
 * <p>Rockfall talus: where the debris of cliffs lands, how it is sorted, and how thick it lies.
 *
 * <p><b>Sources.</b> Cells of steep bare rock: the smooth ground (the model's 30 m elevation, upsampled
 * bicubically to cells of about 7.5 m) at least {@link #SRC_SLOPE} steep (45 degrees), above the sea. This is the
 * slope-angle criterion for rockfall source areas of Loye et al. (2009, NHESS 9: 1643-1653), who find
 * rockfall cliffs as the steepest population of a DEM's slope angles (past about 45-55 degrees in the Alps).
 *
 * <p><b>Runout.</b> The energy-line (Fahrboeschung) method on the fall lines. A block leaves a cliff cell and falls
 * along the steepest descent; at every step to a lower neighbour within {@link #LATERAL} of the steepest drop (the
 * fan of a talus cone) its energy line falls by {@code mu * distance}. It still moves where the line is above the
 * ground. Two lines bound the reach:
 * <ul>
 *   <li>the <b>cone</b> of CONEFALL (Jaboyedoff and Labiouse 2011, NHESS 11: 819-828): from every source cell an
 *   energy line at {@link #CONE_DEG} degrees, the low end of the Fahrboeschung and shadow angles measured for the
 *   furthest blocks (Evans and Hungr 1993, Can. Geotech. J. 30: 620-636: shadow angles of 27.5 degrees and more
 *   from the talus apex; Fahrboeschung 32 degrees and more from the source);</li>
 *   <li>the <b>fall sorting</b> of Kirkby and Statham (1975, J. Geol. 83: 349-362) and Statham (1976, Earth Surf.
 *   Processes 1): a stone falling a height {@code h} onto the scree keeps a fraction {@code k} of its fall
 *   energy at the first impact and then slides and rolls against a friction {@code mu} that falls with its size
 *   relative to the scree (big blocks roll over the small stones, small ones drop into the gaps). Its travel
 *   distance on a slope {@code beta} is {@code s = k h / (mu cos beta - sin beta)}, proportional to the fall height
 *   and longer for bigger stones. As an energy line this is a line that starts {@code k h} above the impact and
 *   falls at {@code mu}; there is one for each of four size classes ({@link #K}, {@link #MU}).</li>
 * </ul>
 * On a cliff face itself the falling block keeps its height (free fall); a block reaching a lower cliff from a
 * ledge falls again. A column's sorting class is the finest class still moving there: fine scree near the apex,
 * then cobble scree, then coarse blocks at the foot, then single boulders out on the ground beyond, the sequence
 * of a real talus slope. The velocity of a rolling block is capped ({@link #HEAD_MAX}, about 30 m/s), the speeds
 * measured for rockfall.
 *
 * <p><b>Thickness.</b> A talus wedge at the angle of repose ({@link #REPOSE_DEG}, 34 degrees) leans against the foot
 * of the cliff: its surface starts a part {@link #APEX_RISE} of the cliff's height above the foot, scaled by how much
 * the cliff supplies ({@code 1 - exp(-h / FILL_H)}), and falls at the angle of repose (thinning by {@link #THIN} per
 * metre at least on steeper ground); the ground under it is raised to it by at most {@link #T_CAP_M} metres, and never
 * above the foot of the cliff. The raise is run on a cell into the cliff and smoothed ({@link #settle}), so the wedge
 * leans against the face and does not stand in front of it as a ridge.
 *
 * <p>Everything is computed on a window reaching {@link #MARGIN_M} metres past the tile, from the smooth ground
 * (a pure function of position), so neighbouring tiles agree. Results per column are packed in a short, see
 * {@link #zone}, {@link #looseBlocks} and {@link #sourceRise}.
 */
final class TalusBefore {
    private TalusBefore() {
    }

    /** Sorting zones. */
    public static final int NONE = 0, FINE = 1, MEDIUM = 2, COARSE = 3, BOULDER = 4, CLIFF = 5;

    /** Sorting zone of a packed column value. */
    public static int zone(short v) {
        return v & 7;
    }

    /** Loose debris under the surface block (blocks, 0..15). */
    public static int looseBlocks(short v) {
        return (v >>> 3) & 15;
    }

    /** Height (m) of the middle of the cliff the debris fell from, above this column's ground. */
    public static int sourceRise(short v) {
        return ((v & 0xFFFF) >>> 7) * 4;
    }

    static short pack(int zone, int loose, float riseM) {
        int r = Math.max(0, Math.min(511, Math.round(riseM / 4f)));
        return (short) (zone | Math.max(0, Math.min(15, loose)) << 3 | r << 7);
    }

    /** How far past the tile sources are looked for, metres. */
    static final float MARGIN_M = 900f;
    /** Steepest slope (rise over run) of the ground that is not a rockfall source (45 degrees). */
    static final float SRC_SLOPE = 1.0f;
    /** The CONEFALL cone angle (degrees): the reach of the furthest blocks from their source. */
    static final float CONE_DEG = 32f;
    static final float TAN_CONE = (float) Math.tan(Math.toRadians(CONE_DEG));
    /** Energy-line head (m) of a block in motion at most: v = sqrt(2 g h), about 30 m/s. */
    static final float HEAD_MAX = 45f;
    /**
     * The four size classes (fine scree, cobble scree, blocks, boulders): fraction of the fall height kept at the
     * first impact and rolling/sliding friction (tan of 43.5, 40.4, 37.6 and 31.8 degrees).
     */
    static final float[] K = {0.08f, 0.12f, 0.22f, 0.45f};
    static final float[] MU = {0.95f, 0.85f, 0.77f, 0.62f};
    /** A fall line spreads to lower neighbours whose drop rate is at least this share of the steepest one. */
    static final float LATERAL = 0.65f;
    /** Angle of repose of the talus (degrees). */
    static final float REPOSE_DEG = 34f;
    static final float TAN_REPOSE = (float) Math.tan(Math.toRadians(REPOSE_DEG));
    /** The talus surface starts this part of the cliff's height above its foot (when well supplied). */
    static final float APEX_RISE = 0.3f;
    /** Fall height (m) over which the supply of a cliff saturates. */
    static final float FILL_H = 60f;
    /** On ground steeper than the angle of repose the wedge thins by at least this much per metre. */
    static final float THIN = 0.2f;
    /** Most the ground is raised (m). */
    static final float T_CAP_M = 8f;
    /** Loose debris on a talus without any raise (m). */
    static final float BASE_M = 1.5f;
    /** Margin value for "not reached", metres. */
    private static final float OFF = -8f;

    /** One tile's result. */
    public static final class Tile {
        /** Packed column values, H x W row-major. */
        public final short[] cls;
        /** Raise of the ground (m), (H + 2) x (W + 2) row-major (the tile and a ring of one block). */
        public final float[] raise;
        /** Number of source cells, of talus columns and of raised talus columns, for the log. */
        public int sources, talus, raised;

        /** Whether the tile's ground is raised anywhere. */
        public boolean raises() {
            for (float v : raise) if (v > 0f) return true;
            return false;
        }

        Tile(short[] cls, float[] raise) {
            this.cls = cls;
            this.raise = raise;
        }
    }

    /** Cells per native pixel at a world scale: the largest divisor of the scale up to 4 (cells of 7.5 m or more). */
    static int cellsPerPixel(int scale) {
        for (int k = Math.min(4, scale); k > 1; k--) if (scale % k == 0) return k;
        return 1;
    }

    /** Native padding the model needs around the tile's native pixels. */
    static int nativePad() {
        return (int) Math.ceil(MARGIN_M / WorldPipelineModelConfig.nativeResolution()) + 2;
    }

    /**
     * Computes the talus of the tile (block rows i1.., columns j1.., H x W) from the native elevation
     * {@code elevNative} (bH x bW, first pixel at native row oi, column oj), which must reach {@link #nativePad()}
     * pixels past the tile's native pixels.
     */
    public static Tile compute(float[] elevNative, int bH, int bW, int oi, int oj, int scale, int i1, int j1, int H, int W) {
        return compute(elevNative, bH, bW, oi, oj, scale, i1, j1, H, W, null);
    }

    /** Shapes the grid of ground heights before the cliffs are looked for on it, as a pure function of position. */
    interface Shape {
        /** @param z heights of gh x gw cells from world cell (r0, c0), {@code per} cells to a native pixel */
        void apply(float[] z, int r0, int c0, int gh, int gw, int per);
    }

    /** As above, on the ground as {@code shape} (may be null) makes it. */
    static Tile compute(float[] elevNative, int bH, int bW, int oi, int oj, int scale, int i1, int j1, int H, int W, Shape shape) {
        long t0 = System.nanoTime();
        float px = WorldPipelineModelConfig.nativeResolution();
        int k = cellsPerPixel(scale), g = scale / k;
        float cs = px / k, blockM = px / scale;
        int pad = nativePad();
        int i1n = Math.floorDiv(i1 - 1, scale), j1n = Math.floorDiv(j1 - 1, scale);
        int i2n = -Math.floorDiv(-(i1 + H + 1), scale), j2n = -Math.floorDiv(-(j1 + W + 1), scale);
        int wi = i1n - pad, wj = j1n - pad, wH = (i2n - i1n) + 2 * pad, wW = (j2n - j1n) + 2 * pad;
        if (wi < oi || wj < oj || wi + wH > oi + bH || wj + wW > oj + bW) {
            throw new IllegalArgumentException("talus window outside the native window");
        }
        float[][] nat = new float[wH][wW];
        for (int r = 0; r < wH; r++) System.arraycopy(elevNative, (wi - oi + r) * bW + (wj - oj), nat[r], 0, wW);
        int GH = wH * k, GW = wW * k, n = GH * GW;
        float[] z = new float[n];
        if (k == 1) {
            for (int r = 0; r < GH; r++) System.arraycopy(nat[r], 0, z, r * GW, GW);
        } else {
            float[][] up = LaplacianUtils.bicubicResize(nat, GH, GW);
            for (int r = 0; r < GH; r++) System.arraycopy(up[r], 0, z, r * GW, GW);
        }
        if (shape != null) shape.apply(z, wi * k, wj * k, GH, GW, k);
        // grid cell (0, 0) is world cell (wi * k, wj * k); a cell is g x g blocks
        Grid grid = run(z, GH, GW, cs, 2 * k);

        // per block: the margins of the cells around, bilinear
        int WB = W + 2, HB = H + 2;
        short[] cls = new short[H * W];
        float[] raise = new float[HB * WB];
        int talus = 0, raised = 0;
        for (int r = 0; r < HB; r++) {
            float u = (i1 - 1 + r + 0.5f) / g - 0.5f - wi * k;
            int r0 = (int) Math.floor(u);
            float fu = u - r0;
            for (int c = 0; c < WB; c++) {
                float v = (j1 - 1 + c + 0.5f) / g - 0.5f - wj * k;
                int c0 = (int) Math.floor(v);
                float fv = v - c0;
                int q00 = r0 * GW + c0, q01 = q00 + 1, q10 = q00 + GW, q11 = q10 + 1;
                float w00 = (1 - fu) * (1 - fv), w01 = (1 - fu) * fv, w10 = fu * (1 - fv), w11 = fu * fv;
                int zone = NONE;
                for (int d = 0; d < 4 && zone == NONE; d++) {
                    float[] m = grid.margin[d];
                    if (w00 * m[q00] + w01 * m[q01] + w10 * m[q10] + w11 * m[q11] > 0f) zone = FINE + d;
                }
                float t = w00 * grid.thick[q00] + w01 * grid.thick[q01] + w10 * grid.thick[q10] + w11 * grid.thick[q11];
                raise[r * WB + c] = t;
                if (r == 0 || c == 0 || r == HB - 1 || c == WB - 1) continue;
                int nearest = (fu < 0.5f ? r0 : r0 + 1) * GW + (fv < 0.5f ? c0 : c0 + 1);
                if (zone == NONE && grid.src[nearest]) zone = CLIFF;
                if (zone == NONE) continue;
                float zb = w00 * z[q00] + w01 * z[q01] + w10 * z[q10] + w11 * z[q11];
                float top = Math.max(Math.max(grid.mid[q00], grid.mid[q01]), Math.max(grid.mid[q10], grid.mid[q11]));
                float rise = top > -1e8f ? top - zb : 0f;
                int loose = zone >= FINE && zone <= COARSE ? Math.max(1, Math.round((BASE_M + t) / blockM)) : 0;
                if (zone >= FINE && zone <= COARSE && t > 0f) raised++;
                cls[(r - 1) * W + c - 1] = pack(zone, loose, rise);
                if (zone != CLIFF) talus++;
            }
        }
        Tile out = new Tile(cls, raise);
        out.sources = grid.sources;
        out.talus = talus;
        out.raised = raised;
        TIMES[0] += System.nanoTime() - t0;
        TIMES[1]++;
        return out;
    }

    /** Distance (m) beyond the edge of the nearest river or lake over which the wedge thins out to nothing. */
    static final float WATER_FADE_M = 60f;

    /**
     * Raises the ground {@code big} ((H + 2) x (W + 2), metres) by the tile's talus wedge. The wedge thins out towards
     * rivers and lakes over {@link #WATER_FADE_M} (from {@code near}, nearness to open water {@code exp(-d / 250 m)} per
     * column as {@link WaterContext#waterNear()}, may be null), so no bank gets a step; it is never raised in or next
     * to carved water ({@code waterBig}, may be null), and near the sea it rises at most two metres per metre of
     * height, so sea cliffs keep their foot at the shore.
     */
    public static void applyRaise(float[] big, Tile t, short[] waterBig, float[] near, int H, int W) {
        int HB = H + 2, WB = W + 2;
        for (int r = 0; r < HB; r++) {
            for (int c = 0; c < WB; c++) {
                int b = r * WB + c;
                float t0 = t.raise[b];
                if (t0 <= 0f || big[b] < 1f) continue;
                if (near != null && near[b] > 0f) {
                    float d = -WaterContext.NEAR_FOLD * (float) Math.log(Math.min(1f, near[b]));
                    float u = Math.min(1f, d / WATER_FADE_M);
                    t0 *= u * u * (3f - 2f * u);
                }
                t0 = Math.min(t0, 2f * (big[b] - 1f));
                if (t0 <= 0f) continue;
                if (waterBig != null) {
                    boolean wet = false;
                    for (int dr = -1; dr <= 1 && !wet; dr++) {
                        int rr = r + dr;
                        if (rr < 0 || rr >= HB) continue;
                        for (int dc = -1; dc <= 1 && !wet; dc++) {
                            int cc = c + dc;
                            if (cc >= 0 && cc < WB && waterBig[rr * WB + cc] != RiverCarver.NO_WATER) wet = true;
                        }
                    }
                    if (wet) continue;
                }
                big[b] += t0;
            }
        }
    }

    /** Total nanoseconds and calls of {@link #compute}, for the probes. */
    public static final long[] TIMES = new long[2];

    /** The model on a grid of cells. */
    static final class Grid {
        /** Per size class: energy-line height above the ground (m), {@link #OFF} where it never comes. */
        final float[][] margin = new float[4][];
        /** Raise of the ground (m) by the talus wedge. */
        float[] thick;
        /** Height (m) of the middle of the source cliff, or -1e9. */
        float[] mid;
        boolean[] src;
        int sources;
    }

    private static final int[] DR = {-1, -1, -1, 0, 0, 1, 1, 1}, DC = {-1, 0, 1, -1, 1, -1, 0, 1};

    /**
     * Runs the model on a grid of ground heights z (m), GH x GW cells of cs metres. Cells within {@code edge}
     * of the border (where the upsampling is clamped) are never sources.
     */
    static Grid run(float[] z, int GH, int GW, float cs, int edge) {
        int n = GH * GW;
        Grid gr = new Grid();
        boolean[] src = new boolean[n];
        int sources = 0;
        for (int r = edge; r < GH - edge; r++) {
            for (int c = edge; c < GW - edge; c++) {
                int q = r * GW + c;
                if (z[q] <= 0f) continue;
                float gx = (z[q + 1] - z[q - 1]) / (2f * cs), gz = (z[q + GW] - z[q - GW]) / (2f * cs);
                if (gx * gx + gz * gz >= SRC_SLOPE * SRC_SLOPE) {
                    src[q] = true;
                    sources++;
                }
            }
        }
        gr.src = src;
        gr.sources = sources;
        float[][] line = new float[4][n];
        for (float[] l : line) Arrays.fill(l, Float.NEGATIVE_INFINITY);
        float[] cone = new float[n], repose = new float[n], mid = new float[n];
        Arrays.fill(cone, Float.NEGATIVE_INFINITY);
        Arrays.fill(repose, Float.NEGATIVE_INFINITY);
        Arrays.fill(mid, -1e9f);
        float[] thick = new float[n];
        if (sources == 0) {
            for (int d = 0; d < 4; d++) {
                gr.margin[d] = new float[n];
                Arrays.fill(gr.margin[d], OFF);
            }
            gr.thick = thick;
            gr.mid = mid;
            return gr;
        }

        // highest first: every cell is final before it passes its lines on
        long[] order = new long[n];
        for (int q = 0; q < n; q++) {
            int bits = Float.floatToIntBits(z[q]);
            bits = bits < 0 ? ~bits : bits | 0x80000000;   // the float's order as an unsigned int
            order[q] = ((~bits & 0xFFFFFFFFL) << 24) | q;    // highest first (n < 2^24)
        }
        Arrays.sort(order);
        float[] dist = new float[8], drop = new float[8];
        for (int i = 0; i < 8; i++) dist[i] = (DR[i] != 0 && DC[i] != 0 ? (float) Math.sqrt(2) : 1f) * cs;
        for (long o : order) {
            int q = (int) (o & 0xFFFFFF);
            float zq = z[q];
            if (zq <= 0f) continue;   // into the sea: lost
            boolean s = src[q];
            if (s) {
                for (int d = 0; d < 4; d++) line[d][q] = Math.max(line[d][q], zq);
                cone[q] = Math.max(cone[q], zq);
                if (mid[q] < -1e8f) mid[q] = zq;
            } else if (cone[q] <= zq && Math.max(Math.max(line[0][q], line[1][q]), Math.max(line[2][q], line[3][q])) <= zq) {
                continue;   // nothing moving here
            }
            int r = q / GW, c = q - r * GW;
            if (r == 0 || c == 0 || r == GH - 1 || c == GW - 1) continue;
            float best = 0f;
            for (int i = 0; i < 8; i++) {
                float dz = zq - z[q + DR[i] * GW + DC[i]];
                drop[i] = dz / dist[i];
                best = Math.max(best, drop[i]);
            }
            if (best <= 0f) continue;   // a pit: everything stops here
            for (int i = 0; i < 8; i++) {
                if (drop[i] <= 0f || drop[i] < LATERAL * best) continue;
                int p = q + DR[i] * GW + DC[i];
                float zp = z[p], dd = dist[i];
                boolean impact = s && !src[p];
                // the cone from the source, through everything
                if (cone[q] > zq || s) cone[p] = Math.max(cone[p], cone[q] - TAN_CONE * dd);
                for (int d = 0; d < 4; d++) {
                    float L = line[d][q];
                    if (L <= zq && !s) continue;
                    float next;
                    if (s && src[p]) next = L;                                   // down the face
                    else next = Math.min(zp + HEAD_MAX, impact
                            ? zp + K[d] * Math.max(0f, L - zp)                  // first impact below the face
                            : L - MU[d] * dd);                                  // rolling and sliding
                    if (next > line[d][p]) {
                        line[d][p] = next;
                        if (d == 2) mid[p] = impact ? 0.5f * (L + zq) : mid[q];
                    }
                }
                if (impact) {
                    float h = Math.max(0f, line[3][q] - zp);
                    float rise = APEX_RISE * h * (1f - (float) Math.exp(-h / FILL_H));
                    repose[p] = Math.max(repose[p], zp + rise);
                } else if (!s && repose[q] > zq) {
                    // at the angle of repose, and thinning on ground steeper than that (supply is finite)
                    float fall = Math.max(TAN_REPOSE * dd, zq - zp + THIN * dd);
                    repose[p] = Math.max(repose[p], repose[q] - fall);
                }
            }
        }
        for (int d = 0; d < 4; d++) {
            float[] m = new float[n];
            for (int q = 0; q < n; q++) {
                if (src[q] || z[q] <= 0f) {
                    m[q] = OFF;
                    continue;
                }
                float L = d == 3 ? Math.min(line[3][q], cone[q]) : line[d][q];
                m[q] = L == Float.NEGATIVE_INFINITY ? OFF : Math.max(OFF, Math.min(-OFF, L - z[q]));
            }
            gr.margin[d] = m;
        }
        // the wedge: up to the repose surface, capped, never above the foot of the cliff next to it
        for (int q = 0; q < n; q++) {
            if (src[q] || repose[q] <= z[q] || z[q] <= 0f) continue;
            float t = Math.min(T_CAP_M, repose[q] - z[q]);
            int r = q / GW, c = q - r * GW;
            if (r == 0 || c == 0 || r == GH - 1 || c == GW - 1) continue;
            for (int i = 0; i < 8; i++) {
                int p = q + DR[i] * GW + DC[i];
                if (src[p]) t = Math.min(t, Math.max(0f, z[p] - z[q] - 0.25f * cs));
            }
            thick[q] = t;
        }
        gr.thick = settle(thick, src, GH, GW);
        gr.mid = mid;
        return gr;
    }

    /**
     * The wedge as it lies: the raise at the foot of a cliff carried one cell into the face, then smoothed over about
     * two cells each way. On a face of 45 degrees and more a raise that dies out upwards over a few cells leaves the
     * ground falling all the way; a raise that ends at the foot leaves a ditch behind it.
     */
    private static float[] settle(float[] t, boolean[] src, int GH, int GW) {
        float[] a = t.clone(), b = new float[t.length];
        for (int r = 1; r < GH - 1; r++) {
            for (int c = 1; c < GW - 1; c++) {
                int q = r * GW + c;
                if (!src[q]) continue;
                for (int i = 0; i < 8; i++) {
                    int p = q + DR[i] * GW + DC[i];
                    if (!src[p]) a[q] = Math.max(a[q], t[p]);
                }
            }
        }
        for (int pass = 0; pass < 2; pass++) {
            int d = pass == 0 ? 1 : GW, m = pass == 0 ? GW : GH;
            float[] in = pass == 0 ? a : b, out = pass == 0 ? b : a;
            for (int q = 0; q < in.length; q++) {
                int k = pass == 0 ? q % GW : q / GW;
                if (k < 2 || k >= m - 2) {
                    out[q] = 0f;
                    continue;
                }
                out[q] = (in[q - 2 * d] + in[q + 2 * d] + 4f * (in[q - d] + in[q + d]) + 6f * in[q]) / 16f;
            }
        }
        return a;
    }
}
