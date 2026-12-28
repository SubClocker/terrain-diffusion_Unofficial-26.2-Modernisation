package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * What the plates ({@link PlanetTectonics}) did to each country, for the rock below it
 * ({@link com.github.xandergos.terraindiffusionmc.worldgen.rock.RockHistory}): where they press it together and since when, where
 * they pressed it once, where it is torn, where melt comes up, which way the belts run and on which side their core lies, and
 * how old the sea floor is. Cells of 30.7 km, one byte each, spread between them. Kept beside the map ({@link KeptPlanet}); the
 * plates' own grids are gone by the time anybody asks for rock.
 */
public final class PlateHistory implements java.io.Serializable {
    /** Metres per cell of the map's own grid. */
    static final double M_PER_CELL = 7680;
    private static final int GW = PlanetMap.GW, GH = PlanetMap.GH, N = GW * GH;

    /** Parts of 0..1 (in 200 steps). */
    public static final int PRESSED = 0, PRESSED_ONCE = 1, TORN = 2, MOLTEN = 3, QUIET = 4, LAVA = 5, ARC = 6, SEA = 7;
    /** Million years (in steps of 3). */
    public static final int PRESSED_SINCE = 8, PRESSED_AGO = 9, TORN_AGO = 10, SEA_AGE = 11;
    /** Way to the core of the young belts and rifts, and of the old belts, on the flat map (-1..1, in 125 steps; east, south). */
    public static final int CORE_X = 12, CORE_Z = 13, OLD_X = 14, OLD_Z = 15;
    /**
     * The line along which the ground is torn (rifts, failed arms, margins of young oceans): cosine and sine of twice its angle on the flat map.
     * A line has no beginning and no end, so both sides of a rift say the same and nothing cancels out over its floor.
     */
    public static final int TORN_X = 16, TORN_Z = 17;
    private static final int PARTS = 18;

    private final byte[][] of = new byte[PARTS][N];

