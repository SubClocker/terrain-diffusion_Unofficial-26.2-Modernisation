package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.PlayerWaits;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@link PlayerWaits}: a player's tick begins with "not if he is a spectator outside the chunks"; so nor if his land is not finished. */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerWaitsMixin implements PlayerWaits.Waiting {
    @Unique
    private final PlayerWaits.State terrainDiffusionMc$waiting = new PlayerWaits.State();

    @Override
    public PlayerWaits.State terrainDiffusionMc$waiting() {
        return terrainDiffusionMc$waiting;
    }

    @Inject(method = "doTick", at = @At("HEAD"))
    private void terrainDiffusionMc$look(CallbackInfo ci) {
        PlayerWaits.look((ServerPlayer) (Object) this);
    }

    @ModifyExpressionValue(method = "doTick", at = @At(value = "INVOKE", ordinal = 0, target = "Lnet/minecraft/server/level/ServerPlayer;isSpectator()Z"))
    private boolean terrainDiffusionMc$asSpectator(boolean spectator) {
        return spectator || PlayerWaits.waits((ServerPlayer) (Object) this);
    }

    @ModifyExpressionValue(method = "doTick", at = @At(value = "INVOKE", ordinal = 0, target = "Lnet/minecraft/server/level/ServerPlayer;touchingUnloadedChunk()Z"))
    private boolean terrainDiffusionMc$notFinished(boolean outside) {
        return outside || PlayerWaits.waits((ServerPlayer) (Object) this);
    }
}
