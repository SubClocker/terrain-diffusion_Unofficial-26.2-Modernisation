package com.github.xandergos.terraindiffusionmc.shader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Self-checking test (run its main from the project's folder): no shader source of ours declares a name that GLSL reserves. Most drivers let such
 * names pass, Mesa (Linux: AMD, Intel) refuses the whole pack for one of them. Reserved are names that start with gl_ (all but the built-in ones),
 * names with a double underscore, and the words GLSL keeps for later.
 */
public class ShaderNamesCheck {
    static final Set<String> BUILT_IN = Set.of("gl_Position", "gl_PointSize", "gl_ClipDistance", "gl_VertexID", "gl_InstanceID", "gl_PrimitiveID",
            "gl_Layer", "gl_FragCoord", "gl_FrontFacing", "gl_PointCoord", "gl_FragDepth", "gl_HelperInvocation", "gl_WorkGroupSize", "gl_WorkGroupID",
            "gl_LocalInvocationID", "gl_GlobalInvocationID", "gl_LocalInvocationIndex", "gl_NumWorkGroups", "gl_in", "gl_out", "gl_InvocationID",
            // compatibility names, which Iris replaces before the driver sees them
            "gl_Vertex", "gl_Normal", "gl_Color", "gl_MultiTexCoord0", "gl_MultiTexCoord1", "gl_MultiTexCoord2", "gl_TextureMatrix", "gl_NormalMatrix",
            "gl_ModelViewMatrix", "gl_ModelViewMatrixInverse", "gl_ProjectionMatrix", "gl_ProjectionMatrixInverse", "gl_ModelViewProjectionMatrix",
            "gl_FragData", "gl_FragColor", "gl_Fog");
    static final Pattern GL_NAME = Pattern.compile("\\bgl_\\w+");
    static final Pattern DOUBLE = Pattern.compile("\\b(?!__)\\w*[A-Za-z0-9]__\\w*");
    static final Pattern RESERVED = Pattern.compile("\\b(?:float|double|u?int|bool|[iub]?vec[234]|mat[234])\\s+(active|asm|cast|class|common|enum|extern|"
            + "external|filter|fixed|goto|half|inline|input|interface|long|namespace|noinline|output|packed|partition|patch|public|resource|sample|"
            + "short|sizeof|static|superp|template|this|typedef|union|unsigned|using|volatile)\\b");

    public static void main(String[] args) throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.walk(Path.of("src/client/resources/td_shaders"))) {
            s.filter(Files::isRegularFile).filter(p -> p.toString().matches(".*\\.(glsl|[vfgc]sh)")).forEach(files::add);
        }
        files.add(Path.of("src/client/java/com/github/xandergos/terraindiffusionmc/client/shader/ShaderPackInstaller.java")); // writes GLSL as text
        Set<String> bad = new TreeSet<>();
        for (Path p : files) {
            // comments out, line breaks kept
            String text = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL).matcher(Files.readString(p))
                    .replaceAll(m -> m.group().replaceAll("[^\\n]", ""));
            String[] lines = text.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                Matcher m = GL_NAME.matcher(lines[i]);
                while (m.find()) if (!BUILT_IN.contains(m.group())) bad.add(p + ":" + (i + 1) + ": " + m.group());
                if (p.toString().endsWith(".java")) continue; // the other two rules fit GLSL files only
                m = DOUBLE.matcher(lines[i]);
                while (m.find()) bad.add(p + ":" + (i + 1) + ": " + m.group());
                m = RESERVED.matcher(lines[i]);
                while (m.find()) bad.add(p + ":" + (i + 1) + ": " + m.group(1));
            }
        }
        bad.forEach(b -> System.out.println("FAIL reserved name " + b));
        System.out.println(files.size() + " files, " + bad.size() + " reserved names" + (bad.isEmpty() ? ": PASS" : ""));
        System.exit(bad.isEmpty() && files.size() > 20 ? 0 : 1);
    }
}
