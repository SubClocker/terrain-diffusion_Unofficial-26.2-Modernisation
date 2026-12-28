package com.github.xandergos.terraindiffusionmc.trees.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How one kind of tree or shrub is built: its architecture (after Halle, Oldeman and Tomlinson 1978), the size it
 * reaches, its crown and its wood and leaves. Read from {@code data/terrain-diffusion-mc/flora/tree_forms_v1.txt},
 * where every key is explained.
 */
public final class TreeForm {
    public static final String FILE = "/data/terrain-diffusion-mc/flora/tree_forms_v1.txt";

    public enum Arch {
        /** A leader that breaks up into spreading limbs (oaks, beeches, acacias): colonises the light in its crown. */
        SPREADING,
        /** One straight leader with tiers of side branches (conifers, poplars). */
        LEADER,
        /** Several stems from the ground, each spreading (hazel, mallee, most shrubs). */
        MULTI,
        /** One trunk without branches and a crown of fronds. */
        PALM,
        /** A trunk that forks into equal arms, each ending in a rosette (Leeuwenberg's model: dragon tree, Joshua tree). */
        FORKED,
        /** Ribbed columns, with arms or without. */
        CACTUS,
        /** Plants of one cell: heath, sage, small cushions. */
        LOW
    }

    /** Outline of the crown: radius (0..1) at the relative height within it. */
    public enum Outline {
        DOME, ROUND, OVAL, UMBRELLA, VASE, CONE, SPIRE, COLUMN, FLAME, WEEPING, IRREGULAR;

        float at(float h) {
            if (h < 0f || h > 1f) return 0f;
            switch (this) {
                case DOME: // widest a third up, a broad round top
                    return h < 0.3f ? 0.72f + 0.28f * root(h / 0.3f) : root(1f - sq((h - 0.3f) / 0.72f));
                case ROUND:
                    return root(1f - sq(2f * h - 1f) * 0.96f);
                case OVAL:
                    return h < 0.42f ? 0.45f + 0.55f * root(1f - sq(1f - h / 0.42f)) : root(1f - sq((h - 0.42f) / 0.6f));
                case UMBRELLA:
                    return h < 0.55f ? 0.35f + 0.6f * h / 0.55f : 0.35f + 0.65f * root(1f - sq((h - 0.62f) / 0.42f));
                case VASE:
                    return h < 0.72f ? 0.22f + 0.78f * (float) Math.sqrt(h / 0.72f) * (h / 0.72f * 0.4f + 0.6f) : root(1f - sq((h - 0.72f) / 0.32f));
                case CONE:
                    return (1f - h) * 0.93f + 0.07f;
                case SPIRE:
                    return Math.min(1f, (1f - h) * 1.7f) * 0.9f + 0.1f;
                case COLUMN:
                    return h < 0.12f ? 0.75f : Math.min(1f, (1.02f - h) * 4f);
                case FLAME:
                    return h < 0.3f ? 0.55f + 0.45f * h / 0.3f : root(1f - sq((h - 0.3f) / 0.75f));
                case WEEPING:
                    return h < 0.15f ? 0.9f : root(1f - sq((h - 0.2f) / 0.85f));
                default:
                    return h < 0.45f ? 0.55f + 0.45f * h / 0.45f : root(1f - sq((h - 0.45f) / 0.62f));
            }
        }

        private static float sq(float f) {
            return f * f;
        }

        private static float root(float f) {
            return f <= 0f ? 0f : (float) Math.sqrt(f);
        }
    }

    /**
     * Crown radius at a height, {@code share} being that of the grown tree over its height. Crown width goes with H^0.67, as
     * follows from D = 0.557 (H * CD)^0.809 (Jucker et al. 2017) and D ~ H^1.35: a slim tree was broader for its height when
     * it was young, though hardly ever as wide as it was high.
     */
    public float crown(float h, float share) {
        float rel = h / Math.max(1f, heightMid());
        float most = arch == Arch.LEADER ? 0.32f : 0.46f;
        if (rel >= 1f || share >= most) return h * share;
        return h * Math.min(most, share / (float) StrictMath.cbrt(Math.max(0.25f, rel)));
    }

