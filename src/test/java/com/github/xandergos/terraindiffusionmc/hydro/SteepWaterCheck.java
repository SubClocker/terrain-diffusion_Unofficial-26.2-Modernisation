package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.Reach;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCachesCheck;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;
import com.github.xandergos.terraindiffusionmc.world.WorldFalls;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Self-checking test of steep water ({@link SteepWater}) on made-up rivers: it falls in drops of two blocks and more with level pools
 * between them, is only ever lowered, by one drop at most, and has the levels it had at the ends of its reach and beside the steep
 * stretch, its pools end where the land beside them lies low, and a waterfall on the same brook stays. With {@code -Dfault=true} the rivers
 * stay as they were, and it has to find the sills; with {@code -Dhang=true} any bank is taken to hold, and it has to find water pouring over
 * it; with {@code -Deven=true} the land beside it does not know how far each pool lies under the even river; with {@code -Dmeet=true} a
 * stretch with a waterfall is not left out. Run its main, a quarter of a minute.
 */
public final class SteepWaterCheck {
    private static final float RES = 30f;
    private static int wrong;

    private SteepWaterCheck() {
    }

    private static void check(boolean good, String what, Object... a) {
        System.out.println((good ? "ok    " : "WRONG ") + String.format(Locale.ROOT, what, a));
        if (!good) wrong++;
    }

    /** A river running east with points every {@code step} metres; its level by the distance along it. */
    private static Reach river(float length, float step, float width, java.util.function.DoubleUnaryOperator level) {
        int n = Math.round(length / step) + 1;
        float[][] v = new float[12][n];
        for (int k = 0; k < n; k++) {
            float s = Math.min(length, k * step);
            v[0][k] = 40f + 0.4f * (float) Math.sin(s / 400f);
            v[1][k] = 5f + s / RES;
            v[2][k] = (float) level.applyAsDouble(s);
            v[3][k] = 0.5f * width;
            v[4][k] = 2f;
            v[5][k] = 40f;
            v[6][k] = 300f;
            v[7][k] = s;
            v[10][k] = 1f;
        }
        Reach r = new Reach(v[0], v[1], v[2], v[3], v[4], v[5], v[6], false, v[7], v[8], v[9], v[10]);
        r.discharge = v[11];
        Arrays.fill(r.discharge, 100f);
        r.kind = 1;
        return r;
    }

    /**
     * For the check in blocks: the cell (0, 0) with one river of 180 m that falls 131 m over 600 m from its native pixel (100, 100) on, turned by
     * {@code dir} from the east, laid in drops and pools on {@code ground} (null: as if every bank held).
     */
    public static RiverRouter.CellRivers gorge(float dir, int scale, java.util.function.DoubleBinaryOperator ground) {
        Reach r = river(600f, 15f, 180f, s -> 231 - 131 * s / 600);
        for (int k = 0; k < r.n; k++) {
            r.i[k] = 100f + (float) Math.sin(dir) * r.along[k] / RES;
            r.j[k] = 100f + (float) Math.cos(dir) * r.along[k] / RES;
        }
        List<Reach> all = new ArrayList<>(List.of(r));
        SteepWater.lay(all, SteepWater.stretches(all, RES / scale), 0, 0, RES / scale, List.of(r), ground == null ? null : (i, j) -> (float) ground.applyAsDouble(i, j));
        return new RiverRouter.CellRivers(0, 0, all, List.of(), 0f, null);
    }

    private static float at(Reach r, float s) {
        int k = 0;
        while (k + 2 < r.n && r.along[k + 1] <= s) k++;
        float d = r.along[k + 1] - r.along[k];
        return r.level[k] + (d > 0f ? Math.max(0f, Math.min(1f, (s - r.along[k]) / d)) : 0f) * (r.level[k + 1] - r.level[k]);
    }

    /** The block it stands in: the tiles keep whole metres. */
    private static int block(float level, float bm) {
        return (int) Math.floor(Math.floor(level) / bm);
    }

