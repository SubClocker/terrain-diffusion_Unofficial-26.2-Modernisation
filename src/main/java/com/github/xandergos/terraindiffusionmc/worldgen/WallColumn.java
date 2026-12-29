package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockBeds;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockField;

/**
 * At which heights under one place of a world whose rock has a history the rock has no beds ({@link RockFaces#bedless}): there a
 * steep hillside stands by its joints, without ledges. Where there are beds, the ledges still come from {@link RockFaces} and do
 * not follow them.
 *
 * <p>Never changed once made: any thread may read it.
 */
public final class WallColumn {
    /** Metres from one entry to the next. */
    private static final double STEP = 2.0;
    /** Rock read above and below the asked heights (m): what cliffs may move the ground, and what {@link #EVEN} reaches. */
    private static final double MORE = 60.0;
    /** Layers thinner than this (m) between two halves of the same one may be missed; faces are found to within {@link #FINE} (m). */
    private static final double LEAST = 6.0, FINE = 0.4;
    /** Metres (standard deviation) over which the change from beds to none is evened out. */
    private static final double EVEN = 7.0;

    /** Height (m) of the first entry. */
    private final double foot;
    /** Part of the rock without beds, 0..127; one entry where it is the same all the way. */
    private final byte[] none;

    /** Room it takes (bytes), about. */
    public int bytes() {
        return 56 + none.length;
    }

    private static final ThreadLocal<RockBeds> DESK = ThreadLocal.withInitial(RockBeds::new);

    /** The column at a place (m) for ground between two heights (m). */
    public static WallColumn of(RockField field, double x, double z, double low, double high) {
        return new WallColumn(field, x, z, Math.floor((low - MORE) / STEP) * STEP, high + MORE, DESK.get());
    }

    private WallColumn(RockField field, double x, double z, double from, double to, RockBeds b) {
        field.beds(x, z, from, to, LEAST, FINE, b);
        foot = from + STEP / 2;
        int n = (int) Math.ceil((to - from) / STEP), bare = 0;
        for (int i = 0; i < b.count; i++) if (RockFaces.bedless(b.kind[i])) bare++;
        if (bare == 0 || bare == b.count) {
            none = new byte[]{(byte) (bare == 0 ? 0 : 127)};
            return;
        }
        double[] part = new double[n];
        for (int i = 0; i < b.count; i++) {
            if (!RockFaces.bedless(b.kind[i])) continue;
            double lo = b.from[i], hi = b.to(i);
            for (int q = Math.max(0, (int) ((lo - from) / STEP)); q < n && from + q * STEP < hi; q++) {
                part[q] += Math.max(0, Math.min(hi, from + (q + 1) * STEP) - Math.max(lo, from + q * STEP)) / STEP;
            }
        }
        part = even(part);
        none = new byte[n];
        for (int q = 0; q < n; q++) none[q] = (byte) Math.round(127 * Math.min(1, part[q]));
    }

    /** Evened out by about a normal curve (three running means), the ends by what there is. */
    private static double[] even(double[] a) {
        int n = a.length, r = (int) Math.round(Math.sqrt(EVEN / STEP * (EVEN / STEP) + 0.25) - 0.5);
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

    /** How far (0..1) the rock at height e (m) has no beds. */
    public float bedless(float e) {
        if (none.length == 1) return none[0] / 127f;
        double u = Math.max(0, Math.min(none.length - 1.001, (e - foot) / STEP));
        int q = (int) u;
        float t = (float) (u - q);
        return ((1 - t) * none[q] + t * none[q + 1]) / 127f;
    }
}
