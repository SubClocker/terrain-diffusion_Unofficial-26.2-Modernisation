package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/**
 * Glacial deposits where {@link GlacialSculpt}'s reconstructed last-glacial-maximum (LGM) ice was,
 * on the model's 30 m ground (so rivers, lakes, biomes and the explorer all see them), plus the
 * fields the finer detail ({@link ReliefDetail}: hummocky moraine and kettle holes) and the
 * erratic boulders ({@code worldgen.ErraticsFeature}) read.
 *
 * <h2>Where the ice was</h2>
 * {@link GlacialSculpt}'s reconstruction, classified per 30 m pixel:
 * <ul>
 *   <li><b>ice sheet</b>: its climatic margin is where today's sea-level temperature is 6 C (the
 *   middle of GlacialSculpt's 4-8 C lowland ice-sheet ramp). On that line hangs a perfectly plastic
 *   ice surface (Nye 1951; as in Benn and Hulton 2010, Computers and Geosciences 36, 605-610),
 *   {@code zr + 4.7 sqrt(d)} m at d m inside it, {@code zr} the ground smoothed over 1.4 km, and
 *   {@code zr - 4.7 sqrt(d)} at d m outside it (at most 3 km). Ground below that surface was under
 *   the ice, so the margin runs out in lobes along valleys and lowlands and bends back round hills,
 *   as real ice-sheet margins do, instead of following the smooth isotherm;</li>
 *   <li><b>valley glacier tongue</b>: the ground the trough cut lowered (more than 3 m) or a trough
 *   axis; its ablation zone is the part below the LGM equilibrium-line altitude (ELA). Ice too thin
 *   for a trough (under 100 m) still ran down the valleys below the ELA to GlacialSculpt's toe: valley
 *   floors (over 30 m deep at the 1.5 km scale) where GlacialSculpt's glacier weight is over 0.5;</li>
 *   <li><b>accumulation area</b>: other glaciated ground above the LGM ELA (ice caps and cirques);</li>
 *   <li><b>present ice</b>: today's glaciers, left alone (no deposits within them).</li>
 * </ul>
 * The former ice extent is the union. Distances to its margin come from exact Euclidean distance
 * transforms of the 576 px window, whose 160 px margin is larger than any distance used here, so
 * neighbouring blocks agree.
 *
 * <h2>Moraines</h2>
 * A moraine is a ridge along the ice margin where the ice ended in its ablation zone: the
 * terminal and lateral moraines of every valley tongue and the end moraine of the ice sheet (never
 * along the ELA contour of an accumulation area, nor round today's glaciers). Profile
 * {@code h = Hm (1 - t^2)^2}, {@code t = (s - 0.6 w) / w}, with s the signed distance outside the
 * margin, so the crest stands just outside the ice and the proximal slope reaches under it.
 * Valley moraines are {@code Hm = 0.05 H} (H the trough's ice thickness) within 5-50 m, half-width
 * {@code w = max(60 m, 2.5 Hm)} (side slopes of about 20-30 degrees). Ice-sheet end moraines are
 * broad belts (Hm 20 m, w 320 m). Moraines vary along their length and have gaps (value noise on
 * 300 m cells), as real ones are breached and eroded; where a river crosses one the river router
 * either cuts a notch through it or, behind a higher one, fills a moraine-dammed lake to its outlet.
 * <p>Recessional moraines mark the stillstands of the retreat. For valley glaciers each stage k has
 * its ELA raised by a share f_k = 0.3, 0.55, 0.8 of the LGM ELA depression (6.5 C over the lapse
 * rate), after the Alpine Lateglacial sequence (Gschnitz, Clavadel/Daun, Egesen; Ivy-Ochs et al.
 * 2008, J. Quat. Sci. 23) and the stage's toe from the same toe-to-headwall ratio as the LGM one.
 * The snout stands where the trough axis falls below the stage's toe; its moraine is an arc of
 * radius 0.6 Wd (Wd the trough half-width) round that point on the down-valley side, across the
 * trough floor, 0.6, 0.45 and 0.35 as high as the LGM moraine. The ice sheet
 * gets two recessional end moraines where the margin stood at 1 and 2 C colder (Hm 14 m).
 *
 * <h2>Drumlins</h2>
 * On low-relief ice-sheet beds (valley depth below 45 m, slope below 4 %, at least 2 km inside the
 * margin), in fields (value noise on 9 km cells). One candidate per 480 m cell (probability 0.85
 * in a field). Sizes after Clark et al. (2009, QSR 28, 677-692; 58,983 British drumlins): length
 * log-normal, median 560 m (mean ~630 m) within 250-1200 m; elongation log-normal, median 2.7 (mean
 * ~2.9) within 1.6-6; width = length / elongation, at least 90 m (three 30 m pixels). Height 0.034
 * x width (mean ~7 m, Spagnolo et al. 2012, Geomorphology 153-154, 179-191), within 2-25 m. Planform: the egg
 * shape of Chorley (1959, J. Glaciol. 3, 339-344), blunt stoss end up-ice and tapering tail down-ice,
 * as an ellipse whose half-width narrows linearly from 1.3 to 0.7 of its mean from stoss to lee;
 * height {@code H q^1.5} with {@code q = 1 - a'^2 - (c / w(a))^2}, the summit a fifth of the
 * half-length up-ice of the centre ({@code a' = a + 0.2 (1 - a^2)}).
 *
 * <h2>Ice flow</h2>
 * Under the ice sheet the surface is Nye's (1951) perfectly plastic profile
 * {@code H = sqrt(2 tau0 d / (rho g))} (tau0 = 100 kPa) on the bed at the coarse model's 7.7 km
 * resolution (an ice sheet's flow feels its bed only over several ice thicknesses), with d
 * the distance in from the margin, so ice flows down {@code H'(d) n - grad b} (n toward the margin:
 * up the temperature gradient). Valley ice flows down its trough axis; ice caps down their slope.
 * Drumlins align with this flow and erratics are carried along it.
 *
 * <h2>Hummocky moraine, kettles, erratics</h2>
 * Only inside the former ice extent: hummocky moraine (dead-ice topography) over valley tongues in
 * their ablation zone and in a belt 0.3-2.5 km (fading by 4 km) inside the ice-sheet margin, with a
 * weaker ground-moraine undulation over the rest of the ice-sheet bed; kettle holes in the same
 * belt and on the tongues. Erratics: see {@code worldgen.ErraticsFeature}.
 */
