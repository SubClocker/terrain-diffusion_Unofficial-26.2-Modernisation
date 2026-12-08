package com.github.xandergos.terraindiffusionmc.mixin.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A particle's motion for the wind (#67): falling leaves and rain splashes. */
@Mixin(Particle.class)
public interface ParticleAccessor {
    @Accessor("xd")
    double td$xd();

    @Accessor("xd")
    void td$setXd(double v);

    @Accessor("yd")
    double td$yd();

    @Accessor("yd")
    void td$setYd(double v);

    @Accessor("zd")
    double td$zd();

    @Accessor("zd")
    void td$setZd(double v);

    @Accessor("x")
    double td$x();

    @Accessor("y")
    double td$y();

    @Accessor("z")
    double td$z();

    @Accessor("onGround")
    boolean td$onGround();

    @Accessor("lifetime")
    int td$lifetime();

    @Accessor("level")
    ClientLevel td$level();

    @Accessor("gravity")
    float td$gravity();
}
