package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Arrays;

/**
 * {@code snow_cover1}: how deep the snow lies on open level ground around a player, for snow that is drawn and not placed
 * (on roofs, and on paths), and how warm the time of year is, for flowers. The depth (mm) at the points {@code i0 .. i0 + ni - 1} by {@code j0 .. j0 + nj - 1} of a grid
 * of {@link SnowNode#SPACING_M} metres, at {@code n} heights above the sea, {@link SnowNode#BAND_M} metres apart from
 * {@code k0} on; the mean temperature of the season (tenths of a degree) at the lowest and the highest of these; and what
 * turns blocks into metres. About a hundred bytes, sent when the snow has changed by a centimetre or two, or the season by
 * half a degree.
 */
public record SnowCoverPayload(float metresPerBlock, int seaLevel, int i0, int j0, int ni, int nj, int k0, int n, short[] mm, short[] tenths)
        implements CustomPacketPayload {
    public static final Type<SnowCoverPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "snow_cover1"));
    /** Points along a side and heights, at most; and the deepest snow told apart (mm). */
    static final int SIDE_MAX = 8, HEIGHTS = 9, DEEPEST_MM = 30_000;

    public static final StreamCodec<FriendlyByteBuf, SnowCoverPayload> CODEC = CustomPacketPayload.codec((p, buf) -> {
        buf.writeFloat(p.metresPerBlock);
        buf.writeVarInt(p.seaLevel);
        buf.writeVarInt(p.i0);
        buf.writeVarInt(p.j0);
        buf.writeByte(p.ni);
        buf.writeByte(p.nj);
        buf.writeByte(p.k0);
        buf.writeByte(p.n);
        for (short s : p.mm) buf.writeShort(s);
        for (short s : p.tenths) buf.writeShort(s);
    }, buf -> {
        float mpb = buf.readFloat();
        int sea = buf.readVarInt(), i0 = buf.readVarInt(), j0 = buf.readVarInt();
        int ni = buf.readUnsignedByte(), nj = buf.readUnsignedByte(), k0 = buf.readUnsignedByte(), n = buf.readUnsignedByte();
        if (!(mpb > 0f) || ni < 2 || nj < 2 || n < 2 || ni > SIDE_MAX || nj > SIDE_MAX || n > HEIGHTS) throw new IllegalArgumentException("bad snow_cover1");
        short[] mm = new short[ni * nj * n], tenths = new short[ni * nj * 2];
        for (int q = 0; q < mm.length; q++) mm[q] = buf.readShort();
        for (int q = 0; q < tenths.length; q++) tenths[q] = buf.readShort();
        return new SnowCoverPayload(mpb, sea, i0, j0, ni, nj, k0, n, mm, tenths);
    });

    /** Depth (m) of the snow on open level ground at a block; beyond the grid and its heights, that of their ends. */
    public float depth(double x, double y, double z) {
        return (float) (0.001 * at(x, y, z, mm, n));
    }

    /** Mean temperature (degC) of this time of the year at a block. */
    public float season(double x, double y, double z) {
        return (float) (0.1 * at(x, y, z, tenths, 2));
    }

    /** Straight between the values {@code v} at the grid's points, {@code m} heights apart evenly from the lowest to the highest. */
    private double at(double x, double y, double z, short[] v, int m) {
        double u = clamp(x * metresPerBlock / SnowNode.SPACING_M - 0.5 - i0, ni), w = clamp(z * metresPerBlock / SnowNode.SPACING_M - 0.5 - j0, nj);
        double h = clamp((y - seaLevel) * metresPerBlock / SnowNode.BAND_M - k0, n) * (m - 1) / (n - 1);
        int i = Math.min(ni - 2, (int) u), j = Math.min(nj - 2, (int) w), k = Math.min(m - 2, (int) h);
        double fu = u - i, fw = w - j, fh = h - k, sum = 0;
        for (int q = 0; q < 8; q++) {
            sum += ((q & 1) == 0 ? 1 - fu : fu) * ((q & 2) == 0 ? 1 - fw : fw) * ((q & 4) == 0 ? 1 - fh : fh)
                    * v[((j + (q >> 1 & 1)) * ni + i + (q & 1)) * m + k + (q >> 2)];
        }
        return sum;
    }

    private static double clamp(double v, int n) {
        return Math.max(0, Math.min(n - 1, v));
    }

    /** Whether it tells the same as another one, but for changes nobody sees. */
    boolean like(SnowCoverPayload o) {
        if (o == null || o.metresPerBlock != metresPerBlock || o.seaLevel != seaLevel || o.i0 != i0 || o.j0 != j0 || o.ni != ni || o.nj != nj
                || o.k0 != k0 || o.n != n) return false;
        for (int q = 0; q < mm.length; q++) if (Math.abs(mm[q] - o.mm[q]) > 15 || mm[q] == 0 != (o.mm[q] == 0)) return false;
        for (int q = 0; q < tenths.length; q++) if (Math.abs(tenths[q] - o.tenths[q]) > 5) return false;
        return true;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SnowCoverPayload p && like(p) && Arrays.equals(p.mm, mm) && Arrays.equals(p.tenths, tenths);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(mm);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