public final class GlacialDeposits {
    private GlacialDeposits() {
    }

    static final byte OUT = 0, SHEET = 1, TONGUE = 2, TONGUE_ACC = 3, ACC = 4, PRES = 5;
    /** Sea-level temperature (C) of the ice-sheet margin (middle of GlacialSculpt's 4-8 C ramp). */
    static final float SHEET_T = 6f;
    /** Ice-sheet recessional margins: this much colder per stage (C). */
    static final float STAGE_DT = 1f;
    private static final float RES = 30f;
    /** Valley recessional stages: share of the LGM ELA depression regained, and relative moraine height. */
    private static final float[] STAGE_F = {0.3f, 0.55f, 0.8f};
    private static final float[] STAGE_H = {0.6f, 0.45f, 0.35f};
    /** sqrt(2 tau0 / (rho_i g)) with tau0 = 100 kPa, rho_i = 917 kg/m3 (m^0.5). */
    private static final float NYE = (float) Math.sqrt(2.0 * 1e5 / (917.0 * 9.81));
    /** Drumlin lattice (px): one candidate per 16 px = 480 m cell. */
    private static final int DCELL = 16;
    /** Smoothing of the regional ground under the sheet margin (decimated px: 1.4 km) and the longest lobe (m). */
    private static final float LOBE_SIGMA = 12f, LOBE_MAX = 3000f;
    /** Valley depth (m, 1.5 km closing) an uncut ablation-zone tongue needs. */
    private static final float ABL_FB = 30f;

