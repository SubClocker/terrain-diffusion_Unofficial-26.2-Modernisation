package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;

import java.util.List;

/**
 * Sizes the valley a river lies in where its water runs below the ground beside it: how wide a flood
 * plain it keeps beside its banks, how steeply the ground rises beyond, and so how far out the
 * ground is reshaped.
 *
 * <ul>
 *   <li><b>Flood plain.</b> A river floods over a strip much wider than its channel. The ratio of
 *       that strip's width to the bankfull width (Rosgen's (1994) entrenchment ratio) is over 2.2 for
 *       meandering rivers on gentle slopes (his types C and E, under 2 %), 1.4 to 2.2 for moderately
 *       entrenched ones (B, 2 to 4 %) and under 1.4 for steep, confined streams (A and G). The
 *       strip kept here follows the slope of the water by those classes.</li>
 *   <li><b>Valley sides</b> rise at the angle their material holds: gently in clay and silt, more
 *       steeply in sandstone, limestone and crystalline rock. Where the ground beyond climbs faster
 *       than that (a mountain side), the side steepens until it meets it, and only the wall the
 *       river itself has cut is graded back, not the mountain above it.</li>
 *   <li><b>Reach.</b> The banks reach out to where the side meets the ground on the farther of the
 *       two sides, however deep the river lies: a cut of twenty metres is a valley a hundred metres
 *       across and more, not a trench with walls.</li>
 * </ul>
 */
final class ValleyShape {
    private static final float RES = RiverRouter.RES;
    /** Furthest (m) from the channel's edge a valley side runs out. */
    static final float REACH_MAX = 420f;
    /** Slope of the levees a filled flood plain ends in ({@code RiverCarver}). */
    private static final float LEVEE_SLOPE = 0.08f;
    /** Deepest (m) a river cuts the ground beside it below its own cut: {@code OWN + OWN_W} widths, {@code OWN_MAX} at most. */
    private static final float OWN = 4f, OWN_W = 0.25f, OWN_MAX = 20f;
    /** How much (m) the water may fall over the distance a valley's side reaches out ({@link #steepRoom}). */
    private static final float OFF = 8f;
    /** How much steeper than its material holds a side may be made to meet the ground, in steps. */
    private static final float[] STEEPER = {1f, 1.35f, 1.8f, 2.4f};

    /** Depth over a river's mouth bar, as a share of its channel's (Edmonds and Slingerland 2007). */
    private static final float MOUTH_BAR = 0.4f;

    private ValleyShape() {
    }

    /** Half the extra width (channel half widths) of the flood plain a river keeps on each side, by its slope. */
    static float plainShare(float slope) {
        // entrenchment ratio 3 on the flattest rivers, 2.2 at 2 %, 1.4 at 4 %, 1.15 above 8 %
        float er = slope < 0.004f ? 3f : slope < 0.02f ? lerp(3f, 2.2f, (slope - 0.004f) / 0.016f)
                : slope < 0.04f ? lerp(2.2f, 1.4f, (slope - 0.02f) / 0.02f)
                : slope < 0.08f ? lerp(1.4f, 1.15f, (slope - 0.04f) / 0.04f) : 1.15f;
        return er - 1f;
    }

    /** Rise per metre a valley side of this material stands at. */
    static float sideSlope(BiomeClassifier.Province p) {
        return switch (p) {
            case SOFT_SEDIMENT -> 0.26f;
            case SANDSTONE -> 0.5f;
            case LIMESTONE -> 0.6f;
            case GRANITE -> 0.55f;
            case VOLCANIC -> 0.5f;
            default -> 0.36f;
        };
    }

