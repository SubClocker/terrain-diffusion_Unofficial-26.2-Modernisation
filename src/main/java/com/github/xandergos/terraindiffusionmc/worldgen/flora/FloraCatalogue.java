package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The species of plants by species (version 1), read from {@code data/terrain-diffusion-mc/flora/species_v1.txt}
 * (format described in that file). Each species has climate envelopes (trapezoids on temperature, rainfall,
 * aridity, wetness, salinity, slope, seasonality, height and coast) and the tree, shrub or plant shapes it
 * grows as. Immutable once loaded; shared by every generation thread.
 */
public final class FloraCatalogue {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc");
    private static final String FILE = "/data/terrain-diffusion-mc/flora/species_v1.txt";

    public enum Layer { E, C, U, S, F, G }

    /** Envelope axes. The first group limits how dense a stand can be; the second only who grows there. */
    public enum Axis {
        DRY, TMAX, TMIN, W, SAL, SLOPE,          // density
        T, P, PCV, TSTD, ELEV, COAST;            // composition
        static final int DENSITY_COUNT = 6;
    }

    /**
     * One way a woody species grows: a placed feature ("minecraft:x", tree/name) or a configured one ("cf:x"), and
     * the living tree form that stands for it (the feature's own name unless the file says {@code form@feature}).
     */
    public record Form(String id, String living, boolean cluster) {
    }

    /** A plant block (F, G layers) or a configured feature ("cf:x"), with its weight in the mix. */
    public record Block(String id, int weight) {
    }

    public static final class Species {
        public final String id;
        public final Layer layer;
        public final int index;
        /** Trapezoids per axis ({a, b, c, d}), null when the axis is free. NaN ends are open. */
        final float[][] env = new float[Axis.values().length][];
        public final Form[] cold, small, mature, old;
        public final Block[] blocks;
        public int blockWeight;
        public float cover = 0.5f, tau = 0.5f, phi = 0.2f, weight = 1f, crown = 2f, opacity = 0.8f;
        public String log;
        public final Map<String, Float> keep = new java.util.HashMap<>();
        public final EnumMap<BiomeClassifier.Realm, Float> realm = new EnumMap<>(BiomeClassifier.Realm.class);
        public final EnumMap<BiomeClassifier.Province, Float> province = new EnumMap<>(BiomeClassifier.Province.class);
        public int maxWater;
        public final Set<String> flags = new HashSet<>();
        /** Flags as booleans, for the hot paths. */
        public boolean pioneer, fire, clone, riparian, open, under, clump, flower, coastal, snowOk, sandOk,
                needWater, shrubEdge, oldOnly, regen, hummock, hollow, mat;
        /** Grows only in worlds with living trees; only in worlds without them. */
        public boolean living, classic;
        /** Stands only where people planted it, never in the wild. */
        public boolean planted;

        Species(String id, Layer layer, int index, Form[] cold, Form[] small, Form[] mature, Form[] old, Block[] blocks) {
            this.id = id;
            this.layer = layer;
            this.index = index;
            this.cold = cold;
            this.small = small;
            this.mature = mature;
            this.old = old;
            this.blocks = blocks;
        }

        /**
         * How well the species stands the climate of a place where people plant and tend it, 0..1: annual mean and swing
         * of the year (degC), rain (mm). They water it when it is young, so that a dry summer counts for less (not at
         * all for trees of river banks, which get their water from a ditch), and drain
         * and weed the ground, so that rain keeps it out only far above what it bears among other plants.
         */
        public float tended(float mean, float swing, float rain) {
            float w = Math.max(rain, Math.min(700f, rain * 1.5f + 150f));
            float v = Math.min(trap(env(Axis.T), mean), Math.min(trap(env(Axis.TMIN), mean - swing), trap(env(Axis.TMAX), mean + swing)));
            return Math.min(v, Math.min(wetter(env(Axis.P), w), riparian ? 1f : wetter(env(Axis.DRY), w / (20f * Math.max(mean, 0f) + 140f))));
        }

