package com.github.xandergos.terraindiffusionmc.client.curve;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * World Curvature for Distant Horizons' own terrain shaders (no shader pack in use; a pack brings its own). Distant
 * Horizons can bend its terrain itself, by a radius, but at least 50 times as much as the Earth: its formula loses the
 * real curve in the rounding. So its shader gets our step for a radius beyond any of its own, and that radius is handed
 * over where Distant Horizons would hand over 0 (its own setting off).
 */
public final class DhCurve {
    private static final Logger LOG = LoggerFactory.getLogger(DhCurve.class);
    /** Distant Horizons' own radii end at 127 420; ours begin at 212 000 (30 m per block). */
    static final float OURS = 150_000f;
    private static final Pattern PLACE = Pattern.compile("if \\(uEarthRadius < -1\\.0f? \\|\\| uEarthRadius > 1\\.0f?\\)");
    private static final Pattern BLOCK = Pattern.compile("float uWorldYOffset;\\s*float uMircoOffset;\\s*float uEarthRadius;");
    private static final String STEP = "// Terrain Diffusion: far ground sinks on the round Earth\n"
            + "    if (uEarthRadius > 150000.0) vertexWorldPos.y -= dot(vertexWorldPos.xz, vertexWorldPos.xz) / (2.0 * uEarthRadius);\n"
            + "    else ";

    private static volatile boolean gl, blaze;

    private DhCurve() {
    }

    /** Distant Horizons' OpenGL terrain vertex shader with the step in it, or as it was. */
    public static String openGl(String source) {
        if (!ClientSettings.WORLD_CURVE_OFFERED) return source;
        String out = apply(source);
        gl = out != null;
        return gl ? out : source;
    }

    /** The same for the one it hands to the game's own renderer; there the radius must be the third of the block's floats. */
    public static String blaze(String source) {
        if (!ClientSettings.WORLD_CURVE_OFFERED) return source;
        String out = BLOCK.matcher(source).find() ? apply(source) : null;
        blaze = out != null;
        return blaze ? out : source;
    }

    static String apply(String source) {
        Matcher m = PLACE.matcher(source);
        if (m.find() && source.contains("vec3 vertexWorldPos")) {
            int from = m.start();
            if (!m.find()) return source.substring(0, from) + STEP + source.substring(from);
        }
        LOG.info("World Curvature: this Distant Horizons version bends its terrain differently; without a shader pack its terrain stays flat");
        return null;
    }

    /** The radius Distant Horizons is about to use (0: none), or ours (blocks). */
    public static float openGlRadius(float radius) {
        return gl ? radius(radius) : radius;
    }

    public static float blazeRadius(float radius) {
        return blaze ? radius(radius) : radius;
    }

    private static float radius(float radius) {
        float k = WorldCurvature.far();
        if (radius != 0f || k <= 0f) return radius;
        float ours = 0.5f / k;
        return ours > OURS ? ours : radius;
    }
}
