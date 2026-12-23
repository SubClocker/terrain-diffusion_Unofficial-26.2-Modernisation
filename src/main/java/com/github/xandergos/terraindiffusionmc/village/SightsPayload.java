package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code sights2}: lights, monasteries and castles the player has discovered, for the map in the game, as {@link SettlementsPayload}
 * for the settlements. A client is never told of any other.
 */
public record SightsPayload(boolean first, boolean found, List<Sights.Seen> sights) implements CustomPacketPayload {
    public static final Type<SightsPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "sights2"));
    /** Most of them in one packet (some 55 bytes each). */
    static final int MOST = 500;
    private static final int NAME = 64;

    public static final StreamCodec<FriendlyByteBuf, SightsPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeBoolean(p.first);
                buf.writeBoolean(p.found);
                buf.writeVarInt(p.sights.size());
                for (Sights.Seen s : p.sights) {
                    buf.writeLong(s.id());
                    buf.writeByte(s.kind().ordinal());
                    buf.writeInt(s.x());
                    buf.writeInt(s.z());
                    buf.writeByte(s.size());
                    buf.writeBoolean(s.ruin());
                    buf.writeBoolean(s.lamp() != null);
                    if (s.lamp() != null) for (int v : new int[]{s.lamp().colour().ordinal(), s.lamp().miles(), s.lamp().flashes(), s.lamp().seconds()}) buf.writeByte(v);
                    for (String n : new String[]{s.name(), s.near()}) buf.writeUtf(n.length() > NAME ? n.substring(0, NAME) : n, NAME);
                }
            },
            buf -> {
                boolean first = buf.readBoolean(), found = buf.readBoolean();
                int n = buf.readVarInt();
                if (n < 0 || n > MOST) throw new IllegalArgumentException("bad sights2 count");
                List<Sights.Seen> l = new ArrayList<>(n);
                for (int i = 0; i < n; i++)
                    l.add(new Sights.Seen(buf.readLong(), at(Sights.Kind.values(), buf.readByte()), buf.readInt(), buf.readInt(), buf.readByte(), buf.readBoolean(),
                            buf.readBoolean() ? new CoastLights.Lamp(at(CoastLights.Colour.values(), buf.readByte()), buf.readByte(), buf.readByte(), buf.readByte()) : null, buf.readUtf(NAME), buf.readUtf(NAME)));
                return new SightsPayload(first, found, List.copyOf(l));
            });

    private static <E> E at(E[] all, int k) {
        return all[k >= 0 && k < all.length ? k : 0];
    }

    /** The packets for a player who knows {@code all}. */
    static List<SightsPayload> whole(List<Sights.Seen> all) {
        List<SightsPayload> l = new ArrayList<>();
        for (int k = 0; k == 0 || k < all.size(); k += MOST) l.add(new SightsPayload(k == 0, false, List.copyOf(all.subList(k, Math.min(all.size(), k + MOST)))));
        return l;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
