package com.github.xandergos.terraindiffusionmc.client.map;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.village.SettlementBook;
import com.github.xandergos.terraindiffusionmc.village.SettlementsPayload;
import com.github.xandergos.terraindiffusionmc.village.Sights;
import com.github.xandergos.terraindiffusionmc.village.SightsPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The settlements, lights and monasteries this player has discovered in the world being played, as the server tells them
 * ({@link SettlementsPayload}, {@link SightsPayload}), and the map that draws them. Without a map mod nobody listens. A new one is told above the hotbar, once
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

        /** A light or a monastery is new, or more is known of it. */
        void changed(Sights.Seen s);
    }

    private static final Map<Long, SettlementBook.Place> PLACES = new LinkedHashMap<>();
    private static final Map<Long, Sights.Seen> SIGHTS = new LinkedHashMap<>();
    private static Listener listener;

    private KnownSettlements() {
    }

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(SettlementsPayload.TYPE, (payload, context) -> {
            receive(payload);
            if (payload.found()) tell(payload.places().stream().map(SettlementBook.Place::name).toList());
        });
        ClientPlayNetworking.registerGlobalReceiver(SightsPayload.TYPE, (payload, context) -> {
            receive(payload);
            if (payload.found()) tell(payload.sights().stream().map(s -> name(s).getString()).toList());
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            receive(new SettlementsPayload(true, false, java.util.List.of()));
            receive(new SightsPayload(true, false, java.util.List.of()));
        }));
    }

    private static void tell(java.util.List<String> names) {
        if (ClientSettings.discoveryMessage() && Minecraft.getInstance().player != null)
            Minecraft.getInstance().player.sendOverlayMessage(Component.translatable("terrain-diffusion-mc.village.discovered", String.join(", ", names)));
    }

    private static final String[] CASTLES = {"watch_tower", "small_castle", "castle", "large_castle"};

    /** What a light, a monastery or a castle is called, and of which place it is. */
    public static Component name(Sights.Seen s) {
        return s.near().isEmpty() || s.near().equals(s.name()) ? sign(s) : Component.translatable("terrain-diffusion-mc.sight.near", sign(s), s.near());
    }

    /** The same without the place: "Drisi Monastery", or "Lighthouse", which has no name of its own. */
    public static Component sign(Sights.Seen s) {
        boolean castle = s.kind() == Sights.Kind.CASTLE || s.kind() == Sights.Kind.PILLAGER_CASTLE;
        String k = castle ? (s.ruin() ? "ruin." : s.kind() == Sights.Kind.PILLAGER_CASTLE ? "pillagers." : "") + CASTLES[Math.clamp(s.size(), 0, 3)] : s.kind() != Sights.Kind.MONASTERY ? s.kind().name().toLowerCase(java.util.Locale.ROOT) : (s.ruin() ? "ruin." : "") + (s.size() == 0 ? "hermitage" : s.size() < 4 ? "monastery" : "abbey");
        return s.name().isEmpty() ? Component.translatable("terrain-diffusion-mc.sight." + k) : Component.translatable("terrain-diffusion-mc.sight.named." + k, s.name());
    }

    static void receive(SettlementsPayload p) {
        if (p.first()) {   // (what is known of the lights and monasteries comes after this)
            PLACES.clear();
            SIGHTS.clear();
            if (listener != null) listener.reset();
        }
        for (SettlementBook.Place q : p.places()) {
            if (q.stands()) PLACES.put(q.id(), q);
            else PLACES.remove(q.id());
            if (listener != null) listener.changed(q);
        }
    }

    static void receive(SightsPayload p) {
        if (p.first()) SIGHTS.clear();
        for (Sights.Seen s : p.sights()) {
            SIGHTS.put(s.id(), s);
            if (listener != null) listener.changed(s);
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

    public static Collection<Sights.Seen> sights() {
        return Collections.unmodifiableCollection(SIGHTS.values());
    }
}
