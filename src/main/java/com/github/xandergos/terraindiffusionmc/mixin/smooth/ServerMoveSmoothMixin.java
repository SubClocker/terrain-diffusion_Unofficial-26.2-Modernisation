package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothShape;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The server asks whether a player's move ends in something it was not in before: ground beside the feet is no such thing. */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerMoveSmoothMixin {
    @WrapOperation(method = "isEntityCollidingWithAnythingNew", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/shapes/Shapes;joinIsNotEmpty(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Z"))
    private boolean terrainDiffusion$inOld(VoxelShape shape, VoxelShape old, BooleanOp op, Operation<Boolean> original,
                                           @Local(argsOnly = true) AABB oldBox) {
        return shape instanceof SmoothShape ground ? ground.isEmpty() || ground.meets(oldBox.deflate(1.0e-5)) : original.call(shape, old, op);
    }
}
