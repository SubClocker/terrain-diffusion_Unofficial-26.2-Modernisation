package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Optional;

/**
 * Points of interest (beds, work places, portals): for each column it has ever seen the game keeps one entry for every section of the whole height, empty or not, and
 * never drops one. With 1,250 sections that is some 20 kB a column, 96 MB after 2,500 columns. Tall worlds keep only sections that hold something.
 */
@Mixin(SectionStorage.class)
public abstract class InterestTallMixin {
    @Shadow
    @Final
    protected LevelHeightAccessor levelHeightAccessor;

    @Unique
    private boolean td$tall() {
        return levelHeightAccessor.getSectionsCount() > SharedSection.GAME_MOST;
    }

    @WrapOperation(method = "unpackChunk(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/chunk/storage/SectionStorage$PackedChunk;)V",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;put(JLjava/lang/Object;)Ljava/lang/Object;"))
    private Object td$onlyWhatIsThere(Long2ObjectMap<Object> all, long section, Object what, Operation<Object> put) {
        return ((Optional<?>) what).isEmpty() && td$tall() ? null : put.call(all, section, what);
    }

    /** The column has been read and nothing was written down for this section: it holds nothing. */
    @ModifyExpressionValue(method = "getOrLoad", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/storage/SectionStorage;get(J)Ljava/util/Optional;", ordinal = 1))
    private Optional<?> td$nothingThere(Optional<?> what) {
        return what == null && td$tall() ? Optional.empty() : what;
    }
}
