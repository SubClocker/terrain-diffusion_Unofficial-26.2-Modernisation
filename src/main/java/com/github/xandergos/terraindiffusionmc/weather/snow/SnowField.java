package com.github.xandergos.terraindiffusionmc.weather.snow;

import java.util.Arrays;

/**
 * The snow over a small piece of land (a chunk): {@link SnowNode}s interpolated to one point, for a range of heights, in
 * whole millimetres and thousandths, with the rules that turn it into the snow of single columns. Two fields with the same
 * numbers give every column the same snow, so a chunk remembers the field its blocks were last laid by and only what
 * changed since is changed in the world.
 *
 * <p>A column's snow follows from its own lie: which way it faces ({@code sun}, -1 away from the equator .. 1 towards it,
 * full at {@link SnowBand#REF_SLOPE_DEG}), whether trees stand over it, and its {@code rank} 0..1 among the columns around
 * (0: a hollow the wind fills and the melt reaches last, 1: a crest it blows bare). Pure and immutable.
 */
public final class SnowField {
    private static final int KINDS = SnowBand.KINDS, FALLEN = 2 * KINDS + 1, STRIDE = 2 * KINDS + 2, STRIDE_38 = 2 * KINDS + 1;
    /** Lowest band and number of bands. */
    public final int k0, n;
    /**
     * Per band: depth (mm) of the six kinds, cover (1/1000) of the six kinds, snow on the crowns (1/10 mm), and what fell
     * this winter: mm of water plus {@link #WINTER} times a number of 1 to 3 for the winter; 0: not known.
     */
    private final short[] v;

    /** Depth (m) of one snow layer: an eighth of a block, at the size players and trees have. */
    public static final float LAYER_M = 0.125f;
    /** Depth (m) from which snow shows at all (one layer). */
    public static final float SHOWS_M = 0.015f;
    /** How far the depth of single columns lies either side of the mean in the open and under trees. */
    private static final float SPREAD_OPEN = 0.45f, SPREAD_FOREST = 0.25f;
    /** Mean depth (mm) from which even the thinnest columns are a whole block deep. */
    private static final float FULL_MM = 1000f / (1f - SPREAD_OPEN);
    private static final int WINTER = 8000;
    /** Depth (m) of a day-old millimetre of snowfall (125 kg/m3). */
    private static final float FRESH_M = 0.008f;
    /** Snow on the crowns (mm) that shows at all. */
    private static final float CROWN_LEAST_MM = 0.5f;
    /** Snow on the crowns (mm) that hides them wholly. */
    private static final float CROWN_FULL_MM = 3f;

    private SnowField(int k0, int n, short[] v) {
        this.k0 = k0;
        this.n = n;
        this.v = v;
    }

    /**
     * The field at world metres (x, z) for bands {@code lo..hi}, from the pictures of the grid's points around it (null
     * where one is missing: the others count alone).
     *
     * @param w weight of each picture (they need not sum to 1)
     * @return null when no picture covers the bands
     */
    public static SnowField blend(SnowNode.View[] pictures, double[] w, int lo, int hi) {
        int n = hi - lo + 1;
        double[] sum = new double[n * STRIDE];
        double ws = 0, wf = 0, most = 0;
        int winter = 0;
        for (int q = 0; q < pictures.length; q++) {   // points begin the winter a few days apart: the nearest one's counts
            if (pictures[q] == null || w[q] <= most || !pictures[q].has(lo, hi)) continue;
            most = w[q];
            winter = pictures[q].winter();
        }
        for (int q = 0; q < pictures.length; q++) {
            SnowNode.View p = pictures[q];
            if (p == null || w[q] <= 0 || !p.has(lo, hi)) continue;
            ws += w[q];
            for (int k = 0; k < n; k++) {
                int from = (lo - p.k0() + k) * KINDS, to = k * STRIDE;
                for (int c = 0; c < KINDS; c++) {
                    sum[to + c] += w[q] * 1000.0 * p.depth()[from + c];
                    sum[to + KINDS + c] += w[q] * 1000.0 * p.cover()[from + c];
                }
                sum[to + 2 * KINDS] += w[q] * 10.0 * p.crown()[lo - p.k0() + k];
            }
            if (p.winter() != winter) continue;
            wf += w[q];
            for (int k = 0; k < n; k++) {
                float fell = p.fallen()[lo - p.k0() + k];
                sum[k * STRIDE + FALLEN] += fell < 0 ? Double.NaN : w[q] * Math.min(WINTER - 1, fell);
            }
        }
        if (ws <= 1e-9) return null;
        short[] v = new short[sum.length];
        for (int q = 0; q < v.length; q++) v[q] = (short) Math.min(32000, Math.round(sum[q] / ws));
        boolean told = true;
        for (int k = 0; k < n; k++) told &= !Double.isNaN(sum[k * STRIDE + FALLEN]);
        for (int k = 0; k < n; k++) {
            v[k * STRIDE + FALLEN] = !told ? 0 : (short) (WINTER * (1 + Math.floorMod(winter, 3)) + Math.round(sum[k * STRIDE + FALLEN] / wf));
        }
        return new SnowField(lo, n, v);
    }

