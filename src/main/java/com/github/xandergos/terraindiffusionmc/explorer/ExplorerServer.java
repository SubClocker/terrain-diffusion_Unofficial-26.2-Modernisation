package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.WorldRivers;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.security.SecureRandom;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.AzonalBiomeToggles;
import com.sun.net.httpserver.HttpHandler;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;

/**
 * Embedded terrain explorer HTTP server. Java port of
 * terrain_diffusion/inference/explorer/server.py.
 *
 * <p>Bound to 127.0.0.1 only. All pipeline calls are routed through
 * LocalTerrainProvider's inference thread for thread safety.
 */
public final class ExplorerServer {

    private static final Logger LOG = LoggerFactory.getLogger(ExplorerServer.class);
    private static final Gson GSON = new Gson();

    private static final String[] CHANNEL_NAMES = {"Elev", "p5", "Temp", "T std", "Precip", "Precip CV"};
    private static final float NATIVE_RESOLUTION = WorldPipelineModelConfig.nativeResolution();

    private static volatile HttpServer SERVER;
    private static volatile int SERVER_PORT = -1;

    /** The running game server, for player positions (null when no world is loaded). */
    private static volatile MinecraftServer GAME_SERVER;
    private static volatile List<Map<String, Object>> lastPlayers = List.of();

    /** Map colours of river and lake water: deeper than the pale blue of shallow sea. */
    private static final float[] RIVER_RGB = {0.13f, 0.40f, 0.85f}, LAKE_RGB = {0.24f, 0.53f, 0.90f};

    /** Whether a world is open (the live weather and the game clock are then the game's). */
    static boolean worldOpen() {
        return GAME_SERVER != null;
    }

    public static void setGameServer(MinecraftServer server) {
        GAME_SERVER = server;
        lastPlayers = List.of();
    }

    private ExplorerServer() {}

    // =========================================================================
    // Lifecycle
    // =========================================================================

