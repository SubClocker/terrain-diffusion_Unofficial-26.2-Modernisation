package com.github.xandergos.terraindiffusionmc.mixin.sodium;

import com.github.xandergos.terraindiffusionmc.client.cubic.SectionWindow;
import com.github.xandergos.terraindiffusionmc.client.cubic.SodiumWindow;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** In a tall world Sodium learns only of the sections round the camera ({@link SectionWindow}) instead of all from the floor to the top. */
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager", remap = false)
public abstract class SectionWindowMixin {
    @Shadow(remap = false) @Final private ClientLevel level;
    @Shadow(remap = false) @Final private int renderDistance;
    @Unique private SectionWindow td$window;
    @Unique private boolean td$asked;

    @Shadow(remap = false)
    public abstract void onSectionAdded(int x, int y, int z);

    @Shadow(remap = false)
    public abstract void onSectionRemoved(int x, int y, int z);

    @Unique
    private SectionWindow td$window() {
        if (!td$asked) {
            td$asked = true;
            td$window = SodiumWindow.start(level, renderDistance);
        }
        return td$window;
    }

    @Inject(method = "onChunkAdded", at = @At("HEAD"), cancellable = true, remap = false)
    private void td$added(int x, int z, CallbackInfo ci) {
        SectionWindow w = td$window();
        if (w == null) return;
        w.columnAdded(x, z, this::onSectionAdded);
        ci.cancel();
    }

    @Inject(method = "onChunkRemoved", at = @At("HEAD"), cancellable = true, remap = false)
    private void td$removed(int x, int z, CallbackInfo ci) {
        SectionWindow w = td$window();
        if (w == null) return;
        w.columnRemoved(x, z, this::onSectionRemoved);
        ci.cancel();
    }

    /** (before each picture, right after Sodium has taken in and given away columns; the player's camera, not the one passed: a shader pack's shadows may have another) */
    @Inject(method = "prepareFrame", at = @At("HEAD"), remap = false)
    private void td$follow(CallbackInfo ci) {
        if (td$window != null) td$window.follow(SodiumWindow.camera(), this::onSectionAdded, this::onSectionRemoved);
    }
}
