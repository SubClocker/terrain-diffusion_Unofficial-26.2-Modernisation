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
 *   <li>every arm runs between banks from the delta's head down to just before its mouth, and every mouth has open water out to sea;</li>
 *   <li>the ground and the arms are the same to the last bit whichever window is asked for, in whatever order, and also when
 *       the delta was grown ahead of time;</li>
 *   <li>the new land is low, and beaches lie where the waves rule and not where the river does;</li>
 *   <li>in the finished tiles at scale 8 and 4 every river column holds water, a block border between two tiles has the same
 *       water on both sides, and at sea level the water right beside the bank is one block deep;</li>
 *   <li>the blocks of the ground, the water and the biomes are the same in two windows that overlap, at a silted arm and at the first fork;</li>
 *   <li>in a metre world, where a cell counts its rivers from the corner of a square of cells, every arm lies in the cell it
 *       runs through and holds water in the finished tile;</li>
 *   <li>a river that meets the sea just inside the mouth's cell, with two points of its course there, has its delta as well;</li>
 *   <li>the river comes to its first fork without a corner, the brooks that run on over the new land wind, and what rivers raise
 *       beside them ends in no step at the edges between the cells;</li>
 *   <li>round its first fork the river, its arms and the brooks that join them all run: no still water lies beside a current.</li>
 * </ul>
 */
public final class RiverDeltaCheck {
    /** The cell of the mouth looked at, and the seed its arms grow from (set anew for a run over recorded ground of the models). */
    private static int ci = 127, cj = 39;
    private static long seed = 7L;
    private static int bad;
    static {
        // (the deltas' older form, to see that the checks of the later one tell them apart)
        Integer form = Integer.getInteger("deltaForm");
        if (form != null) com.github.xandergos.terraindiffusionmc.world.WorldDeltas.set(form);
    }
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

        banks(name, d);

        if (wants(name, "ground")) kept(p, name, all, d);
        if (wants(name, "ground")) rims(p, name, d);
        if (wants(name, "ground")) widths(p, name, d);
        if (wants(name, "ground")) raised(p, name, d);
        if (wants(name, "ground")) ends(p, name, d);
        if (wants(name, "ground")) courses(p, name, d);

        if (wants(name, "ground")) d = ground(p, name, sand, waves, tide, all, d);

