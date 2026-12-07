package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldCodec;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * {@code weather_grid5} (FINAL_ATMOSPHERE §9.4): one page (FAR, AIR or TERRAIN) of self-describing fields. The page's
 * raw bytes ({@link FieldCodec.Page#encode}) are XOR-deltaed against the previous page of the same kind sent to this
 * client (none for a keyframe) and deflated (level 1). A client that does not hold the base asks for a keyframe
 * ({@link WeatherGridRequest#keyframe}).
 *
 * @param kind      page kind (FieldIds.PAGE_FAR, PAGE_AIR, PAGE_TERRAIN)
 * @param seq       this page's number for its kind and client (≥ 1)
 * @param baseSeq   the page it is a delta against; 0 for a keyframe
 * @param rawLength length of the raw page
 * @param packed    deflate(raw XOR base)
 */
public record WeatherGridPayload5(int kind, int seq, int baseSeq, int rawLength, byte[] packed) implements CustomPacketPayload {
    public static final Type<WeatherGridPayload5> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "weather_grid5"));
    /** Largest raw page accepted (4 MiB) and largest packed one (every payload stays under the 1 MiB limit). */
    public static final int MAX_RAW = 4 << 20, MAX_PACKED = 1 << 20;

    public static final StreamCodec<FriendlyByteBuf, WeatherGridPayload5> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeByte(p.kind);
                buf.writeVarInt(p.seq);
                buf.writeVarInt(p.baseSeq);
                buf.writeVarInt(p.rawLength);
                buf.writeByteArray(p.packed);
            },
            buf -> {
                int kind = buf.readByte();
                int seq = buf.readVarInt(), base = buf.readVarInt(), raw = buf.readVarInt();
                if (raw < 0 || raw > MAX_RAW) throw new IllegalArgumentException("bad weather page length");
                return new WeatherGridPayload5(kind, seq, base, raw, buf.readByteArray(MAX_PACKED));
            });

    public boolean keyframe() {
        return baseSeq == 0;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
