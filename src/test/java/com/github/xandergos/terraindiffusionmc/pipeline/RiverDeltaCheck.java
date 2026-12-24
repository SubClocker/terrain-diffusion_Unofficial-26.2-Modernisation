package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverDelta;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Self-checking test of deltas (run its main; arguments GAMEDIR as for the golden check, and if wanted what to run: names of cases, or of their parts as in "river:ground", "river:8", "river:4", "river:short", "river:metres"). On made-up ground ({@link StandInModels}),
 * at the mouth of a river of over 100 m³/s, once as its coast is, once ruled by the river, once by the waves and once by the tide, the first two on flat land too:
 * <ul>
 *   <li>all mouths together carry what the river brings;</li>
 *   <li>the ground and the arms are the same to the last bit whichever window is asked for, in whatever order, and also when
 *       the delta was grown ahead of time;</li>
 *   <li>the new land is low, and beaches lie where the waves rule and not where the river does;</li>
 *   <li>in the finished tiles at scale 8 and 4 every river column holds water, a block border between two tiles has the same
 *       water on both sides, and at sea level the water right beside the bank is one block deep;</li>
 *   <li>the blocks of the ground, the water and the biomes are the same in two windows that overlap, at a silted arm and at the first fork;</li>
 *   <li>in a metre world, where a cell counts its rivers from the corner of a square of cells, every arm lies in the cell it
 *       runs through and holds water in the finished tile;</li>
 *   <li>a river that meets the sea just inside the mouth's cell, with two points of its course there, has its delta as well;</li>
 *   <li>round its first fork the river, its arms and the brooks that join them all run: no still water lies beside a current.</li>
 * </ul>
 */
public final class RiverDeltaCheck {
    /** The cell of the mouth looked at, and the seed its arms grow from (set anew for a run over recorded ground of the models). */
    private static int ci = 127, cj = 39;
    private static long seed = 7L;
    private static int bad;
    private static List<String> only = List.of();
    private static int told;

    /** Whether this part of a case is wanted: "ground", or finished tiles at scale "8" or "4". */
    private static boolean wants(String name, String part) {
        return only.isEmpty() || only.contains(name) || only.contains(name + ":" + part);
    }

    /** A part is through: named with its faults, so that a run that was broken off need not begin again. */
    private static void done(String name, String part) {
        System.out.println("done  " + name + ":" + part + " " + (bad - told) + " failed");
        told = bad;
    }

    private static void say(boolean good, String text, Object... a) {
        if (!good) bad++;
        System.out.println((good ? "ok    " : "FAIL  ") + String.format(Locale.ROOT, text, a));
    }

    /** The deltas of the open world with their sand, waves and tide set by hand (factor, factor, half range in m). */
    static RiverDeltas forced(WorldPipeline p, float sand, float waves, float tide) throws Exception {
        Field source = RiverDeltas.class.getDeclaredField("source");
        source.setAccessible(true);
        RiverDeltas.Source o = (RiverDeltas.Source) source.get(p.deltas());
        if (o instanceof Forced f) o = f.own;
        RiverDeltas d = new RiverDeltas(new Forced(o, sand, waves, tide), p.hydro(), p.rivers(), seed, false);
        Field deltas = WorldPipeline.class.getDeclaredField("deltas");
        deltas.setAccessible(true);
        deltas.set(p, d);
        p.rivers().setDeltas(d);
        Field cache = LocalTerrainProvider.class.getDeclaredField("CACHE");
        cache.setAccessible(true);
        ((Map<?, ?>) cache.get(null)).clear();
        return d;
    }

    private record Forced(RiverDeltas.Source own, float sand, float wave, float half) implements RiverDeltas.Source {
        @Override
        public float[] lowfreq(int li0, int lj0, int li1, int lj1) {
            return own.lowfreq(li0, lj0, li1, lj1);
        }

        @Override
        public float[] waves(double i, double j) {
            float[] e = own.waves(i, j).clone();
            for (int k = 0; k < e.length; k++) e[k] *= wave;
            return e;
        }

        @Override
        public float tide(double i, double j) {
            return half >= 0f ? half : own.tide(i, j);
        }

        @Override
        public float load(float kg) {
            return kg * sand;
        }
    }