    /** Lays a river's steep water and looks at it block by block; {@code drops}: how many there should be, from and to. */
    private static void look(String name, Reach r, int scale, int from, int to) {
        float bm = RES / scale;
        List<Reach> all = new ArrayList<>(List.of(r));
        List<SteepWater.Stretch> steep = SteepWater.stretches(all, bm);
        if (!Boolean.getBoolean("fault")) SteepWater.lay(all, steep, 1000, -2000, bm, all, null);
        Reach x = all.get(0);
        int sills = 0, drops = 0, high = 0, uneven = 0;
        float up = 0f, down = 0f, end = r.along[r.n - 1], last = Float.NaN, least = 1e9f, most = 0f;
        for (float s = 0.5f * bm; s < end; s += bm) {
            float was = at(r, s), is = at(x, s);
            up = Math.max(up, is - was);
            down = Math.max(down, was - is);
            int d = block(at(x, Math.max(0f, s - bm)), bm) - block(is, bm);
            boolean in = false;
            for (SteepWater.Stretch t : steep) in |= s - bm >= t.a() - bm && s <= t.b();
            if (d < 0) uneven++;
            if (d == 1 && in) sills++;
            if (d < 2) continue;
            drops++;
            high = Math.max(high, d);
            if (!Float.isNaN(last)) {
                least = Math.min(least, s - last);
                most = Math.max(most, s - last);
            }
            last = s;
        }
        float w = 2f * r.halfWidth[0];
        System.out.printf(Locale.ROOT, "      %s: %d drops of up to %d blocks, %.1f to %.1f widths apart%n", name, drops, high, least / w, most / w);
        check(drops >= from && drops <= to, "%s: %d to %d drops (%d)", name, from, to, drops);
        check(sills == 0, "%s: no sills of one block in its steep water (%d)", name, sills);
        check(uneven == 0, "%s: nowhere does its water rise (%d)", name, uneven);
        check(up <= 0.01f, "%s: nowhere higher than it was (%.2f m)", name, up);
        check(high <= SteepWater.MOST_DROP + 1, "%s: no drop over %d blocks (%d)", name, SteepWater.MOST_DROP, high);
        check(down <= (high + 1) * bm, "%s: lowered by one drop at most (%.1f m of %.1f)", name, down, high * bm);
        check(x.level[0] == r.level[0] && x.level[x.n - 1] == r.level[r.n - 1], "%s: the levels of its ends stay", name);
        // (as far apart as the unevenness lets two be; twice that where a drop of one block went in with the next)
        if (drops > 1) check(least >= (SteepWater.LEAST_POOL - 1.01f) * bm && most <= 2f * Math.max(SteepWater.APART * (1f + 2f * SteepWater.UNEVEN) * w, 2f * SteepWater.LEAST_POOL * bm), "%s: pools of a length (%.1f to %.1f widths)", name, least / w, most / w);
        if (drops > 0) banks(name, r, x, steep, bm, end);
        // laid once more, nothing is left to do
        List<Reach> again = new ArrayList<>(all);
        if (steep.isEmpty()) check(x == r, "%s: left as it was", name);
        List<SteepWater.Stretch> more = SteepWater.stretches(again, bm);
        if (!Boolean.getBoolean("fault")) for (SteepWater.Stretch t : more) if (!SteepWater.drops(x, t.a() - 1f, t.b())) check(false, "%s: steep water left over at %.0f m", name, t.a());
    }

    /** The land beside it: at the water it goes by the pool, away from it there is no wall where the water drops, and it climbs to nothing the river was not at before. */
    private static void banks(String name, Reach r, Reach x, List<SteepWater.Stretch> steep, float bm, float end) {
        SteepWater.Sides sides = SteepWater.Sides.of(SteepWater.in(r, x));
        float wall = 0f, over = 0f, off = 0f, across = 0f, last = 0f;
        for (float s = bm; s < end; s += bm) {
            float up = at(x, s - bm), here = at(x, s);
            off = Math.max(off, Math.abs(side(sides, s, 0f, here) - here));
            for (int o = 1; o < 60; o++) {
                float out = o * bm, a = side(sides, s - bm, out, up), b = side(sides, s, out, here);
                // (rock stands beside a drop as far as it is high)
                if (out > (up - here) / SteepWater.ROCK) wall = Math.max(wall, Math.abs(a - b));
                across = Math.max(across, Math.abs(b - side(sides, s, out - bm, here)));
                over = Math.max(over, b - at(r, Math.max(0f, s - 4f * r.halfWidth[0])));
                if (s >= end - bm) last = Math.max(last, b - at(r, s));
            }
        }
        check(off == 0f, "%s: by the water its banks go by the pool (%.2f m)", name, off);
        check(wall <= 3f * bm, "%s: no wall of over 3 blocks beside it but the rock at a drop (%.1f blocks)", name, wall / bm);
        check(across <= 1.1f * bm, "%s: its banks rise from the water by no wall (%.1f blocks)", name, across / bm);
        check(over <= 0.01f, "%s: its banks go by no level but its own (%.2f m)", name, over);
        check(last <= bm, "%s: at its end, where the next cell goes on, they have come down to its level (%.1f blocks over it)", name, last / bm);
    }

