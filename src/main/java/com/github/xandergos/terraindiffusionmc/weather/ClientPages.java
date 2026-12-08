package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.FieldCodec;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldIds;
import com.github.xandergos.terraindiffusionmc.weather.core.FreeAir;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;

/**
 * The client's weather data, pure Java (no Minecraft: the harness compiles it with javac alone): the column of
 * {@code weather2} and the cloud layers' winds from it ({@link Column}), the per-layer cloud drift ({@link Drift}), and the
 * decoded pages of {@code weather_grid5} as a client-side {@code RegionalView} and {@code MicroField}.
 */
public final class ClientPages {
    private ClientPages() {}

    /** Cloud layers (the same values as ClientWeather.CLOUD_*). */
    public static final int LAYER_LOW = 0, LAYER_MID = 1, LAYER_HIGH = 2, LAYER_VANILLA = 3, LAYER_CB = 4, LAYERS = 5;

    /**
     * The values of {@code weather2}: a float array indexed by these constants (Air, the AirDetail subset, then the column
     * of the regional view at the player). Block-y values are floats, NaN for none.
     */
    public static final class Column {
        private Column() {}

        // Air
        public static final int TEMP = 0, RH = 1, WIND_U = 2, WIND_V = 3, GUST_I = 4, CLOUD = 5, LOW = 6, PRECIP = 7,
                PTYPE = 8, SUN_ALT = 9, BEAM = 10, DIFFUSE = 11, YEAR_PHASE = 12;
        // AirDetail subset
        public static final int DEW = 13, WET_BULB = 14, FREE_U = 15, FREE_V = 16, LOWCLOUD_U = 17, LOWCLOUD_V = 18,
                CLOUD_BASE_Y = 19, CLOUD_TOP_Y = 20, FREEZING_Y = 21, FOG = 22, VISIBILITY = 23, SNOW_DEPTH = 24,
                THUNDER = 25, ACCUM = 26, MID = 27, HIGH = 28, GUST_PEAK = 29;
        // the column (RegionalSample at the player)
        public static final int THETA850 = 30, GAMMA_THETA = 31, Z_TROP = 32, INV_BASE = 33, INV_DTHETA = 34, RH_FREE = 35,
                U850 = 36, V850 = 37, U500 = 38, V500 = 39, U250 = 40, V250 = 41, Z_JET = 42, BL_DEPTH = 43, CELL_T2 = 44,
                CELL_GROUND = 45, U10 = 46, V10 = 47, U_BL = 48, V_BL = 49, CLOUD_BASE_M = 50, SEA_FRACTION = 51,
                PHI_EFF = 52, PRESSURE = 53, BELOW_GROUND = 54, SNOW_FRACTION = 55, POOL_DK = 56, MICRO_DK = 57;
        /** The temperature of the room the player is in (degC; NaN outdoors or from a server without it). */
        public static final int INDOOR = 58;
        /**
         * Wind hazards (#74): blowing snow 0..1 and soil wetness 0..1 at the player (AirDetail), the head protection of
         * the eyes 0..1 (the clothing table's {@code eyes}), the server's movement scale for the player's own wind
         * movement (config strength × gamerule; 0 off, NaN from an older server = off) and 1 when the server's mobs
         * drift in storms, and the server's scale for elytra drift (0 off; NaN from an older server = off).
         */
        public static final int BLOWING_SNOW = 59, SOIL_WET = 60, EYE_GUARD = 61, MOVE_SCALE = 62, MOB_DRIFT = 63,
                ELYTRA = 64;
        public static final int COUNT = 65;

        /** COUNT NaNs. */
        public static float[] blank() {
            float[] v = new float[COUNT];
            java.util.Arrays.fill(v, Float.NaN);
            return v;
        }

        /** A block y as a float, NaN for Integer.MIN_VALUE ("none"). */
        public static float y(int blockY) {
            return blockY == Integer.MIN_VALUE ? Float.NaN : blockY;
        }

        /** The block y of a float written by {@link #y(int)}. */
        public static int y(float f) {
            return Float.isNaN(f) ? Integer.MIN_VALUE : Math.round(f);
        }

        /** V10 / V850 over land and the backing of V10 against V850 (the B0 stub view's rule, Stubs.regional). */
        public static final double LEGACY_V10_RATIO = 0.55, LEGACY_BACKING_RAD = Math.toRadians(30);
        /** V500 / V850 and V250 / V850 of a legacy column (the stub driver's seasonal shear about its mean). */
        public static final float LEGACY_500 = 2.0f, LEGACY_250 = 3.2f;