        // finished tiles at the mouths and on the plain
        Field scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        for (int s : new int[]{8, 4}) {
            if (!wants(name, "" + s)) continue;
            scale.set(null, s);
            int river = 0, dry = 0, edge = 0, step = 0, seen = 0, bank = 0, wall = 0;
            Finished f = new Finished();
            for (RiverRouter.Reach r : d.arms) {
                if (!r.mouth || seen >= 3) continue;
                seen++;
                int z = Math.floorDiv(Math.round(r.i[r.n - 5] * s), 256) * 256, x = Math.floorDiv(Math.round(r.j[r.n - 5] * s), 256) * 256;
                var l = LocalTerrainProvider.getInstance().fetchHeightmap(z, x, z + 256, x + 256);
                var m = LocalTerrainProvider.getInstance().fetchHeightmap(z, x + 256, z + 256, x + 512);
                f.add(p, l, z, x, s);
                f.add(p, m, z, x + 256, s);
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
            // (a block at most: a step may round up over uneven ground, but nothing stands on what the river has laid down)
            say(f.n > 0 && f.high == 0 && f.over <= 0.01f * f.n, "%s, scale %d: %d columns of new land in finished tiles, their height %d m in the middle, 95 %% under %d m, %d m at most;"
                    + " %d more than %.1f m over the highest of the nine pixels of 30 m round them, %d more than a block; biomes%s", name, s, f.n, f.at(0.5f), f.at(0.95f), f.at(1f), f.over, Finished.OVER, f.high, f.biomes());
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

    /** The new land of a delta in finished tiles against the 30 m ground it was made from. */
    private static final class Finished {
        /** What later steps may add to the highest of the nine 30 m pixels round a column (m), set down before the first look at the finished ground. */
        static final float OVER = 1.5f;
        int n, over, high;
        final int[] heights = new int[1000];
        final Map<String, Integer> kinds = new java.util.HashMap<>();

        void add(WorldPipeline p, LocalTerrainProvider.HeightmapData t, int z, int x, int s) {
            float[][] own = WaterContext.delta(256, 256, z, x, s);
            if (own == null) return;
            int i0 = Math.floorDiv(z, s) - 2, j0 = Math.floorDiv(x, s) - 2, w = 256 / s + 4;
            float[] ground = p.getFineElevation(i0, j0, i0 + w, j0 + w), plain = p.getElevationBeforeDeltas(i0, j0, i0 + w, j0 + w);
            for (int y = 0; y < 256; y++)
                for (int c = 0; c < 256; c++) {
                    int a = Math.floorDiv(z + y, s) - i0, b = Math.floorDiv(x + c, s) - j0, h = t.heightmap[y][c];
                    if (own[0][y * 256 + c] <= 0.5f || plain[a * w + b] >= 0f || h < 0 || t.water != null && t.water[y][c] != LocalTerrainProvider.HeightmapData.NO_WATER) continue;
                    float top = -1e9f;
                    for (int d = -1; d <= 1; d++) for (int e = -1; e <= 1; e++) top = Math.max(top, ground[(a + d) * w + b + e]);
                    n++;
                    heights[Math.min(999, h)]++;
                    kinds.merge(String.valueOf(com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.byId(t.biomeIds[y][c])), 1, Integer::sum);
                    if (h > Math.max(0f, top) + OVER) over++;
                    if (h > Math.max(0f, top) + OVER + 30f / s) high++;
                }
        }

        /** Height (m) under which a share of the columns lies. */
        int at(float share) {
            int k = 0;
            for (long sum = heights[0]; sum < share * n && k < 999; sum += heights[++k]) ;
            return k;
        }

        String biomes() {
            StringBuilder b = new StringBuilder();
            kinds.entrySet().stream().sorted((u, v) -> v.getValue() - u.getValue()).limit(5).forEach(e -> b.append(String.format(Locale.ROOT, " %s %.1f %%", e.getKey(), 100f * e.getValue() / n)));
            return b.toString();
        }
    }

    /**
     * No cliff of a planet's coast stands on a delta. The made-up world has no planet and no cliffs, so all land is raised here by hand,
     * by 100 m: on the ground the river has laid down nothing of it may be left, outside the delta all of it.
     */
    private static void kept(WorldPipeline p, String name, RiverDeltas all, RiverDelta d) {
        int s = 4, w = 240, own = 0, left = 0, old = 0, lost = 0;
        for (int part = 0; part < 9; part++) {
            int size = (int) (d.n * d.px), i0 = d.oi + part / 3 * (size - w) / 2, j0 = d.oj + part % 3 * (size - w) / 2;
            float[] ground = p.getFineElevation(i0, j0, i0 + w, j0 + w), before = p.getElevationBeforeDeltas(i0 - 1, j0 - 1, i0 + w + 1, j0 + w + 1);
            float[] mark = all.biomes(w, w, i0, j0, p.getElevationBeforeDeltas(i0, j0, i0 + w, j0 + w));
            float[][] plain = new float[w * s][w * s], up = new float[w * s][w * s];
            for (int y = 0; y < w * s; y++)
                for (int x = 0; x < w * s; x++) {
                    plain[y][x] = ground[y / s * w + x / s];
                    up[y][x] = plain[y][x] < 0f ? plain[y][x] : plain[y][x] + 100f;
                }
            all.keep(up, plain, i0, j0, s, before);
            for (int y = 1; y < w - 1; y++)
                for (int x = 1; x < w - 1; x++) {
                    if (ground[y * w + x] < 0f) continue;
                    float low = 1f, high = 0f;
                    for (int e = -1; e <= 1; e++) for (int c = -1; c <= 1; c++) {
                        low = Math.min(low, mark == null ? 0f : mark[(y + e) * w + x + c]);
                        high = Math.max(high, mark == null ? 0f : mark[(y + e) * w + x + c]);
                    }
                    float more = up[y * s + 1][x * s + 2] - plain[y * s + 1][x * s + 2];
                    if (low > 0.5f) {
                        own++;
                        if (more > 0.01f) left++;
                    } else if (high <= 0f) {
                        old++;
                        if (more < 99.9f) lost++;
                    }
                }
        }
        say(own > 0 && left == 0 && old > 0 && lost == 0, "%s: all land raised by 100 m as if by a cliff: on %d pixels of the river's own ground %d still stand up, on %d outside the delta %d have lost it", name, own, left, old, lost);
    }

    /**
     * What a delta has changed ends before the rim of its grid, without a step and without a ruler line: no new land beside the rim, and no long
     * straight stretch where new ground ends in water as it was (where it lies against the old shore it follows that): none longer than the
     * old coast has here, or than {@link #STRAIGHT}.
     */
    private static void rims(WorldPipeline p, String name, RiverDelta d) {
        int size = (int) Math.ceil(d.n * d.px), wide = size + 8, band = 192, land = 0, near = 0, most = 0, mostI = 0, mostJ = 0, coast = 0;
        float step = 0f;
        int stepI = 0, stepJ = 0;
        // how long the edge between changed and unchanged ground has run straight on: down each column, and along each row (and the old coast's)
        int[] down = new int[wide], coastDown = new int[wide];
        for (int from = 0; from < size + 6; from += band) {
            int h = Math.min(band, size + 6 - from) + 1, i0 = d.oi - 4 + from, j0 = d.oj - 4;
            float[] was = p.getElevationBeforeDeltas(i0, j0, i0 + h, j0 + wide), is = p.getFineElevation(i0, j0, i0 + h, j0 + wide);
            for (int y = 0; y < h - 1; y++) {
                int along = 0, coastAlong = 0;
                for (int x = 0; x < wide - 1; x++) {
                    int q = y * wide + x;
                    boolean right = ends(is, was, q, q + 1), under = ends(is, was, q, q + wide);
                    if (is[q] >= 0f && was[q] < 0f) {
                        land++;
                        float rr = (i0 + y + 0.5f - d.oi) / d.px, cc = (j0 + x + 0.5f - d.oj) / d.px;
                        if (Math.min(Math.min(rr, cc), Math.min(d.n - rr, d.n - cc)) < 1f) near++;
                    }
                    for (int o : new int[]{q + 1, q + wide}) {
                        // (steeper than it was)
                        float up = Math.abs(is[q] - is[o]) - Math.abs(was[q] - was[o]);
                        if (Math.min(Math.abs(is[q] - was[q]), Math.abs(is[o] - was[o])) >= 0.01f || up <= step) continue;
                        step = up;
                        stepI = i0 + y;
                        stepJ = j0 + x;
                    }
                    along = under ? along + 1 : 0;
                    down[x] = right ? down[x] + 1 : 0;
                    coastAlong = was[q] < 0f != was[q + wide] < 0f ? coastAlong + 1 : 0;
                    coastDown[x] = was[q] < 0f != was[q + 1] < 0f ? coastDown[x] + 1 : 0;
                    coast = Math.max(coast, Math.max(coastAlong, coastDown[x]));
                    if (Math.max(along, down[x]) > most) {
                        most = Math.max(along, down[x]);
                        mostI = i0 + y;
                        mostJ = j0 + x;
                    }
                }
            }
        }
        say(land > 0 && near == 0 && most <= Math.max(STRAIGHT, coast), "%s: the end of what the delta has changed: of %d pixels of new land %d beside the rim of its grid; the longest straight edge in the water %d pixels (at %d %d; the old coast's %d, at most that or %d)", name, land, near, most, mostI, mostJ, coast, STRAIGHT);
        say(step <= STEP, "%s: the largest step it makes there %.1f m (at %d %d; at most %.1f)", name, step, stepI, stepJ, STEP);
    }

    /** Whether changed ground at one of two places ends against water as it was at the other. */
    private static boolean ends(float[] is, float[] was, int a, int b) {
        float x = Math.abs(is[a] - was[a]), y = Math.abs(is[b] - was[b]);
        return Math.min(x, y) < 0.01f && Math.max(x, y) > 0.3f && was[x < y ? a : b] < 0f;
    }

    /**
     * The edges between the cells do not show: a river crossing one is as wide and as deep on both sides. Rivers with a mouth of their own
     * near by and no delta are told apart; in worlds made before {@link com.github.xandergos.terraindiffusionmc.world.WorldBrooks#MOUTHS} they are
     * wider on the sea's side of an edge (known, see the wiki).
     */
    private static void widths(WorldPipeline p, String name, RiverDelta d) {
        int cell = HydroNetwork.CELL, size = (int) (d.n * d.px), crossings = 0, alone = 0, wideI = 0, wideJ = 0, mouths = 0, wider = 0;
        float width = 1f, depth = 1f, widest = 0f;
        int a0 = Math.floorDiv(d.oi, cell) - 1, a1 = Math.floorDiv(d.oi + size, cell), b0 = Math.floorDiv(d.oj, cell) - 1, b1 = Math.floorDiv(d.oj + size, cell);
        for (int a = a0; a <= a1; a++)
            for (int b = b0; b <= b1; b++) {
                RiverRouter.CellRivers c = p.rivers().cell(a, b);
                for (int side = 0; side < 2; side++) {
                    RiverRouter.CellRivers next = side == 0 ? p.rivers().cell(a + 1, b) : p.rivers().cell(a, b + 1);
                    for (RiverRouter.Reach r : c.reaches)
                        for (int e = 0; e < 2; e++) {
                            int k = e == 0 ? 0 : r.n - 1;
                            double i = r.i[k] + (double) c.oi, j = r.j[k] + (double) c.oj;
                            if (r.kind == RiverRouter.OXBOW || r.detail[k] > 0f || Math.abs(side == 0 ? i - (a + 1) * cell : j - (b + 1) * cell) > 0.02) continue;
                            float w = Float.MAX_VALUE, h = 0f, half = 0f;
                            boolean mouth = false;
                            for (RiverRouter.Reach o : next.reaches)
                                for (int u = 0; u < o.n; u += Math.max(1, o.n - 1))
                                    if (Math.hypot(o.i[u] + (double) next.oi - i, o.j[u] + (double) next.oj - j) < 0.05) {
                                        float x = Math.max(o.halfWidth[u] / r.halfWidth[k], r.halfWidth[k] / o.halfWidth[u]);
                                        if (x >= w) continue;
                                        w = x;
                                        mouth = r.mouth || o.mouth;
                                        half = Math.max(o.halfWidth[u], r.halfWidth[k]);
                                        h = Math.max(o.depth[u] / r.depth[k], r.depth[k] / o.depth[u]);
                                    }
                            if (w == Float.MAX_VALUE) {
                                alone++;
                                continue;
                            }
                            crossings++;
                            depth = Math.max(depth, h);
                            if (mouth) {
                                mouths++;
                                if (w > 1.05f) {
                                    wider++;
                                    widest = Math.max(widest, half);
                                }
                                continue;
                            }
                            if (w <= width) continue;
                            width = w;
                            wideI = (int) i;
                            wideJ = (int) j;
                        }
                }
            }
        say(crossings > mouths && width <= 1.05f && depth <= 1.05f && (wider == 0 || !com.github.xandergos.terraindiffusionmc.world.WorldBrooks.mouths()), "%s: %d rivers cross from one cell into the next, as wide on both sides to %.3f times (at %d %d) and as deep to %.3f times (at most 1.05); %d end on an edge; of %d with a mouth of their own near by %d are wider on one side, the largest of them %.1f m from its middle to its bank", name, crossings, width, wideI, wideJ, depth, alone, mouths, wider, widest);
    }

    /** What rivers raise of the low ground beside them ends on neither side of an edge between two cells in a step. */
    private static void raised(WorldPipeline p, String name, RiverDelta d) {
        int cell = HydroNetwork.CELL, size = (int) (d.n * d.px), s = 2, columns = 0, stepI = 0, stepJ = 0;
        float step = 0f;
        int a0 = Math.floorDiv(d.oi, cell) - 1, a1 = Math.floorDiv(d.oi + size, cell), b0 = Math.floorDiv(d.oj, cell) - 1, b1 = Math.floorDiv(d.oj + size, cell);
        for (int a = a0; a <= a1; a++)
            for (int b = b0; b <= b1; b++)
                for (int side = 0; side < 2; side++) {
                    // two blocks to the native pixel, one on either side of the edge
                    int H = side == 0 ? 2 : cell * s, W = side == 0 ? cell * s : 2, i0 = side == 0 ? (a + 1) * cell * s - 1 : a * cell * s, j0 = side == 0 ? b * cell * s : (b + 1) * cell * s - 1;
                    int ni = Math.floorDiv(i0, s), nj = Math.floorDiv(j0, s), nh = Math.floorDiv(i0 + H - 1, s) - ni + 1, nw = Math.floorDiv(j0 + W - 1, s) - nj + 1;
                    float[] own = p.getFineElevation(ni, nj, ni + nh, nj + nw), was = new float[H * W];
                    for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) was[y * W + x] = own[(Math.floorDiv(i0 + y, s) - ni) * nw + Math.floorDiv(j0 + x, s) - nj];
                    float[] is = was.clone();
                    RiverCarver.carve(is, H, W, i0, j0, s, p.rivers());
                    for (int t = 0; t < cell * s; t++) {
                        int q = side == 0 ? t : t * W, o = side == 0 ? t + W : t * W + 1;
                        if (!(was[q] >= 0f && was[o] >= 0f && was[q] < 3f && was[o] < 3f && is[q] >= 0f && is[o] >= 0f)) continue;
                        columns++;
                        float x = Math.abs(Math.max(0f, is[q] - was[q]) - Math.max(0f, is[o] - was[o]));
                        if (x <= step) continue;
                        step = x;
                        stepI = side == 0 ? (a + 1) * cell : a * cell + t / s;
                        stepJ = side == 0 ? b * cell + t / s : (b + 1) * cell;
                    }
                }
        say(columns > 0 && step <= 1f, "%s: on %d columns of low land by the cells' edges what a river has raised ends in a step of %.2f m at most (at %d %d; at most 1)", name, columns, step, stepI, stepJ);
    }

    /** The brooks that ended on the bank of the river as it was, wide towards its mouth, come to the water of the one that is there. */
    private static void ends(WorldPipeline p, String name, RiverDelta d) {
        RiverRouter.CellRivers is = p.rivers().cell(ci, cj), was = p.rivers().before(ci, cj);
        RiverRouter.Reach old = null, river = null;
        for (RiverRouter.Reach r : was.reaches) if (r.mouth && r.i[r.n - 1] == d.mouthI && r.j[r.n - 1] == d.mouthJ) old = r;
        beside(p, name, d);
        if (old == null) {
            say(true, "%s: its river is not in its cell", name);
            return;
        }
        for (RiverRouter.Reach r : is.reaches)
            if (r.kind != RiverDelta.ARM && !r.mouth && r.i[0] + (double) is.oi == old.i[0] + (double) was.oi && r.j[0] + (double) is.oj == old.j[0] + (double) was.oj) river = r;
        int brooks = 0, dry = 0;
        float most = 0f, mostI = 0f, mostJ = 0f;
        for (RiverRouter.Reach r : is.reaches) {
            if (r == river || r.kind == RiverDelta.ARM || r.kind == RiverRouter.OXBOW) continue;
            float i = r.i[r.n - 1], j = r.j[r.n - 1];
            if (bank(old, i + is.oi - was.oi, j + is.oj - was.oj) > 30f) continue;
            float gap = river == null ? Float.MAX_VALUE : bank(river, i, j);
            for (RiverRouter.Reach a : is.reaches) if (a != r && a != river && a.kind != RiverRouter.OXBOW) gap = Math.min(gap, bank(a, i, j));
            brooks++;
            if (gap <= 4f) continue;
            dry++;
            if (gap <= most) continue;
            most = gap;
            mostI = i + is.oi;
            mostJ = j + is.oj;
        }
        say(dry == 0, "%s: %d brooks end by the river above its first fork, %d of them short of its water, by %.0f m at most (at %.0f %.0f)", name, brooks, dry, most, mostI, mostJ);
    }

    /** In the cells round the mouth's: no brook whose old mouth is land now ends dry beside a large river. */
    private static void beside(WorldPipeline p, String name, RiverDelta d) {
        int brooks = 0, dry = 0;
        String where = "";
        for (int a = ci - 1; a <= ci + 1; a++)
            for (int b = cj - 1; b <= cj + 1; b++) {
                if (a == ci && b == cj) continue;
                RiverRouter.CellRivers is = p.rivers().cell(a, b);
                for (RiverRouter.Reach r : is.reaches) {
                    if (!r.mouth || r.kind == RiverDelta.ARM || r.kind == RiverRouter.OXBOW || r.discharge == null || r.discharge[0] >= 40f) continue;
                    float i = r.i[r.n - 1], j = r.j[r.n - 1], y = i + is.oi - d.oi, x = j + is.oj - d.oj, size = d.n * d.px;
                    if (y < 0 || x < 0 || y > size || x > size || d.at(d.shore, y, x) < 40f) continue;
                    float large = Float.MAX_VALUE, gap = Float.MAX_VALUE;
                    for (RiverRouter.Reach o : is.reaches) {
                        if (o == r || o.kind == RiverRouter.OXBOW || o.n < 2) continue;
                        float m = bank(o, i, j);
                        gap = Math.min(gap, m);
                        if (o.discharge != null && o.discharge[0] >= 40f && m < 3f * o.halfWidth[0]) large = Math.min(large, m);
                    }
                    if (large == Float.MAX_VALUE) continue;
                    brooks++;
                    if (gap <= 15f) continue;
                    dry++;
                    where += String.format(Locale.ROOT, " (%.0f %.0f, %.0f m)", i + is.oi, j + is.oj, gap);
                }
            }
        say(dry == 0, "%s: in the cells round it %d brooks end on its new land near a large river, %d of them in no water%s", name, brooks, dry, where);
    }

    /** Metres from a river's bank to a place, less than 0 in its water. */
    private static float bank(RiverRouter.Reach r, float i, float j) {
        float best = Float.MAX_VALUE;
        for (int k = 0; k + 1 < r.n; k++) {
            float di = r.i[k + 1] - r.i[k], dj = r.j[k + 1] - r.j[k], l2 = di * di + dj * dj;
            float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((i - r.i[k]) * di + (j - r.j[k]) * dj) / l2)) : 0f;
            best = Math.min(best, (float) Math.hypot(r.i[k] + t * di - i, r.j[k] + t * dj - j) * 30f - r.halfWidth[k] - t * (r.halfWidth[k + 1] - r.halfWidth[k]));
        }
        return best;
    }

    /** Sharpest turn (degrees) of a river over half its width: a bend about one width in radius, tighter than those of rivers. */
    private static final float SHARPEST = 30f;
    /** Longest straight stretch (blocks of 3.75 m) of a brook on level ground (see {@code StreamBends.Look#blocks}). */
    private static final float STRAIGHTEST = 28f;

    /** The river comes to its first fork without a corner, and the brooks that run on over the new land to its arms wind. */
    private static void courses(WorldPipeline p, String name, RiverDelta d) {
        RiverRouter.CellRivers is = p.rivers().cell(ci, cj), was = p.rivers().bare(ci, cj);
        RiverRouter.Reach arm = d.arms.get(0), river = null;
        for (RiverRouter.Reach r : is.reaches)
            if (r.kind != RiverDelta.ARM && Math.hypot(r.i[r.n - 1] + (double) is.oi - arm.i[0] - was.oi, r.j[r.n - 1] + (double) is.oj - arm.j[0] - was.oj) < 0.02) river = r;
        if (river == null) {
            float y = arm.i[0] + was.oi - ci * HydroNetwork.CELL, x = arm.j[0] + was.oj - cj * HydroNetwork.CELL;
            say(Math.min(Math.min(y, x), HydroNetwork.CELL - Math.max(y, x)) < 0.02f, "%s: the first arm begins where the river enters the cell", name);
        } else {
            float w = 2f * river.halfWidth[river.n - 1], reach = river.along[river.n - 1] - river.along[0];
            float[] i = new float[river.n + arm.n - 1], j = new float[i.length];
            for (int k = 0; k < i.length; k++) {
                i[k] = k < river.n ? river.i[k] : arm.i[k - river.n + 1];
                j[k] = k < river.n ? river.j[k] : arm.j[k - river.n + 1];
            }
            float t = turn(i, j, w, reach + 3f * w);
            say(t <= SHARPEST, "%s: the river runs %.0f m from its cell's edge to the first fork, %.0f m wide; its sharpest turn over half a width down to three widths below it %.0f degrees (at most %.0f)", name, reach, w, t, SHARPEST);
        }
        int ends = 0, brooks = 0, straight = 0;
        float longest = 0f, on = 0f;
        for (int di = -1; di <= 1; di++)
            for (int dj = -1; dj <= 1; dj++) {
                RiverRouter.CellRivers now = p.rivers().cell(ci + di, cj + dj), old = p.rivers().bare(ci + di, cj + dj);
                for (RiverRouter.Reach r : now.reaches) {
                    if (r.kind == RiverDelta.ARM || !r.mouth) continue;
                    for (RiverRouter.Reach o : old.reaches) {
                        if (!o.mouth || r.i[0] + now.oi != o.i[0] + old.oi || r.j[0] + now.oj != o.j[0] + old.oj) continue;
                        ends++;
                        if (r.along[r.n - 1] < o.along[o.n - 1] + 30f) continue;
                        // from its old mouth on
                        int from = r.n - 1;
                        while (from > 0 && r.along[from] > o.along[o.n - 1]) from--;
                        float l = straight(r, from);
                        brooks++;
                        on += r.along[r.n - 1] - r.along[from];
                        if (l > STRAIGHTEST) straight++;
                        longest = Math.max(longest, l);
                    }
                }
            }
        say(straight == 0, "%s: of %d streams that reach the sea in the nine cells %d run on over the new land, %.0f m in all; their longest straight stretch %.0f blocks, %d over %.0f", name, ends, brooks, on, longest, straight, STRAIGHTEST);
    }

    /** The largest turn (degrees) of a course over half of {@code w}, in its first {@code most} metres. */
    private static float turn(float[] i, float[] j, float w, float most) {
        List<Double> ways = new java.util.ArrayList<>();
        double left = 0, step = w / 12.0 / 30.0, gone = 0;
        for (int k = 1; k < i.length && gone * 30.0 < most; k++) {
            double y = i[k] - i[k - 1], x = j[k] - j[k - 1], l = Math.hypot(y, x);
            for (left += l; left >= step; left -= step) ways.add(Math.atan2(y, x));
            gone += l;
        }
        double turn = 0;
        for (int k = 6; k < ways.size(); k++) turn = Math.max(turn, Math.abs(Math.IEEEremainder(ways.get(k) - ways.get(k - 6), 2 * Math.PI)));
        return (float) Math.toDegrees(turn);
    }

    /** The longest stretch (blocks at scale 8) of a reach, from a vertex on, that lies within half a block of a straight line. */
    private static float straight(RiverRouter.Reach r, int from) {
        float longest = 0f;
        for (int a = from; a < r.n - 1; a++) {
            int b = a + 1;
            for (; b < r.n; b++) {
                float y = r.i[b] - r.i[a], x = r.j[b] - r.j[a], l = (float) Math.hypot(y, x), off = 0f;
                for (int k = a + 1; k < b && l > 0f; k++) off = Math.max(off, Math.abs((r.i[k] - r.i[a]) * x - (r.j[k] - r.j[a]) * y) / l);
                if (off * 8f > 0.5f) break;
                longest = Math.max(longest, l * 8f);
            }
        }
        return longest;
    }

    /** Longest straight edge (native pixels, 300 m) and largest step (m) where a delta's ground ends. */
    private static final int STRAIGHT = 10;
    private static final float STEP = 3f;

    /** Whether every arm has land on both sides, but for its last four widths before a mouth, and whether the water at every mouth leads out to the delta's rim. */
    private static void banks(String name, RiverDelta d) {
        int arms = d.arms.size(), points = 0, bare = 0, shut = 0;
        float[] left = new float[arms];
        // the way (m) from an arm's end down to the nearest mouth
        for (int round = 0; round < arms; round++)
            for (int a = 0; a < arms; a++) {
                RiverRouter.Reach r = d.arms.get(a);
                float low = r.mouth ? 0f : Float.MAX_VALUE;
                for (int b = 0; b < arms && !r.mouth; b++) {
                    RiverRouter.Reach o = d.arms.get(b);
                    if (b != a && Math.hypot(o.i[0] - r.i[r.n - 1], o.j[0] - r.j[r.n - 1]) < 0.3) low = Math.min(low, left[b] + o.along[land(o)]);
                }
                left[a] = low == Float.MAX_VALUE ? 0f : low;
            }
        float cell = d.px * 30f, most = 0f;
        StringBuilder where = new StringBuilder();
        for (int a = 0; a < arms; a++) {
            RiverRouter.Reach r = d.arms.get(a);
            int e = land(r);
            float from = -1f, worst = 0f;
            for (int k = 0; k <= e; k++) {
                int u = Math.max(0, k - 1), v = Math.min(e, k + 1);
                float di = r.i[v] - r.i[u], dj = r.j[v] - r.j[u], l = (float) Math.hypot(di, dj) + 1e-6f, off = (r.halfWidth[k] + 0.4f * cell) / 30f;
                boolean open = false;
                if (r.along[e] - r.along[k] + left[a] > 8f * r.halfWidth[k]) {
                    points++;
                    for (int s = -1; s <= 1; s += 2) open |= d.at(d.shore, r.i[k] + s * off * dj / l - (d.oi - RiverRouter.origin(ci)), r.j[k] - s * off * di / l - (d.oj - RiverRouter.origin(cj))) <= 0f;
                }
                if (open && from < 0f) from = r.along[k];
                if (open && r.along[k] - from > 4f * r.halfWidth[k] + 2f * cell) worst = Math.max(worst, r.along[k] - from);
                if (!open) from = -1f;
            }
            if (worst > 0f) {
                bare++;
                where.append(String.format(Locale.ROOT, " (arm %d over %.0f m)", a, worst));
                most = Math.max(most, worst);
            }
            if (!r.mouth) continue;
            // (its way out may not lie on land over the arm's whole width, and the water it comes to leads out to sea)
            boolean water = false;
            for (int k = r.n - RiverDelta.OUT; k < r.n; k++)
                for (int s = -1; s <= 1; s++) {
                    float di = r.i[k] - r.i[k - 1], dj = r.j[k] - r.j[k - 1], l = (float) Math.hypot(di, dj) + 1e-6f, off = 0.7f * s * r.halfWidth[r.n - 1 - RiverDelta.OUT] / 30f;
                    water |= d.at(d.shore, r.i[k] + off * dj / l - (d.oi - RiverRouter.origin(ci)), r.j[k] - off * di / l - (d.oj - RiverRouter.origin(cj))) <= 0f;
                }
            if (!water || !seaward(d, r.i[r.n - 1] - (d.oi - RiverRouter.origin(ci)), r.j[r.n - 1] - (d.oj - RiverRouter.origin(cj)))) shut++;
        }
        say(points > 0 && bare == 0 && shut == 0, "%s: %d arms looked at in %d places, %d run through open water over a stretch%s; %d mouths without a way out to sea; %d cells of bank set down, %d mouths kept open", name, arms, points, bare, where, shut,
                d.growth.banked, d.growth.reopened);
    }

    /** The last vertex of an arm that lies on the delta: a mouth's goes on into the sea. */
    private static int land(RiverRouter.Reach r) {
        return r.n - 1 - (r.mouth ? RiverDelta.OUT : 0);
    }

    /** Whether the water nearest to a place (native pixels from the grid's corner) reaches the rim of the delta's grid. */
    private static boolean seaward(RiverDelta d, float i, float j) {
        int n = d.n, r = Math.max(0, Math.min(n - 1, (int) (i / d.px))), c = Math.max(0, Math.min(n - 1, (int) (j / d.px))), from = -1, best = Integer.MAX_VALUE;
        for (int y = Math.max(0, r - 4); y <= Math.min(n - 1, r + 4); y++)
            for (int x = Math.max(0, c - 4); x <= Math.min(n - 1, c + 4); x++) {
                int w = (y - r) * (y - r) + (x - c) * (x - c);
                if (d.shore[y * n + x] <= 0f && w < best) {
                    best = w;
                    from = y * n + x;
                }
            }
        if (from < 0) return false;
        boolean[] seen = new boolean[n * n];
        java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
        q.add(from);
        seen[from] = true;
        while (!q.isEmpty()) {
            int x = q.poll(), y = x / n, z = x % n;
            if (y == 0 || z == 0 || y == n - 1 || z == n - 1) return true;
            for (int o : new int[]{x + 1, x - 1, x + n, x - n})
                if (!seen[o] && d.shore[o] <= 0f) {
                    seen[o] = true;
                    q.add(o);
                }
        }
        return false;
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
                if (k >= a.n - 8 || a.braid != null && a.braid[k] > 0f) continue;   // (the islands in a wide arm lie dry)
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
        metres("river", 75f, 0.05f, 0.05f);   // (one that reaches cells which count from elsewhere)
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
