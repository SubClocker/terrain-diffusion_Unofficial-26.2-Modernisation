package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.level.dimension.DimensionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Lets a dimension be as tall as the wide packing allows. Only the checks: the constants, which world generation uses, stay. */
@Mixin(DimensionType.class)
public abstract class DimensionTypeWideMixin {
    @ModifyExpressionValue(method = {"<init>", "lambda$createDirectCodec$0"}, at = @At(value = "FIELD", target = "Lnet/minecraft/world/level/dimension/DimensionType;MAX_Y:I"))
    private static int td$maxY(int y) {
        return WidePos.MAX_Y;
    }

    @ModifyExpressionValue(method = "lambda$createDirectCodec$0", at = @At(value = "FIELD", target = "Lnet/minecraft/world/level/dimension/DimensionType;MIN_Y:I"))
    private static int td$minY(int y) {
        return WidePos.MIN_Y;
    }

    @ModifyExpressionValue(method = "lambda$createDirectCodec$0", at = @At(value = "FIELD", target = "Lnet/minecraft/world/level/dimension/DimensionType;Y_SIZE:I"))
    private static int td$height(int h) {
        return WidePos.HEIGHT;
    }
}
