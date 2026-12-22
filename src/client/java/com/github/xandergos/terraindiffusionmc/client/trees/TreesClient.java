package com.github.xandergos.terraindiffusionmc.client.trees;

import com.github.xandergos.terraindiffusionmc.mixin.client.SpriteSourcesAccessor;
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
        SpriteSourcesAccessor.terrainDiffusion$mapper().put(CrownSprites.TYPE, CrownSprites.CODEC);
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
        LateRedraw.init();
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
     * of their own ({@link CrownSprites#birchToGrey}), they are shown as painted, for a tint over a green would make them
     * dark; only the season moves them. A grey with a touch of some colour, as many packs have it (the pink one of Patrix),
     * waits for its tint like the game's own, and the touch is taken out so that birches are as green there as elsewhere.
     */
    private static final class BirchLeaves implements BlockTintSource {
        private static final int SUMMER = FoliageColor.FOLIAGE_DEFAULT;
        private final BlockTintSource leaves = BlockTintSources.foliage();

        private static int birch(int c) {
            int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
            float[] grey = CrownSprites.birchToGrey;
            if (grey != null) {
                return 0xFF000000 | tint(r * 0.62f + 0xDC * 0.38f, grey[0]) << 16 | tint(g * 0.62f + 0xDC * 0.38f, grey[1]) << 8 | tint(b * 0.62f + 0x78 * 0.38f, grey[2]);
            }
            int green = moved(g, SUMMER >> 8 & 255);
            // blue never gains on green, or leaves that yellow would turn pink
            return 0xFF000000 | moved(r, SUMMER >> 16 & 255) << 16 | green << 8 | Math.min(green, moved(b, SUMMER & 255));
        }

        private static int tint(float c, float grey) {
            return Math.min(255, (int) (c * grey));
        }

        /** White, which leaves the painted colour as it is, less what the leaves of the place have lost since summer. */
        private static int moved(int here, int summer) {
            return Math.max(0, Math.min(255, 255 + here - summer));
        }

        @Override
        public int color(BlockState state) {
            return CrownSprites.birchToGrey == null ? 0xFFFFFFFF : birch(leaves.color(state));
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
