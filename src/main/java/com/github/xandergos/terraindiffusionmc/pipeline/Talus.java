package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;

import java.util.Arrays;
import java.util.List;

/**
 * Rockfall talus: where the debris of cliffs lands, how it is sorted, and how thick it lies.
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
 * <p><b>Thickness.</b> What a cliff has lost lies at its foot. A wall that wears back by {@link #RETREAT} metres over
 * its height h drops {@code RETREAT * h} cubic metres on each metre of its foot, less where the climate is dry or the
 * rock falls to fines ({@link Shape}); the height is added up along the fall lines, so chutes that gather a wide piece
 * of the wall have high cones. Its surface falls at {@link #LIE}: on ground that falls by {@code s} it stands
 * {@code sqrt(2 V (LIE - s))} high against the wall. It spreads to all sides as cones, leans on the wall until the rock
 * stands out of it, and is a surface, not a layer: it fills hollows and buries small ledges.
 *
 * <p>Everything is computed on a window reaching {@link #MARGIN_M} metres past the tile, from the smooth ground
 * and what {@link Shape} makes of it (pure functions of position), so neighbouring tiles agree. Results per column are packed in a short, see
 * {@link #zone}, {@link #looseBlocks} and {@link #sourceRise}.
 */
public final class Talus {
    private Talus() {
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
    /** Metres of margin for each unit of slope between the friction of the boulders and that of the blocks. */
    private static final float STAY_M = 60f;
    /** Slope (rise over run) at which debris lies: 34.5 degrees. */
    static final float LIE = (float) Math.tan(Math.toRadians(34.5));
    /**
     * How far (m) a cliff has worn back since its foot was last cleared, where it is moist; what came down on a metre of
     * its foot is this times the cliff's height. The ground of the terrain model holds the great talus slopes already:
     * this is what it lacks.
     */
    static final float RETREAT = 3f;
    /** Highest the debris stands against a cliff: part of the cliff's height, and metres. */
    static final float PART = 0.3f, MOST = 40f;
    /** On ground nearly as steep as the debris lies, it is as thick as on ground this much (rise over run) gentler. */
    static final float LEAST = 0.08f;
    /** Widest gap (m) between two streams of scree that closes. */
    private static final float GAP_M = 45f;
    /** Least thickness (m) of debris that hides the ground. */
    static final float VENEER = 0.3f;
    /** How far (m) under the ground the surface of the debris is followed, and from what depth on the ground may still show it. */
    private static final float DEEP = 24f, SHOW = 3f;
    /** The small relief of its surface. */
    private static final FastNoiseLite LUMPS = new FastNoiseLite(71_903);

    static {
        LUMPS.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        LUMPS.SetFrequency(1f);
    }
    /** Loose debris on a talus without any raise (m). */
    static final float BASE_M = 1.5f;
    /** Margin value for "not reached", metres. */
    private static final float OFF = -8f;

    /** One tile's result. */
    public static final class Tile {
        /** Packed column values, H x W row-major. */
        public final short[] cls;
        /**
         * Most that the surface of the debris stands over the ground of the model's cells next to a block (m, below 0: how
         * far it runs under it) and height of that surface (m), (H + 2) x (W + 2) row-major (the tile and a ring of one block).
         */
        final float[] thick, surface;
        /** Same layout: the height (m) the debris may reach at a lake, or null where none is near. */
        float[] shore;
        /** Number of source cells, of talus columns and of raised talus columns, for the log. */
        public int sources, talus, raised;

        /** Whether the tile's ground is raised anywhere. */
        public boolean raises() {
            for (float v : thick) if (v > -SHOW) return true;
            return false;
        }

        Tile(short[] cls, float[] thick, float[] surface) {
            this.cls = cls;
            this.thick = thick;
            this.surface = surface;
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
        return compute(elevNative, bH, bW, oi, oj, scale, i1, j1, H, W, null, List.of());
    }

    /** Shapes the grid of ground heights before the cliffs are looked for on it, as a pure function of position. */
    interface Shape {
        /** How far (m, down: below 0) rivers cut gh x gw cells from world cell (r0, c0), {@code per} cells to a native pixel, or null: none is near. */
        float[] cut(int r0, int c0, int gh, int gw, int per);

        /**
         * @param z    heights of the same cells
         * @param cut  what {@link #cut} says of them
         * @param need the native pixels (gh / per x gw / per) whose cells must be shaped in full, while the rest may lack its hills; null: all
         * @return what part (0..1) of the rock each cell loses comes down in pieces that stay as scree, or null: all of it
         */
        float[] apply(float[] z, float[] cut, boolean[] need, int r0, int c0, int gh, int gw, int per);
    }

    /** As above, on the ground as {@code shape} (may be null) makes it. */
    static Tile compute(float[] elevNative, int bH, int bW, int oi, int oj, int scale, int i1, int j1, int H, int W, Shape shape,
                        List<RiverRouter.Lake> lakes) {
        return compute(elevNative, bH, bW, oi, oj, scale, i1, j1, H, W, shape, lakes, true);
    }

    /** As above; {@code look} false: without asking beforehand what the tile can depend on, for the check that this changes nothing. */
    static Tile compute(float[] elevNative, int bH, int bW, int oi, int oj, int scale, int i1, int j1, int H, int W, Shape shape,
                        List<RiverRouter.Lake> lakes, boolean look) {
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
        // grid cell (0, 0) is world cell (wi * k, wj * k); a cell is g x g blocks
        float[] coarse = null;
        boolean[] cliffs = null;
        if (shape != null) {
            float[] cut = shape.cut(wi * k, wj * k, GH, GW, k);
            boolean[] need = null;
            if (look) {
                Look at = look(nat, z, cut, wH, wW, k, pad);
                cliffs = at.cliffs;
                need = at.need;
            }
            if (look && need == null) {
                Tile none = new Tile(new short[H * W], new float[(H + 2) * (W + 2)], new float[(H + 2) * (W + 2)]);
                Arrays.fill(none.thick, -DEEP);
                Arrays.fill(none.surface, Float.NEGATIVE_INFINITY);
                TIMES[0] += System.nanoTime() - t0;
                TIMES[1]++;
                return none;
            }
            coarse = shape.apply(z, cut, need, wi * k, wj * k, GH, GW, k);
        }
        Grid grid = run(z, coarse, cliffs, GH, GW, cs, 2 * k, k);
        float[][] shores = shores(z, GH, GW, wi * k, wj * k, k, cs, pad * k, lakes);

        // per block: the margins of the cells around, bilinear
        int WB = W + 2, HB = H + 2;
        short[] cls = new short[H * W];
        float[] thick = new float[HB * WB], surface = new float[HB * WB], lie = grid.surface;
        // the cells of a wall stand high over the debris at its foot, but the block beside it lies at the foot still
        float[] most = extreme(extreme(grid.thick, GH, GW, 1, 1, 1f), GH, GW, 1, GW, 1f);
        float[] shore = shores == null ? null : new float[HB * WB];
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
                thick[r * WB + c] = w00 * most[q00] + w01 * most[q01] + w10 * most[q10] + w11 * most[q11];
                surface[r * WB + c] = w00 * lie[q00] + w01 * lie[q01] + w10 * lie[q10] + w11 * lie[q11];
                float zb = w00 * z[q00] + w01 * z[q01] + w10 * z[q10] + w11 * z[q11];
                if (shore != null) {
                    float[] h = shores[0], d = shores[1];
                    float away = w00 * d[q00] + w01 * d[q01] + w10 * d[q10] + w11 * d[q11];
                    float free = Math.max(0f, 2f * away / SHORE_M - 1f);      // from half way on it holds less and less
                    shore[r * WB + c] = w00 * h[q00] + w01 * h[q01] + w10 * h[q10] + w11 * h[q11]
                            + (free >= 1f ? 1e6f : MOST * free / (1f - free));
                }
                if (r == 0 || c == 0 || r == HB - 1 || c == WB - 1) continue;
                int nearest = (fu < 0.5f ? r0 : r0 + 1) * GW + (fv < 0.5f ? c0 : c0 + 1);
                // debris lying on the foot of the face is fine, what spreads beyond the fall lines is coarse
                if (t > VENEER && (zone == NONE || zone == BOULDER)) zone = grid.src[nearest] ? FINE : COARSE;
                if (zone == NONE && grid.src[nearest]) zone = CLIFF;
                if (zone == NONE) continue;
                float top = Math.max(Math.max(grid.mid[q00], grid.mid[q01]), Math.max(grid.mid[q10], grid.mid[q11]));
                float rise = top > -1e8f ? top - zb : 0f;
                int loose = zone >= FINE && zone <= COARSE ? Math.max(1, Math.round((BASE_M + Math.max(0f, t)) / blockM)) : 0;
                if (zone >= FINE && zone <= COARSE && t > 0f) raised++;
                cls[(r - 1) * W + c - 1] = pack(zone, loose, rise);
                if (zone != CLIFF) talus++;
            }
        }
        Tile out = new Tile(cls, thick, surface);
        out.shore = shore;
        out.sources = grid.sources;
        out.talus = talus;
        out.raised = raised;
        TIMES[0] += System.nanoTime() - t0;
        TIMES[1]++;
        return out;
    }

