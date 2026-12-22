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
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.color.block.BlockTintSources;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.FoliageColor;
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
        BlockColorRegistry.register(java.util.List.of(new BirchLeaves()), net.minecraft.world.level.block.Blocks.BIRCH_LEAVES);
        EntityRendererRegistry.register(FallingTree.TYPE, FallingTreeRenderer::new);
        ClientPlayNetworking.registerGlobalReceiver(FallingTree.Fall.ID, (fall, context) -> {
            if (FallingTree.RECEIVED.size() > 200) FallingTree.RECEIVED.clear();
            FallingTree.RECEIVED.put(fall.entity(), fall);
        });
    }

    /**
     * The colour of birch leaves, given to the game as every other leaf tint is (the texture is that of the resource
     * pack). The game has one dark olive for all birches; here they follow the colour of the leaves of the place, paler
     * and yellower, so that they also turn gold with the season. Where a resource pack has painted birch leaves in colours
     * of their own ({@link CrownSprites#birchPainted}), the game's tint stays and only the season moves it.
     */
    private static final class BirchLeaves implements BlockTintSource {
        private static final int GAME = FoliageColor.FOLIAGE_BIRCH, SUMMER = FoliageColor.FOLIAGE_DEFAULT;
        private final BlockTintSource leaves = BlockTintSources.foliage();

        private static int birch(int c) {
            int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
            if (!CrownSprites.birchPainted) {
                return 0xFF000000 | (int) (r * 0.62f + 0xDC * 0.38f) << 16 | (int) (g * 0.62f + 0xDC * 0.38f) << 8 | (int) (b * 0.62f + 0x78 * 0.38f);
            }
            return 0xFF000000 | moved(GAME >> 16 & 255, r, SUMMER >> 16 & 255) << 16 | moved(GAME >> 8 & 255, g, SUMMER >> 8 & 255) << 8
                    | moved(GAME & 255, b, SUMMER & 255);
        }

        /** The game's colour, changed as much as the leaves of the place differ from summer green. */
        private static int moved(int own, int here, int summer) {
            return Math.max(0, Math.min(255, own + (here - summer) / 2));
        }

        @Override
        public int color(BlockState state) {
            return CrownSprites.birchPainted ? GAME | 0xFF000000 : birch(leaves.color(state));
        }

        @Override
        public int colorInWorld(BlockState state, BlockAndTintGetter level, BlockPos pos) {
            return birch(leaves.colorInWorld(state, level, pos));
        }

        @Override
        public int colorAsTerrainParticle(BlockState state, BlockAndTintGetter level, BlockPos pos) {
            return birch(leaves.colorAsTerrainParticle(state, level, pos));
        }
    }
}