    private static long hash(RiverRouter.CellRivers c) {
        long h = 17;
        for (RiverRouter.Reach r : c.reaches)
            for (int k = 0; k < r.n; k++) {
                h = 31 * h + Float.floatToIntBits(r.i[k]);
                h = 31 * h + Float.floatToIntBits(r.j[k]);
                h = 31 * h + Float.floatToIntBits(r.level[k]);
                h = 31 * h + Float.floatToIntBits(r.halfWidth[k]);
            }
        return h;
    }

    private static void one(WorldPipeline p, String name, float sand, float waves, float tide) throws Exception {
        if (!wants(name, "ground") && !wants(name, "8") && !wants(name, "4")) return;
        RiverDeltas all = forced(p, sand, waves, tide);
        RiverDelta d = all.delta(ci, cj);
        if (d == null) {
            say(name.equals("as it is"), "%s: no delta", name);
            done(name, "ground");
            return;
        }
        float sum = 0f;
        int mouths = 0;
        for (RiverRouter.Reach r : d.arms)
            if (r.mouth) {
                sum += r.discharge[r.n - 1];
                mouths++;
            }
        say(Math.abs(sum - d.q) <= 0.02f * d.q, "%s: the river brings %.0f m3/s, its %d mouth(s) carry %.1f", name, d.q, mouths, sum);

        if (wants(name, "ground")) d = ground(p, name, sand, waves, tide, all, d);

        // finished tiles at the mouths and on the plain
        Field scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        for (int s : new int[]{8, 4}) {
            if (!wants(name, "" + s)) continue;
            scale.set(null, s);
            int river = 0, dry = 0, edge = 0, step = 0, seen = 0, bank = 0, wall = 0;
            for (RiverRouter.Reach r : d.arms) {
                if (!r.mouth || seen >= 3) continue;
                seen++;
                int z = Math.floorDiv(Math.round(r.i[r.n - 5] * s), 256) * 256, x = Math.floorDiv(Math.round(r.j[r.n - 5] * s), 256) * 256;
                var l = LocalTerrainProvider.getInstance().fetchHeightmap(z, x, z + 256, x + 256);
                var m = LocalTerrainProvider.getInstance().fetchHeightmap(z, x + 256, z + 256, x + 512);
                for (var t : List.of(l, m)) {
                    if (t.water == null) continue;
                    for (int y = 0; y < 256; y++) for (int c = 0; c < 256; c++) {
                        if (t.water[y][c] == LocalTerrainProvider.HeightmapData.NO_WATER) continue;
                        river++;
                        int deep = HeightConverter.convertToMinecraftHeight(t.water[y][c], s) - HeightConverter.convertToMinecraftHeight(t.heightmap[y][c], s);
                        if (deep <= 0) dry++;
                        if (t.water[y][c] != 0 || y == 0 || c == 0 || y == 255 || c == 255) continue;
                        short none = LocalTerrainProvider.HeightmapData.NO_WATER;
                        if (t.water[y - 1][c] != none && t.water[y + 1][c] != none && t.water[y][c - 1] != none && t.water[y][c + 1] != none) continue;
                        bank++;
                        if (deep > 1) wall++;
                    }
                }
                if (l.water == null || m.water == null) continue;
                for (int y = 0; y < 256; y++) {
                    if (l.water[y][255] == LocalTerrainProvider.HeightmapData.NO_WATER || m.water[y][0] == LocalTerrainProvider.HeightmapData.NO_WATER) continue;
                    edge++;
                    if (HeightConverter.convertToMinecraftHeight(l.water[y][255], s) != HeightConverter.convertToMinecraftHeight(m.water[y][0], s)) step++;
                }
            }
            say(river > 0 && dry == 0 && step == 0, "%s, scale %d: %d river columns at the mouths, %d without water; %d places where water crosses a tile's border, %d with a step", name, s, river, dry, edge, step);
            // (but where the channel runs out over the bed of the sea, which stays as it is)
            say(wall <= 0.01f * bank, "%s, scale %d: %d columns of water at sea level beside the bank, %d deeper than a block", name, s, bank, wall);
            RiverRouter.Reach first = d.arms.get(0);
            stillWater(name, s, Math.round(first.i[0] * s), Math.round(first.j[0] * s));
            if (d.olds.length > 0) {
                int o = d.olds.length / RiverDelta.OLD_NUMBERS / 2 * RiverDelta.OLD_NUMBERS;
                windows(name + ", a silted arm", s, Math.round(d.olds[o] * s), Math.round(d.olds[o + 1] * s));
            }
            windows(name + ", the first fork", s, Math.round(first.i[0] * s), Math.round(first.j[0] * s));
            done(name, "" + s);
        }
        scale.set(null, 8);
    }