    static boolean on() {
        return TerrainDiffusionConfig.glacialDeposits();
    }

    /** Whether glacial deposits are made ({@code worldgen.glacial_deposits}; also needs the glacial landforms). */
    public static boolean enabled() {
        return on();
    }

    /**
     * Glacial fields of one tile on the native grid (for the features that run on the finished
     * chunks): former ice extent and the ice-flow direction.
     */
    public static final class Tile {
        private final float[] f;
        private final int i0, j0, h, w, scale, bi0, bj0;

        /** {@code f}: (5, h, w) from {@link GlacialSculpt#fields}; native origin (i0, j0); tile origin in blocks. */
        Tile(float[] f, int i0, int j0, int h, int w, int scale, int bi0, int bj0) {
            this.f = f;
            this.i0 = i0;
            this.j0 = j0;
            this.h = h;
            this.w = w;
            this.scale = scale;
            this.bi0 = bi0;
            this.bj0 = bj0;
        }

        /**
         * {ice extent 0..1, flow x, flow z} at a column given relative to the tile's first block
         * (lx along X, lz along Z), or null outside it.
         */
        public float[] at(int lx, int lz) {
            int i = Math.floorDiv(bi0 + lz, scale) - i0, j = Math.floorDiv(bj0 + lx, scale) - j0;
            if (i < 0 || j < 0 || i >= h || j >= w) return null;
            int o = i * w + j, hw = h * w;
            return new float[]{f[o], f[3 * hw + o], f[4 * hw + o]};
        }
    }

    // ------------------------------------------------------------------------------------------

