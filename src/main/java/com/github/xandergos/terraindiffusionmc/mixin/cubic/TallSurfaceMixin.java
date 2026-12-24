package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.TallLand;
import com.github.xandergos.terraindiffusionmc.cubic.TallWorlds;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The surface rules go down to the floor of the world, for each of 256 columns: in a tall world only as far as something can be seen. */
@Mixin(SurfaceSystem.class)
public abstract class TallSurfaceMixin {
    @WrapOperation(method = "buildSurface", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkAccess;getMinY()I"))
    private int td$shell(ChunkAccess c, Operation<Integer> op, @Share("shell") LocalIntRef shell) {
        if (!TallWorlds.tall(c)) return op.call(c);
        if (shell.get() == 0) shell.set(TallLand.shell(c) * 2 + 1); // (odd, so never the 0 it starts with)
        return shell.get() >> 1;
    }
}
