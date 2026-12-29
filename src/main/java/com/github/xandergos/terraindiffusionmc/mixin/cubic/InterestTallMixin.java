package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.HeldSections;
import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Optional;
import java.util.stream.IntStream;

/**
 * Points of interest (beds, work places, portals): for each column it has ever seen the game keeps one entry for every section of the whole height, empty or not, and
 * never drops one. With 1,250 sections that is some 20 kB a column, 96 MB after 2,500 columns. Tall worlds keep only sections that hold something.
 */
@Mixin(SectionStorage.class)
public abstract class InterestTallMixin implements HeldSections {
    @Shadow
    @Final
    protected LevelHeightAccessor levelHeightAccessor;

    /** Column to the sections that hold something; an entry of the game's table is never dropped, so neither is one here. */
    @Unique
    private final Long2ObjectOpenHashMap<IntRBTreeSet> td$held = new Long2ObjectOpenHashMap<>();

    @Shadow
    protected abstract Optional<?> getOrLoad(long section);

    @Unique
    private boolean td$tall() {
        return levelHeightAccessor.getSectionsCount() > SharedSection.GAME_MOST;
    }

    @WrapOperation(method = "unpackChunk(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/chunk/storage/SectionStorage$PackedChunk;)V",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;put(JLjava/lang/Object;)Ljava/lang/Object;"))
    private Object td$onlyWhatIsThere(Long2ObjectMap<Object> all, long section, Object what, Operation<Object> put) {
        if (!td$tall()) return put.call(all, section, what);
        if (((Optional<?>) what).isEmpty()) return null;
        td$note(section);
        return put.call(all, section, what);
    }

    @WrapOperation(method = "getOrCreate", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;put(JLjava/lang/Object;)Ljava/lang/Object;"))
    private Object td$made(Long2ObjectMap<Object> all, long section, Object what, Operation<Object> put) {
        if (td$tall()) td$note(section);
        return put.call(all, section, what);
    }

    @Unique
    private void td$note(long section) {
        td$held.computeIfAbsent(ChunkPos.pack(SectionPos.x(section), SectionPos.z(section)), k -> new IntRBTreeSet()).add(SectionPos.y(section));
    }

    @Override
    public IntStream td$held(ChunkPos column) {
        if (!td$tall() || HeldSections.ASK_ALL.get()) return null;
        getOrLoad(SectionPos.asLong(column.x(), levelHeightAccessor.getMinSectionY(), column.z()));
        IntRBTreeSet held = td$held.get(column.pack());
        return held == null ? IntStream.empty() : IntStream.of(held.toIntArray());
    }

    /** The column has been read and nothing was written down for this section: it holds nothing. */
    @ModifyExpressionValue(method = "getOrLoad", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/storage/SectionStorage;get(J)Ljava/util/Optional;", ordinal = 1))
    private Optional<?> td$nothingThere(Optional<?> what) {
        return what == null && td$tall() ? Optional.empty() : what;
    }
}
