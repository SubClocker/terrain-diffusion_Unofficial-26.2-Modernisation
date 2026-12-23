package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.BuriedRock;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelLightEngine.class)
public abstract class LightEngineTallMixin implements BuriedRock.Known {
    @Unique
    private LightChunkGetter td$columns;

    @Inject(method = "<init>(Lnet/minecraft/world/level/chunk/LightChunkGetter;ZZ)V", at = @At("RETURN"))
    private void td$keep(LightChunkGetter columns, boolean block, boolean sky, CallbackInfo ci) {
        td$columns = columns;
    }

    @Override
    public LightChunkGetter td$columns() {
        return td$columns;
    }
}