    /**
     * How far (m) beyond the channel's edge each vertex's valley may reach where the water falls
     * steeply: no farther than it falls {@link #OFF} metres over (or its own
     * cut, where that is deeper), so ground beside a torrent is not
     * graded to water far up or down it (each place is graded to the water nearest to it, which on
     * the outside of a corner is one vertex for a long way out); and little at a spring, whose
     * valley opens down from it.
     */
    private static float[] steepRoom(RiverRouter.Reach r, float[] plain, float[] cut, float[] fall) {
        int n = r.n;
        float[] room = new float[n], least = new float[n];
        boolean spring = r.detail[0] > 0f && r.kind != RiverRouter.OXBOW;
        for (int k = 0; k < n; k++) {
            room[k] = plain[k] + Math.max(20f, Math.max(OFF, cut[k]) / Math.max(1e-4f, fall[k]));
            if (spring) room[k] = Math.min(room[k], plain[k] + 15f + 0.7f * r.along[k]);
        }
        for (int k = 0; k < n; k++) {
            least[k] = room[k];
            if (r.detail[k] <= 0f) continue;
            for (int o = k - 1; o >= 0 && r.along[k] - r.along[o] <= 60f; o--) least[k] = Math.min(least[k], room[o]);
            for (int o = k + 1; o < n && r.along[o] - r.along[k] <= 60f; o++) least[k] = Math.min(least[k], room[o]);
            least[k] = Math.min(least[k], 2f * REACH_MAX);
        }
        return smooth(least, r.along, 30f, r.detail);
    }

    /**
     * Deepest (m) the ground beside each vertex may be cut: what the river itself has cut into the
     * ground under its course, and a few metres more by its size. A stream makes its own small
     * valley, never a gorge into the mountain beside it, however high that stands over it.
     */
    private static float[] cutOf(RiverRouter.Reach r, RiverRouter.FineGround fg) {
        int n = r.n;
        float[] own = new float[n], cut = new float[n];
        for (int k = 0; k < n; k++) own[k] = Math.max(0f, fg.at(r.i[k], r.j[k]) - r.level[k]);
        for (int k = 0; k < n; k++) {
            cut[k] = own[k];
            if (r.detail[k] <= 0f) continue;
            for (int o = k - 1; o >= 0 && r.along[k] - r.along[o] <= 60f; o--) cut[k] = Math.max(cut[k], own[o]);
            for (int o = k + 1; o < n && r.along[o] - r.along[k] <= 60f; o++) cut[k] = Math.max(cut[k], own[o]);
        }
        cut = smooth(cut, r.along, 60f, r.detail);
        for (int k = 0; k < n; k++) cut[k] += Math.min(OWN_MAX, OWN + OWN_W * 2f * r.halfWidth[k]);
        return cut;
    }

    /** The water's fall (m/m) by each vertex, over some 120 m; on a corridor the ground's across the cell's edge. */
    private static float[] fallOf(RiverRouter.Reach r, RiverRouter.FineGround fg) {
        int n = r.n;
        float[] fall = new float[n];
        for (int k = 0; k < n; k++) {
            float half = Math.max(60f, 3f * r.halfWidth[k]);
            int a = k, b = k;
            while (a > 0 && r.along[k] - r.along[a] < half) a--;
            while (b < n - 1 && r.along[b] - r.along[k] < half) b++;
            float len = r.along[b] - r.along[a];
            fall[k] = len > 0f ? Math.abs(r.level[a] - r.level[b]) / len : 0f;
            if (r.detail[k] <= 0f) fall[k] = edgeSlope(r, k, fg, fall[k]);
        }
        return fall;
    }

    /**
     * The fall of the ground straight across the cell's edge where vertex k's corridor crosses it: the
     * slope there as the cell beside sees it too, whose stretch of the river has other levels.
     */
    private static float edgeSlope(RiverRouter.Reach r, int k, RiverRouter.FineGround fg, float otherwise) {
        int e = 0;
        for (int o = 0; o <= k; o++) if (r.detail[o] > 0f) e = r.n - 1;
        float i = r.i[e], j = r.j[e], cell = HydroNetwork.CELL;
        float oi = Math.abs(i - Math.round(i / cell) * cell), oj = Math.abs(j - Math.round(j / cell) * cell);
        if (Math.min(oi, oj) > 1e-2f) return otherwise;
        float a = oi <= oj ? 2f : 0f, b = 2f - a;
        return Math.abs(fg.at(i + a, j + b) - fg.at(i - a, j - b)) / (4f * RES);
    }

