package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * The climate and landform of a tile, kept for the vegetation (plants by species, see
 * {@code worldgen.flora.FloraFeature}) on a coarse grid: every {@link #STEP} blocks, edges included
 * ({@code (W / STEP + 1)} points per row). The values are the classifier's inputs as the model gives them
 * (the four climate channels and the four landform channels) and the smooth elevation they belong to;
 * the vegetation applies the classifier's own noise and corrections to them, so plants and biomes read
 * the same climate. Climate is smooth (kilometre cells), so a 4-block grid loses nothing.
 *
 * <p>Computed for every tile from arrays the tile generation already holds; nothing else reads it, so it
 * changes no terrain and no biome.
 */
public final class FloraGrid {
    public static final int STEP = 4;
    /** Channels: model climate (t °C at the native elevation, tStd ×100, p mm, pCv %), landform (tpiS, tpiL, relief, sea), smooth elevation (m). */
    public static final int T = 0, TSTD = 1, P = 2, PCV = 3, TPI_S = 4, TPI_L = 5, RELIEF = 6, SEA = 7, ELEV = 8, CHANNELS = 9;

    /** Grid points per row and per column. */
    public final int nx, nz;
    /** Channel-major: {@code data[(c * nz + gz) * nx + gx]}. */
    public final float[] data;

    private FloraGrid(int nx, int nz) {
        this.nx = nx;
        this.nz = nz;
        this.data = new float[CHANNELS * nx * nz];
    }

    public float at(int c, int gx, int gz) {
        return data[(c * nz + gz) * nx + gx];
    }

    /**
     * @param climate the tile's climate at block resolution, (4, H, W) row-major; may be null
     * @param terrain the landform channels, (4, H, W); may be null
     * @param elev    smooth elevation (m), (H, W)
     * @return null when the tile has no climate
     */
    static FloraGrid of(float[] climate, float[] terrain, float[] elev, int H, int W) {
        int n = H * W;
        if (climate == null || climate.length < 4 * n || elev == null) return null;
        FloraGrid g = new FloraGrid(W / STEP + 1, H / STEP + 1);
        for (int gz = 0; gz < g.nz; gz++) {
            int r = Math.min(H - 1, gz * STEP);
            for (int gx = 0; gx < g.nx; gx++) {
                int c = Math.min(W - 1, gx * STEP);
                int idx = r * W + c, k = gz * g.nx + gx, plane = g.nx * g.nz;
                for (int ch = 0; ch < 4; ch++) g.data[ch * plane + k] = climate[ch * n + idx];
                for (int ch = 0; ch < 4; ch++) {
                    g.data[(TPI_S + ch) * plane + k] = terrain != null && terrain.length >= 4 * n ? terrain[ch * n + idx] : 0f;
                }
                g.data[ELEV * plane + k] = elev[idx];
            }
        }
        return g;
    }
}
