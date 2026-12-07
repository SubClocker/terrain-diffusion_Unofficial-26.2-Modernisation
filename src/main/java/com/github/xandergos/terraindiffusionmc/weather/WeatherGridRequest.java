package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * A client's request for the regional weather grid ({@link WeatherGridPayload}): how far around
 * the player it should reach, in blocks (its view distance, Distant Horizons' included). Zero
 * stops the grids (no shader pack in use).
 *
 * <p>It also carries the keyframe request of the {@code weather_grid5} pages (§9.4): a radius of
 * {@link #KEYFRAME_BASE}{@code − kind} asks for a keyframe of page {@code kind} and leaves the grid
 * subscription as it is. The codec is unchanged (one varint), so old servers and clients still read it;
 * a client sends keyframe requests only to a server that sent it pages.
 */
public record WeatherGridRequest(int radiusBlocks) implements CustomPacketPayload {
    /** Radii at or below this ask for a page keyframe; radius = KEYFRAME_BASE − page kind. */
    public static final int KEYFRAME_BASE = -1_000_000;

    /** A request for a keyframe of page {@code kind} (FieldIds.PAGE_*). */
    public static WeatherGridRequest keyframe(int kind) {
        return new WeatherGridRequest(KEYFRAME_BASE - kind);
    }

    /** Whether this asks for a page keyframe (and nothing else). */
    public boolean isKeyframe() {
        return isKeyframe(radiusBlocks);
    }

    public static boolean isKeyframe(int radiusBlocks) {
        return radiusBlocks <= KEYFRAME_BASE && radiusBlocks > KEYFRAME_BASE - 16;
    }

    /** The page kind of a keyframe request. */
    public static int keyframeKind(int radiusBlocks) {
        return KEYFRAME_BASE - radiusBlocks;
    }

    public static final Type<WeatherGridRequest> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "weather_grid_request"));

    public static final StreamCodec<FriendlyByteBuf, WeatherGridRequest> CODEC = CustomPacketPayload.codec(
            (p, buf) -> buf.writeVarInt(p.radiusBlocks),
            buf -> new WeatherGridRequest(buf.readVarInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
