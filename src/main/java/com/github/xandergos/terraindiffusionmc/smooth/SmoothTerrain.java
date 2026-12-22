package com.github.xandergos.terraindiffusionmc.smooth;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.world.level.Level;

import java.util.Locale;

/** Smooth terrain: natural ground as one rounded surface in place of cubes. Which part of it is on. */
public final class SmoothTerrain {
    /** Off; only drawn; drawn, and walked on. */
    public enum Mode {
        OFF, DRAWN, SOLID;

        /** By name as in the settings file; {@code other} for anything else. */
        public static Mode of(String name, Mode other) {
            for (Mode m : values()) {
                if (m.name().equalsIgnoreCase(name)) {
                    return m;
                }
            }
            return other;
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Told of every changed block that may change the surface around it, on the thread that changed it. */
    @FunctionalInterface
    public interface Listener {
        void changed(Level level, int x, int y, int z);
    }

    private static volatile Mode mode = Mode.of(TerrainDiffusionConfig.readString("terrain.smooth", "off"), Mode.OFF);
    private static volatile Listener listener;

    private SmoothTerrain() {
    }

    public static void init() {
        CommonLifecycleEvents.TAGS_LOADED.register((registries, client) -> SmoothRules.changed());
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> LevelCells.changedChunk(level, chunk.getPos().x(), chunk.getPos().z()));
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> LevelCells.changedChunk(level, chunk.getPos().x(), chunk.getPos().z()));
    }

    /** What is on. In a single player's game this is one setting for the world and the picture. */
    public static Mode mode() {
        return mode;
    }

    public static void mode(Mode now) {
        mode = now;
    }

    public static void listen(Listener to) {
        listener = to;
    }

    static void tell(Level level, int x, int y, int z) {
        Listener to = listener;
        if (to != null) {
            to.changed(level, x, y, z);
        }
    }
}
