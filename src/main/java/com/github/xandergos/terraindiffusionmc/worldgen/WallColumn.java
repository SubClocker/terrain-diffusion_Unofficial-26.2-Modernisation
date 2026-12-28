package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockBeds;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockField;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockKind;

/**
 * The beds under one place of a world whose rock has a history, as the shape of a steep hillside needs them: how far the ground
 * moves at each height so that hard beds stand as cliffs and soft ones lie back, how weak the rock is there, how well it stands
 * as a sharp rim, and whether it has beds at all. The way from strength and thickness to the shape is that of
 * {@link RockFaces}; what differs is where the beds come from: it reads those that are laid there as blocks, not a pile that
 * repeats. So a cliff stands in the hard bed one sees.
 *
 * <p>Never changed once made: any thread may read it.
 */
public final class WallColumn {
    /** Metres from one entry to the next. */
    private static final double STEP = 2.0;
    /** Rock read above and below the asked heights (m): what is next to a bed has a say in how far it stands out. */
    private static final double MORE = 230.0;
    /** Layers thinner than this (m) between two halves of the same one may be missed; faces are found to within {@link #FINE} (m). */
    private static final double LEAST = 6.0, FINE = 0.4;
    /** What a bed's own steepness is drawn towards: the logarithm of a rise over run of 1.6, between shale and sandstone (chosen). */
    private static final double MIDDLE = Math.log(1.6);

    /** Height (m) of the first entry. */
    private final float foot;
    private final int n;
    /** Moves of the ground (cm, up), four to an entry: on steep hillsides and on moderate ones, by the beds alone, then with their thin ones. */
    private final short[] move;
    /** How weak the rock is, how good a cap, how far it has no beds, and whether it is a thick sandstone: four to an entry, 0..127. */
    private final byte[] kind;
    /** Rise of the beds along x and z (m/m), two to an entry, in hundredths. */
    private final short[] lean;

    /** Room it takes (bytes), about. */
    public int bytes() {
        return 80 + n * (8 + 4 + 4);
    }

    /** What {@link #of} needs while it works; one per thread. */
    private static final class Desk {
        final RockBeds beds = new RockBeds();
        final Rock rock = new Rock();
    }

    private static final ThreadLocal<Desk> DESK = ThreadLocal.withInitial(Desk::new);

    /** The column at a place (m) for ground between two heights (m). */
    public static WallColumn of(RockField field, double x, double z, double low, double high) {
        return new WallColumn(field, x, z, Math.floor((low - MORE) / STEP) * STEP, high + MORE, DESK.get());
    }

