package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.weather.core.AirOut;
import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;
import com.github.xandergos.terraindiffusionmc.weather.snow.SnowSource;
import com.github.xandergos.terraindiffusionmc.weather.snow.SnowTime;
import com.github.xandergos.terraindiffusionmc.weather.snow.Snowpack;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import net.minecraft.server.level.ServerLevel;

/** What the snowpack ({@code weather.snow}) takes from the weather and gives back to it; reads only, any thread. */
public final class SnowWeather {
    private SnowWeather() {
    }

    /** Today's weather model, or null while regional weather does not run. */
    public static WeatherModel model() {
        return WeatherService.model();
    }

    /**
     * The climate at world metres, for the snowpack's points; null while not all of it is solved (it is asked for, and
     * comes shortly). Never runs a terrain model on the calling thread.
     */
    public static WeatherModel.Place place(double xM, double zM) {
        double cellM = HydroNetwork.CELL * WorldPipelineModelConfig.nativeResolution();
        int a0 = (int) Math.floor(zM / cellM - 0.5), b0 = (int) Math.floor(xM / cellM - 0.5);
        boolean solved = true;
        for (int da = 0; da <= 1; da++) {
            for (int db = 0; db <= 1; db++) {
                if (LocalTerrainProvider.peekClimate(a0 + da, b0 + db) == null) {
                    LocalTerrainProvider.requestClimate(a0 + da, b0 + db);
                    solved = false;
                }
            }
        }
        if (!solved) return null;
        WeatherModel.Climate c = WeatherService.legacyClimate();
        float t = c.temperature(xM, zM), h = c.elevation(xM, zM);
        if (Float.isNaN(t) || Float.isNaN(h)) return null;
        return WeatherModel.place(xM, zM, c.precipitation(xM, zM), t, h, c.temperatureStd(xM, zM), c.precipitationCv(xM, zM));
    }

    /** The moment the snowpack stands at: the weather's own monotonic clock ({@link WeatherClock}) with date and game time. */
    public static SnowTime now(ServerLevel overworld) {
        WeatherClock c = WeatherClock.current();
        if (c == null) c = overworld.getDataStorage().computeIfAbsent(WeatherClock.TYPE);
        long gt = overworld.getGameTime();
        return SnowTime.of(Math.max(c.seconds() * 20.0, gt), overworld.getOverworldClockTime(), gt);
    }

    /** The weather over a point as players have it now (simulation and {@code /weather} included): rain level, K, m/s. */
    public static boolean sky(double xM, double zM, long clock, long gameTime, float[] out) {
        if (!WeatherService.isActive()) return false;
        double mpb = WeatherService.metresPerBlock();
        WeatherModel.Sample s = WeatherService.sampleAt(xM / mpb, zM / mpb, gameTime, SolarTime.dayPhase(clock));
        out[0] = s.rain();
        out[1] = s.tempAnomaly();
        out[2] = (float) Math.hypot(s.windU(), s.windV());
        return !Float.isNaN(out[0]) && !Float.isNaN(out[1]) && !Float.isNaN(out[2]);
    }

    /** Whether the physical weather with its own snow drives the world. */
    public static boolean physical() {
        return WeatherService.isActive() && WeatherService.physical();
    }

    /** Whether it is a southern place on a planet, where the sun stands in the north. */
    public static boolean south(double zM) {
        double lat = WorldPlanet.latitudeAtMetres(zM);
        return !Double.isNaN(lat) && lat < 0;
    }

    /** The snow on the ground at a point into the weather's answer for it (today's weather has none of its own). */
    static void fill(AirOut o, double xM, double zM, double altitudeM) {
        if (!Snowpack.on()) return;
        SnowSource.Snow s = new SnowSource.Snow();
        if (Snowpack.source().at(xM, zM, altitudeM, s)) {
            o.snowDepthM = s.depthM;
            o.sweMm = s.sweMm;
        }
    }
}
