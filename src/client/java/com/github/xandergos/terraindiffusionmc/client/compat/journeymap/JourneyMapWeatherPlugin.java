package com.github.xandergos.terraindiffusionmc.client.compat.journeymap;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.ClientSettings.MapFill;
import com.github.xandergos.terraindiffusionmc.client.map.CloudCoverLayer;
import com.github.xandergos.terraindiffusionmc.client.map.WeatherMapLayers;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherGridPayload;
import com.mojang.blaze3d.platform.NativeImage;
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
import journeymap.api.v2.client.display.ImageOverlay;
import journeymap.api.v2.client.event.DisplayUpdateEvent;
import journeymap.api.v2.client.event.FullscreenDisplayEvent;
import journeymap.api.v2.client.event.FullscreenRenderEvent;
import journeymap.api.v2.client.fullscreen.CustomToolBarBuilder;
import journeymap.api.v2.client.fullscreen.IThemeButton;
import journeymap.api.v2.client.fullscreen.IThemeToolBar;
import journeymap.api.v2.client.model.MapImage;
import journeymap.api.v2.client.util.UIState;
import journeymap.api.v2.common.Context;
import journeymap.api.v2.common.JourneyMapPlugin;
import journeymap.api.v2.common.event.ClientEventRegistry;
import journeymap.api.v2.common.event.FullscreenEventRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * JourneyMap: the settlements the player has discovered ({@link SettlementMarkers}) and the regional weather as layers on the
 * full-screen map. Four buttons on the left
 * switch on the temperature or the rain and snow (a colour fill laid over the map), the cloud
 * cover (a satellite picture, over the fill) and the wind (arrows); a panel in the corner gives
 * the legend and the weather under the mouse.
 *
 * <p>Only JourneyMap loads this class (the {@code journeymap} entrypoint), so nothing here runs
 * without it. The layers are drawn by {@link WeatherMapLayers} into an image over what the map
 * shows (and a margin around it), redrawn when the view moves or new weather arrives. A fifth button is for the settlements.
 */
