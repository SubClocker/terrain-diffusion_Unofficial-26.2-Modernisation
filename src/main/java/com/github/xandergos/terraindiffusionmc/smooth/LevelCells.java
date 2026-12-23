package com.github.xandergos.terraindiffusionmc.smooth;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import org.jspecify.annotations.Nullable;

/**
 * The blocks of a level as the smooth ground sees them, and the surface worked out from them. Chunks are
 * never loaded for it: ground beside a chunk that is not there keeps its cubes, until the chunk comes.
 */
public final class LevelCells implements SmoothCells, SurfaceStore.Reader {
    private static final int AWAY = PINS;

    private final Level level;
    private final SurfaceStore store = new SurfaceStore(this, this);
    /** Set when a change came from another thread. */
    private volatile boolean stale;

    public LevelCells(Level level) {
        this.level = level;
    }

    /** The surface, for the level's thread. */
    public SurfaceStore store() {
        if (stale) {
            stale = false;
            store.clear();
        }
        return store;
    }

    /** Everything may be different: the tags or a setting changed, or another thread changed blocks. */
    public void changedAll() {
        stale = true;
    }

    @Override
    public int at(int x, int y, int z) {
        if (level.isOutsideBuildHeight(y)) {
            return y < level.getMinY() ? SOLID : 0;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) {
            return AWAY;
        }
        LevelChunkSection section = chunk.getSection(level.getSectionIndex(y));
        return section.hasOnlyAir() ? 0 : SmoothRules.bits(section.getBlockState(x & 15, y & 15, z & 15));
    }

    @Override
    public void read(SurfaceSection to, int sx, int sy, int sz) {
        to.clear();
        for (int cx = -1; cx <= 1; cx++) {
            for (int cz = -1; cz <= 1; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(sx + cx, sz + cz);
                for (int cy = -1; cy <= 1; cy++) {
                    int minY = level.getMinY() >> 4, y = sy + cy, bits = 0;
                    LevelChunkSection section = null;
                    if (y < minY) {
                        bits = SOLID;
                    } else if (y >= minY + level.getSectionsCount()) {
                        continue;
                    } else if (chunk == null) {
                        bits = AWAY;
                    } else {
                        section = chunk.getSection(y - minY);
                        if (section.hasOnlyAir()) {
                            continue;
                        }
                    }
                    copy(to, section == null ? null : section.getStates(), bits, cx << 4, cy << 4, cz << 4);
                }
            }
        }
    }

    /**
     * Copies the part of a section that lies within the reach of the middle one.
     *
     * @param states its blocks; null if all are {@code bits}
     * @param ox     where it starts, from the middle section's lowest block: -16, 0 or 16, as oy and oz
     */
    public static void copy(SurfaceSection to, @Nullable PalettedContainerRO<BlockState> states, int bits, int ox, int oy, int oz) {
        copy(to, states, bits, ox, oy, oz, false);
    }

    /** @param leaves for the surface of leaves: they and all full blocks are its inside, and nothing holds it to the grid */
    public static void copy(SurfaceSection to, @Nullable PalettedContainerRO<BlockState> states, int bits, int ox, int oy, int oz, boolean leaves) {
        int e = SurfaceSection.EDGE;
        int x0 = Math.max(ox, -e), x1 = Math.min(ox + 16, 16 + e), y0 = Math.max(oy, -e), y1 = Math.min(oy + 16, 16 + e);
        int z0 = Math.max(oz, -e), z1 = Math.min(oz + 16, 16 + e);
        BlockState last = null;
        for (int y = y0; y < y1; y++) {
            for (int z = z0; z < z1; z++) {
                for (int x = x0; x < x1; x++) {
                    if (states != null) {
                        BlockState s = states.get(x & 15, y & 15, z & 15);
                        if (s != last) {
                            last = s;
                            bits = SmoothRules.bits(s);
                            if (leaves) {
                                bits = (bits & LEAF) != 0 ? SOLID | GROUND : bits & SOLID;
                            }
                        }
                    }
                    if (bits != 0) {
                        to.put(x, y, z, bits);
                    }
                }
            }
        }
    }

    /** A block was replaced: asked for every change in a loaded chunk, so quick to say no. */
    public static void changed(Level level, int x, int y, int z, BlockState old, BlockState now) {
        if (SmoothTerrain.mode() == SmoothTerrain.Mode.OFF) {
            return;
        }
        int other = SmoothRules.bits(old) ^ SmoothRules.bits(now);
        if (other == 0) {
            return;
        }
        SurfaceStore store = ((SmoothLevel) level).terrainDiffusion$surface();
        if (store != null) {
            if ((other & ~(7 * SNOW)) == 0) {
                store.changedSnow(x, y, z, SmoothRules.bits(now));
            } else {
                store.changed(x, y, z);
            }
        } else {
            ((SmoothLevel) level).terrainDiffusion$cells().changedAll();
        }
        SmoothTerrain.tell(level, x, y, z);
    }

    /** A chunk came or went. */
    public static void changedChunk(Level level, int x, int z) {
        SurfaceStore store = ((SmoothLevel) level).terrainDiffusion$surface();
        if (store != null) {
            store.changedChunk(x, z);
        } else {
            ((SmoothLevel) level).terrainDiffusion$cells().changedAll();
        }
    }
}
