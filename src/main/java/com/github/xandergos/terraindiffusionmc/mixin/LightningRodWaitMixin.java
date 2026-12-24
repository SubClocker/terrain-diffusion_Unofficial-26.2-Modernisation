package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A lightning rod within 128 blocks draws the strike, if it is the highest thing there; one in land that is not finished does not yet. */
@Mixin(ServerLevel.class)
public class LightningRodWaitMixin {
    @Inject(method = "lambda$findLightningRod$1", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$finished(BlockPos rod, CallbackInfoReturnable<Boolean> cir) {
        if (!Loaded.landAround((ServerLevel) (Object) this, rod, 0)) cir.setReturnValue(false);
    }
}
