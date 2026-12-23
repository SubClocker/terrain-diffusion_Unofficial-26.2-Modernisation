package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Tall mobs do not appear where they fit in between the blocks, but neither into the smooth ground there nor close by. */
@Mixin(NaturalSpawner.class)
public abstract class NaturalSpawnerSmoothMixin {
    @WrapOperation(method = "isValidSpawnPostitionForType", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;noCollision(Lnet/minecraft/world/phys/AABB;)Z"))
    private static boolean terrainDiffusion$fits(ServerLevel level, AABB box, Operation<Boolean> original) {
        return original.call(level, box) && SmoothWalk.fits(level, box);
    }
}
