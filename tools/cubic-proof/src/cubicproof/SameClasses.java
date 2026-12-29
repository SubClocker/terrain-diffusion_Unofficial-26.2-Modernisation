package cubicproof;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceClassVisitor;
import org.objectweb.asm.util.TraceMethodVisitor;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Compares what mixin made of the game's classes in several runs (folders written with -Dmixin.debug.export=true): every field,
 * method, instruction and annotation, whatever their order, without the names mixin makes up afresh in every run.
 */
final class SameClasses {
    /** -Dbag=true: the instructions of a method in any order. */
    private static final boolean BAG = Boolean.getBoolean("bag");

    private static String plain(String s) {
        return s.replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "ID").replaceAll("[mf]d[0-9a-f]{6}(?=\\$)", "MD")
                .replaceAll("\\$md\\$[0-9a-f]{6}\\$[0-9a-f]+", "\\$MD").replaceAll("\\$[a-z]{3}[0-9a-z]{3}\\$", "\\$NAME\\$")
                .replaceAll("(mixinextras\\$[\\w$]*?\\$?)\\d+(?![\\w$])", "$1N")
                .replaceAll("(MD\\$[\\w$-]*\\$\\d+)\\$[0-9a-f]+(?=\\()", "$1");
    }

    private static String text(byte[] b) {
        ClassNode c = new ClassNode();
        new ClassReader(b).accept(c, ClassReader.SKIP_DEBUG);
        List<String> parts = new ArrayList<>();
        for (var m : c.methods) {
            Textifier t = new Textifier();
            m.accept(new TraceMethodVisitor(t));
            StringWriter w = new StringWriter();
            t.print(new PrintWriter(w, true));
            if (BAG) { // Fabric's own hooks of equal rank come in another order from run to run
                String[] q = plain(w.toString()).replaceAll("\\bL\\d+\\b", "L").split("\n");
                java.util.Arrays.sort(q);
                w = new StringWriter();
                w.append(String.join("\n", q));
            }
            parts.add(plain(m.access + " " + m.name + m.desc + " " + m.exceptions + "\n" + w));
        }
        c.methods.clear();
        c.interfaces.sort(null);
        for (var f : c.fields) parts.add(plain("field " + f.access + " " + f.name + " " + f.desc + " " + f.signature + " " + f.value));
        c.fields.clear();
        StringWriter w = new StringWriter();
        c.accept(new TraceClassVisitor(new PrintWriter(w)));
        for (String l : plain(w.toString()).split("\n")) {
            String[] q = l.trim().split("[;,] ?| implements ");
            java.util.Arrays.sort(q); // the interfaces stand in any order
            parts.add("head " + String.join(";", q));
        }
        parts.sort(null);
        return String.join("\n", parts);
    }

    private static Map<String, String> tree(Path r) throws IOException {
        Map<String, String> o = new TreeMap<>();
        try (var s = Files.walk(r)) {
            for (Path p : (Iterable<Path>) s.filter(q -> q.toString().endsWith(".class"))::iterator) o.put(r.relativize(p).toString(), Integer.toHexString(text(Files.readAllBytes(p)).hashCode()) + text(Files.readAllBytes(p)).length());
        }
        return o;
    }

    public static void main(String[] a) throws IOException {
        if (a[0].equals("-show")) { // two class files
            Files.writeString(Path.of(a[1] + ".txt"), text(Files.readAllBytes(Path.of(a[1]))));
            Files.writeString(Path.of(a[2] + ".txt"), text(Files.readAllBytes(Path.of(a[2]))));
            return;
        }
        Map<String, String> first = null, last = null;
        String name = null;
        for (String d : a) {
            Map<String, String> t = tree(Path.of(d));
            System.out.println(d.replaceAll("/?\\.mixin.*", "").replaceAll(".*/", "") + ": " + t.size() + " classes changed by mixins");
            if (first == null) {
                first = t;
                name = d.replaceAll("/?\\.mixin.*", "").replaceAll(".*/", "");
            } else {
                var keys = new TreeSet<>(first.keySet());
                keys.addAll(t.keySet());
                Map<String, String> f = first;
                keys.removeIf(k -> java.util.Objects.equals(f.get(k), t.get(k)));
                System.out.println("  against " + name + ": " + keys.size() + " different " + keys.stream().map(k -> k.replaceAll(".*/|\\.class", "")).toList());
            }
        }
    }
}