    /** Sets {@code plain}, {@code side} and the banks' reach of every river and stream of a cell (each reach replaced, not changed). */
    static void apply(List<RiverRouter.Reach> reaches, RiverRouter.FineGround fg, int ci, int cj) {
        for (int idx = 0; idx < reaches.size(); idx++) {
            RiverRouter.Reach r = reaches.get(idx);
            if (r.n < 2) continue;
            reaches.set(idx, shaped(r, fg, ci, cj));
        }
    }

    private static RiverRouter.Reach shaped(RiverRouter.Reach r, RiverRouter.FineGround fg, int ci, int cj) {
        int n = r.n;
        float[] plain = new float[n], side = new float[n], bank = new float[n], lim = new float[n], fill = new float[n];
        for (int k = 0; k < n; k++) {
            fill[k] = r.discharge == null || r.kind == RiverRouter.OXBOW ? 0f : LongProfile.fill(r.discharge[k]);
            if (r.fill != null) fill[k] = Math.max(fill[k], r.fill[k]);
        }
        // the material, every few hundred metres (its contacts are kilometres apart)
        float next = -1f, held = 0f;
        for (int k = 0; k < n; k++) {
            if (k == 0 || k == n - 1 || r.along[k] >= next || r.detail[k] <= 0f) {
                held = sideSlope(BiomeClassifier.province(r.j[k] * RES, r.i[k] * RES));
                next = r.along[k] + 200f;
            }
            side[k] = held;
        }
        side = smooth(side, r.along, 150f, r.detail);
        for (int k = 0; k < n; k++) {
            float hw = r.halfWidth[k];
            // the slope over ten widths; on a crossing's corridor one figure, which the cell beside takes too
            float share = plainShare(0.004f);
            if (r.detail[k] > 0f && r.kind != RiverRouter.OXBOW) {
                float half = Math.max(150f, 10f * hw);
                int a = k, b = k;
                while (a > 0 && r.along[k] - r.along[a - 1] <= half) a--;
                while (b < n - 1 && r.along[b + 1] - r.along[k] <= half) b++;
                float len = r.along[b] - r.along[a];
                share += (plainShare(len > 0f ? Math.max(0f, r.level[a] - r.level[b]) / len : 0f) - share) * r.detail[k];
            }
            plain[k] = share * hw;
        }
        plain = smooth(plain, r.along, 100f, r.detail);
        float[] cut = cutOf(r, fg), fall = fallOf(r, fg);
        for (int k = 0; k < n; k++) {
            if (r.floor != null) plain[k] = Math.max(plain[k], r.floor[k]);
            bank[k] = reachOut(r, k, plain[k], side, fill[k] > 1f, fg, cut[k]);
            // (an oxbow, and the flat ground by a river, still have a bank to shape)
            bank[k] = Math.max(bank[k], Math.min(r.halfWidth[k] + 15f, 60f));
        }
        side = smooth(side, r.along, 60f, r.detail);
        // the widest within a width or so, then eased, so a valley opens and closes gently
        float[] most = bank.clone();
        for (int k = 0; k < n; k++) {
            float span = Math.max(60f, 2f * r.halfWidth[k]);
            for (int o = k - 1; o >= 0 && r.along[k] - r.along[o] <= span; o--) most[k] = Math.max(most[k], bank[o]);
            for (int o = k + 1; o < n && r.along[o] - r.along[k] <= span; o++) most[k] = Math.max(most[k], bank[o]);
        }
        most = smooth(most, r.along, 60f, r.detail);
        float[] room = steepRoom(r, plain, cut, fall);
        for (int k = 0; k < n; k++) {
            most[k] = Math.min(r.detail[k] <= 0f ? bank[k] : Math.max(most[k], bank[k]), room[k]);
            lim[k] = limit(r, k, ci, cj);
        }
        RiverRouter.Reach o = new RiverRouter.Reach(r.i, r.j, r.level, r.halfWidth, r.mouth ? shoal(r) : r.depth, most, lim, r.mouth, r.along,
                r.curvature, r.braid, r.detail);
        o.junction = r.junction;
        o.discharge = r.discharge;
        o.floor = r.floor;
        o.kind = r.kind;
        o.meandered = r.meandered;
        o.oxbowAge = r.oxbowAge;
        o.plain = plain;
        o.side = side;
        o.fill = fill;
        o.cut = cut;
        return o;
    }

