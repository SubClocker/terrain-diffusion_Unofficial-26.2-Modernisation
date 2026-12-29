package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Self-checking test of the land about the mouths of rivers (run its main; no model runs, some seconds). On made-up high ground, counted in finished blocks ({@link HeightConverter}), never in metres: a river that comes over the
 * edge of the router's cell a short way before the sea is as wide on both sides of the edge, and no step stands along the edge that the
 * ground without the river has not; and beside a river's last stretch no line of columns runs across the valley's side where the river
 * may cut less deep by the shore than inland. With {@code -Dfault=true} the mouths are laid as in worlds made before
 * {@link WorldBrooks#MOUTHS}, and it has to find both.
 */
public final class MouthEdgesCheck {
    private static final int CI = 4, CJ = 4, CELL = HydroNetwork.CELL, SCALE = 8;
    /** Highest step (blocks) along a cell's edge, and furthest a column may stand off both its neighbours, beside what the ground had. */
    private static final int STEP = 2, OFF = 1;

    /** Land 60 m high to its shore, {@code inside} native pixels before the edge between the cell and the next one. */
    private record HighCoast(int inside) implements LagoonOutletCheck.Land {
        @Override
        public float at(float i, float j) {
            return j < CELL - inside ? Math.max(-20f, -3f - 0.5f * (CELL - inside - j)) : 60f;
        }
    }

    /** A lagoon behind a bar 24 pixels wide with a gap in high hills, through which its river leads. */
    private static final LagoonOutletCheck.Land GAP = (i, j) -> i >= 200f ? Math.max(-15f, -0.3f - 0.4f * (i - 200f))
            : i >= 176f ? Math.min(75f, 1f + 20f * Math.max(0f, Math.abs(j - 100f) - 6f))
            : i >= 150f && j >= 60f && j < 210f ? Math.max(-3f, -0.4f - 0.5f * Math.min(Math.min(i - 150f, 176f - i), Math.min(j - 60f, 210f - j)))
            : 0.6f + 0.1f * Math.max(0f, 150f - i);

    /** Lays the courses; made once the mod's settings are there. */
    private static RiverRouter router;

    private static int say(boolean good, String form, Object... with) {
        System.out.printf(Locale.ROOT, (good ? "ok    " : "FAIL  ") + form + "%n", with);
        return good ? 0 : 1;
    }

    private static Object field(Object of, String name) throws Exception {
        Field f = of.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }

    private static RiverRouter.FineGround ground(LagoonOutletCheck.Land land, int cj) {
        int pad = RiverRouter.FineGround.PAD, w = CELL + 2 * pad;
        return new RiverRouter.FineGround(LagoonOutletCheck.square(land, CI * CELL - pad, cj * CELL - pad, w, w), CI * CELL - pad, cj * CELL - pad, w);
    }

    /** A river of q m^3/s along the middle row of cell cj, through the columns {@code at} (native, from the cell's first), as the router lays a course: {@code fixed} vertices are the corridor over the cell's edge. */
    private static RiverRouter.Reach river(LagoonOutletCheck.Land land, int cj, float q, float[] at, int fixed, boolean mouth) throws Exception {
        Class<?> gridOf = Class.forName(RiverRouter.class.getName() + "$Grid"), treeOf = Class.forName(RiverRouter.class.getName() + "$Tree"),
                polyOf = Class.forName(RiverRouter.class.getName() + "$Tree$Poly");
        Constructor<?> gridMade = gridOf.getDeclaredConstructor(RiverRouter.class, float[].class, int.class, int.class, int.class);
        gridMade.setAccessible(true);
        int side = CELL / 8 + 2;
        Object grid = gridMade.newInstance(router, new float[side * side], 1, CI, cj);
        Field fine = gridOf.getDeclaredField("fine");
        fine.setAccessible(true);
        fine.set(grid, ground(land, cj));
        Constructor<?> treeMade = null;
        for (Constructor<?> c : treeOf.getDeclaredConstructors()) if (c.getParameterCount() == 7) treeMade = c;
        treeMade.setAccessible(true);
        Object tree = treeMade.newInstance(router, grid, List.of(), null, 1, q, q);
        Constructor<?> polyMade = polyOf.getDeclaredConstructor(treeOf);
        polyMade.setAccessible(true);
        Object poly = polyMade.newInstance(tree);
        Method add = polyOf.getDeclaredMethod("add", float.class, float.class, float.class, float.class, boolean.class),
                made = polyOf.getDeclaredMethod("reachOf", int.class, boolean.class, boolean.class, int.class);
        add.setAccessible(true);
        made.setAccessible(true);
        for (int k = 0; k < at.length; k++) add.invoke(poly, CELL / 16f, at[k] / 8f, 0f, q, mouth ? k < fixed : k >= at.length - fixed);
        RiverRouter.Reach r = (RiverRouter.Reach) made.invoke(poly, at.length, mouth, mouth, -1);
        r.kind = 1;
        return r;
    }

    /** The ground carved, with the reaches of cell cj and of the one east of it. */
    @SuppressWarnings("unchecked")
    private static float[] carved(LagoonOutletCheck.Land land, List<RiverRouter.Reach> here, List<RiverRouter.Reach> next, int i0, int j0, int h, int w, short[] water) throws Exception {
        RiverRouter with = new RiverRouter(null, null, null, 1L);
        Method made = RiverRouter.class.getDeclaredMethod("madeFor");
        Field madeFor = RiverRouter.class.getDeclaredField("madeFor");
        made.setAccessible(true);
        madeFor.setAccessible(true);
        madeFor.set(with, made.invoke(with));
        var cells = (Map<Long, RiverRouter.CellRivers>) field(with, "cache");
        for (int a = -1; a <= 1; a++)
            for (int b = -1; b <= 2; b++) {
                List<RiverRouter.Reach> own = new ArrayList<>(a != 0 || b < 0 || b > 1 ? List.of() : b == 0 ? here : next);
                Method later = RiverRouter.class.getDeclaredMethod("laterMouth", int.class, int.class, float.class);
                later.setAccessible(true);
                if (!own.isEmpty()) ValleyShape.apply(own, ground(land, CJ + b), CI - Math.floorDiv(RiverRouter.origin(CI), CELL), CJ + b - Math.floorDiv(RiverRouter.origin(CJ + b), CELL), r -> {
                    try {
                        return (boolean) later.invoke(router, CI, CJ, r.discharge[r.n - 1]);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e);
                    }
                });
                cells.put(((long) (CI + a) << 32) ^ ((CJ + b) & 0xffffffffL), new RiverRouter.CellRivers(CI + a, CJ + b, own, new ArrayList<>(), 0f, null));
            }
        Class<?> carver = Class.forName("com.github.xandergos.terraindiffusionmc.pipeline.RiverCarver");
        Method carve = carver.getDeclaredMethod("carve", float[].class, int.class, int.class, int.class, int.class, int.class, RiverRouter.class);
        carve.setAccessible(true);
        float[] elev = plain(land, i0, j0, h, w);
        System.arraycopy((short[]) LagoonOutletCheck.get(carve.invoke(null, elev, h, w, i0, j0, SCALE, with), "water"), 0, water, 0, h * w);
        return elev;
    }

    private static float[] plain(LagoonOutletCheck.Land land, int i0, int j0, int h, int w) {
        float[] g = new float[h * w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) g[y * w + x] = land.at((i0 + y + 0.5f) / SCALE - CI * CELL, (j0 + x + 0.5f) / SCALE - CJ * CELL);
        return g;
    }

    /** Tops of the finished ground, in blocks. */
    private static int[] blocks(float[] metres) {
        int[] b = new int[metres.length];
        for (int p = 0; p < b.length; p++) b[p] = HeightConverter.convertToMinecraftHeight((short) Math.floor(metres[p]), SCALE);
        return b;
    }

    /** A river of q m^3/s that comes over the cell's edge {@code inside} pixels before its mouth. */
    private static int edge(float q, int inside) throws Exception {
        LagoonOutletCheck.Land land = new HighCoast(inside);
        int n = Math.max(2, inside / 2 - 4);
        float[] at = new float[n], up = {40f, 30f, 20f, 12f, 0f};
        // (the corridor 360 m in, as the router keeps it, or as far as there is room; the last vertex is the first in the sea)
        for (int k = 0; k < n; k++) at[k] = k == 0 ? CELL : n == 2 ? CELL - inside : CELL - 12f - (k - 1) * (inside - 12f) / (n - 2);
        RiverRouter.Reach last = river(land, CJ, q, at, 2, true), before = river(land, CJ + 1, q, up, 2, false);
        int h = 1200, w = 64, i0 = CI * CELL * SCALE + CELL * SCALE / 2 - h / 2, j0 = (CJ + 1) * CELL * SCALE - w / 2, high = 0, most = 0, had = 0, wet = 0, wide = 0;
        short[] water = new short[h * w];
        int[] is = blocks(carved(land, List.of(last), List.of(before), i0, j0, h, w, water)), was = blocks(plain(land, i0, j0, h, w));
        for (int y = 0; y < h; y++) {
            int e = y * w + w / 2, s = Math.abs(is[e] - is[e - 1]);
            had = Math.max(had, Math.abs(was[e] - was[e - 1]));
            if (s > STEP) high++;
            most = Math.max(most, s);
            if (water[e - 1] != Short.MIN_VALUE) wide++;
            if (water[e] != Short.MIN_VALUE) wet++;
        }
        return say(high == 0 && Math.abs(wide - wet) <= 2 && wet > 1, "a river of %.0f m3/s, its mouth %d m behind the cell's edge: %d and %d blocks of water on the two sides of the edge, %d steps of more than %d blocks along it (the highest %d; without the river %d); half width before the edge %.0f m, behind it %.0f m, at its mouth %.0f m",
                q, 30 * inside, wide, wet, high, STEP, most, had, before.halfWidth[before.n - 1], last.halfWidth[0], last.halfWidth[last.n - 1]);
    }

    /** The valley's sides beside a river's last stretch through high land. */
    private static int sides() throws Exception {
        List<RiverRouter.Reach> all = LagoonOutletCheck.laid(GAP, false, LagoonOutletCheck.river(780f, 150.4f));
        if (all.size() != 2) return say(false, "there is no channel through the gap in the hills");
        int h = 34 * SCALE, w = 60 * SCALE, i0 = (CI * CELL + 171) * SCALE, j0 = (CJ * CELL + 70) * SCALE, off = 0, steps = 0, most = 0;
        int[] was = blocks(plain(GAP, i0, j0, h, w)), is = blocks(carved(GAP, List.of(all.get(1)), List.of(), i0, j0, h, w, new short[h * w]));
        for (int y = 1; y < h - 1; y++)
            for (int x = 1; x < w - 1; x++) {
                int p = y * w + x;
                if (is[p] == was[p] && is[p + w] == was[p + w]) continue;
                int o = off(is, p, w) - off(was, p, w), s = Math.abs(is[p] - is[p + w]) - Math.abs(was[p] - was[p + w]);
                if (o > OFF) off++;
                if (s > STEP) steps++;
                most = Math.max(most, s);
            }
        return say(off == 0 && steps == 0, "beside the channel through the hills %d columns stand more than %d block off both neighbours, %d steps are more than %d blocks higher than the ground had them (the highest %d)", off, OFF, steps, STEP, most);
    }

    /** How far (blocks) column p stands above or below both its neighbours, along the row, the column or a diagonal. */
    private static int off(int[] h, int p, int w) {
        int most = 0;
        for (int d : new int[]{1, w, w + 1, w - 1}) most = Math.max(most, Math.max(Math.min(h[p] - h[p - d], h[p] - h[p + d]), Math.min(h[p - d] - h[p], h[p + d] - h[p])));
        return most;
    }

    public static void main(String[] args) throws Exception {
        LagoonOutletCheck.start(null);
        WorldBrooks.set(Boolean.getBoolean("fault") ? WorldBrooks.THROUGH_PONDS : WorldBrooks.CURRENT);
        router = new RiverRouter(LagoonOutletCheck.network(), null, (i0, j0, i1, j1) -> {
            throw new IllegalStateException();
        }, 1L);
        int bad = edge(780f, 12) + edge(780f, 50) + edge(200f, 25) + edge(20f, 20) + sides();
        System.out.println(bad == 0 ? "all good" : bad + " failed");
        if (bad > 0) System.exit(1);
    }

    private MouthEdgesCheck() {
    }
}
