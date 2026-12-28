package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.TamableAnimal;
import org.spongepowered.asm.mixin.Mixin;

/**
 * A pet left behind jumps to its owner, and the game looks for a free spot round him. An owner who flies fast, or was just sent
 * somewhere, can be over land that is still being made; the look held the server until it was finished. The pet, which tries
 * again and again while it is behind, now comes as soon as there is ground.
 */
@Mixin(TamableAnimal.class)
public class PetFollowWaitMixin {
    @WrapMethod(method = "teleportToAroundBlockPos")
    private void terrainDiffusionMc$onLand(BlockPos owner, Operation<Void> original) {
        // (spots up to three blocks from him, and what the pet would bump into there)
        if (((TamableAnimal) (Object) this).level() instanceof ServerLevel level && !Loaded.landAround(level, owner, 6)) return;
        original.call(owner);
    }
}
