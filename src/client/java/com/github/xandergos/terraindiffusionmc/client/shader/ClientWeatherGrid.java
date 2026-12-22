package com.github.xandergos.terraindiffusionmc.client.shader;

import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherGridPayload;

import java.util.Random;

/**
 * The regional weather around the player as shader packs see it: the last grids the server sent
 * ({@link WeatherGridPayload}), the fine near one and the coarse far one, each carried along with
 * the wind between grids and blended smoothly into the next, turned into textures. Also makes the
 * lightning flashes of distant thunderstorms. Client thread only.
 *
 * <p>{@code uWeatherGridTex} is {@code 2 * size} wide and {@code size} high: the near grid on the
 * left, the far grid on the right, one texel per cell, cell centres at {@code (i + 0.5) / size}
 * within each half:
 * <ul>
 *   <li>R: cloud density and storm intensity, 0..1;</li>
 *   <li>G: height of the cloud tops, 0 at the cloud base and 1 at the tropopause (anvils);</li>
 *   <li>B: rain or snow reaching the ground (rain shafts), 0..1;</li>
 *   <li>A: air temperature at the ground, {@code (degC + 40) / 80}; below 0.5 it freezes.</li>
 * </ul>
 *
 * <p>The cloud layers, {@code uCloudLayersTex}, are {@code 6 * size} wide: three blocks for the near
 * grid, then three for the far one. Block 0: R the low cloud's form (0 heaped .. 1 layered), G the
 * middle layer's cover, B the high layer's, A wave clouds. Block 1: R the anvils, spread downwind
 * from the storm tops ({@link CloudFields#anvils}), G cloud streets, B open cells, A lee waves.
 * Block 2: R and G the wind near the ground, {@code 0.5 + m/s / 80} (x east, z south).
 */
final class ClientWeatherGrid {
    /** Ticks over which a new grid replaces the old one. */
    private static final int BLEND_TICKS = 40;
    /** Raw fields a grid blends (see {@link #sample}). */
    private static final int FIELDS = 14;

    /** One grid as the server sent it, with its derived channels. */
    private static final class Grid {
        final int page;
        final long time;
        final int originX, originZ, cell, size;
        final float driftX, driftZ, metresPerBlock;
        final int seaLevel;
        final float[] cloud, rain, thunder, celsius, form, mid, high, lens, streets, open, waves, windU, windV;
        /** The anvils, worked out once for the heights they were made for. */
        float[] anvil;
        float anvilBase = Float.NaN, anvilTropo = Float.NaN;

        Grid(WeatherGridPayload p) {
            page = p.page();
            time = p.gameTime();
            originX = p.originX();
            originZ = p.originZ();
            cell = p.cellBlocks();
            size = p.size();
            driftX = p.driftX();
            driftZ = p.driftZ();
            metresPerBlock = p.metresPerBlock();
            seaLevel = p.seaLevel();
            int n = size * size;
            cloud = new float[n];
            rain = new float[n];
            thunder = new float[n];
            celsius = new float[n];
            form = new float[n];
            mid = new float[n];
            high = new float[n];
            lens = new float[n];
            streets = new float[n];
            open = new float[n];
            waves = new float[n];
            windU = new float[n];
            windV = new float[n];
            for (int k = 0; k < n; k++) {
                form[k] = WeatherGridPayload.unit(p.form()[k]);
                mid[k] = WeatherGridPayload.unit(p.mid()[k]);
                high[k] = WeatherGridPayload.unit(p.high()[k]);
                lens[k] = WeatherGridPayload.unit(p.lens()[k]);
                cloud[k] = WeatherGridPayload.unit(p.cloud()[k]);
                rain[k] = WeatherGridPayload.unit(p.rain()[k]);
                thunder[k] = WeatherGridPayload.unit(p.thunder()[k]);
                celsius[k] = WeatherGridPayload.celsius(p.temperature()[k]);
                streets[k] = WeatherGridPayload.unit(p.streets()[k]);
                open[k] = WeatherGridPayload.unit(p.open()[k]);
                waves[k] = WeatherGridPayload.unit(p.waves()[k]);
                windU[k] = WeatherGridPayload.wind(p.windU()[k]);
                windV[k] = WeatherGridPayload.wind(p.windV()[k]);
            }
        }

