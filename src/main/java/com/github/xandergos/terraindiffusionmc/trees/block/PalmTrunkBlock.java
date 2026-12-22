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
 * One cell of the stem of a palm or tree fern: it knows the cell it grew from (one of the nine below), its thickness,
 * and how far its middle lies off the middle of the cell, so that the stem curves smoothly.
 */
public final class PalmTrunkBlock extends LivingWoodBlock {
    static final int THIN = 2, THICK = 6;
    /** The cell below it grew from: (z + 1) * 3 + x + 1. */
    public static final IntegerProperty FROM = IntegerProperty.create("from", 0, 8);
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

    public PalmTrunkBlock(LivingWood wood, BlockBehaviour.Properties properties) {
        super(wood, properties);
        registerDefaultState(stateDefinition.any().setValue(FROM, 4).setValue(OFFSET, 5).setValue(RADIUS, 4).setValue(WATERLOGGED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FROM, OFFSET, RADIUS);
    }

    static BlockState of(PalmTrunkBlock b, int w, boolean water) {
        int d = Wood.dir(w);
        return b.defaultBlockState().setValue(FROM, (Dirs.DZ[d] + 1) * 3 + Dirs.DX[d] + 1).setValue(OFFSET, w >> 13 & 3 | (w >> 16 & 3) << 2)
                .setValue(RADIUS, Math.max(THIN, Math.min(THICK, Wood.radius(w)))).setValue(WATERLOGGED, water);
    }

    @Override
    public int from(BlockState s) {
        int f = s.getValue(FROM);
        return Dirs.of(f % 3 - 1, -1, f / 3 - 1);
    }

    @Override
    protected int pack(BlockState s) {
        int o = s.getValue(OFFSET);
        return Wood.palm(from(s), s.getValue(RADIUS), o & 3, o >> 2, 0);
    }

    @Override
    public int radius(BlockState s, BlockGetter level, BlockPos pos) {
        return s.getValue(RADIUS);
    }

    @Override
    public BlockState withWood(BlockState s, LivingWood w) {
        if (w.palm == null) {
            // dead palms bleach where they stand: the nearest branch
            return w.branch().defaultBlockState().setValue(BranchBlock.FROM, from(s)).setValue(BranchBlock.RADIUS, s.getValue(RADIUS))
                    .setValue(WATERLOGGED, s.getValue(WATERLOGGED));
        }
        return w.palm.defaultBlockState().setValue(FROM, s.getValue(FROM)).setValue(OFFSET, s.getValue(OFFSET)).setValue(RADIUS, s.getValue(RADIUS))
                .setValue(WATERLOGGED, s.getValue(WATERLOGGED));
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
        int f = s.getValue(FROM), fx = f % 3 - 1, fz = f / 3 - 1, ox = (s.getValue(OFFSET) & 3) * 2 - 3, oz = (s.getValue(OFFSET) >> 2) * 2 - 3;
        for (; n > 0; n--) {
            int t = fx;
            fx = -fz;
            fz = t;
            t = ox;
            ox = -oz;
            oz = t;
        }
        return s.setValue(FROM, (fz + 1) * 3 + fx + 1).setValue(OFFSET, (oz + 3) / 2 * 4 + (ox + 3) / 2);
    }

    @Override
    protected BlockState mirror(BlockState s, Mirror mirror) {
        int f = s.getValue(FROM), fx = f % 3, fz = f / 3, ox = s.getValue(OFFSET) & 3, oz = s.getValue(OFFSET) >> 2;
        if (mirror == Mirror.FRONT_BACK) {
            fx = 2 - fx;
            ox = 3 - ox;
        } else if (mirror == Mirror.LEFT_RIGHT) {
            fz = 2 - fz;
            oz = 3 - oz;
        }
        return s.setValue(FROM, fz * 3 + fx).setValue(OFFSET, oz * 4 + ox);
    }
}