    /** Half a metre of snow everywhere, three quarters covered. */
    static SnowField flat(int lo, int count) {
        short[] v = new short[count * STRIDE];
        for (int q = 0; q < v.length; q++) v[q] = (short) (q % STRIDE < KINDS ? 500 + q : q % STRIDE < 2 * KINDS ? 750 : q % STRIDE < FALLEN ? 10 : 0);
        return new SnowField(lo, count, v);
    }

    /** The same snow over another range of heights; beyond its own, that of its ends. */
    SnowField over(int lo, int count) {
        if (lo == k0 && count == n) return this;
        short[] o = new short[count * STRIDE];
        for (int k = 0; k < count; k++) {
            System.arraycopy(v, Math.max(0, Math.min(n - 1, lo - k0 + k)) * STRIDE, o, k * STRIDE, STRIDE);
        }
        return new SnowField(lo, count, o);
    }

    /** Whether no snow lies anywhere in it. */
    public boolean empty() {
        for (int q = 0; q < v.length; q++) if (v[q] != 0 && q % STRIDE != FALLEN) return false;
        return true;
    }

    private float at(int band, int slot) {
        return v[band * STRIDE + slot];
    }

    /** Value of a slot at a height, linear between bands. */
    private float at(float altitude, int slot) {
        float f = altitude / SnowNode.BAND_M - k0;
        if (f <= 0 || n == 1) return at(0, slot);
        if (f >= n - 1) return at(n - 1, slot);
        int k = (int) f;
        return at(k, slot) + (at(k + 1, slot) - at(k, slot)) * (f - k);
    }

    private float kind(float altitude, float sun, int slot) {
        float level = at(altitude, slot + SnowBand.LEVEL);
        if (sun == 0f) return level;
        float side = at(altitude, slot + (sun > 0 ? SnowBand.SUNNY : SnowBand.SHADE));
        return level + (side - level) * Math.min(1f, Math.abs(sun));
    }

    /** Mean snow depth (m) of ground at a height, facing {@code sun}, under trees or not. */
    public float depth(float altitude, float sun, boolean trees) {
        return 0.001f * kind(altitude, sun, trees ? SnowBand.FOREST : SnowBand.OPEN);
    }

    /** Share (0..1) of such ground that snow covers. */
    public float cover(float altitude, float sun, boolean trees) {
        return 0.001f * kind(altitude, sun, KINDS + (trees ? SnowBand.FOREST : SnowBand.OPEN));
    }

    /** Snow depth (m) of a single column. */
    public float column(float altitude, float sun, boolean trees, float rank) {
        float d = depth(altitude, sun, trees);
        if (d <= 0f) return 0f;
        return ranked(d, cover(altitude, sun, trees), trees, rank);
    }

    /** Depth (m) of the column of a rank where the mean over covered and bare ground is {@code depth}. */
    static float ranked(float depth, float cover, boolean trees, float rank) {
        if (cover <= 0f || rank >= cover && cover < 0.999f) return 0f;
        float in = Math.min(1f, rank / cover), spread = trees ? SPREAD_FOREST : SPREAD_OPEN;
        return depth / cover * (1f + spread * (1f - 2f * in));
    }

