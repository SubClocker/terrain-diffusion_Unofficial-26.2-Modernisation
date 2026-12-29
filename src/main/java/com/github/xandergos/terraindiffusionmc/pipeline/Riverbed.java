package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.hydro.RiverHydraulics;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;

/**
 * The bed of a river channel as its flow shapes and sorts it (relief version 7): bend
 * topography, riffles and pools, step-pools, and the size of the bed material. Every quantity
 * is a function of the reach and the position in it, so the bed is the same whichever tile
 * carves it; nothing here moves a channel or its water.
 *
 * <ul>
 *   <li><b>Bend topography</b>, as in pyRiverBed (Li and Garcia 2021) after Beck (1988),
 *       Ikeda, Parker and Sawai (1981) and Johannesson and Parker (1989): the transverse bed
 *       slope is {@code S_T = A H C_lag xi}, with Beck's scour factor
 *       {@code A = 3.8 (1 + beta / 6.96 exp(-6.96 / beta))}, {@code beta = b / H}, and the
 *       curvature phase-lagged downstream by an upstream-only triangular kernel four channel
 *       widths long. The depth grows linearly towards the outer bank, {@code h_c + S_T n}, and
 *       decays exponentially towards the inner bank, {@code h_c exp(-S_T n / H)}, with the
 *       centre-line depth {@code h_c} fixed by conserving the cross-section's area.</li>
 *   <li><b>Riffles and pools</b> in gravel-bed, low-gradient reaches (slope under about 1%):
 *       pools at the (lagged) bends and riffles at the crossings between them; on straight
 *       stretches free pools every five to seven channel widths (Leopold, Wolman and Miller
 *       1964; Keller and Melhorn 1978). Sand-bed reaches keep only the bend pools.</li>
 *   <li><b>Channel type by slope</b> (Montgomery and Buffington 1997): pool-riffle below 1%,
 *       plane-bed 1 to 3%, step-pool 3 to 8%, cascade above. Steps lie
 *       {@code L = 0.31 S^-1.19} metres apart (Chin 1999), between one and four channel widths,
 *       and stand as high as the boulders that build them (about the D84, twice the D50), held
 *       to {@code 0.5 .. 2 S L} (Abrahams, Li and Atkinson 1995).</li>
 *   <li><b>Bed material</b> by the Shields criterion: the D50 at which
 *       {@code tau* = H S / (R D)} ({@code R = 1.65}) is 0.045 at bankfull, the threshold of a
 *       mobile armour (Parker et al. 2007), which fines the bed downstream as the slope falls. {@code H} is the depth
 *       a flood fills the channel to ({@link #floodDepth}), not the depth it is drawn with, which is several times
 *       larger so that a river holds a block of water.
 *       On slopes over about 0.8% the threshold rises as {@code 0.15 S^0.25} (Lamb, Dietrich and
 *       Venditti 2008), and the D50 is held to 1.5 m.
 *       Where that is finer than fine gravel the bed is sand, carried in live bed at a bankfull
 *       Shields number of about one (sand-bed rivers, Parker et al. 2007), and in the backwater
 *       zone of a river's mouth ({@code L_b = H / S}) it fines on to silt and mud
 *       (Nittrouer et al. 2012; Lamb et al. 2012). Pools are finer than riffles and point bars
 *       finer still.</li>
 * </ul>
 */
public final class Riverbed {
    /** Submerged specific gravity of quartz, (rho_s - rho) / rho. */
    static final float R = 1.65f;
    /** Bankfull Shields number of a gravel bed at the threshold of its armour. */
    static final float TAU_GRAVEL = 0.045f;
    /** Channel widths either way over which the grain size of a river is averaged along it. */
    static final float GRADE_W = 1.5f;
    /** Bankfull Shields number of a sand bed in live-bed transport. */
    static final float TAU_SAND = 1.0f;
    /** The finest gravel a gravel bed keeps (m): finer than this, the bed is sand. */
    static final float GRAVEL_MIN = 0.004f;
    /** pyRiverBed's phase lag strength, in channel widths, and its transverse slope corrector. */
    static final float LAG_WIDTHS = 4f, XI = 1f;
    /** The coarsest D50 (m): steeper still, a channel is cut in bedrock and strewn with boulders of about this size. */
    static final float D_MAX = 1.5f;
    /** Pool and riffle depth: {@code 1 +- RP_AMP} times the mean depth. */
    static final float RP_AMP = 0.3f;

