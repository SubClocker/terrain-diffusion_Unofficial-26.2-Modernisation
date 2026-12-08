package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.weather.WindHazards;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Wind hazards (#74): strong wind slows walking into it, helps with it behind and pushes standing and jumping
 * entities (on the ground and in the air, not in fluids or on ladders), and drifts elytra flights a little. Applied
 * only where the entity is simulated ({@link WindHazards#windFor}); one boolean read while no wind is strong enough.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityWindMixin {
    @Unique
    private WindHazards.Cache terrainDiffusion$wind;

    @Unique
    private WindHazards.Cache terrainDiffusion$windCache() {
        WindHazards.Cache c = terrainDiffusion$wind;
        if (c == null) terrainDiffusion$wind = c = new WindHazards.Cache();
        return c;
    }

    @WrapOperation(method = "handleRelativeFrictionAndCalculateMovement",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/LivingEntity;moveRelative(FLnet/minecraft/world/phys/Vec3;)V"))
    private void terrainDiffusion$windWalk(LivingEntity self, float speed, Vec3 input, Operation<Void> original,
                                           @Local(argsOnly = true) float friction) {
        float m = WindHazards.active(self.level()) ? WindHazards.walk(self, terrainDiffusion$windCache(), input, friction) : 1f;
        original.call(self, speed * m, input);
    }

    @ModifyReturnValue(method = "updateFallFlyingMovement", at = @At("RETURN"))
    private Vec3 terrainDiffusion$windGlide(Vec3 motion) {
        LivingEntity self = (LivingEntity) (Object) this;
        return WindHazards.active(self.level()) ? WindHazards.glide(self, terrainDiffusion$windCache(), motion) : motion;
    }
}
