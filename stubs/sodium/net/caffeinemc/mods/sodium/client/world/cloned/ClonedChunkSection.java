// Compile-time stand-in: only the names that mixin.sodium uses. Not packaged; Sodium supplies the real class.
package net.caffeinemc.mods.sodium.client.world.cloned;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerRO;

public class ClonedChunkSection {
    public PalettedContainerRO<BlockState> getBlockData() {
        throw new AssertionError();
    }
}
