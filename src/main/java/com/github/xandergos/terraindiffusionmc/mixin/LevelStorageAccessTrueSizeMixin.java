package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.cubic.TrueSize;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code level.dat_old} of a 1:1 world has the mark as well, from the first writing on ({@link TrueSize#markOld}). */
@Mixin(LevelStorageSource.LevelStorageAccess.class)
public abstract class LevelStorageAccessTrueSizeMixin {
    @Shadow
    @Final
    private LevelStorageSource.LevelDirectory levelDirectory;
    @Unique
    private boolean terrainDiffusionMc$looked;

    @Inject(method = "saveLevelData(Lnet/minecraft/nbt/CompoundTag;)V", at = @At("RETURN"))
    private void terrainDiffusionMc$markOld(CompoundTag root, CallbackInfo ci) {
        if (terrainDiffusionMc$looked) return;   // every later one was marked when it was the new one
        terrainDiffusionMc$looked = true;
        TrueSize.markOld(root, levelDirectory.oldDataFile());
    }
}