    /**
     * Slope (rise over run) of the ground of the terrain model, rivers' cuts and all, from which hills and benches can turn it
     * into a cliff, and how far (native pixels, and that for each metre of relief around it) such ground can eat into gentler
     * ground beside it. On real ground of fourteen places all sources lay on such ground or on a pixel next to it, but for the
     * rim of the Black Canyon of the Gunnison, where walls of 500 m had eaten two pixels into the plateau.
     */
    private static final float QUICK = 0.3f, NEXT = 1.5f, EATS = 1 / 60f;
    /** Least that anything on its way loses for each metre off a cliff (m): less than cone and boulders do (0.625, 0.62). */
    private static final float LOSS = 0.6f;
    /** Metres over what it reaches that debris can stand, with its surface followed on under the ground. */
    private static final float OVER = 40f;
    /** Native pixels round the tile whose cliffs always count (its own cells ask 80 m around), and how far up a cliff the debris at its foot can lean. */
    private static final int ROUND = 5, LEAN = 7;
    /** Native pixels within which hills and benches find their relief, and round a pixel in need whose ground must be right too. */
    private static final int RELIEF = 4, BESIDE = 5;

    /** Where cliffs can be (a function of the place alone), and which native pixels the debris on the tile can depend on; null: it has none. */
    private record Look(boolean[] cliffs, boolean[] need) {
    }

