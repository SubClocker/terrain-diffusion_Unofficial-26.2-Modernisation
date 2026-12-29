package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.minecraft.client.RotatingSectionStorage;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The client's grid of sections around the camera turns with it in x and z but holds every section of the world's height. In a tall
 * world it holds as many up and down as to the sides, and turns in y as well.
 */
@Mixin(RotatingSectionStorage.class)
public abstract class RotatingSectionStorageWideMixin {
    @Shadow @Final @Mutable private int minY;
    @Shadow @Final @Mutable private int maxY;
    @Shadow @Final private int sectionGridSizeY;
    @Shadow private SectionPos centerSectionPos;

    /** The world's lowest and highest section, when the grid holds fewer than all of them. */
    @Unique private int td$worldMin, td$worldMax;
    @Unique private boolean td$turnsInY;
    @Unique private static final ThreadLocal<int[]> TD$WORLD = new ThreadLocal<>();

    @ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true, ordinal = 2)
    private static int td$fewer(int maxY, int radius, int minY) {
        boolean fewer = WidePos.on && maxY - minY > 2 * radius;
        TD$WORLD.set(fewer ? new int[]{minY, maxY} : null);
        return fewer ? minY + 2 * radius : maxY;
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void td$remember(CallbackInfo ci) {
        int[] w = TD$WORLD.get();
        if (w == null) return;
        TD$WORLD.remove();
        td$turnsInY = true;
        td$worldMin = w[0];
        td$worldMax = w[1];
    }

    @Inject(method = "repositionCenter", at = @At("HEAD"))
    private void td$follow(SectionPos center, CallbackInfoReturnable<Boolean> cir) {
        if (!td$turnsInY || center.equals(centerSectionPos)) return;
        minY = Math.clamp(center.y() - sectionGridSizeY / 2, td$worldMin, td$worldMax - sectionGridSizeY + 1);
        maxY = minY + sectionGridSizeY - 1;
    }

    /** The section height that belongs to layer {@code layer} of the grid. */
    @ModifyVariable(method = "repositionCenter", at = @At("STORE"), index = 9)
    private int td$sectionOfLayer(int y) {
        return td$turnsInY ? minY + Math.floorMod(y - minY - minY, sectionGridSizeY) : y;
    }

    /** The layer of the grid that belongs to a section's height. */
    @ModifyVariable(method = "getValue(III)Lnet/minecraft/client/RotatingSectionStorage$Value;", at = @At("STORE"), index = 4)
    private int td$layerOfSection(int layer) {
        return td$turnsInY ? Math.floorMod(layer + minY, sectionGridSizeY) : layer;
    }
}
