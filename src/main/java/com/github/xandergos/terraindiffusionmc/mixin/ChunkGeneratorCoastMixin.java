package com.github.xandergos.terraindiffusionmc.mixin;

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

/** Coast version 1: shore plants and drift by zone ({@link CoastDecorator}) after a chunk's own features. */
@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorCoastMixin {
    @Inject(method = "applyBiomeDecoration", at = @At("TAIL"))
    private void terrainDiffusionMc$shore(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        if (!WorldCoast.beaches() || !SeaLevelShift.isOurs((ChunkGenerator) (Object) this)) return;
        ChunkPos cp = chunk.getPos();
        CoastDecorator.decorate(level, (ChunkGenerator) (Object) this, cp.getMinBlockX(), cp.getMinBlockZ());
    }
}
