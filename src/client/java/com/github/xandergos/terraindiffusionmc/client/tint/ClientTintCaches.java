package com.github.xandergos.terraindiffusionmc.client.tint;

import com.github.xandergos.terraindiffusionmc.mixin.client.ClientLevelTintAccessor;
import net.minecraft.client.multiplayer.ClientLevel;

/** Drops vanilla's cached block colours of one chunk (and its neighbours), after its blended colours changed. */
final class ClientTintCaches {
    private ClientTintCaches() {
    }

    static void invalidate(ClientLevel level, int cx, int cz) {
        ((ClientLevelTintAccessor) level).terrainDiffusion$tintCaches()
                .forEach((resolver, cache) -> cache.invalidateForChunk(cx, cz));
    }
}