        /** West edge of the grid at {@code t} (ticks), carried along with the weather. */
        double originX(double t) {
            return originX + driftX * (t - time);
        }

        double originZ(double t) {
            return originZ + driftZ * (t - time);
        }

        float worldSize() {
            return (float) cell * size;
        }

        /** Whether block (x, z) lies inside at time t, at least {@code margin} of the width from every edge. */
        boolean covers(double x, double z, double t, double margin) {
            double ws = worldSize(), fx = (x - originX(t)) / ws, fz = (z - originZ(t)) / ws;
            return fx > margin && fx < 1.0 - margin && fz > margin && fz < 1.0 - margin;
        }
    }

    /** The newest grid of one page, the one it replaces, and how far the blend has gone. */
    private static final class Page {
        Grid grid, previous;
        /** Ticks since {@link #grid} arrived. */
        int age;
        /** Its storms: block x and z at {@link #stormTime}, and the core's radius (m). */
        double[][] storms = new double[0][];
        double stormTime;
    }

    private final Page near = new Page(), far = new Page();
    /** Cells per side of both pages' grids (the textures' height). */
    private int size;
    /** The textures' contents (RGBA per texel, rows along z), and whether they changed since the last upload. */
    private float[] texels = new float[0], layers = new float[0];
    private boolean dirty;
    /** Height of the cloud base and of the tropopause above sea level (m), set by the bridge each tick. */
    private float baseMetres = 1200f, tropoMetres = 11000f;

    private final Random random = new Random();
    /** The flash now: where (blocks), when it began (ticks), and its strokes (offset in ticks and strength). */
    private double flashX, flashY, flashZ;
    private long flashStart = Long.MIN_VALUE / 2;
    private final float[] strokeAt = new float[4], strokeAmp = new float[4];
    private int strokes;

    boolean present() {
        return near.grid != null;
    }

    boolean farPresent() {
        return far.grid != null && far.grid.size == size;
    }

    void clear() {
        near.grid = near.previous = null;
        far.grid = far.previous = null;
        size = 0;
        texels = new float[0];
        layers = new float[0];
        dirty = false;
        strokes = 0;
        skyX = Double.NaN;
    }

    void receive(WeatherGridPayload payload) {
        Grid g = new Grid(payload);
        Page page = g.page == WeatherGridPayload.FAR ? far : near;
        if (g.size != size) {
            // a new size (the first grid): start both pages afresh
            near.grid = near.previous = null;
            far.grid = far.previous = null;
            size = g.size;
            texels = new float[2 * size * size * 4];
            layers = new float[6 * size * size * 4];
        }
        // the old grid fades out only if one is already on screen at the same cell size
        page.previous = page.grid != null && page.grid.cell == g.cell ? page.grid : null;
        page.grid = g;
        page.age = 0;
        rebuild(page, 0);
    }

    int size() {
        return size;
    }

    float worldSize() {
        return near.grid == null ? 0f : near.grid.worldSize();
    }

    float originX(double t) {
        return near.grid == null ? 0f : (float) near.grid.originX(t);
    }

    float originZ(double t) {
        return near.grid == null ? 0f : (float) near.grid.originZ(t);
    }

    float farWorldSize() {
        return farPresent() ? far.grid.worldSize() : 0f;
    }

    float farOriginX(double t) {
        return far.grid == null ? 0f : (float) far.grid.originX(t);
    }

    float farOriginZ(double t) {
        return far.grid == null ? 0f : (float) far.grid.originZ(t);
    }

    /**
     * Whether block (x, z) lies inside the near grid at time t (ticks), at least {@code margin} of
     * its width from every edge. The server centres each grid on the player; one the player has
     * left (a teleport, until the next grid comes) would only smear its edge across the sky.
     */
    boolean covers(double x, double z, double t, double margin) {
        Grid g = near.grid;
        return g != null && g.covers(x, z, t, margin);
    }

