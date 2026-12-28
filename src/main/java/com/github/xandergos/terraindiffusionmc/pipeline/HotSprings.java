package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldSprings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The hot springs of the open world on its finished ground: {@link SpringField} says which, {@link SpringPlace} where, {@link SpringPool} how they lie. */
public final class HotSprings {
    private static final Logger LOG = LoggerFactory.getLogger(HotSprings.class);

    private HotSprings() {
    }

    /** A spring where it comes up, and its pool. */
    public record Found(SpringField.Spring spring, SpringPool pool) {
        /** What the pool or its runnel makes of a column, or null. */
        public SpringPool.Cell at(int x, int z) {
            return pool.cells.get(SpringPool.key(x, z));
        }
    }

    /** The middle block of a pixel, counted in the tiles' round, and the year's mean warmth (degC) there reckoned down to the sea. */
    private record Pixel(boolean none, int x, int z, double yearAtSea) {
        boolean near(int x0, int z0, int x1, int z1, int back, int far) {
            long px = (long) x + back;
            return !none && px >= (long) x0 - far && px <= (long) x1 + far && z >= (long) z0 - far && z <= (long) z1 + far;
        }
    }

    /** By {@link SpringField.Spring#id}. */
    private static final Map<Long, Pixel> PIXELS = WorldCaches.kept(bounded(1024));
    /** The springs looked for so far, by their id, or {@link #LEFT_OUT}. */
    private static final Map<Long, Object> FOUND = WorldCaches.kept(bounded(256));
    private static final Object LEFT_OUT = new Object();

