package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Self-checking test (run its main with a folder for a game, which is made if need be; {@code gradle mountainAirCheck}): the wind brings a summit of 4,500 m the air of the
 * land around, 3,700 m lower. In a 1:1 world it has to arrive as cold as that height makes it. Without that it is some 20 degrees too warm, as in ordinary worlds,
 * which has to be found too: else the check sees nothing.
 */
public final class MountainAirCheck {
    private static final double X = 15_563_832, Z = 4_106_015;

    public static void main(String[] a) throws Exception {
        com.github.xandergos.terraindiffusionmc.pipeline.StandInModels.files(Path.of(a[0]));
        var game = Class.forName("com.github.xandergos.terraindiffusionmc.pipeline.BehindCheck").getDeclaredMethod("game", Path.class);
        game.setAccessible(true);
        game.invoke(null, Path.of(a[0]));
        Field cs = WorldScaleManager.class.getDeclaredField("currentScale");
        cs.setAccessible(true);
        cs.set(null, WorldScaleManager.METRE);
        ContinentSize.set(ContinentSize.EARTH);
        WorldPlanet.set(WorldPlanet.CURRENT, ContinentSize.EARTH, WorldScaleManager.METRE);
        float mended = off(true, 0, 3), before = off(false, 0, 3), late = off(true, 20, 34);
        boolean good = Math.abs(mended) < 5, sees = before > 12, follows = Math.abs(late) < 5;
        System.out.printf(Locale.ROOT, "%s in a 1:1 world the air on the summit is %.1f degrees off what the large-scale weather wants there (5 allowed)%n", good ? "PASS" : "FAIL", mended);
        System.out.printf(Locale.ROOT, "%s carried without its height it is found out: %.1f degrees off%n", sees ? "PASS" : "FAIL", before);
        System.out.printf(Locale.ROOT, "%s where the climate is known only after a while the air follows it: %.1f degrees off%n", follows ? "PASS" : "FAIL", late);
        System.exit(good && sees && follows ? 0 : 1);
    }

    /** By how much the day's air on the summit is warmer than the large-scale weather there after so many steps; the ground is known from step {@code from} on. */
    private static float off(boolean exact, int from, int steps) {
        int[] at = {0};
        ExactPlaces.set(exact);
        WeatherModel model = new WeatherModel(1669759442707265981L);
        WeatherSim.Ground land = new WeatherSim.Ground() {
            @Override
            public float elevation(double x, double z) {
                return at[0] < from ? Float.NaN : height(x, z);
            }

            private float height(double x, double z) {
                double d = Math.hypot(x - X, z - Z) / 40_000;
                return (float) (800 + 3700 * Math.exp(-d * d / 2));
            }

            @Override
            public float temperature(double x, double z) {
                return at[0] < from ? Float.NaN : 16f - 0.0059f * height(x, z);
            }

            @Override
            public float precipitation(double x, double z) {
                return at[0] < from ? Float.NaN : 700f;
            }
        };
        WeatherSim sim = new WeatherSim(model, land);
        for (int k = 1; k <= steps; k++) {
            at[0] = k;
            sim.step(List.of(new double[]{X, Z}), 5 * k, 0.25f, 5, 5);
        }
        WeatherModel.Sample s = sim.sample(X, Z);
        float h = land.elevation(X, Z);
        WeatherModel.Sample wanted = model.forcing(X, Z, 5 * steps, 700f, land.temperature(X, Z), h, 0f, h, 0.25f, Float.NaN, Float.NaN, 5).sample();
        return s.tempAnomaly() - s.diurnal() - (wanted.tempAnomaly() - wanted.diurnal());
    }
}
