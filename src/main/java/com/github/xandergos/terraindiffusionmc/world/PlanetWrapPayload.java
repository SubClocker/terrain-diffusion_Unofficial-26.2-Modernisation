package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Sent to a player just before the server moves them (or what they ride) over an edge of a planet world
 * ({@link PlanetWrap}): {@code dx} blocks east (one circumference, either way) and, over a pole, mirrored in z. The
 * client holds the player and their vehicle still until the ground there has arrived, and moves its world-anchored
 * weather textures along.
 */
public record PlanetWrapPayload(double dx, boolean mirrored) implements CustomPacketPayload {
    public static final Type<PlanetWrapPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "planet_wrap"));

    public static final StreamCodec<FriendlyByteBuf, PlanetWrapPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeDouble(p.dx);
                buf.writeBoolean(p.mirrored);
            },
            buf -> new PlanetWrapPayload(buf.readDouble(), buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
