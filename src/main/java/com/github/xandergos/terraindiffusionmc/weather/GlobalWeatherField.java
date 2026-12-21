package com.github.xandergos.terraindiffusionmc.weather;

/**
 * The weather "now" anywhere in the world, for maps (the terrain explorer's live weather layers and its exports): a
 * read-only field of the surface weather at a place and the time the field holds. It is the one seam between the maps
 * and whatever computes the weather, so a better model can take over the maps without the maps changing.
 *
 * <p><b>Today</b> the explorer installs nothing and uses its own implementation of this interface
 * ({@code explorer.ExplorerWeather.Today}): the regional simulation ({@link WeatherSim}, read through
 * {@link WeatherRuntime#regional()}) where it holds tiles, the large-scale model ({@link WeatherModel}) everywhere else.
 *
 * <p><b>A whole-planet model</b> (the GCM being built in {@code weather.planet}) plugs in like this:
 * <ol>
 *   <li>implement this interface over its own published state (immutable snapshot, any thread, never block): fill
 *   {@link Point} from the GCM's grid at world metres (x, z) or, cheaper, at latitude/longitude
 *   ({@link #sampleLatLon}, the default converts to metres);</li>
 *   <li>return {@link #GCM} from {@link #source()} and {@code true} from {@link #global()};</li>
 *   <li>call {@link #install} when the GCM starts (server thread) and {@code install(null)} when it stops.</li>
 * </ol>
 * The explorer then reads the GCM for the globe and world maps and for exports, and still prefers the regional sim
 * where the sim holds tiles (finer cells); fields the GCM leaves NaN (e.g. pressure) fall back to "not modelled".
 */
public interface GlobalWeatherField {

    /** Where a point's values came from. */
    int NONE = 0, SIM = 1, MODEL = 2, GCM = 3;

    /** Cloud genera the maps name (WMO, after the dominant visible cloud). */
    int CLEAR = 0, CU = 1, SC = 2, ST = 3, NS = 4, CB = 5, AC = 6, AS = 7, CI = 8, CS = 9, FOG = 10;

    /** One place's surface weather. NaN where the source does not model a value. */
    final class Point {
        /** Air temperature at 2 m (degC). */
        public float t2C = Float.NaN;
        /** Wind at 10 m (m/s, x east, z south). */
        public float u10 = Float.NaN, v10 = Float.NaN;
        /** Cloud cover of the low, middle and high layers (0..1). */
        public float cloudLow, cloudMid, cloudHigh;
        /** Low cloud form: 0 heaped (cumulus) .. 0.5 stratocumulus .. 1 layer (stratus, nimbostratus). */
        public float form = 0.5f;
        /** Wave clouds (lenticular), 0..1. */
        public float lens;
        /** Fog at the ground, 0..1. */
        public float fog;
        /** Precipitation rate (mm/h). */
        public float precipMmH;
        /** Thunderstorm, 0..1. */
        public float thunder;
        /** {@code core.Thermo} precipitation type at the ground (NONE, RAIN, SNOW, SLEET_FREEZING, HAIL). */
        public int precipType;
        /** Relative humidity (0..1). */
        public float humidity = Float.NaN;
        /** Mean sea-level pressure (hPa); NaN when the source has none. */
        public float pressureHpa = Float.NaN;
        /** {@link #SIM}, {@link #MODEL}, {@link #GCM} or {@link #NONE}. */
        public int source;

        public void clear() {
            t2C = u10 = v10 = humidity = pressureHpa = Float.NaN;
            cloudLow = cloudMid = cloudHigh = lens = fog = precipMmH = thunder = 0f;
            form = 0.5f;
            precipType = 0;
            source = NONE;
        }
    }

    /** {@link #SIM}, {@link #MODEL} or {@link #GCM}: what this field mainly is. */
    int source();

    /** Whether it has values everywhere (a global model), not only near players. */
    boolean global();

    /** Game second the field holds. */
    double seconds();

    /** The overworld clock (ticks) the field holds: the calendar date and the hour. */
    long clock();

    /** Whether the field has a value at world metres (x, z) (a global field: everywhere). */
    boolean covers(double xM, double zM);

    /** Fills {@code out} at world metres (x, z); leaves {@code out.source = NONE} where it has nothing. Any thread. */
    void sample(double xM, double zM, Point out);

    /**
     * Fills {@code out} at a latitude and longitude (degrees) of a planet world. The default converts to world metres
     * (the planet's x is longitude, its z true north-south distance); a lat/lon model overrides it.
     */
    default void sampleLatLon(double latDeg, double lonDeg, Point out) {
        double mpb = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.metresPerBlock();
        double x = lonDeg / 360.0 * com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodBlocks() * mpb;
        double z = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.blockZOf(latDeg) * mpb;
        sample(x, z, out);
    }

    /** The installed global field, or null (then the maps use today's sim and model). */
    static GlobalWeatherField installed() {
        return Holder.field;
    }

    /** Installs a global field for the maps (null removes it). */
    static void install(GlobalWeatherField f) {
        Holder.field = f;
    }

    /** The cloud genus a map names for a point: the lowest layer that covers at least 15 % of the sky. */
    static int genus(Point p) {
        if (p.fog > 0.5f) return FOG;
        if (p.cloudLow >= 0.15f) {
            if (p.thunder > 0.25f) return CB;
            if (p.precipMmH > 0.5f && p.form > 0.55f && p.cloudLow > 0.6f) return NS;
            return p.form < 0.33f ? CU : p.form < 0.67f ? SC : ST;
        }
        if (p.cloudMid >= 0.15f) return p.cloudMid > 0.6f ? AS : AC;
        if (p.cloudHigh >= 0.15f) return p.cloudHigh > 0.6f ? CS : CI;
        return CLEAR;
    }

    /** Holds the installed field (an interface cannot have a mutable static field of its own). */
    final class Holder {
        private static volatile GlobalWeatherField field;

        private Holder() {
        }
    }
}
