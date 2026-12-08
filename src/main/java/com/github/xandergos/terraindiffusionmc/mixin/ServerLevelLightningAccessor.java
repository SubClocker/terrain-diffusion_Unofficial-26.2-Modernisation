package com.github.xandergos.terraindiffusionmc.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Vanilla's choice of where a bolt near a point strikes (lightning rods, mobs in the rain), for scheduled lightning. */
@Mixin(ServerLevel.class)
public interface ServerLevelLightningAccessor {
    @Invoker("findLightningTargetAround")
    BlockPos terrainDiffusion$findLightningTargetAround(BlockPos pos);
}