        /**
         * The column without a regional view (legacy physics behind the B0 stub view), the same rule on both sides: the
         * free-air wind is the regional surface wind un-backed by 30° and divided by 0.55 (the inverse of the stub view's
         * V10), the BL wind 0.8 of it, 500 and 250 hPa the same direction at 2.0 and 3.2 times; z_jet at φ 45°; BL 800 m;
         * the cloud base is the LCL over the ground, 300-3500 m.
         *
         * @param u10     regional surface wind towards +x, m/s
         * @param v10     towards +z
         * @param groundM ground a.s.l., m
         * @param tC      near-ground temperature, °C
         * @param tdC     near-ground dew point, °C (NaN: cloud base 1000 m above the ground)
         */
        public static void legacy(float[] v, float u10, float v10, float groundM, float tC, float tdC) {
            double c = Math.cos(LEGACY_BACKING_RAD), s = Math.sin(LEGACY_BACKING_RAD);
            float u850 = (float) ((u10 * c - v10 * s) / LEGACY_V10_RATIO);
            float v850 = (float) ((u10 * s + v10 * c) / LEGACY_V10_RATIO);
            v[U850] = u850;
            v[V850] = v850;
            v[U500] = LEGACY_500 * u850;
            v[V500] = LEGACY_500 * v850;
            v[U250] = LEGACY_250 * u850;
            v[V250] = LEGACY_250 * v850;
            v[U_BL] = 0.8f * u850;
            v[V_BL] = 0.8f * v850;
            v[U10] = u10;
            v[V10] = v10;
            v[Z_TROP] = (float) FreeAir.zTrop(45.0);
            v[Z_JET] = (float) FreeAir.zJet(45.0);
            v[PHI_EFF] = 45f;
            v[BL_DEPTH] = 800f;
            v[CELL_GROUND] = groundM;
            v[SEA_FRACTION] = 0f;
            double lcl = Float.isNaN(tdC) || Float.isNaN(tC) ? 1000.0 : Thermo.lclHeight(tC, tdC);
            v[CLOUD_BASE_M] = (float) (groundM + Math.max(300.0, Math.min(3500.0, lcl)));
        }

        /** Height of the vanilla cloud layer, block y (the 26.2 default). */
        public static final double VANILLA_CLOUD_Y = 192.33;

        /**
         * The wind that moves cloud layer {@code layer} (§3.4), m/s, from a column {@code v}:
         * LOW = the wind 300 m above the cloud base: the BL wind blended into the free-air profile from 300 m below to
         * 1200 m above the BL top (over land the wind stays sub-geostrophic up to 1.5-2 km, the top of the Ekman layer;
         * Stull 1988), so
         * low clouds move at 1.2-1.8·V10 veered 15-35° over land (W3); MID = V(4000 m); HIGH = V(z_jet − 1000 m); CB = ½(V850 + V500);
         * VANILLA = the LOW rule at the vanilla cloud height. Zero when the column is unknown.
         */
        public static void layerWind(float[] v, int layer, double mpb, int seaLevel, float[] outUV) {
            if (v == null || Float.isNaN(v[U850]) || Float.isNaN(v[V850])) {
                outUV[0] = outUV[1] = 0f;
                return;
            }
            float u500 = nz(v[U500], v[U850]), v500 = nz(v[V500], v[V850]);
            float u250 = nz(v[U250], u500), v250 = nz(v[V250], v500);
            double ground = nz(v[CELL_GROUND], 0f);
            double zJet = Float.isNaN(v[Z_JET]) ? FreeAir.zJet(45.0) : v[Z_JET];
            switch (layer) {
                case LAYER_MID -> FreeAir.wind(v[U850], v[V850], u500, v500, u250, v250, zJet,
                        Math.max(4000.0, ground + 2000.0), outUV);
                case LAYER_HIGH -> FreeAir.wind(v[U850], v[V850], u500, v500, u250, v250, zJet,
                        Math.max(zJet - 1000.0, ground + 4000.0), outUV);
                case LAYER_CB -> {
                    outUV[0] = 0.5f * (v[U850] + u500);
                    outUV[1] = 0.5f * (v[V850] + v500);
                }
                default -> {
                    double z;
                    if (layer == LAYER_VANILLA) {
                        z = Math.max(ground + 500.0, (VANILLA_CLOUD_Y - seaLevel) * mpb);
                    } else {
                        double base = Float.isNaN(v[CLOUD_BASE_M]) ? ground + 1000.0 : v[CLOUD_BASE_M];
                        z = Math.max(base, ground + 300.0) + 300.0;
                    }
                    FreeAir.wind(v[U850], v[V850], u500, v500, u250, v250, zJet, z, outUV);
                    float ub = nz(v[U_BL], 0.8f * v[U850]), vb = nz(v[V_BL], 0.8f * v[V850]);
                    double top = ground + nz(v[BL_DEPTH], 800f);
                    double w = smoothstep(top - 300.0, top + 1200.0, z);
                    outUV[0] = (float) (ub + w * (outUV[0] - ub));
                    outUV[1] = (float) (vb + w * (outUV[1] - vb));
                    marine(v, outUV);
                }
            }
        }
    }

