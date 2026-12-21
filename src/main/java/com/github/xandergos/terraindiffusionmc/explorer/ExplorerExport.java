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
 * on its inference thread. Exports are capped at 8192 px wide and 34 M pixels; a job can be cancelled any time and
 * its files are deleted once downloaded, cancelled or 30 minutes old.
 */
final class ExplorerExport {
    private ExplorerExport() {}

    private static final Logger LOG = LoggerFactory.getLogger(ExplorerExport.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
    static final int MAX_W = 8192;
    static final long MAX_PIXELS = 34L << 20;
    private static final long KEEP_MS = 30 * 60_000L;
    private static final double D2R = Math.PI / 180, RHO_MAX = (90 + 12) * D2R;
    private static final double ROB_A = 0.8487, ROB_B = 1.3523;
    private static final double[] ROB_X = {1, 0.9986, 0.9954, 0.99, 0.9822, 0.973, 0.96, 0.9427, 0.9216, 0.8962, 0.8679,
            0.835, 0.7986, 0.7597, 0.7186, 0.6732, 0.6213, 0.5722, 0.5322};
    private static final double[] ROB_Y = {0, 0.062, 0.124, 0.186, 0.248, 0.31, 0.372, 0.434, 0.4958, 0.5571, 0.6176,
            0.6769, 0.7346, 0.7903, 0.8435, 0.8936, 0.9394, 0.9761, 1};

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
            if (now - j.created > KEEP_MS && !j.running()) { j.delete(); return true; }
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
     * cap) and fitted to its outline; a box larger than a hemisphere shows the hemisphere's disc.
     */
    static Laea regionLaea(int width, double la0, double la1, double lo0, double span) {
        double clat = (la0 + la1) / 2, clon = wrapDeg(lo0 + span / 2);
        if (span >= 359.9 && la1 >= 89.99) clat = 90;
        else if (span >= 359.9 && la0 <= -89.99) clat = -90;
        double u0 = 1e9, u1 = -1e9, v0 = 1e9, v1 = -1e9, far = 0;
        int n = 96;
        for (int a = 0; a <= n; a++)
            for (int b = 0; b <= n; b++) {
                double[] q = Laea.unit(clat, clon, la0 + (la1 - la0) * a / n, lo0 + span * b / n);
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
        /** Names lettered into the composite; coarse data read smoothly at the picture's pixels (false: as before, for comparisons). */
        boolean names = true, smooth = true;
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
            m.put("width", width);
            m.put("height", height);
            m.put("detail", detailName());
            m.put("elapsed_s", Math.round(((finished > 0 ? finished : System.currentTimeMillis()) - created) / 100.0) / 10.0);
            long bytes = 0;
            synchronized (files) { for (FileEntry f : files) bytes += f.size; }
            m.put("bytes", bytes);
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

    static Job start(JsonObject in) {
        sweep();
        long active = JOBS.values().stream().filter(Job::running).count();
        if (active >= 2) throw new IllegalStateException("An export is already running; wait for it or cancel it.");
        if (JOBS.size() >= 6) throw new IllegalStateException("Too many exports kept; download or cancel some first.");
        Job job = configure(in);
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
        int width = (int) Math.max(256, Math.min(MAX_W, d(in, "width", 2048)));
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
                    Globe g = regionGlobe(width, gb[0], gb[1], gb[2], gb[3]);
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
                    l = regionLaea(width, gb[0], gb[1], gb[2], gb[3]);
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
        if ((long) job.width * job.height > MAX_PIXELS)
            throw new IllegalArgumentException("Too large: " + job.width + " x " + job.height + " (at most " + (MAX_PIXELS >> 20) + " M pixels).");
        // ---- the detail: what the box can afford. Detail tiles are slow to make the first time (minutes each without a
        // GPU), so "auto" takes them only where the explorer made them already and the climate tiles elsewhere.
        job.nativePerPx = nativePerPx;
        job.quality = s(in, "quality", "auto");
        job.smooth = !in.has("smooth") || !in.get("smooth").isJsonPrimitive() || in.get("smooth").getAsBoolean();
        job.names = !in.has("labels") || !in.get("labels").isJsonPrimitive() || in.get("labels").getAsBoolean();
        job.detail = planet ? ExplorerRaster.Detail.PLANET : ExplorerRaster.Detail.CLIMATE;
        if (job.box != null) {
            double bi = job.box[2] - job.box[0], bj = job.box[3] - job.box[1];
            int L = (int) Math.max(0, Math.min(ExplorerTiles.MAX_LEVEL, Math.round(Math.log(Math.max(1, nativePerPx)) / Math.log(2))));
            countTiles(job, L);
            boolean nativeFits = nativePerPx <= 48 && job.nTiles <= 400;
            boolean nativeCachedFits = nativePerPx <= 48 && job.nTiles <= 4000;
            boolean climateFits = job.cTiles <= 400;
            switch (job.quality) {
                case "detail" -> {
                    if (!nativeFits) throw new IllegalArgumentException(nativePerPx > 48
                            ? "Full detail needs a smaller box or a wider picture (a pixel would cover " + Math.round(nativePerPx * ExplorerRaster.M_PER_NATIVE) + " m)."
                            : "Too large for full detail: " + job.nTiles + " detail tiles (at most 400). Choose a smaller box or a lower quality.");
                    job.detail = ExplorerRaster.Detail.NATIVE;
                    job.level = L;
                }
                case "cached" -> {
                    if (nativeCachedFits) { job.detail = ExplorerRaster.Detail.NATIVE; job.level = L; job.cachedOnly = job.nCached < job.nTiles; }
                    else if (climateFits) job.detail = ExplorerRaster.Detail.CLIMATE;
                }
                case "standard" -> {
                    if (climateFits) job.detail = ExplorerRaster.Detail.CLIMATE;
                    else if (!planet) throw new IllegalArgumentException("The box is too large (" + job.cTiles + " climate tiles; at most 400). Choose a smaller box.");
                }
                case "fast" -> {
                    if (!planet && !climateFits) throw new IllegalArgumentException("The box is too large (" + job.cTiles + " climate tiles; at most 400). Choose a smaller box.");
                }
                default -> {
                    job.quality = "auto";
                    if (nativeFits && job.nCached == job.nTiles) { job.detail = ExplorerRaster.Detail.NATIVE; job.level = L; }
                    else if (nativeCachedFits && job.nCached > 0) { job.detail = ExplorerRaster.Detail.NATIVE; job.level = L; job.cachedOnly = true; }
                    else if (newClimateSeconds(job) <= 90 && climateFits && !(planet && nativePerPx > 3 * ExplorerRaster.CELL))
                        job.detail = ExplorerRaster.Detail.CLIMATE;
                    else if (!planet) {
                        if (job.cTiles - job.cCached > 64) throw new IllegalArgumentException("The box is too large to export from this endless world ("
                                + job.cTiles + " climate tiles; at most 64 new ones). Choose a smaller box.");
                        job.detail = ExplorerRaster.Detail.CLIMATE;
                    }
                }
            }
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
     * picture fitted to the box's outline as seen from there (the whole disc when part of the box is on the far side).
     */
    static Globe regionGlobe(int width, double la0, double la1, double lo0, double span) {
        double clat = (la0 + la1) / 2, clon = wrapDeg(lo0 + span / 2);
        if (span >= 359.9 && la1 >= 89.99) clat = 90;
        else if (span >= 359.9 && la0 <= -89.99) clat = -90;
        double u0 = 1e9, u1 = -1e9, v0 = 1e9, v1 = -1e9;
        boolean hidden = false;
        int n = 96;
        for (int a = 0; a <= n; a++)
            for (int b = 0; b <= n; b++) {
                double[] q = Globe.unit(clat, clon, la0 + (la1 - la0) * a / n, lo0 + span * b / n);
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

    /** The detail and climate tiles the job's box reads, and how many of them the explorer has made already. */
    private static void countTiles(Job job, int L) {
        double[] b = job.box;
        int ns = ExplorerTiles.T << L, cs = ExplorerTiles.C * ExplorerRaster.CELL;
        long ti0 = (long) Math.floor(b[0] / ns), ti1 = (long) Math.floor(b[2] / ns), tj0 = (long) Math.floor(b[1] / ns), tj1 = (long) Math.floor(b[3] / ns);
        long n = (ti1 - ti0 + 1) * (tj1 - tj0 + 1);
        job.nTiles = (int) Math.min(Integer.MAX_VALUE, n);
        job.nCached = 0;
        if (n <= 4000)
            for (long ti = ti0; ti <= ti1; ti++)
                for (long tj = tj0; tj <= tj1; tj++) if (ExplorerTiles.isCached("b", L, (int) ti, (int) tj)) job.nCached++;
        long ci0 = (long) Math.floor(b[0] / cs), ci1 = (long) Math.floor(b[2] / cs), cj0 = (long) Math.floor(b[1] / cs), cj1 = (long) Math.floor(b[3] / cs);
        long c = (ci1 - ci0 + 1) * (cj1 - cj0 + 1);
        job.cTiles = (int) Math.min(Integer.MAX_VALUE, c);
        job.cCached = 0;
        if (c <= 4000)
            for (long ti = ci0; ti <= ci1; ti++)
                for (long tj = cj0; tj <= cj1; tj++) if (ExplorerTiles.isCached("c", 0, (int) ti, (int) tj)) job.cCached++;
    }

    /** Recent time to make a climate tile (ms), or a cautious guess before the first. */
    static double climateMs() {
        return ExplorerTiles.msClimate > 0 ? ExplorerTiles.msClimate : 20_000;
    }

    /** Seconds the new climate tiles of a job's box would take (the explorer makes three at once). */
    static double newClimateSeconds(Job job) {
        return (job.cTiles - job.cCached) * climateMs() / 3000.0;
    }

    /**
     * What each quality would read and roughly how long it would take, for the export dialog: the request is set up
     * (not run) once per quality. Tile times are the explorer's recent ones (or a cautious guess before the first).
     */
    static Map<String, Object> estimate(JsonObject in) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> qs = new ArrayList<>();
        double msN = ExplorerTiles.msBase > 0 ? ExplorerTiles.msBase : 180_000, msC = climateMs();
        for (String q : new String[]{"auto", "fast", "standard", "cached", "detail"}) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("quality", q);
            JsonObject r = in.deepCopy();
            r.addProperty("quality", q);
            try {
                Job j = configure(r);
                double px = (double) j.width * j.height, layers = Math.max(1, j.layers.size() + j.composite.size());
                double sec = px * layers * 0.35e-6 + 0.5;
                int newN = 0, newC = 0;
                if (j.detail == ExplorerRaster.Detail.NATIVE && !j.cachedOnly) newN = j.nTiles - j.nCached;
                if (j.detail != ExplorerRaster.Detail.PLANET && j.box != null) newC = j.cTiles - j.cCached;
                sec += newN * msN / 1000 / 2 + newC * msC / 1000 / 3;   // the explorer makes two detail tiles, three climate tiles at once
                m.put("ok", true);
                m.put("detail", j.detailName());
                m.put("seconds", Math.round(sec));
                m.put("new_detail_tiles", newN);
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
        out.put("tile_seconds", Map.of("detail", Math.round(msN / 100) / 10.0, "climate", Math.round(msC / 100) / 10.0, "measured", ExplorerTiles.msBase > 0));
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
            ruler(job, pr, segs, features, planet);
            if (planet) mapFeatures(job, pr, segs, features);
            if (wantsWind && wg != null) windArrows(pr, wg, segs, features, planet);
            List<Sprite> sprites = !job.composite.isEmpty() && job.names ? placeLabels(job.labels, W, H) : List.of();
            // ---- files
            List<String> names = new ArrayList<>();
            for (String id : job.layers) {
                Job.PngOut o = job.new PngOut("layers/" + id + ".png");
                outs.add(o);
                names.add(id);
            }
            Job.PngOut comp = job.composite.isEmpty() ? null : job.new PngOut("composite.png");
            List<ExplorerPaint.Options> opts = ExplorerApi.optionsFor(render, job.options);
            // ---- strips
            int rows = Math.max(8, Math.min(128, 262144 / W));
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
                if (src.natives != null) preload(job, src, pos, W, y0, y1, s, strips);
                job.message = "Painting rows " + y0 + "-" + y1 + " of " + H;
                int[][] out = new int[render.size()][n];
                ExplorerRender.paintRows(W, y0, y1, safePos, src, pixelM, render, opts, out, () -> job.cancelled);
                if (job.cancelled) throw new InterruptedException();
                for (int k = 0; k < job.layers.size(); k++) outs.get(k).png.rows(out[k], 0, y1 - y0);
                if (comp != null) {
                    int[] c = composite(job, render, out, n, W, y0);
                    draw(c, W, y0, y1, byStrip.get(s));
                    drawSprites(c, W, y0, y1, sprites);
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
            job.text("legends.json", GSON.toJson(legends));
            Map<String, Object> fc = new LinkedHashMap<>();
            fc.put("type", "FeatureCollection");
            if (!planet || !pr.geo) fc.put("coordinates", "Minecraft blocks [x, z] (z south); not geographic");
            fc.put("features", features);
            job.text("vectors.geojson", GSON.toJson(fc));
            worldFiles(job, names, comp != null);
            job.text("metadata.json", GSON.toJson(metadata(job, render, clk, (System.nanoTime() - t0) / 1e9)));
            job.text("README.txt", readme(job));
            job.progress = 1;
            finish(job, "done", "Ready: " + job.width + " x " + job.height + ", " + (job.layers.size() + (comp != null ? 1 : 0))
                    + " images in " + Math.round((System.nanoTime() - t0) / 1e8) / 10.0 + " s");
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
        int step = Math.max(1, Math.min(8, span / 64));
        for (int y = y0; y < y1; y += step)
            for (int x = 0; x < W; x += step) {
                if (!pos.at(x, y, ij)) continue;
                long ti = Math.floorDiv((long) Math.floor(ij[0]), span), tj = Math.floorDiv((long) Math.floor(ij[1]), span);
                want.add((ti << 32) ^ (tj & 0xffffffffL));
            }
        for (int y : new int[]{y1 - 1})
            for (int x = 0; x < W; x++) {
                if (!pos.at(x, y, ij)) continue;
                long ti = Math.floorDiv((long) Math.floor(ij[0]), span), tj = Math.floorDiv((long) Math.floor(ij[1]), span);
                want.add((ti << 32) ^ (tj & 0xffffffffL));
            }
        int k = 0;
        for (long key : want) {
            if (job.cancelled) throw new InterruptedException();
            int ti = (int) (key >> 32), tj = (int) key;
            if (!src.natives.has(ti, tj)) {
                job.message = "Loading detail tiles for rows " + y0 + "-" + y1 + " (" + (k + 1) + " of " + want.size() + ")";
                src.natives.tile(ti, tj);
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

    /**
     * Letters the names like the page does: highest priority first, each in a light halo, and a name that would
     * overlap one already placed (or run off the picture) is left out, as on a printed map.
     */
    static List<Sprite> placeLabels(List<Label> labels, int W, int H) {
        List<Sprite> out = new ArrayList<>();
        if (labels.isEmpty()) return out;
        List<Label> order = new ArrayList<>(labels);
        order.sort((a, b) -> Integer.compare(b.prio(), a.prio()));
        List<int[]> placed = new ArrayList<>();
        java.awt.image.BufferedImage scratch = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D sg = scratch.createGraphics();
        sg.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        sg.setRenderingHint(java.awt.RenderingHints.KEY_FRACTIONALMETRICS, java.awt.RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        java.awt.font.FontRenderContext frc = sg.getFontRenderContext();
        int count = 0;
        for (Label l : order) {
            if (l.text() == null || l.text().isBlank() || ++count > 4000) continue;
            java.awt.Font font = new java.awt.Font(java.awt.Font.SANS_SERIF, l.bold() ? java.awt.Font.BOLD : java.awt.Font.PLAIN, 1).deriveFont(l.size());
            java.awt.font.TextLayout tl = new java.awt.font.TextLayout(l.text(), font, frc);
            java.awt.geom.Rectangle2D b = tl.getBounds();
            float halo = Math.max(1.5f, l.size() * 0.18f);
            int pad = (int) Math.ceil(halo) + 1;
            int w = (int) Math.ceil(b.getWidth()) + 2 * pad, h = (int) Math.ceil(b.getHeight()) + 2 * pad;
            float tx = l.anchor() == 0 ? l.x() - (float) b.getWidth() / 2 : l.x();
            int x0 = Math.round(tx) - pad, y0 = Math.round(l.y() - (float) b.getHeight() / 2) - pad;
            if (x0 < 0 || y0 < 0 || x0 + w > W || y0 + h > H) continue;
            int[] box = {x0, y0, x0 + w, y0 + h};
            boolean hit = false;
            for (int[] q : placed) if (box[0] < q[2] && box[2] > q[0] && box[1] < q[3] && box[3] > q[1]) { hit = true; break; }
            if (hit) continue;
            placed.add(box);
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g = img.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(java.awt.RenderingHints.KEY_STROKE_CONTROL, java.awt.RenderingHints.VALUE_STROKE_PURE);
            java.awt.Shape shape = tl.getOutline(java.awt.geom.AffineTransform.getTranslateInstance(pad - b.getX(), pad - b.getY()));
            g.setColor(new java.awt.Color(l.halo(), true));
            g.setStroke(new java.awt.BasicStroke(2 * halo, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
            g.draw(shape);
            g.setColor(new java.awt.Color(l.fill(), true));
            g.fill(shape);
            g.dispose();
            out.add(new Sprite(x0, y0, w, h, img.getRGB(0, 0, w, h, null, 0, w)));
        }
        sg.dispose();
        return out;
    }

    private static int darker(int rgb, double f) {
        return ((int) (((rgb >> 16) & 255) * f) << 16) | ((int) (((rgb >> 8) & 255) * f) << 8) | (int) ((rgb & 255) * f);
    }

    private static String lengthText(double m) {
        return m >= 1000 ? String.format(java.util.Locale.ROOT, m >= 100_000 ? "%,.0f km" : "%,.1f km", m / 1000) : String.format(java.util.Locale.ROOT, "%,.0f m", m);
    }

    private static String areaText(double m2) {
        return m2 >= 1e6 ? String.format(java.util.Locale.ROOT, m2 >= 1e8 ? "%,.0f km\u00b2" : "%,.1f km\u00b2", m2 / 1e6) : String.format(java.util.Locale.ROOT, "%,.0f m\u00b2", m2);
    }

    /** A feature's name at a place (the projection's copy nearest the picture), if it lands on the picture. */
    private static void featureLabel(Job job, Proj p, double lat, double lon, String text, float size, int fill, int halo,
                                     int prio, boolean bold, int anchor, float dx, float dy) {
        double[] q = geoAt(p, lat, lon), s = p.fwd(q[0], q[1]);
        if (s == null) return;
        job.labels.add(new Label((float) s[0] + dx, (float) s[1] + dy, text, size, fill, halo, prio, bold, anchor));
    }

    private static String elevText(double m) {
        return String.format(java.util.Locale.ROOT, "%,d m", Math.round(m));
    }

    /** Lays the names over rows [y0, y1) of an ARGB strip. */
    static void drawSprites(int[] c, int W, int y0, int y1, List<Sprite> sprites) {
        for (Sprite s : sprites) {
            int ya = Math.max(y0, s.y0()), yb = Math.min(y1, s.y0() + s.h());
            for (int y = ya; y < yb; y++) {
                int so = (y - s.y0()) * s.w(), o = (y - y0) * W + s.x0();
                for (int x = 0; x < s.w(); x++) {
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

    /** Frontier outlines, waypoints and players the page sent: into the composite and the GeoJSON. */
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
                for (JsonElement re : rings) {
                    if (!re.isJsonArray()) continue;
                    JsonArray ring = re.getAsJsonArray();
                    List<double[]> pts = new ArrayList<>();
                    List<Object> rc = new ArrayList<>();
                    int m = Math.min(ring.size(), 20000);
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
                    polyline(p, pts, Math.max(1.2f, p.w / 1600f) + 1.5f, 0x99000000, segs);
                    polyline(p, pts, Math.max(1.2f, p.w / 1600f), col, segs);
                    coords.add(rc);
                    if (!line && coords.size() == 1) {   // the name at the middle of its first ring, sized to it
                        double sx = 0, sy = 0, xa = Double.MAX_VALUE, xb = -Double.MAX_VALUE;
                        int nq = 0;
                        for (double[] q : pts) {
                            double[] sc = p.fwd(q[0], q[1]);
                            if (sc == null) continue;
                            sx += sc[0]; sy += sc[1]; nq++;
                            xa = Math.min(xa, sc[0]); xb = Math.max(xb, sc[0]);
                        }
                        String nm = s(f, "name", "");
                        if (nq > 2 && !nm.isBlank()) {
                            float size = (float) Math.min(Math.max(10, p.w / 110.0), (xb - xa) / Math.max(1, nm.length() * 0.62));
                            if (size >= 9) job.labels.add(new Label((float) (sx / nq), (float) (sy / nq), nm.toUpperCase(java.util.Locale.ROOT), size,
                                    0xff000000 | darker(col & 0xffffff, 0.45), 0xd8ffffff, 50 + (int) Math.min(40, (xb - xa) / 40), true, 0));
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
    private static double[] geoAt(Proj p, double lat, double lon) {
        if (p.geo) return new double[]{lat, lon};
        double[] ij = ExplorerRaster.nativeOfGeo(lat, lon);
        if (p instanceof Plane pl) {
            double per = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodNative(), cj = (pl.j0 + pl.j1) / 2;
            ij[1] += Math.round((cj - ij[1]) / per) * per;
        }
        return ij;
    }

    private static void marker(Proj p, double lat, double lon, float r, int argb, List<Seg> segs, boolean up) {
        double[] q = geoAt(p, lat, lon);
        double[] s = p.fwd(q[0], q[1]);
        if (s == null || s[0] < -r || s[1] < -r || s[0] > p.w + r || s[1] > p.h + r) return;
        float cx = (float) s[0], cy = (float) s[1], d = up ? -1 : 1;
        float[][] tri = {{cx, cy + d * r}, {cx + r * 0.9f, cy - d * r * 0.6f}, {cx - r * 0.9f, cy - d * r * 0.6f}};
        for (int k = 0; k < 3; k++) {
            float[] a = tri[k], b = tri[(k + 1) % 3];
            segs.add(new Seg(a[0], a[1], b[0], b[1], r * 0.55f, 0xdd000000));
        }
        for (int k = 0; k < 3; k++) {
            float[] a = tri[k], b = tri[(k + 1) % 3];
            segs.add(new Seg(a[0], a[1], b[0], b[1], r * 0.3f, argb));
        }
    }

    /**
     * The planet's named features the page shows (vectors.features: layer ids): rivers by Strahler order, summit,
     * peak, deepest-point and volcano markers in the composite; all of them, with their names, in the GeoJSON and in
     * features.json.
     */
    private static void mapFeatures(Job job, Proj p, List<Seg> segs, List<Map<String, Object>> features) throws IOException {
        JsonObject v = job.vectors;
        if (!v.has("features") || !v.get("features").isJsonArray() || v.getAsJsonArray("features").isEmpty()) return;
        java.util.Set<String> on = new java.util.HashSet<>();
        for (JsonElement e : v.getAsJsonArray("features")) if (e.isJsonPrimitive()) on.add(e.getAsString());
        ExplorerFeatures.Features f = ExplorerFeatures.get();
        if (f == null) return;
        Map<String, String> names = ExplorerNames.all(ExplorerServer.gameServer());
        float u = Math.max(1f, p.w / 2048f);
        if (on.contains("streams")) for (float[] a : f.streams) {
            List<double[]> pts = new ArrayList<>();
            for (int i = 1; i + 1 < a.length; i += 2) pts.add(geoAt(p, a[i], a[i + 1]));
            polyline(p, pts, u * (0.5f + 0.45f * a[0]), 0xff2a6fd6, segs);
        }
        List<Object[]> pts = new ArrayList<>();   // kind, name, id, place
        if (on.contains("landmasses")) for (ExplorerFeatures.Landmass l : f.landmasses) {
            if (l.areaKm2 < 2000) continue;
            marker(p, l.peak.lat(), l.peak.lon(), u * (l.continent ? 6 : 4), 0xff7a1f1f, segs, true);
            String ln = names.getOrDefault(l.fid, ExplorerFeatures.generated(l));
            if (l.centroid != null) featureLabel(job, p, l.centroid.lat(), l.centroid.lon(), l.continent ? ln.toUpperCase(java.util.Locale.ROOT) : ln,
                    u * (l.continent ? 15 : 10.5f), 0xff2a1a10, 0xd9ffffff, l.continent ? 80 : 40 + (int) Math.min(30, l.areaKm2 / 20000), l.continent, 0, 0, 0);
            pts.add(new Object[]{"landmass_peak", names.getOrDefault(l.fid, ExplorerFeatures.generated(l)), l.fid, l.peak});
        }
        if (on.contains("summits")) for (ExplorerFeatures.Summit s : f.summits) {
            if (s.prominence < 1000) continue;
            marker(p, s.at.lat(), s.at.lon(), u * 4, 0xff8e2c1c, segs, true);
            featureLabel(job, p, s.at.lat(), s.at.lon(), names.getOrDefault(s.fid, ExplorerFeatures.generated(s)) + " " + elevText(s.at.elev()),
                    u * 9.5f, 0xff4a2a08, 0xccffffff, 30 + (int) Math.min(30, s.prominence / 200), false, 1, u * 6, 0);
            pts.add(new Object[]{"summit", names.getOrDefault(s.fid, ExplorerFeatures.generated(s)), s.fid, s.at});
        }
        if (on.contains("ocean_basins")) for (ExplorerFeatures.Basin b : f.basins) {
            if (b.areaKm2 < 50_000) continue;
            marker(p, b.deepest.lat(), b.deepest.lon(), u * 5, 0xff1f4f9a, segs, false);
            featureLabel(job, p, b.deepest.lat(), b.deepest.lon(), names.getOrDefault(b.fid, ExplorerFeatures.generated(b)),
                    u * 11, 0xffe6f0ff, 0xb0102a52, 45 + (int) Math.min(30, b.areaKm2 / 200_000), false, 0, 0, -u * 12);
            pts.add(new Object[]{"basin_deepest", names.getOrDefault(b.fid, ExplorerFeatures.generated(b)), b.fid, b.deepest});
        }
        if (on.contains("watersheds")) for (ExplorerFeatures.Watershed ws : f.watersheds)
            pts.add(new Object[]{ws.endorheic ? "endorheic_sink" : "watershed_outlet", names.getOrDefault(ws.fid, ExplorerFeatures.generated(ws)), ws.fid, ws.outlet});
        if (on.contains("hazards")) for (ExplorerFeatures.Volcano vo : f.volcanoes) {
            marker(p, vo.at.lat(), vo.at.lon(), u * 4, vo.kind.equals("arc") ? 0xffc0392b : 0xffe67e22, segs, true);
            featureLabel(job, p, vo.at.lat(), vo.at.lon(), names.getOrDefault(vo.fid, ExplorerFeatures.generated(vo)), u * 8.5f,
                    0xff7f1d1d, 0xccffffff, 10, false, 1, u * 6, 0);
            pts.add(new Object[]{"volcano_" + vo.kind, names.getOrDefault(vo.fid, ExplorerFeatures.generated(vo)), vo.fid, vo.at});
        }
        for (Object[] o : pts) {
            ExplorerFeatures.Place pl = (ExplorerFeatures.Place) o[3];
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("kind", o[0]);
            props.put("name", o[1]);
            props.put("id", o[2]);
            props.put("elev", Math.round(pl.elev()));
            Map<String, Object> geom = new LinkedHashMap<>();
            geom.put("type", "Point");
            geom.put("coordinates", List.of(Math.round(pl.lon() * 1e4) / 1e4, Math.round(pl.lat() * 1e4) / 1e4));
            features.add(feature(geom, props));
        }
        if (on.contains("streams")) for (ExplorerFeatures.River r : f.rivers) {
            List<Object> c = new ArrayList<>();
            for (int i = 0; i + 1 < r.path.length; i += 2) c.add(List.of(Math.round(r.path[i + 1] * 1e3) / 1e3, Math.round(r.path[i] * 1e3) / 1e3));
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("kind", "river");
            props.put("name", names.getOrDefault(r.fid, ExplorerFeatures.generated(r)));
            props.put("id", r.fid);
            props.put("length_km", Math.round(r.lengthKm));
            props.put("discharge_m3s", Math.round(r.dischargeM3s));
            props.put("strahler", r.order);
            Map<String, Object> geom = new LinkedHashMap<>();
            geom.put("type", "LineString");
            geom.put("coordinates", c);
            features.add(feature(geom, props));
        }
        job.text("features.json", GSON.toJson(ExplorerFeatures.json(f, names, false)));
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

    private static void worldFiles(Job job, List<String> layers, boolean composite) throws IOException {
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
        m.put("render_seconds", Math.round(seconds * 10) / 10.0);
        return m;
    }

    private static String readme(Job job) {
        return "Terrain Diffusion explorer export\n\n"
                + "layers/<id>.png   one image per layer (transparent where the layer shows nothing)\n"
                + (job.composite.isEmpty() ? "" : "composite.png     the page's visible style: its layers over each other at their opacities\n")
                + "legends/<id>.svg  a legend per layer; legends.json the same as data\n"
                + "vectors.geojson   frontiers, waypoints, players, wind arrows and the ruler's path\n"
                + "ruler.txt         the ruler's measurements (when its path was included)\n"
                + "features.json     the planet's named features (landmasses, summits, basins, watersheds, rivers, volcanoes)\n"
                + "metadata.json     seed, scale, projection, bounds, layers, game time of the weather\n"
                + (job.proj instanceof Equi ? "*.pgw / *.prj     world files: longitude and latitude on the planet's sphere\n"
                : job.proj instanceof Plane ? "*.pgw             world files in blocks (X = x, Y = -z, north up)\n" : "")
                + "\nProjection: " + job.proj.name() + ", " + job.width + " x " + job.height + " px; data from " + job.detailName() + ".\n";
    }
}
