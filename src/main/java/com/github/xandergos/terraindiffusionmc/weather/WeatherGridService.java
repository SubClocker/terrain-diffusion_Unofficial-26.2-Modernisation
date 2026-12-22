package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.weather.ClientPages.Column;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldCodec;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldIds;
import com.github.xandergos.terraindiffusionmc.weather.core.MicroField;
import com.github.xandergos.terraindiffusionmc.weather.core.MicroSample;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalView;
import com.github.xandergos.terraindiffusionmc.weather.core.TerrainIndices;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sends the regional weather around each player who asked for it ({@link WeatherGridRequest}) as a
 * grid of {@link #SIZE}² cells ({@link WeatherGridPayload}), every {@link #EVERY} ticks, reaching
 * as far as the player sees (Distant Horizons included) and at least {@link #CLOUD_REACH_M} metres,
 * since clouds and storms stay in sight far beyond the drawn terrain; and a coarse far grid as wide
 * as the simulated weather ({@link WeatherSim#RADIUS_M} each way) every {@link #FAR_EVERY} ticks,
 * for the weather on the horizon and on zoomed-out maps. A player who moved far (a teleport) gets
 * both at once. Players who never asked (no shader pack) get no legacy grid.
 *
 * <p>The atmosphere pages ({@code weather_grid5}, FINAL_ATMOSPHERE §9.4) go to EVERY client that can receive them:
 * AIR (96² fine cells around the player, every {@link #AIR_EVERY} ticks), FAR (128² cells over the regional sim's
 * reach, every {@link #FAR_EVERY} ticks) and TERRAIN (water kinds per 4×4 blocks, on moves of 256 blocks), each
 * XOR-deltaed against the previous page of its kind and deflated, with a keyframe every {@link #KEYFRAME_EVERY} pages.
 *
 * <p>Grids and pages are sampled and encoded on this service's own thread {@code td-weather-grid}; the legacy
 * simulation's steps run on {@link LegacyEngine}'s {@code td-weather-legacy}, which hands each queued step over
 * ({@link #stepQueued}). The jobs read the sim's published snapshot only, so they never see half a step; a grid or page
 * job still waits for the step that was queued before it (or is running when it is queued), so a grid due on a step tick
 * shows the new step and a grid after a teleport shows the spun-up sim, as when both ran on one thread. Everything is
 * sent from the server thread.
 */
public final class WeatherGridService {
    private static final Logger LOG = LoggerFactory.getLogger(WeatherGridService.class);
    /** Cells per side. */
    public static final int SIZE = 128;
    /** How far the grid reaches at least, in metres: storms stand out on the horizon from this far. */
    public static final double CLOUD_REACH_M = 40_000;
    /** Ticks between grids. */
    private static final int EVERY = 100;
    /** Bounds of the radius a client may ask for (blocks). */
    private static final int MIN_RADIUS = 512, MAX_RADIUS = 65536;

    private static final Map<UUID, Integer> RADIUS = new ConcurrentHashMap<>();
    /** Players whose grid is being sampled now (one at a time each). */
    private static final Set<UUID> BUSY = ConcurrentHashMap.newKeySet();
    /** Players who asked since their last grid: sent at the next tick, not after up to EVERY ticks. */
    private static final Set<UUID> FRESH = ConcurrentHashMap.newKeySet();
    /**
     * Where each player's last grid was centred and how far it reached (blocks): a player who
     * moved far from it (a teleport) gets a new grid at the next tick, not after up to EVERY ticks.
     */
    private static final Map<UUID, double[]> SENT = new ConcurrentHashMap<>();
    /** The same for the far grid ({@link WeatherGridPayload#FAR}), sent every {@link #FAR_EVERY} ticks. */
    private static final Map<UUID, double[]> SENT_FAR = new ConcurrentHashMap<>();
    private static final int FAR_EVERY = 400;
    /** Grids, pages and the micro-climate (§1.2 {@code td-weather-grid}). */
    private static final ExecutorService WORKER = daemon("td-weather-grid");

    private static ExecutorService daemon(String name) {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY + 1);
            return t;
        });
    }

    private WeatherGridService() {
    }

    /** The last step queued on {@code td-weather-legacy} (done when none). */
    private static volatile java.util.concurrent.Future<?> STEP = java.util.concurrent.CompletableFuture.completedFuture(null);
    /** How long a grid job waits for a step at most (a stuck step must not stall the pages forever). */
    private static final long STEP_WAIT_MS = 30_000;

    /** {@link LegacyEngine} queued a step of the legacy simulation (server thread): later grid jobs wait for it. */
    static void stepQueued(java.util.concurrent.Future<?> step) {
        STEP = step;
    }

    /** The step that a job queued now must wait for (server thread, at queueing time). */
    private static java.util.concurrent.Future<?> stepBefore() {
        return STEP;
    }

    /** Waits on td-weather-grid until that step has finished: the simulation is read only between steps. */
    private static void awaitStep(java.util.concurrent.Future<?> step) {
        if (step.isDone()) return;
        try {
            step.get(STEP_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException
                 | java.util.concurrent.CancellationException e) {   // cancelled: the engine stopped
            LOG.debug("Weather grid did not wait for the simulation step: {}", e.toString());
        }
    }

    /** Runs a job on {@code td-weather-grid} (the micro-climate engine shares it with the pages), after the step queued before it. */
    static void execute(Runnable job) {
        java.util.concurrent.Future<?> step = stepBefore();
        WORKER.execute(() -> {
            awaitStep(step);
            job.run();
        });
    }

    /** A request from a client (server thread). */
    public static void request(ServerPlayer player, int radiusBlocks) {
        UUID id = player.getUUID();
        if (WeatherGridRequest.isKeyframe(radiusBlocks)) {
            int kind = WeatherGridRequest.keyframeKind(radiusBlocks);
            PlayerPages pp = PAGES.get(id);
            if (pp == null || kind < 0 || kind >= PAGE_KINDS) return;
            long now = System.currentTimeMillis();
            if (now - pp.keyAskedAt[kind] < KEYFRAME_MIN_MS) return;   // at most one asked-for keyframe per kind every 4 s
            pp.keyAskedAt[kind] = now;
            pp.wantKey[kind] = true;
            return;
        }
        if (radiusBlocks <= 0) {
            RADIUS.remove(id);
            return;
        }
        int r = Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, radiusBlocks));
        Integer old = RADIUS.put(id, r);
        if (old == null || old != r) FRESH.add(id);
    }

    public static void forget(UUID player) {
        RADIUS.remove(player);
        FRESH.remove(player);
        SENT.remove(player);
        SENT_FAR.remove(player);
        PAGES.remove(player);
        BUSY.remove(player);
    }

    public static void clear() {
        RADIUS.clear();
        FRESH.clear();
        SENT.clear();
        SENT_FAR.clear();
        PAGES.clear();
        BUSY.clear();
        // the micro-climate's tiles and field belong to the world that stopped (singleplayer world switches)
        WeatherRuntime.microEngine().stop();
    }

    /** End of a server tick. */
    public static void tick(MinecraftServer server) {
        if (!WeatherService.isActive()) return;
        ServerLevel level = server.overworld();
        if (level == null) return;
        pagesTick(server, level);
        if (RADIUS.isEmpty()) return;
        long tick = level.getGameTime();
        boolean due = tick % EVERY == 0;
        for (ServerPlayer p : level.players()) {
            UUID id = p.getUUID();
            Integer radius = RADIUS.get(id);
            if (radius == null || BUSY.contains(id)) continue;
            double px = p.getX(), pz = p.getZ();
            double[] last = SENT.get(id), lastFar = SENT_FAR.get(id);
            boolean moved = last != null && Math.max(Math.abs(px - last[0]), Math.abs(pz - last[1])) > 0.25 * last[2];
            boolean fresh = FRESH.contains(id);
            boolean near = due || moved || fresh;
            boolean far = lastFar == null || fresh || tick % FAR_EVERY == 0
                    || Math.max(Math.abs(px - lastFar[0]), Math.abs(pz - lastFar[1])) > 0.15 * lastFar[2];
            if (!near && !far) continue;
            if (!ServerPlayNetworking.canSend(p, WeatherGridPayload.TYPE)) continue;
            FRESH.remove(id);
            BUSY.add(id);
            double mpb = WeatherService.metresPerBlock();
            int reach = (int) Math.min(MAX_RADIUS, Math.max(radius, Math.ceil(CLOUD_REACH_M / mpb)));
            int farReach = (int) Math.ceil(WeatherSim.RADIUS_M / mpb);
            if (near) SENT.put(id, new double[]{px, pz, reach});
            if (far) SENT_FAR.put(id, new double[]{px, pz, farReach});
            float day = WeatherService.dayPhase(level);
            int sea = HeightConverter.seaLevel();
            long queued = System.nanoTime();
            java.util.concurrent.Future<?> step = stepBefore();
            WORKER.execute(() -> {
                try {
                    awaitStep(step);
                    long t0 = System.nanoTime();
                    WeatherGridPayload nearGrid = near ? sample(WeatherGridPayload.NEAR, px, pz, reach, tick, day, sea) : null;
                    WeatherGridPayload farGrid = far ? sample(WeatherGridPayload.FAR, px, pz, farReach, tick, day, sea) : null;
                    if (LOG.isDebugEnabled()) {
                        LOG.debug("Weather grid{}{} at ({}, {}) tick {}: waited {} ms, sampled in {} ms",
                                near ? " near" : "", far ? " far" : "", (int) px, (int) pz, tick,
                                (t0 - queued) / 1_000_000, (System.nanoTime() - t0) / 1_000_000);
                    }
                    server.execute(() -> {
                        BUSY.remove(id);
                        ServerPlayer now = server.getPlayerList().getPlayer(id);
                        if (now != null && RADIUS.containsKey(id) && now.level() == server.overworld()) {
                            if (farGrid != null) ServerPlayNetworking.send(now, farGrid);
                            if (nearGrid != null) ServerPlayNetworking.send(now, nearGrid);
                        }
                    });
                } catch (Throwable t) {
                    BUSY.remove(id);
                    LOG.warn("Weather grid failed", t);
                }
            });
        }
    }

    /** The grid around block (x, z) reaching {@code radius} blocks each way. */
    static WeatherGridPayload sample(int page, double x, double z, int radius, long tick, float day, int seaLevel) {
        int cell = Math.max(16, (int) Math.ceil(2.0 * radius / SIZE / 16.0) * 16);
        int ox = Math.floorDiv((int) Math.floor(x), cell) * cell - SIZE / 2 * cell;
        int oz = Math.floorDiv((int) Math.floor(z), cell) * cell - SIZE / 2 * cell;
        int n = SIZE * SIZE;
        byte[] cloud = new byte[n], rain = new byte[n], thunder = new byte[n], temp = new byte[n];
        byte[] windU = new byte[n], windV = new byte[n];
        byte[] form = new byte[n], mid = new byte[n], high = new byte[n], lens = new byte[n];
        byte[] streets = new byte[n], open = new byte[n], waves = new byte[n];
        RegionalView view = WeatherRuntime.regional();
        boolean physical = view.source() <= 2;
        double mpb = WeatherService.metresPerBlock();
        RegionalSample r = new RegionalSample();
        for (int j = 0; j < SIZE; j++) {
            double bz = oz + (j + 0.5) * cell;
            for (int i = 0; i < SIZE; i++) {
                double bx = ox + (i + 0.5) * cell;
                int k = j * SIZE + i;
                if (physical) {   // the legacy grid filled from the physical view (§9.4: old ids filled from the new views)
                    view.sample(bx * mpb, bz * mpb, r);
                    cloud[k] = unit(r.cloudLow);
                    rain[k] = unit((float) Math.sqrt(Math.max(0f, r.precipMmH) / 8f));
                    thunder[k] = unit(r.thunder);
                    temp[k] = (byte) Math.max(0, Math.min(255, Math.round((r.t2C + 50f) * 2.55f)));
                    windU[k] = WeatherGridPayload.wind(r.u10);
                    windV[k] = WeatherGridPayload.wind(r.v10);
                    form[k] = unit(r.form);
                    mid[k] = unit(r.cloudMid);
                    high[k] = unit(r.cloudHigh);
                    lens[k] = unit(r.lens);
                    streets[k] = unit(r.streets);
                    open[k] = unit(r.openCells);
                    waves[k] = unit(r.waves);
                    continue;
                }
                WeatherModel.Sample s = WeatherService.sampleAt(bx, bz, tick, day);
                cloud[k] = unit(s.cloud());
                rain[k] = unit(s.rain());
                thunder[k] = unit(s.thunder());
                float t = WeatherService.groundTemperature(bx, bz, s);
                temp[k] = (byte) Math.max(0, Math.min(255, Math.round((t + 50f) * 2.55f)));
                windU[k] = WeatherGridPayload.wind(s.windU());
                windV[k] = WeatherGridPayload.wind(s.windV());
                form[k] = unit(s.form());
                mid[k] = unit(s.mid());
                high[k] = unit(s.high());
                lens[k] = unit(s.lens());
                streets[k] = unit(s.streets());
                open[k] = unit(s.open());
                waves[k] = unit(s.waves());
            }
        }
        // the legacy simulation moves its fields with the steering wind: they glide with it between grids (the base's
        // behaviour); fields of a physical view are anchored and only change by re-formation (§3.4)
        float[] drift = physical ? anchoredDrift(x, z, tick) : WeatherService.driftBlocksPerTick(tick);
        return new WeatherGridPayload(page, tick, ox, oz, cell, SIZE, (float) WeatherService.metresPerBlock(), seaLevel,
                drift[0], drift[1], cloud, rain, thunder, temp, windU, windV, form, mid, high, lens, streets, open, waves);
    }

    /** Length of the drift token of the legacy grid (blocks per tick): see {@link #anchoredDrift}. */
    static final float DRIFT_TOKEN = 0.002f;

    /**
     * The legacy grid's drift while a physical view fills it (§3.4, §9.4): the fields are anchored in world space and change only by re-formation
     * between grids, so they no longer slide. Today's readers take the direction of the upper wind from the drift
     * (cirrus streaks, anvils), so the drift is a token of {@link #DRIFT_TOKEN} blocks per tick along the high cloud
     * layer's wind: 0.2 block between two near grids, 0.8 between two far ones, i.e. anchored for every purpose.
     */
    static float[] anchoredDrift(double bx, double bz, long tick) {
        double mpb = WeatherService.metresPerBlock();
        float[] col = WeatherPayload2.blank();
        WeatherNet.column(bx * mpb, bz * mpb, tick, 0f, Float.NaN, Float.NaN, col);
        float[] uv = new float[2];
        ClientPages.Column.layerWind(col, ClientPages.LAYER_HIGH, mpb, HeightConverter.seaLevel(), uv);
        double len = Math.hypot(uv[0], uv[1]);
        if (!(len > 0.1)) return new float[]{0f, 0f};
        return new float[]{(float) (DRIFT_TOKEN * uv[0] / len), (float) (DRIFT_TOKEN * uv[1] / len)};
    }

    // ------------------------------------------------------------------
    // The atmosphere pages (weather_grid5, §9.4), to every client that can receive them
    // ------------------------------------------------------------------

    /** Page cadences (ticks), the AIR page's size (fine cells), the FAR and TERRAIN pages' sizes. */
    static final int AIR_EVERY = 100, AIR_CELLS = 96, FAR_CELLS = 128, TERRAIN_CELLS = 128, TERRAIN_BLOCKS = 4;
    /** A keyframe every this many pages of a kind; a TERRAIN page after a move of this many blocks. */
    static final int KEYFRAME_EVERY = 6, TERRAIN_MOVE = 256;
    /** Least time between two keyframes of a kind granted on a client's request (ms). */
    static final long KEYFRAME_MIN_MS = 4000;
    /**
     * The AIR page's origin snaps to this many fine cells, so a walking or riding player's successive pages stay aligned
     * and their XOR deltas stay small (a page shifted by a cell deltas about as large as a keyframe).
     */
    static final int AIR_ANCHOR_CELLS = 8;
    static final int PAGE_KINDS = 3;
    /** Lapse rate carrying a regional T2 from the cell's mean ground to a fine cell's ground (K/m). */
    static final float PAGE_LAPSE = -0.0065f;
    /** Bytes sent per page kind since start (P5). */
    static final AtomicLong[] PAGE_BYTES = {new AtomicLong(), new AtomicLong(), new AtomicLong()};

    /** One client's page state: last centres (server thread), delta bases (worker thread only), keyframe requests. */
    private static final class PlayerPages {
        volatile boolean busy;
        double[] air, far, terrain;
        final byte[][] base = new byte[PAGE_KINDS][];
        final int[] seq = new int[PAGE_KINDS], sinceKey = new int[PAGE_KINDS];
        final boolean[] wantKey = new boolean[PAGE_KINDS];
        /** When a keyframe of each kind was last granted on request (server thread). */
        final long[] keyAskedAt = new long[PAGE_KINDS];

        /** The payload of a raw page: XOR delta against the last one of its kind unless a keyframe is due. */
        WeatherGridPayload5 pack(int kind, byte[] raw) {
            byte[] b = base[kind];
            boolean key = b == null || b.length != raw.length || wantKey[kind] || sinceKey[kind] >= KEYFRAME_EVERY - 1;
            wantKey[kind] = false;
            int baseSeq = key ? 0 : seq[kind];
            byte[] packed = FieldCodec.deflate(key ? raw : FieldCodec.xorDelta(raw, b));
            seq[kind] = seq[kind] == Integer.MAX_VALUE - 1 ? 1 : seq[kind] + 1;
            sinceKey[kind] = key ? 0 : sinceKey[kind] + 1;
            base[kind] = raw;
            return new WeatherGridPayload5(kind, seq[kind], baseSeq, raw.length, packed);
        }
    }

    private static final Map<UUID, PlayerPages> PAGES = new ConcurrentHashMap<>();

    private static void pagesTick(MinecraftServer server, ServerLevel level) {
        if (level.players().isEmpty()) return;
        long tick = level.getGameTime();
        double mpb = WeatherService.metresPerBlock();
        int fine = TerrainIndices.cellBlocks(mpb);
        double airHalf = 0.5 * AIR_CELLS * fine;
        double farHalf = WeatherConfig.simRadiusKm() * 1000.0 / mpb;
        int sea = HeightConverter.seaLevel();
        for (ServerPlayer p : level.players()) {
            if (!ServerPlayNetworking.canSend(p, WeatherGridPayload5.TYPE)) continue;
            UUID id = p.getUUID();
            PlayerPages pp = PAGES.computeIfAbsent(id, k -> new PlayerPages());
            if (pp.busy) continue;
            double px = p.getX(), pz = p.getZ();
            boolean air = pp.air == null || tick % AIR_EVERY == 0 || moved(pp.air, px, pz) > 0.25 * airHalf
                    || pp.wantKey[FieldIds.PAGE_AIR];
            boolean far = pp.far == null || tick % FAR_EVERY == 0 || moved(pp.far, px, pz) > 0.15 * farHalf
                    || pp.wantKey[FieldIds.PAGE_FAR];
            boolean terrain = pp.terrain == null || moved(pp.terrain, px, pz) > TERRAIN_MOVE
                    || pp.wantKey[FieldIds.PAGE_TERRAIN];
            if (!air && !far && !terrain) continue;
            if (air) pp.air = new double[]{px, pz};
            if (far) pp.far = new double[]{px, pz};
            if (terrain) pp.terrain = new double[]{px, pz};
            pp.busy = true;
            float day = WeatherService.dayPhase(level);
            java.util.concurrent.Future<?> step = stepBefore();
            WORKER.execute(() -> {
                try {
                    awaitStep(step);
                    long t0 = System.nanoTime();
                    WeatherGridPayload5 farPage = far ? pp.pack(FieldIds.PAGE_FAR, farPage(px, pz, tick, day, mpb, sea).encode()) : null;
                    WeatherGridPayload5 airPage = air ? pp.pack(FieldIds.PAGE_AIR, airPage(px, pz, tick, day, mpb, sea, fine).encode()) : null;
                    WeatherGridPayload5 terPage = terrain ? pp.pack(FieldIds.PAGE_TERRAIN, terrainPage(px, pz, tick, mpb, sea).encode()) : null;
                    if (LOG.isDebugEnabled()) {
                        LOG.debug("Weather pages{}{}{} at ({}, {}): {} / {} / {} bytes in {} ms", far ? " far" : "", air ? " air" : "",
                                terrain ? " terrain" : "", (int) px, (int) pz, farPage == null ? 0 : farPage.packed().length,
                                airPage == null ? 0 : airPage.packed().length, terPage == null ? 0 : terPage.packed().length,
                                (System.nanoTime() - t0) / 1_000_000);
                    }
                    server.execute(() -> {
                        pp.busy = false;
                        ServerPlayer now = server.getPlayerList().getPlayer(id);
                        if (now == null || now.level() != server.overworld() || PAGES.get(id) != pp
                                || !ServerPlayNetworking.canSend(now, WeatherGridPayload5.TYPE)) {
                            PAGES.remove(id, pp);   // its bases are no longer the client's: start over with keyframes
                            return;
                        }
                        for (WeatherGridPayload5 page : new WeatherGridPayload5[]{terPage, farPage, airPage}) {
                            if (page == null) continue;
                            ServerPlayNetworking.send(now, page);
                            PAGE_BYTES[page.kind()].addAndGet(page.packed().length + 16);
                        }
                    });
                } catch (Throwable t) {
                    pp.busy = false;
                    PAGES.remove(id, pp);
                    LOG.warn("Weather pages failed", t);
                }
            });
        }
    }

    private static double moved(double[] last, double x, double z) {
        return Math.max(Math.abs(x - last[0]), Math.abs(z - last[1]));
    }

    /** A page's header around block (x, z): n×n cells of {@code cell} blocks, the origin snapped to the cell. */
    private static FieldCodec.Page header(int kind, double x, double z, int cell, int n, long tick, double mpb, int sea,
                                          RegionalView view) {
        FieldCodec.Page p = new FieldCodec.Page();
        p.kind = (byte) kind;
        p.gameTime = tick;
        p.weatherTime = view.weatherTime();
        p.generation = Math.max(view.generation(), WeatherRuntime.micro().generation());
        int snap = kind == FieldIds.PAGE_AIR ? AIR_ANCHOR_CELLS * cell : cell;
        p.originX = Math.floorDiv((int) Math.floor(x), snap) * snap - n / 2 * cell;
        p.originZ = Math.floorDiv((int) Math.floor(z), snap) * snap - n / 2 * cell;
        p.cellBlocks = cell;
        p.nx = p.nz = n;
        p.mpb = (float) mpb;
        p.seaLevel = sea;
        p.source = view.source();
        return p;
    }

    /**
     * The regional sample at block (bx, bz) for the pages: the view's, or, while the view is the B0 stub under legacy
     * physics (before WP1's legacy view), today's simulated weather laid over the stub's climatology (source 3).
     */
    static void regional(RegionalView view, double bx, double bz, long tick, float day, RegionalSample r, float[] scratch) {
        double mpb = WeatherService.metresPerBlock();
        view.sample(bx * mpb, bz * mpb, r);
        if (r.source >= 4 && WeatherService.isActive()) legacyOverlay(bx, bz, tick, day, r, scratch);
    }

    /** Today's weather at block (bx, bz) as a regional sample (source 3). */
    static void legacyOverlay(double bx, double bz, long tick, float day, RegionalSample r, float[] col) {
        double mpb = WeatherService.metresPerBlock();
        WeatherModel.Sample s = WeatherService.sampleAt(bx, bz, tick, day);
        float ground = legacyGround(bx * mpb, bz * mpb);
        if (!Float.isNaN(ground)) r.groundM = ground;
        float t = WeatherService.groundTemperature(bx, bz, s);
        double pHpa = Thermo.pressure(r.groundM);
        r.t2C = t;
        r.t2DailyMeanC = t - s.diurnal();
        r.q2 = (float) Thermo.qFromRh(s.humidity(), t, pHpa);
        java.util.Arrays.fill(col, Float.NaN);
        Column.legacy(col, s.windU(), s.windV(), r.groundM, t, (float) Thermo.dewPoint(t, s.humidity()));
        r.u850 = col[Column.U850];
        r.v850 = col[Column.V850];
        r.u500 = col[Column.U500];
        r.v500 = col[Column.V500];
        r.u250 = col[Column.U250];
        r.v250 = col[Column.V250];
        r.uBl = col[Column.U_BL];
        r.vBl = col[Column.V_BL];
        r.u10 = s.windU();
        r.v10 = s.windV();
        r.zJetM = col[Column.Z_JET];
        r.zTropM = col[Column.Z_TROP];
        r.blDepthM = col[Column.BL_DEPTH];
        r.cloudLow = s.cloud();
        r.cloudMid = s.mid();
        r.cloudHigh = s.high();
        r.cloudBaseM = col[Column.CLOUD_BASE_M];
        r.cloudTopM = r.cloudBaseM + 800f + 6000f * s.thunder();
        r.capCloud = 0f;
        r.fog = 0f;
        r.precipMmH = 8f * s.rain() * s.rain();
        r.thunder = s.thunder();
        r.freezingLevelM = r.groundM + Math.max(0f, t) / 0.0065f;
        r.form = s.form();
        r.streets = s.streets();
        r.openCells = s.open();
        r.waves = s.waves();
        r.lens = s.lens();
        r.anvil = 0f;
        r.source = 3;
    }

    static final double CLIMATE_CELL_M = HydroNetwork.CELL * WorldPipelineModelConfig.nativeResolution();

    /** The legacy weather's ground (m, the sea at its surface): WeatherService's climate blend of channel 0; NaN where unsolved. */
    static float legacyGround(double xM, double zM) {
        double u = zM / CLIMATE_CELL_M - 0.5, v = xM / CLIMATE_CELL_M - 0.5;   // rows follow z, columns x
        int a0 = (int) Math.floor(u), b0 = (int) Math.floor(v);
        double fa = u - a0, fb = v - b0;
        double sum = 0, wsum = 0;
        for (int da = 0; da <= 1; da++) {
            for (int db = 0; db <= 1; db++) {
                float[] c = LocalTerrainProvider.peekClimate(a0 + da, b0 + db);
                if (c == null) continue;
                double w = (da == 0 ? 1 - fa : fa) * (db == 0 ? 1 - fb : fb);
                sum += w * Math.max(0f, c[0]);
                wsum += w;
            }
        }
        return wsum > 1e-6 ? (float) (sum / wsum) : Float.NaN;
    }

    /** FAR (§9.4): the regional layer over the sim's reach, 128² cells (4.69 km at a 300 km radius). */
    static FieldCodec.Page farPage(double x, double z, long tick, float day, double mpb, int sea) {
        RegionalView view = WeatherRuntime.regional();
        int cell = Math.max(16, (int) Math.round(2.0 * WeatherConfig.simRadiusKm() * 1000.0 / FAR_CELLS / mpb));
        FieldCodec.Page p = header(FieldIds.PAGE_FAR, x, z, cell, FAR_CELLS, tick, mpb, sea, view);
        int n = p.size();
        float[] t2 = new float[n], td2 = new float[n], u10 = new float[n], v10 = new float[n], u850 = new float[n],
                v850 = new float[n], u500 = new float[n], v500 = new float[n], u250 = new float[n], v250 = new float[n],
                low = new float[n], mid = new float[n], high = new float[n], cap = new float[n], fog = new float[n],
                precip = new float[n], ptype = new float[n], thunder = new float[n], fzl = new float[n], form = new float[n],
                streets = new float[n], open = new float[n], waves = new float[n], lens = new float[n], anvil = new float[n],
                snow = new float[n], front = new float[n], theta = new float[n], gamma = new float[n], bl = new float[n],
                base = new float[n], top = new float[n], rhFree = new float[n], zg = new float[n];
        RegionalSample r = new RegionalSample();
        float[] scratch = Column.blank();
        for (int j = 0; j < p.nz; j++) {
            double bz = p.originZ + (j + 0.5) * cell;
            for (int i = 0; i < p.nx; i++) {
                double bx = p.originX + (i + 0.5) * cell;
                int k = i + j * p.nx;
                regional(view, bx, bz, tick, day, r, scratch);
                double pHpa = Thermo.pressure(r.groundM);
                double rh = Thermo.rh(r.q2, r.t2C, pHpa);
                t2[k] = r.t2C;
                td2[k] = (float) Thermo.dewPoint(r.t2C, rh);
                u10[k] = r.u10;
                v10[k] = r.v10;
                u850[k] = r.u850;
                v850[k] = r.v850;
                u500[k] = r.u500;
                v500[k] = r.v500;
                u250[k] = r.u250;
                v250[k] = r.v250;
                low[k] = r.cloudLow;
                mid[k] = r.cloudMid;
                high[k] = r.cloudHigh;
                cap[k] = r.capCloud;
                fog[k] = r.fog;
                precip[k] = r.precipMmH;
                ptype[k] = precipType(r, r.t2C, rh, pHpa);
                thunder[k] = r.thunder;
                fzl[k] = r.freezingLevelM;
                form[k] = r.form;
                streets[k] = r.streets;
                open[k] = r.openCells;
                waves[k] = r.waves;
                lens[k] = r.lens;
                anvil[k] = r.anvil;
                snow[k] = snowDepth(r, r.groundM, 1f);
                front[k] = r.frontType == 0 ? Float.NaN : r.frontDistKm;
                theta[k] = r.theta850K;
                gamma[k] = r.gammaThetaKPerKm;
                bl[k] = r.blDepthM;
                base[k] = r.cloudBaseM;
                top[k] = r.cloudTopM;
                rhFree[k] = r.rhFree;
                zg[k] = r.groundM;
            }
        }
        p.add(FieldIds.T2, FieldIds.ENC_INT16, 0.01f, 0f, t2).add(FieldIds.TD2, FieldIds.ENC_INT16, 0.01f, 0f, td2)
                .add(FieldIds.U10, FieldIds.ENC_INT8, 0.5f, 0f, u10).add(FieldIds.V10, FieldIds.ENC_INT8, 0.5f, 0f, v10)
                .add(FieldIds.U850, FieldIds.ENC_INT8, 0.5f, 0f, u850).add(FieldIds.V850, FieldIds.ENC_INT8, 0.5f, 0f, v850)
                .add(FieldIds.U500, FieldIds.ENC_INT8, 0.5f, 0f, u500).add(FieldIds.V500, FieldIds.ENC_INT8, 0.5f, 0f, v500)
                .add(FieldIds.U250, FieldIds.ENC_INT8, 1f, 0f, u250).add(FieldIds.V250, FieldIds.ENC_INT8, 1f, 0f, v250)
                .add(FieldIds.CLOUD_LOW, FieldIds.ENC_UINT8, UNIT, 0f, low).add(FieldIds.CLOUD_MID, FieldIds.ENC_UINT8, UNIT, 0f, mid)
                .add(FieldIds.CLOUD_HIGH, FieldIds.ENC_UINT8, UNIT, 0f, high).add(FieldIds.CAP, FieldIds.ENC_UINT8, UNIT, 0f, cap)
                .add(FieldIds.FOG, FieldIds.ENC_UINT8, UNIT, 0f, fog).add(FieldIds.PRECIP, FieldIds.ENC_LOG2, PRECIP_SCALE, 0f, precip)
                .add(FieldIds.PTYPE, FieldIds.ENC_BITS3, 1f, 0f, ptype).add(FieldIds.THUNDER, FieldIds.ENC_UINT8, UNIT, 0f, thunder)
                .add(FieldIds.FREEZING_LEVEL, FieldIds.ENC_UINT8, 50f, 0f, fzl).add(FieldIds.FORM, FieldIds.ENC_UINT8, UNIT, 0f, form)
                .add(FieldIds.STREETS, FieldIds.ENC_UINT8, UNIT, 0f, streets).add(FieldIds.OPEN, FieldIds.ENC_UINT8, UNIT, 0f, open)
                .add(FieldIds.WAVES, FieldIds.ENC_UINT8, UNIT, 0f, waves).add(FieldIds.LENS, FieldIds.ENC_UINT8, UNIT, 0f, lens)
                .add(FieldIds.ANVIL, FieldIds.ENC_UINT8, UNIT, 0f, anvil).add(FieldIds.SNOW_DEPTH, FieldIds.ENC_LOG2, SNOW_SCALE, 0f, snow)
                .add(FieldIds.FRONT, FieldIds.ENC_INT8, 4f, 0f, front)
                .add(FieldIds.THETA850, FieldIds.ENC_INT16, 0.01f, 300f, theta).add(FieldIds.GAMMA_THETA, FieldIds.ENC_INT8, 0.05f, 3f, gamma)
                .add(FieldIds.BL_DEPTH, FieldIds.ENC_UINT8, 20f, 0f, bl).add(FieldIds.CLOUD_BASE, FieldIds.ENC_INT16, 1f, 0f, base)
                .add(FieldIds.CLOUD_TOP, FieldIds.ENC_UINT8, 100f, 0f, top).add(FieldIds.RH_FREE, FieldIds.ENC_UINT8, UNIT, 0f, rhFree)
                .add(FieldIds.ZG, FieldIds.ENC_INT16, 1f, 0f, zg);
        return p;
    }

    /** AIR (§9.4): the fine (MicroTerrain) cells, 96² around the player, regional + micro-climate. */
    static FieldCodec.Page airPage(double x, double z, long tick, float day, double mpb, int sea, int fine) {
        RegionalView view = WeatherRuntime.regional();
        MicroField micro = WeatherRuntime.micro();
        FieldCodec.Page p = header(FieldIds.PAGE_AIR, x, z, fine, AIR_CELLS, tick, mpb, sea, view);
        int n = p.size();
        float[] t2 = new float[n], td2 = new float[n], u10 = new float[n], v10 = new float[n], gust = new float[n],
                fog = new float[n], fogTop = new float[n], seaFog = new float[n], seaFogTop = new float[n], cu = new float[n],
                low = new float[n], mid = new float[n], high = new float[n], precip = new float[n], ptype = new float[n],
                snow = new float[n], shelter = new float[n], speedUp = new float[n], water = new float[n], zg = new float[n],
                waveHs = new float[n], waveTp = new float[n], waveDir = new float[n], depth = new float[n];
        RegionalSample r = new RegionalSample();
        MicroSample m = new MicroSample();
        float[] scratch = Column.blank();
        for (int j = 0; j < p.nz; j++) {
            double bz = p.originZ + (j + 0.5) * fine;
            for (int i = 0; i < p.nx; i++) {
                double bx = p.originX + (i + 0.5) * fine;
                int k = i + j * p.nx;
                regional(view, bx, bz, tick, day, r, scratch);
                micro.sample(bx * mpb, bz * mpb, m);
                float ground = Float.isNaN(m.groundM) ? r.groundM : m.groundM;
                float t = r.t2C + PAGE_LAPSE * (ground - r.groundM) + m.dT2K;
                double pHpa = Thermo.pressure(ground);
                double rh = Math.max(0.01, Math.min(1.0, Thermo.rh(r.q2, t, pHpa) + m.dRh));
                t2[k] = t;
                td2[k] = (float) Thermo.dewPoint(t, rh);
                u10[k] = r.u10 + m.du10;
                v10[k] = r.v10 + m.dv10;
                gust[k] = (float) Math.max(0.04, Math.min(0.45, 1.0 / Math.log(10.0 / Math.max(1e-4, m.z0M))));
                fog[k] = Math.max(r.fog, m.fog);
                fogTop[k] = Float.isFinite(r.fogTopM) && r.fog >= m.fog ? r.fogTopM : m.fogTopM;
                seaFog[k] = m.seaFog;
                seaFogTop[k] = m.seaFogTopM;
                cu[k] = m.cumulusLine;
                low[k] = r.cloudLow;
                mid[k] = r.cloudMid;
                high[k] = r.cloudHigh;
                precip[k] = r.precipMmH;
                ptype[k] = precipType(r, t, rh, pHpa);
                snow[k] = snowDepth(r, ground, m.snowFactor);
                shelter[k] = m.shelter;
                speedUp[k] = m.speedUpDS;
                water[k] = m.source >= 4 ? MicroTerrain.waterKindAt((int) Math.floor(bx), (int) Math.floor(bz)) : m.waterKind;
                zg[k] = ground;
                // the wind sea over the upwind fetch (the shaders' waves); unknown on sea and lakes outside the micro tile
                boolean open = water[k] == 1 || water[k] == 2;
                waveHs[k] = m.source >= 4 && open ? Float.NaN : m.waveHs;
                waveTp[k] = m.source >= 4 && open ? Float.NaN : m.wavePeriodS;
                waveDir[k] = m.source >= 4 ? Float.NaN : m.waveDirDeg;
                depth[k] = MicroTerrain.waterDepthAt(p.originX + i * fine, p.originZ + j * fine, fine);
            }
        }
        p.add(FieldIds.T2, FieldIds.ENC_INT16, 0.01f, 0f, t2).add(FieldIds.TD2, FieldIds.ENC_INT16, 0.01f, 0f, td2)
                .add(FieldIds.U10, FieldIds.ENC_INT8, AIR_WIND_SCALE, 0f, u10).add(FieldIds.V10, FieldIds.ENC_INT8, AIR_WIND_SCALE, 0f, v10)
                .add(FieldIds.GUST_I, FieldIds.ENC_UINT8, 0.002f, 0f, gust)
                .add(FieldIds.FOG, FieldIds.ENC_UINT8, UNIT, 0f, fog).add(FieldIds.FOG_TOP, FieldIds.ENC_INT16, 1f, 0f, fogTop)
                .add(FieldIds.SEA_FOG, FieldIds.ENC_UINT8, UNIT, 0f, seaFog).add(FieldIds.SEA_FOG_TOP, FieldIds.ENC_INT16, 1f, 0f, seaFogTop)
                .add(FieldIds.CU_LINE, FieldIds.ENC_UINT8, UNIT, 0f, cu)
                .add(FieldIds.CLOUD_LOW, FieldIds.ENC_UINT8, UNIT, 0f, low).add(FieldIds.CLOUD_MID, FieldIds.ENC_UINT8, UNIT, 0f, mid)
                .add(FieldIds.CLOUD_HIGH, FieldIds.ENC_UINT8, UNIT, 0f, high)
                .add(FieldIds.PRECIP, FieldIds.ENC_LOG2, PRECIP_SCALE, 0f, precip).add(FieldIds.PTYPE, FieldIds.ENC_BITS3, 1f, 0f, ptype)
                .add(FieldIds.SNOW_DEPTH, FieldIds.ENC_LOG2, SNOW_SCALE, 0f, snow)
                .add(FieldIds.SHELTER, FieldIds.ENC_UINT8, UNIT, 0f, shelter).add(FieldIds.SPEED_UP, FieldIds.ENC_UINT8, 0.004f, 0f, speedUp)
                .add(FieldIds.WATER_KIND, FieldIds.ENC_BITS3, 1f, 0f, water).add(FieldIds.ZG, FieldIds.ENC_INT16, 1f, 0f, zg)
                .add(FieldIds.WAVE_HS, FieldIds.ENC_LOG2, 0.12f, 0f, waveHs).add(FieldIds.WAVE_TP, FieldIds.ENC_LOG2, 0.1f, 0f, waveTp)
                .add(FieldIds.WAVE_DIR, FieldIds.ENC_INT8, 1.5f, 0f, waveDir)
                .add(FieldIds.WATER_DEPTH, FieldIds.ENC_INT16, 0.1f, 0f, depth);
        return p;
    }

    /** TERRAIN (§9.4): the water kind per 4×4 blocks, 128² entries (512 blocks) around the player. */
    static FieldCodec.Page terrainPage(double x, double z, long tick, double mpb, int sea) {
        RegionalView view = WeatherRuntime.regional();
        MicroField micro = WeatherRuntime.micro();
        // the origin snapped to 64 blocks so small moves keep the geometry (and the delta)
        FieldCodec.Page p = header(FieldIds.PAGE_TERRAIN, Math.floorDiv((int) Math.floor(x), 64) * 64,
                Math.floorDiv((int) Math.floor(z), 64) * 64, TERRAIN_BLOCKS, TERRAIN_CELLS, tick, mpb, sea, view);
        float[] water = new float[p.size()];
        for (int j = 0; j < p.nz; j++) {
            for (int i = 0; i < p.nx; i++) {
                water[i + j * p.nx] = micro.source() >= 4 ? MicroTerrain.waterKindAt(p.originX + i * TERRAIN_BLOCKS, p.originZ + j * TERRAIN_BLOCKS)
                        : micro.waterKind(p.originX + i * TERRAIN_BLOCKS, p.originZ + j * TERRAIN_BLOCKS);
            }
        }
        return p.add(FieldIds.WATER_KIND, FieldIds.ENC_BITS3, 1f, 0f, water);
    }

    /** uint8 0..1 in 254 steps; precipitation (mm/h) and snow depth (m) scales of the log2 coding; AIR wind steps (m/s). */
    static final float UNIT = 1f / 254f, PRECIP_SCALE = 0.5f, SNOW_SCALE = 0.02f, AIR_WIND_SCALE = 0.4f;

    /** Precipitation type at T, RH (the shared wet-bulb rule; the regional warm nose and cold layer included). */
    private static float precipType(RegionalSample r, float tC, double rh, double pHpa) {
        if (!(r.precipMmH > 0.05f)) return Thermo.NONE;
        double tw = Thermo.wetBulb(tC, rh, pHpa);
        return Thermo.precipType(r.precipMmH, tw, tC, r.warmNoseKm, r.coldLayerKm, false);
    }

    /** Snow depth (m) at a ground height: the regional snowpack band nearest it, at 250 kg/m³, times the micro factor. */
    private static float snowDepth(RegionalSample r, float groundM, float factor) {
        int best = 0;
        float bestD = Float.MAX_VALUE;
        for (int b = 0; b < 4; b++) {
            float d = Math.abs(r.bandHeightM[b] - groundM);
            if (d < bestD) {
                bestD = d;
                best = b;
            }
        }
        float swe = r.sweMm[best];
        return Float.isNaN(swe) ? 0f : Math.max(0f, swe / 250f * (Float.isNaN(factor) ? 1f : factor));
    }

    private static byte unit(float v) {
        return (byte) Math.max(0, Math.min(255, Math.round(v * 255f)));
    }
}