        private static float wetter(float[] e, float v) {
            return e != null && v > e[2] ? trap(e, Math.max(e[2], v / 2f)) : trap(e, v);
        }

        public float[] env(Axis a) {
            return env[a.ordinal()];
        }

        private float[] lightLut;

        /**
         * Weight of a species in the canopy of a stand whose trees grew up in relative light {@code l}, after the
         * juvenile growth of SORTIE (Pacala et al. 1993, 1996): a Michaelis-Menten response
         * {@code G = a l / (a / s + l)} whose asymptote {@code a} is high for light-demanding species and whose
         * slope at low light {@code s} is high for shade-tolerant ones (from the species' shade tolerance tau; the
         * curves of tau 0.1 and 0.9 cross at about 30 % light). Growth decides who reaches the canopy, as in
         * SORTIE's growth-dependent juvenile mortality (Kobe et al. 1995) and FORMIND's light competition (Kohler
         * and Huth 1998), so the weight is G cubed. After a fire the species that regenerate from serotinous cones,
         * root suckers or light seed (flags pioneer, fire, clone) arrive first: three times the weight.
         */
        double successionWeight(float l, boolean burnt) {
            double shade = Math.max(0, Math.min(1, tau));
            double a = 1.6 - shade, half = 0.6 * StrictMath.pow(0.05 / 0.6, shade);
            double g = a * l / (half + l);
            double w = g * g * g;
            if (burnt && (pioneer || fire || clone)) w *= 3;
            return w;
        }

        /**
         * Response to the relative light l (0..1) reaching the plant: {@code l^(2(1 - tau))}, so a shade-tolerant
         * plant (tau 0.9) keeps most of its vigour under a closed canopy and a light-demanding one (tau 0.1) almost
         * none. Tabulated with {@link StrictMath} (the same on every machine) and interpolated.
         */
        public float light(float l) {
            float[] t = lightLut;
            if (t == null) {
                t = new float[65];
                double e = 2.0 * (1.0 - tau);
                for (int i = 0; i <= 64; i++) t[i] = e <= 0 ? 1f : (float) StrictMath.pow(i / 64.0, e);
                lightLut = t;
            }
            float v = Math.max(0f, Math.min(1f, l)) * 64f;
            int i = Math.min(63, (int) v);
            float fr = v - i;
            return t[i] + (t[i + 1] - t[i]) * fr;
        }

        public float realmFactor(BiomeClassifier.Realm r) {
            Float f = realm.get(r);
            return f == null ? 1f : f;
        }

        public float provinceFactor(BiomeClassifier.Province p) {
            Float f = province.get(p);
            return f == null ? 1f : f;
        }

        /** Keep factor of the live ground class at a placement (1 = no objection). */
        public float keep(String ground) {
            Float f = keep.get(ground);
            if (f != null) return f;
            // default-deny on snow and salt crusts; sand and rock allowed unless a species says otherwise
            return ground.equals("snow") || ground.equals("salt") ? 0f : 1f;
        }

        @Override
        public String toString() {
            return id;
        }
    }

    public final List<Species> all = new ArrayList<>();
    private final Map<String, Species> byId = new java.util.HashMap<>();

    /** The species of this name; null if there is none. */
    public Species byId(String id) {
        return byId.get(id);
    }
    private final EnumMap<Layer, List<Species>> byLayer = new EnumMap<>(Layer.class);

    private static volatile FloraCatalogue instance;

    public static FloraCatalogue get() {
        FloraCatalogue c = instance;
        if (c == null) {
            synchronized (FloraCatalogue.class) {
                c = instance;
                if (c == null) {
                    c = load();
                    instance = c;
                }
            }
        }
        return c;
    }

    public List<Species> layer(Layer l) {
        return byLayer.get(l);
    }

    private FloraCatalogue() {
        for (Layer l : Layer.values()) byLayer.put(l, new ArrayList<>());
    }