    public final String id;
    public final int index;
    public Arch arch = Arch.SPREADING;
    public Outline outline = Outline.DOME;
    /** Log and leaves block names ("" = none); the second leaves are mixed in at {@link #mix}. */
    public String wood = "oak", leaves = "oak_leaves", leaves2 = "";
    public float mix = 0f;
    /** Height range of a full-grown tree on a good site (blocks). */
    public float hLo = 10, hHi = 14;
    /** Trunk radius at the foot of a tree of the middle height, in sixteenths of a block. */
    public float trunk = 6;
    /** Crown base as a share of the height, and crown radius as a share of the height: in the open and in closed forest. */
    public float baseOpen = 0.25f, baseForest = 0.5f, radiusOpen = 0.45f, radiusForest = 0.28f;
    /** How far the leader goes on into the crown (0 breaks up at the crown base, 1 runs to the top). */
    public float leader = 0.3f;
    /** Pull of growth: upwards (negative: hanging), and share of the old direction kept. */
    public float up = 0.2f, inertia = 0.5f;
    /** Crookedness 0..1 and lean of the stem (blocks at the top per 10 blocks of height). */
    public float crooked = 0.15f, lean = 0.5f;
    /** Thickness of the leafy shell of the crown (blocks): deep in shade-tolerant trees. */
    public float depth = 4;
    /** Spacing of the light points the crown grows to. */
    public float spacing = 2.4f;
    /** Leaf cluster half width and half height, and share of cells filled. */
    public float leafR = 1.6f, leafV = 1f, fill = 0.85f;
    /** Raggedness of the outline 0..1. */
    public float ragged = 0.18f;
    /** Stems (MULTI) and how far apart they stand; arms (CACTUS), forks (FORKED). */
    public int stemsLo = 1, stemsHi = 1;
    public float splay = 0.5f;
    /** Tiers (LEADER): spacing, branches per tier, angle over the horizontal at the crown's foot and top (degrees), droop. */
    public float tier = 2f, tierAt0 = -10f, tierAt1 = 35f, droop = 0f;
    public int perTier = 4;
    /** Root flare: number of roots and their reach (blocks); buttress height (blocks). */
    public int roots = 3;
    public float rootLength = 1.5f, buttress = 0f;
    /** Branches at least this thick (sixteenths) show; thinner ones hide in the leaves. */
    public int minWood = 2;
    /** Growth: years to full height at a good site, and age a tree may reach. */
    public float years = 60, life = 250;
    /** Rosette or frond crown (PALM, FORKED): kind name, and extra decorations as flags. */
    public String crown = "";
    public final Map<String, Float> flags = new HashMap<>();
    /** What hangs on a tree is told form by form and not handed on by {@code like=} ({@link com.github.xandergos.terraindiffusionmc.trees.Hangings}). */
    private static final java.util.Set<String> NOT_INHERITED = java.util.Set.of("vine", "moss", "cocoa", "bees");

    TreeForm(String id, int index) {
        this.id = id;
        this.index = index;
    }

    public float flag(String name) {
        Float f = flags.get(name);
        return f == null ? 0f : f;
    }

    /** Radius of the stem near the foot (sixteenths) of a tree this high; {@code stand}: how closed its forest is (0..1). */
    public float trunkRadius(float height, float stand) {
        float rel = height / heightMid();
        return Math.max(1f, trunk * (float) StrictMath.pow(rel, 1.375) * TreeGrowth.thickness(stand));
    }

    /** Height that shows, low or high end: a low shrub is as high as its sprays, not as the cell it stands in. */
    public float shown(boolean high) {
        CrownKind k = arch == Arch.PALM ? CrownKind.of(crown) : null;
        return k == null || !k.shrub() ? high ? hHi : hLo : (high ? 1.1f : 0.8f) * k.length + (high ? hHi : hLo) - 1f;
    }

    public float heightMid() {
        return 0.5f * (hLo + hHi);
    }

    // ------------------------------------------------------------------ table

    public static Map<String, TreeForm> parse(InputStream in) throws IOException {
        Map<String, TreeForm> out = new LinkedHashMap<>();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        int no = 0;
        for (String line; (line = r.readLine()) != null; ) {
            no++;
            int hash = line.indexOf('#');
            if (hash >= 0) line = line.substring(0, hash);
            line = line.trim();
            if (line.isEmpty()) continue;
            String[] p = line.split("\\s+");
            TreeForm f = new TreeForm(p[0], out.size());
            try {
                for (int i = 1; i < p.length; i++) f.set(p[i], out);
            } catch (RuntimeException e) {
                throw new IllegalStateException("tree forms, line " + no + ": " + e, e);
            }
            out.put(f.id, f);
        }
        return out;
    }

