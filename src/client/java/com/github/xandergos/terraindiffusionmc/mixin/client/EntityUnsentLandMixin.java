package com.github.xandergos.terraindiffusionmc.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Where the player's own game has no land yet, as after a teleport to a place where nobody has been, it takes the land for a
 * hole and lets him fall at full speed for as long as the land is being made. The server believes none of it and puts him back
 * ({@link com.github.xandergos.terraindiffusionmc.world.PlayerWaits}), but what he sees is a fall out of the world. So he, or
 * what he rides, stays where he is until the land under him has come, and then begins from rest.
 *
 * <p>The edge of the land that has come is a wall to him: he can walk along it and back, and falls beside it as anywhere
 * else; only who glides stays in the air there. Who flies by himself is not held.
 */
@Mixin(Entity.class)
public abstract class EntityUnsentLandMixin {
    @ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true)
    private Vec3 terrainDiffusionMc$notWhereNoLandIs(Vec3 way) {
        Entity self = (Entity) (Object) this;
        if (!(self.level() instanceof ClientLevel level)) return way;
        LocalPlayer me = Minecraft.getInstance().player;
        if (me == null || me.getRootVehicle() != self || self.noPhysics || me.getAbilities().flying) return way;
        if (terrainDiffusionMc$landAt(level, self.getX() + way.x, self.getZ() + way.z)) return way;
        if (level.dimensionTypeRegistration().unwrapKey().filter(k -> "terrain-diffusion-mc".equals(k.identifier().getNamespace())).isEmpty()) return way;
        boolean beside = !me.isFallFlying() && terrainDiffusionMc$landAt(level, self.getX(), self.getZ());
        self.setDeltaMovement(beside ? new Vec3(0, self.getDeltaMovement().y, 0) : Vec3.ZERO);
        return beside ? new Vec3(0, way.y, 0) : Vec3.ZERO;
    }

    /** (hasChunk says yes to everything in this level) */
    @Unique
    private static boolean terrainDiffusionMc$landAt(ClientLevel level, double x, double z) {
        return level.getChunkSource().getChunk(Mth.floor(x) >> 4, Mth.floor(z) >> 4, ChunkStatus.FULL, false) != null;
    }
}
