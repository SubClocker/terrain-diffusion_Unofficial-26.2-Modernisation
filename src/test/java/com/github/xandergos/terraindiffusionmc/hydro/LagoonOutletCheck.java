package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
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

/**
 * Self-checking test of the outlets large rivers hold open from a lagoon to the sea ({@link LagoonOutlet}; run its main,
 * argument GAMEDIR as for the golden check; no model runs, a few seconds). On made-up ground: a lagoon that low sand shuts off from the sea gets one outlet, however many rivers
 * run into it, with the water of them all; one that is open to the sea anywhere, or too long to tell, gets none, and neither
 * does one behind high dunes, a small river's, or that of a mouth that keeps its older form. And as the blocks are carved, the
 * river's current runs on through the outlet from shore to shore, its bed meets that of the lagoon and of the sea without a
 * step of more than a block, and no water stands above the sea.
 */
public final class LagoonOutletCheck {
    private static final int CI = 4, CJ = 4, CELL = HydroNetwork.CELL, SCALE = 8;
    /** Rows of the cell where the lagoon begins and ends, and where the sea begins; the first column of the lagoon. */
    private static final int TOP = 150, BAR = 176, SEA = 200, LEFT = 60;

    /** Made-up ground. */
    interface Land {
        /** Ground (m) at row i, column j of the cell. */
        float at(float i, float j);
    }

    /** @param ends column (counted from the cell's first) where the lagoon ends @param gap column of a way through the bar, or -1 @param high the bar's height (m), negative: that of a ridge 90 m wide on it */
    private record Shore(int ends, int gap, float high, int hill) implements Land {
        @Override
        public float at(float i, float j) {
            if (i >= SEA) return Math.max(-15f, -0.3f - 0.4f * (i - SEA));
            if (gap >= 0 && Math.abs(j - gap) < 6f && i >= TOP) return -3f;
            if (i >= BAR && j < hill) return Math.min(30f, 3f + 9f * (hill - j));
            if (i >= BAR && high < 0f) return i < BAR + 3 ? -high : 0.3f;   // (a flat bar with a narrow ridge on it)
            if (i >= BAR) return high * (0.35f + 0.65f * Math.min(1f, Math.abs(j - 100f) / 50f)) * Math.min(1f, 0.5f + 0.25f * Math.min(i - BAR, SEA - i));
            if (i >= TOP && j >= LEFT && j < ends) return Math.max(-3f, -0.4f - 0.5f * Math.min(Math.min(i - TOP, BAR - i), Math.min(j - LEFT, ends - j)));
            return 0.6f + 0.1f * Math.max(0f, TOP - i);
        }
    }

    private static final Shore CLOSED = new Shore(210, -1, 1.2f, -1);

    /** A river of {@code q} m3/s down column j of the cell into the lagoon. */
    static RiverRouter.Reach river(float q, float j) {
        int n = 60;
        float[] i = new float[n], c = new float[n], level = new float[n], half = new float[n], depth = new float[n], bank = new float[n], limit = new float[n],
                along = new float[n], detail = new float[n], w = new float[n];
        int fi = RiverRouter.origin(CI), fj = RiverRouter.origin(CJ);
        for (int k = 0; k < n; k++) {
            i[k] = CI * CELL - fi + TOP + 1f - (n - 1 - k);
            c[k] = CJ * CELL - fj + j;
            along[k] = 30f * k;
            level[k] = 0.05f * (n - 1 - k);
            half[k] = RiverRouter.halfWidthM(q);
            depth[k] = HydroNetwork.depth(q);
            bank[k] = RiverRouter.bankM(half[k]);
            limit[k] = 400f;
            detail[k] = 1f;
            w[k] = q;
        }
        RiverRouter.Reach r = new RiverRouter.Reach(i, c, level, half, depth, bank, limit, true, along, null, null, detail);
        r.discharge = w;
        r.kind = 1;
        return r;
    }

    static float[] square(Land s, int i0, int j0, int h, int w) {
        float[] g = new float[h * w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) g[y * w + x] = s.at(i0 + y + 0.5f - CI * CELL, j0 + x + 0.5f - CJ * CELL);
        return g;
    }

    /** A drainage network over land 20 m high before the coast, mild and moist. */
    static HydroNetwork network() {
        return new HydroNetwork((i0, j0, i1, j1) -> {
            int h = i1 - i0, w = j1 - j0;
            float[] d = new float[7 * h * w];
            for (int c = 0; c < h * w; c++) {
                float up = i0 + c / w > CI ? -4f : 4.5f;   // (signed square roots of the ground and of its low places)
                d[c] = d[h * w + c] = up;
                d[2 * h * w + c] = 12f;
                d[4 * h * w + c] = 800f;
                d[6 * h * w + c] = 1f;
            }
            return new FloatTensor(new int[]{7, h, w}, d);
        }, 1L);
    }

