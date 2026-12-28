package com.github.xandergos.terraindiffusionmc.mixin.saving;

import com.github.xandergos.terraindiffusionmc.world.SectionIds;
import net.minecraft.util.BitStorage;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.Strategy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Chunks are saved with {@link SectionIds}: the same bytes, sooner. (Only speed: optional. Its list is one that may fail, so
 * that a mod that puts its own code in the place of {@code pack} keeps it and nothing stops.)
 */
@Mixin(PalettedContainer.class)
public abstract class PalettedContainerSaveMixin<T> {
    @Inject(method = "pack", at = @At("HEAD"), cancellable = true, require = 0)
    @SuppressWarnings("unchecked")
    private void terrainDiffusion$oneValue(Strategy<T> strategy, CallbackInfoReturnable<PalettedContainerRO.PackedData<T>> cir) {
        PalettedContainer<T> self = (PalettedContainer<T>) (Object) this;
        if (self.bitsPerEntry() == 0) cir.setReturnValue(SectionIds.one(self.get(0, 0, 0)));
    }

    @Inject(method = "reencodeContents", at = @At("HEAD"), cancellable = true, require = 0)
    private static <T> void terrainDiffusion$quickIds(BitStorage storage, Palette<T> from, Palette<T> to, CallbackInfoReturnable<int[]> cir) {
        cir.setReturnValue(SectionIds.renumber(storage, from, to));
    }
}