    /** The same for the far grid. */
    boolean farCovers(double x, double z, double t, double margin) {
        Grid g = far.grid;
        return g != null && g.covers(x, z, t, margin);
    }

    float metresPerBlock() {
        Grid g = near.grid != null ? near.grid : far.grid;
        return g == null ? Float.NaN : g.metresPerBlock;
    }

    /** How fast the weather moves (blocks per tick, x and z). */
    float[] drift() {
        Grid g = near.grid != null ? near.grid : far.grid;
        return g == null ? new float[2] : new float[]{g.driftX, g.driftZ};
    }

    int seaLevel() {
        Grid g = near.grid != null ? near.grid : far.grid;
        return g == null ? Integer.MIN_VALUE : g.seaLevel;
    }

    /** How far apart (metres) and how many each way the places are at which {@link #anotherSky} looks at the clouds. */
    private static final double SKY_STEP_M = 4000;
    private static final int SKY_N = 5;
    /** So much may the cover of one of the three layers change at once, on average over the sky; more is another sky. */
    private static final float SKY_CHANGE = 0.2f;
    private final float[] skyWas = new float[3 * SKY_N * SKY_N];
    private double skyX = Double.NaN, skyZ;

    /**
     * Whether the texels show another sky over block (x, z) than at the last call: the low, middle or high cover some 10 km
     * round has changed by much at once (the first grid of a new place, weather changed by command). The weather's own
     * changes are mixed in over a while (see {@link #rebuild}) and are none.
     */
    boolean anotherSky(double x, double z, double t) {
        boolean known = !Double.isNaN(skyX) && Math.abs(x - skyX) + Math.abs(z - skyZ) < 2000, other = !known;
        if (known) {
            float[] now = new float[skyWas.length];
            skyCover(skyX, skyZ, t, now);
            float[] sum = new float[3];
            for (int k = 0; k < now.length; k++) sum[k % 3] += Math.abs(now[k] - skyWas[k]);
            for (float s : sum) other |= s > SKY_CHANGE * SKY_N * SKY_N;
        }
        skyX = x;
        skyZ = z;
        skyCover(x, z, t, skyWas);
        return other;
    }

    /** The low, middle and high cover at the places round block (x, z), from the texels as the shaders read them. */
    private void skyCover(double x, double z, double t, float[] out) {
        Grid g = near.grid;
        int n = size;
        if (g == null || g.size != n || texels.length < 8 * n * n || layers.length < 24 * n * n) {
            java.util.Arrays.fill(out, 0f);
            return;
        }
        double step = SKY_STEP_M / Math.max(g.metresPerBlock, 0.1f), ox = g.originX(t), oz = g.originZ(t);
        for (int k = 0; k < SKY_N * SKY_N; k++) {
            int i = (int) Math.floor((x + (k % SKY_N - SKY_N / 2) * step - ox) / g.cell), j = (int) Math.floor((z + (k / SKY_N - SKY_N / 2) * step - oz) / g.cell);
            i = Math.max(0, Math.min(n - 1, i));
            j = Math.max(0, Math.min(n - 1, j));
            out[3 * k] = texels[(j * 2 * n + i) * 4];
            out[3 * k + 1] = layers[(j * 6 * n + i) * 4 + 1];
            out[3 * k + 2] = layers[(j * 6 * n + i) * 4 + 2];
        }
    }

