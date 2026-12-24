package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.VillageSiege;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The dead that besiege a village at night come only where the land is finished; asking about other land held the server until it was made. */
@Mixin(VillageSiege.class)
public class VillageSiegeWaitMixin {
    /** (the biome is asked where the player stands, and he may just have been sent there) */
    @WrapOperation(method = "tryToSetupSiege", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;isVillage(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean terrainDiffusionMc$here(ServerLevel level, BlockPos pos, Operation<Boolean> original) {
        return original.call(level, pos) && Loaded.landAround(level, pos, 0);
    }

    @WrapMethod(method = "findRandomSpawnPos")
    private Vec3 terrainDiffusionMc$onLand(ServerLevel level, BlockPos pos, Operation<Vec3> original) {
        return Loaded.landAround(level, pos, 9) ? original.call(level, pos) : null;
    }
}