    private static float side(SteepWater.Sides sides, float s, float out, float level) {
        return Boolean.getBoolean("walls") ? level : level + (sides.deep(s) - sides.under(s, out));
    }

    /** Land so far under the river's water, but no lower than where that ends. */
    private static float bank(Reach r, float s, float under) {
        return Math.max(at(r, s) - under, at(r, r.along[r.n - 1]));
    }

    /**
     * A river beside which the land lies low over {@code low} m of its way, on one side, right before the drop number {@code drop} that it
     * has where every bank holds (from its end up): no pool may pour out there.
     */
    private static void hanging(String name, Reach r, int drop, float low, float under) {
        float bm = 3.75f, end = r.along[r.n - 1];
        List<Reach> held = new ArrayList<>(List.of(r)), all = new ArrayList<>(held);
        List<SteepWater.Stretch> steep = SteepWater.stretches(all, bm);
        SteepWater.lay(held, steep, 0, 0, bm, List.of(r), null);
        float at = end;
        for (float s = end; s > bm && drop > 0; s -= bm)
            if (at(held.get(0), s - bm) - at(held.get(0), s) > 2f * bm) {
                at = s - bm;
                drop--;
            }
        float from = at - low, to = at;
        java.util.function.Function<Float, Float> bank = s -> bank(r, Math.max(0f, Math.min(end, s)), s >= from && s < to ? under : -6f);
        SteepWater.lay(all, steep, 0, 0, bm, List.of(r), Boolean.getBoolean("hang") ? null : (i, j) -> i > 40f ? bank.apply((j - 5f) * RES + bm) : 1000f);   // (square to a river that winds a little the land lies up to a block off)
        Reach x = all.get(0);
        int pours = 0, was = 0, rises = 0;
        float high = 0f, off = 0f;
        // (away from the water the land goes by the even course, wherever the pools end)
        SteepWater.Sides sides = SteepWater.Sides.of(Boolean.getBoolean("even") ? x : SteepWater.in(r, x));
        for (float s = 0.5f * bm; s < end; s += bm) {
            float up = at(x, Math.max(0f, s - bm)), here = at(x, s);
            if (high > 2f * bm && here >= up - 0.01f) off = Math.max(off, Math.abs(here + sides.deep(s) - at(r, s)));
            if (at(held.get(0), s) > bank.apply(s) + 2f * bm) was++;
            if (here > bank.apply(s) + 2f * bm) pours++;
            if (here > up + 0.01f) rises++;
            high = Math.max(high, up - here);
        }
        check(was > 0, "%s: with banks that hold it would pour over there (%d blocks, %.0f to %.0f m)", name, was, from, to);
        check(pours == 0, "%s: no pool pours over its bank (%d blocks)", name, pours);
        check(rises == 0 && high <= (SteepWater.MOST_DROP + 1) * bm, "%s: its water falls on, by %.0f blocks at most", name, high / bm);
        check(off <= bm, "%s: away from the water the land goes by the even river (%.1f blocks off)", name, off / bm);
    }

