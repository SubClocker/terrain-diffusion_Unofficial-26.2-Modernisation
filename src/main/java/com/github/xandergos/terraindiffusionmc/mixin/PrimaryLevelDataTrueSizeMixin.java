package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.cubic.TrueSize;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.PrimaryLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;

/** The {@code level.dat} of a 1:1 world is written with its mark, every time; that of any other world as if there were none. */
@Mixin(PrimaryLevelData.class)
public abstract class PrimaryLevelDataTrueSizeMixin implements TrueSize.LevelData {
    @Unique
    private boolean terrainDiffusionMc$trueSize;

    @Override
    public void terrainDiffusionMc$setTrueSize(boolean trueSize) {
        terrainDiffusionMc$trueSize = trueSize;
    }

    @Inject(method = "createTag", at = @At("RETURN"))
    private void terrainDiffusionMc$mark(UUID player, CallbackInfoReturnable<CompoundTag> cir) {
        if (terrainDiffusionMc$trueSize) TrueSize.mark(cir.getReturnValue());
        else TrueSize.leaveOut(cir.getReturnValue());
    }
}
