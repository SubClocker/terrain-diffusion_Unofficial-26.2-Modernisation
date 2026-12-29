package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * Cliffed coasts, inland scarps and rolling uplands of a planet world at block scale.
 *
 * <p>The terrain model follows the planet's hint on the large scale but flattens the last kilometres to the sea and
 * turns a hinted step into a ramp tens of kilometres wide. This step shapes the smooth upsampled ground of a tile,
 * before the fine relief, the rivers and the beaches, by <b>raising land only</b>:
 * <ul>
 *   <li><b>Coast</b>: where {@link PlanetMap#cliffedCoast} marks the coast as cliffed, the land rises from the tile's
 *   real shoreline (the sea of the finished 30 m ground, not the hint's coastline) as a cliff or steep bluff
 *   15-165 m high: its height, the set-back of its foot (headlands and coves, a strip for a cliff-foot beach), its
 *   steepness and its gaps vary along the shore. Behind the top the ground falls back to the model's ground within
 *   750 m of the sea (the reach of the tile's native window); where the model's ground is higher it stands.</li>
 *   <li><b>Scarps</b>: where the hint rises steeply through 200-320 m (stepped basin rims, escarpment margins, rift
 *   shoulders, range fronts) a scarp of 50-220 m stands on a warped line; behind its top the ground falls back to
 *   the model's ground over 3 to 5 km (not with the large relief).</li>
 *   <li><b>Uplands</b>: land hinted at about 300-600 m gets hills of up to 70 m (placed relief only: with the plates
 *   the model draws the relief inside a cell, steered by how rugged the plates' eroded relief is).</li>
 * </ul>
 * Sea stays sea and land stays land (nothing is raised at or below sea level, the lift comes in over the first
 * 0.75 m above it); nothing is lowered. Rivers and lakes keep their valleys: the lift is nothing beside their water
 * and comes in over a valley side as wide as the lift is high, so mouths and gaps stay open.
 *
 * <p><b>Seams.</b> Every value is a function of world position alone. All fields live on the native (30 m) lattice
 * and are read bilinearly: the distance to the sea is an exact distance transform of the native window, used up to
 * {@link #REACH_PX} pixels where the window ({@link LandformMetrics#PAD}) still holds every sea pixel that near; the
 * noises are read on a cylinder round the planet at the canonical (col, row), so they repeat exactly east-west and
 * fold over the poles as the ground does; the hint is read on a global lattice of 8 pixels; the distance to rivers
 * comes from every river cell within reach.
 */
final class PlanetCliffs {
    private PlanetCliffs() {
    }

    /** Test switches: {@code -Dtd.planet.cliffs=false}, {@code td.planet.scarps}, {@code td.planet.hills}. */
    static volatile boolean ON = !"false".equals(System.getProperty("td.planet.cliffs"));
    static volatile boolean SCARPS = !"false".equals(System.getProperty("td.planet.scarps"));
    static volatile boolean HILLS = !"false".equals(System.getProperty("td.planet.hills"));

    /** Furthest (native pixels) from the sea a cliffed coast changes the ground. */
    static final int REACH_PX = 26;
    static final float REACH_M = 750f;
    /** Reach (native pixels) of a river's valley through raised ground. */
    static final int RIVER_PX = 10;
    static final float VALLEY_MAX = 250f, VALLEY_FOOT = 12f;
    /** Stride (native pixels) of the lattice the hint is read on. */
    static final int HS = 8;
    private static final float PX = 30f;
    /** Metre worlds: rise of the strand between the water and the foot of a cliff (chosen, no source). */
    private static final float STRAND = 1f / 50f;
    /** Calls, tiles changed and time (ns): {calls, changed, total ns}. */
    public static final long[] TIMES = new long[3];

    private static final FastNoiseLite N_H = noise(0xC11F01, 2), N_GAP = noise(0xC11F02, 2), N_COVE = noise(0xC11F03, 2),
            N_FINE = noise(0xC11F04, 2), N_FACE = noise(0xC11F05, 1), N_E0 = noise(0xC11F06, 1),
            N_W1 = noise(0xC11F07, 2), N_W2 = noise(0xC11F08, 2), N_W3 = noise(0xC11F09, 1), N_A = noise(0xC11F0A, 2),
            N_HILL = noise(0xC11F0B, 3), N_HILL2 = noise(0xC11F0C, 2);

    private static FastNoiseLite noise(int seed, int oct) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFractalType(oct > 1 ? FastNoiseLite.FractalType.FBm : FastNoiseLite.FractalType.None);
        n.SetFractalOctaves(oct);
        n.SetFrequency(1f);
        return n;
    }

    /** Circumference and radius (m) of the cylinder the noises are read on. */
    private static final double CIRC_M = (double) WorldPlanet.PERIOD_PX * PX, RAD_M = CIRC_M / (2 * Math.PI);

    /** Noise of wavelength {@code wl} (m) at a place on the cylinder ({@code cx, cy, cz} in metres). */
    private static float n(FastNoiseLite f, double[] p, double wl) {
        return f.GetNoise((float) (p[0] / wl), (float) (p[1] / wl), (float) (p[2] / wl));
    }

    /**
     * Raises the land of {@code up} in place.
     *
     * @param up     smooth upsampled elevation (m), {@code up[r][c]} at block row {@code upI0 * scale + r}, column
     *               {@code upJ0 * scale + c}; it spans native rows upI0..upI0+up.length/scale
     * @param nat    native elevation window (m), {@code nH x nW}, first pixel at native row {@code ni0}, column {@code nj0};
     *               it must reach {@link #REACH_PX} + 1 pixels past {@code up} all round
     * @param keepPx native pixels past the tile (inside {@code up}) whose values are read by later steps
     * @param ti0    first native row of the tile itself, {@code ti1} one past its last; {@code tj0}, {@code tj1} likewise
     */
    static void apply(float[][] up, int scale, int upI0, int upJ0, float[] nat, int nH, int nW, int ni0, int nj0,
                      int ti0, int tj0, int ti1, int tj1, int keepPx, PlanetMap pm, RiverRouter router) {
        if (!ON || pm == null || pm.orogeny == null || scale < 2) return;
        // with larger blocks the strip before a cliff is one level with the sea; at a metre a block it would be a plate, up to 140 m wide
        boolean metre = scale == com.github.xandergos.terraindiffusionmc.world.WorldScaleManager.METRE;
        long t0 = System.nanoTime();
        TIMES[0]++;
        int uH = up.length, uW = up[0].length;
        // lattice: native pixels of up plus one all round; point (i, j) is native pixel (li0 + i, lj0 + j)
        int li0 = upI0 - 1, lj0 = upJ0 - 1, RH = uH / scale + 2, RW = uW / scale + 2, N = RH * RW;
        int oi = li0 - ni0, oj = lj0 - nj0;
        if (oi < REACH_PX + 1 || oj < REACH_PX + 1 || oi + RH + REACH_PX + 1 > nH || oj + RW + REACH_PX + 1 > nW)
            throw new IllegalArgumentException("native window too small for the cliffs");

        // ---- what the planet plans here
        float[] cl = new float[N], wl = new float[N];
        boolean anyCliff = false, anyRelief = false;
        for (int i = 0; i < RH; i++) {
            double row = (li0 + i + 0.5) / WorldPlanet.CELL_PX;
            for (int j = 0; j < RW; j++) {
                double col = (lj0 + j + 0.5) / WorldPlanet.CELL_PX;
                int p = i * RW + j;
                float c = smooth(0.12f, 0.38f, pm.cliffedCoast(col, row));
                cl[p] = c;
                anyCliff |= c > 0f;
            }
            float w = pm.reliefWeight(0, row);
            for (int j = 0; j < RW; j++) wl[i * RW + j] = w;
            anyRelief |= w > 0f;
        }
        // the hint on its own lattice (nodes on the pixel corners k * HS, which the pole fold maps onto themselves),
        // and its slope
        float[] eh = null, gh = null;
        // (with the plates no hills of noise: the relief inside a cell is the model's, its ruggedness steered by the
        // eroded relief of the plates, PlanetOrogeny.rugged)
        final boolean hills = HILLS && pm.tectonics() == null;
        // (with the large relief no scarps either: they stood in for the steps a smooth hint could only slope through; its
        // erosion run cuts its escarpments and range fronts itself, and on its valley sides they would run up every valley)
        final boolean scarps = SCARPS && !pm.largeRelief();
        if (anyRelief && (scarps || hills)) {
            int a0 = Math.floorDiv(li0, HS) - 1, b0 = Math.floorDiv(lj0, HS) - 1;
            int AH = Math.floorDiv(li0 + RH - 1, HS) + 3 - a0, AW = Math.floorDiv(lj0 + RW - 1, HS) + 3 - b0;
            float[] node = new float[AH * AW];
            for (int a = 0; a < AH; a++)
                for (int b = 0; b < AW; b++)
                    node[a * AW + b] = pm.hintElevation((b0 + b) * (double) HS / WorldPlanet.CELL_PX,
                            (a0 + a) * (double) HS / WorldPlanet.CELL_PX);
            float[] grad = new float[AH * AW];
            for (int a = 1; a < AH - 1; a++)
                for (int b = 1; b < AW - 1; b++) {
                    float gi = node[(a + 1) * AW + b] - node[(a - 1) * AW + b], gj = node[a * AW + b + 1] - node[a * AW + b - 1];
                    grad[a * AW + b] = (float) Math.sqrt(gi * gi + gj * gj) / (2 * HS * PX);
                }
            eh = new float[N];
            gh = new float[N];
            for (int i = 0; i < RH; i++) {
                float y = (li0 + i + 0.5f) / HS - a0;
                int ya = (int) Math.floor(y);
                float fy = y - ya;
                for (int j = 0; j < RW; j++) {
                    float x = (lj0 + j + 0.5f) / HS - b0;
                    int xa = (int) Math.floor(x);
                    float fx = x - xa;
                    int q = ya * AW + xa;
                    eh[i * RW + j] = (node[q] * (1 - fx) + node[q + 1] * fx) * (1 - fy) + (node[q + AW] * (1 - fx) + node[q + AW + 1] * fx) * fy;
                    gh[i * RW + j] = (grad[q] * (1 - fx) + grad[q + 1] * fx) * (1 - fy) + (grad[q + AW] * (1 - fx) + grad[q + AW + 1] * fx) * fy;
                }
            }
        }

        // ---- lattice fields
        float[] dist = null;                       // signed distance to the sea, native pixels (land positive)
        float[] hc = new float[N], toe = new float[N], face = new float[N], top = new float[N];
        float[] ss = new float[N], sa = new float[N], hl = new float[N];
        boolean[] act = new boolean[N];
        java.util.Arrays.fill(ss, -200f);
        boolean any = false;
        if (anyCliff) {
            boolean sea = false, land = false;
            for (int i = oi - REACH_PX - 1; i < oi + RH + REACH_PX + 1 && !(sea && land); i++)
                for (int j = oj - REACH_PX - 1; j < oj + RW + REACH_PX + 1; j++) {
                    if (nat[i * nW + j] < 0f) sea = true;
                    else land = true;
                }
            if (sea && land) {
                boolean[] isSea = new boolean[nH * nW], isLand = new boolean[nH * nW];
                for (int p = 0; p < nH * nW; p++) {
                    isSea[p] = nat[p] < 0f;
                    isLand[p] = !isSea[p];
                }
                float[] dSea = new float[nH * nW], dLand = new float[nH * nW];
                CoastStep.edtIdx(isSea, nH, nW, dSea, null);
                CoastStep.edtIdx(isLand, nH, nW, dLand, null);
                dist = new float[N];
                for (int i = 0; i < RH; i++)
                    for (int j = 0; j < RW; j++) {
                        int p = (oi + i) * nW + oj + j;
                        float d = isSea[p] ? -((float) Math.sqrt(dLand[p]) - 0.5f) : (float) Math.sqrt(dSea[p]) - 0.5f;
                        dist[i * RW + j] = Math.max(-(REACH_PX + 0.5f), Math.min(REACH_PX + 0.5f, d));
                    }
            }
        }
        double[] cp = new double[3];
        for (int i = 0; i < RH; i++) {
            for (int j = 0; j < RW; j++) {
                int p = i * RW + j;
                boolean coast = dist != null && cl[p] > 0f && dist[p] > -2.5f && dist[p] < REACH_PX + 0.5f;
                boolean relief = eh != null && wl[p] > 0f && eh[p] > 0f;
                if (!coast && !relief) continue;
                cyl((lj0 + j + 0.5) / WorldPlanet.CELL_PX, (li0 + i + 0.5) / WorldPlanet.CELL_PX, cp);
                if (coast) {
                    // height: 15 to 165 m, mostly 30 to 110, with stretches where the cliff drops out
                    float h = clamp01(0.5f + 0.75f * n(N_H, cp, 2400));
                    float gap = smooth(-0.55f, -0.25f, n(N_GAP, cp, 1300));
                    float cove = smooth(0.15f, 0.75f, 0.5f + 0.6f * n(N_COVE, cp, 520));
                    float fine = n(N_FINE, cp, 150);
                    float t = 8f + 110f * cove + 22f * (0.5f + 0.5f * fine);
                    float k = 0.38f + 0.5f * clamp01(0.5f + 0.7f * n(N_FACE, cp, 900));
                    float H = cl[p] * gap * (15f + 150f * (float) Math.pow(h, 1.5)) * (1f - 0.35f * cove);
                    // (the back slope must fit before the reach ends)
                    H = Math.min(H, (REACH_M - t - 60f) / (3.5f + k));
                    if (H > 0.5f) {
                        hc[p] = H;
                        toe[p] = t;
                        face[p] = k;
                        top[p] = fine;
                        act[p] = true;
                    }
                }
                if (relief) {
                    float w = wl[p], e = eh[p];
                    if (scarps) {
                        float g = gh[p];
                        float wg = smooth(0.006f, 0.012f, g);
                        float e0 = 260f + 60f * n(N_E0, cp, 60000);
                        float a = w * wg * (50f + 170f * clamp01(0.5f + 0.75f * n(N_A, cp, 8000)));
                        float s = (e - e0) / Math.max(g, 0.002f) + 500f * n(N_W1, cp, 5000) + 150f * n(N_W2, cp, 1200)
                                + 40f * n(N_W3, cp, 300);
                        ss[p] = Math.max(-200f, Math.min(s, 20000f));
                        if (a > 0.5f && s > -200f) {
                            sa[p] = a;
                            act[p] = true;
                        }
                    }
                    if (hills) {
                        float wh = w * smooth(220f, 320f, e) * smooth(760f, 600f, e);
                        if (wh > 0f) {
                            float hn = clamp01(0.5f + 0.8f * n(N_HILL, cp, 1700)) * (0.75f + 0.5f * clamp01(0.5f + 0.8f * n(N_HILL2, cp, 5200)));
                            float v = wh * 70f * (float) Math.pow(hn, 1.3);
                            if (v > 0.25f) {
                                hl[p] = v;
                                act[p] = true;
                            }
                        }
                    }
                }
                any |= act[p];
            }
        }
        if (!any) {
            TIMES[2] += System.nanoTime() - t0;
            return;
        }
        // ---- rivers and lakes: metres to the nearest water's edge, over the pixels later steps read
        int k0 = Math.max(0, ti0 - keepPx - li0), k1 = Math.min(RH, ti1 + keepPx - li0);
        int m0 = Math.max(0, tj0 - keepPx - lj0), m1 = Math.min(RW, tj1 + keepPx - lj0);
        float[] rd = riverDistance(router, nat, nH, nW, ni0, nj0, li0, lj0, RH, RW, k0, m0, k1, m1);

        // ---- the blocks
        boolean changed = false;
        for (int r = 0; r < uH; r++) {
            float u = (r + 0.5f) / scale - 0.5f + 1f;
            int ia = Math.max(0, Math.min(RH - 2, (int) Math.floor(u)));
            float fu = u - ia;
            float[] line = up[r];
            for (int c = 0; c < uW; c++) {
                float e = line[c];
                if (e <= 0f) continue;
                float v = (c + 0.5f) / scale - 0.5f + 1f;
                int ja = Math.max(0, Math.min(RW - 2, (int) Math.floor(v)));
                int q = ia * RW + ja;
                if (!(act[q] || act[q + 1] || act[q + RW] || act[q + RW + 1])) continue;
                float fv = v - ja;
                float w00 = (1 - fu) * (1 - fv), w01 = (1 - fu) * fv, w10 = fu * (1 - fv), w11 = fu * fv;
                // uplands and scarps
                float g = e + w00 * hl[q] + w01 * hl[q + 1] + w10 * hl[q + RW] + w11 * hl[q + RW + 1];
                float A = w00 * sa[q] + w01 * sa[q + 1] + w10 * sa[q + RW] + w11 * sa[q + RW + 1];
                if (A > 0.5f) {
                    float S = w00 * ss[q] + w01 * ss[q + 1] + w10 * ss[q + RW] + w11 * ss[q + RW + 1];
                    // (the top falls back to the ground over some kilometres: a rise too gentle to see)
                    if (S > 0f) g += A * rise(S / (0.6f * A)) * (1f - smooth(400f, 400f + Math.max(2500f, 20f * A), S));
                }
                // the cliffed coast
                float H = w00 * hc[q] + w01 * hc[q + 1] + w10 * hc[q + RW] + w11 * hc[q + RW + 1];
                float foot = 0f, in = Math.min(1f, e / 0.75f);
                if (H > 0.5f) {
                    float x = PX * (w00 * dist[q] + w01 * dist[q + 1] + w10 * dist[q + RW] + w11 * dist[q + RW + 1]);
                    float t = w00 * toe[q] + w01 * toe[q + 1] + w10 * toe[q + RW] + w11 * toe[q + RW + 1];
                    float xx = x - t;
                    if (metre && x > 0f) {
                        foot = STRAND * Math.min(x, t) * smooth(0.5f, 5f, H);
                        in = Math.min(1f, x / 10f);
                        if (xx <= 0f && foot > g) g = foot;
                    }
                    if (xx > 0f && x < REACH_M) {
                        float k = w00 * face[q] + w01 * face[q + 1] + w10 * face[q + RW] + w11 * face[q + RW + 1];
                        float f = w00 * top[q] + w01 * top[q + 1] + w10 * top[q + RW] + w11 * top[q + RW + 1];
                        float wf = H * k, uu = xx / wf;
                        float xb0 = t + wf + 60f, xb1 = Math.min(REACH_M, xb0 + Math.max(450f, 8f * H));
                        float T = (foot + H * rise(uu) * (1f + 0.12f * f * smooth(0.6f, 1.6f, uu))) * (1f - smooth(xb0, xb1, x));
                        if (T > g) g = T;
                    }
                }
                float lift = (g - e) * in;
                if (lift <= 0.01f) continue;
                if (rd != null) {
                    float d = w00 * rd[q] + w01 * rd[q + 1] + w10 * rd[q + RW] + w11 * rd[q + RW + 1];
                    lift *= smooth(0f, 1f, (d - VALLEY_FOOT) / Math.min(VALLEY_MAX - VALLEY_FOOT - 8f, 30f + 1.6f * lift));
                    if (lift <= 0.01f) continue;
                }
                line[c] = e + lift;
                changed = true;
            }
        }
        if (changed) TIMES[1]++;
        TIMES[2] += System.nanoTime() - t0;
    }

    /** A cliff face from its foot (0) to its top (1): steepest at the foot. */
    private static float rise(float u) {
        if (u >= 1f) return 1f;
        return u * (1.3f - 0.3f * u);
    }

    /** Canonical place of (col, row) on the cylinder round the planet, metres. */
    private static void cyl(double col, double row, double[] out) {
        double[] cr = PlanetMap.canon(col, row);
        double c = cr[0] - WorldPlanet.PERIOD_CELLS * Math.floor(cr[0] / WorldPlanet.PERIOD_CELLS);   // exactly periodic
        double lam = 2 * Math.PI * c / WorldPlanet.PERIOD_CELLS;
        out[0] = RAD_M * Math.cos(lam);
        out[1] = RAD_M * Math.sin(lam);
        out[2] = cr[1] * WorldPlanet.CELL_PX * PX;
    }

    /**
     * Metres from each lattice point of rows k0..k1, columns m0..m1 to the edge of the nearest river channel or lake,
     * at most {@link #RIVER_PX} pixels away (elsewhere, and outside those rows and columns, far); null when there is
     * no water within reach.
     */
    static float[] riverDistance(RiverRouter router, float[] nat, int nH, int nW, int ni0, int nj0,
                                         int li0, int lj0, int RH, int RW, int k0, int m0, int k1, int m1) {
        if (router == null || k0 >= k1 || m0 >= m1) return null;
        float far = RIVER_PX * PX;
        float[] rd = null;
        int cells = HydroNetwork.CELL;
        int ci0 = Math.floorDiv(li0 + k0 - RIVER_PX - 1, cells), ci1 = Math.floorDiv(li0 + k1 + RIVER_PX, cells);
        int cj0 = Math.floorDiv(lj0 + m0 - RIVER_PX - 1, cells), cj1 = Math.floorDiv(lj0 + m1 + RIVER_PX, cells);
        for (int ci = ci0; ci <= ci1; ci++) {
            for (int cj = cj0; cj <= cj1; cj++) {
                RiverRouter.CellRivers cr = router.cell(ci, cj);
                if (cr.isEmpty()) continue;
                int ri = li0 - cr.oi, rj = lj0 - cr.oj;   // the window as the cell's rivers count it
                for (RiverRouter.Reach rc : cr.reaches) {
                    // (positions are native pixels with pixel k centred at k + 0.5)
                    if (rc.maxI + RIVER_PX < ri + k0 || rc.minI - RIVER_PX > ri + k1 || rc.maxJ + RIVER_PX < rj + m0
                            || rc.minJ - RIVER_PX > rj + m1) continue;
                    for (int s = 0; s + 1 < rc.n; s++) {
                        float ai = rc.i[s] - 0.5f - ri, aj = rc.j[s] - 0.5f - rj, bi = rc.i[s + 1] - 0.5f - ri, bj = rc.j[s + 1] - 0.5f - rj;
                        int y0 = Math.max(k0, (int) Math.ceil(Math.min(ai, bi) - RIVER_PX)), y1 = Math.min(k1 - 1, (int) Math.floor(Math.max(ai, bi) + RIVER_PX));
                        int x0 = Math.max(m0, (int) Math.ceil(Math.min(aj, bj) - RIVER_PX)), x1 = Math.min(m1 - 1, (int) Math.floor(Math.max(aj, bj) + RIVER_PX));
                        if (y0 > y1 || x0 > x1) continue;
                        float di = bi - ai, dj = bj - aj, l2 = di * di + dj * dj;
                        for (int y = y0; y <= y1; y++)
                            for (int x = x0; x <= x1; x++) {
                                float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((y - ai) * di + (x - aj) * dj) / l2)) : 0f;
                                float qi = ai + t * di - y, qj = aj + t * dj - x;
                                float d = (float) Math.sqrt(qi * qi + qj * qj) * PX
                                        - (rc.halfWidth[s] + t * (rc.halfWidth[s + 1] - rc.halfWidth[s]));
                                if (d >= far) continue;
                                if (rd == null) {
                                    rd = new float[RH * RW];
                                    java.util.Arrays.fill(rd, far);
                                }
                                if (d < rd[y * RW + x]) rd[y * RW + x] = d;
                            }
                    }
                }
                for (RiverRouter.Lake lk : cr.lakes) {
                    int y0 = Math.max(k0 - RIVER_PX, (int) Math.floor(lk.minI) - ri), y1 = Math.min(k1 - 1 + RIVER_PX, (int) Math.ceil(lk.maxI) - ri);
                    int x0 = Math.max(m0 - RIVER_PX, (int) Math.floor(lk.minJ) - rj), x1 = Math.min(m1 - 1 + RIVER_PX, (int) Math.ceil(lk.maxJ) - rj);
                    for (int y = y0; y <= y1; y++)
                        for (int x = x0; x <= x1; x++) {
                            int ny = li0 + y - ni0, nx = lj0 + x - nj0;
                            if (ny < 0 || nx < 0 || ny >= nH || nx >= nW || nat[ny * nW + nx] >= lk.level) continue;
                            if (!lk.covers(ri + y + 0.5f, rj + x + 0.5f)) continue;
                            for (int yy = Math.max(k0, y - RIVER_PX); yy <= Math.min(k1 - 1, y + RIVER_PX); yy++)
                                for (int xx = Math.max(m0, x - RIVER_PX); xx <= Math.min(m1 - 1, x + RIVER_PX); xx++) {
                                    float d = (float) Math.sqrt((yy - y) * (yy - y) + (xx - x) * (xx - x)) * PX - 0.5f * PX;
                                    if (d >= far) continue;
                                    if (rd == null) {
                                        rd = new float[RH * RW];
                                        java.util.Arrays.fill(rd, far);
                                    }
                                    if (d < rd[yy * RW + xx]) rd[yy * RW + xx] = d;
                                }
                        }
                }
            }
        }
        return rd;
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.max(0f, Math.min(1f, (x - e0) / (e1 - e0)));
        return t * t * (3f - 2f * t);
    }

    private static float clamp01(float x) {
        return x < 0f ? 0f : Math.min(x, 1f);
    }
}
