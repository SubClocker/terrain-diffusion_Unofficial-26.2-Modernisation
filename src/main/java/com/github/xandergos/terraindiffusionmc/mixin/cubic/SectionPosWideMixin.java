package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(SectionPos.class)
public abstract class SectionPosWideMixin {
    /** @author terrain-diffusion-mc @reason takes a wide position apart once instead of three times */
    @Overwrite
    public static long blockToSection(long key) {
        if (WidePos.on) return WidePos.section(key);
        return SectionPos.asLong(BlockPos.getX(key) >> 4, BlockPos.getY(key) >> 4, BlockPos.getZ(key) >> 4);
    }
}
