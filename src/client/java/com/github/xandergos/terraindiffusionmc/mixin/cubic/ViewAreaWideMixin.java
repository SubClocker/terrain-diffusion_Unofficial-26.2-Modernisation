package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.RotatingSectionStorage;
import net.minecraft.client.renderer.ViewArea;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** The drawn part of a tall world begins and ends where the grid does, not where the world does. */
@Mixin(ViewArea.class)
public abstract class ViewAreaWideMixin {
    @Shadow @Final private RotatingSectionStorage<?> sections;

    @ModifyReturnValue(method = "minY", at = @At("RETURN"))
    private int td$minY(int y) {
        return WidePos.on ? sections.minY() << 4 : y;
    }

    @ModifyReturnValue(method = "maxY", at = @At("RETURN"))
    private int td$maxY(int y) {
        return WidePos.on ? (sections.maxY() << 4) + 15 : y;
    }
}
