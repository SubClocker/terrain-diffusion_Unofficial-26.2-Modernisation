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
 * thickness (six steps); what it joins, bends and tapers to is worked out from its neighbours when it is drawn. The
 * way to the parent is the one thing that must be stored: where limbs of two trees touch, nothing else tells which
 * of them a cut takes down.
 *
 * <p>One property holds all of it, so that only what occurs costs a block state: water stands round upright stems, and
 * round every piece of the woods that grow in water ({@link Wet}).
 */
public class BranchBlock extends LivingWoodBlock {
    private static final int R = Wood.BRANCH_RADII.length, DRY = Dirs.COUNT * R;
    /** Way to the parent ({@link Dirs}) times six, plus the thickness; from 156 on the upright pieces in water. */
    public static final IntegerProperty CELL = IntegerProperty.create("cell", 0, DRY + R - 1);

    /** The branches of trees that stand in water. */
    public static final class Wet extends BranchBlock {
        /** As {@link BranchBlock#CELL}; from 156 on the same in water. */
        public static final IntegerProperty CELL = IntegerProperty.create("cell", 0, 2 * DRY - 1);

        public Wet(LivingWood wood, BlockBehaviour.Properties properties) {
            super(wood, properties);
        }

        @Override
        protected IntegerProperty cells() {
            return CELL;
        }

        @Override
        protected int dir(int cell) {
            return cell % DRY / R;
        }

        @Override
        protected int cell(int dir, int k, boolean water) {
            return dir * R + k + (water ? DRY : 0);
        }
    }

    public BranchBlock(LivingWood wood, BlockBehaviour.Properties properties) {
        super(wood, properties);
        registerDefaultState(of(Dirs.DOWN, 4, false));
    }

    protected IntegerProperty cells() {
        return CELL;
    }

    /** The way to the parent of a value of the property. */
    protected int dir(int cell) {
        return cell < DRY ? cell / R : Dirs.DOWN;
    }

    protected int cell(int dir, int k, boolean water) {
        return water && dir == Dirs.DOWN ? DRY + k : dir * R + k;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(cells());
    }

    /** The state with a way to the parent and a radius in sixteenths. */
    public BlockState of(int dir, int radius, boolean water) {
        return stateDefinition.any().setValue(cells(), cell(dir, Wood.branchClass(radius), water));
    }

    @Override
    public boolean wet(BlockState state) {
        return state.getValue(cells()) >= DRY;
    }

    @Override
    public BlockState withWater(BlockState state, boolean water) {
        return of(from(state), radius(state, null, null), water);
    }

    @Override
    public int from(BlockState state) {
        return dir(state.getValue(cells()));
    }

    @Override
    protected int pack(BlockState state) {
        return Wood.branch(from(state), radius(state, null, null), 0);
    }

    @Override
    public int radius(BlockState state, BlockGetter level, BlockPos pos) {
        return Wood.BRANCH_RADII[state.getValue(cells()) % R];
    }

    @Override
    public BlockState withWood(BlockState state, LivingWood w) {
        BranchBlock b = w.branch() != null ? w.branch() : LivingWood.bare().branch();
        return b.of(from(state), radius(state, null, null), wet(state));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return WoodShapes.branchShape(from(state), radius(state, null, null));
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        int q = switch (rotation) {
            case CLOCKWISE_90 -> 1;
            case CLOCKWISE_180 -> 2;
            case COUNTERCLOCKWISE_90 -> 3;
            default -> 0;
        };
        return of(Dirs.rotate(from(state), q), radius(state, null, null), wet(state));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return of(Dirs.mirror(from(state), mirror == Mirror.FRONT_BACK, mirror == Mirror.LEFT_RIGHT), radius(state, null, null), wet(state));
    }
}
