package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * Self-checking test of the sea's depth in blocks ({@link SeaDepth}); run its main, a moment. For every whole metre and every scale:
 * worlds made before {@link WorldSeaDepth} have the floor they had, to the last bit; in new ones the floor always falls, by no
 * more than a block a metre, is nowhere higher than in older worlds, has its true depth down to 75 m, ends at the same depth
 * and stays above the bottom of the world; worlds of 15 and 30 m to a block are the same in both. The height for the far view
 * agrees with the blocks. A world without the number, or made with the option off, is an older one. Argument: an empty folder
 * to play in, where stand-ins are put for the files of the terrain models.
 */
public final class SeaDepthCheck {
    private static final int DEEPEST = 11_000, TRUE_TO = 75;
    private static int bad;

    private static void say(boolean good, String text, Object... a) {
        if (!good) bad++;
        System.out.println((good ? "ok    " : "FAIL  ") + String.format(Locale.ROOT, text, a));
    }

    /** The height of the sea's floor as it was written before there were two. */
    private static int before(int metres, int sea) {
        return (int) (-Math.sqrt(Math.abs(metres) + 10) + Math.sqrt(10.0)) - 1 + sea;
    }

    private static int y(int metres, int scale) {
        return HeightConverter.convertToMinecraftHeight((short) metres, scale);
    }

    /** The loader's folders, with what is asked of the terrain models here: 30 m to a pixel. */
    private static void game(Path dir) throws Exception {
        Path models = Files.createDirectories(dir.resolve("terrain-diffusion-models")), config = Files.createDirectories(dir.resolve("config"));
        Files.writeString(config.resolve("terrain-diffusion-mc.properties"), "validate_model=false\n");
        for (String n : new String[]{"base_model.onnx", "coarse_model.onnx", "decoder_model.onnx", "pipeline_data.json"})
            if (!Files.exists(models.resolve(n))) Files.createFile(models.resolve(n));
        Files.writeString(models.resolve("world_pipeline_config.json"), """
                {"coarse_means": [0, 0, 0, 0, 0, 0], "coarse_stds": [1, 1, 1, 1, 1, 1], "coarse_pooling": 1, "cond_snr": [0.5, 0.5, 0.5, 0.5, 0.5],
                 "frequency_mult": [1, 1, 1, 1, 1], "latent_compression": 8, "native_resolution": 30, "residual_mean": 0, "residual_std": 1}
                """);
        Class<?> loader = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object it = loader.getField("INSTANCE").get(null);
        Method m = loader.getDeclaredMethod("setGameDir", Path.class);
        m.setAccessible(true);
        m.invoke(it, dir);
        Field f = loader.getDeclaredField("configDir");
        f.setAccessible(true);
        f.set(it, config);
    }

