package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.EnumSet;
import java.util.Map;

/**
 * An unfinished chunk keeps on disk how high its bare land is. The game stores those heights only up to the caves and works
 * them out from the blocks when they are asked for again; by then the trees of decorated neighbours reach into the chunk, and
 * whatever goes by its bare land (a brook's bed, pebbles, plants) took their leaves for the ground: in a world left while land
 * was being made, the edge of such a chunk came out otherwise than in one that was not left. A finished chunk has no such
 * heights, so nothing more is stored of it; the game without this mod passes them by.
 */
@Mixin(SerializableChunkData.class)
public class UnfinishedChunkHeightsMixin {
    private static final EnumSet<Heightmap.Types> BARE = EnumSet.of(Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG);
    @Shadow
    @Final
    private Map<Heightmap.Types, long[]> heightmaps;

    /** Which heights are stored, of those the chunk has. */
    @ModifyExpressionValue(method = "copyOf", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/status/ChunkStatus;heightmapsAfter()Ljava/util/EnumSet;"))
    private static EnumSet<Heightmap.Types> terrainDiffusionMc$store(EnumSet<Heightmap.Types> stored, @Local(argsOnly = true) ServerLevel level) {
        return SeaLevelShift.isOurs(level.getChunkSource().getGenerator()) ? terrainDiffusionMc$with(stored, BARE) : stored;
    }

    /** Which are looked for in the file. */
    @ModifyExpressionValue(method = "lambda$parse$1", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/status/ChunkStatus;heightmapsAfter()Ljava/util/EnumSet;"))
    private static EnumSet<Heightmap.Types> terrainDiffusionMc$look(EnumSet<Heightmap.Types> stored) {
        return terrainDiffusionMc$with(stored, BARE);
    }

    /** Which the chunk gets back: a set that is not in the file is not worked out here. */
    @ModifyExpressionValue(method = "read", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/status/ChunkStatus;heightmapsAfter()Ljava/util/EnumSet;"))
    private EnumSet<Heightmap.Types> terrainDiffusionMc$giveBack(EnumSet<Heightmap.Types> stored) {
        EnumSet<Heightmap.Types> more = EnumSet.copyOf(BARE);
        more.retainAll(heightmaps.keySet());
        return terrainDiffusionMc$with(stored, more);
    }

    private static EnumSet<Heightmap.Types> terrainDiffusionMc$with(EnumSet<Heightmap.Types> stored, EnumSet<Heightmap.Types> more) {
        if (stored.containsAll(more)) return stored;
        EnumSet<Heightmap.Types> all = EnumSet.copyOf(stored);
        all.addAll(more);
        return all;
    }
}
