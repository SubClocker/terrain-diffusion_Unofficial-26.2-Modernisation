package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.weather.GlobalWeatherField;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The explorer's endpoints for its server-rendered layers, the live weather and the exports:
 * <ul>
 *   <li>{@code GET /api/layers} the layer registry with legends and availability per view;</li>
 *   <li>{@code GET /api/weather_status} the game date and time and what the weather layers read;</li>
 *   <li>{@code GET /api/layer_tile?layers=a,b&kind=c|n&L&ti&tj} map tiles of server-rendered layers;</li>
 *   <li>{@code GET /api/world_layers?layers=a,b&w=} planet textures (equirectangular) for the world views;</li>
 *   <li>{@code GET /api/point?i&j} or {@code ?lat&lon} everything the layers know at a place (the hover readout);</li>
 *   <li>{@code GET /api/wind_now?i0&j0&i1&j1&nx&ny} or {@code ?global=1} wind vectors for the arrows;</li>
 *   <li>{@code GET /api/features} the planet's named features ({@link ExplorerFeatures}) with their names;</li>
 *   <li>{@code GET /api/volcanoes} the volcanoes among them whose ground is made by now, and whether it is a mountain ({@link ExplorerVolcanoes});</li>
 *   <li>{@code GET /api/names}, {@code POST /api/names {id, name}} renamed features ({@link ExplorerNames});</li>
 *   <li>{@code POST /api/export/start}, {@code POST /api/export/estimate} (each quality's detail and a rough time),
 *       {@code GET /api/export/status}, {@code POST /api/export/cancel},
 *       {@code GET /api/export/download} the export jobs ({@link ExplorerExport}).</li>
 * </ul>
 * Layer requests take the page's drawing options ({@link ExplorerPaint.Options}) and a clock {@code t} for the
 * weather when no world is open (with a world open the weather is the game's, now).
 */
final class ExplorerApi {
    private ExplorerApi() {}

    private static final Logger LOG = LoggerFactory.getLogger(ExplorerApi.class);

    static void register(HttpServer server) {
        server.createContext("/api/layers", ExplorerServer.guard(ExplorerApi::handleLayers));
        server.createContext("/api/weather_status", ExplorerServer.guard(ExplorerApi::handleWeatherStatus));
        server.createContext("/api/layer_tile", ExplorerWants.tile(ExplorerApi::handleLayerTile));
        server.createContext("/api/world_layers", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleWorldLayers)));
        server.createContext("/api/point", ExplorerWants.tile(ExplorerApi::handlePoint));
        server.createContext("/api/sun", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleSun)));
        server.createContext("/api/wind_now", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleWindNow)));
        server.createContext("/api/features", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleFeatures)));
        server.createContext("/api/volcanoes", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleVolcanoes)));
        server.createContext("/api/names", ExplorerServer.guard(ExplorerApi::handleNames));
        server.createContext("/api/rivers/search", ExplorerServer.guard(ExplorerApi::handleRiverSearch));
        server.createContext("/api/rivers/stop", ExplorerServer.guard(ExplorerApi::handleRiverStop));
        server.createContext("/api/rivers/state", ExplorerServer.guard(ExplorerApi::handleRiverState));
        server.createContext("/api/rivers/estimate", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleRiverEstimate)));
        server.createContext("/api/rivers/planet", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleRiverPlanet)));
        server.createContext("/api/rivers/course", ExplorerServer.guard(ExplorerApi::handleRiverCourse));
        server.createContext("/api/rivers/spot", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleRiverSpot)));
        server.createContext("/api/rivers/named", ExplorerServer.guard(ExplorerApi::handleRiverNamed));
        server.createContext("/api/rivers/map", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleRiverMap)));
        server.createContext("/api/rivers/ground", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleRiverGround)));
        server.createContext("/api/settlements/area", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleSettlementArea)));
        server.createContext("/api/settlements/search", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleSettlementSearch)));
        server.createContext("/api/settlements/card", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleSettlementCard)));
        server.createContext("/api/settlements/plan", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleSettlementPlan)));
        server.createContext("/api/settlements/spot", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleSettlementSpot)));
        server.createContext("/api/export/start", ExplorerServer.guard(ExplorerApi::handleExportStart));
        server.createContext("/api/export/estimate", ExplorerServer.guard(ExplorerApi::handleExportEstimate));
        server.createContext("/api/export/status", ExplorerServer.guard(ExplorerApi::handleExportStatus));
        server.createContext("/api/export/cancel", ExplorerServer.guard(ExplorerApi::handleExportCancel));
        server.createContext("/api/export/download", ExplorerServer.heavy(ExplorerServer.guard(ExplorerApi::handleExportDownload)));
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    static Map<String, String> query(HttpExchange ex) {
        Map<String, String> raw = ExplorerServer.parseQuery(ex.getRequestURI()), q = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : raw.entrySet()) {
            try {
                q.put(e.getKey(), URLDecoder.decode(e.getValue(), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException bad) {
                q.put(e.getKey(), "");
            }
        }
        return q;
    }

    private static boolean get(HttpExchange ex) throws IOException {
        if (ex.getRequestMethod().equalsIgnoreCase("GET")) return true;
        ExplorerServer.send405(ex);
        return false;
    }

    private static boolean post(HttpExchange ex) throws IOException {
        if (ex.getRequestMethod().equalsIgnoreCase("POST")) return true;
        ExplorerServer.send405(ex);
        return false;
    }

    /** The clock asked for (t), when sane. */
    static Long clock(Map<String, String> q) {
        String t = q.get("t");
        if (t == null || !t.matches("\\d{1,15}")) return null;
        return Long.parseLong(t);
    }

    /** Layer ids from a comma list, known and server-rendered in some view, at most 24. */
    static List<String> layers(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String id : s.split(",")) {
            id = id.trim();
            if (id.equals("satellite_clear") || (ExplorerLayers.get(id) != null && !out.contains(id))) out.add(id);
            if (out.size() >= 24) break;
        }
        return out;
    }

    /** Options per layer: "satellite_clear" is the satellite layer without clouds. */
    static List<ExplorerPaint.Options> optionsFor(List<String> layers, ExplorerPaint.Options o) {
        List<ExplorerPaint.Options> out = new ArrayList<>();
        for (String id : layers) {
            if (id.equals("satellite_clear")) {
                ExplorerPaint.Options c = o.copy();
                c.satClouds = false;
                out.add(c);
            } else out.add(o);
        }
        return out;
    }

    private static void sendPacked(HttpExchange ex, byte[] data, boolean cache) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "application/octet-stream");
        ex.getResponseHeaders().set("Cache-Control", cache ? "private, max-age=3600" : "no-store");
        ex.sendResponseHeaders(200, data.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(data); }
    }

    // =========================================================================
    // Registry and weather status
    // =========================================================================

    private static void handleLayers(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        ExplorerServer.sendJson(ex, 200, ExplorerLayers.json(ExplorerPaint.Options.of(q)));
    }

    private static void handleWeatherStatus(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        ExplorerServer.sendJson(ex, 200, ExplorerWeather.status(clock(q)));
    }

    // =========================================================================
    // Tiles and textures
    // =========================================================================

    private static void handleLayerTile(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        List<String> layers = layers(q.get("layers"));
        String kind = q.get("kind");
        Integer level = ExplorerServer.getStrictInt(q, "L"), ti = ExplorerServer.getStrictInt(q, "ti"),
                tj = ExplorerServer.getStrictInt(q, "tj");
        if (layers.isEmpty() || ti == null || tj == null || !("c".equals(kind) || "n".equals(kind))) {
            ExplorerServer.sendError(ex, 400, "bad tile");
            return;
        }
        if ("c".equals(kind) && !ExplorerTiles.validClimateIndex(ti, tj)
                || "n".equals(kind) && (level == null || !ExplorerTiles.validLevel(level) || !ExplorerTiles.validIndex(level, ti, tj))) {
            ExplorerServer.sendError(ex, 400, "bad tile");
            return;
        }
        byte[][] png;
        boolean weather;
        try {
            ExplorerPaint.Options o = ExplorerPaint.Options.of(q);
            png = ExplorerRender.tile(layers, kind, level == null ? 0 : level, ti, tj, optionsFor(layers, o), clock(q));
            weather = layers.stream().anyMatch(id -> { ExplorerLayers.Layer l = ExplorerLayers.get(id); return l == null || l.weather(); });
        } catch (LocalTerrainProvider.Unwanted e) {
            return;
        } catch (Exception e) {
            LOG.warn("explorer layer tile failed", e);
            ExplorerServer.sendError(ex, 500, ExplorerServer.say(e));
            return;
        }
        if (ExplorerWants.waiting()) sendPacked(ex, ExplorerRender.pack(png), !weather && ExplorerTiles.worldKey().equals(q.get("w")));
    }

    private static void handleWorldLayers(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        if (!ExplorerPlanet.active()) {
            ExplorerServer.sendError(ex, 409, "not a planet world");
            return;
        }
        List<String> layers = layers(q.get("layers"));
        Integer w = ExplorerServer.getStrictInt(q, "w");
        int width = w == null ? 2048 : Math.max(256, Math.min(4096, w)) & ~1;
        if (layers.isEmpty()) {
            ExplorerServer.sendError(ex, 400, "no layers");
            return;
        }
        try {
            ExplorerPaint.Options o = ExplorerPaint.Options.of(q);
            byte[][] png = ExplorerRender.planet(layers, width, optionsFor(layers, o), clock(q));
            boolean weather = layers.stream().anyMatch(id -> { ExplorerLayers.Layer l = ExplorerLayers.get(id); return l == null || l.weather(); });
            sendPacked(ex, ExplorerRender.pack(png), !weather && ExplorerTiles.worldKey().equals(q.get("wk")));
        } catch (Exception e) {
            LOG.warn("explorer world layers failed", e);
            ExplorerServer.sendError(ex, 500, ExplorerServer.say(e));
        }
    }

    // =========================================================================
    // Rivers (see ExplorerRivers)
    // =========================================================================

    /** Farthest a river search goes (km of blocks): a planet's half way round. */
    private static final double MAX_SEARCH_KM = 20_000;

    /** POST /api/rivers/search?x&z&km&w[&id]: starts a search, or goes on with search {@code id} with that distance and width. */
    private static void handleRiverSearch(HttpExchange ex) throws IOException {
        if (!post(ex)) return;
        Map<String, String> q = query(ex);
        double x = num(q, "x"), z = num(q, "z"), km = num(q, "km"), w = num(q, "w");
        if (!(km > 0) || !(w >= 0) || w > 100_000) {
            ExplorerServer.sendError(ex, 400, "Missing or bad distance or width.");
            return;
        }
        km = Math.min(km, MAX_SEARCH_KM);
        try {
            ExplorerRivers.Search s = q.containsKey("id") ? ExplorerRivers.search(q.get("id")) : null;
            if (s != null) ExplorerRivers.resume(s, km, (float) w);
            else {
                if (!(Math.abs(x) <= 3e7) || !(Math.abs(z) <= 3e7)) {
                    ExplorerServer.sendError(ex, 400, "Missing or bad position.");
                    return;
                }
                s = ExplorerRivers.search(x, z, km, (float) w);
            }
            ExplorerServer.sendJson(ex, 200, s.json());
        } catch (IllegalStateException e) {
            ExplorerServer.sendError(ex, 409, e.getMessage());
        }
    }

    private static ExplorerRivers.Search riverSearch(HttpExchange ex, Map<String, String> q) throws IOException {
        ExplorerRivers.Search s = ExplorerRivers.search(q.getOrDefault("id", ""));
        if (s == null) ExplorerServer.sendError(ex, 404, "This search is no longer known. Start it again.");
        return s;
    }

    /** POST /api/rivers/stop?id: stops a search; what it found stays. */
    private static void handleRiverStop(HttpExchange ex) throws IOException {
        if (!post(ex)) return;
        ExplorerRivers.Search s = riverSearch(ex, query(ex));
        if (s == null) return;
        s.stop = true;
        ExplorerServer.sendJson(ex, 200, s.json());
    }

    /** GET /api/rivers/state?id: how far a search is and what it has found. */
    private static void handleRiverState(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        ExplorerRivers.Search s = riverSearch(ex, query(ex));
        if (s != null) ExplorerServer.sendJson(ex, 200, s.json());
    }

    /** GET /api/rivers/estimate?id: as state, with the planet's map made first, whose rivers the search shows as estimates. */
    private static void handleRiverEstimate(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        ExplorerRivers.Search s = riverSearch(ex, query(ex));
        if (s == null) return;
        ExplorerFeatures.get();
        ExplorerServer.sendJson(ex, 200, s.json());
    }

    /** GET /api/rivers/course?id&key: the course of a river search {@code id} (or the list "planet") found, by its key. */
    private static void handleRiverCourse(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        ExplorerRivers.Largest l = "planet".equals(q.get("id")) ? ExplorerRivers.largest() : null;
        ExplorerRivers.Search s = l == null ? riverSearch(ex, q) : null;
        if (l == null && s == null) return;
        Map<String, Object> c = null;
        try {
            long k = Long.parseLong(q.getOrDefault("key", ""));
            c = l != null ? ExplorerRivers.course(l, k) : ExplorerRivers.course(s, k);
        } catch (NumberFormatException e) {
            // no such river
        }
        if (c == null) ExplorerServer.sendError(ex, 404, "This river is not known.");
        else ExplorerServer.sendJson(ex, 200, c);
    }

    /**
     * GET /api/rivers/planet: the planet's largest rivers, estimated and looked up. POST with {@code go=1} looks the
     * others up, {@code first} (its id) before all, with {@code go=0} stops that.
     */
    private static void handleRiverPlanet(HttpExchange ex) throws IOException {
        boolean change = ex.getRequestMethod().equalsIgnoreCase("POST");
        if (!change && !get(ex)) return;
        ExplorerRivers.Largest l = ExplorerRivers.largest();
        if (l == null) {
            ExplorerServer.sendJson(ex, 200, Map.of("available", false));
            return;
        }
        Map<String, String> q = query(ex);
        if (change) ExplorerRivers.check(l, !"0".equals(q.get("go")), q.get("first"));
        ExplorerServer.sendJson(ex, 200, l.json());
    }

    /** GET /api/rivers/spot?ci&cj: the exact place of the river in a cell of the network, checked in the finished ground. */
    private static void handleRiverSpot(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        double ci = num(q, "ci"), cj = num(q, "cj");
        if (!(Math.abs(ci) <= 1e6) || !(Math.abs(cj) <= 1e6)) {
            ExplorerServer.sendError(ex, 400, "Missing or bad cell.");
            return;
        }
        try {
            ExplorerServer.sendJson(ex, 200, ExplorerRivers.spot((int) ci, (int) cj));
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            LOG.warn("explorer river place failed", e);
            ExplorerServer.sendError(ex, 500, ExplorerServer.say(e));
        }
    }

    /** GET /api/rivers/named: the largest rivers of the area /api/rivers/map was last asked to work out. */
    private static void handleRiverNamed(HttpExchange ex) throws IOException {
        if (get(ex)) ExplorerServer.sendJson(ex, 200, Map.of("rivers", ExplorerRivers.named()));
    }

    /** GET /api/rivers/map?a0&b0&a1&b1&since&q&want&w: see {@link ExplorerRivers#blocks}. */
    private static void handleRiverMap(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        double a0 = num(q, "a0"), b0 = num(q, "b0"), a1 = num(q, "a1"), b1 = num(q, "b1"), since = num(q, "since"), min = num(q, "q");
        for (double v : new double[]{a0, b0, a1, b1}) if (!(Math.abs(v) <= 1e5)) {
            ExplorerServer.sendError(ex, 400, "Missing or bad area.");
            return;
        }
        byte[] body = ExplorerRivers.blocks((int) a0, (int) b0, (int) a1, (int) b1, since >= 0 ? (int) since : 0,
                min >= 0 ? (float) min : 0f, "1".equals(q.get("want")), Double.isFinite(num(q, "w")) ? (float) num(q, "w") : 0f);
        sendBytes(ex, body);
    }

    private static void sendBytes(HttpExchange ex, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "application/octet-stream");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(200, body.length);
        try (java.io.OutputStream os = ex.getResponseBody()) { os.write(body); }
    }

    /** GET /api/rivers/ground?of=a:b:rev;a:b:rev&stamp: the rivers of the land that is made, see {@link ExplorerCourses#answer}. */
    private static void handleRiverGround(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        List<int[]> of = new ArrayList<>();
        int stamp = 0;
        try {
            stamp = Integer.parseInt(q.getOrDefault("stamp", "0"));
            for (String s : q.getOrDefault("of", "").split(";")) {
                String[] p = s.split(":");
                int[] v = {Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])};
                if (p.length != 3 || Math.abs((long) v[0]) > 100_000 || Math.abs((long) v[1]) > 100_000 || of.size() >= ExplorerCourses.MOST_ASKED) throw new IllegalArgumentException();
                of.add(v);
            }
        } catch (RuntimeException e) {
            ExplorerServer.sendError(ex, 400, "Missing or bad areas.");
            return;
        }
        sendBytes(ex, ExplorerRivers.ground(of, stamp));
    }

    // =========================================================================
    // Settlements and roads
    // =========================================================================

    /** Longest answer (ms) of a request for settlements: the rest comes with the next one. */
    private static final long AREA_MS = 350, SEARCH_MS = 600;

    /** Whose need of a survey this is: a page ({@code page}), its map or its search. Null, and nothing is surveyed, for others. */
    private static String who(Map<String, String> q, String what) {
        String p = q.get("page");
        return p == null || p.isBlank() || p.length() > 40 ? null : p + " " + what;
    }

    /** GET /api/settlements/area?t=row:column,...&min&roads&page: the settlements and roads of squares ({@link ExplorerSettlements#areas}). */
    private static void handleSettlementArea(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        List<int[]> want = new ArrayList<>();
        try {
            for (String t : q.getOrDefault("t", "").split(",")) if (!t.isBlank() && want.size() < 400) {
                int c = t.indexOf(':');
                int a = Integer.parseInt(t.substring(0, Math.max(0, c)).trim()), b = Integer.parseInt(t.substring(c + 1).trim());
                if (Math.abs(a) > 20_000 || Math.abs(b) > 20_000) throw new NumberFormatException();
                want.add(new int[]{a, b});
            }
        } catch (NumberFormatException e) {
            ExplorerServer.sendError(ex, 400, "Bad area.");
            return;
        }
        double min = num(q, "min");
        ExplorerServer.sendJson(ex, 200, ExplorerSettlements.areas(want, min >= 0 ? (int) min : 0, "1".equals(q.get("roads")), AREA_MS, who(q, "map"), ExplorerServer.eyes(ex)));
    }

    /**
     * GET /api/settlements/search?x&z&km&min&q&what=light|monastery|castle&sort=near|big&page: settlements round a place by size and name, or with {@code what} lights, monasteries or castles. While {@code done}
     * is less than {@code total}, the same request goes on where this one stopped ({@link ExplorerSettlements#search}). Without {@code page} it looks
     * through the land already surveyed only.
     */
    private static void handleSettlementSearch(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        double x = num(q, "x"), z = num(q, "z"), km = num(q, "km"), min = num(q, "min");
        if (!(Math.abs(x) <= 3e7) || !(Math.abs(z) <= 3e7) || !(km > 0)) {
            ExplorerServer.sendError(ex, 400, "Missing or bad position or distance.");
            return;
        }
        double blocks = Math.min(km, MAX_SEARCH_KM) * 1000 / ExplorerRaster.M_PER_NATIVE * com.github.xandergos.terraindiffusionmc.world.WorldScaleManager.getCurrentScale();
        ExplorerServer.sendJson(ex, 200, ExplorerSettlements.search(x, z, blocks, min >= 0 ? (int) min : 0, q.get("q"),
                "light".equals(q.get("what")) ? ExplorerSettlements.What.LIGHT : "monastery".equals(q.get("what")) ? ExplorerSettlements.What.MONASTERY : "castle".equals(q.get("what")) ? ExplorerSettlements.What.CASTLE : null, "big".equals(q.get("sort")), 60, SEARCH_MS, who(q, "search"), ExplorerServer.eyes(ex)));
    }

    /** GET /api/settlements/card?x&z: all that is known of the settlement whose listed centre ({@code at}) is block (x, z). */
    private static void handleSettlementCard(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        double x = num(q, "x"), z = num(q, "z");
        if (!(Math.abs(x) <= 1e8) || !(Math.abs(z) <= 1e8)) {
            ExplorerServer.sendError(ex, 400, "Missing or bad position.");
            return;
        }
        Map<String, Object> c = ExplorerSettlements.card((int) x, (int) z, ExplorerServer.eyes(ex));
        if (c == null) ExplorerServer.sendError(ex, 404, "There is no settlement at this place.");
        else ExplorerServer.sendJson(ex, 200, c);
    }

    /**
     * GET /api/settlements/plan?x&z: the map of the settlement whose listed centre is block (x, z), as far as there is one
     * ({@link ExplorerSettlements#plan}); ?sight=ID (hexadecimal): that of a monastery or castle.
     */
    private static void handleSettlementPlan(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        if (q.get("sight") != null) {
            Map<String, Object> p = null;
            try {
                p = ExplorerSettlements.plan(Long.parseUnsignedLong(q.get("sight"), 16), ExplorerServer.eyes(ex));
            } catch (NumberFormatException e) {
                // (no such id)
            }
            if (p == null) ExplorerServer.sendError(ex, 404, "There is no such place.");
            else ExplorerServer.sendJson(ex, 200, p);
            return;
        }
        double x = num(q, "x"), z = num(q, "z");
        if (!(Math.abs(x) <= 1e8) || !(Math.abs(z) <= 1e8)) {
            ExplorerServer.sendError(ex, 400, "Missing or bad position.");
            return;
        }
        Map<String, Object> p = ExplorerSettlements.plan((int) x, (int) z, ExplorerServer.eyes(ex));
        if (p == null) ExplorerServer.sendError(ex, 404, "There is no settlement at this place.");
        else ExplorerServer.sendJson(ex, 200, p);
    }

    /**
     * POST /api/settlements/spot?x&z[&stop=1]: the card with the place's exact spot. Its land is made for that (minutes) if need
     * be; until then the answer is how far it is ({@link ExplorerSettlements#spot}), and a page that stops asking ends it.
     */
    private static void handleSettlementSpot(HttpExchange ex) throws IOException {
        if (!post(ex)) return;
        Map<String, String> q = query(ex);
        double x = num(q, "x"), z = num(q, "z");
        if (!(Math.abs(x) <= 1e8) || !(Math.abs(z) <= 1e8)) {
            ExplorerServer.sendError(ex, 400, "Missing or bad position.");
            return;
        }
        Map<String, Object> c;
        try {
            c = ExplorerSettlements.spot((int) x, (int) z, "1".equals(q.get("stop")), ExplorerServer.eyes(ex));
        } catch (IllegalStateException e) {
            ExplorerServer.sendError(ex, 409, e.getMessage());
            return;
        }
        if (c == null) ExplorerServer.sendError(ex, 404, "There is no settlement at this place.");
        else ExplorerServer.sendJson(ex, 200, c);
    }

    // =========================================================================
    // Point readout
    // =========================================================================

    private static double num(Map<String, String> q, String k) {
        String v = q.get(k);
        if (v == null) return Double.NaN;
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static Double r1(double v) {
        return Double.isFinite(v) ? Math.round(v * 10) / 10.0 : null;
    }

    private static void handlePoint(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        double i = num(q, "i"), j = num(q, "j"), lat = num(q, "lat"), lon = num(q, "lon");
        boolean geo = Double.isFinite(lat) && Double.isFinite(lon) && ExplorerPlanet.active();
        if (geo) {
            double[] ij = ExplorerRaster.nativeOfGeo(Math.max(-90, Math.min(90, lat)), lon);
            i = ij[0];
            j = ij[1];
        }
        if (!Double.isFinite(i) || !Double.isFinite(j) || Math.abs(i) > 1e9 || Math.abs(j) > 1e9) {
            ExplorerServer.sendError(ex, 400, "bad position");
            return;
        }
        try {
            Map<String, Object> m = point(i, j, geo, clock(q));
            if (ExplorerWants.waiting()) ExplorerServer.sendJson(ex, 200, m);
        } catch (LocalTerrainProvider.Unwanted e) {
            // the pointer has moved on
        } catch (Exception e) {
            LOG.warn("explorer point failed", e);
            ExplorerServer.sendError(ex, 500, ExplorerServer.say(e));
        }
    }

    /**
     * The day at a place now ({@link ExplorerTime#day}): local time and zone on a planet, sunrise, sunset, day length
     * or polar day / night, civil twilight. Query i, j (native) or lat, lon (planets), optional t (clock).
     */
    private static void handleSun(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        double i = num(q, "i"), j = num(q, "j"), lat = num(q, "lat"), lon = num(q, "lon");
        boolean planet = ExplorerPlanet.active();
        if (planet && !(Double.isFinite(lat) && Double.isFinite(lon)) && Double.isFinite(i) && Double.isFinite(j)) {
            double[] g = ExplorerRaster.geoOfNative(i, j);
            lat = g[0];
            lon = g[1];
        }
        long clock = ExplorerWeather.time(clock(q))[0];
        try {
            if (planet && Double.isFinite(lat) && Double.isFinite(lon)) {
                ExplorerServer.sendJson(ex, 200, ExplorerTime.day(Math.max(-90, Math.min(90, lat)), lon, clock));
                return;
            }
            if (!Double.isFinite(i) || !Double.isFinite(j) || Math.abs(i) > 1e9 || Math.abs(j) > 1e9) {
                ExplorerServer.sendError(ex, 400, "bad position");
                return;
            }
            double phi = com.github.xandergos.terraindiffusionmc.weather.sun.SunField.phi(j * ExplorerRaster.M_PER_NATIVE, i * ExplorerRaster.M_PER_NATIVE);
            ExplorerServer.sendJson(ex, 200, ExplorerTime.day(phi, Double.NaN, clock));
        } catch (Exception e) {
            LOG.warn("explorer sun failed", e);
            ExplorerServer.sendError(ex, 500, ExplorerServer.say(e));
        }
    }

    static final String[] PTYPE = {"none", "rain", "snow", "sleet / freezing rain", "hail"};

    static String phase(double alt) {
        return alt >= 0 ? "day" : alt >= -6 ? "civil twilight" : alt >= -12 ? "nautical twilight" : alt >= -18 ? "astronomical twilight" : "night";
    }

    /** Everything the layers know at native (i, j). */
    static Map<String, Object> point(double i, double j, boolean geo, Long clock) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        GlobalWeatherField f = ExplorerRender.field(clock);
        GlobalWeatherField.Point pt = new GlobalWeatherField.Point();
        double xM = j * ExplorerRaster.M_PER_NATIVE, zM = i * ExplorerRaster.M_PER_NATIVE;
        f.sample(xM, zM, pt);
        int needs = ExplorerRaster.TERRAIN | ExplorerRaster.SUN | ExplorerRaster.TECT | ExplorerRaster.ROCK | ExplorerRaster.LAT;
        ExplorerRaster.Detail d = geo || ExplorerPlanet.active() && !ExplorerTiles.isCached("c", 0,
                Math.floorDiv((int) Math.floor(i), ExplorerTiles.C * ExplorerRaster.CELL),
                Math.floorDiv((int) Math.floor(j), ExplorerTiles.C * ExplorerRaster.CELL))
                ? ExplorerRaster.Detail.PLANET : ExplorerRaster.Detail.CLIMATE;
        ExplorerRaster.Sources src = new ExplorerRaster.Sources(d, 0, needs, null, f.clock());
        ExplorerRaster.Raster r = new ExplorerRaster.Raster(1);
        r.ni[0] = i;
        r.nj[0] = j;
        r.valid[0] = true;
        ExplorerRaster.gather(r, src);
        if (r.lat != null) {
            m.put("lat", Math.round(r.lat[0] * 100) / 100.0);
            m.put("lon", Math.round(r.lon[0] * 100) / 100.0);
        }
        // weather now
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("source", pt.source == GlobalWeatherField.SIM ? "regional simulation" : pt.source == GlobalWeatherField.MODEL
                ? "large-scale model" : pt.source == GlobalWeatherField.GCM ? "planet GCM" : "none");
        if (pt.source != GlobalWeatherField.NONE) {
            w.put("t2", r1(pt.t2C));
            double sp = Math.hypot(pt.u10, pt.v10);
            w.put("wind", r1(sp));
            w.put("wind_from", Double.isFinite(sp) && sp > 0.05 ? compass(pt.u10, pt.v10) : "calm");
            w.put("cloud_low", Math.round(pt.cloudLow * 100));
            w.put("cloud_mid", Math.round(pt.cloudMid * 100));
            w.put("cloud_high", Math.round(pt.cloudHigh * 100));
            w.put("cloud_type", ExplorerPaint.GENUS[GlobalWeatherField.genus(pt)][0]);
            w.put("precip", r1(pt.precipMmH));
            w.put("precip_type", pt.precipMmH >= 0.05 ? PTYPE[Math.max(0, Math.min(4, pt.precipType))] : "none");
            w.put("thunder", Math.round(pt.thunder * 100));
            if (Float.isFinite(pt.humidity)) w.put("humidity", Math.round(pt.humidity * 100));
            if (Float.isFinite(pt.pressureHpa)) w.put("pressure", r1(pt.pressureHpa));
            if (pt.fog > 0.05) w.put("fog", Math.round(pt.fog * 100));
        }
        m.put("weather", w);
        if (r.sunAlt != null && r.valid[0]) {
            m.put("sun_alt", r1(r.sunAlt[0]));
            m.put("sun_phase", phase(r.sunAlt[0]));
        }
        if (r.valid[0] && r.elev != null) {
            float e = r.elev[0];
            m.put("elev", Math.round(e));
            if (e >= 0) {
                int k = ExplorerPaint.koppen(r.temp[0], r.tstd[0] / 100.0, r.precip[0], r.pcv[0], r.lat != null ? r.lat[0] : Double.NaN);
                m.put("koppen", ExplorerPaint.KOPPEN[k][0] + " " + ExplorerPaint.KOPPEN[k][1]);
                if (r.province != null && r.province[0] > 0) m.put("rock", ExplorerPaint.PROVINCE[r.province[0] - 1][1]);
            }
            int ice = ExplorerPaint.ice(r, 0);
            if (ice != 0) m.put("ice", e >= 0 ? "ice sheet" : (ice & 0xffffff) == ExplorerPaint.ICE_SHELF_RGB ? "ice shelf" : "sea ice");
        }
        List<Object> extra = new ArrayList<>();
        if (r.valid[0] && r.elev != null) {
            float e = r.elev[0];
            double phi = r.lat != null ? r.lat[0] : com.github.xandergos.terraindiffusionmc.weather.sun.SunField.phi(xM, zM);
            if (e >= 0) {
                extra.add(List.of("slope:Slope", Math.round(Math.toDegrees(Math.atan(Math.hypot(r.gx[0], r.gz[0]))) * 10) / 10.0 + "° (at this detail)"));
                extra.add(List.of("continentality:Conrad index", String.valueOf(Math.round(ExplorerPaint.conrad(2 * r.amp[0], phi)))));
                extra.add(List.of("continentality:Annual range", Math.round(2 * r.amp[0] * 10) / 10.0 + " K"));
                extra.add(List.of("treeline:Treeline", Math.round(ExplorerPaint.treeline(e, r.temp[0], r.amp[0])) + " m"));
                extra.add(List.of("treeline:Snowline (ELA)", Math.round(ExplorerPaint.snowline(e, r.temp[0], r.amp[0], r.precip[0])) + " m"));
                extra.add(List.of("growing:Growing season", Math.round(ExplorerPaint.growingDays(r.temp[0], r.amp[0], 5)) + " days"));
                extra.add(List.of("growing:Frost-free (approx.)", Math.round(ExplorerPaint.growingDays(r.temp[0], r.amp[0], 4)) + " days"));
                double[] cr = ExplorerPaint.crops(r.temp[0], r.amp[0], r.precip[0], phi);
                extra.add(List.of("crops:Crop suitability", Math.round(cr[0] * 100) + " %" + (cr[1] >= 0
                        ? " (best: " + com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop.byOrdinal((int) cr[1]).key.replace('_', ' ') + ")" : "")));
                extra.add(List.of("crops:P/PET", String.valueOf(Math.round(cr[2] * 100) / 100.0)));
            }
            ExplorerFeatures.Features ft = ExplorerFeatures.peek();
            if (ft != null && r.lat != null)
                for (String[] x : ExplorerFeatures.readout(ft, r.lat[0], r.lon[0], ExplorerNames.all(ExplorerServer.gameServer())))
                    extra.add(List.of(x[0] + ":" + x[1], x[2]));
        }
        m.put("extra", extra);
        if (r.plate != null && r.valid[0]) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("plate", (int) r.plate[0]);
            t.put("continental", r.plateCont[0]);
            if (r.age[0] >= 0) t.put("age_myr", r1(r.age[0]));
            byte b = r.boundary[0];
            if (b != 0) {
                t.put("boundary", b == 1 ? "convergent" : b == 2 ? "divergent" : "transform");
                t.put("rate_mm_yr", r1(r.rate[0]));
            }
            m.put("tectonics", t);
        }
        return m;
    }

    static String compass(double u, double v) {   // the direction the wind comes from (u east, v south)
        String[] names = {"E", "SE", "S", "SW", "W", "NW", "N", "NE"};
        int k = (int) Math.round(Math.atan2(-v, -u) / (Math.PI / 4));
        return names[((k % 8) + 8) % 8];
    }

    // =========================================================================
    // Wind vectors
    // =========================================================================

    private static void handleWindNow(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        Map<String, String> q = query(ex);
        Integer nx = ExplorerServer.getStrictInt(q, "nx"), ny = ExplorerServer.getStrictInt(q, "ny");
        int w = nx == null ? 48 : Math.max(2, Math.min(200, nx)), h = ny == null ? 32 : Math.max(2, Math.min(200, ny));
        boolean global = "1".equals(q.get("global"));
        double i0 = num(q, "i0"), j0 = num(q, "j0"), i1 = num(q, "i1"), j1 = num(q, "j1");
        if (global && !ExplorerPlanet.active()) global = false;
        if (!global && !(Double.isFinite(i0) && Double.isFinite(j0) && Double.isFinite(i1) && Double.isFinite(j1)
                && i1 > i0 && j1 > j0 && Math.abs(i0) < 1e9 && Math.abs(j0) < 1e9 && Math.abs(i1) < 1e9 && Math.abs(j1) < 1e9)) {
            ExplorerServer.sendError(ex, 400, "bad box");
            return;
        }
        try {
            GlobalWeatherField f = ExplorerRender.field(clock(q));
            GlobalWeatherField.Point pt = new GlobalWeatherField.Point();
            float[] u = new float[w * h], v = new float[w * h];
            for (int r = 0; r < h; r++)
                for (int c = 0; c < w; c++) {
                    double ii, jj;
                    if (global) {
                        double lat = 90.0 - (r + 0.5) * 180.0 / h, lon = -180.0 + (c + 0.5) * 360.0 / w;
                        double[] ij = ExplorerRaster.nativeOfGeo(lat, lon);
                        ii = ij[0];
                        jj = ij[1];
                    } else {
                        ii = i0 + (i1 - i0) * (r + 0.5) / h;
                        jj = j0 + (j1 - j0) * (c + 0.5) / w;
                    }
                    f.sample(jj * ExplorerRaster.M_PER_NATIVE, ii * ExplorerRaster.M_PER_NATIVE, pt);
                    boolean ok = pt.source != GlobalWeatherField.NONE && Float.isFinite(pt.u10);
                    u[r * w + c] = ok ? Math.round(pt.u10 * 10) / 10f : Float.NaN;
                    v[r * w + c] = ok ? Math.round(pt.v10 * 10) / 10f : Float.NaN;
                }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nx", w);
            m.put("ny", h);
            m.put("global", global);
            m.put("clock", f.clock());
            m.put("u", nanToNull(u));
            m.put("v", nanToNull(v));
            ExplorerServer.sendJson(ex, 200, m);
        } catch (Exception e) {
            LOG.warn("explorer wind failed", e);
            ExplorerServer.sendError(ex, 500, ExplorerServer.say(e));
        }
    }

    private static Float[] nanToNull(float[] a) {
        Float[] o = new Float[a.length];
        for (int k = 0; k < a.length; k++) o[k] = Float.isNaN(a[k]) ? null : a[k];
        return o;
    }

    // =========================================================================
    // Features and names
    // =========================================================================

    private static void handleFeatures(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        if (!ExplorerPlanet.active()) {
            ExplorerServer.sendJson(ex, 200, Map.of("available", false,
                    "reason", "Landmasses, basins and drainage are found on a planet's whole-world map; this world is endless."));
            return;
        }
        try {
            ExplorerFeatures.Features f = ExplorerFeatures.get();
            if (f == null) {
                ExplorerServer.sendJson(ex, 200, Map.of("available", false, "reason", "The planet's map is not ready."));
                return;
            }
            Map<String, Object> m = ExplorerFeatures.json(f, ExplorerNames.all(ExplorerServer.gameServer()), true);
            String why = ExplorerServer.renameRefusal(ex);
            m.put("can_rename", why == null);
            m.put("rename_reason", why);
            ExplorerServer.sendJson(ex, 200, m);
        } catch (Exception e) {
            LOG.warn("explorer features failed", e);
            ExplorerServer.sendError(ex, 500, ExplorerServer.say(e));
        }
    }

    /** The page asks again when more of the land has been made. */
    private static void handleVolcanoes(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        ExplorerFeatures.Features f = ExplorerFeatures.peek();   // (never the first to look for the features: the page has them already)
        ExplorerServer.sendJson(ex, 200, f == null ? Map.of("available", false)
                : Map.of("available", true, "volcanoes", ExplorerFeatures.volcanoes(f, ExplorerNames.all(ExplorerServer.gameServer()), true)));
    }

    private static void handleNames(HttpExchange ex) throws IOException {
        if (ex.getRequestMethod().equalsIgnoreCase("GET")) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("names", ExplorerNames.all(ExplorerServer.gameServer()));
            String why = ExplorerServer.renameRefusal(ex);
            m.put("can_rename", why == null);
            m.put("reason", why);
            ExplorerServer.sendJson(ex, 200, m);
            return;
        }
        if (!post(ex)) return;
        String why = ExplorerServer.renameRefusal(ex);
        if (why != null) {
            ExplorerServer.sendError(ex, 403, why);
            return;
        }
        JsonObject in;
        try {
            in = ExplorerServer.readJsonObject(ex, 4096);
        } catch (IllegalArgumentException e) {
            ExplorerServer.sendError(ex, 400, e.getMessage());
            return;
        }
        String id = in.has("id") && in.get("id").isJsonPrimitive() ? in.get("id").getAsString() : "";
        if (!ExplorerNames.ID.matcher(id).matches()) {
            ExplorerServer.sendError(ex, 400, "unknown feature id");
            return;
        }
        String name = null;
        if (in.has("name") && in.get("name").isJsonPrimitive()) {
            String raw = in.get("name").getAsString();
            if (!raw.isBlank()) {
                name = ExplorerNames.clean(raw);
                if (name == null) {
                    ExplorerServer.sendError(ex, 400, "A name is 1 to " + ExplorerNames.MAX_NAME + " characters.");
                    return;
                }
            }
        }
        try {
            ExplorerNames.set(ExplorerServer.gameServer(), id, name);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("name", name);
            m.put("reset", name == null);
            ExplorerServer.sendJson(ex, 200, m);
        } catch (IllegalStateException e) {
            ExplorerServer.sendError(ex, 409, e.getMessage());
        }
    }

    // =========================================================================
    // Exports
    // =========================================================================

    private static void handleExportStart(HttpExchange ex) throws IOException {
        if (!post(ex)) return;
        JsonObject in;
        try {
            in = ExplorerServer.readJsonObject(ex, 4 << 20);
        } catch (IllegalArgumentException e) {
            ExplorerServer.sendError(ex, 400, e.getMessage());
            return;
        }
        try {
            ExplorerExport.Job job = ExplorerExport.start(in, ExplorerServer.eyes(ex));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("job", job.id);
            m.put("width", job.width);
            m.put("height", job.height);
            m.put("detail", job.detailName());
            ExplorerServer.sendJson(ex, 200, m);
        } catch (IllegalArgumentException | IllegalStateException e) {
            ExplorerServer.sendError(ex, 400, e.getMessage());
        }
    }

    private static void handleExportEstimate(HttpExchange ex) throws IOException {
        if (!post(ex)) return;
        JsonObject in;
        try {
            in = ExplorerServer.readJsonObject(ex, 4 << 20);
        } catch (IllegalArgumentException e) {
            ExplorerServer.sendError(ex, 400, e.getMessage());
            return;
        }
        ExplorerServer.sendJson(ex, 200, ExplorerExport.estimate(in));
    }

    private static void handleExportStatus(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        ExplorerExport.Job job = ExplorerExport.job(query(ex).get("job"));
        if (job == null) {
            ExplorerServer.sendError(ex, 404, "no such export");
            return;
        }
        ExplorerServer.sendJson(ex, 200, job.status());
    }

    private static void handleExportCancel(HttpExchange ex) throws IOException {
        if (!post(ex)) return;
        ExplorerExport.Job job = ExplorerExport.job(query(ex).get("job"));
        if (job != null) job.cancel();
        ExplorerServer.sendJson(ex, 200, Map.of("ok", true));
    }

    private static void handleExportDownload(HttpExchange ex) throws IOException {
        if (!get(ex)) return;
        ExplorerExport.Job job = ExplorerExport.job(query(ex).get("job"));
        if (job == null || !job.done()) {
            ExplorerServer.sendError(ex, 404, "export not ready");
            return;
        }
        ex.getResponseHeaders().set("Content-Type", "application/zip");
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + job.fileName() + "\"");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(200, 0);   // chunked: the zip is written as it is read
        try (OutputStream os = ex.getResponseBody()) {
            job.writeZip(os);
        }
    }
}
