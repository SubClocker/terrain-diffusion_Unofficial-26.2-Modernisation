package com.github.xandergos.terraindiffusionmc.surf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Self-checking test (run its main from the project's folder): what the surf's vertices bring is what the packs' patched water program reads,
 * on every graphics driver. Iris (1.11) fixes an attribute's place by its name in the vertex format; mc_Entity it calls iris_Entity in the
 * program, so nothing fixes that one's place, and only some drivers find it. A program that knew the surf by it drew the whole sheet as a block of
 * no kind, a strip of the block atlas along its outer edge. So: the program must not read mc_Entity for the surf, must know its vertices by a value no
 * block has, must say itself that they are water, and the sprite's place must come back exact from the number it shares.
 */
public class SurfVertexCheck {
    /** The attributes of Iris's terrain format whose names its programs keep. */
    private static final List<String> KEPT = List.of("mc_midTexCoord", "at_tangent", "at_midBlock");
    private static final List<String> BAD = new ArrayList<>();

    public static void main(String[] args) throws IOException {
        String shader = plain("src/client/resources/td_shaders/photon/td_photon_surf_vertex.glsl");
        String java = plain("src/client/java/com/github/xandergos/terraindiffusionmc/client/surf/SurfVertices.java");
        Matcher m = Pattern.compile("\\b(?:mc|at)_\\w+").matcher(shader);
        while (m.find()) if (!KEPT.contains(m.group())) fail("the surf's vertex program reads " + m.group() + ", whose place no one fixes");
        // the mark: told apart from the blocks' 1 and -1
        double mark = number(java, "\\bMARK = (\\d+);") / 127;
        m = Pattern.compile("if \\(at_tangent\\.w > ([\\d.]+) && at_tangent\\.w < ([\\d.]+)\\)").matcher(shader);
        if (!m.find()) fail("the surf's vertices are not known by at_tangent");
        else {
            double from = Double.parseDouble(m.group(1)), to = Double.parseDouble(m.group(2));
            if (!(mark > from + 0.02 && mark < to - 0.02)) fail("the mark " + mark + " is not between " + from + " and " + to);
            if (to > 0.98 || from < 0) fail("a block's tangent would pass for the surf's");
        }
        if (!shader.contains("material_mask = uint(MATERIAL_WATER)")) fail("the program does not say that the surf is water");
        // the sprite's place: all that is added to it is bounded and a whole number, whatever the waves do
        double way = number(java, "\\bWAY = ([\\d.]+)f?;");
        if (Pattern.compile("sprite[UV] \\+ (?!steps\\()").matcher(java).find()) fail("a number without a bound shares a float with the sprite's place");
        double off = 0;
        if (way > 0) {
            for (float w : new float[]{0, 0.3f, -0.3f, 5, -5, 1e9f, -1e9f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
                int steps = Math.round(64 * Math.max((float) -way, Math.min((float) way, w)));
                for (int px = 8; px < 4096; px += 16) {
                    float at = px / 4096f, packed = at + steps;
                    off = Math.max(off, Math.abs(packed - Math.floor(packed) - at) * 4096);
                }
            }
            if (off > 0.5) fail("the sprite's place is off by " + off + " pixels");
        }
        BAD.forEach(b -> System.out.println("FAIL " + b));
        System.out.printf("the surf's vertices: mark %.3f, sprite within %.2f of a pixel in an atlas of 4096%s%n", mark, off, BAD.isEmpty() ? ": PASS" : "");
        System.exit(BAD.isEmpty() ? 0 : 1);
    }

    private static void fail(String s) {
        if (!BAD.contains(s)) BAD.add(s);
    }

    private static double number(String text, String pattern) {
        Matcher m = Pattern.compile(pattern).matcher(text);
        if (m.find()) return Double.parseDouble(m.group(1));
        fail("no " + pattern);
        return Double.NaN;
    }

    /** A source without its comments. */
    private static String plain(String file) throws IOException {
        return Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL).matcher(Files.readString(Path.of(file))).replaceAll("");
    }
}
