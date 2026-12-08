package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.body.BodyEffectsApplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Body temperature (#70): hot stew warms and cold drinks cool (the {@code food} section of
 * {@code terrain-diffusion-mc-body.json}). At the head, where the stack is still whole; drinks without food
 * properties (milk, potions) count too.
 */
@Mixin(Consumable.class)
public abstract class ConsumableBodyMixin {
    @Inject(method = "onConsume", at = @At("HEAD"))
    private void terrainDiffusion$bodyIntake(Level level, LivingEntity entity, ItemStack stack,
                                             CallbackInfoReturnable<ItemStack> cir) {
        if (!level.isClientSide() && entity instanceof ServerPlayer p) BodyEffectsApplier.intake(p, stack);
    }
}
