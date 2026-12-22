package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import java.util.HashMap;
import java.util.Map;

/**
 * Shadows the ground casts on the satellite pictures: a mountain's on the valley behind it, a forest's edge on the field
 * beside it. From each place a ray goes towards the light over the same heights the picture shows; where ground stands
 * above the ray the place is in shadow. Its edge is as soft as the sun is wide (half a degree: about a hundredth of the
 * distance to what casts it, and no sharper than the data).
 *
 * <p>Heights are the true ones, not the exaggerated slopes of the hill shading, so shadows are as long as the real thing:
 * at the climate and planet grids' spacing (8 and 23 km) a mountain's shadow shows only under a low sun. Detail tiles add
 * the canopy of forests at their finest levels. A neighbouring detail tile that is not made yet is stood in for by the
 * climate cells' heights, so no tile is ever made for a shadow.
 */
final class ExplorerShadows {
    private ExplorerShadows() {}

    /** Growth of the steps along the ray. */
    private static final double GROW = 1.28;
    /** No ground reaches above this (m): the ray is clear from there. */
    private static final double TOP = 8000;

    /** How much of the light is the real sun's at its height (sine of its altitude); the rest is the fixed north-west light. */
    static double sunShare(double sunU) {
        return ExplorerPaint.smooth(0.02, 0.3, sunU);
    }

    /**
     * Fills {@code r.castSun} and {@code r.castNw}: the share of the direct light that reaches each place (1 in the open)
     * from the sun and from the fixed light in the north-west, 45 degrees up.
     */
    static void cast(ExplorerRaster.Raster r, ExplorerRaster.Sources src) {
        int n = r.n;
        boolean real = src.castReal && r.sunU != null;
        if (!real && !src.castNw || r.elev == null) return;
        if (real) { r.castSun = new float[n]; java.util.Arrays.fill(r.castSun, 1f); }
        r.castNw = new float[n];
        java.util.Arrays.fill(r.castNw, 1f);
        Heights h = new Heights(src);
        for (int p = 0; p < n; p++) {
            if (!r.valid[p] || !(r.elev[p] >= 0)) continue;
            if (src.cancelled.getAsBoolean() && (p & 1023) == 0) return;
            double cos = src.groundMetric && r.lat != null ? Math.max(0.05, Math.cos(Math.toRadians(r.lat[p]))) : 1;
            double share = real ? sunShare(r.sunU[p]) : 0;
            if (share > 0) r.castSun[p] = (float) lit(h, src, r.ni[p], r.nj[p], r.elev[p], r.sunE[p], r.sunN[p], r.sunU[p], cos);
            if (src.castNw || share < 1) r.castNw[p] = (float) lit(h, src, r.ni[p], r.nj[p], r.elev[p], -0.5, 0.5, Math.sqrt(0.5), cos);
        }
    }

    private static double lit(Heights h, ExplorerRaster.Sources src, double i, double j, double elev, double e, double nn, double u, double cos) {
        double flat = Math.hypot(e, nn);
        if (flat < 0.02 || u <= 0) return 1;   // the sun overhead
        double tan = u / flat, di = -nn / flat / ExplorerRaster.M_PER_NATIVE, dj = e / flat / ExplorerRaster.M_PER_NATIVE / cos;
        double cell = src.spacing() * ExplorerRaster.M_PER_NATIVE;
        double from = elev + h.canopy(i, j);
        double reach = Math.min((TOP - from) / tan, src.detail == ExplorerRaster.Detail.NATIVE ? 20_000 : 12 * cell);
        double open = 1, t = 0.8 * cell, step = 0.5 * cell;
        while (t < reach) {
            double ray = from + t * tan + t * t / (2 * 6.371e6);
            double top = h.at(i + di * t, j + dj * t, ray, t);
            if (top > ray - 60) {
                // half in shadow where the ground just touches the ray
                double soft = Math.max(0.012 * t, Math.max(4, 0.12 * cell * Math.min(1, tan)));
                open = Math.min(open, 0.5 - (top - ray - 0.25 * soft) / soft);
                if (open <= 0) return 0;
            }
            step = Math.max(step, t * (GROW - 1));
            t += step;
        }
        return Math.min(1, open);
    }

