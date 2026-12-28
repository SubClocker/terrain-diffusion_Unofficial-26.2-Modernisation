package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.Set;

/**
 * Whoever is sent elsewhere no longer stands on the block that he stood on. The game keeps it in mind until his next step and
 * looks at it in that step, to know how slippery the ground is. After a wait for his new land
 * ({@link com.github.xandergos.terraindiffusionmc.world.PlayerWaits}) the old place is long put away, and the server's thread
 * would stand still until it has been made ready once more.
 */
@Mixin(Entity.class)
public abstract class EntityTeleportGroundMixin {
    @Shadow
    public Optional<BlockPos> mainSupportingBlockPos;

    @Shadow
    public abstract Level level();

    @Inject(method = "teleportSetPosition(Lnet/minecraft/world/entity/PositionMoveRotation;Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V", at = @At("TAIL"))
    private void terrainDiffusionMc$leavesTheGround(PositionMoveRotation from, PositionMoveRotation change, Set<Relative> relatives, CallbackInfo ci) {
        if (level() instanceof ServerLevel level && SeaLevelShift.isOurs(level.getChunkSource().getGenerator())) mainSupportingBlockPos = Optional.empty();
    }
}