    /** Veer (rad) and speed ratio of the low clouds against V10 over open sea (marine boundary layer: 10-15°, 1.2-1.4×). */
    public static final double MARINE_VEER_RAD = Math.toRadians(12.0), MARINE_RATIO = 1.3;

    /**
     * Over the sea (the column's sea fraction) the low-cloud wind turns less from V10 and is less strong than over land
     * (§3.4: 10-20° over sea): the angle and speed ratio against V10 are capped at the marine values in proportion to the
     * sea fraction. No change without a sea fraction or a surface wind (the legacy column has neither over sea).
     */
    static void marine(float[] v, float[] outUV) {
        float sea = v[Column.SEA_FRACTION];
        float u10 = v[Column.U10], v10 = v[Column.V10];
        if (!(sea > 0f) || Float.isNaN(u10) || Float.isNaN(v10)) return;
        double s10 = Math.hypot(u10, v10), so = Math.hypot(outUV[0], outUV[1]);
        if (s10 < 0.5 || so < 1e-6) return;
        double f = Math.min(1.0, sea);
        double ang = Math.atan2(u10 * outUV[1] - v10 * outUV[0], u10 * outUV[0] + v10 * outUV[1]);   // from V10 to the layer wind
        double ratio = so / s10;
        double angM = Math.signum(ang) * Math.min(Math.abs(ang), MARINE_VEER_RAD), ratioM = Math.min(ratio, MARINE_RATIO);
        double a2 = ang + f * (angM - ang), r2 = ratio + f * (ratioM - ratio);
        double c = Math.cos(a2), sn = Math.sin(a2);
        outUV[0] = (float) (r2 * (u10 * c - v10 * sn));
        outUV[1] = (float) (r2 * (u10 * sn + v10 * c));
    }

    /**
     * The cloud layers' drift (§3.4): per layer how far its clouds have moved with its wind (blocks, x and z) and last
     * tick's value. Each tick a layer moves V/(20·mpb) blocks (V its wind, m/s): 10 m/s gives 12 km of world per game
     * day at every scale. A new layer wind is reached linearly over {@link #RAMP_TICKS} ticks, so a veer never jumps.
     * Single-threaded (the client thread); readers on the render thread may see a value one tick old.
     */
    public static final class Drift {
        public static final int RAMP_TICKS = 100;
        private final double[] offX = new double[LAYERS], offZ = new double[LAYERS];
        private final double[] oOffX = new double[LAYERS], oOffZ = new double[LAYERS];
        private final float[] u = new float[LAYERS], v = new float[LAYERS];
        private final float[] fromU = new float[LAYERS], fromV = new float[LAYERS];
        private final float[] toU = new float[LAYERS], toV = new float[LAYERS];
        private int ramp = RAMP_TICKS;

        /** New layer winds from a column: each layer ramps from its wind now to the column's over RAMP_TICKS ticks. */
        public void target(float[] column, double mpb, int seaLevel) {
            float[] uv = new float[2];
            for (int l = 0; l < LAYERS; l++) {
                Column.layerWind(column, l, mpb, seaLevel, uv);
                target(l, uv[0], uv[1]);
            }
            ramp = 0;
        }

        /** A new wind for one layer (the ramp restarts at the next {@link #target(float[], double, int)} or tick). */
        public void target(int layer, float windU, float windV) {
            fromU[layer] = u[layer];
            fromV[layer] = v[layer];
            toU[layer] = windU;
            toV[layer] = windV;
            ramp = 0;
        }

