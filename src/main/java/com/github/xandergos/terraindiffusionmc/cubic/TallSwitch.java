package com.github.xandergos.terraindiffusionmc.cubic;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/**
 * Whether the game is made ready for worlds taller than 4,064 blocks (1 block = 1 metre). Read once, when the game starts: the hooks go into
 * its classes then or not at all. No class of the game may be named here, for it would be loaded before the hooks are.
 */
public final class TallSwitch {
    /** The option {@code worldgen.tall_worlds}; the start option {@code -Dtd.cubic=true} or {@code false} goes before it (for tests). */
    public static final boolean ON = read();

    private TallSwitch() {
    }

    private static boolean read() {
        String start = System.getProperty("td.cubic");
        return start != null ? Boolean.parseBoolean(start) : TerrainDiffusionConfig.readBoolean("worldgen.tall_worlds", true);
    }
}
