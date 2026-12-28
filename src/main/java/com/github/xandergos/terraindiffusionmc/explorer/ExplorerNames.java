package com.github.xandergos.terraindiffusionmc.explorer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Names given to map features in the explorer (landmasses, summits, ocean basins, watersheds, rivers, volcanoes), kept
 * per world in {@code <world>/terrain-diffusion/explorer_names.json} as {id: name}. Ids are the features' own
 * ({@code kind:x:z}, the block position of the defining cell), so a name stays with the place. Every player sees the
 * same names; who may rename is the frontier-editing rule (a player's /td-explore link).
 */
final class ExplorerNames {
    private ExplorerNames() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    static final int MAX_NAME = 48, MAX_NAMES = 5000;
    static final Pattern ID = Pattern.compile("(land|peak|sea|shed|sink|river|volcano|atoll|range|lake|gulf):-?\\d{1,10}:-?\\d{1,10}");

    private static Path loadedFrom;
    private static final Map<String, String> NAMES = new LinkedHashMap<>();

    static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).normalize().resolve("terrain-diffusion").resolve("explorer_names.json");
    }

    /** The names of the open world (empty without one). */
    static synchronized Map<String, String> all(MinecraftServer server) {
        if (server == null) return Map.of();
        ensureLoaded(server);
        return Collections.unmodifiableMap(new LinkedHashMap<>(NAMES));
    }

    private static void ensureLoaded(MinecraftServer server) {
        ensureLoaded(file(server));
    }

    static void ensureLoaded(Path f) {
        if (f.equals(loadedFrom)) return;
        NAMES.clear();
        loadedFrom = f;
        JsonObject root = ExplorerFiles.read(f, "names");
        if (root == null) return;
        try {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("names").entrySet()) {
                if (NAMES.size() >= MAX_NAMES) break;
                if (!ID.matcher(e.getKey()).matches() || !e.getValue().isJsonPrimitive()) continue;
                String v = clean(e.getValue().getAsString());
                if (v != null) NAMES.put(e.getKey(), v);
            }
        } catch (Exception e) {
            ExplorerFiles.aside(f, "names", e.toString());
        }
    }

    /** A name as stored: trimmed, control characters removed, 1 to 48 characters; null when not acceptable. */
    static String clean(String s) {
        if (s == null) return null;
        s = s.replaceAll("[\\p{Cntrl}\\p{Cf}]", "").replaceAll("\\s+", " ").trim();
        if (s.isEmpty() || s.codePointCount(0, s.length()) > MAX_NAME) return null;
        return s;
    }

    /** Sets (name non-null) or resets (null) the name of a feature, and saves. */
    static synchronized void set(MinecraftServer server, String id, String name) throws IOException {
        ensureLoaded(server);
        if (name == null) NAMES.remove(id);
        else {
            if (!NAMES.containsKey(id) && NAMES.size() >= MAX_NAMES) throw new IllegalStateException("too many names");
            NAMES.put(id, name);
        }
        Path f = file(server);
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        JsonObject m = new JsonObject();
        for (Map.Entry<String, String> e : NAMES.entrySet()) m.addProperty(e.getKey(), e.getValue());
        root.add("names", m);
        ExplorerFiles.write(f, GSON.toJson(root));
    }

    static synchronized void forget() {
        NAMES.clear();
        loadedFrom = null;
    }
}
