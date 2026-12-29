package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;
import com.github.xandergos.terraindiffusionmc.world.WorldFalls;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Waterfalls (waterfalls version 1, see {@link WorldFalls}): gathers the drop of a short, steep
 * stretch of a river (a knickzone) into one vertical fall with a plunge pool below it.
 *
 * <p>The routed water level of a reach follows the 30 m ground, so a resistant step in the ground
 * becomes a ramp a few hundred metres long. Here a knickzone is a contiguous stretch steeper than
 * 0.05, 1.4 times steeper than the median within 500 m, and 1.6 times steeper than the stretches just above and just below it, carrying at
 * least {@link #Q_MIN} m^3/s (smaller, steeper channels are colluvial: left as they are). Its lip
 * sits at the top of the zone; below it the level is only ever <b>lowered</b>
 * ({@code L' = min(L, lip - H - pool gradient * s)}) until it meets the routed profile again, so
 * no water can stand above the ground beside it, and reach ends, confluences and lakes keep their
 * levels. Two vertices 1.5 m apart at the lip make the carver draw the drop as a straight vertical
 * step across the channel. Falls are kept at least {@link #SPACING_M} m apart, only on straight,
 * fully detailed stretches away from reach ends and confluences, never in soft sediment (rapids).
 *
 * <p>A pure function of the cell's reaches (and so of the world seed) and of world position:
 * the random choices hash the lip's quantised position. Results are cached per cell and version.
 */
public final class Waterfalls {
    /** Least discharge of a fall (m^3/s); 0.5 and more counts as a notable fall in diagnostics. */
    public static final float Q_MIN = 0.3f;
    /** Least steepness of a knickzone, and how much steeper than its surroundings it must be. */
    static final float S_ZONE = 0.05f, CONTRAST = 1.6f;
    /** A zone stands out from the median gradient within BG_M (m) by REL. */
    static final float BG_M = 500f, REL = 1.4f;
    /** Longest knickzone: LEN_W channel widths, at least LEN_M (m). */
    static final float LEN_W = 40f, LEN_M = 800f;
    /** Least distance between two falls in a cell (m). */
    static final float SPACING_M = 1000f;
    /** Highest single drop (m); the rest of the zone stays a cascade below the fall. */
    static final float H_MAX_M = 60f;
    private static final float RES = RiverRouter.RES;
    /** Half the horizontal length of the drop at a lip, native pixels (0.75 m). */
    private static final float LIP_EPS = 0.05f;

    private Waterfalls() {
    }

    /** A fall made in a cell (diagnostics): native position, height and discharge. */
    public static final class Fall {
        public final float i, j, height, discharge, zoneDrop, zoneLength;
        public final int reach;

        Fall(float i, float j, float height, float discharge, float zoneDrop, float zoneLength, int reach) {
            this.i = i;
            this.j = j;
            this.height = height;
            this.discharge = discharge;
            this.zoneDrop = zoneDrop;
            this.zoneLength = zoneLength;
            this.reach = reach;
        }
    }

    private record Shaped(RiverRouter.CellRivers src, int version, int scale, RiverRouter.CellRivers shaped, List<Fall> falls) {
    }

    /** Bounded, thread-safe LRU keyed by cell; an entry is valid for one source cell and version. */
    private static final Map<Long, Shaped> CACHE = com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches.kept(new LinkedHashMap<Long, Shaped>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Shaped> e) {
            return size() > 256;
        }
    });

    /** The cell's reaches with their waterfalls (the cell itself when the world has none). */
    public static RiverRouter.CellRivers shape(RiverRouter.CellRivers cr) {
        if (!WorldFalls.falls() || cr.reaches.isEmpty()) return cr;
        return entry(cr).shaped;
    }

    /** The falls made in a cell (diagnostics; empty when the world has none). */
    public static List<Fall> falls(RiverRouter.CellRivers cr) {
        if (!WorldFalls.falls() || cr.reaches.isEmpty()) return List.of();
        return entry(cr).falls;
    }

    private static Shaped entry(RiverRouter.CellRivers cr) {
        long key = ((long) cr.ci << 32) ^ (cr.cj & 0xffffffffL);
        int v = WorldFalls.version(), scale = WorldScaleManager.getCurrentScale();
        synchronized (CACHE) {
            Shaped e = CACHE.get(key);
            if (e != null && e.src == cr && e.version == v && e.scale == scale) return e;
        }
        int world = com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches.number();
        Shaped e = build(cr, v, scale);
        com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches.put(CACHE, key, e, world);
        return e;
    }

    // ------------------------------------------------------------------

    private record Cand(int reach, int a, int b, float h, float q, float drop, float len, float poolS, boolean layered) {
    }

    private static Shaped build(RiverRouter.CellRivers cr, int version, int scale) {
        checkReachFields();
        float bm = RES / scale;   // metres per block
        List<Cand> kept = kept(cr, bm);
        if (kept.isEmpty()) return new Shaped(cr, version, scale, cr, List.of());
        List<RiverRouter.Reach> rs = cr.reaches;
        List<Fall> falls = new ArrayList<>();
        // one fall per reach at a time, top to bottom (a reach may carry several, 1 km apart)
        List<RiverRouter.Reach> out = new ArrayList<>(rs);
        for (int r = 0; r < rs.size(); r++) {
            List<Cand> mine = new ArrayList<>();
            for (Cand c : kept) if (c.reach == r) mine.add(c);
            if (mine.isEmpty()) continue;
            mine.sort((p, q) -> Integer.compare(q.a, p.a));   // from the bottom up: indices above stay valid
            RiverRouter.Reach x = rs.get(r);
            for (Cand c : mine) {
                RiverRouter.Reach y = applyFall(x, c, bm);
                if (y == null) continue;
                x = y;
                RiverRouter.Reach o = rs.get(r);
                falls.add(new Fall(o.i[c.a], o.j[c.a], c.h, c.q, c.drop, c.len, r));
            }
            out.set(r, x);
        }
        RiverRouter.CellRivers shaped = new RiverRouter.CellRivers(cr.ci, cr.cj, out, cr.lakes, cr.pondRise, cr.info);
        shaped.gorges = cr.gorges;
        shaped.turns = cr.turns;
        return new Shaped(cr, version, scale, shaped, List.copyOf(falls));
    }

    /** The knickzones of a cell that get a fall: the highest first, apart from each other and clear of all other reaches' ends. */
    private static List<Cand> kept(RiverRouter.CellRivers cr, float bm) {
        List<RiverRouter.Reach> rs = cr.reaches;
        // reach ends (sources, confluences, crossings): no lowered stretch may come near them
        float[] ends = new float[rs.size() * 4];
        for (int r = 0; r < rs.size(); r++) {
            RiverRouter.Reach x = rs.get(r);
            ends[4 * r] = x.i[0];
            ends[4 * r + 1] = x.j[0];
            ends[4 * r + 2] = x.i[x.n - 1];
            ends[4 * r + 3] = x.j[x.n - 1];
        }
        List<Cand> cands = new ArrayList<>();
        for (int r = 0; r < rs.size(); r++) findZones(rs.get(r), r, bm, cr.oi, cr.oj, cands);
        // (steep water already gathered into drops and pools gets no fall on top of them)
        if (WorldBrooks.steepWater()) cands.removeIf(c -> SteepWater.drops(rs.get(c.reach), rs.get(c.reach).along[c.a], rs.get(c.reach).along[c.b]));
        // biggest first; keep them apart
        cands.sort((p, q) -> Float.compare(q.h, p.h));
        List<Cand> kept = new ArrayList<>();
        for (Cand c : cands) {
            RiverRouter.Reach x = rs.get(c.reach);
            float li = x.i[c.a], lj = x.j[c.a];
            boolean ok = true;
            for (Cand k : kept) {
                RiverRouter.Reach y = rs.get(k.reach);
                float di = (y.i[k.a] - li) * RES, dj = (y.j[k.a] - lj) * RES;
                if (di * di + dj * dj < SPACING_M * SPACING_M) {
                    ok = false;
                    break;
                }
            }
            if (!ok) continue;
            // the lowered stretch keeps clear of every other reach's ends (confluences stay as routed)
            float clear = 2f * x.halfWidth[c.a] + 60f;
            for (int r = 0; r < rs.size() && ok; r++) {
                if (r == c.reach) continue;
                for (int e = 0; e < 2 && ok; e++) {
                    float ei = ends[4 * r + 2 * e], ej = ends[4 * r + 2 * e + 1];
                    for (int k = c.a; k <= Math.min(x.n - 1, c.b + 1); k++) {
                        float di = (x.i[k] - ei) * RES, dj = (x.j[k] - ej) * RES;
                        if (di * di + dj * dj < clear * clear) {
                            ok = false;
                            break;
                        }
                    }
                }
            }
            if (!ok) continue;
            kept.add(c);
        }
        return kept;
    }

    /** The stretches of a cell's courses, as they are, that get a fall. */
    static List<SteepWater.Stretch> zones(RiverRouter.CellRivers cr, float bm) {
        List<SteepWater.Stretch> out = new ArrayList<>();
        if (WorldFalls.falls()) for (Cand c : kept(cr, bm)) out.add(new SteepWater.Stretch(c.reach, cr.reaches.get(c.reach).along[c.a], cr.reaches.get(c.reach).along[c.b]));
        return out;
    }

    /** Diagnostics: the reach's water level at distance s along it. */
    public static float levelAtPublic(RiverRouter.Reach r, float s) {
        return levelAt(r, s);
    }

    /** Level at distance s along the reach (linear between vertices, clamped). */
    private static float levelAt(RiverRouter.Reach r, float s) {
        if (s <= r.along[0]) return r.level[0];
        if (s >= r.along[r.n - 1]) return r.level[r.n - 1];
        int lo = 0, hi = r.n - 1;
        while (hi - lo > 1) {
            int m = (lo + hi) >>> 1;
            if (r.along[m] <= s) lo = m;
            else hi = m;
        }
        float span = r.along[hi] - r.along[lo];
        float t = span > 0f ? (s - r.along[lo]) / span : 0f;
        return r.level[lo] + t * (r.level[hi] - r.level[lo]);
    }

    private static void findZones(RiverRouter.Reach r, int id, float bm, int oi, int oj, List<Cand> out) {
        if (r.n < 6 || r.discharge == null) return;
        int n = r.n;
        if (!(r.along[n - 1] - r.along[0] > 0f)) return;
        // local gradient over a window of three channel widths each way (at least 30 m)
        float[] S = new float[n];
        for (int k = 0; k < n; k++) {
            float h = Math.max(3f * r.halfWidth[k], 30f);
            float s0 = Math.max(r.along[0], r.along[k] - h), s1 = Math.min(r.along[n - 1], r.along[k] + h);
            S[k] = s1 > s0 ? (levelAt(r, s0) - levelAt(r, s1)) / (s1 - s0) : 0f;
        }
        // steeper than 0.05 and than REL x the median gradient within BG_M (so that on an alpine
        // stream steep all along only its real steps stand out)
        float[] T = new float[n];
        float[] win = new float[n];
        for (int k = 0; k < n; k++) {
            int m = 0;
            for (int q = 0; q < n; q++) if (Math.abs(r.along[q] - r.along[k]) <= BG_M) win[m++] = S[q];
            java.util.Arrays.sort(win, 0, m);
            float med = (m & 1) == 1 ? win[m / 2] : 0.5f * (win[m / 2 - 1] + win[m / 2]);
            T[k] = Math.max(S_ZONE, REL * med);
        }
        int k = 0;
        while (k < n) {
            if (S[k] <= T[k]) {
                k++;
                continue;
            }
            int a = k;
            while (k < n && S[k] > T[k]) k++;
            // the zone runs from the last gentle vertex above to the first gentle one below
            Cand c = zone(r, id, Math.max(a - 1, 0), Math.min(k, n - 1), bm, oi, oj);
            if (c != null) out.add(c);
        }
    }

    private static Cand zone(RiverRouter.Reach r, int id, int a, int b, float bm, int oi, int oj) {
        int n = r.n;
        float q = r.discharge[a];
        // colluvial and debris-track channels (tiny discharge): left as they are
        if (!(q >= Q_MIN)) return null;
        // a zone may start at the reach's first vertex only where that is no crossing from another
        // cell (a lake outlet or a source); never near the reach's end (crossing, confluence, mouth)
        boolean startOk = r.detail[0] >= 0.99f;
        if ((a < 1 && !startOk) || b > n - 3 || b <= a) return null;
        float sa = r.along[a], sb = r.along[b];
        float len = sb - sa, drop = r.level[a] - r.level[b];
        float w = 2f * r.halfWidth[a];
        if (len < 30f || len > Math.max(LEN_W * w, LEN_M) || drop < 2f * bm) return null;
        if ((sa - r.along[0] < 120f && !startOk) || r.along[n - 1] - sb < 120f) return null;
        // contrast only with the stretches just above and below (3 zone lengths, 120 .. 600 m)
        float look = Math.min(600f, Math.max(120f, 3f * len));
        float up0 = Math.max(r.along[0], sa - look), dn1 = Math.min(r.along[n - 1], sb + look);
        float sUp = (levelAt(r, up0) - r.level[a]) / Math.max(1f, sa - up0);
        float sDn = (r.level[b] - levelAt(r, dn1)) / Math.max(1f, dn1 - sb);
        float bg = Math.max(0.002f, Math.max(sUp, sDn));
        float sz = drop / len;
        if (sz < Math.max(S_ZONE, CONTRAST * bg)) return null;
        float lim = 1.5f * Math.max(r.reachLimit[a], r.reachLimit[b]);
        if ((sa - r.along[0] < lim && !startOk) || r.along[n - 1] - sb < lim) return null;
        // fully detailed (never on the straight corridor at a cell edge) and straight around the lip
        float wl = Math.max(w, 20f);
        for (int v = 0; v < n; v++) {
            if (Math.abs(r.along[v] - sa) > Math.max(wl, 35f)) continue;
            if (r.detail[v] < 0.99f) return null;
            if (Math.abs(r.curvature[v]) * wl > 0.12f) return null;
        }
        // soft rock makes rapids, not falls; layered rock keeps a cap rock and a high, clean fall
        BiomeClassifier.Province p = RockCountry.at((oj + (double) r.j[a]) * RES, r.level[a], (oi + (double) r.i[a]) * RES);
        if (p == BiomeClassifier.Province.SOFT_SEDIMENT) return null;
        boolean layered = p == BiomeClassifier.Province.SANDSTONE || p == BiomeClassifier.Province.LIMESTONE
                || p == BiomeClassifier.Province.VOLCANIC;
        float u = hash(oi + (double) r.i[a], oj + (double) r.j[a], 0x5f1a);
        float f = layered ? 0.65f + 0.2f * u : 0.5f + 0.2f * u;
        // whole blocks (the carver draws whole blocks anyway); at least three
        float h = Math.round(Math.min(f * drop, H_MAX_M) / bm) * bm;
        if (h < 3f * bm) return null;
        float poolS = Math.min(0.1f * sz, 0.5f * bg);
        return new Cand(id, a, b, h, q, drop, len, poolS, layered);
    }

    /** The reach with a fall at vertex c.a: lowered below the lip until it meets the routed level. */
    private static RiverRouter.Reach applyFall(RiverRouter.Reach r, Cand c, float bm) {
        int a = c.a;
        float sa = r.along[a], top = r.level[a];
        float segLen = (float) Math.hypot(r.i[a + 1] - r.i[a], r.j[a + 1] - r.j[a]);
        if (segLen <= 2f * LIP_EPS) return null;
        float frac = LIP_EPS / segLen;
        RiverRouter.Reach x = insertVertex(r, a, frac);   // vertex a + 1 is the foot of the fall
        int n = x.n;
        float[] lv = x.level, dp = x.depth, hw = x.halfWidth;
        float foot = top - c.h;
        int rejoin = -1;
        for (int k = a + 1; k < n; k++) {
            float t = foot - c.poolS * (x.along[k] - x.along[a + 1]);
            if (t >= lv[k]) {
                rejoin = k;
                break;
            }
            lv[k] = t;
        }
        if (rejoin < 0 || rejoin > n - 2) return null;   // never reaches the end lowered
        // plunge pool: deeper with height and discharge, a little wider, easing out over 4 widths
        float q = c.q;
        float poolDepth = clamp(0.3f * c.h + 1f, 2f, 15f) * clamp((float) Math.sqrt(q / 2f), 0.6f, 1.3f);
        float widen = 0.3f + 0.2f * Math.min(1f, q / 5f);
        float poolLen = Math.max(8f * x.halfWidth[a], 20f);
        float s0 = x.along[a + 1];
        for (int k = a + 1; k < n; k++) {
            float d = x.along[k] - s0;
            if (d > poolLen) break;
            float wgt = 1f - d / poolLen;
            dp[k] += poolDepth * wgt;
            // the widening starts half a width below the lip so the pool does not bite the lip
            float ws = clamp(d / Math.max(1f, x.halfWidth[a]), 0f, 1f);
            hw[k] *= 1f + widen * wgt * ws;
        }
        // the gorge the fall has worn back is as wide at its foot as the fall and a few blocks more by
        // its discharge, and opens downstream in a V. Only a hard layer over a softer one, worn away
        // from under it, stands as a wide headwall (an amphitheatre) behind a larger fall
        float beside = bm * (2.5f + Math.min(4f, (float) Math.sqrt(q))), open = 0.6f;
        if (c.layered) {
            beside += 2f * bm * Math.min(4f, (float) Math.sqrt(q));
            open = 0.9f;
        }
        for (int k = a + 1; k < n && beside + open * (x.along[k] - s0) < x.bank[k]; k++) x.bank[k] = beside + open * (x.along[k] - s0);
        return x;
    }

    // ---- reach copy (the one place that copies a Reach; see checkReachFields) ----

    /** Per-vertex arrays of {@link RiverRouter.Reach} this class copies; any other one fails loudly. */
    private static final Set<String> VERTEX_ARRAYS = Set.of("i", "j", "level", "halfWidth", "depth", "bank",
            "reachLimit", "along", "curvature", "braid", "detail", "discharge", "floor", "plain", "side", "cut", "fill", "under");
    private static volatile boolean checked;

    /**
     * Fails if {@link RiverRouter.Reach} has a per-vertex array this class does not copy (a field
     * added by another branch would otherwise be dropped silently on reaches with a fall).
     */
    static void checkReachFields() {
        if (checked) return;
        for (Field f : RiverRouter.Reach.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || !f.getType().isArray()) continue;
            if (!VERTEX_ARRAYS.contains(f.getName())) {
                throw new IllegalStateException("Waterfalls.insertVertex does not copy RiverRouter.Reach." + f.getName()
                        + ": add it there");
            }
        }
        checked = true;
    }

    /** A copy of the reach. */
    static RiverRouter.Reach copy(RiverRouter.Reach r) {
        RiverRouter.Reach x = insertVertex(r, 0, Float.NaN);
        x.meandered = r.meandered;
        x.oxbowAge = r.oxbowAge;
        return x;
    }

    /** A copy of the reach with a vertex inserted between a and a + 1 at fraction t (NaN: without). */
    static RiverRouter.Reach insertVertex(RiverRouter.Reach r, int a, float t) {
        RiverRouter.Reach x = new RiverRouter.Reach(ins(r.i, a, t), ins(r.j, a, t), ins(r.level, a, t),
                ins(r.halfWidth, a, t), ins(r.depth, a, t), ins(r.bank, a, t), ins(r.reachLimit, a, t), r.mouth,
                ins(r.along, a, t), ins(r.curvature, a, t), ins(r.braid, a, t), ins(r.detail, a, t));
        x.junction = r.junction;
        x.discharge = r.discharge == null ? null : ins(r.discharge, a, t);
        x.floor = r.floor == null ? null : ins(r.floor, a, t);
        x.plain = r.plain == null ? null : ins(r.plain, a, t);
        x.side = r.side == null ? null : ins(r.side, a, t);
        x.cut = r.cut == null ? null : ins(r.cut, a, t);
        x.fill = r.fill == null ? null : ins(r.fill, a, t);
        x.under = r.under == null ? null : ins(r.under, a, t);
        x.kind = r.kind;
        return x;
    }

    private static float[] ins(float[] v, int a, float t) {
        if (Float.isNaN(t)) return v.clone();
        float[] o = new float[v.length + 1];
        System.arraycopy(v, 0, o, 0, a + 1);
        o[a + 1] = v[a] + t * (v[a + 1] - v[a]);
        System.arraycopy(v, a + 1, o, a + 2, v.length - a - 1);
        return o;
    }
    // ---- end reach copy ----

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** 0..1 from the quantised position (quarter native pixels). */
    static float hash(double i, double j, int salt) {
        long h = Math.round(i * 4f) * 0x9E3779B97F4A7C15L ^ Math.round(j * 4f) * 0xC2B2AE3D27D4EB4FL ^ salt;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        return (h >>> 40) / (float) (1L << 24);
    }
}