    /**
     * The hills cost far more than the rest and are wanted 900 m around the tile only where a cliff there could send something
     * down to it. So this asks beforehand, of the ground without its hills: how high can the ground of a pixel be at most and how
     * low can it be at least (all relief around it either way), what line comes to it at the highest from the cliffs there may
     * be, and what line is needed at the least to go on from there to the tile. Across cliffs nothing is lost. What is left out
     * can have no part in the tile, so the result is the same as if all had been worked out ({@code TalusLookCheck}).
     *
     * @param nat the terrain model's ground, wH x wW, the tile in it but for {@code pad} pixels on each side
     * @param z   the same on cells, k to a pixel
     */
    private static Look look(float[][] nat, float[] z, float[] cut, int wH, int wW, int k, int pad) {
        int n = wH * wW, GH = wH * k, GW = wW * k;
        float px = WorldPipelineModelConfig.nativeResolution(), cs = px / k;
        float[] steep = new float[n], lo = new float[n], hi = new float[n];
        Arrays.fill(lo, Float.POSITIVE_INFINITY);
        Arrays.fill(hi, Float.NEGATIVE_INFINITY);
        for (int r = 0; r < wH; r++) {
            for (int c = 0; c < wW; c++) {
                float s = 0f;
                for (int i = 0; i < 8; i++) {
                    int a = r + DR[i], b = c + DC[i];
                    if (a < 0 || b < 0 || a >= wH || b >= wW) continue;
                    s = Math.max(s, Math.abs(nat[a][b] - nat[r][c]) / (DR[i] != 0 && DC[i] != 0 ? 1.41421f * px : px));
                }
                steep[r * wW + c] = s;
            }
        }
        float[] g = z;
        if (cut != null) {
            g = z.clone();
            for (int q = 0; q < g.length; q++) g[q] += cut[q];
        }
        for (int r = 0; r < GH; r++) {
            for (int c = 0; c < GW; c++) {
                int q = r * GW + c, o = r / k * wW + c / k;
                lo[o] = Math.min(lo[o], g[q]);
                hi[o] = Math.max(hi[o], g[q]);
                if (r == 0 || c == 0 || r == GH - 1 || c == GW - 1) continue;
                float gx = (g[q + 1] - g[q - 1]) / (2f * cs), gz = (g[q + GW] - g[q - GW]) / (2f * cs), s = gx * gx + gz * gz;
                if (s > steep[o] * steep[o]) steep[o] = (float) Math.sqrt(s);
            }
        }
        float[] top = extreme(extreme(hi, wH, wW, RELIEF, 1, 1f), wH, wW, RELIEF, wW, 1f);
        float[] low = extreme(extreme(lo, wH, wW, RELIEF, 1, -1f), wH, wW, RELIEF, wW, -1f);
        boolean[] cliffs = new boolean[n];
        boolean any = false;
        for (int q = 0; q < n; q++) {
            any |= steep[q] >= QUICK;
            steep[q] = steep[q] >= QUICK ? NEXT + EATS * (top[q] - low[q]) : Float.NEGATIVE_INFINITY;
        }
        if (!any) return new Look(cliffs, null);
        carry(steep, null, null, wH, wW, -1f);
        for (int q = 0; q < n; q++) cliffs[q] = steep[q] >= 0f;
        for (int q = 0; q < n; q++) {
            float relief = 5f + 1.5f * (top[q] - low[q]);
            lo[q] -= relief;
            hi[q] += relief;
        }
        // the lowest line that suffices: from the tile and the cliffs beside it outwards
        float[] least = new float[n], most = new float[n];
        Arrays.fill(least, Float.POSITIVE_INFINITY);
        Arrays.fill(most, Float.NEGATIVE_INFINITY);
        for (int r = 0; r < wH; r++) {
            for (int c = 0; c < wW; c++) {
                int q = r * wW + c, off = Math.max(Math.max(pad - r, r - (wH - 1 - pad)), Math.max(pad - c, c - (wW - 1 - pad)));
                if (off <= ROUND || off <= ROUND + LEAN && cliffs[q]) least[q] = lo[q] - OVER;
            }
        }
        carry(least, null, cliffs, wH, wW, LOSS * px);
        any = false;
        for (int q = 0; q < n; q++) {
            if (!cliffs[q] || hi[q] < least[q]) continue;
            most[q] = hi[q];
            any = true;
        }
        if (!any) return new Look(cliffs, null);
        carry(most, lo, cliffs, wH, wW, -LOSS * px);
        float[] need = new float[n];
        for (int q = 0; q < n; q++) need[q] = most[q] >= least[q] ? 1f : 0f;
        need = extreme(extreme(need, wH, wW, BESIDE, 1, 1f), wH, wW, BESIDE, wW, 1f);
        boolean[] out = new boolean[n];
        for (int q = 0; q < n; q++) out[q] = need[q] > 0f;
        return new Look(cliffs, out);
    }

