package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.village.SettlementFeature;
import com.github.xandergos.terraindiffusionmc.world.LeftUndone;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldCoast;
import com.github.xandergos.terraindiffusionmc.worldgen.CoastDecorator;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Before a chunk's own features the plans of settlements; after them, in coast version 1, shore plants and drift by zone ({@link CoastDecorator}). */
@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorCoastMixin {
    /**
     * The plans of all that people built in reach of a chunk are made before its first feature, whichever chunk comes first: rocks,
     * pools and mounds ask them, and are placed before the settlements are drawn.
     */
    @Inject(method = "applyBiomeDecoration", at = @At("HEAD"))
    private void terrainDiffusionMc$plans(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        LeftUndone.begin(chunk);
        if (SeaLevelShift.isOurs((ChunkGenerator) (Object) this)) SettlementFeature.before(chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ());
    }

    @Inject(method = "applyBiomeDecoration", at = @At("RETURN"))
    private void terrainDiffusionMc$whole(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        if (SeaLevelShift.isOurs((ChunkGenerator) (Object) this)) SettlementFeature.after(chunk);
        LeftUndone.end(chunk);
    }

    @Inject(method = "applyBiomeDecoration", at = @At("TAIL"))
    private void terrainDiffusionMc$shore(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        if (!WorldCoast.beaches() || !SeaLevelShift.isOurs((ChunkGenerator) (Object) this)) return;
        ChunkPos cp = chunk.getPos();
        CoastDecorator.decorate(level, (ChunkGenerator) (Object) this, cp.getMinBlockX(), cp.getMinBlockZ());
    }
}