    private WallColumn(RockField field, double x, double z, double from, double to, Desk d) {
        RockBeds b = d.beds;
        field.beds(x, z, from, to, LEAST, FINE, b);
        n = (int) Math.ceil((to - from) / STEP);
        foot = (float) (from + STEP / 2);
        lean = new short[2 * n];
        kind = new byte[4 * n];
        double[] plain = new double[n], thin = new double[n], weak = new double[n], cap = new double[n], none = new double[n];
        for (int i = 0; i < b.count; i++) {
            double lo = b.from[i], hi = b.to(i), up = 1;
            RockKind k = b.kind[i];
            field.at(x, 0.5 * (lo + hi), z, RockField.PLANE, d.rock);
            float gx = 0, gz = 0;
            if (d.rock.layered && Math.abs(d.rock.ny) > 0.05f) {
                gx = -d.rock.nx / d.rock.ny;
                gz = -d.rock.nz / d.rock.ny;
                up = Math.abs(d.rock.ny);
            }
            boolean bare = RockFaces.bedless(k), old = k.group == RockKind.Group.METAMORPHIC;
            double thick = b.thick[i] > 0 ? b.thick[i] : 120, run = 1 / tan(k, thick, b.layer[i]);
            double soft = old ? 0 : k.mass == RockKind.Mass.CLAYEY ? 1 : k.mass == RockKind.Mass.WEAK ? 0.8 : k.mass == RockKind.Mass.FAIR ? 0.25 : 0;
            double rim = !old && k.mass.cohesion >= RockKind.Mass.STRONG.cohesion ? 1 : 0;
            boolean big = k == RockKind.SANDSTONE && b.thick[i] >= RockFaces.THICK;
            int first = Math.max(0, (int) ((lo - from) / STEP)), last = Math.min(n - 1, (int) ((hi - from) / STEP));
            for (int q = first; q <= last; q++) {
                double part = (Math.min(hi, from + (q + 1) * STEP) - Math.max(lo, from + q * STEP)) / STEP;
                if (part <= 0) continue;
                plain[q] += part * run;
                thin[q] += part * run;
                weak[q] += part * soft;
                cap[q] += part * rim;
                none[q] += part * (bare ? 1 : 0);
                if (part >= 0.5) {
                    lean[2 * q] = (short) Math.max(-9999, Math.min(9999, Math.round(100 * gx)));
                    lean[2 * q + 1] = (short) Math.max(-9999, Math.min(9999, Math.round(100 * gz)));
                    if (big) kind[4 * q + 3] = 127;
                }
            }
            if (!bare && b.thick[i] > 0) seams(b.layer[i], thick, run, lo, hi, b.above[i], up, from, thin);
        }
        weak = blur(weak, 14.0);
        cap = blur(cap, 2.0);
        none = blur(none, 7.0);
        for (int q = 0; q < n; q++) {
            kind[4 * q] = (byte) Math.round(127 * Math.min(1, weak[q]));
            kind[4 * q + 1] = (byte) Math.round(127 * Math.min(1, cap[q]));
            kind[4 * q + 2] = (byte) Math.round(127 * Math.min(1, none[q]));
        }
        move = new short[4 * n];
        spend(plain, RockFaces.SANDSTONE_STEEP, 0);
        spend(plain, RockFaces.SANDSTONE_MODERATE, 1);
        spend(thin, RockFaces.SANDSTONE_STEEP, 2);
        spend(thin, RockFaces.SANDSTONE_MODERATE, 3);
    }

    /** Rise over run at which a bed stands: the limit of its rock at its thickness, drawn towards the middle, no two beds alike. */
    private static double tan(RockKind k, double thick, int layer) {
        double t = Math.min(120, thick), odd = Geology.u01(Geology.mix(layer * 0x9E3779B97F4A7C15L + 7002)), least = 0.1 + 0.65 * t / 120;
        return Math.exp(MIDDLE + (least + (1 - least) * odd * Math.sqrt(odd)) * (Math.log(RockFaces.limitGradient(k.mass.cohesion, k.mass.friction, t)) - MIDDLE));
    }

    /**
     * Thin beds of the other kind in a bed, counted from its base so that they run on with it: hard ones make the ledges of
     * shale, soft ones the recesses in the cliffs of hard rock (as in {@link RockFaces}).
     *
     * @param above how far (m, across the bed) its lower end here lies over its base, {@code up} the cosine of its dip
     */
    private static void seams(int layer, double thick, double run, double lo, double hi, double above, double up, double from, double[] thin) {
        boolean weak = 1 / run < 1.6;
        long h = Geology.mix(layer * 0x9E3779B97F4A7C15L + 7001);
        double at = 0, end = above + (hi - lo) * up;
        while (true) {
            h = Geology.mix(h + 1);
            double far = Geology.u01(h);
            at += weak ? 9 + 18.5 * far : 7.5 + 47.5 * far * far;
            h = Geology.mix(h + 2);
            double t = weak ? 4 + 6 * Geology.u01(h) : 2 + 3 * Geology.u01(h);
            if (at + t >= thick || at >= end) return;
            h = Geology.mix(h + 3);
            double other = 1 / run * Math.pow((weak ? 6.0 : 0.7) * run, 0.4 + 0.55 * Geology.u01(h));
            double a = Math.max(lo, lo + (at - above) / up), b = Math.min(hi, lo + (at + t - above) / up);
            if (b > a) {
                for (int q = (int) ((a - from) / STEP); q < thin.length && from + q * STEP < b; q++) {
                    double part = (Math.min(b, from + (q + 1) * STEP) - Math.max(a, from + q * STEP)) / STEP;
                    if (part > 0) thin[q] += part * (1 / other - run);
                }
            }
            at += t;
        }
    }

