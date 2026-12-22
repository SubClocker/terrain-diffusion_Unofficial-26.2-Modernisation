package com.github.xandergos.terraindiffusionmc.mixin.sodium;

import com.github.xandergos.terraindiffusionmc.client.foliage.DetailVertexData;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.Material;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.caffeinemc.mods.sodium.client.render.model.MutableQuadViewImpl;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.vertices.sodium.terrain.ChunkVertexExtension;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Shader packs know a block by the number their block.properties gives it, written to every vertex.
 * The blades on a ground block get the number of short grass, one block up, as if the plant stood
 * there: packs then sway their tips with the wind and light them as plants, and those that map the
 * blocks around the player for coloured light keep the ground block solid.
 */
@Mixin(value = BlockRenderer.class, remap = false)
public abstract class BlockRendererIrisPlantMixin {
    @Shadow
    @Final
    private ChunkVertexEncoder.Vertex[] vertices;

    @Inject(method = "bufferQuad", at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/builder/ChunkMeshBufferBuilder;push([Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;I)V"),
            remap = false)
    private void terrainDiffusion$plant(MutableQuadViewImpl quad, float[] brightnesses, Material material, CallbackInfo ci) {
        if (quad.getTag() != DetailVertexData.PLANT) return;
        Object2IntMap<BlockState> ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();
        if (ids == null) return;
        int id = ids.getOrDefault(Blocks.SHORT_GRASS.defaultBlockState(), -1);
        for (ChunkVertexEncoder.Vertex vertex : vertices) {
            ChunkVertexExtension v = (ChunkVertexExtension) vertex;
            v.iris$setData((byte) 0, v.getRenderType(), id, v.getLocalPosX(), v.getLocalPosY() + 1, v.getLocalPosZ());
        }
    }
}
