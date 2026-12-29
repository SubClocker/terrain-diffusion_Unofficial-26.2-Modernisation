package com.github.xandergos.terraindiffusionmc.client.shader;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.shader.waves.SeaSpectrum;
import com.github.xandergos.terraindiffusionmc.client.shader.waves.SeaStates;
import com.github.xandergos.terraindiffusionmc.client.shader.waves.SeaStateMemory;
import com.github.xandergos.terraindiffusionmc.client.shader.waves.SeaTiles;
import com.github.xandergos.terraindiffusionmc.client.storm.LightningClient;
import com.github.xandergos.terraindiffusionmc.weather.ClientPages;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherGridPayload;
import com.github.xandergos.terraindiffusionmc.weather.WeatherGridRequest;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import com.github.xandergos.terraindiffusionmc.client.map.WeatherMapLayers;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.FloatBuffer;

/**
 * Hands the regional weather to shader packs: the texture {@code uWeatherGridTex} and the
 * uniforms below, which Iris gives every program of the pack (gbuffers, shadow, Distant Horizons,
 * composite, final) once our mixins have added them. A pack that does not declare them is not
 * affected. Voxy's LOD programs get only what the pack's voxy.json lists: of these, the textures
 * and the float and vec3 uniforms (Voxy 0.2.19 leaves vec2 and vec4 uniforms out of its uniform
 * block). All heights are block y; all positions are world block coordinates
 * counted from uWorldOrigin.
 *
 * <table>
 *   <caption>Uniforms</caption>
 *   <tr><td>sampler2D uWeatherGridTex</td><td>RGBA32F, see {@link ClientWeatherGrid}</td></tr>
 *   <tr><td>vec3 uWorldOrigin</td><td>the place all positions are counted from ({@link WorldOrigin}): 0 within a million blocks of the middle, y always 0</td></tr>
 *   <tr><td>vec2 uWeatherGridOriginXZ</td><td>x, z of the texture's north-west corner, moving with the weather</td></tr>
 *   <tr><td>float uWeatherGridWorldSize</td><td>blocks the texture spans; 0 while there is no weather (fade to the pack's own)</td></tr>
 *   <tr><td>float uWorldScaleMetersPerBlock</td><td>metres per block, horizontally and vertically (5 at scale 6)</td></tr>
 *   <tr><td>float uCloudBaseAltitudeY, uCloudTopAltitudeY</td><td>cloud base and tropopause (G = 0 and G = 1)</td></tr>
 *   <tr><td>float uSeaLevelY</td><td>sea level</td></tr>
 *   <tr><td>float uDhRenderDistanceBlocks</td><td>how far the world is drawn (blocks): the farthest of Distant Horizons, Voxy and the view distance (the name predates Voxy support)</td></tr>
 *   <tr><td>vec2 uWindVector</td><td>mean open-air wind of the area around the player (not sheltered by the player's roof), m/s, x east, y = world z south</td></tr>
 *   <tr><td>float uWindGust</td><td>how far the gust now exceeds the mean wind, m/s</td></tr>
 *   <tr><td>vec3 uLightningFlashPos</td><td>where the last flash lit the cloud</td></tr>
 *   <tr><td>float uLightningFlashIntensity</td><td>its brightness now, 0..1</td></tr>
 *   <tr><td>sampler2D uLightningTex</td><td>RGBA32F, 16 x 2: the flashes now (up to 16), see {@link LightningClient#texels}</td></tr>
 *   <tr><td>float uLightningCount</td><td>how many texels of uLightningTex hold flashes (0: none)</td></tr>
 *   <tr><td>float uLightningAmbient</td><td>how much the flashes light the land around the player now, 0..3</td></tr>
 *   <tr><td>float uWeatherActive</td><td>1 when the world runs Terrain Diffusion's regional weather</td></tr>
 *   <tr><td>vec4 uWeatherHere</td><td>over the player: cloud (R), cloud tops (G), temperature degC, humidity 0..1</td></tr>
 *   <tr><td>vec2 uGroundWater</td><td>the ground around the player: x how wet its surfaces are 0..1, y how full the puddles are 0..1 (0 while frozen); both dry after the rain, see {@link ClientWeather#groundWet}</td></tr>
 *   <tr><td>vec2 uCloudDriftXZ</td><td>how far the clouds have drifted (blocks), to move cloud noise with them: the low layer</td></tr>
 *   <tr><td>vec2 uCloudDriftVel</td><td>how fast the low layer drifts now (blocks per second)</td></tr>
 *   <tr><td>vec2 uCloudDriftMidXZ, uCloudDriftHighXZ</td><td>the same as uCloudDriftXZ for the middle and the high layer, each with its own wind</td></tr>
 *   <tr><td>vec4 uCloudDriftVelMH</td><td>how fast the middle (xy) and high (zw) layers drift now (blocks per second), for the sky's reprojection</td></tr>
 *   <tr><td>vec2 uCloudDriftStep</td><td>how far the low layer has drifted since the last frame (blocks)</td></tr>
 *   <tr><td>vec4 uCloudDriftStepMH</td><td>the same of the middle (xy) and high (zw) layers</td></tr>
 *   <tr><td>float uCloudSkyBreak</td><td>1 in the one frame in which the clouds are others at once (the first weather of a new place, weather changed by command), else 0: a pack that builds its clouds up from the frames before starts anew</td></tr>
 *   <tr><td>vec2 uAirDriftXZ</td><td>how far the air near the ground has moved (blocks), like uWindOffsetXZ but wrapping only every 2^20 blocks (streaks of wind-blown rain mist, wisps of ground fog)</td></tr>
 *   <tr><td>vec2 uDew</td><td>x dew on open surfaces around the player 0..1 (a wet sheen at dawn after a clear, calm night; it dries as the sun rises), y the share of it that is hoar frost 0..1; see {@link ClientWeather#dew}</td></tr>
 *   <tr><td>sampler2D uRiverTex</td><td>RGBA32F, a texel per block: the rivers' surface current (blocks per second, x east, z south), white water 0..1 (negative: how far the mod's surf covers the sea), 1 where water runs (negative: minus the share of the sea's wave energy that land keeps from there); see {@link com.github.xandergos.terraindiffusionmc.client.surf.SurfManager}</td></tr>
 *   <tr><td>sampler2D uRiverWakeTex</td><td>RGBA16F, 1024 x 1536: from texel (0, 1024) on uRiverTex's 256 x 256; from (0, 1280) on as many for the rivers' falls (see {@code td_photon_fall.glsl}); from (256, 1280) on as many for the sea's bed, its depth (0: none known) and its colour; from (512, 1280) on as many for what the sea does there, in running water too (see {@code td_photon_lee.glsl}); the rest holds what the things that stand in the rivers do to the water (see {@code td_photon_wake.glsl}). Read it instead of uRiverTex, not beside it</td></tr>
 *   <tr><td>vec4 uWakeBox</td><td>for the wakes in uRiverWakeTex: the camera's block modulo 128 (xy), how far from the camera they hold (z, blocks; 0: none), 0</td></tr>
 *   <tr><td>vec4 uRiverBox</td><td>uRiverTex's north-west corner relative to the camera's block (xy), its size (z, blocks; 0: none), the waves' clock in cycles of 3.2 s (w)</td></tr>
 *   <tr><td>vec3 uWaterTint</td><td>the tint of the water near the camera (sRGB, its biome's, gliding over borders); 0 0 0 before the first is known</td></tr>
 *   <tr><td>sampler2D uGroundFogTex</td><td>RGBA32F, the AIR page's cells: R fog lying on the ground 0..1 (radiation fog in valleys, sea fog), G its flat top as (metres above sea level + 500) / 6000; fixed to the ground</td></tr>
 *   <tr><td>vec4 uGroundFogBox</td><td>uGroundFogTex's north-west corner (xy, blocks) and size (zw, blocks); 0 while there is none</td></tr>
 *   <tr><td>vec2 uWindOffsetXZ</td><td>how far the air near the ground has moved (blocks), wrapping every 4608</td></tr>
 *   <tr><td>float uWindPhase</td><td>plant flutter phase in cycles, quicker in more wind, wrapping every 1000</td></tr>
 *   <tr><td>sampler2D uCloudLayersTex</td><td>RGBA32F, twice as wide: the cloud layers and the anvils, see {@link ClientWeatherGrid}</td></tr>
 *   <tr><td>sampler3D uCloudHeapTex, sampler2D uCloudCellsTex</td><td>RGBA8: clouds grown in a large-eddy model, see {@link CloudVolumes}</td></tr>
 *   <tr><td>sampler3D uCloudShapeTex, uCloudDetailTex</td><td>RGBA8, tiling: the noise the clouds are made of, see {@link CloudNoise}</td></tr>
 *   <tr><td>vec2 uCloudMidWind</td><td>wind at the middle cloud layer (m/s): altocumulus rows, altostratus and their virga follow it; 0 before the server's first column</td></tr>
 *   <tr><td>vec4 uCloudAir</td><td>the free troposphere over the player: x d(theta)/dz (K/km), y free-air relative humidity 0..1, z bulk Richardson number 850-500 hPa, w the same 500-250 hPa; all 0 before the server's first column (then neutral air)</td></tr>
 *   <tr><td>vec2 uWorldCurve</td><td>how the drawn ground sinks with its distance from the eye (World Curvature): x 1 / (2 R) per block, 0 flat; y the squared distance (blocks) where the drop ends; see {@link com.github.xandergos.terraindiffusionmc.client.curve.WorldCurvature}</td></tr>
 *   <tr><td>vec2 uCloudUpperWind</td><td>wind at the cloud tops (m/s), the high layer's: cirrus streaks and anvils follow it</td></tr>
 *   <tr><td>vec4 uCloudTurnLow, uCloudTurnMid, uCloudTurnHigh</td><td>the patterns drawn along the wind aloft in the low, middle and high layer's drifting air: xy their direction, zw their offset (metres), see {@link PatternTurn}</td></tr>
 *   <tr><td>vec4 uCloudTurnMidShear, uCloudTurnHighShear</td><td>the same for those drawn across the shear between the middle layer's wind and the wind aloft</td></tr>
 *   <tr><td>vec4 uAirTurn</td><td>the same for those along the wind near the ground (uAirDriftXZ)</td></tr>
 *   <tr><td>float uCloudMixedM</td><td>how deep the air is mixed: the cloud base over the ground (metres); the cumulus' sizes and spacing go by it</td></tr>
 *   <tr><td>vec4 uCloudQuality</td><td>x raymarch steps, y light steps, z fine detail 0..1, w the simulated clouds (uCloudHeapTex, uCloudCellsTex) are ready 0/1</td></tr>
 *   <tr><td>vec4 uTempGrade</td><td>the colour that follows the temperature: x air temperature over the player (degC, smoothed over about 25 s), y strength 0..1 (the setting, faded out indoors, in caves and underwater; 0 without the weather), z heat shimmer 0..1 (hot, dry, clear and calm-skied air in the open; 0 when turned off), w seconds of real time (stops while paused, wraps every 20 pi s)</td></tr>
 *   <tr><td>vec4 uPrecipSlant</td><td>rain and snow slanted by the wind (#67): x, y the rain's slant towards +x and +z (horizontal blocks per block of fall, downwind), z the snow's slant (same units, its magnitude), w 1 while the mod already slants the vanilla weather geometry on the CPU (then a pack drops its own tilt), else 0</td></tr>
 *   <tr><td>sampler2D uSeaTileTex</td><td>RGBA16 signed, a rectangle per band of wavelengths: the waves of this moment, laid over the sea without a repeat, see {@link SeaTiles}</td></tr>
 *   <tr><td>sampler2D uSeaStateTex</td><td>RGBA32F, the AIR page's cells, three blocks high: the sea state (wind sea, swell, water), see {@link SeaStateMemory}; below them a row per band of waves: how its picture lies in uSeaTileTex, see {@link SeaTiles} (one texture for both: some cards give a program only 16)</td></tr>
 *   <tr><td>vec4 uSeaStateBox</td><td>uSeaStateTex's north-west corner (xy, blocks) and size (zw, blocks); 0 while there is none</td></tr>
 *   <tr><td>vec4 uWaveSets</td><td>x bands of waves drawn, longest first, y how much coarser they are read (steps of 2), z steps of the parallax, w 1 while the weather's waves are on</td></tr>
 *   <tr><td>vec4 uWaveCtl</td><td>x foam 0/1, y gust contrast (gust excess over the mean wind, 0..1), z heave 0/1, w unused</td></tr>
 *   <tr><td>vec4 uWaveAnchor</td><td>the integer block position A the waves' phases are relative to (near the camera), exact at any distance: A = zw * 4096 + xy (xy in 0..4095)</td></tr>
 *   <tr><td>vec4 uWaveNoise</td><td>offsets of the foam's lattice noises, so they are exact far from the origin: x, y ((A - drift) / 2.5 m) and z, w ((A - drift) / 0.8 m) modulo 65536 cells, drift the whitecaps' travel with the crests; uWaveNoise2 x, y the cat's-paws' ((A - air drift) / 220 m) modulo 65536, z, w unused</td></tr>
 *   <tr><td>vec4 uCloudOptions</td><td>x cloud shadows on the ground 0/1, y how far clouds are drawn (blocks, 0 to the horizon), z noise ready 0/1, w the weather's clouds replace a patched pack's own 0/1 (2: they do, but the grid of the place the player was just taken to has not come yet)</td></tr>
 * </table>
 */
