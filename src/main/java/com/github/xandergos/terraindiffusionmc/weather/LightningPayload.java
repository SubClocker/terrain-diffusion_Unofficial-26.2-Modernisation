package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code weather_lightning1}: the lightning flashes that begin in the next half second around a player (within 150 km),
 * sent every 10 ticks, half a second ahead, so the client shows each at its moment. At most {@link #MAX_EVENTS} of
 * {@link #BYTES_PER_EVENT} bytes: id, x and z (metres), type and flags, cloud base and top (10 m), where the light sits
 * between them (1/255), the ground (10 m, signed), length (10 m) and heading (1/256 turn) of a cloud-to-cloud discharge,
 * peak (1/64) and the start (ms after {@link #gameTime}). The strokes are not sent: {@link FlashEnvelope} makes them from
 * the id.
 */
public record LightningPayload(long gameTime, List<LightningEvent> events) implements CustomPacketPayload {
    public static final Type<LightningPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "weather_lightning1"));
    public static final int MAX_EVENTS = 64, BYTES_PER_EVENT = 26;

    public static final StreamCodec<FriendlyByteBuf, LightningPayload> CODEC = CustomPacketPayload.codec(
            LightningPayload::write, LightningPayload::read);

    static void write(LightningPayload p, FriendlyByteBuf buf) {
        buf.writeLong(p.gameTime);
        int n = Math.min(MAX_EVENTS, p.events.size());
        buf.writeByte(n);
        for (int i = 0; i < n; i++) writeEvent(buf, p.events.get(i));
    }

    static LightningPayload read(FriendlyByteBuf buf) {
        long t = buf.readLong();
        int n = buf.readUnsignedByte();
        if (n > MAX_EVENTS) throw new IllegalArgumentException("bad weather_lightning1 count");
        List<LightningEvent> events = new ArrayList<>(n);
        for (int i = 0; i < n; i++) events.add(readEvent(buf));
        return new LightningPayload(t, List.copyOf(events));
    }

    private static void writeEvent(FriendlyByteBuf buf, LightningEvent e) {
        buf.writeInt(e.id());                                               // 4
        buf.writeFloat(e.xM());                                             // 4
        buf.writeFloat(e.zM());                                             // 4
        buf.writeByte((e.type() & 3) | (e.bolt() ? 4 : 0));                 // 1
        buf.writeShort(u16(e.baseM() / 10f));                               // 2
        buf.writeShort(u16(e.topM() / 10f));                                // 2
        buf.writeByte(Math.round(255f * clamp01(e.heightFrac())));          // 1
        buf.writeShort(s16(e.groundM() / 10f));                             // 2
        buf.writeShort(u16(e.lengthM() / 10f));                             // 2
        buf.writeByte(Math.floorMod(Math.round(e.heading() / (float) (2.0 * Math.PI) * 256f), 256));   // 1
        buf.writeByte(Math.round(Math.max(0f, Math.min(255f, e.peak() * 64f))));                         // 1
        buf.writeShort(u16(e.startMs()));                                   // 2
    }

    private static LightningEvent readEvent(FriendlyByteBuf buf) {
        int id = buf.readInt();
        float x = buf.readFloat(), z = buf.readFloat();
        int flags = buf.readUnsignedByte();
        int type = flags & 3;
        if (type > LightningEvent.CLOUD_TO_CLOUD || (flags & ~7) != 0) throw new IllegalArgumentException("bad weather_lightning1 type");
        if (!Float.isFinite(x) || !Float.isFinite(z)) throw new IllegalArgumentException("bad weather_lightning1 position");
        float base = buf.readUnsignedShort() * 10f, top = buf.readUnsignedShort() * 10f;
        float frac = buf.readUnsignedByte() / 255f;
        float ground = buf.readShort() * 10f;
        float length = buf.readUnsignedShort() * 10f;
        float heading = buf.readUnsignedByte() / 256f * (float) (2.0 * Math.PI);
        float peak = buf.readUnsignedByte() / 64f;
        int start = buf.readUnsignedShort();
        return new LightningEvent(id, type, (flags & 4) != 0, x, z, base, top, frac, ground, length, heading, peak, start);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : Math.min(1f, v);
    }

    private static int u16(float v) {
        return Math.round(Math.max(0f, Math.min(65535f, v)));
    }

    private static int s16(float v) {
        return Math.round(Math.max(-32768f, Math.min(32767f, v)));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
