package com.github.xandergos.terraindiffusionmc.client.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.slf4j.LoggerFactory;

/** {@link SectionWindow} for Sodium: makes it for tall worlds, and says so when a Sodium of another make does not ask for it. */
public final class SodiumWindow {
    private static final int LOOK_AFTER = 200;
    /** The window in use: null in ordinary worlds and without Sodium. */
    private static volatile SectionWindow now;
    private static int ticks;

    private SodiumWindow() {
    }

    /** The window for a renderer that starts, or null: then it knows every section, as it always did. */
    public static SectionWindow start(ClientLevel level, int viewDistance) {
        return now = WidePos.on && level.getSectionsCount() > SectionWindow.most(viewDistance)
                ? new SectionWindow(viewDistance, level.getMinSectionY(), level.getMaxSectionY(), camera()) : null;
    }

    public static SectionWindow now() {
        return now;
    }

    public static int camera() {
        return (int) Math.floor(Minecraft.getInstance().gameRenderer.mainCamera().position().y) >> 4;
    }

    /** Called once from the client entrypoint. */
    public static void init() {
        if (!FabricLoader.getInstance().isModLoaded("sodium")) return;
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level == null) {
                ticks = 0;
                now = null;
            } else if (WidePos.on && ++ticks == LOOK_AFTER && now == null) {
                LoggerFactory.getLogger("terrain-diffusion-mc/cubic").warn("This version of Sodium ({}) is not known to the mod: it keeps every section of a tall world in memory, which can take gigabytes at large view distances",
                        FabricLoader.getInstance().getModContainer("sodium").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?"));
            }
        });
    }
}
