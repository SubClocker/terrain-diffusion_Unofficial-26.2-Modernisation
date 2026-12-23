package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.CRC32;
import java.util.zip.CheckedOutputStream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Map exports: any of the explorer's layers over a selection, in a chosen projection, rendered on the server strip by
 * strip into one PNG per layer plus a composite of the page's visible style, with legends, metadata and a world file,
 * served as one zip.
 *
 * <p>Projections: flat (equirectangular, with a world file and the sphere's .prj), Robinson, globe (orthographic about
 * a chosen centre, with a Rayleigh haze to the limb and a thin limb glow), Lambert azimuthal equal-area (about a box's
 * middle or the view's centre: true areas and shapes at high latitudes), north and south polar (azimuthal
 * equidistant to 12 degrees past the equator) on planet worlds; the block map's own plane (with a world file in block
 * coordinates) everywhere. Each pixel averages its footprint on the world ({@link ExplorerRender#paintRows}).
 *
 * <p>One export runs at a time on a low-priority thread; rows are painted on {@link ExplorerPool}. Detail tiles and
 * climate tiles are asked for through the explorer's caches, so the terrain pipeline keeps running one job at a time
 * on its inference thread. No area is too large for any quality: detail tiles are kept on disk as they are made
 * ({@link ExplorerTileStore}), so a long export reads each once made and one that was stopped goes on from there; only
 * room on the disk is asked for. A job can be cancelled any time and its files are deleted once cancelled or 30 minutes
 * after it finished.
 */
final class ExplorerExport {
    private ExplorerExport() {}

    private static final Logger LOG = LoggerFactory.getLogger(ExplorerExport.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
    /** Widest and tallest picture (px): beyond it a row alone takes hundreds of megabytes to paint. */
    static final int MAX_W = 1 << 18;
    private static final long KEEP_MS = 30 * 60_000L;
    private static final double D2R = Math.PI / 180, RHO_MAX = (90 + 12) * D2R;
    private static final double ROB_A = 0.8487, ROB_B = 1.3523;
    private static final double[] ROB_X = {1, 0.9986, 0.9954, 0.99, 0.9822, 0.973, 0.96, 0.9427, 0.9216, 0.8962, 0.8679,
            0.835, 0.7986, 0.7597, 0.7186, 0.6732, 0.6213, 0.5722, 0.5322};
    private static final double[] ROB_Y = {0, 0.062, 0.124, 0.186, 0.248, 0.31, 0.372, 0.434, 0.4958, 0.5571, 0.6176,
            0.6769, 0.7346, 0.7903, 0.8435, 0.8936, 0.9394, 0.9761, 1};

    /** Coarse cells of the world's drainage network an export reads for its lakes at most (about 1700 km square). */
    static final int WORLD_LAKE_CELLS = 25_000;
    /**
     * Reading the world's lakes solves the drainage network over the box: about 130 s for 15 000 coarse cells the first
     * time (cached after). A picture from detail tiles takes minutes anyway, so it reads them up to WORLD_LAKE_CELLS; one
     * from climate tiles only for a box of 4 000 cells (about 500 km square) or less; the rest name the planet grid's lakes.
     */
    static final int WORLD_LAKE_CELLS_CLIMATE = 4_000;

    static boolean worldLakesFit(Job job) {
        if (job.box == null || job.detail == ExplorerRaster.Detail.PLANET) return false;
        double cells = (job.box[2] - job.box[0]) / ExplorerRaster.CELL * ((job.box[3] - job.box[1]) / ExplorerRaster.CELL);
        return cells <= (job.detail == ExplorerRaster.Detail.NATIVE ? WORLD_LAKE_CELLS : WORLD_LAKE_CELLS_CLIMATE);
    }
    private static final Map<String, Job> JOBS = new ConcurrentHashMap<>();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ExecutorService RUNNER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "terrain-explorer-export");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    static Job job(String id) {
        sweep();
        return id == null ? null : JOBS.get(id);
    }

    static void cancelAll() {
        for (Job j : JOBS.values()) { j.cancel(); j.delete(); }
        JOBS.clear();
    }

    private static void sweep() {
        long now = System.currentTimeMillis();
        JOBS.values().removeIf(j -> {
            if (!j.running() && now - j.finished > KEEP_MS) { j.delete(); return true; }
            return false;
        });
    }

    // =========================================================================
    // Projections
    // =========================================================================

    /** Output pixel <-> place. Geographic projections work in degrees; the block plane in native pixels. */
    abstract static class Proj {
        final int w, h;
        final boolean geo;

        Proj(int w, int h, boolean geo) {
            this.w = w;
            this.h = h;
            this.geo = geo;
        }

        /** Pixel centre (x + 0.5, y + 0.5) to {lat, lon} (geo) or {i, j} (native); false off the map. */
        abstract boolean inv(double x, double y, double[] out);

        /** {lat, lon} (geo) or {i, j} (native) to pixel coordinates; null where not shown. */
        abstract double[] fwd(double a, double b);

        /** {@link #fwd} of a pair. */
        final double[] fwd2(double[] q) {
            return fwd(q[0], q[1]);
        }

        /** Whether the projection shows a disc (globe, polar). */
        boolean disc() {
            return false;
        }

        String name() {
            return getClass().getSimpleName().toLowerCase();
        }
    }

    static double wrapDeg(double l) {
        return ((l + 180) % 360 + 360) % 360 - 180;
    }

    static final class Equi extends Proj {
        final double lonA, span, latN, latS;

        Equi(int w, int h, double lonA, double span, double latN, double latS) {
            super(w, h, true);
            this.lonA = lonA;
            this.span = span;
            this.latN = latN;
            this.latS = latS;
        }

        @Override
        boolean inv(double x, double y, double[] o) {
            o[1] = wrapDeg(lonA + x / w * span);
            o[0] = latN - y / h * (latN - latS);
            return o[0] >= -90 && o[0] <= 90;
        }

        @Override
        double[] fwd(double lat, double lon) {
            double dl = ((lon - lonA) % 360 + 360) % 360;
            if (dl > span + (360 - span) / 2) dl -= 360;
            return new double[]{dl / span * w, (latN - lat) / (latN - latS) * h};
        }

        @Override
        String name() {
            return "equirectangular";
        }
    }

    static double[] robAt(double latDeg) {
        double a = Math.min(89.9999, Math.abs(latDeg)) / 5;
        int i = (int) Math.floor(a);
        double f = a - i;
        return new double[]{ROB_X[i] + (ROB_X[i + 1] - ROB_X[i]) * f, ROB_Y[i] + (ROB_Y[i + 1] - ROB_Y[i]) * f};
    }

    static double[] robInv(double yAbs) {
        int i = 0;
        while (i < 17 && ROB_Y[i + 1] < yAbs) i++;
        double f = Math.max(0, Math.min(1, (yAbs - ROB_Y[i]) / (ROB_Y[i + 1] - ROB_Y[i])));
        return new double[]{(i + f) * 5, ROB_X[i] + (ROB_X[i + 1] - ROB_X[i]) * f};
    }

    static final class Robinson extends Proj {
        final double lon0, u0, u1, v0, v1;

        Robinson(int w, int h, double lon0, double u0, double u1, double v0, double v1) {
            super(w, h, true);
            this.lon0 = lon0;
            this.u0 = u0;
            this.u1 = u1;
            this.v0 = v0;
            this.v1 = v1;
        }

        @Override
        boolean inv(double x, double y, double[] o) {
            double u = u0 + x / w * (u1 - u0), v = v0 + y / h * (v1 - v0);
            double ya = Math.abs(v) / ROB_B;
            if (ya > 1) return false;
            double[] lx = robInv(ya);
            double dl = u / (ROB_A * lx[1]);
            if (Math.abs(dl) > Math.PI) return false;
            o[0] = -Math.signum(v) * lx[0];
            o[1] = wrapDeg(lon0 + dl / D2R);
            return true;
        }

        @Override
        double[] fwd(double lat, double lon) {
            double dl = wrapDeg(lon - lon0) * D2R;
            double[] xy = robAt(lat);
            double u = ROB_A * xy[0] * dl, v = -ROB_B * xy[1] * Math.signum(lat);
            return new double[]{(u - u0) / (u1 - u0) * w, (v - v0) / (v1 - v0) * h};
        }

        @Override
        String name() {
            return "robinson";
        }
    }

    static final class Globe extends Proj {
        final double lat0, lon0, R, s0, c0;
        /** Pixel position of the disc's centre (the middle of the picture, or off it for a region of the globe). */
        final double cx, cy;

        Globe(int w, double lat0, double lon0) {
            this(w, w, lat0, lon0, w / 2.0 * 0.94, w / 2.0, w / 2.0);
        }

        /** A region of the globe: radius R pixels, the disc's centre at pixel (cx, cy). */
        Globe(int w, int h, double lat0, double lon0, double R, double cx, double cy) {
            super(w, h, true);
            this.lat0 = lat0;
            this.lon0 = lon0;
            this.R = R;
            this.cx = cx;
            this.cy = cy;
            this.s0 = Math.sin(lat0 * D2R);
            this.c0 = Math.cos(lat0 * D2R);
        }

        /** Unit-disc coordinates {u east, v down} of a place seen from (lat0, lon0); null on the far side. */
        static double[] unit(double lat0, double lon0, double lat, double lon) {
            double s0 = Math.sin(lat0 * D2R), c0 = Math.cos(lat0 * D2R);
            double dl = wrapDeg(lon - lon0) * D2R, la = lat * D2R, cl = Math.cos(la), sl = Math.sin(la), cd = Math.cos(dl);
            if (s0 * sl + c0 * cl * cd < -1e-9) return null;
            return new double[]{cl * Math.sin(dl), -(c0 * sl - s0 * cl * cd)};
        }

        /** Distance from the disc's centre in radii. */
        double rho(double x, double y) {
            return Math.hypot(x - cx, y - cy) / R;
        }

        @Override
        boolean inv(double x, double y, double[] o) {
            double X = (x - cx) / R, Y = -(y - cy) / R, r2 = X * X + Y * Y;
            if (r2 > 1) return false;
            double z = Math.sqrt(1 - r2);
            o[0] = Math.asin(Math.max(-1, Math.min(1, z * s0 + Y * c0))) / D2R;
            o[1] = wrapDeg(lon0 + Math.atan2(X, z * c0 - Y * s0) / D2R);
            return true;
        }

        @Override
        double[] fwd(double lat, double lon) {
            double dl = wrapDeg(lon - lon0) * D2R, la = lat * D2R;
            double cl = Math.cos(la), sl = Math.sin(la), cd = Math.cos(dl);
            if (s0 * sl + c0 * cl * cd < 0) return null;
            double u = cl * Math.sin(dl), v = -(c0 * sl - s0 * cl * cd);
            return new double[]{cx + u * R, cy + v * R};
        }

        @Override
        boolean disc() {
            return true;
        }

        @Override
        String name() {
            return "orthographic";
        }
    }

    static final class Polar extends Proj {
        final int sg;
        final double lon0, R;

        Polar(int w, boolean north, double lon0) {
            super(w, w, true);
            this.sg = north ? 1 : -1;
            this.lon0 = lon0;
            this.R = w / 2.0 * 0.98 / RHO_MAX;
        }

        @Override
        boolean inv(double x, double y, double[] o) {
            double u = (x - w / 2.0) / R, v = (y - h / 2.0) / R, rho = Math.hypot(u, v);
            if (rho > RHO_MAX) return false;
            o[1] = wrapDeg(lon0 + Math.atan2(u, sg * v) / D2R);
            o[0] = sg * (90 - rho / D2R);
            return true;
        }

        @Override
        double[] fwd(double lat, double lon) {
            double dl = wrapDeg(lon - lon0) * D2R, rho = Math.PI / 2 - sg * lat * D2R;
            if (rho > RHO_MAX) return null;
            return new double[]{w / 2.0 + rho * Math.sin(dl) * R, h / 2.0 + sg * rho * Math.cos(dl) * R};
        }

        @Override
        boolean disc() {
            return true;
        }

        @Override
        String name() {
            return sg > 0 ? "north-polar azimuthal equidistant" : "south-polar azimuthal equidistant";
        }
    }

    /**
     * Lambert azimuthal equal-area about any centre (oblique; polar when the centre is a pole): true area everywhere and
     * true shape near the centre, with no seam and nothing special at a pole, so a high-latitude box keeps its outline.
     * Unit-sphere coordinates: rho = 2 sin(c / 2) at angular distance c from the centre (2 at the antipode); the picture
     * shows {@code R} pixels per unit about pixel (cx, cy).
     */
    static final class Laea extends Proj {
        final double lat0, lon0, R, s0, c0, cx, cy, rhoMax;

        Laea(int w, int h, double lat0, double lon0, double R, double cx, double cy, double rhoMax) {
            super(w, h, true);
            this.lat0 = lat0;
            this.lon0 = lon0;
            this.R = R;
            this.cx = cx;
            this.cy = cy;
            this.rhoMax = rhoMax;
            this.s0 = Math.sin(lat0 * D2R);
            this.c0 = Math.cos(lat0 * D2R);
        }

        /** Unit coordinates {u east, v down} of a place seen from (lat0, lon0). */
        static double[] unit(double lat0, double lon0, double lat, double lon) {
            double s0 = Math.sin(lat0 * D2R), c0 = Math.cos(lat0 * D2R);
            double dl = wrapDeg(lon - lon0) * D2R, la = lat * D2R, cl = Math.cos(la), sl = Math.sin(la), cd = Math.cos(dl);
            double k = Math.sqrt(2 / Math.max(1e-12, 1 + s0 * sl + c0 * cl * cd));
            return new double[]{k * cl * Math.sin(dl), -k * (c0 * sl - s0 * cl * cd)};
        }

        @Override
        boolean inv(double x, double y, double[] o) {
            double X = (x - cx) / R, Y = -(y - cy) / R, rho = Math.hypot(X, Y);
            if (rho > rhoMax || rho > 2) return false;
            if (rho < 1e-12) { o[0] = lat0; o[1] = wrapDeg(lon0); return true; }
            double c = 2 * Math.asin(Math.min(1, rho / 2)), sc = Math.sin(c), cc = Math.cos(c);
            o[0] = Math.asin(Math.max(-1, Math.min(1, cc * s0 + Y * sc * c0 / rho))) / D2R;
            o[1] = wrapDeg(lon0 + Math.atan2(X * sc, rho * c0 * cc - Y * s0 * sc) / D2R);
            return true;
        }

        @Override
        double[] fwd(double lat, double lon) {
            double[] q = unit(lat0, lon0, lat, lon);
            if (Math.hypot(q[0], q[1]) > rhoMax) return null;
            return new double[]{cx + q[0] * R, cy + q[1] * R};
        }

        @Override
        boolean disc() {
            return true;
        }

        @Override
        String name() {
            return "lambert azimuthal equal-area";
        }
    }

    /**
     * A Lambert azimuthal equal-area view of a latitude-longitude box, centred on its middle (on the pole for a polar
     * cap) and fitted to it, or to an outline in it ({latitude, longitude} places; null: the box's own); a box larger
     * than a hemisphere shows the hemisphere's disc.
     */
    static Laea regionLaea(int width, double la0, double la1, double lo0, double span, List<double[]> outline) {
        double clat = (la0 + la1) / 2, clon = wrapDeg(lo0 + span / 2);
        if (span >= 359.9 && la1 >= 89.99) clat = 90;
        else if (span >= 359.9 && la0 <= -89.99) clat = -90;
        double u0 = 1e9, u1 = -1e9, v0 = 1e9, v1 = -1e9, far = 0;
        int n = 96;
        if (outline == null) outline = boxPlaces(la0, la1, lo0, span, n);
        for (double[] at : outline) {
            double[] q = Laea.unit(clat, clon, at[0], at[1]);
            far = Math.max(far, Math.hypot(q[0], q[1]));
            u0 = Math.min(u0, q[0]); u1 = Math.max(u1, q[0]);
            v0 = Math.min(v0, q[1]); v1 = Math.max(v1, q[1]);
        }
        double hemi = Math.sqrt(2);   // 90 degrees from the centre
        if (far > hemi) { u0 = -hemi; u1 = hemi; v0 = -hemi; v1 = hemi; }
        double pu = (u1 - u0) * 0.03, pv = (v1 - v0) * 0.03;
        u0 -= pu; u1 += pu; v0 -= pv; v1 += pv;
        if (u1 - u0 < 1e-5 || v1 - v0 < 1e-5) throw new IllegalArgumentException("The selection is too small.");
        int h = (int) Math.max(16, Math.round(width * (v1 - v0) / (u1 - u0)));
        if (h > MAX_W) { width = (int) Math.max(16, width * (double) MAX_W / h); h = MAX_W; }
        width &= ~1;
        double R = width / (u1 - u0);
        return new Laea(width, h, clat, clon, R, -u0 * R, -v0 * R, hemi * 1.0001);
    }

    /** The block map's own plane: a box of native pixels (x east, z south). */
    static final class Plane extends Proj {
        final double i0, j0, i1, j1;

        Plane(int w, int h, double i0, double j0, double i1, double j1) {
            super(w, h, false);
            this.i0 = i0;
            this.j0 = j0;
            this.i1 = i1;
            this.j1 = j1;
        }

        @Override
        boolean inv(double x, double y, double[] o) {
            o[0] = i0 + y / h * (i1 - i0);
            o[1] = j0 + x / w * (j1 - j0);
            return true;
        }

        @Override
        double[] fwd(double i, double j) {
            return new double[]{(j - j0) / (j1 - j0) * w, (i - i0) / (i1 - i0) * h};
        }

        @Override
        String name() {
            return "block plane";
        }
    }

    // =========================================================================
    // Jobs
    // =========================================================================

    private record FileEntry(String name, Path path, long size, long crc, boolean stored) {}

    static final class Job {
        final String id;
        final long created = System.currentTimeMillis();
        int width, height;
        Proj proj;
        ExplorerRaster.Detail detail;
        int level;
        List<String> layers = new ArrayList<>();
        List<String[]> composite = new ArrayList<>();   // {id, opacity}
        ExplorerPaint.Options options;
        Long clock;
        boolean arrows, graticule;
        JsonObject vectors;
        /** Names to letter into the composite (placed and rasterised once the vectors are known). */
        final List<Label> labels = new ArrayList<>();
        JsonObject request;
        String title = "map";
        double[] box;   // native box of the selection (for the weather grid) or null for the whole planet
        /** Native pixels per output pixel at the centre; the quality asked for; detail tiles only where made already. */
        double nativePerPx;
        String quality = "auto";
        boolean cachedOnly;
        /** Tiles the box reads: detail tiles (at level) and climate tiles, and how many of each are made already. */
        int nTiles, nCached, cTiles, cCached;
        /** The part of those the picture really needs (a globe's half of the planet, a cut-out's part of its box). */
        double share = 1;
        /** Detail tiles still to make when the job started, and made since. */
        long newTiles;
        volatile long madeTiles;
        /** Names lettered into the composite; coarse data read smoothly at the picture's pixels (false: as before, for comparisons). */
        boolean names = true, smooth = true;
        /** Geographic name categories to letter ({@link ExplorerGeoLabels#CATEGORIES}); empty: none. */
        final Set<String> geo = new java.util.LinkedHashSet<>();
        /** Why geographic names were left out (null: they were not). */
        String geoNote;
        /** Which of the picture's rivers are the world's own (null: none asked for). */
        String riverNote;
        /** The settlements whoever asked for the picture may see. */
        ExplorerSettlements.Eyes eyes = ExplorerSettlements.Eyes.ALL;
        /** What the exported settlements are, or why there are none. */
        String villageNote;
        /** What the picture lacks, said in the dialog too (null: nothing). */
        volatile String lacks;
        /** Placed names per category, for the metadata. */
        final Map<String, Integer> geoCounts = new java.util.TreeMap<>();
        /** The labels' colour set used on the composite or the first labelled picture. */
        String labelTheme;
        /** Where the lakes named came from. */
        String lakeSource;
        /** Frontiers drawn over every picture (tint, borders, names), at the page's Frontiers opacity. */
        boolean frontierDraw;
        double frontierOpacity = 0.8;
        /** The frontiers' fills in output pixels (lines have none), and their names as label candidates. */
        final List<Front> fronts = new ArrayList<>();
        final List<ExplorerGeoLabels.Cand> frontierNames = new ArrayList<>();
        int frontierCount;
        /** A cut-out: the frontier (as the page sends one), whether its sea and lakes stay, a border just inside its edge. */
        JsonObject cutFrontier;
        boolean cutWater, cutBorder;
        /** The cut-out's outline in output pixels (set when the job runs). */
        java.awt.geom.Path2D cutPath;
        Path dir;
        final List<FileEntry> files = new ArrayList<>();
        volatile String state = "queued";
        volatile double progress;
        volatile String message = "Waiting";
        volatile boolean cancelled;
        volatile long finished;

        Job(String id) {
            this.id = id;
        }

        /** Whether the page showed feature layer id (vectors.features). */
        boolean vectorsOn(String id) {
            if (vectors == null || !vectors.has("features") || !vectors.get("features").isJsonArray()) return false;
            for (JsonElement e : vectors.getAsJsonArray("features")) if (e.isJsonPrimitive() && id.equals(e.getAsString())) return true;
            return false;
        }

        boolean running() {
            return "running".equals(state) || "queued".equals(state);
        }

        boolean done() {
            return "done".equals(state);
        }

        void cancel() {
            cancelled = true;
            if (running()) message = "Cancelling";
        }

        void delete() {
            if (dir == null) return;
            try (var s = Files.walk(dir)) {
                s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) { } });
            } catch (IOException ignored) {
            }
        }

        String detailName() {
            return switch (detail) {
                case PLANET -> "planet grid (" + Math.round(WorldPlanet.periodMetres() / ExplorerPlanet.GW / 1000) + " km)";
                case CLIMATE -> "climate tiles (" + Math.round(ExplorerRaster.CELL * ExplorerRaster.M_PER_NATIVE / 100) / 10.0 + " km)";
                case NATIVE -> "detail tiles, level " + level + " (" + Math.round(ExplorerRaster.M_PER_NATIVE * (1 << level)) + " m)"
                        + (cachedOnly ? ", where made already; climate tiles elsewhere" : "");
            };
        }

        String fileName() {
            return "terrain-explorer-" + title.replaceAll("[^A-Za-z0-9_-]", "_") + "-" + proj.name().split(" ")[0].replace('-', '_') + ".zip";
        }

        Map<String, Object> status() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("state", state);
            m.put("progress", Math.round(progress * 1000) / 1000.0);
            m.put("message", message);
            if (lacks != null) m.put("lacks", lacks);
            m.put("width", width);
            m.put("height", height);
            m.put("detail", detailName());
            m.put("elapsed_s", Math.round(((finished > 0 ? finished : System.currentTimeMillis()) - created) / 100.0) / 10.0);
            long bytes = 0;
            synchronized (files) { for (FileEntry f : files) bytes += f.size; }
            m.put("bytes", bytes);
            if (running() && newTiles > 0) {
                m.put("tiles_made", madeTiles);
                m.put("tiles_new", Math.max(newTiles, madeTiles));
                double ms = ExplorerTiles.msDetail(level);
                if (ms > 0 && madeTiles > 0) m.put("eta_s", Math.round((Math.max(0, newTiles - madeTiles) * ms + (1 - progress) * paintSeconds(this) * 1000) / 1000));
            }
            return m;
        }

        /** Streams the zip of the job's files. */
        void writeZip(OutputStream os) throws IOException {
            ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(os, 1 << 16));
            String root = fileName().replace(".zip", "") + "/";
            List<FileEntry> fs;
            synchronized (files) { fs = new ArrayList<>(files); }
            byte[] buf = new byte[1 << 16];
            for (FileEntry f : fs) {
                ZipEntry e = new ZipEntry(root + f.name);
                if (f.stored) {
                    e.setMethod(ZipEntry.STORED);
                    e.setSize(f.size);
                    e.setCompressedSize(f.size);
                    e.setCrc(f.crc);
                }
                zip.putNextEntry(e);
                try (InputStream in = Files.newInputStream(f.path)) {
                    int n;
                    while ((n = in.read(buf)) > 0) zip.write(buf, 0, n);
                }
                zip.closeEntry();
            }
            zip.finish();
            zip.flush();
        }

        // ---- output files

        private OutputStream create(String name) throws IOException {
            Path p = dir.resolve(name.replace('/', '_'));
            return new BufferedOutputStream(Files.newOutputStream(p), 1 << 16);
        }

        /** A PNG being written: stored in the zip as it is (already compressed), its CRC kept on the way. */
        final class PngOut {
            final String name;
            final Path path;
            final CheckedOutputStream out;
            final ExplorerRender.PngWriter png;

            PngOut(String name) throws IOException {
                this.name = name;
                this.path = dir.resolve(name.replace('/', '_'));
                this.out = new CheckedOutputStream(new BufferedOutputStream(Files.newOutputStream(path), 1 << 16), new CRC32());
                this.png = new ExplorerRender.PngWriter(out, width, height, Deflater.DEFAULT_COMPRESSION);
            }

            void close() throws IOException {
                png.finish();
                out.close();
                synchronized (files) {
                    files.add(new FileEntry(name, path, Files.size(path), out.getChecksum().getValue(), true));
                }
            }

            void abort() {
                try { out.close(); } catch (IOException ignored) { }
            }
        }

        void text(String name, String content) throws IOException {
            Path p = dir.resolve(name.replace('/', '_'));
            Files.writeString(p, content, StandardCharsets.UTF_8);
            synchronized (files) {
                files.add(new FileEntry(name, p, Files.size(p), 0, false));
            }
        }
    }

    // =========================================================================
    // Start: validate the request
    // =========================================================================

    private static double d(JsonObject o, String k, double def) {
        JsonElement e = o == null ? null : o.get(k);
        if (e == null || e.isJsonNull()) return def;
        try {
            double v = e.getAsDouble();
            return Double.isFinite(v) ? v : def;
        } catch (RuntimeException bad) {
            return def;
        }
    }

    private static String s(JsonObject o, String k, String def) {
        JsonElement e = o == null ? null : o.get(k);
        if (e == null || !e.isJsonPrimitive()) return def;
        return e.getAsString();
    }

    static Job start(JsonObject in, ExplorerSettlements.Eyes eyes) {
        sweep();
        long active = JOBS.values().stream().filter(Job::running).count();
        if (active >= 2) throw new IllegalStateException("An export is already running; wait for it or cancel it.");
        while (JOBS.size() >= 6) {   // the oldest finished one makes room
            Job old = JOBS.values().stream().filter(j -> !j.running()).min(java.util.Comparator.comparingLong(j -> j.finished)).orElse(null);
            if (old == null) break;
            JOBS.remove(old.id);
            old.delete();
        }
        Job job = configure(in);
        job.eyes = eyes;
        try {
            job.dir = Files.createTempDirectory("td-explorer-export-");
        } catch (IOException e) {
            throw new IllegalStateException("cannot create a temporary folder: " + e.getMessage());
        }
        JOBS.put(job.id, job);
        RUNNER.execute(() -> run(job));
        return job;
    }

    static Job configure(JsonObject in) {
        byte[] idb = new byte[12];
        RANDOM.nextBytes(idb);
        StringBuilder id = new StringBuilder();
        for (byte b : idb) id.append(String.format("%02x", b));
        Job job = new Job(id.toString());
        job.request = in;
        boolean planet = ExplorerPlanet.active();
        String projection = s(in, "projection", planet ? "equi" : "block");
        JsonObject sel = in.has("selection") && in.get("selection").isJsonObject() ? in.getAsJsonObject("selection") : new JsonObject();
        String selType = s(sel, "type", planet ? "world" : "block");
        JsonObject centre = in.has("centre") && in.get("centre").isJsonObject() ? in.getAsJsonObject("centre") : new JsonObject();
        int width = (int) Math.max(256, Math.min(MAX_W, "max".equals(s(in, "width", "")) ? everyDetail(in) : d(in, "width", 2048)));
        width &= ~1;
        int sc = WorldScaleManager.getCurrentScale();
        if (!planet && !"block".equals(projection))
            throw new IllegalArgumentException("This world is endless: only the block-map projection is available.");
        double cLat = Math.max(-90, Math.min(90, d(centre, "lat", 20))), cLon = wrapDeg(d(centre, "lon", 0));
        double nativePerPx;   // native pixels per output pixel at the centre (for the detail)
        switch (projection) {
            case "equi" -> {
                double lat0 = -90, lat1 = 90, lon0 = cLon - 180, span = 360;
                double[] gb = selGeo(sel, selType, planet);
                if (gb != null) { lat0 = gb[0]; lat1 = gb[1]; lon0 = gb[2]; span = gb[3]; }
                if (lat1 - lat0 < 0.01 || span < 0.01) throw new IllegalArgumentException("The selection is too small.");
                int h = (int) Math.max(16, Math.round(width * (lat1 - lat0) / span));
                if (h > MAX_W) { width = (int) Math.max(16, width * (double) MAX_W / h); h = MAX_W; }
                job.proj = new Equi(width, h, lon0, span, lat1, lat0);
                nativePerPx = span / 360.0 * WorldPlanet.periodNative() / width;
                if (span < 359.9 || lat1 - lat0 < 179.9) job.box = geoBox(lat0, lat1, lon0, span);
            }
            case "robin" -> {
                double u0 = -ROB_A * Math.PI, u1 = ROB_A * Math.PI, v0 = -ROB_B, v1 = ROB_B;
                double lon0 = cLon;
                double[] gb = selGeo(sel, selType, planet);
                if (gb != null) {
                    double la0 = gb[0], la1 = gb[1], lo0 = gb[2], span = gb[3];
                    lon0 = wrapDeg(lo0 + span / 2);
                    Robinson probe = new Robinson(1000, 1000, lon0, 0, 1, 0, 1);
                    double a = 1e9, b = -1e9, c = 1e9, e = -1e9;
                    for (int k = 0; k <= 64; k++)
                        for (int m = 0; m <= 64; m++) {
                            double[] p = probe.fwd(Math.min(la0, la1) + Math.abs(la1 - la0) * k / 64.0, lo0 + span * m / 64.0);
                            a = Math.min(a, p[0] / 1000); b = Math.max(b, p[0] / 1000);
                            c = Math.min(c, p[1] / 1000); e = Math.max(e, p[1] / 1000);
                        }
                    u0 = a; u1 = b; v0 = c; v1 = e;
                    if (u1 - u0 < 1e-4 || v1 - v0 < 1e-4) throw new IllegalArgumentException("The selection is too small.");
                }
                int h = (int) Math.max(16, Math.round(width * (v1 - v0) / (u1 - u0)));
                if (h > MAX_W) { width = (int) Math.max(16, width * (double) MAX_W / h); h = MAX_W; }
                job.proj = new Robinson(width, h, lon0, u0, u1, v0, v1);
                nativePerPx = (u1 - u0) / (2 * Math.PI * ROB_A) * WorldPlanet.periodNative() / width;
                if (gb != null && (gb[3] < 359.9 || gb[1] - gb[0] < 179.9)) job.box = geoBox(gb[0], gb[1], gb[2], gb[3]);
            }
            case "globe" -> {
                double[] gb = selGeo(sel, selType, planet);
                if (gb == null) {
                    job.proj = new Globe(width, cLat, cLon);
                    nativePerPx = WorldPlanet.periodNative() / Math.PI / (width * 0.94);
                } else {   // the selected area, seen from straight above its centre
                    Globe g = regionGlobe(width, gb[0], gb[1], gb[2], gb[3], cutPlaces(in));
                    job.proj = g;
                    nativePerPx = WorldPlanet.periodNative() / (2 * Math.PI * g.R);
                    if (gb[3] < 359.9 || gb[1] - gb[0] < 179.9) job.box = geoBox(gb[0], gb[1], gb[2], gb[3]);
                }
            }
            case "laea" -> {
                double[] gb = selGeo(sel, selType, planet);
                Laea l;
                if (gb == null) {   // the hemisphere about the centre
                    double r = Math.sqrt(2) * 1.0001;
                    l = new Laea(width, width, cLat, cLon, width / 2.0 * 0.96 / r, width / 2.0, width / 2.0, r);
                } else {
                    l = regionLaea(width, gb[0], gb[1], gb[2], gb[3], cutPlaces(in));
                    if (gb[3] < 359.9 || gb[1] - gb[0] < 179.9) job.box = geoBox(gb[0], gb[1], gb[2], gb[3]);
                }
                job.proj = l;
                nativePerPx = WorldPlanet.periodNative() / (2 * Math.PI * l.R);
            }
            case "north", "south" -> {
                job.proj = new Polar(width, "north".equals(projection), cLon);
                nativePerPx = 2 * RHO_MAX / (2 * Math.PI) * WorldPlanet.periodNative() / (width * 0.98);
            }
            case "block" -> {
                double x0 = d(sel, "x0", Double.NaN), z0 = d(sel, "z0", Double.NaN), x1 = d(sel, "x1", Double.NaN), z1 = d(sel, "z1", Double.NaN);
                if (!Double.isFinite(x0) || !Double.isFinite(z0) || !Double.isFinite(x1) || !Double.isFinite(z1))
                    throw new IllegalArgumentException("Choose a box on the block map.");
                double j0 = Math.min(x0, x1) / sc, j1 = Math.max(x0, x1) / sc, i0 = Math.min(z0, z1) / sc, i1 = Math.max(z0, z1) / sc;
                if (j1 - j0 < 4 || i1 - i0 < 4) throw new IllegalArgumentException("The selection is too small.");
                if (Math.abs(j0) > 4e7 || Math.abs(j1) > 4e7 || Math.abs(i0) > 4e7 || Math.abs(i1) > 4e7)
                    throw new IllegalArgumentException("The selection is too far out.");
                int h = (int) Math.max(16, Math.round(width * (i1 - i0) / (j1 - j0)));
                if (h > MAX_W) { width = (int) Math.max(16, width * (double) MAX_W / h); h = MAX_W; }
                job.proj = new Plane(width, h, i0, j0, i1, j1);
                job.box = new double[]{i0, j0, i1, j1};
                nativePerPx = (j1 - j0) / width;
            }
            default -> throw new IllegalArgumentException("unknown projection " + projection);
        }
        job.width = job.proj.w;
        job.height = job.proj.h;
        // ---- the detail: what the box can afford. Detail tiles are slow to make the first time (minutes each without a
        // GPU), so "auto" takes them only where the explorer made them already and the climate tiles elsewhere.
        job.nativePerPx = nativePerPx;
        job.quality = s(in, "quality", "auto");
        job.smooth = !in.has("smooth") || !in.get("smooth").isJsonPrimitive() || in.get("smooth").getAsBoolean();
        job.names = !in.has("labels") || !in.get("labels").isJsonPrimitive() || in.get("labels").getAsBoolean();
        job.detail = planet ? ExplorerRaster.Detail.PLANET : ExplorerRaster.Detail.CLIMATE;
        double[] area = job.box != null ? job.box : planet ? geoBox(-90, 90, -180, 360) : null;
        if (area != null) {
            job.share = job.box != null ? cutShare(in, job.box) : switch (projection) {
                case "globe", "laea" -> 0.5;
                case "north", "south" -> (1 + Math.sin(12 * D2R)) / 2;
                default -> 1;
            };
            int L = (int) Math.max(0, Math.min(ExplorerTiles.MAX_LEVEL, Math.round(Math.log(Math.max(1, nativePerPx)) / Math.log(2))));
            countTiles(job, area, L);
            // what "auto" and "best ready" may take without being asked: they never start long work
            boolean nativeNear = job.box != null && nativePerPx <= 48 && job.nTiles <= 4000;
            boolean climateNear = job.box != null && job.cTiles <= 400;
            switch (job.quality) {
                case "detail" -> {
                    job.detail = ExplorerRaster.Detail.NATIVE;
                    job.level = L;
                }
                case "cached" -> {
                    if (nativeNear && job.nCached > 0) { job.detail = ExplorerRaster.Detail.NATIVE; job.level = L; job.cachedOnly = job.nCached < job.nTiles; }
                    else if (climateNear) job.detail = ExplorerRaster.Detail.CLIMATE;
                }
                case "standard" -> job.detail = ExplorerRaster.Detail.CLIMATE;
                case "fast" -> { }
                default -> {
                    job.quality = "auto";
                    if (nativeNear && job.nCached > 0) { job.detail = ExplorerRaster.Detail.NATIVE; job.level = L; job.cachedOnly = job.nCached < job.nTiles; }
                    else if (newClimateSeconds(job) <= 90 && climateNear && !(planet && nativePerPx > 3 * ExplorerRaster.CELL))
                        job.detail = ExplorerRaster.Detail.CLIMATE;
                }
            }
            if (job.detail == ExplorerRaster.Detail.NATIVE && !job.cachedOnly)
                job.newTiles = Math.max(0, Math.min(Math.round(job.nTiles * job.share), 16L * job.width * job.height) - job.nCached);
        }
        // ---- layers
        ExplorerPaint.Options o = new ExplorerPaint.Options();
        JsonObject op = in.has("options") && in.get("options").isJsonObject() ? in.getAsJsonObject("options") : new JsonObject();
        Map<String, String> q = new LinkedHashMap<>();
        for (String k : new String[]{"season", "phys", "clouds", "satsun", "satnight", "filter", "satclouds"}) {
            String v = s(op, k, null);
            if (v != null) q.put(k, v);
        }
        job.options = ExplorerPaint.Options.of(q);
        if (in.has("layers") && in.get("layers").isJsonArray())
            for (JsonElement e : in.getAsJsonArray("layers")) {
                String idl = e.isJsonPrimitive() ? e.getAsString() : "";
                if (exportable(idl, job) && !job.layers.contains(idl)) job.layers.add(idl);
            }
        if (in.has("composite") && in.get("composite").isJsonArray())
            for (JsonElement e : in.getAsJsonArray("composite")) {
                if (!e.isJsonArray() || e.getAsJsonArray().size() < 2) continue;
                String idl = e.getAsJsonArray().get(0).getAsString();
                double opac = Math.max(0, Math.min(1, e.getAsJsonArray().get(1).getAsDouble()));
                if (exportable(idl, job) && opac > 0) job.composite.add(new String[]{idl, String.valueOf(opac)});
            }
        if (job.layers.isEmpty() && job.composite.isEmpty()) throw new IllegalArgumentException("No layers to export.");
        JsonElement ck = in.get("clock");
        job.clock = ck != null && ck.isJsonPrimitive() && ck.getAsJsonPrimitive().isNumber() ? Math.max(0, ck.getAsLong()) : null;
        job.arrows = !in.has("arrows") || in.get("arrows").getAsBoolean();
        job.graticule = planet && (!in.has("graticule") || in.get("graticule").getAsBoolean());
        job.vectors = in.has("vectors") && in.get("vectors").isJsonObject() ? in.getAsJsonObject("vectors") : new JsonObject();
        if (in.has("frontiers") && in.get("frontiers").isJsonObject()) {
            JsonObject fr = in.getAsJsonObject("frontiers");
            job.frontierDraw = fr.has("draw") && fr.get("draw").isJsonPrimitive() && fr.get("draw").getAsBoolean();
            job.frontierOpacity = Math.max(0, Math.min(1, d(fr, "opacity", 0.8)));
        }
        if (in.has("cutout") && in.get("cutout").isJsonObject()) {
            JsonObject co = in.getAsJsonObject("cutout");
            if (!co.has("frontier") || !co.get("frontier").isJsonObject()) throw new IllegalArgumentException("Choose a frontier to cut out.");
            JsonObject cf = co.getAsJsonObject("frontier");
            if (cf.has("line") && cf.get("line").isJsonPrimitive() && cf.get("line").getAsBoolean())
                throw new IllegalArgumentException("A path frontier has no area to cut out.");
            if ("north".equals(projection) || "south".equals(projection))
                throw new IllegalArgumentException("A cut-out needs a flat, Robinson, globe or block-map projection.");
            job.cutFrontier = cf;
            job.cutWater = co.has("water") && co.get("water").isJsonPrimitive() && co.get("water").getAsBoolean();
            job.cutBorder = !co.has("border") || !co.get("border").isJsonPrimitive() || co.get("border").getAsBoolean();
        }
        room(job);
        // geographic names: the categories asked for, or (from an older page) those of the feature layers it shows
        if (in.has("geo_labels") && in.get("geo_labels").isJsonArray()) {
            for (JsonElement e : in.getAsJsonArray("geo_labels"))
                if (e.isJsonPrimitive() && ExplorerGeoLabels.CATEGORIES.contains(e.getAsString())) job.geo.add(e.getAsString());
        } else if (job.vectors.has("features") && job.vectors.get("features").isJsonArray()) {
            Map<String, String> old = Map.of("landmasses", "landmasses", "summits", "peaks", "ocean_basins", "oceans", "hazards", "volcanoes", "streams", "rivers");
            for (JsonElement e : job.vectors.getAsJsonArray("features")) if (e.isJsonPrimitive() && old.containsKey(e.getAsString())) job.geo.add(old.get(e.getAsString()));
        }
        if (!job.names) job.geo.clear();
        if (!planet && job.geo.retainAll(java.util.Set.of("rivers"))) {   // the rivers are the world's own: every world has them
            job.geoNote = "Geographic names other than the rivers' need a planet world: an endless world has no planet-wide map of its features.";
        }
        String t = s(in, "title", "map");
        job.title = t.isEmpty() ? "map" : t.length() > 40 ? t.substring(0, 40) : t;
        return job;
    }

    /** Whether layer id can be rendered into an export of this job. */
    private static boolean exportable(String id, Job job) {
        if ("satellite_clear".equals(id)) return true;
        ExplorerLayers.Layer l = ExplorerLayers.get(id);
        if (l == null || ExplorerLayers.exportUnavailable(l) != null) return false;
        if ("raster".equals(l.export())) return true;
        return "detail".equals(l.export()) && job.detail == ExplorerRaster.Detail.NATIVE;
    }

    /** The native box of a latitude-longitude box on a planet. */
    private static double[] geoBox(double lat0, double lat1, double lon0, double span) {
        double[] a = ExplorerRaster.nativeOfGeo(lat1, lon0), b = ExplorerRaster.nativeOfGeo(lat0, lon0);
        double per = WorldPlanet.periodNative();
        double j0 = a[1], j1 = j0 + span / 360.0 * per;
        return new double[]{Math.min(a[0], b[0]), j0, Math.max(a[0], b[0]), j1};
    }

    /**
     * The selection as {lat0, lat1, lon0, span} (degrees; span east of lon0, so a box across the 180th meridian keeps
     * its width), from a latitude-longitude box or, on a planet, a box of blocks. Null: no selection.
     */
    static double[] selGeo(JsonObject sel, String selType, boolean planet) {
        if ("geo".equals(selType)) {
            double la0 = Math.max(-90, Math.min(d(sel, "lat0", -90), d(sel, "lat1", 90)));
            double la1 = Math.min(90, Math.max(d(sel, "lat0", -90), d(sel, "lat1", 90)));
            double lo0 = d(sel, "lon0", -180);
            double span = ((d(sel, "lon1", 180) - lo0) % 360 + 360) % 360;
            if (span < 1e-6) span = 360;
            return new double[]{la0, la1, wrapDeg(lo0), span};
        }
        if ("block".equals(selType) && planet) {
            double x0 = d(sel, "x0", Double.NaN), z0 = d(sel, "z0", Double.NaN), x1 = d(sel, "x1", Double.NaN), z1 = d(sel, "z1", Double.NaN);
            if (!Double.isFinite(x0) || !Double.isFinite(z0) || !Double.isFinite(x1) || !Double.isFinite(z1)) return null;
            double xa = Math.min(x0, x1), xb = Math.max(x0, x1);
            double la0 = 90, la1 = -90;
            for (double z : new double[]{z0, z1, (z0 + z1) / 2}) {
                double lat = WorldPlanet.latitudeDeg(WorldPlanet.canonical(xa, z)[1]);
                la0 = Math.min(la0, lat);
                la1 = Math.max(la1, lat);
            }
            // a box reaching past a pole folds over it: take the pole in
            double per = WorldPlanet.periodBlocks(), pole = WorldPlanet.poleBlocks();
            if (Math.min(z0, z1) <= -pole) la1 = 90;
            if (Math.max(z0, z1) >= pole) la0 = -90;
            double span = Math.min(360, (xb - xa) / per * 360);
            double lo0 = WorldPlanet.longitudeDeg(WorldPlanet.canonical(xa, 0)[0]);
            return new double[]{la0, la1, wrapDeg(lo0), Math.max(1e-3, span)};
        }
        return null;
    }

    /**
     * An orthographic view of a latitude-longitude box, centred on the box's middle (on the pole for a polar cap), the
     * picture fitted to the box as seen from there, or to an outline in it ({latitude, longitude} places; null: the
     * box's own). The whole disc when part of it is on the far side.
     */
    static Globe regionGlobe(int width, double la0, double la1, double lo0, double span, List<double[]> outline) {
        double clat = (la0 + la1) / 2, clon = wrapDeg(lo0 + span / 2);
        if (span >= 359.9 && la1 >= 89.99) clat = 90;
        else if (span >= 359.9 && la0 <= -89.99) clat = -90;
        double u0 = 1e9, u1 = -1e9, v0 = 1e9, v1 = -1e9;
        boolean hidden = false;
        int n = 96;
        if (outline == null) outline = boxPlaces(la0, la1, lo0, span, n);
        for (double[] at : outline) {
            double[] q = Globe.unit(clat, clon, at[0], at[1]);
            if (q == null) { hidden = true; continue; }
            u0 = Math.min(u0, q[0]); u1 = Math.max(u1, q[0]);
            v0 = Math.min(v0, q[1]); v1 = Math.max(v1, q[1]);
        }
        if (hidden || u0 > u1) { u0 = -1; u1 = 1; v0 = -1; v1 = 1; }
        double pu = (u1 - u0) * 0.03, pv = (v1 - v0) * 0.03;
        u0 = Math.max(-1.02, u0 - pu); u1 = Math.min(1.02, u1 + pu); v0 = Math.max(-1.02, v0 - pv); v1 = Math.min(1.02, v1 + pv);
        if (u1 - u0 < 1e-5 || v1 - v0 < 1e-5) throw new IllegalArgumentException("The selection is too small.");
        int h = (int) Math.max(16, Math.round(width * (v1 - v0) / (u1 - u0)));
        if (h > MAX_W) { width = (int) Math.max(16, width * (double) MAX_W / h); h = MAX_W; }
        width &= ~1;
        double R = width / (u1 - u0);
        return new Globe(width, h, clat, clon, R, -u0 * R, -v0 * R);
    }

    /** A latitude-longitude box as (n + 1)² places. */
    private static List<double[]> boxPlaces(double la0, double la1, double lo0, double span, int n) {
        List<double[]> out = new ArrayList<>();
        for (int a = 0; a <= n; a++)
            for (int b = 0; b <= n; b++) out.add(new double[]{la0 + (la1 - la0) * a / n, lo0 + span * b / n});
        return out;
    }

    /** The outline of the frontier a request cuts out as {latitude, longitude} places at most a degree apart, or null. */
    private static List<double[]> cutPlaces(JsonObject in) {
        if (!in.has("cutout") || !in.get("cutout").isJsonObject()) return null;
        JsonObject co = in.getAsJsonObject("cutout");
        if (!co.has("frontier") || !co.get("frontier").isJsonObject()) return null;
        JsonObject f = co.getAsJsonObject("frontier");
        if (!f.has("rings") || !f.get("rings").isJsonArray()) return null;
        double degree = WorldPlanet.periodBlocks() / 360.0;
        List<double[]> out = new ArrayList<>();
        for (JsonElement re : f.getAsJsonArray("rings")) {
            if (!re.isJsonArray()) continue;
            JsonArray ring = re.getAsJsonArray();
            int m = Math.min(ring.size(), 20000);
            for (int k = 0; k < m; k++) {
                JsonArray a = ring.get(k).getAsJsonArray(), b = ring.get((k + 1) % m).getAsJsonArray();
                double ax = a.get(0).getAsDouble(), az = a.get(1).getAsDouble(), bx = b.get(0).getAsDouble(), bz = b.get(1).getAsDouble();
                int steps = (int) Math.min(400, Math.max(1, Math.ceil(Math.max(Math.abs(bx - ax), Math.abs(bz - az)) / degree)));
                for (int st = 0; st < steps; st++) {
                    double[] c = WorldPlanet.canonical(ax + (bx - ax) * st / steps, az + (bz - az) * st / steps);
                    out.add(new double[]{WorldPlanet.latitudeDeg(c[1]), WorldPlanet.longitudeDeg(c[0])});
                }
            }
        }
        return out.isEmpty() ? null : out;
    }

    /** Where a picture shows something, for its names: inside the cut-out, on the globe's disc (null: everywhere). */
    private static ExplorerGeoLabels.Shown shownPart(Job job, Proj p) {
        if (job.cutPath != null) return job.cutPath::contains;
        if (!p.geo) return null;
        double[] at = new double[2];
        return (x, y) -> p.inv(x, y, at);
    }

    /** The detail and climate tiles an area reads, and how many of them the explorer has made already. */
    private static void countTiles(Job job, double[] b, int L) {
        int ns = ExplorerTiles.T << L, cs = ExplorerTiles.C * ExplorerRaster.CELL;
        int[] n = tiles('b', L, b, ns), c = tiles('c', 0, b, cs);
        job.nTiles = n[0];
        job.nCached = n[1];
        job.cTiles = c[0];
        job.cCached = c[1];
    }

    /** {tiles, made already} of a kind in a native box, {@code side} native pixels to a tile. */
    private static int[] tiles(char kind, int level, double[] b, int side) {
        long ti0 = (long) Math.floor(b[0] / side), ti1 = (long) Math.ceil(b[2] / side) - 1, tj0 = (long) Math.floor(b[1] / side), tj1 = (long) Math.ceil(b[3] / side) - 1;
        ti1 = Math.max(ti0, ti1);
        tj1 = Math.max(tj0, tj1);
        long n = (ti1 - ti0 + 1) * (tj1 - tj0 + 1), have = 0;
        if (n <= 2000) {
            for (long ti = ti0; ti <= ti1; ti++)
                for (long tj = tj0; tj <= tj1; tj++) if (ExplorerTiles.isCached(String.valueOf(kind), level, (int) ti, (int) tj)) have++;
        } else have = ExplorerTileStore.count(ExplorerTiles.worldKey(), kind, level, ti0, ti1, tj0, tj1);
        return new int[]{(int) Math.min(Integer.MAX_VALUE, n), (int) Math.min(Integer.MAX_VALUE, have)};
    }

    /** The part of the box a cut-out's frontier fills (1 without one). */
    private static double cutShare(JsonObject in, double[] box) {
        if (!in.has("cutout") || !in.get("cutout").isJsonObject()) return 1;
        JsonObject co = in.getAsJsonObject("cutout");
        if (!co.has("frontier") || !co.get("frontier").isJsonObject()) return 1;
        JsonObject f = co.getAsJsonObject("frontier");
        if (!f.has("rings") || !f.get("rings").isJsonArray()) return 1;
        boolean chunk = f.has("chunk") && f.get("chunk").isJsonPrimitive() && f.get("chunk").getAsBoolean();
        double sum = 0, sc = WorldScaleManager.getCurrentScale();
        for (JsonElement re : f.getAsJsonArray("rings")) {
            if (!re.isJsonArray()) continue;
            JsonArray g = re.getAsJsonArray();
            double a = 0;
            for (int k = 0; k < g.size(); k++) {
                JsonArray p = g.get(k).getAsJsonArray(), q = g.get((k + 1) % g.size()).getAsJsonArray();
                a += p.get(0).getAsDouble() * q.get(1).getAsDouble() - q.get(0).getAsDouble() * p.get(1).getAsDouble();
            }
            sum = chunk ? sum + Math.abs(a) / 2 : Math.max(sum, Math.abs(a) / 2);
        }
        // (its tiles stand out over its edge by about half a tile all round: a little more than its area)
        return Math.max(0.02, Math.min(1, 1.15 * sum / (sc * sc) / Math.max(1, (box[2] - box[0]) * (box[3] - box[1]))));
    }

    /** The width at which a pixel is one step of the data the request's quality reads (30 m from detail tiles). */
    private static double everyDetail(JsonObject in) {
        JsonObject r = in.deepCopy();
        r.addProperty("width", 1024);
        Job j = configure(r);
        double step = switch (j.detail) {
            case NATIVE -> 1;
            case CLIMATE -> ExplorerRaster.CELL / 8.0;
            case PLANET -> 3 * ExplorerRaster.CELL / 4.0;
        };
        return Math.max(1024, Math.ceil(j.width * j.nativePerPx / step));
    }

    /** Refuses a job the disk has no room for: its pictures (about 2 bytes a pixel) and the detail tiles it will keep. */
    private static void room(Job job) {
        long pictures = 2L * job.width * job.height * Math.max(1, 2 * job.layers.size() + (job.composite.isEmpty() ? 0 : 1));
        long tiles = job.newTiles * (450L << 10), need = pictures + tiles;
        if (need < 1L << 30) return;
        long free;
        try {
            free = Files.getFileStore(Path.of(System.getProperty("java.io.tmpdir"))).getUsableSpace();
        } catch (IOException | RuntimeException e) {
            return;
        }
        long kept = ExplorerTileStore.free();
        if (pictures > free - (1L << 30) || (kept >= 0 && tiles > kept - ExplorerTileStore.KEEP_FREE))
            throw new IllegalArgumentException("Not enough room on the disk: this export needs about " + gb(need) + " GB (" + gb(pictures) + " for the pictures, "
                    + gb(tiles) + " for its detail tiles), and " + gb(kept >= 0 ? Math.min(free, kept) : free) + " GB are free.");
    }

    private static String gb(long bytes) {
        double g = bytes / (double) (1L << 30);
        return g < 10 ? String.valueOf(Math.round(g * 10) / 10.0) : String.valueOf(Math.round(g));
    }

    /** Seconds painting a job's pixels takes, tiles aside. */
    private static double paintSeconds(Job j) {
        return (double) j.width * j.height * Math.max(1, j.layers.size() + j.composite.size()) * 0.35e-6 + 0.5;
    }

    /** Recent time to make a detail tile of a level (ms), or a cautious guess before the first. */
    private static double detailMs(int level) {
        double ms = ExplorerTiles.msDetail(level);
        return ms > 0 ? ms : 180_000 * Math.pow(4, level - 2);
    }

    /** Recent time to make a climate tile (ms), or a cautious guess before the first. */
    static double climateMs() {
        return ExplorerTiles.msClimate > 0 ? ExplorerTiles.msClimate : 20_000;
    }

    /** Seconds the new climate tiles of a job's box would take (the explorer makes three at once). */
    static double newClimateSeconds(Job job) {
        return Math.max(0, job.cTiles * job.share - job.cCached) * climateMs() / 3000.0;
    }

    /**
     * What each quality would read and roughly how long it would take, for the export dialog: the request is set up
     * (not run) once per quality. Tile times are the explorer's recent ones (or a cautious guess before the first).
     */
    static Map<String, Object> estimate(JsonObject in) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> qs = new ArrayList<>();
        double msC = climateMs();
        for (String q : new String[]{"auto", "fast", "standard", "cached", "detail"}) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("quality", q);
            JsonObject r = in.deepCopy();
            r.addProperty("quality", q);
            try {
                Job j = configure(r);
                double sec = paintSeconds(j);
                long newN = j.newTiles, newC = 0;
                if (j.detail != ExplorerRaster.Detail.PLANET) newC = Math.max(0, Math.round(j.cTiles * j.share) - j.cCached);
                sec += newN * detailMs(j.level) / 1000 + newC * msC / 1000 / 3;   // detail tiles are made one by one, climate tiles three at once
                m.put("ok", true);
                m.put("detail", j.detailName());
                m.put("seconds", Math.round(sec));
                m.put("new_detail_tiles", newN);
                m.put("tile_s", Math.round(detailMs(j.level) / 100) / 10.0);
                m.put("tile_measured", ExplorerTiles.msDetail(j.level) > 0);
                m.put("new_climate_tiles", newC);
                m.put("detail_tiles", j.nTiles);
                m.put("cached_detail_tiles", j.nCached);
                m.put("width", j.width);
                m.put("height", j.height);
                m.put("pixel_m", Math.round(j.nativePerPx * ExplorerRaster.M_PER_NATIVE));
            } catch (RuntimeException e) {
                m.put("ok", false);
                m.put("reason", e.getMessage());
            }
            qs.add(m);
        }
        out.put("qualities", qs);
        out.put("tiles_kept", ExplorerTileStore.working());
        return out;
    }

    // =========================================================================
    // Run
    // =========================================================================

    /** A line to draw in output pixels (wind arrows, grid lines, frontier outlines). */
    record Seg(float x0, float y0, float x1, float y1, float width, int argb) {}

    private static void run(Job job) {
        if (job.cancelled) { finish(job, "cancelled", "Cancelled"); return; }
        job.state = "running";
        long t0 = System.nanoTime();
        List<Job.PngOut> outs = new ArrayList<>();
        try {
            Proj pr = job.proj;
            int W = job.width, H = job.height;
            boolean planet = ExplorerPlanet.active();
            // what to render: each exported layer, plus the composite's
            List<String> render = new ArrayList<>(job.layers);
            for (String[] c : job.composite) if (!render.contains(c[0])) render.add(c[0]);
            int needs = ExplorerRender.needs(render);
            // frontier tints are cut out of the sea and lakes: a mask painted with the layers
            boolean tint = job.frontierDraw && hasFills(job.vectors);
            boolean cut = job.cutFrontier != null;
            List<String> paint = render;
            if (tint || (cut && !job.cutWater)) {
                paint = new ArrayList<>(render);
                paint.add(ExplorerRender.SEA_MASK);
                needs |= ExplorerRaster.TERRAIN;
            }
            // ---- weather: one grid for the whole export
            ExplorerRaster.WeatherGrid wg = null;
            boolean wantsWind = job.arrows && (render.contains("wind_now"));
            if ((needs & ExplorerRaster.WEATHER) != 0 || wantsWind) {
                job.message = "Sampling the weather";
                if (job.box == null) wg = ExplorerRender.planetWeather(job.clock, () -> job.cancelled);
                else {
                    double nativePerPx = (job.box[3] - job.box[1]) / W;
                    wg = ExplorerRaster.WeatherGrid.box(ExplorerRender.field(job.clock), job.box[0], job.box[1], job.box[2], job.box[3],
                            Math.max(1, nativePerPx * 3), 1024, () -> job.cancelled);
                }
            }
            if (job.cancelled) throw new InterruptedException();
            long clk = wg != null ? wg.clock : ExplorerWeather.time(job.clock)[0];
            ExplorerRaster.Sources src = new ExplorerRaster.Sources(job.detail, job.level, needs, wg, clk);
            src.cancelled = () -> job.cancelled;
            src.pixelNative = job.smooth ? Math.max(1e-3, job.nativePerPx) : 0;
            src.groundMetric = planet && pr.geo;   // a picture of the sphere: its slopes in the sphere's metres
            if (src.natives != null && job.cachedOnly) { src.natives.cachedOnly = true; src.nativeFallback = true; }
            // ---- vectors in output pixels
            List<Seg> segs = new ArrayList<>();
            List<Map<String, Object>> features = new ArrayList<>();
            if (job.graticule) graticule(pr, segs);
            vectors(job, pr, segs, features, planet);
            if (cut) {
                job.cutPath = cutOutline(job, pr, planet, segs);
                if (job.cutPath.getBounds2D().isEmpty()) throw new IllegalArgumentException("The frontier is not on the picture.");
            }
            ruler(job, pr, segs, features, planet);
            ExplorerRivers.Picture rivers = null;
            float riverScale = Math.max(1f, pr.w / 2048f);
            double riverKm = pixelMetres(job) / 1000.0 * riverScale;   // km per pixel of type
            boolean riverLayer = job.vectorsOn("streams"), riverNames = job.geo.contains("rivers");
            float riverMin = riverMin(job, riverKm);
            if (riverLayer || riverNames) {
                job.message = "Reading the rivers";
                rivers = ExplorerRivers.picture(job.box, riverMin, pixelMetres(job) / 1000.0, () -> job.cancelled);
                if (job.cancelled) throw new InterruptedException();
                if (rivers != null) job.riverNote = (rivers.any() ? "the game's own where the explorer has worked them out already" : "none of the game's own are worked out here yet")
                        + (planet ? "; elsewhere the planet grid's estimate" + (riverLayer ? " (dashed)" : "") : "; the rest is left out: open the area with the layer Rivers by size first")
                        + (rivers.laid ? "; as they lie on the ground where the land is made already" : "") + "; at least " + Math.round(riverMin) + " m wide.";
            }
            ExplorerFeatures.Features feats = planet ? mapFeatures(job, pr, segs, features, rivers, riverMin, riverKm) : null;
            if (rivers != null) worldRivers(job, pr, rivers, segs, features, riverLayer || job.detail != ExplorerRaster.Detail.NATIVE, riverKm, riverScale, planet);
            List<ExplorerGeoLabels.Cand> villageNames = new ArrayList<>();
            if (job.vectorsOn("villages")) villages(job, pr, segs, features, villageNames, riverKm, riverScale, planet);
            if (wantsWind && wg != null) windArrows(pr, wg, segs, features, planet);
            // ---- names: the page's (frontiers, waypoints, ruler) and the planet's, placed once for every picture
            List<ExplorerGeoLabels.Cand> cands = new ArrayList<>();
            cands.addAll(job.frontierNames);
            if (job.names) cands.addAll(villageNames);
            if (job.names) for (Label l : job.labels) {
                ExplorerGeoLabels.Cand c = new ExplorerGeoLabels.Cand();
                c.text = l.text(); c.size = l.size(); c.fill = l.fill(); c.halo = l.halo(); c.bold = l.bold();
                c.x = l.x(); c.y = l.y(); c.anchor = l.anchor(); c.prio = 2000 + l.prio(); c.category = "map";
                cands.add(c);
            }
            if (feats != null && !job.geo.isEmpty()) {
                job.message = "Placing the names";
                float u = Math.max(1f, pr.w / 2048f);
                boolean lines = !job.vectorsOn("streams") && job.detail != ExplorerRaster.Detail.NATIVE;
                Map<String, String> nm = ExplorerNames.all(ExplorerServer.gameServer());
                ExplorerGeoLabels.collect(pr, job.geo, feats, nm, u, pixelMetres(job) / 1000.0, lines, rivers, riverMin, cands, segs);
                // a regional picture drawn from the world's tiles: the lakes the game carves (its drainage network's), not the
                // planet grid's. A picture drawn from the planet grid keeps the grid's lakes, so names sit on the lakes it shows.
                if (job.geo.contains("lakes") && job.box != null && worldLakesFit(job)) {
                    job.message = "Finding the lakes";
                    List<ExplorerGeoLabels.WorldLake> wl = null;
                    long tl = System.nanoTime();
                    try {
                        wl = ExplorerGeoLabels.worldLakes(job.box[0], job.box[1], job.box[2], job.box[3], WORLD_LAKE_CELLS);
                        LOG.info("explorer export: {} world lakes in {} ms", wl == null ? "no" : String.valueOf(wl.size()), (System.nanoTime() - tl) / 1_000_000);
                    } catch (Exception e) {
                        LOG.warn("explorer export: world lakes failed", e);
                    }
                    if (wl != null) {
                        job.lakeSource = "the world's drainage network (" + Math.round(ExplorerRaster.CELL * ExplorerRaster.M_PER_NATIVE / 100) / 10.0 + " km cells, as the Rivers & lakes layer)";
                        cands.removeIf(c -> "lakes".equals(c.category));
                        ExplorerGeoLabels.collectWorldLakes(pr, wl, nm, u, pixelMetres(job) / 1000.0, cands);
                        for (ExplorerGeoLabels.WorldLake l : wl) {
                            double[] g = ExplorerRaster.geoOfNative(l.i() * ExplorerRaster.CELL, l.j() * ExplorerRaster.CELL);
                            Map<String, Object> props = new LinkedHashMap<>();
                            props.put("kind", "lake");
                            props.put("name", nm.getOrDefault(l.fid(), "Lake " + ExplorerFeatures.baseName(l.fid())));
                            props.put("id", l.fid());
                            props.put("area_km2", Math.round(l.areaKm2()));
                            props.put("level_m", Math.round(l.level()));
                            props.put("source", "world drainage network");
                            Map<String, Object> geom = new LinkedHashMap<>();
                            geom.put("type", "Point");
                            geom.put("coordinates", List.of(Math.round(g[1] * 1e4) / 1e4, Math.round(g[0] * 1e4) / 1e4));
                            features.add(feature(geom, props));
                        }
                    } else job.lakeSource = "the planet grid (the box is too large to read the world's own lakes)";
                } else if (job.geo.contains("lakes")) job.lakeSource = "the planet grid (about " + Math.round(WorldPlanet.periodMetres() / ExplorerPlanet.GW / 1000) + " km cells)";
            }
            final ExplorerRivers.Picture named = rivers;
            if (named != null && riverNames) ExplorerGeoLabels.collectWorldRivers(pr, named, (x, z) -> place(pr, named.unwrap(x), z, planet), riverScale, riverMin, cands);
            // no sea, no sea names
            if (cut && !job.cutWater) cands.removeIf(c -> "oceans".equals(c.category) || "gulfs".equals(c.category));
            List<ExplorerGeoLabels.Placed> placed = job.names || !job.frontierNames.isEmpty() ? ExplorerGeoLabels.place(cands, W, H, shownPart(job, pr)) : List.of();
            for (ExplorerGeoLabels.Placed pl : placed) if (pl.c().category != null && pl.textShown()) job.geoCounts.merge(pl.c().category, 1, Integer::sum);
            Map<Boolean, List<Sprite>> spriteSets = new java.util.HashMap<>();
            java.util.function.Function<Boolean, List<Sprite>> spritesFor = dark -> spriteSets.computeIfAbsent(dark,
                    d -> ExplorerGeoLabels.render(placed, d ? ExplorerGeoLabels.DARK : ExplorerGeoLabels.LIGHT));
            // without a composite, a labelled copy of each layer's picture (the plain ones stay clean for GIS use); with
            // frontiers drawn, always (they go over every picture)
            boolean fronted = job.frontierDraw && job.frontierCount > 0;
            boolean labelled = !job.layers.isEmpty() && ((job.composite.isEmpty() && !placed.isEmpty()) || fronted || (cut && job.cutBorder && job.composite.isEmpty()));
            boolean compDark = !job.composite.isEmpty() && ExplorerGeoLabels.DARK_BASES.contains(job.composite.get(0)[0]);
            job.labelTheme = placed.isEmpty() ? null : (job.composite.isEmpty() ? !job.layers.isEmpty() && ExplorerGeoLabels.DARK_BASES.contains(job.layers.get(0)) : compDark)
                    ? ExplorerGeoLabels.DARK.name() : ExplorerGeoLabels.LIGHT.name();
            // ---- files
            List<String> names = new ArrayList<>();
            for (String id : job.layers) {
                Job.PngOut o = job.new PngOut("layers/" + id + ".png");
                outs.add(o);
                names.add(id);
            }
            Job.PngOut comp = job.composite.isEmpty() ? null : job.new PngOut("composite.png");
            List<Job.PngOut> lab = new ArrayList<>();
            if (labelled) for (String id : job.layers) {
                Job.PngOut o = job.new PngOut("labelled/" + id + ".png");
                outs.add(o);
                lab.add(o);
            }
            List<ExplorerPaint.Options> opts = ExplorerApi.optionsFor(paint, job.options);
            List<String> paintF = paint;
            FrontRaster fras = tint && !job.fronts.isEmpty() ? new FrontRaster(job.fronts, W) : null;
            FrontRaster cras = cut ? new FrontRaster(List.of(new Front(0xffffff, job.cutPath, job.cutPath.getBounds2D())), W) : null;
            // ---- strips
            int rows = Math.max(8, Math.min(128, (1 << 20) / W));
            int strips = (H + rows - 1) / rows;
            List<List<Seg>> byStrip = bucket(segs, rows, strips);
            float pixelM = pixelMetres(job);
            double[] ll = new double[2];
            Proj p = pr;
            ExplorerRender.Positions pos = (x, y, o) -> {
                if (!p.inv(x + 0.5, y + 0.5, ll)) return false;
                if (p.geo) {
                    double[] ij = ExplorerRaster.nativeOfGeo(ll[0], ll[1]);
                    o[0] = ij[0];
                    o[1] = ij[1];
                } else {
                    o[0] = ll[0];
                    o[1] = ll[1];
                }
                return true;
            };
            // positions must not share the scratch array between pool threads
            ExplorerRender.Positions safePos = (x, y, o) -> {
                double[] a = new double[2];
                if (!p.inv(x + 0.5, y + 0.5, a)) return false;
                if (p.geo) {
                    double[] ij = ExplorerRaster.nativeOfGeo(a[0], a[1]);
                    o[0] = ij[0];
                    o[1] = ij[1];
                } else {
                    o[0] = a[0];
                    o[1] = a[1];
                }
                return true;
            };
            for (int s = 0; s < strips; s++) {
                if (job.cancelled) throw new InterruptedException();
                int y0 = s * rows, y1 = Math.min(H, y0 + rows), n = (y1 - y0) * W;
                // a cut-out reads and makes nothing outside its frontier
                int[] cov = cras != null ? cras.strip(y0, y1) : null;
                ExplorerRender.Positions in = !cut ? safePos : (x, y, o) ->
                        (cov != null && (x >= W || y >= y1 || cov[(y - y0) * W + x] >>> 24 != 0)) && safePos.at(x, y, o);
                if (src.natives != null) preload(job, src, cut ? in : pos, W, y0, y1, s, strips);
                job.message = "Painting rows " + y0 + "-" + y1 + " of " + H;
                int[][] out = new int[paintF.size()][n];
                ExplorerRender.paintRows(W, y0, y1, in, src, pixelM, paintF, opts, out, () -> job.cancelled);
                if (job.cancelled) throw new InterruptedException();
                int[] fill = fras != null ? fras.strip(y0, y1) : null, sea = paintF != render ? out[paintF.size() - 1] : null;
                for (int k = 0; k < job.layers.size(); k++) {
                    int[] c = out[k];
                    if (cut) { c = c.clone(); cutMask(c, cov, job.cutWater ? null : sea); }
                    outs.get(k).png.rows(c, 0, y1 - y0);
                }
                for (int k = 0; k < lab.size(); k++) {
                    int[] c = out[k].clone();
                    if (fill != null) tintFronts(c, fill, sea, job.frontierOpacity);
                    draw(c, W, y0, y1, byStrip.get(s));
                    drawSprites(c, W, y0, y1, spritesFor.apply(ExplorerGeoLabels.DARK_BASES.contains(job.layers.get(k))));
                    if (cut) cutMask(c, cov, job.cutWater ? null : sea);
                    lab.get(k).png.rows(c, 0, y1 - y0);
                }
                if (comp != null) {
                    int[] c = composite(job, render, out, n, W, y0);
                    if (fill != null) tintFronts(c, fill, sea, job.frontierOpacity);
                    draw(c, W, y0, y1, byStrip.get(s));
                    if (!placed.isEmpty()) drawSprites(c, W, y0, y1, spritesFor.apply(compDark));
                    if (cut) cutMask(c, cov, job.cutWater ? null : sea);
                    comp.png.rows(c, 0, y1 - y0);
                }
                job.progress = 0.02 + 0.93 * (s + 1) / strips;
            }
            for (Job.PngOut o : outs) o.close();
            if (comp != null) comp.close();
            outs.clear();
            // ---- legends, metadata, world file, vectors
            job.message = "Writing legends and metadata";
            Map<String, Object> legends = new LinkedHashMap<>();
            Set<String> legendIds = new HashSet<>(render);
            for (String id : render) {
                String lid = id.equals("satellite_clear") ? "satellite" : id;
                ExplorerPaint.Options lo = id.equals("satellite_clear") ? opts.get(render.indexOf(id)) : job.options;
                String svg = ExplorerLayers.svg(lid, lo);
                if (svg != null) job.text("legends/" + id + ".svg", svg);
                Map<String, Object> lg = ExplorerLayers.legend(lid, lo);
                if (lg != null) legends.put(id, lg);
            }
            legendIds.clear();
            if (!job.geo.isEmpty() && !placed.isEmpty()) {
                boolean dark = labelled ? !job.layers.isEmpty() && ExplorerGeoLabels.DARK_BASES.contains(job.layers.get(0)) : compDark;
                job.text("legends/labels.svg", ExplorerGeoLabels.legendSvg(job.geo, dark ? ExplorerGeoLabels.DARK : ExplorerGeoLabels.LIGHT));
                legends.put("labels", Map.of("title", "Names and symbols", "categories", new ArrayList<>(job.geo), "file", "legends/labels.svg"));
            }
            job.text("legends.json", GSON.toJson(legends));
            Map<String, Object> fc = new LinkedHashMap<>();
            fc.put("type", "FeatureCollection");
            if (!planet || !pr.geo) fc.put("coordinates", "Minecraft blocks [x, z] (z south); not geographic");
            if (cut) features.removeIf(ft -> !insideCut(job, pr, planet, ft));
            fc.put("features", features);
            job.text("vectors.geojson", GSON.toJson(fc));
            worldFiles(job, names, comp != null, labelled);
            job.text("metadata.json", GSON.toJson(metadata(job, render, clk, (System.nanoTime() - t0) / 1e9)));
            job.text("README.txt", readme(job));
            job.progress = 1;
            finish(job, "done", "Ready: " + job.width + " x " + job.height + ", " + (job.layers.size() + (comp != null ? 1 : 0))
                    + " images in " + Math.round((System.nanoTime() - t0) / 1e8) / 10.0 + " s"
                    + (src.natives != null && src.natives.failed.get() > 0 ? " (" + src.natives.failed.get() + " detail tiles could not be made: gaps there)" : ""));
        } catch (InterruptedException e) {
            for (Job.PngOut o : outs) o.abort();
            job.delete();
            finish(job, "cancelled", "Cancelled");
        } catch (Throwable e) {
            LOG.warn("explorer export failed", e);
            for (Job.PngOut o : outs) o.abort();
            job.delete();
            finish(job, "failed", "Failed: " + e.getMessage());
        }
    }

    private static void finish(Job job, String state, String msg) {
        job.message = msg;
        job.finished = System.currentTimeMillis();
        job.state = state;
    }

    private static float pixelMetres(Job job) {
        Proj p = job.proj;
        if (p instanceof Plane pl) return (float) ((pl.j1 - pl.j0) / p.w * ExplorerRaster.M_PER_NATIVE);
        if (p instanceof Equi e) return (float) (e.span / 360.0 * WorldPlanet.periodMetres() / p.w);
        if (p instanceof Robinson r) return (float) ((r.u1 - r.u0) / (2 * Math.PI * ROB_A) * WorldPlanet.periodMetres() / p.w);
        if (p instanceof Globe) return (float) (WorldPlanet.periodMetres() / Math.PI / (p.w * 0.94));
        if (p instanceof Laea l) return (float) (WorldPlanet.periodMetres() / (2 * Math.PI * l.R));
        return (float) (2 * RHO_MAX / (2 * Math.PI) * WorldPlanet.periodMetres() / (p.w * 0.98));
    }

    /** Loads the detail tiles a strip reads, on this thread, one at a time through the explorer's cache. */
    private static void preload(Job job, ExplorerRaster.Sources src, ExplorerRender.Positions pos, int W, int y0, int y1,
                                int strip, int strips) throws InterruptedException {
        int span = ExplorerTiles.T << src.level;
        Set<Long> want = new java.util.LinkedHashSet<>();
        double[] ij = new double[2];
        int step = (int) Math.max(1, Math.min(8, Math.min(span / 64, span / (2 * Math.max(1, job.nativePerPx)))));
        for (int y = y0; y < y1; y += step)
            for (int x = 0; x < W; x += step) {
                if (!pos.at(x, y, ij)) continue;
                long ti = Math.floorDiv((long) Math.floor(ij[0]), span), tj = Math.floorDiv((long) Math.floor(ij[1]), span);
                want.add((ti << 32) ^ (tj & 0xffffffffL));
            }
        // ... and those the ground's shadows come from, up to 6 km off (the rows above are made already)
        int below = src.castReal || src.castNw || job.layers.stream().anyMatch(l -> l.startsWith("satellite")) || job.composite.stream().anyMatch(l -> l[0].startsWith("satellite"))
                ? (int) Math.min(job.height - y1, Math.ceil(6000 / Math.max(1, pixelMetres(job)))) : 0;
        for (int y = y1 + below - 1; below > 0 && y >= y1; y -= Math.max(step, below / 4))
            for (int x = 0; x < W; x += step) {
                if ((job.cutPath != null && !job.cutPath.contains(x, y)) || !pos.at(x, y, ij)) continue;
                long ti = Math.floorDiv((long) Math.floor(ij[0]), span), tj = Math.floorDiv((long) Math.floor(ij[1]), span);
                want.add((ti << 32) ^ (tj & 0xffffffffL));
            }
        for (int y : new int[]{y1 - 1})
            for (int x = 0; x < W; x++) {
                if (!pos.at(x, y, ij)) continue;
                long ti = Math.floorDiv((long) Math.floor(ij[0]), span), tj = Math.floorDiv((long) Math.floor(ij[1]), span);
                want.add((ti << 32) ^ (tj & 0xffffffffL));
            }
        src.natives.keepFor(want.size());
        if (!job.cachedOnly && want.size() > 90 && !ExplorerTileStore.working())
            throw new IllegalStateException("the detail tiles of so wide an area cannot be kept: the disk is nearly full or its folder cannot be written");
        int k = 0;
        for (long key : want) {
            if (job.cancelled) throw new InterruptedException();
            int ti = (int) (key >> 32), tj = (int) key;
            if (!src.natives.has(ti, tj)) {
                boolean make = !job.cachedOnly && !ExplorerTiles.isCached("b", src.level, ti, tj);
                job.message = make ? "Making detail tile " + (job.madeTiles + 1) + " of about " + Math.max(job.newTiles, job.madeTiles + 1)
                        : "Loading detail tiles for rows " + y0 + "-" + y1 + " (" + (k + 1) + " of " + want.size() + ")";
                src.natives.tile(ti, tj);
                if (make) job.madeTiles++;
            }
            k++;
            job.progress = 0.02 + 0.93 * (strip + 0.8 * k / Math.max(1, want.size())) / strips;
        }
    }

    // =========================================================================
    // Composite
    // =========================================================================

    private static final int SPACE = 0xff0a0c12;

    /** The page's visible style: the composite's layers over each other, with the globe's atmosphere. */
    private static int[] composite(Job job, List<String> render, int[][] out, int n, int W, int y0) {
        int[] c = new int[n];
        boolean disc = job.proj.disc(), robin = job.proj instanceof Robinson;
        int[] idx = new int[job.composite.size()];
        double[] op = new double[idx.length];
        for (int k = 0; k < idx.length; k++) {
            idx[k] = render.indexOf(job.composite.get(k)[0]);
            op[k] = Double.parseDouble(job.composite.get(k)[1]);
        }
        double[] ll = new double[2];
        for (int p = 0; p < n; p++) {
            int x = p % W, y = y0 + p / W;
            boolean on = job.proj.inv(x + 0.5, y + 0.5, ll);
            int v = on ? 0xff000000 | 0x0a0c12 : (disc || robin ? SPACE : 0);
            if (on) for (int k = 0; k < idx.length; k++) v = ExplorerPaint.over(v, out[idx[k]][p], op[k]);
            if (job.proj instanceof Globe g) v = atmosphere(g, x + 0.5, y + 0.5, v, on);
            c[p] = v;
        }
        return c;
    }

    /**
     * The globe's air: Rayleigh scattering grows with the path through the atmosphere (about 1/mu towards the limb,
     * mu the cosine of the view angle), tinting the disc blue towards its edge, and a thin glow just outside it.
     */
    static int atmosphere(Globe g, double x, double y, int v, boolean on) {
        double r = g.rho(x, y);
        if (on) {
            double mu = Math.sqrt(Math.max(0, 1 - r * r));
            double tau = 0.035 / Math.max(0.06, mu);
            double a = 1 - Math.exp(-tau);
            int lit = ExplorerPaint.mix(v, 0x6d9bd8, Math.min(0.75, a));
            double dark = 0.78 + 0.22 * Math.sqrt(mu);
            return 0xff000000 | (ExplorerPaint.scale(lit, dark) & 0xffffff);
        }
        if (r < 1.045) {
            double a = Math.pow(Math.max(0, 1 - (r - 1) / 0.045), 2) * 0.6;
            return 0xff000000 | (ExplorerPaint.mix(SPACE & 0xffffff, 0x7fb0ff, a) & 0xffffff);
        }
        return SPACE;
    }

    // =========================================================================
    // Vectors
    // =========================================================================

    // =========================================================================
    // Names on the composite
    // =========================================================================

    /** A name to letter at output pixel (x, y): anchor 0 centred, 1 left-aligned (text starts at x). */
    record Label(float x, float y, String text, float size, int fill, int halo, int prio, boolean bold, int anchor) {}

    /** A rasterised name: ARGB pixels (not premultiplied) of a w x h box at (x0, y0). */
    record Sprite(int x0, int y0, int w, int h, int[] argb) {}

    private static int darker(int rgb, double f) {
        return ((int) (((rgb >> 16) & 255) * f) << 16) | ((int) (((rgb >> 8) & 255) * f) << 8) | (int) ((rgb & 255) * f);
    }

    private static String lengthText(double m) {
        return m >= 1000 ? String.format(java.util.Locale.ROOT, m >= 100_000 ? "%,.0f km" : "%,.1f km", m / 1000) : String.format(java.util.Locale.ROOT, "%,.0f m", m);
    }

    private static String areaText(double m2) {
        return m2 >= 1e6 ? String.format(java.util.Locale.ROOT, m2 >= 1e8 ? "%,.0f km\u00b2" : "%,.1f km\u00b2", m2 / 1e6) : String.format(java.util.Locale.ROOT, "%,.0f m\u00b2", m2);
    }

    /** Lays the names over rows [y0, y1) of an ARGB strip. */
    static void drawSprites(int[] c, int W, int y0, int y1, List<Sprite> sprites) {
        for (Sprite s : sprites) {
            int ya = Math.max(y0, s.y0()), yb = Math.min(y1, s.y0() + s.h());
            for (int y = ya; y < yb; y++) {
                int so = (y - s.y0()) * s.w(), o = (y - y0) * W + s.x0();
                for (int x = Math.max(0, -s.x0()); x < Math.min(s.w(), W - s.x0()); x++) {
                    int t = s.argb()[so + x];
                    if ((t >>> 24) == 0) continue;
                    c[o + x] = ExplorerPaint.over(c[o + x], t, 1.0);
                }
            }
        }
    }

    private static List<List<Seg>> bucket(List<Seg> segs, int rows, int strips) {
        List<List<Seg>> b = new ArrayList<>(strips);
        for (int s = 0; s < strips; s++) b.add(new ArrayList<>());
        for (Seg sg : segs) {
            float pad = sg.width() + 1;
            int a = (int) Math.floor((Math.min(sg.y0(), sg.y1()) - pad) / rows), z = (int) Math.floor((Math.max(sg.y0(), sg.y1()) + pad) / rows);
            for (int s = Math.max(0, a); s <= Math.min(strips - 1, z); s++) b.get(s).add(sg);
        }
        return b;
    }

    /** Draws anti-aliased lines into rows [y0, y1) of an ARGB strip. */
    static void draw(int[] c, int W, int y0, int y1, List<Seg> segs) {
        for (Seg s : segs) {
            float hw = s.width() / 2;
            int xa = (int) Math.floor(Math.min(s.x0(), s.x1()) - hw - 1), xb = (int) Math.ceil(Math.max(s.x0(), s.x1()) + hw + 1);
            int ya = (int) Math.floor(Math.min(s.y0(), s.y1()) - hw - 1), yb = (int) Math.ceil(Math.max(s.y0(), s.y1()) + hw + 1);
            xa = Math.max(0, xa); xb = Math.min(W - 1, xb); ya = Math.max(y0, ya); yb = Math.min(y1 - 1, yb);
            double dx = s.x1() - s.x0(), dy = s.y1() - s.y0(), len2 = dx * dx + dy * dy;
            for (int y = ya; y <= yb; y++)
                for (int x = xa; x <= xb; x++) {
                    double px = x + 0.5 - s.x0(), py = y + 0.5 - s.y0();
                    double t = len2 > 0 ? Math.max(0, Math.min(1, (px * dx + py * dy) / len2)) : 0;
                    double ex = px - t * dx, ey = py - t * dy, dist = Math.sqrt(ex * ex + ey * ey);
                    double a = Math.max(0, Math.min(1, hw + 0.5 - dist));
                    if (a <= 0) continue;
                    int o = (y - y0) * W + x;
                    c[o] = ExplorerPaint.over(c[o], s.argb(), a);
                }
        }
    }

    private static void polyline(Proj p, List<double[]> pts, float width, int argb, List<Seg> out) {
        double[] prev = null;
        for (double[] q : pts) {
            double[] s = p.fwd(q[0], q[1]);
            if (s != null && prev != null && Math.hypot(s[0] - prev[0], s[1] - prev[1]) < Math.max(p.w, p.h) * 0.25)
                out.add(new Seg((float) prev[0], (float) prev[1], (float) s[0], (float) s[1], width, argb));
            prev = s;
        }
    }

    private static void graticule(Proj p, List<Seg> segs) {
        float w = Math.max(1f, p.w / 2048f);
        for (int lat = -60; lat <= 60; lat += 30) {
            List<double[]> pts = new ArrayList<>();
            for (double lon = -180; lon <= 180; lon += 1) pts.add(new double[]{lat, lon});
            polyline(p, pts, w, lat == 0 ? 0xc0e8eef5 : 0x60ffffff, segs);
        }
        for (double lat : new double[]{23.44, -23.44, 66.56, -66.56}) {
            List<double[]> pts = new ArrayList<>();
            for (double lon = -180; lon <= 180; lon += 1) pts.add(new double[]{lat, lon});
            polyline(p, pts, w, Math.abs(lat) < 30 ? 0xa0e08a4a : 0xa06aa3ee, segs);
        }
        for (int lon = -180; lon < 180; lon += 30) {
            List<double[]> pts = new ArrayList<>();
            for (double lat = -90; lat <= 90; lat += 1) pts.add(new double[]{lat, lon});
            polyline(p, pts, w, 0x60ffffff, segs);
        }
    }

    /** Block position to the projection's coordinates ({lat, lon} or native {i, j}). */
    private static double[] place(Proj p, double x, double z, boolean planet) {
        int sc = WorldScaleManager.getCurrentScale();
        if (!p.geo) return new double[]{z / sc, x / sc};
        double[] c = WorldPlanet.canonical(x, z);
        return new double[]{WorldPlanet.latitudeDeg(c[1]), WorldPlanet.longitudeDeg(c[0])};
    }

    private static List<Object> coord(double[] pl, double x, double z, boolean planet) {
        return planet ? List.of(Math.round(pl[1] * 1e5) / 1e5, Math.round(pl[0] * 1e5) / 1e5) : List.of(x, z);
    }

    /**
     * The cut-out frontier's outline in output pixels (rings densified a degree at a time on geographic projections;
     * chunk squares nonzero, polygons even-odd), and its border: a line twice the width wanted along the edge, whose
     * outer half the mask then removes, so it sits just inside.
     */
    private static java.awt.geom.Path2D cutOutline(Job job, Proj p, boolean planet, List<Seg> segs) {
        JsonObject f = job.cutFrontier;
        boolean chunk = f.has("chunk") && f.get("chunk").isJsonPrimitive() && f.get("chunk").getAsBoolean();
        java.awt.geom.Path2D.Float path = new java.awt.geom.Path2D.Float(chunk ? java.awt.geom.Path2D.WIND_NON_ZERO : java.awt.geom.Path2D.WIND_EVEN_ODD);
        int col = parseColour(s(f, "color", "#ffffff")) & 0xffffff;
        float u = Math.max(1f, p.w / 2048f);
        JsonArray rings = f.has("rings") && f.get("rings").isJsonArray() ? f.getAsJsonArray("rings") : new JsonArray();
        for (JsonElement re : rings) {
            if (!re.isJsonArray()) continue;
            JsonArray ring = re.getAsJsonArray();
            int m = Math.min(ring.size(), 20000);
            if (m < 3) continue;
            List<double[]> pts = new ArrayList<>();
            for (int k = 0; k <= m; k++) {
                JsonArray a = ring.get(k % m).getAsJsonArray();
                double x = a.get(0).getAsDouble(), z = a.get(1).getAsDouble();
                if (k > 0 && p.geo) {
                    JsonArray b = ring.get(k - 1).getAsJsonArray();
                    double bx = b.get(0).getAsDouble(), bz = b.get(1).getAsDouble();
                    double[] A = place(p, bx, bz, planet), B = place(p, x, z, planet);
                    int steps = (int) Math.min(200, Math.max(1, Math.ceil(Math.max(Math.abs(B[0] - A[0]), Math.abs(B[1] - A[1])))));
                    for (int st = 1; st < steps; st++) pts.add(place(p, bx + (x - bx) * (st / (double) steps), bz + (z - bz) * (st / (double) steps), planet));
                }
                pts.add(place(p, x, z, planet));
            }
            boolean first = true;
            for (double[] q : pts) {
                double[] sc = p.fwd(q[0], q[1]);
                if (sc == null) continue;
                if (first) path.moveTo(sc[0], sc[1]); else path.lineTo(sc[0], sc[1]);
                first = false;
            }
            if (!first) path.closePath();
            if (job.cutBorder && !chunk) polyline(p, pts, 2 * u * 1.3f, 0xff000000 | darker(col, 0.55), segs);
        }
        if (job.cutBorder && chunk) {   // a chunk frontier's border is its outline, not each square's: trace the area's edge
            java.awt.geom.Area area = new java.awt.geom.Area(path);
            double[] c = new double[6], prev = null, start = null;
            for (java.awt.geom.PathIterator it = area.getPathIterator(null, 0.5); !it.isDone(); it.next()) {
                int t = it.currentSegment(c);
                if (t == java.awt.geom.PathIterator.SEG_MOVETO) { prev = new double[]{c[0], c[1]}; start = prev; }
                else if (prev != null) {
                    double[] q = t == java.awt.geom.PathIterator.SEG_CLOSE ? start : new double[]{c[0], c[1]};
                    segs.add(new Seg((float) prev[0], (float) prev[1], (float) q[0], (float) q[1], 2 * u * 1.3f, 0xff000000 | darker(col, 0.55)));
                    prev = q;
                }
            }
        }
        return path;
    }

    /** Alpha outside the cut-out (and, without water, on its sea and lakes) to 0; the edge keeps its sub-pixel coverage. */
    static void cutMask(int[] c, int[] cov, int[] sea) {
        for (int p = 0; p < c.length; p++) {
            int a = cov == null || p >= cov.length ? 0 : cov[p] >>> 24;
            if (sea != null && sea[p] != 0) a = 0;
            if (a == 255) continue;
            int b = c[p];
            c[p] = (b & 0xffffff) | ((((b >>> 24) * a + 127) / 255) << 24);
        }
    }

    /** Whether a GeoJSON feature has a point inside the cut-out (the frontier itself always does). */
    @SuppressWarnings("unchecked")
    private static boolean insideCut(Job job, Proj p, boolean planet, Map<String, Object> ft) {
        Map<String, Object> props = (Map<String, Object>) ft.get("properties");
        String kind = props == null ? "" : String.valueOf(props.get("kind"));
        if ("frontier".equals(kind)) return true;
        Map<String, Object> geom = (Map<String, Object>) ft.get("geometry");
        if (geom == null) return false;
        // coordinates: lon, lat on a planet (the page's waypoints and players as native j, i on a block map); blocks otherwise
        boolean nativeJI = planet && !p.geo && ("waypoint".equals(kind) || "player".equals(kind) || "ruler".equals(kind));
        java.util.ArrayDeque<Object> st = new java.util.ArrayDeque<>();
        st.push(geom.get("coordinates"));
        while (!st.isEmpty()) {
            Object o = st.pop();
            if (!(o instanceof List<?> l) || l.isEmpty()) continue;
            if (l.get(0) instanceof Number a && l.size() >= 2 && l.get(1) instanceof Number b) {
                double u = a.doubleValue(), v = b.doubleValue();
                double[] q;
                if (!planet) q = place(p, u, v, false);
                else if (nativeJI) q = new double[]{v, u};
                else if (p.geo) q = new double[]{v, u};
                else q = ExplorerRaster.nativeOfGeo(v, u);
                double[] s = p.fwd(q[0], q[1]);
                if (s != null && job.cutPath.contains(s[0], s[1])) return true;
            } else for (Object e : l) st.push(e);
        }
        return false;
    }

    /** A frontier's fill in output pixels: its colour (RGB) and outline. */
    record Front(int rgb, java.awt.geom.Path2D path, java.awt.geom.Rectangle2D bounds) {}

    /** Whether the page sent a frontier with an area to fill (not only paths). */
    private static boolean hasFills(JsonObject v) {
        if (!v.has("frontiers") || !v.get("frontiers").isJsonArray()) return false;
        for (JsonElement e : v.getAsJsonArray("frontiers"))
            if (e.isJsonObject() && !(e.getAsJsonObject().has("line") && e.getAsJsonObject().get("line").getAsBoolean())) return true;
        return false;
    }

    /** The frontiers' fills rasterised a strip at a time (anti-aliased, ARGB; later frontiers over earlier ones). */
    static final class FrontRaster {
        final List<Front> fronts;
        final int W;
        java.awt.image.BufferedImage img;

        FrontRaster(List<Front> fronts, int W) {
            this.fronts = fronts;
            this.W = W;
        }

        /** Rows [y0, y1): null where no frontier reaches them. */
        int[] strip(int y0, int y1) {
            int h = y1 - y0;
            java.awt.Graphics2D g = null;
            for (Front fr : fronts) {
                java.awt.geom.Rectangle2D b = fr.bounds();
                if (b.getMaxY() < y0 || b.getMinY() > y1 || b.getMaxX() < 0 || b.getMinX() > W) continue;
                if (g == null) {
                    if (img == null || img.getHeight() != h) img = new java.awt.image.BufferedImage(W, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                    java.util.Arrays.fill(((java.awt.image.DataBufferInt) img.getRaster().getDataBuffer()).getData(), 0);
                    g = img.createGraphics();
                    g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                    g.translate(0, -y0);
                }
                g.setColor(new java.awt.Color(fr.rgb()));
                g.fill(fr.path());
            }
            if (g == null) return null;
            g.dispose();
            return ((java.awt.image.DataBufferInt) img.getRaster().getDataBuffer()).getData();
        }
    }

    /**
     * Tints a strip with the frontiers' fills as the page does: the 'color' blend (hue and saturation from the frontier,
     * luminosity from the picture, as in the W3C compositing spec) at 0.9 of the opacity, then a light 'multiply' at 0.22
     * so pale ground (desert, ice) still shows the colour. Sea and lakes (mask 1) are left as they are.
     */
    static void tintFronts(int[] c, int[] fill, int[] sea, double op) {
        for (int p = 0; p < c.length && p < fill.length; p++) {
            int f = fill[p], a8 = f >>> 24;
            if (a8 == 0 || (sea != null && sea[p] != 0)) continue;
            int b = c[p];
            if ((b >>> 24) == 0) continue;
            double a = a8 / 255.0;
            double br = (b >> 16 & 255) / 255.0, bg = (b >> 8 & 255) / 255.0, bb = (b & 255) / 255.0;
            double sr = (f >> 16 & 255) / 255.0, sg = (f >> 8 & 255) / 255.0, sb = (f & 255) / 255.0;
            // SetLum(Cs, Lum(Cb)) with ClipColor
            double d = (0.3 * br + 0.59 * bg + 0.11 * bb) - (0.3 * sr + 0.59 * sg + 0.11 * sb);
            double r = sr + d, g = sg + d, bl = sb + d, l = 0.3 * r + 0.59 * g + 0.11 * bl;
            double n = Math.min(r, Math.min(g, bl)), x = Math.max(r, Math.max(g, bl));
            if (n < 0) { r = l + (r - l) * l / (l - n); g = l + (g - l) * l / (l - n); bl = l + (bl - l) * l / (l - n); }
            if (x > 1) { r = l + (r - l) * (1 - l) / (x - l); g = l + (g - l) * (1 - l) / (x - l); bl = l + (bl - l) * (1 - l) / (x - l); }
            double k1 = a * op * 0.9, k2 = a * op * 0.22;
            br += (r - br) * k1; bg += (g - bg) * k1; bb += (bl - bb) * k1;
            br += (br * sr - br) * k2; bg += (bg * sg - bg) * k2; bb += (bb * sb - bb) * k2;
            c[p] = (b & 0xff000000) | (int) Math.round(Math.max(0, Math.min(1, br)) * 255) << 16
                    | (int) Math.round(Math.max(0, Math.min(1, bg)) * 255) << 8 | (int) Math.round(Math.max(0, Math.min(1, bb)) * 255);
        }
    }

    /** Frontier outlines, waypoints and players the page sent: into the GeoJSON, and over every picture when asked. */
    private static void vectors(Job job, Proj p, List<Seg> segs, List<Map<String, Object>> features, boolean planet) {
        JsonObject v = job.vectors;
        boolean geoOut = planet;
        if (v.has("frontiers") && v.get("frontiers").isJsonArray()) {
            int count = 0;
            for (JsonElement e : v.getAsJsonArray("frontiers")) {
                if (!e.isJsonObject() || ++count > 2000) break;
                JsonObject f = e.getAsJsonObject();
                int col = 0xff000000 | parseColour(s(f, "color", "#ffffff"));
                JsonArray rings = f.has("rings") && f.get("rings").isJsonArray() ? f.getAsJsonArray("rings") : new JsonArray();
                boolean line = f.has("line") && f.get("line").getAsBoolean();
                List<Object> coords = new ArrayList<>();
                boolean chunk = f.has("chunk") && f.get("chunk").isJsonPrimitive() && f.get("chunk").getAsBoolean();
                // chunk frontiers fill their squares nonzero; polygons even-odd (holes stay holes)
                java.awt.geom.Path2D.Float fp = new java.awt.geom.Path2D.Float(chunk ? java.awt.geom.Path2D.WIND_NON_ZERO : java.awt.geom.Path2D.WIND_EVEN_ODD);
                double[] nb = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE, 0, 0, 0};   // bounds, sums, count
                for (JsonElement re : rings) {
                    if (!re.isJsonArray()) continue;
                    JsonArray ring = re.getAsJsonArray();
                    List<double[]> pts = new ArrayList<>();
                    List<Object> rc = new ArrayList<>();
                    int m = Math.min(ring.size(), 20000);
                    if (m < 2) continue;
                    for (int k = 0; k <= (line ? m - 1 : m); k++) {
                        JsonArray a = ring.get(k % m).getAsJsonArray();
                        double x = a.get(0).getAsDouble(), z = a.get(1).getAsDouble();
                        if (k > 0 && p.geo) {   // densify: a degree at a time, so lines follow the projection
                            JsonArray b = ring.get((k - 1) % m).getAsJsonArray();
                            double bx = b.get(0).getAsDouble(), bz = b.get(1).getAsDouble();
                            double[] A = place(p, bx, bz, planet), B = place(p, x, z, planet);
                            int steps = (int) Math.min(200, Math.max(1, Math.ceil(Math.max(Math.abs(B[0] - A[0]), Math.abs(B[1] - A[1])))));
                            for (int st = 1; st < steps; st++) {
                                double t = st / (double) steps;
                                pts.add(place(p, bx + (x - bx) * t, bz + (z - bz) * t, planet));
                            }
                        }
                        double[] pl = place(p, x, z, planet);
                        pts.add(pl);
                        rc.add(coord(pl, x, z, geoOut));
                    }
                    coords.add(rc);
                    if (!job.frontierDraw) continue;
                    // borders as on the page: a darker shade of the colour over a thin light halo
                    float u = Math.max(1f, p.w / 2048f);
                    polyline(p, pts, u * (line ? 4.2f : 3.4f), 0x8cffffff, segs);
                    polyline(p, pts, u * (line ? 2.4f : 1.6f), 0xff000000 | darker(col & 0xffffff, 0.62), segs);
                    // the ring in output pixels, for the fill (a ring broken by the picture's edge or seam is not filled)
                    boolean whole = !line;
                    java.awt.geom.Path2D.Float rp = new java.awt.geom.Path2D.Float();
                    double[] prev = null;
                    for (double[] q : pts) {
                        double[] sc = p.fwd(q[0], q[1]);
                        if (sc == null) { whole = false; prev = null; continue; }
                        if (prev != null && Math.hypot(sc[0] - prev[0], sc[1] - prev[1]) > Math.max(p.w, p.h) * 0.25) whole = false;
                        if (prev == null && rp.getCurrentPoint() == null) rp.moveTo(sc[0], sc[1]); else rp.lineTo(sc[0], sc[1]);
                        prev = sc;
                        nb[0] = Math.min(nb[0], sc[0]); nb[1] = Math.min(nb[1], sc[1]); nb[2] = Math.max(nb[2], sc[0]); nb[3] = Math.max(nb[3], sc[1]);
                        nb[4] += sc[0]; nb[5] += sc[1]; nb[6]++;
                    }
                    if (whole) { rp.closePath(); fp.append(rp, false); }
                }
                if (job.frontierDraw && nb[6] > 0) {
                    job.frontierCount++;
                    if (!line && !fp.getBounds2D().isEmpty()) job.fronts.add(new Front(col & 0xffffff, fp, fp.getBounds2D()));
                    // the name in spaced capitals at the middle, sized to the frontier as on the page; dropped if it collides
                    String nm = s(f, "name", "");
                    boolean show = !f.has("show_name") || !f.get("show_name").isJsonPrimitive() || f.get("show_name").getAsBoolean();
                    float u = Math.max(1f, p.w / 2048f);
                    double w = nb[2] - nb[0], h = nb[3] - nb[1], cx = nb[4] / nb[6], cy = nb[5] / nb[6];
                    if (show && !nm.isBlank() && cx >= -40 && cy >= -20 && cx <= p.w + 40 && cy <= p.h + 20) {
                        float size = (float) Math.min(u * (line ? 11 : 30), Math.max(w, h * 0.6) / (nm.length() * 0.82));
                        if (size >= 8.5f * u) {
                            ExplorerGeoLabels.Cand c = new ExplorerGeoLabels.Cand();
                            c.text = nm.toUpperCase(java.util.Locale.ROOT);
                            c.size = Math.max(10 * u, size);
                            c.bold = true;
                            c.spacing = c.size * 0.2f;
                            c.fill = 0xff000000 | darker(col & 0xffffff, 0.38);
                            c.halo = 0xd8ffffff;
                            c.x = (float) cx; c.y = (float) cy; c.anchor = 0;
                            c.prio = 2500 + Math.log10(1 + w * h);
                            c.category = "frontiers";
                            job.frontierNames.add(c);
                        }
                    }
                }
                if (coords.isEmpty()) continue;
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("kind", "frontier");
                props.put("name", s(f, "name", ""));
                props.put("color", s(f, "color", ""));
                Map<String, Object> geom = new LinkedHashMap<>();
                geom.put("type", line ? "MultiLineString" : "Polygon");
                geom.put("coordinates", coords);
                features.add(feature(geom, props));
            }
        }
        for (String kind : new String[]{"waypoints", "players"}) {
            if (!v.has(kind) || !v.get(kind).isJsonArray()) continue;
            int count = 0;
            for (JsonElement e : v.getAsJsonArray(kind)) {
                if (!e.isJsonObject() || ++count > 5000) break;
                JsonObject w = e.getAsJsonObject();
                double x = d(w, "x", Double.NaN), z = d(w, "z", Double.NaN);
                if (!Double.isFinite(x) || !Double.isFinite(z)) continue;
                double[] pl = place(p, x, z, planet);
                double[] s = p.fwd(pl[0], pl[1]);
                if (s != null) {
                    float r = Math.max(3f, p.w / 700f);
                    int col = 0xff000000 | parseColour(s(w, "color", kind.equals("players") ? "#ffffff" : "#ff5555"));
                    float cx = (float) s[0], cy = (float) s[1];
                    for (float[] d : new float[][]{{0, -r, r, 0}, {r, 0, 0, r}, {0, r, -r, 0}, {-r, 0, 0, -r}}) {
                        segs.add(new Seg(cx + d[0], cy + d[1], cx + d[2], cy + d[3], r * 0.9f, 0xcc000000));
                        segs.add(new Seg(cx + d[0], cy + d[1], cx + d[2], cy + d[3], r * 0.5f, col));
                    }
                    String nm = s(w, "name", "");
                    if (!nm.isBlank()) job.labels.add(new Label(cx + r * 1.6f, cy, nm, Math.max(10f, p.w / 180f), 0xffffffff, 0xcc000000,
                            kind.equals("players") ? 95 : 90, true, 1));
                }
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("kind", kind.substring(0, kind.length() - 1));
                props.put("name", s(w, "name", ""));
                props.put("x", x);
                props.put("z", z);
                Map<String, Object> geom = new LinkedHashMap<>();
                geom.put("type", "Point");
                geom.put("coordinates", coord(pl, x, z, geoOut));
                features.add(feature(geom, props));
            }
        }
    }

    /** The ruler's path (the page sends it densified: great-circle arcs on a planet), drawn dashed in amber, with its
     * corners; in the GeoJSON a LineString (a Polygon when closed) carrying the lengths and the area. */
    private static void ruler(Job job, Proj p, List<Seg> segs, List<Map<String, Object>> features, boolean planet) throws IOException {
        JsonObject v = job.vectors;
        if (!v.has("ruler") || !v.get("ruler").isJsonObject()) return;
        JsonObject r = v.getAsJsonObject("ruler");
        if (!r.has("points") || !r.get("points").isJsonArray()) return;
        JsonArray a = r.getAsJsonArray("points");
        List<double[]> pts = new ArrayList<>();
        List<Object> coords = new ArrayList<>();
        for (int k = 0; k < Math.min(a.size(), 50000); k++) {
            if (!a.get(k).isJsonArray()) continue;
            JsonArray q = a.get(k).getAsJsonArray();
            double x = q.get(0).getAsDouble(), z = q.get(1).getAsDouble();
            if (!Double.isFinite(x) || !Double.isFinite(z)) continue;
            double[] pl = place(p, x, z, planet);
            pts.add(pl);
            coords.add(coord(pl, x, z, planet));
        }
        if (pts.size() < 2) return;
        float w = Math.max(1.6f, p.w / 1100f);
        polyline(p, pts, w + 2.2f, 0xbb000000, segs);
        // dashes: every other stretch of ~4 line widths along the path in output pixels
        List<double[]> dash = new ArrayList<>();
        double run = 0, len = w * 5;
        boolean on = true;
        double[] prev = null;
        for (double[] q : pts) {
            double[] s = p.fwd(q[0], q[1]);
            if (s != null && prev != null && Math.hypot(s[0] - prev[0], s[1] - prev[1]) < Math.max(p.w, p.h) * 0.25) {
                double d = Math.hypot(s[0] - prev[0], s[1] - prev[1]), t0 = 0;
                while (run + (d - t0) >= len) {
                    double t1 = t0 + (len - run);
                    if (on) segs.add(new Seg((float) (prev[0] + (s[0] - prev[0]) * t0 / d), (float) (prev[1] + (s[1] - prev[1]) * t0 / d),
                            (float) (prev[0] + (s[0] - prev[0]) * t1 / d), (float) (prev[1] + (s[1] - prev[1]) * t1 / d), w, 0xfffbbf24));
                    on = !on;
                    run = 0;
                    t0 = t1;
                }
                if (on && d > t0) segs.add(new Seg((float) (prev[0] + (s[0] - prev[0]) * t0 / d), (float) (prev[1] + (s[1] - prev[1]) * t0 / d),
                        (float) s[0], (float) s[1], w, 0xfffbbf24));
                run += d - t0;
            }
            prev = s;
        }
        if (r.has("corners") && r.get("corners").isJsonArray()) for (JsonElement e : r.getAsJsonArray("corners")) {
            if (!e.isJsonArray()) continue;
            double[] pl = place(p, e.getAsJsonArray().get(0).getAsDouble(), e.getAsJsonArray().get(1).getAsDouble(), planet);
            double[] s = p.fwd(pl[0], pl[1]);
            if (s == null) continue;
            float rr = w * 1.6f;
            for (float[] d : new float[][]{{-rr, 0, rr, 0}, {0, -rr, 0, rr}}) {
                segs.add(new Seg((float) s[0] + d[0], (float) s[1] + d[1], (float) s[0] + d[2], (float) s[1] + d[3], w * 2.4f, 0xff111111));
                segs.add(new Seg((float) s[0] + d[0] * 0.6f, (float) s[1] + d[1] * 0.6f, (float) s[0] + d[2] * 0.6f, (float) s[1] + d[3] * 0.6f, w * 1.4f, 0xffffffff));
            }
        }
        boolean closed = r.has("closed") && r.get("closed").getAsBoolean();
        double lenM = d(r, "length_m", Double.NaN);
        if (Double.isFinite(lenM)) {   // the total by the path's last corner (its first, closed)
            double[] last = pts.get(closed ? 0 : pts.size() - 1), s = p.fwd(last[0], last[1]);
            double area = d(r, "area_m2", Double.NaN);
            String t = (closed && Double.isFinite(area) ? areaText(area) + " \u00b7 " : "") + "\u03a3 " + lengthText(lenM);
            if (s != null) job.labels.add(new Label((float) s[0], (float) s[1] + w * 7, t, Math.max(11f, p.w / 150f), 0xff1a1205, 0xeefbbf24, 100, true, 0));
        }
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("kind", "ruler");
        props.put("length_m", d(r, "length_m", Double.NaN));
        if (closed) {
            props.put("area_m2", d(r, "area_m2", Double.NaN));
            props.put("perimeter_m", d(r, "perimeter_m", Double.NaN));
        }
        props.put("distances", planet ? "great circle on the planet's sphere" : "plane, metres per block");
        props.put("text", s(r, "text", ""));
        Map<String, Object> geom = new LinkedHashMap<>();
        geom.put("type", closed ? "Polygon" : "LineString");
        geom.put("coordinates", closed ? List.of(coords) : coords);
        features.add(feature(geom, props));
        String text = s(r, "text", "");
        if (!text.isEmpty()) job.text("ruler.txt", text.length() > 200_000 ? text.substring(0, 200_000) : text);
    }

    /** A latitude and longitude in the projection's coordinates (on the block plane: the copy nearest the box). */
    static double[] geoAt(Proj p, double lat, double lon) {
        if (p.geo) return new double[]{lat, lon};
        double[] ij = ExplorerRaster.nativeOfGeo(lat, lon);
        if (p instanceof Plane pl) {
            double per = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodNative(), cj = (pl.j0 + pl.j1) / 2;
            ij[1] += Math.round((cj - ij[1]) / per) * per;
        }
        return ij;
    }

    /**
     * The planet's named features: the river network as the page draws it (when its layer is on), and in the GeoJSON
     * and features.json every kind the page shows or the names were asked for. The names and symbols themselves are
     * lettered by {@link ExplorerGeoLabels}. Returns the features (null: none asked for or not a planet).
     */
    private static ExplorerFeatures.Features mapFeatures(Job job, Proj p, List<Seg> segs, List<Map<String, Object>> features,
                                                         ExplorerRivers.Picture rivers, float riverMin, double riverKm) throws IOException {
        JsonObject v = job.vectors;
        java.util.Set<String> on = new java.util.HashSet<>();
        if (v.has("features") && v.get("features").isJsonArray())
            for (JsonElement e : v.getAsJsonArray("features")) if (e.isJsonPrimitive()) on.add(e.getAsString());
        java.util.Set<String> geo = job.geo;
        if (on.isEmpty() && geo.isEmpty()) return null;
        ExplorerFeatures.Features f = ExplorerFeatures.get();
        if (f == null) return null;
        Map<String, String> names = ExplorerNames.all(ExplorerServer.gameServer());
        float u = Math.max(1f, p.w / 2048f);
        // the planet grid's rivers are an estimate: dashed, and only where the world's own are not known
        if (on.contains("streams")) for (int s = 0; s < f.streams.size(); s++) {
            float[] a = f.streams.get(s), q = f.streamQ.get(s);
            float most = 0;
            for (float y : q) most = Math.max(most, y);
            double w = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.width(most);
            if (w < riverMin) continue;
            List<double[]> pts = new ArrayList<>();
            for (int i = 1; i + 1 < a.length; i += 2) {
                double[] ij = ExplorerRaster.nativeOfGeo(a[i], a[i + 1]);
                if (rivers != null && rivers.knows(ij[0], ij[1])) {
                    dashed(p, pts, (float) (u * 0.7 * ExplorerRivers.line(w, riverKm)), 0xa04a8cd7, 5 * u, segs);
                    pts.clear();
                } else pts.add(geoAt(p, a[i], a[i + 1]));
            }
            dashed(p, pts, (float) (u * 0.7 * ExplorerRivers.line(w, riverKm)), 0xa04a8cd7, 5 * u, segs);
        }
        List<Object[]> pts = new ArrayList<>();   // kind, name, id, place, extra properties
        if (on.contains("landmasses") || geo.contains("landmasses")) for (ExplorerFeatures.Landmass l : f.landmasses) {
            if (l.areaKm2 < 2000) continue;
            pts.add(new Object[]{"landmass_peak", names.getOrDefault(l.fid, ExplorerFeatures.generated(l)), l.fid, l.peak,
                    Map.of("landmass", l.continent ? "continent" : "island", "area_km2", Math.round(l.areaKm2))});
        }
        if (on.contains("summits") || geo.contains("peaks")) for (ExplorerFeatures.Summit s : f.summits)
            pts.add(new Object[]{"summit", names.getOrDefault(s.fid, ExplorerFeatures.generated(s)), s.fid, s.at, Map.of("prominence", Math.round(s.prominence))});
        if (on.contains("ocean_basins") || geo.contains("oceans")) for (ExplorerFeatures.Basin b : f.basins) {
            if (b.areaKm2 < 50_000) continue;
            pts.add(new Object[]{"basin_deepest", names.getOrDefault(b.fid, ExplorerFeatures.generated(b)), b.fid, b.deepest, Map.of("area_km2", Math.round(b.areaKm2))});
        }
        if (on.contains("ocean_basins") || geo.contains("oceans") || geo.contains("gulfs")) for (ExplorerFeatures.Gulf g : f.gulfs)
            pts.add(new Object[]{g.type, names.getOrDefault(g.fid, ExplorerFeatures.generated(g)), g.fid, g.at,
                    Map.of("area_km2", Math.round(g.areaKm2), "mouth_km", Math.round(g.mouthKm))});
        if (on.contains("streams") || geo.contains("lakes")) for (ExplorerFeatures.Lake l : f.lakes)
            pts.add(new Object[]{"lake", names.getOrDefault(l.fid, ExplorerFeatures.generated(l)), l.fid, l.at,
                    Map.of("area_km2", Math.round(l.areaKm2), "level_m", Math.round(l.levelM), "closed", l.closed, "source", "planet grid")});
        if (on.contains("watersheds")) for (ExplorerFeatures.Watershed ws : f.watersheds)
            pts.add(new Object[]{ws.endorheic ? "endorheic_sink" : "watershed_outlet", names.getOrDefault(ws.fid, ExplorerFeatures.generated(ws)), ws.fid, ws.outlet, Map.of()});
        if (on.contains("hazards") || geo.contains("volcanoes")) for (ExplorerFeatures.Volcano vo : f.volcanoes)
            pts.add(new Object[]{"volcano_" + vo.kind, names.getOrDefault(vo.fid, ExplorerFeatures.generated(vo)), vo.fid, vo.at, Map.of()});
        for (Object[] o : pts) {
            ExplorerFeatures.Place pl = (ExplorerFeatures.Place) o[3];
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("kind", o[0]);
            props.put("name", o[1]);
            props.put("id", o[2]);
            props.put("elev", Math.round(pl.elev()));
            @SuppressWarnings("unchecked") Map<String, Object> extra = (Map<String, Object>) o[4];
            props.putAll(extra);
            Map<String, Object> geom = new LinkedHashMap<>();
            geom.put("type", "Point");
            geom.put("coordinates", List.of(Math.round(pl.lon() * 1e4) / 1e4, Math.round(pl.lat() * 1e4) / 1e4));
            features.add(feature(geom, props));
        }
        if (on.contains("streams") || geo.contains("rivers")) for (ExplorerFeatures.River r : f.rivers) {
            double[] mid = ExplorerRaster.nativeOfGeo(r.path[r.path.length / 4 * 2], r.path[r.path.length / 4 * 2 + 1]);
            if (rivers != null && rivers.knows(mid[0], mid[1])) continue;   // the world's own rivers are written instead
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("kind", "river");
            props.put("name", names.getOrDefault(r.fid, ExplorerFeatures.generated(r)));
            props.put("id", r.fid);
            props.put("length_km", Math.round(r.lengthKm));
            props.put("discharge_m3s", Math.round(r.dischargeM3s));
            props.put("width_m", Math.round(com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.width((float) r.dischargeM3s)));
            props.put("strahler", r.order);
            props.put("source", "planet grid (estimate)");
            features.add(feature(line(r.path), props));
        }
        if (on.contains("summits") || geo.contains("ranges")) for (ExplorerFeatures.Range r : f.ranges) {
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("kind", "mountain_range");
            props.put("name", names.getOrDefault(r.fid, ExplorerFeatures.generated(r)));
            props.put("id", r.fid);
            props.put("type", r.type);
            props.put("area_km2", Math.round(r.areaKm2));
            props.put("length_km", Math.round(r.lengthKm));
            props.put("highest_m", Math.round(r.top.elev()));
            props.put("geometry_is", "the range's spine (axis)");
            features.add(feature(line(r.spine), props));
        }
        job.text("features.json", GSON.toJson(ExplorerFeatures.json(f, names, false)));
        return f;
    }

    /** The smallest river (m wide) an export shows: the page's choice, or what suits the picture's scale. */
    private static float riverMin(Job job, double kmPx) {
        JsonElement e = job.vectors.get("river_min");
        if (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) return Math.max(0, Math.min(100_000, e.getAsFloat()));
        return ExplorerRivers.suits(kmPx);
    }

    /** The world's own rivers: their lines (when asked for) and, named, in the GeoJSON with their true sizes. */
    private static void worldRivers(Job job, Proj p, ExplorerRivers.Picture rivers, List<Seg> segs, List<Map<String, Object>> features,
                                    boolean lines, double kmPx, float u, boolean planet) {
        double sc = WorldScaleManager.getCurrentScale();
        // the detail tiles show the rivers themselves: over them the network's lines are only a rough course
        int argb = job.detail == ExplorerRaster.Detail.NATIVE ? 0x592f7fd6 : 0xff2f7fd6;
        if (lines) for (double[] b : rivers.bends) {
            double[] s = p.fwd2(place(p, b[2] * sc, b[1] * sc, planet)), e = p.fwd2(place(p, b[6] * sc, b[5] * sc, planet));
            if (s == null || e == null) continue;
            double len = Math.hypot(e[0] - s[0], e[1] - s[1]);
            if (len > Math.max(p.w, p.h) * 0.25) continue;   // over the seam of a flat map
            int n = (int) Math.max(1, Math.min(12, len / (2 * u)));
            float w = (float) (u * ExplorerRivers.line(b[0], kmPx));
            for (int k = 1; k <= n; k++) {
                double t = k / (double) n, i = (1 - t) * (1 - t) * b[1] + 2 * t * (1 - t) * b[3] + t * t * b[5],
                        j = (1 - t) * (1 - t) * b[2] + 2 * t * (1 - t) * b[4] + t * t * b[6];
                double[] q = p.fwd2(place(p, j * sc, i * sc, planet));
                if (q == null) break;
                segs.add(new Seg((float) s[0], (float) s[1], (float) q[0], (float) q[1], w, argb));
                s = q;
            }
        }
        for (Object o : rivers.rivers) {
            Map<?, ?> r = (Map<?, ?>) o;
            List<?> pts = (List<?>) r.get("points");
            if (pts.size() < 2) continue;
            List<Object> c = new ArrayList<>();
            for (Object v : pts) {
                if (((List<?>) v).size() > 3 && ((List<?>) v).get(3).equals(2)) continue;   // the ground there has it not
                double x = ((Number) ((List<?>) v).get(0)).doubleValue(), z = ((Number) ((List<?>) v).get(1)).doubleValue();
                double[] on = planet ? WorldPlanet.canonical(x, z) : null;   // longitude and latitude on a planet, as its other features
                c.add(on == null ? List.of(x, z) : List.of(Math.round(WorldPlanet.longitudeDeg(on[0]) * 1e5) / 1e5, Math.round(WorldPlanet.latitudeDeg(on[1]) * 1e5) / 1e5));
            }
            if (c.size() < 2) continue;
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("kind", "river");
            props.put("name", r.get("name"));
            props.put("id", r.get("id"));
            props.put("length_km", r.get("km"));
            props.put("length_complete", r.get("whole"));
            props.put("discharge_m3s", r.get("q"));
            props.put("width_m", r.get("w"));
            props.put("width_blocks", Math.round(((Number) r.get("w")).doubleValue() / ExplorerRaster.M_PER_NATIVE * sc));
            props.put("depth_m", r.get("d"));
            props.put("strahler", r.get("order"));
            props.put("source", "world drainage network");
            Map<String, Object> geom = new LinkedHashMap<>();
            geom.put("type", "LineString");
            geom.put("coordinates", c);
            features.add(feature(geom, props));
        }
    }

    /** Halfway between a colour and the paper's. */
    private static int pale(int argb) {
        int c = 0xff000000;
        for (int k = 0; k < 24; k += 8) c |= ((argb >> k & 255) + (0xfffaee >> k & 255)) / 2 << k;
        return c;
    }

    private static boolean on(Job job, String what) {
        JsonElement e = job.vectors.get(what);
        return e != null && e.isJsonPrimitive() && e.getAsBoolean();
    }

    /** The sign of a light as sea charts have it, a dot with a violet flare, or of a monastery, a house with a tower in its precinct; paler while the ground there is not known. */
    private static void sign(boolean light, boolean ruin, boolean sure, float X, float Y, float u, List<Seg> segs) {
        if (light) {
            int c = sure ? 0xffb3258e : pale(0xffb3258e);
            for (int pass = 0; pass < 2; pass++) for (int i = 0; i <= 6; i++) {
                float t = 2.5f + 1.15f * i, w = 1.6f + 0.62f * i;
                segs.add(new Seg(X + u * t, Y + u * t, X + u * (t + 0.9f), Y + u * (t + 0.9f), u * (pass == 0 ? w + 1.8f : w), pass == 0 ? 0xfffff6fc : c));
            }
            segs.add(new Seg(X, Y, X, Y, 7.4f * u, 0xff2b0c22));
            segs.add(new Seg(X, Y, X, Y, 4.8f * u, 0xffffffff));
            return;
        }
        int wall = ruin ? 0xff707070 : 0xff264880, ink = ruin ? 0xff5c5c5c : 0xff1a325e, paper = 0xfff0ecde;
        if (!sure) { wall = pale(wall); ink = pale(ink); }
        segs.add(new Seg(X - 1.4f * u, Y, X + 1.4f * u, Y, 10 * u, paper));
        float a = 5.6f * u;
        for (int k = 0; k < 4; k++) {   // a pale edge round it
            float x = k == 0 ? -a : k == 1 ? a : 0, y = k == 2 ? -a : k == 3 ? a : 0, dx = x == 0 ? a : 0, dy = x == 0 ? 0 : a;
            segs.add(new Seg(X + x - dx, Y + y - dy, X + x + dx, Y + y + dy, 3.8f * u, 0xfffffaee));
        }
        for (int k = 0; k < 4; k++) {   // the edge of its precinct, thin; that of a ruin has gaps
            float dx = k == 0 ? 1 : k == 2 ? -1 : 0, dy = k == 1 ? 1 : k == 3 ? -1 : 0, x = X + dy * a, y = Y - dx * a;
            if (!ruin) segs.add(new Seg(x - dx * a, y - dy * a, x + dx * a, y + dy * a, 0.95f * u, wall));
            else for (int j = -1; j < 2; j += 2) segs.add(new Seg(x + j * dx * a, y + j * dy * a, x + j * dx * 0.35f * a, y + j * dy * 0.35f * a, 0.95f * u, wall));
        }
        segs.add(new Seg(X - 2.7f * u, Y - 1 * u, X - 2.7f * u, Y + 2.3f * u, 2.4f * u, ink));   // the tower with its point, and the house beside it
        segs.add(new Seg(X - 2.7f * u, Y - 4 * u, X - 2.7f * u, Y - 2 * u, 1.1f * u, ink));
        segs.add(new Seg(X - 1.7f * u, Y + 2 * u, X + 2.3f * u, Y + 2 * u, 2.8f * u, ink));
        segs.add(new Seg(X + 1.1f * u, Y - 0.7f * u, X - 1.2f * u, Y + 1 * u, 1.3f * u, ink));
        segs.add(new Seg(X + 1.1f * u, Y - 0.7f * u, X + 3.3f * u, Y + 1 * u, 1.3f * u, ink));
        segs.add(new Seg(X + 1.1f * u, Y + 0.5f * u, X + 1.2f * u, Y + 0.6f * u, 1.8f * u, ink));
    }

    /** The sign of a castle: a tower with battlements and a gate, its head broken off for a ruin, with a dark flag where pillagers hold it; paler while the ground there is not known. */
    private static void keep(String kind, boolean ruin, boolean pillagers, boolean sure, float X, float Y, float u, List<Seg> segs) {
        u *= switch (kind) {
            case "watch tower" -> 0.82f;
            case "small castle" -> 0.95f;
            case "large castle" -> 1.24f;
            default -> 1.08f;
        };
        int ink = ruin ? 0xff5c5c5c : pillagers ? 0xff15181f : 0xff4a2c17;
        if (!sure) ink = pale(ink);
        for (int pass = 0; pass < 2; pass++) {   // a pale edge first
            float e = pass == 0 ? 2.8f * u : 0;
            int c = pass == 0 ? 0xfffffaee : ink;
            segs.add(new Seg(X - 3.1f * u, Y, X - 3.1f * u, Y + 5.6f * u, 2.9f * u + e, c));   // the walls beside the gate, and what is above it
            segs.add(new Seg(X + 3.1f * u, Y + (ruin ? 3 : 0) * u, X + 3.1f * u, Y + 5.6f * u, 2.9f * u + e, c));
            segs.add(new Seg(X - 2.8f * u, Y + 0.2f * u, X + (ruin ? 1 : 2.8f) * u, Y + 0.2f * u, 3.4f * u + e, c));
            segs.add(new Seg(X - 4.3f * u, Y - 3 * u, X + (ruin ? -2.6f : 4.3f) * u, Y - 3 * u, 3.4f * u + e, c));
            for (int k = -1; k <= (ruin ? -1 : 1); k++) segs.add(new Seg(X + 4.65f * k * u, Y - 5.5f * u, X + 4.65f * k * u, Y - 4 * u, 2.3f * u + e, c));   // battlements
            if (!pillagers || ruin) continue;
            segs.add(new Seg(X, Y - 12 * u, X, Y - 5 * u, 1 * u + e, c));
            for (int k = 0; k < 5; k++) segs.add(new Seg(X + (0.6f + 1.1f * k) * u, Y - 10.3f * u, X + (1.5f + 1.1f * k) * u, Y - 10.3f * u, (4.2f - 0.8f * k) * u + e, c));
        }
    }

    /**
     * The settlements and roads of the picture and, where the page shows them, lights, monasteries and castles: drawn as on the page,
     * their names among those to place, and all in the GeoJSON (a point per settlement, light, monastery and castle, a line per road). {@code kmPx}: km per pixel of type.
     */
    private static void villages(Job job, Proj p, List<Seg> segs, List<Map<String, Object>> features, List<ExplorerGeoLabels.Cand> names,
                                 double kmPx, float u, boolean planet) throws InterruptedException {
        JsonElement e = job.vectors.get("village_min");
        int min = kmPx > 4 ? 30 : kmPx > 2.5 ? 20 : kmPx > 1.2 ? 8 : 0;
        if (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) min = Math.max(0, Math.min(1000, e.getAsInt()));
        job.message = "Reading the settlements";
        ExplorerSettlements.Picture v = ExplorerSettlements.picture(job.box, min, kmPx <= 4, kmPx <= 4 && (on(job, "village_lights") || on(job, "village_monasteries") || on(job, "village_castles")), job.eyes, () -> job.cancelled);
        if (job.cancelled) throw new InterruptedException();
        if (v == null) {
            job.villageNote = "left out: the picture is too large for them (choose a smaller part of the world).";
            return;
        }
        double sc = WorldScaleManager.getCurrentScale(), per = planet ? WorldPlanet.periodBlocks() : 0;
        // on a block map the copy round the planet that is on the picture
        double mid = p instanceof Plane pl && planet ? (pl.j0 + pl.j1) / 2 * sc : Double.NaN;
        java.util.function.DoubleUnaryOperator shift = x -> Double.isNaN(mid) ? 0 : Math.rint((mid - x) / per) * per;
        int dark = 0xcc26180a, places = 0, roads = 0;
        for (int pass = 0; pass < 2; pass++) for (com.github.xandergos.terraindiffusionmc.village.RoadNetwork.Link l : v.roads()) {
            String rank = ExplorerSettlements.rank(l);
            boolean path = "path".equals(rank), road = "road".equals(rank);
            double off = shift.applyAsDouble(l.xs[0]);
            List<double[]> pts = new ArrayList<>();
            boolean in = false;
            for (int i = 0; i < l.xs.length; i++) {
                double[] q = place(p, l.xs[i] + off, l.zs[i], planet), s = p.fwd(q[0], q[1]);
                pts.add(q);
                in |= s != null && s[0] >= 0 && s[1] >= 0 && s[0] <= p.w && s[1] <= p.h;
            }
            if (!in) continue;
            if (!(path && kmPx > 0.7 || road && kmPx > 1.6)) {
                float w = (float) (u * Math.max(l.width / (kmPx * 1000 / ExplorerRaster.M_PER_NATIVE * sc), path ? 1.2 : road ? 1.5 : "highway".equals(rank) ? 3.6 : 2.4));
                if (path) dashed(p, pts, pass == 0 ? w + 2 * u : w + 0.5f * u, pass == 0 ? dark : 0xfffdf6e3, 2.2f * u, segs);
                else polyline(p, pts, pass == 0 ? w + 1.8f * u : w, pass == 0 ? dark : road ? 0xfffdf6e3 : 0xffffdf8e, segs);
            }
            if (pass > 0) continue;
            roads++;
            List<Object> c = new ArrayList<>();
            for (int i = 0; i < l.xs.length; i++) c.add(coord(pts.get(i), Math.round(l.xs[i]), Math.round(l.zs[i]), planet, p));
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("kind", "road");
            props.put("rank", rank);
            props.put("width_blocks", l.width);
            props.put("length_blocks", ExplorerSettlements.length(l));
            props.put("length_km", Math.round(ExplorerSettlements.length(l) / sc * ExplorerRaster.M_PER_NATIVE / 100) / 10.0);
            props.put("from", ExplorerSettlements.id(l.a));
            props.put("to", ExplorerSettlements.end(l));
            props.put("course", "rough: the road itself bends round the ground");
            Map<String, Object> geom = new LinkedHashMap<>();
            geom.put("type", "LineString");
            geom.put("coordinates", c);
            features.add(feature(geom, props));
        }
        List<com.github.xandergos.terraindiffusionmc.village.SettlementIndex.Settlement> byList = new ArrayList<>(v.places());
        byList.sort(java.util.Comparator.comparingInt(ExplorerSettlements::buildings));   // the large ones on top
        int from = kmPx > 2.5 ? 30 : kmPx > 1.2 ? 20 : kmPx > 0.5 ? 8 : 0;
        for (com.github.xandergos.terraindiffusionmc.village.SettlementIndex.Settlement st : byList) {
            Map<String, Object> m = ExplorerSettlements.json(st);
            double x = ((Number) m.get("x")).doubleValue(), z = ((Number) m.get("z")).doubleValue();
            int n = ((Number) m.get("buildings")).intValue();
            double[] q = place(p, x + shift.applyAsDouble(x), z, planet), s = p.fwd(q[0], q[1]);
            if (s == null || s[0] < 0 || s[1] < 0 || s[0] > p.w || s[1] > p.h) continue;
            places++;
            float r = u * (n >= ExplorerSettlements.TOWN ? 6.4f : n >= ExplorerSettlements.LARGE ? 5.4f : n >= ExplorerSettlements.VILLAGE ? 4f : 2.6f),
                    X = (float) s[0], Y = (float) s[1];
            int fill = n >= ExplorerSettlements.TOWN ? 0xffd9482b : n >= ExplorerSettlements.LARGE ? 0xffef8a3c : n >= ExplorerSettlements.VILLAGE ? 0xfff6c667 : 0xfff4ecd8;
            boolean sure = !"possible".equals(m.get("state"));   // paler: the ground there is not known yet
            segs.add(new Seg(X, Y, X, Y, 2 * r + (sure ? 2.8f : 2.2f) * u, sure ? 0xff26180a : 0xff857a68));   // a line without length: a disc
            segs.add(new Seg(X, Y, X, Y, 2 * r, sure ? fill : pale(fill)));
            if ("built".equals(m.get("state")) && r > 3 * u) segs.add(new Seg(X, Y, X, Y, 0.68f * r, 0xff26180a));
            if (m.get("name") instanceof String name && n >= from) {
                ExplorerGeoLabels.Cand c = new ExplorerGeoLabels.Cand();
                c.text = name; c.size = u * (n >= 30 ? 13 : n >= 20 ? 12 : n >= 8 ? 11 : 10); c.bold = n >= 20;
                c.fill = 0xfffff6e4; c.halo = 0xd21e1206; c.x = X + r + 3 * u; c.y = Y; c.anchor = 1; c.prio = 560 + 4 * n; c.category = "villages";
                names.add(c);
            }
            Map<String, Object> props = new LinkedHashMap<>(m);
            props.keySet().removeAll(List.of("x", "z", "at", "kind", "core", "radius", "about", "version"));
            props.put("kind", "settlement");
            props.put("size", m.get("kind"));
            props.put("radius_blocks", m.get("radius"));
            if (m.containsKey("about")) props.put("within_blocks", m.get("about"));   // it stands somewhere inside
            props.put("x", Math.round(x));
            props.put("z", Math.round(z));
            Map<String, Object> geom = new LinkedHashMap<>();
            geom.put("type", "Point");
            geom.put("coordinates", coord(q, x, z, planet, p));
            features.add(feature(geom, props));
        }
        int lights = 0, houses = 0, castles = 0;
        for (Map<String, Object> m : v.sights()) {   // few, so on top
            boolean light = "light".equals(m.get("what")), castle = "castle".equals(m.get("what")), ruin = m.containsKey("ruin"), sure = !"possible".equals(m.get("state"));
            if (!on(job, light ? "village_lights" : castle ? "village_castles" : "village_monasteries")) continue;
            double x = ((Number) m.get("x")).doubleValue(), z = ((Number) m.get("z")).doubleValue();
            double[] q = place(p, x + shift.applyAsDouble(x), z, planet), s = p.fwd(q[0], q[1]);
            if (s == null || s[0] < 0 || s[1] < 0 || s[0] > p.w || s[1] > p.h) continue;
            if (light) lights++;
            else if (castle) castles++;
            else houses++;
            float size = u * (kmPx > 1.2 ? 0.7f : 0.95f);
            if (castle) keep((String) m.get("kind"), ruin, m.containsKey("pillagers"), sure, (float) s[0], (float) s[1], size, segs);
            else sign(light, ruin, sure, (float) s[0], (float) s[1], size, segs);
            Map<String, Object> props = new LinkedHashMap<>(m);
            props.keySet().removeAll(List.of("x", "z", "what", "kind", "radius", "about", "near"));
            props.put("kind", m.get("what"));
            props.put("type", m.get("kind"));
            if (m.containsKey("radius")) props.put("radius_blocks", m.get("radius"));
            if (m.containsKey("about")) props.put("within_blocks", m.get("about"));
            if (m.get("near") instanceof Map<?, ?> near) props.put("near", near.get("id"));
            props.put("x", Math.round(x));
            props.put("z", Math.round(z));
            Map<String, Object> geom = new LinkedHashMap<>();
            geom.put("type", "Point");
            geom.put("coordinates", coord(q, x, z, planet, p));
            features.add(feature(geom, props));
        }
        String also = (on(job, "village_lights") ? ", " + lights + (lights == 1 ? " light" : " lights") + " on headlands" : "")
                + (on(job, "village_monasteries") ? ", " + houses + (houses == 1 ? " monastery" : " monasteries") : "")
                + (on(job, "village_castles") ? ", " + castles + (castles == 1 ? " castle or watch tower" : " castles and watch towers") : "");
        if (!job.eyes.all()) {
            job.villageNote = places + (places == 1 ? " settlement" : " settlements") + (min > 0 ? " of " + min + " buildings or more" : "") + " and " + roads + " roads" + also + ": this world shows only those the player has discovered."
                    + (job.eyes.why() != null ? " " + job.eyes.why() : v.open() > 0 ? " NOT COMPLETE: the roads of " + v.open() + " settlements are not worked out yet. Look at them on the map with the layer on, then export again." : "");
            if (job.eyes.why() != null) job.lacks = "Villages: " + job.eyes.why();
            else if (v.open() > 0) job.lacks = "Villages: some of their roads are not worked out yet and are missing. Look at the area on the map with the layer on, then export again.";
            return;
        }
        if (v.dark() > 0 && v.open() == 0) also += " (NOT COMPLETE: lights, monasteries and castles of " + v.dark() + " of the " + v.squares() + " areas are not worked out yet)";
        if (v.dark() > 0 && v.open() == 0) job.lacks = "Lights, monasteries and castles: " + v.dark() + " of the " + v.squares() + " areas in the picture are not worked out yet."
                + " Look at the area on the map with the layer on, then export again.";
        if (v.open() > 0) job.lacks = "Villages: " + v.open() + " of the " + v.squares() + " areas in the picture are not surveyed yet, so villages or roads are missing there."
                + " Look at the area on the map with the layer on, then export again.";
        job.villageNote = (v.open() > 0 ? "NOT COMPLETE: " + v.open() + " of the " + v.squares() + " areas in the picture are not surveyed yet, so their villages or roads are missing."
                + " Look at them on the map with the layer on, then export again. " : "") + places + (places == 1 ? " settlement" : " settlements") + (min > 0 ? " of " + min + " buildings or more" : "") + " and " + roads + " roads" + also + ", from the world's list. \"possible\": the"
                + " land there is not made yet; it decides the exact spot, or that nothing stands there. \"certain\": it stands there; the number of buildings is about right until it is \"built\", so a large village can still become a town. Roads show the rough course.";
    }

    /** Longitude and latitude on a planet whatever the projection, else blocks. */
    private static List<Object> coord(double[] pl, double x, double z, boolean planet, Proj p) {
        if (!planet || p.geo) return coord(pl, x, z, planet);
        double[] c = WorldPlanet.canonical(x, z);
        return List.of(Math.round(WorldPlanet.longitudeDeg(c[0]) * 1e5) / 1e5, Math.round(WorldPlanet.latitudeDeg(c[1]) * 1e5) / 1e5);
    }

    /** A dashed line, dash and gap dash pixels long. */
    private static void dashed(Proj p, List<double[]> pts, float width, int argb, float dash, List<Seg> out) {
        double[] prev = null;
        double at = 0;
        for (double[] q : pts) {
            double[] s = p.fwd(q[0], q[1]);
            if (s != null && prev != null) {
                double len = Math.hypot(s[0] - prev[0], s[1] - prev[1]);
                if (len < Math.max(p.w, p.h) * 0.25) for (double t = 0; t < len; ) {
                    double in = at % (2 * dash), step = Math.min(len - t, in < dash ? dash - in : 2 * dash - in) + 1e-6;
                    if (in < dash) out.add(new Seg((float) (prev[0] + (s[0] - prev[0]) * t / len), (float) (prev[1] + (s[1] - prev[1]) * t / len),
                            (float) (prev[0] + (s[0] - prev[0]) * Math.min(1, (t + step) / len)), (float) (prev[1] + (s[1] - prev[1]) * Math.min(1, (t + step) / len)), width, argb));
                    t += step;
                    at += step;
                }
            }
            prev = s;
        }
    }

    /** A GeoJSON LineString of lat, lon pairs. */
    private static Map<String, Object> line(float[] latLon) {
        List<Object> c = new ArrayList<>();
        for (int i = 0; i + 1 < latLon.length; i += 2) c.add(List.of(Math.round(latLon[i + 1] * 1e3) / 1e3, Math.round(latLon[i] * 1e3) / 1e3));
        Map<String, Object> geom = new LinkedHashMap<>();
        geom.put("type", "LineString");
        geom.put("coordinates", c);
        return geom;
    }

    private static Map<String, Object> feature(Map<String, Object> geom, Map<String, Object> props) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("type", "Feature");
        f.put("geometry", geom);
        f.put("properties", props);
        return f;
    }

    private static int parseColour(String c) {
        if (c != null && c.matches("#[0-9a-fA-F]{6}")) return Integer.parseInt(c.substring(1), 16);
        return 0xffffff;
    }

    /** Wind arrows now, every ~40 output pixels, pointing downwind; also as GeoJSON points. */
    private static void windArrows(Proj p, ExplorerRaster.WeatherGrid wg, List<Seg> segs, List<Map<String, Object>> features, boolean planet) {
        int step = Math.max(28, Math.min(64, p.w / 48));
        double[] ll = new double[2];
        int sc = WorldScaleManager.getCurrentScale();
        float lw = Math.max(1.4f, step / 26f);
        for (int y = step / 2; y < p.h; y += step)
            for (int x = step / 2; x < p.w; x += step) {
                if (!p.inv(x + 0.5, y + 0.5, ll)) continue;
                double i, j, lat = Double.NaN, lon = Double.NaN;
                if (p.geo) {
                    lat = ll[0];
                    lon = ll[1];
                    double[] ij = ExplorerRaster.nativeOfGeo(lat, lon);
                    i = ij[0];
                    j = ij[1];
                } else {
                    i = ll[0];
                    j = ll[1];
                }
                float[] w = wg.point(i, j, lat, lon);
                if (w == null || !Float.isFinite(w[1]) || !Float.isFinite(w[2])) continue;
                double u = w[1], v = w[2], sp = Math.hypot(u, v);
                if (sp < 0.3) continue;
                double[] a, b;
                if (p.geo) {
                    double k = 0.05;   // degrees per m/s, only for the direction
                    a = p.fwd(lat, lon);
                    b = p.fwd(lat - v * k, lon + u * k / Math.max(0.1, Math.cos(lat * D2R)));
                } else {
                    a = p.fwd(i, j);
                    b = p.fwd(i + v * 0.5, j + u * 0.5);
                }
                if (a == null || b == null) continue;
                double dx = b[0] - a[0], dy = b[1] - a[1], dl = Math.hypot(dx, dy);
                if (dl < 1e-9) continue;
                dx /= dl;
                dy /= dl;
                double len = Math.max(step * 0.25, Math.min(step * 0.85, sp * step / 22));
                float x0 = (float) (x - dx * len / 2), y0 = (float) (y - dy * len / 2), x1 = (float) (x + dx * len / 2), y1 = (float) (y + dy * len / 2);
                float hx = (float) (dx * lw * 4), hy = (float) (dy * lw * 4), px = (float) (-dy * lw * 2.6), py = (float) (dx * lw * 2.6);
                int col = 0xff000000 | ExplorerPaint.WIND.at(sp);
                for (int pass = 0; pass < 2; pass++) {
                    float wd = pass == 0 ? lw * 2.6f : lw;
                    int c = pass == 0 ? 0xb0000000 : col;
                    segs.add(new Seg(x0, y0, x1, y1, wd, c));
                    segs.add(new Seg(x1, y1, x1 - hx + px, y1 - hy + py, wd, c));
                    segs.add(new Seg(x1, y1, x1 - hx - px, y1 - hy - py, wd, c));
                }
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("kind", "wind");
                props.put("u_east_ms", Math.round(u * 10) / 10.0);
                props.put("v_south_ms", Math.round(v * 10) / 10.0);
                props.put("speed_ms", Math.round(sp * 10) / 10.0);
                Map<String, Object> geom = new LinkedHashMap<>();
                geom.put("type", "Point");
                geom.put("coordinates", planet && p.geo ? List.of(Math.round(lon * 1e4) / 1e4, Math.round(lat * 1e4) / 1e4)
                        : List.of(Math.round(j * sc), Math.round(i * sc)));
                features.add(feature(geom, props));
            }
    }

    // =========================================================================
    // World files and metadata
    // =========================================================================

    private static void worldFiles(Job job, List<String> layers, boolean composite, boolean labelled) throws IOException {
        String pgw;
        String prj = null;
        if (job.proj instanceof Equi e) {
            double a = e.span / e.w, ey = -(e.latN - e.latS) / e.h;
            pgw = String.format(java.util.Locale.ROOT, "%.12f%n0.0%n0.0%n%.12f%n%.12f%n%.12f%n", a, ey, e.lonA + a / 2, e.latN + ey / 2);
            double radius = WorldPlanet.periodMetres() / (2 * Math.PI);
            prj = String.format(java.util.Locale.ROOT, "GEOGCS[\"Terrain Diffusion planet (sphere)\",DATUM[\"D_Sphere\",SPHEROID[\"Sphere\",%.1f,0.0]],"
                    + "PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]]", radius);
        } else if (job.proj instanceof Plane pl) {
            int sc = WorldScaleManager.getCurrentScale();
            double a = (pl.j1 - pl.j0) * sc / pl.w, e = (pl.i1 - pl.i0) * sc / pl.h;
            // block coordinates, north up: X = x, Y = -z
            pgw = String.format(java.util.Locale.ROOT, "%.9f%n0.0%n0.0%n%.9f%n%.9f%n%.9f%n", a, -e, pl.j0 * sc + a / 2, -(pl.i0 * sc + e / 2));
        } else return;
        for (String id : layers) {
            job.text("layers/" + id + ".pgw", pgw);
            if (prj != null) job.text("layers/" + id + ".prj", prj);
            if (labelled) {
                job.text("labelled/" + id + ".pgw", pgw);
                if (prj != null) job.text("labelled/" + id + ".prj", prj);
            }
        }
        if (composite) {
            job.text("composite.pgw", pgw);
            if (prj != null) job.text("composite.prj", prj);
        }
    }

    private static Map<String, Object> metadata(Job job, List<String> render, long clock, double seconds) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("generator", "Terrain Diffusion explorer export");
        m.put("created", java.time.Instant.ofEpochMilli(job.created).toString());
        m.put("seed", Long.toUnsignedString(LocalTerrainProvider.getSeed()));
        m.put("scale", WorldScaleManager.getCurrentScale());
        m.put("world_key", ExplorerTiles.worldKey());
        m.put("planet", ExplorerPlanet.active() ? ExplorerPlanet.info() : null);
        Map<String, Object> pr = new LinkedHashMap<>();
        pr.put("name", job.proj.name());
        pr.put("width", job.width);
        pr.put("height", job.height);
        if (job.proj instanceof Equi e) {
            pr.put("bounds_deg", Map.of("west", e.lonA, "east", e.lonA + e.span, "north", e.latN, "south", e.latS));
            pr.put("world_file", "layers/<id>.pgw (+ .prj: geographic degrees on the planet's sphere)");
        } else if (job.proj instanceof Robinson r) {
            pr.put("central_meridian", r.lon0);
            pr.put("bounds_projection_units", List.of(r.u0, r.v0, r.u1, r.v1));
        } else if (job.proj instanceof Globe g) {
            pr.put("centre", Map.of("lat", g.lat0, "lon", g.lon0));
            pr.put("disc_radius_px", g.R);
        } else if (job.proj instanceof Laea l) {
            pr.put("centre", Map.of("lat", l.lat0, "lon", l.lon0));
            pr.put("px_per_unit", l.R);
            pr.put("units", "unit sphere: rho = 2 sin(c/2) at angular distance c from the centre");
        } else if (job.proj instanceof Polar p) {
            pr.put("pole", p.sg > 0 ? "north" : "south");
            pr.put("central_meridian", p.lon0);
            pr.put("reaches_latitude", p.sg > 0 ? -12 : 12);
        } else if (job.proj instanceof Plane pl) {
            int sc = WorldScaleManager.getCurrentScale();
            pr.put("bounds_blocks", Map.of("x0", pl.j0 * sc, "z0", pl.i0 * sc, "x1", pl.j1 * sc, "z1", pl.i1 * sc));
            pr.put("world_file", "layers/<id>.pgw in blocks: X = x, Y = -z (north up)");
        }
        m.put("projection", pr);
        m.put("detail", job.detailName());
        List<Map<String, Object>> ls = new ArrayList<>();
        for (String id : job.layers) {
            Map<String, Object> l = new LinkedHashMap<>();
            ExplorerLayers.Layer L = ExplorerLayers.get(id.equals("satellite_clear") ? "satellite" : id);
            l.put("id", id);
            l.put("name", id.equals("satellite_clear") ? "Satellite (cloud-free)" : id.equals("satellite") ? "Satellite (with clouds)" : L.name());
            l.put("file", "layers/" + id + ".png");
            l.put("legend", "legends/" + id + ".svg");
            ls.add(l);
        }
        m.put("layers", ls);
        List<Object> comp = new ArrayList<>();
        for (String[] c : job.composite) comp.add(List.of(c[0], Double.parseDouble(c[1])));
        m.put("composite", comp.isEmpty() ? null : Map.of("file", "composite.png", "layers_bottom_to_top", comp,
                "wind_arrows", job.arrows && render.contains("wind_now"), "graticule", job.graticule));
        Map<String, Object> opts = new LinkedHashMap<>();
        opts.put("season", job.options.seasonMode);
        opts.put("physical_land", job.options.physLand);
        opts.put("clouds", job.options.cloudStyle);
        opts.put("satellite_sun", job.options.satRealSun ? "real" : "north-west");
        opts.put("satellite_night", job.options.satNight);
        m.put("options", opts);
        Map<String, Object> wt = new LinkedHashMap<>(ExplorerWeather.status(job.clock));
        wt.put("clock_used", clock);
        m.put("game_time", wt);
        Map<String, Object> lb = new LinkedHashMap<>();
        lb.put("names", job.names);
        lb.put("geographic", new ArrayList<>(job.geo));
        if (job.geoNote != null) lb.put("note", job.geoNote);
        if (job.labelTheme != null) lb.put("colours", job.labelTheme);
        if (job.lakeSource != null) lb.put("lakes_from", job.lakeSource);
        if (job.riverNote != null) lb.put("rivers_from", job.riverNote);
        if (job.villageNote != null) lb.put("villages", job.villageNote);
        lb.put("placed", job.geoCounts);
        if ((job.composite.isEmpty() && !job.geoCounts.isEmpty()) || (job.frontierDraw && job.frontierCount > 0 && !job.layers.isEmpty()))
            lb.put("pictures", "labelled/<id>.png (the layers/<id>.png stay without names and frontiers)");
        if (job.frontierDraw) lb.put("frontiers", Map.of("drawn", job.frontierCount, "tint_opacity", job.frontierOpacity));
        if (job.cutFrontier != null) m.put("cutout", Map.of("frontier", s(job.cutFrontier, "name", ""), "water_included", job.cutWater, "border", job.cutBorder,
                "outside", "transparent (alpha 0); the edge anti-aliased", "geojson", "the frontier and the features inside it"));
        m.put("labels", lb);
        m.put("render_seconds", Math.round(seconds * 10) / 10.0);
        return m;
    }

    private static String readme(Job job) {
        return "Terrain Diffusion explorer export\n\n"
                + "layers/<id>.png   one image per layer (transparent where the layer shows nothing)\n"
                + (job.composite.isEmpty() ? "" : "composite.png     the page's visible style: its layers over each other at their opacities, with the names\n")
                + ((job.composite.isEmpty() && !job.geoCounts.isEmpty()) || (job.frontierDraw && job.frontierCount > 0 && !job.layers.isEmpty())
                ? "labelled/<id>.png each layer's picture with the names, symbols and frontiers (layers/ keeps them clean)\n" : "")
                + (job.cutFrontier != null ? "Cut-out:          every picture is transparent outside the frontier \"" + s(job.cutFrontier, "name", "") + "\""
                + (job.cutWater ? "" : " and on its sea and lakes") + " (RGBA PNG);\n                  vectors.geojson holds the frontier and the features inside it\n" : "")
                + (job.frontierDraw && job.frontierCount > 0 ? "Frontiers:        " + job.frontierCount + " drawn over every picture: a colour tint on land (sea and lakes left clear), borders and names\n" : "")
                + (job.geoCounts.isEmpty() ? "" : "legends/labels.svg the name styles and symbols\n")
                + (job.geoNote != null ? "Names: " + job.geoNote + "\n" : "")
                + (job.riverNote != null ? "Rivers: " + job.riverNote + "\n" : "")
                + (job.villageNote != null ? "Villages: " + job.villageNote + "\n" : "")
                + "legends/<id>.svg  a legend per layer; legends.json the same as data\n"
                + "vectors.geojson   frontiers, waypoints, players, wind arrows and the ruler's path"
                + (job.riverNote != null ? ", rivers" : "") + (job.villageNote != null ? ", villages and roads" : "") + "\n"
                + "ruler.txt         the ruler's measurements (when its path was included)\n"
                + "features.json     the planet's named features (landmasses, summits, basins, watersheds, rivers, volcanoes,\n"
                + "                  mountain ranges, lakes, seas, gulfs and bays)\n"
                + "metadata.json     seed, scale, projection, bounds, layers, game time of the weather\n"
                + (job.proj instanceof Equi ? "*.pgw / *.prj     world files: longitude and latitude on the planet's sphere\n"
                : job.proj instanceof Plane ? "*.pgw             world files in blocks (X = x, Y = -z, north up)\n" : "")
                + "\nProjection: " + job.proj.name() + ", " + job.width + " x " + job.height + " px; data from " + job.detailName() + ".\n";
    }
}
