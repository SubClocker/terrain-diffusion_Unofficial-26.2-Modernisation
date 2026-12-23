package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.PatrolSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Each of a patrol stands a few blocks from the one before, so a long one leaves the land that was asked about: see {@link SpawnersWaitMixin}. */
@Mixin(PatrolSpawner.class)
public class PatrolSpawnerWaitMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getHeightmapPos(Lnet/minecraft/world/level/levelgen/Heightmap$Types;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/BlockPos;"))
    private BlockPos terrainDiffusionMc$ground(ServerLevel level, Heightmap.Types type, BlockPos pos, Operation<BlockPos> original) {
        return Loaded.landAround(level, pos, 0) ? original.call(level, type, pos) : pos;
    }

    @WrapMethod(method = "spawnPatrolMember")
    private boolean terrainDiffusionMc$onLand(ServerLevel level, BlockPos pos, RandomSource random, boolean leader, Operation<Boolean> original) {
        return Loaded.landAround(level, pos, 1) && original.call(level, pos, random, leader);
    }
}
