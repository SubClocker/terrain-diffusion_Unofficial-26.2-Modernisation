package com.github.xandergos.terraindiffusionmc.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

import java.util.ArrayList;
import java.util.List;

/**
 * What the client forgets of a world once it is left. Not with a task that is queued at the disconnect event: the event comes on the connection's own
 * thread, and Minecraft throws away everything queued for the client's thread while a world is left, so such a task seldom runs. The event only leaves
 * a note here, and the next tick without a world does the rest. Once more when a world is joined, before its server has told anything: the next server
 * may be one without this mod, which never sends a list of its own.
 */
public final class WorldLeft {
    private static final List<Runnable> FORGET = new ArrayList<>();
    private static volatile boolean left;

    private WorldLeft() {
    }

    /** Called once from the client entrypoint. */
    static void init() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> left = true);
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (left && client.level == null) forget();
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> forget());
    }

    /** Has this done on the client's thread each time a world has been left. */
    public static void then(Runnable forget) {
        FORGET.add(forget);
    }

    private static void forget() {
        left = false;
        for (Runnable r : FORGET) r.run();
    }
}
