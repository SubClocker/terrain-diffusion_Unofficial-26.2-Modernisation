package com.github.xandergos.terraindiffusionmc.smooth;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Whether the sender walks on the smooth ground. The server says so to every player who joins, and the
 * player's game answers; the player walks on it only when both do, and on cubes otherwise.
 */
public record SmoothPayload(boolean solid) implements CustomPacketPayload {
    public static final Type<SmoothPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "smooth_ground"));

    public static final StreamCodec<FriendlyByteBuf, SmoothPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> buf.writeBoolean(p.solid), buf -> new SmoothPayload(buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
