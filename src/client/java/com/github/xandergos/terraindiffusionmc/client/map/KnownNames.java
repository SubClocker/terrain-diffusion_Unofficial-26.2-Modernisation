package com.github.xandergos.terraindiffusionmc.client.map;

import com.github.xandergos.terraindiffusionmc.explorer.MapNamesPayload;
import com.github.xandergos.terraindiffusionmc.client.WorldLeft;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The names of rivers, peaks, ranges, lakes, islands and seas this player has come to know, as the server tells them
 * ({@link MapNamesPayload}). Asked for only when a map is there to show them. The client's thread only.
 */
public final class KnownNames {
    /** A map that draws them. */
    public interface Listener {
        /** All are to be drawn anew. */
        void redraw();
        /** One is new or has changed. */
        void changed(MapNamesPayload.Entry e);
    }

    private static final Map<String, MapNamesPayload.Entry> NAMES = new LinkedHashMap<>();
    private static Listener listener;

    private KnownNames() {
    }

    public static void init() {
        if (!FabricLoader.getInstance().isModLoaded("journeymap")) return;
        ClientPlayNetworking.registerGlobalReceiver(MapNamesPayload.TYPE, (payload, context) -> receive(payload));
        WorldLeft.then(() -> receive(new MapNamesPayload(true, List.of())));
    }

    private static void receive(MapNamesPayload p) {
        if (p.first()) {
            NAMES.clear();
            redraw();
        }
        for (MapNamesPayload.Entry e : p.names()) {
            NAMES.put(e.key(), e);
            if (listener != null) listener.changed(e);
        }
    }

    public static void redraw() {
        if (listener != null) listener.redraw();
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static Collection<MapNamesPayload.Entry> all() {
        return Collections.unmodifiableCollection(NAMES.values());
    }
}
