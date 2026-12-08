package com.github.xandergos.terraindiffusionmc.client.map;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.ClientSettings.MapFill;
import com.github.xandergos.terraindiffusionmc.weather.ClientPages;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherGridPayload;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldCodec;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldIds;

import java.util.Locale;

/**
 * The regional weather as layers on a map: a colour fill (temperature, or rain and snow) and wind
 * arrows, drawn into an image over a stretch of the world, and the weather at one place for a
 * readout under the mouse. Uses the same grids the shader packs get ({@link WeatherGridPayload}):
 * the fine one near the player, the coarse far one beyond it. Knows nothing of any map mod: the
 * JourneyMap plugin asks it for images.
 *
 * <p>Fine detail: zoomed in far enough that the atmosphere's fine cells (the {@code weather_grid5} AIR
 * page, 96² cells of 64 blocks at scale 8 around the player, regional weather plus the micro-climate
 * when the server runs it) are a few pixels wide, temperature, wind and rain come from that page where
 * it covers the point, blended softly into the grids over its outer cells. The AIR page is kept by
 * {@link ClientWeather#pages()} for every client, shader pack or not. Without the micro-climate
 * ({@code weather.micro} off) the page carries the regional weather on the fine cells (no micro
 * offsets), which is still right, only smoother; the readout says which.
 *
 * <p>Threads: the grids and pages are published whole through volatile references (network and client
 * threads) and never changed afterwards; each drawing reads one snapshot of them ({@link Sources}).
 */
public final class WeatherMapLayers {
    /** Whether a map mod that can show the layers is installed and set up. */
    private static volatile boolean available;
    private static volatile WeatherGridPayload grid, far;
    private static volatile Runnable listener = () -> { };

    private WeatherMapLayers() {
    }

    /** Called by a map plugin once it is ready; {@code onGrid} runs on the client thread for each new grid. */
    public static void setAvailable(Runnable onGrid) {
        listener = onGrid;
        available = true;
    }

    /** Whether the grid is wanted for the map: a map mod shows it and a layer is switched on. */
    public static boolean wanted() {
        return available && (ClientSettings.mapFill() != MapFill.NONE || ClientSettings.mapWind() || ClientSettings.mapClouds());
    }

    public static void receive(WeatherGridPayload payload) {
        if (payload.page() == WeatherGridPayload.FAR) far = payload;
        else grid = payload;
        listener.run();
    }

    /**
     * A decoded atmosphere page was swapped in (client thread): a new AIR page redraws the map when fine detail is on.
     * The page itself is read from {@link ClientWeather#pages()}, which keeps it with or without shaders.
     */
    public static void pageArrived(FieldCodec.Page page) {
        if (available && page != null && page.kind == FieldIds.PAGE_AIR && ClientSettings.mapFineDetail()
                && (ClientSettings.mapFill() != MapFill.NONE || ClientSettings.mapWind() || ClientSettings.mapClouds())) {
            listener.run();
        }
    }

    public static void clear() {
        grid = null;
        far = null;
        listener.run();
    }

    public static boolean hasGrid() {
        return grid != null || far != null || (ClientSettings.mapFineDetail() && usableAir(ClientWeather.pages().air()) != null);
    }

    /**
     * The weather at one place. Temperature in degC, wind in m/s (u towards east, v towards south), the rest 0..1.
     * {@code cloud} is the low cloud's cover, {@code mid} and {@code high} the middle and high layers'.
     * {@code fine} is the share (0..1) taken from the fine AIR page; {@code micro} whether that page carries the
     * micro-climate (false: the regional weather on fine cells).
     */
    public record Sample(float cloud, float rain, float thunder, float celsius, float windU, float windV, float fine, boolean micro,
                         float mid, float high) {
        public Sample(float cloud, float rain, float thunder, float celsius, float windU, float windV) {
            this(cloud, rain, thunder, celsius, windU, windV, 0f, false, 0f, 0f);
        }

        public Sample(float cloud, float rain, float thunder, float celsius, float windU, float windV, float fine, boolean micro) {
            this(cloud, rain, thunder, celsius, windU, windV, fine, micro, 0f, 0f);
        }

        /** The share of the sky any layer covers (the layers overlapping at random). */
        public float totalCloud() {
            return 1f - (1f - clamp01(cloud)) * (1f - clamp01(mid)) * (1f - clamp01(high));
        }

        public float windSpeed() {
            return (float) Math.hypot(windU, windV);
        }

        public boolean snow() {
            return celsius < 0.5f;
        }
    }