    private static FloraCatalogue load() {
        FloraCatalogue c = new FloraCatalogue();
        try (InputStream in = FloraCatalogue.class.getResourceAsStream(FILE)) {
            if (in == null) throw new IllegalStateException(FILE + " missing");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            int lineNo = 0;
            for (String line; (line = r.readLine()) != null; ) {
                lineNo++;
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try {
                    Species s = parse(line, c.all.size());
                    c.all.add(s);
                    c.byId.put(s.id, s);
                    c.byLayer.get(s.layer).add(s);
                } catch (RuntimeException e) {
                    throw new IllegalStateException(FILE + ":" + lineNo + ": " + e.getMessage(), e);
                }
            }
        } catch (Exception e) {
            LOG.error("Terrain Diffusion: plant species not loaded", e);
        }
        return c;
    }

    private static Species parse(String line, int index) {
        String[] parts = line.split("\\|");
        if (parts.length != 4) throw new IllegalArgumentException("expected 4 fields separated by |");
        String[] head = parts[0].trim().split("\\s+");
        Layer layer = Layer.valueOf(head[0]);
        String id = head[1];
        Form[] cold = new Form[0], small = new Form[0], mature = new Form[0], old = new Form[0];
        Block[] blocks = new Block[0];
        for (String kv : parts[1].trim().split("\\s+")) {
            if (kv.isEmpty()) continue;
            int eq = kv.indexOf('=');
            String k = kv.substring(0, eq), v = kv.substring(eq + 1);
            switch (k) {
                case "cold" -> cold = forms(v);
                case "small" -> small = forms(v);
                case "mature" -> mature = forms(v);
                case "old" -> old = forms(v);
                case "blocks" -> blocks = blocks(v);
                default -> throw new IllegalArgumentException("unknown form key " + k);
            }
        }
        if (mature.length == 0 && small.length > 0) mature = small;
        if (small.length == 0) small = mature;
        if (old.length == 0) old = mature;
        Species s = new Species(id, layer, index, cold, small, mature, old, blocks);
        for (Block b : blocks) s.blockWeight += b.weight;
        for (String kv : parts[2].trim().split("\\s+")) {
            if (kv.isEmpty()) continue;
            int eq = kv.indexOf('=');
            Axis a = axis(kv.substring(0, eq));
            String[] n = kv.substring(eq + 1).split(",");
            if (n.length != 4) throw new IllegalArgumentException("trapezoid needs 4 values: " + kv);
            float[] t = new float[4];
            for (int i = 0; i < 4; i++) t[i] = n[i].equals("_") ? Float.NaN : Float.parseFloat(n[i]);
            s.env[a.ordinal()] = t;
        }
        for (String kv : parts[3].trim().split("\\s+")) {
            if (kv.isEmpty()) continue;
            int eq = kv.indexOf('=');
            if (eq < 0) {
                s.flags.add(kv);
                continue;
            }
            String k = kv.substring(0, eq), v = kv.substring(eq + 1);
            switch (k) {
                case "c", "h" -> s.cover = Float.parseFloat(v);
                case "tau" -> s.tau = Float.parseFloat(v);
                case "phi" -> s.phi = Float.parseFloat(v);
                case "w" -> s.weight = Float.parseFloat(v);
                case "r" -> s.crown = Float.parseFloat(v);
                case "o" -> s.opacity = Float.parseFloat(v);
                case "log" -> s.log = v;
                case "water" -> s.maxWater = Integer.parseInt(v);
                case "keep" -> {
                    for (String e : v.split(",")) {
                        String[] p = e.split(":");
                        s.keep.put(p[0], Float.parseFloat(p[1]));
                    }
                }
                case "realm" -> {
                    for (String e : v.split(",")) {
                        String[] p = e.split(":");
                        BiomeClassifier.Realm r = switch (p[0]) {
                            case "H" -> BiomeClassifier.Realm.HOLARCTIC;
                            case "C" -> BiomeClassifier.Realm.CAPE;
                            case "A" -> BiomeClassifier.Realm.AUSTRALASIAN;
                            default -> throw new IllegalArgumentException("realm " + p[0]);
                        };
                        s.realm.put(r, Float.parseFloat(p[1]));
                    }
                }
                case "prov" -> {
                    for (String e : v.split(",")) {
                        String[] p = e.split(":");
                        s.province.put(BiomeClassifier.Province.valueOf(p[0]), Float.parseFloat(p[1]));
                    }
                }
                default -> throw new IllegalArgumentException("unknown parameter " + k);
            }
        }
        s.pioneer = s.flags.contains("pioneer");
        s.fire = s.flags.contains("fire");
        s.clone = s.flags.contains("clone");
        s.riparian = s.flags.contains("riparian");
        s.open = s.flags.contains("open");
        s.under = s.flags.contains("under");
        s.clump = s.flags.contains("clump");
        s.flower = s.flags.contains("flower");
        s.coastal = s.flags.contains("coastal");
        s.snowOk = s.flags.contains("snowok");
        s.sandOk = s.flags.contains("sandok");
        s.needWater = s.flags.contains("needwater");
        s.shrubEdge = s.flags.contains("shrubedge");
        s.oldOnly = s.flags.contains("oldonly");
        s.regen = s.flags.contains("regen");
        s.hummock = s.flags.contains("hummock");
        s.hollow = s.flags.contains("hollow");
        s.mat = s.flags.contains("mat");
        s.living = s.flags.contains("living");
        s.classic = s.flags.contains("classic");
        s.planted = s.flags.contains("planted");
        return s;
    }

