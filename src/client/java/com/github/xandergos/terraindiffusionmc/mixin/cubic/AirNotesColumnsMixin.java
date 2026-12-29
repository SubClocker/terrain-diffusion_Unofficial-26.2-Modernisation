package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.AirNotes;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** What came and what went since the last picture, one note a column in a tall world. */
@Mixin(targets = "net.minecraft.client.multiplayer.ClientChunkCache$Storage")
public abstract class AirNotesColumnsMixin {
    @Shadow
    @Final
    private LongOpenHashSet[] addedEmptySections;
    @Shadow
    @Final
    private LongOpenHashSet[] removedEmptySections;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void td$notes(CallbackInfo ci) {
        if (!WidePos.on) return;
        for (LongOpenHashSet[] s : new LongOpenHashSet[][]{addedEmptySections, removedEmptySections}) for (int i = 0; i < s.length; i++) s[i] = new AirNotes();
    }
}