    /** The reaches of the cell with what {@code lagoonOutlets} adds to them. */
    static List<RiverRouter.Reach> laid(Land s, boolean old, RiverRouter.Reach... rivers) throws Exception {
        RiverRouter router = new RiverRouter(network(), null, (i0, j0, i1, j1) -> square(s, i0, j0, i1 - i0, j1 - j0), 1L);
        router.setDeltas(new RiverRouter.Deltas() {
            @Override
            public RiverRouter.CellRivers finish(RiverRouter.CellRivers r) {
                return r;
            }

            @Override
            public boolean old(int ci, int cj) {
                return old;
            }
        });
        Class<?> gridOf = Class.forName(RiverRouter.class.getName() + "$Grid");
        var made = gridOf.getDeclaredConstructor(RiverRouter.class, float[].class, int.class, int.class, int.class);
        made.setAccessible(true);
        int side = CELL / 8 + 2, pad = RiverRouter.FineGround.PAD;
        Object grid = made.newInstance(router, new float[side * side], 1, CI, CJ);
        Field ground = gridOf.getDeclaredField("fine"), coast = gridOf.getDeclaredField("coast");
        ground.setAccessible(true);
        coast.setAccessible(true);
        ground.set(grid, new RiverRouter.FineGround(square(s, CI * CELL - pad, CJ * CELL - pad, CELL + 2 * pad, CELL + 2 * pad), CI * CELL - pad, CJ * CELL - pad, CELL + 2 * pad));
        coast.setBoolean(grid, true);
        List<RiverRouter.Reach> all = new ArrayList<>(List.of(rivers));
        Method m = RiverRouter.class.getDeclaredMethod("lagoonOutlets", gridOf, List.class);
        m.setAccessible(true);
        m.invoke(router, grid, all);
        return all;
    }

    private static int count(String what, int wanted, List<RiverRouter.Reach> all, int rivers) {
        int n = all.size() - rivers;
        System.out.printf(Locale.ROOT, "%s %s: %d outlet(s)%n", n == wanted ? "ok   " : "FAIL ", what, n);
        return n == wanted ? 0 : 1;
    }

    private static int say(boolean good, String form, Object... with) {
        System.out.printf(Locale.ROOT, (good ? "ok    " : "FAIL  ") + form + "%n", with);
        return good ? 0 : 1;
    }

    /** Whether the outlet, over the bar, leaves a hill west of column {@code hill} standing. */
    private static int clear(RiverRouter.Reach o, int hill) {
        float near = Float.MAX_VALUE;
        int fi = CI * CELL - RiverRouter.origin(CI), fj = CJ * CELL - RiverRouter.origin(CJ);
        for (int k = 0; k < o.n; k++) if (o.i[k] - fi > BAR && o.i[k] - fi < SEA) near = Math.min(near, 30f * (o.j[k] - fj - hill) - o.halfWidth[k]);
        return say(near > -30f, "between its shore and the hill's foot there are at least %.0f m", near);
    }

    /** The outlet's course: from the lagoon to the sea where the bar is lowest, level with the sea, with the water of all rivers. */
    private static int course(RiverRouter.Reach o, float q) {
        int bad = 0, e = o.n - 1, fi = CI * CELL - RiverRouter.origin(CI), fj = CJ * CELL - RiverRouter.origin(CJ);
        bad += say(CLOSED.at(o.i[0] - fi, o.j[0] - fj) < 0f && o.i[0] - fi < BAR, "it begins in the lagoon, at row %.1f", o.i[0] - fi);
        bad += say(o.i[e] - fi > SEA, "it ends in the sea, at row %.1f", o.i[e] - fi);
        float off = 0f, high = 0f, least = Float.MAX_VALUE;
        for (int k = 0; k < o.n; k++) {
            float g = CLOSED.at(o.i[k] - fi, o.j[k] - fj);
            high = Math.max(high, o.level[k]);
            if (g < 0f) continue;
            off = Math.max(off, Math.abs(o.j[k] - fj - 100f));
            least = Math.min(least, o.depth[k]);
        }
        bad += say(off < 25f, "over the bar it runs at most %.0f m beside its lowest place", 30f * off);
        bad += say(high == 0f, "its water stands at most %.2f m over the sea", high);
        bad += say(least >= LagoonOutlet.DEPTH_M, "over the bar it is at least %.1f m deep", least);
        bad += say(Math.abs(o.discharge[0] - q) < 0.01f && Math.abs(o.discharge[e] - q) < 0.01f, "it carries %.0f of %.0f m3/s", o.discharge[e], q);
        return bad;
    }