    /** R and G of the near grid's texture at block (x, z) at time t (ticks), 0 outside. */
    float[] here(double x, double z, double t) {
        float[] out = new float[2];
        Grid g = near.grid;
        int n = size;
        if (g == null || texels.length < 2 * n * n * 4) return out;
        double fx = (x - g.originX(t)) / g.cell - 0.5, fz = (z - g.originZ(t)) / g.cell - 0.5;
        int i0 = (int) Math.floor(fx), j0 = (int) Math.floor(fz);
        float ax = (float) (fx - i0), az = (float) (fz - j0);
        int i1 = Math.min(n - 1, Math.max(0, i0 + 1)), j1 = Math.min(n - 1, Math.max(0, j0 + 1));
        i0 = Math.min(n - 1, Math.max(0, i0));
        j0 = Math.min(n - 1, Math.max(0, j0));
        int w = 2 * n;
        for (int c = 0; c < 2; c++) {
            float a = texels[(j0 * w + i0) * 4 + c], b = texels[(j0 * w + i1) * 4 + c];
            float d = texels[(j1 * w + i0) * 4 + c], e = texels[(j1 * w + i1) * 4 + c];
            float top = a + (b - a) * ax, bottom = d + (e - d) * ax;
            out[c] = top + (bottom - top) * az;
        }
        return out;
    }

    /**
     * How closed the sky is over the land around (x, z), 0..1: the share of it, out to some 30 km, that lies under low
     * cloud without gaps or under a sheet of middle cloud. So much of the air down here gets no sunlight.
     */
    float closed(double x, double z, double t) {
        Grid g = near.grid;
        int n = size;
        if (g == null || texels.length < 2 * n * n * 4 || layers.length < 6 * n * n * 4) return 0f;
        double step = 9000.0 / g.metresPerBlock;
        float sum = 0f;
        for (int b = -3; b <= 3; b++) {
            for (int a = -3; a <= 3; a++) {
                int i = Math.min(n - 1, Math.max(0, (int) Math.floor((x + a * step - g.originX(t)) / g.cell)));
                int j = Math.min(n - 1, Math.max(0, (int) Math.floor((z + b * step - g.originZ(t)) / g.cell)));
                float low = texels[(j * 2 * n + i) * 4], mid = layers[(j * 6 * n + i) * 4 + 1];
                sum += Math.max(CloudFields.smoothstep(0.52f, 0.72f, low), CloudFields.smoothstep(0.6f, 0.92f, mid));
            }
        }
        return sum / 49f;
    }

    float[] texels() {
        return texels;
    }

    /** The cloud layers' texels: {@code 6 * size} wide, {@code size} high (see the class comment). */
    float[] layers() {
        return layers;
    }

    /** Whether the texels changed since this was last asked. */
    boolean takeDirty() {
        boolean d = dirty;
        dirty = false;
        return d;
    }

    /** The heights the G channel spans; when they move the channel is recomputed. */
    void setHeights(float base, float tropo) {
        if (Math.abs(base - baseMetres) < 25f && Math.abs(tropo - tropoMetres) < 100f) return;
        baseMetres = base;
        tropoMetres = tropo;
        for (Page p : new Page[]{near, far}) {
            if (p.grid != null) rebuild(p, Math.min(1f, p.age / (float) BLEND_TICKS));
        }
    }

    /** Whether the grid makes its own random flashes (only while the server sends no lightning: an older server). */
    private boolean randomFlashes = true;

    void setRandomFlashes(boolean on) {
        randomFlashes = on;
        if (!on) flashStart = Long.MIN_VALUE / 2;
    }

    /** Once a tick: blends towards the newest grids and makes lightning. */
    void tick(long gameTime) {
        if (near.grid == null && far.grid == null) return;
        for (Page p : new Page[]{near, far}) {
            if (p.previous == null || p.grid == null) continue;
            p.age++;
            float w = Math.min(1f, p.age / (float) BLEND_TICKS);
            rebuild(p, w);
            if (w >= 1f) p.previous = null;
        }
        lightning(gameTime);
    }

