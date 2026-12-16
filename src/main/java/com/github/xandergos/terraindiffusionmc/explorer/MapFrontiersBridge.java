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
import java.util.UUID;

/**
 * Reads the frontiers of MapFrontiers (an optional JourneyMap add-on) through its public server API, so the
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
     * The overworld's frontiers as plain maps: id, name1, name2, color (#rrggbb), webmap (whether the owner shows it on
     * web maps), personal, owner (the owner's name, when known), shape ("vertex", "path" or "chunk") and vertices [[x, z], ...] in block coordinates (chunk
     * shapes: chunks [[cx, cz], ...]). The global frontiers always (through the public API); the personal frontiers
     * of {@code viewer} too when one is given (the player whose /td-explore link the page was opened with) and
     * MapFrontiers' store can be reached, which the public API does not offer: other players' personal frontiers are
     * never returned.
     */
    static List<Map<String, Object>> overworldFrontiers(UUID viewer) {
        Object api = serverApi;
        if (api == null) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        int[] points = {0};
        try {
            Object frontiers = call(api, "frontiers");
            Class<?> dimClass = Class.forName(API + "model.DimensionId");
            Object dim = dimClass.getConstructor(String.class).newInstance("minecraft:overworld");
            Method list = frontiers.getClass().getMethod("listGlobalFrontiers", dimClass);
            list.setAccessible(true);
            for (Object v : (Collection<?>) list.invoke(frontiers, dim)) {
                if (out.size() >= MAX_FRONTIERS || points[0] >= MAX_POINTS) break;
                out.add(describe(v, false, points));
            }
        } catch (Throwable t) {
            LOG.debug("Terrain explorer: could not read MapFrontiers frontiers", t);
        }
        if (viewer != null) {
            try {
                for (Object v : personalViews(api, viewer)) {
                    if (out.size() >= MAX_FRONTIERS || points[0] >= MAX_POINTS) break;
                    out.add(describe(v, true, points));
                }
            } catch (Throwable t) {
                if (!personalWarned) {
                    personalWarned = true;
                    LOG.info("Terrain explorer: personal MapFrontiers frontiers cannot be read with this MapFrontiers "
                            + "version; showing global frontiers only ({})", t.toString());
                }
            }
        }
        return out;
    }

    private static volatile boolean personalWarned;

    private static Map<String, Object> describe(Object v, boolean personal, int[] points) throws ReflectiveOperationException {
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
        f.put("personal", personal);
        Object shape = call(v, "shape");
        String type = String.valueOf(call(shape, "type")).toLowerCase();
        f.put("shape", type);
        List<int[]> pts = new ArrayList<>();
        List<?> src = (List<?>) call(shape, type.equals("chunk") ? "chunks" : type.equals("path") ? "points" : "vertices");
        for (Object p : src) {
            if (points[0] >= MAX_POINTS) break;
            pts.add(new int[]{((Number) call(p, "x")).intValue(), ((Number) call(p, "z")).intValue()});
            points[0]++;
        }
        f.put(type.equals("chunk") ? "chunks" : "vertices", pts);
        try {   // the owner's name, where this MapFrontiers version gives one
            Object owner = call(v, "owner");
            Object name = owner == null ? null : call(owner, "name");
            if (name != null && !String.valueOf(name).isBlank()) f.put("owner", String.valueOf(name));
        } catch (ReflectiveOperationException | RuntimeException ignored) { }
        Object coll = call(v, "collectionId");
        if (coll instanceof Optional<?> o && o.isPresent()) f.put("collection", String.valueOf(o.get()));
        return f;
    }

    /**
     * The viewer's personal overworld frontiers as API views. The public API lists only global frontiers, so this
     * looks for MapFrontiers' own store behind the API object (TerritoriesManager.getAllPersonalFrontiers) and its
     * converter to the API's view; any change in those internals throws and the caller falls back to global only.
     */
    private static List<Object> personalViews(Object api, UUID viewer) throws ReflectiveOperationException {
        String pkg = "games.alejandrocoria.mapfrontiers.";
        Object manager = find(api, pkg + "server.territory.TerritoriesManager");
        Class<?> resolverType = Class.forName(pkg + "common.identity.PlayerNameResolver");
        Object resolver = find(api, resolverType.getName());
        if (manager == null || resolver == null) throw new NoSuchFieldException("MapFrontiers store not found");
        Class<?> idType = Class.forName(pkg + "common.identity.PlayerId");
        Object id = idType.getConstructor(UUID.class).newInstance(viewer);
        Class<?> dataType = Class.forName(pkg + "common.territory.frontier.FrontierData");
        Method list = manager.getClass().getMethod("getAllPersonalFrontiers", idType, net.minecraft.resources.ResourceKey.class);
        Method conv = Class.forName(pkg + "common.api.ApiConverters").getMethod("fromFrontier", dataType, resolverType);
        List<Object> out = new ArrayList<>();
        for (Object d : (Collection<?>) list.invoke(manager, id, net.minecraft.world.level.Level.OVERWORLD)) out.add(conv.invoke(null, d, resolver));
        return out;
    }

    /** The first object of (or assignable to) the named MapFrontiers class reachable from {@code root} through fields. */
    private static Object find(Object root, String className) throws ClassNotFoundException {
        Class<?> want = Class.forName(className);
        java.util.ArrayDeque<Object> queue = new java.util.ArrayDeque<>();
        java.util.Set<Object> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        queue.add(root);
        seen.add(root);
        while (!queue.isEmpty() && seen.size() < 4000) {
            Object o = queue.poll();
            if (want.isInstance(o)) return o;
            for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (java.lang.reflect.Field fd : c.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(fd.getModifiers()) || fd.getType().isPrimitive()) continue;
                    Object v;
                    try {
                        fd.setAccessible(true);
                        v = fd.get(o);
                    } catch (Throwable t) {
                        continue;
                    }
                    // only MapFrontiers' own objects (and the lambdas it made) are followed
                    if (v == null || !v.getClass().getName().startsWith("games.alejandrocoria.mapfrontiers.")) continue;
                    if (seen.add(v)) queue.add(v);
                }
            }
        }
        return null;
    }

    private static Object call(Object target, String name) throws ReflectiveOperationException {
        Method m = target.getClass().getMethod(name);
        m.setAccessible(true);
        return m.invoke(target);
    }
}
