package com.github.xandergos.terraindiffusionmc.config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;

/**
 * Changes single values in a player's {@code .properties} file. Everything else stays letter for letter: comments, the
 * order, keys this version does not know. The new text is written beside the file and put in its place in one step, so
 * that a crash or a full disk leaves the old file whole.
 */
public final class OptionsFile {
    private OptionsFile() {
    }

    /** What the file says; empty when there is none. */
    public static Properties read(Path file) throws IOException {
        Properties p = new Properties();
        if (Files.isRegularFile(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                p.load(in);
            } catch (IllegalArgumentException e) {   // a broken \\u escape
                throw new IOException(e.getMessage(), e);
            }
        }
        return p;
    }

    /**
     * Writes these values into the file. A key it does not have yet is put at its end, under the comment lines that
     * {@code comment} gives for it. Nothing is written when every value stands there already.
     */
    public static void write(Path file, Map<String, String> values, Function<String, List<String>> comment) throws IOException {
        String old = Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.ISO_8859_1) : "";
        String text = change(old, values, comment);
        if (text.equals(old) && !old.isEmpty()) return;
        replace(file, text);
    }

    /** Puts {@code text} in the place of the file in one step. */
    public static void replace(Path file, String text) throws IOException {
        Path real = Files.exists(file) ? file.toRealPath() : file.toAbsolutePath();   // (a link stays a link)
        Files.createDirectories(real.getParent());
        Path fresh = real.resolveSibling(real.getFileName() + ".new");
        try {
            Files.writeString(fresh, text, StandardCharsets.ISO_8859_1);
            try {
                Files.move(fresh, real, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(fresh, real, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(fresh);
        }
    }

    /** {@link #write} on the file's text. */
    static String change(String old, Map<String, String> values, Function<String, List<String>> comment) {
        String nl = old.contains("\r\n") ? "\r\n" : old.isEmpty() ? System.lineSeparator() : "\n";
        List<String> lines = new ArrayList<>(old.lines().toList());
        // where each key stands: its first line and the number of lines it runs over; of a key written twice the last counts
        Map<String, int[]> at = new LinkedHashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).stripLeading();
            if (t.isEmpty() || t.charAt(0) == '#' || t.charAt(0) == '!') continue;
            int from = i;
            StringBuilder whole = new StringBuilder(lines.get(i));
            while (runsOn(lines.get(i)) && i + 1 < lines.size()) whole.append('\n').append(lines.get(++i));
            for (String key : one(whole.toString()).stringPropertyNames()) at.put(key, new int[]{from, i - from + 1});
        }
        StringBuilder end = new StringBuilder();
        for (Map.Entry<String, String> e : values.entrySet()) {
            String key = e.getKey(), value = e.getValue();
            int[] p = at.get(key);
            if (p == null) {
                List<String> c = comment.apply(key);
                if (!c.isEmpty()) end.append(nl);
                for (String s : c) end.append(s).append(nl);
                end.append(line(key, value)).append(nl);
                continue;
            }
            if (value.equals(one(String.join("\n", lines.subList(p[0], p[0] + p[1]))).getProperty(key, "").trim())) continue;
            lines.set(p[0], line(key, value));
            for (int k = 1; k < p[1]; k++) lines.set(p[0] + k, null);
        }
        StringBuilder out = new StringBuilder();
        for (String l : lines) if (l != null) out.append(l).append(nl);
        return out.append(end).toString();
    }

    private static boolean runsOn(String line) {
        int n = 0;
        while (n < line.length() && line.charAt(line.length() - 1 - n) == '\\') n++;
        return n % 2 == 1;
    }

    private static Properties one(String text) {
        Properties p = new Properties();
        try {
            p.load(new StringReader(text));
        } catch (IOException | IllegalArgumentException e) {
            // no line of ours: it stays as it is
        }
        return p;
    }

    /** {@code key=value} with what the format wants escaped. */
    static String line(String key, String value) {
        Properties p = new Properties();
        p.setProperty(key, value);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            p.store(out, null);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toString(StandardCharsets.ISO_8859_1).lines().filter(l -> !l.startsWith("#")).findFirst().orElseThrow();
    }
}
