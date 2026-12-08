package com.github.xandergos.terraindiffusionmc.weather.sun;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The climate sun of one player (server to client, once a second and on mode changes): whether the world runs the
 * climate sun, the effective latitude at the player's block (x0, z0) and its gradient per block, so the client's sky,
 * light and timeline attributes follow the same sun as the server's mechanics. {@code snap}: take φ at once without
 * easing (sent on join, respawn and change of dimension, and while the player is outside the overworld).
 */
public record SunPayload(boolean climate, float phiDeg, float gxPerBlock, float gzPerBlock, double x0, double z0,
                         boolean snap)
        implements CustomPacketPayload {
    public static final Type<SunPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "climate_sun"));

    public static final StreamCodec<FriendlyByteBuf, SunPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeBoolean(p.climate);
                buf.writeFloat(p.phiDeg);
                buf.writeFloat(p.gxPerBlock);
                buf.writeFloat(p.gzPerBlock);
                buf.writeDouble(p.x0);
                buf.writeDouble(p.z0);
                buf.writeBoolean(p.snap);
            },
            buf -> new SunPayload(buf.readBoolean(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readDouble(), buf.readDouble(), buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