    /**
     * The depth of a river's channel where it ends in the sea: over its last three widths it
     * shoals to its mouth bar. The jet of a river slows and drops its load there, and the bar stops
     * growing outwards once the water over it is about 40 % of the channel's depth (Edmonds &
     * Slingerland 2007). Without it the channel ended in the sea floor as a pit with a round end.
     */
    private static float[] shoal(RiverRouter.Reach r) {
        int e = r.n - 1;
        float span = Math.min(6f * r.halfWidth[e], 0.3f * r.along[e]);
        if (r.kind == RiverRouter.OXBOW || !(span > 0f)) return r.depth;
        float[] d = r.depth.clone();
        for (int k = e; k >= 0 && r.along[e] - r.along[k] < span; k--) {
            float u = RiverRouter.smoothstepPublic((r.along[e] - r.along[k]) / span);
            d[k] *= 1f - (1f - MOUTH_BAR) * (1f - u) * r.detail[k];
        }
        return d;
    }

    /**
     * How far beyond the channel's edge (m) the valley of vertex k reaches: to where its sides
     * meet the finished ground, on the farther of the two. Raises {@code side[k]} where the ground
     * climbs too fast to be met. The valley graded is the one the river has cut: its sides never lie
     * deeper under the ground than {@code cut} ({@link #cutOf}), and reach no farther than where they would.
     * A mountain side climbing on above a stream has its slope already, and stays as it is.
     */
    private static float reachOut(RiverRouter.Reach r, int k, float plain, float[] side, boolean fills, RiverRouter.FineGround fg,
                                  float cut) {
        int a = Math.max(0, k - 1), b = Math.min(r.n - 1, k + 1);
        // (at an edge the corridor runs straight across: its direction from the vertex inside alone)
        float di = r.i[b] - r.i[a], dj = r.j[b] - r.j[a], l = (float) Math.hypot(di, dj);
        if (l < 1e-6f) return RiverRouter.bankM(r.halfWidth[k]);
        float ni = -dj / l, nj = di / l, hw = r.halfWidth[k], level = r.level[k], step = 15f;
        float far = 0f;
        for (float st : STEEPER) {
            float s = side[k] * st;
            boolean met = true;
            far = 0f;
            for (int e = -1; e <= 1; e += 2) {
                float x = 0f, meet = -1f, last = 0f;
                int clear = 0;
                for (; x <= REACH_MAX; x += step) {
                    float g = fg.at(r.i[k] + e * ni * (hw + x) / RES, r.j[k] + e * nj * (hw + x) / RES);
                    last = g;
                    float hb = level + 1f + 0.015f * Math.min(x, plain) + s * Math.max(0f, x - plain);
                    if (g - hb > cut) {
                        meet = -1f;
                        x = Math.min(REACH_MAX, x + 2f * cut);   // (easing out from its deepest)
                        break;
                    }
                    // (over low ground: out to where the levee of its filled flood plain comes down to it)
                    float lo = level + 2f - LEVEE_SLOPE * Math.max(0f, x - 0.6f * plain);
                    if (g <= hb && (g >= lo || !fills)) {
                        if (meet < 0f) meet = x;
                        if (++clear >= 3) break;
                    } else {
                        clear = 0;
                        meet = -1f;
                    }
                }
                // (only ground it cannot climb to needs a steeper side)
                if (meet < 0f && last > level + 1f) met = false;
                far = Math.max(far, meet < 0f ? Math.min(x, REACH_MAX) : meet);
            }
            if (met || st == STEEPER[STEEPER.length - 1]) {
                side[k] = s;
                break;
            }
        }
        // (the last tenth eases into the ground)
        return 1.15f * far + 15f;
    }

