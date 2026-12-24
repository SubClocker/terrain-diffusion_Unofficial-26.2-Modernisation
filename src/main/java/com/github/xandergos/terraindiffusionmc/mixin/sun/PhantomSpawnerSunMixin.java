package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Climate sun (WP2 S0): phantoms come only where the player's own sky is dark. The level-wide test lets the spawner run
 * when any player's sky is dark; the per-player sky test then also asks that player's local darkening.
 */
@Mixin(PhantomSpawner.class)
public abstract class PhantomSpawnerSunMixin {
    @Redirect(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getSkyDarken()I"))
    private int terrainDiffusion$darkestPlayer(ServerLevel level) {
        if (!LocalSun.active(level)) return level.getSkyDarken();
        int max = 0;
        for (ServerPlayer p : level.players()) max = Math.max(max, LocalSun.skyDarken(level, p.blockPosition()));
        return max;
    }

    @Redirect(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;canSeeSky(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean terrainDiffusion$skyAndDark(ServerLevel level, BlockPos pos) {
        // (they come up to ten blocks beside him, and the block there is asked for: land that is not finished would hold the server)
        if (!level.canSeeSky(pos) || !Loaded.landAround(level, pos, 10)) return false;
        return !LocalSun.active(level) || LocalSun.skyDarken(level, pos) >= 5;
    }
}
