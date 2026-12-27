package com.github.xandergos.terraindiffusionmc.mixin.section;

import com.github.xandergos.terraindiffusionmc.world.SharedContents;
import net.minecraft.world.level.chunk.SingleValuePalette;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The palette of contents that many sections share must keep its value. {@code read} is the only method that replaces a
 * value, and no container calls it on a shared one ({@link PalettedContainerStorageMixin}): if some mod does, this ends
 * in an error rather than in changed blocks in thousands of places.
 */
@Mixin(SingleValuePalette.class)
public abstract class SingleValuePaletteMixin<T> {
    @Shadow
    private T value;

    @Inject(method = "read", at = @At("HEAD"))
    private void terrainDiffusion$keepShared(CallbackInfo ci) {
        if (SharedContents.holds(value, this)) throw new IllegalStateException("Contents shared by many chunk sections must not be written to: " + value);
    }
}
