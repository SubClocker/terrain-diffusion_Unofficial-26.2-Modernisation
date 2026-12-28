package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.farming.FarmModel;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How well the large-scale climate of a place suits farming villages, from the climate the terrain model is
 * conditioned on (one value per 7.68 km coarse cell, {@link LocalTerrainProvider#conditioningClimate}): pure,
 * deterministic per seed and cheap (no model runs), so settlement placement never generates terrain.
 *
 * <p>Livability is the product of:
 * <ul>
 *   <li><b>warmth</b>: a warmest month of 10-16 degC and up (cereals ripen) and a growing season (months above
 *   5 degC) of a quarter to over half the year, with a mild penalty for very hot annual means;</li>
 *   <li><b>water</b>: the moisture index P/PET 0.15-0.55 and up (deserts ~0), slightly less in the very wettest
 *   climates;</li>
 * </ul>
 * then multiplied by the <b>soil</b> the climate makes ({@link FarmModel#soilBaseFromClimate}: rich in temperate
 * sub-humid country, leached in the wet tropics, thin in the cold and the desert) and by an altitude penalty (none
 * below 3800 m, zero by 4700 m, an assumption). Water access, flatness and the biome of the actual site are judged later from the
 * terrain itself ({@link SettlementPlanner}).
 *
 * <p>That is a rule for grain. Where the summer is too cool for it people live from grass ({@link #herding}) and from
 * the sea ({@link #openWaterMonths}, {@link #fishingDensity}, {@link HarbourSites}). Both only fill in where grain
 * fails ({@link #warmth}), so farming country is the same with and without them.
 */
public final class SiteClimate {
    /** Coarse-cell climate supplier, replaceable for tools: {@code [elev m, T degC, BIO4 x100, P mm, BIO15 %]} of one cell. */
    public interface Source {
        float[] cell(int ci, int cj);
    }

    /** Default source: the world pipeline's conditioning climate (null before a world is loaded). */
    public static final Source WORLD = (ci, cj) -> {
        float[][] c = LocalTerrainProvider.conditioningClimate(ci, cj, ci + 1, cj + 1);
        return c == null ? null : new float[]{c[0][0], c[1][0], c[2][0], c[3][0], c[4][0]};
    };

    private static volatile Source source = WORLD;
    private static final ConcurrentHashMap<Long, float[]> CELLS = WorldCaches.kept(new ConcurrentHashMap<>());

    private SiteClimate() {
    }

    public static void setSource(Source s) {
        source = s;
        CELLS.clear();
    }

    public static void clear() {
        CELLS.clear();
    }

    /** Climate of a coarse cell, cached. */
    static float[] cell(int ci, int cj) {
        long k = ((long) ci << 32) ^ (cj & 0xffffffffL);
        float[] v = CELLS.get(k);
        if (v != null) return v;
        Home h = Home.now();
        v = source.cell(ci, cj);
        if (v == null) return null;
        if (CELLS.size() > 65536) CELLS.clear();
        return h.put(CELLS, k, v);
    }

    /**
     * The climate at block (x, z), bilinear between coarse cell centres: {elevation m, annual mean degC at that
     * elevation, warmest-month amplitude K, precipitation mm, P/PET}; null without a world. The elevation is the mean
     * of a few km, see {@link #atHeight} and {@link #lower}.
     *
     * @param cellBlocks width of a coarse cell in blocks (256 x scale)
     */
    public static float[] at(double x, double z, int cellBlocks) {
        double fx = x / cellBlocks - 0.5, fz = z / cellBlocks - 0.5;
        int cj = (int) Math.floor(fx), ci = (int) Math.floor(fz);
        double tx = fx - cj, tz = fz - ci;
        float[] a = cell(ci, cj), b = cell(ci, cj + 1), c = cell(ci + 1, cj), d = cell(ci + 1, cj + 1);
        if (a == null || b == null || c == null || d == null) return null;
        float[] m = new float[5];
        for (int k = 0; k < 5; k++)
            m[k] = (float) ((a[k] * (1 - tx) + b[k] * tx) * (1 - tz) + (c[k] * (1 - tx) + d[k] * tx) * tz);
        float amp = (float) (Math.max(0f, m[2]) / 100f * Math.sqrt(2.0));
        float p = Math.max(0f, m[3]);
        return new float[]{m[0], m[1], amp, p, Seasons.humidityIndex(p, m[1])};
    }

    /** A climate from {@link #at} on ground of another height: 6.5 K colder for every km higher. */
    public static float[] atHeight(float[] c, float elev) {
        if (c == null) return null;
        float t = c[1] + LAPSE * (Math.max(0f, c[0]) - Math.max(0f, elev));
        return new float[]{elev, t, c[2], c[3], Seasons.humidityIndex(c[3], t)};
    }

    /**
     * The climate of the lower ground round (x, z), where people settle: the mean of the lowest quarter of the land
     * within {@code half} blocks each way, as far as the smooth conditioning field shows it (the general fall of the
     * land and the shore, not the valleys inside a cell).
     */
    static float[] lower(double x, double z, int cellBlocks, int half) {
        float[] c = at(x, z, cellBlocks);
        if (c == null || c[0] <= 0f) return c;
        float lo = c[0], hi = c[0];
        for (int k = 0; k < 4; k++) {
            float[] e = at(x + ((k & 1) == 0 ? -half : half), z + ((k & 2) == 0 ? -half : half), cellBlocks);
            if (e == null) continue;
            lo = Math.min(lo, e[0]);
            hi = Math.max(hi, e[0]);
        }
        lo = Math.max(0f, lo);
        return atHeight(c, Math.min(c[0], lo + (hi - lo) / 8f));
    }

    /**
     * What grows on ground of height {@code elev} (m) in a climate from {@link #at}: grain and hay, each 0 (none) to 1
     * (safe every year), and the warmest month (degC). Barley is the only grain below about 13 degC.
     */
    public record Growth(float grain, float hay, float warmMonth) {
    }

    public static Growth growth(float[] c, float elev) {
        if (c == null) return new Growth(1f, 1f, 18f);
        float[] g = atHeight(c, elev);
        return new Growth(warmth(g[1], g[2]) * smooth(g[4], 0.15f, 0.55f), hay(g), g[1] + g[2]);
    }

    /** How far grain ripens, 0..1: a warmest month of 10-16 degC and up and a growing season of a quarter to half the year. */
    static float warmth(float t, float amp) {
        float season;
        if (amp < 0.5f) season = t > 5f ? 1f : 0f;
        else season = (float) (Math.acos(Math.max(-1f, Math.min(1f, (5f - t) / amp))) / Math.PI);
        return smooth(t + amp, 10f, 16f) * smooth(season, 0.25f, 0.55f);
    }

    /** Suitability 0..1 of a climate from {@link #at} (0 at sea, on ice, in desert interiors and high mountains). */
    public static float suitability(float[] c) {
        if (c == null) return 0f;
        float elev = c[0], t = c[1], amp = c[2], hi = c[4];
        if (elev < -30f) return 0f;
        float warmth = warmth(t, amp) * (1f - 0.45f * smooth(t, 26f, 32f));
        float water = smooth(hi, 0.15f, 0.55f) * (1f - 0.35f * smooth(hi, 2.5f, 5f));
        float soil = FarmModel.soilBaseFromClimate(t, hi);
        float alt = 1f - smooth(elev, 3800f, 4700f);
        return (float) Math.sqrt(warmth * water) * (0.3f + 0.7f * soil) * alt;
    }

    // ------------------------------------------------------------------ grass and sea

    /** Metres of air a degree takes (K per m) between the ground of the conditioning field and the shore. */
    private static final float LAPSE = 0.0065f;

    /** Mean temperature (degC) at sea level, from {@link #at}. */
    static float shoreMean(float[] c) {
        return c[1] + LAPSE * Math.max(0f, c[0]);
    }

    /** Degree-days above 5 degC in a year whose daily mean follows a sine of half-range {@code amp} about {@code t}. */
    static float growingDegreeDays(float t, float amp) {
        double need = 5.0 - t;
        if (amp < 0.1f) return (float) (365 * Math.max(0, -need));
        double th = Math.acos(Math.max(-1, Math.min(1, need / amp)));
        return (float) (365 / Math.PI * (amp * Math.sin(th) - need * th));
    }

    /**
     * How well a climate from {@link #at} keeps stock through the year on grass and hay, 0..{@value #HERDING_BEST},
     * where grain does not ripen. The hamlets in a stretch of land ({@code SettlementIndex.accept}, this to the power of
     * 1.5) grow in step with {@link #hay}.
     */
    static float herding(float[] c) {
        if (c == null || c[0] < -30f) return 0f;
        return HERDING_BEST * (float) Math.pow(hay(c), 2 / 3.0) * smooth(warmth(c[1], c[2]), 0.75f, 0.25f) * (1f - smooth(c[0], 4000f, 5200f));
    }

    /**
     * How far grass makes hay for the winter in a climate from {@link #at}, 0..1: nothing below 200 degree-days above
     * 5 degC a year, all from 500, evenly in between. Assumed limits, set by eye between coasts known for their sheep and
     * coasts without any; not from a checked source.
     */
    static float hay(float[] c) {
        return Math.max(0f, Math.min(1f, (growingDegreeDays(c[1], c[2]) - 200f) / 300f)) * smooth(c[4], 0.3f, 0.7f);
    }

    /** The best {@link #herding}: hamlets twice as far apart as villages in the best farmland. */
    static final float HERDING_BEST = 0.4f;

    /** Months of the year with air above the freezing point of sea water (-1.8 degC): about how long a bay is open. */
    static float openWaterMonths(float t0, float amp) {
        if (amp < 0.1f) return t0 > -1.8f ? 12f : 0f;
        return (float) (12 / Math.PI * Math.acos(Math.max(-1f, Math.min(1f, (-1.8f - t0) / amp))));
    }

    /**
     * Settlements by the sea per km of coast (as the crow flies), from {@link #at}: {@link #fishingDensity} on cold
     * coasts; where grain ripens a harbour lives from trade, fish and the fields behind it together, so there is one in
     * 18 km on fertile coasts, besides the harbour towns, and one in 90 km where the land behind gives nothing. Assumed densities.
     */
    static float harbourDensity(float[] c) {
        if (c == null) return 0f;
        float[] shore = atHeight(c, 0f);
        float grain = warmth(shore[1], shore[2]);
        return fishingDensity(c) + grain * (0.2f + 0.8f * smooth(suitability(shore), 0f, 0.5f)) / 18f;
    }

    /** Whether people by the sea in a climate from {@link #at} have fields as well. */
    static boolean grainByTheSea(float[] c) {
        if (c == null) return false;
        float[] shore = atHeight(c, 0f);
        return warmth(shore[1], shore[2]) >= 0.35f;
    }

    /**
     * {@link #suitability} of the land by a river of {@code flow} m3/s: a large river waters fields where rain fails, as
     * the Nile does.
     */
    static float riverside(float[] c, float flow) {
        if (c == null) return 0f;
        float wet = 0.6f * smooth(flow, 5f, 60f);
        return suitability(c[4] >= wet ? c : new float[]{c[0], c[1], c[2], c[3], wet});
    }

    /**
     * Fishing and hunting settlements per km of a cold coast (as the crow flies), from {@link #at}, where grain does
     * not ripen. One in 12-13 km with 8 months of open water, 25 km with 5.5, 45 km with 4.6, 90 km with 3.9, nearly
     * none below 3 months; and none where the warmest month stays below 3 degC. Assumed densities, not from a checked
     * source.
     */
    static float fishingDensity(float[] c) {
        if (c == null) return 0f;
        float t0 = shoreMean(c), amp = c[2];
        float open = smooth(openWaterMonths(t0, amp), 2.8f, 9f);
        return (float) Math.pow(open, 0.8) / 12f * smooth(t0 + amp, 3f, 7f) * (1f - warmth(t0, amp));
    }

    /**
     * Coarse relief (m per km): the elevation gradient of the conditioning field across one coarse cell each way. The
     * conditioning field is smooth (a cell is 7.7 km of world at every scale), so this only separates mountain and
     * hill country from plains and broad valleys; the planner still checks the real slopes.
     */
    public static float relief(double x, double z, int cellBlocks) {
        float[] e = at(x + cellBlocks, z, cellBlocks), w = at(x - cellBlocks, z, cellBlocks);
        float[] n = at(x, z - cellBlocks, cellBlocks), s = at(x, z + cellBlocks, cellBlocks);
        if (e == null || w == null || n == null || s == null) return 0f;
        double km = 2.0 * 7.68;   // a coarse cell (256 x scale blocks) is 7.68 km of world at every scale
        double gx = (e[0] - w[0]) / km, gz = (s[0] - n[0]) / km;
        return (float) Math.hypot(gx, gz);
    }

    /** Relief factor 0.15..1 for {@link #relief}: 1 below 8 m/km, 0.15 above 40 m/km. */
    public static float flatness(float relief) {
        return 1f - 0.85f * smooth(relief, 8f, 40f);
    }

    /**
     * Full suitability of a place: climate and soil ({@link #suitability}) of the lower ground within {@code half}
     * blocks times the relief factor.
     */
    public static float suitabilityAt(double x, double z, int cellBlocks, int half) {
        float s = suitability(lower(x, z, cellBlocks, half));
        return s <= 0f ? 0f : s * flatness(relief(x, z, cellBlocks));
    }

    /** Relief factor for grazing: slopes that no plough can use still feed sheep. */
    static float pasture(float relief) {
        return 1f - 0.6f * smooth(relief, 8f, 60f);
    }

    /** {@link #herding} on the lower ground within {@code half} blocks of a place, times its relief factor. */
    static float herdingAt(double x, double z, int cellBlocks, int half) {
        float h = herding(lower(x, z, cellBlocks, half));
        return h <= 0f ? 0f : h * pasture(relief(x, z, cellBlocks));
    }

    /** Suitability class for statistics: 0 none (<0.05), 1 poor, 2 fair, 3 good, 4 excellent. */
    public static int suitabilityClass(float s) {
        return s < 0.05f ? 0 : s < 0.25f ? 1 : s < 0.45f ? 2 : s < 0.65f ? 3 : 4;
    }

    static float smooth(float x, float a, float b) {
        float u = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return u * u * (3 - 2 * u);
    }
}
