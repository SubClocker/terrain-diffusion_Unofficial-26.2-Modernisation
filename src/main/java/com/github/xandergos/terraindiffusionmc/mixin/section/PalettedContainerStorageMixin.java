package com.github.xandergos.terraindiffusionmc.mixin.section;

import com.github.xandergos.terraindiffusionmc.world.SharedContents;
import net.minecraft.core.Holder;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;

/**
 * Sections of one block (all air, all stone) share what says so. (Only memory: optional.)
 *
 * <p>A world of 224 sections is mostly made of these. Such a container holds a palette of one value and a storage that
 * is nothing but its length. The game never changes them once the value is known: the first other block makes the
 * container take new contents ({@code onResize}), and the old ones are only read; copies of a container already share
 * them. So all containers of one value can hold the same contents, 80 bytes less for each. The one thing that writes
 * into contents that are there is {@code read}, for a container that is sent over the network: it gets contents of its
 * own first. If anything else ever writes into shared ones, {@link SingleValuePaletteMixin} stops it with an error.
 */
@Mixin(PalettedContainer.class)
public abstract class PalettedContainerStorageMixin<T> {
    @Shadow
    @Final
    private Strategy<T> strategy;

    @Unique
    private static final ZeroBitStorage terrainDiffusion$BLOCKS = new ZeroBitStorage(4096);
    @Unique
    private static final ZeroBitStorage terrainDiffusion$BIOMES = new ZeroBitStorage(64);
    // the class of the contents is private to the game's class, whose own rights this code has
    @Unique
    private static final VarHandle terrainDiffusion$DATA;
    @Unique
    private static final MethodHandle terrainDiffusion$NEW_DATA;
    @Unique
    private static final MethodHandle terrainDiffusion$PALETTE;

    static {
        try {
            Class<?> data = Class.forName("net.minecraft.world.level.chunk.PalettedContainer$Data", false, PalettedContainer.class.getClassLoader());
            MethodHandles.Lookup own = MethodHandles.lookup();
            terrainDiffusion$DATA = own.findVarHandle(PalettedContainer.class, "data", data);
            terrainDiffusion$NEW_DATA = own.findVirtual(PalettedContainer.class, "createOrReuseData", MethodType.methodType(data, data, int.class))
                    .asType(MethodType.methodType(Object.class, PalettedContainer.class, Object.class, int.class));
            terrainDiffusion$PALETTE = own.findVirtual(data, "palette", MethodType.methodType(Palette.class))
                    .asType(MethodType.methodType(Palette.class, Object.class));
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @Redirect(method = {"createOrReuseData", "unpack"},
            at = @At(value = "NEW", target = "net/minecraft/util/ZeroBitStorage"), require = 0)
    private static ZeroBitStorage terrainDiffusion$oneStorage(int size) {
        return size == 4096 ? terrainDiffusion$BLOCKS : size == 64 ? terrainDiffusion$BIOMES : new ZeroBitStorage(size);
    }

    @Inject(method = "<init>*", at = @At("RETURN"))
    private void terrainDiffusion$made(CallbackInfo ci) {
        terrainDiffusion$share();
    }

    @Inject(method = "read", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/PalettedContainer;release()V", ordinal = 0))
    private void terrainDiffusion$afterRead(CallbackInfo ci) {
        terrainDiffusion$share();
    }

    /** Whether the container holds one block or one biome throughout, and nothing else that some mod may put into one. */
    @Unique
    private boolean terrainDiffusion$single(PalettedContainer<?> self) {
        if (self.bitsPerEntry() != 0) return false;
        Object value = self.get(0, 0, 0);
        int n = strategy.entryCount();
        return n == 4096 && value instanceof BlockState || n == 64 && value instanceof Holder.Reference;
    }

    /** Takes the contents that containers of the same single value hold already. */
    @Unique
    private void terrainDiffusion$share() {
        PalettedContainer<?> self = (PalettedContainer<?>) (Object) this;
        if (!terrainDiffusion$single(self)) return;
        try {
            Object mine = (Object) terrainDiffusion$DATA.getVolatile(self);
            Object theirs = SharedContents.of(self.get(0, 0, 0), mine, (Palette<?>) terrainDiffusion$PALETTE.invokeExact(mine));
            if (theirs != mine) terrainDiffusion$DATA.setVolatile(self, theirs);
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    /** Contents from the network are written into those that are there: they must be the container's own. */
    @Inject(method = "read", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/PalettedContainer;acquire()V", shift = At.Shift.AFTER))
    @SuppressWarnings("unchecked")
    private void terrainDiffusion$beforeRead(CallbackInfo ci) {
        PalettedContainer<T> self = (PalettedContainer<T>) (Object) this;
        if (!terrainDiffusion$single(self)) return;
        try {
            Object own = (Object) terrainDiffusion$NEW_DATA.invokeExact((PalettedContainer<?>) self, (Object) null, 0);
            ((Palette<T>) terrainDiffusion$PALETTE.invokeExact(own)).idFor(self.get(0, 0, 0), self);
            terrainDiffusion$DATA.setVolatile(self, own);
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
