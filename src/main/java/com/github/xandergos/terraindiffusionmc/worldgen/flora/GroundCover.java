package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Axis;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Layer;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Species;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.trap;

/**
 * The ground plants (field and ground layer) of every biome: which of them make up its ground and what share of it each
 * covers ({@code ground_v1.txt}). A plant that a biome does not list never grows there; a listed one grows where the place
 * lies in its climate, wetness and salt range ({@link FloraCatalogue}).
 */
public final class GroundCover {
    private static final String FILE = "/data/terrain-diffusion-mc/flora/ground_v1.txt";

    /** Per biome and species index: share of the columns the plant covers where light and ground suit it best. */
    private final float[][] share = new float[TDBiome.values().length][];
    /** Per biome: whether it lists plants of the tops or the hollows of uneven ground. */
    private final boolean[] uneven = new boolean[TDBiome.values().length];

    private static volatile GroundCover instance;

    public static GroundCover get() {
        GroundCover g = instance;
        if (g == null) {
            synchronized (GroundCover.class) {
                g = instance;
                if (g == null) {
                    g = new GroundCover(FloraCatalogue.get());
                    instance = g;
                }
            }
        }
        return g;
    }

    /** Shares by species index; null where nothing grows. */
    public float[] of(TDBiome b) {
        return b == null ? null : share[b.ordinal()];
    }

    public boolean uneven(TDBiome b) {
        return b != null && uneven[b.ordinal()];
    }

    /** How well a place lies in the range of a ground plant: 1 in its middle, 0 outside. */
    static float range(Species s, float t, float sd, float p, float cv, float dry, float w, float sal, float slope, float elev, float coast) {
        float c = trap(s.env(Axis.W), w) * trap(s.env(Axis.SAL), sal) * trap(s.env(Axis.SLOPE), slope);
        if (c > 0f) c *= trap(s.env(Axis.T), t) * trap(s.env(Axis.TMAX), t + 1.414f * sd) * trap(s.env(Axis.TMIN), t - 1.414f * sd);
        // on wet ground no plant wants for rain
        float water = Math.max(0f, Math.min(1f, (w - 0.4f) / 0.3f));
        if (c > 0f) c *= trap(s.env(Axis.DRY), watered(s.env(Axis.DRY), dry + 1.5f * s.phi * w, water)) * trap(s.env(Axis.P), watered(s.env(Axis.P), p, water));
        if (c > 0f) c *= trap(s.env(Axis.PCV), cv) * trap(s.env(Axis.TSTD), sd) * trap(s.env(Axis.ELEV), elev) * trap(s.env(Axis.COAST), coast);
        return c;
    }

    /** Rain as the roots feel it: ground water makes up for what is missing. */
    private static float watered(float[] env, float v, float water) {
        return env == null || Float.isNaN(env[1]) || v >= env[1] ? v : v + water * (env[1] - v);
    }

    private GroundCover(FloraCatalogue cat) {
        Map<String, TDBiome> biomes = new HashMap<>();
        for (TDBiome b : TDBiome.values()) biomes.put(b.path, b);
        Map<String, float[]> mixes = new HashMap<>();
        try (InputStream in = GroundCover.class.getResourceAsStream(FILE)) {
            if (in == null) throw new IllegalStateException(FILE + " missing");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            int lineNo = 0;
            for (String line; (line = r.readLine()) != null; ) {
                lineNo++;
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try {
                    String[] parts = line.split("\\|");
                    String[] head = parts[0].trim().split("\\s+");
                    float[] sum = shares(cat, mixes, parts[1].trim());
                    if (head[0].equals("mix")) {
                        mixes.put(head[1], sum);
                        continue;
                    }
                    if (!head[0].equals("ground")) throw new IllegalArgumentException("unknown line " + head[0]);
                    boolean any = false, rough = false;
                    for (Species s : cat.all) {
                        if (sum[s.index] <= 0f) continue;
                        any = true;
                        rough |= s.hummock || s.hollow;
                    }
                    for (String id : head[1].split(",")) {
                        TDBiome b = biomes.get(id);
                        if (b == null) throw new IllegalArgumentException("unknown biome " + id);
                        if (share[b.ordinal()] != null) throw new IllegalArgumentException("a second line for " + id);
                        share[b.ordinal()] = any ? sum : new float[0];
                        uneven[b.ordinal()] = rough;
                    }
                } catch (RuntimeException e) {
                    throw new IllegalStateException(FILE + ":" + lineNo + ": " + e.getMessage(), e);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(FILE, e);
        }
        for (TDBiome b : TDBiome.values()) {
            float[] s = share[b.ordinal()];
            if (s == null) throw new IllegalStateException(FILE + ": no line for " + b.path);
            if (s.length == 0) share[b.ordinal()] = null;
        }
    }

    private static float[] shares(FloraCatalogue cat, Map<String, float[]> mixes, String text) {
        float[] sum = new float[cat.all.size()];
        if (text.equals("-")) return sum;
        for (String e : text.split("\\s+")) {
            if (e.startsWith("@")) {
                int star = e.indexOf('*');
                float[] m = mixes.get(star < 0 ? e.substring(1) : e.substring(1, star));
                if (m == null) throw new IllegalArgumentException("unknown mix " + e);
                float k = star < 0 ? 1f : Float.parseFloat(e.substring(star + 1));
                for (int i = 0; i < sum.length; i++) sum[i] += k * m[i];
                continue;
            }
            int c = e.indexOf(':');
            Species s = cat.byId(e.substring(0, c));
            if (s == null || s.layer != Layer.F && s.layer != Layer.G) throw new IllegalArgumentException("unknown ground plant " + e);
            sum[s.index] += Float.parseFloat(e.substring(c + 1)) / 100f;
        }
        return sum;
    }
}