    /** The outlet as the blocks are carved. */
    @SuppressWarnings("unchecked")
    private static int blocks(List<RiverRouter.Reach> all) throws Exception {
        int pad = RiverRouter.FineGround.PAD, w = CELL + 2 * pad, bad = 0;
        List<RiverRouter.Reach> shaped = new ArrayList<>(all);
        ValleyShape.apply(shaped, new RiverRouter.FineGround(square(CLOSED, CI * CELL - pad, CJ * CELL - pad, w, w), CI * CELL - pad, CJ * CELL - pad, w), CI - Math.floorDiv(RiverRouter.origin(CI), CELL), CJ - Math.floorDiv(RiverRouter.origin(CJ), CELL), r -> true);
        RiverRouter.Reach o = shaped.get(shaped.size() - 1);
        RiverRouter router = new RiverRouter(null, null, null, 1L);
        Method made = RiverRouter.class.getDeclaredMethod("madeFor");
        Field madeFor = RiverRouter.class.getDeclaredField("madeFor"), cache = RiverRouter.class.getDeclaredField("cache");
        made.setAccessible(true);
        madeFor.setAccessible(true);
        cache.setAccessible(true);
        madeFor.set(router, made.invoke(router));
        var cells = (java.util.Map<Long, RiverRouter.CellRivers>) cache.get(router);
        for (int a = -1; a <= 1; a++)
            for (int b = -1; b <= 1; b++)
                cells.put(((long) (CI + a) << 32) ^ ((CJ + b) & 0xffffffffL), new RiverRouter.CellRivers(CI + a, CJ + b, a == 0 && b == 0 ? shaped : new ArrayList<>(), new ArrayList<>(), 0f, null));
        int fi = RiverRouter.origin(CI), fj = RiverRouter.origin(CJ), corner = CI * CELL - fi;
        int rows = (SEA - BAR + 50) * SCALE, cols = 60 * SCALE, i0 = (CI * CELL + BAR - 25) * SCALE, j0 = (CJ * CELL + 70) * SCALE, rr = rows + 2, cc = cols + 2;
        float[] elev = new float[rr * cc], ground = new float[rr * cc];
        for (int y = 0; y < rr; y++) for (int x = 0; x < cc; x++) ground[y * cc + x] = elev[y * cc + x] = CLOSED.at((i0 - 1 + y + 0.5f) / SCALE - CI * CELL, (j0 - 1 + x + 0.5f) / SCALE - CJ * CELL);
        Class<?> carver = Class.forName("com.github.xandergos.terraindiffusionmc.pipeline.RiverCarver");
        Method carve = carver.getDeclaredMethod("carve", float[].class, int.class, int.class, int.class, int.class, int.class, RiverRouter.class);
        carve.setAccessible(true);
        Object result = carve.invoke(null, elev, rr, cc, i0 - 1, j0 - 1, SCALE, router);
        short[] water = (short[]) get(result, "water"), flow = (short[]) get(result, "flow");
        byte[] speed = (byte[]) get(result, "speed");
        float[] tile = new float[rows * cols];
        for (int y = 0; y < rows; y++) System.arraycopy(elev, (y + 1) * cc + 1, tile, y * cols, cols);
        Method deepen = null;
        for (Method m : carver.getDeclaredMethods()) if (m.getName().equals("deepen")) deepen = m;
        deepen.setAccessible(true);
        deepen.invoke(null, tile, rows, cols, result, SCALE, null);
        int sea = HeightConverter.convertToMinecraftHeight((short) 0, SCALE), over = 0, land = 0, still = 0, shallow = 0, worst = 0;
        for (int p = 0; p < rr * cc; p++) if (water[p] != Short.MIN_VALUE && HeightConverter.convertToMinecraftHeight(water[p], SCALE) > sea) over++;
        // along the middle of the channel and half way to its banks, from end to end
        for (float side : new float[]{-0.5f, 0f, 0.5f}) {
            int last = Integer.MIN_VALUE;
            for (int k = 0; k + 1 < o.n; k++) {
                float di = o.i[k + 1] - o.i[k], dj = o.j[k + 1] - o.j[k], l = (float) Math.hypot(di, dj) + 1e-6f, off = side * o.halfWidth[k] / RiverRouter.RES;
                for (float t = 0f; t < 1f; t += 0.06f) {
                    int y = (int) Math.floor((o.i[k] + t * di + fi + off * dj / l) * SCALE) - i0, x = (int) Math.floor((o.j[k] + t * dj + fj - off * di / l) * SCALE) - j0;
                    if (y < 0 || x < 0 || y >= rows || x >= cols) continue;
                    int top = HeightConverter.convertToMinecraftHeight((short) Math.floor(tile[y * cols + x]), SCALE), q = (y + 1) * cc + x + 1;
                    if (Boolean.getBoolean("profile")) System.out.printf(Locale.ROOT, "ok  P %.1f row %.2f along %.0f ground %.2f carved %.2f laid %.2f y %d water %d hw %.0f dep %.1f cut %.1f%n", side, (i0 + y + 0.5f) / SCALE - CI * CELL, o.along[k], ground[q], elev[q], tile[y * cols + x], top - sea, water[q], o.halfWidth[k], o.depth[k], o.cut[k]);
                    if (last != Integer.MIN_VALUE) worst = Math.max(worst, Math.abs(top - last));
                    last = top;
                    if (ground[q] < 0f) continue;
                    land++;
                    if (water[q] == Short.MIN_VALUE || (flow[q] & 0xff) < 2 || speed[q] == 0) still++;
                    if (side == 0f && top > sea - 2 && o.i[k] - corner > BAR + 2f && o.i[k] - corner < SEA - 2f) shallow++;
                }
            }
        }
        bad += say(over == 0, "columns with water above the sea: %d", over);
        bad += say(land > 100 && still == 0, "places in the channel over the bar without a current: %d of %d", still, land);
        bad += say(shallow == 0, "places in its middle less than two blocks deep, 60 m and more from both shores: %d", shallow);
        bad += say(worst <= 1, "largest step of the bed along it, from the lagoon to the sea: %d block(s)", worst);
        return bad;
    }