    /** The ground in one piece, then in uneven pieces from the other end, of deltas grown afresh. */
    private static RiverDelta ground(WorldPipeline p, String name, float sand, float waves, float tide, RiverDeltas all, RiverDelta d) throws Exception {
        int w = Math.min(560, (int) (d.n * d.px)), i0 = d.oi + ((int) (d.n * d.px) - w) / 2, j0 = d.oj + ((int) (d.n * d.px) - w) / 2;
        float[] whole = p.getFineElevation(i0, j0, i0 + w, j0 + w);
        int a0 = Math.floorDiv(i0, HydroNetwork.CELL), a1 = Math.floorDiv(i0 + w, HydroNetwork.CELL), b0 = Math.floorDiv(j0, HydroNetwork.CELL), b1 = Math.floorDiv(j0 + w, HydroNetwork.CELL);
        List<Long> cells = new ArrayList<>();
        for (int a = a0; a <= a1; a++) for (int b = b0; b <= b1; b++) cells.add(hash(p.rivers().cell(a, b)));
        // (let go of by the router, laid once more, and joined to the delta that is still there)
        for (String f : new String[]{"cache", "beforeMemo"}) {
            Field memo = RiverRouter.class.getDeclaredField(f);
            memo.setAccessible(true);
            ((Map<?, ?>) memo.get(p.rivers())).clear();
        }
        int anew = 0;
        for (int a = a0, k = 0; a <= a1; a++) for (int b = b0; b <= b1; b++, k++) if (cells.get(k) != hash(p.rivers().cell(a, b))) anew++;
        say(anew == 0, "%s: the rivers of %d cells laid once more for the same delta, %d differ", name, cells.size(), anew);
        float[] plain = p.getElevationBeforeDeltas(i0, j0, i0 + w, j0 + w);
        float[] land = all.biomes(w, w, i0, j0, plain);
        RiverDeltas again = forced(p, sand, waves, tide);
        // (this time on the way there, as for a player who flies towards it)
        int early = 0;
        while (again.ahead(i0 + w / 2, j0 - 2 * HydroNetwork.CELL, i0 + w / 2 + 32, j0 - 2 * HydroNetwork.CELL + 32)) early++;
        say(early > 0, "%s: %d delta(s) grown ahead from 2 cells beside it", name, early);
        int k = cells.size(), other = 0, off = 0, before = 0, own = 0;
        float most = 0f;
        for (int a = a1; a >= a0; a--) for (int b = b1; b >= b0; b--) if (cells.get(--k) != hash(p.rivers().cell(a, b))) other++;
        for (int i = w; i > 0; i -= 97)
            for (int j = w; j > 0; j -= 131) {
                int y0 = Math.max(0, i - 97), x0 = Math.max(0, j - 131);
                float[] part = p.getFineElevation(i0 + y0, j0 + x0, i0 + i, j0 + j), was = p.getElevationBeforeDeltas(i0 + y0, j0 + x0, i0 + i, j0 + j);
                for (int y = y0; y < i; y++) for (int x = x0; x < j; x++) {
                    int u = (y - y0) * (j - x0) + x - x0;
                    float v = part[u];
                    boolean older = Float.floatToIntBits(was[u]) != Float.floatToIntBits(plain[y * w + x]);
                    if (older) before++;
                    if (Float.floatToIntBits(v) == Float.floatToIntBits(whole[y * w + x])) continue;
                    off++;
                    if (!older) own++;
                    most = Math.max(most, Math.abs(v - whole[y * w + x]));
                }
            }
        // (where the ground differs before any delta, that is not the deltas' doing: counted and named, no fault here)
        say(own == 0 && other == 0, "%s: grown again and asked in pieces from the other end, %d of %d pixels differ by the deltas, the rivers of %d of %d cells differ; %d pixels differ in all (by %.6f m at most), %d before any delta", name, own, w * w, other, cells.size(), off, most, before);

        int n = 0, high = 0, beach = 0, water = 0;
        float top = 0f;
        for (int x = 0; x < w * w; x++) {
            if (land[x] < 0.99f || land[w * w + x] >= 0.999f) continue;   // (the river's new land alone)
            if (whole[x] < 0f) {
                water++;
                continue;
            }
            n++;
            float over = whole[x] - land[4 * w * w + x];
            top = Math.max(top, over);
            if (over > 3.5f) high++;
            if (land[3 * w * w + x] > 0.5f) beach++;
        }
        say(n > 0 && high < 0.002f * n, "%s: %d pixels of new land, the highest %.1f m over the water beside it, %d over 3.5 m, %d under water", name, n, top, high, water);
        if (name.startsWith("waves")) say(beach > 0.005f * n, "%s: %d pixels of beach", name, beach);
        if (name.startsWith("river")) say(beach == 0, "%s: %d pixels of beach", name, beach);

        done(name, "ground");
        return again.delta(ci, cj);
    }