        /** One tick: ramps the winds and, when {@code moving}, moves every layer by V/(20·mpb) blocks. */
        public void tick(double mpb, boolean moving) {
            if (ramp < RAMP_TICKS) ramp++;
            float f = ramp / (float) RAMP_TICKS;
            double perTick = 1.0 / (20.0 * mpb);
            for (int l = 0; l < LAYERS; l++) {
                oOffX[l] = offX[l];
                oOffZ[l] = offZ[l];
                u[l] = fromU[l] + (toU[l] - fromU[l]) * f;
                v[l] = fromV[l] + (toV[l] - fromV[l]) * f;
                if (moving) {
                    offX[l] += u[l] * perTick;
                    offZ[l] += v[l] * perTick;
                }
            }
        }

        /** Offset of a layer (blocks; axis 0 = x, 1 = z) between last tick and this one. */
        public double offset(int layer, float partialTick, int axis) {
            int l = layer < 0 || layer >= LAYERS ? LAYER_LOW : layer;
            return axis == 0 ? oOffX[l] + (offX[l] - oOffX[l]) * partialTick : oOffZ[l] + (offZ[l] - oOffZ[l]) * partialTick;
        }

        /** The wind moving a layer now, m/s (axis 0 = x, 1 = z). */
        public float wind(int layer, int axis) {
            int l = layer < 0 || layer >= LAYERS ? LAYER_LOW : layer;
            return axis == 0 ? u[l] : v[l];
        }

        public void reset() {
            java.util.Arrays.fill(offX, 0);
            java.util.Arrays.fill(offZ, 0);
            java.util.Arrays.fill(oOffX, 0);
            java.util.Arrays.fill(oOffZ, 0);
            java.util.Arrays.fill(u, 0f);
            java.util.Arrays.fill(v, 0f);
            java.util.Arrays.fill(fromU, 0f);
            java.util.Arrays.fill(fromV, 0f);
            java.util.Arrays.fill(toU, 0f);
            java.util.Arrays.fill(toV, 0f);
            ramp = RAMP_TICKS;
        }
    }

    /**
     * The decoded pages of {@code weather_grid5}: the latest FAR, AIR and TERRAIN page. Swapped whole on the client
     * thread (one volatile reference each; a published page is never changed), read from any thread.
     */
    public static final class Store {
        private volatile FieldCodec.Page far, air, terrain;
        private volatile long generation;

        /** Publishes a decoded page (client thread). */
        public void put(FieldCodec.Page p) {
            switch (p.kind) {
                case FieldIds.PAGE_FAR -> far = p;
                case FieldIds.PAGE_AIR -> air = p;
                case FieldIds.PAGE_TERRAIN -> terrain = p;
                default -> {
                    return;
                }
            }
            generation = Math.max(generation + 1, p.generation);
        }

        public FieldCodec.Page far() {
            return far;
        }

        public FieldCodec.Page air() {
            return air;
        }

        public FieldCodec.Page terrain() {
            return terrain;
        }

        /** Bumps with every page swapped in (at least the server's weather generation). */
        public long generation() {
            return generation;
        }

        public void clear() {
            far = air = terrain = null;
            generation = 0;
        }
    }

    // ------------------------------------------------------------------
    // Reading the pages (pure; any thread holding the page references)
    // ------------------------------------------------------------------

    /** True when block (bx, bz) lies within the page's cell centres, inset by {@code insetCells}. */
    public static boolean covers(FieldCodec.Page p, double bx, double bz, double insetCells) {
        if (p == null || p.cellBlocks <= 0) return false;
        double fx = (bx - p.originX) / p.cellBlocks - 0.5, fz = (bz - p.originZ) / p.cellBlocks - 0.5;
        return fx >= insetCells - 0.5 && fz >= insetCells - 0.5 && fx <= p.nx - 0.5 - insetCells && fz <= p.nz - 0.5 - insetCells;
    }

