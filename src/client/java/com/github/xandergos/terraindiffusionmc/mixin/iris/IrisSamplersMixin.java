package com.github.xandergos.terraindiffusionmc.mixin.iris;

import com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.irisshaders.iris.gl.sampler.GlSampler;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.texture.TextureAccess;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.samplers.IrisSamplers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gives every program of a shader pack that declares them the regional weather's textures
 * ({@code uWeatherGridTex}, {@code uCloudLayersTex}, {@code uLightningTex}, {@code uCloudShapeTex}, {@code uCloudHeapTex}, {@code uCloudCellsTex},
 * {@code uCloudDetailTex}, {@code uGroundFogTex}, {@code uSeaStateTex}, {@code uSeaTileTex}; see {@link WeatherShaderBridge}), bound by their GL names each time the
 * program is used, so a new grid needs no reload.
 */
@Mixin(value = IrisSamplers.class, remap = false)
public abstract class IrisSamplersMixin {
    /** Mipmapped, linear and repeating: the tiling cloud noise (made on the render thread on first use). */
    @Unique
    private static GlSampler terrainDiffusion$repeat;

    @Unique
    private static GlSampler terrainDiffusion$repeatSampler() {
        if (terrainDiffusion$repeat == null) terrainDiffusion$repeat = new GlSampler(true, true, true, false, false, false);
        return terrainDiffusion$repeat;
    }

    @Inject(method = "addCustomTextures", at = @At("HEAD"), remap = false)
    private static void terrainDiffusion$weatherTexture(SamplerHolder samplers,
                                                        Object2ObjectMap<String, TextureAccess> irisCustomTextures,
                                                        CallbackInfo ci) {
        // hasSampler: whether the program declares the uniform (Iris then gives it a texture unit;
        // an unbound sampler would read unit 0, the scene or the block atlas)
        if (samplers.hasSampler("uWeatherGridTex")) {
            samplers.addDynamicSampler(TextureType.TEXTURE_2D, WeatherShaderBridge::textureId,
                    () -> GlSampler.LINEAR, "uWeatherGridTex");
        }
        if (samplers.hasSampler("uCloudLayersTex")) {
            samplers.addDynamicSampler(TextureType.TEXTURE_2D, WeatherShaderBridge::layersTextureId,
                    () -> GlSampler.LINEAR, "uCloudLayersTex");
        }
        if (samplers.hasSampler("uLightningTex")) {
            // (read with texelFetch: the filter does not matter)
            samplers.addDynamicSampler(TextureType.TEXTURE_2D, WeatherShaderBridge::lightningTextureId,
                    () -> GlSampler.LINEAR, "uLightningTex");
        }
        if (samplers.hasSampler("uGroundFogTex")) {
            samplers.addDynamicSampler(TextureType.TEXTURE_2D, WeatherShaderBridge::groundFogTextureId,
                    () -> GlSampler.LINEAR, "uGroundFogTex");
        }
        if (samplers.hasSampler("uSeaStateTex")) {
            samplers.addDynamicSampler(TextureType.TEXTURE_2D, WeatherShaderBridge::seaStateTextureId,
                    () -> GlSampler.LINEAR, "uSeaStateTex");
        }
        if (samplers.hasSampler("uSeaTileTex")) {
            samplers.addDynamicSampler(TextureType.TEXTURE_2D, WeatherShaderBridge::seaTileTextureId,
                    () -> GlSampler.LINEAR, "uSeaTileTex");
        }
        if (samplers.hasSampler("uRiverTex")) {
            com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.packAsks();
            samplers.addDynamicSampler(TextureType.TEXTURE_2D, WeatherShaderBridge::riverTextureId,
                    () -> GlSampler.LINEAR, "uRiverTex");
        }
        if (samplers.hasSampler("uRiverWakeTex")) {
            com.github.xandergos.terraindiffusionmc.client.surf.SurfManager.packAsks();
            samplers.addDynamicSampler(TextureType.TEXTURE_2D, WeatherShaderBridge::riverWakeTextureId,
                    () -> GlSampler.LINEAR, "uRiverWakeTex");
        }
        if (samplers.hasSampler("uCloudShapeTex")) {
            samplers.addDynamicSampler(TextureType.TEXTURE_3D, WeatherShaderBridge::shapeTextureId,
                    IrisSamplersMixin::terrainDiffusion$repeatSampler, "uCloudShapeTex");
        }
        if (samplers.hasSampler("uCloudHeapTex")) {
            // (clamped in x and y only: the shader keeps z inside)
            samplers.addDynamicSampler(TextureType.TEXTURE_3D, WeatherShaderBridge::heapTextureId,
                    () -> GlSampler.MIPPED_LINEAR, "uCloudHeapTex");
        }
        if (samplers.hasSampler("uCloudCellsTex")) {
            samplers.addDynamicSampler(TextureType.TEXTURE_2D, WeatherShaderBridge::cellsTextureId,
                    IrisSamplersMixin::terrainDiffusion$repeatSampler, "uCloudCellsTex");
        }
        if (samplers.hasSampler("uCloudDetailTex")) {
            samplers.addDynamicSampler(TextureType.TEXTURE_3D, WeatherShaderBridge::detailTextureId,
                    IrisSamplersMixin::terrainDiffusion$repeatSampler, "uCloudDetailTex");
        }
        com.github.xandergos.terraindiffusionmc.client.far.FarIris.samplers(samplers);
    }
}
