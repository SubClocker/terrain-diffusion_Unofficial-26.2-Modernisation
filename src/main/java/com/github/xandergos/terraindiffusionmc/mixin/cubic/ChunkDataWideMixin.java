package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.shorts.ShortList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.ShortTag;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * The game saves a section's height in one byte, which wraps outside y -2,048 to 2,047. Tall worlds save it whole. And they leave
 * out what comes back by itself: air without light in the default biome, and the inside of a run of equal sections.
 */
@Mixin(SerializableChunkData.class)
public abstract class ChunkDataWideMixin {
    @WrapOperation(method = "write", at = @At(value = "INVOKE", target = "Lnet/minecraft/nbt/CompoundTag;putByte(Ljava/lang/String;B)V"))
    private void td$writeY(CompoundTag tag, String name, byte y, Operation<Void> op, @Local SerializableChunkData.SectionData section) {
        if (WidePos.on) tag.putInt(name, section.y());
        else op.call(tag, name, y);
    }

    @ModifyVariable(method = "parse", index = 30, at = @At(value = "INVOKE_ASSIGN", target = "Lnet/minecraft/nbt/CompoundTag;getByteOr(Ljava/lang/String;B)B"))
    private static int td$readY(int y, @Local(index = 29) CompoundTag tag) {
        return WidePos.on ? tag.getIntOr("Y", 0) : y;
    }

    @WrapOperation(method = "copyOf", at = @At(value = "INVOKE", target = "Ljava/util/List;add(Ljava/lang/Object;)Z", ordinal = 0))
    private static boolean td$leaveOut(List<Object> list, Object o, Operation<Boolean> op) {
        return td$ofRun(list, o) || op.call(list, o);
    }

    @Unique
    @SuppressWarnings("unchecked")
    private static boolean td$ofRun(List<?> list, Object o) {
        return o instanceof SerializableChunkData.SectionData d && SharedSection.save((List<SerializableChunkData.SectionData>) list, d);
    }

    /** One list for each section, nearly always empty: 1,443 lists of their own for every column that waits to be written. */
    @Inject(method = "packOffsets", at = @At("HEAD"), cancellable = true)
    private static void td$oneEmpty(ShortList[] sections, CallbackInfoReturnable<ListTag> cir) {
        if (sections.length <= SharedSection.GAME_MOST) return;
        ListTag all = new ListTag(), none = new ListTag();
        for (ShortList s : sections) {
            ListTag l = s == null || s.isEmpty() ? none : new ListTag();
            if (l != none) for (int i = 0; i < s.size(); i++) l.add(ShortTag.valueOf(s.getShort(i)));
            all.add(l);
        }
        cir.setReturnValue(all);
    }
}
