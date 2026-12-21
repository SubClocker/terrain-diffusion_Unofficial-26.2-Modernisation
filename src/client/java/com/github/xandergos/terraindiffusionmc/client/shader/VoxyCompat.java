package com.github.xandergos.terraindiffusionmc.client.shader;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Voxy's render distance. Voxy (0.2.19-beta for 26.2) has no public API for it, so this reads its
 * config, {@code me.cortex.voxy.client.config.VoxyConfig.CONFIG}, by reflection: the public
 * fields {@code sectionRenderDistance} (in Voxy's top-level sections of 32 chunks, 512 blocks; its
 * own traversal and its {@code vxRenderDistance} shader uniform use the same factor) and
 * {@code isRenderingEnabled()} (Voxy enabled, its rendering on and the hardware supported).
 * Touched only when Voxy is installed; should a later Voxy rename any of these, this returns 0
 * (the weather then reaches the vanilla or Distant Horizons distance) and logs nothing more.
 */
final class VoxyCompat {
    static final String CONFIG_CLASS = "me.cortex.voxy.client.config.VoxyConfig";
    /** Blocks in one unit of {@code sectionRenderDistance} (a level-4 section: 2^4 x 32 blocks). */
    static final int BLOCKS_PER_SECTION = 512;

    private static Field config, distance, enabled, enableRendering;
    private static Method renderingEnabled;
    private static boolean looked, broken;

    private VoxyCompat() {
    }

    /** How far Voxy draws, in blocks, or 0 when it draws nothing (or its config cannot be read). */
    static synchronized int renderDistanceBlocks() {
        if (!lookUp()) return 0;
        try {
            Object c = config.get(null);
            if (c == null) return 0;
            boolean on = renderingEnabled != null
                    ? (Boolean) renderingEnabled.invoke(c)
                    : enabled.getBoolean(c) && enableRendering.getBoolean(c);
            if (!on) return 0;
            float sections = distance.getFloat(c);
            return sections > 0f ? Math.round(sections * BLOCKS_PER_SECTION) : 0;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            broken = true;
            return 0;
        }
    }

    private static boolean lookUp() {
        if (broken) return false;
        if (looked) return true;
        looked = true;
        try {
            Class<?> c = Class.forName(CONFIG_CLASS, true, VoxyCompat.class.getClassLoader());
            config = c.getField("CONFIG");
            distance = c.getField("sectionRenderDistance");
            try {
                renderingEnabled = c.getMethod("isRenderingEnabled");
            } catch (NoSuchMethodException e) {
                enabled = c.getField("enabled");
                enableRendering = c.getField("enableRendering");
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            broken = true;
            return false;
        }
    }
}
