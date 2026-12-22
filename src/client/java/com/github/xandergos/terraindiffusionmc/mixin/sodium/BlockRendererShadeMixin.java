package com.github.xandergos.terraindiffusionmc.mixin.sodium;

import com.github.xandergos.terraindiffusionmc.client.foliage.DetailVertexData;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.Material;
import net.caffeinemc.mods.sodium.client.render.model.MutableQuadViewImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Gives the added grass and leaf quads and the smooth ground their own ambient occlusion, where Sodium keeps that of its quads. */
@Mixin(value = BlockRenderer.class, remap = false)
public abstract class BlockRendererShadeMixin {
    @Inject(method = "bufferQuad", at = @At("HEAD"), remap = false)
    private void terrainDiffusion$detailShade(MutableQuadViewImpl quad, float[] brightnesses, Material material, CallbackInfo ci) {
        DetailVertexData.seen();
        int tag = quad.getTag();
        if (tag != DetailVertexData.PLANT && tag != DetailVertexData.TUFT && tag != DetailVertexData.GROUND) return;
        DetailVertexData data = DetailVertexData.ofThread();
        for (int i = 0; i < 4; i++) {
            brightnesses[i] *= data.shade[i];
            // Sodium takes the light before the block's side where that is brighter: a step at each block
            if (tag == DetailVertexData.GROUND && data.light[i] != -1) quad.setLight(i, data.light[i]);
        }
    }
}