    /**
     * Carries heights from pixel to pixel, each step off the {@code cliffs} (null: there are none) {@code rise} higher a pixel:
     * the lowest that comes to each (rise above 0) or the highest (below 0), which ends where it is under {@code ground} (or null).
     */
    private static void carry(float[] v, float[] ground, boolean[] cliffs, int h, int w, float rise) {
        boolean up = rise > 0f, more = true;
        while (more) {
            more = false;
            for (int turn = 0; turn < 2; turn++) {
                for (int i = 0, n = h * w; i < n; i++) {
                    int q = turn == 0 ? i : n - 1 - i, r = q / w, c = q - r * w;
                    for (int d = 0; d < 8; d++) {
                        int a = r + DR[d], b = c + DC[d];
                        if (a < 0 || b < 0 || a >= h || b >= w) continue;
                        float t = v[a * w + b] + (cliffs != null && cliffs[q] ? 0f : DR[d] != 0 && DC[d] != 0 ? 1.41421f * rise : rise);
                        if (up ? t >= v[q] : t <= v[q] || ground != null && t < ground[q]) continue;
                        v[q] = t;
                        more = true;
                    }
                }
            }
        }
    }

    /** Distance (m) from a lake within which its shore holds the debris down. */
    private static final float SHORE_M = 90f;
    /** Ground of a lake's basin no higher (m) over its level than this may lie under its water once the relief is laid on it. */
    private static final float SHORE_ABOVE_M = 10f;

    /**
     * Debris that comes down to a lake lies from its shore upwards and on down under the water, no steeper than debris
     * can: per cell the height (m) it may reach, and the distance (m) to the lake, at most {@link #SHORE_M}. Null where no
     * lake is near the tile.
     *
     * @param r0   world row and column of cell (0, 0), {@code k} cells to a native pixel
     * @param pad  cells of the grid beyond the tile on each side
     */
    private static float[][] shores(float[] z, int GH, int GW, int r0, int c0, int k, float cs, int pad,
                                    List<RiverRouter.Lake> lakes) {
        int R = (int) Math.ceil(SHORE_M / cs), cell = HydroNetwork.CELL * k;
        int lo = Math.max(0, pad - R - 2), hiR = Math.min(GH, GH - lo), hiC = Math.min(GW, GW - lo);
        float[] level = null;
        for (RiverRouter.Lake l : lakes) {
            // a lake stands in its own cell alone; the grid's first cell as the cell's lakes count it
            int or = r0 - RiverRouter.origin(l.ci) * k, oc = c0 - RiverRouter.origin(l.cj) * k;
            int a0 = Math.max(lo, Math.max(l.ci * cell - r0, (int) Math.floor(l.minI * k) - or));
            int a1 = Math.min(hiR, Math.min((l.ci + 1) * cell - r0, (int) Math.ceil(l.maxI * k) + 1 - or));
            int b0 = Math.max(lo, Math.max(l.cj * cell - c0, (int) Math.floor(l.minJ * k) - oc));
            int b1 = Math.min(hiC, Math.min((l.cj + 1) * cell - c0, (int) Math.ceil(l.maxJ * k) + 1 - oc));
            for (int r = a0; r < a1; r++) {
                for (int c = b0; c < b1; c++) {
                    int q = r * GW + c;
                    if (z[q] >= l.level + SHORE_ABOVE_M || !l.covers((or + r + 0.5f) / k, (oc + c + 0.5f) / k)) continue;
                    if (level == null) {
                        level = new float[GH * GW];
                        Arrays.fill(level, Float.POSITIVE_INFINITY);
                    }
                    level[q] = Math.min(level[q], l.level);
                }
            }
        }
        if (level == null) return null;
        float[] height = new float[GH * GW], away = new float[GH * GW];
        for (int q = 0; q < height.length; q++) {
            boolean wet = level[q] < Float.POSITIVE_INFINITY;
            height[q] = wet ? level[q] - LIE * SHORE_M : 1e4f;
            away[q] = wet ? 0f : SHORE_M;
        }
        for (int r = lo + 1; r < hiR - 1; r++) {
            for (int c = lo + 1; c < hiC - 1; c++) {
                int q = r * GW + c;
                float lv = level[q], none = Float.POSITIVE_INFINITY;
                if (lv == none || level[q - 1] < none && level[q + 1] < none && level[q - GW] < none && level[q + GW] < none) continue;
                // a cell of the shore
                for (int y = Math.max(lo, r - R); y <= Math.min(hiR - 1, r + R); y++) {
                    for (int x = Math.max(lo, c - R); x <= Math.min(hiC - 1, c + R); x++) {
                        float d = cs * (float) Math.sqrt((y - r) * (y - r) + (x - c) * (x - c));
                        if (d >= SHORE_M) continue;
                        int p = y * GW + x;
                        if (level[p] < none) {
                            height[p] = Math.max(height[p], Math.min(level[p], lv) - LIE * d);
                        } else {
                            away[p] = Math.min(away[p], d);
                            height[p] = Math.min(height[p], lv + LIE * Math.max(0f, d - cs));
                        }
                    }
                }
            }
        }
        return new float[][]{height, away};
    }