    /** Adds the deposits to {@code out} (the block's trough cut) and makes the block's fields. */
    static GlacialSculpt.Blk compute(GlacialSculpt.Recon R, float[] out, boolean touched) {
        final int n = R.n, nn = n * n, B = GlacialSculpt.B, MG = GlacialSculpt.MG;
        byte[] kind = new byte[nn];
        boolean[] U = new boolean[nn], sheet = new boolean[nn];
        // the ice-sheet margin's temperature field, smoothed (decimated by 4), its gradient, and the
        // regional ground the margin's Nye profile is set on
        float[] tbS = decGauss(R.tb, n, 6f), tbG = new float[nn];
        boolean anyCold = false;
        for (int x = 0; x < nn; x++) anyCold |= R.tb[x] < SHEET_T + 2f;
        float[] zr = anyCold ? decGauss(R.zs, n, LOBE_SIGMA) : null;
        if (anyCold)
            for (int x = 0; x < nn; x++) tbG[x] = (float) Math.hypot(gradJ(tbS, x, n), gradI(tbS, x, n));
        boolean any = false;
        for (int x = 0; x < nn; x++) {
            byte k = OUT;
            sheet[x] = anyCold && underSheet(R, tbS, tbG, zr, x, SHEET_T);
            if (R.pres[x]) k = PRES;
            else if (sheet[x]) k = SHEET;
            else if (R.cutw[x] < -3f || (R.st != null && R.st[x])) k = R.zs[x] < R.ela[x] ? TONGUE : TONGUE_ACC;
            else if (R.zs[x] > R.ela[x] && R.gi[x] > 0.5f) k = ACC;
            else if (R.gv[x] > 0.5f && R.fb[x] > ABL_FB) k = TONGUE;   // uncut ice tongue down a valley
            kind[x] = k;
            U[x] = k != OUT;
            any |= k != OUT && k != PRES;
        }
        if (!any) return touched ? new GlacialSculpt.Blk(out, null, null, null, null) : GlacialSculpt.NONE;

        int[] near = new int[nn];
        float[] dOut = GlacialSculpt.edtIdx(U, n, near);   // outside: distance to the ice, and its nearest pixel
        float[] dIn = GlacialSculpt.edt(U, n);              // inside: distance to the margin
        float[] dSheet = GlacialSculpt.edt(sheet, n);
        float[] zs4 = GlacialSculpt.gauss(R.zs, n, 4f);
        // the ice-sheet margin's temperature gradient and the bed under it, smoothed (decimated by 4)
        float[] bed = R.bed != null ? R.bed : new float[nn];
        // recessional ice-sheet margins: signed distance (m, + outside) to each
        float[][] stageSd = new float[2][];
        for (int k = 0; k < 2; k++) {
            float tk = SHEET_T - STAGE_DT * (k + 1);
            boolean[] in = new boolean[nn], outM = new boolean[nn];
            boolean a = false, b = false;
            for (int x = 0; x < nn; x++) {
                in[x] = underSheet(R, tbS, tbG, zr, x, tk);
                outM[x] = !in[x];
                a |= in[x];
                b |= !in[x];
            }
            if (!a || !b) continue;
            float[] di = GlacialSculpt.edt(in, n), dd = GlacialSculpt.edt(outM, n);
            for (int x = 0; x < nn; x++) di[x] = dd[x] - di[x];
            stageSd[k] = di;
        }

        float[] dep = new float[B * B];
        byte[] iceB = new byte[B * B], humB = new byte[B * B], ketB = new byte[B * B], angB = new byte[B * B];
        boolean anyIce = false;
        float[] fl = new float[2];
        for (int r = 0; r < B; r++)
            for (int c = 0; c < B; c++) {
                int i = r + MG, j = c + MG, x = i * n + j, o = r * B + c;
                byte k = kind[x];
                float sd = k == OUT ? dOut[x] : -dIn[x];
                int a = k == OUT ? near[x] : x;
                byte ka = kind[a];
                int gi = R.wi0 + i, gj = R.wj0 + j;
                // --- LGM end and lateral moraines
                float mor = 0f;
                if (sd < 1200f && sd > -600f && (ka == SHEET || ka == TONGUE)) {
                    float Hm, w;
                    if (ka == SHEET) {
                        Hm = 20f;
                        w = 320f;
                    } else {
                        float Ha = R.ws != null && R.ws[a] > 1e-4f ? R.Hs[a] / R.ws[a] : Math.min(R.fb[a], 1200f);
                        Hm = clamp(0.05f * Ha, 5f, 50f);
                        w = Math.max(60f, 2.5f * Hm);
                    }
                    mor = Hm * bump((sd - 0.6f * w) / w) * along(R.seed, gi, gj, 1);
                    // valley moraines stay on the gentler ground (none on slopes over ~24 degrees)
                    if (ka == TONGUE) mor *= GlacialSculpt.sstep(0.45f, 0.25f, slope(zs4, x, n));
                }
                // --- ice-sheet recessional end moraines
                if (k == SHEET) {
                    for (int s = 0; s < 2; s++) {
                        if (stageSd[s] == null) continue;
                        float w = 260f, t = (stageSd[s][x] - 0.6f * w) / w;
                        if (t > -1f && t < 1f) mor = Math.max(mor, 14f * bump(t) * along(R.seed, gi, gj, 6 + s));
                    }
                }
                dep[o] = mor;

                // --- fields: former ice extent, hummocky moraine, kettles, flow
                float ice = (k == PRES) ? 0f : GlacialSculpt.sstep(150f, -150f, sd);
                if (R.din != null && R.din[x] > 0f) ice = 0f;
                if (ice <= 0f && mor <= 0f) continue;
                float hum = 0f, ket = 0f;
                if (k == TONGUE) {
                    hum = 0.45f;
                    ket = 0.3f;
                } else if (k == SHEET) {
                    float belt = GlacialSculpt.sstep(0f, 300f, dIn[x]) * GlacialSculpt.sstep(4000f, 2500f, dIn[x]);
                    hum = Math.max(0.3f, belt);
                    ket = 0.8f * belt;
                }
                hum = Math.max(hum * ice, 0.5f * GlacialSculpt.sstep(1f, 5f, mor));
                ket *= ice;
                iceB[o] = (byte) Math.round(255f * ice);
                humB[o] = (byte) Math.round(255f * hum);
                ketB[o] = (byte) Math.round(255f * ket);
                if (ice > 0f) {
                    flow(R, kind, dSheet, tbS, bed, zs4, x, fl);
                    angB[o] = (byte) Math.round((float) Math.atan2(fl[1], fl[0]) * (128f / (float) Math.PI));
                    anyIce = true;
                }
            }

        if (R.st != null) recessional(R, kind, zs4, dep);
        drumlins(R, kind, dSheet, tbS, bed, zs4, dep);

        for (int r = 0; r < B; r++)
            for (int c = 0; c < B; c++) {
                int x = (r + MG) * n + c + MG, o = r * B + c;
                float v = dep[o];
                if (v <= 0f) continue;
                // on land only (fjord sills and drowned moraines are left to the trough), none in today's ice
                float z1 = R.z[x] + out[o];
                v *= GlacialSculpt.sstep(1f, 4f, z1);
                if (R.din != null) v *= 1f - GlacialSculpt.sstep(0f, 300f, R.din[x]);
                if (v > 0f) {
                    out[o] += v;
                    touched = true;
                }
            }
        return new GlacialSculpt.Blk(touched ? out : null, anyIce ? iceB : null, anyIce ? humB : null,
                anyIce ? ketB : null, anyIce ? angB : null);
    }

