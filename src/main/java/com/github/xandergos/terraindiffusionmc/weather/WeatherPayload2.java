package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * {@code weather2} (FINAL_ATMOSPHERE §9.4): the player's {@link WeatherService.Air}, the AirDetail subset and the column
 * the client needs for its own profile and the per-layer cloud drift, every 20 ticks (~250 B).
 *
 * <p>Self-describing by count: the values are written as {@code n} floats in the order of the {@link ClientPages.Column} indices; a
 * reader keeps the first {@code min(n, COUNT)} and sets the rest NaN, so values can be appended without a new id. Block-y
 * values travel as floats (exact) with NaN for "none" (Integer.MIN_VALUE in AirDetail).
 *
 * @param gameTime   server game tick of the values
 * @param mpb        metres per block of the world
 * @param seaLevel   block y of the sea surface
 * @param source     AirDetail.source (0 fine nest, 1 physical + micro, 2 physical, 3 legacy, 4 stub)
 * @param generation weather generation
 * @param v          the values, indexed by the constants of {@link ClientPages.Column}
 */
public record WeatherPayload2(long gameTime, float mpb, int seaLevel, int source, long generation, float[] v)
        implements CustomPacketPayload {
    public static final Type<WeatherPayload2> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "weather2"));

    /** Values known to this version (ClientPages.Column indices). */
    public static final int COUNT = ClientPages.Column.COUNT;
    /** A reader never accepts more values than this (a corrupt count must not allocate megabytes). */
    private static final int MAX_COUNT = 1024;

    public static final StreamCodec<FriendlyByteBuf, WeatherPayload2> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeLong(p.gameTime);
                buf.writeFloat(p.mpb);
                buf.writeInt(p.seaLevel);
                buf.writeByte(p.source);
                buf.writeLong(p.generation);
                buf.writeVarInt(p.v.length);
                for (float f : p.v) buf.writeFloat(f);
            },
            buf -> {
                long t = buf.readLong();
                float mpb = buf.readFloat();
                int sea = buf.readInt();
                int source = buf.readByte();
                long gen = buf.readLong();
                int n = buf.readVarInt();
                if (n < 0 || n > MAX_COUNT) throw new IllegalArgumentException("bad weather2 count");
                float[] v = blank();
                for (int i = 0; i < n; i++) {
                    float f = buf.readFloat();
                    if (i < COUNT) v[i] = f;
                }
                return new WeatherPayload2(t, mpb, sea, source, gen, v);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** COUNT NaNs. */
    public static float[] blank() {
        return ClientPages.Column.blank();
    }
}
