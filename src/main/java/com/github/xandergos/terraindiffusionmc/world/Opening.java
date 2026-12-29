package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.StartProgress;
import net.minecraft.server.MinecraftServer;
import org.slf4j.LoggerFactory;

import java.lang.ref.WeakReference;
import java.util.function.Supplier;

/**
 * The very first opening of a world, while the place to start at is looked for: the server's thread waits for land then,
 * with slow terrain models for minutes, and cannot hear that the game is to end. Whoever ends it says so here.
 */
public final class Opening {
    private static WeakReference<MinecraftServer> stopped = new WeakReference<>(null), gaveUp = new WeakReference<>(null);
    private static LocalTerrainProvider.Wish wish;

    private Opening() {
    }

    /** What {@code search} finds, or null when the server was told to stop before it was through. */
    public static <T> T search(MinecraftServer server, Supplier<T> search) {
        LocalTerrainProvider.Wish mine = LocalTerrainProvider.Wish.withTiles();
        synchronized (Opening.class) {
            wish = mine;
            if (stopped.refersTo(server)) mine.drop();
        }
        try {
            StartProgress.spawn(true);
            return LocalTerrainProvider.forWish(mine, search::get);
        } catch (LocalTerrainProvider.Unwanted e) {
            synchronized (Opening.class) {
                gaveUp = new WeakReference<>(server);
            }
            LoggerFactory.getLogger(Opening.class).info("Told to stop while looking for the place to start at: it is looked for again the next time this world is opened");
            return null;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            StartProgress.spawn(false);
            synchronized (Opening.class) {
                wish = null;
            }
        }
    }

    /**
     * The server is to stop, also when it is not open yet. Safe from any thread. Land that chunks wait for is let go here, not
     * only when the server's thread hears of it: that thread may itself be waiting for such a chunk. (Not before it is open:
     * then the game waits until the chunks that are always loaded are finished, for ever if one of them were given up.)
     */
    public static void stop(MinecraftServer server) {
        if (server.isReady()) LocalTerrainProvider.dropWorld();
        LocalTerrainProvider.Wish w;
        synchronized (Opening.class) {
            stopped = new WeakReference<>(server);
            w = wish;
        }
        if (w != null) w.drop();
    }

    /** Whether this server never found out where to start. */
    public static synchronized boolean gaveUp(MinecraftServer server) {
        return gaveUp.refersTo(server);
    }
}