    /** Morphological units, stored with the grain size in a bed code. */
    public static final int RUN = 0, POOL = 1, RIFFLE = 2, STEP = 3, BAR = 4, CASCADE = 5,
    /** Bare rock standing in a rapid or at the lip of a fall ({@link Rapids}). */
    ROCK = 6,
    /** Boulders the flow cannot carry off, piled in the fast water of a rapid ({@link Rapids#pile}). */
    BOULDERS = 7;

    private Riverbed() {
    }

    // ------------------------------------------------------------------
    // Bed codes: grain size class (log2 of D50 in mm, rounded) and unit
    // ------------------------------------------------------------------

    /** The bed code of a column: 0 where unknown. */
    static byte code(float d50m, int unit) {
        int psi = Math.round((float) (Math.log(Math.max(1e-6f, d50m) * 1000f) / Math.log(2)));
        int g = Math.max(-9, Math.min(12, psi)) + 10;   // 1 .. 22
        return (byte) ((unit << 5) | g);
    }

    /** Whether a bed code says anything. */
    public static boolean known(int code) {
        return (code & 31) != 0;
    }

    /** The grain size class of a bed code: log2 of the D50 in millimetres (sand 2 mm is 1, a 256 mm boulder 8). */
    public static int psi(int code) {
        return (code & 31) - 10;
    }

    /** The morphological unit of a bed code. */
    public static int unit(int code) {
        return (code >> 5) & 7;
    }

    // ------------------------------------------------------------------
    // Along a reach
    // ------------------------------------------------------------------

    /** What the bed model needs of a reach, per vertex. */
    static final class Profile {
        /** Phase-lagged curvature (1/m), signed as the reach's. */
        final float[] cLag;
        /** Largest lagged bend tightness |C_lag| B within four widths either way. */
        final float[] bendEnv;
        /** Water-surface slope, averaged over ten widths (at least 300 m). */
        final float[] slope;
        /** Reach-scale D50 (m). */
        final float[] d50;
        /** Mean flow depth at bankfull (m), unfloored. */
        final float[] h;
        /** Mean speed of the water (m/s) at the river's mean flow ({@link RiverHydraulics}). */
        final float[] speed;
        /** Free riffle-pool wavelength, in half widths (10 to 14: five to seven widths). */
        final float freeWave;
        final boolean still;

        Profile(int n, float freeWave, boolean still) {
            cLag = new float[n];
            bendEnv = new float[n];
            slope = new float[n];
            d50 = new float[n];
            h = new float[n];
            speed = new float[n];
            this.freeWave = freeWave;
            this.still = still;
        }
    }

