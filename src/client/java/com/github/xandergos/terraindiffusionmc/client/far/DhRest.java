package com.github.xandergos.terraindiffusionmc.client.far;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiLevelType;
import com.seibel.distanthorizons.api.interfaces.config.IDhApiConfig;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiLevelLoadEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiWorldUnloadEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Distant Horizons rests in a world of 1 block = 1 metre, whose heights it cannot store, and the mod's own distant view draws
 * in its place: it draws nothing, makes no land and takes in no chunks. All of it through its interface for other mods, in the
 * running game only, never in its settings file, and given back when the world is left. Touched only when Distant Horizons is
 * installed.
 */
final class DhRest {
    private static final Logger LOG = LoggerFactory.getLogger(DhRest.class);
    private static final String WHO = "Terrain Diffusion, world of 1 block = 1 metre";
    /** The most blocks from the lowest to the highest that the game allows by itself; Distant Horizons can count to 4,096. */
    private static final int ORDINARY = 4064;
    private static volatile boolean resting, failed;

    private DhRest() {
    }

    static void init() {
        // (the first of the two comes before any chunk of the world does, the second when the last level is closed)
        DhApiEventRegister.on(DhApiLevelLoadEvent.class, new DhApiLevelLoadEvent() {
            @Override
            public void onLevelLoad(DhApiEventParam<EventParam> event) {
                guarded(() -> look(event.value.levelWrapper));
            }
        });
        DhApiEventRegister.on(DhApiWorldUnloadEvent.class, new DhApiWorldUnloadEvent() {
            @Override
            public void onWorldUnload(DhApiEventParam<EventParam> event) {
                guarded(DhRest::giveBack);
            }
        });
    }

    /** Whether the mod's own view may draw as far as Distant Horizons goes. */
    static boolean free() {
        return resting && !failed;
    }

    /** Whether this version of it did not let itself be told so. */
    static boolean failed() {
        return failed;
    }

    private static void look(IDhApiLevelWrapper level) {
        if (level.getMaxHeight() - level.getMinHeight() <= ORDINARY || resting) return;
        // (before Iris hears of it: it loads the pack anew when Distant Horizons stops drawing, and that once is to do for both)
        if (level.getLevelType() == EDhApiLevelType.SERVER_LEVEL) FarView.metres();
        IDhApiConfig configs = DhApi.Delayed.configs;
        DhApi.Delayed.worldProxy.setReadOnly(true);
        boolean done = configs.worldGenerator().enableDistantWorldGeneration().setValue(false, WHO)
                & configs.graphics().renderingEnabled().setValue(false, WHO);
        resting = true;
        if (!done) throw new IllegalStateException("its settings cannot be overridden");
        LOG.info("Distant Horizons rests in this world: it is {} blocks high", level.getMaxHeight() - level.getMinHeight());
    }

    private static void giveBack() {
        if (!resting) return;
        IDhApiConfig configs = DhApi.Delayed.configs;
        FarView.left();
        resting = false;
        configs.worldGenerator().enableDistantWorldGeneration().clearValue();
        configs.graphics().renderingEnabled().clearValue();
        // (it takes in chunks again by itself: it asks for that with every world anew)
        LOG.info("Distant Horizons draws again");
    }

    private static void guarded(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            failed = true;
            LOG.error("Distant Horizons {} could not be told to rest in a world of 1 block = 1 metre; there is no distant view then", DhApi.getModVersion(), t);
        }
    }
}
