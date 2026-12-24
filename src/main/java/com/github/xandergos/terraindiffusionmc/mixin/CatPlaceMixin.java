package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.animal.feline.Cat;
import net.minecraft.world.entity.npc.CatSpawner;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A village's cat gets its place before its coat. The game chooses the coat first, by the biome and the buildings where the cat
 * is, and that was block (0, 0, 0) of the world for every cat: the server waited until the land there had been made. (Only in
 * worlds of this mod.)
 */
@Mixin(CatSpawner.class)
public class CatPlaceMixin {
    @WrapOperation(method = "spawnCat", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/animal/feline/Cat;finalizeSpawn(Lnet/minecraft/world/level/ServerLevelAccessor;Lnet/minecraft/world/DifficultyInstance;Lnet/minecraft/world/entity/EntitySpawnReason;Lnet/minecraft/world/entity/SpawnGroupData;)Lnet/minecraft/world/entity/SpawnGroupData;"))
    private SpawnGroupData terrainDiffusionMc$placeFirst(Cat cat, ServerLevelAccessor level, DifficultyInstance difficulty, EntitySpawnReason why, SpawnGroupData group,
                                                         Operation<SpawnGroupData> original, @Local(argsOnly = true) BlockPos place) {
        if (SeaLevelShift.isOurs(level.getLevel().getChunkSource().getGenerator())) cat.snapTo(place, 0f, 0f);
        return original.call(cat, level, difficulty, why, group);
    }
}
