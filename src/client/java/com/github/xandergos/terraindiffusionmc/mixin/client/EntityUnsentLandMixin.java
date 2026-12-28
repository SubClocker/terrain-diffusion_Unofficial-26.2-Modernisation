package com.github.xandergos.terraindiffusionmc.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Where the player's own game has no land yet, as after a teleport to a place where nobody has been, it takes the land for a
 * hole and lets him fall at full speed for as long as the land is being made. The server believes none of it and puts him back
 * ({@link com.github.xandergos.terraindiffusionmc.world.PlayerWaits}), but what he sees is a fall out of the world. So he, or
 * what he rides, stays where he is until the land under him has come. Who flies or glides is not held.
 */
@Mixin(Entity.class)
public abstract class EntityUnsentLandMixin {
    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$staysWhereHeIs(MoverType by, Vec3 way, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        LocalPlayer me = Minecraft.getInstance().player;
        if (me == null || !(self.level() instanceof ClientLevel level) || me.getRootVehicle() != self || self.noPhysics || me.getAbilities().flying || me.isFallFlying()) return;
        // (hasChunk says yes to everything in this level)
        if (level.getChunkSource().getChunk(self.getBlockX() >> 4, self.getBlockZ() >> 4, ChunkStatus.FULL, false) != null) return;
        if (level.dimensionTypeRegistration().unwrapKey().filter(k -> "terrain-diffusion-mc".equals(k.identifier().getNamespace())).isEmpty()) return;
        self.setDeltaMovement(Vec3.ZERO);
        ci.cancel();
    }
}