    /** Height of the ground (and, near by at the finest levels, its trees) for one strip of one picture. */
    private static final class Heights {
        final ExplorerRaster.Sources src;
        final ExplorerRaster.NativeTiles nt;
        final int s, span;
        final boolean trees;
        /** Detail tiles made already (null: not made). */
        final Map<Long, Object[]> near = new HashMap<>();
        long lastKey = Long.MIN_VALUE;
        Object[] last;

        Heights(ExplorerRaster.Sources src) {
            this.src = src;
            nt = src.detail == ExplorerRaster.Detail.NATIVE ? src.natives : null;
            s = nt != null ? 1 << nt.level : 1;
            span = ExplorerRaster.NativeTiles.T * s;
            trees = nt != null && nt.level <= 1;
        }

        private Object[] tile(double i, double j) {
            int ti = (int) Math.floor(i / span), tj = (int) Math.floor(j / span);
            long key = ((long) ti << 32) ^ (tj & 0xffffffffL);
            if (key == lastKey) return last;
            if (!near.containsKey(key)) near.put(key, nt.made(ti, tj));
            lastKey = key;
            return last = near.get(key);
        }

        /** The surface at native (i, j), t metres along a ray at height ray there (a height well below it may be left low). */
        double at(double i, double j, double ray, double t) {
            if (nt == null) {
                if (src.planet == null) return src.cells.bicubic(0, i, j);
                double[] g = ExplorerRaster.geoOfNative(i, j);
                return src.planet.cubic(ExplorerRaster.PlanetGrid.ELEV, g[0], g[1]);
            }
            Object[] d = tile(i, j);
            if (d == null) return src.cells.bicubic(0, i, j);
            if ((Float) d[6] + 45 < ray - 60) return -1e6;
            double e = ExplorerRaster.tileElev(d, i / s - 0.5 - Math.floor(i / span) * ExplorerRaster.NativeTiles.T, j / s - 0.5 - Math.floor(j / span) * ExplorerRaster.NativeTiles.T);
            return trees && t < 400 ? e + canopy(d, i, j) : e;
        }

        double canopy(double i, double j) {
            if (!trees) return 0;
            Object[] d = tile(i, j);
            return d == null ? 0 : canopy(d, i, j);
        }

        private double canopy(Object[] d, double i, double j) {
            byte[] ids = (byte[]) d[5];
            if (ids == null) return 0;
            int a = Math.floorMod((int) Math.floor(i), span) / s, b = Math.floorMod((int) Math.floor(j), span) / s, o = a * ExplorerRaster.NativeTiles.T + b;
            if (((byte[]) d[1])[o] != 0) return 0;   // on a river or a lake
            return canopyHeight(ids[o] & 0xff);
        }
    }

    private static final float[] CANOPY = new float[256];
    static {
        java.util.Arrays.fill(CANOPY, -1);
    }

    /** Height of a biome's closed canopy (m), 0 where trees stand apart or there are none. */
    static float canopyHeight(int id) {
        float h = CANOPY[id];
        if (h >= 0) return h;
        TDBiome b = TDBiome.byId(id);
        h = b == null || b.ocean ? 0 : switch (ExplorerGround.satColor(b)) {   // by its ground class, as it is coloured
            case 0x1f3520 -> 40;                          // redwood, kauri, hemlock and other giants
            case 0x1f3a1a -> 34;                          // tropical rainforest
            case 0x2c4321, 0x34502a, 0x2c4525 -> 24;      // monsoon, deciduous and other temperate forest
            case 0x1d2e1c, 0x23361f -> 17;                // boreal and mountain conifers, swamp forest
            case 0x4a5136, 0x4a4334 -> 5;                 // forest tundra, burnt forest
            case 0x4f5a33 -> 6;                           // open woodland
            default -> 0;
        };
        CANOPY[id] = h;
        return h;
    }
}
