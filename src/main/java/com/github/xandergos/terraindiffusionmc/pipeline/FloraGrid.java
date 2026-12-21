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
    /**
     * Channels: model climate (t °C at the native elevation, tStd ×100, p mm, pCv %), landform (tpiS, tpiL, relief,
     * sea), smooth elevation (m), and the topographic indices of {@link TopoIndices}: wetness index ln(a / tan&beta;)
     * (NaN when unknown), LGM ice weight and the part of it freed last (0..1).
     */
    public static final int T = 0, TSTD = 1, P = 2, PCV = 3, TPI_S = 4, TPI_L = 5, RELIEF = 6, SEA = 7, ELEV = 8,
            TWI = 9, ICE = 10, FRESH = 11, CHANNELS = 12;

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
        return of(climate, terrain, elev, null, H, W);
    }

    /** {@link #of} with the topographic indices ({@link TopoIndices#CHANNELS}, H, W) at block resolution, or null. */
    static FloraGrid of(float[] climate, float[] terrain, float[] elev, float[] topo, int H, int W) {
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
                boolean tp = topo != null && topo.length >= TopoIndices.CHANNELS * n;
                g.data[TWI * plane + k] = tp ? topo[TopoIndices.TWI * n + idx] : Float.NaN;
                g.data[ICE * plane + k] = tp ? topo[TopoIndices.ICE * n + idx] : 0f;
                g.data[FRESH * plane + k] = tp ? topo[TopoIndices.FRESH * n + idx] : 0f;
            }
        }
        return g;
    }

    // ---- planet worlds: tiles joined from other tiles (over a pole, at the seam) keep a climate grid ----

    private void copyRow(FloraGrid from, int fromGz, int toGz) {
        int plane = nx * nz, fplane = from.nx * from.nz;
        for (int ch = 0; ch < CHANNELS; ch++) {
            System.arraycopy(from.data, ch * fplane + fromGz * from.nx, data, ch * plane + toGz * nx, nx);
        }
    }

    /** The grid of a tile read in mirror row order (to the grid's 4-block step). */
    FloraGrid flipRows() {
        FloraGrid g = new FloraGrid(nx, nz);
        for (int gz = 0; gz < nz; gz++) g.copyRow(this, nz - 1 - gz, gz);
        return g;
    }

    /** The grid of tiles stacked north to south; {@code heights} are their rows. Null when a part has none. */
    static FloraGrid stackRows(FloraGrid[] parts, int[] heights) {
        int H = 0;
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] == null || parts[i].nx != parts[0].nx) return null;
            H += heights[i];
        }
        FloraGrid g = new FloraGrid(parts[0].nx, H / STEP + 1);
        for (int gz = 0; gz < g.nz; gz++) {
            int r = Math.min(H - 1, gz * STEP), k = 0;
            while (r >= heights[k]) r -= heights[k++];
            g.copyRow(parts[k], Math.min(parts[k].nz - 1, (r + STEP / 2) / STEP), gz);
        }
        return g;
    }

    /** {@code a} fading into {@code b} from the west edge to the east edge, as the seam's ground does. */
    static FloraGrid fadeColumns(FloraGrid a, FloraGrid b) {
        if (a == null || b == null) return a != null ? a : b;
        if (a.nx != b.nx || a.nz != b.nz) return a;
        FloraGrid g = new FloraGrid(a.nx, a.nz);
        int plane = a.nx * a.nz;
        for (int gx = 0; gx < a.nx; gx++) {
            float t = a.nx > 1 ? gx / (float) (a.nx - 1) : 0f;
            float w = 1 - t * t * (3 - 2 * t);
            for (int ch = 0; ch < CHANNELS; ch++) {
                for (int gz = 0; gz < a.nz; gz++) {
                    int k = ch * plane + gz * a.nx + gx;
                    g.data[k] = w * a.data[k] + (1 - w) * b.data[k];
                }
            }
        }
        return g;
    }
}