    /** The bed profile of a reach; {@code salt} varies the free riffle spacing between rivers. */
    static Profile profile(RiverRouter.Reach r, int salt) {
        int n = r.n;
        float freeWave = 2f * (5f + 2f * ((salt * 0.618034f) % 1f));
        boolean still = r.kind == RiverRouter.OXBOW;
        Profile pr = new Profile(n, freeWave, still);
        float[] al = r.along;
        // phase lag (pyRiverBed planform.phase_lag): C_lag(s) = sum w(xi) C(s - xi), w falling
        // linearly from the node to zero LAG_WIDTHS channel widths upstream; the continuous
        // form of its node kernel, weighted by the nodes' spacing as the vertices here are not
        // evenly spaced. Kept to zero on a crossing's corridor (detail 0), as the curvature is
        for (int k = 0; k < n; k++) {
            float win = LAG_WIDTHS * 2f * r.halfWidth[k];
            float sw = 0f, s = 0f;
            for (int j = k; j >= 0; j--) {
                float xi = al[k] - al[j];
                if (xi >= win && j < k) break;
                float w = win > 0f ? Math.max(0f, 1f - xi / win) : 1f;
                float ds = 0.5f * ((j + 1 < n ? al[j + 1] - al[j] : 0f) + (j > 0 ? al[j] - al[j - 1] : 0f));
                w *= Math.max(1e-3f, ds);
                s += w * r.curvature[j];
                sw += w;
            }
            pr.cLag[k] = (sw > 0f ? s / sw : r.curvature[k]) * r.detail[k];
        }
        for (int k = 0; k < n; k++) {
            float b = 2f * r.halfWidth[k], reach = 4f * b, env = 0f;
            for (int j = k; j >= 0 && al[k] - al[j] <= reach; j--) env = Math.max(env, Math.abs(pr.cLag[j]) * 2f * r.halfWidth[j]);
            for (int j = k + 1; j < n && al[j] - al[k] <= reach; j++) env = Math.max(env, Math.abs(pr.cLag[j]) * 2f * r.halfWidth[j]);
            pr.bendEnv[k] = env;
        }
        // water-surface slope over ten widths (at least 300 m), so the steps of the
        // block-rounded levels and short falls do not set the bed
        for (int k = 0; k < n; k++) {
            float half = Math.max(150f, 10f * r.halfWidth[k]);
            int k0 = k, k1 = k;
            while (k0 > 0 && al[k] - al[k0 - 1] <= half) k0--;
            while (k1 < n - 1 && al[k1 + 1] - al[k] <= half) k1++;
            float len = al[k1] - al[k0];
            pr.slope[k] = still || len <= 0f ? 0f : Math.max(0f, r.level[k0] - r.level[k1]) / len;
        }
        float end = al[n - 1];
        for (int k = 0; k < n; k++) {
            float h = Math.max(0.05f, r.depth[k]);
            pr.h[k] = h;
            float s = pr.slope[k];
            float d;
            if (still) {
                d = 8e-6f;   // an oxbow: still water settles mud
            } else {
                // (on steep slopes the threshold rises, 0.15 S^0.25, Lamb, Dietrich and Venditti
                // 2008; the same 0.045 below a slope of about 0.8%)
                // The depth is the one a flood fills the channel to, not the one drawn: channels are drawn several times too
                // deep, so that they hold a block of water, and their beds would come out as much too coarse
                float flood = floodDepth(r.discharge != null ? r.discharge[k] : r.halfWidth[k] * r.halfWidth[k] / 16f, 2f * r.halfWidth[k], s);
                d = flood * s / (R * Math.max(TAU_GRAVEL, 0.15f * (float) Math.pow(s, 0.25)));
                if (d < GRAVEL_MIN) {
                    // too gentle to hold gravel: a sand bed in live-bed transport
                    d = flood * s / (R * TAU_SAND);
                    d = Math.max(d, 1.25e-4f);
                }
                if (r.mouth) {
                    // the backwater zone of the mouth: the flow slows towards the sea and drops
                    // its sand, leaving silt and mud by the shore
                    float lb = Math.max(300f, Math.min(30000f, flood / Math.max(1e-5f, s)));
                    float f = Math.min(1f, (end - al[k]) / lb);
                    d *= 0.04f + 0.96f * f * f;
                }
                d = Math.min(d, D_MAX);
            }
            pr.d50[k] = d;
            if (!still) {
                // (a reach without its discharge at hand: from its width, w = 8 sqrt Q)
                float q = r.discharge != null ? r.discharge[k] : r.halfWidth[k] * r.halfWidth[k] / 16f;
                pr.speed[k] = RiverHydraulics.meanSpeed(q, 2f * r.halfWidth[k], s, d, r.mouth ? end - al[k] : -1.0, (ExactPlaces.on() ? 6 / 7.0 : 0.667) * r.depth[k]); // (the bed of a metre world is h (1 - u^6))
            }
        }
        if (r.mouth && !still) seaTakesOver(pr, r);
        if (!still) graded(pr.d50, r);
        // Where the course goes on in the next cell (its corridor at the edge, laid alike from both sides) the slope is
        // known on one side only, and the corridor's water stands level: over the stretch the slope is averaged on, the
        // speed eases to what the discharge alone gives, the same from both sides.
        for (int side = 0; side < 2 && !still; side++) {
            int e = side == 0 ? 0 : n - 1;
            if (r.detail[e] > 0f || r.discharge == null || side == 1 && (r.mouth || r.junction)) continue;
            float over = 1.2f * Math.max(150f, 10f * r.halfWidth[e]);
            for (int k = e; k >= 0 && k < n && Math.abs(al[k] - al[e]) < over; k += side == 0 ? 1 : -1) {
                float t = Math.abs(al[k] - al[e]) / over, w = 1f - t * t * (3f - 2f * t);
                if (pr.speed[k] > 0f) pr.speed[k] = (float) (Math.pow(pr.speed[k], 1f - w) * Math.pow(RiverHydraulics.regimeSpeed(r.discharge[k]), w));
            }
        }
        return pr;
    }

