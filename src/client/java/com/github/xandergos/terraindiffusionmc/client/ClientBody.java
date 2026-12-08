package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.body.BodyPayload;
import com.github.xandergos.terraindiffusionmc.body.core.BodyEffects;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * The body temperature the server last reported ({@link BodyPayload}, once a second), for the meter above the hearts
 * and "feels like" in the weather HUD. Hidden when it is older than 3 s, off, or the player is immune.
 */
public final class ClientBody {
    private ClientBody() {
    }

    private static volatile BodyPayload last;
    private static volatile long receivedAt;
    /** The core as drawn (eases toward the reported value). */
    private static float shown = Float.NaN;

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(BodyPayload.TYPE, (payload, context) -> {
            last = payload;
            receivedAt = System.currentTimeMillis();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            last = null;
            shown = Float.NaN;
        });
    }

    /**
     * A payload older than this is treated as gone, ms. The server sends one a second (every 20 ticks), so this
     * rides out heavy lag; switching the feature off sends an explicit off payload and leaving clears it.
     */
    private static final long STALE_MS = 15000;

    private static BodyPayload fresh() {
        BodyPayload p = last;
        if (p == null || !p.has(BodyPayload.ACTIVE) || System.currentTimeMillis() - receivedAt > STALE_MS) return null;
        return p;
    }

    /** Whether the meter has something to show. Client thread. */
    public static boolean visible() {
        BodyPayload p = fresh();
        if (p == null || p.has(BodyPayload.IMMUNE)) return false;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer pl = mc.player;
        return pl != null && mc.level != null && !pl.isCreative() && !pl.isSpectator();
    }

    /** A reported value (BodyPayload index), NaN when none. */
    public static float value(int index) {
        BodyPayload p = fresh();
        return p == null ? Float.NaN : p.v()[index];
    }

    /** The state band (BodyState.Band ordinal), 3 (normal) when none. */
    public static int band() {
        BodyPayload p = fresh();
        return p == null ? 3 : p.band();
    }

    /** The core temperature eased for drawing (call once a frame). */
    public static float smoothedCore() {
        float c = value(BodyPayload.CORE);
        if (Float.isNaN(c)) return shown = Float.NaN;
        shown = Float.isNaN(shown) ? c : shown + (c - shown) * 0.2f;
        return shown;
    }

    /** The effect stage (BodyEffects.Stage), NORMAL when none or from an older server. */
    public static BodyEffects.Stage stage() {
        float v = value(BodyPayload.STAGE);
        return Float.isNaN(v) ? BodyEffects.Stage.NORMAL : BodyEffects.Stage.of(Math.round(v));
    }

    /** Shivering 0..1. */
    public static float shiver() {
        float v = value(BodyPayload.SHIVER);
        return Float.isNaN(v) ? 0f : Math.max(0f, Math.min(1f, v));
    }

    /** The server's body.effects: 0 off, 1 visual, 2 on (0 when unknown). */
    public static int mode() {
        float v = value(BodyPayload.MODE);
        return Float.isNaN(v) ? 0 : Math.round(v);
    }

    /** BodyEffects.BIT_* flags. */
    public static int bits() {
        float v = value(BodyPayload.EFFECT_BITS);
        return Float.isNaN(v) ? 0 : Math.round(v);
    }

    /** Whether the effect visuals (overlays, motion, label) apply now. Client thread. */
    public static boolean effectsVisible() {
        return visible() && mode() >= 1;
    }

    /** Felt temperature for the weather HUD, or NaN (off, immune players included: the number is still true). */
    public static float felt() {
        return value(BodyPayload.FELT);
    }
}
