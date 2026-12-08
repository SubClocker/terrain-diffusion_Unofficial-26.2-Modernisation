package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.core.SunState;
import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import net.minecraft.core.BlockPos;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DaylightDetectorBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Climate sun (WP2 S0): a daylight sensor weighs its sky light by the cosine of the local sun's zenith angle (the
 * irradiance law), not by vanilla's east-west sun angle: vanilla's formula reads the angle as degrees from noon, so the
 * zenith angle is passed (morning as 360 − z).
 */
@Mixin(DaylightDetectorBlock.class)
public abstract class DaylightDetectorSunMixin {
    @Redirect(method = "updateSignalStrength", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/attribute/EnvironmentAttributeSystem;getValue(Lnet/minecraft/world/attribute/EnvironmentAttribute;Lnet/minecraft/core/BlockPos;)Ljava/lang/Object;"))
    private static Object terrainDiffusion$zenith(EnvironmentAttributeSystem system, EnvironmentAttribute<?> attribute,
                                                  BlockPos pos, net.minecraft.world.level.block.state.BlockState state,
                                                  Level level, BlockPos pos2) {
        if (!LocalSun.active(level)) return system.getValue(attribute, pos);
        SunState s = LocalSun.sunAt(level, level.getOverworldClockTime(), pos.getX() + 0.5, pos.getZ() + 0.5);
        double z = 90.0 - s.altitudeDeg();
        boolean morning = s.dirX() > 0;   // east of the meridian
        return (float) (morning ? 360.0 - z : z);
    }
}
