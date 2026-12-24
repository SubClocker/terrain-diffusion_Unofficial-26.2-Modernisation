package com.github.xandergos.terraindiffusionmc.weather.planet;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Runs the planet's GCM ({@link Gcm}) beside a planet world on its own background thread, on the overworld calendar:
 * one model day per game day (WP2 D1, 72 model seconds per game second), 36 steps of 40 model minutes per game day,
 * a little ahead of the clock so that the regional weather can always interpolate between two published states.
 *
 * <p>At a world's first start the model is spun up headless from rest for {@link #SPINUP_DAYS} model days (on the
 * background thread; the regional weather keeps its own steering meanwhile), and its precipitation climatology over
 * the last year of that run is kept for the bias correction. Boundary, state and climatology are saved under
 * {@code <world>/terrain-diffusion/gcm/}; a world that has them starts at once.
 *
 * <p>The climatology is always that of the {@link #SPINUP_DAYS} days before the world's first day, so a seed has the same
 * one whenever it is made, and one that can be read is never replaced. When only that file is lost, it is made again by a
 * second model on a thread of its own, beside the running one; until then the rain goes uncorrected. When only the state
 * is lost, the weather is spun up again to the present date.
 *
 * <p>Clock jumps: forward up to {@link #MAX_CATCHUP_DAYS} days are integrated (a few seconds); longer jumps forward,
 * and any jump back, keep the model's state and move its date (the seasons catch up within days).
 */
public final class GcmService {
    private static final Logger LOG = LoggerFactory.getLogger(GcmService.class);
    /** Spin-up length (model days) at a world's first start; the last 365 make the climatology. */
    public static final int SPINUP_DAYS = 400;
    /** Steps between published snapshots (2 model hours = 100 game seconds). */
    static final int SNAP_EVERY = 3;
    /** How far (model days) the model runs ahead of the clock. */
    static final double LEAD_DAYS = 0.25;
    static final double MAX_CATCHUP_DAYS = 10;
    /** Earth's rotation rate: the planet's (its radius is the planet's own circumference / 2 pi). */
    static final double OMEGA = 7.292e-5;
    static final int FILE_VERSION = 4;   // 4: the warm streams (SeaStreams) and SeaSurface, 3: the planet's own year (PlanetMap#yearShift), 2: its own seasons on land

    private static volatile GcmService INSTANCE;

    private final Path dir;
    private final long seed;
    private final Thread thread;
    private volatile boolean running = true;
    /** The overworld calendar now (days since day 0 of year 1, fractional), set by the server thread. */
    private volatile double nowDays = Double.NaN;
    private volatile GcmSnapshot prev, next;
    private volatile float[] climPrecip;
    private volatile double[] latDeg;
    private volatile String status = "starting";
    private volatile double msPerStep = Double.NaN;
    private volatile Gcm model;
    /** Makes a lost climatology again, or null. */
    private volatile Thread again;

    private GcmService(Path dir, long seed) {
        this.dir = dir;
        this.seed = seed;
        thread = new Thread(this::run, "td-weather-gcm");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
    }

    /** Starts the GCM for a planet world (server thread); state is kept under {@code worldRoot}. */
    public static synchronized void start(Path worldRoot, long seed) {
        stop();
        if (worldRoot == null) return;
        GcmService s = new GcmService(worldRoot.resolve("terrain-diffusion").resolve("gcm"), seed);
        INSTANCE = s;
        GcmDriver.install();
        s.thread.start();
    }

    /** Stops the GCM and saves its state (waits a moment for the worker). */
    public static synchronized void stop() {
        GcmService s = INSTANCE;
        INSTANCE = null;
        GcmDriver.uninstall();
        if (s == null) return;
        s.running = false;
        s.thread.interrupt();
        try {
            s.thread.join(5000);
            Thread t = s.again;
            if (t != null) t.join(5000);   // (it ends with the step it is at)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The overworld clock now (server thread, every tick). */
    public static void tick(long overworldClock) {
        GcmService s = INSTANCE;
        if (s == null) return;
        s.nowDays = Season.dayIndex(overworldClock) + Season.dayFraction(overworldClock);
    }

    /** What the regional weather reads now, or null (not a planet, disabled, or still spinning up). */
    public static GcmView view() {
        GcmService s = INSTANCE;
        if (s == null) return null;
        GcmSnapshot a = s.prev, b = s.next;
        double now = s.nowDays;
        if (a == null || b == null || Double.isNaN(now)) return null;
        double span = b.days() - a.days();
        double w = span <= 0 ? 1 : Math.max(0, Math.min(1, (now - a.days()) / span));
        // far from both (a jump the model has not caught up with yet): the regional weather keeps its own steering
        if (now < a.days() - 1 || now > b.days() + 1) return null;
        return new GcmView(a, b, w, s.latDeg, Gcm.NLON, s.climPrecip);
    }

    /** One line on the GCM for {@code /td-weather}. */
    public static String describe() {
        GcmService s = INSTANCE;
        if (s == null) return "planet GCM: off";
        GcmSnapshot b = s.next;
        return String.format(java.util.Locale.ROOT, "planet GCM: %s, model day %.2f, clock day %.2f, %.1f ms/step%s",
                s.status, b == null ? Double.NaN : b.days(), s.nowDays, s.msPerStep,
                s.climPrecip != null ? "" : s.again != null ? ", no climatology yet (it is being made)" : ", no climatology");
    }

    /** Zonal means of the latest snapshot for {@code /td-weather gcm}: {lat, u850, u250, precip, mslp} per row. */
    public static double[][] zonalMeans() {
        GcmService s = INSTANCE;
        GcmSnapshot b = s == null ? null : s.next;
        if (b == null) return null;
        int nlon = Gcm.NLON, nlat = s.latDeg.length;
        double[][] out = new double[nlat][5];
        for (int j = 0; j < nlat; j++) {
            double u8 = 0, u2 = 0, p = 0, m = 0;
            for (int i = 0; i < nlon; i++) {
                int k = j * nlon + i;
                u8 += b.u850()[k];
                u2 += b.u250()[k];
                p += b.precip()[k];
                m += b.mslp()[k];
            }
            out[j] = new double[]{s.latDeg[j], u8 / nlon, u2 / nlon, p / nlon, m / nlon};
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Worker
    // ------------------------------------------------------------------------------------------------------------

    private void run() {
        try {
            Files.createDirectories(dir);
            for (String f : new String[]{BOUNDARY, STATE, CLIMATOLOGY}) Files.deleteIfExists(dir.resolve(f + FRESH));   // of a game that was stopped while it wrote
            while (running && Double.isNaN(nowDays)) Thread.sleep(200);
            PlanetMap pm = null;
            for (int i = 0; running && pm == null && i < 600; i++) {
                pm = LocalTerrainProvider.planetMap();
                if (pm == null) Thread.sleep(500);
            }
            if (pm == null || !running) {
                status = "no planet map";
                return;
            }
            double[] lat = new double[Gcm.NLAT], mu = new double[Gcm.NLAT], w = new double[Gcm.NLAT];
            Spectral.gauss(Gcm.NLAT, mu, w);
            for (int j = 0; j < Gcm.NLAT; j++) lat[j] = Math.toDegrees(Math.asin(mu[j]));
            latDeg = lat;
            status = "building the boundary";
            GcmBoundary b = loadBoundary(lat);
            if (b == null) {
                long t0 = System.nanoTime();
                b = GcmBoundary.fromPlanet(pm, Gcm.NLON, lat, 6);
                LOG.info("Planet GCM: boundary built from the planet map in {} ms", (System.nanoTime() - t0) / 1_000_000);
                saveBoundary(b);
            }
            double radius = WorldPlanet.periodMetres() / (2 * Math.PI);
            Gcm g = new Gcm(b, radius, OMEGA);
            float[] clim = loadClim(g.ngp);
            double first = Season.dayIndex(0) + Season.dayFraction(0);
            if (!loadState(g)) {
                status = "spinning up";
                long t0 = System.nanoTime();
                g = new Gcm(b, radius, OMEGA);   // (one that was read in part is no start)
                double now = nowDays;
                boolean young = Math.abs(now - first) <= MAX_CATCHUP_DAYS;   // then this run ends on the first day, the climatology is that of the world, and the loop goes on to now
                float[] mean = spinUp(g, (young ? first : now) - SPINUP_DAYS);
                if (mean == null) return;
                LOG.info("Planet GCM: spun up {} model days in {} s", SPINUP_DAYS, (System.nanoTime() - t0) / 1_000_000_000L);
                if (clim == null && young) saveClim(clim = mean);
                saveState(g);
            }
            model = g;
            climPrecip = clim;
            if (clim == null) {
                Thread t = new Thread(() -> climatologyAgain(lat, radius, first - SPINUP_DAYS), "td-weather-gcm-climate");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                again = t;
                t.start();
            }
            loop(g);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            status = "failed: " + t;
            LOG.error("Planet GCM stopped", t);
            prev = next = null;
            return;
        }
        Gcm g = model;
        if (g != null && g.healthy() && !"spinning up".equals(status)) {
            try {
                saveState(g);
            } catch (IOException e) {
                LOG.warn("Planet GCM: could not save its state", e);
            }
        }
    }

    /** Runs a model from rest for {@link #SPINUP_DAYS} days from {@code start} on: its mean precipitation over the last 365, or null when the world is closed before the end. */
    private float[] spinUp(Gcm g, double start) {
        g.initRest(start, seed);
        double[] acc = new double[g.ngp];
        long n = 0;
        int steps = SPINUP_DAYS * Gcm.STEPS_PER_DAY, climFrom = (SPINUP_DAYS - 365) * Gcm.STEPS_PER_DAY;
        for (int s = 0; s < steps && running; s++) {
            g.step();
            if (s >= climFrom) {
                for (int j = 0; j < g.ngp; j++) acc[j] += g.precip(j);
                n++;
            }
            if (!g.healthy()) throw new IllegalStateException("GCM blew up during spin-up at day " + g.days);
        }
        if (!running) return null;
        float[] clim = new float[g.ngp];
        for (int j = 0; j < g.ngp; j++) clim[j] = (float) (acc[j] / Math.max(1, n));
        return clim;
    }

    /** Makes the climatology of a world that has lost it, with a model and a boundary of its own, and gives it to the rain when it is whole. */
    private void climatologyAgain(double[] lat, double radius, double start) {
        LOG.info("Planet GCM: this world has no climatology; it is made again in the background from {} model days, and the rain is not corrected to the climate map until then", SPINUP_DAYS);
        long t0 = System.nanoTime();
        try {
            GcmBoundary b = loadBoundary(lat);
            if (b == null) throw new IOException("no boundary");
            float[] clim = spinUp(new Gcm(b, radius, OMEGA), start);
            if (clim == null) {
                LOG.info("Planet GCM: the world is closed before its climatology is ready; it is made at the next start");
                return;
            }
            saveClim(clim);
            climPrecip = clim;
            LOG.info("Planet GCM: the climatology is made again, in {} s", (System.nanoTime() - t0) / 1_000_000_000L);
        } catch (Throwable e) {
            LOG.error("Planet GCM: the climatology could not be made again; the rain stays uncorrected until the next start", e);
        } finally {
            again = null;
        }
    }

    private void loop(Gcm g) throws InterruptedException, IOException {
        status = "running";
        double[] rowShift = new double[Gcm.NLAT];
        g.step();   // the physics' diagnostics (surface wind, rain, cloud) of a loaded state
        accumulateShift(g, rowShift);
        GcmSnapshot s0 = GcmSnapshot.of(g, rowShift);
        prev = s0;
        next = s0;
        long lastSave = System.nanoTime();
        long stepNs = 0;
        int nStep = 0;
        while (running) {
            double now = nowDays;
            if (now - g.days > MAX_CATCHUP_DAYS || g.days - now > LEAD_DAYS + 1) {
                // a long jump: the state goes on at the new date
                g.days = now;
                g.diagnose();
                GcmSnapshot s = GcmSnapshot.of(g, rowShift);
                prev = s;
                next = s;
                continue;
            }
            if (g.days >= now + LEAD_DAYS) {
                Thread.sleep(250);
                continue;
            }
            for (int k = 0; k < SNAP_EVERY && running; k++) {
                long t0 = System.nanoTime();
                g.step();
                stepNs += System.nanoTime() - t0;
                nStep++;
                accumulateShift(g, rowShift);
            }
            if (!g.healthy()) throw new IllegalStateException("GCM blew up at day " + g.days);
            GcmSnapshot s = GcmSnapshot.of(g, rowShift);
            prev = next;
            next = s;
            if (nStep >= 36) {
                msPerStep = stepNs / 1e6 / nStep;
                stepNs = 0;
                nStep = 0;
            }
            if (System.nanoTime() - lastSave > 300_000_000_000L) {   // every 5 minutes
                saveState(g);
                lastSave = System.nanoTime();
            }
        }
    }

    /** Each row's texture displacement moves on with the row's zonal-mean 850 hPa wind (world metres, east). */
    private static void accumulateShift(Gcm g, double[] rowShift) {
        int nlon = Gcm.NLON;
        for (int jl = 0; jl < Gcm.NLAT; jl++) {
            double u = 0;
            for (int i = 0; i < nlon; i++) u += g.atPressure(g.gu, jl * nlon + i, 85000);
            u /= nlon;
            rowShift[jl] += u * GcmView.stretch(g.sp.latDeg[jl]) * Gcm.DT;
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Files
    // ------------------------------------------------------------------------------------------------------------

    private static final String BOUNDARY = "boundary.bin", STATE = "state.bin", CLIMATOLOGY = "climatology.bin", FRESH = ".tmp";

    private static void atomicWrite(Path p, IoWriter w) throws IOException {
        Path tmp = p.resolveSibling(p.getFileName() + FRESH);
        try (FileOutputStream f = new FileOutputStream(tmp.toFile()); DataOutputStream o = new DataOutputStream(new BufferedOutputStream(f, 1 << 16))) {
            w.write(o);
            o.flush();
            f.getFD().sync();   // whole on the disk before it takes the name (a power cut)
        }
        Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private interface IoWriter {
        void write(DataOutputStream o) throws IOException;
    }

    private void saveState(Gcm g) throws IOException {
        atomicWrite(dir.resolve(STATE), o -> {
            o.writeInt(FILE_VERSION);
            o.writeLong(seed);
            g.write(o);
        });
    }

    private boolean loadState(Gcm g) {
        Path p = dir.resolve(STATE);
        if (!Files.exists(p)) return false;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(p), 1 << 16))) {
            if (in.readInt() != FILE_VERSION || in.readLong() != seed) return false;
            g.read(in);
            return g.healthy();
        } catch (IOException | RuntimeException e) {
            LOG.warn("Planet GCM: unreadable state, spinning up again ({})", e.toString());
            return false;
        }
    }

    private void saveClim(float[] c) throws IOException {
        atomicWrite(dir.resolve(CLIMATOLOGY), o -> {
            o.writeInt(FILE_VERSION);
            o.writeLong(seed);
            o.writeInt(c.length);
            for (float v : c) o.writeFloat(v);
        });
    }

    /** The climatology on {@code n} points, or null when there is none of this version and seed that can be read. */
    private float[] loadClim(int n) {
        Path p = dir.resolve(CLIMATOLOGY);
        if (!Files.exists(p)) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(p)))) {
            if (in.readInt() != FILE_VERSION || in.readLong() != seed) return null;
            if (in.readInt() != n) throw new IOException("another grid");
            float[] c = new float[n];
            for (int i = 0; i < n; i++) c[i] = in.readFloat();
            return c;
        } catch (IOException e) {
            LOG.warn("Planet GCM: unreadable climatology ({})", e.toString());
            return null;
        }
    }

    private void saveBoundary(GcmBoundary b) throws IOException {
        atomicWrite(dir.resolve(BOUNDARY), o -> {
            o.writeInt(FILE_VERSION);
            o.writeLong(seed);
            o.writeInt(WorldPlanet.version());
            o.writeInt(b.ngp);
            for (double[] f : new double[][]{b.fmask, b.phi0, b.swav, b.alb0, b.tAirAnn, b.precipAnn})
                for (double v : f) o.writeDouble(v);
            for (boolean v : b.landIce) o.writeBoolean(v);
            for (float[][] t : new float[][][]{b.tLand, b.tSea, b.seaIce})
                for (float[] r : t) for (float v : r) o.writeFloat(v);
        });
    }

    private GcmBoundary loadBoundary(double[] lat) {
        Path p = dir.resolve(BOUNDARY);
        if (!Files.exists(p)) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(p), 1 << 16))) {
            if (in.readInt() != FILE_VERSION || in.readLong() != seed || in.readInt() != WorldPlanet.version()) return null;
            int n = in.readInt();
            if (n != Gcm.NLON * Gcm.NLAT) return null;
            double[][] f = new double[6][n];
            for (double[] a : f) for (int i = 0; i < n; i++) a[i] = in.readDouble();
            boolean[] ice = new boolean[n];
            for (int i = 0; i < n; i++) ice[i] = in.readBoolean();
            float[][] tl = new float[GcmBoundary.NPENT][n], ts = new float[GcmBoundary.NPENT][n], si = new float[GcmBoundary.NPENT][n];
            for (float[][] t : new float[][][]{tl, ts, si}) for (float[] r : t) for (int i = 0; i < n; i++) r[i] = in.readFloat();
            return GcmBoundary.restore(Gcm.NLON, lat, f[0], f[1], f[2], f[3], ice, tl, ts, si, f[4], f[5]);
        } catch (IOException e) {
            LOG.warn("Planet GCM: unreadable boundary, it is built again ({})", e.toString());
            return null;
        }
    }
}
