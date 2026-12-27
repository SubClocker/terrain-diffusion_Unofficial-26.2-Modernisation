package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.lang.ref.WeakReference;
import java.util.stream.IntStream;

/**
 * Over how much land the winds come to a place of a planet: the share of land to the west and to the east along its
 * parallel, what is near counting most (weight {@code exp(-distance / 1500 km)}, true ground distances). With the climate's
 * own numbers it tells the west side of a continent, where storms bring the rain in winter, from the east side with its
 * summer monsoon ({@link RainSeason}).
 *
 * <p>From the planet's map of land and sea, for the whole planet at once when it is first asked for. Endless worlds have
 * none: what lies thousands of kilometres up the wind is not known there until someone goes and looks.
 */
public final class LandWind {
    /** Distance (km) over which land counts. */
    static final double REACH_KM = 1500;
    /** Coarse cells between the points of the grid. */
    private static final int STEP = 12, W = WorldPlanet.PERIOD_CELLS / STEP, H = 2 * WorldPlanet.POLE_CELLS / STEP + 1;

    private static volatile LandWind last;

    private final WeakReference<PlanetMap> map;
    private final byte[] west = new byte[W * H], east = new byte[W * H];

    public LandWind(PlanetMap map) {
        this.map = new WeakReference<>(map);
        IntStream.range(0, H).parallel().forEach(j -> {
            boolean[] land = new boolean[W];
            double row = j * STEP - WorldPlanet.POLE_CELLS, wide = Math.max(0.05, WorldPlanet.areaWeight(WorldPlanet.latitudeOfRow(row)));
            for (int i = 0; i < W; i++) land[i] = map.hintLand(i * STEP, row);
            double keeps = Math.exp(-STEP * WorldPlanet.periodMetres() / WorldPlanet.PERIOD_CELLS / 1000 * wide / REACH_KM);
            run(land, keeps, west, j * W, false);
            run(land, keeps, east, j * W, true);
        });
    }

    /** One parallel, twice round: each point keeps what the last one had and adds the land between them. */
    private static void run(boolean[] land, double keeps, byte[] to, int at, boolean back) {
        double v = 0.5;
        for (int k = 0; k < 3 * W; k++) {
            int i = back ? W - 1 - k % W : k % W, before = Math.floorMod(back ? i + 1 : i - 1, W);
            v = keeps * v + (1 - keeps) * ((land[i] ? 0.5 : 0) + (land[before] ? 0.5 : 0));
            if (k >= 2 * W) to[at + i] = (byte) Math.round(255 * v);
        }
    }

    /** The current planet's, or null in endless worlds. */
    static LandWind get() {
        if (!WorldPlanet.active()) return null;
        PlanetMap m = LocalTerrainProvider.planetMap();
        if (m == null) return null;
        LandWind l = last;
        if (l != null && l.map.refersTo(m)) return l;
        synchronized (LandWind.class) {
            if (last == null || !last.map.refersTo(m)) last = new LandWind(m);
            return last;
        }
    }

    /**
     * Works the current planet's out on a thread of its own, as its world is opened: the land of the whole planet takes some
     * time, and the first question about the weather comes on the server's thread as the first player enters.
     */
    static void ahead() {
        if (!WorldPlanet.active()) return;
        Thread t = new Thread(LandWind::get, "land-wind-ahead");
        t.setDaemon(true);
        t.start();
    }

    private static final float[] NONE = {Float.NaN, Float.NaN};

    /** {west, east} at world metres (x, z); NaN in endless worlds. */
    public static float[] at(double xM, double zM) {
        LandWind l = get();
        if (l == null) return NONE;
        double[] c = WorldPlanet.canonical(xM / WorldPlanet.metresPerBlock(), zM / WorldPlanet.metresPerBlock());
        double k = WorldPlanet.PERIOD_CELLS / (double) WorldPlanet.periodBlocks();
        return new float[]{l.west(c[0] * k, c[1] * k), l.east(c[0] * k, c[1] * k)};
    }

    public float west(double col, double row) {
        return at(west, col, row);
    }

    public float east(double col, double row) {
        return at(east, col, row);
    }

    private static float at(byte[] g, double col, double row) {
        double x = col / STEP, y = Math.max(0, Math.min(H - 1.001, (row + WorldPlanet.POLE_CELLS) / STEP));
        int i = (int) Math.floor(x), j = (int) y, a = Math.floorMod(i, W), b = Math.floorMod(i + 1, W);
        float u = (float) (x - i), v = (float) (y - j);
        return ((1 - v) * ((1 - u) * (g[j * W + a] & 255) + u * (g[j * W + b] & 255))
                + v * ((1 - u) * (g[j * W + W + a] & 255) + u * (g[j * W + W + b] & 255))) / 255f;
    }
}
