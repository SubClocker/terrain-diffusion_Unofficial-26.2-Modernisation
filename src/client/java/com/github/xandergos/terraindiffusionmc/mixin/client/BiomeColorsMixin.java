package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.tint.TintField;
import com.github.xandergos.terraindiffusionmc.client.tint.TintResolver;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.world.level.ColorResolver;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Wraps vanilla's four biome colour resolvers (grass, foliage, dry foliage, water) in
 * {@link TintResolver}s when the class initialises, before the client level builds its colour caches
 * and before Sodium reads them: both vanilla's block colours and Sodium's (and so Iris and shader
 * packs) then get the smooth colours of {@link TintField} for Terrain Diffusion's biomes. Sodium
 * overwrites {@code Biome.getGrassColor}, so the resolvers are the one place both go through.
 */
@Mixin(BiomeColors.class)
public abstract class BiomeColorsMixin {
    @Shadow @Final @Mutable public static ColorResolver GRASS_COLOR_RESOLVER;
    @Shadow @Final @Mutable public static ColorResolver FOLIAGE_COLOR_RESOLVER;
    @Shadow @Final @Mutable public static ColorResolver DRY_FOLIAGE_COLOR_RESOLVER;
    @Shadow @Final @Mutable public static ColorResolver WATER_COLOR_RESOLVER;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void terrainDiffusion$wrapResolvers(CallbackInfo ci) {
        TintField.install(GRASS_COLOR_RESOLVER, FOLIAGE_COLOR_RESOLVER, DRY_FOLIAGE_COLOR_RESOLVER, WATER_COLOR_RESOLVER);
        GRASS_COLOR_RESOLVER = new TintResolver(TintField.GRASS, GRASS_COLOR_RESOLVER);
        FOLIAGE_COLOR_RESOLVER = new TintResolver(TintField.FOLIAGE, FOLIAGE_COLOR_RESOLVER);
        DRY_FOLIAGE_COLOR_RESOLVER = new TintResolver(TintField.DRY_FOLIAGE, DRY_FOLIAGE_COLOR_RESOLVER);
        WATER_COLOR_RESOLVER = new TintResolver(TintField.WATER, WATER_COLOR_RESOLVER);
    }
}
