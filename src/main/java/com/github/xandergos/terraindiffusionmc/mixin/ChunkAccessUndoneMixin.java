package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.LeftUndone;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** The mark of a chunk that is not saved: see {@link LeftUndone}. */
@Mixin(ChunkAccess.class)
public class ChunkAccessUndoneMixin implements LeftUndone.Mark {
    @Unique
    private volatile boolean terrainDiffusionMc$undone;

    @Override
    public boolean terrainDiffusionMc$undone() {
        return this.terrainDiffusionMc$undone;
    }

    @Override
    public void terrainDiffusionMc$undone(boolean undone) {
        this.terrainDiffusionMc$undone = undone;
    }
}
