package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.PlanetWrap;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Planet worlds: a vehicle move sent before the client saw its vehicle wrapped over an edge would move it back by a
 * whole circumference (in singleplayer without the "moved too quickly" check, sweeping collisions over millions of
 * blocks). Such stale packets are dropped.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class PlanetVehicleMoveMixin {
    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleMoveVehicle", cancellable = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V"))
    private void terrainDiffusion$dropStaleVehicleMove(ServerboundMoveVehiclePacket packet, CallbackInfo ci) {
        Entity root = player.getRootVehicle();
        if (root != player && PlanetWrap.staleMove(packet.position().x(), packet.position().z(), root)) ci.cancel();
    }
}
