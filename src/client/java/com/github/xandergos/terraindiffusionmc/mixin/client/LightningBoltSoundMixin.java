package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.storm.LightningClient;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Under the regional weather a bolt's thunder (heard at once, everywhere, at volume 10000) and its impact are not played
 * by the bolt: {@code ThunderSoundScheduler} plays the flash's thunder when its sound arrives. Verified against 26.2:
 * {@code LightningBolt.tick()} calls {@code Level.playLocalSound(DDDLSoundEvent;LSoundSource;FFZ)V} twice on the client.
 * {@code require = 0}: should the calls move, vanilla's thunder simply plays as well.
 */
@Mixin(LightningBolt.class)
public abstract class LightningBoltSoundMixin {
    @Redirect(method = "tick", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V"))
    private void terrainDiffusion$delayedThunder(Level level, double x, double y, double z, SoundEvent sound, SoundSource source,
                                                 float volume, float pitch, boolean distanceDelay) {
        if (level.isClientSide() && LightningClient.mutesVanillaThunder()) return;
        level.playLocalSound(x, y, z, sound, source, volume, pitch, distanceDelay);
    }
}
