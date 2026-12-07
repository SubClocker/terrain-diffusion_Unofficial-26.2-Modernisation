package com.github.xandergos.terraindiffusionmc.indoor;

import com.github.xandergos.terraindiffusionmc.indoor.core.ThermalGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** The room scanner's view of a server level: loaded chunks only (never loads one). Server thread. */
final class LevelThermalGrid implements ThermalGrid {
    private ServerLevel level;
    private LevelChunk chunk;
    private int cx = Integer.MIN_VALUE, cz = Integer.MIN_VALUE;
    private int minY, maxY;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    LevelThermalGrid with(ServerLevel level) {
        this.level = level;
        this.chunk = null;
        this.cx = this.cz = Integer.MIN_VALUE;
        this.minY = level.getMinY();
        this.maxY = level.getMaxY();
        return this;
    }

    void release() {
        level = null;
        chunk = null;
    }

    private LevelChunk chunk(int x, int z) {
        int ncx = x >> 4, ncz = z >> 4;
        if (ncx != cx || ncz != cz) {
            cx = ncx;
            cz = ncz;
            chunk = level.getChunkSource().getChunkNow(ncx, ncz);
        }
        return chunk;
    }

    @Override
    public int state(int x, int y, int z) {
        if (y < minY || y > maxY) return -1;
        LevelChunk c = chunk(x, z);
        if (c == null) return -1;
        return Block.getId(c.getBlockState(pos.set(x, y, z)));
    }

    @Override
    public int skyTop(int x, int z) {
        LevelChunk c = chunk(x, z);
        if (c == null) return Integer.MIN_VALUE;
        return c.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
    }

    @Override
    public int skyLight(int x, int y, int z) {
        return level.getBrightness(LightLayer.SKY, pos.set(x, y, z));
    }
}
