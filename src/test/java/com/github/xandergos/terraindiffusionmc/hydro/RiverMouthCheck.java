package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PipelineModels;
import com.github.xandergos.terraindiffusionmc.pipeline.StandInModels;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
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
 * Self-checking test of river mouths (run its main; argument GAMEDIR as for the golden check, then how many cells to lay).
 * On made-up ground ({@link StandInModels}), in cells where the drainage network brings a large river to the sea: what
 * all mouths of a river carry together is what the river above them carries. And beside a small inlet that a river's channel
 * cuts into on its way down to the sea, its water stands open over no lower ground: it leaves by its mouth, not at its side.
 * Where a river splits on a coast, all of its water goes on, however many arms find room. And a stream that comes to a pool
 * or a closed inlet just before the sea runs on into the sea. In the finished tiles there every river column holds water.
 */
public final class RiverMouthCheck {
    /** Rivers from this discharge on (m³/s) are looked at: they are the ones that build deltas. */
    private static final float LARGE = 30f;
    /** A cell where two large rivers of over 100 and over 30 m³/s reach the sea. */
    private static final int[][] KNOWN = {{127, 39}};
    /** How far (native pixels) from the river's course a distributary may begin (courses are smoothed one by one). */
    private static final float NEAR = 4f;

    /** What reach r carries to the sea: its discharge where its water comes down to the sea's level. */
    static float mouth(RiverRouter.Reach r) {
        int k = r.n - 1;
        while (k > 0 && r.level[k - 1] <= 0.05f) k--;
        return r.discharge[k];
    }

    /** The least share of its water a river has left at the end of its lobe, which thins it out by 40 %. */
    private static final float LOBE_LEAVES = 0.59f;

    static float most(RiverRouter.Reach r) {
        float q = 0f;
        for (float v : r.discharge) q = Math.max(q, v);
        return q;
    }

    private static boolean beginsOn(RiverRouter.Reach arm, RiverRouter.Reach river) {
        for (int k = 0; k < river.n; k++) if (Math.hypot(arm.i[0] - river.i[k], arm.j[0] - river.j[k]) < NEAR) return true;
        return false;
    }

    /** The large rivers of a cell that end in the sea, as {what the river carries, what its mouths carry, how many mouths, what is left at the ends of their lobes}. */
    static List<float[]> rivers(RiverRouter.CellRivers cell) {
        List<RiverRouter.Reach> all = new ArrayList<>();
        // (an outlet carries on from a lagoon what the river has brought into it: the same water, looked at in outlets)
        for (RiverRouter.Reach r : cell.reaches) if (r.kind != RiverRouter.OXBOW && r.kind != 3 && r.kind != RiverRouter.OUTLET && r.n > 2 && r.discharge != null) all.add(r);
        List<float[]> out = new ArrayList<>();
        // (a stream led on to the sea as the blocks are drawn: its last reach begins where its course ends, with all its water)
        all.removeIf(r -> r.mouth && all.stream().anyMatch(o -> o != r && o.mouth && Math.hypot(o.i[o.n - 1] - r.i[0], o.j[o.n - 1] - r.j[0]) < 0.01));
        for (RiverRouter.Reach river : all) {
            float above = most(river), sum = river.mouth ? mouth(river) : 0f, left = river.mouth ? river.discharge[river.n - 1] : 0f;
            if (above < LARGE || river.mouth && all.stream().anyMatch(o -> o != river && most(o) >= most(river) && beginsOn(river, o))) continue;
            int mouths = river.mouth ? 1 : 0;
            for (RiverRouter.Reach arm : all) {
                if (arm == river || !arm.mouth || !beginsOn(arm, river)) continue;
                sum += mouth(arm);
                left += arm.discharge[arm.n - 1];
                mouths++;
            }
            if (mouths > 0) out.add(new float[]{above, sum, mouths, left});
        }
        return out;
    }

