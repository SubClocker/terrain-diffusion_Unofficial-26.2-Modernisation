package com.github.xandergos.terraindiffusionmc.explorer;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads the global frontiers of MapFrontiers (an optional JourneyMap add-on) through its public server API, so the
 * explorer can draw them like country borders. MapFrontiers is not a dependency: everything goes through reflection
 * and a {@link Proxy} for its server-plugin interface, and when the mod is missing (or its API changes) the explorer
 * simply shows no frontiers. Only reads; never creates, edits or deletes a frontier.
 */
public final class MapFrontiersBridge {

    private static final Logger LOG = LoggerFactory.getLogger(MapFrontiersBridge.class);
    private static final String API = "games.alejandrocoria.mapfrontiers.api.";
    private static final int MAX_FRONTIERS = 5000, MAX_POINTS = 200_000;

    private static volatile Object serverApi;
    private static volatile boolean registered;

    private MapFrontiersBridge() {}

    public static boolean installed() {
        return FabricLoader.getInstance().isModLoaded("mapfrontiers");
    }

    /** Registers the explorer as a MapFrontiers server plugin (once, at mod start); a no-op without MapFrontiers. */
    public static synchronized void register() {
        if (registered || !installed()) return;
        registered = true;
        try {
            Class<?> plugin = Class.forName(API + "plugin.IMapFrontiersServerPlugin");
            Object proxy = Proxy.newProxyInstance(MapFrontiersBridge.class.getClassLoader(), new Class<?>[]{plugin},
                    (p, m, args) -> switch (m.getName()) {
                        case "getModId" -> "terrain-diffusion-mc";
                        case "initialize" -> {
                            serverApi = args[0];
                            yield null;
                        }
                        case "shutdown" -> {
                            serverApi = null;
                            yield null;
                        }
                        case "hashCode" -> System.identityHashCode(p);
                        case "equals" -> p == args[0];
                        case "toString" -> "TerrainDiffusionExplorerFrontiers";
                        default -> null;
                    });
            Class.forName(API + "MapFrontiersAPI").getMethod("registerServerPlugin", plugin).invoke(null, proxy);
            LOG.info("Terrain explorer: MapFrontiers found; global frontiers will show on the explorer map");
        } catch (Throwable t) {
            LOG.warn("Terrain explorer: MapFrontiers is installed but its API could not be used; no frontiers on the map", t);
        }
    }

    /** Status for the page: "missing", "waiting" (installed, API not ready: no world open) or "ready". */
    static String status() {
        if (!installed()) return "missing";
        return serverApi == null ? "waiting" : "ready";
    }

    /**
     * The overworld's global frontiers as plain maps: id, name1, name2, color (#rrggbb), webmap (whether the owner
     * shows it on web maps), shape ("vertex", "path" or "chunk") and vertices [[x, z], ...] in block coordinates
     * (chunk shapes: chunks [[cx, cz], ...]).
     */
    static List<Map<String, Object>> overworldFrontiers() {
        Object api = serverApi;
        if (api == null) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            Object frontiers = call(api, "frontiers");
            Class<?> dimClass = Class.forName(API + "model.DimensionId");
            Object dim = dimClass.getConstructor(String.class).newInstance("minecraft:overworld");
            Method list = frontiers.getClass().getMethod("listGlobalFrontiers", dimClass);
            list.setAccessible(true);
            Collection<?> views = (Collection<?>) list.invoke(frontiers, dim);
            int points = 0;
            for (Object v : views) {
                if (out.size() >= MAX_FRONTIERS || points >= MAX_POINTS) break;
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("id", String.valueOf(call(v, "id")));
                f.put("name1", String.valueOf(call(v, "name1")));
                f.put("name2", String.valueOf(call(v, "name2")));
                int color = ((Number) call(v, "color")).intValue();
                f.put("color", String.format("#%06x", color & 0xFFFFFF));
                Collection<?> vis = (Collection<?>) call(v, "visibility");
                boolean webmap = false, webmapName = false;
                for (Object flag : vis) {
                    String n = String.valueOf(flag);
                    if (n.equals("Webmap")) webmap = true;
                    if (n.equals("WebmapName")) webmapName = true;
                }
                f.put("webmap", webmap);
                f.put("webmapName", webmapName);
                Object shape = call(v, "shape");
                String type = String.valueOf(call(shape, "type")).toLowerCase();
                f.put("shape", type);
                List<int[]> pts = new ArrayList<>();
                List<?> src = (List<?>) call(shape, type.equals("chunk") ? "chunks" : type.equals("path") ? "points" : "vertices");
                for (Object p : src) {
                    if (points >= MAX_POINTS) break;
                    pts.add(new int[]{((Number) call(p, "x")).intValue(), ((Number) call(p, "z")).intValue()});
                    points++;
                }
                f.put(type.equals("chunk") ? "chunks" : "vertices", pts);
                Object coll = call(v, "collectionId");
                if (coll instanceof Optional<?> o && o.isPresent()) f.put("collection", String.valueOf(o.get()));
                out.add(f);
            }
        } catch (Throwable t) {
            LOG.debug("Terrain explorer: could not read MapFrontiers frontiers", t);
        }
        return out;
    }

    private static Object call(Object target, String name) throws ReflectiveOperationException {
        Method m = target.getClass().getMethod(name);
        m.setAccessible(true);
        return m.invoke(target);
    }
}
