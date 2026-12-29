package com.github.xandergos.terraindiffusionmc.pipeline;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Random numbers taken from the bits of a hash: a call such as {@code unit(h >>> 50)} is only a number between 0 and 1 when
 * the shift leaves as many bits as the function reads. Reads every call of a one-argument draw in the sources, draws
 * {@value #N} values with its shift and compares their mean, spread and largest value with those of an even draw.
 * Arguments: the source folders (default src/main/java).
 */
public final class DrawBitsCheck {
    private static final int N = 100_000;
    /** The draws that take a hash alone, by class and name. */
    private static final Pattern DRAW = Pattern.compile("static (?:float|double) (unit|u01|frac|rand01|u)\\(long (\\w+)\\) \\{\\s*return ([^;]+);");
    /** The two forms they have: the low bits over their number, or the high bits times (or over) a power of two. */
    private static final Pattern LOW = Pattern.compile("\\(\\w+ & (0x[0-9A-Fa-f]+)\\) / (?:\\(double\\) |\\(float\\) )?(0x[0-9A-Fa-f]+|[0-9.]+f?)");
    private static final Pattern HIGH = Pattern.compile("\\(\\w+ >>> (\\d+)\\) (?:\\* 0x1\\.0p-(\\d+)|\\* \\(1f / \\(1 << (\\d+)\\)\\)|/ \\(float\\) \\(1L << (\\d+)\\))");

    /** What a draw does with a hash: (h >>> shift & mask) / over. */
    private record Draw(int shift, long mask, double over) {
        static Draw of(String formula) {
            Matcher m = LOW.matcher(formula);
            if (m.matches()) {
                String d = m.group(2).replace("f", "");
                return new Draw(0, Long.decode(m.group(1)), m.group(2).startsWith("0x") ? Long.decode(m.group(2)) : Double.parseDouble(d));
            }
            m = HIGH.matcher(formula);
            if (!m.matches()) return null;
            for (int g = 2; g <= 4; g++) if (m.group(g) != null) return new Draw(Integer.parseInt(m.group(1)), -1L, Math.pow(2, Integer.parseInt(m.group(g))));
            return null;
        }

        double at(long h) {
            return (h >>> shift & mask) / over;
        }
    }
    private static final Pattern CALL = Pattern.compile("(?:\\b([A-Z]\\w*)\\.)?\\b(unit|u01|frac|rand01|u)\\(");
    /** A shift that is the last thing done to an argument, and what comes before it. */
    private static final Pattern SHIFT = Pattern.compile("(.*[^\\s<>])\\s*(>>>|>>|<<)\\s*(\\w+)");
    /** The same made in place: {@code (h >>> 40) / (float) (1L << 24)}, {@code (h >>> 11) * 0x1.0p-53}. */
    private static final Pattern PLACE = Pattern.compile(">>>?\\s*(\\d+)\\)\\s*(?:/\\s*(?:\\((?:float|double)\\)\\s*)?\\(1L? << (\\d+)\\)|\\*\\s*0x1(?:\\.0)?p-(\\d+))");
    /** Bits cut out by hand: {@code h >>> 40 & 0xFFFF} or {@code (h >>> 40) & 0xFFFF}. */
    private static final Pattern MASK = Pattern.compile("\\(?(\\w+)\\s*>>>\\s*(\\d+)\\)?\\s*&\\s*(0x[0-9A-Fa-f]+|\\d+)");

    public static void main(String[] a) throws IOException {
        List<String> bad = new ArrayList<>();
        Map<String, Draw> draws = new TreeMap<>();
        Map<Path, String> texts = new TreeMap<>();
        for (String root : a.length > 0 ? a : new String[]{"src/main/java"}) {
            try (var files = Files.walk(Path.of(root))) {
                for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".java"))::iterator) texts.put(p, Files.readString(p));
            }
        }
        for (var e : texts.entrySet()) {
            Matcher m = DRAW.matcher(e.getValue());
            while (m.find()) {
                Draw d = Draw.of(m.group(3).trim().replace("(mix(h) >>>", "(h >>>"));   // (mixing once more only changes the order of all numbers)
                String name = e.getKey().getFileName().toString().replace(".java", "") + "." + m.group(1);
                if (d == null) bad.add(name + ": unknown formula, read it: " + m.group(3).trim());
                else draws.put(name, d);
            }
        }
        int calls = 0, shifted = 0, places = 0, masks = 0;
        for (var e : texts.entrySet()) {
            String own = e.getKey().getFileName().toString().replace(".java", "");
            String[] lines = e.getValue().split("\n");
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].contains("static ") && lines[i].contains("(long ")) continue;
                Matcher m = CALL.matcher(lines[i]);
                while (m.find()) {
                    Draw f = draws.get((m.group(1) == null ? own : m.group(1)) + "." + m.group(2));
                    String arg = argument(lines[i], m.end());
                    if (f == null || arg == null) continue;
                    calls++;
                    String fault = null;
                    Matcher sh = SHIFT.matcher(arg);
                    if (sh.matches() && single(sh.group(1))) {
                        shifted++;
                        String by = sh.group(3).replaceAll("[lL]$", "");
                        fault = by.matches("\\d+") ? fault(f, sh.group(2), Integer.parseInt(by)) : "shift by a value not known here, read it";
                    }
                    if (fault != null) bad.add(own + ":" + (i + 1) + " " + m.group(2) + "(" + arg + ") " + fault);
                }
                m = PLACE.matcher(lines[i]);
                while (m.find()) {
                    places++;
                    int shift = Integer.parseInt(m.group(1)), bits = Integer.parseInt(m.group(2) != null ? m.group(2) : m.group(3));
                    if (shift + bits != 64) bad.add(own + ":" + (i + 1) + " " + m.group() + " leaves " + (64 - shift) + " bits and divides by " + bits);
                }
                m = MASK.matcher(lines[i]);
                while (m.find()) {
                    long mask = Long.decode(m.group(3));
                    masks++;
                    int bits = 64 - Long.numberOfLeadingZeros(mask);
                    if (Integer.parseInt(m.group(2)) + bits > 64) bad.add(own + ":" + (i + 1) + " " + m.group() + " reads " + bits + " bits, "
                            + (64 - Integer.parseInt(m.group(2))) + " are left (if the hash has 64)");
                }
            }
        }
        for (String s : bad) System.out.println("  " + s);
        System.out.println((bad.isEmpty() && calls > 30 ? "PASS" : "FAIL") + " draws from hashes are even between 0 and 1: " + bad.size() + " faults in "
                + calls + " calls of " + draws.size() + " functions (" + shifted + " with a shift), " + places + " made in place and " + masks + " masks");
        if (!bad.isEmpty()) System.exit(1);
    }

    /** The only argument of a call that opens before {@code from}, without brackets around all of it, or null where it has several or runs on. */
    private static String argument(String line, int from) {
        int depth = 0;
        for (int i = from; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '(' || c == '[') depth++;
            else if (c == ',' && depth == 0) return null;
            else if (c == ')' && depth-- == 0) {
                String s = line.substring(from, i).trim();
                while (s.startsWith("(") && closes(s)) s = s.substring(1, s.length() - 1).trim();
                return s;
            } else if (c == ']') depth--;
        }
        return null;
    }

    /** Whether the bracket that opens s is the one that ends it. */
    private static boolean closes(String s) {
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '(') depth++;
            else if (s.charAt(i) == ')' && --depth == 0) return i == s.length() - 1;
        }
        return false;
    }

    /** Whether the brackets of s match and nothing binds weaker than a shift in it (then the shift takes all of it). */
    private static boolean single(String s) {
        int depth = 0;
        for (char c : s.toCharArray()) {
            if (c == '(' || c == '[') depth++;
            else if ((c == ')' || c == ']') && --depth < 0) return false;
            else if (depth == 0 && "^|&?:=".indexOf(c) >= 0) return false;
        }
        return depth == 0;
    }

    private static String fault(Draw f, String op, int shift) {
        double sum = 0, square = 0, most = 0;
        long s = 42;
        for (int i = 0; i < N; i++) {
            long h = s += 0x9E3779B97F4A7C15L;
            h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
            h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
            h ^= h >>> 31;
            double v = f.at(op.equals("<<") ? h << shift : op.equals(">>") ? h >> shift : h >>> shift);
            sum += v;
            square += v * v;
            most = Math.max(most, v);
        }
        double mean = sum / N, spread = Math.sqrt(square / N - mean * mean);
        return Math.abs(mean - 0.5) > 0.01 || Math.abs(spread - 0.2887) > 0.01 ? String.format("mean %.4f, largest %.4f", mean, most) : null;
    }
}
