package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothRules;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Snow that grows under someone on a slope lifts him by itself ({@link SmoothWalk#settle}); the game would throw him up to its cube. */
@Mixin(Block.class)
public class BlockPushSmoothMixin {
    @WrapWithCondition(method = "pushEntitiesUp", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;teleportRelative(DDD)V"))
    private static boolean terrainDiffusion$toCube(Entity who, double x, double y, double z, BlockState old, BlockState now, LevelAccessor level, BlockPos pos) {
        SurfaceStore store = SmoothRules.lies(now) ? SmoothWalk.of(level, who) : null;
        return store == null || !SmoothWalk.gone(store, now, pos);
    }
}
