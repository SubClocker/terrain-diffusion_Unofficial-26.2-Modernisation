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
 * simply shows no frontiers.
 *
 * <p>Writing (create, rename, recolour, reshape, delete; see {@link #create}, {@link #update}, {@link #delete}) goes
 * through MapFrontiers' own server operations, on the server thread, as the player whose /td-explore link the page
 * was opened with: MapFrontiers then applies its own permission rules (personal frontiers of that player, global
 * frontiers as its settings allow), saves, and sends the change to every client, exactly as if the player had edited
 * the frontier on the MapFrontiers map. Those operations are not part of the public API (which only knows global
 * frontiers and asks no permission), so when they cannot be found the bridge falls back to the public API, for global
 * frontiers and operators only.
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
        if (testStore != null) return "ready";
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
        Store ts = testStore;
        if (ts != null) return ts.list(viewer);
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

    // =========================================================================
    // Writing
    // =========================================================================

    /** A refusal the page shows as it is, with the HTTP status to answer with. */
    static final class EditException extends Exception {
        final int status;

        EditException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    /**
     * A frontier store as the explorer uses it. MapFrontiers itself is reached through the reflection below; the
     * explorer's self-tests put a stand-in here ({@link #setStoreForTests}) so the HTTP endpoints, their checks and the
     * page can be exercised without a game.
     */
    interface Store {
        List<Map<String, Object>> list(UUID viewer);

        Map<String, Object> create(UUID viewer, String viewerName, boolean personal, String name1, String name2, int color,
                                   List<int[]> vertices) throws EditException;

        /** name1, name2, color and vertices are null when they stay as they are. */
        Map<String, Object> update(UUID viewer, String viewerName, UUID id, String name1, String name2, Integer color,
                                   List<int[]> vertices) throws EditException;

        void delete(UUID viewer, String viewerName, UUID id) throws EditException;
    }

    private static volatile Store testStore;

    /** Self-tests only: a stand-in for MapFrontiers (null to remove it). */
    static void setStoreForTests(Store store) {
        testStore = store;
    }

    static Map<String, Object> create(net.minecraft.server.MinecraftServer server, UUID viewer, String viewerName, boolean personal,
                                      String name1, String name2, int color, List<int[]> vertices) throws EditException {
        Store ts = testStore;
        if (ts != null) return ts.create(viewer, viewerName, personal, name1, name2, color, vertices);
        return onServer(server, () -> live(server, viewer, viewerName, "create", null, personal, name1, name2, color, vertices));
    }

    static Map<String, Object> update(net.minecraft.server.MinecraftServer server, UUID viewer, String viewerName, UUID id,
                                      String name1, String name2, Integer color, List<int[]> vertices) throws EditException {
        Store ts = testStore;
        if (ts != null) return ts.update(viewer, viewerName, id, name1, name2, color, vertices);
        return onServer(server, () -> live(server, viewer, viewerName, "update", id, false, name1, name2, color, vertices));
    }

    static void delete(net.minecraft.server.MinecraftServer server, UUID viewer, String viewerName, UUID id) throws EditException {
        Store ts = testStore;
        if (ts != null) {
            ts.delete(viewer, viewerName, id);
            return;
        }
        onServer(server, () -> live(server, viewer, viewerName, "delete", id, false, null, null, null, null));
    }

    private interface Edit {
        Map<String, Object> run() throws EditException;
    }

    /** Runs the edit on the server thread (MapFrontiers' store is not thread-safe) and waits for it. */
    private static Map<String, Object> onServer(net.minecraft.server.MinecraftServer server, Edit edit) throws EditException {
        if (server == null) throw new EditException(409, "No world is open.");
        Object r;
        try {
            r = server.submit(() -> {
                try {
                    Map<String, Object> m = edit.run();
                    return (Object) (m == null ? Map.of() : m);
                } catch (EditException e) {
                    return e;
                } catch (Throwable t) {
                    LOG.warn("Terrain explorer: frontier edit failed", t);
                    return new EditException(500, "MapFrontiers failed: " + t);
                }
            }).get(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EditException(503, "Interrupted.");
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw new EditException(503, "The server is busy; try again.");
        }
        if (r instanceof EditException e) throw e;
        @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) r;
        return m;
    }

    private static final String PKG = "games.alejandrocoria.mapfrontiers.";
    private static volatile boolean playerPathWarned;

    /** One edit against MapFrontiers, on the server thread. */
    private static Map<String, Object> live(net.minecraft.server.MinecraftServer server, UUID viewer, String viewerName, String op,
                                            UUID id, boolean personal, String name1, String name2, Integer color,
                                            List<int[]> vertices) throws EditException {
        Object api = serverApi;
        if (api == null) throw new EditException(409, installed() ? "MapFrontiers is not ready: open a world first." : "MapFrontiers is not installed.");
        net.minecraft.server.level.ServerPlayer player = server.getPlayerList().getPlayer(viewer);
        if (player == null) throw new EditException(403, viewerName + " is not online: frontiers are edited as the player who opened the explorer.");
        try {
            PlayerOps ops = null;
            try {
                Object service = find(api, PKG + "server.territory.ServerTerritoryOperationService");
                Object resolver = find(api, PKG + "common.identity.PlayerNameResolver");
                if (service == null || resolver == null) throw new NoSuchFieldException("MapFrontiers operation service not found");
                ops = new PlayerOps(service, resolver);
            } catch (ReflectiveOperationException | LinkageError e) {
                if (!playerPathWarned) {
                    playerPathWarned = true;
                    LOG.info("Terrain explorer: MapFrontiers' player operations cannot be reached with this version; "
                            + "frontier edits use the public API (global frontiers, operators only) ({})", e.toString());
                }
            }
            if (ops != null) return ops.run(player, viewer, op, id, personal, name1, name2, color, vertices);
            // the public API asks no permission: the same rule as /tp
            if (!net.minecraft.commands.Commands.hasPermission(net.minecraft.commands.Commands.LEVEL_GAMEMASTERS).test(player.createCommandSourceStack()))
                throw new EditException(403, "With this MapFrontiers version the explorer can only edit global frontiers, and only for operators; "
                        + viewerName + " is not one.");
            return publicApi(api, viewer, viewerName, op, id, personal, name1, name2, color, vertices);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            if (c instanceof IllegalArgumentException || c instanceof IllegalStateException)
                throw new EditException(400, "MapFrontiers refused: " + c.getMessage());
            LOG.warn("Terrain explorer: MapFrontiers threw on a frontier edit", c);
            throw new EditException(500, "MapFrontiers failed: " + c);
        } catch (ReflectiveOperationException | LinkageError e) {
            LOG.warn("Terrain explorer: frontier edit not possible with this MapFrontiers version", e);
            throw new EditException(501, "This MapFrontiers version cannot be edited from the explorer (" + e + ").");
        }
    }

    private static Object mutation(String name1, String name2, Integer color, List<int[]> vertices) throws ReflectiveOperationException {
        Class<?> mt = Class.forName(API + "model.FrontierMutation");
        Object b = mt.getMethod("builder").invoke(null);
        Class<?> bt = b.getClass();
        if (name1 != null) bt.getMethod("name1", String.class).invoke(b, name1);
        if (name2 != null) bt.getMethod("name2", String.class).invoke(b, name2);
        if (color != null) bt.getMethod("color", Integer.class).invoke(b, color);
        if (vertices != null) {
            Class<?> st = Class.forName(API + "model.FrontierShape");
            bt.getMethod("shape", st).invoke(b, vertexShape(vertices));
        }
        return bt.getMethod("build").invoke(b);
    }

    private static Object vertexShape(List<int[]> vertices) throws ReflectiveOperationException {
        java.lang.reflect.Constructor<?> pc = Class.forName(API + "model.Point2i").getConstructor(int.class, int.class);
        List<Object> pts = new ArrayList<>();
        for (int[] v : vertices) pts.add(pc.newInstance(v[0], v[1]));
        return Class.forName(API + "model.FrontierShape").getMethod("vertex", List.class).invoke(null, pts);
    }

    private static final String ONLY_POLYGONS = "Only polygon frontiers can be reshaped here; chunk and path frontiers can be renamed, recoloured and deleted.";

    /**
     * MapFrontiers' own server operations for a player (the ones its network packets call): they check the player's
     * permission, change the store, mark it for saving and queue the packets that bring every client up to date.
     */
    private static final class PlayerOps {
        final Object ops, resolver;
        final Class<?> opsT, dataT, changeT, specT, resultT, idT;
        final Method getFrontier, update, delete, create, fromMutation, changeEmpty, syncHash, conv, getPersonal;

        PlayerOps(Object ops, Object resolver) throws ReflectiveOperationException {
            this.ops = ops;
            this.resolver = resolver;
            Class<?> sp = net.minecraft.server.level.ServerPlayer.class;
            opsT = Class.forName(PKG + "server.territory.ServerTerritoryOperationService");
            Class<?> resolverT = Class.forName(PKG + "common.identity.PlayerNameResolver");
            dataT = Class.forName(PKG + "common.territory.frontier.FrontierData");
            changeT = Class.forName(PKG + "common.territory.frontier.FrontierChange");
            specT = Class.forName(PKG + "common.territory.frontier.FrontierCreateSpec");
            resultT = Class.forName(PKG + "server.territory.ServerTerritoryOperationResult");
            idT = Class.forName(PKG + "common.identity.PlayerId");
            getFrontier = opsT.getMethod("getFrontier", UUID.class);
            update = opsT.getMethod("updateFrontier", sp, UUID.class, changeT, long.class);
            delete = opsT.getMethod("deleteFrontier", sp, UUID.class);
            create = opsT.getMethod("createFrontier", sp, specT);
            fromMutation = changeT.getMethod("fromMutation", dataT, Class.forName(API + "model.FrontierMutation"));
            changeEmpty = changeT.getMethod("isEmpty");
            syncHash = dataT.getMethod("computeSyncHash");
            getPersonal = dataT.getMethod("getPersonal");
            conv = Class.forName(PKG + "common.api.ApiConverters").getMethod("fromFrontier", dataT, resolverT);
        }

        Map<String, Object> run(net.minecraft.server.level.ServerPlayer player, UUID viewer, String op, UUID id, boolean personal,
                                String name1, String name2, Integer color, List<int[]> vertices)
                throws ReflectiveOperationException, EditException {
            String who = player.getName().getString();
            if (op.equals("create")) {
                Object data = finish(create.invoke(ops, player, newSpec(viewer, personal, name1, name2, color, vertices)), who,
                        personal ? "create a personal frontier" : "create a global frontier (MapFrontiers' settings decide who may)");
                LOG.info("Terrain explorer: {} created the {} frontier '{} {}'", who, personal ? "personal" : "global", name1, name2);
                return describe(conv.invoke(null, data, resolver), personal, new int[1]);
            }
            Object data = getFrontier.invoke(ops, id);
            if (data == null) throw new EditException(404, "This frontier no longer exists.");
            boolean pers = (Boolean) getPersonal.invoke(data);
            if (op.equals("delete")) {
                finish(delete.invoke(ops, player, id), who, "delete this frontier");
                LOG.info("Terrain explorer: {} deleted frontier {}", who, id);
                return Map.of();
            }
            if (vertices != null) {
                Object shape = call(call(conv.invoke(null, data, resolver), "shape"), "type");
                if (!"vertex".equalsIgnoreCase(String.valueOf(shape))) throw new EditException(400, ONLY_POLYGONS);
            }
            Object change = fromMutation.invoke(null, data, mutation(name1, name2, color, vertices));
            if (!(Boolean) changeEmpty.invoke(change)) {
                Object r = update.invoke(ops, player, id, change, syncHash.invoke(data));
                Object after = finish(r, who, "change this frontier");
                if (after != null) data = after;
                LOG.info("Terrain explorer: {} changed frontier {}", who, id);
            }
            return describe(conv.invoke(null, data, resolver), pers, new int[1]);
        }

        /** What MapFrontiers' own "new frontier" sends to the server: a polygon in the overworld, kept with the world, with MapFrontiers' defaults for the rest. */
        Object newSpec(UUID viewer, boolean personal, String name1, String name2, int color, List<int[]> vertices) throws ReflectiveOperationException {
            Object pid = idT.getConstructor(UUID.class).newInstance(viewer);
            Object defaults = dataT.getConstructor(idT).newInstance(pid);
            Class<?> lifeT = Class.forName(PKG + "common.territory.TerritoryLifetime");
            Class<?> visT = Class.forName(PKG + "common.territory.frontier.FrontierVisibilityData");
            Class<?> banT = Class.forName(PKG + "common.territory.BannerData");
            Class<?> pathT = Class.forName(PKG + "common.territory.frontier.FrontierData$PathStyle");
            Method vertex = specT.getMethod("vertex", UUID.class, idT, boolean.class, net.minecraft.resources.ResourceKey.class, lifeT,
                    UUID.class, String.class, String.class, String.class, int.class, visT, banT, List.class, pathT);
            List<net.minecraft.core.BlockPos> pos = new ArrayList<>();
            for (int[] v : vertices) pos.add(new net.minecraft.core.BlockPos(v[0], 0, v[1]));
            return vertex.invoke(null, UUID.randomUUID(), pid, personal, net.minecraft.world.level.Level.OVERWORLD,
                    lifeT.getField("PERSISTENT").get(null), null, null, name1, name2, color,
                    dataT.getMethod("getVisibilityData").invoke(defaults), dataT.getMethod("getBannerData").invoke(defaults),
                    pos, pathT.getConstructor().newInstance());
        }

        /** Sends what the operation queued for the clients (as MapFrontiers' packet handlers do) and reads the verdict. */
        private Object finish(Object result, String who, String what) throws ReflectiveOperationException, EditException {
            Method dispatch = resultT.getMethod("dispatchNetworkActions");
            dispatch.invoke(result);
            if ((Boolean) resultT.getMethod("isSuccess").invoke(result)) return resultT.getMethod("getFrontier").invoke(result);
            String status = String.valueOf(resultT.getMethod("getStatus").invoke(result));
            if (status.equalsIgnoreCase("NotFound")) throw new EditException(404, "This frontier no longer exists.");
            throw new EditException(403, "MapFrontiers refused: " + who + " may not " + what + ".");
        }
    }

    /** The fallback: MapFrontiers' public server API. It knows only global frontiers and checks no permission (the caller lets operators only through). */
    private static Map<String, Object> publicApi(Object api, UUID viewer, String viewerName, String op, UUID id, boolean personal,
                                                 String name1, String name2, Integer color, List<int[]> vertices)
            throws ReflectiveOperationException, EditException {
        String onlyGlobal = "With this MapFrontiers version the explorer can only edit global frontiers; edit personal ones on the MapFrontiers map.";
        Class<?> svcT = Class.forName(API + "server.ServerFrontierService");
        Object svc = call(api, "frontiers");
        if (op.equals("create")) {
            if (personal) throw new EditException(403, onlyGlobal);
            Class<?> dimT = Class.forName(API + "model.DimensionId"), shapeT = Class.forName(API + "model.FrontierShape");
            Class<?> reqT = Class.forName(API + "model.FrontierCreateRequest"), userT = Class.forName(API + "model.UserRef");
            Object b = reqT.getMethod("builder", dimT, shapeT).invoke(null, dimT.getConstructor(String.class).newInstance("minecraft:overworld"), vertexShape(vertices));
            b.getClass().getMethod("names", String.class, String.class).invoke(b, name1, name2);
            b.getClass().getMethod("color", Integer.class).invoke(b, color);
            Object user = userT.getConstructor(UUID.class, String.class).newInstance(viewer, viewerName);
            Method m = svcT.getMethod("createGlobalFrontier", userT, reqT);
            m.setAccessible(true);
            return describe(m.invoke(svc, user, b.getClass().getMethod("build").invoke(b)), false, new int[1]);
        }
        Class<?> fidT = Class.forName(API + "model.FrontierId");
        Object fid = fidT.getConstructor(UUID.class).newInstance(id);
        Method get = svcT.getMethod("getFrontier", fidT);
        get.setAccessible(true);
        Optional<?> cur = (Optional<?>) get.invoke(svc, fid);
        if (cur.isEmpty()) throw new EditException(403, onlyGlobal);
        if (op.equals("delete")) {
            Method m = svcT.getMethod("deleteGlobalFrontier", fidT);
            m.setAccessible(true);
            if (!(Boolean) m.invoke(svc, fid)) throw new EditException(404, "This frontier no longer exists.");
            return Map.of();
        }
        if (vertices != null && !"vertex".equalsIgnoreCase(String.valueOf(call(call(cur.get(), "shape"), "type")))) throw new EditException(400, ONLY_POLYGONS);
        Method m = svcT.getMethod("updateGlobalFrontier", fidT, Class.forName(API + "model.FrontierMutation"));
        m.setAccessible(true);
        Optional<?> r = (Optional<?>) m.invoke(svc, fid, mutation(name1, name2, color, vertices));
        if (r.isEmpty()) throw new EditException(403, "MapFrontiers refused the change.");
        return describe(r.get(), false, new int[1]);
    }


    private static Object call(Object target, String name) throws ReflectiveOperationException {
        Method m = target.getClass().getMethod(name);
        m.setAccessible(true);
        return m.invoke(target);
    }
}
