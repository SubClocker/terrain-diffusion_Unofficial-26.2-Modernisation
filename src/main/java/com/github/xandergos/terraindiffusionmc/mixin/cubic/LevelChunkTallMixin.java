package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** What a client receives for a shared section is read beside it, and shared again if it is of one kind. */
@Mixin(LevelChunk.class)
public abstract class LevelChunkTallMixin {
    @WrapOperation(method = "replaceWithPacketData", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;read(Lnet/minecraft/network/FriendlyByteBuf;)V"))
    private void td$read(LevelChunkSection s, FriendlyByteBuf buf, Operation<Void> op, @Share("i") LocalIntRef i, @Share("spare") LocalRef<LevelChunkSection> spare) {
        td$beside(s, buf, op, i, spare);
    }

    @WrapOperation(method = "replaceBiomes", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;readBiomes(Lnet/minecraft/network/FriendlyByteBuf;)V"))
    private void td$readBiomes(LevelChunkSection s, FriendlyByteBuf buf, Operation<Void> op, @Share("i") LocalIntRef i) {
        td$beside(s, buf, op, i, null);
    }

    private void td$beside(LevelChunkSection s, FriendlyByteBuf buf, Operation<Void> op, LocalIntRef i, LocalRef<LevelChunkSection> spare) {
        int k = i.get();
        i.set(k + 1);
        if (!(s instanceof SharedSection h)) {
            op.call(s, buf);
            return;
        }
        LevelChunkSection own = spare == null || spare.get() == null ? h.own() : spare.get();
        op.call(own, buf);
        LevelChunkSection[] column = ((LevelChunk) (Object) this).getSections();
        LevelChunkSection now = h.shared(own, k > 0 ? column[k - 1] : null);
        if (spare != null) spare.set(now == own ? null : own); // not used in the column: good for the next one
        SharedSection.put(column, k, now);
    }
}
