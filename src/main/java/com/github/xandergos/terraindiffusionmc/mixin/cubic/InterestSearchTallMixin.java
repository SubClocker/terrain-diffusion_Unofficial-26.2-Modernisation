package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.HeldSections;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.stream.IntStream;

/** A search for a bed or a bell asks every section of the height in each column around, 5 ms at 1,250 sections. Tall worlds ask only those that hold something. */
@Mixin(PoiManager.class)
public abstract class InterestSearchTallMixin {
    @WrapOperation(method = "getInChunk", at = @At(value = "INVOKE", target = "Ljava/util/stream/IntStream;rangeClosed(II)Ljava/util/stream/IntStream;"))
    private IntStream td$onlyHeld(int lowest, int highest, Operation<IntStream> all, @Local(argsOnly = true) ChunkPos column) {
        IntStream held = ((HeldSections) this).td$held(column);
        return held == null ? all.call(lowest, highest) : held;
    }
}
