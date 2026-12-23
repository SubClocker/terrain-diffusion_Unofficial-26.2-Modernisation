package com.github.xandergos.terraindiffusionmc.mixin.section;

import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Sections of one block share the storage that says so. (Only memory: optional.)
 *
 * <p>The storage of a container with a single value holds nothing but its length, 4096 for blocks and 64 for biomes, and
 * nothing in it can ever change: the game itself hands the same one to the copies of a section. So one of each length is
 * enough for the world, 16 bytes less for each container.
 */
@Mixin(PalettedContainer.class)
public abstract class PalettedContainerStorageMixin {
    @Unique
    private static final ZeroBitStorage terrainDiffusion$BLOCKS = new ZeroBitStorage(4096);
    @Unique
    private static final ZeroBitStorage terrainDiffusion$BIOMES = new ZeroBitStorage(64);

    @Redirect(method = {"createOrReuseData", "unpack"},
            at = @At(value = "NEW", target = "net/minecraft/util/ZeroBitStorage"), require = 0)
    private static ZeroBitStorage terrainDiffusion$shared(int size) {
        return size == 4096 ? terrainDiffusion$BLOCKS : size == 64 ? terrainDiffusion$BIOMES : new ZeroBitStorage(size);
    }
}
