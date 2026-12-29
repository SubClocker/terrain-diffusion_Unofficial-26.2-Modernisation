package com.github.xandergos.terraindiffusionmc.client.shader;

import com.mojang.blaze3d.opengl.GlStateManager;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.config.IDhApiConfig;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderCleanupEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Distant Horizons' render distance, and the water of the game after its own. Touched only when Distant Horizons is installed. */
final class DhCompat {
    private DhCompat() {
    }

    private static final Logger LOG = LoggerFactory.getLogger(DhCompat.class);
    private static boolean gaveUp;

    /**
     * Faces seen from behind stay hidden after Distant Horizons has drawn its water. Iris (1.11.4) switches that off for it
     * with a call of its own that the game keeps no record of, and with a shader pack in use Distant Horizons (3.4) switches it
     * on again in the game's record only, which says so already. A block of water has two tops in one plane, one to be seen
     * from below: the game drew both, twice as thick and in stripes that flickered. Both calls here go through the game's
     * record, so record and driver say the same after them, whatever they said before. Needs Iris too.
     */
    static void init() {
        DhApiEventRegister.on(DhApiBeforeRenderCleanupEvent.class, new DhApiBeforeRenderCleanupEvent() {
            @Override
            public void beforeCleanup(DhApiEventParam<DhApiRenderParam> event) {
                if (gaveUp) return;
                try {
                    if (!IrisCompat.shaderPackInUse()) return;   // (without a pack Distant Horizons tells the driver itself)
                    // (off first: while its record says "on" the game would do nothing)
                    GlStateManager._disableCull();
                    GlStateManager._enableCull();
                } catch (RuntimeException | LinkageError e) {
                    gaveUp = true;
                    LOG.warn("The water's faces seen from behind are left as Distant Horizons leaves them: with a shader pack the near water may show stripes ({})", e.toString());
                }
            }
        });
    }

    /** How far Distant Horizons draws, in blocks, or 0 when it draws nothing (or is not ready yet). */
    static int renderDistanceBlocks() {
        IDhApiConfig configs = DhApi.Delayed.configs;
        if (configs == null) return 0;
        Boolean enabled = configs.graphics().renderingEnabled().getValue();
        if (enabled != null && !enabled) return 0;
        Integer chunks = configs.graphics().chunkRenderDistance().getValue();
        return chunks == null ? 0 : chunks * 16;
    }
}