    PlateHistory(PlanetTectonics t, long seed) {
        float[] pressed = new float[N], once = new float[N], torn = new float[N], molten = new float[N], lava = new float[N], arc = new float[N], since = new float[N], tornAgo = new float[N],
                quiet = new float[N], cx = new float[N], cz = new float[N], ox = new float[N], oz = new float[N], lx = new float[N], lz = new float[N];
        // ways across: up the slope of the distance from what made the belt, on the flat map
        float[][] col = slope(t.colS, k -> t.colFlux[k] > 0, 1), sub = slope(t.dSub, k -> t.sSub[k] >= 0 && t.dSub[k] < 1800, 2), rift = slope(t.dRift, k -> t.sRift[k] >= 0 && t.dRift[k] < 900, 1),
                old = slope(t.paleoD, k -> t.paleoSrc[k] >= 0 && t.paleoD[k] < 600, 1), coast = slope(t.dCoast, k -> t.dCoast[k] < 1e6, 1), inv = slope(t.thickInv, k -> true, 1),
                failed = slope(t.failedStrength, k -> true, 1);
        FastNoiseLite nQuiet = PlanetTectonics.noise((int) (seed ^ seed >>> 32) ^ 0x5EA1D, 1f / 220f, 2);
        FastNoiseLite nMelt = PlanetTectonics.noise((int) (seed ^ seed >>> 32) ^ 0x3E17, 1f / 150f, 2);
        for (int k = 0; k < N; k++) {
            boolean land = t.block[k] != 0;
            // ---- pressed together now: collisions, the belts behind cordilleras, old weak zones that the push reaches
            double wall = t.colFlux[k] > 0 ? smooth(1500, 9000, PlanetTectonics.colProfile(t.colS[k], t.colFlux[k] * t.colT[k], t.colDt[k], t.colCap[k])) : 0;
            wall = Math.max(wall, 0.8 * t.gVRy[k]);
            double back = 0.85 * t.act[k] * smooth(80, 380, t.thickNow[k]), flat = 0.45 * Math.max(t.flatNow[k], t.flatPast[k]), turned = 0.9 * smooth(0.15, 0.7, t.thickInv[k] / PlanetTectonics.INV_RATE);
            double p = land ? Math.max(Math.max(wall, back), Math.max(flat, turned)) : 0;
            pressed[k] = (float) Math.min(1, p);
            // (the oldest of what goes on here counts: folds that began then have grown since)
            since[k] = (float) (wall >= Math.max(back, turned) && wall > 0.02 ? t.colT[k] : turned > back ? PlanetTectonics.INV_MYR : 45);
            // ---- pressed together once
            once[k] = (float) (land ? Math.min(1, Math.max(smooth(120, 520, t.thickOld[k]), 0.85 * t.gVR[k])) : 0);
            // ---- torn: rifts, the crust stretched where a flat slab rolled back, arms that failed, the margins of young oceans
            double now = 0;
            if (t.sRift[k] >= 0 && t.dRift[k] < 900) now = smooth(170, 50, t.dRift[k]) * Math.min(1, Math.max(0.4, -t.eConv[t.sRift[k]] / 10));
            double rolled = 0.85 * t.gRoll[k], arm = 0.8 * t.failedStrength[k], margin = t.thickFlank[k] > 0 ? 0.5 * smooth(260, 90, t.dCoast[k]) : 0;
            double s = Math.max(Math.max(now, rolled), Math.max(arm, margin));
            torn[k] = (float) Math.min(1, s);
            tornAgo[k] = (float) (s == now || s == rolled ? 0 : s == arm ? t.ageFailed[k] : t.ageFlank[k]);
            // ---- melt
            double floor = t.sRift[k] >= 0 && t.dRift[k] < 200 ? 0.75 * smooth(110, 40, t.dRift[k]) * Math.min(1, Math.max(0.4, -t.eConv[t.sRift[k]] / 10)) : 0;
            double wedge = 0.85 * t.gArc[k], field = Math.max(t.gTrap[k], 0.35 * t.gVolc[k]);
            lava[k] = (float) Math.max(Math.max(wedge, floor), field);
            arc[k] = (float) (wedge > 0.02 ? wedge / (wedge + floor + field) : 0);
            // (the plates remember only their last moves: melt of older ones is strewn by a noise)
            double older = 0.05 + 0.5 * smooth(-0.1, 0.6, t.noiseAt(nMelt, k, 0));
            molten[k] = (float) Math.min(1, older + Math.max(Math.max(wedge, 0.6 * floor), 0.7 * field) + 0.35 * pressed[k] + 0.5 * once[k]);
            // ---- the old, quiet cores of the continents, where the oldest rock lies bare
            if (land) {
                double far = t.paleoSrc[k] >= 0 && t.ageOld[k] > 0 ? smooth(250, 500, t.paleoD[k]) : 1;
                quiet[k] = (float) (far * smooth(0.03, 0.35, t.noiseAt(nQuiet, k, 0)) * (1 - pressed[k]) * (1 - once[k]) * (1 - torn[k]) * (1 - lava[k]) * smooth(150, 400, t.dCoast[k]));
            }
            // ---- ways to the core
            // (the wall of a collision rules what is near it, whatever else goes on there)
            double side = t.colS[k] < 0 ? 1 : -1, rest = 1 - Math.min(1, 1.5 * wall);
            add(cx, cz, k, col, side * wall);
            add(cx, cz, k, sub, -(back + flat) * rest);
            add(cx, cz, k, inv, turned * rest);
            add(cx, cz, k, rift, -now * rest);
            add(cx, cz, k, failed, arm * rest);
            add(cx, cz, k, coast, -margin * rest);
            add(ox, oz, k, old, -once[k]);
            if (now > 0) line(lx, lz, k, t, t.sRift[k], now);
            line(lx, lz, k, sub, rolled);
            line(lx, lz, k, failed, arm);
            line(lx, lz, k, coast, margin);
            cx[k] += (float) (0.2 * rest) * ox[k];
            cz[k] += (float) (0.2 * rest) * oz[k];
        }
        for (int k = 0; k < N; k++) {
            parts(PRESSED, k, pressed[k]);
            parts(PRESSED_ONCE, k, once[k]);
            parts(TORN, k, torn[k]);
            parts(MOLTEN, k, molten[k]);
            parts(QUIET, k, quiet[k]);
            parts(LAVA, k, lava[k]);
            parts(ARC, k, arc[k]);
            parts(SEA, k, t.block[k] == 0 ? 1 : 0);
            years(PRESSED_SINCE, k, since[k]);
            years(PRESSED_AGO, k, t.ageOld[k] > 0 ? t.ageOld[k] : 380);
            years(TORN_AGO, k, tornAgo[k]);
            years(SEA_AGE, k, Math.max(0, t.age[k]));
            way(CORE_X, k, cx[k], cz[k]);
            way(OLD_X, k, ox[k], oz[k]);
            way(TORN_X, k, lx[k], lz[k]);
        }
    }

    @FunctionalInterface
    private interface Cell {
        boolean at(int k);
    }

