package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A raid looks for its first place up to a hundred blocks away and asked for the height there before it asked for the chunk; without land it tries another place. */
@Mixin(Raid.class)
public class RaidWaitMixin {
    @WrapOperation(method = "findRandomSpawnPos", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I"))
    private int terrainDiffusionMc$onLandOnly(ServerLevel level, Heightmap.Types type, int x, int z, Operation<Integer> original) {
        return Loaded.land(level, x, z, x, z) ? original.call(level, type, x, z) : level.getMinY();
    }
}
