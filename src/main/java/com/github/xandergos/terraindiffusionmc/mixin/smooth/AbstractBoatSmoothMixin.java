package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothShape;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A boat on the smooth ground is on land. */
@Mixin(AbstractBoat.class)
public abstract class AbstractBoatSmoothMixin {
    @ModifyReturnValue(method = "getGroundFriction", at = @At("RETURN"))
    private float terrainDiffusion$onSurface(float friction) {
        if (friction > 0) {
            return friction;
        }
        Entity self = (Entity) (Object) this;
        SurfaceStore store = SmoothWalk.of(self.level(), self);
        AABB b = self.getBoundingBox(), box = new AABB(b.minX, b.minY - 0.001, b.minZ, b.maxX, b.minY, b.maxZ);
        SmoothShape ground = store == null ? null : SmoothWalk.shape(store, self, box);
        if (ground == null || ground.ground().faces() == 0) {
            return friction;
        }
        BlockPos.MutableBlockPos on = new BlockPos.MutableBlockPos();
        SmoothWalk.under(ground, box, on);
        return self.level().getBlockState(on).getBlock().getFriction();
    }
}
