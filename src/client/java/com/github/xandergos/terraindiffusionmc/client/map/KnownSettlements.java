package com.github.xandergos.terraindiffusionmc.client.map;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.village.SettlementBook;
import com.github.xandergos.terraindiffusionmc.village.SettlementsPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The settlements this player has discovered in the world being played, as the server tells them ({@link SettlementsPayload}),
 * and the map that draws them. Without a map mod nobody listens. A new one is told above the hotbar, once
 * ({@link ClientSettings#discoveryMessage}). The client's thread only.
 */
public final class KnownSettlements {
    /** A map that draws settlements. */
    public interface Listener {
        /** Everything is to be drawn anew: another world, or none. */
        void reset();

        /** They are switched on or off. */
        void redraw();

        /** A settlement is new or has changed; without buildings it is to be taken off. */
        void changed(SettlementBook.Place p);
    }

    private static final Map<Long, SettlementBook.Place> PLACES = new LinkedHashMap<>();
    private static Listener listener;

    private KnownSettlements() {
    }

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(SettlementsPayload.TYPE, (payload, context) -> {
            receive(payload);
            if (payload.found() && ClientSettings.discoveryMessage() && Minecraft.getInstance().player != null) Minecraft.getInstance().player.sendOverlayMessage(
                    Component.translatable("terrain-diffusion-mc.village.discovered", String.join(", ", payload.places().stream().map(SettlementBook.Place::name).toList())));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> receive(new SettlementsPayload(true, false, java.util.List.of()))));
    }

    static void receive(SettlementsPayload p) {
        if (p.first()) {
            PLACES.clear();
            if (listener != null) listener.reset();
        }
        for (SettlementBook.Place q : p.places()) {
            if (q.stands()) PLACES.put(q.id(), q);
            else PLACES.remove(q.id());
            if (listener != null) listener.changed(q);
        }
    }

    /** They are switched on or off in the settings. */
    public static void redraw() {
        if (listener != null) listener.redraw();
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static Collection<SettlementBook.Place> all() {
        return Collections.unmodifiableCollection(PLACES.values());
    }
}