    /** A brook that comes down a waterfall and, farther on and in a bend, down a steep stretch that gets none: the fall stays as it is, and only the other falls from pool to pool. */
    private static void falls() {
        int before = WorldFalls.version(), brooks = WorldBrooks.version(), ci = 0;
        WorldFalls.set(WorldFalls.CURRENT);
        WorldBrooks.set(WorldBrooks.CURRENT);
        try {
            float bm = RES / WorldScaleManager.getCurrentScale(), w = Math.max(22f, 5f * bm), high = 10f * bm, len = 3f * w;
            Reach r = river(6000f, 15f, w, s -> 400 - 0.002 * s - high * Math.max(0, Math.min(1, (s - 1500) / len)) - high * Math.max(0, Math.min(1, (s - 4500) / len)));
            for (int k = 0; k < r.n; k++) if (r.along[k] > 4500f - 2f * w && r.along[k] < 4500f + 2f * len) r.curvature[k] = 0.2f / w;
            RiverRouter.CellRivers cell = new RiverRouter.CellRivers(ci, 0, List.of(r), List.of(), 0f, null);
            while (Waterfalls.falls(cell).isEmpty() && ci < 400) cell = new RiverRouter.CellRivers(ci += 8, 0, List.of(r), List.of(), 0f, null);   // (soft rock has none)
            List<SteepWater.Stretch> steep = SteepWater.stretches(cell.reaches, bm), zones = Waterfalls.zones(cell, bm);
            int both = steep.size();
            if (!Boolean.getBoolean("meet")) SteepWater.leaveFalls(steep, cell, bm);
            check(both == 2 && zones.size() == 1 && steep.size() == 1, "a waterfall and other steep water on one brook: %d fall, and of %d steep stretches %d is left to fall from pool to pool", zones.size(), both, steep.size());
            if (zones.isEmpty() || steep.isEmpty()) return;
            List<Reach> all = new ArrayList<>(cell.reaches);
            SteepWater.lay(all, steep, cell.oi, cell.oj, bm, cell.reaches, null);
            RiverRouter.CellRivers laid = new RiverRouter.CellRivers(ci, 0, all, List.of(), 0f, null);
            SteepWater.Stretch zone = zones.get(0), left = steep.get(steep.size() - 1);
            check(!SteepWater.drops(all.get(0), zone.a() - bm, zone.b() + bm) && SteepWater.drops(all.get(0), left.a() - bm, left.b()), "no drop of the steep water lies in the fall's zone (%.0f to %.0f m), but in the other stretch", zone.a(), zone.b());
            List<Waterfalls.Fall> was = Waterfalls.falls(cell), is = Waterfalls.falls(laid);
            check(is.size() == 1 && was.get(0).height == is.get(0).height && was.get(0).i == is.get(0).i && was.get(0).j == is.get(0).j, "the waterfall stays where and as high as it was, and no other is laid over the pools (%d)", is.size());
            // block by block down the brook as the tiles get it, with its fall and its pools
            Reach only = Waterfalls.shape(cell).reaches.get(0), with = Waterfalls.shape(laid).reaches.get(0);
            int rises = 0, others = 0, steps = 0;
            for (float s = bm; s < r.along[r.n - 1]; s += bm) {
                float up = at(with, s - bm), here = at(with, s);
                if (here > up + 0.01f) rises++;
                if ((s < left.a() || s > left.b()) && Math.abs(here - at(only, s)) > 0.01f) others++;
                // (the fall itself drops at the zone's upper end)
                if ((Math.abs(s - zone.b()) < 2f * bm || s < zone.a() && s > zone.a() - 3f * bm) && up - here > bm) steps++;
            }
            check(rises == 0, "its water falls all the way (%d rises)", rises);
            check(steps == 0, "with no step at the ends of the fall's zone (%d)", steps);
            check(others == 0, "and is what it was everywhere but in the other stretch (%d blocks)", others);
        } finally {
            WorldFalls.set(before);
            WorldBrooks.set(brooks);
        }
    }

