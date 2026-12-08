package com.github.xandergos.terraindiffusionmc.body;

import com.github.xandergos.terraindiffusionmc.body.core.BodyEffects;
import com.github.xandergos.terraindiffusionmc.body.core.Clothing;
import com.github.xandergos.terraindiffusionmc.indoor.InsulationTable;
import com.github.xandergos.terraindiffusionmc.indoor.core.ThermalProps;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The clothing and radiant-heat table of the body temperature: {@code terrain-diffusion-mc-body.json} in the jar,
 * merged entry by entry (field by field) with the optional copy in {@code config/}. Armour is found by item id, glob,
 * item tag, its equipment asset (material), words of its name, then a generic piece; radiant heat per block state by
 * id, glob or block tag, else from the indoor heat of the insulation table (other mods' heaters).
 *
 * <p>Built on the server thread at server start and after each data pack reload (tags are bound then).
 */
public final class ClothingTable {
    private ClothingTable() {
    }

    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc");
    static final String FILE = "terrain-diffusion-mc-body.json";

    /** One entry's fields; NaN / null: not given (inherit). */
    private static final class Spec {
        String slot, material;
        float[] clo;
        float wind = Float.NaN, perm = Float.NaN, absorb = Float.NaN, shed = Float.NaN, conduct = Float.NaN,
                solar = Float.NaN, eyes = Float.NaN;
    }

    /** A resolved armour item: its fields and where they came from. */
    private record Resolved(Clothing.Slot slot, float[] clo, float wind, float perm, float absorb, float shed,
                            float conduct, float solar, String source, boolean leather, float eyes) {
    }

    /** Radiant heat per block state (null entries: none). */
    public static final class Radiant {
        public final float[] tempC, eps, area;
        public final boolean[] up;
        public final boolean[] has;

        Radiant(int n) {
            tempC = new float[n];
            eps = new float[n];
            area = new float[n];
            up = new boolean[n];
            has = new boolean[n];
        }

        public boolean has(BlockState s) {
            int id = Block.getId(s);
            return id >= 0 && id < has.length && has[id];
        }
    }

    private static final class Tables {
        final Map<String, Spec> materials = new HashMap<>();
        final Map<String, Spec> exact = new HashMap<>();
        final List<Map.Entry<Pattern, Spec>> globs = new ArrayList<>();
        final List<Map.Entry<TagKey<Item>, Spec>> tags = new ArrayList<>();
        final HashMap<CacheKey, Resolved> cache = new HashMap<>();
        Radiant radiant;
        final BodyEffects.FoodRules food = new BodyEffects.FoodRules();
    }

    private static volatile Tables tables;

    /** A cached resolution: the item and its stack's equipment asset (a stack can carry its own). */
    private record CacheKey(Item item, Object asset) {
    }

    /** The radiant table, or null before the first build. */
    public static Radiant radiant() {
        Tables t = tables;
        return t != null ? t.radiant : null;
    }

    /**
     * The heat a food or drink brings into the body (the {@code food} section), or null when it is not listed or
     * brings none. Server thread.
     */
    public static BodyEffects.FoodHeat food(ItemStack stack) {
        Tables t = tables;
        if (t == null || stack == null || stack.isEmpty()) return null;
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        BodyEffects.FoodHeat h = t.food.lookup(id, tag -> {
            Identifier tid = Identifier.tryParse(tag);
            return tid != null && stack.is(TagKey.create(Registries.ITEM, tid));
        });
        return h == null || h.none() ? null : h;
    }

    // ------------------------------------------------------------------
    // Pieces
    // ------------------------------------------------------------------

    /** The piece {@code stack} makes worn in {@code slot}, or null for an empty slot. Server thread. */
    public static Clothing.Piece piece(ItemStack stack, Clothing.Slot slot) {
        if (stack == null || stack.isEmpty()) return null;
        Tables t = tables;
        if (t == null) return null;
        Equippable eq = stack.get(DataComponents.EQUIPPABLE);
        CacheKey ck = new CacheKey(stack.getItem(), eq != null ? eq.assetId().orElse(null) : null);
        Resolved r;
        synchronized (t.cache) {
            r = t.cache.get(ck);
            if (r == null) {
                r = resolve(t, stack);
                t.cache.put(ck, r);
            }
        }
        // an item listed for another slot (a pumpkin): its own insulation wherever it is worn
        Clothing.Slot s = r.slot() != null ? r.slot() : slot;
        float clo = r.clo()[s.ordinal()];
        float solar = r.solar();
        if (r.leather()) {
            DyedItemColor dyed = stack.get(DataComponents.DYED_COLOR);
            if (dyed != null) {
                int c = dyed.rgb();
                double l = (0.2126 * ((c >> 16) & 255) + 0.7152 * ((c >> 8) & 255) + 0.0722 * (c & 255)) / 255.0;
                solar = (float) (0.9 - 0.5 * l);
            }
        }
        return new Clothing.Piece(slot, r.source(), clo, r.wind(), r.perm(), r.absorb(), r.shed(), r.conduct(), solar);
    }

    private static Resolved resolve(Tables t, ItemStack stack) {
        String key = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        Spec item = t.exact.get(key);
        String how = "listed";
        if (item == null) {
            for (Map.Entry<Pattern, Spec> e : t.globs) {
                if (e.getKey().matcher(key).matches()) {
                    item = e.getValue();
                    how = "glob";
                    break;
                }
            }
        }
        if (item == null) {
            for (Map.Entry<TagKey<Item>, Spec> e : t.tags) {
                if (stack.is(e.getKey())) {
                    item = e.getValue();
                    how = "tag #" + e.getKey().location();
                    break;
                }
            }
        }
        String matName = item != null && item.material != null ? item.material : null;
        String path = key.substring(key.indexOf(':') + 1);
        if (matName == null) {
            Equippable eq = stack.get(DataComponents.EQUIPPABLE);
            if (eq != null && eq.assetId().isPresent()) {
                Identifier asset = eq.assetId().get().identifier();
                if (material(t, asset.toString()) != null) matName = asset.toString();
                else if (material(t, asset.getPath()) != null) matName = asset.getPath();
                if (matName != null && item == null) how = "material";
            }
        }
        if (matName == null) {
            matName = keyword(path);
            if (matName != null && item == null) how = "name";
        }
        if (matName == null) {
            matName = "generic";
            if (item == null) how = "generic";
        }
        Spec mat = material(t, matName);
        if (mat == null) mat = material(t, "generic");
        if (mat == null) mat = new Spec();
        float[] clo = new float[4];
        float[] mc = mat.clo != null ? mat.clo : new float[]{0.04f, 0.12f, 0.08f, 0.04f};
        float[] ic = item != null ? item.clo : null;
        for (int i = 0; i < 4; i++) clo[i] = ic != null ? ic[i] : mc[i];
        Clothing.Slot slot = item != null && item.slot != null ? slotOf(item.slot) : null;
        String shortMat = matName.contains(":") ? matName.substring(matName.indexOf(':') + 1) : matName;
        String source = how.equals("listed") ? path : how.equals("generic") ? path + " (generic)"
                : path + " (" + shortMat + (how.equals("material") ? "" : ", " + how) + ")";
        return new Resolved(slot, clo,
                pick(item, mat, x -> x.wind, 0.4f), pick(item, mat, x -> x.perm, 0.2f),
                pick(item, mat, x -> x.absorb, 0.5f), pick(item, mat, x -> x.shed, 0.2f),
                pick(item, mat, x -> x.conduct, 0.3f), pick(item, mat, x -> x.solar, 0.6f), source,
                shortMat.equals("leather"), eyes(stack, item, mat, path, matName.equals("generic")));
    }

    /** Item tag of eyewear that keeps blowing rain, snow, sand and dust out of the eyes completely (wind hazards). */
    public static final TagKey<Item> WIND_GOGGLES = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "wind_goggles"));

    /**
     * How well a head piece shields the eyes from blowing rain, snow, sand and dust (0..1): the goggles tag, then the
     * item's own {@code eyes}, then words of its name (goggles and visors 1, masks 0.8), then its material's, and for
     * unknown head pieces a hood or hat 0.35, anything else the generic material's (0.4).
     */
    private static float eyes(ItemStack stack, Spec item, Spec mat, String path, boolean generic) {
        if (stack.is(WIND_GOGGLES)) return 1f;
        if (item != null && !Float.isNaN(item.eyes)) return item.eyes;
        String p = path.toLowerCase(Locale.ROOT);
        if (p.contains("goggle") || p.contains("visor")) return 1f;
        if (p.contains("mask") || p.contains("respirator")) return 0.8f;
        if (!generic && mat != null && !Float.isNaN(mat.eyes)) return mat.eyes;
        if (p.matches(".*(hood|hat|cap|helm|bandana|scarf).*") && generic) return 0.35f;
        if (mat != null && !Float.isNaN(mat.eyes)) return mat.eyes;
        return 0.4f;
    }

    /**
     * The eye protection of what is worn on the head (wind hazards, 0 bare .. 1 goggles). Before the table is built
     * (a client without the server's value) a rough guess: carved pumpkin 0.85, heads 0.8, any head armour 0.5.
     */
    public static float eyeGuard(ItemStack head) {
        if (head == null || head.isEmpty()) return 0f;
        Tables t = tables;
        if (t == null) return fallbackEyes(head);
        Equippable eq = head.get(DataComponents.EQUIPPABLE);
        CacheKey ck = new CacheKey(head.getItem(), eq != null ? eq.assetId().orElse(null) : null);
        Resolved r;
        synchronized (t.cache) {
            r = t.cache.get(ck);
            if (r == null) {
                r = resolve(t, head);
                t.cache.put(ck, r);
            }
        }
        return Math.max(0f, Math.min(1f, r.eyes()));
    }

    /** {@link #eyeGuard} without the table (a client on a server that does not send it). */
    public static float fallbackEyes(ItemStack head) {
        if (head == null || head.isEmpty()) return 0f;
        if (head.is(WIND_GOGGLES)) return 1f;
        String p = BuiltInRegistries.ITEM.getKey(head.getItem()).getPath();
        if (p.contains("goggle") || p.contains("visor")) return 1f;
        if (p.contains("mask") || p.contains("respirator")) return 0.8f;
        if (p.equals("carved_pumpkin")) return 0.85f;
        if (p.endsWith("_head") || p.endsWith("_skull")) return 0.8f;
        if (p.equals("turtle_helmet")) return 0.6f;
        if (p.startsWith("leather")) return 0.3f;
        if (p.startsWith("chainmail")) return 0.2f;
        Equippable eq = head.get(DataComponents.EQUIPPABLE);
        if (eq != null && eq.slot() == net.minecraft.world.entity.EquipmentSlot.HEAD) return 0.5f;
        return 0.4f;
    }

    private interface Field {
        float get(Spec s);
    }

    private static float pick(Spec item, Spec mat, Field f, float def) {
        if (item != null && !Float.isNaN(f.get(item))) return f.get(item);
        if (mat != null && !Float.isNaN(f.get(mat))) return f.get(mat);
        return def;
    }

    private static Spec material(Tables t, String name) {
        Spec s = t.materials.get(name);
        if (s == null && name.startsWith("minecraft:")) s = t.materials.get(name.substring(10));
        return s;
    }

    /** A material from words of an item's id path (other mods' armour), or null. */
    static String keyword(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.matches(".*(leather|fur|wool|hide|cloth|padded|parka|coat|fleece|knit).*")) return "leather";
        if (p.contains("netherite")) return "netherite";
        if (p.contains("diamond")) return "diamond";
        if (p.contains("chain")) return "chainmail";
        if (p.contains("gold")) return "gold";
        if (p.matches(".*(copper|bronze).*")) return "copper";
        if (p.matches(".*(iron|steel).*")) return "iron";
        return null;
    }

    private static Clothing.Slot slotOf(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "head", "helmet" -> Clothing.Slot.HEAD;
            case "chest", "chestplate", "body" -> Clothing.Slot.CHEST;
            case "legs", "leggings" -> Clothing.Slot.LEGS;
            case "feet", "boots" -> Clothing.Slot.FEET;
            default -> throw new IllegalArgumentException("unknown slot " + s);
        };
    }

    // ------------------------------------------------------------------
    // The JSON
    // ------------------------------------------------------------------

    private static JsonObject read(Reader in) {
        return JsonParser.parseReader(in).getAsJsonObject();
    }

    private static JsonObject jar() {
        try (InputStream in = ClothingTable.class.getResourceAsStream("/" + FILE)) {
            if (in == null) {
                LOG.warn("Body temperature: {} missing from the jar", FILE);
                return new JsonObject();
            }
            return read(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            LOG.error("Body temperature: the built-in clothing table is broken", e);
            return new JsonObject();
        }
    }

    private static JsonObject config() {
        try {
            Path p = FabricLoader.getInstance().getConfigDir().resolve(FILE);
            if (!Files.exists(p)) return null;
            try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                return read(r);
            }
        } catch (Exception e) {
            LOG.warn("Body temperature: config/{} is not valid and is ignored: {}", FILE, e.toString());
            return null;
        }
    }

    /**
     * A key spelled the one way the tables use: materials without "minecraft:", item and block ids and tags with
     * their namespace ("lava" and "minecraft:lava" are the same entry). Globs and "_" notes are kept as written.
     */
    static String normKey(String section, String k) {
        if (k.startsWith("_") || k.contains("*")) return k;
        if (section.equals("materials")) return k.startsWith("minecraft:") ? k.substring(10) : k;
        boolean tag = k.startsWith("#");
        String id = tag ? k.substring(1) : k;
        if (!id.contains(":")) id = "minecraft:" + id;
        return tag ? "#" + id : id;
    }

    /** A section with its keys normalised ({@link #normKey}); later spellings of a key merge over earlier ones. */
    private static JsonObject normSection(String section, JsonObject in) {
        JsonObject out = new JsonObject();
        for (Map.Entry<String, JsonElement> e : in.entrySet()) {
            String k = normKey(section, e.getKey());
            JsonElement old = out.get(k);
            out.add(k, old != null ? mergeEntry(old, e.getValue()) : e.getValue().deepCopy());
        }
        return out;
    }

    private static JsonElement mergeEntry(JsonElement old, JsonElement over) {
        if (!old.isJsonObject() || !over.isJsonObject()) return over.deepCopy();
        JsonObject m = old.getAsJsonObject().deepCopy();
        for (Map.Entry<String, JsonElement> f : over.getAsJsonObject().entrySet()) m.add(f.getKey(), f.getValue().deepCopy());
        return m;
    }

    /** {@code over}'s sections merged over {@code base}'s: per key (spelling normalised), and per field within a key. */
    static JsonObject merge(JsonObject base, JsonObject over) {
        JsonObject out = base.deepCopy();
        for (String section : List.of("materials", "items", "radiant", "food")) {
            if (out.has(section) && out.get(section).isJsonObject()) out.add(section, normSection(section, out.getAsJsonObject(section)));
        }
        if (over == null) return out;
        for (String section : List.of("materials", "items", "radiant", "food")) {
            if (!over.has(section) || !over.get(section).isJsonObject()) continue;
            JsonObject dst = out.has(section) && out.get(section).isJsonObject() ? out.getAsJsonObject(section) : new JsonObject();
            for (Map.Entry<String, JsonElement> e : normSection(section, over.getAsJsonObject(section)).entrySet()) {
                JsonElement old = dst.get(e.getKey());
                dst.add(e.getKey(), old != null ? mergeEntry(old, e.getValue()) : e.getValue());
            }
            out.add(section, dst);
        }
        return out;
    }

    private static Spec spec(JsonObject o) {
        Spec s = new Spec();
        if (o.has("slot")) {
            s.slot = o.get("slot").getAsString();
            slotOf(s.slot);
        }
        if (o.has("material")) s.material = o.get("material").getAsString();
        if (o.has("clo")) {
            JsonElement c = o.get("clo");
            s.clo = new float[4];
            if (c.isJsonArray()) {
                JsonArray a = c.getAsJsonArray();
                if (a.size() != 4) throw new IllegalArgumentException("clo needs 4 values (head, chest, legs, feet)");
                for (int i = 0; i < 4; i++) s.clo[i] = a.get(i).getAsFloat();
            } else {
                java.util.Arrays.fill(s.clo, c.getAsFloat());
            }
        }
        s.wind = f(o, "wind");
        s.perm = f(o, "perm");
        s.absorb = f(o, "absorb");
        s.shed = f(o, "shed");
        s.conduct = f(o, "conduct");
        s.solar = f(o, "solar");
        s.eyes = f(o, "eyes");
        return s;
    }

    private static float f(JsonObject o, String k) {
        return o.has(k) ? o.get(k).getAsFloat() : Float.NaN;
    }

    private static void bad(String kind, String key, RuntimeException ex) {
        if (key.startsWith("_")) return;
        LOG.warn("Body temperature: {} entry '{}' is not valid and is skipped: {}", kind, key, ex.toString());
    }

    private static Pattern glob(String k) {
        String g = k.contains(":") ? k : "minecraft:" + k;
        return Pattern.compile(Pattern.quote(g).replace("*", "\\E.*\\Q"));
    }

    // ------------------------------------------------------------------
    // Building
    // ------------------------------------------------------------------

    private record RadSpec(float tempC, float eps, float area, float areaFlowing, boolean up, String when) {
    }

    /** Builds (or rebuilds) the tables from the files and the game's current tags. Server thread. */
    public static synchronized void build() {
        long t0 = System.nanoTime();
        JsonObject cfg = config();
        JsonObject root = merge(jar(), cfg);
        Tables t = new Tables();
        if (root.has("materials")) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("materials").entrySet()) {
                if (e.getKey().startsWith("_")) continue;
                try {
                    t.materials.put(e.getKey(), spec(e.getValue().getAsJsonObject()));
                } catch (RuntimeException ex) {
                    bad("material", e.getKey(), ex);
                }
            }
        }
        if (root.has("items")) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("items").entrySet()) {
                String k = e.getKey();
                if (k.startsWith("_")) continue;
                try {
                    Spec s = spec(e.getValue().getAsJsonObject());
                    if (k.startsWith("#")) {
                        Identifier id = Identifier.tryParse(k.substring(1));
                        if (id == null) throw new IllegalArgumentException("bad tag");
                        t.tags.add(Map.entry(TagKey.create(Registries.ITEM, id), s));
                    } else if (k.contains("*")) {
                        t.globs.add(Map.entry(glob(k), s));
                    } else {
                        t.exact.put(k.contains(":") ? k : "minecraft:" + k, s);
                    }
                } catch (RuntimeException ex) {
                    bad("item", k, ex);
                }
            }
        }
        if (root.has("food")) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("food").entrySet()) {
                String k = e.getKey();
                if (k.startsWith("_")) continue;
                try {
                    JsonObject o = e.getValue().getAsJsonObject();
                    double kj = o.has("kj") ? o.get("kj").getAsDouble() : 0;
                    if (!Double.isFinite(kj) || Math.abs(kj) > 5000) throw new IllegalArgumentException("kj out of range");
                    t.food.add(k, kj, o.has("seconds") ? o.get("seconds").getAsDouble() : 30);
                } catch (RuntimeException ex) {
                    bad("food", k, ex);
                }
            }
        }
        // radiant heat
        Map<String, RadSpec> rExact = new HashMap<>();
        List<Map.Entry<Pattern, RadSpec>> rGlobs = new ArrayList<>();
        List<Map.Entry<TagKey<Block>, RadSpec>> rTags = new ArrayList<>();
        if (root.has("radiant")) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("radiant").entrySet()) {
                String k = e.getKey();
                if (k.startsWith("_")) continue;
                try {
                    JsonObject o = e.getValue().getAsJsonObject();
                    float area = o.has("area") ? o.get("area").getAsFloat() : 0.5f;
                    RadSpec r = new RadSpec(o.get("temp_c").getAsFloat(),
                            o.has("emissivity") ? o.get("emissivity").getAsFloat() : 0.9f, area,
                            o.has("area_flowing") ? o.get("area_flowing").getAsFloat() : area,
                            o.has("face") && "up".equalsIgnoreCase(o.get("face").getAsString()),
                            o.has("when") ? o.get("when").getAsString().toLowerCase(Locale.ROOT) : "always");
                    if (k.startsWith("#")) {
                        Identifier id = Identifier.tryParse(k.substring(1));
                        if (id == null) throw new IllegalArgumentException("bad tag");
                        rTags.add(Map.entry(TagKey.create(Registries.BLOCK, id), r));
                    } else if (k.contains("*")) {
                        rGlobs.add(Map.entry(glob(k), r));
                    } else {
                        rExact.put(k.contains(":") ? k : "minecraft:" + k, r);
                    }
                } catch (RuntimeException ex) {
                    bad("radiant", k, ex);
                }
            }
        }
        int n = Block.BLOCK_STATE_REGISTRY.size(), count = 0;
        Radiant rad = new Radiant(n);
        ThermalProps props = InsulationTable.props();
        for (int id = 0; id < n; id++) {
            BlockState s = Block.BLOCK_STATE_REGISTRY.byId(id);
            if (s == null) continue;
            try {
                String key = BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString();
                RadSpec r = rExact.get(key);
                if (r == null) {
                    for (Map.Entry<Pattern, RadSpec> e : rGlobs) {
                        if (e.getKey().matcher(key).matches()) {
                            r = e.getValue();
                            break;
                        }
                    }
                }
                if (r == null) {
                    for (Map.Entry<TagKey<Block>, RadSpec> e : rTags) {
                        if (s.is(e.getKey())) {
                            r = e.getValue();
                            break;
                        }
                    }
                }
                FluidState fs = s.getFluidState();
                if (r != null) {
                    boolean on = switch (r.when()) {
                        case "lit" -> s.getValueOrElse(BlockStateProperties.LIT, true);
                        case "source" -> fs.isEmpty() || fs.isSource();
                        default -> true;
                    };
                    if (!on) continue;
                    rad.tempC[id] = r.tempC();
                    rad.eps[id] = r.eps();
                    rad.area[id] = !fs.isEmpty() && !fs.isSource() ? r.areaFlowing() : r.area();
                    rad.up[id] = r.up();
                    rad.has[id] = rad.area[id] > 0;
                } else if (props != null && id < props.size() && props.heat[id] > 0) {
                    // another mod's heater: warm the room and radiate a little
                    rad.tempC[id] = 600f;
                    rad.eps[id] = 0.5f;
                    rad.area[id] = Math.min(1f, props.heat[id] / 5000f);
                    rad.has[id] = true;
                }
                if (rad.has[id]) count++;
            } catch (RuntimeException e) {
                rad.has[id] = false;
            }
        }
        t.radiant = rad;
        tables = t;
        LOG.info("Body temperature: clothing table ({} materials, {} items), {} foods and {} radiant block states built in {} ms{}",
                t.materials.size(), t.exact.size() + t.globs.size() + t.tags.size(), t.food.size(), count,
                (System.nanoTime() - t0) / 1_000_000, cfg != null ? " (with config/" + FILE + ")" : "");
    }
}
