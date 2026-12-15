package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Whether the world a player joins is a planet ({@link WorldPlanet}), sent as they join: the client's sun (true
 * latitude, polar day and night), seasons (opposite in the south) and edge handling follow it.
 */
public record PlanetPayload(int version, int continentSize, int scale) implements CustomPacketPayload {
    public static final Type<PlanetPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "planet"));

    public static final StreamCodec<FriendlyByteBuf, PlanetPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeVarInt(p.version);
                buf.writeVarInt(p.continentSize);
                buf.writeVarInt(p.scale);
            },
            buf -> new PlanetPayload(buf.readVarInt(), buf.readVarInt(), buf.readVarInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