    /** Bilinear value of field {@code id} at block (bx, bz), clamped to the page; NaN corners fall back to the nearest. */
    public static float bilinear(FieldCodec.Page p, short id, double bx, double bz) {
        float[] f = p == null ? null : p.get(id);
        if (f == null) return Float.NaN;
        double fx = (bx - p.originX) / p.cellBlocks - 0.5, fz = (bz - p.originZ) / p.cellBlocks - 0.5;
        int i0 = (int) Math.floor(fx), j0 = (int) Math.floor(fz);
        double ax = fx - i0, az = fz - j0;
        int i1 = clampI(i0 + 1, p.nx), j1 = clampI(j0 + 1, p.nz);
        i0 = clampI(i0, p.nx);
        j0 = clampI(j0, p.nz);
        float a = f[i0 + j0 * p.nx], b = f[i1 + j0 * p.nx], c = f[i0 + j1 * p.nx], d = f[i1 + j1 * p.nx];
        if (Float.isNaN(a) || Float.isNaN(b) || Float.isNaN(c) || Float.isNaN(d)) return nearest(p, id, bx, bz);
        double top = a + ax * (b - a), bot = c + ax * (d - c);
        return (float) (top + az * (bot - top));
    }

    /** The value of the cell holding block (bx, bz) (categorical fields), clamped to the page; NaN without the field. */
    public static float nearest(FieldCodec.Page p, short id, double bx, double bz) {
        float[] f = p == null ? null : p.get(id);
        if (f == null) return Float.NaN;
        int i = clampI((int) Math.floor((bx - p.originX) / p.cellBlocks), p.nx);
        int j = clampI((int) Math.floor((bz - p.originZ) / p.cellBlocks), p.nz);
        return f[i + j * p.nx];
    }

    private static int clampI(int i, int n) {
        return i < 0 ? 0 : i >= n ? n - 1 : i;
    }

    /** Default turbulence intensity where a page has none (open land, §3.2). */
    static final float DEFAULT_GUST_I = 0.17f;

    /**
     * The open air at block (bx, by, bz) diagnosed from the pages into {@code v} (Column indices: Air and the AirDetail
     * subset); false, with {@code v} untouched, when neither the AIR nor the FAR page covers the point. A simple profile
     * until WP1's AirModel runs on the client: T2 and Td2 of the page lapse at −6.5 and −1.8 K/km above 2 m over the
     * page's ground (ZG), the 10 m wind follows a neutral log profile (z0 0.1 m) up to 300 m, the low cloud is 1 inside
     * the AIR page's fog.
     */
    public static boolean diagnose(Store s, double bx, double by, double bz, float[] v) {
        FieldCodec.Page air = s.air(), far = s.far();
        boolean fine = covers(air, bx, bz, 0.0);
        FieldCodec.Page p = fine ? air : covers(far, bx, bz, 0.0) ? far : null;
        if (p == null) return false;
        float t2 = bilinear(p, FieldIds.T2, bx, bz), td2 = bilinear(p, FieldIds.TD2, bx, bz);
        if (Float.isNaN(t2)) return false;
        double mpb = p.mpb > 0 ? p.mpb : 30.0 / 8.0;
        float zg = nz(bilinear(p, FieldIds.ZG, bx, bz), 0f);
        double groundY = p.seaLevel + zg / mpb, hAbove = Math.max(0.0, (by - groundY) * mpb);
        double zAsl = zg + hAbove, h2 = Math.max(0.0, hAbove - 2.0);
        double t = t2 - 0.0065 * h2, td = Math.min(t, nz(td2, t2 - 5f) - 0.0018 * h2);
        double pHpa = Thermo.pressure(zAsl);
        double rh = Math.max(0.0, Math.min(1.0, Thermo.esatW(td) / Thermo.esatW(t)));
        double z0 = 0.1, zw = Math.max(10.0, Math.min(300.0, hAbove));
        double prof = Math.log(zw / z0) / Math.log(10.0 / z0);
        float u10 = nz(bilinear(p, FieldIds.U10, bx, bz), 0f), v10 = nz(bilinear(p, FieldIds.V10, bx, bz), 0f);
        float gi = fine ? nz(bilinear(p, FieldIds.GUST_I, bx, bz), DEFAULT_GUST_I) : DEFAULT_GUST_I;
        float low = nz(bilinear(p, FieldIds.CLOUD_LOW, bx, bz), 0f), mid = nz(bilinear(p, FieldIds.CLOUD_MID, bx, bz), 0f),
                high = nz(bilinear(p, FieldIds.CLOUD_HIGH, bx, bz), 0f);
        float fog = nz(bilinear(p, FieldIds.FOG, bx, bz), 0f), fogTop = fine ? bilinear(p, FieldIds.FOG_TOP, bx, bz) : Float.NaN;
        boolean inFog = fog > 0.5f && (Float.isNaN(fogTop) ? hAbove < 100.0 : zAsl <= fogTop);
        float lowAt = inFog ? 1f : low;
        float precip = Math.max(0f, nz(bilinear(p, FieldIds.PRECIP, bx, bz), 0f));
        float ptype = nz(nearest(p, FieldIds.PTYPE, bx, bz), 0f);
        // thunder and the freezing level live on the FAR page only
        float thunder = covers(far, bx, bz, 0.0) ? nz(bilinear(far, FieldIds.THUNDER, bx, bz), 0f) : 0f;
        float fzl = covers(far, bx, bz, 0.0) ? bilinear(far, FieldIds.FREEZING_LEVEL, bx, bz) : Float.NaN;
        v[Column.TEMP] = (float) t;
        v[Column.RH] = inFog ? 1f : (float) rh;
        v[Column.WIND_U] = (float) (u10 * prof);
        v[Column.WIND_V] = (float) (v10 * prof);
        v[Column.GUST_I] = gi;
        v[Column.CLOUD] = 1f - (1f - lowAt) * (1f - mid) * (1f - high);
        v[Column.LOW] = lowAt;
        v[Column.PRECIP] = precip;
        v[Column.PTYPE] = precip > 0f ? Math.round(ptype) : 0f;
        v[Column.DEW] = (float) td;
        v[Column.WET_BULB] = (float) Thermo.wetBulb(t, rh, pHpa);
        v[Column.FOG] = fog;
        v[Column.SNOW_DEPTH] = nz(bilinear(p, FieldIds.SNOW_DEPTH, bx, bz), 0f);
        v[Column.THUNDER] = thunder;
        v[Column.FREEZING_Y] = Float.isNaN(fzl) ? Float.NaN : (float) (p.seaLevel + fzl / mpb);
        v[Column.MID] = mid;
        v[Column.HIGH] = high;
        v[Column.GUST_PEAK] = 1f + 2.5f * gi;
        v[Column.PRESSURE] = (float) pHpa;
        v[Column.BELOW_GROUND] = by < groundY ? 1f : 0f;
        v[Column.CELL_GROUND] = zg;
        v[Column.ACCUM] = precip * 72f / 3600f;
        return true;
    }

