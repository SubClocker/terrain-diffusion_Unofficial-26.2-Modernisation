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
        public static final int COUNT = 58;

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
                }
            }
        }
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

    static float nz(float f, float dflt) {
        return Float.isNaN(f) ? dflt : f;
    }

    static double smoothstep(double a, double b, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }
}
