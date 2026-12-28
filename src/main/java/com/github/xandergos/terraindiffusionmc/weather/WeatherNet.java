package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.ClientPages.Column;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * The atmosphere's network side on the server (FINAL_ATMOSPHERE §9.4, WP3): registers {@code weather2} and sends it to
 * every overworld player whose client knows it ({@code canSend}), every {@link #EVERY} ticks; registers
 * {@code weather_grid5}, whose pages WeatherGridService builds and sends to every client that can receive them. The
 * legacy {@code weather} payload keeps being sent by WeatherService, and the legacy {@code weather_grid4} by
 * WeatherGridService.
 */
public final class WeatherNet {
    private WeatherNet() {}

    /** Ticks between weather2 reports (§9.4: every 20 ticks). */
    static final int EVERY = 20;

    /** Called once by {@link WeatherBootstrap#init()}. */
    public static void init() {
        PayloadTypeRegistry.clientboundPlay().register(WeatherPayload2.TYPE, WeatherPayload2.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(WeatherGridPayload5.TYPE, WeatherGridPayload5.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(WeatherCellsPayload.TYPE, WeatherCellsPayload.CODEC);
        LightningService.init();
        com.github.xandergos.terraindiffusionmc.weather.snow.SnowCoverNet.init();
        ServerTickEvents.END_SERVER_TICK.register(WeatherNet::tick);
        // the micro-climate engine (idle unless weather.micro = diagnostic)
        WeatherRuntime.setMicroEngine(MicroEngine.INSTANCE);
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            if (WeatherRuntime.microEngine() == WeatherRuntime.NO_ENGINE) WeatherRuntime.setMicroEngine(MicroEngine.INSTANCE);
        });
    }

    private static void tick(MinecraftServer server) {
        if (!WeatherService.isActive()) return;
        ServerLevel level = server.overworld();
        if (level == null) return;
        LightningService.tick(server);
        if (level.getGameTime() % EVERY != 0) return;
        for (ServerPlayer p : level.players()) {
            if (!ServerPlayNetworking.canSend(p, WeatherPayload2.TYPE)) continue;
            ServerPlayNetworking.send(p, report(level, p));
            cells(level, p);
        }
        if (level.getGameTime() % 1200 == 0) HAD_CELLS.retainAll(level.players().stream().map(ServerPlayer::getUUID).toList());
    }

    /** Players whose last weather_cells1 was not empty (they get one empty report when their cells are gone). */
    private static final java.util.Set<java.util.UUID> HAD_CELLS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Radius of the cells reported to a player, m. */
    static final double CELLS_RADIUS_M = 100_000.0;

    /** weather_cells1 for a player: the regional view's cells within 100 km, nearest first, while there are any. */
    private static void cells(ServerLevel level, ServerPlayer p) {
        if (!ServerPlayNetworking.canSend(p, WeatherCellsPayload.TYPE)) return;
        double mpb = WeatherService.metresPerBlock(), x = p.getX() * mpb, z = p.getZ() * mpb;
        java.util.List<com.github.xandergos.terraindiffusionmc.weather.core.ConvCell> all =
                WeatherRuntime.regional().cells(x, z, CELLS_RADIUS_M);
        boolean had = HAD_CELLS.contains(p.getUUID());
        if (all.isEmpty() && !had) return;
        java.util.List<com.github.xandergos.terraindiffusionmc.weather.core.ConvCell> near = new java.util.ArrayList<>(all);
        near.sort(java.util.Comparator.comparingDouble(c -> (c.xM() - x) * (c.xM() - x) + (c.zM() - z) * (c.zM() - z)));
        if (near.size() > WeatherCellsPayload.MAX_CELLS) near = near.subList(0, WeatherCellsPayload.MAX_CELLS);
        ServerPlayNetworking.send(p, new WeatherCellsPayload(level.getGameTime(), java.util.List.copyOf(near)));
        if (near.isEmpty()) HAD_CELLS.remove(p.getUUID());
        else HAD_CELLS.add(p.getUUID());
    }

    /** weather2 for a player: its Air and AirDetail subset from WeatherService, the column from the regional view. */
    static WeatherPayload2 report(ServerLevel level, ServerPlayer p) {
        double mpb = WeatherService.metresPerBlock();
        int sea = HeightConverter.seaLevel();
        double x = p.getX(), z = p.getZ();
        WeatherService.AirDetail d = WeatherService.airDetail(level, x, p.getEyeY(), z);
        WeatherService.Air a = d.air();
        float[] v = WeatherPayload2.blank();
        v[Column.TEMP] = a.tempC();
        v[Column.RH] = a.humidity();
        v[Column.WIND_U] = a.windU();
        v[Column.WIND_V] = a.windV();
        v[Column.GUST_I] = a.gustiness();
        v[Column.CLOUD] = a.cloudCover();
        v[Column.LOW] = a.lowCloud();
        v[Column.PRECIP] = a.precipRate();
        v[Column.PTYPE] = a.precipType();
        v[Column.SUN_ALT] = a.sunAltitudeDeg();
        v[Column.BEAM] = a.directBeam();
        v[Column.DIFFUSE] = a.diffuse();
        v[Column.YEAR_PHASE] = a.yearPhase();
        v[Column.DEW] = d.dewPointC();
        v[Column.WET_BULB] = d.wetBulbC();
        v[Column.FREE_U] = d.freeU();
        v[Column.FREE_V] = d.freeV();
        v[Column.LOWCLOUD_U] = d.lowCloudU();
        v[Column.LOWCLOUD_V] = d.lowCloudV();
        v[Column.CLOUD_BASE_Y] = Column.y(d.cloudBaseY());
        v[Column.CLOUD_TOP_Y] = Column.y(d.cloudTopY());
        v[Column.FREEZING_Y] = Column.y(d.freezingLevelY());
        v[Column.FOG] = d.fog();
        v[Column.VISIBILITY] = d.visibilityM();
        v[Column.SNOW_DEPTH] = d.snowDepthM();
        v[Column.THUNDER] = d.thunder();
        v[Column.ACCUM] = d.accumMmPerGameSecond();
        v[Column.MID] = d.midCloud();
        v[Column.HIGH] = d.highCloud();
        v[Column.GUST_PEAK] = d.gustPeakFactor();
        v[Column.PRESSURE] = d.pressureHpa();
        v[Column.BELOW_GROUND] = d.belowGround() ? 1f : 0f;
        v[Column.SNOW_FRACTION] = d.snowFraction();
        v[Column.POOL_DK] = d.poolDeltaK();
        v[Column.MICRO_DK] = d.microDeltaK();
        v[Column.INDOOR] = com.github.xandergos.terraindiffusionmc.indoor.IndoorClimate.forPlayer(p);
        v[Column.BLOWING_SNOW] = d.blowingSnow();
        v[Column.SOIL_WET] = d.soilWetness();
        WindHazards.report(level, p, v);
        // the legacy column stands on the ground under the player (the heightmap, as the shader's cloud base), not on the
        // player's feet: climbing or flying must not speed up the clouds
        int bx = net.minecraft.util.Mth.floor(x), bz = net.minecraft.util.Mth.floor(z);
        // (where his land is not finished yet, as after a teleport, his feet have to do: the height would hold the server)
        int top = com.github.xandergos.terraindiffusionmc.world.Loaded.at(level, bx, bz)
                ? level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, bx, bz) : p.getBlockY();
        float groundAsl = (float) ((top - sea) * mpb);
        column(x * mpb, z * mpb, level.getGameTime(), groundAsl, a.tempC(), d.dewPointC(), v);
        return new WeatherPayload2(level.getGameTime(), (float) mpb, sea, d.source(), d.generation(), v);
    }

    /**
     * The column at world metres (xM, zM) into {@code v}: the regional view's when it has one (source ≤ 3), else (the
     * B0 stub view under legacy physics) {@link ClientPages.Column#legacy} from today's regional surface wind there.
     *
     * @param tick    game tick (the legacy weather is read at it)
     * @param groundM ground a.s.l. for the legacy column, m
     * @param tC      near-ground temperature for the legacy cloud base, °C
     * @param tdC     near-ground dew point, °C
     */
    static void column(double xM, double zM, long tick, float groundM, float tC, float tdC, float[] v) {
        RegionalSample r = SCRATCH.get();
        WeatherRuntime.regional().sample(xM, zM, r);
        if (r.source >= 4 && WeatherService.isActive()) {
            double mpb = WeatherService.metresPerBlock();
            WeatherModel.Sample s = WeatherService.sampleAt(xM / mpb, zM / mpb, tick, 0f);
            Column.legacy(v, s.windU(), s.windV(), groundM, tC, tdC);
            return;
        }
        v[Column.THETA850] = r.theta850K;
        v[Column.GAMMA_THETA] = r.gammaThetaKPerKm;
        v[Column.Z_TROP] = r.zTropM;
        v[Column.INV_BASE] = r.invBaseM;
        v[Column.INV_DTHETA] = r.invDThetaK;
        v[Column.RH_FREE] = r.rhFree;
        v[Column.U850] = r.u850;
        v[Column.V850] = r.v850;
        v[Column.U500] = r.u500;
        v[Column.V500] = r.v500;
        v[Column.U250] = r.u250;
        v[Column.V250] = r.v250;
        v[Column.Z_JET] = r.zJetM;
        v[Column.BL_DEPTH] = r.blDepthM;
        v[Column.CELL_T2] = r.t2C;
        v[Column.CELL_GROUND] = r.groundM;
        v[Column.U10] = r.u10;
        v[Column.V10] = r.v10;
        v[Column.U_BL] = r.uBl;
        v[Column.V_BL] = r.vBl;
        v[Column.CLOUD_BASE_M] = r.cloudBaseM;
        v[Column.SEA_FRACTION] = r.seaFraction;
        v[Column.PHI_EFF] = r.phiEffDeg;
    }

    private static final ThreadLocal<RegionalSample> SCRATCH = ThreadLocal.withInitial(RegionalSample::new);
}
