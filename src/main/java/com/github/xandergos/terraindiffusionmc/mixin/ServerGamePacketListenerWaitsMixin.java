package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.github.xandergos.terraindiffusionmc.world.PlayerWaits;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@link PlayerWaits}: a player whose land is not finished is treated like one whose own game is still loading. The game
 * asks that before it listens to his movements, his blows, what he uses, breaks, places or rides, and before it hurts him.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerWaitsMixin {
    @Shadow
    public ServerPlayer player;
    @Shadow
    private Vec3 awaitingPositionFromClient;

    @ModifyReturnValue(method = "hasClientLoaded", at = @At("RETURN"))
    private boolean terrainDiffusionMc$landToo(boolean loaded) {
        return loaded && !PlayerWaits.waits(player);
    }

    /** One who flies by himself goes on, but nobody asks what blocks he flies through. Anybody else stops where the finished land ends. */
    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;hasClientLoaded()Z"))
    private void terrainDiffusionMc$fly(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
        if (awaitingPositionFromClient != null) return;   // (what he says is of the place he was sent away from)
        if (packet.hasPosition() && !player.isPassenger()) PlayerWaits.towards(player, player, packet.getX(player.getX()), packet.getZ(player.getZ()));
        PlayerWaits.fly(player, packet);
    }

    @Inject(method = "handleMoveVehicle", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;hasClientLoaded()Z"))
    private void terrainDiffusionMc$ride(ServerboundMoveVehiclePacket packet, CallbackInfo ci) {
        if (player.getRootVehicle() != player) PlayerWaits.towards(player, player.getRootVehicle(), packet.position().x(), packet.position().z());
    }

    /** One who lets go of what he was using must not go on eating or drawing his bow afterwards. */
    @Inject(method = "handlePlayerAction", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;hasClientLoaded()Z"))
    private void terrainDiffusionMc$letGo(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        if (packet.getAction() == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM && PlayerWaits.waits(player)) player.stopUsingItem();
    }

    /** The only one of these questions that is not behind {@code hasClientLoaded}; "loaded" is also what is only wanted so far. */
    @ModifyExpressionValue(method = "handlePickItemFromBlock", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;isLoaded(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean terrainDiffusionMc$finished(boolean loaded, ServerboundPickItemFromBlockPacket packet) {
        return loaded && Loaded.landAround(player.level(), packet.pos(), 0);
    }
}
