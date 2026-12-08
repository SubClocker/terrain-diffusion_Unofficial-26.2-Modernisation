package com.github.xandergos.terraindiffusionmc.indoor;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomPhysics;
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
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.IceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.ScaffoldingBlock;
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
import net.minecraft.world.phys.shapes.Shapes;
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
import java.util.IdentityHashMap;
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

    /**
     * Whether a block change only changes how the cell cools a room (snow falling, water starting to flow), not what it
     * does as a shell: such a change at the top of its column (under the open sky) is in no room.
     */
    public static boolean coolingOnly(BlockState a, BlockState b) {
        ThermalProps p = props;
        return p != null && p.sameShell(Block.getId(a), Block.getId(b));
    }

    /**
     * Whether a change replaces a melting or drying block by one that is not the same kind of cooler (the same cold-block
     * temperature and wetness: a snow layer less or a cauldron level less is the same kind), so its booked heat goes.
     */
    public static boolean meltKindChanged(BlockState a, BlockState b) {
        ThermalProps p = props;
        if (p == null || a == b) return false;
        int ia = Block.getId(a), ib = Block.getId(b);
        if (!p.consumed(ia)) return false;
        return !p.consumed(ib) || Float.compare(p.sinkC[ia], p.sinkC[ib]) != 0 || p.wet[ia] != p.wet[ib];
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

    /**
     * A cooling entry: energy to melt one block, layer or level (kJ; NaN: not cold), the sink temperature (degC; NaN:
     * 0 when it melts, else not cold), never used up, what it becomes, wet area per face (m²), only its top counts,
     * water before it dries (kg), when it applies, a config option it depends on.
     */
    private record CoolSpec(float meltsKj, float atC, boolean never, String into, float wet, boolean top,
                            float evapKg, String when, String option) {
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
        final Map<String, CoolSpec> coolExact = new HashMap<>();
        final List<Map.Entry<Pattern, CoolSpec>> coolGlobs = new ArrayList<>();
        final List<Map.Entry<TagKey<Block>, CoolSpec>> coolTags = new ArrayList<>();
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
        if (root.has("cooling")) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("cooling").entrySet()) {
                if (e.getKey().startsWith("_")) continue;
                try {
                    JsonObject o = e.getValue().getAsJsonObject();
                    CoolSpec c = new CoolSpec(f(o, "melts_kj", Float.NaN), f(o, "at_c", Float.NaN),
                            o.has("never") && o.get("never").getAsBoolean(),
                            o.has("into") ? o.get("into").getAsString() : null, Math.max(0f, f(o, "wet", 0f)),
                            o.has("top") && o.get("top").getAsBoolean(), f(o, "evaporates_kg", Float.NaN),
                            o.has("when") ? o.get("when").getAsString().toLowerCase(Locale.ROOT) : "always",
                            o.has("option") ? o.get("option").getAsString() : null);
                    key(e.getKey(), c, s.coolExact, s.coolGlobs, s.coolTags);
                } catch (RuntimeException ex) {
                    bad("cooling", e.getKey(), ex);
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
    /** Per block, during a build: whether some state of it closes a face ({@link BlockShapes#closes}). */
    private static IdentityHashMap<Block, Boolean> closesCache;

    /** Builds (or rebuilds) the table from the files and the game's current tags. Server thread. */
    public static synchronized void build() {
        long t0 = System.nanoTime();
        Source jar = jar(), cfg = config();
        List<Source> srcs = new ArrayList<>();
        if (cfg != null) srcs.add(cfg);
        srcs.add(jar);
        sources = srcs;
        closesCache = new IdentityHashMap<>();
        int n = Block.BLOCK_STATE_REGISTRY.size();
        ThermalProps p = new ThermalProps(n);
        String[] names = new String[n];
        int errors = 0;
        for (int id = 0; id < n; id++) {
            BlockState s = Block.BLOCK_STATE_REGISTRY.byId(id);
            if (s == null) continue;
            try {
                resolve(p, names, id, s);
            } catch (RuntimeException e) {
                names[id] = "error (" + e + ")";
                p.set(id, 0.4f, 20f, 0f, 0f, 0f, 0f, ThermalProps.FULL);
                if (errors++ < 5) LOG.warn("Indoor temperature: block state {} could not be classified, counted as a full block", s, e);
            }
        }
        props = p;
        classOf = names;
        closesCache = null;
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
        // another mod's block whose shape only spans the cell (a table top on legs, a window frame) is not a full
        // block: what it closes is judged below. The game's own keep the bounds test (hoppers, lecterns, composters)
        BlockShapes.Cover cover = null;
        if (full && shape != null && shape != Shapes.block() && !key.startsWith("minecraft:")) {
            cover = BlockShapes.cover(shape);
            if (cover.vol() < HOLLOW) full = false;
        }
        FluidState fs = s.getFluidState();
        boolean water = !fs.isEmpty() && fs.getType().is(FluidTags.WATER);

        Mat m;
        boolean ruled = false, specd;
        Spec exact = exact(key);
        if (exact != null) {
            m = apply(exact, key);
            specd = true;
        } else {
            m = shapeRule(s, block, key, full);
            ruled = m != null;
            specd = false;
            if (m == null) {
                m = lookupSpec(s, key);
                specd = m != null;
                if (m == null) m = fallback(s, key);
            }
        }
        boolean passable = m.passable != null ? m.passable : empty;
        String why = m.passable != null ? "listed" : empty ? "no collision" : null;
        // a block no rule covers, by what its shape closes: a small solid thing (a chest, a lantern, a candle, a bed, a
        // campfire) seals nothing, the room's air goes around it, so the flood fill goes through it; a framed window,
        // a wall panel or a roof piece closes the face it spans and is a barrier (doors, panes, fences, walls, slabs
        // and stairs keep their rules; "passable" in the table wins)
        if (!ruled && m.passable == null && !empty && !full) {
            String path = key.substring(key.indexOf(':') + 1);
            boolean vanilla = key.startsWith("minecraft:");
            boolean specGlass = specd && ("glass".equals(m.name) || "pane".equals(m.name));
            BlockShapes.Cover c = cover != null ? cover : BlockShapes.cover(shape);
            boolean exempt = block instanceof BedBlock || block instanceof LadderBlock || block instanceof ScaffoldingBlock
                    || block instanceof CarpetBlock;
            BlockShapes.Kind kind = BlockShapes.classify(c, path, vanilla, exempt,
                    specGlass || BlockShapes.glassName(path), () -> blockCloses(block));
            switch (kind) {
                case OPEN -> {
                    passable = true;
                    why = (exempt || BlockShapes.furnitureName(path) ? "furniture, " : "small shape, ") + c;
                }
                case LAYER -> {
                    passable = true;
                    why = "floor layer, " + c;
                    if (Float.isNaN(m.overlay) || m.overlay == 0f) m.overlay = 0.5f;
                }
                default -> {
                    m = shaped(kind, c, s, key, path, specd ? m : null);
                    m.name = m.name + ", " + c;
                }
            }
        }
        if (block instanceof SnowLayerBlock) {
            int layers = s.getValue(BlockStateProperties.LAYERS);
            passable = layers <= 6;
            full = layers >= 7;
            why = "snow layers";
        }
        // scaffolding is an open frame (its shape without a world fills the cell): the air goes through it
        if (block instanceof ScaffoldingBlock && m.passable == null) {
            passable = true;
            why = "scaffolding";
        }
        if (block instanceof CarpetBlock && m.passable == null) {
            passable = true;
            why = "carpet";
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
        names[id] = passable ? "passable" + (why != null ? " (" + why + ")" : "") + (heat > 0 ? ", heat" : heat < 0 ? ", cools" : "")
                : m.name;
        if (heat > 0 && !passable) names[id] += String.format(Locale.ROOT, ", %.0f W", heat);
        else if (heat < 0 && !passable) names[id] += String.format(Locale.ROOT, ", cools, takes up %.0f W", -heat);
        String cool = cooling(p, id, s, key, fs, passable);
        if (cool != null) names[id] += ", " + cool;
    }

    /**
     * How a state cools a room it stands in ({@code cooling} section: exact id, then patterns, then tags, the config
     * first; another mod's block in the ice or snow tag with no entry as ice or a snow block). Returns a word for its
     * name, or null.
     */
    private static String cooling(ThermalProps p, int id, BlockState s, String key, FluidState fs, boolean passable) {
        CoolSpec c = coolSpec(s, key);
        if (c == null) return null;
        boolean on = switch (c.when()) {
            case "source" -> fs.isEmpty() || fs.isSource();
            case "lit" -> s.getValueOrElse(BlockStateProperties.LIT, true);
            default -> true;
        };
        if (!on) return null;
        boolean cold = !Float.isNaN(c.meltsKj()) || !Float.isNaN(c.atC());
        float sinkC = cold ? (Float.isNaN(c.atC()) ? 0f : c.atC()) : Float.NaN;
        float wet = c.wet();
        if (!cold && !(wet > 0f)) return null;
        double scale = TerrainDiffusionConfig.indoorMeltScale();
        double budget = 0;
        if (cold && c.meltsKj() > 0f) budget = c.meltsKj() * 1000.0 * scale;
        else if (wet > 0f && c.evapKg() > 0f) budget = c.evapKg() * RoomPhysics.L_V * scale;
        boolean never = c.never() || "blue_ice".equals(c.option()) && !TerrainDiffusionConfig.indoorBlueIceMelts();
        int into = -1;
        if (never) {
            budget = Double.POSITIVE_INFINITY;
        } else if (budget > 0) {
            into = into(s, c.into());
            if (into == -2) {
                LOG.warn("Indoor temperature: cooling entry for {} has no valid 'into' ({}): it is never used up", key, c.into());
                budget = Double.POSITIVE_INFINITY;
                into = -1;
            }
        }
        int flags = (c.top() ? ThermalProps.TOP_ONLY : 0) | (passable ? ThermalProps.CELL : 0);
        p.setCooling(id, sinkC, (float) budget, wet, into, flags);
        if (cold) {
            return Double.isInfinite(budget) ? "cold (never melts)" : budget > 0 ? "melts" : "cold";
        }
        return budget > 0 && !Double.isInfinite(budget) ? "evaporates, dries out" : "evaporates";
    }

    private static CoolSpec coolSpec(BlockState s, String key) {
        for (Source src : sources) {
            CoolSpec c = src.coolExact.get(key);
            if (c != null) return c;
        }
        for (Source src : sources) {
            for (Map.Entry<Pattern, CoolSpec> e : src.coolGlobs) if (e.getKey().matcher(key).matches()) return e.getValue();
        }
        for (Source src : sources) {
            for (Map.Entry<TagKey<Block>, CoolSpec> e : src.coolTags) if (s.is(e.getKey())) return e.getValue();
        }
        // other mods' ice and snow
        String like = s.is(BlockTags.ICE) ? "minecraft:ice" : s.is(BlockTags.SNOW) ? "minecraft:snow_block" : null;
        if (like != null && !(s.getBlock() instanceof SnowLayerBlock)) {
            for (Source src : sources) {
                CoolSpec c = src.coolExact.get(like);
                if (c != null) return c;
            }
        }
        return null;
    }

    /**
     * The state a cooling state becomes when one step is used up: "layers" one snow layer less (air at one),
     * "level" one cauldron level less (an empty cauldron at one), else a block id's default state (water from ice as
     * the game melts it). -1: air; -2: not valid.
     */
    private static int into(BlockState s, String into) {
        if (into == null) return -2;
        switch (into) {
            case "layers" -> {
                if (!s.hasProperty(BlockStateProperties.LAYERS)) return -2;
                int n = s.getValue(BlockStateProperties.LAYERS);
                return n > 1 ? Block.getId(s.setValue(BlockStateProperties.LAYERS, n - 1)) : -1;
            }
            case "level" -> {
                if (!s.hasProperty(BlockStateProperties.LEVEL_CAULDRON)) return -2;
                int n = s.getValue(BlockStateProperties.LEVEL_CAULDRON);
                return n > 1 ? Block.getId(s.setValue(BlockStateProperties.LEVEL_CAULDRON, n - 1))
                        : Block.getId(Blocks.CAULDRON.defaultBlockState());
            }
            default -> {
                String k = into.contains(":") ? into : "minecraft:" + into;
                Block b = blockOf(k);
                if (b == null) return -2;
                if (b == Blocks.AIR) return -1;
                if (b == Blocks.WATER) return Block.getId(IceBlock.meltsInto());
                return Block.getId(b.defaultBlockState());
            }
        }
    }

    /** Whether some state of a block closes a face (its shape), once per block and build. */
    private static boolean blockCloses(Block b) {
        IdentityHashMap<Block, Boolean> cache = closesCache;
        Boolean v = cache != null ? cache.get(b) : null;
        if (v != null) return v;
        boolean any = false;
        for (BlockState st : b.getStateDefinition().getPossibleStates()) {
            try {
                if (BlockShapes.closes(BlockShapes.cover(st.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)))) {
                    any = true;
                    break;
                }
            } catch (RuntimeException ignored) {
                // a shape that needs a world: judged by the states that do not
            }
        }
        if (cache != null) cache.put(b, any);
        return any;
    }

    /**
     * The material of a barrier made by its shape ({@link BlockShapes#classify}): the table's class when it names one,
     * else glass and bars by name, else the block's material (by tool, or metal by name) thinned to its shape.
     */
    private static Mat shaped(BlockShapes.Kind kind, BlockShapes.Cover c, BlockState s, String key, String path, Mat spec) {
        Mat m;
        switch (kind) {
            case GLASS -> {
                boolean specGlass = spec != null && ("glass".equals(spec.name) || "pane".equals(spec.name));
                m = specGlass ? spec.copy() : apply(classOnly("pane"), key);
                m.leak = Math.max(m.leak, 1f);
                m.name = m.name + " (window by shape)";
            }
            case BARS -> {
                if (spec != null) {
                    m = spec.copy();
                    m.leak = Math.max(m.leak, 25f);
                    m.name = m.name + " (bars by shape)";
                } else {
                    m = new Mat();
                    m.name = "fence or bars (by shape)";
                    m.r = 0.05f;
                    m.mass = 1f;
                    m.leak = 25f;
                }
            }
            default -> {
                boolean thin = kind == BlockShapes.Kind.PANEL;
                Mat base = spec != null ? spec : BlockShapes.metalName(path) ? cls("metal") : fallback(s, key);
                m = base.copy();
                // a thin panel is about as good as a closed door of its material; a partial block by how much it fills
                float f = thin ? Math.max(0.4f, c.vol()) : Math.max(0.5f, c.vol());
                m.r *= f;
                m.mass *= f;
                m.leak = Math.max(m.leak, thin ? 1.5f : 6f);
                // closed up and down, open at a side (slab-like): leaks at its sides only
                m.sideLeak = c.y() >= BlockShapes.CLOSE && c.side() < BlockShapes.CLOSE;
                m.name = m.name + (thin ? " panel (by shape)" : " partial block (by shape)");
            }
        }
        m.ground = false;
        m.passable = null;
        return m;
    }

    /** Below this share of its cell, another mod's block that spans the cell is not a full block (see resolve). */
    private static final float HOLLOW = 0.6f;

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
        Mat m = lookupSpec(s, key);
        return m != null ? m : fallback(s, key);
    }

    /** Material by id pattern, then tag, or null when the table names neither. */
    private static Mat lookupSpec(BlockState s, String key) {
        for (Source src : sources) {
            for (Map.Entry<Pattern, Spec> e : src.globs) if (e.getKey().matcher(key).matches()) return apply(e.getValue(), key);
        }
        for (Source src : sources) {
            for (Map.Entry<TagKey<Block>, Spec> e : src.tags) if (s.is(e.getKey())) return apply(e.getValue(), key);
        }
        return null;
    }

    /** For blocks the table does not name: glass by type, then by the tool that mines them, then by shape. */
    private static Mat fallback(BlockState s, String key) {
        Block b = s.getBlock();
        if (b instanceof TransparentBlock || b instanceof TintedGlassBlock) return apply(classOnly("glass"), key);
        // other mods' glass and windows by name (framed glass, glass bricks, window blocks)
        String path = key.substring(key.indexOf(':') + 1);
        if (BlockShapes.glassName(path) && !BlockShapes.furnitureName(path)) return apply(classOnly("glass"), key);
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
    private static Mat shapeRule(BlockState s, Block b, String key, boolean full) {
        boolean metal = key.contains("iron") || key.contains("copper") || key.contains("gold");
        String path = key.substring(key.indexOf(':') + 1);
        // other mods' doors, trapdoors, shutters and gates that neither extend the game's classes nor carry its tags:
        // by name, when they open and close
        boolean opens = s.hasProperty(BlockStateProperties.OPEN);
        boolean namedTrapdoor = opens && BlockShapes.has(path, BlockShapes.TRAPDOOR);
        boolean namedDoor = opens && !namedTrapdoor && BlockShapes.has(path, BlockShapes.DOOR);
        boolean namedGate = opens && !namedTrapdoor && !namedDoor && BlockShapes.has(path, BlockShapes.GATE);
        if (b instanceof DoorBlock || b instanceof TrapDoorBlock || s.is(BlockTags.DOORS) || s.is(BlockTags.TRAPDOORS)
                || namedDoor || namedTrapdoor) {
            boolean open = s.getValueOrElse(BlockStateProperties.OPEN, false);
            Mat m = new Mat();
            boolean door = b instanceof DoorBlock || s.is(BlockTags.DOORS)
                    || !(b instanceof TrapDoorBlock) && !s.is(BlockTags.TRAPDOORS) && namedDoor;
            m.name = (door ? "door" : "trapdoor") + (open ? ", open" : ", closed");
            m.r = open ? 0f : metal ? 0.02f : 0.4f;
            m.mass = metal ? 6f : 2f;
            m.leak = open ? 40f : 1.5f;
            m.passable = false;
            m.opening = open;
            return m;
        }
        if (b instanceof FenceGateBlock || s.is(BlockTags.FENCE_GATES) || namedGate) {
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
        // other mods' slabs and stairs by name when they are neither the game's classes nor tagged (and not full)
        String suffix = b instanceof WallBlock || s.is(BlockTags.WALLS) ? "_wall"
                : b instanceof SlabBlock || s.is(BlockTags.SLABS) ? "_slab"
                : b instanceof StairBlock || s.is(BlockTags.STAIRS) ? "_stairs"
                : full ? null
                : path.endsWith("_slab") ? "_slab"
                : path.endsWith("_stairs") ? "_stairs"
                : path.endsWith("_stair") ? "_stair" : null;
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
        boolean glassy = "glass".equals(cn) || "pane".equals(cn);
        if (Float.isNaN(m.solar)) m.solar = glassy ? 0.75f : 0f;
        if (glassy && Float.isNaN(sp.solar)) {
            // stained glass and panes let less light through than clear glass, tinted none (unless the entry says)
            Block b = blockOf(key);
            if (b instanceof TintedGlassBlock || BlockShapes.tinted(key.substring(key.indexOf(':') + 1))) m.solar = 0f;
            else if (b instanceof BeaconBeamBlock) m.solar = Math.min(m.solar, 0.55f);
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
