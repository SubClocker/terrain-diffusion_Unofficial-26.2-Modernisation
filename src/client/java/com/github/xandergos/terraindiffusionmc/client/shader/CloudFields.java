package com.github.xandergos.terraindiffusionmc.client.shader;

/**
 * Cloud fields that need the whole grid rather than one cell: where the thunderstorms stand, and their anvils, blown
 * downwind from the storm tops by the wind at the tropopause and fanning out as they go. Pure
 * Java (no game classes), so it can be tested on its own.
 */
public final class CloudFields {
    /** How far an anvil reaches downwind of its storm (metres). */
    static final float ANVIL_REACH_M = 26_000f;

    private CloudFields() {
    }

    /**
     * The anvil cover of every cell, 0..1.
     *
     * @param tops       G of the weather texture (cloud tops, 0 base .. 1 tropopause), {@code n * n}
     * @param cover      R of the weather texture (cloud cover and storm intensity)
     * @param n          cells per side
     * @param upperX     wind at the cloud tops, any length (x east)
     * @param upperZ     the same (z south)
     * @param cellMetres width of a cell
     * @param out        {@code n * n} values
     */
    public static void anvils(float[] tops, float[] cover, int n, float upperX, float upperZ, float cellMetres, float[] out) {
        java.util.Arrays.fill(out, 0f);
        float len = (float) Math.hypot(upperX, upperZ);
        float dx = len > 1e-3f ? upperX / len : 0.8f, dz = len > 1e-3f ? upperZ / len : 0.6f;
        int steps = Math.max(1, Math.min(64, Math.round(ANVIL_REACH_M / cellMetres)));
        boolean any = false;
        // each storm cell spreads its anvil downwind, in a fan that widens and thins as it goes
        // (a few hundred storm cells at most, so splatting them is cheap)
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                float v = smoothstep(0.5f, 0.85f, tops[j * n + i]) * cover[j * n + i];
                if (v < 0.01f) continue;
                any = true;
                for (int s = 0; s <= steps; s++) {
                    float f = s / (float) steps;
                    float fade = v * (1f - 0.6f * f);
                    float cx = i + dx * s, cz = j + dz * s;
                    float half = 0.35f * s + 0.5f;
                    int w = (int) Math.ceil(half);
                    for (int k = -w; k <= w; k++) {
                        float lat = Math.abs(k) / half;
                        if (lat > 1f) continue;
                        int x = Math.round(cx - dz * k), z = Math.round(cz + dx * k);
                        if (x < 0 || z < 0 || x >= n || z >= n) continue;
                        float val = fade * (1f - 0.25f * lat * lat);
                        int o = z * n + x;
                        if (val > out[o]) out[o] = val;
                    }
                }
            }
        }
        if (!any) return;
        blur(out, n);
        blur(out, n);
    }

    /** A thunderstorm: its core's middle (metres from the grid's corner) and radius (metres). */
    public record Storm(float x, float z, float radius) {
    }

    /** Storms nearer to each other than this are one (metres). */
    static final float STORM_APART_M = 11_000f;

    /**
     * The thunderstorms of a grid, each where its cells of storm cloud centre (weighted by how strong they are, so it
     * moves smoothly as they change), the strongest first.
     *
     * @param tops  as in {@link #anvils}
     * @param cover as in {@link #anvils}
     */
    public static java.util.List<Storm> storms(float[] tops, float[] cover, int n, float cellMetres) {
        float[] f = new float[n * n];
        boolean any = false;
        for (int k = 0; k < f.length; k++) {
            f[k] = smoothstep(0.5f, 0.85f, tops[k]) * cover[k];
            any |= f[k] > 0.35f;
        }
        java.util.List<Storm> out = new java.util.ArrayList<>();
        if (!any) return out;
        // the strength within a storm's core round each cell: its highest points are the storms
        float[] b = f.clone();
        int passes = Math.max(1, Math.min(12, Math.round(1_500f / cellMetres)));
        for (int p = 0; p < passes; p++) blur(b, n);
        java.util.List<Integer> peaks = new java.util.ArrayList<>();
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                float v = b[j * n + i];
                if (v < 0.3f) continue;
                boolean peak = true;
                for (int y = -1; y <= 1 && peak; y++) {
                    for (int x = -1; x <= 1; x++) {
                        int ii = i + x, jj = j + y;
                        if (ii < 0 || jj < 0 || ii >= n || jj >= n || (x == 0 && y == 0)) continue;
                        float o = b[jj * n + ii];
                        if (o > v || (o == v && jj * n + ii < j * n + i)) {
                            peak = false;
                            break;
                        }
                    }
                }
                if (peak) peaks.add(j * n + i);
            }
        }
        peaks.sort((p, q) -> Float.compare(b[q], b[p]));
        int reach = Math.max(1, Math.round(0.6f * STORM_APART_M / cellMetres));
        for (int p : peaks) {
            if (out.size() >= 48) break;
            int ci = p % n, cj = p / n;
            double sum = 0, sx = 0, sz = 0;
            int strong = 0;
            for (int j = Math.max(0, cj - reach); j <= Math.min(n - 1, cj + reach); j++) {
                for (int i = Math.max(0, ci - reach); i <= Math.min(n - 1, ci + reach); i++) {
                    if ((i - ci) * (i - ci) + (j - cj) * (j - cj) > reach * reach) continue;
                    double v = Math.max(0f, f[j * n + i] - 0.1f);
                    sum += v;
                    sx += v * (i + 0.5);
                    sz += v * (j + 0.5);
                    if (f[j * n + i] > 0.35f) strong++;
                }
            }
            if (sum <= 0) continue;
            float x = (float) (sx / sum * cellMetres), z = (float) (sz / sum * cellMetres);
            boolean apart = true;
            for (Storm s : out) apart &= Math.hypot(s.x - x, s.z - z) >= STORM_APART_M;
            if (!apart) continue;
            float radius = (float) Math.sqrt(strong * (double) cellMetres * cellMetres / Math.PI);
            out.add(new Storm(x, z, Math.max(2_000f, Math.min(6_000f, radius))));
        }
        return out;
    }

    /**
     * B and A of block 2 in every cell of an n x n page (cell metres a cell, storms in metres from its corner): the way to the nearest
     * storm within 90 km (metres), A's fraction its radius / 32 km; 0, 0 without one. The first cell's B stands at out[first], cells
     * lie 4 apart and rows `row` apart.
     */
    public static void toStorms(java.util.List<Storm> storms, int n, float cell, float[] out, int first, int row) {
        final double reach = 90_000.0, side = (double) n * cell;
        // (those too far from the page to be the nearest anywhere on it left out)
        Storm[] by = new Storm[storms.size()];
        int count = 0;
        for (Storm s : storms) {
            double ox = Math.max(Math.max(-s.x, s.x - side), 0), oz = Math.max(Math.max(-s.z, s.z - side), 0);
            if (ox * ox + oz * oz < reach * reach) by[count++] = s;
        }
        float[] sx = new float[count];
        double[] dz2 = new double[count];
        for (int k = 0; k < count; k++) sx[k] = by[k].x;
        for (int j = 0; j < n; j++) {
            float z = (j + 0.5f) * cell;
            for (int k = 0; k < count; k++) {
                double dz = by[k].z - z;
                dz2[k] = dz * dz;
            }
            for (int i = 0; i < n; i++) {
                float x = (i + 0.5f) * cell;
                int best = -1;
                double nearest = reach * reach;
                for (int k = 0; k < count; k++) {
                    double dx = sx[k] - x, d = dx * dx + dz2[k];
                    if (d < nearest) {
                        nearest = d;
                        best = k;
                    }
                }
                int at = first + j * row + i * 4;
                out[at] = best < 0 ? 0f : by[best].x - x;
                out[at + 1] = best < 0 ? 0f : (float) Math.floor(by[best].z - z) + Math.min(0.95f, by[best].radius / 32_000f);
            }
        }
    }

    private static void blur(float[] f, int n) {
        float[] t = f.clone();
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                float sum = 0f, w = 0f;
                for (int y = -1; y <= 1; y++) {
                    for (int x = -1; x <= 1; x++) {
                        int ii = i + x, jj = j + y;
                        if (ii < 0 || jj < 0 || ii >= n || jj >= n) continue;
                        float k = (x == 0 ? 2f : 1f) * (y == 0 ? 2f : 1f);
                        sum += t[jj * n + ii] * k;
                        w += k;
                    }
                }
                f[j * n + i] = sum / w;
            }
        }
    }

    static float smoothstep(float a, float b, float x) {
        float t = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return t * t * (3f - 2f * t);
    }
}
