package com.github.xandergos.terraindiffusionmc.mixin.client;

import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import net.minecraft.client.color.block.BlockTintCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ColorResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Vanilla's per-resolver block colour caches, to drop one chunk's colours when its blended colours change. */
@Mixin(ClientLevel.class)
public interface ClientLevelTintAccessor {
    @Accessor("tintCaches")
    Object2ObjectArrayMap<ColorResolver, BlockTintCache> terrainDiffusion$tintCaches();
}
