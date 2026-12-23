package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.LightInGoes;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Many blocks changed at once in air that is kilometres high: the game first writes down every block that goes dark, then works
 * through the list, which took 600 MB for 6,400 places at 11 km and held the window for 100 seconds. In tall worlds the list is
 * worked through whenever it has grown long, and the window leaves what it cannot do within a few milliseconds for its next
 * picture: both are the same to the engine as if the blocks had been changed in several goes.
 * Chunks past the end of the range, where blocks have no numbers, stay without light instead of stopping it everywhere.
 */
@Mixin(LightEngine.class)
public abstract class LightQueueTallMixin {
    @Shadow
    @Final
    private LongArrayFIFOQueue decreaseQueue;
    @Shadow
    @Final
    private LongArrayFIFOQueue increaseQueue;
    @Shadow
    @Final
    private LongOpenHashSet blockNodesToCheck;
    @Shadow
    @Final
    protected LightChunkGetter chunkSource;
    /** The places of this go, or none when the game's own order is kept. */
    @Unique
    private LightInGoes td$go;
    @Unique
    private long td$began;

    @Shadow
    private int propagateDecreases() {
        throw new AssertionError();
    }

    @Shadow
    private int propagateIncreases() {
        throw new AssertionError();
    }

    @WrapOperation(method = "runLightUpdates", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;iterator()Lit/unimi/dsi/fastutil/longs/LongIterator;"))
    private LongIterator td$inOrder(LongOpenHashSet changed, Operation<LongIterator> op) {
        td$go = null;
        if (!WidePos.on || changed.size() < 2) return op.call(changed);
        td$go = new LightInGoes(changed, chunkSource.getLevel() instanceof Level l && l.isClientSide(), td$began);
        td$began = System.nanoTime();
        return td$go;
    }

    @Inject(method = {"enqueueIncrease", "enqueueDecrease"}, at = @At("HEAD"), cancellable = true)
    private void td$nowhere(long pos, long entry, CallbackInfo ci) {
        if (WidePos.on && pos == WidePos.NOWHERE) ci.cancel();
    }

    @WrapOperation(method = "runLightUpdates", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LightEngine;checkNode(J)V"))
    private void td$between(LightEngine<?, ?> light, long node, Operation<Void> op) {
        if (!WidePos.on || node != WidePos.NOWHERE) op.call(light, node);
        if (td$go == null || decreaseQueue.size() + increaseQueue.size() < td$go.mostWaiting) return;
        propagateDecreases();
        propagateIncreases();
    }

    @WrapOperation(method = "runLightUpdates", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;clear()V"))
    private void td$rest(LongOpenHashSet changed, Operation<Void> op) {
        op.call(changed);
        if (td$go != null) td$go.rest(changed);
        td$go = null;
    }

    /** Sections that lost their last block give up their light only when every place is done: before, their neighbours could not learn from them. */
    @WrapWithCondition(method = "runLightUpdates", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LayerLightSectionStorage;markNewInconsistencies(Lnet/minecraft/world/level/lighting/LightEngine;)V"))
    private boolean td$atTheEnd(LayerLightSectionStorage<?> light, LightEngine<?, ?> engine) {
        return !WidePos.on || blockNodesToCheck.isEmpty();
    }
}
