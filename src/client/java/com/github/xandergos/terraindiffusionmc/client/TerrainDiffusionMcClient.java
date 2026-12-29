package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.client.shader.ShaderPackSetup;
import com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherPayload;
import net.fabricmc.api.ClientModInitializer;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.PresetEditor;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Client-side initialization for Terrain Diffusion.
 *
 * <p>Registers a {@link PresetEditor} for the Terrain Diffusion world preset so
 * that the "Customize" button on the world-creation World tab becomes active and
 * opens {@link WorldScaleSettingsScreen} when clicked.
 *
 * <p>26.2: {@code PresetEditor.EDITORS} is a {@code static final} map in an
 * interface, initialised by vanilla via {@code Map.of(...)} (immutable). Java 25
 * blocks both {@code Field.set} and {@code MethodHandles.findStaticSetter} on
 * static final fields. We use {@code sun.misc.Unsafe.putObjectVolatile} with the
 * field's raw offset to bypass the final-field restriction and replace the map
 * with a mutable copy containing our editor entry. If that fails too, the mod
 * continues to work but the "Customize" button stays inactive.
 */
public class TerrainDiffusionMcClient implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger(TerrainDiffusionMcClient.class);

    public static final ResourceKey<WorldPreset> TERRAIN_DIFFUSION_PRESET_KEY =
            ResourceKey.create(Registries.WORLD_PRESET, Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "terrain_diffusion"));

    @Override
    public void onInitializeClient() {
        PresetEditor editor = (createWorldScreen, worldCreationContext) ->
                new WorldScaleSettingsScreen(createWorldScreen);
        registerPresetEditor(editor);
        WorldLeft.init();
        com.github.xandergos.terraindiffusionmc.client.trees.TreesClient.init();

        // regional weather: the server reports the weather where the player stands
        ClientWeather.setClientThread(Thread.currentThread());
        ClientPlayNetworking.registerGlobalReceiver(WeatherPayload.TYPE, (payload, context) -> ClientWeather.receive(payload));
        WeatherClientNet.init();
        com.github.xandergos.terraindiffusionmc.client.map.KnownSettlements.init();
        com.github.xandergos.terraindiffusionmc.client.map.KnownNames.init();
        com.github.xandergos.terraindiffusionmc.client.sun.ClientSky.init();
        // short grass on the ground and shaggy leaves on the trees, drawn only
        com.github.xandergos.terraindiffusionmc.client.foliage.FoliageDetail.init();
        com.github.xandergos.terraindiffusionmc.client.smooth.SmoothDrawing.init();
        // rivers' currents from a server that runs elsewhere (a player's movement is worked out by its own client)
        ClientPlayNetworking.registerGlobalReceiver(com.github.xandergos.terraindiffusionmc.world.RiverFlowPayload.TYPE,
                (payload, context) -> com.github.xandergos.terraindiffusionmc.world.RiverFlowSync.receive(payload));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                com.github.xandergos.terraindiffusionmc.world.RiverFlowSync.reset());
        // farming: the soil and crop verdict under the crosshair, one line of the weather HUD
        FarmHud.init();
        // the world's calendar offset (start month, /td-date): the calendar, sun and seasons follow it
        ClientPlayNetworking.registerGlobalReceiver(com.github.xandergos.terraindiffusionmc.weather.CalendarPayload.TYPE,
                (payload, context) -> {
                    com.github.xandergos.terraindiffusionmc.weather.Season.setOffsetDays(payload.offsetDays());
                    CalendarHud.markOffsetKnown();
                });
        // a remote server's calendar starts from 0 until its offset arrives (the HUD waits for it); with the
        // integrated server the offset is already set (one JVM), and nothing here touches it while that server
        // stops: it resets its own at SERVER_STOPPED
        ClientPlayConnectionEvents.INIT.register((handler, client) -> {
            if (client.hasSingleplayerServer()) {
                CalendarHud.markOffsetKnown();
            } else {
                com.github.xandergos.terraindiffusionmc.weather.Season.setOffsetDays(0L);
                CalendarHud.awaitOffset();
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level != null && !client.isPaused()) {
                long clock = client.level.getOverworldClockTime();
                // the ground dries and the dew burns off under the sun the player sees (the climate sun where it rules)
                double sunSin = client.player != null
                        && com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun.active(client.level)
                        ? com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun.sunAt(client.level, clock,
                                client.player.getX(), client.player.getZ()).dirY()
                        : ClientWeather.vanillaSunSin(clock);
                // (/tick freeze: the clouds stand, as everything does)
                ClientWeather.holdClouds(!client.level.tickRateManager().runsNormally());
                ClientWeather.tick(clock, sunSin);
            }
            // the wind heard where the player stands; leaves, grass, sand, rivers, falls and surf from their places (#72)
            com.github.xandergos.terraindiffusionmc.client.ambient.SoundPhysicsLink.tick(client);
            com.github.xandergos.terraindiffusionmc.client.ambient.AmbientSoundHandler.tick(client);
            if (!client.isPaused()) WindHazardClient.tick(client);   // wind hazards (#74): movement flag, eyes
            // rain, snow and falling leaves in the wind (#67)
            if (!client.isPaused()) com.github.xandergos.terraindiffusionmc.client.weather.PrecipSlant.tick(client);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            ClientWeather.reset();
            com.github.xandergos.terraindiffusionmc.client.ambient.AmbientSoundHandler.reset();
            WindHazardClient.reset();
            com.github.xandergos.terraindiffusionmc.client.weather.PrecipSlant.reset();
            com.github.xandergos.terraindiffusionmc.client.tint.TintField.reset();
        });
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            com.github.xandergos.terraindiffusionmc.client.ambient.AmbientScanner.forget(chunk.getPos());
            com.github.xandergos.terraindiffusionmc.client.tint.TintField.onChunkUnload(chunk);
        });
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            com.github.xandergos.terraindiffusionmc.client.ambient.AmbientScanner.forget(chunk.getPos());
            // smooth biome colours: this chunk's biomes, and a refresh of the colours around it
            com.github.xandergos.terraindiffusionmc.client.tint.TintField.onChunkLoad(level, chunk);
        });
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) ->
                com.github.xandergos.terraindiffusionmc.client.ambient.AmbientCommand.register(dispatcher));
        // planet worlds: whether the world is one, and the hold after a wrap over an edge
        PlanetClient.init();
        // the weather to shader packs (Iris, Distant Horizons, Photon)
        WeatherShaderBridge.init();
        com.github.xandergos.terraindiffusionmc.client.curve.WorldCurvature.init();
        com.github.xandergos.terraindiffusionmc.client.far.FarView.init();
        com.github.xandergos.terraindiffusionmc.client.cubic.SodiumWindow.init();
        com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.init();
        com.github.xandergos.terraindiffusionmc.client.storm.LightningClient.init();
        ClientSettings.load();
        com.github.xandergos.terraindiffusionmc.client.settings.OptionValues.init();
        ShaderPackSetup.atStartup();   // the packs in place before Iris loads one

        // the weather display left of the hotbar, its settings, and keys for both (unbound by default)
        HudElementRegistry.attachElementBefore(VanillaHudElements.HOTBAR,
                Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "weather"), new WeatherHud());
        // after the hotbar, so the weather display (drawn before it) has placed itself
        ClientBody.init();
        HudElementRegistry.attachElementAfter(VanillaHudElements.ARMOR_BAR,
                Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "body"), new BodyHud());
        // frost, heat and dark-edge overlays of body temperature (#70), with vanilla's camera overlays
        HudElementRegistry.attachElementAfter(VanillaHudElements.MISC_OVERLAYS,
                Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "body_fx"), new BodyFxHud());
        // wind in the eyes (#74), right after the body overlays
        WindHazardClient.init();
        HudElementRegistry.attachElementAfter(Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "body_fx"),
                Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "wind_fx"), new WindFxHud());
        HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR,
                Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "calendar"), new CalendarHud());
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "main"));
        KeyMapping toggleDisplay = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.terrain-diffusion-mc.toggle_weather_display", InputConstants.UNKNOWN.getValue(), category));
        KeyMapping openSettings = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.terrain-diffusion-mc.open_settings", InputConstants.UNKNOWN.getValue(), category));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggleDisplay.consumeClick()) ClientSettings.setWeatherDisplay(!ClientSettings.weatherDisplay());
            while (openSettings.consumeClick()) {
                client.gui.setScreen(new TerrainDiffusionSettingsScreen(client.gui.screen()));
            }
        });
    }

    /**
     * Replaces the immutable {@link PresetEditor#EDITORS} map with a mutable copy
     * containing our editor entry, using {@code sun.misc.Unsafe} to bypass the
     * static-final field write restriction in Java 25.
     */
    @SuppressWarnings("unchecked")
    private void registerPresetEditor(PresetEditor editor) {
        try {
            Field editorsField = PresetEditor.class.getDeclaredField("EDITORS");
            editorsField.setAccessible(true);

            Map<Optional<ResourceKey<WorldPreset>>, PresetEditor> original =
                    (Map<Optional<ResourceKey<WorldPreset>>, PresetEditor>) editorsField.get(null);

            Map<Optional<ResourceKey<WorldPreset>>, PresetEditor> mutable = new HashMap<>(original);
            mutable.put(Optional.of(TERRAIN_DIFFUSION_PRESET_KEY), editor);

            // sun.misc.Unsafe bypasses the static-final field write restriction.
            // This is the same mechanism used by serialization frameworks and
            // works reliably across Java versions including 25.
            Object unsafe = getUnsafe();
            if (unsafe != null) {
                Object base = unsafe.getClass().getMethod("staticFieldBase", Field.class).invoke(unsafe, editorsField);
                long offset = (long) unsafe.getClass().getMethod("staticFieldOffset", Field.class).invoke(unsafe, editorsField);
                unsafe.getClass().getMethod("putObjectVolatile", Object.class, long.class, Object.class)
                      .invoke(unsafe, base, offset, mutable);
                LOG.info("Registered Terrain Diffusion PresetEditor (customize button enabled)");
            } else {
                LOG.warn("sun.misc.Unsafe unavailable; customize button will be inactive");
            }
        } catch (Throwable t) {
            LOG.warn("Could not register Terrain Diffusion PresetEditor; customize button will be inactive", t);
        }
    }

    /**
     * Obtains the {@code sun.misc.Unsafe} singleton via reflection.
     */
    private Object getUnsafe() {
        try {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            return theUnsafe.get(null);
        } catch (Throwable t) {
            return null;
        }
    }
}