    private void set(String kv, Map<String, TreeForm> before) {
        int eq = kv.indexOf('=');
        if (eq < 0) {
            flags.put(kv, 1f);
            return;
        }
        String k = kv.substring(0, eq), v = kv.substring(eq + 1);
        String[] n = v.split(",");
        switch (k) {
            case "like" -> copy(before.get(v));
            case "arch" -> arch = Arch.valueOf(v.toUpperCase(java.util.Locale.ROOT));
            case "outline" -> outline = Outline.valueOf(v.toUpperCase(java.util.Locale.ROOT));
            case "wood" -> wood = v;
            case "leaves" -> {
                leaves = v.equals("none") ? "" : n[0];
                leaves2 = n.length > 1 ? n[1] : "";
                mix = n.length > 2 ? Float.parseFloat(n[2]) : 0f;
            }
            case "h" -> {
                hLo = f(n[0]);
                hHi = f(n[1]);
            }
            case "trunk" -> trunk = f(v);
            case "base" -> {
                baseOpen = f(n[0]);
                baseForest = f(n[1]);
            }
            case "radius" -> {
                radiusOpen = f(n[0]);
                radiusForest = f(n[1]);
            }
            case "leader" -> leader = f(v);
            case "up" -> up = f(v);
            case "inertia" -> inertia = f(v);
            case "crooked" -> crooked = f(v);
            case "lean" -> lean = f(v);
            case "depth" -> depth = f(v);
            case "spacing" -> spacing = f(v);
            case "leaf" -> {
                leafR = f(n[0]);
                leafV = f(n[1]);
                fill = f(n[2]);
            }
            case "ragged" -> ragged = f(v);
            case "stems" -> {
                stemsLo = Integer.parseInt(n[0]);
                stemsHi = Integer.parseInt(n[1]);
            }
            case "splay" -> splay = f(v);
            case "tier" -> {
                tier = f(n[0]);
                perTier = Integer.parseInt(n[1]);
                tierAt0 = f(n[2]);
                tierAt1 = f(n[3]);
                droop = f(n[4]);
            }
            case "roots" -> {
                roots = Integer.parseInt(n[0]);
                rootLength = f(n[1]);
            }
            case "buttress" -> buttress = f(v);
            case "minwood" -> minWood = Integer.parseInt(v);
            case "years" -> years = f(v);
            case "life" -> life = f(v);
            case "crown" -> crown = v;
            default -> flags.put(k, f(v));
        }
    }

    private void copy(TreeForm o) {
        if (o == null) throw new IllegalArgumentException("like= names no earlier form");
        arch = o.arch;
        outline = o.outline;
        wood = o.wood;
        leaves = o.leaves;
        leaves2 = o.leaves2;
        mix = o.mix;
        hLo = o.hLo;
        hHi = o.hHi;
        trunk = o.trunk;
        baseOpen = o.baseOpen;
        baseForest = o.baseForest;
        radiusOpen = o.radiusOpen;
        radiusForest = o.radiusForest;
        leader = o.leader;
        up = o.up;
        inertia = o.inertia;
        crooked = o.crooked;
        lean = o.lean;
        depth = o.depth;
        spacing = o.spacing;
        leafR = o.leafR;
        leafV = o.leafV;
        fill = o.fill;
        ragged = o.ragged;
        stemsLo = o.stemsLo;
        stemsHi = o.stemsHi;
        splay = o.splay;
        tier = o.tier;
        tierAt0 = o.tierAt0;
        tierAt1 = o.tierAt1;
        droop = o.droop;
        perTier = o.perTier;
        roots = o.roots;
        rootLength = o.rootLength;
        buttress = o.buttress;
        minWood = o.minWood;
        years = o.years;
        life = o.life;
        crown = o.crown;
        for (var e : o.flags.entrySet()) if (!NOT_INHERITED.contains(e.getKey())) flags.put(e.getKey(), e.getValue());
    }

    private static float f(String s) {
        return Float.parseFloat(s);
    }

    private static volatile Map<String, TreeForm> forms;
    private static volatile TreeForm[] byIndex;

    /**
     * Blocks above the ground that the tallest kind of the table can reach, its last leaves included. Whoever needs the room trees
     * take (how far up a column counts as empty, how high a window has to look) asks here, so that a taller kind raises it by itself.
     */
    public static int tallest() {
        float h = 0;
        for (TreeForm f : all().values()) h = Math.max(h, f.shown(true));
        return Math.min(TreeGrowth.Y1, (int) Math.ceil(h) + 2);
    }

    /** All forms by name (loaded once; empty when the table is missing). */
    public static Map<String, TreeForm> all() {
        Map<String, TreeForm> m = forms;
        if (m == null) {
            synchronized (TreeForm.class) {
                m = forms;
                if (m == null) {
                    try (InputStream in = TreeForm.class.getResourceAsStream(FILE)) {
                        m = parse(in);
                    } catch (IOException | RuntimeException e) {
                        throw new IllegalStateException("Terrain Diffusion: tree forms not readable", e);
                    }
                    List<TreeForm> l = new ArrayList<>(m.values());
                    byIndex = l.toArray(new TreeForm[0]);
                    forms = m;
                }
            }
        }
        return m;
    }

    public static TreeForm get(String id) {
        return all().get(id);
    }

    public static TreeForm byIndex(int i) {
        all();
        return i >= 0 && i < byIndex.length ? byIndex[i] : null;
    }
}
