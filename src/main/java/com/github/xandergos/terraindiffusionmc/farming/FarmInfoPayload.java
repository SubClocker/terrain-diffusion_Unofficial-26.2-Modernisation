package com.github.xandergos.terraindiffusionmc.farming;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * What the server says about the farmland or crop a player looks at, for one line of the weather HUD. Sent only when it
 * changes (and every second while it stands), never to clients without the mod.
 *
 * @param pos       the block looked at ({@link #CLEAR}: nothing to show)
 * @param soilClass {@code FarmModel.SoilClass} ordinal, -1 unknown or not shown (cocoa)
 * @param crop      {@code FarmModel.Crop} ordinal, -1 bare farmland
 * @param verdict   {@code FarmModel.Verdict} ordinal, -1 none
 * @param mTenths   growth multiplier in tenths (0..20)
 * @param worked    the farmland's bone-meal level (0..3)
 * @param flags     {@link #GREENHOUSE}, {@link #SHED}, {@link #CLIMATE_OFF} and the soil flags shifted by
 *                  {@link #SOIL_SHIFT} (a VarInt: room for every flag)
 */
public record FarmInfoPayload(long pos, byte soilClass, byte crop, byte verdict, byte mTenths, byte worked, int flags)
        implements CustomPacketPayload {
    public static final long CLEAR = Long.MIN_VALUE;
    public static final int GREENHOUSE = 1, SHED = 2, CLIMATE_OFF = 4, SOIL_SHIFT = 3;

    public static final Type<FarmInfoPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "farm_info"));

    public static final StreamCodec<FriendlyByteBuf, FarmInfoPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeLong(p.pos);
                buf.writeByte(p.soilClass);
                buf.writeByte(p.crop);
                buf.writeByte(p.verdict);
                buf.writeByte(p.mTenths);
                buf.writeByte(p.worked);
                buf.writeVarInt(p.flags);
            },
            buf -> new FarmInfoPayload(buf.readLong(), buf.readByte(), buf.readByte(), buf.readByte(), buf.readByte(),
                    buf.readByte(), buf.readVarInt()));

    public static FarmInfoPayload clear() {
        return new FarmInfoPayload(CLEAR, (byte) -1, (byte) -1, (byte) -1, (byte) 0, (byte) 0, 0);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