    /**
     * Valley recessional moraines: for each stage, the snout stands where the trough axis falls
     * below the stage's toe; its moraine is an arc round that point, on the down-valley side,
     * across the trough floor (stamped, max, into {@code dep}).
     */
    private static void recessional(GlacialSculpt.Recon R, byte[] kind, float[] zs4, float[] dep) {
        final int n = R.n, B = GlacialSculpt.B, MG = GlacialSculpt.MG, reach = 60;
        for (int i = Math.max(1, MG - reach); i < Math.min(n - 1, MG + B + reach); i++)
            for (int j = Math.max(1, MG - reach); j < Math.min(n - 1, MG + B + reach); j++) {
                int x = i * n + j;
                if (!R.st[x] || R.h[x] <= 0f || kind[x] == SHEET) continue;
                float lowest = Float.MAX_VALUE;
                for (int di = -1; di <= 1; di++)
                    for (int dj = -1; dj <= 1; dj++) {
                        int y = x + di * n + dj;
                        if (y != x && R.st[y]) lowest = Math.min(lowest, R.zs[y]);
                    }
                if (lowest == Float.MAX_VALUE) continue;
                float dE = 6.5f / Math.max(-R.beta[x], 0.003f);
                float Ha = R.h[x], Wd = clamp(1.7f * Ha, 200f, 1500f), Hm0 = clamp(0.05f * Ha, 5f, 50f);
                float fx = -gradJ(zs4, x, n), fy = -gradI(zs4, x, n), fm = (float) Math.hypot(fx, fy);
                if (fm < 1e-6f) continue;
                fx /= fm;
                fy /= fm;
                for (int s = 0; s < STAGE_F.length; s++) {
                    float toe = (R.ela[x] + STAGE_F[s] * dE - 0.45f * R.head[x]) / 0.55f;
                    // the axis crosses the stage's toe here: this pixel at or above it, a neighbour below
                    if (R.zs[x] < toe || lowest >= toe) continue;
                    float Hm = Math.max(4f, STAGE_H[s] * Hm0), w = Math.max(60f, 2.5f * Hm);
                    float rad = 0.6f * Wd;   // the snout reaches about this far beyond the front on the axis
                    int m = (int) Math.ceil((rad + w) / RES) + 1;
                    for (int a = Math.max(MG, i - m); a <= Math.min(MG + B - 1, i + m); a++)
                        for (int b = Math.max(MG, j - m); b <= Math.min(MG + B - 1, j + m); b++) {
                            int y = a * n + b;
                            if (kind[y] != TONGUE && kind[y] != TONGUE_ACC) continue;
                            float vi = (a - i) * RES, vj = (b - j) * RES, d = (float) Math.sqrt(vi * vi + vj * vj);
                            float t = (d - rad) / w;
                            if (t <= -1f || t >= 1f) continue;
                            float cosA = d > 1f ? (vj * fx + vi * fy) / d : 1f;
                            float v = Hm * bump(t) * GlacialSculpt.sstep(-0.3f, 0.2f, cosA)
                                    * along(R.seed, R.wi0 + a, R.wj0 + b, 2 + s);
                            int o = (a - MG) * B + b - MG;
                            if (v > dep[o]) dep[o] = v;
                        }
                }
            }
    }

