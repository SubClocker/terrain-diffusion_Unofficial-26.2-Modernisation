package com.github.xandergos.terraindiffusionmc.mixin.indigo;

import com.github.xandergos.terraindiffusionmc.client.foliage.DetailVertexData;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.impl.client.indigo.renderer.mesh.MutableQuadViewImpl;
import net.fabricmc.fabric.impl.client.indigo.renderer.render.AltModelBlockRendererImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Leaves the smooth ground the light of its corners. Fabric's renderer takes the light before the block's side where that is
 * brighter: a step at each block, and a pale square under each torch.
 */
@Mixin(value = AltModelBlockRendererImpl.class, remap = false)
public abstract class BlockRendererLightMixin {
    @WrapOperation(method = "shadeQuad", at = @At(value = "INVOKE", remap = false,
            target = "Lnet/fabricmc/fabric/impl/client/indigo/renderer/mesh/MutableQuadViewImpl;minLightmap(I)Lnet/fabricmc/fabric/api/client/renderer/v1/mesh/QuadEmitter;"))
    private QuadEmitter terrainDiffusion$cornerLight(MutableQuadViewImpl quad, int light, Operation<QuadEmitter> original) {
        return quad.tag() == DetailVertexData.GROUND ? quad : original.call(quad, light);
    }
}
