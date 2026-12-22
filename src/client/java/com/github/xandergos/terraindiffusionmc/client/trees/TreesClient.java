package com.github.xandergos.terraindiffusionmc.client.trees;

import com.github.xandergos.terraindiffusionmc.mixin.client.TreeSpriteSourcesAccessor;
import com.github.xandergos.terraindiffusionmc.trees.FallingTree;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingBlocks;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import net.fabricmc.fabric.api.client.model.loading.v1.BlockStateResolver;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.color.block.BlockTintSources;
import net.minecraft.world.level.block.state.BlockState;

/** Client side of living trees: models and falling trees. */
public final class TreesClient {
    private TreesClient() {
    }

    public static void init() {
        TreeSpriteSourcesAccessor.terrainDiffusion$treeSources().put(CrownSprites.TYPE, CrownSprites.CODEC);
        ModelLoadingPlugin.register(context -> {
            for (LivingWood w : LivingWood.all()) {
                BlockStateResolver all = c -> {
                    WoodModel.Unbaked model = new WoodModel.Unbaked(w);
                    for (BlockState s : c.block().getStateDefinition().getPossibleStates()) c.setModel(s, model);
                };
                for (LivingWoodBlock b : w.blocks()) context.registerBlockStateResolver(b, all);
            }
            context.registerBlockStateResolver(LivingBlocks.crown, c -> {
                CrownModel.Unbaked model = new CrownModel.Unbaked();
                for (BlockState s : c.block().getStateDefinition().getPossibleStates()) c.setModel(s, model);
            });
        });
        // seedlings of palms look like young ferns, which take the colour of the grass
        BlockColorRegistry.register(java.util.List.of(BlockTintSources.grass()), LivingBlocks.seedling);
        EntityRendererRegistry.register(FallingTree.TYPE, FallingTreeRenderer::new);
        ClientPlayNetworking.registerGlobalReceiver(FallingTree.Fall.ID, (fall, context) -> {
            if (FallingTree.RECEIVED.size() > 200) FallingTree.RECEIVED.clear();
            FallingTree.RECEIVED.put(fall.entity(), fall);
        });
    }
}