    /** The square the grids cover (block x, z of the north-west corner, side in blocks) at game time t, or null. */
    public static double[] bounds(double t) {
        return sources(ClientSettings.mapFineDetail()).bounds(t);
    }

    // --- fine detail (the AIR page) --------------------------------------------------------------

    /** Fine cells this many screen pixels wide or less get none of the fine page; this wide or more get all of it. */
    static final double FINE_FROM_PX = 2.0, FINE_FULL_PX = 4.0;
    /** The fine page fades in over its outer cells: none at this many cells in from its edge, all at the second. */
    static final double EDGE_FROM_CELLS = 0.5, EDGE_FULL_CELLS = 8.5;
    /** The readout calls a sample fine detail from this share of the fine page on. */
    public static final float FINE_SHOWN = 0.5f;

    /**
     * What one drawing reads: the near and far grids and, when fine detail is on, the AIR page and whether it carries
     * the micro-climate. A snapshot of the volatile references, so one image never mixes two generations.
     */
    public record Sources(WeatherGridPayload near, WeatherGridPayload far, FieldCodec.Page air, boolean micro) {
        public boolean any() {
            return near != null || far != null || air != null;
        }

        /** The square the layers cover at game time t (the far grid's, else the near grid's, else the AIR page's), or null. */
        public double[] bounds(double t) {
            WeatherGridPayload g = far != null ? far : near;
            if (g != null) {
                double dt = t - g.gameTime();
                return new double[]{g.originX() + g.driftX() * dt, g.originZ() + g.driftZ() * dt, (double) g.cellBlocks() * g.size()};
            }
            if (air == null) return null;
            return new double[]{air.originX, air.originZ, (double) air.cellBlocks * Math.max(air.nx, air.nz)};
        }

        /** Block size of the fine cells, or 0 without an AIR page. */
        public int fineCellBlocks() {
            return air == null ? 0 : air.cellBlocks;
        }
    }

    /** The AIR page last looked at and whether it carries the micro-climate (one volatile pair, any thread). */
    private record AirInfo(FieldCodec.Page page, boolean micro) {
    }

    private static volatile AirInfo airInfo;

    /** The grids and pages now; the AIR page only if {@code fine} (the setting) is on. Any thread. */
    public static Sources sources(boolean fine) {
        return sources(grid, far, fine ? ClientWeather.pages().air() : null);
    }

    /** A snapshot of the given grids and AIR page (pure but for the micro-climate cache; for tests too). */
    public static Sources sources(WeatherGridPayload near, WeatherGridPayload far, FieldCodec.Page airPage) {
        FieldCodec.Page air = usableAir(airPage);
        boolean micro = false;
        if (air != null) {
            AirInfo info = airInfo;
            if (info == null || info.page() != air) {
                info = new AirInfo(air, hasMicro(air));
                airInfo = info;
            }
            micro = info.micro();
        }
        return new Sources(near, far, air, micro);
    }

    /** The page if it is an AIR page with temperature and the 10 m wind, else null. */
    static FieldCodec.Page usableAir(FieldCodec.Page p) {
        if (p == null || p.kind != FieldIds.PAGE_AIR || p.cellBlocks <= 0) return null;
        return p.get(FieldIds.T2) != null && p.get(FieldIds.U10) != null && p.get(FieldIds.V10) != null ? p : null;
    }

