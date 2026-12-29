package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import com.github.xandergos.terraindiffusionmc.pipeline.Talus;
import com.github.xandergos.terraindiffusionmc.village.SettlementVeto;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldSoils;
import com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilCatalogue;
import com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilColumn;
import com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilInputs;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The finished ground over the caves of one cell, as the tiles have it, with the soils and what people built on it. It waits
 * for tiles that are not made yet: never for the server's thread.
 */
final class CaveFinished implements CaveBlocks.Land {
    /** Loose ground (blocks) where a biome has a ground of its own (dunes, mud, ice), and in the bed of a river or lake. */
    private static final int OWN = 4;

    private final int x0, z0;
    /**
     * Loose ground of whole chunks, by {@code x >> 4, z >> 4} of the world. What a soil is made of (water, curvature and biomes about it) is
     * looked up for a chunk at a time and takes far longer than its columns, so asking column by column across several chunks takes ten times as long.
     */
    private final Map<Long, byte[]> loose = new ConcurrentHashMap<>();

    /** @param x0 block of the world at the cell's corner */
    CaveFinished(int x0, int z0) {
        this.x0 = x0;
        this.z0 = z0;
    }

    @Override
    public int top(int x, int z) {
        int y = SoilInputs.height(x0 + x, z0 + z);
        if (y == Integer.MIN_VALUE) throw new IllegalStateException("no ground at " + (x0 + x) + ", " + (z0 + z));
        return y - HeightConverter.seaLevel() + 1;
    }

    @Override
    public int water(int x, int z) {
        int w = SoilInputs.water(x0 + x, z0 + z), top = top(x, z);
        w = w == Integer.MIN_VALUE ? 0 : w - HeightConverter.seaLevel() + 1;   // (where no river or lake is, the sea)
        return w > top ? w : CaveBlocks.NO_WATER;
    }

    @Override
    public int soil(int x, int z) {
        if (water(x, z) != CaveBlocks.NO_WATER) return OWN;
        int wx = x0 + x, wz = z0 + z;
        long key = (long) (wx >> 4) << 32 | (wz >> 4) & 0xffffffffL;
        byte[] of = loose.get(key);
        if (of == null) {
            of = new byte[256];
            for (int i = 0; i < 256; i++) of[i] = (byte) loose((wx & ~15) + (i & 15), (wz & ~15) + (i >> 4));
            loose.put(key, of);   // (the same whoever makes it)
        }
        return of[(wz & 15) << 4 | wx & 15];
    }

    /** Loose blocks on the rock at a block column of the world, counted down from the top one; 0 where rock shows. */
    static int loose(int x, int z) {
        int size = TerrainDiffusionConfig.tileSize(), i = Math.floorMod(z, size), j = Math.floorMod(x, size);
        HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(z - i, x - j, z - i + size, x - j + size);
        if (d.talus != null) {
            int zone = Talus.zone(d.talus[i][j]);
            if (zone == Talus.CLIFF) return 0;
            if (zone >= Talus.FINE && zone <= Talus.COARSE) return 1 + Talus.looseBlocks(d.talus[i][j]);
        }
        SoilCatalogue.Entry e = d.biomeIds == null ? null : SoilCatalogue.of(d.biomeIds[i][j]);
        if (!WorldSoils.profiles() || e == null) return OWN;
        SoilColumn c = SoilColumn.at(x, z, e);
        int y = HeightConverter.convertToMinecraftHeight(d.heightmap[i][j]), deep = 1, gap = 0;
        // (the lower blocks of a profile are rubble between rock)
        for (int k = 1; k < 64 && gap < 4; k++) {
            if (c.blockAt(y - k, k) == null) gap++;
            else {
                deep = k + 1;
                gap = 0;
            }
        }
        return deep;
    }

    @Override
    public boolean built(double x0, double z0, double x1, double z1) {
        return SettlementVeto.builtIn(this.x0 + (int) Math.floor(x0), this.z0 + (int) Math.floor(z0), this.x0 + (int) Math.ceil(x1), this.z0 + (int) Math.ceil(z1));
    }
}
