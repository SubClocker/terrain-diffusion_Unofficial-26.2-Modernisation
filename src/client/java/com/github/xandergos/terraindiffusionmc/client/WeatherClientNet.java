package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherPayload2;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * The atmosphere's network side on the client (FINAL_ATMOSPHERE §9.4, WP3): receivers of the new weather payloads.
 * Fabric runs play-payload receivers on the client thread, so the client state is swapped there.
 */
public final class WeatherClientNet {
    private WeatherClientNet() {}

    /** Called once from {@code TerrainDiffusionMcClient.onInitializeClient}, after the weather receiver. */
    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(WeatherPayload2.TYPE, (payload, context) -> ClientWeather.receive2(payload));
    }
}
