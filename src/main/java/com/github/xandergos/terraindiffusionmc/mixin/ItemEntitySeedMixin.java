package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.trees.SeedItem;
import com.github.xandergos.terraindiffusionmc.trees.TreeSeeds;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tree seeds that nobody picked up may come up where they lie, in the tick before they would vanish. */
@Mixin(ItemEntity.class)
public abstract class ItemEntitySeedMixin {
    @Shadow
    private int age;

    @Inject(method = "tick", at = @At("HEAD"))
    private void terrainDiffusion$sprout(CallbackInfo ci) {
        if (age != 5998) return;
        ItemEntity self = (ItemEntity) (Object) this;
        if (self.level() instanceof ServerLevel level && self.getItem().getItem() instanceof SeedItem seed) TreeSeeds.rot(level, self, seed);
    }
}
