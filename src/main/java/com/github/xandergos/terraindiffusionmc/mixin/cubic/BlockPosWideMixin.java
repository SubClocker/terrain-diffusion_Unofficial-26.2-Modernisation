package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/** All arithmetic on packed positions. Replaced whole, as an injection into code this hot would make an object at each call. */
@Mixin(BlockPos.class)
public abstract class BlockPosWideMixin {
    /** @author terrain-diffusion-mc @reason the wide packing; otherwise the game's: x 26, z 26, y 12 bits */
    @Overwrite
    public static long asLong(int x, int y, int z) {
        if (WidePos.on) return WidePos.pack(x, y, z);
        return (long) x << 38 | (z & 0x3FFFFFFL) << 12 | y & 0xFFFL;
    }

    /** @author terrain-diffusion-mc @reason the wide packing */
    @Overwrite
    public static int getX(long key) {
        return WidePos.on ? WidePos.x(key) : (int) (key >> 38);
    }

    /** @author terrain-diffusion-mc @reason the wide packing */
    @Overwrite
    public static int getY(long key) {
        return WidePos.on ? WidePos.y(key) : (int) (key << 52 >> 52);
    }

    /** @author terrain-diffusion-mc @reason the wide packing */
    @Overwrite
    public static int getZ(long key) {
        return WidePos.on ? WidePos.z(key) : (int) (key << 26 >> 38);
    }

    /** @author terrain-diffusion-mc @reason the wide packing */
    @Overwrite
    public static long offset(long key, Direction dir) {
        return offset(key, dir.getStepX(), dir.getStepY(), dir.getStepZ());
    }

    /** @author terrain-diffusion-mc @reason a step in the wide packing is an addition; a long way may end outside it */
    @Overwrite
    public static long offset(long key, int dx, int dy, int dz) {
        if (WidePos.on && Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 1) return WidePos.step(key, dx, dy, dz);
        return asLong(getX(key) + dx, getY(key) + dy, getZ(key) + dz);
    }
}
