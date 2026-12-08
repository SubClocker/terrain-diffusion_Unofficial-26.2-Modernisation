package com.github.xandergos.terraindiffusionmc.body;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Arrays;

/**
 * The body's state for the meter (S2C {@code terrain-diffusion-mc:body}), once a second: flags and values, self-
 * describing ({@code int flags, n, n floats}) so later versions can add values; readers keep what they know and
 * leave the rest NaN.
 */
public record BodyPayload(int flags, float[] v) implements CustomPacketPayload {
    public static final Type<BodyPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "body"));

    public static final int ACTIVE = 1, IMMUNE = 2, INDOOR = 4, IN_WATER = 8, SHELTERED = 16;
    /** Bits 8..11: the state band (BodyState.Band ordinal). */
    public static final int BAND_SHIFT = 8;

    /** Value indices. */
    public static final int CORE = 0, SKIN = 1, TREND = 2, FELT = 3, TA = 4, TMRT = 5, CLO = 6, NET_W = 7, WET = 8,
            MET_W = 9, WIND = 10,
    /** #70: effect stage (BodyEffects.Stage ordinal), shivering 0..1, body.effects (0 off, 1 visual, 2 on), BIT_* flags. */
            STAGE = 11, SHIVER = 12, MODE = 13, EFFECT_BITS = 14, COUNT = 15;
    private static final int MAX_COUNT = 256;

    public static final StreamCodec<FriendlyByteBuf, BodyPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeInt(p.flags);
                buf.writeVarInt(p.v.length);
                for (float f : p.v) buf.writeFloat(f);
            },
            buf -> {
                int flags = buf.readInt();
                int n = buf.readVarInt();
                if (n < 0 || n > MAX_COUNT) throw new IllegalArgumentException("bad body count");
                float[] v = blank();
                for (int i = 0; i < n; i++) {
                    float f = buf.readFloat();
                    if (i < COUNT) v[i] = f;
                }
                return new BodyPayload(flags, v);
            });

    public static float[] blank() {
        float[] v = new float[COUNT];
        Arrays.fill(v, Float.NaN);
        return v;
    }

    public boolean has(int flag) {
        return (flags & flag) != 0;
    }

    public int band() {
        return (flags >> BAND_SHIFT) & 15;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
