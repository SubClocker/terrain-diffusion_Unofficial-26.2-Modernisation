package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.PlanetWrap;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Planet worlds: a Nether portal's way back to the overworld lands on the planet itself; the Nether's x and z times 8
 * past an edge fold back onto the real ground ({@link PlanetWrap#canonicalPortalTarget}).
 */
@Mixin(NetherPortalBlock.class)
public abstract class PlanetPortalMixin {
    @WrapOperation(method = "getPortalDestination", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/NetherPortalBlock;getExitPortal(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/level/border/WorldBorder;)Lnet/minecraft/world/level/portal/TeleportTransition;"))
    private TeleportTransition terrainDiffusion$planetPortalTarget(NetherPortalBlock self, ServerLevel destination,
                                                                  Entity entity, BlockPos portal, BlockPos target,
                                                                  boolean toNether, WorldBorder border,
                                                                  Operation<TeleportTransition> original) {
        return original.call(self, destination, entity, portal, PlanetWrap.canonicalPortalTarget(destination, target),
                toNether, border);
    }
}
