package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Layer;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Species;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Vegetation zones ({@code flora/zones_v1.txt}): the character of each biome for the plants by species. A zone
 * lists the species that belong to its biomes (core: they make the biome and grow there even where the column's
 * own climate misses their envelope; minor: admixture where the climate fits), how much tree and shrub cover it
 * carries, how big its trees grow and how many giants it has. The climate envelopes only choose among a zone's
 * species: a forest-tundra never grows beech because its summer is mild, a tropical rainforest never grows
 * mountain pines because it lies high.
 *
 * <p>Zone 0 ({@link #ANY}) has no list: coasts, cliffs, seas and azonal landforms take the zone of the zonal
 * biome beside them ({@link FloraFields}), or grow by climate alone.
 */
final class FloraZones {
    private static final String FILE = "/data/terrain-diffusion-mc/flora/zones_v1.txt";
    static final int ANY = 0;
    /** Suitability a core species keeps where the column's climate misses its envelope. */
    static final float CORE_FLOOR = 0.6f;
    /** Weight of a minor species against a core one. */
    private static final float MINOR = 0.3f;

    final int count;
    final String[] name;
    /** Tree and shrub cover factors, tree size (0 none, 1 stunted, 2 no old growth, 3 all), share of giants. */
    final float[] tree, shrub, size, giant;
    /** Per zone and species index: weight of the species in the zone (0 = does not grow there). */
    final float[][] allow;
    /** Per zone and species index: 1 for a core species. */
    final float[][] core;
    private final byte[] zoneOfBiome = new byte[TDBiome.values().length];

    private static volatile FloraZones instance;

    static FloraZones get() {
        FloraZones z = instance;
        if (z == null) {
            synchronized (FloraZones.class) {
                z = instance;
                if (z == null) {
                    z = new FloraZones(FloraCatalogue.get());
                    instance = z;
                }
            }
        }
        return z;
    }

    int zoneOf(TDBiome b) {
        return b == null ? ANY : zoneOfBiome[b.ordinal()];
    }

    private FloraZones(FloraCatalogue cat) {
        Map<String, Species> byId = new HashMap<>();
        for (Species s : cat.all) byId.put(s.id, s);
        Map<String, TDBiome> biomes = new HashMap<>();
        for (TDBiome b : TDBiome.values()) biomes.put(b.path, b);
        int n = cat.all.size();
        List<String> names = new ArrayList<>();
        List<float[]> params = new ArrayList<>(), allows = new ArrayList<>(), cores = new ArrayList<>();
        try (InputStream in = FloraZones.class.getResourceAsStream(FILE)) {
            if (in == null) throw new IllegalStateException(FILE + " missing");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            int lineNo = 0;
            for (String line; (line = r.readLine()) != null; ) {
                lineNo++;
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try {
                    String[] parts = line.split("\\|");
                    String zn = parts[0].trim().substring("zone".length()).trim();
                    int z = names.size();
                    if (z == 0 && !zn.equals("ANY")) throw new IllegalArgumentException("the first zone must be ANY");
                    float[] pr = {1f, 1f, 3f, 0f};
                    for (String kv : parts[1].trim().split("\\s+")) {
                        int eq = kv.indexOf('=');
                        float v = Float.parseFloat(kv.substring(eq + 1));
                        switch (kv.substring(0, eq)) {
                            case "tree" -> pr[0] = v;
                            case "shrub" -> pr[1] = v;
                            case "size" -> pr[2] = v;
                            case "giant" -> pr[3] = v;
                            default -> throw new IllegalArgumentException("unknown parameter " + kv);
                        }
                    }
                    float[] al = new float[n], co = new float[n];
                    boolean any = z == 0;
                    // ground plants grow everywhere unless zoned or kept out; woody plants only where listed
                    for (Species s : cat.all) {
                        boolean ground = s.layer == Layer.F || s.layer == Layer.G;
                        al[s.index] = any ? 1f : ground && !s.zoned ? 1f : 0f;
                    }
                    for (int i = 2; i < parts.length; i++) {
                        String sec = parts[i].trim();
                        int eq = sec.indexOf('=');
                        String key = sec.substring(0, eq);
                        for (String id : sec.substring(eq + 1).split(",")) {
                            id = id.trim();
                            if (key.equals("biomes")) {
                                TDBiome b = biomes.get(id);
                                if (b == null) throw new IllegalArgumentException("unknown biome " + id);
                                zoneOfBiome[b.ordinal()] = (byte) z;
                                continue;
                            }
                            // a weight of its own may follow the species: picea:0.2
                            int colon = id.indexOf(':');
                            float weight = colon < 0 ? key.equals("core") ? 1f : MINOR : Float.parseFloat(id.substring(colon + 1));
                            if (colon >= 0) id = id.substring(0, colon);
                            Species s = byId.get(id);
                            if (s == null) throw new IllegalArgumentException("unknown species " + id);
                            switch (key) {
                                case "core" -> {
                                    al[s.index] = weight;
                                    co[s.index] = 1f;
                                }
                                case "minor" -> al[s.index] = weight;
                                case "field" -> al[s.index] = 1f;
                                case "nofield" -> al[s.index] = 0f;
                                default -> throw new IllegalArgumentException("unknown section " + key);
                            }
                        }
                    }
                    names.add(zn);
                    params.add(pr);
                    allows.add(al);
                    cores.add(co);
                } catch (RuntimeException e) {
                    throw new IllegalStateException(FILE + ":" + lineNo + ": " + e.getMessage(), e);
                }
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(FILE, e);
        }
        if (names.size() > 120) throw new IllegalStateException(FILE + ": too many zones");
        count = names.size();
        name = names.toArray(new String[0]);
        tree = new float[count];
        shrub = new float[count];
        size = new float[count];
        giant = new float[count];
        allow = new float[count][];
        core = new float[count][];
        for (int z = 0; z < count; z++) {
            tree[z] = params.get(z)[0];
            shrub[z] = params.get(z)[1];
            size[z] = params.get(z)[2];
            giant[z] = params.get(z)[3];
            allow[z] = allows.get(z);
            core[z] = cores.get(z);
        }
    }
}