    /** Drumlins on the ice-sheet bed, stamped (max) into the block's deposits {@code dep}. */
    private static void drumlins(GlacialSculpt.Recon R, byte[] kind, float[] dSheet, float[] tbS, float[] bed,
                                 float[] zs4, float[] dep) {
        final int n = R.n, B = GlacialSculpt.B, MG = GlacialSculpt.MG, reach = 42;
        int gi0 = R.wi0 + MG, gj0 = R.wj0 + MG;
        float[] fl = new float[2];
        for (int ci = Math.floorDiv(gi0 - reach, DCELL); ci <= Math.floorDiv(gi0 + B + reach, DCELL); ci++)
            for (int cj = Math.floorDiv(gj0 - reach, DCELL); cj <= Math.floorDiv(gj0 + B + reach, DCELL); cj++) {
                long h = hash(R.seed, ci, cj, 0x0D2A);
                float pi = ci * DCELL + DCELL * unit(h, 0), pj = cj * DCELL + DCELL * unit(h, 1);
                int li = (int) Math.floor(pi) - R.wi0, lj = (int) Math.floor(pj) - R.wj0;
                if (li < 1 || lj < 1 || li >= n - 1 || lj >= n - 1) continue;
                int x = li * n + lj;
                if (kind[x] != SHEET || dSheet[x] < 2000f || R.z[x] < 3f) continue;
                if (R.fb[x] > 45f || R.f[x] > 25f || slope(zs4, x, n) > 0.04f) continue;
                float field = GlacialSculpt.sstep(0.45f, 0.6f, vnoise(R.seed, li + R.wi0, lj + R.wj0, 300, 0x0D2B));
                if (unit(h, 2) >= 0.85f * field) continue;
                // Clark et al. 2009 sizes, Spagnolo et al. 2012 heights
                float L = clamp(560f * (float) Math.exp(0.45 * gaussian(h, 3)), 250f, 1200f);
                float E = clamp(2.7f * (float) Math.exp(0.35 * gaussian(h, 5)), 1.6f, 6f);
                float W = Math.max(90f, L / E);
                L = Math.max(L, 1.6f * W);
                E = L / W;
                float Hd = clamp(0.034f * W * (float) Math.exp(0.3 * gaussian(h, 7)), 2f, 25f);
                flow(R, kind, dSheet, tbS, bed, zs4, x, fl);
                float ux = fl[0], uy = fl[1];   // down-ice, along j and i
                if (ux == 0f && uy == 0f) continue;
                float hl = 0.5f * L / RES, hw = 0.5f * W / RES / 1.08f;   // half-length, half-width (px)
                int r0 = Math.max(gi0, (int) Math.floor(pi - hl - 1)), r1 = Math.min(gi0 + B - 1, (int) Math.ceil(pi + hl + 1));
                int c0 = Math.max(gj0, (int) Math.floor(pj - hl - 1)), c1 = Math.min(gj0 + B - 1, (int) Math.ceil(pj + hl + 1));
                for (int gi = r0; gi <= r1; gi++)
                    for (int gj = c0; gj <= c1; gj++) {
                        float vi = gi + 0.5f - pi, vj = gj + 0.5f - pj;
                        float a = (vj * ux + vi * uy) / hl;           // -1 stoss (up-ice) .. +1 lee
                        if (a <= -1f || a >= 1f) continue;
                        float side = (vj * uy - vi * ux) / (hw * (1f - 0.3f * a));   // narrower towards the lee
                        float a2 = a + 0.2f * (1f - a * a);           // summit a fifth of the way up-ice
                        float q = 1f - a2 * a2 - side * side;
                        if (q <= 0f) continue;
                        float v = Hd * q * (float) Math.sqrt(q);
                        int o = (gi - gi0) * B + gj - gj0;
                        if (v > dep[o]) dep[o] = v;
                    }
            }
    }

