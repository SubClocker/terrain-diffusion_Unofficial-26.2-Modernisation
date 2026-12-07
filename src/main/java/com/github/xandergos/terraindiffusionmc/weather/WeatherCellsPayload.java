package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.weather.core.ConvCell;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code weather_cells1} (FINAL_ATMOSPHERE §9.4): the convective cells near a player, every 20 ticks while there are any
 * (and once empty after the last), at most {@link #MAX_CELLS} cells of {@link #BYTES_PER_CELL} bytes: id, position,
 * radius, core radius, life phase, peak rate, top, velocity, flags (thunder, hail, kind) and the gust front.
 *
 * <p>Quantisation: radii and top in 10 m steps (to 655 km), the life fraction age/life in 1/255, the peak rate in
 * 0.1 mm/h, velocities in 0.01 m/s, the gust-front speed in 0.25 m/s. A decoded cell has life 1000 s and the age that
 * gives the same life fraction (so {@link ConvCell#phase()} matches).
 */
public record WeatherCellsPayload(long gameTime, List<ConvCell> cells) implements CustomPacketPayload {
    public static final Type<WeatherCellsPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "weather_cells1"));
    public static final int MAX_CELLS = 64, BYTES_PER_CELL = 35;
    private static final float DECODED_LIFE = 1000f;

    public static final StreamCodec<FriendlyByteBuf, WeatherCellsPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeLong(p.gameTime);
                int n = Math.min(MAX_CELLS, p.cells.size());
                buf.writeByte(n);
                for (int i = 0; i < n; i++) write(buf, p.cells.get(i));
            },
            buf -> {
                long t = buf.readLong();
                int n = buf.readUnsignedByte();
                if (n > MAX_CELLS) throw new IllegalArgumentException("bad weather_cells1 count");
                List<ConvCell> cells = new ArrayList<>(n);
                for (int i = 0; i < n; i++) cells.add(read(buf));
                return new WeatherCellsPayload(t, List.copyOf(cells));
            });

    private static void write(FriendlyByteBuf buf, ConvCell c) {
        buf.writeInt((int) c.id());                                         // 4
        buf.writeFloat(c.xM());                                             // 4
        buf.writeFloat(c.zM());                                             // 4
        buf.writeShort(u16(c.radiusM() / 10f));                             // 2
        buf.writeShort(u16(c.coreRadiusM() / 10f));                         // 2
        buf.writeByte(Math.round(255f * Math.max(0f, Math.min(1f, c.age() / Math.max(1f, c.life())))));   // 1
        buf.writeShort(u16(c.peakMmH() * 10f));                             // 2
        buf.writeShort(u16(c.topM() / 10f));                                // 2
        buf.writeShort(s16(c.vxMs() * 100f));                               // 2
        buf.writeShort(s16(c.vzMs() * 100f));                               // 2
        buf.writeByte((c.thunder() ? 1 : 0) | (c.hail() ? 2 : 0) | ((c.kind() & 3) << 2));   // 1
        buf.writeShort(u16(c.gustFrontRadiusM() / 10f));                    // 2
        buf.writeByte(Math.round(Math.max(0f, Math.min(255f, c.gustFrontMs() * 4f))));       // 1
        buf.writeShort(s16(c.outflowK() * 100f));                           // 2
        buf.writeInt(0);                                                    // 4, reserved
    }

    private static ConvCell read(FriendlyByteBuf buf) {
        long id = buf.readInt();
        float x = buf.readFloat(), z = buf.readFloat();
        float radius = buf.readUnsignedShort() * 10f, core = buf.readUnsignedShort() * 10f;
        float frac = buf.readUnsignedByte() / 255f;
        float peak = buf.readUnsignedShort() / 10f, top = buf.readUnsignedShort() * 10f;
        float vx = buf.readShort() / 100f, vz = buf.readShort() / 100f;
        int flags = buf.readUnsignedByte();
        float gfr = buf.readUnsignedShort() * 10f, gfs = buf.readUnsignedByte() / 4f;
        float outflow = buf.readShort() / 100f;
        buf.readInt();
        return new ConvCell(id, x, z, radius, core, frac * DECODED_LIFE, DECODED_LIFE, peak, top, vx, vz, (flags >> 2) & 3,
                (flags & 1) != 0, (flags & 2) != 0, outflow, gfr, gfs);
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
