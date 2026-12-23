package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.smooth.SmoothOutline;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ShadowFeatureRenderer;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Draws a piece of a shadow at the moved corners of the block's top. */
@Mixin(ShadowFeatureRenderer.class)
public abstract class SmoothShadowDrawMixin {
    @WrapOperation(method = "prepare(Lnet/minecraft/client/renderer/feature/ShadowFeatureRenderer$Submit;Lcom/mojang/blaze3d/vertex/VertexConsumer;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/feature/ShadowFeatureRenderer;shadowVertex(Lorg/joml/Matrix4fc;Lcom/mojang/blaze3d/vertex/VertexConsumer;IFFFFF)V"))
    private void terrainDiffusion$moved(Matrix4fc pose, VertexConsumer buffer, int color, float x, float y, float z, float u, float v, Operation<Void> original,
                                        @Local ShadowFeatureRenderer.Submit submit, @Local EntityRenderState.ShadowPiece piece) {
        if (piece.shapeBelow() instanceof SmoothOutline.Moved m) {
            // the corner this is: the first two have the smaller x, the second and third the larger z
            int i = (x > piece.relativeX() + 0.5f ? 1 : 0) | (z > piece.relativeZ() + 0.5f ? 4 : 0) | 2;
            x = piece.relativeX() + m.at(i, 0);
            y = piece.relativeY() - 1 + m.at(i, 1);
            z = piece.relativeZ() + m.at(i, 2);
            u = -x / 2 / submit.radius() + 0.5f;
            v = -z / 2 / submit.radius() + 0.5f;
        }
        original.call(pose, buffer, color, x, y, z, u, v);
    }
}