    /** The same mouth with only two points of the river's course in its cell, as where a river enters the cell close to the sea. */
    private static void brief(WorldPipeline p, String name, float sand, float waves, float tide) throws Exception {
        if (!wants(name, "short")) return;
        RiverDeltas all = forced(p, sand, waves, tide);
        RiverRouter.CellRivers b = p.rivers().before(ci, cj);
        RiverRouter.Reach r = null;
        for (RiverRouter.Reach o : b.reaches)
            if (o.mouth && o.discharge != null && (r == null || o.discharge[o.n - 1] > r.discharge[r.n - 1])) r = o;
        if (r == null) {
            say(false, "%s, a short stretch: no river", name);
            return;
        }
        int e = r.n - 1, s = e - 1;
        while (s > 0 && r.along[e] - r.along[s] < 300f) s--;
        var make = RiverRouter.Reach.class.getDeclaredConstructor(float[].class, float[].class, float[].class, float[].class, float[].class, float[].class,
                float[].class, boolean.class, float[].class, float[].class, float[].class, float[].class);
        make.setAccessible(true);
        RiverRouter.Reach t = make.newInstance(ends(r.i, s, e), ends(r.j, s, e), ends(r.level, s, e), ends(r.halfWidth, s, e), ends(r.depth, s, e), ends(r.bank, s, e),
                ends(r.reachLimit, s, e), true, new float[]{0f, r.along[e] - r.along[s]}, ends(r.curvature, s, e), ends(r.braid, s, e), ends(r.detail, s, e));
        t.discharge = ends(r.discharge, s, e);
        t.kind = r.kind;
        b.reaches.set(b.reaches.indexOf(r), t);
        RiverDelta d = all.delta(ci, cj);
        if (d == null) {
            say(false, "%s, a short stretch: no delta", name);
        } else {
            float sum = 0f;
            for (RiverRouter.Reach a : d.arms) if (a.mouth) sum += a.discharge[a.n - 1];
            int left = 0, rise = 0;
            for (RiverRouter.Reach a : d.join(b).reaches) if (a == t) left++;
            for (RiverRouter.Reach a : d.arms) for (int k = 1; k < a.n; k++) if (a.level[k] > a.level[k - 1] + 1e-4f) rise++;
            RiverRouter.Reach a = d.arms.get(0);
            double off = 30 * Math.hypot(a.i[0] - t.i[0], a.j[0] - t.j[0]);
            say(Math.abs(sum - d.q) <= 0.02f * d.q && left == 0 && rise == 0 && off <= 0.75 * d.px * 30, "%s, a short stretch (%.0f m, two points): %d arms carry %.1f of %.1f m3/s, the first begins %.0f m from it, the stretch itself %s, %d rises",
                    name, t.along[1], d.arms.size(), sum, d.q, off, left == 0 ? "gone" : "still there", rise);
        }
        forced(p, sand, waves, tide);
        done(name, "short");
    }

    private static float[] ends(float[] a, int s, int e) {
        return a == null ? null : new float[]{a[s], a[e]};
    }

