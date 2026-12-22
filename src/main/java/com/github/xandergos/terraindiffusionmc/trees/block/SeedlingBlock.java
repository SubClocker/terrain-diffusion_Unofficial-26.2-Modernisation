package com.github.xandergos.terraindiffusionmc.trees.block;

import com.github.xandergos.terraindiffusionmc.trees.LivingTrees;
import com.github.xandergos.terraindiffusionmc.trees.SeedItem;
import com.github.xandergos.terraindiffusionmc.trees.TreeLife;
import com.github.xandergos.terraindiffusionmc.trees.TreeRecord;
import com.github.xandergos.terraindiffusionmc.trees.TreeSeeds;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The seedling of any tree or shrub: a small plant that looks like the game's nearest sapling. Which species it is
 * stands in the chunk's register of trees ({@link com.github.xandergos.terraindiffusionmc.trees.LivingTrees}).
 */
public final class SeedlingBlock extends VegetationBlock implements BonemealableBlock, SimpleWaterloggedBlock {
    /** What a seedling looks like. */
    public enum Look implements StringRepresentable {
        OAK, SPRUCE, BIRCH, JUNGLE, ACACIA, DARK_OAK, CHERRY, PALE_OAK, MANGROVE, AZALEA, SHRUB, PALM, CACTUS, BAMBOO;

        private final String name = name().toLowerCase(java.util.Locale.ROOT);

        @Override
        public String getSerializedName() {
            return name;
        }

        /** The look of a form's seedling: by its own word, else by its leaves. */
        public static Look of(TreeForm f) {
            if (f == null) return OAK;
            if (f.arch == TreeForm.Arch.PALM) return PALM;
            if (f.arch == TreeForm.Arch.CACTUS) return CACTUS;
            for (Look l : values()) if (f.leaves.startsWith(l.name + "_") || f.leaves.startsWith("flowering_" + l.name)) return l;
            return f.heightMid() < 4 ? SHRUB : OAK;
        }
    }

    public static final EnumProperty<Look> LOOK = EnumProperty.create("look", Look.class);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    public static final MapCodec<SeedlingBlock> CODEC = simpleCodec(SeedlingBlock::new);
    private static final VoxelShape SHAPE = Block.column(10.0, 0.0, 11.0);

    public SeedlingBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LOOK, Look.OAK).setValue(WATERLOGGED, false));
    }

    @Override
    protected MapCodec<? extends VegetationBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LOOK, WATERLOGGED);
    }

    /** Ground some tree or other can root in; whether this one likes it is said when it is planted. */
    public static boolean ground(BlockState s) {
        return s.is(BlockTags.SUPPORTS_VEGETATION) || s.is(BlockTags.SAND) || s.is(BlockTags.SUPPORTS_MANGROVE_PROPAGULE)
                || s.is(net.minecraft.world.level.block.Blocks.GRAVEL);
    }

    @Override
    protected boolean mayPlaceOn(BlockState state, BlockGetter level, BlockPos pos) {
        return ground(state);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(WATERLOGGED, context.getLevel().getFluidState(context.getClickedPos()).is(Fluids.WATER));
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    /** A seedling dug up is its seed again. */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, net.minecraft.world.entity.player.Player player) {
        if (level instanceof ServerLevel server) {
            ItemStack seed = seed(server, pos);
            if (!seed.isEmpty() && !player.preventsBlockDrops()) popResource(server, pos, seed);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean data) {
        return level instanceof ServerLevel server ? seed(server, pos) : ItemStack.EMPTY;
    }

    private static ItemStack seed(ServerLevel level, BlockPos pos) {
        TreeRecord t = LivingTrees.at(level, pos);
        SeedItem i = t == null ? null : TreeSeeds.of(t.species);
        return i == null ? ItemStack.EMPTY : new ItemStack(i);
    }

    @Override
    public boolean isValidBonemealTarget(LevelReader level, BlockPos pos, BlockState state) {
        return true;
    }

    @Override
    public boolean isBonemealSuccess(Level level, RandomSource random, BlockPos pos, BlockState state) {
        return random.nextFloat() < 0.45f;
    }

    @Override
    public void performBonemeal(ServerLevel level, RandomSource random, BlockPos pos, BlockState state) {
        TreeLife.feed(level, pos);
    }
}
