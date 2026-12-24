package com.github.xandergos.terraindiffusionmc.far;

import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.weather.SnowWeather;
import com.github.xandergos.terraindiffusionmc.weather.snow.SnowSource;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * How much of the distant ground is white, at one moment and around one place. Out to {@link #NEAR_M} it is the snow the
 * mod works out for every place anyway ({@link SnowSource}), so the land goes on as white as the ground in front of it.
 * Every question there keeps a point of that model alive, so farther out the day's mean temperature has to do, as on the
 * explorer's satellite map: it knows the cold of the season and of the height, but not how long the snow has been lying (in
 * spring the snow line is lower than it says). One thread at a time.
 */
public final class FarSnow {
    /** Metres out to which the model is asked, and over which its word fades into the estimate. */
    static final double NEAR_M = 30_000, FADE_M = 8_000;
    /** The model is asked at places so far apart (half as far as its own points) and at such heights (its own). */
    private static final double GRID_M = 1920, BAND_M = 100;
    private static final int SIDE = 2 * (int) Math.ceil(NEAR_M / GRID_M) + 3, BANDS = 96;
    private static final double LAPSE = 0.0065;

    private final SnowSource source;
    private final double x0, z0, xM, zM, doy;
    /** Share of the ground covered at the grid's places, by height; NaN: not asked yet, below 0: not known. */
    private final float[][] lies = new float[SIDE * SIDE][];
    private final SnowSource.Snow snow = new SnowSource.Snow();
    /** The day's temperature at sea level in the cells of coarse tiles. */
    private final Map<Long, float[]> cold = new HashMap<>();

    /** Around world metres (xM, zM), on a day of the year (0..365). */
    public FarSnow(SnowSource source, double xM, double zM, double doy) {
        this.source = source;
        this.xM = xM;
        this.zM = zM;
        this.doy = doy;
        x0 = (Math.floor(xM / GRID_M) - SIDE / 2) * GRID_M;
        z0 = (Math.floor(zM / GRID_M) - SIDE / 2) * GRID_M;
    }

    /**
     * Share of level open ground that is white, 0..1.
     *
     * @param h        metres over the sea
     * @param seaLevel the day's temperature there, taken down to the sea ({@link #seaLevel})
     */
    public double cover(double x, double z, double h, double seaLevel) {
        double expected = Double.isNaN(seaLevel) ? 0 : smooth(-1, -6, seaLevel - LAPSE * h);
        double d = Math.hypot(x - xM, z - zM);
        if (d >= NEAR_M) return expected;
        double known = known(x, z, h);
        return Double.isNaN(known) ? expected : known + (expected - known) * smooth(NEAR_M - FADE_M, NEAR_M, d);
    }

    private double known(double x, double z, double h) {
        double u = (x - x0) / GRID_M, v = (z - z0) / GRID_M, b = Math.max(0, Math.min(BANDS - 1.001, h / BAND_M));
        int i = (int) u, j = (int) v, k = (int) b;
        double sum = 0;
        for (int q = 0; q < 8; q++) {
            double w = ((q & 1) == 0 ? 1 - u + i : u - i) * ((q & 2) == 0 ? 1 - v + j : v - j) * ((q & 4) == 0 ? 1 - b + k : b - k);
            if (w < 1e-9) continue;
            float c = at(i + (q & 1), j + (q >> 1 & 1), k + (q >> 2));
            if (c < 0) return Double.NaN;
            sum += w * c;
        }
        return sum;
    }

    private float at(int i, int j, int k) {
        float[] column = lies[j * SIDE + i];
        if (column == null) Arrays.fill(column = lies[j * SIDE + i] = new float[BANDS], Float.NaN);
        if (Float.isNaN(column[k])) column[k] = source.at(x0 + i * GRID_M, z0 + j * GRID_M, k * BAND_M, snow) ? Math.max(0, Math.min(1, snow.cover)) : -1;
        return column[k];
    }

    /** The day's mean temperature (deg C) in the cells of a coarse tile, taken down to the sea's level; null where the tile has no climate. */
    public float[] seaLevel(long id, FarTile tile, double firstZM, double cellM) {
        if (tile.climate() == null) return null;
        return cold.computeIfAbsent(id, k -> {
            float[] mean = tile.climate().mean(), swing = tile.climate().swing(), out = new float[mean.length];
            for (int p = 0; p < out.length; p++) {
                boolean south = SnowWeather.south(firstZM + (p / tile.side() + 0.5) * cellM);
                double d = south ? (doy + 182.5) % 365 : doy;
                out[p] = (float) (mean[p] + swing[p] * Season.annualShape(d, Seasons.coldestDoy(swing[p])) + LAPSE * Math.max(0, tile.metres()[p]));
            }
            return out;
        });
    }

    private static double smooth(double a, double b, double x) {
        double t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }
}
