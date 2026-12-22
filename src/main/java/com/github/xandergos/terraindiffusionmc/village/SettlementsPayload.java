package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code settlements1}: settlements the player has discovered, for the map in the game. {@code first}: the client forgets
 * what it had, more may follow; {@code found}: the player has discovered them just now; else they are known already, have
 * changed ({@link SettlementBook.Place#version}) or, without buildings, are to be taken off the map. A client is never told
 * of any other.
 */
public record SettlementsPayload(boolean first, boolean found, List<SettlementBook.Place> places) implements CustomPacketPayload {
    public static final Type<SettlementsPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "settlements1"));
    /** Most settlements in one packet (some 45 bytes each). */
    public static final int MOST = 500;
    private static final int NAME = 64;

    public static final StreamCodec<FriendlyByteBuf, SettlementsPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeBoolean(p.first);
                buf.writeBoolean(p.found);
                buf.writeVarInt(p.places.size());
                for (SettlementBook.Place q : p.places) write(buf, q);
            },
            buf -> {
                boolean first = buf.readBoolean(), found = buf.readBoolean();
                int n = buf.readVarInt();
                if (n < 0 || n > MOST) throw new IllegalArgumentException("bad settlements1 count");
                List<SettlementBook.Place> l = new ArrayList<>(n);
                for (int i = 0; i < n; i++) l.add(read(buf));
                return new SettlementsPayload(first, found, List.copyOf(l));
            });

    /** One settlement as bytes; the world keeps them in the same form ({@link SettlementBook}). */
    static void write(FriendlyByteBuf buf, SettlementBook.Place q) {
        buf.writeLong(q.id());
        buf.writeUtf(q.name().length() > NAME ? q.name().substring(0, NAME) : q.name(), NAME);
        buf.writeInt(q.x());
        buf.writeInt(q.z());
        buf.writeVarInt(q.buildings());
        buf.writeVarInt(q.core());
        buf.writeVarInt(q.radius());
        buf.writeByte(q.lives().ordinal());
        buf.writeByte(q.site().ordinal());
        buf.writeByte(q.marks());
        buf.writeVarInt(q.version());
    }

    static SettlementBook.Place read(FriendlyByteBuf buf) {
        return new SettlementBook.Place(buf.readLong(), buf.readUtf(NAME), buf.readInt(), buf.readInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                at(Livelihood.values(), buf.readByte()), at(SiteKind.values(), buf.readByte()), buf.readByte(), buf.readVarInt());
    }

    private static <E> E at(E[] all, int k) {
        return all[k >= 0 && k < all.length ? k : 0];
    }

    /** The packets for a player who knows {@code all}. */
    static List<SettlementsPayload> whole(List<SettlementBook.Place> all) {
        List<SettlementsPayload> l = new ArrayList<>();
        for (int k = 0; k == 0 || k < all.size(); k += MOST) l.add(new SettlementsPayload(k == 0, false, List.copyOf(all.subList(k, Math.min(all.size(), k + MOST)))));
        return l;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
