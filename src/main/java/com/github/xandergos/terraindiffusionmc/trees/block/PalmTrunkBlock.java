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
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * One cell of the stem of a palm or tree fern: it knows its thickness and how far its middle lies off the middle of the
 * cell, so that the stem curves smoothly. The cell it grew from is the one below whose middle is nearest
 * ({@link Wood#joined}).
 */
public class PalmTrunkBlock extends LivingWoodBlock {
    static final int THIN = 2, THICK = 6;
    /** Offset of the middle, four steps each way: z * 4 + x. */
    public static final IntegerProperty OFFSET = IntegerProperty.create("offset", 0, 15);
    public static final IntegerProperty RADIUS = IntegerProperty.create("radius", THIN, THICK);

    private static final VoxelShape[] SHAPES = new VoxelShape[16 * (THICK + 1)];

    static {
        for (int o = 0; o < 16; o++) {
            for (int r = THIN; r <= THICK; r++) {
                double x = 8 + (o & 3) * 4 - 6, z = 8 + (o >> 2) * 4 - 6;
                SHAPES[r * 16 + o] = Shapes.box(Math.max(0, x - r) / 16, 0, Math.max(0, z - r) / 16, Math.min(16, x + r) / 16, 1, Math.min(16, z + r) / 16);
            }
        }
    }

    /** The stems of palms that stand in water. */
    public static final class Wet extends PalmTrunkBlock {
        public Wet(LivingWood wood, BlockBehaviour.Properties properties) {
            super(wood, properties);
            registerDefaultState(defaultBlockState().setValue(WATERLOGGED, false));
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

    public PalmTrunkBlock(LivingWood wood, BlockBehaviour.Properties properties) {
        super(wood, properties);
        registerDefaultState(stateDefinition.any().setValue(OFFSET, 5).setValue(RADIUS, 4));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(OFFSET, RADIUS);
    }

    static BlockState of(PalmTrunkBlock b, int w, boolean water) {
        return b.withWater(b.defaultBlockState().setValue(OFFSET, w >> 13 & 3 | (w >> 16 & 3) << 2)
                .setValue(RADIUS, Math.max(THIN, Math.min(THICK, Wood.radius(w)))), water);
    }

    /** The piece on its own: straight below. In a world the way is worked out with {@link Wood#joined}. */
    @Override
    public int from(BlockState s) {
        return Dirs.DOWN;
    }

    @Override
    protected int pack(BlockState s) {
        int o = s.getValue(OFFSET);
        return Wood.palm(Dirs.DOWN, s.getValue(RADIUS), o & 3, o >> 2, 0);
    }

    @Override
    public int radius(BlockState s, BlockGetter level, BlockPos pos) {
        return s.getValue(RADIUS);
    }

    @Override
    public BlockState withWood(BlockState s, LivingWood w) {
        // dead palms bleach where they stand: the nearest branch
        if (w.palm == null) return (w.branch() != null ? w : LivingWood.bare()).branch().of(Dirs.DOWN, s.getValue(RADIUS), wet(s));
        return w.palm.withWater(w.palm.defaultBlockState().setValue(OFFSET, s.getValue(OFFSET)).setValue(RADIUS, s.getValue(RADIUS)), wet(s));
    }

    @Override
    protected VoxelShape getShape(BlockState s, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES[s.getValue(RADIUS) * 16 + s.getValue(OFFSET)];
    }

    @Override
    protected BlockState rotate(BlockState s, Rotation rotation) {
        int n = switch (rotation) {
            case CLOCKWISE_90 -> 1;
            case CLOCKWISE_180 -> 2;
            case COUNTERCLOCKWISE_90 -> 3;
            default -> 0;
        };
        int ox = (s.getValue(OFFSET) & 3) * 2 - 3, oz = (s.getValue(OFFSET) >> 2) * 2 - 3;
        for (; n > 0; n--) {
            int t = ox;
            ox = -oz;
            oz = t;
        }
        return s.setValue(OFFSET, (oz + 3) / 2 * 4 + (ox + 3) / 2);
    }

    @Override
    protected BlockState mirror(BlockState s, Mirror mirror) {
        int ox = s.getValue(OFFSET) & 3, oz = s.getValue(OFFSET) >> 2;
        if (mirror == Mirror.FRONT_BACK) ox = 3 - ox;
        else if (mirror == Mirror.LEFT_RIGHT) oz = 3 - oz;
        return s.setValue(OFFSET, oz * 4 + ox);
    }
}
