package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import java.util.stream.IntStream;

/**
 * The ground cover of the explorer's coarse views (the planet grid and the climate tiles), where no biome has been
 * classified yet: the game's own biome decision ({@link BiomeClassifier#coarse}) run on the coarse cells, so the
 * satellite and physical maps show the forests, grasslands and deserts the world will have instead of a separate
 * rule of thumb. Each cell mixes the biomes of a few places spread over it (the classifier's climate noise and
 * patches move borders inside a cell), as a satellite pixel mixes what it sees; neighbouring cells blend by the
 * reader's bilinear weights. Only map colours; nothing here touches the world.
 */
final class ExplorerVegetation {
    private ExplorerVegetation() {}

    /** Places per climate-tile cell along each axis (n x n stratified, jittered). */
    static final int SUB = 3;
    /**
     * Places per planet-grid pixel: one (its centre), then each land pixel takes a 1-2-1 weighted mean over its 3 x 3
     * land neighbours ({@link #smooth}), which mixes nine places as a climate-tile cell does, over a wider square. The
     * grid has some 1.5 million pixels, a third of them land, and is built in one go the first time the planet is
     * painted, so nine places a pixel would hold that first paint up for several seconds.
     */
    static final int PLANET_SUB = 1;
    /** No land in the cell. */
    static final int NONE = -1;

    /**
     * Local relief (m, standard deviation over about a kilometre) the classifier is given for a coarse cell: the
     * model's fine ground is far rougher than the coarse slope, more so in high country. It matters for the montane
     * belts and for whether flat wet ground floods (relief under 20 m).
     */
    static float relief(float elev, float slope) {
        return Math.min(400f, 25f + 2500f * slope + 0.04f * Math.max(0f, elev));
    }

    /**
     * Satellite and physical colours (0xRRGGBB into out[0], out[1]) of the ground the game grows over a square of
     * side {@code spanM} metres centred at (mx, mz), from that ground's large-scale climate: the mean of the
     * classifier's biomes at {@code sub} x {@code sub} places spread over it (one place: its centre).
     */
    static void colours(float elev, float slope, float t, float tStd100, float p, float pCv, double mx, double mz,
                        double spanM, int sub, int[] out) {
        float rel = relief(elev, slope);
        if (sub <= 1) {
            TDBiome bio = BiomeClassifier.coarse(elev, slope, rel, t, tStd100, p, pCv, mx, mz);
            out[0] = ExplorerGround.satColor(bio);
            out[1] = ExplorerGround.groundColor(bio);
            return;
        }
        final int SUB = sub;
        int sr = 0, sg = 0, sb = 0, gr = 0, gg = 0, gb = 0;
        int n = SUB * SUB;
        for (int a = 0; a < SUB; a++)
            for (int b = 0; b < SUB; b++) {
                long h = hash(Double.doubleToLongBits(mx) * 31 + a, Double.doubleToLongBits(mz) * 17 + b);
                double ja = ((h & 0xffff) / 65536.0 - 0.5) * 0.8, jb = (((h >>> 16) & 0xffff) / 65536.0 - 0.5) * 0.8;
                double x = mx + ((b + 0.5 + jb) / SUB - 0.5) * spanM, z = mz + ((a + 0.5 + ja) / SUB - 0.5) * spanM;
                TDBiome bio = BiomeClassifier.coarse(elev, slope, rel, t, tStd100, p, pCv, x, z);
                int s = ExplorerGround.satColor(bio), g = ExplorerGround.groundColor(bio);
                sr += (s >> 16) & 255; sg += (s >> 8) & 255; sb += s & 255;
                gr += (g >> 16) & 255; gg += (g >> 8) & 255; gb += g & 255;
            }
        out[0] = ((sr + n / 2) / n << 16) | ((sg + n / 2) / n << 8) | (sb + n / 2) / n;
        out[1] = ((gr + n / 2) / n << 16) | ((gg + n / 2) / n << 8) | (gb + n / 2) / n;
    }

