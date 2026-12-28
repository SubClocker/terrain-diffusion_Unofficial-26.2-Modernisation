package com.github.xandergos.terraindiffusionmc.mixin.section;

import net.minecraft.util.ThreadingDetector;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * Chunk sections without a lock object of their own until one is needed. (Only memory: optional.)
 *
 * <p>Every section has two containers, and each comes with a detector that reports two threads using it at once: a
 * semaphore, a lock and their queues, 128 bytes. A world of 176 sections, nearly all of them empty air, spends more than
 * half the memory of its empty sections on these, 45 kB for every chunk. Here the field of the detector itself says
 * whether the container is in use, by one of two detectors that all containers share and that are never locked. Only when
 * a second thread comes does the container get a detector of its own, which then reports the two threads as always. Not
 * used where another mod sees to the locks: {@link SectionMixinPlugin}.
 */
@Mixin(PalettedContainer.class)
public abstract class PalettedContainerGuardMixin {
    @Shadow
    @Final
    @Mutable
    private ThreadingDetector threadingDetector;

    /** Stand for "not in use" and "in use by one thread". */
    @Unique
    private static final ThreadingDetector terrainDiffusion$FREE = new ThreadingDetector("PalettedContainer");
    @Unique
    private static final ThreadingDetector terrainDiffusion$IN_USE = new ThreadingDetector("PalettedContainer");
    @Unique
    private static final VarHandle terrainDiffusion$DETECTOR;

    static {
        try {
            terrainDiffusion$DETECTOR = MethodHandles.lookup()
                    .findVarHandle(PalettedContainer.class, "threadingDetector", ThreadingDetector.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @Redirect(method = "<init>*", at = @At(value = "NEW", target = "net/minecraft/util/ThreadingDetector"), require = 0)
    private static ThreadingDetector terrainDiffusion$noDetectorYet(String name) {
        return terrainDiffusion$FREE;
    }

    @Inject(method = "acquire", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$acquire(CallbackInfo ci) {
        ci.cancel();
        PalettedContainer<?> self = (PalettedContainer<?>) (Object) this;
        while (true) {
            ThreadingDetector now = (ThreadingDetector) terrainDiffusion$DETECTOR.getVolatile(self);
            if (now == terrainDiffusion$FREE) {
                if (terrainDiffusion$DETECTOR.compareAndSet(self, now, terrainDiffusion$IN_USE)) return;
            } else if (now == terrainDiffusion$IN_USE) {
                // a second thread: the game's detector takes over, locked for the first one
                ThreadingDetector real = new ThreadingDetector("PalettedContainer");
                real.checkAndLock();
                terrainDiffusion$DETECTOR.compareAndSet(self, now, real);
            } else {
                now.checkAndLock();
                return;
            }
        }
    }

    @Inject(method = "release", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$release(CallbackInfo ci) {
        ci.cancel();
        PalettedContainer<?> self = (PalettedContainer<?>) (Object) this;
        if (terrainDiffusion$DETECTOR.compareAndSet(self, terrainDiffusion$IN_USE, terrainDiffusion$FREE)) return;
        ThreadingDetector now = (ThreadingDetector) terrainDiffusion$DETECTOR.getVolatile(self);
        if (now != terrainDiffusion$FREE) now.checkAndUnlock();
    }
}