    static Object get(Object of, String what) throws Exception {
        Method m = of.getClass().getDeclaredMethod(what);
        m.setAccessible(true);
        return m.invoke(of);
    }

    /** The mod as in an endless world at {@link #SCALE}, without a game or models. {@code gameDir} null: a folder of its own, that is removed again. */
    static void start(Path gameDir) throws Exception {
        if (gameDir == null) {
            com.github.xandergos.terraindiffusionmc.pipeline.WorldCachesCheck.game();
        } else {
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
        }
        Field scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, SCALE);
        ContinentSize.set(ContinentSize.DEFAULT);
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, SCALE);
    }

    public static void main(String[] args) throws Exception {
        start(Path.of(args[0]));

        int bad = 0;
        List<RiverRouter.Reach> one = laid(CLOSED, false, river(780f, 150.4f));
        bad += count("a lagoon low sand shuts off", 1, one, 1);
        if (one.size() == 2) {
            bad += course(one.get(1), 780f);
            bad += blocks(one);
        }
        List<RiverRouter.Reach> two = laid(CLOSED, false, river(300f, 150.4f), river(200f, 190.4f));
        bad += count("two rivers into one lagoon", 1, two, 2);
        if (two.size() == 3) bad += say(Math.abs(two.get(2).discharge[0] - 500f) < 0.01f, "it carries the water of both: %.0f m3/s", two.get(2).discharge[0]);
        bad += count("open to the sea 2 km beyond the cell", 0, laid(new Shore(340, 325, 1.2f, -1), false, river(780f, 150.4f)), 1);
        bad += count("too long to see its end", 0, laid(new Shore(900, -1, 1.2f, -1), false, river(780f, 150.4f)), 1);
        bad += count("behind dunes of 12 m", 0, laid(new Shore(210, -1, 12f, -1), false, river(780f, 150.4f)), 1);
        bad += count("behind a narrow ridge of 5 m", 0, laid(new Shore(210, -1, -5f, -1), false, river(780f, 150.4f)), 1);
        bad += count("behind a narrow ridge of 3 m", 1, laid(new Shore(210, -1, -3f, -1), false, river(780f, 150.4f)), 1);
        List<RiverRouter.Reach> beside = laid(new Shore(210, -1, 1.2f, 99), false, river(780f, 150.4f));
        bad += count("beside a hill of 30 m", 1, beside, 1);
        if (beside.size() == 2) bad += clear(beside.get(1), 99);
        bad += count("a river of 30 m3/s", 0, laid(CLOSED, false, river(30f, 150.4f)), 1);
        bad += count("a mouth that keeps its older form", 0, laid(CLOSED, true, river(780f, 150.4f)), 1);
        System.out.println(bad == 0 ? "all good" : bad + " failed");
        if (bad > 0) System.exit(1);
    }

    private LagoonOutletCheck() {
    }
}
