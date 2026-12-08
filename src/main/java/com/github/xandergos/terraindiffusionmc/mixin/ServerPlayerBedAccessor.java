package com.github.xandergos.terraindiffusionmc.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Vanilla's bed reach and obstruction checks, so a bed refused for body temperature still sets the spawn as vanilla would. */
@Mixin(ServerPlayer.class)
public interface ServerPlayerBedAccessor {
    @Invoker("bedInRange")
    boolean terrainDiffusion$bedInRange(BlockPos pos, Direction facing);

    @Invoker("bedBlocked")
    boolean terrainDiffusion$bedBlocked(BlockPos pos, Direction facing);
}
