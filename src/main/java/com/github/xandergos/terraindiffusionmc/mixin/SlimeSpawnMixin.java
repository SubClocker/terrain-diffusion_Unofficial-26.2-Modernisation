package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.cubemob.Slime;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Slimes appear below height 40 in one chunk of ten, in any light, and on the surface of swamps between 50 and 70: absolute
 * heights for a sea at 63. With a lowered sea level (scales 7 and 8) all land lies below 40, so slimes hopped over meadows
 * and town squares in broad daylight, and none came to the swamps. The heights are read as if the sea lay at 63.
 */
@Mixin(Slime.class)
public class SlimeSpawnMixin {
    @Redirect(method = "checkSlimeSpawnRules", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;getY()I"))
    private static int terrainDiffusionMc$heightOverSea(BlockPos pos, EntityType<Slime> type, LevelAccessor level, EntitySpawnReason reason,
                                                       BlockPos at, RandomSource random) {
        return pos.getY() - (level instanceof ServerLevelAccessor server
                ? SeaLevelShift.forGenerator(server.getLevel().getChunkSource().getGenerator()) : 0);
    }
}
