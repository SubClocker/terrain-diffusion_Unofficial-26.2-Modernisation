package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.CatSpawner;
import net.minecraft.world.level.levelgen.PatrolSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Cats and patrols come to a place up to 48 blocks from a player, and the game asks first whether there are chunks. That
 * only says that they are wanted; the look at the ground then held the server until the chunk was made. Now there must be
 * finished land, or the try is left out.
 */
@Mixin({CatSpawner.class, PatrolSpawner.class})
public class SpawnersWaitMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;hasChunksAt(IIII)Z"))
    private boolean terrainDiffusionMc$finished(ServerLevel level, int x0, int z0, int x1, int z1, Operation<Boolean> original) {
        return original.call(level, x0, z0, x1, z1) && Loaded.land(level, x0, z0, x1, z1);
    }
}