    /**
     * The FAR page as a client-side {@code RegionalView} (world metres; source of the page, 4 with the stub's neutral
     * values outside it). Fields the page does not carry keep the neutral values of the stub sample.
     */
    public static final class PagesRegional implements com.github.xandergos.terraindiffusionmc.weather.core.RegionalView {
        private final Store store;

        public PagesRegional(Store store) {
            this.store = store;
        }

        public int source() {
            FieldCodec.Page p = store.far();
            return p == null ? 4 : p.source;
        }

        public long generation() {
            return store.generation();
        }

        public double weatherTime() {
            FieldCodec.Page p = store.far();
            return p == null ? 0.0 : p.weatherTime;
        }

        public boolean covers(double xM, double zM) {
            FieldCodec.Page p = store.far();
            return p != null && ClientPages.covers(p, xM / p.mpb, zM / p.mpb, 0.0);
        }

        public java.util.List<com.github.xandergos.terraindiffusionmc.weather.core.ConvCell> cells(double xM, double zM, double radiusM) {
            return java.util.List.of();
        }

        public void sample(double xM, double zM, com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample o) {
            FieldCodec.Page p = store.far();
            com.github.xandergos.terraindiffusionmc.weather.core.Stubs.REGIONAL.sample(xM, zM, o);
            if (p == null || !(p.mpb > 0f)) return;
            double bx = xM / p.mpb, bz = zM / p.mpb;
            if (!ClientPages.covers(p, bx, bz, 0.0)) return;
            o.source = p.source;
            o.generation = p.generation;
            o.groundM = nz(bilinear(p, FieldIds.ZG, bx, bz), o.groundM);
            o.t2C = nz(bilinear(p, FieldIds.T2, bx, bz), o.t2C);
            float td = bilinear(p, FieldIds.TD2, bx, bz);
            if (!Float.isNaN(td)) o.q2 = (float) Thermo.qFromE(Thermo.esatW(td), Thermo.pressure(o.groundM));
            o.u10 = nz(bilinear(p, FieldIds.U10, bx, bz), o.u10);
            o.v10 = nz(bilinear(p, FieldIds.V10, bx, bz), o.v10);
            o.u850 = nz(bilinear(p, FieldIds.U850, bx, bz), o.u850);
            o.v850 = nz(bilinear(p, FieldIds.V850, bx, bz), o.v850);
            o.u500 = nz(bilinear(p, FieldIds.U500, bx, bz), o.u500);
            o.v500 = nz(bilinear(p, FieldIds.V500, bx, bz), o.v500);
            o.u250 = nz(bilinear(p, FieldIds.U250, bx, bz), o.u250);
            o.v250 = nz(bilinear(p, FieldIds.V250, bx, bz), o.v250);
            o.cloudLow = nz(bilinear(p, FieldIds.CLOUD_LOW, bx, bz), o.cloudLow);
            o.cloudMid = nz(bilinear(p, FieldIds.CLOUD_MID, bx, bz), o.cloudMid);
            o.cloudHigh = nz(bilinear(p, FieldIds.CLOUD_HIGH, bx, bz), o.cloudHigh);
            o.capCloud = nz(bilinear(p, FieldIds.CAP, bx, bz), o.capCloud);
            o.fog = nz(bilinear(p, FieldIds.FOG, bx, bz), o.fog);
            o.precipMmH = nz(bilinear(p, FieldIds.PRECIP, bx, bz), o.precipMmH);
            o.thunder = nz(bilinear(p, FieldIds.THUNDER, bx, bz), o.thunder);
            o.freezingLevelM = nz(bilinear(p, FieldIds.FREEZING_LEVEL, bx, bz), o.freezingLevelM);
            o.form = nz(bilinear(p, FieldIds.FORM, bx, bz), o.form);
            o.streets = nz(bilinear(p, FieldIds.STREETS, bx, bz), o.streets);
            o.openCells = nz(bilinear(p, FieldIds.OPEN, bx, bz), o.openCells);
            o.waves = nz(bilinear(p, FieldIds.WAVES, bx, bz), o.waves);
            o.lens = nz(bilinear(p, FieldIds.LENS, bx, bz), o.lens);
            o.anvil = nz(bilinear(p, FieldIds.ANVIL, bx, bz), o.anvil);
            o.theta850K = nz(bilinear(p, FieldIds.THETA850, bx, bz), o.theta850K);
            o.gammaThetaKPerKm = nz(bilinear(p, FieldIds.GAMMA_THETA, bx, bz), o.gammaThetaKPerKm);
            o.blDepthM = nz(bilinear(p, FieldIds.BL_DEPTH, bx, bz), o.blDepthM);
            o.cloudBaseM = nz(bilinear(p, FieldIds.CLOUD_BASE, bx, bz), o.cloudBaseM);
            o.cloudTopM = nz(bilinear(p, FieldIds.CLOUD_TOP, bx, bz), o.cloudTopM);
            o.rhFree = nz(bilinear(p, FieldIds.RH_FREE, bx, bz), o.rhFree);
            o.frontDistKm = bilinear(p, FieldIds.FRONT, bx, bz);
        }
    }