    /**
     * Furthest (m) from vertex k the ground may be changed. A cell carves only its own rivers,
     * so a river must not reach over the edge, but where it crosses it: there both cells carve the same
     * straight corridor, and a point on the edge is carved by the corridor as long as no other
     * part of the course lies nearer to it than the crossing does.
     */
    private static float limit(RiverRouter.Reach r, int k, int ci, int cj) {
        float cell = HydroNetwork.CELL, w = BendShaper.bendWidth(r, k);
        float[] d = {r.i[k] - ci * cell, (ci + 1) * cell - r.i[k], r.j[k] - cj * cell, (cj + 1) * cell - r.j[k]};
        float lim = Float.MAX_VALUE;
        for (int e = 0; e < 4; e++) {
            float y = Math.max(0f, d[e]) * RES, m = Math.max(0f, y - 10f);
            for (int v = 0; v < 2; v++) {
                int c = v == 0 ? 0 : r.n - 1;
                boolean horizontal = e <= 1;
                float at = horizontal ? r.i[c] : r.j[c];
                float edge = e == 0 ? ci * cell : e == 1 ? (ci + 1) * cell : e == 2 ? cj * cell : (cj + 1) * cell;
                if (Math.abs(at - edge) > 1e-2f || r.detail[c] > 0f) continue;
                float off = Math.abs(horizontal ? r.j[k] - r.j[c] : r.i[k] - r.i[c]) * RES;
                float q = r.discharge != null ? r.discharge[c] : 0f;
                float straight = Math.max(20f, (RiverRouter.band(q) - 0.5f) * RiverRouter.SAMPLE_M - 20f);
                // the corridor's own reach: past its straight stretch the course turns on a
                // radius of at least RC widths (BendShaper), so nothing of it comes nearer than this
                float bend = w >= BendShaper.MIN_W ? BendShaper.RC * w : 0f;
                float own = bend > 0f ? 0.85f * ((straight + bend) * (straight + bend) + bend * bend) / (2f * bend) : straight;
                own = Math.max(straight, Math.min(own, 600f));
                if (y >= off) m = Math.max(m, off < 1f ? own : Math.min(own, 0.95f * (y * y + off * off) / (2f * off)));
            }
            lim = Math.min(lim, m);
        }
        return Math.max(0f, lim);
    }

    /** A Gaussian average along the course (sigma m), the corridor's vertices (detail 0) kept. */
    private static float[] smooth(float[] v, float[] al, float sig, float[] detail) {
        int n = v.length;
        float[] o = new float[n];
        for (int k = 0; k < n; k++) {
            if (detail[k] <= 0f) {
                o[k] = v[k];
                continue;
            }
            float sum = 0f, ws = 0f;
            for (int u = k; u >= 0 && al[k] - al[u] <= 2f * sig; u--) {
                float d = (al[k] - al[u]) / sig, e = (float) Math.exp(-0.5f * d * d);
                sum += e * v[u];
                ws += e;
            }
            for (int u = k + 1; u < n && al[u] - al[k] <= 2f * sig; u++) {
                float d = (al[u] - al[k]) / sig, e = (float) Math.exp(-0.5f * d * d);
                sum += e * v[u];
                ws += e;
            }
            o[k] = sum / ws;
        }
        return o;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
