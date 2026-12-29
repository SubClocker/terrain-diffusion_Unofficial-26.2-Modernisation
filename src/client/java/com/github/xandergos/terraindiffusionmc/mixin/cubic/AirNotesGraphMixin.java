package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.AirNotes;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The list of empty sections is kept in the way in which the columns of this world report them: see {@link AirNotes}. */
@Mixin(SectionOcclusionGraph.class)
public abstract class AirNotesGraphMixin {
    @Shadow
    @Final
    @Mutable
    private LongOpenHashSet emptySections;

    @Inject(method = "updateEmptySections", at = @At("HEAD"))
    private void td$notes(LongOpenHashSet added, LongOpenHashSet removed, CallbackInfo ci) {
        if (added instanceof AirNotes == emptySections instanceof AirNotes) return;
        LongOpenHashSet s = added instanceof AirNotes ? new AirNotes() : new LongOpenHashSet();
        s.addAll(emptySections);
        emptySections = s;
    }
}