    /**
     * The AIR and TERRAIN pages as a client-side {@code MicroField}: water kind (TERRAIN, else AIR), shelter, speed-up,
     * fog and sea fog with their tops, cumulus lines and the fine ground; the temperature and wind deltas are already in
     * the AIR page's T2/U10/V10 and read as 0 here. Neutral (source 4) outside the AIR page.
     */
    public static final class PagesMicro implements com.github.xandergos.terraindiffusionmc.weather.core.MicroField {
        private final Store store;

        public PagesMicro(Store store) {
            this.store = store;
        }

        public int source() {
            return store.air() == null ? 4 : 1;
        }

        public long generation() {
            return store.generation();
        }

        public boolean covers(double xM, double zM) {
            FieldCodec.Page p = store.air();
            return p != null && ClientPages.covers(p, xM / p.mpb, zM / p.mpb, 0.0);
        }

        public void sample(double xM, double zM, com.github.xandergos.terraindiffusionmc.weather.core.MicroSample o) {
            com.github.xandergos.terraindiffusionmc.weather.core.Stubs.neutral(o);
            FieldCodec.Page p = store.air();
            if (p == null || !(p.mpb > 0f)) return;
            double bx = xM / p.mpb, bz = zM / p.mpb;
            if (!ClientPages.covers(p, bx, bz, 0.0)) return;
            o.source = 1;
            o.generation = p.generation;
            o.groundM = bilinear(p, FieldIds.ZG, bx, bz);
            o.shelter = nz(bilinear(p, FieldIds.SHELTER, bx, bz), 1f);
            o.speedUpDS = nz(bilinear(p, FieldIds.SPEED_UP, bx, bz), 0f);
            o.fog = nz(bilinear(p, FieldIds.FOG, bx, bz), 0f);
            o.fogTopM = bilinear(p, FieldIds.FOG_TOP, bx, bz);
            o.seaFog = nz(bilinear(p, FieldIds.SEA_FOG, bx, bz), 0f);
            o.seaFogTopM = bilinear(p, FieldIds.SEA_FOG_TOP, bx, bz);
            o.cumulusLine = nz(bilinear(p, FieldIds.CU_LINE, bx, bz), 0f);
            o.waterKind = waterKind((int) Math.floor(bx), (int) Math.floor(bz));
        }