    /**
     * Whether an AIR page carries the micro-climate. The page header does not say, but the stub micro-climate
     * (weather.micro off, or not yet built) leaves its own fields at their neutral values everywhere: shelter 1, no
     * speed-up, one turbulence intensity (z0 0.1 m). Any cell off those means the micro-climate field was sampled.
     */
    static boolean hasMicro(FieldCodec.Page p) {
        float[] shelter = p.get(FieldIds.SHELTER), speedUp = p.get(FieldIds.SPEED_UP), gust = p.get(FieldIds.GUST_I);
        if (shelter != null) for (float v : shelter) if (!Float.isNaN(v) && Math.abs(v - 1f) > 0.02f) return true;
        if (speedUp != null) for (float v : speedUp) if (!Float.isNaN(v) && v > 0.01f) return true;
        if (gust != null) {
            float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
            for (float v : gust) {
                if (Float.isNaN(v)) continue;
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
            if (hi - lo > 0.01f) return true;
        }
        return false;
    }

    /** How much of the fine page a map showing {@code blocksPerPixel} blocks per screen pixel takes (0..1). */
    public static float zoomFine(double blocksPerPixel, int cellBlocks) {
        if (cellBlocks <= 0 || !(blocksPerPixel > 0)) return 0f;
        return smooth(FINE_FROM_PX, FINE_FULL_PX, cellBlocks / blocksPerPixel);
    }

    /** The AIR page's share at block (x, z) by its edge (0 outside it, 1 from {@link #EDGE_FULL_CELLS} cells in). */
    static float edgeWeight(FieldCodec.Page p, double x, double z) {
        double c = p.cellBlocks;
        double inset = Math.min(Math.min(x - p.originX, p.originX + p.nx * c - x), Math.min(z - p.originZ, p.originZ + p.nz * c - z)) / c;
        return smooth(EDGE_FROM_CELLS, EDGE_FULL_CELLS, inset);
    }

    private static float smooth(double from, double to, double v) {
        double f = Math.max(0.0, Math.min(1.0, (v - from) / (to - from)));
        return (float) (f * f * (3.0 - 2.0 * f));
    }

    /**
     * The weather at block (x, z) at game time t: the near grid's where it reaches, else the far one's; null outside both.
     * No fine detail (the regional grids only).
     */
    public static Sample sample(double x, double z, double t) {
        return sample(sources(false), x, z, t, 0f);
    }

    /**
     * The weather at block (x, z) at game time t from {@code src}: the near grid's where it reaches, else the far one's,
     * with the AIR page's laid over it by {@code zoom} (0..1, {@link #zoomFine}) times its edge weight. Null where
     * nothing covers the point. Any thread.
     */
    public static Sample sample(Sources src, double x, double z, double t, float zoom) {
        WeatherGridPayload g = src.near(), f = src.far();
        double[] inset = new double[1];
        Sample coarse = g == null ? null : sample(g, x, z, t, inset);
        if (coarse == null) {
            if (f != null) coarse = sample(f, x, z, t, null);
        } else if (f != null && inset[0] < NEAR_FULL_CELLS) {
            // the near grid gives way to the far one over its outer cells, as the cloud layer does
            // (CloudCoverLayer.fields): the colour fill does not jump along a straight line where it ends
            float w = smooth(NEAR_FROM_CELLS, NEAR_FULL_CELLS, inset[0]);
            Sample fs = w < 1f ? sample(f, x, z, t, null) : null;
            if (fs != null) {
                coarse = new Sample(mix(fs.cloud(), coarse.cloud(), w), mix(fs.rain(), coarse.rain(), w),
                        mix(fs.thunder(), coarse.thunder(), w), mix(fs.celsius(), coarse.celsius(), w),
                        mix(fs.windU(), coarse.windU(), w), mix(fs.windV(), coarse.windV(), w),
                        coarse.fine(), coarse.micro(), mix(fs.mid(), coarse.mid(), w), mix(fs.high(), coarse.high(), w));
            }
        }
        FieldCodec.Page air = src.air();
        if (air == null || !(zoom > 0f)) return coarse;
        float w = zoom * edgeWeight(air, x, z);
        if (!(w > 0f)) return coarse;
        float celsius = ClientPages.bilinear(air, FieldIds.T2, x, z);
        float u = ClientPages.bilinear(air, FieldIds.U10, x, z), v = ClientPages.bilinear(air, FieldIds.V10, x, z);
        if (Float.isNaN(celsius) || Float.isNaN(u) || Float.isNaN(v)) return coarse;
        float precip = ClientPages.bilinear(air, FieldIds.PRECIP, x, z);
        float low = ClientPages.bilinear(air, FieldIds.CLOUD_LOW, x, z);
        // the grids' rain is sqrt(mm/h / 8) (WeatherGridService.sample), their cloud the low layer
        float rain = Float.isNaN(precip) ? (coarse == null ? 0f : coarse.rain()) : clamp01((float) Math.sqrt(Math.max(0f, precip) / 8f));
        float cloud = Float.isNaN(low) ? (coarse == null ? 0f : coarse.cloud()) : clamp01(low);
        float midP = ClientPages.bilinear(air, FieldIds.CLOUD_MID, x, z), highP = ClientPages.bilinear(air, FieldIds.CLOUD_HIGH, x, z);
        float mid = Float.isNaN(midP) ? (coarse == null ? 0f : coarse.mid()) : clamp01(midP);
        float high = Float.isNaN(highP) ? (coarse == null ? 0f : coarse.high()) : clamp01(highP);
        if (coarse == null) return new Sample(cloud, rain, 0f, celsius, u, v, w, src.micro(), mid, high);
        return new Sample(mix(coarse.cloud(), cloud, w), mix(coarse.rain(), rain, w), coarse.thunder(),   // thunder: grids only
                mix(coarse.celsius(), celsius, w), mix(coarse.windU(), u, w), mix(coarse.windV(), v, w), w, src.micro(),
                mix(coarse.mid(), mid, w), mix(coarse.high(), high, w));
    }

    private static float mix(float a, float b, float w) {
        return a + (b - a) * w;
    }

    /** The near grid gives way to the far one over its outer cells (from this many cells in to the edge); shared with {@link CloudCoverLayer}. */
    static final float NEAR_FULL_CELLS = 4f, NEAR_FROM_CELLS = 0.5f;

    /** One grid's weather at (x, z), or null outside it; {@code insetOut[0]} (if given): how far inside its edge (cells). */
    static Sample sample(WeatherGridPayload g, double x, double z, double t, double[] insetOut) {
        double dt = t - g.gameTime();
        double fx = (x - g.originX() - g.driftX() * dt) / g.cellBlocks() - 0.5;
        double fz = (z - g.originZ() - g.driftZ() * dt) / g.cellBlocks() - 0.5;
        int n = g.size();
        if (fx < -0.5 || fz < -0.5 || fx > n - 0.5 || fz > n - 0.5) return null;
        if (insetOut != null) insetOut[0] = Math.min(Math.min(fx + 0.5, n - 0.5 - fx), Math.min(fz + 0.5, n - 0.5 - fz));
        int i0 = (int) Math.floor(fx), j0 = (int) Math.floor(fz);
        float ax = (float) (fx - i0), az = (float) (fz - j0);
        int i1 = clamp(i0 + 1, n), j1 = clamp(j0 + 1, n);
        i0 = clamp(i0, n);
        j0 = clamp(j0, n);
        int a = j0 * n + i0, b = j0 * n + i1, c = j1 * n + i0, d = j1 * n + i1;
        return new Sample(
                lerpUnit(g.cloud(), a, b, c, d, ax, az),
                lerpUnit(g.rain(), a, b, c, d, ax, az),
                lerpUnit(g.thunder(), a, b, c, d, ax, az),
                lerp(WeatherGridPayload.celsius(g.temperature()[a]), WeatherGridPayload.celsius(g.temperature()[b]),
                        WeatherGridPayload.celsius(g.temperature()[c]), WeatherGridPayload.celsius(g.temperature()[d]), ax, az),
                lerp(WeatherGridPayload.wind(g.windU()[a]), WeatherGridPayload.wind(g.windU()[b]),
                        WeatherGridPayload.wind(g.windU()[c]), WeatherGridPayload.wind(g.windU()[d]), ax, az),
                lerp(WeatherGridPayload.wind(g.windV()[a]), WeatherGridPayload.wind(g.windV()[b]),
                        WeatherGridPayload.wind(g.windV()[c]), WeatherGridPayload.wind(g.windV()[d]), ax, az),
                0f, false,
                lerpUnit(g.mid(), a, b, c, d, ax, az),
                lerpUnit(g.high(), a, b, c, d, ax, az));
    }

    // --- the image ------------------------------------------------------------------------------

    /**
     * The layers as ARGB pixels (rows north to south) over blocks [minX, maxX) x [minZ, maxZ) at
     * game time t, width x height pixels. Wind arrows stand every {@code arrowSpacing} pixels.
     * Transparent where there is nothing to show or no weather. Safe to call off the client thread.
     */
    public static int[] image(MapFill fill, boolean wind, double minX, double minZ, double maxX, double maxZ,
                              int width, int height, double t, float opacity, float arrowSpacing) {
        return image(sources(false), Double.NaN, fill, wind, null, minX, minZ, maxX, maxZ, width, height, t, opacity, arrowSpacing);
    }

    /**
     * As {@link #image(MapFill, boolean, double, double, double, double, int, int, double, float, float)}, from the
     * snapshot {@code src}; {@code screenBlocksPerPixel} is how many blocks one pixel of the map on screen shows (NaN:
     * the image's own), which decides how much of the fine page is used ({@link #zoomFine}). {@code clouds}, if not
     * null, lays the cloud cover ({@link CloudCoverLayer}) over the fill and under the arrows.
     */
    public static int[] image(Sources src, double screenBlocksPerPixel, MapFill fill, boolean wind, CloudCoverLayer.View clouds,
                              double minX, double minZ,
                              double maxX, double maxZ, int width, int height, double t, float opacity, float arrowSpacing) {
        int[] px = new int[width * height];
        if (!src.any()) return px;
        double bx = (maxX - minX) / width, bz = (maxZ - minZ) / height;
        float zoom = zoomFine(Double.isNaN(screenBlocksPerPixel) ? Math.max(bx, bz) : screenBlocksPerPixel, src.fineCellBlocks());
        double[] box = src.bounds(t);
        double edge = box[2] * 0.03;
        if (fill != MapFill.NONE) {
            for (int y = 0; y < height; y++) {
                double z = minZ + (y + 0.5) * bz;
                for (int x = 0; x < width; x++) {
                    double wx = minX + (x + 0.5) * bx;
                    Sample s = sample(src, wx, z, t, zoom);
                    if (s == null) continue;
                    double inset = Math.min(Math.min(wx - box[0], box[0] + box[2] - wx), Math.min(z - box[1], box[1] + box[2] - z));
                    float fade = (float) Math.max(0, Math.min(1, inset / edge));
                    int c = fill == MapFill.TEMPERATURE ? temperatureColor(s.celsius()) : precipitationColor(s);
                    px[y * width + x] = scaleAlpha(c, opacity * fade);
                }
            }
        }
        if (clouds != null) CloudCoverLayer.draw(src, clouds, zoom, px, width, height, minX, minZ, bx, bz, t);
        if (wind && arrowSpacing >= 6f) arrows(src, zoom, px, width, height, minX, minZ, bx, bz, t, arrowSpacing);
        return px;
    }

    private static void arrows(Sources src, float zoom, int[] px, int width, int height, double minX, double minZ,
                               double bx, double bz, double t, float spacing) {
        // arrows on a lattice fixed to the world, so they do not crawl when the view moves
        double sx = spacing * bx, sz = spacing * bz;
        long i0 = (long) Math.floor(minX / sx), j0 = (long) Math.floor(minZ / sz);
        long i1 = (long) Math.ceil((minX + width * bx) / sx), j1 = (long) Math.ceil((minZ + height * bz) / sz);
        for (long j = j0; j <= j1; j++) {
            for (long i = i0; i <= i1; i++) {
                double wx = (i + 0.5) * sx, wz = (j + 0.5) * sz;
                Sample s = sample(src, wx, wz, t, zoom);   // the fine wind where the AIR page is used
                if (s == null) continue;
                float cx = (float) ((wx - minX) / bx), cy = (float) ((wz - minZ) / bz);
                arrow(px, width, height, cx, cy, s.windU(), s.windV(), s.windSpeed(), spacing);
            }
        }
    }

    /** One arrow pointing where the wind blows, longer and redder in stronger wind; a ring when calm. */
    private static void arrow(int[] px, int width, int height, float cx, float cy, float u, float v, float speed, float spacing) {
        int color = windColor(speed);
        float half = Math.max(0.8f, spacing * 0.045f);
        if (speed < 0.7f) {
            float r = spacing * 0.12f;
            stamp(px, width, height, cx - r - 3, cy - r - 3, cx + r + 3, cy + r + 3, color, half, (x, y) -> Math.abs((float) Math.hypot(x - cx, y - cy) - r));
            return;
        }
        float len = spacing * (0.3f + 0.55f * Math.min(1f, speed / 22f));
        float l = (float) Math.hypot(u, v);
        float dx = u / l, dy = v / l;
        float x0 = cx - dx * len * 0.5f, y0 = cy - dy * len * 0.5f, x1 = cx + dx * len * 0.5f, y1 = cy + dy * len * 0.5f;
        float head = Math.max(3f, len * 0.35f);
        // the two barbs of the head, 28 degrees off the shaft
        float c = 0.883f, s = 0.469f;
        float hx1 = x1 - head * (dx * c - dy * s), hy1 = y1 - head * (dy * c + dx * s);
        float hx2 = x1 - head * (dx * c + dy * s), hy2 = y1 - head * (dy * c - dx * s);
        float pad = half + 3;
        stamp(px, width, height, Math.min(Math.min(x0, x1), Math.min(hx1, hx2)) - pad, Math.min(Math.min(y0, y1), Math.min(hy1, hy2)) - pad,
                Math.max(Math.max(x0, x1), Math.max(hx1, hx2)) + pad, Math.max(Math.max(y0, y1), Math.max(hy1, hy2)) + pad,
                color, half, (x, y) -> Math.min(segment(x, y, x0, y0, x1, y1), Math.min(segment(x, y, x1, y1, hx1, hy1), segment(x, y, x1, y1, hx2, hy2))));
    }

    private interface Distance {
        float at(float x, float y);
    }

    /** Draws a shape given by its distance function: a line of half-width {@code half} with a dark rim. */
    private static void stamp(int[] px, int width, int height, float ax, float ay, float bx, float by, int color, float half, Distance shape) {
        int x0 = Math.max(0, (int) Math.floor(ax)), y0 = Math.max(0, (int) Math.floor(ay));
        int x1 = Math.min(width - 1, (int) Math.ceil(bx)), y1 = Math.min(height - 1, (int) Math.ceil(by));
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                float d = shape.at(x + 0.5f, y + 0.5f);
                float rim = clamp01(half + 1.6f - d);
                if (rim <= 0f) continue;
                float core = clamp01(half + 0.5f - d);
                int k = y * width + x;
                px[k] = over(px[k], 0x202020, rim * 0.75f);
                px[k] = over(px[k], color, core);
            }
        }
    }

    private static float segment(float x, float y, float ax, float ay, float bx, float by) {
        float vx = bx - ax, vy = by - ay;
        float h = clamp01(((x - ax) * vx + (y - ay) * vy) / Math.max(1e-6f, vx * vx + vy * vy));
        return (float) Math.hypot(x - ax - vx * h, y - ay - vy * h);
    }

    /** Lays a colour (RGB) with coverage a over an ARGB pixel. */
    static int over(int dst, int rgb, float a) {
        if (a <= 0f) return dst;
        float da = (dst >>> 24) / 255f;
        float oa = a + da * (1 - a);
        if (oa <= 0f) return 0;
        int r = Math.round((((rgb >> 16) & 255) * a + ((dst >> 16) & 255) * da * (1 - a)) / oa);
        int g = Math.round((((rgb >> 8) & 255) * a + ((dst >> 8) & 255) * da * (1 - a)) / oa);
        int b = Math.round(((rgb & 255) * a + (dst & 255) * da * (1 - a)) / oa);
        return Math.round(oa * 255) << 24 | r << 16 | g << 8 | b;
    }

    // --- colours --------------------------------------------------------------------------------

    private static final float[] TEMP_AT = {-30, -15, -5, 0, 5, 12, 20, 27, 34, 42};
    private static final int[] TEMP_RGB = {0x7b2fa8, 0x3b4cc0, 0x4f8fe0, 0x8fd0f5, 0x7fd4a4, 0x8fd060,
            0xf0e04a, 0xf6a23a, 0xe2522b, 0x9e1a1a};

    /** Temperature colour (RGB, opaque). */
    public static int temperatureColor(float celsius) {
        return 0xff000000 | ramp(TEMP_AT, TEMP_RGB, celsius);
    }

    private static final float[] RAIN_AT = {0.04f, 0.12f, 0.25f, 0.4f, 0.6f, 0.8f};
    private static final int[] RAIN_RGB = {0x7fd8ff, 0x3fbf5f, 0x1f9a2f, 0xf0dc32, 0xf08c1e, 0xdc1e1e};
    private static final int[] SNOW_RGB = {0xe8f2ff, 0xc8dcff, 0xa0bcff, 0x8098f8, 0x6c70e8, 0x6a4cd0};

    /** Precipitation colour (ARGB): radar colours for rain, pale blues for snow, transparent when dry. */
    public static int precipitationColor(Sample s) {
        float r = s.rain();
        if (r < 0.03f) return 0;
        int rgb = ramp(RAIN_AT, s.snow() ? SNOW_RGB : RAIN_RGB, r);
        if (s.thunder() > 0.3f && !s.snow()) rgb = mixRgb(rgb, 0xc83cc8, Math.min(1f, (s.thunder() - 0.3f) * 1.6f));
        float a = clamp01((r - 0.03f) / 0.08f);
        return Math.round(a * 255) << 24 | rgb;
    }

    /** Arrow colour (RGB) by wind speed (m/s): white in a breeze, through yellow and orange to red in a gale. */
    public static int windColor(float speed) {
        return ramp(new float[]{0, 6, 11, 17, 25}, new int[]{0xffffff, 0xffffff, 0xfff07a, 0xffa23c, 0xff4a3a}, speed);
    }

    private static int ramp(float[] at, int[] rgb, float v) {
        if (v <= at[0]) return rgb[0];
        for (int k = 1; k < at.length; k++) {
            if (v <= at[k]) return mixRgb(rgb[k - 1], rgb[k], (v - at[k - 1]) / (at[k] - at[k - 1]));
        }
        return rgb[rgb.length - 1];
    }

    private static int mixRgb(int a, int b, float f) {
        int r = Math.round(((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * f);
        int g = Math.round(((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * f);
        int bl = Math.round((a & 255) + ((b & 255) - (a & 255)) * f);
        return r << 16 | g << 8 | bl;
    }

    private static int scaleAlpha(int argb, float f) {
        return Math.round((argb >>> 24) * clamp01(f)) << 24 | (argb & 0xffffff);
    }

    // --- legend and readout ---------------------------------------------------------------------

    /** Stops of the legend for a fill: value labels and colours (ARGB). */
    public static String[] legendLabels(MapFill fill) {
        if (fill == MapFill.TEMPERATURE) {
            ClientSettings.TemperatureUnit unit = ClientSettings.temperatureUnit();
            String[] out = new String[TEMP_AT.length];
            for (int k = 0; k < out.length; k++) out[k] = Math.round(unit.convert(TEMP_AT[k])) + "";
            return out;
        }
        return new String[]{"light", "", "moderate", "", "heavy", "storm"};
    }

    /** The legend's colour (ARGB) at fraction f along its bar, the stops evenly spaced. */
    public static int legendColor(MapFill fill, boolean snow, float f) {
        int[] rgb = fill == MapFill.TEMPERATURE ? TEMP_RGB : (snow ? SNOW_RGB : RAIN_RGB);
        float p = clamp01(f) * (rgb.length - 1);
        int k = Math.min((int) p, rgb.length - 2);
        return 0xff000000 | mixRgb(rgb[k], rgb[k + 1], p - k);
    }

    private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    /** Lines describing the weather at a place, in the player's units. */
    public static String[] describe(Sample s) {
        return describe(s, false);
    }

    /** As {@link #describe(Sample)}; {@code clouds}: with a line on the cloud layers (the cloud cover layer is shown). */
    public static String[] describe(Sample s, boolean clouds) {
        ClientSettings.TemperatureUnit tu = ClientSettings.temperatureUnit();
        String temp = String.format(Locale.ROOT, "%.1f%s", tu.convert(s.celsius()), tu.label);
        float speed = s.windSpeed();
        String wind = speed < 0.7f ? "Calm" : "Wind " + ClientSettings.windUnit().format(speed) + " from " + compassFrom(s.windU(), s.windV());
        String sky;
        if (s.rain() >= 0.03f && s.thunder() > 0.3f && !s.snow()) {
            sky = "Thunderstorm";
        } else if (s.rain() >= 0.03f) {
            String kind = s.snow() ? "snow" : "rain";
            sky = s.rain() < 0.15f ? "Light " + kind : (s.rain() < 0.45f ? (s.snow() ? "Snow" : "Rain") : "Heavy " + kind);
        } else {
            sky = skyWords(s);
        }
        java.util.List<String> out = new java.util.ArrayList<>(java.util.List.of(temp, wind, sky));
        if (clouds) out.add(cloudLine(s));
        if (s.fine() >= FINE_SHOWN) out.add(s.micro() ? "Fine detail (micro-climate)" : "Fine detail (no micro-climate)");
        return out.toArray(new String[0]);
    }

    /** The sky without rain, from all three cloud layers (thin high cloud is not "Clear"). */
    static String skyWords(Sample s) {
        float total = s.totalCloud();
        if (total < 0.08f) return "Clear";
        // "high cloud" only where it is there and the low and middle cloud are not the larger share
        if (s.cloud() < 0.15f && s.mid() < 0.15f && s.high() >= 0.08f && s.high() >= Math.max(s.cloud(), s.mid())) {
            return s.high() < 0.5f ? "Thin high cloud" : "High cloud veil";
        }
        String cover = total < 0.5f ? "Partly cloudy" : (total < 0.8f ? "Cloudy" : "Overcast");
        if (s.cloud() < 0.15f && s.mid() >= 0.15f) return cover + " (mid-level)";
        return cover;
    }

    /** "Cloud: low 70 %, mid 20 %, high 10 %", and ", thunderstorm" where there is one. */
    public static String cloudLine(Sample s) {
        String line = String.format(Locale.ROOT, "Cloud: low %d %%, mid %d %%, high %d %%",
                Math.round(clamp01(s.cloud()) * 100), Math.round(clamp01(s.mid()) * 100), Math.round(clamp01(s.high()) * 100));
        return s.thunder() > 0.3f ? line + ", thunderstorm" : line;
    }

    /** The compass point the wind comes from (u towards east, v towards south). */
    static String compassFrom(float u, float v) {
        // the wind comes from the opposite side: -u, -v; bearing clockwise from north (-z)
        double bearing = Math.toDegrees(Math.atan2(-u, v));
        int k = (int) Math.floorMod(Math.round(bearing / 45.0), 8);
        return COMPASS[k];
    }

    // --- small helpers --------------------------------------------------------------------------

    private static int clamp(int i, int n) {
        return Math.max(0, Math.min(n - 1, i));
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static float lerpUnit(byte[] f, int a, int b, int c, int d, float ax, float az) {
        return lerp(WeatherGridPayload.unit(f[a]), WeatherGridPayload.unit(f[b]), WeatherGridPayload.unit(f[c]), WeatherGridPayload.unit(f[d]), ax, az);
    }

    private static float lerp(float a, float b, float c, float d, float ax, float az) {
        float top = a + (b - a) * ax, bottom = c + (d - c) * ax;
        return top + (bottom - top) * az;
    }
}
