package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.worldgen.SeaWater;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiomeMembership;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * At runtime the sea never freezes (all worlds: it changes no generated chunk). Applies to a {@link ServerLevel}
 * only, so worldgen (a {@code WorldGenRegion}) is untouched; both legacy freezing ({@code tickPrecipitation}) and the
 * physical weather ({@code WorldHooks.column}, which passes the ServerLevel) call this method. Ice shelves keep their
 * ice; lakes, ponds and rivers freeze as before. The tile is only peeked (never generated from the tick thread).
 */
@Mixin(Biome.class)
public class SeaNoFreezeMixin {
    @Inject(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z",
            at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$seaNeverFreezes(LevelReader level, BlockPos pos, boolean checkNeighbors,
                                                  CallbackInfoReturnable<Boolean> cir) {
        if (!(level instanceof ServerLevel)) return;
        if (!TDBiomeMembership.contains((Biome) (Object) this)) return;
        if (SeaWater.isSeaSurface(level, pos, false)) cir.setReturnValue(false);
    }
}
