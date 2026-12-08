package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.weather.PrecipSlant;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.WaterDropParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A rain splash made under slanted rain (#67) is pushed a little downwind. */
@Mixin(WaterDropParticle.class)
public abstract class WaterDropParticleWindMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void td$kick(ClientLevel level, double x, double y, double z, TextureAtlasSprite sprite, CallbackInfo ci) {
        if (!PrecipSlant.splashKick || ((Object) this).getClass() != WaterDropParticle.class) return;
        ParticleAccessor p = (ParticleAccessor) this;
        p.td$setXd(p.td$xd() + PrecipSlant.splashKick(true));
        p.td$setZd(p.td$zd() + PrecipSlant.splashKick(false));
    }
}
