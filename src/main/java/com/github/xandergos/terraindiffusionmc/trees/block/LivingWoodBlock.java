package com.github.xandergos.terraindiffusionmc.trees.block;

import com.github.xandergos.terraindiffusionmc.trees.TreeFelling;
import com.github.xandergos.terraindiffusionmc.trees.TreeLife;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;

import java.util.List;

/**
 * What branches and trunks have in common: the time a cut takes grows with the thickness, whatever stood on the cut
 * wood comes down ({@link TreeFelling}), an axe takes the bark off, water stays where it was.
 */
public abstract class LivingWoodBlock extends Block implements SimpleWaterloggedBlock, BonemealableBlock {
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    public final LivingWood wood;

    protected LivingWoodBlock(LivingWood wood, BlockBehaviour.Properties properties) {
        super(properties);
        this.wood = wood;
    }

    /** The wood in a cell in the packed form of {@link com.github.xandergos.terraindiffusionmc.trees.core.Wood}; 0 for any other block. */
    public static int packed(BlockState s) {
        return s.getBlock() instanceof LivingWoodBlock b ? b.pack(s) : 0;
    }

    protected abstract int pack(BlockState state);

    /** The step to the cell this one grew from ({@link com.github.xandergos.terraindiffusionmc.trees.core.Dirs}); -1 for cells of thick trunks. */
    public int from(BlockState state) {
        return -1;
    }

    /** Radius in sixteenths of a block at a cell (of the whole trunk, for one cell of it). */
    public abstract int radius(BlockState state, BlockGetter level, BlockPos pos);

    /** The same cell in another wood. */
    public abstract BlockState withWood(BlockState state, LivingWood wood);

    /** Whether water stands in the cell too. */
    public boolean wet(BlockState state) {
        return false;
    }

    /** The state with or without water; the same if this wood knows no water there. */
    public BlockState withWater(BlockState state, boolean water) {
        return state;
    }

    @Override
    public boolean canPlaceLiquid(@org.jspecify.annotations.Nullable LivingEntity user, BlockGetter level, BlockPos pos, BlockState state, Fluid fluid) {
        return fluid == Fluids.WATER && !wet(state) && wet(withWater(state, true));
    }

    @Override
    public boolean placeLiquid(LevelAccessor level, BlockPos pos, BlockState state, FluidState fluid) {
        if (wet(state) || fluid.getType() != Fluids.WATER) return false;
        BlockState s = withWater(state, true);
        if (!wet(s)) return false;
        if (!level.isClientSide()) {
            level.setBlock(pos, s, Block.UPDATE_ALL);
            level.scheduleTick(pos, fluid.getType(), fluid.getType().getTickDelay(level));
        }
        return true;
    }

    @Override
    public ItemStack pickupBlock(@org.jspecify.annotations.Nullable LivingEntity user, LevelAccessor level, BlockPos pos, BlockState state) {
        if (!wet(state)) return ItemStack.EMPTY;
        level.setBlock(pos, withWater(state, false), Block.UPDATE_ALL);
        return new ItemStack(Items.WATER_BUCKET);
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return wet(state) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     net.minecraft.core.Direction direction, BlockPos neighbourPos, BlockState neighbour, RandomSource random) {
        if (wet(state)) ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        return state;
    }

    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return false;
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state) {
        return !wet(state);
    }

    /**
     * Cutting time grows with the wood cut through (the square of the radius): a branch as thick as a log takes as
     * long as a log, a trunk two blocks thick twice to three times as long, giants at most seven times.
     */
    @Override
    protected float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        float r = radius(state, level, pos) / 8f;
        float hardness = Math.max(0.25f, r <= 1f ? 2f * r * r : 2f * (float) Math.pow(r, 1.25));
        hardness = Math.min(hardness, 14f) * TreeFelling.cutTime();
        return player.getDestroySpeed(state) / hardness / (player.hasCorrectToolForDrops(state) ? 30f : 100f);
    }

    /** Drops are worked out for the whole piece that comes down, never for one cell. */
    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return List.of();
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (level instanceof ServerLevel server) TreeFelling.cutBy(server, pos, state, player);
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** Whatever took the cell away (a player, fire, an explosion, a command): the rest of the tree is no longer held. */
    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston) {
        TreeFelling.removed(level, pos, state);
    }

    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                          InteractionHand hand, BlockHitResult hit) {
        if (wood.hasBark() && stack.is(ItemTags.AXES)) {
            level.playSound(player, pos, SoundEvents.AXE_STRIP, SoundSource.BLOCKS, 1f, 1f);
            if (!level.isClientSide()) strip(state, level, pos);
            stack.hurtAndBreak(1, player, hand.asEquipmentSlot());
            return InteractionResult.SUCCESS;
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    protected void strip(BlockState state, Level level, BlockPos pos) {
        TreeFelling.quietly(() -> level.setBlock(pos, withWood(state, wood.stripped()), Block.UPDATE_ALL));
    }

    /** Bone meal on the stem helps a young tree along. */
    @Override
    public boolean isValidBonemealTarget(LevelReader level, BlockPos pos, BlockState state) {
        return !(level instanceof ServerLevel s) || TreeLife.feedable(s, pos);
    }

    @Override
    public boolean isBonemealSuccess(Level level, RandomSource random, BlockPos pos, BlockState state) {
        return random.nextFloat() < 0.45f;
    }

    @Override
    public void performBonemeal(ServerLevel level, RandomSource random, BlockPos pos, BlockState state) {
        TreeLife.feed(level, pos);
    }

    @Override
    protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
        return new ItemStack(wood.logBlock());
    }
}
