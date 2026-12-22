package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldStructures;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.MonsterRoomFeature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** No rooms with a monster spawner in the caves of a world with {@link WorldStructures#REALISTIC} structures. */
@Mixin(MonsterRoomFeature.class)
public class MonsterRoomFeatureMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$noMonsterRooms(FeaturePlaceContext<NoneFeatureConfiguration> context,
                                                   CallbackInfoReturnable<Boolean> cir) {
        if (!WorldStructures.monsterRooms() && SeaLevelShift.isOurs(context.chunkGenerator())) cir.setReturnValue(false);
    }
}
