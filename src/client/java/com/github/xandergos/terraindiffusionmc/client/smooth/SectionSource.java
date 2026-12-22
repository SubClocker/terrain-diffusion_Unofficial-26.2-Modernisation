package com.github.xandergos.terraindiffusionmc.client.smooth;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import org.jspecify.annotations.Nullable;

/**
 * The copy of the world that a chunk section is built from, with the sections around it. Added to the
 * game's own and to Sodium's by mixins: the latter answers for two blocks around the section only,
 * and the smooth ground looks at three.
 */
public interface SectionSource {
    /** Changes whenever the copy is filled anew. */
    int terrainDiffusion$filled();

    /** The section being built, in sections. */
    int terrainDiffusion$sectionX();

    int terrainDiffusion$sectionY();

    int terrainDiffusion$sectionZ();

    /** The blocks of the section (dx, dy, dz) from the one being built, each -1 to 1; null if it is all air. */
    @Nullable PalettedContainerRO<BlockState> terrainDiffusion$states(int dx, int dy, int dz);
}