    /** Slope (0..1 or so: a distance grows by 1 a km) of a field on the flat map, evened out over {@code r} cells, where it is known. */
    private static float[][] slope(float[] f, Cell known, int r) {
        float[] v = new float[N], w = new float[N];
        for (int k = 0; k < N; k++) {
            if (!known.at(k)) continue;
            v[k] = f[k];
            w[k] = 1;
        }
        PlanetMap.blur(v, r, r);
        PlanetMap.blur(w, r, r);
        for (int k = 0; k < N; k++) v[k] = w[k] > 0.05f ? v[k] / w[k] : Float.NaN;
        float[][] out = new float[2][N];
        for (int g = 1; g < GH - 1; g++) {
            for (int c = 0; c < GW; c++) {
                int k = g * GW + c;
                float x = v[g * GW + (c + 1) % GW] - v[g * GW + (c + GW - 1) % GW], z = v[k + GW] - v[k - GW];
                double l = Math.hypot(x, z);
                if (!(l > 1e-6)) continue;
                out[0][k] = (float) (x / l);
                out[1][k] = (float) (z / l);
            }
        }
        return out;
    }

    private static void add(float[] x, float[] z, int k, float[][] way, double w) {
        x[k] += (float) (w * way[0][k]);
        z[k] += (float) (w * way[1][k]);
    }

    /** The line at right angles to a way. */
    private static void line(float[] x, float[] z, int k, float[][] way, double w) {
        double a = -way[1][k], b = way[0][k];
        x[k] += (float) (w * (a * a - b * b));
        z[k] += (float) (w * 2 * a * b);
    }

    /** The line of an edge between plates, laid on the flat map, which is stretched to the east. */
    private static void line(float[] x, float[] z, int k, PlanetTectonics t, int edge, double w) {
        int g = t.eA[edge] / GW, c = t.eA[edge] % GW;
        double nx = t.eN[3 * edge], ny = t.eN[3 * edge + 1], nz = t.eN[3 * edge + 2];
        double east = -nx * t.sinLon[c] + ny * t.cosLon[c], north = -nx * t.sinLat[g] * t.cosLon[c] - ny * t.sinLat[g] * t.sinLon[c] + nz * t.cosLat[g];
        double a = -north / Math.max(0.05, t.cosLat[g]), b = -east, l = a * a + b * b;
        if (!(l > 1e-12)) return;
        x[k] += (float) (w * (a * a - b * b) / l);
        z[k] += (float) (w * 2 * a * b / l);
    }

    private void parts(int part, int k, double v) {
        of[part][k] = (byte) Math.round(200 * Math.min(1, Math.max(0, v)));
    }

    private void years(int part, int k, double v) {
        of[part][k] = (byte) Math.min(255, Math.round(v / 3));
    }

    private void way(int part, int k, double x, double z) {
        double l = Math.max(1, Math.hypot(x, z));
        of[part][k] = (byte) Math.round(125 * x / l);
        of[part + 1][k] = (byte) Math.round(125 * z / l);
    }

    /** A planet's own height (m above the sea) at any (col, row), before the terrain model draws it. */
    public static float height(PlanetMap map, double col, double row) {
        return map.trueElevation(col, row);
    }

    /** One of the parts at a place, metres east and south of the middle of the map. */
    public double at(int part, double x, double z) {
        double[] cr = PlanetMap.canon(x / M_PER_CELL, z / M_PER_CELL);
        double gx = cr[0] / PlanetMap.G, gz = (cr[1] - PlanetMap.GR0) / PlanetMap.G;
        long c = (long) Math.floor(gx);
        int g = (int) Math.max(0, Math.min(GH - 2, Math.floor(gz))), a = Math.floorMod(c, GW), b = Math.floorMod(c + 1, GW);
        double fx = gx - c, fz = Math.min(1, Math.max(0, gz - g));
        byte[] f = of[part];
        double v00, v10, v01, v11;
        if (part < CORE_X) {
            v00 = f[g * GW + a] & 255;
            v10 = f[g * GW + b] & 255;
            v01 = f[(g + 1) * GW + a] & 255;
            v11 = f[(g + 1) * GW + b] & 255;
        } else {
            v00 = f[g * GW + a];
            v10 = f[g * GW + b];
            v01 = f[(g + 1) * GW + a];
            v11 = f[(g + 1) * GW + b];
        }
        double v = (v00 + fx * (v10 - v00)) * (1 - fz) + (v01 + fx * (v11 - v01)) * fz;
        if (part < PRESSED_SINCE) return v / 200;
        if (part < CORE_X) return 3 * v;
        // (past a pole the map is laid down again upside down)
        boolean turned = (part == CORE_Z || part == OLD_Z || part == TORN_Z) && WorldPlanet.rowMirrored((long) Math.floor(z / M_PER_CELL), PlanetMap.ZP);
        return turned ? -v / 125 : v / 125;
    }

    private static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }
}