    /**
     * Whether pixel x lay under the ice sheet whose climatic margin is the {@code tk} isotherm of the
     * sea-level temperature: the ground is below a perfectly plastic (Nye 1951) ice surface
     * {@code zr + NYE sqrt(d)} hung on the regional ground {@code zr} at signed distance d (m, + inside)
     * from that isotherm, and below {@code zr - NYE sqrt(-d)} outside it, so lobes run out along
     * lowlands and hills near the margin stay ice-free (Benn and Hulton 2010).
     */
    private static boolean underSheet(GlacialSculpt.Recon R, float[] tbS, float[] tbG, float[] zr, int x, float tk) {
        float g = tbG[x];
        if (g < 1e-7f) return R.tb[x] < tk;
        float d = (tk - tbS[x]) / g;
        if (d < -LOBE_MAX) return false;
        float s = d >= 0f ? NYE * (float) Math.sqrt(d) : -NYE * (float) Math.sqrt(-d);
        return R.zs[x] < zr[x] + s;
    }

    /** Unit ice-flow direction at window pixel x into {@code fl} ({along j, along i}), or zero. */
    private static void flow(GlacialSculpt.Recon R, byte[] kind, float[] dSheet, float[] tbS, float[] bed,
                             float[] zs4, int x, float[] fl) {
        final int n = R.n;
        float fx = 0f, fy = 0f;
        byte k = kind[x];
        if (k == SHEET || (k == PRES && R.tb[x] < SHEET_T)) {
            float gx = gradJ(tbS, x, n), gy = gradI(tbS, x, n), g = (float) Math.hypot(gx, gy);
            // distance in from the margin: exact within 2.5 km (well inside every window that sees
            // this pixel), beyond that from the temperature gradient
            float nx = 0f, ny = 0f, d = Math.min(dSheet[x], 2500f);
            if (g > 1e-8f) {
                nx = gx / g;
                ny = gy / g;
                d = Math.max(d, (SHEET_T - R.tb[x]) / g);
            }
            float sn = NYE / (2f * (float) Math.sqrt(Math.max(d, 1000f)));
            fx = sn * nx - gradJ(bed, x, n);
            fy = sn * ny - gradI(bed, x, n);
        } else if ((k == TONGUE || k == TONGUE_ACC) && R.axN != null && (R.cutw[x] < -3f || R.st[x])) {
            int a = R.axN[x];
            fx = -gradJ(zs4, a, n);
            fy = -gradI(zs4, a, n);
        } else if (k != OUT) {
            fx = -gradJ(zs4, x, n);
            fy = -gradI(zs4, x, n);
        }
        float m = (float) Math.hypot(fx, fy);
        if (m < 1e-9f) {
            fl[0] = 0f;
            fl[1] = 0f;
        } else {
            fl[0] = fx / m;
            fl[1] = fy / m;
        }
    }

    // ------------------------------------------------------------------------------------------

    private static float bump(float t) {
        if (t <= -1f || t >= 1f) return 0f;
        float q = 1f - t * t;
        return q * q;
    }