@JourneyMapPlugin(apiVersion = "2.0.0")
public class JourneyMapWeatherPlugin implements IClientPlugin {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion");
    private static final String MOD_ID = TerrainDiffusionMc.MOD_ID;
    /** Longest side of the layer image (pixels), and its finest detail (pixels per block). */
    private static final int MAX_PIXELS = 1024;
    private static final double MAX_PER_BLOCK = 4;
    /** How far the image reaches past the view on each side (share of the view), so a drag shows no edge. */
    private static final double MARGIN = 0.3;
    /** Wind arrows across the width of the view. */
    private static final int ARROWS_ACROSS = 14;
    /** Left edge of the buttons: just right of JourneyMap's own column of zoom buttons. */
    private static final int TOOLBAR_X = 48;
    /** New weather redraws the layers at most this often (ms). */
    private static final long WEATHER_REDRAW_MS = 8000;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "terrain-diffusion-map-weather");
        t.setDaemon(true);
        return t;
    });

    private IClientAPI api;
    /** What the full-screen map shows, while it is open. */
    private UIState view;
    private ImageOverlay overlay;
    private NativeImage image;
    private boolean building, again;
    private long lastWeatherRedraw;
    private BlockPos mouse;
    private IThemeButton temperatureButton, precipitationButton, windButton, cloudButton, settlementButton;
    private SettlementMarkers settlements;
    private NameMarkers names;
    private IThemeButton nameButton;

    @Override
    public String getModId() {
        return MOD_ID;
    }

    @Override
    public void initialize(IClientAPI api) {
        this.api = api;
        FullscreenEventRegistry.CUSTOM_TOOLBAR_UPDATE_EVENT.subscribe(MOD_ID, this::toolbar);
        FullscreenEventRegistry.FULLSCREEN_RENDER_EVENT.subscribe(MOD_ID, this::render);
        FullscreenEventRegistry.FULLSCREEN_MAP_MOVE_EVENT.subscribe(MOD_ID, e -> mouse = e.getLocation());
        ClientEventRegistry.DISPLAY_UPDATE_EVENT.subscribe(MOD_ID, this::display);
        WeatherMapLayers.setAvailable(this::weatherArrived);
        settlements = new SettlementMarkers(api);
        names = new NameMarkers(api);
        LOG.info("JourneyMap found: weather layers on the full-screen map, and the settlements the player has discovered");
    }

    // --- buttons --------------------------------------------------------------------------------

    private void toolbar(FullscreenDisplayEvent.CustomToolbarEvent event) {
        CustomToolBarBuilder b = event.getCustomToolBarBuilder();
        temperatureButton = b.getThemeToggleButton("Temperature", icon("temperature"), button -> setFill(MapFill.TEMPERATURE));
        precipitationButton = b.getThemeToggleButton("Rain and snow", icon("precipitation"), button -> setFill(MapFill.PRECIPITATION));
        windButton = b.getThemeToggleButton("Wind", icon("wind"), button -> {
            ClientSettings.setMapWind(!ClientSettings.mapWind());
            changed();
        });
        cloudButton = b.getThemeToggleButton("Cloud cover", icon("clouds"), button -> {
            ClientSettings.setMapClouds(!ClientSettings.mapClouds());
            changed();
        });
        settlementButton = b.getThemeToggleButton("Villages", icon("settlements"), button -> {
            ClientSettings.setMapSettlements(!ClientSettings.mapSettlements());
            settlements.redraw();
            syncButtons();
        });
        nameButton = b.getThemeToggleButton("Names", icon("names"), button -> {
            ClientSettings.setMapNames(!ClientSettings.mapNames());
            syncButtons();
        });
        nameButton.setTooltip("Names", "Rivers, peaks, mountain ranges, lakes, islands and seas you have been to");
        settlementButton.setTooltip("Villages", "The villages and towns you have discovered");
        cloudButton.setTooltip("Weather: cloud cover", "The clouds as a satellite sees them: thick cloud white, thin cirrus faint, storm anvils brightest");
        temperatureButton.setTooltip("Weather: temperature", "Colours the map by the air temperature");
        precipitationButton.setTooltip("Weather: rain and snow", "Where it rains or snows now, and how hard");
        windButton.setTooltip("Weather: wind", "Arrows showing where the wind blows, longer and redder in stronger wind");
        syncButtons();

        IThemeToolBar bar = b.getNewToolbar(temperatureButton, precipitationButton, cloudButton, windButton, settlementButton, nameButton);
        // on the left: a second column beside JourneyMap's zoom buttons, centred like them (the
        // corners hold JourneyMap's logo and theme label)
        Screen screen = event.getFullscreen().getScreen();
        bar.setLayoutCenteredVertical(TOOLBAR_X, screen.height / 2, 2, true);
    }

    private static Identifier icon(String name) {
        return Identifier.fromNamespaceAndPath(MOD_ID, "textures/gui/journeymap/" + name + ".png");
    }

    private void setFill(MapFill fill) {
        ClientSettings.setMapFill(ClientSettings.mapFill() == fill ? MapFill.NONE : fill);
        changed();
    }

    private void changed() {
        syncButtons();
        rebuild();
    }

    private void syncButtons() {
        MapFill fill = ClientSettings.mapFill();
        if (temperatureButton != null) temperatureButton.setToggled(fill == MapFill.TEMPERATURE);
        if (precipitationButton != null) precipitationButton.setToggled(fill == MapFill.PRECIPITATION);
        if (windButton != null) windButton.setToggled(ClientSettings.mapWind());
        if (cloudButton != null) cloudButton.setToggled(ClientSettings.mapClouds());
        if (settlementButton != null) settlementButton.setToggled(ClientSettings.mapSettlements());
        if (nameButton != null) nameButton.setToggled(ClientSettings.mapNames());
    }

    private static boolean layersOn() {
        return ClientSettings.mapFill() != MapFill.NONE || ClientSettings.mapWind() || ClientSettings.mapClouds();
    }

    // --- the overlay ----------------------------------------------------------------------------

    private void display(DisplayUpdateEvent event) {
        UIState s = event.uiState;
        if (s == null || s.ui != Context.UI.Fullscreen) return;
        if (!s.active) {
            view = null;
            removeOverlay();
            return;
        }
        view = s;
        rebuild();
    }

    private void weatherArrived() {
        long now = System.currentTimeMillis();
        if (view == null || (overlay != null && now - lastWeatherRedraw < WEATHER_REDRAW_MS)) return;
        lastWeatherRedraw = now;
        rebuild();
    }

    /** Draws the layers anew for the current view, off the client thread; one drawing at a time. */
    private void rebuild() {
        Minecraft mc = Minecraft.getInstance();
        UIState v = view;
        if (api == null || mc.level == null || v == null || !layersOn() || !Level.OVERWORLD.equals(v.dimension)
                || !WeatherMapLayers.hasGrid()) {
            removeOverlay();
            return;
        }
        if (building) {
            again = true;
            return;
        }
        double t = mc.level.getGameTime();
        // one snapshot of the grids and the fine AIR page for this drawing (they are swapped in on other threads)
        WeatherMapLayers.Sources src = WeatherMapLayers.sources(ClientSettings.mapFineDetail());
        double[] grid = src.bounds(t);
        AABB b = v.blockBounds;
        if (grid == null || b == null) return;
        double w = b.maxX - b.minX, h = b.maxZ - b.minZ;
        if (w <= 0 || h <= 0) return;
        double minX = Math.max(b.minX - w * MARGIN, grid[0]), maxX = Math.min(b.maxX + w * MARGIN, grid[0] + grid[2]);
        double minZ = Math.max(b.minZ - h * MARGIN, grid[1]), maxZ = Math.min(b.maxZ + h * MARGIN, grid[1] + grid[2]);
        if (maxX - minX < 1 || maxZ - minZ < 1) {
            removeOverlay();
            return;
        }
        double perBlock = Math.min(MAX_PER_BLOCK, MAX_PIXELS / Math.max(maxX - minX, maxZ - minZ));
        int pw = Math.max(1, (int) Math.round((maxX - minX) * perBlock));
        int ph = Math.max(1, (int) Math.round((maxZ - minZ) * perBlock));
        float spacing = (float) (w / ARROWS_ACROSS * perBlock);
        MapFill fill = ClientSettings.mapFill();
        boolean wind = ClientSettings.mapWind();
        float opacity = ClientSettings.mapOpacity() / 100f;
        double x0 = minX, z0 = minZ, x1 = maxX, z1 = maxZ;
        double screenBlocks = screenBlocksPerPixel(v);
        CloudCoverLayer.View clouds = ClientSettings.mapClouds() ? cloudView(mc) : null;
        building = true;
        worker.execute(() -> {
            int[] px = null;
            try {
                px = WeatherMapLayers.image(src, screenBlocks, fill, wind, clouds, x0, z0, x1, z1, pw, ph, t, opacity, spacing);
            } catch (Throwable e) {
                LOG.warn("Could not draw the weather layers for JourneyMap", e);
            }
            int[] pixels = px;
            mc.execute(() -> {
                building = false;
                if (pixels != null) show(pixels, pw, ph, x0, z0, x1, z1);
                if (again) {
                    again = false;
                    rebuild();
                }
            });
        });
    }

    /**
     * What the cloud layer needs from the client now: how far each cloud layer has drifted (the shader packs' offsets,
     * so the map's clouds move as the sky's do), the wind at the cloud tops, and where the sun stands.
     */
    private static CloudCoverLayer.View cloudView(Minecraft mc) {
        float[] upper = upperWind();
        // the sun: the climate sun where it rules (ClientSky); else vanilla's: rises in the east (+x) at day time 0,
        // overhead at 6000, sets in the west at 12000, its path leaning a little to the south (as the shader packs draw
        // it), so it casts some shadow at noon too
        long day = Math.floorMod(mc.level.getOverworldClockTime(), 24000L);
        double a = (day / 24000.0 - 0.25) * 2.0 * Math.PI;   // 0 at noon
        double ex = -Math.sin(a), ey = Math.cos(a);
        double tilt = Math.toRadians(25.0);
        double hx = ex, hz = ey * Math.sin(tilt), hy = ey * Math.cos(tilt);
        if (com.github.xandergos.terraindiffusionmc.client.sun.ClientSky.active()) {
            // the climate sun: the same direction the sky draws at the camera (+x east, +y up, +z south)
            org.joml.Vector3f d = com.github.xandergos.terraindiffusionmc.client.sun.ClientSky.sky().sunDir;
            hx = d.x;
            hy = d.y;
            hz = d.z;
        }
        double hl = Math.hypot(hx, hz);
        float tan = hy > 0.08 ? (float) (hl / hy) : -1f;
        float sx = hl > 1e-6 ? (float) (hx / hl) : 0f, sz = hl > 1e-6 ? (float) (hz / hl) : 1f;
        return new CloudCoverLayer.View(
                ClientWeather.cloudOffset(ClientWeather.CLOUD_LOW, 0f, 0), ClientWeather.cloudOffset(ClientWeather.CLOUD_LOW, 0f, 1),
                ClientWeather.cloudOffset(ClientWeather.CLOUD_MID, 0f, 0), ClientWeather.cloudOffset(ClientWeather.CLOUD_MID, 0f, 1),
                ClientWeather.cloudOffset(ClientWeather.CLOUD_HIGH, 0f, 0), ClientWeather.cloudOffset(ClientWeather.CLOUD_HIGH, 0f, 1),
                upper[0], upper[1], sx, sz, tan, ClientSettings.mapCloudShadows());
    }

    /** The wind at the cloud tops (m/s): the high layer's, else the direction the weather drifts. */
    private static float[] upperWind() {
        float u = ClientWeather.cloudWind(ClientWeather.CLOUD_HIGH, 0), v = ClientWeather.cloudWind(ClientWeather.CLOUD_HIGH, 1);
        if (u * u + v * v > 1e-4f) return new float[]{u, v};
        WeatherMapLayers.Sources src = WeatherMapLayers.sources(false);
        WeatherGridPayload g = src.near() != null ? src.near() : src.far();
        if (g != null && (g.driftX() != 0f || g.driftZ() != 0f)) return new float[]{g.driftX() * 100f, g.driftZ() * 100f};
        return new float[]{8f, 2f};
    }

    /** Blocks per pixel of the map on screen (NaN if the view does not say): how far the fine cells can be told apart. */
    private static double screenBlocksPerPixel(UIState v) {
        AABB b = v.blockBounds;
        if (b != null && v.displayBounds != null && v.displayBounds.getWidth() > 0) return (b.maxX - b.minX) / v.displayBounds.getWidth();
        return v.blockSize > 0 ? 1.0 / v.blockSize : Double.NaN;
    }

    private void show(int[] px, int w, int h, double minX, double minZ, double maxX, double maxZ) {
        if (view == null || !layersOn()) {
            removeOverlay();
            return;
        }
        NativeImage img = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) img.setPixel(x, y, px[y * w + x]);
        }
        MapImage mapImage = new MapImage(img).setBlur(true);
        ImageOverlay o = new ImageOverlay(MOD_ID,
                new BlockPos((int) Math.floor(minX), 0, (int) Math.floor(minZ)),
                new BlockPos((int) Math.ceil(maxX), 0, (int) Math.ceil(maxZ)), mapImage);
        o.setDimension(Level.OVERWORLD);
        o.setActiveUIs(Context.UI.Fullscreen);
        try {
            api.show(o);
        } catch (Throwable e) {
            LOG.warn("JourneyMap would not show the weather layers", e);
            img.close();
            return;
        }
        removeOverlay();
        overlay = o;
        image = img;
    }

    private void removeOverlay() {
        if (overlay != null && api != null) api.remove(overlay);
        overlay = null;
        if (image != null) image.close();
        image = null;
    }

    // --- legend and readout ---------------------------------------------------------------------

    private void render(FullscreenRenderEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        // what the map shows, every frame: JourneyMap's display events do not come when the map
        // first opens, only when it moves
        UIState now = event.getFullscreen().getUiState();
        if (now != null && now.active && !now.equals(view)) {
            view = now;
            rebuild();
        }
        if (!layersOn() || !WeatherMapLayers.hasGrid()) return;
        GuiGraphicsExtractor g = event.getGraphics();
        Font font = mc.font;
        Screen screen = event.getFullscreen().getScreen();
        MapFill fill = ClientSettings.mapFill();

        BlockPos m = mouse;
        WeatherMapLayers.Sample here = null;
        if (m != null) {
            // the same mix as the image: the fine AIR page by the zoom and its edge, the grids elsewhere
            WeatherMapLayers.Sources src = WeatherMapLayers.sources(ClientSettings.mapFineDetail());
            UIState v = view;
            float zoom = v == null ? 0f : WeatherMapLayers.zoomFine(screenBlocksPerPixel(v), src.fineCellBlocks());
            here = WeatherMapLayers.sample(src, m.getX() + 0.5, m.getZ() + 0.5, mc.level.getGameTime(), zoom);
        }
        boolean clouds = ClientSettings.mapClouds();
        String[] lines = here == null ? new String[0] : WeatherMapLayers.describe(here, clouds);

        int pad = 4, width = 132;
        for (String line : lines) width = Math.max(width, font.width(line) + 2 * pad);
        int legend = (fill == MapFill.NONE ? 0 : (fill == MapFill.PRECIPITATION ? 36 : 22)) + (clouds ? 22 : 0);
        if (legend == 0 && lines.length == 0) return;
        int height = pad * 2 + legend + lines.length * 10;
        int x = screen.width - width - 6, y = screen.height - height - 30;
        g.nextStratum();   // above the map and its layers
        g.fill(x, y, x + width, y + height, 0xB0000000);
        int cy = y + pad;
        if (fill != MapFill.NONE) {
            g.text(font, fill == MapFill.TEMPERATURE ? "Temperature (" + ClientSettings.temperatureUnit().label + ")" : "Rain / snow", x + pad, cy, 0xFFFFFFFF, false);
            cy += 10;
            cy = bar(g, font, x + pad, cy, width - 2 * pad, fill, false);
            if (fill == MapFill.PRECIPITATION) cy = bar(g, font, x + pad, cy + 2, width - 2 * pad, fill, true);
        }
        if (clouds) {
            g.text(font, "Cloud cover", x + pad, cy, 0xFFFFFFFF, false);
            cy += 10;
            int bw = width - 2 * pad;
            for (int i = 0; i < bw; i++) {
                g.fill(x + pad + i, cy, x + pad + i + 1, cy + 5, CloudCoverLayer.legendColor(i / (float) (bw - 1)));
            }
            g.text(font, "thin", x + pad, cy + 6, 0xFFDDDDDD, false);
            g.text(font, "thick", x + pad + bw - font.width("thick"), cy + 6, 0xFFDDDDDD, false);
            cy += 12;
        }
        for (String line : lines) {
            g.text(font, line, x + pad, cy, 0xFFFFFFFF, false);
            cy += 10;
        }
    }

    /** A colour bar with its labels; returns the y below it. */
    private static int bar(GuiGraphicsExtractor g, Font font, int x, int y, int w, MapFill fill, boolean snow) {
        int h = 5;
        for (int i = 0; i < w; i++) g.fill(x + i, y, x + i + 1, y + h, WeatherMapLayers.legendColor(fill, snow, i / (float) (w - 1)));
        if (fill == MapFill.TEMPERATURE) {
            String[] labels = WeatherMapLayers.legendLabels(fill);
            for (int k = 0; k < labels.length; k += 3) {
                int lx = x + Math.round(k / (float) (labels.length - 1) * (w - 1));
                int tw = font.width(labels[k]);
                g.text(font, labels[k], Math.max(x, Math.min(x + w - tw, lx - tw / 2)), y + h + 1, 0xFFDDDDDD, false);
            }
            return y + h + 11;
        }
        g.text(font, snow ? "snow" : "rain", x, y + h + 1, 0xFFDDDDDD, false);
        String right = snow ? "heavy" : "storm";
        g.text(font, right, x + w - font.width(right), y + h + 1, 0xFFDDDDDD, false);
        return y + h + 11;
    }
}