    private static final float TIDAL_M = 2f;

    /**
     * Where the sea takes a river's water over: over the last eight widths before the coast, as far as its water stands less
     * than {@link #TIDAL_M} over the sea, the current falls to a quarter; an arm of a delta goes on some way into the sea, where it falls to nothing.
     * Through a lagoon's outlet, no wider at the shore than behind it, the water runs on to within a width of the coast.
     */
    private static void seaTakesOver(Profile pr, RiverRouter.Reach r) {
        int n = r.n, shore = r.kind == com.github.xandergos.terraindiffusionmc.hydro.RiverDelta.ARM
                ? Math.max(0, n - 1 - com.github.xandergos.terraindiffusionmc.hydro.RiverDelta.OUT) : n - 1, low = shore;
        while (low > 0 && r.level[low - 1] <= TIDAL_M) low--;
        float coast = r.along[shore], end = r.along[n - 1], level = coast - r.along[low];
        for (int k = low; k < n; k++) {
            float q = r.discharge != null ? r.discharge[k] : r.halfWidth[k] * r.halfWidth[k] / 16f;
            float way = Math.max(1f, Math.min(level, (r.kind == RiverRouter.OUTLET ? 1f : 8f) * com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.width(q)));
            float t = Math.max(0f, Math.min(1f, (coast - r.along[k]) / way));
            pr.speed[k] *= k > shore ? 0.25f * (end - r.along[k]) / Math.max(1f, end - coast) : 0.25f + 0.75f * t * t * (3f - 2f * t);
        }
    }

    /**
     * Mean depth (m) of a river whose mean discharge is {@code q} at bankfull: the normal depth ({@link RiverHydraulics}) of the
     * discharge a flood brings, 3 times the mean in a large river and up to 12 times in a brook.
     */
    static float floodDepth(float q, float width, float slope) {
        double s = Math.max(slope, 2e-5), most = q * RiverHydraulics.floodRatio(1f, width), w = Math.max(0.5, Math.min(width, 8.0 * Math.sqrt(q)));
        // (the roughness hardly depends on depth and grain: taken at the usual ones)
        double usual = 0.3 * Math.pow(most, 0.4), n = RiverHydraulics.manning(Math.max(2e-4, Math.min(D_MAX, 0.6 * usual * s / (R * TAU_GRAVEL))), s, usual);
        return (float) Math.pow(most * n / (w * Math.sqrt(s)), 0.6);
    }

    /**
     * Grain sizes graded along the river: the mean of their logarithm over {@link #GRADE_W} widths
     * either way (three passes of a running mean, nearly a Gaussian). Bed load is mixed and carried
     * on, so gravel gives way to sand, and sand to silt, over a stretch of river, not at a line across it.
     */
    private static void graded(float[] d50, RiverRouter.Reach r) {
        int n = r.n;
        float[] al = r.along;
        double[] v = new double[n], sum = new double[n + 1], len = new double[n + 1];
        for (int k = 0; k < n; k++) v[k] = Math.log(d50[k]);
        for (int pass = 0; pass < 3; pass++) {
            for (int k = 0; k < n; k++) {
                double ds = Math.max(1e-3, 0.5 * ((k + 1 < n ? al[k + 1] - al[k] : 0f) + (k > 0 ? al[k] - al[k - 1] : 0f)));
                sum[k + 1] = sum[k] + v[k] * ds;
                len[k + 1] = len[k] + ds;
            }
            int a = 0, b = 0;
            double[] o = new double[n];
            for (int k = 0; k < n; k++) {
                // (as far either way as the nearer end lets it, so the values at the ends stay)
                float win = Math.min(GRADE_W * 2f * r.halfWidth[k], Math.min(al[k] - al[0], al[n - 1] - al[k]));
                while (a > 0 && al[a - 1] >= al[k] - win) a--;
                while (a < k && al[a] < al[k] - win) a++;
                while (b + 1 < n && al[b + 1] <= al[k] + win) b++;
                while (b > k && al[b] > al[k] + win) b--;
                b = Math.max(b, k);
                o[k] = (sum[b + 1] - sum[a]) / (len[b + 1] - len[a]);
            }
            v = o;
        }
        for (int k = 0; k < n; k++) d50[k] = (float) Math.exp(v[k]);
    }