    /**
     * Fills a page's texels from its newest grid, mixed with the previous one (carried to where
     * its weather is now) by {@code 1 - w}.
     */
    private void rebuild(Page page, float w) {
        Grid g = page.grid;
        int n = g.size;
        if (n != size) return;
        int p = page == far ? 1 : 0;
        double t = g.time + page.age;
        double ox = g.originX(t), oz = g.originZ(t);
        Grid prev = page.previous;
        float[] ga = anvils(g), pa = prev != null && w < 1f ? anvils(prev) : null;
        float[] px = new float[FIELDS];
        float[] v = new float[FIELDS];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int k = j * n + i;
                v[0] = g.cloud[k];
                v[1] = g.rain[k];
                v[2] = g.thunder[k];
                v[3] = g.celsius[k];
                v[4] = g.form[k];
                v[5] = g.mid[k];
                v[6] = g.high[k];
                v[7] = g.lens[k];
                v[8] = ga[k];
                v[9] = g.streets[k];
                v[10] = g.open[k];
                v[11] = g.waves[k];
                v[12] = g.windU[k];
                v[13] = g.windV[k];
                if (pa != null) {
                    double x = ox + (i + 0.5) * g.cell, z = oz + (j + 0.5) * g.cell;
                    if (sample(prev, pa, x, z, t, px)) {
                        for (int f = 0; f < FIELDS; f++) v[f] = px[f] + (v[f] - px[f]) * w;
                    }
                }
                float c = v[0], r = v[1], th = v[2], fo = v[4];
                int o = (j * 2 * n + p * n + i) * 4;
                texels[o] = density(c, r, th);
                texels[o + 1] = tops(c, r, th, fo);
                texels[o + 2] = Math.min(1f, Math.max(r, 0.85f * th) * (c > 0.05f ? 1f : 0f));
                texels[o + 3] = clamp01((v[3] + 40f) / 80f);
                int row = j * 6 * n, base = p * 3 * n;
                int b0 = (row + base + i) * 4, b1 = (row + base + n + i) * 4, b2 = (row + base + 2 * n + i) * 4;
                layers[b0] = fo;
                layers[b0 + 1] = v[5];
                layers[b0 + 2] = v[6];
                layers[b0 + 3] = v[7];
                layers[b1] = v[8];
                layers[b1 + 1] = v[9];
                layers[b1 + 2] = v[10];
                layers[b1 + 3] = v[11];
                layers[b2] = clamp01(0.5f + v[12] / 80f);
                layers[b2 + 1] = clamp01(0.5f + v[13] / 80f);
            }
        }
        float[] top = new float[n * n], cover = new float[n * n];
        for (int k = 0; k < n * n; k++) {
            int o = ((k / n) * 2 * n + p * n + k % n) * 4;
            cover[k] = texels[o];
            top[k] = texels[o + 1];
        }
        java.util.List<CloudFields.Storm> found = CloudFields.storms(top, cover, n, g.cell * g.metresPerBlock);
        page.storms = new double[found.size()][];
        for (int k = 0; k < page.storms.length; k++) {
            CloudFields.Storm s = found.get(k);
            page.storms[k] = new double[]{ox + s.x() / g.metresPerBlock, oz + s.z() / g.metresPerBlock, s.radius()};
        }
        page.stormTime = t;
        pointToStorms();
        dirty = true;
    }

    /**
     * Writes the way to the nearest storm in every cell of both pages (block 2, B and A: {@link CloudFields#toStorms}). Both
     * point to the same storms: the near page's inside the near grid, the far page's beyond it.
     */
    private void pointToStorms() {
        Grid ng = near.grid, fg = farPresent() ? far.grid : null;
        for (Page page : new Page[]{near, far}) {
            Grid g = page == far ? fg : ng;
            if (g == null || g.size != size) continue;
            int n = size, first = (page == far ? 3 * n : 0) + 2 * n;
            double t = g.time + page.age, ox = g.originX(t), oz = g.originZ(t);
            float m = g.metresPerBlock;
            java.util.List<CloudFields.Storm> all = new java.util.ArrayList<>();
            for (Page q : new Page[]{near, far}) {
                Grid h = q == far ? fg : ng;
                if (h == null) continue;
                for (double[] s : q.storms) {
                    double x = s[0], z = s[1];
                    boolean inner = ng != null && ng.covers(x, z, q.stormTime, 0.06);
                    if (q == near ? !inner && fg != null : inner && ng != null) continue;
                    float lx = (float) ((x - ox) * m), lz = (float) ((z - oz) * m);
                    boolean twice = false;
                    for (CloudFields.Storm o : all) twice |= Math.hypot(o.x() - lx, o.z() - lz) < 0.7 * CloudFields.STORM_APART_M;
                    if (!twice) all.add(new CloudFields.Storm(lx, lz, (float) s[2]));
                }
            }
            CloudFields.toStorms(all, n, g.cell * m, layers, first * 4 + 2, 6 * n * 4);
        }
    }

    /** The anvils of a grid's storms, blown downwind by the wind aloft (the high cloud layer's; the grid's drift until known). */
    private float[] anvils(Grid g) {
        if (g.anvil != null && g.anvilBase == baseMetres && g.anvilTropo == tropoMetres) return g.anvil;
        int n = g.size;
        float[] tops = new float[n * n], cover = new float[n * n];
        for (int k = 0; k < n * n; k++) {
            tops[k] = tops(g.cloud[k], g.rain[k], g.thunder[k], g.form[k]);
            cover[k] = density(g.cloud[k], g.rain[k], g.thunder[k]);
        }
        float[] out = new float[n * n];
        float wu = ClientWeather.cloudWind(ClientWeather.CLOUD_HIGH, 0), wv = ClientWeather.cloudWind(ClientWeather.CLOUD_HIGH, 1);
        boolean known = wu * wu + wv * wv > 1e-4f;   // only the direction is read
        CloudFields.anvils(tops, cover, n, known ? wu : g.driftX, known ? wv : g.driftZ, g.cell * g.metresPerBlock, out);
        g.anvil = out;
        g.anvilBase = baseMetres;
        g.anvilTropo = tropoMetres;
        return out;
    }

    /** R: how thick the cloud is, storms the thickest. */
    static float density(float cloud, float rain, float thunder) {
        return clamp01(cloud * (0.75f + 0.25f * rain) + 0.35f * thunder);
    }

    /**
     * G: how high the cloud reaches, as a fraction of the way from the base to the tropopause.
     * Fair-weather cumulus stay shallow and heaps grow taller with more cover and showers;
     * layers (stratocumulus, stratus) stay thin; rain clouds (nimbostratus) reach a few
     * kilometres; thunderstorms tower to the tropopause and spread into anvils.
     */
    float tops(float cloud, float rain, float thunder, float form) {
        if (cloud < 0.02f) return 0f;
        float span = Math.max(500f, tropoMetres - baseMetres);
        float heaped = 350f + 1800f * cloud + 4500f * rain * cloud;
        float layered = 300f + 500f * cloud + 3200f * rain * cloud;
        float depth = heaped + (layered - heaped) * smoothstep(0.3f, 0.85f, form);
        float storm = smoothstep(0.12f, 0.55f, thunder);
        depth += (span - depth) * storm;
        return clamp01(depth / span);
    }

    /** Bilinear sample of a grid's raw fields (and its anvils) at block (x, z) at time t; false outside it. */
    private static boolean sample(Grid g, float[] anvil, double x, double z, double t, float[] out) {
        double fx = (x - g.originX(t)) / g.cell - 0.5, fz = (z - g.originZ(t)) / g.cell - 0.5;
        if (fx < -0.5 || fz < -0.5 || fx > g.size - 0.5 || fz > g.size - 0.5) return false;
        int i0 = (int) Math.floor(fx), j0 = (int) Math.floor(fz);
        float ax = (float) (fx - i0), az = (float) (fz - j0);
        int n = g.size;
        int i1 = Math.min(n - 1, Math.max(0, i0 + 1)), j1 = Math.min(n - 1, Math.max(0, j0 + 1));
        i0 = Math.min(n - 1, Math.max(0, i0));
        j0 = Math.min(n - 1, Math.max(0, j0));
        int a = j0 * n + i0, b = j0 * n + i1, c = j1 * n + i0, d = j1 * n + i1;
        out[0] = bilerp(g.cloud, a, b, c, d, ax, az);
        out[1] = bilerp(g.rain, a, b, c, d, ax, az);
        out[2] = bilerp(g.thunder, a, b, c, d, ax, az);
        out[3] = bilerp(g.celsius, a, b, c, d, ax, az);
        out[4] = bilerp(g.form, a, b, c, d, ax, az);
        out[5] = bilerp(g.mid, a, b, c, d, ax, az);
        out[6] = bilerp(g.high, a, b, c, d, ax, az);
        out[7] = bilerp(g.lens, a, b, c, d, ax, az);
        out[8] = bilerp(anvil, a, b, c, d, ax, az);
        out[9] = bilerp(g.streets, a, b, c, d, ax, az);
        out[10] = bilerp(g.open, a, b, c, d, ax, az);
        out[11] = bilerp(g.waves, a, b, c, d, ax, az);
        out[12] = bilerp(g.windU, a, b, c, d, ax, az);
        out[13] = bilerp(g.windV, a, b, c, d, ax, az);
        return true;
    }

    private static float bilerp(float[] f, int a, int b, int c, int d, float ax, float az) {
        float top = f[a] + (f[b] - f[a]) * ax, bottom = f[c] + (f[d] - f[c]) * ax;
        return top + (bottom - top) * az;
    }

    // --- lightning ------------------------------------------------------------------------------

    /** Lightning in the thunderstorms of the grid: now and then a flash in a cell, weighted by thunder² and area. */
    private void lightning(long gameTime) {
        if (!randomFlashes) return;
        if (gameTime - flashStart < 14) return;   // one flash at a time
        Grid g = near.grid;
        if (g == null) return;
        float total = 0f;
        for (float th : g.thunder) if (th > 0.25f) total += th * th;
        // flashes per tick: about 2e-4 per km² of thunderstorm (a few a minute from one storm cell)
        float cellKm = g.cell * g.metresPerBlock / 1000f;
        if (total <= 0f || random.nextFloat() >= Math.min(0.35f, total * cellKm * cellKm * 2e-4f)) return;
        float pick = random.nextFloat() * total;
        int k = 0;
        for (; k < g.thunder.length; k++) {
            float th = g.thunder[k];
            if (th > 0.25f && (pick -= th * th) <= 0f) break;
        }
        if (k >= g.thunder.length) return;
        int i = k % g.size, j = k / g.size;
        double t = gameTime;
        double x = g.originX(t) + (i + random.nextDouble()) * g.cell;
        double z = g.originZ(t) + (j + random.nextDouble()) * g.cell;
        float top = baseMetres + (tropoMetres - baseMetres) * tops(g.cloud[k], g.rain[k], g.thunder[k], g.form[k]);
        float y = baseMetres + (top - baseMetres) * (0.25f + 0.45f * random.nextFloat());
        flash(x, g.seaLevel + y / g.metresPerBlock, z, gameTime);
    }

    /** A flash at (x, y, z) in blocks: one to four strokes over about half a second. */
    void flash(double x, double y, double z, long gameTime) {
        flashX = x;
        flashY = y;
        flashZ = z;
        flashStart = gameTime;
        strokes = 1 + random.nextInt(4);
        float at = 0f;
        for (int s = 0; s < strokes; s++) {
            strokeAt[s] = at;
            strokeAmp[s] = s == 0 ? 1f : 0.45f + 0.5f * random.nextFloat();
            at += 1.5f + 3f * random.nextFloat();
        }
    }

    /** How bright the flash is at {@code t} (ticks, fractional), 0..1. */
    float flashIntensity(double t) {
        double since = t - flashStart;
        if (since < 0 || since > 20) return 0f;
        float v = 0f;
        for (int s = 0; s < strokes; s++) {
            double d = since - strokeAt[s];
            if (d >= 0) v = Math.max(v, strokeAmp[s] * (float) Math.exp(-d / 1.2));
        }
        return clamp01(v);
    }

    double flashX() {
        return flashX;
    }

    double flashY() {
        return flashY;
    }

    double flashZ() {
        return flashZ;
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float smoothstep(float a, float b, float x) {
        float t = clamp01((x - a) / (b - a));
        return t * t * (3f - 2f * t);
    }
}
