package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceHooks;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vegetation disturbance (disturbance version 1+): no tree where a fire, an avalanche path, a windthrow gap or
 * a landslide has removed it ({@link DisturbanceHooks#vetoTree}). Worlds made before return at the version
 * check, before anything else, so their decoration is unchanged. Separate from {@code TreeFeatureMixin}.
 */
@Mixin(TreeFeature.class)
public class TreeFeatureDisturbanceMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$disturbance(FeaturePlaceContext<TreeConfiguration> context,
                                                CallbackInfoReturnable<Boolean> cir) {
        if (DisturbanceHooks.vetoTree(context.level(), context.chunkGenerator(), context.config(), context.origin())) {
            cir.setReturnValue(false);
        }
    }
}