    /** A cell's outlets from lagoons to the sea, as {what the river that comes nearest to the outlet's beginning carries at its mouth (0 without one within a cell's width), what the outlet carries}. */
    static List<float[]> outlets(RiverRouter.CellRivers cell) {
        List<float[]> out = new ArrayList<>();
        for (RiverRouter.Reach o : cell.reaches) {
            if (o.kind != RiverRouter.OUTLET || o.discharge == null) continue;
            double near = HydroNetwork.CELL;
            float brings = 0f;
            for (RiverRouter.Reach r : cell.reaches) {
                if (r == o || !r.mouth || r.discharge == null || r.kind == RiverRouter.OUTLET || r.kind == RiverRouter.OXBOW || r.kind == 3) continue;
                double d = Math.hypot(r.i[r.n - 1] - o.i[0], r.j[r.n - 1] - o.j[0]);
                if (d >= near) continue;
                near = d;
                brings = mouth(r);
            }
            out.add(new float[]{brings, o.discharge[o.n - 1]});
        }
        return out;
    }

    /** Deltas that rivers have grown ({@link RiverDelta}) in a cell and those round it, all as one: as {@link #rivers}, or null where none lies in the cell itself. */
    static float[] grown(RiverRouter.CellRivers cell, RiverRouter.CellRivers[] around) {
        if (cell.reaches.stream().noneMatch(r -> r.kind == RiverDelta.ARM)) return null;
        java.util.Set<RiverRouter.Reach> arms = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (RiverRouter.CellRivers c : around) for (RiverRouter.Reach r : c.reaches) if (r.kind == RiverDelta.ARM) arms.add(r);
        float brings = 0f, sum = 0f, left = 0f;
        int mouths = 0;
        for (RiverRouter.Reach a : arms) {
            if (arms.stream().noneMatch(o -> o != a && beginsOn(a, o))) brings += a.discharge[0];
            if (!a.mouth) continue;
            sum += mouth(a);
            left += a.discharge[a.n - 1];
            mouths++;
        }
        return new float[]{brings, sum, mouths, left};
    }

    /** Native row of the made-up coast in its cell, and the column a river comes down to it along. */
    private static final int COAST = 150, COURSE = 128;

    /** Made-up ground (m): a coast, and beside the last 120 m of the river before it a small inlet. */
    private static float ground(float i, float j) {
        float land = Math.min(40f, 6f * (COAST - i)), shore = COURSE - 1.5f - 4f * Math.max(0f, COAST - 4f - i);
        return Math.max(-20f, Math.min(land, 8f * (j - shore)));
    }