public final class WeatherShaderBridge {
    private static final Logger LOG = LoggerFactory.getLogger(WeatherShaderBridge.class);
    private static final boolean IRIS = FabricLoader.getInstance().isModLoaded("iris");
    private static final boolean DH = FabricLoader.getInstance().isModLoaded("distanthorizons");
    private static final boolean VOXY = FabricLoader.getInstance().isModLoaded("voxy");
    /** Ticks between checks of the view distance and whether a shader pack is on. */
    private static final int CHECK_EVERY = 20;

    private static final ClientWeatherGrid GRID = new ClientWeatherGrid();
    private static int texture, textureSize, layersTexture, layersSize;
    private static int shapeTexture, detailTexture, heapTexture, cellsTexture;
    private static volatile byte[] shapeNoise, detailNoise;
    private static volatile CloudVolumes.Volume heaps, cells;
    private static boolean noiseStarted;
    private static FloatBuffer upload;
    private static boolean wanted, failed;
    private static int sentRadius;
    private static long ticks;
    /** Smoothed height of the ground under the player above sea level (m), the cloud base and the tropopause. */
    private static float groundMetres = Float.NaN, baseMetres = 1200f, mixedMetres = 1100f, tropoMetres = 11000f;
    /** Where the player was last tick, and whether the heights start over at the next ground found. */
    private static double lastX = Double.NaN, lastZ = Double.NaN;
    private static boolean snapHeights = true;
    /**
     * The server's last cloud base, its cell's ground and tropopause (m a.s.l.), held through a late server for up to
     * {@link #HOLD_TICKS}; ticks since they were last fresh ({@code HOLD_TICKS} before the first). NaN easedOnce: the
     * heights have not been set yet, so the next ones are taken at once.
     */
    private static float heldBase = Float.NaN, heldCellGround = Float.NaN, heldTropo = Float.NaN, easedOnce = Float.NaN;
    private static int serverHeldTicks = Integer.MAX_VALUE;
    /**
     * The free troposphere for the cloud types (uCloudAir): d(theta)/dz (K/km), free-air relative humidity 0..1 and the
     * bulk Richardson numbers 850-500 and 500-250 hPa, eased like the heights and held through a late server the same
     * way; all 0 until the first column (the shader then takes neutral air). {@code airHeldTicks} counts since fresh.
     */
    private static final float[] airNow = new float[4], airHeld = new float[4];
    private static boolean airKnown;
    private static int airHeldTicks = Integer.MAX_VALUE;
    /** Neutral air: a moist-adiabatic lapse aloft, half-saturated, no shear instability. */
    private static final float[] AIR_NEUTRAL = {4f, 0.5f, 20f, 20f};
    private static final int HOLD_TICKS = 20 * 120;
    /** The heights' easing per tick (about 10 s). */
    private static final float EASE = 0.005f;
    /** A move this far in one tick (blocks) is a teleport, not travel. */
    private static final double TELEPORT_BLOCKS = 256;
    private static int viewBlocks = 512, voxyBlocks;
    /** Integrated air movement (blocks) and flutter phase (cycles), this tick and last. */
    private static double windX, windZ, oWindX, oWindZ, phase, oPhase;
    private static final double WIND_WRAP = 256 * 18, PHASE_WRAP = 1000;
    /** The same air movement wrapping only every 2^20 blocks (uAirDriftXZ), this tick and last. */
    private static double airX, airZ, oAirX, oAirZ;
    private static final double AIR_WRAP = 1 << 20;
    /** How many times airX, airZ wrapped (so the waves' cat's-paws can follow the air without a jump). */
    private static double airWrapsX, airWrapsZ;
    /** The ground fog's texture, the AIR page it was made from, and its box (blocks). */
    private static int groundFogTexture;
    private static Object groundFogPage;
    private static float groundFogBase = Float.NaN;
    private static final double[] GROUND_FOG_BOX = new double[4];
    /** Test-only forcing: -Dtd.fog.test=strength,topMetres and -Dtd.dew.test=dew,frost (null: off). */
    private static final float[] FOG_TEST = testPair("td.fog.test"), DEW_TEST = testPair("td.dew.test");
    /**
     * The temperature grade: the air temperature over the player smoothed over about 25 s (NaN:
     * start over at the next value), how far the player is out in the open (0 indoors, in caves,
     * underwater), and how much the conditions call for heat shimmer, each this tick and last.
     */
    private static float gradeTemp = Float.NaN, oGradeTemp, outdoors, oOutdoors, shimmer, oShimmer;
    private static double shimmerClock;
    private static long shimmerNanos;
    private static final BlockPos.MutableBlockPos EYE = new BlockPos.MutableBlockPos();

    private WeatherShaderBridge() {
    }

    /** Called once from the client entrypoint. */
    public static void init() {
        if (IRIS && DH) {
            try {
                DhCompat.init();
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Distant Horizons takes no listener: with a shader pack the near water may show stripes ({})", e.toString());
            }
        }
        ClientPlayNetworking.registerGlobalReceiver(WeatherGridPayload.TYPE, (payload, context) -> {
            if (WeatherMapLayers.wanted()) WeatherMapLayers.receive(payload);
            if (!wanted) return;
            if (LOG.isDebugEnabled()) {
                Entity eye = context.client().player;
                LOG.debug("Weather grid {} received: sampled at tick {}, origin ({}, {}), {} cells of {} blocks; player at ({}, {}), tick {}",
                        payload.page() == WeatherGridPayload.FAR ? "far" : "near", payload.gameTime(),
                        payload.originX(), payload.originZ(), payload.size(), payload.cellBlocks(),
                        eye == null ? 0 : (int) eye.getX(), eye == null ? 0 : (int) eye.getZ(),
                        context.client().level == null ? -1 : context.client().level.getGameTime());
            }
            GRID.receive(payload);
            // (at once: up to a tick of frames is drawn before the next upload, and a new place's grid lay over the old one's
            // texels: after every jump the old place's clouds stood there for them)
            if (GRID.takeDirty()) uploadTexture();
            ShaderPackSetup.worldScale(payload.metresPerBlock(), payload.seaLevel());
        });
        ClientTickEvents.END_CLIENT_TICK.register(WeatherShaderBridge::tick);
        startNoise();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
        // (bolts and the server's flashes: LightningClient; the grid's own random flashes only for an older server)
    }

    private static void reset() {
        GRID.clear();
        SeaStates.clear();
        waveReset();
        seaPage = null;
        seaFrom = seaTo = seaShown = null;
        wavesFailed = false;
        weatherTick = Long.MIN_VALUE / 2;
        WeatherMapLayers.clear();
        sentRadius = 0;
        groundMetres = Float.NaN;
        lastX = lastZ = Double.NaN;
        snapHeights = true;
        heldBase = heldCellGround = heldTropo = easedOnce = Float.NaN;
        serverHeldTicks = Integer.MAX_VALUE;
        gradeTemp = Float.NaN;
        outdoors = oOutdoors = shimmer = oShimmer = 0f;
    }

    /** Whether the weather goes to the shader pack now: Iris draws with a pack and the setting is on. */
    public static boolean wanted() {
        return wanted;
    }

    private static void tick(Minecraft client) {
        ticks++;
        ClientLevel level = client.level;
        if (level == null) return;
        if (ticks % CHECK_EVERY == 0 || ticks == 1) {
            boolean now = ClientSettings.shaderWeather() && IRIS && irisPackInUse();
            if (now != wanted && !now) GRID.clear();
            wanted = now;
            viewBlocks = renderDistanceBlocks(client);
            // a map with weather layers wants the grid too (the server sends at least its usual reach)
            request(wanted ? (int) Math.ceil(viewBlocks * 1.15 + 128) : (WeatherMapLayers.wanted() ? 128 : 0));
        }
        if (!wanted) return;
        if (!client.isPaused()) {
            heights(client, level);
            GRID.setRandomFlashes(!LightningClient.serverSends());
            GRID.tick(level.getGameTime());
            advanceWind();
            air();
            grade(client, level);
        }
        if (GRID.takeDirty()) uploadTexture();
    }

