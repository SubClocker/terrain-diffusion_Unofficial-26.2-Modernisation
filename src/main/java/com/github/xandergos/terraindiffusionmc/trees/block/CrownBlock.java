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
    /** The place of the nipa palm in water, between the first kinds and those that came later. */
    private static final int SIZES = CrownKind.SIZES.length, WET = CrownKind.COTTONGRASS.ordinal();
    /** Place of the {@link CrownKind} times the number of sizes, plus the size. */
    public static final IntegerProperty CELL = IntegerProperty.create("cell", 0, (CrownKind.values().length + 1) * SIZES - 1);
    private static final VoxelShape HEART = Block.column(8, 0, 12), LOW = Block.column(12, 0, 8);

    public CrownBlock(LivingWood wood, BlockBehaviour.Properties properties) {
        super(wood, properties);
        registerDefaultState(stateDefinition.any().setValue(CELL, SIZES - 1));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(CELL);
    }

    public BlockState of(CrownKind kind, int size, boolean water) {
        int place = water && kind == CrownKind.NIPA ? WET : kind.ordinal() < WET ? kind.ordinal() : kind.ordinal() + 1;
        return defaultBlockState().setValue(CELL, place * SIZES + size);
    }

    public static CrownKind kind(BlockState s) {
        int k = s.getValue(CELL) / SIZES;
        return k == WET ? CrownKind.NIPA : CrownKind.values()[k < WET ? k : k - 1];
    }

    public static int size(BlockState s) {
        return s.getValue(CELL) % SIZES;
    }

    @Override
    public boolean wet(BlockState s) {
        return s.getValue(CELL) / SIZES == WET;
    }

    @Override
    public BlockState withWater(BlockState s, boolean water) {
        return of(kind(s), size(s), water);
    }

    @Override
    public int from(BlockState s) {
        return Dirs.DOWN;
    }

    @Override
    protected int pack(BlockState s) {
        return Wood.crown(size(s), 0);
    }

    @Override
    public int radius(BlockState s, BlockGetter level, BlockPos pos) {
        return 2 + size(s);
    }

    @Override
    public BlockState withWood(BlockState s, LivingWood w) {
        // a dead crown is gone
        return s.getFluidState().createLegacyBlock();
    }

    @Override
    protected VoxelShape getShape(BlockState s, BlockGetter level, BlockPos pos, CollisionContext context) {
        return size(s) < 2 ? LOW : HEART;
    }

    /** One walks through the leaves of low crowns. */
    @Override
    protected VoxelShape getCollisionShape(BlockState s, BlockGetter level, BlockPos pos, CollisionContext context) {
        return level.getBlockState(pos.below()).getBlock() instanceof LivingWoodBlock ? HEART : Shapes.empty();
    }
}
