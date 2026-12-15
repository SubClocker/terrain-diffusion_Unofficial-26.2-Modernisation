package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Waterfall curtains (waterfalls version 1, see {@link WorldFalls}): where a river column's water
 * stands two or more blocks below the water of a column beside it (a fall or a cascade step), the
 * air over the lower water is filled, as the generator lays the fluids, with the water vanilla's
 * flow would put there: flowing water (level 1) beside the upper water and falling water (level 8)
 * down to the pool. So the drop shows as a curtain from the first frame instead of a standing wall
 * of water, and nothing changes when the game later updates it. The curtain stands only on the
 * lower water (never in the air beside a bank), only in air (rock keeps its place), and is a pure
 * function of the tile's water levels, so it is the same whichever chunk asks first.
 */
final class RiverCurtain {
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};

    private static final class Last {
        int x0 = Integer.MIN_VALUE, z0 = Integer.MIN_VALUE;
        long stamp;
        HeightmapData data;
    }

    private static final ThreadLocal<Last> LAST = ThreadLocal.withInitial(Last::new);

    private RiverCurtain() {
    }

    /** Water level (block y of the first air) of column (x, z), or Integer.MIN_VALUE without water. */
    private static int level(int x, int z) {
        int size = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(size);
        int x0 = (x >> shift) << shift, z0 = (z >> shift) << shift;
        long stamp = LocalTerrainProvider.cacheStamp();
        Last t = LAST.get();
        if (t.x0 != x0 || t.z0 != z0 || t.stamp != stamp || t.data == null) {
            t.data = LocalTerrainProvider.getInstance().fetchHeightmap(z0, x0, z0 + size, x0 + size);
            t.x0 = x0;
            t.z0 = z0;
            t.stamp = stamp;
        }
        HeightmapData d = t.data;
        if (d == null || d.water == null) return Integer.MIN_VALUE;
        short w = d.water[z - z0][x - x0];
        return w == HeightmapData.NO_WATER ? Integer.MIN_VALUE : HeightConverter.convertToMinecraftHeight(w);
    }

    /** The curtain block at (x, y, z) over water standing at {@code level}, or null. */
    static BlockState at(int x, int y, int z, int level, BlockState water) {
        if (y > level + 400) return null;
        int top = Integer.MIN_VALUE;
        for (int k = 0; k < 4; k++) {
            int l = level(x + DX[k], z + DZ[k]);
            if (l > top) top = l;
        }
        if (top < level + 2 || y >= top) return null;
        if (!water.hasProperty(LiquidBlock.LEVEL)) return null;
        return water.setValue(LiquidBlock.LEVEL, y == top - 1 ? 1 : 8);
    }
}
