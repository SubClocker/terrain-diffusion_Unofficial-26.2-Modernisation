package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.BuriedRock;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;

/**
 * Many blocks changed at once, each with kilometres of open sky below it: the game first writes down every block that goes dark
 * and only then works through the list, which took 600 MB for 6,400 places at 11 km. In tall worlds it is worked through
 * whenever it has grown long, as if the blocks had been changed in several goes, and neighbours come one after the other.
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
    private int propagateDecreases() {
        throw new AssertionError();
    }

    @Shadow
    private int propagateIncreases() {
        throw new AssertionError();
    }

    @WrapOperation(method = "runLightUpdates", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;iterator()Lit/unimi/dsi/fastutil/longs/LongIterator;"))
    private LongIterator td$sideBySide(LongOpenHashSet changed, Operation<LongIterator> op) {
        if (!WidePos.on || changed.size() < 256) return op.call(changed);
        long[] a = changed.toLongArray();
        Arrays.sort(a);
        return LongArrayList.wrap(a).iterator();
    }

    @Inject(method = {"enqueueIncrease", "enqueueDecrease"}, at = @At("HEAD"), cancellable = true)
    private void td$nowhere(long pos, long entry, CallbackInfo ci) {
        if (WidePos.on && pos == WidePos.NOWHERE) ci.cancel();
    }

    @WrapOperation(method = "runLightUpdates", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LightEngine;checkNode(J)V"))
    private void td$between(LightEngine<?, ?> light, long node, Operation<Void> op) {
        if (!WidePos.on || node != WidePos.NOWHERE) op.call(light, node);
        if (!WidePos.on || decreaseQueue.size() + increaseQueue.size() < BuriedRock.mostWaiting) return;
        propagateDecreases();
        propagateIncreases();
    }
}