    /**
     * Gives each metre of rock a share {@code run^contrast} of the hillside's run, as {@link RockFaces} does, but by what lies
     * within some 200 m only: so two columns side by side, which begin and end at other heights, say the same of a bed.
     */
    private void spend(double[] run, double contrast, int o) {
        double[] g = new double[n];
        for (int q = 0; q < n; q++) g[q] = Math.pow(run[q], contrast);
        double[] mean = blur(g, RockFaces.KEEP), at = new double[n];
        double sum = 0;
        for (int q = 0; q < n; q++) {
            double s = g[q] / mean[q] - 1;
            at[q] = STEP * (sum + 0.5 * s);
            sum += s;
        }
        double[] slow = blur(at, 1.5 * RockFaces.KEEP);
        // the even slope at height (entry) + at lies at the height of the entry now: turned round
        // (counted upwards: a steep bed takes little run, so what lies over it comes from lower ground)
        for (int q = 0; q < n; q++) at[q] = q * STEP + at[q] - slow[q];
        int p = 0;
        for (int q = 0; q < n; q++) {
            double y = q * STEP;
            while (p < n - 2 && at[p + 1] < y) p++;
            double t = Math.max(-2, Math.min(3, (y - at[p]) / Math.max(1e-9, at[p + 1] - at[p])));
            move[4 * q + o] = (short) Math.round(100 * Math.max(-300, Math.min(300, (p + t) * STEP - y)));
        }
    }

    /** Evened out by about a normal curve of so many metres (three running means), the ends by what there is. */
    private static double[] blur(double[] a, double sd) {
        int n = a.length, r = (int) Math.round(Math.sqrt(sd / STEP * (sd / STEP) + 0.25) - 0.5);
        if (r <= 0) return a.clone();
        double[] in = a, out = null, sum = new double[n + 1];
        for (int k = 0; k < 3; k++) {
            for (int i = 0; i < n; i++) sum[i + 1] = sum[i] + in[i];
            out = new double[n];
            for (int i = 0; i < n; i++) {
                int lo = Math.max(0, i - r), hi = Math.min(n, i + r + 1);
                out[i] = (sum[hi] - sum[lo]) / (hi - lo);
            }
            in = out;
        }
        return out;
    }

    /** Values of {@link #kind}. */
    public static final int WEAK = 0, CAP = 1, BEDLESS = 2;

    private int entry(double e) {
        return (int) Math.max(0, Math.min(n - 1, Math.floor((e - foot) / STEP + 0.5)));
    }

    /** Rise of the beds (m/m) at height e along a way of dx, dz metres, times that way. */
    public float rise(float e, double dx, double dz) {
        int q = 2 * entry(e);
        return (float) (0.01 * (lean[q] * dx + lean[q + 1] * dz));
    }

    /** One of {@link #WEAK}, {@link #CAP}, {@link #BEDLESS} at height e (0..1). */
    public float kind(int what, float e) {
        double u = Math.max(0, Math.min(n - 1.001, (e - foot) / STEP));
        int q = (int) u;
        float t = (float) (u - q);
        return ((1 - t) * kind[4 * q + what] + t * kind[4 * q + 4 + what]) / 127f;
    }

    /** Whether the rock at height e is a thick sandstone, whose joints stand far apart. */
    public boolean thickSandstone(float e) {
        return kind[4 * entry(e) + 3] != 0;
    }

    /** How far (m, up) the ground at height e moves on a hillside of that gradient, the thin beds showing by {@code thin} (0..1). */
    public float move(float e, float hillside, float thin) {
        double u = Math.max(0, Math.min(n - 1.001, (e - foot) / STEP));
        int q = (int) u;
        float t = (float) (u - q), s = Math.max(0f, Math.min(1f, (hillside - 0.55f) / 0.8f));
        return 0.01f * ((1 - t) * four(4 * q, s, thin) + t * four(4 * q + 4, s, thin));
    }

    private float four(int o, float steep, float thin) {
        return (1f - thin) * (steep * move[o] + (1f - steep) * move[o + 1]) + thin * (steep * move[o + 2] + (1f - steep) * move[o + 3]);
    }
}
