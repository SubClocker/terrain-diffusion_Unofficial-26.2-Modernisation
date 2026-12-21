package com.github.xandergos.terraindiffusionmc.client.sun;

import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.sun.CelestialFrame;
import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import com.github.xandergos.terraindiffusionmc.weather.sun.SunPayload;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Client side of the climate sun (WP2 S0, D3): receives the player's φ_eff from the server, eases it, and computes
 * once per frame the sky's rotations at the camera ({@link CelestialFrame}) for the vanilla sky and for Iris, at the
 * camera's local solar time (planet worlds: {@link LocalSun#longitudeOffsetHours}).
 */
public final class ClientSky {
    private ClientSky() {}

    private static final CelestialFrame.Sky SKY = new CelestialFrame.Sky();
    private static long frameKey = Long.MIN_VALUE;

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(SunPayload.TYPE, (p, ctx) -> {
            // snap while the overworld's sky is not on show (another dimension, or no level yet)
            ClientLevel level = ctx.client().level;
            boolean hidden = level == null || level.dimension() != net.minecraft.world.level.Level.OVERWORLD;
            LocalSun.setClient(p.climate(), p.phiDeg(), p.gxPerBlock(), p.gzPerBlock(), p.x0(), p.z0(), p.snap() || hidden);
        });
        ClientTickEvents.END_CLIENT_TICK.register(c -> LocalSun.tickClient());
        ClientPlayConnectionEvents.DISCONNECT.register((h, c) -> LocalSun.resetClient());
    }

    /** Whether the climate sun draws the current level's sky. */
    public static boolean active() {
        ClientLevel level = Minecraft.getInstance().level;
        return level != null && LocalSun.active(level);
    }

    private static final boolean IRIS = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("iris");

    /**
     * Whether a shader pack is given its own sun convention this frame ("Shader sun &amp; shadows",
     * {@link com.github.xandergos.terraindiffusionmc.weather.sun.ShaderSunMode}); false without Iris or a shader pack.
     */
    public static boolean packSun() {
        if (!IRIS) return false;
        try {
            return com.github.xandergos.terraindiffusionmc.client.shader.ShaderSun.packSun();
        } catch (Throwable t) {
            return false;
        }
    }

    /** The sunPathRotation by which Iris tilts the vanilla sky's sun, moon and stars (0 without Iris or a pack). */
    public static float irisSkyTilt() {
        if (!IRIS) return 0f;
        try {
            return com.github.xandergos.terraindiffusionmc.client.shader.ShaderSun.sunPathRotation();
        } catch (Throwable t) {
            return 0f;
        }
    }

    /**
     * The camera's local clock (ticks; tick 0 is local 06:00): the overworld clock plus the longitude's offset on a
     * planet world ({@link LocalSun#localClock}), the clock itself elsewhere.
     */
    public static long localClock() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return 0L;
        return LocalSun.localClock(level, mc.gameRenderer.mainCamera().position().x, level.getOverworldClockTime());
    }

    /**
     * The tick of an OptiFine-style day (0..23999: 0 at the real sunrise, 6000 at local noon, 12000 at the real sunset)
     * of this frame's sun phase ({@link CelestialFrame.Sky#phaseDeg}), for shader uniforms that count the day in ticks.
     */
    public static int phaseTick() {
        int t = (int) Math.floor(SunModel.optifineSunAngle(sky().phaseDeg) * 24000.0);
        return Math.max(0, Math.min(23999, t));
    }

    /** The sky at the camera for this frame (recomputed when the clock or the camera block changes). */
    public static CelestialFrame.Sky sky() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return SKY;
        Camera cam = mc.gameRenderer.mainCamera();
        Vec3 pos = cam.position();
        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        double clock = level.getOverworldClockTime() + (double) pt;
        long key = Double.doubleToLongBits(clock) * 31 + (long) Math.floor(pos.x) * 7919 + (long) Math.floor(pos.z);
        if (key != frameKey) {
            frameKey = key;
            // the camera's local solar time (planet worlds: the longitude's offset, fractional for a smooth sky)
            double local = clock + LocalSun.longitudeOffsetHours(level, pos.x) * SolarTime.TICKS_PER_HOUR;
            CelestialFrame.compute(local, LocalSun.phiAtBlock(level, pos.x, pos.z), SKY);
        }
        return SKY;
    }
}
