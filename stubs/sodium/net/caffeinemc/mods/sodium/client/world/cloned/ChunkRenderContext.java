// Compile-time stand-in: only the names that mixin.sodium uses. Not packaged; Sodium supplies the real class.
package net.caffeinemc.mods.sodium.client.world.cloned;

import net.minecraft.core.SectionPos;

public class ChunkRenderContext {
    public SectionPos getOrigin() {
        throw new AssertionError();
    }

    public ClonedChunkSection[] getSections() {
        throw new AssertionError();
    }
}
