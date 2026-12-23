package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;

/**
 * The game saves a section's height in one byte, which wraps outside y -2,048 to 2,047. Tall worlds save it whole. And they leave
 * out what the game puts back by itself: air without light in the default biome.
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
        if (o instanceof SerializableChunkData.SectionData d && d.chunkSection() instanceof SharedSection h && h.isDefault() && d.blockLight() == null && d.skyLight() == null) return true;
        return op.call(list, o);
    }
}
