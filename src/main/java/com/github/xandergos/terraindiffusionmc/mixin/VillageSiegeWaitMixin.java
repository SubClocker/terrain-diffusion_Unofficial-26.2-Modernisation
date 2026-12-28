package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.VillageSiege;
import net.minecraft.world.entity.monster.zombie.Zombie;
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

    /** One of them can come riding on a hen, whose kind is chosen by the biome where he is: that was block (0, 0, 0) until he was given his place. */
    @ModifyExpressionValue(method = "trySpawn", at = @At(value = "NEW", target = "(Lnet/minecraft/world/level/Level;)Lnet/minecraft/world/entity/monster/zombie/Zombie;"))
    private Zombie terrainDiffusionMc$placeFirst(Zombie zombie, @Local(argsOnly = true) ServerLevel level, @Local Vec3 place) {
        if (SeaLevelShift.isOurs(level.getChunkSource().getGenerator())) zombie.snapTo(place.x, place.y, place.z, 0f, 0f);
        return zombie;
    }
}