    private static <V> Map<Long, V> bounded(int most) {
        return new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, V> e) {
                return size() > most;
            }
        };
    }

    /** Metres from the planet's round tiles are made in to that of the spring; 0 in endless worlds. */
    static double round(SpringField.Spring s) {
        if (!SpringField.world().planet) return 0;
        long cj = (long) Math.floor(s.x() / SpringField.SQUARE_M);
        return (cj - (Math.floorMod(cj + PlanetMap.NC / 2, (long) PlanetMap.NC) - PlanetMap.NC / 2)) * SpringField.SQUARE_M;
    }

    private static double metres() {
        return SpringField.SQUARE_M / HydroNetwork.CELL / WorldScaleManager.getCurrentScale();
    }

    /** The spring's pixel. Waits for the terrain's thread. */
    private static Pixel pixel(SpringField.Spring s) throws Exception {
        synchronized (PIXELS) {
            Pixel p = PIXELS.get(s.id());
            if (p != null) return p;
        }
        int number = WorldCaches.number(), scale = WorldScaleManager.getCurrentScale();
        double x = s.x() - round(s);
        SpringPlace.Square q = LocalTerrainProvider.getSpringSquare((int) Math.floor(s.z() / SpringField.SQUARE_M), (int) Math.floor(x / SpringField.SQUARE_M));
        int p = SpringPlace.pixel(s.kind(), x, s.z(), SpringField.world().trace(s), q);
        Pixel at = p == SpringPlace.NONE ? new Pixel(true, 0, 0, 0)
                : new Pixel(false, SpringPlace.block(q.cj(), p % HydroNetwork.CELL, scale), SpringPlace.block(q.ci(), p / HydroNetwork.CELL, scale), q.yearAtSea());
        WorldCaches.put(PIXELS, s.id(), at, number);
        return at;
    }

    /** The spring on its ground in the round of the tiles, or null where nothing fits. Waits for the terrain. */
    static Found find(SpringField.Spring s) throws Exception {
        synchronized (FOUND) {
            Object f = FOUND.get(s.id());
            if (f != null) return f instanceof Found g ? g : null;
        }
        int number = WorldCaches.number();
        Pixel p = pixel(s);
        Found f = null;
        if (!p.none) {
            double m = metres();
            SpringPlace.Column c = SpringPlace.column(p.x, p.z, m, SpringPlace.TILES);
            SpringPool pool = c == null ? null : SpringPool.plan(c, m, GROUND);
            if (pool != null) {
                double x = (c.x() + 0.5) * m, z = (c.z() + 0.5) * m;
                f = new Found(SpringField.world().placed(s, x, z, c.height(), p.yearAtSea), pool);
            }
        }
        LOG.info("Hot spring near x={} z={}: {}", (long) (s.x() / metres()), (long) (s.z() / metres()), f == null ? "nothing fits, left out"
                : String.format(java.util.Locale.ROOT, "%.0f degC, %.1f l/s at x=%d z=%d", f.spring.tempC(), f.spring.litresPerSecond(), (long) Math.floor(f.spring.x() / metres()), (long) Math.floor(f.spring.z() / metres())));
        WorldCaches.put(FOUND, s.id(), f == null ? LEFT_OUT : f, number);
        return f;
    }

    /** The heights of finished tiles in blocks. */
    private static final SpringPool.Ground GROUND = new SpringPool.Ground() {
        @Override
        public int top(int x, int z) {
            return HeightConverter.convertToMinecraftHeight((short) SpringPlace.TILES.height(x, z));
        }

        @Override
        public int water(int x, int z) {
            int w = SpringPlace.TILES.surface(x, z), sea = HeightConverter.seaLevel();
            if (w != SpringPlace.Blocks.DRY) return Math.max(top(x, z), HeightConverter.convertToMinecraftHeight((short) w));
            return top(x, z) < sea ? sea : SpringPool.DRY;
        }
    };

    /**
     * The springs whose pool or runnel may cross these blocks (x1 and z1 included). Waits for the terrain, but only where a
     * square has a spring, one in some two hundred: for the chunks being made and for work aside.
     */
    public static List<Found> near(int x0, int z0, int x1, int z1) throws Exception {
        if (!WorldSprings.on()) return List.of();
        double m = metres();
        int far = SpringPool.reach(m);
        List<Found> out = null;
        for (SpringField.Spring s : around(x0 - far, z0 - far, x1 + far, z1 + far)) {
            if (!pixel(s).near(x0, z0, x1, z1, (int) Math.round(round(s) / m), far)) continue;
            Found f = find(s);
            if (f == null) continue;
            if (out == null) out = new ArrayList<>(1);
            out.add(f);
        }
        return out == null ? List.of() : out;
    }

    /** The springs of the squares these blocks lie in. */
    private static List<SpringField.Spring> around(int x0, int z0, int x1, int z1) {
        double side = SpringField.SQUARE_M / metres();
        SpringField.World w = SpringField.world();
        List<SpringField.Spring> all = new ArrayList<>(0);
        for (long i = (long) Math.floor(z0 / side); i <= (long) Math.floor(z1 / side); i++)
            for (long j = (long) Math.floor(x0 / side); j <= (long) Math.floor(x1 / side); j++) all.addAll(w.springs(j, i));
        return all;
    }

    /** Springs being looked for by {@link #warmth} on a thread of their own. */
    private static final Set<Long> ASKED = ConcurrentHashMap.newKeySet();

    static {
        WorldCaches.also(HotSprings.class, "ASKED", ASKED::clear);
    }

    /**
     * Warmth (degC) of the water in this column if it is a hot spring's, else NaN; {@link Double#POSITIVE_INFINITY} as long as
     * nobody knows, which is found out aside. Never waits.
     */
    public static double warmth(int x, int z) {
        if (!WorldSprings.on()) return Double.NaN;
        if (!SpringField.ready()) return Double.POSITIVE_INFINITY;
        int far = SpringPool.reach(metres());
        double t = Double.NaN;
        for (SpringField.Spring s : around(x, z, x, z)) {
            Pixel p;
            Object f;
            synchronized (PIXELS) {
                p = PIXELS.get(s.id());
            }
            synchronized (FOUND) {
                f = FOUND.get(s.id());
            }
            int back = (int) Math.round(round(s) / metres());
            if (f instanceof Found g) {
                SpringPool.Cell c = g.at(x - back, z);
                if (c != null && c.part() != SpringPool.Part.BANK) return g.spring.tempC();
            } else if (f == null && (p == null || p.near(x, z, x, z, back, far))) {
                t = Double.POSITIVE_INFINITY;
                if (ASKED.add(s.id())) Thread.ofPlatform().daemon().name("terrain-diffusion-hot-spring").start(() -> {
                    try {
                        find(s);
                    } catch (Exception e) {
                        LOG.warn("A hot spring could not be placed", e);
                    } finally {
                        ASKED.remove(s.id());
                    }
                });
            }
        }
        return t;
    }
}