    public static void main(String[] args) throws Exception {
        game(Path.of(args[0]));
        HeightConverter.clearWorldLimits();
        int[][] old = new int[9][DEEPEST + 1];
        int other = 0, land = 0, far = 0, tested = 0;
        for (int s = 1; s <= 8; s++) {
            int sea = HeightConverter.defaultSeaLevelForScale(s);
            WorldSeaDepth.set(WorldSeaDepth.ROOT);
            for (int m = -32768; m < 0; m++) if (y(m, s) != before(m, sea)) other++;
            for (int d = 0; d <= DEEPEST; d++) old[s][d] = y(-d, s);
            for (double d = 0.01; d < DEEPEST; d *= 1.003, tested++)
                if (HeightConverter.blocksOverSea(-d, s) != Math.sqrt(10.0) - Math.sqrt(10 + d) - 0.5) far++;
            int[] up = new int[10_001];
            for (int m = 0; m <= 10_000; m++) up[m] = y(m, s);
            WorldSeaDepth.set(WorldSeaDepth.TRUE_SHALLOWS);
            for (int m = 0; m <= 10_000; m++) if (y(m, s) != up[m]) land++;
        }
        say(other == 0, "older worlds: of 32,768 depths at 8 scales %d lie on another block than before", other);
        say(far == 0, "older worlds: the far view's floor differs in %d of %d places", far, tested);
        say(land == 0, "land: %d heights at 8 scales differ between older and new worlds", land);

        for (int s = 1; s <= 8; s++) {
            int sea = HeightConverter.defaultSeaLevelForScale(s), up = 0, big = 0, high = 0, untrue = 0, apart = 0, same = 0, view = 0, most = 0, mostAt = 0;
            double m = 30.0 / s;
            for (int d = 1; d <= DEEPEST; d++) {
                int here = y(-d, s), last = d == 1 ? y(0, s) - 1 : y(-d + 1, s);
                if (here > last) up++;
                if (last - here > 1) big++;
                if (here > old[s][d]) high++;
                if (here == old[s][d]) same++;
                if (old[s][d] - here > most) {
                    most = old[s][d] - here;
                    mostAt = d;
                }
                // the first metres of worlds with larger blocks are deeper than true, as in older worlds
                if (d <= TRUE_TO && here != Math.min(old[s][d], sea - 1 - (int) Math.floor(d / m + 1e-9))) untrue++;
                double b = HeightConverter.blocksOverSea(-d, s) + 0.5;
                if (Math.floor(-b + 1e-9) != sea - 1 - here && Math.floor(-b - 1e-9) != sea - 1 - here) view++;
                if (Math.abs(HeightConverter.blocksOverSea(-d + 0.5, s) - (HeightConverter.blocksOverSea(-d, s) + HeightConverter.blocksOverSea(-d + 1, s)) / 2) > 0.01 && d > 1) apart++;
            }
            if (s <= 2) say(same == DEEPEST, "scale %d: the same as in older worlds at %d of %d depths", s, same, DEEPEST);
            else say(up == 0 && big == 0 && high == 0 && untrue == 0, "scale %d: rises %d times, falls by more than a block at %d metres, is higher than in older worlds at %d,"
                    + " not true at %d of the first %d; at most %d blocks deeper than there (at %d m)", s, up, big, high, untrue, TRUE_TO, most, mostAt);
            say(view == 0 && apart == 0, "scale %d: the far view's floor lies in another block at %d depths and is not smooth between whole metres at %d", s, view, apart);
            say(y(-DEEPEST, s) == old[s][DEEPEST] && y(-DEEPEST, s) > sea - 128, "scale %d: the deepest sea ends %d blocks under its level, the world 128", s, sea - y(-DEEPEST, s));
        }

        // which worlds have it
        say(chosen(Map.of()) == WorldSeaDepth.ROOT, "a world without the number has the older floor");
        say(chosen(Map.of(WorldSeaDepth.KEY, WorldSeaDepth.TRUE_SHALLOWS)) == WorldSeaDepth.TRUE_SHALLOWS, "a world with the number has the new one");
        FeatureVersions.applyClassic();
        say(!WorldSeaDepth.trueShallows(), "a played world without saved settings has the older floor");
        FeatureVersions.applyNew();
        say(WorldSeaDepth.trueShallows(), "a new world has the new floor");
        WorldScaleSettingsState made = WorldScaleSettingsState.createDefault();
        FeatureVersions.storeNew(made);
        say(made.getFeatureVersion(WorldSeaDepth.KEY, -1) == WorldSeaDepth.TRUE_SHALLOWS, "and keeps it");
        // (in memory only: no options file is written)
        Field options = TerrainDiffusionConfig.class.getDeclaredField("PROPERTIES");
        options.setAccessible(true);
        ((Properties) options.get(null)).setProperty("worldgen.true_sea_depth", "false");
        FeatureVersions.applyNew();
        say(!WorldSeaDepth.trueShallows(), "a new world made with the option off has the older floor");
        if (bad > 0) throw new IllegalStateException(bad + " of the checks of the sea's depth failed");
    }

    private static int chosen(Map<String, Integer> saved) {
        WorldScaleSettingsState s = WorldScaleSettingsState.createDefault();
        saved.forEach(s::setFeatureVersion);
        WorldSeaDepth.set(saved.isEmpty() ? WorldSeaDepth.TRUE_SHALLOWS : WorldSeaDepth.ROOT);
        FeatureVersions.applySaved(s);
        return WorldSeaDepth.version();
    }
}
