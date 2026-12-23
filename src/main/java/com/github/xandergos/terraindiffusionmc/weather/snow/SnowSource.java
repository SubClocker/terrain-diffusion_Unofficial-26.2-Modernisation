package com.github.xandergos.terraindiffusionmc.weather.snow;

/**
 * Snow on the ground, for whoever needs it: walking and wind, the weather display, rivers that want melt water. The one
 * door to the snow whichever model runs: SNOW-17 ({@link Snowpack}, under {@code weather.physics=legacy}) or the physical
 * weather's own energy-balance snow ({@link PhysicalSnow}). Get the current one from {@link Snowpack#source()}.
 */
public interface SnowSource {
    /** What lies at a place; reused by callers that ask often. */
    final class Snow {
        /** Mean depth (m), water in it (mm) and share of the ground it covers (0..1). */
        public float depthM, sweMm, cover;
        /** Rain and melt water leaving the snow for the soil and the rivers (mm/h); only what comes out of snow. */
        public float meltMmH;

        public void clear() {
            depthM = sweMm = cover = meltMmH = 0f;
        }
    }

    /**
     * The snow on level open ground at world metres (xM, zM) and a height above the sea (m). Any thread; never computes
     * anything, so it is false (and {@code out} bare) where the snow is not known yet, which asking makes known shortly.
     */
    boolean at(double xM, double zM, double altitudeM, Snow out);

    /** No snow anywhere. */
    SnowSource NONE = (xM, zM, altitudeM, out) -> {
        out.clear();
        return false;
    };
}
