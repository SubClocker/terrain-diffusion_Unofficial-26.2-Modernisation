package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.ambient.SoundPhysicsLink;
import com.github.xandergos.terraindiffusionmc.client.trees.LateRedraw;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells {@link LateRedraw} and {@link SoundPhysicsLink} of changed blocks. */
@Mixin(ClientLevel.class)
public class ClientLevelTreesMixin {
    @Inject(method = "setBlocksDirty", at = @At("HEAD"))
    private void terrainDiffusion$treesChanged(BlockPos pos, BlockState old, BlockState now, CallbackInfo ci) {
        LateRedraw.changed(pos, old, now);
        SoundPhysicsLink.changed((ClientLevel) (Object) this, pos, old, now);
    }
}
