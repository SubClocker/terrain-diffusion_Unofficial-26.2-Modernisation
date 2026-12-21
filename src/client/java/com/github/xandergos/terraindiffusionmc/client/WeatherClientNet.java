package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherCellsPayload;
import com.github.xandergos.terraindiffusionmc.weather.WeatherRuntime;
import com.github.xandergos.terraindiffusionmc.weather.WeatherGridPayload5;
import com.github.xandergos.terraindiffusionmc.weather.WeatherGridRequest;
import com.github.xandergos.terraindiffusionmc.weather.WeatherPayload2;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldCodec;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The atmosphere's network side on the client (FINAL_ATMOSPHERE §9.4, §1.2, WP3): receivers of {@code weather2} and
 * {@code weather_grid5}. Pages are inflated, un-deltaed and decoded on the {@code td-weather-client} thread, which alone
 * holds the delta bases, and swapped in on the client thread. A page whose base this client does not hold is dropped
 * and a keyframe of its kind asked for (at most once per {@link #KEYFRAME_RETRY_MS} ms).
 */
public final class WeatherClientNet {
    private static final Logger LOG = LoggerFactory.getLogger(WeatherClientNet.class);
    private static final int KINDS = 3, MAX_CELLS = 256 * 256;
    private static final long KEYFRAME_RETRY_MS = 2000;

    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "td-weather-client");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });
    /** Delta bases and their numbers per page kind (decoder thread only). */
    private static final byte[][] BASE = new byte[KINDS][];
    private static final int[] BASE_SEQ = new int[KINDS];
    /** When a keyframe of each kind was last asked for (client thread). */
    private static final long[] ASKED = new long[KINDS];

    private WeatherClientNet() {}

    /** Called once from {@code TerrainDiffusionMcClient.onInitializeClient}, after the weather receiver. */
    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(WeatherPayload2.TYPE, (payload, context) -> ClientWeather.receive2(payload));
        ClientPlayNetworking.registerGlobalReceiver(WeatherCellsPayload.TYPE, (payload, context) -> ClientWeather.receiveCells(payload));
        // where the player is, for the weather2-to-pages blend of ClientWeather.air (§9.2)
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player != null) {
                ClientWeather.observer(client.player.getX(), client.player.getEyeY(), client.player.getZ());
                if (client.level != null) {
                    ClientWeather.observerTop(client.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                            net.minecraft.util.Mth.floor(client.player.getX()), net.minecraft.util.Mth.floor(client.player.getZ())));
                }
            }
            // the pages describe the overworld: drop them on a dimension change (the server sends new ones on return)
            Object dim = client.level != null ? client.level.dimension() : null;
            if (dim != lastDimension) {
                if (lastDimension != null) {
                    ClientWeather.dropPages();
                    ClientWeather.forgetReports();
                }
                lastDimension = dim;
            }
        });
        // Biome#getTemperature for mod biomes on the client thread, from weather2 and the pages (NaN = keep vanilla's)
        WeatherRuntime.setClient(ClientWeather::mcTemperatureAt);
        ClientPlayNetworking.registerGlobalReceiver(WeatherGridPayload5.TYPE, (payload, context) -> {
            int epoch = ClientWeather.pageEpoch();
            DECODER.execute(() -> decode(payload, context.client(), epoch));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            lastDimension = null;
            DECODER.execute(() -> {
                java.util.Arrays.fill(BASE, null);
                java.util.Arrays.fill(BASE_SEQ, 0);
            });
        });
    }

    /** The dimension of the client's level at the last tick (client thread). */
    private static Object lastDimension;

    /** Decoder thread; {@code epoch} is the page epoch when the payload arrived. */
    private static void decode(WeatherGridPayload5 p, Minecraft client, int epoch) {
        int kind = p.kind();
        if (kind < 0 || kind >= KINDS) return;
        try {
            byte[] base = BASE[kind];
            if (!p.keyframe() && (base == null || BASE_SEQ[kind] != p.baseSeq() || base.length != p.rawLength())) {
                client.execute(() -> askKeyframe(kind));
                return;
            }
            byte[] raw = FieldCodec.inflate(p.packed(), p.rawLength());
            if (!p.keyframe()) raw = FieldCodec.xorDelta(raw, base);
            FieldCodec.Page page = FieldCodec.Page.decode(raw, null, MAX_CELLS);
            BASE[kind] = raw;
            BASE_SEQ[kind] = p.seq();
            client.execute(() -> {
                if (epoch != ClientWeather.pageEpoch()) return;
                ClientWeather.receivePage(page, epoch);
                // the map's fine-detail layer reads the AIR page from the store (kept whether or not shaders run)
                com.github.xandergos.terraindiffusionmc.client.map.WeatherMapLayers.pageArrived(page);
            });
        } catch (RuntimeException e) {
            BASE[kind] = null;
            LOG.debug("Weather page {} could not be read: {}", kind, e.toString());
            client.execute(() -> askKeyframe(kind));
        }
    }

    /** Client thread. */
    private static void askKeyframe(int kind) {
        long now = System.currentTimeMillis();
        if (now - ASKED[kind] < KEYFRAME_RETRY_MS) return;
        if (!ClientPlayNetworking.canSend(WeatherGridRequest.TYPE)) return;
        ASKED[kind] = now;
        ClientPlayNetworking.send(WeatherGridRequest.keyframe(kind));
    }
}
