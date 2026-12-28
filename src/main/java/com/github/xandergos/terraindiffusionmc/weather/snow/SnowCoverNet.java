package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Tells every player in the overworld how deep the snow around lies ({@link SnowCoverPayload}), when it has changed. Server thread. */
public final class SnowCoverNet {
    /** Ticks between two looks at the snow around a player. */
    private static final int EVERY = 40;
    /** What each player was told last. */
    private static final Map<UUID, SnowCoverPayload> TOLD = WorldCaches.kept(new HashMap<>());

    private SnowCoverNet() {
    }

    public static void init() {
        PayloadTypeRegistry.clientboundPlay().register(SnowCoverPayload.TYPE, SnowCoverPayload.CODEC);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> TOLD.remove(handler.player.getUUID()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> TOLD.remove(handler.player.getUUID()));
        ServerTickEvents.END_SERVER_TICK.register(SnowCoverNet::tick);
    }

    private static void tick(MinecraftServer server) {
        ServerLevel level = server.overworld();
        if (level == null || level.getGameTime() % EVERY != 0 || !WeatherService.isActive()) return;
        SnowSource snow = Snowpack.source();
        int view = server.getPlayerList().getViewDistance();
        for (ServerPlayer p : level.players()) {
            if (!ServerPlayNetworking.canSend(p, SnowCoverPayload.TYPE)) continue;
            SnowCoverPayload now = around(snow, p.getX(), p.getY(), p.getZ(), 16.0 * (view + 1)), was = TOLD.get(p.getUUID());
            if (now == null || now.like(was)) continue;
            TOLD.put(p.getUUID(), now);
            ServerPlayNetworking.send(p, now);
        }
    }

    /** The snow within {@code far} blocks of a place, or null while it is not all known. */
    static SnowCoverPayload around(SnowSource snow, double x, double y, double z, double far) {
        float mpb = (float) WeatherService.metresPerBlock();
        int sea = HeightConverter.seaLevel(), i0 = first((x - far) * mpb), j0 = first((z - far) * mpb);
        int ni = Math.min(SnowCoverPayload.SIDE_MAX, first((x + far) * mpb) + 2 - i0), nj = Math.min(SnowCoverPayload.SIDE_MAX, first((z + far) * mpb) + 2 - j0);
        // four hundred metres up and down, moved in steps of two hundred
        int n = SnowCoverPayload.HEIGHTS, k0 = Math.max(SnowNode.K_MIN, Math.min(SnowNode.K_MAX - n, SnowNode.bandBelow((y - sea) * mpb) / 2 * 2 - n / 2));
        short[] mm = new short[ni * nj * n], tenths = new short[ni * nj * 2];
        SnowSource.Snow s = new SnowSource.Snow();
        for (int q = 0; q < ni * nj; q++) {
            for (int k = 0; k < n; k++) {
                if (!snow.at((i0 + q % ni + 0.5) * SnowNode.SPACING_M, (j0 + q / ni + 0.5) * SnowNode.SPACING_M, (k0 + k) * SnowNode.BAND_M, s)
                        && snow != SnowSource.NONE) return null;
                mm[q * n + k] = s.depthM < SnowField.SHOWS_M ? 0 : (short) Math.min(SnowCoverPayload.DEEPEST_MM, Math.round(1000 * s.depthM));
            }
            for (int k = 0; k < 2; k++) {
                float t = WeatherService.groundTemperatureAt(BlockPos.containing((i0 + q % ni + 0.5) * SnowNode.SPACING_M / mpb,
                        sea + (double) (k0 + k * (n - 1)) * SnowNode.BAND_M / mpb, (j0 + q / ni + 0.5) * SnowNode.SPACING_M / mpb), 0f);
                if (Float.isNaN(t)) return null;
                tenths[2 * q + k] = (short) Math.round(10 * t);
            }
        }
        return new SnowCoverPayload(mpb, sea, i0, j0, ni, nj, k0, n, mm, tenths);
    }

    /** The grid's point at or before a place (world metres). */
    private static int first(double m) {
        return (int) Math.floor(m / SnowNode.SPACING_M - 0.5);
    }
}
