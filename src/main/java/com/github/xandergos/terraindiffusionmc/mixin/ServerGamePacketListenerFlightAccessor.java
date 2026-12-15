package com.github.xandergos.terraindiffusionmc.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Planet worlds: a wrap over an edge restarts the "floating too long" count (the client may hold the player still). */
@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerGamePacketListenerFlightAccessor {
    @Accessor("aboveGroundTickCount")
    void terrainDiffusion$setAboveGroundTickCount(int ticks);

    @Accessor("aboveGroundVehicleTickCount")
    void terrainDiffusion$setAboveGroundVehicleTickCount(int ticks);
}
