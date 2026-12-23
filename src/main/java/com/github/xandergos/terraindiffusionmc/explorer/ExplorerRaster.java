package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.weather.GlobalWeatherField;
import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Everything a map pixel shows, gathered for a list of positions: the data side of the explorer's server-side
 * renderer ({@link ExplorerPaint}), shared by the map tiles of the new layers, the globe and world-map textures and the
 * exports. A pixel is a position in native pixels (row i follows z, column j follows x; world metres = native x 30 m)
 * and the data come from one of three levels of detail:
 * <ul>
 *   <li>{@link Detail#PLANET}: the planet grid ({@link ExplorerPlanet}, 3 coarse cells a pixel), planet worlds only;</li>
 *   <li>{@link Detail#CLIMATE}: the explorer's climate tiles (one coarse cell, 7.68 km);</li>
 *   <li>{@link Detail#NATIVE}: the detail tiles at a level (the carved ground, rivers, lakes and biomes).</li>
 * </ul>
 * Each level only reads the explorer's caches or asks for tiles through them, so the pipeline runs one job at a time on
 * its inference thread as for the map.
 */
final class ExplorerRaster {
    private ExplorerRaster() {}

    static final double M_PER_NATIVE = WorldPipelineModelConfig.nativeResolution();
    static final int CELL = 256;

    enum Detail { PLANET, CLIMATE, NATIVE }

    /** What a request needs gathered. */
    static final int TERRAIN = 1, CLIMATE = 2, BIOME = 4, WEATHER = 8, SUN = 16, TECT = 32, ROCK = 64,
            /** The planet's features (landmasses, basins, drainage; {@link ExplorerFeatures}). */ FEAT = 128,
            /** The sun's latitude of each pixel (planets: the latitude; endless worlds: SunField's effective one). */ LAT = 256;

    /** Province codes of {@link BiomeClassifier.Province} (+1; 0 none). */
    static final BiomeClassifier.Province[] PROVINCES = BiomeClassifier.Province.values();

    /** Per-pixel data; arrays are null when not gathered. Positions NaN are off the map. */
    static final class Raster {
        final int n;
        final double[] ni, nj;
        final boolean[] valid;
        float[] lat, lon;
        float[] elev, gx, gz;
        boolean[] coast;
        float[] temp, amp, tstd, precip, pcv;
        short[] biome;
        /**
         * Where no biome is known (coarse views, detail tiles without their biome tile): the satellite and physical
         * colours of the ground the game's classifier gives the place ({@link ExplorerVegetation}); NONE at sea.
         */
        int[] vegSat, vegPhys;
        byte[] water;
        // weather now
        float[] t2, wu, wv, low, mid, high, form, lens, fog, rain, thunder, press;
        byte[] ptype, wsrc;
        float[] sunE, sunN, sunU, sunAlt;
        /** Direct light that gets past the ground towards the sun and the north-west light ({@link ExplorerShadows}); null: not cast. */
        float[] castSun, castNw;
        /** The clouds where the sun's ray to this ground crosses them (about 2 km up), and that point's offset (m). */
        float[] sLow, sMid, sHigh, sForm, sThunder, sRain, sdx, sdz;
        // geology
        short[] plate;
        boolean[] plateCont;
        float[] age, rate;
        byte[] boundary, province;
        // features and latitude
        ExplorerFeatures.Features feat;
        float[] phi;
        /** Metres per pixel (the ground a pixel covers, for the sub-grid cloud texture). */
        float pixelM = 1000f;
        Detail detail;
        int level;

        Raster(int n) {
            this.n = n;
            ni = new double[n];
            nj = new double[n];
            valid = new boolean[n];
        }
    }

    // =========================================================================
    // Planet grid
    // =========================================================================

    /** The planet grid in physical units, bilinear by latitude and longitude. */
    static final class PlanetGrid {
        static final int ELEV = 0, TEMP = 1, TSTD = 2, PRECIP = 3, PCV = 4;
        private static volatile PlanetGrid cached;
        private static volatile String cachedKey;
        final int w, h;
        final float[][] ch;

        private PlanetGrid(short[][] s) {
            w = ExplorerPlanet.GW;
            h = ExplorerPlanet.GH;
            ch = new float[5][];
            float[] mul = {1f, 0.01f, 1f, 1f, 0.01f};
            for (int k = 0; k < 5; k++) {
                float[] a = new float[s[k].length];
                for (int i = 0; i < a.length; i++) a[i] = s[k][i] * mul[k];
                ch[k] = a;
            }
        }

        static PlanetGrid get() throws java.io.IOException {
            if (!ExplorerPlanet.active()) return null;
            String key = ExplorerTiles.worldKey();
            PlanetGrid g = cached;
            if (g != null && key.equals(cachedKey)) return g;
            int opened = WorldCaches.number();
            short[][] s = ExplorerPlanet.channels();
            if (s == null) return null;
            g = new PlanetGrid(s);
            if (opened == WorldCaches.number()) {
                cached = g;
                cachedKey = key;
            }
            return g;
        }

        /** Channel k at a latitude and longitude (degrees), bilinear between pixel centres, wrapped east-west. */
        float at(int k, double lat, double lon) {
            double x = (lon + 180.0) / 360.0 * w - 0.5, y = (90.0 - lat) / 180.0 * h - 0.5;
            int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
            double fx = x - x0, fy = y - y0;
            int ya = Math.max(0, Math.min(h - 1, y0)), yb = Math.max(0, Math.min(h - 1, y0 + 1));
            int xa = Math.floorMod(x0, w), xb = Math.floorMod(x0 + 1, w);
            float[] a = ch[k];
            return (float) ((a[ya * w + xa] * (1 - fx) + a[ya * w + xb] * fx) * (1 - fy)
                    + (a[yb * w + xa] * (1 - fx) + a[yb * w + xb] * fx) * fy);
        }

        /**
         * Channel k, bicubic (Catmull-Rom) between pixel centres: continuous slopes, so a hillshade and a coastline
         * drawn from it at finer pixels than the grid stay smooth instead of showing the grid's cells.
         */
        float cubic(int k, double lat, double lon) {
            double x = (lon + 180.0) / 360.0 * w - 0.5, y = (90.0 - lat) / 180.0 * h - 0.5;
            int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
            double fx = x - x0, fy = y - y0;
            float[] a = ch[k];
            double[] row = new double[4];
            for (int m = 0; m < 4; m++) {
                int yy = Math.max(0, Math.min(h - 1, y0 - 1 + m));
                row[m] = catmull(a[yy * w + Math.floorMod(x0 - 1, w)], a[yy * w + Math.floorMod(x0, w)],
                        a[yy * w + Math.floorMod(x0 + 1, w)], a[yy * w + Math.floorMod(x0 + 2, w)], fx);
            }
            int ya = Math.max(0, Math.min(h - 1, y0)), yb = Math.max(0, Math.min(h - 1, y0 + 1));
            int xa = Math.floorMod(x0, w), xb = Math.floorMod(x0 + 1, w);
            return clampTo((float) catmull(row[0], row[1], row[2], row[3], fy), a[ya * w + xa], a[ya * w + xb], a[yb * w + xa], a[yb * w + xb]);
        }
    }

    /** v kept within the four corners' range: no overshoot (no shoals or islands the data do not have). */
    static float clampTo(float v, float a, float b, float c, float d) {
        float lo = Math.min(Math.min(a, b), Math.min(c, d)), hi = Math.max(Math.max(a, b), Math.max(c, d));
        return v < lo ? lo : v > hi ? hi : v;
    }

    /** Catmull-Rom spline through p1 (t = 0) and p2 (t = 1). */
    static double catmull(double p0, double p1, double p2, double p3, double t) {
        return p1 + 0.5 * t * (p2 - p0 + t * (2 * p0 - 5 * p1 + 4 * p2 - p3 + t * (3 * (p1 - p2) + p3 - p0)));
    }

    // =========================================================================
    // Climate tiles (coarse cells)
    // =========================================================================

    /** The explorer's climate tiles by coarse cell; {@code load}: compute missing tiles (heavy), else only cached ones. */
    static final class ClimateCells {
        private final boolean load;
        /** Read from many threads (the weather grid's rows): a concurrent map, NONE for a tile that is not there. */
        private final Map<Long, float[][]> tiles = new java.util.concurrent.ConcurrentHashMap<>();
        private static final float[][] NONE = new float[0][];
        /** Tiles kept decoded (about 160 KB each). */
        private static final int MAX_KEPT = 640;
        private static final int NCH = ExplorerTiles.CLIMATE_CHANNELS.length;

        ClimateCells(boolean load) {
            this.load = load;
        }

        float[][] tile(int ti, int tj) {
            long key = ((long) ti << 32) ^ (tj & 0xffffffffL);
            float[][] have = tiles.get(key);
            if (have != null) return have == NONE ? null : have;
            float[][] d = null;
            try {
                if (ExplorerTiles.validClimateIndex(ti, tj) && (load || ExplorerTiles.isCached("c", 0, ti, tj))) {
                    byte[] b = ExplorerTiles.climateTile(ti, tj);
                    int c2 = ExplorerTiles.C * ExplorerTiles.C;
                    ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
                    d = new float[NCH][c2];
                    for (int k = 0; k < NCH; k++) for (int i = 0; i < c2; i++) d[k][i] = bb.getFloat();
                }
            } catch (com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.Unwanted e) {
                throw e;
            } catch (Exception e) {
                d = null;
            }
            if (tiles.size() >= MAX_KEPT) tiles.clear();   // (a whole planet's: they are read again from the cache)
            tiles.put(key, d == null ? NONE : d);
            return d;
        }

        /** Channel k of a coarse cell (NaN where unknown). */
        float cell(int k, int ci, int cj) {
            int C = ExplorerTiles.C;
            float[][] t = tile(Math.floorDiv(ci, C), Math.floorDiv(cj, C));
            if (t == null) return Float.NaN;
            return t[k][Math.floorMod(ci, C) * C + Math.floorMod(cj, C)];
        }

        /** Channel k at native (i, j), bilinear between coarse cell centres over the cells known. */
        float bilinear(int k, double i, double j) {
            double u = i / CELL - 0.5, v = j / CELL - 0.5;
            int a0 = (int) Math.floor(u), b0 = (int) Math.floor(v);
            double fa = u - a0, fb = v - b0, sum = 0, ws = 0;
            for (int da = 0; da <= 1; da++)
                for (int db = 0; db <= 1; db++) {
                    float val = cell(k, a0 + da, b0 + db);
                    if (Float.isNaN(val)) continue;
                    double w = (da == 0 ? 1 - fa : fa) * (db == 0 ? 1 - fb : fb);
                    sum += w * val;
                    ws += w;
                }
            return ws > 1e-6 ? (float) (sum / ws) : Float.NaN;
        }

        /** Colour k (0 satellite, 1 physical) of coarse cell (ci, cj): the game's biomes over it; NONE at sea or unknown. */
        int vegCell(int k, int ci, int cj) {
            float v = cell(8 + k, ci, cj);
            return Float.isNaN(v) ? ExplorerVegetation.NONE : (int) v;
        }

        /** Colour k at native (i, j): bilinear between the cell centres over the land cells. */
        int veg(int k, double i, double j) {
            double u = i / CELL - 0.5, v = j / CELL - 0.5;
            int a0 = (int) Math.floor(u), b0 = (int) Math.floor(v);
            return ExplorerVegetation.blend(vegCell(k, a0, b0), vegCell(k, a0, b0 + 1), vegCell(k, a0 + 1, b0),
                    vegCell(k, a0 + 1, b0 + 1), u - a0, v - b0);
        }

        /** Channel k at native (i, j), bicubic (Catmull-Rom) between cell centres; bilinear where a neighbour is unknown. */
        float bicubic(int k, double i, double j) {
            double u = i / CELL - 0.5, v = j / CELL - 0.5;
            int a0 = (int) Math.floor(u), b0 = (int) Math.floor(v);
            double fa = u - a0, fb = v - b0;
            double[] row = new double[4];
            for (int m = 0; m < 4; m++) {
                float c0 = cell(k, a0 - 1 + m, b0 - 1), c1 = cell(k, a0 - 1 + m, b0), c2 = cell(k, a0 - 1 + m, b0 + 1), c3 = cell(k, a0 - 1 + m, b0 + 2);
                if (Float.isNaN(c0) || Float.isNaN(c1) || Float.isNaN(c2) || Float.isNaN(c3)) return bilinear(k, i, j);
                row[m] = catmull(c0, c1, c2, c3, fb);
            }
            return clampTo((float) catmull(row[0], row[1], row[2], row[3], fa), cell(k, a0, b0), cell(k, a0, b0 + 1), cell(k, a0 + 1, b0), cell(k, a0 + 1, b0 + 1));
        }
    }

    // =========================================================================
    // Detail tiles
    // =========================================================================

    /** Decoded detail tiles of one level (base and, when asked, biomes). */
    static final class NativeTiles {
        final int level;
        final boolean biomes;
        /** Decoded tiles, the most recently used kept (an export walks the world strip by strip). */
        private final java.util.LinkedHashMap<Long, Object[]> tiles = new java.util.LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Object[]> e) {
                return size() > keep;
            }
        };
        private static final Object[] NONE = new Object[0];
        /** Decoded tiles kept (about 1 MB each); a wide export asks for more, a strip's worth ({@link #keepFor}). */
        private volatile int keep = 96;
        /** Tiles that could not be made (their ground is left out of the picture). */
        final java.util.concurrent.atomic.AtomicInteger failed = new java.util.concurrent.atomic.AtomicInteger();
        static final int T = ExplorerTiles.T, PAD = ExplorerTiles.PAD, S = ExplorerTiles.S;

        /** Only the tiles the explorer has made already (an export that must not wait for new detail). */
        boolean cachedOnly;

        NativeTiles(int level, boolean biomes) {
            this.level = level;
            this.biomes = biomes;
        }

        /** Keeps two rows of so many tiles, as far as a quarter of the memory goes. */
        void keepFor(long tilesAcross) {
            long room = Runtime.getRuntime().maxMemory() / 4 / (1100L << 10);
            keep = (int) Math.max(96, Math.min(room, 2 * tilesAcross + 8));
        }

        /** {elev float[S*S], water byte[T*T], temp short[], amp short[], precip char[], biome byte[] or null, highest elev Float}. */
        Object[] tile(int ti, int tj) {
            long key = ((long) ti << 32) ^ (tj & 0xffffffffL);
            synchronized (tiles) {
                Object[] have = tiles.get(key);
                if (have != null) return have == NONE ? null : have;
            }
            Object[] d = load(ti, tj);
            synchronized (tiles) {
                tiles.put(key, d == null ? NONE : d);
            }
            return d;
        }

        /** The tile when it is made already, else null (never makes one). */
        Object[] made(int ti, int tj) {
            return has(ti, tj) || ExplorerTiles.validIndex(level, ti, tj) && ExplorerTiles.isCached("b", level, ti, tj)
                    && (!biomes || ExplorerTiles.isCached("m", level, ti, tj)) ? tile(ti, tj) : null;
        }

        /** Whether the tile is decoded here already. */
        boolean has(int ti, int tj) {
            synchronized (tiles) {
                return tiles.containsKey(((long) ti << 32) ^ (tj & 0xffffffffL));
            }
        }

        private Object[] load(int ti, int tj) {
            Object[] d = null;
            try {
                if (ExplorerTiles.validIndex(level, ti, tj) && (!cachedOnly || ExplorerTiles.isCached("b", level, ti, tj))) {
                    byte[] b = ExplorerTiles.baseTile(level, ti, tj);
                    ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
                    float[] elev = new float[S * S];
                    for (int i = 0; i < S * S; i++) elev[i] = bb.getFloat();
                    for (int i = 0; i < T * T; i++) bb.getShort();   // block Y
                    byte[] water = new byte[T * T];
                    bb.get(water);
                    short[] temp = new short[T * T], amp = new short[T * T];
                    char[] precip = new char[T * T];
                    for (int i = 0; i < T * T; i++) temp[i] = bb.getShort();
                    for (int i = 0; i < T * T; i++) amp[i] = bb.getShort();
                    for (int i = 0; i < T * T; i++) precip[i] = bb.getChar();
                    byte[] ids = biomes && (!cachedOnly || ExplorerTiles.isCached("m", level, ti, tj)) ? ExplorerTiles.biomeTile(level, ti, tj) : null;
                    float top = Float.NEGATIVE_INFINITY;
                    for (float v : elev) if (v > top) top = v;
                    d = new Object[]{elev, water, temp, amp, precip, ids, top};
                }
            } catch (com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.Unwanted e) {
                throw e;
            } catch (Exception e) {
                d = null;
                failed.incrementAndGet();
            }
            return d;
        }
    }

    // =========================================================================
    // Geometry
    // =========================================================================

    /** Latitude and longitude (degrees) of native (i, j) on a planet world (folded over the poles). */
    static double[] geoOfNative(double i, double j) {
        int sc = WorldScaleManager.getCurrentScale();
        double[] c = WorldPlanet.canonical(j * sc, i * sc);
        return new double[]{WorldPlanet.latitudeDeg(c[1]), WorldPlanet.longitudeDeg(c[0])};
    }

    /** Native (i, j) of a latitude and longitude on a planet world. */
    static double[] nativeOfGeo(double lat, double lon) {
        int sc = WorldScaleManager.getCurrentScale();
        return new double[]{WorldPlanet.blockZOf(lat) / sc, lon / 360.0 * WorldPlanet.periodBlocks() / sc};
    }

    // =========================================================================
    // Gathering
    // =========================================================================

    /** The inputs a request reads, set up once and shared by its strips (not thread-safe: one strip at a time). */
    static final class Sources {
        final Detail detail;
        final int level;
        final int needs;
        final PlanetGrid planet;
        /** The planet grid's ground colours (when the layers need ground cover). */
        final ExplorerVegetation.Planet planetVeg;
        final ClimateCells cells;
        final NativeTiles natives;
        final WeatherGrid weather;
        final PlanetMap.Tectonics tect;
        final boolean isPlanet;
        final long clock;
        final double doy;
        BooleanSupplier cancelled = () -> false;
        /**
         * Native pixels per output pixel (0: the data's own spacing). Coarse data are then read bicubically and the
         * coastline drawn a pixel wide, so they paint smooth at any zoom instead of showing their cells.
         */
        double pixelNative;
        /** Detail tiles: where one is missing (cached-only), the climate cells stand in. */
        boolean nativeFallback;
        /**
         * Slopes in true ground metres on the planet's sphere (pictures by latitude and longitude: exports, the world
         * textures). East-west a native pixel is cos(latitude) of its equatorial ground, so the flat world's east-west
         * slopes are 1 / cos(latitude) steeper on the sphere; they are taken over the same ground either way (up to
         * {@link #GROUND_SPAN} native steps east-west), as the planet grid's always were, and like those at most 20 times
         * steeper (cos taken as at least 0.05, past 87 degrees). Off: the flat world's own metres
         * (the block map, and endless worlds).
         */
        boolean groundMetric;
        /** Shadows of the ground wanted (satellite pictures): from the real sun, from the fixed north-west light. */
        volatile boolean castReal, castNw;

        Sources(Detail detail, int level, int needs, WeatherGrid weather, long clock) throws java.io.IOException {
            this.isPlanet = ExplorerPlanet.active();
            this.detail = detail == Detail.PLANET && !isPlanet ? Detail.CLIMATE : detail;
            this.level = level;
            this.needs = needs;
            this.planet = this.detail == Detail.PLANET ? PlanetGrid.get() : null;
            this.planetVeg = (needs & BIOME) != 0 ? ExplorerVegetation.Planet.get(planet) : null;
            this.cells = new ClimateCells(this.detail != Detail.PLANET);
            this.natives = this.detail == Detail.NATIVE ? new NativeTiles(level, (needs & BIOME) != 0) : null;
            this.weather = weather;
            PlanetMap pm = isPlanet ? LocalTerrainProvider.planetMap() : null;
            this.tect = pm != null ? pm.tectonics() : null;
            this.clock = clock;
            this.doy = com.github.xandergos.terraindiffusionmc.weather.Season.doyContinuous(clock);
        }

        /** Native pixels between data samples (for gradients). */
        double spacing() {
            return switch (detail) {
                case PLANET -> 3.0 * CELL;
                case CLIMATE -> CELL;
                case NATIVE -> 1 << level;
            };
        }
    }

    /** Most native steps east-west a ground-metre slope spans (keeps it inside a detail tile's border). */
    static final double GROUND_SPAN = 7;

    /**
     * East-west stretch of the data for a ground-metre slope at a latitude: how many native steps east-west make the
     * ground of one step north-south (1 / cos, at most {@link #GROUND_SPAN}).
     */
    static double groundStretch(double latDeg) {
        return Math.min(GROUND_SPAN, 1.0 / Math.max(1e-9, Math.cos(Math.toRadians(latDeg))));
    }

    /** Fills the raster's data at its positions (ni, nj, valid set by the caller). */
    static void gather(Raster r, Sources src) {
        int n = r.n;
        r.detail = src.detail;
        r.level = src.level;
        boolean geo = src.isPlanet;
        if (geo) { r.lat = new float[n]; r.lon = new float[n]; }
        for (int p = 0; p < n; p++) {
            if (!r.valid[p] || !geo) continue;
            double[] g = geoOfNative(r.ni[p], r.nj[p]);
            r.lat[p] = (float) g[0];
            r.lon[p] = (float) g[1];
        }
        if ((src.needs & (TERRAIN | CLIMATE)) != 0) terrain(r, src);
        if ((src.needs & WEATHER) != 0 && src.weather != null) src.weather.fill(r);
        if ((src.needs & SUN) != 0) sun(r, src);
        if (src.castReal || src.castNw) ExplorerShadows.cast(r, src);
        if ((src.needs & TECT) != 0 && src.tect != null) tect(r, src);
        if ((src.needs & FEAT) != 0 && geo) {
            try {
                r.feat = ExplorerFeatures.get();
            } catch (java.io.IOException e) {
                r.feat = null;
            }
        }
        if ((src.needs & LAT) != 0) {
            r.phi = new float[n];
            for (int p = 0; p < n; p++) {
                if (!r.valid[p]) continue;
                r.phi[p] = geo ? r.lat[p] : (float) com.github.xandergos.terraindiffusionmc.weather.sun.SunField.phi(
                        r.nj[p] * M_PER_NATIVE, r.ni[p] * M_PER_NATIVE);
            }
        }
        if ((src.needs & ROCK) != 0) {
            r.province = new byte[n];
            for (int p = 0; p < n; p++) {
                if (!r.valid[p]) continue;
                double mx = r.nj[p] * M_PER_NATIVE, mz = r.ni[p] * M_PER_NATIVE;
                if (geo) {   // planets: the province of the canonical position, so it repeats round the planet
                    int sc = WorldScaleManager.getCurrentScale();
                    double[] c = WorldPlanet.canonical(r.nj[p] * sc, r.ni[p] * sc);
                    mx = c[0] / sc * M_PER_NATIVE;
                    mz = c[1] / sc * M_PER_NATIVE;
                }
                r.province[p] = (byte) (BiomeClassifier.province(mx, mz).ordinal() + 1);
            }
        }
    }

    private static void terrain(Raster r, Sources src) {
        int n = r.n;
        r.elev = new float[n];
        r.gx = new float[n];
        r.gz = new float[n];
        r.coast = new boolean[n];
        r.temp = new float[n];
        r.amp = new float[n];
        r.tstd = new float[n];
        r.precip = new float[n];
        r.pcv = new float[n];
        boolean biomes = src.detail == Detail.NATIVE && (src.needs & BIOME) != 0;
        boolean veg = (src.needs & BIOME) != 0;
        if (veg) {
            r.vegSat = new int[n];
            r.vegPhys = new int[n];
            java.util.Arrays.fill(r.vegSat, ExplorerVegetation.NONE);
            java.util.Arrays.fill(r.vegPhys, ExplorerVegetation.NONE);
        }
        int[] vc = new int[2];
        if (src.detail == Detail.NATIVE) {
            r.water = new byte[n];
            if (biomes) {
                r.biome = new short[n];
                java.util.Arrays.fill(r.biome, (short) -1);
            }
        }
        double d = src.spacing();
        double px = src.pixelNative > 0 ? src.pixelNative : d;
        boolean smooth = src.pixelNative > 0;
        boolean ground = src.groundMetric && r.lat != null;
        // coarse data (smooth): read bicubically, the slope over a cell either side, the coastline's neighbours a pixel away
        float scale = Seasons.scale();
        float[] tmp = new float[5];
        for (int p = 0; p < n; p++) {
            if (src.cancelled.getAsBoolean() && (p & 1023) == 0) return;
            if (!r.valid[p]) continue;
            double i = r.ni[p], j = r.nj[p];
            float e, eE, eW, eN, eS;
            boolean coast = false;
            Detail det = src.detail;
            if (det == Detail.NATIVE && src.nativeFallback) {
                int span = NativeTiles.T << src.natives.level;
                if (src.natives.tile(Math.floorDiv((int) Math.floor(i), span), Math.floorDiv((int) Math.floor(j), span)) == null)
                    det = Detail.CLIMATE;
            }
            if (det == Detail.PLANET) {
                PlanetGrid g = src.planet;
                double lat = r.lat[p], lon = r.lon[p];
                double cosl = Math.max(0.05, Math.cos(Math.toRadians(lat)));
                double cellLat = 180.0 / g.h, cellLon = Math.min(60, 360.0 / g.w / cosl);
                double f = 1;   // the slope over a cell either side, as the page shades its overview
                double dLat = cellLat * f, dLon = Math.min(60, cellLon * f);
                if (smooth) {
                    e = g.cubic(PlanetGrid.ELEV, lat, lon);
                    eE = g.cubic(PlanetGrid.ELEV, lat, lon + dLon);
                    eW = g.cubic(PlanetGrid.ELEV, lat, lon - dLon);
                    eN = g.cubic(PlanetGrid.ELEV, Math.min(90, lat + dLat), lon);
                    eS = g.cubic(PlanetGrid.ELEV, Math.max(-90, lat - dLat), lon);
                    double fc = Math.max(1e-3, Math.min(1, px / d));
                    coast = e >= 0 && (fc >= f ? (eE < 0 || eW < 0 || eN < 0 || eS < 0)
                            : (g.cubic(PlanetGrid.ELEV, lat, lon + cellLon * fc) < 0 || g.cubic(PlanetGrid.ELEV, lat, lon - cellLon * fc) < 0
                            || g.cubic(PlanetGrid.ELEV, Math.min(90, lat + cellLat * fc), lon) < 0 || g.cubic(PlanetGrid.ELEV, Math.max(-90, lat - cellLat * fc), lon) < 0));
                } else {
                    e = g.at(PlanetGrid.ELEV, lat, lon);
                    eE = g.at(PlanetGrid.ELEV, lat, lon + dLon);
                    eW = g.at(PlanetGrid.ELEV, lat, lon - dLon);
                    eN = g.at(PlanetGrid.ELEV, Math.min(90, lat + dLat), lon);
                    eS = g.at(PlanetGrid.ELEV, Math.max(-90, lat - dLat), lon);
                    coast = e >= 0 && (eE < 0 || eW < 0 || eN < 0 || eS < 0);
                }
                double mx = 2 * dLon / 360.0 * WorldPlanet.periodMetres() * cosl;
                double mz = 2 * dLat / 180.0 * WorldPlanet.periodMetres() / 2.0;
                r.gx[p] = (float) ((eE - eW) / mx);
                r.gz[p] = (float) ((eS - eN) / mz);
                r.temp[p] = g.at(PlanetGrid.TEMP, lat, lon);
                r.tstd[p] = g.at(PlanetGrid.TSTD, lat, lon);
                r.precip[p] = Math.max(0f, g.at(PlanetGrid.PRECIP, lat, lon));
                r.pcv[p] = g.at(PlanetGrid.PCV, lat, lon);
                r.amp[p] = Math.min(30f, Seasons.climateAmplitude(r.tstd[p], r.temp[p], r.precip[p], e) * scale);
                if (veg && e >= 0 && src.planetVeg != null) {
                    r.vegSat[p] = src.planetVeg.at(0, lat, lon);
                    r.vegPhys[p] = src.planetVeg.at(1, lat, lon);
                }
            } else if (det == Detail.CLIMATE) {
                ClimateCells c = src.cells;
                double dd = CELL;   // the slope over a cell either side, as the page shades its overview
                if (smooth || src.detail != Detail.CLIMATE) {
                    e = c.bicubic(0, i, j);
                    eE = c.bicubic(0, i, j + dd);
                    eW = c.bicubic(0, i, j - dd);
                    eN = c.bicubic(0, i - dd, j);
                    eS = c.bicubic(0, i + dd, j);
                    double pc = Math.max(1, Math.min(CELL, px));
                    coast = e >= 0 && (pc >= dd ? (eE < 0 || eW < 0 || eN < 0 || eS < 0)
                            : (c.bicubic(0, i, j + pc) < 0 || c.bicubic(0, i, j - pc) < 0 || c.bicubic(0, i - pc, j) < 0 || c.bicubic(0, i + pc, j) < 0));
                } else {
                    e = c.bilinear(0, i, j);
                    eE = c.bilinear(0, i, j + dd);
                    eW = c.bilinear(0, i, j - dd);
                    eN = c.bilinear(0, i - dd, j);
                    eS = c.bilinear(0, i + dd, j);
                    coast = e >= 0 && (eE < 0 || eW < 0 || eN < 0 || eS < 0);
                }
                double m = 2 * dd * M_PER_NATIVE;
                r.gx[p] = (float) ((eE - eW) / m);
                r.gz[p] = (float) ((eS - eN) / m);
                if (ground) {   // east-west over the ground of a cell north-south, in metres of the sphere
                    double k = groundStretch(r.lat[p]), cosl = Math.cos(Math.toRadians(r.lat[p]));
                    boolean cub = smooth || src.detail != Detail.CLIMATE;
                    float gE = k == 1 ? eE : cub ? c.bicubic(0, i, j + dd * k) : c.bilinear(0, i, j + dd * k);
                    float gW = k == 1 ? eW : cub ? c.bicubic(0, i, j - dd * k) : c.bilinear(0, i, j - dd * k);
                    r.gx[p] = (float) ((gE - gW) / (m * k * Math.max(0.05, cosl)));
                }
                r.temp[p] = c.bilinear(1, i, j);
                r.tstd[p] = c.bilinear(2, i, j);
                r.precip[p] = Math.max(0f, c.bilinear(3, i, j));
                r.pcv[p] = c.bilinear(4, i, j);
                r.amp[p] = c.bilinear(5, i, j);
                if (veg && e >= 0) {
                    r.vegSat[p] = c.veg(0, i, j);
                    r.vegPhys[p] = c.veg(1, i, j);
                }
            } else {
                NativeTiles nt = src.natives;
                int span = NativeTiles.T << nt.level;
                int ti = Math.floorDiv((int) Math.floor(i), span), tj = Math.floorDiv((int) Math.floor(j), span);
                e = nativeElev(nt, i, j, ti, tj);
                eE = nativeElev(nt, i, j + d, ti, tj);
                eW = nativeElev(nt, i, j - d, ti, tj);
                eN = nativeElev(nt, i - d, j, ti, tj);
                eS = nativeElev(nt, i + d, j, ti, tj);
                coast = e >= 0 && (eE < 0 || eW < 0 || eN < 0 || eS < 0);
                double m = 2 * d * M_PER_NATIVE;
                r.gx[p] = (float) ((eE - eW) / m);
                r.gz[p] = (float) ((eS - eN) / m);
                if (ground) {   // east-west over the ground of a pixel north-south, in metres of the sphere
                    double k = groundStretch(r.lat[p]), cosl = Math.cos(Math.toRadians(r.lat[p]));
                    float gE = k == 1 ? eE : nativeElev(nt, i, j + d * k, ti, tj), gW = k == 1 ? eW : nativeElev(nt, i, j - d * k, ti, tj);
                    r.gx[p] = (float) ((gE - gW) / (m * k * Math.max(0.05, cosl)));
                }
                nativeCell(nt, i, j, tmp);
                r.temp[p] = tmp[0];
                r.amp[p] = tmp[1];
                r.precip[p] = tmp[2];
                r.water[p] = (byte) tmp[3];
                if (r.biome != null) r.biome[p] = (short) tmp[4];
                // seasonality is not in the detail tiles: the climate cell's
                r.tstd[p] = src.cells.bilinear(2, i, j);
                r.pcv[p] = src.cells.bilinear(4, i, j);
                // no biome tile here: the game's classifier at this pixel, from its climate (one place a pixel)
                if (veg && e >= 0 && (r.biome == null || r.biome[p] < 0) && Float.isFinite(r.temp[p])) {
                    float sl = (float) Math.hypot(r.gx[p], r.gz[p]);
                    ExplorerVegetation.colours(e, sl, r.temp[p], r.tstd[p], r.precip[p], r.pcv[p], j * M_PER_NATIVE,
                            i * M_PER_NATIVE, d * M_PER_NATIVE, 1, vc);
                    r.vegSat[p] = vc[0];
                    r.vegPhys[p] = vc[1];
                }
            }
            if (Float.isNaN(e)) { r.valid[p] = false; continue; }
            r.elev[p] = e;
            if (!Float.isFinite(r.gx[p])) r.gx[p] = 0f;
            if (!Float.isFinite(r.gz[p])) r.gz[p] = 0f;
            r.coast[p] = coast;
        }
    }

    /** Height at native (i, j) read from tile (ti, tj): bilinear between pixel centres, its padded border reaching past it. */
    private static float nativeElev(NativeTiles nt, double i, double j, int ti, int tj) {
        int s = 1 << nt.level;
        double u = i / s - 0.5, v = j / s - 0.5;
        Object[] t = nt.tile(ti, tj);
        if (t == null) return Float.NaN;
        return tileElev(t, u - ti * (double) NativeTiles.T, v - tj * (double) NativeTiles.T);
    }

    /** Height at (u, v) tile pixels from the first pixel's centre. */
    static float tileElev(Object[] t, double u, double v) {
        float[] e = (float[]) t[0];
        double lu = u + NativeTiles.PAD, lv = v + NativeTiles.PAD;
        int a = (int) Math.floor(lu), b = (int) Math.floor(lv);
        double fa = lu - a, fb = lv - b;
        int S = NativeTiles.S;
        a = Math.max(0, Math.min(S - 2, a));
        b = Math.max(0, Math.min(S - 2, b));
        return (float) ((e[a * S + b] * (1 - fb) + e[a * S + b + 1] * fb) * (1 - fa)
                + (e[(a + 1) * S + b] * (1 - fb) + e[(a + 1) * S + b + 1] * fb) * fa);
    }

    /** {temp degC, amp K, precip mm, water kind, biome id or -1} of the tile pixel holding native (i, j). */
    private static void nativeCell(NativeTiles nt, double i, double j, float[] out) {
        int s = 1 << nt.level, span = NativeTiles.T * s;
        int ii = (int) Math.floor(i), jj = (int) Math.floor(j);
        int ti = Math.floorDiv(ii, span), tj = Math.floorDiv(jj, span);
        Object[] t = nt.tile(ti, tj);
        if (t == null) { out[0] = Float.NaN; out[3] = 0; out[4] = -1; return; }
        int r = Math.floorMod(ii, span) / s, q = Math.floorMod(jj, span) / s, o = r * NativeTiles.T + q;
        out[0] = ((short[]) t[2])[o] / 100f;
        out[1] = ((short[]) t[3])[o] / 100f;
        out[2] = ((char[]) t[4])[o];
        out[3] = ((byte[]) t[1])[o];
        byte[] ids = (byte[]) t[5];
        out[4] = ids == null ? -1 : (ids[o] & 0xff);
    }

    private static void sun(Raster r, Sources src) {
        int n = r.n;
        r.sunE = new float[n];
        r.sunN = new float[n];
        r.sunU = new float[n];
        r.sunAlt = new float[n];
        for (int p = 0; p < n; p++) {
            if (!r.valid[p]) continue;
            double[] s;
            if (r.lat != null) {
                // a planet: the sun at the latitude and the local solar time (clock + longitude / 15 h)
                s = ExplorerTime.sun(r.lat[p], r.lon[p], src.clock);
            } else if (src.weather != null && src.weather.hasSun()) {
                s = src.weather.sunAt(r.ni[p], r.nj[p]);
            } else {
                s = ExplorerWeather.sun(r.nj[p] * M_PER_NATIVE, r.ni[p] * M_PER_NATIVE, src.clock);
            }
            r.sunE[p] = (float) s[0];
            r.sunN[p] = (float) s[1];
            r.sunU[p] = (float) s[2];
            r.sunAlt[p] = (float) s[3];
        }
    }

    private static void tect(Raster r, Sources src) {
        int n = r.n;
        PlanetMap.Tectonics t = src.tect;
        r.plate = new short[n];
        r.plateCont = new boolean[n];
        r.age = new float[n];
        r.boundary = new byte[n];
        r.rate = new float[n];
        for (int p = 0; p < n; p++) {
            if (!r.valid[p]) continue;
            int k = t.index(r.nj[p] / CELL, r.ni[p] / CELL);
            short pl = t.plate()[k];
            r.plate[p] = pl;
            r.plateCont[p] = pl >= 0 && pl < t.continental().length && t.continental()[pl];
            r.age[p] = t.age()[k];
            r.boundary[p] = t.boundary()[k];
            r.rate[p] = t.rate()[k];
        }
    }

    // =========================================================================
    // Weather on a grid
    // =========================================================================

    /**
     * The weather now on a regular grid over a box of native pixels (or the whole planet by latitude and longitude),
     * sampled from a {@link GlobalWeatherField} once and read bilinearly by any number of pixels: the weather has
     * cells of 3 km at best, so sampling it per output pixel would only cost time.
     */
    static final class WeatherGrid {
        final int gw, gh;
        /** Native box (i0, j0, i1, j1) or, global, the planet by latitude and longitude. */
        final double i0, j0, i1, j1;
        final boolean global;
        final long clock;
        final double seconds;
        final int source;
        final float[] t2, u, v, low, mid, high, form, lens, fog, rain, thunder, press;
        final byte[] ptype, src;
        final float[] sE, sN, sU, sA;

        private WeatherGrid(int gw, int gh, double i0, double j0, double i1, double j1, boolean global,
                            GlobalWeatherField f) {
            this.gw = gw;
            this.gh = gh;
            this.i0 = i0;
            this.j0 = j0;
            this.i1 = i1;
            this.j1 = j1;
            this.global = global;
            this.clock = f.clock();
            this.seconds = f.seconds();
            this.source = f.source();
            int n = gw * gh;
            t2 = new float[n]; u = new float[n]; v = new float[n]; low = new float[n]; mid = new float[n];
            high = new float[n]; form = new float[n]; lens = new float[n]; fog = new float[n]; rain = new float[n];
            thunder = new float[n]; press = new float[n]; ptype = new byte[n]; src = new byte[n];
            sE = new float[n]; sN = new float[n]; sU = new float[n]; sA = new float[n];
        }

        /** A grid over native box [i0, i1) x [j0, j1), cells no finer than {@code minCellNative}, at most maxSide a side. */
        static WeatherGrid box(GlobalWeatherField f, double i0, double j0, double i1, double j1, double minCellNative,
                               int maxSide, BooleanSupplier cancelled) {
            int gw = (int) Math.max(2, Math.min(maxSide, Math.ceil((j1 - j0) / minCellNative) + 1));
            int gh = (int) Math.max(2, Math.min(maxSide, Math.ceil((i1 - i0) / minCellNative) + 1));
            WeatherGrid g = new WeatherGrid(gw, gh, i0, j0, i1, j1, false, f);
            g.compute(f, cancelled);
            return g;
        }

        /** The whole planet: gw x gh pixel centres by longitude (-180..180) and latitude (90..-90). */
        static WeatherGrid planet(GlobalWeatherField f, int gw, int gh, BooleanSupplier cancelled) {
            WeatherGrid g = new WeatherGrid(gw, gh, 0, 0, 0, 0, true, f);
            g.compute(f, cancelled);
            return g;
        }

        private double[] pos(int r, int c) {
            if (global) {
                double lat = 90.0 - (r + 0.5) * 180.0 / gh, lon = -180.0 + (c + 0.5) * 360.0 / gw;
                return nativeOfGeo(lat, lon);
            }
            return new double[]{i0 + (i1 - i0) * r / (gh - 1.0), j0 + (j1 - j0) * c / (gw - 1.0)};
        }

        /** Ground distance between neighbouring nodes (m): along the equator for the planet grid. */
        private double nodeSpacingM() {
            double[] a = pos(gh / 2, 0), b = pos(gh / 2, Math.min(1, gw - 1)), c = pos(Math.min(gh - 1, gh / 2 + 1), 0);
            return Math.max(Math.hypot(b[0] - a[0], b[1] - a[1]), Math.hypot(c[0] - a[0], c[1] - a[1])) * M_PER_NATIVE;
        }

        /**
         * Sub-samples a side per node: the weather has sub-grid textures down to the convective cells (about 9 km, see
         * WeatherModel.CELL_M); a node spaced wider than a few of them that read one point would alias them into salt
         * and pepper (the zoomed-out cloud-type and rain maps). Each node then holds the mean over its own cell
         * instead (a box filter: area-mean cover, rain rate and so on), on a k x k stratified grid of samples.
         */
        static int subSamples(double spacingM) {
            return spacingM <= 6_000 ? 1 : spacingM <= 20_000 ? 2 : 3;
        }

        private void compute(GlobalWeatherField f, BooleanSupplier cancelled) {
            long clk = clock;
            final int k = subSamples(nodeSpacingM());
            java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
            java.util.function.IntConsumer row = r -> {
                if (stop.get()) return;
                if (cancelled.getAsBoolean()) { stop.set(true); return; }
                GlobalWeatherField.Point pt = new GlobalWeatherField.Point();
                for (int c = 0; c < gw; c++) {
                    double[] ij = pos(r, c);
                    double xM = ij[1] * M_PER_NATIVE, zM = ij[0] * M_PER_NATIVE;
                    int o = r * gw + c;
                    if (k == 1) {
                        f.sample(xM, zM, pt);
                        t2[o] = pt.t2C; u[o] = pt.u10; v[o] = pt.v10; low[o] = pt.cloudLow; mid[o] = pt.cloudMid;
                        high[o] = pt.cloudHigh; form[o] = pt.form; lens[o] = pt.lens; fog[o] = pt.fog;
                        rain[o] = pt.precipMmH; thunder[o] = pt.thunder; press[o] = pt.pressureHpa;
                        ptype[o] = (byte) pt.precipType; src[o] = (byte) pt.source;
                    } else cellMean(f, pt, r, c, k, o);
                    double[] s;
                    if (global) {
                        double lat = 90.0 - (r + 0.5) * 180.0 / gh, lon = -180.0 + (c + 0.5) * 360.0 / gw;
                        s = ExplorerTime.sun(lat, lon, clk);
                    } else s = ExplorerWeather.sun(xM, zM, clk);
                    sE[o] = (float) s[0]; sN[o] = (float) s[1]; sU[o] = (float) s[2]; sA[o] = (float) s[3];
                }
            };
            ExplorerPool.parallelRows(gh, row);
        }

        /** The mean of k x k samples spread evenly over node (r, c)'s cell; the precipitation type of the wettest. */
        private void cellMean(GlobalWeatherField f, GlobalWeatherField.Point pt, int r, int c, int k, int o) {
            double[] m = new double[12];
            int[] nm = new int[12];
            int n = 0, source = GlobalWeatherField.NONE, type = 0;
            float wettest = -1;
            for (int a = 0; a < k; a++) for (int b = 0; b < k; b++) {
                double fa = (a + 0.5) / k - 0.5, fb = (b + 0.5) / k - 0.5, i, j;
                if (global) {
                    double lat = 90.0 - (r + 0.5 + fa) * 180.0 / gh, lon = -180.0 + (c + 0.5 + fb) * 360.0 / gw;
                    double[] ij = nativeOfGeo(Math.max(-89.999, Math.min(89.999, lat)), lon);
                    i = ij[0];
                    j = ij[1];
                } else {
                    i = i0 + (i1 - i0) * (r + fa) / (gh - 1.0);
                    j = j0 + (j1 - j0) * (c + fb) / (gw - 1.0);
                }
                f.sample(j * M_PER_NATIVE, i * M_PER_NATIVE, pt);
                if (pt.source == GlobalWeatherField.NONE) continue;
                if (n++ == 0) source = pt.source;
                float[] vals = {pt.t2C, pt.u10, pt.v10, pt.cloudLow, pt.cloudMid, pt.cloudHigh, pt.form, pt.lens, pt.fog,
                        pt.precipMmH, pt.thunder, pt.pressureHpa};
                for (int q = 0; q < 12; q++) if (!Float.isNaN(vals[q])) { m[q] += vals[q]; nm[q]++; }
                if (pt.precipMmH > wettest) { wettest = pt.precipMmH; type = pt.precipType; }
            }
            float[] mean = new float[12];
            for (int q = 0; q < 12; q++) mean[q] = nm[q] > 0 ? (float) (m[q] / nm[q]) : Float.NaN;
            if (n == 0) {
                pt.clear();
                mean = new float[]{pt.t2C, pt.u10, pt.v10, 0, 0, 0, pt.form, 0, 0, 0, 0, pt.pressureHpa};
            }
            t2[o] = mean[0]; u[o] = mean[1]; v[o] = mean[2]; low[o] = mean[3]; mid[o] = mean[4]; high[o] = mean[5];
            form[o] = mean[6]; lens[o] = mean[7]; fog[o] = mean[8]; rain[o] = mean[9]; thunder[o] = mean[10];
            press[o] = mean[11];
            ptype[o] = (byte) (mean[9] >= 0.05f ? type : 0);
            src[o] = (byte) source;
        }

        boolean hasSun() {
            return true;
        }

        /** Bilinear weights into the grid (one per thread). */
        static final class Cursor {
            final int[] idx = new int[4];
            final float[] w = new float[4];
        }

        private boolean locate(Cursor cu, double i, double j, double lat, double lon) {
            double x, y;
            if (global) {
                x = (lon + 180.0) / 360.0 * gw - 0.5;
                y = (90.0 - lat) / 180.0 * gh - 0.5;
            } else {
                x = (j - j0) / (j1 - j0) * (gw - 1);
                y = (i - i0) / (i1 - i0) * (gh - 1);
            }
            if (!Double.isFinite(x) || !Double.isFinite(y)) return false;
            int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
            float fx = (float) (x - x0), fy = (float) (y - y0);
            int ya = Math.max(0, Math.min(gh - 1, y0)), yb = Math.max(0, Math.min(gh - 1, y0 + 1));
            int xa, xb;
            if (global) { xa = Math.floorMod(x0, gw); xb = Math.floorMod(x0 + 1, gw); }
            else { xa = Math.max(0, Math.min(gw - 1, x0)); xb = Math.max(0, Math.min(gw - 1, x0 + 1)); }
            int[] idx = cu.idx;
            float[] wts = cu.w;
            idx[0] = ya * gw + xa; idx[1] = ya * gw + xb; idx[2] = yb * gw + xa; idx[3] = yb * gw + xb;
            wts[0] = (1 - fx) * (1 - fy); wts[1] = fx * (1 - fy); wts[2] = (1 - fx) * fy; wts[3] = fx * fy;
            return true;
        }

        private static float lerp(Cursor cu, float[] a) {
            float s = 0, ws = 0;
            for (int k = 0; k < 4; k++) {
                float v = a[cu.idx[k]];
                if (Float.isNaN(v)) continue;
                s += cu.w[k] * v;
                ws += cu.w[k];
            }
            return ws > 1e-6f ? s / ws : Float.NaN;
        }

        private static byte nearest(Cursor cu, byte[] a) {
            int best = 0;
            for (int k = 1; k < 4; k++) if (cu.w[k] > cu.w[best]) best = k;
            return a[cu.idx[best]];
        }

        double[] sunAt(double i, double j) {
            Cursor cu = new Cursor();
            if (!locate(cu, i, j, Double.NaN, Double.NaN)) return new double[]{0, 0, 1, 90};
            return new double[]{lerp(cu, sE), lerp(cu, sN), lerp(cu, sU), lerp(cu, sA)};
        }

        /** All values at a point: {t2, u, v, low, mid, high, form, lens, fog, rain, thunder, press, ptype, src, sunAlt}. */
        float[] point(double i, double j, double lat, double lon) {
            Cursor cu = new Cursor();
            if (!locate(cu, i, j, lat, lon)) return null;
            return new float[]{lerp(cu, t2), lerp(cu, u), lerp(cu, v), lerp(cu, low), lerp(cu, mid), lerp(cu, high),
                    lerp(cu, form), lerp(cu, lens), lerp(cu, fog), lerp(cu, rain), lerp(cu, thunder), lerp(cu, press),
                    nearest(cu, ptype), nearest(cu, src), lerp(cu, sA)};
        }

        void fill(Raster r) {
            int n = r.n;
            Cursor cu = new Cursor(), c2 = new Cursor();
            r.t2 = new float[n]; r.wu = new float[n]; r.wv = new float[n]; r.low = new float[n]; r.mid = new float[n];
            r.high = new float[n]; r.form = new float[n]; r.lens = new float[n]; r.fog = new float[n];
            r.rain = new float[n]; r.thunder = new float[n]; r.press = new float[n]; r.ptype = new byte[n];
            r.wsrc = new byte[n];
            r.sLow = new float[n]; r.sMid = new float[n]; r.sHigh = new float[n]; r.sForm = new float[n];
            r.sThunder = new float[n]; r.sRain = new float[n]; r.sdx = new float[n]; r.sdz = new float[n];
            for (int p = 0; p < n; p++) {
                if (!r.valid[p]) continue;
                double lat = r.lat != null ? r.lat[p] : Double.NaN, lon = r.lon != null ? r.lon[p] : Double.NaN;
                if (!locate(cu, r.ni[p], r.nj[p], lat, lon)) { r.wsrc[p] = 0; continue; }
                r.t2[p] = lerp(cu, t2); r.wu[p] = lerp(cu, u); r.wv[p] = lerp(cu, v); r.low[p] = lerp(cu, low);
                r.mid[p] = lerp(cu, mid); r.high[p] = lerp(cu, high); r.form[p] = lerp(cu, form);
                r.lens[p] = lerp(cu, lens); r.fog[p] = lerp(cu, fog); r.rain[p] = lerp(cu, rain);
                r.thunder[p] = lerp(cu, thunder); r.press[p] = lerp(cu, press);
                r.ptype[p] = nearest(cu, ptype); r.wsrc[p] = nearest(cu, src);
                // the shadow: the cloud the sun's ray to this ground passes through, about 2 km up
                float su = lerp(cu, sU), se = lerp(cu, sE), sn = lerp(cu, sN);
                r.sLow[p] = r.low[p]; r.sMid[p] = r.mid[p]; r.sHigh[p] = r.high[p]; r.sForm[p] = r.form[p];
                r.sThunder[p] = r.thunder[p]; r.sRain[p] = r.rain[p];
                if (su > 0.03f) {
                    double horiz = Math.min(60000, 2000.0 / su * Math.sqrt(Math.max(0, 1 - su * su)));
                    double h = Math.hypot(se, sn);
                    if (h > 1e-4) {
                        double dx = se / h * horiz, dz = -sn / h * horiz;   // towards the sun: east +x, north -z
                        double ni2 = r.ni[p] + dz / M_PER_NATIVE, nj2 = r.nj[p] + dx / M_PER_NATIVE;
                        double lat2 = lat, lon2 = lon;
                        if (global) {
                            double[] g = geoOfNative(ni2, nj2);
                            lat2 = g[0];
                            lon2 = g[1];
                        }
                        r.sdx[p] = (float) dx;
                        r.sdz[p] = (float) dz;
                        if (locate(c2, ni2, nj2, lat2, lon2)) {
                            r.sLow[p] = lerp(c2, low); r.sMid[p] = lerp(c2, mid); r.sHigh[p] = lerp(c2, high);
                            r.sForm[p] = lerp(c2, form); r.sThunder[p] = lerp(c2, thunder); r.sRain[p] = lerp(c2, rain);
                        }
                    }
                }
            }
        }
    }
}
