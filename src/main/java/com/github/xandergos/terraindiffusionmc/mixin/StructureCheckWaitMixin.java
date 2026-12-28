package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.KnownSearch;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.Long2BooleanFunction;
import it.unimi.dsi.fastutil.longs.Long2BooleanMap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureCheck;
import net.minecraft.world.level.levelgen.structure.StructureCheckResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A search on known ground passes a place by that is neither stored nor answered before, and keeps no answer for it: see {@link KnownSearch}. */
@Mixin(StructureCheck.class)
public class StructureCheckWaitMixin {
    @WrapOperation(method = "checkStart", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/structure/StructureCheck;tryLoadFromStorage(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/levelgen/structure/Structure;ZJ)Lnet/minecraft/world/level/levelgen/structure/StructureCheckResult;"))
    private StructureCheckResult terrainDiffusionMc$onlyFilesThatAreThere(StructureCheck check, ChunkPos pos, Structure structure, boolean skipKnown, long key,
                                                                         Operation<StructureCheckResult> original) {
        return KnownSearch.neverStored(pos) ? null : original.call(check, pos, structure, skipKnown, key);   // (null: not stored)
    }

    @WrapOperation(method = "checkStart", at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/Long2BooleanMap;computeIfAbsent(JLit/unimi/dsi/fastutil/longs/Long2BooleanFunction;)Z"))
    private boolean terrainDiffusionMc$onlyKnown(Long2BooleanMap answers, long chunk, Long2BooleanFunction ask, Operation<Boolean> original) {
        if (answers.containsKey(chunk)) return original.call(answers, chunk, ask);
        return KnownSearch.ask(ChunkPos.getX(chunk), ChunkPos.getZ(chunk), () -> original.call(answers, chunk, ask));
    }
}