        public byte waterKind(int bx, int bz) {
            FieldCodec.Page t = store.terrain();
            if (t != null && ClientPages.covers(t, bx, bz, 0.0)) return (byte) nz(nearest(t, FieldIds.WATER_KIND, bx, bz), 0f);
            FieldCodec.Page a = store.air();
            if (a != null && ClientPages.covers(a, bx, bz, 0.0)) return (byte) nz(nearest(a, FieldIds.WATER_KIND, bx, bz), 0f);
            return 0;
        }
    }

    /** Column indices the point diagnosis fills (and that blend with weather2 near the player). */
    static final int[] DIAGNOSED = {Column.TEMP, Column.RH, Column.WIND_U, Column.WIND_V, Column.GUST_I, Column.CLOUD,
            Column.LOW, Column.PRECIP, Column.DEW, Column.WET_BULB, Column.FOG, Column.SNOW_DEPTH, Column.THUNDER,
            Column.MID, Column.HIGH, Column.GUST_PEAK, Column.PRESSURE, Column.ACCUM};

    /**
     * Near the player the server's weather2 values, blended to the page diagnosis over 8-24 blocks (§9.2): {@code out} =
     * weather2 {@code w2} (may be null) and the diagnosis {@code diag} (null when no page covers) by the distance.
     * Categorical values (precipitation type, below ground) switch at the half-way point. False when neither exists.
     */
    public static boolean blend(float[] w2, float[] diag, double distBlocks, float[] out) {
        if (w2 == null && diag == null) return false;
        if (diag == null) {
            System.arraycopy(w2, 0, out, 0, Column.COUNT);
            return true;
        }
        if (w2 == null) {
            System.arraycopy(diag, 0, out, 0, Column.COUNT);
            return true;
        }
        double w = smoothstep(8.0, 24.0, distBlocks);
        System.arraycopy(w2, 0, out, 0, Column.COUNT);
        for (int i : DIAGNOSED) {
            float a = w2[i], b = diag[i];
            out[i] = Float.isNaN(a) ? b : Float.isNaN(b) ? a : (float) (a + w * (b - a));
        }
        if (w >= 0.5) {
            out[Column.PTYPE] = diag[Column.PTYPE];
            out[Column.BELOW_GROUND] = diag[Column.BELOW_GROUND];
            out[Column.FREEZING_Y] = Float.isNaN(diag[Column.FREEZING_Y]) ? w2[Column.FREEZING_Y] : diag[Column.FREEZING_Y];
        }
        return true;
    }

    /**
     * Fetch-limited wind sea (CEM: g·Hm0/U² = 0.0016·(gF/U²)^½, g·Tp/U = 0.2857·(gF/U²)^⅓, capped at full development):
     * out2 = {Hs m, Tp s}.
     */
    public static void windSea(double u, double fetchM, double[] out2) {
        if (u < 0.5 || fetchM <= 0) {
            out2[0] = 0;
            out2[1] = 0;
            return;
        }
        double gf = 9.81 * fetchM / (u * u);
        out2[0] = Math.min(0.2433, 0.0016 * Math.sqrt(gf)) * u * u / 9.81;
        out2[1] = Math.min(8.134, 0.2857 * Math.cbrt(gf)) * u / 9.81;
    }

    static float nz(float f, float dflt) {
        return Float.isNaN(f) ? dflt : f;
    }

    static double smoothstep(double a, double b, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }
}