    /** Along-moraine variation: 0 in gaps (~15 %), else 0.6-1.5. */
    private static float along(long seed, int gi, int gj, int salt) {
        float v = vnoise(seed, gi, gj, 10, 0x0A10 + salt);
        return GlacialSculpt.sstep(0.12f, 0.3f, v) * (0.5f + v);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    private static float gradJ(float[] a, int x, int n) {
        int j = x % n;
        int l = j > 0 ? x - 1 : x, r = j < n - 1 ? x + 1 : x;
        return (a[r] - a[l]) / ((r - l) * RES);
    }

    private static float gradI(float[] a, int x, int n) {
        int i = x / n;
        int u = i > 0 ? x - n : x, d = i < n - 1 ? x + n : x;
        return (a[d] - a[u]) / (((d - u) / n) * RES);
    }

    private static float slope(float[] a, int x, int n) {
        return (float) Math.hypot(gradJ(a, x, n), gradI(a, x, n));
    }

    /**
     * Gaussian blur on the grid decimated by 4 (4x4 means; the window origin is a multiple of 4
     * in absolute pixels, so the decimated grid is the same for every window), bilinear back.
     */
    static float[] decGauss(float[] a, int n, float sigmaDec) {
        int m = n / 4;
        float[] d = new float[m * m];
        for (int i = 0; i < m; i++)
            for (int j = 0; j < m; j++) {
                float s = 0f;
                for (int di = 0; di < 4; di++)
                    for (int dj = 0; dj < 4; dj++) s += a[(4 * i + di) * n + 4 * j + dj];
                d[i * m + j] = s / 16f;
            }
        float[] g = GlacialSculpt.gauss(d, m, sigmaDec);
        float[] out = new float[n * n];
        for (int i = 0; i < n; i++) {
            float gy = (i - 1.5f) / 4f;
            int y0 = Math.max(0, Math.min(m - 2, (int) Math.floor(gy)));
            float fy = Math.max(0f, Math.min(1f, gy - y0));
            for (int j = 0; j < n; j++) {
                float gx = (j - 1.5f) / 4f;
                int x0 = Math.max(0, Math.min(m - 2, (int) Math.floor(gx)));
                float fx = Math.max(0f, Math.min(1f, gx - x0));
                out[i * n + j] = (g[y0 * m + x0] * (1 - fx) + g[y0 * m + x0 + 1] * fx) * (1 - fy)
                        + (g[(y0 + 1) * m + x0] * (1 - fx) + g[(y0 + 1) * m + x0 + 1] * fx) * fy;
            }
        }
        return out;
    }

    /** Smooth value noise 0..1 on a lattice of {@code cell} px in absolute native pixels. */
    static float vnoise(long seed, int gi, int gj, int cell, int salt) {
        int li = Math.floorDiv(gi, cell), lj = Math.floorDiv(gj, cell);
        float fy = (gi - li * cell + 0.5f) / cell, fx = (gj - lj * cell + 0.5f) / cell;
        fy = fy * fy * (3 - 2 * fy);
        fx = fx * fx * (3 - 2 * fx);
        float a = unit(hash(seed, li, lj, salt), 0), b = unit(hash(seed, li, lj + 1, salt), 0);
        float c = unit(hash(seed, li + 1, lj, salt), 0), d = unit(hash(seed, li + 1, lj + 1, salt), 0);
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
    }

    static long hash(long seed, int a, int b, int salt) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xC2B2AE3D27D4EB4FL + b * 0x165667B19E3779F9L + salt * 0x27D4EB2F165667C5L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    /** The k-th uniform [0, 1) drawn from a hash. */
    static float unit(long h, int k) {
        long v = h + k * 0x9E3779B97F4A7C15L;
        v ^= v >>> 31;
        v *= 0xBF58476D1CE4E5B9L;
        v ^= v >>> 29;
        return (v >>> 40) / (float) (1L << 24);
    }

    /** A standard normal from two uniforms of a hash (Box-Muller). */
    private static double gaussian(long h, int k) {
        double u1 = Math.max(1e-7, unit(h, k)), u2 = unit(h, k + 1);
        return Math.sqrt(-2 * Math.log(u1)) * Math.cos(2 * Math.PI * u2);
    }
}
