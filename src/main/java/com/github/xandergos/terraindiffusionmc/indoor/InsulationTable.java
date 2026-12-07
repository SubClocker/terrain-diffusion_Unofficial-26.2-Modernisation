package com.github.xandergos.terraindiffusionmc.indoor;

import com.github.xandergos.terraindiffusionmc.indoor.core.ThermalProps;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BeaconBeamBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TintedGlassBlock;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The insulation table: every block state's thermal properties ({@link ThermalProps}), from the table in the jar
 * ({@code terrain-diffusion-mc-insulation.json}), the optional copy in {@code config/} that overrides it entry by entry,
 * and rules by shape (doors, slabs, fences...) and tags for blocks neither names (other mods' blocks).
 *
 * <p>Built on the server thread at server start and after each data pack reload (tags are bound then); read from any
 * thread through a volatile reference.
 */
public final class InsulationTable {
    private InsulationTable() {
    }

    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc");
    static final String FILE = "terrain-diffusion-mc-insulation.json";

    private static volatile ThermalProps props;
    /** Per-state class name, for {@code /td-indoor}. */
    private static volatile String[] classOf;

    /** The table, or null before the first build. */
    public static ThermalProps props() {
        return props;
    }

    /** The class (or rule) a state was given, for diagnostics. */
    public static String describe(BlockState s) {
        String[] c = classOf;
        int id = Block.getId(s);
        return c != null && id >= 0 && id < c.length ? c[id] : "?";
    }

    /** Whether a block change leaves the thermal properties of the cell unchanged (no room needs a rescan). */
    public static boolean thermallyEqual(BlockState a, BlockState b) {
        ThermalProps p = props;
        return p != null && p.same(Block.getId(a), Block.getId(b));
    }

    // ------------------------------------------------------------------
    // The JSON
    // ------------------------------------------------------------------

    /** One entry: a class and fields over it (NaN / null: the class's). */
    private static final class Spec {
        String cls;
        float r = Float.NaN, mass = Float.NaN, leak = Float.NaN, solar = Float.NaN, overlay = Float.NaN;
        Boolean ground, passable;
    }

    private record HeatSpec(float watts, float flowing, String when, boolean perCandle) {
    }

    /** One file's entries, in their order. */
    private static final class Source {
        final Map<String, Spec> classes = new LinkedHashMap<>();
        final Map<String, Spec> exact = new HashMap<>();
        final List<Map.Entry<Pattern, Spec>> globs = new ArrayList<>();
        final List<Map.Entry<TagKey<Block>, Spec>> tags = new ArrayList<>();
        final Map<String, HeatSpec> heatExact = new HashMap<>();
        final List<Map.Entry<Pattern, HeatSpec>> heatGlobs = new ArrayList<>();
        final List<Map.Entry<TagKey<Block>, HeatSpec>> heatTags = new ArrayList<>();
    }

    private static Source parse(Reader in) {
        Source s = new Source();
        JsonObject root = JsonParser.parseReader(in).getAsJsonObject();
        // one bad entry is skipped with a warning, not the whole file
        if (root.has("classes")) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("classes").entrySet()) {
                try {
                    s.classes.put(e.getKey(), spec(e.getValue()));
                } catch (RuntimeException ex) {
                    bad("class", e.getKey(), ex);
                }
            }
        }
        if (root.has("blocks")) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("blocks").entrySet()) {
                try {
                    Spec sp = e.getValue().isJsonPrimitive() ? classOnly(e.getValue().getAsString()) : spec(e.getValue());
                    key(e.getKey(), sp, s.exact, s.globs, s.tags);
                } catch (RuntimeException ex) {
                    bad("block", e.getKey(), ex);
                }
            }
        }
        if (root.has("heat")) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("heat").entrySet()) {
                try {
                    JsonObject o = e.getValue().getAsJsonObject();
                    HeatSpec h = new HeatSpec(f(o, "watts", 0f), f(o, "watts_flowing", Float.NaN),
                            o.has("when") ? o.get("when").getAsString().toLowerCase(Locale.ROOT) : "always",
                            o.has("per_candle") && o.get("per_candle").getAsBoolean());
                    key(e.getKey(), h, s.heatExact, s.heatGlobs, s.heatTags);
                } catch (RuntimeException ex) {
                    bad("heat", e.getKey(), ex);
                }
            }
        }
        return s;
    }

    private static void bad(String kind, String key, RuntimeException ex) {
        if (key.startsWith("_")) return;
        LOG.warn("Indoor temperature: {} entry '{}' is not valid and is skipped: {}", kind, key, ex.toString());
    }

    private static <V> void key(String k, V v, Map<String, V> exact, List<Map.Entry<Pattern, V>> globs,
                                List<Map.Entry<TagKey<Block>, V>> tags) {
        if (k.startsWith("_")) return;
        if (k.startsWith("#")) {
            Identifier id = Identifier.tryParse(k.substring(1));
            if (id != null) tags.add(Map.entry(TagKey.create(Registries.BLOCK, id), v));
        } else if (k.contains("*")) {
            String g = k.contains(":") ? k : "minecraft:" + k;
            globs.add(Map.entry(Pattern.compile(Pattern.quote(g).replace("*", "\\E.*\\Q")), v));
        } else {
            exact.put(k.contains(":") ? k : "minecraft:" + k, v);
        }
    }

    private static Spec classOnly(String cls) {
        Spec s = new Spec();
        s.cls = cls;
        return s;
    }

    private static Spec spec(JsonElement el) {
        JsonObject o = el.getAsJsonObject();
        Spec s = new Spec();
        if (o.has("class")) s.cls = o.get("class").getAsString();
        s.r = f(o, "r", Float.NaN);
        s.mass = f(o, "mass", Float.NaN);
        s.leak = f(o, "leak", Float.NaN);
        s.solar = f(o, "solar", Float.NaN);
        s.overlay = f(o, "overlay_r", Float.NaN);
        if (o.has("ground")) s.ground = o.get("ground").getAsBoolean();
        if (o.has("passable")) s.passable = o.get("passable").getAsBoolean();
        return s;
    }

    private static float f(JsonObject o, String k, float def) {
        return o.has(k) ? o.get(k).getAsFloat() : def;
    }

    private static Source jar() {
        try (InputStream in = InsulationTable.class.getResourceAsStream("/" + FILE)) {
            if (in == null) {
                LOG.warn("Indoor temperature: {} missing from the jar", FILE);
                return new Source();
            }
            return parse(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            LOG.error("Indoor temperature: the built-in block table is broken", e);
            return new Source();
        }
    }

    private static Source config() {
        try {
            Path p = FabricLoader.getInstance().getConfigDir().resolve(FILE);
            if (!Files.exists(p)) return null;
            try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                return parse(r);
            }
        } catch (Exception e) {
            LOG.warn("Indoor temperature: config/{} is not valid and is ignored: {}", FILE, e.toString());
            return null;
        }
    }

    // ------------------------------------------------------------------
    // Building the table
    // ------------------------------------------------------------------

    /** A resolved material. */
    private static final class Mat {
        String name;
        float r, mass, leak, solar, overlay;
        boolean ground, opening, sideLeak;
        Boolean passable;

        Mat copy() {
            Mat m = new Mat();
            m.name = name;
            m.r = r;
            m.mass = mass;
            m.leak = leak;
            m.solar = solar;
            m.overlay = overlay;
            m.ground = ground;
            m.passable = passable;
            m.opening = opening;
            m.sideLeak = sideLeak;
            return m;
        }
    }

    private static List<Source> sources;

    /** Builds (or rebuilds) the table from the files and the game's current tags. Server thread. */
    public static synchronized void build() {
        long t0 = System.nanoTime();
        Source jar = jar(), cfg = config();
        List<Source> srcs = new ArrayList<>();
        if (cfg != null) srcs.add(cfg);
        srcs.add(jar);
        sources = srcs;
        int n = Block.BLOCK_STATE_REGISTRY.size();
        ThermalProps p = new ThermalProps(n);
        String[] names = new String[n];
        for (int id = 0; id < n; id++) {
            BlockState s = Block.BLOCK_STATE_REGISTRY.byId(id);
            if (s == null) continue;
            try {
                resolve(p, names, id, s);
            } catch (RuntimeException e) {
                names[id] = "error";
                p.set(id, 0.4f, 20f, 0f, 0f, 0f, 0f, ThermalProps.FULL);
            }
        }
        props = p;
        classOf = names;
        LOG.info("Indoor temperature: block table built for {} states in {} ms{}", n, (System.nanoTime() - t0) / 1_000_000,
                cfg != null ? " (with config/" + FILE + ")" : "");
    }

    private static void resolve(ThermalProps p, String[] names, int id, BlockState s) {
        Block block = s.getBlock();
        String key = BuiltInRegistries.BLOCK.getKey(block).toString();
        VoxelShape shape;
        try {
            shape = s.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (RuntimeException e) {
            shape = null;
        }
        boolean empty = shape != null && shape.isEmpty();
        boolean full = shape == null || isFull(shape);
        FluidState fs = s.getFluidState();
        boolean water = !fs.isEmpty() && fs.getType().is(FluidTags.WATER);

        Mat m;
        boolean ruled = false;
        Spec exact = exact(key);
        if (exact != null) {
            m = apply(exact, key);
        } else {
            m = shapeRule(s, block, key);
            ruled = m != null;
            if (m == null) m = lookup(s, key);
        }
        boolean passable = m.passable != null ? m.passable : empty;
        // a small solid thing (a chest, a lantern, a candle, a bed, a campfire) seals nothing: the room's air goes
        // around it, so the flood fill goes through it; doors, panes, fences, walls, slabs and stairs keep their rules
        if (!ruled && m.passable == null && !empty && !full) passable = true;
        if (block instanceof SnowLayerBlock) {
            int layers = s.getValue(BlockStateProperties.LAYERS);
            passable = layers <= 6;
            full = layers >= 7;
        }
        if (block instanceof CarpetBlock && m.passable == null) {
            passable = true;
            if (Float.isNaN(m.overlay) || m.overlay == 0f) m.overlay = key.contains("moss") ? 0.4f : 0.5f;
        }
        if (passable) full = false;
        else if (!full && m.passable != null) full = true;   // listed as solid (powder snow)
        float heat = heat(s, key, fs);
        int flags = 0;
        if (passable) flags |= ThermalProps.PASSABLE;
        if (full) flags |= ThermalProps.FULL;
        if (m.ground && !passable) flags |= ThermalProps.GROUND;
        if (m.solar > 0f && !passable) flags |= ThermalProps.GLASS;
        if (m.opening && !passable) flags |= ThermalProps.OPENING;
        if (m.sideLeak && !passable) flags |= ThermalProps.SIDE_LEAK;
        if (water && passable) flags |= ThermalProps.WATER;
        if (passable) {
            p.set(id, 0f, 0f, 0f, 0f, heat, Math.max(0f, m.overlay), flags);
        } else {
            p.set(id, Math.max(0f, m.r), Math.max(0f, m.mass), Math.max(0f, m.leak), Math.max(0f, m.solar), heat, 0f, flags);
        }
        names[id] = passable ? (heat > 0 ? "passable, heat" : "passable") : m.name;
        if (heat > 0 && !passable) names[id] += String.format(Locale.ROOT, ", %.0f W", heat);
    }

    /** A shape fills the cell (all but a thin top: mud, farmland and soul sand count). */
    private static boolean isFull(VoxelShape shape) {
        if (shape.isEmpty()) return false;
        AABB b = shape.bounds();
        return b.maxX - b.minX >= 0.99 && b.maxZ - b.minZ >= 0.99 && b.maxY - b.minY >= 0.85;
    }

    private static Spec exact(String key) {
        for (Source src : sources) {
            Spec s = src.exact.get(key);
            if (s != null) return s;
        }
        return null;
    }

    /** Material by id pattern, then tag; then by tool; for a state with no shape rule. */
    private static Mat lookup(BlockState s, String key) {
        for (Source src : sources) {
            for (Map.Entry<Pattern, Spec> e : src.globs) if (e.getKey().matcher(key).matches()) return apply(e.getValue(), key);
        }
        for (Source src : sources) {
            for (Map.Entry<TagKey<Block>, Spec> e : src.tags) if (s.is(e.getKey())) return apply(e.getValue(), key);
        }
        return fallback(s, key);
    }

    /** For blocks the table does not name: glass by type, then by the tool that mines them, then by shape. */
    private static Mat fallback(BlockState s, String key) {
        Block b = s.getBlock();
        if (b instanceof TransparentBlock || b instanceof TintedGlassBlock) return apply(classOnly("glass"), key);
        if (s.is(BlockTags.MINEABLE_WITH_AXE)) return named(cls("wood"), "wood (axe)");
        if (s.is(BlockTags.MINEABLE_WITH_SHOVEL)) return named(cls("earth"), "earth (shovel)");
        if (s.is(BlockTags.MINEABLE_WITH_PICKAXE)) {
            Mat m = cls("stone");
            m.ground = false;
            return named(m, "stone (pickaxe)");
        }
        return cls("default_full");
    }

    private static Mat named(Mat m, String name) {
        m.name = name;
        return m;
    }

    /** Doors, trapdoors, gates, fences, bars and panes, walls, slabs and stairs. */
    private static Mat shapeRule(BlockState s, Block b, String key) {
        boolean metal = key.contains("iron") || key.contains("copper") || key.contains("gold");
        if (b instanceof DoorBlock || b instanceof TrapDoorBlock || s.is(BlockTags.DOORS) || s.is(BlockTags.TRAPDOORS)) {
            boolean open = s.getValueOrElse(BlockStateProperties.OPEN, false);
            Mat m = new Mat();
            m.name = (b instanceof DoorBlock || s.is(BlockTags.DOORS) ? "door" : "trapdoor") + (open ? ", open" : ", closed");
            m.r = open ? 0f : metal ? 0.02f : 0.4f;
            m.mass = metal ? 6f : 2f;
            m.leak = open ? 40f : 1.5f;
            m.passable = false;
            m.opening = open;
            return m;
        }
        if (b instanceof FenceGateBlock || s.is(BlockTags.FENCE_GATES)) {
            boolean open = s.getValueOrElse(BlockStateProperties.OPEN, false);
            Mat m = new Mat();
            m.name = open ? "fence gate, open" : "fence gate";
            m.r = open ? 0f : 0.05f;
            m.mass = 1f;
            m.leak = open ? 40f : 20f;
            // an open gate is a gap the size of a door: the room's air goes through it (to another room) or leaks
            m.passable = false;
            m.opening = open;
            return m;
        }
        if (b instanceof IronBarsBlock && key.contains("pane")) {
            Mat m = lookup(s, key);
            if (!"pane".equals(m.name)) m = apply(classOnly("pane"), key);
            return m;
        }
        if (b instanceof FenceBlock || b instanceof IronBarsBlock || s.is(BlockTags.FENCES)) {
            Mat m = new Mat();
            m.name = "fence or bars";
            m.r = 0.05f;
            m.mass = 1f;
            m.leak = 25f;
            return m;
        }
        String suffix = b instanceof WallBlock || s.is(BlockTags.WALLS) ? "_wall"
                : b instanceof SlabBlock || s.is(BlockTags.SLABS) ? "_slab"
                : b instanceof StairBlock || s.is(BlockTags.STAIRS) ? "_stairs" : null;
        if (suffix == null) return null;
        Mat base = baseMaterial(s, key, suffix).copy();
        switch (suffix) {
            case "_wall" -> {
                base.r *= 0.5f;
                base.mass *= 0.5f;
                base.leak = Math.max(base.leak, 6f);
                base.name = base.name + " wall";
            }
            case "_slab" -> {
                if (s.getValueOrElse(BlockStateProperties.SLAB_TYPE, SlabType.BOTTOM) == SlabType.DOUBLE) {
                    base.name = base.name + " double slab";
                } else {
                    // a half-block gap at the side (up or down it seals)
                    base.r *= 0.5f;
                    base.mass *= 0.5f;
                    base.leak = Math.max(base.leak, 20f);
                    base.sideLeak = true;
                    base.name = base.name + " slab";
                }
            }
            default -> {
                base.r *= 0.7f;
                base.mass *= 0.75f;
                base.leak = Math.max(base.leak, 6f);
                base.sideLeak = true;
                base.name = base.name + " stairs";
            }
        }
        base.ground = false;
        return base;
    }

    /** The material of the full block a slab, stair or wall is made of (oak_slab: oak_planks). */
    private static Mat baseMaterial(BlockState s, String key, String suffix) {
        int colon = key.indexOf(':');
        String ns = key.substring(0, colon), path = key.substring(colon + 1);
        if (path.endsWith(suffix)) {
            String base = path.substring(0, path.length() - suffix.length());
            for (String c : new String[]{base, base + "s", base + "_planks", base + "_block"}) {
                Identifier id = Identifier.tryParse(ns + ":" + c);
                if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) continue;
                Block b = BuiltInRegistries.BLOCK.getValue(id);
                if (b == Blocks.AIR) continue;
                String k = id.toString();
                Spec e = exact(k);
                return e != null ? apply(e, k) : lookup(b.defaultBlockState(), k);
            }
        }
        return lookup(s, key);
    }

    private static Mat cls(String name) {
        return apply(classOnly(name), name);
    }

    /** A spec over its class (the class's fields from the config first, then the jar), with defaults. */
    private static Mat apply(Spec sp, String key) {
        String cn = sp.cls != null ? sp.cls : "default_full";
        Mat m = new Mat();
        m.name = cn;
        m.r = Float.NaN;
        m.mass = Float.NaN;
        m.leak = Float.NaN;
        m.solar = Float.NaN;
        m.overlay = Float.NaN;
        Boolean ground = null, passable = null;
        for (Source src : sources) {
            Spec c = src.classes.get(cn);
            if (c == null) continue;
            if (Float.isNaN(m.r)) m.r = c.r;
            if (Float.isNaN(m.mass)) m.mass = c.mass;
            if (Float.isNaN(m.leak)) m.leak = c.leak;
            if (Float.isNaN(m.solar)) m.solar = c.solar;
            if (Float.isNaN(m.overlay)) m.overlay = c.overlay;
            if (ground == null) ground = c.ground;
            if (passable == null) passable = c.passable;
        }
        if (!Float.isNaN(sp.r)) m.r = sp.r;
        if (!Float.isNaN(sp.mass)) m.mass = sp.mass;
        if (!Float.isNaN(sp.leak)) m.leak = sp.leak;
        if (!Float.isNaN(sp.solar)) m.solar = sp.solar;
        if (!Float.isNaN(sp.overlay)) m.overlay = sp.overlay;
        if (sp.ground != null) ground = sp.ground;
        if (sp.passable != null) passable = sp.passable;
        if (Float.isNaN(m.r)) m.r = 0.4f;
        if (Float.isNaN(m.mass)) m.mass = 20f;
        if (Float.isNaN(m.leak)) m.leak = 0f;
        if (Float.isNaN(m.overlay)) m.overlay = 0f;
        if (Float.isNaN(m.solar)) {
            m.solar = 0f;
            // stained glass and panes let less light through than clear glass
            Block b = blockOf(key);
            if (("glass".equals(cn) || "pane".equals(cn)) && b instanceof BeaconBeamBlock) m.solar = 0.55f;
            else if ("glass".equals(cn) || "pane".equals(cn)) m.solar = b instanceof TintedGlassBlock ? 0f : 0.75f;
        }
        m.ground = ground != null && ground;
        m.passable = passable;
        return m;
    }

    private static Block blockOf(String key) {
        Identifier id = Identifier.tryParse(key);
        return id != null && BuiltInRegistries.BLOCK.containsKey(id) ? BuiltInRegistries.BLOCK.getValue(id) : null;
    }

    /** Heat a state gives off inside a room (W). */
    private static float heat(BlockState s, String key, FluidState fs) {
        HeatSpec h = null;
        for (Source src : sources) {
            h = src.heatExact.get(key);
            if (h != null) break;
        }
        if (h == null) {
            outer:
            for (Source src : sources) {
                for (Map.Entry<Pattern, HeatSpec> e : src.heatGlobs) {
                    if (e.getKey().matcher(key).matches()) {
                        h = e.getValue();
                        break outer;
                    }
                }
            }
        }
        if (h == null) {
            outer:
            for (Source src : sources) {
                for (Map.Entry<TagKey<Block>, HeatSpec> e : src.heatTags) {
                    if (s.is(e.getKey())) {
                        h = e.getValue();
                        break outer;
                    }
                }
            }
        }
        if (h == null) return 0f;
        boolean on = switch (h.when()) {
            case "lit" -> s.getValueOrElse(BlockStateProperties.LIT, true);
            case "open" -> s.getValueOrElse(BlockStateProperties.OPEN, true);
            case "closed" -> !s.getValueOrElse(BlockStateProperties.OPEN, false);
            case "source" -> fs.isEmpty() || fs.isSource();
            default -> true;
        };
        if (!on) return 0f;
        float w = h.watts();
        if (!Float.isNaN(h.flowing()) && !fs.isEmpty() && !fs.isSource()) w = h.flowing();
        if (h.perCandle() && s.hasProperty(BlockStateProperties.CANDLES)) w *= s.getValue(BlockStateProperties.CANDLES);
        return w;
    }
}
