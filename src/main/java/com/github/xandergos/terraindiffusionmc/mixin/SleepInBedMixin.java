package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.SleepInBed;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Villagers on their way home at night: the block of the bed was asked for first and the distance to it afterwards, in
 * every tick, so a bed far off in a chunk that is not finished held the whole server. Now the distance comes first.
 */
@Mixin(SleepInBed.class)
public class SleepInBedMixin {
    @WrapOperation(method = "checkExtraStartConditions", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState terrainDiffusionMc$near(ServerLevel level, BlockPos bed, Operation<BlockState> original, @Local(argsOnly = true) LivingEntity body) {
        if (!bed.closerToCenterThan(body.position(), 2.0) || !Loaded.at(level, bed)) return Blocks.AIR.defaultBlockState();
        return original.call(level, bed);
    }
}
