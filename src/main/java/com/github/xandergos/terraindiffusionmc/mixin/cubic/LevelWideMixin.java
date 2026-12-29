package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The game's own end of the world at 30 million blocks lies closer in tall worlds: commands and blocks stop before the last place that has a number. */
@Mixin(Level.class)
public abstract class LevelWideMixin {
    @ModifyReturnValue(method = {"isInWorldBoundsHorizontal", "isInValidBoundsHorizontal"}, at = @At("RETURN"))
    private static boolean td$ends(boolean inside, BlockPos p) {
        return inside && (!WidePos.on || WidePos.inWorld(p.getX(), p.getZ()));
    }
}