    /** Layers (0..most) of a depth (m). */
    public static int layers(float depth, int most) {
        if (!(depth >= SHOWS_M)) return 0;
        return Math.max(1, Math.min(most, (int) (depth / LAYER_M + 0.5f)));
    }

    /** Whether the crown of a tree at a height carries snow at a column of this rank. */
    public boolean crown(float altitude, float rank) {
        float mm = 0.1f * at(altitude, 2 * KINDS);
        return mm > CROWN_LEAST_MM && mm > rank * CROWN_FULL_MM + 0.3f;
    }

    /**
     * Layers of snow that fell at a height since another field was, whatever thawed meanwhile: of this winter alone when that
     * was an earlier one. In whole layers of a count, so that many small steps add up to the same as a large one; -1: not known.
     */
    public int fell(SnowField since, float altitude) {
        return fell(at(altitude, FALLEN), since.at(altitude, FALLEN));
    }

    private static int fell(float is, float was) {
        if (is < WINTER || was < WINTER) return -1;
        int now = Math.round(is % WINTER * FRESH_M / LAYER_M);
        return (int) (is / WINTER) != (int) (was / WINTER) ? now : Math.max(0, now - Math.round(was % WINTER * FRESH_M / LAYER_M));
    }

    /** Largest difference to a later field, in layers: how far the world's snow is behind. Infinite between unlike ranges. */
    public float differs(SnowField o) {
        if (o == null || o.k0 != k0 || o.n != n) return Float.POSITIVE_INFINITY;
        if (Arrays.equals(v, o.v)) return 0f;
        float most = 0f;
        for (int k = 0; k < n; k++) {
            for (int c = 0; c < KINDS; c++) {
                float a = told(at(k, c)), b = told(o.at(k, c));
                // the last and the first centimetres count for as much as a layer
                most = Math.max(most, Math.abs(a - b) / (1000f * LAYER_M));
                if (a < 1000 * SHOWS_M != b < 1000 * SHOWS_M) most = Math.max(most, 1f);
                most = Math.max(most, Math.abs(at(k, KINDS + c) - o.at(k, KINDS + c)) / 125f);
            }
            // snow may have come and gone meanwhile, and lies on what was built since only when somebody looks
            if (o.at(k, SnowBand.LEVEL) >= 1000 * SHOWS_M && fell(o.at(k, FALLEN), at(k, FALLEN)) > 0) most = Math.max(most, 1f);
            float a = Math.min(35f, at(k, 2 * KINDS)), b = Math.min(35f, o.at(k, 2 * KINDS));
            most = Math.max(most, Math.abs(a - b) / 25f);
        }
        return most;
    }

    /** Depth (mm) as it tells in the world: past the depth at which every column is full, new snow only fills paths. */
    private static float told(float mm) {
        return mm <= FULL_MM ? mm : FULL_MM + (mm - FULL_MM) / 4;
    }

    /** As saved with a chunk. */
    public int[] pack() {
        int[] a = new int[1 + (v.length + 1) / 2];
        a[0] = k0 << 16 | n;
        for (int q = 0; q < v.length; q++) a[1 + q / 2] |= (v[q] & 0xffff) << (q % 2 == 0 ? 0 : 16);
        return a;
    }

    /** A saved field, or null when it does not read. */
    public static SnowField unpack(int[] a) {
        if (a == null || a.length < 2) return null;
        int k0 = a[0] >> 16, n = a[0] & 0xffff;
        if (k0 < SnowNode.K_MIN || n < 1 || k0 + n - 1 > SnowNode.K_MAX) return null;
        // chunks of preview 38 do not say what fell (over a single band both are equally long, and a 0 stands there)
        int stride = a.length == 1 + (n * STRIDE + 1) / 2 ? STRIDE : STRIDE_38;
        if (a.length != 1 + (n * stride + 1) / 2) return null;
        short[] v = new short[n * STRIDE];
        for (int q = 0; q < n * stride; q++) {
            short s = (short) (a[1 + q / 2] >>> (q % 2 == 0 ? 0 : 16));
            if (s < 0) return null;
            v[q / stride * STRIDE + q % stride] = s;
        }
        return new SnowField(k0, n, v);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SnowField f && f.k0 == k0 && f.n == n && Arrays.equals(f.v, v);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * k0 + n) + Arrays.hashCode(v);
    }
}
