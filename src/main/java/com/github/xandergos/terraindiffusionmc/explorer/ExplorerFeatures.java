package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Named map features of a planet world, found on the explorer's planet grid ({@link ExplorerPlanet}: 1728 x 864 cells,
 * about 23 km at the equator on an Earth-sized planet) from the elevation and climate the world generator is steered by.
 * Computed once per world in a few seconds, cached, read-only (nothing here changes generation):
 * <ul>
 *   <li><b>Landmasses</b>: 8-connected land; a continent when it covers at least 1 % of the planet (Australia 1.5 %,
 *       Greenland 0.4 % of the Earth), else an island. Area, coastline (cell edges, so at this grid's 23 km
 *       "ruler" in Richardson's sense), highest and lowest point, mean height, hypsometric curve, Koeppen shares.</li>
 *   <li><b>Summits</b> by topographic prominence (the drop to the key col; union-find over cells from the highest down,
 *       the "elder" rule) and isolation (great-circle distance to the nearest higher cell).</li>
 *   <li><b>Ocean basins</b>: the same persistence on the sea floor upside down (deep basins separated by ridges and
 *       continents keep their own identity while their depth below the saddle exceeds 1000 m).</li>
 *   <li><b>Drainage</b>: priority-flood (Barnes, Lehman and Mulla 2014) from the world ocean gives every land cell a way
 *       down; closed depressions whose catchment is arid (UNEP aridity P/PET below 0.5, PET by Thornthwaite 1948) are
 *       endorheic and keep their water. Runoff by Budyko (1974); discharge accumulated downstream; rivers where it
 *       exceeds {@link #Q_RIVER}; Strahler (1957) stream order; watersheds by outlet.</li>
 *   <li><b>Continentality</b>: great-circle-ish distance to the world ocean (Dijkstra over the grid).</li>
 *   <li><b>Volcanoes</b>: the game's own young volcanic centres, a mountain only where the finished ground has one
 *       ({@link ExplorerVolcanoes}).</li>
 *   <li><b>Hazards</b> (with {@code worldgen.planet_tectonics}): a seismic hazard index falling off with distance from
 *       the nearest plate boundary, scaled by its rate (a heuristic, not a hazard model).</li>
 * </ul>
 * Names are generated from the world and the feature's place, and can be renamed ({@link ExplorerNames}). Feature ids
 * are the block position of the defining cell (peak, deepest point, mouth, outlet), so they stay with the place.
 */
final class ExplorerFeatures {
    private ExplorerFeatures() {}

    static final double CONTINENT_FRACTION = 0.01;
    static final double SUMMIT_MIN_PROMINENCE = 400;
    static final double BASIN_MIN_PERSISTENCE = 1000;
    static final double Q_RIVER = 60;          // m3/s: a river on this grid
    static final double DEPRESSION_MIN = 15;   // m below its spill level

    private static volatile Features cached;
    private static volatile String cachedKey;

    /** The features of the open planet world (computed on first use; null when the world is not a planet). */
    static Features get() throws java.io.IOException {
        if (!ExplorerPlanet.active()) return null;
        String key = ExplorerTiles.worldKey() + ":" + WorldPlanet.version();
        Features f = cached;
        if (f != null && key.equals(cachedKey)) return f;
        synchronized (ExplorerFeatures.class) {
            f = cached;
            if (f != null && key.equals(cachedKey)) return f;
            int opened = WorldCaches.number();
            ExplorerRaster.PlanetGrid g = ExplorerRaster.PlanetGrid.get();
            if (g == null) return null;
            long t0 = System.nanoTime();
            f = new Features(g, key);
            f.millis = (System.nanoTime() - t0) / 1_000_000;
            if (opened == WorldCaches.number()) {
                cached = f;
                cachedKey = key;
            }
            return f;
        }
    }

    /** The cached features, or null when not computed yet (never computes). */
    static Features peek() {
        Features f = cached;
        return f != null && (ExplorerTiles.worldKey() + ":" + WorldPlanet.version()).equals(cachedKey) ? f : null;
    }

    // =========================================================================
    // Records
    // =========================================================================

    record Place(int cell, double lat, double lon, long x, long z, double elev) {}

    /** A place that is no cell of the grid. */
    static Place placeAt(double lat, double lon, double elev) { return placeAt(-1, lat, WorldPlanet.wrap(lon, 360), elev); }

    private static Place placeAt(int cell, double lat, double lon, double elev) {
        return new Place(cell, lat, lon, Math.round(lon / 360.0 * WorldPlanet.periodBlocks()), Math.round(-lat / 90.0 * WorldPlanet.poleBlocks()), elev);
    }

    static final class Landmass {
        int id;
        String fid;
        boolean continent;
        int cells;
        double areaKm2, coastKm, meanElev;
        Place peak, low, centroid;
        /** The point of the landmass farthest from the sea (its pole of inaccessibility on the grid): where the name goes. */
        Place inner;
        double[] hypsometry = new double[11];   // elevation at 0, 10, ..., 100 % of the area (highest first)
        double[] koppenShare = new double[ExplorerPaint.KOPPEN.length];
        int summits;
        River longest;
    }

    static final class Summit {
        String fid;
        Place at;
        double prominence, isolationKm;
        Place col;
        int land;
    }

    static final class Basin {
        int id;
        String fid;
        Place deepest;
        /** The point of the basin farthest from land: where the name goes. */
        Place inner;
        double areaKm2, meanDepth;
        int cells;
    }

    static final class Watershed {
        int id;
        String fid;
        Place outlet;
        boolean endorheic;
        double areaKm2, dischargeM3s;
        int land;
        River main;
    }

    static final class River {
        String fid;
        Place mouth, source;
        double lengthKm, dischargeM3s;
        int order, land, watershed;
        boolean endorheic;
        float[] path;   // lat, lon pairs from the mouth up the main stem
    }

    /** One of the game's young volcanic centres, and what its ground says ({@link ExplorerVolcanoes}). */
    static final class Volcano {
        String fid;
        /** The centre (no height: its ground may not be made yet). */
        Place at;
        String kind;   // arc | rift | hotspot
        /** The centre in coarse cells, and the radius of the volcano's foot (km). */
        double row, col, reachKm;
        volatile ExplorerVolcanoes.Look look = ExplorerVolcanoes.Look.NOT_YET;
        /** The summit, where the ground is a mountain; set before {@link #look}. */
        volatile Place top;
    }

    /** A mountain range: a connected block of mountain land (Kapos et al. 2000 classes) between major river valleys. */
    static final class Range {
        String fid;
        Place top, at;          // highest cell; the label point (the middle of the spine)
        double areaKm2, meanElev, meanRelief, lengthKm, widthKm, axisDeg;
        int cells, summits, land;
        String type;            // Mountains | Range | Highlands
        float[] spine;          // lat, lon pairs along the range's axis, end to end
    }

    /** A lake: a closed depression filled by its water balance (to its spill level, or to where evaporation takes all). */
    static final class Lake {
        String fid;
        Place at, deepest;      // label point (farthest from the shore); lowest cell
        double areaKm2, depthM, levelM, catchmentKm2;
        int cells;
        boolean closed;         // evaporation takes all its inflow: no outlet (a terminal, likely saline lake)
    }

    /** A partly enclosed sea, gulf or bay: water mostly surrounded by land that passes the semicircle test. */
    static final class Gulf {
        String fid;
        Place at;               // the point farthest from land
        double areaKm2, mouthKm, enclosure;
        int cells;
        String type;            // sea | gulf | bay
    }

    // =========================================================================
    // The computation
    // =========================================================================

    static final class Features {
        final String key;
        final int w, h, n;
        final double R;
        /** Latitude of the rows (radians) and its cosine, longitude of the columns (degrees). */
        private final double[] phi, cosPhi, lonOf;
        /** The sines {@link #step} needs, from a row to the three round it and from a column to the three round it. */
        private final double[] rowSin, colSin;
        long millis;
        final float[] elev, temp, amp, precip;
        final int[] land;          // landmass index, -1 sea
        final int[] basin;         // ocean basin index (world ocean and inland seas), -1 land
        final int[] shed;          // watershed index, -1 sea or a basin too small to name
        final int[] down;          // next cell downstream (-1: into the sea or the end of an endorheic basin)
        final float[] q;           // discharge m3/s
        final byte[] order;        // Strahler order of river cells (0: no river)
        final float[] distSea;     // km to the world ocean (land), 0 at sea
        final byte[] edge;         // bit 1: landmass edge, 2: watershed divide, 4: basin edge
        final float[] hazard;      // 0..1, null without plates
        final List<Landmass> landmasses = new ArrayList<>();
        final List<Summit> summits = new ArrayList<>();
        final List<Basin> basins = new ArrayList<>();
        final List<Watershed> watersheds = new ArrayList<>();
        final List<River> rivers = new ArrayList<>();
        final List<Volcano> volcanoes = new ArrayList<>();
        final List<Range> ranges = new ArrayList<>();
        final List<Lake> lakes = new ArrayList<>();
        final List<Gulf> gulfs = new ArrayList<>();
        /** km to the nearest cell of the other kind (land to sea, sea to land), from the cell edge (about half a cell at the coast). */
        final float[] coastDist;
        /** Lake index of a land cell, -1 none. */
        final int[] lake;
        // left by drainage() for lakes(): filled level, depression of a cell, the depressions' lowest cells, runoff, PET
        private float[] fillT, runT, petT;
        private int[] depT, firstDepT;
        private List<int[]> depListT;
        final List<float[]> streams = new ArrayList<>();   // {order, lat0, lon0, lat1, lon1, ...}
        /** Discharge (m3/s) at each point of the same entry of {@link #streams}. */
        final List<float[]> streamQ = new ArrayList<>();

        Features(ExplorerRaster.PlanetGrid g, String key) {
            this.key = key;
            w = g.w;
            h = g.h;
            n = w * h;
            R = WorldPlanet.periodMetres() / (2 * Math.PI);
            phi = new double[h];
            cosPhi = new double[h];
            lonOf = new double[w];
            rowSin = new double[3 * h];
            colSin = new double[3 * w];
            for (int r = 0; r < h; r++) { phi[r] = Math.toRadians(lat(r)); cosPhi[r] = Math.cos(phi[r]); }
            for (int c = 0; c < w; c++) lonOf[c] = lon(c);
            for (int d = -1; d <= 1; d++) {
                for (int r = Math.max(0, -d); r < Math.min(h, h - d); r++) rowSin[3 * r + d + 1] = Math.sin((phi[r + d] - phi[r]) / 2);
                for (int c = 0; c < w; c++) colSin[3 * c + d + 1] = Math.sin(Math.toRadians(lonOf[Math.floorMod(c + d, w)] - lonOf[c]) / 2);
            }
            elev = g.ch[ExplorerRaster.PlanetGrid.ELEV];
            temp = g.ch[ExplorerRaster.PlanetGrid.TEMP];
            precip = g.ch[ExplorerRaster.PlanetGrid.PRECIP];
            amp = new float[n];
            float sc = Seasons.scale();
            for (int c = 0; c < n; c++)
                amp[c] = Math.min(30f, Seasons.climateAmplitude(g.ch[ExplorerRaster.PlanetGrid.TSTD][c], temp[c], Math.max(0, precip[c]), elev[c]) * sc);
            land = new int[n];
            basin = new int[n];
            shed = new int[n];
            down = new int[n];
            q = new float[n];
            order = new byte[n];
            distSea = new float[n];
            edge = new byte[n];
            coastDist = new float[n];
            lake = new int[n];
            boolean[] ocean = worldOcean();
            landmasses(g);
            summits();
            basins(ocean);
            drainage(ocean);
            continentality(ocean);
            coastDistance();
            innerPoints();
            lakes();
            ranges();
            gulfs(ocean);
            fillT = runT = petT = null;
            depT = firstDepT = null;
            depListT = null;
            PlanetMap pm = LocalTerrainProvider.planetMap();
            PlanetMap.Tectonics t = pm != null ? pm.tectonics() : null;
            hazard = t != null ? new float[n] : null;
            if (t != null) tectonics(t);
            volcanoes.addAll(ExplorerVolcanoes.centres());
            edges();
        }

        // ---- geometry
        double lat(int r) { return 90.0 - (r + 0.5) * 180.0 / h; }
        double lon(int c) { return -180.0 + (c + 0.5) * 360.0 / w; }
        double dyM() { return Math.PI * R / h; }
        double dxM(int r) { return 2 * Math.PI * R * Math.max(1e-4, Math.cos(Math.toRadians(lat(r)))) / w; }
        double areaKm2(int r) { return dxM(r) * dyM() / 1e6; }
        int cellAt(double latDeg, double lonDeg) {
            int r = (int) Math.floor((90.0 - latDeg) / 180.0 * h), c = (int) Math.floor((lonDeg + 180.0) / 360.0 * w);
            return Math.max(0, Math.min(h - 1, r)) * w + Math.floorMod(c, w);
        }
        double km(int a, int b) {
            int ra = a / w, rb = b / w;
            return arc(ra, rb, Math.sin((phi[rb] - phi[ra]) / 2), Math.sin(Math.toRadians(lonOf[b - rb * w] - lonOf[a - ra * w]) / 2));
        }
        /** {@link #km} between a cell and one of its 8 neighbours, to the last bit, without asking for a sine. */
        double step(int a, int b) {
            int ra = a / w, rb = b / w, ca = a - ra * w, dc = b - rb * w - ca;
            return arc(ra, rb, rowSin[3 * ra + rb - ra + 1], colSin[3 * ca + (dc == 0 ? 1 : dc == 1 || dc == 1 - w ? 2 : 0)]);
        }
        private double arc(int ra, int rb, double s, double t) {
            return 2 * R * Math.asin(Math.min(1, Math.sqrt(s * s + cosPhi[ra] * cosPhi[rb] * t * t))) / 1000;
        }
        /** The 8 neighbours of cell c (wrapped east-west), written into nb; returns how many. */
        int neighbours(int c, int[] nb) {
            int r = c / w, col = c % w, k = 0;
            for (int dr = -1; dr <= 1; dr++) {
                int rr = r + dr;
                if (rr < 0 || rr >= h) continue;
                for (int dc = -1; dc <= 1; dc++) {
                    if (dr == 0 && dc == 0) continue;
                    nb[k++] = rr * w + Math.floorMod(col + dc, w);
                }
            }
            return k;
        }
        Place place(int c) {
            return placeAt(c, lat(c / w), lon(c % w), elev[c]);
        }
        String fid(String kind, int c) {
            Place p = place(c);
            return kind + ":" + p.x() + ":" + p.z();
        }
        boolean isLand(int c) { return elev[c] >= 0; }

        /** The world ocean: the largest 8-connected body of sea; other seas count as land for drainage. */
        private boolean[] worldOcean() {
            int[] comp = new int[n];
            Arrays.fill(comp, -1);
            int[] stack = new int[n], nb = new int[8];
            int best = -1, bestSize = 0, id = 0;
            for (int s = 0; s < n; s++) {
                if (isLand(s) || comp[s] >= 0) continue;
                int sp = 0, size = 0;
                stack[sp++] = s;
                comp[s] = id;
                while (sp > 0) {
                    int c = stack[--sp];
                    size++;
                    int k = neighbours(c, nb);
                    for (int i = 0; i < k; i++) if (!isLand(nb[i]) && comp[nb[i]] < 0) { comp[nb[i]] = id; stack[sp++] = nb[i]; }
                }
                if (size > bestSize) { bestSize = size; best = id; }
                id++;
            }
            boolean[] o = new boolean[n];
            for (int c = 0; c < n; c++) o[c] = comp[c] == best && best >= 0;
            return o;
        }

        // ---- landmasses
        private void landmasses(ExplorerRaster.PlanetGrid g) {
            Arrays.fill(land, -1);
            int[] stack = new int[n], nb = new int[8];
            double planetKm2 = 4 * Math.PI * R * R / 1e6;
            float[] sd = g.ch[ExplorerRaster.PlanetGrid.TSTD], cv = g.ch[ExplorerRaster.PlanetGrid.PCV];
            for (int s = 0; s < n; s++) {
                if (!isLand(s) || land[s] >= 0) continue;
                int id = landmasses.size(), sp = 0, cnt = 0;
                Landmass L = new Landmass();
                L.id = id;
                int[] buf = new int[64];
                stack[sp++] = s;
                land[s] = id;
                int peak = s, low = s;
                double area = 0, sumE = 0, coast = 0, cx = 0, cy = 0, cz = 0;
                while (sp > 0) {
                    int c = stack[--sp];
                    if (cnt == buf.length) buf = Arrays.copyOf(buf, cnt * 2);
                    buf[cnt++] = c;
                    int r = c / w;
                    double a = areaKm2(r);
                    area += a;
                    sumE += a * elev[c];
                    if (elev[c] > elev[peak]) peak = c;
                    if (elev[c] < elev[low]) low = c;
                    double la = Math.toRadians(lat(r)), lo = Math.toRadians(lon(c % w));
                    cx += a * Math.cos(la) * Math.cos(lo);
                    cy += a * Math.cos(la) * Math.sin(lo);
                    cz += a * Math.sin(la);
                    // coastline: the land-sea edges of the 4 sides
                    int col = c % w;
                    if (!isLand(r * w + Math.floorMod(col - 1, w))) coast += dyM() / 1000;
                    if (!isLand(r * w + Math.floorMod(col + 1, w))) coast += dyM() / 1000;
                    if (r > 0 && !isLand(c - w)) coast += dxM(r) / 1000;
                    if (r < h - 1 && !isLand(c + w)) coast += dxM(r) / 1000;
                    int k = neighbours(c, nb);
                    for (int i = 0; i < k; i++) if (isLand(nb[i]) && land[nb[i]] < 0) { land[nb[i]] = id; stack[sp++] = nb[i]; }
                }
                L.cells = cnt;
                L.areaKm2 = area;
                L.coastKm = coast;
                L.meanElev = sumE / area;
                L.peak = place(peak);
                L.low = place(low);
                L.fid = fid("land", peak);
                L.continent = area >= CONTINENT_FRACTION * planetKm2;
                double cl = Math.toDegrees(Math.atan2(cz, Math.hypot(cx, cy))), cn = Math.toDegrees(Math.atan2(cy, cx));
                L.centroid = place(cellAt(cl, cn));
                // hypsometry and Koeppen shares
                int[] mem = Arrays.copyOf(buf, cnt);
                if (cnt >= 8) {
                    long[] ord = new long[cnt];   // highest first
                    for (int i = 0; i < cnt; i++) ord[i] = sortKey(-elev[mem[i]], i);
                    Arrays.sort(ord);
                    double acc = 0;
                    int next = 0;
                    for (int i = 0; i < cnt && next <= 10; i++) {
                        int c = mem[(int) ord[i]];
                        acc += areaKm2(c / w);
                        while (next <= 10 && acc >= area * next / 10.0 - 1e-9) { L.hypsometry[next] = elev[c]; next++; }
                    }
                    while (next <= 10) L.hypsometry[next++] = elev[mem[(int) ord[cnt - 1]]];
                } else Arrays.fill(L.hypsometry, elev[peak]);
                for (int c : mem) {
                    int k = ExplorerPaint.koppen(temp[c], sd[c] / 100.0, Math.max(0, precip[c]), cv[c], lat(c / w));
                    L.koppenShare[k] += areaKm2(c / w) / area;
                }
                landmasses.add(L);
            }
        }

        // ---- summits by prominence and isolation
        private void summits() {
            int m = 0;
            for (int c = 0; c < n; c++) if (isLand(c)) m++;
            long[] ord = new long[m];
            int k = 0;
            for (int c = 0; c < n; c++) if (isLand(c)) ord[k++] = sortKey(-elev[c], c);
            Arrays.sort(ord);
            int[] parent = new int[n], peakOf = new int[n];
            Arrays.fill(parent, -1);
            double[] prom = new double[n];
            int[] col = new int[n];
            Arrays.fill(col, -1);
            int[] nb = new int[8], roots = new int[8];
            for (long key : ord) {
                int c = (int) key;
                parent[c] = c;
                peakOf[c] = c;
                int nr = 0;
                int kk = neighbours(c, nb);
                for (int i = 0; i < kk; i++) {
                    if (parent[nb[i]] < 0) continue;
                    int r = find(parent, nb[i]);
                    boolean seen = false;
                    for (int j = 0; j < nr; j++) if (roots[j] == r) { seen = true; break; }
                    if (!seen) roots[nr++] = r;
                }
                if (nr == 0) continue;
                int top = roots[0];
                for (int j = 1; j < nr; j++) if (elev[peakOf[roots[j]]] > elev[peakOf[top]]) top = roots[j];
                for (int j = 0; j < nr; j++) {
                    int r = roots[j];
                    if (r == top) continue;
                    int p = peakOf[r];
                    prom[p] = elev[p] - elev[c];
                    col[p] = c;
                    parent[r] = top;
                }
                parent[c] = top;
            }
            for (int c = 0; c < n; c++) if (isLand(c) && parent[c] == c) { prom[peakOf[c]] = elev[peakOf[c]]; }
            List<Integer> cand = new ArrayList<>();
            for (int c = 0; c < n; c++) if (isLand(c) && prom[c] >= SUMMIT_MIN_PROMINENCE && (peakIsLocal(c))) cand.add(c);
            cand.sort((a, b) -> Float.compare(elev[b], elev[a]));
            if (cand.size() > 600) cand = cand.subList(0, 600);
            for (int c : cand) {
                Summit s = new Summit();
                s.at = place(c);
                s.fid = fid("peak", c);
                s.prominence = prom[c];
                s.col = col[c] >= 0 ? place(col[c]) : null;
                s.land = land[c];
                s.isolationKm = isolation(c);
                summits.add(s);
                if (s.land >= 0) landmasses.get(s.land).summits++;
            }
        }

        private boolean peakIsLocal(int c) {
            int[] nb = new int[8];
            int k = neighbours(c, nb);
            for (int i = 0; i < k; i++) if (elev[nb[i]] > elev[c]) return false;
            return true;
        }

        /**
         * Distance to the nearest higher cell. Row after row away from the summit's own, and in each row from its column
         * outwards both ways: the first higher cell met is the row's nearest. It ends at the row, and in a row at the
         * column, that cannot be nearer than the best so far; so no cell is looked at twice.
         */
        private double isolation(int c) {
            int r0 = c / w, c0 = c % w;
            double best = Double.POSITIVE_INFINITY, rowKm = dyM() / 1000;
            for (int d = 0; d < h && d * rowKm < best; d++)
                for (int side = 0; side < (d == 0 ? 1 : 2); side++) {
                    int r = side == 0 ? r0 - d : r0 + d;
                    if (r < 0 || r >= h) continue;
                    int most = w / 2;
                    if (best < Double.POSITIVE_INFINITY) {
                        // the column whose cell lies as far as the best so far (the haversine formula of km(), solved for the longitude)
                        double half = Math.sin(best * 500 / R), row = Math.sin((phi[r] - phi[r0]) / 2);
                        double t = (half * half - row * row) / (cosPhi[r0] * cosPhi[r]);
                        if (t <= 0) continue;
                        if (t < 1) most = Math.min(most, (int) (Math.asin(Math.sqrt(t)) / Math.PI * w) + 1);
                    }
                    for (int dc = 0; dc <= most; dc++) {
                        int east = r * w + Math.floorMod(c0 + dc, w), west = r * w + Math.floorMod(c0 - dc, w);
                        boolean e = elev[east] > elev[c], f = elev[west] > elev[c];
                        if (e) best = Math.min(best, km(c, east));
                        if (f) best = Math.min(best, km(c, west));
                        if (e || f) break;
                    }
                }
            return Double.isInfinite(best) ? Math.PI * R / 1000 : best;
        }

        // ---- ocean basins: persistence of the sea floor
        private void basins(boolean[] ocean) {
            Arrays.fill(basin, -1);
            int m = 0;
            for (int c = 0; c < n; c++) if (!isLand(c)) m++;
            long[] ord = new long[m];
            int k = 0;
            for (int c = 0; c < n; c++) if (!isLand(c)) ord[k++] = sortKey(elev[c], c);   // deepest first
            Arrays.sort(ord);
            int[] parent = new int[n], deepOf = new int[n], size = new int[n], insert = new int[n], merged = new int[n];
            Arrays.fill(parent, -1);
            Arrays.fill(merged, -1);
            boolean[] keep = new boolean[n];
            int[] nb = new int[8], roots = new int[8];
            for (long key : ord) {
                int c = (int) key;
                parent[c] = c;
                deepOf[c] = c;
                size[c] = 1;
                int nr = 0, kk = neighbours(c, nb);
                for (int i = 0; i < kk; i++) {
                    if (parent[nb[i]] < 0) continue;
                    int r = find(parent, nb[i]);
                    boolean seen = false;
                    for (int j = 0; j < nr; j++) if (roots[j] == r) { seen = true; break; }
                    if (!seen) roots[nr++] = r;
                }
                if (nr == 0) { insert[c] = c; continue; }
                int top = roots[0];
                for (int j = 1; j < nr; j++) if (elev[deepOf[roots[j]]] < elev[deepOf[top]]) top = roots[j];
                for (int j = 0; j < nr; j++) {
                    int r = roots[j];
                    if (r == top) continue;
                    int d = deepOf[r];
                    if (elev[c] - elev[d] >= BASIN_MIN_PERSISTENCE && size[r] >= 300) keep[d] = true;
                    merged[d] = deepOf[top];
                    parent[r] = top;
                    size[top] += size[r];
                }
                parent[c] = top;
                size[top]++;
                insert[c] = deepOf[top];
            }
            for (int c = 0; c < n; c++) if (!isLand(c) && parent[c] == c) keep[deepOf[c]] = true;
            int[] idOf = new int[n];
            Arrays.fill(idOf, -1);
            for (int c = 0; c < n; c++) {
                if (isLand(c)) continue;
                int d = insert[c];
                int start = d;
                while (!keep[d] && merged[d] >= 0) d = merged[d];
                if (idOf[d] < 0) {
                    Basin b = new Basin();
                    b.id = basins.size();
                    b.deepest = place(d);
                    b.fid = fid("sea", d);
                    idOf[d] = b.id;
                    basins.add(b);
                }
                Basin b = basins.get(idOf[d]);
                basin[c] = b.id;
                b.cells++;
                double a = areaKm2(c / w);
                b.areaKm2 += a;
                b.meanDepth += a * elev[c];
                if (start != d) insert[c] = d;   // shorten later walks
            }
            for (Basin b : basins) b.meanDepth /= Math.max(1e-9, b.areaKm2);
        }

        // ---- drainage: priority flood, endorheic depressions, discharge, Strahler order, watersheds, rivers
        private void drainage(boolean[] ocean) {
            Arrays.fill(down, -1);
            Arrays.fill(shed, -1);
            float[] fill = new float[n];
            boolean[] done = new boolean[n];
            int[] pop = new int[n];
            int np = 0;
            Heap heap = new Heap(n / 4 + 16);
            int[] nb = new int[8];
            for (int c = 0; c < n; c++) if (ocean[c]) { done[c] = true; fill[c] = elev[c]; }
            for (int c = 0; c < n; c++) {
                if (!ocean[c]) continue;
                int k = neighbours(c, nb);
                for (int i = 0; i < k; i++) {
                    int o = nb[i];
                    if (done[o]) continue;
                    done[o] = true;
                    fill[o] = Math.max(elev[o], 0f);
                    down[o] = -1;   // into the sea
                    heap.push(fill[o], o);
                }
            }
            while (heap.size > 0) {
                int c = heap.pop();
                pop[np++] = c;
                int k = neighbours(c, nb);
                for (int i = 0; i < k; i++) {
                    int o = nb[i];
                    if (done[o]) continue;
                    done[o] = true;
                    fill[o] = Math.max(elev[o], fill[c] + 0.01f);
                    down[o] = c;
                    heap.push(fill[o], o);
                }
            }
            // climate: Thornthwaite PET, Budyko runoff
            float[] pet = new float[n], run = new float[n];
            double[][] days = new double[h][];
            for (int r = 0; r < h; r++) days[r] = monthDays(lat(r));
            for (int t = 0; t < np; t++) {
                int c = pop[t];
                double la = lat(c / w);
                pet[c] = (float) thornthwaite(temp[c], amp[c], la, days[c / w]);
                double p = Math.max(0, precip[c]);
                if (p <= 0) continue;
                double phi = pet[c] / p;
                double ep = phi <= 1e-6 ? 0 : Math.sqrt(phi * Math.tanh(1 / phi) * (1 - Math.exp(-phi)));
                run[c] = (float) (p * Math.max(0, 1 - ep));
            }
            // depressions: connected cells filled more than DEPRESSION_MIN above the ground
            int[] dep = new int[n];
            Arrays.fill(dep, -1);
            List<int[]> depList = new ArrayList<>();   // {lowest cell}
            int[] stack = new int[n];
            for (int t = 0; t < np; t++) {
                int s = pop[t];
                if (dep[s] >= 0 || fill[s] - elev[s] < DEPRESSION_MIN) continue;
                int id = depList.size(), sp = 0, low = s;
                stack[sp++] = s;
                dep[s] = id;
                while (sp > 0) {
                    int c = stack[--sp];
                    if (elev[c] < elev[low]) low = c;
                    int k = neighbours(c, nb);
                    for (int i = 0; i < k; i++) {
                        int o = nb[i];
                        if (!ocean[o] && dep[o] < 0 && fill[o] - elev[o] >= DEPRESSION_MIN) { dep[o] = id; stack[sp++] = o; }
                    }
                }
                depList.add(new int[]{low});
            }
            // the first depression downstream of each cell, in pop order (a cell's downstream cell was popped before it)
            int[] firstDep = new int[n];
            Arrays.fill(firstDep, -1);
            for (int t = 0; t < np; t++) {
                int c = pop[t];
                firstDep[c] = dep[c] >= 0 ? dep[c] : down[c] >= 0 ? firstDep[down[c]] : -1;
            }
            double[] depP = new double[depList.size()], depE = new double[depList.size()];
            for (int t = 0; t < np; t++) {
                int c = pop[t], d = firstDep[c];
                if (d < 0) continue;
                double a = areaKm2(c / w);
                depP[d] += a * Math.max(0, precip[c]);
                depE[d] += a * pet[c];
            }
            boolean[] endo = new boolean[depList.size()];
            for (int d = 0; d < endo.length; d++) endo[d] = depE[d] > 0 && depP[d] / depE[d] < 0.5;
            // discharge downstream (upstream cells first); water reaching an endorheic depression stays there
            for (int t = np - 1; t >= 0; t--) {
                int c = pop[t];
                q[c] += (float) (run[c] * areaKm2(c / w) * 1e6 / 1000 / 3.15576e7);
                int dn = down[c];
                if (dn < 0) continue;
                if (dep[c] >= 0 && endo[dep[c]]) continue;
                q[dn] += q[c];
            }
            // Strahler order
            byte[] inMax = new byte[n], inCnt = new byte[n];
            for (int t = np - 1; t >= 0; t--) {
                int c = pop[t];
                if (q[c] < Q_RIVER || (dep[c] >= 0 && endo[dep[c]])) continue;
                int o = inMax[c] == 0 ? 1 : inCnt[c] >= 2 ? inMax[c] + 1 : inMax[c];
                order[c] = (byte) Math.min(12, o);
                int dn = down[c];
                if (dn < 0) continue;
                if (order[c] > inMax[dn]) { inMax[dn] = order[c]; inCnt[dn] = 1; }
                else if (order[c] == inMax[dn] && inCnt[dn] < 100) inCnt[dn]++;
            }
            // watersheds: by the outlet into the sea, or the endorheic depression they drain into
            int[] shedOfOutlet = new int[n];
            Arrays.fill(shedOfOutlet, -1);
            int[] endoShed = new int[depList.size()];
            Arrays.fill(endoShed, -1);
            int[] tmpShed = new int[n];
            Arrays.fill(tmpShed, -1);
            List<double[]> shedAcc = new ArrayList<>();   // area, discharge
            List<int[]> shedOut = new ArrayList<>();      // outlet cell, endorheic
            for (int t = 0; t < np; t++) {
                int c = pop[t];
                int s;
                if (dep[c] >= 0 && endo[dep[c]]) {
                    int d = dep[c];
                    if (endoShed[d] < 0) { endoShed[d] = shedOut.size(); shedOut.add(new int[]{depList.get(d)[0], 1}); shedAcc.add(new double[2]); }
                    s = endoShed[d];
                } else if (down[c] < 0) {
                    s = shedOut.size();
                    shedOut.add(new int[]{c, 0});
                    shedAcc.add(new double[2]);
                } else s = tmpShed[down[c]];
                tmpShed[c] = s;
                shedAcc.get(s)[0] += areaKm2(c / w);
            }
            for (int s = 0; s < shedOut.size(); s++) {
                int[] o = shedOut.get(s);
                shedAcc.get(s)[1] = o[1] == 1 ? 0 : q[o[0]];
            }
            // name only the large ones: at least 100 000 km2, or an endorheic basin of 20 000 km2
            int[] idOf = new int[shedOut.size()];
            Arrays.fill(idOf, -1);
            for (int s = 0; s < shedOut.size(); s++) {
                int[] o = shedOut.get(s);
                double a = shedAcc.get(s)[0];
                if (a < (o[1] == 1 ? 20_000 : 100_000)) continue;
                Watershed ws = new Watershed();
                ws.id = watersheds.size();
                ws.outlet = place(o[0]);
                ws.fid = fid(o[1] == 1 ? "sink" : "shed", o[0]);
                ws.endorheic = o[1] == 1;
                ws.areaKm2 = a;
                ws.dischargeM3s = shedAcc.get(s)[1];
                ws.land = land[o[0]];
                idOf[s] = ws.id;
                watersheds.add(ws);
            }
            for (int c = 0; c < n; c++) if (tmpShed[c] >= 0) shed[c] = idOf[tmpShed[c]];
            // rivers: the main stems of the larger mouths, up the branch of largest discharge
            int[] head = new int[n], nxt = new int[n];
            Arrays.fill(head, -1);
            for (int t = 0; t < np; t++) {
                int c = pop[t], dn = down[c];
                if (dn >= 0 && order[c] > 0) { nxt[c] = head[dn]; head[dn] = c; }
            }
            List<Integer> mouths = new ArrayList<>();
            for (int t = 0; t < np; t++) {
                int c = pop[t];
                if (order[c] <= 0) continue;
                int dn = down[c];
                boolean end = dn < 0 || order[dn] == 0;
                if (end && order[c] >= 3) mouths.add(c);
            }
            mouths.sort((a, b) -> Float.compare(q[b], q[a]));
            if (mouths.size() > 250) mouths = mouths.subList(0, 250);
            for (int mth : mouths) {
                River rv = new River();
                rv.mouth = place(mth);
                rv.fid = fid("river", mth);
                rv.dischargeM3s = q[mth];
                rv.order = order[mth];
                rv.land = land[mth];
                rv.watershed = shed[mth];
                rv.endorheic = down[mth] >= 0 && dep[down[mth]] >= 0 && endo[dep[down[mth]]];
                List<Integer> path = new ArrayList<>();
                int c = mth;
                double len = 0;
                while (c >= 0 && path.size() < 20000) {
                    path.add(c);
                    int best = -1;
                    for (int u = head[c]; u >= 0; u = nxt[u]) if (best < 0 || q[u] > q[best]) best = u;
                    if (best >= 0) len += km(c, best);
                    c = best;
                }
                rv.lengthKm = len + Math.sqrt(areaKm2(mth / w)) / 2;
                rv.source = place(path.get(path.size() - 1));
                rv.path = new float[path.size() * 2];
                for (int i = 0; i < path.size(); i++) { rv.path[2 * i] = (float) lat(path.get(i) / w); rv.path[2 * i + 1] = (float) lon(path.get(i) % w); }
                rivers.add(rv);
                if (rv.land >= 0) {
                    Landmass L = landmasses.get(rv.land);
                    if (L.longest == null || L.longest.lengthKm < rv.lengthKm) L.longest = rv;
                }
                if (rv.watershed >= 0) {
                    Watershed ws = watersheds.get(rv.watershed);
                    if (ws.main == null || ws.main.dischargeM3s < rv.dischargeM3s) ws.main = rv;
                }
            }
            fillT = fill; runT = run; petT = pet; depT = dep; firstDepT = firstDep; depListT = depList;
            // stream chains for drawing: runs of one order, each cell to the next downstream
            for (int t = np - 1; t >= 0; t--) {
                int c = pop[t];
                if (order[c] <= 0) continue;
                int same = 0;
                for (int u = head[c]; u >= 0; u = nxt[u]) if (order[u] == order[c]) same++;
                if (same == 1) continue;   // the middle of a chain: drawn from its start
                List<Integer> chain = new ArrayList<>();
                int x = c;
                chain.add(x);
                while (true) {
                    int dn = down[x];
                    if (dn < 0) break;
                    chain.add(dn);
                    if (order[dn] != order[c]) break;
                    int s2 = 0;
                    for (int u = head[dn]; u >= 0; u = nxt[u]) if (order[u] == order[c]) s2++;
                    if (s2 != 1) break;
                    x = dn;
                    if (chain.size() > 4000) break;
                }
                float[] a = new float[1 + 2 * chain.size()];
                a[0] = order[c];
                for (int i = 0; i < chain.size(); i++) { a[1 + 2 * i] = (float) lat(chain.get(i) / w); a[2 + 2 * i] = (float) lon(chain.get(i) % w); }
                streams.add(a);
                float[] f = new float[chain.size()];
                for (int i = 0; i < f.length; i++) f[i] = q[chain.get(i)] > 0 ? q[chain.get(i)] : i > 0 ? f[i - 1] : 0;
                streamQ.add(f);
            }
        }

        // ---- continentality: distance to the world ocean
        private void continentality(boolean[] ocean) {
            Arrays.fill(distSea, Float.POSITIVE_INFINITY);
            Heap heap = new Heap(n / 4 + 16);
            int[] nb = new int[8];
            for (int c = 0; c < n; c++) if (ocean[c]) { distSea[c] = 0; }
            for (int c = 0; c < n; c++) {
                if (!ocean[c]) continue;
                int k = neighbours(c, nb);
                for (int i = 0; i < k; i++) if (!ocean[nb[i]]) { heap.push(0, c); break; }
            }
            while (heap.size > 0) {
                float d0 = heap.topKey();
                int c = heap.pop();
                if (d0 > distSea[c]) continue;
                int k = neighbours(c, nb);
                for (int i = 0; i < k; i++) {
                    int o = nb[i];
                    if (ocean[o] || distSea[o] <= distSea[c]) continue;   // no way through c is shorter than c's own
                    float d = (float) (distSea[c] + step(c, o));
                    if (d < distSea[o]) { distSea[o] = d; heap.push(d, o); }
                }
            }
        }

        // ---- distance to the coast, both ways
        private void coastDistance() {
            Arrays.fill(coastDist, Float.POSITIVE_INFINITY);
            Heap heap = new Heap(n / 8 + 16);
            int[] nb = new int[8];
            for (int c = 0; c < n; c++) {
                int k = neighbours(c, nb);
                float best = Float.POSITIVE_INFINITY;
                for (int i = 0; i < k; i++) if (isLand(nb[i]) != isLand(c)) best = (float) Math.min(best, step(c, nb[i]) / 2);
                if (best < Float.POSITIVE_INFINITY) { coastDist[c] = best; heap.push(best, c); }
            }
            while (heap.size > 0) {
                float d0 = heap.topKey();
                int c = heap.pop();
                if (d0 > coastDist[c]) continue;
                int k = neighbours(c, nb);
                for (int i = 0; i < k; i++) {
                    int o = nb[i];
                    if (coastDist[o] <= coastDist[c] || isLand(o) != isLand(c)) continue;
                    float d = (float) (coastDist[c] + step(c, o));
                    if (d < coastDist[o]) { coastDist[o] = d; heap.push(d, o); }
                }
            }
            for (int c = 0; c < n; c++) if (Float.isInfinite(coastDist[c])) coastDist[c] = (float) (Math.PI * R / 1000);
        }

        /** The label points of landmasses and basins: their cells farthest from the coast (poles of inaccessibility). */
        private void innerPoints() {
            int[] bl = new int[landmasses.size()], bb = new int[basins.size()];
            Arrays.fill(bl, -1);
            Arrays.fill(bb, -1);
            for (int c = 0; c < n; c++) {
                if (land[c] >= 0 && (bl[land[c]] < 0 || coastDist[c] > coastDist[bl[land[c]]])) bl[land[c]] = c;
                if (basin[c] >= 0 && (bb[basin[c]] < 0 || coastDist[c] > coastDist[bb[basin[c]]])) bb[basin[c]] = c;
            }
            for (Landmass l : landmasses) l.inner = bl[l.id] >= 0 ? place(bl[l.id]) : l.centroid;
            for (Basin b : basins) b.inner = bb[b.id] >= 0 ? place(bb[b.id]) : b.deepest;
        }

        // ---- lakes: the closed depressions of the drainage, filled by their water balance
        /**
         * Every closed depression (at least {@link #DEPRESSION_MIN} below its spill level) takes the runoff of its own
         * catchment plus what the depressions upstream spill. Its surface loses open-water evaporation (PET less the
         * rain on it). If the inflow can feed the whole surface at the spill level the lake fills and spills the rest
         * downstream; otherwise it rises from its lowest cell only until its evaporating area balances the inflow, as
         * a closed (terminal) lake. This is the steady water balance of closed-basin lakes (the "lake area ratio" of
         * palaeolake studies, e.g. Mason et al. 1994), on the planet grid. Depressions holding sea floor (inland seas)
         * are left to the basins.
         */
        private void lakes() {
            Arrays.fill(lake, -1);
            int nd = depListT.size();
            if (nd == 0) return;
            int[] cnt = new int[nd];
            for (int c = 0; c < n; c++) if (depT[c] >= 0) cnt[depT[c]]++;
            int[][] cells = new int[nd][];
            for (int d = 0; d < nd; d++) cells[d] = new int[cnt[d]];
            Arrays.fill(cnt, 0);
            boolean[] sea = new boolean[nd];
            for (int c = 0; c < n; c++) {
                int d = depT[c];
                if (d < 0) continue;
                cells[d][cnt[d]++] = c;
                if (elev[c] < 0) sea[d] = true;
            }
            double[] inflow = new double[nd], catchment = new double[nd];   // m3/yr, km2
            for (int c = 0; c < n; c++) {
                int d = firstDepT[c];
                if (d < 0) continue;
                double a = areaKm2(c / w);
                inflow[d] += runT[c] / 1000.0 * a * 1e6;
                catchment[d] += a;
            }
            // upstream first: the filled surface falls downstream
            Integer[] ord = new Integer[nd];
            for (int d = 0; d < nd; d++) ord[d] = d;
            Arrays.sort(ord, (a, b) -> Float.compare(fillT[depListT.get(b)[0]], fillT[depListT.get(a)[0]]));
            for (int d : ord) {
                int[] cs = cells[d];
                Integer[] byElev = new Integer[cs.length];
                for (int i = 0; i < cs.length; i++) byElev[i] = cs[i];
                Arrays.sort(byElev, (a, b) -> Float.compare(elev[a], elev[b]));
                double evapFull = 0, areaFull = 0;
                for (int c : cs) {
                    double a = areaKm2(c / w);
                    areaFull += a;
                    evapFull += Math.max(0, petT[c] - Math.max(0, precip[c])) / 1000.0 * a * 1e6;
                }
                // where the spill goes: down from the lowest cell until out of the depression
                int x = depListT.get(d)[0], guard = 0;
                while (x >= 0 && depT[x] == d && guard++ < n) x = down[x];
                int next = x >= 0 ? firstDepT[x] : -1;
                boolean closed = inflow[d] < evapFull;
                if (!closed && next >= 0 && next != d) { inflow[next] += inflow[d] - evapFull; catchment[next] += catchment[d]; }
                if (sea[d]) continue;
                List<Integer> mem = new ArrayList<>();
                double area = 0, evap = 0, level = fillT[depListT.get(d)[0]];
                if (!closed) for (int c : cs) { mem.add(c); area += areaKm2(c / w); }
                else {
                    for (int c : byElev) {
                        double a = areaKm2(c / w), e = Math.max(0, petT[c] - Math.max(0, precip[c])) / 1000.0 * a * 1e6;
                        if (evap >= inflow[d]) break;
                        if (evap + e > inflow[d] && (inflow[d] - evap) < 0.5 * e) break;   // less than half the next cell's worth
                        mem.add(c);
                        area += a;
                        evap += e;
                        level = elev[c];
                    }
                }
                if (mem.size() < 2) continue;
                Lake L = new Lake();
                int id = lakes.size();
                int low = mem.get(0);
                for (int c : mem) { lake[c] = id; if (elev[c] < elev[low]) low = c; }
                L.cells = mem.size();
                L.areaKm2 = area;
                L.levelM = level;
                L.depthM = level - elev[low];
                L.closed = closed;
                L.catchmentKm2 = catchment[d];
                L.deepest = place(low);
                L.fid = fid("lake", low);
                // the label point: the lake cell farthest from its shore
                List<Integer> shore = new ArrayList<>();
                int[] nb = new int[8];
                for (int c : mem) {
                    int k = neighbours(c, nb);
                    for (int i = 0; i < k; i++) if (lake[nb[i]] != id) { shore.add(nb[i]); }
                }
                int best = low;
                double bestD = -1;
                int stepS = Math.max(1, shore.size() / 400);
                for (int c : mem) {
                    double m = Double.POSITIVE_INFINITY;
                    for (int i = 0; i < shore.size(); i += stepS) m = Math.min(m, km(c, shore.get(i)));
                    if (m > bestD) { bestD = m; best = c; }
                }
                L.at = place(best);
                lakes.add(L);
            }
            lakes.sort((a, b) -> Double.compare(b.areaKm2, a.areaKm2));
            for (int c = 0; c < n; c++) lake[c] = -1;
            for (int id = 0; id < lakes.size(); id++) {
                Lake L = lakes.get(id);
                // re-mark by the sorted index: walk the depression again (cells of the lake are those whose depression holds its lowest cell)
                int d = depT[L.deepest.cell()];
                double lvl = L.levelM;
                for (int c : cells[d]) if (elev[c] <= lvl + 1e-3) lake[c] = id;
            }
        }

        // ---- mountain ranges
        /** Strahler order of the planet grid's river valleys that part one range from the next. */
        static final int RANGE_GAP_ORDER = 5;
        static final double RANGE_MIN_KM2 = 15_000;
        /** Height (m) of the lower block's top above the pass at which two mountain blocks stay separate ranges. */
        static final double RANGE_SPLIT_DROP = 1200;

        /**
         * Mountain land by the classes of Kapos, Rhind, Edwards, Price and Ravilious (2000, UNEP-WCMC; also Blyth et al.
         * 2002): above 2500 m; 1500-2500 m with slopes of 2 degrees; 1000-1500 m with slopes of 5 degrees or a local
         * elevation range above 300 m; 300-1000 m with a local range above 300 m. On this grid the local range is taken
         * over a cell and its 8 neighbours (about 70 km across instead of their 7 km radius) and slopes between
         * neighbouring cells, which the 23 km cells flatten. Ranges are the connected blocks of mountain land, parted
         * where the pass between two massifs lies {@value #RANGE_SPLIT_DROP} m or more below the lower one's top, and
         * where a major river (Strahler order {@value #RANGE_GAP_ORDER} or more on this grid) runs through, as valleys
         * part real ranges; each needs a summit of {@link #SUMMIT_MIN_PROMINENCE} m prominence. The axis is the
         * principal component of its cells (weighted by height above its foot), the spine the crest's mean offset
         * along it.
         */
        private void ranges() {
            boolean[] mt = new boolean[n];
            int[] nb = new int[8];
            float[] ler = new float[n];
            for (int c = 0; c < n; c++) {
                if (!isLand(c)) continue;
                float e = elev[c], mx = e, mn = e;
                double steep = 0;
                int k = neighbours(c, nb);
                for (int i = 0; i < k; i++) {
                    float o = Math.max(0f, elev[nb[i]]);
                    mx = Math.max(mx, o);
                    mn = Math.min(mn, o);
                    steep = Math.max(steep, Math.abs(o - e) / (step(c, nb[i]) * 1000));
                }
                double slope = Math.toDegrees(Math.atan(steep));
                ler[c] = mx - mn;
                boolean m = e >= 2500 || (e >= 1500 && slope >= 2) || (e >= 1000 && (slope >= 5 || ler[c] > 300)) || (e >= 300 && ler[c] > 300);
                mt[c] = m && order[c] < RANGE_GAP_ORDER;
            }
            boolean[] isTop = new boolean[n];
            for (Summit s : summits) isTop[s.at.cell()] = true;
            // parted where the pass between two massifs lies deep: a sweep from the highest mountain cell down joins
            // two blocks where they meet unless the lower one's top stands RANGE_SPLIT_DROP or more above the pass
            int m0 = 0;
            for (int c = 0; c < n; c++) if (mt[c]) m0++;
            long[] ord = new long[m0];
            int q0 = 0;
            for (int c = 0; c < n; c++) if (mt[c]) ord[q0++] = sortKey(-elev[c], c);
            Arrays.sort(ord);
            int[] parent = new int[n], peakOf = new int[n], roots = new int[8];
            Arrays.fill(parent, -1);
            for (long key : ord) {
                int c = (int) key;
                parent[c] = c;
                peakOf[c] = c;
                int nr = 0, k = neighbours(c, nb);
                for (int i = 0; i < k; i++) {
                    if (parent[nb[i]] < 0) continue;
                    int r = find(parent, nb[i]);
                    boolean seen = false;
                    for (int j = 0; j < nr; j++) if (roots[j] == r) { seen = true; break; }
                    if (!seen) roots[nr++] = r;
                }
                if (nr == 0) continue;
                int top = roots[0];
                for (int j = 1; j < nr; j++) if (elev[peakOf[roots[j]]] > elev[peakOf[top]]) top = roots[j];
                for (int j = 0; j < nr; j++) {
                    int r = roots[j];
                    if (r != top && elev[peakOf[r]] - elev[c] < RANGE_SPLIT_DROP) parent[r] = top;
                }
                parent[c] = top;
            }
            Map<Integer, List<Integer>> groups = new LinkedHashMap<>();
            for (int c = 0; c < n; c++) if (mt[c]) groups.computeIfAbsent(find(parent, c), x -> new ArrayList<>()).add(c);
            for (List<Integer> mem : groups.values()) {
                double area = 0;
                int tops = 0, top = mem.get(0);
                float foot = Float.MAX_VALUE;
                for (int c : mem) {
                    area += areaKm2(c / w);
                    if (isTop[c]) tops++;
                    if (elev[c] > elev[top]) top = c;
                    foot = Math.min(foot, elev[c]);
                }
                if (area < RANGE_MIN_KM2 || tops == 0) continue;
                Range rg = new Range();
                rg.cells = mem.size();
                rg.areaKm2 = area;
                rg.summits = tops;
                rg.top = place(top);
                rg.fid = fid("range", top);
                rg.land = land[top];
                // centre on the sphere, then a local plane in km
                double sx = 0, sy = 0, sz = 0, se = 0, sr = 0;
                for (int c : mem) {
                    double a = areaKm2(c / w), la = Math.toRadians(lat(c / w)), lo = Math.toRadians(lon(c % w));
                    sx += a * Math.cos(la) * Math.cos(lo); sy += a * Math.cos(la) * Math.sin(lo); sz += a * Math.sin(la);
                    se += a * elev[c]; sr += a * ler[c];
                }
                rg.meanElev = se / area;
                rg.meanRelief = sr / area;
                double lat0 = Math.toDegrees(Math.atan2(sz, Math.hypot(sx, sy))), lon0 = Math.toDegrees(Math.atan2(sy, sx));
                double kx = 111.195 * Math.max(0.05, Math.cos(Math.toRadians(lat0))), ky = 111.195;
                int m = mem.size();
                double[] X = new double[m], Y = new double[m], Wt = new double[m];
                double sw = 0, mx = 0, my = 0;
                for (int i = 0; i < m; i++) {
                    int c = mem.get(i);
                    double dl = lon(c % w) - lon0;
                    dl -= 360 * Math.round(dl / 360);
                    X[i] = dl * kx;
                    Y[i] = (lat(c / w) - lat0) * ky;
                    double hgt = Math.max(1, elev[c] - foot);
                    Wt[i] = areaKm2(c / w) * hgt * hgt;
                    sw += Wt[i]; mx += Wt[i] * X[i]; my += Wt[i] * Y[i];
                }
                mx /= sw; my /= sw;
                double cxx = 0, cyy = 0, cxy = 0;
                for (int i = 0; i < m; i++) {
                    double dx = X[i] - mx, dy = Y[i] - my;
                    cxx += Wt[i] * dx * dx; cyy += Wt[i] * dy * dy; cxy += Wt[i] * dx * dy;
                }
                double th = 0.5 * Math.atan2(2 * cxy, cxx - cyy);
                double ct = Math.cos(th), st = Math.sin(th);
                double[] T = new double[m], S = new double[m];
                for (int i = 0; i < m; i++) { T[i] = (X[i] - mx) * ct + (Y[i] - my) * st; S[i] = -(X[i] - mx) * st + (Y[i] - my) * ct; }
                double[] ts = T.clone(), ss = S.clone();
                Arrays.sort(ts);
                Arrays.sort(ss);
                double t0 = ts[(int) (0.04 * (m - 1))], t1 = ts[(int) (0.96 * (m - 1))];
                rg.lengthKm = Math.max(1, t1 - t0);
                rg.widthKm = Math.max(1, ss[(int) (0.96 * (m - 1))] - ss[(int) (0.04 * (m - 1))]);
                rg.axisDeg = Math.toDegrees(th);
                double elong = rg.lengthKm / rg.widthKm;
                // a broad high block (a plateau, or an upland as large as a small continent's) is highlands, not a range
                boolean broad = (rg.meanElev >= 1500 && rg.meanRelief < 500 && elong < 2) || (rg.areaKm2 >= 2_000_000 && elong < 2.5);
                rg.type = broad ? "Highlands" : elong >= 3 && rg.areaKm2 < 400_000 ? "Range" : "Mountains";
                // the spine: the crest's offset across the axis in bins along it, smoothed
                int K = (int) Math.max(3, Math.min(14, Math.round(rg.lengthKm / 120)));
                double[] bs = new double[K], bw = new double[K];
                for (int i = 0; i < m; i++) {
                    int b = (int) Math.floor((T[i] - t0) / (t1 - t0 + 1e-9) * K);
                    if (b < 0 || b >= K) continue;
                    bs[b] += Wt[i] * S[i];
                    bw[b] += Wt[i];
                }
                double[] off = new double[K];
                for (int b = 0; b < K; b++) off[b] = bw[b] > 0 ? bs[b] / bw[b] : Double.NaN;
                for (int b = 0; b < K; b++) if (Double.isNaN(off[b])) off[b] = b > 0 && !Double.isNaN(off[b - 1]) ? off[b - 1] : 0;
                double[] sm = new double[K];
                for (int b = 0; b < K; b++) {
                    double a = off[Math.max(0, b - 1)], c2 = off[Math.min(K - 1, b + 1)];
                    sm[b] = (a + 2 * off[b] + c2) / 4;
                }
                rg.spine = new float[2 * (K + 1)];
                for (int b = 0; b <= K; b++) {
                    double t = t0 + (t1 - t0) * b / K, s2 = sm[Math.min(K - 1, b)] * (b == K ? 1 : 1);
                    if (b > 0 && b < K) s2 = (sm[b - 1] + sm[b]) / 2;
                    double xx = mx + t * ct - s2 * st, yy = my + t * st + s2 * ct;
                    rg.spine[2 * b] = (float) (lat0 + yy / ky);
                    double lo = lon0 + xx / kx;
                    lo -= 360 * Math.floor((lo + 180) / 360);
                    rg.spine[2 * b + 1] = (float) lo;
                }
                int mid = K / 2;
                rg.at = place(cellAt(rg.spine[2 * mid], rg.spine[2 * mid + 1]));
                ranges.add(rg);
            }
            ranges.sort((a, b) -> Double.compare(b.areaKm2, a.areaKm2));
        }

        // ---- seas, gulfs and bays
        /**
         * Partly enclosed water at three scales. A sea cell is enclosed at scale L when rays in 16 directions meet land
         * within L in at least 10 of them (a point inside a semicircle sees land over at least half its horizon; a
         * straight coast gives exactly half). The connected enclosed cells of the world ocean form a candidate; it is kept
         * if it passes the semicircle test that the law of the sea uses for a bay (UNCLOS 1982, art. 10: its area at
         * least that of the semicircle on its mouth), its mouth taken as the widest span of the cells where it opens to
         * the rest of the sea. Scales: 1800 km (seas, at least 250 000 km2), 700 km (gulfs, 30 000 km2), 250 km (bays,
         * 4000 km2, and 11 of the 16 directions, as the grid's coast is ragged at that scale); a smaller one that is mostly the same water as a larger one already found is dropped. Whole ocean
         * basins stay {@link Basin}s.
         */
        private void gulfs(boolean[] ocean) {
            double cellKm = dyM() / 1000;
            Object[][] scales = {{"sea", 1800.0, 4, 250_000.0}, {"gulf", 700.0, 2, 30_000.0}, {"bay", 250.0, 1, 4_000.0}};
            int[] claimed = new int[n];
            Arrays.fill(claimed, -1);
            int[] nb = new int[8];
            double[] ca = new double[16], sa = new double[16];
            for (int k = 0; k < 16; k++) { ca[k] = Math.cos(k * Math.PI / 8); sa[k] = Math.sin(k * Math.PI / 8); }
            double[] colKm = new double[h];
            for (int r = 0; r < h; r++) colKm[r] = cellKm * Math.max(0.05, cosPhi[r]);
            for (Object[] sc : scales) {
                String type = (String) sc[0];
                double L = (Double) sc[1], minArea = (Double) sc[3];
                int stride = (Integer) sc[2];
                boolean[] enc = new boolean[n];
                float[] encv = new float[n];
                for (int r = 0; r < h; r += stride)
                    for (int col = 0; col < w; col += stride) {
                        int c = r * w + col;
                        if (!ocean[c] || coastDist[c] > L) continue;
                        int hits = 0;
                        for (int k = 0; k < 16; k++) {
                            for (double d = stride * cellKm; d <= L; d += stride * cellKm) {
                                double rr = r - d * ca[k] / cellKm;
                                int ri = (int) Math.round(rr);
                                if (ri < 0 || ri >= h) break;
                                int ci = Math.floorMod((int) Math.round(col + d * sa[k] / colKm[ri]), w);
                                if (isLand(ri * w + ci)) { hits++; break; }
                            }
                        }
                        if (hits < (stride == 1 ? 11 : 10)) continue;
                        for (int dr = 0; dr < stride && r + dr < h; dr++)
                            for (int dc = 0; dc < stride; dc++) {
                                int o = (r + dr) * w + Math.floorMod(col + dc, w);
                                if (ocean[o]) { enc[o] = true; encv[o] = hits / 16f; }
                            }
                    }
                int[] comp = new int[n];
                Arrays.fill(comp, -1);
                int[] stack = new int[n];
                int cid = 0;
                List<Integer> mem = new ArrayList<>();
                for (int s = 0; s < n; s++) {
                    if (!enc[s] || comp[s] >= 0) continue;
                    mem.clear();
                    int sp = 0;
                    stack[sp++] = s;
                    comp[s] = cid;
                    while (sp > 0) {
                        int c = stack[--sp];
                        mem.add(c);
                        int k = neighbours(c, nb);
                        for (int i = 0; i < k; i++) if (enc[nb[i]] && comp[nb[i]] < 0) { comp[nb[i]] = cid; stack[sp++] = nb[i]; }
                    }
                    cid++;
                    double area = 0, ev = 0;
                    for (int c : mem) { double a = areaKm2(c / w); area += a; ev += a * encv[c]; }
                    if (area < minArea) continue;
                    List<Integer> mouth = new ArrayList<>();
                    for (int c : mem) {
                        int k = neighbours(c, nb);
                        for (int i = 0; i < k; i++) if (ocean[nb[i]] && !enc[nb[i]]) { mouth.add(c); break; }
                    }
                    double mouthKm = 0;
                    int ms = Math.max(1, mouth.size() / 300);
                    for (int i = 0; i < mouth.size(); i += ms)
                        for (int j = i + ms; j < mouth.size(); j += ms) mouthKm = Math.max(mouthKm, km(mouth.get(i), mouth.get(j)));
                    if (area < Math.PI * mouthKm * mouthKm / 8) continue;   // the semicircle test
                    // mostly the same water as a larger one already kept
                    Map<Integer, Integer> over = new java.util.HashMap<>();
                    for (int c : mem) if (claimed[c] >= 0) over.merge(claimed[c], 1, Integer::sum);
                    boolean dup = false;
                    for (Map.Entry<Integer, Integer> e : over.entrySet())
                        if (e.getValue() >= 0.5 * mem.size() && area >= 0.4 * gulfs.get(e.getKey()).areaKm2) { dup = true; break; }
                    if (dup) continue;
                    int best = mem.get(0);
                    for (int c : mem) if (coastDist[c] > coastDist[best]) best = c;
                    Gulf gf = new Gulf();
                    gf.type = type;
                    gf.areaKm2 = area;
                    gf.mouthKm = mouthKm;
                    gf.enclosure = ev / area;
                    gf.cells = mem.size();
                    gf.at = place(best);
                    gf.fid = fid("gulf", best);
                    int gid = gulfs.size();
                    for (int c : mem) if (claimed[c] < 0) claimed[c] = gid;
                    gulfs.add(gf);
                    if (gulfs.size() >= 400) return;
                }
            }
        }

        // ---- hazards from the plates
        private void tectonics(PlanetMap.Tectonics t) {
            int[] tk = new int[n];
            for (int c = 0; c < n; c++) {
                double[] ij = ExplorerRaster.nativeOfGeo(lat(c / w), lon(c % w));
                tk[c] = t.index(ij[1] / ExplorerRaster.CELL, ij[0] / ExplorerRaster.CELL);
            }
            float[] dist = new float[n];
            int[] src = new int[n];
            Arrays.fill(dist, Float.POSITIVE_INFINITY);
            Arrays.fill(src, -1);
            Heap heap = new Heap(n / 8 + 16);
            for (int c = 0; c < n; c++) if (t.boundary()[tk[c]] != 0) { dist[c] = 0; src[c] = c; heap.push(0, c); }
            int[] nb = new int[8];
            while (heap.size > 0) {
                float d0 = heap.topKey();
                int c = heap.pop();
                if (d0 > dist[c]) continue;
                int k = neighbours(c, nb);
                for (int i = 0; i < k; i++) {
                    int o = nb[i];
                    if (dist[o] <= dist[c]) continue;
                    float d = (float) (dist[c] + step(c, o));
                    if (d < dist[o]) { dist[o] = d; src[o] = src[c]; heap.push(d, o); }
                }
            }
            for (int c = 0; c < n; c++) {
                int s = src[c];
                if (s < 0) continue;
                int b = t.boundary()[tk[s]];
                double rate = Math.abs(t.rate()[tk[s]]), d = dist[c];
                double rf = Math.min(1.0, 0.25 + rate / 60.0);
                double hz = b == PlanetMap.Tectonics.CONVERGENT ? rf * Math.exp(-d / 250)
                        : b == PlanetMap.Tectonics.TRANSFORM ? 0.7 * rf * Math.exp(-d / 120) : 0.35 * rf * Math.exp(-d / 60);
                hazard[c] = (float) Math.min(1, hz);
            }
        }

        private void edges() {
            for (int c = 0; c < n; c++) {
                int r = c / w, col = c % w;
                int[] nb4 = {r * w + Math.floorMod(col + 1, w), r < h - 1 ? c + w : -1};
                for (int o : nb4) {
                    if (o < 0) continue;
                    if (land[c] != land[o]) { edge[c] |= 1; edge[o] |= 1; }
                    if (shed[c] != shed[o] && land[c] >= 0 && land[o] >= 0) { edge[c] |= 2; edge[o] |= 2; }
                    if (basin[c] != basin[o] && basin[c] >= 0 && basin[o] >= 0) { edge[c] |= 4; edge[o] |= 4; }
                }
            }
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** A sort key ordering by value then index (ascending), for float values. */
    static long sortKey(float v, int idx) {
        int b = Float.floatToIntBits(v);
        b ^= (b >> 31) & 0x7fffffff;   // negative floats in order
        return ((long) b << 32) | (idx & 0xffffffffL);
    }

    static int find(int[] parent, int x) {
        int r = x;
        while (parent[r] != r) r = parent[r];
        while (parent[x] != r) { int nx = parent[x]; parent[x] = r; x = nx; }
        return r;
    }

    /**
     * Potential evapotranspiration (mm/yr) by Thornthwaite (1948) from a sine year of monthly means (mean t, amplitude
     * a, warmest month in July north of the equator and January south) with the day-length correction.
     */
    static double thornthwaite(double t, double a, double latDeg) {
        return thornthwaite(t, a, latDeg, null);
    }

    /** Hours of daylight in the middle of each month at a latitude. */
    static double[] monthDays(double latDeg) {
        double[] d = new double[12];
        for (int m = 0; m < 12; m++) d[m] = SunModel.dayLengthHours(latDeg, 15.5 + m * 30.44);
        return d;
    }

    /** The same with the latitude's {@link #monthDays}, where many places of one latitude are asked for; null: worked out here. */
    static double thornthwaite(double t, double a, double latDeg, double[] days) {
        double[] tm = new double[12];
        double heat = 0;
        for (int m = 0; m < 12; m++) {
            double phase = 2 * Math.PI * (m - (latDeg >= 0 ? 6 : 0)) / 12.0;
            tm[m] = t + a * Math.cos(phase);
            if (tm[m] > 0) heat += Math.pow(tm[m] / 5, 1.514);
        }
        if (heat <= 0) return 0;
        double ex = 6.75e-7 * heat * heat * heat - 7.71e-5 * heat * heat + 1.792e-2 * heat + 0.49239;
        double sum = 0;
        for (int m = 0; m < 12; m++) {
            if (tm[m] <= 0) continue;
            double L = days != null ? days[m] : SunModel.dayLengthHours(latDeg, 15.5 + m * 30.44);
            double tt = Math.min(tm[m], 38);
            double e = tt > 26.5 ? -415.85 + 32.24 * tt - 0.43 * tt * tt : 16 * Math.pow(10 * tt / heat, ex);   // Willmott et al. 1985 above 26.5 degC
            sum += Math.max(0, e) * (L / 12) * (30.44 / 30);
        }
        return sum;
    }

    /** A binary min-heap of (float key, int value). */
    static final class Heap {
        float[] k;
        int[] v;
        int size;

        Heap(int cap) {
            k = new float[cap];
            v = new int[cap];
        }

        void push(float key, int val) {
            if (size == k.length) { k = Arrays.copyOf(k, size * 2); v = Arrays.copyOf(v, size * 2); }
            int i = size++;
            while (i > 0) {
                int p = (i - 1) >> 1;
                if (k[p] <= key) break;
                k[i] = k[p];
                v[i] = v[p];
                i = p;
            }
            k[i] = key;
            v[i] = val;
        }

        float topKey() { return k[0]; }

        int pop() {
            int top = v[0];
            float lk = k[--size];
            int lv = v[size], i = 0;
            while (true) {
                int l = 2 * i + 1;
                if (l >= size) break;
                int c = l + 1 < size && k[l + 1] < k[l] ? l + 1 : l;
                if (k[c] >= lk) break;
                k[i] = k[c];
                v[i] = v[c];
                i = c;
            }
            k[i] = lk;
            v[i] = lv;
            return top;
        }
    }

    // =========================================================================
    // Names
    // =========================================================================

    private static final String[] ON = {"", "b", "br", "c", "d", "dr", "f", "g", "gr", "h", "k", "kh", "l", "m", "n", "p", "r", "s",
            "sh", "st", "t", "th", "tr", "v", "z", "y", "w"};
    private static final String[] NU = {"a", "e", "i", "o", "u", "a", "e", "o", "ai", "ei", "ou", "ia", "ae"};
    private static final String[] CO = {"", "", "n", "r", "l", "s", "th", "nd", "rn", "m", "x", "sk", "lt"};
    private static final String[] END = {"ia", "or", "an", "ar", "eth", "on", "ara", "is", "um", "ea", "ond", "ir", "oa", "ane", "ur"};

    /** A pronounceable generated name from the world and a feature id. */
    static String baseName(String fid) {
        long s = mix(ExplorerTiles.landKey().hashCode() * 0x9E3779B97F4A7C15L ^ fid.hashCode());
        int syl = 1 + (int) ((s >>> 60) % 2);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < syl; i++) {
            s = mix(s + i);
            b.append(ON[(int) ((s >>> 8) % ON.length)]).append(NU[(int) ((s >>> 20) % NU.length)]).append(CO[(int) ((s >>> 32) % CO.length)]);
        }
        s = mix(s);
        b.append(END[(int) ((s >>> 12) % END.length)]);
        String r = b.toString().replaceAll("(.)\\1\\1+", "$1$1");
        if (r.length() > 12) r = r.substring(0, 12);
        return Character.toUpperCase(r.charAt(0)) + r.substring(1);
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
        z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return z ^ (z >>> 33);
    }

    static String generated(Landmass l) { return l.continent ? baseName(l.fid) : baseName(l.fid) + " Island"; }
    static String generated(Summit s) { return (s.prominence > 2500 ? "Mount " : "") + baseName(s.fid) + (s.prominence > 2500 ? "" : " Peak"); }
    static String generated(Basin b) { return baseName(b.fid) + (b.areaKm2 > 2e7 ? " Ocean" : b.areaKm2 > 1e6 ? " Sea" : " Basin"); }
    static String generated(Watershed ws) { return baseName(ws.fid) + (ws.endorheic ? " Depression" : " Watershed"); }
    static String generated(River r) { return baseName(r.fid) + " River"; }
    static String generated(Volcano v) { return ExplorerVolcanoes.mount(v) ? "Mount " + baseName(v.fid) : baseName(v.fid) + " volcanic field"; }
    static String generated(Range r) { return baseName(r.fid) + " " + r.type; }
    static String generated(Lake l) { return "Lake " + baseName(l.fid); }
    static String generated(Gulf g) {
        return switch (g.type) {
            case "sea" -> baseName(g.fid) + " Sea";
            case "gulf" -> "Gulf of " + baseName(g.fid);
            default -> baseName(g.fid) + " Bay";
        };
    }

    // =========================================================================
    // JSON for the page and the exports
    // =========================================================================

    static Map<String, Object> place(Place p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lat", Math.round(p.lat() * 1000) / 1000.0);
        m.put("lon", Math.round(p.lon() * 1000) / 1000.0);
        m.put("x", p.x());
        m.put("z", p.z());
        m.put("elev", Math.round(p.elev()));
        return m;
    }

    static Map<String, Object> named(String fid, String gen, Map<String, String> names) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", fid);
        String o = names.get(fid);
        m.put("name", o != null ? o : gen);
        m.put("generated", gen);
        m.put("renamed", o != null);
        return m;
    }

    /** The volcanoes for the page with what their ground says by now; {@code seen}: only those whose ground is made. */
    static List<Object> volcanoes(Features f, Map<String, String> names, boolean seen) {
        ExplorerVolcanoes.look(f);
        List<Object> vs = new ArrayList<>();
        for (Volcano v : f.volcanoes) {
            if (seen && v.look.what() == ExplorerVolcanoes.UNSEEN) continue;
            Map<String, Object> o = named(v.fid, generated(v), names);
            ExplorerVolcanoes.Look l = v.look;
            Place p = ExplorerVolcanoes.sign(v);
            o.put("kind", v.kind);
            o.put("ground", l.what() == ExplorerVolcanoes.MOUNT ? "mountain" : l.what() == ExplorerVolcanoes.FLAT ? "none" : "unseen");
            o.put("at", Map.of("lat", Math.round(p.lat() * 1e4) / 1e4, "lon", Math.round(p.lon() * 1e4) / 1e4, "x", p.x(), "z", p.z()));
            o.put("sea", (l.what() == ExplorerVolcanoes.UNSEEN ? f.elev[f.cellAt(p.lat(), p.lon())] : l.elev()) < 0);
            if (l.what() == ExplorerVolcanoes.MOUNT) {
                o.put("elev", Math.round(l.elev()));
                o.put("over_m", Math.round(l.over()));
            }
            vs.add(o);
        }
        return vs;
    }

    private static double r1(double v) { return Math.round(v * 10) / 10.0; }

    static Map<String, Object> json(Features f, Map<String, String> names, boolean withStreams) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("available", true);
        m.put("grid", List.of(f.w, f.h));
        m.put("cell_km", Math.round(f.dyM() / 100) / 10.0);
        m.put("compute_ms", f.millis);
        List<Object> lm = new ArrayList<>();
        for (Landmass l : f.landmasses) {
            if (l.areaKm2 < 2000 && !names.containsKey(l.fid)) continue;   // islets: not named
            Map<String, Object> o = named(l.fid, generated(l), names);
            o.put("kind", l.continent ? "continent" : "island");
            o.put("area_km2", Math.round(l.areaKm2));
            o.put("coast_km", Math.round(l.coastKm));
            o.put("mean_elev", Math.round(l.meanElev));
            o.put("peak", place(l.peak));
            o.put("low", place(l.low));
            o.put("centre", place(l.centroid));
            o.put("inner", place(l.inner));
            double[] hy = new double[11];
            for (int i = 0; i < 11; i++) hy[i] = Math.round(l.hypsometry[i]);
            o.put("hypsometry", hy);
            List<Object> kp = new ArrayList<>();
            for (int k = 0; k < l.koppenShare.length; k++)
                if (l.koppenShare[k] >= 0.005) kp.add(List.of(ExplorerPaint.KOPPEN[k][0], ExplorerPaint.KOPPEN[k][1], ExplorerPaint.KOPPEN[k][2], r1(100 * l.koppenShare[k])));
            kp.sort((a, b) -> Double.compare((Double) ((List<?>) b).get(3), (Double) ((List<?>) a).get(3)));
            o.put("koppen", kp);
            o.put("summits", l.summits);
            if (l.longest != null) {
                Map<String, Object> rv = named(l.longest.fid, generated(l.longest), names);
                rv.put("length_km", Math.round(l.longest.lengthKm));
                o.put("longest_river", rv);
            }
            lm.add(o);
        }
        m.put("landmasses", lm);
        List<Object> sm = new ArrayList<>();
        for (Summit s : f.summits) {
            Map<String, Object> o = named(s.fid, generated(s), names);
            o.put("at", place(s.at));
            o.put("prominence", Math.round(s.prominence));
            o.put("isolation_km", Math.round(s.isolationKm));
            if (s.col != null) o.put("col", place(s.col));
            o.put("land", s.land >= 0 ? f.landmasses.get(s.land).fid : null);
            sm.add(o);
        }
        m.put("summits", sm);
        // the "seven summits": the highest point of each continent
        List<Object> seven = new ArrayList<>();
        for (Landmass l : f.landmasses) if (l.continent) {
            Summit best = null;
            for (Summit s : f.summits) if (s.land == l.id && (best == null || s.at.elev() > best.at.elev())) best = s;
            if (best != null) seven.add(List.of(best.fid, l.fid));
        }
        m.put("continent_summits", seven);
        List<Object> bs = new ArrayList<>();
        for (Basin b : f.basins) {
            if (b.areaKm2 < 50_000 && !names.containsKey(b.fid)) continue;
            Map<String, Object> o = named(b.fid, generated(b), names);
            o.put("deepest", place(b.deepest));
            o.put("inner", place(b.inner));
            o.put("area_km2", Math.round(b.areaKm2));
            o.put("mean_depth", Math.round(b.meanDepth));
            bs.add(o);
        }
        m.put("basins", bs);
        List<Object> ws = new ArrayList<>();
        for (Watershed s : f.watersheds) {
            Map<String, Object> o = named(s.fid, generated(s), names);
            o.put("outlet", place(s.outlet));
            o.put("endorheic", s.endorheic);
            o.put("area_km2", Math.round(s.areaKm2));
            o.put("discharge_m3s", Math.round(s.dischargeM3s));
            if (s.main != null) o.put("river", s.main.fid);
            ws.add(o);
        }
        m.put("watersheds", ws);
        List<Object> rs = new ArrayList<>();
        for (River r : f.rivers) {
            Map<String, Object> o = named(r.fid, generated(r), names);
            o.put("mouth", place(r.mouth));
            o.put("source", place(r.source));
            o.put("length_km", Math.round(r.lengthKm));
            o.put("discharge_m3s", Math.round(r.dischargeM3s));
            o.put("order", r.order);
            o.put("endorheic", r.endorheic);
            float[] pth = r.path;
            int step = Math.max(1, pth.length / 2 / 400);
            List<Object> pts = new ArrayList<>();
            for (int i = 0; i < pth.length / 2; i += step) pts.add(List.of(Math.round(pth[2 * i] * 100) / 100.0, Math.round(pth[2 * i + 1] * 100) / 100.0));
            o.put("path", pts);
            rs.add(o);
        }
        m.put("rivers", rs);
        m.put("atolls", ExplorerAtolls.json(f, names));
        m.put("volcanoes", volcanoes(f, names, false));
        List<Object> rg = new ArrayList<>();
        for (Range r : f.ranges) {
            Map<String, Object> o = named(r.fid, generated(r), names);
            o.put("kind", r.type.toLowerCase(java.util.Locale.ROOT));
            o.put("at", place(r.at));
            o.put("top", place(r.top));
            o.put("area_km2", Math.round(r.areaKm2));
            o.put("length_km", Math.round(r.lengthKm));
            o.put("width_km", Math.round(r.widthKm));
            o.put("axis_deg", Math.round(r.axisDeg));
            o.put("mean_elev", Math.round(r.meanElev));
            o.put("mean_relief", Math.round(r.meanRelief));
            o.put("summits", r.summits);
            o.put("land", r.land >= 0 ? f.landmasses.get(r.land).fid : null);
            List<Object> sp = new ArrayList<>();
            for (int i = 0; i + 1 < r.spine.length; i += 2) sp.add(List.of(Math.round(r.spine[i] * 100) / 100.0, Math.round(r.spine[i + 1] * 100) / 100.0));
            o.put("spine", sp);
            rg.add(o);
        }
        m.put("ranges", rg);
        List<Object> lk = new ArrayList<>();
        for (Lake l : f.lakes) {
            Map<String, Object> o = named(l.fid, generated(l), names);
            o.put("at", place(l.at));
            o.put("deepest", place(l.deepest));
            o.put("area_km2", Math.round(l.areaKm2));
            o.put("level", Math.round(l.levelM));
            o.put("depth_m", Math.round(l.depthM));
            o.put("closed", l.closed);
            o.put("catchment_km2", Math.round(l.catchmentKm2));
            lk.add(o);
        }
        m.put("lakes", lk);
        List<Object> gs = new ArrayList<>();
        for (Gulf g : f.gulfs) {
            Map<String, Object> o = named(g.fid, generated(g), names);
            o.put("kind", g.type);
            o.put("at", place(g.at));
            o.put("area_km2", Math.round(g.areaKm2));
            o.put("mouth_km", Math.round(g.mouthKm));
            o.put("enclosure", Math.round(g.enclosure * 100) / 100.0);
            gs.add(o);
        }
        m.put("gulfs", gs);
        m.put("tectonics", f.hazard != null);
        if (withStreams) {
            List<Object> st = new ArrayList<>();
            for (float[] a : f.streams) {
                double[] d = new double[a.length];
                d[0] = a[0];
                for (int i = 1; i < a.length; i++) d[i] = Math.round(a[i] * 100) / 100.0;
                st.add(d);
            }
            m.put("streams", st);
            List<Object> sq = new ArrayList<>();
            for (float[] a : f.streamQ) {
                int[] d = new int[a.length];
                for (int i = 0; i < a.length; i++) d[i] = Math.round(a[i]);
                sq.add(d);
            }
            m.put("stream_q", sq);
        }
        return m;
    }

    /** What the feature layers know at a place, for the hover readout: [layer, label, value]. */
    static List<String[]> readout(Features f, double lat, double lon, Map<String, String> names) {
        List<String[]> out = new ArrayList<>();
        int c = f.cellAt(lat, lon);
        if (f.land[c] >= 0) {
            Landmass l = f.landmasses.get(f.land[c]);
            String nm = l.areaKm2 < 2000 && !names.containsKey(l.fid) ? "islet" : names.getOrDefault(l.fid, generated(l));
            out.add(new String[]{"landmasses", "Landmass", nm + " (" + (l.continent ? "continent" : "island") + ")"});
            if (l.areaKm2 >= 2000 || names.containsKey(l.fid)) out.add(new String[]{"landmasses", "_id", l.fid});
            out.add(new String[]{"continentality", "From the sea", Math.round(f.distSea[c]) + " km"});
            if (f.shed[c] >= 0) {
                Watershed ws = f.watersheds.get(f.shed[c]);
                out.add(new String[]{"watersheds", "Watershed", names.getOrDefault(ws.fid, generated(ws)) + (ws.endorheic ? " (endorheic)" : "")});
                out.add(new String[]{"watersheds", "_id", ws.fid});
            }
        } else if (f.basin[c] >= 0) {
            Basin b = f.basins.get(f.basin[c]);
            out.add(new String[]{"ocean_basins", "Ocean basin", names.getOrDefault(b.fid, generated(b))});
            if (b.areaKm2 >= 50_000 || names.containsKey(b.fid)) out.add(new String[]{"ocean_basins", "_id", b.fid});
        }
        if (f.lake[c] >= 0) {
            Lake l = f.lakes.get(f.lake[c]);
            out.add(new String[]{"streams", "Lake", names.getOrDefault(l.fid, generated(l)) + (l.closed ? " (closed)" : "")});
            out.add(new String[]{"streams", "_id", l.fid});
        }
        if (f.order[c] > 0) out.add(new String[]{"streams", "River (estimate)", "about " + Math.round(com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.width(f.q[c]))
                + " m wide, " + Math.round(f.q[c]) + " m³/s, Strahler order " + f.order[c]});
        if (f.hazard != null) out.add(new String[]{"hazards", "Seismic hazard index", String.valueOf(Math.round(f.hazard[c] * 100) / 100.0)});
        // terrain ruggedness index (Riley et al. 1999) of the grid cell
        int[] nb = new int[8];
        int k = f.neighbours(c, nb);
        double s = 0;
        for (int i = 0; i < k; i++) s += (f.elev[nb[i]] - f.elev[c]) * (f.elev[nb[i]] - f.elev[c]);
        out.add(new String[]{"slope", "TRI (grid)", Math.round(Math.sqrt(s)) + " m"});
        return out;
    }
}
