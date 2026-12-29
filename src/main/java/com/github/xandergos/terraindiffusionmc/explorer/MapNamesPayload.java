package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * The geographic names a player has come to know ({@link MapNames}), for the player's map: all of them after joining
 * ({@code first}: whatever was known before is to be forgotten), then each new or changed one.
 */
public record MapNamesPayload(boolean first, List<Entry> names) implements CustomPacketPayload {
    public static final Type<MapNamesPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "map_names"));
    static final int MOST = 400;
    private static final int TEXT = 80;

    /** What a name belongs to. */
    public enum Kind { CONTINENT, ISLAND, SEA, GULF, LAKE, RANGE, PEAK, VOLCANO, RIVER }

    /** One name on the map: key tells it from the others (a river has several, "…#0" the first), height in metres or 0. */
    public record Entry(String key, Kind kind, int x, int z, int height, String name) {}

    public static final StreamCodec<FriendlyByteBuf, MapNamesPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeBoolean(p.first);
                buf.writeVarInt(p.names.size());
                for (Entry e : p.names) {
                    buf.writeUtf(cut(e.key), TEXT);
                    buf.writeByte(e.kind.ordinal());
                    buf.writeInt(e.x);
                    buf.writeInt(e.z);
                    buf.writeInt(e.height);
                    buf.writeUtf(cut(e.name), TEXT);
                }
            },
            buf -> {
                boolean first = buf.readBoolean();
                int n = buf.readVarInt();
                if (n < 0 || n > MOST) throw new IllegalArgumentException("bad map_names count");
                List<Entry> l = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    String key = buf.readUtf(TEXT);
                    int k = buf.readByte();
                    l.add(new Entry(key, Kind.values()[Math.clamp(k, 0, Kind.values().length - 1)], buf.readInt(), buf.readInt(), buf.readInt(), buf.readUtf(TEXT)));
                }
                return new MapNamesPayload(first, List.copyOf(l));
            });

    private static String cut(String s) {
        return s.length() > TEXT ? s.substring(0, TEXT) : s;
    }

    static List<MapNamesPayload> whole(List<Entry> all) {
        List<MapNamesPayload> l = new ArrayList<>();
        for (int k = 0; k == 0 || k < all.size(); k += MOST) l.add(new MapNamesPayload(k == 0, List.copyOf(all.subList(k, Math.min(all.size(), k + MOST)))));
        return l;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
