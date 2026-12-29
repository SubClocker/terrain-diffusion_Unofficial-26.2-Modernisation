package cubicproof.rock;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;

/** The true content of a section of rock, put in place of the stand-in. */
final class MadeRock extends LevelChunkSection {
    /** Nobody changed anything here yet. Then it is dark and closed, and the light engine need not know of it. */
    boolean untouched = true;

    MadeRock(PalettedContainer<BlockState> blocks, PalettedContainerRO<Holder<Biome>> biomes) {
        super(blocks, biomes);
    }
}
