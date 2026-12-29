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

    /** Per biome and species index: share of the columns the plant covers where light and ground suit it best, as listed. */
    private final float[][] listed = new float[TDBiome.values().length][];
    /** The same for the biome's columns of soil, and for those of bare sand. */
    private final float[][] share = new float[TDBiome.values().length][], sandy = new float[TDBiome.values().length][];
    /** Per biome: share of its level ground that is bare sand, where the file says so (else 0). */
    private final float[] sand = new float[TDBiome.values().length];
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

    /** Shares by species index on the biome's soil; null where nothing grows. */
    public float[] of(TDBiome b) {
        return b == null ? null : share[b.ordinal()];
    }

    /**
     * Shares by species index on the biome's bare sand. Where the file gives the share of sand only the plants that live on
     * sand are left there, and the others stand closer on the soil, so that each covers what the list says over the whole.
     */
    public float[] onSand(TDBiome b) {
        return b == null ? null : sandy[b.ordinal()];
    }

    /** Shares by species index as the file lists them, over soil and sand. */
    public float[] listed(TDBiome b) {
        return b == null ? null : listed[b.ordinal()];
    }

    /** Share of the biome's level ground that is bare sand as the file says, 0 where it says nothing. */
    public float sand(TDBiome b) {
        return b == null ? 0f : sand[b.ordinal()];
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
                    float[] sum = new float[cat.all.size()];
                    boolean[] lives = new boolean[sum.length];
                    float bare = shares(cat, mixes, parts[1].trim(), sum, lives);
                    if (head[0].equals("mix")) {
                        if (bare > 0f) throw new IllegalArgumentException("a mix has no sand");
                        mixes.put(head[1], sum);
                        continue;
                    }
                    if (!head[0].equals("ground")) throw new IllegalArgumentException("unknown line " + head[0]);
                    boolean any = false, rough = false;
                    float[] soil = sum, dunes = sum;
                    if (bare > 0f) {
                        soil = sum.clone();
                        dunes = sum.clone();
                        for (Species s : cat.all) {
                            if (s.sandOk || lives[s.index]) continue;
                            dunes[s.index] = 0f;
                            soil[s.index] = sum[s.index] * lift(bare);
                        }
                    }
                    for (Species s : cat.all) {
                        if (sum[s.index] <= 0f) continue;
                        any = true;
                        rough |= s.hummock || s.hollow;
                    }
                    for (String id : head[1].split(",")) {
                        TDBiome b = biomes.get(id);
                        if (b == null) throw new IllegalArgumentException("unknown biome " + id);
                        if (share[b.ordinal()] != null) throw new IllegalArgumentException("a second line for " + id);
                        share[b.ordinal()] = any ? soil : new float[0];
                        sandy[b.ordinal()] = any ? dunes : null;
                        listed[b.ordinal()] = any ? sum : null;
                        sand[b.ordinal()] = bare;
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

    /** How much closer the plants of the soil stand where {@code bare} of the ground is sand: at most two and a half times, else a patch of soil would be one bed of flowers. */
    static float lift(float bare) {
        return Math.min(2.5f, 1f / (1f - bare));
    }

    /** Reads a list into {@code sum}, and into {@code lives} which of its plants live on bare sand too; returns the share of sand. */
    private static float shares(FloraCatalogue cat, Map<String, float[]> mixes, String text, float[] sum, boolean[] lives) {
        float bare = 0f;
        if (text.equals("-")) return bare;
        for (String e : text.split("\\s+")) {
            if (e.startsWith("sand=")) {
                bare = Float.parseFloat(e.substring(5)) / 100f;
                if (bare <= 0f || bare > 1f) throw new IllegalArgumentException("sand is a share of 1 to 100 percent: " + e);
                continue;
            }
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
            boolean both = e.endsWith("~");
            lives[s.index] |= both;
            sum[s.index] += Float.parseFloat(e.substring(c + 1, e.length() - (both ? 1 : 0))) / 100f;
        }
        return bare;
    }
}