    private static Axis axis(String k) {
        return switch (k) {
            case "t" -> Axis.T;
            case "tMin" -> Axis.TMIN;
            case "tMax" -> Axis.TMAX;
            case "p" -> Axis.P;
            case "dry" -> Axis.DRY;
            case "W" -> Axis.W;
            case "sal" -> Axis.SAL;
            case "slope" -> Axis.SLOPE;
            case "pCv" -> Axis.PCV;
            case "tStd" -> Axis.TSTD;
            case "elev" -> Axis.ELEV;
            case "coast" -> Axis.COAST;
            default -> throw new IllegalArgumentException("unknown axis " + k);
        };
    }

    private static Form[] forms(String v) {
        String[] n = v.split(",");
        Form[] f = new Form[n.length];
        for (int i = 0; i < n.length; i++) {
            boolean cl = n[i].endsWith("*");
            String id = cl ? n[i].substring(0, n[i].length() - 1) : n[i];
            int at = id.indexOf('@');
            String living = at >= 0 ? id.substring(0, at) : id.substring(Math.max(id.lastIndexOf('/'), id.lastIndexOf(':')) + 1);
            if (living.endsWith("_checked")) living = living.substring(0, living.length() - 8);
            f[i] = new Form(at >= 0 ? id.substring(at + 1) : id, living, cl);
        }
        return f;
    }

    private static Block[] blocks(String v) {
        String[] n = v.split(",");
        Block[] b = new Block[n.length];
        for (int i = 0; i < n.length; i++) {
            int c = n[i].lastIndexOf(':');
            b[i] = new Block(n[i].substring(0, c).toLowerCase(Locale.ROOT), Integer.parseInt(n[i].substring(c + 1)));
        }
        return b;
    }

    /** Value of a trapezoid {a, b, c, d}: 0 up to a, 1 from b to c, 0 from d on; NaN: no limit on that side. */
    static float trap(float[] t, float v) {
        if (t == null) return 1f;
        float a = t[0], b = t[1], c = t[2], d = t[3];
        if (!Float.isNaN(b) && v < b) {
            if (Float.isNaN(a)) return 1f;
            if (v <= a) return 0f;
            return (v - a) / (b - a);
        }
        if (!Float.isNaN(c) && v > c) {
            if (Float.isNaN(d)) return 1f;
            if (v >= d) return 0f;
            return (d - v) / (d - c);
        }
        return 1f;
    }
}