    // ------------------------------------------------------------------
    // Across and along the channel
    // ------------------------------------------------------------------

    /** Beck's (1988) scour factor from the half-width to depth ratio. */
    static float scourFactor(float b, float h) {
        float beta = Math.max(0.05f, b / h);
        return 3.8f * (1f + beta / 6.96f * (float) Math.exp(-6.96f / beta));
    }

    /**
     * The flow depth (m) at signed distance {@code n} (m, positive towards the side the
     * curvature's sign calls outer) from the centre line of a channel of half width {@code b}
     * and mean depth {@code h} whose transverse bed slope is {@code st}, by pyRiverBed's
     * {@code compute_bed}. {@code out[1]} gets how far the column is up the point bar (0 to 1).
     *
     * <p>The centre-line depth {@code hc = (4 b h S - S^2 b^2) / (2 b S + 2 h (1 - exp(-S b / h)))}
     * is worked out divided through by {@code S = |st|}, in double precision with
     * {@code expm1}: as written it is 0 / 0 on a straight channel, and in single precision the
     * {@code 2 b S} vanished against {@code 2 h}, so a straight reach (a crossing's corridor, a
     * straight run of a stream) got an infinite depth, and a column at the very edge of a
     * one-block stream {@code infinity * 0}: no depth at all, a dry bar where the water should
     * be. Its limit there is the mean depth, {@code hc = h}.
     */
    static float beckDepth(float n, float b, float h, float st, float[] out) {
        double mag = Math.abs((double) st), x = mag * b / h;
        double e = x > 1e-12 ? -Math.expm1(-x) / x : 1.0;   // (1 - exp(-x)) / x, 1 at x = 0
        float hc = (float) ((4.0 * h - mag * b) / (2.0 * (1.0 + e)));
        float p = st * n;   // positive on the pool side
        float z;
        if (p >= 0f) {
            z = hc + p;
            out[1] = 0f;
        } else {
            z = hc * (float) Math.exp(p / h);
            out[1] = 1f - z / hc;
        }
        out[0] = hc;
        return z;
    }

    /** Montgomery and Buffington (1997): pool-riffle weight, fading out between 0.8 and 1.2% slope. */
    static float poolRiffle(float s) {
        return 1f - RiverRouter.smoothstepPublic(clamp01((s - 0.008f) / 0.004f));
    }

    /** Step-pool weight: in from 2.5 to 3.5%, out to cascade from 7.5 to 8.5%. */
    static float stepPool(float s) {
        return RiverRouter.smoothstepPublic(clamp01((s - 0.025f) / 0.01f)) * (1f - cascade(s));
    }

    /** Cascade weight: steeper than about 8%. */
    static float cascade(float s) {
        return RiverRouter.smoothstepPublic(clamp01((s - 0.075f) / 0.01f));
    }

    /** Chin (1999) step wavelength (m), held between one and four channel widths and at least {@code least}. */
    static float stepLength(float s, float width, float least) {
        float l = 0.31f * (float) Math.pow(Math.max(s, 1e-3f), -1.19);
        l = Math.max(width, Math.min(4f * width, l));
        return Math.max(least, l);
    }

    static float clamp01(float x) {
        return Math.max(0f, Math.min(1f, x));
    }
}
