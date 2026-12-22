package com.github.xandergos.terraindiffusionmc.trees.block;

import com.github.xandergos.terraindiffusionmc.trees.core.Dirs;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A piece of branch, stem or root up to a block thick. It knows the way to the cell it grew from (26 ways) and its
 * thickness; what it joins, bends and tapers to is worked out from its neighbours when it is drawn.
 */
public class BranchBlock extends LivingWoodBlock {
    /** The step to the parent cell ({@link Dirs}). */
    public static final IntegerProperty FROM = IntegerProperty.create("from", 0, Dirs.COUNT - 1);
    /** Radius in sixteenths of a block. */
    public static final IntegerProperty RADIUS = IntegerProperty.create("radius", 1, Wood.MAX_BRANCH);

    public BranchBlock(LivingWood wood, BlockBehaviour.Properties properties) {
        super(wood, properties);
        registerDefaultState(stateDefinition.any().setValue(FROM, Dirs.DOWN).setValue(RADIUS, 4).setValue(WATERLOGGED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FROM, RADIUS);
    }

    @Override
    public int from(BlockState state) {
        return state.getValue(FROM);
    }

    @Override
    protected int pack(BlockState state) {
        return Wood.branch(state.getValue(FROM), state.getValue(RADIUS), 0);
    }

    @Override
    public int radius(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getValue(RADIUS);
    }

    @Override
    public BlockState withWood(BlockState state, LivingWood w) {
        return w.branch().defaultBlockState().setValue(FROM, state.getValue(FROM)).setValue(RADIUS, state.getValue(RADIUS))
                .setValue(WATERLOGGED, state.getValue(WATERLOGGED));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return WoodShapes.branchShape(state.getValue(FROM), state.getValue(RADIUS));
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        int q = switch (rotation) {
            case CLOCKWISE_90 -> 1;
            case CLOCKWISE_180 -> 2;
            case COUNTERCLOCKWISE_90 -> 3;
            default -> 0;
        };
        return state.setValue(FROM, Dirs.rotate(state.getValue(FROM), q));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FROM, Dirs.mirror(state.getValue(FROM), mirror == Mirror.FRONT_BACK, mirror == Mirror.LEFT_RIGHT));
    }
}
