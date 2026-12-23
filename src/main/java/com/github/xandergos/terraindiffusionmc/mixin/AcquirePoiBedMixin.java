package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.AcquirePoi;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.function.Predicate;

/**
 * A villager who looks for a bed asks for the block of the five nearest: is somebody in it? Beds are known before the
 * chunk they are in is finished, and then the whole server waited there for that chunk. Such a bed is not among the five
 * now, without the bed being put off for later tries: the villager finds it at his next look round once the chunk is there.
 */
@Mixin(AcquirePoi.class)
public class AcquirePoiBedMixin {
    @ModifyArg(method = "lambda$create$3", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/village/poi/PoiManager;findAllClosestFirstWithType(Ljava/util/function/Predicate;Ljava/util/function/Predicate;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/entity/ai/village/poi/PoiManager$Occupancy;)Ljava/util/stream/Stream;"), index = 1)
    private static Predicate<BlockPos> terrainDiffusionMc$finished(Predicate<BlockPos> asked, @Local(argsOnly = true) ServerLevel level, @Local(argsOnly = true, ordinal = 0) Predicate<Holder<PoiType>> type) {
        // (places of work and meeting points are taken without a look at their block)
        if (!type.test(level.registryAccess().lookupOrThrow(Registries.POINT_OF_INTEREST_TYPE).getOrThrow(PoiTypes.HOME))) return asked;
        return pos -> Loaded.at(level, pos) && asked.test(pos);
    }
}