    /**
     * Carves a river 140 m wide that falls 30 m over its last 300 m to the sea, past the inlet, and counts the blocks of its
     * water over the sea's level that have a lower block without water beside them.
     */
    static int sideLeaks() throws Exception {
        int ci = 4, cj = 4, c = HydroNetwork.CELL, scale = 8, n = 111;
        float[] i = new float[n], j = new float[n], level = new float[n], half = new float[n], depth = new float[n], bank = new float[n],
                limit = new float[n], along = new float[n], detail = new float[n], q = new float[n];
        for (int k = 0; k < n; k++) {
            i[k] = ci * c + 45.3f + k;
            j[k] = cj * c + COURSE;
            along[k] = 30f * k;
            level[k] = Math.max(0f, Math.min(30f + 0.02f * (COAST - 10 - i[k] + ci * c), 3f * (COAST - 0.5f - i[k] + ci * c)));
            half[k] = 70f;
            depth[k] = 8f;
            bank[k] = RiverRouter.bankM(half[k]);
            limit[k] = 600f;
            detail[k] = 1f;
            q[k] = 300f;
        }
        RiverRouter.Reach r = new RiverRouter.Reach(i, j, level, half, depth, bank, limit, true, along, null, null, detail);
        r.discharge = q;
        r.kind = 1;
        int w = c + 80;
        float[] g = new float[w * w];
        for (int y = 0; y < w; y++) for (int x = 0; x < w; x++) g[y * w + x] = ground(y - 40 + 0.5f, x - 40 + 0.5f);
        List<RiverRouter.Reach> reaches = new ArrayList<>(List.of(r));
        ValleyShape.apply(reaches, new RiverRouter.FineGround(g, ci * c - 40, cj * c - 40, w), ci, cj, x -> true);
        // a router that knows this river alone
        RiverRouter router = new RiverRouter(null, null, null, 1L);
        Method made = RiverRouter.class.getDeclaredMethod("madeFor");
        Field madeFor = RiverRouter.class.getDeclaredField("madeFor"), cache = RiverRouter.class.getDeclaredField("cache");
        made.setAccessible(true);
        madeFor.setAccessible(true);
        cache.setAccessible(true);
        madeFor.set(router, made.invoke(router));
        @SuppressWarnings("unchecked") Map<Long, RiverRouter.CellRivers> cells = (Map<Long, RiverRouter.CellRivers>) cache.get(router);
        for (int a = -1; a <= 1; a++) {
            for (int b = -1; b <= 1; b++) {
                cells.put(((long) (ci + a) << 32) ^ ((cj + b) & 0xffffffffL),
                        new RiverRouter.CellRivers(ci + a, cj + b, a == 0 && b == 0 ? reaches : new ArrayList<>(), new ArrayList<>(), 0f, null));
            }
        }
        // the last 500 m or so before the coast, and as much of the sea
        int size = 258, i0 = (ci * c + COAST) * scale - 129, j0 = (cj * c + COURSE) * scale - 129;
        float[] elev = new float[size * size];
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) elev[y * size + x] = ground((i0 + y + 0.5f) / scale - ci * c, (j0 + x + 0.5f) / scale - cj * c);
        Method carve = Class.forName("com.github.xandergos.terraindiffusionmc.pipeline.RiverCarver").getDeclaredMethod("carve", float[].class, int.class,
                int.class, int.class, int.class, int.class, RiverRouter.class);
        carve.setAccessible(true);
        Object result = carve.invoke(null, elev, size, size, i0, j0, scale, router);
        Method of = result.getClass().getDeclaredMethod("water");
        of.setAccessible(true);
        short[] water = (short[]) of.invoke(result);
        int leaks = 0, over = 0, sea = HeightConverter.convertToMinecraftHeight((short) 0, scale);
        for (int y = 1; y < size - 1; y++) {
            for (int x = 1; x < size - 1; x++) {
                int p = y * size + x;
                if (water[p] == Short.MIN_VALUE) continue;
                int top = HeightConverter.convertToMinecraftHeight(water[p], scale);
                if (top <= sea) continue;
                over++;
                boolean open = false;
                for (int o : new int[]{p - size, p + size, p - 1, p + 1}) {
                    open |= water[o] == Short.MIN_VALUE && HeightConverter.convertToMinecraftHeight((short) Math.floor(elev[o]), scale) < top;
                }
                if (open) leaks++;
            }
        }
        if (over == 0) throw new IllegalStateException("no river was carved");
        System.out.printf("%s beside the inlet: %d of %d blocks of the river's water over the sea stand open at the side%n", leaks == 0 ? "ok   " : "FAIL ", leaks, over);
        return leaks;
    }

    /** An empty course to the sea in cell (ci, cj) on made-up ground: {@code fine} at 30 m, {@code low} at 240 m. */
    static Object course(RiverRouter router, int ci, int cj, float[] fine, float[] low, float q) throws Exception {
        Class<?> gridOf = Class.forName(RiverRouter.class.getName() + "$Grid"), treeOf = Class.forName(RiverRouter.class.getName() + "$Tree"),
                polyOf = Class.forName(RiverRouter.class.getName() + "$Tree$Poly");
        int cell = HydroNetwork.CELL, pad = RiverRouter.FineGround.PAD;
        var newGrid = gridOf.getDeclaredConstructor(RiverRouter.class, float[].class, int.class, int.class, int.class);
        newGrid.setAccessible(true);
        Object grid = newGrid.newInstance(router, low, 1, ci, cj);
        Field ground = gridOf.getDeclaredField("fine"), coast = gridOf.getDeclaredField("coast");
        ground.setAccessible(true);
        ground.set(grid, new RiverRouter.FineGround(fine, ci * cell - pad, cj * cell - pad, cell + 2 * pad));
        coast.setAccessible(true);
        coast.setBoolean(grid, true);
        var newTree = treeOf.getDeclaredConstructors()[0];
        newTree.setAccessible(true);
        var newPoly = polyOf.getDeclaredConstructors()[0];
        newPoly.setAccessible(true);
        return newPoly.newInstance(newTree.newInstance(router, grid, List.of(), null, 1, q, q));
    }

    /** Native row of the coast, and column of the stream, of the made-up shores of {@link #shortOfTheSea}. */
    private static final int SHORE = 192, STREAM = 128;

    /**
     * Made-up ground (m) of native pixel (y, x) of a cell: a plain that rises 0.2 m a pixel from a straight coast, and before
     * the coast, where the stream comes down, 0: a pool 4 pixels long behind a strip of 3 pixels a metre or two high; 1: an
     * inlet one pixel wide and 8 long, which the smoothed shore closes; 2: the pool behind a ridge of 14 m; 3: a lagoon
     * of 1.5 km along the shore.
     */
    private static float shore(int kind, int y, int x) {
        int before = SHORE - 1 - y, side = Math.abs(x - STREAM);
        if (before < 0) return Math.max(-20f, 2f * before);
        float land = 1f + 0.2f * before;
        if (kind == 1) return side == 0 && before < 8 ? -2f : land + 2f;
        if (before < 3) return kind == 2 ? 14f : land;
        return before < 7 && side <= (kind == 3 ? 25 : 2) ? -1f : land;
    }

    /**
     * Streams that come to water below the sea's level a little before the sea: they run on to the sea as the blocks are drawn,
     * but for one behind a ridge too high for it and one that reaches a long lagoon, which end there.
     */
    static int shortOfTheSea() throws Exception {
        Method rivers = LocalTerrainProvider.class.getDeclaredMethod("rivers");
        rivers.setAccessible(true);
        RiverRouter router = (RiverRouter) rivers.invoke(LocalTerrainProvider.getInstance());
        String[] what = {"a pool behind a low strip", "an inlet the shore closes", "a pool behind a high ridge", "a lagoon of 1.5 km"};
        int bad = 0, ci = 4, cj = 4, cell = HydroNetwork.CELL, pad = RiverRouter.FineGround.PAD, w = cell + 2 * pad, samples = 32, px = cell / samples;
        for (int kind = 0; kind < what.length; kind++) {
            float[] fine = new float[w * w], low = new float[(samples + 2) * (samples + 2)];
            for (int y = 0; y < w; y++) for (int x = 0; x < w; x++) fine[y * w + x] = shore(kind, y - pad, x - pad);
            // (the low-frequency ground meets the sea a sample earlier, as it does on real coasts)
            for (int y = 0; y < samples + 2; y++) for (int x = 0; x < samples + 2; x++) low[y * (samples + 2) + x] = 2f * ((SHORE - 8f) / px - (y - 0.5f));
            Object poly = course(router, ci, cj, fine, low, 0.05f);
            Method add = poly.getClass().getDeclaredMethod("add", float.class, float.class, float.class, float.class, boolean.class),
                    lay = poly.getClass().getDeclaredMethod("toReaches", List.class);
            add.setAccessible(true);
            lay.setAccessible(true);
            int n = 0;
            float last = kind == 1 ? SHORE - 7.5f : SHORE - 5f;
            for (float y = 96f; y <= last + 0.01f; y += 0.5f, n++) add.invoke(poly, y / px, (STREAM + 0.5f) / px, 0.2f * (last - y), 0.05f, false);
            Field end = poly.getClass().getDeclaredField("interiorEnd");
            end.setAccessible(true);
            end.setInt(poly, n - 1);
            List<RiverRouter.Reach> out = new ArrayList<>();
            lay.invoke(poly, out);
            RiverRouter.Reach r = out.get(out.size() - 1);
            float short0 = SHORE - (r.i[r.n - 1] - ci * cell);
            boolean good = out.size() == (kind < 2 ? 2 : 1) && r.mouth && (kind < 2 ? short0 < 1.5f : short0 > 3f);
            if (!good) bad++;
            System.out.printf(Locale.ROOT, "%s %s: the stream ends %.0f m %s the coast%n", good ? "ok   " : "FAIL ", what[kind], 30f * Math.abs(short0), short0 > 0f ? "before" : "beyond");
        }
        return bad;
    }

    /**
     * Lets a river of 100 m3/s come down to a straight made-up coast and split there ({@code deltaArms}), once over an open plain
     * and once in a gorge not every arm finds its way out of, and compares what its mouths carry with what it brings.
     */
    static int splits() throws Exception {
        Method rivers = LocalTerrainProvider.class.getDeclaredMethod("rivers");
        rivers.setAccessible(true);
        RiverRouter router = (RiverRouter) rivers.invoke(LocalTerrainProvider.getInstance());
        int bad = 0, ci = KNOWN[0][0], cj = KNOWN[0][1], cell = HydroNetwork.CELL, pad = RiverRouter.FineGround.PAD, w = cell + 2 * pad, samples = 32, px = cell / samples;
        float q = 100f, coast = 24f, course = 16f;   // in samples of 240 m
        for (boolean narrow : new boolean[]{false, true}) {
            float[] fine = new float[w * w], low = new float[(samples + 2) * (samples + 2)];
            for (int y = 0; y < w; y++) for (int x = 0; x < w; x++) fine[y * w + x] = plain((y - pad + 0.5f) / px, (x - pad + 0.5f) / px, coast, course, narrow);
            for (int y = 0; y < samples + 2; y++) for (int x = 0; x < samples + 2; x++) low[y * (samples + 2) + x] = plain(y - 0.5f, x - 0.5f, coast, course, narrow);
            Object poly = course(router, ci, cj, fine, low, q);
            Class<?> polyOf = poly.getClass();
            Method add = polyOf.getDeclaredMethod("add", float.class, float.class, float.class, float.class, boolean.class),
                    split = polyOf.getDeclaredMethod("deltaArms", int.class, List.class);
            add.setAccessible(true);
            split.setAccessible(true);
            int n = 0;
            for (float r = 4f; r <= coast + 0.1f; r += 0.125f, n++) add.invoke(poly, r, course, Math.max(0f, coast - r), q, false);
            Field end = polyOf.getDeclaredField("interiorEnd");
            end.setAccessible(true);
            end.setInt(poly, n - 1);
            List<RiverRouter.Reach> out = new ArrayList<>();
            split.invoke(poly, n - 1, out);
            float sum = 0f;
            for (RiverRouter.Reach r : out) if (r.mouth) sum += mouth(r);
            boolean good = Math.abs(sum - q) <= 0.02f * q;
            if (!good) bad++;
            System.out.printf(Locale.ROOT, "%s %s: the river brings %.0f m3/s, its %d mouth(s) carry %.1f%n", good ? "ok   " : "FAIL ",
                    narrow ? "a gorge down to the coast" : "an open coast", q, out.size(), sum);
        }
        return bad;
    }

    /**
     * Finished tiles, with every step the game takes, where the courses of a cell end in the sea: a river's water stands
     * over its bed in every column, so no later step (hills, dunes, scree, the beach) has filled it up.
     */
    static int dryBeds(int ci, int cj, int most) throws Exception {
        int size = 256, scale = 8;
        java.util.Set<List<Integer>> tiles = new java.util.LinkedHashSet<>();
        for (RiverRouter.Reach r : LocalTerrainProvider.getRiverCells(ci, cj, ci + 1, cj + 1)[0].reaches) {
            if (!r.mouth) continue;
            for (int k : new int[]{r.n - 1, r.n / 2}) tiles.add(List.of(Math.floorDiv(Math.round(r.i[k] * scale), size), Math.floorDiv(Math.round(r.j[k] * scale), size)));
        }
        int river = 0, dry = 0, looked = 0;
        for (List<Integer> t : tiles) {
            if (looked++ >= most) break;
            int z = t.get(0) * size, x = t.get(1) * size;
            LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(z, x, z + size, x + size);
            if (d.water == null) continue;
            for (int y = 0; y < size; y++) {
                for (int c = 0; c < size; c++) {
                    if (d.water[y][c] == LocalTerrainProvider.HeightmapData.NO_WATER) continue;
                    river++;
                    if (HeightConverter.convertToMinecraftHeight(d.heightmap[y][c], scale) >= HeightConverter.convertToMinecraftHeight(d.water[y][c], scale)) dry++;
                }
            }
        }
        System.out.printf("%s cell %d,%d, %d finished tiles at the coast: %d of %d river columns without water over their bed%n", dry == 0 && river > 0 ? "ok   " : "FAIL ", ci, cj, Math.min(looked, most), dry, river);
        return river > 0 ? dry : 1;
    }

    /** Made-up ground (m) at a sample position: a plain a little over the river, falling to a straight coast; or a gorge 120 m wide, 30 m deep, down to the coast. */
    private static float plain(float r, float c, float coast, float course, boolean narrow) {
        if (r > coast) return Math.max(-20f, -8f * (r - coast));
        float land = 1f + coast - r;
        return narrow && Math.abs(c - course) > 0.25f ? land + 30f : land;
    }

    public static void main(String[] a) throws Exception {
        Path gameDir = Path.of(a[0]);
        int want = a.length > 1 ? Integer.parseInt(a[1]) : 6;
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

        int bad = 0, seen = 0, split = 0, lagoons = 0, leaks = sideLeaks() + splits() + shortOfTheSea() + dryBeds(KNOWN[0][0], KNOWN[0][1], 6);
        // the known cells, then those with a large river whose water goes to the sea from here
        List<int[]> look = new ArrayList<>(List.of(KNOWN));
        List<HydroNetwork.Cell> ends = new ArrayList<>();
        for (int b = 0; b < 40 && ends.size() < want; b++) {
            int i0 = 40 * (b % 8), j0 = 40 * (b / 8), n = 24;
            HydroNetwork.Cell[] cells = LocalTerrainProvider.getHydroCells(i0, j0, i0 + n, j0 + n);
            for (HydroNetwork.Cell c : cells) {
                if (ends.size() >= want || c.is(HydroNetwork.SEA) || !c.isRiver() || c.discharge() < 1.5f * LARGE) continue;
                int ri = c.receiverI() - i0, rj = c.receiverJ() - j0;
                if (ri >= 0 && rj >= 0 && ri < n && rj < n && cells[ri * n + rj].is(HydroNetwork.SEA)) ends.add(c);
            }
        }
        // (the river reaches the coast in the cell or in the one it drains to)
        for (HydroNetwork.Cell c : ends) {
            look.add(new int[]{c.ci(), c.cj()});
            look.add(new int[]{c.receiverI(), c.receiverJ()});
        }
        for (int[] c : look) {
            RiverRouter.CellRivers cell = LocalTerrainProvider.getRiverCells(c[0], c[1], c[0] + 1, c[1] + 1)[0];
            float[] delta = grown(cell, LocalTerrainProvider.getRiverCells(c[0] - 3, c[1] - 3, c[0] + 4, c[1] + 4));
            for (float[] o : outlets(cell)) {
                boolean good = o[0] > 0f && Math.abs(o[1] - o[0]) <= 0.02f * o[0];
                if (!good) bad++;
                lagoons++;
                System.out.printf(Locale.ROOT, "%s cell %d,%d: a river brings %.1f m3/s into a lagoon, its outlet carries %.1f to the sea%n", good ? "ok   " : "FAIL ", c[0], c[1], o[0], o[1]);
            }
            for (float[] r : delta != null ? List.of(delta) : rivers(cell)) {
                boolean good = Math.abs(r[1] - r[0]) <= 0.02f * r[0] && r[3] >= LOBE_LEAVES * r[0];
                seen++;
                if (r[2] > 1) split++;
                if (!good) bad++;
                System.out.printf(Locale.ROOT, "%s cell %d,%d: the river carries %.1f m3/s, its %d mouth(s) %.1f, %.1f at the ends of the lobes%n", good ? "ok   " : "FAIL ", c[0], c[1], r[0], (int) r[2], r[1], r[3]);
            }
        }
        System.out.printf("%d rivers, %d of them with several mouths, %d outlets from lagoons, %d do not carry their water to the sea%n", seen, split, lagoons, bad);
        System.exit(bad == 0 && seen > 0 && leaks == 0 ? 0 : 1);
    }
}
