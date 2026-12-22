package com.github.xandergos.terraindiffusionmc.trees.block;

import com.github.xandergos.terraindiffusionmc.trees.TreeFelling;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * One cell of a trunk wider than a block. Each layer of such a trunk has a core cell, which knows the radius, and
 * shell cells round it, which know the way to the core.
 */
public class TrunkBlock extends LivingWoodBlock {
    private static final int CORES = Wood.CORE_RADII.length;
    /** 0..9 the core with one of {@link Wood#CORE_RADII}; 10..33 a shell cell by its place round the core. */
    public static final IntegerProperty CELL = IntegerProperty.create("cell", 0, CORES + 23);

    /** The trunks of trees that stand in water. */
    public static final class Wet extends TrunkBlock {
        public Wet(LivingWood wood, BlockBehaviour.Properties properties) {
            super(wood, properties);
            registerDefaultState(stateDefinition.any().setValue(CELL, 0).setValue(WATERLOGGED, false));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(WATERLOGGED);
        }

        @Override
        public boolean wet(BlockState state) {
            return state.getValue(WATERLOGGED);
        }

        @Override
        public BlockState withWater(BlockState state, boolean water) {
            return state.setValue(WATERLOGGED, water);
        }
    }

    public TrunkBlock(LivingWood wood, BlockBehaviour.Properties properties) {
        super(wood, properties);
        registerDefaultState(stateDefinition.any().setValue(CELL, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(CELL);
    }

    static int coreCell(int radius) {
        for (int i = 0; i < CORES; i++) if (Wood.CORE_RADII[i] == radius) return i;
        return 0;
    }

    /** The cell from which the core lies (cx, cz) away. */
    static int shellCell(int cx, int cz) {
        int i = (cz + 2) * 5 + cx + 2;
        return CORES + (i > 12 ? i - 1 : i);
    }

    private static int toCore(int cell) {
        int i = cell - CORES;
        return i >= 12 ? i + 1 : i;
    }

    @Override
    protected int pack(BlockState state) {
        int c = state.getValue(CELL);
        if (c < CORES) return Wood.core(Wood.CORE_RADII[c], 0);
        int i = toCore(c);
        return Wood.shell(i % 5 - 2, i / 5 - 2, 0);
    }

    /** The core of the layer a cell belongs to. */
    public static BlockPos core(BlockState state, BlockPos pos) {
        int c = state.getValue(CELL);
        if (c < CORES) return pos;
        int i = toCore(c);
        return pos.offset(i % 5 - 2, 0, i / 5 - 2);
    }

    /** Radius of the core state in sixteenths, 0 if it is none. */
    public static int coreRadius(BlockState state) {
        if (!(state.getBlock() instanceof TrunkBlock)) return 0;
        int c = state.getValue(CELL);
        return c < CORES ? Wood.CORE_RADII[c] : 0;
    }

    @Override
    public int radius(BlockState state, BlockGetter level, BlockPos pos) {
        int r = coreRadius(state);
        if (r == 0) r = coreRadius(level.getBlockState(core(state, pos)));
        return r == 0 ? 16 : r;
    }

    @Override
    public BlockState withWood(BlockState state, LivingWood w) {
        return w.trunk().withWater(w.trunk().defaultBlockState().setValue(CELL, state.getValue(CELL)), wet(state));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int c = state.getValue(CELL);
        if (c < CORES) return WoodShapes.trunkShape(Wood.CORE_RADII[c], 0, 0);
        int i = toCore(c), cx = i % 5 - 2, cz = i / 5 - 2;
        int r = coreRadius(level.getBlockState(pos.offset(cx, 0, cz)));
        return r == 0 ? Shapes.block() : WoodShapes.trunkShape(r, -cx, -cz);
    }

    /** Only cells that lie wholly inside the trunk hide what is behind them. */
    @Override
    protected VoxelShape getOcclusionShape(BlockState state) {
        int c = state.getValue(CELL);
        return c < CORES && Wood.CORE_RADII[c] >= 26 ? Shapes.block() : Shapes.empty();
    }

    @Override
    protected void strip(BlockState state, Level level, BlockPos pos) {
        // the bark comes off all round
        BlockPos core = core(state, pos);
        TreeFelling.quietly(() -> {
            for (BlockPos p : BlockPos.betweenClosed(core.offset(-2, 0, -2), core.offset(2, 0, 2))) {
                BlockState s = level.getBlockState(p);
                if (s.getBlock() instanceof TrunkBlock b && b.wood == wood && core(s, p).equals(core)) {
                    level.setBlock(p, withWood(s, wood.stripped()), Block.UPDATE_ALL);
                }
            }
        });
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        int c = state.getValue(CELL);
        if (c < CORES) return state;
        int i = toCore(c), x = i % 5 - 2, z = i / 5 - 2;
        int q = switch (rotation) {
            case CLOCKWISE_90 -> 1;
            case CLOCKWISE_180 -> 2;
            case COUNTERCLOCKWISE_90 -> 3;
            default -> 0;
        };
        for (; q > 0; q--) {
            int t = x;
            x = -z;
            z = t;
        }
        return state.setValue(CELL, shellCell(x, z));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        int c = state.getValue(CELL);
        if (c < CORES) return state;
        int i = toCore(c), x = i % 5 - 2, z = i / 5 - 2;
        return state.setValue(CELL, shellCell(mirror == Mirror.FRONT_BACK ? -x : x, mirror == Mirror.LEFT_RIGHT ? -z : z));
    }
}
