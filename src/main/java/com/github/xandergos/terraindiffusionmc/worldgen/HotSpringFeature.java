package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.HotSprings;
import com.github.xandergos.terraindiffusionmc.pipeline.SpringField;
import com.github.xandergos.terraindiffusionmc.pipeline.SpringPool;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldSprings;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

import java.util.List;

/**
 * Lays the pools of hot springs and the runnels that lead their water away ({@link HotSprings}), each chunk its own columns.
 * What the water leaves behind colours the stone round it: chalk white, iron rust, sinter and sulphur pale grey and yellow; a
 * spring without any of these has a rim of plain stones. Does nothing in worlds without springs.
 */
public class HotSpringFeature extends Feature<NoneFeatureConfiguration> {
    private static final int SALT = 0x5B7A;

    public HotSpringFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
        if (!WorldSprings.on() || !SeaLevelShift.isOurs(ctx.chunkGenerator())) return false;
        WorldGenLevel level = ctx.level();
        int cx = ctx.origin().getX() & ~15, cz = ctx.origin().getZ() & ~15;
        List<HotSprings.Found> all;
        try {
            all = HotSprings.near(cx, cz, cx + 15, cz + 15);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("hot springs", e);
        }
        boolean any = false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (HotSprings.Found f : all)
            for (int z = cz; z < cz + 16; z++) for (int x = cx; x < cx + 16; x++) any |= column(level, pos, f, x, z);
        return any;
    }

    private static boolean column(WorldGenLevel level, BlockPos.MutableBlockPos pos, HotSprings.Found f, int x, int z) {
        SpringPool.Cell c = f.at(x, z);
        long h = Geology.hash(level.getSeed(), x, 0, z, SALT);
        if (c == null) {
            // the ground beside the pool
            SpringPool.Cell side = pool(f, x + 1, z) != null ? pool(f, x + 1, z) : pool(f, x - 1, z) != null ? pool(f, x - 1, z)
                    : pool(f, x, z + 1) != null ? pool(f, x, z + 1) : pool(f, x, z - 1);
            if (side == null || level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1 != side.y()) return false;
            level.setBlock(pos.set(x, side.y(), z), rim(f.spring(), h), 2);
            return true;
        }
        int top = Math.max(c.from(), level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z));
        if (c.part() == SpringPool.Part.BANK) {
            for (int y = Math.min(c.from(), c.y()); y <= c.y(); y++) level.setBlock(pos.set(x, y, z), rim(f.spring(), h), 2);
            return true;
        }
        BlockState falling = Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 8);
        for (int y = top; y > c.y(); y--) level.setBlock(pos.set(x, y, z), y <= c.fall() ? falling : Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(pos.set(x, c.y(), z), Blocks.WATER.defaultBlockState(), 2);
        level.setBlock(pos.set(x, c.y() - 1, z), c.part() == SpringPool.Part.POOL ? bed(f.spring()) : Blocks.GRAVEL.defaultBlockState(), 2);
        return true;
    }

    private static SpringPool.Cell pool(HotSprings.Found f, int x, int z) {
        SpringPool.Cell c = f.at(x, z);
        return c != null && c.part() == SpringPool.Part.POOL ? c : null;
    }

    private static BlockState bed(SpringField.Spring s) {
        Block b = s.travertine() ? Blocks.CALCITE : s.iron() ? Blocks.DYED_TERRACOTTA.brown() : s.kind() == SpringField.Kind.VOLCANIC ? Blocks.DIORITE : Blocks.GRAVEL;
        return b.defaultBlockState();
    }

    private static BlockState rim(SpringField.Spring s, long h) {
        double u = Geology.u01(h);
        Block b;
        if (s.travertine()) b = u < 0.7 ? Blocks.CALCITE : Blocks.DRIPSTONE_BLOCK;
        else if (s.iron()) b = u < 0.5 ? Blocks.DYED_TERRACOTTA.brown() : u < 0.8 ? Blocks.DYED_TERRACOTTA.orange() : Blocks.STONE;
        else if (s.kind() == SpringField.Kind.VOLCANIC) b = u < 0.6 ? Blocks.DIORITE : u < 0.8 ? Blocks.DYED_TERRACOTTA.yellow() : Blocks.ANDESITE;
        else if (s.sulphur()) b = u < 0.25 ? Blocks.DYED_TERRACOTTA.yellow() : u < 0.7 ? Blocks.COBBLESTONE : Blocks.ANDESITE;
        else b = u < 0.4 ? Blocks.COBBLESTONE : u < 0.7 ? Blocks.MOSSY_COBBLESTONE : Blocks.STONE;
        return b.defaultBlockState();
    }
}
