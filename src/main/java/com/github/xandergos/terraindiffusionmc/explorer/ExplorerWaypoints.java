package com.github.xandergos.terraindiffusionmc.explorer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The explorer's waypoints, kept per world in {@code <world>/terrain-diffusion/explorer_waypoints.json}. Every field
 * is checked before it is stored; the file is written whole through a temporary file, so a crash never leaves half of
 * it. All methods are synchronized: the web server answers on several threads.
 */
final class ExplorerWaypoints {

    private static final Logger LOG = LoggerFactory.getLogger(ExplorerWaypoints.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    static final int MAX_WAYPOINTS = 2000, MAX_NAME = 64, MAX_NOTE = 500;
    static final int MAX_COORD = 30_000_000;
    private static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern ID = Pattern.compile("[0-9a-f]{32}");

    record Waypoint(String id, String name, String note, String color, int x, Integer y, int z, long created) {}

    private static Path loadedFrom;
    private static final List<Waypoint> LIST = new ArrayList<>();

    private ExplorerWaypoints() {}

    static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).normalize().resolve("terrain-diffusion").resolve("explorer_waypoints.json");
    }

    private static void ensureLoaded(MinecraftServer server) {
        Path f = file(server);
        if (f.equals(loadedFrom)) return;
        LIST.clear();
        loadedFrom = f;
        if (!Files.isRegularFile(f)) return;
        try {
            JsonElement root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8));
            JsonArray arr = root.isJsonObject() && root.getAsJsonObject().has("waypoints")
                    ? root.getAsJsonObject().getAsJsonArray("waypoints") : new JsonArray();
            for (JsonElement e : arr) {
                if (!e.isJsonObject() || LIST.size() >= MAX_WAYPOINTS) continue;
                try {
                    Waypoint w = parse(e.getAsJsonObject(), null);
                    if (w != null) LIST.add(w);
                } catch (IllegalArgumentException ignored) {
                    // a bad entry is left out; the rest load
                }
            }
        } catch (Exception e) {
            LOG.warn("Explorer waypoints in {} could not be read; starting with none", f, e);
        }
    }

    static synchronized List<Waypoint> list(MinecraftServer server) {
        ensureLoaded(server);
        return List.copyOf(LIST);
    }

    static synchronized Waypoint add(MinecraftServer server, JsonObject in) throws IOException {
        ensureLoaded(server);
        if (LIST.size() >= MAX_WAYPOINTS) throw new IllegalArgumentException("Too many waypoints (" + MAX_WAYPOINTS + ")");
        Waypoint w = parse(in, UUID.randomUUID().toString().replace("-", ""));
        w = new Waypoint(w.id(), w.name(), w.note(), w.color(), w.x(), w.y(), w.z(), System.currentTimeMillis());
        LIST.add(w);
        save(server);
        return w;
    }

    static synchronized Waypoint update(MinecraftServer server, JsonObject in) throws IOException {
        ensureLoaded(server);
        String id = str(in, "id", 32);
        if (id == null || !ID.matcher(id).matches()) throw new IllegalArgumentException("bad id");
        for (int k = 0; k < LIST.size(); k++) {
            Waypoint old = LIST.get(k);
            if (!old.id().equals(id)) continue;
            JsonObject merged = toJson(old);
            for (String f : new String[]{"name", "note", "color", "x", "y", "z"})
                if (in.has(f)) merged.add(f, in.get(f));
            Waypoint w = parse(merged, id);
            w = new Waypoint(id, w.name(), w.note(), w.color(), w.x(), w.y(), w.z(), old.created());
            LIST.set(k, w);
            save(server);
            return w;
        }
        throw new IllegalArgumentException("no such waypoint");
    }

    static synchronized boolean delete(MinecraftServer server, String id) throws IOException {
        ensureLoaded(server);
        if (id == null || !ID.matcher(id).matches()) throw new IllegalArgumentException("bad id");
        boolean removed = LIST.removeIf(w -> w.id().equals(id));
        if (removed) save(server);
        return removed;
    }

    static synchronized void forget() {
        LIST.clear();
        loadedFrom = null;
    }

    private static void save(MinecraftServer server) throws IOException {
        Path f = file(server);
        Files.createDirectories(f.getParent());
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        JsonArray arr = new JsonArray();
        for (Waypoint w : LIST) arr.add(toJson(w));
        root.add("waypoints", arr);
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static JsonObject toJson(Waypoint w) {
        JsonObject o = new JsonObject();
        o.addProperty("id", w.id());
        o.addProperty("name", w.name());
        o.addProperty("note", w.note());
        o.addProperty("color", w.color());
        o.addProperty("x", w.x());
        if (w.y() != null) o.addProperty("y", w.y());
        o.addProperty("z", w.z());
        o.addProperty("created", w.created());
        return o;
    }

    /** A waypoint from untrusted JSON; throws IllegalArgumentException on anything out of bounds. */
    private static Waypoint parse(JsonObject o, String idOverride) {
        String id = idOverride != null ? idOverride : str(o, "id", 32);
        if (id == null || !ID.matcher(id).matches()) throw new IllegalArgumentException("bad id");
        String name = clean(str(o, "name", MAX_NAME));
        if (name == null || name.isEmpty()) throw new IllegalArgumentException("A waypoint needs a name");
        String note = clean(str(o, "note", MAX_NOTE));
        String color = str(o, "color", 7);
        if (color == null || !COLOR.matcher(color).matches()) color = "#ff5555";
        int x = coord(o, "x"), z = coord(o, "z");
        Integer y = null;
        if (o.has("y") && !o.get("y").isJsonNull()) {
            double v = num(o, "y");
            if (v < -2048 || v > 4096) throw new IllegalArgumentException("y out of range");
            y = (int) Math.round(v);
        }
        long created = o.has("created") && o.get("created").isJsonPrimitive() ? (long) num(o, "created") : 0L;
        return new Waypoint(id, name, note == null ? "" : note, color.toLowerCase(), x, y, z, created);
    }

    private static int coord(JsonObject o, String key) {
        double v = num(o, key);
        if (v < -MAX_COORD || v > MAX_COORD) throw new IllegalArgumentException(key + " out of range");
        return (int) Math.round(v);
    }

    static double num(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(key + " must be a number");
        double v = e.getAsDouble();
        if (!Double.isFinite(v)) throw new IllegalArgumentException(key + " must be finite");
        return v;
    }

    private static String str(JsonObject o, String key, int max) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) return null;
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw new IllegalArgumentException(key + " must be text");
        String s = e.getAsString();
        if (s.length() > max) throw new IllegalArgumentException(key + " is too long (at most " + max + ")");
        return s;
    }

    /** Control characters out (they would break the exported files), whitespace trimmed. */
    private static String clean(String s) {
        if (s == null) return null;
        StringBuilder b = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> {
            if (cp == '\n' && b.length() > 0) b.append(' ');
            else if (!Character.isISOControl(cp)) b.appendCodePoint(cp);
        });
        return b.toString().trim();
    }
}
