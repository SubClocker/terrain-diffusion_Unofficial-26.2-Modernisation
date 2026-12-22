package com.github.xandergos.terraindiffusionmc.trees.block;

import com.github.xandergos.terraindiffusionmc.trees.core.CrownKind;
import com.github.xandergos.terraindiffusionmc.trees.core.Dirs;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** The growing point of a palm, tree fern or rosette tree, which carries all its big leaves ({@link CrownKind}). */
public final class CrownBlock extends LivingWoodBlock {
    public static final IntegerProperty KIND = IntegerProperty.create("kind", 0, CrownKind.values().length - 1);
    public static final IntegerProperty SIZE = IntegerProperty.create("size", 0, CrownKind.SIZES.length - 1);
    private static final VoxelShape HEART = Block.column(8, 0, 12), LOW = Block.column(12, 0, 8);

    public CrownBlock(LivingWood wood, BlockBehaviour.Properties properties) {
        super(wood, properties);
        registerDefaultState(stateDefinition.any().setValue(KIND, 0).setValue(SIZE, 3).setValue(WATERLOGGED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(KIND, SIZE);
    }

    public static CrownKind kind(BlockState s) {
        return CrownKind.values()[s.getValue(KIND)];
    }

    @Override
    public int from(BlockState s) {
        return Dirs.DOWN;
    }

    @Override
    protected int pack(BlockState s) {
        return Wood.crown(s.getValue(SIZE), 0);
    }

    @Override
    public int radius(BlockState s, BlockGetter level, BlockPos pos) {
        return 2 + s.getValue(SIZE);
    }

    @Override
    public BlockState withWood(BlockState s, LivingWood w) {
        // a dead crown is gone
        return s.getFluidState().createLegacyBlock();
    }

    @Override
    protected VoxelShape getShape(BlockState s, BlockGetter level, BlockPos pos, CollisionContext context) {
        return s.getValue(SIZE) < 2 ? LOW : HEART;
    }

    /** One walks through the leaves of low crowns. */
    @Override
    protected VoxelShape getCollisionShape(BlockState s, BlockGetter level, BlockPos pos, CollisionContext context) {
        return level.getBlockState(pos.below()).getBlock() instanceof LivingWoodBlock ? HEART : Shapes.empty();
    }
}