    /** Distance (m) beyond the edge of the nearest river over which the wedge thins out to nothing. */
    static final float WATER_FADE_M = 60f;

    /**
     * Raises the ground {@code big} ((H + 2) x (W + 2), metres) by the tile's talus wedge. The wedge thins out towards
     * rivers over {@link #WATER_FADE_M} (from {@code near}, nearness to rivers {@code exp(-d / 250 m)} per column as
     * {@link WaterContext#waterNear()}, may be null) and rises from the shore of a lake no steeper than debris can lie, so
     * no bank gets a step, and goes on down under its water; it is never raised in a river or next
     * to carved water ({@code waterBig}, may be null), and near the sea it rises at most two metres per metre of
     * height, so sea cliffs keep their foot at the shore.
     */
    public static void applyRaise(float[] big, Tile t, short[] waterBig, short[] flowBig, float[] near, int H, int W, int z0, int x0, float blockM) {
        int HB = H + 2, WB = W + 2;
        int half = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()
                ? com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodBlocks() / 2 : 0;
        for (int r = 0; r < HB; r++) {
            for (int c = 0; c < WB; c++) {
                int b = r * WB + c;
                // up to the surface of the debris, where there is some: it fills hollows and buries what is lower than it
                float t0 = Math.min(Math.min(MOST, t.surface[b] - big[b]), 2f * (t.thick[b] + SHOW));
                if (t0 <= 0f || big[b] < 1f) continue;
                if (t0 > 0.5f) {
                    // lobes of small debris flows and heaps of blocks; none at the line where a planet's x starts anew
                    double mx = (x0 + c + 0.5) * blockM, mz = (z0 + r + 0.5) * blockM;
                    float lumps = Math.min(1f, (t0 - 0.5f) / 2.5f);
                    if (half > 0) lumps *= (float) Math.min(1.0, (half - Math.abs(x0 + c + 0.5)) * blockM / 100.0);
                    t0 = Math.max(0f, t0 + lumps * (0.6f * LUMPS.at(mx / 41.0 + 9.0, mz / 41.0)
                            + 0.8f * Math.max(0f, 0.3f + LUMPS.at(mx / 130.0, mz / 130.0 - 31.0))
                            * LUMPS.at(mx / 15.0, mz / 15.0 + 77.0)));
                }
                if (near != null && near[b] > 0f) {
                    float d = -WaterContext.NEAR_FOLD * (float) Math.log(Math.min(1f, near[b]));
                    float u = Math.min(1f, d / WATER_FADE_M);
                    t0 *= u * u * (3f - 2f * u);
                }
                if (t.shore != null) t0 = Math.min(t0, t.shore[b] - big[b]);
                t0 = Math.min(t0, 2f * (big[b] - 1f));
                if (t0 <= 0f) continue;
                boolean lake = waterBig != null && waterBig[b] != RiverCarver.NO_WATER && t.shore != null && (flowBig[b] & 0xff) == 0;
                // the lake keeps a block of water over it
                if (lake) t0 = Math.min(t0, waterBig[b] - 1.5f * blockM - big[b]);
                if (t0 <= 0f) continue;
                if (waterBig != null && !lake) {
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
        /** Height (m) of the surface of the debris, {@link #DEEP} under the ground where there is none, and that less the ground. */
        float[] surface, thick;
        /** Height (m) of the middle of the source cliff, or -1e9. */
        float[] mid;
        boolean[] src;
        int sources;
    }

    private static final int[] DR = {-1, -1, -1, 0, 0, 1, 1, 1}, DC = {-1, 0, 1, -1, 1, -1, 0, 1};

    /** As below, a cliff wherever the ground is steep enough. */
    static Grid run(float[] z, float[] coarse, int GH, int GW, float cs, int edge) {
        return run(z, coarse, null, GH, GW, cs, edge, 1);
    }

    /**
     * Runs the model on a grid of ground heights z (m), GH x GW cells of cs metres. Cells within {@code edge}
     * of the border (where the upsampling is clamped) are never sources, nor are those of native pixels ({@code k} cells
     * each way) that are not among the {@code cliffs}, if these are given.
     */
    private static Grid run(float[] z, float[] coarse, boolean[] cliffs, int GH, int GW, float cs, int edge, int k) {
        int n = GH * GW;
        Grid gr = new Grid();
        boolean[] src = new boolean[n];
        int sources = 0;
        for (int r = edge; r < GH - edge; r++) {
            for (int c = edge; c < GW - edge; c++) {
                int q = r * GW + c;
                if (z[q] <= 0f || cliffs != null && !cliffs[r / k * (GW / k) + c / k]) continue;
                float gx = (z[q + 1] - z[q - 1]) / (2f * cs), gz = (z[q + GW] - z[q - GW]) / (2f * cs);
                if (gx * gx + gz * gz >= SRC_SLOPE * SRC_SLOPE) {
                    src[q] = true;
                    sources++;
                }
            }
        }
        gr.src = src;
        gr.sources = sources;
        float[] cone = new float[n], repose = new float[n], mid = new float[n], fed = new float[n];
        Arrays.fill(cone, Float.NEGATIVE_INFINITY);
        Arrays.fill(repose, Float.NEGATIVE_INFINITY);
        Arrays.fill(mid, -1e9f);
        float[] thick = new float[n], top = new float[n];
        if (sources == 0) {
            for (int d = 0; d < 4; d++) {
                gr.margin[d] = new float[n];
                Arrays.fill(gr.margin[d], OFF);
            }
            for (int q = 0; q < n; q++) {
                repose[q] = z[q] - DEEP;
                thick[q] = -DEEP;
            }
            gr.surface = repose;
            gr.thick = thick;
            gr.mid = mid;
            return gr;
        }

        final float[] line = new float[4 * n];   // the four energy lines of a cell side by side
        Arrays.fill(line, Float.NEGATIVE_INFINITY);
        // highest first: every cell is final before it passes its lines on
        long[] order = new long[n];
        for (int q = 0; q < n; q++) {
            int bits = Float.floatToIntBits(z[q]);
            bits = bits < 0 ? ~bits : bits | 0x80000000;   // the float's order as an unsigned int
            order[q] = ((~bits & 0xFFFFFFFFL) << 24) | q;    // highest first (n < 2^24)
        }
        Arrays.sort(order);
        float[] dist = new float[8], drop = new float[8];
        int[] beside = new int[8];
        for (int i = 0; i < 8; i++) {
            dist[i] = (DR[i] != 0 && DC[i] != 0 ? (float) Math.sqrt(2) : 1f) * cs;
            beside[i] = DR[i] * GW + DC[i];
        }
        byte[] way = new byte[n];
        for (long o : order) {
            int q = (int) (o & 0xFFFFFF);
            float zq = z[q];
            if (zq <= 0f) continue;   // into the sea: lost
            if (top[q] > 0f && !src[q]) {
                // what has come down lies between its surface and the ground it fell on
                float room = Math.max(LEAST, LIE - below(z, way, q, GW, GH, cs));
                float rise = Math.min(MOST, Math.min(PART * top[q], (float) Math.sqrt(2f * RETREAT * fed[q] * room)));
                rise *= Math.min(0.75f, 1f - LIE / face(z, src, q, GW, cs));
                repose[q] = Math.max(repose[q], zq + rise);
            }
            boolean s = src[q];
            if (s) {
                for (int l = 4 * q, e = l + 4; l < e; l++) line[l] = Math.max(line[l], zq);
                cone[q] = Math.max(cone[q], zq);
                if (mid[q] < -1e8f) mid[q] = zq;
            } else if (cone[q] <= zq && Math.max(Math.max(line[4 * q], line[4 * q + 1]), Math.max(line[4 * q + 2], line[4 * q + 3])) <= zq) {
                continue;   // nothing moving here
            }
            int r = q / GW, c = q - r * GW;
            if (r == 0 || c == 0 || r == GH - 1 || c == GW - 1) continue;
            float best = 0f;
            for (int i = 0; i < 8; i++) {
                float dz = zq - z[q + beside[i]];
                drop[i] = dz / dist[i];
                best = Math.max(best, drop[i]);
            }
            if (best <= 0f) continue;   // a pit: everything stops here
            float shares = 0f;
            if (s) {
                for (int i = 0; i < 8; i++) if (drop[i] > 0f && drop[i] >= LATERAL * best) shares += drop[i];
                fed[q] += best * cs * (coarse == null ? 1f : coarse[q]);     // height of face this cell adds
            }
            final float l0 = line[4 * q], l1 = line[4 * q + 1], l2 = line[4 * q + 2], l3 = line[4 * q + 3];
            for (int i = 0; i < 8; i++) {
                if (drop[i] <= 0f || drop[i] < LATERAL * best) continue;
                int p = q + beside[i];
                float zp = z[p], dd = dist[i];
                boolean impact = s && !src[p];
                // the cone from the source, through everything
                if (cone[q] > zq || s) cone[p] = Math.max(cone[p], cone[q] - TAN_CONE * dd);
                int at = 4 * p;
                if (s && !impact) {                                              // down the face
                    if (l0 > line[at]) line[at] = l0;
                    if (l1 > line[at + 1]) line[at + 1] = l1;
                    if (l2 > line[at + 2]) {
                        line[at + 2] = l2;
                        mid[p] = mid[q];
                    }
                    if (l3 > line[at + 3]) line[at + 3] = l3;
                } else {
                    for (int d = 0; d < 4; d++) {
                        float L = d == 0 ? l0 : d == 1 ? l1 : d == 2 ? l2 : l3;
                        if (L <= zq && !s) continue;
                        float next = Math.min(zp + HEAD_MAX, impact
                                ? zp + K[d] * Math.max(0f, L - zp)              // first impact below the face
                                : L - MU[d] * dd);                              // rolling and sliding
                        if (next > line[at + d]) {
                            line[at + d] = next;
                            if (d == 2) mid[p] = impact ? 0.5f * (L + zq) : mid[q];
                        }
                    }
                }
                if (s) fed[p] += fed[q] * drop[i] / shares;
                if (impact) {
                    top[p] = Math.max(top[p], l3 - zp);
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
                float L = d == 3 ? Math.min(line[4 * q + 3], cone[q]) : line[4 * q + d];
                m[q] = L == Float.NEGATIVE_INFINITY ? OFF : Math.max(OFF, Math.min(-OFF, L - z[q]));
                // too steep for boulders to stay, not yet for smaller blocks: these cover it
                if (d == 2 && m[q] <= 0f) {
                    float far = Math.min(line[4 * q + 3], cone[q]) - z[q];
                    if (far > 0f) {
                        float steep = steepness(z, q, GW, cs);
                        m[q] = Math.max(m[q], Math.min(far, STAY_M * Math.min(steep - MU[3], MU[2] - steep)));
                    }
                }
            }
            if (d < 3) joined(m, src, z, GH, GW, Math.round(GAP_M / (2f * cs)));
            gr.margin[d] = m;
        }
        cones(repose, z, src, GH, GW, cs);
        // lowest first: the debris leans on the face, rising at its angle until the rock stands out of it
        for (int o = n - 1; o >= 0; o--) {
            int q = (int) (order[o] & 0xFFFFFF);
            if (z[q] <= 0f) continue;
            int r = q / GW, c = q - r * GW;
            if (r == 0 || c == 0 || r == GH - 1 || c == GW - 1 || !src[q]) continue;
            float best = 0f, sum = 0f, w = 0f;
            for (int i = 0; i < 8; i++) {
                drop[i] = (z[q] - z[q + DR[i] * GW + DC[i]]) / dist[i];
                best = Math.max(best, drop[i]);
            }
            for (int i = 0; best > 0f && i < 8; i++) {
                if (drop[i] < LATERAL * best) continue;
                int p = q + DR[i] * GW + DC[i];
                sum += drop[i] * (Math.max(repose[p], z[p] - DEEP) + LIE * dist[i]);
                w += drop[i];
            }
            repose[q] = w > 0f ? sum / w : Float.NEGATIVE_INFINITY;
        }
        for (int q = 0; q < n; q++) repose[q] = Math.max(repose[q], z[q] - DEEP);
        // no ribs where the cones of neighbouring cells meet
        repose = smooth(repose, GH, GW);
        for (int q = 0; q < n; q++) thick[q] = repose[q] - z[q];
        gr.surface = repose;
        gr.thick = thick;
        gr.mid = mid;
        return gr;
    }

    /**
     * Joins the scree of neighbouring fall lines: a gap of up to 2 R cells between them, which no line happens to cross,
     * fills with what rolls in from both sides (the largest margin around, then the smallest of those).
     */
    private static void joined(float[] m, boolean[] src, float[] z, int GH, int GW, int R) {
        if (R < 1) return;
        float[] most = extreme(extreme(m, GH, GW, R, 1, 1f), GH, GW, R, GW, 1f);
        float[] all = extreme(extreme(most, GH, GW, R, 1, -1f), GH, GW, R, GW, -1f);
        for (int q = 0; q < m.length; q++) if (!src[q] && z[q] > 0f) m[q] = Math.max(m[q], all[q]);
    }

    /**
     * The largest (sign 1) or smallest (sign -1) value within R cells along a row (step 1) or a column (step GW). Of runs of 1,
     * 2, 4 .. cells first, each the larger of two of the runs before; two of the longest that fit cover the whole reach.
     */
    private static float[] extreme(float[] v, int GH, int GW, int R, int step, float sign) {
        float[] o = new float[v.length];
        int all = 2 * R + 1, run = Integer.highestOneBit(all);
        if (step == 1) {
            float[] a = new float[GW + 2 * R], b = new float[a.length];
            for (int r = 0; r < GH; r++) {
                Arrays.fill(a, 0, R, Float.NEGATIVE_INFINITY);
                Arrays.fill(a, R + GW, a.length, Float.NEGATIVE_INFINITY);
                for (int c = 0; c < GW; c++) a[R + c] = sign * v[r * GW + c];
                for (int n = 1; n < run; n *= 2) {
                    System.arraycopy(a, n, b, 0, a.length - n);
                    Arrays.fill(b, a.length - n, b.length, Float.NEGATIVE_INFINITY);
                    larger(a, b, a);
                }
                System.arraycopy(a, all - run, b, 0, GW);
                for (int c = 0; c < GW; c++) o[r * GW + c] = sign * Math.max(a[c], b[c]);
            }
            return o;
        }
        float[][] rows = new float[GH + 2 * R][];
        float[] none = new float[GW], line = new float[GW];
        Arrays.fill(none, Float.NEGATIVE_INFINITY);
        for (int r = 0; r < rows.length; r++) {
            if (r < R || r >= R + GH) {
                rows[r] = none.clone();
                continue;
            }
            rows[r] = Arrays.copyOfRange(v, (r - R) * GW, (r - R + 1) * GW);
            for (int c = 0; c < GW; c++) rows[r][c] *= sign;
        }
        for (int n = 1; n < run; n *= 2) for (int r = 0; r < rows.length; r++) larger(rows[r], r + n < rows.length ? rows[r + n] : none, rows[r]);
        for (int r = 0; r < GH; r++) {
            larger(rows[r], rows[r + all - run], line);
            for (int c = 0; c < GW; c++) line[c] *= sign;
            System.arraycopy(line, 0, o, r * GW, GW);
        }
        return o;
    }

    private static void larger(float[] a, float[] b, float[] out) {
        for (int c = 0; c < out.length; c++) out[c] = Math.max(a[c], b[c]);
    }

    /** Slope (rise over run) of the ground at a cell off the grid's edge. */
    private static float steepness(float[] z, int q, int GW, float cs) {
        int c = q % GW;
        if (q < GW || q >= z.length - GW || c == 0 || c == GW - 1) return 0f;
        return (float) Math.hypot(z[q + 1] - z[q - 1], z[q + GW] - z[q - GW]) / (2f * cs);
    }

    /** A grid smoothed over about a cell each way (binomial weights); its outermost cells stay as they are. */
    private static float[] smooth(float[] t, int GH, int GW) {
        float[] a = t, b = t.clone();
        for (int pass = 0; pass < 2; pass++) {
            int d = pass == 0 ? 1 : GW, m = pass == 0 ? GW : GH;
            float[] in = pass == 0 ? a : b, out = pass == 0 ? b : a;
            for (int q = 0; q < in.length; q++) {
                int k = pass == 0 ? q % GW : q / GW;
                out[q] = k < 2 || k >= m - 2 ? in[q] : (in[q - 2 * d] + in[q + 2 * d] + 4f * (in[q - d] + in[q + d]) + 6f * in[q]) / 16f;
            }
        }
        return a;
    }

    /** Slope (rise over run) of the face that starts next to cell q: 1 at least, the slope of a source. */
    private static float face(float[] z, boolean[] src, int q, int GW, float cs) {
        float best = 1f;
        for (int i = 0; i < 8; i++) {
            int p = q + DR[i] * GW + DC[i];
            if (src[p]) best = Math.max(best, (z[p] - z[q]) / (DR[i] != 0 && DC[i] != 0 ? 1.41421f * cs : cs));
        }
        return best;
    }

    /**
     * Slope (rise over run) of the ground along the steepest way down from cell q, over some 60 m.
     *
     * @param way of each cell passed before, which of its neighbours is the steepest way down: 1 to 8, 9: none, 0: not known
     */
    private static float below(float[] z, byte[] way, int q, int GW, int GH, float cs) {
        int at = q;
        float run = 0f;
        while (run < 60f) {
            int k = way[at];
            if (k == 0) {
                int r = at / GW, c = at - r * GW;
                if (r == 0 || c == 0 || r == GH - 1 || c == GW - 1) break;
                float best = 0f;
                k = 9;
                for (int i = 0; i < 8; i++) {
                    float s = (z[at] - z[at + DR[i] * GW + DC[i]]) / (DR[i] != 0 && DC[i] != 0 ? 1.41421f * cs : cs);
                    if (s > best) {
                        best = s;
                        k = i + 1;
                    }
                }
                way[at] = (byte) k;
            }
            if (k == 9) return (z[q] - z[at]) / 60f;
            at += DR[k - 1] * GW + DC[k - 1];
            run += DR[k - 1] != 0 && DC[k - 1] != 0 ? 1.41421f * cs : cs;
        }
        return run == 0f ? 0f : (z[q] - z[at]) / run;
    }

    /**
     * From where the debris comes down it spreads to all sides as cones at the angle of repose. Each cell takes the
     * highest of the cones its neighbours lie on, by the true distance from the cone's top: added up from cell to cell
     * the distance would make eight-sided cones with flat sides.
     */
    private static void cones(float[] s, float[] z, boolean[] src, int GH, int GW, float cs) {
        int[] step = {-GW - 1, -GW, -GW + 1, -1}, from = new int[s.length];
        float[] top = s.clone();
        for (int q = 0; q < from.length; q++) from[q] = s[q] > z[q] - DEEP ? q : -1;
        for (int sweep = 0; sweep < 4; sweep++) {
            int sign = (sweep & 1) == 0 ? 1 : -1;
            for (int r = sign > 0 ? 1 : GH - 2; r > 0 && r < GH - 1; r += sign) {
                for (int c = sign > 0 ? 1 : GW - 2; c > 0 && c < GW - 1; c += sign) {
                    int p = r * GW + c;
                    if (src[p]) continue;
                    for (int i = 0; i < 4; i++) {
                        int q = p + sign * step[i], a = from[q];
                        if (a < 0 || a == from[p] || src[q] || s[q] <= z[q] - DEEP) continue;
                        int ar = a / GW, dr = r - ar, dc = c - (a - ar * GW);
                        float d = cs * (float) Math.sqrt(dr * dr + dc * dc);
                        // on ground nearly as steep it thins out all the same: there is no more of it than came down
                        float h = Math.min(top[a] - LIE * d, z[p] + top[a] - z[a] - LEAST * d);
                        if (h > s[p]) {
                            s[p] = h;
                            from[p] = a;
                        }
                    }
                }
            }
        }
    }
}
