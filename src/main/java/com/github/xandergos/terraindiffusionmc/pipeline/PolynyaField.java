package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Where the winter wind keeps a frozen sea open: how far (km) a place lies downwind of the coast, or of the front of
 * the ice shelf, that the wind leaves. Such coastal polynyas are where the wind carries new ice away as fast as it
 * forms; they reach some tens of kilometres out and cover about one hundredth of the winter ice (Nihashi et al. 2017
 * for Antarctica, Preusser et al. 2016 for the Arctic).
 *
 * <p>The winter wind is the belt's (planets: westerlies, polar easterlies beyond about 64 degrees; elsewhere from the
 * west, as the dunes and waves have it) and the cold air that drains off the land: from every piece of land within
 * {@value #DRAIN} cells whose coldest month is below -5 degC, most from an ice sheet. Where both cancel out no wind
 * keeps the water open. Nor does it in an inlet, where land less than {@value #OPEN_KM} km downwind holds the ice.
 *
 * <p>Solved like {@link SeaIceField} on the coarse grid (7.68 km cells) in blocks of {@value #B} x {@value #B} and
 * read between the cells, so it is a pure function of the grid and the position. Inference thread only.
 */
final class PolynyaField {
    /** Farthest way (km) followed against the wind; the value where no coast is met. */
    static final float REACH_KM = 40f;
    /** Open sea (km) the ice needs downwind, twice the widest polynya (assumed); in narrower waters it lies fast to the shore. */
    static final float OPEN_KM = 60f;
    private static final int B = 16, DRAIN = 5, PAD = 12, MAX_BLOCKS = 128;
    private static Object owner;
    private static final Map<Long, float[]> BLOCKS = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, float[]> e) {
            return size() > MAX_BLOCKS;
        }
    };

    static {
        WorldCaches.also(PolynyaField.class, "BLOCKS", PolynyaField::forget);
    }

    private PolynyaField() {
    }

    /** The pipeline goes on to another world: what is kept is of the last one. */
    static synchronized void forget() {
        BLOCKS.clear();
    }

    /** Distance (km) against the winter wind to the coast or shelf front it leaves, {@link #REACH_KM} for none. */
    static synchronized float leeKm(double mx, double mz) {
        Object p = SeaIceField.testSource != null ? SeaIceField.testSource : LocalTerrainProvider.livePipeline();
        if (p == null) return REACH_KM;
        if (owner != p) {
            BLOCKS.clear();
            owner = p;
        }
        double cs = WorldPipelineModelConfig.nativeResolution() * 256.0;
        double u = mz / cs - 0.5, v = mx / cs - 0.5;
        int ci = (int) Math.floor(u), cj = (int) Math.floor(v);
        float fu = (float) (u - ci), fv = (float) (v - cj), sum = 0f, ws = 0f;
        for (int k = 0; k < 4; k++) {
            float d = node(p, ci + (k >> 1), cj + (k & 1));
            if (d < 0f) continue;   // land: the shore itself says nothing about the wind
            float w = ((k >> 1) == 0 ? 1 - fu : fu) * ((k & 1) == 0 ? 1 - fv : fv);
            sum += w * d;
            ws += w;
        }
        return ws < 1e-4f ? REACH_KM : sum / ws;
    }

    private static float node(Object p, int ci, int cj) {
        int bi = Math.floorDiv(ci, B), bj = Math.floorDiv(cj, B);
        long key = ((long) bi << 32) ^ (bj & 0xffffffffL);
        float[] blk = BLOCKS.get(key);
        if (blk == null) {
            blk = solve(p, bi * B, bj * B);
            BLOCKS.put(key, blk);
        }
        return blk[(ci - bi * B) * B + (cj - bj * B)];
    }

    /** Values (km; -1 on land and shelf) for the block of cells [ci0, ci0+B) x [cj0, cj0+B). */
    static float[] solve(Object p, int ci0, int cj0) {
        int W = B + 2 * PAD, n = W * W, ai = ci0 - PAD, aj = cj0 - PAD;
        FloatTensor t = SeaIceField.coarse(p, ai, aj, ai + W, aj + W);
        float km = SeaIceField.cellKm();
        float[] land = new float[n], cold = new float[n];   // land 1, sea 0; how much cold air the cell sends
        for (int k = 0; k < n; k++) {
            float w = t.data[6 * n + k];
            if (w <= 1e-6f) continue;
            float temp = t.data[2 * n + k] / w, half = 1.414f * Math.max(0f, t.data[3 * n + k] / w) / 100f;
            if (t.data[k] >= 0f) {
                land[k] = 1f;
                cold[k] = temp + half < BiomeClassifier.ICE_TMAX ? 1.5f : Math.max(0f, Math.min(1f, (-5f - temp + half) / 20f));
            } else if (temp < SeaIceField.SHELF_T_START) {
                double cs = 1000.0 * km;
                if (SeaIceField.distanceKm((aj + k % W + 0.5) * cs, (ai + k / W + 0.5) * cs) <= SeaIceField.dmaxKm(temp)) {
                    land[k] = 1f;
                    cold[k] = 1.5f;
                }
            }
        }
        float[] out = new float[B * B];
        for (int r = 0; r < B; r++)
            for (int c = 0; c < B; c++) {
                int rr = r + PAD, cc = c + PAD;
                if (land[rr * W + cc] > 0f) {
                    out[r * B + c] = -1f;
                    continue;
                }
                double[] wind = belt(ci0 + r);
                double dx = 0, dz = 0, all = 0;
                for (int dr = -DRAIN; dr <= DRAIN; dr++)
                    for (int dc = -DRAIN; dc <= DRAIN; dc++) {
                        double d = Math.sqrt(dr * dr + dc * dc);
                        if (d == 0 || d > DRAIN) continue;
                        all += 1 / d;
                        float q = cold[(rr + dr) * W + cc + dc];
                        dx -= q * dc / (d * d);
                        dz -= q * dr / (d * d);
                    }
                // a straight coast of cold land fills half the circle, its pull adding up to about a third of all
                double wx = 0.8 * wind[0] + 3 * dx / all, wz = 0.8 * wind[1] + 3 * dz / all, s = Math.hypot(wx, wz);
                float d = REACH_KM;
                if (s > 0.4) {
                    double ux = -wx / s, uz = -wz / s;   // against the wind
                    for (double a = 0.25; a * km < REACH_KM; a += 0.25)
                        if (at(land, W, rr + a * uz, cc + a * ux) >= 0.5f) {
                            d = (float) (Math.max(0, a - 0.5) * km / Math.min(1.4, 0.4 + 0.6 * s));
                            break;
                        }
                    for (double a = 0.25; d < REACH_KM && a * km < OPEN_KM; a += 0.25)
                        if (at(land, W, rr - a * uz, cc - a * ux) >= 0.5f) {
                            d += (float) (OPEN_KM - a * km);
                            break;
                        }
                    d = Math.min(REACH_KM, d);
                }
                out[r * B + c] = d;
            }
        return out;
    }

    private static float at(float[] f, int W, double r, double c) {
        int r0 = (int) Math.floor(r), c0 = (int) Math.floor(c);
        float a = (float) (r - r0), b = (float) (c - c0);
        int k = r0 * W + c0;
        return (1 - a) * ((1 - b) * f[k] + b * f[k + 1]) + a * ((1 - b) * f[k + W] + b * f[k + W + 1]);
    }

    /** The belt's winter wind at a coarse row: {eastward, southward}, strength 1 or less. */
    private static double[] belt(int row) {
        if (!WorldPlanet.active()) return new double[]{1, 0};
        double lat = WorldPlanet.latitudeOfRow(row + 0.5), a = Math.abs(lat), pole = lat < 0 ? 1 : -1;
        double e = Math.max(0, Math.min(1, (a - 59) / 10));   // from westerlies to polar easterlies
        double w = Math.max(0, Math.min(1, (a - 25) / 10)) * (1 - e);
        // westerlies lean towards the pole, the polar easterlies away from it
        return new double[]{0.97 * w - 0.87 * e, pole * (0.26 * w - 0.5 * e)};
    }
}
