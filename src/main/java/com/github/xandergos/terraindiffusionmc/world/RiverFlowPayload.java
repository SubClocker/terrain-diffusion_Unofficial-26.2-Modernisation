package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code river_flow1}: the current of the rivers in some chunks around a player, for the player's own movement and the
 * look of the water on clients of a server that runs elsewhere. With each message the server's setting for the
 * current's strength and the discharge over the mean where the player is; the chunks may be none.
 *
 * @param strength the push of currents (0 off, 1 as the water runs)
 * @param flood    discharge over the mean at the player
 * @param surf     how far the surf moves swimmers (0 off, 1 as the waves do)
 */
public record RiverFlowPayload(float strength, float flood, float surf, List<Chunk> chunks) implements CustomPacketPayload {
    public static final Type<RiverFlowPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "river_flow1"));
    public static final int MAX_CHUNKS = 32;

    /**
     * A chunk's columns, row by row (z, then x): the water's surface (block y; {@link Short#MIN_VALUE} none), the bed's
     * depth under it (blocks), the direction (1/256 turn from +x to +z) and the speed (RiverHydraulics' code; 0 still).
     */
    public record Chunk(int x, int z, short[] level, byte[] depth, byte[] angle, byte[] speed) {
    }

    public static final StreamCodec<FriendlyByteBuf, RiverFlowPayload> CODEC = CustomPacketPayload.codec(
            RiverFlowPayload::write, RiverFlowPayload::read);

    static void write(RiverFlowPayload p, FriendlyByteBuf buf) {
        buf.writeFloat(p.strength);
        buf.writeFloat(p.flood);
        buf.writeFloat(p.surf);
        int n = Math.min(MAX_CHUNKS, p.chunks.size());
        buf.writeByte(n);
        for (int i = 0; i < n; i++) {
            Chunk c = p.chunks.get(i);
            buf.writeInt(c.x);
            buf.writeInt(c.z);
            for (int w = 0; w < 4; w++) {
                long bits = 0;
                for (int b = 0; b < 64; b++) if (c.level[w * 64 + b] != Short.MIN_VALUE) bits |= 1L << b;
                buf.writeLong(bits);
            }
            for (int k = 0; k < 256; k++) {
                if (c.level[k] == Short.MIN_VALUE) continue;
                buf.writeShort(c.level[k]);
                buf.writeByte(c.depth[k]);
                buf.writeByte(c.angle[k]);
                buf.writeByte(c.speed[k]);
            }
        }
    }

    static RiverFlowPayload read(FriendlyByteBuf buf) {
        float strength = finite(buf.readFloat(), 0f, 4f), flood = finite(buf.readFloat(), 0f, 20f), surf = finite(buf.readFloat(), 0f, 4f);
        int n = buf.readUnsignedByte();
        if (n > MAX_CHUNKS) throw new IllegalArgumentException("bad river_flow1 count");
        List<Chunk> chunks = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Chunk c = new Chunk(buf.readInt(), buf.readInt(), new short[256], new byte[256], new byte[256], new byte[256]);
            long[] bits = {buf.readLong(), buf.readLong(), buf.readLong(), buf.readLong()};
            for (int k = 0; k < 256; k++) {
                if ((bits[k >> 6] >>> (k & 63) & 1L) == 0) {
                    c.level[k] = Short.MIN_VALUE;
                    continue;
                }
                c.level[k] = buf.readShort();
                c.depth[k] = buf.readByte();
                c.angle[k] = buf.readByte();
                c.speed[k] = buf.readByte();
            }
            chunks.add(c);
        }
        return new RiverFlowPayload(strength, flood, surf, List.copyOf(chunks));
    }

    private static float finite(float v, float lo, float hi) {
        return Float.isFinite(v) ? Math.max(lo, Math.min(hi, v)) : lo;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