    public static void main(String[] args) throws Exception {
        WorldCachesCheck.game();
        // the gorge of the user's world: 131 m over 600 m, 180 m wide; a river of 65 m, 111 m over 960 m; a brook of 22 m on a mountain
        look("gorge", river(600f, 60f, 180f, s -> 131 - 131 * s / 600), 8, 3, 3);
        look("river", river(4000f, 30f, 65f, s -> 300 - (s < 1000 ? 0.002 * s : s < 1960 ? 2 + 0.1156 * (s - 1000) : 113 + 0.002 * (s - 1960))), 8, 8, 13);
        look("mountain brook", river(852f, 6f, 22f, s -> 457 - 0.536 * s), 8, 20, 32);
        look("one step", river(3000f, 30f, 60f, s -> 100 - 0.001 * s - 9 / (1 + Math.exp(-(s - 1500) / 12))), 8, 1, 1);
        look("gentle river", river(6000f, 30f, 60f, s -> 200 - 0.02 * s), 8, 0, 0);
        look("narrow brook", river(900f, 6f, 6f, s -> 300 - 0.3 * s), 8, 0, 0);
        // the same water where a block is larger: judged in blocks
        look("gorge, scale 4", river(600f, 60f, 180f, s -> 131 - 131 * s / 600), 4, 2, 3);
        look("gorge, scale 2", river(600f, 60f, 180f, s -> 131 - 131 * s / 600), 2, 2, 3);
        look("river, scale 4", river(4000f, 30f, 65f, s -> 300 - (s < 1000 ? 0.002 * s : s < 1960 ? 2 + 0.1156 * (s - 1000) : 113 + 0.002 * (s - 1960))), 4, 5, 8);
        // where the land beside it lies low, as at the end of a gorge by the sea: the pool ends before it
        hanging("a gorge that opens", river(600f, 60f, 180f, s -> 131 - 131 * s / 600), 1, 80f, 60f);
        hanging("low land by the middle of a gorge", river(600f, 60f, 180f, s -> 131 - 131 * s / 600), 2, 60f, 40f);
        hanging("low land by a steep river", river(4000f, 30f, 65f, s -> 300 - (s < 1000 ? 0.002 * s : s < 1960 ? 2 + 0.1156 * (s - 1000) : 113 + 0.002 * (s - 1960))), 4, 30f, 30f);
        // over the edge of a cell: the upper piece ends at the level the lower one begins with, whatever each makes of it
        List<Reach> up = new ArrayList<>(List.of(river(600f, 30f, 60f, s -> 200 - 0.15 * s))), low = new ArrayList<>(List.of(river(600f, 30f, 60f, s -> 110 - 0.15 * s)));
        SteepWater.lay(up, SteepWater.stretches(up, 3.75f), 0, 0, 3.75f, up, null);
        SteepWater.lay(low, SteepWater.stretches(low, 3.75f), 0, 0, 3.75f, low, null);
        float before = at(up.get(0), 598f), after = at(low.get(0), 2f);
        check(Math.abs(before - 110f) < 0.01f && (after < 110f - 7f || Boolean.getBoolean("fault")), "at a cell's edge the upper pool stands at the edge's level and the drop behind it (%.1f, %.1f m)", before, after);
        // its valley is that of the even course: no value of it changes at a drop
        Reach even = river(600f, 60f, 180f, q -> 131 - 131 * q / 600);
        even.cut = even.along.clone();
        List<Reach> fell = new ArrayList<>(List.of(even));
        SteepWater.lay(fell, SteepWater.stretches(fell, 3.75f), 0, 0, 3.75f, fell, null);
        Reach in = SteepWater.in(even, fell.get(0));
        float jump = 0f;
        for (int k = 0; in != null && k + 1 < in.n; k++) jump = Math.max(jump, Math.abs(in.cut[k + 1] - in.cut[k]) / Math.max(1f, in.along[k + 1] - in.along[k]));
        check(in != null && Arrays.equals(in.level, fell.get(0).level) && jump <= 1.01f, "a river that drops lies in the valley of its even course (%.2f)", jump);
        check(SteepWater.in(river(700f, 60f, 180f, q -> 131 - 131 * q / 700), fell.get(0)) == null, "but not in that of another course");
        // the same every time
        List<Reach> twice = new ArrayList<>(List.of(river(600f, 30f, 60f, s -> 200 - 0.15 * s)));
        SteepWater.lay(twice, SteepWater.stretches(twice, 3.75f), 0, 0, 3.75f, twice, null);
        check(Arrays.equals(up.get(0).level, twice.get(0).level) && Arrays.equals(up.get(0).along, twice.get(0).along), "the same river falls the same way every time");
        falls();
        System.out.println(wrong == 0 ? "ALL GOOD" : wrong + " WRONG");
        System.exit(wrong == 0 ? 0 : 1);
    }
}
