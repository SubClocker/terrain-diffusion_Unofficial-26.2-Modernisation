package com.github.xandergos.terraindiffusionmc.client.curve;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import org.lwjgl.opengl.GL20;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * World Curvature for Voxy's far terrain. Voxy has no setting for it and shader packs cannot reach its vertex program,
 * so its shaders get one more step as Voxy reads them, in the running game only (nothing of Voxy's is changed on disk
 * or shipped with this mod): the corners of its quads sink, and so do the boxes that decide what is drawn at all.
 * Voxy and this mod change on their own, so everything the step relies on is looked up first in all four shaders; if
 * one line is not as expected, all four stay as they are, and {@link WorldCurvature} keeps the near ground flat with
 * them.
 */
public final class VoxyCurve {
    private static final Logger LOG = LoggerFactory.getLogger(VoxyCurve.class);
    private static final String UNIFORM = "td_voxy_curve";
    private static final String FUNCTION = "// Terrain Diffusion: far ground sinks on the round Earth\n"
            + "uniform vec2 " + UNIFORM + ";\n"
            + "float td_voxy_drop(vec2 d) { return " + UNIFORM + ".x * min(dot(d, d), " + UNIFORM + ".y); }\n"
            + "vec4 td_voxy_sink(vec3 p, vec3 eye) { return vec4(p.x, p.y - td_voxy_drop(p.xz - eye.xz), p.z, 1.0); }\n";

    /**
     * One shader: its name in Voxy; the line before which the function goes; the expression that becomes
     * {@code change}; names that must be declared in it.
     */
    private record Step(String shader, Pattern before, Pattern place, String change, List<Pattern> needs) {
    }

    private static final Pattern MAIN = Pattern.compile("(?m)^void\\s+main\\s*\\(\\s*\\)");
    private static final List<Step> STEPS = List.of(
            // the quads
            new Step("voxy:lod/gl46/quads3.vert", Pattern.compile("(?m)^vec4\\s+getQuadCornerPos\\s*\\("),
                    Pattern.compile("(?<=MVP \\* )vec4\\(point,\\s*1(?:\\.0)?f?\\)"), "td_voxy_sink(point, cameraSubPos)",
                    List.of(Pattern.compile("(?m)^\\s*vec3 cameraSubPos;"), Pattern.compile("vec3 point\\s*="))),
            // the sections' boxes, drawn to see which are hidden
            new Step("voxy:lod/gl46/cull/raster.vert", MAIN,
                    Pattern.compile("(?<=MVP \\* )vec4\\((vec3\\(pos\\)\\s*\\+\\s*offset\\s*\\*\\s*\\(1<<detail\\)),\\s*1(?:\\.0)?f?\\)"),
                    "td_voxy_sink($1, cameraSubPos)", List.of(Pattern.compile("(?m)^\\s*vec3 cameraSubPos;"))),
            // the boxes round the game's own chunks, in which Voxy draws nothing
            new Step("voxy:chunkoutline/outline.vsh", MAIN,
                    Pattern.compile("(?<=MVP \\* )vec4\\((vec3\\(cubeCornerI\\s*\\+\\s*origin\\)),\\s*1(?:\\.0)?f?\\)"),
                    "td_voxy_sink($1, negInnerBlock.xyz)", List.of(Pattern.compile("(?m)^\\s*vec4 negInnerBlock;"))),
            // the search for sections in view: the whole box by the drop at its middle
            new Step("voxy:lod/hierarchical/traversal_dev.comp", Pattern.compile("(?m)^void\\s+setupScreenspace\\s*\\("),
                    Pattern.compile("_frustumCulled\\s*=\\s*outsideFrustum\\(frustum, basePos, float\\(32<<node\\.lodLevel\\)\\);"),
                    "basePos.y -= td_voxy_drop(basePos.xz + float(16<<node.lodLevel));\n    $0",
                    List.of(Pattern.compile("vec3 basePos\\s*="))));

    /** What the four shaders gave: null before the first is asked for. */
    private static volatile Boolean fits;
    private static volatile boolean sent, reported;
    private static String why;

    private VoxyCurve() {
    }

    /** Whether Voxy's terrain sinks: its shaders were as expected, and a program of its was given the curve. */
    static boolean bends() {
        return sent && Boolean.TRUE.equals(fits);
    }

    /** Says once in the log that Voxy's terrain stays flat. */
    static void report() {
        if (reported) return;
        reported = true;
        LOG.info("World Curvature: this Voxy version draws its terrain differently{}; its terrain, and the ground near you while Voxy is on, stay flat",
                why == null ? "" : " (" + why + ")");
    }

    /** Voxy's shader as it is about to be compiled, with the step in it if it is one of the four. */
    public static String shader(String id, String source) {
        if (!ClientSettings.WORLD_CURVE_OFFERED) return source;
        for (Step step : STEPS) {
            if (!step.shader.equals(id)) continue;
            try {
                if (fits == null) check();
                if (!fits) return source;
                String out = apply(step, source);
                if (out != null) return out;
                fail(id);
            } catch (RuntimeException | LinkageError e) {
                fail(id + ", " + e);
            }
        }
        return source;
    }

    private static synchronized void check() {
        if (fits != null) return;
        for (Step step : STEPS) {
            String text = read(step.shader, 0);
            if (text == null || apply(step, text) == null) {
                fail(step.shader);
                return;
            }
        }
        fits = true;
    }

    private static void fail(String what) {
        why = what;
        fits = false;
        report();
    }

    /** The shader with the step, or null if it is not as expected. */
    static String apply(Step step, String source) {
        for (Pattern p : step.needs) if (!p.matcher(source).find()) return null;
        Matcher place = step.place.matcher(source);
        if (!place.find()) return null;
        int from = place.start();
        if (place.find()) return null;
        source = step.place.matcher(source).replaceFirst(step.change);
        Matcher before = step.before.matcher(source);
        if (!before.find() || before.start() > from) return null;
        int at = before.start();
        if (before.find()) return null;
        return source.substring(0, at) + FUNCTION + source.substring(at);
    }

    /** A shader file of Voxy's with its imports, as Voxy reads it. */
    private static String read(String id, int depth) {
        int colon = id.indexOf(':');
        String path = "/assets/" + id.substring(0, colon) + "/shaders/" + id.substring(colon + 1);
        try (InputStream in = VoxyCurve.class.getResourceAsStream(path)) {
            if (in == null || depth > 8) return null;
            StringBuilder out = new StringBuilder();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\r?\n", -1)) {
                if (line.startsWith("#import")) {
                    String part = read(line.substring(line.indexOf('<') + 1, line.indexOf('>')), depth + 1);
                    if (part == null) return null;
                    out.append(part);
                } else {
                    out.append(line).append('\n');
                }
            }
            return out.toString();
        } catch (IOException e) {
            return null;
        }
    }

    /** Where a program keeps the curve, -1 if it has none (most of Voxy's). */
    public static int find(int program) {
        return GL20.glGetUniformLocation(program, UNIFORM);
    }

    /** Gives the program in use the curve now. */
    public static void send(int location) {
        GL20.glUniform2f(location, Boolean.TRUE.equals(fits) ? WorldCurvature.far() : 0f, WorldCurvature.farEnd());
        sent = true;
    }
}
