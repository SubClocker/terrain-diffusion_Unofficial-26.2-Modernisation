package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

import java.util.HashMap;
import java.util.Map;

/**
 * Whether a block is the surface of the sea (salt water), as opposed to a lake, pond or river, for the open-seas rules
 * (sea water never freezes; only an ice shelf carries ice). A pure function of the column: the block is a water source
 * at the world's sea level (the generator's, {@link HeightConverter#seaLevel}, not vanilla's 63) and
 *
 * <ul>
 *   <li>when the Terrain Diffusion tile of the column is known: the tile has no lake or river water there and the
 *   ground lies below sea level. A river mouth (river water at sea level) stays freezable, as brackish water may;</li>
 *   <li>otherwise (runtime with the tile no longer cached, which is the usual case): the column's biome is one of the
 *   mod's sea biomes. A pond at sea level on a small island inside a sea-biome pixel then counts as sea.</li>
 * </ul>
 * The ice-shelf biomes never count as sea here (their ice stays).
 */
public final class SeaWater {
    private static final Map<ResourceKey<Biome>, TDBiome> BY_KEY = new HashMap<>();

    static {
        for (TDBiome b : TDBiome.values()) BY_KEY.put(b.key, b);
    }

    private SeaWater() {
    }

    /** The mod biome of a holder, or null. */
    public static TDBiome of(Holder<Biome> h) {
        return h.unwrapKey().map(BY_KEY::get).orElse(null);
    }

    public static boolean isShelf(TDBiome b) {
        return b == TDBiome.ICE_SHELF || b == TDBiome.MELT_POND_ICE_SHELF;
    }

    /**
     * @param generate whether the tile may be generated (worldgen thread only; never from a tick thread: there the
     *                 cached tile is used if present, else the biome)
     */
    public static boolean isSeaSurface(LevelReader level, BlockPos pos, boolean generate) {
        if (pos.getY() != HeightConverter.seaLevel() - 1) return false;
        FluidState f = level.getFluidState(pos);
        if (!f.is(Fluids.WATER) || !f.isSource()) return false;
        TDBiome b = of(level.getBiome(pos));
        if (b == null || isShelf(b)) return false;
        int x = pos.getX(), z = pos.getZ();
        HeightmapData d;
        if (generate) {
            int size = TerrainDiffusionConfig.tileSize();
            int shift = Integer.numberOfTrailingZeros(size);
            int x0 = (x >> shift) << shift, z0 = (z >> shift) << shift;
            d = LocalTerrainProvider.getInstance().fetchHeightmap(z0, x0, z0 + size, x0 + size);
        } else {
            d = LocalTerrainProvider.peekTile(x, z);
        }
        if (d != null && d.water != null) {
            int size = TerrainDiffusionConfig.tileSize();
            int lx = x & (size - 1), lz = z & (size - 1);
            return d.water[lz][lx] == HeightmapData.NO_WATER && d.heightmap[lz][lx] < 0;
        }
        return b.ocean;
    }
}
