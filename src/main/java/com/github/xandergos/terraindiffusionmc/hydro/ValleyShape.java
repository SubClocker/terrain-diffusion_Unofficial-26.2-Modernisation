package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;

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
    /** How far along its course, in shares of its valley's reach, the nearest limit of that reach (a cell's edge) holds. */
    private static final float LIMIT_SPAN = 0.7f;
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
    /** Channel widths over which a river's channel fades into the sea bed beyond the shore, and how much wider (share) it grows there. */
    private static final float FADE_W = 4f, FLARE = 0.8f;
    /** What a river cuts (m) into the sea bed half way through that. */
    private static final float SEA_CUT = 4f;
    /** Least stretch (m) inland of the shore over which a river comes to cut the land beside it as deep as it may. */
    private static final float CUT_EASE = 100f;
    /** {@link RiverRouter.Reach#kind} of a stream. */
    private static final int STREAM = 3;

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
        for (int k = 0; k < n; k++) cut[k] += ownCut(2f * r.halfWidth[k]);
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

    /** Sets {@code plain}, {@code side} and the banks' reach of every river and stream of a cell (each reach replaced, not changed); {@code laterMouth}: which of those that end in the sea do so in the later form. */
    static void apply(List<RiverRouter.Reach> reaches, RiverRouter.FineGround fg, int ci, int cj, java.util.function.Predicate<RiverRouter.Reach> laterMouth) {
        java.util.ArrayList<RiverRouter.Reach> rivers = new java.util.ArrayList<>();
        for (int idx = 0; idx < reaches.size(); idx++) {
            RiverRouter.Reach r = reaches.get(idx);
            if (r.n < 2 || r.kind == STREAM) continue;
            r = shaped(r, fg, ci, cj, r.mouth && !goesOn(r, reaches), r.mouth && laterMouth.test(r));
            reaches.set(idx, r);
            if (r.kind != RiverRouter.OXBOW && r.halfWidth[r.n / 2] >= 6f) rivers.add(r);
        }
        // the streams, on the ground as the rivers' valleys leave it
        for (int idx = 0; idx < reaches.size(); idx++) {
            RiverRouter.Reach r = reaches.get(idx);
            if (r.n < 2 || r.kind != STREAM) continue;
            if (!rivers.isEmpty() && r.n > 2) r = downSide(r, rivers, reaches, fg);
            reaches.set(idx, shaped(r, fg, ci, cj, r.mouth && !goesOn(r, reaches), r.mouth && laterMouth.test(r)));
        }
    }

    private static RiverRouter.Reach shaped(RiverRouter.Reach r, RiverRouter.FineGround fg, int ci, int cj, boolean sea, boolean later) {
        int n = r.n;
        float[] plain = new float[n], side = new float[n], bank = new float[n], lim = new float[n], fill = new float[n];
        for (int k = 0; k < n; k++) {
            fill[k] = r.discharge == null || r.kind == RiverRouter.OXBOW ? 0f : LongProfile.fill(r.discharge[k]);
            if (r.fill != null) fill[k] = Math.max(fill[k], r.fill[k]);
            // (a small hollow on its way that it has filled, however deep: see RiverRouter.POOL_FILL_M)
            if (r.kind != STREAM && r.kind != RiverRouter.OXBOW && r.halfWidth[k] >= LongProfile.W0 && r.detail[k] > 0f) {
                float deep = r.level[k] - fg.at(r.i[k], r.j[k]);
                if (deep > fill[k] && deep <= RiverRouter.POOL_FILL_M) fill[k] = deep + 1f;
            }
        }
        // the material, every few hundred metres (its contacts are kilometres apart)
        int oi = fg.i0 - fg.fi, oj = fg.j0 - fg.fj;   // where the course's positions are counted from
        float next = -1f, held = 0f;
        for (int k = 0; k < n; k++) {
            if (k == 0 || k == n - 1 || r.along[k] >= next || r.detail[k] <= 0f) {
                held = sideSlope(RockCountry.at(ExactPlaces.of(ExactPlaces.of(oj, r.j[k]) * RES), r.level[k], ExactPlaces.of(ExactPlaces.of(oi, r.i[k]) * RES), 20));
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
        // (where the nearest of its banks changes from one end of a bend to the other, inside it, the valley may not reach
        // further from the one than from the other: it ended there in a wall)
        float[] own = lim.clone();
        for (int k = 0; k < n; k++) {
            if (r.detail[k] <= 0f) continue;
            float span = LIMIT_SPAN * Math.min(r.halfWidth[k] + most[k], own[k]), least = Math.min(own[k], r.halfWidth[k] + 15f);
            for (int o = k - 1; o >= 0 && r.along[k] - r.along[o] <= span; o--) lim[k] = Math.min(lim[k], Math.max(least, own[o]));
            for (int o = k + 1; o < n && r.along[o] - r.along[k] <= span; o++) lim[k] = Math.min(lim[k], Math.max(least, own[o]));
        }
        float[] depth = r.depth, half = r.halfWidth;
        if (sea) {
            depth = shoal(r, fg);
            half = flare(r, fg);
            float shore = r.along[shore(r, fg)];
            for (int k = n - 1; k >= 0 && r.along[k] >= shore; k--) cut[k] = Math.min(cut[k], 2f * SEA_CUT * (1f - offshore(r, k, shore)));
            // (inland it comes to what it may be by and by: at one blow, it left a step across the valley's sides, a few blocks high)
            if (later) for (int k = 0; k < n; k++) if (r.along[k] < shore && r.detail[k] > 0f) cut[k] = inland(cut[k], shore - r.along[k], r.halfWidth[k]);
            if (r.kind == RiverRouter.OUTLET) {
                // (it begins in a lagoon's bed as it ends in the sea's)
                float inner = r.along[inner(r, fg)];
                for (int k = 0; k < n && r.along[k] <= inner; k++) cut[k] = Math.min(cut[k], 2f * SEA_CUT * (1f - inshore(r, k, inner)));
                if (later) for (int k = 0; k < n; k++) if (r.along[k] > inner) cut[k] = inland(cut[k], r.along[k] - inner, r.halfWidth[k]);
            }
        }
        RiverRouter.Reach o = new RiverRouter.Reach(r.i, r.j, r.level, half, depth, most, lim, r.mouth, r.along,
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
    private static float[] shoal(RiverRouter.Reach r, RiverRouter.FineGround fg) {
        int e = r.n - 1;
        float span = Math.min(6f * r.halfWidth[e], 0.3f * r.along[e]);
        if (r.kind == RiverRouter.OXBOW || !(span > 0f)) return r.depth;
        float[] d = r.depth.clone();
        float shore = r.along[shore(r, fg)];
        if (r.kind == RiverRouter.OUTLET) {
            // (from the flat beds of the lagoon and the sea it goes down to its depth within half its width)
            float inner = r.along[inner(r, fg)];
            for (int k = 0; k <= e; k++) {
                float in = Math.max(0f, Math.min(1f, Math.min(shore - r.along[k], r.along[k] - inner) / r.halfWidth[k]));
                d[k] *= (1f - 0.3f * (1f - in)) * (1f - offshore(r, k, shore)) * (1f - inshore(r, k, inner));
            }
            return d;
        }
        for (int k = e; k >= 0 && shore - r.along[k] < span; k--) {
            float u = RiverRouter.smoothstepPublic(Math.max(0f, Math.min(1f, (shore - r.along[k]) / span)));
            d[k] *= (1f - (1f - MOUTH_BAR) * (1f - u) * r.detail[k]) * (1f - offshore(r, k, shore));
        }
        return d;
    }

    /** Whether another reach takes up river r where it ends (a tidal reach laid on to it, a delta's arms). */
    private static boolean goesOn(RiverRouter.Reach r, java.util.List<RiverRouter.Reach> reaches) {
        for (RiverRouter.Reach o : reaches) {
            if (o != r && o.n > 1 && o.mouth && Math.hypot(o.i[0] - r.i[r.n - 1], o.j[0] - r.j[r.n - 1]) < 1.5) return true;
        }
        return false;
    }

    /** The first vertex of a river's last stretch over the sea bed, or its last vertex. */
    private static int shore(RiverRouter.Reach r, RiverRouter.FineGround fg) {
        int k = r.n - 1;
        while (k > 1 && r.detail[k - 1] > 0f && fg.at(r.i[k - 1], r.j[k - 1]) < r.level[k - 1] + 0.05f) k--;
        return k;
    }

    /** Deepest (m) a river of width w cuts the ground by itself. */
    static float ownCut(float w) {
        return Math.min(OWN_MAX, OWN + OWN_W * w);
    }

    /** How far (0 to 1) the channel has faded into the sea bed at vertex k, beyond the shore: all of it over {@link #FADE_W} widths. */
    private static float offshore(RiverRouter.Reach r, int k, float shore) {
        float out = r.along[k] - shore, span = Math.min(r.along[r.n - 1] - shore, FADE_W * 2f * r.halfWidth[r.n - 1]);
        return span > 1f && out > 0f ? RiverRouter.smoothstepPublic(Math.min(1f, out / span)) : 0f;
    }

    /** What a river that may cut the land beside it {@code cut} metres cuts {@code in} metres inland of the shore, where it is {@link #SEA_CUT} twice. */
    private static float inland(float cut, float in, float half) {
        return cut <= 2f * SEA_CUT ? cut : 2f * SEA_CUT + (cut - 2f * SEA_CUT) * RiverRouter.smoothstepPublic(Math.min(1f, in / Math.max(CUT_EASE, half)));
    }

    /** The last vertex of an outlet's first stretch, over the bed of its lagoon. */
    private static int inner(RiverRouter.Reach r, RiverRouter.FineGround fg) {
        int k = 0;
        while (k < r.n - 2 && fg.at(r.i[k + 1], r.j[k + 1]) < r.level[k + 1] + 0.05f) k++;
        return k;
    }

    /** As {@link #offshore}, for the end of an outlet that lies in the lagoon. */
    private static float inshore(RiverRouter.Reach r, int k, float inner) {
        float in = inner - r.along[k], span = Math.min(inner, FADE_W * 2f * r.halfWidth[0]);
        return span > 1f && in > 0f ? RiverRouter.smoothstepPublic(Math.min(1f, in / span)) : 0f;
    }

    /** The channel's half widths, spreading out over the sea bed as it fades into it. */
    private static float[] flare(RiverRouter.Reach r, RiverRouter.FineGround fg) {
        float[] w = r.halfWidth.clone();
        float shore = r.along[shore(r, fg)];
        for (int k = r.n - 1; k >= 0 && r.along[k] > shore; k--) w[k] *= 1f + FLARE * offshore(r, k, shore);
        return w;
    }

    /**
     * A stream on the ground a river's valley leaves it. It was traced on the ground before the
     * river's flood plain and valley sides were cut into it, so where it ran along beside the river
     * it would now stand on a wall over the flood plain. Where it first comes over the edge of the
     * valley it runs down the side and across the flood plain to the river instead; a stream that
     * only ends there is let down to the ground.
     */
    private static RiverRouter.Reach downSide(RiverRouter.Reach r, java.util.List<RiverRouter.Reach> rivers,
                                              java.util.List<RiverRouter.Reach> reaches, RiverRouter.FineGround fg) {
        int n = r.n, over = -1;
        float[] s = new float[n];
        float[] hit = new float[4];
        for (int k = 0; k < n; k++) {
            float g = fg.at(r.i[k], r.j[k]);
            s[k] = valley(rivers, r.i[k], r.j[k], g, hit);
            if (over < 0 && r.detail[k] > 0f && s[k] < Math.min(g, r.level[k]) - 1.5f) over = k;
        }
        if (over < 1) return r;
        // whether the course climbs out of the valley again, or runs along in it standing over its floor
        boolean out = false;
        float low = s[over];
        for (int k = over; k < n; k++) {
            low = Math.min(low, s[k]);
            out |= s[k] > low + 4f;
        }
        float[] lv = r.level.clone();
        if (!out) {
            for (int k = over; k < n && r.detail[k] > 0f; k++) lv[k] = Math.min(lv[k - 1], Math.min(lv[k], Math.max(s[k] - 0.4f, r.junction ? Math.min(lv[n - 1], s[k]) : -1e9f)));
            return LongProfile.with(r, lv);
        }
        if (r.detail[n - 1] <= 0f || tailUsed(r, over, reaches)) return r;
        valley(rivers, r.i[over], r.j[over], fg.at(r.i[over], r.j[over]), hit);
        if (hit[0] < 0f) return r;
        RiverRouter.Reach q = rivers.get((int) hit[0]);
        // to the river a little downstream, a bank's width in from its edge
        float ai = r.i[over], aj = r.j[over], gap = hit[2] * RES;
        float to = Math.min(q.along[q.n - 1], hit[1] + 0.5f * Math.max(0f, gap - q.halfWidth[0]));
        int v = 0;
        while (v + 2 < q.n && q.along[v + 1] < to) v++;
        float t = q.along[v + 1] > q.along[v] ? Math.max(0f, Math.min(1f, (to - q.along[v]) / (q.along[v + 1] - q.along[v]))) : 0f;
        float ci = q.i[v] + t * (q.i[v + 1] - q.i[v]), cj = q.j[v] + t * (q.j[v + 1] - q.j[v]), hw = q.halfWidth[v];
        float l = Math.max(1e-6f, (float) Math.hypot(ai - ci, aj - cj)), in = Math.min(1f, 0.6f * hw / RES / l);
        float bi = ci + (ai - ci) * in, bj = cj + (aj - cj) * in, end = q.level[v] + t * (q.level[v + 1] - q.level[v]);
        int back = over;
        while (back > 0 && r.along[over] - r.along[back] < 40f) back--;
        float hi = ai - r.i[back], hj = aj - r.j[back], hl = Math.max(1e-6f, (float) Math.hypot(hi, hj));
        float len = (float) Math.hypot(bi - ai, bj - aj), mi = ai + hi / hl * 0.35f * len, mj = aj + hj / hl * 0.35f * len;
        int add = Math.max(2, Math.round(len * RES / 12f)), m = over + 1 + add;
        float[] i = java.util.Arrays.copyOf(r.i, m), j = java.util.Arrays.copyOf(r.j, m), al = java.util.Arrays.copyOf(r.along, m);
        lv = java.util.Arrays.copyOf(lv, m);
        for (int k = 1; k <= add; k++) {
            float u = k / (float) add, w = 1f - u;
            int o = over + k;
            i[o] = w * w * ai + 2f * u * w * mi + u * u * bi;
            j[o] = w * w * aj + 2f * u * w * mj + u * u * bj;
            al[o] = al[o - 1] + Math.max(0.5f, (float) Math.hypot(i[o] - i[o - 1], j[o] - j[o - 1]) * RES);
            lv[o] = Math.max(Math.min(end, lv[o - 1]), Math.min(lv[o - 1], valley(rivers, i[o], j[o], fg.at(i[o], j[o]), hit) - 0.4f));
        }
        lv[m - 1] = Math.min(lv[m - 1], end);
        RiverRouter.Reach o = new RiverRouter.Reach(i, j, lv, on(r.halfWidth, over, m), on(r.depth, over, m), on(r.bank, over, m), on(r.reachLimit, over, m),
                false, al, zeros(r.curvature, over, m), zeros(r.braid, over, m), on(r.detail, over, m));
        o.junction = true;
        o.kind = r.kind;
        o.discharge = r.discharge == null ? null : on(r.discharge, over, m);
        o.floor = r.floor == null ? null : on(r.floor, over, m);
        o.fill = r.fill == null ? null : zeros(r.fill, over, m);
        return o;
    }

    /** The first {@code at + 1} values, and the last of them held to length m. */
    private static float[] on(float[] v, int at, int m) {
        float[] o = java.util.Arrays.copyOf(v, m);
        java.util.Arrays.fill(o, at + 1, m, v[at]);
        return o;
    }

    private static float[] zeros(float[] v, int at, int m) {
        float[] o = java.util.Arrays.copyOf(v, m);
        java.util.Arrays.fill(o, Math.min(m, at + 1), m, 0f);
        return o;
    }

    /** Whether another reach begins or ends on reach r beyond vertex {@code from}. */
    private static boolean tailUsed(RiverRouter.Reach r, int from, java.util.List<RiverRouter.Reach> reaches) {
        for (RiverRouter.Reach o : reaches) {
            if (o == r || o.n < 2 || o.kind == RiverRouter.OXBOW) continue;
            for (int e = 0; e < o.n; e += o.n - 1) {
                for (int k = from + 1; k < r.n; k++) {
                    if (o.kind != STREAM && k == r.n - 1) continue;
                    if (Math.hypot(o.i[e] - r.i[k], o.j[e] - r.j[k]) < 0.4) return true;
                }
            }
        }
        return false;
    }

    /**
     * Height (m) of the ground at (i, j), g before, as the valleys of these rivers leave it (as the
     * carver cuts them, less their unevenness); the river it belongs to, the distance along it and
     * the way off (native pixels) in {@code hit}, whose first is -1 where no valley reaches.
     */
    private static float valley(java.util.List<RiverRouter.Reach> rivers, float i, float j, float g, float[] hit) {
        float low = g;
        hit[0] = -1f;
        for (int o = 0; o < rivers.size(); o++) {
            RiverRouter.Reach q = rivers.get(o);
            if (i < q.minI || i > q.maxI || j < q.minJ || j > q.maxJ) continue;
            float best = Float.MAX_VALUE, bt = 0f;
            int at = 0;
            for (int k = 0; k + 1 < q.n; k++) {
                float ai = q.i[k], aj = q.j[k], di = q.i[k + 1] - ai, dj = q.j[k + 1] - aj, l2 = di * di + dj * dj;
                float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((i - ai) * di + (j - aj) * dj) / l2)) : 0f;
                float ei = ai + t * di - i, ej = aj + t * dj - j, d = ei * ei + ej * ej;
                if (d < best) {
                    best = d;
                    bt = t;
                    at = k;
                }
            }
            float d = (float) Math.sqrt(best), hw = mix(q.halfWidth, at, bt), level = mix(q.level, at, bt), h;
            float x = d * RES - hw, zone = Math.max(1f, Math.min(mix(q.bank, at, bt), mix(q.reachLimit, at, bt) - hw));
            if (x >= zone) continue;
            if (x <= 0f) {
                h = Math.min(g, level);
            } else {
                float up = x - mix(q.plain, at, bt), foot = 11f;
                h = level + 1f + (up > 0f ? mix(q.side, at, bt) * (up - foot * (1f - (float) Math.exp(-up / foot))) : 0f);
                h = Math.max(Math.min(g, h), Math.min(g - mix(q.cut, at, bt), level + 1f + RiverRouter.laidBack(mix(q.side, at, bt), x, hw)));
                h += (g - h) * RiverRouter.smoothstepPublic(Math.max(0f, Math.min(1f, (x / zone - 0.7f) / 0.3f)));
            }
            if (h < low || hit[0] < 0f) {
                low = Math.min(low, h);
                hit[0] = o;
                hit[1] = mix(q.along, at, bt);
                hit[2] = d;
            }
        }
        return low;
    }

    private static float mix(float[] v, int k, float t) {
        return v[k] + t * (v[k + 1] - v[k]);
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