    /**
     * A metre world (its cells 128 and up count from another square than the mouth's cell): are the arms where they belong in every
     * cell, and does each run as water in the finished tiles, on both sides of that border?
     */
    private static void metres(String name, float sand, float waves, float tide) throws Exception {
        if (!wants(name, "metres")) return;
        ExactPlaces.set(true);
        LocalTerrainProvider.startWorld(4940325895194806924L);
        WorldPipeline p = LocalTerrainProvider.livePipeline();
        RiverDelta d = forced(p, sand, waves, tide).delta(ci, cj);
        Field scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        int s = 8, n = 0, lost = 0, beyond = 0, near = 0, far = 0, asked = 0, askedBeyond = 0, dry = 0, level = 0, fi = RiverRouter.origin(ci), fj = RiverRouter.origin(cj);
        scale.set(null, s);
        java.util.Set<Long> tiles = new java.util.HashSet<>();
        if (d != null) for (RiverRouter.Reach a : d.arms)
            for (int k = 0; k < a.n; k += 3) {
                double i = fi + (double) a.i[k], j = fj + (double) a.j[k];
                int row = (int) Math.floor(i), col = (int) Math.floor(j);
                RiverRouter.CellRivers c = p.rivers().cell(Math.floorDiv(row, HydroNetwork.CELL), Math.floorDiv(col, HydroNetwork.CELL));
                boolean there = false;
                for (RiverRouter.Reach r : c.reaches) {
                    if (r.n != a.n) continue;
                    there |= Math.abs(c.oi + (double) r.i[k] - i) < 0.01 && Math.abs(c.oj + (double) r.j[k] - j) < 0.01;
                }
                n++;
                if (!there) lost++;
                boolean other = c.oi != fi || c.oj != fj;
                if (other) beyond++;
                if (k >= a.n - 8) continue;
                int z = (int) Math.floor(i * s), x = (int) Math.floor(j * s), tz = Math.floorDiv(z, 256) * 256, tx = Math.floorDiv(x, 256) * 256;
                if (!tiles.contains(((long) tz << 32) ^ (tx & 0xffffffffL)) && (other ? far++ : near++) >= 4) continue;
                tiles.add(((long) tz << 32) ^ (tx & 0xffffffffL));
                var t = LocalTerrainProvider.getInstance().fetchHeightmap(tz, tx, tz + 256, tx + 256);
                asked++;
                if (other) askedBeyond++;
                if (t.water == null || t.water[z - tz][x - tx] == LocalTerrainProvider.HeightmapData.NO_WATER || t.heightmap[z - tz][x - tx] >= t.water[z - tz][x - tx]) dry++;
                else if (Math.abs(t.water[z - tz][x - tx] - a.level[k]) > 30f / s) level++;   // (the water stands at a whole block)
            }
        say(n > 0 && beyond > 0 && lost == 0, "%s, metre world: %d places on the arms, %d of them in cells that count from elsewhere, %d not in the cell they lie in", name, n, beyond, lost);
        say(askedBeyond > 0 && asked > askedBeyond && dry == 0 && level == 0, "%s, metre world: in %d finished tiles %d places on the arms, %d of them in cells that count from elsewhere: %d without water, %d with their water more than a block off", name, tiles.size(), asked, askedBeyond, dry, level);
        ExactPlaces.set(false);
        LocalTerrainProvider.startWorld(4940325895194806924L);
        done(name, "metres");
    }

    /** What is drawn, the block of the ground, its water and its biome, asked in one window and in another that lies askew over it. */
    private static void windows(String name, int s, int z, int x) {
        int T = 256, dz = 88, dx = -56, ground = 0, water = 0, biome = 0, n = 0;
        z -= T / 2;
        x -= T / 2;
        var a = LocalTerrainProvider.getInstance().fetchHeightmap(z, x, z + T, x + T);
        var b = LocalTerrainProvider.getInstance().fetchHeightmap(z + dz, x + dx, z + dz + T, x + dx + T);
        short none = LocalTerrainProvider.HeightmapData.NO_WATER;
        for (int y = dz; y < T; y++)
            for (int c = 0; c < T + dx; c++) {
                int v = y - dz, u = c - dx;
                n++;
                if (HeightConverter.convertToMinecraftHeight(a.heightmap[y][c], s) != HeightConverter.convertToMinecraftHeight(b.heightmap[v][u], s)) ground++;
                if ((a.water == null ? none : a.water[y][c]) != (b.water == null ? none : b.water[v][u])) water++;
                if (a.biomeIds[y][c] != b.biomeIds[v][u]) biome++;
            }
        say(ground + water + biome == 0, "%s, scale %d: of %d columns asked in two windows %d differ in their ground, %d in their water, %d in their biome", name, s, n, ground, water, biome);
    }