    /**
     * Start the server if not already running. Returns the port.
     */
    public static synchronized int startIfNotRunning() throws IOException {
        if (SERVER != null) return SERVER_PORT;
        int port = TerrainDiffusionConfig.explorerPort();
        InetSocketAddress addr = new InetSocketAddress("127.0.0.1", port);
        HttpServer server = HttpServer.create(addr, 0);
        server.createContext("/", guard(ExplorerServer::handleRoot));
        server.createContext("/api/status", guard(ExplorerServer::handleStatus));
        server.createContext("/api/seed", guard(ExplorerServer::handleSeed));
        server.createContext("/api/new_seed", guard(ExplorerServer::handleNewSeed));
        server.createContext("/api/coarse.png", heavy(guard(ExplorerServer::handleCoarsePng)));
        server.createContext("/api/coarse_data.json", heavy(guard(ExplorerServer::handleCoarseData)));
        server.createContext("/api/coarse_stats", heavy(guard(ExplorerServer::handleCoarseStats)));
        server.createContext("/api/detail.png", heavy(guard(ExplorerServer::handleDetailPng)));
        server.createContext("/api/detail_raw", heavy(guard(ExplorerServer::handleDetailRaw)));
        server.createContext("/api/detail_biomes", heavy(guard(ExplorerServer::handleDetailBiomes)));
        server.createContext("/api/biomes", guard(ExplorerServer::handleBiomeList));
        server.createContext("/api/players", guard(ExplorerServer::handlePlayers));
        server.createContext("/api/tile_base", ExplorerWants.tile(ExplorerServer::handleTileBase));
        server.createContext("/api/tile_biome", ExplorerWants.tile(ExplorerServer::handleTileBiome));
        server.createContext("/api/climate_tile", ExplorerWants.tile(ExplorerServer::handleClimateTile));
        server.createContext("/api/drop", guard(ExplorerServer::handleDrop));
        server.createContext("/api/waypoints", guard(ExplorerServer::handleWaypoints));
        server.createContext("/api/teleport", guard(ExplorerServer::handleTeleport));
        server.createContext("/api/whoami", guard(ExplorerServer::handleWhoAmI));
        server.createContext("/api/frontiers", guard(ExplorerServer::handleFrontiers));
        server.createContext("/api/frontier_edit", guard(ExplorerServer::handleFrontierEdit));
        server.createContext("/api/frontier_stats", heavy(guard(ExplorerServer::handleFrontierStats)));
        server.createContext("/api/frontier_river", heavy(guard(ExplorerServer::handleFrontierRiver)));
        server.createContext("/api/planet_grid", heavy(guard(ExplorerServer::handlePlanetGrid)));
        ExplorerApi.register(server);
        // Requests that may wait for the terrain pipeline run on their own pool (see heavy()), so the page, the
        // players, waypoints and teleport keep answering while tiles compute. The pipeline itself still runs one
        // job at a time on its inference thread.
        HEAVY_POOL = Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "terrain-explorer-tiles");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "terrain-explorer-http");
            t.setDaemon(true);
            return t;
        }));
        server.start();
        SERVER = server;
        SERVER_PORT = port;
        LOG.info("Terrain explorer started at http://127.0.0.1:{}", port);
        return port;
    }

    public static synchronized void stop() {
        if (SERVER != null) {
            SERVER.stop(0);
            SERVER = null;
            SERVER_PORT = -1;
            if (HEAVY_POOL != null) { HEAVY_POOL.shutdownNow(); HEAVY_POOL = null; }
            ExplorerExport.cancelAll();
            ExplorerWants.close();
            KEYS.clear();
            ExplorerRivers.close();
            ExplorerCourses.forget();
            ExplorerSettlements.close();
            ExplorerTiles.clear();
            ExplorerWaypoints.forget();
            ExplorerNames.forget();
            ExplorerFiles.forget();
            LOG.info("Terrain explorer stopped.");
        }
    }

    public static boolean isRunning() {
        return SERVER != null;
    }

    public static int getPort() {
        return SERVER_PORT;
    }

    // =========================================================================
    // Handlers — direct port of server.py routes
    // =========================================================================

    /** GET / → serve index.html */
    private static void handleRoot(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        try (InputStream in = ExplorerServer.class.getResourceAsStream(
                "/assets/terrain-diffusion-mc/explorer/index.html")) {
            if (in == null) {
                sendError(ex, 404, "index.html not found");
                return;
            }
            byte[] body = in.readAllBytes();
            ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
        } finally {
            ex.close();
        }
    }

    /** GET /api/status → {seed, channels, native_resolution, scale} */
    private static void handleStatus(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        try {
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("seed", Long.toUnsignedString(LocalTerrainProvider.getSeed()));
            resp.put("channels", Arrays.asList(CHANNEL_NAMES));
            resp.put("native_resolution", NATIVE_RESOLUTION);
            resp.put("scale", WorldScaleManager.getCurrentScale());
            resp.put("world_open", GAME_SERVER != null);
            resp.put("rivers", WorldRivers.enabled());
            resp.put("continents", LocalTerrainProvider.getContinentSize().id);
            resp.put("world_key", ExplorerTiles.worldKey());
            resp.put("tile", ExplorerTiles.T);
            resp.put("tile_pad", ExplorerTiles.PAD);
            resp.put("max_level", ExplorerTiles.MAX_LEVEL);
            resp.put("climate_tile", ExplorerTiles.C);
            resp.put("climate_channels", Arrays.asList(ExplorerTiles.CLIMATE_CHANNELS));
            resp.put("sea_level", HeightConverter.seaLevel());
            resp.put("frontiers", MapFrontiersBridge.status());
            resp.putAll(ExplorerPlanet.info());
            if (GAME_SERVER != null) {   // (they are read now at the latest, so that the page can tell of a damaged one)
                ExplorerNames.all(GAME_SERVER);
                ExplorerWaypoints.list(GAME_SERVER);
                resp.put("damaged", ExplorerFiles.damaged());
            }
            sendJson(ex, 200, resp);
        } catch (Exception e) {
            LOG.warn("Terrain explorer request failed", e);
            sendError(ex, 500, say(e));
        }
    }

    /**
     * The explorer shares its pipeline with the game. While a world is open, changing the seed
     * here would change every chunk generated from then on, and the world would no longer match
     * itself after a rejoin, so seed changes are refused until the world is closed.
     */
    private static boolean refuseWhileWorldOpen(HttpExchange ex) throws IOException {
        if (GAME_SERVER == null) return false;
        sendError(ex, 409, "The seed can't be changed while a world is open: it would change the terrain "
                + "of every chunk generated from now on. Close the world to browse other seeds.");
        return true;
    }

    /** POST /api/seed body={seed:int|string} → {seed} */
    private static void handleSeed(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("POST")) { send405(ex); return; }
        if (refuseWhileWorldOpen(ex)) return;
        try {
            String body = readBody(ex, 1024);
            @SuppressWarnings("unchecked")
            Map<String, Object> data = GSON.fromJson(body, Map.class);
            if (!data.containsKey("seed")) { sendError(ex, 400, "seed required"); return; }
            Object raw = data.get("seed");
            // strings keep all 64 bits (JSON numbers lose precision past 2^53)
            long newSeed = raw instanceof Number n ? n.longValue() : Long.parseLong(raw.toString().trim());
            LocalTerrainProvider.changeSeedFromExplorer(newSeed);
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("seed", Long.toUnsignedString(LocalTerrainProvider.getSeed()));
            sendJson(ex, 200, resp);
        } catch (Exception e) {
            sendError(ex, 400, e.getMessage());
        }
    }

    /** POST /api/new_seed → {seed} */
    private static void handleNewSeed(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("POST")) { send405(ex); return; }
        if (refuseWhileWorldOpen(ex)) return;
        try {
            long newSeed = LocalTerrainProvider.generateRandomSeedFromExplorer();
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("seed", Long.toUnsignedString(newSeed));
            sendJson(ex, 200, resp);
        } catch (Exception e) {
            sendError(ex, 400, e.getMessage());
        }
    }

    /**
     * GET /api/coarse.png — port of coarse_png() + _coarse_channel().
     * Query params: channel, ci0, ci1, cj0, cj1, ch{0,2,3,4,5}_min/max
     * Response headers: X-Vmin, X-Vmax
     */
    private static void handleCoarsePng(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        try {
            Map<String, String> q = parseQuery(ex.getRequestURI());
            int channel = getInt(q, "channel", 0);
            int ci0 = getInt(q, "ci0", -50), ci1 = getInt(q, "ci1", 50);
            int cj0 = getInt(q, "cj0", -50), cj1 = getInt(q, "cj1", 50);

            float[] data = coarseChannel(ci0, ci1, cj0, cj1, channel);
            int H = ci1 - ci0, W = cj1 - cj0;

            // Precipitation: log1p(max(v,0)) before normalizing (matches Python)
            float[] display = data.clone();
            if (channel == 4) {
                for (int i = 0; i < display.length; i++)
                    display[i] = (float) Math.log1p(Math.max(0f, display[i]));
            }
            float vmin = nanMin(display), vmax = nanMax(display);
            if (vmax == vmin) vmax = vmin + 1f;

            // Viridis colormap
            float[][] rgba = new float[4][H * W];
            for (int i = 0; i < H * W; i++) {
                float t = (display[i] - vmin) / (vmax - vmin);
                float[] rgb = Colormaps.viridis(clamp01(t));
                rgba[0][i] = rgb[0]; rgba[1][i] = rgb[1]; rgba[2][i] = rgb[2]; rgba[3][i] = 1f;
            }

            // Optional filter: dim non-matching pixels to 30% (matches Python rgba[~mask, :3] *= 0.3)
            int[] filterChs = {0, 2, 3, 4, 5};
            boolean filterActive = false;
            for (int ch : filterChs) {
                if (q.containsKey("ch" + ch + "_min") || q.containsKey("ch" + ch + "_max")) {
                    filterActive = true; break;
                }
            }
            if (filterActive) {
                boolean[] mask = new boolean[H * W];
                Arrays.fill(mask, true);
                for (int ch : filterChs) {
                    Float lo = getFloat(q, "ch" + ch + "_min");
                    Float hi = getFloat(q, "ch" + ch + "_max");
                    if (lo == null && hi == null) continue;
                    float[] chData = coarseChannel(ci0, ci1, cj0, cj1, ch);
                    for (int i = 0; i < H * W; i++) {
                        if (lo != null && chData[i] < lo) mask[i] = false;
                        if (hi != null && chData[i] > hi) mask[i] = false;
                    }
                }
                for (int i = 0; i < H * W; i++) {
                    if (!mask[i]) {
                        rgba[0][i] *= 0.3f; rgba[1][i] *= 0.3f; rgba[2][i] *= 0.3f;
                    }
                }
            }

            byte[] png = toPng(rgba, H, W);
            ex.getResponseHeaders().set("Content-Type", "image/png");
            ex.getResponseHeaders().set("X-Vmin", String.format("%.3f", vmin));
            ex.getResponseHeaders().set("X-Vmax", String.format("%.3f", vmax));
            ex.getResponseHeaders().set("Access-Control-Expose-Headers", "X-Vmin, X-Vmax");
            ex.sendResponseHeaders(200, png.length);
            ex.getResponseBody().write(png);
        } catch (Exception e) {
            LOG.error("coarse.png error", e);
            sendError(ex, 400, e.getMessage());
        } finally {
            ex.close();
        }
    }

    /**
     * GET /api/coarse_data.json — port of coarse_data().
     * Returns all 6 channel values as 2D arrays for client-side hover.
     */
    private static void handleCoarseData(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        try {
            Map<String, String> q = parseQuery(ex.getRequestURI());
            int ci0 = getInt(q, "ci0", -50), ci1 = getInt(q, "ci1", 50);
            int cj0 = getInt(q, "cj0", -50), cj1 = getInt(q, "cj1", 50);
            int H = ci1 - ci0, W = cj1 - cj0;

            Map<String, Object> channels = new LinkedHashMap<>();
            for (int ch = 0; ch < CHANNEL_NAMES.length; ch++) {
                float[] flat = coarseChannel(ci0, ci1, cj0, cj1, ch);
                channels.put(CHANNEL_NAMES[ch], roundedGrid(flat, H, W, 2));
            }
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("ci0", ci0); resp.put("ci1", ci1);
            resp.put("cj0", cj0); resp.put("cj1", cj1);
            resp.put("channels", channels);
            sendJson(ex, 200, resp);
        } catch (Exception e) {
            sendError(ex, 400, e.getMessage());
        }
    }

    /** GET /api/coarse_stats — port of coarse_stats(). */
    private static void handleCoarseStats(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        try {
            Map<String, String> q = parseQuery(ex.getRequestURI());
            int ci0 = getInt(q, "ci0", -50), ci1 = getInt(q, "ci1", 50);
            int cj0 = getInt(q, "cj0", -50), cj1 = getInt(q, "cj1", 50);

            Map<String, Object> stats = new LinkedHashMap<>();
            for (int ch = 0; ch < CHANNEL_NAMES.length; ch++) {
                float[] data = coarseChannel(ci0, ci1, cj0, cj1, ch);
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("name", CHANNEL_NAMES[ch]);
                entry.put("min", round3(nanMin(data)));
                entry.put("max", round3(nanMax(data)));
                stats.put(String.valueOf(ch), entry);
            }
            sendJson(ex, 200, stats);
        } catch (Exception e) {
            sendError(ex, 400, e.getMessage());
        }
    }

    /**
     * GET /api/detail.png — port of detail_png().
     * Query params: ci, cj, detail_size, pan_i, pan_j, mode
     */
    private static void handleDetailPng(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        try {
            Map<String, String> q = parseQuery(ex.getRequestURI());
            int ci         = getInt(q, "ci", 0);
            int cj         = getInt(q, "cj", 0);
            int detailSize = getInt(q, "detail_size", 1024);
            int panI       = getInt(q, "pan_i", 0);
            int panJ       = getInt(q, "pan_j", 0);
            String mode    = q.getOrDefault("mode", "relief");

            int centerI = ci * 256 + panI;
            int centerJ = cj * 256 + panJ;
            int half    = detailSize / 2;
            boolean biomeMode = mode.equals("biome");
            Detail d = detail(centerI - half, centerJ - half, detailSize, showRivers(q), biomeMode);
            LocalTerrainProvider.NativeWater water = showRivers(q) ? d.water : null;

            if (biomeMode) {
                LocalTerrainProvider.NativeBiomes nb = d.biomes;
                float[][] biomeRgba = biomeRgba(nb);
                paintWater(biomeRgba, water);
                byte[] png = toPng(biomeRgba, nb.height(), nb.width());
                ex.getResponseHeaders().set("Content-Type", "image/png");
                ex.sendResponseHeaders(200, png.length);
                ex.getResponseBody().write(png);
                return;
            }

            // with rivers shown, the land as the game carves it (channels, lake beds, banks)
            float[] elevFlat  = water != null ? water.elev() : d.elev;
            float[] temperature = mode.equals("temperature") ? d.temperature : null;
            int H = detailSize, W = detailSize;

            float[][] rgba;
            if (mode.equals("elevation")) {
                float vmin = nanMin(elevFlat), vmax = nanMax(elevFlat);
                if (vmax == vmin) vmax = vmin + 1f;
                rgba = applyColormap1D(elevFlat, H, W, vmin, vmax, "terrain");
            } else if (temperature != null) {
                float[] temp = temperature;
                float vmin = nanMin(temp), vmax = nanMax(temp);
                if (vmax == vmin) vmax = vmin + 1f;
                rgba = applyColormap1D(temp, H, W, vmin, vmax, "rdbu_r");
            } else {
                // relief mode (default)
                float[][] reliefRgb = ReliefMap.getReliefMap(elevFlat, H, W, 90.0);
                rgba = new float[4][H * W];
                for (int i = 0; i < H * W; i++) {
                    rgba[0][i] = reliefRgb[0][i];
                    rgba[1][i] = reliefRgb[1][i];
                    rgba[2][i] = reliefRgb[2][i];
                    rgba[3][i] = 1f;
                }
            }
            paintWater(rgba, water);

            byte[] png = toPng(rgba, H, W);
            ex.getResponseHeaders().set("Content-Type", "image/png");
            ex.sendResponseHeaders(200, png.length);
            ex.getResponseBody().write(png);
        } catch (Exception e) {
            LOG.error("detail.png error", e);
            sendError(ex, 400, e.getMessage());
        } finally {
            ex.close();
        }
    }

    /**
     * GET /api/detail_raw — port of detail_raw().
     * Binary: int16-LE elevation (H*W*2 bytes) + float32-LE temperature (H*W*4 bytes).
     * Headers: X-Height, X-Width, X-Has-Temp.
     */
    private static void handleDetailRaw(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        try {
            Map<String, String> q = parseQuery(ex.getRequestURI());
            int ci         = getInt(q, "ci", 0);
            int cj         = getInt(q, "cj", 0);
            int detailSize = getInt(q, "detail_size", 1024);
            int panI       = getInt(q, "pan_i", 0);
            int panJ       = getInt(q, "pan_j", 0);

            int centerI = ci * 256 + panI;
            int centerJ = cj * 256 + panJ;
            int half    = detailSize / 2;
            int H = detailSize, W = detailSize;

            Detail d = detail(centerI - half, centerJ - half, detailSize, showRivers(q), false);
            LocalTerrainProvider.NativeWater water = showRivers(q) ? d.water : null;
            float[] elevFlat = water != null ? water.elev() : d.elev;
            float[] climate  = d.temperature;
            byte[] waterKind = water != null ? water.kind() : null;

            // Elevation → int16 LE (matching Python: clip(floor(elev), -32768, 32767).astype('<i2'))
            ByteBuffer elevBuf = ByteBuffer.allocate(H * W * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (float e : elevFlat) {
                short s = (short) Math.max(-32768, Math.min(32767, (int) Math.floor(e)));
                elevBuf.putShort(s);
            }

            boolean hasTemp = climate != null;
            byte[] payload;
            if (hasTemp) {
                // Temperature = climate[0..H*W] as float32 LE
                ByteBuffer tempBuf = ByteBuffer.allocate(H * W * 4).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < H * W; i++) tempBuf.putFloat(climate[i]);
                payload = new byte[elevBuf.capacity() + tempBuf.capacity()];
                System.arraycopy(elevBuf.array(), 0, payload, 0, elevBuf.capacity());
                System.arraycopy(tempBuf.array(), 0, payload, elevBuf.capacity(), tempBuf.capacity());
            } else {
                payload = elevBuf.array();
            }
            if (waterKind != null) {   // then one byte per pixel: 0 dry, 1 river, 2 lake
                byte[] withWater = Arrays.copyOf(payload, payload.length + waterKind.length);
                System.arraycopy(waterKind, 0, withWater, payload.length, waterKind.length);
                payload = withWater;
            }

            ex.getResponseHeaders().set("Content-Type", "application/octet-stream");
            ex.getResponseHeaders().set("X-Height", String.valueOf(H));
            ex.getResponseHeaders().set("X-Width", String.valueOf(W));
            ex.getResponseHeaders().set("X-Has-Temp", hasTemp ? "1" : "0");
            ex.getResponseHeaders().set("X-Has-Water", waterKind != null ? "1" : "0");
            ex.getResponseHeaders().set("Access-Control-Expose-Headers", "X-Height, X-Width, X-Has-Temp, X-Has-Water");
            ex.sendResponseHeaders(200, payload.length);
            ex.getResponseBody().write(payload);
        } catch (Exception e) {
            LOG.error("detail_raw error", e);
            sendError(ex, 400, e.getMessage());
        } finally {
            ex.close();
        }
    }

    // =========================================================================
    // Biome map and players
    // =========================================================================

    /** GET /api/biomes → [{id, key, name, group, color}] for legends and tooltips. */
    private static void handleBiomeList(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        List<Map<String, Object>> list = new ArrayList<>();
        for (TDBiome b : TDBiome.values()) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("id", (int) b.id());
            e.put("key", b.path);
            e.put("name", b.displayName);
            e.put("group", b.group.name());
            e.put("color", String.format("#%06x", b.mapColor));
            e.put("ocean", b.ocean);
            e.put("enabled", AzonalBiomeToggles.enabled(b));
            e.put("search_groups", searchGroups(b));
            e.put("ground", String.format("#%06x", ExplorerGround.groundColor(b)));
            e.put("ice", ExplorerGround.isIce(b));
            list.add(e);
        }
        sendJson(ex, 200, list);
    }

    /**
     * GET /api/detail_biomes — biome id per native pixel of the detail window (uint8, row-major).
     * Same query parameters as /api/detail.png. Headers: X-Height, X-Width.
     */
    private static void handleDetailBiomes(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        try {
            Map<String, String> q = parseQuery(ex.getRequestURI());
            int detailSize = getInt(q, "detail_size", 1024);
            int centerI = getInt(q, "ci", 0) * 256 + getInt(q, "pan_i", 0);
            int centerJ = getInt(q, "cj", 0) * 256 + getInt(q, "pan_j", 0);
            LocalTerrainProvider.NativeBiomes nb = detail(centerI - detailSize / 2, centerJ - detailSize / 2, detailSize,
                    false, true).biomes;
            short[] ids = nb.biomes();
            byte[] payload = new byte[ids.length];
            for (int i = 0; i < ids.length; i++) payload[i] = (byte) ids[i];
            ex.getResponseHeaders().set("Content-Type", "application/octet-stream");
            ex.getResponseHeaders().set("X-Height", String.valueOf(nb.height()));
            ex.getResponseHeaders().set("X-Width", String.valueOf(nb.width()));
            ex.getResponseHeaders().set("Access-Control-Expose-Headers", "X-Height, X-Width");
            ex.sendResponseHeaders(200, payload.length);
            ex.getResponseBody().write(payload);
        } catch (Exception e) {
            LOG.error("detail_biomes error", e);
            sendError(ex, 400, e.getMessage());
        } finally {
            ex.close();
        }
    }

    /**
     * The last detail window asked for: its ground, temperature, rivers and biomes as far as they have
     * been asked for. The page's requests for one window (picture, raw values, biome ids) are answered
     * from it, so the window is generated once.
     */
    private record Detail(String key, float[] elev, float[] temperature, LocalTerrainProvider.NativeWater water,
                          LocalTerrainProvider.NativeBiomes biomes) {}

    private static Detail detailCache;

    /**
     * The detail window of {@code size} native pixels from (i1, j1), with its rivers and biomes when asked
     * for. Whatever is missing is made in one visit to the inference thread.
     */
    private static synchronized Detail detail(int i1, int j1, int size, boolean withWater, boolean withBiomes) throws Exception {
        String key = LocalTerrainProvider.getSeed() + ":" + LocalTerrainProvider.getContinentSize() + ":"
                + LocalTerrainProvider.cacheStamp() + ":p" + com.github.xandergos.terraindiffusionmc.world.WorldPlanet.version()
                + ":" + i1 + ":" + j1 + ":" + size + ":"
                + com.github.xandergos.terraindiffusionmc.world.AzonalBiomeToggles.disabledSet() + ":" + WorldRivers.enabled();
        Detail d = detailCache != null && detailCache.key.equals(key) ? detailCache : null;
        boolean needData = d == null, needWater = withWater && (d == null || d.water == null);
        boolean needBiomes = withBiomes && (d == null || d.biomes == null);
        if (needData || needWater || needBiomes) {
            LocalTerrainProvider.NativeDetail n = LocalTerrainProvider.getPipelineDetail(i1, j1, i1 + size, j1 + size,
                    needData, needWater, needBiomes);
            d = new Detail(key, needData ? n.elev() : d.elev, needData ? n.temperature() : d.temperature,
                    needWater ? n.water() : d == null ? null : d.water, needBiomes ? n.biomes() : d == null ? null : d.biomes);
            detailCache = d;
        }
        return d;
    }

    /** Rivers are drawn unless the page asks otherwise ({@code rivers=0}) or the world has none. */
    private static boolean showRivers(Map<String, String> q) {
        return !"0".equals(q.get("rivers")) && WorldRivers.enabled();
    }

    /** Paints river and lake pixels over a map. */
    private static void paintWater(float[][] rgba, LocalTerrainProvider.NativeWater water) {
        if (water == null || water.seen() == null) return;
        byte[] kind = water.seen();
        for (int i = 0; i < kind.length; i++) {
            if (kind[i] == 0) continue;
            float[] c = kind[i] == LocalTerrainProvider.NativeWater.LAKE ? LAKE_RGB : RIVER_RGB;
            rgba[0][i] = c[0];
            rgba[1][i] = c[1];
            rgba[2][i] = c[2];
            rgba[3][i] = 1f;
        }
    }

    /** Biome colours shaded by a north-west light so the relief stays readable. */
    private static float[][] biomeRgba(LocalTerrainProvider.NativeBiomes nb) {
        int H = nb.height(), W = nb.width();
        float[] e = nb.elev();
        short[] ids = nb.biomes();
        float[][] rgba = new float[4][H * W];
        float px = NATIVE_RESOLUTION;
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int i = r * W + c;
                TDBiome b = TDBiome.byId(ids[i]);
                int rgb = b != null ? b.mapColor : 0xFF00FF;
                float dx = (e[r * W + Math.min(W - 1, c + 1)] - e[r * W + Math.max(0, c - 1)]) / (2f * px);
                float dz = (e[Math.min(H - 1, r + 1) * W + c] - e[Math.max(0, r - 1) * W + c]) / (2f * px);
                float shade = e[i] < 0f ? 1f : 1f - 1.6f * (dx + dz) / (float) Math.sqrt(1f + dx * dx + dz * dz);
                shade = Math.max(0.55f, Math.min(1.3f, shade));
                rgba[0][i] = ((rgb >> 16) & 0xFF) / 255f * shade;
                rgba[1][i] = ((rgb >> 8) & 0xFF) / 255f * shade;
                rgba[2][i] = (rgb & 0xFF) / 255f * shade;
                rgba[3][i] = 1f;
            }
        }
        return rgba;
    }

    /**
     * GET /api/players → {scale, players:[{name, x, y, z, yaw, dimension}]}. Positions are block
     * coordinates; the page converts them with the world scale (native pixel = block / scale).
     */
    private static void handlePlayers(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        MinecraftServer server = GAME_SERVER;
        List<Map<String, Object>> players = lastPlayers;
        if (server != null) {
            try {
                players = server.submit(() -> {
                    List<Map<String, Object>> out = new ArrayList<>();
                    for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                        Map<String, Object> e = new LinkedHashMap<>();
                        e.put("name", p.getName().getString());
                        e.put("x", Math.round(p.getX() * 10.0) / 10.0);
                        e.put("y", Math.round(p.getY() * 10.0) / 10.0);
                        e.put("z", Math.round(p.getZ() * 10.0) / 10.0);
                        e.put("yaw", Math.round(p.getYRot() * 10.0) / 10.0);
                        e.put("dimension", p.level().dimension().identifier().toString());
                        out.add(e);
                    }
                    return out;
                }).get(750, TimeUnit.MILLISECONDS);
                lastPlayers = players;
            } catch (Exception e) {
                // server busy or paused: answer with the last known positions
            }
        } else {
            players = List.of();
        }
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("scale", WorldScaleManager.getCurrentScale());
        resp.put("players", players);
        sendJson(ex, 200, resp);
    }

    // =========================================================================
    // Access: host check, session keys
    // =========================================================================

    /** Who opened the explorer with /td-explore: the key in the link names them. */
    private record Owner(UUID player, String name, long issued) {}

    private static final Map<String, Owner> KEYS = new ConcurrentHashMap<>();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_KEYS = 64;

    /**
     * A fresh key for a link to the explorer, bound to the player who asked for it (null for the console). The page
     * keeps it in the address after '#', which browsers never send to a server; it must come back in the X-TD-Key
     * header of a teleport, which then moves that player and no other.
     */
    public static String issueKey(UUID player, String name) {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        if (KEYS.size() >= MAX_KEYS) {
            KEYS.entrySet().stream().min((a, c) -> Long.compare(a.getValue().issued(), c.getValue().issued()))
                    .ifPresent(e -> KEYS.remove(e.getKey()));
        }
        KEYS.put(sb.toString(), new Owner(player, name, System.nanoTime()));
        return sb.toString();
    }

    private static Owner ownerOf(HttpExchange ex) {
        String k = ex.getRequestHeaders().getFirst("X-TD-Key");
        if (k == null || !k.matches("[0-9a-f]{32}")) return null;
        return KEYS.get(k);
    }

    /**
     * The settlements this page may show ({@link com.github.xandergos.terraindiffusionmc.village.SettlementBook#showAll}). In a world that shows only what its players have
     * discovered they are those of the player whose /td-explore link it was opened with; the server's console sees all.
     */
    static ExplorerSettlements.Eyes eyes(HttpExchange ex) {
        com.github.xandergos.terraindiffusionmc.village.SettlementBook b = com.github.xandergos.terraindiffusionmc.village.SettlementBook.get();
        if (b == null || b.showAll()) return ExplorerSettlements.Eyes.ALL;
        Owner o = ownerOf(ex);
        if (o == null) return new ExplorerSettlements.Eyes(false, java.util.Set.of(), java.util.Set.of(),
                "This world shows only the villages you have discovered. Open the explorer from the link /td-explore gives you in game, so that it knows who you are.");
        return o.player() == null ? ExplorerSettlements.Eyes.ALL : new ExplorerSettlements.Eyes(false, b.knownTo(o.player()), b.sightsKnownTo(o.player()), null);
    }

    /**
     * Every request: the Host header must name this machine (so a web page elsewhere cannot reach the explorer
     * through a DNS name pointing at 127.0.0.1), and anything that changes state must be a POST carrying the
     * X-TD-Explorer header, which a page on another site cannot send without the browser asking first (CORS).
     */
    /** Pool for requests that wait on the pipeline; created with the server, shut down with it. */
    private static volatile java.util.concurrent.ExecutorService HEAVY_POOL;

    /** Hands the exchange to the heavy pool, freeing the HTTP thread at once (the guard closes the exchange). */
    static HttpHandler heavy(HttpHandler h) {
        return ex -> {
            java.util.concurrent.ExecutorService pool = HEAVY_POOL;
            if (pool == null) { ex.close(); return; }
            try {
                pool.execute(() -> {
                    try { h.handle(ex); } catch (Throwable t) { ex.close(); }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                ex.close();
            }
        };
    }

    static HttpHandler guard(HttpHandler h) {
        return ex -> {
            try {
                String host = ex.getRequestHeaders().getFirst("Host");
                if (host == null || !host.matches("(localhost|127\\.0\\.0\\.1|\\[::1\\])(:\\d{1,5})?")) {
                    sendError(ex, 403, "Forbidden host");
                    return;
                }
                ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                ex.getResponseHeaders().set("Referrer-Policy", "no-referrer");
                if (ex.getRequestMethod().equalsIgnoreCase("POST")
                        && !"1".equals(ex.getRequestHeaders().getFirst("X-TD-Explorer"))) {
                    sendError(ex, 403, "Missing X-TD-Explorer header");
                    return;
                }
                h.handle(ex);
            } catch (IOException e) {
                throw e;
            } catch (RuntimeException e) {
                LOG.warn("Terrain explorer request failed", e);
                try { sendError(ex, 500, "internal error"); } catch (Exception ignored) { }
            } finally {
                ex.close();
            }
        };
    }

    // =========================================================================
    // Big map tiles
    // =========================================================================

    /** GET /api/tile_base?L&ti&tj — see {@link ExplorerTiles#baseTile}. */
    private static void handleTileBase(HttpExchange ex) throws IOException {
        handleTile(ex, false);
    }

    /** GET /api/tile_biome?L&ti&tj — see {@link ExplorerTiles#biomeTile}. */
    private static void handleTileBiome(HttpExchange ex) throws IOException {
        handleTile(ex, true);
    }

    private static void handleTile(HttpExchange ex, boolean biomes) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        Map<String, String> q = parseQuery(ex.getRequestURI());
        Integer level = getStrictInt(q, "L"), ti = getStrictInt(q, "ti"), tj = getStrictInt(q, "tj");
        if (level == null || ti == null || tj == null || !ExplorerTiles.validLevel(level)
                || !ExplorerTiles.validIndex(level, ti, tj)) {
            sendError(ex, 400, "bad tile");
            return;
        }
        byte[] data;
        try {
            data = biomes ? ExplorerTiles.biomeTile(level, ti, tj) : ExplorerTiles.baseTile(level, ti, tj);
        } catch (LocalTerrainProvider.Unwanted e) {
            return;
        } catch (Exception e) {
            LOG.error("explorer tile error", e);
            sendError(ex, 500, say(e));
            return;
        }
        if (ExplorerWants.waiting()) sendBinary(ex, data, q);
    }

    /** GET /api/climate_tile?ti&tj — see {@link ExplorerTiles#climateTile}. */
    private static void handleClimateTile(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        Map<String, String> q = parseQuery(ex.getRequestURI());
        Integer ti = getStrictInt(q, "ti"), tj = getStrictInt(q, "tj");
        if (ti == null || tj == null || !ExplorerTiles.validClimateIndex(ti, tj)) {
            sendError(ex, 400, "bad tile");
            return;
        }
        byte[] data;
        try {
            data = ExplorerTiles.climateTile(ti, tj);
        } catch (LocalTerrainProvider.Unwanted e) {
            return;
        } catch (Exception e) {
            LOG.error("explorer climate tile error", e);
            sendError(ex, 500, say(e));
            return;
        }
        if (ExplorerWants.waiting()) sendBinary(ex, data, q);
    }

    /** POST /api/drop?page&n=1,2,3: tiles a page no longer waits for (see {@link ExplorerWants}). */
    private static void handleDrop(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("POST")) { send405(ex); return; }
        Map<String, String> q = parseQuery(ex.getRequestURI());
        String page = q.getOrDefault("page", "");
        java.util.List<Long> n = new java.util.ArrayList<>();
        for (String s : q.getOrDefault("n", "").split(",")) if (s.matches("\\d{1,12}") && n.size() < 64) n.add(Long.parseLong(s));
        if (page.length() < 30) ExplorerWants.drop(page, n);
        ex.sendResponseHeaders(204, -1);
    }

    /** Binary answer; cached by the browser when the URL names the world it was made for. */
    static void sendBinary(HttpExchange ex, byte[] data, Map<String, String> q) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "application/octet-stream");
        boolean keyed = ExplorerTiles.worldKey().equals(q.get("w"));
        ex.getResponseHeaders().set("Cache-Control", keyed ? "private, max-age=86400" : "no-store");
        ex.sendResponseHeaders(200, data.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(data); }
    }

    // =========================================================================
    // Waypoints and teleport
    // =========================================================================

    /**
     * GET /api/waypoints → {available, waypoints:[...]}. POST /api/waypoints {op: add|update|delete, ...}. Kept per
     * world in the world's save folder; with no world open there is nowhere to keep them.
     */
    private static void handleWaypoints(HttpExchange ex) throws IOException {
        MinecraftServer server = GAME_SERVER;
        if (ex.getRequestMethod().equalsIgnoreCase("GET")) {
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("available", server != null);
            List<Object> list = new ArrayList<>();
            if (server != null) for (ExplorerWaypoints.Waypoint w : ExplorerWaypoints.list(server)) list.add(GSON.fromJson(ExplorerWaypoints.toJson(w), Map.class));
            resp.put("waypoints", list);
            sendJson(ex, 200, resp);
            return;
        }
        if (!ex.getRequestMethod().equalsIgnoreCase("POST")) { send405(ex); return; }
        if (server == null) { sendError(ex, 409, "Waypoints are kept with a world: open a world first."); return; }
        try {
            JsonObject in = readJsonObject(ex, 4096);
            String op = in.has("op") && in.get("op").isJsonPrimitive() ? in.get("op").getAsString() : "";
            Object result;
            switch (op) {
                case "add" -> result = GSON.fromJson(ExplorerWaypoints.toJson(ExplorerWaypoints.add(server, in)), Map.class);
                case "update" -> result = GSON.fromJson(ExplorerWaypoints.toJson(ExplorerWaypoints.update(server, in)), Map.class);
                case "delete" -> result = Map.of("deleted", ExplorerWaypoints.delete(server,
                        in.has("id") && in.get("id").isJsonPrimitive() ? in.get("id").getAsString() : null));
                default -> { sendError(ex, 400, "op must be add, update or delete"); return; }
            }
            sendJson(ex, 200, result);
        } catch (IllegalArgumentException e) {
            sendError(ex, 400, e.getMessage());
        } catch (IOException e) {
            LOG.warn("Explorer waypoints could not be saved", e);
            sendError(ex, 500, "could not save the waypoints");
        }
    }

    /** The player a key names, if online; plus whether they may teleport (the same permission /tp needs). */
    private record Requester(ServerPlayer player, String reason) {}

    private static Requester requester(HttpExchange ex, MinecraftServer server) throws Exception {
        Owner owner = ownerOf(ex);
        if (server == null) return new Requester(null, "No world is open.");
        if (owner == null) return new Requester(null, "Open the explorer from the link /td-explore gives you in game to teleport.");
        if (owner.player() == null) return new Requester(null, "This link was opened from the server console: there is no player to teleport.");
        return server.submit(() -> {
            ServerPlayer p = server.getPlayerList().getPlayer(owner.player());
            if (p == null) return new Requester(null, owner.name() + " is not online.");
            if (!Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(p.createCommandSourceStack()))
                return new Requester(null, owner.name() + " may not teleport (needs operator rights or cheats, as /tp does).");
            return new Requester(p, null);
        }).get(2, TimeUnit.SECONDS);
    }

    /** GET /api/whoami (X-TD-Key) → {player, can_teleport, reason}. */
    private static void handleWhoAmI(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        Map<String, Object> resp = new LinkedHashMap<>();
        Owner owner = ownerOf(ex);
        resp.put("player", owner != null ? owner.name() : null);
        try {
            Requester r = requester(ex, GAME_SERVER);
            resp.put("can_teleport", r.player() != null);
            resp.put("reason", r.reason());
        } catch (Exception e) {
            resp.put("can_teleport", false);
            resp.put("reason", "The server is busy; try again.");
        }
        sendJson(ex, 200, resp);
    }

    /**
     * POST /api/teleport (X-TD-Key) {x, z, y?}: moves the player who opened this explorer link, and nobody else, to
     * block (x, z) of the overworld, on the server thread, if that player may use /tp. Without y they land on the
     * ground (or the water surface) the terrain has there.
     */
    private static void handleTeleport(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("POST")) { send405(ex); return; }
        MinecraftServer server = GAME_SERVER;
        try {
            JsonObject in = readJsonObject(ex, 512);
            double x = ExplorerWaypoints.num(in, "x"), z = ExplorerWaypoints.num(in, "z");
            if (Math.abs(x) > 29_999_000 || Math.abs(z) > 29_999_000) { sendError(ex, 400, "outside the world"); return; }
            Double yIn = null;
            if (in.has("y") && !in.get("y").isJsonNull()) {
                double y = ExplorerWaypoints.num(in, "y");
                if (y < -2048 || y > 4096) { sendError(ex, 400, "y out of range"); return; }
                yIn = y;
            }
            Requester r = requester(ex, server);
            if (r.player() == null) { sendError(ex, 403, r.reason()); return; }
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
            double y = yIn != null ? yIn : groundY(bx, bz) + 1.0;
            UUID who = r.player().getUUID();
            String result = server.submit(() -> {
                ServerPlayer p = server.getPlayerList().getPlayer(who);
                if (p == null) return "gone";
                // checked again on the server thread, at the moment of the teleport
                if (!Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(p.createCommandSourceStack())) return "denied";
                ServerLevel overworld = server.overworld();
                p.teleportTo(overworld, bx + 0.5, y, bz + 0.5, Set.of(), p.getYRot(), p.getXRot(), true);
                return "ok";
            }).get(10, TimeUnit.SECONDS);
            if (!"ok".equals(result)) { sendError(ex, 403, result.equals("gone") ? "The player left." : "Not allowed to teleport."); return; }
            LOG.info("Terrain explorer: teleported {} to {} {} {}", r.player().getName().getString(), bx, Math.round(y), bz);
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("x", bx); resp.put("y", y); resp.put("z", bz);
            sendJson(ex, 200, resp);
        } catch (IllegalArgumentException e) {
            sendError(ex, 400, e.getMessage());
        } catch (Exception e) {
            LOG.warn("Explorer teleport failed", e);
            sendError(ex, 500, "teleport failed");
        }
    }

    /** Block Y of the ground (or of the water over it) at block (x, z), from the same terrain tiles the world uses. */
    private static int groundY(int x, int z) {
        int size = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(size);
        int x0 = (x >> shift) << shift, z0 = (z >> shift) << shift;
        LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(z0, x0, z0 + size, x0 + size);
        int lx = x - x0, lz = z - z0;
        int ground = HeightConverter.convertToMinecraftHeight(d.heightmap[lz][lx]);
        int top = Math.max(ground, HeightConverter.seaLevel());
        if (d.water != null && d.water[lz][lx] != LocalTerrainProvider.HeightmapData.NO_WATER)
            top = Math.max(top, HeightConverter.convertToMinecraftHeight(d.water[lz][lx]));
        return top;
    }

    // =========================================================================
    // MapFrontiers
    // =========================================================================

    /** GET /api/planet_grid → the whole planet as a longitude/latitude grid ({@link ExplorerPlanet#grid}); 404 if not a planet. */
    private static void handlePlanetGrid(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        try {
            byte[] g = ExplorerPlanet.grid();
            if (g == null) { sendError(ex, 404, "not a planet world"); return; }
            ex.getResponseHeaders().set("Content-Encoding", "gzip");
            sendBinary(ex, g, parseQuery(ex.getRequestURI()));
        } catch (Exception e) {
            LOG.error("explorer planet grid error", e);
            sendError(ex, 500, say(e));
        }
    }

    /**
     * GET /api/frontiers → {status, frontiers:[...]} (see {@link MapFrontiersBridge#overworldFrontiers}): the global
     * frontiers, and the personal ones of the player whose /td-explore link this page was opened with (X-TD-Key).
     */
    private static void handleFrontiers(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("GET")) { send405(ex); return; }
        Map<String, Object> resp = new LinkedHashMap<>();
        Owner owner = ownerOf(ex);
        resp.put("status", MapFrontiersBridge.status());
        resp.put("frontiers", MapFrontiersBridge.overworldFrontiers(owner != null ? owner.player() : null));
        String why = frontierEditRefusal(owner);
        Map<String, Object> edit = new LinkedHashMap<>();
        edit.put("ok", why == null);
        edit.put("reason", why);
        resp.put("edit", edit);
        resp.put("personal", owner != null && owner.player() != null);
        sendJson(ex, 200, resp);
    }

    /** Why this page may not edit frontiers (null when it may try): MapFrontiers missing or not ready, or no player behind the link. */
    private static String frontierEditRefusal(Owner owner) {
        String st = MapFrontiersBridge.status();
        if (st.equals("missing")) return "MapFrontiers is not installed.";
        if (st.equals("waiting")) return "MapFrontiers is not ready: open a world first.";
        return playerRefusal(owner, "edit frontiers");
    }

    /** The player part of the frontier rule, shared by every edit the page makes to a world: a player's /td-explore link. */
    private static String playerRefusal(Owner owner, String what) {
        if (owner == null) return "Open the explorer from the link /td-explore gives you in game to " + what + ".";
        if (owner.player() == null) return "This link was opened from the server console: only a player can " + what + ".";
        return null;
    }

    /** Why this request may not rename map features (null: it may): an open world and the frontier rule's player. */
    static String renameRefusal(HttpExchange ex) {
        if (GAME_SERVER == null) return "Open a world: names are kept in its save folder.";
        return playerRefusal(ownerOf(ex), "rename places");
    }

    static MinecraftServer gameServer() {
        return GAME_SERVER;
    }

    static final int FRONTIER_MAX_VERTICES = 5000, FRONTIER_MAX_NAME = 48;
    private static final java.util.regex.Pattern UUID_IN = java.util.regex.Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /**
     * POST /api/frontier_edit (X-TD-Key) {op: create | update | delete, id, name1, name2, color "#rrggbb",
     * vertices [[x, z], ...], personal} → {frontier} or {deleted}. Changes a MapFrontiers frontier as the player whose
     * /td-explore link the page was opened with: MapFrontiers decides whether that player may (see
     * {@link MapFrontiersBridge}), saves it and tells every client. Like a teleport it needs the key of the link, so a
     * page without one (or another program on this machine that does not know the key) cannot change anything.
     */
    private static void handleFrontierEdit(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("POST")) { send405(ex); return; }
        Owner owner = ownerOf(ex);
        String why = frontierEditRefusal(owner);
        if (why != null) { sendError(ex, owner == null || owner.player() == null ? 403 : 409, why); return; }
        MinecraftServer server = GAME_SERVER;
        try {
            JsonObject in = readJsonObject(ex, 512 << 10);
            String op = in.has("op") && in.get("op").isJsonPrimitive() ? in.get("op").getAsString() : "";
            Map<String, Object> resp = new LinkedHashMap<>();
            switch (op) {
                case "create" -> {
                    List<int[]> v = frontierVertices(in);
                    if (v == null) throw new IllegalArgumentException("vertices required");
                    String n1 = frontierName(in, "name1"), n2 = frontierName(in, "name2");
                    Integer c = frontierColor(in);
                    boolean personal = !in.has("personal") || in.get("personal").isJsonNull() || frontierBool(in, "personal");
                    resp.put("frontier", MapFrontiersBridge.create(server, owner.player(), owner.name(), personal,
                            n1 == null || (n1.isEmpty() && (n2 == null || n2.isEmpty())) ? "New frontier" : n1, n2 == null ? "" : n2,
                            c == null ? 0x4f7fd9 : c, v));
                }
                case "update" -> {
                    UUID id = frontierId(in);
                    List<int[]> v = frontierVertices(in);
                    String n1 = frontierName(in, "name1"), n2 = frontierName(in, "name2");
                    Integer c = frontierColor(in);
                    if (v == null && n1 == null && n2 == null && c == null) throw new IllegalArgumentException("nothing to change");
                    resp.put("frontier", MapFrontiersBridge.update(server, owner.player(), owner.name(), id, n1, n2, c, v));
                }
                case "delete" -> {
                    MapFrontiersBridge.delete(server, owner.player(), owner.name(), frontierId(in));
                    resp.put("deleted", true);
                }
                default -> { sendError(ex, 400, "op must be create, update or delete"); return; }
            }
            sendJson(ex, 200, resp);
        } catch (IllegalArgumentException e) {
            sendError(ex, 400, e.getMessage());
        } catch (MapFrontiersBridge.EditException e) {
            sendError(ex, e.status, e.getMessage());
        }
    }

    private static UUID frontierId(JsonObject in) {
        if (!in.has("id") || !in.get("id").isJsonPrimitive()) throw new IllegalArgumentException("id required");
        String s = in.get("id").getAsString();
        java.util.regex.Matcher m = s.length() <= 80 ? UUID_IN.matcher(s) : null;
        if (m == null || !m.find()) throw new IllegalArgumentException("bad frontier id");
        return UUID.fromString(m.group());
    }

    private static boolean frontierBool(JsonObject in, String key) {
        JsonElement e = in.get(key);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException(key + " must be true or false");
        return e.getAsBoolean();
    }

    /** A name as MapFrontiers takes it (48 characters at most, one line), or null when the request has none. */
    private static String frontierName(JsonObject in, String key) {
        if (!in.has(key) || in.get(key).isJsonNull()) return null;
        JsonElement e = in.get(key);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw new IllegalArgumentException(key + " must be text");
        String s = e.getAsString().strip();
        if (s.length() > FRONTIER_MAX_NAME) throw new IllegalArgumentException("name too long (" + FRONTIER_MAX_NAME + " characters at most)");
        for (int k = 0; k < s.length(); k++) {
            if (Character.isISOControl(s.charAt(k))) throw new IllegalArgumentException("name must be one line of plain text");
        }
        return s;
    }

    private static Integer frontierColor(JsonObject in) {
        if (!in.has("color") || in.get("color").isJsonNull()) return null;
        JsonElement e = in.get("color");
        String s = e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : "";
        if (!s.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("color must be #rrggbb");
        return Integer.parseInt(s.substring(1), 16);
    }

    /** The corners of a polygon in whole blocks, or null when the request has none: 3 to 5000, finite, inside the world, not all on one line. */
    private static List<int[]> frontierVertices(JsonObject in) {
        if (!in.has("vertices") || in.get("vertices").isJsonNull()) return null;
        if (!in.get("vertices").isJsonArray()) throw new IllegalArgumentException("vertices must be a list of [x, z]");
        com.google.gson.JsonArray a = in.getAsJsonArray("vertices");
        if (a.size() > FRONTIER_MAX_VERTICES) throw new IllegalArgumentException("too many corners (" + FRONTIER_MAX_VERTICES + " at most)");
        List<int[]> out = new ArrayList<>();
        for (JsonElement e : a) {
            if (!e.isJsonArray() || e.getAsJsonArray().size() != 2) throw new IllegalArgumentException("vertices must be a list of [x, z]");
            int[] p = new int[2];
            for (int k = 0; k < 2; k++) {
                JsonElement c = e.getAsJsonArray().get(k);
                double d;
                try {
                    if (!c.isJsonPrimitive() || !c.getAsJsonPrimitive().isNumber()) throw new NumberFormatException();
                    d = c.getAsDouble();
                } catch (NumberFormatException bad) {
                    throw new IllegalArgumentException("vertices must be numbers");
                }
                if (!Double.isFinite(d) || Math.abs(d) > 29_999_000) throw new IllegalArgumentException("a corner is outside the world");
                p[k] = (int) Math.floor(d);
            }
            if (!out.isEmpty() && out.get(out.size() - 1)[0] == p[0] && out.get(out.size() - 1)[1] == p[1]) continue;   // a doubled corner
            out.add(p);
        }
        if (out.size() > 1 && out.get(0)[0] == out.get(out.size() - 1)[0] && out.get(0)[1] == out.get(out.size() - 1)[1]) out.remove(out.size() - 1);
        if (out.size() < 3) throw new IllegalArgumentException("a frontier needs at least 3 different corners");
        double area = 0;
        for (int k = 0; k < out.size(); k++) {
            int[] p = out.get(k), q = out.get((k + 1) % out.size());
            area += (double) p[0] * q[1] - (double) q[0] * p[1];
        }
        if (area == 0) throw new IllegalArgumentException("the corners enclose no area");
        return out;
    }

    /**
     * POST /api/frontier_stats {rings | chunks, mode} → the true ground areas (land, sea, lakes, rivers), perimeter,
     * length, width and the climate and relief of one frontier: see {@link ExplorerFrontierStats#stats}. A POST only
     * because a frontier does not fit a query string; it reads the world and changes nothing.
     */
    /** POST /api/frontier_river {rings | chunks} → the longest river inside one frontier: see {@link ExplorerFrontierStats#river}. */
    private static void handleFrontierRiver(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("POST")) { send405(ex); return; }
        try {
            sendJson(ex, 200, ExplorerFrontierStats.river(readJsonObject(ex, 8 << 20)));
        } catch (IllegalArgumentException | IllegalStateException | ClassCastException | IndexOutOfBoundsException e) {
            sendError(ex, 400, String.valueOf(e.getMessage()));
        } catch (Exception e) {
            LOG.error("explorer frontier river error", e);
            sendError(ex, 500, say(e));
        }
    }

    private static void handleFrontierStats(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equalsIgnoreCase("POST")) { send405(ex); return; }
        try {
            sendJson(ex, 200, ExplorerFrontierStats.stats(readJsonObject(ex, 8 << 20)));
        } catch (ExplorerFrontierStats.Superseded e) {
            sendError(ex, 409, "replaced by a newer request");
        } catch (IllegalArgumentException | IllegalStateException | ClassCastException | IndexOutOfBoundsException e) {
            sendError(ex, 400, String.valueOf(e.getMessage()));
        } catch (Exception e) {
            LOG.error("explorer frontier stats error", e);
            sendError(ex, 500, say(e));
        }
    }

    // =========================================================================
    // Biome search groups
    // =========================================================================

    /** Groups the biome search offers besides names: forest, grassland, desert, tundra, wetland, alpine, coast... */
    static List<String> searchGroups(TDBiome b) {
        String k = b.path;
        List<String> g = new ArrayList<>();
        java.util.function.Predicate<String> has = re -> java.util.regex.Pattern.compile(re).matcher(k).find();
        if (b.ocean) g.add("ocean");
        switch (b.group) {
            case FOREST, TEMPERATE_RAINFOREST -> g.add("forest");
            case STEPPE, PLAINS, SAVANNA -> g.add("grassland");
            case DESERT -> g.add(k.startsWith("polar") || k.equals("polygon_ground") ? "tundra" : "desert");
            case TUNDRA -> g.add("tundra");
            case WETLAND -> g.add("wetland");
            case POLAR -> g.add("ice");
            case MEDITERRANEAN -> g.add("shrubland");
            case AZONAL -> g.add("rock and volcanic");
            default -> { }
        }
        if (!b.ocean) {
            if (has.test("forest|woodland|grove|taiga|rainforest|carr|_bor$|flatwoods|parkland|mallee|muskeg|kipuka|thicket|treeline|krummholz|hemlock|redwood|kauri|beech|dipterocarp|saxaul|palm_swamp|mangrove|eucalypt|bamboo|kerangas|larch"))
                addOnce(g, "forest");
            if (has.test("prairie|grassland|steppe|meadow|savanna|pasture|dehesa|veld|pampas|potholes|palmares|bowal|espinal|oak_barrens"))
                addOnce(g, "grassland");
            if (has.test("desert|hamada|takyr|salt_flats|playa|bajada|gibber|karoo|oasis|gypsum|coppice_dunes|chenopod"))
                addOnce(g, "desert");
            if (has.test("tundra|fellfield|polygon|palsa|lichen"))
                addOnce(g, "tundra");
            if (has.test("marsh|swamp|bog|fen|mire|carr|reed|mudflat|muskeg|flooded|bofedal|potholes|wet_|riparian|bottomland|mangrove|nipa"))
                addOnce(g, "wetland");
            if (has.test("alpine|subalpine|montane|glacier|scree|krummholz|nunatak|puna|treeline|avalanche|fellfield|kobresia|mountain|cloud_forest|bristlecone|dwarf_mountain_pine"))
                addOnce(g, "alpine");
            if (has.test("beach|cliff|coastal|maritime|salt_marsh|mudflat|mangrove|nipa|lomas|sea_"))
                addOnce(g, "coast");
            if (has.test("ice|glacier|nunatak|dry_valley"))
                addOnce(g, "ice");
            if (has.test("scrub|heath|chaparral|fynbos|mallee|maquis|renosterveld|kwongan|thicket|shrubland"))
                addOnce(g, "shrubland");
        } else {
            if (has.test("reef|lagoon|seagrass|kelp")) addOnce(g, "coast");
            if (has.test("ice|iceberg|polynya|polar")) addOnce(g, "ice");
        }
        return g;
    }

    private static void addOnce(List<String> g, String s) {
        if (!g.contains(s)) g.add(s);
    }

    static JsonObject readJsonObject(HttpExchange ex, int maxBytes) throws IOException {
        String body = readBody(ex, maxBytes + 1);
        if (body.length() > maxBytes) throw new IllegalArgumentException("request too large");
        JsonElement e;
        try {
            e = JsonParser.parseString(body);
        } catch (RuntimeException bad) {
            throw new IllegalArgumentException("bad JSON");
        }
        if (!e.isJsonObject()) throw new IllegalArgumentException("expected a JSON object");
        return e.getAsJsonObject();
    }

    static Integer getStrictInt(Map<String, String> q, String key) {
        String v = q.get(key);
        if (v == null || !v.matches("-?\\d{1,9}")) return null;
        return Integer.parseInt(v);
    }

    // =========================================================================
    // Coarse channel helper — port of _coarse_channel() in server.py
    // =========================================================================

    /**
     * Return the given channel of the coarse map in real units.
     * Channels 0 and 1: undo signed-sqrt (sign(v) * v^2).
     */
    private static float[] coarseChannel(int ci0, int ci1, int cj0, int cj1, int channel) throws Exception {
        FloatTensor slice = LocalTerrainProvider.getPipelineCoarse(ci0, cj0, ci1, cj1);
        int H = ci1 - ci0, W = cj1 - cj0;
        float[] result = new float[H * W];
        for (int i = 0; i < H * W; i++) {
            float w   = slice.data[6 * H * W + i];
            float raw = (w > 1e-8f) ? slice.data[channel * H * W + i] / w : 0f;
            // Channels 0 (elev) and 1 (p5): signed-sqrt → real units via sign(v)*v^2
            result[i] = (channel <= 1) ? (float) (Math.signum(raw) * raw * raw) : raw;
        }
        return result;
    }

    // =========================================================================
    // PNG rendering
    // =========================================================================

    /** Encode RGBA channels (float[4][H*W]) to a PNG byte array. */
    private static byte[] toPng(float[][] rgba, int H, int W) throws IOException {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int idx = r * W + c;
                int ri = (int) (clamp01(rgba[0][idx]) * 255f + 0.5f);
                int gi = (int) (clamp01(rgba[1][idx]) * 255f + 0.5f);
                int bi = (int) (clamp01(rgba[2][idx]) * 255f + 0.5f);
                int ai = (int) (clamp01(rgba[3][idx]) * 255f + 0.5f);
                img.setRGB(c, r, (ai << 24) | (ri << 16) | (gi << 8) | bi);
            }
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }

    private static float[][] applyColormap1D(float[] data, int H, int W, float vmin, float vmax, String cmap) {
        float[][] rgba = new float[4][H * W];
        for (int i = 0; i < H * W; i++) {
            float t = (data[i] - vmin) / (vmax - vmin);
            float[] rgb;
            switch (cmap) {
                case "terrain": rgb = Colormaps.terrain(clamp01(t)); break;
                case "rdbu_r":  rgb = Colormaps.rdBuR(clamp01(t));   break;
                default:        rgb = Colormaps.viridis(clamp01(t)); break;
            }
            rgba[0][i] = rgb[0]; rgba[1][i] = rgb[1]; rgba[2][i] = rgb[2]; rgba[3][i] = 1f;
        }
        return rgba;
    }

    // =========================================================================
    // HTTP utilities
    // =========================================================================

    static void sendJson(HttpExchange ex, int status, Object obj) throws IOException {
        byte[] body = GSON.toJson(obj).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(body); }
        ex.close();
    }

    /**
     * What a player is told of a failure: the message, where it was written for people; else that the game's log has the
     * details. Every caller logs the exception.
     */
    static String say(Throwable e) {
        while ((e instanceof java.util.concurrent.ExecutionException || e instanceof java.util.concurrent.CompletionException) && e.getCause() != null) e = e.getCause();
        if (e instanceof OutOfMemoryError) return "the game ran out of memory";
        boolean ours = e instanceof IllegalStateException || e instanceof IllegalArgumentException || e instanceof IOException;
        String m = ours ? e.getMessage() : null;
        return m == null || m.contains("Exception") || m.contains("java.") ? "something went wrong in the game; its log has the details" : m;
    }

    static void sendError(HttpExchange ex, int status, String msg) throws IOException {
        Map<String, String> err = new HashMap<>();
        err.put("error", msg != null ? msg : "unknown error");
        sendJson(ex, status, err);
    }

    static void send405(HttpExchange ex) throws IOException {
        sendError(ex, 405, "Method Not Allowed");
    }

    private static String readBody(HttpExchange ex, int maxBytes) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            byte[] buf = in.readNBytes(maxBytes);
            return new String(buf, StandardCharsets.UTF_8);
        }
    }

    static Map<String, String> parseQuery(URI uri) {
        Map<String, String> map = new HashMap<>();
        String rawQuery = uri.getRawQuery();
        if (rawQuery == null || rawQuery.isEmpty()) return map;
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq >= 0) {
                map.put(pair.substring(0, eq), pair.substring(eq + 1));
            } else {
                map.put(pair, "");
            }
        }
        return map;
    }

    // =========================================================================
    // Math utilities
    // =========================================================================

    private static float nanMin(float[] arr) {
        float min = Float.MAX_VALUE;
        for (float v : arr) if (!Float.isNaN(v) && v < min) min = v;
        return min == Float.MAX_VALUE ? 0f : min;
    }

    private static float nanMax(float[] arr) {
        float max = -Float.MAX_VALUE;
        for (float v : arr) if (!Float.isNaN(v) && v > max) max = v;
        return max == -Float.MAX_VALUE ? 0f : max;
    }

    private static float clamp01(float v) {
        return Math.min(1f, Math.max(0f, v));
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    /** Rounded 2-D list for coarse_data JSON (np.round equivalent). */
    private static List<List<Double>> roundedGrid(float[] flat, int H, int W, int decimals) {
        double factor = Math.pow(10, decimals);
        List<List<Double>> grid = new ArrayList<>(H);
        for (int r = 0; r < H; r++) {
            List<Double> row = new ArrayList<>(W);
            for (int c = 0; c < W; c++) {
                row.add(Math.round(flat[r * W + c] * factor) / factor);
            }
            grid.add(row);
        }
        return grid;
    }

    private static int getInt(Map<String, String> q, String key, int def) {
        String v = q.get(key);
        if (v == null) return def;
        try { return Integer.parseInt(v); } catch (NumberFormatException e) { return def; }
    }

    private static Float getFloat(Map<String, String> q, String key) {
        String v = q.get(key);
        if (v == null) return null;
        try { return Float.parseFloat(v); } catch (NumberFormatException e) { return null; }
    }
}
