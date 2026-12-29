package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldCaves;
import com.github.xandergos.terraindiffusionmc.worldgen.TalusSurfaceRule;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.chunk.ChunkAccess;

/** Digs the caves of a chunk ({@link CaveBlocks}) in place of the game's caves and canyons. */
public final class CaveCarver {
    /** Lowest blocks of the world that stay as they are. */
    private static final int FLOOR = 6;
    private static final BlockState[] STATES = new BlockState[16];

    static {
        STATES[CaveBlocks.AIR] = Blocks.CAVE_AIR.defaultBlockState();
        STATES[CaveBlocks.WATER] = Blocks.WATER.defaultBlockState();
        STATES[CaveBlocks.FLOWSTONE] = Blocks.DRIPSTONE_BLOCK.defaultBlockState();
        STATES[CaveBlocks.GRAVEL] = Blocks.GRAVEL.defaultBlockState();
        STATES[CaveBlocks.CLAY] = Blocks.CLAY.defaultBlockState();
        STATES[CaveBlocks.EARTH] = Blocks.COARSE_DIRT.defaultBlockState();
        SpeleothemThickness[] parts = {SpeleothemThickness.TIP, SpeleothemThickness.FRUSTUM, SpeleothemThickness.MIDDLE, SpeleothemThickness.BASE};
        for (int k = 0; k < 4; k++) {
            BlockState s = Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(PointedDripstoneBlock.THICKNESS, parts[k]);
            STATES[CaveBlocks.HANGS + k] = s.setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN);
            STATES[CaveBlocks.STANDS + k] = s.setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.UP);
        }
    }

    private CaveCarver() {
    }

    /** Has the caves under a chunk worked out while its ground is still being made. Never waits. */
    public static void ahead(ChunkAccess chunk) {
        if (WorldCaves.on()) CaveBook.ahead(chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ());
    }

    /**
     * Digs the caves of a chunk whose ground is finished. Waits for them if they are not worked out yet: only for the threads that make chunks.
     *
     * @throws LocalTerrainProvider.Unwanted when the server stops before they are: nothing is dug then, and the chunk is saved as one whose
     *                                       caves are still to come ({@code world.LeftUndone})
     */
    public static void carve(ChunkAccess chunk) {
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ(), sea = HeightConverter.seaLevel(), lowest = chunk.getMinY() + FLOOR;
        CaveBlocks caves;
        try {
            caves = CaveBook.at(x0, z0);
        } catch (IllegalStateException e) {
            // (passages are cut off at the chunk's edge, but the world goes on)
            LogUtils.getLogger().error("The caves about {}, {} could not be worked out: none in this chunk", x0, z0, e);
            return;
        }
        if (caves == null) throw new LocalTerrainProvider.Unwanted();
        CaveBlocks.Column column = caves.column(x0 - CaveBook.corner(x0), z0 - CaveBook.corner(z0));
        byte[] out = new byte[4096];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int row : column.rows()) {
            int y0 = row * 16 + sea;
            if (y0 + 15 < lowest || y0 > chunk.getMaxY() || !column.section(row * 16, out)) continue;
            for (int i = 0; i < 4096; i++) {
                byte b = out[i];
                if (b == CaveBlocks.ROCK || y0 + (i >> 8) < lowest || y0 + (i >> 8) > chunk.getMaxY()) continue;
                pos.set(x0 + (i & 15), y0 + (i >> 8), z0 + (i >> 4 & 15));
                BlockState was = chunk.getBlockState(pos);
                // (what is open or a river already is none of the caves' business)
                if (was.isAir() || !was.getFluidState().isEmpty()) continue;
                chunk.setBlockState(pos, b == CaveBlocks.RUBBLE ? fallen(chunk, pos, was) : STATES[b]);
                if (b == CaveBlocks.HANGS) joined(chunk, pos);
            }
        }
    }

    /**
     * What fell is broken rock of the roof, which may be another bed than the one it lies on. Sections are dug from below, so the
     * rock over a block is still there.
     */
    private static BlockState fallen(ChunkAccess chunk, BlockPos.MutableBlockPos pos, BlockState was) {
        int y = pos.getY(), up = 3 + Math.floorMod(pos.getX() * 7 + pos.getZ() * 13 + y * 5, 4);
        BlockState roof = y + up > chunk.getMaxY() ? was : chunk.getBlockState(pos.setY(y + up));
        pos.setY(y);
        return TalusSurfaceRule.fallen(rock(roof) ? roof : rock(was) ? was : Blocks.STONE.defaultBlockState());
    }

    private static boolean rock(BlockState b) {
        return b.canOcclude() && b.getFluidState().isEmpty() && !(b.getBlock() instanceof FallingBlock) && !b.is(BlockTags.DIRT) && !b.is(BlockTags.LOGS)
                && !b.is(Blocks.CLAY) && !b.is(Blocks.MUD) && !b.is(Blocks.DRIPSTONE_BLOCK);
    }

    /** Where the tip of a hanging stone meets that of a standing one, which came first, they have grown together. */
    private static void joined(ChunkAccess chunk, BlockPos pos) {
        BlockPos under = pos.below();
        if (chunk.getBlockState(under) != STATES[CaveBlocks.STANDS]) return;
        chunk.setBlockState(pos, STATES[CaveBlocks.HANGS].setValue(PointedDripstoneBlock.THICKNESS, SpeleothemThickness.TIP_MERGE));
        chunk.setBlockState(under, STATES[CaveBlocks.STANDS].setValue(PointedDripstoneBlock.THICKNESS, SpeleothemThickness.TIP_MERGE));
    }
}