    /** Makes the cloud noise on a worker thread (a second or so, once a game). */
    private static synchronized void startNoise() {
        if (noiseStarted) return;
        noiseStarted = true;
        Thread t = new Thread(() -> {
            try {
                detailNoise = CloudNoise.detail(0x7D3A11L);
                shapeNoise = CloudNoise.shape(0x5EED5L);
            } catch (Throwable e) {
                LOG.warn("Could not make the cloud noise", e);
            }
            try {
                cells = CloudVolumes.cells();
                heaps = CloudVolumes.heaps();
            } catch (Throwable e) {
                LOG.warn("Could not read the simulated clouds; plain ones are drawn", e);
            }
        }, "Terrain Diffusion cloud noise");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY + 1);
        t.start();
    }

    private static boolean irisPackInUse() {
        try {
            return IrisCompat.shaderPackInUse();
        } catch (Throwable t) {
            return false;
        }
    }

    private static void request(int radius) {
        if (radius == sentRadius) return;
        if (!ClientPlayNetworking.canSend(WeatherGridRequest.TYPE)) return;
        ClientPlayNetworking.send(new WeatherGridRequest(radius));
        sentRadius = radius;
    }

    /**
     * How far the world is drawn (blocks): the farthest of Distant Horizons' distance, Voxy's (each
     * if installed and drawing) and the view distance.
     */
    private static int renderDistanceBlocks(Minecraft client) {
        int blocks = client.options.getEffectiveRenderDistance() * 16;
        if (DH) {
            try {
                blocks = Math.max(blocks, DhCompat.renderDistanceBlocks());
            } catch (Throwable ignored) {
                // an older API: the view distance it is
            }
        }
        voxyBlocks = VOXY ? VoxyCompat.renderDistanceBlocks() : 0;
        return Math.max(blocks, voxyBlocks);
    }

    /** How far Voxy draws (blocks); 0 without it. */
    public static int voxyDistance() {
        return voxyBlocks;
    }

    /**
     * The cloud base and the tropopause. The base is the lifting condensation level, about 125 m
     * for every degree between the air and its dew point, over the ground the player is on (slowly
     * smoothed, so it does not jump with the terrain); the tropopause is higher in warm air.
     * After a teleport (or on joining) they start over the new ground at once: smoothed, the
     * base took a minute to come from the old ground, and the clouds sat in the hills or far up
     * meanwhile.
     */
    private static void heights(Minecraft client, ClientLevel level) {
        float mpb = metresPerBlock();
        float sea = seaLevelY();
        var player = client.player;
        boolean snap = false;
        if (player != null) {
            double px = player.getX(), pz = player.getZ();
            if (Math.abs(px - lastX) + Math.abs(pz - lastZ) > TELEPORT_BLOCKS) snapHeights = true;
            lastX = px;
            lastZ = pz;
            int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, player.getBlockX(), player.getBlockZ());
            float ground = Math.max(0f, (h - sea) * mpb);
            if (h > level.getMinY()) {   // (not while the chunk underfoot is still loading)
                snap = snapHeights;
                snapHeights = false;
                groundMetres = Float.isNaN(groundMetres) || snap ? ground : groundMetres + (ground - groundMetres) * 0.004f;
            }
        }
        // (the eased temperature and humidity keep their last values while the server is late, so they are used
        // whenever the server has reported at all; 15 degC and 60 % only before the first report)
        boolean known = ClientWeather.active() || serverHeldTicks < HOLD_TICKS;
        float t = known ? ClientWeather.temperature() : 15f;
        float rh = known ? ClientWeather.humidity() : 0.6f;
        float lcl = Math.max(300f, Math.min(3500f, 125f * Math.max(0f, t - dewPoint(t, rh))));
        float base = (Float.isNaN(groundMetres) ? 0f : groundMetres) + lcl, mixed = lcl;
        float tropo = Math.max(8000f, Math.min(16000f, 11000f + 150f * (t - 10f)));
        // WP2 S1: the server's column: the cloud base is the mixed layer's exact LCL in this 3 km cell, the tropopause
        // where the troposphere meets the stratosphere's temperature. ClientWeather.column() is there whenever the
        // server's weather is fresh: outside the column's cover it carries the server's legacy cloud base (cell ground +
        // LCL, 150-3500 m), so the estimate above is used only without any server weather
        float[] col = ClientWeather.column();
        if (col != null) {
            float cb = col[com.github.xandergos.terraindiffusionmc.weather.ClientPages.Column.CLOUD_BASE_M];
            float zt = col[com.github.xandergos.terraindiffusionmc.weather.ClientPages.Column.Z_TROP];
            float cg = col[com.github.xandergos.terraindiffusionmc.weather.ClientPages.Column.CELL_GROUND];
            if (Float.isFinite(cb) && Float.isFinite(cg)) {
                if (serverHeldTicks >= HOLD_TICKS) snap = true;   // the first column (or one after a long silence)
                heldBase = cb;
                heldCellGround = cg;
                serverHeldTicks = 0;
            }
            if (Float.isFinite(zt) && zt > 4000f) heldTropo = Math.min(18000f, zt);
        } else if (serverHeldTicks < HOLD_TICKS) {
            serverHeldTicks++;
        }
        // The server's last column is held through a late server (a CPU stall on a single-player world stops its
        // packets for seconds at a time): falling back to the estimate above for those seconds lifted or dropped
        // the cloud base, the cirrus and the tropopause by hundreds of metres, and back again once it caught up.
        if (serverHeldTicks < HOLD_TICKS) {
            // a well-mixed layer condenses at one pressure level, so the base is one altitude a.s.l. over the cell;
            // the shader's layer is kept just above the ground under the player (cap cloud on high ground is the
            // regional capCloud's, not this layer's)
            float g = Float.isNaN(groundMetres) ? heldCellGround : groundMetres;
            base = Math.max(g + 30f, Math.min(heldCellGround + 6000f, heldBase));
            if (Float.isFinite(heldTropo)) tropo = heldTropo;
            mixed = heldBase - heldCellGround;
        }
        if (snap || Float.isNaN(easedOnce)) {
            baseMetres = base;
            tropoMetres = tropo;
            mixedMetres = mixed;
            easedOnce = 0f;
        } else {
            // a cloud deck rises and sinks over minutes, not seconds: eased over about 10 s and never faster than
            // 1.5 m a tick (30 m/s), so crossing into a cell with another base slides the deck instead of hopping it
            baseMetres += clampStep((base - baseMetres) * EASE, 1.5f);
            tropoMetres += clampStep((tropo - tropoMetres) * EASE, 6f);
            // (the cumulus grow and shrink with it: over a minute or two)
            mixedMetres += (mixed - mixedMetres) * 0.0008f;
        }
        GRID.setHeights(baseMetres, tropoMetres);
    }

    private static float clampStep(float d, float max) {
        return Math.max(-max, Math.min(max, d));
    }

    /**
     * The temperature grade's inputs, once a tick: the temperature over the player (eased over
     * about 25 s, so the colour never jumps; on joining it starts at the temperature there), how
     * open the sky is above the player's eyes (sky light, a forgiving ramp under nothing but
     * leaves; eased over about 3 s; 0 at once underwater) and
     * whether the air is hot, dry and clear enough to shimmer (eased over about 8 s).
     */
    private static void grade(Minecraft client, ClientLevel level) {
        oGradeTemp = Float.isNaN(gradeTemp) ? ClientWeather.temperature() : gradeTemp;
        oOutdoors = outdoors;
        oShimmer = shimmer;
        var player = client.player;
        if (player == null || !ClientWeather.active() || level.dimension() != Level.OVERWORLD) {
            outdoors += (0f - outdoors) * 0.0165f;
            shimmer += (0f - shimmer) * 0.006f;
            gradeTemp = Float.NaN;   // starts over at the temperature there once the weather is back
            return;
        }
        float t = ClientWeather.temperature();
        gradeTemp = Float.isNaN(gradeTemp) ? t : gradeTemp + (t - gradeTemp) * 0.002f;   // 1 - exp(-0.05 s / 25 s)
        if (player.isEyeInFluid(FluidTags.WATER) || player.isEyeInFluid(FluidTags.LAVA)) {
            // off at once underwater (no lingering tint or shimmer over the underwater view)
            outdoors = oOutdoors = shimmer = oShimmer = 0f;
            return;
        }
        int eyeY = (int) Math.floor(player.getEyeY());
        float sky = level.getBrightness(LightLayer.SKY, EYE.set(player.getBlockX(), eyeY, player.getBlockZ())) / 15f;
        // Leaves dim the sky light a level each, so under a forest canopy (nothing but leaves
        // overhead) a little sky light is enough; under a roof or rock it takes nearly full light.
        boolean onlyLeavesOver = eyeY >= level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                player.getBlockX(), player.getBlockZ());
        float open = onlyLeavesOver ? smooth(3f / 15f, 8f / 15f, sky) : smooth(9f / 15f, 14f / 15f, sky);
        outdoors += (open - outdoors) * 0.0165f;   // about 3 s
        float hot = smooth(31f, 38f, gradeTemp);
        float dry = 1f - smooth(0.45f, 0.75f, ClientWeather.humidity());
        float clear = 1f - smooth(0.25f, 0.6f, ClientWeather.cloud());
        float noRain = 1f - smooth(0.02f, 0.15f, ClientWeather.rain(1f));
        float want = hot * dry * clear * noRain * open;
        shimmer += (want - shimmer) * 0.006f;      // about 8 s
    }

    private static float smooth(float lo, float hi, float x) {
        float t = Math.max(0f, Math.min(1f, (x - lo) / (hi - lo)));
        return t * t * (3f - 2f * t);
    }

    /** Moves the gust pattern with the wind and advances the flutter, quicker in stronger wind. */
    private static void advanceWind() {
        oWindX = windX;
        oWindZ = windZ;
        oPhase = phase;
        float mpb = metresPerBlock();
        // the open-air wind of the area, not the wind under the player's roof: the whole view keeps swaying indoors
        windX += ClientWeather.openWindU() / mpb * 0.05;
        windZ += ClientWeather.openWindV() / mpb * 0.05;
        float speed = ClientWeather.openWindSpeed() + windGust();
        phase += (0.45 + 0.11 * Math.min(speed, 40f)) * 0.05;
        // wrap last tick's values by the same amount, so the interpolation does not jump
        double wx = Math.floor(windX / WIND_WRAP) * WIND_WRAP, wz = Math.floor(windZ / WIND_WRAP) * WIND_WRAP;
        double wp = Math.floor(phase / PHASE_WRAP) * PHASE_WRAP;
        oAirX = airX;
        oAirZ = airZ;
        airX += ClientWeather.openWindU() / mpb * 0.05;
        airZ += ClientWeather.openWindV() / mpb * 0.05;
        double ax = Math.floor(airX / AIR_WRAP) * AIR_WRAP, az = Math.floor(airZ / AIR_WRAP) * AIR_WRAP;
        airX -= ax;
        oAirX -= ax;
        airWrapsX += ax / AIR_WRAP;
        airWrapsZ += az / AIR_WRAP;
        airZ -= az;
        oAirZ -= az;
        windX -= wx;
        oWindX -= wx;
        windZ -= wz;
        oWindZ -= wz;
        phase -= wp;
        oPhase -= wp;
    }

    /** Dew point (degC) by the Magnus formula. */
    static float dewPoint(float celsius, float humidity) {
        double rh = Math.max(0.01, Math.min(1.0, humidity));
        double g = Math.log(rh) + 17.62 * celsius / (243.12 + celsius);
        return (float) (243.12 * g / (17.62 - g));
    }

    // --- the texture ----------------------------------------------------------------------------

    /** The texture's GL name, made on first use (an empty 1x1 texel until weather arrives). */
    public static int textureId() {
        if (texture == 0 && !failed) {
            try {
                texture = GL11.glGenTextures();
                upload(new float[4], 1);
            } catch (Throwable t) {
                failed = true;
                LOG.warn("Could not make the weather texture for shader packs", t);
            }
        }
        return texture;
    }

    private static int lightningTexture, lightningVersion = -1;

    /** The flashes' texture, 16 x 2 RGBA32F (see LightningClient#texels), brought up to date once a frame. */
    public static int lightningTextureId() {
        if (failed) return 0;
        try {
            boolean fresh = lightningTexture == 0;
            if (fresh) lightningTexture = GL11.glGenTextures();
            int v = LightningClient.frame(time());
            if (fresh || v != lightningVersion) {
                uploadTo(lightningTexture, LightningClient.texels(), LightningClient.MAX_FLASHES, 2, fresh);
                lightningVersion = v;
            }
        } catch (Throwable t) {
            failed = true;
            LOG.warn("Could not make the lightning texture for shader packs", t);
        }
        return lightningTexture;
    }

    /** The cloud layers' texture (made on first use, an empty 2x1 until weather arrives). */
    public static int layersTextureId() {
        if (layersTexture == 0 && !failed) {
            try {
                layersTexture = GL11.glGenTextures();
                layersSize = -1;
                uploadTo(layersTexture, new float[8], 2, 1, true);
            } catch (Throwable t) {
                failed = true;
                LOG.warn("Could not make the cloud layer texture for shader packs", t);
            }
        }
        return layersTexture;
    }

    /** The shape noise, a 3D texture (0 until it is made). */
    public static int shapeTextureId() {
        if (shapeTexture == 0 && shapeNoise != null) shapeTexture = upload3d(shapeNoise, CloudNoise.SHAPE, CloudNoise.SHAPE, CloudNoise.SHAPE, GL11.GL_REPEAT, 4);
        return shapeTexture;
    }

    public static int detailTextureId() {
        if (detailTexture == 0 && detailNoise != null) detailTexture = upload3d(detailNoise, CloudNoise.DETAIL, CloudNoise.DETAIL, CloudNoise.DETAIL, GL11.GL_REPEAT, 4);
        return detailTexture;
    }

    /** The simulated heaped clouds (CloudVolumes), a 3D texture (0 until they are read). */
    public static int heapTextureId() {
        CloudVolumes.Volume v = heaps;
        if (heapTexture == 0 && v != null) {
            heaps = null;        // (some 50 MB: only the GPU keeps them)
            heapTexture = upload3d(v.rgba(), v.width(), v.height(), v.depth(), GL12.GL_CLAMP_TO_EDGE, 3);
        }
        return heapTexture;
    }

    /** The simulated patterns of the layer clouds and cirrus, a 2D texture (0 until they are read). */
    public static int cellsTextureId() {
        CloudVolumes.Volume v = cells;
        if (cellsTexture == 0 && v != null) {
            cells = null;
            cellsTexture = upload2d(v.rgba(), v.width(), v.height());
        }
        return cellsTexture;
    }

    /** Whether both noise textures are on the GPU. */
    private static boolean noiseReady() {
        return shapeTexture != 0 && detailTexture != 0;
    }

    private static int upload3d(byte[] data, int w, int h, int d, int wrap, int levels) {
        return upload(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_BINDING_3D, data, w, h, d, wrap, levels);
    }

    private static int upload2d(byte[] data, int w, int h) {
        return upload(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_BINDING_2D, data, w, h, 1, GL12.GL_CLAMP_TO_EDGE, 4);
    }

    /** Uploads an RGBA8 texture with its mipmaps; every binding and unpack setting it changes is one the game sets itself. */
    private static int upload(int target, int binding, byte[] data, int w, int h, int d, int wrap, int levels) {
        java.nio.ByteBuffer buf = null;
        try {
            buf = MemoryUtil.memAlloc(data.length);
            buf.put(data).flip();
            int previous = GL11.glGetInteger(binding);
            int unpackBuffer = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
            if (unpackBuffer != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
            GL11.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            int t = GL11.glGenTextures();
            GL11.glBindTexture(target, t);
            GL11.glTexParameteri(target, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
            GL11.glTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(target, GL11.GL_TEXTURE_WRAP_S, wrap);
            GL11.glTexParameteri(target, GL11.GL_TEXTURE_WRAP_T, wrap);
            GL11.glTexParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL, levels);
            if (target == GL12.GL_TEXTURE_3D) {
                GL11.glTexParameteri(target, GL12.GL_TEXTURE_WRAP_R, wrap);
                GL12.glTexImage3D(target, 0, GL11.GL_RGBA8, w, h, d, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
            } else {
                GL11.glTexImage2D(target, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
            }
            GL30.glGenerateMipmap(target);
            GL11.glBindTexture(target, previous);
            if (unpackBuffer != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
            return t;
        } catch (Throwable e) {
            LOG.warn("Could not upload a cloud texture ({} x {} x {})", w, h, d, e);
            shapeNoise = detailNoise = null;
            return 0;
        } finally {
            if (buf != null) MemoryUtil.memFree(buf);
        }
    }

    /** The grid texture is two pages wide (near, far), the layers six blocks (three per page). */
    private static void uploadTexture() {
        if (textureId() == 0) return;
        int n = GRID.size();
        if (n <= 0) return;
        Minecraft mc = Minecraft.getInstance();
        Entity eye = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
        if (eye != null && GRID.anotherSky(eye.getX(), eye.getZ(), time())) skyBroke = true;
        uploadTo(texture, GRID.texels(), 2 * n, n, textureSize != n);
        textureSize = n;
        if (layersTextureId() != 0) {
            uploadTo(layersTexture, GRID.layers(), 6 * n, n, layersSize != n);
            layersSize = n;
        }
    }

    private static void upload(float[] texels, int size) {
        if (size <= 0) return;
        uploadTo(texture, texels, size, size, true);
        textureSize = -1;
    }

    /** Uploads RGBA floats into a 2D texture, {@code fresh}: (re)allocating it at this size. */
    private static void uploadTo(int target, float[] texels, int width, int height, boolean fresh) {
        upload(target, texels, 0, 0, width, height, fresh);
    }

    /** Texels (width x height, RGBA) into a part of a texture that is there. */
    private static void uploadPart(int target, float[] texels, int x, int y, int width, int height) {
        upload(target, texels, x, y, width, height, false);
    }

    private static void upload(int target, float[] texels, int x, int y, int width, int height, boolean fresh) {
        int n = width * height * 4;
        if (upload == null || upload.capacity() < n) {
            if (upload != null) MemoryUtil.memFree(upload);
            upload = MemoryUtil.memAllocFloat(n);
        }
        upload.clear();
        upload.put(texels, 0, n).flip();
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int unpackBuffer = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        if (unpackBuffer != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, target);
        if (fresh) {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F, width, height, 0, GL11.GL_RGBA, GL11.GL_FLOAT, upload);
        } else {
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x, y, width, height, GL11.GL_RGBA, GL11.GL_FLOAT, upload);
        }
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        if (unpackBuffer != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
    }

    // --- uniform values (render thread, once a frame) ------------------------------------------

    private static double time() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return 0;
        return level.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }

    private static int originFrame = Integer.MIN_VALUE;

    /**
     * Lets the {@link WorldOrigin} follow the camera, once a frame and before anything counted from it is handed out;
     * frame as {@link #cloudDriftStep}'s. Where it moves the clouds take other shapes: the frames before count no more.
     */
    private static void origin(int frame) {
        if (frame == originFrame) return;
        originFrame = frame;
        Vec3 p = waveCamera();
        if (p == null || !WorldOrigin.follow(p.x, p.z)) return;
        for (PatternTurn t : TURNS) t.restart();
        skyBroke = true;
    }

    /** uWorldOrigin, see the table above. */
    public static Vector3f worldOrigin(int frame) {
        origin(frame);
        return new Vector3f(WorldOrigin.x(), 0f, WorldOrigin.z());
    }

    public static Vector2f gridOrigin(int frame) {
        origin(frame);
        double t = time();
        return new Vector2f(WorldOrigin.fromX(GRID.originX(t)), WorldOrigin.fromZ(GRID.originZ(t)));
    }

    // (the clouds are others at once: in the next frame, and in this one; and whether the last frame had weather, near and far)
    private static boolean skyBroke, hadWeather, hadFar;
    private static float skyBreak;
    private static int skyFrame = Integer.MIN_VALUE;

    /** uCloudSkyBreak, see the table above; frame as {@link #cloudDriftStep}'s. */
    public static float cloudSkyBreak(int frame) {
        origin(frame);
        if (frame != skyFrame) {
            skyFrame = frame;
            boolean has = gridWorldSize() > 0f, far = farWorldSize() > 0f;
            skyBreak = skyBroke || has != hadWeather || far != hadFar ? 1f : 0f;
            skyBroke = false;
            hadWeather = has;
            hadFar = far;
        }
        return skyBreak;
    }

    /** So long (ticks) after a jump the next grid is waited for with a plain sky; without one the pack draws its own clouds. */
    private static final int WAIT_TICKS = 200;
    private static long weatherTick = Long.MIN_VALUE / 2;

    /** Whether the player has just been taken out of the grid: the next one is on its way. */
    private static boolean waitsForWeather() {
        if (gridWorldSize() > 0f) {
            weatherTick = ticks;
            return false;
        }
        return wanted && ClientWeather.active() && ticks - weatherTick < WAIT_TICKS;
    }

    /**
     * The grid's width (blocks), or 0 while there is none, or while the camera is far off the
     * grid's middle (after a teleport, until the server's next grid arrives a tick or two later):
     * then the shaders draw no regional weather, and a patched pack its own clouds if it takes longer.
     */
    public static float gridWorldSize() {
        if (!wanted || !GRID.present()) return 0f;
        Minecraft mc = Minecraft.getInstance();
        Entity eye = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
        if (eye != null && !GRID.covers(eye.getX(), eye.getZ(), time(), 0.2)) return 0f;
        return GRID.worldSize();
    }

    /** West and north edges of the far grid (blocks), which spans the whole simulated region. */
    public static Vector2f farOrigin(int frame) {
        origin(frame);
        double t = time();
        return new Vector2f(WorldOrigin.fromX(GRID.farOriginX(t)), WorldOrigin.fromZ(GRID.farOriginZ(t)));
    }

    /**
     * The far grid's width (blocks), or 0 while there is none or the camera is off its middle:
     * then shaders fade the weather out beyond the near grid as before.
     */
    public static float farWorldSize() {
        if (!wanted || !GRID.farPresent() || !GRID.present()) return 0f;
        Minecraft mc = Minecraft.getInstance();
        Entity eye = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
        if (eye != null && !GRID.farCovers(eye.getX(), eye.getZ(), time(), 0.3)) return 0f;
        return GRID.farWorldSize();
    }

    /** Metres per block the waves are drawn at: 1 (the player's scale) unless set to the terrain's scale. */
    public static float waveMetresPerBlock() {
        float m = metresPerBlock();
        return ClientSettings.wavesPlayerScale() ? Math.min(1f, m) : m;
    }

    public static float metresPerBlock() {
        float m = GRID.metresPerBlock();
        return Float.isNaN(m) || m <= 0f ? 5f : m;
    }

    public static float seaLevelY() {
        int sea = GRID.seaLevel();
        if (sea != Integer.MIN_VALUE) return sea;
        ClientLevel level = Minecraft.getInstance().level;
        return level == null ? 63f : level.getSeaLevel();
    }

    public static float baseAltitudeY() {
        return seaLevelY() + baseMetres / metresPerBlock();
    }

    /** The cloud base over the ground (metres). */
    public static float mixedMetres() {
        return Math.max(mixedMetres, 1f);
    }

    public static float topAltitudeY() {
        return seaLevelY() + tropoMetres / metresPerBlock();
    }

    public static float renderDistance() {
        return viewBlocks;
    }

    public static Vector2f windVector() {
        return ClientWeather.active() ? new Vector2f(ClientWeather.openWindU(), ClientWeather.openWindV()) : new Vector2f();
    }

    public static float windGust() {
        if (!ClientWeather.active()) return 0f;
        float pt = partialTick();
        return Math.max(0f, ClientWeather.openGust(pt) - ClientWeather.openWindSpeed());
    }

    /** The brightest flash now (the server's flashes; the grid's own while the server sends none). */
    public static Vector3f flashPosition(int frame) {
        origin(frame);
        if (LightningClient.serverSends()) {
            LightningClient.frame(time());
            float[] p = LightningClient.brightestPosition();
            return new Vector3f(p[0], p[1], p[2]);
        }
        return new Vector3f(WorldOrigin.fromX(GRID.flashX()), (float) GRID.flashY(), WorldOrigin.fromZ(GRID.flashZ()));
    }

    public static float flashIntensity() {
        if (!wanted) return 0f;
        if (LightningClient.serverSends()) {
            LightningClient.frame(time());
            return Math.min(1f, LightningClient.brightest());
        }
        return GRID.flashIntensity(time()) * LightningClient.setting();
    }

    /** How many texels of uLightningTex hold flashes now (0: none; the shader then reads uLightningFlashPos). */
    public static float lightningCount() {
        if (!wanted) return 0f;
        LightningClient.frame(time());
        return LightningClient.count();
    }

    /** The land's light from the flashes now (sum of brightness over 1 + (d / 8 km)², at most 3). */
    public static float lightningAmbient() {
        if (!wanted) return 0f;
        LightningClient.frame(time());
        return LightningClient.ambient();
    }

    /**
     * Cloud base and tops (block y) where the shader draws them at (x, z): the base over the player and the tops of
     * the near grid there; null without a grid covering it.
     */
    public static float[] cloudSpanAt(double x, double z) {
        if (!wanted || !GRID.present()) return null;
        double t = time();
        if (!GRID.covers(x, z, t, 0.0)) return null;
        float tops = GRID.here(x, z, t)[1];
        float base = baseAltitudeY(), top = topAltitudeY();
        return new float[]{base, base + (top - base) * Math.max(0f, Math.min(1f, tops))};
    }

    public static float weatherActive() {
        return ClientWeather.active() ? 1f : 0f;
    }

    /**
     * Where on the planet and when, for the clouds of the middle atmosphere (noctilucent in the summer twilight at 50-65
     * degrees, nacreous in the polar winter): x the camera's effective latitude (degrees, north positive), y the day of
     * the year, z the sun's altitude (degrees), w 1 (0 without a level).
     */
    public static Vector4f skyContext() {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return new Vector4f();
        var sky = com.github.xandergos.terraindiffusionmc.client.sun.ClientSky.sky();
        int doy = com.github.xandergos.terraindiffusionmc.weather.Season.dayOfYearOfDay(
                com.github.xandergos.terraindiffusionmc.weather.Season.dayIndex(level.getOverworldClockTime()));
        return new Vector4f((float) sky.phiDeg, doy, (float) sky.sunAltitudeDeg, 1f);
    }

    public static Vector4f here() {
        Minecraft mc = Minecraft.getInstance();
        float[] rg = mc.player == null ? new float[2] : GRID.here(mc.player.getX(), mc.player.getZ(), time());
        // no grid over the player (none yet, or the player has left it until the next comes): the cover
        // the server reports where the player stands, so a pack falling back to its own clouds draws as
        // much cloud as the weather has here (Photon's own, with the weather's humidity, made it overcast)
        if (gridWorldSize() <= 0f && ClientWeather.active()) rg[0] = ClientWeather.cloud();
        return new Vector4f(rg[0], rg[1], ClientWeather.temperature(), ClientWeather.humidity());
    }

    /** Water on the ground around the player: surfaces' wetness and puddles' fill, 0..1 each. */
    public static Vector2f groundWater() {
        return new Vector2f(ClientWeather.groundWet(), ClientWeather.puddles());
    }

    public static Vector2f cloudDrift() {
        float pt = partialTick();
        return new Vector2f((float) ClientWeather.cloudX(pt), (float) ClientWeather.cloudZ(pt));
    }

    /**
     * How fast the clouds drift now (blocks per second of real time, x and z): {@link #cloudDrift}'s
     * rate, for packs that carry their clouds from frame to frame (Photon's temporal upscaling).
     */
    public static Vector2f cloudDriftVelocity() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.isPaused() || mc.level.tickRateManager().isFrozen()) return new Vector2f();
        float tps = mc.level.tickRateManager().tickrate();
        return new Vector2f((float) (ClientWeather.cloudX(1f) - ClientWeather.cloudX(0f)) * tps,
                (float) (ClientWeather.cloudZ(1f) - ClientWeather.cloudZ(0f)) * tps);
    }

    /**
     * Wind at the cloud tops (m/s), which steers cirrus and anvils: the high cloud layer's wind (FINAL_ATMOSPHERE §3.4,
     * {@code ClientWeather.cloudWind(CLOUD_HIGH)}). Until the server has reported a column (an older server, the first
     * second) the grid's drift, the way the weather moves, as before.
     */
    public static Vector2f cloudUpperWind() {
        float u = ClientWeather.cloudWind(ClientWeather.CLOUD_HIGH, 0), v = ClientWeather.cloudWind(ClientWeather.CLOUD_HIGH, 1);
        if (u * u + v * v > 1e-4f) return new Vector2f(u, v);
        float mpb = metresPerBlock();
        float[] d = GRID.drift();
        return new Vector2f(d[0] * mpb * 20f, d[1] * mpb * 20f);
    }

    /**
     * Wind at the middle cloud layer (m/s, x and z), which steers altocumulus, altostratus and their virga: {@code
     * ClientWeather.cloudWind(CLOUD_MID)}. Zero until the server has reported a column; the shader then takes a
     * blend of the low and upper winds.
     */
    public static Vector2f cloudMidWind() {
        float u = ClientWeather.cloudWind(ClientWeather.CLOUD_MID, 0), v = ClientWeather.cloudWind(ClientWeather.CLOUD_MID, 1);
        return u * u + v * v > 1e-4f && Float.isFinite(u) && Float.isFinite(v) ? new Vector2f(u, v) : new Vector2f();
    }

    /**
     * The free troposphere over the player, which decides the middle and high cloud types: x static stability
     * d(theta)/dz (K/km; under about 3.5 mid-level air is conditionally unstable: altocumulus castellanus), y the
     * free-air relative humidity 0..1 (dry air under a layer: virga), z and w the bulk Richardson numbers between 850
     * and 500 hPa and between 500 and 250 hPa (under about 1-2: Kelvin-Helmholtz billows). All 0 before the first
     * column from the server (then the shader takes neutral air); held through a late server and eased over about 10 s.
     */
    public static Vector4f cloudAir() {
        return airKnown ? new Vector4f(airNow[0], airNow[1], airNow[2], airNow[3]) : new Vector4f();
    }

    /** One tick of {@link #cloudAir}: the column's stability, humidity and shear, held and eased. */
    private static void air() {
        float[] c = ClientWeather.column();
        float g = c == null ? Float.NaN : c[ClientPages.Column.GAMMA_THETA];
        if (c != null && Float.isFinite(g)) {
            float th = c[ClientPages.Column.THETA850];
            if (!(th > 200f && th < 400f)) th = 300f;
            float rh = c[ClientPages.Column.RH_FREE];
            float gk = Math.max(0.05f, Math.min(12f, g));
            float n2 = 9.81f / th * gk / 1000f;
            airHeld[0] = gk;
            airHeld[1] = Float.isFinite(rh) ? Math.max(0.01f, Math.min(1f, rh)) : AIR_NEUTRAL[1];
            airHeld[2] = richardson(n2, 4000f, c, ClientPages.Column.U850, ClientPages.Column.V850,
                    ClientPages.Column.U500, ClientPages.Column.V500);
            airHeld[3] = richardson(n2, 4900f, c, ClientPages.Column.U500, ClientPages.Column.V500,
                    ClientPages.Column.U250, ClientPages.Column.V250);
            airHeldTicks = 0;
        } else if (airHeldTicks < Integer.MAX_VALUE) {
            airHeldTicks++;
        }
        boolean held = airHeldTicks <= HOLD_TICKS;
        if (!airKnown) {
            if (!held) return;
            System.arraycopy(airHeld, 0, airNow, 0, 4);
            airKnown = true;
            return;
        }
        for (int i = 0; i < 4; i++) {
            float target = held ? airHeld[i] : AIR_NEUTRAL[i];
            airNow[i] += (target - airNow[i]) * EASE;
        }
    }

    /** Bulk Richardson number N^2 dz^2 / |dU|^2 over a layer dz metres deep, 0.01..50; 20 (stable) without the winds. */
    private static float richardson(float n2, float dz, float[] c, int u0, int v0, int u1, int v1) {
        float du = c[u1] - c[u0], dv = c[v1] - c[v0];
        if (!Float.isFinite(du) || !Float.isFinite(dv)) return AIR_NEUTRAL[2];
        float ri = n2 * dz * dz / Math.max(du * du + dv * dv, 0.25f);
        return Math.max(0.01f, Math.min(50f, ri));
    }

    /** How fast the middle (x, y) and the high (z, w) cloud layers drift now (blocks per second); see {@link #cloudDriftVelocity}. */
    public static Vector4f cloudDriftVelocityMH() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.isPaused() || mc.level.tickRateManager().isFrozen()) return new Vector4f();
        float tps = mc.level.tickRateManager().tickrate();
        int m = ClientWeather.CLOUD_MID, h = ClientWeather.CLOUD_HIGH;
        return new Vector4f(
                (float) (ClientWeather.cloudOffset(m, 1f, 0) - ClientWeather.cloudOffset(m, 0f, 0)) * tps,
                (float) (ClientWeather.cloudOffset(m, 1f, 1) - ClientWeather.cloudOffset(m, 0f, 1)) * tps,
                (float) (ClientWeather.cloudOffset(h, 1f, 0) - ClientWeather.cloudOffset(h, 0f, 0)) * tps,
                (float) (ClientWeather.cloudOffset(h, 1f, 1) - ClientWeather.cloudOffset(h, 0f, 1)) * tps);
    }

    // (the drift of the layers, x and z of each, in this frame and in the one before)
    private static final double[] DRIFT_NOW = new double[6], DRIFT_BEFORE = new double[6];
    private static int driftFrame = Integer.MIN_VALUE;

    /**
     * How far a cloud layer has drifted from the last frame to this one (blocks), for packs that build their clouds up from
     * the frames before. Their speed times the length of the frame is not that: the game ticks at most ten times a frame,
     * so in a frame of some seconds the clouds move much less, and the old picture was pushed past them, smeared into rays.
     */
    private static float driftStep(int frame, int layer, int axis) {
        if (frame != driftFrame) {
            float pt = partialTick();
            for (int i = 0; i < 6; i++) {
                double now = ClientWeather.cloudOffset(i >> 1, pt, i & 1);
                DRIFT_BEFORE[i] = driftFrame == Integer.MIN_VALUE ? now : DRIFT_NOW[i];
                DRIFT_NOW[i] = now;
            }
            driftFrame = frame;
        }
        return (float) (DRIFT_NOW[2 * layer + axis] - DRIFT_BEFORE[2 * layer + axis]);
    }

    /** The low layer's {@link #driftStep}; frame: a number that differs from one frame to the next. */
    public static Vector2f cloudDriftStep(int frame) {
        int l = ClientWeather.CLOUD_LOW;
        return new Vector2f(driftStep(frame, l, 0), driftStep(frame, l, 1));
    }

    /** The {@link #driftStep} of the middle (x, y) and the high (z, w) layers. */
    public static Vector4f cloudDriftStepMH(int frame) {
        int m = ClientWeather.CLOUD_MID, h = ClientWeather.CLOUD_HIGH;
        return new Vector4f(driftStep(frame, m, 0), driftStep(frame, m, 1), driftStep(frame, h, 0), driftStep(frame, h, 1));
    }

    /** Which pattern {@link #patternTurn} turns. */
    public static final int TURN_LOW = 0, TURN_MID = 1, TURN_HIGH = 2, TURN_MID_SHEAR = 3, TURN_HIGH_SHEAR = 4, TURN_AIR = 5;
    private static final PatternTurn[] TURNS = {new PatternTurn(), new PatternTurn(), new PatternTurn(), new PatternTurn(), new PatternTurn(), new PatternTurn()};
    private static int turnFrame = Integer.MIN_VALUE;
    private static long turnNanos;

    /** A cloud pattern's direction (x, y) and offset (z, w, metres), see {@link PatternTurn}; frame as {@link #cloudDriftStep}'s. */
    public static Vector4f patternTurn(int frame, int which) {
        origin(frame);
        if (frame != turnFrame) {
            turnFrame = frame;
            Minecraft mc = Minecraft.getInstance();
            long now = System.nanoTime();
            double s = turnNanos == 0L || mc.isPaused() ? 0 : (now - turnNanos) / 1e9, mpb = metresPerBlock();
            turnNanos = now;
            Vec3 p = mc.gameRenderer.mainCamera().position();
            float pt = partialTick();
            Vector2f up = cloudUpperWind(), mid = cloudMidWind(), low = windVector(), air = airDrift();
            // (as td_mid_wind has it)
            if (mid.lengthSquared() <= 1e-4f) mid = new Vector2f(0.5f * (1.4f * low.x + up.x), 0.5f * (1.4f * low.y + up.y));
            for (int i = 0; i < TURNS.length; i++) {
                int layer = i == TURN_LOW ? ClientWeather.CLOUD_LOW : i == TURN_MID || i == TURN_MID_SHEAR ? ClientWeather.CLOUD_MID : ClientWeather.CLOUD_HIGH;
                double dx = i == TURN_AIR ? air.x : ClientWeather.cloudOffset(layer, pt, 0), dz = i == TURN_AIR ? air.y : ClientWeather.cloudOffset(layer, pt, 1);
                boolean shear = i == TURN_MID_SHEAR || i == TURN_HIGH_SHEAR;
                double wx = i == TURN_AIR ? low.x : shear ? up.x - mid.x : up.x, wz = i == TURN_AIR ? low.y : shear ? up.y - mid.y : up.y;
                // (hardly any wind or shear: which way it goes means nothing, the pattern stays)
                if (Math.hypot(wx, wz) < 0.5) wx = wz = 0;
                TURNS[i].update((p.x - WorldOrigin.x() - dx) * mpb, (p.z - WorldOrigin.z() - dz) * mpb, wx, wz, s);
            }
        }
        PatternTurn t = TURNS[which];
        return new Vector4f((float) t.dirX(), (float) t.dirZ(), (float) t.offX(), (float) t.offZ());
    }

    /** How far the middle cloud layer (Ac/As) has drifted with its own wind (blocks); see {@link #cloudDrift}. */
    public static Vector2f cloudDriftMid() {
        float pt = partialTick();
        return new Vector2f((float) ClientWeather.cloudOffset(ClientWeather.CLOUD_MID, pt, 0),
                (float) ClientWeather.cloudOffset(ClientWeather.CLOUD_MID, pt, 1));
    }

    /** How far the high cloud layer (Ci/Cs) has drifted with its own wind (blocks), 2-4x the low layer's speed. */
    public static Vector2f cloudDriftHigh() {
        float pt = partialTick();
        return new Vector2f((float) ClientWeather.cloudOffset(ClientWeather.CLOUD_HIGH, pt, 0),
                (float) ClientWeather.cloudOffset(ClientWeather.CLOUD_HIGH, pt, 1));
    }

    public static Vector4f cloudQuality() {
        ClientSettings.CloudQuality q = ClientSettings.cloudQuality();
        // w: the simulated clouds are on the GPU
        return new Vector4f(q.steps, q.lightSteps, q.detail, heapTextureId() != 0 && cellsTextureId() != 0 ? 1f : 0f);
    }

    public static Vector4f cloudOptions() {
        // noise textures go up on the render thread (where this is asked) once they are made
        shapeTextureId();
        detailTextureId();
        float reach = ClientSettings.cloudDistanceKm() * 1000f / metresPerBlock();
        return new Vector4f(ClientSettings.cloudShadows() ? 1f : 0f, reach, noiseReady() ? 1f : 0f,
                ClientSettings.cloudReplacePack() ? waitsForWeather() ? 2f : 1f : 0f);
    }

    /** The wind's slant of rain and snow (uPrecipSlant), see the table above. */
    public static Vector4f precipSlant() {
        return com.github.xandergos.terraindiffusionmc.client.weather.PrecipSlant.uniform();
    }

    /** The temperature grade (uTempGrade), see the table above. */
    public static Vector4f tempGrade() {
        float pt = partialTick();
        float temp = Float.isNaN(gradeTemp) ? 15f : oGradeTemp + (gradeTemp - oGradeTemp) * pt;
        float open = oOutdoors + (outdoors - oOutdoors) * pt;
        float strength = wanted && ClientWeather.active() ? ClientSettings.temperatureColour() / 100f * open : 0f;
        float heat = wanted && ClientSettings.heatShimmer() ? oShimmer + (shimmer - oShimmer) * pt : 0f;
        // the shimmer's clock: stops while the game is paused and wraps at 20 pi s, the period of
        // all its waves (td_heat_shimmer_offset), so it never jumps
        long now = System.nanoTime();
        if (shimmerNanos != 0L && !Minecraft.getInstance().isPaused()) {
            shimmerClock = (shimmerClock + Math.min((now - shimmerNanos) / 1e9, 0.25)) % (20.0 * Math.PI);
        }
        shimmerNanos = now;
        return new Vector4f(temp, strength, heat, (float) shimmerClock);
    }

    public static Vector2f windOffset() {
        float pt = partialTick();
        return new Vector2f((float) (oWindX + (windX - oWindX) * pt), (float) (oWindZ + (windZ - oWindZ) * pt));
    }

    public static Vector2f airDrift() {
        float pt = partialTick();
        return new Vector2f((float) (oAirX + (airX - oAirX) * pt), (float) (oAirZ + (airZ - oAirZ) * pt));
    }

    /** Dew on open surfaces around the player (x, 0..1) and the share of it that is frost (y); 0 without the weather. */
    public static Vector2f dew() {
        if (DEW_TEST != null) return new Vector2f(DEW_TEST[0], DEW_TEST[1]);
        if (!wanted || !ClientWeather.active()) return new Vector2f();
        return new Vector2f(ClientWeather.dew(), ClientWeather.frost());
    }

    /**
     * The ground fog's texture (uGroundFogTex): one texel per cell of the AIR page, R the fog lying there (radiation
     * fog in valley pools, sea fog: the stronger), G its flat top as (metres above sea + 500) / 6000. Remade on the
     * render thread when a new page arrives; a 1x1 texel of no fog without one.
     */
    public static int groundFogTextureId() {
        if (failed) return 0;
        try {
            boolean fresh = groundFogTexture == 0;
            if (fresh) groundFogTexture = GL11.glGenTextures();
            var page = wanted && ClientWeather.active() ? ClientWeather.pages().air() : null;
            // (the top is held under the cloud base: rebuilt when the base moves by more than 50 m)
            boolean baseMoved = Float.isNaN(groundFogBase) || Math.abs(baseMetres - groundFogBase) > 50f;
            if (fresh || page != groundFogPage || (page != null && baseMoved)) {
                groundFogPage = page;
                groundFogBase = baseMetres;
                float[] texels = page == null ? null : groundFogTexels(page, baseMetres);
                if (texels == null) {
                    uploadTo(groundFogTexture, new float[4], 1, 1, true);
                    java.util.Arrays.fill(GROUND_FOG_BOX, 0);
                } else {
                    uploadTo(groundFogTexture, texels, page.nx, page.nz, true);
                    GROUND_FOG_BOX[0] = page.originX;
                    GROUND_FOG_BOX[1] = page.originZ;
                    GROUND_FOG_BOX[2] = page.nx * (double) page.cellBlocks;
                    GROUND_FOG_BOX[3] = page.nz * (double) page.cellBlocks;
                }
            }
        } catch (Throwable t) {
            failed = true;
            LOG.warn("Could not make the ground fog texture for shader packs", t);
        }
        return groundFogTexture;
    }

    /** The ground fog texture's box: north-west corner and size (blocks); 0 while there is none. */
    public static Vector4f groundFogBox(int frame) {
        origin(frame);
        groundFogTextureId();
        return box(GROUND_FOG_BOX);
    }

    /** A box in the world (x, z, width, height; no width: none) as the shaders count it, from the {@link WorldOrigin}. */
    private static Vector4f box(double[] b) {
        return b[2] <= 0 ? new Vector4f() : new Vector4f(WorldOrigin.fromX(b[0]), WorldOrigin.fromZ(b[1]), (float) b[2], (float) b[3]);
    }

    /**
     * The texels of the ground fog from an AIR page: the fog (or the sea fog, the stronger of the two) and its top,
     * from the page's FOG_TOP, else as the air model reckons it (50 m plus 150 m for thick fog over the ground),
     * held under the cloud base {@code baseM}; null if the page has no fog at all.
     */
    static float[] groundFogTexels(com.github.xandergos.terraindiffusionmc.weather.core.FieldCodec.Page page, float baseM) {
        short FOG = com.github.xandergos.terraindiffusionmc.weather.core.FieldIds.FOG;
        float[] fog = page.get(FOG);
        float[] fogTop = page.get(com.github.xandergos.terraindiffusionmc.weather.core.FieldIds.FOG_TOP);
        float[] sea = page.get(com.github.xandergos.terraindiffusionmc.weather.core.FieldIds.SEA_FOG);
        float[] seaTop = page.get(com.github.xandergos.terraindiffusionmc.weather.core.FieldIds.SEA_FOG_TOP);
        float[] zg = page.get(com.github.xandergos.terraindiffusionmc.weather.core.FieldIds.ZG);
        int n = page.size();
        if (n <= 0 || (fog == null && sea == null && FOG_TEST == null)) return null;
        float[] out = new float[n * 4];
        for (int k = 0; k < n; k++) {
            float ground = zg == null || Float.isNaN(zg[k]) ? Float.NaN : zg[k];
            float f = 0f, top = Float.NEGATIVE_INFINITY;
            float a = fog == null ? 0f : nan0(fog[k]);
            if (a > 0.01f) {
                float t = fogTop != null && !Float.isNaN(fogTop[k]) ? fogTop[k] : ground + 50f + 150f * a;
                if (!Float.isNaN(t)) {
                    f = a;
                    top = t;
                }
            }
            float b = sea == null ? 0f : nan0(sea[k]);
            if (b > 0.01f) {
                float t = seaTop != null && !Float.isNaN(seaTop[k]) ? seaTop[k] : (Float.isNaN(ground) ? 100f : Math.max(ground, 0f) + 100f);
                f = Math.max(f, b);
                top = Math.max(top, t);
            }
            if (FOG_TEST != null) {
                f = FOG_TEST[0];
                top = FOG_TEST[1];
            }
            if (f <= 0.01f || top == Float.NEGATIVE_INFINITY) continue;
            top = Math.min(top, baseM);
            out[k * 4] = Math.min(1f, f);
            out[k * 4 + 1] = Math.max(0f, Math.min(1f, (top + 500f) / 6000f));
        }
        fillEdgeTops(out, page.nx, page.nz);
        return out;
    }

    /**
     * Gives the cells without fog next to fogged ones the highest top of those neighbours: the texture is filtered
     * linearly, so a cell left at G = 0 (a top of -500 m) would drag the fog's top down by hundreds of metres across
     * the edge of every patch; with this only the fog (R) fades there and the top stays flat.
     */
    static void fillEdgeTops(float[] texels, int nx, int nz) {
        if (nx <= 0 || nz <= 0 || nx * nz * 4 > texels.length) return;
        float[] g = new float[nx * nz];
        for (int k = 0; k < g.length; k++) g[k] = texels[k * 4 + 1];
        for (int j = 0; j < nz; j++) {
            for (int i = 0; i < nx; i++) {
                int k = i + j * nx;
                if (texels[k * 4] > 0f) continue;
                float best = -1f;
                for (int dj = -1; dj <= 1; dj++) {
                    for (int di = -1; di <= 1; di++) {
                        int a = i + di, b = j + dj;
                        if ((di | dj) == 0 || a < 0 || b < 0 || a >= nx || b >= nz) continue;
                        int q = a + b * nx;
                        if (texels[q * 4] > 0f) best = Math.max(best, g[q]);
                    }
                }
                if (best >= 0f) texels[k * 4 + 1] = best;
            }
        }
    }

    private static float nan0(float v) {
        return Float.isNaN(v) ? 0f : v;
    }

    private static float[] testPair(String key) {
        String v = System.getProperty(key);
        if (v == null || v.isBlank()) return null;
        try {
            String[] p = v.split(",");
            return new float[]{Float.parseFloat(p[0].trim()), p.length > 1 ? Float.parseFloat(p[1].trim()) : 0f};
        } catch (RuntimeException e) {
            LOG.warn("Ignoring -D{}={}", key, v);
            return null;
        }
    }

    // --- wind waves (td_photon_waves.glsl) -------------------------------------------------------

    private static final SeaStateMemory SEA = SeaStates.memory();
    private static final SeaTiles TILES = new SeaTiles(0x5EA5EEDL);
    /** The waves shown, and the next moment's, which a thread of their own computes while this one is drawn. */
    private static SeaTiles.Frame waveFrame;
    private static java.util.concurrent.CompletableFuture<SeaTiles.Frame> waveNext;
    private static java.util.concurrent.ExecutorService waveThread;
    private static SeaTiles.Sea waveSea;
    private static int seaTexture, tileTexture;
    private static Object seaPage;
    private static final double[] SEA_BOX = new double[4];
    /** The sea state shown: blended from {@code seaFrom} to {@code seaTo} over {@link #SEA_BLEND_S} after each page. */
    private static float[] seaFrom, seaTo, seaShown;
    private static int seaNx, seaNz, seaCx0, seaCz0, seaCellBlocks, seaTexW, seaTexH;
    private static long seaBlendStart, seaLastUpload;
    private static final double SEA_BLEND_S = 5.0;
    private static double waveTime = Double.NaN, wavePeakM = 0;
    private static double waveCpBlocks = 0, waveDirWs = 0;
    /** The waves' own clock (s): real time, stopped while the game is paused; never the server's game time. */
    private static double waveClock;
    private static long waveNanos;
    /** How far the whitecaps' lace has travelled with the crests (blocks, x and z). */
    private static double laceX, laceZ;
    private static boolean wavesReady, wavesFailed;

    /** Whether the weather's waves are drawn: the setting, a pack, the weather. */
    private static boolean wavesWanted() {
        return wanted && !wavesFailed && ClientWeather.active() && ClientSettings.oceanWaves() != ClientSettings.OceanWaves.OFF;
    }

    private static void waveFailure(String what, Throwable t) {
        wavesFailed = true;
        wavesReady = false;
        LOG.warn("Could not make the {} for shader packs; the weather's waves are off for this session", what, t);
    }

    /**
     * The sea state's texture (uSeaStateTex): the AIR page's cells stepped through {@link SeaStateMemory} each time a
     * page arrives (every 5 s), blended from the state shown to the new one over 5 s (uploaded at most 10 times a
     * second) so wave heights and directions never step; one calm cell without one. Its last rows are the waves' ({@link #show}).
     */
    public static int seaStateTextureId() {
        if (failed) return 0;
        try {
            boolean fresh = seaTexture == 0;
            if (fresh) seaTexture = GL11.glGenTextures();
            var page = wavesWanted() ? ClientWeather.pages().air() : null;
            long now = System.nanoTime();
            if (fresh || page != seaPage) {
                seaPage = page;
                short U = com.github.xandergos.terraindiffusionmc.weather.core.FieldIds.U10;
                float[] u = page == null ? null : page.get(U);
                float[] v = page == null ? null : page.get(com.github.xandergos.terraindiffusionmc.weather.core.FieldIds.V10);
                if (u == null || v == null) {
                    seaFrom = seaTo = seaShown = null;
                    uploadSea(new float[4], 1, 1);
                    java.util.Arrays.fill(SEA_BOX, 0);
                    waveFallback();
                } else {
                    float[] texels = SeaStates.step(page);
                    int cx0 = Math.floorDiv(page.originX, page.cellBlocks), cz0 = Math.floorDiv(page.originZ, page.cellBlocks);
                    seaFrom = seaShown == null || seaCellBlocks != page.cellBlocks ? texels.clone()
                            : regrid(seaShown, seaNx, seaNz, seaCx0, seaCz0, texels, page.nx, page.nz, cx0, cz0);
                    seaTo = texels;
                    seaNx = page.nx;
                    seaNz = page.nz;
                    seaCx0 = cx0;
                    seaCz0 = cz0;
                    seaCellBlocks = page.cellBlocks;
                    seaBlendStart = now;
                    seaShown = seaFrom.clone();
                    uploadSea(seaShown, page.nx, page.nz);
                    seaLastUpload = now;
                    SEA_BOX[0] = page.originX;
                    SEA_BOX[1] = page.originZ;
                    SEA_BOX[2] = page.nx * (double) page.cellBlocks;
                    SEA_BOX[3] = page.nz * (double) page.cellBlocks;
                    wavePeakM = SEA.longestPeakM();
                    Vec3 eye = waveCamera();
                    double[] here = eye == null ? null : SEA.at(eye.x, eye.z, page.cellBlocks);
                    if (here != null) {
                        // the sea the waves' pictures take their shape from
                        double wu = ClientWeather.openWindU(), wv = ClientWeather.openWindV(), wind = Math.atan2(wv, wu);
                        boolean ws = here[0] > 0.02;
                        waveSea = new SeaTiles.Sea(here[0], here[1], ws ? here[2] : wind, ClientWeather.openWindSpeed(), wind, here[3], here[4], here[5]);
                        waveDirWs = ws ? here[2] : here[3] > 0.02 ? here[5] : wind;
                        waveCpBlocks = ws ? SeaSpectrum.G * here[1] / (2 * Math.PI) / waveMetresPerBlock() : 0;
                    } else {
                        waveCpBlocks = 0;
                    }
                    if (wavePeakM <= 0) waveFallback();
                }
            } else if (seaTo != null && seaShown != null && now - seaLastUpload > 100_000_000L) {
                double f = (now - seaBlendStart) / 1e9 / SEA_BLEND_S;
                if (f < 1.0 + 0.2) {
                    float w = (float) Math.min(1.0, f);
                    for (int i = 0; i < seaShown.length; i++) seaShown[i] = seaFrom[i] + (seaTo[i] - seaFrom[i]) * w;
                    uploadSea(seaShown, seaNx, seaNz);
                    seaLastUpload = now;
                }
            }
        } catch (Throwable t) {
            waveFailure("sea state texture", t);
        }
        return seaTexture;
    }

    private static void uploadSea(float[] texels, int nx, int nz) {
        int w = Math.max(nx, SeaTiles.DATA_W), h = nz * 3 + SeaTiles.BANDS;
        if (nx < SeaTiles.DATA_W && nz > 1) throw new IllegalStateException("a weather page only " + nx + " cells wide");
        if (w != seaTexW || h != seaTexH) {
            uploadTo(seaTexture, new float[w * h * 4], w, h, true);
            seaTexW = w;
            seaTexH = h;
            if (waveFrame != null) uploadPart(seaTexture, waveFrame.data, 0, h - SeaTiles.BANDS, SeaTiles.DATA_W, SeaTiles.BANDS);
        }
        uploadPart(seaTexture, texels, 0, 0, nx, texels.length / 4 / nx);
    }

    /**
     * The state shown before a page, moved onto the new page's cells (by cell index; new cells start at the new
     * state). The kind of water and the depth are the new page's.
     */
    static float[] regrid(float[] old, int onx, int onz, int ocx0, int ocz0, float[] neu, int nx, int nz, int cx0, int cz0) {
        float[] out = neu.clone();
        int n = nx * nz, on = onx * onz;
        for (int j = 0; j < nz; j++) {
            for (int i = 0; i < nx; i++) {
                int oi = cx0 + i - ocx0, oj = cz0 + j - ocz0;
                if (oi < 0 || oj < 0 || oi >= onx || oj >= onz) continue;
                int k = i + j * nx, ok = oi + oj * onx;
                for (int b = 0; b < 3; b++) {
                    for (int c = 0; c < 4; c++) {
                        if (b == 2 && c >= 2) continue;
                        out[(b * n + k) * 4 + c] = old[(b * on + ok) * 4 + c];
                    }
                }
            }
        }
        return out;
    }

    /** Without a sea state: the reference sea is the open wind's over a 200 km fetch (what the shader draws then). */
    private static void waveFallback() {
        double u = ClientWeather.active() ? ClientWeather.openWindSpeed() : 0;
        double[] fl = SeaSpectrum.fetchLimited(Math.max(u, 1), 200_000);
        wavePeakM = SeaSpectrum.G * fl[1] * fl[1] / (2 * Math.PI);
        waveDirWs = Math.atan2(ClientWeather.openWindV(), ClientWeather.openWindU());
        waveSea = new SeaTiles.Sea(fl[0], fl[1], waveDirWs, u, waveDirWs, 0, 0, waveDirWs);
        waveCpBlocks = u >= 1 ? SeaSpectrum.G * fl[1] / (2 * Math.PI) / waveMetresPerBlock() : 0;
    }

    /** The waves' pictures (uSeaTileTex) and the numbers that go with them (the last rows of uSeaStateTex), for this frame. */
    private static void waveStep() {
        if (failed) return;
        try {
            seaStateTextureId();
            // the clock steps once a frame (the calls of one frame are less than 3 ms apart)
            long now = System.nanoTime();
            if (waveNanos == 0L) waveNanos = now;
            if (now - waveNanos > 3_000_000L) {
                double dt = Math.min((now - waveNanos) / 1e9, 0.25);
                if (!Minecraft.getInstance().isPaused()) {
                    waveClock += dt;
                    laceX += 0.8 * waveCpBlocks * Math.cos(waveDirWs) * dt;   // breaking crests travel at about 0.8 c
                    laceZ += 0.8 * waveCpBlocks * Math.sin(waveDirWs) * dt;
                }
                waveNanos = now;
            }
            double t = waveClock;
            if (t != waveTime) {
                waveTime = t;
                ClientSettings.OceanWaves q = ClientSettings.oceanWaves();
                Vec3 eye = waveCamera();
                if (!wavesWanted() || eye == null) {
                    wavesReady = false;
                } else {
                    if (seaPage == null || wavePeakM <= 0 || waveSea == null) waveFallback();
                    waveFrames(t, eye, q.bands);
                }
            }
        } catch (Throwable t) {
            waveFailure("wave texture", t);
        }
    }

    /**
     * Shows the waves of the moment the thread was asked for a frame ago, and asks for the next. The first of all, and
     * the first after a jump of the camera, are computed here.
     */
    private static void waveFrames(double t, Vec3 eye, int bands) {
        double step = Double.isNaN(waveAsked) ? 0 : Math.max(0, Math.min(0.1, t - waveAsked));
        waveAsked = t;
        SeaTiles.Frame spare = null;
        boolean far = waveFrame != null && Math.abs(eye.x - waveFrame.anchorX) + Math.abs(eye.z - waveFrame.anchorZ) > 2048;
        if (waveNext != null && (far || waveNext.isDone())) {
            spare = waveFrame;
            waveFrame = waveNext.join();
            waveNext = null;
            show(waveFrame);
        }
        if (waveFrame == null || far || !wavesReady) {
            if (waveNext != null) spare = waveNext.join();
            waveNext = null;
            waveFrame = TILES.compute(spare != null ? spare : new SeaTiles.Frame(), t, eye.x, eye.z, waveMetresPerBlock(), waveSea, wavePeakM, bands);
            spare = null;
            show(waveFrame);
        }
        if (waveNext == null) {
            if (waveThread == null) {
                waveThread = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                    Thread th = new Thread(r, "Terrain Diffusion waves");
                    th.setDaemon(true);
                    return th;
                });
            }
            SeaTiles.Frame into = spare != null ? spare : new SeaTiles.Frame();
            SeaTiles.Sea sea = waveSea;
            double mpb = waveMetresPerBlock(), longest = wavePeakM, x = eye.x, z = eye.z, at = t + step;
            waveNext = java.util.concurrent.CompletableFuture.supplyAsync(() -> TILES.compute(into, at, x, z, mpb, sea, longest, bands), waveThread);
        }
        wavesReady = true;
    }

    private static double waveAsked = Double.NaN;
    private static boolean tilesLaid;

    /** Another world: the waves start anew. */
    private static void waveReset() {
        if (waveNext != null) waveNext.join();
        waveNext = null;
        waveFrame = null;
        waveSea = null;
        waveAsked = Double.NaN;
        TILES.reset();
    }

    /** Uploads a moment's waves. */
    private static void show(SeaTiles.Frame f) {
        uploadPart(seaTexture, f.data, 0, seaTexH - SeaTiles.BANDS, SeaTiles.DATA_W, SeaTiles.BANDS);
        boolean fresh = !tilesLaid;
        if (tileTexture == 0) tileTexture = GL11.glGenTextures();
        tilesLaid = true;
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int unpackBuffer = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        if (unpackBuffer != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tileTexture);
        if (fresh) {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL31.GL_RGBA16_SNORM, SeaTiles.ATLAS_W, SeaTiles.ATLAS_H, 0, GL11.GL_RGBA, GL11.GL_SHORT, (java.nio.ByteBuffer) null);
        }
        for (int b = 0; b < SeaTiles.BANDS; b++) {
            if (!f.active[b]) continue;
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, b % SeaTiles.COLUMNS * SeaTiles.CELL_W, b / SeaTiles.COLUMNS * SeaTiles.CELL_H,
                    SeaTiles.CELL_W, SeaTiles.CELL_H, GL11.GL_RGBA, GL11.GL_SHORT, f.texels[b]);
        }
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        if (unpackBuffer != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
    }

    /** The waves' pictures (uSeaTileTex). */
    public static int seaTileTextureId() {
        waveStep();
        if (tileTexture == 0) {
            tileTexture = GL11.glGenTextures();
            uploadTo(tileTexture, new float[4], 1, 1, true);
        }
        return tileTexture;
    }

    private static int riverTexture;
    private static float[] riverShown;
    private static final int[] RIVER_CORNER = new int[2];

    /** The rivers' surface round the player (uRiverTex, {@code RiverSurface}); a 1x1 texel of still water without. */
    public static int riverTextureId() {
        if (failed) return 0;
        try {
            boolean fresh = riverTexture == 0;
            if (fresh) riverTexture = GL11.glGenTextures();
            float[] t = com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.riverTexels();
            if (fresh || t != riverShown) {
                int[] c = t == null ? null : com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.riverCorner(t);
                if (c == null) {
                    if (fresh || riverShown != null) uploadTo(riverTexture, new float[4], 1, 1, true);
                    riverShown = null;
                } else {
                    int n = com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.riverSize();
                    uploadTo(riverTexture, t, n, n, fresh || riverShown == null);
                    riverShown = t;
                    RIVER_CORNER[0] = c[0];
                    RIVER_CORNER[1] = c[1];
                }
            }
        } catch (Throwable t) {
            waveFailure("river texture", t);
        }
        return riverTexture;
    }

    private static int riverWakeTexture;
    private static float[] riverWakeShown;

    /**
     * The rivers' surface with the wakes of what stands in them (uRiverWakeTex, {@code WakeTexture}). For packs that read this
     * one instead of uRiverTex: both in one texture, as a water program has no unit to spare for a second.
     */
    public static int riverWakeTextureId() {
        riverTextureId();   // (brings RIVER_CORNER up to date, which both go by)
        if (failed) return 0;
        try {
            boolean fresh = riverWakeTexture == 0;
            if (fresh) riverWakeTexture = GL11.glGenTextures();
            if (riverShown == null) {
                if (fresh || riverWakeShown != null) uploadTo(riverWakeTexture, new float[4], 1, 1, true);
                com.github.xandergos.terraindiffusionmc.client.surf.WakeTexture.lost();
            } else {
                if (riverWakeShown != riverShown) {
                    com.github.xandergos.terraindiffusionmc.client.surf.WakeTexture.river(riverWakeTexture, riverShown,
                            com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.riverSea(riverShown),
                            com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.riverLips(riverShown),
                            com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.riverBed(riverShown),
                            com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.riverSize(), riverWakeShown == null);
                }
                com.github.xandergos.terraindiffusionmc.client.surf.WakeTexture.wakes(riverWakeTexture);
            }
            riverWakeShown = riverShown;
        } catch (Throwable t) {
            waveFailure("river wake texture", t);
        }
        return riverWakeTexture;
    }

    /** uRiverBox: the texture's north-west corner relative to the camera's block, its size (0: none), its clock in cycles of 3.2 s. */
    public static Vector4f riverBox() {
        if (riverWakeTexture != 0) riverWakeTextureId();
        else riverTextureId();
        Vec3 eye = waveCamera();
        com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.stepClock();
        if (riverShown == null || eye == null) return new Vector4f(0f, 0f, 0f, (float) (com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.clock() / 3.2 % 256));
        return new Vector4f((float) (RIVER_CORNER[0] - Math.floor(eye.x)), (float) (RIVER_CORNER[1] - Math.floor(eye.z)),
                com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.riverSize(),
                (float) (com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.clock() / 3.2 % 256));
    }

    /** uWakeBox: the camera's block modulo the wakes' 128 blocks, how far from it their picture holds (0: none). */
    public static Vector4f wakeBox() {
        Vec3 eye = waveCamera();
        int span = com.github.xandergos.terraindiffusionmc.client.surf.WakeTexture.SPAN;
        float reach = riverWakeShown == null || eye == null ? 0f
                : Math.min(ClientSettings.riverWakes().reach, com.github.xandergos.terraindiffusionmc.client.surf.WakeTexture.reach(eye.x, eye.z));
        if (reach <= 0f) return new Vector4f(0f, 0f, 0f, 0f);
        return new Vector4f(Math.floorMod((int) Math.floor(eye.x), span), Math.floorMod((int) Math.floor(eye.z), span), reach, 0f);
    }

    /** The render camera's position (freecam, replay), else the camera entity's eye. */
    private static Vec3 waveCamera() {
        Minecraft mc = Minecraft.getInstance();
        try {
            Vec3 p = mc.gameRenderer.mainCamera().position();
            if (p != null) return p;
        } catch (Throwable ignored) {
            // before the first frame
        }
        Entity e = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
        return e == null ? null : e.getEyePosition();
    }

    public static Vector4f seaStateBox(int frame) {
        origin(frame);
        seaStateTextureId();
        return box(SEA_BOX);
    }

    public static Vector4f waveSets() {
        waveStep();
        if (!wavesReady || !wavesWanted()) return new Vector4f();
        ClientSettings.OceanWaves q = ClientSettings.oceanWaves();
        return new Vector4f(q.bands, q.coarser, q.parallax, 1f);
    }

    public static Vector4f waveCtl() {
        float mean = ClientWeather.active() ? ClientWeather.openWindSpeed() : 0f;
        float gust = Math.min(1f, windGust() / Math.max(mean, 1f));
        return new Vector4f(ClientSettings.waveFoam() ? 1f : 0f, gust, 1f, 0f);
    }

    /** The anchor, exact at any distance: xy = A mod 4096, zw = floor(A / 4096). */
    public static Vector4f waveAnchor() {
        waveStep();
        if (waveFrame == null) return new Vector4f();
        double x = waveFrame.anchorX, z = waveFrame.anchorZ;
        double hx = Math.floor(x / 4096), hz = Math.floor(z / 4096);
        return new Vector4f((float) (x - hx * 4096), (float) (z - hz * 4096), (float) hx, (float) hz);
    }

    /** The foam lace's lattice offsets (see the table above). */
    public static Vector4f waveNoise() {
        waveStep();
        if (waveFrame == null) return new Vector4f();
        double x = waveFrame.anchorX, z = waveFrame.anchorZ;
        double mpb = waveMetresPerBlock();
        return new Vector4f(lattice(x - laceX, mpb / 2.5), lattice(z - laceZ, mpb / 2.5),
                lattice(x - laceX, mpb / 0.8), lattice(z - laceZ, mpb / 0.8));
    }

    /** The cat's-paws' lattice offset (see the table above). */
    public static Vector4f waveNoise2() {
        waveStep();
        if (waveFrame == null) return new Vector4f();
        double x = waveFrame.anchorX, z = waveFrame.anchorZ;
        float pt = partialTick();
        double ax = oAirX + (airX - oAirX) * pt + airWrapsX * AIR_WRAP, az = oAirZ + (airZ - oAirZ) * pt + airWrapsZ * AIR_WRAP;
        double s = waveMetresPerBlock() / 220.0;
        return new Vector4f(lattice(x - ax, s), lattice(z - az, s), 0f, 0f);
    }

    /** (blocks x cells per block) modulo the noise's 65536-cell period. */
    private static float lattice(double blocks, double cellsPerBlock) {
        double c = blocks * cellsPerBlock;
        return (float) (c - 65536.0 * Math.floor(c / 65536.0));
    }

    public static float windPhase() {
        return (float) (oPhase + (phase - oPhase) * partialTick());
    }

    private static float partialTick() {
        return Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }
}
