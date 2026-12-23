package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacementType;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTraderSpawner;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The wandering trader looks at ten places within 48 blocks of a player or of a village's bell. Those where the land is not
 * finished are passed over; asking for their height held the server until they were made.
 */
@Mixin(WanderingTraderSpawner.class)
public class WanderingTraderWaitMixin {
    @WrapOperation(method = "findSpawnPositionNear", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/LevelReader;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I"))
    private int terrainDiffusionMc$height(LevelReader level, Heightmap.Types type, int x, int z, Operation<Integer> original) {
        return level instanceof ServerLevel l && !Loaded.land(l, x, z, x, z) ? level.getMinY() : original.call(level, type, x, z);
    }

    @WrapOperation(method = "findSpawnPositionNear", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/SpawnPlacementType;isSpawnPositionOk(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/EntityType;)Z"))
    private boolean terrainDiffusionMc$onLand(SpawnPlacementType place, LevelReader level, BlockPos pos, EntityType<?> type, Operation<Boolean> original) {
        return (!(level instanceof ServerLevel l) || Loaded.landAround(l, pos, 2)) && original.call(place, level, pos, type);
    }
}
