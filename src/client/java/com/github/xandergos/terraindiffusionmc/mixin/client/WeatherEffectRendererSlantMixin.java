package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.weather.PrecipSlant;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Rain and snow slanted by the wind (#67): each column is clipped along its slanted line against the heightmap (no
 * rain indoors or under eaves, a rain shadow in the lee of walls) and its quad is sheared by the slant, anchored at
 * the camera's eye height. Shader packs draw this geometry as it is, so the slant reaches them too.
 */
@Mixin(WeatherEffectRenderer.class)
public abstract class WeatherEffectRendererSlantMixin {
    @Unique
    private List<WeatherEffectRenderer.ColumnInstance> td$snowColumns;

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void td$frame(ClientLevel level, float partialTick, Vec3 cameraPos, WeatherRenderState state, CallbackInfo ci) {
        PrecipSlant.beginFrame(level, partialTick, cameraPos);
    }

    @WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/WeatherEffectRenderer;createRainColumnInstance(Lnet/minecraft/util/RandomSource;JIIIIIF)Lnet/minecraft/client/renderer/WeatherEffectRenderer$ColumnInstance;"))
    private WeatherEffectRenderer.ColumnInstance td$rain(WeatherEffectRenderer self, RandomSource random, long time, int x,
                                                        int bottomY, int topY, int z, int light, float pt,
                                                        Operation<WeatherEffectRenderer.ColumnInstance> op,
                                                        @Local(argsOnly = true) WeatherRenderState state) {
        if (PrecipSlant.on()) bottomY = PrecipSlant.clip(x, z, topY, state.radius, false);
        return op.call(self, random, time, x, bottomY, topY, z, light, pt);
    }

    @WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/WeatherEffectRenderer;createSnowColumnInstance(Lnet/minecraft/util/RandomSource;JIIIIIF)Lnet/minecraft/client/renderer/WeatherEffectRenderer$ColumnInstance;"))
    private WeatherEffectRenderer.ColumnInstance td$snow(WeatherEffectRenderer self, RandomSource random, long time, int x,
                                                        int bottomY, int topY, int z, int light, float pt,
                                                        Operation<WeatherEffectRenderer.ColumnInstance> op,
                                                        @Local(argsOnly = true) WeatherRenderState state) {
        if (PrecipSlant.on()) bottomY = PrecipSlant.clip(x, z, topY, state.radius, true);
        return op.call(self, random, time, x, bottomY, topY, z, light, pt);
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void td$state(Vec3 cameraPos, WeatherRenderState state, CallbackInfo ci) {
        td$snowColumns = state.snowColumns;
    }

    @WrapOperation(method = "renderInstances", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;addVertex(FFF)Lcom/mojang/blaze3d/vertex/VertexConsumer;"))
    private VertexConsumer td$shear(VertexConsumer vc, float x, float y, float z, Operation<VertexConsumer> op,
                                    @Local(argsOnly = true) List<WeatherEffectRenderer.ColumnInstance> columns,
                                    @Local WeatherEffectRenderer.ColumnInstance column) {
        if (!PrecipSlant.on()) return op.call(vc, x, y, z);
        float[] s = PrecipSlant.columnSlant(column.x(), column.z(), columns == td$snowColumns);
        // y is relative to the camera: the shear leaves the columns on their cells at eye height
        return op.call(vc, x - s[0] * y, y, z - s[1] * y);
    }
}
