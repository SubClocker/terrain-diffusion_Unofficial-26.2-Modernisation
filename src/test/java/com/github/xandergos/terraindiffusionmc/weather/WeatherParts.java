package com.github.xandergos.terraindiffusionmc.weather;

import java.util.ArrayList;
import java.util.List;

/** The regional weather over made-up ground, for the golden check: a wavy coast, a mountain ridge, an island. */
public final class WeatherParts {
    /**
     * The state on a grid of points after some steps of 5 game seconds around two players (the first spins the ground up), with the
     * rules used by default or the physical columns ({@code weather.stage.4} to {@code 6}).
     */
    public static Object run(long seed, int steps, double doy, boolean physical) {
        WeatherSim.Ground ground = new WeatherSim.Ground() {
            @Override
            public float elevation(double x, double z) {
                double e = Math.max(-200, Math.min(400, (30000 * Math.sin(z / 90000.0) - x) / 50.0));
                double ridge = 1800 * Math.exp(-Math.pow((x + 150000) / 25000.0, 2)) * (0.7 + 0.3 * Math.cos(z / 60000.0));
                double island = 1400 * Math.exp(-(Math.pow((x - 120000) / 9000.0, 2) + Math.pow((z - 40000) / 9000.0, 2)));
                return (float) Math.max(e + ridge, island > 50 ? island : -1e9);
            }

            @Override
            public float temperature(double x, double z) {
                return elevation(x, z) > 0 ? (float) (9 + 4 * Math.sin(z / 200000.0)) : 14f;
            }

            @Override
            public float precipitation(double x, double z) {
                return (float) (900 + 500 * Math.sin(x / 130000.0));
            }

            @Override
            public float temperatureStd(double x, double z) {
                return 700f;
            }

            @Override
            public float precipitationCv(double x, double z) {
                return 30f;
            }
        };
        WeatherSim sim = new WeatherSim(new WeatherModel(seed), ground);
        WeatherSim.STAGE4 = WeatherSim.STAGE5 = WeatherSim.STAGE6 = physical;
        WeatherSim.applyStages();
        double t = 40000;
        for (int k = 0; k < steps; k++) {
            // the second player travels, so that tiles come and go
            sim.step(List.of(new double[]{0, 0}, new double[]{-90000 + 3000.0 * k, 60000}), t, 0.6f + 0.001f * k, doy + k * 5 / 1200.0, 5.0);
            t += 5;
        }
        List<Object> out = new ArrayList<>();
        for (int i = -40; i < 40; i++)
            for (int j = -40; j < 40; j++) {
                double x = i * 5300.0, z = j * 4900.0;
                out.add(sim.sample(x, z));
                out.add(sim.probe(x, z));
                float[] f = new float[WeatherSim.NS];
                if (sim.snapshot() != null) for (int n = 0; n < f.length; n++) f[n] = sim.snapshot().field(x, z, n);
                out.add(f);
            }
        WeatherSim.readStages();
        return out;
    }

    private WeatherParts() {
    }
}
