package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.world.level.chunk.BulkSectionAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BulkSectionAccess.class)
public interface BulkSections {
    @Accessor("acquiredSections")
    Long2ObjectMap<LevelChunkSection> td$held();

    @Accessor("lastSection")
    void td$last(LevelChunkSection s);
}