    /**
     * Still water beside a current of 0.3 or more, where one of the two lies at sea level, in the 4 x 4 tiles round the first
     * fork and across the borders between them. (Where a river runs into a lake higher up its current ends there, as it should.)
     */
    private static void stillWater(String name, int s, int fz, int fx) {
        int T = 256, m = 4, z = Math.floorDiv(fz + T / 2, T) * T - m / 2 * T, x = Math.floorDiv(fx + T / 2, T) * T - m / 2 * T, runs = 0, still = 0, at = 0;
        short none = LocalTerrainProvider.HeightmapData.NO_WATER;
        short[] water = new short[m * m * T * T], flow = new short[m * m * T * T];
        java.util.Arrays.fill(water, none);
        for (int q = 0; q < m * m; q++) {
            int tz = q / m * T, tx = q % m * T;
            var t = LocalTerrainProvider.getInstance().fetchHeightmap(z + tz, x + tx, z + tz + T, x + tx + T);
            if (t.water == null || t.flow == null) continue;
            for (int y = 0; y < T; y++) {
                System.arraycopy(t.water[y], 0, water, (tz + y) * m * T + tx, T);
                System.arraycopy(t.flow[y], 0, flow, (tz + y) * m * T + tx, T);
            }
        }
        StringBuilder where = new StringBuilder();
        for (int y = 0; y < m * T; y++)
            for (int c = 0; c < m * T; c++) {
                int p = y * m * T + c, f = flow[p] & 255;
                if (water[p] == none) continue;
                if (water[p] == 0) at++;
                if (water[p] == 0 && f > 1) runs++;
                for (int e = 0; e < 2; e++) {
                    if (e == 0 ? c + 1 >= m * T : y + 1 >= m * T) continue;
                    int o = e == 0 ? p + 1 : p + m * T, g = flow[o] & 255;
                    if (water[o] == none || water[p] != 0 && water[o] != 0 || Math.max(f, g) < 77 || Math.min(f, g) > 1) continue;
                    if (still++ < 4) where.append(String.format(Locale.ROOT, " z %d x %d", z + y, x + c));
                }
            }
        say(still == 0 && runs > 0, "%s, scale %d: round the first fork %d of %d columns at sea level run, %d places where still water lies beside a current of 0.3%s", name, s, runs, at, still, where);
    }

    public static void main(String[] a) throws Exception {
        Path gameDir = Path.of(a[0]);
        only = List.of(a).subList(1, a.length);
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Class<?> fl = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object loader = fl.getField("INSTANCE").get(null);
        Method sgd = fl.getDeclaredMethod("setGameDir", Path.class);
        sgd.setAccessible(true);
        sgd.invoke(loader, gameDir);
        Field cfd = fl.getDeclaredField("configDir");
        cfd.setAccessible(true);
        cfd.set(loader, gameDir.resolve("config"));
        StandInModels.use();
        PipelineModels.load();
        Field scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, 8);
        ContinentSize.set(ContinentSize.DEFAULT);
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, 8);
        LocalTerrainProvider.init(4940325895194806924L);
        WorldPipeline p = LocalTerrainProvider.livePipeline();
        one(p, "as it is", 1f, 1f, -1f);
        one(p, "river", 60f, 0.15f, 0.05f);
        one(p, "waves", 40f, 1f, 0.05f);
        one(p, "tide", 40f, 0.12f, 170f);
        brief(p, "river", 60f, 0.15f, 0.05f);
        metres("river", 60f, 0.15f, 0.05f);
        if (!only.isEmpty() && only.stream().noneMatch(t -> t.contains("flat land"))) end();
        // the lowest valley of a large river on flat land, as it falls by less than a metre a kilometre
        StandInModels.flat = 60f;
        LocalTerrainProvider.startWorld(4940325895194806924L);
        p = LocalTerrainProvider.livePipeline();
        one(p, "river, flat land", 60f, 0.15f, 0.05f);
        one(p, "waves, flat land", 40f, 1f, 0.05f);
        end();
    }

    private static void end() {
        System.out.println(bad == 0 ? "all good" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }
}