    private static long hash(long a, long b) {
        long z = a * 0x9E3779B97F4A7C15L + b;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    // =========================================================================
    // Readers: bilinear between cell centres over the land cells
    // =========================================================================

    /** Mix of up to four cell colours (NONE skipped) with bilinear weights; NONE when none is land. */
    static int blend(int c00, int c01, int c10, int c11, double fa, double fb) {
        double r = 0, g = 0, b = 0, ws = 0;
        int[] c = {c00, c01, c10, c11};
        double[] w = {(1 - fa) * (1 - fb), (1 - fa) * fb, fa * (1 - fb), fa * fb};
        for (int k = 0; k < 4; k++) {
            if (c[k] == NONE || w[k] <= 0) continue;
            r += w[k] * ((c[k] >> 16) & 255);
            g += w[k] * ((c[k] >> 8) & 255);
            b += w[k] * (c[k] & 255);
            ws += w[k];
        }
        if (ws < 1e-9) return NONE;
        return ((int) Math.round(r / ws) << 16) | ((int) Math.round(g / ws) << 8) | (int) Math.round(b / ws);
    }

    // =========================================================================
    // The planet grid
    // =========================================================================

    /** Colours of every planet-grid pixel: {sat, phys}, NONE at sea. Built once per world (a few seconds). */
    static final class Planet {
        private static volatile Planet cached;
        private static volatile String cachedKey;
        final int w, h;
        final int[] sat, phys;

        private Planet(int w, int h) {
            this.w = w;
            this.h = h;
            sat = new int[w * h];
            phys = new int[w * h];
        }

        static Planet get(ExplorerRaster.PlanetGrid g) {
            if (g == null) return null;
            String key = ExplorerTiles.worldKey();
            Planet p = cached;
            if (p != null && key.equals(cachedKey)) return p;
            synchronized (Planet.class) {
                p = cached;
                if (p != null && key.equals(cachedKey)) return p;
                p = build(g);
                cached = p;
                cachedKey = key;
                return p;
            }
        }

        private static Planet build(ExplorerRaster.PlanetGrid g) {
            int w = g.w, h = g.h;
            Planet out = new Planet(w, h);
            double dLat = 180.0 / h, dLon = 360.0 / w;
            double spanM = 3.0 * ExplorerRaster.CELL * ExplorerRaster.M_PER_NATIVE;
            IntStream.range(0, h).parallel().forEach(r -> {
                int[] c2 = new int[2];
                double lat = 90.0 - (r + 0.5) * dLat;
                double cosl = Math.max(0.05, Math.cos(Math.toRadians(lat)));
                double mPerLon = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodMetres() / 360.0 * cosl;
                double mPerLat = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodMetres() / 360.0;
                for (int c = 0; c < w; c++) {
                    int o = r * w + c;
                    float e = g.ch[ExplorerRaster.PlanetGrid.ELEV][o];
                    if (e < 0) { out.sat[o] = NONE; out.phys[o] = NONE; continue; }
                    double lon = -180.0 + (c + 0.5) * dLon;
                    float eE = g.ch[0][r * w + Math.floorMod(c + 1, w)], eW = g.ch[0][r * w + Math.floorMod(c - 1, w)];
                    float eN = g.ch[0][Math.max(0, r - 1) * w + c], eS = g.ch[0][Math.min(h - 1, r + 1) * w + c];
                    double sx = (eE - eW) / (2 * dLon * mPerLon), sz = (eS - eN) / (2 * dLat * mPerLat);
                    float slope = (float) Math.hypot(sx, sz);
                    double[] ij = ExplorerRaster.nativeOfGeo(lat, lon);
                    colours(e, slope, g.ch[ExplorerRaster.PlanetGrid.TEMP][o], g.ch[ExplorerRaster.PlanetGrid.TSTD][o],
                            g.ch[ExplorerRaster.PlanetGrid.PRECIP][o], g.ch[ExplorerRaster.PlanetGrid.PCV][o],
                            ij[1] * ExplorerRaster.M_PER_NATIVE, ij[0] * ExplorerRaster.M_PER_NATIVE, spanM, PLANET_SUB, c2);
                    out.sat[o] = c2[0];
                    out.phys[o] = c2[1];
                }
            });
            smooth(out.sat, w, h);
            smooth(out.phys, w, h);
            fillCoast(out.sat, out.phys, w, h, true);
            return out;
        }

        /** Colour k (0 sat, 1 phys) at a latitude and longitude, bilinear between pixel centres over the land. */
        int at(int k, double lat, double lon) {
            int[] a = k == 0 ? sat : phys;
            double x = (lon + 180.0) / 360.0 * w - 0.5, y = (90.0 - lat) / 180.0 * h - 0.5;
            int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
            double fx = x - x0, fy = y - y0;
            int ya = Math.max(0, Math.min(h - 1, y0)), yb = Math.max(0, Math.min(h - 1, y0 + 1));
            int xa = Math.floorMod(x0, w), xb = Math.floorMod(x0 + 1, w);
            return blend(a[ya * w + xa], a[ya * w + xb], a[yb * w + xa], a[yb * w + xb], fy, fx);
        }
    }

    // =========================================================================
    // Climate tiles
    // =========================================================================

    /**
     * Colours {sat, phys} of the C x C coarse cells from row {@code off}, column {@code off} of a P-wide window of
     * the model's climate channels (elevation m, temperature degC, its SD x100, rainfall mm, its CV %), whose first
     * cell is coarse cell (ci0 - off, cj0 - off): cell (ci0, cj0) is the first one coloured. NONE at sea.
     */
    static int[][] cells(float[] elev, float[] temp, float[] tstd, float[] precip, float[] pcv, int P, int off, int ci0,
                         int cj0, int C) {
        int[][] out = new int[2][C * C];
        double cellM = ExplorerRaster.CELL * ExplorerRaster.M_PER_NATIVE;
        IntStream.range(0, C).parallel().forEach(r -> {
            int[] c2 = new int[2];
            for (int c = 0; c < C; c++) {
                int o = r * C + c, p = (r + off) * P + c + off;
                float e = elev[p];
                if (!(e >= 0)) { out[0][o] = NONE; out[1][o] = NONE; continue; }
                double sx = (elev[p + 1] - elev[p - 1]) / (2 * cellM), sz = (elev[p + P] - elev[p - P]) / (2 * cellM);
                float slope = (float) Math.hypot(sx, sz);
                double mx = (cj0 + c + 0.5) * cellM, mz = (ci0 + r + 0.5) * cellM;
                colours(e, slope, temp[p], tstd[p], Math.max(0f, precip[p]), pcv[p], mx, mz, cellM, SUB, c2);
                out[0][o] = c2[0];
                out[1][o] = c2[1];
            }
        });
        fillCoast(out[0], out[1], C, C, false);
        return out;
    }

    /** 1-2-1 weighted mean of each land pixel over its land 3 x 3 neighbours (wrapped east-west); sea stays NONE. */
    static void smooth(int[] a, int w, int h) {
        int[] a0 = a.clone();
        IntStream.range(0, h).parallel().forEach(r -> {
            for (int c = 0; c < w; c++) {
                int o = r * w + c;
                if (a0[o] == NONE) continue;
                int ws = 0, sr = 0, sg = 0, sb = 0;
                for (int dr = -1; dr <= 1; dr++) {
                    int rr = r + dr;
                    if (rr < 0 || rr >= h) continue;
                    for (int dc = -1; dc <= 1; dc++) {
                        int v = a0[rr * w + Math.floorMod(c + dc, w)];
                        if (v == NONE) continue;
                        int k = (2 - Math.abs(dr)) * (2 - Math.abs(dc));
                        ws += k;
                        sr += k * ((v >> 16) & 255); sg += k * ((v >> 8) & 255); sb += k * (v & 255);
                    }
                }
                a[o] = ((sr + ws / 2) / ws << 16) | ((sg + ws / 2) / ws << 8) | (sb + ws / 2) / ws;
            }
        });
    }

    /**
     * Sea cells next to land take the mean colour of their land neighbours (8-neighbourhood), so that a coastal
     * place the fine elevation puts on land, but whose four nearest cells are all sea, still gets the coast's cover
     * rather than the fallback.
     */
    static void fillCoast(int[] sat, int[] phys, int w, int h, boolean wrapX) {
        int[] s0 = sat.clone(), p0 = phys.clone();
        IntStream.range(0, h).parallel().forEach(r -> {
            for (int c = 0; c < w; c++) {
                int o = r * w + c;
                if (s0[o] != NONE) continue;
                int n = 0, sr = 0, sg = 0, sb = 0, pr = 0, pg = 0, pb = 0;
                for (int dr = -1; dr <= 1; dr++)
                    for (int dc = -1; dc <= 1; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (rr < 0 || rr >= h) continue;
                        if (wrapX) cc = Math.floorMod(cc, w);
                        else if (cc < 0 || cc >= w) continue;
                        int q = rr * w + cc, s = s0[q], ph = p0[q];
                        if (s == NONE) continue;
                        n++;
                        sr += (s >> 16) & 255; sg += (s >> 8) & 255; sb += s & 255;
                        pr += (ph >> 16) & 255; pg += (ph >> 8) & 255; pb += ph & 255;
                    }
                if (n == 0) continue;
                sat[o] = (sr / n << 16) | (sg / n << 8) | sb / n;
                phys[o] = (pr / n << 16) | (pg / n << 8) | pb / n;
            }
        });
    }
}
