package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.PlanetPayload;
import com.github.xandergos.terraindiffusionmc.world.PlanetWrapPayload;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Planet worlds on the client ({@link WorldPlanet}): learns from the server whether the world is a planet, and holds
 * the player (and the boat or horse they steer) still just after a wrap over an edge until the ground they landed on
 * has arrived, then gives their speed back. Without the hold the player would sink into the not-yet-loaded ground or
 * the boat would drift on.
 */
public final class PlanetClient {
    private PlanetClient() {}

    /** Ticks a hold lasts at most. */
    private static final int HOLD_TICKS = 60;
    private static int holdTicks;
    private static Vec3 playerVelocity, vehicleVelocity;
    /** The player's x when the wrap was announced; the hold waits for the teleport itself before judging the ground. */
    private static double wrapFromX;
    private static boolean arrived;

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(PlanetPayload.TYPE, (payload, context) -> {
            // with the integrated server the state is already set (one JVM)
            if (Minecraft.getInstance().hasSingleplayerServer()) return;
            ContinentSize[] all = ContinentSize.values();
            ContinentSize size = payload.continentSize() >= 0 && payload.continentSize() < all.length
                    ? all[payload.continentSize()] : ContinentSize.DEFAULT;
            WorldPlanet.set(payload.version(), size, payload.scale());
        });
        ClientPlayNetworking.registerGlobalReceiver(PlanetWrapPayload.TYPE, (payload, context) -> onWrap(payload));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            holdTicks = 0;
            playerVelocity = vehicleVelocity = null;
            // a remote planet must not stay a planet for the next (endless) server; the integrated server resets its own
            if (!client.hasSingleplayerServer()) WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, 2);
        });
        ClientTickEvents.START_CLIENT_TICK.register(PlanetClient::tick);
    }

    private static Vec3 mirror(Vec3 v, boolean mirrored) {
        return v == null ? null : mirrored ? new Vec3(v.x, v.y, -v.z) : v;
    }

    private static void onWrap(PlanetWrapPayload p) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        // the teleport that follows keeps the speed (relative) or mirrors it (over a pole)
        playerVelocity = mirror(player.getDeltaMovement(), p.mirrored());
        Entity v = player.getControlledVehicle();
        vehicleVelocity = v == null ? null : mirror(v.getDeltaMovement(), p.mirrored());
        holdTicks = HOLD_TICKS;
        // the payload comes before the teleport: until the position packet moves the player (by a whole or half a
        // circumference in x) the chunks round them are the old place's, loaded, and would end the hold at once
        wrapFromX = player.getX();
        arrived = false;
    }

    private static void tick(Minecraft client) {
        if (holdTicks <= 0) return;
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            holdTicks = 0;
            return;
        }
        if (!arrived) arrived = Math.abs(player.getX() - wrapFromX) > WorldPlanet.periodBlocks() / 4.0;
        int cx = player.blockPosition().getX() >> 4, cz = player.blockPosition().getZ() >> 4;
        boolean ready = arrived;
        for (int dx = -1; dx <= 1 && ready; dx++)
            for (int dz = -1; dz <= 1 && ready; dz++)
                ready = client.level.getChunkSource().hasChunk(cx + dx, cz + dz);
        Entity vehicle = player.getControlledVehicle();
        if (ready || --holdTicks <= 0) {
            if (playerVelocity != null) player.setDeltaMovement(playerVelocity);
            if (vehicle != null && vehicleVelocity != null) vehicle.setDeltaMovement(vehicleVelocity);
            playerVelocity = vehicleVelocity = null;
            holdTicks = 0;
            return;
        }
        player.setDeltaMovement(Vec3.ZERO);
        if (vehicle != null) vehicle.setDeltaMovement(Vec3.ZERO);
    }
}
