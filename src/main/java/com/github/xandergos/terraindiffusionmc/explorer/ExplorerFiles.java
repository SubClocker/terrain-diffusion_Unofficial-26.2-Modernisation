package com.github.xandergos.terraindiffusionmc.explorer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The small files of what players have written in the explorer (names, waypoints). Nobody can make them again, so they
 * are on the disk before they take the place of the old ones, and one that cannot be read is put aside, not written over.
 */
final class ExplorerFiles {
    /** The damaged files of the open world, as the page tells the player of them: what was in it, the file, what it is kept as (or "") and a number to know it by. */
    private static final List<Map<String, Object>> DAMAGED = new CopyOnWriteArrayList<>();

    private ExplorerFiles() {}

    static List<Map<String, Object>> damaged() {
        return List.copyOf(DAMAGED);
    }

    static void forget() {
        DAMAGED.clear();
    }

    /** The object in a file, which must have {@code part}; null: there is no file, or it could not be read and is put aside. */
    static JsonObject read(Path f, String part) {
        if (!Files.isRegularFile(f)) return null;
        try {
            JsonElement e = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8));
            if (e.isJsonObject() && e.getAsJsonObject().has(part)) return e.getAsJsonObject();
            aside(f, part, Files.size(f) == 0 ? "it is empty" : "it has no " + part);
        } catch (IOException | JsonParseException | IllegalStateException e) {
            aside(f, part, e.toString());
        }
        return null;
    }

    /** Keeps a file that cannot be read under another name, so that the next change does not write over what may still be in it. */
    static void aside(Path f, String part, String why) {
        Path to = null;
        String kept = "";
        try {
            for (int k = 1; k < 10 && (to == null || Files.exists(to)); k++) to = f.resolveSibling(f.getFileName() + ".damaged" + (k == 1 ? "" : "-" + k));
            Files.move(f, to, StandardCopyOption.REPLACE_EXISTING);
            kept = to.getFileName().toString();
            LoggerFactory.getLogger(ExplorerFiles.class).warn("{} is damaged ({}); the explorer starts without it and keeps the old file as {}", f, why, to.getFileName());
        } catch (IOException e) {
            LoggerFactory.getLogger(ExplorerFiles.class).warn("{} is damaged ({}) and could not be put aside: {}", f, why, e.toString());
        }
        DAMAGED.add(Map.of("what", part, "file", f.getFileName().toString(), "kept", kept, "id", part + System.currentTimeMillis()));
    }

    static void write(Path f, String text) throws IOException {
        write(f, text.getBytes(StandardCharsets.UTF_8));
    }

    static void write(Path f, byte[] data) throws IOException {
        Files.createDirectories(f.getParent());
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        try (FileChannel c = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            for (ByteBuffer b = ByteBuffer.wrap(data); b.hasRemaining(); ) c.write(b);
            c.force(true);
        }
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
